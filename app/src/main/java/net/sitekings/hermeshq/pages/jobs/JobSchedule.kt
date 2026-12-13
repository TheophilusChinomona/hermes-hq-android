package net.sitekings.hermeshq.pages.jobs

import java.time.Instant
import java.time.ZoneId

/**
 * The job editor's schedule (upstream HermesKit/Pages/JobSchedule.swift, docs/spec/3x-jobs.md §6.5, §6.7, §6.10): the
 * frequency presets with the web's expressions, the preset an expression opens on, the time fields a cron line pins
 * down and the line they compose, and the summary sentence. The cron line stays the single source of truth.
 */
enum class JobFrequency(val title: String, val presetExpr: String?) {
    DAILY("Daily", "0 9 * * *"),
    WEEKDAYS("Weekdays", "0 9 * * 1-5"),
    WEEKLY("Weekly", "0 9 * * 1"),
    MONTHLY("Monthly", "0 9 1 * *"),
    HOURLY("Hourly", "0 * * * *"),
    EVERY15("Every 15 minutes", "*/15 * * * *"),
    CUSTOM("Custom", null);

    /** The presets with time and day controls. */
    val isTimed: Boolean get() = this != EVERY15 && this != CUSTOM
}

/** The time and day a cron line pins down, over the web's defaults (9:00, Monday, the 1st). */
data class JobTimeFields(
    val hour: Int = 9,
    val minute: Int = 0,
    /** Weekly's days, 0 = Sunday … 6 = Saturday (cron order), sorted, never empty. */
    val weekdays: List<Int> = listOf(1),
    val day: Int = 1,
) {
    companion object {
        /** Sorted, 7 read as Sunday, no repeats; nothing left is Monday. */
        fun cleanDays(days: List<Int>): List<Int> = days.filter { it in 0..7 }.map { it % 7 }.toSortedSet().toList().ifEmpty { listOf(1) }

        fun of(hour: Int = 9, minute: Int = 0, weekdays: List<Int> = listOf(1), day: Int = 1) = JobTimeFields(hour, minute, cleanDays(weekdays), day)
    }
}

object JobSchedule {
    const val CLOCK_NOTE = "Times follow the clock on the computer running Hermes."
    const val CUSTOM_PLACEHOLDER = "0 9 * * * or weekdays at 9am"
    const val CUSTOM_HINT = "Cron expression, or phrases like \"every hour\" or \"weekdays at 9am\"."

    private fun parts(expr: String): List<String>? = expr.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.takeIf { it.size == 5 }

    private fun normalized(expr: String) = expr.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

    private fun inRange(token: String, low: Int, high: Int): Int? =
        if (token.isNotEmpty() && token.all { it in '0'..'9' }) token.toIntOrNull()?.takeIf { it in low..high } else null

    /** The preset an expression opens on; anything it cannot classify is Custom (never a preset that would simplify it). */
    fun frequency(expr: String): JobFrequency {
        val line = normalized(expr)
        JobFrequency.entries.firstOrNull { it.presetExpr == line }?.let { return it }
        val p = parts(line) ?: return JobFrequency.CUSTOM
        val (minute, hour, dayOfMonth, month, dayOfWeek) = p
        val timed = inRange(minute, 0, 59) != null && inRange(hour, 0, 23) != null
        return when {
            dayOfMonth == "*" && month == "*" && dayOfWeek == "*" && timed -> JobFrequency.DAILY
            dayOfMonth == "*" && month == "*" && dayOfWeek == "1-5" && timed -> JobFrequency.WEEKDAYS
            dayOfMonth == "*" && month == "*" && dayList(dayOfWeek) != null && timed -> JobFrequency.WEEKLY
            month == "*" && dayOfWeek == "*" && inRange(dayOfMonth, 1, 31) != null && timed -> JobFrequency.MONTHLY
            hour == "*" && dayOfMonth == "*" && month == "*" && dayOfWeek == "*" && inRange(minute, 0, 59) != null -> JobFrequency.HOURLY
            else -> JobFrequency.CUSTOM
        }
    }

    /** Weekly's days as written: one day number or a comma list of them ("1,3,5"), 0-7. */
    fun dayList(token: String): List<Int>? {
        val pieces = token.split(",")
        if (pieces.isEmpty()) return null
        val days = pieces.map { inRange(it, 0, 7) ?: return null }
        return JobTimeFields.cleanDays(days)
    }

    /** Only plain numbers (and Weekly's list of days) count; everything else keeps [base]. */
    fun fields(expr: String, base: JobTimeFields = JobTimeFields()): JobTimeFields {
        val p = parts(expr) ?: return base
        return JobTimeFields(
            hour = inRange(p[1], 0, 23) ?: base.hour,
            minute = inRange(p[0], 0, 59) ?: base.minute,
            weekdays = dayList(p[4]) ?: base.weekdays,
            day = inRange(p[2], 1, 31) ?: base.day,
        )
    }

