package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.actions.ChatRef
import net.sitekings.hermeshq.chat.Ask
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.RequestCenter
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.ChatScreen
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.chat.ChatHeader
import net.sitekings.hermeshq.ui.chat.ChatSheets
import net.sitekings.hermeshq.ui.chat.LocalChatSheets
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.menus.ActionHost
import net.sitekings.hermeshq.ui.menus.ChatMoreMenu
import net.sitekings.hermeshq.ui.menus.ChatTitleMenu
import net.sitekings.hermeshq.ui.menus.LocalBotName
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import javax.crypto.KeyGenerator

/**
 * Pictures of the chat to compare with the iOS app's: a long invented chat (code, a table, tool runs, thinking), the
 * approval and clarify cards, the composer's slash drawer, the + sheet, the title and ⋯ menus, the hold menu, All
 * Models and Commands, light and dark. The transcript is seeded into the chat's cache; models, commands and the rest
 * come live from upstream's menus fixture (windows/ci/fixtures/menus-gateway.py). Skipped unless
 * HERMES_MENUS_CREDENTIALS names the fixture's credentials file; pictures go to HERMES_SHOTS_DIR (default build/shots).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class ChatShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val creds = System.getenv("HERMES_MENUS_CREDENTIALS")
    private val dir = (System.getenv("HERMES_SHOTS_DIR") ?: "build/shots") + "/chat"
    private val trip = "20261005_090000_menus001"

    private fun pump(seconds: Double = 1.0, until: () -> Boolean = { false }): Boolean {
        repeat((seconds * 4).toInt().coerceAtLeast(1)) {
            if (until()) return true
            Thread.sleep(250)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        return until()
    }

    private fun shot(name: String) {
        pump(0.5)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("$dir/$name.png")
    }

    private fun transcript(): List<ChatMessage> {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        fun t(daysAgo: Long, h: Int, m: Int) = today.minusDays(daysAgo).atTime(h, m).atZone(zone).toEpochSecond().toDouble()
        fun tool(id: String, name: String, args: String, out: String, dur: Double) = Part.Tool(
            id, name, argsText = args, args = HermesJson.parseToJsonElement(args),
            result = buildJsonObject { put("stdout", out); put("exit_code", 0) }, completedAt = 1.0, durationS = dur,
        )
        var row = 100L
        fun user(id: String, text: String, at: Double) = ChatMessage(id, Role.USER, listOf(Part.Text(text)), at, rowId = row++)
        fun reply(id: String, parts: List<Part>, at: Double) = ChatMessage(id, Role.ASSISTANT, parts, at, rowId = row++)
        return listOf(
            user("u1", "Why did last night’s backup job fail?", t(1, 21, 4)),
            reply("a1", listOf(
                Part.Reasoning("The job runs from cron at 02:00. Check its log first, then the script it calls."),
                tool("t1", "terminal", """{"command":"tail -n 20 /var/log/backup.log"}""", "02:00:01 starting archive\n02:14:37 write failed: No space left on device", 1.4),
                tool("t2", "terminal", """{"command":"df -h /srv"}""", "Filesystem  Size  Used Avail Use%\n/dev/sdb1   500G  498G  2.0G 100%", 0.6),
                tool("t3", "read_file", """{"path":"scripts/backup.sh"}""", "#!/bin/sh\ntar czf /srv/archives/nightly.tgz /srv/data", 0.3),
                Part.Text("""The archive step ran out of disk space at 02:14. `/srv` is **100% full**:

| Volume | Size | Used | Free |
|---|---|---|---|
| /srv | 500 GB | 498 GB | 2 GB |
| / | 120 GB | 41 GB | 79 GB |

Old nightly archives are never removed. This frees space right away:

```bash
find /srv/archives -name 'nightly-*.tgz' -mtime +30 -delete
```""", t(1, 21, 6)),
            ), t(1, 21, 6)),
            user("u2", "Write a Python version I can schedule.", t(0, 8, 55)),
            reply("a2", listOf(
                Part.Text("""Here it is. It keeps the last 30 days and prints what it removes:

```python
from pathlib import Path
import time

KEEP_DAYS = 30
cutoff = time.time() - KEEP_DAYS * 86400
for f in Path("/srv/archives").glob("nightly-*.tgz"):
    if f.stat().st_mtime < cutoff:
        print("removing", f.name)
        f.unlink()
```

See [pathlib](https://docs.python.org/3/library/pathlib.html) for details.""", t(0, 8, 56)),
            ), t(0, 8, 56)),
            user("u3", "Great. Run it on the staging box first.", t(0, 9, 40)),
            reply("a3", listOf(
                tool("t4", "terminal", """{"command":"scp prune.py staging:/opt/jobs/"}""", "prune.py  100%  412  1.2KB/s", 0.9),
                Part.Text("Copied. Next I’ll run it there; that needs your approval.", t(0, 9, 41)),
            ), t(0, 9, 41)),
        )
    }

    @Test fun chatShots() {
        assumeTrue("menus fixture not running", creds != null && File(creds).exists())
        val c = HermesJson.parseToJsonElement(File(creds!!).readText()).jsonObject
        val url = c.str("url")!!
        runCatching { okhttp3.OkHttpClient().newCall(okhttp3.Request.Builder().url("$url/__menus/reset").post(ByteArray(0).let { okhttp3.RequestBody.create(null, it) }).build()).execute().close() }
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = AppPrefs.get(app)
        prefs.setThemeMode(ThemeMode.LIGHT)
        val model = AppModel(app)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val account = runBlocking { SignIn.password(url, c.str("username")!!, c.str("password")!!) }
            val http = GatewayHttp(account, onAccountChanged = {}, onRejected = {})
            runBlocking { SignIn.restore(http) }
            val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
            conn.start()
            check(conn.awaitReadyBlocking())
            val cache = TranscriptCache(Files.createTempDirectory("shots").toFile())
            cache.write(http.account.key, "default", trip, transcript())
            val chat = ChatSession(trip, "default", "Backups", conn, cache, scope)
            // Resumes the chat (its runtime and model) without replacing the seeded transcript.
            runBlocking { chat.modelOptions() }
            val requests = RequestCenter(conn, scope)
            val rid = chat.runtimeId!!
            requests.showForTests(Ask.Approval(
                "ap1", rid, System.currentTimeMillis() - 10_000, "python3 /opt/jobs/prune.py --keep-days 30",
                "Deletes archives older than 30 days on staging.", allowSession = true, allowAlways = true,
            ))
            val sheets = ChatSheets()
            val head = Head.default("default")
            val ref = ChatRef("default", trip)

            rule.setContent {
                HermesTheme {
                    ActionHost {
                        CompositionLocalProvider(LocalBotName provides "Otto", LocalChatSheets provides sheets) {
                            val state = chat.state.collectAsState().value
                            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
                                ChatHeader(
                                    title = "Otto", model = state.model.pill, head = { HeadView(head, 34.dp) }, unread = 4, onBack = {},
                                    titleMenu = { expanded, dismiss -> ChatTitleMenu(expanded, dismiss, "Otto", sheets) },
                                    more = { ChatMoreMenu(model, chat, ref, "Backups", botChat = true, onTitle = {}, onLeave = {}, onNewChat = {}) },
                                    status = if (requests.forSession(rid).isNotEmpty()) "Waiting for your approval" else null,
                                    statusColor = net.sitekings.hermeshq.ui.LocalChatColors.current.attention,
                                )
                                ChatScreen(chat, requests, sheets, head, model, botChat = true)
                            }
                        }
                    }
                }
            }
            pump(2.0)
            shot("01-chat-approval-light")
            rule.onAllNodes(hasScrollAction())[0].performScrollToIndex(5)
            shot("02-chat-earlier-light")
            rule.onAllNodes(hasScrollAction())[0].performScrollToIndex(0)

            prefs.setThemeMode(ThemeMode.DARK)
            shot("03-chat-approval-dark")
            prefs.setThemeMode(ThemeMode.LIGHT)

            // The reply's hold menu.
            rule.onAllNodesWithText("Copied.", substring = true)[0].performTouchInput { longClick() }
            shot("04-hold-menu-light")
            androidx.test.espresso.Espresso.pressBack()
            pump(0.5)

            // Clarify in place of the approval.
            runBlocking { requests.answerApproval(requests.forSession(rid).first() as Ask.Approval, "deny") }
            requests.showForTests(Ask.Clarify("cl1", rid, System.currentTimeMillis(), listOf(
                Ask.Question("q1", "Which archives should the job keep?", listOf("Last 7 days", "Last 30 days", "Everything from this year"), false),
            ), "default"))
            shot("05-clarify-light")

            // The composer's slash drawer.
            rule.onAllNodesWithContentDescription("Message")[0].performTextInput("/st")
            pump(2.0) { rule.onAllNodesWithText("/status").fetchSemanticsNodes().isNotEmpty() }
            shot("06-slash-drawer-light")

            // + sheet.
            sheets.add = true
            shot("07-add-sheet-light")
            prefs.setThemeMode(ThemeMode.DARK)
            shot("08-add-sheet-dark")
            prefs.setThemeMode(ThemeMode.LIGHT)
            sheets.add = false

            // The bot capsule's menu, then All Models.
            rule.onAllNodesWithContentDescription("Otto", substring = true)[0].performClick()
            shot("09-title-menu-light")
            rule.onAllNodesWithText("All Models…")[0].performClick()
            pump(5.0) { rule.onAllNodesWithText("Anthropic").fetchSemanticsNodes().isNotEmpty() }
            shot("10-models-light")
            prefs.setThemeMode(ThemeMode.DARK)
            shot("11-models-dark")
            prefs.setThemeMode(ThemeMode.LIGHT)
            sheets.models = false

            // Commands.
            sheets.commands = true
            pump(5.0) { rule.onAllNodesWithText("Configuration").fetchSemanticsNodes().isNotEmpty() }
            shot("12-commands-light")
            sheets.commands = false

            // The ⋯, then More.
            rule.onAllNodesWithContentDescription("Chat Actions")[0].performClick()
            shot("13-more-menu-light")
            rule.onAllNodesWithText("More")[0].performClick()
            shot("14-more-submenu-light")
            androidx.test.espresso.Espresso.pressBack()
            pump(0.5)

            // Thinking & Controls.
            sheets.thinking = true
            shot("15-thinking-light")
            sheets.thinking = false
            chat.close()
        } finally {
            scope.cancel()
        }
    }
}

private fun GatewayConnection.awaitReadyBlocking(): Boolean = runBlocking { awaitReady(20_000) }
