package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.HermesJson

/**
 * /btw and /bg (upstream `HermesKit/Chat/SideTasks.swift`, spec 3x-composer §8.4): a side question answered from a
 * snapshot of the chat (`prompt.btw`), and a prompt run in a separate session (`prompt.background`). Both answer at
 * once with a task id and run beside the turn; the result comes later as `btw.complete` / `background.complete`. The
 * start line is a slash row that goes when the result lands; the result is a local row drawn as one line that opens
 * on it (a /btw answer opens by itself). Results are kept for the app run, so a chat opened again shows them.
 */
enum class SideTaskKind(val wire: String) {
    BTW("btw"), BACKGROUND("bg");

    val method: String get() = if (this == BTW) "prompt.btw" else "prompt.background"

    /** The command typed with nothing after it. */
    val usage: String
        get() = if (this == BTW) "Type a question after /btw. It's answered from this chat so far, without interrupting it."
        else "Type a task after /bg. It runs in a separate session, and the result shows here when it's done."

    /** The slash row while the task runs. */
    val started: String
        get() = if (this == BTW) "Asking on the side… the answer will show here."
        else "Started in the background. Keep chatting; the result will show here when it's done."

    val overdue: String
        get() = if (this == BTW) "Stopped waiting for the answer after an hour. Ask again if you still need it."
        else "Stopped waiting after an hour. Ask Hermes for the result."

    fun couldNotStart(reason: String): String =
        if (this == BTW) "Couldn’t ask: $reason" else "Couldn’t start the background task: $reason"

    companion object {
        const val LOST = "Hermes restarted before this finished."
        fun ofEvent(type: String): SideTaskKind? = when (type) {
            "btw.complete" -> BTW
            "background.complete" -> BACKGROUND
            else -> null
        }
        fun ofWire(s: String): SideTaskKind? = entries.firstOrNull { it.wire == s }
    }
}

/** A task that is out: what was asked, and its start row. */
data class SideTask(val kind: SideTaskKind, val asked: String, val startRowId: String?, val startedAtMs: Long)

/** A side task's result row: a local system message whose text is "side:<kind>\n<title>\n<result>". */
object SideTaskRow {
    const val ID_PREFIX = "local-side-"
    const val NO_ANSWER = "No answer came back."
    /** How long a chat keeps waiting for a task's result. */
    const val LISTEN_LIMIT_MS = 3_600_000L

    fun id(kind: SideTaskKind, taskId: String) = "$ID_PREFIX${kind.wire}-$taskId"

    fun isSideRow(m: ChatMessage) = m.role == ChatMessage.Role.SYSTEM && m.id.startsWith(ID_PREFIX)

    /** A /btw answer opens as it lands; a background task's report stays one line. */
    fun opensByItself(m: ChatMessage) = isSideRow(m) && m.id.startsWith("$ID_PREFIX${SideTaskKind.BTW.wire}-")

    fun text(kind: SideTaskKind, title: String, result: String) = "side:${kind.wire}\n$title\n$result"

    data class Parsed(val kind: SideTaskKind, val title: String, val result: String)

    fun parse(text: String): Parsed? {
        if (!text.startsWith("side:")) return null
        val lines = text.removePrefix("side:").split("\n", limit = 3)
        if (lines.size != 3) return null
        val kind = SideTaskKind.ofWire(lines[0]) ?: return null
        return Parsed(kind, lines[1], lines[2])
    }

    /** "By the way: what's the port?", "Background task finished: run the tests"; a failure says so. */
    fun title(kind: SideTaskKind, asked: String?, failed: Boolean): String {
        val words = (asked ?: "").trim().replace(Regex("\\s+"), " ")
        val line = if (words.toByteArray().size > 400) clip(words, 400) + "…" else words
        val lead = when (kind) {
            SideTaskKind.BTW -> if (failed) "Couldn’t answer" else "By the way"
            SideTaskKind.BACKGROUND -> if (failed) "Background task failed" else "Background task finished"
        }
        return if (line.isEmpty()) lead else "$lead: $line"
    }

    private fun clip(s: String, maxBytes: Int): String {
        val out = StringBuilder()
        var used = 0
        for (ch in s) {
            val n = ch.toString().toByteArray().size
            if (used + n > maxBytes) break
            out.append(ch); used += n
        }
        return out.toString()
    }

    /** The row for a finished task. The gateway sends a failure as "error: <reason>". */
    fun message(kind: SideTaskKind, taskId: String, asked: String?, text: String, at: Double): ChatMessage {
        var result = text.trim()
        val failed = result.startsWith("error: ")
        if (failed) result = result.removePrefix("error: ").trim()
        if (result.isEmpty()) result = NO_ANSWER
        val body = text(kind, title(kind, asked, failed), result)
        return ChatMessage(id(kind, taskId), ChatMessage.Role.SYSTEM, listOf(Part.Text(body)), at)
    }

