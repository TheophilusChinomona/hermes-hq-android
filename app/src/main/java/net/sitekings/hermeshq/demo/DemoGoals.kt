package net.sitekings.hermeshq.demo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.more.Goal
import net.sitekings.hermeshq.more.GoalMeasure
import net.sitekings.hermeshq.more.GoalMilestone
import net.sitekings.hermeshq.more.GoalReview
import net.sitekings.hermeshq.more.GoalStands
import net.sitekings.hermeshq.more.GoalWire
import java.time.Instant

/** The demo's goals: kept as [Goal]s, changed with the app's own rules (`GoalWire.applying`), sent as the add-on writes them. */
internal object DemoGoals {
    fun json(g: Goal): JsonObject = buildJsonObject {
        put("id", g.id); put("rev", g.rev); put("title", g.title); put("why", g.why); put("status", g.status)
        g.statusAt?.let { put("status_at", it) }
        g.color?.let { put("color", it) }
        g.due?.let { put("due", it) }
        put("position", g.position)
        g.measure?.let { m -> put("measure", measure(m)) }
        put("milestones", JsonArray(g.milestones.map { m ->
            buildJsonObject {
                put("id", m.id); put("title", m.title); m.due?.let { put("due", it) }; put("done", m.done); m.doneAt?.let { put("done_at", it) }
            }
        }))
        g.createdAt?.let { put("created_at", it) }
        g.updatedAt?.let { put("updated_at", it) }
        put("lead", g.lead?.let(::JsonPrimitive) ?: JsonNull)
        put("helpers", JsonArray(g.helpers.map(::JsonPrimitive)))
        put("adds", g.adds)
        put("review", g.review?.json() ?: JsonNull)
        put("known_to_all", g.knownToAll)
        g.stands?.let { s -> put("stands", buildJsonObject { put("by", s.by); s.at?.let { put("at", it) }; put("text", s.text); put("next", s.next) }) }
        g.chat?.let { put("chat", it.json()) }
        g.keptAt?.let { put("kept_at", it) }
        g.offer?.let { o -> put("offer", buildJsonObject { put("what", o.what); put("by", o.by); put("text", o.text); o.at?.let { put("at", it) }; put("kept", o.kept) }) }
    }

    private fun measure(m: GoalMeasure): JsonElement = buildJsonObject {
        put("unit", m.unit); put("start", m.start); put("target", m.target); put("now", m.now)
        m.at?.let { put("at", it) }
        put("source", m.source.json())
        m.checkedAt?.let { put("checked_at", it) }
        put("history", buildJsonArray { m.history.forEach { r -> add(buildJsonObject { r.at?.let { put("at", it) }; put("value", r.value) }) } })
    }

    /** A new goal from POST /goals: the body's fields over a fresh one. */
    fun create(id: String, body: Map<String, JsonElement>, position: Double, now: Instant): Goal {
        val fresh = Goal(id = id, rev = 1, title = "", createdAt = now.toString(), statusAt = now.toString(), position = position)
        val made = GoalWire.applying(body.filterKeys { it !in setOf("id", "rev", "status") }, fresh, now)
        return made.copy(milestones = made.milestones.mapIndexed { i, m -> if (m.id.startsWith("local-")) m.copy(id = "$id-m${i + 1}") else m })
    }

    /** PATCH /goals/{id}: a stale rev is a 409 with the goal as it is; else the fields apply and rev moves on. */
    fun patch(g: Goal, body: Map<String, JsonElement>, now: Instant): Goal {
        val next = GoalWire.applying(body.filterKeys { it != "rev" }, g, now)
        return next.copy(rev = g.rev + 1, milestones = next.milestones.mapIndexed { i, m ->
            if (m.id.startsWith("local-")) m.copy(id = "${g.id}-r${g.rev + 1}-m${i + 1}") else m
        })
    }

    /** The seeded goal: a number, three milestones (one done), a lead and a helper, a check-in, where it stands. */
    fun seed(now: Instant, today: java.time.LocalDate): Goal = Goal(
        id = "goal-beta", rev = 3, title = "Launch the 2.5 beta", why = "Get real feedback before the spring release.",
        status = "active", statusAt = now.minusSeconds(20 * 86400L).toString(), color = "green", due = today.plusDays(40).toString(), position = 1.0,
        measure = GoalMeasure("testers", 0.0, 500.0, 180.0, now.minusSeconds(86400L).toString()),
        milestones = listOf(
            GoalMilestone("goal-beta-m1", "Feature freeze", today.minusDays(5).toString(), true, now.minusSeconds(5 * 86400L).toString()),
            GoalMilestone("goal-beta-m2", "Invite the first testers", today.plusDays(10).toString()),
            GoalMilestone("goal-beta-m3", "Fix the top crash reports", today.plusDays(30).toString()),
        ),
        createdAt = now.minusSeconds(20 * 86400L).toString(), updatedAt = now.minusSeconds(86400L).toString(),
        lead = "juniper", helpers = listOf("scout"), review = GoalReview(0, "09:00"),
        stands = GoalStands("juniper", now.minusSeconds(86400L).toString(), "180 testers have joined so far. The invite email goes to the second group this week.",
            "Send the second round of invites"),
    )

    /** A second goal, paused, so Someday shows. */
    fun someday(now: Instant): Goal = Goal(
        id = "goal-5k", rev = 1, title = "Run a 5K", status = "paused", statusAt = now.minusSeconds(3 * 86400L).toString(), color = "orange",
        position = 2.0, createdAt = now.minusSeconds(30 * 86400L).toString(),
    )

    /** [goals step 3] Juniper's plan for the beta, waiting at the top of Today and on the goal's page. */
    fun offer(now: Instant, today: java.time.LocalDate): kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.buildJsonObject {
        fun task(title: String, due: java.time.LocalDate, who: String, bot: String? = null) = kotlinx.serialization.json.buildJsonObject {
            put("title", kotlinx.serialization.json.JsonPrimitive(title)); put("due", kotlinx.serialization.json.JsonPrimitive(due.toString()))
            put("who", kotlinx.serialization.json.JsonPrimitive(who)); bot?.let { put("bot", kotlinx.serialization.json.JsonPrimitive(it)) }
        }
        put("id", kotlinx.serialization.json.JsonPrimitive("offer-beta-plan")); put("bot", kotlinx.serialization.json.JsonPrimitive("juniper"))
        put("at", kotlinx.serialization.json.JsonPrimitive(now.minusSeconds(3600).toString())); put("kind", kotlinx.serialization.json.JsonPrimitive("plan"))
        put("goal", kotlinx.serialization.json.JsonPrimitive("goal-beta")); put("title", kotlinx.serialization.json.JsonPrimitive("Launch the 2.5 beta"))
        put("state", kotlinx.serialization.json.JsonPrimitive("new"))
        put("built_on", kotlinx.serialization.json.JsonArray(listOf("The beta sign-up list on www.example.com", "About 3 hours a week").map { kotlinx.serialization.json.JsonPrimitive(it) }))
        put("tasks", kotlinx.serialization.json.JsonArray(listOf(
            task("Write the second invite email", today.plusDays(1), "bot", "juniper"),
            task("Pick 200 testers from the sign-up list", today.plusDays(2), "me"),
            task("Summarise this week's crash reports", today.plusDays(3), "bot", "scout"),
            task("Post the beta notes on the blog", today.plusDays(5), "me"),
        )))
    }
}
