package net.sitekings.hermeshq.ui.sessions

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.MarkEmailUnread
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntOffset
import net.sitekings.hermeshq.actions.SessionMenuItem
import kotlin.math.roundToInt
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.model.RosterRules
import net.sitekings.hermeshq.sessions.SessionItem
import net.sitekings.hermeshq.sessions.SessionProjectState
import net.sitekings.hermeshq.sessions.SessionProjects
import net.sitekings.hermeshq.sessions.SessionRowDetail
import net.sitekings.hermeshq.sessions.SessionRowWords
import net.sitekings.hermeshq.sessions.SessionStatus
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.WorkingArc
import net.sitekings.hermeshq.ui.workingArc
import androidx.compose.runtime.collectAsState
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.combinedTap
import net.sitekings.hermeshq.ui.kit.tap

/** The blue of an unread dot and the New capsule (iOS systemBlue). */
internal val UnreadBlue = Color(0xFF0A84FF)

/**
 * One Sessions row as iOS draws it (upstream SessionRowViews.swift `freshBody`, measured on the owner's 3x screenshot,
 * 2026-12-12): a 12 dp status rail left of the face (a spinning ring while the chat works, else the blue unread dot, the
 * orange diamond when it needs you), a 21 dp face, the title (17, medium while new) and the time (13, secondary) on the first line, and a
 * 13 pt second line: "Working…" / the step, or the chat's newest message, then " · Project · Bot" in the tertiary ink.
 */
@Composable
internal fun SessionRowLine(
    item: SessionItem,
    head: Head,
    botName: String?,
    projectName: String?,
    detail: Set<SessionRowDetail>,
    faces: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    /** [pr-status] A coding chat's pull request: its mark and number by the time, its verdict at the second line's end. */
    pr: net.sitekings.hermeshq.sessions.PrStatus? = null,
    /** [coding-pr-review] The mark opens the chat's PR card (instead of the chat). */
    onPr: (() -> Unit)? = null,
    // Keep the swipe actions covered even when the row sits on an inset panel.
    rowColor: Color = MaterialTheme.colorScheme.background,
) {
    // [density] Compact: a shorter first line, a smaller face and title, less padding (upstream `Density.ios`).
    val context = androidx.compose.ui.platform.LocalContext.current
    val compact = androidx.compose.runtime.remember(context) { net.sitekings.hermeshq.settings.AppearancePrefs.get(context) }
        .density.collectAsState().value == net.sitekings.hermeshq.settings.ListDensity.COMPACT
    val rowLine = if (compact) RowLineCompact else RowLine
    val time = if (SessionRowDetail.TIME in detail) RosterRules.listTime(((item.lastActive ?: item.startedAt ?: 0.0) * 1000).toLong()) else ""
    val trailing = SessionRowWords.trailing(item, detail, time)
    val needs = item.status == SessionStatus.NEEDS_INPUT
    val working = !needs && (item.isRunning || item.status == SessionStatus.WORKING)
    val unread = !needs && item.unread
    // A running chat names its step ("Running grep…", "2 background tasks…") instead of "Working…", as upstream's rows do.
    val status = when {
        needs -> SessionRowWords.statusWords(item.status)
        working -> item.step?.let(net.sitekings.hermeshq.sessions.LiveStepLine::line) ?: "Working…"
        else -> null
    }
    val pending = item.pending
    // The newest message once read (SessionStore+Latest), else the gateway's preview; a chat with no title of its own
    // already shows its preview as the title.
    val newest = item.row?.latest ?: item.preview
    val preview = if (SessionRowDetail.PREVIEW in detail && item.title.isNotBlank()) RosterRules.rowPreview(newest).takeIf { it.isNotEmpty() } else null
    val tail = listOfNotNull(projectName, botName).joinToString(" · ").takeIf { it.isNotEmpty() }
    val spoken = buildString {
        append(net.sitekings.hermeshq.sessions.SessionListPipeline.displayTitle(item))
        if (item.unread) append(", unread")
        status?.let { append(", $it") }
        if (item.pinned) append(", pinned")
        if (item.archived) append(", archived")
        pr?.takeIf { it.drawsMark }?.let { append(", pull request ${it.label}") }
        net.sitekings.hermeshq.sessions.PrVerdict.of(pr)?.let { append(", ${it.spoken}") }
    }
    val verdict = net.sitekings.hermeshq.sessions.PrVerdict.of(pr)
    Row(
        Modifier.fillMaxWidth().background(rowColor)
            .workingArc(working, RoundedCornerShape(WorkingArc.ROW_CORNER), WorkingArc.ROW_INSET_H, 2.dp).combinedTap(onClick, onLongClick)
            .heightIn(min = if (compact) 36.dp else 48.dp)
            .padding(start = 4.dp, end = 22.dp, top = if (compact) 6.dp else 10.dp, bottom = if (compact) 6.dp else 10.dp).semantics { contentDescription = spoken },
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.width(12.dp).height(rowLine), Alignment.Center) {
            when {
                needs -> Box(Modifier.size(6.5.dp).rotate(45f).background(HQColors.orange))
                working -> WorkingRing(10.5.dp)
                unread -> Box(Modifier.size(7.dp).clip(CircleShape).background(UnreadBlue))
            }
        }
        if (faces) {
            Spacer(Modifier.width(4.5.dp))
            Box(Modifier.height(rowLine), Alignment.Center) {
                HeadView(head, if (compact) RowFaceCompact else RowFace, working = item.isRunning, profile = item.profile)
            }
            Spacer(Modifier.width(12.5.dp))
        } else Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.heightIn(min = rowLine), verticalAlignment = Alignment.CenterVertically) {
                if (item.pinned) Icon(Icons.Rounded.PushPin, null, tint = HQColors.label3, modifier = Modifier.size(14.dp).padding(end = 2.dp))
                Text(
                    net.sitekings.hermeshq.sessions.SessionListPipeline.displayTitle(item),
                    style = (if (compact) HQType.callout else HQType.body).let { if (needs || unread) it.copy(fontWeight = FontWeight.Medium) else it }, color = HQColors.label,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                pr?.takeIf { it.drawsMark }?.let {
                    PrPill(it, Modifier.padding(start = 8.dp).let { m ->
                        if (onPr == null) m else m.clip(RoundedCornerShape(6.dp)).tap(onClick = onPr).padding(horizontal = 2.dp, vertical = 4.dp)
                            .semantics { contentDescription = "Show Pull Request, ${it.summary}" }.testTag("sessions.row.pr")
                    })
                }
                trailing?.let { Text(it, style = HQType.footnote, color = HQColors.label2, maxLines = 1, modifier = Modifier.padding(start = 10.dp)) }
            }
            val lead: Pair<String, Color>? = when {
                status != null -> status to (if (needs) HQColors.orange else HQColors.label2)
                pending != null -> (pending.prefix + " " + pending.text) to (if (pending.failed) HQColors.red else HQColors.orange)
                preview != null -> preview to HQColors.label2
                detail.isEmpty() && item.metadata.isNotEmpty() -> item.metadata to HQColors.label2
                else -> null
            }
            val line = buildAnnotatedString {
                lead?.let { (words, ink) -> withStyle(SpanStyle(color = ink, fontWeight = if (needs) FontWeight.Medium else null)) { append(words) } }
                tail?.let { withStyle(SpanStyle(color = HQColors.label3)) { append(if (lead != null) " · $it" else it) } }
            }
            if (verdict != null) Row(Modifier.padding(bottom = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                // The verdict is never cut: the line's words give way to it.
                Text(line, style = HQType.footnote, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(6.dp))
                PrVerdictView(verdict)
            } else if (line.isNotEmpty()) Text(line, style = HQType.footnote, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 1.dp))
        }
    }
}

