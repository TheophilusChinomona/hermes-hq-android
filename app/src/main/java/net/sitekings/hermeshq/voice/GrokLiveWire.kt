package net.sitekings.hermeshq.voice

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import net.sitekings.hermeshq.net.HermesJson
import java.net.URI

// Grok Live on the wire (docs/spec/3x-grok-live.md §3): the add-on's two routes, xAI's realtime events, and what the
// phone sends back. Ported from upstream HermesKit/Voice/GrokLiveWire.swift. Pure: no audio, no network. `GrokLiveCalls`
// is the session's own small state; the transport feeds it and does what it says.

/** `GET …/voice/grok-live/status`: whether the add-on can open a Grok Live session for this bot. Never contacts xAI. */
data class GrokLiveStatus(
    val available: Boolean,
    /** "subscription" (SuperGrok / X Premium+ login on the computer) or "api_key". */
    val auth: String? = null,
    val reason: String? = null,
    val model: String? = null,
    val voice: String? = null,
) {
    companion object {
        /** Null for anything but an `ok` answer (an older add-on has no route: 404, standard only). */
        fun from(json: JsonElement?): GrokLiveStatus? {
            val o = json as? JsonObject ?: return null
            if (o["ok"].jsonBool != true) return null
            return GrokLiveStatus(o["available"].jsonBool ?: false, o["auth"].jsonString, o["reason"].jsonString, o["model"].jsonString, o["voice"].jsonString)
        }
    }
}

/**
 * `POST …/voice/grok-live/session`: a short-lived client secret and what the session is set up with. The secret is held
 * in memory for the one socket it opens: never logged, never written anywhere. [toString] leaves it out.
 */
class GrokLiveSession(
    val clientSecret: String,
    val url: String,
    val voice: String?,
    val instructions: String?,
    val auth: String?,
    val expiresAt: Double?,
) {
    override fun toString(): String = "GrokLiveSession(voice=$voice, auth=$auth)"

    companion object {
        const val ALLOWED_HOST = "api.x.ai"

        /** A Grok Live realtime WebSocket URL: `wss://` only, no userinfo, host `api.x.ai`, no port other than 443. */
        fun isAllowedUrl(raw: String): Boolean {
            val uri = runCatching { URI(raw) }.getOrNull() ?: return false
            if (uri.rawUserInfo != null) return false
            val scheme = uri.scheme?.lowercase() ?: return false
            val host = uri.host?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
            if (scheme != "wss" || host != ALLOWED_HOST) return false
            if (uri.port != -1 && uri.port != 443) return false
            return true
        }

        fun from(json: JsonElement?): GrokLiveSession? {
            val o = json as? JsonObject ?: return null
            if (o["ok"].jsonBool == false) return null
            val secret = (o["client_secret"].jsonString ?: (o["client_secret"] as? JsonObject)?.get("value").jsonString)?.takeIf { it.isNotEmpty() } ?: return null
            val url = o["url"].jsonString ?: return null
            if (!isAllowedUrl(url)) return null
            return GrokLiveSession(secret, url, o["voice"].jsonString, o["instructions"].jsonString, o["auth"].jsonString, o["expires_at"].jsonNumber)
        }
    }
}

/** What xAI's realtime socket says that the phone acts on. Everything else is [Other]. */
sealed class GrokServerEvent {
    data object SessionCreated : GrokServerEvent()
    data object SessionUpdated : GrokServerEvent()
    /** The person's words: `final` is the whole item's transcript (`.completed`), else a piece of it. */
    data class InputTranscript(val itemId: String, val text: String, val final: Boolean) : GrokServerEvent()
    data class OutputTranscript(val text: String) : GrokServerEvent()
    class Audio(val pcm: ByteArray) : GrokServerEvent() {
        override fun equals(other: Any?) = other is Audio && other.pcm.contentEquals(pcm)
        override fun hashCode() = pcm.contentHashCode()
        override fun toString() = "Audio(${pcm.size} bytes)"
    }
    data object SpeechStarted : GrokServerEvent()
    data object ResponseCreated : GrokServerEvent()
    data object ResponseDone : GrokServerEvent()
    data class FunctionCall(val callId: String, val name: String, val arguments: String) : GrokServerEvent()
    data class Error(val message: String, val code: String?) : GrokServerEvent()
    data object Ping : GrokServerEvent()
    data class Other(val type: String) : GrokServerEvent()

