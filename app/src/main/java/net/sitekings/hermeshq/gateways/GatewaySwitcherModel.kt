package net.sitekings.hermeshq.gateways

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import java.net.URLEncoder

// The news check for gateways that aren't in use (iOS GatewaySwitcherModel, spec 1x-settings §4.7): for each other
// signed-in gateway, the bots its parked Bots list last saw have their one chat read by id with that gateway's own saved
// sign-in. Alerts can't do this (only the gateway in use is watched). Counts live in memory only.

/** What one read of a parked chat answered. */
sealed class ParkedAnswer {
    data class Session(val json: JsonElement) : ParkedAnswer()
    /** Hermes itself refused the saved sign-in (after the one renewal the gateway in use would also try). */
    data object Refused : ParkedAnswer()
    data object Missing : ParkedAnswer()
}

/** What the news check needs from a parked gateway's client (tests fake it). Throws when the gateway can't be reached. */
interface ParkedReader {
    suspend fun read(id: String, profile: String?): ParkedAnswer
    fun finish() {}
}

/**
 * Reads with a parked gateway's own [GatewayHttp] (its own cookie jar or bearer, its own renewal, exactly as when it is
 * in use). 401/403 that Hermes wrote: refused; one something in between wrote: can't reach (iOS AccountProbe).
 */
class HttpParkedReader(private val http: GatewayHttp) : ParkedReader {
    override suspend fun read(id: String, profile: String?): ParkedAnswer {
        if (!GatewayNews.SESSION_ID.matches(id)) return ParkedAnswer.Missing
        val query = if (profile != null && profile != "default") listOf("profile" to profile) else emptyList()
        val a = try {
            http.request("GET", "/api/sessions/" + URLEncoder.encode(id, "UTF-8"), query, timeoutS = 8)
        } catch (e: GatewayError) {
            if (e.isRejection) return ParkedAnswer.Refused
            throw e
        }
        return when {
            a.ok -> a.json()?.let { ParkedAnswer.Session(it) } ?: ParkedAnswer.Missing
            a.status == 401 || a.status == 403 -> if (a.hermesWritten) ParkedAnswer.Refused else throw GatewayError("blocked")
            else -> ParkedAnswer.Missing
        }
    }

    override fun finish() { http.saveCookiesIfChanged() }
}

