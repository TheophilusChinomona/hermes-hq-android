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
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.chat.cards.CardBoard
import net.sitekings.hermeshq.ui.chat.cards.CardState
import net.sitekings.hermeshq.ui.chat.cards.FlightsCardView
import net.sitekings.hermeshq.ui.chat.cards.LocalCards
import net.sitekings.hermeshq.ui.chat.cards.OrderCardView
import net.sitekings.hermeshq.ui.chat.cards.ProactiveDeckView
import net.sitekings.hermeshq.ui.chat.cards.ProductsCardView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** [shopping] [travel] [proactive-deck] The product, order, flight and deck cards drawn with a board: taps send the iPhone's wire words. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h2400dp-xxhdpi")
class RichCardViewsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun done(t: Part.Tool) = t.copy(result = JsonPrimitive(""), completedAt = 1.0)
    private val productsCall = done(Part.Tool("s1", ShoppingCards.PRODUCTS_TOOL, buildJsonObject {
        putJsonArray("products") {
            add(buildJsonObject { put("title", "Trail Runner 2"); put("store", "Example Outfitters"); put("url", "https://example.com/p/trail-runner-2"); put("price", 129.99) })
        }
    }.toString()))
    private val orderCall = done(Part.Tool("s2", ShoppingCards.ORDER_TOOL, buildJsonObject {
        put("store", "Example Outfitters"); put("total", 140.39); put("currency", "USD")
        putJsonArray("items") { add(buildJsonObject { put("title", "Trail Runner 2"); put("qty", 1); put("price", 129.99) }) }
        put("pay_with", "Visa ending 4242")
    }.toString()))
    private val flightsCall = done(Part.Tool("s3", TravelCards.FLIGHTS_TOOL, buildJsonObject {
        putJsonArray("flights") {
            add(buildJsonObject { put("airline", "Example Air"); put("origin", "SFO"); put("destination", "JFK"); put("depart_time", "8:15 AM"); put("price", 348); put("url", "https://example.com/f/1") })
        }
    }.toString()))
    private val deckCall = Part.Tool("s4", ProactiveDeckCards.TOOL, "{}", result = buildJsonObject {
        put("ok", true); put("intro", "Tasks I could help with:"); put("shown", 1)
        putJsonArray("tasks") { add(buildJsonObject { put("card_id", "pt-0a1b2c3d4e"); put("title", "Draft the packing list"); put("pitch", "Nobody has a packing list yet.") }) }
    }, completedAt = 1.0)

    @Test fun eachTapSendsTheWire() {
        val sent = ArrayList<String>()
        val started = ArrayList<String>()
        val hidden = ArrayList<String>()
        val opened = ArrayList<String>()
        val board = CardBoard(send = { sent += it }, open = { opened += it.toString() }, openStrip = {}, closeStrip = {}, activeStrip = { null },
            deckHide = { hidden += it.id }, deckStart = { started += it })
        val msg = ChatMessage("m1", ChatMessage.Role.ASSISTANT, listOf(productsCall, orderCall, flightsCall, deckCall))
        board.state = CardState.of(listOf(msg), emptyList())
        val products = ShoppingCards.products(productsCall)!!
        val order = ShoppingCards.order(orderCall)!!
        val flights = TravelCards.flights(flightsCall)!!
        val deck = ProactiveDeckCards.parse(deckCall)!!
        rule.setContent {
            HermesTheme {
                CompositionLocalProvider(LocalCards provides board) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        ProductsCardView(products, "m1|shops1", "m1")
                        OrderCardView(order, "m1|orders2", "s2", running = false)
                        FlightsCardView(flights, "m1|flightss3", "m1", "s3")
                        ProactiveDeckView(deck, ProactiveDeckCards.rowId("m1", "s4"))
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/shots/rich-cards.png")

        rule.onNodeWithText("Buy").performScrollTo().performClick()
        assertEquals(ShoppingCards.buyMessage(products.products[0]), sent.last())
        rule.onNodeWithText("Pay $140.39").performScrollTo().performClick()
        assertEquals(ShoppingCards.payMessage(order), sent.last())
        rule.onNodeWithText("Order at Example Outfitters").assertExists()
        rule.onNodeWithText("Example Air", substring = true).performScrollTo().performClick()
        assertTrue(board.travelPage != null)
        rule.onNodeWithText("Hide").performScrollTo().performClick()
        assertEquals(listOf("pt-0a1b2c3d4e"), hidden)
        rule.onNodeWithText("Start").performScrollTo().performClick()
        assertEquals(listOf(ProactiveDeckCards.startMessage(deck.tasks[0])), started)
        assertTrue(opened.isEmpty())
    }
}
