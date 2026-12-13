package net.sitekings.hermeshq.chat.cards

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URI
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/**
 * [shopping] Product cards and the order card, ported from the iPhone's HermesKit/Shopping/ShoppingCards.swift: two
 * tools of the Hermes HQ add-on, `show_products` and `order_card`, whose arguments the app draws as cards. The tools
 * wait for nothing: the card is the tool call, and what you tap goes back as an ordinary message whose first line names
 * the product or the order:
 *
 *     [Hermes HQ shopping p-1a2b3c4d: buy]
 *     Buy this for me: Trail Runner 2 (Colour: Navy) from Example Outfitters for $129.99.
 *     https://example.com/p/trail-runner-2
 *     Check the price and that it is in stock, …
 *
 *     [Hermes HQ order o-1a2b3c4d: pay]
 *     Place this order now: Example Outfitters, total $140.39. Pay exactly this total. …
 *
 * Everything here reads the transcript alone. Ids are made from the call's own words (the add-on makes the same ones).
 * Parsing is lenient: a wrong value is left out and a product without its title, store or link is dropped.
 */
object ShoppingCards {
    const val PRODUCTS_TOOL = "show_products"
    const val ORDER_TOOL = "order_card"
    val TOOLS = setOf(PRODUCTS_TOOL, ORDER_TOOL)

    const val MAX_PRODUCTS = 12; const val MAX_IMAGES = 8; const val MAX_WHY = 3; const val MAX_CAUTION = 2
    const val MAX_OPTIONS = 4; const val MAX_SPECS = 8; const val MAX_OFFERS = 5; const val MAX_FOLLOW_UPS = 3
    const val MAX_ITEMS = 20; const val MAX_CHARGES = 6

    // ---- Models ----

    enum class Stock(val raw: String) { IN_STOCK("in"), OUT("out"), PREORDER("preorder"), BACKORDER("backorder") }

    data class Option(val name: String, val value: String)
    data class Spec(val label: String, val value: String)

    /** The same product at another store (Where to Buy). */
    data class Offer(val store: String, val url: String, val price: Double?, val was: Double?, val stock: Stock, val delivery: String)

    data class Product(
        val id: String,
        val title: String,
        val store: String,
        val url: String,
        val price: Double?,
        val currency: String,
        /** The list price, only when above [price]. */
        val was: Double?,
        /** The main photo first, then the others (https only). */
        val images: List<String>,
        val brand: String,
        val rating: Double?,
        val reviews: Int?,
        val badge: String,
        val stock: Stock,
        val delivery: String,
        val why: List<String>,
        val caution: List<String>,
        val options: List<Option>,
        val specs: List<Spec>,
        val offers: List<Offer>,
    ) {
        val image: String? get() = images.firstOrNull()
        /** The page's main button is Buy (Notify Me when out of stock). */
        val buyable: Boolean get() = stock != Stock.OUT
    }

    data class Products(val note: String, val products: List<Product>, val followUps: List<String>)

    data class Item(
        val title: String,
        val detail: String,
        val qty: Int,
        val price: Double?,
        val image: String?,
        val url: String? = null,
        val options: List<Option> = emptyList(),
    )

    data class Charge(val label: String, val amount: Double)

    data class Order(
        val id: String,
        val store: String,
        val site: String?,
        val items: List<Item>,
        val charges: List<Charge>,
        val total: Double,
        val currency: String,
        val shipName: String,
        val shipAddress: String,
        val payWith: String,
        val arrives: String,
        val note: String,
        /** A payment service's page where you approve this payment (`approve_url`): Pay becomes Approve in Link. */
        val approveUrl: String? = null,
    ) {
        /** "Link" or "PayPal" (an [approveUrl] is only ever kept for a service it names). */
        val approveService: String? get() = approveUrl?.let { PaymentApproval.service(it) }
        /** Checkout runs through Shop Pay ("Shop Pay · Visa ····4242", "Shop Pay"). */
        val isShopPay: Boolean get() = payWith.lowercase().let { it.contains("shop pay") || it.contains("shoppay") }
    }

    // ---- The calls ----

    private fun args(t: Part.Tool, name: String): JsonObject? {
        if (t.toolName != name || t.isError) return null
        return CardText.args(t)
    }

    /** The products a `show_products` call holds; nil when it isn't one, it failed, or no product has a title, a store and a link. */
    fun products(t: Part.Tool): Products? = args(t, PRODUCTS_TOOL)?.let(::products)

