package net.sitekings.hermeshq.ui.chat.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.RemoveCircleOutline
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.chat.cards.DraftCards
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

/** Where a draft card stands (the iPhone's `DraftCardRow.State`). */
enum class DraftState { WAITING, SENT, SKIPPED, SUPERSEDED, STALE }

/**
 * [drafts] The draft card (the iPhone's PromptRows draft layouts):
 * - waiting: one clean surface, the app's tile and "Slack draft", the letter's lines (To, Cc, From, Subject), the newest
 *   message it answers (two lines, then a button for all of it), the words beside a tint bar (14 lines until Show All),
 *   and Don't Send · Edit · Send at the trailing edge;
 * - sent: a compact receipt ("Approved to send to #finance · Slack") that opens to the words that went;
 * - revised, unsent or left: a quiet one-line fold; a revised one opens read-only, an unsent one opens as the live card.
 */
@Composable
fun DraftCardView(draft: DraftCards.Draft, rowId: String) {
    val board = LocalCards.current
    val answer = board?.state?.draftAnswers?.get(rowId)
    val state = when {
        answer is DraftCards.Answer.Send -> DraftState.SENT
        answer == DraftCards.Answer.Skip -> DraftState.SKIPPED
        board?.state?.draftSuperseded?.contains(rowId) == true -> DraftState.SUPERSEDED
        board?.state?.draftStale?.contains(rowId) == true -> DraftState.STALE
        else -> DraftState.WAITING
    }
    val sendable = state == DraftState.WAITING || state == DraftState.STALE || state == DraftState.SKIPPED
    val sentBody = (answer as? DraftCards.Answer.Send)?.body
    val body = sentBody ?: (if (sendable) board?.draftEdits?.get(draft.id) else null) ?: draft.body
    val edited = body != draft.body
    val open = board?.isOpen(rowId) == true
    when (state) {
        DraftState.SENT -> DraftReceipt(draft, body, edited, open) { board?.toggle(rowId) }
        DraftState.WAITING -> DraftWaiting(draft, rowId, body, edited, state)
        DraftState.SUPERSEDED, DraftState.SKIPPED, DraftState.STALE -> {
            DraftFold(draft, state, open) { board?.toggle(rowId) }
            if (open) {
                if (state == DraftState.SUPERSEDED) DraftReadOnly(draft, body) else DraftWaiting(draft, rowId, body, edited, state)
            }
        }
    }
}

private fun status(state: DraftState, edited: Boolean): String? = when (state) {
    DraftState.WAITING, DraftState.STALE -> null
    DraftState.SENT -> if (edited) "Approved to send, with your edits" else "Approved to send"
    DraftState.SKIPPED -> "Not sent"
    DraftState.SUPERSEDED -> "Revised below"
}

/** The quiet line: "Slack draft to #finance · Revised below". */
@Composable
private fun DraftFold(d: DraftCards.Draft, state: DraftState, open: Boolean, onToggle: () -> Unit) {
    val st = status(state, false)
    val label = buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(DraftCards.heading(d)) }
        append((if (d.to.isNotEmpty()) " to ${d.to}" else "") + (st?.let { " · $it" } ?: ""))
    }
    val spoken = listOfNotNull(DraftCards.heading(d), d.to.takeIf { it.isNotEmpty() }?.let { "To: $it" }, st, if (state == DraftState.STALE) "Not sent" else null).joinToString(". ")
    QuietFold(
        mark = {
            if (state == DraftState.SKIPPED) Icon(Icons.Rounded.RemoveCircleOutline, null, tint = HQColors.label2, modifier = Modifier.size(16.dp))
            else Icon(glyphIcon(DraftCards.glyph(d)), null, tint = HQColors.label2, modifier = Modifier.size(16.dp))
        },
        label = label, open = open, spoken = spoken, onToggle = onToggle,
    )
}

/** A revised draft, opened: its lines and words, read-only and quiet. */
@Composable
private fun DraftReadOnly(d: DraftCards.Draft, body: String) {
    CardSurface {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            val fields = DraftCards.fields(d)
            if (fields.isNotEmpty()) Text(fields.joinToString("  ·  ") { "${it.label}: ${it.value}" }, style = HQType.footnote, color = HQColors.label2,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 8.dp))
            Bar(HQColors.label3) { Text(body, style = HQType.subheadline, color = HQColors.label2) }
        }
    }
}

