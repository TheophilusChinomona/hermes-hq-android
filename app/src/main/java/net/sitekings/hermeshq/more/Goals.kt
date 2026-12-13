package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import net.sitekings.hermeshq.net.asObj
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Goals (upstream `HermesKit/Pages/Goals/GoalModel.swift`, hermes-hq-push 0.9.65/0.9.66): a finish line, an optional
 * date, a one-line why, a number, milestones and ordinary tasks under them, and (0.9.66) a lead bot and helpers. Read
 * leniently as a task is: an unknown status or colour, or a missing field, never loses the goal.
 */
enum class GoalState(val wire: String) {
    ACTIVE("active"), PAUSED("paused"), ACHIEVED("achieved"), LET_GO("let_go");

    companion object { fun of(raw: String?) = entries.firstOrNull { it.wire == raw } ?: ACTIVE }
}

/** Who reads the goal's number: you (null bot), or one bot and what it reads ("TestFlight"). */
data class GoalSource(val bot: String? = null, val what: String = "") {
    fun json(): JsonElement = if (bot == null) JsonPrimitive("you") else JsonObject(mapOf("bot" to JsonPrimitive(bot), "what" to JsonPrimitive(what)))

    companion object {
        fun from(e: JsonElement?): GoalSource {
            val o = e.asObj() ?: return GoalSource()
            val bot = o.gs("bot")?.ifEmpty { null } ?: return GoalSource()
            return GoalSource(bot, o.gs("what") ?: "")
        }
    }
}

data class GoalReading(val at: String?, val value: Double)

/** The goal's number: "340 of 1,000 testers". A target below the start counts down ("185, down to 170 lbs"). */
data class GoalMeasure(
    val unit: String = "", val start: Double = 0.0, val target: Double, val now: Double = start, val at: String? = null,
    val source: GoalSource = GoalSource(), val checkedAt: String? = null, val history: List<GoalReading> = emptyList(),
) {
    val countsDown: Boolean get() = target < start

    companion object {
        fun from(e: JsonElement?): GoalMeasure? {
            val o = e.asObj() ?: return null
            val start = o.gd("start") ?: 0.0
            return GoalMeasure(
                o.gs("unit") ?: "", start, o.gd("target") ?: 0.0, o.gd("now") ?: start, o.gs("at")?.ifEmpty { null },
                GoalSource.from(o["source"]), o.gs("checked_at")?.ifEmpty { null },
                (o["history"] as? JsonArray)?.mapNotNull { h -> h.asObj()?.let { r -> r.gd("value")?.let { GoalReading(r.gs("at"), it) } } } ?: emptyList(),
            )
        }
    }
}

/** One milestone, in the goal's order. */
data class GoalMilestone(val id: String, val title: String, val due: String? = null, val done: Boolean = false, val doneAt: String? = null) {
    companion object {
        fun from(e: JsonElement?): GoalMilestone? {
            val o = e.asObj() ?: return null
            val id = o.gs("id")?.ifEmpty { null } ?: return null
            return GoalMilestone(id, o.gs("title") ?: "", o.gs("due")?.ifEmpty { null }, o.gb("done") ?: false, o.gs("done_at")?.ifEmpty { null })
        }
    }
}

/** The weekly check-in's slot: a weekday (0 = Monday) and a time ("08:00"), in the gateway's own time. */
data class GoalReview(val day: Int = 0, val time: String = "08:00") {
    fun json(): JsonElement = JsonObject(mapOf("day" to JsonPrimitive(day), "time" to JsonPrimitive(time)))

    companion object {
        fun from(e: JsonElement?): GoalReview? {
            val o = e.asObj() ?: return null
            val day = o.gi("day") ?: return null
            val time = o.gs("time") ?: return null
            return if (day in 0..6 && Regex("\\d{1,2}:\\d{2}").matches(time)) GoalReview(day, time) else null
        }
    }
}

/** The lead's "where it stands": its words and what is next. */
data class GoalStands(val by: String, val at: String?, val text: String, val next: String) {
    companion object {
        fun from(e: JsonElement?): GoalStands? {
            val o = e.asObj() ?: return null
            return GoalStands(o.gs("by") ?: "default", o.gs("at"), o.gs("text") ?: "", o.gs("next") ?: "")
        }
    }
}

/** The lead says a milestone (its id), or the goal ("goal"), looks done. Answered Mark Done or Not Yet. */
data class GoalDoneOffer(val what: String, val by: String, val text: String, val at: String? = null, val kept: Boolean = false) {
    companion object {
        fun from(e: JsonElement?): GoalDoneOffer? {
            val o = e.asObj() ?: return null
            return GoalDoneOffer(o.gs("what") ?: return null, o.gs("by") ?: "default", o.gs("text") ?: "", o.gs("at"), o.gb("kept") ?: false)
        }
    }
}

/** A chat a task or goal keeps (`{profile, session_id}`); an empty one reads as none. */
data class TodoChat(val profile: String, val sessionId: String) {
    fun json(): JsonElement = JsonObject(mapOf("profile" to JsonPrimitive(profile), "session_id" to JsonPrimitive(sessionId)))

    companion object {
        fun from(e: JsonElement?): TodoChat? {
            val o = e.asObj() ?: return null
            val p = o.gs("profile")?.ifEmpty { null } ?: return null
            val s = o.gs("session_id")?.ifEmpty { null } ?: return null
            return TodoChat(p, s)
        }
    }
}