    fun products(args: JsonObject): Products? {
        val list = (CardText.arr(args["products"]) ?: emptyList()).mapNotNull { CardText.obj(it)?.let(::product) }
        if (list.isEmpty()) return null
        val follow = strings(args["follow_ups"] ?: args["followUps"], MAX_FOLLOW_UPS, 60)
        return Products(text(args["note"], 200), list.take(MAX_PRODUCTS), follow)
    }

    fun product(o: JsonObject): Product? {
        val title = trimmed(o["title"]); val store = trimmed(o["store"]); val link = trimmed(o["url"])
        if (title.isEmpty() || store.isEmpty()) return null
        val url = https(link) ?: return null
        val price = nonNegativeAmount(o["price"])
        val images = ArrayList<String>()
        for (v in listOf(o["image"]) + (CardText.arr(o["images"]) ?: emptyList())) {
            https(trimmed(v))?.let { if (it !in images) images += it }
        }
        val rating = amount(o["rating"])?.let { minOf(5.0, maxOf(0.0, it)) }
        val reviews = amount(o["reviews"])?.let { if (it >= 0 && it < 1e12) it.toLong().coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else null }
        return Product(
            id = productId(title, store, link), title = cut(title, 160), store = cut(store, 60), url = url,
            price = price, currency = currency(o["currency"]), was = above(nonNegativeAmount(o["was"]), price),
            images = images.take(1 + MAX_IMAGES), brand = text(o["brand"], 60), rating = rating, reviews = reviews,
            badge = text(o["badge"], 24), stock = stock(o["stock"]), delivery = text(o["delivery"], 80),
            why = strings(o["why"], MAX_WHY, 120), caution = strings(o["caution"], MAX_CAUTION, 120),
            options = pairs(o["options"], "name", "value", MAX_OPTIONS).map { Option(it.first, it.second) },
            specs = pairs(o["specs"], "label", "value", MAX_SPECS).map { Spec(it.first, it.second) },
            offers = (CardText.arr(o["offers"]) ?: emptyList()).mapNotNull { CardText.obj(it)?.let(::offer) }.take(MAX_OFFERS),
        )
    }

    fun offer(o: JsonObject): Offer? {
        val store = trimmed(o["store"])
        if (store.isEmpty()) return null
        val url = https(trimmed(o["url"])) ?: return null
        val price = nonNegativeAmount(o["price"])
        return Offer(cut(store, 60), url, price, above(nonNegativeAmount(o["was"]), price), stock(o["stock"]), text(o["delivery"], 80))
    }

    /** The order an `order_card` call holds; nil when it isn't one, it failed, or it lacks a store, an item or the total. */
    fun order(t: Part.Tool): Order? = args(t, ORDER_TOOL)?.let(::order)

    fun order(o: JsonObject): Order? {
        val store = trimmed(o["store"])
        if (store.isEmpty()) return null
        val total = positiveAmount(o["total"]) ?: return null
        val items = (CardText.arr(o["items"]) ?: emptyList()).mapNotNull { v ->
            val i = CardText.obj(v) ?: return@mapNotNull null
            val title = trimmed(i["title"])
            if (title.isEmpty()) return@mapNotNull null
            val opts = pairs(i["options"], "name", "value", MAX_OPTIONS).map { Option(it.first, it.second) }
            Item(title, text(i["detail"], 120), quantity(i["qty"]), nonNegativeAmount(i["price"]), https(trimmed(i["image"])), https(trimmed(i["url"])), opts)
        }
        if (items.isEmpty()) return null
        val kept = items.take(MAX_ITEMS)
        val charges = (CardText.arr(o["charges"]) ?: emptyList()).mapNotNull { v ->
            val c = CardText.obj(v) ?: return@mapNotNull null
            val amount = amount(c["amount"]) ?: return@mapNotNull null
            val label = trimmed(c["label"])
            if (label.isEmpty()) null else Charge(cut(label, 40), amount)
        }
        val ship = CardText.obj(o["ship_to"]) ?: CardText.obj(o["shipTo"]) ?: JsonObject(emptyMap())
        val code = currency(o["currency"])
        return Order(
            id = orderId(store, total, code, kept), store = cut(store, 60), site = https(trimmed(o["site"])), items = kept,
            charges = charges.take(MAX_CHARGES), total = total, currency = code, shipName = text(ship["name"], 80),
            shipAddress = text(ship["address"], 200), payWith = text(o["pay_with"] ?: o["payWith"], 60), arrives = text(o["arrives"], 60),
            note = text(o["note"], 160), approveUrl = approvalPage(trimmed(o["approve_url"] ?: o["approveUrl"])),
        )
    }

