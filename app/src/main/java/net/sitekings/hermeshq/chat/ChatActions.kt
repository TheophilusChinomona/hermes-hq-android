package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str
import java.time.Instant

/** How a message typed while a reply runs is sent (upstream `SendWhileBusy`): steer it, or queue it for after. */
enum class SendMode(val title: String, val detail: String) {
    AUTO("Send", "Send directly"),
    STEER("Steer", "Guide the current reply"),
    QUEUE("Queue", "Send when this reply finishes"),
}

/** The chat's model state (upstream `ModelMenuState`), read from `session.info` and the resume's `info`. */
data class ChatModelState(
    val model: String = "",
    val provider: String = "",
    val reasoningEffort: String = "",
    val fast: Boolean = false,
    val yolo: Boolean = false,
    val approvalMode: String = "",
    val cwd: String? = null,
) {
    /** The composer and title capsule's words ("Opus 4.5", "GPT 5.5 · Fast"); empty while unknown. */
    val pill: String get() = if (model.isBlank()) "" else ModelNames.pillLabel(model, fast)

    fun merged(info: JsonObject?): ChatModelState {
        info ?: return this
        return copy(
            model = info.str("model") ?: model,
            provider = info.str("provider") ?: provider,
            reasoningEffort = info.str("reasoning_effort") ?: reasoningEffort,
            fast = info.bool("fast") ?: fast,
            yolo = info.bool("yolo") ?: yolo,
            approvalMode = info.str("approval_mode")?.lowercase()?.takeIf { it.isNotBlank() } ?: approvalMode,
            cwd = info.str("cwd")?.takeIf { it.isNotBlank() } ?: cwd,
        )
    }
}

/** The Thinking slider's stops (upstream `ThinkingLevels`): off, then the scale. "Low · Thinks briefly". */
object ThinkingLevels {
    val stops = listOf("none") + ModelNames.reasoningEfforts
    private val words = mapOf(
        "none" to ("Off" to "Answers straight away"), "minimal" to ("Minimal" to "A moment's thought"), "low" to ("Low" to "Thinks briefly"),
        "medium" to ("Medium" to "Thinks it through"), "high" to ("High" to "Thinks hard"), "xhigh" to ("Extra High" to "Thinks very hard"),
        "max" to ("Max" to "As hard as it can"), "ultra" to ("Ultra" to "Goes all out"),
    )
    fun index(effort: String): Int = stops.indexOf(effort.lowercase()).let { if (it < 0) stops.indexOf("medium") else it }
    fun label(effort: String): String = (words[effort.lowercase()] ?: words["medium"]!!).let { "${it.first} · ${it.second}" }
}

/** A rewind's send (Edit, Regenerate, Rewind to Here): what it adds to `prompt.submit`, and the transcript to put back. */
class Rewind(val params: JsonObject, val snapshot: List<ChatMessage>)

/** Rewind addressing (upstream `RewindParams`): the user row, `confirm_truncate`, and every loaded row id. */
object RewindParams {
    fun make(beforeRowId: Long, loadedRowIds: List<Long>): JsonObject = buildJsonObject {
        put("truncate_before_row_id", beforeRowId)
        put("confirm_truncate", true)
        put("confirm_empty_truncate", true)
        put("rebind_survivor_row_ids", JsonArray(loadedRowIds.distinct().map { JsonPrimitive(it) }))
    }

    /** `survivor_row_id_map` {"old": new|null}; null maps a row away. */
    fun survivorMap(result: JsonElement?): Map<Long, Long?> {
        val map = result.asObj()?.get("survivor_row_id_map").asObj() ?: return emptyMap()
        return map.mapNotNull { (k, v) ->
            val old = k.toLongOrNull() ?: return@mapNotNull null
            old to (v as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toDoubleOrNull()?.toLong()
        }.toMap()
    }

    /** Text-bearing user and assistant messages up to and including [messageId] (`session.branch`'s `count`). */
    fun branchCount(messageId: String, messages: List<ChatMessage>): Int? {
        val index = messages.indexOfFirst { it.id == messageId }
        if (index < 0) return null
        return messages.take(index + 1).count {
            (it.role == ChatMessage.Role.USER || it.role == ChatMessage.Role.ASSISTANT) && it.parts.any { p -> p is Part.Text && p.text.isNotBlank() }
        }
    }
}

/** Export Chat (upstream `ChatExport`): the file name and the pretty JSON, keys in the web's order. */
object ChatExport {
    fun fileName(sessionId: String, title: String?): String {
        fun part(value: String): String {
            val out = StringBuilder()
            var dash = false
            for (c in value.trim().lowercase()) {
                if (c in 'a'..'z' || c in '0'..'9' || c == '.' || c == '_' || c == '-') { out.append(c); dash = false }
                else if (!dash) { out.append('-'); dash = true }
            }
            return out.toString().trim('-').take(48)
        }
        val name = title?.let(::part)?.takeIf { it.isNotEmpty() } ?: "session"
        val id = part(sessionId).take(8)
        return "$name-${id.ifEmpty { "session" }}.json"
    }

