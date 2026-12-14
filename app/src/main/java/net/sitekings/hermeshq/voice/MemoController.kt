package net.sitekings.hermeshq.voice

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.net.GatewayConnection
import java.io.File

/**
 * The one voice memo being recorded (1x-voice §3), for the chat whose composer the touch began in. It runs
 * [MemoGesture]'s effects: the recorder, review, drafts, the send through [MemoSender]. Main thread only.
 */
object MemoController {
    data class Ui(
        val scope: String? = null,
        val gesture: MemoGestureState = MemoGestureState.IDLE,
        val level: Double = 0.0,
        /** One level per 100 ms of the take (the newest 600), for the live waveform. */
        val levels: List<Double> = emptyList(),
        val limit: Double = 600.0,
        /** In review: the take and its shape. */
        val review: File? = null,
        val reviewPeaks: List<Double> = emptyList(),
        /** "Delete this 0:45 voice memo?": the seconds and whether it is still recording. */
        val confirmDelete: Pair<Double, Boolean>? = null,
        val tip: MemoTip? = null,
        /** [live words] The words heard so far (null: nothing listens); in review, the words the memo carries. */
        val words: LiveWordsText? = null,
    )

    class Target(
        val context: Context,
        val chat: ChatSession,
        val conn: GatewayConnection,
        val botName: String,
        /** The composer's typed text goes with a sent memo and is cleared; null when the chat isn't on screen. */
        val typed: () -> String,
        val clearTyped: () -> Unit,
    ) {
        val scope: String get() = "${chat.profile}/${chat.storedId}"
        val files: MemoFiles get() = MemoFiles.forAccount(context, conn.http.account.key)
    }

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui
    private val _drafts = MutableStateFlow(0)
    /** Bumps whenever any chat's memo drafts change. */
    val draftsVersion: StateFlow<Int> = _drafts
    private val main = MainScope()
    private var target: Target? = null
    private var recorder: MemoRecorder? = null
    private var reviewTake: MemoRecorder.Take? = null
    /** [live words] The take's listener and its tap; the words a reviewed take settled on. */
    private var live: LiveWordsTake? = null
    private var reviewWords: String? = null
    /** What the take in review settled on before any fix: a fix sent is learned from it ([WordFixes.learn]). */
    private var reviewHeard: String? = null
    private val senders = HashMap<GatewayConnection, MemoSender>()
    private var prefs: VoicePrefs? = null
    /** Asks for the microphone (set by the chat screen); the answer comes back once. */
    var askMic: (((Boolean) -> Unit) -> Unit)? = null
    /** Leaving the app or the chat: anything recording becomes a draft (§3.4). */
    var onScreen = true

    private fun now() = SystemClock.elapsedRealtime().toDouble()

    fun isBusy(): Boolean = _ui.value.gesture.phase != MemoPhase.IDLE

    fun bind(target: Target) {
        if (_ui.value.gesture.phase == MemoPhase.IDLE) this.target = target
        prefs = VoicePrefs.get(target.context)
    }

    /** The composer's mic: every touch and the recorder's answers come here. */
    fun input(input: MemoInput, from: Target? = null) {
        if (from != null && _ui.value.gesture.phase == MemoPhase.IDLE) { target = from; prefs = VoicePrefs.get(from.context) }
        val before = _ui.value.gesture
        val (next, effects) = MemoGesture.reduce(before, input, prefs?.sendOnRelease?.value ?: true)
        _ui.value = _ui.value.copy(gesture = next, scope = target?.scope)
        if (next.phase == MemoPhase.IDLE && before.phase != MemoPhase.IDLE) settle()
        effects.forEach { run(it, before) }
    }

    private fun settle() {
        _ui.value = _ui.value.copy(level = 0.0, levels = emptyList(), review = null, reviewPeaks = emptyList(), confirmDelete = null, words = null)
    }

    private fun run(effect: MemoEffect, before: MemoGestureState) {
        val t = target
        when (effect) {
            MemoEffect.Begin -> begin()
            is MemoEffect.End -> end(effect.action, before)
            MemoEffect.SendReviewed -> {
                val take = reviewTake
                val words = reviewWords
                if (take != null && t != null) learnFixes(reviewHeard, words)
                reviewTake = null; reviewWords = null; reviewHeard = null
                if (take != null && t != null) send(t, take.file, take.seconds, consumeTyped = true, words = words)
                if (MemoPlayer.state.value.path == take?.file?.absolutePath) MemoPlayer.stop()
            }
            MemoEffect.DiscardReviewed -> {
                reviewTake?.let { if (MemoPlayer.state.value.path == it.file.absolutePath) MemoPlayer.stop(); it.file.parentFile?.deleteRecursively() }
                reviewTake = null; reviewWords = null; reviewHeard = null
            }
            MemoEffect.DraftReviewed -> { reviewTake?.let { if (t != null) deliverDraft(it, t) }; reviewTake = null; reviewWords = null; reviewHeard = null }
            is MemoEffect.ConfirmDelete -> _ui.value = _ui.value.copy(confirmDelete = effect.seconds to effect.recording)
            is MemoEffect.Tip -> _ui.value = _ui.value.copy(tip = effect.tip)
            is MemoEffect.Failed -> t?.let { VoiceNotices.post(it.scope, VoiceNotice.failure(effect.code, effect.message)) }
            is MemoEffect.Haptic, MemoEffect.FocusStatus -> Unit // the UI plays haptics from the state it sees
        }
    }

