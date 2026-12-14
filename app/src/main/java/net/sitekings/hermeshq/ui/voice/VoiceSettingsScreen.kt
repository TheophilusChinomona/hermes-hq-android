package net.sitekings.hermeshq.ui.voice
import net.sitekings.hermeshq.ui.kit.HQSheet

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.settings.ConfigPageScreen
import net.sitekings.hermeshq.settings.ConfigStore
import net.sitekings.hermeshq.settings.InfoRow
import net.sitekings.hermeshq.settings.SettingsApi
import net.sitekings.hermeshq.settings.bots.BotVoice
import net.sitekings.hermeshq.voice.LiveVoices
import net.sitekings.hermeshq.settings.NavRow
import net.sitekings.hermeshq.settings.RadioRow
import net.sitekings.hermeshq.settings.SectionFooter
import net.sitekings.hermeshq.settings.SectionHeader
import net.sitekings.hermeshq.settings.SettingsPage
import net.sitekings.hermeshq.settings.SwitchRow
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.voice.DeviceLiveWords
import net.sitekings.hermeshq.voice.Dictation
import net.sitekings.hermeshq.voice.LiveWordsLanguage
import net.sitekings.hermeshq.voice.WordFixes
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.voice.GatewayWordsWire
import net.sitekings.hermeshq.voice.LiveWords
import net.sitekings.hermeshq.voice.LiveWordsSource
import net.sitekings.hermeshq.voice.MemoController
import net.sitekings.hermeshq.voice.MemoPhase
import net.sitekings.hermeshq.voice.MemoPlayer
import net.sitekings.hermeshq.voice.MemoRecorder
import net.sitekings.hermeshq.voice.Talk
import net.sitekings.hermeshq.voice.TalkDockState
import net.sitekings.hermeshq.voice.VoiceAudio
import net.sitekings.hermeshq.voice.VoiceEvents
import net.sitekings.hermeshq.voice.VoiceFailure
import net.sitekings.hermeshq.voice.VoiceGateway
import net.sitekings.hermeshq.voice.VoicePrefs
import net.sitekings.hermeshq.voice.VoiceReport
import java.io.File

