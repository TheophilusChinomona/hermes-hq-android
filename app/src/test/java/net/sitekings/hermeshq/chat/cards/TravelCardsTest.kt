package net.sitekings.hermeshq.chat.cards

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [travel] The iPhone's Tests/GrokFeatures/TravelCardsTests.swift vectors: parsing, messages, bubble words, answers. */
class TravelCardsTest {
    private fun s(v: String) = JsonPrimitive(v)
    private fun n(v: Number) = JsonPrimitive(v)
    private fun obj(vararg p: Pair<String, JsonElement>) = JsonObject(mapOf(*p))
    private fun arr(vararg e: JsonElement) = JsonArray(e.toList())

    private val flightsArgs = obj(
        "step" to s("Checking the fare"), "note" to s("Best morning departures to New York."),
        "relaxed_filters" to arr(s("Nonstop only")), "follow_ups" to arr(s("Show business class"), s("Return Sunday")),
        "flights" to arr(
            obj("airline" to s("Example Air"), "flight_number" to s("EA 412"), "origin" to s("sfo"), "destination" to s("jfk"),
                "depart_time" to s("08:15"), "arrive_time" to s("16:45"), "duration" to s("5h 30m"), "stops" to n(0), "cabin" to s("Economy"),
                "fare_tier" to s("Main Cabin"), "price" to n(348), "was" to n(412), "currency" to s("USD"), "url" to s("https://example.com/flights/ea412"),
                "badge" to s("Best"), "carry_on" to s("1 carry-on included"), "checked_bag" to s("$35 first bag"),
                "change_rule" to s("Free changes, pay fare difference"), "refund_rule" to s("Credit for cancellations before departure"),
                "why" to arr(s("Nonstop with full carry-on included")), "caution" to arr(s("Seat selection extra at front"))),
            obj("airline" to s("CloudJet"), "flight_number" to s("CJ 88"), "origin" to s("SFO"), "destination" to s("JFK"),
                "depart_time" to s("10:05"), "arrive_time" to s("20:10"), "duration" to s("7h 05m"), "stops" to n(1), "stop_summary" to s("1 stop · DEN"),
                "cabin" to s("Economy"), "price" to n(279), "currency" to s("USD"), "url" to s("https://example.com/flights/cj88"),
                "segments" to arr(
                    obj("airline" to s("CloudJet"), "flight_number" to s("CJ 88"), "origin" to s("SFO"), "destination" to s("DEN"),
                        "depart_time" to s("10:05"), "arrive_time" to s("13:30"), "duration" to s("2h 25m"), "layover" to s("1h 15m layover in Denver")),
                    obj("airline" to s("CloudJet"), "flight_number" to s("CJ 91"), "origin" to s("DEN"), "destination" to s("JFK"),
                        "depart_time" to s("14:45"), "arrive_time" to s("20:10"), "duration" to s("3h 25m")),
                )),
            obj("airline" to s("Bad Air"), "origin" to s("SFO"), "destination" to s("JFK"), "price" to n(99), "url" to s("http://insecure.example.com/bad")),
        ),
    )
    private val hotelsArgs = obj(
        "location" to s("Manhattan, NY"), "check_in" to s("Dec 12"), "check_out" to s("Dec 15"), "guests" to s("2 guests"),
        "note" to s("Top rated stays near Midtown."),
        "hotels" to arr(
            obj("name" to s("The Harbor House"), "neighborhood" to s("SoHo"), "address" to s("120 Crosby St, New York, NY 10012"),
                "latitude" to n(40.7243), "longitude" to n(-73.9975), "stars" to n(4), "rating" to n(9.2), "reviews" to n(842),
                "price_per_night" to n(289), "total_price" to n(960), "was" to n(340), "currency" to s("USD"),
                "url" to s("https://example.com/hotels/harbor-house"), "image" to s("https://example.com/img/h1.jpg"),
                "images" to arr(s("https://example.com/img/h1.jpg"), s("https://example.com/img/h2.jpg"), s("https://example.com/img/h3.jpg")),
                "badge" to s("Free cancel"), "cancellation" to s("Free cancellation until Dec 10"),
                "amenities" to arr(s("Wi-Fi"), s("Gym"), s("Rooftop bar"))),
            obj("name" to s("Out-of-bounds Coord Inn"), "address" to s("555 Example Ave"), "latitude" to n(999), "longitude" to n(-200),
                "price" to n(199), "url" to s("https://example.com/hotels/oob")),
        ),
    )
    private fun flightsCall(id: String = "t-f1") = Part.Tool(id, TravelCards.FLIGHTS_TOOL, flightsArgs.toString(), result = JsonPrimitive(""), completedAt = 1.0)
    private fun hotelsCall() = Part.Tool("t-h1", TravelCards.HOTELS_TOOL, hotelsArgs.toString(), result = JsonPrimitive(""), completedAt = 1.0)
    private fun bot(id: String, t: Part.Tool) = ChatMessage(id, ChatMessage.Role.ASSISTANT, listOf(t))
    private fun you(id: String, text: String) = ChatMessage(id, ChatMessage.Role.USER, listOf(Part.Text(text)))

