package net.sitekings.hermeshq.ui.voice
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQSheet

import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap
import net.sitekings.hermeshq.voice.Dictation
import net.sitekings.hermeshq.voice.MemoController
import net.sitekings.hermeshq.voice.MemoPlayer
import net.sitekings.hermeshq.voice.MemoPolicy
import net.sitekings.hermeshq.voice.ReadAloud
import net.sitekings.hermeshq.voice.Talk
import net.sitekings.hermeshq.voice.TalkDockState
import net.sitekings.hermeshq.voice.TalkDockView
import net.sitekings.hermeshq.voice.TalkNotice
import net.sitekings.hermeshq.voice.TalkStatus
import net.sitekings.hermeshq.voice.VoiceAudio
import net.sitekings.hermeshq.voice.VoiceEvents
import net.sitekings.hermeshq.voice.VoiceGateway
import net.sitekings.hermeshq.voice.VoiceNotice
import net.sitekings.hermeshq.voice.VoiceNotices

/** Five rounded bars (the Talk circle's waveform and the bar's level visual). */
@Composable
fun LevelBars(heights: List<Float>, color: Color, modifier: Modifier, barWidth: Float = 3f) {
    Canvas(modifier) {
        val w = barWidth * density
        val gap = (size.width - heights.size * w) / (heights.size - 1).coerceAtLeast(1)
        heights.forEachIndexed { i, h ->
            val height = (h * size.height).coerceAtLeast(w)
            drawRoundRect(color, Offset(i * (w + gap), (size.height - height) / 2), Size(w, height), CornerRadius(w / 2))
        }
    }
}

/** The primary circle when the field is empty and nothing runs: Talk (3x-talk §5.1). Hold: the voice options. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TalkCircleButton(voice: ChatVoice) {
    Box {
        TalkCircle(voice.botName, onClick = { voice.talk() }, onLongClick = { voice.showOptions = true })
        VoiceOptionsMenu(voice)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TalkCircle(name: String, onClick: () -> Unit, onLongClick: () -> Unit) {
    Box(
        // The composer's Talk: a white disc with a dark waveform (owner's target, 2026-12-12), edged so it reads on light glass.
        Modifier.size(40.dp).clip(CircleShape).background(Color.White).border(0.5.dp, HQColors.glassEdge, CircleShape)
            .combinedClickable(remember { MutableInteractionSource() }, null, onClick = onClick, onLongClick = onLongClick)
            .semantics { contentDescription = "Talk with $name" },
        Alignment.Center,
    ) {
        LevelBars(listOf(6f, 11f, 16f, 11f, 6f).map { it / 18f }, Color(0xFF1C1C1E), Modifier.size(20.dp, 18.dp), 2.4f)
    }
}

/** "Voice with <name>" (§5.2). */
@Composable
fun VoiceOptionsMenu(voice: ChatVoice) {
    val chosen by voice.prefs.readRepliesChosen.collectAsState()
    val known = voice.conn?.let { VoiceGateway.knownConfig(it.http, voice.chat.profile) }
    val readsAloud = net.sitekings.hermeshq.voice.TalkDockState.readsRepliesAloud(chosen, known?.autoTTS ?: voice.prefs.gatewayAutoTTS)
    HQMenu(expanded = voice.showOptions, onDismissRequest = { voice.showOptions = false }, title = "Voice with ${voice.botName}") {
        HQMenuItem("Start Voice Conversation", Icons.Rounded.GraphicEq) { voice.showOptions = false; voice.talk() }
        HQMenuItem("Read Replies Aloud", Icons.AutoMirrored.Rounded.VolumeUp, checked = readsAloud) {
            voice.showOptions = false; voice.prefs.setReadReplies(!readsAloud)
        }
        val sttOff = known?.sttEnabled == false
        HQMenuItem("Dictate with Hermes", Icons.Rounded.Mic, enabled = !sttOff, subtitle = if (sttOff) "Speech to Text is off" else null) {
            voice.showOptions = false; voice.dictate()
        }
        HQMenuDivider()
        HQMenuItem("How Voice Works", Icons.Rounded.Info) { voice.showOptions = false; voice.introInfo = true; voice.showIntro = true }
        HQMenuItem("Voice Settings…", Icons.Rounded.Settings) { voice.showOptions = false; voice.showSettings = true }
    }
}

