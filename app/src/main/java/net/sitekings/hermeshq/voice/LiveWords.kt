package net.sitekings.hermeshq.voice

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import java.util.concurrent.ConcurrentHashMap

/**
 * Live Words (upstream docs/spec/3x-live-words.md): the words as you speak, shown in the composer while a memo records
 * or a dictation runs, and what gets typed or sent when it settles. A take's sound goes to one listener: Hermes' live
 * speech-to-text socket ([GatewayLiveWords], Words From › Hermes) or this phone's own on-device recognizer
 * ([DeviceLiveWords], Words From › This Phone). Any failure leaves the take to the gateway's transcription after Stop,
 * as before. The words are never logged.
 */
data class LiveWordsText(val settled: String = "", val pending: String = "") {
    val isEmpty: Boolean get() = settled.isBlank() && pending.isBlank()
    /** Everything heard, settled then pending. */
    val all: String get() = listOf(settled, pending).filter { it.isNotBlank() }.joinToString(" ").trim()
}

/** One take's listener. Fed 16 kHz mono 16-bit samples from the capture thread; the words go out on the main thread. */
interface LiveWordsListener {
    fun feed(samples: ShortArray, count: Int)
    /** The take ended: the words it settled on ("" when none; the gateway transcribes the recording then). */
    suspend fun finish(): String
    /** The take was thrown away: nothing is kept. */
    fun cancel()
}

/** Settings › Voice › Words From (`hq.voice.liveWordsSource`, iOS's key and values). */
enum class LiveWordsSource(val raw: String) {
    DEVICE("device"), HERMES("hermes");

    val title: String get() = when (this) { DEVICE -> "This Phone"; HERMES -> "Hermes" }

    companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: DEVICE }
}

object LiveWords {
    const val SAMPLE_RATE = 16_000
    /** The longest a take's end waits for this phone's words; past it the words so far go (iOS's `settleLimit`). */
    const val SETTLE_LIMIT_MS = 1_500L
    const val KEY_ON = "hq.voice.liveWords"
    const val KEY_SOURCE = "hq.voice.liveWordsSource"

    /** Whether this phone can listen on its own (an on-device recognizer that takes our sound: Android 13+). */
    enum class Readiness { READY, UNAVAILABLE }

    private var prefs: SharedPreferences? = null
    private val _on = MutableStateFlow(true)
    private val _source = MutableStateFlow(LiveWordsSource.DEVICE)
    /** Words as You Speak (`hq.voice.liveWords`, on unless turned off). */
    val on: StateFlow<Boolean> = _on
    val source: StateFlow<LiveWordsSource> = _source

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences("hq_voice_prefs", Context.MODE_PRIVATE)
        prefs = p
        _on.value = p.getBoolean(KEY_ON, true)
        _source.value = LiveWordsSource.of(p.getString(KEY_SOURCE, null))
    }

    fun setOn(on: Boolean) { _on.value = on; prefs?.edit()?.putBoolean(KEY_ON, on)?.apply() }
    fun setSource(source: LiveWordsSource) {
        _source.value = source
        prefs?.edit()?.putString(KEY_SOURCE, source.raw)?.apply()
        GatewayWordsMemory.forgetRefusals()
    }

    /** Tests: back to the defaults, nothing stored. */
    fun resetForTests() { prefs = null; _on.value = true; _source.value = LiveWordsSource.DEVICE; GatewayWordsMemory.reset() }

    fun readiness(context: Context): Readiness = if (DeviceLiveWords.available(context)) Readiness.READY else Readiness.UNAVAILABLE

    /** The words row draws the newest two words lighter: the engine may still change them (§4.1). */
    fun split(text: LiveWordsText): Pair<String, String> {
        val words = text.all.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size <= 2) return "" to words.joinToString(" ")
        return words.dropLast(2).joinToString(" ") to words.takeLast(2).joinToString(" ")
    }

    /**
     * The one seam (iOS `LiveWords.listen(hermes:onText:)`): a listener for a memo or a dictation in [link]'s chat, or
     * null when nothing listens (switch off, Hermes said it has no live speech to text, or this phone can't). With
     * Hermes chosen but its Live Transcription off (as its settings say), this phone listens instead.
     */
    fun listen(context: Context, link: GatewayWordsLink?, scope: CoroutineScope, onText: (LiveWordsText) -> Unit): LiveWordsListener? {
        if (!_on.value) return null
        if (_source.value == LiveWordsSource.HERMES && link != null) {
            when {
                link.offered == false -> Unit // falls to this phone below
                GatewayWordsMemory.refused(link.key) -> { GatewayWordsMemory.note(GatewayWordsOutcome.AfterStop(GatewayWordsStop.NoLiveProvider)); return null }
                else -> return GatewayLiveWords(link, scope, onText = onText)
            }
            if (!DeviceLiveWords.available(context)) { GatewayWordsMemory.note(GatewayWordsOutcome.AfterStop(GatewayWordsStop.NotOffered)); return null }
            GatewayWordsMemory.note(GatewayWordsOutcome.Device(GatewayWordsStop.NotOffered))
        }
        if (!DeviceLiveWords.available(context)) return null
        return DeviceLiveWords.start(context, onText)
    }
}

