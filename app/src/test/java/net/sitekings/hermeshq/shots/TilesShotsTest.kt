package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.runBlocking
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.demo.DemoTiles
import net.sitekings.hermeshq.more.GatewayTileDisk
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.more.ChangeTileMode
import net.sitekings.hermeshq.ui.more.ChangeTileSheet
import net.sitekings.hermeshq.ui.more.MoreTab
import net.sitekings.hermeshq.ui.more.NewTileSheet
import net.sitekings.hermeshq.ui.more.TileVersionsSheet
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
 * [tiles-v2] Pictures of Tiles on the demo gateway (its tiles, versions and a live tile), New Tile, Change Tile and
 * Versions. Skipped unless HQ_TILESHOTS=1; pictures go to build/shots/tiles.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class TilesShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = File(System.getenv("HERMES_SHOTS_DIR") ?: "build/shots", "tiles").apply { mkdirs() }

    private fun pump(seconds: Int, until: () -> Boolean = { false }): Boolean {
        repeat(seconds * 4) {
            if (until()) return true
            Thread.sleep(250)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        return until()
    }

    private fun shot(name: String) { pump(2); rule.waitForIdle(); captureScreenRoboImage(File(dir, "$name.png").path) }

    @Test fun tiles() {
        assumeTrue("Tiles screenshots: set HQ_TILESHOTS=1", System.getenv("HQ_TILESHOTS") == "1")
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        AppPrefs.get(app).setThemeMode(ThemeMode.LIGHT)
        val model = AppModel(app)
        val screen = mutableStateOf("blank")
        rule.setContent {
            HermesTheme {
                val bots = model.roster.collectAsState().value.bots
                when (screen.value) {
                    "new" -> NewTileSheet(bots, emptyList(), "main", {}) {}
                    "change" -> ChangeTileSheet("Revenue This Week", "Ledger", "Updated 10 min ago · hourly", ChangeTileMode.CHANGE, "Make it a bar chart, compare with last month", {}) {}
                    "versions" -> TileVersionsSheet("Revenue This Week", "Ledger", DemoTiles.REVENUE, GatewayTileDisk(model.connection!!.http, "ledger"), true, {}) {}
                    "blank" -> Unit
                    else -> MoreTab(model, emptyList(), "pinned", {}, { _, _, _ -> })
                }
            }
        }
        model.launch()
        pump(10) { model.phase.value is AppModel.Phase.SignedOut }
        runBlocking { model.signInDemo() }
        model.onForeground()
        check(pump(30) { model.roster.value.bots.isNotEmpty() }) { "demo did not load" }
        // Tiles opens once the gateway is connected, as from More.
        screen.value = "tiles"
        check(pump(20) { rule.onAllNodesWithText("Tiles").fetchSemanticsNodes().isNotEmpty() })
        pump(6)
        shot("01-tiles")
        screen.value = "new"; shot("02-new-tile")
        screen.value = "change"; shot("03-change-tile")
        screen.value = "versions"
        check(pump(20) { rule.onAllNodesWithText("Version 2").fetchSemanticsNodes().isNotEmpty() }) { "versions never showed" }
        shot("04-versions")
    }
}
