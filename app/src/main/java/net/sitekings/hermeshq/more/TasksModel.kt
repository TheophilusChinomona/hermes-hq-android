package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import net.sitekings.hermeshq.net.asObj
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One step of a task (upstream `TodoStep`). */
data class TodoStep(val id: String, val title: String, val who: String = "me", val done: Boolean = false) {
    fun json(): JsonObject = JsonObject(mapOf("id" to JsonPrimitive(id), "title" to JsonPrimitive(title), "who" to JsonPrimitive(who), "done" to JsonPrimitive(done)))
}

/**
 * A task on the shared list (upstream `TodoTask`, hermes-hq-push 0.9.32+): the fields this app reads, read leniently
 * (a missing or wrongly typed field takes its default, as the Swift decoder does).
 */
data class TodoTask(
    val id: String,
    val rev: Int = 0,
    val title: String,
    val notes: String = "",
    val who: String = "me",
    val bot: String? = null,
    val status: String = "open",
    val statusNote: String = "",
    val due: String? = null,
    val repeatRule: String? = null,
    val prep: Boolean = false,
    val steps: List<TodoStep> = emptyList(),
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val doneAt: String? = null,
    val createdBy: String? = null,
    val section: String? = null,
    val position: Double = 0.0,
    val nextCheck: String? = null,
    val choices: List<String> = emptyList(),
    val priority: Int = 0,
    val tags: List<String> = emptyList(),
    val starts: String? = null,
    val goal: String? = null,
    /** The chat it came from (`source: {kind: "chat", profile, session_id}`), when it did. */
    val chatProfile: String? = null,
    val chatSession: String? = null,
    /** The milestone of [goal] it sits under. */
    val milestone: String? = null,
    /** Its history, oldest first (hermes-hq-push 0.9.37). */
    val log: List<TodoLogEntry> = emptyList(),
    /** The task's own chat with its bot (`chat: {profile, session_id}`, 0.9.37). */
    val chat: TodoChat? = null,
    /** What its bot watches for before it reminds you. */
    val watch: String = "",
    /** Where it came from: "app" | "chat" | "reminders". */
    val sourceKind: String? = null,
    val sourceProfile: String? = null,
) {
    /** Where it sits in its list: its position, or when it was added on an older add-on. */
    val order: Double get() = if (position != 0.0) position else (TodoDates.moment(createdAt)?.epochSecond?.toDouble() ?: 0.0)
    val isDone: Boolean get() = status == "done"
    /** "me" for anything this app doesn't know. */
    val whoKind: String get() = if (who in setOf("me", "bot", "together")) who else "me"
    /** The bot on a bot or together task (one with none named is the root bot's). */
    val helper: String? get() = if (whoKind == "me") null else (bot ?: "default")

    companion object {
        fun from(e: JsonElement?): TodoTask? {
            val o = e.asObj() ?: return null
            val id = o.s("id") ?: return null
            val level = o.i("priority") ?: 0
            return TodoTask(
                id = id, rev = o.i("rev") ?: 0, title = o.s("title") ?: "", notes = o.s("notes") ?: "", who = o.s("who") ?: "me",
                bot = o.s("bot")?.ifEmpty { null }, status = o.s("status") ?: "open", statusNote = o.s("status_note") ?: "",
                due = o.s("due")?.ifEmpty { null }, repeatRule = o.s("repeat")?.ifEmpty { null }, prep = o.b("prep") ?: false,
                steps = (o["steps"] as? JsonArray)?.mapNotNull { s ->
                    val so = s.asObj() ?: return@mapNotNull null
                    TodoStep(so.s("id") ?: return@mapNotNull null, so.s("title") ?: "", so.s("who") ?: "me", so.b("done") ?: false)
                } ?: emptyList(),
                createdAt = o.s("created_at"), updatedAt = o.s("updated_at"), doneAt = o.s("done_at"), createdBy = o.s("created_by"),
                section = o.s("section")?.ifEmpty { null }, position = o.d("position") ?: 0.0,
                nextCheck = o.s("next_check")?.ifEmpty { null },
                choices = o.strings("choices").map { it.trim() }.filter { it.isNotEmpty() },
                priority = if (level in 0..3) level else 0,
                tags = o.strings("tags").map { it.trim() }.filter { it.isNotEmpty() },
                starts = o.s("starts")?.ifEmpty { null }, goal = o.s("goal")?.ifEmpty { null },
                chatProfile = o["source"].asObj()?.takeIf { it.s("kind") == "chat" }?.s("profile")?.ifEmpty { null },
                chatSession = o["source"].asObj()?.takeIf { it.s("kind") == "chat" }?.s("session_id")?.ifEmpty { null },
                milestone = o.s("milestone")?.ifEmpty { null }?.takeIf { o.s("goal")?.isNotEmpty() == true },
                log = (o["log"] as? JsonArray)?.mapNotNull(TodoLogEntry::from) ?: emptyList(),
                chat = TodoChat.from(o["chat"]), watch = o.s("watch") ?: "",
                sourceKind = o["source"].asObj()?.s("kind"), sourceProfile = o["source"].asObj()?.s("profile")?.ifEmpty { null },
            )
        }
    }
}

