package net.sitekings.hermeshq.chat.cards

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** [shopping] The iPhone's Tests/Shopping/ShoppingCardsTests.swift vectors: ids, parsing, answer messages, bubble words, states. */
class ShoppingCardsTest {
    private val us = Locale.US
    private fun s(v: String) = JsonPrimitive(v)
    private fun n(v: Number) = JsonPrimitive(v)
    private fun obj(vararg p: Pair<String, JsonElement>) = JsonObject(mapOf(*p))
    private fun arr(vararg e: JsonElement) = JsonArray(e.toList())

    private fun product(title: String = "Trail Runner 2", store: String? = "Example Outfitters", url: String? = "https://example.com/p/trail-runner-2",
                        price: JsonElement? = n(129.99), extra: Map<String, JsonElement> = emptyMap()): JsonElement {
        val o = linkedMapOf<String, JsonElement>("title" to s(title))
        store?.let { o["store"] = s(it) }; url?.let { o["url"] = s(it) }; price?.let { o["price"] = it }
        o.putAll(extra)
        return JsonObject(o)
    }

    private fun call(args: Map<String, JsonElement>, name: String = ShoppingCards.PRODUCTS_TOOL, id: String = "c1", isError: Boolean = false) =
        Part.Tool(id, name, JsonObject(args).toString(), result = JsonPrimitive(""), completedAt = 1.0, isError = isError)
    private fun productsCall(products: List<JsonElement>, extra: Map<String, JsonElement> = emptyMap(), id: String = "c1") =
        call(mapOf("products" to JsonArray(products)) + extra, id = id)

    private val orderArgs: Map<String, JsonElement> = mapOf(
        "store" to s("Example Outfitters"), "total" to n(140.39), "currency" to s("USD"),
        "items" to arr(obj("title" to s("Trail Runner 2"), "detail" to s("Navy, 10"), "qty" to n(1), "price" to n(129.99)), obj("title" to s("Wool Socks"), "qty" to n(2))),
        "charges" to arr(obj("label" to s("Shipping"), "amount" to n(0)), obj("label" to s("Tax"), "amount" to n(10.4))),
        "ship_to" to obj("name" to s("Wren Example"), "address" to s("1 Demo Street")),
        "pay_with" to s("Visa ending 4242"), "arrives" to s("Fri, Nov 20"),
    )
    private fun orderCall(args: Map<String, JsonElement> = orderArgs, id: String = "o1") = call(args, ShoppingCards.ORDER_TOOL, id)
    private fun bot(calls: List<Part.Tool>, id: String = "m1") = ChatMessage(id, ChatMessage.Role.ASSISTANT, calls + Part.Text("Here you go."), rowId = 1)
    private fun you(text: String, id: String = "u1") = ChatMessage(id, ChatMessage.Role.USER, listOf(Part.Text(text)), rowId = 2)
    private fun runner() = ShoppingCards.products(productsCall(listOf(product())))!!.products.first()
    private fun order() = ShoppingCards.order(orderCall())!!

    @Test fun theIdsAreTheAddOnsOwn() {
        assertEquals("p-d6dc20a2", ShoppingCards.productId("Trail Runner 2", "Example Outfitters", "https://example.com/p/trail-runner-2"))
        assertEquals("p-d6dc20a2", ShoppingCards.productId("  Trail Runner 2\n", "Example Outfitters ", " https://example.com/p/trail-runner-2"))
        assertEquals("p-d6dc20a2", runner().id)
        val items = listOf(ShoppingCards.Item("Trail Runner 2", "", 1, null, null), ShoppingCards.Item("Wool Socks", "", 2, null, null))
        assertEquals("o-4a928c2e", ShoppingCards.orderId("Example Outfitters", 140.39, "USD", items))
        assertEquals("o-4a928c2e", order().id)
        assertNotEquals("o-4a928c2e", ShoppingCards.orderId("Example Outfitters", 140.4, "USD", items))
    }

