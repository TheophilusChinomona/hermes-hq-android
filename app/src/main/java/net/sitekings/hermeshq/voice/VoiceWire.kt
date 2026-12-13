package net.sitekings.hermeshq.voice

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.str
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// The voice wire's pure parts (docs/spec/3x-talk.md §3), ported from upstream HermesKit/Voice/VoiceGateway.swift
// (`VoiceWire`) and VoiceEvents.swift. Paths, frames, leases, clip kinds and the diagnostics log; no network here.

/** A voice failure: one line for the person, and a scrubbed detail for Copy Details. */
class VoiceFailure(val reason: String, val detail: String? = null) : Exception(reason)

object VoiceWire {
    const val SPEAK_STREAM = "/api/audio/speak-stream"
    const val SPEAK = "/api/audio/speak"
    const val TRANSCRIBE = "/api/audio/transcribe"
    /** One PCM frame is small; a message this large is not speech. */
    const val MAX_MESSAGE = 4 * 1024 * 1024
    const val TRANSCRIBE_TIMEOUT_S = 45L
    const val SPEAK_TIMEOUT_S = 60L
    const val LEASE_TIMEOUT_S = 180L
    /** New reply text reaches the speech socket at most this often. */
    const val FEED_INTERVAL_MS = 150L
    /** After `done`, a stream that says nothing at all for this long is spoken clip by clip instead. */
    const val START_TIMEOUT_MS = 10_000L
    /** After `done`: no audio and no `end` for this long ends the reply. */
    const val STALL_TIMEOUT_MS = 15_000L
    /** The one wait before the phone's voice takes over from a computer that has said nothing (§7.7). */
    const val PHONE_VOICE_AFTER_MS = 20_000L

    enum class Lease(val raw: String) { CONVERSATION("conversation"), READ_ALOUD("read-aloud"), VOICE_INPUT("voice-input") }
    enum class LeaseKind(val raw: String) { TTS("tts"), STT("stt") }

    fun leaseName(lease: Lease, installId: String) = "hqnative:${lease.raw}:$installId"

    fun leaseBody(active: Boolean, name: String): JsonObject = buildJsonObject { put("active", active); put("lease", name) }

    fun profileQuery(profile: String?): List<Pair<String, String>> =
        if (profile.isNullOrEmpty()) emptyList() else listOf("profile" to profile)

    /** `ws(s)://<host>/<prefix>/api/audio/…?profile=<p>&ticket=<t>`: the gateway's own scheme, its path prefix kept. */
    fun socketUrl(httpUrl: String): String? = when {
        httpUrl.startsWith("https://") -> "wss://" + httpUrl.removePrefix("https://")
        httpUrl.startsWith("http://") -> "ws://" + httpUrl.removePrefix("http://")
        else -> null
    }

    // ---- Clips ----

    private val playable = setOf("audio/mpeg", "audio/wav", "audio/x-wav", "audio/flac", "audio/mp4", "audio/aac", "audio/ogg", "audio/opus")

    private fun bare(mime: String) = mime.substringBefore(';').trim().lowercase()

    fun canPlay(mime: String): Boolean = bare(mime) in playable

    fun unplayable(mime: String): String =
        "Your gateway’s voice uses a format this phone can’t play (${mime.ifEmpty { "unknown" }}). Pick another Text to Speech provider in Settings › Voice."

    fun fileExtension(mime: String): String = when (bare(mime)) {
        "audio/mpeg" -> "mp3"
        "audio/wav", "audio/x-wav" -> "wav"
        "audio/flac" -> "flac"
        "audio/aac" -> "aac"
        "audio/ogg", "audio/opus" -> "ogg"
        else -> "m4a"
    }

    /** `data:<mime>;base64,<bytes>` → the bytes and the mime named in the URL. */
    fun decodeDataUrl(url: String): Pair<ByteArray, String>? {
        if (!url.startsWith("data:")) return null
        val comma = url.indexOf(',')
        if (comma < 0) return null
        val head = url.substring(5, comma)
        if (!head.endsWith(";base64")) return null
        val bytes = runCatching { java.util.Base64.getMimeDecoder().decode(url.substring(comma + 1)) }.getOrNull() ?: return null
        if (bytes.isEmpty()) return null
        return bytes to head.removeSuffix(";base64")
    }

    // ---- The speech socket's frames ----

    fun textFrame(text: String): String = buildJsonObject { put("text", text) }.toString()
    const val DONE_FRAME = "{\"done\":true}"
    const val STOP_FRAME = "{\"stop\":true}"

    sealed class ServerFrame {
        data class Start(val sampleRate: Int, val channels: Int) : ServerFrame()
        object End : ServerFrame()
        object Fallback : ServerFrame()
        object Unknown : ServerFrame()
    }

    /** A text frame from the server. A `start` with a rate or channel count no phone could play is `Unknown`. */
    fun parse(text: String): ServerFrame {
        val o = runCatching { HermesJson.parseToJsonElement(text) }.getOrNull().asObj() ?: return ServerFrame.Unknown
        return when (o.str("type")) {
            "start" -> {
                val rate = o.double("sample_rate") ?: 24_000.0
                val channels = o.int("channels") ?: 1
                if (rate < 8_000 || rate > 96_000 || channels < 1 || channels > 2) ServerFrame.Unknown
                else ServerFrame.Start(rate.toInt(), channels)
            }
            "end" -> ServerFrame.End
            "fallback" -> ServerFrame.Fallback
            else -> ServerFrame.Unknown
        }
    }

