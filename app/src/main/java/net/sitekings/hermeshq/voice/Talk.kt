package net.sitekings.hermeshq.voice

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.RequestCenter
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.net.GatewayConnection
import java.io.File

/**
 * Talk (docs/spec/3x-talk.md): one spoken conversation at a time, in one chat. It feeds [TalkLoop] what the
 * microphone, the chat, the connection and the clock say, and performs its effects: takes, transcription, the
 * prompt, the reply's speech, barge-in. While it runs, the [TalkService] keeps HQ running with the microphone when
 * the person leaves the app (FGS types microphone|mediaPlayback), the screen stays awake while HQ is on screen, and
 * the conversation's warm-up leases are held. Main thread only.
 */
object Talk {
    data class Ui(
        val live: Boolean = false,
        val scope: String? = null,
        val storedId: String? = null,
        val profile: String? = null,
        val title: String = "",
        val name: String = "",
        val view: TalkDockView? = null,
        val status: TalkStatus = TalkStatus.IDLE,
        val muted: Boolean = false,
        val elapsed: Double = 0.0,
        val level: Double = 0.0,
        val speakerOn: Boolean = true,
        val route: VoiceAudio.Route = VoiceAudio.Route(TalkRouteKind.SPEAKER, null),
        val problem: String? = null,
        val problemDetail: String? = null,
        val speaksReplies: Boolean = true,
        val firstHint: Boolean = false,
        val bargeIn: Boolean = true,
        /** A paused or stopped conversation's notice, in the chat it ran in. */
        val notice: Pair<String, TalkNotice>? = null,
        /** "Voice chat ended · m:ss", per chat (§6.7). */
        val endedCaptions: Map<String, String> = emptyMap(),
    ) {
        val pillText: String get() = notice?.let { TalkDockState.pillLabel(it.second, name) }
            ?: TalkDockState.pillLabel(name, status, muted, elapsed, problem != null)
    }

    private class Conversation(
        val context: Context,
        val chat: ChatSession,
        val conn: GatewayConnection,
        val requests: RequestCenter?,
        val name: String,
        val state: TalkLoopState,
        val capture: TalkCapture,
        val startedAt: Long,
    ) {
        var config = TalkConfig()
        var speech: SpeechSession? = null
        val jobs = ArrayList<Job>()
        var lastRunning = false
        var lastOpen = true
        var replyFeed: Job? = null
        var level = 0.0
        val scope: String get() = "${chat.profile}/${chat.storedId}"
    }

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui
    private val main = MainScope()
    private val handler = Handler(Looper.getMainLooper())
    private var live: Conversation? = null
    private var phoneVoice: PhoneVoice? = null
    private var hint: TalkListenHint? = null
    private var routeCallback: AudioDeviceCallback? = null
    /** HQ is on screen (written by the activity hooks). */
    @Volatile var onScreen = true
    /** A start was asked for while the chat was opening (the away pill, a notification, a bot tile). */
    var pendingStartScope: String? = null
    /** Runs when a conversation ends, so its chat can be let go if nothing else holds it. */
    var onReleased: ((storedId: String, profile: String) -> Unit)? = null

    fun isLive(): Boolean = live != null
    fun isLiveFor(scope: String): Boolean = live?.scope == scope

    private fun now(): Double = SystemClock.elapsedRealtime() / 1000.0

