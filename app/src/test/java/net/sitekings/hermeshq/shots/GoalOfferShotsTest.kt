package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.github.takahirom.roborazzi.captureScreenRoboImage
import net.sitekings.hermeshq.demo.DemoGoals
import net.sitekings.hermeshq.more.GoalReview
import net.sitekings.hermeshq.more.GoalOfferMilestone
import net.sitekings.hermeshq.more.TodoOffer
import net.sitekings.hermeshq.more.TodoOfferTask
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.more.GoalOfferCard
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** [goals step 3] Pictures of a goal's offer cards: the demo's plan, a new goal, answered tasks with Undo. Skipped unless HQ_TILESHOTS=1. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class GoalOfferShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun cards() {
        assumeTrue("Offer card screenshots: set HQ_TILESHOTS=1", System.getenv("HQ_TILESHOTS") == "1")
        val dir = File(System.getenv("HERMES_SHOTS_DIR") ?: "build/shots", "tiles").apply { mkdirs() }
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val goal = DemoGoals.seed(now, LocalDate.now(zone))
        val plan = TodoOffer.from(DemoGoals.offer(now, LocalDate.now(zone)))!!
        val names = mapOf("juniper" to "Juniper", "scout" to "Scout", "default" to "Hermes")
        val name = { p: String? -> names[p ?: "default"] ?: (p ?: "Hermes") }
        val newGoal = TodoOffer(id = "of_g", bot = "default", kind = "goal", title = "Grow tomatoes", why = "Fresh ones all summer.",
            milestones = listOf(GoalOfferMilestone("Seedlings"), GoalOfferMilestone("Beds ready", LocalDate.now(zone).plusDays(30).toString())),
            tasks = listOf(TodoOfferTask("Buy seeds", who = "me")))
        val answered = TodoOffer(id = "of_t", bot = "scout", kind = "tasks", goal = goal.id, title = goal.title, state = "accepted",
            tasks = listOf(TodoOfferTask("Check the crash dashboard", who = "me"), TodoOfferTask("Draft release notes", who = "bot")), added = listOf("t1", "t2"),
            answeredAt = now.toString())
        rule.setContent {
            HermesTheme {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).verticalScroll(rememberScrollState())) {
                    GoalOfferCard(plan, goal, name, false, zone, {}, {})
                    GoalOfferCard(newGoal, null, name, false, zone, {}, {})
                    GoalOfferCard(answered, goal.copy(review = GoalReview(0)), name, false, zone, {}, {})
                }
            }
        }
        rule.waitForIdle()
        captureScreenRoboImage(File(dir, "05-goal-offers.png").path)
    }
}
