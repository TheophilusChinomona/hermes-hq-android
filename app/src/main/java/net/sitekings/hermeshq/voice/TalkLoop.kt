package net.sitekings.hermeshq.voice

import java.io.File

// The conversation loop (docs/spec/3x-talk.md §4.2): a pure reducer. `TalkController` feeds it inputs and performs
// the effects; nothing here touches audio, the network or a clock. Ported line for line from upstream
// HermesKit/Voice/TalkLoop.swift.

enum class TalkHaptic { ERROR, WARNING }

sealed class TalkLoopInput {
    /** The person asked for a conversation: the bar shows Starting…. */
    object Start : TalkLoopInput()
    object MicReady : TalkLoopInput()
    data class MicFailed(val title: String, val message: String, val detail: String?) : TalkLoopInput()
    data class Level(val level: Double) : TalkLoopInput()
    data class TakeEnded(val file: File, val heardSpeech: Boolean, val meterFailed: Boolean, val ms: Int) : TalkLoopInput()
    data class Transcript(val text: String) : TalkLoopInput()
    data class TranscribeFailed(val reason: String, val detail: String?) : TalkLoopInput()
    data class TurnRunning(val running: Boolean) : TalkLoopInput()
    data class Reply(val reply: SpokenReply?) : TalkLoopInput()
    /** The first audio of the reply left the speaker. */
    object SpeechStarted : TalkLoopInput()
    object SpeechFinished : TalkLoopInput()
    /** `fatal`: nothing can be played at all, so the conversation stops. */
    data class SpeechFailed(val reason: String, val fatal: Boolean, val detail: String? = null) : TalkLoopInput()
    object BargeSpeech : TalkLoopInput()
    data class BargeUtterance(val file: File?) : TalkLoopInput()
    object MuteToggled : TalkLoopInput()
    data class SetMuted(val muted: Boolean) : TalkLoopInput()
    /** Read Replies Aloud was switched. Off mid-reply stops the voice; the reply carries on as text. */
    data class SpeaksReplies(val on: Boolean) : TalkLoopInput()
    object SendNow : TalkLoopInput()
    object StopOrInterrupt : TalkLoopInput()
    object End : TalkLoopInput()
    data class Connection(val open: Boolean) : TalkLoopInput()
    object Tick : TalkLoopInput()
    data class Interrupted(val cause: TalkPauseCause, val detail: String?) : TalkLoopInput()
    data class QuestionWaiting(val waiting: Boolean) : TalkLoopInput()
    data class OtherAudio(val playing: Boolean) : TalkLoopInput()
    /** The chat cannot send any more (gone, signed out). */
    data class ChatClosed(val reason: String) : TalkLoopInput()
    data class Finish(val reason: TalkEnd) : TalkLoopInput()
}

sealed class TalkLoopEffect {
    object BeginTake : TalkLoopEffect()
    object FinishTake : TalkLoopEffect()
    object CancelTake : TalkLoopEffect()
    data class Transcribe(val file: File) : TalkLoopEffect()
    data class Discard(val file: File) : TalkLoopEffect()
    data class Submit(val text: String, val interrupted: Boolean) : TalkLoopEffect()
    object StopTurn : TalkLoopEffect()
    data class OpenSpeech(val messageId: String) : TalkLoopEffect()
    data class FeedSpeech(val text: String) : TalkLoopEffect()
    object FinishSpeech : TalkLoopEffect()
    object StopSpeech : TalkLoopEffect()
    object ArmBarge : TalkLoopEffect()
    object DisarmBarge : TalkLoopEffect()
    data class Haptic(val haptic: TalkHaptic) : TalkLoopEffect()
    data class Ended(val end: TalkEnd) : TalkLoopEffect()
}

class TalkLoopState(now: Double, var speaksReplies: Boolean, config: TalkConfig = TalkConfig(), val clock: TalkClock = TalkClock()) {
    sealed class Speech {
        object None : Speech()
        data class Open(val id: String) : Speech()
        data class Speaking(val id: String) : Speech()
        object Done : Speech()

        val messageId: String? get() = when (this) { is Open -> id; is Speaking -> id; else -> null }
        val live: Boolean get() = this is Open || this is Speaking
    }