    @Test fun flightsParseValidateAndTrackBookingState() {
        val parsed = TravelCards.flights(flightsCall())!!
        assertEquals(2, parsed.flights.size)
        assertEquals(listOf("Nonstop only"), parsed.relaxedFilters)
        assertEquals("SFO → JFK", parsed.flights[0].routeLabel)
        assertEquals("Nonstop", parsed.flights[0].stopsLabel)
        assertEquals(2, parsed.flights[1].segments.size)
        val flight = parsed.flights[0]
        val book = TravelCards.message(TravelCards.Ask.BOOK, flight)
        assertEquals(flight.id to TravelCards.Ask.BOOK, TravelCards.answer(book))
        assertTrue(TravelCards.bubbleWords(book)!!.startsWith("Book:"))
        assertTrue(CardWire.bubbleWords(book)!!.startsWith("Book:"))
        val answers = TravelCards.answers(listOf(bot("m1", flightsCall()), you("m2", book)))
        assertEquals(setOf(TravelCards.Ask.BOOK), answers.asked[flight.id])
        assertTrue(CardWire.isAnswer(book))
    }

    @Test fun hotelsParseNormalizeCoordsAndDedupeImages() {
        val parsed = TravelCards.hotels(hotelsCall())!!
        assertEquals(2, parsed.hotels.size)
        val h0 = parsed.hotels[0]
        assertTrue(h0.hasCoordinates); assertEquals(40.7243, h0.latitude!!, 0.0); assertEquals(-73.9975, h0.longitude!!, 0.0)
        assertEquals(4.6, h0.rating!!, 1e-9)
        assertEquals(3, h0.images.size)
        assertEquals(listOf("Wi-Fi", "Gym", "Rooftop bar"), h0.amenities)
        assertFalse(parsed.hotels[1].hasCoordinates)
    }

    @Test fun unknownStopsAreNotNonstop() {
        val base = mapOf<String, JsonElement>("airline" to s("Example Air"), "origin" to s("SFO"), "destination" to s("LHR"), "price" to n(612), "url" to s("https://example.com/f/1"))
        val bare = TravelCards.flight(JsonObject(base))!!
        assertNull(bare.stops); assertEquals("", bare.stopsLabel)
        assertEquals("", TravelCards.flight(JsonObject(base + ("segments" to arr(obj("origin" to s("SFO"), "destination" to s("LHR"))))))?.stopsLabel)
        assertEquals("Nonstop", TravelCards.flight(JsonObject(base + ("stops" to n(0))))?.stopsLabel)
    }

    @Test fun aFlightCardSaysItsTripOnce() {
        val rows = listOf(
            obj("airline" to s("Example Air"), "origin" to s("SFO"), "destination" to s("JFK"), "depart_time" to s("8:05 AM"), "arrive_time" to s("4:40 PM +1"),
                "price" to n(348), "url" to s("https://example.com/f/1")),
            obj("airline" to s("CloudJet"), "origin" to s("SFO"), "destination" to s("JFK"), "depart_time" to s("10:05 AM"), "price" to n(279), "url" to s("https://example.com/f/2")),
        )
        val trip = "SFO → JFK · Fri Mar 6 – Mon Mar 9 · Round trip · 2 adults"
        val withTrip = TravelCards.flights(obj("trip" to s(trip), "flights" to JsonArray(rows)))!!
        assertEquals(trip, withTrip.trip)
        assertEquals(trip, TravelCards.header(withTrip)); assertTrue(TravelCards.headerShowsRoute(withTrip))
        val plain = TravelCards.flights(obj("flights" to JsonArray(rows)))!!
        assertTrue(plain.trip.isEmpty()); assertEquals("SFO → JFK", TravelCards.sharedRoute(plain.flights))
        assertEquals("SFO → JFK", TravelCards.header(plain)); assertTrue(TravelCards.headerShowsRoute(plain))
        val other = obj("airline" to s("Example Air"), "origin" to s("OAK"), "destination" to s("JFK"), "price" to n(301), "url" to s("https://example.com/f/3"))
        val mixed = TravelCards.flights(obj("flights" to JsonArray(rows + other)))!!
        assertNull(TravelCards.sharedRoute(mixed.flights)); assertTrue(TravelCards.header(mixed).isEmpty()); assertFalse(TravelCards.headerShowsRoute(mixed))
        val book = TravelCards.message(TravelCards.Ask.BOOK, withTrip.flights[0], withTrip.trip)
        assertTrue(book.contains("\nTrip: $trip.\n"))
        assertTrue(TravelCards.bubbleWords(book)!!.startsWith("Book: Example Air"))
        assertTrue(TravelCards.message(TravelCards.Ask.WATCH_PRICE, withTrip.flights[0], withTrip.trip).contains(trip))
        assertFalse(TravelCards.message(TravelCards.Ask.BOOK, withTrip.flights[0]).contains("Trip:"))
    }

