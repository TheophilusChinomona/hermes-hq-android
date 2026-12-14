package net.sitekings.hermeshq.voice

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.UUID

/**
 * This phone's own voice preferences (never written to the gateway), as StateFlows over SharedPreferences. Keys are
 * the iOS app's, so the two read the same way in reports. One instance per process: [VoicePrefs.get].
 */
class VoicePrefs private constructor(private val prefs: SharedPreferences?) {
    private val _sendOnRelease = MutableStateFlow(prefs?.getBoolean(KEY_SEND_ON_RELEASE, true) ?: true)
    /** Send Memo on Release (default on): a held memo sends when let go, else stops into review. */
    val sendOnRelease: StateFlow<Boolean> = _sendOnRelease

    private val _readReplies = MutableStateFlow(if (prefs?.contains(KEY_READ_REPLIES) == true) prefs.getBoolean(KEY_READ_REPLIES, false) else null)
    /** Read Replies Aloud as chosen on this phone; null until the person chooses once (the gateway's auto_tts rules). */
    val readRepliesChosen: StateFlow<Boolean?> = _readReplies

    private val _memoSpeed = MutableStateFlow(prefs?.getFloat(KEY_MEMO_SPEED, 1f) ?: 1f)
    val memoSpeed: StateFlow<Float> = _memoSpeed

    private val _phoneVoice = MutableStateFlow(prefs?.getString(KEY_REPLY_VOICE, "computer") == "phone")
    /** Text to Speech › Voice: the phone's own voice always (true), or the computer's first (false, the default). */
    val phoneVoice: StateFlow<Boolean> = _phoneVoice

    /** The gateway's `voice.auto_tts` as last read (Read Replies Aloud's default until chosen). */
    @Volatile var gatewayAutoTTS: Boolean? = null

    val readRepliesAloud: Boolean get() = TalkDockState.readsRepliesAloud(_readReplies.value, gatewayAutoTTS)

    fun setSendOnRelease(on: Boolean) { _sendOnRelease.value = on; prefs?.edit()?.putBoolean(KEY_SEND_ON_RELEASE, on)?.apply() }
    fun setReadReplies(on: Boolean) { _readReplies.value = on; prefs?.edit()?.putBoolean(KEY_READ_REPLIES, on)?.apply() }
    fun setPhoneVoice(on: Boolean) { _phoneVoice.value = on; prefs?.edit()?.putString(KEY_REPLY_VOICE, if (on) "phone" else "computer")?.apply() }

    /** [live voice] This phone's engine choice (`hq.voice.engine`); null follows the gateway's `voice.voice_chat_mode`. */
    private val _engine = MutableStateFlow(TalkEngine.fromRaw(prefs?.getString(KEY_ENGINE, null)))
    val engine: StateFlow<TalkEngine?> = _engine
    fun setEngine(engine: TalkEngine?) {
        _engine.value = engine
        prefs?.edit()?.apply { if (engine == null) remove(KEY_ENGINE) else putString(KEY_ENGINE, engine.raw) }?.apply()
    }

    /** 1 → 1.5 → 2 → 1, saved app-wide at once. */
    fun cycleMemoSpeed(): Float {
        val next = when (_memoSpeed.value) { 1f -> 1.5f; 1.5f -> 2f; else -> 1f }
        _memoSpeed.value = next
        prefs?.edit()?.putFloat(KEY_MEMO_SPEED, next)?.apply()
        return next
    }

    fun flag(key: String): Boolean = prefs?.getBoolean(key, false) ?: false
    fun setFlag(key: String, on: Boolean = true) { prefs?.edit()?.putBoolean(key, on)?.apply() }

    /** A random id made once for this install (lease names). */
    val installId: String by lazy {
        prefs?.getString(KEY_INSTALL_ID, null)?.takeIf { runCatching { UUID.fromString(it) }.isSuccess }
            ?: UUID.randomUUID().toString().lowercase().also { prefs?.edit()?.putString(KEY_INSTALL_ID, it)?.apply() }
    }

    /** [sync] Settings from another device were written underneath: the synced ones are read again. */
    internal fun reloadSynced() {
        val p = prefs ?: return
        _sendOnRelease.value = p.getBoolean(KEY_SEND_ON_RELEASE, true)
        _readReplies.value = if (p.contains(KEY_READ_REPLIES)) p.getBoolean(KEY_READ_REPLIES, false) else null
        _memoSpeed.value = p.getFloat(KEY_MEMO_SPEED, 1f)
        _phoneVoice.value = p.getString(KEY_REPLY_VOICE, "computer") == "phone"
        _engine.value = TalkEngine.fromRaw(p.getString(KEY_ENGINE, null))
    }

    companion object {
        private const val FILE = "hq_voice_prefs"
        const val KEY_SEND_ON_RELEASE = "hq.voice.sendOnRelease"
        const val KEY_READ_REPLIES = "hq.voice.readRepliesAloud"
        const val KEY_MEMO_SPEED = "hq.voice.memoSpeed"
        const val KEY_REPLY_VOICE = "hq.voice.replyVoice"
        const val KEY_INSTALL_ID = "hq.voice.installId"
        const val KEY_ENGINE = "hq.voice.engine"
        const val KEY_INTRO_SEEN = "hq.voice.introSeen"
        const val KEY_LISTEN_HINT_SEEN = "hq.talk.listenHintSeen"
        const val KEY_TIP_NOW_HOLD = "hq.voice.tip.nowHold"
        const val KEY_TIP_HOLD_TO_RECORD = "hq.voice.tip.holdToRecord"
        const val KEY_TIP_TALK = "hq.voice.tip.talk"

        @Volatile private var shared: VoicePrefs? = null

        fun get(context: Context): VoicePrefs = shared ?: synchronized(this) {
            shared ?: VoicePrefs(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)).also { shared = it }
        }

        /** In-memory prefs for tests and previews. */
        fun memory(): VoicePrefs = VoicePrefs(null)
    }
}
