package net.sitekings.hermeshq.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import net.sitekings.hermeshq.net.HttpBase
import okhttp3.CookieJar
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.sqrt

/**
 * Grok Live (docs/spec/3x-grok-live.md §3.3; upstream HermesKit/Voice/GrokLiveVoice.swift): xAI's realtime WebSocket,
 * opened with the add-on's short-lived client secret as its subprotocol, PCM16 at 24 kHz both ways. The secret lives in
 * this object for the one socket and is never logged; the socket follows no redirect and sends no cookie.
 */
class GrokLiveVoice(
    private val context: Context,
    private val session: suspend () -> GrokLiveSession,
) : LiveVoiceTransport {
    override var onEvent: ((LiveServerEvent) -> Unit)? = null
    override var onDropped: ((String) -> Unit)? = null
    override var onMicLevel: ((Double) -> Unit)? = null
    override var onSpeaking: ((Boolean) -> Unit)? = null
    override var speakerLevel = 0.0
        private set

    private val main = Handler(Looper.getMainLooper())
    private val calls = GrokLiveCalls()
    private val stages = GrokLiveStages()
    private var socket: WebSocket? = null
    private var audio: GrokLiveAudio? = null
    private var openWaiter: CancellableContinuation<Boolean>? = null
    private var finished = false
    private var startupFailed = false
    private var setupWritten = false
    private var audioStarted = false
    private var startedDelivered = false
    private var pendingStarted: LiveServerEvent? = null
    private var muted = false
    private var speaking = false
    private var lastPlaying = 0L
    private var began = SystemClock.elapsedRealtime()

    private fun ms(): Int = (SystemClock.elapsedRealtime() - began).toInt()

    private val levels = object : Runnable {
        override fun run() {
            val a = audio ?: return
            if (finished) return
            val now = SystemClock.elapsedRealtime()
            if (a.isPlaying) lastPlaying = now else speakerLevel = if (speakerLevel < 0.005) 0.0 else speakerLevel * 0.5
            setSpeaking(now - lastPlaying < SPEAKING_HANGOVER_MS)
            if (a.isPlaying || speaking || speakerLevel > 0) main.postDelayed(this, 100) else levelsRunning = false
        }
    }
    private var levelsRunning = false
    private val setupWatch = Runnable { watchSetup() }

    override suspend fun start(history: suspend () -> JsonArray) {
        VoiceEvents.note("grok-live transport starting")
        if (!VoiceAudio.micAllowed(context)) throw LiveVoiceError.Denied
        if (!hasMicrophone(context)) throw LiveVoiceError.NoMicrophone
        try {
            began = SystemClock.elapsedRealtime()
            val granted = session()
            if (finished) throw CancellationException()
            val issuedMs = ms()
            connect(granted)
            val openMs = ms()
            val seed = history()
            if (finished || socket == null) throw CancellationException()
            configure(granted, seed)
            VoiceEvents.note("grok-live start steps: session $issuedMs ms, socket ${openMs - issuedMs} ms, audio ${ms() - openMs} ms")
        } catch (e: Throwable) {
            startupFailed = true
            shutDown()
            throw e
        }
    }

    private suspend fun connect(granted: GrokLiveSession) {
        if (!GrokLiveSession.isAllowedUrl(granted.url)) throw LiveVoiceError.Failed("Your gateway’s Grok Live answer wasn’t understood.")
        val request = Request.Builder().url(granted.url.replaceFirst(Regex("^wss://", RegexOption.IGNORE_CASE), "https://"))
            .header("Sec-WebSocket-Protocol", GrokLiveWire.subprotocol(granted.clientSecret)).build()
        val opened = withTimeoutOrNull((GrokLiveWire.OPEN_TIMEOUT_S * 1000).toLong()) {
            suspendCancellableCoroutine<Boolean> { cont ->
                openWaiter = cont
                socket = client.newWebSocket(request, listener)
            }
        } ?: false
        openWaiter = null
        if (finished) throw CancellationException()
        if (!opened) throw LiveVoiceError.Failed("Grok Live didn’t answer.")
    }

    /** `session.updated` can arrive while the history is still being written: the microphone waits for both. */
    private fun configure(granted: GrokLiveSession, history: JsonArray) {
        checkStartup()
        main.postDelayed(setupWatch, (GrokLiveWire.SETUP_TIMEOUT_S * 1000).toLong())
        write(GrokLiveWire.sessionUpdate(granted.voice, granted.instructions, seeded = history.isNotEmpty()))
        GrokLiveWire.historyItems(history).forEach { write(it); checkStartup() }
        setupWritten = true
        val a = GrokLiveAudio(context) { pcm, level -> main.post { heard(pcm, level) } }
        try {
            a.start()
        } catch (e: Exception) {
            a.stop()
            VoiceEvents.note("grok-live microphone failed: ${e.javaClass.simpleName}")
            throw LiveVoiceError.Failed(e.message ?: "The microphone couldn’t start.")
        }
        audio = a
        checkStartup()
        audioStarted = true
        deliverStartedIfReady()
    }

    private fun write(frame: String) {
        val s = socket ?: throw CancellationException()
        if (!s.send(frame)) throw LiveVoiceError.Failed("Grok Live setup failed.")
    }

    private fun checkStartup() {
        if (finished) throw CancellationException()
        if (startupFailed) throw LiveVoiceError.Failed("Grok Live setup failed.")
    }

    /** xAI must confirm the setup within [GrokLiveWire.SETUP_TIMEOUT_S]; until then the microphone sends nothing. */
    private fun watchSetup() {
        if (finished || startupFailed || (calls.ready && setupWritten)) return
        VoiceEvents.note("grok-live setup incomplete after ${GrokLiveWire.SETUP_TIMEOUT_S.toInt()} s: ${stages.summary(calls.ready)}, writes complete: $setupWritten")
        startupFailed = true
        onDropped?.invoke(GrokLiveWire.SETUP_TIMEOUT_REASON)
    }

    private val listener = object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) { main.post { if (socket === webSocket) received(text) } }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); main.post { if (socket === webSocket) lost("closed $code") } }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            main.post { if (socket === webSocket) lost(response?.let { "HTTP ${it.code}" } ?: t.javaClass.simpleName) }
        }
    }

    private fun lost(why: String) {
        if (finished) return
        VoiceEvents.note("grok-live socket dropped: $why")
        val waiter = openWaiter
        if (waiter != null) { openWaiter = null; if (waiter.isActive) waiter.resume(false); return }
        if (!startedDelivered) startupFailed = true
        onDropped?.invoke("connection_lost")
    }

    private fun received(raw: String) {
        if (finished || startupFailed) return
        val event = GrokServerEvent.parse(raw) ?: return
        stages.note(event, ms())?.let { VoiceEvents.note(it) }
        if (event == GrokServerEvent.SessionCreated) openWaiter?.let { openWaiter = null; if (it.isActive) it.resume(true) }
        if (event is GrokServerEvent.Error) {
            VoiceEvents.note("grok-live error ${event.code ?: "?"}")
            // Before the session is set up nothing works: carry on with the standard engine.
            if (!startedDelivered) { startupFailed = true; onDropped?.invoke(event.message); return }
        }
        perform(calls.receive(event, ms()))
    }

    private fun perform(actions: List<GrokAction>) {
        for (action in actions) when (action) {
            is GrokAction.Event -> if (action.event is LiveServerEvent.Started) { pendingStarted = action.event; deliverStartedIfReady() } else onEvent?.invoke(action.event)
            is GrokAction.Send -> send(action.raw)
            is GrokAction.Play -> {
                val a = audio ?: continue
                speakerLevel = a.play(action.pcm)
                lastPlaying = SystemClock.elapsedRealtime()
                setSpeaking(true)
                if (!levelsRunning) { levelsRunning = true; main.postDelayed(levels, 100) }
            }
            GrokAction.FlushPlayback -> {
                stages.flushes += 1
                val interrupted = speaking || calls.responseInFlight || audio?.isPlaying == true
                audio?.flush()
                if (interrupted) onEvent?.invoke(LiveServerEvent.BargeIn)
                speakerLevel = 0.0
                setSpeaking(false)
            }
        }
    }

    private fun deliverStartedIfReady() {
        if (finished || startupFailed || startedDelivered || !setupWritten || !audioStarted) return
        val event = pendingStarted ?: return
        pendingStarted = null
        startedDelivered = true
        onEvent?.invoke(event)
    }

    private fun heard(pcm: ByteArray, level: Double) {
        if (finished || muted) return
        onMicLevel?.invoke(level)
        if (!startedDelivered || !calls.ready) { stages.held += 1; return }
        if (stages.sent == 0) VoiceEvents.note("grok-live first microphone audio sent at ${ms()} ms")
        stages.sent += 1
        send(GrokLiveWire.append(pcm))
    }

    override fun send(event: String) {
        if (finished || startupFailed || !setupWritten) return
        socket?.send(event)
    }

    /** Mute stops the appends; xAI hears nothing until it is lifted. */
    override fun setMuted(muted: Boolean) { this.muted = muted }

    override fun speak(delegationId: String?, text: String) = perform(calls.speak(delegationId, text))
    override fun think(delegationId: String?, text: String) = perform(calls.think(delegationId, text))
    override fun instruct(text: String) = perform(calls.instruct(text))

    override suspend fun close() {
        if (finished) return
        VoiceEvents.note("grok-live summary: ${stages.summary(calls.ready)}")
        shutDown()
    }

    private fun shutDown() {
        if (finished) return
        finished = true
        VoiceEvents.note("grok-live transport stopped")
        openWaiter?.let { if (it.isActive) it.resume(false) }
        openWaiter = null
        main.removeCallbacks(levels)
        main.removeCallbacks(setupWatch)
        socket?.close(1000, null)
        socket = null
        audio?.stop()
        audio = null
        if (speaking) { speaking = false; onSpeaking?.invoke(false) }
    }

    private fun setSpeaking(on: Boolean) {
        if (on == speaking) return
        speaking = on
        onSpeaking?.invoke(on)
    }

    companion object {
        const val SPEAKING_HANGOVER_MS = 300L

        /** No cookies and no redirects: the secret in the subprotocol header goes to api.x.ai and nowhere else. */
        private val client: OkHttpClient by lazy {
            HttpBase.client.newBuilder().cookieJar(CookieJar.NO_COOKIES).followRedirects(false).followSslRedirects(false)
                .readTimeout(0, TimeUnit.SECONDS).pingInterval(20, TimeUnit.SECONDS).build()
        }
    }
}