    var status = TalkStatus.IDLE
    var bargeIn = config.bargeIn
    var stopPhrases = config.stopPhrases
    var started = false
    var micReady = false
    var listened = false
    var muted = false
    /** The loop muted itself for a question (it un-mutes itself when the question is answered). */
    var autoMuted = false
    var connectionOpen = true
    var lostSpeech = false
    var takeOpen = false
    var takeTainted = false
    var forceSend = false
    var turnRunning = false
    var bargeArmed = false
    /** Speech began during the bot's turn; the utterance is still being recorded. */
    var awaitingBargeUtterance = false
    /** The words being transcribed came from a barge-in (the echo guard applies). */
    var transcribingBarge = false
    var interruptedAt: Double? = null
    /** Words waiting for a stopped turn to end before they are sent (T16). */
    var pendingSubmit: String? = null
    var pendingSince = 0.0
    var transcribeFailures = 0
    var meterFailures = 0
    var speech: Speech = Speech.None
    var speechFinishSent = false
    /** A reply that was already there when the prompt went out, or that was cut off: never spoken. */
    var ignoredMessageId: String? = null
    var lastReply: SpokenReply? = null
    /** What the bot has been saying this turn, for the echo guard. */
    var spokenText = ""
    val silence = SilenceClock(now, clock)
    var silenceState = TalkSilence.OK
    /** One turn's failure, shown as the bar's line until the next state change (§6.4). */
    var problem: String? = null
    /** The whole of that failure, scrubbed, for Copy Details. */
    var problemDetail: String? = null
    var ended = false

    /** What the bar draws. */
    fun view(name: String): TalkDockView = TalkDockState.view(status, muted, !connectionOpen, lostSpeech, silenceState, listened, name, bargeIn)
}

object TalkLoop {
    fun meterFailure(app: String = TalkDockState.APP) = "The microphone isn’t giving a level, so $app can’t tell when you stop talking."

