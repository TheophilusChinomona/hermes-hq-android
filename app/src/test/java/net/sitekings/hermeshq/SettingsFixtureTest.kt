package net.sitekings.hermeshq

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.settings.ConfigPath
import net.sitekings.hermeshq.settings.ConfigStore
import net.sitekings.hermeshq.settings.ModelChoice
import net.sitekings.hermeshq.settings.ModelSetOutcome
import net.sitekings.hermeshq.settings.SettingsApi
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Settings against upstream's settings fixture (windows/ci/fixtures/settings-gateway.py, run with --hermes-cookies
 * --own-profile-configs). Skipped unless HERMES_SETTINGS_FIXTURE_CREDENTIALS names the credentials file it wrote.
 */
class SettingsFixtureTest {
    private val credsPath = System.getenv("HERMES_SETTINGS_FIXTURE_CREDENTIALS")

    @Test fun gatewayAndBotSettings() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val creds = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val url = creds.str("url")!!
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        fun state(): JsonObject = OkHttpClient().newCall(Request.Builder().url("$url/__settings/state").build()).execute().use {
            HermesJson.parseToJsonElement(it.body!!.string()).jsonObject
        }
        // Back to the fixture's seed, so the test can run again on the same fixture.
        OkHttpClient().newCall(Request.Builder().url("$url/__settings/reset").post(ByteArray(0).toRequestBody()).build()).execute().close()
        try {
            val http = GatewayHttp(SignIn.password(url, creds.str("username")!!, creds.str("password")!!), onAccountChanged = {}, onRejected = {})
            SignIn.restore(http)
            val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
            conn.start()
            assertTrue("socket ready", conn.awaitReady(20_000))

            // Gateway config: an approval-mode change goes out as a sparse patch after the pause.
            val gateway = SettingsApi(conn)
            val store = ConfigStore.over(gateway, scope)
            store.load()
            withTimeout(20_000) { store.state.first { it.phase == ConfigStore.Phase.Ready } }
            assertEquals("smart", ConfigPath.get(store.state.value.config, "approvals.mode")?.let { (it as JsonPrimitive).content })
            assertTrue("schema read", store.state.value.schema.containsKey("approvals.mode"))
            store.set("approvals.mode", JsonPrimitive("manual"))
            withTimeout(10_000) { while (ConfigPath.get(state()["config"], "approvals.mode") != JsonPrimitive("manual")) delay(100) }
            assertNull(store.state.value.failure)
            assertEquals("other keys untouched", JsonPrimitive(3000), ConfigPath.get(state()["config"], "memory.memory_char_limit"))

            // Gateway model: plain, then an expensive one that the gateway asks about first.
            val providers = gateway.modelOptions()
            assertTrue(providers.any { it.slug == "anthropic" && it.isReady })
            assertEquals(ModelSetOutcome.Saved(ModelChoice("anthropic", "claude-sonnet-5")),
                gateway.setMainModel(ModelChoice("anthropic", "claude-sonnet-5"), null, confirm = false))
            assertEquals(ModelChoice("anthropic", "claude-sonnet-5"), gateway.modelInfo())
            val ultra = ModelChoice("anthropic", "claude-opus-ultra")
            assertTrue(gateway.setMainModel(ultra, null, confirm = false) is ModelSetOutcome.Confirm)
            assertEquals(ModelSetOutcome.Saved(ultra), gateway.setMainModel(ultra, null, confirm = true))

            // A provider key: sent once, then the provider is set up. The fixture reports only that it is set.
            assertTrue(providers.first { it.slug == "openai" }.let { !it.isReady && it.keyEnv == "OPENAI_API_KEY" })
            gateway.setEnv("OPENAI_API_KEY", "sk-fixture-typed-0000", providerSetup = true)
            assertTrue(gateway.modelOptions().first { it.slug == "openai" }.isReady)
            assertTrue(gateway.env().first { it.key == "OPENAI_API_KEY" }.isSet)
            gateway.deleteEnv("OPENAI_API_KEY")

            // One bot: its own model and config, the default's left alone.
            val ivy = SettingsApi(conn, "ivy")
            assertEquals(ModelSetOutcome.Saved(ModelChoice("openrouter", "qwen/qwen3-coder")),
                ivy.setMainModel(ModelChoice("openrouter", "qwen/qwen3-coder"), null, confirm = false))
            assertEquals(ModelChoice("openrouter", "qwen/qwen3-coder"), ivy.modelInfo())
            assertEquals(ModelChoice("anthropic", "claude-opus-ultra"), gateway.modelInfo())
            val ivyStore = ConfigStore.over(ivy, scope)
            ivyStore.load()
            withTimeout(20_000) { ivyStore.state.first { it.phase == ConfigStore.Phase.Ready } }
            ivyStore.set("approvals.mode", JsonPrimitive("off"))
            ivyStore.flush()
            withTimeout(10_000) {
                while (ConfigPath.get(state()["configs"], "ivy.approvals.mode") != JsonPrimitive("off")) delay(100)
            }
            assertEquals(JsonPrimitive("manual"), ConfigPath.get(state()["config"], "approvals.mode"))

            // Name and role: one profiles.configure after a fresh read, the server's meta kept.
            val outcome = ivy.saveIdentity("Ivy Prime", "Reads the docs and answers questions.")
            assertTrue("identity saved: $outcome", outcome.saved)
            val after = state()
            val profile = after["profiles"]!!.jsonObject["ivy"]!!.jsonObject
            assertEquals(JsonPrimitive("Ivy Prime"), ConfigPath.get(profile["ui_meta"], "hermes-bots.title"))
            assertEquals(JsonPrimitive("Reads the docs and answers questions."), profile["description"])
            val write = after["writes"]!!.jsonArray.map { it.jsonObject }.last { it.str("method") == "profiles.configure" }
            val sent = ConfigPath.get(write["params"], "ui_meta.hermes-bots")!!.jsonObject
            assertTrue("local-only keys never sent", "image" !in sent && "pet" !in sent && "chat" !in sent)

            // Routes this fixture doesn't serve answer its catch-all `{}`: no tool groups and an empty SOUL.md, not failures.
            assertEquals(emptyList<Any>(), ivy.toolsets())
            assertEquals(net.sitekings.hermeshq.settings.SoulDocument("", false), ivy.soul())

            assertTrue(gateway.hermesVersion()!!.isNotEmpty())
            conn.stop()
        } finally {
            scope.cancel()
        }
    }
}
