package net.sitekings.hermeshq.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HttpBase
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.net.toGatewayError
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The voice calls (docs/spec/3x-talk.md §3, 1x-voice §4.2 (e)(f)), ported from upstream VoiceGateway.swift. Stateless
 * but for the voice settings kept 60 s per account and profile. Never `/api/audio/voice-config`, `voice.*` or `wake.*`.
 */
object VoiceGateway {
    private class Kept(val config: TalkConfig, val at: Long)
    private val kept = ConcurrentHashMap<String, Kept>()
    private const val CONFIG_LIFETIME_MS = 60_000L
    private val sttFlights = ConcurrentHashMap<String, Deferred<Boolean>>()

    private fun key(http: GatewayHttp, profile: String?) = "${http.account.key}|${profile.orEmpty()}"

    /** The voice settings a conversation or a dictation needs (§3.1). A failed read answers the defaults. */
    suspend fun config(http: GatewayHttp, profile: String?, now: Long = System.currentTimeMillis()): TalkConfig {
        val k = key(http, profile)
        // "Speech to Text is off" is never answered from memory: the person may have just turned it on.
        kept[k]?.let { if (now - it.at < CONFIG_LIFETIME_MS && it.config.sttEnabled) return it.config }
        val value: JsonElement = try {
            http.json("GET", "/api/config", VoiceWire.profileQuery(profile), timeoutS = 15)
        } catch (e: Exception) {
            VoiceEvents.note("voice config read failed: using defaults")
            return TalkConfig()
        }
        val config = TalkConfig.from(value)
        kept[k] = Kept(config, now)
        return config
    }

    /** What is already known without asking (the voice options menu reads it). Unknown is null and counts as on. */
    fun knownConfig(http: GatewayHttp, profile: String?): TalkConfig? = kept[key(http, profile)]?.config

    fun forgetConfig() { kept.clear(); PhoneVoiceFallback.forget(); LiveVoiceGateway.forget() }

    /**
     * A memo's STT lookup (1x-voice §4.2 (e)): `stt.enabled !== false` means on; any failure counts as on. Concurrent
     * lookups for one profile share one request; nothing is cached across sends.
     */
    suspend fun memoSttEnabled(http: GatewayHttp, profile: String, scope: CoroutineScope): Boolean {
        val k = key(http, profile)
        val flight = sttFlights[k] ?: scope.async {
            try {
                val v = http.json("GET", "/api/config", VoiceWire.profileQuery(profile), timeoutS = 20)
                TalkConfig.bool(TalkConfig.at(v, "stt", "enabled")) != false
            } catch (e: Exception) {
                true
            } finally {
                sttFlights.remove(k)
            }
        }.also { sttFlights[k] = it }
        return flight.await()
    }

    /** The memo transcription deadline: clamp(data-URL length × 0.1 ms, 180 s, 600 s) (1x-voice §4.2 (f)). */
    fun memoTranscribeTimeoutS(bytes: Long): Long = ((bytes * 4 / 3) / 10_000).coerceIn(180, 600)

    /** Speech to text (§3.2). Empty words are an answer, not a failure. Words are never logged. */
    suspend fun transcribe(http: GatewayHttp, file: File, mime: String, profile: String?, timeoutS: Long = VoiceWire.TRANSCRIBE_TIMEOUT_S): Result<String> {
        val started = System.currentTimeMillis()
        return try {
            val body = withContext(Dispatchers.IO) { VoiceWire.transcribeBody(file.readBytes(), mime) }
            val answer = postJson(http, VoiceWire.TRANSCRIBE, VoiceWire.profileQuery(profile), body.toString(), timeoutS)
            val o = answer.second?.asObj()
            if (!answer.first) {
                val said = o?.let { it.str("detail") ?: it.str("error") }
                VoiceEvents.note("transcription failed (${System.currentTimeMillis() - started} ms)")
                return Result.failure(VoiceFailure(said ?: "Transcription failed on the gateway.", "HTTP ${answer.third}"))
            }
            if (o == null) return Result.failure(VoiceFailure("Your gateway’s answer wasn’t understood."))
            if (o.bool("ok") == false) {
                VoiceEvents.note("transcription refused by the gateway")
                return Result.failure(VoiceFailure(o.str("detail") ?: o.str("error") ?: "The gateway could not transcribe that."))
            }
            VoiceEvents.note("transcription answered (${System.currentTimeMillis() - started} ms)")
            Result.success(o.str("transcript").orEmpty().trim())
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            VoiceEvents.note("transcription failed (${System.currentTimeMillis() - started} ms)")
            Result.failure(VoiceWire.failure(e, "transcribe what you said"))
        }
    }

