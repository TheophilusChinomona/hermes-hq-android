package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.AppHost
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
 * Pictures of the real screens, signed in to one of upstream's fixture gateways (sessions-gateway.py --seed demo),
 * to compare against the iOS app's. Skipped unless HERMES_SHOTS_CREDENTIALS names the fixture's credentials file;
 * pictures go to HERMES_SHOTS_DIR (default build/shots).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class ScreenTourTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val creds = System.getenv("HERMES_SHOTS_CREDENTIALS")
    private val dir = System.getenv("HERMES_SHOTS_DIR") ?: "build/shots"

    private fun shot(name: String) {
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    private fun waitFor(text: String, ms: Long = 20_000) =
        rule.waitUntil(ms) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun tour() {
        assumeTrue("no fixture", creds != null && File(creds).exists())
        val c = HermesJson.parseToJsonElement(File(creds!!).readText()).jsonObject
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = AppPrefs.get(app)
        prefs.setThemeMode(ThemeMode.LIGHT)
        val model = AppModel(app)
        // Robolectric's main looper keeps its own clock: run it forward while the real sockets answer.
        fun pump(until: () -> Boolean, seconds: Int = 30): Boolean {
            repeat(seconds * 4) {
                if (until()) return true
                Thread.sleep(250)
                org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
            return until()
        }
        rule.setContent { HermesTheme { AppHost(model) } }
        model.launch()
        pump({ model.phase.value is AppModel.Phase.SignedOut }, 10)
        shot("00-signin-light")
        runBlocking { model.signInPassword(c.str("url")!!, c.str("username")!!, c.str("password")!!) }
        model.onForeground()
        runCatching { check(pump({ model.roster.value.bots.isNotEmpty() && model.sessions.value.rows.isNotEmpty() })) }.onFailure {
            shot("00-stuck")
            error("not loaded: phase=${model.phase.value::class.simpleName} roster=${model.roster.value.bots.size}/${model.roster.value.error} " +
                "loading=${model.roster.value.loading} sessions=${model.sessions.value.rows.size}/${model.sessions.value.error} link=${model.connection?.link?.value}")
        }
        pump({ false }, 2); rule.waitForIdle()
        shot("01-bots-light")

        rule.onAllNodesWithText("Sessions")[0].performClick()
        shot("02-sessions-light")

        val row = model.sessions.value.rows.first { !it.isBackgroundRun && !it.archived }
        rule.onAllNodesWithText(row.displayTitle)[0].performClick()
        pump({ model.chat(row.id, row.profile, row.displayTitle).state.value.messages.isNotEmpty() })
        pump({ false }, 2)
        shot("03-chat-light")

        prefs.setThemeMode(ThemeMode.DARK)
        shot("04-chat-dark")
        androidx.test.espresso.Espresso.pressBack()
        shot("05-sessions-dark")
        rule.onAllNodesWithText("Bots")[0].performClick()
        shot("06-bots-dark")
        prefs.setThemeMode(ThemeMode.LIGHT)
        rule.onAllNodesWithText("More")[0].performClick()
        shot("07-more-light")
        rule.onAllNodesWithText("Settings")[0].performClick()
        pump({ false }, 2)
        shot("08-settings-light")
    }
}
