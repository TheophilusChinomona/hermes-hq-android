package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import net.sitekings.hermeshq.net.asObj
import java.time.Instant
import java.time.ZoneId

// [goals step 3] A goal's offers from `GET /tasks` (`offers`, hermes-hq-push 0.9.66): a goal to make, a plan, a weekly
// check-in, tasks for a goal. Upstream `TodoOffer` (goal fields), `GoalOffers` and `TodoOfferAnswer`.

data class TodoOfferTask(val title: String, val due: String? = null, val notes: String? = null, val who: String? = null, val bot: String? = null, val milestone: String? = null) {
    /** The bot it goes to, for a bot's task: its own `bot`, else the offering bot. */
    fun botFor(offer: TodoOffer): String? = if (who == "bot") (bot ?: offer.bot) else null

    companion object {
        fun from(e: JsonElement?): TodoOfferTask? {
            val o = e.asObj() ?: return null
            return TodoOfferTask(o.os("title") ?: return null, o.text("due"), o.text("notes"), o.text("who"), o.text("bot"), o.text("milestone"))
        }
    }
}

data class GoalOfferMilestone(val title: String, val due: String? = null)
data class GoalOfferMeasure(val unit: String = "", val start: Double = 0.0, val target: Double)
data class GoalPlanSetup(val name: String? = null, val why: String? = null, val due: String? = null, val measure: GoalOfferMeasure? = null) {
    val isEmpty: Boolean get() = name == null && why == null && due == null && measure == null
}

data class TodoOffer(
    val id: String,
    val bot: String = "default",
    val sessionId: String? = null,
    val at: String? = null,
    val list: String = "",
    val why: String = "",
    val tasks: List<TodoOfferTask> = emptyList(),
    /** "new" | "accepted" | "declined" | "undone". */
    val state: String = "new",
    val added: List<String> = emptyList(),
    /** "list" | "goal" | "plan" | "checkin" | "tasks". */
    val kind: String = "list",
    val goal: String? = null,
    val title: String = "",
    val summary: String = "",
    val due: String? = null,
    val measure: GoalOfferMeasure? = null,
    val milestones: List<GoalOfferMilestone> = emptyList(),
    val answeredAt: String? = null,
    val madeGoal: String? = null,
    val madeMilestones: List<String> = emptyList(),
    val plan: Boolean? = null,
    val inGoal: Boolean? = null,
    val kept: List<String> = emptyList(),
    val held: Boolean = false,
    val setup: GoalPlanSetup? = null,
    val builtOn: List<String> = emptyList(),
) {
    val isGoal: Boolean get() = kind != "list"
    val isWaiting: Boolean get() = state == "new"

    companion object {
        fun from(e: JsonElement?): TodoOffer? {
            val o = e.asObj() ?: return null
            val id = o.os("id") ?: return null
            val kind = o.text("kind") ?: "list"
            var list = o.os("list") ?: ""
            val title = o.text("title") ?: if (kind == "list") "" else list
            if (list.isEmpty()) list = title
            fun measure(e: JsonElement?): GoalOfferMeasure? {
                val m = e.asObj() ?: return null
                return GoalOfferMeasure(m.os("unit") ?: "", m.od("start") ?: 0.0, m.od("target") ?: return null)
            }
            val setup = o["setup"].asObj()?.let { s ->
                fun t(k: String) = s.os(k)?.trim()?.ifEmpty { null }
                GoalPlanSetup(t("name"), t("why"), t("due")?.take(10), measure(s["measure"]))
            }?.takeIf { !it.isEmpty }
            return TodoOffer(
                id, o.os("bot") ?: "default", o.text("session_id"), o.os("at"), list, o.os("why") ?: "",
                (o["tasks"] as? JsonArray)?.mapNotNull(TodoOfferTask::from) ?: emptyList(), o.os("state") ?: "new", o.strings("added"),
                kind, o.text("goal"), title, o.text("summary") ?: "", o.text("due"), measure(o["measure"]),
                (o["milestones"] as? JsonArray)?.mapNotNull { m -> m.asObj()?.let { mo -> mo.os("title")?.let { GoalOfferMilestone(it, mo.text("due")) } } } ?: emptyList(),
                o.text("answered_at"), o.text("made_goal"), o.strings("made_milestones"), o.ob("plan"), o.ob("in_goal"), o.strings("kept"),
                o.ob("held") ?: false, setup, o.strings("built_on"),
            )
        }
    }
}

/** `POST /tasks/offers/{id}`'s answer. */
data class TodoOfferAnswer(val rev: Int, val offer: TodoOffer, val goals: List<Goal>?) {
    companion object {
        fun from(e: JsonElement?): TodoOfferAnswer? {
            val o = e.asObj() ?: return null
            return TodoOfferAnswer(o.od("rev")?.toInt() ?: 0, TodoOffer.from(o["offer"]) ?: return null, (o["goals"] as? JsonArray)?.mapNotNull(Goal::from))
        }
    }
}