/**
 * Settings › Voice, this phone's own rows (docs/spec/3x-talk.md §9.2): the Talk note, How Voice Works, Send Memo on
 * Release, Read Replies Aloud, the reply voice and Voice Diagnostics. The gateway's voice settings (providers, Speech to
 * Text, the conversation's stop phrases) belong to the gateway settings pages and are not drawn here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceSettingsScreen(
    onBack: () -> Unit, connection: GatewayConnection? = LocalChatVoice.current?.conn, profile: String = LocalChatVoice.current?.chat?.profile ?: "default",
    bots: () -> List<net.sitekings.hermeshq.model.Bot> = { emptyList() },
) {
    // A surface gives the rows that take the content colour the page's own (dark mode included).
    androidx.compose.material3.Surface(color = MaterialTheme.colorScheme.background) { VoicePages(onBack, connection, profile, bots) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VoicePages(onBack: () -> Unit, connection: GatewayConnection?, profile: String, bots: () -> List<net.sitekings.hermeshq.model.Bot>) {
    val context = LocalContext.current
    val prefs = remember { VoicePrefs.get(context) }
    val sendOnRelease by prefs.sendOnRelease.collectAsState()
    val chosen by prefs.readRepliesChosen.collectAsState()
    val phone by prefs.phoneVoice.collectAsState()
    var page by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf(false) }
    // [live voice] The gateway's own settings (the default bot's): its voice.voice_chat_mode and live voices.
    val scope = rememberCoroutineScope()
    val store = remember(connection) { connection?.let { ConfigStore.over(SettingsApi(it), scope) } }
    LaunchedEffect(store) { store?.load() }
    DisposableEffect(store) { onDispose { store?.flush() } }
    val config = store?.state?.collectAsState()?.value?.config
    val chosenEngine by prefs.engine.collectAsState()
    val shownEngine = LiveVoices.engine(chosenEngine, config)
    if (page == "diagnostics") { VoiceDiagnosticsScreen(connection, profile) { page = null }; return }
    if (page == "wordFixes") { WordFixesScreen(onBack = { page = null }, onAdd = { page = "addWordFix" }); return }
    if (page == "addWordFix") { AddWordFixScreen(onBack = { page = "wordFixes" }, onDone = { page = "wordFixes" }); return }
    if (page == "standardVoice" && store != null) {
        ConfigPageScreen("Voice", store, BotVoice.page(config), footer = BotVoice.footer("Hermes", isDefault = true)) { page = null }
        return
    }
    SettingsPage("Voice", onBack) {
        item { VoiceModelSection(shownEngine) { prefs.setEngine(it) } }
        item { LiveVoiceSection(shownEngine, store, connection, bots) { page = "standardVoice" } }
        item { SectionHeader("Voice Conversation") }
        item { SectionFooter("To talk with a bot, tap Talk, the round button next to the message field.") }
        item { NavRow("How Voice Works") { info = true } }
        item {
            SwitchRow("Send Memo on Release", sendOnRelease,
                help = if (sendOnRelease) "Let go of the mic to send. A quick tap records hands-free."
                else "Letting go stops the memo so you can play it back before you send.") { prefs.setSendOnRelease(it) }
        }
        item { NavRow("Voice Diagnostics") { page = "diagnostics" } }
        liveWordsItems(GatewayWordsWire.offered(config)) { page = "wordFixes" }
        item { SectionHeader("Text to Speech") }
        item {
            SwitchRow("Read Replies Aloud", TalkDockState.readsRepliesAloud(chosen, prefs.gatewayAutoTTS),
                help = "Reads each new reply in the chat on screen.") { prefs.setReadReplies(it) }
        }
        item { RadioRow("Your Computer’s Voice", !phone, help = "The voice set on your gateway; this phone’s voice if it fails.") { prefs.setPhoneVoice(false) } }
        item { RadioRow("This Phone’s Voice", phone, help = "Replies are read by Android’s text to speech.") { prefs.setPhoneVoice(true) } }
    }
    if (info) HQSheet(onDismissRequest = { info = false }) {
        TalkIntroContent(LocalChatVoice.current?.botName ?: "Hermes", info = true, sendOnRelease, onStart = {}, onLater = { info = false })
    }
}

/**
 * [live words] Settings › Voice › Live Words (upstream `VoiceSettingsCatalog`, 3x-live-words §5): Words as You Speak,
 * and under it, while on, Words From (This Phone or Hermes) and, for this phone's words, Language; then Word Fixes.
 * The footer says what happens now, and only that.
 */
internal fun androidx.compose.foundation.lazy.LazyListScope.liveWordsItems(hermesOffered: Boolean?, onWordFixes: () -> Unit) {
    item { SectionHeader("Live Words") }
    item {
        val context = LocalContext.current
        remember { LiveWords.init(context) }
        val on by LiveWords.on.collectAsState()
        SwitchRow(LiveWordsCopy.TITLE, on, help = LiveWordsCopy.HINT) { LiveWords.setOn(it) }
    }
    item {
        val on by LiveWords.on.collectAsState()
        val source by LiveWords.source.collectAsState()
        var open by remember { mutableStateOf(false) }
        if (on) androidx.compose.foundation.layout.Box {
            NavRow(LiveWordsCopy.WORDS_FROM, value = source.title, chevron = false) { open = true }
            androidx.compose.material3.DropdownMenu(open, onDismissRequest = { open = false }) {
                LiveWordsSource.entries.forEach { s ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(s.title) }, onClick = { open = false; LiveWords.setSource(s) },
                        trailingIcon = if (s == source) { { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Check, null) } } else null,
                    )
                }
            }
        }
    }
    item {
        // The language is this phone's: no row while Hermes writes the words (it hears its own Speech to Text language).
        val on by LiveWords.on.collectAsState()
        val source by LiveWords.source.collectAsState()
        if (on && source == LiveWordsSource.DEVICE) LiveWordsLanguageRow()
    }
    item {
        val count = WordFixes.all.collectAsState().value.size
        NavRow(WordFixesCopy.TITLE, value = WordFixesCopy.value(count), onClick = onWordFixes)
    }
    item {
        val context = LocalContext.current
        val on by LiveWords.on.collectAsState()
        val source by LiveWords.source.collectAsState()
        val readiness = remember { LiveWords.readiness(context) }
        SectionFooter(if (on && source == LiveWordsSource.HERMES) LiveWordsCopy.hermesNote(hermesOffered) else LiveWordsCopy.note(on, readiness))
    }
}

