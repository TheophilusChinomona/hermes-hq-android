package net.sitekings.hermeshq.voice

import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.net.GatewayConnection

/**
 * Read Aloud (3x-talk §7): one reply read by the gateway's voice (the phone's when it fails, §7.7), and Read Replies
 * Aloud, which reads the newest reply that completes while its chat is on screen. One reading at a time; it stops when
 * HQ leaves the screen, when audio focus goes, when a recording starts, or when a conversation starts. Main thread.
 */
object ReadAloud {
    enum class Phase { IDLE, PREPARING, SPEAKING }

    data class Ui(
        val phase: Phase = Phase.IDLE,
        val messageId: String? = null,
        val scope: String? = null,
        /** "Couldn’t Read Aloud": the reason, for the chat on screen. */
        val failure: Pair<String, String>? = null,
    )

    const val FAILURE_TITLE = "Couldn’t Read Aloud"
    const val NOTHING_TO_READ = "There’s nothing to read in this reply."
    const val NO_ANSWER = "The voice didn’t answer in time. Try again."
    const val CONVERSATION_SPEAKING = "The voice chat is speaking. Try again when it finishes."
    /** No audio this long after asking: the reading is given up (§7.6), after the phone's voice had its turn. */
    const val ANSWER_TIMEOUT_MS = VoiceWire.PHONE_VOICE_AFTER_MS + 10_000

    fun label(phase: Phase) = when (phase) { Phase.IDLE -> "Read Aloud"; Phase.PREPARING -> "Preparing audio"; Phase.SPEAKING -> "Stop reading" }

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui
    private val main = MainScope()
    private var session: SpeechSession? = null
    private var watchdog: Job? = null
    private var phoneVoice: PhoneVoice? = null
    private var leaseHolder: Triple<GatewayConnection, String, String>? = null

    fun phaseFor(messageId: String): Phase = if (_ui.value.messageId == messageId) _ui.value.phase else Phase.IDLE

    /** Read Aloud / Stop Reading on one reply. */
    fun toggle(context: Context, chat: ChatSession, conn: GatewayConnection, message: ChatMessage) {
        if (_ui.value.messageId == message.id) { stopAll(); return }
        read(context, chat, conn, message.id, message.text, auto = false)
    }

    fun read(context: Context, chat: ChatSession, conn: GatewayConnection, messageId: String, text: String, auto: Boolean) {
        val scope = "${chat.profile}/${chat.storedId}"
        stopAll()
        if (Talk.isLive()) {
            if (!auto) _ui.value = Ui(failure = scope to CONVERSATION_SPEAKING)
            return
        }
        if (SpeechText.sanitizeForSpeech(text).isBlank()) {
            if (!auto) _ui.value = Ui(failure = scope to NOTHING_TO_READ)
            return
        }
        MemoPlayer.stop()
        VoiceAudio.init(context)
        if (!VoiceAudio.acquire(VoiceAudio.Owner.SPEECH) { forGood -> if (forGood) stopAll() }) {
            if (!auto) _ui.value = Ui(failure = scope to "Another app is using audio. Try again.")
            return
        }
        VoiceAudio.keepAwake.hold("read-aloud", capMs = 10 * 60_000L)
        val prefs = VoicePrefs.get(context)
        VoiceGateway.lease(conn.http, main, VoiceWire.LeaseKind.TTS, VoiceWire.Lease.READ_ALOUD, true, prefs.installId, chat.profile)
        leaseHolder = Triple(conn, chat.profile, prefs.installId)
        val pv = phoneVoice ?: PhoneVoice(context).also { phoneVoice = it }
        lateinit var s: SpeechSession
        s = SpeechSession(context.applicationContext, messageId, chat.profile, conn.http,
            if (auto) SpeechOwner.REPLIES_ALOUD else SpeechOwner.READ_ALOUD, pv, prefs.phoneVoice.value,
            onStarted = { if (session === s) { watchdog?.cancel(); _ui.value = _ui.value.copy(phase = Phase.SPEAKING) } },
            onEnded = { outcome ->
                if (session !== s) return@SpeechSession
                end()
                if (outcome is SpeechOutcome.Failed && !auto) _ui.value = Ui(failure = scope to outcome.reason)
            },
            onPhoneVoice = { tell, reason -> if (tell) VoiceNotices.post(scope, VoiceNotice.phoneVoice(reason)) },
        )
        session = s
        _ui.value = Ui(Phase.PREPARING, messageId, scope)
        VoiceEvents.note(if (auto) "read replies aloud: reading" else "read aloud: reading")
        s.begin()
        s.append(text)
        s.finish()
        watchdog = main.launch {
            delay(ANSWER_TIMEOUT_MS)
            if (session === s && !s.audible) { s.stop(); end(); if (!auto) _ui.value = Ui(failure = scope to NO_ANSWER) }
        }
    }

    private fun end() {
        session = null
        watchdog?.cancel(); watchdog = null
        VoiceAudio.release(VoiceAudio.Owner.SPEECH)
        VoiceAudio.keepAwake.release("read-aloud")
        leaseHolder?.let { (conn, profile, install) ->
            VoiceGateway.lease(conn.http, main, VoiceWire.LeaseKind.TTS, VoiceWire.Lease.READ_ALOUD, false, install, profile)
        }
        leaseHolder = null
        _ui.value = Ui()
    }

    /** Stop Reading, a recording or a conversation starting, the app leaving the screen. */
    fun stopAll() {
        val s = session ?: return
        session = null
        s.stop()
        end()
    }

    fun dismissFailure() { _ui.value = _ui.value.copy(failure = null) }

    /**
     * Read Replies Aloud (§7.5): watches the chat on screen; the newest reply that completes while it is on screen is
     * read. Replies already there when the chat opened are never read. Call from the chat screen; cancel on leave.
     */
    fun watchReplies(context: Context, chat: ChatSession, conn: GatewayConnection): Job {
        return main.launch {
            var seenDone = chat.state.value.messages.filter { !it.pending }.map { it.id }.toHashSet()
            var streaming = chat.state.value.messages.filter { it.pending }.map { it.id }.toHashSet()
            chat.state.collect { s ->
                val prefs = VoicePrefs.get(context)
                val newest = s.messages.lastOrNull()
                if (newest != null && newest.role == ChatMessage.Role.ASSISTANT && !newest.systemNotice) {
                    if (newest.pending) streaming.add(newest.id)
                    else if (newest.id !in seenDone) {
                        seenDone.add(newest.id)
                        streaming.remove(newest.id)
                        if (prefs.readRepliesAloud && !Talk.isLive() && Talk.onScreen && newest.text.isNotBlank() && _ui.value.phase == Phase.IDLE) {
                            read(context, chat, conn, newest.id, newest.text, auto = true)
                        }
                    }
                }
                if (seenDone.size > 500) seenDone = s.messages.map { it.id }.toHashSet()
                if (streaming.size > 50) streaming = HashSet()
            }
        }
    }
}
