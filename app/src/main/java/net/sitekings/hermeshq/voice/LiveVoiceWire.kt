package net.sitekings.hermeshq.voice

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.HermesJson

// GPT-Live on the wire (docs/spec/3x-gpt-live.md §3): what the gateway answers, what OpenAI's `oai-events` data channel
// says, and what the phone sends back. Ported from upstream HermesKit/Voice/LiveVoiceWire.swift. Pure: no audio, no
// network, no Android.

/** Which conversation engine a Talk start uses. */
enum class TalkEngine(val raw: String) {
    /** Microphone take → the gateway's speech to text → the turn → the gateway's speech (docs/spec/3x-talk.md). */
    STANDARD("chained"),
    /** OpenAI's full-duplex `gpt-live-1`, which hands every real request to Hermes (`voice.voice_chat_mode: gpt-live`). */
    GPT_LIVE("gpt-live"),
    /** xAI's realtime voice over the add-on's client secret; its `ask_agent` tool is the delegation. Only ever this device's choice. */
    GROK_LIVE("grok-live");

    /** One of the full-duplex engines (the shared [LiveTalkLoop] runs it). */
    val isLive: Boolean get() = this != STANDARD

    /** What Settings and the dock's problem line call it. */
    val title: String get() = when (this) {
        STANDARD -> "Standard"
        GPT_LIVE -> "GPT-Live"
        GROK_LIVE -> "Grok Live"
    }

    companion object {
        fun fromRaw(raw: String?): TalkEngine? = entries.firstOrNull { it.raw == raw }

        /** `voice.voice_chat_mode` as the gateway spells it: `gpt-live` (or `gpt_live`, `gptlive`, `live`), else standard. */
        fun fromMode(mode: String?): TalkEngine {
            val raw = mode.orEmpty().trim().lowercase().replace('_', '-')
            return if (raw in setOf("gpt-live", "gptlive", "live")) GPT_LIVE else STANDARD
        }
    }
}

/** `GET /api/audio/voice-live/status`: non-secret, never contacts OpenAI. */
data class LiveVoiceStatus(
    val mode: TalkEngine,
    /** A key resolves on the gateway. Not proof OpenAI accepts it: the session start says that. */
    val available: Boolean,
    val reason: String? = null,
    val model: String = "gpt-live-1",
    val voice: String = "marin",
) {
    companion object {
        /** Null for anything but an `ok` answer (an older gateway has no route: standard only). */
        fun from(json: JsonElement?): LiveVoiceStatus? {
            val o = json as? JsonObject ?: return null
            if (o["ok"].jsonBool != true) return null
            return LiveVoiceStatus(
                mode = TalkEngine.fromMode(o["mode"].jsonString),
                available = o["available"].jsonBool ?: false,
                reason = o["reason"].jsonString,
                model = o["model"].jsonString ?: "gpt-live-1",
                voice = o["voice"].jsonString ?: "marin",
            )
        }
    }
}

/** One piece of the live transcript (`session.input_transcript.delta` / `session.output_transcript.delta`). */
data class LiveTranscriptFragment(val speaker: Speaker, val text: String, val startMs: Int, val endMs: Int) {
    enum class Speaker { USER, ASSISTANT }
}

/** What the `oai-events` channel says that the phone acts on. Everything else is [Other]. */
sealed class LiveServerEvent {
    data class Started(val sessionId: String?) : LiveServerEvent()
    data class Transcript(val fragment: LiveTranscriptFragment) : LiveServerEvent()
    data class Delegation(val id: String) : LiveServerEvent()
    /** [grok-live] An `ask_agent` call: the request is the tool's argument, not the transcript. */
    data class AskAgent(val callId: String, val request: String) : LiveServerEvent()
    /** The user talked over the voice or the vendor cancelled/truncated its spoken response before it finished. */
    data object BargeIn : LiveServerEvent()
    /** `context_injection_incomplete` (a late append after our own close) is expected noise and is dropped here. */
    data class Error(val message: String) : LiveServerEvent()
    data class Closed(val reason: String, val usageSeconds: Double?) : LiveServerEvent()
    data class Other(val type: String) : LiveServerEvent()

