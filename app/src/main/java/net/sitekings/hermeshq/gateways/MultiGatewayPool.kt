package net.sitekings.hermeshq.gateways

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.parseRoster
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayEvent
import net.sitekings.hermeshq.groups.HostedRoom
import net.sitekings.hermeshq.groups.HostedRooms

// [all-gateways] Secondary gateways kept alive beside the gateway in use while All Gateways Together is on (iOS
// MultiGatewayPool.swift). Each holds its own socket, made from that gateway's own saved sign-in, and its own roster;
// nothing is shared with the gateway in use. Guardrails as iOS: never dial a gateway without a session, one whose
// sign-in was refused (parked until signed in again, never redialled in a loop) or a sleeping Hermes Cloud agent;
// sockets close while HQ is off screen (no service keeps them) and open again when it comes back.

/** A secondary gateway's live link: its socket and the one read the pool makes over it (tests fake it). */
interface SecondaryLink {
    val link: StateFlow<GatewayConnection.Link>
    val readyCount: StateFlow<Int>
    fun start()
    /** Off screen: close the socket and don't dial until [resume]. */
    fun pause()
    fun resume()
    /** Close for good. */
    fun stop()
    /** The gateway's full `profiles.list`. */
    suspend fun profiles(): JsonElement
    /** What the gateway announces over this socket (turn ends, `groups.changed`). */
    val events: Flow<GatewayEvent> get() = emptyFlow()
    /** One call over this socket (the group chats' reads). */
    suspend fun call(method: String, params: JsonObject, timeoutMs: Long): JsonElement =
        throw UnsupportedOperationException(method)
}

/** The real link: a [GatewayConnection] that never offers to answer approvals (those stay with the gateway in use). */
class ConnectionLink(private val connection: GatewayConnection) : SecondaryLink {
    override val link get() = connection.link
    override val readyCount get() = connection.readyCount
    override fun start() = connection.start()
    override fun pause() = connection.pause()
    override fun resume() = connection.resume()
    override fun stop() = connection.stop()
    override suspend fun profiles(): JsonElement = connection.call("profiles.list", JsonObject(emptyMap()), 120_000)
    override val events: Flow<GatewayEvent> get() = connection.events
    override suspend fun call(method: String, params: JsonObject, timeoutMs: Long): JsonElement = connection.call(method, params, timeoutMs)
}

