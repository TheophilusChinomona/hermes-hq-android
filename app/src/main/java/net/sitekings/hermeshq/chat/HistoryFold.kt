package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.chat.attachments.AttachmentHydration
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.model.RosterRules
import net.sitekings.hermeshq.model.settleTools
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.long
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str

/** A page of `GET /api/sessions/{id}/messages` (spec 03 §2.1). */
data class HistoryPage(
    val sessionId: String?,
    val rows: List<JsonObject>,
    val offset: Int,
    val returned: Int,
    val limit: Int,
    val hasMore: Boolean,
    val nextOffset: Int,
) {
    companion object {
        fun parse(body: JsonElement, requestedLimit: Int, requestedOffset: Int): HistoryPage {
            val o = body.asObj() ?: JsonObject(emptyMap())
            val rows = o.arr("messages")?.mapNotNull { it.asObj() } ?: emptyList()
            val p = o.obj("pagination")
            val offset = p?.int("offset") ?: requestedOffset
            val returned = p?.int("returned") ?: rows.size
            val limit = p?.int("limit") ?: requestedLimit
            val total = p?.int("total") ?: o.int("total")
            val hasMore = p?.bool("has_more") ?: o.bool("has_more")
                ?: total?.let { offset + returned < it }
                ?: (p != null && returned > 0 && returned * 2 >= limit)
            return HistoryPage(
                sessionId = o.str("session_id"),
                rows = rows,
                offset = offset,
                returned = returned,
                limit = limit,
                hasMore = hasMore,
                nextOffset = p?.int("next_offset") ?: (offset + rows.size),
            )
        }
    }
}

/**
 * Rows → messages (spec 03 §6.2): one assistant message per turn, tool results paired to their calls,
 * notice rows as centred system lines, hidden rows dropped.
 */
object HistoryFold {

    private val noticeKinds = setOf(
        "model_switch", "async_delegation_complete", "process_complete", "auto_continue",
        "personality_switch", "failed_turn", "scheduled_wake", "loop_wakeup", "plugin_card",
    )
    private val attachedContext = "--- Attached Context ---"
    private val contextWarnings = "--- Context Warnings ---"
    private val imageRef = Regex("""(?m)^@image:[^\n]*\n?""")
    private val leadingRef = Regex("""^(?:@(?:file|folder|url|image|tool|terminal):[^\n]*\n)+""")