    companion object {
        fun parse(raw: String, decode: (String) -> ByteArray? = ::base64): GrokServerEvent? {
            val json = runCatching { HermesJson.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return null
            val type = json["type"].jsonString ?: return null
            return when (type) {
                "session.created" -> SessionCreated
                "session.updated" -> SessionUpdated
                "conversation.item.input_audio_transcription.delta", "conversation.item.input_audio_transcription.updated" ->
                    InputTranscript(json["item_id"].jsonString.orEmpty(), json["delta"].jsonString ?: json["transcript"].jsonString.orEmpty(), false)
                "conversation.item.input_audio_transcription.completed" ->
                    InputTranscript(json["item_id"].jsonString.orEmpty(), json["transcript"].jsonString.orEmpty(), true)
                "response.output_audio_transcript.delta", "response.audio_transcript.delta" -> OutputTranscript(json["delta"].jsonString.orEmpty())
                "response.output_audio.delta", "response.audio.delta" -> {
                    val data = json["delta"].jsonString?.let(decode)
                    if (data == null || data.isEmpty()) Other(type) else Audio(data)
                }
                "input_audio_buffer.speech_started" -> SpeechStarted
                "response.created" -> ResponseCreated
                "response.done", "response.cancelled" -> ResponseDone
                "response.function_call_arguments.done" -> {
                    val id = json["call_id"].jsonString
                    if (id.isNullOrEmpty()) Other(type) else FunctionCall(id, json["name"].jsonString.orEmpty(), json["arguments"].jsonString.orEmpty())
                }
                "error" -> {
                    val error = json["error"] as? JsonObject
                    val message = error?.get("message").jsonString ?: json["message"].jsonString ?: "Grok Live error"
                    val code = error?.get("code").jsonString ?: error?.get("type").jsonString
                    // A barge-in's `response.cancel` that lands after the response ended is expected noise.
                    if (GrokLiveWire.isBenignError(message, code)) Other(type) else Error(message, code)
                }
                "ping" -> Ping
                else -> Other(type)
            }
        }

        private fun base64(text: String): ByteArray? = runCatching { java.util.Base64.getDecoder().decode(text) }.getOrNull()
    }
}

object GrokLiveWire {
    const val ROUTE = "/api/plugins/hermes-hq-push/voice/grok-live"
    const val STATUS_PATH = "$ROUTE/status"
    const val SESSION_PATH = "$ROUTE/session"
    /** The session POST asks the add-on, which asks xAI for a client secret. */
    const val SESSION_TIMEOUT_S = 30L
    /** The socket's first word (`session.created`) must come within this. */
    const val OPEN_TIMEOUT_S = 15.0
    /** xAI's confirmation of the setup (`session.updated`) must come within this, or the standard engine takes over. */
    const val SETUP_TIMEOUT_S = 5.0
    const val SETUP_TIMEOUT_REASON = "Grok Live didn’t confirm the voice setup."
    const val SAMPLE_RATE = 24_000
    /** The answer a function call returns is kept under this many characters. */
    const val ANSWER_LIMIT = 4_000
    const val TOOL_NAME = "ask_agent"
    /** The WebSocket subprotocol that carries the client secret. */
    fun subprotocol(secret: String) = "xai-client-secret.$secret"

    // ---- Sent ----

    /** Added to the add-on's instructions in every session: the voice and its tool are one assistant. */
    const val ONE_VOICE_NOTE = "You are one assistant: speak in the first person. Your tool is how you do the work: " +
        "you look things up, act on the person's files and accounts, and remember. Never speak of anyone else doing " +
        "it, never name a bot or a helper, and never say you are passing a request on or holding for an answer. " +
        "No backchannels while the person speaks. While your tool works, say at most one short line such as " +
        "\"Let me look.\", then stay silent; if the person speaks meanwhile, answer them directly. When your tool " +
        "returns, say that result briefly in your own words and nothing else."

    /** [LiveVoiceWire.CHAT_NOTE] in Grok's words (it has a tool, not a delegation), added when the session is seeded. */
    const val CHAT_NOTE = "You are joining a chat that is already under way. The messages you were given are background " +
        "only, its latest part, shortened: never recap, summarize or list them. Your tool has the whole chat and " +
        "everything remembered about the person. When the person refers to anything from before that you cannot see, " +
        "do not ask them to explain it and do not guess: use your tool with their request as they said it."

    const val TOOL_DESCRIPTION = "How you do the real work: look things up, act on the person's files and accounts, and " +
        "remember. Pass the person's request in their own words. Returns the result for you to say."