/** One goal, as the routes send it (upstream `Goal`). */
data class Goal(
    val id: String,
    val rev: Int = 1,
    val title: String,
    val why: String = "",
    /** As sent ("active" | "paused" | "achieved" | "let_go"); [state] reads it. */
    val status: String = "active",
    val statusAt: String? = null,
    val color: String? = "blue",
    val due: String? = null,
    val position: Double = 0.0,
    val measure: GoalMeasure? = null,
    val milestones: List<GoalMilestone> = emptyList(),
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val lead: String? = null,
    val helpers: List<String> = emptyList(),
    /** "ask" (the default) or "auto". */
    val adds: String = "ask",
    val review: GoalReview? = null,
    val knownToAll: Boolean = true,
    val stands: GoalStands? = null,
    val chat: TodoChat? = null,
    val keptAt: String? = null,
    val offer: GoalDoneOffer? = null,
) {
    val state: GoalState get() = GoalState.of(status)
    val isActive: Boolean get() = state == GoalState.ACTIVE
    /** Its colour name (an unknown or missing one is blue). */
    val tint: String get() = color?.takeIf { it in GoalViews.COLORS } ?: "blue"
    val order: Double get() = if (position != 0.0) position else (TodoDates.moment(createdAt)?.epochSecond?.toDouble() ?: 0.0)
    fun milestone(id: String?): GoalMilestone? = id?.let { m -> milestones.firstOrNull { it.id == m } }
    /** The lead first, then the helpers. */
    val team: List<String> get() = listOfNotNull(lead) + helpers.filter { it != lead }

    companion object {
        fun from(e: JsonElement?): Goal? {
            val o = e.asObj() ?: return null
            val id = o.gs("id")?.ifEmpty { null } ?: return null
            val lead = o.gs("lead")?.ifEmpty { null }
            return Goal(
                id = id, rev = o.gi("rev") ?: 0, title = o.gs("title") ?: "", why = o.gs("why") ?: "", status = o.gs("status") ?: "active",
                statusAt = o.gs("status_at")?.ifEmpty { null }, color = o.gs("color")?.ifEmpty { null }, due = o.gs("due")?.ifEmpty { null },
                position = o.gd("position") ?: 0.0, measure = GoalMeasure.from(o["measure"]),
                milestones = (o["milestones"] as? JsonArray)?.mapNotNull(GoalMilestone::from) ?: emptyList(),
                createdAt = o.gs("created_at"), updatedAt = o.gs("updated_at"), lead = lead,
                helpers = (o["helpers"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                    ?.filter { it.isNotEmpty() && it != lead } ?: emptyList(),
                adds = if (o.gs("adds") == "auto") "auto" else "ask", review = GoalReview.from(o["review"]),
                knownToAll = o.gb("known_to_all") ?: true, stands = GoalStands.from(o["stands"]), chat = TodoChat.from(o["chat"]),
                keptAt = o.gs("kept_at")?.ifEmpty { null }, offer = GoalDoneOffer.from(o["offer"]),
            )
        }
    }
}

/** How a goal is doing against an even pace to its date. */
sealed class GoalPace {
    data object OnPace : GoalPace()
    data object Ahead : GoalPace()
    data class Behind(val days: Int) : GoalPace()
    data class Late(val days: Int) : GoalPace()

    val words: String get() = when (this) {
        OnPace -> "on pace"
        Ahead -> "ahead"
        is Behind -> when {
            days < 7 -> if (days == 1) "1 day behind" else "$days days behind"
            days < 14 -> "a week behind"
            else -> "${days / 7} weeks behind"
        }
        is Late -> if (days == 1) "1 day late" else "$days days late"
    }

    /** "good" (on pace, ahead), "behind", "late". */
    val tone: String get() = when (this) { OnPace, Ahead -> "good"; is Behind -> "behind"; is Late -> "late" }
}

data class GoalGroups(val active: List<Goal>, val someday: List<Goal>, val achieved: List<Goal>, val letGo: List<Goal>) {
    val isEmpty: Boolean get() = active.isEmpty() && someday.isEmpty() && achieved.isEmpty() && letGo.isEmpty()
}

/** Rule 5's offers, one at a time (a milestone first). */
sealed class GoalOffer {
    data class Milestone(val milestone: GoalMilestone) : GoalOffer()
    data object Achieved : GoalOffer()

    val text: String get() = when (this) {
        is Milestone -> "That was the last task in ${milestone.title}. Mark it done?"
        Achieved -> "Every milestone is done. Mark this goal achieved?"
    }
    val yes: String get() = if (this is Milestone) "Mark Done" else "Mark Achieved"
    fun key(goal: Goal): String = if (this is Milestone) "milestone:" + milestone.id else "goal:" + goal.id
}

/** Upstream `GoalViews`: the rules behind every goal screen. */
object GoalViews {
    val COLORS = listOf("blue", "green", "orange", "red", "purple", "pink", "teal", "yellow", "gray")
    const val EMPTY_TEXT = "A goal is something you want to finish: a number to reach, a date, or a few milestones.\nPut tasks under it, and the ring shows how far you’ve come."

    fun tasks(goal: Goal, all: List<TodoTask>): List<TodoTask> =
        all.filter { it.goal == goal.id }.sortedWith(compareBy<TodoTask>({ it.order }, { it.id }))

    fun tasks(goal: Goal, milestone: String, all: List<TodoTask>) = tasks(goal, all).filter { it.milestone == milestone }

    fun looseTasks(goal: Goal, all: List<TodoTask>): List<TodoTask> {
        val known = goal.milestones.map { it.id }.toSet()
        return tasks(goal, all).filter { t -> t.milestone?.let { it !in known } ?: true }
    }

    fun count(tasks: List<TodoTask>): String? = if (tasks.isEmpty()) null else "${tasks.count { it.isDone }} of ${tasks.size}"

    fun current(goal: Goal): GoalMilestone? = goal.milestones.firstOrNull { !it.done }

    fun nextTask(goal: Goal, all: List<TodoTask>): TodoTask? {
        current(goal)?.let { m -> tasks(goal, m.id, all).firstOrNull { !it.isDone }?.let { return it } }
        return looseTasks(goal, all).firstOrNull { !it.isDone }
    }

    // Progress

    fun fraction(goal: Goal, all: List<TodoTask>): Double? {
        goal.measure?.let { return fraction(it) }
        if (goal.milestones.isNotEmpty()) return goal.milestones.count { it.done }.toDouble() / goal.milestones.size
        val mine = tasks(goal, all)
        if (mine.isNotEmpty()) return mine.count { it.isDone }.toDouble() / mine.size
        return null
    }

    fun fraction(m: GoalMeasure): Double {
        val span = m.target - m.start
        if (span == 0.0) return if (m.now == m.target) 1.0 else 0.0
        return ((m.now - m.start) / span).coerceIn(0.0, 1.0)
    }

    fun percent(f: Double): String = "${kotlin.math.floor(f * 100).toInt()}%"

    private fun dueDay(goal: Goal, zone: ZoneId): LocalDate? = goal.due?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    private fun today(now: Instant, zone: ZoneId) = now.atZone(zone).toLocalDate()
    private fun days(from: LocalDate, to: LocalDate) = ChronoUnit.DAYS.between(from, to).toInt()

    private data class Span(val created: LocalDate, val due: LocalDate, val days: Int)

    private fun span(goal: Goal, zone: ZoneId): Span? {
        val due = dueDay(goal, zone) ?: return null
        val created = TodoDates.moment(goal.createdAt, zone)?.atZone(zone)?.toLocalDate() ?: due
        return Span(created, due, days(created, due))
    }

    fun evenPace(goal: Goal, now: Instant, zone: ZoneId): Double? {
        val s = span(goal, zone) ?: return null
        val today = today(now, zone)
        if (s.days <= 0) return if (today >= s.due) 1.0 else 0.0
        return (days(s.created, today).toDouble() / s.days).coerceIn(0.0, 1.0)
    }

    fun pace(goal: Goal, all: List<TodoTask>, now: Instant, zone: ZoneId): GoalPace? {
        if (goal.state != GoalState.ACTIVE) return null
        val s = span(goal, zone) ?: return null
        val today = today(now, zone)
        if (today > s.due) return GoalPace.Late(days(s.due, today))
        val done = fraction(goal, all) ?: return null
        val even = evenPace(goal, now, zone) ?: return null
        val gap = even - done
        if (kotlin.math.abs(gap) <= 0.05) return GoalPace.OnPace
        if (gap < 0) return GoalPace.Ahead
        return GoalPace.Behind(maxOf(1, Math.round(gap * maxOf(1, s.days)).toInt()))
    }

    // Words

    /** "1,000", "12.5", "$1,200". */
    fun number(value: Double, unit: String = ""): String {
        val f = DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale.US))
        val text = f.format(value)
        return if (unit == "$") "$$text" else text
    }

    fun measureWords(m: GoalMeasure, unit: Boolean = false): String {
        val suffix = if (unit && m.unit.isNotEmpty() && m.unit != "$") " " + m.unit else ""
        val now = number(m.now, m.unit); val target = number(m.target, m.unit)
        return if (m.countsDown) "$now, down to $target$suffix" else "$now of $target$suffix"
    }

    fun monthDay(day: LocalDate, now: Instant, zone: ZoneId): String =
        day.format(DateTimeFormatter.ofPattern(if (day.year == today(now, zone).year) "MMM d" else "MMM d, yyyy", Locale.US))

    private fun plural(n: Int, one: String, many: String) = if (n == 1) one else many

    fun line(goal: Goal, all: List<TodoTask>, now: Instant, zone: ZoneId): String {
        val parts = mutableListOf<String>()
        val m = goal.measure
        when {
            m != null -> parts += measureWords(m)
            goal.milestones.isNotEmpty() -> parts += "${goal.milestones.count { it.done }} of ${goal.milestones.size} " + plural(goal.milestones.size, "milestone", "milestones")
            else -> {
                val mine = tasks(goal, all)
                parts += if (mine.isEmpty()) "No plan yet" else "${mine.count { it.isDone }} of ${mine.size} " + plural(mine.size, "task", "tasks")
            }
        }
        dueDay(goal, zone)?.let { parts += "by " + monthDay(it, now, zone) }
        return parts.joinToString(" · ")
    }

    fun statusLine(goal: Goal, now: Instant, zone: ZoneId): String? {
        val word = when (goal.state) {
            GoalState.ACTIVE -> return null
            GoalState.PAUSED -> "Paused"; GoalState.ACHIEVED -> "Achieved"; GoalState.LET_GO -> "Let go"
        }
        val at = TodoDates.moment(goal.statusAt, zone) ?: TodoDates.moment(goal.updatedAt, zone) ?: return word
        return word + " " + monthDay(at.atZone(zone).toLocalDate(), now, zone)
    }

    /** "By Sun, Jan 31". */
    fun dateRow(goal: Goal, now: Instant, zone: ZoneId): String? {
        val due = dueDay(goal, zone) ?: return null
        val pattern = if (due.year == today(now, zone).year) "EEE, MMM d" else "EEE, MMM d, yyyy"
        return "By " + due.format(DateTimeFormatter.ofPattern(pattern, Locale.US))
    }

    fun left(goal: Goal, now: Instant, zone: ZoneId): String? {
        if (goal.state != GoalState.ACTIVE && goal.state != GoalState.PAUSED) return null
        val due = dueDay(goal, zone) ?: return null
        val n = days(today(now, zone), due)
        return when {
            n == 0 -> "Due today"
            n < 0 -> GoalPace.Late(-n).words
            n == 1 -> "1 day left"
            n <= 60 -> "$n days left"
            else -> "${n / 7} weeks left"
        }
    }

    fun barLine(goal: Goal, all: List<TodoTask>, now: Instant, zone: ZoneId): String {
        val done = fraction(goal, all) ?: return "No plan yet"
        val parts = mutableListOf<String>()
        when {
            goal.measure != null -> parts += percent(done)
            goal.milestones.isNotEmpty() -> parts += "${goal.milestones.count { it.done }} of ${goal.milestones.size} " + plural(goal.milestones.size, "milestone", "milestones")
            else -> { val mine = tasks(goal, all); parts += "${mine.count { it.isDone }} of ${mine.size} " + plural(mine.size, "task", "tasks") }
        }
        when (val p = pace(goal, all, now, zone)) {
            is GoalPace.Behind -> evenPace(goal, now, zone)?.let { parts += "an even pace would be ${percent(it)} today" }
            null -> Unit
            else -> parts += p.words
        }
        return parts.joinToString(" · ")
    }

    fun spoken(goal: Goal, all: List<TodoTask>, now: Instant, zone: ZoneId): String {
        val parts = mutableListOf(goal.title)
        val f = fraction(goal, all)
        parts += if (f != null) "${kotlin.math.floor(f * 100).toInt()} percent" else "No plan yet"
        pace(goal, all, now, zone)?.let { parts += it.words }
        statusLine(goal, now, zone)?.let { parts += it }
        if (goal.state == GoalState.ACTIVE) nextTask(goal, all)?.let { parts += "next: " + it.title }
        return parts.joinToString(", ")
    }

    /** The shelf card's line: "340 · by Jan 31", "1 of 4", "4 of 6", then the date. */
    fun shortLine(goal: Goal, all: List<TodoTask>, now: Instant, zone: ZoneId): String {
        val parts = mutableListOf<String>()
        val m = goal.measure
        when {
            m != null -> parts += number(m.now, m.unit)
            goal.milestones.isNotEmpty() -> parts += "${goal.milestones.count { it.done }} of ${goal.milestones.size}"
            else -> tasks(goal, all).takeIf { it.isNotEmpty() }?.let { mine -> parts += "${mine.count { it.isDone }} of ${mine.size}" }
        }
        dueDay(goal, zone)?.let { d ->
            val months = ChronoUnit.MONTHS.between(today(now, zone), d)
            parts += "by " + if (months in -1..10) d.format(DateTimeFormatter.ofPattern("MMM d", Locale.US)) else monthDay(d, now, zone)
        }
        return parts.joinToString(" · ")
    }

    // Groups

    fun groups(goals: List<Goal>): GoalGroups {
        fun ordered(l: List<Goal>) = l.sortedWith(compareBy<Goal>({ it.order }, { it.id }))
        fun latest(l: List<Goal>) = l.sortedWith(compareBy<Goal>({ TodoDates.moment(it.statusAt) ?: Instant.MIN }, { it.id }).reversed())
        return GoalGroups(
            ordered(goals.filter { it.state == GoalState.ACTIVE }), ordered(goals.filter { it.state == GoalState.PAUSED }),
            latest(goals.filter { it.state == GoalState.ACHIEVED }), latest(goals.filter { it.state == GoalState.LET_GO }),
        )
    }

    fun activeCount(goals: List<Goal>) = goals.count { it.state == GoalState.ACTIVE }
    fun paused(goals: List<Goal>): Set<String> = goals.filter { it.state == GoalState.PAUSED }.map { it.id }.toSet()

    // Offers (rule 5)

    fun offer(goal: Goal, all: List<TodoTask>, notYet: Map<String, String> = emptyMap()): GoalOffer? {
        if (goal.state != GoalState.ACTIVE) return null
        for (m in goal.milestones.filter { !it.done }) {
            val under = tasks(goal, m.id, all)
            if (under.isEmpty() || !under.all { it.isDone }) continue
            val o = GoalOffer.Milestone(m)
            if (notYet[o.key(goal)] != signature(o, goal, all)) return o
        }
        if (goal.milestones.isNotEmpty() && goal.milestones.all { it.done }) {
            if (notYet[GoalOffer.Achieved.key(goal)] != signature(GoalOffer.Achieved, goal, all)) return GoalOffer.Achieved
        }
        return null
    }

    fun signature(offer: GoalOffer, goal: Goal, all: List<TodoTask>): String = when (offer) {
        is GoalOffer.Milestone -> tasks(goal, offer.milestone.id, all).joinToString(",") { "${it.id}=${if (it.isDone) 1 else 0}" }
        GoalOffer.Achieved -> goal.milestones.joinToString(",") { "${it.id}=${if (it.done) 1 else 0}" }
    }

    // A task's goal

    fun assign(goal: String?, milestone: String?, goals: List<Goal>): Map<String, JsonElement> {
        val kept = goal?.let { id -> goals.firstOrNull { it.id == id } }?.milestone(milestone)?.id
        val m: JsonElement = (if (goal == null) null else kept)?.let { JsonPrimitive(it) } ?: JsonNull
        return mapOf("goal" to (goal?.let { JsonPrimitive(it) } ?: JsonNull), "milestone" to m)
    }

    fun withMilestoneRule(fields: Map<String, JsonElement>, task: TodoTask): Map<String, JsonElement> {
        val goal = fields["goal"] ?: return fields
        if (fields.containsKey("milestone")) return fields
        val next = (goal as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content?.ifEmpty { null }
        if (next == task.goal && next != null) return fields
        return fields + ("milestone" to JsonNull)
    }

    fun nextColor(goals: List<Goal>): String {
        val used = goals.filter { it.state == GoalState.ACTIVE }.map { it.tint }.toSet()
        return COLORS.firstOrNull { it !in used } ?: "blue"
    }

    /** A task row's goal mark: a task in an active or paused goal. */
    fun markGoal(task: TodoTask, goals: List<Goal>): Goal? =
        task.goal?.let { id -> goals.firstOrNull { it.id == id } }?.takeIf { it.state == GoalState.ACTIVE || it.state == GoalState.PAUSED }

    /** A search's goals: name or why holds the words, in the Goals view's order. */
    fun found(goals: List<Goal>, query: String): List<Goal> {
        val words = query.trim().lowercase()
        if (words.isEmpty() || words.startsWith("#")) return emptyList()
        val g = groups(goals.filter { it.title.lowercase().contains(words) || it.why.lowercase().contains(words) })
        return g.active + g.someday + g.achieved + g.letGo
    }
}

/** Upstream `GoalShelf`: Today's row of active goals. */
object GoalShelf {
    data class Card(val id: String, val title: String, val color: String, val fraction: Double?, val line: String, val next: String, val team: List<String>)

    fun shows(searching: Boolean, goals: List<Goal>?): Boolean = !searching && goals != null && goals.any { it.isActive }

    fun cards(goals: List<Goal>, all: List<TodoTask>, now: Instant, zone: ZoneId, bots: Boolean): List<Card> =
        GoalViews.groups(goals).active.map { g ->
            val next = GoalViews.nextTask(g, all)?.let { "Next: " + it.title.ifEmpty { "Untitled Task" } }
                ?: if (GoalViews.fraction(g, all) == null) "No plan yet" else "Nothing next"
            Card(g.id, g.title.ifEmpty { "Untitled Goal" }, g.tint, GoalViews.fraction(g, all), GoalViews.shortLine(g, all, now, zone), next,
                if (bots) g.team else emptyList())
        }

    fun allWords(count: Int) = "All $count"
}

/** Upstream `GoalWire`: goal fields as the routes take them, and a PATCH applied here at once. */
object GoalWire {
    val TEAM_KEYS = setOf("lead", "helpers", "adds", "review", "known_to_all", "chat")
    val CREATE_TEAM_KEYS = setOf("lead", "helpers", "adds", "review")

    fun createBody(fields: Map<String, JsonElement>) = fields.filter { it.key !in TEAM_KEYS || it.key in CREATE_TEAM_KEYS }

    /** The team fields still to PATCH once the goal is made (an add-on before the one-write create ignores them). */
    fun teamLeft(fields: Map<String, JsonElement>, made: Goal): Map<String, JsonElement> {
        val left = LinkedHashMap<String, JsonElement>()
        for ((k, v) in fields) {
            if (k !in TEAM_KEYS) continue
            when (k) {
                "lead" -> if (made.lead != v.str()?.ifEmpty { null }) left[k] = v
                "helpers" -> {
                    val lead = fields["lead"]?.str() ?: made.lead
                    val sent = (v as? JsonArray)?.mapNotNull { it.str() }?.filter { it != lead } ?: emptyList()
                    if (made.helpers != sent) left[k] = v
                }
                "adds" -> if (made.adds != v.str()) left[k] = v
                "review" -> if (made.review != GoalReview.from(v)) left[k] = v
                else -> left[k] = v
            }
        }
        if (left.containsKey("lead")) fields["helpers"]?.let { left["helpers"] = it }
        return left
    }

    fun newGoal(title: String, why: String = "", due: String? = null, color: String? = null, measure: GoalMeasure? = null,
        milestones: List<GoalMilestone> = emptyList()): Map<String, JsonElement> = buildMap {
        put("title", JsonPrimitive(title))
        if (why.isNotEmpty()) put("why", JsonPrimitive(why))
        due?.let { put("due", JsonPrimitive(it)) }
        color?.let { put("color", JsonPrimitive(it)) }
        measure?.let { put("measure", measure(it)) }
        if (milestones.isNotEmpty()) put("milestones", milestones(milestones))
    }

    fun measure(m: GoalMeasure): JsonElement = JsonObject(mapOf(
        "unit" to JsonPrimitive(m.unit), "start" to JsonPrimitive(m.start), "target" to JsonPrimitive(m.target), "now" to JsonPrimitive(m.now)))

    /** The whole list in order; a milestone made here (a local id) goes without one. */
    fun milestones(list: List<GoalMilestone>): JsonElement = JsonArray(list.map { m ->
        JsonObject(buildMap {
            put("title", JsonPrimitive(m.title)); put("due", m.due?.let(::JsonPrimitive) ?: JsonNull); put("done", JsonPrimitive(m.done))
            if (!TodoIDs.isLocal(m.id)) put("id", JsonPrimitive(m.id))
        })
    })

    /** [goal] with [fields] applied as the gateway applies a PATCH. */
    fun applying(fields: Map<String, JsonElement>, goal: Goal, now: Instant = Instant.now()): Goal {
        var out = goal
        val stamp = now.toString()
        for ((k, v) in fields) {
            when (k) {
                "title" -> out = out.copy(title = v.str() ?: out.title)
                "why" -> out = out.copy(why = v.str() ?: "")
                "color" -> out = out.copy(color = v.str())
                "position" -> out = out.copy(position = v.num() ?: out.position)
                "due" -> out = out.copy(due = v.str()?.ifEmpty { null })
                "status" -> v.str()?.let { s -> if (s != out.status) out = out.copy(status = s, statusAt = stamp) }
                "measure" -> {
                    val o = v as? JsonObject
                    if (o == null) { out = out.copy(measure = null); continue }
                    val old = out.measure
                    val target = o["target"]?.num() ?: old?.target ?: continue
                    val start = o["start"]?.num() ?: old?.start ?: 0.0
                    var next = GoalMeasure(o["unit"]?.str() ?: old?.unit ?: "", start, target, o["now"]?.num() ?: old?.now ?: start, old?.at,
                        old?.source ?: GoalSource(), old?.checkedAt, old?.history ?: emptyList())
                    o["source"]?.takeIf { it !is JsonNull }?.let { raw ->
                        val src = if (raw is JsonPrimitive) GoalSource() else GoalSource.from(raw)
                        if (src != next.source) next = next.copy(checkedAt = null)
                        next = next.copy(source = src)
                    }
                    if (old == null || next.now != old.now) next = next.copy(at = stamp, history = (next.history + GoalReading(stamp, next.now)).takeLast(60))
                    out = out.copy(measure = next)
                }
                "measure_now" -> {
                    val n = v.num(); val m = out.measure
                    if (n != null && m != null && n != m.now) out = out.copy(measure = m.copy(now = n, at = stamp, history = (m.history + GoalReading(stamp, n)).takeLast(60)))
                }
                "milestones" -> {
                    val list = v as? JsonArray ?: continue
                    val before = out.milestones.associateBy { it.id }
                    out = out.copy(milestones = list.take(30).mapNotNull { item ->
                        val o = item as? JsonObject ?: return@mapNotNull null
                        val id = o["id"]?.str() ?: TodoIDs.local()
                        val done = o["done"]?.bool() ?: false
                        val was = before[id]
                        val doneAt = if (was?.done == done) was.doneAt else if (done) stamp else null
                        GoalMilestone(id, (o["title"]?.str() ?: "").take(120), o["due"]?.str()?.ifEmpty { null }, done, doneAt)
                    })
                }
                "lead" -> {
                    val lead = v.str()?.ifEmpty { null }
                    if (lead != out.lead) {
                        if (lead != null && out.lead == null && out.review == null && !fields.containsKey("review")) out = out.copy(review = GoalReview())
                        out = out.copy(lead = lead)
                    }
                    out = out.copy(helpers = out.helpers.filter { it != out.lead })
                }
                "helpers" -> {
                    val list = v as? JsonArray ?: continue
                    val lead = fields["lead"]?.str() ?: out.lead
                    out = out.copy(helpers = list.mapNotNull { it.str() }.filter { it.isNotEmpty() && it != lead }.distinct().take(5))
                }
                "adds" -> v.str()?.takeIf { it == "ask" || it == "auto" }?.let { out = out.copy(adds = it) }
                "review" -> out = out.copy(review = GoalReview.from(v))
                "known_to_all" -> v.bool()?.let { out = out.copy(knownToAll = it) }
                "chat" -> TodoChat.from(v)?.let { out = out.copy(chat = it) }
                "keep" -> if (v.bool() == true) out = out.copy(keptAt = stamp)
                "offer_answer" -> {
                    val offer = out.offer ?: continue
                    if (offer.kept) continue
                    when (v.str()) {
                        "keep" -> out = out.copy(offer = offer.copy(kept = true))
                        "done" -> {
                            out = if (offer.what == "goal") {
                                if (out.status != GoalState.ACHIEVED.wire) out.copy(status = GoalState.ACHIEVED.wire, statusAt = stamp) else out
                            } else out.copy(milestones = out.milestones.map { if (it.id == offer.what && !it.done) it.copy(done = true, doneAt = stamp) else it })
                            out = out.copy(offer = null)
                        }
                    }
                }
            }
        }
        out.offer?.let { o ->
            val settled = if (o.what == "goal") out.state != GoalState.ACTIVE else out.milestones.none { it.id == o.what && !it.done }
            if (settled) out = out.copy(offer = null)
        }
        return out.copy(updatedAt = stamp)
    }

    /** One field's value on [goal], to tell whether another edit touched it (a 409). */
    fun value(key: String, goal: Goal): Any? = when (key) {
        "title" -> goal.title; "why" -> goal.why; "color" -> goal.color; "position" -> goal.position; "due" -> goal.due
        "status" -> goal.status; "measure" -> goal.measure; "measure_now" -> goal.measure?.now; "milestones" -> goal.milestones
        "lead" -> goal.lead; "helpers" -> goal.helpers; "adds" -> goal.adds; "review" -> goal.review; "known_to_all" -> goal.knownToAll
        "chat" -> goal.chat
        else -> null   // keep, offer_answer: answers, not fields another edit could move
    }

    sealed class Resolution {
        data object Theirs : Resolution()
        data class Resend(val rev: Int) : Resolution()
    }

    fun resolve(base: Goal, current: Goal, fields: Map<String, JsonElement>): Resolution {
        for (k in fields.keys) if (k != "rev" && value(k, base) != value(k, current)) return Resolution.Theirs
        return Resolution.Resend(current.rev)
    }
}

/** Upstream `GoalBots`: who leads and helps, the check-in's slot, where the number comes from. */
object GoalBots {
    const val JUST_ME = "Just Me"
    const val TEAM_NOTE = "The lead plans and checks in each week. The others take tasks."
    val WEEKDAYS = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
    val REVIEW_TIMES = listOf("07:00", "08:00", "09:00", "12:00", "17:00", "18:00", "20:00")

    fun whoLine(goal: Goal, botName: (String?) -> String): String? {
        goal.lead?.let { return "Led by ${botName(it)}" }
        val first = goal.helpers.firstOrNull() ?: return null
        return if (goal.helpers.size == 1) "Helped by ${botName(first)}" else "Helped by ${botName(first)} and ${goal.helpers.size - 1} more"
    }

    /** "8 AM", "8:30 AM", "12 PM". */
    fun time(hhmm: String): String {
        val parts = hhmm.split(":").mapNotNull { it.toIntOrNull() }
        if (parts.size != 2) return hhmm
        val hour = parts[0] % 24; val minute = parts[1]
        val twelve = if (hour % 12 == 0) 12 else hour % 12
        return (if (minute == 0) "$twelve" else String.format(Locale.US, "%d:%02d", twelve, minute)) + if (hour < 12) " AM" else " PM"
    }

    /** "Mondays 8 AM"; "Off" with no check-in. */
    fun reviewWords(review: GoalReview?): String {
        if (review == null || review.day !in WEEKDAYS.indices) return "Off"
        return "${WEEKDAYS[review.day]}s ${time(review.time)}"
    }

    /** Edit Goal's Number From: "TestFlight · Hermes", or "You". */
    fun numberFromWords(m: GoalMeasure, botName: (String?) -> String): String {
        val bot = m.source.bot ?: return "You"
        val what = m.source.what.trim()
        return if (what.isEmpty()) botName(bot) else "$what · ${botName(bot)}"
    }

    /** The lead's "this looks done" while it still applies. */
    fun looksDone(goal: Goal): GoalDoneOffer? {
        if (goal.state != GoalState.ACTIVE) return null
        val o = goal.offer?.takeIf { !it.kept } ?: return null
        if (o.what == "goal") return o
        return if (goal.milestones.any { it.id == o.what && !it.done }) o else null
    }

    fun looksDoneText(o: GoalDoneOffer, goal: Goal, botName: (String?) -> String): String {
        val why = o.text.trim()
        val reason = if (why.isEmpty()) "." else ": " + (if (why.endsWith(".")) why.dropLast(1) else why) + "."
        if (o.what == "goal") return "${botName(o.by)} thinks this goal is achieved$reason Mark it achieved?"
        val name = goal.milestone(o.what)?.title ?: "this milestone"
        return "${botName(o.by)} thinks $name looks done$reason Mark it done?"
    }

    fun looksDoneYes(o: GoalDoneOffer) = if (o.what == "goal") "Mark Achieved" else "Mark Done"

    /** "today", "yesterday", "Nov 12". */
    fun standsWhen(s: GoalStands, now: Instant, zone: ZoneId): String? {
        val at = TodoDates.moment(s.at, zone) ?: return null
        val day = TodoWords.day(at, now, zone)
        return if (day in setOf("Today", "Yesterday", "Tomorrow")) day.lowercase() else day
    }

    /** The goal's chat's own title: unique per goal, within Hermes's 100 characters. */
    fun sessionTitle(goal: Goal): String {
        val name = goal.title.trim()
        val short = if (name.length > 70) name.take(69) + "…" else name
        return "Goal: $short · ${goal.id.take(6)}"
    }

    fun details(goal: Goal, now: Instant, zone: ZoneId): String {
        val lines = mutableListOf("Goal: “${goal.title}”")
        goal.why.trim().takeIf { it.isNotEmpty() }?.let { lines += "Why: $it" }
        GoalViews.dateRow(goal, now, zone)?.let { lines += it }
        goal.measure?.let { lines += "Number: ${GoalViews.measureWords(it, unit = true)}" }
        if (goal.milestones.isNotEmpty()) lines += "Milestones: " + goal.milestones.joinToString("; ") { it.title }
        lines += "(Goal id ${goal.id})"
        return lines.joinToString("\n")
    }

    const val PLAN_REQUEST_START = "I just made this goal and want you to lead it."
    private val planQuestions = listOf(
        "what done looks like (a number or a date)", "what I already have for it, or want to follow", "how much time a week I have for it",
    )
    val PLAN_STEPS = "First look for what I already have for this: my notes and files, what you remember about me, " +
        "earlier tries, a course or method I follow. Build on it. " +
        "Then ask me at most three questions, all on one question card, each with choices to tap, and skip any that your " +
        "looking or the goal above already answers. Ask them in this order: 1. " + planQuestions[0] + "; 2. " +
        planQuestions[1] + "; 3. " + planQuestions[2] + ". " +
        "Then offer the plan with goals_offer (kind \"plan\"): the milestones, and only the first week's tasks, each with " +
        "who. With it send name (a short name of a few words, when my goal's name is a sentence), why (one line, in my own " +
        "words), measure {unit, start, target} or due (YYYY-MM-DD) when I gave a number or a date, and built_on (up to " +
        "three short lines on what the plan rests on: my answers and what you found). Nothing is added until I tap."

    fun planRequest(goal: Goal, typed: String?, now: Instant, zone: ZoneId): String {
        val words = (typed ?: "").replace(Regex("\\s+"), " ").trim()
        return PLAN_REQUEST_START + (if (words.isEmpty()) "" else " In my words: “$words”.") + "\n" + details(goal, now, zone) + "\n" + PLAN_STEPS
    }

    fun updateRequest(goal: Goal): String =
        "Please look at where “${goal.title}” stands now, check its number if you read it, and update where it stands and " +
            "its Goal Page (goals_update with stands and page). (Goal id ${goal.id})"

    fun askWords(lead: String) = "Ask $lead for a Plan"

    /** A goal has a plan once it has a milestone or an open task under it. */
    fun hasPlan(goal: Goal, all: List<TodoTask>) = goal.milestones.isNotEmpty() || GoalViews.tasks(goal, all).any { !it.isDone }

    /** The page's "Ask <Bot> for a Plan": a lead, an active goal, no plan. */
    fun showsAsk(goal: Goal, all: List<TodoTask>) = goal.lead != null && goal.state == GoalState.ACTIVE && !hasPlan(goal, all)
}

/** Upstream `GoalPlanWith`: which bots New Goal's Who's helping? starts on, and the quiet line under it. */
object GoalPlanWith {
    const val ROOT = "default"

    fun start(remembered: List<String>?, bots: List<String>): List<String> {
        val first = if (ROOT in bots) listOf(ROOT) else bots.take(1)
        remembered ?: return first
        if (remembered.isEmpty()) return emptyList()
        val kept = remembered.filter { it in bots }.distinct()
        return kept.ifEmpty { first }
    }

    fun stored(team: List<String>) = team.joinToString(",")
    fun read(stored: String?): List<String>? = stored?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }

    fun note(team: List<String>, botName: (String) -> String): String {
        val lead = team.firstOrNull() ?: return "No bot. You can add one later."
        val helpers = team.drop(1).map(botName)
        if (helpers.isEmpty()) return "${botName(lead)} asks up to three questions, then offers a plan."
        val names = if (helpers.size == 1) helpers[0] else helpers.dropLast(1).joinToString(", ") + " and " + helpers.last()
        return "${botName(lead)} leads. $names ${if (helpers.size == 1) "helps" else "help"}."
    }
}