    @Test fun aWholeProductIsRead() {
        val full = product(extra = mapOf(
            "currency" to s("EUR"), "was" to n(159.99), "image" to s("https://example.com/a.jpg"),
            "images" to arr(s("https://example.com/b.jpg"), s("https://example.com/a.jpg"), s("http://example.com/c.jpg")),
            "brand" to s("Otto Sports"), "rating" to n(4.6), "reviews" to n(1234), "badge" to s("Best value"),
            "stock" to s("preorder"), "delivery" to s("Free shipping"),
            "why" to arr(s("Wide toe box")), "caution" to arr(s("Runs small")),
            "options" to arr(obj("name" to s("Colour"), "value" to s("Navy"))),
            "specs" to arr(obj("label" to s("Weight"), "value" to s("280 g"))),
            "offers" to arr(obj("store" to s("Demo Goods"), "url" to s("https://example.com/d"), "price" to n(134)), obj("store" to s("No Link"))),
        ))
        val made = ShoppingCards.products(productsCall(listOf(full), mapOf("note" to s("This one."), "follow_ups" to arr(s("Cheaper"), n(3)))))!!
        assertEquals("This one.", made.note)
        assertEquals(listOf("Cheaper"), made.followUps)
        val p = made.products.first()
        assertEquals("EUR", p.currency); assertEquals(129.99, p.price!!, 0.0); assertEquals(159.99, p.was!!, 0.0)
        assertEquals(listOf("https://example.com/a.jpg", "https://example.com/b.jpg"), p.images)
        assertEquals("Otto Sports", p.brand); assertEquals("Best value", p.badge); assertEquals(ShoppingCards.Stock.PREORDER, p.stock); assertEquals("Free shipping", p.delivery)
        assertEquals(4.6, p.rating!!, 0.0); assertEquals(1234, p.reviews)
        assertEquals(listOf("Wide toe box"), p.why); assertEquals(listOf("Runs small"), p.caution)
        assertEquals(listOf(ShoppingCards.Option("Colour", "Navy")), p.options)
        assertEquals(listOf(ShoppingCards.Spec("Weight", "280 g")), p.specs)
        assertEquals(listOf("Demo Goods"), p.offers.map { it.store })
        assertTrue(p.buyable)
    }

    @Test fun aPartProductKeepsWhatItHas() {
        val made = ShoppingCards.products(productsCall(listOf(
            product("No Store", store = null), product("No Link", url = null), product("Plain Link", url = "http://example.com/x"),
            product("Gone", price = null, extra = mapOf("stock" to s("out"))),
            product("Odd Was", extra = mapOf("was" to n(100), "currency" to s("dollars"), "stock" to s("maybe"))),
        )))!!
        assertEquals(listOf("Gone", "Odd Was"), made.products.map { it.title })
        val gone = made.products[0]
        assertNull(gone.price); assertEquals(ShoppingCards.Stock.OUT, gone.stock); assertFalse(gone.buyable)
        assertNull(ShoppingCards.priceText(gone))
        val odd = made.products[1]
        assertNull(odd.was); assertEquals("USD", odd.currency); assertEquals(ShoppingCards.Stock.IN_STOCK, odd.stock)
        assertNull(ShoppingCards.products(productsCall(listOf(product(store = null)))))
        assertNull(ShoppingCards.products(productsCall(emptyList())))
        assertNull(ShoppingCards.products(call(mapOf("products" to s("nope")))))
        assertNull(ShoppingCards.products(call(mapOf("products" to arr(product())), name = "send_message")))
        assertNull(ShoppingCards.products(call(mapOf("products" to arr(product())), isError = true)))
        assertNull(ShoppingCards.order(call(mapOf("store" to n(1), "total" to s("x")), name = ShoppingCards.ORDER_TOOL)))
    }

    @Test fun countsAreCut() {
        val many = (1..15).map { product("Item $it", url = "https://example.com/$it") }
        val made = ShoppingCards.products(productsCall(many, mapOf("follow_ups" to JsonArray((1..5).map { s("F$it") }))))!!
        assertEquals(12, made.products.size)
        assertEquals(3, made.followUps.size)
    }

    @Test fun anOrderIsRead() {
        val o = order()
        assertEquals("Example Outfitters", o.store); assertEquals(140.39, o.total, 0.0); assertEquals("USD", o.currency)
        assertEquals(listOf(1, 2), o.items.map { it.qty }); assertEquals("Navy, 10", o.items[0].detail); assertNull(o.items[1].price)
        assertEquals(listOf(ShoppingCards.Charge("Shipping", 0.0), ShoppingCards.Charge("Tax", 10.4)), o.charges)
        assertEquals("Wren Example", o.shipName); assertEquals("Visa ending 4242", o.payWith); assertEquals("Fri, Nov 20", o.arrives)
    }

