package net.sitekings.hermeshq.ui.chat

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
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
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.demo.DemoState
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.models.ModelCatalogCache
import net.sitekings.hermeshq.models.ModelPrefs
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.settings.ProviderOption
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files

/** The chat's Thinking & Controls sheet: Fast sits above Skip Approvals, switches with the model's tier, and says when the model has none. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FastSwitchTest {
    @get:Rule val rule = createComposeRule()
    private val chatThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "fast").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + chatThread)

    @After fun tearDown() { scope.cancel(); chatThread.close() }

    @Test fun fastShowsNotOnThisModelThenSwitchesOnOpus() = runBlocking {
        val conn = GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" })
        conn.start()
        assertTrue(conn.awaitReady(10_000))
        val chat = ChatSession(DemoState.ATLAS_CHAT, "default", "Atlas", conn, TranscriptCache(Files.createTempDirectory("fastsheet").toFile()), scope)
        val prefs = ModelPrefs.get(ApplicationProvider.getApplicationContext(), chat.accountKey)
        prefs.setAllPresets(emptyMap())
        chat.modelPrefs = prefs
        withContext(chatThread) { chat.open() }
        withTimeout(10_000) { chat.state.first { !it.loading && chat.runtimeId != null } }
        withContext(chatThread) {
            ModelCatalogCache.store(chat.accountKey, chat.profile, ProviderOption.list(chat.modelOptions()))
            chat.switchModel("claude-sonnet-4.5", "anthropic", restorePreset = false)
        }
        rule.setContent { ThinkingSheet(chat, Head.default("default"), ChatSheets()) {} }
        rule.waitForIdle()
        rule.onNodeWithText("Fast", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Not on this model", useUnmergedTree = true).assertExists()
        withContext(chatThread) { chat.switchModel("claude-opus-4.5", "anthropic", restorePreset = false) }
        rule.waitForIdle()
        rule.onNodeWithText("The model's quicker tier, in this chat", useUnmergedTree = true).assertExists()
        assertFalse(chat.state.value.model.fast)
        rule.onNodeWithText("Fast").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.waitUntil(8_000) { chat.state.value.model.fast }
        assertEquals(true, prefs.preset("anthropic", "claude-opus-4.5").fast)
        chat.close(); conn.stop()
    }
}
