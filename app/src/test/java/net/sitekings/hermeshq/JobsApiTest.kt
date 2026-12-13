package net.sitekings.hermeshq

import kotlinx.coroutines.runBlocking
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.pages.jobs.CronJob
import net.sitekings.hermeshq.pages.jobs.JobsApi
import net.sitekings.hermeshq.pages.jobs.JobsHttpError
import net.sitekings.hermeshq.pages.jobs.RestorePauseError
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.Collections

/** The Jobs REST calls against a local stand-in: paths, owner profiles, Run Now's pause restore, reasons. */
class JobsApiTest {
    private lateinit var server: MockWebServer
    private val seen = Collections.synchronizedList(ArrayList<String>())

    @Before fun start() { server = MockWebServer() }
    @After fun stop() { server.shutdown() }

    private fun api(route: (RecordedRequest) -> MockResponse): JobsApi {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen.add("${request.method} ${request.path}")
                return route(request)
            }
        }
        server.start()
        val account = GatewayAccount(url = server.url("/").toString().trimEnd('/'), username = "demo")
        return JobsApi(GatewayHttp(account, onAccountChanged = {}, onRejected = {}))
    }

    private fun json(body: String, status: Int = 200) = MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    @Test fun listAndPerJobCallsNameTheOwner() = runBlocking {
        val api = api { r ->
            when {
                r.path!!.startsWith("/api/cron/jobs?") -> json("""[{"id":"a/1","profile":"juno"},{"id":"b"}]""")
                r.path!!.contains("/runs") -> json("""{"runs":[{"id":"cron_a_1","source":"cron","message_count":2}],"limit":20}""")
                else -> json("""{"id":"a/1","enabled":false,"state":"paused"}""")
            }
        }
        val jobs = api.list("all")
        assertEquals(listOf("juno|a/1", "default|b"), jobs.map { it.key })
        assertEquals(1, api.runs("a/1", "juno").size)
        val paused = api.setPaused(jobs[0], true)
        assertEquals("juno", paused?.profile)
        assertEquals(
            listOf("GET /api/cron/jobs?profile=all", "GET /api/cron/jobs/a%2F1/runs?limit=20&profile=juno", "POST /api/cron/jobs/a%2F1/pause?profile=juno"),
            seen.toList(),
        )
    }

    @Test fun runNowRestoresAPausedJob() = runBlocking {
        var reads = 0
        val api = api { r ->
            when {
                r.method == "GET" -> { reads++; json(if (reads == 1) """{"id":"j","profile":"ivy","enabled":false,"state":"paused"}""" else """{"id":"j","profile":"ivy","enabled":true,"state":"scheduled"}""") }
                r.path!!.contains("/trigger") -> json("""{"id":"j","profile":"ivy","enabled":true,"state":"scheduled"}""").setBodyDelay(600, java.util.concurrent.TimeUnit.MILLISECONDS)
                r.path!!.contains("/pause") -> json("""{"id":"j","profile":"ivy","enabled":false,"state":"paused"}""")
                else -> json("{}", 500)
            }
        }
        val answer = api.runNow(CronJob("j", profile = "ivy"), pollMs = 50)
        assertEquals("ivy|j", answer?.key)
        val calls = seen.toList()
        assertEquals("GET /api/cron/jobs/j?profile=ivy", calls.first())
        assertTrue(calls.toString(), "POST /api/cron/jobs/j/trigger?profile=ivy" in calls)
        assertEquals("paused once on seeing the run start, once after", 2, calls.count { it == "POST /api/cron/jobs/j/pause?profile=ivy" })
    }

    @Test fun runNowSaysWhenThePauseCouldNotBeRestored() = runBlocking {
        val api = api { r ->
            when {
                r.method == "GET" -> json("""{"id":"j","enabled":false,"state":"paused"}""")
                r.path!!.contains("/trigger") -> json("""{"id":"j"}""")
                else -> json("""{"detail":"scheduler busy"}""", 500)
            }
        }
        try {
            api.runNow(CronJob("j"), pollMs = 50)
            fail("expected a restore failure")
        } catch (e: RestorePauseError) {
            assertEquals("scheduler busy", e.reason)
        }
    }

    @Test fun runNowDoesNothingWhenTheStateCannotBeRead() = runBlocking {
        val api = api { json("""{"detail":"Job not found"}""", 404) }
        try {
            api.runNow(CronJob("gone"))
            fail("expected a 404")
        } catch (e: JobsHttpError) {
            assertEquals(404, e.status)
            assertEquals("Job not found", JobsApi.reason(e))
        }
        assertEquals(listOf("GET /api/cron/jobs/gone?profile=default"), seen.toList())
    }

    @Test fun updateSendsTheUpdatesEnvelope() = runBlocking {
        var body = ""
        val api = api { r -> body = r.body.readUtf8(); json("""{"id":"j","name":"Evening"}""") }
        val updates = kotlinx.serialization.json.buildJsonObject { put("name", kotlinx.serialization.json.JsonPrimitive("Evening")) }
        val fresh = api.update(CronJob("j", profile = "otto"), updates)
        assertEquals("""{"updates":{"name":"Evening"}}""", body)
        assertEquals("otto|j", fresh?.key)
        assertEquals("PUT /api/cron/jobs/j?profile=otto", seen.single())
    }

    @Test fun reasonsInWords() {
        assertEquals("Job is already running", JobsApi.reason(JobsHttpError(409, JobsApi.detailOf("""{"detail":"Job is already running"}"""))))
        assertEquals("boom", JobsApi.detailOf("""{"detail":{"message":"boom"}}"""))
        assertEquals(JobsApi.OLDER_HERMES, JobsApi.reason(JobsHttpError(404, JobsApi.detailOf("""{"detail":"Not Found"}"""))))
        assertEquals(null, JobsApi.detailOf("<html>bad gateway</html>"))
        assertEquals("Invalid schedule 'x'. Use:", JobsApi.editReason(JobsHttpError(400, "Invalid schedule 'x'. Use:\n  - Interval: every 30m")))
        assertEquals(JobsApi.NO_REASON, JobsApi.editReason(JobsHttpError(400, null)))
        assertEquals(JobsApi.MISSING_ROUTE, JobsApi.editReason(JobsHttpError(404, "Not Found")))
        assertEquals(JobsApi.SLOW_ANSWER, JobsApi.editReason(JobsHttpError(504, null)))
        assertEquals(JobsApi.SLOW_ANSWER, JobsApi.editReason(GatewayError("timeout")))
        assertTrue(JobsApi.isSlowAnswer(JobsHttpError(524, null)))
    }

    @Test fun aRunDocumentLeadsWithItsResult() {
        val doc = "# Cron Job: disk\n\n## Prompt\n\ncheck\n\n## Response\n\nDisk 71% used\n"
        assertEquals("# Cron Job: disk\n\n## Response\n\nDisk 71% used\n\n## Prompt\n\ncheck\n", JobsApi.runDocumentFirst(doc))
        val already = "# T\n## Response\nok\n## Prompt\nx\n"
        assertEquals(already, JobsApi.runDocumentFirst(already))
        assertEquals("plain", JobsApi.runDocumentFirst("plain"))
    }
}
