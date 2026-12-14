package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.voice.DictationRow
import net.sitekings.hermeshq.ui.voice.LiveWordsView
import net.sitekings.hermeshq.ui.voice.LockedRow
import net.sitekings.hermeshq.ui.voice.VoiceSettingsScreen
import net.sitekings.hermeshq.voice.Dictation
import net.sitekings.hermeshq.voice.LiveWords
import net.sitekings.hermeshq.voice.LiveWordsSource
import net.sitekings.hermeshq.voice.LiveWordsText
import net.sitekings.hermeshq.voice.MemoController
import net.sitekings.hermeshq.voice.MemoGestureState
import net.sitekings.hermeshq.voice.MemoPhase
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.sin

/**
 * [live words] Pictures of the words as you speak in the composer's pill (a dictation, a locked memo, Listening…) and
 * Settings › Voice › Live Words with Words From, light and dark. Invented words only. Pictures go to
 * HERMES_SHOTS_DIR (default build/shots/live-words).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class LiveWordsShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = (System.getenv("HERMES_SHOTS_DIR") ?: "build/shots") + "/live-words"
    private var page by mutableStateOf("")
    private val peaks = List(48) { i -> (0.25 + 0.75 * abs(sin(i / 3.0))).coerceIn(0.05, 1.0) }

    @Composable
    private fun Pill(content: @Composable () -> Unit) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).glass(RoundedCornerShape(26.dp), 8.dp).padding(6.dp)) { content() }
    }

    @Composable
    private fun Label(text: String) = Text(text, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 16.dp, top = 16.dp))

    @Composable
    private fun Page() {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(top = 40.dp)) {
            when (page) {
                "composer" -> {
                    Spacer(Modifier.weight(1f))
                    Label("Dictating, words from Hermes:")
                    Pill {
                        LiveWordsView(LiveWordsText("Book the meeting room for Thursday at ten and send", "the invite"))
                        DictationRow(Dictation.Ui(Dictation.Phase.RECORDING, "default/s1", seconds = 6.2, levels = peaks))
                    }
                    Label("A locked memo, just started:")
                    Pill {
                        LiveWordsView(LiveWordsText())
                        LockedRow(MemoController.Ui(gesture = MemoGestureState.IDLE.copy(phase = MemoPhase.LOCKED, seconds = 0.8), levels = peaks.take(8)))
                    }
                    Label("A long memo (the oldest words give way):")
                    Pill {
                        LiveWordsView(LiveWordsText((1..12).joinToString(" ") { "Check the build on example.com and tell me what failed," } + " then", "fix it"))
                        LockedRow(MemoController.Ui(gesture = MemoGestureState.IDLE.copy(phase = MemoPhase.LOCKED, seconds = 41.0), levels = peaks))
                    }
                    Spacer(Modifier.height(24.dp))
                }
                "settings-device", "settings-hermes" -> VoiceSettingsScreen(onBack = {}, connection = null)
            }
        }
    }

    @Test fun shots() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        LiveWords.resetForTests()
        val prefs = AppPrefs.get(app)
        rule.setContent { HermesTheme { Page() } }
        try {
            for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                prefs.setThemeMode(mode)
                val suffix = if (mode == ThemeMode.LIGHT) "light" else "dark"
                for (name in listOf("composer", "settings-device", "settings-hermes")) {
                    LiveWords.setSource(if (name == "settings-hermes") LiveWordsSource.HERMES else LiveWordsSource.DEVICE)
                    page = name
                    rule.mainClock.advanceTimeBy(700)
                    rule.waitForIdle()
                    if (name.startsWith("settings")) rule.onNodeWithTextScroll("Read Replies Aloud")
                    captureScreenRoboImage("$dir/$name-$suffix.png")
                }
            }
        } finally { LiveWords.resetForTests() }
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onNodeWithTextScroll(text: String) {
        runCatching {
            onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(androidx.compose.ui.test.hasText(text))
            waitForIdle()
        }
    }
}
