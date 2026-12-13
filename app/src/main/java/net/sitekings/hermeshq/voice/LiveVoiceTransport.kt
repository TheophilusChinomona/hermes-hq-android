package net.sitekings.hermeshq.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// The live voice's own audio and connection (docs/spec/3x-gpt-live.md §3.3; upstream HermesKit/Voice/LiveVoiceSession.swift).
// The transport owns the microphone and the speaker while it runs; Talk feeds the loop what it reports and performs the
// loop's effects through it. Main thread only: every callback is handed to the main looper.

/** Why a live session could not start. */
sealed class LiveVoiceError(message: String) : Exception(message) {
    data object Denied : LiveVoiceError("Microphone permission denied")
    data object NoMicrophone : LiveVoiceError("No microphone")
    /** The gateway or the vendor refused the session: the gateway's own words. */
    class Refused(val status: Int, val detail: String) : LiveVoiceError(detail)
    class Failed(val reason: String) : LiveVoiceError(reason)
}

interface LiveVoiceTransport {
    var onEvent: ((LiveServerEvent) -> Unit)?
    /** The transport went away without `session.closed` (the network, the peer). */
    var onDropped: ((String) -> Unit)?
    /** The microphone's level, about five a second, 0…1. */
    var onMicLevel: ((Double) -> Unit)?
    /** The voice's audio started or stopped. */
    var onSpeaking: ((Boolean) -> Unit)?
    /** The voice's level, 0…1 (the bars while it speaks). */
    val speakerLevel: Double

    /** The microphone, the audio route, the connection; [history] is the chat's seed, asked for when it is needed. */
    suspend fun start(history: suspend () -> JsonArray)
    fun send(event: String)
    fun setMuted(muted: Boolean)
    /** Asks for `session.closed`, waits for it (at most [LiveVoiceWire.CLOSE_TIMEOUT_S]), then lets everything go. */
    suspend fun close()

    // [grok-live] What the loop asks the voice to say, note or do. GPT-Live's defaults send its own events; Grok's
    // transport answers its `ask_agent` calls instead.
    fun speak(delegationId: String?, text: String) { LiveVoiceWire.commentary(delegationId, text).forEach(::send) }
    fun think(delegationId: String?, text: String) { LiveVoiceWire.thinking(delegationId, text)?.let(::send) }
    fun instruct(text: String) { LiveVoiceWire.instructions(text)?.let(::send) }
}

/**
 * GPT-Live over WebRTC: a microphone track ("hq-mic" in stream "hq-voice") and the "oai-events" data channel, the offer
 * traded for OpenAI's answer through the gateway ([exchange]), the voice played by WebRTC itself. The SDP and its
 * answer are never logged.
 */