    fun fold(rows: List<JsonObject>, pageSeq: Int = 0): List<ChatMessage> {
        val out = ArrayList<ChatMessage>()
        val pendingTools = ArrayList<Part.Tool>()
        var pendingRowCount = 0
        var pendingFirstRow: Long? = null
        var pendingTimestamp: Double? = null
        var active: Int? = null // index in out of the open assistant turn

        fun flushPending() {
            if (pendingTools.isEmpty()) return
            val a = active
            if (a != null) {
                val m = out[a]
                out[a] = m.copy(parts = m.parts + pendingTools, serverRowSpan = m.serverRowSpan + pendingRowCount)
            } else {
                out += ChatMessage(
                    id = pendingFirstRow?.let { "stored-row-$it-tools" } ?: "history-page-$pageSeq-${out.size}-tools",
                    role = Role.ASSISTANT,
                    parts = pendingTools.toList(),
                    timestamp = pendingTimestamp,
                    rowId = pendingFirstRow,
                    serverRowSpan = pendingRowCount,
                )
            }
            pendingTools.clear(); pendingRowCount = 0; pendingFirstRow = null; pendingTimestamp = null
        }

        rows.forEachIndexed { index, row ->
            val role = row.str("role") ?: return@forEachIndexed
            val rowId = (row.long("row_id") ?: row.long("id"))?.takeIf { it > 0 }
            val ts = row.double("timestamp")
            val meta = displayMetadata(row)
            val kind = row.str("display_kind")
            if (kind == "hidden") return@forEachIndexed

            if (role == "tool") {
                val callId = row.str("tool_call_id")
                val toolName = row.str("tool_name")
                val result = parseResult(row["display_content"] ?: row["content"])
                val trm = meta?.obj("tool_result_metadata")
                val isError = trm?.bool("error") == true
                fun complete(t: Part.Tool) = t.copy(
                    result = result, completedAt = ts, isError = isError || failed(result),
                    inlineDiff = trm?.str("inline_diff") ?: t.inlineDiff,
                )
                val pi = pendingTools.indexOfFirst { it.result == null && (if (callId != null) it.toolCallId == callId else it.toolName == toolName) }
                if (pi >= 0) {
                    pendingTools[pi] = complete(pendingTools[pi]); pendingRowCount++
                    return@forEachIndexed
                }
                for (mi in out.indices.reversed()) {
                    val m = out[mi]
                    if (m.role != Role.ASSISTANT) continue
                    val ti = m.parts.indexOfFirst { it is Part.Tool && it.result == null && (if (callId != null) it.toolCallId == callId else it.toolName == toolName) }
                    if (ti >= 0) {
                        val parts = m.parts.toMutableList()
                        parts[ti] = complete(parts[ti] as Part.Tool)
                        out[mi] = m.copy(parts = parts, serverRowSpan = m.serverRowSpan + 1)
                        return@forEachIndexed
                    }
                }
                // Orphan result: show it as its own step.
                pendingTools += Part.Tool(callId ?: "orphan-$index", toolName ?: "tool", result = result, completedAt = ts, isError = isError)
                pendingRowCount++
                if (pendingFirstRow == null) pendingFirstRow = rowId
                return@forEachIndexed
            }

            if (kind != null && kind in noticeKinds) {
                if (kind == "auto_continue") return@forEachIndexed
                flushPending(); active = null
                out += ChatMessage(
                    id = rowId?.let { "stored-row-$it-system" } ?: "history-page-$pageSeq-$index-system",
                    role = Role.SYSTEM, parts = listOf(Part.Text(noticeText(kind, row, meta))),
                    timestamp = ts, rowId = rowId, systemNotice = true,
                    pluginCard = if (kind == "plugin_card") net.sitekings.hermeshq.model.PluginCard.parse(meta?.get("plugin_card") ?: meta) else null,
                )
                return@forEachIndexed
            }

            var text = textFromUnknown(row["display_content"] ?: row["content"])
            when (role) {
                "user", "system" -> {
                    flushPending(); active = null
                    if (role == "user" && text.trimStart().startsWith("[Background process") && text.contains("heartbeat #")) return@forEachIndexed
                    val refs = ArrayList<String>()
                    if (role == "user") {
                        text.indexOf(attachedContext).takeIf { it >= 0 }?.let { text = text.substring(0, it) }
                        text.indexOf(contextWarnings).takeIf { it >= 0 }?.let { text = text.substring(0, it) }
                        imageRef.findAll(text).forEach { refs += it.value.trim() }
                        text = imageRef.replace(text, "").replace(Regex("""(?m)^\[screenshot\]\s*$"""), "")
                        leadingRef.find(text)?.let { m ->
                            m.value.lines().filter { it.isNotBlank() }.forEach { refs += it.trim() }
                            text = text.removeRange(m.range)
                        }
                        val (rest, extra) = AttachmentHydration.liftExtras(text, refs.any { it.startsWith("@image:") })
                        text = rest; refs += extra
                    }
                    val sender = if (role == "user") RosterRules.deliverySender(text) else null
                    if (sender != null) text = text.replace(Regex("""^\s*(?:\[\s*)?Message from (?:agent '[^']+'|🤖[^:\]]+)\]?:?\s*""", RegexOption.IGNORE_CASE), "")
                    text = text.trim()
                    if (text.isEmpty() && refs.isEmpty()) return@forEachIndexed
                    out += ChatMessage(
                        id = rowId?.let { "stored-row-$it-${if (role == "user") "user" else "system"}" } ?: "history-page-$pageSeq-$index-$role",
                        role = if (role == "user") Role.USER else Role.SYSTEM,
                        parts = if (text.isEmpty()) emptyList() else listOf(Part.Text(text, ts)),
                        timestamp = ts, rowId = rowId, attachmentRefs = refs,
                        systemNotice = role == "system", deliveryFrom = sender,
                        reactions = MessageReactions.fromRow(row),
                    )
                }
                "assistant" -> {
                    val parts = ArrayList<Part>()
                    reasoningOf(row)?.let { parts += Part.Reasoning(it) }
                    if (text.isBlank()) text = codexFinalText(row) ?: ""
                    if (text.isNotBlank()) parts += Part.Text(text.trim(), ts)
                    val calls = row.arr("tool_calls")?.mapIndexedNotNull { i, c -> toolCall(c.asObj() ?: return@mapIndexedNotNull null, i) } ?: emptyList()
                    if (text.isBlank() && calls.isNotEmpty() && parts.none { it is Part.Reasoning }) {
                        // Tool-only row: absorbed into the next prose row of this turn.
                        if (pendingFirstRow == null) { pendingFirstRow = rowId; pendingTimestamp = ts }
                        pendingTools += calls; pendingRowCount++
                        return@forEachIndexed
                    }
                    if (parts.isEmpty() && calls.isEmpty()) return@forEachIndexed
                    val a = active
                    if (a != null) {
                        val m = out[a]
                        out[a] = m.copy(
                            parts = m.parts + pendingTools + parts + calls, serverRowSpan = m.serverRowSpan + pendingRowCount + 1,
                            reactions = MessageReactions.merge(m.reactions, MessageReactions.fromRow(row)),
                            reactionRow = if (rowId != null && parts.any { it is Part.Text }) rowId else m.reactionRow,
                        )
                        pendingTools.clear(); pendingRowCount = 0; pendingFirstRow = null; pendingTimestamp = null
                    } else {
                        out += ChatMessage(
                            id = rowId?.let { "stored-row-$it-assistant" } ?: "history-page-$pageSeq-$index-assistant",
                            role = Role.ASSISTANT,
                            parts = pendingTools + parts + calls,
                            timestamp = listOfNotNull(pendingTimestamp, ts).minOrNull(),
                            rowId = rowId,
                            serverRowSpan = pendingRowCount + 1,
                            reactions = MessageReactions.fromRow(row),
                        )
                        pendingTools.clear(); pendingRowCount = 0; pendingFirstRow = null; pendingTimestamp = null
                        active = out.lastIndex
                    }
                }
            }
        }
        flushPending()
        // Pair results across rows first. A stored call left without a result is not proof of live work.
        return uniqueToolIds(out.filter { it.parts.isNotEmpty() || it.attachmentRefs.isNotEmpty() }.map { it.settleTools() })
    }

