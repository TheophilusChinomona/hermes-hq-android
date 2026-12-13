package net.sitekings.hermeshq.voice

// The live conversation (docs/spec/3x-gpt-live.md §4): a pure reducer beside [TalkLoop]. The voice model owns the
// microphone and the speaker; this decides when a delegation becomes a Hermes turn, what of the reply goes back to be
// spoken, and when the conversation ends. It drives the same [TalkLoopState] the standard engine does, so the bar, the
// pill and the paused / stopped notices are shared. Ported line for line from upstream HermesKit/Voice/LiveTalkLoop.swift
// (its voice-record bookkeeping, which this app does not have yet, left out).

/** The bot asked something that waits for an answer: its id and the words the voice says. */
data class VoiceQuestion(val id: String, val spoken: String)

sealed class LiveTalkInput {
    data object Start : LiveTalkInput()
    /** `session.started`: the voice is listening. */
    data object SessionReady : LiveTalkInput()
    /** The session could not open (the gateway's answer, the microphone, WebRTC). */
    data class SessionFailed(val title: String, val message: String, val detail: String?) : LiveTalkInput()
    data class Transcript(val fragment: LiveTranscriptFragment) : LiveTalkInput()
    data class Delegation(val id: String) : LiveTalkInput()
    /** [grok-live] A delegation that carries its own request (Grok's `ask_agent` argument): the bubble is that text. */
    data class AskAgent(val id: String, val request: String) : LiveTalkInput()
    /** `prompt.submit` was refused before the turn ran. */
    data object SubmitFailed : LiveTalkInput()
    /** The voice's own audio is playing (or stopped). */
    data class AssistantSpeaking(val speaking: Boolean) : LiveTalkInput()
    /** The person spoke over the voice or the vendor cancelled its active response. */
    data object BargeIn : LiveTalkInput()
    data class Level(val level: Double) : LiveTalkInput()
    data class TurnRunning(val running: Boolean) : LiveTalkInput()
    data class Reply(val reply: SpokenReply?) : LiveTalkInput()
    /** The chat's finished replies since the conversation started, oldest first. */
    data class RecentReplies(val replies: List<SpokenReply>) : LiveTalkInput()
    /** The tool the running turn is in (its row's title), or null. */
    data class Tool(val tool: String?) : LiveTalkInput()
    data object MuteToggled : LiveTalkInput()
    data class SetMuted(val muted: Boolean) : LiveTalkInput()
    data object SendNow : LiveTalkInput()
    data object StopOrInterrupt : LiveTalkInput()
    data object End : LiveTalkInput()
    data class Connection(val open: Boolean) : LiveTalkInput()
    data object Tick : LiveTalkInput()
    data class Interrupted(val cause: TalkPauseCause, val detail: String?) : LiveTalkInput()
    data class QuestionWaiting(val waiting: Boolean) : LiveTalkInput()
    /** The bot asked something that waits for an answer; null: it no longer waits. */
    data class Question(val question: VoiceQuestion?) : LiveTalkInput()
    data class OtherAudio(val playing: Boolean) : LiveTalkInput()
    /** The vendor said something went wrong; the session goes on. */
    data class VendorError(val message: String) : LiveTalkInput()
    /** The session ended without the phone asking (`session.closed`, or the transport dropped). */
    data class Closed(val reason: String, val usageSeconds: Double?) : LiveTalkInput()
    data class Finish(val reason: TalkEnd) : LiveTalkInput()
}

sealed class LiveTalkEffect {
    /** A Hermes turn: `text` is the bubble and the stored row, `context` rides the model input (`surface: voice-live`). */
    data class Submit(val text: String, val context: String) : LiveTalkEffect()
    data object StopTurn : LiveTalkEffect()
    data class Speak(val delegationId: String?, val text: String) : LiveTalkEffect()
    data class Think(val delegationId: String?, val text: String) : LiveTalkEffect()
    data class Instruct(val text: String) : LiveTalkEffect()
    /** The live session is ready for the person to speak. */
    data object ConnectedChime : LiveTalkEffect()
    /** What the person said in answer to the bot's question [id]. */
    data class AnswerQuestion(val id: String, val text: String) : LiveTalkEffect()
    data class SetMuted(val muted: Boolean) : LiveTalkEffect()
    data object CloseSession : LiveTalkEffect()
    data class Haptic(val haptic: TalkHaptic) : LiveTalkEffect()
    data class Ended(val end: TalkEnd) : LiveTalkEffect()
    /** The live voice went away without the person ending it: the conversation goes on with the standard engine. */
    data class FallBack(val reason: String) : LiveTalkEffect()
}

