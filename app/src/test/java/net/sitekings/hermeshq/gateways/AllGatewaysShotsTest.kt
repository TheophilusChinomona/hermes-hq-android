package net.sitekings.hermeshq.gateways

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.SavedAccounts
import net.sitekings.hermeshq.net.SavedCookie
import net.sitekings.hermeshq.ui.AppHost
import net.sitekings.hermeshq.ui.GatewaySwitcherMenu
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.kit.LargeTitleHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator

/**
 * All Gateways Together and the title menu's news, drawn offline with invented gateways: the demo gateway in use, a
 * second sign-in to the in-process demo gateway as "Studio" (its own socket, its own bots with the same names), and a
 * signed-out "Home Server" painted from what this phone cached for it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class AllGatewaysShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = (System.getenv("HERMES_SHOTS_DIR") ?: "build/shots") + "/gateways"

    private fun pump(seconds: Int = 2, until: () -> Boolean = { false }): Boolean {
        repeat(seconds * 4) {
            if (until()) return true
            Thread.sleep(250)
            ShadowLooper.idleMainLooper(250, TimeUnit.MILLISECONDS)
        }
        return until()
    }

    @Test fun titleMenuWithNews() {
        val accounts = listOf(
            GatewayAccount(url = "https://studio.example.com", username = "owner", label = "Mac Studio"),
            GatewayAccount(url = "https://home.example.com", username = "owner", label = "Home Server"),
            GatewayAccount(url = "https://lab.example.com", username = "owner", label = "Lab", rejected = true),
            GatewayAccount(url = "https://office.example.com", username = "owner", label = "Office"),
        )
        val words = mapOf(accounts[1].key to "3 New", accounts[2].key to "Signed Out", accounts[3].key to "Can’t Reach")
        rule.setContent {
            HermesTheme {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    LargeTitleHeader("Bots", subtitle = {
                        GatewaySwitcherMenu(accounts, accounts[0].key, "Mac Studio", onSwitch = {}, onAdd = {}, startOpen = true,
                            statusOf = { words[it.key] }, newsDot = true, allGateways = false)
                    })
                }
            }
        }
        pump(1); rule.waitForIdle()
        captureScreenRoboImage("$dir/title-menu-news.png")
    }

    @Test fun mergedBotsList() {
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val demo = DemoGateway.account()
        val studio = GatewayAccount(DemoGateway.URL, "studio", label = "Studio",
            cookies = listOf(SavedCookie("hq_demo", "studio", "demo.hq", "/")))
        val home = GatewayAccount("https://home.example.com", "owner", label = "Home Server", rejected = true)
        AccountVault(app).update { SavedAccounts(demo.key, listOf(demo, studio, home)) }
        // What this phone last cached for Home Server while it was in use (invented bots).
        val cached = buildJsonObject {
            put("profiles", JsonArray(listOf(
                GatewayNewsTest.row("default", "h-1", 1_790_000_000.0), GatewayNewsTest.row("gardener", "h-2", 1_789_000_000.0),
            )))
        }
        File(app.filesDir, "lists/roster-${AccountScope.id(home.key)}.json").apply { parentFile?.mkdirs() }.writeText(cached.toString())

        val model = AppModel(app)
        model.gatewayPrefs.setAllGateways(true)
        rule.setContent { HermesTheme { AppHost(model) } }
        model.launch()
        model.onForeground()
        check(pump(30) { model.roster.value.bots.isNotEmpty() && model.gatewayPool.context(studio.key)?.bots?.isNotEmpty() == true }) { "not loaded" }
        pump(2)

        // Every gateway's section, each bot keeping its own gateway.
        val roster = model.unifiedRoster()
        assertEquals(listOf(demo.key, studio.key, home.key), roster.orderedAccountKeys)
        assertEquals(SecondaryStatus.ONLINE, model.gatewayPool.context(studio.key)!!.status)
        assertEquals("Signed Out", roster.gateways.last().meta.statusLabel)
        val atlases = roster.byWireKey.values.filter { it.bot.name == "Atlas" }
        assertEquals(setOf(demo.key, studio.key), atlases.map { it.accountKey }.toSet())
        assertTrue(model.switcher.status(home) == "Signed Out")

        rule.waitForIdle()
        captureScreenRoboImage("$dir/all-gateways-bots.png")
        rule.onAllNodesWithContentDescription("Gateway: All Gateways", substring = true)[0].performClick()
        pump(1); rule.waitForIdle()
        captureScreenRoboImage("$dir/all-gateways-menu.png")
        model.gatewayPrefs.setAllGateways(false)
    }
}
