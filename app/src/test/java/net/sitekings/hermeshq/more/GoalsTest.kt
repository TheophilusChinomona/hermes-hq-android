package net.sitekings.hermeshq.more

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Upstream Tests/Pages/GoalViewsTests.swift's vectors: the ring, pace, next task, groups, offers, a task's goal, decoding, patches. */
class GoalsTest {
    private val zone = ZoneId.of("America/Chicago")
    /** 2026-11-16 09:41 in Chicago: day 15 of a goal made Nov 1 and due Dec 1 (30 days), so an even pace is 50%. */
    private val now = ZonedDateTime.of(2026, 11, 16, 9, 41, 0, 0, zone).toInstant()
    private val created = "2026-11-01T08:00:00-05:00"

    private fun task(id: String, goal: String? = null, milestone: String? = null, done: Boolean = false, position: Double = 0.0) =
        TodoTask(id = id, title = id, who = "me", status = if (done) "done" else "open", position = position,
            createdAt = "2026-11-02T08:00:00-06:00", updatedAt = "2026-11-02T08:00:00-06:00", goal = goal, milestone = if (goal == null) null else milestone)

    private fun goal(
        id: String = "g_1", status: GoalState = GoalState.ACTIVE, due: String? = "2026-12-01", measure: GoalMeasure? = null,
        milestones: List<GoalMilestone> = emptyList(), position: Double = 0.0, statusAt: String? = null,
    ) = Goal(id = id, title = id, status = status.wire, statusAt = statusAt, due = due, position = position, measure = measure,
        milestones = milestones, createdAt = created, updatedAt = created)

    private fun milestones(done: Int, of: Int) = (0 until of).map { GoalMilestone("ms_$it", "Step ${it + 1}", done = it < done) }

    @Test fun theRingFollowsTheNumberThenMilestonesThenTasks() {
        val tasks = (0 until 6).map { task("t$it", goal = "g_1", done = it < 4) }
        val numbered = goal(measure = GoalMeasure("testers", 0.0, 1000.0, 340.0), milestones = milestones(4, 5))
        assertEquals(0.34, GoalViews.fraction(numbered, tasks)!!, 1e-9)
        assertEquals("340 of 1,000 · by Dec 1", GoalViews.line(numbered, tasks, now, zone))
        val staged = goal(milestones = milestones(2, 5))
        assertEquals(0.4, GoalViews.fraction(staged, tasks)!!, 1e-9)
        assertEquals("2 of 5 milestones · by Dec 1", GoalViews.line(staged, tasks, now, zone))
        val plain = goal(due = null)
        assertEquals(4.0 / 6.0, GoalViews.fraction(plain, tasks)!!, 1e-9)
        assertEquals("4 of 6 tasks", GoalViews.line(plain, tasks, now, zone))
        val bare = goal("g_2", due = null)
        assertNull(GoalViews.fraction(bare, tasks))
        assertEquals("No plan yet", GoalViews.line(bare, tasks, now, zone))
        assertEquals("No plan yet", GoalViews.barLine(bare, tasks, now, zone))
        assertEquals("g_2, No plan yet", GoalViews.spoken(bare, tasks, now, zone))
    }

    @Test fun aNumberCanCountDownAndIsHeldToTheRing() {
        val weight = GoalMeasure("lbs", 185.0, 170.0, 180.0)
        assertTrue(weight.countsDown)
        assertEquals(1.0 / 3.0, GoalViews.fraction(weight), 0.0001)
        assertEquals("180, down to 170 lbs", GoalViews.measureWords(weight, unit = true))
        assertEquals(0.0, GoalViews.fraction(GoalMeasure("lbs", 185.0, 170.0, 190.0)), 0.0)
        assertEquals(1.0, GoalViews.fraction(GoalMeasure("", 0.0, 10.0, 14.0)), 0.0)
        assertEquals("$1,200.5 of $5,000", GoalViews.measureWords(GoalMeasure("$", 0.0, 5000.0, 1200.5), unit = true))
        assertEquals("34%", GoalViews.percent(0.349))
    }

