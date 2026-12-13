package net.sitekings.hermeshq.voice

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.voice.LiveTalkEffect as E
import net.sitekings.hermeshq.voice.LiveTalkInput as I
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported from upstream Tests/Talk/GPTLiveTests.swift (docs/spec/3x-gpt-live.md): the wire and the reducer. */
class GptLiveWireTest {
    private fun json(raw: String) = HermesJson.parseToJsonElement(raw)
    private fun obj(raw: String) = json(raw).jsonObject

    @Test fun theGatewaysModeNamesTheEngine() {
        assertEquals(TalkEngine.GPT_LIVE, TalkEngine.fromMode("gpt-live"))
        assertEquals(TalkEngine.GPT_LIVE, TalkEngine.fromMode("GPT_LIVE"))
        assertEquals(TalkEngine.GPT_LIVE, TalkEngine.fromMode(" live "))
        assertEquals(TalkEngine.STANDARD, TalkEngine.fromMode("chained"))
        assertEquals(TalkEngine.STANDARD, TalkEngine.fromMode(null))
        assertEquals(TalkEngine.GPT_LIVE, TalkConfig.from(json("""{"voice":{"voice_chat_mode":"gpt-live"}}""")).chatMode)
        assertEquals(TalkEngine.STANDARD, TalkConfig.from(json("""{"voice":{}}""")).chatMode)
    }

    @Test fun whatTheVoiceHearsOrSaysNamesNoBot() {
        for (text in listOf(LiveVoiceWire.toolNote("Run tests"), LiveVoiceWire.QUIET_WHILE_WORKING, LiveVoiceWire.NO_SPOKEN_RESULT,
            LiveVoiceWire.COULD_NOT_REACH, LiveVoiceWire.RESPOND_NOW)) {
            assertFalse(text, text.contains("hermes", ignoreCase = true))
        }
    }

    @Test fun theVoiceIsOneAssistantThatNeverNarratesAHandOff() {
        for (text in listOf(LiveVoiceWire.QUIET_WHILE_WORKING, LiveVoiceWire.STATUS_FROM_THE_BACKEND, LiveVoiceWire.CHAT_NOTE,
            LiveVoiceWire.toolNote("Search"), LiveVoiceWire.NOBODY_ASKED, LiveVoiceWire.RESPOND_NOW, LiveVoiceWire.STOP_TALKING)) {
            for (word in listOf("agent", "backend", "waiting on", "sending")) assertFalse("$word in: $text", text.contains(word, ignoreCase = true))
        }
        assertTrue(LiveVoiceWire.QUIET_WHILE_WORKING.contains("first person") && LiveVoiceWire.QUIET_WHILE_WORKING.contains("Let me look."))
        assertTrue(LiveVoiceWire.QUIET_WHILE_WORKING.contains("answer them directly"))
        assertTrue(LiveVoiceWire.CHAT_NOTE.contains("never recap"))
    }

    @Test fun statusIsReadOnlyFromAnOkAnswer() {
        assertEquals(LiveVoiceStatus(TalkEngine.GPT_LIVE, true, model = "gpt-live-1", voice = "cedar"),
            LiveVoiceStatus.from(json("""{"ok":true,"mode":"gpt-live","available":true,"model":"gpt-live-1","voice":"cedar"}""")))
        val noKey = LiveVoiceStatus.from(json("""{"ok":true,"mode":"gpt-live","available":false,"reason":"missing_key"}"""))
        assertEquals(false, noKey?.available)
        assertEquals("missing_key", noKey?.reason)
        assertNull(LiveVoiceStatus.from(json("""{"detail":"Not Found"}""")))
        assertNull(LiveVoiceStatus.from(null))
    }

