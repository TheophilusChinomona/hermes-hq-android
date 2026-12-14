package net.sitekings.hermeshq.net

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * One `/api/ws` socket: JSON-RPC 2.0 over text frames (spec 01 §10–12).
 *
 * The socket is single-use: when it closes, [GatewayConnection] dials a new one with a fresh ticket.
 * Pending calls fail at once on close; the caller decides whether to retry.
 */
class RpcSocket(
    private val http: WebSocket.Factory,
    private val url: String,
    private val scope: CoroutineScope,
    private val onEvent: (GatewayEvent) -> Unit,
    private val onServerRequest: (ServerRequest) -> Unit,
    private val onReady: (JsonObject) -> Unit,
    private val onClosed: (code: Int, reason: String, openedAtMs: Long?) -> Unit,
) {
    enum class State { CONNECTING, OPEN, CLOSED }

    private val _state = MutableStateFlow(State.CONNECTING)
    val state: StateFlow<State> = _state

    private val nextId = AtomicInteger(1)
    private val heartbeatN = AtomicInteger(0)
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonElement>>()
    /** A call's method, its `session_id` and when it went out: resume/activate/events.since answers are authoritative. */
    private val pendingCalls = ConcurrentHashMap<String, Triple<String, String?, Long>>()
    private val lastInboundMs = AtomicLong(System.currentTimeMillis())
    private var ws: WebSocket? = null
    private var heartbeatJob: Job? = null
    private var openedAtMs: Long? = null
    private val opened = CompletableDeferred<Unit>()
    @Volatile private var closedReported = false

    /** [authority] `gateway.ready` said this socket is served by the session authority (see [AuthorityWire]). */
    @Volatile var sessionAuthority: Boolean = false
        private set
    /** [authority] session → its latest turn (`execution_generation`). */
    private val generations = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private fun noteGeneration(session: String, generation: Int, snapshot: Boolean = false) {
        if (session.isEmpty()) return
        if (generations.size > 256) generations.clear()
        if (snapshot || generation >= (generations[session] ?: 0)) generations[session] = generation
    }

    /** Dials and waits for the handshake (15 s, spec 01 §13.1). */
    suspend fun connect() {
        val request = Request.Builder().url(url).build()
        ws = http.newWebSocket(request, Listener())
        try {
            withTimeout(15_000) { opened.await() }
        } catch (e: TimeoutCancellationException) {
            close(1006, "connect timed out")
            throw RpcTransportException("timeout")
        }
    }

    /** Sends a request and waits for its answer. Timeouts follow spec 01 §11.2. */
    suspend fun call(method: String, params: JsonObject = JsonObject(emptyMap()), timeoutMs: Long = 30_000): JsonElement {
        if (_state.value != State.OPEN) throw RpcTransportException("not connected")
        val id = nextId.getAndIncrement()
        val waiter = CompletableDeferred<JsonElement>()
        pending[id.toString()] = waiter
        pendingCalls[id.toString()] = Triple(method, params.str("session_id"), System.currentTimeMillis())
        // [authority] The frame as this socket's server takes it; the caller keeps the app's own verb.
        val (verb, wire) = AuthorityWire.adapt(method, params, sessionAuthority, params.str("session_id")?.let { generations[it] })
        val frame = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", verb)
            put("params", wire)
        }
        if (ws?.send(frame.toString()) != true) {
            pending.remove(id.toString()); pendingCalls.remove(id.toString())
            throw RpcTransportException("socket closed")
        }
        return try {
            withTimeout(timeoutMs) { waiter.await() }.also { result ->
                // [authority] a snapshot states the session's turn as it is now
                val o = result as? JsonObject
                val runtime = o?.str("session_id"); val generation = o?.int("execution_generation")
                if (runtime != null && generation != null) noteGeneration(runtime, generation, snapshot = true)
            }
        } catch (e: TimeoutCancellationException) {
            throw RpcTransportException("request timed out after ${timeoutMs / 1000}s: $method")
        } finally {
            pending.remove(id.toString()); pendingCalls.remove(id.toString())
        }
    }

    /** Answers a server request exactly once (spec 01 §11.6). */
    fun answer(requestId: String, result: JsonObject): Boolean {
        val frame = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", requestId)
            put("result", result)
        }
        return ws?.send(frame.toString()) == true
    }

    fun answerError(requestId: String, code: Int, message: String): Boolean {
        val frame = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", requestId)
            put("error", buildJsonObject { put("code", code); put("message", message) })
        }
        return ws?.send(frame.toString()) == true
    }

    fun close(code: Int = 1000, reason: String = "") {
        ws?.close(code, reason)
        finish(code, reason)
    }

    /** Milliseconds since anything arrived on this socket. */
    fun silenceMs(): Long = System.currentTimeMillis() - lastInboundMs.get()

    private fun startHeartbeat() {
        // gateway.ping every 15 s; liveness = any inbound frame; 45 s of silence kills the socket (spec 01 §12.2).
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && _state.value == State.OPEN) {
                delay(15_000)
                if (silenceMs() > 45_000) {
                    Log.i(TAG, "heartbeat silence; closing")
                    ws?.cancel()
                    finish(1006, "WebSocket heartbeat acknowledgement timed out")
                    break
                }
                val frame = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", "heartbeat-${heartbeatN.incrementAndGet()}")
                    put("method", "gateway.ping")
                    put("params", JsonObject(emptyMap()))
                }
                ws?.send(frame.toString())
            }
        }
    }

    private fun finish(code: Int, reason: String) {
        if (closedReported) return
        closedReported = true
        _state.value = State.CLOSED
        heartbeatJob?.cancel()
        if (!opened.isCompleted) opened.completeExceptionally(RpcTransportException("WebSocket closed during handshake: code $code"))
        val failure = RpcTransportException("socket closed ($code)")
        pending.values.forEach { it.completeExceptionally(failure) }
        pending.clear(); pendingCalls.clear()
        onClosed(code, reason, openedAtMs)
    }

    private fun handle(text: String) {
        lastInboundMs.set(System.currentTimeMillis())
        if (text.isBlank()) return
        val frame = runCatching { HermesJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val method = frame.str("method")
        val idEl = frame.idElement()
        when {
            method == "event" -> {
                val params = frame.obj("params") ?: return
                val type = params.str("type") ?: return
                val event = GatewayEvent(
                    type = type,
                    sessionId = params.str("session_id") ?: "",
                    payload = params.obj("payload") ?: JsonObject(emptyMap()),
                    seq = params.long("seq"),
                    admissionId = params.str("admission_id") ?: params.obj("payload")?.str("admission_id"),
                )
                params.int("execution_generation")?.let { noteGeneration(event.sessionId, it) } // [authority]
                if (type == "gateway.ready") {
                    sessionAuthority = event.payload.bool("session_authority") == true // [authority]
                    if (event.payload.bool("heartbeat") == true) startHeartbeat()
                    onReady(event.payload)
                }
                onEvent(event)
            }
            method != null && idEl is JsonPrimitive && idEl.isString -> {
                onServerRequest(ServerRequest(idEl.content, method, frame.obj("params") ?: JsonObject(emptyMap())))
            }
            idEl != null && method == null -> {
                val key = idEl.idString() ?: return
                val waiter = pending[key] ?: return // heartbeats and timed-out calls land here
                val error = frame.obj("error")
                if (error != null) {
                    waiter.completeExceptionally(
                        RpcException(error.int("code"), error.str("message") ?: "Hermes RPC failed", error["data"])
                    )
                } else {
                    val result = frame["result"] ?: JsonObject(emptyMap())
                    // open_requests ride on resume/activate/events.since results; deliver before the caller (§11.3).
                    (result as? JsonObject)?.arr("open_requests")?.forEach { entry ->
                        val o = entry.asObj() ?: return@forEach
                        val rid = o.str("id") ?: return@forEach
                        val m = o.str("method") ?: return@forEach
                        onServerRequest(ServerRequest(rid, m, o.obj("params") ?: JsonObject(emptyMap()), replayed = true))
                    }
                    // [authority] A session authority's snapshot lists its open shared questions as `prompts`: each comes back as
                    // the `clarify.request` event that asked it.
                    (result as? JsonObject)?.let { r ->
                        val session = r.str("session_id").orEmpty()
                        r.arr("prompts")?.forEach { entry ->
                            val o = entry.asObj() ?: return@forEach
                            if (o.str("kind") == "clarify" && !o.str("prompt_id").isNullOrEmpty() && session.isNotEmpty()) {
                                onEvent(GatewayEvent("clarify.request", session, o, null, replayed = true))
                            }
                        }
                    }
                    pendingCalls[key]?.let { (m, sid, sentAt) -> OpenRequests.event(m, sid, result, sentAt)?.let(onEvent) }
                    waiter.complete(result)
                }
            }
        }
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            openedAtMs = System.currentTimeMillis()
            lastInboundMs.set(System.currentTimeMillis())
            _state.value = State.OPEN
            opened.complete(Unit)
        }

        override fun onMessage(webSocket: WebSocket, text: String) = handle(text)

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            finish(code, reason.take(123))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = finish(code, reason.take(123))

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val reason = when (response?.code) {
                401 -> "auth-rejected"
                403 -> "host-rejected"
                503 -> "unavailable"
                else -> t.message ?: "failure"
            }
            finish(1006, reason)
        }
    }

    companion object {
        private const val TAG = "RpcSocket"
    }
}