    companion object {
        fun parse(raw: String): LiveServerEvent? {
            val json = runCatching { HermesJson.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return null
            val type = json["type"].jsonString ?: return null
            return when (type) {
                "session.started" -> Started((json["session"] as? JsonObject)?.get("id").jsonString)
                "session.input_transcript.delta", "session.output_transcript.delta" -> Transcript(LiveTranscriptFragment(
                    if (type == "session.input_transcript.delta") LiveTranscriptFragment.Speaker.USER else LiveTranscriptFragment.Speaker.ASSISTANT,
                    json["delta"].jsonString.orEmpty(), int(json["start_ms"]), int(json["end_ms"]),
                ))
                "session.delegation.created" -> {
                    val id = (json["delegation"] as? JsonObject)?.get("id").jsonString
                    if (id.isNullOrEmpty()) Other(type) else Delegation(id)
                }
                "input_audio_buffer.speech_started", "response.cancelled" -> BargeIn
                "response.done" -> {
                    val status = (json["response"] as? JsonObject)?.get("status").jsonString
                    if (status == "cancelled" || status == "incomplete") BargeIn else Other(type)
                }
                "error" -> {
                    val error = json["error"] as? JsonObject
                    if (error?.get("code").jsonString == "context_injection_incomplete") Other(type)
                    else Error(error?.get("message").jsonString ?: "GPT-Live error")
                }
                "session.closed" -> Closed(json["reason"].jsonString ?: "closed", (json["usage"] as? JsonObject)?.get("seconds").jsonNumber)
                else -> Other(type)
            }
        }

        private fun int(value: JsonElement?): Int = value.jsonNumber?.takeIf { it.isFinite() }?.toInt() ?: 0
    }
}

/** How much of the chat seeds a new session. */
data class SeedBudget(val messages: Int, val chars: Int, val perTurn: Int)

object LiveVoiceWire {
    /** OpenAI's cap is 500 tokens per append; ~4 characters a token, with headroom. */
    const val APPEND_CHAR_LIMIT = 1_400
    /** How much of the spoken conversation rides a delegation. */
    const val CONTEXT_WINDOW_MS = 5 * 60_000
    const val CONTEXT_MAX_FRAGMENTS = 80
    /** What a new session is seeded with; a session refused for the wide one is asked for again with the narrow one. */
    val wideSeed = SeedBudget(messages = 40, chars = 12_000, perTurn = 1_500)
    val narrowSeed = SeedBudget(messages = 24, chars = 6_000, perTurn = 1_200)
    val historyMaxMessages: Int get() = wideSeed.messages
    val historyMaxChars: Int get() = wideSeed.chars
    /** The transcript kept in memory. */
    const val TRANSCRIPT_KEEP_LIMIT = 2_000
    const val TRANSCRIPT_KEEP_TRIM_TO = 1_500
    /** `session.close` waits this long for `session.closed` before tearing down. */
    const val CLOSE_TIMEOUT_S = 15.0
    /** ICE gathering is capped; the vendor answers with the candidates it has. */
    const val ICE_GATHER_TIMEOUT_S = 1.5
    /** Once the first candidate is in, the others get this long before the offer goes. */
    const val ICE_GRACE_AFTER_FIRST_S = 0.3
    /** The session POST: the gateway allows 30 s for OpenAI, the desktop 45 s in all. */
    const val SESSION_TIMEOUT_S = 45L
    /** The gateway keeps this much of `voice_context`. */
    const val VOICE_CONTEXT_LIMIT = 6_000
    const val STATUS_PATH = "/api/audio/voice-live/status"
    const val SESSION_PATH = "/api/audio/voice-live/session"

    /** The session POST's body: the offer byte for byte, and the chat's seed when there is one. */
    fun sessionBody(sdp: String, history: JsonArray): JsonObject = buildJsonObject {
        put("sdp", sdp)
        if (history.isNotEmpty()) put("history", history)
    }

    /** The answer's SDP, or null. */
    fun answerSdp(json: JsonElement?): String? {
        val o = json as? JsonObject ?: return null
        if (o["ok"].jsonBool == false) return null
        val transport = o["transport"] as? JsonObject ?: return null
        if (transport["type"].jsonString != "webrtc") return null
        return transport["sdp"].jsonString?.takeIf { it.isNotEmpty() }
    }

    // ---- Sent on the data channel ----

    fun thinking(delegationId: String?, content: String): String? {
        val text = collapse(content).take(APPEND_CHAR_LIMIT)
        if (text.isEmpty()) return null
        return buildJsonObject { put("type", "session.thinking.append"); put("content", text); putId(delegationId) }.toString()
    }

    /** One `session.commentary.append` per chunk: the voice says them aloud, paraphrased. */
    fun commentary(delegationId: String?, content: String): List<String> = chunks(content).map { chunk ->
        buildJsonObject { put("type", "session.commentary.append"); put("content", chunk); putId(delegationId) }.toString()
    }