    fun payload(sessionId: String, title: String?, messages: List<JsonElement>, now: Instant = Instant.now()): String {
        fun enc(e: JsonElement) = e.toString()
        val t = title?.trim()?.takeIf { it.isNotEmpty() }
        val lines = ArrayList<String>()
        lines += "{"
        lines += "  \"exported_at\": ${enc(JsonPrimitive(now.toString()))},"
        lines += "  \"session_id\": ${enc(JsonPrimitive(sessionId))},"
        lines += "  \"title\": ${if (t == null) "null" else enc(JsonPrimitive(t))},"
        lines += "  \"session\": null,"
        lines += "  \"message_count\": ${messages.size},"
        lines += if (messages.isEmpty()) "  \"messages\": []" else "  \"messages\": [\n" + messages.joinToString(",\n") { "    " + enc(it) } + "\n  ]"
        lines += "}"
        return lines.joinToString("\n")
    }
}

/** Add Link (spec 3x-composer §4.2, upstream `LinkText`): a typed address as a link, and the ref it rides as. */
object LinkText {
    private val scheme = Regex("^[a-z][a-z\\d+.-]*://", RegexOption.IGNORE_CASE)
    private val host = Regex("^(?:[a-z\\d](?:[a-z\\d-]*[a-z\\d])?\\.)+[a-z]{2,}(?::\\d{1,5})?$", RegexOption.IGNORE_CASE)
    private val ipv4 = Regex("^(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d{1,5})?$")

    fun normalised(text: String): String {
        val t = text.trim()
        if (t.isEmpty() || t.any { it.isWhitespace() } || scheme.containsMatchIn(t) ||
            listOf("mailto:", "tel:", "data:", "blob:", "file:").any { t.lowercase().startsWith(it) }) return t
        val h = t.takeWhile { it != '/' && it != '?' && it != '#' }
        return if (host.matches(h) || ipv4.matches(h)) "https://$t" else t
    }

    fun isLink(text: String): Boolean = Regex("^https?://.+", RegexOption.IGNORE_CASE).matches(text)

    /** The refs first, one per line, a blank line, then the typed words. */
    fun withLinks(text: String, links: List<String>): String =
        if (links.isEmpty()) text else links.joinToString("\n") { "@url:" + refValue(it) } + if (text.isBlank()) "" else "\n\n$text"

    /** The chip's words: the URL without its scheme. */
    fun display(url: String): String = url.replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "")

    /** `formatRefValue`: bare unless it has whitespace or one of ()[]{}<>"'` ; backticks first, else double, else single quotes. */
    fun refValue(value: String): String {
        if (value.none { it.isWhitespace() || it in "()[]{}<>\"'`" }) return value
        if ('`' !in value) return "`$value`"
        if ('"' !in value) return "\"$value\""
        if ('\'' !in value) return "'$value'"
        return value
    }
}

/**
 * A message's hold menu (upstream `MessageMenuModel` in `ChatActionsModel.swift`, spec 1x-menus §9): tiles Copy (and
 * Edit on yours) or Copy · Read Aloud · Share on a reply; then Select Text, Regenerate (newest reply), Branch in New
 * Chat, Rewind to Here (yours), Send Again and Delete (your unconfirmed send). Read Aloud is the voice feature's, added
 * by its owner through the menu's extra items.
 */
object MessageActions {
    enum class Item { COPY, EDIT, SHARE, SELECT_TEXT, REGENERATE, BRANCH, STEPS, REWIND, RETRY, DELETE }
    enum class Kind { YOU, REPLY }

