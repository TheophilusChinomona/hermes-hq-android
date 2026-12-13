package net.sitekings.hermeshq.ui.chat.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.chat.cards.ShoppingCards
import net.sitekings.hermeshq.chat.cards.ShoppingCards.Ask
import net.sitekings.hermeshq.chat.cards.ShoppingCards.OrderAnswer
import net.sitekings.hermeshq.chat.cards.ShoppingCards.OrderState
import net.sitekings.hermeshq.chat.cards.ShoppingCards.Product
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap
import java.net.URI

/**
 * [shopping] A `show_products` call's cards (the iPhone's ProductCardsView): one product is one wide card with its Buy
 * inside; two sit side by side; three to eight scroll sideways; nine to twelve are a list of compact rows, the first five
 * and then "7 more ›". The bot's note leads, follow-up chips follow until you say something after the card. A card opens
 * the product's page.
 */
@Composable
fun ProductsCardView(products: ShoppingCards.Products, rowId: String, messageId: String) {
    val board = LocalCards.current
    val asked = board?.state?.shopping?.asked ?: emptyMap()
    val list = products.products
    fun open(p: Product) { board?.productPage = ProductPage(p, rowId) }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        if (products.note.isNotEmpty()) Text(products.note, style = HQType.subheadline, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        when {
            list.size == 1 -> ProductSingle(list[0], asked[list[0].id] ?: emptySet(), { open(list[0]) }) { ask -> askProduct(board, list[0], ask) }
            list.size == 2 -> Row(Modifier.padding(horizontal = 10.dp).widthIn(max = 560.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                list.forEach { p -> ProductTile(p, Modifier.weight(1f)) { open(p) } }
            }
            list.size <= 8 -> Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                list.forEach { p -> ProductTile(p, Modifier.width(168.dp)) { open(p) } }
            }
            else -> ProductList(list, rowId) { open(it) }
        }
        val done = products.followUps.isNotEmpty() && ShoppingCards.userSpoke(messageId, board?.state?.messages ?: emptyList())
        if (!done) FollowUpChips(products.followUps) { board?.followUp(it) }
    }
}

/** One product: the photo beside its words, Buy inside the card. */
@Composable
private fun ProductSingle(p: Product, asks: Set<Ask>, onOpen: () -> Unit, onAsk: (Ask) -> Unit) {
    CardSurface(Modifier.tap(onClick = onOpen)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Box {
                CardPhoto(p.images, Modifier.size(104.dp).clip(RoundedCornerShape(12.dp)))
                ShoppingCards.photoBadge(p)?.let { (w, q) -> PhotoPill(w, q, Modifier.padding(5.dp)) }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.title, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                PriceLine(p)
                Text(p.store, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                val (title, ask, done) = ShoppingCards.buttonTitle(p, asks)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (done) Text(title, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.padding(vertical = 7.dp))
                    else SendPill(title, enabled = LocalCards.current != null) { onAsk(ask) }
                }
            }
        }
    }
}

/** A product's price, struck list price and rating on one line (the stock is the photo's pill, never said twice). */
@Composable
private fun PriceLine(p: Product) {
    val words = priceWords(ShoppingCards.priceText(p, display = true), ShoppingCards.wasText(p, display = true))
    val rating = ShoppingCards.ratingText(p.rating, null)
    if (words.isEmpty() && rating == null) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(words, style = HQType.subheadline, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        rating?.let { Text("  ★ $it", style = HQType.footnote, color = HQColors.label2, maxLines = 1) }
    }
}