/** "Talk with <name>" the first time, and "How Voice Works" (§5.3). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TalkIntroSheet(voice: ChatVoice) {
    if (!voice.showIntro) return
    val sendOnRelease by voice.prefs.sendOnRelease.collectAsState()
    HQSheet(onDismissRequest = { voice.introDismissed() }) {
        TalkIntroContent(voice.botName, voice.introInfo, sendOnRelease, onStart = { voice.introStart() }, onLater = { voice.introDismissed() })
    }
}

data class IntroRow(val icon: ImageVector, val title: String, val body: String)

fun introRows(name: String, info: Boolean, sendOnRelease: Boolean): List<IntroRow> {
    val rows = arrayListOf(
        IntroRow(Icons.Rounded.GraphicEq, "Just Talk", "Pause when you’re done, and $name answers out loud."),
        IntroRow(Icons.Rounded.PanTool, "Interrupt Anytime", "Start talking or tap Interrupt to cut in."),
        IntroRow(Icons.Rounded.Forum, "It’s all in the chat", "What you say and what $name answers appear in the chat as messages."),
        IntroRow(Icons.Rounded.PhoneAndroid, "Keeps Going in the Background",
            "Lock your phone or switch apps and the conversation carries on. Ending it from the notification or closing ${TalkDockState.APP} ends it."),
    )
    if (info) {
        rows += IntroRow(Icons.Rounded.Mic, "Voice Memos", if (sendOnRelease)
            "Hold the mic and talk, then let go to send. A quick tap records hands-free; tap Send when you’re done."
        else "Hold the mic and talk; letting go stops it, so you can play it back before you send. A quick tap records hands-free.")
        rows += IntroRow(Icons.Rounded.PauseCircle, "If a Conversation Pauses",
            "A call, another app or 2 minutes of silence pauses the conversation. Tap Resume in the message field; Copy Details shows what went wrong.")
    }
    return rows
}

@Composable
fun TalkIntroContent(name: String, info: Boolean, sendOnRelease: Boolean, onStart: () -> Unit, onLater: () -> Unit) {
    Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding()
        .verticalScroll(rememberScrollState())) {
        Text(if (info) "How Voice Works" else "Talk with $name", style = HQType.title2, color = HQColors.label,
            modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp), textAlign = TextAlign.Center)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(HQColors.fill).padding(horizontal = 16.dp, vertical = 10.dp)) {
            introRows(name, info, sendOnRelease).forEach { r ->
                Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 68.dp).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(HQColors.fill3), Alignment.Center) {
                        Icon(r.icon, null, tint = HQColors.tint, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.title, style = HQType.headline, color = HQColors.label)
                        Text(r.body, style = HQType.subheadline, color = HQColors.label2)
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (info) {
            Button(onClick = onLater, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp)) { Text("Done") }
        } else {
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp),
                colors = ButtonDefaults.buttonColors(containerColor = HQColors.tint)) { Text("Start Talking") }
            TextButton(onClick = onLater, modifier = Modifier.fillMaxWidth().height(42.dp)) { Text("Not Now") }
        }
        Spacer(Modifier.height(8.dp))
    }
}

// ---- The Talk bar (§6) -------------------------------------------------------------------------------------------

/** While this chat's conversation runs, or its notice waits, the bar takes the composer's place. True when it drew. */
@Composable
fun TalkDockInPlace(voice: ChatVoice): Boolean {
    val ui by Talk.ui.collectAsState()
    val notice = ui.notice?.takeIf { it.first == voice.scope }?.second
    if (notice != null) { TalkNoticeDock(voice, notice); return true }
    if (!ui.live || ui.scope != voice.scope) return false
    TalkBar(ui)
    return true
}

