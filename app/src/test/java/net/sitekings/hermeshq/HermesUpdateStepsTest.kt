package net.sitekings.hermeshq

import kotlinx.serialization.json.Json
import net.sitekings.hermeshq.more.ActionStatus
import net.sitekings.hermeshq.more.HermesUpdateEnd
import net.sitekings.hermeshq.more.HermesUpdateLog
import net.sitekings.hermeshq.more.HermesUpdateProgress
import net.sitekings.hermeshq.more.HermesUpdateReceipt
import net.sitekings.hermeshq.more.HermesUpdateStep
import net.sitekings.hermeshq.more.HermesUpdateStepState
import net.sitekings.hermeshq.more.HermesUpdateWords
import net.sitekings.hermeshq.ui.more.HermesUpdateRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The step-by-step Update sheet's steps and endings (upstream HermesUpdateFlow.swift). Invented gateways and bots. */
class HermesUpdateStepsTest {
    private val drainLine = "⏳ Waiting up to 1905s for in-flight turns on ai.hermes.gateway-finance, ai.hermes.gateway to finish before the update..."

    @Test fun readsTheWaitForBots() {
        val d = HermesUpdateLog.drain(listOf("=== hermes-update started", drainLine, "   still draining — 1875s left", "waiting on 2 active work unit(s)"))!!
        assertEquals(listOf("finance", "default"), d.profiles)
        assertEquals(1905, d.budget)
        assertEquals(1875, d.left)
        assertEquals(2, d.units)
        assertFalse(d.over)
        assertTrue(HermesUpdateLog.drain(listOf(drainLine, "⏸ Paused gateway"))!!.over)
        assertEquals(listOf("gym"), HermesUpdateLog.drain(listOf("→ hermes-gateway@gym.service: draining (up to 600s)..."))!!.profiles)
        assertNull(HermesUpdateLog.drain(listOf("Installing dependencies")))
        assertNull(HermesUpdateLog.profile("gateway PID 4012"))
    }

    @Test fun stagesFollowTheLog() {
        assertEquals(HermesUpdateLog.Stage.CHECK, HermesUpdateLog.stage(listOf("=== hermes-update started")))
        assertEquals(HermesUpdateLog.Stage.DRAIN, HermesUpdateLog.stage(listOf(drainLine)))
        assertEquals(HermesUpdateLog.Stage.INSTALL, HermesUpdateLog.stage(listOf(drainLine, "Installing dependencies")))
        assertEquals(HermesUpdateLog.Stage.RESTART, HermesUpdateLog.stage(listOf("Installing", "Restarting gateway")))
        assertEquals("0.22.2" to "0.22.5", HermesUpdateLog.completed(listOf("✓ Update complete! (v0.22.2 → v0.22.5)")))
        assertEquals("git pull failed", HermesUpdateLog.failure(listOf("Installing", "✗ git pull failed", "=== hermes-update failed")))
    }

    @Test fun progressTurnsStatusIntoSteps() {
        val p = HermesUpdateProgress()
        p.read(ActionStatus(true, null, listOf(drainLine)), nowMs = 0)
        assertEquals(HermesUpdateStepState.DONE, p.state(HermesUpdateStep.CHECK))
        assertEquals(HermesUpdateStepState.ACTIVE, p.state(HermesUpdateStep.DRAIN))
        assertEquals("Finishing replies on Finance and Main · up to 32 min",
            p.drainDetail({ if (it == "default") "Main" else it.replaceFirstChar(Char::uppercase) }, nowMs = 0))
        p.read(ActionStatus(true, null, listOf(drainLine, "⏸ Paused gateway", "Installing dependencies")), nowMs = 1000)
        assertEquals(HermesUpdateStepState.DONE, p.state(HermesUpdateStep.DRAIN))
        assertEquals(HermesUpdateStepState.ACTIVE, p.state(HermesUpdateStep.INSTALL))
        // The gateway went down to restart, then answered again.
        p.unanswered()
        p.read(ActionStatus(false, 0, listOf(drainLine, "Installing", "✓ Update complete! (v0.22.5 → v0.23.0)")), nowMs = 2000)
        assertTrue(p.finished)
        assertEquals(HermesUpdateStepState.DONE, p.state(HermesUpdateStep.RESTART))
        assertEquals(HermesUpdateStepState.ACTIVE, p.state(HermesUpdateStep.CONFIRM))
    }

    @Test fun noWaitIsSkippedAndAFailureStaysOnItsStep() {
        val p = HermesUpdateProgress()
        p.read(ActionStatus(true, null, listOf("Installing dependencies")))
        assertEquals(HermesUpdateStepState.SKIPPED, p.state(HermesUpdateStep.DRAIN))
        p.read(ActionStatus(false, 1, listOf("Installing dependencies", "✗ restoring local changes hit conflicts")))
        assertEquals(HermesUpdateStepState.ACTIVE, p.state(HermesUpdateStep.INSTALL))
        assertEquals(1, p.exitCode)
    }