class WebRtcLiveVoice(
    private val context: Context,
    private val exchange: suspend (sdp: String, history: JsonArray) -> String,
) : LiveVoiceTransport {
    override var onEvent: ((LiveServerEvent) -> Unit)? = null
    override var onDropped: ((String) -> Unit)? = null
    override var onMicLevel: ((Double) -> Unit)? = null
    override var onSpeaking: ((Boolean) -> Unit)? = null
    override var speakerLevel = 0.0
        private set

    private val main = Handler(Looper.getMainLooper())
    private var peer: PeerConnection? = null
    private var channel: DataChannel? = null
    private var track: AudioTrack? = null
    private var source: org.webrtc.AudioSource? = null
    private var finished = false
    private var closing = false
    private var sawClosed = false
    private var confirmWaiter: CancellableContinuation<Unit>? = null
    private var speaking = false
    private var lastLoud = 0L
    private var gathered: CancellableContinuation<String>? = null
    private var gatherHow: String? = null
    private var candidates = 0

    private val stats = object : Runnable {
        override fun run() {
            if (finished) return
            pollStats()
            main.postDelayed(this, 200)
        }
    }

    override suspend fun start(history: suspend () -> JsonArray) {
        VoiceEvents.note("gpt-live transport starting")
        if (!VoiceAudio.micAllowed(context)) { VoiceEvents.note("gpt-live start refused: microphone permission denied"); throw LiveVoiceError.Denied }
        if (!hasMicrophone(context)) { VoiceEvents.note("gpt-live start refused: no microphone"); throw LiveVoiceError.NoMicrophone }
        try {
            connect(history())
            VoiceEvents.note("gpt-live transport connected")
        } catch (e: Throwable) {
            if (e !is CancellationException) VoiceEvents.note("gpt-live connect failed: ${e.javaClass.simpleName}")
            tearDown()
            throw e
        }
    }

    private suspend fun connect(seed: JsonArray) {
        if (finished) throw CancellationException()
        val factory = WebRtc.factory(context)
        val config = PeerConnection.RTCConfiguration(emptyList()).apply { sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN }
        val pc = factory.createPeerConnection(config, observer) ?: throw LiveVoiceError.Failed("WebRTC could not make a connection.")
        peer = pc
        val src = factory.createAudioSource(MediaConstraints())
        source = src
        val mic = factory.createAudioTrack("hq-mic", src)
        track = mic
        pc.addTrack(mic, listOf("hq-voice"))
        // The data channel is made before the offer so its m-line is negotiated.
        val dc = pc.createDataChannel("oai-events", DataChannel.Init()) ?: throw LiveVoiceError.Failed("WebRTC could not open the event channel.")
        dc.registerObserver(channelObserver(dc))
        channel = dc

        val began = SystemClock.elapsedRealtime()
        val offer = makeOffer(pc)
        val offered = SystemClock.elapsedRealtime() - began
        val how = gatherIce(pc)
        val gatheredMs = SystemClock.elapsedRealtime() - began
        if (finished) throw CancellationException()
        val local = pc.localDescription?.description ?: offer
        val answer = exchange(local, seed)
        val exchangedMs = SystemClock.elapsedRealtime() - began
        if (finished) throw CancellationException()
        setAnswer(pc, answer)
        VoiceEvents.note("gpt-live start steps: offer $offered ms, routes ${gatheredMs - offered} ms ($how, $candidates found), " +
            "session ${exchangedMs - gatheredMs} ms, answer ${SystemClock.elapsedRealtime() - began - exchangedMs} ms")
        main.postDelayed(stats, 200)
    }

    private suspend fun makeOffer(pc: PeerConnection): String = suspendCancellableCoroutine { cont ->
        val constraints = MediaConstraints().apply { mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true")) }
        pc.createOffer(object : SdpAdapter() {
            override fun onCreateSuccess(description: SessionDescription) {
                pc.setLocalDescription(object : SdpAdapter() {
                    override fun onSetSuccess() { if (cont.isActive) cont.resume(description.description) }
                    override fun onSetFailure(error: String?) { if (cont.isActive) cont.resumeWithException(LiveVoiceError.Failed(error ?: "No offer.")) }
                }, description)
            }
            override fun onCreateFailure(error: String?) { if (cont.isActive) cont.resumeWithException(LiveVoiceError.Failed(error ?: "No offer.")) }
        }, constraints)
    }

    private suspend fun setAnswer(pc: PeerConnection, sdp: String): Unit = suspendCancellableCoroutine { cont ->
        pc.setRemoteDescription(object : SdpAdapter() {
            override fun onSetSuccess() { if (cont.isActive) cont.resume(Unit) }
            override fun onSetFailure(error: String?) { if (cont.isActive) cont.resumeWithException(LiveVoiceError.Failed(error ?: "The answer was refused.")) }
        }, SessionDescription(SessionDescription.Type.ANSWER, sdp))
    }

    /**
     * Waits for ICE gathering to complete, [LiveVoiceWire.ICE_GRACE_AFTER_FIRST_S] after the first candidate, or at most
     * [LiveVoiceWire.ICE_GATHER_TIMEOUT_S]: OpenAI answers with the candidates it has.
     */
    private suspend fun gatherIce(pc: PeerConnection): String {
        if (pc.iceGatheringState() == PeerConnection.IceGatheringState.COMPLETE) return "complete"
        gatherHow?.let { return it }
        return withTimeoutOrNull((LiveVoiceWire.ICE_GATHER_TIMEOUT_S * 1000).toLong()) {
            suspendCancellableCoroutine<String> { cont -> gathered = cont }
        }.also { gathered = null } ?: "capped"
    }

    private fun finishGathering(how: String) = main.post {
        if (gatherHow != null) return@post
        gatherHow = how
        gathered?.let { if (it.isActive) it.resume(how) }
        gathered = null
    }

    private val observer = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            if (state == PeerConnection.IceConnectionState.FAILED || state == PeerConnection.IceConnectionState.DISCONNECTED) dropped("connection_lost")
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
            if (state == PeerConnection.IceGatheringState.COMPLETE) finishGathering("complete")
        }
        override fun onIceCandidate(candidate: IceCandidate?) {
            main.post {
                candidates += 1
                if (candidates == 1) main.postDelayed({ finishGathering("first route + grace") }, (LiveVoiceWire.ICE_GRACE_AFTER_FIRST_S * 1000).toLong())
            }
        }
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream?) = Unit
        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onDataChannel(channel: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) = Unit
    }

    private fun channelObserver(dc: DataChannel) = object : DataChannel.Observer {
        override fun onBufferedAmountChange(previous: Long) = Unit
        override fun onStateChange() { if (dc.state() == DataChannel.State.CLOSED) dropped("connection_lost") }
        override fun onMessage(buffer: DataChannel.Buffer) {
            if (buffer.binary) return
            val bytes = ByteArray(buffer.data.remaining()).also { buffer.data.get(it) }
            val text = String(bytes, Charsets.UTF_8)
            main.post { received(text) }
        }
    }

    private fun received(raw: String) {
        if (finished) return
        val event = LiveServerEvent.parse(raw) ?: return
        if (event is LiveServerEvent.Closed) { sawClosed = true; wakeConfirm() }
        onEvent?.invoke(event)
    }

    private fun dropped(why: String) = main.post {
        if (finished || sawClosed) return@post
        if (closing) { wakeConfirm(); return@post }
        VoiceEvents.note("gpt-live transport dropped: $why")
        onDropped?.invoke(why)
    }

    override fun send(event: String) {
        val dc = channel ?: return
        if (finished || dc.state() != DataChannel.State.OPEN) return
        dc.send(DataChannel.Buffer(ByteBuffer.wrap(event.toByteArray(Charsets.UTF_8)), false))
    }

    override fun setMuted(muted: Boolean) {
        track?.setEnabled(!muted)
        send(LiveVoiceWire.mute(muted))
    }

    private fun wakeConfirm() {
        confirmWaiter?.let { if (it.isActive) it.resume(Unit) }
        confirmWaiter = null
    }

    override suspend fun close() {
        if (finished || closing) return
        closing = true
        if (channel?.state() == DataChannel.State.OPEN && !sawClosed) {
            send(LiveVoiceWire.CLOSE)
            withTimeoutOrNull((LiveVoiceWire.CLOSE_TIMEOUT_S * 1000).toLong()) {
                suspendCancellableCoroutine<Unit> { confirmWaiter = it }
            }
            confirmWaiter = null
            VoiceEvents.note("gpt-live close: ${if (sawClosed) "the gateway confirmed" else "ended waiting, closing anyway"}")
        }
        tearDown()
    }

    private fun tearDown() {
        if (finished) return
        VoiceEvents.note("gpt-live transport stopped")
        finished = true
        closing = false
        wakeConfirm()
        main.removeCallbacks(stats)
        gathered?.let { if (it.isActive) it.resume("closed") }
        gathered = null
        runCatching { track?.setEnabled(false) }
        runCatching { channel?.unregisterObserver(); channel?.close(); channel?.dispose() }
        runCatching { peer?.close(); peer?.dispose() }
        runCatching { source?.dispose() }
        channel = null; peer = null; track = null; source = null
        if (speaking) { speaking = false; onSpeaking?.invoke(false) }
    }

    private fun pollStats() {
        val pc = peer ?: return
        pc.getStats { report ->
            var mic = 0.0
            var voice = 0.0
            for (s in report.statsMap.values) {
                if (s.members["kind"] != "audio") continue
                val level = (s.members["audioLevel"] as? Number)?.toDouble() ?: 0.0
                if (s.type == "media-source") mic = level else if (s.type == "inbound-rtp") voice = level
            }
            main.post { levels(mic, voice) }
        }
    }

    private fun levels(mic: Double, voice: Double) {
        if (finished) return
        // WebRTC's `audioLevel` is linear (1 = full scale): put on the meter's scale the bars and the silence clock read.
        onMicLevel?.invoke(TalkLevel.level(mic))
        speakerLevel = TalkLevel.level(voice)
        val now = SystemClock.elapsedRealtime()
        if (voice > SPEAKING_LEVEL) lastLoud = now
        val on = now - lastLoud < SPEAKING_HANGOVER_MS
        if (on != speaking) { speaking = on; onSpeaking?.invoke(on) }
    }

    companion object {
        /** The voice counts as speaking while its raw `audioLevel` is above this, and for [SPEAKING_HANGOVER_MS] after. */
        const val SPEAKING_LEVEL = 0.01
        const val SPEAKING_HANGOVER_MS = 400L
    }
}

