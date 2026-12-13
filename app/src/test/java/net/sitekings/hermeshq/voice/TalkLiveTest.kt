package net.sitekings.hermeshq.voice

import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Talk's live-voice rules (upstream TalkController's GPT-Live extension, GPTLiveTests and GrokLiveTests). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TalkLiveTest {
    @Test fun theEngineIsGPTLiveOnlyWhenTheGatewayCanStartIt() {
        val config = TalkConfig(chatMode = TalkEngine.GPT_LIVE)
        val on = LiveVoiceStatus(TalkEngine.GPT_LIVE, true)
        val off = LiveVoiceStatus(TalkEngine.GPT_LIVE, false)
        assertEquals(TalkEngine.GPT_LIVE, Talk.engine(config, on, null))
        assertEquals(TalkEngine.STANDARD, Talk.engine(config, off, null))
        assertEquals(TalkEngine.STANDARD, Talk.engine(config, null, TalkEngine.GPT_LIVE))
        assertEquals(TalkEngine.STANDARD, Talk.engine(config, on, TalkEngine.STANDARD))
        assertEquals(TalkEngine.GPT_LIVE, Talk.engine(TalkConfig(), on, TalkEngine.GPT_LIVE))
        // A phone that chose Grok never runs GPT-Live, whatever the gateway's mode.
        assertEquals(TalkEngine.STANDARD, Talk.engine(config, on, TalkEngine.GROK_LIVE))
    }

    @Test fun theEngineIsGrokOnlyWhenChosenAndAvailable() {
        val on = GrokLiveStatus(true)
        assertEquals(TalkEngine.GROK_LIVE, Talk.grokEngine(on, TalkEngine.GROK_LIVE))
        assertEquals(TalkEngine.STANDARD, Talk.grokEngine(GrokLiveStatus(false), TalkEngine.GROK_LIVE))
        assertEquals(TalkEngine.STANDARD, Talk.grokEngine(null, TalkEngine.GROK_LIVE))
        assertEquals(TalkEngine.STANDARD, Talk.grokEngine(on, null))
        assertEquals(TalkEngine.STANDARD, Talk.grokEngine(on, TalkEngine.GPT_LIVE))
        assertEquals(TalkEngine.STANDARD, TalkEngine.fromMode("grok-live"))
        assertEquals(TalkEngine.GROK_LIVE, TalkEngine.fromRaw("grok-live"))
    }

    @Test fun onlyAnExplicitSizeRefusalRetriesWithTheNarrowSeed() {
        assertTrue(Talk.rejectsSeed(VoiceFailure("Too big", "HTTP 413")))
        assertTrue(Talk.rejectsSeed(VoiceFailure("OpenAI said: context_length_exceeded", "HTTP 502")))
        assertTrue(Talk.rejectsSeed(LiveVoiceError.Refused(422, "History is too long")))
        assertFalse(Talk.rejectsSeed(VoiceFailure("Bad gateway", "HTTP 502")))
        assertFalse(Talk.rejectsSeed(VoiceFailure("context length exceeded", "HTTP 503")))
        assertFalse(Talk.rejectsSeed(IllegalStateException("context length exceeded")))
    }

    @Test fun theSeedIsThePersonsWordsAndTheBotsSpokenWords() {
        fun m(id: String, role: ChatMessage.Role, text: String, notice: Boolean = false, pending: Boolean = false) =
            ChatMessage(id, role, listOf(Part.Text(text)), timestamp = 100.0, systemNotice = notice, pending = pending)
        val turns = Talk.seedTurns(listOf(
            m("1", ChatMessage.Role.USER, "Hi"), m("2", ChatMessage.Role.ASSISTANT, "**Hello** there"),
            m("3", ChatMessage.Role.SYSTEM, "Model switched"), m("4", ChatMessage.Role.ASSISTANT, "[SILENT]"),
            m("5", ChatMessage.Role.ASSISTANT, "Notice", notice = true), m("6", ChatMessage.Role.ASSISTANT, "Typing", pending = true),
        ))
        assertEquals(listOf(LiveVoiceWire.Turn(false, "Hi"), LiveVoiceWire.Turn(true, "Hello there")), turns)
        val replies = Talk.spokenReplies(listOf(m("2", ChatMessage.Role.ASSISTANT, "Done."), m("7", ChatMessage.Role.ASSISTANT, "Operation interrupted: waiting")), 50.0)
        assertEquals(listOf("2"), replies.map { it.messageId })
        assertTrue(Talk.spokenReplies(listOf(m("2", ChatMessage.Role.ASSISTANT, "Done.")), 150.0).isEmpty())
    }

    @Test fun theStandardInputsMeanTheLiveOnes() {
        assertEquals(LiveTalkInput.Finish(TalkEnd.Gone), Talk.liveInput(TalkLoopInput.ChatClosed("x")))
        assertEquals(LiveTalkInput.Interrupted(TalkPauseCause.BACKGROUND, null), Talk.liveInput(TalkLoopInput.Interrupted(TalkPauseCause.BACKGROUND, null)))
        assertNull(Talk.liveInput(TalkLoopInput.MicReady))
        assertNull(Talk.liveInput(TalkLoopInput.SpeechFinished))
    }
}