    private fun uniqueToolIds(messages: List<ChatMessage>): List<ChatMessage> = messages.map { m ->
        val seen = HashSet<String>()
        var changed = false
        val parts = m.parts.mapIndexed { i, p ->
            if (p is Part.Tool && !seen.add(p.toolCallId)) { changed = true; p.copy(toolCallId = "${p.toolCallId}-${m.id}-$i") } else p
        }
        if (changed) m.copy(parts = parts) else m
    }

    private fun toolCall(c: JsonObject, i: Int): Part.Tool {
        val fn = c.obj("function")
        val id = c.str("id") ?: c.str("tool_call_id") ?: "stored-tool-$i"
        val name = c.str("name") ?: c.str("tool_name") ?: fn?.str("name") ?: "tool"
        val rawArgs = fn?.get("arguments") ?: c["arguments"] ?: c["args"] ?: c["input"]
        val args: JsonElement? = when (rawArgs) {
            is JsonPrimitive -> rawArgs.asStr()?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() }
            is JsonObject -> rawArgs
            else -> null
        }
        return Part.Tool(id, name, argsText = args?.toString() ?: (rawArgs.asStr() ?: ""), args = args)
    }

    private fun reasoningOf(row: JsonObject): String? =
        listOf("display_reasoning", "reasoning", "reasoning_content", "reasoning_details")
            .firstNotNullOfOrNull { k -> row.str(k)?.takeIf { it.isNotBlank() && row[k] is JsonPrimitive } }

    private fun codexFinalText(row: JsonObject): String? =
        row.arr("codex_message_items")?.lastOrNull()?.let { textFromUnknown(it) }?.takeIf { it.isNotBlank() }

    private fun displayMetadata(row: JsonObject): JsonObject? = when (val m = row["display_metadata"]) {
        is JsonObject -> m
        is JsonPrimitive -> m.asStr()?.let { runCatching { HermesJson.parseToJsonElement(it).asObj() }.getOrNull() }
        else -> null
    }

    private fun noticeText(kind: String, row: JsonObject, meta: JsonObject?): String {
        val display = meta?.str("display_text")
        return when (kind) {
            "model_switch" -> meta?.str("model")?.let { "Model changed to ${it.substringAfterLast('/')}" } ?: "Model changed"
            "personality_switch" -> "Personality changed"
            "async_delegation_complete" -> display ?: meta?.int("task_count")?.let { "$it helper${if (it == 1) "" else "s"} finished" } ?: "Helpers finished"
            "process_complete" -> display ?: "Background process finished"
            "failed_turn" -> "This turn failed." + (meta?.str("error")?.let { " $it" } ?: "")
            "scheduled_wake" -> display ?: meta?.str("title") ?: "Scheduled check"
            "loop_wakeup" -> display ?: meta?.str("title") ?: "Loop wakeup"
            "plugin_card" -> display ?: meta?.str("text") ?: textFromUnknown(row["content"])
            else -> display ?: textFromUnknown(row["content"])
        }
    }

    fun textFromUnknown(e: JsonElement?): String = when (e) {
        null, is JsonNull -> ""
        is JsonPrimitive -> e.asStr() ?: ""
        is JsonArray -> e.joinToString("") { part ->
            val o = part.asObj()
            when {
                o == null -> textFromUnknown(part)
                o.str("type") == "image_url" -> ""
                else -> o.str("text") ?: o.str("output_text") ?: ""
            }
        }
        is JsonObject -> e.str("text") ?: e.str("output_text") ?: e.str("content") ?: e.str("message") ?: e.toString()
    }

    fun parseResult(e: JsonElement?): JsonElement? = when (e) {
        null, is JsonNull -> JsonPrimitive("")
        is JsonPrimitive -> {
            val s = e.asStr() ?: ""
            if (s.isBlank()) JsonPrimitive("") else runCatching { HermesJson.parseToJsonElement(s) }.getOrElse { JsonPrimitive(s) }
        }
        else -> e
    }

    /** `isError`, `success == false`, `ok == false` or an error message — unless success/ok is true (spec 03 §8.2). */
    fun failed(result: JsonElement?): Boolean {
        val o = result.asObj() ?: return false
        if (o.bool("success") == true || o.bool("ok") == true) return false
        if (o.bool("success") == false || o.bool("ok") == false) return true
        val err = o["error"]
        return err != null && err !is JsonNull && (err.asStr()?.isNotBlank() ?: true)
    }
}
