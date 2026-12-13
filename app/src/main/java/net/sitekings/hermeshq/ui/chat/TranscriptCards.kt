package net.sitekings.hermeshq.ui.chat

import androidx.compose.runtime.Composable
import net.sitekings.hermeshq.chat.cards.AskCards
import net.sitekings.hermeshq.chat.cards.CardText
import net.sitekings.hermeshq.chat.cards.DraftCards
import net.sitekings.hermeshq.chat.cards.MessageAlertCards
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.ui.chat.cards.AlertCardView
import net.sitekings.hermeshq.ui.chat.cards.AskCardView
import net.sitekings.hermeshq.ui.chat.cards.DraftCardView

/**
 * [cards] Which of a reply's tool calls draw as cards in the transcript (the iPhone's ChatRow): a draft for review, an
 * ask before acting, an incoming alert. Each is its own block between the reply's words and steps, whatever the run
 * around it holds; a call that can't be read stays the step it is.
 */
object TranscriptCards {
    sealed class Card(val callId: String, val rowId: String) {
        class Ask(callId: String, rowId: String, val ask: AskCards.Ask) : Card(callId, rowId)
        class Draft(callId: String, rowId: String, val draft: DraftCards.Draft) : Card(callId, rowId)
        class Alert(callId: String, rowId: String, val alert: MessageAlertCards.Alert) : Card(callId, rowId)
    }

    /** The cards a reply draws, in order; a retried alert with the same words is one card. */
    fun cards(m: ChatMessage): List<Card> {
        if (m.role != ChatMessage.Role.ASSISTANT) return emptyList()
        val out = ArrayList<Card>()
        val alertIds = HashSet<String>()
        for (t in CardText.tools(m)) when (t.toolName) {
            DraftCards.TOOL -> DraftCards.draft(t)?.let { out += Card.Draft(t.toolCallId, DraftCards.rowId(m.id, t.toolCallId), it) }
            AskCards.TOOL -> AskCards.parse(t)?.let { out += Card.Ask(t.toolCallId, AskCards.rowId(m.id, t.toolCallId), it) }
            in MessageAlertCards.TOOLS -> MessageAlertCards.parse(t)?.let {
                if (alertIds.add(it.id)) out += Card.Alert(t.toolCallId, MessageAlertCards.rowId(m.id, t.toolCallId), it)
            }
        }
        return out
    }

    /** An alert call repeating one already drawn in this reply: it draws nothing (not even a step). */
    fun isRepeatedAlert(t: Part.Tool, drawn: List<Card>): Boolean =
        t.toolName in MessageAlertCards.TOOLS && drawn.none { it.callId == t.toolCallId } &&
            MessageAlertCards.parse(t)?.let { a -> drawn.any { it is Card.Alert && it.alert.id == a.id } } == true

    /** [calm-chat] Stock "card is ready" words beside a card of their kind in a settled reply: left out. */
    fun isBoilerplate(m: ChatMessage, drawn: List<Card>, text: String): Boolean {
        if (drawn.isEmpty() || CardText.streaming(m)) return false
        return (drawn.any { it is Card.Draft } && DraftCards.isReadyBoilerplate(text)) ||
            (drawn.any { it is Card.Ask } && AskCards.isReadyBoilerplate(text)) ||
            (drawn.any { it is Card.Alert } && MessageAlertCards.isReadyBoilerplate(text))
    }

    @Composable
    fun Draw(card: Card, m: ChatMessage) {
        when (card) {
            is Card.Ask -> AskCardView(card.ask, card.rowId)
            is Card.Draft -> DraftCardView(card.draft, card.rowId)
            is Card.Alert -> AlertCardView(card.alert, card.rowId, m.timestamp)
        }
    }
}
