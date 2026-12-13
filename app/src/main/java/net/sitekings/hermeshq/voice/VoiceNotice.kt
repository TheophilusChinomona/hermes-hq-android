package net.sitekings.hermeshq.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A notice card above the composer (1x-voice §3.7; 3x-talk §5.7, §8), ported from upstream `MemoNotice`. */
data class VoiceNotice(
    val tone: Tone,
    val title: String,
    val message: String,
    val detail: String? = null,
    val action: Action? = null,
    /** "Memo Saved as a Draft": sending a memo from that chat clears it. */
    val draft: Boolean = false,
) {
    enum class Tone { WARNING, ERROR, INFO }
    enum class Action { OPEN_SETTINGS, RETRY, RETRY_TALK, VOICE_SETTINGS, RETRY_DICTATION }

    /** Copy is offered unless it is only a permission notice. */
    val copies: Boolean get() = detail != null || action != Action.OPEN_SETTINGS

    val actionTitle: String? get() = when (action) {
        Action.OPEN_SETTINGS -> "Open Settings"
        Action.RETRY, Action.RETRY_TALK, Action.RETRY_DICTATION -> "Try Again"
        Action.VOICE_SETTINGS -> "Voice Settings…"
        null -> null
    }

    companion object {
        const val APP = TalkDockState.APP

        /** Why the recorder stopped by itself (Android wording: no Siri here). */
        fun why(reason: MemoStopReason): String = when (reason) {
            MemoStopReason.INTERRUPTED -> "A call or another app took the microphone."
            MemoStopReason.BACKGROUND -> "$APP left the screen."
            MemoStopReason.ROUTE_LOST -> "The headset or microphone disconnected."
            MemoStopReason.RESET -> "Android reset its audio."
            MemoStopReason.ERROR, MemoStopReason.LIMIT, MemoStopReason.CANCEL -> "The recording stopped unexpectedly."
        }

        fun savedAsDraft(bot: String, detail: String? = null) = VoiceNotice(Tone.WARNING, "Memo Saved as a Draft",
            "It didn’t send. It’s waiting in the message field of your chat with $bot.", detail, draft = true)

        fun noTranscript(bot: String, detail: String?) = VoiceNotice(Tone.WARNING, "No Transcript for This Voice Memo",
            "Transcription failed. The memo is still attached and plays in the chat; $bot gets it without the text.", detail)

        fun failure(code: String, message: String?): VoiceNotice = when (code) {
            "permission-denied" -> VoiceNotice(Tone.WARNING, "Microphone Access Is Off",
                "Turn on Microphone for $APP in Android Settings to record voice memos.", action = Action.OPEN_SETTINGS)
            "background" -> VoiceNotice(Tone.INFO, "Couldn’t Record", "Voice memos record while $APP is on screen.")
            else -> VoiceNotice(Tone.ERROR, "Couldn’t Record", message ?: "The microphone didn’t start. Try again.", action = Action.RETRY)
        }

        fun couldNotSave(reason: String?) = VoiceNotice(Tone.ERROR, "Couldn’t Save the Memo",
            if (reason.isNullOrEmpty()) "The recording couldn’t be saved on this phone." else "The recording couldn’t be saved: $reason.")

        fun recordingStopped(reason: MemoStopReason, length: String) = VoiceNotice(Tone.INFO, "Recording Stopped",
            "${why(reason)} Your $length memo is waiting in the message field.")

        // Talk (3x-talk §5.7)
        fun talkMicOff(name: String) = VoiceNotice(Tone.WARNING, "Microphone Access Is Off",
            "Turn on Microphone for $APP in Android Settings to talk with $name.", action = Action.OPEN_SETTINGS)
        val speechToTextOff = VoiceNotice(Tone.WARNING, "Voice Unavailable",
            "Speech to Text is off on your gateway. Turn it on in Settings › Voice › Speech to Text, then try again.", action = Action.VOICE_SETTINGS)
        fun talkEngine(detail: String?) = VoiceNotice(Tone.ERROR, "Voice Didn’t Start", "Couldn’t start microphone recording.", detail, Action.RETRY_TALK)
        /** The built-in demo has no computer to listen or speak. */
        val notInDemo = VoiceNotice(Tone.INFO, "Not Available in the Demo",
            "Voice needs your own Hermes gateway to hear you and speak replies. Connect one to talk with your bots.")
        val talkNotOnScreen = VoiceNotice(Tone.INFO, "Voice Didn’t Start",
            "Talk starts while $APP is on screen, then keeps going when you leave. Tap Talk to start again.")
        fun phoneVoice(reason: String) = VoiceNotice(Tone.INFO, "Using This Phone’s Voice",
            "$reason Replies are read with this phone’s voice for now.")

        // Dictation (3x-talk §8)
        val noSpeech = VoiceNotice(Tone.WARNING, "No Speech Detected", "Try recording again.", action = Action.RETRY_DICTATION)
        val dictationMicOff = VoiceNotice(Tone.WARNING, "Microphone Access Is Off",
            "Turn on Microphone for $APP in Android Settings to dictate.", action = Action.OPEN_SETTINGS)
        fun recordingFailed(reason: String) = VoiceNotice(Tone.ERROR, "Voice Recording Failed", reason)
        fun transcriptionFailed(f: VoiceFailure) = VoiceNotice(Tone.ERROR, "Voice Transcription Failed", f.reason, f.detail, Action.RETRY_DICTATION)
    }
}

/** The notice card per chat scope (`profile/storedId`), and the memo drafts' change signal. */
object VoiceNotices {
    private val _cards = MutableStateFlow<Map<String, VoiceNotice>>(emptyMap())
    val cards: StateFlow<Map<String, VoiceNotice>> = _cards

    fun post(scope: String, notice: VoiceNotice) {
        VoiceEvents.note("notice: ${notice.title}")
        _cards.value = _cards.value + (scope to notice)
    }

    fun dismiss(scope: String) { _cards.value = _cards.value - scope }

    /** A memo sent from this chat clears a "Saved as a Draft" card. */
    fun clearDraftNotice(scope: String) { if (_cards.value[scope]?.draft == true) dismiss(scope) }

    fun clearAll() { _cards.value = emptyMap() }
}
