package net.sitekings.hermeshq

import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.pages.jobs.CronJob
import net.sitekings.hermeshq.pages.jobs.CronOrigin
import net.sitekings.hermeshq.pages.jobs.CronRun
import net.sitekings.hermeshq.pages.jobs.CronSchedule
import net.sitekings.hermeshq.pages.jobs.JobDelivery
import net.sitekings.hermeshq.pages.jobs.JobWords
import net.sitekings.hermeshq.pages.jobs.PagesDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** The Jobs words, ported from upstream Tests/Pages/JobWordsTests.swift with the same inputs and zone (America/Chicago). */
class JobWordsTest {
    private val zone: ZoneId = ZoneId.of("America/Chicago")

    /** `new Date(y, m0, d, h, min)` in the tests' zone (month is 0-based like JS). */
    private fun date(y: Int, m0: Int, d: Int, h: Int = 0, min: Int = 0): Instant = LocalDateTime.of(y, m0 + 1, d, h, min).atZone(zone).toInstant()
    private fun parse(iso: String): Instant = PagesDate.parse(iso, zone)!!
    private fun job(json: String) = CronJob.from(HermesJson.parseToJsonElement(json))!!

    /** An ISO time written at [wall] in a zone [shift] minutes ahead of the phone's. */
    private fun writtenAhead(wall: String, shift: Int): String {
        val day = wall.take(10)
        val noon = LocalDateTime.parse(day + "T12:00").atZone(zone)
        val offset = noon.offset.totalSeconds / 60 + shift
        val a = Math.abs(offset)
        return "${day}T${wall.drop(11)}:00${if (offset < 0) "-" else "+"}${"%02d".format(a / 60)}:${"%02d".format(a % 60)}"
    }

    @Test fun describesCommonCronLines() {
        assertEquals("Weekdays at 8:15 AM", JobWords.describeCron("15 8 * * 1-5"))
        assertEquals("Every day at 9:00 AM", JobWords.describeCron("0 9 * * *"))
        assertEquals("Every day at 8:00 AM and 6:00 PM", JobWords.describeCron("0 8,18 * * *"))
        assertEquals("Every Monday at 7:30 AM", JobWords.describeCron("30 7 * * 1"))
        assertEquals("Mon, Wed and Fri at 10:00 AM", JobWords.describeCron("0 10 * * 1,3,5"))
        assertEquals("Monthly on day 1 at 9:00 AM", JobWords.describeCron("0 9 1 * *"))
        assertEquals("Every 15 minutes", JobWords.describeCron("*/15 * * * *"))
        assertEquals("Every 30 minutes, 9:00 AM–5:59 PM (weekdays)", JobWords.describeCron("*/30 9-17 * * 1-5"))
        assertEquals("Every hour, on the hour", JobWords.describeCron("0 * * * *"))
        assertEquals("Every 2 hours at :05", JobWords.describeCron("5 */2 * * *"))
        assertNull(JobWords.describeCron("0 9 * 1 *"))
        assertNull(JobWords.describeCron("weekdays at 9am"))
    }

    @Test fun readsIntervalAndOneOffSchedules() {
        assertEquals("Every 30 minutes", JobWords.describeSchedule("every 30m", zone = zone))
        assertEquals("Every day", JobWords.describeSchedule("every 1440m", zone = zone))
        assertEquals("Every 2 hours", JobWords.describeSchedule("every 120m", zone = zone))
        val now = date(2026, 8, 27, 10)
        assertEquals("Once on Wed, Sep 30 at 9:00 AM", JobWords.describeSchedule("once at 2026-09-30 09:00", now, zone))
        assertNull(JobWords.describeSchedule("once at 2026-13-45 09:00", now, zone))
        assertEquals("Once on Mon, Jan 4, 2027 at 9:00 AM", JobWords.describeSchedule("once at 2027-01-04 09:00", now, zone))
        val iso = JobWords.describeSchedule("2026-10-02T08:00:00-05:00", now, zone) ?: ""
        assertTrue(iso, Regex("""^Once on \w{3}, Oct \d{1,2}(, 2026)? at \d{1,2}:\d{2} [AP]M$""").matches(iso))
    }