    @Test fun anEvenPaceRunsFromTheDayItWasMadeToItsDate() {
        val g = goal()
        assertEquals(0.5, GoalViews.evenPace(g, now, zone)!!, 1e-9)
        assertEquals(0.0, GoalViews.evenPace(g, ZonedDateTime.of(2026, 10, 20, 0, 0, 0, 0, zone).toInstant(), zone)!!, 0.0)
        assertEquals(1.0, GoalViews.evenPace(g, ZonedDateTime.of(2026, 12, 9, 0, 0, 0, 0, zone).toInstant(), zone)!!, 0.0)
        assertNull(GoalViews.evenPace(goal(due = null), now, zone))
    }

    @Test fun paceIsSaidInWords() {
        fun pace(n: Double) = GoalViews.pace(goal(measure = GoalMeasure("", 0.0, 100.0, n)), emptyList(), now, zone)
        assertEquals(GoalPace.OnPace, pace(50.0))
        assertEquals(GoalPace.OnPace, pace(46.0))
        assertEquals(GoalPace.Ahead, pace(70.0))
        assertEquals(GoalPace.Behind(6), pace(30.0))
        assertEquals(GoalPace.Behind(9), pace(20.0))
        assertEquals("6 days behind", pace(30.0)?.words)
        assertEquals("a week behind", pace(20.0)?.words)
        assertEquals("1 day behind", GoalPace.Behind(1).words)
        assertEquals("a week behind", GoalPace.Behind(13).words)
        assertEquals("2 weeks behind", GoalPace.Behind(14).words)
        assertEquals("3 weeks behind", GoalPace.Behind(25).words)
        assertEquals("on pace", GoalPace.OnPace.words); assertEquals("ahead", GoalPace.Ahead.words)
        assertEquals("1 day late", GoalPace.Late(1).words); assertEquals("3 days late", GoalPace.Late(3).words)
        assertEquals("good", GoalPace.OnPace.tone); assertEquals("good", GoalPace.Ahead.tone)
        assertEquals("behind", GoalPace.Behind(3).tone); assertEquals("late", GoalPace.Late(3).tone)
        assertEquals("20% · an even pace would be 50% today", GoalViews.barLine(goal(measure = GoalMeasure("", 0.0, 100.0, 20.0)), emptyList(), now, zone))
        assertEquals("2 of 4 milestones · on pace", GoalViews.barLine(goal(milestones = milestones(2, 4)), emptyList(), now, zone))
    }

    @Test fun pastItsDateItIsLateAndOnlyAnActiveGoalHasAPace() {
        val late = goal(due = "2026-11-10", measure = GoalMeasure("", 0.0, 100.0, 90.0))
        assertEquals(GoalPace.Late(6), GoalViews.pace(late, emptyList(), now, zone))
        assertEquals("6 days late", GoalViews.left(late, now, zone))
        assertEquals(GoalPace.Late(6), GoalViews.pace(goal(due = "2026-11-10"), emptyList(), now, zone))
        assertNull(GoalViews.pace(goal(due = "2026-12-01"), emptyList(), now, zone))
        for (s in listOf(GoalState.PAUSED, GoalState.ACHIEVED, GoalState.LET_GO)) {
            assertNull(GoalViews.pace(goal(status = s, due = "2026-11-10", measure = GoalMeasure("", 0.0, 100.0, 10.0)), emptyList(), now, zone))
        }
        assertNull(GoalViews.pace(goal(due = null, measure = GoalMeasure("", 0.0, 100.0, 10.0)), emptyList(), now, zone))
        assertEquals("Due today", GoalViews.left(goal(due = "2026-11-16"), now, zone))
        assertEquals("1 day left", GoalViews.left(goal(due = "2026-11-17"), now, zone))
        assertEquals("48 days left", GoalViews.left(goal(due = "2027-01-03"), now, zone))
        assertEquals("17 weeks left", GoalViews.left(goal(due = "2027-03-16"), now, zone))
        assertNull(GoalViews.left(goal(status = GoalState.ACHIEVED), now, zone))
        assertEquals("By Sun, Jan 31, 2027", GoalViews.dateRow(goal(due = "2027-01-31"), now, zone))
        assertEquals("By Tue, Dec 1", GoalViews.dateRow(goal(due = "2026-12-01"), now, zone))
    }

