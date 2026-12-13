package net.sitekings.hermeshq.pages.kanban

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.pages.pgString
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * The board model (docs/spec/1x-pages.md §4.3–§4.5), ported from upstream `HermesKit/Pages/KanbanModel.swift` with its
 * `Tests/Pages/KanbanModelTests.swift` as the oracle. Pure functions on value snapshots; times are epoch seconds.
 */
object KanbanModel {
    /** Chips in workflow order, except Blocked: it is often waiting on you, so it leads. */
    val statusOrder = listOf("blocked", "triage", "todo", "scheduled", "ready", "running", "review", "done")

    val statusHelp = mapOf(
        "blocked" to "Waiting on something, often you.",
        "triage" to "A bot turns the idea into a proper task first.",
        "todo" to "Waits until the tasks it depends on are done.",
        "scheduled" to "Waiting for its scheduled time.",
        "ready" to "The assigned bot picks it up within a minute.",
        "running" to "A bot is working on it.",
        "review" to "A bot is checking the work.",
        "done" to "Finished. The result is on the task.",
    )

    /** A status's list heading, "2 Tasks · A bot is working on it": the help without its full stop. */
    fun groupHeading(count: Int, status: String): String {
        val help = (statusHelp[status] ?: "").removeSuffix(".")
        val tasks = "$count ${if (count == 1) "Task" else "Tasks"}"
        return if (help.isEmpty()) tasks else "$tasks · $help"
    }

    /** The line under a task's title: a running task names the bot doing it. */
    fun statusLine(status: String, worker: String?): String =
        if (status == "running" && !worker.isNullOrEmpty()) "$worker is working on it." else statusHelp[status] ?: ""

    fun priorityWords(priority: Int): String = if (priority == 0) "None" else "$priority (higher goes first)"

    /** An unassigned task's Assigned To: the board's default bot runs it when there is one, else no one does. */
    fun nobodyWords(defaultBot: String): String = if (defaultBot.isEmpty()) "No One" else "$defaultBot (default)"

    val statusLabels = mapOf(
        "triage" to "Triage", "todo" to "Todo", "scheduled" to "Scheduled", "ready" to "Ready", "running" to "Running",
        "blocked" to "Blocked", "review" to "Review", "done" to "Done", "archived" to "Archived",
    )

    fun label(status: String): String =
        statusLabels[status] ?: (status.take(1).uppercase() + status.drop(1)).replace("_", " ")

    /** System-owned targets: a card may leave them, never be moved into them. */
    val lockedColumns = setOf("review", "running", "scheduled")
    fun isLocked(status: String) = status in lockedColumns

    private val lockedReasons = mapOf(
        "review" to "A bot moves tasks into Review when it checks the work.",
        "running" to "A bot moves a task into Running when it starts work on it.",
        "scheduled" to "A bot schedules a task when it gives it a time to start.",
    )

    fun lockedReason(status: String): String = lockedReasons[status] ?: "${label(status)} is set by the board."

    /** The chips a board shows: every known status in order, then any the backend adds, never `archived`. */
    fun chipOrder(columns: List<String>): List<String> =
        statusOrder.filter { it in columns } + columns.filter { it !in statusOrder && it != "archived" }

