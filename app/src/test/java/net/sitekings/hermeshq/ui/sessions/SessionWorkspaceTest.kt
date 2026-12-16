package net.sitekings.hermeshq.ui.sessions

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.actions.SessionMenuItem
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h740dp-xhdpi")
class SessionWorkspaceTest {
    @get:Rule val rule = createComposeRule()

    @Test fun swipeRevealsWithoutWritingAndDeleteRequiresConfirmation() {
        val actions = mutableListOf<SessionMenuItem>()
        rule.setContent {
            SwipeRow(false, false, false, "Demo", {}, { actions.add(it) }) {
                Box(Modifier.fillMaxWidth().height(72.dp).testTag("chat"))
            }
        }
        rule.onNodeWithTag("chat").performTouchInput { swipeRight() }
        rule.onNodeWithText("Unread").assertExists()
        rule.onNodeWithText("Pin").performClick()
        rule.onNodeWithTag("chat").performTouchInput { swipeLeft() }
        rule.onNodeWithText("Archive").assertExists()
        rule.onNodeWithText("More").assertExists()
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf(SessionMenuItem.PIN), actions)
        rule.onNodeWithTag("chat").performTouchInput { swipeLeft() }
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Delete Chat?").assertExists()
        rule.onNodeWithText("Delete").performClick()
        assertEquals(listOf(SessionMenuItem.PIN, SessionMenuItem.DELETE), actions)
    }
}