class LiveTalkState(
    /** Which voice runs: Grok takes a delegation's answer whole (one function output). */
    val engine: TalkEngine = TalkEngine.GPT_LIVE,
    /** The person's words have been heard in this session: until then no delegation becomes a turn. */
    var personSpoke: Boolean = false,
) {
    val wholeAnswers: Boolean get() = engine == TalkEngine.GROK_LIVE
    /** The session was given some of the chat: the voice is told that is only its latest part. */
    var seeded = false
    /** A closed transport cannot later become ready, even if its readiness callback was already queued. */
    var readinessInvalidated = false
    /** The bot's question the voice has asked and the person has not answered yet: what they say next answers it. */
    var questionId: String? = null
    val transcript = ArrayList<LiveTranscriptFragment>()
    var assistantSpeaking = false
    /** The delegation Hermes is answering; late replies for an older one are not spoken. */
    var delegationId: String? = null
    /** The reply being spoken and how much of its speech text has gone out. */
    var spokenReplyId: String? = null
    var spokenLength = 0
    /** A reply that was already there when the delegation went out: never spoken. */
    var ignoredReplyId: String? = null
    var lastTool: String? = null
    /** The newest tool not yet passed on, and when a progress note last went out. */
    var pendingTool: String? = null
    var toolNoteAt: Double? = null
    /** Everything heard since the last delegation went out (both speakers): the next request is built from it. */
    val heard = ArrayList<LiveTranscriptFragment>()
    /** The turn was seen running (or answered): idle afterwards means it is over. */
    var turnObserved = false
    var submittedAt = 0.0
    /** The person's words since their last pause, judged whole for the stop phrase. */
    var utterance = ""
    var utteranceAt: Double? = null
    /** How much of each reply's speech text has gone to the voice, whichever way it went. Never trimmed. */
    val passedOn = HashMap<String, Int>()
    /** The newest speech texts passed on whole, flattened: a reply read again under another id is not said twice. */
    val passedTexts = ArrayList<String>()
    /** Replies a catch-up has settled, with the length of their text then. */
    val caughtUp = HashMap<String, Int>()
    /** [resume] The newest request handed over and how far its answer got toward the person's ears. */
    var lastAsked: String? = null
    var answer = AnswerStage.NONE
    /** Rides the first delegation's context, then cleared: the previous talk's answer was never heard. */
    var resumeNote: String? = null
    var speakingReplyIds = HashSet<String>()
    var pendingSpeakReplyIds = HashSet<String>()

    enum class AnswerStage { NONE, WAITING, PASSED, SPEAKING, HEARD }

    /** The last request, when the talk ends with its answer not yet out, not yet spoken, or cut off. */
    val unheardRequest: String? get() = when (answer) {
        AnswerStage.WAITING, AnswerStage.PASSED, AnswerStage.SPEAKING -> lastAsked
        AnswerStage.NONE, AnswerStage.HEARD -> null
    }
}

/** [resume] The next live talk in the same chat within [WINDOW_S] tells the first request it hands over. */
data class LiveTalkResume(val request: String, val endedAt: Double) {
    /** The lines for the first delegation's context, or null when the earlier talk ended too long ago. */
    fun note(now: Double): String? {
        if (now < endedAt || now - endedAt > WINDOW_S) return null
        val words = LiveVoiceWire.collapse(request).take(600)
        if (words.isEmpty()) return null
        return "Previous voice chat, User: $words\n$STOPPED_LINE"
    }

    companion object {
        const val WINDOW_S = 10 * 60.0
        const val STOPPED_LINE = "(The last reply was stopped before it was spoken; the person is resuming — finish that first.)"
    }
}