    fun sessionUpdate(voice: String?, instructions: String?, seeded: Boolean = false): String {
        val text = listOf(instructions.orEmpty(), ONE_VOICE_NOTE, if (seeded) CHAT_NOTE else "").filter { it.isNotEmpty() }.joinToString("\n\n")
        return buildJsonObject {
            put("type", "session.update")
            putJsonObject("session") {
                putJsonObject("turn_detection") { put("type", "server_vad") }
                putJsonObject("audio") {
                    putJsonObject("input") { putJsonObject("format") { put("type", "audio/pcm"); put("rate", SAMPLE_RATE) } }
                    putJsonObject("output") { putJsonObject("format") { put("type", "audio/pcm"); put("rate", SAMPLE_RATE) } }
                }
                putJsonArray("tools") {
                    add(buildJsonObject {
                        put("type", "function")
                        put("name", TOOL_NAME)
                        put("description", TOOL_DESCRIPTION)
                        putJsonObject("parameters") {
                            put("type", "object")
                            putJsonObject("properties") {
                                putJsonObject("request") { put("type", "string"); put("description", "The full request in the person's words") }
                            }
                            putJsonArray("required") { add("request") }
                        }
                    })
                }
                if (!voice.isNullOrEmpty()) put("voice", voice)
                put("instructions", text)
            }
        }.toString()
    }

    /** The chat's seed ([LiveVoiceWire.history]'s message items), one `conversation.item.create` each. */
    fun historyItems(history: JsonArray): List<String> = history.map { item ->
        buildJsonObject { put("type", "conversation.item.create"); put("item", item) }.toString()
    }

    fun append(pcm: ByteArray, encode: (ByteArray) -> String = { java.util.Base64.getEncoder().encodeToString(it) }): String =
        buildJsonObject { put("type", "input_audio_buffer.append"); put("audio", encode(pcm)) }.toString()

    /** The answer to an `ask_agent` call (`output` is a JSON string). An answer carries [SAY_RESULT_NOTE] unless another note is given. */
    fun functionOutput(callId: String, answer: String, note: String? = null): String {
        val cut = answer.take(ANSWER_LIMIT)
        val output = buildJsonObject {
            put("answer", cut)
            (note ?: if (cut.isEmpty()) null else SAY_RESULT_NOTE)?.let { put("note", it) }
        }.toString()
        return buildJsonObject {
            put("type", "conversation.item.create")
            putJsonObject("item") { put("type", "function_call_output"); put("call_id", callId); put("output", output) }
        }.toString()
    }

    /** News the person did not ask for this moment (a bot's message, a finished job), told as the voice's own. */
    fun agentSays(text: String): String {
        val words = LiveVoiceWire.collapse(text).take(ANSWER_LIMIT)
        return buildJsonObject {
            put("type", "conversation.item.create")
            putJsonObject("item") {
                put("type", "message"); put("role", "user")
                putJsonArray("content") {
                    add(buildJsonObject {
                        put("type", "input_text")
                        put("text", "(Not from the person — news from your own work:) $words. Tell the person this briefly, as your own news.")
                    })
                }
            }
        }.toString()
    }

    /** A response that may not call `ask_agent` (the answer to a call nobody asked for). */
    const val RESPONSE_WITHOUT_TOOLS = """{"type":"response.create","response":{"tool_choice":"none"}}"""

    const val NOBODY_ASKED_NOTE = "Not sent: the person has not spoken yet, so nobody asked for this. Do not act on the earlier messages. Wait for the person to speak."

    fun responseCreate(instructions: String? = null): String {
        if (instructions.isNullOrEmpty()) return """{"type":"response.create"}"""
        return buildJsonObject { put("type", "response.create"); putJsonObject("response") { put("instructions", instructions) } }.toString()
    }

    const val RESPONSE_CANCEL = """{"type":"response.cancel"}"""

    /** A cancel with nothing to cancel: the voice had already stopped. */
    fun isBenignError(message: String, code: String?): Boolean =
        code == "response_cancel_not_active" || message.contains("no active response", ignoreCase = true)

    // Notes inside a function output (never naming a bot).
    const val SAY_RESULT_NOTE = "Say this result only, briefly, in your own words. Do not recap or list earlier messages."
    const val NO_WORDS_NOTE = "That finished without a reply."
    const val NOT_SENT_NOTE = "The request didn't go through. Tell the person to try again."
    const val REPLACED_NOTE = "Replaced by the person's newer request."

