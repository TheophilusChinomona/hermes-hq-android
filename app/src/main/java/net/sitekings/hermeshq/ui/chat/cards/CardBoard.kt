package net.sitekings.hermeshq.ui.chat.cards

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.sitekings.hermeshq.chat.cards.AskCards
import net.sitekings.hermeshq.chat.cards.CardText
import net.sitekings.hermeshq.chat.cards.DraftCards
import net.sitekings.hermeshq.chat.cards.MessageAlertCards
import net.sitekings.hermeshq.chat.cards.ProactiveDeckCards
import net.sitekings.hermeshq.chat.cards.ShoppingCards
import net.sitekings.hermeshq.chat.cards.TravelCards
import net.sitekings.hermeshq.model.ChatMessage
import java.net.URI

/**
 * [cards] The strip over the message field while a card waits for your words (the iPhone's composer edit banner):
 * "Answering: <question>", "Editing Reply", "Editing Draft", "Replying to Dana Reyes in #launch · Slack". [saves] says
 * the circle is Save (the words go back onto the card) rather than Send (they go out as the card's answer).
 */
class CardStrip(
    val rowId: String,
    val title: String,
    val saves: Boolean,
    /** The words the field starts with (the reply or draft being edited, an alert's suggested reply). */
    val initial: String,
    val submit: (String) -> Unit,
)

/** What a chat's cards read from its messages (and the queue), worked out once per change. */
data class CardState(
    val askAnswers: Map<String, AskCards.RowAnswer> = emptyMap(),
    val askStale: Set<String> = emptySet(),
    val draftAnswers: Map<String, DraftCards.Answer> = emptyMap(),
    val draftSuperseded: Set<String> = emptySet(),
    val draftStale: Set<String> = emptySet(),
    val alertReplies: Map<String, MessageAlertCards.RowReply> = emptyMap(),
    /** [shopping] What the chat says about its product and order cards. */
    val shopping: ShoppingCards.Answers = ShoppingCards.Answers(),
    /** [travel] What the chat says about its flight and hotel cards. */
    val travel: TravelCards.Answers = TravelCards.Answers(),
    /** The chat's messages, for what a card reads from the rest of the chat (whether you spoke after it). */
    val messages: List<ChatMessage> = emptyList(),
    /** Your answers still waiting behind a running reply. */
    val queued: List<String> = emptyList(),
    /** Your card taps right under the card they answer: the card shows the answer, so the bubble isn't drawn. */
    val hiddenEchoes: Set<String> = emptySet(),
) {
    companion object {
        private val CARD_TOOLS = setOf(AskCards.TOOL, DraftCards.TOOL, ProactiveDeckCards.TOOL) + MessageAlertCards.TOOLS + ShoppingCards.TOOLS + TravelCards.TOOLS

        fun of(messages: List<ChatMessage>, queued: List<String>): CardState {
            // [alerts] A reply to a card read from plain words or a plugin card carries the alert mark.
            fun marked(t: String) = CardText.dropLeadingWhite(t).startsWith(MessageAlertCards.MARK_LEAD)
            if (messages.none { m -> m.parts.any { it is net.sitekings.hermeshq.model.Part.Tool && it.toolName in CARD_TOOLS } } &&
                messages.none { m -> m.role == ChatMessage.Role.USER && CardText.texts(m).any(::marked) } && queued.none(::marked)) return CardState()
            val hidden = HashSet<String>()
            messages.forEachIndexed { i, m ->
                if (m.role != ChatMessage.Role.USER || m.error != null || m.unconfirmed || m.reactions.isNotEmpty()) return@forEachIndexed
                val text = CardText.texts(m).joinToString("\n\n")
                DraftCards.answer(text)?.let { (id, _) -> if (DraftCards.isAdjacentAnswerEcho(messages, i, id)) hidden += m.id }
                AskCards.answer(text)?.let { (id, a) -> if (a !is AskCards.Answer.Other && AskCards.isAdjacentAnswerEcho(messages, i, id)) hidden += m.id }
                // [shopping] Pay / Cancel right under its order card: the card's foot is the receipt.
                ShoppingCards.orderAnswer(text)?.let { (id, _) -> if (ShoppingCards.isAdjacentAnswerEcho(messages, i, id)) hidden += m.id }
            }
            return CardState(
                askAnswers = AskCards.answersByRow(messages, queued), askStale = AskCards.staleRowIds(messages),
                draftAnswers = DraftCards.answersByRow(messages, queued), draftSuperseded = DraftCards.supersededRowIds(messages),
                draftStale = DraftCards.staleRowIds(messages), alertReplies = MessageAlertCards.repliesByRow(messages, queued),
                shopping = ShoppingCards.answers(messages, queued), travel = TravelCards.answers(messages, queued), messages = messages, queued = queued,
                hiddenEchoes = hidden,
            )
        }
    }
}

