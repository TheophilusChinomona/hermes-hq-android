package net.sitekings.hermeshq.chat.cards

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import java.util.Locale

/**
 * [travel] Flight and hotel cards, ported from the iPhone's HermesKit/Travel/TravelCards.swift: two tools of the Hermes HQ
 * add-on (`show_flights` and `show_hotels`), drawn in the chat like `show_products`. Book and Watch go back as an
 * ordinary message led by the option's mark ("[Hermes HQ travel f-1a2b3c4d: book]"). Everything reads the transcript.
 */
object TravelCards {
    const val FLIGHTS_TOOL = "show_flights"
    const val HOTELS_TOOL = "show_hotels"
    val TOOLS = setOf(FLIGHTS_TOOL, HOTELS_TOOL)

    const val MAX_FLIGHTS = 12; const val MAX_HOTELS = 12; const val MAX_IMAGES = 12; const val MAX_SEGMENTS = 6
    const val MAX_AMENITIES = 10; const val MAX_WHY = 3; const val MAX_CAUTION = 2; const val MAX_FOLLOW_UPS = 3; const val MAX_RELAXED = 4

    // ---- Flights ----

    data class Segment(
        val airline: String, val flightNumber: String, val origin: String, val destination: String,
        val departTime: String, val arriveTime: String, val duration: String, val layover: String,
    )

    data class Flight(
        val id: String,
        val airline: String,
        val flightNumber: String,
        val origin: String,
        val destination: String,
        val departTime: String,
        val arriveTime: String,
        val duration: String,
        /** nil: the bot didn't say and the segments don't tell (never guessed as nonstop). */
        val stops: Int?,
        val stopSummary: String,
        val cabin: String,
        val fareTier: String,
        val price: Double,
        val was: Double?,
        val currency: String,
        val url: String,
        val badge: String,
        val carryOn: String,
        val checkedBag: String,
        val changeRule: String,
        val refundRule: String,
        val segments: List<Segment>,
        val why: List<String>,
        val caution: List<String>,
    ) {
        val routeLabel: String get() = "$origin → $destination"
        /** "Nonstop", "1 stop", the bot's own summary; "" when the stops aren't known. */
        val stopsLabel: String get() = when {
            stopSummary.isNotEmpty() -> stopSummary
            stops == null -> ""
            stops == 0 -> "Nonstop"
            stops == 1 -> "1 stop"
            else -> "$stops stops"
        }
    }

    data class Flights(
        val note: String,
        /** The trip in the bot's words ("SFO → JFK · Fri Mar 6 – Mon Mar 9 · Round trip · 2 adults"). */
        val trip: String = "",
        /** Filters relaxed when no exact flights matched. */
        val relaxedFilters: List<String>,
        val flights: List<Flight>,
        val followUps: List<String>,
    )

    // ---- Hotels ----

    data class Hotel(
        val id: String,
        val name: String,
        val neighborhood: String,
        val address: String,
        val latitude: Double?,
        val longitude: Double?,
        val stars: Int?,
        val rating: Double?,
        val reviews: Int?,
        val pricePerNight: Double?,
        val totalPrice: Double?,
        val currency: String,
        val was: Double?,
        val url: String,
        val images: List<String>,
        val badge: String,
        val cancellation: String,
        val breakfast: String,
        val distance: String,
        val amenities: List<String>,
        val why: List<String>,
        val caution: List<String>,
    ) {
        val image: String? get() = images.firstOrNull()
        val hasCoordinates: Boolean get() = latitude != null && longitude != null
    }

    data class Hotels(
        val note: String, val location: String, val checkIn: String, val checkOut: String, val guests: String,
        val hotels: List<Hotel>, val followUps: List<String>,
    )

    // ---- Parsing ----

    private fun args(t: Part.Tool, name: String): JsonObject? = if (t.toolName != name || t.isError) null else CardText.args(t)

