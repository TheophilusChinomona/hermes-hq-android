package net.sitekings.hermeshq.sessions

import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.actions.ChatRef
import net.sitekings.hermeshq.actions.setSessionArchived
import net.sitekings.hermeshq.actions.setSessionUnread
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.model.SessionRow
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import java.util.WeakHashMap

/**
 * The Sessions tab's state beyond the stored rows (upstream `SessionStore`, `LiveStatusWatch`): Filter & Sort's choices
 * kept per gateway account, each bot's projects (`projects.tree`), which chats are live (`session.active_list`), the
 * Archived view, full-text search, and the project writes (`projects.create`, `session.workspace.move`).
 *
 * One per [AppModel] ([sessionsCenter]); it reads the model's connection on each call, so a sign-in change needs no
 * wiring, and the list's rows stay in [AppModel.sessions].
 */
class SessionsCenter internal constructor(private val model: AppModel, private val context: Context) {
    data class Live(val waiting: Set<String> = emptySet(), val working: Set<String> = emptySet())
    data class Archived(val rows: List<SessionRow> = emptyList(), val loading: Boolean = false, val error: String? = null)
    data class Search(
        val query: String = "",
        val hits: List<SessionSearchHit> = emptyList(),
        val searching: Boolean = false,
        val failed: Boolean = false,
        val answered: Boolean = false,
    )

    private val _prefs = MutableStateFlow(SessionsViewPrefs())
    val prefs: StateFlow<SessionsViewPrefs> = _prefs
    private val _botFilter = MutableStateFlow<String?>(null)
    val botFilter: StateFlow<String?> = _botFilter
    private val _projects = MutableStateFlow<Map<String, List<SessionProject>>>(emptyMap())
    val projects: StateFlow<Map<String, List<SessionProject>>> = _projects
    private val _live = MutableStateFlow(Live())
    val live: StateFlow<Live> = _live
    private val _archived = MutableStateFlow(Archived())
    val archived: StateFlow<Archived> = _archived
    private val _search = MutableStateFlow(Search())
    val search: StateFlow<Search> = _search
    /** Edit's project order and favorites, and the owner's project colours (synced with the other devices). */
    data class ProjectOrder(
        val order: List<String> = emptyList(),
        val favorites: List<String> = emptyList(),
        val colors: Map<String, Int> = emptyMap(),
    )
    private val _projectOrder = MutableStateFlow(ProjectOrder())
    val projectOrder: StateFlow<ProjectOrder> = _projectOrder
    /** Each project page's own choices (⋯ › Sort, Coding Project, Project Settings…), synced with the other devices. */
    private val _settings = MutableStateFlow(ProjectSettings())
    val settings: StateFlow<ProjectSettings> = _settings
    /** The linked repositories (`pr-repos`): null until read. */
    data class Repos(val list: List<PrRepo>? = null, val unsupported: Boolean = false, val failed: Boolean = false, val autoLinkFailed: Set<String> = emptySet()) {
        fun forProject(key: String): PrRepo? = list?.firstOrNull { it.project == key } ?: list?.firstOrNull { it.project == null && it.path == key }
        /** Repository… is offered once the gateway is known to keep links (or its read failed and may be retried). */
        val available: Boolean get() = list != null || failed
    }
    private val _repos = MutableStateFlow(Repos())
    val repos: StateFlow<Repos> = _repos
    /** [pr-status] Coding chats' pull requests, by [PullRequests.key] (upstream `SessionStore.pullRequests`). */
    private val _pullRequests = MutableStateFlow<Map<String, PrStatus>>(emptyMap())
    val pullRequests: StateFlow<Map<String, PrStatus>> = _pullRequests
    private val prCheckedAt = HashMap<String, Long>()
    private val prInFlight = HashSet<String>()
    /** The gateway answered 404: no HQ add-on route; not asked again until the next account. */
    @Volatile private var prRouteMissing = false
    /** [pr-status] The gateway has no `pr-status` route (no HQ add-on): Sessions says so on a coding project. */
    val prRouteUnsupported: Boolean get() = prRouteMissing
    /** [pr-buckets] A coding project page's pull request filter: the project's key and the picked state. */
    private val _prFilter = MutableStateFlow<Pair<String, PrStatus.State>?>(null)
    val prFilter: StateFlow<Pair<String, PrStatus.State>?> = _prFilter
    fun setPrFilter(key: String, state: PrStatus.State?) { _prFilter.value = state?.let { key to it } }
    /** Running chats' newest steps, by "profile/stored id" (from the chats open in this app). */
    private val _steps = MutableStateFlow<Map<String, String>>(emptyMap())
    val steps: StateFlow<Map<String, String>> = _steps
    /** Projects not supported by this gateway (`projects.*` answered -32601). */
    private val _noProjects = MutableStateFlow(false)
    val noProjects: StateFlow<Boolean> = _noProjects

    private var loadedFor: String? = null
    private var liveJob: Job? = null
    private var stepJob: Job? = null
    private var pushJob: Job? = null
    private var searchJob: Job? = null
    /** `session.active_list`'s "waiting" counts once two reads in a row say so (a prompt answered between reads is not). */
    private var lastWaiting: Set<String> = emptySet()

    private val store get() = context.getSharedPreferences("sessions_view", Context.MODE_PRIVATE)
    private fun accountKey(): String? = model.connection?.http?.account?.key

