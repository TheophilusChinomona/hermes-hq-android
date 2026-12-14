package net.sitekings.hermeshq.ui.chat

import androidx.compose.runtime.Composable
import net.sitekings.hermeshq.chat.cards.AskCards
import net.sitekings.hermeshq.chat.cards.CardText
import net.sitekings.hermeshq.chat.cards.DraftCards
import net.sitekings.hermeshq.chat.cards.MessageAlertCards
import net.sitekings.hermeshq.chat.cards.ProactiveDeckCards
import net.sitekings.hermeshq.chat.cards.ShoppingCards
import net.sitekings.hermeshq.chat.cards.TravelCards
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.ui.chat.cards.AlertCardView
import net.sitekings.hermeshq.ui.chat.cards.AskCardView
import net.sitekings.hermeshq.ui.chat.cards.DraftCardView
import net.sitekings.hermeshq.ui.chat.cards.FlightsCardView
import net.sitekings.hermeshq.ui.chat.cards.HotelsCardView
import net.sitekings.hermeshq.ui.chat.cards.OrderCardView
import net.sitekings.hermeshq.ui.chat.cards.ProactiveDeckView
import net.sitekings.hermeshq.ui.chat.cards.ProductsCardView

/**
 * [cards] Which of a reply's tool calls draw as cards in the transcript (the iPhone's ChatRow): a draft for review, an
 * ask before acting, an incoming alert, products and an order to pay, flights and hotels, a deck of suggested tasks. Each is its own block between the reply's words and steps, whatever the run
 * around it holds; a call that can't be read stays the step it is.
 */
object TranscriptCards {
    sealed class Card(val callId: String, val rowId: String) {
        class Ask(callId: String, rowId: String, val ask: AskCards.Ask) : Card(callId, rowId)
        class Draft(callId: String, rowId: String, val draft: DraftCards.Draft) : Card(callId, rowId)
        class Alert(callId: String, rowId: String, val alert: MessageAlertCards.Alert) : Card(callId, rowId)
        class Products(callId: String, rowId: String, val products: ShoppingCards.Products) : Card(callId, rowId)
        class Order(callId: String, rowId: String, val order: ShoppingCards.Order, val running: Boolean) : Card(callId, rowId)
        class Flights(callId: String, rowId: String, val flights: TravelCards.Flights) : Card(callId, rowId)
        class Hotels(callId: String, rowId: String, val hotels: TravelCards.Hotels) : Card(callId, rowId)
        class Deck(callId: String, rowId: String, val deck: ProactiveDeckCards.Deck) : Card(callId, rowId)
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
            ShoppingCards.PRODUCTS_TOOL -> ShoppingCards.products(t)?.let { out += Card.Products(t.toolCallId, "${m.id}|shop${t.toolCallId}", it) }
            ShoppingCards.ORDER_TOOL -> ShoppingCards.order(t)?.let { out += Card.Order(t.toolCallId, "${m.id}|order${t.toolCallId}", it, t.running) }
            TravelCards.FLIGHTS_TOOL -> TravelCards.flights(t)?.let { out += Card.Flights(t.toolCallId, "${m.id}|flights${t.toolCallId}", it) }
            TravelCards.HOTELS_TOOL -> TravelCards.hotels(t)?.let { out += Card.Hotels(t.toolCallId, "${m.id}|hotels${t.toolCallId}", it) }
            ProactiveDeckCards.TOOL -> ProactiveDeckCards.parse(t)?.let { out += Card.Deck(t.toolCallId, ProactiveDeckCards.rowId(m.id, t.toolCallId), it) }
        }
        return out
    }

    /**
     * [alerts] A settled reply's text part read as alert cards (the iPhone's ChatRow): the bot's words before them, the
     * cards (row `t<i>`, or `t<i>_<j>` in a digest), the words after; null keeps the part its bubble (prose, a reply
     * drawing a card of its own, or Show Original on).
     */
    fun textBlocks(m: ChatMessage, index: Int, text: String, reads: Boolean, original: Boolean): List<Any>? {
        if (!reads || original) return null
        val batch = MessageAlertCards.extractPlainTextBatch(text) ?: return null
        val out = ArrayList<Any>()
        if (CardText.trim(batch.before).isNotEmpty()) out += Part.Text(batch.before)
        batch.alerts.forEachIndexed { j, a ->
            val suffix = if (batch.alerts.size == 1) "t$index" else "t${index}_$j"
            out += Card.Alert(suffix, MessageAlertCards.rowId(m.id, suffix), a)
        }
        if (CardText.trim(batch.after).isNotEmpty()) out += Part.Text(batch.after)
        return out
    }

    /** [alerts] A plugin card's alert (row `pcard`), drawn in place of the notice line; null draws the line. */
    fun pluginAlert(m: ChatMessage): Card.Alert? {
        if (m.pluginCard == null) return null
        val (rowId, a) = MessageAlertCards.alerts(m).firstOrNull() ?: return null
        return Card.Alert("pcard", rowId, a)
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
            is Card.Products -> ProductsCardView(card.products, card.rowId, m.id)
            is Card.Order -> OrderCardView(card.order, card.rowId, card.callId, card.running)
            is Card.Flights -> FlightsCardView(card.flights, card.rowId, m.id, card.callId)
            is Card.Hotels -> HotelsCardView(card.hotels, card.rowId, m.id, card.callId)
            is Card.Deck -> ProactiveDeckView(card.deck, card.rowId)
        }
    }
}