object LiveTalkLoop {
    /** An accepted delegation may sit this long before "idle and no reply" reads as a finished turn. */
    const val SUBMIT_SETTLE_GRACE = 15.0
    /** Quiet after the person's last words before the utterance is judged as a whole. */
    const val UTTERANCE_SETTLE = 1.5
    /** A progress note waits this long into a turn, and this long after the last one. */
    const val TOOL_NOTE_AFTER = 20.0
    const val TOOL_NOTE_EVERY = 45.0
    /** `heard` is bounded; a request is never this long. */
    const val HEARD_KEEP = 400
    /** `delegationId` for a turn the voice did not ask for: its answer is spoken too (with no delegation). */
    const val OTHER_TURN = ""
    const val PASSED_TEXTS_KEEP = 12
    /** A reply this long found inside one already said is a copy of it. */
    const val COPY_WITHIN = 40

    fun reduce(state: TalkLoopState, live: LiveTalkState, input: LiveTalkInput, now: Double): List<LiveTalkEffect> {
        if (state.ended) return emptyList()
        val effects = ArrayList<LiveTalkEffect>()
        val before = state.status

        fun refreshStatus() {
            val next = when {
                !state.micReady -> TalkStatus.IDLE
                live.assistantSpeaking -> TalkStatus.SPEAKING
                live.delegationId != null -> TalkStatus.THINKING
                else -> TalkStatus.LISTENING
            }
            if (next != state.status) state.problem = null
            state.status = next
        }
        fun end(reason: TalkEnd) {
            state.ended = true
            live.delegationId = null
            effects.add(LiveTalkEffect.CloseSession)
            effects.add(LiveTalkEffect.Ended(reason))
        }
        fun setMuted(muted: Boolean, auto: Boolean) {
            if (state.muted == muted) { state.autoMuted = muted && auto && state.autoMuted; return }
            state.muted = muted
            state.autoMuted = muted && auto
            state.silence.reset(now)
            state.silenceState = TalkSilence.OK
            effects.add(LiveTalkEffect.SetMuted(muted))
        }
        fun clearDelegation() { live.delegationId = null; refreshStatus() }
        fun clearSpeaking() { live.pendingSpeakReplyIds.clear(); live.speakingReplyIds.clear() }
        fun passed(id: String, length: Int, spoken: String) {
            val had = live.passedOn[id]
            if (had != null && length <= had) return
            live.passedOn[id] = length
            if (length >= spoken.length && spoken.isNotEmpty()) {
                live.passedTexts.add(flat(spoken))
                if (live.passedTexts.size > PASSED_TEXTS_KEEP) repeat(live.passedTexts.size - PASSED_TEXTS_KEEP) { live.passedTexts.removeAt(0) }
            }
        }
        fun noteSpeaking(id: String) {
            if (live.assistantSpeaking && id in live.speakingReplyIds) live.speakingReplyIds.add(id) else live.pendingSpeakReplyIds.add(id)
        }
        /** Replies the chat holds that nothing has passed on: said whole, as general session context. */
        fun catchUp(replies: List<SpokenReply>) {
            for (reply in replies) {
                if (reply.pending || live.caughtUp[reply.messageId] == reply.text.length) continue
                // The newest reply is the feed's while a delegation is open, unless it was there before that went out.
                if (live.delegationId != null && reply.messageId == state.lastReply?.messageId && reply.messageId != live.ignoredReplyId) continue
                live.caughtUp[reply.messageId] = reply.text.length
                val spoken = speech(reply)
                val done = live.passedOn[reply.messageId] ?: 0
                if (done >= spoken.length) continue
                val words = flat(spoken)
                if (done == 0 && live.passedTexts.any { it == words || (words.length >= COPY_WITHIN && it.contains(words)) }) {
                    live.passedOn[reply.messageId] = spoken.length
                    continue
                }
                effects.add(LiveTalkEffect.Speak(null, spoken.substring(done)))
                passed(reply.messageId, spoken.length, spoken)
                noteSpeaking(reply.messageId)
            }
        }
        /** Pass the reply on: whole sentences while it streams, the rest once the turn is over. */
        fun feed() {
            val delegation = live.delegationId ?: return
            val reply = state.lastReply ?: return
            if (reply.messageId == live.ignoredReplyId) return
            val id = if (delegation == OTHER_TURN) null else delegation
            live.turnObserved = true
            val spoken = speech(reply)
            if (live.spokenReplyId != reply.messageId) { live.spokenReplyId = reply.messageId; live.spokenLength = 0 }
            // What went out another way (a catch-up while this reply was not the newest) is not said again.
            live.spokenLength = maxOf(live.spokenLength, minOf(live.passedOn[reply.messageId] ?: 0, spoken.length))
            try {
                if (reply.pending || state.turnRunning) {
                    if (live.wholeAnswers) return // [grok-live] one answer, once the turn is over
                    // The last ". " before the end: everything up to it is a finished sentence.
                    var cut = live.spokenLength
                    if (spoken.length >= 3) {
                        var index = spoken.length - 3
                        while (index >= live.spokenLength) {
                            if (spoken[index] == '.' && spoken[index + 1] == ' ') { cut = index + 1; break }
                            index -= 1
                        }
                    }
                    if (cut > live.spokenLength) {
                        effects.add(LiveTalkEffect.Speak(id, spoken.substring(live.spokenLength, cut)))
                        live.spokenLength = cut
                        noteSpeaking(reply.messageId)
                    }
                    return
                }
                val fresh = spoken.length > live.spokenLength
                if (fresh) {
                    effects.add(LiveTalkEffect.Speak(id, spoken.substring(live.spokenLength)))
                    live.spokenLength = spoken.length
                }
                // [resume] The answer is out; heard once the voice has actually finished playing it.
                if (spoken.isNotEmpty() && id != null && live.answer == LiveTalkState.AnswerStage.WAITING) {
                    live.answer = if (live.assistantSpeaking && reply.messageId in live.speakingReplyIds) LiveTalkState.AnswerStage.SPEAKING
                        else LiveTalkState.AnswerStage.PASSED
                }
                if (fresh && spoken.isNotEmpty()) noteSpeaking(reply.messageId)
                clearDelegation()
            } finally {
                passed(reply.messageId, live.spokenLength, spoken)
            }
        }
        /** A progress note for the newest tool, when one is due. */
        fun noteTool() {
            val id = live.delegationId ?: return
            val tool = live.pendingTool ?: return
            if (id == OTHER_TURN || now - live.submittedAt < TOOL_NOTE_AFTER) return
            if (live.toolNoteAt?.let { now - it < TOOL_NOTE_EVERY } == true) return
            live.pendingTool = null
            live.toolNoteAt = now
            effects.add(LiveTalkEffect.Think(id, LiveVoiceWire.toolNote(tool)))
        }
        /** An idle chat after the grace with nothing spoken: the turn ended without words (tools only, an error, Stop). */
        fun settleIfQuiet() {
            val id = live.delegationId ?: return
            if (state.turnRunning || !(live.turnObserved || now - live.submittedAt > SUBMIT_SETTLE_GRACE)) return
            if (live.spokenLength == 0 && id != OTHER_TURN) {
                effects.add(LiveTalkEffect.Think(id, LiveVoiceWire.NO_SPOKEN_RESULT))
                if (live.answer == LiveTalkState.AnswerStage.WAITING) live.answer = LiveTalkState.AnswerStage.NONE
            }
            clearDelegation()
        }
        /** A delegation becomes a turn: [asked] is the request when the voice said it, else everything said since the last one. */
        fun delegate(id: String, asked: String?) {
            val (lastTurn, exchange) = LiveVoiceWire.delegationPrompt(LiveVoiceWire.contextWindow(live.transcript))
            var context = exchange
            val request = asked?.let(LiveVoiceWire::collapse) ?: LiveVoiceWire.spokenRequest(live.heard)
            val prompt = request.ifEmpty { lastTurn }
            live.heard.clear()
            // The voice answers a bare "stop" itself and rarely delegates it; when it does, it ends the chat.
            if (prompt.isNotEmpty() && TalkStopWord.isStop(prompt, state.stopPhrases)) { end(TalkEnd.Said); return }
            if (prompt.isEmpty()) { effects.add(LiveTalkEffect.Think(id, LiveVoiceWire.NO_SPOKEN_RESULT)); return }
            // The bot is waiting on a question the voice asked: these words answer it, in the turn that is running.
            live.questionId?.let { question ->
                live.questionId = null
                live.delegationId = id
                live.submittedAt = now
                effects.add(LiveTalkEffect.AnswerQuestion(question, prompt))
                refreshStatus()
                return
            }
            // A newer request supersedes the one still running. What the voice had begun saying of the reply so far is
            // not caught up later.
            clearSpeaking()
            if (state.turnRunning) state.lastReply?.messageId?.let { if (live.passedOn.containsKey(it)) live.passedOn[it] = Int.MAX_VALUE }
            live.delegationId = id
            live.spokenReplyId = null
            live.spokenLength = 0
            live.lastTool = null
            live.pendingTool = null
            live.toolNoteAt = null
            live.turnObserved = false
            live.submittedAt = now
            live.ignoredReplyId = state.lastReply?.messageId
            live.lastAsked = prompt
            live.answer = LiveTalkState.AnswerStage.WAITING
            live.resumeNote?.let { note ->
                live.resumeNote = null
                context = if (context.isEmpty()) note else note + "\n" + context
            }
            effects.add(LiveTalkEffect.Submit(prompt, context))
            refreshStatus()
        }

        when (input) {
            LiveTalkInput.Start -> { state.started = true; state.silence.reset(now) }
            LiveTalkInput.SessionReady -> if (state.started && !state.micReady && !live.readinessInvalidated) {
                state.micReady = true
                state.listened = true
                state.silence.reset(now)
                effects.add(LiveTalkEffect.Instruct(LiveVoiceWire.QUIET_WHILE_WORKING))
                if (live.seeded) effects.add(LiveTalkEffect.Instruct(LiveVoiceWire.CHAT_NOTE))
                if (state.muted) effects.add(LiveTalkEffect.SetMuted(true))
                effects.add(LiveTalkEffect.ConnectedChime)
                refreshStatus()
            }
            is LiveTalkInput.SessionFailed -> end(TalkEnd.Stopped(input.title, input.message, input.detail))
            is LiveTalkInput.Transcript -> run {
                val fragment = input.fragment
                live.transcript.add(fragment)
                if (live.transcript.size > LiveVoiceWire.TRANSCRIPT_KEEP_LIMIT) {
                    live.transcript.subList(0, live.transcript.size - LiveVoiceWire.TRANSCRIPT_KEEP_TRIM_TO).clear()
                }
                live.heard.add(fragment)
                if (live.heard.size > HEARD_KEEP) live.heard.subList(0, live.heard.size - HEARD_KEEP).clear()
                if (fragment.speaker != LiveTranscriptFragment.Speaker.USER) return@run
                if (LiveVoiceWire.collapse(fragment.text).isNotEmpty()) live.personSpoke = true
                state.silence.reset(now)
                state.silenceState = TalkSilence.OK
                live.utterance += fragment.text
                live.utteranceAt = now
            }
            is LiveTalkInput.Delegation -> {
                // Nothing is handed to the bot before the person has said a word (see [GrokLiveCalls]' same rule).
                if (!live.personSpoke) effects.add(LiveTalkEffect.Think(input.id, LiveVoiceWire.NOBODY_ASKED))
                else delegate(input.id, null)
            }
            is LiveTalkInput.AskAgent -> delegate(input.id, input.request)
            LiveTalkInput.SubmitFailed -> {
                val id = live.delegationId
                if (id != null && id != OTHER_TURN) {
                    effects.add(LiveTalkEffect.Speak(id, LiveVoiceWire.COULD_NOT_REACH))
                    effects.add(LiveTalkEffect.Haptic(TalkHaptic.ERROR))
                    clearDelegation()
                }
            }
            is LiveTalkInput.AssistantSpeaking -> {
                live.assistantSpeaking = input.speaking
                if (input.speaking) {
                    live.speakingReplyIds.addAll(live.pendingSpeakReplyIds)
                    live.pendingSpeakReplyIds.clear()
                    if (live.answer == LiveTalkState.AnswerStage.PASSED) live.answer = LiveTalkState.AnswerStage.SPEAKING
                } else {
                    live.speakingReplyIds.clear()
                    if (live.answer == LiveTalkState.AnswerStage.SPEAKING) live.answer = LiveTalkState.AnswerStage.HEARD
                }
                refreshStatus()
            }
            LiveTalkInput.BargeIn -> {
                if (live.answer == LiveTalkState.AnswerStage.SPEAKING) live.answer = LiveTalkState.AnswerStage.PASSED
                clearSpeaking()
            }
            is LiveTalkInput.Level -> {
                state.silence.observe(state.status, input.level, state.muted, now)
                if (input.level >= TalkClock.SPEECH_LEVEL) state.silenceState = TalkSilence.OK
            }
            is LiveTalkInput.TurnRunning -> run {
                val started = input.running && !state.turnRunning
                state.turnRunning = input.running
                if (started && live.delegationId == null) {
                    live.delegationId = OTHER_TURN
                    live.spokenReplyId = null
                    live.spokenLength = 0
                    live.lastTool = null
                    live.pendingTool = null
                    live.toolNoteAt = null
                    live.submittedAt = now
                    live.ignoredReplyId = state.lastReply?.messageId
                    refreshStatus()
                }
                if (input.running && live.delegationId != null) live.turnObserved = true
                if (input.running) return@run
                feed()
                settleIfQuiet()
            }
            is LiveTalkInput.Reply -> { state.lastReply = input.reply; feed() }
            is LiveTalkInput.RecentReplies -> if (state.micReady) catchUp(input.replies)
            is LiveTalkInput.Tool -> {
                val tool = input.tool
                if (live.delegationId != null && tool != null && tool != live.lastTool) {
                    live.lastTool = tool
                    live.pendingTool = tool
                    noteTool()
                }
            }
            LiveTalkInput.MuteToggled -> setMuted(!state.muted, auto = false)
            is LiveTalkInput.SetMuted -> setMuted(input.muted, auto = false)
            LiveTalkInput.SendNow -> if (state.micReady && !state.muted) effects.add(LiveTalkEffect.Instruct(LiveVoiceWire.RESPOND_NOW))
            LiveTalkInput.StopOrInterrupt -> {
                // An answer cut off while spoken was not heard (the voice going quiet next is not its end).
                val interrupting = live.assistantSpeaking || live.speakingReplyIds.isNotEmpty() || live.pendingSpeakReplyIds.isNotEmpty() || state.turnRunning
                if (live.answer == LiveTalkState.AnswerStage.SPEAKING) live.answer = LiveTalkState.AnswerStage.PASSED
                clearSpeaking()
                if (state.turnRunning) effects.add(LiveTalkEffect.StopTurn)
                if (live.assistantSpeaking) effects.add(LiveTalkEffect.Instruct(LiveVoiceWire.STOP_TALKING))
                if (live.delegationId != null) {
                    live.ignoredReplyId = state.lastReply?.messageId
                    clearDelegation()
                }
                // What the voice was cut off saying is not caught up later.
                if (interrupting) state.lastReply?.messageId?.let { if (live.passedOn.containsKey(it)) live.passedOn[it] = Int.MAX_VALUE }
            }
            LiveTalkInput.End -> end(TalkEnd.User)
            is LiveTalkInput.Connection -> state.connectionOpen = input.open
            LiveTalkInput.Tick -> run {
                val at = live.utteranceAt
                if (at != null && now - at >= UTTERANCE_SETTLE) {
                    val words = live.utterance
                    live.utterance = ""
                    live.utteranceAt = null
                    if (TalkStopWord.isStop(words, state.stopPhrases)) { end(TalkEnd.Said); return@run }
                }
                noteTool()
                settleIfQuiet()
                state.silence.observe(state.status, 0.0, state.muted, now)
                val silence = state.silence.state(state.status, state.muted, now)
                state.silenceState = silence
                // Idle time is billed: a long silence ends the session as the standard engine pauses.
                if (silence == TalkSilence.PAUSE) end(TalkEnd.Paused(TalkPauseCause.SILENCE, null))
            }
            is LiveTalkInput.Interrupted -> end(TalkEnd.Paused(input.cause, input.detail))
            is LiveTalkInput.Question -> run {
                val question = input.question
                if (question == null) { live.questionId = null; return@run }
                if (question.id == live.questionId) return@run
                live.questionId = question.id
                if (state.muted && state.autoMuted) setMuted(false, auto = false)
                val open = live.delegationId?.takeIf { it != OTHER_TURN }
                effects.add(LiveTalkEffect.Speak(open, question.spoken))
            }
            is LiveTalkInput.QuestionWaiting -> {
                if (input.waiting) {
                    // A question the voice has asked is answered by voice: the microphone stays open.
                    if (!state.muted && live.questionId == null) setMuted(true, auto = true)
                } else if (state.muted && state.autoMuted) setMuted(false, auto = false)
            }
            is LiveTalkInput.OtherAudio -> if (input.playing) { if (state.muted) state.autoMuted = false else setMuted(true, auto = false) }
            is LiveTalkInput.VendorError -> {
                effects.add(LiveTalkEffect.Haptic(TalkHaptic.WARNING))
                state.problem = TalkDockState.problemLine(live.engine.title, input.message)
                state.problemDetail = TalkDockState.problemDetail(live.engine.title, input.message, null)
            }
            is LiveTalkInput.Closed -> {
                // Not the person's doing (their end is recorded first, and nothing comes after it): carry on without it.
                clearSpeaking()
                live.readinessInvalidated = true
                live.delegationId = null
                effects.add(LiveTalkEffect.FallBack(input.reason))
            }
            is LiveTalkInput.Finish -> end(input.reason)
        }

        if (before != state.status && (state.status == TalkStatus.THINKING || state.status == TalkStatus.SPEAKING)) state.silenceState = TalkSilence.OK
        return effects
    }

