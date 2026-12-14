package net.sitekings.hermeshq.net

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlin.random.Random

/**
 * One `/api/ws` link per signed-in account (spec 01 §9–13): mints a ticket, dials, advertises capabilities,
 * replays missed events and reconnects with full-jitter back-off. Chats re-attach when [readyCount] moves.
 */
class GatewayConnection(
    val http: GatewayHttp,
    private val scope: CoroutineScope,
    private val defaultProfile: () -> String,
    /** Whether this build answers approvals and questions; false keeps the M1 "never advertise" rule. */
    private val answersRequests: Boolean = true,
) {
    sealed class Link {
        data object Connecting : Link()
        data object Ready : Link()
        data class Down(val reason: String, val since: Long) : Link()
        data object SignedOut : Link()
        data object Paused : Link()
    }

    private val _link = object {
        private val flow = MutableStateFlow<Link>(Link.Connecting)
        var value: Link
            get() = flow.value
            set(next) {
                val was = flow.value
                flow.value = next
                // [perf] The gateway in use's link as it changes (other gateways' links stay out of the log).
                if (answersRequests && was::class != next::class) net.sitekings.hermeshq.diagnostics.AppLog.note("net", linkLine(next))
            }
        val state: StateFlow<Link> get() = flow
    }
    val link: StateFlow<Link> = _link.state

    /** Bumps on every `gateway.ready`; open chats watch it to re-bind (no live events reach a new socket until then). */
    private val _readyCount = MutableStateFlow(0)
    val readyCount: StateFlow<Int> = _readyCount

    private val _events = eventFlow<GatewayEvent>()
    val events: SharedFlow<GatewayEvent> = _events

    private val _requests = eventFlow<ServerRequest>()
    val requests: SharedFlow<ServerRequest> = _requests

    /** Bumps each socket; a server request answered on one epoch and re-delivered on a later one is shown again. */
    @Volatile var socketEpoch = 0
        private set
    @Volatile var declinesNotShown = false
        private set
    @Volatile var readyPayload: JsonObject = JsonObject(emptyMap())
        private set

    private var socket: RpcSocket? = null
    private val dialLock = Mutex()
    private var loopJob: Job? = null
    private var attempt = 0
    private var everReady = false
    private var replayEpoch: String? = null
    private val lastSeq = ConcurrentHashMap<String, Long>()
    private val cursorTouched = ConcurrentHashMap<String, Long>()
    private val cursorProfile = ConcurrentHashMap<String, String>()
    @Volatile private var paused = false
    @Volatile private var stopped = false
    /** [perf-returns] The back-off the next dial waited out, and the dial under way until `gateway.ready`. */
    @Volatile private var waitedMs = 0L
    @Volatile private var dialing: Triple<net.sitekings.hermeshq.diagnostics.ConnectSteps, Long, Long>? = null
    /** [perf-returns] When the app last came to the front, and how long it had been away (from [noteReturn]). */
    @Volatile private var returned: Pair<Long, Long>? = null

    /** [perf-returns] The app came to the front after [awayMs] in the background: the dial that follows says so. */
    fun noteReturn(awayMs: Long) { returned = System.nanoTime() to awayMs }

    private fun linkLine(l: Link): String = when (l) {
        Link.Connecting -> net.sitekings.hermeshq.diagnostics.PerfEvents.connection("connecting")
        Link.Ready -> net.sitekings.hermeshq.diagnostics.PerfEvents.connection("ready")
        is Link.Down -> net.sitekings.hermeshq.diagnostics.PerfEvents.connection("down", l.reason)
        Link.SignedOut -> net.sitekings.hermeshq.diagnostics.PerfEvents.connection("signed out")
        Link.Paused -> net.sitekings.hermeshq.diagnostics.PerfEvents.connection("paused")
    }

    /** [perf-returns] One line per dial that reached ready or failed (ConnectSteps). */
    private fun noteConnect(steps: net.sitekings.hermeshq.diagnostics.ConnectSteps, began: Long, outcome: String) {
        if (!answersRequests) return
        val now = System.nanoTime()
        var out = steps.copy(totalMs = (now - began) / 1_000_000, first = !everReady)
        // The return led to this dial when the dial began soon after it.
        returned?.let { (at, away) ->
            if (at <= began && began - at < 30_000_000_000L) {
                out = out.copy(awayMs = away, sinceActiveMs = (now - at) / 1_000_000)
                if (outcome == "ok") returned = null
            }
        }
        net.sitekings.hermeshq.diagnostics.AppLog.note("net", out.line(outcome))
    }

    fun start() {
        stopped = false
        if (loopJob?.isActive == true) return
        loopJob = scope.launch { runLoop() }
    }

    /** Close for good (sign-out). */
    fun stop() {
        stopped = true
        loopJob?.cancel()
        socket?.close(1000, "")
        socket = null
    }

    /** Background past the grace period: close and refuse to dial until [resume]. */
    fun pause() {
        paused = true
        socket?.close(1001, "background")
        _link.value = Link.Paused
    }

    /** Foreground: reset back-off and dial now, or probe an open socket. */
    fun resume() {
        paused = false
        attempt = 0
        val s = socket
        if (s != null && s.state.value == RpcSocket.State.OPEN) {
            scope.launch {
                val ok = runCatching { s.call("ping", timeoutMs = 5_000) }.fold({ true }, { it is RpcException })
                if (!ok) s.close(1006, "wake probe failed")
            }
        } else {
            start()
            wake?.complete(Unit)
        }
    }

    @Volatile private var wake: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    private suspend fun runLoop() {
        while (!stopped) {
            if (paused) { delay(500); continue }
            if (http.rejected) { _link.value = Link.SignedOut; return }
            val openedAt = dialOnce()
            if (stopped) return
            if (http.rejected) { _link.value = Link.SignedOut; return }
            // The ladder resets only when the previous socket stayed open ≥ 5 s (spec 01 §13.1).
            if (openedAt != null && System.currentTimeMillis() - openedAt >= 5_000) attempt = 0
            val base = if (everReady) 300.0 else 2_000.0
            val cap = 15_000.0
            val wait = maxOf(1_000L, (Random.nextDouble() * min(cap, base * (1 shl min(attempt, 10)))).toLong())
            attempt++
            val w = kotlinx.coroutines.CompletableDeferred<Unit>()
            wake = w
            val waitBegan = System.nanoTime()
            withTimeoutOrNull(wait) { w.await() }
            waitedMs = (System.nanoTime() - waitBegan) / 1_000_000
            wake = null
        }
    }

    /** One dial; returns when that socket closes (with the time it opened) or the dial fails. */
    private suspend fun dialOnce(): Long? = dialLock.withLock {
        if (_link.value !is Link.Down) _link.value = Link.Connecting
        val began = System.nanoTime()
        var steps = net.sitekings.hermeshq.diagnostics.ConnectSteps(waitedMs = waitedMs)
        waitedMs = 0
        val refreshesBefore = http.refreshesRun
        val ticket = try {
            http.wsTicket()
        } catch (e: GatewayError) {
            steps = steps.copy(ticketMs = (System.nanoTime() - began) / 1_000_000, refreshed = http.refreshesRun != refreshesBefore)
            noteConnect(steps, began, e.code)
            if (e.isRejection) { _link.value = Link.SignedOut; return null }
            markDown(e.code); return null
        }
        steps = steps.copy(ticketMs = (System.nanoTime() - began) / 1_000_000, refreshed = http.refreshesRun != refreshesBefore)
        val closed = kotlinx.coroutines.CompletableDeferred<Pair<Int, Long?>>()
        val url = GatewayAddress.socketUrl(http.baseUrl, defaultProfile(), ticket)
        val s = RpcSocket(
            http = http.sockets,
            url = url,
            scope = scope,
            onEvent = ::onLiveEvent,
            onServerRequest = { r -> _requests.tryEmit(r) },
            onReady = { payload -> scope.launch { onReady(payload) } },
            onClosed = { code, reason, openedAt ->
                Log.i(TAG, "socket closed $code ${reason.take(60)}")
                closed.complete(code to openedAt)
            },
        )
        socket = s
        socketEpoch++
        declinesNotShown = false
        dialing = Triple(steps, System.nanoTime(), began)
        try {
            s.connect()
        } catch (e: Exception) {
            val code = if (e.message == "timeout") "timeout" else "unreachable"
            dialing?.let { (st, at) -> noteConnect(st.copy(handshakeMs = (System.nanoTime() - at) / 1_000_000), began, code) }
            dialing = null
            markDown(code)
            return null
        }
        val (_, openedAt) = closed.await()
        socket = null
        http.saveCookiesIfChanged()
        if (!stopped && !paused) markDown("closed")
        openedAt
    }

    private fun markDown(reason: String) {
        val prev = _link.value
        _link.value = Link.Down(reason, (prev as? Link.Down)?.since ?: System.currentTimeMillis())
    }

    private suspend fun onReady(payload: JsonObject) {
        readyPayload = payload
        dialing?.let { (st, at, began) ->
            dialing = null
            noteConnect(st.copy(handshakeMs = (System.nanoTime() - at) / 1_000_000), began, "ok")
        }
        everReady = true
        val s = socket ?: return
        if (answersRequests) {
            scope.launch {
                runCatching {
                    val r = s.call("client.capabilities", buildJsonObject { put("server_requests", true) }, 10_000)
                    declinesNotShown = r.asObj()?.bool("declines_not_shown") == true
                }
            }
        }
        // A new replay epoch means the gateway restarted: cursors are meaningless, REST is the authority.
        val epoch = payload.str("replay_epoch")
        if (epoch != null && replayEpoch != null && epoch != replayEpoch) { lastSeq.clear(); cursorTouched.clear() }
        if (epoch != null) replayEpoch = epoch
        replayMissed(s)
        _link.value = Link.Ready
        _readyCount.value++
    }

    /** `session.events.since` for the 8 most recent cursors, 2 at a time (spec 01 §13.3). */
    private suspend fun replayMissed(s: RpcSocket) {
        val cursors = cursorTouched.entries.sortedByDescending { it.value }.take(8).map { it.key }
        cursors.chunked(2).forEach { pair ->
            pair.map { sid ->
                scope.launch {
                    val last = lastSeq[sid] ?: return@launch
                    val params = buildJsonObject {
                        put("session_id", sid)
                        put("last_seen", last)
                        cursorProfile[sid]?.let { put("profile", it) }
                    }
                    val r = runCatching { s.call("session.events.since", params, 10_000) }.getOrNull()?.asObj() ?: return@launch
                    r.str("epoch")?.let { if (replayEpoch != null && it != replayEpoch) { lastSeq.clear(); return@launch } }
                    r.arr("events")?.forEach { e ->
                        val p = e.asObj() ?: return@forEach
                        val ev = GatewayEvent(p.str("type") ?: return@forEach, p.str("session_id") ?: sid, p.obj("payload") ?: JsonObject(emptyMap()), p.long("seq"), replayed = true, admissionId = p.str("admission_id") ?: p.obj("payload")?.str("admission_id"))
                        onLiveEvent(ev)
                    }
                    if (r.bool("truncated") == true) {
                        lastSeq.remove(sid); cursorTouched.remove(sid)
                        _events.tryEmit(GatewayEvent("session.replay.truncated", sid, JsonObject(emptyMap()), null, true))
                    }
                }
            }.forEach { it.join() }
        }
    }

    private fun onLiveEvent(e: GatewayEvent) {
        val seq = e.seq
        if (seq != null && e.sessionId.isNotEmpty()) {
            val last = lastSeq[e.sessionId]
            if (last != null && seq <= last) return // already seen (replay overlap)
            lastSeq[e.sessionId] = seq
            cursorTouched[e.sessionId] = System.currentTimeMillis()
            if (cursorTouched.size > 32) cursorTouched.entries.minByOrNull { it.value }?.let { cursorTouched.remove(it.key); lastSeq.remove(it.key) }
        }
        _events.tryEmit(e)
    }

    /** Remember which profile owns a runtime session, for replays. */
    fun noteSessionProfile(runtimeId: String, profile: String) { cursorProfile[runtimeId] = profile }

    /** The profile that owns a runtime session, when a chat has said ([noteSessionProfile]). */
    fun sessionProfile(runtimeId: String): String? = cursorProfile[runtimeId]

    /** Waits up to [timeoutMs] for the link to be ready. */
    suspend fun awaitReady(timeoutMs: Long = 20_000): Boolean =
        withTimeoutOrNull(timeoutMs) { link.first { it is Link.Ready } } != null

    suspend fun call(
        method: String, params: JsonObject = JsonObject(emptyMap()), timeoutMs: Long = 30_000,
        expectedSocketEpoch: Int? = null,
    ): JsonElement {
        val s = socket
        // A recovery tied to a refusal on one socket must not wait for, or send on, its replacement.
        if (expectedSocketEpoch != null) {
            if (expectedSocketEpoch != socketEpoch || link.value != Link.Ready || s == null || s.state.value != RpcSocket.State.OPEN) {
                throw RpcTransportException("socket changed")
            }
            return s.call(method, params, timeoutMs)
        }
        if (s == null || s.state.value != RpcSocket.State.OPEN) {
            if (!awaitReady(minOf(timeoutMs, 20_000))) throw RpcTransportException("gateway unavailable")
        }
        val live = socket ?: throw RpcTransportException("gateway unavailable")
        return live.call(method, params, timeoutMs)
    }

    /** [authority] The live socket is served by the session authority (pending admissions, the held queue). */
    val sessionAuthority: Boolean get() = socket?.sessionAuthority == true

    fun answer(id: String, result: JsonObject): Boolean = socket?.answer(id, result) ?: false
    fun answerError(id: String, code: Int, message: String): Boolean = socket?.answerError(id, code, message) ?: false

    companion object {
        private const val TAG = "GatewayConnection"
    }
}
