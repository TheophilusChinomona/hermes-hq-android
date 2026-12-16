package net.sitekings.hermeshq.pages.kanban

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h740dp-xhdpi")
class KanbanSurfaceTest {
    @get:Rule val rule = createComposeRule()

    @Test fun finishedTaskShowsTimestampAndReopensOnlyOnceWhileBusy() {
        val busy = androidx.compose.runtime.mutableStateOf(false)
        var calls = 0
        rule.setContent { FinishedPanel("12:30", busy.value) { calls++; busy.value = true } }
        rule.onNodeWithText("12:30").assertExists()
        rule.onNodeWithText("Reopen").performClick()
        rule.onNodeWithText("Moving…").assertIsNotEnabled()
        assertEquals(1, calls)
    }

    @Test fun swipeOnlyRevealsAndReopenUsesTheExistingReadyTransition() {
        val calls = mutableListOf<String>()
        rule.setContent {
            TaskSwipe("done", { calls.add(it) }, { calls.add("menu") }, { calls.add("archive") }, { calls.add("confirm") }) {
                Box(Modifier.fillMaxWidth().height(80.dp).testTag("task"))
            }
        }
        rule.onNodeWithTag("task").performTouchInput { swipeRight() }
        rule.onNodeWithText("Reopen").performClick()
        assertEquals(listOf("ready"), calls)
        rule.onNodeWithTag("task").performTouchInput { swipeLeft() }
        rule.onNodeWithText("More").assertExists()
        rule.onNodeWithText("Archive").assertExists()
        assertEquals(listOf("ready"), calls)
        rule.onNodeWithText("Delete").performClick()
        assertEquals(listOf("ready", "confirm"), calls)
    }

    @Test fun runningCannotReopenOrArchive() {
        rule.setContent {
            TaskSwipe("running", {}, {}, {}, {}) {
                Box(Modifier.fillMaxWidth().height(80.dp).testTag("task"))
            }
        }
        rule.onNodeWithTag("task").performTouchInput { swipeRight() }
        rule.onNodeWithText("Reopen").assertDoesNotExist()
        rule.onNodeWithTag("task").performTouchInput { swipeLeft() }
        rule.onNodeWithText("Archive").assertDoesNotExist()
        rule.onNodeWithText("Delete").assertExists()
    }
}
