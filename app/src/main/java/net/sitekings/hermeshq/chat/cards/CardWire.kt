package net.sitekings.hermeshq.chat.cards

/**
 * [cards] A tap on a card (Send, Yes, an alert's Reply) goes out as a message of yours led by the card's wire mark
 * ("[Hermes HQ ask a-…: 1]"). The card reads its answer from this chat only, and the bot and the add-on read the mark, so
 * such a message stays in the chat that holds the card: it never comes back to the field as wire text, and its bubble
 * shows only the words it stands for ("Yes", "Send it").
 */
object CardWire {
    /**
     * Every card's lead: drafts, asks, a late question's answer (drawn on the iPhone only; its answer still isn't a
     * normal turn of yours), shopping orders and products, travel, the proactive deck and alerts.
     */
    private val LEADS = listOf(
        DraftCards.MARK_LEAD, AskCards.MARK_LEAD, "[Hermes HQ question ", ShoppingCards.ORDER_LEAD, ShoppingCards.PRODUCT_LEAD,
        TravelCards.LEAD, ProactiveDeckCards.MARK_LEAD, MessageAlertCards.MARK_LEAD,
    )

    /** Whether these words are a card's answer (leading spaces and new lines aside). */
    fun isAnswer(text: String): Boolean {
        val t = CardText.dropLeadingWhite(text)
        return LEADS.any { t.startsWith(it) }
    }

    /** Your bubble's words for a card's answer; nil for any other message. */
    fun bubbleWords(text: String): String? =
        DraftCards.bubbleWords(text) ?: AskCards.bubbleWords(text) ?: MessageAlertCards.bubbleWords(text) ?: ShoppingCards.bubbleWords(text)
            ?: TravelCards.bubbleWords(text) ?: ProactiveDeckCards.bubbleWords(text)
            ?: net.sitekings.hermeshq.ui.render.PageTalk.bubbleWords(text) // [page-talk] a page comment, read back from history

    private val OWNED = Regex("open in another Hermes window|another live owner|SESSION_NOT_OWNED|session has another", RegexOption.IGNORE_CASE)
    private val OWNER_BUSY = Regex("send it again when the current turn ends|SESSION_OWNER_BUSY", RegexOption.IGNORE_CASE)

    /**
     * What a refused card answer says. Its words don't come back (they would send the answer again); the card above is
     * live once more, so the way to try again is the card itself.
     */
    fun refusedNotice(reason: String): String {
        val why = when {
            OWNED.containsMatchIn(reason) -> "Hermes has this chat open somewhere else."
            OWNER_BUSY.containsMatchIn(reason) -> "Hermes is still replying here."
            else -> oneSentence(reason)
        }
        return if (why.isEmpty()) "Your answer wasn’t sent. Tap it again on the card." else "Your answer wasn’t sent. $why Tap it again on the card."
    }

    /** A reason as one sentence: its first line, at most 160 characters, a capital first and a full stop last. */
    fun oneSentence(reason: String): String {
        var text = CardText.trim(reason)
        CardText.lines(text).firstOrNull()?.let { text = it }
        if (CardText.count(text) > 160) text = CardText.trimSpaces(CardText.prefix(text, 159)) + "…"
        if (text.isEmpty()) return ""
        text = CardText.prefix(text, 1).uppercase() + text.substring(CardText.prefix(text, 1).length)
        if (text.last() !in ".!?…") text += "."
        return text
    }
}
