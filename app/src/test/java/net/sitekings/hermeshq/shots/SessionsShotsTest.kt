package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.sessions.SessionGroupBy
import net.sitekings.hermeshq.sessions.sessionsCenter
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.AppHost
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.sessions.StillRings
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
 * The Sessions tab's pictures against upstream's fixture (sessions-gateway.py --seed demo): each grouping, the Filter &
 * Sort menu, the Projects side and its Edit page, a project page, search results and Chat Info, light and dark. Skipped unless HERMES_SHOTS_CREDENTIALS
 * names the fixture's credentials file; pictures go to HERMES_SHOTS_DIR (default build/shots). The test makes four
 * projects on the fixture (projects.create, session.workspace.move), one with no chat yet, gives three of them the
 * owner's colours in the synced document (profiles.configure), and resets it first.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class SessionsShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val creds = System.getenv("HERMES_SHOTS_CREDENTIALS")
    private val dir = System.getenv("HERMES_SHOTS_DIR") ?: "build/shots"

    private fun pump(seconds: Int = 2, until: () -> Boolean = { false }): Boolean {
        repeat(seconds * 4) {
            if (until()) return true
            Thread.sleep(250)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        return until()
    }

    private fun shot(name: String, screen: Boolean = false) {
        pump(1); rule.waitForIdle()
        if (screen) captureScreenRoboImage("$dir/$name.png") else rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    private fun hook(url: String, path: String, body: String) {
        OkHttpClient().newCall(Request.Builder().url(url + path).post(body.toRequestBody("application/json".toMediaType())).build()).execute().close()
    }

    private fun text(t: String) = rule.onAllNodesWithText(t, substring = true)

    @Test fun sessions() {
        assumeTrue("no fixture", creds != null && File(creds).exists())
        val c = HermesJson.parseToJsonElement(File(creds!!).readText()).jsonObject
        val url = c.str("url")!!
        hook(url, "/__fixture/reset", "{}")
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = AppPrefs.get(app)
        prefs.setThemeMode(ThemeMode.LIGHT)
        val model = AppModel(app)
        rule.setContent { CompositionLocalProvider(StillRings provides true) { HermesTheme { AppHost(model) } } }
        model.launch()
        pump(10) { model.phase.value is AppModel.Phase.SignedOut }
        runBlocking { model.signInPassword(url, c.str("username")!!, c.str("password")!!) }
        model.onForeground()
        check(pump(30) { model.roster.value.bots.isNotEmpty() && model.sessions.value.rows.isNotEmpty() }) { "not loaded" }
        val center = model.sessionsCenter(app)

        // Live: one chat at work, one waiting on the owner (confirmed by two reads).
        hook(url, "/__fixture/mode", """{"live":{"d-01":"working","d-04":"working","d-05":"waiting"}}""")
        text("Sessions")[0].performClick()
        pump(2)
        // "waiting" counts once two reads in a row say so (the poll's clock does not run under Robolectric).
        center.attach(); center.detach()   // the pictures hold still: no poll between the two reads and the shots
        model.scope.launch { center.readLive(); center.readLive() }
        check(pump(20) { center.live.value.waiting.isNotEmpty() }) { "live status not read" }
        shot("s01-recent-light")

        rule.onAllNodesWithContentDescription("Filter and Sort", substring = true)[0].performClick()
        shot("s02-filter-menu-light", screen = true)
        text("Group By")[0].performClick()
        shot("s03-filter-group-by-light", screen = true)
        androidx.test.espresso.Espresso.pressBack()
        pump(1)

        center.setPrefs(center.prefs.value.copy(groupBy = SessionGroupBy.BOT))
        shot("s04-group-bot-light")
        center.setPrefs(center.prefs.value.copy(groupBy = SessionGroupBy.STATUS))
        shot("s05-group-status-light")

        // Projects: made on the fixture the way New Project and Move to Project do.
        runBlocking {
            fun row(id: String) = model.sessions.value.rows.first { it.id == id }
            val newsletter = center.createProject("Newsletter", null, "writer")
            center.moveToProject(row("d-01"), newsletter); center.moveToProject(row("d-10"), newsletter)
            val trips = center.createProject("Trips", null, "travel")
            center.moveToProject(row("d-05"), trips); center.moveToProject(row("d-11"), trips)
            val notes = center.createProject("Research Notes", null, "research")
            center.moveToProject(row("d-00"), notes); center.moveToProject(row("d-03"), notes); center.moveToProject(row("d-09"), notes)
            val house = center.createProject("House", null, "home")
            center.moveToProject(row("d-07"), house)
            center.createProject("Garden Plans", null, "home")            // saved, no chat in it yet
            // The owner's colours, as the iPhone keeps them in the synced "sessions" document.
            val looks = """{"v":1,"at":1790000000500,"by":"iPhone","data":{"projectOrder":[],"favoriteProjects":[],"sortBy":"updated",
                "projectLooks":{"~/Projects/newsletter":{"color":4},"~/Projects/trips":{"color":7},"~/Projects/research-notes":{"color":9}}}}"""
            model.connection!!.call("profiles.configure", kotlinx.serialization.json.buildJsonObject {
                put("name", kotlinx.serialization.json.JsonPrimitive(model.roster.value.bots.first { it.isDefault }.profile))
                put("ui_meta", kotlinx.serialization.json.JsonObject(mapOf(
                    net.sitekings.hermeshq.sessions.SessionSyncedProjects.metaKey to HermesJson.parseToJsonElement(looks))))
            }, 10_000)
            center.refreshProjects(model.roster.value.bots.map { it.profile })
        }
        check(center.projectOrder.value.colors.size == 3) { "colours not read" }
        // The Chats side: each row names its project (never its folder) and its bot.
        shot("s18-chats-with-projects-light")
        rule.onAllNodesWithTag("sessions.pills.projects")[0].performClick()
        shot("s06-group-project-light")
        // Edit: Reorder Projects, a star.
        rule.onAllNodesWithTag("sessions.projects.edit")[0].performClick()
        pump(1)
        rule.onAllNodesWithTag("sessions.reorder.star.House")[0].performClick()
        shot("s19-reorder-light", screen = true)
        rule.onAllNodesWithContentDescription("Close")[0].performClick()
        pump(1)
        shot("s20-projects-favorite-light")
        text("Research Notes")[0].performClick()
        pump(2)
        shot("s07-project-page-light")
        androidx.test.espresso.Espresso.pressBack()
        pump(1)

        rule.onAllNodesWithTag("sessions.pills.chats")[0].performClick()
        center.setPrefs(center.prefs.value.copy(groupBy = SessionGroupBy.DATE, showProjects = true))
        shot("s08-recent-with-projects-light")
        center.setPrefs(center.prefs.value.copy(showProjects = false))

        // Search: the loaded chats, then the gateway's hits with the match marked.
        rule.onAllNodesWithContentDescription("Search")[0].performClick()
        pump(1)
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("sourdough")
        pump(20) { center.search.value.answered }
        shot("s09-search-light")
        text("Cancel")[0].performClick()
        pump(1)

        // Chat Info from the row's menu.
        text("Plan next week")[0].performTouchInput { longClick() }
        pump(1)
        shot("s10-row-menu-light", screen = true)
        text("Chat Info")[0].performClick()
        pump(3)
        shot("s11-chat-info-light", screen = true)
        androidx.test.espresso.Espresso.pressBack()
        pump(2)

        prefs.setThemeMode(ThemeMode.DARK)
        pump(1)
        shot("s12-recent-dark")
        rule.onAllNodesWithContentDescription("Filter and Sort", substring = true)[0].performClick()
        shot("s13-filter-menu-dark", screen = true)
        androidx.test.espresso.Espresso.pressBack()
        pump(1)
        shot("s21-chats-with-projects-dark")
        rule.onAllNodesWithTag("sessions.pills.projects")[0].performClick()
        shot("s14-group-project-dark")
        text("Trips")[0].performClick()
        pump(2)
        shot("s15-project-page-dark")
        androidx.test.espresso.Espresso.pressBack()
        pump(1)
        rule.onAllNodesWithTag("sessions.pills.chats")[0].performClick()
        rule.onAllNodesWithContentDescription("Search")[0].performClick()
        pump(1)
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("budget")
        pump(20) { center.search.value.answered }
        shot("s16-search-dark")
        text("Cancel")[0].performClick()
        pump(1)
        text("Weekend trip ideas")[0].performTouchInput { longClick() }
        pump(1)
        text("Chat Info")[0].performClick()
        pump(3)
        shot("s17-chat-info-dark", screen = true)
        check(rule.onAllNodesWithTag("sessions.info").fetchSemanticsNodes().isNotEmpty())
    }
}