    /** Read this account's saved choices once per account; start the live watch. */
    fun attach() {
        val key = accountKey() ?: return
        if (loadedFor != key) {
            loadedFor = key
            val saved = store.getString("prefs:$key", null)
            val decoded = saved?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() }
            _prefs.value = SessionsViewPrefs.fromJson(decoded)
            _botFilter.value = store.getString("bot:$key", null)
            _projects.value = emptyMap(); _archived.value = Archived(); _live.value = Live(); lastWaiting = emptySet()
            _projectOrder.value = decodeOrder(store.getString("order:$key", null))
            _settings.value = ProjectSettings.decode(store.getString("settings:$key", null)?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() } as? kotlinx.serialization.json.JsonObject)
            _repos.value = Repos()
            // [pr-instant] The marks as they stood, at once, until the add-on answers again.
            _pullRequests.value = loadMarks(key); synchronized(prInFlight) { prCheckedAt.clear(); prInFlight.clear() }; prRouteMissing = false
            _prFilter.value = null
            if (_settings.value.colors.isNotEmpty()) _projectOrder.value = _projectOrder.value.copy(colors = _projectOrder.value.colors + _settings.value.colors)
        }
        // [live-status] `session.active_list` (upstream LiveStatusWatch): every 10 s while something works or waits, every
        // 30 s otherwise, and within 3 s of a `sessions.changed`; only while the app is in front.
        if (liveJob?.isActive != true) liveJob = model.scope.launch {
            while (isActive) {
                if (model.foreground) readLive()
                val busy = _live.value.working.isNotEmpty() || _live.value.waiting.isNotEmpty() || lastWaiting.isNotEmpty()
                waitOrPoke(liveWake, if (lastWaiting.isNotEmpty()) LIVE_CONFIRM_MS else if (busy) LIVE_BUSY_MS else LIVE_IDLE_MS, LIVE_CHANGE_MS)
            }
        }
        // [working-ledger] The add-on's ledger and `subagent.roster`, while the list is on screen with the app in front.
        if (ledgerJob?.isActive != true) ledgerJob = model.scope.launch {
            var lastRoster = 0L
            while (isActive) {
                val idle = ledgerTurns.isEmpty() && ledgerWork.isEmpty()
                val cadence = if (idle) WorkingLedger.IDLE_MS else WorkingLedger.BUSY_MS
                if (model.foreground && model.sessionsListVisible) {
                    if (System.currentTimeMillis() - lastRoster >= cadence * 3) { lastRoster = System.currentTimeMillis(); launch { readRoster() } }
                    readLedger()
                }
                waitOrPoke(ledgerWake, cadence, WorkingLedger.POKE_COOLDOWN_MS)
            }
        }
        if (stepJob?.isActive != true) stepJob = model.scope.launch {
            while (isActive) { readSteps(); delay(STEP_POLL_MS) }
        }
    }

    fun detach() { liveJob?.cancel(); liveJob = null; stepJob?.cancel(); stepJob = null; ledgerJob?.cancel(); ledgerJob = null }

    /** The Sessions list came on screen (true) or left it: the ledger's reads start at once, or pause. */
    fun setListVisible(visible: Boolean) {
        model.setSessionsListVisible(visible)
        if (visible) { ledgerWake.trySend(Unit); liveWake.trySend(Unit) }
    }

    /** The gateway said its chats changed: the live status and the ledger are read again soon (coalesced). */
    fun sessionsChanged() { liveWake.trySend(Unit); ledgerWake.trySend(Unit) }

    private val liveWake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private val ledgerWake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    /** Waits `period`, or until poked (but at least `floor` after the last read, so bursts don't storm the gateway). */
    private suspend fun waitOrPoke(wake: kotlinx.coroutines.channels.Channel<Unit>, period: Long, floor: Long) {
        val started = System.currentTimeMillis()
        val poked = kotlinx.coroutines.withTimeoutOrNull(period) { wake.receive() } != null
        if (poked) { val spent = System.currentTimeMillis() - started; if (spent < floor) delay(floor - spent) }
    }

    /** The open chats' live words ("Running grep…") while a turn runs. */
    fun readSteps() {
        val turns = HashSet<String>()
        val next = model.openChats().mapNotNull { chat ->
            val st = chat.state.value
            if (st.busy) turns += chat.storedId
            st.status?.takeIf { st.busy && it.isNotBlank() }?.let { chat.profile + "/" + chat.storedId to it }
        }.toMap()
        if (next != _steps.value) _steps.value = next
        if (turns != openTurns) {
            // A turn of this app's ended: its row stops saying Working… now, and a ledger read already out can't bring it back.
            val now = System.currentTimeMillis()
            (openTurns - turns).forEach { ended[it] = now }
            ledgerTurns = ledgerTurns - (openTurns - turns)
            openTurns = turns
            pushRunning()
        }
    }

    // ---- Working ledger ([working-ledger], [roster-working]) -------------------------------------------------------

    /** Stored ids the gateway runs a turn in (`sessions/working` ∪ `serve/working`), as last read. */
    @Volatile private var ledgerTurns: Set<String> = emptySet()
    /** Stored ids holding a running background command or helper, with their counts (`subagent.roster`). */
    @Volatile private var ledgerWork: Map<String, WorkingLedger.RosterWork> = emptyMap()
    @Volatile private var openTurns: Set<String> = emptySet()
    private var ledgerJob: Job? = null
    private val ledgerBy = HashMap<String, Set<String>>()
    private val missingSince = HashMap<String, Long>()
    private var rosterBy: Map<String, Map<String, WorkingLedger.RosterWork>> = emptyMap()
    private var rosterMissingSince = 0L

    /** "2 background tasks" for a chat whose own turn ended but whose background work runs on, by stored id. */
    private val _ledgerSteps = MutableStateFlow<Map<String, String>>(emptyMap())
    val ledgerSteps: StateFlow<Map<String, String>> = _ledgerSteps

    /** Every chat at work, by stored id: the live registry, the ledger, background work, and this app's own turns. */
    private val _running = MutableStateFlow<Set<String>>(emptySet())
    val running: StateFlow<Set<String>> = _running

    private fun pushRunning() {
        val all = _live.value.working + ledgerTurns + ledgerWork.keys + openTurns
        val steps = WorkingLedger.steps(ledgerWork, ledgerTurns + _live.value.working + openTurns)
        if (steps != _ledgerSteps.value) _ledgerSteps.value = steps
        if (all != _running.value) _running.value = all
        model.setRunning(all)
    }

    /** One read of both ledger routes; a route that failed keeps its last word, a missing one is asked again later. */
    suspend fun readLedger() {
        val http = model.connection?.http ?: return
        val started = System.currentTimeMillis()
        var any = false
        for (path in listOf(WorkingLedger.LEDGER_PATH, WorkingLedger.SERVE_PATH)) {
            val since = missingSince[path]
            if (since != null && started - since < WorkingLedger.MISSING_RECHECK_MS) continue
            try {
                val a = http.request("GET", path, timeoutS = 10)
                when {
                    a.ok -> { missingSince.remove(path); ledgerBy[path] = WorkingLedger.ids(a.json()); any = true }
                    a.status == 404 || a.status == 503 -> { missingSince[path] = started; ledgerBy.remove(path); any = true }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* keeps its last word */ }
        }
        if (!any) return
        val next = ledgerBy.values.flatten().toSet() - endedTurns()
        if (next != ledgerTurns) { ledgerTurns = next; pushRunning() }
    }

    /** One `subagent.roster` per bot (two at a time); a gateway without the call is asked again after a while. */
    suspend fun readRoster() {
        val conn = model.connection ?: return
        if (rosterMissingSince > 0 && System.currentTimeMillis() - rosterMissingSince < WorkingLedger.MISSING_RECHECK_MS) return
        val names = model.roster.value.bots.map { it.profile.ifEmpty { "default" } }.distinct().sorted()
        if (names.isEmpty()) return
        val gate = Semaphore(2)
        var unsupported = false
        val answers = coroutineScopeAll(names) { name ->
            gate.withPermit {
                try {
                    val params = if (name == "default") buildJsonObject { } else buildJsonObject { put("profile", name) }
                    name to WorkingLedger.rosterCounts(conn.call("subagent.roster", params, 10_000))
                } catch (e: RpcException) {
                    if (e.code == -32601) unsupported = true
                    null
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
            }
        }
        val next = HashMap(rosterBy.filterKeys { it in names })
        answers.filterNotNull().forEach { (n, m) -> next[n] = m }
        rosterMissingSince = if (unsupported) System.currentTimeMillis() else 0L
        rosterBy = if (unsupported) emptyMap() else next
        val merged = WorkingLedger.merge(rosterBy.values)
        if (merged != ledgerWork) { ledgerWork = merged; pushRunning() }
    }

    /** Turns this app saw end in the last minute: a read that went out before then still names them. */
    private val ended = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun endedTurns(): Set<String> {
        val now = System.currentTimeMillis()
        ended.entries.removeIf { now - it.value > 60_000 }
        return ended.keys
    }

    // ---- Project order, favorites, colours -----------------------------------------------------------------------

    private fun decodeOrder(text: String?): ProjectOrder {
        val o = text?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() } as? kotlinx.serialization.json.JsonObject
            ?: return ProjectOrder()
        fun list(k: String) = (o[k] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNullSafe() } ?: emptyList()
        val colors = (o["colors"] as? kotlinx.serialization.json.JsonObject)?.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.content?.toIntOrNull()?.let { k to it }
        }?.toMap() ?: emptyMap()
        return ProjectOrder(list("order"), list("favorites"), colors)
    }

    private fun JsonPrimitive.contentOrNullSafe(): String? = if (isString) content else null

    private fun saveOrder(next: ProjectOrder) {
        _projectOrder.value = next
        val json = buildJsonObject {
            putJsonArray("order") { next.order.forEach { add(JsonPrimitive(it)) } }
            putJsonArray("favorites") { next.favorites.forEach { add(JsonPrimitive(it)) } }
            put("colors", buildJsonObject { next.colors.forEach { (k, v) -> put(k, v) } })
        }
        accountKey()?.let { store.edit().putString("order:$it", json.toString()).apply() }
    }

    /** Edit: the projects in this order (empty: the default order), on the list at once and synced shortly after. */
    fun setProjectOrder(keys: List<String>) {
        val cur = _projectOrder.value
        if (keys == cur.order) return
        saveOrder(cur.copy(order = keys))
        schedulePush()
    }

    /** Edit's star: a favorite stays above the rest. */
    fun setFavorite(key: String, on: Boolean) {
        val cur = _projectOrder.value
        val next = if (on) (if (key in cur.favorites) return else cur.favorites + key) else (if (key !in cur.favorites) return else cur.favorites - key)
        saveOrder(cur.copy(favorites = next))
        schedulePush()
    }

    /** Why the last order couldn't reach the other devices (the tab shows it once). */
    private val _syncNote = MutableStateFlow<String?>(null)
    val syncNote: StateFlow<String?> = _syncNote
    fun consumeSyncNote() { _syncNote.value = null }

    /** A run of moves (a drag) is written once, 600 ms after the last. */
    private fun schedulePush() {
        pushJob?.cancel()
        pushJob = model.scope.launch {
            delay(PUSH_DELAY_MS)
            try { pushOrder() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                _syncNote.value = "Your project order is saved on this phone but couldn’t reach your other devices: " + (e.message ?: "the gateway didn’t answer.")
            }
        }
    }

    /** An order write is waiting or on its way. */
    val pushingOrder: Boolean get() = pushJob?.isActive == true

    /** The default bot's `profiles.list` row, which carries the synced documents in `ui_meta`. */
    private suspend fun syncRow(): kotlinx.serialization.json.JsonObject? {
        val conn = model.connection ?: return null
        val r = conn.call("profiles.list", buildJsonObject { put("include_sessions", false) }, 30_000)
        val rows = r.asObj()?.arr("profiles")?.mapNotNull { it.asObj() } ?: return null
        return rows.firstOrNull { it.str("name") == "default" } ?: rows.firstOrNull { (it["is_default"] as? JsonPrimitive)?.content == "true" }
    }

    /** Take in another device's order, favorites and colours (the document the owner's iPhone keeps). */
    suspend fun pullOrder() {
        val row = try { syncRow() } catch (e: Exception) { return } ?: return
        val env = row["ui_meta"]?.asObj()?.get(SessionSyncedProjects.metaKey)
        val synced = SessionSyncedProjects.decode(env) ?: return
        val at = SessionSyncedProjects.at(env).toLong()
        val key = accountKey() ?: return
        val data = env.asObj()?.get("data").asObj()
        if (at <= store.getLong("orderAt:$key", 0L)) {
            // A document read before this build kept project settings: take its settings in once.
            if (!store.getBoolean("settingsPulled:$key", false)) {
                store.edit().putBoolean("settingsPulled:$key", true).apply()
                saveSettings(ProjectSettings.merged(data, _settings.value))
            }
            return
        }
        store.edit().putLong("orderAt:$key", at).putBoolean("settingsPulled:$key", true).apply()
        saveOrder(ProjectOrder(synced.projectOrder, synced.favoriteProjects, synced.colors))
        saveSettings(ProjectSettings.decode(data, _settings.value))
    }

    // ---- Project page choices (Sort, Coding Project, Project Settings…) --------------------------------------------

    private fun saveSettings(next: ProjectSettings) {
        _settings.value = next
        accountKey()?.let { store.edit().putString("settings:$it", next.toJson().toString()).apply() }
    }

    private fun changeSettings(next: ProjectSettings) {
        if (next == _settings.value) return
        saveSettings(next)
        schedulePush()
    }

    /** ⋯ › Sort: Needs Me First is kept as no entry. */
    fun setProjectSort(key: String, sort: ProjectSort) {
        val cur = _settings.value
        // Needs Me First is written too (not left out), so another device's choice is replaced by it.
        changeSettings(cur.copy(projectSorts = cur.projectSorts + (key to sort.raw)))
    }

    /**
     * ⋯ › Coding Project (upstream `setCodingProject`): kept even when off, so sync carries it. Turning it on for a
     * folder with no linked repository tries that folder as one (`linkOwnFolderIfUnlinked`).
     */
    fun setCodingProject(key: String, on: Boolean) {
        val cur = _settings.value
        changeSettings(cur.copy(codingProjects = cur.codingProjects + (key to on)))
        if (on && (key.startsWith("/") || key.startsWith("~/"))) model.scope.launch {
            if (_repos.value.list == null) loadRepos()
            val repos = _repos.value
            if (repos.list == null || repos.forProject(key) != null) return@launch
            try { linkRepo(key, key, null) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                if ((e as? GatewayError)?.code == REPO_NOT_GIT) _repos.value = _repos.value.copy(autoLinkFailed = _repos.value.autoLinkFailed + key)
            }
        }
    }

    fun setAutoDone(key: String, rule: ProjectAutoDone) {
        val cur = _settings.value
        changeSettings(cur.copy(projectAutoDone = cur.projectAutoDone + (key to rule.raw)))
    }

    fun setNotify(key: String, level: ProjectNotify) {
        val cur = _settings.value
        changeSettings(cur.copy(projectNotify = cur.projectNotify + (key to level.raw)))
    }

    fun setNewChat(key: String, choice: ProjectNewChat) {
        val cur = _settings.value
        changeSettings(cur.copy(projectNewChat = cur.projectNewChat + (key to choice)))
    }

    /** Icon & Color: the tile's colour shows at once. */
    fun setLook(key: String, look: ProjectLook) {
        val cur = _settings.value
        changeSettings(cur.copy(projectLooks = cur.projectLooks + (key to look)))
        val order = _projectOrder.value
        saveOrder(order.copy(colors = if (look.color == null) order.colors - key else order.colors + (key to look.color)))
    }

    /** A project's Notifications for a chat in [cwd] of [profile] (All when the chat isn't known). */
    fun notifyLevel(cwd: String?, profile: String): ProjectNotify =
        if (_settings.value.projectNotify.isEmpty()) ProjectNotify.ALL else _settings.value.notify(SessionProjects.key(cwd, profile, _projects.value))

    /** Whether a chat in [cwd] of [profile] belongs to a project marked Coding Project (its PR status is asked). */
    fun isCoding(cwd: String?, profile: String): Boolean {
        val key = SessionProjects.key(cwd, profile, _projects.value)
        return key != SessionProjects.homeKey && _settings.value.coding(key)
    }

    /**
     * [pr-status] Asks where these coding chats' code stands (`POST …/sessions/pr-status`): each at most once a minute
     * unless [force] (a chat opened), 32 chats a request, three requests at once. A chat the answer leaves out keeps
     * what it had (leaving out never says there's no pull request).
     */
    suspend fun refreshPullRequests(chats: List<Pair<String, String>>, force: Boolean = false) {
        val http = model.connection?.http ?: return
        if (prRouteMissing) return
        val now = System.currentTimeMillis()
        val ask = synchronized(prInFlight) {
            chats.distinct().filter { (p, i) ->
                val k = PullRequests.key(p, i)
                (force || k !in prInFlight) && (force || now - (prCheckedAt[k] ?: 0L) >= PullRequests.MIN_INTERVAL_MS)
            }.also { list -> list.forEach { (p, i) -> prInFlight += PullRequests.key(p, i) } }
        }
        if (ask.isEmpty()) return
        val fresh = force && ask.size <= 4
        val gate = Semaphore(PullRequests.PARALLEL)
        try {
            kotlinx.coroutines.coroutineScope {
                ask.chunked(PullRequests.CHUNK).map { chunk ->
                    async {
                        gate.withPermit {
                            val keys = chunk.map { (p, i) -> PullRequests.key(p, i) }.toSet()
                            val answer = try {
                                val a = http.request("POST", PullRequests.PATH, body = PullRequests.body(chunk, fresh))
                                if (a.status == 404) { prRouteMissing = true; null }
                                else if (a.status in 200..299) PullRequests.answers(runCatching { a.json() }.getOrNull(), keys) else null
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                            if (answer != null) {
                                synchronized(prInFlight) { keys.forEach { prCheckedAt[it] = System.currentTimeMillis() } }
                                if (answer.isNotEmpty()) { _pullRequests.value = _pullRequests.value + answer; saveMarks() }
                            }
                        }
                    }
                }.awaitAll()
            }
        } finally {
            synchronized(prInFlight) { ask.forEach { (p, i) -> prInFlight -= PullRequests.key(p, i) } }
        }
    }

    /** Thrown by [pullRequestDetail]: the gateway has no `pr-status` route, or it couldn't be reached. */
    class PrDetailException(val unsupported: Boolean) : Exception(if (unsupported) "unsupported" else "unavailable")

    /**
     * [pr-card-detail] The PR card's own ask: this one chat, fresh, with its files and check runs (`detail: true`).
     * The answer without files and runs also updates the chat's mark. A chat the answer leaves out is unmatched.
     */
    suspend fun pullRequestDetail(profile: String, id: String, manual: Boolean = false): PrStatus {
        val http = model.connection?.http ?: throw PrDetailException(false)
        if (manual) prRouteMissing = false
        if (prRouteMissing) throw PrDetailException(true)
        val k = PullRequests.key(profile, id)
        val a = try {
            http.request("POST", PullRequests.PATH, body = PullRequests.body(listOf(profile to id), fresh = true, detail = true))
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { throw PrDetailException(false) }
        if (a.status == 404) { prRouteMissing = true; throw PrDetailException(true) }
        if (a.status !in 200..299) throw PrDetailException(false)
        val answers = PullRequests.answers(runCatching { a.json() }.getOrNull(), setOf(k), detail = true) ?: throw PrDetailException(false)
        val status = answers[k]?.let { if (it.state == PrStatus.State.UNKNOWN) it.copy(unknownReason = PrStatus.UnknownReason.UNMATCHED) else it }
            ?: PrStatus(PrStatus.State.UNKNOWN, unknownReason = PrStatus.UnknownReason.UNMATCHED)
        synchronized(prInFlight) { prCheckedAt[k] = System.currentTimeMillis() }
        val kept = PullRequests.withoutDetail(status)
        if (_pullRequests.value[k] != kept) { _pullRequests.value = _pullRequests.value + (k to kept); saveMarks() }
        return status
    }

    /** [pr-manage] Mark as Closed / Reopen: the owner's own label (`PUT …/pr-mark`), then the chat's status read again. */
    suspend fun setPrClosed(profile: String, id: String, closed: Boolean): PrStatus? {
        val http = model.connection?.http ?: throw GatewayError("gateway-error", "Not connected")
        val a = http.request("PUT", PrMark.PATH, body = PrMark.body(profile, id, closed))
        if (a.status !in 200..299) throw GatewayError("http-${a.status}", if (a.status == 404) "This gateway’s HQ add-on can’t mark chats yet. Update it and try again." else "Try again.")
        refreshPullRequests(listOf(profile to id), force = true)
        return _pullRequests.value[PullRequests.key(profile, id)]
    }

    private fun marksKey(account: String) = "prMarks:$account"

    private fun loadMarks(account: String): Map<String, PrStatus> =
        store.getString(marksKey(account), null)?.let { text -> runCatching { PullRequests.decodeMarks(HermesJson.parseToJsonElement(text)) }.getOrNull() } ?: emptyMap()

    private fun saveMarks() {
        val account = accountKey() ?: return
        store.edit().putString(marksKey(account), PullRequests.encodeMarks(_pullRequests.value.mapValues { PullRequests.withoutDetail(it.value) }).toString()).apply()
    }

    /** `GET …/pr-repos`: a 404, an answer that isn't JSON or one with no `repos` means the gateway has no such route. */
    suspend fun loadRepos() {
        val http = model.connection?.http ?: return
        try {
            val a = http.request("GET", PrRepo.PATH)
            val list = if (a.status in 200..299) PrRepo.list(a.json()) else null
            _repos.value = when {
                list != null -> _repos.value.copy(list = list, unsupported = false, failed = false)
                a.status == 404 || a.status in 200..299 -> _repos.value.copy(list = null, unsupported = true, failed = false)
                else -> _repos.value.copy(failed = true)
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            _repos.value = _repos.value.copy(failed = true)
        }
    }

    /** Link Repository: `PUT …/pr-repos {project, path, public_repo}` → `{repo}`. */
    suspend fun linkRepo(key: String, folder: String, publicRepo: String?): PrRepo {
        val http = model.connection?.http ?: throw GatewayError("gateway-error", "Not connected")
        val a = http.request("PUT", PrRepo.PATH, body = buildJsonObject {
            put("project", key); put("path", folder.trim())
            if (publicRepo.isNullOrBlank()) put("public_repo", kotlinx.serialization.json.JsonNull) else put("public_repo", publicRepo)
        })
        if (a.status == 422 && a.body.contains("not_a_repository")) throw GatewayError(REPO_NOT_GIT, "That folder isn’t a git repository on the computer running Hermes.")
        if (a.status == 422 && a.body.contains("invalid_public_repo")) throw GatewayError("invalid_public_repo", "Write the public repository as owner/repo.")
        if (a.status !in 200..299) throw GatewayError("http-${a.status}", "Couldn’t link the repository. Check the folder and try again.")
        val repo = PrRepo.of(a.json().asObj()?.get("repo"))?.let { if (it.project == null) it.copy(project = key) else it }
            ?: PrRepo(key, folder.trim(), publicRepo = publicRepo?.takeIf { it.isNotBlank() })
        val list = (_repos.value.list ?: emptyList()).filter { it.project != key } + repo
        _repos.value = _repos.value.copy(list = list, failed = false, unsupported = false, autoLinkFailed = _repos.value.autoLinkFailed - key)
        return repo
    }

    /** Unlink: `DELETE …/pr-repos?project=<key>`. */
    suspend fun unlinkRepo(key: String) {
        val http = model.connection?.http ?: throw GatewayError("gateway-error", "Not connected")
        val a = http.request("DELETE", PrRepo.PATH, listOf("project" to key))
        if (a.status !in 200..299 && a.status != 404) throw GatewayError("http-${a.status}", "Couldn’t unlink the repository. Try again.")
        _repos.value = _repos.value.copy(list = _repos.value.list?.filter { it.project != key })
    }

    /**
     * Write the order and favorites into the synced document, keeping its other parts (compare-and-swap where the
     * gateway has revisions). A gateway with no document yet keeps the order on this device only.
     */
    private suspend fun pushOrder() {
        val conn = model.connection ?: return
        val cur = _projectOrder.value
        repeat(3) {
            val row = syncRow() ?: return
            val meta = row["ui_meta"]?.asObj()
            val env = meta?.get(SessionSyncedProjects.metaKey)
            val next = SessionSyncedProjects.amended(env, cur.order, cur.favorites, System.currentTimeMillis().toDouble(), "Android", _settings.value.mergedParts(env.asObj()?.get("data").asObj())) ?: return
            val revisions = row["ui_meta_revisions"]?.asObj()
            val params = buildJsonObject {
                put("name", row.str("name") ?: "default")
                put("ui_meta", buildJsonObject { put(SessionSyncedProjects.metaKey, next) })
                if (revisions != null) put("ui_meta_expected_revisions", buildJsonObject {
                    put(SessionSyncedProjects.metaKey, (revisions[SessionSyncedProjects.metaKey] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0)
                })
            }
            val applied = conn.call("profiles.configure", params, 30_000).asObj()?.get("applied")?.asObj()
            if ((applied?.get("ui_meta") as? JsonPrimitive)?.content == "true") {
                accountKey()?.let { store.edit().putLong("orderAt:$it", SessionSyncedProjects.at(next).toLong()).apply() }
                return
            }
            if (applied?.get("ui_meta_conflicts") == null) throw GatewayError("gateway-error", "This gateway didn’t keep the project order.")
        }
        throw GatewayError("gateway-error", "The project order changed on another device. Try again.")
    }

    /** Delete Project: `projects.delete {id, profile}` for every bot that saved it; its chats and folder stay. */
    suspend fun deleteProject(key: String) {
        val conn = model.connection ?: throw GatewayError("gateway-error", "Not connected")
        val holders = _projects.value.flatMap { (profile, list) ->
            list.filter { !it.isAuto && SessionProjects.key(it, profile) == key }.map { profile to it }
        }
        if (holders.isEmpty()) throw GatewayError("gateway-error", "Only a saved project can be deleted.")
        for ((profile, project) in holders) {
            conn.call("projects.delete", buildJsonObject { put("id", project.id); put("profile", profile) }, 30_000)
        }
        val cur = _projectOrder.value
        saveOrder(cur.copy(order = cur.order - key, favorites = cur.favorites - key))
        refreshProjects(_projects.value.keys.toList())
    }

    /** Edit's trash: only a saved project (not one Hermes found by itself). */
    fun canDelete(key: String): Boolean =
        _projects.value.any { (profile, list) -> list.any { !it.isAuto && SessionProjects.key(it, profile) == key } }

    fun setPrefs(next: SessionsViewPrefs) {
        if (next == _prefs.value) return
        _prefs.value = next
        accountKey()?.let { store.edit().putString("prefs:$it", next.toJson().toString()).apply() }
    }

    fun setBotFilter(profile: String?) {
        _botFilter.value = profile
        accountKey()?.let { k -> store.edit().apply { if (profile == null) remove("bot:$k") else putString("bot:$k", profile) }.apply() }
    }

    // ---- Projects ------------------------------------------------------------------------------------------------

    private var lastProjectsBroadcast: String? = null
    private var projectsChangedJob: kotlinx.coroutines.Job? = null

    /**
     * A `projects.changed {profiles?, profile_seqs?, full_refresh?, broadcast_id?}` (iOS `handleProjectsChanged`): the
     * named bots' projects are read again (all of them for `{}` or a full refresh), once a second at most.
     */
    fun projectsChanged(payload: kotlinx.serialization.json.JsonObject) {
        val broadcast = payload.str("broadcast_id")?.trim()?.takeIf { it.isNotEmpty() }
        if (broadcast != null && broadcast == lastProjectsBroadcast) return
        broadcast?.let { lastProjectsBroadcast = it }
        val known = _projects.value.keys.toList()
        if (known.isEmpty() || _noProjects.value) return
        val only = projectsAffected(payload)
        if (projectsChangedJob?.isActive == true) return
        projectsChangedJob = model.scope.launch {
            delay(1_000)
            refreshProjects(_projects.value.keys.toList(), only)
        }
    }

    /** `projects.tree {preview_limit:3, profile}` for each bot ([only]: just these); a bot whose read fails keeps what it had. */
    suspend fun refreshProjects(profiles: List<String>, only: Set<String>? = null) {
        val conn = model.connection ?: return
        val next = HashMap(_projects.value)
        coroutineScopeAll(profiles.filter { only == null || it in only }) { profile ->
            try {
                val r = conn.call("projects.tree", buildJsonObject { put("preview_limit", 3); put("profile", profile) }, 20_000)
                profile to SessionProject.decodeTree(r)
            } catch (e: RpcException) {
                if (e.code == -32601) _noProjects.value = true
                null
            } catch (e: Exception) { null }
        }.filterNotNull().forEach { (p, list) -> next[p] = list }
        next.keys.retainAll(profiles.toSet())
        _projects.value = next
        if (!_noProjects.value) pullOrder()
    }

    private suspend fun <T, R> coroutineScopeAll(items: List<T>, block: suspend (T) -> R): List<R> =
        kotlinx.coroutines.coroutineScope { items.map { async { block(it) } }.awaitAll() }

    /**
     * New Project: `projects.create {name, folders:[path], use:false, profile}`; with no folder typed the gateway's
     * `~/Projects/<slug>`. Returns the new project.
     */
    suspend fun createProject(name: String, folder: String?, profile: String): SessionProject {
        val conn = model.connection ?: throw GatewayError("gateway-error", "Not connected")
        val typed = name.trim()
        if (typed.isEmpty()) throw GatewayError("gateway-error", "A project needs a name.")
        val path = folder?.trim()?.takeIf { it.isNotEmpty() } ?: SessionProject.autoFolder(typed)
        val r = try {
            conn.call("projects.create", buildJsonObject {
                put("name", typed); putJsonArray("folders") { add(JsonPrimitive(path)) }; put("use", false); put("profile", profile)
            }, 30_000)
        } catch (e: RpcException) {
            if (e.code == -32601) throw GatewayError("gateway-error", NO_PROJECTS)
            throw e
        }
        val p = r.asObj()?.get("project").asObj()
        val made = SessionProject(
            id = p?.str("id") ?: typed, label = p?.str("name") ?: typed, root = p?.str("primary_path") ?: path,
            paths = listOf(p?.str("primary_path") ?: path), sessionCount = 0, hasMore = false,
        )
        _projects.value = _projects.value + (profile to (_projects.value[profile].orEmpty() + made))
        return made
    }

    /** Move to Project: `session.workspace.move {cwd: project.root, session_key, profile}`; the row shows it at once. */
    suspend fun moveToProject(row: SessionRow, project: SessionProject) {
        val conn = model.connection ?: throw GatewayError("gateway-error", "Not connected")
        val before = row.cwd
        model.editSessions { rows -> rows.map { if (it.id == row.id && it.profile == row.profile) it.copy(cwd = project.root) else it } }
        try {
            conn.call("session.workspace.move", buildJsonObject {
                put("cwd", project.root); put("session_key", row.id); put("profile", row.profile)
            }, 30_000)
        } catch (e: Exception) {
            model.editSessions { rows -> rows.map { if (it.id == row.id && it.profile == row.profile) it.copy(cwd = before) else it } }
            if (e is RpcException && e.code == -32601) throw GatewayError("gateway-error", NO_PROJECTS)
            throw e
        }
    }

    /** New Chat in a project: `session.create` in its folder. Returns the stored id. */
    suspend fun newChatIn(profile: String, project: SessionProject?): String {
        val conn = model.connection ?: throw GatewayError("gateway-error", "Not connected")
        // [project-new-chat-model] The project's own model and reasoning, when chosen.
        val choice = project?.let { _settings.value.newChat(SessionProjects.key(it, profile)).createParams }.orEmpty()
        val created = conn.call("session.create", buildJsonObject {
            put("profile", profile); put("follow_profile_config", true)
            if (project != null) { put("cwd", project.root); put("cwd_explicit", true) }
            choice.forEach { (k, v) -> put(k, v) }
        }, 60_000).asObj()
        return (created?.str("stored_session_id") ?: created?.str("session_key") ?: throw GatewayError("gateway-error", "Couldn't start a new chat."))
            .also { model.trackStartedChat(it, profile) }
    }

    // ---- Live status ---------------------------------------------------------------------------------------------

    /** One read at a time: "two reads in a row" means two answers in order, never two overlapping asks. */
    private val liveGate = kotlinx.coroutines.sync.Mutex()

    suspend fun readLive() = liveGate.withLock { readLiveOnce() }

    private suspend fun readLiveOnce() {
        val conn = model.connection ?: return
        val r = try { conn.call("session.active_list", buildJsonObject { }, 10_000) } catch (e: Exception) { return }
        val waiting = HashSet<String>(); val working = HashSet<String>()
        r.asObj()?.arr("sessions")?.forEach { e ->
            val o = e.asObj() ?: return@forEach
            val id = o.str("session_key") ?: o.str("stored_session_id") ?: o.str("id") ?: return@forEach
            when (o.str("status")) {
                "waiting" -> waiting += id
                "working", "starting", "running" -> working += id
            }
        }
        val confirmed = waiting.intersect(lastWaiting)
        lastWaiting = waiting
        val next = Live(confirmed, working + (waiting - confirmed))
        if (next != _live.value) { _live.value = next; pushRunning() }
    }

    // ---- Archived ------------------------------------------------------------------------------------------------

    suspend fun refreshArchived() {
        val http = model.connection?.http ?: return
        _archived.value = _archived.value.copy(loading = true, error = null)
        try {
            val r = http.json("GET", "/api/profiles/sessions", listOf(
                "limit" to "200", "offset" to "0", "min_messages" to "0", "archived" to "only", "order" to "recent", "profile" to "all",
            ))
            val rows = r.asObj()?.arr("sessions")?.mapNotNull { it.asObj()?.let(SessionRow::from) }?.map { it.copy(archived = true) } ?: emptyList()
            _archived.value = Archived(rows)
        } catch (e: Exception) {
            _archived.value = _archived.value.copy(loading = false, error = (e as? GatewayError)?.friendly ?: e.message)
        }
    }

    /** Unarchive from the Archived view: it leaves that list and comes back to Sessions. */
    suspend fun unarchive(row: SessionRow) {
        val before = _archived.value
        _archived.value = before.copy(rows = before.rows.filterNot { it.id == row.id && it.profile == row.profile })
        try {
            model.setSessionArchived(ChatRef(row.profile, row.id), false, row)
        } catch (e: Exception) {
            _archived.value = before
            throw e
        }
    }

    // ---- Mark All as Read ------------------------------------------------------------------------------------------

    /** PATCH `{"unread": false}` for each unread chat, four at a time. Returns how many failed. */
    suspend fun markAllRead(rows: List<SessionRow>): Int {
        val gate = Semaphore(4)
        val failed = coroutineScopeAll(rows.filter { it.unread }) { row ->
            gate.withPermit { runCatching { model.setSessionUnread(ChatRef(row.profile, row.id), false) }.isFailure }
        }
        return failed.count { it }
    }

    // ---- Search ---------------------------------------------------------------------------------------------------

    /** Full-text search, one request per bot (`GET /api/sessions/search?q&profile`), merged and ranked; debounced. */
    fun search(query: String, profiles: List<String>) {
        searchJob?.cancel()
        val q = query.trim()
        if (q.length < 2) { _search.value = Search(query = query); return }
        _search.value = _search.value.copy(query = query, searching = true)
        searchJob = model.scope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            val http = model.connection?.http ?: run { _search.value = Search(query, failed = true, answered = true); return@launch }
            var failed = false
            val lists = coroutineScopeAll(profiles) { profile ->
                try {
                    SessionSearchHit.decode(http.json("GET", "/api/sessions/search", listOf("q" to q, "profile" to profile)), profile)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    failed = true; emptyList()
                }
            }
            val hits = SessionSearch.rank(SessionSearch.merge(lists).filterNot { it.isHidden }, q)
            _search.value = Search(query, hits, searching = false, failed = failed && hits.isEmpty(), answered = true)
        }
    }

    fun clearSearch() { searchJob?.cancel(); _search.value = Search() }

    // ---- Chat Info -------------------------------------------------------------------------------------------------

    /** `session.usage {session_id, profile}`; null when the gateway has none for the chat. */
    suspend fun usage(row: SessionRow): SessionUsage? {
        val conn = model.connection ?: return null
        return try {
            SessionUsage.decode(conn.call("session.usage", buildJsonObject { put("session_id", row.id); put("profile", row.profile) }, 15_000))
        } catch (e: Exception) { null }
    }

    fun gatewayLabel(): String? = model.connection?.http?.account?.displayHost

    companion object {
        const val LIVE_POLL_MS = 30_000L
        const val LIVE_IDLE_MS = 30_000L
        const val LIVE_BUSY_MS = 10_000L
        const val LIVE_CHANGE_MS = 3_000L
        const val LIVE_CONFIRM_MS = 2_000L
        const val STEP_POLL_MS = 2_000L
        const val PUSH_DELAY_MS = 600L
        const val SEARCH_DEBOUNCE_MS = 300L
        const val REPO_NOT_GIT = "not_a_repository"
        const val NO_PROJECTS = "This gateway doesn’t have projects yet. Update Hermes on the computer, then try again." 
    }
}

/** The model's one Sessions center (kept beside it, so [AppModel] needs no new field). */
fun AppModel.sessionsCenter(context: Context): SessionsCenter =
    synchronized(SessionsCenterHolder) { SessionsCenterHolder.of(this, context) }

private object SessionsCenterHolder {
    private val centers = WeakHashMap<AppModel, SessionsCenter>()
    fun of(model: AppModel, context: Context) = centers.getOrPut(model) { SessionsCenter(model, context.applicationContext) }
}

/** The bots a `projects.changed` names (`profiles`, `profile_seqs`' keys); null = every bot (`{}` or `full_refresh`). */
internal fun projectsAffected(payload: kotlinx.serialization.json.JsonObject): Set<String>? {
    if (payload.bool("full_refresh") == true) return null
    val named = (payload.arr("profiles")?.mapNotNull { it.asStr()?.trim()?.takeIf { s -> s.isNotEmpty() } }.orEmpty() +
        (payload["profile_seqs"] as? kotlinx.serialization.json.JsonObject)?.keys.orEmpty()).toSet()
    return named.ifEmpty { null }
}
