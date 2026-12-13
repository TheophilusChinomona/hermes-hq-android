package net.sitekings.hermeshq.demo

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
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
import net.sitekings.hermeshq.chat.attachments.AttachmentCenter
import net.sitekings.hermeshq.chat.render.LinkPreviews
import net.sitekings.hermeshq.chat.render.MermaidParser
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.MarkdownText
import net.sitekings.hermeshq.ui.attachments.ChatMediaContext
import net.sitekings.hermeshq.ui.attachments.LocalChatMedia
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files

/** The demo's "Launch week summary" chat: a table, formulas, a diagram, a video, a link and a page, all served offline. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h2600dp-xxhdpi")
class DemoRichTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // One thread for the ChatSession, as in the app (see DemoGatewayTest).
    private val chatThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "demo-rich-render").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    private val chatScope = CoroutineScope(SupervisorJob() + chatThread)

    @After fun tearDown() { scope.cancel(); chatScope.cancel(); chatThread.close(); LinkPreviews.stub = null }

    @Test fun theRichChatDrawsEveryKindFromTheDemoGateway() {
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" }).also { it.start() }
        val reply = runBlocking {
            val chat = ChatSession(DemoRich.CHAT, "scout", "Scout", conn, TranscriptCache(Files.createTempDirectory("demo-rich-render").toFile()), chatScope)
            withContext(chatThread) { chat.open() }
            withTimeout(10_000) { chat.state.first { !it.loading && it.messages.isNotEmpty() } }
            val text = chat.messages.last().text
            withContext(chatThread) { chat.close() }
            text
        }
        assertTrue(reply.contains("| Channel |") && reply.contains("::preview{") && reply.contains("MEDIA:/home/demo/clips/"))
        assertNotNull(MermaidParser.parse(reply.substringAfter("```mermaid\n").substringBefore("```")))
        // The video and page come down through the gateway's normal download.
        val clip = File.createTempFile("clip", ".mp4")
        val answer = runBlocking { http.download("/api/fs/download", listOf("path" to "/home/demo/clips/launch-teaser.mp4"), clip, 1L shl 20) }
        assertTrue(answer.ok)
        assertArrayEquals(DemoRich.file("/home/demo/clips/launch-teaser.mp4"), clip.readBytes())
        val missing = runBlocking { http.download("/api/fs/download", listOf("path" to "/etc/hosts"), File.createTempFile("missing", ".bin"), 1L shl 20) }
        assertTrue(!missing.ok)
        assertTrue("no personal data", Regex("""https?://(?!example\.com)""").find(reply) == null)

        val dir = Files.createTempDirectory("demo-rich-media").toFile()
        val center = AttachmentCenter(conn, scope, File(dir, "staging"), File(dir, "cache"), null)
        val media = ChatMediaContext(center, "scout", DemoRich.CHAT, "scout|${DemoRich.CHAT}")
        LinkPreviews.stub = mapOf("https://example.com/docs/launch" to null)
        rule.setContent {
            HermesTheme {
                CompositionLocalProvider(LocalChatMedia provides media) {
                    Column(Modifier.background(Color.White).padding(12.dp).width(380.dp)) { MarkdownText(reply, Color.Black) }
                }
            }
        }
        rule.waitUntil(15_000) { rule.onAllNodesCount("Interactive page · signups-dashboard.html") > 0 }
        rule.onNodeWithText("4 rows · 7 columns").assertExists()
        rule.onNodeWithText("launch-teaser.mp4").assertExists()
        rule.onNodeWithText("example.com/docs/launch").assertExists()
        assertEquals(1, rule.onAllNodesCount("Weekly Signups"))
        rule.onRoot().captureRoboImage("build/shots/demo-rich.png")
        conn.stop()
    }

    private fun androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>.onAllNodesCount(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size
}
