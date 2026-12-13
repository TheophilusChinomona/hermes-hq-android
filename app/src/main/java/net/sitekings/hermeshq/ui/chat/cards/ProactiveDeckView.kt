package net.sitekings.hermeshq.ui.chat.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import net.sitekings.hermeshq.chat.cards.ProactiveDeckCards
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

/**
 * [proactive-deck] A `proactive_task_deck` call's deck (the iPhone's ProactiveDeckView): the top card of the tasks you
 * haven't handled, where it came from and "1 of 3", its title and pitch, and Hide and Start trailing (as a draft's
 * Don't Send and Send). Start sends the task as your message (queued behind a running reply); Hide drops it here and
 * tells the plugin, with "Hidden · Fewer like this" (and Undo when it can be taken back) for a few seconds. Once every
 * card is handled, or a newer deck came, one quiet line says what happened.
 */
@Composable
fun ProactiveDeckView(deck: ProactiveDeckCards.Deck, rowId: String) {
    val board = LocalCards.current
    val row = ProactiveDeckCards.Row.of(deck, rowId, board?.deck ?: ProactiveDeckCards.RowsInput())
    val undo = row.undoId != null
    val top = row.pendingTasks.firstOrNull()
    if (top == null) {
        Column(Modifier.fillMaxWidth()) {
            if (undo) UndoPill(row, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            SettledLine(ProactiveDeckCards.settledLabel(row), row.settled == ProactiveDeckCards.Settled.STARTED)
        }
        return
    }
    val remaining = row.pendingTasks.size
    CardSurface(Modifier.semantics(mergeDescendants = false) {}) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(HQColors.tint.copy(alpha = 0.14f)), Alignment.Center) {
                    Icon(Icons.Outlined.Lightbulb, null, tint = HQColors.tint, modifier = Modifier.size(13.dp))
                }
                Spacer(Modifier.width(9.dp))
                val (bold, rest) = ProactiveDeckCards.headerWords(top, deck.intro)
                val label = HQColors.label2
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(bold) }
                    append(rest)
                }, style = HQType.footnote, color = label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (undo) UndoPill(row, Modifier.padding(start = 8.dp))
                else if (remaining > 1) {
                    val handled = deck.tasks.size - remaining
                    Text("${handled + 1} of ${deck.tasks.size}", style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 8.dp))
                }
            }
            Spacer(Modifier.height6())
            Text(top.title, style = HQType.headline, color = HQColors.label, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (top.pitch.isNotEmpty()) Text(top.pitch, style = HQType.subheadline, color = HQColors.label2, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        }
        CardDivider()
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            val hide = board?.deckHide
            Text("Hide", style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = if (hide != null) HQColors.label2 else HQColors.label3,
                modifier = Modifier.heightIn(min = 44.dp).clip(CircleShape).tap(enabled = hide != null) { hide?.invoke(top) }.padding(horizontal = 14.dp, vertical = 12.dp))
            SendPill("Start", enabled = board != null) { startTask(board, row, top) }
        }
    }
}

private fun Modifier.height6() = this.then(Modifier.padding(top = 6.dp))

@Composable
private fun UndoPill(row: ProactiveDeckCards.Row, modifier: Modifier) {
    val board = LocalCards.current
    val id = row.undoId ?: return
    val words = ProactiveDeckCards.undoLabel(row)
    Text(words, style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = if (row.canUndo) HQColors.tintText else HQColors.label2, maxLines = 1,
        modifier = modifier.clip(CircleShape).background(HQColors.fill3).tap(enabled = row.canUndo && board?.deckUndo != null) { board?.deckUndo?.invoke(id) }
            .semantics { contentDescription = words }.padding(horizontal = 10.dp, vertical = 5.dp))
}

@Composable
private fun SettledLine(words: String, started: Boolean) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (started) { Icon(Icons.Rounded.CheckCircle, null, tint = HQColors.label3, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(6.dp)) }
        Text(words, style = HQType.footnote.copy(fontWeight = FontWeight.Medium), color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Start: only a card this (newest) deck holds and only once; the message is the start. */
private fun startTask(board: CardBoard?, row: ProactiveDeckCards.Row, task: ProactiveDeckCards.Task) {
    board ?: return
    val now = board.deck
    if (row.deck.tasks.none { it.id == task.id } || task.id in now.startedIds || task.id in now.expiredIds) return
    if (now.newestDeck != null && now.newestDeck != row.rowId) return
    // Optimistic until the chat's queue or transcript shows it: a second tap sends nothing.
    board.deck = now.copy(startedIds = now.startedIds + task.id)
    board.deckStart(ProactiveDeckCards.startMessage(task))
}