/**
 * Settings › Voice › Language: Automatic (naming the language it means now, so a wrong guess shows before it is heard),
 * the phone's languages, then every other language the on-device recognizer offers, by name; a language picked
 * earlier that is no longer among them stays listed.
 */
@Composable
private fun LiveWordsLanguageRow() {
    val context = LocalContext.current
    val chosen by LiveWords.language.collectAsState()
    val mine = remember { LiveWordsLanguage.choices(LiveWordsLanguage.phoneLanguages()) }
    var choices by remember { mutableStateOf(mine) }
    LaunchedEffect(Unit) { DeviceLiveWords.offered(context) { choices = LiveWordsLanguage.allChoices(mine, it) } }
    var open by remember { mutableStateOf(false) }
    val automatic = LiveWordsLanguage.automaticTitle(LiveWordsLanguage.automaticName(LiveWordsLanguage.phoneLanguages(), java.util.Locale.getDefault()))
    val tags = listOf("") + choices.map { it.id } + listOfNotNull(chosen?.takeIf { c -> choices.none { it.id == c } })
    fun name(tag: String) = if (tag.isEmpty()) automatic else LiveWordsLanguage.name(tag, choices)
    androidx.compose.foundation.layout.Box {
        NavRow(LiveWordsLanguage.TITLE, value = name(chosen.orEmpty()), chevron = false) { open = true }
        HQMenu(open, onDismissRequest = { open = false }) {
            tags.forEach { tag ->
                HQMenuItem(name(tag), checked = tag == chosen.orEmpty()) {
                    open = false
                    net.sitekings.hermeshq.settings.Haptics.selection(context)
                    LiveWords.setLanguage(tag.ifEmpty { null })
                    // A language offered but not on the phone yet: its model is asked for now.
                    if (tag.isNotEmpty()) DeviceLiveWords.offered(context, tag) {}
                }
            }
        }
    }
}

/** Live Words' words, iOS's with "This Phone" for "This iPhone". */
object LiveWordsCopy {
    const val TITLE = "Words as You Speak"
    const val HINT = "Your words show while you record a voice memo or dictate, and they’re what gets sent."
    const val WORDS_FROM = "Words From"
    private const val ONLY_HERE = "Set on this phone only."

    fun note(on: Boolean, readiness: LiveWords.Readiness): String {
        val after = "Hermes turns your speech into text after you stop."
        val how = when {
            !on -> "Off: $after"
            readiness == LiveWords.Readiness.UNAVAILABLE -> "This phone can’t show your words as you speak, so $after"
            else -> "This phone turns your speech into text as you talk, so memos and Dictate skip the speech to text on Hermes."
        }
        return "$how $ONLY_HERE"
    }

    fun hermesNote(offered: Boolean?): String {
        val how = if (offered == false) "Live Transcription is off on Hermes, so this phone writes your words. Turn it on in Speech to Text."
        else "Hermes writes your words as you record a memo or dictate, in the language set in its Speech to Text settings. If it can’t, or in Talk, your speech is transcribed when you stop."
        return "$how $ONLY_HERE"
    }
}

/** The line under the three test buttons (§9.4), ported from upstream `VoiceTestStatus`. */
sealed class VoiceTestStatus {
    object Start : VoiceTestStatus()
    data class Recording(val seconds: Int) : VoiceTestStatus()
    data class Recorded(val bytes: Long, val mime: String, val input: String?) : VoiceTestStatus()
    data class RecordFailed(val reason: String) : VoiceTestStatus()
    object MicrophoneOff : VoiceTestStatus()
    object Busy : VoiceTestStatus()
    data class Played(val seconds: Double) : VoiceTestStatus()
    data class PlayFailed(val reason: String) : VoiceTestStatus()
    data class Transcribed(val words: String) : VoiceTestStatus()
    data class TranscribeFailed(val reason: String?) : VoiceTestStatus()

