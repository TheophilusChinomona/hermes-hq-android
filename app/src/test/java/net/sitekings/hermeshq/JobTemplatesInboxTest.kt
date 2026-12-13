package net.sitekings.hermeshq

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.pages.jobs.Blueprint
import net.sitekings.hermeshq.pages.jobs.BlueprintField
import net.sitekings.hermeshq.pages.jobs.CronInboxApi
import net.sitekings.hermeshq.pages.jobs.InboxPage
import net.sitekings.hermeshq.pages.jobs.JobBlueprints
import net.sitekings.hermeshq.pages.jobs.JobsApi
import net.sitekings.hermeshq.pages.jobs.inboxAge
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** Jobs (WP-3): blueprints ("Start from"), the Cron Inbox, and the demo gateway's answers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JobTemplatesInboxTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() { scope.cancel() }

    @Test fun blueprintsParseLenientlyAndSeedTheForm() {
        val list = Blueprint.list(HermesJson.parseToJsonElement("""
            {"blueprints":[{"key":"price-watch","fields":[
              {"name":"item","type":"text","default":"a product URL or exact listing description"},
              {"name":"deliver","default":"origin"},{"name":"interval_h","type":"enum","options":["1","6","24"],"default":"6"},
              {"name":"start_hour","type":"enum","options":["7"]},{"name":"note","optional":true},{"name":"item"},{"type":"text"}]},
             {"key":"price-watch"},{"title":"no key"},{"key":"seeded","fields":[{"name":"deliver"},{"name":"time","type":"time"}],"prefill":{"time":"08:15","deliver":""}}]}
        """))
        assertEquals(listOf("price-watch", "seeded"), list.map { it.key })
        val b = list[0]
        assertEquals("Price Watch", b.title)
        assertEquals(listOf("item", "deliver", "interval_h", "start_hour", "note"), b.fields.map { it.name })
        val first = JobBlueprints.initialValues(b)
        assertEquals("", first["item"]); assertEquals("local", first["deliver"]); assertEquals("6", first["interval_h"])
        assertEquals(mapOf("deliver" to "local", "time" to "08:15"), JobBlueprints.initialValues(list[1]))
        assertTrue(JobBlueprints.isIncomplete(b, first))
        val values = JobBlueprints.values(b, first + ("item" to " https://www.example.com/item ") + ("start_hour" to "7"))
        assertEquals("https://www.example.com/item", values["item"]); assertFalse("note" in values)
        val interval = b.fields[2]
        assertEquals("Every 6 hours", JobBlueprints.optionLabel(interval, "6"))
        assertEquals("Once a day", JobBlueprints.optionLabel(interval, "24"))
        assertEquals("7 AM", JobBlueprints.optionLabel(b.fields[3], "7"))
        assertEquals("Every day", JobBlueprints.optionLabel(BlueprintField("recurrence"), "everyday"))
        assertEquals(JobBlueprints.Control.DELIVER, JobBlueprints.control(b.fields[1]))
        assertEquals(JobBlueprints.Control.TEXT, JobBlueprints.control(BlueprintField("x", "enum")))
        assertEquals("interval_h", JobBlueprints.fieldNamed("interval_h='9' not allowed", b))
        assertEquals("missing required value: item", JobBlueprints.cleanFieldError("422: missing required value: item"))
        assertEquals(8 to 15, JobBlueprints.time("08:15")); assertEquals(null, JobBlueprints.time("25:00"))
    }

    @Test fun inboxParsesAndAges() {
        val page = InboxPage.read(HermesJson.parseToJsonElement("""
            {"items":[{"session_id":"s1","job_id":"daily_brief","delivered_at":100,"unread":true},{"job_name":"no session"}],"unread_count":4}
        """))
        assertEquals(1, page.items.size); assertEquals("Daily Brief", page.items[0].jobName); assertEquals(4, page.unreadCount)
        assertEquals("3h ago", inboxAge(1000.0, Instant.ofEpochSecond(1000 + 3 * 3600 + 5)))
        assertEquals("", inboxAge(null))
    }

    @Test fun demoGatewayAnswersBlueprintsInboxAndRuns() = runBlocking {
        val conn = GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" }).also { it.start() }
        assertTrue(conn.awaitReady(10_000))
        val api = JobsApi(conn.http)
        val blueprints = api.blueprints("default")
        assertEquals(listOf("daily-brief", "site-watch"), blueprints.map { it.key })
        val made = api.instantiate("daily-brief", JobBlueprints.values(blueprints[0], JobBlueprints.initialValues(blueprints[0])), "default")
        assertNotNull(made)
        assertTrue(api.list("default").any { it.id == made!!.id })
        val inbox = CronInboxApi(conn)
        val page = inbox.list(null)!!
        assertEquals(1, page.unreadCount)
        assertFalse(inbox.setRead(page.items[0].sessionId, true, null))
        assertEquals(0, inbox.list(null)!!.unreadCount)
        assertTrue(inbox.setRead(page.items[0].sessionId, false, null))
        assertEquals(1, api.runs("morning-brief", "default").size)
        conn.stop()
    }
}