/** One of your lists (upstream `TodoUserSection`). */
data class TodoUserSection(
    val id: String, val name: String, val color: String? = null, val icon: String? = null, val bot: String? = null,
    val asksFirst: Boolean = false, val inToday: Boolean = true, val checkedAt: String? = null,
) {
    /** As `PUT /tasks/sections` takes it: every field, an unset one sent empty so the gateway clears it. */
    fun json(): JsonObject = JsonObject(buildMap {
        put("id", JsonPrimitive(if (TodoIDs.isLocal(id)) "" else id))
        put("name", JsonPrimitive(name))
        put("color", JsonPrimitive(color ?: ""))
        put("icon", JsonPrimitive(icon ?: ""))
        put("bot", JsonPrimitive(bot ?: ""))
        put("adds", JsonPrimitive(if (asksFirst) "ask" else "auto"))
        put("today", JsonPrimitive(inToday))
    })

    companion object {
        fun from(e: JsonElement?): TodoUserSection? {
            val o = e.asObj() ?: return null
            return TodoUserSection(
                o.s("id") ?: return null, o.s("name") ?: return null, o.s("color")?.ifEmpty { null }, o.s("icon")?.ifEmpty { null },
                o.s("bot")?.ifEmpty { null }, o.s("adds") == "ask", o.b("today") ?: true, o.s("checked_at")?.ifEmpty { null },
            )
        }
    }
}

/** One line of a task's history: who ("you" or a profile), when, what. */
data class TodoLogEntry(val at: String, val by: String, val text: String, val kind: String? = null) {
    companion object {
        fun from(e: JsonElement?): TodoLogEntry? {
            val o = e.asObj() ?: return null
            return TodoLogEntry(o.s("at") ?: "", o.s("by") ?: "you", o.s("text") ?: "", o.s("kind"))
        }
    }
}

/** A suggested task (hermes-hq-push 0.9.39's task ideas). */
data class TodoIdea(val id: String, val title: String, val who: String, val bot: String?, val source: String, val why: String) {
    companion object {
        fun from(e: JsonElement?): TodoIdea? {
            val o = e.asObj() ?: return null
            return TodoIdea(o.s("id") ?: return null, o.s("title") ?: "", o.s("who") ?: "me", o.s("bot")?.ifEmpty { null }, o.s("source") ?: "", o.s("why") ?: "")
        }
    }
}

/** `GET /tasks/ideas`. */
data class TodoIdeasPage(val on: Boolean, val ideas: List<TodoIdea>, val looking: Boolean)

/** The settings this app reads and writes; the rest is kept as sent and written back whole. */
data class TodoSettings(val raw: JsonObject = JsonObject(emptyMap())) {
    val enabled: Boolean get() = raw.b("enabled") ?: true
    val ideas: Boolean get() = raw.b("ideas") ?: false
    val sort: String get() = raw.s("sort") ?: "smart"
    /** "ask" | "auto" | "off": how a bot catches "I need to…" in a chat (Ask First is the default). */
    val capture: String get() = raw.s("capture")?.takeIf { it in setOf("ask", "auto", "off") } ?: "ask"
    /** Prep runs a day across every bot (0 is Never). */
    val prepPerDay: Int get() = raw.i("prep_per_day") ?: 6
    val quietStart: String get() = raw.s("quiet_start") ?: "22:00"
    val quietEnd: String get() = raw.s("quiet_end") ?: "08:00"
    val ideasBot: String get() = raw.s("ideas_bot")?.ifEmpty { null } ?: "default"
    val ideasAt: String get() = raw.s("ideas_at") ?: "07:30"
    val ideasMax: Int get() = raw.i("ideas_max") ?: 3
    /** False when this add-on predates Suggested Tasks (its settings carry no `ideas` key). */
    val hasIdeas: Boolean get() = raw.containsKey("ideas")
    fun with(key: String, value: JsonElement) = TodoSettings(JsonObject(raw + (key to value)))
}

