package net.sitekings.hermeshq.ui.voice
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.kit.BubbleShape
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap
import net.sitekings.hermeshq.voice.MemoBubbleWords
import net.sitekings.hermeshq.voice.MemoController
import net.sitekings.hermeshq.voice.MemoGesture
import net.sitekings.hermeshq.voice.MemoInput
import net.sitekings.hermeshq.voice.MemoPhase
import net.sitekings.hermeshq.voice.MemoPlayer
import net.sitekings.hermeshq.voice.MemoPolicy
import net.sitekings.hermeshq.voice.MemoTip
import net.sitekings.hermeshq.voice.VoiceMemo
import net.sitekings.hermeshq.voice.VoiceNotice
import java.io.File

private val RecordRed @Composable get() = HQColors.red

/** The composer's mic (1x-voice §3.1): hold to record; release before 1 s locks, slide left cancels, up locks. */
@Composable
fun MemoMicButton(voice: ChatVoice) {
    val ui by MemoController.ui.collectAsState()
    val version by MemoController.draftsVersion.collectAsState()
    val drafts = remember(version, voice.scope) { voice.files?.drafts(voice.scope).orEmpty() }
    if (drafts.isNotEmpty() && ui.gesture.phase == MemoPhase.IDLE) return
    val density = LocalDensity.current
    val width = LocalConfiguration.current.screenWidthDp - 24.0
    val haptics = LocalHapticFeedback.current
    var size by remember { mutableStateOf(0) }
    val mine = ui.scope == voice.scope
    val holding = mine && ui.gesture.phase == MemoPhase.HOLDING
    LaunchedEffect(ui.gesture.phase, ui.gesture.cancelArmed) {
        if (mine && (ui.gesture.phase == MemoPhase.HOLDING || ui.gesture.phase == MemoPhase.LOCKED || ui.gesture.cancelArmed)) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    MemoController.askMic = voice.askMicForMemo
    Box(
        Modifier.padding(end = 6.dp).size(40.dp).onSizeChanged { size = it.width }
            .then(if (holding) Modifier else Modifier.glass(CircleShape, 2.dp))
            .semantics {
                contentDescription = "Record Voice Memo"
                role = Role.Button
                if (ui.gesture.phase == MemoPhase.IDLE && voice.conn != null) onClick(label = "Start recording") {
                    val target = voice.target
                    if (target == null || MemoController.isBusy()) false else {
                        MemoController.input(MemoInput.A11yOpen(now()), from = target)
                        true
                    }
                }
            }
            .pointerInput(voice) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val target = voice.target ?: return@awaitEachGesture
                    MemoController.input(MemoInput.Down(now(), width), from = target)
                    var ended = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.changedToUp()) { MemoController.input(MemoInput.Up(now())); ended = true; break }
                            val d = change.position - down.position
                            MemoController.input(MemoInput.Move(with(density) { d.x.toDp().value.toDouble() }, with(density) { d.y.toDp().value.toDouble() }))
                            change.consume()
                        }
                    } finally {
                        if (!ended) MemoController.input(MemoInput.PointerCancel)
                    }
                }
            },
        Alignment.Center,
    ) {
        if (!holding) Icon(Icons.Rounded.Mic, null, tint = HQColors.label, modifier = Modifier.size(22.dp))
        if (holding) HoldingCircle(ui.level, ui.gesture.cancelArmed, ui.gesture.lockNear, ui.gesture.dy)
    }
    MemoTipPopup(voice, ui.tip)
}

private fun now() = android.os.SystemClock.elapsedRealtime().toDouble()

/** The big red circle under the finger, its glow following the voice, and the lock capsule above (§3.5.1). */
@Composable
internal fun HoldingCircle(level: Double, cancelArmed: Boolean, lockNear: Boolean, dy: Double) {
    val shape = MemoPolicy.liveShape(level).toFloat()
    val red = RecordRed
    Popup(alignment = Alignment.Center, properties = PopupProperties(focusable = false, clippingEnabled = false)) {
        Box(Modifier.size(180.dp, 340.dp), Alignment.Center) {
            // Lock capsule: 36×80, 72 dp above.
            val lift = (dy.coerceIn(MemoGesture.LOCK_DY, 0.0) / 3).dp
            Column(
                Modifier.offset(y = (-110).dp + lift).size(36.dp, 80.dp).glass(RoundedCornerShape(18.dp), 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.Lock, null, tint = if (lockNear) HQColors.tint else HQColors.label2, modifier = Modifier.size(18.dp))
                Icon(Icons.Rounded.KeyboardArrowUp, null, tint = HQColors.label3, modifier = Modifier.size(18.dp))
            }
            Canvas(Modifier.size(150.dp)) {
                val r = 32.dp.toPx()
                drawCircle(red.copy(alpha = 0.18f), radius = r + 24.dp.toPx() * shape, center = center)
                drawCircle(red.copy(alpha = 0.10f), radius = r + 40.dp.toPx() * shape, center = center)
                drawCircle(if (cancelArmed) Color.Gray else red, radius = r, center = center)
            }
            Icon(Icons.Rounded.Mic, "Recording", tint = Color.White, modifier = Modifier.size(30.dp))
        }
    }
}

