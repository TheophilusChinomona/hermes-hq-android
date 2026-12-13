package net.sitekings.hermeshq.pages.jobs

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.net.GatewayConnection

/**
 * The Jobs page's data (upstream HermesKit/Pages/JobsStore.swift, docs/spec/1x-pages.md §3.2, §3.4): the scope's list,
 * refreshed on `cron.changed` through a 2 s throttle, a 5 min backstop (30 s while a run is out), reconnects and pull
 * to refresh; and the writes (Run Now, Pause / Resume, Delete, Create, Edit). One store per connection, so the list
 * survives leaving the tab; it is in memory only and ends with the connection (sign-out, gateway switch).
 */
class JobsStore private constructor(private val conn: GatewayConnection, private val scope: CoroutineScope) {
    val api = JobsApi(conn.http)
    val inbox = CronInboxApi(conn)

    /** The job templates for the page's bot (empty until read, or on a Hermes without them). */
    private val _blueprints = MutableStateFlow<List<Blueprint>>(emptyList())
    val blueprints: StateFlow<List<Blueprint>> = _blueprints
    /** The Cron Inbox's unread count; null while unknown or when the gateway has no Inbox (the button stays hidden). */
    private val _inboxUnread = MutableStateFlow<Int?>(null)
    val inboxUnread: StateFlow<Int?> = _inboxUnread

