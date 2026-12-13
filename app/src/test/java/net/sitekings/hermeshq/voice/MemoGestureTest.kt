package net.sitekings.hermeshq.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported from upstream Tests/Voice/MemoGestureTests.swift (A-U1), case for case. */
class MemoGestureTest {
    private val on = true
    private val off = false

    private fun run(inputs: List<MemoInput>, sendOnRelease: Boolean = on, from: MemoGestureState = MemoGestureState.IDLE): Pair<MemoGestureState, List<MemoEffect>> {
        var state = from
        val effects = ArrayList<MemoEffect>()
        for (input in inputs) {
            val (s, e) = MemoGesture.reduce(state, input, sendOnRelease)
            state = s
            effects += e
        }
        return state to effects
    }

    private val down = MemoInput.Down(1000.0, 402.0)
    private val started = MemoInput.Started(1080.0)

    private fun types(effects: List<MemoEffect>): List<String> = effects.map {
        when (it) {
            is MemoEffect.End -> it.action.raw
            MemoEffect.Begin -> "begin"
            MemoEffect.SendReviewed -> "send-reviewed"
            MemoEffect.DiscardReviewed -> "discard-reviewed"
            MemoEffect.DraftReviewed -> "draft-reviewed"
            is MemoEffect.ConfirmDelete -> "confirm-delete"
            is MemoEffect.Tip -> "tip"
            is MemoEffect.Failed -> "failed"
            is MemoEffect.Haptic -> "haptic"
            MemoEffect.FocusStatus -> "focus-status"
        }
    }

    @Test fun touchDownAsksAtOnceAndIsNotRedUntilConfirmed() {
        val pressed = run(listOf(down))
        assertEquals(MemoPhase.PRESSING, pressed.first.phase)
        assertEquals(listOf(MemoEffect.Begin), pressed.second)
        val recording = run(listOf(down, started))
        assertEquals(MemoPhase.HOLDING, recording.first.phase)
        assertEquals(1080.0, recording.first.startedAt)
    }

    @Test fun permissionPromptRecordsNothingAndAllowTeaches() {
        val allowed = run(listOf(down, MemoInput.Up(1300.0), MemoInput.BeginFailed("permission-pending", true)))
        assertEquals(MemoGestureState.IDLE, allowed.first)
        assertEquals(listOf(MemoEffect.Begin, MemoEffect.Tip(MemoTip.NOW_HOLD)), allowed.second)
        assertEquals(MemoGestureState.IDLE, run(listOf(MemoInput.Started(2000.0)), from = allowed.first).first)
        val denied = run(listOf(down, MemoInput.BeginFailed("permission-pending", false)))
        assertEquals(MemoEffect.Failed("permission-denied"), denied.second.last())
        assertEquals(MemoEffect.Failed("permission-denied"), run(listOf(down, MemoInput.BeginFailed("permission-denied"))).second.last())
    }

    @Test fun releaseBeforeOneSecondLocksStillRecording() {
        for (at in listOf(1001.0, 1200.0, 1000 + MemoGesture.HOLD_SEND_MS - 1)) {
            val (state, effects) = run(listOf(down, started, MemoInput.Up(at)))
            assertEquals(MemoPhase.LOCKED, state.phase)
            assertTrue(state.tapLocked)
            assertFalse("send" in types(effects))
            assertFalse("cancel" in types(effects))
            assertTrue(MemoEffect.FocusStatus in effects)
        }
        val wobble = run(listOf(down, started, MemoInput.Move(-30.0, -10.0), MemoInput.Up(1400.0)))
        assertEquals(MemoPhase.LOCKED, wobble.first.phase)
        assertFalse(wobble.first.tapLocked)
    }

    @Test fun theSecondCountsFromRecordingStart() {
        val slow = run(listOf(down, MemoInput.Started(1900.0), MemoInput.Up(2100.0)))
        assertEquals(MemoPhase.LOCKED, slow.first.phase)
        assertFalse("send" in types(slow.second))
        assertEquals(MemoEffect.End(MemoEndAction.SEND), run(listOf(down, MemoInput.Started(1900.0), MemoInput.Up(1900 + MemoGesture.HOLD_SEND_MS))).second.last())
    }