    @Test fun saysAJobRunInAnotherZoneAtThePhonesTime() {
        val next = writtenAhead("2026-09-28T06:00", 300)
        assertEquals(1, parse(next).atZone(zone).hour)
        assertEquals("Every Monday at 1:00 AM", JobWords.localCronSchedule("0 6 * * 1", next, zone))
        assertEquals("Every day at 1:00 AM", JobWords.localCronSchedule("0 6 * * *", next, zone))
        val named = JobWords.localCronSchedule("0 6 * * 1-5", next, zone) ?: ""
        assertTrue(named, Regex("""^Weekdays at 6:00 AM UTC([+−]\d+(:\d{2})?)?$""").matches(named))
        assertNull(JobWords.localCronSchedule("0 6 * * 1", writtenAhead("2026-09-28T06:00", 0), zone))
        assertNull(JobWords.localCronSchedule("*/15 * * * *", writtenAhead("2026-09-28T06:15", 300), zone))
        assertNull(JobWords.localCronSchedule("0 6 * * 1", null, zone))
        assertNull(JobWords.localCronSchedule("0 6 * * 1", "2026-09-28T06:00:00", zone))
    }

    @Test fun prefersAZoneFixThenAOneOffsOwnTimeThenTheSummary() {
        val now = date(2026, 8, 27, 10)
        val once = JobWords.jobScheduleWords("once at 2026-09-30 09:00", "once at 2026-09-30 09:00", "2026-09-30T09:00:00-05:00",
            "2026-09-30T09:00:00-05:00", now = now, zone = zone)
        assertTrue(once.startsWith("Once on Wed, Sep 30 at "))
        assertEquals("every day at 10am", JobWords.jobScheduleWords("every day at 10am", "every day at 10am", "", null, now = now, zone = zone))
    }

    private val mon9pm get() = parse("2026-09-28T21:05:00-05:00")
    private fun cron(expr: String, next: String?, state: String, words: String, now: Instant? = null) =
        JobWords.jobNextWords(state, CronSchedule(kind = "cron", expr = expr), next, words, now ?: mon9pm, zone)
    private fun every(minutes: Double, next: String, words: String) =
        JobWords.jobNextWords("scheduled", CronSchedule(kind = "interval", minutes = minutes), next, words, mon9pm, zone)

    @Test fun nextCronFireReadsWeekdaysListsRangesAndSteps() {
        fun fire(expr: String, after: Instant, offset: Int?) = JobWords.nextCronFire(expr, after, offset, zone)
        assertEquals(parse("2026-09-29T13:00:00-05:00"), fire("0 13 * * 1-5", mon9pm, -300))
        assertEquals(parse("2026-10-04T18:00:00-05:00"), fire("0 18 * * 0", mon9pm, -300))
        assertEquals(parse("2026-09-29T09:00:00-05:00"), fire("*/30 9-19 * * *", mon9pm, -300))
        assertEquals(parse("2026-09-29T17:00:00-05:00"), fire("0 9,13,17 * * *", parse("2026-09-29T13:00:00-05:00"), -300))
        assertEquals(parse("2026-10-05T13:00:00-05:00"), fire("0 13 * * 1-5", parse("2026-10-02T18:00:00-05:00"), -300))
        assertEquals(parse("2026-10-04T06:00:00-05:00"), fire("0 6 * * 7", mon9pm, -300))
        assertEquals(parse("2026-09-29T13:00:00-07:00"), fire("0 13 * * 1-5", mon9pm, -420))
        assertEquals(date(2026, 8, 29, 8, 30), fire("30 8 * * *", date(2026, 8, 28, 21, 5), null))
        assertNull(fire("every 30m", Instant.now(), null))
        assertNull(fire("61 * * * *", Instant.now(), null))
        assertNull(fire("0 0 31 2 *", Instant.now(), null))
    }

