package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ConfigStore
import net.sitekings.hermeshq.settings.SettingsApi
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.voice.ElevenLabsVoicePage
import net.sitekings.hermeshq.ui.voice.VoiceSettingsScreen
import net.sitekings.hermeshq.voice.LiveVoiceGateway
import net.sitekings.hermeshq.voice.TalkEngine
import net.sitekings.hermeshq.voice.VoicePrefs
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * [live voice] Settings › Voice with each Voice Model chosen, in Try the Demo (the demo gateway answers the settings,
 * never the live voice), and the ElevenLabs voice page. Pictures go to HERMES_SHOTS_DIR (default build/shots/voice).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h1600dp-xxhdpi")
class LiveVoiceShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = (System.getenv("HERMES_SHOTS_DIR") ?: "build/shots") + "/voice"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var page by mutableStateOf("")

    @After fun tearDown() {
        VoicePrefs.get(ApplicationProvider.getApplicationContext()).setEngine(null)
        scope.cancel()
    }

    @Test fun shots() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = AppPrefs.get(app)
        val voice = VoicePrefs.get(app)
        val http = GatewayHttp(GatewayAccount(url = DemoGateway.URL, username = "demo"), onAccountChanged = {}, onRejected = {})
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
        val store = ConfigStore.over(SettingsApi(conn), scope)
        val voices = listOf(LiveVoiceGateway.Voice("Rachel", "21m00Tcm4TlvDq8ikWAM"), LiveVoiceGateway.Voice("Adam", "pNInz6obpgDQGcFmaJgB"))
        rule.setContent {
            HermesTheme {
                when (page) {
                    "elevenlabs" -> ElevenLabsVoicePage(store, { voices }) {}
                    "" -> Unit
                    else -> VoiceSettingsScreen(onBack = {}, connection = conn)
                }
            }
        }
        for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            prefs.setThemeMode(mode)
            val suffix = if (mode == ThemeMode.LIGHT) "light" else "dark"
            for ((name, engine) in listOf("voice-settings-gpt-live" to TalkEngine.GPT_LIVE, "voice-settings-grok-live" to TalkEngine.GROK_LIVE,
                "voice-settings-standard" to TalkEngine.STANDARD, "elevenlabs" to null)) {
                engine?.let { voice.setEngine(it) }
                page = ""
                rule.waitForIdle()
                page = name
                repeat(3) { rule.mainClock.advanceTimeBy(700); rule.waitForIdle(); Thread.sleep(150) }
                captureScreenRoboImage("$dir/$name-$suffix.png")
            }
        }
    }
}