@Composable
fun TalkBar(ui: Talk.Ui) {
    val view = ui.view ?: TalkDockState.view(TalkStatus.IDLE, false, false, false, net.sitekings.hermeshq.voice.TalkSilence.OK, false, ui.name)
    val controls = TalkDockState.bar(view, ui.muted)
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)) {
        TalkDockState.barNotice(view, ui.problem)?.let { line ->
            val clip = LocalClipboardManager.current
            Text(
                line, style = HQType.footnote, color = HQColors.orange, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                    .tap { clip.setText(AnnotatedString(ui.problemDetail ?: line)) },
            )
        }
        Row(
            Modifier.fillMaxWidth().height(50.dp).glass(CircleShape, 6.dp).padding(start = 4.dp, end = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TalkVisual(view.visual, ui.level, Modifier.size(20.dp, 16.dp))
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(TalkDockState.barStatus(view, ui.firstHint), style = HQType.footnote, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(TalkDockState.barDetail(ui.name, TalkDockState.formatElapsed(ui.elapsed)), style = HQType.caption2, color = HQColors.label2, maxLines = 1)
            }
            val external = TalkDockState.routeIsExternal(ui.route.kind)
            BarIcon(
                if (external) Icons.Rounded.Headphones else Icons.AutoMirrored.Rounded.VolumeUp,
                TalkDockState.routeName(ui.route.kind, ui.route.name, "Phone"),
                if (ui.speakerOn || external) HQColors.tint else HQColors.label,
            ) { if (!external) Talk.toggleSpeaker() }
            BarIcon(if (ui.muted) Icons.Rounded.MicOff else Icons.Rounded.Mic, controls.muteLabel, if (ui.muted) HQColors.red else HQColors.label) { Talk.toggleMute() }
            if (controls.showsCenter) BarIcon(
                if (controls.centerIsInterrupt) Icons.Rounded.PanTool else if (view.center == TalkDockView.Center.STOP) Icons.Rounded.Stop else Icons.Rounded.Check,
                controls.centerLabel, HQColors.label,
            ) { if (view.center == TalkDockView.Center.SEND_NOW) Talk.sendNow() else Talk.stopOrInterrupt() }
            Spacer(Modifier.width(2.dp))
            Box(
                Modifier.height(34.dp).clip(CircleShape).background(HQColors.tint).tap { Talk.end() }.padding(horizontal = 15.dp)
                    .semantics { contentDescription = "End Voice Conversation" },
                Alignment.Center,
            ) { Text("End", style = HQType.subheadline, color = Color.White) }
        }
    }
}

@Composable
private fun BarIcon(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(CircleShape).tap(onClick = onClick).semantics { contentDescription = label }, Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
    }
}

/** The level visual (§6.1): five bars weighted .55 .85 1 .85 .55; thinking breathes, muted is flat. */
@Composable
fun TalkVisual(visual: TalkDockView.Visual, level: Double, modifier: Modifier) {
    val weights = listOf(.55f, .85f, 1f, .85f, .55f)
    val color = when (visual) { TalkDockView.Visual.MUTED -> HQColors.label3; TalkDockView.Visual.WAIT -> HQColors.label2; else -> HQColors.tint }
    val l = when (visual) {
        TalkDockView.Visual.LISTEN, TalkDockView.Visual.SPEAK -> (0.25 + 0.75 * MemoPolicy.liveShape(level)).toFloat()
        TalkDockView.Visual.THINK -> 0.5f
        else -> 0.2f
    }
    LevelBars(weights.map { it * l }, color, modifier)
}

/** "Voice Paused" / "Voice Stopped" in the bar's place (§6.3). */
@Composable
fun TalkNoticeDock(voice: ChatVoice, notice: TalkNotice) {
    TalkNoticeCard(notice) { action ->
        Talk.dismissNotice()
        if (action == TalkNotice.Action.OPEN_SETTINGS) voice.openAppSettings() else voice.talk()
    }
}

