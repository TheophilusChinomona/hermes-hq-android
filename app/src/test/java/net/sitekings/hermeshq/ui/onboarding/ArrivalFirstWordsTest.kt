package net.sitekings.hermeshq.ui.onboarding

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.onboarding.FirstRun
import net.sitekings.hermeshq.onboarding.FirstRunCopy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** [first-run] After the hidden greeting: the starters at once, and the ping card once Hermes has said hello. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArrivalFirstWordsTest {
    @get:Rule val rule = createComposeRule()

    @Before fun setUp() = FirstRun.resetForTests()
    @After fun tearDown() = FirstRun.resetForTests()

    private val before = listOf(ChatMessage("a1", Role.ASSISTANT, listOf(Part.Text("Earlier."))))
    private val greeting = ChatMessage("a2", Role.ASSISTANT, listOf(Part.Text("Hi! Ask me anything.")))

    @Test fun theSteps() {
        assertEquals(FirstRun.FirstWordsStep.DONE, FirstRun.firstWordsStep(replied = true, running = false, engaged = true, canAsk = true))
        assertEquals(FirstRun.FirstWordsStep.PING, FirstRun.firstWordsStep(replied = true, running = false, engaged = false, canAsk = true))
        assertEquals(FirstRun.FirstWordsStep.STARTERS, FirstRun.firstWordsStep(replied = true, running = true, engaged = false, canAsk = true))
        assertEquals(FirstRun.FirstWordsStep.STARTERS, FirstRun.firstWordsStep(replied = true, running = false, engaged = false, canAsk = false))
        assertEquals(FirstRun.FirstWordsStep.STARTERS, FirstRun.firstWordsStep(replied = false, running = false, engaged = false, canAsk = true))
    }

    @Test fun theBeatFollowsTheChat() {
        val beat = FirstWordsBeat("a1", null)
        beat.canAsk = true
        beat.update(ChatSession.UiState(messages = before, busy = true), "")
        assertEquals(FirstRun.FirstWordsStep.STARTERS, beat.step)
        // Still streaming: no card yet.
        beat.update(ChatSession.UiState(messages = before + greeting.copy(parts = listOf(Part.Text("Hi", open = true))), busy = true), "")
        assertEquals(FirstRun.FirstWordsStep.STARTERS, beat.step)
        beat.update(ChatSession.UiState(messages = before + greeting, busy = false), "")
        assertEquals(FirstRun.FirstWordsStep.PING, beat.step)
        beat.closePing()
        assertEquals(FirstRun.FirstWordsStep.STARTERS, beat.step)
        beat.update(ChatSession.UiState(messages = before + greeting, busy = false), "")
        assertEquals(FirstRun.FirstWordsStep.STARTERS, beat.step)
        // Typing ends it.
        beat.update(ChatSession.UiState(messages = before + greeting), "W")
        assertEquals(FirstRun.FirstWordsStep.DONE, beat.step)

        // A message of your own ends it too.
        val other = FirstWordsBeat("a1", null)
        other.update(ChatSession.UiState(messages = before + ChatMessage("u1", Role.USER, listOf(Part.Text("Hello")))), "")
        assertEquals(FirstRun.FirstWordsStep.DONE, other.step)
    }

    @Test fun startersAndThePingCardDraw() {
        val beat = FirstWordsBeat("a1", null)
        val picked = ArrayList<String>()
        rule.setContent { ArrivalFirstWordsDock(beat) { picked += it } }
        rule.onNodeWithText(FirstRunCopy.STARTERS[0]).assertExists()
        rule.onNodeWithTag("chat.firstRun.ping").assertDoesNotExist()
        rule.runOnIdle {
            beat.canAsk = true
            beat.update(ChatSession.UiState(messages = before + greeting), "")
        }
        rule.onNodeWithText(FirstRunCopy.PING_TITLE).assertExists()
        rule.onNodeWithText(FirstRunCopy.PING_ON).assertExists()
        rule.waitForIdle()
        assertTrue(FirstRun.pingAsked)
        rule.onNodeWithTag("chat.firstRun.ping.close").performClick()
        rule.onNodeWithTag("chat.firstRun.ping").assertDoesNotExist()
        rule.onNodeWithTag("chat.firstRun.starter.2", useUnmergedTree = true).performClick()
        assertEquals(listOf(FirstRunCopy.STARTERS[2]), picked)
    }
}
