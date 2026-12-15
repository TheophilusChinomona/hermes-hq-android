package net.sitekings.hermeshq.ui.voice

import androidx.activity.ComponentActivity
import org.junit.Assert.assertEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.voice.MemoController
import net.sitekings.hermeshq.voice.MemoGestureState
import net.sitekings.hermeshq.voice.MemoPhase
import net.sitekings.hermeshq.voice.TalkDockState
import net.sitekings.hermeshq.voice.TalkStatus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class VoiceSurfaceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun talkIntroOffersBothActionsAndPreservesCallbackRouting() {
        var starts = 0
        var dismisses = 0
        rule.setContent {
            HermesTheme {
                TalkIntroContent("Demo", false, true, onStart = { starts++ }, onLater = { dismisses++ })
            }
        }
        rule.onNodeWithText("Talk with Demo").assertExists()
        rule.onNodeWithText("Just Talk").assertExists()
        rule.onNodeWithText("Interrupt Anytime").assertExists()
        rule.onNodeWithText("Start Talking").performClick()
        rule.onNodeWithText("Not Now").performClick()
        assertEquals(1, starts)
        assertEquals(1, dismisses)
    }

    @Test fun activeDockExposesSpeakerMicInterruptAndEndActions() {
        rule.setContent {
            HermesTheme {
                val view = TalkDockState.view(TalkStatus.SPEAKING, false, false, false,
                    net.sitekings.hermeshq.voice.TalkSilence.OK, true, "Demo")
                TalkBar(net.sitekings.hermeshq.voice.Talk.Ui(live = true, name = "Demo", status = TalkStatus.SPEAKING,
                    elapsed = 73.0, view = view))
            }
        }
        rule.onNodeWithContentDescription("Speaker").assertExists().assertHasClickAction()
        rule.onNodeWithContentDescription("Mute Microphone").assertExists().assertHasClickAction()
        rule.onNodeWithContentDescription("Interrupt").assertExists().assertHasClickAction()
        rule.onNodeWithContentDescription("End Voice Conversation").assertExists().assertHasClickAction()
        rule.onNodeWithText("Speaking").assertExists()
        rule.onNodeWithText("Demo · 1:13").assertExists()
    }

    @Test fun lockedMemoRowExposesDeleteStopAndSendControls() {
        rule.setContent {
            HermesTheme {
                LockedRow(MemoController.Ui(gesture = MemoGestureState.IDLE.copy(phase = MemoPhase.LOCKED, seconds = 7.4)))
            }
        }
        rule.onNodeWithContentDescription("Delete").assertExists().assertHasClickAction()
        rule.onNodeWithContentDescription("Stop Recording").assertExists().assertHasClickAction()
        rule.onNodeWithContentDescription("Send").assertExists().assertHasClickAction()
        rule.onNodeWithText("0:07").assertExists()
    }
}
