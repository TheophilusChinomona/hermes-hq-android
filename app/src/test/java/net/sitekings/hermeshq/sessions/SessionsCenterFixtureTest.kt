package net.sitekings.hermeshq.sessions

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.str
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator

/**
 * The Sessions tab's wire calls end to end against upstream's fixture started with `--seed default`
 * (windows/ci/fixtures/sessions-gateway.py): projects.tree, projects.create, session.workspace.move, the Archived read,
 * full-text search, session.active_list, session.usage, Mark All as Read, the saved Filter & Sort choices, and Edit's
 * project order and favorites in the synced document (profiles.list / profiles.configure) and projects.delete. Skipped
 * unless HERMES_SESSIONS_CENTER_FIXTURE names the credentials file the fixture wrote.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionsCenterFixtureTest {
    private val creds = System.getenv("HERMES_SESSIONS_CENTER_FIXTURE")
    private val client = OkHttpClient()

    private fun hook(url: String, path: String, body: String? = null): JsonObject {
        val req = Request.Builder().url(url + path)
        if (body != null) req.post(body.toRequestBody("application/json".toMediaType()))
        return client.newCall(req.build()).execute().use { HermesJson.parseToJsonElement(it.body!!.string()).jsonObject }
    }

    private fun pump(seconds: Int, until: () -> Boolean): Boolean {
        repeat(seconds * 4) {
            if (until()) return true
            Thread.sleep(250)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        return until()
    }

    @Test fun theTabsCallsReachTheGateway() {
        assumeTrue("fixture not running", creds != null && File(creds).exists())
        val c = HermesJson.parseToJsonElement(File(creds!!).readText()).jsonObject
        val url = c.str("url")!!
        hook(url, "/__fixture/reset", "{}")
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val model = AppModel(app)
        model.launch()
        pump(10) { model.phase.value is AppModel.Phase.SignedOut }
        runBlocking { model.signInPassword(url, c.str("username")!!, c.str("password")!!) }
        model.onForeground()
        assertTrue("loaded", pump(30) { model.roster.value.bots.isNotEmpty() && model.sessions.value.rows.isNotEmpty() })
        val center = model.sessionsCenter(app)
        center.attach()
        val profiles = model.roster.value.bots.map { it.profile }

        // Filter & Sort's choices are kept for this account.
        center.setPrefs(center.prefs.value.copy(groupBy = SessionGroupBy.STATUS, statusFilter = setOf(SessionStatus.UNREAD)))
        center.setBotFilter("research")
        val again = SessionsCenter::class.java.getDeclaredConstructor(AppModel::class.java, android.content.Context::class.java)
            .apply { isAccessible = true }.newInstance(model, app)
        again.attach()
        assertEquals(SessionGroupBy.STATUS, again.prefs.value.groupBy)
        assertEquals(setOf(SessionStatus.UNREAD), again.prefs.value.statusFilter)
        assertEquals("research", again.botFilter.value)
        again.detach()

        // projects.tree: Website and App for Hermes, Reading for research; Home (no project) is not listed.
        runBlocking { center.refreshProjects(profiles) }
        assertEquals(listOf("Website", "App"), center.projects.value["default"]?.map { it.label })
        assertEquals(listOf("Reading"), center.projects.value["research"]?.map { it.label })
        val budget = model.sessions.value.rows.first { it.id == "s-budget" }
        assertEquals("/home/hermes/site", SessionProjects.key(budget.cwd, budget.profile, center.projects.value))

        // New Project, then Move to Project.
        val made = runBlocking { center.createProject("Garden", null, "default") }
        assertEquals("~/Projects/garden", made.root)
        val garden = model.sessions.value.rows.first { it.id == "s-garden" }
        runBlocking { center.moveToProject(garden, made) }
        assertEquals("~/Projects/garden", model.sessions.value.rows.first { it.id == "s-garden" }.cwd)
        val rpcs = hook(url, "/__fixture/state")["rpc"]!!.jsonArray.map { it.jsonObject }
        val create = rpcs.last { it.str("method") == "projects.create" }["params"]!!.jsonObject
        assertEquals("Garden", create.str("name")); assertEquals("~/Projects/garden", create["folders"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals("false", create["use"]!!.jsonPrimitive.content)
        val move = rpcs.last { it.str("method") == "session.workspace.move" }["params"]!!.jsonObject
        assertEquals("s-garden", move.str("session_key")); assertEquals("~/Projects/garden", move.str("cwd")); assertEquals("default", move.str("profile"))
        runBlocking { center.refreshProjects(profiles) }
        assertTrue(center.projects.value["default"]!!.any { it.label == "Garden" })

        // Edit's order, stars and the owner's colours come from the synced "sessions" document another device wrote;
        // a new order is written back into it with every other part kept.
        val doc = """{"v":1,"at":1790000000500,"by":"iPhone","data":{"projectOrder":["/home/hermes/app","/home/hermes/site"],
            "favoriteProjects":["/home/hermes/app"],"projectLooks":{"/home/hermes/site":{"color":4}},"sortBy":"updated"}}"""
        runBlocking {
            model.connection!!.call("profiles.configure", kotlinx.serialization.json.buildJsonObject {
                put("name", kotlinx.serialization.json.JsonPrimitive("default"))
                put("ui_meta", kotlinx.serialization.json.JsonObject(mapOf(SessionSyncedProjects.metaKey to HermesJson.parseToJsonElement(doc))))
            }, 10_000)
            center.refreshProjects(profiles)
        }
        assertEquals(listOf("/home/hermes/app", "/home/hermes/site"), center.projectOrder.value.order)
        assertEquals(listOf("/home/hermes/app"), center.projectOrder.value.favorites)
        assertEquals(mapOf("/home/hermes/site" to 4), center.projectOrder.value.colors)
        center.setProjectOrder(listOf("/home/hermes/site", "/home/hermes/app"))
        center.setFavorite("/home/hermes/site", true)
        assertTrue("order written", pump(10) {
            hook(url, "/__fixture/state")["rpc"]!!.jsonArray.map { it.jsonObject }.count { it.str("method") == "profiles.configure" } >= 2
        })
        assertTrue("write settled", pump(10) { !center.pushingOrder })
        val written = hook(url, "/__fixture/state")["rpc"]!!.jsonArray.map { it.jsonObject }.filter { it.str("method") == "profiles.configure" }
        assertEquals(2, written.size)                                                    // one write for the run of changes
        val sent = written.last()["params"]!!.jsonObject["ui_meta"]!!.jsonObject[SessionSyncedProjects.metaKey]!!.jsonObject
        assertEquals("Android", sent.str("by"))
        val data = sent["data"]!!.jsonObject
        assertEquals(listOf("/home/hermes/site", "/home/hermes/app"), data["projectOrder"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("/home/hermes/app", "/home/hermes/site"), data["favoriteProjects"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("updated", data.str("sortBy"))
        assertTrue(written.last()["params"]!!.jsonObject.containsKey("ui_meta_expected_revisions"))

        // Remove Saved Project: projects.delete for the bot that saved it; it leaves the order too.
        center.setProjectOrder(center.projectOrder.value.order + "~/Projects/garden")
        assertTrue(center.canDelete("~/Projects/garden"))
        runBlocking { center.deleteProject("~/Projects/garden") }
        val delete = hook(url, "/__fixture/state")["rpc"]!!.jsonArray.map { it.jsonObject }.last { it.str("method") == "projects.delete" }["params"]!!.jsonObject
        assertEquals(made.id, delete.str("id")); assertEquals("default", delete.str("profile"))
        assertTrue(center.projects.value["default"]!!.none { it.label == "Garden" })
        assertTrue("~/Projects/garden" !in center.projectOrder.value.order)
        assertTrue("write settled", pump(10) { !center.pushingOrder })

        // The Archived view, and Unarchive.
        runBlocking { center.refreshArchived() }
        assertEquals(listOf("s-old"), center.archived.value.rows.map { it.id })
        runBlocking { center.unarchive(center.archived.value.rows.first()) }
        assertTrue(center.archived.value.rows.isEmpty())
        assertTrue(model.sessions.value.rows.any { it.id == "s-old" && !it.archived })

        // Search: every bot asked, hits merged with the match marked.
        center.search("hotels", profiles)
        assertTrue("search answered", pump(20) { center.search.value.answered })
        val hit = center.search.value.hits.first()
        assertEquals("s-trip", hit.sessionId)
        assertTrue(SessionSearch.matchSnippet(hit.snippet, "hotels").contains(SessionSearch.markOpen))
        val asked = hook(url, "/__fixture/state")["rest"]!!.jsonArray.map { it.jsonObject }.filter { it.str("path") == "/api/sessions/search" }
        assertEquals(profiles.toSet(), asked.map { it["query"]!!.jsonObject.str("profile") }.toSet())

        // Live status: working at once, waiting after two reads.
        hook(url, "/__fixture/mode", """{"live":{"s-trip":"waiting","s-garden":"working"}}""")
        runBlocking { center.readLive() }
        assertEquals(setOf("s-trip", "s-garden"), center.live.value.working)
        runBlocking { center.readLive() }
        assertEquals(setOf("s-trip"), center.live.value.waiting)

        // Chat Info's usage.
        val usage = runBlocking { center.usage(model.sessions.value.rows.first { it.id == "s-garden" }) }
        assertEquals(1230L, usage?.total)

        // Mark All as Read.
        val unread = model.sessions.value.rows.filter { it.unread }
        assertTrue(unread.isNotEmpty())
        assertEquals(0, runBlocking { center.markAllRead(unread) })
        assertTrue(model.sessions.value.rows.none { it.unread })
        center.detach()
    }
}