class GatewaySwitcherModel(
    private val scope: CoroutineScope,
    /** The saved gateways, freshest copy (credentials included). */
    private val accounts: () -> List<GatewayAccount>,
    /** The parked roster and unread state this phone keeps for a gateway. */
    private val parkedChats: (GatewayAccount) -> List<ParkedChat>,
    /** A REST-only reader with the gateway's own saved sign-in (tests replace it). */
    private val makeProbe: (GatewayAccount) -> ParkedReader,
) {
    data class State(
        /** Other gateways' bots with news, by account key (absent: not checked yet, or couldn't be). */
        val counts: Map<String, Int> = emptyMap(),
        /** Gateways that refused their saved sign-in in a check (memory only): "Signed Out", a tap signs in again first. */
        val expired: Set<String> = emptySet(),
        /** Gateways that didn't answer their last check (memory only): "Can’t Reach". */
        val unreachable: Set<String> = emptySet(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** The account in use (its own Bots list shows its dots). */
    var currentKey: () -> String? = { null }
    /** [all-gateways] Gateways with a live pooled socket: no REST reads for them. */
    var skipAccounts: () -> Set<String> = { emptySet() }
    /** [all-gateways] A pooled gateway's live unread count (null: use the polled count). */
    var liveUnreadCount: (String) -> Int? = { null }
    var now: () -> Long = System::currentTimeMillis

    @Volatile var lastCheckEnded: Long? = null
        private set
    private val checking = Mutex()
    private var schedule: Job? = null
    @Volatile private var active = true
    @Volatile private var generation = 0
    private val parked = HashMap<String, List<ParkedChat>>()
    /** A gateway that didn't answer is asked again after 6, 12, 24, then every 30 minutes (memory only). */
    private val misses = HashMap<String, Int>()
    private val nextTry = HashMap<String, Long>()

    /** Two or more saved gateways: the titles become switchers and the check runs. */
    val isShown: Boolean get() = accounts().size > 1

    val otherNews: Int get() {
        val current = currentKey()
        val counts = _state.value.counts
        return accounts().filter { it.key != current }.sumOf { liveUnreadCount(it.key) ?: counts[it.key] ?: 0 }
    }

    /** What a row of the title menu says after the gateway's name (null: nothing). */
    fun status(account: GatewayAccount): String? {
        if (account.key == currentKey()) return null
        if (!hasUsableSession(account)) return GatewayNews.SIGNED_OUT
        if (account.key in _state.value.unreachable) return GatewayNews.CANT_REACH
        return GatewayNews.newsLabel(liveUnreadCount(account.key) ?: _state.value.counts[account.key] ?: 0)
    }

    /** Whether [account]'s saved sign-in can be used without signing in again first. */
    fun hasUsableSession(account: GatewayAccount): Boolean = account.signedIn && account.key !in _state.value.expired

    // ---- Schedule ------------------------------------------------------------------------------------------------

    /** 4 s after launch, then every 3 minutes while HQ is in front and several gateways are saved. */
    fun start() {
        if (schedule?.isActive == true) return
        schedule = scope.launch {
            delay(FIRST_CHECK_MS)
            while (isActive) {
                if (!active || !isShown) { schedule = null; return@launch }
                check(force = false)
                delay(EVERY_MS)
            }
        }
    }

    fun stop() { schedule?.cancel(); schedule = null }

    fun appDidBecomeActive() {
        active = true
        if (schedule?.isActive != true && isShown) start()
        checkSoon(force = false)
    }

    fun appDidEnterBackground() {
        active = false
        stop()
    }

    /** On return to the app and when the title menu opens: a check unless the last one ended under 30 s ago. */
    fun checkSoon(force: Boolean = true) {
        if (!isShown) return
        val ended = lastCheckEnded
        if (ended != null && now() - ended <= RECHECK_AFTER_MS) return
        scope.launch { check(force) }
    }

    /** The saved gateways changed (add, remove, rename, sign-in, sign-out): parked reads are made again, removed counts go. */
    fun accountsChanged() {
        generation++
        val keys = accounts().map { it.key }.toSet()
        synchronized(parked) {
            parked.clear()
            misses.keys.retainAll(keys); nextTry.keys.retainAll(keys)
        }
        _state.value = _state.value.let { s ->
            State(s.counts.filterKeys { it in keys }, s.expired.filter { it in keys }.toSet(), s.unreachable.filter { it in keys }.toSet())
        }
        if (schedule?.isActive != true && isShown && active) start()
    }

    /** A switch landed on [key]: its news is now its own Bots list's dots (and its sign-in was good enough to switch). */
    fun switched(key: String) {
        generation++
        synchronized(parked) { parked.clear(); misses.remove(key); nextTry.remove(key) }
        _state.value = _state.value.let { State(it.counts - key, it.expired - key, it.unreachable - key) }
    }

    // ---- The check -----------------------------------------------------------------------------------------------

    /** One gateway at a time, one check at a time. A gateway that can't be reached keeps its last count. */
    suspend fun check(force: Boolean = true) {
        if (!checking.tryLock()) { checking.withLock { }; return }
        try { performCheck(force) } finally { checking.unlock() }
    }

    private suspend fun performCheck(force: Boolean) {
        val current = currentKey()
        val skipped = skipAccounts()
        for (account in accounts()) {
            if (account.key == current || account.key in skipped) continue
            val gen = generation
            val wait = synchronized(parked) { nextTry[account.key] }
            if (!force && wait != null && now() < wait) continue
            var count: Int? = null
            if (!account.signedIn) {
                count = 0
                update { it.copy(unreachable = it.unreachable - account.key) }
            } else {
                val chats = parkedChatsOf(account)
                if (chats.isEmpty()) {
                    count = 0
                    update { it.copy(unreachable = it.unreachable - account.key) }
                } else {
                    val probe = makeProbe(account)
                    val live = ArrayList<ParkedChatLive>()
                    var refused = false
                    var unreachable = false
                    for (chat in chats) {
                        try {
                            when (val answer = probe.read(chat.id, chat.profile)) {
                                // Keyed by the id asked for: the gateway resolves prefixes and lineage.
                                is ParkedAnswer.Session -> ParkedChatLive.from(answer.json, chat.id)?.let { live += it }
                                ParkedAnswer.Refused -> refused = true
                                ParkedAnswer.Missing -> Unit
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.i(TAG, "news read: ${(e as? GatewayError)?.code ?: e.javaClass.simpleName}")
                            unreachable = true
                        }
                        if (refused || unreachable) break
                    }
                    probe.finish()
                    // A switch or a new sign-in happened while this read ran: its outcome is stale.
                    val latest = accounts().firstOrNull { it.key == account.key }
                    if (gen != generation || currentKey() == account.key || latest == null ||
                        (!refused && (latest.cookies != account.cookies || latest.nous?.userId != account.nous?.userId))
                    ) continue
                    synchronized(parked) {
                        if (unreachable) {
                            val missed = (misses[account.key] ?: 0) + 1
                            misses[account.key] = missed
                            nextTry[account.key] = now() + backoffMs(missed)
                        } else { misses.remove(account.key); nextTry.remove(account.key) }
                    }
                    update { if (unreachable) it.copy(unreachable = it.unreachable + account.key) else it.copy(unreachable = it.unreachable - account.key) }
                    if (refused) {
                        count = 0
                        update { it.copy(expired = it.expired + account.key) }
                    } else if (!unreachable) {
                        count = GatewayNews.unreadCount(chats, live)
                        update { it.copy(expired = it.expired - account.key) }
                    }
                }
            }
            if (count == null || gen != generation || currentKey() == account.key || accounts().none { it.key == account.key }) continue
            update { it.copy(counts = it.counts + (account.key to count)) }
        }
        lastCheckEnded = now()
    }

    private fun update(change: (State) -> State) { _state.value = change(_state.value) }

    /** The parked roster and unread state of a gateway, read once until the saved gateways change. */
    private fun parkedChatsOf(account: GatewayAccount): List<ParkedChat> =
        synchronized(parked) { parked[account.key] } ?: parkedChats(account).also { synchronized(parked) { parked[account.key] = it } }

    companion object {
        private const val TAG = "GatewaySwitcher"
        const val FIRST_CHECK_MS = 4_000L
        const val EVERY_MS = 180_000L
        const val RECHECK_AFTER_MS = 30_000L
        const val UNREACHABLE_CAP_MS = 1_800_000L

        /** How long a gateway that missed [misses] checks in a row waits before the next one. */
        fun backoffMs(misses: Int): Long = minOf(UNREACHABLE_CAP_MS, EVERY_MS * (1L shl maxOf(1, misses).coerceAtMost(20)))
    }
}
