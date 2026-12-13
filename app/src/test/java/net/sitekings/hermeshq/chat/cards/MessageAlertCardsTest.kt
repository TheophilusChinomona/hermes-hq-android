package net.sitekings.hermeshq.chat.cards

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.ui.chat.cards.shownWhen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** [alerts] The iPhone's Tests/Alerts/MessageAlertCardsTests.swift vectors for tool-call alerts: ids, the reply wire, state. */
class MessageAlertCardsTest {
    private fun s(vararg kv: Pair<String, String>): Map<String, JsonElement> = kv.associate { it.first to JsonPrimitive(it.second) }
    private fun toolCall(args: Map<String, JsonElement>, name: String = MessageAlertCards.TOOL, id: String = "c1") =
        Part.Tool(id, name, JsonObject(args).toString())
    private fun assistant(id: String, parts: List<Part>, row: Long) = ChatMessage(id, ChatMessage.Role.ASSISTANT, parts, rowId = row)
    private val slackArgs = s("app" to "Slack", "workspace" to "Acme", "from" to "Dana Reyes", "where" to "#launch", "when" to "11:03 AM",
        "badge" to "Mention", "body" to "We're ready to flip the feature flag for the pilot workspace.")

    @Test fun toolAlertIdMatchesTheAddOnsFormula() {
        val alert = MessageAlertCards.parse(toolCall(s("app" to "slack", "from" to "Dana", "channel" to "#launch", "body" to "ready?")))!!
        assertEquals("n-05d76d31", alert.id)
        assertEquals("Slack", alert.app)
        assertEquals("#launch", alert.place)
    }

    @Test fun alertIdMatchesTheAddOnsSharedVectors() {
        for ((app, from, place, body, expected) in listOf(
            listOf(" Slack ", "Dana Reyes", "#launch\n", "  Can you review the deck by 3?  \n", "n-e0bd3aba"),
            listOf("slack", "Dana Reyes", "#launch", "Can you review the deck by 3?", "n-3c9fba1f"),
            listOf("Slack", "Dana Reyes", "#launch", "​Can you review the deck by 3?\u001f", "n-a9c41aba"),
        )) {
            assertEquals(expected, MessageAlertCards.id(app, from, place, body))
            assertEquals(expected, MessageAlertCards.parse(toolCall(s("app" to app, "from" to from, "where" to place, "body" to body)))!!.id)
        }
    }

    @Test fun quickReplyWireRoundTrips() {
        val alert = MessageAlertCards.parse(toolCall(slackArgs))!!
        val wire = MessageAlertCards.replyMessage(alert, "Yes, go ahead!\nShip it.")
        assertTrue(wire.startsWith("[Hermes HQ alert ${alert.id}: reply]"))
        val parsed = MessageAlertCards.reply(wire)!!
        assertEquals(alert.id, parsed.first)
        assertEquals("Yes, go ahead!\nShip it.", parsed.second)
        assertEquals("Yes, go ahead!\nShip it.", MessageAlertCards.bubbleWords(wire))
        assertEquals("Yes, go ahead!\nShip it.", CardWire.bubbleWords(wire))
    }

    @Test fun replyFooterCarriesTheThreadRef() {
        val alert = MessageAlertCards.parse(toolCall(s("app" to "Slack", "from" to "Dana Reyes", "where" to "#launch", "body" to "Ready?") +
            ("reply_to" to buildJsonObject { put("thread_ts", "1700000000.000100") })))!!
        val wire = MessageAlertCards.replyMessage(alert, "Yes")
        assertTrue(wire.contains("thread 1700000000.000100"))
        assertEquals("Yes", MessageAlertCards.reply(wire)?.second)
    }

    @Test fun repliesMarkEveryEarlierCopyAndSkipChatsWithoutAMark() {
        val args = s("app" to "Slack", "from" to "Dana Reyes", "where" to "#launch", "body" to "Ready?")
        val first = assistant("a1", listOf(toolCall(args, id = "c1")), 1)
        val second = assistant("a2", listOf(toolCall(args, id = "c2")), 2)
        val later = assistant("a3", listOf(toolCall(args, id = "c3")), 4)
        val alert = MessageAlertCards.parse(toolCall(args))!!
        val reply = ChatMessage("u1", ChatMessage.Role.USER, listOf(Part.Text(MessageAlertCards.replyMessage(alert, "On it"))), rowId = 3)
        val map = MessageAlertCards.repliesByRow(listOf(first, second, reply, later))
        val sent = MessageAlertCards.RowReply("On it", CardDelivery.SENT)
        assertEquals(sent, map[MessageAlertCards.rowId("a1", "c1")])
        assertEquals(sent, map[MessageAlertCards.rowId("a2", "c2")])
        assertNull(map[MessageAlertCards.rowId("a3", "c3")])
        val plain = ChatMessage("u2", ChatMessage.Role.USER, listOf(Part.Text("Thanks")), rowId = 5)
        assertTrue(MessageAlertCards.repliesByRow(listOf(first, second, plain)).isEmpty())
    }

    @Test fun duplicateToolCallsAreOneCard() {
        val args = s("app" to "Slack", "from" to "Dana Reyes", "where" to "#launch", "body" to "Ready?")
        assertEquals(1, MessageAlertCards.alerts(assistant("r1", listOf(toolCall(args, id = "c1"), toolCall(args, id = "c2")), 1)).size)
    }

    @Test fun receiptsAndBubblesReadHonestly() {
        assertEquals("Sent", MessageAlertCards.ActionKind.Reply.receiptLead)
        assertEquals("Sent", MessageAlertCards.ActionKind.Respond.receiptLead)
        assertEquals("Asked to investigate", MessageAlertCards.ActionKind.Investigate.receiptLead)
        assertEquals("Sent", MessageAlertCards.ActionKind.Custom("Refund").receiptLead)
        val alert = MessageAlertCards.parse(toolCall(s("app" to "Sentry", "title" to "Error spike", "body" to "TypeError in sync worker")))!!
        assertEquals("Error spike\nTypeError in sync worker", alert.copyableText)
        for ((action, word) in listOf(MessageAlertCards.ActionKind.Investigate to "Investigate", MessageAlertCards.ActionKind.FollowUp to "Follow up",
            MessageAlertCards.ActionKind.Custom("Refund") to "Refund")) {
            assertEquals(word, MessageAlertCards.bubbleWords(MessageAlertCards.replyMessage(alert.copy(action = action), "")))
        }
        val event = MessageAlertCards.parse(toolCall(s("app" to "Google Calendar", "event" to "Design review", "type" to "message", "body" to "Starts in 10 min"), name = "calendar_alert"))!!
        assertEquals("Design review", event.title)
        assertTrue(event.badge.isEmpty())
    }

    @Test fun aRelativeTimeGivesWayToTheMessagesOwnOnceStale() {
        val sent = 1_700_000_000.0
        assertEquals("5m ago", shownWhen("5m ago", sent, sent + 600, ZoneOffset.UTC))
        assertEquals("11:03 AM", shownWhen("11:03 AM", sent, sent + 86_400, ZoneOffset.UTC))
        assertTrue(shownWhen("5m ago", sent, sent + 7200, ZoneOffset.UTC) != "5m ago")
    }
}
