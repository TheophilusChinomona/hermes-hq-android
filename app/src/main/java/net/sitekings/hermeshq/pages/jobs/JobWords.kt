package net.sitekings.hermeshq.pages.jobs

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The Jobs page's words (upstream HermesKit/Pages/JobWords.swift, docs/spec/1x-pages.md §3.3). en-US words and clock,
 * never the device locale; every function takes `now` and a [ZoneId] ("the phone's") so tests can pin a zone.
 */
object JobWords {
    val days = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
    val shortDays = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val shortMonths = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    /** The scheduler's grace before a run is overdue (15 min). */
    const val OVERDUE_GRACE_S = 15 * 60L

    // ---- Formatting ----------------------------------------------------------------------------------------------

    private fun int(value: String): Int? = if (value.isNotEmpty() && value.all { it in '0'..'9' }) value.toIntOrNull() else null

    /** "8:15 AM". */
    fun clock(hour: Int, minute: Int): String {
        val h = ((hour % 24) + 24) % 24
        val twelve = if (h % 12 == 0) 12 else h % 12
        return "$twelve:${if (minute < 10) "0" else ""}$minute ${if (h < 12) "AM" else "PM"}"
    }

    fun clock(at: Instant, zone: ZoneId): String { val z = at.atZone(zone); return clock(z.hour, z.minute) }

    fun weekdayIndex(at: Instant, zone: ZoneId): Int = at.atZone(zone).dayOfWeek.value % 7

    /** "Wed, Sep 30" (+ ", 2025" when [year]). */
    fun dayDate(at: Instant, zone: ZoneId, year: Boolean = false): String {
        val z = at.atZone(zone)
        val base = "${shortDays[weekdayIndex(at, zone)]}, ${shortMonths[z.monthValue - 1]} ${z.dayOfMonth}"
        return if (year) "$base, ${z.year}" else base
    }

    /** "Sep 30" (+ ", 2025"). */
    fun monthDay(at: Instant, zone: ZoneId, year: Boolean = false): String {
        val z = at.atZone(zone)
        val base = "${shortMonths[z.monthValue - 1]} ${z.dayOfMonth}"
        return if (year) "$base, ${z.year}" else base
    }

    private fun sameYear(a: Instant, b: Instant, zone: ZoneId) = a.atZone(zone).year == b.atZone(zone).year

