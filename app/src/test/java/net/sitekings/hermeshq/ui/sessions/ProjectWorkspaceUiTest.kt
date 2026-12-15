package net.sitekings.hermeshq.ui.sessions

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import net.sitekings.hermeshq.sessions.SessionProjectState
import net.sitekings.hermeshq.ui.HermesTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Focused coverage for the Projects directory's compact rows and real row actions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProjectWorkspaceUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun directoryShowsMonogramStatusFavoriteAndStartsChat() {
        var opened = 0
        var created = 0
        rule.setContent {
            HermesTheme {
                Column {
                    ProjectsCaption(count = 1, action = "Edit", onAction = {}, onCreate = {})
                    ProjectDirectoryRow(
                        key = "~/Projects/hermes", title = "Hermes HQ", home = false, color = null,
                        status = "Working", state = SessionProjectState.WORKING,
                        preview = "Build Android app settings", favorite = true,
                        onClick = { opened++ }, onNewChat = { created++ },
                    )
                }
            }
        }
        rule.onNodeWithText("Projects").assertIsDisplayed()
        rule.onNodeWithText("HH").assertIsDisplayed()
        rule.onNodeWithText("Working").assertIsDisplayed()
        rule.onNodeWithText("Build Android app settings").assertIsDisplayed()
        rule.onAllNodesWithContentDescription("Favorite").assertCountEquals(1)
        rule.onNodeWithTag("sessions.project.new.Hermes HQ").performClick()
        rule.runOnIdle { assertEquals(1, created); assertEquals(0, opened) }
        rule.onNodeWithTag("sessions.project.Hermes HQ").performClick()
        rule.runOnIdle { assertEquals(1, opened) }
    }

    @Test fun homeUsesHomeMarkAndDirectoryCaptionCanCreate() {
        var created = 0
        rule.setContent {
            HermesTheme {
                Column {
                    ProjectsCaption(count = 0, action = null, onAction = null, onCreate = { created++ })
                    ProjectDirectoryRow(
                        key = "home", title = "Home", home = true, color = null, status = null,
                        state = SessionProjectState.QUIET, preview = "Chats without a project", favorite = false,
                        onClick = {}, onNewChat = null,
                    )
                }
            }
        }
        rule.onNodeWithTag("sessions.projects.create").performClick()
        rule.runOnIdle { assertEquals(1, created) }
        rule.onNodeWithText("Chats without a project").assertIsDisplayed()
        rule.onNodeWithText("Home").assertIsDisplayed()
    }
}