    @Test fun theNextTaskIsTheCurrentMilestonesFirstOpenOneInOrder() {
        val g = goal(milestones = listOf(GoalMilestone("a", "A", done = true), GoalMilestone("b", "B"), GoalMilestone("c", "C")))
        var tasks = listOf(
            task("in-a", "g_1", "a", position = 1.0), task("b-done", "g_1", "b", done = true, position = 1.0),
            task("b-second", "g_1", "b", position = 3.0), task("b-first", "g_1", "b", position = 2.0),
            task("c-1", "g_1", "c"), task("loose", "g_1"), task("other", "g_2", "b"),
        )
        assertEquals("b-first", GoalViews.nextTask(g, tasks)?.id)
        assertEquals("1 of 3", GoalViews.count(GoalViews.tasks(g, "b", tasks)))
        assertEquals(listOf("loose"), GoalViews.looseTasks(g, tasks).map { it.id })
        tasks = tasks.filter { !it.id.startsWith("b-") || it.id == "b-done" }
        assertEquals("loose", GoalViews.nextTask(g, tasks)?.id)
        assertNull(GoalViews.nextTask(g, tasks.filter { it.id != "loose" }))
        assertEquals(listOf("stray"), GoalViews.looseTasks(g, listOf(task("stray", "g_1", "gone"))).map { it.id })
        assertEquals("g_1, 33 percent, 5 days behind, next: b-first", GoalViews.spoken(g, listOf(task("b-first", "g_1", "b")), now, zone))
    }

    @Test fun goalsGroupByStatus() {
        val goals = listOf(
            goal("second", position = 2.0), goal("first", position = 1.0), goal("paused", GoalState.PAUSED, position = 3.0),
            goal("won-early", GoalState.ACHIEVED, statusAt = "2026-10-01T08:00:00-05:00"),
            goal("won-late", GoalState.ACHIEVED, statusAt = "2026-11-10T08:00:00-06:00"),
            goal("dropped", GoalState.LET_GO, statusAt = "2026-11-01T08:00:00-05:00"),
        )
        val g = GoalViews.groups(goals)
        assertEquals(listOf("first", "second"), g.active.map { it.id })
        assertEquals(listOf("paused"), g.someday.map { it.id })
        assertEquals(listOf("won-late", "won-early"), g.achieved.map { it.id })
        assertEquals(listOf("dropped"), g.letGo.map { it.id })
        assertEquals(2, GoalViews.activeCount(goals))
        assertEquals(setOf("paused"), GoalViews.paused(goals))
        assertTrue(GoalViews.groups(emptyList()).isEmpty)
        assertEquals("Paused Nov 1", GoalViews.statusLine(goals[2], now, zone))
        assertEquals("Achieved Nov 10", GoalViews.statusLine(goals[4], now, zone))
        assertNull(GoalViews.statusLine(goals[0], now, zone))
        assertNotEquals("blue", GoalViews.nextColor(listOf(goal("a"), goal("b", GoalState.PAUSED))))
        assertEquals("blue", GoalViews.nextColor(listOf(goal("b", GoalState.PAUSED))))
    }