    fun flights(t: Part.Tool): Flights? = args(t, FLIGHTS_TOOL)?.let(::flights)

    fun flights(args: JsonObject): Flights? {
        val list = (CardText.arr(args["flights"]) ?: emptyList()).mapNotNull { CardText.obj(it)?.let(::flight) }
        if (list.isEmpty()) return null
        return Flights(
            note = text(args["note"], 200), trip = text(args["trip"], 120),
            relaxedFilters = strings(args["relaxed_filters"] ?: args["relaxedFilters"], MAX_RELAXED, 60),
            flights = list.take(MAX_FLIGHTS), followUps = strings(args["follow_ups"] ?: args["followUps"], MAX_FOLLOW_UPS, 60),
        )
    }

    fun flight(o: JsonObject): Flight? {
        val airline = trimmed(o["airline"])
        val origin = trimmed(o["origin"] ?: o["from"]).uppercase()
        val dest = trimmed(o["destination"] ?: o["to"]).uppercase()
        if (airline.isEmpty() || origin.isEmpty() || dest.isEmpty()) return null
        val price = fare(o["price"]) ?: return null
        // The id is over the link as the bot wrote it, as the add-on hashes it.
        val link = trimmed(o["url"])
        val url = https(link) ?: return null
        val depart = text(o["depart_time"] ?: o["departTime"] ?: o["depart"], 40)
        val arrive = text(o["arrive_time"] ?: o["arriveTime"] ?: o["arrive"], 40)
        val segments = (CardText.arr(o["segments"]) ?: emptyList()).mapNotNull { v ->
            val s = CardText.obj(v) ?: return@mapNotNull null
            val so = trimmed(s["origin"] ?: s["from"]).uppercase(); val sd = trimmed(s["destination"] ?: s["to"]).uppercase()
            if (so.isEmpty() || sd.isEmpty()) return@mapNotNull null
            Segment(
                airline = text(s["airline"], 60), flightNumber = text(s["flight_number"] ?: s["flightNumber"], 24),
                origin = cut(so, 8), destination = cut(sd, 8),
                departTime = text(s["depart_time"] ?: s["departTime"] ?: s["depart"], 40),
                arriveTime = text(s["arrive_time"] ?: s["arriveTime"] ?: s["arrive"], 40),
                duration = text(s["duration"], 30), layover = text(s["layover"], 60),
            )
        }
        // Unsaid and not shown by two or more segments: unknown, not "Nonstop".
        val inferred = if (segments.size >= 2) minOf(9, segments.size - 1) else null
        return Flight(
            id = flightId(airline, origin, dest, depart, link), airline = cut(airline, 60),
            flightNumber = text(o["flight_number"] ?: o["flightNumber"], 24), origin = cut(origin, 8), destination = cut(dest, 8),
            departTime = depart, arriveTime = arrive, duration = text(o["duration"], 30),
            stops = whole(amount(o["stops"]), 0..9) ?: inferred, stopSummary = text(o["stop_summary"] ?: o["stopSummary"], 60),
            cabin = text(o["cabin"], 40), fareTier = text(o["fare_tier"] ?: o["fareTier"], 40), price = price,
            was = above(amount(o["was"]), price), currency = currency(o["currency"]), url = url, badge = text(o["badge"], 28),
            carryOn = text(o["carry_on"] ?: o["carryOn"], 80), checkedBag = text(o["checked_bag"] ?: o["checkedBag"], 80),
            changeRule = text(o["change_rule"] ?: o["changeRule"], 120), refundRule = text(o["refund_rule"] ?: o["refundRule"], 120),
            segments = segments.take(MAX_SEGMENTS), why = strings(o["why"], MAX_WHY, 120), caution = strings(o["caution"], MAX_CAUTION, 120),
        )
    }

    fun hotels(t: Part.Tool): Hotels? = args(t, HOTELS_TOOL)?.let(::hotels)

