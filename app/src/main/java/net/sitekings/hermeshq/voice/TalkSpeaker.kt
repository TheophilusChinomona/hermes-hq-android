package net.sitekings.hermeshq.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.net.GatewayHttp
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/** Who a reply's speech is for (3x-talk §10.1). */
enum class SpeechOwner(val raw: String) { CONVERSATION("conversation"), READ_ALOUD("read-aloud"), REPLIES_ALOUD("replies-aloud"), DIAGNOSTICS("diagnostics") }

sealed class SpeechOutcome {
    object Done : SpeechOutcome()
    object Stopped : SpeechOutcome()
    data class Failed(val reason: String, val fatal: Boolean, val detail: String? = null) : SpeechOutcome()
}

/**
 * The reply's text on its way to the voice (§3.3, §3.4), ported from upstream `SpeechFeed`: the socket is given the
 * reply as it was written, a piece at a time (the gateway cleans each sentence); a reply already whole when first
 * asked for is cleaned whole. The clip fallback cuts sentences out of the written text and cleans each after cutting.
 */
class SpeechFeed {
    var raw = ""
        private set
    private var streamed = 0
    private var cut = 0
    private var uncut = ""
    var sentencesFlushed = false
        private set

    fun set(fullTextSoFar: String) { raw = fullTextSoFar }

    private fun count(s: String) = s.codePointCount(0, s.length)
    private fun suffix(fromCodePoints: Int): String = raw.substring(raw.offsetByCodePoints(0, fromCodePoints.coerceAtMost(count(raw))))

    fun nextStreamText(finished: Boolean): String? {
        val n = count(raw)
        if (n <= streamed) return null
        if (finished && streamed == 0) {
            streamed = n
            return SpeechText.sanitizeForSpeech(raw).ifEmpty { null }
        }
        val next = suffix(streamed)
        streamed = n
        return next
    }

    fun nextSentences(finished: Boolean): List<String> {
        if (sentencesFlushed) return emptyList()
        val n = count(raw)
        if (finished && cut == 0) {
            cut = n
            sentencesFlushed = true
            return SpeechText.cutSentences(SpeechText.sanitizeForSpeech(raw), flush = true).first
        }
        if (n > cut) { uncut += suffix(cut); cut = n }
        val (text, held) = SpeechText.withoutCodeBlocks(uncut)
        val made: List<String>
        if (held.isEmpty()) {
            val (sentences, rest) = SpeechText.cutSentences(text, flush = finished)
            made = sentences
            uncut = rest
        } else {
            made = SpeechText.cutSentences(text, flush = true).first
            uncut = if (finished) "" else held
        }
        if (finished) sentencesFlushed = true
        return made.map(SpeechText::sanitizeForSpeech).filter { it.isNotEmpty() }
    }
}

/** Whole sample frames out of PCM that arrives in pieces of any length. */
object PCMCarry {
    fun take(carry: ByteArray, adding: ByteArray, frameBytes: Int): Pair<ByteArray, ByteArray> {
        val all = carry + adding
        val whole = all.size - all.size % frameBytes
        return all.copyOfRange(0, whole) to all.copyOfRange(whole, all.size)
    }
}

/**
 * Streamed 16-bit PCM to the speaker. Writes happen on one background thread; [pending] is the seconds written and
 * not yet played. [level] follows what is being written (the Speaking visual).
 */
