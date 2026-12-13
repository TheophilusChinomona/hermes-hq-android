package net.sitekings.hermeshq.more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** Upstream Tests/Pages/GoalBotsTests.swift's and GoalSetupTests.swift's offer vectors: decoding, where a card shows, its words and buttons. */
class GoalOffersTest {
    private val zone = ZoneId.of("America/Chicago")
    /** Mon 2026-12-14 09:41 in Chicago. */
    private val now = ZonedDateTime.of(2026, 12, 14, 9, 41, 0, 0, zone).toInstant()
    private fun ago(days: Double): String = now.minusSeconds((days * 86_400).toLong()).toString()
    private val name = { p: String? -> mapOf("default" to "Hermes", "ivy" to "Ivy", "wren" to "Wren", "otto" to "Otto")[p ?: ""] ?: (p ?: "") }
    private fun goal(id: String = "g_1", lead: String? = null, helpers: List<String> = emptyList(), review: GoalReview? = null) =
        Goal(id = id, title = "Learn guitar", lead = lead, helpers = helpers, review = review)
    private fun offer(kind: String, id: String = "of_1", goal: String? = "g_1", bot: String = "default", state: String = "new",
                      tasks: Int = 0, milestones: Int = 0, at: String? = null, held: Boolean = false) =
        TodoOffer(id = id, bot = bot, at = at ?: ago(1.0), state = state, kind = kind, goal = goal, title = "Learn guitar", held = held,
            tasks = (0 until tasks).map { TodoOfferTask("Task ${it + 1}", who = "me") }, milestones = (0 until milestones).map { GoalOfferMilestone("Step ${it + 1}") })
    private fun decode(text: String) = TodoOffer.from(json(text))!!
    private fun plan(extra: String = "") = decode("""
        {"id": "of_1", "kind": "plan", "bot": "otto", "at": "2026-12-14T09:00:00-06:00", "goal": "g_1", "title": "x",
         "state": "new", "list": "", "tasks": [], "added": [], "milestones": [{"title": "A week of drawings"}]$extra}
    """)

    @Test fun eachGoalOfferKindDecodes() {
        val goal = decode("""
            {"id":"of_g","kind":"goal","bot":"default","session_id":"s1","at":"2026-12-14T08:00:00Z","goal":null,"title":"Grow tomatoes",
             "why":"Fresh ones","due":"2027-07-01","measure":{"unit":"lbs","start":0,"target":20},"milestones":[{"title":"Seedlings"},{"title":"Beds","due":"2027-04-01"}],
             "tasks":[{"title":"Buy seeds","who":"me","milestone":"Seedlings"},{"title":"Find a bed plan","who":"bot","bot":"ivy"}],"state":"new"}
        """)
        assertTrue(goal.isGoal && goal.kind == "goal" && goal.goal == null && goal.title == "Grow tomatoes" && goal.list == "Grow tomatoes")
        assertEquals(GoalOfferMeasure("lbs", 0.0, 20.0), goal.measure)
        assertEquals("2027-07-01", goal.due)
        assertEquals(listOf("Seedlings", "Beds"), goal.milestones.map { it.title })
        assertEquals("2027-04-01", goal.milestones[1].due)
        assertEquals("Seedlings", goal.tasks[0].milestone)
        assertEquals("ivy", goal.tasks[1].botFor(goal))
        assertNull(goal.tasks[0].botFor(goal))

        val plan = decode("""
            {"id":"of_p","kind":"plan","bot":"default","goal":"g_1","title":"Learn guitar","milestones":[{"title":"Chords"}],"tasks":[],"state":"accepted",
             "answered_at":"2026-12-14T09:00:00Z","made_milestones":["ms_9"],"added":[],"in_goal":true}
        """)
        assertTrue(plan.kind == "plan" && plan.goal == "g_1" && plan.madeMilestones == listOf("ms_9") && plan.inGoal == true && !plan.isWaiting)

        val checkin = decode("""
            {"id":"of_c","kind":"checkin","bot":"otto","goal":"g_1","title":"Learn guitar","summary":"Two lessons done. The third is booked.",
             "tasks":[{"title":"Practise scales","who":"me"}],"state":"new"}
        """)
        assertTrue(checkin.kind == "checkin" && checkin.summary == "Two lessons done. The third is booked." && checkin.tasks.size == 1)

        val tasks = decode("""
            {"id":"of_t","kind":"tasks","bot":"wren","goal":"g_1","title":"Learn guitar","tasks":[{"title":"Tune it","who":"bot"}],"state":"undone",
             "kept":["t_1"],"held":true}
        """)
        assertTrue(tasks.kind == "tasks" && tasks.kept == listOf("t_1") && tasks.held && tasks.tasks[0].botFor(tasks) == "wren")

        val list = decode("""{"id":"of_l","bot":"ivy","list":"Garden","tasks":[],"state":"new"}""")
        assertTrue("a list offer has no kind", !list.isGoal && list.kind == "list" && list.title.isEmpty())
    }

