package net.sitekings.hermeshq.pages.kanban

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.pages.pgSeconds
import net.sitekings.hermeshq.pages.pgString

// Wire shapes of the Kanban plugin (docs/spec/1x-pages.md §4.1; upstream `HermesKit/Pages/PagesWire.swift`). Decoded
// leniently: every documented key is optional and unknown keys are ignored.

data class KanbanDiagnosticAction(val kind: String, val label: String, val command: String?)

data class KanbanDiagnostic(
    val kind: String,
    val severity: String,
    val title: String,
    val detail: String,
    val count: Int,
    val lastSeenAt: Double?,
    val actions: List<KanbanDiagnosticAction>,
) {
    companion object {
        fun from(o: JsonObject) = KanbanDiagnostic(
            kind = o.str("kind") ?: "",
            severity = o.str("severity") ?: "warning",
            title = o.str("title") ?: "",
            detail = o["detail"].pgString() ?: "",
            count = o.int("count") ?: 1,
            lastSeenAt = o["last_seen_at"].pgSeconds(),
            actions = o.arr("actions")?.mapNotNull { a ->
                val ao = a.asObj() ?: return@mapNotNull null
                val kind = ao.str("kind") ?: return@mapNotNull null
                KanbanDiagnosticAction(kind, ao.str("label") ?: kind, ao.obj("payload")?.get("command").pgString())
            } ?: emptyList(),
        )
    }
}

data class KanbanTask(
    val id: String,
    val title: String,
    val status: String,
    val assignee: String? = null,
    val priority: Int? = null,
    val createdAt: Double? = null,
    val completedAt: Double? = null,
    val startedAt: Double? = null,
    val currentRunStartedAt: Double? = null,
    val blockKind: String? = null,
    val commentCount: Int? = null,
    val body: String? = null,
    val latestSummary: String? = null,
    val result: String? = null,
    val createdBy: String? = null,
    val workspacePath: String? = null,
    val modelOverride: String? = null,
    val lastFailureError: String? = null,
    val consecutiveFailures: Int? = null,
    val diagnostics: List<KanbanDiagnostic>? = null,
    /** Set by an optimistic edit on the phone (never by the gateway): R21's "still exactly what this write left". */
    val editToken: Int = 0,
) {
    companion object {
        fun from(o: JsonObject): KanbanTask? {
            val id = o["id"].pgString()?.takeIf { it.isNotEmpty() } ?: return null
            return KanbanTask(
                id = id,
                title = o.str("title") ?: "",
                status = o.str("status") ?: "todo",
                assignee = o.str("assignee")?.takeIf { it.isNotEmpty() },
                priority = o.int("priority"),
                createdAt = o["created_at"].pgSeconds(),
                completedAt = o["completed_at"].pgSeconds(),
                startedAt = o["started_at"].pgSeconds(),
                currentRunStartedAt = o["current_run_started_at"].pgSeconds(),
                blockKind = o.str("block_kind"),
                commentCount = o.int("comment_count"),
                body = o.str("body"),
                latestSummary = o.str("latest_summary"),
                result = o.str("result"),
                createdBy = o.str("created_by"),
                workspacePath = o.str("workspace_path"),
                modelOverride = o.str("model_override"),
                lastFailureError = o.str("last_failure_error"),
                consecutiveFailures = o.int("consecutive_failures"),
                diagnostics = o.arr("diagnostics")?.mapNotNull { it.asObj()?.let(KanbanDiagnostic::from) },
            )
        }
    }
}

data class KanbanColumn(val name: String, val tasks: List<KanbanTask>)

data class KanbanBoard(val columns: List<KanbanColumn>, val assignees: List<String> = emptyList(), val latestEventId: Int? = null) {
    val allTasks: List<KanbanTask> get() = columns.flatMap { it.tasks }
    fun task(id: String): KanbanTask? = allTasks.firstOrNull { it.id == id }