/** A product as a tile: the photo on top, the name, the price line and the store. */
@Composable
private fun ProductTile(p: Product, modifier: Modifier, onOpen: () -> Unit) {
    Column(modifier.clip(CARD_SHAPE).background(net.sitekings.hermeshq.settings.SettingsColors.card).border(0.5.dp, HQColors.separator, CARD_SHAPE).tap(onClick = onOpen)
        .semantics { contentDescription = listOfNotNull(p.title, ShoppingCards.priceText(p), p.store).joinToString(", ") }) {
        Box {
            CardPhoto(p.images, Modifier.fillMaxWidth().aspectRatio(1.25f))
            ShoppingCards.photoBadge(p)?.let { (w, q) -> PhotoPill(w, q, Modifier.padding(6.dp)) }
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(p.title, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            PriceLine(p)
            Text(p.store, style = HQType.caption1, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Nine to twelve products: compact rows, the first five, then "N more ›" / Show Less. */
@Composable
private fun ProductList(list: List<Product>, rowId: String, onOpen: (Product) -> Unit) {
    val board = LocalCards.current
    val open = board?.isOpen(rowId) == true
    CardSurface {
        (if (open) list else list.take(ShoppingCards.LIST_FIRST)).forEachIndexed { i, p ->
            if (i > 0) CardDivider()
            Row(Modifier.fillMaxWidth().tap { onOpen(p) }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CardPhoto(p.images, Modifier.size(52.dp).clip(RoundedCornerShape(9.dp)))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.title, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        val stock = ShoppingCards.stockText(p.stock)
                        if (stock != null) Text("  $stock", style = HQType.footnote, color = HQColors.label2, maxLines = 1)
                        else if (p.badge.isNotEmpty()) Text("  ${p.badge}", style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tintText, maxLines = 1)
                    }
                    val line = priceWords(ShoppingCards.priceText(p, display = true), ShoppingCards.wasText(p, display = true))
                    Text(androidx.compose.ui.text.buildAnnotatedString {
                        append(line)
                        if (line.isNotEmpty()) append(" · ")
                        append(p.store)
                        ShoppingCards.ratingText(p.rating, null)?.let { append(" · ★ $it") }
                    }, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (list.size > ShoppingCards.LIST_FIRST) {
            CardDivider()
            TintWord(ShoppingCards.seeAllTitle(list.size, open), Modifier.padding(horizontal = 10.dp, vertical = 2.dp)) { board?.toggle(rowId) }
        }
    }
}

/** Buy / Notify Me / Notify Me of a Price Drop from a card or a page: once per ask while it is in flight. */
internal fun askProduct(board: CardBoard?, p: Product, ask: Ask) {
    board ?: return
    val asks = board.state.shopping.asked[p.id] ?: emptySet()
    if (ask in asks) return
    board.send(ShoppingCards.message(ask, p) ?: return)
}

/**
 * [shopping] The order card (the iPhone's OrderCardView): what a bot at the last step of a checkout is about to buy, the
 * charges, the total, where it goes and how it is paid. Nothing is paid without Pay; once answered, replaced or lapsed
 * the card says what happened instead.
 */
@Composable
fun OrderCardView(order: ShoppingCards.Order, rowId: String, callId: String, running: Boolean) {
    val board = LocalCards.current
    val state = board?.state?.shopping?.orderStates?.get(callId) ?: OrderState.WAITING
    val settled = state != OrderState.WAITING
    val history = board?.state?.shopping?.catalogProducts?.ifEmpty { null } ?: ShoppingCards.catalogProducts(board?.state?.messages ?: emptyList())
    val dim = state == OrderState.CANCELLED || state == OrderState.REPLACED || state == OrderState.EXPIRED
    CardSurface {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.ShoppingBag, null, tint = if (dim) HQColors.label3 else HQColors.tint, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Order at ${order.store}", style = HQType.headline, color = if (dim) HQColors.label2 else HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(10.dp))
            val openableItems = ShoppingCards.openableItemIndices(order, history)
            order.items.forEachIndexed { i, item ->
                // A settled card's lines open nothing: its order is done.
                val openable = !settled && i in openableItems
                Row(Modifier.fillMaxWidth().heightIn(min = if (openable) 36.dp else 0.dp).then(if (openable) Modifier.tap { openItem(board, order, i, rowId) } else Modifier)
                    .padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${item.qty} × ${item.title}", style = HQType.body, color = if (openable) HQColors.tintText else HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (item.detail.isNotEmpty()) Text(item.detail, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    item.price?.let { Text(ShoppingCards.price(it, order.currency), style = HQType.body, color = HQColors.label, modifier = Modifier.padding(start = 8.dp)) }
                    if (openable) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = HQColors.label3, modifier = Modifier.padding(start = 4.dp).size(16.dp))
                }
            }
            order.charges.forEach { c -> AmountLine(c.label, ShoppingCards.amountText(c.amount, order.currency), quiet = true) }
            Spacer(Modifier.height(6.dp)); CardDivider(); Spacer(Modifier.height(8.dp))
            AmountLine("Total", ShoppingCards.totalText(order), strong = true)
            val facts = ShoppingCards.orderFacts(order)
            if (facts.isNotEmpty()) Spacer(Modifier.height(8.dp))
            facts.forEach { (label, value) ->
                Row(Modifier.padding(vertical = 2.dp)) {
                    Text(label, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.width(76.dp))
                    Text(value, style = HQType.footnote, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (order.note.isNotEmpty()) Text(order.note, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(top = 8.dp))
        }
        CardDivider()
        val status = ShoppingCards.status(state, order)
        if (status != null) {
            Text(status, style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = HQColors.label2, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
        } else {
            // Cancel · Pay, at the trailing edge; drawn but not tappable while the call still runs.
            val live = board != null && !running
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                Text("Cancel", style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = if (live) HQColors.label2 else HQColors.label3,
                    modifier = Modifier.heightIn(min = 44.dp).clip(CircleShape).tap(enabled = live) { answerOrder(board, order, callId, OrderAnswer.CANCEL) }.padding(horizontal = 14.dp, vertical = 12.dp))
                val payColor = if (ShoppingCards.wearsShopPay(order)) Color(0xFF5A31F4) else HQColors.tint
                Box(Modifier.heightIn(min = 44.dp).clip(CircleShape).background(if (live) payColor else HQColors.fill).tap(enabled = live) { answerOrder(board, order, callId, OrderAnswer.PAY) }
                    .padding(horizontal = 18.dp, vertical = 11.dp).semantics { ShoppingCards.payLabel(order)?.let { contentDescription = it } }, Alignment.Center) {
                    Text(ShoppingCards.payTitle(order), style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = Color.White, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun AmountLine(label: String, amount: String, quiet: Boolean = false, strong: Boolean = false) {
    val style = if (strong) HQType.body.copy(fontWeight = FontWeight.SemiBold) else if (quiet) HQType.footnote else HQType.body
    val color = if (quiet) HQColors.label2 else HQColors.label
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(label, style = style, color = color, modifier = Modifier.weight(1f))
        Text(amount, style = style, color = color)
    }
}

/** Pay or Cancel: only on a card still waiting (a lapsed one says so and sends nothing); Approve then opens the service's page. */
private fun answerOrder(board: CardBoard?, order: ShoppingCards.Order, callId: String, answer: OrderAnswer) {
    board ?: return
    // Read now, not when the card was drawn: a card that lapsed while on screen sends nothing.
    val live = ShoppingCards.answers(board.state.messages, board.state.queued)
    val now = live.orderStates[callId]
    if (now != null) { if (now != OrderState.WAITING) return } else if (live.orders[order.id] != null) return
    board.send(if (answer == OrderAnswer.PAY) ShoppingCards.payMessage(order) else ShoppingCards.cancelMessage(order))
    // Re-checked against the vetted payment pages right before opening.
    if (answer == OrderAnswer.PAY) order.approveUrl?.let(ShoppingCards::approvalPage)?.let { board.open(URI(it)) }
}

/** An order line's product page: its own options and price (no price for more than one), with no Buy of its own. */
private fun openItem(board: CardBoard?, order: ShoppingCards.Order, index: Int, rowId: String) {
    board ?: return
    val item = order.items.getOrNull(index) ?: return
    var p = ShoppingCards.product(item, order, ShoppingCards.catalogProducts(board.state.messages)) ?: return
    if (item.qty > 1) p = p.copy(price = null, was = null)
    board.productPage = ProductPage(p, rowId, inOrder = true)
}

/**
 * [shopping] A product's page (the iPhone's ProductPageSheet): the photos, the name, the price, the rating, the options
 * the bot chose, one main button (Buy, or Notify Me when out of stock) with a quieter Notify Me of a Price Drop under Buy,
 * Why It Fits, Where to Buy and the details. Once you asked, a quiet line stands in its place.
 */
@Composable
fun ProductPageSheet(page: ProductPage, onDismiss: () -> Unit) {
    val board = LocalCards.current
    val p = page.product
    val asks = board?.state?.shopping?.asked?.get(p.id) ?: emptySet()
    CardPage(onDismiss) {
        if (p.images.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            p.images.forEach { CardPhoto(listOf(it), Modifier.size(240.dp).clip(RoundedCornerShape(16.dp)), fit = true) }
        } else CardPhoto(p.images, Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(16.dp)), fit = true)
        Spacer(Modifier.height(14.dp))
        if (p.brand.isNotEmpty()) Text(p.brand, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2)
        Text(p.title, style = HQType.title3, color = HQColors.label)
        val price = priceWords(ShoppingCards.priceText(p, display = true), ShoppingCards.wasText(p, display = true), SpanStyle(fontWeight = FontWeight.Bold, color = HQColors.label, fontSize = HQType.title2.fontSize))
        if (price.isNotEmpty() || p.badge.isNotEmpty()) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(price, style = HQType.body)
            if (p.badge.isNotEmpty()) Text((if (price.isEmpty()) "" else "   ") + p.badge, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tintText)
        }
        val facts = listOfNotNull(ShoppingCards.ratingText(p.rating, p.reviews)?.let { "★ $it" }, ShoppingCards.stockText(p.stock), p.delivery.ifEmpty { null })
        if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(top = 8.dp))
        if (p.options.isNotEmpty()) { Spacer(Modifier.height(12.dp)); PageBlock { p.options.forEach { PageRow(it.name, it.value) } } }
        if (!page.inOrder) { Spacer(Modifier.height(16.dp)); ProductActions(p, asks) { askProduct(board, p, it) } }
        if (p.why.isNotEmpty() || p.caution.isNotEmpty()) { PageSection("Why It Fits"); PageBlock { ReasonLines(p.why, p.caution) } }
        PageSection("Where to Buy")
        PageBlock {
            val here = ShoppingCards.Offer(p.store, p.url, p.price, p.was, p.stock, p.delivery)
            (listOf(here) + p.offers).forEachIndexed { i, o ->
                if (i > 0) CardDivider()
                Row(Modifier.fillMaxWidth().tap { board?.open?.invoke(URI(o.url)) }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(o.store, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label)
                        // This store's own row: its stock and delivery are under the price already.
                        val sub = if (i == 0) emptyList() else listOfNotNull(ShoppingCards.stockText(o.stock), o.delivery.ifEmpty { null })
                        if (sub.isNotEmpty()) Text(sub.joinToString(" · "), style = HQType.footnote, color = HQColors.label2)
                    }
                    Text(priceWords(o.price?.let { ShoppingCards.price(it, p.currency, display = true) }, o.was?.let { ShoppingCards.price(it, p.currency, display = true) }), style = HQType.subheadline)
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = HQColors.label3, modifier = Modifier.padding(start = 4.dp).size(16.dp))
                }
            }
        }
        if (p.specs.isNotEmpty()) { PageSection("Details"); PageBlock { p.specs.forEach { PageRow(it.label, it.value) } } }
    }
}

/** Buy (Notify Me when out of stock) and Notify Me of a Price Drop; a quiet line once asked. */
@Composable
private fun ProductActions(p: Product, asks: Set<Ask>, onAsk: (Ask) -> Unit) {
    val live = LocalCards.current != null
    if (p.buyable) {
        if (Ask.BUY in asks) { DoneLine("Asked to buy"); return }
        BigButton("Buy", enabled = live) { onAsk(Ask.BUY) }
        Spacer(Modifier.height(8.dp))
        if (Ask.WATCH_PRICE in asks) DoneLine("Watching price")
        else if (p.price != null) BigButton("Notify Me of a Price Drop", filled = false, enabled = live) { onAsk(Ask.WATCH_PRICE) }
    } else {
        if (Ask.WATCH_STOCK in asks) DoneLine("Watching") else BigButton("Notify Me", enabled = live) { onAsk(Ask.WATCH_STOCK) }
    }
}