    @Test fun serverEventsAreParsed() {
        assertEquals(LiveServerEvent.Started("s1"), LiveServerEvent.parse("""{"type":"session.started","session":{"id":"s1"}}"""))
        assertEquals(LiveServerEvent.Transcript(LiveTranscriptFragment(LiveTranscriptFragment.Speaker.USER, "hi ", 10, 40)),
            LiveServerEvent.parse("""{"type":"session.input_transcript.delta","delta":"hi ","start_ms":10,"end_ms":40}"""))
        assertEquals(LiveServerEvent.Transcript(LiveTranscriptFragment(LiveTranscriptFragment.Speaker.ASSISTANT, "Hello", 0, 0)),
            LiveServerEvent.parse("""{"type":"session.output_transcript.delta","delta":"Hello"}"""))
        assertEquals(LiveServerEvent.Delegation("d1"), LiveServerEvent.parse("""{"type":"session.delegation.created","delegation":{"id":"d1"}}"""))
        assertEquals(LiveServerEvent.Other("session.delegation.created"), LiveServerEvent.parse("""{"type":"session.delegation.created","delegation":{}}"""))
        assertEquals(LiveServerEvent.Other("error"), LiveServerEvent.parse("""{"type":"error","error":{"code":"context_injection_incomplete","message":"x"}}"""))
        assertEquals(LiveServerEvent.Error("rate limited"), LiveServerEvent.parse("""{"type":"error","error":{"message":"rate limited"}}"""))
        assertEquals(LiveServerEvent.Closed("close_requested", 15.0), LiveServerEvent.parse("""{"type":"session.closed","reason":"close_requested","usage":{"seconds":15}}"""))
        assertNull(LiveServerEvent.parse("not json"))
    }

    @Test fun sentEventsCarryTheDelegationAndStayUnderTheCap() {
        val chunks = LiveVoiceWire.commentary("d1", "This is a sentence. ".repeat(200))
        assertTrue(chunks.size > 1)
        for (raw in chunks) {
            val o = obj(raw)
            assertEquals("session.commentary.append", o["type"]?.jsonPrimitive?.content)
            assertEquals("d1", o["delegation_id"]?.jsonPrimitive?.content)
            assertTrue(o["content"]!!.jsonPrimitive.content.length <= LiveVoiceWire.APPEND_CHAR_LIMIT)
        }
        val thinking = obj(LiveVoiceWire.thinking(null, "  working \n on it ")!!)
        assertEquals("working on it", thinking["content"]?.jsonPrimitive?.content)
        assertEquals(JsonNull, thinking["delegation_id"])
        assertNull(LiveVoiceWire.thinking("d", "   "))
        assertTrue(LiveVoiceWire.mute(true).contains("session.input_audio.mute"))
        assertTrue(LiveVoiceWire.mute(false).contains("session.input_audio.unmute"))
    }

    @Test fun chunksCutOnSentenceEnds() {
        assertEquals(listOf("One. Two."), LiveVoiceWire.chunks("One. Two.", 100))
        assertEquals(listOf("One two.", "Three four.", "Five."), LiveVoiceWire.chunks("One two. Three four. Five.", 12))
        assertEquals(listOf(10, 10, 5), LiveVoiceWire.chunks("a".repeat(25), 10).map { it.length })
        assertTrue(LiveVoiceWire.chunks("   ").isEmpty())
    }

    @Test fun aDelegationAsksWhatWasSaidLastWithTheExchangeAsContext() {
        val u = LiveTranscriptFragment.Speaker.USER
        val fragments = listOf(
            LiveTranscriptFragment(u, "What's ", 0, 100), LiveTranscriptFragment(u, "the weather?", 100, 200),
            LiveTranscriptFragment(LiveTranscriptFragment.Speaker.ASSISTANT, "Let me check.", 300, 400), LiveTranscriptFragment(u, "In Boston", 500, 600),
        )
        val (prompt, context) = LiveVoiceWire.delegationPrompt(fragments)
        assertEquals("In Boston", prompt)
        assertEquals("User: What's the weather?\nVoice assistant: Let me check.\nUser: In Boston", context)
        val old = LiveTranscriptFragment(u, "old", 0, 0)
        val new = LiveTranscriptFragment(u, "new", 0, LiveVoiceWire.CONTEXT_WINDOW_MS + 1)
        assertEquals(listOf(new), LiveVoiceWire.contextWindow(listOf(old, new)))
    }

