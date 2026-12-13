package net.sitekings.hermeshq.voice

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// The one-gesture voice memo (spec 1x-voice §3.2): a pure reducer, ported line for line from upstream
// HermesKit/Voice/MemoGesture.swift. Touches and recorder answers in, a state and the effects to run out.
//
//   touch-down                 → begin at once; red only once the recorder says it is recording
//   permission prompt          → nothing records; after Allow, the "Now Hold to Record" tip
//   release before 1.0 s       → locked, hands-free, still recording (never sends, never discards)
//   release at 1.0 s or later  → sends (Send Memo on Release, the default), else stops into review
//   slide left past the line   → cancel;  slide up to −72 dp → locked
//   pointer cancelled          → kept as a draft chip, never sent
//
// Times are milliseconds, so the 1.0 s rule compares whole numbers exactly.

/** What happens to a take when it ends. */
enum class MemoEndAction(val raw: String) { CANCEL("cancel"), REVIEW("review"), SEND("send"), DRAFT("draft") }

/** Why the recorder stopped on its own (spec §3.3 step 4, §3.4). */
enum class MemoStopReason(val raw: String) {
    INTERRUPTED("interrupted"), ROUTE_LOST("route-lost"), RESET("reset"), BACKGROUND("background"),
    ERROR("error"), LIMIT("limit"), CANCEL("cancel"),
}

/** The memo tips (spec §3.7) and the Talk tip (3x-talk §5.1). */
enum class MemoTip(val raw: String) { NOW_HOLD("now-hold"), HOLD_TO_RECORD("hold-to-record"), TALK("talk") }

enum class MemoHaptic { RECORDING, LOCK, CANCEL_ARMED }

/** Why `begin` didn't start a recording (spec §3.3 step 1). */
sealed class MemoBeginError(val code: String) : Exception(code) {
    object Busy : MemoBeginError("busy")
    object Background : MemoBeginError("background")
    /** The touch raised the permission prompt: it records nothing; [granted] is the answer. */
    data class PermissionPending(val granted: Boolean) : MemoBeginError("permission-pending")
    object PermissionDenied : MemoBeginError("permission-denied")
    object TooSmall : MemoBeginError("too-small")
    data class StartFailed(val reason: String) : MemoBeginError("start-failed")
    object Canceled : MemoBeginError("canceled")

    val grantedAnswer: Boolean? get() = (this as? PermissionPending)?.granted
    val words: String? get() = when (this) {
        is StartFailed -> "Couldn’t start the voice memo: $reason."
        TooSmall -> "The attachment size limit is too small for a voice memo."
        else -> null
    }
}

enum class MemoPhase { IDLE, PRESSING, HOLDING, LOCKED, ENDING, REVIEW }

data class MemoGestureState(
    val phase: MemoPhase = MemoPhase.IDLE,
    val downAt: Double = 0.0,
    val startedAt: Double? = null,
    val width: Double = 0.0,
    val dx: Double = 0.0,
    val dy: Double = 0.0,
    /** The finger left before the recorder confirmed the recording. */
    val released: Boolean = false,
    /** The system took the touch before the recorder confirmed. */
    val canceled: Boolean = false,
    val cancelArmed: Boolean = false,
    val lockNear: Boolean = false,
    /** Locked by a short touch (the "Hold to Record" tip teaches the gesture after the first one). */
    val tapLocked: Boolean = false,
    val confirmingDelete: Boolean = false,
    /** The take's length: live while recording, final in review. */
    val seconds: Double = 0.0,
    val ending: MemoEndAction? = null,
) {
    val isRecording: Boolean get() = phase == MemoPhase.HOLDING || phase == MemoPhase.LOCKED

    companion object { val IDLE = MemoGestureState() }
}

sealed class MemoInput {
    data class Down(val at: Double, val width: Double) : MemoInput()
    data class A11yOpen(val at: Double) : MemoInput()
    data class Move(val dx: Double, val dy: Double) : MemoInput()
    data class Up(val at: Double) : MemoInput()
    object PointerCancel : MemoInput()
    data class Started(val at: Double) : MemoInput()
    data class BeginFailed(val code: String, val granted: Boolean? = null, val message: String? = null) : MemoInput()
    data class Tick(val seconds: Double) : MemoInput()
    object Stop : MemoInput()
    object Send : MemoInput()
    object Delete : MemoInput()
    object DeleteConfirmed : MemoInput()
    object DeleteKept : MemoInput()
    data class Limit(val seconds: Double) : MemoInput()
    object NativeStopped : MemoInput()
    object Leave : MemoInput()
    data class Ended(val action: MemoEndAction, val seconds: Double? = null) : MemoInput()
    object Reset : MemoInput()
}