/**
 * Grok Live's microphone and speaker: an [AudioRecord] (voice communication, echo cancelled) handing 40 ms PCM16
 * pieces to [heard], and an [AudioTrack] fed from a queue that a barge-in empties at once.
 */
internal class GrokLiveAudio(private val context: Context, private val heard: (ByteArray, Double) -> Unit) {
    private var record: AudioRecord? = null
    private var echo: AcousticEchoCanceler? = null
    private var noise: NoiseSuppressor? = null
    private var track: AudioTrack? = null
    private var reader: Thread? = null
    private var writer: Thread? = null
    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var running = false
    @Volatile private var generation = 0
    @Volatile private var framesWritten = 0L

    val isPlaying: Boolean get() {
        val t = track ?: return false
        return queue.isNotEmpty() || framesWritten - (t.playbackHeadPosition.toLong() and 0xffffffffL) > 0
    }

    @SuppressLint("MissingPermission") // Talk checks the permission before a live session starts.
    fun start() {
        val rate = GrokLiveWire.SAMPLE_RATE
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 9600))
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); throw IllegalStateException("The microphone couldn’t start.") }
        record = r
        if (AcousticEchoCanceler.isAvailable()) echo = runCatching { AcousticEchoCanceler.create(r.audioSessionId)?.apply { enabled = true } }.getOrNull()
        if (NoiseSuppressor.isAvailable()) noise = runCatching { NoiseSuppressor.create(r.audioSessionId)?.apply { enabled = true } }.getOrNull()
        val outMin = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(maxOf(outMin, 9600)).build()
        track = t
        running = true
        r.startRecording()
        t.play()
        reader = Thread({ readLoop(r) }, "grok-live-mic").apply { start() }
        writer = Thread({ writeLoop(t) }, "grok-live-voice").apply { start() }
    }

    private fun readLoop(r: AudioRecord) {
        val piece = ShortArray(GrokLiveWire.SAMPLE_RATE / 25) // 40 ms
        while (running) {
            val n = r.read(piece, 0, piece.size)
            if (n <= 0) { if (n < 0) break else continue }
            val bytes = ByteArray(n * 2)
            var sum = 0.0
            for (i in 0 until n) {
                val s = piece[i].toInt()
                bytes[i * 2] = (s and 0xff).toByte()
                bytes[i * 2 + 1] = ((s shr 8) and 0xff).toByte()
                val f = s / 32768.0
                sum += f * f
            }
            heard(bytes, TalkLevel.level(sqrt(sum / n)))
        }
    }

    private fun writeLoop(t: AudioTrack) {
        while (running) {
            val pcm = try { queue.poll(200, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { break } ?: continue
            val gen = generation
            var offset = 0
            // Small writes, so a flush between them stops the voice within a few milliseconds.
            while (offset < pcm.size && running && gen == generation) {
                val n = t.write(pcm, offset, minOf(960, pcm.size - offset))
                if (n <= 0) break
                offset += n
                framesWritten += n / 2
            }
        }
    }

    /** Queues the voice's audio; answers its level. */
    fun play(pcm: ByteArray): Double {
        queue.add(pcm)
        var sum = 0.0
        val count = pcm.size / 2
        for (i in 0 until count) {
            val s = ((pcm[i * 2 + 1].toInt() shl 8) or (pcm[i * 2].toInt() and 0xff)).toShort() / 32768.0
            sum += s * s
        }
        return if (count == 0) 0.0 else TalkLevel.level(sqrt(sum / count))
    }

    /** The person spoke over the voice: what is queued and what is buffered go. */
    fun flush() {
        generation += 1
        queue.clear()
        val t = track ?: return
        runCatching {
            t.pause()
            t.flush()
            framesWritten = t.playbackHeadPosition.toLong() and 0xffffffffL
            t.play()
        }
    }

    fun stop() {
        running = false
        generation += 1
        queue.clear()
        reader?.interrupt(); writer?.interrupt()
        runCatching { record?.stop() }
        runCatching { record?.release() }
        runCatching { echo?.release(); noise?.release() }
        runCatching { track?.pause(); track?.flush(); track?.release() }
        record = null; track = null; echo = null; noise = null; reader = null; writer = null
    }
}
