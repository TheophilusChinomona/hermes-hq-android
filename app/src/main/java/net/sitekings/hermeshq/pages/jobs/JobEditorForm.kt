package net.sitekings.hermeshq.pages.jobs

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId

/** Everything the New Job / Edit Job form can change (upstream HermesKit/Pages/JobEditor.swift `Form`). */
data class JobForm(
    val profile: String,
    val name: String = "",
    val prompt: String = "",
    val frequency: JobFrequency = JobFrequency.DAILY,
    val schedule: String = JobFrequency.DAILY.presetExpr!!,
    val deliver: String = JobDelivery.FALLBACK,
    val model: JobModelChoice? = null,
)

/**
 * The editor's pure logic (docs/spec/3x-jobs.md §3.2, §3.3, §6.5-§6.10): reading a stored job into the form, the
 * schedule controls, validation, the create body and, for an edit, only the keys that changed (D-J1).
 */
object JobEditor {
    const val DEFAULT_MODEL = "Default (global model)"
    const val CREATE_INTRO = "Schedule a prompt to run automatically. Choose how often it runs."
    const val EDIT_INTRO = "Update the schedule, prompt, or delivery target. Changes apply on next run."
    const val SCRIPT_NOTE = "This job runs a script on the computer running Hermes. It has no AI prompt."
    const val NAME_PLACEHOLDER = "Morning briefing"
    const val PROMPT_PLACEHOLDER = "Summarize my unread Slack threads and email me the top 5..."

    /** The form a stored job opens with. */
    fun formFor(job: CronJob): JobForm {
        val schedule = JobWords.scheduleExpr(job)
        val model = (job.model ?: "").trim()
        return JobForm(
            profile = job.owner,
            name = (job.name ?: "").trim(),
            prompt = job.prompt ?: "",
            frequency = JobSchedule.frequency(schedule),
            schedule = schedule,
            deliver = (job.deliver ?: "").trim().ifEmpty { JobDelivery.FALLBACK },
            model = if (model.isEmpty()) null else JobModelChoice((job.provider ?: "").trim(), model),
        )
    }

    fun fields(form: JobForm): JobTimeFields = JobSchedule.fields(form.schedule)

    fun setFrequency(form: JobForm, next: JobFrequency): JobForm =
        if (next == form.frequency) form else form.copy(schedule = JobSchedule.expression(next, form.schedule), frequency = next)

    /** A time or day control changed: the cron line is composed again. */
    fun setFields(form: JobForm, next: JobTimeFields): JobForm =
        if (!form.frequency.isTimed || next == fields(form)) form else form.copy(schedule = JobSchedule.compose(form.frequency, next))

    /** Weekly's day buttons: turns a day on or off (the last day stays on). */
    fun toggleWeekday(form: JobForm, day: Int): JobForm {
        if (form.frequency != JobFrequency.WEEKLY) return form
        val f = fields(form)
        val days = f.weekdays.toMutableSet()
        if (day in days) { if (days.size == 1) return form; days.remove(day) } else days.add(day)
        return setFields(form, f.copy(weekdays = JobTimeFields.cleanDays(days.toList())))
    }

    fun scheduleToSend(form: JobForm): String = JobSchedule.cleanCustom(form.schedule)

    /** What Hermes calls a job saved without a name: its prompt's first 50 characters, on one line. */
    fun suggestedName(form: JobForm): String? {
        val line = form.prompt.lines().joinToString(" ").trim()
        return if (line.isEmpty()) null else line.take(50).trim()
    }

    /** The validation sentence; null when the form can be sent. */
    fun validate(form: JobForm, scriptOnly: Boolean): String? {
        val prompt = form.prompt.trim(); val schedule = scheduleToSend(form)
        if (schedule.isEmpty() && prompt.isEmpty() && !scriptOnly) return "Prompt and schedule are required."
        if (schedule.isEmpty()) return "Schedule is required."
        if (!scriptOnly && prompt.isEmpty()) return "Prompt is required."
        return null
    }

    /** `POST /api/cron/jobs` (§3.2): no empty name, no model keys for the default model. */
    fun createBody(form: JobForm): JsonObject = buildJsonObject {
        put("prompt", form.prompt.trim())
        put("schedule", scheduleToSend(form))
        put("deliver", JobDelivery.parse(form.deliver).joinToString(","))
        form.name.trim().takeIf { it.isNotEmpty() }?.let { put("name", it) }
        form.model?.takeIf { it.model.isNotEmpty() }?.let { put("model", it.model); put("provider", it.provider) }
    }

    /**
     * `PUT …` `updates` (§3.3, D-J1): only the keys whose value differs from the job as loaded; `model` and `provider`
     * always together (null for both clears the pin); a script-only job never sends a prompt or a model. Null when
     * nothing changed.
     */
    fun updates(form: JobForm, baseline: JobForm, scriptOnly: Boolean): JsonObject? {
        val out = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
        if (form.name.trim() != baseline.name.trim()) out["name"] = JsonPrimitive(form.name.trim())
        if (!scriptOnly && form.prompt.trim() != baseline.prompt.trim()) out["prompt"] = JsonPrimitive(form.prompt.trim())
        if (scheduleToSend(form) != JobSchedule.cleanCustom(baseline.schedule)) out["schedule"] = JsonPrimitive(scheduleToSend(form))
        if (!JobDelivery.same(form.deliver, baseline.deliver)) out["deliver"] = JsonPrimitive(JobDelivery.parse(form.deliver).joinToString(","))
        if (!scriptOnly && form.model != baseline.model) {
            out["model"] = form.model?.let { JsonPrimitive(it.model) } ?: JsonNull
            out["provider"] = form.model?.provider?.takeIf { it.isNotEmpty() }?.let { JsonPrimitive(it) } ?: JsonNull
        }
        return if (out.isEmpty()) null else JsonObject(out)
    }

    fun modelWords(model: JobModelChoice?): String = model?.model ?: DEFAULT_MODEL

    /**
     * The gateway's clock as its jobs' next runs are written (this bot's first, then any): null when a written offset is
     * the phone's own (at that moment or now) or no job says; else the first job's offset, minutes east of UTC.
     */
    fun hostOffset(jobs: List<CronJob>, profile: String, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): Int? {
        var foreign: Int? = null
        for (job in (jobs.filter { it.owner == profile } + jobs).take(40)) {
            val offset = JobWords.writtenOffset(job.nextRunAt) ?: continue
            val at = PagesDate.parse(job.nextRunAt, zone) ?: continue
            val rules = zone.rules
            if (offset * 60 == rules.getOffset(at).totalSeconds || offset * 60 == rules.getOffset(now).totalSeconds) return null
            if (foreign == null) foreign = offset
        }
        return foreign
    }

    /** "First run: Tomorrow at 9:00 AM" (create) / "Next run: …" (edit); null for a line the app can't read. */
    fun nextRunWords(form: JobForm, isEdit: Boolean, hostOffset: Int?, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String? {
        val next = JobSchedule.nextRun(scheduleToSend(form), hostOffset, now, zone) ?: return null
        return (if (isEdit) "Next run: " else "First run: ") + JobWords.relativeDateTime(next, now, zone)
    }
}
