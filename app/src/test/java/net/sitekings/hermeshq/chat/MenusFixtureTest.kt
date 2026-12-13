package net.sitekings.hermeshq.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.settings.ProviderOption
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The chat's menus and composer end to end against upstream's menus fixture (windows/ci/fixtures/menus-gateway.py):
 * model state and switching (with the expensive-model confirm), Thinking, the commands catalog, typed commands, a
 * rewind, Branch, Export and the chat folder. Skipped unless HERMES_MENUS_CREDENTIALS names the credentials file the
 * fixture wrote.
 */
class MenusFixtureTest {
    private val credsPath = System.getenv("HERMES_MENUS_CREDENTIALS")
    private val trip = "20261005_090000_menus001"

    @Test fun menusAgainstFixture() = runBlocking {
        assumeTrue("menus fixture not running", credsPath != null && File(credsPath).exists())
        val creds = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val url = creds.str("url")!!
        val raw = OkHttpClient()
        fun control(path: String, body: String? = null): String {
            val req = Request.Builder().url(url + path).let {
                if (body == null) it.get() else it.post(body.toRequestBody("application/json".toMediaType()))
            }.build()
            return raw.newCall(req).execute().use { it.body?.string() ?: "" }
        }
        control("/__menus/reset", "{}")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val account = SignIn.password(url, creds.str("username")!!, creds.str("password")!!)
            val http = GatewayHttp(account, onAccountChanged = {}, onRejected = {})
            SignIn.restore(http)
            val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
            conn.start()
            assertTrue("socket ready", conn.awaitReady(20_000))

            val chat = ChatSession(trip, "default", "Trip planning", conn, TranscriptCache(Files.createTempDirectory("tc").toFile()), scope)
            chat.open()
            withTimeout(30_000) { chat.state.first { !it.loading && it.messages.isNotEmpty() } }
            withTimeout(15_000) { chat.state.first { it.model.model.isNotEmpty() } }
            assertEquals("/fixture", chat.state.value.model.cwd)

            // All Models: model.options, then a plain switch and an expensive one that asks first.
            val providers = ProviderOption.list(chat.modelOptions())
            assertTrue(providers.any { it.slug == "anthropic" && "claude-opus-4-5-20251101" in it.models })
            assertEquals(ChatSession.SwitchResult.Done, chat.switchModel("gpt-5.5", "openai-codex"))
            assertEquals("gpt-5.5", chat.state.value.model.model)
            val ask = chat.switchModel("claude-opus-4-5-20251101", "anthropic")
            assertTrue("expensive model confirms: $ask", ask is ChatSession.SwitchResult.Confirm)
            assertEquals(ChatSession.SwitchResult.Done, chat.switchModel("claude-opus-4-5-20251101", "anthropic", confirmed = true))
            assertEquals("Opus 4.5", chat.state.value.model.pill)
            assertTrue(chat.setReasoning("high"))
            assertEquals("high", chat.state.value.model.reasoningEffort)

            // Commands: the catalog, and a typed /status shown as a slash row.
            val catalog = chat.commandsCatalog(fresh = true)
            val sections = SlashCatalog.sections(catalog)
            assertTrue(sections.map { it.title }.containsAll(listOf("Session", "Configuration")))
            assertTrue(sections.any { it.title == "Skills" })
            chat.send("/status")
            val row = withTimeout(20_000) {
                chat.state.first { s -> s.slashCommands.values.contains("/status") && s.messages.any { it.id in s.slashCommands && it.text != "Running…" } }
            }.let { s -> s.messages.first { it.id in s.slashCommands } }
            assertFalse(row.text.startsWith("error:"))
            chat.runSlash("/nonsense-command")
            withTimeout(20_000) { chat.state.first { s -> s.messages.count { it.id in s.slashCommands && it.text != "Running…" } >= 2 } }

            // Export: every stored row, in the web's shape.
            val (name, text) = chat.exportJson()
            assertEquals("trip-planning-20261005.json", name)
            val payload = Json.parseToJsonElement(text).jsonObject
            assertTrue((payload["message_count"].toString().toInt()) > 0)

            // Files and Changes.
            val ws = chat.workspace()
            val files = ws.list("/fixture")
            assertTrue(files.first().isDirectory)
            assertTrue(files.any { it.name == "README.md" })
            ws.changes("/fixture")

            // Branch in New Chat: a new stored chat.
            val branched = chat.branch(null)
            assertTrue(branched.isNotBlank())
            assertNotEquals(trip, branched)

            // Rewind to Here on the first user message: prompt.submit truncating before its row.
            val first = chat.messages.first { it.role == Role.USER }
            assertTrue(chat.canRewind(first.id))
            assertTrue(chat.rewindTo(first.id))
            withTimeout(30_000) { chat.state.first { it.busy } }
            withTimeout(60_000) { chat.state.first { !it.busy } }
            val state = control("/__menus/state")
            assertTrue("rewind reached the gateway", state.contains("truncate_before_row_id") || state.contains("\"rewinds\""))
            chat.close()
        } finally {
            scope.cancel()
        }
    }
}