    companion object {
        fun from(o: JsonObject) = KanbanBoard(
            columns = o.arr("columns")?.mapNotNull { c ->
                val co = c.asObj() ?: return@mapNotNull null
                val name = co.str("name") ?: return@mapNotNull null
                KanbanColumn(name, co.arr("tasks")?.mapNotNull { it.asObj()?.let(KanbanTask::from) } ?: emptyList())
            } ?: emptyList(),
            assignees = o.arr("assignees")?.mapNotNull { it.asStr() } ?: emptyList(),
            latestEventId = o.int("latest_event_id"),
        )
    }
}

data class KanbanBoardMeta(val slug: String, val name: String?, val total: Int?, val isCurrent: Boolean)

data class KanbanBoards(val boards: List<KanbanBoardMeta>, val current: String) {
    /** Σ total (§4.2's "a board holds a task"). */
    val taskCount: Int get() = boards.sumOf { it.total ?: 0 }

    companion object {
        fun from(o: JsonObject): KanbanBoards {
            val boards = o.arr("boards")?.mapNotNull { m ->
                val mo = m.asObj() ?: return@mapNotNull null
                val slug = mo.str("slug") ?: return@mapNotNull null
                KanbanBoardMeta(slug, mo.str("name"), mo.int("total"), mo.bool("is_current") ?: false)
            } ?: emptyList()
            return KanbanBoards(boards, o.str("current") ?: boards.firstOrNull { it.isCurrent }?.slug ?: "")
        }
    }
}

data class KanbanProfile(val name: String, val isDefault: Boolean)

data class KanbanComment(val id: String, val author: String, val body: String, val createdAt: Double?)

data class KanbanEvent(val id: String, val kind: String, val payload: JsonElement, val createdAt: Double?)

data class KanbanTaskRun(
    val id: String,
    val profile: String?,
    val status: String,
    val outcome: String?,
    val summary: String?,
    val error: String?,
    val startedAt: Double?,
    val endedAt: Double?,
)

data class KanbanTaskDetail(
    val task: KanbanTask,
    val comments: List<KanbanComment>,
    val events: List<KanbanEvent>,
    val runs: List<KanbanTaskRun>,
    val parents: List<String>,
    val children: List<String>,
    val linkTitles: Map<String, String>,
) {
    companion object {
        fun from(o: JsonObject): KanbanTaskDetail? {
            val task = o.obj("task")?.let(KanbanTask::from) ?: return null
            fun list(key: String) = o.arr(key)?.mapNotNull { it.asObj() } ?: emptyList()
            return KanbanTaskDetail(
                task = task,
                comments = list("comments").mapNotNull { c ->
                    val id = c["id"].pgString() ?: return@mapNotNull null
                    KanbanComment(id, c.str("author") ?: "", c.str("body") ?: "", c["created_at"].pgSeconds())
                },
                events = list("events").mapNotNull { e ->
                    val id = e["id"].pgString() ?: return@mapNotNull null
                    KanbanEvent(id, e.str("kind") ?: "", e["payload"] ?: JsonNull, e["created_at"].pgSeconds())
                },
                runs = list("runs").mapNotNull { r ->
                    val id = r["id"].pgString() ?: return@mapNotNull null
                    KanbanTaskRun(
                        id, r.str("profile"), r.str("status") ?: "", r.str("outcome"), r.str("summary"), r.str("error"),
                        r["started_at"].pgSeconds(), r["ended_at"].pgSeconds(),
                    )
                },
                parents = o.obj("links")?.arr("parents")?.mapNotNull { it.pgString() } ?: emptyList(),
                children = o.obj("links")?.arr("children")?.mapNotNull { it.pgString() } ?: emptyList(),
                linkTitles = list("link_tasks").mapNotNull { l ->
                    val id = l["id"].pgString() ?: return@mapNotNull null
                    val title = l.str("title") ?: return@mapNotNull null
                    id to title
                }.toMap(),
            )
        }
    }
}