    @Test fun readsTheWrittenOffset() {
        assertEquals(-300, JobWords.writtenOffset("2026-10-05T13:00:00-05:00"))
        assertEquals(0, JobWords.writtenOffset("2026-10-05T13:00:00Z"))
        assertEquals(330, JobWords.writtenOffset("2026-10-05T13:00:00+0530"))
        assertNull(JobWords.writtenOffset("2026-10-05T13:00:00"))
    }

    @Test fun nextRunWords() {
        assertEquals("Skipped until Mon, Oct 5", cron("0 13 * * 1-5", "2026-10-05T13:00:00-05:00", "scheduled", "Weekdays at 1:00 PM"))
        val sat = parse("2026-10-31T09:30:00-05:00")
        assertFalse(cron("0 9 * * *", "2026-11-01T09:00:00-06:00", "scheduled", "Daily at 9:00 AM", sat).startsWith("Skipped"))
        assertTrue(cron("0 9 * * *", "2026-11-03T09:00:00-06:00", "scheduled", "Daily at 9:00 AM", sat).startsWith("Skipped"))
        assertEquals("Next tomorrow", cron("0 13 * * 1-5", "2026-09-29T13:00:00-05:00", "scheduled", "Weekdays at 1:00 PM"))
        assertEquals("Next Sunday", cron("0 18 * * 0", "2026-10-04T18:00:00-05:00", "scheduled", "Every Sunday at 6:00 PM"))
        assertEquals("Next today", cron("0 22 * * *", "2026-09-28T22:00:00-05:00", "scheduled", "Every day at 10:00 PM", parse("2026-09-28T20:00:00-05:00")))
        assertEquals("Next 11:11 PM", every(360.0, "2026-09-28T23:11:00-05:00", "Every 6 hours"))
        assertEquals("Next tomorrow 5:12 AM", every(360.0, "2026-09-29T05:12:00-05:00", "Every 6 hours"))
        assertEquals("Next tomorrow 9:00 AM", cron("0 9,13,17 * * *", "2026-09-29T09:00:00-05:00", "scheduled", "Every day at 9:00 AM, 1:00 PM and 5:00 PM"))
        assertEquals("Next in 12 min", every(30.0, "2026-09-28T21:17:00-05:00", "Every 30 minutes"))
        assertEquals("Next in 1 min", every(30.0, "2026-09-28T21:05:20-05:00", "Every 30 minutes"))
        assertEquals("Due now", every(30.0, "2026-09-28T21:04:00-05:00", "Every 30 minutes"))
        assertEquals("Due now", every(30.0, "2026-09-28T20:51:00-05:00", "Every 30 minutes"))
        assertEquals("Overdue", every(30.0, "2026-09-28T20:49:00-05:00", "Every 30 minutes"))
        assertEquals("", cron("0 16 * * 5", "2026-10-02T16:00:00-05:00", "paused", "Every Friday at 4:00 PM"))
        assertEquals("", JobWords.jobNextWords("scheduled", CronSchedule(kind = "once"), "2026-10-02T08:00:00-05:00", "Once on Fri, Oct 2 at 8:00 AM", mon9pm, zone))
        assertEquals("", cron("0 9 * * *", null, "scheduled", "Every day at 9:00 AM"))
        assertEquals("Next Thu, Oct 1", cron("0 6 1 * *", "2026-10-01T06:00:00-05:00", "scheduled", "Monthly on day 1 at 6:00 AM", parse("2026-09-20T12:00:00-05:00")))
        assertEquals("Next Tue, Oct 6, 6:00 AM", every(20160.0, "2026-10-06T06:00:00-05:00", "Every 14 days"))
    }

