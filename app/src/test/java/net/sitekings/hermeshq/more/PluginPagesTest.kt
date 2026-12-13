package net.sitekings.hermeshq.more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors from upstream `Tests/Capabilities/PluginPagesTests.swift`. */
class PluginPagesTest {
    private val list = """
        [
          {"name": "memory-wiki", "label": "Memory Wiki", "description": "Subject pages and daily logs.", "icon": "BookOpen", "version": "0.4.0",
           "tab": {"path": "/memory-wiki", "position": "after:skills"}, "slots": [], "entry": "dist/index.js", "css": "dist/style.css",
           "has_api": true, "source": "user"},
          {"name": "helper", "label": "Helper", "icon": "Puzzle", "tab": {"path": "/helper", "hidden": true}, "entry": "dist/index.js", "has_api": true},
          {"name": "my-sessions", "label": "Sessions+", "tab": {"path": "/sessions", "override": "/sessions"}, "entry": "dist/index.js"},
          {"name": "plain", "tab": {"path": "plain", "override": null}, "entry": "index.js"},
          {"name": "kanban", "label": "Kanban", "tab": {"path": "/kanban"}, "entry": "dist/index.js", "has_api": true},
          {"name": "no-entry", "label": "No Entry", "tab": {"path": "/x"}},
          {"name": "no-tab", "label": "No Tab", "entry": "dist/index.js"}
        ]
    """

    @Test fun readsPagesOnly() {
        val pages = PluginPage.read(json(list))
        assertEquals(listOf("memory-wiki", "plain"), pages.map { it.name })
        val wiki = pages[0]
        assertEquals("Memory Wiki", wiki.label)
        assertEquals("/memory-wiki", wiki.tabPath)
        assertEquals("dist/style.css", wiki.css)
        assertTrue(wiki.hasApi)
        val plain = pages[1]
        assertEquals("Plain", plain.label)
        assertEquals("/plain", plain.tabPath)
        assertNull(plain.css)
        assertTrue(PluginPage.read(json("{\"detail\":\"x\"}")).isEmpty())
    }

    @Test fun assetPaths() {
        assertEquals("/dashboard-plugins/memory-wiki/dist/index.js", PluginPage.assetPath("memory-wiki", "dist/index.js", "default"))
        assertEquals("/dashboard-plugins/memory-wiki/dist/index.js", PluginPage.assetPath("memory-wiki", "dist/index.js", ""))
        assertEquals("/dashboard-plugins/@ivy/memory-wiki/dist/index.js", PluginPage.assetPath("memory-wiki", "./dist/../index.js", "ivy"))
    }

    @Test fun bridgeAllowsOnlyThePluginsOwnRoutes() {
        fun allow(raw: String, profile: String) = PluginPageBridge.allowedPath(raw, "memory-wiki", profile)
        assertEquals("/api/plugins/memory-wiki/overview", allow("/api/plugins/memory-wiki/overview", "default"))
        assertEquals("/api/plugins/memory-wiki", allow("/api/plugins/memory-wiki", "default"))
        assertEquals("/api/plugins/memory-wiki/subjects?q=lisbon", allow("/api/plugins/memory-wiki/subjects?q=lisbon", "default"))
        assertEquals("/api/plugins/memory-wiki/overview?profile=ivy", allow("/api/plugins/memory-wiki/overview", "ivy"))
        assertEquals("/api/plugins/memory-wiki/x?a=1&profile=ivy", allow("/api/plugins/memory-wiki/x?a=1", "ivy"))
        assertEquals("/api/plugins/memory-wiki/x?profile=ivy", allow("/api/plugins/memory-wiki/x?profile=research", "ivy"))
        assertEquals("/api/plugins/memory-wiki/subject/caf%C3%A9", allow("/api/plugins/memory-wiki/subject/caf%C3%A9", "default"))

        for (bad in listOf("/api/plugins/memory-wikix/overview", "/api/plugins/kanban/board", "/api/env", "/api/plugins/memory-wiki/../../env",
            "/api/plugins/memory-wiki/%2e%2e/%2e%2e/env", "/api/plugins/memory-wiki/./x", "//evil.example/api/plugins/memory-wiki",
            "https://evil.example/api/plugins/memory-wiki/x", "api/plugins/memory-wiki/x", "/api/plugins/memory-wiki/x\n",
            "/api/plugins/memory-wiki\\..\\env")) {
            assertNull(bad, allow(bad, "default"))
        }
        assertTrue("POST" in PluginPageBridge.methods)
        assertFalse("CONNECT" in PluginPageBridge.methods)
    }

    @Test fun aRouteHermesHasNotMounted() {
        assertTrue(PluginPageBridge.routeMissing(404, "{\"detail\":\"Not Found\"}"))
        assertTrue(PluginPageBridge.routeMissing(404, ""))
        assertTrue(PluginPageBridge.routeMissing(404, null))
        assertFalse(PluginPageBridge.routeMissing(404, "{\"detail\":\"Subject not found\"}"))
        assertFalse(PluginPageBridge.routeMissing(404, "<html>nope</html>"))
        assertFalse(PluginPageBridge.routeMissing(500, "{\"detail\":\"Not Found\"}"))
    }

    @Test fun moreListsEachPageOnceWithItsBots() {
        val pages = PluginPage.read(json(list))
        val wiki = pages[0]; val plain = pages[1]
        val listed = PluginPagesMore.merge(mapOf("finance" to listOf(wiki), "default" to listOf(wiki, plain), "travel" to listOf(plain)),
            listOf("default", "finance", "travel", "gone"))
        assertEquals(listOf("memory-wiki", "plain"), listed.map { it.page.name })
        assertEquals(listOf("default", "finance"), listed[0].profiles)
        assertEquals(listOf("default", "travel"), listed[1].profiles)
        assertTrue(PluginPagesMore.merge(mapOf("finance" to listOf(wiki)), listOf("default")).isEmpty())
        assertTrue(PluginPagesMore.merge(emptyMap(), listOf("default")).isEmpty())
    }
}