    fun hotels(args: JsonObject): Hotels? {
        val list = (CardText.arr(args["hotels"]) ?: emptyList()).mapNotNull { CardText.obj(it)?.let(::hotel) }
        if (list.isEmpty()) return null
        return Hotels(
            note = text(args["note"], 200), location = text(args["location"], 80),
            checkIn = text(args["check_in"] ?: args["checkIn"], 40), checkOut = text(args["check_out"] ?: args["checkOut"], 40),
            guests = text(args["guests"], 40), hotels = list.take(MAX_HOTELS),
            followUps = strings(args["follow_ups"] ?: args["followUps"], MAX_FOLLOW_UPS, 60),
        )
    }

    fun hotel(o: JsonObject): Hotel? {
        val name = trimmed(o["name"] ?: o["title"])
        if (name.isEmpty()) return null
        val url = https(trimmed(o["url"])) ?: return null
        val images = ArrayList<String>()
        for (v in listOf(o["image"]) + (CardText.arr(o["images"]) ?: emptyList())) https(trimmed(v))?.let { if (it !in images) images += it }
        val lat = coordinate(o["latitude"] ?: o["lat"], 90.0)
        val lng = coordinate(o["longitude"] ?: o["lng"] ?: o["lon"], 180.0)
        val hasCoords = lat != null && lng != null && !(lat == 0.0 && lng == 0.0)
        val rating = amount(o["rating"])?.let { n -> if (n <= 0 || n > 10) null else if (n > 5) n / 2.0 else n }
        val reviews = amount(o["reviews"])?.let { if (it >= 0 && it < 1e9) it.toInt() else null }
        val nightly = fare(o["price_per_night"] ?: o["pricePerNight"] ?: o["price"])
        val total = fare(o["total_price"] ?: o["totalPrice"] ?: o["total"])
        return Hotel(
            id = hotelId(name, trimmed(o["address"]), trimmed(o["url"])), name = cut(name, 140),
            neighborhood = text(o["neighborhood"] ?: o["area"], 80), address = text(o["address"], 200),
            latitude = if (hasCoords) lat else null, longitude = if (hasCoords) lng else null,
            stars = whole(amount(o["stars"]), 1..5), rating = rating, reviews = reviews, pricePerNight = nightly, totalPrice = total,
            currency = currency(o["currency"]), was = above(amount(o["was"]), nightly), url = url, images = images.take(MAX_IMAGES),
            badge = text(o["badge"], 28), cancellation = text(o["cancellation"], 100), breakfast = text(o["breakfast"], 60),
            distance = text(o["distance"], 60), amenities = strings(o["amenities"], MAX_AMENITIES, 40),
            why = strings(o["why"], MAX_WHY, 120), caution = strings(o["caution"], MAX_CAUTION, 120),
        )
    }

    // ---- Actions and the chat's answers ----

    enum class Ask(val raw: String) { BOOK("book"), WATCH_PRICE("watch price") }

    data class Answers(
        /** Flight or hotel id → asks already sent in this chat. */
        val asked: Map<String, Set<Ask>> = emptyMap(),
        /** Card key ("<messageId>|<callId>") → asks directed at that card's options. */
        val askedByCall: Map<String, Map<String, Set<Ask>>> = emptyMap(),
        val yourMessages: Int = 0,
    ) {
        fun asked(cardKey: String, ids: List<String>): Map<String, Set<Ask>> {
            if (cardKey.isNotEmpty()) askedByCall[cardKey]?.let { return it }
            return ids.mapNotNull { id -> asked[id]?.let { id to it } }.toMap()
        }
    }

    const val LEAD = "[Hermes HQ travel "
    private val MARK = Regex("""^\s*\[Hermes HQ travel ([fh]-[0-9a-f]{8}): (book|watch price)\]""")

    /** A departure–arrival range without a dangling dash when either end is missing. */
    fun timeRange(depart: String, arrive: String): String = when {
        depart.isEmpty() && arrive.isEmpty() -> ""
        arrive.isEmpty() -> depart
        depart.isEmpty() -> arrive
        else -> "$depart – $arrive"
    }

