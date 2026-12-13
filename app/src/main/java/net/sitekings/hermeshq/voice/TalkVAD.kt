package net.sitekings.hermeshq.voice

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// Level maths, end of speech and the barge-in trigger (docs/spec/3x-talk.md §4.1, §4.3). Pure value types fed with
// (level, time) pairs, so every window is unit-tested without audio. Ported from upstream HermesKit/Voice/TalkVAD.swift.

object TalkLevel {
    /** The web meter's scale: `min(1, rms × 128 / 42)` of samples in −1…1 (about −32 dBFS reads 0.075). */
    fun level(rms: Double): Double = if (rms.isFinite()) min(1.0, max(0.0, rms * 128 / 42)) else 0.0

    fun rms(samples: ShortArray, count: Int = samples.size): Double {
        if (count <= 0) return 0.0
        var sum = 0.0
        for (i in 0 until count) {
            val v = samples[i] / 32768.0
            sum += v * v
        }
        return sqrt(sum / count)
    }

    fun rms(samples: FloatArray): Double {
        if (samples.isEmpty()) return 0.0
        var sum = 0.0
        for (s in samples) sum += s.toDouble() * s
        return sqrt(sum / samples.size)
    }

    fun level(samples: FloatArray): Double = level(rms(samples))
}

/** Decides when one take ends: quiet after speech, nothing said at all, or the longest take. */
class TakeEndpoint(var silenceMs: Double = TalkConfig.SILENCE_DEFAULT_MS.toDouble(), clock: TalkClock = TalkClock()) {
    enum class Verdict { END_OF_SPEECH, IDLE, CAP }

    var idleMs = clock.idleTakeMs
    var capMs = clock.longestTakeMs
    var heardSpeech = false
        private set
    var elapsedMs = 0.0
        private set
    var quietMs = 0.0
        private set

    /** `ms` is how much audio this level covers. */
    fun feed(level: Double, ms: Double): Verdict? {
        elapsedMs += ms
        if (level >= TalkClock.SPEECH_LEVEL) { heardSpeech = true; quietMs = 0.0 } else quietMs += ms
        if (elapsedMs >= capMs) return if (heardSpeech) Verdict.CAP else Verdict.IDLE
        if (heardSpeech && quietMs >= silenceMs) return Verdict.END_OF_SPEECH
        if (!heardSpeech && elapsedMs >= idleMs) return Verdict.IDLE
        return null
    }
}

/** Hears the person start talking while the bot works or speaks, then finds the end of what they said. */
class BargeMonitor(multiplier: Double? = null, var silenceMs: Double = TalkConfig.SILENCE_DEFAULT_MS.toDouble()) {
    enum class Event { SPEECH, UTTERANCE_ENDED }

    companion object {
        const val CALIBRATION_MS = 400.0
        const val SUSTAINED_MS = 300.0
        const val MAJORITY = 0.8
        const val MIN_TRIGGER = 0.075
        const val FLOOR_MULTIPLIER = 3.5
        const val PLAYBACK_MIN_TRIGGER = 0.14
        const val CEILING = 0.37
        const val DEFAULT_MULTIPLIER = 3.0
        const val GRACE_MS = 500.0
        const val GAP_FOR_GRACE_MS = 1_000.0
        const val FLOOR_SAMPLES = 200
        const val UTTERANCE_MAX_MS = 30_000.0
    }

    private val scale = multiplier?.let { if (it.isFinite() && it > 0) it / DEFAULT_MULTIPLIER else 1.0 } ?: 1.0
    val floorScale = FLOOR_MULTIPLIER * scale
    val playbackMin = PLAYBACK_MIN_TRIGGER * scale
    private val floor = ArrayList<Double>()
    private var quietFloor = 0.0
    private var calibratedSince: Double? = null
    private var floorLocked = false
    private val recent = ArrayDeque<Pair<Boolean, Double>>()
    private var wasPlaying = false
    private var playbackSeen = false
    private var lastPlayingAt = 0.0
    private var graceUntil = 0.0
    var tripped = false
        private set
    private var trippedAt = 0.0
    private var quietSince: Double? = null