    @Test fun labelsRuns() {
        assertEquals("", JobWords.runPreview("[IMPORTANT: You are running as a scheduled cron job. DELIVER..."))
        assertEquals("Morning note sent", JobWords.runPreview("[IMPORTANT: quiet] Morning note sent"))
        val run = CronRun("r1", startedAt = parse("2026-06-01T15:17:00Z").epochSecond.toDouble(), messageCount = 4, title = "[IMPORTANT: You are running as a sch…")
        assertEquals(JobWords.RunLabel("Mon, Jun 1, 10:17 AM", "4 messages"), JobWords.cronRunLabel(run, zone))
        val weekly = CronRun("r2", startedAt = 1.0, messageCount = 6, title = "otto-weekly-review · Sep 20 18:00", preview = "Weekly review sent")
        assertEquals("6 messages · Weekly review sent", JobWords.cronRunLabel(weekly, zone).detail)
        assertEquals("6 messages", JobWords.cronRunLabel(weekly.copy(preview = null), zone).detail)

        val doc = CronRun("cron_output:j-script:2026-10-09_08-00-00", source = "cron_output", title = "COMPLETED · Disk 71% used")
        assertEquals("Completed", JobWords.cronRunLabel(doc, zone).detail)
        assertEquals(CronRun.Opens.Document("2026-10-09_08-00-00"), doc.opens)
        val exec = CronRun("cron_output:j-script:exec:3", source = "cron_output", title = "FAILED · PermissionError: Permission denied")
        assertEquals("Failed · Permission denied", JobWords.cronRunLabel(exec, zone).detail)
        assertEquals(CronRun.Opens.Nothing, exec.opens)
        assertEquals(CronRun.Opens.Nothing, CronRun("cron_output:j-script:latest", source = "cron_output").opens)
        assertEquals(CronRun.Opens.Chat, CronRun("cron_j_20261009_080000").opens)
        assertEquals("Failed", JobWords.cronRunLabel(CronRun("cron_output:x:y", source = "cron_output", title = "# Cron Job: x (FAILED)"), zone).detail)
    }

    @Test fun saysWhereAJobDeliversInWords() {
        val dm = CronOrigin("telegram", "100000001", "Ivy", "None")
        val group = CronOrigin("telegram", "-1003745705383", "Ops Room", "13822")
        val labels = mapOf("local" to "Keep in Hermes (no message)", "telegram" to "Telegram")
        assertEquals("Where it was created · Telegram · Ivy", JobWords.humanDeliver("origin", dm, labels))
        assertEquals("Where it was created", JobWords.humanDeliver("origin", null, labels))
        assertEquals("Telegram · Ops Room (topic 28549)", JobWords.humanDeliver("telegram:-1003745705383:28549", group, labels))
        assertEquals("Telegram · group …7489 (topic 24)", JobWords.humanDeliver("telegram:-1003994007489:24", dm, labels))
        assertEquals("Telegram · chat 555", JobWords.humanDeliver("telegram:555", null, labels))
        assertEquals("Email · ops@example.com", JobWords.humanDeliver("email:ops@example.com", null, labels))
        assertEquals("Telegram · group …1111 + Telegram · group …2222", JobWords.humanDeliver("telegram:-1001111111111,telegram:-1002222222222", dm, labels))
        assertEquals("Telegram · group 1111111111 + Telegram · group 9999991111", JobWords.humanDeliver("telegram:-1001111111111,telegram:-1009999991111", dm, labels))
        assertEquals("Keep in Hermes (no message)", JobWords.humanDeliver("local", dm, labels))
        assertEquals("Telegram", JobWords.humanDeliver("local,telegram", dm, labels))
        assertEquals("Keep in Hermes (no message)", JobWords.humanDeliver(""))
        assertEquals("Home Assistant", JobWords.humanDeliverTarget("homeassistant"))
        assertEquals("GroupMe · chat …2345", JobWords.humanDeliverTarget("groupme:12345"))
        assertEquals("My Bridge", JobWords.humanDeliverTarget("my_bridge"))
        assertEquals("Run History Only", JobWords.humanDeliver("local", labels = JobDelivery.labels))

        val known = CronJob("a", origin = CronOrigin("telegram", "-1003791915383", "Ops Room", "28549"))
        val names = JobWords.knownChatNames(listOf(known, CronJob("b")))
        assertEquals(mapOf("telegram:-1003791915383" to "Ops Room"), names)
        assertEquals("Telegram · Ops Room (topic 28549)", JobWords.humanDeliver("telegram:-1003791915383:28549", names = names))
        assertEquals("Bot Chat (Juno Helper)", JobWords.readableTargetName("Bot Chat (juno-helper)"))
        assertEquals("Bot Chat (Hermes)", JobWords.readableTargetName("Bot Chat (default)"))
        assertEquals("Bot Chat (Ivy the Scheduler)", JobWords.readableTargetName("Bot Chat (ivy)", mapOf("ivy" to "Ivy the Scheduler")))
    }

