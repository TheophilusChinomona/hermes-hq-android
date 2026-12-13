package net.sitekings.hermeshq.chat.cards

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.HermesJson
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * [proactive-deck] The "Tasks I could help with:" deck of hermes-hq-proactive (`proactive_task_deck`), ported from the
 * iPhone's HermesKit/Proactivity/ProactiveDeckCards.swift.
 *
 * What is drawn is what the plugin ADMITTED, never what the bot proposed: the cards come from the finished call's
 * result, with the plugin's own `card_id` on each. A call that is still running, failed, was refused (`ok: false`) or
 * has no result yet draws no card. Each card has Start and Hide:
 * - Start sends an ordinary message naming the card (`[Hermes HQ proactive pt-…: start]`, the title, `[Plan: …]`); the
 *   bubble shows only the title and the plugin injects the plan and records the start.
 * - Hide sends nothing to the chat and tells the plugin (`POST …/tasks/<id>/hide`).
 * Only the newest deck in a chat can be started; an older one settles ("Replaced by newer suggestions"), and so does a
 * card the plugin expired unanswered.
 */
object ProactiveDeckCards {
    const val TOOL = "proactive_task_deck"
    const val MAX_TASKS = 4
    const val DEFAULT_INTRO = "Tasks I could help with:"

    const val PLUGIN_ROUTE = "/api/plugins/hermes-hq-proactive"
    const val CARDS_PATH = "$PLUGIN_ROUTE/cards"
    const val STATES_PATH = "$PLUGIN_ROUTE/tasks/states"
    /** As many states as the plugin's `GET /tasks/states` returns (`limit=500`), and as many as the app keeps. */
    const val STATES_LIMIT = 500

    const val MARK_LEAD = "[Hermes HQ proactive "
    private const val PLAN_LEAD = "[Plan: "

    // The plugin's own bounds, in Python characters (code points).
    private const val TITLE_LIMIT = 90
    private const val PITCH_LIMIT = 320
    private const val PLAN_LIMIT = 1600
    private const val INTRO_LIMIT = 80
    private const val SOURCE_LIMIT = 80

    enum class CardStatus(val raw: String) { PENDING("pending"), STARTED("started"), HIDDEN("hidden"), EXPIRED("expired") }

    // ---- Hide feedback and Undo ----

    const val HIDDEN_WORDS = "Hidden · Fewer like this"
    const val UNDO_TITLE = "Undo"
    const val UNDO_FAILED_WORDS = "Couldn’t undo. It stays hidden."
    /** How long Undo stays offered, in milliseconds. */
    const val UNDO_MILLIS = 5_000L
    /** The plugin version that can take a Hide back (`POST /tasks/<id>/unhide`). */
    const val UNDO_HIDE_VERSION = "0.8.0-beta.1"

    /** Whether a plugin of [version] can undo a Hide; unknown or unreadable: no. */
    fun supportsUnhide(version: String?): Boolean {
        if (version.isNullOrEmpty()) return false
        return (net.sitekings.hermeshq.settings.ProLogic.compareVersions(version, UNDO_HIDE_VERSION) ?: return false) >= 0
    }

    /** `/api/plugins/hermes-hq-proactive/tasks/<id>/<action>` (start, hide, unhide). */
    fun taskPath(id: String, action: String): String = "$PLUGIN_ROUTE/tasks/${URLEncoder.encode(id, "UTF-8").replace("+", "%20")}/$action"

    // ---- Which deck is newest ----

    fun rowId(messageId: String, callId: String) = "$messageId|pdeck$callId"

    /** The row id of the newest admitted deck in [messages], nil with none: every other deck is older and settles. */
    fun newestDeckRowId(messages: List<ChatMessage>): String? {
        for (m in messages.asReversed()) {
            if (m.role != ChatMessage.Role.ASSISTANT) continue
            for (p in m.parts.asReversed()) if (p is Part.Tool && parse(p) != null) return rowId(m.id, p.toolCallId)
        }
        return null
    }

