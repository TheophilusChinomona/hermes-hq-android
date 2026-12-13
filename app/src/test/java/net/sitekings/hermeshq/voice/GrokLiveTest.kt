package net.sitekings.hermeshq.voice

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.voice.LiveTalkEffect as E
import net.sitekings.hermeshq.voice.LiveTalkInput as I
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** Ported from upstream Tests/Talk/GrokLiveTests.swift (docs/spec/3x-grok-live.md): the wire, the calls, the loop, the stages. */
private fun json(raw: String): JsonElement? = runCatching { HermesJson.parseToJsonElement(raw) }.getOrNull()
private fun JsonElement?.at(vararg path: Any): JsonElement? {
    var v = this
    for (p in path) v = when (p) {
        is Int -> (v as? kotlinx.serialization.json.JsonArray)?.getOrNull(p)
        else -> (v as? JsonObject)?.get(p as String)
    }
    return v
}
private fun JsonElement?.str(vararg path: Any): String? = (at(*path) as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
private fun sends(actions: List<GrokAction>): List<JsonElement> = actions.mapNotNull { (it as? GrokAction.Send)?.raw?.let(::json) }

private const val SESSION_ANSWER = """{"ok":true,"client_secret":"sec_1","expires_at":1790000000,"auth":"subscription","url":"wss://api.x.ai/v1/realtime?model=m","model":"m","voice":"eve","instructions":"You are Ivy's voice."}"""

class GrokLiveWireTest {
    @Test fun statusIsReadOnlyFromAnOkAnswer() {
        assertEquals(GrokLiveStatus(true, "subscription", null, "m", "eve"), GrokLiveStatus.from(json("""{"ok":true,"available":true,"auth":"subscription","model":"m","voice":"eve"}""")))
        val off = GrokLiveStatus.from(json("""{"ok":true,"available":false,"auth":null,"reason":"no_credentials"}"""))
        assertTrue(off?.available == false && off.reason == "no_credentials" && off.auth == null)
        assertNull(GrokLiveStatus.from(json("""{"detail":"Not Found"}""")))
        assertNull(GrokLiveStatus.from(null))
    }

    @Test fun theSessionNeedsASecretAndASocketAddress() {
        val session = GrokLiveSession.from(json(SESSION_ANSWER))!!
        assertEquals("sec_1", session.clientSecret)
        assertEquals("wss://api.x.ai/v1/realtime?model=m", session.url)
        assertTrue(session.voice == "eve" && session.instructions == "You are Ivy's voice." && session.auth == "subscription")
        assertFalse("the secret never shows in a log line", session.toString().contains("sec_1"))
        assertNull(GrokLiveSession.from(json("""{"ok":true,"client_secret":"s","url":"https://x"}""")))
        assertNull(GrokLiveSession.from(json("""{"ok":true,"url":"wss://x"}""")))
        assertNull(GrokLiveSession.from(json("""{"detail":"no_credentials"}""")))
        assertEquals("xai-client-secret.sec_1", GrokLiveWire.subprotocol("sec_1"))
        assertEquals("sec_2", GrokLiveSession.from(json("""{"ok":true,"client_secret":{"value":"sec_2"},"url":"wss://api.x.ai/v1/realtime"}"""))?.clientSecret)
    }

    @Test fun theSecretGoesOnlyToXAIsSocket() {
        assertTrue(GrokLiveSession.isAllowedUrl("wss://api.x.ai/v1/realtime"))
        assertTrue(GrokLiveSession.isAllowedUrl("wss://API.X.AI:443/v1/realtime"))
        for (bad in listOf("ws://api.x.ai/v1/realtime", "wss://evil.example/v1", "wss://user:pw@api.x.ai/v1", "wss://api.x.ai:8443/v1",
            "wss://api.x.ai.evil.example/v1", "https://api.x.ai/v1", "not a url")) assertFalse(bad, GrokLiveSession.isAllowedUrl(bad))
    }

    @Test fun theSessionUpdateCarriesTheToolAndTheAudioFormat() {
        val update = json(GrokLiveWire.sessionUpdate("eve", "Be brief."))
        assertEquals("session.update", update.str("type"))
        val session = update.at("session")
        assertEquals("eve", session.str("voice"))
        assertEquals("Be brief.\n\n" + GrokLiveWire.ONE_VOICE_NOTE, session.str("instructions"))
        assertEquals("server_vad", session.str("turn_detection", "type"))
        assertEquals("audio/pcm", session.str("audio", "input", "format", "type"))
        assertEquals("24000", session.at("audio", "input", "format", "rate")?.jsonPrimitive?.content)
        assertEquals("24000", session.at("audio", "output", "format", "rate")?.jsonPrimitive?.content)
        assertEquals("function", session.str("tools", 0, "type"))
        assertEquals("ask_agent", session.str("tools", 0, "name"))
        assertEquals("request", session.str("tools", 0, "parameters", "required", 0))
        assertNull(json(GrokLiveWire.sessionUpdate(null, null)).at("session", "voice"))
        assertEquals("Be brief.\n\n" + GrokLiveWire.ONE_VOICE_NOTE + "\n\n" + GrokLiveWire.CHAT_NOTE,
            json(GrokLiveWire.sessionUpdate(null, "Be brief.", seeded = true)).str("session", "instructions"))
        assertEquals(GrokLiveWire.ONE_VOICE_NOTE + "\n\n" + GrokLiveWire.CHAT_NOTE, json(GrokLiveWire.sessionUpdate(null, null, seeded = true)).str("session", "instructions"))
        assertEquals(GrokLiveWire.ONE_VOICE_NOTE, json(GrokLiveWire.sessionUpdate(null, null)).str("session", "instructions"))
    }

    @Test fun theVoiceIsOneAssistantThatNeverNarratesAHandOff() {
        val session = json(GrokLiveWire.sessionUpdate(null, null, seeded = true)).at("session")
        val said = listOfNotNull(session.str("instructions"), session.str("tools", 0, "description"), session.str("tools", 0, "parameters", "properties", "request", "description"),
            GrokLiveWire.agentSays("x"), GrokLiveWire.NO_WORDS_NOTE, GrokLiveWire.NOT_SENT_NOTE, GrokLiveWire.REPLACED_NOTE,
            GrokLiveWire.NOBODY_ASKED_NOTE, GrokLiveWire.SAY_RESULT_NOTE)
        assertEquals(9, said.size)
        for (text in said) for (word in listOf("agent", "backend", "waiting on", "sending")) assertFalse("$word in: $text", text.contains(word, ignoreCase = true))
        val instructions = session.str("instructions")!!
        assertTrue(instructions.contains("first person") && instructions.contains("Let me look."))
        assertTrue(instructions.contains("never recap"))
    }

    @Test fun theSeedIsOneItemPerMessage() {
        val items = GrokLiveWire.historyItems(LiveVoiceWire.history(listOf(LiveVoiceWire.Turn(false, "Hi"), LiveVoiceWire.Turn(true, "Hello there")))).map { json(it) }
        assertEquals(2, items.size)
        assertTrue(items.all { it.str("type") == "conversation.item.create" && it.str("item", "type") == "message" })
        assertEquals("assistant", items[1].str("item", "role"))
    }

    @Test fun outgoingEventsAreShapedAsXAIExpects() {
        val pcm = byteArrayOf(1, 0, 255.toByte(), 127)
        val append = json(GrokLiveWire.append(pcm))
        assertEquals("input_audio_buffer.append", append.str("type"))
        assertArrayEquals(pcm, Base64.getDecoder().decode(append.str("audio")))

        val output = json(GrokLiveWire.functionOutput("c1", "a".repeat(5_000)))
        assertEquals("conversation.item.create", output.str("type"))
        assertTrue(output.str("item", "type") == "function_call_output" && output.str("item", "call_id") == "c1")
        val inner = json(output.str("item", "output")!!)
        assertEquals(GrokLiveWire.ANSWER_LIMIT, inner.str("answer")?.length)
        assertEquals(GrokLiveWire.SAY_RESULT_NOTE, inner.str("note"))
        assertEquals("Say this result only, briefly, in your own words. Do not recap or list earlier messages.", GrokLiveWire.SAY_RESULT_NOTE)
        val empty = json(json(GrokLiveWire.functionOutput("c1", "", GrokLiveWire.NO_WORDS_NOTE)).str("item", "output")!!)
        assertTrue(empty.str("answer") == "" && empty.str("note") == "That finished without a reply.")

        val news = json(GrokLiveWire.agentSays("The  backup\nfinished"))
        assertEquals("user", news.str("item", "role"))
        assertEquals("input_text", news.str("item", "content", 0, "type"))
        assertEquals("(Not from the person — news from your own work:) The backup finished. Tell the person this briefly, as your own news.", news.str("item", "content", 0, "text"))
        assertEquals("response.create", json(GrokLiveWire.responseCreate()).str("type"))
        assertEquals("Answer now.", json(GrokLiveWire.responseCreate("Answer now.")).str("response", "instructions"))
        assertEquals("response.cancel", json(GrokLiveWire.RESPONSE_CANCEL).str("type"))
    }

    @Test fun notesNameNoBot() {
        for (text in listOf(GrokLiveWire.NO_WORDS_NOTE, GrokLiveWire.NOT_SENT_NOTE, GrokLiveWire.REPLACED_NOTE, GrokLiveWire.agentSays("x"))) {
            assertFalse(text, text.contains("hermes", ignoreCase = true))
        }
    }

    @Test fun serverEventsAreParsed() {
        assertEquals(GrokServerEvent.SessionCreated, GrokServerEvent.parse("""{"type":"session.created","session":{}}"""))
        assertEquals(GrokServerEvent.SessionUpdated, GrokServerEvent.parse("""{"type":"session.updated"}"""))
        assertEquals(GrokServerEvent.Ping, GrokServerEvent.parse("""{"type":"ping"}"""))
        assertEquals(GrokServerEvent.InputTranscript("i1", "Hi there", true),
            GrokServerEvent.parse("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"i1","transcript":"Hi there"}"""))
        assertEquals(GrokServerEvent.InputTranscript("i1", "Hi", false),
            GrokServerEvent.parse("""{"type":"conversation.item.input_audio_transcription.delta","item_id":"i1","delta":"Hi"}"""))
        assertEquals(GrokServerEvent.OutputTranscript("Sure"), GrokServerEvent.parse("""{"type":"response.output_audio_transcript.delta","delta":"Sure"}"""))
        assertEquals(GrokServerEvent.Audio(byteArrayOf(1, 2)), GrokServerEvent.parse("""{"type":"response.output_audio.delta","delta":"AQI="}"""))
        assertEquals(GrokServerEvent.SpeechStarted, GrokServerEvent.parse("""{"type":"input_audio_buffer.speech_started"}"""))
        assertEquals(GrokServerEvent.ResponseCreated, GrokServerEvent.parse("""{"type":"response.created"}"""))
        assertEquals(GrokServerEvent.ResponseDone, GrokServerEvent.parse("""{"type":"response.done"}"""))
        assertEquals(GrokServerEvent.FunctionCall("c1", "ask_agent", """{"request":"Check my mail"}"""),
            GrokServerEvent.parse("""{"type":"response.function_call_arguments.done","name":"ask_agent","call_id":"c1","arguments":"{\"request\":\"Check my mail\"}"}"""))
        assertEquals(GrokServerEvent.Error("bad", "invalid_value"), GrokServerEvent.parse("""{"type":"error","error":{"message":"bad","code":"invalid_value"}}"""))
        assertEquals(GrokServerEvent.Other("error"),
            GrokServerEvent.parse("""{"type":"error","error":{"message":"Cancellation failed: no active response found","type":"invalid_request_error"}}"""))
        assertEquals(GrokServerEvent.Other("error"), GrokServerEvent.parse("""{"type":"error","error":{"message":"x","code":"response_cancel_not_active"}}"""))
        assertEquals(GrokServerEvent.Other("response.output_item.done"), GrokServerEvent.parse("""{"type":"response.output_item.done"}"""))
        assertNull(GrokServerEvent.parse("nope"))
        assertEquals("Book a table", GrokLiveWire.request("""{"request":"  Book   a table "}"""))
        assertNull(GrokLiveWire.request("{"))
    }
}

class GrokLiveCallsTest {
    private fun calls() = GrokLiveCalls().apply { personSpoke = true }
    private fun call(id: String, request: String) = GrokServerEvent.FunctionCall(id, "ask_agent", """{"request":"$request"}""")

    @Test fun theSessionIsReadyOnceUpdated() {
        val c = calls()
        assertTrue(c.receive(GrokServerEvent.SessionCreated, 0).isEmpty())
        assertEquals(listOf(GrokAction.Event(LiveServerEvent.Started(null))), c.receive(GrokServerEvent.SessionUpdated, 0))
        assertTrue(c.receive(GrokServerEvent.SessionUpdated, 0).isEmpty())
        assertTrue(c.ready)
    }

    @Test fun aCallBecomesADelegationAndItsAnswerGoesBackOnce() {
        val c = calls()
        assertEquals(listOf(GrokAction.Event(LiveServerEvent.AskAgent("c1", "What's on today?"))), c.receive(call("c1", "What's on today?"), 0))
        val answered = sends(c.speak("c1", "Two meetings."))
        assertEquals(2, answered.size)
        assertEquals("c1", answered[0].str("item", "call_id"))
        assertEquals("Two meetings.", json(answered[0].str("item", "output")!!).str("answer"))
        assertEquals("response.create", answered[1].str("type"))
        assertTrue(c.open.isEmpty())
        assertEquals("message", sends(c.speak("c1", "Also lunch.")).first().str("item", "type"))
    }

    @Test fun aTurnWithoutWordsAndARefusedSendStillAnswerTheCall() {
        val c = calls()
        c.receive(call("c1", "Run it"), 0)
        val none = sends(c.think("c1", LiveVoiceWire.NO_SPOKEN_RESULT))
        assertEquals(GrokLiveWire.NO_WORDS_NOTE, json(none.first().str("item", "output")!!).str("note"))
        assertEquals("response.create", none.last().str("type"))
        c.receive(call("c2", "Again"), 0)
        val refused = sends(c.speak("c2", LiveVoiceWire.COULD_NOT_REACH))
        assertEquals(GrokLiveWire.NOT_SENT_NOTE, json(refused.first().str("item", "output")!!).str("note"))
        c.receive(call("c3", "Slow one"), 0)
        assertTrue(c.think("c3", LiveVoiceWire.toolNote("Search")).isEmpty())
        assertEquals(listOf("c3"), c.open)
    }

    @Test fun aNewerCallClosesTheOpenOne() {
        val c = calls()
        c.receive(call("c1", "One"), 0)
        val actions = c.receive(call("c2", "Two"), 0)
        val closed = sends(actions)
        assertEquals(1, closed.size)
        assertEquals("c1", closed[0].str("item", "call_id"))
        assertEquals(GrokLiveWire.REPLACED_NOTE, json(closed[0].str("item", "output")!!).str("note"))
        assertEquals(GrokAction.Event(LiveServerEvent.AskAgent("c2", "Two")), actions.last())
        assertEquals(listOf("c2"), c.open)
    }

    @Test fun anUnknownToolIsAnsweredAndNotDelegated() {
        val c = calls()
        val actions = c.receive(GrokServerEvent.FunctionCall("x", "web_search", "{}"), 0)
        assertTrue(actions.none { it is GrokAction.Event })
        assertEquals("response.create", sends(actions).last().str("type"))
        assertTrue(c.open.isEmpty())
    }

    @Test fun speakingOverTheVoiceFlushesItAndCancelsTheResponse() {
        val c = calls()
        assertEquals(listOf(GrokAction.FlushPlayback), c.receive(GrokServerEvent.SpeechStarted, 0))
        c.receive(GrokServerEvent.ResponseCreated, 0)
        assertEquals(listOf(GrokAction.Play(byteArrayOf(0, 1))), c.receive(GrokServerEvent.Audio(byteArrayOf(0, 1)), 0))
        assertEquals(listOf(GrokAction.FlushPlayback, GrokAction.Send(GrokLiveWire.RESPONSE_CANCEL)), c.receive(GrokServerEvent.SpeechStarted, 0))
        c.receive(GrokServerEvent.ResponseDone, 0)
        assertEquals(listOf(GrokAction.FlushPlayback), c.receive(GrokServerEvent.SpeechStarted, 0))
        val late = GrokServerEvent.parse("""{"type":"error","error":{"message":"Cancellation failed: no active response"}}""")!!
        assertEquals(GrokServerEvent.Other("error"), late)
        assertTrue(c.receive(late, 0).isEmpty())
        val stages = GrokLiveStages()
        stages.note(late, 0)
        assertEquals(0, stages.errors)
    }

    @Test fun aCallBeforeThePersonSpokeNeverReachesTheBot() {
        val c = GrokLiveCalls()
        c.receive(GrokServerEvent.SessionUpdated, 0)
        val early = c.receive(call("c1", "Sign in to the store"), 10)
        assertTrue(early.none { it is GrokAction.Event })
        assertTrue(sends(early).first().str("item", "output")!!.contains("nobody asked"))
        assertEquals("none", sends(early).last().str("response", "tool_choice"))
        c.receive(GrokServerEvent.SpeechStarted, 20)
        assertEquals(listOf(GrokAction.Event(LiveServerEvent.AskAgent("c2", "Sign in to the store"))), c.receive(call("c2", "Sign in to the store"), 30))
    }

    @Test fun unrequestedNewsIsToldAndInterruptCancels() {
        val c = calls()
        val news = sends(c.speak(null, "The nightly job finished."))
        assertEquals("user", news.first().str("item", "role"))
        assertEquals("response.create", news.last().str("type"))
        assertTrue(c.speak(null, "  ").isEmpty())
        assertTrue(c.instruct(LiveVoiceWire.QUIET_WHILE_WORKING).isEmpty())
        assertTrue(c.instruct(LiveVoiceWire.CHAT_NOTE).isEmpty())
        assertEquals(listOf(GrokAction.FlushPlayback, GrokAction.Send(GrokLiveWire.RESPONSE_CANCEL)), c.instruct(LiveVoiceWire.STOP_TALKING))
        assertEquals(LiveVoiceWire.RESPOND_NOW, sends(c.instruct(LiveVoiceWire.RESPOND_NOW)).first().str("response", "instructions"))
    }

    @Test fun transcriptsBecomeFragmentsWithoutRepeats() {
        val c = calls()
        fun text(actions: List<GrokAction>) = ((actions.firstOrNull() as? GrokAction.Event)?.event as? LiveServerEvent.Transcript)?.fragment?.text
        assertEquals("Book a", text(c.receive(GrokServerEvent.InputTranscript("i1", "Book a", false), 10)))
        assertEquals(" table ", text(c.receive(GrokServerEvent.InputTranscript("i1", "Book a table", true), 20)))
        assertEquals("for two ", text(c.receive(GrokServerEvent.InputTranscript("i2", "for two", true), 30)))
        assertTrue(c.receive(GrokServerEvent.InputTranscript("i3", "", true), 40).isEmpty())
        val f = ((c.receive(GrokServerEvent.OutputTranscript("Sure"), 50).first() as GrokAction.Event).event as LiveServerEvent.Transcript).fragment
        assertTrue(f.speaker == LiveTranscriptFragment.Speaker.ASSISTANT && f.endMs == 50)
    }
}

class GrokLiveLoopTest {
    private class Loop {
        val state = TalkLoopState(0.0, true)
        val live = LiveTalkState(TalkEngine.GROK_LIVE, personSpoke = true)
        var now = 0.0
        fun send(input: I, at: Double? = null): List<E> { at?.let { now = it }; return LiveTalkLoop.reduce(state, live, input, now) }
    }
    private fun user(text: String, start: Int, end: Int) = I.Transcript(LiveTranscriptFragment(LiveTranscriptFragment.Speaker.USER, text, start, end))

    @Test fun connectionChimesOnceWhenReady() {
        val loop = Loop()
        assertTrue(loop.send(I.Start).isEmpty())
        assertEquals(1, loop.send(I.SessionReady).count { it == E.ConnectedChime })
        assertTrue(loop.send(I.SessionReady).isEmpty())
    }

    @Test fun theRequestIsTheToolsArgumentAndTheAnswerGoesOnceWhole() {
        val loop = Loop()
        loop.send(I.Start); loop.send(I.SessionReady)
        assertEquals(TalkStatus.LISTENING, loop.state.status)
        loop.send(user("uh can you book a table ", 0, 900))
        assertEquals(listOf(E.Submit("Book a table for two at seven", "User: uh can you book a table")), loop.send(I.AskAgent("c1", "Book a table for two at seven"), 1.0))
        assertEquals(TalkStatus.THINKING, loop.state.status)
        loop.send(I.TurnRunning(true))
        assertTrue(loop.send(I.Reply(SpokenReply("m1", "Done. I booked", true))).isEmpty())
        loop.send(I.Reply(SpokenReply("m1", "Done. I booked it for 7.", false)))
        assertEquals(listOf(E.Speak("c1", "Done. I booked it for 7.")), loop.send(I.TurnRunning(false)))
        assertEquals(TalkStatus.LISTENING, loop.state.status)
    }

    @Test fun anEmptyRequestFallsBackToWhatWasHeard() {
        val loop = Loop()
        loop.send(I.Start); loop.send(I.SessionReady)
        loop.send(user("Check my inbox ", 0, 500))
        assertEquals(E.Submit("Check my inbox", "User: Check my inbox"), loop.send(I.AskAgent("c1", "")).first())
    }

    @Test fun aTurnTheVoiceDidNotAskForIsToldWhole() {
        val loop = Loop()
        loop.send(I.Start); loop.send(I.SessionReady)
        loop.send(I.TurnRunning(true), 1.0)
        assertTrue(loop.send(I.Reply(SpokenReply("b1", "The build passed. All green.", true))).isEmpty())
        loop.send(I.Reply(SpokenReply("b1", "The build passed. All green.", false)))
        assertEquals(listOf(E.Speak(null, "The build passed. All green.")), loop.send(I.TurnRunning(false)))
    }

    @Test fun theProblemLineNamesGrok() {
        val loop = Loop()
        loop.send(I.Start); loop.send(I.SessionReady)
        loop.send(I.VendorError("rate limited"))
        assertTrue(loop.state.problem?.contains("Grok Live") == true)
    }
}

class GrokLiveStagesTest {
    private fun event(raw: String) = GrokServerEvent.parse(raw)!!

    @Test fun eachStageIsLoggedOnceInOrder() {
        val s = GrokLiveStages()
        assertNull(s.note(event("""{"type":"session.created"}"""), 100))
        assertEquals("grok-live setup confirmed at 300 ms", s.note(event("""{"type":"session.updated"}"""), 300))
        assertNull(s.note(event("""{"type":"session.updated"}"""), 310))
        assertEquals("grok-live first words heard at 4000 ms",
            s.note(event("""{"type":"conversation.item.input_audio_transcription.completed","item_id":"i","transcript":"Lights on"}"""), 4000))
        assertEquals("grok-live first reply words at 4200 ms", s.note(event("""{"type":"response.output_audio_transcript.delta","delta":"On it"}"""), 4200))
        assertEquals("grok-live first voice audio back at 4300 ms", s.note(event("""{"type":"response.output_audio.delta","delta":"AAAA"}"""), 4300))
        assertNull(s.note(event("""{"type":"response.output_audio.delta","delta":"AAAA"}"""), 4310))
        assertEquals("grok-live first tool call (ask_agent) at 4400 ms, handed to the bot",
            s.note(event("""{"type":"response.function_call_arguments.done","call_id":"c1","name":"ask_agent","arguments":"{}"}"""), 4400))
        s.sent = 40
        assertEquals("setup confirmed 300 ms, mic pieces sent 40 (held before setup 0), voice audio back 2 (first 4300 ms), " +
            "words heard first 4000 ms, reply words first 4200 ms, tool calls 1 (first 4400 ms), errors 0", s.summary(true))
    }

    @Test fun aSessionThatNeverConfirmedSaysSo() {
        val s = GrokLiveStages()
        s.held = 12
        s.note(event("""{"type":"error","error":{"message":"bad","code":"x"}}"""), 50)
        assertEquals("setup confirmed no, mic pieces sent 0 (held before setup 12), voice audio back 0 (first never), " +
            "words heard first never, reply words first never, tool calls 0 (first never), errors 1", s.summary(false))
        assertEquals(5.0, GrokLiveWire.SETUP_TIMEOUT_S, 0.0)
    }
}

class LiveVoicesTest {
    @Test fun eachEngineHasItsVoicesDefaultAndKey() {
        assertEquals(14, LiveVoices.voices(TalkEngine.GPT_LIVE).size)
        assertEquals(5, LiveVoices.voices(TalkEngine.GROK_LIVE).size)
        assertEquals("marin", LiveVoices.current(TalkEngine.GPT_LIVE, null))
        assertEquals("eve", LiveVoices.current(TalkEngine.GROK_LIVE, null))
        assertEquals("cedar", LiveVoices.current(TalkEngine.GPT_LIVE, json("""{"voice":{"gpt_live":{"voice":" Cedar "}}}""")))
        assertEquals("""{"voice":{"grok_live":{"voice":"rex"}}}""", LiveVoices.patch(TalkEngine.GROK_LIVE, "rex").toString())
        assertNull(LiveVoices.patch(TalkEngine.STANDARD, "x"))
        assertEquals("voice_gpt_live_marin", LiveVoices.sampleName(TalkEngine.GPT_LIVE, "marin"))
        assertEquals(TalkEngine.GPT_LIVE, LiveVoices.engine(null, json("""{"voice":{"voice_chat_mode":"gpt-live"}}""")))
        assertEquals(TalkEngine.GROK_LIVE, LiveVoices.engine(TalkEngine.GROK_LIVE, json("""{"voice":{"voice_chat_mode":"gpt-live"}}""")))
    }

    @Test fun aPickForAllBotsAsksBeforeTakingAVoiceAway() {
        val bots = listOf(BotLiveVoice("a", "Ivy", "cedar"), BotLiveVoice("b", "Otto", null), BotLiveVoice("c", "Juno", "marin"), BotLiveVoice("d", "Rex", "delta"))
        val own = LiveVoices.ownVoices("marin", "delta", bots)
        assertEquals(listOf("Ivy"), own.map { it.name })
        assertEquals("Ivy (Cedar) has a voice of its own.", LiveVoices.ownVoicesMessage(own, TalkEngine.GPT_LIVE))
        assertEquals("Keep Its Own Voice", LiveVoices.keepOwnTitle(1))
        val many = (1..5).map { BotLiveVoice("$it", "Bot$it", "stone") }
        assertEquals("Bot1 (Stone), Bot2 (Stone), Bot3 (Stone), and 2 more have voices of their own.", LiveVoices.ownVoicesMessage(many, TalkEngine.GPT_LIVE))
        assertEquals("Keep Their Own Voices", LiveVoices.keepOwnTitle(5))
    }
}