/** `GET /tasks`: the list, or `unchanged` when `?since=` matched the list's rev. */
data class TodoListAnswer(
    val rev: Int, val tasks: List<TodoTask>?, val settings: TodoSettings?, val sections: List<TodoUserSection>?, val unchanged: Boolean,
    val ideas: Int?, val goals: List<Goal>?,
    /** The add-on puts bots on goals (hermes-hq-push 0.9.66): a lead, helpers, the check-in. */
    val goalBots: Boolean = false,
    /** [goals step 3] Bots' offers (`offers`); null when the add-on sends none. */
    val offers: List<TodoOffer>? = null,
) {
    companion object {
        fun from(e: JsonElement?): TodoListAnswer? {
            val o = e.asObj() ?: return null
            return TodoListAnswer(
                o.i("rev") ?: 0, (o["tasks"] as? JsonArray)?.mapNotNull(TodoTask::from), (o["settings"] as? JsonObject)?.let(::TodoSettings),
                (o["sections"] as? JsonArray)?.mapNotNull(TodoUserSection::from), o.b("unchanged") ?: false, o.i("ideas"),
                (o["goals"] as? JsonArray)?.mapNotNull(Goal::from), o.b("goal_bots") ?: false,
                (o["offers"] as? JsonArray)?.mapNotNull(TodoOffer::from),
            )
        }
    }
}

/** Ids made on this device before the gateway gave one. */
object TodoIDs {
    const val LOCAL = "local-"
    fun isLocal(id: String) = id.startsWith(LOCAL)
    fun local() = LOCAL + java.util.UUID.randomUUID().toString().lowercase()
}

/** A due: its moment and whether a time was given. */
data class TodoDue(val date: Instant, val hasTime: Boolean)

/** Upstream `TodoDates`: a day ("2026-11-05", that day's start where the phone is) or an ISO 8601 moment. */
object TodoDates {
    fun due(raw: String?, zone: ZoneId = ZoneId.systemDefault()): TodoDue? {
        val r = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (r.length == 10) day(r, zone)?.let { return TodoDue(it, false) }
        return moment(r, zone)?.let { TodoDue(it, true) }
    }

    fun day(raw: String, zone: ZoneId = ZoneId.systemDefault()): Instant? {
        val parts = raw.split("-").mapNotNull { it.toIntOrNull() }
        if (parts.size != 3) return null
        return runCatching { LocalDate.of(parts[0], parts[1], parts[2]).atStartOfDay(zone).toInstant() }.getOrNull()
    }

    /** An ISO 8601 moment ("…Z", "…+00:00", fractions or not); one with no zone reads as the phone's time. */
    fun moment(raw: String?, zone: ZoneId = ZoneId.systemDefault()): Instant? {
        if (raw.isNullOrEmpty()) return null
        runCatching { return OffsetDateTime.parse(raw, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant() }
        if (raw.length < 19 || raw[10] != 'T') return null
        return runCatching { LocalDateTime.parse(raw, DateTimeFormatter.ISO_LOCAL_DATE_TIME).atZone(zone).toInstant() }.getOrNull()
    }

    fun startOfDay(at: Instant, zone: ZoneId): Instant = at.atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()

    /** "2026-11-13" for a day. */
    fun dayKey(at: Instant, zone: ZoneId): String = at.atZone(zone).toLocalDate().toString()

    /** The wire form of a due: "2026-11-05" for a day, "2026-11-05T17:00:00-06:00" for a time. */
    fun wire(date: LocalDate, time: java.time.LocalTime?, zone: ZoneId = ZoneId.systemDefault()): String =
        if (time == null) date.toString()
        else date.atTime(time.withSecond(0).withNano(0)).atZone(zone).toOffsetDateTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
}

/** A task view (upstream `TodoView`). */
sealed class TodoView(val key: String) {
    data object Today : TodoView("today")
    data object Upcoming : TodoView("upcoming")
    data object Inbox : TodoView("inbox")
    data object Goals : TodoView("goals")
    data object Suggested : TodoView("suggested")
    data object Bots : TodoView("bots")
    data class List(val id: String) : TodoView("list.$id")
}

/** A group's kind (upstream `TodoGroupKind`). */
sealed class TodoGroupKind {
    data object Overdue : TodoGroupKind()
    data object Today : TodoGroupKind()
    data object Waiting : TodoGroupKind()
    data class Day(val key: String) : TodoGroupKind()
    data class Next(val list: String) : TodoGroupKind()
    data object Open : TodoGroupKind()
    data object Stale : TodoGroupKind()
    data class Bot(val profile: String) : TodoGroupKind()
    data object Done : TodoGroupKind()
}

data class TodoGroup(val kind: TodoGroupKind, val tasks: List<TodoTask>, val more: Int = 0)

private val farFuture: Instant = Instant.parse("9999-12-31T00:00:00Z")
private val farPast: Instant = Instant.parse("0001-01-01T00:00:00Z")

/** Upstream `TodoSections.ordered` / `isStale`. */
object TodoSections {
    const val STALE_AFTER_S = 14 * 86_400L