    @Test fun aListAnswerCarriesItsOffers() {
        val a = TodoListAnswer.from(json("""{"rev":4,"tasks":[],"offers":[{"id":"of_g","kind":"goal","title":"Grow tomatoes","state":"new"},{"bad":1}]}"""))!!
        assertEquals(listOf("of_g"), a.offers?.map { it.id })
        assertNull("an add-on that sends none", TodoListAnswer.from(json("""{"rev":4,"tasks":[]}"""))!!.offers)
        val answer = TodoOfferAnswer.from(json("""{"rev":5,"offer":{"id":"of_g","kind":"goal","state":"accepted"},"sections":[],"goals":[{"id":"g_9","title":"Grow"}]}"""))!!
        assertEquals("accepted", answer.offer.state)
        assertEquals(listOf("g_9"), answer.goals?.map { it.id })
    }

    @Test fun todayShowsTheOldestWaitingOfferForAGoalYouHave() {
        val goals = listOf(goal())
        val older = offer("plan", id = "of_a", at = ago(3.0))
        val newer = offer("checkin", id = "of_b", at = ago(1.0))
        val held = offer("tasks", id = "of_h", at = ago(5.0), held = true)
        val gone = offer("tasks", id = "of_x", goal = "g_gone", at = ago(6.0))
        val list = TodoOffer(id = "of_l", bot = "ivy", at = ago(9.0), list = "Garden")
        val answered = offer("plan", id = "of_d", state = "declined", at = ago(8.0))
        assertEquals("of_a", GoalOffers.today(listOf(newer, older, held, gone, list, answered), goals)?.id)
        assertNotNull("a new goal's offer needs no goal", GoalOffers.today(listOf(offer("goal", id = "of_g", goal = null)), emptyList()))
        assertNull(GoalOffers.today(listOf(held, list), goals))
    }

    @Test fun aGoalsPageListsWhatWaitsAndWhatYouAccepted() {
        val made = offer("goal", id = "of_g", goal = null, state = "accepted", at = ago(2.0)).copy(madeGoal = "g_1")
        val waiting = offer("tasks", id = "of_t", at = ago(1.0))
        val declined = offer("plan", id = "of_p", state = "declined")
        val other = offer("tasks", id = "of_o", goal = "g_2")
        assertEquals(listOf("of_g", "of_t"), GoalOffers.onGoal(listOf(waiting, declined, other, made), "g_1").map { it.id })
    }