/** One WebRTC factory for the app, made on first use (it starts WebRTC's threads and its audio module). */
private object WebRtc {
    private var factory: PeerConnectionFactory? = null

    @Synchronized
    fun factory(context: Context): PeerConnectionFactory = factory ?: run {
        val app = context.applicationContext
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions())
        val audio = JavaAudioDeviceModule.builder(app)
            .setAudioSource(android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .setAudioAttributes(android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .createAudioDeviceModule()
        PeerConnectionFactory.builder().setAudioDeviceModule(audio).createPeerConnectionFactory().also { factory = it }
    }
}

private open class SdpAdapter : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription) = Unit
    override fun onSetSuccess() = Unit
    override fun onCreateFailure(error: String?) = Unit
    override fun onSetFailure(error: String?) = Unit
}

/** Whether the phone has any microphone to record from. */
internal fun hasMicrophone(context: Context): Boolean {
    val am = VoiceAudio.audioManager(context) ?: return true
    return am.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS).isNotEmpty()
}

/** Tests: a scripted live session. [script] is played on start; everything sent is kept in [sent]. */
class FixtureLiveVoice(
    private val script: List<String> = listOf("""{"type":"session.started","session":{"id":"sess_fixture"}}"""),
    private val failWith: LiveVoiceError? = null,
) : LiveVoiceTransport {
    override var onEvent: ((LiveServerEvent) -> Unit)? = null
    override var onDropped: ((String) -> Unit)? = null
    override var onMicLevel: ((Double) -> Unit)? = null
    override var onSpeaking: ((Boolean) -> Unit)? = null
    override var speakerLevel = 0.0
    val sent = ArrayList<String>()
    var seeded: JsonArray? = null
    var closed = false
        private set
    var muted = false
        private set

    override suspend fun start(history: suspend () -> JsonArray) {
        failWith?.let { throw it }
        seeded = history()
        script.forEach { raw -> LiveServerEvent.parse(raw)?.let { onEvent?.invoke(it) } }
    }

    override fun send(event: String) { sent += event }
    override fun setMuted(muted: Boolean) { this.muted = muted; send(LiveVoiceWire.mute(muted)) }
    override suspend fun close() { if (!closed) { send(LiveVoiceWire.CLOSE); closed = true } }
}