    fun isStale(task: TodoTask, now: Instant): Boolean {
        if (task.status != "open" || task.due != null) return false
        val by = task.createdBy
        if (by.isNullOrEmpty() || by == "you") return false
        val touched = TodoDates.moment(task.updatedAt) ?: TodoDates.moment(task.createdAt) ?: return false
        return now.epochSecond - touched.epochSecond >= STALE_AFTER_S
    }

    fun ordered(items: List<TodoTask>, sort: String, zone: ZoneId): List<TodoTask> {
        fun created(t: TodoTask) = TodoDates.moment(t.createdAt, zone) ?: farPast
        return when (sort) {
            "due" -> items.sortedWith(compareBy<TodoTask> { TodoDates.due(it.due, zone)?.date ?: farFuture }.thenBy { it.order }.thenBy { it.id })
            "added" -> items.sortedWith(compareByDescending<TodoTask> { created(it) }.thenByDescending { it.id })
            "priority" -> items.sortedWith(compareBy<TodoTask> { if (it.priority == 0) 4 else it.priority }.thenBy { it.order }.thenBy { it.id })
            else -> items.sortedWith(compareBy<TodoTask> { it.order }.thenBy { it.id })
        }
    }
}

/** Upstream `TodoViews`: which tasks each view shows, in what order. */
object TodoViews {
    fun botsOwn(task: TodoTask) = task.whoKind == "bot"

    fun startDay(task: TodoTask, zone: ZoneId): Instant? = task.starts?.let { TodoDates.day(it.take(10), zone) }

    fun deferredUntilStart(task: TodoTask, now: Instant, zone: ZoneId): Boolean {
        if (task.status == "needs_you") return false
        val start = startDay(task, zone) ?: return false
        return start > TodoDates.startOfDay(now, zone)
    }

    /** A bot finished its part or has a question: the task waits on you (a bot's own later check stays in Bots). */
    fun waitsOnYou(task: TodoTask, now: Instant, zone: ZoneId): Boolean {
        if (deferredUntilStart(task, now, zone)) return false
        if (task.status != "ready") return task.status == "needs_you"
        if (!botsOwn(task) || task.choices.isNotEmpty()) return true
        TodoDates.due(task.nextCheck, zone)?.let { if (it.date > now) return false }
        TodoDates.due(task.due, zone)?.let { if (TodoDates.startOfDay(it.date, zone) > TodoDates.startOfDay(now, zone)) return false }
        return true
    }

    fun inYourDay(task: TodoTask, now: Instant, zone: ZoneId) = !botsOwn(task) || waitsOnYou(task, now, zone)

    fun list(task: TodoTask, known: Set<String>): String? = task.section?.takeIf { it in known }

    fun showsBots(tasks: List<TodoTask>) = tasks.any(::botsOwn)

    const val NEXT_COUNT = 3

