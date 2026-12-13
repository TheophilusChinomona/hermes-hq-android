package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.obj

/**
 * The chat's activity shelf values (upstream `HermesKit/Activity/{ActivityModels,SubagentRules,TeammateWaits}.swift`,
 * `HermesKit/Chat/ChatGatewayExtras.swift` BackgroundProcess): a chat's helpers (subagents), its background commands
 * and the teammates its bot is waiting on. Pure value code, unit tested alone; live state only, never written to disk.
 */

// ---- Helpers (subagents) -----------------------------------------------------------------------------------------

enum class SubagentStatus(val wire: String) {
    COMPLETED("completed"), FAILED("failed"), INTERRUPTED("interrupted"), QUEUED("queued"), RUNNING("running");

    val isTerminal: Boolean get() = this == COMPLETED || this == FAILED || this == INTERRUPTED
    val isLive: Boolean get() = this == RUNNING || this == QUEUED
}

data class SubagentStreamEntry(val at: Double, val isError: Boolean, val kind: Kind, val text: String) {
    enum class Kind { PROGRESS, SUMMARY, THINKING, TOOL }
}

data class SubagentProgress(
    val id: String,
    val parentId: String? = null,
    val goal: String,
    /** The child's own stored session id. */
    val sessionId: String? = null,
    val delegationId: String? = null,
    val model: String? = null,
    val status: SubagentStatus,
    val taskCount: Int = 1,
    val taskIndex: Int = 0,
    /** Seconds since 1970. */
    val startedAt: Double,
    val updatedAt: Double,
    val durationSeconds: Double? = null,
    val inputTokens: Double? = null,
    val outputTokens: Double? = null,
    val toolCount: Double? = null,
    val filesRead: List<String> = emptyList(),
    val filesWritten: List<String> = emptyList(),
    /** Newest last, at most [SubagentRules.MAX_STREAM]. */
    val stream: List<SubagentStreamEntry> = emptyList(),
    val summary: String? = null,
    /** The tool running now; cleared on a terminal status. */
    val currentTool: String? = null,
    val routeLabel: String? = null,
) {
    val isLive: Boolean get() = status.isLive
}

/** `subagent.tail` for one child. */
data class SubagentTail(val available: Boolean, val text: String, val truncated: Boolean) {
    companion object {
        fun decode(json: JsonElement?): SubagentTail? {
            val o = json.asObj() ?: return null
            return SubagentTail(ActivityJson.bool(o["available"]) == true, ActivityJson.str(o["text"]), ActivityJson.bool(o["truncated"]) == true)
        }
    }
}

