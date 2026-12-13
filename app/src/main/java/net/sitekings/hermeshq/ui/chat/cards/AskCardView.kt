package net.sitekings.hermeshq.ui.chat.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Schedule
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.chat.cards.AskCards
import net.sitekings.hermeshq.chat.cards.CardDelivery
import net.sitekings.hermeshq.chat.cards.DraftCards
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

/**
 * [asks] The ask card (the iPhone's App/Asks/AskCardView.swift, "Elevated Decision Card"): a bare ask leads with the
 * question in 17 pt semibold, then the bot's promise (`then`), full-width choices with the question dock's marks, an
 * optional Recommended tag and its reason, and "Something else…". An ask from somewhere else adds a header with the
 * app's tile and a trailing ↗ link, their words beside a muted quote rail (4 lines, More) and attachment chips. [asks v2]
 * A choice with a ready reply opens it under the choice, with Edit and Send. Answered, it folds to a one-line receipt;
 * left behind by the chat, to a quiet line that still opens to answer.
 */
@Composable
fun AskCardView(ask: AskCards.Ask, rowId: String) {
    val board = LocalCards.current
    val row = board?.state?.askAnswers?.get(rowId)
    val stale = row == null && board?.state?.askStale?.contains(rowId) == true
    val open = board?.isOpen(rowId) == true
    when {
        stale && !open -> {
            val flat = CardText2.flat(ask.question)
            QuietFold(
                mark = { SourceMark(ask.app, AskCards.glyph(ask), 16.dp) },
                label = buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(flat) } },
                open = false, spoken = listOf(AskCards.sourceDetail(ask), ask.question).filter { it.isNotEmpty() }.joinToString(". "),
            ) { board?.toggle(rowId) }
        }
        row != null && !open -> AskReceipt(ask, row) { board?.toggle(rowId) }
        else -> {
            if (stale) QuietFold(
                mark = { SourceMark(ask.app, AskCards.glyph(ask), 16.dp) },
                label = buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(CardText2.flat(ask.question)) } },
                open = true, spoken = ask.question,
            ) { board?.toggle(rowId) }
            AskCard(ask, rowId, row)
        }
    }
}

