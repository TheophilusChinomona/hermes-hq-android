package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.more.MessagingScreen
import net.sitekings.hermeshq.ui.more.WebhooksScreen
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
 * Pictures of More › Messaging and More › Webhooks (list and one detail each), light and dark, signed in to
 * upstream's morepages fixture. Skipped unless HERMES_MOREPAGES_CREDENTIALS names the fixture's credentials file;
 * pictures go to HERMES_SHOTS_DIR (default build/shots).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class MessagingWebhooksShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val creds = System.getenv("HERMES_MOREPAGES_CREDENTIALS")
    private val dir = System.getenv("HERMES_SHOTS_DIR") ?: "build/shots"

    private fun pump(seconds: Int, until: () -> Boolean = { false }): Boolean {
        repeat(seconds * 4) {
            if (until()) return true
            Thread.sleep(250)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        return until()
    }

    private fun has(text: String) = runCatching { rule.onNode(hasText(text)).assertExists() }.isSuccess

    private fun tap(text: String) { runCatching { rule.onNode(hasText(text)).performClick() } }

    @Test fun messagingAndWebhooks() {
        assumeTrue("no fixture", creds != null && File(creds).exists())
        val c = HermesJson.parseToJsonElement(File(creds!!).readText()).jsonObject
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = AppPrefs.get(app)
        prefs.setThemeMode(ThemeMode.LIGHT)
        val model = AppModel(app)
        val page = mutableStateOf<String?>(null)
        rule.setContent {
            HermesTheme {
                when (page.value) {
                    "messaging" -> MessagingScreen(model) { }
                    "webhooks" -> WebhooksScreen(model) { }
                    else -> Unit
                }
            }
        }
        model.launch()
        pump(10) { model.phase.value is AppModel.Phase.SignedOut }
        runBlocking { model.signInPassword(c.str("url")!!, c.str("username")!!, c.str("password")!!) }
        model.onForeground()
        check(pump(30) { model.roster.value.bots.isNotEmpty() }) { "roster did not load" }

        for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            prefs.setThemeMode(mode)
            val tag = if (mode == ThemeMode.DARK) "dark" else "light"

            page.value = "messaging"
            check(pump(20) { rule.waitForIdle(); has("Chirp") }) { "messaging did not load" }
            rule.onRoot().captureRoboImage("$dir/messaging-list-$tag.png")
            tap("Chirp"); pump(4) { has("Who Can Message This Bot") }; rule.waitForIdle()
            rule.onRoot().captureRoboImage("$dir/messaging-detail-$tag.png")
            page.value = null; pump(1)

            page.value = "webhooks"
            check(pump(20) { rule.waitForIdle(); has("github-push") }) { "webhooks did not load" }
            rule.onRoot().captureRoboImage("$dir/webhooks-list-$tag.png")
            tap("github-push"); pump(3); rule.waitForIdle()
            rule.onRoot().captureRoboImage("$dir/webhooks-detail-$tag.png")
            page.value = null; pump(1)
        }
    }
}
