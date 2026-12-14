package net.sitekings.hermeshq.ui.render

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.chat.cards.CardWire
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.demo.DemoState
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.onboarding.FirstRun
import net.sitekings.hermeshq.onboarding.FirstRunCopy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files

/**
 * [page-talk] A page's `window.hermes.send` goes as a hidden turn (no bubble), a page comment shows its short words, and
 * Say Hello's greeting is a hidden turn too (upstream `sendHidden`, `send(_:display:)`, `ArrivalFirstWords`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PageTalkSendTest {
    private val chatThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "page-talk").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + chatThread)

    @After fun tearDown() { scope.cancel(); chatThread.close(); FirstRun.resetForTests() }

    private fun connected(): GatewayConnection =
        GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" }).also { it.start() }

    private suspend fun opened(conn: GatewayConnection): ChatSession {
        val chat = ChatSession(DemoState.ATLAS_CHAT, "default", "Atlas", conn, TranscriptCache(Files.createTempDirectory("page-talk").toFile()), scope)
        withContext(chatThread) { chat.open() }
        withTimeout(10_000) { chat.state.first { !it.loading && chat.runtimeId != null } }
        return chat
    }

    private fun users(chat: ChatSession) = chat.state.value.messages.filter { it.role == ChatMessage.Role.USER }.map { it.text }

    @Test fun aHiddenTurnShowsNoBubbleButGetsAReply() = runBlocking {
        val conn = connected()
        assertTrue(conn.awaitReady(10_000))
        val chat = opened(conn)
        val before = users(chat)
        val replies = chat.state.value.messages.count { it.role == ChatMessage.Role.ASSISTANT }
        withContext(chatThread) { chat.sendHidden("Run the site checks again") }
        assertTrue(chat.state.value.busy)
        assertEquals(before, users(chat))
        withTimeout(20_000) { chat.state.first { !it.busy } }
        assertEquals(before, users(chat))
        assertTrue(chat.state.value.messages.count { it.role == ChatMessage.Role.ASSISTANT } > replies)
        // Read back from history: the stored row is hidden, so it never draws.
        withContext(chatThread) { chat.refreshTail() }
        kotlinx.coroutines.delay(500)
        assertFalse(users(chat).any { it.contains("Run the site checks again") })
        chat.close(); conn.stop()
    }

    @Test fun aHiddenSendWaitsBehindARunningReplyWithItsQueueCard() = runBlocking {
        val conn = connected()
        assertTrue(conn.awaitReady(10_000))
        val chat = opened(conn)
        withContext(chatThread) { chat.send("Hello there"); chat.sendHidden("Make the chart blue") }
        assertEquals(listOf(ChatSession.HIDDEN_QUEUE_LABEL), chat.state.value.queued)
        withTimeout(30_000) { chat.state.first { !it.busy && it.queued.isEmpty() } }
        assertFalse(users(chat).any { it.contains("Make the chart blue") })
        chat.close(); conn.stop()
    }

    @Test fun aCommentShowsItsShortWords() = runBlocking {
        val conn = connected()
        assertTrue(conn.awaitReady(10_000))
        val chat = opened(conn)
        val target = PageTalk.Target("element", "Heading", "Signups", "body > h1")
        val (text, display) = PageTalk.message("Make it bigger", target, "signups.html")
        withContext(chatThread) { chat.send(text, display) }
        assertEquals(display, users(chat).last())
        // From history the bubble keeps the short words.
        assertEquals(display, CardWire.bubbleWords(text))
        withTimeout(20_000) { chat.state.first { !it.busy } }
        chat.close(); conn.stop()
    }

    @Test fun commentBubbleWordsAreOnlyAComment() {
        val (text, display) = PageTalk.message("Fix", PageTalk.Target("text", "Selected text", "per day", ""), "chart.html")
        assertEquals("On chart.html, about the words “per day”:\nFix", display)
        assertEquals(display, PageTalk.bubbleWords(text))
        assertNull(PageTalk.bubbleWords("On Monday, about the plan: let's talk"))
        assertNull(PageTalk.bubbleWords("Change the page’s file in place."))
    }

    @Test fun sayHelloGreetsOnceInAQuietChat() {
        FirstRun.expectGreeting("acct-a", "chat-1")
        assertFalse(FirstRun.takeGreeting("acct-b", "chat-1")) // another gateway's chat of the same id
        assertTrue(FirstRun.takeGreeting("acct-a", "chat-1"))
        assertFalse(FirstRun.takeGreeting("acct-a", "chat-1"))
        assertTrue(FirstRun.greets(running = false, queued = 0, typed = "", lastIsMine = false))
        assertFalse(FirstRun.greets(running = true, queued = 0, typed = "", lastIsMine = false))
        assertFalse(FirstRun.greets(running = false, queued = 1, typed = "", lastIsMine = false))
        assertFalse(FirstRun.greets(running = false, queued = 0, typed = "Hi", lastIsMine = false))
        assertFalse(FirstRun.greets(running = false, queued = 0, typed = "", lastIsMine = true))
        assertTrue(FirstRunCopy.GREETING_PROMPT.startsWith("I've just connected you to Hermes HQ, the Android app for Hermes"))
        assertTrue(FirstRunCopy.GREETING_PROMPT.endsWith("Don't use any tools, don't list what you can do, and don't mention this message."))
    }
}