    /** What of a reply the voice is given: its words cleaned for speech, nothing for the bot's way of saying nothing. */
    fun speech(reply: SpokenReply): String = if (SilentWords.isSilent(reply.text)) "" else SpeechText.sanitizeForSpeech(reply.text)

    fun flat(text: String): String = LiveVoiceWire.collapse(text).lowercase()
}

/**
 * The bot's way of saying nothing (upstream `Hydration.isSilentWords`): the gateway's silence markers ("[SILENT]",
 * "NO_REPLY") and a bracketed stand-in such as "(no reply needed)". Never spoken by a live voice.
 */
object SilentWords {
    private val markers = setOf("[SILENT]", "SILENT", "NO_REPLY", "NO REPLY", "[静默]", "静默", "[沉默]", "沉默")
    private val standIn = Regex(
        "\\b(?:no (?:additional|further) (?:\\S+ ){0,2}(?:response|reply)|no (?:user[-‐‑ ]facing|visible) (?:response|reply)|" +
            "no (?:response|reply) (?:is )?(?:needed|required|necessary)|nothing (?:further |more )?to (?:report|add|say))\\b",
        RegexOption.IGNORE_CASE,
    )

    fun isMarker(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty() || t.length > 64) return false
        fun edge(c: Char) = c != '[' && c != ']' && isPunctuation(c)
        val core = t.dropWhile(::edge).dropLastWhile(::edge)
        fun canon(s: String) = s.uppercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        return canon(t) in markers || canon(core) in markers
    }

    fun isSilent(text: String): Boolean {
        var t = text.trim()
        if (isMarker(t)) return true
        // Markdown emphasis around the brackets ("*(no reply needed)*") is still the same stand-in.
        while (t.length > 2 && (t.first() == '*' || t.first() == '_') && t.last() == t.first()) t = t.substring(1, t.length - 1)
        val close = when (t.firstOrNull()) { '[' -> ']'; '(' -> ')'; else -> return false }
        val open = t.first()
        if (t.length > 200 || t.last() != close) return false
        val inside = t.substring(1, t.length - 1)
        if (open in inside || close in inside || '\n' in inside) return false
        return standIn.containsMatchIn(t)
    }

    private fun isPunctuation(c: Char): Boolean = when (Character.getType(c)) {
        Character.CONNECTOR_PUNCTUATION.toInt(), Character.DASH_PUNCTUATION.toInt(), Character.START_PUNCTUATION.toInt(),
        Character.END_PUNCTUATION.toInt(), Character.INITIAL_QUOTE_PUNCTUATION.toInt(), Character.FINAL_QUOTE_PUNCTUATION.toInt(),
        Character.OTHER_PUNCTUATION.toInt() -> true
        else -> false
    }
}
