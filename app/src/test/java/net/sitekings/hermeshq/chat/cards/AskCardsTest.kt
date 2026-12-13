package net.sitekings.hermeshq.chat.cards

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [asks] The iPhone's Tests/Asks/AskCardsTests.swift vectors: the add-on's id, the answer wire and its bubble words. */
class AskCardsTest {
    private val args: Map<String, kotlinx.serialization.json.JsonElement> = buildJsonObject {
        put("question", "Start with the pilot group?"); put("then", "I'll draft the reply. Nothing gets sent.")
        put("app", "Slack"); put("from", "Dana Reyes"); put("where", "DM"); put("when", "11:03 AM")
        put("quote", "Ready to go live. Start with the pilot group?")
        put("attachments", buildJsonArray { add(buildJsonObject { put("name", "Q3_Plan"); put("note", "This is what I have so far.") }) })
        put("link", buildJsonObject { put("title", "Open Dana's DM"); put("url", "https://example.com/slack/dm") })
    }
    private val yesReply = "Yes — let's start with the pilot group. Once they're through it we'll open it to everyone."
    private val replyArgs = args + mapOf(
        "replies" to buildJsonArray { add(JsonPrimitive("  $yesReply\n")); add(JsonPrimitive("")) },
        "reply_to" to buildJsonObject { put("app", "Slack"); put("to", "Dana Reyes") },
    )

    private fun call(a: Map<String, kotlinx.serialization.json.JsonElement>, id: String = "c1") =
        Part.Tool(id, AskCards.TOOL, JsonObject(a).toString())
    private fun ask(a: Map<String, kotlinx.serialization.json.JsonElement> = args) = AskCards.parse(call(a))!!
    private fun bot(vararg calls: Part.Tool, id: String = "m1") =
        ChatMessage(id, ChatMessage.Role.ASSISTANT, listOf(Part.Text("One DM needs your call.")) + calls, rowId = 1)
    private fun you(text: String, id: String = "u1") = ChatMessage(id, ChatMessage.Role.USER, listOf(Part.Text(text)), rowId = 2)

    @Test fun theIdIsTheAddOnsOwn() {
        assertEquals("a-9cfc6386", AskCards.id("Start with the pilot group?", "Dana Reyes", "Ready to go live. Start with the pilot group?", listOf("Yes", "No")))
        assertEquals("a-9cfc6386", ask().id) // choices defaulted before the id is made
        val spaced = args + mapOf("question" to JsonPrimitive("  Start with the pilot group?\n"), "choices" to buildJsonArray { add(JsonPrimitive(" Yes")); add(JsonPrimitive("No ")) })
        assertEquals("a-9cfc6386", ask(spaced).id)
        assertNotEquals("a-9cfc6386", ask(spaced + ("choices" to buildJsonArray { add(JsonPrimitive("No")); add(JsonPrimitive("Yes")) })).id)
        assertEquals("a-9cfc6386", ask(args + mapOf("when" to JsonPrimitive("Yesterday"), "then" to JsonPrimitive("Something else"))).id)
    }

    @Test fun aChoiceGoesBackNumberedAndReadsBack() {
        val a = ask()
        val yes = AskCards.choiceMessage(a, 0)!!
        assertEquals("[Hermes HQ ask a-9cfc6386: 1]\nYes.\n(Your question was: \"Start with the pilot group?\" Go on as you said: I'll draft the reply. Nothing gets sent.)", yes)
        assertEquals("a-9cfc6386" to AskCards.Answer.Choice(1, "Yes."), AskCards.answer(yes))
        assertTrue(AskCards.choiceMessage(a, 1)!!.startsWith("[Hermes HQ ask a-9cfc6386: 2]\nNo.\n"))
        assertNull(AskCards.choiceMessage(a, 2))
        assertEquals("Really?", AskCards.sentence("Really?")); assertEquals("Not yet.", AskCards.sentence("Not yet"))
        val bare = (args - "then") + ("choices" to buildJsonArray { add(JsonPrimitive("Now")); add(JsonPrimitive("Later")); add(JsonPrimitive("Wait!")) })
        assertTrue(AskCards.choiceMessage(ask(bare), 2)!!.endsWith(": 3]\nWait!\n(Your question was: \"Start with the pilot group?\")"))
    }

    @Test fun somethingElseGoesBackAsYourWords() {
        val a = ask()
        val other = AskCards.otherMessage(a, "  Only the two team leads first.\n")
        assertEquals("[Hermes HQ ask a-9cfc6386: other]\nOnly the two team leads first.\n(Your question was: \"Start with the pilot group?\")", other)
        assertEquals(AskCards.Answer.Other("Only the two team leads first."), AskCards.answer(other)?.second)
        assertEquals("Only the two team leads first.", AskCards.bubbleWords(other))
        assertEquals("You answered: Only the two team leads first.", AskCards.status(a, AskCards.Answer.Other("Only the two team leads first.")))
        val lines = AskCards.answer(AskCards.otherMessage(a, "Only the two team leads first.\nAnd cc the project channel."))!!.second
        assertEquals(AskCards.Answer.Other("Only the two team leads first.\nAnd cc the project channel."), lines)
        assertEquals("Only the two team leads first. And cc the project channel.", AskCards.receiptTitle(a, lines))
        assertEquals(AskCards.Answer.Other("Leads first.\nThen everyone."), AskCards.answer("[Hermes HQ ask a-9cfc6386: other]\nLeads first.\nThen everyone.")?.second)
    }

