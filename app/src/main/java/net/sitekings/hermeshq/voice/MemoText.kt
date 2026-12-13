package net.sitekings.hermeshq.voice

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

// Pure memo rules (spec 1x-voice §3.3, §4.1, §5), ported from upstream HermesKit/Voice/MemoPolicy.swift,
// MemoText.swift and App/Chat/Voice/MemoBubbleContent.swift.

object MemoPolicy {
    enum class Finish { AWAIT, DRAFT, DISCARD }

    /** What happens to a take the recorder stopped on its own. Never a send: only the person's release or Send sends. */
    fun finish(reason: MemoStopReason, elapsed: Double): Finish = when (reason) {
        MemoStopReason.LIMIT -> Finish.AWAIT
        MemoStopReason.CANCEL -> Finish.DISCARD
        else -> if (elapsed >= 1) Finish.DRAFT else Finish.DISCARD
    }

    /** The one retry after a busy input starts the microphone only for the same live take. */
    fun mayRetry(sameTake: Boolean, stopped: Boolean, active: Boolean, backgrounded: Boolean) =
        sameTake && !stopped && active && !backgrounded

    /** A recorder's average power (dBFS) as a 0…1 level. */
    fun level(power: Double): Double = max(0.0, min(1.0, (power + 50) / 50))

    /** `count` bars from the per-100 ms levels: each bar is its stretch's loudest moment (three decimals). */
    fun peaks(samples: List<Double>, count: Int = 48): List<Double> {
        if (samples.isEmpty() || count <= 0) return List(max(0, count)) { 0.0 }
        return (0 until count).map { bar ->
            val start = bar * samples.size / count
            val end = max(start + 1, (bar + 1) * samples.size / count)
            val slice = samples.subList(min(start, samples.size - 1), min(end, samples.size))
            Math.round((slice.maxOrNull() ?: 0.0) * 1000).toDouble() / 1000
        }
    }

    /** The attachment limit: 32 MiB. */
    const val DEFAULT_LIMIT_BYTES = 32 * 1024 * 1024

    /** AAC mono 24 kHz at 48 kbps is 6 kB a second: ten minutes, or less when the attachment limit is smaller. */
    fun limitSeconds(limitBytes: Int = DEFAULT_LIMIT_BYTES): Double = min(600.0, floor(limitBytes.toDouble() * 0.95 / 6000))

    /** Below this a memo can't be recorded at all (`too-small`). */
    const val MINIMUM_LIMIT = 10.0

    /** "0:04", "1:30": whole seconds rounded down (the live timer, the time left while playing). */
    fun length(seconds: Double): String {
        val whole = max(0L, if (seconds.isFinite()) floor(seconds).toLong() else 0L)
        return "${whole / 60}:" + String.format(java.util.Locale.US, "%02d", whole % 60)
    }

    /** A finished memo's length, rounded to the nearest second. */
    fun total(seconds: Double): String = length(if (seconds.isFinite()) Math.round(seconds).toDouble() else 0.0)

    fun twoDecimals(value: Double): Double = (value * 100).roundToLong() / 100.0

    /** The live recorder's shape of a level: the room's hush stays still and a voice fills it (§3.5.2). */
    fun liveShape(level: Double): Double = max(0.0, min(1.0, (level - 0.18) / 0.68)).pow(0.8)

    /** How many 3 dp bars with 2 dp gaps fit in [waveWidth] (at most 48). */
    fun barCount(waveWidth: Double): Int = max(1, min(48, floor((waveWidth + 2) / 5).toInt()))

    /** `count` heights 0…1 from the peaks (a flat 0.18 track when unknown), clamped 0.12…1 (§5). */
    fun barHeights(peaks: List<Double>, count: Int): List<Double> {
        if (peaks.isEmpty() || count <= 0) return List(max(0, count)) { 0.18 }
        val n = peaks.size
        val sampled = (0 until count).map { index ->
            val start = index.toDouble() * n / count
            val end = (index + 1).toDouble() * n / count
            val first = min(n - 1, start.toInt())
            val last = min(n - 1, max(first, ceil(end).toInt() - 1))
            peaks.subList(first, last + 1).maxOrNull() ?: 0.0
        }
        val loudest = sampled.maxOrNull() ?: 0.0
        var quiet = 0.8 * sampled.sorted()[count / 10]
        if (loudest - quiet < 0.05) quiet = 0.0
        return sampled.map { value ->
            val scaled = if (loudest > quiet) max(0.0, value - quiet) / (loudest - quiet) else 0.0
            max(0.12, min(1.0, scaled.pow(0.75)))
        }
    }
}

/** A user turn that opens with `MEDIA:"<path>"` and a "Voice memo transcript: …" line (spec §4.1). */
data class VoiceMemo(val path: String, val transcript: Transcript, val rest: String) {
    sealed class Transcript {
        data class Text(val text: String) : Transcript()
        object Off : Transcript()
        object Failed : Transcript()
        object Pending : Transcript()
    }

    /** "Voice Memo" for a recorded memo, else the audio file's name. */
    val title: String get() {
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        return if (isRecordedMemoName(name)) "Voice Memo" else name
    }

    val hasTranscript: Boolean get() = transcript is Transcript.Text

    val transcriptText: String get() = when (val t = transcript) {
        is Transcript.Text -> t.text
        Transcript.Off -> "No transcript: speech-to-text is off on your gateway."
        else -> "No transcript"
    }