    fun groups(
        tasks: List<TodoTask>, view: TodoView, sections: List<TodoUserSection> = emptyList(), bots: List<String> = emptyList(),
        now: Instant, sort: String = "smart", paused: Set<String> = emptySet(), zone: ZoneId = ZoneId.systemDefault(),
    ): List<TodoGroup> {
        val today = TodoDates.startOfDay(now, zone)
        val known = sections.map { it.id }.toSet()
        fun dueDay(t: TodoTask) = TodoDates.due(t.due, zone)?.let { TodoDates.startOfDay(it.date, zone) }
        fun start(t: TodoTask) = startDay(t, zone)
        fun waits(t: TodoTask) = start(t)?.let { it > today } ?: false
        fun started(t: TodoTask) = start(t)?.let { it <= today } ?: false
        fun due(t: TodoTask) = TodoDates.due(t.due, zone)?.date ?: farFuture
        fun created(t: TodoTask) = TodoDates.moment(t.createdAt, zone) ?: farPast
        fun updated(t: TodoTask) = TodoDates.moment(t.updatedAt, zone) ?: created(t)
        fun finished(t: TodoTask) = TodoDates.moment(t.doneAt, zone) ?: updated(t)
        fun rank(t: TodoTask) = if (t.priority == 0) 4 else t.priority
        val byCreated = compareBy<TodoTask>({ created(it) }, { it.id })
        fun byDue(items: List<TodoTask>) = items.sortedWith(compareBy<TodoTask> { due(it) }.then(byCreated))
        fun byToday(items: List<TodoTask>) = when (sort) {
            "due" -> items.sortedWith(compareBy<TodoTask>({ due(it) }, { it.order }, { it.id }))
            "priority" -> items.sortedWith(compareBy<TodoTask>({ rank(it) }, { it.order }, { it.id }))
            "added" -> items.sortedWith(byCreated.reversed())
            else -> items.sortedWith(compareBy<TodoTask>({ rank(it) }, { due(it) }, { it.order }, { it.id }))
        }
        fun byDay(items: List<TodoTask>) = when (sort) {
            "priority" -> items.sortedWith(compareBy<TodoTask>({ rank(it) }, { due(it) }).then(byCreated))
            "added" -> items.sortedWith(byCreated.reversed())
            else -> byDue(items)
        }
        fun newestDone(items: List<TodoTask>) = items.sortedWith(compareBy<TodoTask>({ finished(it) }, { it.id }).reversed())
        val out = mutableListOf<TodoGroup>()
        fun add(kind: TodoGroupKind, items: List<TodoTask>) { if (items.isNotEmpty()) out.add(TodoGroup(kind, items)) }
        val open = tasks.filter { !it.isDone }
        val done = tasks.filter { it.isDone }

        when (view) {
            TodoView.Today -> {
                val mine = open.filter { !deferredUntilStart(it, now, zone) && inYourDay(it, now, zone) }
                val overdue = mine.filter { !waits(it) && (dueDay(it)?.let { d -> d < today } ?: false) }
                val todays = mine.filter { t ->
                    if (waits(t)) false
                    else if (dueDay(t) == today) true
                    else started(t) && (dueDay(t)?.let { it > today } ?: true)
                }
                val dated = (overdue + todays).map { it.id }.toSet()
                add(TodoGroupKind.Overdue, byDue(overdue))
                add(TodoGroupKind.Today, byToday(todays))
                val waiting = mine.filter { waitsOnYou(it, now, zone) && it.id !in dated }
                    .sortedWith(compareBy<TodoTask>({ updated(it) }, { it.id }).reversed())
                add(TodoGroupKind.Waiting, waiting)
                val shown = dated + waiting.map { it.id }
                for (s in sections.filter { it.inToday }) {
                    val rest = TodoSections.ordered(mine.filter { t ->
                        t.section == s.id && !botsOwn(t) && t.id !in shown && !waits(t) && (dueDay(t)?.let { it <= today } ?: true) &&
                            !(t.goal?.let { it in paused } ?: false)
                    }, sort, zone)
                    if (rest.isEmpty()) continue
                    out.add(TodoGroup(TodoGroupKind.Next(s.id), rest.take(NEXT_COUNT), maxOf(0, rest.size - NEXT_COUNT)))
                }
                add(TodoGroupKind.Done, newestDone(done.filter { t ->
                    !botsOwn(t) && !deferredUntilStart(t, now, zone) && TodoDates.dayKey(finished(t), zone) == TodoDates.dayKey(now, zone)
                }))
            }
            TodoView.Upcoming -> {
                fun day(t: TodoTask): Instant? = when {
                    waits(t) -> start(t)
                    started(t) -> null
                    else -> dueDay(t)?.takeIf { it > today }
                }
                val coming = open.filter { inYourDay(it, now, zone) && day(it) != null }
                coming.groupBy { TodoDates.dayKey(day(it) ?: today, zone) }.toSortedMap().forEach { (k, v) -> add(TodoGroupKind.Day(k), byDay(v)) }
            }
            TodoView.Inbox -> {
                val loose = open.filter { !botsOwn(it) && list(it, known) == null }
                val fresh = loose.filter { !TodoSections.isStale(it, now) }
                add(TodoGroupKind.Open, if (sort == "smart") fresh.sortedWith(byCreated.reversed()) else TodoSections.ordered(fresh, sort, zone))
                add(TodoGroupKind.Stale, loose.filter { TodoSections.isStale(it, now) }.sortedWith(compareBy<TodoTask>({ updated(it) }, { it.id })))
                add(TodoGroupKind.Done, newestDone(done.filter { !botsOwn(it) && list(it, known) == null }))
            }
            is TodoView.List -> {
                add(TodoGroupKind.Open, TodoSections.ordered(open.filter { it.section == view.id }, sort, zone))
                add(TodoGroupKind.Done, newestDone(done.filter { it.section == view.id }))
            }
            TodoView.Bots -> {
                val byBot = open.filter(::botsOwn).groupBy { it.helper ?: "default" }
                val order = bots.filter { it in byBot } + byBot.keys.filter { it !in bots }.sorted()
                for (b in order) add(TodoGroupKind.Bot(b), (byBot[b] ?: emptyList()).sortedWith(
                    compareBy<TodoTask>({ if (it.status == "working") 0 else 1 }, { due(it) }).then(byCreated)))
                add(TodoGroupKind.Done, newestDone(done.filter(::botsOwn)))
            }
            TodoView.Goals, TodoView.Suggested -> Unit
        }
        return out
    }