    @Test fun theRequestJoinsThePersonsWordsAcrossBackchannels() {
        fun user(t: String) = LiveTranscriptFragment(LiveTranscriptFragment.Speaker.USER, t, 0, 0)
        fun voice(t: String) = LiveTranscriptFragment(LiveTranscriptFragment.Speaker.ASSISTANT, t, 0, 0)
        val split = listOf(user("The other bots are on Opus"), voice("Mm-hmm."), user(". I think we should change them "), user("to 6.1 Terra too"))
        assertEquals("The other bots are on Opus . I think we should change them to 6.1 Terra too", LiveVoiceWire.spokenRequest(split))
        assertEquals("or, yeah, go ahead", LiveVoiceWire.spokenRequest(listOf(voice("Okay."), user(", or, yeah, go ahead"))))
        val answered = listOf(user("Hello there"), voice("Hi! I am doing well, thanks for asking, what can I help with today?"), user("Check the server"))
        assertEquals("Check the server", LiveVoiceWire.spokenRequest(answered))
        assertTrue(LiveVoiceWire.spokenRequest(listOf(voice("Let me check."))).isEmpty())
    }

    @Test fun theSeedKeepsTheNewestTurnsWithinItsBudget() {
        fun text(item: kotlinx.serialization.json.JsonElement) = item.jsonObject["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
        val items = LiveVoiceWire.history((0 until 40).map { LiveVoiceWire.Turn(it % 2 == 1, "turn $it") })
        assertEquals(LiveVoiceWire.historyMaxMessages, items.size)
        assertEquals("turn 39", text(items.last()))
        assertEquals("assistant", items.last().jsonObject["role"]?.jsonPrimitive?.content)
        assertEquals("output_text", items.last().jsonObject["content"]!!.jsonArray[0].jsonObject["type"]?.jsonPrimitive?.content)
        val big = (0 until 9).map { LiveVoiceWire.Turn(it % 2 == 1, "$it" + "x".repeat(5_000)) }
        val few = LiveVoiceWire.history(big)
        assertEquals(8, few.size)
        assertTrue(text(few.first()).startsWith("1"))
        assertTrue(few.all { text(it).length == 1_500 })
        val narrow = LiveVoiceWire.history(big, LiveVoiceWire.narrowSeed)
        assertEquals(5, narrow.size)
        assertTrue(narrow.all { text(it).length == 1_200 })
    }

    @Test fun theSessionBodySendsTheOfferAsIsAndReadsTheAnswer() {
        val sdp = "v=0\r\no=- 1 2 IN IP4 127.0.0.1\r\n"
        val body = LiveVoiceWire.sessionBody(sdp, JsonArray(emptyList()))
        assertEquals(sdp, body["sdp"]?.jsonPrimitive?.content)
        assertNull(body["history"])
        assertEquals("v=0\r\nanswer", LiveVoiceWire.answerSdp(json("""{"ok":true,"session":{"id":"s"},"transport":{"type":"webrtc","sdp":"v=0\r\nanswer"}}""")))
        assertNull(LiveVoiceWire.answerSdp(json("""{"ok":false,"detail":"no key"}""")))
    }

    @Test fun theVoiceContextAsksForSpokenQuestions() {
        assertEquals(LiveVoiceWire.SPOKEN_ONLY_NOTE, LiveVoiceWire.voiceContext(""))
        assertEquals(LiveVoiceWire.SPOKEN_ONLY_NOTE + "\nUser: hi", LiveVoiceWire.voiceContext("User: hi"))
        val long = LiveVoiceWire.voiceContext("a".repeat(9_000) + "END")
        assertTrue(long.length == LiveVoiceWire.VOICE_CONTEXT_LIMIT && long.endsWith("END") && long.startsWith(LiveVoiceWire.SPOKEN_ONLY_NOTE))
    }

    @Test fun theResumeNoteRidesWithinTenMinutes() {
        val previous = LiveTalkResume("Find the  hotel booking", 1_000.0)
        assertEquals("Previous voice chat, User: Find the hotel booking\n" + LiveTalkResume.STOPPED_LINE, previous.note(1_000.0 + 9 * 60))
        assertEquals("(The last reply was stopped before it was spoken; the person is resuming — finish that first.)", LiveTalkResume.STOPPED_LINE)
        assertNull(previous.note(1_000.0 + 11 * 60))
        assertNull(previous.note(999.0))
    }

    @Test fun silentWordsAreNeverSpoken() {
        for (t in listOf("[SILENT]", "no_reply", " NO REPLY. ", "(no reply needed)", "*[No further response required]*", "[静默]")) assertTrue(t, SilentWords.isSilent(t))
        for (t in listOf("Silent night is a song.", "(see the reply below)", "No reply from the server yet, retrying.")) assertFalse(t, SilentWords.isSilent(t))
    }
}

class GptLiveLoopTest {
    private class Loop {
        val state = TalkLoopState(0.0, true)
        val live = LiveTalkState(personSpoke = true)
        var now = 0.0