/**
 * A chat's cards: what you did on them that isn't in the chat yet (a picked choice, an edited reply or draft, what is
 * open), and the screen's ways to act (send an answer, open a link, open the strip, show a thread). Kept per chat
 * screen, as the iPhone keeps them per chat scope.
 */
class CardBoard(
    val send: (String) -> Unit,
    val open: (URI) -> Unit,
    val openStrip: (CardStrip) -> Unit,
    val closeStrip: (rowId: String) -> Unit,
    val activeStrip: () -> String?,
    /** [shopping] A product's or hotel's photo (public https only); null draws the quiet placeholder (the demo, tests). */
    val photo: (suspend (String) -> androidx.compose.ui.graphics.ImageBitmap?)? = null,
    /** [proactive-deck] Hide on a deck card, and Undo on its pill; null where no deck can be acted on. */
    val deckHide: ((ProactiveDeckCards.Task) -> Unit)? = null,
    val deckUndo: ((String) -> Unit)? = null,
    /** [proactive-deck] A Start's message: queued behind a running reply rather than steering into it. */
    val deckStart: (String) -> Unit = send,
) {
    /** [proactive-deck] The started, hidden and expired cards, the newest deck and the Hide pill. */
    var deck by mutableStateOf(ProactiveDeckCards.RowsInput())
    /** [shopping] A product page open in a sheet: the product, its card's row, and whether it was opened from an order. */
    var productPage by mutableStateOf<ProductPage?>(null)
    /** [travel] A flight or a hotel open in a sheet. */
    var travelPage by mutableStateOf<TravelPage?>(null)

    private var lastFollowUp: Pair<String, Long>? = null

    /** [rich-cards] A follow-up chip tapped twice sends once: the same words within a second are a double tap. */
    fun followUp(text: String, now: Long = System.currentTimeMillis()) {
        val last = lastFollowUp
        if (last != null && last.first == text && now - last.second < 1000) return
        lastFollowUp = text to now
        send(text)
    }

    var state by mutableStateOf(CardState())
    /** Show All, a fold opened, a receipt opened, a long quote or body opened: row keys. */
    var expanded by mutableStateOf(setOf<String>())
    /** [asks v2] Ask row → the choice (0-based) whose ready reply shows. */
    var picked by mutableStateOf(mapOf<String, Int>())
    /** [asks v2] "<rowId>|<choice>" → your edited reply. */
    var askEdits by mutableStateOf(mapOf<String, String>())
    /** [drafts] Draft id → your edited words. */
    var draftEdits by mutableStateOf(mapOf<String, String>())
    /** The conversation a draft or an alert answers, open in a sheet. */
    var thread by mutableStateOf<Pair<String, List<DraftCards.Message>>?>(null)

    fun isOpen(key: String) = key in expanded
    fun toggle(key: String) { expanded = if (key in expanded) expanded - key else expanded + key }
    fun collapse(key: String) { expanded = expanded - key }

    companion object {
        fun quoteKey(rowId: String) = "$rowId|quote"
        fun replyKey(rowId: String) = "$rowId|reply"
        fun bodyKey(rowId: String) = "$rowId|body"
        fun editKey(rowId: String, index: Int) = "$rowId|$index"
    }
}

/** [shopping] A product's page: its card's row id, and whether it was opened from an order line (no Buy there). */
class ProductPage(val product: ShoppingCards.Product, val rowId: String, val inOrder: Boolean = false)

/** [travel] A flight's or a hotel's page, from the card at [rowId]. */
sealed class TravelPage(val rowId: String, val messageId: String, val callId: String) {
    class Flight(val flights: TravelCards.Flights, val index: Int, rowId: String, messageId: String, callId: String) : TravelPage(rowId, messageId, callId)
    class Hotel(val hotels: TravelCards.Hotels, val index: Int, rowId: String, messageId: String, callId: String) : TravelPage(rowId, messageId, callId)
}

/** The chat screen's card board; null outside a chat (a preview, a test): cards then draw without actions. */
val LocalCards = compositionLocalOf<CardBoard?> { null }