    class SpeechClip(val bytes: ByteArray, val mime: String)

    /** One clip of speech (§3.4). Throws [VoiceFailure]; an unplayable kind is named in the reason. */
    suspend fun speak(http: GatewayHttp, text: String, profile: String?): SpeechClip {
        try {
            val body = buildJsonObject { put("text", text) }.toString()
            val (ok, json, status) = postJson(http, VoiceWire.SPEAK, VoiceWire.profileQuery(profile), body, VoiceWire.SPEAK_TIMEOUT_S)
            val o = json?.asObj()
            if (!ok) throw VoiceFailure(o?.let { it.str("detail") ?: it.str("error") } ?: "Your gateway couldn’t make speech (HTTP $status).", "HTTP $status")
            o ?: throw VoiceFailure("Your gateway’s answer wasn’t understood.")
            if (o.bool("ok") == false) throw VoiceFailure(o.str("detail") ?: o.str("error") ?: "The gateway could not make speech.")
            val decoded = o.str("data_url")?.let(VoiceWire::decodeDataUrl) ?: throw VoiceFailure("Your gateway sent no audio.")
            val mime = o.str("mime_type") ?: decoded.second
            if (!VoiceWire.canPlay(mime)) throw VoiceFailure(VoiceWire.unplayable(mime), "unplayable")
            return SpeechClip(decoded.first, mime)
        } catch (e: VoiceFailure) {
            throw e
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw VoiceWire.failure(e, "speak the reply")
        }
    }

    private val leaseLines = ConcurrentHashMap<String, Job>()

    /** Hold or release a warm-up lease (§3.5): fired and forgotten, in order per kind; a failure is only logged. */
    fun lease(http: GatewayHttp, scope: CoroutineScope, kind: VoiceWire.LeaseKind, lease: VoiceWire.Lease, active: Boolean, installId: String, profile: String? = null) {
        val body = VoiceWire.leaseBody(active, VoiceWire.leaseName(lease, installId))
        val line = "${http.account.key}|${kind.raw}"
        synchronized(leaseLines) {
            val before = leaseLines[line]
            leaseLines[line] = scope.launch(Dispatchers.IO) {
                before?.join()
                try {
                    val a = http.request("POST", "/api/audio/${kind.raw}-lease", VoiceWire.profileQuery(profile), body, timeoutS = 60)
                    if (!a.ok) VoiceEvents.note("${kind.raw} lease ${if (active) "hold" else "release"} failed: HTTP ${a.status}")
                } catch (e: Exception) {
                    VoiceEvents.note("${kind.raw} lease ${if (active) "hold" else "release"} failed: ${VoiceWire.failure(e, "warm up voice").reason}")
                }
            }
        }
    }

    /** Opens `/api/audio/speak-stream` with a fresh ticket (§3.3). */
    suspend fun speakSocket(http: GatewayHttp, profile: String?, listener: WebSocketListener): WebSocket {
        val ticket = http.wsTicket()
        val httpUrl = http.url(VoiceWire.SPEAK_STREAM, VoiceWire.profileQuery(profile) + ("ticket" to ticket)).toString()
        val url = VoiceWire.socketUrl(httpUrl) ?: throw VoiceFailure("This gateway’s address can’t carry speech.")
        val client = http.client.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()
        return client.newWebSocket(Request.Builder().url(url).build(), listener)
    }

