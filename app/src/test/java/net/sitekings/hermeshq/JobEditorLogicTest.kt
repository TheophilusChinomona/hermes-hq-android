package net.sitekings.hermeshq

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.pages.jobs.CronJob
import net.sitekings.hermeshq.pages.jobs.CronOrigin
import net.sitekings.hermeshq.pages.jobs.CronSchedule
import net.sitekings.hermeshq.pages.jobs.DeliveryTarget
import net.sitekings.hermeshq.pages.jobs.JobDelivery
import net.sitekings.hermeshq.pages.jobs.JobEditor
import net.sitekings.hermeshq.pages.jobs.JobForm
import net.sitekings.hermeshq.pages.jobs.JobFrequency
import net.sitekings.hermeshq.pages.jobs.JobModelChoice
import net.sitekings.hermeshq.pages.jobs.JobModelProvider
import net.sitekings.hermeshq.pages.jobs.JobSchedule
import net.sitekings.hermeshq.pages.jobs.JobTimeFields
import net.sitekings.hermeshq.pages.jobs.JobWords
import net.sitekings.hermeshq.pages.jobs.PagesDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** The editor's schedule, delivery and form logic (upstream Tests/Pages/JobScheduleTests, JobDeliveryTests, JobEditorModelTests). */
class JobEditorLogicTest {
    @Test fun everyPresetRoundTripsItsExpression() {
        for (f in JobFrequency.entries) f.presetExpr?.let { assertEquals(f, JobSchedule.frequency(it)) }
        assertEquals(listOf("Daily", "Weekdays", "Weekly", "Monthly", "Hourly", "Every 15 minutes", "Custom"), JobFrequency.entries.map { it.title })
        assertEquals(JobFrequency.DAILY, JobSchedule.frequency("15 7 * * *"))
        assertEquals(JobFrequency.WEEKDAYS, JobSchedule.frequency("30 18 * * 1-5"))
        assertEquals(JobFrequency.WEEKLY, JobSchedule.frequency("0 9 * * 7"))
        assertEquals(JobFrequency.WEEKLY, JobSchedule.frequency("0 7 * * 1,3,5"))
        assertEquals(JobFrequency.MONTHLY, JobSchedule.frequency("0 6 31 * *"))
        assertEquals(JobFrequency.HOURLY, JobSchedule.frequency("25 * * * *"))
        assertEquals(JobFrequency.DAILY, JobSchedule.frequency("  0   9 * *   * "))
    }

    @Test fun anythingElseOpensAsCustom() {
        for (odd in listOf("0 9 * * 1-3", "*/10 * * * *", "0 9-17 * * *", "0 6,18 * * *", "0 9 1 1 *", "0 9 1 * 1", "every 30m", "in 2h",
            "weekdays at 9am", "", "0 9 * * * *", "0 9 L * *", "@daily", "0 25 * * *", "61 9 * * *", "0 9 32 * *", "0 9 0 * *", "0 7 * * 1,8")) {
            assertEquals(odd, JobFrequency.CUSTOM, JobSchedule.frequency(odd))
        }
    }

    @Test fun fieldsComposeAndSwitch() {
        assertEquals(JobTimeFields(18, 30, listOf(3), 1), JobSchedule.fields("30 18 * * 3"))
        assertEquals(listOf(0), JobSchedule.fields("0 9 * * 7").weekdays)
        assertEquals(JobTimeFields(), JobSchedule.fields("99 25 40 * 9"))
        assertEquals(listOf(0, 1, 3, 5), JobSchedule.fields("0 7 * * 5,1,3,7").weekdays)
        val f = JobTimeFields(18, 30, listOf(3), 31)
        assertEquals("30 18 * * *", JobSchedule.compose(JobFrequency.DAILY, f))
        assertEquals("30 18 * * 1-5", JobSchedule.compose(JobFrequency.WEEKDAYS, f))
        assertEquals("30 18 * * 3", JobSchedule.compose(JobFrequency.WEEKLY, f))
        assertEquals("30 18 31 * *", JobSchedule.compose(JobFrequency.MONTHLY, f))
        assertEquals("30 * * * *", JobSchedule.compose(JobFrequency.HOURLY, f))
        assertEquals("", JobSchedule.compose(JobFrequency.CUSTOM, f))
        assertEquals("15 7 * * 1", JobSchedule.expression(JobFrequency.WEEKLY, "15 7 * * *"))
        assertEquals("15 7 1 * *", JobSchedule.expression(JobFrequency.MONTHLY, "15 7 * * 3"))
        assertEquals("25 * * * *", JobSchedule.expression(JobFrequency.HOURLY, "25 7 * * *"))
        assertEquals("15 7 * * *", JobSchedule.expression(JobFrequency.CUSTOM, "15 7 * * *"))
        assertEquals("0 9 * * *", JobSchedule.expression(JobFrequency.DAILY, "every 30m"))
        assertEquals("0 9 * * 1", JobSchedule.expression(JobFrequency.WEEKLY, "0 9 * * 1-5"))
        assertEquals(listOf(0, 5, 7, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55), JobSchedule.minuteChoices(7))
    }