    /** "Example Air SFO → JFK (08:15 – 16:45)": a flight named in a message. */
    private fun named(f: Flight): String = timeRange(f.departTime, f.arriveTime).let { "${f.airline} ${f.routeLabel}" + if (it.isEmpty()) "" else " ($it)" }

    private fun insteadLine(earlier: String) = "Instead of the $earlier I asked for before: drop that one."

    private fun money(amount: Double, currency: String) = ShoppingCards.price(amount, currency, ShoppingCards.MESSAGE_LOCALE)

    /** [trip]: the card's trip line. [instead]: the flight from the same card asked to book before this one. */
    fun message(ask: Ask, flight: Flight, trip: String = "", instead: Flight? = null): String {
        val header = "[Hermes HQ travel ${flight.id}: ${ask.raw}]"
        val fareText = money(flight.price, flight.currency)
        val desc = "${named(flight)} for $fareText"
        val tripLine = if (trip.isEmpty()) "" else "\nTrip: $trip."
        return when (ask) {
            Ask.BOOK -> {
                val drop = instead?.let { "\n" + insteadLine(named(it)) } ?: ""
                "$header\nBook this flight for me: $desc.$drop$tripLine\n${flight.url}\nVerify the current fare, bag rules, and seat availability, then stop before final payment and confirm the total with me."
            }
            Ask.WATCH_PRICE -> "$header\nWatch the fare on this flight and tell me if it drops below $fareText: $desc.$tripLine\n${flight.url}"
        }
    }

    fun message(ask: Ask, hotel: Hotel, trip: Hotels? = null, instead: Hotel? = null): String {
        val header = "[Hermes HQ travel ${hotel.id}: ${ask.raw}]"
        val rate = when {
            hotel.pricePerNight != null -> " at ${money(hotel.pricePerNight, hotel.currency)}/night"
            hotel.totalPrice != null -> " for ${money(hotel.totalPrice, hotel.currency)} total"
            else -> ""
        }
        val bits = ArrayList<String>()
        if (trip != null) {
            val dates = listOf(trip.checkIn, trip.checkOut).filter { it.isNotEmpty() }.joinToString(" – ")
            if (dates.isNotEmpty()) bits += dates
            if (trip.guests.isNotEmpty()) bits += trip.guests
        }
        if (hotel.totalPrice != null && hotel.pricePerNight != null) bits += "${money(hotel.totalPrice, hotel.currency)} total"
        val context = if (bits.isEmpty()) "" else " (${bits.joinToString(", ")})"
        return when (ask) {
            Ask.BOOK -> {
                val drop = instead?.let { "\n" + insteadLine(it.name) } ?: ""
                "$header\nBook this hotel for me: ${hotel.name}$rate$context.$drop\n${hotel.url}\nVerify room availability, taxes, and cancellation terms, then stop before final payment and confirm the total with me."
            }
            Ask.WATCH_PRICE -> {
                val what = if (hotel.pricePerNight == null) "price" else "nightly rate"
                "$header\nWatch the $what for this hotel and tell me if it drops: ${hotel.name}$rate$context.\n${hotel.url}"
            }
        }
    }

    /** The one route every flight shares ("SFO → JFK"); nil when they differ. */
    fun sharedRoute(flights: List<Flight>): String? {
        val first = flights.firstOrNull()?.routeLabel ?: return null
        return first.takeIf { flights.all { f -> f.routeLabel == first } }
    }

    /** The line over a flight card's rows: the bot's trip, else the route every row shares; "" for none. */
    fun header(f: Flights): String = f.trip.ifEmpty { sharedRoute(f.flights) ?: "" }