    /** An `approve_url` the card may open: a public https page on an exact vetted payment host and path; else nil. */
    fun approvalPage(text: String): String? {
        if (text.any(CardText::isWhiteSpace)) return null
        val url = https(text) ?: return null
        return url.takeIf { PaymentApproval.service(it) != null }
    }

    /** Every product shown by `show_products` across [messages] (newest last). */
    fun catalogProducts(messages: List<ChatMessage>): List<Product> =
        messages.filter { it.role == ChatMessage.Role.ASSISTANT }.flatMap { m -> CardText.tools(m).mapNotNull(::products).flatMap { it.products } }

    /**
     * The product page an order line opens, with the line's own options and price: the shown product with the line's
     * link; the shown product of that name from that store; a page made from the line's own link; a shown product of
     * that name when the order names no store. The order's `site` is its checkout, never a line's page.
     */
    fun product(item: Item, order: Order, history: List<Product> = emptyList()): Product? {
        val selected = parsedOptions(item)
        if (item.url != null) history.lastOrNull { it.url == item.url }?.let { return applying(selected, item, it) }
        fun norm(s: String) = CardText.trim(s).lowercase()
        val normTitle = norm(item.title); val normStore = norm(order.store)
        if (normTitle.isNotEmpty()) {
            history.lastOrNull { norm(it.title) == normTitle && norm(it.store) == normStore }?.let { found ->
                val p = applying(selected, item, found)
                return if (item.url != null) p.copy(url = item.url) else p
            }
            if (item.url == null) history.lastOrNull { norm(it.title) == normTitle && (normStore.isEmpty() || norm(it.store).isEmpty()) }
                ?.let { return applying(selected, item, it) }
        }
        val url = item.url ?: return null
        return Product(
            id = productId(item.title, order.store, url), title = cut(item.title, 160), store = order.store, url = url, price = item.price,
            currency = order.currency, was = null, images = listOfNotNull(item.image), brand = "", rating = null, reviews = null, badge = "",
            stock = Stock.IN_STOCK, delivery = order.arrives, why = emptyList(), caution = emptyList(), options = selected, specs = emptyList(),
            offers = emptyList(),
        )
    }

    /** Indices of items in [order] that can open a product page. */
    fun openableItemIndices(order: Order, history: List<Product>): Set<Int> =
        order.items.indices.filter { product(order.items[it], order, history) != null }.toSet()

    private fun applying(options: List<Option>, item: Item, base: Product): Product {
        var copy = base
        if (options.isNotEmpty()) copy = copy.copy(options = options)
        item.price?.let { copy = copy.copy(price = it) }
        item.image?.let { img -> if (img !in copy.images) copy = copy.copy(images = listOf(img) + copy.images) }
        return copy
    }

    /** The line's options, or its detail split ("Navy, M" / "Color: Navy, Size: M"). */
    private fun parsedOptions(item: Item): List<Option> {
        if (item.options.isNotEmpty()) return item.options
        if (item.detail.isEmpty()) return emptyList()
        val parts = item.detail.split(",").map(CardText::trim).filter { it.isNotEmpty() }
        return parts.take(MAX_OPTIONS).mapIndexed { idx, part ->
            val colon = part.indexOf(':')
            if (colon >= 0) {
                val k = CardText.trimSpaces(part.substring(0, colon)); val v = CardText.trimSpaces(part.substring(colon + 1))
                if (k.isNotEmpty() && v.isNotEmpty()) return@mapIndexed Option(k, v)
            }
            Option(if (idx == 0) "Option" else "Detail", part)
        }
    }

    // ---- Ids (both sides compute them) ----

    /** "p-" and the first 8 hex digits of SHA-256 over `title\nstore\nurl`, each trimmed. */
    fun productId(title: String, store: String, url: String): String = "p-" + CardText.hash8(listOf(title, store, url).joinToString("\n") { CardText.trim(it) })

    /** "o-" and the first 8 hex digits of SHA-256 over `store\ntotal\ncurrency\n` and each item's `qty x title` (the total as "140.39"). */
    fun orderId(store: String, total: Double, currency: String, items: List<Item>): String {
        val head = listOf(CardText.trim(store), twoDecimals(total), CardText.trim(currency)).joinToString("\n")
        val lines = items.joinToString("\n") { "${it.qty} x ${CardText.trim(it.title)}" }
        return "o-" + CardText.hash8(head + "\n" + lines)
    }

    /** C's `%.2f`: the double's exact value, rounded half to even. */
    internal fun twoDecimals(v: Double): String = BigDecimal(v).setScale(2, RoundingMode.HALF_EVEN).toPlainString()

    // ---- Reading values ----