    fun answerDelete(yes: Boolean) {
        _ui.value = _ui.value.copy(confirmDelete = null)
        input(if (yes) MemoInput.DeleteConfirmed else MemoInput.DeleteKept)
    }

    fun tipShown() { _ui.value = _ui.value.copy(tip = null) }

    private fun begin() {
        val t = target ?: run { input(MemoInput.BeginFailed("busy")); return }
        MemoPlayer.stop()
        ReadAloud.stopAll()
        Dictation.cancelForAnotherMicrophone()
        if (Talk.isLiveFor(t.scope) || Talk.isLive()) Talk.endForAnotherMicrophone()
        if (!onScreen) { input(MemoInput.BeginFailed("background")); return }
        if (!VoiceAudio.micAllowed(t.context)) {
            // The touch raised the permission prompt: nothing records; after Allow, the "Now Hold to Record" tip.
            val ask = askMic
            if (ask == null) input(MemoInput.BeginFailed("permission-denied"))
            else ask { granted -> input(MemoInput.BeginFailed("permission-pending", granted)) }
            return
        }
        val r = MemoRecorder(t.context)
        val limit = MemoPolicy.limitSeconds()
        r.onLevel = { level, seconds ->
            val levels = r.history.takeLast(600)
            _ui.value = _ui.value.copy(level = level, levels = levels, limit = limit)
            if (kotlin.math.floor(seconds) != kotlin.math.floor(_ui.value.gesture.seconds)) input(MemoInput.Tick(seconds))
        }
        r.onLimit = { take -> pending = take; input(MemoInput.Limit(take?.seconds ?: limit)) }
        r.onInterrupted = { reason, take -> stoppedNatively(reason, take, t) }
        try {
            r.start(t.files.newTake(), limit)
        } catch (e: MemoBeginError) {
            input(MemoInput.BeginFailed(e.code, e.grantedAnswer, e.words))
            return
        }
        recorder = r
        // [live words] Once the recorder records, a second tap feeds the words as you speak (the file is untouched).
        LiveWords.init(t.context)
        var started: LiveWordsTake? = null
        started = LiveWordsTake.start(t.context, GatewayWordsLink.forTake(t.conn.http, t.chat.profile, main), main) { text ->
            if (live === started && started != null) _ui.value = _ui.value.copy(words = text)
        }
        live = started
        _ui.value = _ui.value.copy(words = if (started != null) LiveWordsText() else null)
        input(MemoInput.Started(now()))
    }

    /** A take the length limit already stopped, waiting for the gesture's decision. */
    private var pending: MemoRecorder.Take? = null

    private fun end(action: MemoEndAction, before: MemoGestureState) {
        val t = target
        val r = recorder
        recorder = null
        val take = pending ?: if (action == MemoEndAction.CANCEL) { r?.cancel(); null } else r?.finish()
        pending = null
        val listening = live
        live = null
        if (action != MemoEndAction.SEND && action != MemoEndAction.REVIEW || take == null) listening?.cancel()
        if (r == null && take == null) { input(MemoInput.Ended(MemoEndAction.CANCEL)); return }
        if (action == MemoEndAction.CANCEL) { take?.file?.parentFile?.deleteRecursively(); input(MemoInput.Ended(action)); return }
        if (take == null) {
            input(MemoInput.Ended(MemoEndAction.CANCEL))
            t?.let { VoiceNotices.post(it.scope, VoiceNotice.couldNotSave(null)) }
            return
        }
        t?.files?.putShape(take.file.absolutePath, MemoFiles.Shape(take.peaks, take.seconds))
        if (action == MemoEndAction.REVIEW) {
            reviewTake = take
            reviewWords = null
            reviewHeard = null
            _ui.value = _ui.value.copy(review = take.file, reviewPeaks = take.peaks)
            input(MemoInput.Ended(MemoEndAction.REVIEW, take.seconds))
            // [live words] The words settle while review shows; only words keep their row.
            if (listening != null) main.launch {
                val heard = listening.finish().trim()
                if (reviewTake !== take) return@launch
                reviewWords = heard.ifEmpty { null }
                reviewHeard = reviewWords
                _ui.value = _ui.value.copy(words = if (heard.isEmpty()) null else LiveWordsText(heard))
            } else _ui.value = _ui.value.copy(words = null)
            return
        }
        input(MemoInput.Ended(action))
        if (t == null) { listening?.cancel(); take.file.parentFile?.deleteRecursively(); return }
        if (action == MemoEndAction.SEND) {
            if (listening == null) deliverOrKeep(take, t)
            else {
                // The typed words go with it as they are now; the memo waits for its words (1.5 s at most here).
                val typed = t.typed()
                if (typed.isNotEmpty()) t.clearTyped()
                main.launch { dispatch(t, take.file, take.seconds, typed, listening.finish().trim().ifEmpty { null }) }
            }
        } else deliverDraft(take, t)
    }

