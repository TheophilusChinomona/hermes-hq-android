package net.sitekings.hermeshq.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.demo.DemoState
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.settings.MainBotRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files

/** [presence] A main-bot request shows its short title in the bubble and the queue; the bot gets the whole request. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SentTitlesTest {
    private val chatThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "titles").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + chatThread)

    @Before fun setUp() = SentTitles.clear()
    @After fun tearDown() { SentTitles.clear(); scope.cancel(); chatThread.close() }

    private val prompt = "Please restart Hermes so the demo plugin's page works.\n\nWhen you're done, tell me in a sentence what you did."
    private val title = MainBotRequest.restartTitle("Demo Page")

    @Test fun titlesStandForTheirPrompts() {
        SentTitles.note(prompt, title)
        assertEquals("Restart Hermes so Demo Page opens in Hermes HQ.", title)
        assertEquals(title, SentTitles.title("Please restart Hermes so the demo plugin's page works. When you're done, tell me in a sentence what you did."))
        assertEquals(prompt, SentTitles.prompt(" $title "))
        assertNull(SentTitles.prompt("Something else"))
        val stored = ChatMessage("stored-row-1", ChatMessage.Role.USER, listOf(Part.Text(prompt)))
        val bot = ChatMessage("stored-row-2", ChatMessage.Role.ASSISTANT, listOf(Part.Text(prompt)))
        assertEquals(listOf(title, prompt), SentTitles.applied(listOf(stored, bot)).map { it.text })
        // A title the same as its prompt, and the oldest past the limit, are not kept.
        SentTitles.note("Same words", "Same  words")
        assertNull(SentTitles.title("Same words"))
        (1..SentTitles.LIMIT).forEach { SentTitles.note("Request $it", "Title $it") }
        assertNull(SentTitles.title(prompt))
        assertEquals("Title 8", SentTitles.title("Request 8"))
    }

    @Test fun browserRequestsHaveTheirTitles() {
        MainBotRequest.noteStandingTitles()
        assertEquals(MainBotRequest.BROWSER_TITLE, SentTitles.title(MainBotRequest.browserInstall))
        assertEquals(MainBotRequest.BROWSER_UPDATE_TITLE, MainBotRequest.browserTitle(net.sitekings.hermeshq.browser.BrowserAddOn.request(update = true)))
        assertEquals(MainBotRequest.BROWSER_TITLE, MainBotRequest.browserTitle(MainBotRequest.browserInstall))
    }

    @Test fun theBubbleKeepsItsTitleAfterTheChatReadsItsRows() = runBlocking {
        val conn = GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" })
        conn.start()
        assertTrue(conn.awaitReady(10_000))
        val chat = ChatSession(DemoState.ATLAS_CHAT, "default", "Atlas", conn, TranscriptCache(Files.createTempDirectory("titles").toFile()), scope)
        withContext(chatThread) { chat.open() }
        withTimeout(10_000) { chat.state.first { !it.loading && chat.runtimeId != null } }
        withContext(chatThread) {
            SentTitles.note(prompt, title)
            chat.send(prompt, display = title)
            // A request waiting behind the reply is known by its whole words, so asking again sends it once.
            chat.send("Install the add-on, every step.", display = "Install the add-on.")
            assertEquals(listOf("Install the add-on, every step."), chat.queuedPrompts)
            assertEquals(listOf("Install the add-on."), chat.state.value.queuedText)
            assertEquals(MainBotRequest.Step.ALREADY_QUEUED, MainBotRequest.step(chat.queuedPrompts, "Install the add-on, every step."))
            assertEquals(MainBotRequest.Step.SEND, MainBotRequest.step(chat.queuedPrompts, prompt))
        }
        withTimeout(10_000) { chat.state.first { s -> s.messages.any { it.role == ChatMessage.Role.USER && it.text == title } } }
        withTimeout(20_000) { chat.state.first { !it.busy && it.queued.isEmpty() && it.messages.lastOrNull()?.role == ChatMessage.Role.ASSISTANT } }
        withContext(chatThread) { chat.refreshTail() }
        val settled = withTimeout(10_000) { chat.state.first { s -> s.messages.any { it.role == ChatMessage.Role.USER && it.rowId != null && it.text == title } } }
        assertTrue(settled.messages.none { it.role == ChatMessage.Role.USER && it.text.startsWith("Please restart Hermes") })
        chat.close(); conn.stop()
    }
}