    fun instructions(content: String): String? {
        val text = content.trim().take(APPEND_CHAR_LIMIT)
        if (text.isEmpty()) return null
        return buildJsonObject { put("type", "session.instructions.append"); put("content", text); put("delegation_id", JsonNull) }.toString()
    }

    fun mute(muted: Boolean): String = buildJsonObject { put("type", if (muted) "session.input_audio.mute" else "session.input_audio.unmute") }.toString()
    const val CLOSE = """{"type":"session.close"}"""

    /** "Respond now": full duplex has no turn boundary to press. */
    const val RESPOND_NOW = "The user has finished speaking. Respond now to what they said."

    /** Interrupt while the voice speaks: there is no "cancel" event in client delegation, so it is told. */
    const val STOP_TALKING = "The user interrupted. Stop speaking now and listen."

    // No bot name in what the voice hears or says: a voice in one bot's chat that names another sounds like a hand-off.
    fun toolNote(tool: String) = "Still working on it ($tool). Not done yet. Say nothing about this unless the user asks."

    /** When the user asks how something is going, only the work itself knows. */
    const val STATUS_FROM_THE_BACKEND = "When the user asks how something is going, what came back, or whether work is " +
        "happening, delegate it: only the work itself knows. Never say something is still pending or being checked " +
        "unless the latest update says so. When a result arrives, say that result briefly in your own words and " +
        "nothing else."

    /** Sent once the session starts: one assistant, first person, no backchannels or narrated waiting. */
    const val QUIET_WHILE_WORKING = "No backchannels: do not say mm-hmm, okay, right or similar while the user is speaking; " +
        "stay silent until they finish. You are one assistant: speak in the first person, as the one doing the work. " +
        "Never speak of anyone else doing it, never name a bot or a helper, and never say you are passing a request on " +
        "or holding for an answer. While the work runs, say at most one short line such as \"Let me look.\", then stay " +
        "silent until the result arrives; if the user speaks meanwhile, answer them directly. Do not narrate progress " +
        "notes or tool names and do not fill silence with small talk. " + STATUS_FROM_THE_BACKEND

    /** Sent with a seeded session: the messages are background only; delegate what it cannot see. */
    const val CHAT_NOTE = "You are joining a chat that is already under way. The messages you were given are background " +
        "only, its latest part, shortened: never recap, summarize or list them. Delegated work has the whole chat and " +
        "everything remembered about the user. When the user refers to anything from before that you cannot see, do " +
        "not ask them to explain it and do not guess: delegate the request as they said it."

    /** Rides every delegation's `voice_context` (model input only), ahead of the spoken exchange. */
    const val SPOKEN_ONLY_NOTE = "(From the app, not said by the user: they are talking with you by voice and are not looking at " +
        "the screen; the app may be closed. Do not ask with a question card or the clarify tool. If you need to know " +
        "something, ask it in your spoken reply in one short sentence, or make the sensible choice and say which you chose.)"

    /** `voice_context` as sent: the note, then the newest of the spoken exchange that fits the gateway's limit. */
    fun voiceContext(exchange: String): String {
        if (exchange.isEmpty()) return SPOKEN_ONLY_NOTE
        return SPOKEN_ONLY_NOTE + "\n" + exchange.takeLast(VOICE_CONTEXT_LIMIT - SPOKEN_ONLY_NOTE.length - 1)
    }

    /** A delegation made before the person had said a word is not run. */
    const val NOBODY_ASKED = "That was not sent: the user has not spoken yet, so nobody asked for it. Do not act on the " +
        "earlier messages. Wait for the person to speak."
    const val NO_SPOKEN_RESULT = "That request finished without a spoken result."
    const val COULD_NOT_REACH = "Sorry, that request didn't go through. Please try again."

    // ---- Shaping ----

    /** A reply in append-sized pieces, cut on sentence ends. */
    fun chunks(text: String, limit: Int = APPEND_CHAR_LIMIT): List<String> {
        val clean = collapse(text)
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= limit) return listOf(clean)
        val out = ArrayList<String>()
        var current = ""
        for (sentence in sentences(clean)) {
            if (sentence.length > limit) {
                if (current.isNotEmpty()) { out.add(current); current = "" }
                sentence.chunked(limit).forEach(out::add)
                continue
            }
            val candidate = if (current.isEmpty()) sentence else "$current $sentence"
            if (candidate.length > limit) { out.add(current); current = sentence } else current = candidate
        }
        if (current.isNotEmpty()) out.add(current)
        return out
    }