        fun send(input: I, at: Double? = null): List<E> {
            at?.let { now = it }
            return LiveTalkLoop.reduce(state, live, input, now)
        }
        fun said(words: String, at: Double) {
            send(I.Transcript(LiveTranscriptFragment(LiveTranscriptFragment.Speaker.USER, words, (at * 1000).toInt(), (at * 1000).toInt() + 500)), at)
        }
        fun ready() { send(I.Start); send(I.SessionReady) }
    }

    private fun reply(id: String, text: String, pending: Boolean = false) = SpokenReply(id, text, pending)

    @Test fun aDelegationBecomesATurnAndItsReplyIsSpokenSentenceBySentence() {
        val loop = Loop()
        loop.ready()
        assertEquals(TalkStatus.LISTENING, loop.state.status)
        loop.said("Book a table for two", 1.0)
        assertEquals(listOf(E.Submit("Book a table for two", "User: Book a table for two")), loop.send(I.Delegation("d1"), 2.0))
        assertEquals(TalkStatus.THINKING, loop.state.status)
        loop.send(I.TurnRunning(true))
        assertEquals(listOf(E.Speak("d1", "Done.")), loop.send(I.Reply(reply("m1", "Done. I booked", true))))
        assertTrue(loop.send(I.Reply(reply("m1", "Done. I booked it for 7.", true))).isEmpty())
        loop.send(I.Reply(reply("m1", "Done. I booked it for 7.")))
        assertEquals(listOf(E.Speak("d1", " I booked it for 7.")), loop.send(I.TurnRunning(false)))
        assertEquals(TalkStatus.LISTENING, loop.state.status)
    }

    @Test fun aReplyAlreadyThereIsNeverSpoken() {
        val loop = Loop()
        loop.ready()
        loop.send(I.Reply(reply("old", "Earlier answer.")))
        loop.said("Hello", 1.0)
        loop.send(I.Delegation("d1"))
        assertTrue(loop.send(I.Reply(reply("old", "Earlier answer."))).isEmpty())
    }

    @Test fun aTurnThatEndsWithoutWordsSaysSo() {
        val loop = Loop()
        loop.ready()
        loop.said("Run the backup", 1.0)
        loop.send(I.Delegation("d1"), 1.0)
        loop.send(I.TurnRunning(true))
        assertTrue(loop.send(I.Tool("Run backup.sh")).isEmpty())
        assertEquals(listOf(E.Think("d1", LiveVoiceWire.NO_SPOKEN_RESULT)), loop.send(I.TurnRunning(false)))
        assertEquals(TalkStatus.LISTENING, loop.state.status)
    }