    @Test fun eachKindHasItsTagAndButtons() {
        assertEquals("new goal", GoalOffers.tag(offer("goal")))
        assertEquals("plan", GoalOffers.tag(offer("plan")))
        assertEquals("add 2 tasks?", GoalOffers.tag(offer("tasks", tasks = 2)))
        assertEquals("", GoalOffers.tag(offer("checkin")))

        assertEquals("no plan, no quiet line", listOf("Make This Goal", "Not Now"), GoalOffers.buttons(offer("goal")).map { it.title })
        val goal = GoalOffers.buttons(offer("goal", tasks = 1, milestones = 2))
        assertEquals(listOf("Make This Goal", "Not Now", "Keep the Goal, No Plan"), goal.map { it.title })
        assertTrue(goal[2].quiet && !goal[2].plan && goal[2].action == "accept" && goal[0].main)

        val plan = GoalOffers.buttons(offer("plan", milestones = 3))
        assertEquals(listOf("Use This Plan", "Change It", "Keep the Goal, No Plan"), plan.map { it.title })
        assertNull(plan[1].action)

        assertEquals(listOf("Got It", "Change", "Not Now"), GoalOffers.buttons(offer("checkin")).map { it.title })
        assertEquals("Add These 2", GoalOffers.buttons(offer("checkin", tasks = 2)).first().title)

        val tasks = GoalOffers.buttons(offer("tasks", tasks = 2))
        assertEquals(listOf("Add to Goal", "Just Tasks", "No"), tasks.map { it.title })
        assertTrue(!tasks[1].inGoal && tasks[2].action == "decline")
        assertTrue("answered: no buttons", GoalOffers.buttons(offer("tasks", state = "accepted")).isEmpty())
    }

    @Test fun anAnsweredCardSaysWhatBecameOfIt() {
        var goal = offer("goal", state = "accepted").copy(added = listOf("t_1", "t_2", "t_3", "t_4"))
        assertEquals("Made the goal and added 4 tasks", GoalOffers.done(goal))
        goal = goal.copy(plan = false)
        assertEquals("Made the goal, no plan", GoalOffers.done(goal))
        val plan = offer("plan", state = "accepted").copy(madeMilestones = listOf("a", "b"), added = listOf("t"))
        assertEquals("Added 2 milestones and 1 task", GoalOffers.done(plan))
        assertEquals("Kept the goal, no plan", GoalOffers.done(offer("plan", state = "declined")))
        assertEquals("Seen", GoalOffers.done(offer("checkin", state = "accepted")))
        var tasks = offer("tasks", state = "accepted").copy(added = listOf("a", "b", "c"))
        assertEquals("Added 3 tasks to the goal", GoalOffers.done(tasks))
        tasks = tasks.copy(inGoal = false)
        assertEquals("Added 3 tasks, no goal", GoalOffers.done(tasks))
        assertEquals("Not now", GoalOffers.done(offer("tasks", state = "declined")))
        var undone = offer("goal", state = "undone")
        assertEquals("Undone", GoalOffers.done(undone))
        undone = undone.copy(kept = listOf("t_1"))
        assertEquals("Undone, except what you changed", GoalOffers.done(undone))
        assertNull(GoalOffers.done(offer("goal")))
    }

    @Test fun theFootIsButtonsOrOneLineWithUndo() {
        val waiting = GoalOffers.foot(offer("goal", milestones = 1), past = false)
        assertEquals("Make This Goal", waiting.main?.title)
        assertEquals(listOf("Not Now"), waiting.others.map { it.title })
        assertEquals("Keep the Goal, No Plan", waiting.quiet?.title)
        assertNull(waiting.line)
        val accepted = GoalOffers.foot(offer("checkin", state = "accepted"), past = false)
        assertTrue(accepted.main == null && accepted.line == "Seen" && accepted.good && accepted.undo)
        val declined = GoalOffers.foot(offer("checkin", state = "declined"), past = false)
        assertTrue(declined.line == "Not now" && !declined.undo && !declined.good)
        assertEquals(GoalOfferFoot(line = "Answered"), GoalOffers.foot(offer("checkin", state = "accepted"), past = true))
    }

    @Test fun theCheckinHeadNamesTheSlotsDay() {
        val checkin = offer("checkin", at = "2026-12-16T14:00:00Z")   // a Wednesday
        assertEquals("Hermes · Monday check-in", GoalOffers.checkinHead(checkin, goal(review = GoalReview(0)), name, zone))
        assertEquals("no slot: the day it came", "Hermes · Wednesday check-in", GoalOffers.checkinHead(checkin, goal(), name, zone))
    }

