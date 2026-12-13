package net.sitekings.hermeshq.chat

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str

// [threads] A bot chat's threads (upstream docs/spec/3x-threads.md): a thread is a second session of the same bot,
// started from inside its chat, so its reply runs beside the main one. The chat draws it in place; it has a chat of its
// own. Pure rules here; the store keeps which threads hang in which chat, on this phone.

/** What a thread starts out knowing (upstream `ThreadSeed`): the newest part of the chat as hidden seed rows. */
object ThreadSeed {
    data class Row(val role: String, val text: String)

    const val MAX_TURNS = 24
    const val MAX_CHARACTERS = 16_000
    const val PER_ROW_CHARACTERS = 4_000

    /** A message's words for the seed: its text parts only (no steps, no thoughts). */
    fun words(m: ChatMessage): String = m.parts.filterIsInstance<Part.Text>().joinToString("\n\n") { it.text }.trim()

    /**
     * The seed for a thread started from a chat showing [messages] (oldest first); empty when that chat has nothing to
     * tell yet. [running]: a reply runs there, and the closing note leaves that job to the main chat. [anchorRow] rides
     * in the closing note so every device draws the thread at the same place.
     */
    fun rows(messages: List<ChatMessage>, running: Boolean, anchorRow: Long? = null): List<Row> {
        val merged = ArrayList<Row>()
        for (m in messages) {
            if (m.role == Role.SYSTEM || m.systemNotice || m.deliveryFrom != null || m.error != null) continue
            if (m.role == Role.ASSISTANT && (m.pending || m.parts.any { it is Part.Text && it.open })) continue
            val text = words(m)
            if (text.isEmpty()) continue
            val role = if (m.role == Role.USER) "user" else "assistant"
            val last = merged.lastOrNull()
            if (last != null && last.role == role) merged[merged.lastIndex] = last.copy(text = last.text + "\n\n" + text)
            else merged += Row(role, text)
        }
        val kept = ArrayList<Row>()
        var budget = MAX_CHARACTERS
        for (row in merged.asReversed()) {
            if (kept.size >= MAX_TURNS || budget <= 0) break
            val text = clipped(row.text, minOf(PER_ROW_CHARACTERS, budget))
            budget -= text.length
            kept += row.copy(text = text)
        }
        kept.reverse()
        while (kept.firstOrNull()?.role == "assistant") kept.removeAt(0)
        if (kept.isEmpty()) return emptyList()
        val note = closingNote(running && kept.last().role == "user", anchorRow)
        if (kept.last().role == "assistant") kept[kept.lastIndex] = kept.last().copy(text = kept.last().text + "\n\n" + note)
        else kept += Row("assistant", note)
        return kept
    }

    fun closingNote(running: Boolean, anchorRow: Long?): String {
        val words = if (running) {
            "(I am still working on that in the main chat. This is a side thread of the same chat: here I answer only " +
                "what is asked in this thread, and I leave that job to the main chat.)"
        } else "(This is a side thread of the main chat above: here I answer only what is asked in this thread.)"
        return if (anchorRow != null) "$words [thread anchor: row $anchorRow]" else words
    }

    private val anchorPattern = Regex("""\[thread anchor: row (\d+)]""")

    /** The anchor row a seed's closing note carries. */
    fun anchorRow(text: String): Long? = anchorPattern.findAll(text).lastOrNull()?.groupValues?.get(1)?.toLongOrNull()

    fun isClosingNote(text: String): Boolean =
        text.contains("This is a side thread of the same chat: here I answer only what is asked in this thread") ||
            text.contains("This is a side thread of the main chat above: here I answer only what is asked in this thread")

    /** `session.create`'s `messages`: every row hidden, so the thread's transcript holds only what is said in it. */
    fun params(rows: List<Row>): JsonArray = JsonArray(rows.map { r ->
        buildJsonObject { put("role", r.role); put("content", r.text); put("display_kind", "hidden") }
    })

    /** [text] within [limit] characters: its start and its end, with the cut marked. */
    fun clipped(text: String, limit: Int): String {
        if (text.length <= limit) return text
        val mark = "\n[…]\n"
        if (limit <= mark.length + 40) return text.take(maxOf(0, limit))
        val room = limit - mark.length
        val head = room * 2 / 3
        return text.take(head) + mark + text.takeLast(room - head)
    }
}

/** The link between a thread and the chat it hangs in (upstream `BotThreadLink`), kept on this phone. */
@Serializable
data class BotThreadLink(
    val storedId: String,
    val profile: String,
    val parentId: String,
    val startedAt: Double,
    val anchorRow: Long? = null,
    val anchorMessageId: String? = null,
)