    data class Context(
        val latest: Boolean = false,
        val streaming: Boolean = false,
        val running: Boolean = false,
        val canEdit: Boolean = false,
        val canRewind: Boolean = false,
        val undelivered: Boolean = false,
        val offline: Boolean = false,
        /** The reply ran steps: Show Steps opens them. */
        val steps: Boolean = false,
    )

    data class Row(val id: Item, val title: String, val disabled: Boolean = false, val destructive: Boolean = false)

    private fun row(id: Item, title: String, c: Context, destructive: Boolean = false, writes: Boolean = false, waits: Boolean = false) =
        Row(id, title, destructive = destructive, disabled = when {
            c.streaming && id != Item.COPY && id != Item.SELECT_TEXT -> true
            waits && c.running -> true
            writes && c.offline -> true
            else -> false
        })

    fun kind(m: ChatMessage): Kind? = when {
        m.systemNotice || m.role == ChatMessage.Role.SYSTEM -> null
        m.parts.none { it is Part.Text && it.text.isNotBlank() } -> null
        m.role == ChatMessage.Role.USER -> Kind.YOU
        else -> Kind.REPLY
    }

    fun tiles(kind: Kind, c: Context): List<Row> = when (kind) {
        Kind.YOU -> listOf(row(Item.COPY, "Copy", c)) + if (c.canEdit) listOf(row(Item.EDIT, "Edit", c, writes = true)) else emptyList()
        Kind.REPLY -> listOf(row(Item.COPY, "Copy", c), row(Item.SHARE, "Share", c))
    }

    fun rows(kind: Kind, c: Context): List<Row> = buildList {
        add(row(Item.SELECT_TEXT, "Select Text", c))
        when (kind) {
            Kind.REPLY -> {
                if (c.latest) add(row(Item.REGENERATE, "Regenerate", c, writes = true, waits = true))
                add(row(Item.BRANCH, "Branch in New Chat", c, writes = true, waits = true))
                if (c.steps) add(row(Item.STEPS, "Show Steps", c))
            }
            Kind.YOU -> {
                if (c.canRewind) add(row(Item.REWIND, "Rewind to Here", c, destructive = true, writes = true))
                if (c.undelivered) {
                    add(row(Item.RETRY, "Send Again", c, writes = true))
                    add(row(Item.DELETE, "Delete", c, destructive = true))
                }
            }
        }
    }

    /** "<sender> · <model> · <when>": the model only when it isn't the chat's current one. */
    fun title(sender: String, model: String?, currentModel: String?, time: String): String =
        listOf(sender, model?.takeIf { it.isNotEmpty() && it != currentModel } ?: "", time).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** Find in chat (upstream `ChatFind`): case- and diacritic-insensitive, messages only (never slash output or notices). */
object ChatFind {
    private val marks = Regex("\\p{Mn}+")
    fun fold(s: String): String = marks.replace(java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD), "").lowercase()

    /** How many times the words occur, never overlapping. */
    fun occurrences(query: String, text: String): Int {
        val q = fold(query.trim())
        if (q.isEmpty()) return 0
        val t = fold(text)
        var n = 0
        var i = t.indexOf(q)
        while (i >= 0) { n++; i = t.indexOf(q, i + q.length) }
        return n
    }

    /** The ids of the messages holding the words, oldest first. */
    fun matches(query: String, messages: List<ChatMessage>, skip: Set<String> = emptySet()): List<String> =
        if (query.isBlank()) emptyList()
        else messages.filter { it.id !in skip && !it.systemNotice && it.role != ChatMessage.Role.SYSTEM && occurrences(query, findText(it)) > 0 }.map { it.id }

    /** [cards] A card's answer is found as its bubble reads ("Send it"), never by its wire words. */
    private fun findText(m: ChatMessage): String =
        if (m.role == ChatMessage.Role.USER) net.sitekings.hermeshq.chat.cards.CardWire.bubbleWords(m.text) ?: m.text else m.text

    fun countText(current: Int?, total: Int, query: String, hasOlder: Boolean = false): String = when {
        query.isBlank() -> ""
        total == 0 -> if (hasOlder) "No Results Yet" else "No Results"
        else -> "${(current ?: 0) + 1} of $total"
    }

    fun step(current: Int?, count: Int, forward: Boolean): Int? {
        if (count == 0) return null
        val c = current ?: return if (forward) 0 else count - 1
        return if (forward) (c + 1) % count else (c - 1 + count) % count
    }
}