    @Test fun liftBeforeConfirmLocksOnceRecordingStarts() {
        val (state, _) = run(listOf(down, MemoInput.Up(1050.0), started))
        assertEquals(MemoPhase.LOCKED, state.phase)
        assertTrue(state.tapLocked)
    }

    @Test fun releaseAtOneSecondOrLaterSends() {
        for (at in listOf(1080 + MemoGesture.HOLD_SEND_MS, 9000.0)) {
            val (state, effects) = run(listOf(down, started, MemoInput.Up(at)))
            assertEquals(MemoPhase.ENDING, state.phase)
            assertEquals(MemoEffect.End(MemoEndAction.SEND), effects.last())
        }
        assertEquals(MemoGestureState.IDLE, run(listOf(down, started, MemoInput.Up(3000.0), MemoInput.Ended(MemoEndAction.SEND))).first)
    }

    @Test fun sendOnReleaseOffStopsIntoReview() {
        val (state, effects) = run(listOf(down, started, MemoInput.Up(3000.0)), off)
        assertEquals(MemoEffect.End(MemoEndAction.REVIEW), effects.last())
        val review = run(listOf(MemoInput.Ended(MemoEndAction.REVIEW, 2.0)), off, state)
        assertEquals(MemoPhase.REVIEW, review.first.phase)
        assertEquals(2.0, review.first.seconds, 0.0)
        assertEquals(listOf(MemoEffect.SendReviewed), run(listOf(MemoInput.Send), off, review.first).second)
    }

    @Test fun slidingLeftPastTheLineArmsCancel() {
        assertEquals(-120.0, MemoGesture.cancelLine(402.0), 1e-9)
        assertEquals(-105.0, MemoGesture.cancelLine(300.0), 1e-9)
        val armed = run(listOf(down, started, MemoInput.Move(-125.0, 0.0)))
        assertTrue(armed.first.cancelArmed)
        assertTrue(MemoEffect.Haptic(MemoHaptic.CANCEL_ARMED) in armed.second)
        assertEquals(listOf(MemoEffect.End(MemoEndAction.CANCEL)), run(listOf(MemoInput.Up(5000.0)), from = armed.first).second)
        val back = run(listOf(MemoInput.Move(-40.0, 0.0), MemoInput.Up(5000.0)), from = armed.first)
        assertEquals(MemoEffect.End(MemoEndAction.SEND), back.second.last())
        assertEquals(MemoEffect.End(MemoEndAction.CANCEL), run(listOf(down, MemoInput.Move(-130.0, 0.0), MemoInput.Up(1100.0), started)).second.last())
    }

    @Test fun slidingUpLocks() {
        val near = run(listOf(down, started, MemoInput.Move(0.0, -45.0)))
        assertTrue(near.first.lockNear)
        assertEquals(MemoPhase.HOLDING, near.first.phase)
        val locked = run(listOf(MemoInput.Move(0.0, MemoGesture.LOCK_DY)), from = near.first)
        assertEquals(MemoPhase.LOCKED, locked.first.phase)
        assertTrue(MemoEffect.Haptic(MemoHaptic.LOCK) in locked.second)
        assertEquals(MemoPhase.LOCKED, run(listOf(MemoInput.Up(9000.0)), from = locked.first).first.phase)
    }

    @Test fun pointerCancelKeepsADraft() {
        assertEquals(MemoEffect.End(MemoEndAction.DRAFT), run(listOf(down, started, MemoInput.PointerCancel)).second.last())
        assertEquals(MemoEffect.End(MemoEndAction.CANCEL), run(listOf(down, MemoInput.PointerCancel, started)).second.last())
    }

    @Test fun lockedRowStopSendAndReview() {
        val locked = run(listOf(down, started, MemoInput.Up(1200.0))).first
        assertEquals(listOf(MemoEffect.End(MemoEndAction.REVIEW)), run(listOf(MemoInput.Stop), from = locked).second)
        assertEquals(listOf(MemoEffect.End(MemoEndAction.SEND)), run(listOf(MemoInput.Send), from = locked).second)
        val review = run(listOf(MemoInput.Stop, MemoInput.Ended(MemoEndAction.REVIEW, 4.0)), from = locked).first
        assertEquals(MemoPhase.REVIEW, review.phase)
        assertEquals(listOf(MemoEffect.DiscardReviewed), run(listOf(MemoInput.Delete), from = review).second)
    }