@Composable
fun TalkNoticeCard(notice: TalkNotice, onAction: (TalkNotice.Action) -> Unit) {
    val clip = LocalClipboardManager.current
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)
            .glass(RoundedCornerShape(22.dp), 8.dp).padding(14.dp),
    ) {
        Text(notice.title, style = HQType.headline, color = HQColors.label)
        Text(notice.message, style = HQType.subheadline, color = HQColors.label2)
        notice.detail?.let { Text(it, style = HQType.footnote, color = HQColors.label3, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { clip.setText(AnnotatedString(VoiceEvents.copyText(TalkDockState.noticeText(notice), VoiceEvents.recent().take(12)))) }) { Text("Copy Details") }
            TextButton(onClick = { Talk.dismissNotice() }) { Text("Done") }
            Button(onClick = { onAction(notice.action) }, colors = ButtonDefaults.buttonColors(containerColor = HQColors.tint)) { Text(notice.action.title) }
        }
    }
}

/** The pill over other screens while a conversation runs elsewhere (§6.6). Tap opens its chat; End ends it. */
@Composable
fun TalkAwayPill(currentScope: String?, modifier: Modifier = Modifier, open: (storedId: String, profile: String, title: String) -> Unit) {
    val ui by Talk.ui.collectAsState()
    val showing = (ui.live || ui.notice != null) && ui.storedId != null && "${ui.profile}/${ui.storedId}" != currentScope
    if (!showing) return
    Row(
        modifier.padding(horizontal = 16.dp, vertical = 6.dp).height(44.dp).glass(CircleShape, 6.dp)
            .tap { open(ui.storedId!!, ui.profile.orEmpty(), ui.title) }.padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (ui.notice != null) HQColors.orange else Color(0xFF34C759)))
        Spacer(Modifier.width(8.dp))
        Text(ui.pillText, style = HQType.subheadline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(8.dp))
        if (ui.live) Box(
            Modifier.height(32.dp).clip(CircleShape).background(HQColors.red).tap { Talk.end() }.padding(horizontal = 12.dp)
                .semantics { contentDescription = "End Voice Conversation" },
            Alignment.Center,
        ) { Text("End", style = HQType.subheadline, fontWeight = FontWeight.SemiBold, color = Color.White) }
        else Box(Modifier.size(32.dp).clip(CircleShape).tap { Talk.dismissNotice() }.semantics { contentDescription = "Dismiss" }, Alignment.Center) {
            Icon(Icons.Rounded.Close, null, tint = HQColors.label2, modifier = Modifier.size(16.dp))
        }
    }
}

// ---- Above the composer: notices, Read Aloud, drafts, the ended caption ------------------------------------------

@Composable
fun VoiceAboveComposer(voice: ChatVoice) {
    val cards by VoiceNotices.cards.collectAsState()
    val talk by Talk.ui.collectAsState()
    val read by ReadAloud.ui.collectAsState()
    talk.endedCaptions[voice.scope]?.let { caption ->
        LaunchedEffect(caption) { kotlinx.coroutines.delay(6_000); Talk.dismissCaption(voice.scope) }
        Text(caption, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
    cards[voice.scope]?.let { notice ->
        VoiceNoticeCard(notice, onAction = { a ->
            VoiceNotices.dismiss(voice.scope)
            when (a) {
                VoiceNotice.Action.OPEN_SETTINGS -> voice.openAppSettings()
                VoiceNotice.Action.RETRY -> Unit
                VoiceNotice.Action.RETRY_TALK -> voice.talk()
                VoiceNotice.Action.VOICE_SETTINGS -> voice.showSettings = true
                VoiceNotice.Action.RETRY_DICTATION -> voice.dictate()
            }
        }, onDismiss = { VoiceNotices.dismiss(voice.scope) })
    }
    if (read.phase != ReadAloud.Phase.IDLE && read.scope == voice.scope) ReadAloudStrip(read.phase)
    read.failure?.takeIf { it.first == voice.scope }?.let { (_, reason) ->
        HQAlertDialog(
            onDismissRequest = { ReadAloud.dismissFailure() },
            title = { Text(ReadAloud.FAILURE_TITLE) }, text = { Text(reason) },
            confirmButton = { HQAlertButton(onClick = { ReadAloud.dismissFailure() }) { Text("OK") } },
        )
    }
    MemoDraftChips(voice)
    TalkIntroSheet(voice)
    if (voice.showSettings) Dialog(onDismissRequest = { voice.showSettings = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        VoiceSettingsScreen(onBack = { voice.showSettings = false })
    }
}

/** "Preparing audio" / "Reading aloud" with Stop (§7.2). */
@Composable
fun ReadAloudStrip(phase: ReadAloud.Phase) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).height(40.dp).glass(CircleShape, 3.dp).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Rounded.VolumeUp, null, tint = HQColors.tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(if (phase == ReadAloud.Phase.PREPARING) "Preparing audio" else "Reading aloud", style = HQType.subheadline, color = HQColors.label, modifier = Modifier.weight(1f))
        TextButton(onClick = { ReadAloud.stopAll() }) { Text("Stop") }
    }
}

