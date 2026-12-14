package net.sitekings.hermeshq

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.settings.bots.CapabilitiesApi
import net.sitekings.hermeshq.settings.bots.McpToolFilter
import net.sitekings.hermeshq.settings.bots.McpToolPermission
import net.sitekings.hermeshq.settings.bots.ToolDraft
import net.sitekings.hermeshq.settings.bots.ToolLevelSupport
import net.sitekings.hermeshq.settings.bots.addOnToolLevels
import net.sitekings.hermeshq.settings.bots.mcpEntry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Capabilities › Connectors › a tool's level (upstream McpToolFilter permissions + ConnectorPageController's draft). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ToolLevelsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() { scope.cancel() }

    private fun obj(text: String) = HermesJson.parseToJsonElement(text) as JsonObject
    private val tools = listOf("a", "b", "c")

    @Test fun readsLevelsAndBlockedWins() {
        val e = obj("""{"tools":{"exclude":["c"],"permissions":{"a":"needs_approval","c":"auto_review","x":"bogus","b":7}}}""")
        assertEquals(McpToolPermission.NEEDS_APPROVAL, McpToolFilter.permission(e, "a"))
        assertEquals(McpToolPermission.ALWAYS_ALLOW, McpToolFilter.permission(e, "b"))
        assertEquals(McpToolPermission.BLOCKED, McpToolFilter.permission(e, "c"))
        assertEquals(McpToolPermission.AUTO_REVIEW, McpToolFilter.storedLevel(e, "c"))
        assertEquals(setOf("a", "c"), McpToolFilter.readPermissions(e).keys)
    }

    @Test fun setPermissionsWritesAskingLevelsAndKeepsBlockedOnesStoredLevel() {
        val e = obj("""{"url":"https://mcp.example.com","tools":{"permissions":{"c":"auto_review","gone":"needs_approval"}}}""")
        val next = McpToolFilter.setPermissions(e, mapOf("a" to McpToolPermission.NEEDS_APPROVAL, "b" to McpToolPermission.ALWAYS_ALLOW, "c" to McpToolPermission.BLOCKED), tools)
        val t = next["tools"] as JsonObject
        assertEquals(listOf("c"), McpToolFilter.read(next).second)
        val levels = McpToolFilter.readPermissions(next)
        assertEquals(McpToolPermission.NEEDS_APPROVAL, levels["a"])
        assertNull(levels["b"])
        assertEquals(McpToolPermission.AUTO_REVIEW, levels["c"]) // kept for when it comes back on
        assertEquals(McpToolPermission.NEEDS_APPROVAL, levels["gone"]) // not discovered this time: kept
        assertTrue(t.containsKey("exclude"))
        assertEquals("https://mcp.example.com", (next["url"] as kotlinx.serialization.json.JsonPrimitive).content)
    }

    @Test fun allAlwaysAllowDropsTheToolsObject() {
        val e = obj("""{"command":"npx","tools":{"permissions":{"a":"needs_approval"}}}""")
        val next = McpToolFilter.setPermissions(e, tools.associateWith { McpToolPermission.ALWAYS_ALLOW }, tools)
        assertFalse(next.containsKey("tools"))
    }

    @Test fun draftRestoresLevelWhenSwitchedBackOn() {
        val e = obj("""{"tools":{"permissions":{"a":"needs_approval"}}}""")
        var d = ToolDraft.read(tools, e, null)
        assertFalse(d.dirty)
        d = d.setOn("a", false)
        assertEquals(McpToolPermission.BLOCKED, d.permission("a"))
        assertTrue(d.dirty)
        d = d.setOn("a", true)
        assertEquals(McpToolPermission.NEEDS_APPROVAL, d.permission("a")) // never back on unasked
        assertFalse(d.dirty)
    }

    @Test fun allToolsOnKeepsEachLevel() {
        var d = ToolDraft.read(tools, obj("""{}"""), null).set(McpToolPermission.AUTO_REVIEW, "b").setOn("c", false)
        d = d.setAllOn(true)
        assertEquals(McpToolPermission.AUTO_REVIEW, d.permission("b"))
        assertEquals(McpToolPermission.ALWAYS_ALLOW, d.permission("c"))
        d = d.setAllOn(false)
        assertEquals(tools.toSet(), d.off)
    }

    @Test fun summaryWords() {
        val d = ToolDraft.read(tools, obj("""{}"""), null).set(McpToolPermission.NEEDS_APPROVAL, "a").set(McpToolPermission.BLOCKED, "c")
        assertEquals("2 changes · 1 asks every time, 1 blocked", d.summary(levels = true))
        assertEquals("1 tool off, none back on", d.summary(levels = false))
        assertEquals("0 changes · all run without asking", ToolDraft.read(tools, obj("{}"), null).summary(true))
        assertEquals(1, d.discard().let { if (it.dirty) 0 else 1 })
    }

    @Test fun readKeepsADirtyDraft() {
        val d = ToolDraft.read(tools, obj("{}"), null).set(McpToolPermission.AUTO_REVIEW, "a")
        val again = ToolDraft.read(tools, obj("{}"), d)
        assertEquals(McpToolPermission.AUTO_REVIEW, again.permission("a"))
    }

    @Test fun addOnSupportFlags() {
        assertEquals(ToolLevelSupport(true, true), ToolLevelSupport.read(obj("""{"toolPermissions":true}""")))
        assertEquals(ToolLevelSupport(true, false), ToolLevelSupport.read(obj("""{"toolPermissions":true,"toolPermissionsAsk":false}""")))
        assertEquals(ToolLevelSupport.NONE, ToolLevelSupport.read(obj("""{"pluginVersion":"0.9.80"}""")))
        assertEquals(ToolLevelSupport.NONE, ToolLevelSupport.read(null))
    }

    @Test fun demoGatewayOffersLevels() = runBlocking {
        val conn = GatewayConnection(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {}), scope, defaultProfile = { "default" }).also { it.start() }
        assertTrue(conn.awaitReady(10_000))
        val api = CapabilitiesApi(conn, "default")
        assertTrue(api.addOnToolLevels().enforced)
        assertEquals(McpToolPermission.NEEDS_APPROVAL, McpToolFilter.permission(api.mcpEntry("example-docs"), "read_page"))
        conn.stop()
    }
}
