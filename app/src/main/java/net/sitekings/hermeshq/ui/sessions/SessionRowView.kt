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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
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

/**
 * Swipe actions (upstream `SessionsOrganizer`): toward the end, Read/Unread; toward the start, Archive (Unarchive on an
 * archived row). The row springs back; the write shows at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeRow(item: SessionItem, onToggleRead: () -> Unit, onArchive: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        when (v) {
            SwipeToDismissBoxValue.StartToEnd -> onToggleRead()
            SwipeToDismissBoxValue.EndToStart -> onArchive()
            else -> {}
        }
        false
    })
    SwipeToDismissBox(
        state = state,
        backgroundContent = {
            val toEnd = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            val (color, icon, label) = if (toEnd) Triple(UnreadBlue, if (item.unread) Icons.Rounded.MarkEmailRead else Icons.Rounded.MarkEmailUnread, if (item.unread) "Read" else "Unread")
            else Triple(Color(0xFF8E8E93), if (item.archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive, if (item.archived) "Unarchive" else "Archive")
            // Draw only the area revealed by the swipe. Wallpaper rows are transparent at rest.
            Box(Modifier.fillMaxSize().drawWithContent {
                val distance = kotlin.math.abs(state.requireOffset()).coerceIn(0f, size.width)
                if (distance > 0f) {
                    val left = toEnd == (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Ltr)
                    clipRect(left = if (left) 0f else size.width - distance, right = if (left) distance else size.width) {
                        this@drawWithContent.drawContent()
                    }
                }
            }.background(color).padding(horizontal = 24.dp), if (toEnd) Alignment.CenterStart else Alignment.CenterEnd) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(icon, null, tint = Color.White, modifier = Modifier.size(22.dp))
                    Text(label, style = HQType.caption1, color = Color.White)
                }
            }
        },
    ) { content() }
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