    private fun trimmed(v: JsonElement?): String = CardText.trimmed(v)
    internal fun cut(text: String, max: Int): String = if (CardText.count(text) <= max) text else CardText.trimSpaces(CardText.prefix(text, max - 1)) + "…"
    /** A one-line string of at most [max] characters (line breaks become spaces). */
    private fun text(v: JsonElement?, max: Int): String = cut(CardText.lines(trimmed(v)).joinToString(" "), max)

    private fun strings(v: JsonElement?, max: Int, length: Int): List<String> {
        val items = CardText.arr(v) ?: (CardText.str(v)?.let { listOf(JsonPrimitive(it)) } ?: emptyList())
        return items.map { text(it, length) }.filter { it.isNotEmpty() }.take(max)
    }

    private fun pairs(v: JsonElement?, a: String, b: String, max: Int): List<Pair<String, String>> =
        (CardText.arr(v) ?: emptyList()).mapNotNull { item ->
            val o = CardText.obj(item) ?: return@mapNotNull null
            val x = text(o[a], 40); val y = text(o[b], 80)
            if (x.isEmpty() || y.isEmpty()) null else x to y
        }.take(max)

    private val DECIMAL = Regex("^[+-]?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?$")

    /** A plain decimal as Swift's `Double(String)` reads one; nil for anything else. */
    internal fun decimal(s: String): Double? = if (DECIMAL.matches(s)) s.toDoubleOrNull() else null

    /** A number, or a plain numeric string ("129.99", "1,299.00"); never NaN, infinite or past 1e12. */
    private fun amount(v: JsonElement?): Double? {
        val p = v as? JsonPrimitive ?: return null
        if (p is kotlinx.serialization.json.JsonNull) return null
        val n = if (p.isString) decimal(CardText.trimSpaces(p.content).replace(",", "")) else p.content.toDoubleOrNull()
        return n?.takeIf { it.isFinite() && kotlin.math.abs(it) < 1e12 }
    }

    private fun nonNegativeAmount(v: JsonElement?): Double? = amount(v)?.takeIf { it >= 0 }
    private fun positiveAmount(v: JsonElement?): Double? = amount(v)?.takeIf { it > 0 }
    private fun above(was: Double?, price: Double?): Double? = if (was != null && price != null && was > price) was else null
    private fun quantity(v: JsonElement?): Int { val n = amount(v) ?: return 1; return if (n < 1) 1 else minOf(n, 999.0).toInt() }

    private fun currency(v: JsonElement?): String {
        val code = trimmed(v).uppercase()
        return if (code.length == 3 && code.all { it in 'A'..'Z' }) code else "USD"
    }

    private fun stock(v: JsonElement?): Stock { val raw = trimmed(v).lowercase(); return Stock.entries.firstOrNull { it.raw == raw } ?: Stock.IN_STOCK }

    private fun https(text: String): String? = CardText.https(text)?.let { text }

    // ---- Words ----

    /** The locale the bot reads prices in (the messages); the cards use the person's own. */
    val MESSAGE_LOCALE: Locale = Locale.US

    /** "$129.99" (in [locale]'s way of writing [currency]); [display]: a whole amount drops its ".00" ("$348"). */
    fun price(amount: Double, currency: String, locale: Locale = Locale.getDefault(), display: Boolean = false): String {
        val cur = runCatching { Currency.getInstance(currency) }.getOrNull() ?: return String.format(Locale.US, "%.2f %s", amount, currency)
        val f = NumberFormat.getCurrencyInstance(locale).apply {
            this.currency = cur
            roundingMode = RoundingMode.HALF_EVEN
            if (display && amount == Math.rint(amount)) { minimumFractionDigits = 0; maximumFractionDigits = 0 }
        }
        return f.format(amount)
    }

    fun priceText(p: Product, locale: Locale = Locale.getDefault(), display: Boolean = false): String? = p.price?.let { price(it, p.currency, locale, display) }
    fun wasText(p: Product, locale: Locale = Locale.getDefault(), display: Boolean = false): String? = p.was?.let { price(it, p.currency, locale, display) }

    /** "4.6 (1,234)", "4.6", or nil without a rating. */
    fun ratingText(rating: Double?, reviews: Int?, locale: Locale = Locale.getDefault()): String? {
        rating ?: return null
        val stars = NumberFormat.getNumberInstance(locale).apply { minimumFractionDigits = 1; maximumFractionDigits = 1; roundingMode = RoundingMode.HALF_EVEN }.format(rating)
        if (reviews == null || reviews <= 0) return stars
        return "$stars (${NumberFormat.getIntegerInstance(locale).format(reviews)})"
    }