/** One thread as the chat it hangs in draws it (upstream `ChatThread`). */
data class ChatThread(
    val storedId: String,
    val title: String?,
    val startedAt: Double,
    val anchorMessageId: String?,
    val anchorRow: Long?,
    /** What is said in it, oldest first (never its hidden seed). */
    val messages: List<ChatMessage>,
    val problem: String? = null,
) {
    val spoken: List<ChatMessage> get() = messages.filter { it.role != Role.SYSTEM && !it.systemNotice }
}

/** Where a thread hangs, open or folded, and what it shows (upstream `ThreadRules`). */
object ThreadRules {
    const val DEFAULT_TITLE = "Thread"

    /** The index in [messages] of the message [thread] hangs under; null when that is older than what is loaded. */
    fun anchorIndex(thread: ChatThread, messages: List<ChatMessage>): Int? {
        thread.anchorMessageId?.let { id -> messages.indexOfLast { it.id == id }.takeIf { it >= 0 }?.let { return it } }
        thread.anchorRow?.let { row ->
            messages.indexOfLast { it.rowId == row }.takeIf { it >= 0 }?.let { return it }
            // A reply folded from several stored rows carries its first row: the newest message at or before the anchor.
            var best: Int? = null
            var sawStored = false
            messages.forEachIndexed { i, m -> val own = m.rowId ?: return@forEachIndexed; sawStored = true; if (own <= row) best = i }
            if (best != null || sawStored) return best
        }
        // By time: under your newest message from before the thread began.
        var best: Int? = null
        for ((i, m) in messages.withIndex()) {
            if (m.role != Role.USER) continue
            val at = m.timestamp ?: continue
            if (at <= thread.startedAt) best = i else break
        }
        return best
    }

    /** The threads by the index of the message each hangs under, oldest thread first under one message. */
    fun byAnchor(threads: List<ChatThread>, messages: List<ChatMessage>): Map<Int, List<ChatThread>> {
        val out = LinkedHashMap<Int, MutableList<ChatThread>>()
        for (t in threads.sortedBy { it.startedAt }) anchorIndex(t, messages)?.let { out.getOrPut(it) { ArrayList() } += t }
        return out
    }

    /** Threads of a chat with nothing to hang under yet: drawn at the foot. */
    fun unanchored(threads: List<ChatThread>, messages: List<ChatMessage>): List<ChatThread> =
        if (messages.any { it.role != Role.SYSTEM && !it.systemNotice }) emptyList()
        else threads.filter { it.anchorMessageId == null && it.anchorRow == null }.sortedBy { it.startedAt }

    /**
     * Open (its messages in place) while it is the newest thing in the chat: nothing the bot has finished saying in the
     * main chat comes after it. A thread still answering, or one that could not start, stays open.
     */
    fun isOpen(thread: ChatThread, anchor: Int, messages: List<ChatMessage>, running: Boolean = false): Boolean {
        if (running || thread.problem != null) return true
        for (m in messages.drop(anchor + 1)) {
            if (m.role == Role.ASSISTANT && !m.systemNotice && m.deliveryFrom == null && !m.pending &&
                m.parts.any { it is Part.Text && it.text.isNotBlank() && !it.open }) return false
        }
        return true
    }

    /** What an open thread shows: your last message in it and what the bot said after it, and how many came before. */
    fun shown(thread: ChatThread): Pair<List<ChatMessage>, Int> {
        val spoken = thread.spoken
        val lastYours = spoken.indexOfLast { it.role == Role.USER }
        if (lastYours < 0) return spoken to 0
        return spoken.drop(lastYours) to lastYours
    }

    private val inheritedBotChat = Regex("""^bot chat(?:\s+#\d+)?$""", RegexOption.IGNORE_CASE)

    fun isInheritedBotChatTitle(title: String): Boolean = title.trim().isNotEmpty() && inheritedBotChat.matches(title.trim())

    /** "Thread", or its own short title once it has one. */
    fun name(thread: ChatThread): String {
        val title = thread.title?.trim().orEmpty()
        if (title.isEmpty() || title == DEFAULT_TITLE || isInheritedBotChatTitle(title) || title == "New Chat") return DEFAULT_TITLE
        return title
    }

    fun countWords(count: Int): String = if (count == 1) "1 message" else "$count messages"

    /** The open block's header: the name, and "6 messages" when it holds more than it shows. */
    fun header(thread: ChatThread): Pair<String, String?> {
        val (_, earlier) = shown(thread)
        return name(thread) to (if (earlier > 0) countWords(thread.spoken.size) else null)
    }

    /** The folded line: "Flight on Friday · 4 messages". */
    fun foldedLine(thread: ChatThread): String {
        val count = thread.spoken.size
        return if (count > 0) "${name(thread)} · ${countWords(count)}" else name(thread)
    }

