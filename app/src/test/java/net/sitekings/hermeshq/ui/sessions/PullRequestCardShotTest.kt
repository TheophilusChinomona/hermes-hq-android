package net.sitekings.hermeshq.ui.sessions

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.sessions.PrStatus
import net.sitekings.hermeshq.sessions.PullRequestCard
import net.sitekings.hermeshq.sessions.PullRequests
import net.sitekings.hermeshq.settings.SettingsColors
import net.sitekings.hermeshq.ui.HermesTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The PR card (checks, changes, actions, the pinned ask), its runs and diff pages, Chat Info's row and the count line. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h900dp-xxhdpi")
class PullRequestCardShotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val answer = """
    {"sessions": [{"profile": "quill", "id": "s-hero", "state": "open", "repo": "example/website", "branch": "hero-refresh", "number": 44,
     "url": "https://github.com/example/website/pull/44", "title": "Refresh the homepage hero", "base": "main",
     "size": {"files": 3, "additions": 9, "deletions": 4},
     "checks": {"state": "failed", "passed": 2, "failed": 1, "running": 0,
       "runs": [{"name": "Visual diff", "state": "failed", "url": "https://github.com/example/website/actions/runs/1", "summary": "Hero heading wraps to three lines at 375 px."},
                {"name": "Build", "state": "passed"}, {"name": "Links", "state": "passed"}]},
     "items": [
       {"state": "open", "repo": "example/website", "branch": "hero-refresh", "number": 44, "url": "https://github.com/example/website/pull/44",
        "title": "Refresh the homepage hero", "base": "main", "size": {"files": 3, "additions": 9, "deletions": 4},
        "checks": {"state": "failed", "passed": 2, "failed": 1, "running": 0,
          "runs": [{"name": "Visual diff", "state": "failed", "url": "https://github.com/example/website/actions/runs/1", "summary": "Hero heading wraps to three lines at 375 px."},
                   {"name": "Build", "state": "passed"}, {"name": "Links", "state": "passed"}]},
        "files": [{"path": "site/index.html", "additions": 2, "deletions": 2,
                   "patch": "@@ -12,5 +12,5 @@\n <section class=\"hero\">\n-    <h1>Build faster with Website</h1>\n+    <h1>Ship your site in a day</h1>\n     <a class=\"cta\" href=\"/start\">Get started</a>\n </section>"},
                  {"path": "site/images/hero.webp", "additions": 0, "deletions": 0, "binary": true}]},
       {"state": "merged", "repo": "example/website", "branch": "hero-images", "number": 41, "url": "https://github.com/example/website/pull/41", "title": "Lighter hero images"}
     ]}]}
    """

    private fun status(): PrStatus {
        val k = PullRequests.key("quill", "s-hero")
        return PullRequests.answers(HermesJson.parseToJsonElement(answer), setOf(k), detail = true)!!.getValue(k)
    }

    @Test fun cardRunsAndDiff() {
        val s = status()
        val chat = PrCardChat("quill", "s-hero", "Homepage hero refresh", "Quill", working = true)
        val sent = ArrayList<String>()
        rule.setContent {
            HermesTheme {
                Column(Modifier.fillMaxSize().background(SettingsColors.page)) {
                    PullRequestCardContent(s, chat, PullRequestCard.of(s, chatTitle = chat.title, botName = chat.botName)!!, onDismiss = {}, send = { sent += it },
                        fetch = null, onMarkClosed = { _ -> s }, onOpenChat = {}, onRepository = null)
                }
            }
        }
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/pr_card.png")
        rule.onNodeWithTag("prcard.checks").performClick()
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/pr_card_runs.png")
        rule.onNodeWithTag("prcard.runs").assertExists()
    }

    @Test fun diffLineComment() {
        val s = status()
        val chat = PrCardChat("quill", "s-hero", "Homepage hero refresh", "Quill")
        val sent = ArrayList<String>()
        rule.setContent {
            HermesTheme {
                Column(Modifier.fillMaxSize().background(SettingsColors.page)) {
                    PullRequestCardContent(s, chat, PullRequestCard.of(s, chatTitle = chat.title, botName = chat.botName)!!, onDismiss = {}, send = { sent += it },
                        fetch = null, onMarkClosed = null, onOpenChat = null, onRepository = null)
                }
            }
        }
        rule.onNodeWithTag("prcard.file.0").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("prcard.diffLine.added.13").performClick()
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/pr_card_diff.png")
        rule.onNodeWithTag("prcard.diffComment").assertExists()
    }

    @Test fun infoRowAndCountLine() {
        val s = status()
        var picked: PrStatus.State? = null
        rule.setContent {
            HermesTheme {
                Column(Modifier.background(SettingsColors.page).width(412.dp)) {
                    ChatInfoContent("Homepage hero refresh", emptyList(), loading = false, onCopy = {}, pullRequests = PullRequestCard.infoRows(s))
                    Column(Modifier.padding(16.dp)) {
                        PrCountsLine(mapOf(PrStatus.State.OPEN to 2, PrStatus.State.MERGED to 58, PrStatus.State.NONE to 1), PrStatus.State.MERGED) { picked = it }
                    }
                }
            }
        }
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/pr_info_counts.png")
        rule.onNodeWithTag("sessions.page.pr.open").performClick()
        assertEquals(PrStatus.State.OPEN, picked)
    }
}