    fun stockText(stock: Stock): String? = when (stock) {
        Stock.IN_STOCK -> null
        Stock.OUT -> "Out of stock"
        Stock.PREORDER -> "Pre-order"
        Stock.BACKORDER -> "Back-ordered"
    }

    /** "Colour: Navy, Size: M", empty when the bot named none. */
    fun optionsText(p: Product): String = p.options.joinToString(", ") { "${it.name}: ${it.value}" }

    fun totalText(o: Order, locale: Locale = Locale.getDefault(), display: Boolean = false): String = price(o.total, o.currency, locale, display)

    // ---- The answers ----

    enum class Ask(val raw: String) { BUY("buy"), WATCH_STOCK("watch stock"), WATCH_PRICE("watch price") }
    enum class OrderAnswer(val raw: String) { PAY("pay"), CANCEL("cancel") }

    /** EXPIRED: left waiting past [LAPSE]; the add-on has lapsed it, so a Pay now would place nothing. */
    enum class OrderState { WAITING, APPROVED, CANCELLED, REPLACED, EXPIRED }

    /** How long an order card waits for Pay (the add-on's LAPSE), in seconds. */
    const val LAPSE = 24 * 60 * 60.0

    private const val WATCH_JOB = "Set up a scheduled job that checks every 6 hours (use your price watch job if you have one)"

    private fun named(p: Product): String = optionsText(p).let { if (it.isEmpty()) p.title else "${p.title} ($it)" }

    /** What Buy sends. */
    fun buyMessage(p: Product): String {
        val cost = priceText(p, MESSAGE_LOCALE)?.let { " for $it" } ?: ""
        return listOf(
            "[Hermes HQ shopping ${p.id}: buy]",
            "Buy this for me: ${named(p)} from ${p.store}$cost.",
            p.url,
            "Check the price and that it is in stock, take it to the last step of checkout, then show me the order with " +
                "order_card and wait for my answer before you pay.",
        ).joinToString("\n")
    }

    /** What Notify Me (out of stock) sends. */
    fun watchStockMessage(p: Product): String = listOf(
        "[Hermes HQ shopping ${p.id}: watch stock]",
        "Tell me when this is back in stock: ${named(p)} at ${p.store}.",
        p.url,
        "$WATCH_JOB and tells me once when it is available, then removes the job.",
    ).joinToString("\n")

    /** What Notify Me of a Price Drop sends; nil for a product without a price. */
    fun watchPriceMessage(p: Product): String? {
        val cost = priceText(p, MESSAGE_LOCALE) ?: return null
        return listOf(
            "[Hermes HQ shopping ${p.id}: watch price]",
            "Tell me when the price of this drops below $cost: ${p.title} at ${p.store}.",
            p.url,
            "$WATCH_JOB and tells me once when it drops below $cost, then removes the job.",
        ).joinToString("\n")
    }

    fun message(ask: Ask, p: Product): String? = when (ask) {
        Ask.BUY -> buyMessage(p)
        Ask.WATCH_STOCK -> watchStockMessage(p)
        Ask.WATCH_PRICE -> watchPriceMessage(p)
    }

    private const val APPROVE_LEAD = "Approve this order"

    /** What Pay sends; with an approval page, Approve's words (the same answer, but the approval is under way at the service). */
    fun payMessage(o: Order): String {
        val total = totalText(o, MESSAGE_LOCALE)
        if (o.approveUrl == null) {
            return "[Hermes HQ order ${o.id}: pay]\nPlace this order now: ${o.store}, total $total. " +
                "Pay exactly this total. If the total on the page is different now, stop and show me a new order card."
        }
        val at = o.approveService?.let { " in $it" } ?: ""
        return "[Hermes HQ order ${o.id}: pay]\n$APPROVE_LEAD$at: ${o.store}, total $total. " +
            "I'm approving it${if (at.isEmpty()) " now" else "$at now"}. Once it says approved, place the order at exactly this total."
    }

    /** What Cancel sends. */
    fun cancelMessage(o: Order): String = "[Hermes HQ order ${o.id}: cancel]\nDon't place this order. Nothing should be charged."

    const val PRODUCT_LEAD = "[Hermes HQ shopping "
    const val ORDER_LEAD = "[Hermes HQ order "
    private val PRODUCT_MARK = Regex("""^\s*\[Hermes HQ shopping (p-[0-9a-f]{8}): (buy|watch stock|watch price)\]""")
    private val ORDER_MARK = Regex("""^\s*\[Hermes HQ order (o-[0-9a-f]{8}): (pay|cancel)\]""")

