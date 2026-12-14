package net.sitekings.hermeshq.voice

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.OutputStream

/**
 * Words From › This Phone: Android's own on-device speech recognizer (the counterpart of iOS's `SpeechAnalyzer`),
 * fed the take's 16 kHz sound through a pipe (`EXTRA_AUDIO_SOURCE`, Android 13+) in one segmented session, so it keeps
 * listening across pauses. Each finished segment joins the settled words; a partial replaces the pending ones. Ending
 * the take closes the pipe and waits at most [LiveWords.SETTLE_LIMIT_MS] for the last words. Nothing leaves the phone
 * and nothing is logged but error codes. Where the phone has no on-device recognizer, nothing listens (the gateway
 * transcribes after Stop).
 */
class DeviceLiveWords private constructor(private val onText: (LiveWordsText) -> Unit) : LiveWordsListener {
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var recognizer: SpeechRecognizer? = null
    private var out: OutputStream? = null
    private var settled = ""
    private var pending = ""
    private var ended = false
    private var cancelled = false
    private val done = CompletableDeferred<Unit>()
    private val bytes = ByteArray(LiveWords.SAMPLE_RATE / 5 * 2)

    private fun begin(context: Context, language: String?): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val pipe = try { ParcelFileDescriptor.createPipe() } catch (e: IOException) { return false }
        val r = try { SpeechRecognizer.createOnDeviceSpeechRecognizer(context.applicationContext) } catch (e: Exception) {
            pipe.forEach { runCatching { it.close() } }; return false
        }
        r.setRecognitionListener(listener)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            // Settings › Voice › Language; Automatic leaves the recognizer on the phone's own language.
            language?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, LiveWords.SAMPLE_RATE)
            // The session lasts as long as the sound does, not until the first pause.
            putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
        }
        try { r.startListening(intent) } catch (e: Exception) {
            r.destroy(); pipe.forEach { runCatching { it.close() } }; return false
        }
        runCatching { pipe[0].close() } // the recognizer holds its own copy
        recognizer = r
        out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
        return true
    }

    private fun shown() {
        val text = synchronized(lock) { LiveWordsText(settled, pending) }
        main.post { if (!cancelled) onText(text) }
    }

    private fun first(results: Bundle?): String =
        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
        override fun onPartialResults(partialResults: Bundle?) {
            synchronized(lock) { pending = first(partialResults) }
            shown()
        }
        override fun onSegmentResults(segmentResults: Bundle) {
            synchronized(lock) { settled = listOf(settled, first(segmentResults)).filter { it.isNotEmpty() }.joinToString(" "); pending = "" }
            shown()
        }
        override fun onResults(results: Bundle?) {
            synchronized(lock) { settled = listOf(settled, first(results)).filter { it.isNotEmpty() }.joinToString(" "); pending = "" }
            shown()
            done.complete(Unit)
        }
        override fun onEndOfSegmentedSession() { done.complete(Unit) }
        override fun onError(error: Int) {
            VoiceEvents.note("words on this phone stopped (error $error)")
            val wasEnded = synchronized(lock) { ended }
            // Mid-take, the words shown so far go: the gateway transcribes the take after Stop.
            if (!wasEnded) synchronized(lock) { settled = ""; pending = "" }.also { shown() }
            done.complete(Unit)
        }
    }

    override fun feed(samples: ShortArray, count: Int) {
        val o = synchronized(lock) { if (ended || cancelled) null else out } ?: return
        var i = 0
        try {
            while (i < count) {
                val n = minOf(count - i, bytes.size / 2)
                for (k in 0 until n) {
                    val v = samples[i + k].toInt()
                    bytes[2 * k] = (v and 0xff).toByte(); bytes[2 * k + 1] = (v shr 8 and 0xff).toByte()
                }
                o.write(bytes, 0, n * 2)
                i += n
            }
        } catch (e: IOException) {
            // The recognizer let go of its end: nothing more is heard.
        }
    }

    override suspend fun finish(): String {
        val o = synchronized(lock) { if (ended || cancelled) return settled; ended = true; out.also { out = null } }
        runCatching { o?.close() } // end of the sound: the session settles its last segment
        withTimeoutOrNull(LiveWords.SETTLE_LIMIT_MS) { done.await() }
        val words = synchronized(lock) { listOf(settled, pending).filter { it.isNotBlank() }.joinToString(" ").trim() }
        release()
        return words
    }

    override fun cancel() {
        val o = synchronized(lock) { if (cancelled) return; cancelled = true; ended = true; out.also { out = null } }
        runCatching { o?.close() }
        done.complete(Unit)
        release()
    }

    private fun release() {
        main.post { recognizer?.let { runCatching { it.cancel() }; runCatching { it.destroy() } }; recognizer = null }
    }

    companion object {
        /** An on-device recognizer that takes sound from the app (Android 13+). */
        fun available(context: Context): Boolean = Build.VERSION.SDK_INT >= 33 &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context.applicationContext) }.getOrDefault(false)

        /** Starts listening (main thread) for [language] (null: the phone's); null when the recognizer won't start. */
        fun start(context: Context, language: String?, onText: (LiveWordsText) -> Unit): LiveWordsListener? {
            val words = DeviceLiveWords(onText)
            return if (words.begin(context, language)) words else null
        }

        private fun ask(language: String?) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            language?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
        }

        /**
         * The languages this phone's on-device recognizer offers (installed or to download), for Settings › Voice ›
         * Language; [done] gets them on the main thread (empty where it can't say: before Android 13, or no recognizer).
         * With [language] given and offered but not installed yet, its model's download is asked for too.
         */
        fun offered(context: Context, language: String? = null, done: (List<String>) -> Unit) {
            if (Build.VERSION.SDK_INT < 33 || !available(context)) { done(emptyList()); return }
            val main = Handler(Looper.getMainLooper())
            main.post {
                val r = try { SpeechRecognizer.createOnDeviceSpeechRecognizer(context.applicationContext) } catch (e: Exception) { done(emptyList()); return@post }
                var answered = false
                fun answer(tags: List<String>) = main.post { if (!answered) { answered = true; runCatching { r.destroy() }; done(tags) } }
                try {
                    r.checkRecognitionSupport(ask(language), { it.run() }, object : android.speech.RecognitionSupportCallback {
                        override fun onSupportResult(support: android.speech.RecognitionSupport) {
                            val installed = support.installedOnDeviceLanguages
                            val tags = (installed + support.pendingOnDeviceLanguages + support.supportedOnDeviceLanguages).distinct()
                            if (language != null && language in support.supportedOnDeviceLanguages && language !in installed) {
                                main.post { runCatching { r.triggerModelDownload(ask(language)) }; answer(tags) }
                            } else answer(tags)
                        }
                        override fun onError(error: Int) { VoiceEvents.note("languages on this phone unknown (error $error)"); answer(emptyList()) }
                    })
                } catch (e: Exception) { answer(emptyList()) }
            }
        }
    }
}