/** "✕ ● Dictating 0:07 ▮▮▮ Done" (§8). */
@Composable
fun DictationRow(ui: Dictation.Ui) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(CircleShape).tap { Dictation.cancel() }.semantics { contentDescription = "Cancel dictation" }, Alignment.Center) {
            Icon(Icons.Rounded.Close, null, tint = HQColors.label2, modifier = Modifier.size(20.dp))
        }
        Box(Modifier.size(8.dp).clip(CircleShape).background(HQColors.red))
        Spacer(Modifier.width(8.dp))
        Text(
            when (ui.phase) { Dictation.Phase.STARTING -> "Starting…"; Dictation.Phase.TRANSCRIBING -> "Finishing…"; else -> "Dictating ${MemoPolicy.length(ui.seconds)}" },
            style = HQType.body, color = HQColors.label,
        )
        Spacer(Modifier.width(10.dp))
        LiveWave(ui.levels, Modifier.weight(1f).height(22.dp), HQColors.tint)
        Spacer(Modifier.width(8.dp))
        val enabled = ui.phase == Dictation.Phase.RECORDING
        Box(
            Modifier.height(36.dp).clip(CircleShape).background(if (enabled) HQColors.tint else HQColors.fill).tap(enabled) { Dictation.finish() }
                .padding(horizontal = 14.dp).semantics { contentDescription = "Stop Dictation" },
            Alignment.Center,
        ) { Text("Done", style = HQType.headline, color = Color.White) }
    }
}

/**
 * The app-wide voice hooks (in AppHost): HQ on or off screen (dictation, Read Aloud, memos and memo playback stop
 * when it leaves; a conversation keeps going), the screen kept awake, sign-out resets, and a chat Talk held is let go
 * once the conversation ends.
 */
@Composable
fun VoiceAppHooks(model: AppModel) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    DisposableEffect(owner) {
        VoiceAudio.init(context)
        net.sitekings.hermeshq.voice.TalkCapture.clean(context)
        VoiceAudio.screenAwakeWriter = { on -> view.keepScreenOn = on }
        Talk.onReleased = { storedId, profile -> if (model.openChatKey != "$profile/$storedId") model.leaveChat(storedId, profile) }
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> { Talk.onScreen = true; MemoController.onScreen = true }
                Lifecycle.Event.ON_STOP -> {
                    Talk.onScreen = false; MemoController.onScreen = false
                    Talk.appLeftScreen()
                    MemoController.leave(); Dictation.cancel(); ReadAloud.stopAll(); MemoPlayer.stop()
                    VoiceAudio.keepAwake.appLeftScreen()
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            VoiceAudio.screenAwakeWriter = null
            view.keepScreenOn = false
            // Signed out (not a rotation): nothing keeps recording or talking, nothing is remembered.
            if (model.phase.value !is AppModel.Phase.SignedIn) {
                Talk.reset(); MemoController.reset(); Dictation.cancel(); ReadAloud.stopAll(); MemoPlayer.stop()
                VoiceNotices.clearAll(); VoiceGateway.forgetConfig()
            }
        }
    }
}