    suspend fun loadBlueprints(profile: String) {
        _blueprints.value = try { api.blueprints(profile) } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            _blueprints.value
        }
    }

    suspend fun loadInbox(profile: String?) {
        _inboxUnread.value = try { inbox.list(profile)?.unreadCount } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            _inboxUnread.value
        }
    }

    data class State(
        val scope: String = "all",
        val jobs: List<CronJob> = emptyList(),
        val loading: Boolean = false,
        /** A list was read (or kept) for this scope. */
        val loaded: Boolean = false,
        /** The last read's failure, in words. */
        val error: String? = null,
        /** Job keys with a write on its way. */
        val busy: Set<String> = emptySet(),
        /** Job keys whose Run Now is out, or outlived its wait ("Still Running on Your Gateway"). */
        val running: Set<String> = emptySet(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** One-line results for a toast ("Run Started", "Job Removed"). */
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val notices: SharedFlow<String> = _notices

    /** Keys of jobs that disappeared (a 404 on reload, or deleted): an open detail closes. */
    private val _removed = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val removed: SharedFlow<String> = _removed

    private var generation = 0
    private var lastRead = 0L
    private var pendingRead: Job? = null
    private var loops = ArrayList<Job>()
    private var shown = 0
    private var dirty = false
    private val runReads = HashMap<String, Deferred<List<CronRun>>>()
    private val busyTokens = HashMap<String, Int>()
    private var nextToken = 0

    /** The page is on screen: refresh now and keep the list current until [hide]. */
    fun show() {
        shown++
        if (shown > 1) return
        loops += scope.launch { conn.events.collect { e -> if (e.type == "cron.changed") changed() } }
        loops += scope.launch {
            var lastReady = conn.readyCount.value
            conn.readyCount.collect { if (it != lastReady) { lastReady = it; refresh() } }
        }
        loops += scope.launch {
            while (true) {
                val runOut = _state.value.jobs.any { JobWords.runIsOut(it) } || _state.value.running.isNotEmpty()
                delay(if (runOut) BACKSTOP_RUNNING_MS else BACKSTOP_MS)
                refresh()
            }
        }
        if (dirty || !_state.value.loaded || System.currentTimeMillis() - lastRead > CHANGE_GAP_MS) refresh()
        dirty = false
    }

    fun hide(force: Boolean = false) {
        shown = if (force) 0 else maxOf(0, shown - 1)
        if (shown > 0) return
        loops.forEach { it.cancel() }
        loops.clear()
    }

    /** `cron.changed` fires on every scheduler tick: at most one read per 2 s. */
    private fun changed() {
        if (shown == 0) { dirty = true; return }
        if (pendingRead?.isActive == true) return
        val wait = CHANGE_GAP_MS - (System.currentTimeMillis() - lastRead)
        pendingRead = scope.launch { if (wait > 0) delay(wait); refreshNow() }
    }

    fun setScope(next: String) {
        if (next == _state.value.scope) return
        generation++
        _state.value = _state.value.copy(scope = next, jobs = emptyList(), loaded = false, error = null, loading = false)
        refresh()
    }

    fun refresh() { scope.launch { refreshNow() } }

    /** Reads the scope's list. An answer for a scope no longer shown is dropped. */
    suspend fun refreshNow() {
        val gen = ++generation
        val asked = _state.value.scope
        lastRead = System.currentTimeMillis()
        _state.value = _state.value.copy(loading = true)
        try {
            val list = api.list(asked)
            if (gen != generation || asked != _state.value.scope) return
            _state.value = _state.value.copy(jobs = list, loading = false, loaded = true, error = null,
                running = _state.value.running.filter { k -> k in _state.value.busy || list.any { it.key == k && JobWords.runIsOut(it) } }.toSet())
        } catch (e: Exception) {
            if (gen != generation) return
            _state.value = _state.value.copy(loading = false, error = JobsApi.reason(e))
        }
    }

    fun job(key: String): CronJob? = _state.value.jobs.firstOrNull { it.key == key }

    private fun replace(job: CronJob) {
        val jobs = _state.value.jobs
        if (jobs.none { it.key == job.key }) return
        _state.value = _state.value.copy(jobs = jobs.map { if (it.key == job.key) job else it })
    }

    private fun remove(key: String) {
        _state.value = _state.value.copy(jobs = _state.value.jobs.filter { it.key != key })
        _removed.tryEmit(key)
    }

    /** A write sets its own token; only that token clears it, so a slow write can't re-enable another's button. */
    private fun mark(key: String): Int {
        val token = ++nextToken
        busyTokens[key] = token
        _state.value = _state.value.copy(busy = _state.value.busy + key)
        return token
    }

    private fun clear(key: String, token: Int) {
        if (busyTokens[key] != token) return
        busyTokens.remove(key)
        _state.value = _state.value.copy(busy = _state.value.busy - key)
    }

    /** A fresh copy of one job; a 404 removes it. */
    suspend fun reload(job: CronJob): CronJob? = try {
        api.job(job.id, job.owner)?.takeIf { it.key == job.key }?.also(::replace)
    } catch (e: JobsHttpError) {
        if (e.status == 404) remove(job.key)
        null
    } catch (e: Exception) {
        null
    }

    /** A job's runs, newest first; callers at the same moment share one read. */
    suspend fun runs(job: CronJob): List<CronRun> {
        runReads[job.key]?.takeIf { it.isActive }?.let { return it.await() }
        val read = scope.async { api.runs(job.id, job.owner) }
        runReads[job.key] = read
        return read.await()
    }

    sealed class WriteResult {
        data object Done : WriteResult()
        data class Failed(val reason: String) : WriteResult()
    }

    suspend fun setPaused(job: CronJob, pause: Boolean): WriteResult {
        val token = mark(job.key)
        try {
            api.setPaused(job, pause)?.takeIf { it.key == job.key }?.let(::replace)
            refresh()
            return WriteResult.Done
        } catch (e: Exception) {
            if (pause && (e as? JobsHttpError)?.status == 409) {
                refresh()
                return WriteResult.Failed(JobsApi.reason(e).ifEmpty { "This job has already finished and can’t be paused." })
            }
            return WriteResult.Failed(JobsApi.reason(e))
        } finally {
            clear(job.key, token)
        }
    }

    suspend fun delete(job: CronJob): WriteResult {
        val token = mark(job.key)
        try {
            api.delete(job)
            remove(job.key)
            refresh()
            return WriteResult.Done
        } catch (e: Exception) {
            if ((e as? JobsHttpError)?.status == 404) { remove(job.key); return WriteResult.Done }
            return WriteResult.Failed(JobsApi.reason(e))
        } finally {
            clear(job.key, token)
        }
    }

    sealed class RunResult {
        data object Started : RunResult()
        data object StillRunning : RunResult()
        data class AlreadyRunning(val reason: String) : RunResult()
        data object RestorePauseFailed : RunResult()
        data class Failed(val reason: String) : RunResult()
    }

    /** Run Now (after the caller asked). One run at a time per job. */
    suspend fun runNow(job: CronJob): RunResult {
        if (job.key in _state.value.running) return RunResult.AlreadyRunning("Job is already running or was claimed by another scheduler")
        val token = mark(job.key)
        _state.value = _state.value.copy(running = _state.value.running + job.key)
        var keepRunning = false
        try {
            api.runNow(job)?.takeIf { it.key == job.key }?.let(::replace)
            refresh()
            return RunResult.Started
        } catch (e: RestorePauseError) {
            refresh()
            return RunResult.RestorePauseFailed
        } catch (e: Exception) {
            if (JobsApi.isSlowAnswer(e)) {
                keepRunning = true
                scope.launch {
                    delay(STILL_RUNNING_RECHECK_MS)
                    reload(job)
                    _state.value = _state.value.copy(running = _state.value.running - job.key)
                    refreshNow()
                }
                return RunResult.StillRunning
            }
            if ((e as? JobsHttpError)?.status == 409) return RunResult.AlreadyRunning(JobsApi.reason(e))
            return RunResult.Failed(JobsApi.reason(e))
        } finally {
            clear(job.key, token)
            if (!keepRunning) _state.value = _state.value.copy(running = _state.value.running - job.key)
        }
    }

    sealed class EditResult {
        data class Done(val job: CronJob?) : EditResult()
        data class Failed(val reason: String, val status: Int?) : EditResult()
    }

    suspend fun create(body: kotlinx.serialization.json.JsonObject, profile: String): EditResult = try {
        val made = api.create(body, profile)
        refreshNow()
        EditResult.Done(made)
    } catch (e: Exception) {
        if (JobsApi.isSlowAnswer(e)) refresh()
        EditResult.Failed(JobsApi.editReason(e), (e as? JobsHttpError)?.status)
    }

    suspend fun update(job: CronJob, updates: kotlinx.serialization.json.JsonObject): EditResult = try {
        val fresh = api.update(job, updates)
        fresh?.takeIf { it.key == job.key }?.let(::replace)
        refresh()
        EditResult.Done(fresh)
    } catch (e: Exception) {
        if ((e as? JobsHttpError)?.status == 404) {
            remove(job.key)
            refresh()
            EditResult.Failed("This job no longer exists.", 404)
        } else {
            if (JobsApi.isSlowAnswer(e)) refresh()
            EditResult.Failed(JobsApi.editReason(e), (e as? JobsHttpError)?.status)
        }
    }

    suspend fun instantiate(blueprint: Blueprint, values: Map<String, String>, profile: String): EditResult = try {
        val made = api.instantiate(blueprint.key, values, profile)
        refreshNow()
        EditResult.Done(made)
    } catch (e: Exception) {
        if ((e as? JobsHttpError)?.status == 404) EditResult.Failed("This blueprint is no longer available.", 404)
        else {
            if (JobsApi.isSlowAnswer(e)) refresh()
            EditResult.Failed(JobsApi.editReason(e), (e as? JobsHttpError)?.status)
        }
    }

    fun notice(text: String) { _notices.tryEmit(text) }

    companion object {
        const val CHANGE_GAP_MS = 2_000L
        const val BACKSTOP_MS = 300_000L
        const val BACKSTOP_RUNNING_MS = 30_000L
        const val STILL_RUNNING_RECHECK_MS = 5_000L

        private var current: JobsStore? = null

        /** The store for this connection: made on first use, replaced when the connection changes. */
        fun forConnection(conn: GatewayConnection, scope: CoroutineScope): JobsStore = synchronized(this) {
            current?.takeIf { it.conn === conn } ?: JobsStore(conn, scope).also { made -> current?.hide(force = true); current = made }
        }
    }
}