    @Test fun bookingInsteadDropsTheEarlierPick() {
        val parsed = TravelCards.flights(flightsCall())!!
        val message = TravelCards.message(TravelCards.Ask.BOOK, parsed.flights[1], instead = parsed.flights[0])
        assertTrue(message.contains("Instead of the Example Air SFO → JFK (08:15 – 16:45) I asked for before: drop that one."))
        assertEquals(parsed.flights[1].id, TravelCards.answer(message)?.first)
        assertTrue(TravelCards.bubbleWords(message)!!.startsWith("Book: CloudJet"))
        assertFalse(TravelCards.message(TravelCards.Ask.BOOK, parsed.flights[1]).contains("drop that one"))
        val hotels = TravelCards.hotels(hotelsCall())!!
        assertTrue(TravelCards.message(TravelCards.Ask.BOOK, hotels.hotels[1], instead = hotels.hotels[0]).contains("The Harbor House I asked for before: drop that one."))
        val (x, z) = parsed.flights[0] to parsed.flights[1]
        val chat = listOf(bot("m1", flightsCall()), you("u1", TravelCards.message(TravelCards.Ask.BOOK, z)), you("u2", TravelCards.message(TravelCards.Ask.BOOK, x, instead = z)))
        assertEquals(x.id, TravelCards.lastBooked(setOf(x.id, z.id), chat))
        assertEquals(z.id, TravelCards.lastBooked(setOf(z.id), chat))
        assertEquals(z.id, TravelCards.lastBooked(setOf(x.id, z.id), chat, listOf(TravelCards.message(TravelCards.Ask.BOOK, z))))
        assertNull(TravelCards.lastBooked(setOf(x.id), chat.take(2)))
    }

    @Test fun anAskMarksEveryCardShowingThatOption() {
        val flight = TravelCards.flights(flightsCall())!!.flights.first()
        val msgs = listOf(bot("m1", flightsCall("t-f1")), bot("m2", flightsCall("t-f2")), you("u1", TravelCards.message(TravelCards.Ask.BOOK, flight)), bot("m3", flightsCall("t-f3")))
        val answers = TravelCards.answers(msgs)
        assertEquals(setOf(TravelCards.Ask.BOOK), answers.asked("m1|t-f1", listOf(flight.id))[flight.id])
        assertEquals(setOf(TravelCards.Ask.BOOK), answers.asked("m2|t-f2", listOf(flight.id))[flight.id])
        assertTrue(answers.asked("m3|t-f3", listOf(flight.id)).isEmpty())
    }

    @Test fun hotelTilesSayRatingAndFreeCancellation() {
        val hotels = TravelCards.hotels(hotelsCall())!!
        assertEquals("4.6/5 · SoHo · Free cancellation", TravelCards.subtitle(hotels.hotels[0]))
        assertTrue(TravelCards.freeCancellation(hotels.hotels[0])); assertFalse(TravelCards.freeCancellation(hotels.hotels[1]))
        val totalOnly = TravelCards.hotel(obj("name" to s("Example Stay"), "url" to s("https://example.com/h/9"), "total_price" to n(790)))
        assertNotNull(totalOnly)
        val watch = TravelCards.message(TravelCards.Ask.WATCH_PRICE, totalOnly!!)
        assertTrue(watch.contains("Watch the price for this hotel")); assertFalse(watch.contains("nightly"))
        assertTrue(TravelCards.message(TravelCards.Ask.WATCH_PRICE, hotels.hotels[0]).contains("nightly rate"))
        assertEquals("No exact match. Dropped: Nonstop only", TravelCards.relaxedWords(TravelCards.flights(flightsCall())!!))
    }
}