/** The approved draft, folded to two lines; opened, the words that went. */
@Composable
private fun DraftReceipt(d: DraftCards.Draft, body: String, edited: Boolean, open: Boolean, onToggle: () -> Unit) {
    val lead = if (d.to.isNotEmpty()) (if (edited) "Approved to send (edited) · ${d.to}" else "Approved to send to ${d.to}") else status(DraftState.SENT, edited)!!
    CardSurface(Modifier.tap(onClick = onToggle).semantics {
        contentDescription = (listOf(DraftCards.heading(d)) + DraftCards.fields(d).map { "${it.label}: ${it.value}" } + listOf(status(DraftState.SENT, edited)!!)).joinToString(". ")
    }) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 11.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CheckCircle, null, tint = HQColors.tint, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = HQColors.label)) { append(lead) }
                withStyle(SpanStyle(color = HQColors.label2)) { append("  ·  " + DraftCards.name(d)) }
            }, style = HQType.subheadline, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = HQColors.label3, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
            if (open) {
                DraftCards.fields(d).filter { it.label != "To" }.takeIf { it.isNotEmpty() }?.let { extra ->
                    Text(extra.joinToString("  ·  ") { "${it.label}: ${it.value}" }, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 9.dp, bottom = 6.dp))
                }
            }
            Bar(HQColors.label3) {
                Text(body, style = HQType.subheadline, color = HQColors.label2, maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The live card: header, the letter's lines, the conversation it answers, the words and Don't Send · Edit · Send. */
@Composable
private fun DraftWaiting(d: DraftCards.Draft, rowId: String, body: String, edited: Boolean, state: DraftState) {
    val board = LocalCards.current
    val reopened = state != DraftState.WAITING
    val editing = board?.activeStrip?.invoke() == rowId
    val all = board?.isOpen(CardBoard.bodyKey(rowId)) == true || reopened
    val fields = DraftCards.fields(d)
    val title = DraftCards.heading(d) + (if (edited) " · Edited" else "") + (status(state, edited)?.let { " · $it" } ?: "")
    CardSurface {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 14.dp)) {
            // The header: the app's tile and "Slack draft"; a lone recipient joins it on one line.
            Row(verticalAlignment = Alignment.CenterVertically) {
                SourceMark(DraftCards.name(d), DraftCards.glyph(d), 26.dp)
                Spacer(Modifier.width(9.dp))
                val single = fields.size == 1 && fields[0].label == "To"
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = HQColors.label)) { append(title) }
                    if (single) {
                        withStyle(SpanStyle(color = HQColors.label2)) { append("  ·  To ") }
                        withStyle(SpanStyle(fontWeight = FontWeight.Medium, color = HQColors.label)) { append(DraftCards.shownPeople(fields[0].value)) }
                    }
                }, style = HQType.subheadline, modifier = Modifier.weight(1f))
                if (reopened) Box(Modifier.size(36.dp).clip(CircleShape).tap { board?.toggle(rowId) }, Alignment.Center) {
                    Icon(Icons.Rounded.ExpandLess, null, tint = HQColors.label3, modifier = Modifier.size(18.dp))
                }
            }
            if (!(fields.size == 1 && fields[0].label == "To") && fields.isNotEmpty()) {
                Column(Modifier.padding(top = 10.dp)) {
                    fields.forEach { f ->
                        Row(Modifier.padding(bottom = 4.dp)) {
                            Text(f.label, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.widthIn(min = 64.dp))
                            Text(if (f.people) DraftCards.shownPeople(f.value) else f.value, style = HQType.subheadline.copy(fontWeight = if (f.strong) FontWeight.SemiBold else FontWeight.Normal),
                                color = HQColors.label, maxLines = if (f.people) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            // The conversation it answers: its newest message, two lines beside a bar, then a button for all of it.
            d.thread.lastOrNull()?.let { last ->
                var cut by remember(last) { mutableStateOf(false) }
                val (preview, whole) = remember(last) { DraftCards.threadPreview(last.text) }
                Bar(HQColors.label3) {
                    Column {
                        val head = listOf(last.from, last.`when`).filter { it.isNotEmpty() }
                        if (head.isNotEmpty()) Text(buildAnnotatedString {
                            if (last.from.isNotEmpty()) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = HQColors.label)) { append(last.from) }
                            if (last.`when`.isNotEmpty()) withStyle(SpanStyle(color = HQColors.label2)) { append((if (last.from.isEmpty()) "" else "  ") + last.`when`) }
                        }, style = HQType.footnote)
                        Text(preview, style = HQType.subheadline, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            onTextLayout = { cut = it.hasVisualOverflow })
                    }
                }
                if (cut || !whole || d.thread.size > 1) TintWord(DraftCards.threadTitle(d), Modifier.padding(top = 4.dp)) {
                    board?.thread = (if (d.thread.size == 1) "Whole Message" else "Conversation") to d.thread
                }
                Spacer(Modifier.height(10.dp))
            }
            // The words, beside the tint bar; 14 lines until Show All.
            var cut by remember(body) { mutableStateOf(false) }
            Bar(HQColors.tint, inset = 13.dp) {
                Text(body, style = HQType.body, color = HQColors.label, maxLines = if (all) Int.MAX_VALUE else DraftCards.CLAMP_LINES, overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!all) cut = it.hasVisualOverflow })
            }
            if (cut || (all && !reopened && board?.isOpen(CardBoard.bodyKey(rowId)) == true)) {
                TintWord(if (all) "Show Less" else "Show All", Modifier.padding(start = 9.dp, top = 2.dp)) { board?.toggle(CardBoard.bodyKey(rowId)) }
            } else if (reopened) TintWord("Show Less", Modifier.padding(start = 9.dp, top = 2.dp)) { board?.toggle(rowId) }
            Spacer(Modifier.height(12.dp))
        }
        CardDivider()
        // Don't Send · Edit · Send, at the trailing edge.
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            val live = board != null && !editing
            Text("Don’t Send", style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = if (live) HQColors.label2 else HQColors.label3,
                modifier = Modifier.clip(CircleShape).tap(enabled = live) { skipDraft(board, d, rowId, state) }.padding(horizontal = 12.dp, vertical = 8.dp))
            WordPill("Edit", tinted = true, enabled = board != null) { editDraft(board, d, rowId, body) }
            SendPill("Send", enabled = live) { sendDraft(board, d, rowId, body, state) }
        }
    }
}