/** While a memo is held: the field shows the red dot, the time and "Slide to cancel" (§3.5.1). */
@Composable
fun MemoHoldingCover(voice: ChatVoice, modifier: Modifier) {
    val ui by MemoController.ui.collectAsState()
    if (ui.scope != voice.scope || ui.gesture.phase != MemoPhase.HOLDING) return
    HoldingCover(ui, modifier)
}

@Composable
internal fun HoldingCover(ui: MemoController.Ui, modifier: Modifier) {
    val pulse by rememberInfiniteTransition(label = "dot").animateFloat(1f, 0.3f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "dot")
    Row(modifier.background(HQColors.glass), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(RecordRed.copy(alpha = pulse)))
        Spacer(Modifier.width(8.dp))
        Text(MemoPolicy.length(ui.gesture.seconds), style = HQType.body, color = HQColors.label)
        Spacer(Modifier.weight(1f))
        Text(
            if (ui.gesture.cancelArmed) "Release to Cancel" else "‹ Slide to cancel",
            style = HQType.subheadline, color = if (ui.gesture.cancelArmed) RecordRed else HQColors.label2,
            modifier = Modifier.offset(x = (ui.gesture.dx.coerceIn(-120.0, 0.0) / 2).dp),
        )
        Spacer(Modifier.width(12.dp))
    }
}

/**
 * A locked or reviewed memo, or a dictation, takes the whole composer (§3.5.2, §3.5.3; 3x-talk §8). True when it drew.
 */
@Composable
fun VoiceTakesComposer(voice: ChatVoice): Boolean {
    val ui by MemoController.ui.collectAsState()
    val dictation by net.sitekings.hermeshq.voice.Dictation.ui.collectAsState()
    if (dictation.phase != net.sitekings.hermeshq.voice.Dictation.Phase.IDLE && dictation.scope == voice.scope) {
        dictation.words?.let { LiveWordsView(it) }
        DictationRow(dictation)
        return true
    }
    if (ui.scope != voice.scope) return false
    // [live words] Recording, the row opens on Listening…; once it stops, only words keep it.
    // In review, nothing listens any more: a tap lets the words be fixed (what's typed is what the memo carries).
    ui.words?.let {
        if (ui.gesture.phase == MemoPhase.LOCKED || !it.isEmpty) {
            LiveWordsView(it, onEdited = if (ui.gesture.phase == MemoPhase.REVIEW) MemoController::reviseWords else null)
        }
    }
    when (ui.gesture.phase) {
        MemoPhase.LOCKED -> LockedRow(ui)
        MemoPhase.REVIEW -> ReviewRow(ui)
        MemoPhase.ENDING -> if (ui.gesture.ending == net.sitekings.hermeshq.voice.MemoEndAction.REVIEW || ui.review != null) ReviewRow(ui) else return false
        else -> return false
    }
    ui.confirmDelete?.let { (seconds, recording) -> DeleteConfirm(seconds, recording) }
    return true
}

@Composable
private fun RoundControl(description: String, fill: Color, content: @Composable () -> Unit, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(CircleShape).background(fill).tap(onClick = onClick).semantics { contentDescription = description }, Alignment.Center) { content() }
}

@Composable
private fun SendCircle(onClick: () -> Unit) {
    RoundControl("Send", HQColors.tint, { Icon(Icons.Rounded.ArrowUpward, null, tint = Color.White, modifier = Modifier.size(22.dp)) }, onClick)
}

@Composable
internal fun LockedRow(ui: MemoController.Ui) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundControl("Delete", Color.Transparent, { Icon(Icons.Rounded.Delete, null, tint = RecordRed) }) { MemoController.input(MemoInput.Delete) }
        Row(
            Modifier.weight(1f).height(40.dp).padding(horizontal = 6.dp).clip(CircleShape).background(HQColors.fill3).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val pulse by rememberInfiniteTransition(label = "dot").animateFloat(1f, 0.3f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "dot")
            Box(Modifier.size(8.dp).clip(CircleShape).background(RecordRed.copy(alpha = pulse)))
            Spacer(Modifier.width(8.dp))
            LiveWave(ui.levels, Modifier.weight(1f).height(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(MemoPolicy.length(ui.gesture.seconds), style = HQType.subheadline, color = HQColors.label)
        }
        RoundControl("Stop Recording", HQColors.fill3, { Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(RecordRed)) }) {
            MemoController.input(MemoInput.Stop)
        }
        Spacer(Modifier.width(6.dp))
        SendCircle { MemoController.input(MemoInput.Send) }
    }
}

