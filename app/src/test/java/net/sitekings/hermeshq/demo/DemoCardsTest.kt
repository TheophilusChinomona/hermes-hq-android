package net.sitekings.hermeshq.demo

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.chat.cards.AskCards
import net.sitekings.hermeshq.chat.cards.CardDelivery
import net.sitekings.hermeshq.chat.cards.ShoppingCards
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.ui.chat.TranscriptCards
import net.sitekings.hermeshq.ui.chat.cards.CardState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files

/** [cards] The demo gateway's "Launch check-in" chat draws an alert, an ask and a draft; a tap answers through the normal send. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DemoCardsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // One thread for the ChatSession, as in the app (see DemoGatewayTest).
    private val chatThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "demo-cards").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    private val chatScope = CoroutineScope(SupervisorJob() + chatThread)

    @After fun tearDown() { scope.cancel(); chatScope.cancel(); chatThread.close() }

    @Test fun theCardsChatDrawsEachKindAndAnAnswerSettlesItsCard() = runBlocking {
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" }).also { it.start() }
        val chat = ChatSession(DemoState.CARDS_CHAT, "juniper", "Juniper", conn, TranscriptCache(Files.createTempDirectory("demo-cards").toFile()), chatScope)
        withContext(chatThread) { chat.open() }
        withTimeout(10_000) { chat.state.first { !it.loading && it.messages.isNotEmpty() } }

        val cards = chat.messages.flatMap { m -> TranscriptCards.cards(m).map { m to it } }
        assertEquals(1, cards.count { it.second is TranscriptCards.Card.Ask })
        assertEquals(1, cards.count { it.second is TranscriptCards.Card.Draft })
        assertEquals(1, cards.count { it.second is TranscriptCards.Card.Alert })
        val draft = cards.firstNotNullOf { it.second as? TranscriptCards.Card.Draft }.draft
        assertEquals("team@example.com", draft.to)
        assertEquals(1, draft.thread.size)
        val alert = cards.firstNotNullOf { it.second as? TranscriptCards.Card.Alert }.alert
        assertEquals("Slack", alert.app)
        assertTrue(alert.link != null && alert.suggestedReply.isNotEmpty())
        val askCard = cards.firstNotNullOf { it.second as? TranscriptCards.Card.Ask }
        assertEquals(0, askCard.ask.recommended)
        assertTrue(AskCards.reply(askCard.ask, 0) != null && AskCards.reply(askCard.ask, 2) == null)
        assertTrue(CardState.of(chat.messages, emptyList()).askAnswers.isEmpty())

        // "Not yet" has no ready reply: the tap goes out at once through the chat's own send.
        withContext(chatThread) { chat.send(AskCards.choiceMessage(askCard.ask, 2)!!) }
        val answered = withTimeout(20_000) {
            chat.state.first { s -> CardState.of(s.messages, s.queuedText).askAnswers[askCard.rowId]?.delivery == CardDelivery.SENT && !s.busy }
        }
        val state = CardState.of(answered.messages, answered.queuedText)
        assertEquals(AskCards.Answer.Choice(3, "Not yet."), state.askAnswers[askCard.rowId]?.answer)
        withContext(chatThread) { chat.close() }; conn.stop()
    }

    /** [shopping] [travel] [proactive-deck] The "Offsite trip and gear" chat draws products, an order, flights, hotels and a deck. */
    @Test fun theRichCardsChatDrawsEachKind() = runBlocking {
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" }).also { it.start() }
        val chat = ChatSession(DemoState.RICH_CARDS_CHAT, "sage", "Sage", conn, TranscriptCache(Files.createTempDirectory("demo-rich").toFile()), chatScope)
        withContext(chatThread) { chat.open() }
        withTimeout(10_000) { chat.state.first { !it.loading && it.messages.isNotEmpty() } }

        val cards = chat.messages.flatMap { m -> TranscriptCards.cards(m) }
        val products = cards.filterIsInstance<TranscriptCards.Card.Products>().single().products
        assertEquals(listOf("Trail Runner 2", "Ridge Hiker Mid"), products.products.map { it.title })
        assertEquals("p-d6dc20a2", products.products[0].id)
        val order = cards.filterIsInstance<TranscriptCards.Card.Order>().single()
        assertTrue(!order.running)
        assertEquals(ShoppingCards.OrderState.WAITING, CardState.of(chat.messages, emptyList()).shopping.orderStates[order.callId])
        assertEquals(2, cards.filterIsInstance<TranscriptCards.Card.Flights>().single().flights.flights.size)
        assertEquals(2, cards.filterIsInstance<TranscriptCards.Card.Hotels>().single().hotels.hotels.size)
        val deck = cards.filterIsInstance<TranscriptCards.Card.Deck>().single().deck
        assertEquals(listOf("pt-0a1b2c3d4e", "pt-5f6a7b8c9d"), deck.tasks.map { it.id })
        // Every link in it is example.com.
        val urls = products.products.flatMap { listOf(it.url) + it.offers.map { o -> o.url } + it.images }
        assertTrue(urls.all { it.startsWith("https://example.com/") })
        withContext(chatThread) { chat.close() }; conn.stop()
    }
}