    fun reduce(state: TalkLoopState, input: TalkLoopInput, now: Double, app: String = TalkDockState.APP): List<TalkLoopEffect> {
        if (state.ended) {
            // A take or an utterance that arrives after the end is only cleaned up.
            return when (input) {
                is TalkLoopInput.TakeEnded -> listOf(TalkLoopEffect.Discard(input.file))
                is TalkLoopInput.BargeUtterance -> input.file?.let { listOf(TalkLoopEffect.Discard(it)) } ?: emptyList()
                else -> emptyList()
            }
        }
        val effects = ArrayList<TalkLoopEffect>()
        val before = state.status

        fun setStatus(s: TalkStatus) {
            if (state.status != s) state.problem = null
            state.status = s
        }
        /** Back to waiting for the person: a new take, unless muted. */
        fun listen() {
            setStatus(TalkStatus.LISTENING)
            state.awaitingBargeUtterance = false
            state.transcribingBarge = false
            if (state.bargeArmed) { state.bargeArmed = false; effects.add(TalkLoopEffect.DisarmBarge) }
            if (state.muted || !state.micReady || state.takeOpen) return
            state.takeOpen = true
            state.takeTainted = !state.connectionOpen
            state.forceSend = false
            state.listened = true
            effects.add(TalkLoopEffect.BeginTake)
        }
        fun arm() {
            if (!state.bargeIn || state.muted || state.bargeArmed) return
            state.bargeArmed = true
            effects.add(TalkLoopEffect.ArmBarge)
        }
        fun end(reason: TalkEnd) {
            state.ended = true
            if (state.speech.live) effects.add(TalkLoopEffect.StopSpeech)
            if (state.takeOpen || state.awaitingBargeUtterance) effects.add(TalkLoopEffect.CancelTake)
            if (state.bargeArmed) effects.add(TalkLoopEffect.DisarmBarge)
            state.takeOpen = false
            state.bargeArmed = false
            state.speech = TalkLoopState.Speech.None
            effects.add(TalkLoopEffect.Ended(reason))
        }
        fun stopSpeaking() {
            if (state.speech.live) effects.add(TalkLoopEffect.StopSpeech)
            state.speech = TalkLoopState.Speech.None
            state.speechFinishSent = false
            state.ignoredMessageId = state.lastReply?.messageId
        }
        fun submit(text: String) {
            val interrupted = state.interruptedAt?.let { now - it <= TalkClock.INTERRUPTED_LIFETIME } ?: false
            state.interruptedAt = null
            state.pendingSubmit = null
            state.ignoredMessageId = state.lastReply?.messageId
            state.speech = TalkLoopState.Speech.None
            state.speechFinishSent = false
            state.spokenText = ""
            state.turnRunning = true
            state.transcribingBarge = false
            setStatus(TalkStatus.THINKING)
            effects.add(TalkLoopEffect.Submit(text, interrupted))
            arm()
        }
        /** The turn and its speech are both over. */
        fun turnDoneIfQuiet() {
            if ((state.status != TalkStatus.THINKING && state.status != TalkStatus.SPEAKING) || state.turnRunning) return
            if (state.speech.live) {
                if (!state.speechFinishSent) { state.speechFinishSent = true; effects.add(TalkLoopEffect.FinishSpeech) }
            } else listen()
        }
        fun setMuted(muted: Boolean, auto: Boolean) {
            state.muted = muted
            state.autoMuted = muted && auto
            state.silence.reset(now)
            state.silenceState = TalkSilence.OK
            if (muted) {
                if (state.takeOpen) { state.takeOpen = false; effects.add(TalkLoopEffect.CancelTake) }
                if (state.awaitingBargeUtterance) { state.awaitingBargeUtterance = false; effects.add(TalkLoopEffect.CancelTake) }
                if (state.bargeArmed) { state.bargeArmed = false; effects.add(TalkLoopEffect.DisarmBarge) }
                if (state.status == TalkStatus.LISTENING) state.problem = null
            } else when (state.status) {
                TalkStatus.LISTENING, TalkStatus.IDLE -> if (state.micReady) listen()
                TalkStatus.THINKING, TalkStatus.SPEAKING -> arm()
                TalkStatus.TRANSCRIBING -> Unit
            }
        }

        when (input) {
            TalkLoopInput.Start -> { state.started = true; state.silence.reset(now) }
            TalkLoopInput.MicReady -> if (state.started && !state.micReady) {
                state.micReady = true
                state.silence.reset(now)
                listen()
            }
            is TalkLoopInput.MicFailed -> end(TalkEnd.Stopped(input.title, input.message, input.detail))
            is TalkLoopInput.Level -> {
                state.silence.observe(state.status, input.level, state.muted, now)
                if (input.level >= TalkClock.SPEECH_LEVEL) state.silenceState = TalkSilence.OK
            }
            is TalkLoopInput.TakeEnded -> run {
                if (!state.takeOpen) { effects.add(TalkLoopEffect.Discard(input.file)); return@run }
                state.takeOpen = false
                val forced = state.forceSend
                state.forceSend = false
                if (state.muted) { effects.add(TalkLoopEffect.Discard(input.file)); return@run }
                if (state.takeTainted || !state.connectionOpen) {
                    // Rule 4: said while the gateway was away. Never transcribed, never sent.
                    if (input.heardSpeech || forced) state.lostSpeech = true
                    effects.add(TalkLoopEffect.Discard(input.file))
                    listen()
                    return@run
                }
                if (input.meterFailed && input.ms < TalkClock.METER_FAILURE_MIN_MS) {
                    state.meterFailures += 1
                    effects.add(TalkLoopEffect.Discard(input.file))
                    if (state.meterFailures >= TalkClock.METER_FAILURE_LIMIT) end(TalkEnd.Stopped("", meterFailure(app), null)) else listen()
                    return@run
                }
                state.meterFailures = 0
                if (!input.heardSpeech && !forced) {
                    effects.add(TalkLoopEffect.Discard(input.file))
                    listen()
                    return@run
                }
                state.lostSpeech = false
                state.transcribingBarge = false
                setStatus(TalkStatus.TRANSCRIBING)
                effects.add(TalkLoopEffect.Transcribe(input.file))
            }
            is TalkLoopInput.Transcript -> run {
                if (state.status != TalkStatus.TRANSCRIBING || state.pendingSubmit != null) return@run
                state.transcribeFailures = 0
                val text = input.text.trim()
                if (text.isEmpty()) { listen(); return@run }
                if (state.transcribingBarge && TalkEcho.isEcho(text, state.spokenText)) {
                    // The microphone heard the bot's own voice.
                    state.interruptedAt = null
                    listen()
                    return@run
                }
                if (TalkStopWord.isStop(text, state.stopPhrases)) { end(TalkEnd.Said); return@run }
                if (!state.connectionOpen) { state.lostSpeech = true; listen(); return@run }
                if (state.turnRunning) {
                    // The stopped turn is still unwinding: the words wait for it (at most `BARGE_SETTLE`).
                    state.pendingSubmit = text
                    state.pendingSince = now
                    return@run
                }
                submit(text)
            }
            is TalkLoopInput.TranscribeFailed -> run {
                if (state.status != TalkStatus.TRANSCRIBING) return@run
                state.transcribeFailures += 1
                if (state.transcribeFailures >= TalkClock.TRANSCRIBE_FAILURE_LIMIT) {
                    end(TalkEnd.Stopped(
                        "Voice Transcription Failed", TalkDockState.shortReason(input.reason) ?: "Your gateway couldn’t turn speech into text.",
                        TalkDockState.noticeDetail(input.reason, input.detail),
                    ))
                    return@run
                }
                effects.add(TalkLoopEffect.Haptic(TalkHaptic.ERROR))
                listen()
                state.problem = TalkDockState.problemLine("Voice Transcription Failed", input.reason)
                state.problemDetail = TalkDockState.problemDetail("Voice Transcription Failed", input.reason, input.detail)
            }
            is TalkLoopInput.TurnRunning -> {
                val was = state.turnRunning
                state.turnRunning = input.running
                if (was && !input.running) {
                    val pending = state.pendingSubmit
                    if (pending != null) submit(pending) else turnDoneIfQuiet()
                }
            }
            is TalkLoopInput.Reply -> run {
                state.lastReply = input.reply
                val reply = input.reply ?: return@run
                if ((state.status != TalkStatus.THINKING && state.status != TalkStatus.SPEAKING) || !state.speaksReplies ||
                    reply.messageId == state.ignoredMessageId) return@run
                val clean = SpeechText.sanitizeForSpeech(reply.text)
                when (val sp = state.speech) {
                    TalkLoopState.Speech.None -> if (clean.isNotEmpty()) {
                        state.speech = TalkLoopState.Speech.Open(reply.messageId)
                        state.speechFinishSent = false
                        state.spokenText = clean
                        effects.add(TalkLoopEffect.OpenSpeech(reply.messageId))
                        effects.add(TalkLoopEffect.FeedSpeech(reply.text))
                    }
                    is TalkLoopState.Speech.Open, is TalkLoopState.Speech.Speaking -> if (sp.messageId == reply.messageId && clean != state.spokenText) {
                        state.spokenText = clean
                        effects.add(TalkLoopEffect.FeedSpeech(reply.text))
                    }
                    TalkLoopState.Speech.Done -> Unit
                }
                if (!reply.pending && state.speech.messageId == reply.messageId && !state.speechFinishSent) {
                    state.speechFinishSent = true
                    effects.add(TalkLoopEffect.FinishSpeech)
                }
            }
            TalkLoopInput.SpeechStarted -> (state.speech as? TalkLoopState.Speech.Open)?.let {
                state.speech = TalkLoopState.Speech.Speaking(it.id)
                if (state.status == TalkStatus.THINKING) setStatus(TalkStatus.SPEAKING)
            }
            TalkLoopInput.SpeechFinished -> if (state.speech != TalkLoopState.Speech.None) {
                state.speech = TalkLoopState.Speech.Done
                turnDoneIfQuiet()
                if (state.turnRunning && state.status == TalkStatus.SPEAKING) setStatus(TalkStatus.THINKING)
            }
            is TalkLoopInput.SpeechFailed -> run {
                if (state.speech == TalkLoopState.Speech.None) return@run
                if (input.fatal) {
                    end(TalkEnd.Stopped(
                        "Voice Playback Failed", TalkDockState.shortReason(input.reason) ?: "Your gateway couldn’t make the reply’s speech.",
                        TalkDockState.noticeDetail(input.reason, input.detail),
                    ))
                    return@run
                }
                state.speech = TalkLoopState.Speech.Done
                effects.add(TalkLoopEffect.Haptic(TalkHaptic.ERROR))
                if (state.turnRunning) { if (state.status == TalkStatus.SPEAKING) setStatus(TalkStatus.THINKING) } else listen()
                state.problem = TalkDockState.problemLine("Voice Playback Failed", input.reason)
                state.problemDetail = TalkDockState.problemDetail("Voice Playback Failed", input.reason, null)
            }
            TalkLoopInput.BargeSpeech -> if (state.bargeArmed && (state.status == TalkStatus.THINKING || state.status == TalkStatus.SPEAKING)) {
                state.bargeArmed = false // the capture is recording the utterance now
                stopSpeaking()
                state.interruptedAt = now
                if (state.turnRunning) effects.add(TalkLoopEffect.StopTurn)
                state.awaitingBargeUtterance = true
                setStatus(TalkStatus.LISTENING)
                state.silence.reset(now)
            }
            is TalkLoopInput.BargeUtterance -> run {
                val file = input.file
                if (!state.awaitingBargeUtterance) { file?.let { effects.add(TalkLoopEffect.Discard(it)) }; return@run }
                state.awaitingBargeUtterance = false
                if (file == null || state.muted) { file?.let { effects.add(TalkLoopEffect.Discard(it)) }; listen(); return@run }
                if (!state.connectionOpen) {
                    state.lostSpeech = true
                    effects.add(TalkLoopEffect.Discard(file))
                    listen()
                    return@run
                }
                state.transcribingBarge = true
                setStatus(TalkStatus.TRANSCRIBING)
                effects.add(TalkLoopEffect.Transcribe(file))
            }
            TalkLoopInput.MuteToggled -> setMuted(!state.muted, auto = false)
            is TalkLoopInput.SetMuted -> if (state.muted != input.muted) setMuted(input.muted, auto = false) else state.autoMuted = false
            is TalkLoopInput.SpeaksReplies -> {
                state.speaksReplies = input.on
                if (!input.on && state.speech.live) {
                    stopSpeaking()
                    if (state.status == TalkStatus.SPEAKING) setStatus(TalkStatus.THINKING)
                    turnDoneIfQuiet()
                }
            }
            TalkLoopInput.SendNow -> if (state.status == TalkStatus.LISTENING && (state.takeOpen || state.awaitingBargeUtterance) && !state.muted && state.connectionOpen) {
                if (state.takeOpen) state.forceSend = true
                effects.add(TalkLoopEffect.FinishTake)
            }
            TalkLoopInput.StopOrInterrupt -> when (state.status) {
                TalkStatus.THINKING -> {
                    stopSpeaking()
                    if (state.turnRunning) effects.add(TalkLoopEffect.StopTurn)
                    listen()
                }
                TalkStatus.SPEAKING -> {
                    stopSpeaking()
                    state.interruptedAt = now
                    if (state.turnRunning) effects.add(TalkLoopEffect.StopTurn)
                    listen()
                }
                else -> Unit
            }
            TalkLoopInput.End -> end(TalkEnd.User)
            is TalkLoopInput.Connection -> {
                state.connectionOpen = input.open
                if (!input.open && state.takeOpen) state.takeTainted = true
            }
            TalkLoopInput.Tick -> run {
                val pending = state.pendingSubmit
                if (pending != null && now - state.pendingSince >= TalkClock.BARGE_SETTLE) {
                    state.turnRunning = false
                    submit(pending)
                    return@run
                }
                state.silence.observe(state.status, 0.0, state.muted, now)
                val silence = if (state.awaitingBargeUtterance) TalkSilence.OK else state.silence.state(state.status, state.muted, now)
                state.silenceState = silence
                if (silence == TalkSilence.PAUSE) end(TalkEnd.Paused(TalkPauseCause.SILENCE, null))
            }
            is TalkLoopInput.Interrupted -> end(TalkEnd.Paused(input.cause, input.detail))
            is TalkLoopInput.QuestionWaiting -> {
                if (input.waiting) { if (!state.muted) setMuted(true, auto = true) }
                else if (state.muted && state.autoMuted) setMuted(false, auto = false)
            }
            is TalkLoopInput.OtherAudio -> {
                // T13: the conversation mutes itself and stays muted until the person taps Mute.
                if (input.playing) { if (state.muted) state.autoMuted = false else setMuted(true, auto = false) }
            }
            is TalkLoopInput.ChatClosed -> end(TalkEnd.Stopped("Voice Transcription Failed", "This chat can’t send right now.", input.reason.ifEmpty { null }))
            is TalkLoopInput.Finish -> end(input.reason)
        }

        if (before != state.status && (state.status == TalkStatus.THINKING || state.status == TalkStatus.SPEAKING)) state.silenceState = TalkSilence.OK
        return effects
    }
}