    @Test fun deletingTenSecondsOrMoreAsksFirst() {
        val locked = run(listOf(down, started, MemoInput.Up(1200.0), MemoInput.Tick(45.0))).first
        val asking = run(listOf(MemoInput.Delete), from = locked)
        assertEquals(listOf(MemoEffect.ConfirmDelete(45.0, true)), asking.second)
        assertEquals(MemoPhase.LOCKED, asking.first.phase)
        assertFalse(run(listOf(MemoInput.DeleteKept), from = asking.first).first.confirmingDelete)
        assertEquals(listOf(MemoEffect.End(MemoEndAction.CANCEL)), run(listOf(MemoInput.DeleteConfirmed), from = asking.first).second)
        val short = run(listOf(down, started, MemoInput.Up(1200.0), MemoInput.Tick(9.9), MemoInput.Delete))
        assertEquals(MemoEffect.End(MemoEndAction.CANCEL), short.second.last())
    }

    @Test fun limitFollowsTheReleaseRuleOrReviews() {
        val held = run(listOf(down, started))
        assertEquals(listOf(MemoEffect.End(MemoEndAction.SEND)), run(listOf(MemoInput.Limit(600.0)), on, held.first).second)
        assertEquals(listOf(MemoEffect.End(MemoEndAction.REVIEW)), run(listOf(MemoInput.Limit(600.0)), off, held.first).second)
        val locked = run(listOf(MemoInput.Up(1100.0)), from = held.first)
        assertEquals(listOf(MemoEffect.End(MemoEndAction.REVIEW)), run(listOf(MemoInput.Limit(600.0)), from = locked.first).second)
        val armed = run(listOf(MemoInput.Move(-125.0, 0.0)), from = held.first)
        for (option in listOf(on, off)) {
            assertEquals(listOf(MemoEffect.End(MemoEndAction.CANCEL)), run(listOf(MemoInput.Limit(600.0)), option, armed.first).second)
        }
    }

    @Test fun nativeStopReturnsToIdle() {
        for (from in listOf(run(listOf(down, started)).first, run(listOf(down, started, MemoInput.Up(1100.0))).first)) {
            val (state, effects) = run(listOf(MemoInput.NativeStopped), from = from)
            assertEquals(MemoGestureState.IDLE, state)
            assertTrue(effects.isEmpty())
        }
    }

    @Test fun leavingKeepsADraftNeverSends() {
        assertEquals(MemoEffect.End(MemoEndAction.DRAFT), run(listOf(down, started, MemoInput.Leave)).second.last())
        assertEquals(MemoEffect.End(MemoEndAction.DRAFT), run(listOf(down, started, MemoInput.Up(1100.0), MemoInput.Leave)).second.last())
        val review = run(listOf(down, started, MemoInput.Up(1100.0), MemoInput.Stop, MemoInput.Ended(MemoEndAction.REVIEW, 3.0))).first
        val left = run(listOf(MemoInput.Leave), from = review)
        assertEquals(MemoGestureState.IDLE, left.first)
        assertEquals(listOf(MemoEffect.DraftReviewed), left.second)
        assertEquals(MemoEffect.End(MemoEndAction.CANCEL), run(listOf(down, MemoInput.Leave, started)).second.last())
    }

    @Test fun voiceOverOpensTheLockedRecorder() {
        val (state, effects) = run(listOf(MemoInput.A11yOpen(1.0), started))
        assertEquals(MemoPhase.LOCKED, state.phase)
        assertTrue(MemoEffect.FocusStatus in effects)
        assertFalse("send" in types(effects))
    }

    @Test fun aSecondTouchIsIgnored() {
        val holding = run(listOf(down, started)).first
        val again = run(listOf(MemoInput.Down(1500.0, 402.0)), from = holding)
        assertEquals(holding, again.first)
        assertTrue(again.second.isEmpty())
    }

    @Test fun cancelLineAtSmallWidths() {
        assertEquals(-0.35, MemoGesture.cancelLine(0.0), 1e-9)
        assertEquals(-70.0, MemoGesture.cancelLine(200.0), 1e-9)
    }
}