@Composable
private fun ReviewRow(ui: MemoController.Ui) {
    val player by MemoPlayer.state.collectAsState()
    val file = ui.review
    val playing = file != null && player.path == file.absolutePath && player.playing
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundControl("Delete", Color.Transparent, { Icon(Icons.Rounded.Delete, null, tint = RecordRed) }) { MemoController.input(MemoInput.Delete) }
        Row(
            Modifier.weight(1f).height(40.dp).padding(horizontal = 6.dp).clip(CircleShape).background(HQColors.fill3).padding(start = 4.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(HQColors.tint).tap { file?.let { MemoPlayer.toggleLocal(it) } }
                .semantics { contentDescription = if (playing) "Pause" else "Play" }, Alignment.Center) {
                Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(8.dp))
            val progress = if (playing && player.duration > 0) (player.position / player.duration).toFloat() else 0f
            Bars(MemoPolicy.barHeights(ui.reviewPeaks, 40), progress, HQColors.tint, HQColors.label3, Modifier.weight(1f).height(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(MemoPolicy.total(ui.gesture.seconds), style = HQType.subheadline, color = HQColors.label)
        }
        SendCircle { MemoController.input(MemoInput.Send) }
    }
}

@Composable
private fun DeleteConfirm(seconds: Double, recording: Boolean) {
    HQAlertDialog(
        onDismissRequest = { MemoController.answerDelete(false) },
        title = { Text("Delete this ${MemoPolicy.total(seconds)} voice memo?") },
        confirmButton = { HQAlertButton(onClick = { MemoController.answerDelete(true) }) { Text("Delete", color = RecordRed) } },
        dismissButton = { HQAlertButton(onClick = { MemoController.answerDelete(false) }) { Text(if (recording) "Keep Recording" else "Keep") } },
    )
}

/** The live waveform: the newest levels, right-aligned, shaped so the room's hush stays still. */
@Composable
fun LiveWave(levels: List<Double>, modifier: Modifier, color: Color = RecordRed) {
    Canvas(modifier) {
        val bar = 3.dp.toPx(); val gap = 2.dp.toPx()
        val count = ((size.width + gap) / (bar + gap)).toInt().coerceAtLeast(1)
        val shown = levels.takeLast(count)
        val start = size.width - shown.size * (bar + gap) + gap
        shown.forEachIndexed { i, l ->
            val h = (3.dp.toPx() + MemoPolicy.liveShape(l).toFloat() * (size.height - 3.dp.toPx()))
            drawRoundRect(color, Offset(start + i * (bar + gap), (size.height - h) / 2), Size(bar, h), CornerRadius(bar / 2))
        }
    }
}

/** Bars of a memo's shape: heights 0…1, played part in [played], the rest in [rest]. */
@Composable
fun Bars(heights: List<Double>, progress: Float, played: Color, rest: Color, modifier: Modifier) {
    Canvas(modifier) {
        if (heights.isEmpty()) return@Canvas
        val gap = 2.dp.toPx()
        val bar = ((size.width + gap) / heights.size - gap).coerceAtLeast(1f)
        heights.forEachIndexed { i, h ->
            val height = 3.dp.toPx() + h.toFloat() * (size.height - 3.dp.toPx())
            val x = i * (bar + gap)
            val color = if (progress > 0 && (i + 0.5f) / heights.size <= progress) played else rest
            drawRoundRect(color, Offset(x, (size.height - height) / 2), Size(bar, height), CornerRadius(bar / 2))
        }
    }
}

@Composable
private fun MemoTipPopup(voice: ChatVoice, tip: MemoTip?) {
    if (tip == null || tip == MemoTip.TALK) return
    LaunchedEffect(tip) { kotlinx.coroutines.delay(4_000); MemoController.tipShown() }
    val (title, body) = when (tip) {
        MemoTip.NOW_HOLD -> "Now Hold to Record" to "Hold the mic while you talk. Let go to send."
        else -> "Hold to Record" to "Hold the mic while you talk, or tap Send when you’re done."
    }
    Popup(alignment = Alignment.TopEnd, offset = IntOffset(0, -260), onDismissRequest = { MemoController.tipShown() }) {
        Column(Modifier.widthIn(max = 260.dp).glass(RoundedCornerShape(14.dp)).padding(12.dp)) {
            Text(title, style = HQType.headline, color = HQColors.label)
            Text(body, style = HQType.subheadline, color = HQColors.label2)
        }
    }
}

// ---- Above the composer: the notice card and the draft chips ---------------------------------------------------

/** A voice notice card (1x-voice §3.7): title, message, an action, Copy, and ✕. */
@Composable
fun VoiceNoticeCard(notice: VoiceNotice, onAction: (VoiceNotice.Action) -> Unit, onDismiss: () -> Unit) {
    val clip = LocalClipboardManager.current
    val accent = when (notice.tone) { VoiceNotice.Tone.ERROR -> HQColors.red; VoiceNotice.Tone.WARNING -> HQColors.orange; VoiceNotice.Tone.INFO -> HQColors.tint }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).glass(RoundedCornerShape(16.dp), 4.dp).padding(12.dp)
            .semantics { contentDescription = notice.title },
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape).background(accent))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(notice.title, style = HQType.headline, color = HQColors.label)
                Text(notice.message, style = HQType.subheadline, color = HQColors.label2)
            }
            Box(Modifier.size(28.dp).clip(CircleShape).tap(onClick = onDismiss).semantics { contentDescription = "Dismiss" }, Alignment.Center) {
                Icon(Icons.Rounded.Close, null, tint = HQColors.label2, modifier = Modifier.size(16.dp))
            }
        }
        if (notice.action != null || notice.copies) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            if (notice.copies) TextButton(onClick = {
                clip.setText(AnnotatedString(net.sitekings.hermeshq.voice.VoiceEvents.copyText(listOfNotNull(notice.title, notice.message, notice.detail).joinToString("\n"), net.sitekings.hermeshq.voice.VoiceEvents.recent().take(8))))
            }) { Text("Copy Details") }
            notice.action?.let { a -> TextButton(onClick = { onAction(a) }) { Text(notice.actionTitle.orEmpty(), fontWeight = FontWeight.SemiBold) } }
        }
    }
}