    @Test fun aTasksOfferFromABotNotOnTheGoalSaysWhoLeads() {
        val goal = goal(lead = "default", helpers = listOf("ivy"), review = GoalReview(0))
        assertEquals("Hermes leads this goal and sees them at Monday’s check-in.", GoalOffers.leadNote(offer("tasks", bot = "wren"), goal, name))
        assertNull("a helper's are its own", GoalOffers.leadNote(offer("tasks", bot = "ivy"), goal, name))
        assertNull(GoalOffers.leadNote(offer("tasks", bot = "default"), goal, name))
        assertEquals("Hermes leads this goal.", GoalOffers.leadNote(offer("tasks", bot = "wren"), goal.copy(review = null), name))
        assertNull(GoalOffers.leadNote(offer("plan", bot = "wren"), goal, name))
    }

    @Test fun setupAndBuiltOnDecode() {
        val all = plan("""
            , "setup": {"name": " Draw every day ", "why": "To get my hand back.", "due": "2027-03-31T00:00:00",
                        "measure": {"unit": "drawings", "start": 0, "target": 100}},
              "built_on": ["Your course notes, 8 units", "  ", 3, "Sketching after work"]
        """)
        assertEquals(GoalPlanSetup("Draw every day", "To get my hand back.", "2027-03-31", GoalOfferMeasure("drawings", 0.0, 100.0)), all.setup)
        assertEquals("strings only", listOf("Your course notes, 8 units", "  ", "Sketching after work"), all.builtOn)
        val none = plan()
        assertTrue("absent", none.setup == null && none.builtOn.isEmpty())
        assertEquals("only the kept keys; an empty one is none", GoalPlanSetup(why = "To get my hand back."),
            plan(""", "setup": {"why": "To get my hand back.", "name": ""}""").setup)
        val empty = plan(""", "setup": {}, "built_on": null""")
        assertTrue("an empty set-up is no set-up", empty.setup == null && empty.builtOn.isEmpty())
    }

    @Test fun theCardsRowsPerKey() {
        val all = plan("""
            , "setup": {"name": "Draw every day", "why": "To get my hand back.", "due": "2027-01-31",
                        "measure": {"unit": "followers", "start": 0, "target": 1000}}
        """)
        val rows = GoalOffers.setupRows(all, now, zone)
        assertEquals("in this order", listOf("Name", "Why", "Number", "By"), rows.map { it.label })
        assertEquals(listOf("name", "why", "measure", "due"), rows.map { it.key })
        assertEquals("Draw every day", rows[0].value)
        assertEquals("To get my hand back.", rows[1].value)
        assertEquals("0 of 1,000 followers", rows[2].value)
        assertEquals("as the goal's page words its date, without the By", "Sun, Jan 31, 2027", rows[3].value)
        assertEquals(listOf("By"), GoalOffers.setupRows(plan(""", "setup": {"due": "2026-12-20"}"""), now, zone).map { it.label })
        assertTrue("none: the card as before", GoalOffers.setupRows(plan(), now, zone).isEmpty())
        assertTrue(GoalOffers.setupRows(all.copy(kind = "tasks"), now, zone).isEmpty())
    }

    @Test fun builtOnLinesAreOneLineEachThreeAtMost() {
        val long = "a".repeat(120)
        val lines = GoalOffers.builtOn(plan(""", "built_on": ["Your  course\nnotes", "", "$long", "Three", "Four"]"""))
        assertEquals(3, lines.size)
        assertEquals("one line", "Your course notes", lines[0])
        assertTrue(lines[1].length == 90 && lines[1].endsWith("…"))
        assertEquals("Three", lines[2])
        assertTrue(GoalOffers.builtOn(plan()).isEmpty())
    }

    @Test fun aTapShowsAtOnce() {
        val waiting = offer("plan", milestones = 1)
        assertEquals("declined", GoalOffers.shown(waiting, "accept", plan = false, inGoal = true).state)
        val taken = GoalOffers.shown(offer("tasks", tasks = 1), "accept", plan = true, inGoal = false)
        assertTrue(taken.state == "accepted" && taken.inGoal == false)
        assertEquals("undone", GoalOffers.shown(taken, "undo", true, true).state)
        assertFalse(GoalOffers.shown(waiting, "decline", true, true).isWaiting)
    }
}