    fun openCount(groups: List<TodoGroup>): Int = groups.filter { it.kind !is TodoGroupKind.Next && it.kind != TodoGroupKind.Done }.sumOf { it.tasks.size }

    fun openCount(tasks: List<TodoTask>, view: TodoView, sections: List<TodoUserSection> = emptyList(), now: Instant, zone: ZoneId = ZoneId.systemDefault()) =
        openCount(groups(tasks, view, sections, now = now, zone = zone))

    /** Upstream `NavigationCounts`: each view's number without drawing it. */
    fun counts(tasks: List<TodoTask>, sections: List<TodoUserSection>, now: Instant, zone: ZoneId = ZoneId.systemDefault()): Map<String, Int> {
        val today = TodoDates.startOfDay(now, zone)
        val known = sections.map { it.id }.toSet()
        val tally = HashMap<String, Int>()
        fun bump(v: TodoView) { tally[v.key] = (tally[v.key] ?: 0) + 1 }
        for (t in tasks) {
            if (t.isDone) continue
            t.section?.let { bump(TodoView.List(it)) }
            if (botsOwn(t)) bump(TodoView.Bots) else if (list(t, known) == null) bump(TodoView.Inbox)
            val waiting = waitsOnYou(t, now, zone)
            if (botsOwn(t) && !waiting) continue
            val start = startDay(t, zone)
            val due = TodoDates.due(t.due, zone)?.let { TodoDates.startOfDay(it.date, zone) }
            if (start != null && start > today) {
                bump(TodoView.Upcoming)
                if (waiting) bump(TodoView.Today)
            } else {
                if (start == null && due != null && due > today) bump(TodoView.Upcoming)
                if (waiting || start != null || (due?.let { it <= today } ?: false)) bump(TodoView.Today)
            }
        }
        return tally
    }

    fun heading(kind: TodoGroupKind, now: Instant, zone: ZoneId, sections: List<TodoUserSection>, botName: (String?) -> String): String? = when (kind) {
        is TodoGroupKind.Next -> "Next in ${sections.firstOrNull { it.id == kind.list }?.name ?: "List"}"
        TodoGroupKind.Overdue -> "Overdue"
        TodoGroupKind.Today -> "Today"
        TodoGroupKind.Waiting -> "Waiting on You"
        is TodoGroupKind.Day -> dayHeading(kind.key, now, zone)
        TodoGroupKind.Open -> null
        TodoGroupKind.Stale -> "Not Touched in a While"
        is TodoGroupKind.Bot -> botName(kind.profile)
        TodoGroupKind.Done -> "Done"
    }

