package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasContentDescription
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
import net.sitekings.hermeshq.ui.more.TasksScreen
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
 * Pictures of More › Tasks, light and dark, signed in to upstream's pages fixture: the overview, Today, Inbox, New Task
 * and a task's page. Skipped unless HERMES_MOREPAGES_CREDENTIALS names the credentials file; pictures go to
 * HERMES_SHOTS_DIR (default build/shots). Only reads: nothing is added, changed or deleted.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class TasksShotsTest {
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

    private fun shot(name: String) { pump(2); rule.waitForIdle(); rule.onRoot().captureRoboImage("$dir/$name.png") }

    private fun tap(m: androidx.compose.ui.test.SemanticsMatcher) { runCatching { rule.onAllNodes(m)[0].performClick() }; pump(2) }

    @Test fun tasksPages() {
        assumeTrue("no fixture", creds != null && File(creds).exists())
        val c = HermesJson.parseToJsonElement(File(creds!!).readText()).jsonObject
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = AppPrefs.get(app)
        prefs.setThemeMode(ThemeMode.LIGHT)
        val model = AppModel(app)
        val epoch = androidx.compose.runtime.mutableIntStateOf(0)
        rule.setContent {
            HermesTheme {
                androidx.compose.runtime.key(epoch.intValue) { TasksScreen(model, onBack = {}, openChat = { _, _, _ -> }) }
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
            epoch.intValue++
            pump(8) { runCatching { rule.onAllNodes(hasText("My Lists")).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false) }
            shot("tasks-overview-$tag")
            tap(hasText("Today")); shot("tasks-today-$tag")
            tap(hasContentDescription("Back"))
            tap(hasText("Inbox")); shot("tasks-inbox-$tag")
            // A fixture task with steps and a bot's note: its page.
            tap(hasText("Call the dentist"))
            shot("tasks-detail-$tag")
            tap(hasText("Done")); tap(hasContentDescription("Back"))
            tap(hasContentDescription("New Task")); shot("tasks-new-$tag")
            epoch.intValue++
        }
    }
}
