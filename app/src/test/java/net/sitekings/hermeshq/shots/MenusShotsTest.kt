package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQContextMenuBox
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuHeader
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQMenuPanel
import net.sitekings.hermeshq.ui.kit.HQMenuTile
import net.sitekings.hermeshq.ui.kit.HQMenuTiles
import net.sitekings.hermeshq.ui.kit.HQSubmenu
import net.sitekings.hermeshq.ui.kit.HQTextField
import net.sitekings.hermeshq.ui.kit.HQType
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pictures of the HQ menu kit, light and dark, to compare with the iOS menus (docs/spec/menu-uniformity.md): a bot
 * row's long-press menu (tiles, groups, Mute's durations opened in place), Filter & Sort with a submenu, a chat's ⋯
 * menu, and an alert with a field. Pictures go to HERMES_SHOTS_DIR (default build/shots/menus). No gateway is needed.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class MenusShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = (System.getenv("HERMES_SHOTS_DIR") ?: "build/shots") + "/menus"

    private var page by mutableStateOf("")

    @Composable
    private fun FakeRow(name: String, preview: String) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).clip(CircleShape).background(HQColors.tint))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = HQType.headline, color = HQColors.label)
                Text(preview, style = HQType.subheadline, color = HQColors.label2, maxLines = 2)
            }
        }
    }

    @Composable
    private fun BotMenuContent() {
        HQMenuTiles(listOf(
            HQMenuTile("Talk", Icons.Outlined.GraphicEq) {}, HQMenuTile("Memo", Icons.Outlined.Mic) {}, HQMenuTile("Pin", Icons.Outlined.PushPin) {},
        ))
        HQMenuItem("Bot Info", Icons.Outlined.Info) {}
        HQMenuItem("Change Face", Icons.Outlined.Face) {}
        HQMenuItem("New Chat", Icons.Outlined.Edit) {}
        HQMenuItem("View Sessions", Icons.Outlined.Forum) {}
        HQMenuDivider()
        HQSubmenu("Mute", Icons.Outlined.NotificationsOff) {
            listOf("For 1 Hour", "For 8 Hours", "For 1 Week", "Always").forEach { HQMenuItem(it) {} }
        }
        HQMenuItem("Mark as Unread", Icons.Outlined.MarkEmailUnread) {}
        HQMenuDivider()
        HQSubmenu("Chats Under Ivy", Icons.Outlined.ChatBubbleOutline, value = "Pinned + 2 Recent") {
            HQMenuItem("Off", checked = false) {}
            HQMenuItem("Active", checked = false) {}
            HQMenuItem("Pinned + 2 Recent", checked = true) {}
        }
        HQSubmenu("More", Icons.Outlined.MoreHoriz) {
            HQMenuItem("Edit Bot", Icons.Outlined.Edit) {}
            HQMenuItem("Hide from Bots", Icons.Outlined.Archive) {}
        }
    }

    @Composable
    private fun Page() {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            when (page) {
                "bot-row", "bot-row-mute" -> Column(Modifier.padding(top = 120.dp)) {
                    FakeRow("Hermes", "Done: the release notes are in the shared folder.")
                    HQContextMenuBox(expanded = true, onDismissRequest = {}, title = "Ivy", row = { FakeRow("Ivy", "Want me to check the backups again tonight?") }) {
                        BotMenuContent()
                    }
                    FakeRow("Atlas", "No messages yet")
                }
                "filter", "filter-group" -> Box(Modifier.fillMaxSize().padding(top = 80.dp, end = 12.dp), Alignment.TopEnd) {
                    HQMenuPanel {
                        HQSubmenu("Sort By", Icons.Rounded.SwapVert, value = "Recent") {
                            HQMenuItem("Recent", checked = true) {}
                            HQMenuItem("Created") {}
                            HQMenuItem("Title") {}
                        }
                        HQSubmenu("Group By", Icons.Rounded.ViewAgenda, value = "Project") {
                            listOf("None", "Project", "Bot", "Status").forEach { HQMenuItem(it, checked = it == "Project") {} }
                        }
                        HQMenuDivider()
                        HQMenuHeader("Filter")
                        HQSubmenu("Project", Icons.Rounded.Folder, value = "All Projects") { HQMenuItem("All Projects", checked = true) {} }
                        HQMenuItem("Show Archived", checked = true, subtitle = "12 chats") {}
                        HQMenuDivider()
                        HQMenuItem("Clear Filters") {}
                    }
                }
                "chat-more" -> Box(Modifier.fillMaxSize().padding(top = 80.dp, end = 12.dp), Alignment.TopEnd) {
                    HQMenuPanel(title = "Release checklist") {
                        HQMenuTiles(listOf(HQMenuTile("Share", Icons.Outlined.Share) {}, HQMenuTile("Copy", Icons.Outlined.ContentCopy) {}, HQMenuTile("Pin", Icons.Outlined.PushPin) {}))
                        HQMenuItem("Rename…", Icons.Outlined.Edit) {}
                        HQMenuItem("Move to Project", Icons.AutoMirrored.Outlined.DriveFileMove, value = "Website") {}
                        HQMenuItem("Chat Info", Icons.Outlined.Info) {}
                        HQMenuDivider()
                        HQMenuItem("Archive", Icons.Outlined.Archive) {}
                        HQMenuItem("Delete…", Icons.Outlined.Delete, destructive = true) {}
                    }
                }
                "alert" -> HQAlertDialog(
                    onDismissRequest = {}, title = { Text("Rename Chat") },
                    text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { HQTextField("Release checklist", {}, "Title") } },
                    confirmButton = { HQAlertButton(onClick = {}) { Text("Save") } },
                    dismissButton = { HQAlertButton(onClick = {}) { Text("Cancel") } },
                )
            }
        }
    }

    @Test fun shots() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = AppPrefs.get(app)
        rule.setContent { HermesTheme { Page() } }
        for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            prefs.setThemeMode(mode)
            val suffix = if (mode == ThemeMode.LIGHT) "light" else "dark"
            for (name in listOf("bot-row", "bot-row-mute", "filter", "filter-group", "chat-more", "alert")) {
                page = ""
                rule.waitForIdle()
                page = name
                rule.mainClock.advanceTimeBy(1500)
                rule.waitForIdle()
                when (name) {
                    "bot-row-mute" -> rule.onAllNodesWithText("Mute")[0].performClick()
                    "filter-group" -> rule.onAllNodesWithText("Group By")[0].performClick()
                }
                rule.mainClock.advanceTimeBy(1500)
                rule.waitForIdle()
                captureScreenRoboImage("$dir/$name-$suffix.png")
            }
        }
    }
}
