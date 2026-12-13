package net.sitekings.hermeshq.more

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Upstream `TodoWords`: how a task's page, history and logbook say things. */
object TodoWords {
    fun monthDay(at: Instant, now: Instant, zone: ZoneId): String {
        val d = at.atZone(zone).toLocalDate()
        return d.format(DateTimeFormatter.ofPattern(if (d.year == now.atZone(zone).year) "MMM d" else "MMM d, yyyy", Locale.US))
    }

    /** "Today", "Tomorrow", "Yesterday" or "Nov 12". */
    fun day(at: Instant, now: Instant, zone: ZoneId): String {
        val d = at.atZone(zone).toLocalDate(); val today = now.atZone(zone).toLocalDate()
        return when (d) {
            today -> "Today"; today.plusDays(1) -> "Tomorrow"; today.minusDays(1) -> "Yesterday"
            else -> monthDay(at, now, zone)
        }
    }

    /** "5:00 PM". */
    fun clock(at: Instant, zone: ZoneId): String = at.atZone(zone).format(DateTimeFormatter.ofPattern("h:mm a", Locale.US))

    /** "Just now", "12 min ago", "3 h ago", "Nov 2". */
    fun ago(raw: String?, now: Instant, zone: ZoneId): String {
        val at = TodoDates.moment(raw, zone) ?: return ""
        val s = now.epochSecond - at.epochSecond
        return when {
            s < 60 -> "Just now"
            s < 3600 -> "${s / 60} min ago"
            s < 86_400 -> "${s / 3600} h ago"
            else -> day(at, now, zone)
        }
    }

    /** History's foot: "Added by you · Nov 2", "Added from your chat with Atlas · Today", "Imported from Reminders". */
    fun origin(task: TodoTask, now: Instant, zone: ZoneId, botName: (String?) -> String): String {
        val source = when (task.sourceKind) {
            "chat" -> "Added from your chat with ${botName(task.sourceProfile ?: task.createdBy ?: task.helper)}"
            "reminders" -> "Imported from Reminders"
            else -> task.createdBy?.takeIf { it != "you" && it.isNotEmpty() }?.let { "Added by ${botName(it)}" } ?: "Added by you"
        }
        val created = TodoDates.moment(task.createdAt, zone) ?: return source
        return "$source · ${day(created, now, zone)}"
    }

    /** "Watching for a reply from Ivy". */
    fun watching(task: TodoTask): String? {
        val w = task.watch.trim()
        if (w.isEmpty() || task.isDone) return null
        val article = listOf("A ", "An ", "The ", "Any ", "Their ", "His ", "Her ").any { w.startsWith(it) }
        return "Watching for " + if (article) w.take(1).lowercase() + w.drop(1) else w
    }

    /** The brief's state line: "Atlas is on it", "Ready for you", "Atlas needs you", "To do", "Done". */
    fun stateWords(task: TodoTask, botName: (String?) -> String): String = when (task.status) {
        "working" -> "${botName(task.helper)} is on it"
        "ready" -> "Ready for you"
        "needs_you" -> "${botName(task.helper)} needs you"
        "done" -> "Done"
        else -> "To do"
    }

    /** The who row's words: "You", "You & Atlas", "Atlas". */
    fun who(task: TodoTask, botName: (String?) -> String): String = when (task.whoKind) {
        "together" -> "You & ${botName(task.helper)}"
        "bot" -> botName(task.helper)
        else -> "You"
    }

    const val HELP_QUESTION = "Help me with this: ask me which parts you should take, then start them."

    /** A first message in a task's chat: your words, then the task's details for the bot (its tools take the id). */
    fun askMessage(question: String, task: TodoTask): String {
        val lines = mutableListOf(question.trim(), "", "About my task “${task.title}”")
        task.notes.trim().takeIf { it.isNotEmpty() }?.let { lines += "Notes: $it" }
        if (task.steps.isNotEmpty()) {
            lines += "Steps:"
            task.steps.forEach { lines += "- [${if (it.done) "x" else " "}] ${it.title} (${if (it.who == "bot") "you" else "me"})" }
        }
        if (task.statusNote.isNotEmpty()) lines += "Status: ${task.statusNote}"
        lines += "(Task id ${task.id})"
        return lines.joinToString("\n")
    }

    /** The task's chat's own title: unique per task, within Hermes's 100 characters. */
    fun sessionTitle(task: TodoTask): String {
        val name = task.title.trim()
        val short = if (name.length > 70) name.take(69) + "…" else name
        return "Task: $short · ${task.id.take(6)}"
    }
}

/** One time bucket in the Completed Logbook. */
data class TodoLogbookGroup(val id: String, val title: String, val tasks: List<TodoTask>)

