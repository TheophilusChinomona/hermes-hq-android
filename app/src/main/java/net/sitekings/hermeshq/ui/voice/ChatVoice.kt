package net.sitekings.hermeshq.ui.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.RequestCenter
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.ui.menus.LocalBotName
import net.sitekings.hermeshq.voice.Dictation
import net.sitekings.hermeshq.voice.MemoController
import net.sitekings.hermeshq.voice.MemoFiles
import net.sitekings.hermeshq.voice.Talk
import net.sitekings.hermeshq.voice.VoiceAudio
import net.sitekings.hermeshq.voice.VoiceNotices
import net.sitekings.hermeshq.voice.VoicePrefs

/**
 * A voice start asked for from outside the chat (Bots › Talk, Memo): "profile/storedId" and what to start. The chat's
 * voice runs it once that chat is on screen.
 */
object VoiceLaunch {
    enum class Kind { TALK, MEMO }
    val pending = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, Kind>?>(null)
    fun request(profile: String, storedId: String, kind: Kind) { pending.value = "$profile/$storedId" to kind }
}

/** The chat on screen's voice: memo target, Talk, dictation, sheets. Null outside a chat. */
val LocalChatVoice = staticCompositionLocalOf<ChatVoice?> { null }

/**
 * What the chat screen's voice controls share: the chat, its connection, the composer's text, the microphone
 * permission prompt, and which voice sheet is open.
 */
class ChatVoice internal constructor(
    val context: Context,
    val chat: ChatSession,
    val conn: GatewayConnection?,
    val requests: RequestCenter?,
    botName: () -> String,
    private val draft: () -> String,
    private val setDraft: (String) -> Unit,
) {
    private val nameOf = botName
    val botName: String get() = nameOf()
    val scope: String get() = "${chat.profile}/${chat.storedId}"
    val prefs: VoicePrefs = VoicePrefs.get(context)
    val files: MemoFiles? get() = conn?.let { MemoFiles.forAccount(context, it.http.account.key) }

    var showIntro by mutableStateOf(false)
    /** The intro opened from "How Voice Works": the information form, no Start button. */
    var introInfo by mutableStateOf(false)
    var showOptions by mutableStateOf(false)
    var showSettings by mutableStateOf(false)
    internal var askMic: ((Boolean) -> Unit) -> Unit = { it(VoiceAudio.micAllowed(context)) }
    /** The memo recorder's way to ask (a touch that raised the prompt records nothing). */
    val askMicForMemo: ((Boolean) -> Unit) -> Unit = { then -> askMic(then) }

    val target: MemoController.Target? get() = conn?.let {
        MemoController.Target(context, chat, it, botName, typed = draft, clearTyped = { setDraft("") })
    }

    fun typed(): String = draft()

    /** The microphone permission, asked once when needed; [then] gets the answer. */
    fun withMic(then: (Boolean) -> Unit) {
        if (VoiceAudio.micAllowed(context)) then(true) else askMic(then)
    }

    /** Talk (§5.1): the intro the first time, then the microphone, then the conversation. */
    fun talk() {
        val c = conn ?: return
        if (!prefs.flag(VoicePrefs.KEY_INTRO_SEEN)) { introInfo = false; showIntro = true; return }
        withMic { granted ->
            if (granted) Talk.start(context, chat, c, requests, botName)
            else VoiceNotices.post(scope, net.sitekings.hermeshq.voice.VoiceNotice.talkMicOff(botName))
        }
    }

    fun introStart() {
        prefs.setFlag(VoicePrefs.KEY_INTRO_SEEN)
        showIntro = false
        talk()
    }

    fun introDismissed() {
        if (!introInfo) prefs.setFlag(VoicePrefs.KEY_INTRO_SEEN)
        showIntro = false
    }

    /** Dictate with Hermes (§8): the words go into the message field, after what is there, with a space. */
    fun dictate() {
        val c = conn ?: return
        withMic { granted ->
            if (!granted) { VoiceNotices.post(scope, net.sitekings.hermeshq.voice.VoiceNotice.dictationMicOff); return@withMic }
            Dictation.start(context, chat, c) { words -> insert(words) }
        }
    }

    /** Dictated words go in at the cursor, with a space before them unless the text there ends in white space (§8). */
    fun insert(words: String) {
        val c = composer
        if (c == null) {
            val now = draft()
            setDraft(if (now.isEmpty() || now.last().isWhitespace()) now + words else "$now $words")
            return
        }
        val f = c.field
        val start = f.selection.min.coerceIn(0, f.text.length)
        val end = f.selection.max.coerceIn(0, f.text.length)
        val before = f.text.substring(0, start)
        val piece = if (before.isEmpty() || before.last().isWhitespace()) words else " $words"
        val text = before + piece + f.text.substring(end)
        c.field = androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(start + piece.length))
    }

    /** The chat's composer, when the chat screen gave it (dictation inserts at its cursor). */
    internal var composer: net.sitekings.hermeshq.ui.chat.ComposerState? = null

    fun openAppSettings() {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/** The chat screen's voice (the [voice] hook in ChatScreen), over its composer. */
@Composable
fun rememberChatVoice(chat: ChatSession, requests: RequestCenter?, composer: net.sitekings.hermeshq.ui.chat.ComposerState): ChatVoice =
    rememberChatVoice(chat, requests, { composer.text }, { composer.set(it) }).also { it.composer = composer }

@Composable
fun rememberChatVoice(chat: ChatSession, requests: RequestCenter?, draft: () -> String, setDraft: (String) -> Unit): ChatVoice {
    val context = LocalContext.current
    val name = rememberUpdatedState(LocalBotName.current)
    val draftNow = rememberUpdatedState(draft)
    val voice = remember(chat) {
        VoiceAudio.init(context)
        ChatVoice(context, chat, chat.voiceConnection, requests, { name.value }, { draftNow.value() }, setDraft)
    }
    var waiting by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val then = waiting
        waiting = null
        then?.invoke(granted)
    }
    voice.askMic = { then -> waiting = then; launcher.launch(Manifest.permission.RECORD_AUDIO) }
    voice.target?.let { MemoController.bind(it) }
    // Bots › Talk / Memo: the bot's chat opens, then its voice starts here.
    LaunchedEffect(voice) {
        VoiceLaunch.pending.collect { p ->
            if (p == null || p.first != voice.scope) return@collect
            VoiceLaunch.pending.value = null
            when (p.second) {
                VoiceLaunch.Kind.TALK -> voice.talk()
                VoiceLaunch.Kind.MEMO -> voice.withMic { granted ->
                    if (granted) MemoController.input(net.sitekings.hermeshq.voice.MemoInput.A11yOpen(android.os.SystemClock.elapsedRealtime().toDouble()), voice.target)
                    else VoiceNotices.post(voice.scope, net.sitekings.hermeshq.voice.VoiceNotice.dictationMicOff)
                }
            }
        }
    }
    DisposableEffect(voice) {
        val job = voice.conn?.let { net.sitekings.hermeshq.voice.ReadAloud.watchReplies(context, chat, it) }
        onDispose {
            job?.cancel()
            // Leaving the chat: a memo being recorded here is kept as a draft; a reading or a dictation stops.
            if (MemoController.ui.value.scope == voice.scope) MemoController.leave()
            if (Dictation.ui.value.scope == voice.scope) Dictation.cancel()
            if (net.sitekings.hermeshq.voice.ReadAloud.ui.value.scope == voice.scope) net.sitekings.hermeshq.voice.ReadAloud.stopAll()
            net.sitekings.hermeshq.voice.MemoPlayer.stop()
        }
    }
    return voice
}
