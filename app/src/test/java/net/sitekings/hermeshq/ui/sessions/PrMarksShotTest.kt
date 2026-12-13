package net.sitekings.hermeshq.ui.sessions

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.sessions.PrChecks
import net.sitekings.hermeshq.sessions.PrSize
import net.sitekings.hermeshq.sessions.PrStatus
import net.sitekings.hermeshq.sessions.SessionItem
import net.sitekings.hermeshq.ui.HermesTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Coding rows with their pull request's mark, number and verdict, and every state's glyph. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h700dp-xxhdpi")
class PrMarksShotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun codingRows() {
        val size = PrSize(4, 128, 12)
        val rows = listOf(
            "Fix reconnect crash" to PrStatus(PrStatus.State.OPEN, number = 24, size = size, checks = PrChecks(PrChecks.State.PASSED, 5, 0, 0)),
            "Release notes page" to PrStatus(PrStatus.State.DRAFT, number = 31, checks = PrChecks(PrChecks.State.FAILED, 3, 2, 0)),
            "Faster search index" to PrStatus(PrStatus.State.OPEN, number = 33, checks = PrChecks(PrChecks.State.RUNNING, 1, 0, 2)),
            "Settings cleanup" to PrStatus(PrStatus.State.MERGED, number = 19),
            "Try a new layout" to PrStatus(PrStatus.State.CLOSED, number = 12),
            "Spike: offline mode" to PrStatus(PrStatus.State.NONE),
        )
        rule.setContent {
            HermesTheme {
                Column(Modifier.background(Color.White).width(412.dp)) {
                    rows.forEachIndexed { i, (title, pr) ->
                        SessionRowLine(
                            SessionItem("s$i", "deploys", title = title, preview = "Pushed the branch and opened the pull request", lastActive = 1.7e9),
                            Head.default("deploys"), "Otto", "Example App", emptySet(), faces = true, onClick = {}, onLongClick = {}, pr = pr,
                        )
                    }
                    Row(Modifier.padding(16.dp)) {
                        PrStatus.State.entries.forEach { PrGlyph(it, 24.dp, modifier = Modifier.padding(end = 12.dp)) }
                    }
                }
            }
        }
        rule.onNodeWithContentDescription("Fix reconnect crash, pull request Open #24, Checks passed, 128 lines added, 12 removed", substring = true).assertExists()
        rule.onRoot().captureRoboImage("build/shots/pr-rows.png")
    }
}
