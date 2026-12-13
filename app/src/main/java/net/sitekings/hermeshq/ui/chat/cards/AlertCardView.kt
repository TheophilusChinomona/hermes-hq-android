package net.sitekings.hermeshq.ui.chat.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.ArrowCircleUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.chat.cards.CardDelivery
import net.sitekings.hermeshq.chat.cards.MessageAlertCards
import net.sitekings.hermeshq.chat.cards.MessageAlertCards.ActionKind
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * [alerts] The quiet alert card (the iPhone's App/Alerts/MessageAlertCardView.swift): one flat surface, and inside only
 * text. The source line (the app's tile, the sender, workspace and place, the badge as a word coloured only for a
 * critical, warning or positive alert, the time at the trailing edge); the bot's own note; the sender's subject and
 * words beside a thin quote rail (4 lines until More); one grey line of facts, files and reactions; what you sent from
 * it; and one line of word pills: Reply / Respond / Investigate, Thread, More, and Open / Join at the trailing edge.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlertCardView(alert: MessageAlertCards.Alert, rowId: String, sent: Double?) {
    val board = LocalCards.current
    val a = sent?.let { alert.copy(`when` = shownWhen(alert.`when`, it, System.currentTimeMillis() / 1000.0)) } ?: alert
    val reply = board?.state?.alertReplies?.get(rowId)
    val bodyKey = CardBoard.bodyKey(rowId)
    val open = board?.isOpen(bodyKey) == true
    var cut by remember(a) { mutableStateOf(false) }
    val clamp = if (open) Int.MAX_VALUE else 4
    CardSurface {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            // 1. The source line.
            val lead = a.from.ifEmpty { a.app.ifEmpty { "Notification" } }
            val details = ArrayList<String>()
            val tile = brandColor(a.app) != null
            if (a.from.isNotEmpty() && !tile && a.app.isNotEmpty()) details += a.app
            MessageAlertCards.headerDetail(a).takeIf { it.isNotEmpty() }?.let { details += it.split(" · ") }
            val said = (listOf(a.app, lead) + details).map { it.lowercase() }
            val showBadge = a.badge.isNotEmpty() && a.badge.lowercase() !in said
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (tile) { BrandTile(a.app, 20.dp); Spacer(Modifier.width(8.dp)) }
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = HQColors.label)) { append(lead) }
                    details.forEach { withStyle(SpanStyle(color = HQColors.label2, fontSize = HQType.footnote.fontSize)) { append(" · $it") } }
                    if (showBadge) {
                        withStyle(SpanStyle(color = HQColors.label2, fontSize = HQType.footnote.fontSize)) { append(" · ") }
                        withStyle(SpanStyle(color = badgeColor(a.severity), fontSize = HQType.footnote.fontSize,
                            fontWeight = if (a.severity == MessageAlertCards.Severity.NORMAL) FontWeight.Normal else FontWeight.SemiBold)) { append(a.badge) }
                    }
                }, style = HQType.subheadline, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (a.`when`.isNotEmpty()) Text(a.`when`, style = HQType.footnote, color = HQColors.label2, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
            }
            // 2. The bot's own note, then 3. the sender's subject and words beside the rail.
            if (a.body.isNotEmpty()) {
                if (a.note.isNotEmpty()) Text(a.note, style = HQType.subheadline, color = HQColors.label, maxLines = clamp, overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!open && it.hasVisualOverflow) cut = true }, modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.fillMaxWidth().padding(top = 8.dp).height(IntrinsicSize.Min)) {
                    Box(Modifier.padding(vertical = 2.dp).width(2.dp).fillMaxHeight().clip(CircleShape).background(railColor(a.severity)))
                    Column(Modifier.padding(start = 12.dp).weight(1f)) {
                        if (a.title.isNotEmpty()) Text(a.title, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label,
                            maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                            onTextLayout = { if (!open && it.hasVisualOverflow) cut = true }, modifier = Modifier.padding(bottom = 3.dp))
                        Text(a.body, style = HQType.subheadline, color = HQColors.label, maxLines = clamp, overflow = TextOverflow.Ellipsis,
                            onTextLayout = { if (!open && it.hasVisualOverflow) cut = true })
                    }
                }
            } else {
                // Only the bot's words, nothing quoted: plain lines, no rail.
                if (a.title.isNotEmpty()) Text(a.title, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label,
                    maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!open && it.hasVisualOverflow) cut = true }, modifier = Modifier.padding(top = 8.dp))
                if (a.note.isNotEmpty()) Text(a.note, style = HQType.subheadline, color = HQColors.label, maxLines = clamp, overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!open && it.hasVisualOverflow) cut = true }, modifier = Modifier.padding(top = if (a.title.isEmpty()) 8.dp else 3.dp))
            }
            // 4. One grey line: facts, files, reactions.
            val foot = footLine(a)
            if (foot.isNotEmpty()) Text(foot, style = HQType.footnote, color = HQColors.label2, maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!open && it.hasVisualOverflow) cut = true }, modifier = Modifier.padding(top = 8.dp))
            // 5. What you sent from it.
            reply?.let { r ->
                val (icon, leadWords) = when (r.delivery) {
                    CardDelivery.SENT -> Icons.Rounded.ArrowCircleUp to a.action.receiptLead
                    CardDelivery.SENDING -> Icons.Rounded.Schedule to a.action.sendingLead
                    CardDelivery.QUEUED -> Icons.Rounded.Schedule to a.action.queuedLead
                    CardDelivery.FAILED -> Icons.Rounded.ErrorOutline to "Delivery unconfirmed"
                }
                Row(Modifier.padding(top = 8.dp).semantics { contentDescription = if (r.text.isEmpty()) leadWords else "$leadWords: ${r.text}" }, verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, tint = HQColors.label2, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(leadWords) }
                        if (r.text.isNotEmpty()) append(" · " + r.text.replace(Regex("\\s+"), " "))
                    }, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // 6. The action pills.
            val showReply = a.action != ActionKind.None && a.action.buttonTitle.isNotEmpty()
            val link = a.link
            val threadTitle = when { a.thread.isEmpty() -> ""; a.thread.size == 1 -> "Earlier"; else -> "Thread · ${a.thread.size}" }
            val moreTitle = if (cut || open) (if (open) "Less" else "More") else ""
            if (showReply || link != null || threadTitle.isNotEmpty() || moreTitle.isNotEmpty()) {
                FlowRow(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (showReply) WordPill(a.action.buttonTitle, tinted = reply == null, enabled = board != null,
                        leading = if (a.action == ActionKind.Reply || a.action == ActionKind.Respond) Icons.AutoMirrored.Rounded.Reply else Icons.Rounded.AutoAwesome) {
                        alertAct(board, a, rowId)
                    }
                    if (threadTitle.isNotEmpty()) WordPill(threadTitle, tinted = false) {
                        val all = a.thread + if (a.body.isNotEmpty()) listOf(net.sitekings.hermeshq.chat.cards.DraftCards.Message(a.from.ifEmpty { a.app }, a.`when`,
                            if (a.title.isEmpty()) a.body else "${a.title}\n${a.body}")) else emptyList()
                        board?.thread = (if (all.size == 1) "Earlier Message" else "Thread") to all
                    }
                    if (moreTitle.isNotEmpty()) WordPill(moreTitle, tinted = false) { board?.toggle(bodyKey) }
                    if (link != null) {
                        Spacer(Modifier.weight(1f))
                        WordPill(link.title, tinted = a.isMeetingLink, leading = if (a.isMeetingLink) Icons.Rounded.Videocam else null,
                            trailing = if (a.isMeetingLink) null else Icons.Rounded.NorthEast) { board?.open?.invoke(link.url) }
                    }
                }
            }
        }
    }
}

