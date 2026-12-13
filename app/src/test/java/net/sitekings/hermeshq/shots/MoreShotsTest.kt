package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.MoreState
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.pages.ToolTabs
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.more.MoreTab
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
 * Pictures of More, Favorites (and its edit mode) and each More page, light and dark, signed in to upstream's
 * morepages fixture gateway (windows/ci/fixtures/morepages-gateway.py). Skipped unless HERMES_MOREPAGES_CREDENTIALS
 * names the fixture's credentials file ({url, username, password}); pictures go to HERMES_SHOTS_DIR (default build/shots).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class MoreShotsTest {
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

    @Test fun morePages() {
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
                if (page.value == "artifacts") net.sitekings.hermeshq.pages.artifacts.ArtifactsScreen(model, { _, _, _ -> })
                else MoreTab(model, listOf(ToolTabs.KANBAN), page.value, { page.value = it }, { _, _, _ -> })
            }
        }
        model.launch()
        pump(10) { model.phase.value is AppModel.Phase.SignedOut }
        runBlocking { model.signInPassword(c.str("url")!!, c.str("username")!!, c.str("password")!!) }
        model.onForeground()
        check(pump(30) { model.roster.value.bots.isNotEmpty() }) { "roster did not load" }
        pump(30) { MoreState.forModel(model)?.state?.value?.let { it.pluginPages.isNotEmpty() && it.update != null } == true }

        // Favorites as a gateway owner keeps it: the live widgets, then the starter actions.
        val account = (model.phase.value as AppModel.Phase.SignedIn).account.key
        val first = model.roster.value.bots.first().let { it.profile to it.name }
        net.sitekings.hermeshq.ui.more.FavoritesStore.save(app, account,
            (net.sitekings.hermeshq.more.QuickTile.builderOps() + net.sitekings.hermeshq.more.QuickTile.starter(first.first, first.second))
                .fold(net.sitekings.hermeshq.more.QuickTileList(emptyList(), true)) { l, t -> l.add(t) })
        val pages = listOf(null, "star-map", "favorites", "command-center", "usage", "spawn-tree", "passwords", "shopping",
            "import-sessions", "gateway", "plugin-page.notes", "artifacts",
            "tasks", "files", "review", "terminal", "pinned", "marketplace", "capabilities", "connectors", "composio", "messaging", "webhooks")
        for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            prefs.setThemeMode(mode)
            val tag = if (mode == ThemeMode.DARK) "dark" else "light"
            for (p in pages) {
                page.value = p
                pump(if (p?.startsWith("plugin-page.") == true || p == "star-map" || p == "marketplace") 15 else 6)
                rule.waitForIdle()
                rule.onRoot().captureRoboImage("$dir/more-${p ?: "hub"}-$tag.png")
                if (p == null) {
                    // The hub's middle, as the second iPhone screenshot shows it.
                    rule.onAllNodes(androidx.compose.ui.test.hasScrollAction())[0].performTouchInput { swipeUp(startY = bottom * 0.9f, endY = top + bottom * 0.1f) }
                    pump(1); rule.waitForIdle()
                    rule.onRoot().captureRoboImage("$dir/more-hub-mid-$tag.png")
                    rule.onAllNodes(androidx.compose.ui.test.hasScrollAction())[0].performTouchInput { swipeDown(startY = top + bottom * 0.1f, endY = bottom * 0.9f) }
                }
                if (p == "favorites") {
                    rule.onNode(androidx.compose.ui.test.hasText("Edit")).performClickSafely()
                    pump(1); rule.waitForIdle()
                    rule.onRoot().captureRoboImage("$dir/more-favorites-edit-$tag.png")
                    rule.onNode(androidx.compose.ui.test.hasText("Done")).performClickSafely()
                }
            }
        }
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.performClickSafely() {
        runCatching { performClick() }
    }
}