    @Test fun progressNotesComeOnlyIntoALongTurnAndRarely() {
        val loop = Loop()
        loop.ready()
        loop.said("Fix the build", 1.0)
        loop.send(I.Delegation("d1"), 2.0)
        loop.send(I.TurnRunning(true))
        assertTrue(loop.send(I.Tool("Read file")).isEmpty())
        assertTrue(loop.send(I.Tool("Run tests"), 10.0).isEmpty())
        assertTrue(loop.send(I.Tick, 21.0).isEmpty())
        assertEquals(listOf(E.Think("d1", LiveVoiceWire.toolNote("Run tests"))), loop.send(I.Tick, 22.0))
        assertTrue(loop.send(I.Tool("Edit file"), 30.0).isEmpty())
        assertTrue(loop.send(I.Tick, 60.0).isEmpty())
        assertEquals(listOf(E.Think("d1", LiveVoiceWire.toolNote("Edit file"))), loop.send(I.Tick, 67.0))
        assertTrue(loop.send(I.Tick, 120.0).isEmpty())
    }

    @Test fun aTalkEndedBeforeItsAnswerWasHeardLeavesTheRequest() {
        val waiting = Loop()
        waiting.ready()
        waiting.said("Book a table for two", 1.0)
        waiting.send(I.Delegation("d1"), 2.0)
        waiting.send(I.End)
        assertEquals("Book a table for two", waiting.live.unheardRequest)

        fun answered() = Loop().apply {
            ready()
            said("Book a table for two", 1.0)
            send(I.Delegation("d1"), 2.0)
            send(I.TurnRunning(true))
            send(I.Reply(reply("m1", "Booked for 7.")))
            send(I.TurnRunning(false))
        }
        assertEquals("Book a table for two", answered().apply { send(I.End) }.live.unheardRequest)
        assertNull(answered().apply { send(I.AssistantSpeaking(true)); send(I.AssistantSpeaking(false)); send(I.End) }.live.unheardRequest)
        assertEquals("Book a table for two", answered().apply {
            send(I.AssistantSpeaking(true)); send(I.StopOrInterrupt); send(I.AssistantSpeaking(false)); send(I.End)
        }.live.unheardRequest)
    }

    @Test fun theResumeNoteRidesOnlyTheFirstDelegation() {
        val note = LiveTalkResume("Find the hotel booking", 1_000.0).note(1_060.0)!!
        val loop = Loop()
        loop.live.resumeNote = note
        loop.ready()
        loop.said("Where were we", 1.0)
        assertEquals(listOf(E.Submit("Where were we", note + "\nUser: Where were we")), loop.send(I.Delegation("d1"), 2.0))
        loop.said("And the flight", 3.0)
        val second = loop.send(I.Delegation("d2"), 4.0).first() as E.Submit
        assertFalse(second.context.contains(LiveTalkResume.STOPPED_LINE))
    }

    @Test fun aSeededSessionIsToldTheChatGoesFurtherBack() {
        val loop = Loop()
        loop.live.seeded = true
        val started = loop.send(I.Start) + loop.send(I.SessionReady)
        assertEquals(3, started.size)
        assertTrue(started.contains(E.Instruct(LiveVoiceWire.QUIET_WHILE_WORKING)))
        assertTrue(started.contains(E.Instruct(LiveVoiceWire.CHAT_NOTE)))
        assertEquals(1, started.count { it == E.ConnectedChime })
        assertTrue(LiveVoiceWire.CHAT_NOTE.length <= LiveVoiceWire.APPEND_CHAR_LIMIT)
        assertTrue(LiveVoiceWire.QUIET_WHILE_WORKING.length <= LiveVoiceWire.APPEND_CHAR_LIMIT)
    }

