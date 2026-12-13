package net.sitekings.hermeshq.chat.cards

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [drafts] The iPhone's Tests/Drafts/DraftCardsTests.swift vectors: the add-on's id, Send and Don't Send, the chat's state. */
class DraftCardsTest {
    private val body = "Hi Dana, the Q3 numbers are in the shared folder. Can we meet Thursday at 2 to go through them?"

    private fun call(app: String = "Slack", to: String? = "#finance", subject: String? = null, body: String? = null,
        name: String = DraftCards.TOOL, failed: Boolean = false, id: String = "c1"): Part.Tool {
        val args = buildJsonObject {
            put("app", app); put("body", body ?: this@DraftCardsTest.body)
            to?.let { put("to", it) }; subject?.let { put("subject", it) }
        }
        return Part.Tool(id, name, args.toString(), isError = failed)
    }
    private fun bot(c: Part.Tool, id: String = "m1") = ChatMessage(id, ChatMessage.Role.ASSISTANT, listOf(c, Part.Text("The draft is ready.")), rowId = 1)
    private fun you(text: String, id: String = "m2") = ChatMessage(id, ChatMessage.Role.USER, listOf(Part.Text(text)), rowId = 2)

    @Test fun theIdIsTheAddOnsOwn() {
        assertEquals("d-0629889e", DraftCards.id("Slack", "#finance", "", body))
        val d = DraftCards.draft(call(body = "  $body\n"))!!
        assertEquals("d-0629889e", d.id)
        assertEquals(body, d.body)
        assertNotEquals(d.id, DraftCards.draft(call(subject = "Q3"))?.id)
    }

    @Test fun onlyAWholeDraftCallIsACard() {
        assertNull(DraftCards.draft(call(name = "send_message")))
        assertNull(DraftCards.draft(call(failed = true)))
        assertNull(DraftCards.draft(call(body = "   ")))
        assertNull(DraftCards.draft(call(app = "")))
        val c = call()
        assertNull(DraftCards.draft(c.copy(argsText = c.argsText.take(40))))
        assertNull(DraftCards.draft(c.copy(argsText = "")))
    }

    @Test fun sendNamesTheDraftThePlaceAndTheWords() {
        val d = DraftCards.draft(call())!!
        val sent = DraftCards.sendMessage(d, body)
        assertEquals("[Hermes HQ draft d-0629889e: send]\nSend this to #finance (Slack) exactly as written:\n\n$body", sent)
        assertEquals(d.id to DraftCards.Answer.Send(body), DraftCards.answer(sent))
        assertEquals("Send it", DraftCards.bubbleWords(sent))
        val edited = DraftCards.sendMessage(d, "Hi Dana,\n\nFriday at 3 instead?\n")
        assertTrue(edited.startsWith("[Hermes HQ draft d-0629889e: send]\nI edited it. Send this to #finance (Slack) exactly as written:\n\n"))
        assertEquals(DraftCards.Answer.Send("Hi Dana,\n\nFriday at 3 instead?"), DraftCards.answer(edited)?.second)
        assertEquals("Send it with my edits", DraftCards.bubbleWords(edited))
        val mail = DraftCards.draft(call(app = "Email", to = null, subject = "Q3 numbers"))!!
        assertEquals("[Hermes HQ draft ${mail.id}: send]\nSend this on Email exactly as written:\nSubject: Q3 numbers\n\n$body", DraftCards.sendMessage(mail, body))
    }

    @Test fun dontSendNamesTheDraft() {
        val d = DraftCards.draft(call())!!
        val skipped = DraftCards.skipMessage(d)
        assertEquals("[Hermes HQ draft d-0629889e: skip]\nDon't send this draft.", skipped)
        assertEquals(DraftCards.Answer.Skip, DraftCards.answer(skipped)?.second)
        assertEquals("Don’t send it", DraftCards.bubbleWords(skipped))
    }