    /** The level that counts as the person speaking right now. */
    fun trigger(playing: Boolean): Double {
        var t = max(MIN_TRIGGER, quietFloor * floorScale)
        if (playing) t = min(max(t, playbackMin), CEILING)
        return t
    }

    private fun pushFloor(level: Double) {
        floor.add(level)
        if (floor.size > FLOOR_SAMPLES) floor.removeAt(0)
        quietFloor = floor.sorted()[floor.size shr 1]
    }

    /** `now` in milliseconds on any steady clock; `playing` is whether the bot's audio is leaving the speaker. */
    fun feed(level: Double, now: Double, playing: Boolean): Event? {
        if (tripped) {
            if (level >= MIN_TRIGGER) quietSince = null else if (quietSince == null) quietSince = now
            quietSince?.let { if (now - it >= silenceMs) return Event.UTTERANCE_ENDED }
            if (now - trippedAt >= UTTERANCE_MAX_MS) return Event.UTTERANCE_ENDED
            return null
        }
        if (!floorLocked) {
            if (!playing) {
                if (calibratedSince == null) calibratedSince = now
                pushFloor(level)
            }
            if (playing || (calibratedSince?.let { now - it >= CALIBRATION_MS } == true)) floorLocked = true
        }
        if (playing && !wasPlaying) {
            if (!playbackSeen || now - lastPlayingAt >= GAP_FOR_GRACE_MS) graceUntil = now + GRACE_MS
            playbackSeen = true
        }
        wasPlaying = playing
        if (playing) lastPlayingAt = now
        val trigger = trigger(playing)
        if (floorLocked && !playing && level < trigger) pushFloor(level)
        val above = floorLocked && level >= trigger && now >= graceUntil
        recent.addLast(above to now)
        while (recent.isNotEmpty() && now - recent.first().second > SUSTAINED_MS) recent.removeFirst()
        val aboveCount = recent.count { it.first }
        val span = recent.firstOrNull()?.let { now - it.second } ?: 0.0
        if (above && span >= SUSTAINED_MS * MAJORITY && aboveCount.toDouble() >= recent.size * MAJORITY) {
            tripped = true
            trippedAt = now
            quietSince = null
            return Event.SPEECH
        }
        return null
    }
}

/** The newest second of microphone audio, kept so a barge-in utterance starts from its first syllable. */
class PreRoll(sampleRate: Int = 16_000, seconds: Double = 1.0) {
    val capacity = max(1, (sampleRate * seconds).toInt())
    private val ring = ShortArray(capacity)
    private var size = 0
    private var oldest = 0

    fun append(samples: ShortArray, count: Int = samples.size) {
        for (i in 0 until count) {
            if (size < capacity) {
                ring[(oldest + size) % capacity] = samples[i]
                size++
            } else {
                ring[oldest] = samples[i]
                oldest = (oldest + 1) % capacity
            }
        }
    }

    /** The kept samples, oldest first; the ring is emptied. */
    fun take(): ShortArray {
        val out = ShortArray(size) { ring[(oldest + it) % capacity] }
        size = 0
        oldest = 0
        return out
    }

    val count: Int get() = size
}

/** A 16 kHz mono 16-bit WAV, the format a take is sent in (§3.2). */
object TalkWave {
    const val SAMPLE_RATE = 16_000

    fun header(dataBytes: Int, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray(Charsets.US_ASCII)); b.putInt(36 + dataBytes)
        b.put("WAVEfmt ".toByteArray(Charsets.US_ASCII)); b.putInt(16); b.putShort(1); b.putShort(1)
        b.putInt(sampleRate); b.putInt(sampleRate * 2); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray(Charsets.US_ASCII)); b.putInt(dataBytes)
        return b.array()
    }

    fun file(samples: ShortArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val b = java.nio.ByteBuffer.allocate(44 + samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put(header(samples.size * 2, sampleRate))
        for (s in samples) b.putShort(s)
        return b.array()
    }
}
