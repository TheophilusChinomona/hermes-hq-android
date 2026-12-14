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
import net.sitekings.hermeshq.chat.Ask
import net.sitekings.hermeshq.settings.Haptics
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
        var state: TalkLoopState,
        var capture: TalkCapture,
        val startedAt: Long,
    ) {
        // [live voice] GPT-Live or Grok Live runs the conversation; the standard engine is the fallback.
        var engine = TalkEngine.STANDARD
        var liveState = LiveTalkState()
        var transport: LiveVoiceTransport? = null
        /** When the live session began (epoch seconds, the chat's timestamps): replies after it may be passed on. */
        var liveSince = 0.0
        var leased = true
        var lastTool: String? = null
        var config = TalkConfig()
        var speech: SpeechSession? = null
        val jobs = ArrayList<Job>()
        var lastRunning = false
        var lastOpen = true
        var replyFeed: Job? = null
        var level = 0.0
        /** [voice record] Everything said with the live voice, both speakers: sent to the chat when the talk ends. */
        val record = ArrayList<VoiceChatRecord.Turn>()
        /** [voice questions] The bot's open question, and the one the live voice was last handed. */
        var clarify: Ask.Clarify? = null
        var voicedQuestion: String? = null
        var lastWaiting: Boolean? = null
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
            c.config = config
            c.state.stopPhrases = config.stopPhrases
            // [live voice] Grok Live only when this phone chose it and the add-on can open a session; GPT-Live when this
            // phone or the gateway's voice.voice_chat_mode names it and a key resolves. Else the standard engine.
            val chosen = prefs.engine.value
            if (chosen == TalkEngine.GROK_LIVE) {
                val status = LiveVoiceGateway.grokStatus(conn.http, chat.profile)
                if (live !== c) return@launch
                if (grokEngine(status, chosen) == TalkEngine.GROK_LIVE) { startLive(c, TalkEngine.GROK_LIVE); return@launch }
                VoiceEvents.note("Grok Live isn’t available here (${status?.reason ?: "no answer"}): the standard engine runs")
            } else if (config.chatMode == TalkEngine.GPT_LIVE || chosen == TalkEngine.GPT_LIVE) {
                val status = LiveVoiceGateway.liveStatus(conn.http, chat.profile)
                if (live !== c) return@launch
                if (engine(config, status, chosen) == TalkEngine.GPT_LIVE) { startLive(c, TalkEngine.GPT_LIVE); return@launch }
                VoiceEvents.note("GPT-Live isn’t available here (${status?.reason ?: "no answer"}): the standard engine runs")
            }
            beginStandard(c)
        }
        publish()
    }

    /** The standard engine: speech to text must be on; the microphone is prepared and the loop told it is ready. */
    private suspend fun beginStandard(c: Conversation) {
        val config = c.config
        if (!config.sttEnabled) { failStart(c, VoiceNotice.speechToTextOff); return }
        c.state.bargeIn = config.bargeIn
        c.state.stopPhrases = config.stopPhrases
        _ui.value = _ui.value.copy(bargeIn = config.bargeIn)
        try {
            c.capture.prepare()
        } catch (e: Exception) {
            if (live !== c) return
            failStart(c, VoiceNotice.talkEngine((e as? VoiceFailure)?.detail ?: e.message))
            return
        }
        if (live !== c) return
        send(TalkLoopInput.MicReady)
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
                if (c.engine.isLive) {
                    val tool = runningTool(s.messages)
                    if (tool != c.lastTool) { c.lastTool = tool; sendLive(LiveTalkInput.Tool(tool)) }
                    sendLive(LiveTalkInput.RecentReplies(spokenReplies(s.messages, c.liveSince)))
                }
            }
        }
        c.requests?.let { rc ->
            c.jobs += main.launch {
                rc.open.collect { asks ->
                    if (live !== c) return@collect
                    val mine = asks.filter { it.sessionId == c.chat.runtimeId }
                    c.clarify = mine.firstNotNullOfOrNull { it as? Ask.Clarify }
                    checkQuestion(c)
                    val waiting = mine.isNotEmpty()
                    if (waiting == c.lastWaiting) return@collect
                    c.lastWaiting = waiting
                    // A live voice asks the bot's question itself and takes the answer by voice: no muting for that card.
                    if (waiting && c.engine.isLive && c.clarify != null) return@collect
                    send(TalkLoopInput.QuestionWaiting(waiting))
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

    /** The tool the running turn is in (its row's title), or null. */
    private fun runningTool(messages: List<ChatMessage>): String? {
        val m = messages.lastOrNull { it.role == ChatMessage.Role.ASSISTANT } ?: return null
        return m.parts.filterIsInstance<net.sitekings.hermeshq.model.Part.Tool>().lastOrNull { it.running }?.let { net.sitekings.hermeshq.chat.ToolWords.title(it) }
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
        if (c.engine.isLive) { liveInput(input)?.let(::sendLive); return }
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
            is TalkLoopEffect.Haptic -> haptic(c, e.haptic)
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
        // [live voice] the session is closed after the end is recorded; a talk cut short is resumed within 10 minutes.
        if (c.engine.isLive) {
            resumes.remove(c.scope)
            if (end != TalkEnd.Gone) c.liveState.unheardRequest?.let { resumes[c.scope] = LiveTalkResume(it, now()) }
        }
        c.transport?.let { t -> c.transport = null; closeTransport(t) }
        // [voice record] The live voice's conversation goes into the chat, for the person and the bot: nothing for a
        // chat that went away, or when the person said nothing. It never stops or steers a running reply.
        if (end != TalkEnd.Gone) VoiceChatRecord.message(c.record, elapsed, c.state.stopPhrases)?.let { record ->
            VoiceEvents.note("voice record sent: ${c.record.size} turns, ${record.length} chars")
            c.chat.sendVoice(ChatSession.VoiceSend(shown = record, spoken = true, label = VoiceChatRecord.parse(record)?.title))
        }
        c.record.clear()
        c.speech?.stop(); c.speech = null
        c.capture.shutDown()
        routeCallback?.let { VoiceAudio.audioManager(c.context)?.unregisterAudioDeviceCallback(it) }
        routeCallback = null
        MemoPlayer.onPlaybackStarted = null
        VoiceAudio.clearConversationRoute(c.context)
        VoiceAudio.release(VoiceAudio.Owner.CONVERSATION)
        VoiceAudio.keepAwake.release("conversation")
        if (c.leased) {
            val install = VoicePrefs.get(c.context).installId
            VoiceGateway.lease(c.conn.http, main, VoiceWire.LeaseKind.TTS, VoiceWire.Lease.CONVERSATION, false, install, c.chat.profile)
            VoiceGateway.lease(c.conn.http, main, VoiceWire.LeaseKind.STT, VoiceWire.Lease.CONVERSATION, false, install, c.chat.profile)
        }
        TalkService.stop(c.context)
        VoiceEvents.note("conversation ended (${endWords(end)}, ${elapsed.toLong()} s)")
        when (end) { // as the iPhone: a pause is a warning, a stop an error
            is TalkEnd.Paused -> Haptics.warning(c.context)
            is TalkEnd.Stopped -> Haptics.error(c.context)
            else -> Unit
        }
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
            level = if (s.status == TalkStatus.SPEAKING) (c.transport?.speakerLevel ?: c.speech?.level ?: 0.0) else c.level,
            route = VoiceAudio.outputRoute(c.context),
            problem = s.problem, problemDetail = s.problemDetail, speaksReplies = s.speaksReplies, bargeIn = s.bargeIn,
        )
        TalkService.update(c.context, _ui.value)
    }

    /**
     * HQ left the screen. A build without foreground services (Play) cannot keep a live session's microphone, and an
     * idle live session is billed: it pauses at once, as the standard engine's silence would.
     */
    fun appLeftScreen() {
        val c = live ?: return
        if (!net.sitekings.hermeshq.BuildConfig.FOREGROUND_SERVICES && c.engine.isLive) send(TalkLoopInput.Interrupted(TalkPauseCause.BACKGROUND, null))
    }

    /** Sign-out: everything stops and is forgotten. */
    fun reset() {
        resumes.clear()
        live?.let { finish(it, TalkEnd.Gone) }
        phoneVoice?.shutdown(); phoneVoice = null
        _ui.value = Ui()
    }

    // ---- [live voice] GPT-Live and Grok Live (docs/spec/3x-gpt-live.md §4, 3x-grok-live.md §4) ----

    /** A live talk cut short, per chat: the next one within 10 minutes finishes its request first. */
    private val resumes = HashMap<String, LiveTalkResume>()
    /** Tests: the live transport to use instead of WebRTC or xAI's socket. */
    @androidx.annotation.VisibleForTesting
    var transportOverride: ((TalkEngine) -> LiveVoiceTransport)? = null

    /** GPT-Live only when the gateway can start it (a key resolves); a phone that chose Grok Live asks [grokEngine]. */
    fun engine(config: TalkConfig?, status: LiveVoiceStatus?, chosen: TalkEngine?): TalkEngine {
        if (status?.available != true || chosen == TalkEngine.GROK_LIVE) return TalkEngine.STANDARD
        return chosen ?: config?.chatMode ?: TalkEngine.STANDARD
    }

    /** Grok Live only when this phone chose it and the add-on can open a session; there is no gateway default. */
    fun grokEngine(status: GrokLiveStatus?, chosen: TalkEngine?): TalkEngine =
        if (chosen == TalkEngine.GROK_LIVE && status?.available == true) TalkEngine.GROK_LIVE else TalkEngine.STANDARD

    /** What the standard loop's inputs mean to the live one (null: nothing). */
    fun liveInput(input: TalkLoopInput): LiveTalkInput? = when (input) {
        TalkLoopInput.Start -> LiveTalkInput.Start
        is TalkLoopInput.MicFailed -> LiveTalkInput.SessionFailed(input.title, input.message, input.detail)
        is TalkLoopInput.Level -> LiveTalkInput.Level(input.level)
        is TalkLoopInput.TurnRunning -> LiveTalkInput.TurnRunning(input.running)
        is TalkLoopInput.Reply -> LiveTalkInput.Reply(input.reply)
        TalkLoopInput.MuteToggled -> LiveTalkInput.MuteToggled
        is TalkLoopInput.SetMuted -> LiveTalkInput.SetMuted(input.muted)
        TalkLoopInput.SendNow -> LiveTalkInput.SendNow
        TalkLoopInput.StopOrInterrupt -> LiveTalkInput.StopOrInterrupt
        TalkLoopInput.End -> LiveTalkInput.End
        is TalkLoopInput.Connection -> LiveTalkInput.Connection(input.open)
        TalkLoopInput.Tick -> LiveTalkInput.Tick
        is TalkLoopInput.Interrupted -> LiveTalkInput.Interrupted(input.cause, input.detail)
        is TalkLoopInput.QuestionWaiting -> LiveTalkInput.QuestionWaiting(input.waiting)
        is TalkLoopInput.OtherAudio -> LiveTalkInput.OtherAudio(input.playing)
        is TalkLoopInput.ChatClosed -> LiveTalkInput.Finish(TalkEnd.Gone)
        is TalkLoopInput.Finish -> LiveTalkInput.Finish(input.reason)
        else -> null
    }

    /**
     * Only an explicit size refusal merits a second, billable exchange. The gateway can wrap a provider's
     * context_length_exceeded in a 502; a bare 400/502 is ambiguous.
     */
    fun rejectsSeed(error: Throwable): Boolean {
        val status: Int?
        val message: String
        when (error) {
            is LiveVoiceError.Refused -> { status = error.status; message = error.detail }
            is VoiceFailure -> {
                val detail = error.detail.orEmpty()
                status = if (detail.startsWith("HTTP ")) detail.drop(5).take(3).toIntOrNull() else null
                message = error.reason + " " + detail
            }
            else -> return false
        }
        if (status == 413) return true
        if (status != null && status !in setOf(400, 422, 502)) return false
        val text = message.lowercase().replace('_', ' ')
        return listOf("context length exceeded", "maximum context length", "context window exceeded", "history too long", "history is too long",
            "history too large", "history is too large", "seed too large", "seed is too large").any { text.contains(it) }
    }

    /** The chat as the voice is given it: the person's words and the bot's spoken words, oldest first. */
    fun seedTurns(messages: List<ChatMessage>): List<LiveVoiceWire.Turn> = messages.takeLast(SEED_ROWS).mapNotNull { m ->
        if (m.systemNotice) return@mapNotNull null
        when (m.role) {
            // [voice record] The next voice chat is told what was said, not the note written for the bot.
            ChatMessage.Role.USER -> VoiceChatRecord.parse(m.text)?.let { LiveVoiceWire.Turn(false, VoiceChatRecord.seedText(it)) }
                ?: m.text.takeIf { it.isNotEmpty() }?.let { LiveVoiceWire.Turn(false, it) }
            ChatMessage.Role.ASSISTANT -> {
                if (m.pending || SilentWords.isSilent(m.text)) return@mapNotNull null
                SpeechText.sanitizeForSpeech(m.text).takeIf { it.isNotEmpty() }?.let { LiveVoiceWire.Turn(true, it) }
            }
            ChatMessage.Role.SYSTEM -> null
        }
    }
    private const val SEED_ROWS = 120

    /** The chat's finished replies since [since] (epoch seconds), oldest first: what a live voice may still pass on. */
    fun spokenReplies(messages: List<ChatMessage>, since: Double): List<SpokenReply> = messages.takeLast(24).mapNotNull { m ->
        val at = m.timestamp ?: return@mapNotNull null
        if (m.role != ChatMessage.Role.ASSISTANT || m.systemNotice || m.pending || m.error != null || m.deliveryFrom != null || at < since) return@mapNotNull null
        val text = m.text.trim()
        if (text.isEmpty() || text.startsWith("Operation interrupted:")) return@mapNotNull null
        SpokenReply(m.id, m.text, false)
    }

    private fun startLive(c: Conversation, engine: TalkEngine) {
        val chat = c.chat
        c.engine = engine
        c.liveState = LiveTalkState(engine)
        c.liveState.resumeNote = resumes.remove(c.scope)?.note(now())
        c.liveSince = System.currentTimeMillis() / 1000.0
        if (c.leased) {
            c.leased = false
            val install = VoicePrefs.get(c.context).installId
            VoiceGateway.lease(c.conn.http, main, VoiceWire.LeaseKind.TTS, VoiceWire.Lease.CONVERSATION, false, install, chat.profile)
            VoiceGateway.lease(c.conn.http, main, VoiceWire.LeaseKind.STT, VoiceWire.Lease.CONVERSATION, false, install, chat.profile)
        }
        VoiceEvents.note("conversation uses ${engine.title}")
        sendLive(LiveTalkInput.Start)
        val turns = seedTurns(chat.state.value.messages)
        val wide = LiveVoiceWire.history(turns)
        val narrow = LiveVoiceWire.history(turns, LiveVoiceWire.narrowSeed)
        c.liveState.seeded = wide.isNotEmpty()
        val http = c.conn.http
        val profile = chat.profile
        val transport = transportOverride?.invoke(engine) ?: if (engine == TalkEngine.GROK_LIVE) {
            GrokLiveVoice(c.context) { LiveVoiceGateway.grokSession(http, profile) }
        } else {
            WebRtcLiveVoice(c.context) { sdp, _ ->
                try {
                    LiveVoiceGateway.liveSession(http, profile, sdp, wide)
                } catch (e: Exception) {
                    if (!rejectsSeed(e) || narrow == wide || live !== c) throw e
                    VoiceEvents.note("gpt-live context refused; retrying with the narrow seed")
                    LiveVoiceGateway.liveSession(http, profile, sdp, narrow)
                }
            }
        }
        c.transport = transport
        wireLive(c, transport)
        c.jobs += main.launch {
            try {
                transport.start { wide }
            } catch (e: kotlinx.coroutines.CancellationException) {
                return@launch
            } catch (e: Exception) {
                if (live !== c || c.transport !== transport) return@launch
                when (e) {
                    // The standard engine needs the microphone too: nothing to fall back to.
                    LiveVoiceError.Denied -> failStart(c, VoiceNotice.talkMicOff(c.name))
                    LiveVoiceError.NoMicrophone -> failStart(c, VoiceNotice.talkEngine("No microphone is available."))
                    is LiveVoiceError.Refused -> fallBack(c, e.detail)
                    is LiveVoiceError.Failed -> fallBack(c, e.reason)
                    is VoiceFailure -> fallBack(c, e.reason)
                    else -> fallBack(c, e.message ?: e.javaClass.simpleName)
                }
            }
        }
    }

    /**
     * The live voice could not start, or went away without the person ending it: the same conversation goes on with the
     * standard engine (a fresh loop, its own microphone and warm-up leases), once the live session has let go.
     */
    private fun fallBack(c: Conversation, reason: String) {
        if (live !== c || !c.engine.isLive) return
        VoiceEvents.note("${c.engine.title} stopped (${VoiceReport.scrub(reason)}): the standard engine takes over")
        c.engine = TalkEngine.STANDARD
        val transport = c.transport
        c.transport = null
        main.launch {
            transport?.close()
            if (live !== c) return@launch
            c.state = TalkLoopState(now(), speaksReplies(c.context))
            c.liveState = LiveTalkState()
            c.lastRunning = false
            c.lastTool = null
            if (!c.leased) {
                c.leased = true
                val install = VoicePrefs.get(c.context).installId
                VoiceGateway.lease(c.conn.http, main, VoiceWire.LeaseKind.TTS, VoiceWire.Lease.CONVERSATION, true, install, c.chat.profile)
                VoiceGateway.lease(c.conn.http, main, VoiceWire.LeaseKind.STT, VoiceWire.Lease.CONVERSATION, true, install, c.chat.profile)
            }
            VoiceAudio.routeConversation(_ui.value.speakerOn)
            send(TalkLoopInput.Start)
            beginStandard(c)
            // A setup xAI never confirmed is said in the dock, not only in the log.
            if (reason == GrokLiveWire.SETUP_TIMEOUT_REASON && live === c && !c.state.ended) {
                c.state.problem = TalkDockState.problemLine(reason, "Using the standard voice instead")
                c.state.problemDetail = TalkDockState.problemDetail(reason, "Using the standard voice instead", null)
                Haptics.warning(c.context)
                publish()
            }
        }
    }

    private fun wireLive(c: Conversation, transport: LiveVoiceTransport) {
        transport.onEvent = { event ->
            if (live === c && c.transport === transport) when (event) {
                is LiveServerEvent.Started -> {
                    VoiceEvents.note("${c.engine.raw} start to ready: ${SystemClock.elapsedRealtime() - c.startedAt} ms")
                    sendLive(LiveTalkInput.SessionReady)
                }
                is LiveServerEvent.Transcript -> {
                    VoiceChatRecord.add(event.fragment, c.record) // [voice record]
                    sendLive(LiveTalkInput.Transcript(event.fragment))
                }
                is LiveServerEvent.Delegation -> sendLive(LiveTalkInput.Delegation(event.id))
                is LiveServerEvent.AskAgent -> sendLive(LiveTalkInput.AskAgent(event.callId, event.request))
                LiveServerEvent.BargeIn -> sendLive(LiveTalkInput.BargeIn)
                is LiveServerEvent.Error -> sendLive(LiveTalkInput.VendorError(event.message))
                is LiveServerEvent.Closed -> sendLive(LiveTalkInput.Closed(event.reason, event.usageSeconds))
                is LiveServerEvent.Other -> Unit
            }
        }
        transport.onDropped = { why -> if (live === c && c.transport === transport) sendLive(LiveTalkInput.Closed(why, null)) }
        transport.onMicLevel = { level ->
            if (live === c && c.transport === transport) {
                c.level = if (c.state.muted) 0.0 else level
                sendLive(LiveTalkInput.Level(level))
            }
        }
        transport.onSpeaking = { speaking -> if (live === c && c.transport === transport) sendLive(LiveTalkInput.AssistantSpeaking(speaking)) }
    }

    fun sendLive(input: LiveTalkInput) {
        val c = live ?: return
        if (!c.engine.isLive) return
        val effects = LiveTalkLoop.reduce(c.state, c.liveState, input, now())
        effects.forEach { performLive(c, it) }
        publish()
    }

    private fun performLive(c: Conversation, e: LiveTalkEffect) {
        val transport = c.transport
        when (e) {
            is LiveTalkEffect.Submit -> {
                VoiceEvents.note("${c.engine.raw} request: ${e.text.split(' ').size} words, context ${e.context.length} chars")
                c.chat.sendVoice(ChatSession.VoiceSend(shown = e.text, spoken = true, voiceContext = e.context, onDone = { error ->
                    if (error != null && error !is java.util.concurrent.CancellationException && live === c) sendLive(LiveTalkInput.SubmitFailed)
                }))
                val running = c.chat.state.value.busy
                c.lastRunning = running
                sendLive(LiveTalkInput.TurnRunning(running))
            }
            LiveTalkEffect.StopTurn -> c.chat.stop()
            is LiveTalkEffect.Speak -> transport?.speak(e.delegationId, e.text)
            is LiveTalkEffect.Think -> transport?.think(e.delegationId, e.text)
            is LiveTalkEffect.Instruct -> transport?.instruct(e.text)
            LiveTalkEffect.ConnectedChime -> chime(c)
            is LiveTalkEffect.AnswerQuestion -> answerQuestion(c, e.id, e.text)
            is LiveTalkEffect.SetMuted -> transport?.setMuted(e.muted)
            LiveTalkEffect.CloseSession -> Unit // teardown closes it, after the end is recorded
            is LiveTalkEffect.Haptic -> haptic(c, e.haptic)
            is LiveTalkEffect.Ended -> teardown(c, e.end)
            is LiveTalkEffect.FallBack -> fallBack(c, e.reason)
        }
    }

    private fun closeTransport(t: LiveVoiceTransport) {
        t.onEvent = null; t.onDropped = null; t.onMicLevel = null; t.onSpeaking = null
        main.launch { t.close() }
    }

    /**
     * The live session is ready for the person to speak: the iPhone's own two-note chime (upstream VoiceConnectedChime,
     * `voice-connected.wav`) on the conversation's voice stream, only while that conversation is still held.
     */
    private fun chime(c: Conversation) {
        if (live !== c) return
        runCatching {
            val player = android.media.MediaPlayer()
            player.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            )
            c.context.resources.openRawResourceFd(net.sitekings.hermeshq.R.raw.voice_connected).use { fd ->
                player.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length)
            }
            player.setOnCompletionListener { it.release() }
            player.setOnErrorListener { mp, _, _ -> mp.release(); true }
            player.prepare()
            if (live === c) player.start() else player.release()
        }.onFailure { VoiceEvents.note("connected chime not played") }
    }

    /** A warning or an error, felt (upstream `Haptics.play(kind == .error ? .error : .warning)`). */
    private fun haptic(c: Conversation, kind: TalkHaptic) {
        if (kind == TalkHaptic.ERROR) Haptics.error(c.context) else Haptics.warning(c.context)
    }

    /** [voice questions] The bot's open question, handed to a live voice once (and its going, once). */
    private fun checkQuestion(c: Conversation) {
        if (!c.engine.isLive || live !== c) return
        val clarify = c.clarify?.takeIf { it.questions.isNotEmpty() }
        val question = clarify?.let { VoiceQuestion(it.id, VoiceQuestionText.spoken(it.questions)) }
        if (question?.id == c.voicedQuestion) return
        c.voicedQuestion = question?.id
        if (question != null) VoiceEvents.note("${c.engine.raw} asks the bot's question aloud")
        sendLive(LiveTalkInput.Question(question))
    }

    /** [voice questions] What the person said, sent as the answer to each of the bot's questions. */
    private fun answerQuestion(c: Conversation, id: String, said: String) {
        val clarify = c.clarify?.takeIf { it.id == id } ?: return
        val rc = c.requests ?: return
        VoiceEvents.note("${c.engine.raw} answer to the bot's question: ${said.split(' ').size} words")
        val answers = clarify.questions.map { VoiceQuestionText.answer(said, it) }
        main.launch { if (!rc.answerClarify(clarify, answers)) VoiceEvents.note("spoken answer to a question not sent") }
    }
}