    /** The header names the rows' route, so each row's top line is its times alone. */
    fun headerShowsRoute(f: Flights): Boolean {
        val first = f.flights.firstOrNull() ?: return false
        if (sharedRoute(f.flights) == null) return false
        return f.trip.isEmpty() || (f.trip.contains(first.origin) && f.trip.contains(first.destination))
    }

    /** "4.3/5": a guest rating (★ is for a hotel's class). */
    fun ratingWords(rating: Double): String = String.format(Locale.US, "%.1f/5", rating)

    /** The cancellation is free ("Free cancellation until Mar 4"). */
    fun freeCancellation(h: Hotel): Boolean = h.cancellation.lowercase().startsWith("free cancel")

    fun answer(text: String): Pair<String, Ask>? {
        if (!CardText.dropLeadingWhite(text).startsWith(LEAD)) return null
        val g = MARK.find(text) ?: return null
        return g.groupValues[1] to (Ask.entries.firstOrNull { it.raw == g.groupValues[2] } ?: return null)
    }

    fun cardKey(messageId: String, callId: String) = "$messageId|$callId"

    fun answers(messages: List<ChatMessage>, queued: List<String> = emptyList()): Answers {
        val asked = HashMap<String, MutableSet<Ask>>()
        val byCall = LinkedHashMap<String, HashMap<String, MutableSet<Ask>>>()
        // Option id → every card showing it before the ask ("show more" can show a flight again).
        val cardsFor = HashMap<String, MutableList<String>>()
        var yours = 0
        fun scan(text: String) {
            val (id, ask) = answer(text) ?: return
            asked.getOrPut(id) { LinkedHashSet() } += ask
            for (key in cardsFor[id] ?: emptyList()) byCall.getOrPut(key) { HashMap() }.getOrPut(id) { LinkedHashSet() } += ask
        }
        for (m in messages) when (m.role) {
            ChatMessage.Role.ASSISTANT -> for (c in CardText.tools(m)) {
                if (c.toolName !in TOOLS) continue
                val key = cardKey(m.id, c.toolCallId)
                val ids = if (c.toolName == FLIGHTS_TOOL) flights(c)?.flights?.map { it.id } else hotels(c)?.hotels?.map { it.id }
                ids ?: continue
                byCall[key] = HashMap()
                for (id in ids) cardsFor.getOrPut(id) { ArrayList() } += key
            }
            ChatMessage.Role.USER -> { yours++; CardText.texts(m).forEach(::scan) }
            ChatMessage.Role.SYSTEM -> Unit
        }
        queued.forEach(::scan)
        return Answers(asked.mapValues { it.value.toSet() }, byCall.mapValues { e -> e.value.mapValues { it.value.toSet() } }, yours)
    }

    /** Which of [ids] you asked to book last (queued answers are the newest): what a "Book … Instead" drops. */
    fun lastBooked(ids: Set<String>, messages: List<ChatMessage>, queued: List<String> = emptyList()): String? {
        val texts = messages.filter { it.role == ChatMessage.Role.USER }.flatMap(CardText::texts) + queued
        for (t in texts.asReversed()) {
            val (id, ask) = answer(t) ?: continue
            if (ask == Ask.BOOK && id in ids) return id
        }
        return null
    }

    /** Your bubble's words for a travel answer: "Book: Example Air SFO → JFK …", "Watch price: …". */
    fun bubbleWords(text: String): String? {
        val (_, ask) = answer(text) ?: return null
        val body = text.split("\n").drop(1).map(CardText::trim).firstOrNull { line ->
            line.isNotEmpty() && line.lowercase().let { !it.startsWith("https://") && !it.startsWith("http://") }
        } ?: ""
        val prefix = if (ask == Ask.BOOK) "Book" else "Watch price"
        val colon = body.indexOf(':')
        if (colon >= 0) {
            val tail = body.substring(colon + 1).trim { it == ' ' || it == '.' }
            if (tail.isNotEmpty()) return "$prefix: ${cut(tail, 72)}"
        }
        return prefix
    }