@Composable
private fun badgeColor(s: MessageAlertCards.Severity): Color = when (s) {
    MessageAlertCards.Severity.NORMAL -> HQColors.label2
    MessageAlertCards.Severity.CRITICAL -> HQColors.red
    MessageAlertCards.Severity.WARNING -> HQColors.orange
    MessageAlertCards.Severity.POSITIVE -> if (LocalHQDark.current) Color(0xFF30D158) else Color(0xFF248A3D)
}

@Composable
private fun railColor(s: MessageAlertCards.Severity): Color =
    if (s == MessageAlertCards.Severity.NORMAL) HQColors.label3 else badgeColor(s)

/** The grey line: facts, one file (or "3 files"), reactions. */
fun footLine(a: MessageAlertCards.Alert): String {
    val parts = a.meta.map { if (it.label.isEmpty()) it.value else "${it.label} ${it.value}" }.toMutableList()
    if (a.attachments.size == 1) a.attachments[0].let { f -> parts += if (f.note.isEmpty()) f.name else "${f.name} (${f.note})" }
    else if (a.attachments.size > 1) parts += "${a.attachments.size} files"
    if (a.reactions.isNotEmpty()) parts += a.reactions.joinToString("  ") { it.label }
    return parts.joinToString(" · ")
}

private val RELATIVE_WHEN = Regex("""(\bago\b|just now|\bin \d+\s*(m|min|mins|minutes|h|hr|hours?)\b|starts in)""", RegexOption.IGNORE_CASE)

/**
 * A relative `when` ("5m ago", "in 10 min") is stale once the message is over an hour old, so the card shows the
 * message's own time instead: "Tue 9:14 AM" within the week, "Nov 18, 9:14 AM" before it. A clock time stays.
 */
fun shownWhen(`when`: String, sent: Double, now: Double, zone: ZoneId = ZoneId.systemDefault()): String {
    if (now - sent <= 3600 || !RELATIVE_WHEN.containsMatchIn(`when`)) return `when`
    val pattern = if (now - sent > 6 * 86_400) "MMM d, h:mm a" else "EEE h:mm a"
    return DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).withZone(zone).format(Instant.ofEpochMilli((sent * 1000).toLong()))
}

// ---- What a tap does (the iPhone's ChatViewController+Alerts.swift) ----

private fun alertAct(board: CardBoard?, a: MessageAlertCards.Alert, rowId: String) {
    board ?: return
    if (a.action == ActionKind.None) return
    val replied = board.state.alertReplies[rowId] != null
    // Investigate and Follow Up need no words: the first tap is the ask, so it goes at once (a second tap opens the
    // strip, so a stray double tap never asks twice). Reply and a bot-named action keep the strip.
    if ((a.action == ActionKind.Investigate || a.action == ActionKind.FollowUp) && !replied) {
        board.send(MessageAlertCards.replyMessage(a, ""))
        return
    }
    if (board.activeStrip() == rowId) return
    val dest = a.replyDestination
    val appSuffix = if (dest.lowercase().contains(a.app.lowercase()) || a.app.isEmpty()) "" else " · ${a.app}"
    val lead = a.action.bannerLead.ifEmpty { "Replying to" }
    board.openStrip(CardStrip(rowId, "$lead $dest$appSuffix", saves = false, initial = a.suggestedReply) { words ->
        board.send(MessageAlertCards.replyMessage(a, words))
    })
}
