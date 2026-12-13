package net.sitekings.hermeshq.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

/**
 * The conversation's microphone (3x-talk §4.3): 16 kHz mono 16-bit from the voice-communication source (the platform's
 * echo canceller on when the phone has one). A take is a WAV in `cache/talk/`; a 1 s pre-roll is kept always so a
 * barge-in utterance starts from its first syllable. Levels ~30 Hz. Callbacks arrive on the main thread. Files are
 * deleted by their owner once transcribed or cancelled; nothing here logs audio.
 */
class TalkCapture(context: Context) {
    private val dir = File(context.cacheDir, "talk").apply { mkdirs() }
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    var onLevel: ((Double) -> Unit)? = null
    var onTakeEnded: ((file: File, heardSpeech: Boolean, meterFailed: Boolean, ms: Int) -> Unit)? = null
    var onBargeSpeech: (() -> Unit)? = null
    var onBargeUtterance: ((File?) -> Unit)? = null
    var onFailed: ((String) -> Unit)? = null

    private var record: AudioRecord? = null
    private var echo: AcousticEchoCanceler? = null
    private var noise: NoiseSuppressor? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    private class Writer(val file: File) {
        val out = RandomAccessFile(file, "rw").apply { setLength(0); write(ByteArray(44)) }
        var bytes = 0
        private val buf = ByteArray(8192)
        fun write(samples: ShortArray, count: Int) {
            var i = 0
            while (i < count) {
                val n = minOf(count - i, buf.size / 2)
                for (k in 0 until n) {
                    val s = samples[i + k].toInt()
                    buf[2 * k] = (s and 0xff).toByte(); buf[2 * k + 1] = (s shr 8 and 0xff).toByte()
                }
                out.write(buf, 0, n * 2)
                bytes += n * 2
                i += n
            }
        }
        fun close(): File { out.seek(0); out.write(TalkWave.header(bytes)); out.close(); return file }
        fun drop() { runCatching { out.close() }; file.delete() }
    }

    // Take state (under `lock`).
    private var take: Writer? = null
    private var endpoint: TakeEndpoint? = null
    private var takeMs = 0.0
    private var takeLevelSeen = false
    private var forced = false
    private val preRoll = PreRoll()
    private var barge: BargeMonitor? = null
    private var bargeWriter: Writer? = null
    private var isPlaying: () -> Boolean = { false }

    /** Echo cancellation: on, off, or unavailable on this phone (Voice Diagnostics). */
    val echoCancellation: String get() = when {
        echo?.enabled == true -> "on"
        AcousticEchoCanceler.isAvailable() -> "off"
        else -> "unavailable"
    }

