package net.sitekings.hermeshq.demo

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.BuildConfig
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.ThreadLinks
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.model.parseRoster
import net.sitekings.hermeshq.model.parseSidebar
import net.sitekings.hermeshq.more.TasksApi
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.pages.jobs.JobsApi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator

/** The built-in demo gateway: sign-in both ways, the roster and lists, a streamed reply, and clean refusals, all offline. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DemoGatewayTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /**
     * A ChatSession is confined to one thread (the app runs it on Main.immediate): its state writes are read-modify-write
     * copies. Driving it from the test thread while its own coroutines run on Default's pool lost the sent bubble when
     * `open()`'s trailing `copy(loading = false)` raced `send()`'s append. Here it gets one thread, as in the app.
     */
    private val chatThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "demo-chat").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    private val chatScope = CoroutineScope(SupervisorJob() + chatThread)

    @After fun tearDown() { scope.cancel(); chatScope.cancel(); chatThread.close() }

    private fun connected(): GatewayConnection {
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        assertTrue(http.isDemo)
        return GatewayConnection(http, scope, defaultProfile = { "default" }).also { it.start() }
    }

    @Test fun demoAddressIsKnownWithoutTheNetwork() = runBlocking {
        assertTrue(DemoGateway.isDemoAddress("demo.hq"))
        assertTrue(DemoGateway.isDemoAddress(" https://demo.hq/ "))
        assertFalse(DemoGateway.isDemoAddress("demo.hq.example.com"))
        val probe = SignIn.probe("https://demo.hq")
        assertTrue(probe.known && probe.showPassword && !probe.showBrowser)
    }

    @Test fun signInByCredentials() = runBlocking {
        val account = DemoGateway.signIn(DemoGateway.REVIEW_USERNAME, "test-demo-pw", expected = "test-demo-pw")
        assertTrue(account.isDemo && account.signedIn)
        assertEquals(DemoGateway.LABEL, account.displayHost)
        for ((user, password, expected) in listOf(
            Triple(DemoGateway.REVIEW_USERNAME, "wrong", "test-demo-pw"),
            Triple("someone", "test-demo-pw", "test-demo-pw"),
            Triple(DemoGateway.REVIEW_USERNAME, "", ""), // no password built in: the typed sign-in is always refused
        )) {
            try { DemoGateway.signIn(user, password, expected); fail("accepted $user") } catch (e: GatewayError) { assertEquals("bad-credentials", e.code) }
        }
        // The real form path, with the password this build was given (-PHQ_DEMO_PASSWORD).
        assumeTrue("built without HQ_DEMO_PASSWORD", BuildConfig.DEMO_PASSWORD.isNotEmpty())
        assertTrue(SignIn.password("demo.hq", DemoGateway.REVIEW_USERNAME, BuildConfig.DEMO_PASSWORD).isDemo)
    }

    @Test fun signInByButtonThenSignOut() {
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val model = AppModel(app)
        runBlocking { model.signInDemo() }
        val phase = model.phase.value
        assertTrue(phase is AppModel.Phase.SignedIn && phase.account.isDemo && phase.account.displayHost == "HQ Demo")
        assertTrue(ThreadLinks.get(app).of(phase.let { (it as AppModel.Phase.SignedIn).account.key }, "default", DemoState.ATLAS_CHAT).isNotEmpty())
        pumpUntil { model.roster.value.bots.size == 7 && !model.sessions.value.loading }
        assertEquals(setOf("juniper", "ledger"), model.unreadBots.value)
        assertTrue(model.sessions.value.rows.any { it.title == "Team offsite planning" && it.unread })
        model.signOut()
        pumpUntil { model.phase.value is AppModel.Phase.SignedOut }
    }

    @Test fun rosterAndListsLoad() = runBlocking {
        val conn = connected()
        assertTrue("socket ready", conn.awaitReady(10_000))
        val bots = parseRoster(conn.call("profiles.list", buildJsonObject { put("include_sessions", false) }))
        assertEquals(listOf("Atlas", "Juniper", "Scout", "Ledger", "Nova", "Quill", "Sage"), bots.map { it.name })
        assertTrue(bots.all { it.canonical != null && it.headRecord != null })
        val sessions = parseSidebar(conn.http.json("GET", "/api/profiles/sessions/sidebar"))
        assertTrue(sessions.size >= 10)
        assertTrue(sessions.any { it.unread } && sessions.any { it.pinned } && sessions.any { it.slice == "cron" })
        val working = conn.call("session.active_list").asObj()!!["sessions"].toString()
        assertTrue("Scout is at work", working.contains(DemoState.SCOUT_CHAT))
        assertTrue(JobsApi(conn.http).list("all").size in 4..7)  // with the revenue tile's update job
        assertTrue(TasksApi(conn.http).list().tasks.orEmpty().size >= 2)
        assertTrue(conn.call("projects.tree", buildJsonObject { put("profile", "default") }).toString().contains("Website"))
        val info = conn.http.json("GET", "/api/model/info", listOf("profile" to "scout")).asObj()!!
        assertEquals("anthropic", info.str("provider"))
        assertTrue(conn.http.json("GET", "/api/config/schema").asObj()!!.containsKey("fields"))
        conn.stop()
    }

    @Test fun goalsAndTasksAnswerEveryNewScreen() = runBlocking {
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val api = TasksApi(http)
        val list = api.list()
        assertTrue(list.goalBots)
        val goal = list.goals.orEmpty().first { it.id == "goal-beta" }
        assertTrue(goal.measure != null && goal.milestones.size == 3 && goal.lead == "juniper" && goal.helpers == listOf("scout"))
        val tasks = list.tasks.orEmpty()
        assertTrue(tasks.any { it.goal == goal.id && it.milestone != null } && tasks.any { it.tags.isNotEmpty() } && tasks.any { it.log.isNotEmpty() })
        assertTrue(tasks.count { it.isDone } >= 3)
        assertTrue(list.goals.orEmpty().any { it.state == net.sitekings.hermeshq.more.GoalState.PAUSED })
        // Pause, a stale rev's 409, a new goal and its delete.
        val paused = api.patchGoal(goal.id, goal.rev, mapOf("status" to kotlinx.serialization.json.JsonPrimitive("paused")))
        assertEquals("paused", paused.status)
        try { api.patchGoal(goal.id, goal.rev, mapOf("title" to kotlinx.serialization.json.JsonPrimitive("x"))); fail("stale rev") }
        catch (e: net.sitekings.hermeshq.more.GoalConflict) { assertEquals(paused.rev, e.current.rev) }
        val made = api.createGoal(net.sitekings.hermeshq.more.GoalWire.newGoal("Run a 10K", "Fitness"))
        assertEquals("Run a 10K", made.title)
        api.deleteGoal(made.id)
        assertFalse(api.list().goals.orEmpty().any { it.id == made.id })
        assertTrue(api.settings().raw.containsKey("capture"))
    }

    @Test fun aSendGetsTheCannedReply() = runBlocking {
        val conn = connected()
        assertTrue(conn.awaitReady(10_000))
        val chat = ChatSession("chat-nova", "nova", "Nova", conn, TranscriptCache(Files.createTempDirectory("demo-tc").toFile()), chatScope)
        withContext(chatThread) { chat.open() }
        withTimeout(10_000) { chat.state.first { !it.loading } }
        assertTrue(chat.messages.any { it.role == Role.ASSISTANT && it.text.contains("newsletter") })
        val before = chat.messages.count { it.role == Role.ASSISTANT }
        withContext(chatThread) { chat.send("Hello, Nova") }
        withTimeout(10_000) { chat.state.first { it.busy } }
        withTimeout(20_000) { chat.state.first { s -> !s.busy && s.messages.count { it.role == Role.ASSISTANT } > before } }
        assertEquals(DemoGateway.REPLY, chat.messages.last { it.role == Role.ASSISTANT }.text.trim())
        assertEquals("Hello, Nova", chat.messages.last { it.role == Role.USER }.text.trim())
        withContext(chatThread) { chat.close() }; conn.stop()
    }

    @Test fun statusAndMaintenanceLookFull() = runBlocking {
        val api = net.sitekings.hermeshq.more.CommandCenterApi(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}))
        val status = api.status()
        assertEquals(true, status.gatewayRunning)
        assertTrue((status.activeSessions ?: 0) >= 1)
        assertEquals("Up to Date", api.updateCheck().words)
        val all = api.logs()
        assertTrue(all.size >= 5)
        val errors = api.logs(net.sitekings.hermeshq.more.LogLevel.ERRORS)
        assertTrue(errors.isNotEmpty() && errors.all { net.sitekings.hermeshq.more.LogLines.level(it) == net.sitekings.hermeshq.more.LogLines.Level.ERROR })
        val warnings = api.logs(net.sitekings.hermeshq.more.LogLevel.WARNINGS)
        assertTrue(warnings.size > errors.size && warnings.all { net.sitekings.hermeshq.more.LogLines.level(it) != null })
    }

    @Test fun unknownMethodsAndOfflineFeaturesRefuseCleanly() = runBlocking {
        val conn = connected()
        assertTrue(conn.awaitReady(10_000))
        try {
            conn.call("no.such.method")
            fail("answered an unknown method")
        } catch (e: RpcException) {
            assertEquals(-32601, e.code)
            assertEquals(DemoGateway.NOT_AVAILABLE, e.message)
        }
        val voice = conn.http.request("POST", "/api/audio/transcribe", body = buildJsonObject { put("data_url", "") })
        assertEquals(503, voice.status)
        assertEquals(DemoGateway.NOT_AVAILABLE, voice.json()?.asObj()?.str("detail"))
        // Anything else the app might ask is answered in-process (never the network): reads empty, writes accepted.
        assertEquals("{}", conn.http.json("GET", "/api/analytics/usage").toString())
        conn.stop()
    }

    private fun pumpUntil(seconds: Int = 20, done: () -> Boolean) {
        repeat(seconds * 20) {
            ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(50)
        }
        fail("never happened")
    }
}
