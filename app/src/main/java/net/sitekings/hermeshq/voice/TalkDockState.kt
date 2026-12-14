package net.sitekings.hermeshq.voice

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// Live voice (docs/spec/3x-talk.md): the value types every other voice file shares, and every word the voice bar, its
// notices and the away pill show (§6). Ported line for line from upstream HermesKit/Voice/TalkTypes.swift and
// TalkDockState.swift. Pure: no Android, no clocks of its own.

/** What the conversation is doing; the bar and the away pill draw this. */
enum class TalkStatus { IDLE, LISTENING, TRANSCRIBING, THINKING, SPEAKING }

/** Why a conversation paused without the person asking (§6.4). */
enum class TalkPauseCause(val raw: String) { INTERRUPTED("interrupted"), BACKGROUND("background"), SILENCE("silence"), ROUTE_LOST("route lost") }

/** The paused / stopped notice that takes the bar's place (§6.3). */
data class TalkNotice(
    val kind: Kind,
    val title: String,
    val message: String,
    val detail: String?,
    val action: Action,
    /** The pause's cause, for Voice Diagnostics' "Voice paused" row. */
    val cause: TalkPauseCause? = null,
) {
    enum class Kind { PAUSED, STOPPED }
    enum class Action(val title: String) { RESUME("Resume"), TRY_AGAIN("Try Again"), OPEN_SETTINGS("Open Settings") }
}

/** How a conversation ended (§4.2). */
sealed class TalkEnd {
    /** End on the bar or the pill. */
    object User : TalkEnd()
    /** A spoken or typed stop phrase. */
    object Said : TalkEnd()
    /** Another conversation, a memo or a dictation took the microphone. */
    object Replaced : TalkEnd()
    /** The chat went away: nothing is shown. */
    object Gone : TalkEnd()
    data class Paused(val cause: TalkPauseCause, val detail: String?) : TalkEnd()
    data class Stopped(val title: String, val message: String, val detail: String?) : TalkEnd()

    /** "Voice chat ended · m:ss" is posted for these (§6.7). */
    val showsEndedCaption: Boolean get() = this == User || this == Said
}

/** One reply the conversation may speak. */
data class SpokenReply(val messageId: String, val text: String, val pending: Boolean)

/** The windows of §4.1. `scale` divides the long ones for tests. */
data class TalkClock(val scale: Double = 1.0) {
    val idleTakeMs: Double get() = 12_000 / scale
    val longestTakeMs: Double get() = 60_000 / scale
    val stillListening: Double get() = 30 / scale
    val silencePause: Double get() = 120 / scale

    companion object {
        /** A barged-in sentence waits this long for the stopped turn to end before it is sent anyway (T16). */
        const val BARGE_SETTLE = 5.0
        /** How long "the person interrupted" stays attached to the next prompt. */
        const val INTERRUPTED_LIFETIME = 120.0
        const val SPEECH_LEVEL = 0.075
        const val METER_FAILURE_MIN_MS = 750
        const val METER_FAILURE_LIMIT = 2
        const val TRANSCRIBE_FAILURE_LIMIT = 3
    }
}

