package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.SessionRow
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str

/**
 * The Sessions row's second line shows the chat's newest message (upstream HermesKit/Store/SessionStore+Latest.swift).
 * The sidebar's `preview` is the head of the FIRST user message (kept for untitled chats' titles), so each shown chat
 * whose activity moved has its newest user/assistant message read from the tail of `/api/sessions/{id}/messages` and
 * kept on the device until its activity moves again.
 */
data class SessionLatestMessage(
    /** The row's recency when this was read: a row whose activity moved since is read again. */
    val at: Double,
    val text: String,
    val role: String? = null,
    /** The row's `message_count` when read (`last_active` is a ~1-minute heartbeat; a reply can move only the count). */
    val count: Long? = null,
) {
    /** Still true for `row`: neither its activity nor its count moved. */
    fun covers(row: SessionRow): Boolean = at == row.recency && (count == null || count == row.messageCount)

    fun toJson(): JsonObject = buildJsonObject {
        put("at", at); put("text", text); role?.let { put("role", it) }; count?.let { put("count", it) }
    }

    companion object {
        fun fromJson(e: JsonElement?): SessionLatestMessage? {
            val o = e as? JsonObject ?: return null
            val at = (o["at"] as? JsonPrimitive)?.doubleOrNull ?: return null
            val text = o.str("text") ?: return null
            return SessionLatestMessage(at, text, o.str("role"), (o["count"] as? JsonPrimitive)?.longOrNull)
        }
    }
}

object SessionLatestRules {
    /** Rows read per pass, newest first (the rest keep the gateway's preview until they rise). */
    const val WINDOW = 60
    /** Reads in the air at once. */
    const val PARALLEL = 3
    /** Messages kept on the device. */
    const val KEEP = 400
    /** Rows asked for: enough to step past tool turns and an exact `[SILENT]` reply. */
    const val TAIL = 8

    private val silent = Regex("^\\[SILENT]$", RegexOption.IGNORE_CASE)
    /**
     * Hermes HQ's turn context after a typed message (upstream Hydration.turnContextRE, trailing blocks only): the
     * "(Hermes HQ: …)" line, `<memory-context>`, "[Proactivity]" to the end, an HQ note, the Bot Screen line.
     */
    private val turnContext = Regex(
        "(?:^|\\r?\\n)[ \\t]*(?:\\(Hermes HQ: [^\\n]*\\)|(?i:<\\s*memory-context\\s*>[\\s\\S]*?</\\s*memory-context\\s*>)" +
            "|\\[Proactivity(?: [^\\n\\]]+)?\\][ \\t]*\\r?\\n[\\s\\S]*|\\[Hermes HQ [^\\n\\]]*note, not from the person:[^\\n]*\\]" +
            "|Bot Screen: this profile's own headless desktop is [^\\n]*)\\s*$"
    )

    /** Removes trailing turn-context blocks, one after another. */
    fun strippingTurnContext(text: String): String {
        var s = text
        while (true) {
            val next = turnContext.replace(s, "")
            if (next == s) break
            s = next
        }
        return s.trimEnd()
    }
    private val taskSnapshot = Regex("^\\[(?:Task snapshot|Scheduled wake(?:-?up)?)\\b", RegexOption.IGNORE_CASE)

    /** The newest user/assistant message with words, skipping an exact `[SILENT]` reply; null when there is none. */
    fun latest(rows: List<JsonElement>): Pair<String, String>? {
        val ordered = rows.withIndex().sortedWith { a, b ->
            val ia = rowId(a.value); val ib = rowId(b.value)
            if (ia != null && ib != null && ia != ib) ib.compareTo(ia) else b.index.compareTo(a.index)
        }.map { it.value }
        for (e in ordered) {
            val row = e.asObj() ?: continue
            val role = row.str("role") ?: continue
            if (role != "user" && role != "assistant") continue
            val kind = row.str("display_kind")
            if (kind == "scheduled_wake" || kind == "loop_wakeup") continue
            val source = if (row["display_content"] is JsonPrimitive && (row["display_content"] as JsonPrimitive).isString) row["display_content"] else row["content"]
            // A user's parts lose their turn context one by one (upstream `strippingTurnContext(fromParts:)`).
            var raw = if (role == "user" && source is JsonArray) words(JsonArray(source.map { p ->
                val text = (p as? JsonObject)?.str("text")
                if (text != null) JsonObject(p + ("text" to JsonPrimitive(strippingTurnContext(text)))) else p
            })) else words(source)
            if (role == "user") {
                raw = strippingTurnContext(raw)
                // A photo's own words, or "Photo" (the chat hides its generated question; upstream AttachmentSender).
                if (hasImage(source)) raw = raw.trim().takeUnless { it.isEmpty() || it == DEFAULT_PHOTO_QUESTION } ?: "Photo"
                if (taskSnapshot.containsMatchIn(raw.trim())) continue
                if (net.sitekings.hermeshq.voice.VoiceChatRecord.isRecord(raw.trim())) continue // [voice record] its line is not a message to preview
            }
            val text = raw.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
            if (text.isEmpty() || (role == "assistant" && (silent.matches(text) || net.sitekings.hermeshq.voice.SilentWords.isSilent(text)))) continue
            return (if (text.length > 200) text.take(200) else text) to role
        }
        return null
    }

    /** The question sent with a photo that has no words of its own (upstream `AttachmentSender.defaultQuestion`). */
    const val DEFAULT_PHOTO_QUESTION = "What do you see in this image?"

    private fun hasImage(content: JsonElement?): Boolean = (content as? JsonArray)?.any { p ->
        (p as? JsonObject)?.str("type")?.let { it == "image_url" || it == "input_image" || it == "image" } == true
    } == true

    fun words(content: JsonElement?): String = when (content) {
        null -> ""
        is JsonPrimitive -> if (content.isString) content.content else ""
        is JsonArray -> content.mapNotNull { p ->
            (p as? JsonPrimitive)?.takeIf { it.isString }?.content ?: (p as? JsonObject)?.str("text")
        }.filter { it.isNotBlank() }.joinToString(" ")
        else -> ""
    }

    private fun rowId(e: JsonElement): Long? = ((e as? JsonObject)?.get("id") as? JsonPrimitive)?.let { p ->
        p.longOrNull ?: p.content.toLongOrNull()
    }

    /**
     * Which shown chats to read now: newest first, at most [WINDOW], skipping Bot Chats, empty chats, and those whose kept
     * message still covers them (or whose last read found nothing for the same activity).
     */
    fun candidates(rows: List<SessionRow>, kept: Map<String, SessionLatestMessage>, misses: Map<String, Pair<Double, Long>>,
                   inFlight: Set<String>): List<SessionRow> =
        rows.asSequence()
            .filter { it.messageCount != 0L && it.title?.trim() != net.sitekings.hermeshq.model.BOT_CHAT_TITLE }
            .sortedByDescending { it.recency }
            .take(WINDOW)
            .filter { r ->
                val key = r.profile + "/" + r.id
                key !in inFlight && kept[key]?.takeIf { it.role != null }?.covers(r) != true && misses[key] != (r.recency to r.messageCount)
            }
            .toList()
}