    /** The line a scheduled check-in leaves in chat, by its job and its body; nil for anything else. */
    fun checkInLine(job: String, body: String): Pair<String, String>? {
        val name = CardText.trim(job).lowercase()
        if (name != "proactivity" && name != "proactivity midday") return null
        var text = CardText.trim(body).lowercase()
        if (text.startsWith("proactivity ")) text = text.removePrefix("proactivity ")
        return when (text) {
            "check-in" -> "Proactivity" to (if (name == "proactivity midday") "Midday check-in" else "Morning check-in")
            "check-in (morning)" -> "Proactivity" to "Morning check-in"
            "check-in (midday)" -> "Proactivity" to "Midday check-in"
            "check-in (manual)" -> "Proactivity" to "Check-in you asked for"
            else -> null
        }
    }

    data class Task(
        /** The plugin's `card_id`, exactly as it wrote it. */
        val id: String,
        val title: String,
        val pitch: String,
        val actionPrompt: String,
        val icon: String,
        val category: String,
        /** Where the task came from, in a few words ("Calendar · Thu 10:00"). */
        val source: String? = null,
        val loopId: String? = null,
    )

    data class Deck(val id: String, val intro: String, val tasks: List<Task>) {
        companion object {
            fun of(intro: String, tasks: List<Task>): Deck? = if (tasks.isEmpty()) null else Deck(tasks.joinToString(",") { it.id }, intro, tasks)
        }
    }

    // ---- Text as the plugin's Python sees it ----

    /** Python's `str.isspace()`: Unicode White_Space plus the four separators U+001C…U+001F. */
    private fun isSpace(cp: Int): Boolean = cp in 0x09..0x0D || cp in 0x1C..0x20 || cp == 0x85 || cp == 0xA0 || cp == 0x1680 ||
        cp in 0x2000..0x200A || cp == 0x2028 || cp == 0x2029 || cp == 0x202F || cp == 0x205F || cp == 0x3000

    /** Python's `" ".join(text.split())`, worked on code points. */
    fun collapse(raw: String): String {
        val out = StringBuilder()
        var gap = false
        var i = 0
        while (i < raw.length) {
            val cp = raw.codePointAt(i)
            i += Character.charCount(cp)
            if (isSpace(cp)) { gap = out.isNotEmpty(); continue }
            if (gap) { out.append(' '); gap = false }
            out.appendCodePoint(cp)
        }
        return out.toString()
    }

    /** Python's `text[:count]`: the first [count] code points. */
    fun prefix(text: String, count: Int): String =
        if (text.codePointCount(0, text.length) <= count) text else text.substring(0, text.offsetByCodePoints(0, count))

    private fun scalars(text: String) = text.codePointCount(0, text.length)

    /** The plugin's `deck.card_id` for a proposed card (only used to pair a 0.5.0 answer with its proposals). */
    fun cardId(title: String, pitch: String): String {
        val norm = "${collapse(title).lowercase()}\n${collapse(pitch).lowercase()}"
        return "pt-" + MessageDigest.getInstance("SHA-256").digest(norm.toByteArray(Charsets.UTF_8)).take(5).joinToString("") { "%02x".format(it) }
    }