    /** "No exact match. Dropped: Nonstop only": the wishes the search let go of. */
    fun relaxedWords(f: Flights): String = "No exact match. Dropped: ${f.relaxedFilters.joinToString(", ")}"

    /** A hotel tile's second line: rating and neighbourhood, else address, distance, class, cancellation or breakfast. */
    fun subtitle(h: Hotel): String {
        val primary = listOfNotNull(h.rating?.let(::ratingWords), h.neighborhood.ifEmpty { null }).joinToString(" · ")
        val base = when {
            primary.isNotEmpty() -> primary
            h.address.isNotEmpty() -> h.address
            h.distance.isNotEmpty() -> h.distance
            h.stars != null -> "${h.stars}-star"
            h.cancellation.isNotEmpty() -> return h.cancellation
            else -> return h.breakfast
        }
        return if (freeCancellation(h)) "$base · Free cancellation" else base
    }

    /** Flights shown before "N more". */
    const val SHOWN_FLIGHTS = 4

    // ---- Ids and values ----

    fun flightId(airline: String, origin: String, destination: String, depart: String, url: String): String =
        "f-" + CardText.hash8(listOf(airline, origin, destination, depart, url).joinToString("\n") { CardText.trim(it) })

    fun hotelId(name: String, address: String, url: String): String = "h-" + CardText.hash8(listOf(name, address, url).joinToString("\n") { CardText.trim(it) })

    /** A field's words; a number where words are meant (`guests: 2`, `flight_number: 412`) reads as its digits. */
    private fun trimmed(v: JsonElement?): String {
        val p = v as? JsonPrimitive
        if (p != null && p !is JsonNull && !p.isString) {
            val n = p.content.toDoubleOrNull()
            if (n != null && n.isFinite() && kotlin.math.abs(n) < 1e15) return if (n == Math.rint(n)) n.toLong().toString() else n.toString()
        }
        return CardText.trimmed(v)
    }

    private fun cut(text: String, max: Int) = ShoppingCards.cut(text, max)
    private fun text(v: JsonElement?, max: Int): String = cut(CardText.lines(trimmed(v)).joinToString(" "), max)

    /** A list of short lines; one line written as plain words is a list of one. */
    private fun strings(v: JsonElement?, max: Int, length: Int): List<String> {
        val items = CardText.arr(v) ?: (CardText.str(v)?.let { listOf(v!!) } ?: emptyList())
        return items.map { text(it, length) }.filter { it.isNotEmpty() }.take(max)
    }

    private fun https(text: String): String? = CardText.https(text)?.let { text }

    private fun amount(v: JsonElement?): Double? {
        val p = v as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        val n = if (p.isString) ShoppingCards.decimal(CardText.trim(p.content).replace(",", "")) else p.content.toDoubleOrNull()
        return n?.takeIf { it.isFinite() && kotlin.math.abs(it) < 1e12 }
    }

    /** A fare or a room rate: more than nothing and less than any trip costs. */
    private fun fare(v: JsonElement?): Double? = amount(v)?.takeIf { it > 0 && it < 10_000_000 }

    /** A count, rounded, when it lies in [range]. */
    private fun whole(v: Double?, range: IntRange): Int? {
        if (v == null || !v.isFinite()) return null
        // Swift's `rounded()`: half away from zero.
        val r = if (v >= 0) kotlin.math.floor(v + 0.5) else kotlin.math.ceil(v - 0.5)
        return if (r >= range.first && r <= range.last) r.toInt() else null
    }

    private fun coordinate(v: JsonElement?, limit: Double): Double? = amount(v)?.takeIf { kotlin.math.abs(it) <= limit }
    private fun above(was: Double?, price: Double?): Double? = if (was != null && price != null && was > price) was else null

    private fun currency(v: JsonElement?): String {
        val code = trimmed(v).uppercase()
        return if (code.length == 3 && code.all { it in 'A'..'Z' }) code else "USD"
    }
}
