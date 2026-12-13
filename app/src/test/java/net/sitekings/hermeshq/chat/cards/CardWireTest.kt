package net.sitekings.hermeshq.chat.cards

import net.sitekings.hermeshq.chat.ChatFind
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [cards] The iPhone's Tests/Chat/CardWireTests.swift: a card's answer is told apart from your words and never leaks. */
class CardWireTest {
    private val pay = "[Hermes HQ order o-1a2b3c4d: pay]\nPlace this order now: Example Store, total \$140.39. " +
        "Pay exactly this total. If the total on the page is different now, stop and show me a new order card."

    @Test fun everyCardsLeadIsAnAnswer() {
        for (text in listOf(
            "[Hermes HQ draft d-1a2b3c4d: send]\nSend this draft.",
            "[Hermes HQ ask a-1a2b3c4d: 1]\nYes.",
            "[Hermes HQ question q-1a2b3c4d: answer]\nTuesday works.",
            pay,
            "[Hermes HQ shopping p-1a2b3c4d: buy]\nBuy this for me: Trail Runner 2 from Example Store.",
            "[Hermes HQ travel f-1a2b3c4d: book]\nBook this flight.",
            "[Hermes HQ proactive pt-1a2b3c4d5e: start]\nStart this.",
            "[Hermes HQ alert n-1a2b3c4d: reply]\nReply to otto.",
            "  \n[Hermes HQ order o-1a2b3c4d: cancel]\nDon't place this order.",
        )) assertTrue(text, CardWire.isAnswer(text))
    }

    @Test fun yourOwnWordsAreNot() {
        for (text in listOf("Pay the invoice from example.com today", "[Hermes HQ]", "[Hermes HQ] what's new?", "Look: [Hermes HQ order o-1a2b3c4d: pay]", ""))
            assertFalse(text, CardWire.isAnswer(text))
    }

    @Test fun aRefusalSaysToTapTheCardAgain() {
        assertEquals("Your answer wasn’t sent. Tap it again on the card.", CardWire.refusedNotice(""))
        val owned = CardWire.refusedNotice("This chat is open in another Hermes window/terminal. Use it there, or start a new chat here.\n" +
            "Details: session 20260101_090000_aa0001 opened by cli 0m ago.")
        assertTrue(owned.contains("open somewhere else"))
        assertTrue(owned.endsWith("Tap it again on the card."))
        assertFalse(owned.contains("Details:"))
    }

    @Test fun findReadsTheBubbleNotTheWire() {
        val ask = "[Hermes HQ ask a-9cfc6386: 1]\nYes.\n(Your question was: \"Start with the pilot group?\")"
        val messages = listOf(ChatMessage("u1", ChatMessage.Role.USER, listOf(Part.Text(ask))))
        assertTrue(ChatFind.matches("Hermes HQ", messages).isEmpty())
        assertTrue(ChatFind.matches("pilot group", messages).isEmpty())
        assertEquals(listOf("u1"), ChatFind.matches("Yes", messages))
    }
}