    val text: String get() = when (this) {
        Start -> "Transcribe sends the test recording to your Speech to Text provider."
        is Recording -> "Recording $seconds seconds…"
        is Recorded -> if (!input.isNullOrEmpty()) "Recorded ${size(bytes)} ($mime) from “$input”." else "Recorded ${size(bytes)} ($mime)."
        is RecordFailed -> "Recording failed: ${sentence(reason)}"
        MicrophoneOff -> "Allow the microphone in Android Settings"
        Busy -> "Voice is in use. End the conversation, memo or dictation to run a test."
        is Played -> "Played ${String.format(java.util.Locale.US, "%.1f", maxOf(0.0, seconds))} s."
        is PlayFailed -> "Playback failed: ${sentence(reason)}"
        is Transcribed -> if (words.isBlank()) "Transcribed: (no speech detected)" else "Transcribed: “${words.trim()}”"
        is TranscribeFailed -> if (!reason.isNullOrBlank()) "Transcription failed: ${sentence(reason)}" else "Transcription failed on the gateway."
    }

    /** The report's "Test:" line: nothing until a test did something. */
    val reportLine: String? get() = when (this) { Start, Busy, is Recording -> null; else -> text }

    companion object {
        fun sentence(reason: String): String {
            val one = VoiceReport.scrub(reason.replace("\n", " ").trim(), 300)
            if (one.isEmpty()) return "Unknown reason."
            return if (one.last() in ".!?…") one else "$one."
        }
        fun size(bytes: Long): String = if (bytes < 1024) "$bytes bytes" else String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
    }
}

/** The eleven "Right Now" rows (§9.4), report names first, page names second. */
fun voiceFacts(micAllowed: Boolean, echo: String, input: String, output: String): List<Triple<String, String, String>> {
    val talk = Talk.ui.value
    val holders = VoiceAudio.holders.value
    return listOf(
        Triple("Microphone permission", "Microphone Access", if (micAllowed) "allowed" else "not allowed"),
        Triple("Audio session", "Audio Session", if (holders.isEmpty()) "not active" else "active"),
        Triple("Audio in use by", "Audio In Use By", VoiceAudio.inUseBy()),
        Triple("Microphone running", "Microphone On", if (holders.any { it.recording }) "yes" else "no"),
        Triple("Voice processing", "Echo Cancellation", echo),
        Triple("Voice paused", "Voice Paused", talk.notice?.second?.cause?.raw ?: "no"),
        Triple("Input route", "Input", input),
        Triple("Output route", "Output", output),
        Triple("Screen kept awake", "Screen Kept Awake", VoiceAudio.keepAwake.count.let { if (it == 0) "no" else "yes ($it hold${if (it == 1) "" else "s"})" }),
        Triple("Voice memo recording", "Recording a Memo", if (MemoController.ui.value.gesture.isRecording) "yes" else "no"),
        Triple("Live words", "Words as You Speak", "off"),
    )
}