/** Upstream `TodoViews.logbook`, `tagCandidates`, `allTags`. */
object TodoBook {
    /** Every finished task, newest first, in Today, Yesterday, This Week, Earlier This Month, then by month. */
    fun logbook(tasks: List<TodoTask>, query: String = "", now: Instant, zone: ZoneId): List<TodoLogbookGroup> {
        val words = query.trim().lowercase()
        val done = tasks.filter { t ->
            t.isDone && (words.isEmpty() || (listOf(t.title, t.notes, t.statusNote) + t.steps.map { it.title } + t.tags).any { it.lowercase().contains(words) })
        }
        fun finished(t: TodoTask) = TodoDates.moment(t.doneAt, zone) ?: TodoDates.moment(t.updatedAt, zone) ?: TodoDates.moment(t.createdAt, zone)
        val sorted = done.sortedWith(compareBy<TodoTask>({ finished(it) ?: Instant.MIN }, { it.id }).reversed())
        val today = now.atZone(zone).toLocalDate()
        val order = mutableListOf<String>(); val titles = HashMap<String, String>(); val buckets = HashMap<String, MutableList<TodoTask>>()
        for (t in sorted) {
            val at = finished(t)
            val day: LocalDate? = at?.atZone(zone)?.toLocalDate()
            val (key, title) = when {
                day == null -> "earlier" to "Earlier"
                day >= today -> "today" to "Today"
                day >= today.minusDays(1) -> "yesterday" to "Yesterday"
                day >= today.minusDays(6) -> "week" to "This Week"
                day.year == today.year && day.month == today.month -> "month" to "Earlier This Month"
                else -> String.format(Locale.US, "%04d-%02d", day.year, day.monthValue) to day.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US))
            }
            if (key !in buckets) { order += key; titles[key] = title }
            buckets.getOrPut(key) { mutableListOf() } += t
        }
        return order.map { TodoLogbookGroup(it, titles[it] ?: it, buckets[it] ?: emptyList()) }
    }

    /** A row's time: the clock for today and yesterday, else the day. */
    fun finishedLabel(t: TodoTask, now: Instant, zone: ZoneId): String {
        val at = TodoDates.moment(t.doneAt ?: t.updatedAt ?: t.createdAt, zone) ?: return ""
        val day = TodoWords.day(at, now, zone)
        return if (day == "Today" || day == "Yesterday") TodoWords.clock(at, zone) else day
    }

    /** Typed tags: split on commas and new lines, "#" dropped, 30 characters at most, no repeats (any case). */
    fun tagCandidates(text: String): List<String> {
        val out = mutableListOf<String>(); val seen = HashSet<String>()
        for (part in text.split(Regex("[,\\n]"))) {
            val tag = part.trim().trimStart('#').trim().take(30)
            if (tag.isNotEmpty() && seen.add(tag.lowercase())) out += tag
        }
        return out
    }

    /** Every tag in use, most used first, then A to Z; one spelling per tag (the first seen). */
    fun allTags(tasks: List<TodoTask>): List<String> {
        val counts = HashMap<String, Int>(); val canonical = LinkedHashMap<String, String>()
        for (t in tasks) for (raw in t.tags) {
            val clean = raw.trim(); if (clean.isEmpty()) continue
            val key = clean.lowercase()
            counts[key] = (counts[key] ?: 0) + 1
            canonical.putIfAbsent(key, clean)
        }
        return counts.keys.sortedWith(compareByDescending<String> { counts[it] ?: 0 }.thenBy(String.CASE_INSENSITIVE_ORDER) { canonical[it] ?: it })
            .mapNotNull { canonical[it] }
    }
}

/** Upstream `TaskTagPickerModel`: tap a tag to toggle it, or type new ones (commas between); ten at most. */
class TodoTagPicker(selected: List<String>, existing: List<String>, private val onSave: (List<String>) -> Unit) {
    var selected: List<String> = selected; private set
    var allKnown: List<String> = unique(selected + existing); private set
    var input: String = ""

    private fun unique(tags: List<String>): List<String> {
        val seen = HashSet<String>()
        return tags.filter { seen.add(it.lowercase()) }
    }

    val query: String get() = input.trim().trimStart('#').trim()
    val slots: Int get() = maxOf(0, MAX - selected.size)

    val filteredKnown: List<String> get() {
        val q = query.lowercase()
        if (q.isEmpty() || slots == 0 || input.any { it == ',' || it == '\n' }) return allKnown
        return allKnown.filter { it.lowercase().contains(q) }
    }

    private val typed: List<String> get() = TodoBook.tagCandidates(input)

    val canAddTyped: Boolean get() = typed.any { !isSelected(it) }

    fun isSelected(tag: String) = selected.any { it.equals(tag, ignoreCase = true) }

    fun toggle(tag: String) {
        val i = selected.indexOfFirst { it.equals(tag, ignoreCase = true) }
        if (i >= 0) selected = selected.toMutableList().also { it.removeAt(i) }
        else if (selected.size < MAX) selected = selected + tag
    }

    fun addFromInput() {
        val parsed = typed
        if (parsed.isEmpty()) return
        val next = selected.toMutableList()
        for (t in parsed) if (next.none { it.equals(t, ignoreCase = true) } && next.size < MAX) next += t
        selected = next
        allKnown = unique(allKnown + selected)
        input = parsed.filter { !isSelected(it) }.joinToString(", ")
    }

    /** Saves the picked tags (with any typed ones); false while typed tags are left that don't fit. */
    fun commit(): Boolean {
        if (typed.isNotEmpty()) addFromInput()
        if (canAddTyped) return false
        onSave(selected)
        return true
    }

    fun footer(): String = if (slots == 0) "No slots left. Remove a selected tag to add another, or clear the field to save."
        else "$slots of $MAX slots left. Separate new tags with commas."

    companion object { const val MAX = 10 }
}