    @Test fun theBotsQuestionIsAskedAloudAndAnsweredByVoice() {
        val loop = Loop()
        loop.ready()
        loop.said("Check if it is going to shut down", 1.0)
        loop.send(I.Delegation("d1"), 2.0)
        loop.send(I.TurnRunning(true))
        val question = VoiceQuestion("q1", "Before I can go on, I need to know: Which one? The choices are: A, or B.")
        assertEquals(listOf(E.Speak("d1", question.spoken)), loop.send(I.Question(question), 3.0))
        assertTrue(loop.send(I.Question(question), 3.0).isEmpty())
        assertTrue(loop.send(I.QuestionWaiting(true)).isEmpty())
        assertFalse(loop.state.muted)
        loop.said("The first one", 5.0)
        assertEquals(listOf(E.AnswerQuestion("q1", "The first one")), loop.send(I.Delegation("d2"), 6.0))
        assertTrue(loop.live.delegationId == "d2" && loop.live.questionId == null)
        loop.said("And check the weather", 9.0)
        assertEquals("And check the weather", (loop.send(I.Delegation("d3"), 10.0).first() as E.Submit).text)
    }

    @Test fun theConnectedChimeIsEmittedOnceWhenReady() {
        val loop = Loop()
        assertTrue(loop.send(I.SessionReady).isEmpty())
        assertTrue(loop.send(I.Start).isEmpty())
        val effects = loop.send(I.SessionReady)
        assertEquals(2, effects.size)
        assertTrue(effects.contains(E.Instruct(LiveVoiceWire.QUIET_WHILE_WORKING)))
        assertEquals(1, effects.count { it == E.ConnectedChime })
        assertTrue(loop.send(I.SessionReady).isEmpty())
    }

    @Test fun aDelegationBeforeThePersonSpokeIsNotRun() {
        val loop = Loop()
        loop.live.personSpoke = false
        loop.ready()
        assertEquals(listOf(E.Think("d0", LiveVoiceWire.NOBODY_ASKED)), loop.send(I.Delegation("d0"), 1.0))
        loop.said("   ", 1.0)
        assertEquals(listOf(E.Think("d_blank", LiveVoiceWire.NOBODY_ASKED)), loop.send(I.Delegation("d_blank"), 1.0))
        loop.said("Check the server", 2.0)
        assertEquals("Check the server", (loop.send(I.Delegation("d1"), 3.0).first() as E.Submit).text)
    }

    @Test fun theRequestIsEverythingSaidSinceTheLastOne() {
        val loop = Loop()
        loop.ready()
        loop.said("Switch the other bots", 1.0)
        loop.send(I.Transcript(LiveTranscriptFragment(LiveTranscriptFragment.Speaker.ASSISTANT, "Mm-hmm.", 1500, 1600)))
        loop.said(" to Terra too", 2.0)
        assertEquals("Switch the other bots to Terra too", (loop.send(I.Delegation("d1"), 3.0).first() as E.Submit).text)
        loop.send(I.TurnRunning(true))
        loop.send(I.TurnRunning(false))
        loop.said("And the gym bot", 10.0)
        assertEquals("And the gym bot", (loop.send(I.Delegation("d2"), 11.0).first() as E.Submit).text)
    }

    @Test fun aTurnTheVoiceDidNotAskForIsSpokenAndIsNotSilence() {
        val loop = Loop()
        loop.ready()
        loop.send(I.Reply(reply("old", "Earlier answer.")))
        loop.send(I.TurnRunning(true), 5.0)
        assertEquals(TalkStatus.THINKING, loop.state.status)
        assertTrue(loop.send(I.Tool("Read inbox")).isEmpty())
        assertTrue(loop.send(I.Tick, 100.0).isEmpty())
        assertFalse(loop.state.ended)
        loop.send(I.Reply(reply("m2", "The inbox bot says the cleanup ran.")))
        assertEquals(listOf(E.Speak(null, "The inbox bot says the cleanup ran.")), loop.send(I.TurnRunning(false), 101.0))
        assertEquals(TalkStatus.LISTENING, loop.state.status)
        loop.send(I.TurnRunning(true), 110.0)
        loop.send(I.Reply(reply("m3", "[SILENT]")))
        assertTrue(loop.send(I.TurnRunning(false), 111.0).isEmpty())
        assertEquals(TalkStatus.LISTENING, loop.state.status)
    }