/** One saved gateway that isn't in use, tracked by [MultiGatewayPool]. */
class SecondaryGatewayContext(
    account: GatewayAccount,
    parent: CoroutineScope,
    private var hasSession: Boolean,
    private var isSleepingCloud: Boolean,
    private var isParkedAuth: Boolean,
    initialBots: List<Bot>,
    private val onUpdate: () -> Unit,
    private val onAuthParked: (String) -> Unit,
    /** The roster's JSON for this gateway's own cache file. */
    private val saveRoster: (GatewayAccount, String) -> Unit,
    /** This phone's unread dots for this gateway's bots. */
    private val unreadOf: (GatewayAccount, List<Bot>) -> Set<String>,
    /** A turn ended on this gateway's socket (`message.complete` or `error`): the account, the frame, its profile, its bot. */
    private val onTurnEnd: (GatewayAccount, GatewayEvent, String, Bot?) -> Unit = { _, _, _, _ -> },
    /** This gateway's group chats, read over its own socket (null: none, as in tests). */
    private val makeRooms: (SecondaryLink, CoroutineScope, () -> List<String>) -> HostedRooms? = { _, _, _ -> null },
    /** The room list this phone last cached for this gateway (its rows until its socket lists them). */
    initialRooms: List<HostedRoom> = emptyList(),
    /** Its room list for this gateway's own cache file, each time what the rows show changes. */
    private val saveRooms: (GatewayAccount, List<HostedRoom>) -> Unit = { _, _ -> },
) {
    /** The saved gateway, refreshed when its saved copy changes (the key never does). */
    @Volatile var account: GatewayAccount = account
        internal set
    private val job = SupervisorJob(parent.coroutineContext[Job])
    /** Everything this gateway runs (its socket, its reads) lives here and ends with [tearDown]. */
    val scope = CoroutineScope(parent.coroutineContext + job)
    private var link: SecondaryLink? = null
    private var liveJobs = ArrayList<Job>()
    private var linkState: GatewayConnection.Link? = null

    /** Last settled roster (the disk cache at first), so a dropped socket never blanks the gateway's section. */
    @Volatile var cachedBots: List<Bot> = initialBots
        private set
    @Volatile private var liveBots: List<Bot> = emptyList()
    @Volatile var unread: Set<String> = emptySet()
        private set
    @Volatile var status: SecondaryStatus = GatewayPoolPolicy.resolveStatus(hasSession, isSleepingCloud, isParkedAuth, null)
        private set
    /** True after a socket opens until its first roster settles (no empty-state flash). */
    @Volatile var isHydrating = false
        private set

    val bots: List<Bot> get() = GatewayPoolPolicy.settledBots(liveBots, cachedBots)
    val unreadCount: Int get() = bots.count { it.profile in unread && !it.meta.hidden } + rooms.count { it.unread }

    private var liveRooms: HostedRooms? = null
    /**
     * Last rooms its socket listed (the disk cache at first), so a gateway not yet connected this run, or a dropped
     * socket, keeps the gateway's group chats in the merged list.
     */
    @Volatile var rooms: List<HostedRoom> = initialRooms
        private set
    private var savedRooms: List<HostedRoom> = RoomListCache.summary(initialRooms)
    val hasLiveLink: Boolean get() = link != null

    fun attachLive(next: SecondaryLink, active: Boolean) {
        if (link != null) return
        link = next
        isHydrating = true
        linkState = next.link.value
        updateStatus()
        liveJobs += scope.launch { next.link.collect { linkChanged(it) } }
        liveJobs += scope.launch { next.readyCount.collect { if (it > 0) { refresh(); liveRooms?.takeIf { bots.isNotEmpty() }?.connectionReady() } } }
        // [all-gateways] A turn that ends on this gateway: an alert or a peek named for it (never one for the gateway in use).
        liveJobs += scope.launch {
            next.events.collect { e ->
                if (e.type != "message.complete" && e.type != "error") return@collect
                val profile = (e.payload["profile"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
                    ?.trim()?.takeIf { it.isNotEmpty() } ?: "default"
                onTurnEnd(this@SecondaryGatewayContext.account, e, profile, bots.firstOrNull { it.profile == profile })
            }
        }
        makeRooms(next, scope) { bots.map { it.profile } }?.let { r ->
            liveRooms = r
            liveJobs += scope.launch {
                kotlinx.coroutines.flow.combine(r.rooms, r.listed) { all, listed -> all to listed }.collect { (all, listed) ->
                    if (liveRooms !== r) return@collect
                    // Until the socket has listed, the cached rows stay (no flash of an empty gateway).
                    if (!listed && all.isEmpty()) return@collect
                    rooms = all.values.toList()
                    if (listed) {
                        val summary = RoomListCache.summary(rooms)
                        if (summary != savedRooms) { savedRooms = summary; saveRooms(this@SecondaryGatewayContext.account, rooms) }
                    }
                    onUpdate()
                }
            }
        }
        // The roster again every minute while HQ is in front (the gateway in use reads every 30 s).
        liveJobs += scope.launch { while (true) { delay(ROSTER_EVERY_MS); if (this@SecondaryGatewayContext.active) refresh() } }
        this.active = active
        next.start()
        if (!active) next.pause()
        onUpdate()
    }

    @Volatile private var active = true
    private var rosterJob: Job? = null

    fun refresh() {
        val l = link ?: return
        if (rosterJob?.isActive == true) return
        rosterJob = scope.launch {
            try {
                val json = l.profiles()
                if (link !== l) return@launch
                val bots = parseRoster(json)
                liveBots = bots
                if (bots.isNotEmpty()) cachedBots = bots
                saveRoster(account, json.toString())
                unread = unreadOf(account, bots)
                liveRooms?.refresh()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i(TAG, "secondary roster: ${e.javaClass.simpleName}")
            } finally {
                isHydrating = false
                onUpdate()
            }
        }
    }

    fun updatePolicyFlags(hasSession: Boolean, isSleepingCloud: Boolean, isParkedAuth: Boolean) {
        val changed = this.hasSession != hasSession || this.isSleepingCloud != isSleepingCloud || this.isParkedAuth != isParkedAuth
        this.hasSession = hasSession; this.isSleepingCloud = isSleepingCloud; this.isParkedAuth = isParkedAuth
        if (!GatewayPoolPolicy.shouldDial(hasSession, isSleepingCloud, isParkedAuth) && link != null) stopLive()
        updateStatus()
        if (changed) onUpdate()
    }

    /** On screen: the socket dials again. Off screen: it closes (no service keeps secondary sockets). */
    fun setAppActive(active: Boolean) {
        this.active = active
        val l = link ?: return
        if (active) { l.resume(); refresh() } else l.pause()
    }

    fun stopLive() {
        liveJobs.forEach { it.cancel() }; liveJobs.clear()
        rosterJob?.cancel(); rosterJob = null
        liveRooms?.shutdown(); liveRooms = null
        link?.stop()
        link = null
        linkState = null
        liveBots = emptyList()
        isHydrating = false
        updateStatus()
    }

    /** Closes everything and waits for this gateway's work (its reads and any sign-in renewal) to end. */
    suspend fun tearDown() {
        stopLive()
        job.cancelAndJoin()
    }

    private fun linkChanged(state: GatewayConnection.Link) {
        linkState = state
        if (state is GatewayConnection.Link.SignedOut) {
            // Refused: park at once so the socket is never redialled in a loop.
            isParkedAuth = true
            stopLive()
            onAuthParked(account.key)
            onUpdate()
            return
        }
        if (state is GatewayConnection.Link.Ready) { isSleepingCloud = false; CloudSleepTracker.markAwake(account.url) }
        updateStatus()
        onUpdate()
    }

    private fun updateStatus() {
        status = GatewayPoolPolicy.resolveStatus(hasSession, isSleepingCloud, isParkedAuth, linkState)
    }

    companion object {
        private const val TAG = "GatewayPool"
        const val ROSTER_EVERY_MS = 60_000L
    }
}

/** Keeps secondary gateways' contexts while All Gateways Together is in effect. */
class MultiGatewayPool(
    private val scope: CoroutineScope,
    /** The saved gateways, freshest copy (credentials included). */
    private val accounts: () -> List<GatewayAccount>,
    /** A live link made from the gateway's own saved sign-in. */
    private val makeLink: (GatewayAccount, CoroutineScope) -> SecondaryLink,
    /** The roster this phone last cached for a gateway (for a parked or sleeping one). */
    private val cachedBots: (GatewayAccount) -> List<Bot>,
    private val saveRoster: (GatewayAccount, String) -> Unit,
    private val unreadOf: (GatewayAccount, List<Bot>) -> Set<String>,
    private val makeRooms: (SecondaryLink, CoroutineScope, () -> List<String>) -> HostedRooms? = { _, _, _ -> null },
    /** [all-gateways] Each gateway's room list cache (its own file), read for a context's first rows and written as they change. */
    private val cachedRooms: (GatewayAccount) -> List<HostedRoom> = { emptyList() },
    private val saveRooms: (GatewayAccount, List<HostedRoom>) -> Unit = { _, _ -> },
) {
    /** [all-gateways] A turn ended on a pooled gateway (AppModel turns it into an alert or a peek). */
    @Volatile var onTurnEnd: (GatewayAccount, GatewayEvent, String, Bot?) -> Unit = { _, _, _, _ -> }

    var isSleepingCloud: (String) -> Boolean = { net.sitekings.hermeshq.cloud.CloudCopy.isCloud(it) && CloudSleepTracker.isSleeping(it) }

    private val contexts = LinkedHashMap<String, SecondaryGatewayContext>()
    /** Gateways whose secondary socket was refused this run (cleared on a new sign-in to them). */
    private val parkedAuth = HashSet<String>()
    private var active = true
    private var lastPrimary: String? = null
    private var lastEnabled = false

    /** Bumps on every change the merged list shows. */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes

    fun context(key: String): SecondaryGatewayContext? = synchronized(contexts) { contexts[key] }
    val keys: Set<String> get() = synchronized(contexts) { contexts.keys.toSet() }
    val parkedAuthKeys: Set<String> get() = synchronized(contexts) { parkedAuth.toSet() }

    /** Gateways with a live pooled socket (the news check skips them). */
    val livePooledKeys: Set<String> get() = synchronized(contexts) { contexts.filterValues { it.hasLiveLink }.keys.toSet() }

    fun liveUnreadCount(key: String): Int? = context(key)?.takeIf { it.hasLiveLink }?.unreadCount

    private fun notifyChanged() { _changes.value++ }

    /** Syncs contexts with the saved gateways, the gateway in use and whether All Gateways Together is on. */
    fun reconcile(primaryKey: String?, enabled: Boolean) {
        lastPrimary = primaryKey; lastEnabled = enabled
        val saved = accounts()
        val eligible = AllGatewaysMode.eligible(saved)
        val primary = saved.firstOrNull { it.key == primaryKey }
        synchronized(contexts) { parkedAuth.retainAll(eligible.map { it.key }.toSet()) }
        if (!AllGatewaysMode.effective(enabled, saved, primary) || primaryKey == null) { tearDownAll(); return }
        val wanted = eligible.filter { it.key != primaryKey }
        val wantedKeys = wanted.map { it.key }.toSet()
        val dropped = synchronized(contexts) {
            contexts.keys.filter { it !in wantedKeys }.mapNotNull { contexts.remove(it) }
        }
        dropped.forEach { ctx -> scope.launch { ctx.tearDown() } }
        for (account in wanted) {
            val hasSession = account.signedIn
            val sleeping = isSleepingCloud(account.url)
            val parked = synchronized(contexts) { account.key in parkedAuth }
            val dial = GatewayPoolPolicy.shouldDial(hasSession, sleeping, parked)
            val existing = context(account.key)
            val ctx = if (existing != null) existing.also { it.account = account; it.updatePolicyFlags(hasSession, sleeping, parked) } else {
                SecondaryGatewayContext(
                    account, scope, hasSession, sleeping, parked, cachedBots(account),
                    onUpdate = ::notifyChanged,
                    onAuthParked = { key -> synchronized(contexts) { parkedAuth += key }; notifyChanged() },
                    saveRoster = saveRoster, unreadOf = unreadOf,
                    onTurnEnd = { a, e, p, b -> onTurnEnd(a, e, p, b) }, makeRooms = makeRooms,
                    initialRooms = cachedRooms(account), saveRooms = saveRooms,
                ).also { synchronized(contexts) { contexts[account.key] = it } }
            }
            if (dial && !ctx.hasLiveLink) ctx.attachLive(makeLink(account, ctx.scope), active)
        }
        notifyChanged()
    }

    /** A new sign-in to [key] clears its parked refusal. */
    fun clearAuthPark(key: String) {
        val removed = synchronized(contexts) { parkedAuth.remove(key) }
        if (removed) reconcile(lastPrimary, lastEnabled)
    }

    /** The person asked to wake or reconnect a sleeping or offline secondary gateway. */
    fun wakeAndConnect(key: String) {
        val ctx = context(key) ?: return
        val account = accounts().firstOrNull { it.key == key } ?: return
        if (!account.signedIn || key in parkedAuthKeys) return
        CloudSleepTracker.markAwake(account.url)
        ctx.account = account
        ctx.updatePolicyFlags(hasSession = true, isSleepingCloud = false, isParkedAuth = false)
        if (!ctx.hasLiveLink) ctx.attachLive(makeLink(account, ctx.scope), active) else ctx.refresh()
        notifyChanged()
    }

    fun setAppActive(active: Boolean) {
        this.active = active
        synchronized(contexts) { contexts.values.toList() }.forEach { it.setAppActive(active) }
    }

    fun refreshAll() { synchronized(contexts) { contexts.values.toList() }.forEach { it.refresh() } }

    /** Takes [key]'s context out of the pool and waits until its socket and reads have ended (before it becomes the gateway in use). */
    suspend fun release(key: String) {
        val ctx = synchronized(contexts) { contexts.remove(key) } ?: return
        ctx.tearDown()
        notifyChanged()
    }

    fun tearDownAll() {
        val all = synchronized(contexts) { contexts.values.toList().also { contexts.clear() } }
        if (all.isEmpty()) return
        all.forEach { ctx -> ctx.stopLive(); scope.launch { ctx.tearDown() } }
        notifyChanged()
    }
}
