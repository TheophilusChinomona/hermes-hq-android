package net.sitekings.hermeshq.ui.chat.cards

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.sitekings.hermeshq.chat.cards.AskCards
import net.sitekings.hermeshq.chat.cards.CardText
import net.sitekings.hermeshq.chat.cards.DraftCards
import net.sitekings.hermeshq.chat.cards.MessageAlertCards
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
    /** Your card taps right under the card they answer: the card shows the answer, so the bubble isn't drawn. */
    val hiddenEchoes: Set<String> = emptySet(),
) {
    companion object {
        private val CARD_TOOLS = setOf(AskCards.TOOL, DraftCards.TOOL) + MessageAlertCards.TOOLS

        fun of(messages: List<ChatMessage>, queued: List<String>): CardState {
            if (messages.none { m -> m.parts.any { it is net.sitekings.hermeshq.model.Part.Tool && it.toolName in CARD_TOOLS } }) return CardState()
            val hidden = HashSet<String>()
            messages.forEachIndexed { i, m ->
                if (m.role != ChatMessage.Role.USER || m.error != null || m.unconfirmed || m.reactions.isNotEmpty()) return@forEachIndexed
                val text = CardText.texts(m).joinToString("\n\n")
                DraftCards.answer(text)?.let { (id, _) -> if (DraftCards.isAdjacentAnswerEcho(messages, i, id)) hidden += m.id }
                AskCards.answer(text)?.let { (id, a) -> if (a !is AskCards.Answer.Other && AskCards.isAdjacentAnswerEcho(messages, i, id)) hidden += m.id }
            }
            return CardState(
                askAnswers = AskCards.answersByRow(messages, queued), askStale = AskCards.staleRowIds(messages),
                draftAnswers = DraftCards.answersByRow(messages, queued), draftSuperseded = DraftCards.supersededRowIds(messages),
                draftStale = DraftCards.staleRowIds(messages), alertReplies = MessageAlertCards.repliesByRow(messages, queued),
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
) {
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

/** The chat screen's card board; null outside a chat (a preview, a test): cards then draw without actions. */
val LocalCards = compositionLocalOf<CardBoard?> { null }