    @Test fun summaries() {
        assertEquals("Every day at 9:00 AM", JobSchedule.summary(JobFrequency.DAILY, "0 9 * * *"))
        assertEquals("Every day at 09:00", JobSchedule.summary(JobFrequency.DAILY, "0 9 * * *", uses24Hour = true))
        assertEquals("Weekdays at 12:05 AM", JobSchedule.summary(JobFrequency.WEEKDAYS, "5 0 * * 1-5"))
        assertEquals("Every Wednesday at 6:30 PM", JobSchedule.summary(JobFrequency.WEEKLY, "30 18 * * 3"))
        assertEquals("Every Mon, Wed and Fri at 7:00 AM", JobSchedule.summary(JobFrequency.WEEKLY, "0 7 * * 1,3,5"))
        assertEquals("Weekends at 7:00 AM", JobSchedule.summary(JobFrequency.WEEKLY, "0 7 * * 0,6"))
        assertEquals("Every Tue and Sun at 7:00 AM", JobSchedule.summary(JobFrequency.WEEKLY, "0 7 * * 0,2"))
        assertEquals("Monthly on day 31 at 9:00 AM", JobSchedule.summary(JobFrequency.MONTHLY, "0 9 31 * *"))
        assertEquals("At the top of every hour", JobSchedule.summary(JobFrequency.HOURLY, "0 * * * *"))
        assertEquals("Every hour at :05", JobSchedule.summary(JobFrequency.HOURLY, "5 * * * *"))
        assertEquals("", JobSchedule.summary(JobFrequency.CUSTOM, "0 9 * * *"))
        assertEquals("Months without day 31 skip this run.", JobSchedule.skipNote(JobFrequency.MONTHLY, JobTimeFields(day = 31)))
        assertNull(JobSchedule.skipNote(JobFrequency.MONTHLY, JobTimeFields(day = 28)))
    }

    @Test fun pastedSchedulesAreCleaned() {
        assertEquals("0 9 * * 1-5", JobSchedule.cleanCustom("  0 9 * * 1-5 \n"))
        assertEquals("0 9 * * 1-5", JobSchedule.cleanCustom("0\t9\n* * 1–5"))
        assertEquals("\"every 2h\"", JobSchedule.cleanCustom("“every 2h”"))
        assertEquals("0 9 * * *", JobSchedule.cleanCustom("０ ９ * * *"))
        assertEquals("", JobSchedule.cleanCustom(" \n\t "))
        assertNull(JobSchedule.customPreview("every 2h"))
        assertEquals(JobWords.describeCron("0 9 * * 1-5"), JobSchedule.customPreview("0 9 * * 1-5"))
    }

    @Test fun nextRunFollowsTheGatewaysClock() {
        val zone = ZoneId.of("America/Chicago")
        val now = PagesDate.parse("2026-10-31T04:50:00-05:00")!!
        val monday = JobSchedule.nextRun("0 7 * * 1,3,5", null, now, zone)
        assertEquals("Mon at 7:00 AM", JobWords.relativeDateTime(monday, now, zone))
        val utc = JobSchedule.nextRun("0 7 * * 1,3,5", 0, now, zone)
        assertEquals("Mon at 1:00 AM", JobWords.relativeDateTime(utc, now, zone))
        assertNull(JobSchedule.nextRun("every 2h", null, now, zone))
    }