    /** `{"request": "..."}` → the request, collapsed; null when unreadable or empty. */
    fun request(fromArguments: String): String? {
        val o = runCatching { HermesJson.parseToJsonElement(fromArguments) }.getOrNull() as? JsonObject ?: return null
        val words = LiveVoiceWire.collapse(o["request"].jsonString ?: return null)
        return words.ifEmpty { null }
    }
}

/** What the transport does with an event or a request of the loop. */
sealed class GrokAction {
    data class Event(val event: LiveServerEvent) : GrokAction()
    data class Send(val raw: String) : GrokAction()
    class Play(val pcm: ByteArray) : GrokAction() {
        override fun equals(other: Any?) = other is Play && other.pcm.contentEquals(pcm)
        override fun hashCode() = pcm.contentHashCode()
    }
    /** Stop the voice's audio now and drop what is queued (the person spoke over it). */
    data object FlushPlayback : GrokAction()
}

/** The session's own bookkeeping, apart from audio and the socket (tests drive it directly). */
class GrokLiveCalls {
    /** `ask_agent` calls waiting for their output, oldest first. */
    val open = ArrayList<String>()
    var responseInFlight = false
    var ready = false
    /** The person has been heard (xAI's speech start, or their words): until then no call reaches the bot. */
    var personSpoke = false
    /** The person's words per input item so far (deltas), so a `.completed` adds only what is new. */
    private val heardItems = HashMap<String, String>()

    /** A server event: what the transport should do. [ms] is the session's clock, for the transcript's times. */
    fun receive(event: GrokServerEvent, ms: Int): List<GrokAction> = when (event) {
        GrokServerEvent.SessionCreated, is GrokServerEvent.Other, GrokServerEvent.Ping -> emptyList()
        GrokServerEvent.SessionUpdated -> if (ready) emptyList() else { ready = true; listOf(GrokAction.Event(LiveServerEvent.Started(null))) }
        is GrokServerEvent.InputTranscript -> {
            val before = heardItems[event.itemId].orEmpty()
            var piece: String
            if (event.final) {
                piece = if (event.text.startsWith(before)) event.text.substring(before.length) else if (before.isEmpty()) event.text else ""
                heardItems.remove(event.itemId)
                if (!piece.endsWith(" ")) piece += " "
            } else {
                piece = event.text
                heardItems[event.itemId] = before + event.text
            }
            if (piece.trim().isEmpty()) emptyList() else {
                personSpoke = true
                listOf(GrokAction.Event(LiveServerEvent.Transcript(LiveTranscriptFragment(LiveTranscriptFragment.Speaker.USER, piece, ms, ms))))
            }
        }
        is GrokServerEvent.OutputTranscript -> if (event.text.isEmpty()) emptyList()
            else listOf(GrokAction.Event(LiveServerEvent.Transcript(LiveTranscriptFragment(LiveTranscriptFragment.Speaker.ASSISTANT, event.text, ms, ms))))
        is GrokServerEvent.Audio -> listOf(GrokAction.Play(event.pcm))
        GrokServerEvent.SpeechStarted -> {
            personSpoke = true
            // Barge-in: the voice stops at once, here and at xAI.
            buildList { add(GrokAction.FlushPlayback); if (responseInFlight) add(GrokAction.Send(GrokLiveWire.RESPONSE_CANCEL)) }
        }
        GrokServerEvent.ResponseCreated -> { responseInFlight = true; emptyList() }
        GrokServerEvent.ResponseDone -> { responseInFlight = false; emptyList() }
        is GrokServerEvent.FunctionCall -> when {
            event.name != GrokLiveWire.TOOL_NAME -> listOf(
                GrokAction.Send(GrokLiveWire.functionOutput(event.callId, "", "No such tool.")), GrokAction.Send(GrokLiveWire.responseCreate()),
            )
            // Nothing is handed to the bot before the person has said a word: a voice seeded with the chat took the
            // chat's last request for a new one.
            !personSpoke -> listOf(
                GrokAction.Send(GrokLiveWire.functionOutput(event.callId, "", GrokLiveWire.NOBODY_ASKED_NOTE)), GrokAction.Send(GrokLiveWire.RESPONSE_WITHOUT_TOOLS),
            )
            else -> {
                // A newer request supersedes the open one (the loop does the same with the chat's turn).
                val actions = open.map { GrokAction.Send(GrokLiveWire.functionOutput(it, "", GrokLiveWire.REPLACED_NOTE)) }.toMutableList<GrokAction>()
                open.clear(); open.add(event.callId)
                actions.add(GrokAction.Event(LiveServerEvent.AskAgent(event.callId, GrokLiveWire.request(event.arguments).orEmpty())))
                actions
            }
        }
        is GrokServerEvent.Error -> listOf(GrokAction.Event(LiveServerEvent.Error(event.message)))
    }

