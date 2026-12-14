package net.sitekings.hermeshq.ui.sessions

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import net.sitekings.hermeshq.sessions.SessionProjectState
import net.sitekings.hermeshq.ui.HermesTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A closed project with a chat at work shows the working spinner; a quiet one doesn't. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProjectRowWorkingTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun spinnerOnlyWhileAChatWorks() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HermesTheme {
                androidx.compose.foundation.layout.Column {
                    ProjectDirectoryRow("website", "Website", home = false, color = null, status = "Working",
                        state = SessionProjectState.WORKING, preview = "Homepage hero refresh", favorite = false,
                        onClick = {}, onNewChat = {}, working = true)
                    ProjectDirectoryRow("notes", "Notes", home = false, color = null, status = null,
                        state = SessionProjectState.QUIET, preview = "No recent chats", favorite = false,
                        onClick = {}, onNewChat = {}, working = false)
                }
            }
        }
        rule.mainClock.advanceTimeBy(100)
        rule.onAllNodesWithTag("sessions.project.working.Website", useUnmergedTree = true).assertCountEquals(1)
        rule.onAllNodesWithTag("sessions.project.working.Notes", useUnmergedTree = true).assertCountEquals(0)
    }
}