    @Test fun relativeTimes() {
        val now = date(2026, 8, 27, 10)
        fun say(at: Instant?) = JobWords.relativeDateTime(at, now, zone)
        assertEquals("Today at 9:05 AM", say(date(2026, 8, 27, 9, 5)))
        assertEquals("Yesterday at 4:07 PM", say(date(2026, 8, 26, 16, 7)))
        assertEquals("Tomorrow at 6:00 AM", say(date(2026, 8, 28, 6, 0)))
        assertEquals("Wed at 6:01 AM", say(date(2026, 8, 23, 6, 1)))
        assertEquals("Thu at 6:00 AM", say(date(2026, 9, 1, 6, 0)))
        assertEquals("Sep 12 at 4:07 PM", say(date(2026, 8, 12, 16, 7)))
        assertEquals("Dec 31, 2025 at 11:00 PM", say(date(2025, 11, 31, 23, 0)))
        assertEquals("", say(null))
        assertEquals("", JobWords.relativeDateTime("soon", now, zone))
    }

    @Test fun runNowCopy() {
        val labels = mapOf("local" to "Run History Only", "telegram" to "Telegram")
        val local = JobWords.runNowCopy("Weekly review", "local", labels = labels)
        assertEquals("Run “Weekly review” now?", local.title)
        assertEquals("Its result is kept in its Run History. Its schedule does not change.", local.description)
        assertEquals("Run “Weekly review” Now?", JobWords.runAlertTitle(local.title))
        assertEquals("It delivers to Wren on Telegram. Its schedule does not change.",
            JobWords.runNowCopy("Weekly review", "origin", CronOrigin("telegram", "42", "Wren"), labels).description)
        assertEquals("It delivers to Telegram and Ops on Discord. Its schedule does not change.",
            JobWords.runNowCopy("Digest", "telegram,discord:-1001234567890", labels = labels, names = mapOf("discord:-1001234567890" to "Ops")).description)
        assertEquals("It delivers to the chat it came from. Its schedule does not change.", JobWords.runNowCopy("Digest", "origin", labels = labels).description)
    }

    @Test fun titles() {
        val casing = JobWords.knownWordCasing(listOf("GBrain automatic updater", "Daily NHB+ new call notes publisher", "gbrain-daily-update-check-local"))
        assertEquals("Otto midday filtered alert", JobWords.humanJobTitle("otto-midday-filtered-alert"))
        assertEquals("GBrain daily update check local", JobWords.humanJobTitle("gbrain-daily-update-check-local", casing))
        assertEquals("iOS build PR watch", JobWords.humanJobTitle("ios_build_pr_watch"))
        assertEquals("NHB weekly sync", JobWords.humanJobTitle("nhb-weekly-sync", casing))
        assertEquals("Scout shadow-mode signal collection", JobWords.humanJobTitle("Scout shadow-mode signal collection"))
        assertEquals("backup", JobWords.humanJobTitle("backup"))
        assertEquals("KPI-Weekly", JobWords.humanJobTitle("KPI-Weekly"))
    }