    fun dayHeading(key: String, now: Instant, zone: ZoneId): String {
        val d = runCatching { LocalDate.parse(key) }.getOrNull() ?: return key
        val today = now.atZone(zone).toLocalDate()
        if (d == today.plusDays(1)) return "Tomorrow"
        val pattern = if (d.year == today.year) "EEE, MMM d" else "EEE, MMM d, yyyy"
        return d.format(DateTimeFormatter.ofPattern(pattern, java.util.Locale.US))
    }

    fun title(view: TodoView, sections: List<TodoUserSection>): String = when (view) {
        TodoView.Today -> "Today"; TodoView.Upcoming -> "Upcoming"; TodoView.Inbox -> "Inbox"; TodoView.Goals -> "Goals"
        TodoView.Suggested -> "Suggested"; TodoView.Bots -> "Bots’ Tasks"
        is TodoView.List -> sections.firstOrNull { it.id == view.id }?.name ?: "List"
    }

    fun emptyText(view: TodoView, listName: String?): String = when (view) {
        TodoView.Today -> "Nothing due today."
        TodoView.Upcoming -> "Nothing coming up. A task with a date shows here."
        TodoView.Inbox -> "Nothing left to file. A task in no list lands here."
        is TodoView.List -> "No tasks in ${listName ?: "this list"} yet."
        TodoView.Suggested -> "No suggested tasks right now."
        TodoView.Bots -> "No bot has a task of its own right now."
        TodoView.Goals -> "No goals yet."
    }

    fun priorityWord(p: Int) = when (p) { 1 -> "High"; 2 -> "Medium"; 3 -> "Low"; else -> "None" }
    fun priorityMark(p: Int) = when (p) { 1 -> "!!"; 2 -> "!"; else -> null }

    /** A row's second line: the bot's note, the due, the steps. */
    fun subtitle(task: TodoTask, now: Instant, zone: ZoneId, botName: (String?) -> String): String? {
        val parts = mutableListOf<String>()
        if (!task.isDone) {
            if (task.whoKind != "me") {
                val note = task.statusNote.trim()
                parts += when {
                    task.status == "needs_you" -> note.ifEmpty { "${botName(task.helper)} has a question" }
                    task.status == "ready" -> note.ifEmpty { "Ready for you" }
                    task.status == "working" -> "${botName(task.helper)}: ${note.ifEmpty { "Working on it" }}"
                    else -> botName(task.helper)
                }
            }
            dueWords(task, now, zone)?.let(parts::add)
        }
        if (task.steps.isNotEmpty()) parts += "${task.steps.count { it.done }}/${task.steps.size}"
        return parts.joinToString(" · ").ifEmpty { null }
    }

    fun dueWords(task: TodoTask, now: Instant, zone: ZoneId): String? {
        val d = TodoDates.due(task.due, zone) ?: return null
        val day = d.date.atZone(zone).toLocalDate()
        val today = now.atZone(zone).toLocalDate()
        val word = when (day) {
            today -> "Today"; today.plusDays(1) -> "Tomorrow"; today.minusDays(1) -> "Yesterday"
            else -> day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "MMM d" else "MMM d, yyyy", java.util.Locale.US))
        }
        return if (d.hasTime) "$word, " + d.date.atZone(zone).format(DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US)) else word
    }

    fun overdue(task: TodoTask, now: Instant, zone: ZoneId): Boolean {
        if (task.isDone) return false
        val d = TodoDates.due(task.due, zone) ?: return false
        return if (d.hasTime) d.date < now else TodoDates.startOfDay(d.date, zone) < TodoDates.startOfDay(now, zone)
    }
}

// Lenient readers (a field of the wrong type reads as missing).
private fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content
private fun JsonObject.i(k: String): Int? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.content?.toDoubleOrNull()?.toInt()
private fun JsonObject.d(k: String): Double? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.content?.toDoubleOrNull()
private fun JsonObject.b(k: String): Boolean? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.booleanOrNull
private fun JsonObject.strings(k: String): List<String> =
    (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()