    /** Every 15 minutes and Custom have no fields: their own line (Custom: ""). */
    fun compose(frequency: JobFrequency, f: JobTimeFields): String = when (frequency) {
        JobFrequency.HOURLY -> "${f.minute} * * * *"
        JobFrequency.WEEKDAYS -> "${f.minute} ${f.hour} * * 1-5"
        JobFrequency.WEEKLY -> "${f.minute} ${f.hour} * * " + JobTimeFields.cleanDays(f.weekdays).joinToString(",")
        JobFrequency.MONTHLY -> "${f.minute} ${f.hour} ${f.day} * *"
        JobFrequency.DAILY -> "${f.minute} ${f.hour} * * *"
        JobFrequency.EVERY15 -> "*/15 * * * *"
        JobFrequency.CUSTOM -> ""
    }

    /** The line a preset switch starts from: a timed preset keeps the time and day; going to Custom keeps the line. */
    fun expression(preset: JobFrequency, keeping: String): String {
        val own = preset.presetExpr ?: return keeping
        return if (preset.isTimed) compose(preset, fields(keeping, fields(own))) else own
    }

    /** The hourly minute choices: :00 … :55, plus the current minute when it is off the grid. */
    fun minuteChoices(current: Int): List<Int> {
        val grid = (0 until 60 step 5).toList()
        return if (current in grid) grid else (grid + current).sorted()
    }

    /** "9:00 AM" or "09:00". */
    fun clock(hour: Int, minute: Int, uses24Hour: Boolean): String {
        if (uses24Hour) return "%02d:%02d".format(hour, minute)
        val h = if (hour % 12 == 0) 12 else hour % 12
        return "$h:" + "%02d".format(minute) + if (hour < 12) " AM" else " PM"
    }

    /** The sentence under the fields. Empty for Custom (its field has its own preview). */
    fun summary(frequency: JobFrequency, expr: String, uses24Hour: Boolean = false): String {
        val p = parts(expr) ?: return if (frequency == JobFrequency.EVERY15) "Every 15 minutes" else ""
        val hour = inRange(p[1], 0, 23)
        val minute = inRange(p[0], 0, 59)
        val time = if (hour != null && minute != null) clock(hour, minute, uses24Hour) else "${p[1]}:${p[0]}"
        return when (frequency) {
            JobFrequency.DAILY -> "Every day at $time"
            JobFrequency.WEEKDAYS -> "Weekdays at $time"
            JobFrequency.WEEKLY -> {
                val days = dayList(p[4]) ?: return "Every day ${p[4]} at $time"
                when {
                    days.size == 1 -> "Every ${JobWords.days[days[0]]} at $time"
                    days.size == 7 -> "Every day at $time"
                    days == listOf(1, 2, 3, 4, 5) -> "Weekdays at $time"
                    days == listOf(0, 6) -> "Weekends at $time"
                    else -> "Every ${dayNames(days)} at $time"
                }
            }
            JobFrequency.MONTHLY -> "Monthly on day ${p[2]} at $time"
            JobFrequency.HOURLY -> if (p[0] == "0") "At the top of every hour" else "Every hour at :" + (if (p[0].length < 2) "0" + p[0] else p[0])
            JobFrequency.EVERY15 -> "Every 15 minutes"
            JobFrequency.CUSTOM -> ""
        }
    }

    /** "Mon, Wed and Fri", Monday first (Sunday last). */
    fun dayNames(days: List<Int>): String {
        val names = days.sortedBy { (it + 6) % 7 }.map { JobWords.shortDays[it] }
        if (names.size <= 1) return names.firstOrNull() ?: ""
        return names.dropLast(1).joinToString(", ") + " and " + names.last()
    }

    /** When a schedule next fires, on the gateway's clock ([hostOffset] minutes east of UTC; the phone's zone when null). */
    fun nextRun(expr: String, hostOffset: Int?, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): Instant? =
        JobWords.nextCronFire(cleanCustom(expr), now, hostOffset, zone)

    /** "Months without day 31 skip this run." above 28; null otherwise. */
    fun skipNote(frequency: JobFrequency, fields: JobTimeFields): String? =
        if (frequency == JobFrequency.MONTHLY && fields.day > 28) "Months without day ${fields.day} skip this run." else null

    /**
     * What a typed or pasted Custom schedule is sent as: line breaks, tabs and non-breaking spaces collapse to single
     * spaces, "smart" quotes and dashes become plain ones, full-width digits become ASCII, trimmed.
     */
    fun cleanCustom(text: String): String {
        val out = StringBuilder()
        var lastWasSpace = false
        for (c in text) {
            val ch = when (c) {
                '‘', '’' -> '\''
                '“', '”' -> '"'
                '–', '—', '−' -> '-'
                in '０'..'９' -> '0' + (c - '０')
                else -> c
            }
            if (ch.isWhitespace() || ch == ' ' || ch == ' ') {
                if (!lastWasSpace && out.isNotEmpty()) out.append(' ')
                lastWasSpace = true
            } else {
                out.append(ch)
                lastWasSpace = false
            }
        }
        return out.toString().trim()
    }

    /** The preview under the Custom field: a five-field cron the app can say plainly, else null. */
    fun customPreview(text: String): String? {
        val line = cleanCustom(text)
        parts(line) ?: return null
        return JobWords.describeCron(line)
    }
}
