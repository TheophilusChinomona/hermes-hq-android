package net.sitekings.hermeshq.pages.kanban

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.pages.PagesRest

/**
 * The Kanban plugin's REST calls (docs/spec/1x-pages.md §4.1; upstream `HermesKit/Pages/KanbanAPI.swift`):
 * `/api/plugins/kanban/…`, with `?board=<slug>` only for a board other than the server's current one ('' = current).
 * Every write names the board it started on; a successful create/patch/delete/reassign/reclaim nudges the dispatcher
 * 400 ms later (debounced per board, fire-and-forget).
 */
class KanbanApi(private val http: GatewayHttp, private val nudger: KanbanNudger) {
    companion object {
        const val BASE = "/api/plugins/kanban"
        fun boardQuery(board: String, extra: List<Pair<String, String>> = emptyList()) =
            if (board.isEmpty()) extra else extra + ("board" to board)
    }

    private fun taskPath(id: String, tail: String = "") = "$BASE/tasks/${PagesRest.segment(id)}$tail"
    private suspend fun obj(method: String, path: String, query: List<Pair<String, String>> = emptyList(), body: JsonObject? = null, timeoutS: Long = 30) =
        http.json(method, path, query, body, timeoutS).asObj() ?: throw GatewayError("not-hermes")

    // ---- Reads -------------------------------------------------------------------------------------------------

    suspend fun boards(timeoutS: Long = 30): KanbanBoards = KanbanBoards.from(obj("GET", "$BASE/boards", timeoutS = timeoutS))

    suspend fun board(board: String): KanbanBoard = KanbanBoard.from(obj("GET", "$BASE/board", boardQuery(board)))

    suspend fun task(id: String, board: String): KanbanTaskDetail =
        KanbanTaskDetail.from(obj("GET", taskPath(id), boardQuery(board)))
            ?: throw GatewayError("unreadable", "The gateway sent a task this app can’t read.")

    /** The worker log's tail: whether it exists, and its text. */
    suspend fun log(id: String, board: String): Pair<Boolean, String> {
        val o = obj("GET", taskPath(id, "/log"), boardQuery(board, listOf("tail" to "16384")))
        return (o.bool("exists") ?: false) to (o.str("content") ?: "")
    }

    suspend fun profiles(): List<KanbanProfile> = obj("GET", "$BASE/profiles")["profiles"]
        .let { it as? kotlinx.serialization.json.JsonArray }
        ?.mapNotNull { r -> r.asObj()?.let { o -> o.str("name")?.let { KanbanProfile(it, o.bool("is_default") ?: false) } } }
        ?: emptyList()

    /** The board's fallback for unassigned Ready cards (`default_assignee`, '' when unset) and New Task's preselection. */
    suspend fun orchestration(): Pair<String, String> {
        val o = obj("GET", "$BASE/orchestration")
        val fallback = (o.str("default_assignee") ?: "").trim()
        val resolved = (o.str("resolved_default_assignee") ?: "").trim()
        return fallback to resolved.ifEmpty { "default" }
    }

    // ---- Writes ------------------------------------------------------------------------------------------------

    data class Created(val task: KanbanTask?, val warning: String?)

    suspend fun create(body: JsonObject, board: String): Created {
        val o = obj("POST", "$BASE/tasks", boardQuery(board), body)
        nudger.nudge(board)
        return Created(o["task"].asObj()?.let(KanbanTask::from), o.str("warning"))
    }

    suspend fun patch(id: String, body: JsonObject, board: String): KanbanTask? {
        val o = obj("PATCH", taskPath(id), boardQuery(board), body)
        nudger.nudge(board)
        return o["task"].asObj()?.let(KanbanTask::from)
    }

    suspend fun delete(id: String, board: String) {
        http.json("DELETE", taskPath(id), boardQuery(board))
        nudger.nudge(board)
    }

    suspend fun comment(id: String, body: String, board: String) {
        http.json("POST", taskPath(id, "/comments"), boardQuery(board), buildJsonObject { put("author", "desktop"); put("body", body) })
    }

    suspend fun reassign(id: String, profile: String, board: String) {
        http.json("POST", taskPath(id, "/reassign"), boardQuery(board), buildJsonObject { put("profile", profile); put("reclaim_first", true) })
        nudger.nudge(board)
    }

    suspend fun reclaim(id: String, board: String) {
        http.json("POST", taskPath(id, "/reclaim"), boardQuery(board), JsonObject(emptyMap()))
        nudger.nudge(board)
    }

    /** Renames a board (`PATCH /boards/<slug>` `{"name"}`; the slug never changes). */
    suspend fun renameBoard(slug: String, name: String) {
        http.json("PATCH", "$BASE/boards/${PagesRest.segment(slug)}", body = buildJsonObject { put("name", name.trim()) })
    }

    /** Deletes a board the recoverable way: the gateway moves it to `boards/_archived/` (no `?delete=true`). */
    suspend fun deleteBoard(slug: String) {
        http.json("DELETE", "$BASE/boards/${PagesRest.segment(slug)}")
    }

    /** Makes a model call on the gateway: only on an explicit tap. */
    suspend fun estimate(id: String, board: String): String {
        val o = obj("POST", taskPath(id, "/estimate"), boardQuery(board), JsonObject(emptyMap()), timeoutS = 120)
        if (o.bool("ok") != true) throw GatewayError("estimate", o.str("reason") ?: "Couldn’t estimate this task.")
        return KanbanModel.estimateWords(o.double("est_tokens") ?: 0.0, o.str("complexity") ?: "")
    }
}

/** The dispatcher nudge: one `POST /dispatch` per board, [delayMs] after the last successful write to it. */
class KanbanNudger(private val http: GatewayHttp, private val scope: CoroutineScope, private val delayMs: Long = 400) {
    private val timers = HashMap<String, Job>()

    @Synchronized fun nudge(board: String) {
        timers[board]?.cancel()
        timers[board] = scope.launch {
            delay(delayMs)
            // Fire-and-forget: a failed nudge only means the dispatcher picks the task up on its own tick.
            runCatching { http.request("POST", "${KanbanApi.BASE}/dispatch", KanbanApi.boardQuery(board), JsonObject(emptyMap())) }
        }
    }
}