    private fun prefs(context: Context) = context.getSharedPreferences("hq_voice_prefs", Context.MODE_PRIVATE)
    fun speaksReplies(context: Context) = prefs(context).getBoolean(KEY_SPEAK_REPLIES, true)
    fun setSpeaksReplies(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_SPEAK_REPLIES, on).apply()
        send(TalkLoopInput.SpeaksReplies(on))
    }
    const val KEY_SPEAK_REPLIES = "hq.talk.speakReplies"

    /** Starts a conversation in [chat] (§5.1). The caller has already asked for the microphone permission. */
    fun start(context: Context, chat: ChatSession, conn: GatewayConnection, requests: RequestCenter?, name: String) {
        val scope = "${chat.profile}/${chat.storedId}"
        if (conn.http.isDemo) { VoiceNotices.post(scope, VoiceNotice.notInDemo); return }
        if (!onScreen) { VoiceNotices.post(scope, VoiceNotice.talkNotOnScreen); return }
        if (!VoiceAudio.micAllowed(context)) { VoiceNotices.post(scope, VoiceNotice.talkMicOff(name)); return }
        live?.let { finish(it, TalkEnd.Replaced) }
        MemoPlayer.stop()
        ReadAloud.stopAll()
        Dictation.cancelForAnotherMicrophone()
        VoiceAudio.init(context)
        val prefs = VoicePrefs.get(context)
        if (hint == null) hint = TalkListenHint(prefs.flag(VoicePrefs.KEY_LISTEN_HINT_SEEN))
        val state = TalkLoopState(now(), speaksReplies(context))
        val c = Conversation(context.applicationContext, chat, conn, requests, name, state, TalkCapture(context), SystemClock.elapsedRealtime())
        live = c
        _ui.value = Ui(live = true, scope = scope, storedId = chat.storedId, profile = chat.profile, title = chat.title, name = name,
            speaksReplies = state.speaksReplies, endedCaptions = emptyMap())
        VoiceNotices.dismiss(scope)
        wire(c)
        VoiceAudio.keepAwake.hold("conversation")
        VoiceAudio.acquire(VoiceAudio.Owner.CONVERSATION) { forGood ->
            if (forGood && live === c) send(TalkLoopInput.Interrupted(TalkPauseCause.INTERRUPTED, null))
        }
        VoiceAudio.routeConversation(loudspeaker = true)
        val install = prefs.installId
        VoiceGateway.lease(conn.http, main, VoiceWire.LeaseKind.TTS, VoiceWire.Lease.CONVERSATION, true, install, chat.profile)
        VoiceGateway.lease(conn.http, main, VoiceWire.LeaseKind.STT, VoiceWire.Lease.CONVERSATION, true, install, chat.profile)
        TalkService.start(context, name)
        VoiceEvents.note("conversation started")
        send(TalkLoopInput.Start)
        c.jobs += main.launch { ticker(c) }
        c.jobs += main.launch {
            val config = VoiceGateway.config(conn.http, chat.profile)
            if (live !== c) return@launch
            prefs.gatewayAutoTTS = config.autoTTS
            if (!config.sttEnabled) { failStart(c, VoiceNotice.speechToTextOff); return@launch }
            c.config = config
            c.state.bargeIn = config.bargeIn
            c.state.stopPhrases = config.stopPhrases
            _ui.value = _ui.value.copy(bargeIn = config.bargeIn)
            try {
                c.capture.prepare()
            } catch (e: Exception) {
                if (live !== c) return@launch
                failStart(c, VoiceNotice.talkEngine((e as? VoiceFailure)?.detail ?: e.message))
                return@launch
            }
            if (live !== c) return@launch
            send(TalkLoopInput.MicReady)
        }
        publish()
    }

    private fun failStart(c: Conversation, notice: VoiceNotice) {
        VoiceEvents.note("conversation did not start: ${notice.title}")
        val scope = c.scope
        finish(c, TalkEnd.Gone)
        VoiceNotices.post(scope, notice)
    }

    private fun wire(c: Conversation) {
        c.capture.onLevel = { level ->
            if (live === c) {
                c.level = if (c.state.muted) 0.0 else level
                if (!c.state.muted) send(TalkLoopInput.Level(level)) else publish()
            }
        }
        c.capture.onTakeEnded = { file, heard, meterFailed, ms ->
            if (live === c) send(TalkLoopInput.TakeEnded(file, heard, meterFailed, ms)) else file.delete()
        }
        c.capture.onBargeSpeech = { if (live === c) send(TalkLoopInput.BargeSpeech) }
        c.capture.onBargeUtterance = { file -> if (live === c) send(TalkLoopInput.BargeUtterance(file)) else file?.delete() }
        c.capture.onFailed = { reason -> if (live === c) send(TalkLoopInput.MicFailed("Voice Stopped", reason, null)) }
        // The chat: turns, replies, questions.
        c.jobs += main.launch {
            c.chat.state.collect { s ->
                if (live !== c) return@collect
                if (s.busy != c.lastRunning) { c.lastRunning = s.busy; send(TalkLoopInput.TurnRunning(s.busy)) }
                newestReply(s.messages)?.let { send(TalkLoopInput.Reply(it)) }
            }
        }
        c.requests?.let { rc ->
            c.jobs += main.launch {
                rc.open.map { asks -> asks.any { it.sessionId == c.chat.runtimeId } }.distinctUntilChanged().collect { waiting ->
                    if (live === c) send(TalkLoopInput.QuestionWaiting(waiting))
                }
            }
        }
        c.jobs += main.launch {
            c.conn.link.collect { link ->
                if (live !== c) return@collect
                when (link) {
                    GatewayConnection.Link.Paused -> { VoiceEvents.note("connection kept for the conversation"); c.conn.resume() }
                    GatewayConnection.Link.SignedOut -> send(TalkLoopInput.ChatClosed("Signed out"))
                    else -> Unit
                }
                val open = link is GatewayConnection.Link.Ready
                if (open != c.lastOpen) { c.lastOpen = open; send(TalkLoopInput.Connection(open)) }
            }
        }
        MemoPlayer.onPlaybackStarted = { if (live === c) send(TalkLoopInput.OtherAudio(true)) }
        val am = VoiceAudio.audioManager(c.context)
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
                if (live !== c) return
                val external = removed.any { it.isSink && it.type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && it.type != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE && it.type != AudioDeviceInfo.TYPE_TELEPHONY }
                if (external) send(TalkLoopInput.Interrupted(TalkPauseCause.ROUTE_LOST, null)) else publish()
            }
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                if (live === c) { VoiceAudio.routeConversation(_ui.value.speakerOn); publish() }
            }
        }
        am?.registerAudioDeviceCallback(cb, handler)
        routeCallback = cb
    }

    /** The reply Talk may speak: the newest message, when it is the bot's (§4.2). */
    private fun newestReply(messages: List<ChatMessage>): SpokenReply? {
        val m = messages.lastOrNull() ?: return null
        if (m.role != ChatMessage.Role.ASSISTANT || m.systemNotice) return null
        return SpokenReply(m.id, m.text, m.pending)
    }

    private suspend fun ticker(c: Conversation) {
        while (live === c) {
            kotlinx.coroutines.delay(250)
            if (live === c) send(TalkLoopInput.Tick)
        }
    }

    // ---- The person's controls ----

    fun end() = send(TalkLoopInput.End)
    fun toggleMute() = send(TalkLoopInput.MuteToggled)
    fun sendNow() = send(TalkLoopInput.SendNow)
    fun stopOrInterrupt() = send(TalkLoopInput.StopOrInterrupt)

    fun toggleSpeaker() {
        val on = !_ui.value.speakerOn
        VoiceAudio.routeConversation(on)
        _ui.value = _ui.value.copy(speakerOn = on)
        publish()
    }

    /** A memo or a dictation takes the microphone: the conversation ends without a notice (§10.1). */
    fun endForAnotherMicrophone() { live?.let { finish(it, TalkEnd.Replaced) } }

    /** The chat went away or the person signed out. */
    fun chatGone(scope: String? = null) { live?.let { if (scope == null || it.scope == scope) finish(it, TalkEnd.Gone) } }

    /** A typed stop phrase while talking ends the conversation and is not sent (§5.5). */
    fun interceptsTyped(scope: String, text: String, attachments: Int): Boolean {
        val c = live ?: return false
        if (c.scope != scope || !TalkStopWord.interceptsTyped(true, text, attachments, c.state.stopPhrases)) return false
        send(TalkLoopInput.Finish(TalkEnd.Said))
        return true
    }

    fun dismissNotice() { _ui.value = _ui.value.copy(notice = null) }
    fun dismissCaption(scope: String) { _ui.value = _ui.value.copy(endedCaptions = _ui.value.endedCaptions - scope) }

    // ---- The loop ----

    fun send(input: TalkLoopInput) {
        val c = live ?: return
        val effects = TalkLoop.reduce(c.state, input, now())
        effects.forEach { perform(c, it) }
        publish()
    }

    private fun perform(c: Conversation, e: TalkLoopEffect) {
        when (e) {
            TalkLoopEffect.BeginTake -> c.capture.beginTake(c.config.silenceMs)
            TalkLoopEffect.FinishTake -> c.capture.finishTake()
            TalkLoopEffect.CancelTake -> c.capture.cancelTake()
            is TalkLoopEffect.Discard -> e.file.delete()
            is TalkLoopEffect.Transcribe -> c.jobs += main.launch { transcribe(c, e.file) }
            is TalkLoopEffect.Submit -> {
                VoiceEvents.note("turn sent${if (e.interrupted) " (interrupted)" else ""}")
                c.chat.sendVoice(ChatSession.VoiceSend(shown = e.text, spoken = true, interrupted = e.interrupted, onDone = { error ->
                    if (error != null && error !is java.util.concurrent.CancellationException && live === c) {
                        send(TalkLoopInput.ChatClosed(VoiceWire.failure(error, "send what you said").reason))
                    }
                }))
            }
            TalkLoopEffect.StopTurn -> c.chat.stop()
            is TalkLoopEffect.OpenSpeech -> openSpeech(c, e.messageId)
            is TalkLoopEffect.FeedSpeech -> c.speech?.append(e.text)
            TalkLoopEffect.FinishSpeech -> c.speech?.finish()
            TalkLoopEffect.StopSpeech -> { c.speech?.stop(); c.speech = null }
            TalkLoopEffect.ArmBarge -> c.capture.armBarge({ c.speech?.isPlaying == true }, c.config.bargeMultiplier, c.config.silenceMs)
            TalkLoopEffect.DisarmBarge -> c.capture.disarmBarge()
            is TalkLoopEffect.Haptic -> Unit // the bar shows the problem line; Android plays no haptic here
            is TalkLoopEffect.Ended -> teardown(c, e.end)
        }
    }

    private suspend fun transcribe(c: Conversation, file: File) {
        val result = VoiceGateway.transcribe(c.conn.http, file, "audio/wav", c.chat.profile)
        file.delete()
        if (live !== c) return
        result.fold(
            { send(TalkLoopInput.Transcript(it)) },
            { val f = it as? VoiceFailure ?: VoiceWire.failure(it, "transcribe what you said"); send(TalkLoopInput.TranscribeFailed(f.reason, f.detail)) },
        )
    }

    private fun openSpeech(c: Conversation, messageId: String) {
        c.speech?.stop()
        val pv = phoneVoice ?: PhoneVoice(c.context).also { phoneVoice = it }
        val prefs = VoicePrefs.get(c.context)
        lateinit var session: SpeechSession
        session = SpeechSession(c.context, messageId, c.chat.profile, c.conn.http, SpeechOwner.CONVERSATION, pv, prefs.phoneVoice.value,
            onStarted = { if (live === c && c.speech === session) send(TalkLoopInput.SpeechStarted) },
            onEnded = { outcome ->
                if (live !== c || c.speech !== session) return@SpeechSession
                c.speech = null
                when (outcome) {
                    SpeechOutcome.Done -> send(TalkLoopInput.SpeechFinished)
                    SpeechOutcome.Stopped -> Unit
                    is SpeechOutcome.Failed -> send(TalkLoopInput.SpeechFailed(outcome.reason, outcome.fatal, outcome.detail))
                }
            },
            onPhoneVoice = { tell, reason -> if (tell && live === c) VoiceNotices.post(c.scope, VoiceNotice.phoneVoice(reason)) },
        )
        c.speech = session
        session.begin()
    }

    private fun finish(c: Conversation, end: TalkEnd) {
        if (live !== c) return
        send(TalkLoopInput.Finish(end))
        if (live === c) teardown(c, end)
    }

    private fun teardown(c: Conversation, end: TalkEnd) {
        if (live !== c) return
        live = null
        val elapsed = (SystemClock.elapsedRealtime() - c.startedAt) / 1000.0
        c.jobs.forEach { it.cancel() }
        c.speech?.stop(); c.speech = null
        c.capture.shutDown()
        routeCallback?.let { VoiceAudio.audioManager(c.context)?.unregisterAudioDeviceCallback(it) }
        routeCallback = null
        MemoPlayer.onPlaybackStarted = null
        VoiceAudio.clearConversationRoute(c.context)
        VoiceAudio.release(VoiceAudio.Owner.CONVERSATION)
        VoiceAudio.keepAwake.release("conversation")
        val install = VoicePrefs.get(c.context).installId
        VoiceGateway.lease(c.conn.http, main, VoiceWire.LeaseKind.TTS, VoiceWire.Lease.CONVERSATION, false, install, c.chat.profile)
        VoiceGateway.lease(c.conn.http, main, VoiceWire.LeaseKind.STT, VoiceWire.Lease.CONVERSATION, false, install, c.chat.profile)
        TalkService.stop(c.context)
        VoiceEvents.note("conversation ended (${endWords(end)}, ${elapsed.toLong()} s)")
        val notice = when (end) {
            is TalkEnd.Paused -> TalkDockState.pausedNotice(end.cause, c.name, end.detail)
            is TalkEnd.Stopped -> TalkDockState.stoppedNotice(end.title, end.message, end.detail)
            else -> null
        }
        val captions = if (end.showsEndedCaption) mapOf(c.scope to TalkDockState.endedCaption(elapsed)) else emptyMap()
        _ui.value = Ui(storedId = c.chat.storedId, profile = c.chat.profile, title = c.chat.title, name = c.name,
            notice = notice?.let { c.scope to it }, endedCaptions = captions, elapsed = elapsed)
        onReleased?.invoke(c.chat.storedId, c.chat.profile)
    }

    private fun endWords(end: TalkEnd) = when (end) {
        TalkEnd.User -> "ended"; TalkEnd.Said -> "stop phrase"; TalkEnd.Replaced -> "replaced"; TalkEnd.Gone -> "chat gone"
        is TalkEnd.Paused -> "paused: ${end.cause.raw}"; is TalkEnd.Stopped -> "stopped: ${end.title}"
    }

    private fun publish() {
        val c = live ?: return
        val s = c.state
        val view = s.view(c.name)
        hint?.let { h -> if (h.observe(view.phase)) VoicePrefs.get(c.context).setFlag(VoicePrefs.KEY_LISTEN_HINT_SEEN) }
        _ui.value = _ui.value.copy(
            view = view, firstHint = hint?.showing == true, status = s.status, muted = s.muted,
            elapsed = (SystemClock.elapsedRealtime() - c.startedAt) / 1000.0,
            level = if (s.status == TalkStatus.SPEAKING) c.speech?.level ?: 0.0 else c.level,
            route = VoiceAudio.outputRoute(c.context),
            problem = s.problem, problemDetail = s.problemDetail, speaksReplies = s.speaksReplies, bargeIn = s.bargeIn,
        )
        TalkService.update(c.context, _ui.value)
    }

    /** Sign-out: everything stops and is forgotten. */
    fun reset() {
        live?.let { finish(it, TalkEnd.Gone) }
        phoneVoice?.shutdown(); phoneVoice = null
        _ui.value = Ui()
    }
}