    /**
     * [live words] Opens `/api/audio/transcribe-stream` with a fresh single-use ticket, as the speech socket is opened,
     * and returns once it is open (a failure before then throws; a cancelled wait closes it). Never logs the address.
     */
    suspend fun wordsSocket(http: GatewayHttp, profile: String?, events: GatewayWordsEvents): GatewayWordsSocket {
        val ticket = http.wsTicket()
        val httpUrl = http.url(GatewayWordsWire.PATH, VoiceWire.profileQuery(profile) + ("ticket" to ticket)).toString()
        val url = VoiceWire.socketUrl(httpUrl) ?: throw VoiceFailure("This gateway’s address can’t carry speech.")
        val client = http.client.newBuilder().readTimeout(0, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()
        val opened = kotlinx.coroutines.CompletableDeferred<Unit>()
        val ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) { opened.complete(Unit) }
            override fun onMessage(webSocket: WebSocket, text: String) { events.onText(text) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); events.onGone() }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { events.onGone() }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                if (!opened.isCompleted) opened.completeExceptionally(VoiceFailure("The connection to Hermes didn’t open.")) else events.onGone()
            }
        })
        try { opened.await() } catch (e: Throwable) { ws.cancel(); throw e }
        return object : GatewayWordsSocket {
            override fun send(text: String) = ws.send(text)
            override fun send(bytes: ByteArray) = ws.send(okio.ByteString.of(*bytes))
            override fun close() { ws.close(1000, null) }
        }
    }

    /**
     * POSTs JSON with this account's auth and a deadline that may pass the shared client's 120 s clamp (a long memo's
     * transcription). A Hermes-written 401 renews once and retries once. Returns (ok, json, status).
     */
    private suspend fun postJson(http: GatewayHttp, path: String, query: List<Pair<String, String>>, body: String, timeoutS: Long): Triple<Boolean, JsonElement?, Int> {
        if (timeoutS <= 120) {
            val a = http.request("POST", path, query, net.sitekings.hermeshq.net.HermesJson.parseToJsonElement(body), timeoutS)
            return Triple(a.ok, a.json(), a.status)
        }
        val c = http.client.newBuilder().callTimeout(timeoutS, TimeUnit.SECONDS).readTimeout(timeoutS, TimeUnit.SECONDS).build()
        fun build(): Request {
            val rb = Request.Builder().url(http.url(path, query)).post(body.toRequestBody("application/json".toMediaType()))
            http.account.nous?.let { rb.header("Authorization", "Bearer ${it.accessToken}") }
            return rb.build()
        }
        var a = try { HttpBase.send(c, build(), 1L shl 20) } catch (e: IOException) { throw e.toGatewayError() }
        if (a.status == 401 && a.hermesWritten) {
            http.refresh()
            a = try { HttpBase.send(c, build(), 1L shl 20) } catch (e: IOException) { throw e.toGatewayError() }
            if (a.status == 401 || a.status == 403) throw GatewayError("auth-rejected", "Sign in again.", a.status)
        }
        http.saveCookiesIfChanged()
        return Triple(a.ok, a.json(), a.status)
    }
}

// ---- [live voice] GPT-Live and Grok Live (docs/spec/3x-gpt-live.md §3.1, 3x-grok-live.md §3.1) -------------------
// The gateway holds the OpenAI key and the add-on the xAI login: neither call brings them near the phone. Grok's
// session answer carries a short-lived client secret, handed to the one socket it opens and never logged or kept.

object LiveVoiceGateway {
    private class Kept<T>(val value: T?, val at: Long)
    private val keptLive = ConcurrentHashMap<String, Kept<LiveVoiceStatus>>()
    private val keptGrok = ConcurrentHashMap<String, Kept<GrokLiveStatus>>()
    private const val LIFETIME_MS = 60_000L

    private fun key(http: GatewayHttp, profile: String?) = "${http.account.key}|${profile.orEmpty()}"

    /** `/api/audio/voice-live/status`: null when the gateway has no such route or did not answer. Kept 60 s. */
    suspend fun liveStatus(http: GatewayHttp, profile: String?, now: Long = System.currentTimeMillis()): LiveVoiceStatus? {
        val k = key(http, profile)
        keptLive[k]?.let { if (now - it.at < LIFETIME_MS) return it.value }
        val status = try {
            val a = http.request("GET", LiveVoiceWire.STATUS_PATH, VoiceWire.profileQuery(profile), timeoutS = 15)
            if (a.ok) LiveVoiceStatus.from(a.json()) else null
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            null
        }
        keptLive[k] = Kept(status, now)
        return status
    }

    /** `/api/plugins/hermes-hq-push/voice/grok-live/status`: null when the add-on has no such route. Kept 60 s. */
    suspend fun grokStatus(http: GatewayHttp, profile: String?, now: Long = System.currentTimeMillis()): GrokLiveStatus? {
        val k = key(http, profile)
        keptGrok[k]?.let { if (now - it.at < LIFETIME_MS) return it.value }
        val status = try {
            val a = http.request("GET", GrokLiveWire.STATUS_PATH, VoiceWire.profileQuery(profile), timeoutS = 15)
            if (a.ok) GrokLiveStatus.from(a.json()) else null
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            null
        }
        keptGrok[k] = Kept(status, now)
        return status
    }