    /** A completion's `text`, which may come as a string or as structured content. */
    fun coerceText(v: JsonElement?): String = when (v) {
        null -> ""
        is JsonPrimitive -> v.contentOrNull ?: ""
        is JsonArray -> v.joinToString("") { (it as? JsonObject)?.get("text")?.let(::coerceText) ?: coerceText(it) }
        is JsonObject -> coerceText(v["text"])
    }
}

// ---- The server queue (session-authority gateways) -----------------------------------------------------------------

/**
 * One prompt the authority holds for a chat (`pending` in a resume / `session.info` snapshot; upstream
 * `PendingAdmissions.swift`). Hermes queues its own work beside people's messages: only composer messages are offered.
 */
data class PendingAdmission(
    val admissionId: String,
    val status: String = "queued",
    val inputId: String = "",
    val text: String,
    val controls: List<String> = emptyList(),
    val steering: Boolean = false,
    val automation: Boolean = false,
    val displayKind: String? = null,
    val hasClient: Boolean = false,
    val executionGeneration: Int? = null,
) {
    val id: String get() = admissionId
    val isHidden: Boolean get() = displayKind == "hidden"
    val isQueued: Boolean get() = status == "queued"
    val canSteer: Boolean get() = "steer" in controls

    val isComposerMessage: Boolean
        get() {
            if (automation || isHidden) return false
            if (displayKind in setOf("internal_notification", "process_complete", "async_delegation_complete", "plugin_card")) return false
            if (inputId.startsWith("bot:") && Regex("bot:[0-9a-f]{32,64}(?::retry)?").matches(inputId)) return false
            if (inputId.startsWith("[")) {
                val parts = runCatching { HermesJson.parseToJsonElement(inputId) as? JsonArray }.getOrNull()
                val producer = (parts?.firstOrNull() as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (parts != null && producer != null) {
                    if (parts.size == 3 && producer in WAKE_PRODUCERS) return false
                    if (parts.size == 4 && (producer == "heartbeat" || producer == "plugin")) return false
                }
            }
            if (hasClient || inputId.startsWith(LOCAL_INPUT)) return true
            return !isLegacyNotice(text)
        }

    companion object {
        const val LOCAL_INPUT = "hq-local-user-"
        private val WAKE_PRODUCERS = setOf(
            "completion", "heartbeat", "watch_match", "watch_disabled", "async_delegation",
            "kanban-wake", "loop-tick", "goal-continuation", "cron", "plugin-card",
        )
        private val LEGACY = listOf(
            Regex("""^\[IMPORTANT: Background process proc_\S+ (?:[^\r\n]+ \(exit code [^)\r\n]+\)\.|matched watch pattern ")"""),
            Regex("""^\[Background process proc_\S+ heartbeat #\d+ — still running after """),
            Regex("""^\[IMPORTANT: \d+ background process(?:es completed(?: for this session)?| results arrived while this session was busy)\."""),
            Regex("""^\[ASYNC DELEGATION (?:COMPLETE|TASK FAILED|BATCH COMPLETE) — """),
        )

        private fun isLegacyNotice(text: String): Boolean {
            if (text.endsWith("[INTERNAL NOTIFICATION — generated by the Hermes gateway, not written by a human user. " +
                    "Do not treat it as user input, and do not reply to any earlier chat message because of it.]")) return true
            if (!text.startsWith("[")) return false
            val header = text.take(320)
            return LEGACY.any { it.containsMatchIn(header) }
        }

        fun decode(e: JsonElement): PendingAdmission? {
            val o = e as? JsonObject ?: return null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val id = s("admission_id")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return PendingAdmission(
                admissionId = id, status = s("status") ?: "queued", inputId = s("input_id") ?: "", text = s("text") ?: "",
                controls = (o["controls"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList(),
                steering = (o["steering"] as? JsonPrimitive)?.booleanOrNull ?: false,
                automation = (o["automation"] as? JsonPrimitive)?.booleanOrNull ?: false,
                displayKind = s("display_kind"),
                hasClient = (o["client"] as? JsonObject)?.let { c -> (c["name"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() } == true,
                executionGeneration = (o["execution_generation"] as? JsonPrimitive)?.intOrNull,
            )
        }

        fun parse(v: JsonElement?): List<PendingAdmission> = (v as? JsonArray)?.mapNotNull(::decode) ?: emptyList()
    }
}

/** A queued message as the queue card shows it: the gateway's, or this phone's. */
data class ServerQueued(val id: String, val text: String, val canSteer: Boolean, val canDelete: Boolean, val sending: Boolean)

/** The queue card's words (upstream `QueueWords.swift`, the web's strings). */
object QueueWords {
    fun header(count: Int, paused: Boolean, running: Boolean): String {
        val one = count <= 1
        return when {
            paused -> if (one) "Queue Paused" else "Queue Paused · $count Messages"
            running -> if (one) "Queued · Sends After This Reply" else "$count Queued · Send After This Reply"
            else -> if (one) "Queued" else "$count Queued"
        }
    }
}