    @Test fun structuredWaitKeys() {
        val status = ActionStatus.from(Json.parseToJsonElement(
            """{"running":true,"lines":[],"waiting_for_idle":true,"can_cancel":true,"wait_remaining_s":125,"action_id":"act-1","active_work":[{"label":"Reply in Finance"}]}"""))
        assertTrue(status.waitingForIdle && status.canCancel)
        assertEquals(125, status.waitRemainingSeconds)
        assertEquals(listOf("Reply in Finance"), status.activeWork)
        val p = HermesUpdateProgress()
        p.read(status, nowMs = 0)
        assertEquals("act-1", p.actionId)
        assertEquals(HermesUpdateStepState.ACTIVE, p.state(HermesUpdateStep.DRAIN))
    }

    @Test fun endingsSayOnlyWhatIsTrue() {
        val ok = HermesUpdateReceipt("success", "a", "0.23.0", null, preSha = "aaa", postSha = "bbb")
        assertEquals(HermesUpdateEnd.Updated("0.23.0"), HermesUpdateEnd.gateway(0, null, "0.22.5", "0.23.0", emptyList()))
        assertEquals(HermesUpdateEnd.Unchanged("v0.22.5"), HermesUpdateEnd.gateway(0, null, "0.22.5", "v0.22.5", emptyList()))
        assertEquals(HermesUpdateEnd.Unconfirmed, HermesUpdateEnd.gateway(0, null, "0.22.5", null, emptyList()))
        assertEquals(HermesUpdateEnd.Updated("0.23.0"), HermesUpdateEnd.gateway(0, ok, null, "0.23.0", emptyList()))
        assertEquals(HermesUpdateEnd.Unconfirmed, HermesUpdateEnd.gateway(0, null, null, "0.23.0", emptyList()))
        assertEquals(HermesUpdateEnd.Failed("git pull failed"), HermesUpdateEnd.gateway(1, null, "0.22.5", "0.22.5", listOf("✗ git pull failed")))
        assertTrue(HermesUpdateEnd.stopsReading(3, 1))
        assertFalse(HermesUpdateEnd.stopsReading(3, null))
        assertFalse(HermesUpdateEnd.stopsReading(2, 1))
    }

    @Test fun words() {
        assertEquals("under a minute", HermesUpdateWords.minutes(0.0))
        assertEquals("1 min", HermesUpdateWords.minutes(20.0))
        assertEquals("32 min", HermesUpdateWords.minutes(1905.0))
        assertEquals("1 hr 5 min", HermesUpdateWords.minutes(3900.0))
        assertEquals("2 hr", HermesUpdateWords.minutes(7200.0))
        assertEquals("Finance, Gym and Home", HermesUpdateWords.list(listOf("Finance", "Gym", "Home")))
        assertEquals("0.22.5 → 0.23.0", HermesUpdateWords.versions("v0.22.5", "0.23.0"))
        assertEquals("Updated to 0.23.0", HermesUpdateWords.headline(HermesUpdateEnd.Updated("v0.23.0"), "Studio"))
        assertEquals("Studio Can’t Update Itself", HermesUpdateWords.headline(HermesUpdateEnd.CantUpdateHere("x", null), "Studio"))
        assertEquals("Hermes runs in a Docker container here, so it’s updated wherever it’s run from, not from here.",
            HermesUpdateWords.line(HermesUpdateEnd.CantUpdateHere(HermesUpdateWords.method("docker")!!, null), "Studio", null))
    }

    @Test fun theRunMarksItsStepsAndItsEnd() {
        val run = HermesUpdateRun("Studio", "0.22.5", "0.23.0")
        val p = HermesUpdateProgress()
        p.read(ActionStatus(true, null, listOf(drainLine)))
        run.apply(p) { it }
        assertEquals("Waiting for Bots…", run.headline)
        assertTrue(run.waiting)
        p.read(ActionStatus(true, null, listOf(drainLine, "⏸ Paused", "Installing")))
        run.apply(p) { it }
        assertEquals(HermesUpdateWords.INSTALLING, run.steps.first { it.id == HermesUpdateStep.INSTALL }.detail)
        run.finish(HermesUpdateEnd.Failed("git pull failed"))
        assertEquals(HermesUpdateStepState.FAILED, run.steps.first { it.id == HermesUpdateStep.INSTALL }.state)
        assertNull(run.steps.first { it.id == HermesUpdateStep.INSTALL }.detail)
        assertEquals("The Update Didn’t Finish", run.headline)
        assertFalse(run.working)
    }
}