    /** Opens the microphone. Throws with words for the notice when it can't. */
    @SuppressLint("MissingPermission")
    fun prepare() {
        if (running) return
        val min = AudioRecord.getMinBufferSize(TalkWave.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw VoiceFailure("Couldn’t start the microphone.", "AudioRecord buffer $min")
        val r = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, TalkWave.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192))
        } catch (e: SecurityException) {
            throw VoiceFailure("HQ can’t use the microphone. Allow Microphone for HQ in Android Settings.")
        }
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); throw VoiceFailure("Couldn’t start the microphone.", "AudioRecord not initialized") }
        if (AcousticEchoCanceler.isAvailable()) echo = runCatching { AcousticEchoCanceler.create(r.audioSessionId)?.apply { enabled = true } }.getOrNull()
        if (NoiseSuppressor.isAvailable()) noise = runCatching { NoiseSuppressor.create(r.audioSessionId)?.apply { enabled = true } }.getOrNull()
        try { r.startRecording() } catch (e: Exception) { r.release(); throw VoiceFailure("Couldn’t start the microphone.", e.javaClass.simpleName) }
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); throw VoiceFailure("The microphone is in use by another app.") }
        record = r
        running = true
        VoiceEvents.note("engine started (echo cancellation ${echoCancellation})")
        thread = Thread({ loop(r) }, "talk-capture").apply { isDaemon = true; start() }
    }

    private fun loop(r: AudioRecord) {
        val frame = ShortArray(512) // 32 ms
        while (running) {
            val n = r.read(frame, 0, frame.size)
            if (n < 0) {
                if (running) main.post { onFailed?.invoke("The microphone stopped (error $n).") }
                break
            }
            if (n == 0) continue
            val level = TalkLevel.level(TalkLevel.rms(frame, n))
            val ms = n * 1000.0 / TalkWave.SAMPLE_RATE
            val now = android.os.SystemClock.elapsedRealtime().toDouble()
            var ended: Triple<File, Boolean, Pair<Boolean, Int>>? = null
            var bargeEvent: BargeMonitor.Event? = null
            var utterance: File? = null
            synchronized(lock) {
                preRoll.append(frame, n)
                take?.let { w ->
                    w.write(frame, n)
                    takeMs += ms
                    if (level > 0) takeLevelSeen = true
                    val verdict = endpoint?.feed(level, ms)
                    if (verdict != null || forced) {
                        val heard = (endpoint?.heardSpeech == true) && verdict != TakeEndpoint.Verdict.IDLE
                        ended = Triple(w.close(), heard, (!takeLevelSeen) to takeMs.toInt())
                        take = null; endpoint = null; forced = false
                    }
                }
                barge?.let { b ->
                    val e = b.feed(level, now, isPlaying())
                    bargeWriter?.write(frame, n)
                    if (e == BargeMonitor.Event.SPEECH) {
                        bargeWriter = Writer(newFile()).also { val kept = preRoll.take(); it.write(kept, kept.size) }
                        bargeEvent = e
                    } else if (e == BargeMonitor.Event.UTTERANCE_ENDED) {
                        utterance = bargeWriter?.close()
                        bargeWriter = null
                        barge = null
                        bargeEvent = e
                    }
                }
            }
            ended?.let { (file, heard, rest) -> main.post { onTakeEnded?.invoke(file, heard, rest.first, rest.second) } }
            when (bargeEvent) {
                BargeMonitor.Event.SPEECH -> main.post { onBargeSpeech?.invoke() }
                BargeMonitor.Event.UTTERANCE_ENDED -> { val f = utterance; main.post { onBargeUtterance?.invoke(f) } }
                null -> Unit
            }
            main.post { onLevel?.invoke(level) }
        }
    }

    private fun newFile() = File(dir, "${UUID.randomUUID()}.wav")

    fun beginTake(silenceMs: Int) = synchronized(lock) {
        take?.drop()
        take = Writer(newFile())
        endpoint = TakeEndpoint(silenceMs.toDouble())
        takeMs = 0.0
        takeLevelSeen = false
        forced = false
    }

    /** Send Now: ends the take (or the barge-in utterance) at once. */
    fun finishTake() = synchronized(lock) {
        if (take != null) forced = true
        else bargeWriter?.let { w ->
            val f = w.close()
            bargeWriter = null
            barge = null
            main.post { onBargeUtterance?.invoke(f) }
        }
    }

    fun cancelTake() = synchronized(lock) {
        take?.drop(); take = null; endpoint = null
        bargeWriter?.drop(); bargeWriter = null
    }

    fun armBarge(isPlaying: () -> Boolean, multiplier: Double?, silenceMs: Int) = synchronized(lock) {
        this.isPlaying = isPlaying
        barge = BargeMonitor(multiplier, silenceMs.toDouble())
    }

    fun disarmBarge() = synchronized(lock) {
        barge = null
        bargeWriter?.drop(); bargeWriter = null
    }

    fun shutDown() {
        running = false
        cancelTake()
        disarmBarge()
        record?.let { r -> runCatching { r.stop() }; r.release() }
        record = null
        echo?.release(); echo = null
        noise?.release(); noise = null
        thread?.join(500)
        thread = null
        VoiceEvents.note("engine stopped")
    }

    companion object {
        /** Takes left behind by a crash are emptied at launch. */
        fun clean(context: Context) { File(context.cacheDir, "talk").listFiles()?.forEach { it.delete() } }
    }
}