/** A memo waiting in the composer: "Voice Memo 0:20", play, Send, Remove (§3.6). */
@Composable
fun MemoDraftChips(voice: ChatVoice) {
    val version by MemoController.draftsVersion.collectAsState()
    val files = voice.files ?: return
    val drafts = remember(version, voice.scope) { files.drafts(voice.scope) }
    val player by MemoPlayer.state.collectAsState()
    drafts.forEach { d ->
        val playing = player.path == d.path && player.playing
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp).glass(CircleShape, 3.dp).padding(start = 4.dp, end = 6.dp).height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(HQColors.tint).tap { MemoPlayer.toggleLocal(File(d.path)) }
                .semantics { contentDescription = if (playing) "Pause" else "Play" }, Alignment.Center) {
                Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text("Voice Memo ${MemoPolicy.total(d.seconds)}", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
            TextButton(onClick = { voice.target?.let { MemoController.removeDraft(it, d.path) } }) { Text("Remove", color = HQColors.red) }
            TextButton(onClick = { voice.target?.let { MemoController.send(it, File(d.path), d.seconds, consumeTyped = true) } }) { Text("Send", fontWeight = FontWeight.SemiBold) }
        }
    }
}

// ---- The memo bubble (§5) ----------------------------------------------------------------------------------------

/** Draws [text] as a memo bubble when it is one (and its typed words under it). True when it drew. */
@Composable
fun MemoBubbleIfMemo(text: String, mine: Boolean, m: ChatMessage): Boolean {
    val memo = remember(text) { VoiceMemo.parse(text) } ?: return false
    MemoBubble(memo, mine, pending = m.pending || m.id.startsWith("user-"), failed = m.unconfirmed || m.error != null)
    return true
}

