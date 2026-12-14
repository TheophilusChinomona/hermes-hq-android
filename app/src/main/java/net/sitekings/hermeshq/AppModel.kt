package net.sitekings.hermeshq

import android.content.Context
import net.sitekings.hermeshq.sessions.sessionsCenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.actions.RowFence
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.attachments.AttachmentCenter
import net.sitekings.hermeshq.chat.RequestCenter
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.model.BOT_CHAT_TITLE
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.RosterRules
import net.sitekings.hermeshq.model.SessionRow
import net.sitekings.hermeshq.model.parseRoster
import net.sitekings.hermeshq.model.parseSidebar
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import java.io.File

/**
 * The app's one model: the current gateway account, its connection, the Bots and Sessions lists and the
 * open chats. Everything it exposes is a StateFlow the Compose UI reads.
 */
class AppModel(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val vault = AccountVault(context)
    val cache = TranscriptCache(context)

    sealed class Phase {
        data object Launching : Phase()
        data class SignedOut(val prefill: GatewayAccount? = null, val reason: String? = null) : Phase()
        data class SignedIn(val account: GatewayAccount) : Phase()
        data class Offline(val account: GatewayAccount, val reason: String) : Phase()
    }

    private val _phase = MutableStateFlow<Phase>(Phase.Launching)
    val phase: StateFlow<Phase> = _phase

    private val _accounts = MutableStateFlow<List<GatewayAccount>>(emptyList())
    val accounts: StateFlow<List<GatewayAccount>> = _accounts

    var connection: GatewayConnection? = null
        private set
    var requests: RequestCenter? = null
        private set
    /** [groups] The account's gateway-hosted group chats (`groups.*`). */
    var groups: net.sitekings.hermeshq.groups.HostedRooms? = null
        private set
    /** The signed-in account's photos and files (spec 1x-attachments). */
    private var attachments: AttachmentCenter? = null
    /** [ui-prefs-sync] Model favourites, lists and presets shared with Hermes Desktop and Webapp, for the gateway in use. */
    private var uiPrefs: net.sitekings.hermeshq.models.UiPreferencesSync? = null
    /** [sync] The settings and library documents every HQ device signed in to this gateway shares (upstream SyncHub). */
    private var settingsSync: net.sitekings.hermeshq.sync.SettingsSyncHub? = null

    data class RosterState(val bots: List<Bot> = emptyList(), val loading: Boolean = true, val error: String? = null, val refreshedAt: Long = 0)
    private val _roster = MutableStateFlow(RosterState())
    val roster: StateFlow<RosterState> = _roster

    data class SessionsState(val rows: List<SessionRow> = emptyList(), val loading: Boolean = true, val error: String? = null)
    private val _sessions = MutableStateFlow(SessionsState())
    val sessions: StateFlow<SessionsState> = _sessions

    /** Row and bot edits shown before the gateway confirms them; list reads lay them over what they return. */
    internal val sessionFence = RowFence<SessionRow> { "${it.profile}/${it.id}" }
    internal val botFence = RowFence<Bot> { it.profile }
    internal fun editSessions(change: (List<SessionRow>) -> List<SessionRow>) { rawRows = change(rawRows); publishSessions() }
    internal fun editRoster(change: (List<Bot>) -> List<Bot>) { _roster.value = _roster.value.copy(bots = change(_roster.value.bots)) }

    /** Bot unread dots: device-local baselines (spec 02 §4). */
    private val unread = UnreadStore(context)

    /** [photoheads] The bots' photos (a bot can wear its avatar instead of its head). */
    private val photos = BotPhotoStore(context, scope)
    private val _unreadBots = MutableStateFlow<Set<String>>(emptySet())
    val unreadBots: StateFlow<Set<String>> = _unreadBots

    private var sessionJobs = ArrayList<Job>()
    private val chats = HashMap<String, ChatSession>()
    private var rosterInFlight: Job? = null
    @Volatile var foreground = true
        private set
    @Volatile var openChatKey: String? = null

    // ---- Alerts (Android's stand-in for the iOS push relay) --------------------------------------------------
    val alertPrefs = net.sitekings.hermeshq.notify.AlertPrefs(context)
    val notifier = net.sitekings.hermeshq.notify.Notifier(context)
    private val alerts = net.sitekings.hermeshq.notify.AlertWatcher(this, notifier, alertPrefs).also { it.start(scope) }

    /** A chat an alert or a shortcut asked to open; the UI pushes it and clears this. */
    val pendingOpen = MutableStateFlow<net.sitekings.hermeshq.notify.ChatTarget?>(null)

    // ---- [system] Reply from an alert, the reply peek, hermes:// links and shares ----------------------------------

    /** Another chat's finished reply while HQ is on screen (upstream ReplyPeek). */
    val peek = net.sitekings.hermeshq.notify.ReplyPeekState()

    /** Short notices over the app ("Already connected to …", "That isn’t available on Android yet."). */
    val linkNotice = MutableStateFlow<String?>(null)

    /** A connect link's address waiting for "Add a Gateway?" while signed in. */
    val connectAsk = MutableStateFlow<String?>(null)

    /** The address a connect link put in the sign-in form (the form fills it once; nothing signs in by itself). */
    val signInAddress = MutableStateFlow<String?>(null)

    /** What another app shared, waiting for a bot to be picked (nothing is sent until the person sends it). */
    val pendingShare = MutableStateFlow<net.sitekings.hermeshq.links.SharedItems?>(null)

    private val heldLinks = net.sitekings.hermeshq.links.DeepLinkQueue()
    private var sessionLinkJob: Job? = null

    /** A hermes:// link from outside the app. Anything that fails a bound is ignored. */
    fun openLink(raw: String?) {
        if (net.sitekings.hermeshq.widgets.TileWidgetRoute.take(raw)) return // [tile-widgets]
        val link = net.sitekings.hermeshq.links.DeepLink.parse(raw) ?: return
        val phase = _phase.value
        when (link) {
            is net.sitekings.hermeshq.links.DeepLink.Connect -> when (phase) {
                is Phase.SignedOut -> signInAddress.value = link.address
                is Phase.SignedIn -> {
                    if (net.sitekings.hermeshq.links.ConnectLinkRule.sameGateway(phase.account, link.address)) {
                        linkNotice.value = net.sitekings.hermeshq.links.ConnectLinkRule.alreadyConnected(phase.account.displayHost)
                    } else connectAsk.value = link.address
                }
                else -> heldLinks.hold(raw!!)
            }
            is net.sitekings.hermeshq.links.DeepLink.Session -> {
                if (phase !is Phase.SignedIn) { heldLinks.hold(raw!!); return }
                openSessionLink(link.id)
            }
            is net.sitekings.hermeshq.links.DeepLink.Other -> {
                if (phase is Phase.SignedIn) linkNotice.value = net.sitekings.hermeshq.links.DeepLink.unavailable("Android")
            }
        }
    }

    /** "Add a Gateway?" › Continue: the sign-in form for a new gateway, with the link's address in it. */
    fun continueConnect() {
        val address = connectAsk.value ?: return
        connectAsk.value = null
        addGateway()
        signInAddress.value = address
    }

    private fun openSessionLink(id: String) {
        sessionLinkJob?.cancel()
        sessionLinkJob = scope.launch {
            kotlinx.coroutines.withTimeoutOrNull(net.sitekings.hermeshq.links.SessionLinkRoute.WAIT_MS) {
                kotlinx.coroutines.flow.combine(_sessions, _roster) { s, r ->
                    net.sitekings.hermeshq.links.SessionLinkRoute.step(id, s.rows, r.bots, loaded = !s.loading && r.refreshedAt > 0)
                }.first { it != net.sitekings.hermeshq.links.SessionLinkRoute.Step.Wait }
            }?.let { step ->
                if (step is net.sitekings.hermeshq.links.SessionLinkRoute.Step.Open && _phase.value is Phase.SignedIn) pendingOpen.value = step.target
            }
        }
    }

    init {
        net.sitekings.hermeshq.settings.MainBotRequest.noteStandingTitles() // [presence]
        // Links held while signed out (or launching) are replayed once, after signing in.
        scope.launch {
            _phase.collect { p ->
                if (p is Phase.SignedIn || p is Phase.SignedOut) heldLinks.drain().forEach { openLink(it) }
                if (p !is Phase.SignedIn) { connectAsk.value = null; sessionLinkJob?.cancel(); peek.dismiss() }
            }
        }
    }

    /**
     * A reply typed in an alert: sent through the chat's own send, as the composer sends it. False when HQ isn't
     * signed in to a gateway within a few seconds (the words then wait as the chat's draft).
     */
    suspend fun replyFromNotification(target: net.sitekings.hermeshq.notify.ChatTarget, text: String): Boolean {
        kotlinx.coroutines.withTimeoutOrNull(10_000) { _phase.first { it !is Phase.Launching } }
        if (_phase.value !is Phase.SignedIn) return false
        val conn = connection ?: return false
        // [all-gateways] A reply to another gateway's chat never goes through the gateway in use: it waits as that chat's draft.
        if (target.accountKey != null && target.accountKey != conn.http.account.key) return false
        if (!foreground) conn.resume()
        val chat = try { chat(target.storedId, target.profile, target.title) } catch (e: IllegalStateException) { return false }
        chat.send(text)
        notifier.cancel(target)
        scope.launch {
            // Stay with the chat until its turn ends, then let it go (and the background pause runs again).
            kotlinx.coroutines.withTimeoutOrNull(5_000) { chat.state.first { it.busy || it.queued.isNotEmpty() } }
            kotlinx.coroutines.withTimeoutOrNull(10 * 60_000L) { chat.state.first { !it.busy && it.queued.isEmpty() } }
            if (openChatKey != target.key) {
                chat.state.value.draftReturn?.let { words ->
                    chat.consumeDraftReturn()
                    keepReplyAsDraft(target, words)
                    notifier.replyFailed(target)
                }
                leaveChat(target.storedId, target.profile)
            }
            if (!foreground) onBackground()
        }
        return true
    }

    /**
     * A share's words go into the chat's draft (after anything typed there) and its photos into the chat's tray, as if
     * picked in the composer. Nothing is sent.
     */
    fun attachShare(items: net.sitekings.hermeshq.links.SharedItems, profile: String, storedId: String) {
        val account = connection?.http?.account ?: return
        if (items.text.isNotBlank()) {
            val drafts = net.sitekings.hermeshq.chat.ChatDrafts.get(context)
            val key = net.sitekings.hermeshq.chat.ChatDrafts.key(account.key, profile, storedId)
            val before = drafts.read(key)
            drafts.write(key, if (before.isBlank()) items.text else "$before\n\n${items.text}")
        }
        if (items.images.isNotEmpty()) {
            val chat = chat(storedId, profile, BOT_CHAT_TITLE)
            chat.attachments?.add(chat.attachmentScope, profile, items.images, net.sitekings.hermeshq.chat.attachments.AttachmentImporter.Origin.PHOTOS)
        }
    }

    /** A reply that couldn't go waits in its chat's draft, after anything already typed there. */
    fun keepReplyAsDraft(target: net.sitekings.hermeshq.notify.ChatTarget, text: String) {
        val accountKey = target.accountKey ?: connection?.http?.account?.key ?: (_phase.value as? Phase.SignedOut)?.prefill?.key ?: return
        val drafts = net.sitekings.hermeshq.chat.ChatDrafts.get(context)
        val key = net.sitekings.hermeshq.chat.ChatDrafts.key(accountKey, target.profile, target.storedId)
        val before = drafts.read(key)
        drafts.write(key, if (before.isBlank()) text else "$before\n\n$text")
    }

    /** The open chat bound to a runtime session id, if any (alerts name it and open it). */
    fun chatForRuntime(runtimeId: String): ChatSession? = chats.values.firstOrNull { it.runtimeId == runtimeId }

    /** The chats open in this app now (the Sessions tab names a running one's step on its project's row). */
    fun openChats(): List<ChatSession> = chats.values.toList()

    init {
        scope.launch { _phase.collect { if (it !is Phase.SignedIn) net.sitekings.hermeshq.notify.ConnectionService.stop(context) } }
    }

    private fun syncService() {
        val on = alertPrefs.keepConnected.value && _phase.value is Phase.SignedIn
        if (on) net.sitekings.hermeshq.notify.ConnectionService.start(context)
        else net.sitekings.hermeshq.notify.ConnectionService.stop(context)
    }

    fun setKeepConnected(on: Boolean) {
        alertPrefs.setKeepConnected(on)
        syncService()
    }

    // ---- Launch & sign-in ------------------------------------------------------------------------------------

    fun launch() {
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                vault.load().also { s ->
                    // [all-gateways] Caches once named by a 32-bit hash move to full-key names before anything reads them.
                    runCatching {
                        net.sitekings.hermeshq.gateways.CacheKeyMigration(context).runIfNeeded(s.accounts.map { it.key })
                        alertPrefs.adoptUnscopedMutes(s.accounts.map { it.key })
                    }.onFailure { android.util.Log.w("HQ", "cache names: ${it.javaClass.simpleName}") }
                }
            }
            _accounts.value = saved.accounts
            switcher.start()
            val current = saved.currentAccount
            when {
                current == null -> _phase.value = Phase.SignedOut()
                !current.signedIn -> _phase.value = Phase.SignedOut(current, "Sign in again.")
                else -> restore(current)
            }
        }
    }

    private suspend fun restore(account: GatewayAccount) {
        val http = makeHttp(account)
        try {
            SignIn.restore(http)
            begin(http)
        } catch (e: GatewayError) {
            if (e.isRejection) {
                saveAccount(http.account.copy(cookies = emptyList(), nous = null, rejected = true))
                _phase.value = Phase.SignedOut(http.account, "Sign in again.")
            } else {
                // Keep the credentials and paint from cache; the connection keeps retrying.
                begin(http)
            }
        }
    }

    fun retryLaunch() = launch()

    suspend fun signInPassword(url: String, username: String, password: String) {
        val account = SignIn.password(url, username, password)
        if (account.isDemo) prepareDemo(account)
        saveAccount(account, makeCurrent = true)
        begin(makeHttp(account))
    }

    /** Try the Demo: the built-in demo gateway, answered in-process with invented bots; nothing leaves the phone. */
    suspend fun signInDemo() {
        val account = net.sitekings.hermeshq.demo.DemoGateway.account()
        prepareDemo(account)
        saveAccount(account, makeCurrent = true)
        begin(makeHttp(account))
    }

    /** What the demo keeps on the phone, as a real gateway's chats would: a thread under Atlas's reply, two bots with news. */
    private fun prepareDemo(account: GatewayAccount) {
        val seed = net.sitekings.hermeshq.demo.DemoState
        net.sitekings.hermeshq.chat.ThreadLinks.get(context).add(account.key, net.sitekings.hermeshq.chat.BotThreadLink(
            seed.THREAD_CHAT, "default", seed.ATLAS_CHAT, System.currentTimeMillis() / 1000.0 - 3300, anchorRow = seed.ANCHOR_ROW,
        ))
        val bots = parseRoster(buildJsonObject { put("profiles", kotlinx.serialization.json.JsonArray(seed.UNREAD_BOTS.map { buildJsonObject { put("name", it) } })) })
        bots.forEach { unread.markUnread(account.key, it) }
    }

    suspend fun startNous(url: String): SignIn.NousAttempt = SignIn.startNous(url)

    suspend fun finishNous(attempt: SignIn.NousAttempt) {
        val account = attempt.finish()
        saveAccount(account, makeCurrent = true)
        begin(makeHttp(account))
    }

    /** A gateway signed in to elsewhere (Hermes Cloud's agent): saved, made current and opened, as a Nous sign-in is. */
    fun adoptAccount(account: GatewayAccount) {
        scope.launch {
            saveAccount(account, makeCurrent = true)
            begin(makeHttp(account))
        }
    }

    private fun makeHttp(account: GatewayAccount) = GatewayHttp(
        account,
        onAccountChanged = { a -> scope.launch(Dispatchers.IO) { vault.replace(a); _accounts.value = vault.load().accounts } },
        onRejected = { a -> scope.launch { _phase.value = Phase.SignedOut(a, "Your sign-in ended. Sign in again.") } },
    )

    private suspend fun saveAccount(account: GatewayAccount, makeCurrent: Boolean = false) = withContext(Dispatchers.IO) {
        val s = if (makeCurrent) vault.saveCurrent(account) else vault.replace(account)
        _accounts.value = s.accounts
    }

    private fun begin(http: GatewayHttp) {
        endSession()
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
        connection = conn
        val rc = RequestCenter(conn, scope).also { it.start() }
        requests = rc
        attachments = AttachmentCenter(context, conn, scope)
        val rooms = net.sitekings.hermeshq.groups.HostedRooms.forConnection(conn, scope, profiles = { _roster.value.bots.map { it.profile } },
            owner = { _roster.value.bots.let { b -> (b.firstOrNull { it.profile == "default" } ?: b.firstOrNull { it.isDefault })?.profile } })
        groups = rooms
        _roster.value = RosterState(bots = readRosterCache(http.account) ?: emptyList(), loading = true)
        _sessions.value = SessionsState()
        rawRows = emptyList()
        loadReadState(http.account)
        photos.use(http.account.key)
        alerts.reset()
        _phase.value = Phase.SignedIn(http.account)
        switchingTo = null
        landAlert(http.account.key)
        switcher.switched(http.account.key)
        gatewayPool.clearAuthPark(http.account.key)
        reconcileGateways()
        if (foreground) syncService()
        conn.start()
        startUiPrefs(http)
        settingsSync = net.sitekings.hermeshq.sync.SettingsSyncHub(context, http.account.key, net.sitekings.hermeshq.sync.SettingsSyncHub.transport(conn), scope)
        // [perf-log] Logs go to the gateway signed in to, through its own hermes-hq-push add-on, and nowhere else.
        net.sitekings.hermeshq.diagnostics.LogUploader.shared.setSender({ body ->
            conn.http.request("POST", net.sitekings.hermeshq.diagnostics.LogUploader.ROUTE, body = body, timeoutS = 30).status
        }, http.account.key)
        sessionJobs += scope.launch { conn.readyCount.collect { if (it > 0) { refreshRoster(); refreshSessions() } } }
        // [groups] Each new socket lists the rooms again (once the roster names the bots); a roster change may add an owner.
        sessionJobs += scope.launch { conn.readyCount.collect { if (it > 0 && _roster.value.bots.isNotEmpty()) rooms.connectionReady() } }
        sessionJobs += scope.launch { _roster.collect { if (it.bots.isNotEmpty() && conn.link.value is GatewayConnection.Link.Ready) rooms.refresh() } }
        sessionJobs += scope.launch {
            conn.events.collect { e ->
                if (e.type == "sessions.changed") {
                    lastChangeEvent = System.currentTimeMillis()
                    sessionsChangedSoon()
                    sessionsCenterOrNull()?.sessionsChanged()
                } else if (e.type == "projects.changed") sessionsCenterOrNull()?.projectsChanged(e.payload)
            }
        }
        // [refresh] Polls stand in for a gateway that doesn't broadcast `sessions.changed` (upstream SessionStoreTiming:
        // 30 s while the list is on screen, 120 s off it), only while the app is in front.
        sessionJobs += scope.launch {
            while (true) {
                delay(5_000)
                val quiet = System.currentTimeMillis() - lastChangeEvent > 120_000
                val gap = if (sessionsListVisible) 30_000 else 120_000
                if (foreground && quiet && System.currentTimeMillis() - lastSessionsRead >= gap) refreshSessionsNow()
            }
        }
        sessionsCenter(context).attach()
        sessionJobs += scope.launch {
            while (true) {
                delay(30_000)
                if (foreground || (alertPrefs.keepConnected.value && System.currentTimeMillis() - lastBackgroundRoster >= 60_000)) {
                    if (!foreground) lastBackgroundRoster = System.currentTimeMillis()
                    refreshRoster()
                }
            }
        }
        sessionJobs += scope.launch {
            conn.link.collect { l -> if (l is GatewayConnection.Link.SignedOut) _phase.value = Phase.SignedOut(conn.http.account, "Sign in again.") }
        }
    }

    private var lastBackgroundRoster = 0L

    // [ui-prefs-sync] Started with each gateway session (upstream SyncHub.activated): pulled at once, on returning to the
    // app and as rosters arrive (throttled); local changes go out after a short wait.
    private fun startUiPrefs(http: GatewayHttp) {
        val key = http.account.key
        val sync = net.sitekings.hermeshq.models.UiPreferencesSync(
            key, net.sitekings.hermeshq.models.ModelPrefs.get(context, key), net.sitekings.hermeshq.settings.ProviderPrefs.get(context, key),
            net.sitekings.hermeshq.models.GatewayUiPreferencesChannel(http), net.sitekings.hermeshq.models.UiPreferencesSync.bookkeeping(context), scope,
        )
        uiPrefs = sync
        sync.start()
        sessionJobs += scope.launch { _roster.collect { if (it.bots.isNotEmpty()) sync.pullSoon(force = false) } }
    }

    /** Sign Out and Remove Gateway: the account's model favourites, recents and sync bookkeeping go with it. */
    private fun forgetModelPrefs(key: String) {
        net.sitekings.hermeshq.models.ModelPrefs.forget(context, key)
        net.sitekings.hermeshq.models.UiPreferencesSync.forget(context, key)
        net.sitekings.hermeshq.sync.SettingsSyncHub.forget(context, key)
        net.sitekings.hermeshq.models.ModelCatalogCache.forget(key)
        net.sitekings.hermeshq.models.ModelPresets.forget(key)
    }

    private fun endSession() {
        uiPrefs?.stop(); uiPrefs = null   // as upstream SyncHub.tearDown: leaving the app is what flushes
        settingsSync?.stop(); settingsSync = null
        if (connection != null) net.sitekings.hermeshq.diagnostics.LogUploader.shared.setSender(null)
        sessionJobs.forEach { it.cancel() }; sessionJobs.clear()
        chats.values.forEach { it.close() }; chats.clear()
        connection?.stop(); connection = null
        requests?.clear(); requests = null
        groups?.shutdown(); groups = null
        attachments?.close(); attachments = null
    }

    fun signOut() {
        val conn = connection ?: return
        val account = conn.http.account
        scope.launch {
            if (!account.isNous) runCatching { conn.http.request("POST", "/auth/logout", timeoutS = 5) }
            val center = attachments
            endSession()
            center?.purge()
            net.sitekings.hermeshq.notify.ConnectionService.stop(context)
            cache.purge(account.key)
            photos.purge(account.key)
            forgetModelPrefs(account.key)
            withContext(Dispatchers.IO) { vault.remove(account.key) }
            net.sitekings.hermeshq.diagnostics.LogUploader.shared.forget(account.key)
            val next = withContext(Dispatchers.IO) { vault.load() }
            _accounts.value = next.accounts
            next.currentAccount?.takeIf { it.signedIn }?.let { restore(it) } ?: run { _phase.value = Phase.SignedOut(next.currentAccount) }
        }
    }

    fun switchTo(account: GatewayAccount) {
        scope.launch {
            // [all-gateways] The gateway's pooled socket and reads end first, and its freshest saved sign-in is used (a
            // parked gateway's reads may have renewed it meanwhile), so two clients never hold one account at once.
            switchingTo = account.key
            gatewayPool.release(account.key)
            val fresh = withContext(Dispatchers.IO) {
                vault.setCurrent(account.key)
                vault.load().accounts.firstOrNull { it.key == account.key }
            } ?: account
            endSession()
            if (fresh.signedIn) restore(fresh) else { switchingTo = null; _phase.value = Phase.SignedOut(fresh) }
        }
    }

    /** Settings › Gateway › Rename: a name for this gateway on this phone (blank: its address). */
    fun renameAccount(key: String, label: String?) {
        scope.launch {
            val next = withContext(Dispatchers.IO) {
                vault.update { s -> s.copy(accounts = s.accounts.map { if (it.key == key) it.copy(label = label?.trim()?.takeIf { l -> l.isNotEmpty() }?.take(60)) else it }) }
            }
            _accounts.value = next.accounts
        }
    }

    /** Settings › Gateway › Remove: a gateway that isn't the one in use leaves this phone with its sign-in and chats. */
    fun removeAccount(key: String) {
        if (connection?.http?.account?.key == key) { signOut(); return }
        scope.launch {
            gatewayPool.release(key)
            cache.purge(key)
            withContext(Dispatchers.IO) { roomCache.remove(key) }
            forgetModelPrefs(key)
            net.sitekings.hermeshq.diagnostics.LogUploader.shared.forget(key)
            val next = withContext(Dispatchers.IO) { vault.remove(key) }
            _accounts.value = next.accounts
        }
    }

    fun addGateway() {
        endSession()
        _phase.value = Phase.SignedOut()
    }

    fun onForeground() {
        val was = foreground
        foreground = true
        backgroundJob?.cancel()
        // [perf-returns] The dial after a return says how long the app was away.
        if (!was) backgroundAt?.let { at -> connection?.noteReturn(System.currentTimeMillis() - at) }
        backgroundAt = null
        if (!was) net.sitekings.hermeshq.settings.AppPrefs.get(context).launchCameToFront(connection?.http?.account?.key) // [restore]
        connection?.resume()
        switcher.appDidBecomeActive()   // [all-gateways]
        gatewayPool.setAppActive(true)
        if (_phase.value is Phase.SignedIn) syncService()
        // [refresh] Back in front: the lists catch up at once (another device may have read or answered meanwhile).
        if (!was && connection != null) { refreshSessions(); refreshRoster(); sessionsCenterOrNull()?.sessionsChanged() }
        if (!was) uiPrefs?.pullSoon(force = true)
        publishSessions()
    }

    private var backgroundJob: Job? = null
    @Volatile private var backgroundAt: Long? = null
    fun onBackground() {
        foreground = false
        backgroundAt = System.currentTimeMillis()
        net.sitekings.hermeshq.settings.AppPrefs.get(context).launchWentToBackground() // [restore]
        // [all-gateways] Other gateways' sockets close as HQ leaves the screen (no service keeps them), and their news waits.
        switcher.appDidEnterBackground()
        gatewayPool.setAppActive(false)
        publishSessions()
        uiPrefs?.let { s -> scope.launch { s.flushNow() } }
        settingsSync?.let { s -> scope.launch { s.flushNow() } }
        net.sitekings.hermeshq.diagnostics.LogUploader.shared.kick("background", force = true)
        backgroundJob?.cancel()
        backgroundJob = scope.launch {
            delay(25_000) // grace period (spec 01 §13.7)
            if (!foreground && !alertPrefs.keepConnected.value && chats.values.none { it.state.value.busy }) connection?.pause()
        }
    }

    // ---- [all-gateways] Other saved gateways: their news, All Gateways Together ---------------------------------

    val gatewayPrefs = net.sitekings.hermeshq.gateways.GatewayPrefs.get(context)

    /** A bot picked in the merged list on another gateway, opened once the switch to it lands (never on any other gateway). */
    data class PendingBot(val accountKey: String, val profile: String)
    val pendingBot = MutableStateFlow<PendingBot?>(null)

    /** A group chat picked in the merged list on another gateway, opened once the switch to it lands. */
    data class PendingRoom(val accountKey: String, val roomKey: String)
    val pendingRoom = MutableStateFlow<PendingRoom?>(null)

    /** A tapped alert's chat waiting for the switch to its gateway to land (dropped if any other gateway lands first). */
    @Volatile private var pendingAlert: net.sitekings.hermeshq.notify.ChatTarget? = null


    /** The gateway a switch is going to, until it lands (the pool and the news check treat it as the one in use). */
    @Volatile private var switchingTo: String? = null
    private val currentKey: String? get() = switchingTo ?: (_phase.value as? Phase.SignedIn)?.account?.key

    /** One writer for parked gateways' renewals, in the order they happen. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val secondaryWrites = Dispatchers.IO.limitedParallelism(1)

    /**
     * A client for a saved gateway that isn't in use, made from its own saved sign-in exactly as the gateway in use is
     * (its own cookie jar or bearer, its own renewal, a refusal ends its session). A renewal or refusal is saved only while
     * the saved copy is still the one this client started from: a newer sign-in, or the gateway in use, owns it otherwise.
     */
    internal fun secondaryHttp(account: GatewayAccount): GatewayHttp {
        var base = account
        return GatewayHttp(
            account,
            onAccountChanged = { a ->
                scope.launch(secondaryWrites) {
                    val next = vault.update { s ->
                        val saved = s.accounts.firstOrNull { it.key == a.key }
                        if (saved != base || connection?.http?.account?.key == a.key) s
                        else { base = a; s.copy(accounts = s.accounts.map { if (it.key == a.key) a else it }) }
                    }
                    _accounts.value = next.accounts
                }
            },
            onRejected = {},
        )
    }

    /** The news check for the other saved gateways ("N New", "Signed Out", "Can’t Reach" in the title menu). */
    val switcher = net.sitekings.hermeshq.gateways.GatewaySwitcherModel(
        scope,
        accounts = { _accounts.value },
        parkedChats = { a ->
            net.sitekings.hermeshq.gateways.GatewayNews.parkedChats(
                readRosterCache(a).orEmpty(), baselineMs = { unread.baselineMs(a.key, it) }, marked = { it in unread.unreadSet(a.key) },
            )
        },
        makeProbe = { net.sitekings.hermeshq.gateways.HttpParkedReader(secondaryHttp(it)) },
    )

    /** All Gateways Together: the other gateways' sockets and rosters. */
    val gatewayPool = net.sitekings.hermeshq.gateways.MultiGatewayPool(
        scope,
        accounts = { _accounts.value },
        makeLink = { a, s -> net.sitekings.hermeshq.gateways.ConnectionLink(GatewayConnection(secondaryHttp(a), s, defaultProfile = { "default" }, answersRequests = false)) },
        cachedBots = { readRosterCache(it).orEmpty() },
        saveRoster = { a, json -> writeRosterCache(a, json) },
        unreadOf = { a, bots -> unread.update(a.key, bots, openChatKey = null) },
        // [all-gateways] Another gateway's group chats, read over its own socket (it never makes rooms: no owner).
        makeRooms = { link, s, profiles ->
            net.sitekings.hermeshq.groups.HostedRooms({ m, p, t -> link.call(m, p, t) }, link.events, profiles, owner = { null }, s)
        },
        // [all-gateways] Its room list from the last run, so a gateway not connected yet still shows its group chats.
        cachedRooms = { roomCache.read(it.key) },
        saveRooms = { a, rooms -> scope.launch(Dispatchers.IO) { roomCache.write(a.key, rooms) } },
    )
    private val roomCache by lazy { net.sitekings.hermeshq.gateways.RoomListCache(context.filesDir) }

    init {
        switcher.currentKey = { currentKey }
        switcher.skipAccounts = { gatewayPool.livePooledKeys }
        switcher.liveUnreadCount = { gatewayPool.liveUnreadCount(it) }
        gatewayPool.onTurnEnd = { a, e, profile, bot -> scope.launch { secondaryTurnEnded(a, e, profile, bot) } }
        // Added, removed, renamed, signed in or out (not a renewal): news is read again and the pool follows.
        scope.launch {
            _accounts.map { list -> list.map { Triple(it.key, it.label, it.signedIn) } }.distinctUntilChanged().drop(1).collect {
                switcher.accountsChanged()
                gatewayPrefs.prune(_accounts.value.map { it.key }.toSet())
                reconcileGateways()
            }
        }
        scope.launch { gatewayPrefs.allGateways.drop(1).collect { reconcileGateways() } }
        scope.launch { _phase.collect { if (it !is Phase.SignedIn) { switchingTo = null; pendingBot.value = null; pendingRoom.value = null; pendingAlert = null; gatewayPool.tearDownAll() } } }
        scope.launch { net.sitekings.hermeshq.gateways.CloudSleepTracker.sleeping.drop(1).collect { reconcileGateways() } }
    }

    private fun reconcileGateways() {
        val key = currentKey ?: return gatewayPool.tearDownAll()
        gatewayPool.reconcile(key, gatewayPrefs.allGateways.value)
    }

    /** Whether the merged list is in effect: the switch is on and two or more gateways are saved. */
    fun allGatewaysActive(on: Boolean = gatewayPrefs.allGateways.value, accounts: List<GatewayAccount> = _accounts.value): Boolean =
        net.sitekings.hermeshq.gateways.AllGatewaysMode.effective(on, accounts, accounts.firstOrNull { it.key == currentKey })

    /**
     * Opens [profile]'s Bot Chat on the gateway [accountKey] (iOS `focusGatewayForUnifiedOpen`): the gateway in use opens
     * it at once; another one is switched to first, keeping the merged list, and a signed-out one asks to sign in again.
     */
    fun openOnGateway(accountKey: String, profile: String) {
        val target = _accounts.value.firstOrNull { it.key == accountKey } ?: return
        if (accountKey == currentKey) { pendingBot.value = PendingBot(accountKey, profile); return }
        if (!switcher.hasUsableSession(target) || accountKey in gatewayPool.parkedAuthKeys) { pendingBot.value = null; signInAgain(accountKey); return }
        if (gatewayPool.context(accountKey)?.status == net.sitekings.hermeshq.gateways.SecondaryStatus.SLEEPING) gatewayPool.wakeAndConnect(accountKey)
        pendingRoom.value = null; pendingAlert = null
        pendingBot.value = PendingBot(accountKey, profile)
        switchTo(target)
    }

    /** A gateway whose sign-in ended (or was refused in a news read): its sign-in form, prefilled (iOS AddGatewayFlow prefill). */
    fun signInAgain(accountKey: String) {
        val target = _accounts.value.firstOrNull { it.key == accountKey } ?: return
        scope.launch {
            gatewayPool.release(accountKey)
            withContext(Dispatchers.IO) { vault.setCurrent(accountKey) }
            endSession()
            _phase.value = Phase.SignedOut(target, "Sign in again.")
        }
    }

    // ---- [all-gateways] Alerts from the other gateways ----------------------------------------------------------------

    private val seenTurnEnds = net.sitekings.hermeshq.gateways.SeenTurnEnds()

    /**
     * A reply finished on a pooled gateway that isn't in use (iOS `notificationsSecondaryTurnEnded`): a peek on screen, an
     * alert off it, named for that gateway and tagged with its account key. Never for the gateway in use (its own alerts
     * cover it), never for a bot muted on that gateway, and once per turn end.
     */
    internal fun secondaryTurnEnded(account: GatewayAccount, event: net.sitekings.hermeshq.net.GatewayEvent, profile: String, bot: Bot?) {
        val title = _accounts.value.firstOrNull { it.key == account.key }?.let { net.sitekings.hermeshq.settings.GatewayNaming.title(it) }
            ?: net.sitekings.hermeshq.settings.GatewayNaming.title(account)
        val alert = net.sitekings.hermeshq.gateways.SecondaryAlerts.from(account.key, title, event, profile, bot) ?: return
        val first = seenTurnEnds.remember(alert.dedupKey)
        val decision = net.sitekings.hermeshq.gateways.SecondaryAlerts.decide(
            alert, allGatewaysActive(), currentKey, alertPrefs.isMuted(account.key, profile), foreground, first,
        )
        val who = net.sitekings.hermeshq.notify.NotificationWho(alert.sender, alert.gatewayTitle, bot = true)
        when (decision) {
            net.sitekings.hermeshq.gateways.SecondaryAlerts.Decision.SKIP -> {}
            net.sitekings.hermeshq.gateways.SecondaryAlerts.Decision.PEEK -> {
                val copy = net.sitekings.hermeshq.notify.NotificationText.notification(alert.kind, who, alert.text)
                peek.show(net.sitekings.hermeshq.notify.PeekAlert(alert.sender.ifEmpty { "New reply" }, if (alert.text.isBlank()) "" else copy.body, alert.gatewayTitle, alert.target))
            }
            net.sitekings.hermeshq.gateways.SecondaryAlerts.Decision.POST -> {
                // No Reply button: words typed there would have to go through the gateway in use.
                val copy = net.sitekings.hermeshq.notify.NotificationText.notification(alert.kind, who, alert.text, previews = alertPrefs.previews.value)
                notifier.post(copy, alert.target, needsYou = false, reply = false)
            }
        }
    }

    /** Where a tapped alert or peek goes: here, another saved gateway (switch first), or nowhere. */
    fun alertRoute(target: net.sitekings.hermeshq.notify.ChatTarget): net.sitekings.hermeshq.gateways.AlertRoute.Step =
        net.sitekings.hermeshq.gateways.AlertRoute.route(target, connection?.http?.account?.key, _accounts.value.map { it.key }.toSet())

    /**
     * Opens another gateway's alert (iOS `openScopedNotifiedChat`): HQ switches to that gateway, keeping the merged list,
     * and the chat opens once it lands there; a signed-out gateway asks to sign in again.
     */
    fun switchForAlert(target: net.sitekings.hermeshq.notify.ChatTarget) {
        val key = target.accountKey ?: return
        val account = _accounts.value.firstOrNull { it.key == key } ?: run { linkNotice.value = net.sitekings.hermeshq.gateways.AlertRoute.GONE; return }
        if (key == connection?.http?.account?.key) { pendingOpen.value = target; return }
        notifier.cancel(target)
        if (!switcher.hasUsableSession(account) || key in gatewayPool.parkedAuthKeys) { pendingAlert = null; signInAgain(key); return }
        if (gatewayPool.context(key)?.status == net.sitekings.hermeshq.gateways.SecondaryStatus.SLEEPING) gatewayPool.wakeAndConnect(key)
        pendingAlert = target
        pendingBot.value = null; pendingRoom.value = null
        switchTo(account)
    }

    /** A gateway landed: the alert waiting for it opens; one waiting for any other gateway is dropped. */
    private fun landAlert(accountKey: String) {
        val waiting = pendingAlert ?: return
        pendingAlert = null
        if (waiting.accountKey == accountKey) pendingOpen.value = waiting
    }

    /** The bot head a tagged alert from another gateway shows (null: the gateway in use's own, looked up as usual). */
    fun scopedBotFor(target: net.sitekings.hermeshq.notify.ChatTarget): net.sitekings.hermeshq.model.Head? {
        val key = target.accountKey ?: return null
        if (key == connection?.http?.account?.key) return null
        val bot = gatewayPool.context(key)?.bots?.firstOrNull { it.profile == target.profile }
            ?: _accounts.value.firstOrNull { it.key == key }?.let { a -> readRosterCache(a)?.firstOrNull { it.profile == target.profile } }
        return bot?.let { net.sitekings.hermeshq.gateways.GatewayIsolation.head(it) } ?: net.sitekings.hermeshq.model.Head.default(target.profile)
    }

    // ---- [all-gateways] Other gateways' group chats ---------------------------------------------------------------------

    /** Opens the room [roomKey] on the gateway [accountKey], switching to that gateway first (as [openOnGateway] does a bot). */
    fun openRoomOnGateway(accountKey: String, roomKey: String) {
        val target = _accounts.value.firstOrNull { it.key == accountKey } ?: return
        if (accountKey == currentKey) { pendingRoom.value = PendingRoom(accountKey, roomKey); return }
        if (!switcher.hasUsableSession(target) || accountKey in gatewayPool.parkedAuthKeys) { pendingRoom.value = null; signInAgain(accountKey); return }
        if (gatewayPool.context(accountKey)?.status == net.sitekings.hermeshq.gateways.SecondaryStatus.SLEEPING) gatewayPool.wakeAndConnect(accountKey)
        pendingBot.value = null; pendingAlert = null
        pendingRoom.value = PendingRoom(accountKey, roomKey)
        switchTo(target)
    }

    /**
     * The merged Bots list across every saved gateway: the one in use from its live roster, pooled ones from their sockets,
     * the rest from what this phone last cached for them. Every row keeps its gateway's account key.
     */
    fun unifiedRoster(
        query: String = "", matches: ((net.sitekings.hermeshq.gateways.ScopedBot) -> Boolean)? = null, showHiddenInSearch: Boolean = false,
        roomMatches: ((net.sitekings.hermeshq.gateways.ScopedRoom) -> Boolean)? = null,
    ): net.sitekings.hermeshq.gateways.UnifiedGatewayRoster {
        val primaryKey = currentKey
        val news = switcher.state.value
        val sources = net.sitekings.hermeshq.gateways.AllGatewaysMode.eligible(_accounts.value).map { a ->
            val title = net.sitekings.hermeshq.settings.GatewayNaming.title(a)
            val host = net.sitekings.hermeshq.settings.GatewayNaming.host(a.url, port = true)
            val cloud = net.sitekings.hermeshq.cloud.CloudCopy.isCloud(a.url)
            val ctx = gatewayPool.context(a.key)
            when {
                a.key == primaryKey -> {
                    val status = net.sitekings.hermeshq.gateways.GatewayPoolPolicy.resolveStatus(true, false, false, connection?.link?.value)
                    net.sitekings.hermeshq.gateways.GatewayRosterBuilder.Source(a.key, title, host, cloud, status.tone, status.shortLabel, true,
                        _roster.value.loading && _roster.value.bots.isEmpty(), _roster.value.bots, _unreadBots.value, groups?.rooms?.value?.values?.toList().orEmpty())
                }
                ctx != null -> net.sitekings.hermeshq.gateways.GatewayRosterBuilder.Source(a.key, title, host, cloud, ctx.status.tone, ctx.status.shortLabel, false,
                    ctx.isHydrating && ctx.bots.isEmpty(), ctx.bots, ctx.unread, ctx.rooms)
                else -> {
                    val status = net.sitekings.hermeshq.gateways.GatewayPoolPolicy.resolveStatus(
                        a.signedIn && a.key !in news.expired, cloud && net.sitekings.hermeshq.gateways.CloudSleepTracker.isSleeping(a.url), a.key in gatewayPool.parkedAuthKeys, null,
                    )
                    net.sitekings.hermeshq.gateways.GatewayRosterBuilder.Source(a.key, title, host, cloud, status.tone, status.shortLabel, false, false,
                        readRosterCache(a).orEmpty(), unread.unreadSet(a.key))
                }
            }
        }
        return net.sitekings.hermeshq.gateways.GatewayRosterBuilder.build(sources, gatewayPrefs.order.value, query, matches, showHiddenInSearch, roomMatches)
    }

    // ---- Roster ----------------------------------------------------------------------------------------------

    fun refreshRoster() {
        val conn = connection ?: return
        if (rosterInFlight?.isActive == true) return
        rosterInFlight = scope.launch {
            val issued = botFence.issue()
            try {
                if (_roster.value.bots.isEmpty()) {
                    runCatching { conn.call("profiles.list", buildJsonObject { put("include_sessions", false) }, 30_000) }
                        .getOrNull()?.let { slim ->
                            val cached = _roster.value.bots.associateBy { it.profile }
                            _roster.value = _roster.value.copy(bots = botFence.apply(parseRoster(slim).map { b -> cached[b.profile]?.let { c -> b.copy(canonical = c.canonical) } ?: b }, issued))
                        }
                }
                val full = conn.call("profiles.list", JsonObject(emptyMap()), 120_000)
                val bots = botFence.apply(parseRoster(full), issued)
                _roster.value = RosterState(bots, loading = false, error = null, refreshedAt = System.currentTimeMillis())
                writeRosterCache(conn.http.account, full.toString())
                settingsSync?.rosterArrived(full)
                photos.rowsArrived(bots, conn)
                _unreadBots.value = unread.update(conn.http.account.key, bots, openChatKey)
            } catch (e: Exception) {
                val msg = when {
                    e is RpcException -> e.message
                    Regex("timed?\\s*out|timeout|busy|429|503", RegexOption.IGNORE_CASE).containsMatchIn(e.message ?: "") -> "Your gateway is busy, so your bots couldn't load in time."
                    else -> (e as? GatewayError)?.friendly ?: e.message ?: "Couldn't load your bots."
                }
                _roster.value = _roster.value.copy(loading = false, error = msg)
            }
        }
    }

    fun markRead(bot: Bot) {
        val key = connection?.http?.account?.key ?: return
        _unreadBots.value = unread.markRead(key, bot, System.currentTimeMillis())
    }

    /** Bots › Mark as Unread (device-local, as the dots are). */
    fun markUnread(bot: Bot) {
        val key = connection?.http?.account?.key ?: return
        _unreadBots.value = unread.markUnread(key, bot)
    }

    private fun rosterFile(a: GatewayAccount) = File(context.filesDir, "lists/roster-${net.sitekings.hermeshq.gateways.AccountScope.id(a.key)}.json")
    private fun readRosterCache(a: GatewayAccount): List<Bot>? = runCatching {
        parseRoster(net.sitekings.hermeshq.net.HermesJson.parseToJsonElement(rosterFile(a).readText()))
    }.getOrNull()
    private fun writeRosterCache(a: GatewayAccount, json: String) {
        scope.launch(Dispatchers.IO) { runCatching { rosterFile(a).apply { parentFile?.mkdirs() }.writeText(json) } }
    }

    // ---- Sessions --------------------------------------------------------------------------------------------

    private var sessionsJob: Job? = null
    @Volatile private var lastSessionsRead = 0L
    @Volatile private var lastChangeEvent = 0L

    /** The rows as the gateway (and this device's pending edits) say; [sessions] lays the device's read state over them. */
    private var rawRows: List<SessionRow> = emptyList()

    /** [refresh] The Sessions list is on screen (its tab, no chat over it). */
    @Volatile var sessionsListVisible = false
        private set

    /**
     * The list came on screen or left it (upstream `SessionStore.setListVisible`): changes refresh within 10 s while it
     * shows, and a list last read a while ago is read again as it comes back.
     */
    fun setSessionsListVisible(visible: Boolean) {
        if (sessionsListVisible == visible) return
        sessionsListVisible = visible
        if (visible && System.currentTimeMillis() - lastSessionsRead > 10_000) refreshSessions()
        if (visible) pumpLatest()
    }

    /**
     * A `sessions.changed`: read again after a gap (upstream SessionStoreTiming): 10 s with the list on screen, 150 s while
     * a chat is (that chat's own turn sends one every few seconds), 45 s otherwise.
     */
    private fun sessionsChangedSoon() {
        val wait = when {
            sessionsListVisible -> 10_000L
            openChatKey != null -> 150_000L
            else -> 45_000L
        }
        val gap = wait - (System.currentTimeMillis() - lastSessionsRead)
        if (sessionsJob?.isActive == true) return
        sessionsJob = scope.launch { if (gap > 0) delay(gap); refreshSessionsNow() }
    }

    fun refreshSessions() { scope.launch { refreshSessionsNow() } }

    private var sessionsRetry = 0
    private fun scheduleSessionsRetry() {
        val gap = when (sessionsRetry) { 1 -> 5_000L; 2 -> 15_000L; else -> 30_000L }
        scope.launch { delay(gap); if (_sessions.value.error != null) refreshSessionsNow() }
    }

    private suspend fun refreshSessionsNow() {
        val http = connection?.http ?: return
        lastSessionsRead = System.currentTimeMillis()
        val issued = sessionFence.issue()
        val recentsExclude = "acp,cron,kanban,oneshot,subagent,telegram,discord,slack,mattermost,matrix,signal,whatsapp,bluebubbles,photon,homeassistant,email,sms,webhook,api_server,weixin,wecom,qqbot,yuanbao,dingtalk,feishu"
        try {
            val a = http.request("GET", "/api/profiles/sessions/sidebar", listOf(
                "recents_profile" to "all", "recents_limit" to "100", "cron_limit" to "50", "messaging_limit" to "100",
                "recents_exclude" to recentsExclude,
                "messaging_exclude" to "cron,acp,cli,codex,desktop,gateway,kanban,local,tui",
                "profile" to "default",
            ))
            val rows = if (a.status == 404) {
                val fallback = http.json("GET", "/api/profiles/sessions", listOf(
                    "limit" to "100", "offset" to "0", "min_messages" to "1", "archived" to "exclude",
                    "order" to "recent", "exclude_sources" to recentsExclude, "profile" to "all",
                ))
                fallback.asObj()?.arr("sessions")?.mapNotNull { it.asObj()?.let(SessionRow::from) } ?: emptyList()
            } else {
                if (!a.ok) throw GatewayError("http-${a.status}", "Gateway HTTP ${a.status}")
                parseSidebar(a.json() ?: throw GatewayError("not-hermes"))
            }
            val previous = rawRows.associateBy { "${it.profile}/${it.id}" }
            absorbReads(rows, previous)
            sessionsRetry = 0
            rawRows = sessionFence.apply(applyReadThrough(rows), issued)
            publishSessions(loading = false, error = null)
            shareOnScreenRead()
            pumpLatest()
        } catch (e: Exception) {
            _sessions.value = _sessions.value.copy(loading = false, error = (e as? GatewayError)?.friendly ?: e.message)
            // A gateway that didn't answer is asked again on its own (5 s, 15 s, then every 30 s) rather than waiting for Try Again.
            if (e is GatewayError && e.code == "unavailable") { sessionsRetry = (sessionsRetry + 1).coerceAtMost(3); scheduleSessionsRetry() }
        }
    }

    /**
     * Read state for chats this device has read (open, leave): "profile/id" → server seconds read through. A sessions
     * refresh that still reports such a chat unread (the gateway's watermark hadn't caught up, or our write was lost) is
     * shown read unless the chat moved on past that point (iOS BotStore+ReadSync, 2s tolerance).
     */
    private val readThrough = java.util.concurrent.ConcurrentHashMap<String, Double>()

    private fun applyReadThrough(rows: List<SessionRow>): List<SessionRow> = rows.map { r ->
        val through = readThrough["${r.profile}/${r.id}"]
        if (r.unread && through != null && r.lastActive <= through + 2.0) r.copy(unread = false) else r
    }

    // ---- Unread (upstream SessionStore + SessionUnreadState, §9.3 and [read-sync]) ---------------------------------

    private var unreadState = net.sitekings.hermeshq.sessions.SessionUnreadState()
    private var readStateKey: String? = null
    /** The chat last opened (iOS `selectedSessionId`): sticks after the chat leaves, until another is opened. */
    @Volatile private var selectedKey: String? = null
    /** Stored ids the gateway or this app says are at work (turns, background commands, helpers). */
    @Volatile private var runningIds: Set<String> = emptySet()
    /** Our own `unread:false` writes not yet answered. */
    private val readWrites = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun readPrefs() = context.getSharedPreferences("session_unread", Context.MODE_PRIVATE)

    private fun loadReadState(account: GatewayAccount) {
        val key = net.sitekings.hermeshq.gateways.AccountScope.id(account.key)
        readStateKey = key
        unreadState = runCatching {
            net.sitekings.hermeshq.sessions.SessionUnreadState.fromJson(readPrefs().getString(key, null)?.let { net.sitekings.hermeshq.net.HermesJson.parseToJsonElement(it) })
        }.getOrDefault(net.sitekings.hermeshq.sessions.SessionUnreadState())
        latestKept.clear(); latestMisses.clear()
        runCatching {
            val o = net.sitekings.hermeshq.net.HermesJson.parseToJsonElement(latestFile(account).readText()).asObj()
            o?.forEach { (k, v) -> net.sitekings.hermeshq.sessions.SessionLatestMessage.fromJson(v)?.let { latestKept[k] = it } }
        }
        selectedKey = null
        readThrough.clear()
    }

    private fun saveReadState() {
        val key = readStateKey ?: return
        val json = unreadState.toJson().toString()
        scope.launch(Dispatchers.IO) { readPrefs().edit().putString(key, json).apply() }
    }

    private fun absorbReads(rows: List<SessionRow>, previous: Map<String, SessionRow>) {
        var next = unreadState.observe(rows).absorbGatewayReads(rows, previous)
        // The selected chat's stored count is absorbed on every page: it shows no local dot.
        selectedKey?.let { k -> rows.firstOrNull { "${it.profile}/${it.id}" == k } }?.let { r ->
            next = next.copy(seen = next.seen + (r.profile to ((next.seen[r.profile] ?: emptyMap()) + (r.id to r.messageCount))))
        }
        if (next != unreadState) { unreadState = next; saveReadState() }
    }

    private fun isRunning(row: SessionRow): Boolean = row.liveId { it in runningIds } != null

    /** The chat in front of the person right now, while the app is in front. */
    private val seenKey: String? get() = if (foreground) openChatKey else null

    /** Either unread source says this listed chat is unread (upstream `SessionStore.isUnreadNow`). */
    private fun isUnreadNow(row: SessionRow): Boolean {
        val key = "${row.profile}/${row.id}"
        return unreadState.isUnread(row, serverUnread = row.unread, selected = key == selectedKey, running = isRunning(row), onScreen = key == seenKey)
    }

    /** Lays the device's read state, the running set and the newest messages over [rawRows]. */
    private fun publishSessions(loading: Boolean = _sessions.value.loading, error: String? = _sessions.value.error) {
        val rows = rawRows.map { r ->
            val key = "${r.profile}/${r.id}"
            r.copy(unread = isUnreadNow(r), serverUnread = r.unread, latest = latestText(key))
        }
        _sessions.value = SessionsState(rows, loading = loading, error = error)
    }

    /**
     * [unread-working] The chats at work changed (SessionsCenter: `session.active_list`, the working ledger, background
     * commands and helpers, the open chats' turns): their rows hold no dot until the work ends.
     */
    fun setRunning(ids: Set<String>) {
        if (ids == runningIds) return
        val stopped = runningIds - ids
        runningIds = ids
        publishSessions()
        shareOnScreenRead()
        if (stopped.isNotEmpty()) {
            // A chat stopped working: its newest message is read again now, not at the next pass.
            rawRows.filter { r -> r.liveId { it in stopped } != null }.forEach { latestKept.remove("${it.profile}/${it.id}") }
            pumpLatest()
        }
    }

    /** Opening a listed chat clears its unread state (spec 02 §6, upstream `markOpened`). */
    fun clearSessionUnread(row: SessionRow) = markChatRead(row.id, row.profile)

    /**
     * This device read the chat: opened it (`leaving` false, upstream `markOpened`/`readOpened`), or is leaving it
     * (`shareRead`). Its row and its bot's dot go, and the gateway's read watermark is written when it doesn't already
     * cover what was seen (`sharesRead`), so the next refresh and the other devices agree. A chat marked unread stays so
     * when it is only left.
     */
    fun markChatRead(storedId: String, profile: String, leaving: Boolean = false) {
        if (connection == null) return
        val key = "$profile/$storedId"
        val row = rawRows.firstOrNull { it.id == storedId && it.profile == profile }
        val now = System.currentTimeMillis() / 1000.0
        if (row != null && leaving && net.sitekings.hermeshq.sessions.SessionUnreadState.markedUnread(row, unreadState)) return
        selectedKey = key
        readThrough[key] = maxOf(readThrough[key] ?: 0.0, row?.lastActive ?: 0.0, now)
        if (row != null) {
            unreadState = unreadState.opened(row, clearServerLocally = false)
            saveReadState()
            if (row.unread) rawRows = rawRows.map { if (it.id == storedId && it.profile == profile) it.copy(unread = false) else it }
        }
        publishSessions()
        _roster.value.bots.firstOrNull { it.profile == profile && it.canonical?.let { c -> c.openId == storedId || c.id == storedId } == true }
            ?.let { markRead(it) }
        if (row != null && !net.sitekings.hermeshq.sessions.SessionUnreadState.sharesRead(row, now)) return
        writeRead(storedId, profile)
    }

    private fun writeRead(storedId: String, profile: String) {
        val key = "$profile/$storedId"
        if (!readWrites.add(key)) return
        scope.launch {
            try {
                // Through the session-edit fence (request id + revision) a current Hermes asks of every PATCH.
                val conn = connection ?: return@launch
                net.sitekings.hermeshq.actions.SessionWrite.patch(net.sitekings.hermeshq.actions.ConnectionTransport(conn), storedId, profile,
                    buildJsonObject { put("unread", false); put("profile", profile) })
            } catch (e: Exception) {
                android.util.Log.w("HQ", "mark read failed: ${e.javaClass.simpleName}")
            } finally { readWrites.remove(key) }
        }
    }

    /**
     * [read-sync] What the gateway calls unread in the chat in front of the person is read: once a watermark exists every
     * row a turn stores sets the flag again. Not while its turn runs (one write when it ends).
     */
    private fun shareOnScreenRead() {
        val key = seenKey ?: return
        val row = rawRows.firstOrNull { "${it.profile}/${it.id}" == key } ?: return
        if (!row.unread || isRunning(row) || (row.lastReadAt ?: 0.0) <= 0.0) return
        if (net.sitekings.hermeshq.sessions.SessionUnreadState.markedUnread(row, unreadState)) return
        if (!net.sitekings.hermeshq.sessions.SessionUnreadState.sharesRead(row)) return
        markChatRead(row.id, row.profile)
    }

    /** Mark as Unread / Mark as Read from a row: the device's own marker follows the write (upstream `setUnread`). */
    internal fun noteUnreadMark(profile: String, storedId: String, unread: Boolean) {
        val row = rawRows.firstOrNull { it.id == storedId && it.profile == profile } ?: return
        val key = "$profile/$storedId"
        unreadState = if (unread) unreadState.mark(row) else unreadState.opened(row, clearServerLocally = false)
        if (unread) readThrough.remove(key) else readThrough[key] = maxOf(readThrough[key] ?: 0.0, row.lastActive)
        saveReadState()
        publishSessions()
    }

    /**
     * [read-sync] A chat started on this device is read on the gateway as soon as its id is known, so the gateway's flag
     * decides on every device from the start (upstream `trackStartedChat`). A gateway without read state gets nothing.
     */
    fun trackStartedChat(storedId: String, profile: String) {
        val http = connection?.http ?: return
        if (storedId.isEmpty() || rawRows.none { it.sharesReads }) return
        writeRead(storedId, profile)
    }

    // ---- Newest message per row (upstream SessionStore+Latest.swift) -----------------------------------------------

    private val latestKept = java.util.concurrent.ConcurrentHashMap<String, net.sitekings.hermeshq.sessions.SessionLatestMessage>()
    private val latestMisses = java.util.concurrent.ConcurrentHashMap<String, Pair<Double, Long>>()
    private val latestReads = java.util.Collections.synchronizedSet(HashSet<String>())
    private var latestFlush: Job? = null

    private fun latestFile(a: GatewayAccount) = File(context.filesDir, "lists/latest-${net.sitekings.hermeshq.gateways.AccountScope.id(a.key)}.json")

    private fun latestText(key: String): String? = latestKept[key]?.text

    /** Read the newest message of each shown chat whose activity moved since it was last read, three at a time. */
    private fun pumpLatest() {
        val http = connection?.http ?: return
        if (!foreground || !sessionsListVisible) return
        val wanted = net.sitekings.hermeshq.sessions.SessionLatestRules.candidates(rawRows.filter { !it.archived }, latestKept, latestMisses, latestReads.toSet())
        for (row in wanted) {
            if (latestReads.size >= net.sitekings.hermeshq.sessions.SessionLatestRules.PARALLEL) return
            val key = "${row.profile}/${row.id}"
            if (!latestReads.add(key)) continue
            scope.launch {
                var failed = false
                val found = try {
                    val j = http.json("GET", "/api/sessions/${java.net.URLEncoder.encode(row.id, "UTF-8").replace("+", "%20")}/messages", listOf(
                        "profile" to row.profile, "limit" to net.sitekings.hermeshq.sessions.SessionLatestRules.TAIL.toString(),
                        "order" to "latest", "inline_images" to "false",
                    ), timeoutS = 20)
                    j.asObj()?.arr("messages")?.let { net.sitekings.hermeshq.sessions.SessionLatestRules.latest(it) }
                } catch (e: Exception) { failed = true; null }
                latestReads.remove(key)
                val current = rawRows.firstOrNull { "${it.profile}/${it.id}" == key }
                val moved = current == null || current.recency != row.recency || current.messageCount != row.messageCount
                if (!moved) {
                    if (found != null) {
                        latestKept[key] = net.sitekings.hermeshq.sessions.SessionLatestMessage(row.recency, found.first, found.second, row.messageCount)
                        latestMisses.remove(key)
                        flushLatest()
                    } else if (!failed) latestMisses[key] = row.recency to row.messageCount
                }
                if (!failed) pumpLatest()
            }
        }
    }

    /** Quick answers are shown together; the kept messages are written shortly after. */
    private fun flushLatest() {
        if (latestFlush?.isActive == true) return
        latestFlush = scope.launch {
            delay(120)
            publishSessions()
            if (latestKept.size > net.sitekings.hermeshq.sessions.SessionLatestRules.KEEP) {
                val keep = latestKept.entries.sortedByDescending { it.value.at }.take(net.sitekings.hermeshq.sessions.SessionLatestRules.KEEP).map { it.key }.toSet()
                latestKept.keys.retainAll(keep)
            }
            val account = connection?.http?.account ?: return@launch
            val json = kotlinx.serialization.json.JsonObject(latestKept.mapValues { it.value.toJson() }).toString()
            withContext(Dispatchers.IO) { runCatching { latestFile(account).apply { parentFile?.mkdirs() }.writeText(json) } }
        }
    }

    /** This device's own reply or send: its row says so before the next read (upstream `noteLatest`). */
    fun noteLatest(storedId: String, profile: String, text: String, role: String) {
        val line = text.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        if (line.isEmpty() || Regex("^\\[SILENT]$", RegexOption.IGNORE_CASE).matches(line)) return
        val row = rawRows.firstOrNull { it.id == storedId && it.profile == profile } ?: return
        latestKept["$profile/$storedId"] = net.sitekings.hermeshq.sessions.SessionLatestMessage(row.recency, line.take(200), role, row.messageCount)
        flushLatest()
    }

    private fun sessionsCenterOrNull(): net.sitekings.hermeshq.sessions.SessionsCenter? =
        if (connection == null) null else sessionsCenter(context)

    // ---- Chats -----------------------------------------------------------------------------------------------

    fun chat(storedId: String, profile: String, title: String): ChatSession {
        val conn = connection ?: throw IllegalStateException("not signed in")
        val key = "$profile/$storedId"
        return chats.getOrPut(key) {
            ChatSession(storedId, profile, title, conn, cache, scope, attachments).also {
                it.onModelSwitched = { before, after -> rememberModels(conn.http.account.key, profile, before, after) }
                it.modelPrefs = net.sitekings.hermeshq.models.ModelPrefs.get(context, conn.http.account.key) // [model-presets]
                it.open()
            }
        }
    }

    /** [recents] A switch remembers the model left and the one picked, newest first (upstream ModelSwitcher). */
    private fun rememberModels(account: String, profile: String, before: Pair<String, String>, after: Pair<String, String>) {
        val prefs = net.sitekings.hermeshq.models.ModelPrefs.get(context, account)
        val catalog = net.sitekings.hermeshq.models.ModelCatalogCache.cached(account, profile)
        fun entry(p: Pair<String, String>) = net.sitekings.hermeshq.models.ModelEntry(
            p.second, net.sitekings.hermeshq.chat.ModelNames.displayName(p.second), p.first,
            catalog?.firstOrNull { it.slug.equals(p.first, ignoreCase = true) }?.name,
        )
        if (before.second.isNotEmpty() && before.first.isNotEmpty()) prefs.remember(entry(before))
        prefs.remember(entry(after))
    }

    fun leaveChat(storedId: String, profile: String) {
        val key = "$profile/$storedId"
        // [refresh] Back from a chat: the list catches up (what happened in it, and elsewhere meanwhile).
        if (System.currentTimeMillis() - lastSessionsRead > 5_000) refreshSessions()
        val c = chats[key] ?: return
        if (c.state.value.busy || c.state.value.queued.isNotEmpty()) return // keep listening until the turn ends
        c.close(); chats.remove(key)
    }

    /**
     * Opening a bot (spec 02 §5): its Bot Chat by `canonical_session`, else a registry lookup, else mint one.
     * Never mints when the registry can't confirm the chat is absent.
     */
    suspend fun botChatId(bot: Bot): String {
        bot.canonical?.let { return it.openId }
        val conn = connection ?: throw GatewayError("gateway-error", "Not connected")
        lookupBotChat(conn, bot)?.let { return it }
        val created = conn.call("session.create", buildJsonObject {
            put("profile", bot.profile); put("title", BOT_CHAT_TITLE); put("hidden", true); put("follow_profile_config", true)
        }, 60_000).asObj() ?: throw GatewayError("gateway-error", "Couldn't start ${bot.name}'s chat.")
        val runtime = created.str("session_id")
        val stored = created.str("stored_session_id") ?: created.str("session_key") ?: throw GatewayError("gateway-error", "Couldn't start ${bot.name}'s chat.")
        if (runtime != null) {
            try {
                conn.call("session.title", buildJsonObject { put("session_id", runtime); put("title", BOT_CHAT_TITLE) })
            } catch (e: RpcException) {
                if (e.message.contains("already in use", ignoreCase = true)) lookupBotChat(conn, bot)?.let { return it }
            }
        }
        refreshRoster()
        return stored
    }

    private suspend fun lookupBotChat(conn: GatewayConnection, bot: Bot): String? {
        val r = try {
            conn.call("session.list", buildJsonObject {
                put("profile", bot.profile); put("title", BOT_CHAT_TITLE); put("limit", 200); put("include_hidden", true)
            })
        } catch (e: Exception) {
            throw GatewayError("gateway-error", "Could not check ${bot.name}'s Bot Chat registry (${e.message}) — not starting a new chat")
        }
        val match = r.asObj()?.arr("sessions")?.mapNotNull { it.asObj() }
            ?.firstOrNull { (it.str("root_title") ?: it.str("title")) == BOT_CHAT_TITLE }
        return match?.let { (it.str("resolved_id")?.takeIf { s -> s.isNotBlank() } ?: it.str("id")) }
    }

    /** A side chat: a fresh session in the bot's profile. */
    suspend fun newChat(bot: Bot): String {
        val conn = connection ?: throw GatewayError("gateway-error", "Not connected")
        val created = conn.call("session.create", buildJsonObject { put("profile", bot.profile); put("follow_profile_config", true) }, 60_000).asObj()
        return (created?.str("stored_session_id") ?: created?.str("session_key") ?: throw GatewayError("gateway-error", "Couldn't start a new chat."))
            .also { trackStartedChat(it, bot.profile) }
    }

    fun botFor(profile: String): Bot? = _roster.value.bots.firstOrNull { it.profile == profile }
    fun ownerName(profile: String): String = botFor(profile)?.name ?: RosterRules.readableProfile(profile)
}