    /** The product a message of yours asks about, and what it asks. */
    fun productAnswer(text: String): Pair<String, Ask>? {
        if (!CardText.dropLeadingWhite(text).startsWith(PRODUCT_LEAD)) return null
        val g = PRODUCT_MARK.find(text) ?: return null
        return g.groupValues[1] to (Ask.entries.firstOrNull { it.raw == g.groupValues[2] } ?: return null)
    }

    /** The order a message of yours answers, and how. */
    fun orderAnswer(text: String): Pair<String, OrderAnswer>? {
        if (!CardText.dropLeadingWhite(text).startsWith(ORDER_LEAD)) return null
        val g = ORDER_MARK.find(text) ?: return null
        return g.groupValues[1] to (OrderAnswer.entries.firstOrNull { it.raw == g.groupValues[2] } ?: return null)
    }

    /** Whether `messages[index]` answers (Pay / Cancel) an order card in the reply right above it: the card's foot is the receipt. */
    fun isAdjacentAnswerEcho(messages: List<ChatMessage>, index: Int, orderId: String): Boolean {
        var scan = index - 1
        while (scan >= 0 && messages[scan].role == ChatMessage.Role.SYSTEM) scan--
        if (scan < 0 || messages[scan].role != ChatMessage.Role.ASSISTANT) return false
        return CardText.tools(messages[scan]).any { it.toolName == ORDER_TOOL && order(it)?.id == orderId }
    }

    /** Your bubble's words for an answer (the card above shows the rest): "Buy: Trail Runner 2", "Pay $140.39". */
    fun bubbleWords(text: String): String? {
        orderAnswer(text)?.let { (_, answer) ->
            if (answer != OrderAnswer.PAY) return "Cancel order"
            val line = secondLine(text)
            if (line.startsWith(APPROVE_LEAD)) {
                var words = "Approve"
                val rest = line.substring(APPROVE_LEAD.length)
                val colon = rest.indexOf(':')
                if (rest.startsWith(" in ") && colon >= 0) {
                    val service = CardText.trimSpaces(rest.substring(4, colon))
                    if (service.isNotEmpty()) words += " in $service"
                }
                val at = line.lastIndexOf(", total ")
                if (at >= 0) {
                    val tail = line.substring(at + ", total ".length)
                    val stop = tail.indexOf(". ")
                    val total = if (stop >= 0) tail.substring(0, stop) else tail
                    if (total.isNotEmpty()) words += " · $total"
                }
                return words
            }
            val at = line.lastIndexOf(", total ")
            if (at >= 0) {
                val rest = line.substring(at + ", total ".length)
                val stop = rest.indexOf(". Pay exactly")
                val total = if (stop >= 0) rest.substring(0, stop) else rest
                if (total.isNotEmpty()) return "Pay $total"
            }
            return "Pay"
        }
        val (_, ask) = productAnswer(text) ?: return null
        val line = secondLine(text)
        return when (ask) {
            Ask.BUY -> between(line, "Buy this for me: ", " from ")?.let { "Buy: $it" } ?: "Buy"
            Ask.WATCH_STOCK -> between(line, "Tell me when this is back in stock: ", " at ")?.let { "Notify me: $it" } ?: "Notify me"
            Ask.WATCH_PRICE -> {
                val colon = line.indexOf(": ")
                if (colon < 0) "Notify me of a price drop"
                else between(line.substring(colon + 2), "", " at ")?.let { "Notify me of a price drop: $it" } ?: "Notify me of a price drop"
            }
        }
    }

    private fun secondLine(text: String): String = CardText.trim(text).split("\n").getOrNull(1) ?: ""

    /** What lies after [lead] and before the last [end] of [line]. */
    private fun between(line: String, lead: String, end: String): String? {
        if (!line.startsWith(lead)) return null
        val stop = line.lastIndexOf(end)
        if (stop < lead.length) return null
        return CardText.trimSpaces(line.substring(lead.length, stop)).ifEmpty { null }
    }

    /** Everything the chat's own messages say about its cards. */
    data class Answers(
        /** Product id → what you asked for it. */
        val asked: Map<String, Set<Ask>> = emptyMap(),
        /** Order id → your latest answer across the chat. */
        val orders: Map<String, OrderAnswer> = emptyMap(),
        /** Order call id → how its card stands. */
        val orderStates: Map<String, OrderState> = emptyMap(),
        /** Products shown by `show_products` when the chat also has an order card. */
        val catalogProducts: List<Product> = emptyList(),
        /** How many messages of yours the chat holds. */
        val yourMessages: Int = 0,
    )

    private class OrderCall(val callId: String, val orderId: String, var answer: OrderAnswer?, val at: Double?)

