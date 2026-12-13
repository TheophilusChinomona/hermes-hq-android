package net.sitekings.hermeshq.pages.kanban

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.pages.PagesRest
import java.util.concurrent.ConcurrentHashMap

/**
 * One gateway's Kanban state (upstream `HermesKit/Pages/KanbanStore.swift`, trimmed): boards, the chosen board and
 * its snapshot, the bots, the board's default bot, and the optimistic writes of §4.5. Kept per account for the app's
 * run, so the chosen board and status survive tab switches.
 */
class KanbanStore(http: GatewayHttp, parent: CoroutineScope) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[kotlinx.coroutines.Job]))
    val api = KanbanApi(http, KanbanNudger(http, scope))

    data class State(
        val boards: KanbanBoards? = null,
        /** '' = the server's current board. */
        val slug: String = "",
        val board: KanbanBoard? = null,
        val loading: Boolean = false,
        val error: String? = null,
        val profiles: List<KanbanProfile> = emptyList(),
        /** The board's fallback bot for unassigned Ready cards ('' when unset). */
        val fallback: String = "",
        /** New Task's preselected bot. */
        val resolvedDefault: String = "default",
        /** The user's chip pick per board slug. */
        val chosen: Map<String, String> = emptyMap(),
    ) {
        /** The slug the board on show really has (the current board's when '' is chosen). */
        val effectiveSlug: String get() = slug.ifEmpty { boards?.current ?: "" }
        val meta: KanbanBoardMeta? get() = boards?.boards?.firstOrNull { it.slug == effectiveSlug }
        val title: String get() = KanbanModel.boardTitle(effectiveSlug, meta?.name)
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** Bumped by every optimistic write: a read that started before it never paints over the edit. */
    @Volatile private var generation = 0
    private var token = 0
    private var boardsAt = 0L
    private var profilesAt = 0L

    // ---- Reads -------------------------------------------------------------------------------------------------

    /** The board (always), the boards list when over 30 s old, the bots and default bot when over 60 s old (§4.8). */
    suspend fun refresh(force: Boolean = false) = coroutineScope {
        val now = System.currentTimeMillis()
        val boards = if (force || now - boardsAt > 30_000) async { readBoards() } else null
        val profiles = if (force || now - profilesAt > 60_000) async { readProfiles() } else null
        readBoard()
        boards?.await(); profiles?.await()
    }

    suspend fun readBoard() {
        val slug = _state.value.slug
        val started = generation
        _state.update { it.copy(loading = true) }
        try {
            val board = api.board(slug)
            if (started == generation && slug == _state.value.slug) _state.update { it.copy(board = board, error = null, loading = false) }
            else _state.update { it.copy(loading = false) }
        } catch (e: CancellationException) {
            _state.update { it.copy(loading = false) }
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, error = PagesRest.reason(e)) }
        }
    }

    private suspend fun readBoards() {
        try {
            val boards = api.boards()
            boardsAt = System.currentTimeMillis()
            _state.update { s ->
                // A chosen board that left the list falls back to the server's current one.
                val keep = s.slug.isEmpty() || boards.boards.any { it.slug == s.slug }
                s.copy(boards = boards, slug = if (keep) s.slug else "")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (_state.value.boards == null) _state.update { it.copy(error = it.error ?: PagesRest.reason(e)) }
        }
    }

    private suspend fun readProfiles() {
        try {
            val profiles = api.profiles()
            val (fallback, resolved) = api.orchestration()
            profilesAt = System.currentTimeMillis()
            _state.update { it.copy(profiles = profiles, fallback = fallback, resolvedDefault = resolved) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The board still works without them: assignment menus list nobody until the next read.
            profilesAt = 0
        }
    }

    // ---- Choices -----------------------------------------------------------------------------------------------

    /** Picks a board: the server's current one is stored as ''. */
    fun choose(slug: String) {
        val stored = if (slug == _state.value.boards?.current) "" else slug
        generation++
        _state.update { it.copy(slug = stored, board = null, error = null) }
    }

    fun chooseStatus(status: String) {
        _state.update { s -> s.copy(chosen = s.chosen + (s.effectiveSlug to status)) }
    }

    fun forgetStatus() {
        _state.update { s -> s.copy(chosen = s.chosen - s.effectiveSlug) }
    }

    // ---- Writes (§4.5): edit the snapshot at once, send, put back only this task on failure ---------------------

    /** Runs one optimistic write. Returns null on success, else the gateway's reason (the task is put back). */
    private suspend fun optimistic(id: String, edit: (KanbanBoard, Int) -> KanbanBoard, send: suspend (board: String) -> Unit): String? {
        val before = _state.value.board ?: return "The board isn’t loaded yet."
        val board = _state.value.slug
        generation++
        val mine = ++token
        val after = edit(before, mine)
        _state.update { it.copy(board = after) }
        val reason = try {
            send(board); null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PagesRest.reason(e)
        }
        if (reason != null) _state.update { s -> s.board?.let { s.copy(board = KanbanModel.restoreTask(it, before, after, id)) } ?: s }
        settle()
        return reason
    }

    /** Re-reads the board and the boards list whatever happened. */
    private suspend fun settle() = coroutineScope {
        generation++
        val boards = async { readBoards() }
        readBoard()
        boards.await()
    }

    /** Runs [block] in the store's own scope, so a write finishes (and puts back on failure) after the page leaves. */
    fun <T> run(block: suspend KanbanStore.() -> T, done: (T) -> Unit = {}) {
        scope.launch { done(block()) }
    }

    /** Moves a task; a locked target is refused before any request with its reason. */
    suspend fun move(task: KanbanTask, to: String): String? {
        if (KanbanModel.isLocked(to)) return KanbanModel.lockedReason(to)
        return optimistic(task.id, { b, t -> KanbanModel.moveCard(b, task.id, to, t) }) { board ->
            api.patch(task.id, buildJsonObject { put("status", to) }, board)
        }
    }

    suspend fun assign(task: KanbanTask, profile: String): String? =
        optimistic(task.id, { b, t -> KanbanModel.editCard(b, task.id, t) { it.copy(assignee = profile.ifEmpty { null }) } }) { board ->
            api.reassign(task.id, profile, board)
        }

    /** Archives a task. On success returns null and the board it left, for Undo. */
    suspend fun archive(task: KanbanTask): Pair<String?, String> {
        val board = _state.value.slug
        val reason = optimistic(task.id, { b, _ -> KanbanModel.removeCard(b, task.id) }) { slug ->
            api.patch(task.id, buildJsonObject { put("status", "archived") }, slug)
        }
        return reason to board
    }

    /** Undo for an archive: back to the status it had, on the board it left. */
    suspend fun unarchive(id: String, status: String, board: String): String? {
        val reason = try {
            api.patch(id, buildJsonObject { put("status", status) }, board); null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PagesRest.reason(e)
        }
        settle()
        return reason
    }

    suspend fun delete(task: KanbanTask): String? =
        optimistic(task.id, { b, _ -> KanbanModel.removeCard(b, task.id) }) { board -> api.delete(task.id, board) }

    /** A plain write from the task page (priority, description, comment, reclaim): no snapshot edit, then a re-read. */
    suspend fun plainWrite(send: suspend (board: String) -> Unit): String? {
        val reason = try {
            send(_state.value.slug); null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PagesRest.reason(e)
        }
        settle()
        return reason
    }

    suspend fun renameBoard(slug: String, name: String): String? = boardWrite { api.renameBoard(slug, name) }

    /** Deleting the board on show moves the page to the server's current one (`readBoards` drops a gone slug). */
    suspend fun deleteBoard(slug: String): String? = boardWrite { api.deleteBoard(slug) }

    private suspend fun boardWrite(send: suspend () -> Unit): String? {
        val reason = try {
            send(); null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PagesRest.reason(e)
        }
        readBoards()
        if (_state.value.slug.isEmpty() || _state.value.boards?.boards?.any { it.slug == _state.value.slug } == true) readBoard()
        return reason
    }

    /** New Task (§4.7): creates, then moves it to the chosen start when the gateway put it elsewhere. */
    data class NewTask(
        val title: String,
        val body: String,
        val assignee: String?,
        val priority: Int,
        val skills: List<String>,
        val start: String,
        val goalMode: Boolean,
    ) {
        fun json(): JsonObject = buildJsonObject {
            put("title", title.trim())
            body.trim().takeIf { it.isNotEmpty() }?.let { put("body", it) }
            assignee?.takeIf { it.isNotEmpty() }?.let { put("assignee", it) }
            put("priority", priority)
            if (skills.isNotEmpty()) put("skills", kotlinx.serialization.json.JsonArray(skills.map { kotlinx.serialization.json.JsonPrimitive(it) }))
            put("triage", start == "triage")
            put("goal_mode", goalMode)
        }
    }

    /** Returns the gateway's warning (a notice) on success; throws with the reason on failure. */
    suspend fun create(task: NewTask): String? {
        val board = _state.value.slug
        val created = api.create(task.json(), board)
        val made = created.task
        if (made != null && made.status != task.start) {
            // The start the person chose wins; a refusal leaves the task where the gateway put it.
            runCatching { api.patch(made.id, buildJsonObject { put("status", task.start) }, board) }
        }
        chooseStatus(task.start)
        settle()
        return created.warning
    }

    companion object {
        private val stores = ConcurrentHashMap<String, Pair<GatewayHttp, KanbanStore>>()

        /** The store for this signed-in gateway (made on first use, as upstream's `PagesTabs.kanbanStore`). */
        fun forGateway(http: GatewayHttp, scope: CoroutineScope): KanbanStore =
            stores.compute(http.account.key) { _, old ->
                if (old != null && old.first === http) old else http to KanbanStore(http, scope)
            }!!.second
    }
}