    @Test fun aMilestoneWhoseTasksAreAllDoneIsOfferedNeverTicked() {
        val g = goal(milestones = listOf(GoalMilestone("a", "Launch week"), GoalMilestone("b", "Later")))
        assertNull(GoalViews.offer(g, listOf(task("t1", "g_1", "a", done = true), task("t2", "g_1", "a"))))
        val done = listOf(task("t1", "g_1", "a", done = true), task("t2", "g_1", "a", done = true))
        val offer = GoalViews.offer(g, done)!!
        assertEquals(GoalOffer.Milestone(g.milestones[0]), offer)
        assertEquals("That was the last task in Launch week. Mark it done?", offer.text)
        assertEquals("Mark Done", offer.yes)
        assertFalse(g.milestones[0].done)
        assertNull(GoalViews.offer(g, emptyList()))
        val said = mapOf(offer.key(g) to GoalViews.signature(offer, g, done))
        assertNull(GoalViews.offer(g, done, said))
        assertEquals(GoalOffer.Milestone(g.milestones[0]), GoalViews.offer(g, done + task("t3", "g_1", "a", done = true), said))
        assertNull(GoalViews.offer(g.copy(status = "paused"), done))
    }

    @Test fun everyMilestoneDoneOffersAchieved() {
        val g = goal(milestones = milestones(3, 3))
        val offer = GoalViews.offer(g, emptyList())
        assertEquals(GoalOffer.Achieved, offer)
        assertEquals("Every milestone is done. Mark this goal achieved?", offer!!.text)
        assertEquals("Mark Achieved", offer.yes)
        assertEquals("goal:g_1", offer.key(g))
        assertNull(GoalViews.offer(g, emptyList(), mapOf("goal:g_1" to GoalViews.signature(GoalOffer.Achieved, g, emptyList()))))
        assertNull(GoalViews.offer(goal(), emptyList()))
        assertNull(GoalViews.offer(goal(status = GoalState.ACHIEVED, milestones = milestones(3, 3)), emptyList()))
    }

    @Test fun changingATasksGoalClearsItsMilestone() {
        val goals = listOf(goal("g_1", milestones = listOf(GoalMilestone("a", "A"))), goal("g_2"))
        fun p(s: String) = JsonPrimitive(s)
        assertEquals(mapOf("goal" to p("g_1"), "milestone" to p("a")), GoalViews.assign("g_1", "a", goals))
        assertEquals(mapOf("goal" to p("g_2"), "milestone" to JsonNull), GoalViews.assign("g_2", "a", goals))
        assertEquals(mapOf("goal" to JsonNull, "milestone" to JsonNull), GoalViews.assign(null, "a", goals))
        val t = task("t", "g_1", "a")
        assertEquals(mapOf("goal" to p("g_2"), "milestone" to JsonNull), GoalViews.withMilestoneRule(mapOf("goal" to p("g_2")), t))
        assertEquals(mapOf("goal" to JsonNull, "milestone" to JsonNull), GoalViews.withMilestoneRule(mapOf("goal" to JsonNull), t))
        assertEquals(mapOf("goal" to p("g_1")), GoalViews.withMilestoneRule(mapOf("goal" to p("g_1")), t))
        assertEquals(mapOf("title" to p("x")), GoalViews.withMilestoneRule(mapOf("title" to p("x")), t))
        assertEquals(mapOf("goal" to p("g_2"), "milestone" to p("b")), GoalViews.withMilestoneRule(mapOf("goal" to p("g_2"), "milestone" to p("b")), t))
    }