/**
 * The authoritative set of open requests one `session.resume` / `session.activate` / `session.events.since` answer names
 * (iOS `OpenRequestsIntercept`, spec 1x §2.4): an [TYPE] event, after the answer's replayed requests and before its caller
 * sees it. Payload `{session_id, ids, pending_approval, prompt_ids?, method, sent_at}`; `sent_at` is when the call went out,
 * so a request delivered live while it was on its way is not taken for one answered elsewhere.
 */
internal object OpenRequests {
    const val TYPE = "hq.open_requests"
    val methods = setOf("session.resume", "session.activate", "session.events.since")

    fun event(method: String, paramsSession: String?, result: JsonElement, sentAt: Long): GatewayEvent? {
        val r = result as? JsonObject ?: return null
        if (method !in methods) return null
        val session = r.str("session_id")?.takeIf { it.isNotEmpty() } ?: paramsSession?.takeIf { it.isNotEmpty() } ?: return null
        val ids = r.arr("open_requests")?.mapNotNull { it.asObj()?.str("id") } ?: emptyList()
        val payload = buildJsonObject {
            put("session_id", session); put("method", method); put("sent_at", sentAt)
            put("ids", kotlinx.serialization.json.JsonArray(ids.map { JsonPrimitive(it) }))
            put("pending_approval", r["pending_approval"] as? JsonObject ?: kotlinx.serialization.json.JsonNull)
            r.arr("prompts")?.let { prompts ->
                put("prompt_ids", kotlinx.serialization.json.JsonArray(prompts.mapNotNull { p ->
                    p.asObj()?.takeIf { it.str("kind") == "clarify" }?.str("prompt_id")?.takeIf { it.isNotEmpty() }?.let { JsonPrimitive(it) }
                }))
            }
        }
        return GatewayEvent(TYPE, session, payload, null, replayed = true)
    }
}

/** The event stream buffer every consumer shares; slow collectors never block the socket. */
internal fun <T> eventFlow(): MutableSharedFlow<T> =
    MutableSharedFlow(replay = 0, extraBufferCapacity = 4096, onBufferOverflow = BufferOverflow.DROP_OLDEST)

internal typealias Events = SharedFlow<GatewayEvent>