    fun forget() { keptLive.clear(); keptGrok.clear() }

    /**
     * `/api/audio/voice-live/session`: trades the phone's offer for OpenAI's answer. Throws [VoiceFailure] with the
     * gateway's own words (no key: 503; OpenAI refused: 502) and `HTTP <status>` as its detail.
     */
    suspend fun liveSession(http: GatewayHttp, profile: String?, sdp: String, history: kotlinx.serialization.json.JsonArray): String {
        val a = try {
            http.request("POST", LiveVoiceWire.SESSION_PATH, VoiceWire.profileQuery(profile), LiveVoiceWire.sessionBody(sdp, history), LiveVoiceWire.SESSION_TIMEOUT_S)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            VoiceEvents.note("gpt-live session start failed")
            throw VoiceWire.failure(e, "start GPT-Live")
        }
        val json = a.json()
        val said = json?.asObj()?.let { it.str("detail") ?: it.str("error") }
        if (!a.ok) {
            VoiceEvents.note("gpt-live session refused: HTTP ${a.status}")
            throw VoiceFailure(said ?: "Your gateway couldn’t start GPT-Live.", "HTTP ${a.status}")
        }
        return LiveVoiceWire.answerSdp(json) ?: run {
            VoiceEvents.note("gpt-live session start: answer not understood")
            throw VoiceFailure(said ?: "Your gateway’s answer wasn’t understood.")
        }
    }

    /** `…/voice/grok-live/session`: the add-on's answer, checked to hold a session. The secret inside is never logged. */
    suspend fun grokSession(http: GatewayHttp, profile: String?): GrokLiveSession {
        val a = try {
            http.request("POST", GrokLiveWire.SESSION_PATH, VoiceWire.profileQuery(profile), buildJsonObject { }, GrokLiveWire.SESSION_TIMEOUT_S)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            VoiceEvents.note("grok-live session start failed")
            throw VoiceWire.failure(e, "start Grok Live")
        }
        val json = a.json()
        val said = json?.asObj()?.let { it.str("detail") ?: it.str("error") }
        if (!a.ok) {
            VoiceEvents.note("grok-live session refused: HTTP ${a.status}")
            throw VoiceFailure(said ?: "Your gateway couldn’t start Grok Live.", "HTTP ${a.status}")
        }
        return GrokLiveSession.from(json) ?: run {
            VoiceEvents.note("grok-live session start: answer not understood")
            throw VoiceFailure(said ?: "Your gateway’s answer wasn’t understood.")
        }
    }

    /** One of the gateway's ElevenLabs voices: what Settings shows, and the id it stores. */
    data class Voice(val label: String, val id: String)

    /** `/api/audio/elevenlabs/voices`: null when the gateway can't list them. */
    suspend fun elevenLabsVoices(http: GatewayHttp, profile: String? = null): List<Voice>? = try {
        val a = http.request("GET", "/api/audio/elevenlabs/voices", VoiceWire.profileQuery(profile), timeoutS = 20)
        val o = a.json()?.asObj()
        if (!a.ok || o == null || o.bool("available") == false) null
        else (o["voices"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { item ->
            val v = item as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
            val id = v.str("voice_id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Voice(v.str("label") ?: v.str("name") ?: id, id)
        }
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        null
    }
}

/**
 * The computer's voice failed for this gateway and profile: later replies start on the phone's voice for 30 minutes
 * (§7.7). A slow computer is never remembered, only an error answer.
 */
object PhoneVoiceFallback {
    private const val LIFETIME_MS = 30 * 60_000L
    private val failed = ConcurrentHashMap<String, Long>()
    private val told = ConcurrentHashMap.newKeySet<String>()

    fun remember(key: String, now: Long = System.currentTimeMillis()) { failed[key] = now }
    fun active(key: String, now: Long = System.currentTimeMillis()): Boolean = failed[key]?.let { now - it < LIFETIME_MS } ?: false
    /** True the first time per key while the app runs: the notice is shown once. */
    fun tell(key: String): Boolean = told.add(key)
    fun forget() { failed.clear() }
}