    private fun turns(fragments: List<LiveTranscriptFragment>): List<Pair<LiveTranscriptFragment.Speaker, String>> {
        val turns = ArrayList<Pair<LiveTranscriptFragment.Speaker, StringBuilder>>()
        for (f in fragments) {
            val last = turns.lastOrNull()
            if (last != null && last.first == f.speaker) last.second.append(f.text) else turns.add(f.speaker to StringBuilder(f.text))
        }
        return turns.map { it.first to it.second.toString() }
    }

    /**
     * The Hermes turn a delegation becomes: `prompt` is what the person said last (the bubble and the stored row),
     * `context` the recent spoken exchange, which rides the model input only.
     */
    fun delegationPrompt(fragments: List<LiveTranscriptFragment>): Pair<String, String> {
        val turns = turns(fragments)
        val lastUser = turns.lastOrNull { it.first == LiveTranscriptFragment.Speaker.USER }?.let { collapse(it.second) } ?: ""
        val transcript = turns.mapNotNull { (speaker, text) ->
            val words = collapse(text)
            if (words.isEmpty()) null else "${if (speaker == LiveTranscriptFragment.Speaker.USER) "User" else "Voice assistant"}: $words"
        }.joinToString("\n")
        return (if (lastUser.isEmpty()) transcript.takeLast(400) else lastUser) to transcript
    }

    /** The voice's turn this long or longer is an answer, not a backchannel. */
    const val ANSWER_WORDS = 10

    /** What the person asked for: every word they said since the last delegation, joined across the voice's backchannels. */
    fun spokenRequest(heard: List<LiveTranscriptFragment>): String {
        val parts = ArrayList<String>()
        for ((speaker, text) in turns(heard)) {
            val words = collapse(text)
            if (speaker == LiveTranscriptFragment.Speaker.USER) {
                if (words.isNotEmpty()) parts.add(words)
            } else if (words.split(' ').count { it.isNotEmpty() } >= ANSWER_WORDS) {
                parts.clear()
            }
        }
        return parts.joinToString(" ").dropWhile { it in " .,;:!?-–—" }
    }

    /** The recent conversation, oldest first, bounded by time and count. */
    fun contextWindow(transcript: List<LiveTranscriptFragment>): List<LiveTranscriptFragment> {
        val last = transcript.lastOrNull() ?: return emptyList()
        val floor = last.endMs - CONTEXT_WINDOW_MS
        return transcript.filter { it.endMs >= floor }.takeLast(CONTEXT_MAX_FRAGMENTS)
    }

    /** One of the chat's text turns, for the seed. */
    data class Turn(val assistant: Boolean, val text: String)

    /** A new session's seed from the chat's text turns, newest kept first within the budget. */
    fun history(turns: List<Turn>, budget: SeedBudget = wideSeed): JsonArray {
        val out = ArrayList<JsonObject>()
        var left = budget.chars
        for (turn in turns.asReversed()) {
            val text = collapse(turn.text).take(budget.perTurn)
            if (text.isEmpty()) continue
            if (out.size >= budget.messages || left - text.length < 0) break
            left -= text.length
            out.add(0, buildJsonObject {
                put("type", "message")
                put("role", if (turn.assistant) "assistant" else "user")
                put("content", buildJsonArray { add(buildJsonObject { put("type", if (turn.assistant) "output_text" else "input_text"); put("text", text) }) })
            })
        }
        return JsonArray(out)
    }

    // ---- Helpers ----

    fun collapse(text: String): String = text.split(whitespace).filter { it.isNotEmpty() }.joinToString(" ")
    private val whitespace = Regex("\\s+")

    /** Split after `.`, `!` or `?` followed by white space, on collapsed text. */
    fun sentences(text: String): List<String> {
        val out = ArrayList<String>()
        val current = StringBuilder()
        var previous: Char? = null
        for (c in text) {
            if (c == ' ' && previous != null && previous in ".!?") {
                out.add(current.toString()); current.setLength(0)
            } else current.append(c)
            previous = c
        }
        if (current.isNotEmpty()) out.add(current.toString())
        return out
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putId(id: String?) {
        if (id == null) put("delegation_id", JsonNull) else put("delegation_id", id)
    }
}

// Strict JSON readers: a string is only a JSON string, a number only a JSON number (as upstream's JSONValue reads).
internal val JsonElement?.jsonString: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
internal val JsonElement?.jsonBool: Boolean? get() = (this as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
internal val JsonElement?.jsonNumber: Double? get() = (this as? JsonPrimitive)?.takeIf { !it.isString && it.booleanOrNull == null }?.doubleOrNull
