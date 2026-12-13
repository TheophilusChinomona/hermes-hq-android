package net.sitekings.hermeshq

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.chat.BotThreadLink
import net.sitekings.hermeshq.chat.MessageReaction
import net.sitekings.hermeshq.chat.ThreadLinks
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.BotMeta
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.model.SessionPreview
import net.sitekings.hermeshq.model.SessionRow
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.AppearancePrefs
import net.sitekings.hermeshq.settings.SettingsColors
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.settings.bots.HeadRecord
import net.sitekings.hermeshq.ui.AppHost
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.sessions.StillRings
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.DayOfWeek
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * Google Play phone screenshots (1080×1920, 9:16) of the real screens, from invented demo data only: a demo gateway
 * (hq.example.com) whose few HTTP answers come from a local stand-in, with the roster, chats and unread state laid
 * straight into the model. Writes docs/play/screenshots/01-bots.png … 08-bots-dark.png (Settings › Appearance turns Working Ring on for them).
 *
 * Skipped in the normal suite. Run:
 *   HQ_PLAYSHOTS=1 JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew testDirectDebugUnitTest --tests '*PlayStoreShotsTest*' --rerun
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xxhdpi")
class PlayStoreShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val dir: File = (System.getenv("HQ_PLAYSHOTS_DIR")?.let(::File)
        ?: listOf(File("docs/play"), File("../docs/play")).firstOrNull { it.isDirectory }?.let { File(it, "screenshots") }
        ?: File("build/playshots"))

    private lateinit var server: MockWebServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val now = System.currentTimeMillis() / 1000.0

    @Before fun setUp() {
        assumeTrue("Play screenshots: set HQ_PLAYSHOTS=1", System.getenv("HQ_PLAYSHOTS") == "1")
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = answer(request.path ?: "")
        }
        server.start()
        dir.mkdirs()
    }

    @After fun tearDown() {
        if (::server.isInitialized) server.shutdown()
        scope.cancel()
    }

    // ---- The demo gateway's few HTTP answers ------------------------------------------------------------------

    private fun json(body: String, status: Int = 200) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    /** The first minute after now that [matches] (local time), as the gateway writes it; [back] earlier for the last run. */
    private fun iso(back: Long = 0, matches: (ZonedDateTime) -> Boolean): String {
        var t = ZonedDateTime.now().truncatedTo(ChronoUnit.MINUTES).plusMinutes(1)
        while (!matches(t)) t = t.plusMinutes(1)
        return t.minusSeconds(back).toOffsetDateTime().toString()
    }

    private fun answer(path: String): MockResponse = when {
        path.startsWith("/api/cron/jobs?") -> json(jobs())
        path.startsWith("/api/sessions/$THREAD/messages") -> json(threadRows())
        else -> json("""{"detail":"not found"}""", 404)
    }

    private fun jobs(): String {
        fun at(h: Int, m: Int, day: DayOfWeek? = null): (ZonedDateTime) -> Boolean = { t -> t.hour == h && t.minute == m && (day == null || t.dayOfWeek == day) }
        fun job(id: String, name: String, profile: String, expr: String, display: String, period: Long, matches: (ZonedDateTime) -> Boolean, enabled: Boolean = true) =
            buildJsonObject {
                put("id", id); put("name", name); put("profile", profile)
                put("prompt", "$name, as a short summary.")
                put("schedule", buildJsonObject { put("kind", "cron"); put("expr", expr); put("display", display) })
                put("schedule_display", display)
                put("enabled", enabled); put("state", if (enabled) "scheduled" else "paused")
                put("next_run_at", iso(0, matches))
                put("last_run_at", iso(period, matches))
                put("last_status", "ok")
                put("deliver", "local")
            }
        return JsonArray(listOf(
            job("morning-brief", "Morning brief", "default", "0 7 * * *", "Every day at 7:00", 86400, at(7, 0)),
            job("inbox-sweep", "Inbox sweep", "juniper", "*/30 * * * *", "Every 30 minutes", 1800, { it.minute % 30 == 0 }),
            job("invoice-check", "Invoice check", "ledger", "0 9 * * 1", "Mondays at 9:00", 7 * 86400, at(9, 0, DayOfWeek.MONDAY)),
            job("site-uptime", "Website uptime report", "scout", "0 */6 * * *", "Every 6 hours", 6 * 3600, { it.minute == 0 && it.hour % 6 == 0 }),
            job("weekly-digest", "Weekly reading digest", "nova", "0 18 * * 5", "Fridays at 18:00", 7 * 86400, at(18, 0, DayOfWeek.FRIDAY)),
            job("backup-verify", "Backup restore drill", "scout", "30 2 * * 0", "Sundays at 2:30", 7 * 86400, at(2, 30, DayOfWeek.SUNDAY), enabled = false),
        )).toString()
    }

    private fun threadRows(): String {
        fun row(id: Long, role: String, content: String, ago: Double) = buildJsonObject {
            put("id", id); put("role", role); put("content", content); put("timestamp", now - ago)
        }
        return buildJsonObject {
            put("messages", JsonArray(listOf(
                row(901, "user", "Can you also check the staging copy?", 3000.0),
                row(902, "assistant", "Staging is fine: 41 GB free, last archive 02:00 today.", 2950.0),
                row(903, "user", "Great, thanks.", 2900.0),
                row(904, "assistant", "Anytime.", 2890.0),
            )))
        }.toString()
    }

    // ---- Demo roster and chats ----------------------------------------------------------------------------------

    private fun head(theme: String, color: String, seed: Long, shape: String = "dome", face: String = "visor", visor: String = "band",
        shell: String = "ink", antenna: String = "bulb", ears: String = "headset", pattern: String = "face", tile: String = "dark",
        form: String = "round", look: String = "slits", mouth: String = "none", eyes: Boolean = true) =
        HeadRecord(theme = theme, color = color, seed = seed, shape = shape, face = face, visor = visor, shell = shell, antenna = antenna,
            ears = ears, mouth = mouth, pattern = pattern, tile = tile, form = form, look = look, eyes = eyes).stored

    private fun bot(profile: String, name: String, role: String, record: JsonObject, chatId: String?, preview: String?, agoS: Double,
        pinned: Boolean = false, section: String? = null, isDefault: Boolean = false, model: String = "claude-sonnet-4.5") = Bot(
        profile = profile, isDefault = isDefault, displayName = name, description = role, model = model, provider = "anthropic",
        hasAvatar = false,
        canonical = chatId?.let { SessionPreview(it, it, "Bot Chat", preview, now - 30 * 86400, now - agoS, 24) },
        meta = BotMeta(title = name, description = role, pinned = pinned, sectionId = section?.lowercase(), sectionName = section, created = (now - 60 * 86400) * 1000),
        headRecord = record,
    )

    private fun roster() = listOf(
        bot("default", "Atlas", "Chief of staff", head("robot", "teal", 41, shape = "dome", visor = "band", shell = "ink", antenna = "bulb", ears = "headset"),
            ATLAS_CHAT, "Done. The archive job keeps 30 days now and staging has room again.", 4 * 60.0, pinned = true, isDefault = true),
        bot("juniper", "Juniper", "Inbox and calendar", head("dots", "pink", 77, pattern = "face", tile = "dark", mouth = "smile"),
            "chat-juniper", "Three meetings moved to Thursday. I sent the new invites to the team.", 22 * 60.0, pinned = true),
        bot("scout", "Scout", "Research and monitoring", head("orb", "sky", 19, tile = "dark", eyes = true),
            "chat-scout", "Checking the uptime logs for the last 24 hours…", 2 * 60.0, section = "Work"),
        bot("ledger", "Ledger", "Invoices and budgets", head("pixel", "mint", 523, tile = "dark"),
            "chat-ledger", "Invoice #1042 from example.com is due Friday. Want me to schedule it?", 95 * 60.0, section = "Work"),
        bot("nova", "Nova", "Writing partner", head("shape", "grape", 812, form = "blob", tile = "none", look = "ovals"),
            "chat-nova", "Here is a tighter intro for the newsletter, about 120 words.", 5 * 3600.0, pinned = true),
        bot("quill", "Quill", "Release notes and docs", head("glyph", "coral", 64, tile = "color").let {
            JsonObject(it + ("glyph" to JsonPrimitive("QL")))
        }, "chat-quill", "Draft of the 2.4 release notes is ready for review.", 26 * 3600.0, section = "Work"),
        bot("sage", "Sage", "Home and travel", head("shape", "forest", 305, form = "hex", tile = "none", look = "dots"),
            "chat-sage", "Your train to the coast leaves at 9:14. Seat 42, coach C.", 2 * 86400.0, section = "Personal"),
    )

    private fun session(id: String, profile: String, title: String, preview: String, agoS: Double, unread: Boolean = false,
        pinned: Boolean = false, active: Boolean = false, count: Long = 12) = SessionRow(
        id = id, title = title, preview = preview, source = "webui", profile = profile, startedAt = now - agoS - 3600, lastActive = now - agoS,
        messageCount = count, model = "claude-sonnet-4.5", pinned = pinned, unread = unread, archived = false, slice = "recents",
        isActive = active, latest = preview,
    )

    private fun sessions() = listOf(
        session(ATLAS_CHAT, "default", "Bot Chat", "Done. The archive job keeps 30 days now.", 4 * 60.0, count = 24),
        session("s-uptime", "scout", "Uptime report", "Checking the uptime logs for the last 24 hours…", 2 * 60.0, active = true),
        session("s-invites", "juniper", "Team offsite planning", "Three meetings moved to Thursday.", 22 * 60.0, unread = true, pinned = true),
        session(THREAD, "default", "Staging check", "Staging is fine: 41 GB free.", 48 * 60.0),
        session("s-invoice", "ledger", "Invoice #1042", "Due Friday. Want me to schedule it?", 95 * 60.0, unread = true),
        session("s-newsletter", "nova", "Newsletter intro", "Here is a tighter intro, about 120 words.", 5 * 3600.0),
        session("s-release", "quill", "Release notes 2.4", "Draft is ready for review.", 26 * 3600.0, pinned = true),
        session("s-competitors", "scout", "Market scan: note apps", "Summary table of six apps and their pricing.", 30 * 3600.0),
        session("s-trip", "sage", "Weekend at the coast", "Train leaves 9:14, seat 42, coach C.", 2 * 86400.0),
        session("s-budget", "ledger", "Q3 budget review", "Spending is 4% under plan.", 3 * 86400.0),
        session("s-groceries", "sage", "Weekly groceries", "Added oat milk and lemons to the list.", 3 * 86400.0 + 3600),
        session("s-api", "default", "API rate limits", "The limit resets every 60 seconds.", 4 * 86400.0),
    )

    private fun transcript(): List<ChatMessage> {
        var row = 100L
        fun user(id: String, text: String, ago: Double) = ChatMessage(id, Role.USER, listOf(Part.Text(text)), now - ago, rowId = row++)
        fun reply(id: String, parts: List<Part>, ago: Double, reactions: List<MessageReaction> = emptyList()) =
            ChatMessage(id, Role.ASSISTANT, parts, now - ago, rowId = row++, reactions = reactions)
        fun tool(id: String, name: String, args: String, out: String, dur: Double) = Part.Tool(
            id, name, argsText = args, args = HermesJson.parseToJsonElement(args),
            result = buildJsonObject { put("stdout", out); put("exit_code", 0) }, completedAt = now - 3500, durationS = dur,
        )
        return listOf(
            user("u1", "Why did last night’s backup fail?", 3700.0),
            reply("a1", listOf(
                tool("t1", "terminal", """{"command":"tail -n 5 /var/log/backup.log"}""", "02:14:37 write failed: No space left on device", 1.2),
                tool("t2", "terminal", """{"command":"df -h /srv"}""", "/dev/sdb1  500G  498G  2.0G 100%", 0.5),
                Part.Text("The archive step ran out of disk at 02:14. `/srv` is **100% full** because old nightly archives are never removed."),
            ), 3600.0),
            user("u2", "Clean up anything older than 30 days.", 600.0),
            reply("a2", listOf(
                Part.Text("""Here’s the cleanup I added to the job:

```bash
find /srv/archives \
  -name '*.tgz' \
  -mtime +30 -delete
```

It freed **212 GB**. Tonight’s run should finish normally."""),
            ), 540.0, reactions = listOf(MessageReaction("👍", "user", now - 500))),
            user("u3", "Perfect, thank you!", 300.0),
            reply("a3", listOf(Part.Text("Done. The archive job keeps 30 days now and staging has room again.")), 240.0),
        )
    }

    // ---- Plumbing ---------------------------------------------------------------------------------------------

    private fun <T> setField(target: Any, name: String, value: T) {
        val f = target.javaClass.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (f.get(target) as MutableStateFlow<T>).value = value
    }

    /** A signed-in model on the demo gateway, its roster, chats and unread state filled in. */
    private fun demoModel(dark: Boolean = false): AppModel {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        AppPrefs.get(app).setThemeMode(if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
        AppearancePrefs.get(app).setWorkingRing(true)
        val account = GatewayAccount(url = server.url("/").toString().trimEnd('/'), username = "demo", label = "hq.example.com")
        val http = GatewayHttp(account, onAccountChanged = {}, onRejected = {})
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
        setField(conn, "_link", GatewayConnection.Link.Ready)
        val model = AppModel(app)
        AppModel::class.java.getDeclaredField("connection").apply { isAccessible = true }.set(model, conn)
        setField(model, "_accounts", listOf(account))
        setField(model, "_phase", AppModel.Phase.SignedIn(account))
        setField(model, "_roster", AppModel.RosterState(roster(), loading = false, refreshedAt = System.currentTimeMillis()))
        model.editSessions { sessions() }
        setField(model, "_sessions", model.sessions.value.copy(loading = false))
        setField(model, "_unreadBots", setOf("juniper", "ledger"))
        model.cache.write(account.key, "default", ATLAS_CHAT, transcript())
        ThreadLinks.get(app).add(account.key, BotThreadLink(THREAD, "default", ATLAS_CHAT, now - 3200, anchorMessageId = "a1"))
        return model
    }

    private fun pump(seconds: Double) {
        repeat((seconds * 4).toInt().coerceAtLeast(1)) {
            Thread.sleep(250)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
    }

    /** Runs the main looper until [text] is on screen (the demo gateway answers on its own threads). */
    private fun pumpUntil(text: String, seconds: Int = 30) {
        repeat(seconds * 4) {
            if (rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()) return
            pump(0.25)
        }
        error("\"$text\" never showed")
    }

    private fun shot(name: String) {
        pump(1.5)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(File(dir, "$name.png").path)
    }

    private fun show(content: @Composable () -> Unit) = rule.setContent {
        CompositionLocalProvider(StillRings provides true) { HermesTheme { content() } }
    }

    private fun tap(text: String) {
        rule.onAllNodesWithText(text)[0].performClick()
        pump(1.0)
    }

    // ---- The pictures -----------------------------------------------------------------------------------------

    @Test fun s01Bots() {
        val model = demoModel()
        show { AppHost(model) }
        shot("01-bots")
    }

    @Test fun s02Chat() {
        val model = demoModel()
        show { AppHost(model) }
        pump(1.0)
        tap("Atlas")
        pumpUntil("4 messages")
        shot("02-chat")
    }

    @Test fun s03Sessions() {
        val model = demoModel()
        show { AppHost(model) }
        pump(1.0)
        tap("Sessions")
        shot("03-sessions")
    }

    @Test fun s04BotInfo() {
        val model = demoModel()
        show {
            Column(Modifier.fillMaxSize().background(SettingsColors.page)) {
                net.sitekings.hermeshq.settings.bots.BotInfoFlow(
                    model, "scout", actions = net.sitekings.hermeshq.settings.bots.BotInfoActions(onTalk = {}, onMemo = {}, onAllChats = {}), onClose = {},
                )
            }
        }
        shot("04-bot-info")
    }

    @Test fun s05EditHead() {
        val model = demoModel()
        val bot = model.roster.value.bots.first { it.profile == "default" }
        show { net.sitekings.hermeshq.settings.bots.EditHeadScreen(model, bot, onCancel = {}, onSaved = {}) }
        shot("05-edit-head")
    }

    @Test fun s06Appearance() {
        demoModel()
        show { Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { net.sitekings.hermeshq.settings.AppearancePage(onBack = {}) } }
        shot("06-appearance")
    }

    @Test fun s07Jobs() {
        val model = demoModel()
        show { AppHost(model) }
        pump(1.0)
        tap("Jobs")
        pumpUntil("Morning brief")
        shot("07-jobs")
    }

    @Test fun s08BotsDark() {
        val model = demoModel(dark = true)
        show { AppHost(model) }
        shot("08-bots-dark")
    }

    private companion object {
        const val ATLAS_CHAT = "chat-atlas"
        const val THREAD = "thread-staging"
    }
}