    /** A thread read from its stored rows: the hidden seed gives the anchor and is left out (legacy seeds healed). */
    fun read(rows: List<JsonObject>): Pair<List<ChatMessage>, Long?> {
        var anchor: Long? = null
        var sawHidden = false
        var visible = ArrayList<JsonObject>()
        for (row in rows) {
            if (row.str("display_kind") == "hidden") {
                sawHidden = true
                row.str("content")?.let { ThreadSeed.anchorRow(it) }?.let { anchor = it }
                continue
            }
            visible += row
        }
        if (!sawHidden) {
            val end = visible.indexOfLast { it.str("role") == "assistant" && it.str("content")?.let(ThreadSeed::isClosingNote) == true }
            if (end >= 0) {
                visible[end].str("content")?.let { ThreadSeed.anchorRow(it) }?.let { anchor = it }
                visible = ArrayList(visible.drop(end + 1))
            }
        }
        return HistoryFold.fold(visible) to anchor
    }

    /** `session.create`'s answer: the thread's stored id. */
    fun createdId(result: kotlinx.serialization.json.JsonElement?): String {
        val o = result.asObj()
        return o?.str("stored_session_id")?.takeIf { it.isNotBlank() } ?: o?.str("session_key")?.takeIf { it.isNotBlank() }
            ?: o?.str("session_id")?.takeIf { it.isNotBlank() } ?: throw GatewayError("gateway-error", "The gateway didn’t start a new chat.")
    }

    /** `session.create`'s params for a thread: no `parent_session_id` beside `messages` (it would title it "Bot Chat #2"). */
    fun createParams(profile: String, seed: List<ThreadSeed.Row>, cwd: String?): JsonObject = buildJsonObject {
        put("profile", profile)
        put("follow_profile_config", true)
        if (seed.isNotEmpty()) put("messages", ThreadSeed.params(seed))
        cwd?.takeIf { it.isNotBlank() }?.let { put("cwd", it) }
    }
}

/**
 * Which threads hang in which chat, on this phone (upstream keeps `BotThreadLink`s in device state), per account, the
 * newest 200. Also the first words of a thread just started, which its own chat sends when it opens.
 */
class ThreadLinks internal constructor(private val prefs: SharedPreferences) {
    private val serializer = ListSerializer(BotThreadLink.serializer())

    private fun key(account: String) = "hq.threads." + account.hashCode().toUInt().toString(16)

    fun all(account: String): List<BotThreadLink> =
        prefs.getString(key(account), null)?.let { runCatching { HermesJson.decodeFromString(serializer, it) }.getOrNull() } ?: emptyList()

    /** The threads of one chat, oldest first. */
    fun of(account: String, profile: String, parentId: String): List<BotThreadLink> =
        all(account).filter { it.profile == profile && it.parentId == parentId }.sortedBy { it.startedAt }

    fun isThread(account: String, profile: String, storedId: String): Boolean = all(account).any { it.profile == profile && it.storedId == storedId }

    fun add(account: String, link: BotThreadLink) {
        val next = (listOf(link) + all(account).filter { !(it.storedId == link.storedId && it.profile == link.profile) })
            .sortedByDescending { it.startedAt }.take(MAX_KEPT)
        prefs.edit().putString(key(account), HermesJson.encodeToString(serializer, next)).apply()
    }

    companion object {
        const val MAX_KEPT = 200
        private val firstWords = java.util.concurrent.ConcurrentHashMap<String, String>()

        /** A new thread's first words, until its chat opens and sends them. */
        fun holdFirstSend(storedId: String, text: String) { firstWords[storedId] = text }
        fun takeFirstSend(storedId: String): String? = firstWords.remove(storedId)

        @Volatile private var instance: ThreadLinks? = null
        fun get(context: Context): ThreadLinks = instance ?: synchronized(this) {
            instance ?: ThreadLinks(context.applicationContext.getSharedPreferences("hq_threads", Context.MODE_PRIVATE)).also { instance = it }
        }
    }
}

/** Gateway work for threads: start one, read one. */
object ThreadWire {
    /** Starts a thread under [anchor] in [chat] (hidden seed, the chat's folder); its stored id. */
    suspend fun start(chat: ChatSession, anchor: ChatMessage?): String {
        val s = chat.state.value
        val seed = ThreadSeed.rows(chat.messages, s.busy, anchor?.reactionTarget)
        val result = chat.gateway.call("session.create", ThreadRules.createParams(chat.profile, seed, s.model.cwd), 60_000)
        return ThreadRules.createdId(result)
    }

    /** A thread's newest stored rows, folded, and the anchor its seed names. */
    suspend fun read(chat: ChatSession, storedId: String, profile: String): Pair<List<ChatMessage>, Long?> {
        val q = listOf("profile" to profile, "limit" to "60", "order" to "latest", "include_compacted" to "true")
        val body = chat.gateway.http.json("GET", "/api/sessions/${java.net.URLEncoder.encode(storedId, "UTF-8").replace("+", "%20")}/messages", q)
        return ThreadRules.read(HistoryPage.parse(body, 60, 0).rows)
    }
}