/** A button on a goal's offer card; a null [action] is Change It / Change (the goal's chat takes the cursor). */
data class GoalOfferButton(val title: String, val action: String?, val plan: Boolean = true, val inGoal: Boolean = true, val main: Boolean = false, val quiet: Boolean = false)

/** The card's foot: the buttons, or one line with Undo. */
data class GoalOfferFoot(val main: GoalOfferButton? = null, val others: List<GoalOfferButton> = emptyList(), val quiet: GoalOfferButton? = null,
    val line: String? = null, val good: Boolean = false, val undo: Boolean = false)

data class GoalSetupRow(val key: String, val label: String, val value: String)

object GoalOffers {
    /** The rows a card lists, at most this many (the rest are "N more ›"). */
    const val SHOWN = 3
    const val BUILT_ON_HEADER = "Built on"
    const val SETUP_HEADER = "Also sets"
    const val BUILT_ON_SHOWN = 3

    fun count(n: Int) = if (n == 1) "1 task" else "$n tasks"

    private fun oldestFirst(a: List<TodoOffer>) = a.sortedWith(compareBy<TodoOffer>({ TodoDates.moment(it.at) ?: Instant.MIN }, { it.id }))

    /** A goal's offers that wait for you (held ones never show). */
    fun waiting(all: List<TodoOffer>) = all.filter { it.isGoal && it.isWaiting && !it.held }

    /** The top of Today: one at a time, the oldest first. An offer for a goal you no longer have waits. */
    fun today(all: List<TodoOffer>, goals: List<Goal>): TodoOffer? {
        val known = goals.filter { it.isActive }.map { it.id }.toSet()
        return oldestFirst(waiting(all).filter { o -> o.goal?.let { it in known } ?: true }).firstOrNull()
    }

    /** On a goal's page: what waits for it, and what you accepted (its card keeps Undo), oldest first. */
    fun onGoal(all: List<TodoOffer>, goal: String) =
        oldestFirst(all.filter { it.isGoal && !it.held && (it.goal == goal || it.madeGoal == goal) && (it.isWaiting || it.state == "accepted") })

    /** The quiet word after the goal's name. */
    fun tag(o: TodoOffer) = when (o.kind) {
        "goal" -> "new goal"
        "plan" -> "plan"
        "tasks" -> "add ${count(o.tasks.size)}?"
        else -> ""
    }

    /** "Hermes · Monday check-in" (the goal's slot's day, else the day it came). */
    fun checkinHead(o: TodoOffer, goal: Goal?, botName: (String?) -> String, zone: ZoneId = ZoneId.systemDefault()): String {
        val review = goal?.review
        val day = when {
            review != null && review.day in GoalBots.WEEKDAYS.indices -> GoalBots.WEEKDAYS[review.day]
            TodoDates.moment(o.at) != null -> GoalBots.WEEKDAYS[TodoDates.moment(o.at)!!.atZone(zone).dayOfWeek.value - 1]
            else -> "Weekly"
        }
        return "${botName(o.bot)} · $day check-in"
    }

    fun milestoneCount(n: Int) = if (n == 1) "1 milestone" else "$n milestones"

    /** What a plan rests on: each one line, at most 90 characters, three at most. */
    fun builtOn(o: TodoOffer): List<String> {
        if (o.kind != "plan") return emptyList()
        return o.builtOn.map { line ->
            val flat = line.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
            if (flat.length > 90) flat.take(89) + "…" else flat
        }.filter { it.isNotEmpty() }.take(BUILT_ON_SHOWN)
    }

    /** What accepting a plan also changes on its goal: Name, Why, Number, By. */
    fun setupRows(o: TodoOffer, now: Instant, zone: ZoneId = ZoneId.systemDefault()): List<GoalSetupRow> {
        val setup = o.setup?.takeIf { o.kind == "plan" } ?: return emptyList()
        val rows = ArrayList<GoalSetupRow>()
        setup.name?.let { rows += GoalSetupRow("name", "Name", it) }
        setup.why?.let { rows += GoalSetupRow("why", "Why", it) }
        setup.measure?.let { m -> rows += GoalSetupRow("measure", "Number", GoalViews.measureWords(GoalMeasure(m.unit, m.start, m.target), unit = true)) }
        setup.due?.let { due -> GoalViews.dateRow(Goal(id = "", title = "", due = due), now, zone)?.let { rows += GoalSetupRow("due", "By", it.drop(3)) } }
        return rows
    }

    /** A task's who: "You", or the bot's name. */
    fun who(t: TodoOfferTask, o: TodoOffer, botName: (String?) -> String) = t.botFor(o)?.let { botName(it) } ?: "You"

