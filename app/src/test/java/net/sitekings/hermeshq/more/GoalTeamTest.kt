package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Upstream Tests/Pages/GoalTeamTests.swift's vectors: New Goal's Who's Helping?, its quiet line, the ask, the team sheet's ticks. */
class GoalTeamTest {
    private val bots = listOf("inbox", "default", "research", "finance")
    private val name = { id: String -> mapOf("default" to "Hermes", "research" to "Research", "finance" to "Finance", "inbox" to "Inbox")[id] ?: id }
    private fun goal(lead: String? = null, helpers: List<String> = emptyList(), milestones: List<GoalMilestone> = emptyList(), status: String = "active") =
        Goal(id = "g_1", title = "Start making social media content", milestones = milestones, lead = lead, helpers = helpers, status = status)
    private fun task(goal: String? = "g_1", done: Boolean = false) =
        TodoTask(id = "t_1", title = "Post once", who = "me", status = if (done) "done" else "open", goal = goal)

    @Test fun newGoalStartsOnTheRootBotTheFirstTime() {
        assertEquals(listOf("default"), GoalPlanWith.start(null, bots))
        assertEquals(listOf("inbox"), GoalPlanWith.start(null, listOf("inbox", "research")))
        assertEquals(emptyList<String>(), GoalPlanWith.start(null, emptyList()))
    }

    @Test fun newGoalStartsOnWhatWasPickedLast() {
        assertEquals(listOf("research", "finance"), GoalPlanWith.start(listOf("research", "finance"), bots))
        assertEquals(listOf("research"), GoalPlanWith.start(listOf("research", "research"), bots))
    }

    @Test fun noOneIsRememberedToo() {
        assertEquals(emptyList<String>(), GoalPlanWith.start(emptyList(), bots))
        val stored = GoalPlanWith.stored(emptyList())
        assertEquals("", stored)
        assertEquals(emptyList<String>(), GoalPlanWith.read(stored))
        assertNull(GoalPlanWith.read(null))
        assertEquals(listOf("research", "default"), GoalPlanWith.read(GoalPlanWith.stored(listOf("research", "default"))))
    }

    @Test fun aRememberedBotThatIsGoneFallsBack() {
        assertEquals(listOf("default"), GoalPlanWith.start(listOf("wren"), bots))
        assertEquals(listOf("finance"), GoalPlanWith.start(listOf("wren", "finance"), bots))
        assertEquals(listOf("inbox"), GoalPlanWith.start(listOf("wren"), listOf("inbox")))
    }

    @Test fun theQuietLineSaysWhatAddWillDo() {
        assertEquals("Hermes asks up to three questions, then offers a plan.", GoalPlanWith.note(listOf("default"), name))
        assertEquals("Hermes leads. Research helps.", GoalPlanWith.note(listOf("default", "research"), name))
        assertEquals("Hermes leads. Research and Finance help.", GoalPlanWith.note(listOf("default", "research", "finance"), name))
        assertEquals("Hermes leads. Research, Finance and Inbox help.", GoalPlanWith.note(listOf("default", "research", "finance", "inbox"), name))
        assertEquals("No bot. You can add one later.", GoalPlanWith.note(emptyList(), name))
    }

    @Test fun thePageOffersTheAskWithALeadAndNoPlan() {
        assertTrue(GoalBots.showsAsk(goal(lead = "default"), emptyList()))
        assertTrue(GoalBots.showsAsk(goal(lead = "default"), listOf(task(done = true))))
        assertTrue(GoalBots.showsAsk(goal(lead = "default"), listOf(task(goal = "g_2"))))
        assertFalse(GoalBots.showsAsk(goal(), emptyList()))
        assertFalse(GoalBots.showsAsk(goal(lead = "default"), listOf(task())))
        assertFalse(GoalBots.showsAsk(goal(lead = "default", milestones = listOf(GoalMilestone("m", "A"))), emptyList()))
        assertFalse(GoalBots.showsAsk(goal(lead = "default", status = "paused"), emptyList()))
        assertEquals("Ask Hermes for a Plan", GoalBots.askWords("Hermes"))
    }

    @Test fun theFirstTickedLeadsAndTheNextHelps() {
        var pick = GoalTeamPick(null, emptyList()).toggle("default")
        assertEquals("default", pick.lead); assertTrue(pick.helpers.isEmpty())
        pick = pick.toggle("research")
        assertEquals("default", pick.lead); assertEquals(listOf("research"), pick.helpers)
        assertEquals(listOf("default", "research"), pick.team)
        assertEquals(mapOf("lead" to JsonPrimitive("default"), "helpers" to JsonArray(listOf(JsonPrimitive("research")))), pick.fields(GoalTeamPick(null, emptyList())))
    }

    @Test fun makeLeadSwapsThem() {
        val before = GoalTeamPick("default", listOf("research", "finance"))
        val pick = before.makeLead("finance")
        assertEquals("finance", pick.lead); assertEquals(listOf("research", "default"), pick.helpers)
        assertEquals(mapOf("lead" to JsonPrimitive("finance"), "helpers" to JsonArray(listOf(JsonPrimitive("research"), JsonPrimitive("default")))), pick.fields(before))
    }

    @Test fun untickingTheLeadHandsItOn() {
        var pick = GoalTeamPick("default", listOf("research", "finance")).toggle("default")
        assertEquals("research", pick.lead); assertEquals(listOf("finance"), pick.helpers)
        pick = pick.toggle("finance")
        assertEquals("research", pick.lead); assertTrue(pick.helpers.isEmpty())
        pick = pick.toggle("research")
        assertNull(pick.lead); assertTrue(pick.helpers.isEmpty())
        assertEquals(mapOf("lead" to JsonNull), pick.fields(GoalTeamPick("research", emptyList())))
    }

    @Test fun aGoalsTeamKeepsTheLeadOutOfItsHelpers() {
        assertEquals(listOf("research"), GoalTeamPick.of(goal(lead = "default", helpers = listOf("default", "research", "research"))).helpers)
        var pick = GoalTeamPick.of(goal(lead = null, helpers = listOf("default", "research"))).toggle("finance")
        assertNull(pick.lead); assertEquals(listOf("default", "research", "finance"), pick.helpers)
        pick = pick.makeLead("research")
        assertEquals("research", pick.lead); assertEquals(listOf("default", "finance"), pick.helpers)
    }
}