    /** The loop's speak: an open call's answer, else news from the agent. */
    fun speak(delegationId: String?, text: String): List<GrokAction> {
        if (delegationId != null && open.remove(delegationId)) {
            val output = if (text == LiveVoiceWire.COULD_NOT_REACH) GrokLiveWire.functionOutput(delegationId, "", GrokLiveWire.NOT_SENT_NOTE)
                else GrokLiveWire.functionOutput(delegationId, text)
            return listOf(GrokAction.Send(output), GrokAction.Send(GrokLiveWire.responseCreate()))
        }
        if (LiveVoiceWire.collapse(text).isEmpty()) return emptyList()
        return listOf(GrokAction.Send(GrokLiveWire.agentSays(text)), GrokAction.Send(GrokLiveWire.responseCreate()))
    }

    /** The loop's think: only "ended without words" answers the call; progress notes stay out of Grok's ears. */
    fun think(delegationId: String?, text: String): List<GrokAction> {
        if (text != LiveVoiceWire.NO_SPOKEN_RESULT || delegationId == null || !open.remove(delegationId)) return emptyList()
        return listOf(GrokAction.Send(GrokLiveWire.functionOutput(delegationId, "", GrokLiveWire.NO_WORDS_NOTE)), GrokAction.Send(GrokLiveWire.responseCreate()))
    }

    /** The loop's instruct: Send Now asks for a response, Interrupt cancels one; GPT-Live's own notes are not sent. */
    fun instruct(text: String): List<GrokAction> = when (text) {
        LiveVoiceWire.QUIET_WHILE_WORKING, LiveVoiceWire.CHAT_NOTE -> emptyList()
        LiveVoiceWire.STOP_TALKING -> listOf(GrokAction.FlushPlayback, GrokAction.Send(GrokLiveWire.RESPONSE_CANCEL))
        else -> listOf(GrokAction.Send(GrokLiveWire.responseCreate(text)))
    }
}

/** What one Grok Live session got through, for the Recent Audio Events: each stage the first time it is reached. */
class GrokLiveStages {
    var confirmedMs: Int? = null
    /** Microphone pieces sent to xAI, and those dropped because the setup was not confirmed yet. */
    var sent = 0
    var held = 0
    var flushes = 0
    var firstAudioMs: Int? = null
    var audioChunks = 0
    var firstHeardMs: Int? = null
    var firstReplyWordsMs: Int? = null
    var firstToolMs: Int? = null
    var toolCalls = 0
    var errors = 0

    fun note(event: GrokServerEvent, ms: Int): String? = when (event) {
        GrokServerEvent.SessionUpdated -> if (confirmedMs != null) null else { confirmedMs = ms; "grok-live setup confirmed at $ms ms" }
        is GrokServerEvent.Audio -> {
            audioChunks += 1
            if (firstAudioMs != null) null else { firstAudioMs = ms; "grok-live first voice audio back at $ms ms" }
        }
        is GrokServerEvent.InputTranscript -> if (firstHeardMs != null || event.text.trim().isEmpty()) null
            else { firstHeardMs = ms; "grok-live first words heard at $ms ms" }
        is GrokServerEvent.OutputTranscript -> if (firstReplyWordsMs != null || event.text.isEmpty()) null
            else { firstReplyWordsMs = ms; "grok-live first reply words at $ms ms" }
        is GrokServerEvent.FunctionCall -> {
            toolCalls += 1
            if (firstToolMs != null) null
            else { firstToolMs = ms; "grok-live first tool call (${if (event.name == GrokLiveWire.TOOL_NAME) event.name else "other"}) at $ms ms, handed to the bot" }
        }
        is GrokServerEvent.Error -> { errors += 1; null }
        else -> null
    }

    fun summary(ready: Boolean): String {
        fun at(ms: Int?) = ms?.let { "$it ms" } ?: "never"
        return "setup confirmed ${if (ready) at(confirmedMs) else "no"}, mic pieces sent $sent (held before setup $held), " +
            "voice audio back $audioChunks (first ${at(firstAudioMs)}), words heard first ${at(firstHeardMs)}, " +
            "reply words first ${at(firstReplyWordsMs)}, tool calls $toolCalls (first ${at(firstToolMs)}), errors $errors" +
            (if (flushes > 0) ", voice cut off $flushes" else "")
    }
}
