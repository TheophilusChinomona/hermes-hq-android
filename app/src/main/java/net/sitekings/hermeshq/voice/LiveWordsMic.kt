package net.sitekings.hermeshq.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build

/**
 * The second tap on the microphone while a memo or a dictation records (upstream `LiveWordsMic`): 16 kHz mono 16-bit
 * samples for the take's listener, ~100 ms at a time, while the AAC recorder keeps writing its file untouched. Two
 * captures in one app need Android 10's concurrent capture; before that, or if the tap can't start, the take records
 * as before and the gateway transcribes it. The sound is never kept or logged here.
 */
class LiveWordsMic private constructor(private val record: AudioRecord, private val listener: LiveWordsListener) {
    @Volatile private var running = true
    private val thread = Thread({ loop() }, "live-words-mic").apply { isDaemon = true }

    private fun loop() {
        val frame = ShortArray(LiveWords.SAMPLE_RATE / 10)
        while (running) {
            val n = record.read(frame, 0, frame.size)
            if (n < 0) break
            if (n > 0 && running) listener.feed(frame, n)
        }
    }

    fun stop() {
        running = false
        runCatching { record.stop() }
        runCatching { thread.join(300) }
        runCatching { record.release() }
    }

    companion object {
        @SuppressLint("MissingPermission") // the caller's recorder already holds the microphone
        fun start(context: Context, listener: LiveWordsListener): LiveWordsMic? {
            if (Build.VERSION.SDK_INT < 29 || !VoiceAudio.micAllowed(context)) return null
            val min = AudioRecord.getMinBufferSize(LiveWords.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) return null
            val r = try {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, LiveWords.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192))
            } catch (e: Exception) { return null }
            if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return null }
            try { r.startRecording() } catch (e: Exception) { r.release(); return null }
            if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); return null }
            return LiveWordsMic(r, listener).also { it.thread.start() }
        }
    }
}

/** One take's live words: its listener and the tap that feeds it. */
class LiveWordsTake private constructor(private val listener: LiveWordsListener, private val mic: LiveWordsMic) {
    /** The take ended: the tap stops, and the words it settled on ("" when none: the gateway transcribes). */
    suspend fun finish(): String { mic.stop(); return listener.finish() }

    fun cancel() { mic.stop(); listener.cancel() }

    companion object {
        /** Starts listening once the recorder records; null when nothing listens (the take goes the old way). */
        fun start(context: Context, link: GatewayWordsLink?, scope: kotlinx.coroutines.CoroutineScope, onText: (LiveWordsText) -> Unit): LiveWordsTake? {
            LiveWords.init(context)
            val listener = LiveWords.listen(context, link, scope, onText) ?: return null
            val mic = LiveWordsMic.start(context, listener) ?: run { listener.cancel(); return null }
            return LiveWordsTake(listener, mic)
        }
    }
}