    /**
     * Every answer of the chat's messages; [queued] answers still waiting behind a running reply count too. Each order
     * answer applies to the newest matching order card drawn before it. A buy counts as asked only while it is in
     * flight: once a finished reply follows it, Buy is offered again, unless that reply's order card still waits for Pay.
     * An order card left waiting longer than [LAPSE] before [now] (seconds) is EXPIRED.
     */
    fun answers(messages: List<ChatMessage>, queued: List<String> = emptyList(), now: Double = System.currentTimeMillis() / 1000.0): Answers {
        val asked = HashMap<String, MutableSet<Ask>>()
        val orders = HashMap<String, OrderAnswer>()
        val orderCalls = ArrayList<OrderCall>()
        var buying = HashSet<String>()
        val held = ArrayList<Pair<Int, Set<String>>>()
        var yours = 0
        fun settle(ids: Set<String>) {
            for (id in ids) { asked[id]?.remove(Ask.BUY); if (asked[id]?.isEmpty() == true) asked.remove(id) }
        }
        fun read(text: String) {
            productAnswer(text)?.let { (id, ask) -> asked.getOrPut(id) { LinkedHashSet() } += ask; if (ask == Ask.BUY) buying += id }
            orderAnswer(text)?.let { (id, answer) ->
                orders[id] = answer
                orderCalls.lastOrNull { it.orderId == id }?.answer = answer
            }
        }
        for (m in messages) {
            if (m.role == ChatMessage.Role.USER) yours++
            val before = orderCalls.size
            for (p in m.parts) when {
                p is Part.Text && m.role == ChatMessage.Role.USER -> read(p.text)
                p is Part.Tool && m.role == ChatMessage.Role.ASSISTANT && p.toolName == ORDER_TOOL ->
                    order(p)?.let { orderCalls += OrderCall(p.toolCallId, it.id, null, m.timestamp) }
            }
            if (m.role == ChatMessage.Role.ASSISTANT && !CardText.streaming(m) && buying.isNotEmpty()) {
                if (orderCalls.size > before) held += (orderCalls.size - 1) to buying else settle(buying)
                buying = HashSet()
            }
        }
        queued.forEach(::read)
        val states = HashMap<String, OrderState>()
        orderCalls.forEachIndexed { i, c ->
            states[c.callId] = when (c.answer) {
                OrderAnswer.PAY -> OrderState.APPROVED
                OrderAnswer.CANCEL -> OrderState.CANCELLED
                null -> when {
                    i < orderCalls.size - 1 -> OrderState.REPLACED
                    c.at != null && now - c.at > LAPSE -> OrderState.EXPIRED
                    else -> OrderState.WAITING
                }
            }
        }
        // A Buy whose order card is settled is offered again, unless a newer Buy of it is in flight or still held.
        val keep = held.filter { states[orderCalls[it.first].callId] == OrderState.WAITING }.fold(buying as Set<String>) { a, b -> a + b.second }
        for ((call, ids) in held) if (states[orderCalls[call].callId] != OrderState.WAITING) settle(ids - keep)
        return Answers(asked.mapValues { it.value.toSet() }, orders, states, if (orderCalls.isEmpty()) emptyList() else catalogProducts(messages), yours)
    }

    /** The line a settled order card shows. */
    fun status(state: OrderState, o: Order, locale: Locale = Locale.getDefault(), display: Boolean = false): String? {
        if (state == OrderState.APPROVED) o.approveService?.let { return "Sent to $it for approval" }
        return when (state) {
            OrderState.WAITING -> null
            OrderState.APPROVED -> "You approved ${totalText(o, locale, display)}"
            OrderState.CANCELLED -> "Cancelled. Nothing was charged."
            OrderState.REPLACED -> "A newer order replaced this one"
            OrderState.EXPIRED -> "Expired. Ask for a fresh total."
        }
    }

    /** A message of yours came after [messageId]: the conversation moved on past that card. */
    fun userSpoke(messageId: String, messages: List<ChatMessage>): Boolean {
        for (m in messages.asReversed()) {
            if (m.id == messageId) return false
            if (m.role == ChatMessage.Role.USER) return true
        }
        return false
    }

    /** The quiet line on a product's page once you asked for it. */
    fun askedText(asks: Set<Ask>): String? = when {
        Ask.BUY in asks -> "Asked to buy"
        Ask.WATCH_STOCK in asks || Ask.WATCH_PRICE in asks -> "Watching"
        else -> null
    }

    // ---- The card's words ----

