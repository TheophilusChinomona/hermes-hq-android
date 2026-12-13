package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.SettingsScreen
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.settings.bots.BotInfoFlow
import net.sitekings.hermeshq.ui.HermesTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import javax.crypto.KeyGenerator

/**
 * Settings, its main pages, Bot Info, Edit Bot and Edit Head, light and dark, signed in to upstream's settings fixture
 * (settings-gateway.py --hermes-cookies --own-profile-configs). Skipped unless HERMES_SETTINGS_SHOTS_CREDENTIALS names
 * the fixture's credentials file; pictures go to HERMES_SHOTS_DIR (default build/shots/settings).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class SettingsShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val creds = System.getenv("HERMES_SETTINGS_SHOTS_CREDENTIALS")
    private val dir = System.getenv("HERMES_SHOTS_DIR") ?: "build/shots/settings"

    private fun pump(seconds: Int = 2, until: () -> Boolean = { false }): Boolean {
        repeat(seconds * 4) {
            if (until()) return true
            Thread.sleep(250)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        return until()
    }

    private fun shot(name: String) {
        pump(1); rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    private fun reveal(text: String) {
        rule.onAllNodes(hasScrollAction())[0].performScrollToNode(hasText(text)); pump(1)
    }

    private fun tap(text: String) {
        runCatching { reveal(text) }   // a row half below the fold takes no tap
        rule.onAllNodesWithText(text)[0].performClick()
        pump(3)
    }

    private fun back() {
        androidx.test.espresso.Espresso.pressBack()
        pump(1)
    }

    @Test fun settingsTour() {
        assumeTrue("no fixture", creds != null && File(creds).exists())
        val c = HermesJson.parseToJsonElement(File(creds!!).readText()).jsonObject
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = AppPrefs.get(app)
        prefs.setThemeMode(ThemeMode.LIGHT)
        val model = AppModel(app)
        var screen by mutableStateOf("settings")
        rule.setContent {
            HermesTheme {
                when (screen) {
                    "settings" -> SettingsScreen(model) {}
                    else -> BotInfoFlow(model, screen) {}
                }
            }
        }
        model.launch()
        pump(10) { model.phase.value is AppModel.Phase.SignedOut }
        runBlocking { model.signInPassword(c.str("url")!!, c.str("username")!!, c.str("password")!!) }
        model.onForeground()
        check(pump(30) { model.roster.value.bots.size > 1 }) { "roster not loaded" }

        for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            val tag = mode.name.lowercase()
            prefs.setThemeMode(mode)
            screen = "settings"
            pump(4)
            shot("01-root-top-$tag")
            reveal("Advanced")
            shot("02-root-middle-$tag")
            reveal("Backup & Reset")
            shot("03-root-bottom-$tag")
            if (mode == ThemeMode.LIGHT) {
                tap("About"); pump(2); tap("Diagnostics"); pump(2); shot("14b-diagnostics-$tag"); back(); back()
                listOf("Backup & Reset" to "15-backup", "About" to "14-about", "Billing" to "13-billing", "Providers" to "12-providers", "Keys" to "11-keys")
                    .forEach { (row, name) -> tap(row); pump(3); shot("$name-$tag"); back() }
                rule.onAllNodes(hasScrollAction())[0].performScrollToIndex(0); pump(1)
            }
            rule.onAllNodes(hasScrollAction())[0].performScrollToIndex(0); pump(1)
            tap("Appearance"); shot("04-appearance-$tag")
            if (mode == ThemeMode.LIGHT) {
                tap("Tabs"); shot("04b-tabs-$tag"); back()
                tap("App Icon"); shot("04c-app-icon-$tag"); back()
            }
            back()
            tap("Chat"); shot("05-chat-$tag"); back()
            if (mode == ThemeMode.LIGHT) {
                tap("Sounds & Haptics"); shot("06-sounds-$tag"); back()
                tap("Notifications"); shot("07-notifications-$tag"); back()
                tap("Device Access"); shot("07b-device-access-$tag"); back()
                tap("Models"); shot("08-models-$tag")
                tap("Context Window"); pump(3); shot("08b-context-window-$tag"); back()
                tap("Mixture of Agents"); pump(4); shot("08c-mixture-of-agents-$tag"); back(); back()
                tap("Proactivity (Beta)"); pump(4); shot("17-proactivity-$tag"); back()
                tap("Advanced"); shot("18-advanced-$tag"); back()
                tap("Safety"); shot("09-safety-$tag")
                tap("Approvals"); pump(3); shot("09b-approvals-$tag"); back(); back()
                tap("Capabilities"); pump(4); shot("10-capabilities-skills-$tag")
                tap("Connectors"); pump(4); shot("10b-capabilities-connectors-$tag"); back()
                rule.onAllNodes(hasScrollAction())[0].performScrollToIndex(0); pump(1)
            }
            tap(model.connection?.http?.account?.let { net.sitekings.hermeshq.settings.GatewayNaming.title(it) } ?: "Your Gateway")
            shot("16-gateway-$tag"); back()

            screen = "ivy"
            pump(4)
            shot("20-bot-info-$tag")
            tap("Edit"); shot("21-edit-bot-$tag")
            tap("Edit Head"); pump(4); shot("22-edit-head-$tag")
            reveal("My Style")
            shot("23-edit-head-lower-$tag")
            tap("Cancel"); tap("Cancel")
            tap("Brain"); shot("20b-bot-info-brain-$tag")
            tap("Chats"); shot("20c-bot-info-chats-$tag")
            tap("Settings"); shot("20d-bot-info-settings-$tag")
            if (mode == ThemeMode.LIGHT) {
                tap("Duplicate Bot"); pump(3); shot("20e-bot-info-duplicate-$tag"); back(); pump(2)
            }
            tap("About")
            if (mode == ThemeMode.LIGHT) {
                tap("Skills"); pump(4); shot("24-bot-skills-$tag"); back()
            }
        }
    }
}