    private fun stoppedNatively(reason: MemoStopReason, take: MemoRecorder.Take?, t: Target) {
        recorder = null
        live?.cancel(); live = null
        val seconds = take?.seconds ?: _ui.value.gesture.seconds
        input(MemoInput.NativeStopped)
        when (MemoPolicy.finish(reason, seconds)) {
            MemoPolicy.Finish.DRAFT -> if (take != null) {
                t.files.putShape(take.file.absolutePath, MemoFiles.Shape(take.peaks, take.seconds))
                deliverDraft(take, t)
                VoiceNotices.post(t.scope, VoiceNotice.recordingStopped(reason, MemoPolicy.total(seconds)))
            } else VoiceNotices.post(t.scope, VoiceNotice.couldNotSave(null))
            else -> take?.file?.parentFile?.deleteRecursively()
        }
    }

    /** The app or the chat left the screen mid-take: a held or locked memo is kept as a draft, never sent. */
    fun leave() {
        val r = recorder
        if (r != null && _ui.value.gesture.isRecording) {
            val t = target
            recorder = null
            live?.cancel(); live = null
            val take = r.finish()
            input(MemoInput.NativeStopped)
            if (t != null && take != null && take.seconds >= 1) {
                t.files.putShape(take.file.absolutePath, MemoFiles.Shape(take.peaks, take.seconds))
                deliverDraft(take, t)
                VoiceNotices.post(t.scope, VoiceNotice.recordingStopped(MemoStopReason.BACKGROUND, MemoPolicy.total(take.seconds)))
            } else take?.file?.parentFile?.deleteRecursively()
        } else input(MemoInput.Leave)
    }

    private fun deliverOrKeep(take: MemoRecorder.Take, t: Target) {
        send(t, take.file, take.seconds, consumeTyped = true)
    }

    /** Sends a recorded file through the chat (a fresh take, or a draft chip's Send). */
    /**
     * [live words] A take's words in review were fixed: the memo carries the fixed words (null when none are left:
     * the gateway transcribes it then). Spec 3x-live-words §3.1.1.
     */
    fun reviseWords(text: String) {
        if (_ui.value.gesture.phase != MemoPhase.REVIEW || reviewTake == null) return
        reviewWords = text.trim().ifEmpty { null }
        _ui.value = _ui.value.copy(words = LiveWordsText(text))
    }

    /** A memo sent from review with its words fixed: what the fix teaches is kept for later memos. */
    private fun learnFixes(heard: String?, meant: String?) {
        if (heard == null || meant == null || heard == meant) return
        val kept = WordFixes.learn(heard, meant)
        VoiceEvents.note("memo words fixed in review: $kept word fix${if (kept == 1) "" else "es"} kept")
    }

    fun send(t: Target, file: File, seconds: Double, consumeTyped: Boolean, words: String? = null) {
        val typed = if (consumeTyped) t.typed() else ""
        if (consumeTyped && typed.isNotEmpty()) t.clearTyped()
        dispatch(t, file, seconds, typed, words)
    }

    /** [live words] [words]: heard as it recorded; it is the memo's transcript, and the gateway's isn't asked for. */
    private fun dispatch(t: Target, file: File, seconds: Double, typed: String, words: String?) {
        VoiceNotices.clearDraftNotice(t.scope)
        t.files.dropDraft(t.scope, file.absolutePath, deleteFile = false)
        _drafts.value++
        val sender = senders.getOrPut(t.conn) { MemoSender(t.conn, t.files, main, File(t.context.cacheDir, "memo-staging")) }
        sender.send(t.chat, file, seconds, typed, words) { outcome ->
            when (outcome) {
                MemoSender.Outcome.Sent -> Unit
                is MemoSender.Outcome.SentWithoutTranscript -> VoiceNotices.post(t.scope, VoiceNotice.noTranscript(t.botName, outcome.detail))
                is MemoSender.Outcome.Returned -> {
                    t.files.pushDraft(t.scope, MemoFiles.Draft(file.absolutePath, seconds, typed.ifEmpty { null }))
                    _drafts.value++
                    if (outcome.reason != null) VoiceNotices.post(t.scope, VoiceNotice.savedAsDraft(t.botName, outcome.reason))
                }
            }
        }
    }

    private fun deliverDraft(take: MemoRecorder.Take, t: Target) {
        t.files.pushDraft(t.scope, MemoFiles.Draft(take.file.absolutePath, take.seconds, null))
        _drafts.value++
    }

    fun removeDraft(t: Target, path: String) {
        if (MemoPlayer.state.value.path == path) MemoPlayer.stop()
        t.files.dropDraft(t.scope, path, deleteFile = true)
        _drafts.value++
    }

    /** Sign-out: nothing records, nothing is kept in memory. */
    fun reset() {
        recorder?.cancel(); recorder = null
        live?.cancel(); live = null
        reviewTake = null; reviewWords = null; reviewHeard = null; pending = null; target = null
        senders.clear()
        _ui.value = Ui()
    }
}