/** The gateway's voice settings a conversation and a dictation read (§3.1, §4.1). Anything unreadable is the default. */
data class TalkConfig(
    val sttEnabled: Boolean = true,
    /** Quiet after speech that ends a take, in milliseconds. */
    val silenceMs: Int = SILENCE_DEFAULT_MS,
    val bargeIn: Boolean = true,
    /** `voice.barge_in_threshold_multiplier` when it is a number above zero. */
    val bargeMultiplier: Double? = null,
    val stopPhrases: TalkStopWord.Config = TalkStopWord.Config.Standard,
    /** `voice.max_recording_seconds`, 1…600 (dictation's limit). */
    val maxRecordingSeconds: Int = 120,
    /** `voice.auto_tts` when the gateway answered a boolean: Read Replies Aloud's default until the person chooses. */
    val autoTTS: Boolean? = null,
    /** `voice.voice_chat_mode`: GPT-Live when the gateway names it, else Standard (docs/spec/3x-gpt-live.md §2). */
    val chatMode: TalkEngine = TalkEngine.STANDARD,
    /** [live words] Whether Hermes' live speech to text can run (`stt.streaming` and a provider that has one); null: not said. */
    val liveWordsOffered: Boolean? = null,
) {
    companion object {
        const val SILENCE_DEFAULT_MS = 1_250
        const val BACKEND_SILENCE_SECONDS = 3.0

        /** `config` is `GET /api/config`; `defaults` is `GET /api/config/defaults` when it was read. */
        fun from(config: JsonElement?, defaults: JsonElement? = null): TalkConfig {
            var c = TalkConfig()
            if (bool(at(config, "stt", "enabled")) == false) c = c.copy(sttEnabled = false)
            c = c.copy(liveWordsOffered = GatewayWordsWire.offered(config))
            val voice = at(config, "voice")
            positive(at(voice, "silence_duration"))?.let { seconds ->
                val usual = positive(at(defaults, "voice", "silence_duration")) ?: BACKEND_SILENCE_SECONDS
                // Hermes reports its own default (3.0) for an untouched install; only a changed value replaces 1.25 s.
                if (seconds != usual) c = c.copy(silenceMs = (minOf(seconds, 60.0) * 1000).toInt())
            }
            if (bool(at(voice, "barge_in")) == false) c = c.copy(bargeIn = false)
            bool(at(voice, "auto_tts"))?.let { c = c.copy(autoTTS = it) }
            c = c.copy(chatMode = TalkEngine.fromMode((at(voice, "voice_chat_mode") as? JsonPrimitive)?.takeIf { it.isString }?.content))
            c = c.copy(bargeMultiplier = positive(at(voice, "barge_in_threshold_multiplier")))
            c = c.copy(stopPhrases = TalkStopWord.config(at(voice, "stop_phrases"), at(defaults, "voice", "stop_phrases")))
            number(at(voice, "max_recording_seconds"))?.let { limit ->
                if (limit.isFinite()) c = c.copy(maxRecordingSeconds = limit.toInt().coerceIn(1, 600))
            }
            return c
        }

        internal fun at(value: JsonElement?, vararg keys: String): JsonElement? {
            var v = value
            for (k in keys) v = (v as? JsonObject)?.get(k) ?: return null
            return v
        }

        internal fun bool(v: JsonElement?): Boolean? = (v as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

        /** A JSON number; a bare boolean or text is not a number here. */
        internal fun number(v: JsonElement?): Double? = (v as? JsonPrimitive)?.takeIf { !it.isString && it.booleanOrNull == null }?.doubleOrNull

        private fun positive(v: JsonElement?): Double? = number(v)?.takeIf { it.isFinite() && it > 0 }
    }
}

enum class TalkSilence { OK, STILL, PAUSE }

data class TalkDockView(
    val phase: Phase,
    val title: String,
    val hint: String,
    val visual: Visual,
    val center: Center,
    val centerEnabled: Boolean,
) {
    enum class Phase { STARTING, LISTENING, STILL_LISTENING, LOST_SPEECH, TRANSCRIBING, THINKING, SPEAKING, MUTED, RECONNECTING }
    enum class Visual { LISTEN, SPEAK, THINK, MUTED, WAIT }
    enum class Center(val label: String) { SEND_NOW("Send Now"), SPINNER("Transcribing"), STOP("Stop"), INTERRUPT("Interrupt") }

    val centerLabel: String get() = center.label
}

/** The kind of output route, as far as the route's name needs it. */
enum class TalkRouteKind { NONE, RECEIVER, SPEAKER, HEADPHONES, OTHER }

/** What the bar's right side shows for one state (§6.1). */
data class TalkBarControls(
    val showsCenter: Boolean,
    val centerTitle: String,
    val centerLabel: String,
    val centerIsInterrupt: Boolean,
    val muteTitle: String,
    val muteLabel: String,
)

object TalkDockState {
    const val APP = "HQ"

    /** First match wins (§6.2's ten rows). `bargeIn = false` drops the half of two hints that would no longer be true. */
    fun view(
        status: TalkStatus, muted: Boolean, reconnecting: Boolean, lostSpeech: Boolean, silence: TalkSilence,
        listened: Boolean, name: String, bargeIn: Boolean = true,
    ): TalkDockView {
        fun v(phase: TalkDockView.Phase, title: String, hint: String, visual: TalkDockView.Visual, center: TalkDockView.Center, enabled: Boolean) =
            TalkDockView(phase, title, hint, visual, center, enabled)
        if (muted) return v(TalkDockView.Phase.MUTED, "Muted", "$name can’t hear you. Tap Mute to talk again.", TalkDockView.Visual.MUTED, TalkDockView.Center.SEND_NOW, false)
        if (reconnecting) return v(TalkDockView.Phase.RECONNECTING, "Reconnecting…", "Waiting for your gateway.", TalkDockView.Visual.WAIT, TalkDockView.Center.SEND_NOW, false)
        return when (status) {
            TalkStatus.TRANSCRIBING -> v(TalkDockView.Phase.TRANSCRIBING, "Transcribing…", "Turning your words into text.", TalkDockView.Visual.THINK, TalkDockView.Center.SPINNER, false)
            TalkStatus.THINKING -> v(TalkDockView.Phase.THINKING, "Thinking…", if (bargeIn) "$name is working on it. Talking now interrupts." else "$name is working on it.", TalkDockView.Visual.THINK, TalkDockView.Center.STOP, true)
            TalkStatus.SPEAKING -> v(TalkDockView.Phase.SPEAKING, "$name is speaking", if (bargeIn) "Start talking or tap Interrupt to cut in." else "Tap Interrupt to cut in.", TalkDockView.Visual.SPEAK, TalkDockView.Center.INTERRUPT, true)
            TalkStatus.LISTENING -> when {
                lostSpeech -> v(TalkDockView.Phase.LOST_SPEECH, "Listening", "Didn’t send what you said while reconnecting. Say it again.", TalkDockView.Visual.LISTEN, TalkDockView.Center.SEND_NOW, true)
                silence != TalkSilence.OK -> v(TalkDockView.Phase.STILL_LISTENING, "Still Listening", "Talk when you’re ready, or tap End.", TalkDockView.Visual.LISTEN, TalkDockView.Center.SEND_NOW, true)
                else -> v(TalkDockView.Phase.LISTENING, "Listening", "Go ahead. It sends when you pause.", TalkDockView.Visual.LISTEN, TalkDockView.Center.SEND_NOW, true)
            }
            TalkStatus.IDLE ->
                if (listened) v(TalkDockView.Phase.LISTENING, "Listening", "Go ahead. It sends when you pause.", TalkDockView.Visual.LISTEN, TalkDockView.Center.SEND_NOW, false)
                else v(TalkDockView.Phase.STARTING, "Starting…", "Getting the microphone ready.", TalkDockView.Visual.WAIT, TalkDockView.Center.SEND_NOW, false)
        }
    }

    fun silence(now: Double, lastSpeechAt: Double, listening: Boolean, clock: TalkClock = TalkClock()): TalkSilence {
        if (!listening) return TalkSilence.OK
        val quiet = now - lastSpeechAt
        return if (quiet >= clock.silencePause) TalkSilence.PAUSE else if (quiet >= clock.stillListening) TalkSilence.STILL else TalkSilence.OK
    }

    /** 0:07, 2:14, 1:02:03. */
    fun formatElapsed(seconds: Double): String {
        val whole = maxOf(0L, if (seconds.isFinite()) seconds.toLong() else 0L)
        val hours = whole / 3600
        val minutes = (whole / 60) % 60
        val rest = whole % 60
        return if (hours > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, rest)
        else String.format(java.util.Locale.US, "%d:%02d", whole / 60, rest)
    }

    /** The word the away pill shows for a status (§6.6): idle reads Listening. */
    fun pillStatus(status: TalkStatus, muted: Boolean): String = if (muted) "Muted" else when (status) {
        TalkStatus.IDLE, TalkStatus.LISTENING -> "Listening"
        TalkStatus.TRANSCRIBING -> "Transcribing"
        TalkStatus.THINKING -> "Thinking"
        TalkStatus.SPEAKING -> "Speaking"
    }

    fun pausedWhy(cause: TalkPauseCause, app: String = APP): String = when (cause) {
        TalkPauseCause.INTERRUPTED -> "A call or another app took the microphone."
        TalkPauseCause.BACKGROUND -> "Voice stops when $app leaves the screen."
        TalkPauseCause.SILENCE -> "Paused after 2 minutes of silence."
        TalkPauseCause.ROUTE_LOST -> "The headset or microphone disconnected."
    }

    fun pausedNotice(cause: TalkPauseCause, name: String, detail: String? = null, app: String = APP) = TalkNotice(
        TalkNotice.Kind.PAUSED, "Voice Paused", "${pausedWhy(cause, app)} Your chat with $name is saved.",
        detail?.takeIf { it.isNotEmpty() }, TalkNotice.Action.RESUME, cause,
    )

    private val micWord = Regex("microphone", RegexOption.IGNORE_CASE)
    private val deniedWord = Regex("denied|not allowed|allow|turn on|access is off", RegexOption.IGNORE_CASE)

    /** The failure's own title heads the card and the message is only the explanation; "Voice Stopped" when untitled. */
    fun stoppedNotice(title: String, message: String, detail: String? = null): TalkNotice {
        val all = "$message ${detail.orEmpty()}"
        val denied = micWord.containsMatchIn(all) && deniedWord.containsMatchIn(all)
        var body = message
        if (title.isNotEmpty() && message.startsWith(title)) {
            val rest = message.substring(title.length).dropWhile { it == '.' || it == ' ' }
            if (rest.isNotEmpty()) body = rest
        }
        return TalkNotice(
            TalkNotice.Kind.STOPPED, title.ifEmpty { "Voice Stopped" }, body, detail?.takeIf { it.isNotEmpty() },
            if (denied) TalkNotice.Action.OPEN_SETTINGS else TalkNotice.Action.TRY_AGAIN, null,
        )
    }

    /** Copy Details: title, message and detail, one per line. */
    fun noticeText(n: TalkNotice): String = listOf(n.title, n.message, n.detail.orEmpty()).filter { it.isNotEmpty() }.joinToString("\n")

    fun pillLabel(name: String, status: TalkStatus, muted: Boolean, elapsed: Double, problem: Boolean = false): String =
        "$name · ${if (problem) "Problem" else pillStatus(status, muted)} · ${formatElapsed(elapsed)}"

    fun pillLabel(notice: TalkNotice, name: String): String =
        "$name · ${if (notice.kind == TalkNotice.Kind.PAUSED) "Voice Paused" else "Voice Stopped"} · Tap for details"

    fun endedCaption(elapsed: Double): String = "Voice chat ended · ${formatElapsed(elapsed)}"

    /** The audio route's name as the bar shows it (§6.5). */
    fun routeName(kind: TalkRouteKind, portName: String?, device: String): String = when (kind) {
        TalkRouteKind.NONE, TalkRouteKind.RECEIVER -> device
        TalkRouteKind.SPEAKER -> "Speaker"
        TalkRouteKind.HEADPHONES -> "Headphones"
        TalkRouteKind.OTHER -> portName?.trim().orEmpty().ifEmpty { device }
    }

    fun bar(view: TalkDockView, muted: Boolean): TalkBarControls {
        val shows = view.centerEnabled && view.center != TalkDockView.Center.SPINNER
        val (title, label) = when (view.center) {
            TalkDockView.Center.SEND_NOW -> "Stop" to "Stop Listening and Send"
            TalkDockView.Center.STOP -> "Stop" to "Stop"
            TalkDockView.Center.INTERRUPT -> "Interrupt" to "Interrupt"
            TalkDockView.Center.SPINNER -> "Transcribing" to "Transcribing"
        }
        return TalkBarControls(
            shows, title, label, view.center == TalkDockView.Center.INTERRUPT,
            if (muted) "Unmute" else "Mute", if (muted) "Unmute Microphone" else "Mute Microphone",
        )
    }

    /** The bar's status words; the very first listening turn ever shows the hint instead. */
    fun barStatus(view: TalkDockView, firstHint: Boolean): String =
        if (firstHint && view.phase == TalkDockView.Phase.LISTENING) view.hint else shortTitle(view)

    /** "Speaking", not "Ivy is speaking", where the bot's name is already shown beside it. */
    fun shortTitle(view: TalkDockView): String = if (view.phase == TalkDockView.Phase.SPEAKING) "Speaking" else view.title

    fun barDetail(name: String, elapsed: String): String = "$name · $elapsed"

    /** The one line above the bar, or null: one turn's failure, or the speech dropped while reconnecting. */
    fun barNotice(view: TalkDockView, problem: String?): String? {
        if (!problem.isNullOrEmpty()) return problem
        return if (view.phase == TalkDockView.Phase.LOST_SPEECH) view.hint else null
    }

    fun routeIsExternal(kind: TalkRouteKind) = kind == TalkRouteKind.HEADPHONES || kind == TalkRouteKind.OTHER

    /** Until the person has chosen once, Read Replies Aloud follows the gateway's `voice.auto_tts`; nothing known: off. */
    fun readsRepliesAloud(chosen: Boolean?, gateway: Boolean?): Boolean = chosen ?: gateway ?: false

    const val SPEAK_REPLIES_LABEL = "Speak Replies"
    fun speakRepliesValue(on: Boolean) = if (on) "On" else "Off"

    /** A failure's reason when it reads as a sentence: one line, no address or key, at most 160 characters. */
    fun shortReason(reason: String): String? {
        val line = reason.trim()
        if (line.isEmpty() || line.length > 160 || line.any { it == '\n' || it == '\r' } || VoiceReport.scrub(line, Int.MAX_VALUE) != line) return null
        return line
    }

    /** The bar's one line for a turn that failed: "<title>. <reason>" when the reason is a sentence, else "<title>.". */
    fun problemLine(title: String, reason: String): String = shortReason(reason)?.let { "$title. $it" } ?: "$title."

    /** What Copy Details copies for that turn: the title with the whole reason, then the detail, scrubbed. */
    fun problemDetail(title: String, reason: String, detail: String?): String {
        val r = VoiceReport.scrub(reason.trim(), 2000)
        val more = detail?.let { VoiceReport.scrub(it, 2000) }.orEmpty()
        return listOf(if (r.isEmpty()) title else "$title. $r", more).filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** A stopped notice's detail: the raw reason (scrubbed) when the message could not carry it, then the detail. */
    fun noticeDetail(reason: String, detail: String?): String? {
        val raw = if (shortReason(reason) == null) VoiceReport.scrub(reason.trim(), 2000) else ""
        val more = detail?.let { VoiceReport.scrub(it, 2000) }.orEmpty()
        return listOf(raw, more).filter { it.isNotEmpty() }.joinToString("\n").ifEmpty { null }
    }
}

/** Counts quiet time while the conversation waits for the person (§4.2 rule 11). */
data class SilenceClock(var lastSpeechAt: Double, val clock: TalkClock = TalkClock()) {
    fun reset(now: Double) { lastSpeechAt = now }
    fun observe(status: TalkStatus, level: Double, muted: Boolean, now: Double) {
        if (muted || status == TalkStatus.THINKING || status == TalkStatus.SPEAKING || level >= TalkClock.SPEECH_LEVEL) lastSpeechAt = now
    }
    fun state(status: TalkStatus, muted: Boolean, now: Double): TalkSilence = TalkDockState.silence(
        now, lastSpeechAt, !muted && (status == TalkStatus.LISTENING || status == TalkStatus.IDLE || status == TalkStatus.TRANSCRIBING), clock,
    )
}

/** "Go ahead. It sends when you pause." is the status of the first listening turn of the first conversation ever. */
class TalkListenHint(seen: Boolean) {
    var seen: Boolean = seen
        private set
    var showing = false
        private set

    /** True when `seen` has just become true (the caller stores it). */
    fun observe(phase: TalkDockView.Phase): Boolean {
        if (phase == TalkDockView.Phase.LISTENING) {
            if (!seen) showing = true
            return false
        }
        return finish()
    }

    fun finish(): Boolean {
        if (!showing) return false
        showing = false
        seen = true
        return true
    }
}

/** Addresses and long secrets never reach a log line or a copied report (upstream VoiceEvents.swift `scrub`). */
object VoiceReport {
    private val address = Regex("""\b(?:https?|wss?)://\S+""", RegexOption.IGNORE_CASE)
    private val bearer = Regex("""\b(bearer|basic)\s+[A-Za-z0-9._~+/=\-]+""", RegexOption.IGNORE_CASE)
    private val keyed = Regex("""\b([A-Za-z_]*(?:token|key|ticket|secret|password|auth|signature|sig)[A-Za-z_]*)=[^\s&'"]+""", RegexOption.IGNORE_CASE)
    private val skKey = Regex("""\bsk-[A-Za-z0-9_\-]{8,}""")
    private val longRun = Regex("""\b[A-Za-z0-9_\-]{32,}\b""")

    fun scrub(text: String, limit: Int = 160): String {
        var value = address.replace(text, "(address)")
        value = bearer.replace(value, "$1 (hidden)")
        value = keyed.replace(value, "$1=(hidden)")
        value = skKey.replace(value, "(hidden)")
        value = longRun.replace(value, "(hidden)")
        return if (value.length > limit) value.take(maxOf(0, limit - 1)) + "…" else value
    }
}
