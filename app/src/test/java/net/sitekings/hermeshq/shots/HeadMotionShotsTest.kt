package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import net.sitekings.hermeshq.model.BotMood
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.HeadFrame
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.heads.HeadMotionData
import net.sitekings.hermeshq.ui.heads.HeadPose
import net.sitekings.hermeshq.ui.heads.headMotionSeed
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Frames of a working head's act (thinking, as a working bot's row shows it): at rest, mid-blink, mid-turn, mid-lean, a
 * hop's landing (done) and the bridge in from rest, on a soft head and one on a backdrop, light and dark. Pictures go to
 * HERMES_SHOTS_DIR (default build/shots/heads).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class HeadMotionShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = (System.getenv("HERMES_SHOTS_DIR") ?: "build/shots") + "/heads"

    private val soft = Head.default("ivy")
    private val boarded = Head("mint", "round", 7, "light")

    /** The moments to show, from the loop itself: where the left eye is most shut, the body turned furthest, leaning in. */
    private fun frames(head: Head, profile: String): List<Pair<String, HeadPose?>> {
        val motion = HeadMotionData.of(BotMood.THINKING, headMotionSeed(profile, head))
        val times = (0 until (motion.period * 60).toInt()).map { it / 60.0 }
        val blink = times.maxBy { motion.pose(it).lidsLeft }
        val turn = times.maxBy { abs(motion.pose(it).body.turn) }
        val lean = times.maxBy { motion.pose(it).body.tip }
        assertTrue("no blink", motion.pose(blink).lidsLeft > 0.8)
        val done = HeadMotionData.of(BotMood.DONE, 1)
        val landing = (0 until (done.period * 60).toInt()).map { it / 60.0 }.maxBy { done.pose(it).body.squash }
        return listOf(
            "rest" to null,
            "blink" to motion.pose(blink),
            "turn" to motion.pose(turn),
            "lean" to motion.pose(lean),
            "landing" to done.pose(landing),
            "bridge" to HeadPose.mix(HeadPose.REST, motion.pose(turn), 0.5),
        )
    }

    @Composable
    private fun Strip(head: Head, profile: String) {
        val frames = frames(head, profile)
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                frames.forEach { (name, pose) ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        HeadFrame(head, 56.dp, pose)
                        Text(name, color = MaterialTheme.colorScheme.onBackground)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(22.dp), modifier = Modifier.padding(start = 15.dp)) {
                frames.forEach { (_, pose) -> HeadFrame(head, 26.dp, pose) }
            }
        }
    }

    @Test fun frames() {
        val prefs = AppPrefs.get(ApplicationProvider.getApplicationContext())
        prefs.setThemeMode(ThemeMode.LIGHT)
        rule.setContent {
            HermesTheme {
                Column(Modifier.background(MaterialTheme.colorScheme.background)) {
                    Strip(soft, "ivy")
                    Strip(boarded, "otto")
                    // A working head in a test stays still: the frame clock never runs an infinite animation here.
                    Row(Modifier.padding(12.dp)) { HeadView(soft, 44.dp, working = true, profile = "ivy") }
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/head-motion-light.png")
        prefs.setThemeMode(ThemeMode.DARK)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/head-motion-dark.png")
        prefs.setThemeMode(ThemeMode.LIGHT)
    }
}
