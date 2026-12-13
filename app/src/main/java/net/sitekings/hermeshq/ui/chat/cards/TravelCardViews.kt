package net.sitekings.hermeshq.ui.chat.cards

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.chat.cards.ShoppingCards
import net.sitekings.hermeshq.chat.cards.TravelCards
import net.sitekings.hermeshq.chat.cards.TravelCards.Ask
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap
import java.net.URI

/**
 * [travel] A `show_flights` card (the iPhone's FlightsCardView): the trip on top, then a row per flight (times, route,
 * airline, duration, stops, the fare), the first four and "N more ›". A row opens the flight's page; the state words
 * ("Requested", "Watching") show what you asked.
 */
@Composable
fun FlightsCardView(f: TravelCards.Flights, rowId: String, messageId: String, callId: String) {
    val board = LocalCards.current
    val asked = board?.state?.travel?.asked(TravelCards.cardKey(messageId, callId), f.flights.map { it.id }) ?: emptyMap()
    val open = board?.isOpen(rowId) == true
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        if (f.note.isNotEmpty()) Text(f.note, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        CardSurface {
            val header = TravelCards.header(f)
            if (header.isNotEmpty()) {
                Text(header, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp))
            }
            if (f.relaxedFilters.isNotEmpty()) Text(TravelCards.relaxedWords(f), style = HQType.footnote, color = HQColors.orange, modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp))
            val shown = if (open) f.flights else f.flights.take(TravelCards.SHOWN_FLIGHTS)
            shown.forEachIndexed { i, flight ->
                if (i > 0 || header.isNotEmpty()) CardDivider()
                FlightRow(flight, asked[flight.id] ?: emptySet(), showRoute = !TravelCards.headerShowsRoute(f)) {
                    board?.travelPage = TravelPage.Flight(f, f.flights.indexOf(flight), rowId, messageId, callId)
                }
            }
            val hidden = f.flights.size - TravelCards.SHOWN_FLIGHTS
            if (hidden > 0) {
                CardDivider()
                TintWord(if (open) "Show Less" else "$hidden more ›", Modifier.padding(horizontal = 10.dp, vertical = 2.dp)) { board?.toggle(rowId) }
            }
        }
        val done = f.followUps.isNotEmpty() && ShoppingCards.userSpoke(messageId, board?.state?.messages ?: emptyList())
        if (!done) FollowUpChips(f.followUps) { board?.followUp(it) }
    }
}

@Composable
private fun FlightRow(flight: TravelCards.Flight, asks: Set<Ask>, showRoute: Boolean, onOpen: () -> Unit) {
    val fare = ShoppingCards.price(flight.price, flight.currency, display = true)
    val times = TravelCards.timeRange(flight.departTime, flight.arriveTime)
    val spoken = listOf(flight.airline, "${flight.origin} to ${flight.destination}", listOf(flight.departTime, flight.arriveTime).filter { it.isNotEmpty() }.joinToString(" to "),
        flight.duration, flight.stopsLabel, flight.fareTier.ifEmpty { flight.cabin }, fare, flight.was?.let { "was " + ShoppingCards.price(it, flight.currency, display = true) } ?: "",
        flight.badge, if (Ask.BOOK in asks) "Booking requested" else if (Ask.WATCH_PRICE in asks) "Watching fare" else "").filter { it.isNotEmpty() }.joinToString(", ")
    Row(Modifier.fillMaxWidth().tap(onClick = onOpen).semantics(mergeDescendants = true) { contentDescription = spoken }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            val top = listOf(times, if (showRoute) flight.routeLabel else "").filter { it.isNotEmpty() }.joinToString(" · ")
            if (top.isNotEmpty()) Text(top, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOf(flight.airline, flight.duration, flight.stopsLabel, flight.fareTier.ifEmpty { flight.cabin }).filter { it.isNotEmpty() }.joinToString(" · "),
                style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(priceWords(fare, flight.was?.let { ShoppingCards.price(it, flight.currency, display = true) }), style = HQType.subheadline, maxLines = 1)
            val (words, quiet) = when {
                Ask.BOOK in asks -> "Requested" to true
                Ask.WATCH_PRICE in asks -> "Watching" to true
                flight.badge.isNotEmpty() -> flight.badge to false
                else -> "Details ›" to false
            }
            Text(words, style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = if (quiet) HQColors.label2 else HQColors.tintText, maxLines = 1)
        }
    }
}