sealed class MemoEffect {
    object Begin : MemoEffect()
    data class End(val action: MemoEndAction) : MemoEffect()
    object SendReviewed : MemoEffect()
    object DiscardReviewed : MemoEffect()
    object DraftReviewed : MemoEffect()
    data class ConfirmDelete(val seconds: Double, val recording: Boolean) : MemoEffect()
    data class Tip(val tip: MemoTip) : MemoEffect()
    data class Failed(val code: String, val message: String? = null) : MemoEffect()
    data class Haptic(val haptic: MemoHaptic) : MemoEffect()
    object FocusStatus : MemoEffect()
}

object MemoGesture {
    const val HOLD_SEND_MS = 1000.0
    const val TAP_SLOP = 12.0
    const val LOCK_DY = -72.0
    const val LOCK_NEAR_DY = -40.0
    const val DELETE_CONFIRM_SECONDS = 10.0

    /** How far left cancels: min(120 dp, 35 % of the composer's width). */
    fun cancelLine(width: Double): Double = -min(120.0, max(1.0, width) * 0.35)

    private fun moved(s: MemoGestureState) = sqrt(s.dx * s.dx + s.dy * s.dy) >= TAP_SLOP

    fun reduce(state: MemoGestureState, input: MemoInput, sendOnRelease: Boolean): Pair<MemoGestureState, List<MemoEffect>> {
        fun next(s: MemoGestureState, vararg effects: MemoEffect) = s to effects.toList()
        fun end(action: MemoEndAction, s: MemoGestureState = state) =
            s.copy(phase = MemoPhase.ENDING, ending = action, cancelArmed = false, confirmingDelete = false) to listOf<MemoEffect>(MemoEffect.End(action))
        fun lock(s: MemoGestureState) =
            s.copy(phase = MemoPhase.LOCKED, cancelArmed = false, lockNear = false) to listOf(MemoEffect.Haptic(MemoHaptic.LOCK), MemoEffect.FocusStatus)
        val unchanged = state to emptyList<MemoEffect>()
        val idle = MemoGestureState.IDLE to emptyList<MemoEffect>()

        return when (input) {
            MemoInput.Reset -> idle
            is MemoInput.Down -> {
                if (state.phase != MemoPhase.IDLE) unchanged
                else MemoGestureState(phase = MemoPhase.PRESSING, downAt = input.at, width = input.width) to listOf(MemoEffect.Begin)
            }
            is MemoInput.A11yOpen -> {
                // The screen reader's double-tap: the locked recorder, never a hold.
                if (state.phase != MemoPhase.IDLE) unchanged
                else MemoGestureState(phase = MemoPhase.PRESSING, downAt = input.at, released = true, tapLocked = false) to listOf(MemoEffect.Begin)
            }
            is MemoInput.Move -> {
                if (state.phase != MemoPhase.PRESSING && state.phase != MemoPhase.HOLDING) return unchanged
                val armed = input.dx <= cancelLine(state.width)
                val patched = state.copy(dx = input.dx, dy = input.dy, cancelArmed = armed, lockNear = input.dy <= LOCK_NEAR_DY)
                when {
                    state.phase == MemoPhase.HOLDING && input.dy <= LOCK_DY && !armed -> lock(patched)
                    armed && !state.cancelArmed && state.phase == MemoPhase.HOLDING -> next(patched, MemoEffect.Haptic(MemoHaptic.CANCEL_ARMED))
                    else -> next(patched)
                }
            }
            is MemoInput.Up -> {
                if (state.phase == MemoPhase.PRESSING) return next(state.copy(released = true))
                if (state.phase != MemoPhase.HOLDING) return unchanged
                if (state.cancelArmed) return end(MemoEndAction.CANCEL)
                // A short or unsure touch never sends and never loses audio: it keeps recording hands-free.
                if (input.at - (state.startedAt ?: state.downAt) < HOLD_SEND_MS) return lock(state.copy(tapLocked = !moved(state)))
                end(if (sendOnRelease) MemoEndAction.SEND else MemoEndAction.REVIEW)
            }
            MemoInput.PointerCancel -> when (state.phase) {
                MemoPhase.PRESSING -> next(state.copy(canceled = true))
                MemoPhase.HOLDING -> end(MemoEndAction.DRAFT)
                else -> unchanged
            }
            is MemoInput.Started -> {
                if (state.phase != MemoPhase.PRESSING) return unchanged
                if (state.canceled || (state.released && state.cancelArmed)) return end(MemoEndAction.CANCEL, state.copy(startedAt = input.at))
                // Let go before the recorder confirmed: it records hands-free from now.
                if (state.released) return lock(state.copy(startedAt = input.at, tapLocked = !moved(state)))
                if (state.dy <= LOCK_DY && !state.cancelArmed) return lock(state.copy(startedAt = input.at))
                next(state.copy(phase = MemoPhase.HOLDING, startedAt = input.at), MemoEffect.Haptic(MemoHaptic.RECORDING))
            }
            is MemoInput.BeginFailed -> {
                if (state.phase != MemoPhase.PRESSING) return unchanged
                when (input.code) {
                    "permission-pending" -> MemoGestureState.IDLE to listOf(
                        if (input.granted == true) MemoEffect.Tip(MemoTip.NOW_HOLD) else MemoEffect.Failed("permission-denied"),
                    )
                    "busy", "canceled" -> idle
                    else -> MemoGestureState.IDLE to listOf(MemoEffect.Failed(input.code, input.message))
                }
            }
            is MemoInput.Tick -> if (state.isRecording) next(state.copy(seconds = input.seconds)) else unchanged
            MemoInput.Stop -> if (state.phase == MemoPhase.LOCKED) end(MemoEndAction.REVIEW) else unchanged
            MemoInput.Send -> when (state.phase) {
                MemoPhase.LOCKED -> end(MemoEndAction.SEND)
                MemoPhase.REVIEW -> MemoGestureState.IDLE to listOf(MemoEffect.SendReviewed)
                else -> unchanged
            }
            MemoInput.Delete -> {
                if (state.phase != MemoPhase.LOCKED && state.phase != MemoPhase.REVIEW) return unchanged
                if (state.seconds >= DELETE_CONFIRM_SECONDS) {
                    return next(state.copy(confirmingDelete = true), MemoEffect.ConfirmDelete(state.seconds, state.phase == MemoPhase.LOCKED))
                }
                if (state.phase == MemoPhase.LOCKED) end(MemoEndAction.CANCEL) else MemoGestureState.IDLE to listOf(MemoEffect.DiscardReviewed)
            }
            MemoInput.DeleteConfirmed -> {
                if (!state.confirmingDelete) return unchanged
                if (state.phase == MemoPhase.LOCKED) end(MemoEndAction.CANCEL) else MemoGestureState.IDLE to listOf(MemoEffect.DiscardReviewed)
            }
            MemoInput.DeleteKept -> next(state.copy(confirmingDelete = false))
            is MemoInput.Limit -> when (state.phase) {
                // At the limit the recording has already stopped: a held memo follows the release rule (a finger past
                // the cancel line cancels), a locked one goes to review.
                MemoPhase.HOLDING ->
                    if (state.cancelArmed) end(MemoEndAction.CANCEL, state.copy(seconds = input.seconds))
                    else end(if (sendOnRelease) MemoEndAction.SEND else MemoEndAction.REVIEW, state.copy(seconds = input.seconds))
                MemoPhase.LOCKED -> end(MemoEndAction.REVIEW, state.copy(seconds = input.seconds))
                else -> unchanged
            }
            MemoInput.NativeStopped -> if (state.isRecording || state.phase == MemoPhase.PRESSING) idle else unchanged
            MemoInput.Leave -> when {
                // Its chat left the screen: a take left behind becomes a draft chip in the chat it started in.
                state.phase == MemoPhase.PRESSING -> next(state.copy(canceled = true))
                state.isRecording -> end(MemoEndAction.DRAFT)
                state.phase == MemoPhase.REVIEW -> MemoGestureState.IDLE to listOf(MemoEffect.DraftReviewed)
                else -> unchanged
            }
            is MemoInput.Ended -> {
                if (state.phase != MemoPhase.ENDING) return unchanged
                if (input.action == MemoEndAction.REVIEW) next(state.copy(phase = MemoPhase.REVIEW, ending = null, seconds = input.seconds ?: state.seconds))
                else idle
            }
        }
    }
}