    /** Calendar days from [now] to [at] (0 today, -1 yesterday, 1 tomorrow). */
    fun daysFrom(at: Instant, now: Instant, zone: ZoneId): Int =
        ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), at.atZone(zone).toLocalDate()).toInt()

    private fun list(items: List<String>): String =
        if (items.size <= 1) items.joinToString("") else items.dropLast(1).joinToString(", ") + " and " + items.last()

    // ---- Schedules -----------------------------------------------------------------------------------------------

    private val weekendField = Regex("^(0,6|6,0|6,7|7,6|6-7)$")
    private val dayRange = Regex("""^(\d)-(\d)$""")
    private val stepField = Regex("""^\*/(\d+)$""")
    private val hourRangeField = Regex("""^(\d+)-(\d+)$""")

    private fun dayField(field: String): String? {
        if (field == "*") return ""
        if (field == "1-5") return "weekdays"
        if (weekendField.matches(field)) return "weekends"
        dayRange.matchEntire(field)?.let { m -> return "${shortDays[m.groupValues[1].toInt() % 7]}–${shortDays[m.groupValues[2].toInt() % 7]}" }
        val values = field.split(",").map { int(it) }
        if (values.any { it == null || it > 7 }) return null
        return if (values.size == 1) "every ${days[values[0]!! % 7]}" else list(values.map { shortDays[it!! % 7] })
    }

    /** "15 8 * * 1-5" → "Weekdays at 8:15 AM". Null for expressions it cannot say plainly. */
    fun describeCron(expr: String): String? {
        val parts = expr.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size != 5) return null
        val (minute, hour, dayOfMonth, month, dayOfWeek) = parts
        if (month != "*") return null
        val on = dayField(dayOfWeek) ?: return null
        val dom = if (dayOfMonth == "*") null else int(dayOfMonth)
        if (dayOfMonth != "*" && (dom == null || on.isNotEmpty())) return null
        val whenWords = if (dom != null) "monthly on day $dom" else on.ifEmpty { "every day" }
        val m = int(minute)
        val everyMinutes = stepField.matchEntire(minute)
        val everyHours = stepField.matchEntire(hour)
        val hourRange = hourRangeField.matchEntire(hour)
        val hours = hour.split(",").map { int(it) }
        if (m != null && hours.none { it == null }) {
            return whenWords.replaceFirstChar { it.uppercase() } + " at " + list(hours.map { clock(it!!, m) })
        }
        val window = hourRange?.let { ", ${clock(it.groupValues[1].toIntOrNull() ?: 0, 0)}–${clock(it.groupValues[2].toIntOrNull() ?: 0, 59)}" } ?: ""
        if (hour != "*" && hourRange == null && everyHours == null) return null
        val suffix = if (whenWords == "every day") "" else " ($whenWords)"
        if (everyMinutes != null) return "Every ${everyMinutes.groupValues[1]} minutes$window$suffix"
        if (minute == "*") return "Every minute$window$suffix"
        if (m == null) return null
        val mm = if (m < 10) "0$m" else "$m"
        if (everyHours != null) return "Every ${everyHours.groupValues[1]} hours at :$mm$suffix"
        return (if (m == 0) "Every hour, on the hour" else "Every hour at :$mm") + window + suffix
    }

    private val everyRx = Regex("""^every (\d+)\s*([mhd])$""", RegexOption.IGNORE_CASE)
    private val onceInRx = Regex("""^(?:once in )?(\d+)\s*([mhd])$""", RegexOption.IGNORE_CASE)
    private val isoLead = Regex("""^\d{4}-\d{2}-\d{2}T""")
    private val onceAtRx = Regex("""^once at (\d{4})-(\d{2})-(\d{2})[ T](\d{1,2}):(\d{2})$""", RegexOption.IGNORE_CASE)

    /** Any stored schedule ("every 30m", a cron line, a one-off time) in words, or null. */
    fun describeSchedule(schedule: String, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String? {
        val text = schedule.trim()
        everyRx.find(text)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: return@let
            val unit = m.groupValues[2].lowercase()
            val minutes = n * (if (unit == "h") 60 else if (unit == "d") 1440 else 1)
            if (minutes % 1440 == 0) return if (minutes == 1440) "Every day" else "Every ${minutes / 1440} days"
            if (minutes % 60 == 0) return if (minutes == 60) "Every hour" else "Every ${minutes / 60} hours"
            return "Every $minutes minutes"
        }
        onceInRx.find(text)?.let { m -> return "Once, ${m.groupValues[1]}${m.groupValues[2].lowercase()} after it was set" }
        if (isoLead.containsMatchIn(text)) PagesDate.parse(text, zone)?.let { return onceOn(it, now, zone) }
        onceAtRx.find(text)?.let { m ->
            val v = (1..5).map { m.groupValues[it].toIntOrNull() ?: -1 }
            if (v[1] < 1 || v[1] > 12 || v[3] >= 24 || v[4] >= 60) return null
            val local = runCatching { LocalDateTime.of(v[0], v[1], v[2], v[3], v[4]) }.getOrNull() ?: return null
            return onceOn(local.atZone(zone).toInstant(), now, zone)
        }
        return describeCron(text)
    }

    /** "Once on Wed, Sep 30 at 9:00 AM" (the year only when it is not this one). */
    fun onceOn(at: Instant, now: Instant, zone: ZoneId): String =
        "Once on ${dayDate(at, zone, year = !sameYear(at, now, zone))} at ${clock(at, zone)}"

    private val utcRx = Regex("^(Z|[+-]00:?00)$")
    private val offsetRx = Regex("""^([+-])(\d{2}):?(\d{2})$""")

    fun zoneLabel(offset: String): String {
        if (utcRx.matches(offset)) return "UTC"
        val g = offsetRx.matchEntire(offset)?.groupValues ?: return ""
        val hh = g[2].toIntOrNull() ?: return ""
        return "UTC${if (g[1] == "-") "−" else "+"}$hh${if (g[3] == "00") "" else ":" + g[3]}"
    }

    private val writtenTimeRx = Regex("""T(\d{2}):(\d{2})(?::\d{2}(?:\.\d+)?)?(Z|[+-]\d{2}:?\d{2})$""")

    /**
     * A cron line the scheduler runs in another time zone than the phone's, said in the phone's time where that is plain
     * (daily, or one weekday), else with the zone named. Null when they agree.
     */
    fun localCronSchedule(expr: String, nextRunAt: String?, zone: ZoneId = ZoneId.systemDefault()): String? {
        val parts = expr.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size != 5 || parts[2] != "*" || parts[3] != "*") return null
        val written = writtenTimeRx.find(nextRunAt ?: "")?.groupValues ?: return null
        val minute = int(parts[0]) ?: return null
        val hour = int(parts[1]) ?: return null
        val next = PagesDate.parse(nextRunAt, zone) ?: return null
        if (written[1].toIntOrNull() != hour || written[2].toIntOrNull() != minute) return null
        val local = next.atZone(zone)
        if (local.hour == hour && local.minute == minute) return null
        val time = clock(local.hour, local.minute)
        if (parts[4] == "*") return "Every day at $time"
        if (int(parts[4]) != null) return "Every ${days[weekdayIndex(next, zone)]} at $time"
        val said = describeCron(expr) ?: return null
        return "$said ${zoneLabel(written[3])}".trim()
    }

    /** A job's schedule in words, in the phone's time. */
    fun jobScheduleWords(
        expr: String, display: String, runAt: String, nextRunAt: String?, known: String = "",
        now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        localCronSchedule(expr, nextRunAt, zone)?.let { return it }
        if (runAt.isNotEmpty()) describeSchedule(runAt, now, zone)?.let { return it }
        if (known.isNotEmpty()) return known
        return describeSchedule(expr, now, zone) ?: describeSchedule(display, now, zone) ?: display
    }

    fun scheduleExpr(job: CronJob): String = job.schedule?.expr.nonEmpty() ?: job.scheduleDisplay.nonEmpty() ?: ""

    fun scheduleDisplay(job: CronJob): String =
        job.scheduleDisplay.nonEmpty() ?: job.schedule?.display.nonEmpty() ?: job.schedule?.expr.nonEmpty() ?: "—"

    fun scheduleWords(job: CronJob, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String =
        jobScheduleWords(scheduleExpr(job), scheduleDisplay(job), job.schedule?.runAt ?: "", job.nextRunAt, now = now, zone = zone)

    private fun String?.nonEmpty(): String? = this?.takeIf { it.isNotEmpty() }

    // ---- Next run ------------------------------------------------------------------------------------------------

    private val writtenOffsetRx = Regex("""(Z|([+-])(\d{2}):?(\d{2}))$""")

    /** Minutes east of UTC written at the end of an ISO time; null when it names none. */
    fun writtenOffset(iso: String?): Int? {
        val g = writtenOffsetRx.find(iso ?: "")?.groupValues ?: return null
        if (g[1] == "Z") return 0
        return (if (g[2] == "-") -1 else 1) * ((g[3].toIntOrNull() ?: 0) * 60 + (g[4].toIntOrNull() ?: 0))
    }

    private val cronPartRx = Regex("""^(\*|(\d+)(?:-(\d+))?)(?:/(\d+))?$""")

    private fun cronField(text: String, lo: Int, hi: Int): Set<Int>? {
        val allowed = HashSet<Int>()
        for (part in text.split(",")) {
            val m = cronPartRx.matchEntire(part)?.groups ?: return null
            val step = m[4]?.value?.toIntOrNull() ?: 1
            val star = m[1]?.value == "*"
            val from = if (star) lo else m[2]?.value?.toIntOrNull() ?: -1
            val to = if (star) hi else if (m[3] != null) m[3]!!.value.toIntOrNull() ?: -1 else if (m[4] != null) hi else from
            if (step == 0 || from < lo || to > hi || from > to) return null
            var v = from
            while (v <= to) { allowed.add(v); v += step }
        }
        return allowed
    }

    /**
     * The first time after [after] a five-field cron line fires, on the wall clock [offset] minutes east of UTC (the
     * gateway's zone), or [zone] when null. Null for a line it cannot read or that never fires in a year.
     */
    fun nextCronFire(expr: String, after: Instant, offset: Int? = null, zone: ZoneId = ZoneId.systemDefault()): Instant? {
        val parts = expr.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size != 5) return null
        val minute = cronField(parts[0], 0, 59) ?: return null
        val hour = cronField(parts[1], 0, 23) ?: return null
        val dom = cronField(parts[2], 1, 31) ?: return null
        val month = cronField(parts[3], 1, 12) ?: return null
        val dow = cronField(parts[4], 0, 7) ?: return null
        val weekday = { day: Int -> day in dow || (day == 0 && 7 in dow) }
        val either = parts[2] != "*" && parts[4] != "*"
        val z: ZoneId = offset?.let { ZoneOffset.ofTotalSeconds(it * 60) } ?: zone
        val hours = (0 until 24).filter { it in hour }
        val minutes = (0 until 60).filter { it in minute }
        val base: LocalDate = after.atZone(z).toLocalDate()
        for (dayIndex in 0..366) {
            val day = base.plusDays(dayIndex.toLong())
            val wd = day.dayOfWeek.value % 7
            val matches = day.monthValue in month &&
                (if (either) (day.dayOfMonth in dom || weekday(wd)) else (day.dayOfMonth in dom && weekday(wd)))
            if (!matches) continue
            for (h in hours) for (mi in minutes) {
                val at = ZonedDateTime.of(day, LocalTime.of(h, mi), z).toInstant()
                if (at.isAfter(after)) return at
            }
        }
        return null
    }

    /**
     * Whether the gateway's next run is later than the schedule's own next time by more than an hour, on every offset
     * a daylight-saving change could have left.
     */
    fun skippedRuns(expr: String, now: Instant, next: Instant, offset: Int?, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val offsets: List<Int?> = offset?.let { listOf(it, it - 60, it + 60) } ?: listOf(null)
        return offsets.all { o ->
            val due = nextCronFire(expr, now, o, zone) ?: return@all false
            ChronoUnit.SECONDS.between(due, next) > 3600
        }
    }

    private fun jobDay(at: Instant, now: Instant, zone: ZoneId): String {
        val d = daysFrom(at, now, zone)
        return when {
            d == 0 -> "Today"
            d == 1 -> "Tomorrow"
            d in 2..6 -> days[weekdayIndex(at, zone)]
            else -> dayDate(at, zone)
        }
    }

    private val timeWordRx = Regex("""\b\d{1,2}:\d{2}\s?[AP]M\b""")
    private val onceLead = Regex("""^Once\b""")

    /**
     * What a job row says after its schedule: "", "Due now", "Overdue", "Next in 12 min", "Next tomorrow",
     * "Next Sun 6:00 PM", "Skipped until Mon, Oct 5".
     */
    fun jobNextWords(
        state: String, schedule: CronSchedule?, nextRunAt: String?, scheduleWords: String,
        now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        if (state in setOf("paused", "completed", "disabled") || schedule?.kind == "once" || onceLead.containsMatchIn(scheduleWords)) return ""
        val next = PagesDate.parse(nextRunAt, zone) ?: return ""
        val lateS = ChronoUnit.MILLIS.between(next, now) / 1000.0
        if (lateS > OVERDUE_GRACE_S) return "Overdue"
        if (lateS >= 0) return "Due now"
        val times = timeWordRx.findAll(scheduleWords).map { it.value }.toList()
        val day = jobDay(next, now, zone)
        val time = clock(next, zone)
        val whenWords = when {
            times.size == 1 && times[0] == time -> day
            day == "Today" -> time
            else -> {
                val lead = if (daysFrom(next, now, zone) >= 7) "$day," else if (day == "Tomorrow") day else shortDays[weekdayIndex(next, zone)]
                "$lead $time"
            }
        }
        val kind = schedule?.kind
        val expr = if (kind == "cron" || (kind == null && !schedule?.expr.isNullOrEmpty())) schedule?.expr else null
        if (!expr.isNullOrEmpty() && skippedRuns(expr, now, next, writtenOffset(nextRunAt), zone)) return "Skipped until $whenWords"
        val ahead = -lateS
        if (ahead < 3600) return "Next in ${maxOf(1, (ahead / 60).roundToInt())} min"
        return "Next " + if (whenWords.startsWith("Today") || whenWords.startsWith("Tomorrow")) whenWords.replaceFirstChar { it.lowercase() } else whenWords
    }

    // ---- Relative times ------------------------------------------------------------------------------------------

    /**
     * "Today at 9:05 AM", "Yesterday at…", "Tomorrow at…", "Wed at 6:01 AM" within a week either side, else
     * "Sep 12 at 4:07 PM" ("Dec 31, 2025 at 11:00 PM" in another year). "" for no time.
     */
    fun relativeDateTime(at: Instant?, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        at ?: return ""
        val time = clock(at, zone)
        val d = daysFrom(at, now, zone)
        return when {
            d == 0 -> "Today at $time"
            d == -1 -> "Yesterday at $time"
            d == 1 -> "Tomorrow at $time"
            abs(d) < 7 -> "${shortDays[weekdayIndex(at, zone)]} at $time"
            else -> "${monthDay(at, zone, year = !sameYear(at, now, zone))} at $time"
        }
    }

    fun relativeDateTime(iso: String?, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String =
        relativeDateTime(PagesDate.parse(iso, zone), now, zone)

    // ---- Runs ----------------------------------------------------------------------------------------------------

    private val injected = Regex("""^\s*\[(?:IMPORTANT|SYSTEM|NOTE|CONTEXT|SCHEDULED|CRON)\b[^\]]*(?:\]|$)\s*""", RegexOption.IGNORE_CASE)

    fun runPreview(text: String?): String {
        var value = (text ?: "").trim()
        var previous = ""
        while (previous != value) {
            previous = value
            value = injected.replaceFirst(value, "").trim()
        }
        return value
    }

    private val autoRunTitle = Regex(""" · (?:[A-Z][a-z]{2,8},? )?[A-Z][a-z]{2} \d{1,2}(?:, \d{4})?,? \d{1,2}:\d{2}(?:\s?[AP]M)?$""")
    private val statusLead = Regex("""^([A-Z][A-Z ]+) · ([\s\S]*)$""")
    private val failedHeader = Regex("""^# [^\n]*\(FAILED\)""")
    private val exceptionLead = Regex("""^[A-Za-z_][\w.]*(?:Error|Exception):\s*""")

    data class RunLabel(val title: String, val detail: String)

    /** A run's title ("Fri, Oct 3, 1:00 PM") and detail ("4 messages · Weekly review sent", "Running", "Failed · …"). */
    fun cronRunLabel(run: CronRun, zone: ZoneId = ZoneId.systemDefault()): RunLabel {
        val seconds = run.startedAt ?: run.lastActive
        val title = if (seconds != null) {
            val at = Instant.ofEpochMilli((seconds * 1000).toLong())
            "${dayDate(at, zone)}, ${clock(at, zone)}"
        } else "Scheduled run"
        if (run.source == "cron_output") {
            val raw = run.title ?: ""
            var status: String
            var rest = ""
            val m = statusLead.find(raw)
            if (m != null) {
                status = m.groupValues[1]; rest = m.groupValues[2]
            } else {
                status = if (failedHeader.containsMatchIn(raw)) "FAILED" else "COMPLETED"
            }
            val reason = if (status == "FAILED" && rest.isNotEmpty() && !rest.startsWith("#")) exceptionLead.replaceFirst(rest, "") else ""
            if (status.isNotEmpty()) status = status.take(1) + status.drop(1).lowercase()
            return RunLabel(title, listOf(status, reason).filter { it.isNotEmpty() }.joinToString(" · "))
        }
        val said = listOf(run.title, run.preview).map(::runPreview).firstOrNull { it.isNotEmpty() && !autoRunTitle.containsMatchIn(it) } ?: ""
        val count = run.messageCount ?: 0
        val status = if (run.isActive) "Running" else if (count > 0) "$count ${if (count == 1) "message" else "messages"}" else ""
        return RunLabel(title, listOf(status, said).filter { it.isNotEmpty() }.joinToString(" · "))
    }

    // ---- Delivery ------------------------------------------------------------------------------------------------

    val platformNames = mapOf(
        "telegram" to "Telegram", "discord" to "Discord", "slack" to "Slack", "email" to "Email", "whatsapp" to "WhatsApp",
        "signal" to "Signal", "matrix" to "Matrix", "sms" to "SMS", "homeassistant" to "Home Assistant", "mattermost" to "Mattermost",
        "imessage" to "iMessage", "webhook" to "Webhook", "groupme" to "GroupMe", "bluebubbles" to "BlueBubbles",
        "dingtalk" to "DingTalk", "wecom" to "WeCom", "wechat" to "WeChat", "qq" to "QQ", "line" to "LINE",
    )

    /** "my_bridge" → "My Bridge"; "Url" → "URL", "Id" → "ID". */
    fun titleCase(key: String): String {
        val spaced = key.replace(Regex("[_-]+"), " ")
        val out = StringBuilder()
        var previousIsWord = false
        for (ch in spaced) {
            val isWord = ch.isLetterOrDigit() || ch == '_'
            out.append(if (!previousIsWord && isWord) ch.uppercaseChar() else ch)
            previousIsWord = isWord
        }
        return out.toString().replace(Regex("\\bUrl\\b"), "URL").replace(Regex("\\bId\\b"), "ID")
    }

    fun platformName(id: String, labels: Map<String, String> = emptyMap()): String = labels[id] ?: platformNames[id] ?: titleCase(id)

    fun known(value: String?): String { val t = (value ?: "").trim(); return if (t == "None") "" else t }

    private val numericChat = Regex("^-?\\d+$")
    private val groupChat = Regex("^-100\\d+$")

    private fun unnamedChat(chat: String, full: Boolean): String {
        if (!numericChat.matches(chat)) return chat
        val kind = if (groupChat.matches(chat)) "group" else "chat"
        val shown = if (full || chat.length <= 4) chat.replaceFirst(Regex("^-100(?=\\d)"), "") else "…" + chat.takeLast(4)
        return "$kind $shown"
    }

    fun humanDeliverTarget(
        target: String, origin: CronOrigin? = null, labels: Map<String, String> = emptyMap(),
        full: Boolean = false, names: Map<String, String> = emptyMap(),
    ): String {
        val value = target.trim()
        if (value.isEmpty()) return ""
        if (value == "origin") {
            val platform = known(origin?.platform); val chat = known(origin?.chatName)
            return listOf("Where it was created", if (platform.isEmpty()) "" else platformName(platform, labels), chat)
                .filter { it.isNotEmpty() }.joinToString(" · ")
        }
        if (value == "local") return labels["local"] ?: "Keep in Hermes (no message)"
        if (value == "inbox") return labels["inbox"] ?: "Inbox"
        val pieces = value.split(":")
        val platform = pieces[0]
        val chat = pieces.getOrElse(1) { "" }
        val thread = pieces.getOrElse(2) { "" }
        if (chat.isEmpty()) return platformName(platform, labels)
        val sameChat = known(origin?.platform) == platform && known(origin?.chatId) == chat
        val named = names["$platform:$chat"] ?: ""
        val name = if (sameChat && known(origin?.chatName).isNotEmpty()) known(origin?.chatName)
        else named.ifEmpty { unnamedChat(chat, full) }
        return "${platformName(platform, labels)} · $name${if (thread.isEmpty()) "" else " (topic $thread)"}"
    }

    fun humanDeliver(
        deliver: String, origin: CronOrigin? = null, labels: Map<String, String> = emptyMap(), names: Map<String, String> = emptyMap(),
    ): String {
        var targets = deliver.split(",").filter { it.isNotBlank() }
        // `local` beside another place says nothing more: every result is kept in Run History anyway.
        if (targets.any { it.trim() != "local" }) targets = targets.filter { it.trim() != "local" }
        val short = targets.map { humanDeliverTarget(it, origin, labels, false, names) }
        val said = short.mapIndexed { index, label ->
            if (short.indexOf(label) != short.lastIndexOf(label)) humanDeliverTarget(targets[index], origin, labels, true, names) else label
        }
        val joined = said.joinToString(" + ")
        return joined.ifEmpty { humanDeliverTarget("local", origin, labels) }
    }

    /** Chat names the jobs' origins know, by "platform:chat id". */
    fun knownChatNames(jobs: List<CronJob>): Map<String, String> {
        val names = LinkedHashMap<String, String>()
        for (job in jobs) {
            val platform = known(job.origin?.platform); val chat = known(job.origin?.chatId); val name = known(job.origin?.chatName)
            if (platform.isNotEmpty() && chat.isNotEmpty() && name.isNotEmpty()) names.putIfAbsent("$platform:$chat", name)
        }
        return names
    }

    private val trailingProfile = Regex("""\(([a-z0-9][a-z0-9_-]*)\)$""", RegexOption.IGNORE_CASE)

    /** "Bot Chat (maple-revenue-operator)" → "Bot Chat (Maple Revenue Operator)". */
    fun readableTargetName(name: String, profiles: Map<String, String> = emptyMap()): String {
        val m = trailingProfile.find(name) ?: return name
        val id = m.groupValues[1]
        val shown = if (id == "default") "Hermes" else profiles[id]
            ?: if (Regex("[-_]").containsMatchIn(id) || Regex("^[a-z]").containsMatchIn(id)) titleCase(id) else id
        return name.substring(0, m.range.first) + "($shown)"
    }

    data class RunCopy(val title: String, val description: String)

    /** The question Run Now asks. `title` is "Run “name” now?"; alerts use [runAlertTitle]. */
    fun runNowCopy(
        name: String, deliver: String, origin: CronOrigin? = null, labels: Map<String, String> = emptyMap(), names: Map<String, String> = emptyMap(),
    ): RunCopy {
        val targets = deliver.split(",").map { it.trim() }.filter { it.isNotEmpty() && it != "local" }
        val places = targets.map { target ->
            if (target == "origin") {
                val platform = known(origin?.platform); val chat = known(origin?.chatName)
                if (chat.isNotEmpty() && platform.isNotEmpty()) "$chat on ${platformName(platform, labels)}"
                else if (platform.isEmpty()) "the chat it came from" else "the ${platformName(platform, labels)} chat it came from"
            } else {
                val said = humanDeliverTarget(target, origin, labels, false, names).split(" · ")
                if (said.size > 1) "${said[1]} on ${said[0]}" else said[0]
            }
        }
        val said = if (places.size > 1) places.dropLast(1).joinToString(", ") + " and " + places.last() else places.firstOrNull() ?: ""
        val lead = if (said.isEmpty()) "Its result is kept in its Run History." else "It delivers to $said."
        return RunCopy("Run “$name” now?", "$lead Its schedule does not change.")
    }

    /** "Run “Weekly review” now?" → "Run “Weekly review” Now?" (alert titles are Title Case). */
    fun runAlertTitle(title: String): String = title.replace(Regex(" now\\?$"), " Now?")

    // ---- Titles --------------------------------------------------------------------------------------------------

    private val slugName = Regex("^[a-z0-9]+(?:[-_][a-z0-9]+)+$")
    private val acronyms = setOf("ai", "api", "ap", "ci", "cpu", "crm", "csv", "dm", "dns", "gpu", "http", "id", "ios", "json", "kpi", "llm",
        "mcp", "os", "pdf", "pr", "qa", "rss", "seo", "sms", "sql", "ssh", "tts", "ui", "url", "ux")
    private val iosWords = mapOf("ios" to "iOS", "macos" to "macOS", "iphone" to "iPhone", "ipad" to "iPad")
    private val wordRx = Regex("[A-Za-z][A-Za-z0-9]*")

    /** How other names spell a word ("GBrain", "NHB"), from titles that are already words. */
    fun knownWordCasing(titles: Iterable<String>): Map<String, String> {
        val casing = HashMap<String, String>()
        for (title in titles) {
            if (slugName.matches(title)) continue
            for (m in wordRx.findAll(title)) {
                val w = m.value
                val rest = w.drop(1)
                if (rest.any { it.isUpperCase() } || (w.length > 1 && w == w.uppercase())) casing[w.lowercase()] = w
            }
        }
        return casing
    }

    /** A slug-like job name as words; any other name unchanged. */
    fun humanJobTitle(name: String, casing: Map<String, String> = emptyMap()): String {
        val text = name.trim()
        if (!slugName.matches(text)) return name
        return text.split('-', '_').filter { it.isNotEmpty() }.mapIndexed { index, word ->
            iosWords[word] ?: casing[word] ?: (if (word in acronyms) word.uppercase() else null)
                ?: if (index == 0) word.replaceFirstChar { it.uppercase() } else word
        }.joinToString(" ")
    }

    /** Effective state: explicit state wins; else from `enabled`. A scheduled job whose run is out is running. */
    fun jobState(job: CronJob): String {
        val stored = (job.state ?: "").trim()
        val state = stored.ifEmpty { if (job.enabled == false) "disabled" else "scheduled" }
        if ((state == "scheduled" || state == "enabled") && runIsOut(job)) return "running"
        return state
    }

    /** The latest run attempt is claimed or running, and the job has not been marked run since it was claimed. */
    fun runIsOut(job: CronJob): Boolean {
        val status = (job.latestRunStatus ?: "").trim().lowercase()
        if (status != "claimed" && status != "running") return false
        val last = PagesDate.parse(job.lastRunAt) ?: return true
        val claimed = PagesDate.parse(job.latestRunClaimedAt) ?: return true
        return last.isBefore(claimed)
    }

    fun isRunning(job: CronJob): Boolean = jobState(job) == "running" || runIsOut(job)

    /** name → first 60 of prompt → first 60 of script → id. */
    fun jobTitle(job: CronJob): String {
        fun clip(v: String) = if (v.length > 60) v.take(60) + "…" else v
        val name = (job.name ?: "").trim(); val prompt = (job.prompt ?: "").trim(); val script = (job.script ?: "").trim()
        return when {
            name.isNotEmpty() -> name
            prompt.isNotEmpty() -> clip(prompt)
            script.isNotEmpty() -> clip(script)
            else -> job.id.ifEmpty { "Cron job" }
        }
    }

    /** Seconds the stored next run sits past the grace, or null. */
    fun nextRunOverdue(job: CronJob, now: Instant = Instant.now()): Long? {
        if (jobState(job) in setOf("paused", "completed", "disabled")) return null
        val next = PagesDate.parse(job.nextRunAt) ?: return null
        val overdue = ChronoUnit.SECONDS.between(next, now)
        return if (overdue > OVERDUE_GRACE_S) overdue else null
    }

    fun jobIsScriptOnly(job: CronJob): Boolean = job.noAgent && (job.script ?: "").isNotBlank()

    fun jobDescription(job: CronJob): String = job.prompt?.takeIf { it.isNotEmpty() } ?: job.script ?: ""

    private val errorPrefix = Regex("""^(?:[A-Za-z_][\w.]*(?:Error|Exception)|Exception):\s*""")
    private val noModel = Regex("has no model configured", RegexOption.IGNORE_CASE)
    private val errorMarker = Regex("""^\[[a-z_]+(?::[a-z_]+)?\]\s*""")
    private val errorEmoji = Regex("^(?:⚠️?|🛑|❌|🚫)\\s*")

    /** The first plain sentence of a scheduler error ("RuntimeError: …" → "…"). */
    fun lastErrorSummary(lastError: String?): String {
        var text = (lastError ?: "").trim()
        var previous = ""
        while (previous != text) {
            previous = text
            text = errorPrefix.replaceFirst(errorEmoji.replaceFirst(errorMarker.replaceFirst(text, ""), ""), "").trimStart()
        }
        if (noModel.containsMatchIn(text)) return "No model is set for this job. Choose one in Edit Job."
        val end = Regex("""\. |\n""").find(text)?.range?.first ?: -1
        val sentence = (if (end == -1) text else text.substring(0, end + 1)).trim()
        return if (sentence.length > 200) sentence.take(199).trim() + "…" else sentence
    }

    private val failedStatus = Regex("^(error|failed|fail)$", RegexOption.IGNORE_CASE)

    /** A scheduled job whose last run failed. */
    fun lastRunFailed(job: CronJob): Boolean {
        val state = (job.state ?: "").trim().ifEmpty { "scheduled" }
        if (state != "scheduled" && state != "enabled") return false
        return hasFailedResult(job)
    }

    fun hasFailedResult(job: CronJob): Boolean = failedStatus.matches(job.lastStatus ?: "") || !job.lastError.isNullOrEmpty()

    /** "Last ran today at 9:05 AM · OK". */
    fun lastRunNote(job: CronJob, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String? {
        val at = PagesDate.parse(job.lastRunAt, zone) ?: return null
        var w = relativeDateTime(at, now, zone)
        if (w.startsWith("Today") || w.startsWith("Yesterday")) w = w.replaceFirstChar { it.lowercase() }
        return "Last ran $w · ${if (hasFailedResult(job)) "Failed" else "OK"}"
    }

    // ---- Sections ------------------------------------------------------------------------------------------------

    enum class Section(val title: String) {
        NEEDS_ATTENTION("Needs Attention"), RUNNING("Running"), SCHEDULED("Scheduled"), PAUSED("Paused"), COMPLETED("Completed")
    }

    /** Explicit inactive states win over stale next dates and errors from older runs. */
    fun jobSection(state: String, overdue: Long?, failed: Boolean): Section = when {
        state == "completed" -> Section.COMPLETED
        state == "paused" || state == "disabled" -> Section.PAUSED
        state == "running" -> Section.RUNNING
        state == "error" || failed || overdue != null -> Section.NEEDS_ATTENTION
        else -> Section.SCHEDULED
    }

    fun section(job: CronJob, now: Instant = Instant.now()): Section {
        val state = jobState(job)
        val failed = (state == "scheduled" || state == "enabled") && hasFailedResult(job)
        return jobSection(state, nextRunOverdue(job, now), failed)
    }

    /**
     * The row's subtitle: schedule words, then " · " and the next-run words when there are any. A running job drops the
     * next-run words; so does an overdue one (its lead says so). The dot keeps to the schedule with a no-break space.
     */
    fun rowSubtitle(job: CronJob, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault(), running: Boolean = false): String {
        val schedule = scheduleWords(job, now, zone)
        if (running || jobState(job) == "running") return schedule
        val next = jobNextWords(jobState(job), job.schedule, job.nextRunAt, schedule, now, zone)
        if (next == "Overdue" && !lastRunFailed(job)) return schedule
        return if (next.isEmpty()) schedule else "$schedule · $next"
    }

    /** The row's coloured lead before its subtitle. */
    enum class RowLead(val text: String) { NONE(""), RUNNING("Running · "), FAILED("Last run failed · "), OVERDUE("Overdue · "), PAUSED("Paused · ") }

    fun rowLead(job: CronJob, now: Instant = Instant.now(), running: Boolean = false): RowLead {
        val state = jobState(job)
        return when {
            running || isRunning(job) -> RowLead.RUNNING
            lastRunFailed(job) -> RowLead.FAILED
            state != "error" && nextRunOverdue(job, now) != null -> RowLead.OVERDUE
            isPaused(job) -> RowLead.PAUSED
            else -> RowLead.NONE
        }
    }

    /** The detail's status line: "Scheduled", "Running", "Paused", "Completed", "Off", "Overdue" or "Last run failed". */
    fun statusWord(job: CronJob, now: Instant = Instant.now()): String {
        if (isRunning(job)) return "Running"
        if (lastRunFailed(job)) return "Last run failed"
        if (jobState(job) != "error" && nextRunOverdue(job, now) != null) return "Overdue"
        return when (jobState(job)) {
            "paused" -> "Paused"
            "completed" -> "Completed"
            "disabled" -> "Off"
            "error" -> "Last run failed"
            else -> "Scheduled"
        }
    }

    fun isPaused(job: CronJob): Boolean = jobState(job).let { it == "paused" || it == "disabled" } || job.enabled == false
}