    private val targets = DeliveryTarget.list(HermesJson.parseToJsonElement("""{"targets":[
        {"id":"local","name":"Local (save only)","home_target_set":true},
        {"id":"telegram","name":"Telegram","home_target_set":true,"home_env_var":"TELEGRAM_HOME_CHANNEL"},
        {"id":"discord","name":"Discord","home_target_set":false},
        {"id":"bot-chat:default","name":"Bot Chat (default)"},
        {"id":"bot-chat:juno","name":"Bot Chat (juno)"}]}"""))
    private val bots = mapOf("default" to "Otto", "juno" to "Juno")

    @Test fun deliveryValuesAndRows() {
        assertEquals(listOf("local"), JobDelivery.parse(" , ,"))
        assertEquals(listOf("local", "telegram"), JobDelivery.parse("local,local,,telegram"))
        assertEquals("telegram", JobDelivery.pick("local", "telegram"))
        assertEquals("telegram,bot-chat:juno", JobDelivery.pick("telegram", "bot-chat:juno"))
        assertEquals("local", JobDelivery.pick("telegram", "telegram"))
        assertEquals("local", JobDelivery.pick("telegram,discord", "local"))
        assertTrue(JobDelivery.same("local,telegram", "local, telegram,local"))

        val lenient = DeliveryTarget.list(HermesJson.parseToJsonElement("""{"targets":[{"name":"no id"},{"id":"x"},{"id":"x","name":"again"},
            {"id":"slack","home_target_set":"false"},{"id":"email","home_target_set":0},{"id":"sms","home_target_set":"yes"},"junk",4]}"""))
        assertEquals(listOf("x", "slack", "email", "sms"), lenient.map { it.id })
        assertEquals(listOf(true, false, false, true), lenient.map { it.homeTargetSet })

        val rows = JobDelivery.rows(targets, "local", botNames = bots)
        assertEquals(listOf("Run History Only", "Telegram", "Discord", "Bot Chat (Otto)", "Bot Chat (Juno)"), rows.map { it.title })
        assertEquals("Set a home channel first", rows[2].note)
        assertFalse(rows[2].selectable)
        assertEquals(listOf("local"), JobDelivery.rows(emptyList(), "").map { it.id })

        val origin = CronOrigin("telegram", "-100123", "Ops Room")
        val kept = JobDelivery.rows(targets, "telegram:-100123:7", origin, botNames = bots)
        assertEquals("Telegram · Ops Room (topic 7)", kept.last().title)
        assertTrue(kept.last().checked)
        assertFalse(JobDelivery.rows(targets, "discord:99").any { it.id == "discord" })

        val groups = JobDelivery.groups(JobDelivery.rows(targets, "local", botNames = bots))
        assertEquals(listOf("local", "telegram"), groups.places.map { it.id })
        assertEquals(listOf("bot-chat:default", "bot-chat:juno"), groups.bots.map { it.id })
        assertEquals(listOf("Discord"), groups.needsHome)
        assertEquals("Discord needs a home channel first: send /sethome in the chat that should get results.", JobDelivery.needsHomeNote(groups.needsHome))
        val beside = JobDelivery.historyOnlyBeside(JobDelivery.rows(targets, "local,telegram"))
        assertEquals(listOf("telegram"), beside.filter { it.checked }.map { it.id })
    }

    @Test fun modelProvidersKeepSignedInOnesWithModels() {
        val list = JobModelProvider.list(HermesJson.parseToJsonElement("""{"providers":[
            {"slug":"alpha","name":"Alpha","models":["a-1","a-1"," a-2 "],"authenticated":true},
            {"slug":"beta","name":"Beta","models":["b-1"],"authenticated":false},
            {"slug":"gamma","models":[]},{"slug":"delta","models":["d-1"]}]}"""))
        assertEquals(listOf("alpha", "delta"), list.map { it.slug })
        assertEquals(listOf("a-1", "a-2"), list[0].models)
        assertEquals("delta", list[1].name)
    }

    private val stored = CronJob(
        "j1", name = "Morning mail", prompt = "Summarize my unread mail", profile = "inbox", deliver = "local,telegram",
        schedule = CronSchedule("cron", "0 9 * * 1-5", "0 9 * * 1-5"), model = "a-1", provider = "alpha",
    )