    fun statusCounts(board: KanbanBoard): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        board.columns.forEach { if (it.name !in out) out[it.name] = it.tasks.size }
        return out
    }

    /** The first status with work in it (Done last, it is history), else the first chip. */
    fun defaultStatus(order: List<String>, counts: Map<String, Int>): String {
        order.firstOrNull { it != "done" && (counts[it] ?: 0) > 0 }?.let { return it }
        if ((counts["done"] ?: 0) > 0) return "done"
        return order.firstOrNull() ?: "triage"
    }

    fun matches(task: KanbanTask, query: String): Boolean {
        val words = query.trim().lowercase()
        return words.isEmpty() || "${task.title} ${task.body ?: ""} ${task.id}".lowercase().contains(words)
    }

    fun filter(board: KanbanBoard, query: String): KanbanBoard {
        if (query.isBlank()) return board
        return board.copy(columns = board.columns.map { c -> KanbanColumn(c.name, c.tasks.filter { matches(it, query) }) })
    }

    private val months = listOf(
        "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December",
    )

    /** Done reads as history: Today, Yesterday, This Week, then months ("September", "June 2025"). */
    fun doneGroup(seconds: Double?, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        if (seconds == null || seconds <= 0) return "Earlier"
        val date = Instant.ofEpochMilli((seconds * 1000).toLong()).atZone(zone).toLocalDate()
        val today = now.atZone(zone).toLocalDate()
        val days = ChronoUnit.DAYS.between(date, today)
        if (days <= 0) return "Today"
        if (days == 1L) return "Yesterday"
        if (days < 7) return "This Week"
        val month = months[date.monthValue - 1]
        return if (date.year == today.year) month else "$month ${date.year}"
    }

    /** Consecutive runs under one heading, in the order given. */
    fun <T> groupBy(items: List<T>, heading: (T) -> String): List<Pair<String, List<T>>> {
        val groups = ArrayList<Pair<String, MutableList<T>>>()
        for (item in items) {
            val name = heading(item)
            val last = groups.lastOrNull()
            if (last != null && last.first == name) last.second.add(item) else groups.add(name to mutableListOf(item))
        }
        return groups
    }

    private fun nowSeconds(now: Instant) = now.toEpochMilli() / 1000.0

    /** "4m", "3h", "2d", "5w", "4mo", "1y" ("now" under a minute; "" for no time). */
    fun shortAge(seconds: Double?, now: Instant = Instant.now()): String {
        if (seconds == null || seconds <= 0) return ""
        val elapsed = maxOf(0.0, nowSeconds(now) - seconds)
        return when {
            elapsed < 60 -> "now"
            elapsed < 3600 -> "${(elapsed / 60).toInt()}m"
            elapsed < 86_400 -> "${(elapsed / 3600).toInt()}h"
            elapsed < 86_400 * 14 -> "${(elapsed / 86_400).toInt()}d"
            elapsed < 86_400 * 60 -> "${(elapsed / (86_400 * 7)).toInt()}w"
            elapsed < 86_400 * 365 -> "${(elapsed / (86_400 * 30)).toInt()}mo"
            else -> "${(elapsed / (86_400 * 365)).toInt()}y"
        }
    }

    /** The task page's Running For, units spelled out ("" for no time). Rows keep `shortAge`. */
    fun runningFor(seconds: Double?, now: Instant = Instant.now()): String {
        if (seconds == null || seconds <= 0) return ""
        val elapsed = maxOf(0.0, nowSeconds(now) - seconds)
        return when {
            elapsed < 60 -> "Just started"
            elapsed < 3600 -> "${(elapsed / 60).toInt()} min"
            elapsed < 86_400 -> "${(elapsed / 3600).toInt()} hr"
            else -> (elapsed / 86_400).toInt().let { if (it == 1) "1 day" else "$it days" }
        }
    }

    /** "3h ago", "Just now", "". */
    fun ago(seconds: Double?, now: Instant = Instant.now()): String {
        val age = shortAge(seconds, now)
        return when (age) { "" -> ""; "now" -> "Just now"; else -> "$age ago" }
    }

    fun blockReason(kind: String?): String = when (kind) {
        "needs_input" -> "Needs your input"
        "dependency" -> "Waiting on another task"
        "capability" -> "Missing a tool or skill"
        "transient" -> "Will try again"
        else -> "Needs you"
    }

    /** The step a person usually takes from a status (the row menu's first item, the task page's primary button). */
    fun quickMove(status: String): Pair<String, String>? = when (status) {
        "blocked" -> "ready" to "Unblock"
        "triage", "todo" -> "ready" to "Mark Ready"
        "done" -> "ready" to "Reopen"
        else -> null
    }

    /** The row's meta bits (§4.4): who, why it waits, how long, comments. Red bits are flagged. */
    data class MetaBit(val text: String, val alert: Boolean = false)

    fun rowMeta(task: KanbanTask, who: String, fallbackName: String, now: Instant = Instant.now()): List<MetaBit> {
        val bits = ArrayList<MetaBit>()
        val unassignedReady = task.status == "ready" && task.assignee == null
        bits += MetaBit(
            when {
                task.assignee != null -> who
                unassignedReady && fallbackName.isNotEmpty() -> fallbackName
                else -> "No One"
            },
        )
        when {
            task.status == "blocked" -> bits += MetaBit(blockReason(task.blockKind), alert = true)
            unassignedReady && fallbackName.isEmpty() -> bits += MetaBit("No one assigned, won’t run", alert = true)
            task.status == "running" -> shortAge(task.currentRunStartedAt ?: task.startedAt, now).takeIf { it.isNotEmpty() }
                ?.let { bits += MetaBit("Running $it") }
            else -> shortAge(if (task.status == "done") task.completedAt ?: task.createdAt else task.createdAt, now)
                .takeIf { it.isNotEmpty() }?.let { bits += MetaBit(it) }
        }
        val comments = task.commentCount ?: 0
        if (comments > 0) bits += MetaBit(if (comments == 1) "1 comment" else "$comments comments")
        return bits
    }

    /** The card leaves its column and goes to the top of the target (an optimistic edit). */
    fun moveCard(board: KanbanBoard, id: String, to: String, token: Int = 0): KanbanBoard {
        var moved: KanbanTask? = null
        val columns = board.columns.map { c ->
            KanbanColumn(c.name, c.tasks.filter { t ->
                if (t.id == id) { moved = t.copy(status = to, editToken = token); false } else true
            })
        }
        val m = moved ?: return board
        return board.copy(columns = columns.map { if (it.name == to) KanbanColumn(it.name, listOf(m) + it.tasks) else it })
    }

    fun removeCard(board: KanbanBoard, id: String): KanbanBoard =
        board.copy(columns = board.columns.map { c -> KanbanColumn(c.name, c.tasks.filter { it.id != id }) })

    fun editCard(board: KanbanBoard, id: String, token: Int, edit: (KanbanTask) -> KanbanTask): KanbanBoard =
        board.copy(columns = board.columns.map { c ->
            KanbanColumn(c.name, c.tasks.map { if (it.id == id) edit(it).copy(editToken = token) else it })
        })

    private data class Located(val column: String, val index: Int, val task: KanbanTask)

    private fun locate(board: KanbanBoard, id: String): Located? {
        for (c in board.columns) {
            val i = c.tasks.indexOfFirst { it.id == id }
            if (i >= 0) return Located(c.name, i, c.tasks[i])
        }
        return null
    }

    /** R21: one failed optimistic write undone on its own task, only while the task is still what this write left. */
    fun restoreTask(now: KanbanBoard, before: KanbanBoard, after: KanbanBoard, id: String): KanbanBoard {
        val mine = locate(after, id)
        val current = locate(now, id)
        if (mine?.task != current?.task || mine?.column != current?.column) return now
        val was = locate(before, id)
        val out = now.columns.map { c -> KanbanColumn(c.name, c.tasks.filter { it.id != id }) }
        if (was == null) return now.copy(columns = out)
        return now.copy(columns = out.map { c ->
            if (c.name != was.column) c
            else KanbanColumn(c.name, c.tasks.toMutableList().apply { add(minOf(was.index, size), was.task) })
        })
    }

    const val DEFAULT_BOARD_SLUG = "default"
    fun canDelete(slug: String): Boolean = slug.isNotEmpty() && slug != DEFAULT_BOARD_SLUG

    /** Delete Board's confirmation: what goes with it, and that the gateway keeps a copy. */
    fun deleteBoardMessage(title: String, total: Int?): String {
        val tasks = when (val n = total ?: 0) {
            0 -> "It has no tasks."
            1 -> "Its 1 task goes with it."
            else -> "Its $n tasks go with it."
        }
        return "“$title” leaves Kanban on every device. $tasks Hermes keeps an archived copy on your gateway computer."
    }

    private val upperWords = setOf("ai", "ha", "ui", "ux", "api", "ios", "qa", "seo", "crm", "kpi", "mvp")

    /** A board's name as people read it: its own name, else its slug in words. */
    fun boardTitle(slug: String, name: String?): String {
        val n = name?.trim()
        if (!n.isNullOrEmpty() && n != slug) return n
        if (slug.isEmpty() || slug == DEFAULT_BOARD_SLUG) return "Default Board"
        return slug.split('-', '_').filter { it.isNotEmpty() }.joinToString(" ") { w ->
            when {
                w in upperWords -> w.uppercase()
                w == "saas" -> "SaaS"
                else -> w.take(1).uppercase() + w.drop(1)
            }
        }
    }

    // ---- Activity words ------------------------------------------------------------------------------------

    private fun payloadObject(payload: JsonElement): JsonObject? = when {
        payload is JsonObject -> payload
        payload is JsonPrimitive && payload !is JsonNull && payload.isString ->
            runCatching { HermesJson.parseToJsonElement(payload.content) as? JsonObject }.getOrNull()
        else -> null
    }

    /** The plugin's wording for an event (`drawer.tsx` `eventText`). */
    fun eventText(kind: String, payload: JsonElement): Pair<String, String?> {
        val raw = (payload as? JsonPrimitive)?.takeIf { it.isString }?.content
        val p = payloadObject(payload) ?: run {
            if (!raw.isNullOrEmpty()) return kind.replace("_", " ") to raw
            JsonObject(emptyMap())
        }
        fun str(key: String) = p[key].pgString()?.takeIf { it.isNotEmpty() && p[key] is JsonPrimitive && (p[key] as JsonPrimitive).isString }
        fun col(key: String) = str(key)?.let(::label)
        return when (kind) {
            "created" -> {
                val where = col("status") ?: ""
                val assignee = str("assignee") ?: ""
                "created${if (where.isEmpty()) "" else " in $where"}${if (assignee.isEmpty()) "" else " · assigned to $assignee"}" to null
            }
            "status" -> {
                val reason = str("reason")
                "moved to ${col("status") ?: "?"}" to if (reason == "parent_reopened") "parent ${str("parent") ?: ""} reopened" else reason
            }
            "assigned" -> (str("assignee")?.let { "assigned to $it" } ?: "unassigned") to null
            "commented" -> "comment by ${str("author") ?: "someone"}" to null
            "claimed" -> (if (str("source_status") == "review") "claimed by a review agent" else "claimed by a worker") to null
            "spawned" -> "worker started" to p["pid"]?.takeIf { it !is JsonNull }?.let { "pid ${it.pgString() ?: ""}" }
            "completed" -> "completed" to null
            "blocked" -> "blocked — needs human input" to str("reason")
            "unblocked" -> { val c = col("status") ?: ""; "unblocked${if (c.isEmpty()) " → Ready" else " → $c"}" to null }
            "reclaimed" -> "reclaimed — returned to the queue" to str("reason")
            "specified" -> "spec written by the triage agent" to null
            "promoted" -> "dependencies done — promoted to Ready" to null
            "scheduled" -> "scheduled for later" to str("reason")
            "archived" -> "archived" to null
            "reprioritized" -> "priority set to ${p["priority"].pgString() ?: "?"}" to null
            else -> {
                val detail = p.keys.sorted().mapNotNull { key ->
                    val v = p[key] as? JsonPrimitive ?: return@mapNotNull null
                    if (v is JsonNull) null else "$key=${v.pgString() ?: ""}"
                }.joinToString(" ")
                kind.replace("_", " ") to detail.ifEmpty { null }
            }
        }
    }

    /** The bot's own words for the two lines the plugin leaves raw (`model.ts` `activityLine`). */
    fun activityLine(kind: String, payload: JsonElement, line: Pair<String, String?>, botName: (String) -> String): Pair<String, String?> {
        val p = payloadObject(payload) ?: JsonObject(emptyMap())
        if (kind == "heartbeat") {
            p["note"].pgString()?.let { return "Progress update" to it }
            return "Progress update" to line.second?.replaceFirst(Regex("^note="), "")
        }
        if (kind == "commented") {
            p["author"].pgString()?.let { a -> return "Comment from ${if (a == "desktop") "you" else botName(a)}" to null }
        }
        return line
    }

    /** A reclaim writes an administrative note into the summary slot (hidden). */
    fun isAdminSummary(summary: String): Boolean = Regex("^status changed to \\w+ \\(dashboard/direct\\)$").matches(summary)

    /** How a failed deliberate write is titled (upstream `KanbanWriteWords.failureTitle`). */
    fun failureTitle(key: String): String? = when (key) {
        "move" -> "Couldn’t Move the Task"
        "assign" -> "Couldn’t Assign the Task"
        "priority" -> "Couldn’t Set the Priority"
        "body" -> "Couldn’t Save the Description"
        "comment" -> "Couldn’t Post the Comment"
        "restart" -> "Couldn’t Start the Task Again"
        "archive" -> "Couldn’t Archive the Task"
        "unarchive" -> "Couldn’t Undo the Archive"
        "delete" -> "Couldn’t Delete the Task"
        else -> null
    }

    /** "About 42K tokens · M" from an estimate answer's token count and complexity. */
    fun estimateWords(tokens: Double, complexity: String): String {
        fun g(v: Double): String = if (v == Math.rint(v)) v.toLong().toString() else v.toString()
        val compact = when {
            tokens >= 1_000_000 -> g(Math.round(tokens / 100_000) / 10.0) + "M"
            tokens >= 1000 -> g(Math.round(tokens / 100) / 10.0) + "K"
            else -> tokens.toInt().toString()
        }
        return "About $compact tokens${if (complexity.isEmpty()) "" else " · $complexity"}"
    }
}
