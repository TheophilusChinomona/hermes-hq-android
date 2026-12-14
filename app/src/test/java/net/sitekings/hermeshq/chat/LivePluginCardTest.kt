package net.sitekings.hermeshq.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.sitekings.hermeshq.chat.cards.MessageAlertCards
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.demo.DemoPluginCards
import net.sitekings.hermeshq.demo.DemoState
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files

/** [plugin-card] A plugin's card that arrives while the reply streams shows at once, and once when its row is stored. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LivePluginCardTest {
    private val chatThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "plugin-card").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + chatThread)

    @After fun tearDown() { scope.cancel(); chatThread.close() }

    @Test fun aLiveCardShowsAndStaysOnce() = runBlocking {
        val conn = GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" })
        conn.start()
        assertTrue(conn.awaitReady(10_000))
        val chat = ChatSession(DemoState.ATLAS_CHAT, "default", "Atlas", conn, TranscriptCache(Files.createTempDirectory("plugin-card").toFile()), scope)
        withContext(chatThread) { chat.open() }
        withTimeout(10_000) { chat.state.first { !it.loading && chat.runtimeId != null } }
        withContext(chatThread) { chat.send("How did the build go?") }

        // While the reply still streams: the card is there, as a notice carrying the plugin's card, after your message.
        val live = withTimeout(10_000) { chat.state.first { s -> s.messages.any { it.pluginCard != null && it.id.startsWith(ChatSession.PLUGIN_CARD_PREFIX) } } }
        val card = live.messages.single { it.pluginCard != null && it.rowId == null }
        assertEquals(DemoPluginCards.PLUGIN, card.pluginCard!!.pluginId)
        assertEquals(Role.SYSTEM, card.role)
        assertEquals(DemoPluginCards.TEXT, card.text)
        val alert = MessageAlertCards.alerts(card).single().second
        assertEquals("Build 128 passed: all 42 checks are green.", alert.body)

        // The reply ends and the page is read again: the stored row stands for it, shown once.
        withTimeout(15_000) { chat.state.first { s -> !s.busy && s.messages.any { it.role == Role.ASSISTANT && it.text == DemoGateway.REPLY && !it.pending } } }
        withContext(chatThread) { chat.refreshTail() }
        val settled = withTimeout(10_000) { chat.state.first { s -> s.messages.any { it.pluginCard != null && it.rowId != null } } }
        assertEquals(1, settled.messages.count { it.pluginCard?.cardId == card.pluginCard!!.cardId })
        val i = settled.messages.indexOfFirst { it.pluginCard != null }
        assertEquals(Role.USER, settled.messages[i - 1].role)
        chat.close(); conn.stop()
    }
}