internal object ActivityJson {
    /** A string value, else "" (never a number). */
    fun str(v: JsonElement?): String = (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: ""
    fun num(v: JsonElement?): Double? = (v as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
    fun bool(v: JsonElement?): Boolean? = (v as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    fun truthy(v: JsonElement?): Boolean {
        val p = v as? JsonPrimitive ?: return v is JsonObject || (v is JsonArray && v.isNotEmpty())
        if (p.isString) return p.content.isNotEmpty()
        p.booleanOrNull?.let { return it }
        p.doubleOrNull?.let { return it != 0.0 }
        return false
    }
    fun strings(v: JsonElement?): List<String> = (v as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()
    /** JS `String(n)`: 2 → "2", 2.5 → "2.5". */
    fun jsNumber(d: Double): String = if (d == Math.floor(d) && !d.isInfinite()) d.toLong().toString() else d.toString()
}

/** The roster rules (`toProgress`, `asStatus`, `formatTool`, the stream), a port of the iOS SubagentRules. */
object SubagentRules {
    const val MAX_STREAM = 24
    const val PREVIEW_MAX = 220
    const val TOOL_PREVIEW_MAX = 96

    /** The gateway's id, else `<parent or root>:<task index>:<goal>`. */
    fun idOf(p: JsonObject): String {
        ActivityJson.str(p["subagent_id"]).takeIf { it.isNotEmpty() }?.let { return it }
        val parent = ActivityJson.str(p["parent_id"])
        val index = ActivityJson.num(p["task_index"])?.let(ActivityJson::jsNumber) ?: "0"
        return "${parent.ifEmpty { "root" }}:$index:${ActivityJson.str(p["goal"])}"
    }

    /** timeout/error → failed, cancelled → interrupted; a completion with anything else fails closed. */
    fun status(value: JsonElement?, terminalEvent: Boolean): SubagentStatus = when (ActivityJson.str(value)) {
        "completed" -> SubagentStatus.COMPLETED
        "failed", "timeout", "error" -> SubagentStatus.FAILED
        "interrupted", "cancelled", "canceled" -> SubagentStatus.INTERRUPTED
        "queued" -> if (terminalEvent) SubagentStatus.FAILED else SubagentStatus.QUEUED
        else -> if (terminalEvent) SubagentStatus.FAILED else SubagentStatus.RUNNING
    }

    /** Whitespace collapsed, at most [max] characters with "…". */
    fun compact(text: String, max: Int = PREVIEW_MAX): String {
        val line = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        if (line.isEmpty()) return ""
        return if (line.length > max) line.take(max - 1) + "…" else line
    }

    /** `read_file` → "Read File"; with a preview: `Read File("CHANGELOG.md")`. */
    fun formatTool(name: String, preview: String = ""): String {
        val words = name.split('_').filter { it.isNotEmpty() }.map { it.replaceFirstChar { c -> c.uppercaseChar() } }
        val label = if (words.isEmpty()) name else words.joinToString(" ")
        val snippet = compact(preview, TOOL_PREVIEW_MAX)
        return if (snippet.isEmpty()) label else "$label(\"$snippet\")"
    }

    fun timeoutSummary(p: JsonObject): String {
        if (ActivityJson.str(p["status"]) != "timeout") return ""
        return "Timed out after ${ActivityJson.num(p["duration_seconds"])?.let(ActivityJson::jsNumber) ?: "?"}s"
    }

    fun stream(p: JsonObject, status: SubagentStatus, eventType: String, at: Double): List<SubagentStreamEntry> {
        val out = ArrayList<SubagentStreamEntry>()
        val tool = ActivityJson.str(p["tool_name"])
        val toolPreview = ActivityJson.str(p["tool_preview"])
        val rawText = ActivityJson.str(p["text"])
        val preview = toolPreview.ifEmpty { rawText }
        val text = compact(rawText.ifEmpty { preview })
        val isError = ActivityJson.truthy(p["error"])
        (p["output_tail"] as? JsonArray)?.forEach { item ->
            val e = item as? JsonObject ?: return@forEach
            val tailTool = ActivityJson.str(e["tool"])
            val tailPreview = ActivityJson.str(e["preview"])
            val line = if (tailTool.isEmpty()) compact(tailPreview) else formatTool(tailTool, tailPreview)
            if (line.isNotEmpty()) out += SubagentStreamEntry(at, ActivityJson.bool(e["is_error"]) == true,
                if (tailTool.isEmpty()) SubagentStreamEntry.Kind.PROGRESS else SubagentStreamEntry.Kind.TOOL, line)
        }
        if (tool.isNotEmpty()) out += SubagentStreamEntry(at, isError, SubagentStreamEntry.Kind.TOOL, formatTool(tool, preview))
        if (eventType == "subagent.progress" && text.isNotEmpty()) out += SubagentStreamEntry(at, isError, SubagentStreamEntry.Kind.PROGRESS, text)
        if (eventType == "subagent.thinking" && text.isNotEmpty()) out += SubagentStreamEntry(at, false, SubagentStreamEntry.Kind.THINKING, text)
        val summary = compact(listOf(ActivityJson.str(p["summary"]), ActivityJson.str(p["error"]), rawText, timeoutSummary(p)).firstOrNull { it.isNotEmpty() } ?: "")
        if (status.isTerminal && summary.isNotEmpty()) out += SubagentStreamEntry(at, status == SubagentStatus.FAILED, SubagentStreamEntry.Kind.SUMMARY, summary)
        return out
    }

    /** A repeat of the last entry is not appended; at most [MAX_STREAM] entries. */
    fun append(stream: List<SubagentStreamEntry>, entry: SubagentStreamEntry): List<SubagentStreamEntry> {
        val last = stream.lastOrNull()
        if (last != null && last.kind == entry.kind && last.text == entry.text && last.isError == entry.isError) return stream
        return (stream + entry).takeLast(MAX_STREAM)
    }

    /** One event (or roster entry) merged over the previous row. */
    fun toProgress(p: JsonObject, prev: SubagentProgress?, eventType: String, now: Double): SubagentProgress {
        val status = status(p["status"], eventType == "subagent.complete")
        val tool = ActivityJson.str(p["tool_name"])
        val stream = stream(p, status, eventType, now).fold(prev?.stream ?: emptyList(), ::append)
        val filesRead = ActivityJson.strings(p["files_read"])
        val filesWritten = ActivityJson.strings(p["files_written"])
        fun nonEmpty(s: String?) = s?.takeIf { it.isNotEmpty() }
        val route = p.obj("route") ?: JsonObject(emptyMap())
        return SubagentProgress(
            id = prev?.id ?: idOf(p),
            parentId = nonEmpty(ActivityJson.str(p["parent_id"])) ?: prev?.parentId,
            goal = nonEmpty(ActivityJson.str(p["goal"])) ?: nonEmpty(prev?.goal) ?: "Helper",
            sessionId = nonEmpty(ActivityJson.str(p["child_session_id"])) ?: prev?.sessionId,
            delegationId = nonEmpty(ActivityJson.str(p["delegation_id"])) ?: prev?.delegationId,
            model = nonEmpty(ActivityJson.str(p["model"])) ?: nonEmpty(ActivityJson.str(route["model"])) ?: prev?.model,
            status = status,
            taskCount = ActivityJson.num(p["task_count"])?.toInt() ?: prev?.taskCount ?: 1,
            taskIndex = ActivityJson.num(p["task_index"])?.toInt() ?: prev?.taskIndex ?: 0,
            startedAt = prev?.startedAt ?: now,
            updatedAt = now,
            durationSeconds = ActivityJson.num(p["duration_seconds"]) ?: prev?.durationSeconds,
            inputTokens = ActivityJson.num(p["input_tokens"]) ?: prev?.inputTokens,
            outputTokens = ActivityJson.num(p["output_tokens"]) ?: prev?.outputTokens,
            toolCount = ActivityJson.num(p["tool_count"]) ?: prev?.toolCount,
            filesRead = filesRead.ifEmpty { prev?.filesRead ?: emptyList() },
            filesWritten = filesWritten.ifEmpty { prev?.filesWritten ?: emptyList() },
            stream = stream,
            summary = nonEmpty(ActivityJson.str(p["summary"])) ?: nonEmpty(ActivityJson.str(p["error"])) ?: nonEmpty(timeoutSummary(p)) ?: prev?.summary,
            currentTool = if (status.isTerminal) null else nonEmpty(tool) ?: prev?.currentTool,
            routeLabel = nonEmpty(ActivityJson.str(p["route_label"])) ?: nonEmpty(ActivityJson.str(route["label"]))
                ?: nonEmpty(ActivityJson.str(p["option"])) ?: nonEmpty(ActivityJson.str(p["profile"])) ?: prev?.routeLabel,
        )
    }

    /** The line a helper's row shows under its goal: what it does now, its last step, or how it ended. */
    fun rowDetail(s: SubagentProgress): String = when {
        s.status == SubagentStatus.QUEUED -> "Waiting to start"
        s.status.isTerminal -> s.summary?.let { compact(it, 120) } ?: statusWord(s.status)
        else -> s.currentTool?.let { "Using ${formatTool(it)}" } ?: s.stream.lastOrNull()?.text?.let { compact(it, 120) } ?: "Working…"
    }

    fun statusWord(status: SubagentStatus): String = when (status) {
        SubagentStatus.COMPLETED -> "Finished"
        SubagentStatus.FAILED -> "Failed"
        SubagentStatus.INTERRUPTED -> "Stopped"
        SubagentStatus.QUEUED -> "Queued"
        SubagentStatus.RUNNING -> "Working"
    }
}

/** One chat's helpers plus the ids it retired; every mutation says whether anything changed. */
data class SubagentRoster(val items: List<SubagentProgress> = emptyList(), val retired: Set<String> = emptySet()) {
    val liveCount: Int get() = items.count { it.isLive }

    private fun replaced(next: List<SubagentProgress>) = SubagentRoster(next, retired + items.filter { it.status.isTerminal }.map { it.id })

    /** `upsertSubagent`: creates only when [create] (spawn_requested / start); terminal rows are frozen. */
    fun upsert(p: JsonObject, create: Boolean, eventType: String, now: Double): SubagentRoster? {
        val id = SubagentRules.idOf(p)
        val index = items.indexOfFirst { it.id == id }
        if (id in retired || (index < 0 && !create)) return null
        val prev = items.getOrNull(index)
        if (prev != null && prev.status.isTerminal) return null
        val next = SubagentRules.toProgress(p, prev, eventType, now)
        return replaced(if (index >= 0) items.toMutableList().also { it[index] = next } else items + next)
    }

    /** A new turn (`message.start`): keep running / queued rows. */
    fun pruneFinished(): SubagentRoster? {
        val next = items.filter { it.isLive }
        return if (next.size == items.size) null else replaced(next)
    }

    /** `subagent.list`: keep terminal rows and listed ones, merging each listed child. */
    fun reconcile(children: List<JsonObject>, now: Double): SubagentRoster? {
        val ids = children.map { ActivityJson.str(it["subagent_id"]) }.filter { it.isNotEmpty() }.toSet()
        val next = items.filter { it.status.isTerminal || it.id in ids }.toMutableList()
        for (payload in children) {
            val id = ActivityJson.str(payload["subagent_id"])
            if (id.isEmpty() || id in retired) continue
            val index = next.indexOfFirst { it.id == id }
            val prev = next.getOrNull(index)
            if (prev != null && prev.status.isTerminal) continue
            var projected = SubagentRules.toProgress(payload, prev, "", now)
            val started = ActivityJson.num(payload["started_at"]) ?: 0.0
            projected = projected.copy(startedAt = if (started != 0.0) started else prev?.startedAt ?: projected.startedAt)
            val lastTool = ActivityJson.str(payload["last_tool"])
            val formatted = if (lastTool.isEmpty()) "" else SubagentRules.formatTool(lastTool)
            val progressed = prev != null && (projected.toolCount != prev.toolCount || projected.status != prev.status ||
                (formatted.isNotEmpty() && prev.stream.lastOrNull()?.kind == SubagentStreamEntry.Kind.TOOL && prev.stream.lastOrNull()?.text != formatted))
            projected = projected.copy(updatedAt = if (progressed) now else prev?.updatedAt ?: projected.startedAt)
            if (formatted.isNotEmpty() && (projected.stream.isEmpty() || progressed)) {
                projected = projected.copy(stream = SubagentRules.append(projected.stream, SubagentStreamEntry(projected.updatedAt, false, SubagentStreamEntry.Kind.TOOL, formatted)))
            }
            if (index >= 0) next[index] = projected else next += projected
        }
        return if (next == items) null else replaced(next)
    }

    /** Stop: everything goes, retirements included. */
    fun clear(): SubagentRoster? = if (items.isEmpty() && retired.isEmpty()) null else SubagentRoster()
}

// ---- Background commands -----------------------------------------------------------------------------------------

/** One of the chat's background processes as `process.list` reports it. */
data class BackgroundProcess(
    val id: String,
    val command: String,
    val status: String,
    val uptimeSeconds: Int? = null,
    val exitCode: Int? = null,
    val tail: String = "",
    val cwd: String? = null,
    val pid: Int? = null,
    val watchPatterns: List<String> = emptyList(),
    val watchHit: String? = null,
) {
    val isRunning: Boolean get() = status == "running"

    companion object {
        /** `process.list`'s `processes` (or a bare array); rows without an id are left out. */
        fun list(json: JsonElement?): List<BackgroundProcess> {
            val rows = json.asObj()?.arr("processes") ?: (json as? JsonArray) ?: return emptyList()
            return rows.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && o[k] !is kotlinx.serialization.json.JsonNull }
                val id = s("session_id") ?: s("id") ?: return@mapNotNull null
                BackgroundProcess(
                    id = id, command = s("command") ?: "", status = s("status") ?: "running",
                    uptimeSeconds = ActivityJson.num(o["uptime_seconds"])?.takeIf { it >= 0 }?.toInt(),
                    exitCode = ActivityJson.num(o["exit_code"])?.toInt(),
                    tail = s("output_tail") ?: s("output_preview") ?: "", cwd = s("cwd"), pid = ActivityJson.num(o["pid"])?.toInt(),
                    watchPatterns = ActivityJson.strings(o["watch_patterns"]).filter { it.isNotBlank() }, watchHit = s("watch_hit"),
                )
            }
        }

        /** "12s", "4m 05s", "1h 02m". */
        fun uptime(seconds: Int): String = when {
            seconds < 60 -> "${seconds}s"
            seconds < 3600 -> "${seconds / 60}m ${"%02d".format(seconds % 60)}s"
            else -> "${seconds / 3600}h ${"%02d".format((seconds % 3600) / 60)}m"
        }
    }
}

// ---- Teammate waits (`bot_delivery.list`) ------------------------------------------------------------------------

enum class BotDeliveryState(val wire: String) {
    QUEUED("queued"), CLAIMED("claimed"), WORKING("working"), WAITING_ON_YOU("waiting_on_you"), FAILED("failed");
    companion object { fun of(s: String?) = entries.firstOrNull { it.wire == s } }
}

data class BotDeliveryRow(
    val deliveryId: String,
    val target: String,
    val targetHandle: String,
    val state: BotDeliveryState,
    /** Receipt's last write time (epoch seconds). */
    val since: Double,
    val preview: String,
    val waitingOn: String? = null,
    val reason: String? = null,
    val error: String? = null,
) {
    val isWaitingOnYou: Boolean get() = state == BotDeliveryState.WAITING_ON_YOU
    val isCancelled: Boolean get() = state == BotDeliveryState.FAILED && reason == "cancelled"
    val isFailed: Boolean get() = state == BotDeliveryState.FAILED && !isCancelled
    val isUnknownOutcome: Boolean get() = state == BotDeliveryState.FAILED && reason == "unknown_outcome"
    val needsAttention: Boolean get() = isWaitingOnYou || isFailed
    val isWorking: Boolean get() = state == BotDeliveryState.WORKING

    fun isStale(now: Double): Boolean = since > 0 && (now - since) >= STALE_AFTER_SECONDS

    val failureReasonText: String
        get() = reason?.takeIf { it != "unknown" }?.let { REASON_WORDS[it] } ?: error?.trim()?.takeIf { it.isNotEmpty() } ?: "Unknown error"

    val statusLine: String
        get() = when (state) {
            BotDeliveryState.QUEUED -> "Queued"
            BotDeliveryState.CLAIMED -> "Picked up"
            BotDeliveryState.WORKING -> "Working"
            BotDeliveryState.WAITING_ON_YOU -> if (waitingOn == "clarify") "Waiting on you — answer question" else "Waiting on you — approve or deny"
            BotDeliveryState.FAILED -> if (isCancelled) "Cancelled" else if (isUnknownOutcome) "Outcome unknown" else "Failed: $failureReasonText"
        }

    companion object {
        const val STALE_AFTER_SECONDS = 24 * 3600.0
        const val NEVER_RESENT_NOTICE = "Items here are never resent automatically. Outcome unknown means the teammate may already have acted — open its chat before asking again."

        val REASON_WORDS = mapOf(
            "provider_auth_or_access" to "Model provider rejected the key",
            "provider_quota_limit" to "Provider is out of credits",
            "provider_rate_limit" to "Provider rate limit",
            "provider_server_error" to "Provider couldn’t be reached",
            "missing_config" to "No model configured",
            "model_unavailable" to "Model unavailable",
            "context_overflow" to "Context limit reached",
            "runtime_offline" to "Teammate offline",
            "queued_expired" to "Never picked up",
            "delivery_timeout" to "Timed out",
            "agent_blocked" to "Blocked",
            "cancelled" to "Cancelled",
            "unknown_outcome" to "Outcome unknown",
        )

        fun decode(json: JsonElement?): BotDeliveryRow? {
            val o = json.asObj() ?: return null
            val id = ActivityJson.str(o["delivery_id"]).trim().takeIf { it.isNotEmpty() } ?: return null
            val target = ActivityJson.str(o["target"]).trim().takeIf { it.isNotEmpty() } ?: return null
            val state = BotDeliveryState.of(ActivityJson.str(o["state"])) ?: return null
            val handle = ActivityJson.str(o["target_handle"]).trim()
            return BotDeliveryRow(
                id, target, handle.ifEmpty { target }, state, ActivityJson.num(o["since"]) ?: 0.0, ActivityJson.str(o["preview"]),
                o["waiting_on"].asStr(), o["reason"].asStr(), o["error"].asStr(),
            )
        }

        fun list(json: JsonElement?): List<BotDeliveryRow> = json.asObj()?.arr("deliveries")?.mapNotNull(::decode) ?: emptyList()

        /** "Hermes" for the default bot, else the name title-cased. */
        fun fallbackDisplayName(target: String): String {
            val t = target.trim()
            if (t.isEmpty() || t == "default") return "Hermes"
            return t.split(Regex("[-_\\s]+")).filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar { c -> c.uppercaseChar() } }
        }

        /** Compact elapsed age ("<1m", "5m", "2h", "3d"). */
        fun compactAge(since: Double, now: Double): String {
            if (since <= 0 || now < since) return "<1m"
            val seconds = (now - since).toInt()
            if (seconds < 60) return "<1m"
            val minutes = seconds / 60
            if (minutes < 60) return "${minutes}m"
            val hours = minutes / 60
            return if (hours < 48) "${hours}h" else "${hours / 24}d"
        }
    }
}

/** The teammate rows' summary for the shelf pill and overview row: who needs you, who failed, who works. */
data class TeammateWaitsSummary(val total: Int, val waitingCount: Int, val failedCount: Int, val cancelledCount: Int, val workingCount: Int) {
    constructor(rows: List<BotDeliveryRow>) : this(
        rows.size, rows.count { it.isWaitingOnYou }, rows.count { it.isFailed }, rows.count { it.isCancelled }, rows.count { it.isWorking },
    )

