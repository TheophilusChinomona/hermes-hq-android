package net.sitekings.hermeshq.settings

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin

/**
 * The completion sound (spec 1x-settings §3.7): rendered once per variant from the upstream presets' tone voices
 * (exponential attack from 0.0001 to the peak, then down to 0.0001 at the end) into a mono 44.1 kHz buffer, and played
 * with the notification-event usage so it respects the phone's sound settings. Chat calls [turnEnded] on every live
 * reply end while the app is in front; one cue per session per 2 s.
 */
object CompletionCue {
    private data class Tone(val freq: Double, val start: Double, val dur: Double, val gain: Double, val attack: Double)

    private const val C4 = 261.63; private const val C3 = 130.81; private const val E4 = 329.63; private const val C5 = 523.25
    private const val C6 = 1046.5; private const val A5 = 880.0; private const val G5 = 783.99; private const val E5 = 659.25

    private val presets: Map<Int, List<Tone>> = mapOf(
        1 to listOf(Tone(E4, 0.0, 0.22, 0.05, 0.03), Tone(C4, 0.08, 0.52, 0.07, 0.08), Tone(C3, 0.08, 0.46, 0.02, 0.1)),
        4 to listOf(Tone(C6, 0.0, 0.14, 0.045, 0.004), Tone(A5, 0.1, 0.16, 0.04, 0.004), Tone(G5, 0.2, 0.22, 0.035, 0.006)),
        7 to listOf(Tone(C5, 0.0, 0.16, 0.04, 0.006), Tone(G5, 0.09, 0.28, 0.042, 0.008), Tone(C4, 0.09, 0.24, 0.012, 0.01)),
        10 to listOf(G5, C6, E5, A5).mapIndexed { i, f -> Tone(f, i * 0.13, 0.72, 0.028 - i * 0.003, 0.003) },
    )

    private const val RATE = 44_100
    private const val MASTER = 0.48 * 3.0
    private val rendered = HashMap<Int, ShortArray>()
    private val lastPlayed = HashMap<String, Long>()

    /** The variant's samples (pure; unit-tested for length and range). */
    @Synchronized
    fun render(variant: Int): ShortArray = rendered.getOrPut(variant) {
        val tones = presets[variant] ?: presets.getValue(1)
        val seconds = (tones.maxOf { it.start + it.dur } + 0.05)
        val n = (seconds * RATE).toInt()
        val mix = DoubleArray(n)
        val floor = 0.0001
        for (t in tones) {
            val from = (t.start * RATE).toInt()
            val to = ((t.start + t.dur) * RATE).toInt().coerceAtMost(n)
            for (i in from until to) {
                val x = (i - from).toDouble() / RATE
                val env = if (x < t.attack) {
                    floor * exp(ln(t.gain / floor) * (x / t.attack))
                } else {
                    val k = (x - t.attack) / (t.dur - t.attack).coerceAtLeast(1e-4)
                    t.gain * exp(ln(floor / t.gain) * k)
                }
                mix[i] += env * sin(2 * PI * t.freq * x)
            }
        }
        ShortArray(n) { i -> (mix[i] * MASTER * Short.MAX_VALUE).coerceIn(-32767.0, 32767.0).toInt().toShort() }
    }

    /** Plays the chosen sound now (Settings' preview), whatever the switch says. */
    fun preview(variant: Int) = play(render(variant))

    /** A reply finished in [sessionKey]: the cue, when the switch is on, at most once per session per 2 s. */
    fun turnEnded(context: Context, sessionKey: String) {
        val prefs = AppPrefs.get(context)
        if (!prefs.completionSound.value) return
        val now = System.currentTimeMillis()
        synchronized(lastPlayed) {
            if (now - (lastPlayed[sessionKey] ?: 0L) < 2_000) return
            lastPlayed[sessionKey] = now
        }
        play(render(prefs.completionSoundVariant.value.id))
    }

    private fun play(samples: ShortArray) {
        runCatching {
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(samples, 0, samples.size)
            track.setNotificationMarkerPosition(samples.size)
            track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                override fun onMarkerReached(t: AudioTrack) { t.release() }
                override fun onPeriodicNotification(t: AudioTrack) = Unit
            })
            track.play()
        }
    }
}
