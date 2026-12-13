package net.sitekings.hermeshq.model

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.long
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.arr

/** One Sessions-tab row (spec 02 §6). Times are unix seconds. */
data class SessionRow(
    val id: String,
    val title: String?,
    val preview: String?,
    val source: String?,
    val profile: String,
    val startedAt: Double,
    val lastActive: Double,
    val messageCount: Long,
    val model: String?,
    val pinned: Boolean,
    val unread: Boolean,
    val archived: Boolean,
    val slice: String,
    // [sessions] More of the stored row (upstream docs/spec/3x-sessions.md §3.1); every one optional.
    val cwd: String? = null,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val actualCostUsd: Double? = null,
    val estimatedCostUsd: Double? = null,
    val gitBranch: String? = null,
    val handoffPlatform: String? = null,
    val toolCallCount: Long = 0,
    val isActive: Boolean = false,
    /**
     * [read-sync] The gateway's read watermark (`last_read_at`, server seconds): when some device last read the chat. 0 =
     * marked unread; null = never read or marked anywhere (or a gateway that doesn't say). Upstream RosterSessions.swift.
     */
    val lastReadAt: Double? = null,
    /** The gateway keeps read state at all (its row carries `unread`): a read can be shared through it. */
    val sharesReads: Boolean = false,
    /** The gateway's own `unread` flag as listed; [unread] is what the list shows (AppModel lays device state over it). */
    val serverUnread: Boolean = false,
    /** The chat's newest user/assistant message, once read (SessionStore+Latest.swift); the row's second line. */
    val latest: String? = null,
    /** Lineage: earlier segments of a compacted chat (live work can still be keyed by one). */
    val lineageIds: List<String> = emptyList(),
    val lineageRootId: String? = null,
) {
    val displayTitle: String get() =
        title?.trim()?.takeIf { it.isNotEmpty() } ?: RosterRules.rowPreview(preview).takeIf { it.isNotEmpty() } ?: "Untitled Chat"
    val isBackgroundRun: Boolean get() = source in setOf("tool", "oneshot", "subagent", "kanban")
    val sortTime: Double get() = if (lastActive > 0) lastActive else startedAt
    /** The row's recency, seconds (`last_active || started_at`). */
    val recency: Double get() = if (lastActive > 0) lastActive else startedAt

    /**
     * [read-sync] The gateway's watermark says the chat was read, on some device, at or after its newest activity. Never
     * true for "marked unread" (0) or "never read anywhere" (null).
     */
    val readOnGateway: Boolean get() = lastReadAt?.let { it > 0 && it >= recency } ?: false

    /** Live work can still be keyed by a previous segment after compaction (`liveId(where:)`). */
    fun liveId(matches: (String) -> Boolean): String? {
        if (matches(id)) return id
        lineageIds.asReversed().firstOrNull(matches)?.let { return it }
        return lineageRootId?.takeIf(matches)
    }

    companion object {
        fun from(o: JsonObject, slice: String = "recents"): SessionRow? {
            val id = o.text("id")?.takeIf { it.isNotBlank() } ?: return null
            if (o.bool("hidden") == true) return null
            fun num(k: String) = o.double(k)?.takeIf { it.isFinite() && it >= 0 }
            return SessionRow(
                id = id,
                title = o.text("title"),
                preview = o.text("preview"),
                source = o.text("source"),
                profile = o.text("profile") ?: "default",
                startedAt = num("started_at") ?: 0.0,
                lastActive = num("last_active") ?: num("started_at") ?: 0.0,
                messageCount = o.long("message_count") ?: 0,
                model = o.text("model"),
                pinned = o.bool("pinned") == true,
                unread = o.bool("unread") == true,
                archived = o.bool("archived") == true,
                slice = slice,
                cwd = o.text("cwd")?.trim()?.takeIf { it.isNotEmpty() },
                inputTokens = num("input_tokens")?.toLong() ?: 0,
                outputTokens = num("output_tokens")?.toLong() ?: 0,
                actualCostUsd = num("actual_cost_usd"),
                estimatedCostUsd = num("estimated_cost_usd"),
                gitBranch = o.text("git_branch")?.trim()?.takeIf { it.isNotEmpty() },
                handoffPlatform = o.text("handoff_platform")?.trim()?.takeIf { it.isNotEmpty() },
                toolCallCount = num("tool_call_count")?.toLong() ?: 0,
                isActive = o.bool("is_active") == true,
                lastReadAt = o.double("last_read_at")?.takeIf { it.isFinite() && it >= 0 },
                sharesReads = o.bool("unread") != null,
                serverUnread = o.bool("unread") == true,
                lineageIds = o.arr("_lineage_ids")?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.takeIf { t -> t.isNotEmpty() } } ?: emptyList(),
                lineageRootId = o.text("_lineage_root_id")?.trim()?.takeIf { it.isNotEmpty() },
            )
        }
    }
}

/** `GET /api/profiles/sessions/sidebar` → rows from every slice, de-duplicated. */
fun parseSidebar(body: JsonElement): List<SessionRow> {
    val o = body.asObj() ?: return emptyList()
    val seen = HashSet<String>()
    return listOf("recents", "cron", "messaging").flatMap { slice ->
        o.obj(slice)?.arr("sessions")?.mapNotNull { it.asObj()?.let { r -> SessionRow.from(r, slice) } } ?: emptyList()
    }.filter { seen.add(it.profile + "/" + it.id) }
}