/**
 * [travel] A `show_hotels` card (the iPhone's HotelsCardView): tiles that scroll sideways, each a photo, the name, the
 * rating and neighbourhood, and the nightly rate. A tile opens the hotel's page.
 */
@Composable
fun HotelsCardView(h: TravelCards.Hotels, rowId: String, messageId: String, callId: String) {
    val board = LocalCards.current
    val asked = board?.state?.travel?.asked(TravelCards.cardKey(messageId, callId), h.hotels.map { it.id }) ?: emptyMap()
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        if (h.note.isNotEmpty()) Text(h.note, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            h.hotels.forEachIndexed { i, hotel ->
                HotelTile(hotel, asked[hotel.id] ?: emptySet(), Modifier.width(if (h.hotels.size == 1) 300.dp else 220.dp)) {
                    board?.travelPage = TravelPage.Hotel(h, i, rowId, messageId, callId)
                }
            }
        }
        val done = h.followUps.isNotEmpty() && ShoppingCards.userSpoke(messageId, board?.state?.messages ?: emptyList())
        if (!done) FollowUpChips(h.followUps) { board?.followUp(it) }
    }
}

@Composable
private fun HotelTile(hotel: TravelCards.Hotel, asks: Set<Ask>, modifier: Modifier, onOpen: () -> Unit) {
    val tint = HQColors.tintText
    val quiet = HQColors.label2
    val line: AnnotatedString = buildAnnotatedString {
        val strong = SpanStyle(fontWeight = FontWeight.SemiBold, color = tint)
        val muted = SpanStyle(color = quiet)
        when {
            hotel.pricePerNight != null -> {
                withStyle(strong) { append(ShoppingCards.price(hotel.pricePerNight, hotel.currency, display = true) + "/nt") }
                hotel.was?.let { w -> append(" "); withStyle(SpanStyle(color = quiet, textDecoration = TextDecoration.LineThrough)) { append(ShoppingCards.price(w, hotel.currency, display = true)) } }
            }
            hotel.totalPrice != null -> withStyle(strong) { append(ShoppingCards.price(hotel.totalPrice, hotel.currency, display = true) + " total") }
            else -> withStyle(strong) { append(if (hotel.hasCoordinates) "View map & details" else "View details") }
        }
        when {
            Ask.BOOK in asks -> withStyle(muted) { append(" · Requested") }
            Ask.WATCH_PRICE in asks -> withStyle(muted) { append(" · Watching") }
            (hotel.pricePerNight != null || hotel.totalPrice != null) && hotel.hasCoordinates -> withStyle(strong) { append(" · Map") }
        }
    }
    Column(modifier.clip(CARD_SHAPE).background(net.sitekings.hermeshq.settings.SettingsColors.card).border(0.5.dp, HQColors.separator, CARD_SHAPE).tap(onClick = onOpen)
        .semantics(mergeDescendants = true) {
            contentDescription = listOf(hotel.name, hotel.badge, hotel.rating?.let { String.format(java.util.Locale.US, "rated %.1f of 5", it) } ?: "", hotel.neighborhood,
                hotel.pricePerNight?.let { ShoppingCards.price(it, hotel.currency, display = true) + " per night" } ?: hotel.totalPrice?.let { ShoppingCards.price(it, hotel.currency, display = true) + " total" } ?: "",
                hotel.cancellation, if (Ask.BOOK in asks) "Booking requested" else if (Ask.WATCH_PRICE in asks) "Watching rate" else "").filter { it.isNotEmpty() }.joinToString(", ")
        }) {
        androidx.compose.foundation.layout.Box {
            CardPhoto(hotel.images, Modifier.fillMaxWidth().aspectRatio(1.6f))
            if (hotel.badge.isNotEmpty()) PhotoPill(hotel.badge, quiet = false, modifier = Modifier.padding(6.dp))
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(hotel.name, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TravelCards.subtitle(hotel).takeIf { it.isNotEmpty() }?.let { Text(it, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            Text(line, style = HQType.footnote, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ---- Pages ----

/** The asks on [page]'s option right now (the card's own and any still queued), and whether another was asked to be booked. */
private fun pageAsks(board: CardBoard, page: TravelPage, ids: List<String>, id: String): Pair<Set<Ask>, Boolean> {
    val live = TravelCards.answers(board.state.messages, board.state.queued)
    val scoped = live.asked(TravelCards.cardKey(page.messageId, page.callId), ids)
    return (scoped[id] ?: emptySet()) to ids.any { scoped[it]?.contains(Ask.BOOK) == true }
}

/** Book or Watch from a page: once per ask; a Book after another from the same search says which it replaces. */
private fun askTravel(board: CardBoard?, page: TravelPage, ask: Ask) {
    board ?: return
    when (page) {
        is TravelPage.Flight -> {
            val list = page.flights.flights; val flight = list.getOrNull(page.index) ?: return
            if (ask in pageAsks(board, page, list.map { it.id }, flight.id).first) return
            val earlierId = if (ask != Ask.BOOK) null else TravelCards.lastBooked(list.map { it.id }.toSet() - flight.id, board.state.messages, board.state.queued)
            board.send(TravelCards.message(ask, flight, page.flights.trip, list.firstOrNull { it.id == earlierId }))
        }
        is TravelPage.Hotel -> {
            val list = page.hotels.hotels; val hotel = list.getOrNull(page.index) ?: return
            if (ask in pageAsks(board, page, list.map { it.id }, hotel.id).first) return
            val earlierId = if (ask != Ask.BOOK) null else TravelCards.lastBooked(list.map { it.id }.toSet() - hotel.id, board.state.messages, board.state.queued)
            board.send(TravelCards.message(ask, hotel, page.hotels, list.firstOrNull { it.id == earlierId }))
        }
    }
}

/** [travel] A flight's or a hotel's page (the iPhone's FlightDetailSheet / HotelDetailSheet). */
@Composable
fun TravelPageSheet(page: TravelPage, onDismiss: () -> Unit) {
    val board = LocalCards.current
    CardPage(onDismiss) {
        when (page) {
            is TravelPage.Flight -> page.flights.flights.getOrNull(page.index)?.let { f ->
                val (asks, locked) = board?.let { pageAsks(it, page, page.flights.flights.map { x -> x.id }, f.id) } ?: (emptySet<Ask>() to false)
                FlightPage(f, asks, locked) { askTravel(board, page, it) }
            }
            is TravelPage.Hotel -> page.hotels.hotels.getOrNull(page.index)?.let { h ->
                val (asks, locked) = board?.let { pageAsks(it, page, page.hotels.hotels.map { x -> x.id }, h.id) } ?: (emptySet<Ask>() to false)
                HotelPage(h, page.hotels, asks, locked) { askTravel(board, page, it) }
            }
        }
    }
}

@Composable
private fun SheetCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 14.dp).clip(RoundedCornerShape(16.dp)).background(HQColors.fill3).padding(14.dp), content = content)
}

@Composable
private fun Caps(title: String, color: androidx.compose.ui.graphics.Color = HQColors.label2) {
    Text(title, style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = color, modifier = Modifier.padding(bottom = 8.dp))
}

@Composable
private fun FlightPage(flight: TravelCards.Flight, asks: Set<Ask>, locked: Boolean, onAsk: (Ask) -> Unit) {
    val board = LocalCards.current
    val times = TravelCards.timeRange(flight.departTime, flight.arriveTime)
    SheetCard {
        Row {
            Column(Modifier.weight(1f)) {
                Text(flight.airline + if (flight.flightNumber.isEmpty()) "" else " · ${flight.flightNumber}", style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2)
                if (times.isNotEmpty()) Text(times, style = HQType.title3, color = HQColors.label)
                Text(listOf(flight.duration, flight.stopsLabel, flight.cabin, flight.fareTier).filter { it.isNotEmpty() }.joinToString(" · "), style = HQType.footnote, color = HQColors.label2)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(ShoppingCards.price(flight.price, flight.currency, display = true), style = HQType.title3.copy(fontWeight = FontWeight.Bold), color = HQColors.label)
                flight.was?.let { Text(ShoppingCards.price(it, flight.currency, display = true), style = HQType.caption1.copy(textDecoration = TextDecoration.LineThrough), color = HQColors.label2) }
                if (flight.badge.isNotEmpty()) Text(flight.badge, style = HQType.caption2, color = HQColors.tint,
                    modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(50)).background(HQColors.tint.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
    }
    if (flight.segments.isNotEmpty()) SheetCard {
        Caps("ITINERARY")
        flight.segments.forEachIndexed { i, s ->
            if (i > 0) CardDivider()
            Column(Modifier.padding(vertical = 5.dp)) {
                Row {
                    Text("${s.origin} → ${s.destination}", style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, modifier = Modifier.weight(1f))
                    Text(s.duration, style = HQType.footnote, color = HQColors.label2)
                }
                val sub = listOf(TravelCards.timeRange(s.departTime, s.arriveTime), listOf(s.airline, s.flightNumber).filter { it.isNotEmpty() }.joinToString(" ")).filter { it.isNotEmpty() }.joinToString(" · ")
                if (sub.isNotEmpty()) Text(sub, style = HQType.footnote, color = HQColors.label2)
                if (s.layover.isNotEmpty()) Text(s.layover, style = HQType.caption1.copy(fontWeight = FontWeight.Medium), color = HQColors.orange)
            }
        }
    }
    val rules = listOf("Carry-on" to flight.carryOn, "Checked Bag" to flight.checkedBag, "Changes" to flight.changeRule, "Refunds" to flight.refundRule).filter { it.second.isNotEmpty() }
    if (rules.isNotEmpty()) SheetCard {
        Caps("BAGS, CHANGES & REFUNDS")
        rules.forEach { (t, v) ->
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(t, style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2)
                Text(v, style = HQType.subheadline, color = HQColors.label)
            }
        }
    }
    Notes(flight.why, flight.caution)
    var confirming by remember { mutableStateOf(false) }
    val live = board != null
    when {
        Ask.BOOK in asks -> DoneLine("Booking Requested")
        locked -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Another flight from this search was already requested", style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(bottom = 6.dp))
            BigButton("Book This Flight Instead", filled = false, enabled = live) { confirming = true }
        }
        else -> BigButton("Book Flight · ${ShoppingCards.price(flight.price, flight.currency, display = true)}", enabled = live) { onAsk(Ask.BOOK) }
    }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            if (Ask.WATCH_PRICE in asks) DoneLine("Watching Fare") else BigButton("Watch Fare", filled = false, enabled = live, leading = Icons.Outlined.Notifications) { onAsk(Ask.WATCH_PRICE) }
        }
        Column(Modifier.weight(1f)) { BigButton("Open Site", filled = false, leading = Icons.Outlined.Language) { board?.open?.invoke(URI(flight.url)) } }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("Request this flight instead?") },
        text = { Text("You already requested booking for another flight from this search. Ask Hermes to book ${flight.airline} ${flight.routeLabel} instead?") },
        confirmButton = { TextButton({ confirming = false; onAsk(Ask.BOOK) }) { Text("Book This Flight") } },
        dismissButton = { TextButton({ confirming = false }) { Text("Cancel") } },
    )
}

@Composable
private fun Notes(why: List<String>, caution: List<String>) {
    if (why.isEmpty() && caution.isEmpty()) return
    SheetCard {
        if (why.isNotEmpty()) { Caps("WHY IT FITS"); ReasonLines(why, emptyList()) }
        if (caution.isNotEmpty()) { Caps("THINGS TO NOTE", HQColors.orange); ReasonLines(emptyList(), caution) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HotelPage(hotel: TravelCards.Hotel, trip: TravelCards.Hotels, asks: Set<Ask>, locked: Boolean, onAsk: (Ask) -> Unit) {
    val board = LocalCards.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    if (hotel.images.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            hotel.images.forEach { CardPhoto(listOf(it), Modifier.width(if (hotel.images.size == 1) 340.dp else 260.dp).height(180.dp).clip(RoundedCornerShape(16.dp))) }
        }
    }
    SheetCard {
        Row {
            Column(Modifier.weight(1f)) {
                Text(hotel.name, style = HQType.title3, color = HQColors.label)
                val sub = listOfNotNull(hotel.stars?.let { "★".repeat(it) }, hotel.rating?.let { TravelCards.ratingWords(it) + (hotel.reviews?.let { r -> " (${java.text.NumberFormat.getIntegerInstance().format(r)})" } ?: "") },
                    hotel.neighborhood.ifEmpty { null }, hotel.distance.ifEmpty { null })
                if (sub.isNotEmpty()) Text(sub.joinToString(" · "), style = HQType.footnote, color = HQColors.label2)
            }
            Column(horizontalAlignment = Alignment.End) {
                hotel.pricePerNight?.let { n ->
                    Text(priceWords(ShoppingCards.price(n, hotel.currency, display = true) + "/nt", hotel.was?.let { ShoppingCards.price(it, hotel.currency, display = true) }, SpanStyle(fontWeight = FontWeight.Bold, color = HQColors.label)), style = HQType.headline)
                }
                hotel.totalPrice?.let { Text(ShoppingCards.price(it, hotel.currency, display = true) + " total", style = HQType.caption1, color = HQColors.label2) }
            }
        }
        val context2 = listOf(listOf(trip.checkIn, trip.checkOut).filter { it.isNotEmpty() }.joinToString(" – "), trip.guests).filter { it.isNotEmpty() }.joinToString(" · ")
        if (context2.isNotEmpty()) Text(context2, style = HQType.footnote.copy(fontWeight = FontWeight.Medium), color = HQColors.label2, modifier = Modifier.padding(top = 8.dp))
        val pills = listOf(hotel.badge to true, hotel.cancellation to false, hotel.breakfast to false).filter { it.first.isNotEmpty() }
        if (pills.isNotEmpty()) FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            pills.forEach { (w, t) ->
                Text(w, style = HQType.caption1.copy(fontWeight = FontWeight.Medium), color = if (t) HQColors.tint else HQColors.label2,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (t) HQColors.tint.copy(alpha = 0.12f) else HQColors.fill3).padding(horizontal = 10.dp, vertical = 6.dp))
            }
        }
    }
    if (hotel.hasCoordinates || hotel.address.isNotEmpty()) SheetCard {
        Caps("LOCATION")
        if (hotel.address.isNotEmpty()) Text(hotel.address, style = HQType.subheadline, color = HQColors.label, modifier = Modifier.padding(bottom = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (hotel.hasCoordinates) Column(Modifier.weight(1f)) {
                BigButton("Open in Maps", filled = false, leading = Icons.Outlined.Map) {
                    val label = Uri.encode(hotel.name)
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${hotel.latitude},${hotel.longitude}?q=${hotel.latitude},${hotel.longitude}($label)"))) }
                }
            }
            if (hotel.address.isNotEmpty()) Column(Modifier.weight(1f)) {
                BigButton("Copy Address", filled = false, leading = Icons.Outlined.ContentCopy) { clipboard.setText(AnnotatedString(hotel.address)) }
            }
        }
    }
    if (hotel.amenities.isNotEmpty()) SheetCard {
        Caps("AMENITIES")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            hotel.amenities.forEach { Text(it, style = HQType.caption1, color = HQColors.label2, modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(HQColors.fill).padding(horizontal = 10.dp, vertical = 6.dp)) }
        }
    }
    Notes(hotel.why, hotel.caution)
    var confirming by remember { mutableStateOf(false) }
    val live = board != null
    when {
        Ask.BOOK in asks -> DoneLine("Booking Requested")
        locked -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Another hotel from this search was already requested", style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(bottom = 6.dp))
            BigButton("Book This Hotel Instead", filled = false, enabled = live) { confirming = true }
        }
        else -> {
            val rate = hotel.pricePerNight?.let { " · ${ShoppingCards.price(it, hotel.currency, display = true)}/nt" }
                ?: hotel.totalPrice?.let { " · ${ShoppingCards.price(it, hotel.currency, display = true)} total" } ?: ""
            BigButton("Book Hotel$rate", enabled = live) { onAsk(Ask.BOOK) }
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            if (Ask.WATCH_PRICE in asks) DoneLine("Watching Rate") else BigButton("Watch Rate", filled = false, enabled = live, leading = Icons.Outlined.Notifications) { onAsk(Ask.WATCH_PRICE) }
        }
        Column(Modifier.weight(1f)) { BigButton("Open Site", filled = false, leading = Icons.Outlined.Language) { board?.open?.invoke(URI(hotel.url)) } }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("Request this hotel instead?") },
        text = { Text("You already requested booking for another option from this search. Ask Hermes to book ${hotel.name} instead?") },
        confirmButton = { TextButton({ confirming = false; onAsk(Ask.BOOK) }) { Text("Book This Hotel") } },
        dismissButton = { TextButton({ confirming = false }) { Text("Cancel") } },
    )
}
