package net.sitekings.hermeshq.voice

import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.net.GatewayConnection
import java.io.File
import java.util.UUID

/**
 * Dictate with Hermes (3x-talk §8): the microphone records an AAC take into this phone's cache until Done (or the
 * gateway's `voice.max_recording_seconds`, 1…600, default 120); the gateway transcribes it and the words go into the
 * message field at the cursor. Nothing is sent. Stops (keeping nothing) when HQ leaves the screen. Main thread only.
 */
object Dictation {
    enum class Phase { IDLE, STARTING, RECORDING, TRANSCRIBING }

    data class Ui(val phase: Phase = Phase.IDLE, val scope: String? = null, val seconds: Double = 0.0, val level: Double = 0.0, val levels: List<Double> = emptyList())

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui
    private val main = MainScope()
    private var recorder: MemoRecorder? = null
    private var work: Job? = null
    private var deliver: ((String) -> Unit)? = null
    private var source: Triple<Context, ChatSession, GatewayConnection>? = null
    private var limit = 120.0

    fun isActive(scope: String) = _ui.value.phase != Phase.IDLE && _ui.value.scope == scope

    /** Starts dictating into the chat's message field; [deliver] inserts the words at the cursor. */
    fun start(context: Context, chat: ChatSession, conn: GatewayConnection, deliver: (String) -> Unit) {
        val scope = "${chat.profile}/${chat.storedId}"
        cancel()
        if (conn.http.isDemo) { VoiceNotices.post(scope, VoiceNotice.notInDemo); return }
        if (!VoiceAudio.micAllowed(context)) { VoiceNotices.post(scope, VoiceNotice.dictationMicOff); return }
        Talk.endForAnotherMicrophone()
        MemoPlayer.stop()
        ReadAloud.stopAll()
        VoiceAudio.init(context)
        this.deliver = deliver
        source = Triple(context.applicationContext, chat, conn)
        _ui.value = Ui(Phase.STARTING, scope)
        val prefs = VoicePrefs.get(context)
        VoiceGateway.lease(conn.http, main, VoiceWire.LeaseKind.STT, VoiceWire.Lease.VOICE_INPUT, true, prefs.installId, chat.profile)
        work = main.launch {
            val config = VoiceGateway.config(conn.http, chat.profile)
            if (_ui.value.scope != scope || _ui.value.phase != Phase.STARTING) return@launch
            if (!config.sttEnabled) { fail(scope, VoiceNotice.speechToTextOff); return@launch }
            limit = config.maxRecordingSeconds.toDouble()
            val r = MemoRecorder(context.applicationContext, VoiceAudio.Owner.DICTATION)
            r.onLevel = { level, seconds -> if (recorder === r) _ui.value = _ui.value.copy(level = level, seconds = seconds, levels = r.history.takeLast(120)) }
            r.onLimit = { take -> if (recorder === r) { recorder = null; transcribe(scope, take) } }
            r.onInterrupted = { _, take -> if (recorder === r) { recorder = null; take?.file?.delete(); fail(scope, VoiceNotice.recordingFailed("The recording stopped unexpectedly.")) } }
            try {
                r.start(File(context.cacheDir, "dictation/${UUID.randomUUID()}.m4a"), limit)
            } catch (e: MemoBeginError) {
                fail(scope, if (e == MemoBeginError.PermissionDenied) VoiceNotice.dictationMicOff else VoiceNotice.recordingFailed(e.words ?: "Couldn’t start microphone recording."))
                return@launch
            }
            recorder = r
            _ui.value = _ui.value.copy(phase = Phase.RECORDING)
            VoiceEvents.note("dictation began")
        }
    }

    /** Done: stop and transcribe. */
    fun finish() {
        val r = recorder ?: return
        recorder = null
        transcribe(_ui.value.scope ?: return, r.finish())
    }

    private fun transcribe(scope: String, take: MemoRecorder.Take?) {
        val (_, chat, conn) = source ?: return
        if (take == null) { fail(scope, VoiceNotice.noSpeech); return }
        _ui.value = _ui.value.copy(phase = Phase.TRANSCRIBING, level = 0.0)
        work = main.launch {
            val result = VoiceGateway.transcribe(conn.http, take.file, "audio/x-m4a", chat.profile)
            take.file.delete()
            if (_ui.value.scope != scope || _ui.value.phase != Phase.TRANSCRIBING) return@launch
            result.fold(
                { words -> if (words.isBlank()) fail(scope, VoiceNotice.noSpeech) else { deliver?.invoke(words); done() } },
                { fail(scope, VoiceNotice.transcriptionFailed(it as? VoiceFailure ?: VoiceWire.failure(it, "transcribe what you said"))) },
            )
        }
    }

    private fun fail(scope: String, notice: VoiceNotice) {
        done()
        VoiceNotices.post(scope, notice)
    }

    private fun done() {
        source?.let { (context, chat, conn) ->
            VoiceGateway.lease(conn.http, main, VoiceWire.LeaseKind.STT, VoiceWire.Lease.VOICE_INPUT, false, VoicePrefs.get(context).installId, chat.profile)
        }
        source = null
        deliver = null
        _ui.value = Ui()
    }

    /** ✕: stop and keep nothing. */
    fun cancel() {
        work?.cancel(); work = null
        recorder?.cancel(); recorder = null
        if (_ui.value.phase != Phase.IDLE) { VoiceEvents.note("dictation cancelled"); done() }
    }

    /** A memo or a conversation takes the microphone. */
    fun cancelForAnotherMicrophone() = cancel()
}
