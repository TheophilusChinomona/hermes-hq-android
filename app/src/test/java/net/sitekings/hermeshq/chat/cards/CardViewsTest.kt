package net.sitekings.hermeshq.chat.cards

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.chat.cards.AlertCardView
import net.sitekings.hermeshq.ui.chat.cards.AskCardView
import net.sitekings.hermeshq.ui.chat.cards.CardBoard
import net.sitekings.hermeshq.ui.chat.cards.CardStrip
import net.sitekings.hermeshq.ui.chat.cards.DraftCardView
import net.sitekings.hermeshq.ui.chat.cards.LocalCards
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** [cards] The three cards drawn with a board: each tap sends the iPhone's wire words or opens the strip over the field. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h1600dp-xxhdpi")
class CardViewsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val ask = AskCards.parse(Part.Tool("c1", AskCards.TOOL, buildJsonObject {
        put("question", "Start with the pilot group?"); put("app", "Slack"); put("from", "Riley Park"); put("where", "DM")
        put("quote", "Ready to go live. Start with the pilot group?")
        put("choices", buildJsonArray { add(JsonPrimitive("Yes")); add(JsonPrimitive("Not yet")) }); put("recommended", 0)
        put("replies", buildJsonArray { add(JsonPrimitive("Yes, pilot group first.")); add(JsonPrimitive("")) })
        put("reply_to", buildJsonObject { put("app", "Slack"); put("to", "Riley Park") })
    }.toString()))!!
    private val draft = DraftCards.draft(Part.Tool("c2", DraftCards.TOOL, buildJsonObject {
        put("app", "Gmail"); put("to", "team@example.com"); put("subject", "Launch moves to Thursday"); put("body", "Hi all,\n\nThe launch moves to Thursday.")
    }.toString()))!!
    private val alert = MessageAlertCards.parse(Part.Tool("c3", MessageAlertCards.TOOL, JsonObject(mapOf(
        "app" to JsonPrimitive("Sentry"), "title" to JsonPrimitive("Error spike"), "body" to JsonPrimitive("TypeError in sync worker"),
        "action" to JsonPrimitive("investigate"), "url" to JsonPrimitive("https://example.com/issues/1"),
    )).toString()))!!

    @Test fun eachTapSendsTheWireOrOpensTheStrip() {
        val sent = ArrayList<String>()
        var strip: CardStrip? = null
        val board = CardBoard(send = { sent += it }, open = {}, openStrip = { strip = it }, closeStrip = { strip = null }, activeStrip = { strip?.rowId })
        rule.setContent {
            HermesTheme {
                CompositionLocalProvider(LocalCards provides board) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        AskCardView(ask, "m1|askc1")
                        DraftCardView(draft, "m2|draftc2")
                        AlertCardView(alert, "m3|alertc3", null)
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/shots/cards.png")

        // A choice without a ready reply answers at once.
        rule.onNodeWithText("Not yet").performClick()
        assertEquals(AskCards.choiceMessage(ask, 1), sent.last())
        // A choice with one opens it first; Send sends the reply.
        rule.onNodeWithText("Yes").performClick()
        rule.onNodeWithText("Yes, pilot group first.").assertExists()
        // "Something else…" opens the strip titled with the question.
        rule.onNodeWithText("Something else…").performClick()
        assertEquals("Answering: Start with the pilot group?", strip?.title)
        strip!!.submit("Only the leads.")
        assertEquals(AskCards.otherMessage(ask, "Only the leads."), sent.last())
        strip = null
        // The draft: Edit opens a saving strip; its words go back onto the card, and Send carries them.
        rule.onNodeWithText("Edit", useUnmergedTree = true).performClick()
        assertTrue(strip?.saves == true && strip?.title == "Editing Draft")
        strip!!.submit("Hi all,\n\nThursday it is.")
        strip = null
        rule.waitForIdle()
        rule.onNodeWithText("Send", useUnmergedTree = true).performClick()
        assertEquals(DraftCards.sendMessage(draft, "Hi all,\n\nThursday it is."), sent.last())
        // The alert: Investigate asks at once.
        rule.onNodeWithText("Investigate", useUnmergedTree = true).performClick()
        assertEquals(MessageAlertCards.replyMessage(alert, ""), sent.last())
        rule.onRoot().captureRoboImage("build/shots/cards-after.png")
    }
}