    /** What Copy takes from a memo message: the transcript then anything typed, else the transcript line. */
    val copyText: String get() {
        val words = listOf(if (hasTranscript) transcriptText else "", rest).filter { it.isNotEmpty() }.joinToString("\n\n")
        return words.ifEmpty { transcriptLine }
    }

    val transcriptLine: String get() {
        val said = if (hasTranscript) transcriptText else "(no transcript)"
        return listOf("$title: $said", rest).filter { it.isNotEmpty() }.joinToString("\n")
    }

    companion object {
        const val OFF = "(unavailable: speech-to-text is off on the gateway)"
        const val FAILED = "(unavailable)"
        const val NO_SPEECH = "(No speech detected)"
        private val audio = Regex("""\.(?:m4a|mp3|wav|aac|ogg|opus|flac|aiff|caf)$""", RegexOption.IGNORE_CASE)
        private val directive = Regex("""^\s*MEDIA:"([^"\r\n]+)"[ \t]*(?:\r?\n|$)""")
        private val transcriptLineRE = Regex("""^Voice memo transcript: ([^\r\n]*)""")
        private val recorded = Regex("""^voice-memo(?:-\d+)?\.[a-z0-9]+$""", RegexOption.IGNORE_CASE)

        fun isRecordedMemoName(name: String) = recorded.containsMatchIn(name)

        /** An absolute POSIX path (no backslash) or a Windows drive path, to an audio file. */
        fun isMemoPath(path: String): Boolean {
            if (path.isEmpty() || path.any { it == '\r' || it == '\n' || it == '"' } || !audio.containsMatchIn(path)) return false
            if (path.startsWith("/")) return !path.contains('\\')
            return Regex("""^[A-Za-z]:[\\/]""").containsMatchIn(path)
        }

        /** A message that opens with a voice memo, else null. */
        fun parse(text: String): VoiceMemo? {
            if (!text.contains("MEDIA:\"")) return null
            val match = directive.find(text) ?: return null
            if (match.range.first != 0) return null
            val path = match.groupValues[1]
            if (!isMemoPath(path)) return null
            var rest = text.substring(match.range.last + 1)
            while (rest.isNotEmpty() && (rest[0] == '\n' || rest[0] == '\r' || rest[0] == ' ' || rest[0] == '\t')) {
                val newline = rest.indexOf('\n')
                if (newline < 0 || !rest.substring(0, newline).all { it == ' ' || it == '\t' || it == '\r' }) break
                rest = rest.substring(newline + 1)
            }
            var transcript: Transcript = Transcript.Pending
            transcriptLineRE.find(rest)?.takeIf { it.range.first == 0 }?.let { line ->
                val said = line.groupValues[1].trim(' ', '\t')
                transcript = when {
                    said == OFF -> Transcript.Off
                    said == FAILED -> Transcript.Failed
                    said.isEmpty() -> Transcript.Pending
                    else -> Transcript.Text(said)
                }
                rest = rest.substring(line.range.last + 1)
            }
            return VoiceMemo(path, transcript, rest.trim())
        }
    }
}

/** Building a memo's message text (spec §4.1). */
object MemoText {
    sealed class Said {
        data class Text(val text: String) : Said()
        object Empty : Said()
        object Off : Said()
        object Failed : Said()
    }

    /** `MEDIA:"<gateway path>"\n\nVoice memo transcript: <said>`. */
    fun reference(path: String, said: Said): String {
        val words = when (said) {
            is Said.Text -> said.text.trim().ifEmpty { VoiceMemo.NO_SPEECH }
            Said.Empty -> VoiceMemo.NO_SPEECH
            Said.Off -> VoiceMemo.OFF
            Said.Failed -> VoiceMemo.FAILED
        }
        return "MEDIA:\"$path\"\n\nVoice memo transcript: $words"
    }

    fun prompt(reference: String, typed: String): String =
        listOf(reference, typed.trim()).filter { it.isNotEmpty() }.joinToString("\n\n")

    /** The optimistic bubble before the upload: `MEDIA:"<local path>"` (+ "\n\n" + typed). */
    fun optimistic(localPath: String, words: String? = null, typed: String): String {
        val heard = words?.trim().orEmpty()
        val ref = if (heard.isEmpty()) "MEDIA:\"$localPath\"" else reference(localPath, Said.Text(heard))
        return prompt(ref, typed)
    }

    /** The memo's gateway path as the directive quotes it, or null when it can't carry it. */
    fun gatewayMemoPath(path: String?): String? = path?.takeIf { VoiceMemo.isMemoPath(it) }

    /** A reference sent without its transcript: not reused by a later send. */
    fun transcriptMissing(reference: String) =
        reference.endsWith("Voice memo transcript: " + VoiceMemo.OFF) || reference.endsWith("Voice memo transcript: " + VoiceMemo.FAILED)
}

/** The words a memo bubble shows under its player (spec §4.5, §5). */
object MemoBubbleWords {
    sealed class Words(val text: String) {
        class Said(text: String) : Words(text)
        object Transcribing : Words("Transcribing…")
        object None : Words("No transcript")
        object Off : Words("No transcript: speech-to-text is off on your gateway.")
        object SendFailed : Words("Transcription unavailable. Check the memo’s delivery status.")
    }

    fun make(memo: VoiceMemo, pending: Boolean, failed: Boolean): Words = when (val t = memo.transcript) {
        is VoiceMemo.Transcript.Text -> Words.Said(t.text)
        VoiceMemo.Transcript.Off -> Words.Off
        VoiceMemo.Transcript.Failed -> Words.None
        VoiceMemo.Transcript.Pending -> if (failed) Words.SendFailed else if (pending) Words.Transcribing else Words.None
    }
}