private class PcmOutput(private val voiceCall: Boolean) {
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "talk-speech").apply { isDaemon = true } }
    private var track: AudioTrack? = null
    private var rate = 24_000
    private var channels = 1
    private val framesWritten = AtomicLong(0)
    @Volatile var level = 0.0
        private set

    fun begin(sampleRate: Int, channels: Int) {
        stop()
        rate = sampleRate
        this.channels = channels
        val mask = if (channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val min = AudioTrack.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(if (voiceCall) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sampleRate).setChannelMask(mask).build())
            .setBufferSizeInBytes(maxOf(min * 2, sampleRate * channels * 2 / 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (t.state != AudioTrack.STATE_INITIALIZED) { t.release(); throw VoiceFailure("The speaker didn’t start.") }
        framesWritten.set(0)
        t.play()
        track = t
    }

    fun schedule(pcm: ByteArray) {
        val t = track ?: return
        var sum = 0.0
        var i = 0
        while (i + 1 < pcm.size) { val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort() / 32768.0; sum += s * s; i += 2 }
        level = TalkLevel.level(if (pcm.size >= 2) kotlin.math.sqrt(sum / (pcm.size / 2)) else 0.0)
        framesWritten.addAndGet((pcm.size / (2 * channels)).toLong())
        writer.execute { runCatching { t.write(pcm, 0, pcm.size) } }
    }

    val pending: Double get() {
        val t = track ?: return 0.0
        val played = runCatching { t.playbackHeadPosition.toLong() and 0xffffffffL }.getOrDefault(0L)
        return maxOf(0L, framesWritten.get() - played).toDouble() / rate
    }

    fun stop() {
        val t = track ?: return
        track = null
        level = 0.0
        runCatching { t.pause(); t.flush(); t.stop() }
        writer.execute { t.release() }
    }

    fun close() { stop(); writer.shutdown() }
}

/**
 * The phone's own voice (§7.7): Android's TextToSpeech, one sentence at a time, in the order given. Initialised on
 * first use; a phone with no engine fails the read.
 */
class PhoneVoice(private val context: Context) {
    private var tts: TextToSpeech? = null
    private var ready: CompletableDeferred<Boolean>? = null
    private val waiting = HashMap<String, CompletableDeferred<Boolean>>()

    suspend fun prepare(): Boolean {
        ready?.let { return it.await() }
        val d = CompletableDeferred<Boolean>()
        ready = d
        withContext(Dispatchers.Main) {
            tts = TextToSpeech(context.applicationContext) { status -> d.complete(status == TextToSpeech.SUCCESS) }.apply {
                setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { synchronized(waiting) { waiting.remove(utteranceId) }?.complete(true) }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { synchronized(waiting) { waiting.remove(utteranceId) }?.complete(false) }
                    override fun onError(utteranceId: String?, errorCode: Int) { synchronized(waiting) { waiting.remove(utteranceId) }?.complete(false) }
                    override fun onStop(utteranceId: String?, interrupted: Boolean) { synchronized(waiting) { waiting.remove(utteranceId) }?.complete(true) }
                })
            }
        }
        return d.await()
    }

    val voiceName: String get() = runCatching { tts?.voice?.name }.getOrNull() ?: "default"

    /** Queues one sentence; the deferred completes when it has been said (false: the engine failed). */
    fun say(sentence: String, voiceCall: Boolean): Deferred<Boolean> {
        val id = UUID.randomUUID().toString()
        val d = CompletableDeferred<Boolean>()
        synchronized(waiting) { waiting[id] = d }
        val t = tts ?: return d.also { it.complete(false) }
        t.setAudioAttributes(AudioAttributes.Builder()
            .setUsage(if (voiceCall) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        if (t.speak(sentence, TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) { synchronized(waiting) { waiting.remove(id) }; d.complete(false) }
        return d
    }

    fun stop() {
        runCatching { tts?.stop() }
        val all = synchronized(waiting) { waiting.values.toList().also { waiting.clear() } }
        all.forEach { it.complete(true) }
    }

    fun shutdown() { stop(); runCatching { tts?.shutdown() }; tts = null; ready = null }
}

/**
 * One reply on its way to the speaker (3x-talk §3.3, §3.4, §7.7), ported from upstream `StreamSpeechSession`: the
 * speech socket first; its fallback, a start that never comes, or a socket that won't open → one clip per sentence;
 * an error answer from the computer's voice, or 20 s with nothing heard after the reply is whole → the phone's voice
 * reads the rest. All of it runs on the main thread.
 */
class SpeechSession(
    private val context: Context,
    val messageId: String,
    private val profile: String?,
    private val http: GatewayHttp,
    val owner: SpeechOwner,
    private val phoneVoice: PhoneVoice,
    /** "phone" chosen in Settings: always the phone's voice. */
    private val phoneChosen: Boolean,
    private val onStarted: () -> Unit,
    private val onEnded: (SpeechOutcome) -> Unit,
    /** The phone's voice took over: `tell` → the chat shows the notice once. */
    private val onPhoneVoice: (tell: Boolean, reason: String) -> Unit = { _, _ -> },
    private val phoneVoiceAfterMs: Long = VoiceWire.PHONE_VOICE_AFTER_MS,
) {
    private enum class Mode { CONNECTING, STREAMING, DRAINING, CLIPS, PHONE, ENDED }
    private val scope: CoroutineScope = MainScope()
    private val output = PcmOutput(voiceCall = owner == SpeechOwner.CONVERSATION)
    private var mode = Mode.CONNECTING
    private val text = SpeechFeed()
    private var finished = false
    private var doneSent = false
    private var streamStarted = false
    var audible = false
        private set
    private var socket: WebSocket? = null
    private var doneAt: Long? = null
    private var finishedAt: Long? = null
    private var lastAudioAt = 0L
    private var channels = 1
    private var streamRate = 0
    private var carry = ByteArray(0)
    private var clipQueue = ArrayList<String>()
    private val asked = ArrayList<Pair<String, Deferred<VoiceGateway.SpeechClip>>>()
    private var clipPlayer: MediaPlayer? = null
    private var gatewaySeconds = 0.0
    private var skipBudget = 0
    private var gatewayFailure: VoiceFailure? = null
    private var work: Job? = null
    private var closeCode = 0
    private var usedPhone = false
    val key: String = "${http.account.key}|${profile.orEmpty()}"
    private val phoneAllowed get() = owner != SpeechOwner.DIAGNOSTICS

    val level: Double get() = if (audible) output.level else 0.0

    fun append(fullTextSoFar: String) { if (mode != Mode.ENDED) text.set(fullTextSoFar) }

    fun finish() {
        if (mode == Mode.ENDED) return
        finished = true
        if (finishedAt == null) finishedAt = SystemClock.elapsedRealtime()
        pump()
    }

    fun begin() {
        scope.launch { while (mode != Mode.ENDED) { delay(VoiceWire.FEED_INTERVAL_MS); pump() } }
        val remembered = phoneAllowed && PhoneVoiceFallback.active(key)
        if (phoneChosen && phoneAllowed || remembered) {
            mode = Mode.PHONE
            VoiceEvents.note(if (phoneChosen) "speech: the phone voice was chosen" else "speech: the computer voice failed lately, using the phone voice")
            work = scope.launch { runPhone(tell = remembered && !phoneChosen) }
        } else {
            work = scope.launch { run() }
        }
    }

    private suspend fun run() {
        val ws = try {
            VoiceGateway.speakSocket(http, profile, Listener())
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (mode != Mode.CONNECTING) return
            VoiceEvents.note("speech stream: unavailable, using clips")
            runClips()
            return
        }
        if (mode != Mode.CONNECTING) { ws.cancel(); return }
        socket = ws
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            scope.launch { if (mode == Mode.CONNECTING && socket === webSocket) { mode = Mode.STREAMING; pump() } }
        }
        override fun onMessage(webSocket: WebSocket, text: String) {
            scope.launch { if (mode == Mode.STREAMING && socket === webSocket) handle(VoiceWire.parse(text)) }
        }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            if (bytes.size > VoiceWire.MAX_MESSAGE) return
            val data = bytes.toByteArray()
            scope.launch { if (mode == Mode.STREAMING && socket === webSocket) audio(data) }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { closeCode = code; webSocket.close(1000, null) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { scope.launch { if (socket === webSocket) broke(code) } }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val code = response?.code ?: 0
            scope.launch { if (socket === webSocket || (socket == null && mode == Mode.CONNECTING)) { socket = webSocket; broke(code) } }
        }
    }

    private fun broke(code: Int) {
        if (mode != Mode.CONNECTING && mode != Mode.STREAMING) return
        socket = null
        if (code == 4401 || code == 4403) VoiceEvents.note("speech stream: ticket refused ($code)")
        if (streamStarted) {
            val whole = doneSent && code == 1000
            VoiceEvents.note("speech stream: closed early ($code)")
            val dropped = "The connection to your gateway dropped before the reply finished."
            if (whole && tookPhoneVoiceForSilence()) return
            if (!whole && phoneAllowed) takePhoneVoice(VoiceFailure(dropped, "stream closed $code"), remember = false, tell = false)
            else scope.launch { drain(if (whole) SpeechOutcome.Done else SpeechOutcome.Failed(dropped, false)) }
        } else {
            VoiceEvents.note("speech stream: unavailable, using clips")
            work = scope.launch { runClips() }
        }
    }

    private fun handle(frame: VoiceWire.ServerFrame) {
        when (frame) {
            is VoiceWire.ServerFrame.Start -> {
                if (streamStarted) return
                try { output.begin(frame.sampleRate, frame.channels) } catch (e: Exception) {
                    complete(SpeechOutcome.Failed("The speaker didn’t start.", false)); return
                }
                streamStarted = true
                streamRate = frame.sampleRate
                channels = frame.channels
                carry = ByteArray(0)
                lastAudioAt = SystemClock.elapsedRealtime()
            }
            VoiceWire.ServerFrame.End -> {
                closeSocket(false)
                if (tookPhoneVoiceForSilence()) return
                scope.launch { drain() }
            }
            VoiceWire.ServerFrame.Fallback -> {
                closeSocket(false)
                if (streamStarted && audible) scope.launch { drain() } else work = scope.launch { runClips() }
            }
            VoiceWire.ServerFrame.Unknown -> Unit
        }
    }

    private val hasWords: Boolean get() = SpeechText.sanitizeForSpeech(text.raw).isNotBlank()

    private fun tookPhoneVoiceForSilence(): Boolean {
        if (audible || !doneSent || !phoneAllowed || !hasWords) return false
        takePhoneVoice(VoiceFailure("The voice on your computer made no sound.", "stream ended with no audio"), remember = true, tell = true)
        return true
    }

    private fun audio(data: ByteArray) {
        if (!streamStarted || data.isEmpty()) return
        lastAudioAt = SystemClock.elapsedRealtime()
        val (whole, rest) = PCMCarry.take(carry, data, 2 * channels)
        carry = rest
        if (whole.isEmpty()) return
        if (streamRate > 0) gatewaySeconds += whole.size.toDouble() / (2.0 * channels * streamRate)
        output.schedule(whole)
        becomeAudible()
    }

    private fun becomeAudible() {
        if (audible || mode == Mode.ENDED) return
        audible = true
        VoiceEvents.note("speech: audible")
        onStarted()
    }

    private fun pump() {
        val now = SystemClock.elapsedRealtime()
        val fin = finishedAt
        if (!audible && phoneAllowed && fin != null && (mode == Mode.CONNECTING || mode == Mode.STREAMING || mode == Mode.CLIPS) && now - fin >= phoneVoiceAfterMs) {
            takePhoneVoice(VoiceFailure("The voice on your computer didn’t answer in time.", "no audio ${phoneVoiceAfterMs / 1000} s after the reply"), remember = false, tell = true)
            return
        }
        val ws = socket
        if (mode != Mode.STREAMING || ws == null) return
        text.nextStreamText(finished)?.let { ws.send(VoiceWire.textFrame(it)) }
        if (finished && !doneSent) { doneSent = true; doneAt = now; ws.send(VoiceWire.DONE_FRAME) }
        val done = doneAt
        if (!streamStarted && done != null && now - done >= VoiceWire.START_TIMEOUT_MS) {
            VoiceEvents.note("speech stream: no start after ${VoiceWire.START_TIMEOUT_MS / 1000} s, using clips")
            closeSocket(true)
            work = scope.launch { runClips() }
        } else if (streamStarted && doneSent && done != null && output.pending <= 0 && now - maxOf(lastAudioAt, done) >= VoiceWire.STALL_TIMEOUT_MS) {
            VoiceEvents.note("speech stream: no audio for ${VoiceWire.STALL_TIMEOUT_MS / 1000} s")
            closeSocket(true)
            if (!audible && phoneAllowed && hasWords) {
                takePhoneVoice(VoiceFailure("The voice on your computer didn’t answer in time.", "no audio after start"), remember = false, tell = true)
                return
            }
            complete(SpeechOutcome.Done)
        }
    }

    private fun closeSocket(stop: Boolean) {
        val ws = socket ?: return
        socket = null
        if (stop) ws.send(VoiceWire.STOP_FRAME)
        ws.close(1000, null)
    }

    private suspend fun drain(then: SpeechOutcome = SpeechOutcome.Done) {
        if (mode == Mode.ENDED) return
        mode = Mode.DRAINING
        var last = output.pending
        var stalledSince = SystemClock.elapsedRealtime()
        val deadline = stalledSince + (last * 1000).toLong() + 1000
        while (mode == Mode.DRAINING && output.pending > 0.01) {
            val now = SystemClock.elapsedRealtime()
            if (now >= deadline) break
            val p = output.pending
            if (p < last - 0.005) { last = p; stalledSince = now } else if (now - stalledSince >= 5000) break
            delay(40)
        }
        if (mode == Mode.DRAINING) complete(then)
    }

    // ---- Clips ----

    private fun nextSentence(): String? {
        clipQueue.addAll(text.nextSentences(finished))
        return if (clipQueue.isEmpty()) null else clipQueue.removeAt(0)
    }

    private suspend fun runClips() {
        if (mode == Mode.ENDED) return
        mode = Mode.CLIPS
        while (mode == Mode.CLIPS) {
            while (asked.size < 2) {
                val sentence = nextSentence() ?: break
                asked.add(sentence to scope.async(Dispatchers.IO) { VoiceGateway.speak(http, sentence, profile) })
            }
            val current = asked.firstOrNull()
            if (current == null) {
                if (finished && text.sentencesFlushed && clipQueue.isEmpty()) { complete(SpeechOutcome.Done); return }
                delay(50); continue
            }
            val clip = try { current.second.await() } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (mode != Mode.CLIPS) return
                clipFailed(VoiceWire.failure(e, "speak the reply"), remember = true)
                return
            }
            if (mode != Mode.CLIPS) return
            becomeAudible()
            val played = playClip(clip)
            if (mode != Mode.CLIPS) return
            if (played != null) { clipFailed(played, remember = played.detail == "unplayable"); return }
            asked.removeAt(0)
        }
    }

    /** Plays one clip to its end. Null when it played; else why not. */
    private suspend fun playClip(clip: VoiceGateway.SpeechClip): VoiceFailure? {
        val file = File(context.cacheDir, "talk/clip-${UUID.randomUUID()}.${VoiceWire.fileExtension(clip.mime)}")
        return try {
            withContext(Dispatchers.IO) { file.parentFile?.mkdirs(); file.writeBytes(clip.bytes) }
            suspendCancellableCoroutine { cont ->
                val p = MediaPlayer()
                clipPlayer = p
                cont.invokeOnCancellation { runCatching { p.release() } }
                try {
                    p.setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(if (owner == SpeechOwner.CONVERSATION) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    p.setDataSource(file.absolutePath)
                    p.setOnCompletionListener { it.release(); clipPlayer = null; if (cont.isActive) cont.resume(null) }
                    p.setOnErrorListener { mp, _, _ -> mp.release(); clipPlayer = null; if (cont.isActive) cont.resume(VoiceFailure(VoiceWire.unplayable(clip.mime), "unplayable")); true }
                    p.prepare()
                    p.start()
                } catch (e: Exception) {
                    runCatching { p.release() }
                    clipPlayer = null
                    if (cont.isActive) cont.resume(VoiceFailure(VoiceWire.unplayable(clip.mime), "unplayable"))
                }
            }
        } finally {
            file.delete()
        }
    }

    private fun clipFailed(failure: VoiceFailure, remember: Boolean) {
        if (phoneAllowed) takePhoneVoice(failure, remember, tell = true)
        else complete(SpeechOutcome.Failed(failure.reason, failure.detail == "unplayable", failure.detail))
    }

    // ---- The phone's voice (§7.7) ----

    private fun takePhoneVoice(failure: VoiceFailure, remember: Boolean, tell: Boolean) {
        if (mode == Mode.ENDED || mode == Mode.PHONE) return
        VoiceEvents.note("speech: the phone voice takes over: ${failure.reason}")
        gatewayFailure = failure
        if (remember) PhoneVoiceFallback.remember(key)
        closeSocket(true)
        clipQueue = ArrayList(asked.map { it.first } + clipQueue)
        asked.forEach { it.second.cancel() }
        asked.clear()
        if (streamStarted && gatewaySeconds > 0) skipBudget = (gatewaySeconds * 13.0).toInt()
        val previous = work
        mode = Mode.PHONE
        work = scope.launch { runPhone(tell) }
        previous?.cancel()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun runPhone(tell: Boolean) {
        if (mode != Mode.PHONE) return
        usedPhone = true
        onPhoneVoice(tell && PhoneVoiceFallback.tell(key), gatewayFailure?.reason.orEmpty())
        // What the computer already sent plays out first.
        var last = output.pending
        var since = SystemClock.elapsedRealtime()
        while (mode == Mode.PHONE && output.pending > 0.01) {
            val p = output.pending
            if (p < last - 0.005) { last = p; since = SystemClock.elapsedRealtime() } else if (SystemClock.elapsedRealtime() - since >= 5000) break
            delay(40)
        }
        if (!phoneVoice.prepare()) {
            complete(SpeechOutcome.Failed(gatewayFailure?.reason ?: "This phone has no voice to read with.", gatewayFailure?.detail == "unplayable"))
            return
        }
        var announced = false
        val said = ArrayList<Deferred<Boolean>>()
        while (mode == Mode.PHONE) {
            val sentence = nextSentence()
            if (sentence == null) {
                if (finished && text.sentencesFlushed && clipQueue.isEmpty()) {
                    val ok = said.all { it.await() }
                    if (mode != Mode.PHONE) return
                    complete(if (ok) SpeechOutcome.Done else SpeechOutcome.Failed(gatewayFailure?.reason ?: "The phone’s voice couldn’t read this reply.", gatewayFailure?.detail == "unplayable"))
                    return
                }
                delay(50); continue
            }
            if (skipBudget > 0) {
                if (sentence.length <= skipBudget) { skipBudget -= sentence.length + 1; continue }
                skipBudget = 0
            }
            if (!announced) { announced = true; VoiceEvents.note("speech: reading with the phone voice (${phoneVoice.voiceName})") }
            said.add(phoneVoice.say(sentence, owner == SpeechOwner.CONVERSATION))
            becomeAudible()
            // Never far ahead of the voice: Stop and barge-in stay cheap.
            while (mode == Mode.PHONE && said.count { !it.isCompleted } > 1) delay(50)
            if (said.any { it.isCompleted && !it.getCompleted() }) {
                complete(SpeechOutcome.Failed(gatewayFailure?.reason ?: "The phone’s voice couldn’t read this reply.", gatewayFailure?.detail == "unplayable"))
                return
            }
        }
    }

    /** True while the reply's audio is playing (barge-in uses the higher trigger then). */
    val isPlaying: Boolean get() = audible && mode != Mode.ENDED

    fun stop() {
        if (mode == Mode.ENDED) return
        closeSocket(true)
        complete(SpeechOutcome.Stopped)
    }

    private fun complete(outcome: SpeechOutcome) {
        if (mode == Mode.ENDED) return
        mode = Mode.ENDED
        carry = ByteArray(0)
        closeSocket(false)
        output.close()
        clipPlayer?.let { runCatching { it.stop() }; it.release() }
        clipPlayer = null
        if (usedPhone) phoneVoice.stop()
        asked.forEach { it.second.cancel() }
        asked.clear()
        when (outcome) {
            SpeechOutcome.Done -> VoiceEvents.note("speech: finished")
            SpeechOutcome.Stopped -> VoiceEvents.note("speech: stopped")
            is SpeechOutcome.Failed -> VoiceEvents.note("speech: failed: ${outcome.reason}")
        }
        onEnded(outcome)
        scope.cancel()
    }
}
