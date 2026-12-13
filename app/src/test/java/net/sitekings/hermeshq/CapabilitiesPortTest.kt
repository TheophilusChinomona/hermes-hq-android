package net.sitekings.hermeshq

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.net.AuthorityWire
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.settings.bots.CapabilitiesApi
import net.sitekings.hermeshq.settings.bots.ConnectorDraft
import net.sitekings.hermeshq.settings.bots.McpEntryMask
import net.sitekings.hermeshq.settings.bots.McpSignIn
import net.sitekings.hermeshq.settings.bots.McpToolFilter
import net.sitekings.hermeshq.settings.bots.PluginAction
import net.sitekings.hermeshq.settings.bots.PluginResult
import net.sitekings.hermeshq.settings.bots.PluginSource
import net.sitekings.hermeshq.settings.bots.ToolsetConfig
import net.sitekings.hermeshq.settings.bots.configIssues
import net.sitekings.hermeshq.settings.bots.mcpEntry
import net.sitekings.hermeshq.settings.bots.mcpLogSection
import net.sitekings.hermeshq.settings.bots.mcpTest
import net.sitekings.hermeshq.settings.bots.plugins
import net.sitekings.hermeshq.settings.bots.searchHub
import net.sitekings.hermeshq.settings.bots.servers
import net.sitekings.hermeshq.settings.bots.skillContent
import net.sitekings.hermeshq.settings.bots.skillUpdates
import net.sitekings.hermeshq.settings.bots.terminalBackends
import net.sitekings.hermeshq.settings.bots.toolModels
import net.sitekings.hermeshq.settings.bots.toolsetConfig
import net.sitekings.hermeshq.settings.bots.toolsets
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Capabilities depth (WP-3): the wire rules ported from iOS, and the demo gateway's answers through the real calls. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CapabilitiesPortTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() { scope.cancel() }

    private fun obj(text: String) = HermesJson.parseToJsonElement(text) as JsonObject

    @Test fun toolFilterKeepsModeAndUndiscoveredNames() {
        val exclude = obj("""{"url":"https://mcp.example.com","tools":{"exclude":["old"]}}""")
        val next = McpToolFilter.setDisabled(exclude, listOf("b"), listOf("a", "b"))
        assertEquals(listOf("b", "old"), McpToolFilter.read(next).second)
        assertTrue(McpToolFilter.isEnabled(next, "a")); assertFalse(McpToolFilter.isEnabled(next, "b"))

        val include = obj("""{"tools":{"include":["a","kept"]}}""")
        val inc = McpToolFilter.setDisabled(include, listOf("a"), listOf("a", "b"))
        assertEquals(listOf("b", "kept"), McpToolFilter.read(inc).first)

        // Nothing off and nothing stored: the `tools` key goes.
        val cleared = McpToolFilter.setDisabled(obj("""{"tools":{"exclude":["a"]}}"""), emptyList(), listOf("a"))
        assertNull(cleared["tools"])
        // An explicit empty whitelist registers nothing.
        assertFalse(McpToolFilter.isEnabled(obj("""{"tools":{"include":[]}}"""), "a"))
        assertTrue(McpToolFilter.looksRedacted(obj("""{"headers":{"X":"${McpEntryMask.MASK}"}}""")))
    }

    @Test fun entryMaskHidesEveryCredential() {
        val entry = obj("""{"url":"https://user:pw@mcp.example.com/s/abcd1234efgh5678ijkl/mcp?api_key=zzz&mode=fast",
            "headers":{"Authorization":"Bearer secret-value","Content-Type":"application/json"},
            "env":{"EXAMPLE_TOKEN":"t0k3n"},"args":["--api-key","sk-abcdefghijklmnop","--root","/home/demo"],"auth":"oauth"}""")
        val shown = McpEntryMask.pretty(entry)
        listOf("secret-value", "t0k3n", "sk-abcdefghijklmnop", "zzz", "pw@", "abcd1234efgh5678ijkl").forEach { assertFalse(it, shown.contains(it)) }
        listOf("application/json", "mode=fast", "/home/demo", "\"oauth\"", "mcp.example.com").forEach { assertTrue(it, shown.contains(it)) }
        assertEquals("token=${McpEntryMask.MASK} ok", McpEntryMask.text("token=abc123 ok"))
        assertEquals("Authorization: ${McpEntryMask.MASK}", McpEntryMask.text("Authorization: Bearer abc.def"))
        assertEquals("sent Bearer ${McpEntryMask.MASK} once", McpEntryMask.text("sent Bearer abc.def once"))
    }

    @Test fun connectorDraftKeepsTheTokenOutOfTheConfig() {
        val d = ConnectorDraft(name = "docs", url = "https://mcp.example.com/mcp", auth = ConnectorDraft.Auth.BEARER, token = " abc ")
        assertTrue(d.isComplete(emptyList()))
        assertFalse(d.isComplete(listOf("DOCS")))
        assertEquals("abc", d.bearer)
        assertFalse(d.config.toString().contains("abc\""))
        assertEquals(setOf("url"), d.config.keys)
        val cmd = ConnectorDraft(name = "files", web = false, command = "npx", args = listOf("-y", "", "server"), env = listOf("KEY" to "v"))
        assertEquals("""{"command":"npx","args":["-y","server"],"env":{"KEY":"v"}}""", cmd.config.toString())
        assertFalse(ConnectorDraft(name = "bad name").nameValid)
        assertEquals(ConnectorDraft.Auth.OAUTH.title, "OAuth")
        assertEquals("oauth", ConnectorDraft(name = "x", url = "https://mcp.example.com", auth = ConnectorDraft.Auth.OAUTH).config["auth"].let { (it as JsonPrimitive).content })
    }

    @Test fun pluginActionsSendOnlyTheirParams() {
        assertEquals("""{"profile":"nova","action":"toggle","key":"k","enable":true}""", PluginAction.Toggle("k", true).params("nova").toString())
        assertEquals("""{"profile":"default","action":"update","name":"p"}""", PluginAction.Update("p").params("default").toString())
        val install = PluginAction.Install("example/plugin", false, true, null, "a".repeat(40), "a".repeat(40) to "h1").params("default")
        assertEquals("a".repeat(40), (install["inspected_sha"] as JsonPrimitive).content)
        assertEquals("h1", ((install["capability_consent"] as JsonObject)["hash"] as JsonPrimitive).content)
        assertNull(install["ref"])
        val r = PluginResult.read(obj("""{"ok":true,"restart_required":true,"gateway_reloaded":false,"missing_env":["X"],"sha":"s","capabilities":{"declared":["net"],"hash":"h","descriptions":{"net":"Reach the web"}}}"""))
        assertTrue(r.needsRestart); assertEquals(listOf("net: Reach the web"), r.capabilities); assertEquals("s" to "h", r.consent)
        assertTrue(PluginSource.valid("example/plugin")); assertTrue(PluginSource.valid("https://git.example.com/a/b.git"))
        assertFalse(PluginSource.valid("not a repo")); assertFalse(PluginSource.validRef("main")); assertTrue(PluginSource.validRef("a".repeat(40)))
    }

    @Test fun signInAcceptsOnlyItsOwnRedirect() {
        val redirect = "http://127.0.0.1:5555/callback"
        val enc = java.net.URLEncoder.encode(redirect, "UTF-8")
        assertTrue(McpSignIn.accepts("https://auth.example.com/authorize?client_id=x&redirect_uri=$enc", redirect, debug = false))
        assertFalse(McpSignIn.accepts("https://auth.example.com/authorize?redirect_uri=http%3A%2F%2Fevil.example.com%2Fcb", redirect, debug = false))
        assertFalse(McpSignIn.accepts("http://auth.example.com/authorize?redirect_uri=$enc", redirect, debug = false))
        assertTrue(McpSignIn.accepts("http://127.0.0.1:9/authorize?redirect_uri=$enc", redirect, debug = true))
    }

    @Test fun logSectionAndToolSetupParse() {
        val lines = listOf("x", "===== starting MCP server 'a' =====", "a1", "===== starting MCP server 'b' =====", "b1", "===== starting MCP server 'a' =====", "a2", "a3")
        assertEquals(listOf("a2", "a3"), mcpLogSection(lines, "a"))
        assertNull(mcpLogSection(lines, "c"))
        val cfg = ToolsetConfig.read(obj("""{"providers":[{"name":"P","is_active":true,"status":"needs_keys","env_vars":[{"key":"K","url":"http://insecure.example.com","default":"sk-abcdefghijklmnop"}]}]}"""))
        val v = cfg.providers.single().envVars.single()
        assertNull(v.url); assertNull(v.placeholder); assertEquals("Needs keys", cfg.providers.single().statusWord)
    }

    @Test fun capabilityVerbsPassThroughTheAuthorityAdapterUnchanged() {
        val p = buildJsonObject { put("profile", "default"); put("name", "docs") }
        listOf("mcp.servers.list", "mcp.servers.test", "mcp.servers.add", "mcp.servers.oauth.start", "plugins.manage", "inbox.list", "inbox.read", "reload.mcp").forEach { verb ->
            assertEquals(verb to p, AuthorityWire.adapt(verb, p, authority = true, generation = 3))
            assertEquals(verb to p, AuthorityWire.adapt(verb, p, authority = false))
        }
    }

    @Test fun demoGatewayAnswersEveryCapabilitiesRead() = runBlocking {
        val conn = GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" }).also { it.start() }
        assertTrue(conn.awaitReady(10_000))
        val api = CapabilitiesApi(conn, "default")
        val tools = api.toolsets()!!
        assertEquals(listOf("web_search", "web_extract"), tools.first { it.first.name == "web" }.second)
        assertEquals(2, api.toolsetConfig("web")!!.providers.size)
        assertEquals(2, api.toolModels("image_gen", "Example Images")!!.models.size)
        assertTrue(api.terminalBackends().any { it.active && it.isReady })
        val servers = api.servers()
        assertEquals(3, servers.size)
        assertEquals("Needs sign-in", servers.first { it.name == "tasks-board" }.statusWords)
        assertEquals(3, api.mcpTest("example-docs").tools.size)
        assertTrue(api.mcpTest("tasks-board").needsSignIn)
        assertEquals(listOf("list_sections"), McpToolFilter.read(api.mcpEntry("example-docs")).second)
        assertTrue(api.plugins().any { it.name == "weather-now" && it.updateAvailable && it.schema.any { f -> f.isSecret } })
        assertTrue(api.skillContent("summarize").contains("# Summarize"))
        assertEquals(1, api.searchHub("meeting")!!.results.size)
        assertEquals("summarize", api.skillUpdates().single().name)
        assertEquals(1, api.configIssues().size)
        assertTrue(api.skills().first { it.name == "calendar" }.let { it.locked && it.supportsLock })
        conn.stop()
    }
}