    @Test fun onlyTheAppsOwnFirstLineIsAnAnswer() {
        assertNull(DraftCards.answer("please [Hermes HQ draft d-0123abcd: send]"))
        assertNull(DraftCards.answer("[Hermes HQ draft d-XYZ: send]"))
        assertNull(DraftCards.answer("Send it"))
        assertNull(DraftCards.bubbleWords("Send it"))
        assertEquals(DraftCards.Answer.Send(null), DraftCards.answer("[Hermes HQ draft d-0123abcd: send]")?.second)
        val d = DraftCards.draft(call())!!
        val row = DraftCards.rowId("m1", "c1")
        val quoted = ChatMessage("a", ChatMessage.Role.ASSISTANT, listOf(Part.Text(DraftCards.skipMessage(d))), rowId = 3)
        assertTrue(DraftCards.answersByRow(listOf(bot(call()), quoted)).isEmpty())
        val both = listOf(bot(call()), you(DraftCards.skipMessage(d)), you(DraftCards.sendMessage(d, "words"), "m3"))
        assertEquals(mapOf(row to DraftCards.Answer.Send("words")), DraftCards.answersByRow(both))
        assertTrue(DraftCards.answersByRow(listOf(you(DraftCards.skipMessage(d)), bot(call()))).isEmpty())
    }

    @Test fun anAnswerWaitingInTheQueueCounts() {
        val d = DraftCards.draft(call())!!
        val waiting = DraftCards.sendMessage(d, body)
        val row = DraftCards.rowId("m1", "c1")
        assertEquals(mapOf(row to DraftCards.Answer.Send(body)), DraftCards.answersByRow(listOf(bot(call())), listOf(waiting)))
        assertEquals(mapOf(row to DraftCards.Answer.Send(body)), DraftCards.answersByRow(listOf(bot(call()), you(DraftCards.skipMessage(d))), listOf(waiting)))
    }

    @Test fun aLaterDraftToTheSamePlaceRevisesIt() {
        val first = bot(call(), "m1")
        val second = bot(call(body = "Revised words.", id = "c2"), "m3")
        assertEquals(setOf(DraftCards.rowId("m1", "c1")), DraftCards.supersededRowIds(listOf(first, you("Shorter please."), second)))
        // Two calls in one message never revise each other.
        val both = ChatMessage("m1", ChatMessage.Role.ASSISTANT, listOf(call(), call(body = "Other", id = "c2")), rowId = 1)
        assertTrue(DraftCards.supersededRowIds(listOf(both)).isEmpty())
        // Two of your turns later, an unanswered draft is left behind.
        assertEquals(setOf(DraftCards.rowId("m1", "c1")), DraftCards.staleRowIds(listOf(first, you("one", "u1"), you("two", "u2"))))
        assertTrue(DraftCards.staleRowIds(listOf(first, you("one", "u1"))).isEmpty())
    }

    @Test fun aTapRightUnderItsCardIsAnEcho() {
        val d = DraftCards.draft(call())!!
        val msgs = listOf(bot(call()), you(DraftCards.sendMessage(d, body)))
        assertTrue(DraftCards.isAdjacentAnswerEcho(msgs, 1, d.id))
        assertTrue(DraftCards.isReadyBoilerplate("Your draft is ready to review. Nothing's been sent."))
        assertNotNull(DraftCards.draft(call()))
    }

    /** The iPhone's DraftThreadText.flat: an email's greeting and the lines it quotes don't take the preview's room. */
    @Test fun theThreadPreviewSkipsGreetingAndQuotes() {
        val email = DraftCards.threadPreview("Hi Alex,\n\nThe proposal is attached.\nCan you sign by Friday?\n> On Monday you wrote:\n> Send it over.")
        assertEquals("The proposal is attached. Can you sign by Friday?", email.first)
        assertTrue(!email.second)
        assertTrue(DraftCards.threadPreview("Thanks!").second)
        assertEquals("> only a quote", DraftCards.threadPreview("> only a quote").first)
    }
}
