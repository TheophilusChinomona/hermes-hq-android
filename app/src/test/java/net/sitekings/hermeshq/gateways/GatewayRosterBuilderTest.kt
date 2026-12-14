package net.sitekings.hermeshq.gateways

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import net.sitekings.hermeshq.gateways.GatewayNewsTest.Companion.bots
import net.sitekings.hermeshq.gateways.GatewayNewsTest.Companion.row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS GatewayRosterModelTests: groups, global Pinned, twins and colliding profiles, search across gateways. */
class GatewayRosterBuilderTest {
    private fun pinned(name: String, id: String) = buildJsonObject {
        put("name", name)
        putJsonObject("canonical_session") { put("id", id); put("last_active", 5.0); put("message_count", 2) }
        putJsonObject("ui_meta") { putJsonObject("hermes-bots") { put("pinned", true) } }
    }

    private fun source(key: String, title: String, primary: Boolean, unread: Set<String> = emptySet(), vararg rows: kotlinx.serialization.json.JsonObject) =
        GatewayRosterBuilder.Source(key, title, "$title.example.com", false, GatewayTone.ONLINE, null, primary, false, bots(*rows), unread)

    @Test fun buildsGatewayGroupsWithDistinctDuplicateProfilesAndGlobalPinned() {
        val studio = source("studio\nqa", "Studio", true, setOf("default"), row("default", "same-id", 10.0), pinned("ivy", "ivy-1"))
        val home = source("home\nqa", "Home", false, emptySet(), row("default", "same-id", 20.0), row("otto", "o", 1.0))
        val roster = GatewayRosterBuilder.build(listOf(studio, home), savedOrder = listOf("home\nqa"))

        assertEquals(listOf("home\nqa", "studio\nqa"), roster.orderedAccountKeys)
        assertEquals(listOf("ivy"), roster.pinned.map { it.bot.profile })
        assertEquals("Ivy · Studio", roster.pinned.single().displayName)
        // Both gateways' "default" bots: two rows, two keys, each with its own gateway and its own dot.
        val defaults = roster.byWireKey.values.filter { it.bot.profile == "default" }
        assertEquals(2, defaults.size)
        assertNotEquals(defaults[0].wireKey, defaults[1].wireKey)
        assertEquals(mapOf("studio\nqa" to true, "home\nqa" to false), defaults.associate { it.accountKey to it.unread })
        assertEquals(setOf("Hermes · Studio", "Hermes · Home"), defaults.map { it.displayName }.toSet())
        assertEquals(listOf(2, 1), roster.gateways.map { it.meta.itemCount })
        assertTrue(roster.gateways.first { it.meta.accountKey == "studio\nqa" }.meta.isPrimary)
    }

    @Test fun sameNameGatewaysShowTheirAddressNeverTheirKey() {
        val a = source("k1", "Mac", true, emptySet(), row("ada", "a", 1.0))
        val b = source("k2", "Mac", false, emptySet(), row("bob", "b", 1.0))
        val roster = GatewayRosterBuilder.build(listOf(a, b), emptyList(), query = "a")
        assertEquals(setOf("Mac (Mac.example.com)"), roster.search.map { it.gatewayTitle }.toSet())
        assertFalse(roster.byWireKey.values.any { it.displayName.contains("k1") || it.displayName.contains("k2") })
    }

    @Test fun searchAndActivityFilterSpanAllGatewaysWithDisambiguation() {
        val a = source("a", "Studio", true, emptySet(), row("scout", "s1", 1.0), row("atlas", "a1", 1.0))
        val b = source("b", "Home", false, emptySet(), row("scout", "s2", 1.0))
        val found = GatewayRosterBuilder.build(listOf(a, b), emptyList(), query = "scout")
        assertTrue(found.isFiltered)
        assertEquals(setOf("Scout · Studio", "Scout · Home"), found.search.map { it.displayName }.toSet())
        // The gateway's own name finds its bots.
        assertEquals(listOf("scout"), GatewayRosterBuilder.build(listOf(a, b), emptyList(), query = "home").search.map { it.bot.profile })
        val onlyA = GatewayRosterBuilder.build(listOf(a, b), emptyList(), matches = { it.accountKey == "a" })
        assertEquals(setOf("a"), onlyA.search.map { it.accountKey }.toSet())
        assertFalse(GatewayRosterBuilder.build(listOf(a, b), emptyList()).isFiltered)
    }

    @Test fun hiddenBotsGoToOneSectionAndOutOfSearch() {
        val a = source("a", "Studio", true, setOf("ghost"), row("ghost", "g", 1.0, hidden = true), row("atlas", "a1", 1.0))
        val roster = GatewayRosterBuilder.build(listOf(a), emptyList())
        assertEquals(listOf("ghost"), roster.hidden.map { it.bot.profile })
        assertFalse(roster.hidden.single().unread)
        assertTrue(GatewayRosterBuilder.build(listOf(a), emptyList(), query = "ghost").search.isEmpty())
        assertEquals(1, GatewayRosterBuilder.build(listOf(a), emptyList(), query = "ghost", showHiddenInSearch = true).search.size)
    }
}