    @Test fun scriptJobsAndErrorSummaries() {
        assertTrue(JobWords.jobIsScriptOnly(CronJob("s", noAgent = true, script = "echo hi")))
        assertFalse(JobWords.jobIsScriptOnly(CronJob("s", noAgent = false, script = "echo hi")))
        assertFalse(JobWords.jobIsScriptOnly(CronJob("s", noAgent = true, script = "")))
        assertEquals("Summarize mail", JobWords.jobDescription(CronJob("d", prompt = "Summarize mail", script = "sync.sh")))
        assertEquals("sync.sh", JobWords.jobDescription(CronJob("d", prompt = "", script = "sync.sh")))
        val raw = "RuntimeError: Cron job 'x' has no model configured (job.model=None, HERMES_MODEL=''). Set a per-job model via `hermes cron edit x --model <name>`."
        assertEquals("No model is set for this job. Choose one in Edit Job.", JobWords.lastErrorSummary(raw))
        assertEquals("bad schedule", JobWords.lastErrorSummary("[blocked_config:silent] ⚠️ ValueError: bad schedule\nDetails follow"))
        val long = JobWords.lastErrorSummary("HTTPStatusError: " + "x".repeat(400))
        assertTrue(long.length <= 200 && long.endsWith("…"))
        assertEquals("", JobWords.lastErrorSummary(null))
        assertEquals("", JobWords.lastErrorSummary("   "))
    }

    @Test fun stateTitleAndLastRun() {
        assertEquals("scheduled", JobWords.jobState(CronJob("j")))
        assertEquals("disabled", JobWords.jobState(CronJob("j", enabled = false)))
        assertEquals("paused", JobWords.jobState(CronJob("j", enabled = false, state = "paused")))
        assertEquals("j", JobWords.jobTitle(CronJob("j")))
        assertEquals("a".repeat(60) + "…", JobWords.jobTitle(CronJob("j", prompt = "a".repeat(70))))
        assertTrue(JobWords.lastRunFailed(CronJob("f", lastStatus = "error")))
        assertFalse(JobWords.lastRunFailed(CronJob("f", lastStatus = "error", state = "paused")))
        val ran = CronJob("r", lastRunAt = "2026-09-27T09:05:00-05:00", lastStatus = "ok")
        assertEquals("Last ran today at 9:05 AM · OK", JobWords.lastRunNote(ran, date(2026, 8, 27, 10), zone))
        assertEquals("Last ran yesterday at 9:05 AM · Failed", JobWords.lastRunNote(ran.copy(lastError = "boom"), date(2026, 8, 28, 10), zone))
    }

    @Test fun sectionsAndStatus() {
        assertEquals(JobWords.Section.COMPLETED, JobWords.jobSection("completed", 1000, true))
        assertEquals(JobWords.Section.PAUSED, JobWords.jobSection("paused", 1000, true))
        assertEquals(JobWords.Section.PAUSED, JobWords.jobSection("disabled", null, false))
        assertEquals(JobWords.Section.RUNNING, JobWords.jobSection("running", 1000, true))
        assertEquals(JobWords.Section.NEEDS_ATTENTION, JobWords.jobSection("error", null, false))
        assertEquals(JobWords.Section.NEEDS_ATTENTION, JobWords.jobSection("scheduled", null, true))
        assertEquals(JobWords.Section.NEEDS_ATTENTION, JobWords.jobSection("scheduled", 60, false))
        assertEquals(JobWords.Section.SCHEDULED, JobWords.jobSection("scheduled", null, false))

        val now = Instant.now()
        val late = CronJob("late", nextRunAt = now.minusSeconds(14 * 60).toString())
        assertNull(JobWords.nextRunOverdue(late, now))
        val later = late.copy(nextRunAt = now.minusSeconds(20 * 60).toString())
        assertNotNull(JobWords.nextRunOverdue(later, now))
        assertEquals(JobWords.Section.NEEDS_ATTENTION, JobWords.section(later, now))
        assertEquals("Overdue", JobWords.statusWord(later, now))
        assertNull(JobWords.nextRunOverdue(later.copy(state = "paused"), now))
    }