    @Test fun formOpensOnTheStoredJob() {
        val f = JobEditor.formFor(stored)
        assertEquals("inbox", f.profile)
        assertEquals(JobFrequency.WEEKDAYS, f.frequency)
        assertEquals("0 9 * * 1-5", f.schedule)
        assertEquals(JobModelChoice("alpha", "a-1"), f.model)
        assertEquals("local", JobEditor.formFor(CronJob("x", deliver = " ")).deliver)
    }

    @Test fun validationAndCreateBody() {
        val empty = JobForm(profile = "default", schedule = "")
        assertEquals("Prompt and schedule are required.", JobEditor.validate(empty, false))
        assertEquals("Schedule is required.", JobEditor.validate(empty.copy(prompt = "x"), false))
        assertEquals("Prompt is required.", JobEditor.validate(JobForm("default"), false))
        assertNull(JobEditor.validate(JobForm("default"), true))

        val form = JobForm("default", name = "  ", prompt = " Check the backups ", deliver = "")
        val body = JobEditor.createBody(form)
        assertEquals("Check the backups", body["prompt"]!!.jsonPrimitive.content)
        assertEquals("0 9 * * *", body["schedule"]!!.jsonPrimitive.content)
        assertEquals("local", body["deliver"]!!.jsonPrimitive.content)
        assertFalse("name" in body)
        assertFalse("model" in body)
        val pinned = JobEditor.createBody(form.copy(name = "Backups", model = JobModelChoice("alpha", "a-1")))
        assertEquals(JsonPrimitive("Backups"), pinned["name"])
        assertEquals(JsonPrimitive("alpha"), pinned["provider"])
        assertEquals("Check the backups", JobEditor.suggestedName(form))
    }

    @Test fun anEditSendsOnlyWhatChanged() {
        val base = JobEditor.formFor(stored)
        assertNull(JobEditor.updates(base, base, false))
        val later = JobEditor.setFields(base, JobEditor.fields(base).copy(hour = 8, minute = 30))
        assertEquals("30 8 * * 1-5", later.schedule)
        assertEquals(setOf("schedule"), JobEditor.updates(later, base, false)!!.keys)
        val unpinned = JobEditor.updates(base.copy(model = null), base, false)!!
        assertEquals(setOf("model", "provider"), unpinned.keys)
        assertEquals(JsonNull, unpinned["model"])
        assertEquals(JsonNull, unpinned["provider"])
        // A repeated place is no change; a script-only job never sends a prompt or a model.
        assertNull(JobEditor.updates(base.copy(deliver = "local, telegram,local"), base, false))
        assertNull(JobEditor.updates(base.copy(prompt = "other", model = null), base, true))
        assertEquals(setOf("name"), JobEditor.updates(base.copy(name = "Evening mail"), base, false)!!.keys)
    }

    @Test fun weeklyDaysToggleAndKeepOne() {
        var f = JobEditor.setFrequency(JobForm("default"), JobFrequency.WEEKLY)
        assertEquals("0 9 * * 1", f.schedule)
        f = JobEditor.toggleWeekday(f, 3)
        f = JobEditor.toggleWeekday(f, 5)
        assertEquals("0 9 * * 1,3,5", f.schedule)
        f = JobEditor.toggleWeekday(JobEditor.toggleWeekday(JobEditor.toggleWeekday(f, 1), 3), 5)
        assertEquals("the last day stays on", "0 9 * * 5", f.schedule)
        assertEquals("0 9 * * *", JobEditor.setFrequency(f, JobFrequency.DAILY).schedule)
        assertEquals("0 9 * * 5", JobEditor.setFrequency(f, JobFrequency.CUSTOM).schedule)
    }

    @Test fun hostClockIsReadFromTheJobsNextRuns() {
        val zone = ZoneId.of("America/Chicago")
        val now = PagesDate.parse("2026-10-12T10:00:00-05:00")!!
        val local = CronJob("a", profile = "inbox", nextRunAt = "2026-10-12T13:00:00-05:00")
        val utc = CronJob("b", profile = "juno", nextRunAt = "2026-10-12T18:00:00Z")
        assertNull(JobEditor.hostOffset(listOf(local), "inbox", now, zone))
        assertEquals(0, JobEditor.hostOffset(listOf(utc), "juno", now, zone))
        assertNull(JobEditor.hostOffset(emptyList(), "inbox", now, zone))
    }
}
