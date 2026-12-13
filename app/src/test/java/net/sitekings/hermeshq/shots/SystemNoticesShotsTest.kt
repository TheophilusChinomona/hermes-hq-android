package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.addJsonObject
import net.sitekings.hermeshq.links.SharedItems
import net.sitekings.hermeshq.model.parseRoster
import net.sitekings.hermeshq.net.ReconnectNotice
import net.sitekings.hermeshq.notify.ChatTarget
import net.sitekings.hermeshq.notify.PeekAlert
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.notices.NoticeCapsule
import net.sitekings.hermeshq.ui.notices.PeekCard
import net.sitekings.hermeshq.ui.notices.PresenceCard
import net.sitekings.hermeshq.notify.PresenceState
import net.sitekings.hermeshq.ui.notices.ShareOrder
import net.sitekings.hermeshq.ui.notices.SharePicker
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures of the reply peek, the reconnect notice and the "Send to" sheet, with invented bots (example.com). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class SystemNoticesShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = (System.getenv("HERMES_SHOTS_DIR") ?: "build/shots") + "/system"

    @Test fun peekAndNotices() {
        AppPrefs.get(ApplicationProvider.getApplicationContext()).setThemeMode(ThemeMode.LIGHT)
        val target = ChatTarget("chat-ivy", "ivy", "Landing page audit")
        rule.setContent {
            HermesTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp())) {
                        PeekCard(PeekAlert("Ivy", "The venue confirmed Friday at noon.", "", target), 0, null, {}, {}, {})
                        PeekCard(PeekAlert("Otto", "I’ve made this the standard for everything I send you from now on: the headline first, then the three numbers that moved, then what I need from you.",
                            "Landing page audit", target), 2, null, {}, {}, {})
                        PresenceCard(PresenceState.Alert("scout", "Scout", screen = false, serial = 1), null, {}, {})
                        NoticeCapsule(ReconnectNotice.RECONNECTING, Icons.Rounded.Sync) {}
                        NoticeCapsule(ReconnectNotice.NETWORK_DOWN, Icons.Rounded.WifiOff) {}
                    }
                }
            }
        }
        rule.onAllNodesWithTag("reply-peek").assertCountEquals(2)
        rule.onRoot().captureRoboImage("$dir/peek-and-notices.png")
    }

    @Test fun sendToSheet() {
        AppPrefs.get(ApplicationProvider.getApplicationContext()).setThemeMode(ThemeMode.LIGHT)
        val now = System.currentTimeMillis() / 1000.0
        val bots = parseRoster(buildJsonObject {
            put("profiles", buildJsonArray {
                for ((name, ago) in listOf("atlas" to 300.0, "ivy" to 0.0, "scout" to 7200.0)) addJsonObject {
                    put("name", name)
                    if (ago > 0) put("canonical_session", buildJsonObject {
                        put("id", "chat-$name"); put("last_active", now - ago); put("message_count", 3); put("preview", "Hi")
                    })
                }
            })
        })
        val items = SharedItems("https://example.com/weekly-notes\nNotes from the weekly sync.", emptyList(), 2)
        rule.setContent { HermesTheme { SharePicker(items, ShareOrder.ordered(bots), loading = false, opening = false, error = null, model = null, onCancel = {}, onPick = {}) } }
        rule.onRoot().captureRoboImage("$dir/send-to.png")
    }

    private fun Int.dp() = androidx.compose.ui.unit.Dp(this.toFloat())
}