    /** The gateway's own reason from an error answer, word for word, else the status in plain words. */
    fun failure(error: Throwable, doing: String): VoiceFailure {
        if (error is VoiceFailure) return error
        if (error is GatewayError) {
            val body = error.body
            if (error.status != null) {
                val parsed = body?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() }.asObj()
                val said = parsed?.let { it.str("detail") ?: it.str("error") }
                val detail = "HTTP ${error.status}" + (body?.take(600)?.takeIf { it.isNotEmpty() }?.let { "\n" + VoiceReport.scrub(it) } ?: "")
                if (!said.isNullOrEmpty()) return VoiceFailure(said, detail)
                return VoiceFailure("Couldn’t $doing. Your gateway answered ${error.status}.", detail)
            }
            if (error.code == "unreachable" || error.code == "timeout") {
                return VoiceFailure("The computer running Hermes isn’t reachable right now. Try again when it reconnects.", error.code)
            }
            return VoiceFailure(error.friendly.ifEmpty { "Couldn’t $doing." }, error.code)
        }
        if (error is java.io.IOException) {
            return VoiceFailure("The computer running Hermes isn’t reachable right now. Try again when it reconnects.", error.javaClass.simpleName)
        }
        return VoiceFailure("Couldn’t $doing. Check your connection, then try again.", error.javaClass.simpleName)
    }

    /** `{"data_url":"data:<mime>;base64,…","mime_type":"<mime>"}` as one JSON body, built from a file. */
    fun transcribeBody(bytes: ByteArray, mime: String): JsonObject = buildJsonObject {
        put("data_url", JsonPrimitive("data:$mime;base64," + java.util.Base64.getEncoder().encodeToString(bytes)))
        put("mime_type", mime)
    }
}

/** One line of the voice log (§9.4): never the words that were said, never an address, never a token. */
data class VoiceEvent(val at: Long, val text: String)

/** The last 30 audio events, newest first, and the diagnostics report. */
object VoiceEvents {
    private const val KEEP = 30
    private val lock = Any()
    private val events = ArrayDeque<VoiceEvent>()
    @Volatile var listener: (() -> Unit)? = null

    fun note(text: String, at: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            events.addFirst(VoiceEvent(at, VoiceReport.scrub(text)))
            while (events.size > KEEP) events.removeLast()
        }
        listener?.invoke()
    }

    fun recent(): List<VoiceEvent> = synchronized(lock) { events.toList() }

    fun clearForTests() = synchronized(lock) { events.clear() }

    fun time(at: Long, zone: TimeZone = TimeZone.getDefault()): String =
        SimpleDateFormat("HH:mm:ss", Locale.US).apply { timeZone = zone }.format(Date(at))

    fun stamp(at: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(at))

    fun line(e: VoiceEvent, zone: TimeZone = TimeZone.getDefault()) = "${time(e.at, zone)}  ${e.text}"

    /** The plain-text report Copy Report copies (§9.4). */
    fun report(
        appName: String, version: String, build: String, device: String, system: String, now: Long,
        rows: List<Pair<String, String>>, test: String?, events: List<VoiceEvent>, zone: TimeZone = TimeZone.getDefault(),
    ): String {
        val lines = arrayListOf("$appName voice diagnostics", "Time: ${stamp(now)}", "App: $appName $version ($build) · $device · $system")
        rows.forEach { (n, v) -> lines.add("$n: $v") }
        if (!test.isNullOrEmpty()) lines.add("Test: $test")
        lines.add("Recent audio events:")
        if (events.isEmpty()) lines.add("  None yet.") else events.forEach { lines.add("  ${time(it.at, zone)} ${it.text}") }
        return lines.joinToString("\n")
    }

    /** Copy Details: the text, then the recent voice events (newest last). */
    fun copyText(text: String, events: List<VoiceEvent>, zone: TimeZone = TimeZone.getDefault()): String {
        if (events.isEmpty()) return text
        return (listOf(text, "Recent voice events:") + events.reversed().map { "  ${line(it, zone)}" }).joinToString("\n")
    }
}

/**
 * Keeps the screen awake while voice needs it (§10.2): ref-counted holds; [writer] is called only when the number of
 * holds crosses zero. Capped holds end by themselves; `appLeftScreen` releases the capped ones.
 */
class KeepAwakeHolds(private val now: () -> Long = System::currentTimeMillis, private val writer: (Boolean) -> Unit) {
    private val holds = HashMap<String, Long?>()
    private var on = false

    val count: Int get() { expire(); return holds.size }

    fun hold(owner: String, capMs: Long? = null) {
        holds[owner] = capMs?.let { now() + it }
        VoiceEvents.note("keep-awake hold: ${owner.substringBefore(':')}")
        sync()
    }

    fun release(owner: String) {
        holds.remove(owner)
        sync()
    }

    fun appLeftScreen() {
        holds.entries.removeAll { it.value != null }
        sync()
    }

    fun expire() {
        val t = now()
        if (holds.entries.removeAll { (_, until) -> until != null && until <= t }) sync()
    }

    private fun sync() {
        val want = holds.isNotEmpty()
        if (want != on) { on = want; writer(want) }
    }
}