    val needsAttention: Boolean get() = waitingCount > 0 || failedCount > 0
    val isWorking: Boolean get() = workingCount > 0

    val pillWords: String
        get() = when {
            waitingCount > 0 -> if (waitingCount == 1) "Teammate needs you" else "$waitingCount teammates need you"
            failedCount > 0 -> if (failedCount == 1) "Teammate failed" else "$failedCount teammates failed"
            cancelledCount == total && total > 0 -> if (total == 1) "Teammate cancelled" else "$total teammates cancelled"
            else -> "$total ${if (total == 1) "teammate" else "teammates"}"
        }

    val overviewValue: String
        get() = when {
            waitingCount > 0 -> if (waitingCount == 1) "1 needs you" else "$waitingCount need you"
            failedCount > 0 -> "$failedCount failed"
            cancelledCount == total && total > 0 -> "$total cancelled"
            workingCount > 0 -> "$workingCount working"
            else -> "$total waiting"
        }
}

// ---- The pill ----------------------------------------------------------------------------------------------------

/** The folded shelf's words: attention first, then running work, as the iOS `ActivityPill` orders them. */
object ActivityPillWords {
    data class Entry(val words: String, val running: Boolean, val attention: Boolean)

    fun entries(roster: SubagentRoster, processes: List<BackgroundProcess>, teammates: List<BotDeliveryRow>): List<Entry> = buildList {
        val live = roster.items.count { it.isLive }
        val failed = roster.items.count { it.status == SubagentStatus.FAILED }
        if (roster.items.isNotEmpty()) {
            if (live > 0) add(Entry("$live ${if (live == 1) "helper" else "helpers"}", running = true, attention = false))
            else if (failed > 0) add(Entry("$failed ${if (failed == 1) "helper" else "helpers"} failed", running = false, attention = true))
        }
        if (processes.isNotEmpty()) add(Entry("${processes.size} background", running = true, attention = false))
        if (teammates.isNotEmpty()) {
            val s = TeammateWaitsSummary(teammates)
            add(Entry(s.pillWords, running = s.isWorking, attention = s.needsAttention))
        }
    }

    fun words(entries: List<Entry>): String {
        val ordered = entries.sortedBy { if (it.attention) 0 else if (it.running) 1 else 2 }
        return if (ordered.isEmpty()) "Activity" else ordered.joinToString(" · ") { it.words }
    }
}