    @Test fun aReplyOnlyReadFromHistoryIsSaidOnceAsSessionNews() {
        val loop = Loop()
        loop.send(I.Start)
        val news = reply("g1", "Juno says the login worked and the candidates are in.")
        assertTrue(loop.send(I.RecentReplies(listOf(news))).isEmpty())
        loop.send(I.SessionReady)
        assertEquals(listOf(E.Speak(null, news.text)), loop.send(I.RecentReplies(listOf(news))))
        assertTrue(loop.send(I.RecentReplies(listOf(news))).isEmpty())
        assertTrue(loop.send(I.RecentReplies(listOf(news, reply("6155", news.text)))).isEmpty())
        val done = reply("g2", "The login worked.")
        assertEquals(listOf(E.Speak(null, done.text)), loop.send(I.RecentReplies(listOf(news, done))))
        assertTrue(loop.send(I.RecentReplies(listOf(reply("g3", "Checking the", true)))).isEmpty())
        assertTrue(loop.send(I.RecentReplies(listOf(reply("g4", "[SILENT]")))).isEmpty())
    }

    @Test fun aRequestsAnswerIsNotSaidAgainByTheCatchUp() {
        val loop = Loop()
        loop.ready()
        loop.said("Book a table for two", 1.0)
        loop.send(I.Delegation("d1"), 2.0)
        loop.send(I.TurnRunning(true))
        assertEquals(listOf(E.Speak("d1", "Done.")), loop.send(I.Reply(reply("m1", "Done. I booked", true))))
        val whole = reply("m1", "Done. I booked it for 7.")
        loop.send(I.Reply(whole))
        assertTrue(loop.send(I.RecentReplies(listOf(whole))).isEmpty())
        assertEquals(listOf(E.Speak("d1", " I booked it for 7.")), loop.send(I.TurnRunning(false)))
        assertTrue(loop.send(I.RecentReplies(listOf(whole))).isEmpty())
    }

    @Test fun aReplyThatLandedJustBeforeARequestIsStillSaid() {
        val loop = Loop()
        loop.ready()
        val news = reply("g1", "Inbox says three messages need you.")
        loop.send(I.Reply(news))
        loop.said("What did the inbox bot find?", 1.0)
        loop.send(I.Delegation("d1"), 1.0)
        assertEquals(listOf(E.Speak(null, news.text)), loop.send(I.RecentReplies(listOf(news))))
        loop.send(I.TurnRunning(true))
        loop.send(I.Reply(reply("m2", "Three messages need you.")))
        assertEquals(listOf(E.Speak("d1", "Three messages need you.")), loop.send(I.TurnRunning(false)))
    }

    @Test fun aRequestEndedEarlyStillHasItsAnswerSaid() {
        val loop = Loop()
        loop.ready()
        loop.said("Look up the decisions API", 1.0)
        loop.send(I.Delegation("d1"), 1.0)
        loop.send(I.TurnRunning(true))
        assertEquals(listOf(E.Think("d1", LiveVoiceWire.NO_SPOKEN_RESULT)), loop.send(I.TurnRunning(false)))
        val answer = reply("m1", "The decisions API takes a POST with the candidate id.")
        loop.send(I.Reply(answer))
        assertEquals(listOf(E.Speak(null, answer.text)), loop.send(I.RecentReplies(listOf(answer))))
    }

    @Test fun whatTheVoiceWasCutOffSayingIsNotCaughtUp() {
        val loop = Loop()
        loop.ready()
        loop.said("Read me the news", 1.0)
        loop.send(I.Delegation("d1"), 1.0)
        loop.send(I.TurnRunning(true))
        assertEquals(listOf(E.Speak("d1", "First story.")), loop.send(I.Reply(reply("m1", "First story. Second", true))))
        val whole = reply("m1", "First story. Second story.")
        loop.send(I.Reply(whole))
        loop.send(I.AssistantSpeaking(true))
        loop.send(I.StopOrInterrupt)
        loop.send(I.TurnRunning(false))
        assertTrue(loop.send(I.RecentReplies(listOf(whole))).isEmpty())
    }