/** The answered card, folded: its mark, "Yes" (or what you typed), a chevron. */
@Composable
private fun AskReceipt(ask: AskCards.Ask, row: AskCards.RowAnswer, onToggle: () -> Unit) {
    val title = AskCards.receiptTitle(ask, row.answer, row.delivery)
    val brand = ask.hasExternalSource && brandColor(ask.app) != null
    CardSurface(Modifier.tap(onClick = onToggle).semantics { contentDescription = AskCards.status(ask, row.answer, row.delivery) }) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 11.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (brand) BrandTile(ask.app, 22.dp) else Icon(
                when (row.delivery) { CardDelivery.SENT -> Icons.Rounded.Check; CardDelivery.SENDING, CardDelivery.QUEUED -> Icons.Rounded.Schedule; CardDelivery.FAILED -> Icons.Rounded.ErrorOutline },
                null, tint = if (row.delivery == CardDelivery.FAILED) HQColors.label3 else HQColors.label2, modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(if (brand && row.delivery == CardDelivery.SENT) "✓  $title" else title, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold),
                color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.ExpandMore, null, tint = HQColors.label3, modifier = Modifier.size(18.dp))
        }
        // Under it: the reply that went, or the question and where it came from.
        val sent = (row.answer as? AskCards.Answer.Sent)?.reply?.takeIf { it.isNotEmpty() }
        val suffix = listOf(ask.app, ask.from).filter { it.isNotEmpty() }.joinToString(" · ")
        val preview = sent ?: if (suffix.isEmpty()) CardText2.flat(ask.question) else CardText2.flat(ask.question) + " · " + suffix
        Text(preview, style = HQType.footnote, color = HQColors.label2, maxLines = if (sent != null) 2 else 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 46.dp, end = 14.dp, bottom = 11.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AskCard(ask: AskCards.Ask, rowId: String, row: AskCards.RowAnswer?) {
    val board = LocalCards.current
    val answered = row != null
    val active = board?.activeStrip?.invoke() == rowId
    CardSurface {
        // 1. The header, only for an ask from somewhere else.
        if (ask.hasExternalSource) {
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (brandColor(ask.app) != null) { BrandTile(ask.app, 24.dp); Spacer(Modifier.width(9.dp)) }
                var lead = ask.app
                val rest = listOf(ask.from, ask.place, ask.`when`).filter { it.isNotEmpty() }.toMutableList()
                if (lead.isEmpty() && rest.isNotEmpty()) lead = rest.removeAt(0)
                if (lead.isEmpty()) lead = ask.link?.title ?: ""
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = HQColors.label)) { append(lead) }
                    if (rest.isNotEmpty()) withStyle(SpanStyle(color = HQColors.label2)) { append(" · " + rest.joinToString(" · ")) }
                }, style = HQType.footnote, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                when {
                    answered -> Box(Modifier.size(44.dp).clip(CircleShape).tap { board?.toggle(rowId) }, Alignment.Center) {
                        Icon(Icons.Rounded.ExpandLess, null, tint = HQColors.label3, modifier = Modifier.size(18.dp))
                    }
                    ask.link != null -> Box(Modifier.size(44.dp).clip(CircleShape).tap { board?.open?.invoke(ask.link.url) }
                        .semantics { contentDescription = ask.link.title; role = Role.Button }, Alignment.Center) {
                        Icon(Icons.Rounded.NorthEast, null, tint = HQColors.tintText, modifier = Modifier.size(17.dp))
                    }
                }
            }
            CardDivider()
        } else if (answered) {
            Box(Modifier.fillMaxWidth(), Alignment.TopEnd) {
                Box(Modifier.size(40.dp).clip(CircleShape).tap { board?.toggle(rowId) }, Alignment.Center) {
                    Icon(Icons.Rounded.ExpandLess, null, tint = HQColors.label3, modifier = Modifier.size(16.dp))
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = if (ask.hasExternalSource || !answered) 14.dp else 0.dp)) {
            // 2. Their words, beside a muted rail, 4 lines until More.
            if (ask.quote.isNotEmpty()) {
                val key = CardBoard.quoteKey(rowId)
                val quoteOpen = board?.isOpen(key) == true
                var cut by remember(ask.quote) { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                    Box(Modifier.width(2.dp).heightIn(min = 18.dp).clip(CircleShape).background(HQColors.label3).align(Alignment.CenterVertically))
                    Text(ask.quote, style = HQType.subheadline, color = HQColors.label2, maxLines = if (quoteOpen) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (!quoteOpen) cut = it.hasVisualOverflow }, modifier = Modifier.padding(start = 10.dp))
                }
                if (cut || quoteOpen) TintWord(if (quoteOpen) "Show less" else "More", Modifier.padding(start = 8.dp)) { board?.toggle(key) }
            }
            // Attachments: borderless chips.
            if (ask.attachments.isNotEmpty()) FlowRow(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ask.attachments.forEach { a ->
                    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(HQColors.fill3).padding(horizontal = 10.dp, vertical = 6.dp)
                        .semantics { contentDescription = listOf("Attachment", a.name, a.note).filter { it.isNotEmpty() }.joinToString(", ") }, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.AttachFile, null, tint = HQColors.label2, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Column {
                            Text(a.name, style = HQType.footnote.copy(fontWeight = FontWeight.Medium), color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
                            if (a.note.isNotEmpty()) Text(a.note, style = HQType.caption1, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
                        }
                    }
                }
            }
            if (ask.quote.isNotEmpty() || ask.attachments.isNotEmpty()) Spacer(Modifier.size(10.dp))
            // 3. The question, then what the bot does next.
            Text(ask.question, style = HQType.headline, color = HQColors.label)
            if (ask.then.isNotEmpty()) Text(ask.then, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.size(12.dp))
        }
        if (row != null) {
            // Answered and opened: the answer, and the reply that went.
            CardDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(AskCards.status(ask, row.answer, row.delivery), style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = HQColors.label2)
                (row.answer as? AskCards.Answer.Sent)?.reply?.takeIf { it.isNotEmpty() }?.let { sent ->
                    val key = CardBoard.replyKey(rowId)
                    val all = board?.isOpen(key) == true
                    var cut by remember(sent) { mutableStateOf(false) }
                    ReplyPaper(ask.replyTo?.let(AskCards::replyHeading), sent, if (all) Int.MAX_VALUE else 3) { cut = it }
                    if (cut || all) TintWord(if (all) "Show Less" else "Show All") { board?.toggle(key) }
                }
            }
            return@CardSurface
        }
        // 4. The choices, full width, each a row of its own.
        ask.choices.forEachIndexed { i, choice ->
            CardDivider()
            val hasReply = AskCards.reply(ask, i) != null
            val picked = board?.picked?.get(rowId) == i && hasReply
            Column(Modifier.fillMaxWidth().then(if (picked) Modifier.background(HQColors.tint.copy(alpha = 0.07f)) else Modifier)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).tap(enabled = board != null) { chooseAsk(board, ask, rowId, i) }
                        .semantics {
                            role = Role.Button
                            contentDescription = listOfNotNull(AskCards.choiceTitle(choice), if (ask.recommended == i) "Recommended" else null).joinToString(", ")
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(if (picked) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked, null,
                        tint = if (picked) HQColors.tint else HQColors.label3, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(AskCards.choiceTitle(choice), style = HQType.body, color = HQColors.tintText, modifier = Modifier.weight(1f, fill = false))
                            if (ask.recommended == i) {
                                Spacer(Modifier.width(8.dp))
                                Text("Recommended", style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tintText,
                                    modifier = Modifier.clip(CircleShape).background(HQColors.tint.copy(alpha = 0.12f)).padding(horizontal = 7.dp, vertical = 2.dp))
                            }
                        }
                        if (ask.recommended == i && ask.why.isNotEmpty()) Text(ask.why, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(top = 2.dp))
                    }
                }
                if (picked) ReadyReply(ask, rowId, i)
            }
        }
        // 5. "Something else…": your own words, in the strip over the field.
        CardDivider()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).tap(enabled = board != null) { askOther(board, ask, rowId) }
                .semantics { role = Role.Button; contentDescription = "Something else…" }.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Edit, null, tint = if (active) HQColors.tint else HQColors.label2, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text("Something else…", style = HQType.body, color = HQColors.label2)
        }
    }
}