/** Voice Diagnostics (§9.4): Record 3 s, Play, Transcribe; Right Now; Recent Audio Events; Copy Report. */
@Composable
fun VoiceDiagnosticsScreen(connection: GatewayConnection?, profile: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val clip = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<VoiceTestStatus>(VoiceTestStatus.Start) }
    var running by remember { mutableStateOf<String?>(null) }
    var take by remember { mutableStateOf<File?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        VoiceEvents.listener = { tick++ }
        onDispose { VoiceEvents.listener = null; take?.delete(); MemoPlayer.stop() }
    }
    LaunchedEffect(Unit) { while (true) { delay(1_000); tick++ } }
    val busy = Talk.isLive() || MemoController.ui.value.gesture.phase != MemoPhase.IDLE || Dictation.ui.value.phase != Dictation.Phase.IDLE
    val micAllowed = VoiceAudio.micAllowed(context)
    val route = VoiceAudio.outputRoute(context)
    val facts = remember(tick) { voiceFacts(micAllowed, if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) "available" else "unavailable", VoiceAudio.inputName(context), TalkDockState.routeName(route.kind, route.name, "Phone")) }
    val events = remember(tick) { VoiceEvents.recent() }

    fun record() {
        if (!micAllowed) { status = VoiceTestStatus.MicrophoneOff; return }
        if (busy) { status = VoiceTestStatus.Busy; return }
        take?.delete(); take = null
        val r = MemoRecorder(context, VoiceAudio.Owner.DIAGNOSTICS)
        val file = File(context.cacheDir, "voice-diagnostics/test.m4a")
        try { r.start(file, 3.0) } catch (e: Exception) {
            status = VoiceTestStatus.RecordFailed((e as? net.sitekings.hermeshq.voice.MemoBeginError)?.words ?: "The microphone didn’t start.")
            return
        }
        running = "recording"
        VoiceEvents.note("diagnostics: test recording")
        r.onLimit = { t ->
            running = null
            if (t == null) status = VoiceTestStatus.RecordFailed("Nothing was recorded.")
            else { take = t.file; status = VoiceTestStatus.Recorded(t.file.length(), "audio/mp4", VoiceAudio.inputName(context)) }
        }
        r.onInterrupted = { _, t -> running = null; t?.file?.delete(); status = VoiceTestStatus.RecordFailed("Another voice feature took the microphone.") }
        scope.launch { for (s in 1..3) { if (running != "recording") break; status = VoiceTestStatus.Recording(s); delay(1_000) } }
    }

    fun play() {
        val f = take ?: return
        running = "playing"
        val p = android.media.MediaPlayer()
        try {
            p.setDataSource(f.absolutePath); p.prepare()
            val seconds = p.duration / 1000.0
            p.setOnCompletionListener { it.release(); running = null; status = VoiceTestStatus.Played(seconds) }
            p.start()
        } catch (e: Exception) {
            p.release(); running = null; status = VoiceTestStatus.PlayFailed("The test take can’t be played.")
        }
    }

    fun transcribe() {
        val f = take ?: return
        val c = connection ?: run { status = VoiceTestStatus.TranscribeFailed("Your gateway isn’t connected."); return }
        running = "transcribing"
        scope.launch {
            val r = VoiceGateway.transcribe(c.http, f, "audio/x-m4a", profile)
            running = null
            status = r.fold({ VoiceTestStatus.Transcribed(it) }, { VoiceTestStatus.TranscribeFailed((it as? VoiceFailure)?.reason) })
        }
    }

    SettingsPage("Voice Diagnostics", onBack) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text("Record a short test and play it back. If voice misbehaves, copy the report at the end of this page.", style = HQType.subheadline, color = HQColors.label2)
                Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = ::record, enabled = running == null && !busy) { Text(if (running == "recording") "Recording…" else "Record 3 s") }
                    OutlinedButton(onClick = ::play, enabled = running == null && take != null) { Text(if (running == "playing") "Playing…" else "Play") }
                    OutlinedButton(onClick = ::transcribe, enabled = running == null && take != null && connection != null) { Text(if (running == "transcribing") "Transcribing…" else "Transcribe") }
                }
                Text(if (busy && running == null) VoiceTestStatus.Busy.text else status.text, style = HQType.footnote, color = HQColors.label2)
            }
        }
        item { SectionHeader("Right Now") }
        items(facts) { (_, page, value) -> InfoRow(page, value.replaceFirstChar { it.uppercase() }) }
        item { SectionHeader("Recent Audio Events") }
        if (events.isEmpty()) item { Text("None yet.", color = HQColors.label2, modifier = Modifier.padding(16.dp)) }
        else items(events) { e ->
            Text(VoiceEvents.line(e), style = HQType.footnote.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), color = HQColors.label,
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(horizontal = 16.dp, vertical = 3.dp))
        }
        item { SectionFooter("What was said is never kept here, and neither is your gateway’s address.") }
        item {
            TextButton(onClick = {
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                @Suppress("DEPRECATION") val build = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toString() else info.versionCode.toString()
                clip.setText(AnnotatedString(VoiceEvents.report(
                    TalkDockState.APP, info.versionName ?: "", build, Build.MODEL, "Android ${Build.VERSION.RELEASE}", System.currentTimeMillis(),
                    facts.map { it.first to it.third }, status.reportLine, VoiceEvents.recent(),
                )))
            }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text("Copy Report") }
        }
    }
}
