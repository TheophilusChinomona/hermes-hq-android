package net.sitekings.hermeshq.models

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.demo.DemoState
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.settings.ProviderOption
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.file.Files

/** [model-presets] A model's saved Reasoning and Fast come back when it is picked again, as upstream ModelSwitcher. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ModelPresetsTest {
    private val chatThread = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "presets").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + chatThread)

    @After fun tearDown() { scope.cancel(); chatThread.close() }

    private val catalog = ProviderOption.list(HermesJson.parseToJsonElement("""
        {"providers":[{"slug":"anthropic","name":"Anthropic","models":["opus","haiku","sonnet","sonnet-fast"],
          "capabilities":{"opus":{"reasoning":true,"fast":true},"haiku":{"reasoning":false}}}]}
    """))

    @Test fun capabilitiesAreReadFromTheCatalog() {
        assertEquals(ModelCaps(fast = true, reasoning = true), ModelPresets.capabilities(catalog, "Anthropic", "opus"))
        assertEquals(ModelCaps(reasoning = false), ModelPresets.capabilities(catalog, "anthropic", "haiku"))
        assertNull(ModelPresets.capabilities(catalog, "anthropic", "sonnet"))
    }

    @Test fun aSavedFastPicksTheFastSiblingOnlyWithoutAFastTier() {
        val fast = ModelPreset(fast = true)
        assertEquals("sonnet-fast", ModelPresets.switchTarget(catalog, "anthropic", "sonnet", fast, restorePreset = true))
        assertEquals("sonnet", ModelPresets.switchTarget(catalog, "anthropic", "sonnet", fast, restorePreset = false))
        assertEquals("sonnet", ModelPresets.switchTarget(catalog, "anthropic", "sonnet", ModelPreset(), restorePreset = true))
        assertEquals("opus", ModelPresets.switchTarget(catalog, "anthropic", "opus", fast, restorePreset = true))
        assertEquals("haiku", ModelPresets.switchTarget(catalog, "anthropic", "haiku", fast, restorePreset = true))
    }

    @Test fun fastWorksThroughTheModelsOwnTierOrAFastSibling() {
        // Its own tier: on or off as the chat has it.
        assertEquals(ModelPresets.FastControl(true, false), ModelPresets.fastControl(catalog, "anthropic", "opus", false))
        assertEquals(ModelPresets.FastControl(true, true), ModelPresets.fastControl(catalog, "anthropic", "opus", true))
        // A sibling: the base is off, the sibling is on, and the switch goes between them.
        val base = ModelPresets.fastControl(catalog, "anthropic", "sonnet", false)
        assertEquals(ModelPresets.FastControl(true, false, "sonnet", "sonnet-fast"), base)
        assertTrue(base.isVariant)
        assertEquals(ModelPresets.FastControl(true, true, "sonnet", "sonnet-fast"), ModelPresets.fastControl(catalog, "anthropic", "sonnet-fast", true))
        // Neither: not supported, unless Fast is already on so it can be turned off.
        assertEquals(ModelPresets.FastControl(false, false), ModelPresets.fastControl(catalog, "anthropic", "haiku", false))
        assertEquals(ModelPresets.FastControl(true, true), ModelPresets.fastControl(catalog, "anthropic", "haiku", true))
        // No catalog yet: the same, from what the chat says.
        assertEquals(ModelPresets.FastControl(false, false), ModelPresets.fastControl(null, "anthropic", "opus", false))
    }

    @Test fun whatIsRestored() {
        assertEquals(ModelPresets.Restore("high", true), ModelPresets.restore(ModelCaps(true, true), ModelPreset("high", true), "medium"))
        assertEquals(ModelPresets.Restore("medium", false), ModelPresets.restore(ModelCaps(true, true), ModelPreset(), "medium"))
        assertEquals(ModelPresets.Restore(null, null), ModelPresets.restore(ModelCaps(reasoning = false), ModelPreset("high"), "medium"))
        assertEquals(ModelPresets.Restore(null, null), ModelPresets.restore(null, ModelPreset(), null))
        assertEquals("none", ModelPresets.normalizeConfigEffort(JsonPrimitive(false)))
        assertEquals("none", ModelPresets.normalizeConfigEffort(JsonPrimitive(" Disabled ")))
        assertEquals("xhigh", ModelPresets.normalizeConfigEffort(JsonPrimitive("XHigh")))
        assertNull(ModelPresets.normalizeConfigEffort(JsonPrimitive("")))
    }

    @Test fun aFastSiblingIsSwitchedToAndFromInTheDemo() = runBlocking {
        val conn = GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" })
        conn.start()
        assertTrue(conn.awaitReady(10_000))
        val chat = ChatSession(DemoState.ATLAS_CHAT, "default", "Atlas", conn, TranscriptCache(Files.createTempDirectory("fast").toFile()), scope)
        val prefs = ModelPrefs.get(ApplicationProvider.getApplicationContext(), chat.accountKey)
        prefs.setAllPresets(emptyMap())
        chat.modelPrefs = prefs
        withContext(chatThread) { chat.open() }
        withTimeout(10_000) { chat.state.first { !it.loading && chat.runtimeId != null } }
        withContext(chatThread) {
            ModelCatalogCache.store(chat.accountKey, chat.profile, ProviderOption.list(chat.modelOptions()))
            assertEquals(ChatSession.SwitchResult.Done, chat.switchModel("x-ai/grok-4", "openrouter", restorePreset = false))
            assertTrue(chat.setFast(true))
            assertEquals("x-ai/grok-4-fast", chat.state.value.model.model)
            assertEquals(true, prefs.preset("openrouter", "x-ai/grok-4").fast)
            assertTrue(chat.setFast(false))
            assertEquals("x-ai/grok-4", chat.state.value.model.model)
            assertEquals(false, prefs.preset("openrouter", "x-ai/grok-4").fast)
        }
        chat.close(); conn.stop()
    }

    @Test fun presetsMergeAndReplacePerModel() {
        val prefs = ModelPrefs.get(ApplicationProvider.getApplicationContext(), "presets@example.com")
        prefs.setAllPresets(emptyMap())
        prefs.setPreset("anthropic", "opus", ModelPreset(effort = "high"))
        prefs.setPreset("anthropic", "opus", ModelPreset(fast = true))
        assertEquals(ModelPreset("high", true), prefs.preset("anthropic", "opus"))
        prefs.replacePreset("anthropic", "opus", ModelPreset(effort = "low"))
        assertEquals(ModelPreset("low", null), prefs.preset("anthropic", "opus"))
        assertEquals(ModelPreset(), prefs.preset("anthropic", "haiku"))
    }

    @Test fun aSwitchInTheDemoPutsBackTheModelsSettings() = runBlocking {
        val conn = GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" })
        conn.start()
        assertTrue(conn.awaitReady(10_000))
        val chat = ChatSession(DemoState.ATLAS_CHAT, "default", "Atlas", conn, TranscriptCache(Files.createTempDirectory("presets").toFile()), scope)
        val prefs = ModelPrefs.get(ApplicationProvider.getApplicationContext(), chat.accountKey)
        prefs.setAllPresets(emptyMap())
        ModelPresets.forget(chat.accountKey)
        chat.modelPrefs = prefs
        withContext(chatThread) { chat.open() }
        withTimeout(10_000) { chat.state.first { !it.loading && chat.runtimeId != null } }
        withContext(chatThread) {
            ModelCatalogCache.store(chat.accountKey, chat.profile, ProviderOption.list(chat.modelOptions()))
            prefs.setPreset("anthropic", "claude-opus-4.5", ModelPreset("high", true))

            // Opus: its saved Thinking and its own Fast tier.
            assertEquals(ChatSession.SwitchResult.Done, chat.switchModel("claude-opus-4.5", "anthropic"))
            assertEquals("claude-opus-4.5", chat.state.value.model.model)
            assertEquals("high", chat.state.value.model.reasoningEffort)
            assertTrue(chat.state.value.model.fast)

            // Haiku doesn't reason: the session's reasoning is left alone, and nothing is saved for it.
            assertEquals(ChatSession.SwitchResult.Done, chat.switchModel("claude-haiku-4.5", "anthropic"))
            assertEquals("high", chat.state.value.model.reasoningEffort)
            assertEquals(ModelPreset(), prefs.preset("anthropic", "claude-haiku-4.5"))

            // Sonnet has nothing saved: the bot's own default (the demo's config says medium), saved for it.
            assertEquals(ChatSession.SwitchResult.Done, chat.switchModel("claude-sonnet-4.5", "anthropic"))
            assertEquals("medium", chat.state.value.model.reasoningEffort)
            assertEquals("medium", ModelPresets.profileEffort(chat.accountKey, "default"))

            // Thinking picked in the chat is remembered for the model in use.
            assertTrue(chat.setReasoning("low"))
            assertEquals("low", prefs.preset("anthropic", "claude-sonnet-4.5").effort)

            // Fast: Sonnet has none (Not on this model); Opus has its own tier, saved for it and set on the session.
            assertTrue(chat.state.value.model.fast)   // carried over from Opus, so it can still be turned off
            assertTrue(chat.setFast(false))
            assertEquals(false, chat.setFast(true))
            assertEquals("Fast is unavailable for this model.", chat.state.value.notice)
            assertEquals(ChatSession.SwitchResult.Done, chat.switchModel("claude-opus-4.5", "anthropic", restorePreset = false))
            assertTrue(chat.setFast(true))
            assertTrue(chat.state.value.model.fast)
            assertEquals(true, prefs.preset("anthropic", "claude-opus-4.5").fast)
            assertTrue(chat.setFast(false))
            assertEquals(false, chat.state.value.model.fast)
            assertEquals(ChatSession.SwitchResult.Done, chat.switchModel("claude-sonnet-4.5", "anthropic", restorePreset = false))
            assertTrue(chat.setReasoning("low"))
            prefs.setPreset("anthropic", "claude-opus-4.5", ModelPreset("high", true))

            // A pick that doesn't restore leaves the preset and the session alone.
            assertEquals(ChatSession.SwitchResult.Done, chat.switchModel("claude-opus-4.5", "anthropic", restorePreset = false))
            assertEquals("low", chat.state.value.model.reasoningEffort)
            assertEquals(ModelPreset("high", true), prefs.preset("anthropic", "claude-opus-4.5"))
        }
        chat.close(); conn.stop()
    }
}