    /** One product's main button: Buy (Asked to buy), or Notify Me (Watching) when it is out of stock. */
    fun buttonTitle(p: Product, asks: Set<Ask>): Triple<String, Ask, Boolean> =
        if (p.buyable) (if (Ask.BUY in asks) Triple("Asked to buy", Ask.BUY, true) else Triple("Buy", Ask.BUY, false))
        else (if (Ask.WATCH_STOCK in asks) Triple("Watching", Ask.WATCH_STOCK, true) else Triple("Notify Me", Ask.WATCH_STOCK, false))

    /** The photo's pill: the stock, else the bot's badge. */
    fun photoBadge(p: Product): Pair<String, Boolean>? = stockText(p.stock)?.let { it to true } ?: p.badge.takeIf { it.isNotEmpty() }?.let { it to false }

    /** Pay's title: "Approve in Link" with an approval page, "Shop Pay $140.39", or "Pay $140.39". */
    fun payTitle(o: Order): String {
        if (o.approveUrl != null) o.approveService?.let { return "Approve in $it" }
        val total = totalText(o)
        return if (o.isShopPay) "Shop Pay $total" else "Pay $total"
    }

    /** What a screen reader says for Pay when it differs from its title: "Approve $300.00 in Link". */
    fun payLabel(o: Order): String? = if (o.approveUrl == null) null else "Approve ${totalText(o)}" + (o.approveService?.let { " in $it" } ?: "")

    /** Shop Pay's purple only when the button pays there. */
    fun wearsShopPay(o: Order): Boolean = o.isShopPay && o.approveUrl == null

    /** "−$5.00" for a discount, "$10.40" for a charge, "Free" for nothing. */
    fun amountText(value: Double, currency: String): String {
        if (value == 0.0) return "Free"
        val text = price(kotlin.math.abs(value), currency)
        return if (value < 0) "−$text" else text
    }

    /** "Ship to", "Pay with", "Arrives", and "Approve at": the lines under the total. */
    fun orderFacts(o: Order): List<Pair<String, String>> = buildList {
        val ship = listOf(o.shipName, o.shipAddress).filter { it.isNotEmpty() }.joinToString(", ")
        if (ship.isNotEmpty()) add("Ship to" to ship)
        if (o.payWith.isNotEmpty()) add("Pay with" to o.payWith)
        if (o.arrives.isNotEmpty()) add("Arrives" to o.arrives)
        o.approveUrl?.let { PaymentApproval.displayTarget(it) }?.let { add("Approve at" to it) }
    }

    /** The list's last line: what is still folded away, or Show Less. */
    const val LIST_FIRST = 5
    fun seeAllTitle(count: Int, expanded: Boolean): String = if (expanded) "Show Less" else "${count - LIST_FIRST} more ›"
}

/** [shopping] A payment service's page where you approve a payment: an order card's `approve_url`. */
object PaymentApproval {
    private const val LINK_APPROVE_PREFIX = "/activity/approve/"

    private fun unsafePath(url: URI): Boolean {
        val path = url.path ?: ""
        val parts = path.split("/")
        if (".." in parts || "." in parts) return true
        val raw = (url.rawPath ?: "").lowercase()
        return raw.contains("%2e") || raw.contains("%2f") || raw.contains("%5c")
    }

    /** The vetted payment service an approval page belongs to (exact host and path prefix): "Link", "PayPal", or nil. */
    fun service(text: String): String? {
        val url = runCatching { URI(text) }.getOrNull() ?: return null
        if (url.scheme?.lowercase() != "https" || url.rawUserInfo != null || unsafePath(url)) return null
        var host = url.host?.lowercase() ?: return null
        if (host.isEmpty()) return null
        host = host.trimEnd('.')
        val path = url.path ?: ""
        if (host == "app.link.com") {
            if (!path.startsWith(LINK_APPROVE_PREFIX)) return null
            val tail = path.substring(LINK_APPROVE_PREFIX.length)
            if (tail.isEmpty() || tail.contains("/") || tail == "." || tail == "..") return null
            return "Link"
        }
        if (host == "www.paypal.com") {
            val lower = path.lowercase()
            val ok = lower == "/checkoutnow" || lower.startsWith("/checkoutnow/") || lower == "/agreements/approve" ||
                lower.startsWith("/agreements/approve/") || lower == "/cgi-bin/webscr"
            return if (ok) "PayPal" else null
        }
        return null
    }

    /** Host and path shown on an order card so you see where Approve goes. */
    fun displayTarget(text: String): String? {
        if (service(text) == null) return null
        val url = URI(text)
        val target = (url.host?.lowercase() ?: return null) + (url.path?.ifEmpty { "/" } ?: "/")
        return if (CardText.count(target) <= 64) target else CardText.prefix(target, 63) + "…"
    }
}