/** Words beside a thin rounded bar. */
@Composable
private fun Bar(color: androidx.compose.ui.graphics.Color, inset: androidx.compose.ui.unit.Dp = 11.dp, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.padding(vertical = 2.dp).width(2.5.dp).fillMaxHeight().clip(CircleShape).background(color))
        Box(Modifier.padding(start = inset).weight(1f)) { content() }
    }
}

// ---- What a tap does (the iPhone's ChatViewController+Drafts.swift) ----

private fun sendDraft(board: CardBoard?, d: DraftCards.Draft, rowId: String, body: String, state: DraftState) {
    board ?: return
    // A Send after a Don't Send wins (the newest answer counts); a second Send does nothing.
    val answered = board.state.draftAnswers[rowId]
    if (answered != null && answered != DraftCards.Answer.Skip) return
    board.send(DraftCards.sendMessage(d, body))
    if (state != DraftState.WAITING) board.collapse(rowId)
}

private fun skipDraft(board: CardBoard?, d: DraftCards.Draft, rowId: String, state: DraftState) {
    board ?: return
    if (board.state.draftAnswers[rowId] != null) { if (state != DraftState.WAITING) board.collapse(rowId); return }
    board.send(DraftCards.skipMessage(d))
    if (state != DraftState.WAITING) board.collapse(rowId)
}

private fun editDraft(board: CardBoard?, d: DraftCards.Draft, rowId: String, body: String) {
    board ?: return
    if (board.activeStrip() == rowId) return
    board.openStrip(CardStrip(rowId, "Editing Draft", saves = true, initial = body) { words ->
        val trimmed = net.sitekings.hermeshq.chat.cards.CardText.trim(words)
        board.draftEdits = if (trimmed.isEmpty() || trimmed == d.body) board.draftEdits - d.id else board.draftEdits + (d.id to trimmed)
    })
}