    @Test fun theListAnswerReadsGoalsOrTheirAbsence() {
        val with = TodoListAnswer.from(Json.parseToJsonElement("""
            {"rev": 4,
             "tasks": [{"id": "t_1", "rev": 1, "title": "Write the launch email", "who": "me", "status": "open", "goal": "g_1", "milestone": "ms_1"},
                       {"id": "t_2", "rev": 1, "title": "Loose", "who": "me", "status": "open", "goal": "", "milestone": "ms_1"}],
             "goals": [
               {"id": "g_1", "rev": 3, "title": "1,000 public testers", "status": "active", "color": "orange", "due": "2027-01-31", "position": 5,
                "measure": {"unit": "testers", "start": 0, "target": 1000, "now": 340, "history": [{"at": "2026-11-01T08:00:00-05:00", "value": 60}, "junk"]},
                "milestones": [{"id": "ms_1", "title": "Launch week", "done": false}, {"title": "no id"}]},
               {"id": "g_2", "title": "Later", "status": "someday_maybe", "color": "chartreuse"},
               {"title": "no id at all"}]}
        """))!!
        val goals = with.goals!!
        assertEquals(listOf("g_1", "g_2"), goals.map { it.id })
        assertEquals(340.0, goals[0].measure!!.now, 0.0)
        assertEquals(1, goals[0].measure!!.history.size)
        assertEquals("orange", goals[0].tint)
        assertEquals(listOf("ms_1"), goals[0].milestones.map { it.id })
        assertEquals(GoalState.ACTIVE, goals[1].state)
        assertEquals("someday_maybe", goals[1].status)
        assertEquals("blue", goals[1].tint)
        assertTrue(goals[1].milestones.isEmpty()); assertNull(goals[1].measure)
        assertEquals("g_1", with.tasks!!.first().goal); assertEquals("ms_1", with.tasks!!.first().milestone)
        assertEquals(2, with.tasks!!.size); assertNull(with.tasks!!.last().goal); assertNull(with.tasks!!.last().milestone)

        val without = TodoListAnswer.from(Json.parseToJsonElement("""{"rev": 4, "tasks": [{"id": "t_1", "rev": 1, "title": "Old add-on", "who": "me", "status": "open"}]}"""))!!
        assertNull(without.goals)
        assertNull(without.tasks!!.first().goal)
        assertEquals(emptyList<Goal>(), TodoListAnswer.from(Json.parseToJsonElement("""{"rev": 4, "tasks": [], "goals": []}"""))!!.goals)
    }

    @Test fun aConflictsGoalIsFoundWhereverItIs() {
        val wire = """{"id": "g_1", "rev": 2, "title": "Run", "status": "active"}"""
        assertEquals("g_1", TasksApi.goal(Json.parseToJsonElement("""{"goal": $wire}""")).id)
        assertEquals("g_1", TasksApi.goal(Json.parseToJsonElement("""{"detail": {"goal": $wire}}""")).id)
        assertEquals("g_1", TasksApi.conflictGoal(Json.parseToJsonElement("""{"detail": {"goal": $wire}}"""))?.id)
        assertNull(TasksApi.conflictGoal(Json.parseToJsonElement("""{"detail": "boom"}""")))
    }

    @Test fun aPatchIsAppliedHereAsTheGatewayWill() {
        val base = goal(measure = GoalMeasure("testers", 0.0, 1000.0, 340.0),
            milestones = listOf(GoalMilestone("a", "A", done = true, doneAt = "2026-11-02T08:00:00-06:00"), GoalMilestone("b", "B")))
        val moved = GoalWire.applying(mapOf("measure_now" to JsonPrimitive(400)), base)
        assertEquals(400.0, moved.measure!!.now, 0.0); assertEquals(400.0, moved.measure!!.history.last().value, 0.0); assertNotNull(moved.measure!!.at)
        val ticked = GoalWire.applying(mapOf("milestones" to GoalWire.milestones(listOf(base.milestones[0], GoalMilestone("b", "B", done = true)))), base)
        assertEquals("2026-11-02T08:00:00-06:00", ticked.milestones[0].doneAt)
        assertTrue(ticked.milestones[1].done); assertNotNull(ticked.milestones[1].doneAt)
        val paused = GoalWire.applying(mapOf("status" to JsonPrimitive("paused")), base)
        assertEquals(GoalState.PAUSED, paused.state); assertNotNull(paused.statusAt)
        val theirs = base.copy(rev = 5, title = "Renamed elsewhere")
        assertEquals(GoalWire.Resolution.Resend(5), GoalWire.resolve(base, theirs, mapOf("measure_now" to JsonPrimitive(400))))
        assertEquals(GoalWire.Resolution.Theirs, GoalWire.resolve(base, theirs, mapOf("title" to JsonPrimitive("Mine"))))
    }
}
