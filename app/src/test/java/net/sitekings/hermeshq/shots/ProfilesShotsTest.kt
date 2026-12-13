package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.profiles.ProfileInfo
import net.sitekings.hermeshq.profiles.ProfileList
import net.sitekings.hermeshq.profiles.ProfileNames
import net.sitekings.hermeshq.profiles.ProfilesController
import net.sitekings.hermeshq.profiles.UnfinishedDelete
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.profiles.AlertButton
import net.sitekings.hermeshq.ui.profiles.AlertCard
import net.sitekings.hermeshq.ui.profiles.BotProfilesList
import net.sitekings.hermeshq.ui.profiles.DeleteBody
import net.sitekings.hermeshq.ui.profiles.EXPORT_MESSAGE
import net.sitekings.hermeshq.ui.profiles.ExportedBody
import net.sitekings.hermeshq.ui.profiles.ImportBody
import net.sitekings.hermeshq.ui.profiles.LocalProfileLook
import net.sitekings.hermeshq.ui.profiles.NewProfileContent
import net.sitekings.hermeshq.ui.profiles.NewProfileDraft
import net.sitekings.hermeshq.ui.profiles.NewProfileSource
import net.sitekings.hermeshq.ui.profiles.ProfileDetailPage
import net.sitekings.hermeshq.ui.profiles.ProfileLook
import net.sitekings.hermeshq.ui.profiles.ProfileScopePicker
import net.sitekings.hermeshq.ui.profiles.RenameBody
import net.sitekings.hermeshq.ui.profiles.ScopeChoice
import net.sitekings.hermeshq.ui.profiles.deleteMessage
import net.sitekings.hermeshq.ui.profiles.renameButtons
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pictures of More › Bot Profiles and its sheets and alerts, light and dark, from demo data (no gateway needed).
 * Pictures go to HERMES_SHOTS_DIR (default build/shots/profiles).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class ProfilesShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = (System.getenv("HERMES_SHOTS_DIR") ?: "build/shots") + "/profiles"

    private val profiles = listOf(
        ProfileInfo("default", "/home/demo/.hermes", true, "claude-sonnet-5", "anthropic", true, 24, description = "General helper"),
        ProfileInfo("inbox-triage", "/home/demo/.hermes/profiles/inbox-triage", false, "gpt-5.2-mini", "openai", true, 12,
            description = "Sorts the example.com inbox", hasAlias = true),
        ProfileInfo("research", "/home/demo/.hermes/profiles/research", false, "claude-opus-5", "anthropic", false, 31,
            distributionName = "research-kit", distributionVersion = "1.2.0", hasAlias = true, description = "Reads papers and writes briefs", descriptionAuto = true),
        ProfileInfo("release-notes", "/home/demo/.hermes/profiles/release-notes", false, null, null, true, 1, hasAlias = true),
    )
    private val unfinished = listOf(UnfinishedDelete("old-helper", "/home/demo/.hermes/profiles/old-helper",
        "Deletion of profile 'old-helper' did not finish: its folder still holds its files. Keep it with `hermes profile rename old-helper <new-name>`, or finish deleting it with `hermes profile delete old-helper`."))
    private val state = ProfilesController.State(ProfileList(profiles, unfinished), active = "inbox-triage", loading = false)
    private val names = mapOf("default" to "Hermes", "inbox-triage" to "Inbox Triage", "research" to "Research", "release-notes" to "Release Notes")
    private val look: (String) -> ProfileLook = { ProfileLook(names[it], Head.default(it)) }


    private fun shots(name: String, content: @Composable () -> Unit) {
        val prefs = AppPrefs.get(ApplicationProvider.getApplicationContext())
        prefs.setThemeMode(ThemeMode.LIGHT)
        rule.setContent {
            HermesTheme { androidx.compose.runtime.CompositionLocalProvider(LocalProfileLook provides look) { content() } }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name-light.png")
        prefs.setThemeMode(ThemeMode.DARK)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name-dark.png")
        prefs.setThemeMode(ThemeMode.LIGHT)
    }

    /** A page under the dim an alert or sheet puts over it. */
    @Composable
    private fun Over(content: @Composable () -> Unit, top: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize()) {
            content()
            Box(Modifier.fillMaxSize().background(Color(0x66000000)))
            top()
        }
    }

    @Composable private fun List() = BotProfilesList(state, canWrite = true, onBack = {}, onOpen = {}, onSheet = {}, onRefresh = {})

    @Test fun list() = shots("01-bot-profiles") { List() }

    @Test fun detail() = shots("02-profile-detail") {
        ProfileDetailPage(profiles[2], active = false, canWrite = true, busy = null, hasChat = true, notice = null, onBack = {}, onSheet = {}, onOpenChat = {})
    }

    @Test fun newProfile() = shots("03-new-profile") {
        val draft = NewProfileDraft(NewProfileSource.CLONE, "inbox-triage").apply { name = "support-desk" }
        Over({ List() }) {
            Column(Modifier.fillMaxSize().padding(top = 48.dp)) {
                Box(Modifier.fillMaxWidth().fillMaxHeight().clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                    .background(net.sitekings.hermeshq.ui.profiles.ProfileColors.page)) {
                    NewProfileContent(draft, profiles, state.list.takenNames, busy = false, error = null, title = "New Profile", onCancel = {}, onSubmit = {})
                }
            }
        }
    }

    @Test fun newProfileTakenName() = shots("04-new-profile-taken") {
        val draft = NewProfileDraft(NewProfileSource.TEMPLATE, "research").apply { name = "Inbox Triage" }
        Over({ List() }) {
            Column(Modifier.fillMaxSize().padding(top = 48.dp)) {
                Box(Modifier.fillMaxWidth().fillMaxHeight().clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                    .background(net.sitekings.hermeshq.ui.profiles.ProfileColors.page)) {
                    NewProfileContent(draft, profiles, state.list.takenNames, busy = false, error = null, title = "New Profile", onCancel = {}, onSubmit = {})
                }
            }
        }
    }

    @Test fun rename() = shots("05-rename") {
        val p = profiles[1]
        Over({ List() }) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                AlertCard("Rename Bot", null, renameButtons(p, "inbox_triage", state.list.takenNames, false, {}) {}) {
                    RenameBody(p, "inbox_triage", state.list.takenNames, null) {}
                }
            }
        }
    }

    @Test fun delete() = shots("06-delete") {
        val p = profiles[3]
        Over({ List() }) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                AlertCard("Delete “Release Notes”?", deleteMessage("Release Notes"), listOf(
                    AlertButton("Cancel") {}, AlertButton("Delete Bot", bold = true, destructive = true, enabled = true) {},
                )) { DeleteBody(p, unfinished, "release-notes", null) {} }
            }
        }
    }

    @Test fun export() = shots("07-export") {
        Over({ List() }) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                Column {
                    AlertCard("Export “Research”", EXPORT_MESSAGE, listOf(AlertButton("Cancel") {}, AlertButton("Export", bold = true) {}))
                }
            }
        }
    }

    @Test fun exported() = shots("08-exported") {
        Over({ List() }) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                AlertCard("Profile Exported", null, listOf(AlertButton("Save to Files…", bold = true) {}, AlertButton("Share…") {}, AlertButton("Done") {})) {
                    ExportedBody("research.tar.gz", 2_457_600, null, null)
                }
            }
        }
    }

    @Test fun import() = shots("09-import") {
        Over({ List() }) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                AlertCard("Import Profile", "Adds a new profile from “inbox-triage.tar.gz”. Nothing on your gateway is replaced.",
                    listOf(AlertButton("Cancel") {}, AlertButton("Import", bold = true, enabled = false) {})) {
                    ImportBody("inbox-triage", ProfileNames.check("inbox-triage", state.list.takenNames), null) {}
                }
            }
        }
    }

    @Test fun scopePicker() = shots("10-scope-picker") {
        Column(Modifier.fillMaxSize().background(net.sitekings.hermeshq.ui.profiles.ProfileColors.page).padding(top = 48.dp)) {
            ProfileScopePicker(
                listOf(ScopeChoice("default", "Hermes", Head.default("default")), ScopeChoice("inbox-triage", "Inbox Triage", Head.default("inbox-triage"))),
                "inbox-triage", {},
            )
        }
    }
}