    /** An id that fits the Start mark and a URL path as it is: letters, digits, `_` and `-`. */
    fun isCardId(id: String): Boolean = id.isNotEmpty() && id.toByteArray(Charsets.UTF_8).size <= 64 &&
        id.all { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' || it == '_' || it == '-' }

    // ---- The finished call ----

    /** The deck to draw for a call: only a finished one whose result admitted cards. */
    fun parse(t: Part.Tool): Deck? {
        if (t.toolName != TOOL || t.isError || t.running || t.result == null) return null
        return admitted(CardText.args(t) ?: JsonObject(emptyMap()), t.result)
    }

    /**
     * The admitted deck in a finished call's result: 0.6.0 cards carry their words; 0.5.0 cards are paired with the
     * proposal in [args] they were made from; a result the history page cut short draws only when it still proves every
     * proposal was admitted. Anything else is nil.
     */
    fun admitted(args: JsonObject, result: JsonElement?): Deck? {
        if (result == null || result is JsonNull) return null
        if (result is JsonPrimitive) {
            if (!result.isString) return null
            val parsed = runCatching { HermesJson.parseToJsonElement(result.content) }.getOrNull()
            if (parsed is JsonObject) return admitted(args, parsed)
            return cut(result.content, args)
        }
        val record = result as? JsonObject ?: return null
        if (CardText.bool(record["ok"]) != true) return null
        val rows = CardText.arr(record["tasks"])?.takeIf { it.isNotEmpty() } ?: return null
        val proposals = proposed(args)
        val used = HashSet<Int>()
        val seen = HashSet<String>()
        val tasks = ArrayList<Task>()
        for (r in rows) {
            if (tasks.size >= MAX_TASKS) continue
            val row = CardText.obj(r) ?: continue
            val id = CardText.trim(CardText.str(row["card_id"]) ?: "")
            if (!isCardId(id) || id in seen) continue
            val title = prefix(collapse(CardText.str(row["title"]) ?: ""), TITLE_LIMIT)
            val pitch = prefix(collapse(CardText.str(row["pitch"]) ?: ""), PITCH_LIMIT)
            val task: Task
            if (pitch.isNotEmpty()) {
                if (title.isEmpty()) continue
                task = Task(id, title, pitch, plan(row), icon(row), category(row), source(row), loop(row))
            } else {
                // 0.5.0: the words are the proposal's. By the id first; else by a title only one proposal left has.
                var match = proposals.indices.firstOrNull { it !in used && proposals[it].id == id }
                if (match == null && title.isNotEmpty()) {
                    val same = proposals.indices.filter { it !in used && proposals[it].title == title }
                    if (same.size == 1) match = same[0]
                }
                match ?: continue
                used += match
                var t = proposals[match].copy(id = id)
                if (CardText.str(row["icon"]) != null) t = t.copy(icon = icon(row))
                if (CardText.str(row["category"]) != null) t = t.copy(category = category(row))
                task = t
            }
            seen += id
            tasks += task
        }
        val said = prefix(collapse(CardText.str(record["intro"]) ?: CardText.str(args["intro"]) ?: ""), INTRO_LIMIT)
        return Deck.of(said.ifEmpty { DEFAULT_INTRO }, tasks)
    }

    private val CUT_OK = Regex(""""ok"\s*:\s*true\s*[,}]""")
    private val CUT_SHOWN = Regex(""""shown"\s*:\s*(\d{1,3})\s*[,}]""")

    /** A result cut short: its header before `"tasks"` says `"ok": true` and how many were `shown`; all proposals or nothing. */
    private fun cut(text: String, args: JsonObject): Deck? {
        if (!CardText.dropLeadingWhite(text).startsWith("{")) return null
        val at = text.indexOf("\"tasks\"")
        val head = if (at >= 0) text.substring(0, at) else text
        if (CUT_OK.find(head) == null) return null
        val shown = CUT_SHOWN.find(head)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val proposals = proposed(args)
        if (CardText.arr(args["tasks"])?.size != shown || proposals.size != shown) return null
        val said = prefix(collapse(CardText.str(args["intro"]) ?: ""), INTRO_LIMIT)
        return Deck.of(said.ifEmpty { DEFAULT_INTRO }, proposals)
    }

    /** The cards the bot PROPOSED, cleaned as the plugin's `validate_tasks` cleans them. Never drawn as they are. */
    fun proposed(args: JsonObject): List<Task> {
        val rows = CardText.arr(args["tasks"]) ?: return emptyList()
        val tasks = ArrayList<Task>()
        val seen = HashSet<String>()
        for (r in rows.take(MAX_TASKS * 2)) {
            if (tasks.size >= MAX_TASKS) continue
            val row = CardText.obj(r) ?: continue
            val title = prefix(collapse(CardText.str(row["title"]) ?: ""), TITLE_LIMIT)
            val pitch = prefix(collapse(CardText.str(row["pitch"]) ?: CardText.str(row["summary"]) ?: ""), PITCH_LIMIT)
            if (scalars(title) < 4 || scalars(pitch) < 8) continue
            val id = cardId(title, pitch)
            if (!seen.add(id)) continue
            val steps = plan(row).ifEmpty { "$title. Context: $pitch" }
            tasks += Task(id, title, pitch, steps, icon(row), category(row), source(row), loop(row))
        }
        return tasks
    }

    private fun plan(row: JsonObject): String = prefix(CardText.trim(CardText.str(row["action_prompt"]) ?: CardText.str(row["suggested_action"]) ?: ""), PLAN_LIMIT)
    private fun icon(row: JsonObject): String = collapse(CardText.str(row["icon"]) ?: "").lowercase().ifEmpty { "lightbulb" }
    private fun category(row: JsonObject): String = collapse(CardText.str(row["category"]) ?: "").lowercase().ifEmpty { "prepared_draft" }
    private fun source(row: JsonObject): String? = prefix(collapse(CardText.str(row["source"]) ?: ""), SOURCE_LIMIT).ifEmpty { null }
    private fun loop(row: JsonObject): String? = collapse(CardText.str(row["loop_id"]) ?: "").ifEmpty { null }

    // ---- Start and the chat's state ----

    fun startMessage(task: Task): String {
        val lines = arrayListOf("$MARK_LEAD${task.id}: start]", task.title)
        val plan = collapse(task.actionPrompt)
        if (plan.isNotEmpty()) lines += "$PLAN_LEAD${CardText.prefix(plan, 1200)}]"
        return lines.joinToString("\n")
    }

    /** `(cardId, action)` from a message beginning `[Hermes HQ proactive <id>: start|hide]`. */
    fun action(text: String): Pair<String, String>? {
        val t = CardText.trim(text)
        if (!t.startsWith(MARK_LEAD)) return null
        val rest = t.substring(MARK_LEAD.length)
        val close = rest.indexOf(']')
        if (close < 0) return null
        val inside = rest.substring(0, close)
        val colon = inside.indexOf(':')
        if (colon < 0) return null
        val id = CardText.trimSpaces(inside.substring(0, colon))
        val kind = CardText.trimSpaces(inside.substring(colon + 1)).lowercase()
        if (id.isEmpty() || (kind != "start" && kind != "hide")) return null
        return id to kind
    }

    /** Your bubble's words for a Start: the card's title. */
    fun bubbleWords(text: String): String? {
        action(text) ?: return null
        return text.split("\n").drop(1).map(CardText::trimSpaces).firstOrNull { it.isNotEmpty() && !it.startsWith(PLAN_LEAD) } ?: "Started task"
    }

    /** Cards started in this chat's messages or waiting in the queue. */
    fun startedIds(messages: List<ChatMessage>, queued: List<String> = emptyList()): Set<String> {
        val ids = HashSet<String>()
        for (m in messages) if (m.role == ChatMessage.Role.USER) for (t in CardText.texts(m)) action(t)?.let { if (it.second == "start") ids += it.first }
        for (q in queued) action(q)?.let { if (it.second == "start") ids += it.first }
        return ids
    }

    /** `GET …/tasks/states`: the states, and whether the list is whole (fewer than [STATES_LIMIT]); nil when it isn't one. */
    fun parseStates(body: String): Pair<Map<String, CardStatus>, Boolean>? {
        val root = runCatching { HermesJson.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        val states = root["states"] as? JsonObject ?: return null
        val out = HashMap<String, CardStatus>()
        for ((id, raw) in states) {
            val s = CardText.str(raw)?.lowercase() ?: continue
            CardStatus.entries.firstOrNull { it.raw == s }?.let { out[id] = it }
        }
        return out to (states.size < STATES_LIMIT)
    }

    fun parseStatesResponse(body: String): Map<String, CardStatus> = parseStates(body)?.first ?: emptyMap()

    /** Hidden cards taken back on another device: listed as pending, or left out of a whole list. */
    fun takenBack(remote: Map<String, CardStatus>, complete: Boolean, settledHidden: Set<String>): Set<String> =
        settledHidden.filter { id -> when (remote[id]) { CardStatus.PENDING -> true; null -> complete; else -> false } }.toSet()

    /** The card's status in the answer to `POST /tasks/<id>/unhide` (`{"ok": true, "task": {…}}`). */
    fun unhiddenStatus(body: String): CardStatus? {
        val root = runCatching { HermesJson.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        val s = CardText.str((root["task"] as? JsonObject)?.get("status"))?.lowercase() ?: return null
        return CardStatus.entries.firstOrNull { it.raw == s }
    }

    // ---- Started and hidden cards, one bot ----

    /**
     * What you did with a bot's cards, kept on this device and merged with the plugin's record. Started is final: a
     * started card is never shown as hidden. Newest last; the oldest go past [STATES_LIMIT].
     */
    class States(started: List<String> = emptyList(), hidden: List<String> = emptyList(), expired: List<String> = emptyList()) {
        private val _started = ArrayList<String>()
        private val _hidden = ArrayList<String>()
        private val _expired = ArrayList<String>()
        val started: List<String> get() = _started
        val hidden: List<String> get() = _hidden
        val expired: List<String> get() = _expired

        init { started.forEach(::start); hidden.forEach(::hide); expired.forEach(::expire) }

        private fun cap(list: ArrayList<String>) { while (list.size > STATES_LIMIT) list.removeAt(0) }

        fun start(id: String): Boolean {
            val wasHidden = _hidden.remove(id)
            val wasExpired = _expired.remove(id)
            if (id in _started) return wasHidden || wasExpired
            _started += id; cap(_started)
            return true
        }

        fun hide(id: String): Boolean {
            if (id in _started || id in _hidden) return false
            _hidden += id; cap(_hidden)
            return true
        }

        fun unhide(id: String): Boolean = _hidden.remove(id)

        fun expire(id: String): Boolean {
            if (id in _started || id in _hidden || id in _expired) return false
            _expired += id; cap(_expired)
            return true
        }

        /** The plugin's record merged in, ids sorted so two devices end the same; PENDING changes nothing. */
        fun merge(remote: Map<String, CardStatus>): Boolean {
            var changed = false
            for (id in remote.keys.sorted()) when (remote[id]) {
                CardStatus.STARTED -> if (start(id)) changed = true
                CardStatus.HIDDEN -> if (hide(id)) changed = true
                CardStatus.EXPIRED -> if (expire(id)) changed = true
                else -> Unit
            }
            return changed
        }

        fun copy() = States(_started, _hidden, _expired)
        override fun equals(other: Any?) = other is States && other._started == _started && other._hidden == _hidden && other._expired == _expired
        override fun hashCode() = listOf(_started, _hidden, _expired).hashCode()
    }

    /** One thing done to a card that the plugin has not confirmed hearing yet. */
    data class PendingAction(val id: String, val start: Boolean) {
        val stored: String get() = "${if (start) "start" else "hide"}:$id"

        companion object {
            fun of(stored: String): PendingAction? {
                val colon = stored.indexOf(':')
                if (colon < 0) return null
                val kind = stored.substring(0, colon); val id = stored.substring(colon + 1)
                if ((kind != "start" && kind != "hide") || !isCardId(id)) return null
                return PendingAction(id, kind == "start")
            }
        }
    }

    /** [action] added to what still has to reach the plugin: once per card, a Start in place of a Hide, never a Hide after a Start. */
    fun queueing(action: PendingAction, waiting: List<PendingAction>): List<PendingAction> {
        if (waiting.any { it.id == action.id && (it.start || !action.start) }) return waiting
        val out = waiting.filter { it.id != action.id } + action
        return if (out.size > STATES_LIMIT) out.drop(out.size - STATES_LIMIT) else out
    }

    // ---- The deck's row ----

    /** What the chat's decks are drawn with: done cards, which deck is newest, and the Hide pill's Undo. */
    data class RowsInput(
        val startedIds: Set<String> = emptySet(),
        val hiddenIds: Set<String> = emptySet(),
        val expiredIds: Set<String> = emptySet(),
        val newestDeck: String? = null,
        val undoId: String? = null,
        val canUndo: Boolean = false,
    )

    enum class Settled { STARTED, HIDDEN, OUTDATED }

    data class Row(
        val deck: Deck,
        val rowId: String,
        val startedIds: Set<String>,
        val hiddenIds: Set<String>,
        val expiredIds: Set<String> = emptySet(),
        /** A newer deck came after this one: nothing here can be started. */
        val superseded: Boolean = false,
        val undoId: String? = null,
        val canUndo: Boolean = false,
    ) {
        val pendingTasks: List<Task> get() = if (superseded) emptyList() else deck.tasks.filter { it.id !in startedIds && it.id !in hiddenIds && it.id !in expiredIds }
        val startedTasks: List<Task> get() = deck.tasks.filter { it.id in startedIds }
        val hiddenCount: Int get() = deck.tasks.count { it.id in hiddenIds && it.id !in startedIds }
        val allHandled: Boolean get() = pendingTasks.isEmpty()
        val settled: Settled? get() = when {
            !allHandled -> null
            startedTasks.isNotEmpty() -> Settled.STARTED
            superseded && hiddenCount < deck.tasks.size -> Settled.OUTDATED
            hiddenCount > 0 -> Settled.HIDDEN
            else -> Settled.OUTDATED
        }

        companion object {
            fun of(deck: Deck, rowId: String, input: RowsInput): Row {
                val ids = deck.tasks.map { it.id }.toSet()
                // Only the newest deck stays live; no newest known: live.
                val superseded = input.newestDeck?.let { it != rowId } ?: false
                return Row(
                    deck, rowId, input.startedIds intersect ids, input.hiddenIds intersect ids, input.expiredIds intersect ids, superseded,
                    undoId = if (superseded) null else input.undoId?.takeIf { it in ids }, canUndo = !superseded && input.canUndo,
                )
            }
        }
    }

    /** The settled pill: "Task hidden", "Tasks hidden", "Started: <title> · 2 hidden", or why an untouched deck settled. */
    fun settledLabel(row: Row): String {
        val started = row.startedTasks
        val hidden = row.hiddenCount
        val lead = when {
            started.size == 1 -> "Started: ${started[0].title}"
            started.size > 1 -> "Started ${started.size} tasks"
            hidden > 0 && row.settled != Settled.OUTDATED -> return if (hidden == 1) "Task hidden" else "Tasks hidden"
            else -> return if (row.superseded) "Replaced by newer suggestions" else "No longer current"
        }
        return if (hidden > 0) "$lead · $hidden hidden" else lead
    }

    /** The pill right after a Hide: "Hidden · Fewer like this", with " · Undo" when it can be taken back. */
    fun undoLabel(row: Row): String = if (row.canUndo) "$HIDDEN_WORDS · $UNDO_TITLE" else HIDDEN_WORDS

    /** The card's header words: where the task came from, else the deck's intro without its colon. */
    fun headerWords(task: Task, intro: String): Pair<String, String> {
        val source = task.source?.let(CardText::trim)
        if (source.isNullOrEmpty()) {
            var words = CardText.trim(intro).ifEmpty { DEFAULT_INTRO }
            while (words.endsWith(":")) words = words.dropLast(1)
            return words to ""
        }
        val parts = source.split(" · ")
        return parts[0] to (if (parts.size > 1) " · " + parts.drop(1).joinToString(" · ") else "")
    }
}
