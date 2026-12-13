package net.sitekings.hermeshq

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.pages.jobs.CronRun
import net.sitekings.hermeshq.pages.jobs.JobEditor
import net.sitekings.hermeshq.pages.jobs.JobForm
import net.sitekings.hermeshq.pages.jobs.JobFrequency
import net.sitekings.hermeshq.pages.jobs.JobWords
import net.sitekings.hermeshq.pages.jobs.JobsApi
import net.sitekings.hermeshq.pages.jobs.JobsHttpError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * End to end against upstream's jobs fixture (windows/ci/fixtures/jobs-gateway.py, started with --tick-seconds 0).
 * Skipped unless HERMES_JOBS_FIXTURE_CREDENTIALS names the credentials file the fixture wrote.
 */
class JobsFixtureGatewayTest {
    private val credsPath = System.getenv("HERMES_JOBS_FIXTURE_CREDENTIALS")

    @Test fun listRunPauseCreateEditDelete() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val creds = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val account = SignIn.password(creds.str("url")!!, creds.str("username")!!, creds.str("password")!!)
        val http = GatewayHttp(account, onAccountChanged = {}, onRejected = {})
        SignIn.restore(http)
        val api = JobsApi(http)

        // Every bot's jobs, each answered with its owner.
        val all = api.list("all")
        val triage = all.first { it.id == "j-triage" }
        assertEquals("inbox", triage.owner)
        assertTrue(all.any { it.id == "j-paused" && JobWords.isPaused(it) })
        assertTrue(all.any { it.id == "j-fail" && JobWords.section(it) == JobWords.Section.NEEDS_ATTENTION })
        assertTrue(api.list("inbox").all { it.owner == "inbox" })

        // Runs: a chat run, and a script run whose saved output opens as a document (result first).
        assertTrue(api.runs(triage.id, triage.owner).isNotEmpty())
        val script = all.first { it.id == "j-script" }
        assertTrue(JobWords.jobIsScriptOnly(script))
        val doc = api.runs(script.id, script.owner).first { it.opens is CronRun.Opens.Document }
        val text = api.outputDocument(script, (doc.opens as CronRun.Opens.Document).stem)
        assertTrue(text, text.indexOf("## Response") in 0 until text.indexOf("## Prompt"))

        // Pause and resume.
        val paused = api.setPaused(triage, true)
        assertTrue(JobWords.isPaused(paused!!))
        assertFalse(JobWords.isPaused(api.setPaused(triage, false)!!))

        // Run Now on a paused job runs it and leaves it paused.
        val nightly = all.first { it.id == "j-paused" }
        api.runNow(nightly, pollMs = 50)
        assertTrue("still paused after Run Now", JobWords.isPaused(api.job(nightly.id, nightly.owner)!!))
        assertTrue(api.runs(nightly.id, nightly.owner).isNotEmpty())

        // The editor's reads.
        val targets = api.deliveryTargets("default")
        assertTrue(targets.any { it.id == "local" })
        assertTrue(targets.any { it.id == "discord" && !it.homeTargetSet })
        assertTrue(api.modelProviders("default").all { it.models.isNotEmpty() })

        // Create, a refused schedule's reason, edit only what changed, delete.
        val form = JobEditor.setFrequency(JobForm("default", prompt = "Check the backups on example.com"), JobFrequency.WEEKDAYS)
        val made = api.create(JobEditor.createBody(form.copy(name = "Otto backup check")), "default")
        assertNotNull(made)
        assertEquals("0 9 * * 1-5", made!!.schedule?.expr)
        try {
            api.create(JobEditor.createBody(form.copy(frequency = JobFrequency.CUSTOM, schedule = "whenever")), "default")
            fail("a bad schedule is refused")
        } catch (e: JobsHttpError) {
            assertEquals(400, e.status)
            assertTrue(JobsApi.editReason(e), JobsApi.editReason(e).startsWith("Invalid schedule"))
        }
        val base = JobEditor.formFor(made)
        val later = JobEditor.setFields(base, JobEditor.fields(base).copy(hour = 7, minute = 30))
        val updates = JobEditor.updates(later, base, false)!!
        assertEquals(setOf("schedule"), updates.keys)
        assertEquals("30 7 * * 1-5", api.update(made, updates)!!.schedule?.expr)
        assertEquals("Otto nightly check", api.update(made, buildJsonObject { put("name", JsonPrimitive("Otto nightly check")) })!!.name)
        api.delete(made)
        try {
            api.job(made.id, made.owner)
            fail("deleted")
        } catch (e: JobsHttpError) {
            assertEquals(404, e.status)
        }
    }
}