    @Test fun aRequestWhileATurnRunsLeavesTheTurnToTheChat() {
        val loop = Loop()
        loop.ready()
        loop.said("Search the inbox", 1.0)
        loop.send(I.Delegation("d1"), 1.0)
        loop.send(I.TurnRunning(true))
        assertEquals(listOf(E.Speak("d1", "Searching now.")), loop.send(I.Reply(reply("m1", "Searching now. Found", true))))
        loop.said("and the spam folder", 4.0)
        val next = loop.send(I.Delegation("d2"), 4.0)
        assertEquals(1, next.size)
        assertEquals("and the spam folder", (next.first() as E.Submit).text)
        loop.send(I.Reply(reply("m2", "Both are clear.")))
        assertEquals(listOf(E.Speak("d2", "Both are clear.")), loop.send(I.TurnRunning(false)))
        assertTrue(loop.send(I.RecentReplies(listOf(reply("m1", "Searching now. Found nothing yet."), reply("m2", "Both are clear.")))).isEmpty())
    }

    @Test fun aRefusedSendIsSpokenAsCouldNotReach() {
        val loop = Loop()
        loop.ready()
        loop.said("Hi", 1.0)
        loop.send(I.Delegation("d1"))
        assertEquals(listOf(E.Speak("d1", LiveVoiceWire.COULD_NOT_REACH), E.Haptic(TalkHaptic.ERROR)), loop.send(I.SubmitFailed))
        assertEquals(TalkStatus.LISTENING, loop.state.status)
    }

    @Test fun aBareStopEndsTheChatOnlyOnceTheUtteranceSettles() {
        val loop = Loop()
        loop.ready()
        loop.said("stop", 1.0)
        assertTrue(loop.send(I.Tick, 1.5).isEmpty())
        assertEquals(listOf(E.CloseSession, E.Ended(TalkEnd.Said)), loop.send(I.Tick, 2.6))
        val other = Loop()
        other.ready()
        other.said("stop the container", 1.0)
        assertTrue(other.send(I.Tick, 3.0).isEmpty())
        assertFalse(other.state.ended)
    }

    @Test fun muteAndSendNowGoToTheVoice() {
        val loop = Loop()
        loop.ready()
        assertEquals(listOf(E.Instruct(LiveVoiceWire.RESPOND_NOW)), loop.send(I.SendNow))
        assertEquals(listOf(E.SetMuted(true)), loop.send(I.MuteToggled))
        assertTrue(loop.send(I.SendNow).isEmpty())
        assertEquals(listOf(E.SetMuted(false)), loop.send(I.MuteToggled))
    }

    @Test fun interruptStopsTheTurnAndTellsTheVoice() {
        val loop = Loop()
        loop.ready()
        loop.said("Read me the news", 1.0)
        loop.send(I.Delegation("d1"))
        loop.send(I.TurnRunning(true))
        loop.send(I.AssistantSpeaking(true))
        assertEquals(TalkStatus.SPEAKING, loop.state.status)
        assertEquals(listOf(E.StopTurn, E.Instruct(LiveVoiceWire.STOP_TALKING)), loop.send(I.StopOrInterrupt))
        assertNull(loop.live.delegationId)
    }

    @Test fun theSessionClosingFallsBackInsteadOfEnding() {
        val loop = Loop()
        loop.ready()
        assertEquals(listOf(E.FallBack("connection_lost")), loop.send(I.Closed("connection_lost", 65.0)))
        assertFalse(loop.state.ended)
        assertNull(loop.live.delegationId)
    }

    @Test fun aLongSilenceEndsTheBilledSession() {
        val loop = Loop()
        loop.ready()
        var ended = emptyList<E>()
        var time = 0.0
        while (time < 200 && ended.isEmpty()) { time += 1; ended = loop.send(I.Tick, time) }
        assertEquals(E.Ended(TalkEnd.Paused(TalkPauseCause.SILENCE, null)), ended.last())
        assertTrue(time <= TalkClock().silencePause + 2)
    }
}