    @Test fun pricesAndRatingsRead() {
        assertEquals("$129.99", ShoppingCards.price(129.99, "USD", us))
        assertEquals("$1,234.50", ShoppingCards.price(1234.5, "USD", us))
        assertEquals("€20.00", ShoppingCards.price(20.0, "EUR", us))
        assertEquals("4.6 (1,234)", ShoppingCards.ratingText(4.6, 1234, us))
        assertEquals("4.0", ShoppingCards.ratingText(4.0, null, us))
        assertNull(ShoppingCards.ratingText(null, 12, us))
        assertNull(ShoppingCards.wasText(runner(), us))
    }

    @Test fun theAnswersAreTheSpecsMessages() {
        var p = runner()
        assertEquals("""
            [Hermes HQ shopping p-d6dc20a2: buy]
            Buy this for me: Trail Runner 2 from Example Outfitters for $129.99.
            https://example.com/p/trail-runner-2
            Check the price and that it is in stock, take it to the last step of checkout, then show me the order with order_card and wait for my answer before you pay.
        """.trimIndent(), ShoppingCards.buyMessage(p))
        p = p.copy(options = listOf(ShoppingCards.Option("Colour", "Navy"), ShoppingCards.Option("Size", "10")))
        assertTrue(ShoppingCards.buyMessage(p).contains("\nBuy this for me: Trail Runner 2 (Colour: Navy, Size: 10) from Example Outfitters for $129.99.\n"))
        assertEquals("""
            [Hermes HQ shopping p-d6dc20a2: watch stock]
            Tell me when this is back in stock: Trail Runner 2 (Colour: Navy, Size: 10) at Example Outfitters.
            https://example.com/p/trail-runner-2
            Set up a scheduled job that checks every 6 hours (use your price watch job if you have one) and tells me once when it is available, then removes the job.
        """.trimIndent(), ShoppingCards.watchStockMessage(p))
        assertEquals("""
            [Hermes HQ shopping p-d6dc20a2: watch price]
            Tell me when the price of this drops below $129.99: Trail Runner 2 at Example Outfitters.
            https://example.com/p/trail-runner-2
            Set up a scheduled job that checks every 6 hours (use your price watch job if you have one) and tells me once when it drops below $129.99, then removes the job.
        """.trimIndent(), ShoppingCards.watchPriceMessage(p))
        p = p.copy(price = null)
        assertNull(ShoppingCards.watchPriceMessage(p))
        assertFalse(ShoppingCards.buyMessage(p).contains(" for $"))
        val o = order()
        assertEquals("[Hermes HQ order o-4a928c2e: pay]\nPlace this order now: Example Outfitters, total $140.39. " +
            "Pay exactly this total. If the total on the page is different now, stop and show me a new order card.", ShoppingCards.payMessage(o))
        assertEquals("[Hermes HQ order o-4a928c2e: cancel]\nDon't place this order. Nothing should be charged.", ShoppingCards.cancelMessage(o))
    }

    @Test fun yourBubbleReadsShort() {
        val p = runner().copy(title = "Gift from the Hills", options = listOf(ShoppingCards.Option("Colour", "Navy")))
        assertEquals("Buy: Trail Runner 2", ShoppingCards.bubbleWords(ShoppingCards.buyMessage(runner())))
        assertEquals("Buy: Gift from the Hills (Colour: Navy)", ShoppingCards.bubbleWords(ShoppingCards.buyMessage(p)))
        assertEquals("Notify me: Trail Runner 2", ShoppingCards.bubbleWords(ShoppingCards.watchStockMessage(runner())))
        assertEquals("Notify me of a price drop: Trail Runner 2", ShoppingCards.bubbleWords(ShoppingCards.watchPriceMessage(runner())!!))
        assertEquals("Pay $140.39", ShoppingCards.bubbleWords(ShoppingCards.payMessage(order())))
        assertEquals("Cancel order", ShoppingCards.bubbleWords(ShoppingCards.cancelMessage(order())))
        assertNull(ShoppingCards.bubbleWords("Buy this for me: a thing"))
        assertNull(ShoppingCards.bubbleWords("Please [Hermes HQ order o-4a928c2e: pay]"))
        assertEquals("Buy", ShoppingCards.bubbleWords("[Hermes HQ shopping p-d6dc20a2: buy]"))
        // The shared bubble path reads them too.
        assertEquals("Pay $140.39", CardWire.bubbleWords(ShoppingCards.payMessage(order())))
        assertTrue(CardWire.isAnswer(ShoppingCards.payMessage(order())))
    }