/** Upstream `GoalTeamPick`: the team sheet's ticks (the first ticked bot leads, the others help). */
data class GoalTeamPick(val lead: String?, val helpers: List<String>) {
    val team: List<String> get() = listOfNotNull(lead) + helpers
    fun has(id: String) = lead == id || id in helpers

    fun toggle(id: String): GoalTeamPick = when {
        lead == id -> of(helpers.firstOrNull(), helpers.drop(1))
        id in helpers -> of(lead, helpers - id)
        lead == null -> if (helpers.isEmpty()) of(id, helpers) else of(null, helpers + id)
        else -> of(lead, helpers + id)
    }

    fun makeLead(id: String): GoalTeamPick {
        val at = helpers.indexOf(id)
        if (at < 0) return if (lead == null && !has(id)) of(id, helpers) else this
        val next = helpers.toMutableList()
        if (lead != null) next[at] = lead else next.removeAt(at)
        return of(id, next)
    }

    fun fields(old: GoalTeamPick): Map<String, JsonElement> = buildMap {
        if (lead != old.lead) put("lead", lead?.let(::JsonPrimitive) ?: JsonNull)
        if (helpers != old.helpers) put("helpers", JsonArray(helpers.map(::JsonPrimitive)))
    }

    companion object {
        fun of(lead: String?, helpers: List<String>) = GoalTeamPick(lead, helpers.filter { it != lead }.distinct())
        fun of(goal: Goal) = of(goal.lead, goal.helpers)
        fun of(team: List<String>) = of(team.firstOrNull(), team.drop(1))
    }
}

// Lenient readers for goals.
private fun JsonObject.gs(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content
private fun JsonObject.gd(k: String): Double? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.content?.toDoubleOrNull()
private fun JsonObject.gi(k: String): Int? = gd(k)?.toInt()
private fun JsonObject.gb(k: String): Boolean? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.booleanOrNull
private fun JsonElement.str(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content
private fun JsonElement.num(): Double? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.content?.toDoubleOrNull()
private fun JsonElement.bool(): Boolean? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.booleanOrNull