    @Test fun bubbleWordsAreTheChoice() {
        val a = ask()
        assertEquals("Yes", AskCards.bubbleWords(AskCards.choiceMessage(a, 0)!!))
        assertEquals("No", AskCards.bubbleWords(AskCards.choiceMessage(a, 1)!!))
        assertNull(AskCards.bubbleWords("Yes, start with the pilot group"))
        assertNull(AskCards.bubbleWords("Please [Hermes HQ ask a-9cfc6386: 1]"))
        assertNull(AskCards.bubbleWords("[Hermes HQ ask a-9cfc6386: 4]\nFour."))
        assertEquals("Choice 2", AskCards.bubbleWords("[Hermes HQ ask a-9cfc6386: 2]"))
        assertEquals("You answered: Yes", AskCards.status(a, AskCards.Answer.Choice(1, "Yes.")))
    }

    @Test fun repliesAndWhereTheyGoAreRead() {
        val a = ask(replyArgs)
        assertEquals("a-9cfc6386", a.id)
        assertEquals(listOf(yesReply, ""), a.replies)
        assertEquals(AskCards.ReplyTo("Slack", "Dana Reyes"), a.replyTo)
        assertEquals(yesReply, AskCards.reply(a, 0))
        assertNull(AskCards.reply(a, 1)); assertNull(AskCards.reply(a, 2))
        assertEquals("Reply to Dana Reyes · Slack", AskCards.replyHeading(a.replyTo!!))
        assertEquals("Reply on Email", AskCards.replyHeading(AskCards.ReplyTo("Email")))
        assertTrue(ask(replyArgs + ("replies" to buildJsonArray { add(JsonPrimitive(yesReply)) })).replies.isEmpty())
    }

    @Test fun sendCarriesTheChoiceAndTheReplyExactly() {
        val a = ask(replyArgs)
        assertEquals("[Hermes HQ ask a-9cfc6386: 1 send]\nYes. Send this to Dana Reyes (Slack) exactly as written:\n\n$yesReply", AskCards.sendMessage(a, 0, yesReply))
        assertNull(AskCards.sendMessage(a, 1, "x"))
        val full = replyArgs + ("reply_to" to buildJsonObject { put("app", "Email"); put("to", "dana@example.com"); put("subject", "Q3 plan"); put("from", "me@example.com") })
        assertEquals("[Hermes HQ ask a-9cfc6386: 1 send]\nYes. Send this to dana@example.com (Email) from me@example.com exactly as written:\nSubject: Q3 plan\n\n$yesReply",
            AskCards.sendMessage(ask(full), 0, yesReply))
        val nobody = replyArgs + ("reply_to" to buildJsonObject { put("app", "Slack") })
        assertTrue(AskCards.sendMessage(ask(nobody), 0, yesReply)!!.startsWith("[Hermes HQ ask a-9cfc6386: 1 send]\nYes. Send this on Slack exactly as written:\n\n"))
        val edited = "Yes, pilot group first. Everyone else after."
        val send = AskCards.sendMessage(a, 0, "  $edited\n")!!
        assertEquals("[Hermes HQ ask a-9cfc6386: 1 send]\nI edited it. Yes. Send this to Dana Reyes (Slack) exactly as written:\n\n$edited", send)
        assertEquals(AskCards.Answer.Sent(1, "Yes.", edited), AskCards.answer(send)?.second)
        assertEquals("Yes · Send it with my edits", AskCards.bubbleWords(send))
        assertFalse(AskCards.sendMessage(a, 0, "$yesReply  ")!!.contains("I edited it."))
    }

    @Test fun theMarkReadsWithAndWithoutSend() {
        assertEquals(AskCards.Answer.Sent(2, "No.", "Not yet."), AskCards.answer("  [Hermes HQ ask a-9cfc6386: 2 send]\nNo. Send this on Slack exactly as written:\n\nNot yet.")?.second)
        assertEquals(AskCards.Answer.Sent(1, "", ""), AskCards.answer("[Hermes HQ ask a-9cfc6386: 1 send]")?.second)
        assertNull(AskCards.answer("[Hermes HQ ask a-9cfc6386: 1 sent]"))
        assertNull(AskCards.answer("[Hermes HQ ask a-9cfc6386: 1send]"))
        assertNull(AskCards.answer("[Hermes HQ ask a-9cfc6386: 4 send]"))
        assertNull(AskCards.answer("[Hermes HQ ask a-9cfc6386: other send]\nHi"))
        assertEquals(AskCards.Answer.Other("Hi"), AskCards.answer("[Hermes HQ ask a-9cfc6386: other]\nHi")?.second)
    }

    @Test fun theChatSaysHowEachCardWasAnswered() {
        val a = ask()
        val row = AskCards.rowId("m1", "c1")
        val card = bot(call(args))
        // Your answer, sent.
        assertEquals(mapOf(row to AskCards.RowAnswer(AskCards.Answer.Choice(1, "Yes."), CardDelivery.SENT)),
            AskCards.answersByRow(listOf(card, you(AskCards.choiceMessage(a, 0)!!))))
        // Waiting in the queue, it counts as queued.
        assertEquals(CardDelivery.QUEUED, AskCards.answersByRow(listOf(card), listOf(AskCards.choiceMessage(a, 1)!!))[row]?.delivery)
        // An answer before the card was drawn settles nothing; the bot quoting it isn't an answer.
        assertTrue(AskCards.answersByRow(listOf(you(AskCards.choiceMessage(a, 0)!!), card)).isEmpty())
        // An unanswered ask the chat moved past is stale.
        assertEquals(setOf(row), AskCards.staleRowIds(listOf(card, you("Never mind, something else.", "u2"), bot(id = "m2"))))
    }
}
