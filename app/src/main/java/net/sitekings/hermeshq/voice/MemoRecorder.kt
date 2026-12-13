package net.sitekings.hermeshq.voice

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import kotlin.math.log10

/**
 * One AAC take (1x-voice §3.3; 3x-talk §8 dictation): mono, 24 kHz, 48 kbps, in an .m4a. Levels at 15 Hz, a level per
 * 100 ms kept for the memo's peaks, the length limit enforced here. Main thread only. The audio never leaves the
 * file; nothing here logs what was said.
 */
class MemoRecorder(private val context: Context, private val owner: VoiceAudio.Owner = VoiceAudio.Owner.MEMO_RECORDING) {
    class Take(val file: File, val seconds: Double, val peaks: List<Double>)

    private val main = Handler(Looper.getMainLooper())
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var startedAt = 0L
    private var limitSeconds = 600.0
    private val levels = ArrayList<Double>()
    private var lastBucket = 0L
    private var bucketMax = 0.0

    /** 15 Hz: the current level (0…1) and the seconds recorded. */
    var onLevel: ((Double, Double) -> Unit)? = null
    /** The length limit stopped the take (it is kept: the caller decides send, review or cancel). */
    var onLimit: ((Take?) -> Unit)? = null
    /** The system took the microphone (a call, another app): the take is stopped and handed over. */
    var onInterrupted: ((MemoStopReason, Take?) -> Unit)? = null

    val isRecording: Boolean get() = recorder != null
    val elapsed: Double get() = if (recorder == null) 0.0 else (SystemClock.elapsedRealtime() - startedAt) / 1000.0
    var level = 0.0
        private set
    /** The levels so far, one per 100 ms (the live waveform starts from them). */
    val history: List<Double> get() = levels.toList()

    /** Starts recording into [into]. Throws [MemoBeginError]. */
    fun start(into: File, limit: Double) {
        if (recorder != null) throw MemoBeginError.Busy
        if (!VoiceAudio.micAllowed(context)) throw MemoBeginError.PermissionDenied
        if (limit < MemoPolicy.MINIMUM_LIMIT && owner == VoiceAudio.Owner.MEMO_RECORDING) throw MemoBeginError.TooSmall
        if (!VoiceAudio.acquire(owner) { forGood -> if (forGood) interrupt(MemoStopReason.INTERRUPTED) }) throw MemoBeginError.Busy
        into.parentFile?.mkdirs()
        into.delete()
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(24_000)
            r.setAudioEncodingBitRate(48_000)
            r.setMaxDuration((limit * 1000).toInt())
            r.setOutputFile(into.absolutePath)
            r.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) main.post { onLimit?.invoke(finish()) }
            }
            r.setOnErrorListener { _, _, _ -> main.post { interrupt(MemoStopReason.ERROR) } }
            r.prepare()
            r.start()
        } catch (e: Exception) {
            runCatching { r.release() }
            VoiceAudio.release(owner)
            into.delete()
            throw MemoBeginError.StartFailed(e.message ?: e.javaClass.simpleName)
        }
        recorder = r
        file = into
        limitSeconds = limit
        startedAt = SystemClock.elapsedRealtime()
        levels.clear()
        lastBucket = 0L
        bucketMax = 0.0
        if (owner == VoiceAudio.Owner.MEMO_RECORDING) VoiceAudio.keepAwake.hold("memo")
        if (owner == VoiceAudio.Owner.DICTATION) VoiceAudio.keepAwake.hold("dictation")
        VoiceEvents.note("${owner.words} take began")
        main.post(meter)
    }

    private val meter = object : Runnable {
        override fun run() {
            val r = recorder ?: return
            val amplitude = runCatching { r.maxAmplitude }.getOrDefault(0)
            val db = if (amplitude <= 0) -160.0 else 20 * log10(amplitude / 32767.0)
            level = MemoPolicy.level(db)
            val ms = SystemClock.elapsedRealtime() - startedAt
            bucketMax = maxOf(bucketMax, level)
            while (lastBucket + 100 <= ms) { levels.add(bucketMax); bucketMax = level; lastBucket += 100 }
            onLevel?.invoke(level, ms / 1000.0)
            main.postDelayed(this, 66)
        }
    }

    /** Stops and keeps the file. Null when nothing usable was recorded. */
    fun finish(): Take? {
        val r = recorder ?: return null
        val f = file
        val seconds = elapsed
        recorder = null
        main.removeCallbacks(meter)
        val ok = runCatching { r.stop() }.isSuccess
        runCatching { r.release() }
        endHolds()
        VoiceEvents.note("${owner.words} take ended ${(seconds * 1000).toLong()} ms")
        if (!ok || f == null || !f.exists() || f.length() == 0L) { f?.delete(); return null }
        return Take(f, MemoPolicy.twoDecimals(seconds), MemoPolicy.peaks(levels))
    }

    /** Stops and throws the audio away. */
    fun cancel() {
        val f = file
        if (recorder != null) finish()
        f?.delete()
        file = null
    }

    private fun interrupt(reason: MemoStopReason) {
        if (recorder == null) return
        val take = finish()
        onInterrupted?.invoke(reason, take)
    }

    private fun endHolds() {
        VoiceAudio.release(owner)
        if (owner == VoiceAudio.Owner.MEMO_RECORDING) VoiceAudio.keepAwake.release("memo")
        if (owner == VoiceAudio.Owner.DICTATION) VoiceAudio.keepAwake.release("dictation")
    }
}
