package net.sitekings.hermeshq.ui.chat

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import net.sitekings.hermeshq.chat.ThinkingLevels
import net.sitekings.hermeshq.settings.ThinkingDrive
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Thinking's real discrete control: its spoken value and commit callback follow the model's actual stop list. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EffortMotionTest {
    @get:Rule val rule = createComposeRule()

    @Test fun revAcceleratesAndStopsImmediatelyOnRelease() {
        val drive = ThinkingDrive.AFTERBURNER
        assertEquals(1.6f, beatRate(drive, 0f), 0.001f)
        assertEquals(22f, beatRate(drive, 1f), 0.001f)
        assertEquals(28f, beatRate(ThinkingDrive.LIGHTSPEED, 1f), 0.001f)
        assertEquals(0f, beatRate(ThinkingDrive.CALM, 1f), 0f)
        val rev = DrivePulse(drive)
        val low = (1..100).count { rev.advance(0.01f, 0.2f, true) }
        val high = (1..100).count { rev.advance(0.01f, 1f, true) }
        assertTrue(high > low * 3)
        assertTrue(rev.strength > 0.9f)
        repeat(150) { assertTrue(!rev.advance(0.01f, 1f, false)) }
        assertEquals(0f, rev.strength, 0f)
    }

    @Test fun sliderAnnouncesAndCommitsDiscreteEffortStops() {
        var picked: String? = null
        rule.setContent { ThinkingSlider("medium") { picked = it } }
        rule.onNodeWithText("Medium · Thinks it through").assertExists()
        rule.onNodeWithContentDescription("Thinking").performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
            assertEquals(true, setProgress(ThinkingLevels.stops.lastIndex.toFloat()))
        }
        rule.waitForIdle()
        rule.onNodeWithText("Ultra · Goes all out").assertExists()
        assertEquals(ThinkingLevels.stops.last(), picked)
    }

    @Test fun unknownEffortFallsBackToSupportedMediumStop() {
        rule.setContent { ThinkingSlider("provider-custom-level") {} }
        rule.onNodeWithText("Medium · Thinks it through").assertExists()
    }
}