    @Test fun aRunTheSchedulerStartedIsRunning() {
        var j = job("""{"id":"r1","name":"midday-alert","enabled":true,"state":"scheduled",
            "schedule":{"kind":"cron","expr":"0 13 * * 1-5"},"next_run_at":"2026-10-26T13:00:00-05:00",
            "last_run_at":"2026-10-24T13:00:41.502113-05:00","last_status":"error","last_error":"RuntimeError: boom",
            "latest_execution":{"id":"e9","status":"running","claimed_at":"2026-10-25T13:00:00.031870-05:00"}}""")
        assertEquals("running", j.latestRunStatus)
        assertTrue(JobWords.runIsOut(j))
        assertEquals("running", JobWords.jobState(j))
        assertEquals(JobWords.Section.RUNNING, JobWords.section(j))
        assertEquals("Running", JobWords.statusWord(j))
        assertEquals(JobWords.scheduleWords(j), JobWords.rowSubtitle(j))
        j = j.copy(latestRunStatus = "claimed", lastRunAt = "2026-10-25T13:04:10-05:00")
        assertFalse(JobWords.runIsOut(j))
        assertEquals("scheduled", JobWords.jobState(j))
        for (done in listOf("completed", "failed", "unknown", "")) assertFalse(JobWords.isRunning(j.copy(latestRunStatus = done, lastRunAt = null)))
        // A paused job's run (Run Now from another device): its row says Running, its section stays Paused.
        j = j.copy(latestRunStatus = "running", lastRunAt = null, enabled = false, state = "paused")
        assertEquals(JobWords.Section.PAUSED, JobWords.section(j))
        assertTrue(JobWords.isRunning(j))
        assertTrue(JobWords.isPaused(j))
    }

    @Test fun decodesTheGatewaysJobRecord() {
        val j = job("""{"id":"a1b2c3","name":"otto-midday-filtered-alert","prompt":"…","skills":[],"script":null,"no_agent":false,
            "schedule":{"kind":"cron","expr":"0 13 * * 1-5","display":"0 13 * * 1-5"},
            "schedule_display":"0 13 * * 1-5","enabled":true,"state":"scheduled",
            "next_run_at":"2026-10-12T13:00:00-05:00","last_run_at":"2026-10-09T13:00:04-05:00",
            "last_status":"ok","last_error":null,"deliver":"origin",
            "origin":{"platform":"telegram","chat_id":100000001,"chat_name":"Ivy","thread_id":null},
            "model":null,"provider":null,"profile":"inbox","profile_name":"inbox","hermes_home":"/home/demo/.hermes/profiles/inbox"}""")
        assertEquals("inbox|a1b2c3", j.key)
        assertEquals("100000001", j.origin?.chatId)
        assertEquals("0 13 * * 1-5", j.schedule?.expr)
        assertNull(j.lastError)
        assertEquals("Where it was created · Telegram · Ivy", JobWords.humanDeliver(j.deliver ?: "", j.origin))
        assertEquals("inbox", job("""{"id":"j1","profile":"inbox","enabled":true}""").owner)
        assertEquals("default", job("""{"id":7}""").owner)
        assertEquals(2, CronJob.list(HermesJson.parseToJsonElement("""[{"id":"a"},{"name":"no id"},{"id":"b"}]""")).size)
        assertEquals(1, CronJob.list(HermesJson.parseToJsonElement("""{"jobs":[{"id":"a"}]}""")).size)
    }
}