    @Test fun anOrderCardsStateIsReadFromTheChat() {
        val o = order()
        val card = bot(listOf(orderCall()))
        assertEquals(mapOf("o1" to ShoppingCards.OrderState.WAITING), ShoppingCards.answers(listOf(card)).orderStates)
        assertEquals(mapOf("o1" to ShoppingCards.OrderState.APPROVED), ShoppingCards.answers(listOf(card, you(ShoppingCards.payMessage(o)))).orderStates)
        assertEquals(mapOf("o1" to ShoppingCards.OrderState.CANCELLED), ShoppingCards.answers(listOf(card, you(ShoppingCards.cancelMessage(o)))).orderStates)
        val second = bot(listOf(orderCall(orderArgs + ("total" to n(145.79)), id = "o2")), id = "m2")
        assertEquals(mapOf("o1" to ShoppingCards.OrderState.REPLACED, "o2" to ShoppingCards.OrderState.WAITING), ShoppingCards.answers(listOf(card, second)).orderStates)
        assertEquals(mapOf("o1" to ShoppingCards.OrderState.CANCELLED, "o2" to ShoppingCards.OrderState.WAITING),
            ShoppingCards.answers(listOf(card, you(ShoppingCards.cancelMessage(o)), second)).orderStates)
        assertEquals(mapOf("o1" to ShoppingCards.OrderState.APPROVED), ShoppingCards.answers(listOf(card), listOf(ShoppingCards.payMessage(o))).orderStates)
        assertEquals("You approved $140.39", ShoppingCards.status(ShoppingCards.OrderState.APPROVED, o, us))
        assertEquals("Cancelled. Nothing was charged.", ShoppingCards.status(ShoppingCards.OrderState.CANCELLED, o))
        assertEquals("A newer order replaced this one", ShoppingCards.status(ShoppingCards.OrderState.REPLACED, o))
        assertNull(ShoppingCards.status(ShoppingCards.OrderState.WAITING, o))
    }

    @Test fun aProductsAsksAreReadFromTheChat() {
        val p = runner()
        val card = bot(listOf(productsCall(listOf(product()))))
        assertTrue(ShoppingCards.answers(listOf(card)).asked.isEmpty())
        val asked = ShoppingCards.answers(listOf(card, you(ShoppingCards.buyMessage(p)), you(ShoppingCards.watchPriceMessage(p)!!, id = "u2"))).asked
        assertEquals(mapOf(p.id to setOf(ShoppingCards.Ask.BUY, ShoppingCards.Ask.WATCH_PRICE)), asked)
        assertEquals("Asked to buy", ShoppingCards.askedText(setOf(ShoppingCards.Ask.BUY, ShoppingCards.Ask.WATCH_PRICE)))
        assertEquals("Watching", ShoppingCards.askedText(setOf(ShoppingCards.Ask.WATCH_STOCK)))
        assertNull(ShoppingCards.askedText(emptySet()))
        assertEquals(mapOf(p.id to setOf(ShoppingCards.Ask.WATCH_STOCK)), ShoppingCards.answers(listOf(card), listOf(ShoppingCards.watchStockMessage(p))).asked)
        val botSays = ChatMessage("m9", ChatMessage.Role.ASSISTANT, listOf(Part.Text(ShoppingCards.buyMessage(p))), rowId = 9)
        assertTrue(ShoppingCards.answers(listOf(botSays)).asked.isEmpty())
    }

    @Test fun anAnswerRightUnderItsOrderCardIsHidden() {
        val o = order()
        val messages = listOf(bot(listOf(orderCall())), you(ShoppingCards.payMessage(o)))
        assertTrue(ShoppingCards.isAdjacentAnswerEcho(messages, 1, o.id))
        val further = listOf(bot(listOf(orderCall())), you("One question first", id = "u0"), you(ShoppingCards.payMessage(o)))
        assertFalse(ShoppingCards.isAdjacentAnswerEcho(further, 2, o.id))
    }

    @Test fun theListShowsFiveThenTheRest() {
        assertEquals("7 more ›", ShoppingCards.seeAllTitle(12, false))
        assertEquals("Show Less", ShoppingCards.seeAllTitle(12, true))
    }
}
