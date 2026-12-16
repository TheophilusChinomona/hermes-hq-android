package net.sitekings.hermeshq.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.chat.attachments.MessageAttachment
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.attachments.PhotoGrid
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class ChatSurfaceTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun headerDoesNotRepeatChatTitleAsItsStatusCapsule() {
        val title = "Launch week summary"
        rule.setContent {
            HermesTheme {
                ChatHeader(
                    title = title, model = "Sonnet 4.5", head = null, unread = 0,
                    onBack = {}, titleMenu = { _, _ -> }, more = { ChatOverflowButton {} },
                    status = title, statusColor = Color.Gray,
                )
            }
        }
        rule.onNodeWithContentDescription("$title, Sonnet 4.5").assertHasClickAction()
        rule.onNodeWithText(title).assertDoesNotExist()
    }

    @Test fun selectedThumbnailsAndMessageEntryShareOneFloatingComposerSurface() {
        rule.setContent {
            HermesTheme {
                ComposerSurface(
                    attachmentTray = { Text("Selected photo") },
                    modifier = Modifier.testTag("composer-surface"),
                ) { Text("Message entry") }
            }
        }
        val surface = rule.onNodeWithTag("composer-surface").fetchSemanticsNode().boundsInRoot
        val thumbnail = rule.onNodeWithText("Selected photo").fetchSemanticsNode().boundsInRoot
        val entry = rule.onNodeWithText("Message entry").fetchSemanticsNode().boundsInRoot
        assertTrue(surface.left <= thumbnail.left && surface.right >= thumbnail.right && surface.top <= thumbnail.top && surface.bottom >= thumbnail.bottom)
        assertTrue(surface.left <= entry.left && surface.right >= entry.right && surface.top <= entry.top && surface.bottom >= entry.bottom)
        assertTrue(thumbnail.bottom <= entry.top)
    }

    @Test fun sentGalleryShowsFourAccessibleTilesAndAnOverflowCount() {
        val photos = (1..6).map { index ->
            MessageAttachment(
                MessageAttachment.Kind.IMAGE,
                MessageAttachment.Source.Gateway("/demo/photo$index.jpg"),
                "photo$index.jpg",
            )
        }
        rule.setContent {
            HermesTheme {
                Column { PhotoGrid(photos, 280.dp) { } }
            }
        }
        for (index in 1..3) rule.onNodeWithContentDescription("Photo, photo$index.jpg").assertExists()
        rule.onNodeWithContentDescription("Photo, photo4.jpg, and 2 more").assertExists()
        rule.onNodeWithContentDescription("Photo, photo5.jpg").assertDoesNotExist()
    }

    @Test fun chatHeaderTitleAndSubtitleRemainDistinctWhenStatusIsActive() {
        rule.setContent {
            HermesTheme {
                ChatHeader(
                    title = "Session 14", model = "Sonnet 4.5", head = null, unread = 0,
                    onBack = {}, titleMenu = { _, _ -> }, more = { ChatOverflowButton {} },
                    subtitle = "Scout", status = "Working…", statusColor = Color.Gray,
                )
            }
        }
        rule.onNodeWithContentDescription("Session 14, Scout, Sonnet 4.5").assertHasClickAction()
        rule.onNodeWithText("Working…").assertExists()
    }
}