/** [asks v2] The picked choice's ready reply, under it: where it goes, the words (14 lines until Show All), Edit and Send. */
@Composable
private fun ReadyReply(ask: AskCards.Ask, rowId: String, index: Int) {
    val board = LocalCards.current ?: return
    val own = AskCards.reply(ask, index) ?: return
    val reply = board.askEdits[CardBoard.editKey(rowId, index)] ?: own
    val edited = reply != own
    val key = CardBoard.replyKey(rowId)
    val all = board.isOpen(key)
    var cut by remember(reply) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(start = 48.dp, end = 16.dp, bottom = 12.dp)) {
        ReplyPaper(ask.replyTo?.let(AskCards::replyHeading)?.let { if (edited) "$it · Edited" else it }, reply, if (all) Int.MAX_VALUE else DraftCards.CLAMP_LINES) { cut = it }
        if (cut || all) TintWord(if (all) "Show Less" else "Show All") { board.toggle(key) }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            WordPill("Edit", tinted = false) { editAskReply(board, ask, rowId, index, reply) }
            SendPill("Send") {
                if (board.state.askAnswers[rowId] != null) return@SendPill
                AskCards.sendMessage(ask, index, reply)?.let { board.closeStrip(rowId); board.send(it) }
            }
        }
    }
}

@Composable
private fun ReplyPaper(heading: String?, words: String, maxLines: Int, onCut: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        heading?.let { Text(it, style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.padding(bottom = 4.dp)) }
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.width(2.dp).heightIn(min = 18.dp).clip(CircleShape).background(HQColors.tint).align(Alignment.CenterVertically))
            Text(words, style = HQType.subheadline, color = HQColors.label, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (maxLines != Int.MAX_VALUE) onCut(it.hasVisualOverflow) }, modifier = Modifier.padding(start = 10.dp))
        }
    }
}

/** The filled Send capsule a draft and a ready reply end on. */
@Composable
internal fun SendPill(title: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 34.dp).clip(CircleShape).background(if (enabled) HQColors.tint else HQColors.fill).tap(enabled = enabled, onClick = onClick)
            .border(0.dp, HQColors.tint, CircleShape).padding(horizontal = 16.dp, vertical = 7.dp),
        Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = androidx.compose.ui.graphics.Color.White)
            Spacer(Modifier.width(4.dp))
            Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(14.dp))
        }
    }
}

// ---- What a tap does (the iPhone's ChatViewController+Asks.swift) ----

private fun chooseAsk(board: CardBoard?, ask: AskCards.Ask, rowId: String, index: Int) {
    board ?: return
    if (board.state.askAnswers[rowId] != null) return
    board.closeStrip(rowId)
    // [asks v2] A choice with a ready reply opens it under the choice (nothing is sent yet); a second tap closes it.
    if (AskCards.reply(ask, index) != null) {
        board.picked = if (board.picked[rowId] == index) board.picked - rowId else board.picked + (rowId to index)
        return
    }
    AskCards.choiceMessage(ask, index)?.let(board.send)
}

private fun askOther(board: CardBoard?, ask: AskCards.Ask, rowId: String) {
    board ?: return
    if (board.state.askAnswers[rowId] != null) return
    if (board.activeStrip() == rowId) return
    board.picked = board.picked - rowId
    val q = if (net.sitekings.hermeshq.chat.cards.CardText.count(ask.question) > 60)
        net.sitekings.hermeshq.chat.cards.CardText.trimSpaces(net.sitekings.hermeshq.chat.cards.CardText.prefix(ask.question, 59)) + "…" else ask.question
    board.openStrip(CardStrip(rowId, "Answering: $q", saves = false, initial = "") { words ->
        if (board.state.askAnswers[rowId] == null) board.send(AskCards.otherMessage(ask, words))
    })
}

private fun editAskReply(board: CardBoard, ask: AskCards.Ask, rowId: String, index: Int, reply: String) {
    if (board.activeStrip() == rowId) return
    board.openStrip(CardStrip(rowId, "Editing Reply", saves = true, initial = reply) { words ->
        val key = CardBoard.editKey(rowId, index)
        val trimmed = net.sitekings.hermeshq.chat.cards.CardText.trim(words)
        board.askEdits = if (trimmed.isEmpty() || trimmed == AskCards.reply(ask, index)) board.askEdits - key else board.askEdits + (key to trimmed)
    })
}

/** Small word helpers for the cards. */
internal object CardText2 {
    /** Lines run together into one. */
    fun flat(text: String): String = net.sitekings.hermeshq.chat.cards.CardText.lines(text)
        .map(net.sitekings.hermeshq.chat.cards.CardText::trimSpaces).filter { it.isNotEmpty() }.joinToString(" ")
}