    /** Under a tasks card from a bot that isn't on the goal. */
    fun leadNote(o: TodoOffer, goal: Goal?, botName: (String?) -> String): String? {
        val lead = goal?.lead ?: return null
        if (o.kind != "tasks" || o.bot == lead || o.bot in goal.helpers) return null
        val review = goal.review
        if (review == null || review.day !in GoalBots.WEEKDAYS.indices) return "${botName(lead)} leads this goal."
        return "${botName(lead)} leads this goal and sees them at ${GoalBots.WEEKDAYS[review.day]}’s check-in."
    }

    /** The card's answers, the filled one first. */
    fun buttons(o: TodoOffer): List<GoalOfferButton> {
        if (!o.isWaiting) return emptyList()
        val hasPlan = o.milestones.isNotEmpty() || o.tasks.isNotEmpty()
        return when (o.kind) {
            "goal" -> listOfNotNull(
                GoalOfferButton("Make This Goal", "accept", main = true), GoalOfferButton("Not Now", "decline"),
                if (hasPlan) GoalOfferButton("Keep the Goal, No Plan", "accept", plan = false, quiet = true) else null,
            )
            "plan" -> listOf(GoalOfferButton("Use This Plan", "accept", main = true), GoalOfferButton("Change It", null),
                GoalOfferButton("Keep the Goal, No Plan", "accept", plan = false, quiet = true))
            "checkin" -> {
                val n = o.tasks.size
                listOf(GoalOfferButton(if (n == 0) "Got It" else "Add These $n", "accept", main = true), GoalOfferButton("Change", null), GoalOfferButton("Not Now", "decline"))
            }
            else -> listOf(GoalOfferButton("Add to Goal", "accept", main = true), GoalOfferButton("Just Tasks", "accept", inGoal = false), GoalOfferButton("No", "decline"))
        }
    }

    /** What an answered card says in place of its buttons; null while it waits. */
    fun done(o: TodoOffer): String? {
        val n = o.added.size
        return when (o.state) {
            "accepted" -> when (o.kind) {
                "goal" -> if (o.plan == false) "Made the goal, no plan" else if (n > 0) "Made the goal and added ${count(n)}" else "Made the goal"
                "plan" -> {
                    val m = o.madeMilestones.size
                    val parts = listOfNotNull(if (m > 0) milestoneCount(m) else null, if (n > 0) count(n) else null)
                    if (parts.isEmpty()) "Plan added" else "Added " + parts.joinToString(" and ")
                }
                "checkin" -> if (n > 0) "Added ${count(n)}" else "Seen"
                else -> if (o.inGoal == false) "Added ${count(n)}, no goal" else "Added ${count(n)} to the goal"
            }
            "declined" -> if (o.kind == "plan") "Kept the goal, no plan" else "Not now"
            "undone" -> if (o.kept.isEmpty()) "Undone" else "Undone, except what you changed"
            else -> null
        }
    }

    /** The card's foot as the offer stands now. [past]: answered more than a day ago. */
    fun foot(o: TodoOffer, past: Boolean): GoalOfferFoot {
        if (past) return GoalOfferFoot(line = "Answered")
        val buttons = buttons(o)
        buttons.firstOrNull { it.main }?.let { main ->
            return GoalOfferFoot(main, buttons.filter { !it.main && !it.quiet }, buttons.firstOrNull { it.quiet })
        }
        return GoalOfferFoot(line = done(o) ?: "Answered", good = o.state == "accepted", undo = o.state == "accepted")
    }

    /** The card's head, spoken. */
    fun spoken(o: TodoOffer, goal: Goal?, botName: (String?) -> String): String {
        val name = o.title.ifEmpty { goal?.title ?: "a goal" }
        return when (o.kind) {
            "goal" -> "${botName(o.bot)} suggests a goal: $name"
            "plan" -> "${botName(o.bot)}’s plan for $name"
            "checkin" -> checkinHead(o, goal, botName) + ", $name"
            else -> "${botName(o.bot)} has ${count(o.tasks.size)} for $name"
        }
    }

    /** The card as it shows the moment you tap (the gateway's answer replaces it). */
    fun shown(o: TodoOffer, action: String, plan: Boolean, inGoal: Boolean): TodoOffer = when (action) {
        "accept" -> if (o.kind == "plan" && !plan) o.copy(state = "declined") else o.copy(state = "accepted", plan = plan, inGoal = inGoal)
        "decline" -> o.copy(state = "declined")
        "undo" -> o.copy(state = "undone")
        else -> o
    }
}

private fun JsonObject.os(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content
private fun JsonObject.text(k: String): String? = os(k)?.ifEmpty { null }
private fun JsonObject.od(k: String): Double? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.content?.toDoubleOrNull()
private fun JsonObject.ob(k: String): Boolean? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }?.booleanOrNull
private fun JsonObject.strings(k: String): List<String> = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()