/** The live speech-to-text socket's wire (iOS `GatewayWordsWire`). */
object GatewayWordsWire {
    const val PATH = "/api/audio/transcribe-stream"
    /** The longest the socket may take to open; past it the take has no live words. */
    const val OPEN_LIMIT_MS = 5_000L
    /** The longest Stop waits for Hermes to settle the text; past it the recording is transcribed the old way. */
    const val SETTLE_LIMIT_MS = 5_000L
    /** Sound goes up in pieces of about 100 ms (16-bit mono: two bytes a sample). */
    const val CHUNK_BYTES = LiveWords.SAMPLE_RATE / 10 * 2
    /** A gateway that said it has no live speech to text isn't asked again for this long (or until settings change). */
    const val REFUSAL_LIFETIME_MS = 600_000L

    fun startFrame(sampleRate: Int = LiveWords.SAMPLE_RATE) = "{\"sample_rate\":$sampleRate}"
    const val END_FRAME = "{\"eos\":true}"

    sealed class ServerFrame {
        data class Partial(val text: String) : ServerFrame()
        data class Final(val text: String, val provider: String) : ServerFrame()
        data class Error(val message: String) : ServerFrame()
        object Unknown : ServerFrame()
    }

    fun parse(text: String): ServerFrame {
        val o = runCatching { HermesJson.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return ServerFrame.Unknown
        fun str(key: String) = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return when (str("type")) {
            "partial" -> str("text")?.let { ServerFrame.Partial(it) } ?: ServerFrame.Unknown
            "final" -> ServerFrame.Final((str("transcript") ?: "").trim(), str("provider") ?: "")
            "error" -> ServerFrame.Error(str("message") ?: "")
            else -> ServerFrame.Unknown
        }
    }

    /** A partial is the whole text so far: the words that stood still since the last one are settled. */
    fun text(partial: String, after: String): LiveWordsText {
        val now = partial.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val before = after.split(Regex("\\s+")).filter { it.isNotEmpty() }
        var same = 0
        while (same < now.size && same < before.size && now[same] == before[same]) same++
        // The newest word is never settled: it is the one still being said.
        same = minOf(same, maxOf(0, now.size - 1))
        return LiveWordsText(now.take(same).joinToString(" "), now.drop(same).joinToString(" "))
    }

    /**
     * Whether the gateway's settings say live speech to text can run (`GET /api/config`): null when they don't say.
     * `stt.streaming` is off unless turned on; a provider that only runs on the computer has no live wire.
     */
    fun offered(config: JsonElement?): Boolean? {
        val stt = (config as? JsonObject)?.get("stt") as? JsonObject ?: return null
        if ((stt["enabled"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == false) return false
        val streaming = stt["streaming"] as? JsonPrimitive
        val on = when {
            streaming == null -> false
            streaming.isString -> streaming.content.trim().lowercase() in setOf("true", "1", "yes", "on")
            streaming.booleanOrNull != null -> streaming.booleanOrNull == true
            else -> (streaming.doubleOrNull ?: 0.0) != 0.0
        }
        if (!on) return false
        val provider = ((stt["provider"] as? JsonPrimitive)?.content ?: "").trim().lowercase()
        return provider !in setOf("none", "local", "local_command")
    }
}

/** Why a take's words did not come from Hermes, in words Voice Diagnostics shows. */
sealed class GatewayWordsStop {
    object NotOffered : GatewayWordsStop()
    object NoLiveProvider : GatewayWordsStop()
    object DidNotOpen : GatewayWordsStop()
    object Dropped : GatewayWordsStop()
    object Slow : GatewayWordsStop()
    data class Refused(val said: String) : GatewayWordsStop()

    val words: String get() = when (this) {
        NotOffered -> "Live Transcription is off on Hermes"
        NoLiveProvider -> "Hermes’ speech to text provider has no live transcription"
        DidNotOpen -> "the connection to Hermes didn’t open"
        Dropped -> "the connection to Hermes dropped"
        Slow -> "Hermes took too long to settle the words"
        is Refused -> if (said.isEmpty()) "Hermes couldn’t transcribe live" else "Hermes said: ${VoiceReport.scrub(said.take(160))}"
    }

    companion object {
        fun from(message: String): GatewayWordsStop = if (message.lowercase().contains("no live stt")) NoLiveProvider else Refused(message)
    }
}

/** How the last take that asked Hermes for its words went (Voice Diagnostics reads it). */
sealed class GatewayWordsOutcome {
    data class Hermes(val provider: String) : GatewayWordsOutcome()
    data class Device(val why: GatewayWordsStop) : GatewayWordsOutcome()
    data class AfterStop(val why: GatewayWordsStop) : GatewayWordsOutcome()

    /** Voice Diagnostics' Words as You Speak line for it. */
    val line: String get() = when (this) {
        is Hermes -> if (provider.isEmpty()) "from Hermes" else "from Hermes ($provider)"
        is Device -> "on this phone, not from Hermes: ${why.words}"
        is AfterStop -> "from Hermes after Stop, not as you speak: ${why.words}"
    }
}

/** Gateways that have no live speech to text, and the last outcome. */
object GatewayWordsMemory {
    private val refusals = ConcurrentHashMap<String, Long>()
    @Volatile var last: GatewayWordsOutcome? = null
        private set

    fun refused(key: String, now: Long = System.currentTimeMillis()): Boolean =
        refusals[key]?.let { now - it < GatewayWordsWire.REFUSAL_LIFETIME_MS } ?: false
    fun noteRefusal(key: String, now: Long = System.currentTimeMillis()) { refusals[key] = now }
    fun note(outcome: GatewayWordsOutcome) { last = outcome }
    fun forgetRefusals() = refusals.clear()
    fun reset() { refusals.clear(); last = null }
}

/** The chat's gateway, for one take: how its live speech-to-text socket is opened and what is known about it. */
class GatewayWordsLink(
    /** "<account key>|<profile>": what a "no live speech to text" answer is remembered under. */
    val key: String,
    /** What the gateway's settings say ([GatewayWordsWire.offered]); null when not read yet: it is tried. */
    val offered: Boolean?,
    val open: suspend (GatewayWordsEvents) -> GatewayWordsSocket,
) {
    companion object {
        /** The link for a take in a chat, or null when Words From is this phone (nothing of Hermes is asked then). */
        fun forTake(http: GatewayHttp, profile: String, scope: CoroutineScope): GatewayWordsLink? {
            if (!LiveWords.on.value || LiveWords.source.value != LiveWordsSource.HERMES || http.isDemo) return null
            val p = profile.ifEmpty { null }
            // The settings are read again behind it (kept a minute), so a switch flipped there is known by the next take.
            scope.launch(Dispatchers.IO) { runCatching { VoiceGateway.config(http, p) } }
            return GatewayWordsLink("${http.account.key}|${p.orEmpty()}", VoiceGateway.knownConfig(http, p)?.liveWordsOffered) { events ->
                VoiceGateway.wordsSocket(http, p, events)
            }
        }
    }
}

/** What the socket hears. */
interface GatewayWordsEvents {
    fun onText(text: String)
    /** The socket closed or failed before the take was settled. */
    fun onGone()
}

/** The open socket (OkHttp's WebSocket in the app, a script in tests). Sends never block. */
interface GatewayWordsSocket {
    fun send(text: String): Boolean
    fun send(bytes: ByteArray): Boolean
    fun close()
}