/** [pr-pill] A pull request as its state's mark and "#44" in the state's colour, no capsule (upstream `SessionPRPill`). */
@Composable
internal fun PrPill(status: net.sitekings.hermeshq.sessions.PrStatus, modifier: Modifier = Modifier) {
    val tint = prColor(status.state)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        PrGlyph(status.state, 12.dp, tint)
        // Only a real number is written; the mark alone says the state.
        status.number?.let {
            Spacer(Modifier.width(4.dp))
            Text("#$it", style = HQType.caption2.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), color = tint, maxLines = 1, softWrap = false)
        }
    }
}

/** The first line's height: the status rail and the face sit centred on it (upstream `line`, 24 pt). */
private val RowLine = 24.dp
/** The face on a Sessions row (21 pt on the owner's iPhone screenshot, 62 px at 3x). */
internal val RowFace = 21.dp
/** [density] Compact's first line and face (upstream `Density.ios(24, 20)`, `Density.ios(26, 20)` less the same 5 pt). */
private val RowLineCompact = 20.dp
internal val RowFaceCompact = 17.dp

/** A spinning ring: a chat at work (the "◌ Work" capsule's mark). */
@Composable
internal fun WorkingRing(size: Dp, modifier: Modifier = Modifier, color: Color = HQColors.label2) {
    val angle = if (net.sitekings.hermeshq.ui.sessions.StillRings.current) 0f else rememberInfiniteTransition(label = "ring")
        .animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart), label = "angle").value
    Canvas(modifier.size(size).rotate(angle)) {
        val stroke = this.size.minDimension * 0.16f
        drawArc(color.copy(alpha = 0.25f), 0f, 360f, false, style = Stroke(stroke))
        drawArc(color, -90f, 270f, false, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

/** Screenshots draw still rings (an endless animation never lets a test's clock go idle). */
val StillRings = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Reveal actions beside the moving row. A swipe alone never mutates a chat. */
@Composable
internal fun SwipeRow(
    unread: Boolean, pinned: Boolean, archived: Boolean, title: String,
    onMore: () -> Unit, onAction: (SessionMenuItem) -> Unit, content: @Composable () -> Unit,
) {
    var confirm by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth().clipToBounds()) {
        val cell = minOf(72.dp, maxWidth / 3)
        val unit = with(LocalDensity.current) { cell.toPx() }
        var drag by remember(unit) { mutableFloatStateOf(0f) }
        fun perform(action: SessionMenuItem) {
            drag = 0f
            if (action == SessionMenuItem.DELETE) confirm = true else onAction(action)
        }
        Box(Modifier.fillMaxWidth().draggable(
            state = rememberDraggableState { drag = (drag + it).coerceIn(-3 * unit, 2 * unit) },
            orientation = Orientation.Horizontal,
            reverseDirection = LocalLayoutDirection.current == LayoutDirection.Rtl,
            onDragStopped = {
                drag = when {
                    drag >= unit -> 2 * unit
                    drag <= -1.5f * unit -> -3 * unit
                    else -> 0f
                }
            },
        )) {
            if (drag > 0) Row(Modifier.align(Alignment.CenterStart).offset { IntOffset((drag - 2 * unit).roundToInt(), 0) }) {
                SwipeButton(cell, if (unread) "Read" else "Unread", if (unread) Icons.Rounded.MarkEmailRead else Icons.Rounded.MarkEmailUnread, Color(0xFF7466CD)) { perform(SessionMenuItem.UNREAD) }
                SwipeButton(cell, if (pinned) "Unpin" else "Pin", Icons.Rounded.PushPin, Color(0xFFCC6700)) { perform(SessionMenuItem.PIN) }
            }
            if (drag < 0) Row(Modifier.align(Alignment.CenterEnd).offset { IntOffset((drag + 3 * unit).roundToInt(), 0) }) {
                SwipeButton(cell, "More", Icons.Rounded.MoreHoriz, Color(0xFF60616B)) { drag = 0f; onMore() }
                SwipeButton(cell, "Delete", Icons.Rounded.Delete, Color(0xFFD52F38)) { perform(SessionMenuItem.DELETE) }
                SwipeButton(cell, if (archived) "Unarchive" else "Archive", if (archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive, Color(0xFF524EC2)) { perform(SessionMenuItem.ARCHIVE) }
            }
            Box(Modifier.offset { IntOffset(drag.roundToInt(), 0) }) { content() }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Delete Chat?") },
        text = { Text(title) }, dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = { confirm = false; onAction(SessionMenuItem.DELETE) }) { Text("Delete", color = HQColors.red) } })
}

@Composable
private fun SwipeButton(width: Dp, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, onClick: () -> Unit) {
    Column(Modifier.width(width).padding(horizontal = 2.dp).clip(CircleShape).background(color).tap(onClick = onClick)
        .heightIn(min = 52.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
        Text(label, style = HQType.caption2, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The Other Apps row: chats from messaging platforms and background runs, opened on their own page. */
@Composable
internal fun OtherAppsLine(count: Int, platforms: String, waiting: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tap(onClick = onClick).padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(HQColors.fill3), Alignment.Center) {
            Icon(Icons.Rounded.Forum, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Other Apps", style = HQType.body, color = HQColors.label)
            Text(platforms, style = HQType.subheadline, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (waiting) Box(Modifier.padding(end = 6.dp).size(8.dp).clip(CircleShape).background(HQColors.orange))
        Text("$count", style = HQType.subheadline, color = HQColors.label2)
        Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(20.dp))
    }
}

/**
 * "Today 9 ⌄": a group's name (15, medium, secondary), its count (13, tertiary) and a small chevron (down while open,
 * right while closed); the Working section's name follows a spinning ring (upstream SessionRowViews.swift captions).
 */
@Composable
internal fun GroupHeader(title: String, count: Int?, open: Boolean?, action: String? = null, onAction: (() -> Unit)? = null, working: Boolean = false, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().let { if (onClick != null) it.tap(onClick = onClick) else it }
            .padding(start = 20.dp, end = 22.dp, top = 20.dp, bottom = 4.dp).heightIn(min = 24.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Start,
    ) {
        if (working) { WorkingRing(10.5.dp); Spacer(Modifier.width(9.dp)) }
        Text(title, style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = HQColors.label2)
        count?.let { Spacer(Modifier.width(8.dp)); Text("$it", style = HQType.footnote, color = HQColors.label3) }
        if (open != null) {
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Rounded.KeyboardArrowDown, null, tint = HQColors.label3, modifier = Modifier.size(16.dp).rotate(if (open) 0f else -90f))
        }
        Spacer(Modifier.weight(1f))
        if (action != null && onAction != null) Text(action, style = HQType.subheadline, color = HQColors.tintText, modifier = Modifier.tap(onClick = onAction))
    }
}

/** Home's or a project's name; a folder with no project named after its last part, never the whole path. */
internal fun projectLabel(key: String, labels: Map<String, String>): String =
    if (key == SessionProjects.homeKey) SessionProjects.homeLabel
    else labels[key] ?: key.trimEnd('/').substringAfterLast('/').ifEmpty { key }