@Composable
fun MemoBubble(memo: VoiceMemo, mine: Boolean, pending: Boolean, failed: Boolean, known: net.sitekings.hermeshq.voice.MemoFiles.Shape? = null) {
    val colors = LocalChatColors.current
    val voice = LocalChatVoice.current
    val fg = if (mine) colors.onUserBubble else colors.onBotBubble
    val bg = if (mine) colors.userBubble else colors.botBubble
    val screen = LocalConfiguration.current.screenWidthDp
    val width = maxOf(minOf(236f, screen * 0.62f), 0f).dp
    val player by MemoPlayer.state.collectAsState()
    val speed by (voice?.prefs?.memoSpeed ?: remember { kotlinx.coroutines.flow.MutableStateFlow(1f) }).collectAsState()
    var shape by remember(memo.path) { mutableStateOf(known ?: voice?.files?.shape(memo.path)) }
    LaunchedEffect(memo.path) {
        if (shape == null && voice != null) shape = voice.files?.loadShape(memo.path, voice.conn?.http, voice.chat.profile)
    }
    val current = player.path == memo.path
    val playing = current && player.playing
    val loadFailed = memo.path in player.failed
    val words = MemoBubbleWords.make(memo, pending, failed)
    var expanded by remember { mutableStateOf(false) }
    val play: (Double?) -> Unit = { at ->
        voice?.let { v -> v.files?.let { f -> MemoPlayer.toggle(memo.path, f, v.conn?.http, v.chat.profile, speed, at) } }
    }
    Column(
        Modifier.padding(vertical = 2.dp).clip(BubbleShape(mine)).background(bg)
            .padding(start = if (mine) 6.dp else 12.dp, end = if (mine) 12.dp else 6.dp, top = 6.dp, bottom = 8.dp)
            .widthIn(min = width, max = width + 24.dp),
    ) {
        Row(
            Modifier.width(width).clip(RoundedCornerShape(14.dp)).background(fg.copy(alpha = 0.15f)).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(fg).tap { play(null) }
                    .semantics { contentDescription = if (playing) "Pause ${memo.title}" else "Play ${memo.title}" },
                Alignment.Center,
            ) {
                if (current && player.loading) net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(18.dp), color = bg, strokeWidth = 2.dp)
                else Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = bg, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                var waveWidth by remember { mutableStateOf(0) }
                val density = LocalDensity.current
                val count = MemoPolicy.barCount(with(density) { waveWidth.toDp().value.toDouble() })
                val progress = if (current && player.duration > 0) (player.position / player.duration).toFloat() else 0f
                Bars(
                    MemoPolicy.barHeights(shape?.peaks.orEmpty(), count), progress, fg, fg.copy(alpha = 0.45f),
                    Modifier.fillMaxWidth().height(24.dp).onSizeChanged { waveWidth = it.width }
                        .pointerInput(memo.path) { detectTapGestures { o -> play((o.x / size.width).toDouble()) } }
                        .pointerInput(memo.path) {
                            detectHorizontalDragGestures { change, _ -> if (current) MemoPlayer.seek((change.position.x / size.width).toDouble()) }
                        },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val seconds = if (current && player.position > 0) maxOf(0.0, player.duration - player.position) else (shape?.seconds ?: player.duration.takeIf { current } ?: 0.0)
                    Text(
                        if (loadFailed) "Couldn’t load audio" else if (current && player.position > 0) MemoPolicy.length(seconds) else MemoPolicy.total(seconds),
                        style = HQType.caption1, color = fg.copy(alpha = 0.8f),
                    )
                    Spacer(Modifier.weight(1f))
                    if (loadFailed) Text("Retry", style = HQType.caption1, fontWeight = FontWeight.SemiBold, color = fg, modifier = Modifier.tap { play(null) })
                    else if (current) Text(
                        speedLabel(speed), style = HQType.caption2, color = fg,
                        modifier = Modifier.clip(CircleShape).background(fg.copy(alpha = 0.18f)).tap {
                            val next = voice?.prefs?.cycleMemoSpeed() ?: 1f
                            MemoPlayer.setSpeed(next)
                        }.padding(horizontal = 6.dp, vertical = 1.dp).semantics { contentDescription = "Playback speed ${speedLabel(speed)}" },
                    )
                }
            }
        }
        var clamped by remember(words.text) { mutableStateOf(false) }
        Text(
            words.text, style = if (words is MemoBubbleWords.Words.Said) HQType.subheadline else HQType.footnote,
            color = if (words is MemoBubbleWords.Words.Said) fg else fg.copy(alpha = 0.7f),
            maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) clamped = it.hasVisualOverflow },
            modifier = Modifier.width(width).padding(start = 4.dp, top = 6.dp),
        )
        if (words is MemoBubbleWords.Words.Said && (clamped || expanded)) {
            Text(if (expanded) "Less" else "More", style = HQType.footnote, fontWeight = FontWeight.SemiBold, color = fg,
                modifier = Modifier.padding(start = 4.dp).tap { expanded = !expanded })
        }
        if (memo.rest.isNotEmpty()) Text(memo.rest, style = HQType.body, color = fg, modifier = Modifier.width(width).padding(start = 4.dp, top = 6.dp))
    }
}

private fun speedLabel(speed: Float) = when (speed) { 1.5f -> "1.5×"; 2f -> "2×"; else -> "1×" }
