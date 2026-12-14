package net.sitekings.hermeshq.gateways

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.parseRoster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS GatewayNewsTests (`S/gateway-switcher.test.ts`), on Android's roster cache and per-profile unread state. */
class GatewayNewsTest {
    companion object {
        fun row(name: String, id: String, last: Double, count: Int = 6, resolved: String? = null, hidden: Boolean = false): JsonObject = buildJsonObject {
            put("name", name)
            putJsonObject("canonical_session") {
                put("id", id); put("last_active", last); put("message_count", count)
                resolved?.let { put("resolved_id", it) }
            }
            if (hidden) putJsonObject("ui_meta") { putJsonObject("hermes-bots") { put("hidden", true) } }
        }

        fun bots(vararg rows: JsonObject): List<Bot> = parseRoster(buildJsonObject { put("profiles", JsonArray(rows.toList())) })
    }

    @Test fun readsTheParkedRosterWithBaselinesAndMarkers() {
        val chats = GatewayNews.parkedChats(
            bots(row("default", "c1", 100.0), row("mail", "c2", 200.0, resolved = "c2b")),
            baselineMs = { if (it == "default") 100_000L else null }, marked = { it == "mail" },
        )
        assertEquals(listOf(
            ParkedChat("default", "c1", null, 100_000L, false),
            ParkedChat("mail", "c2b", "mail", null, true),
        ), chats)
    }

    @Test fun leavesOutHiddenBotsEmptyChatsAndBotsWithNoChat() {
        val rows = bots(row("hidden", "h", 1.0, hidden = true), row("empty", "e", 1.0, count = 0), buildJsonObject { put("name", "new") }, row("kept", "k", 1.0))
        assertEquals(listOf("k"), GatewayNews.parkedChats(rows, { null }, { false }).map { it.id })
        assertTrue(GatewayNews.parkedChats(emptyList(), { null }, { false }).isEmpty())
    }

    @Test fun capsAtForty() {
        val rows = bots(*(0 until 50).map { row("b$it", "s$it", 1.0) }.toTypedArray())
        assertEquals(40, GatewayNews.parkedChats(rows, { null }, { false }).size)
    }

    @Test fun countsAnsweredAndMarkedBots() {
        val chats = GatewayNews.parkedChats(
            bots(*listOf("a", "b", "c", "d").map { row(it, it, 10.0) }.toTypedArray()),
            baselineMs = { if (it in setOf("a", "b", "d")) 10_000L else null }, marked = { it == "c" },
        )
        val live = listOf(ParkedChatLive("a", 11.0, 8), ParkedChatLive("b", 10.0, null), ParkedChatLive("d", 12.0, 0))
        assertEquals(2, GatewayNews.unreadCount(chats, live))
    }

    @Test fun neverCountsABotWithNoBaselineOrNoAnswer() {
        val unseen = GatewayNews.parkedChats(bots(row("x", "x", 1.0)), { null }, { false })
        assertEquals(0, GatewayNews.unreadCount(unseen, listOf(ParkedChatLive("x", 99.0, 2))))
        val chats = GatewayNews.parkedChats(bots(row("a", "a", 10.0), row("c", "c", 10.0)), { if (it == "a") 10_000L else null }, { it == "c" })
        assertEquals(1, GatewayNews.unreadCount(chats, emptyList()))
        assertEquals("1 New", GatewayNews.newsLabel(1))
        assertEquals("9+ New", GatewayNews.newsLabel(12))
        assertNull(GatewayNews.newsLabel(0))
    }

    @Test fun sessionIdsTheRouteAcceptsOnly() {
        assertTrue(GatewayNews.SESSION_ID.matches("20261213_abc-1.x"))
        listOf("", "../etc", "a/b", "-lead", "a b", "x".repeat(161)).forEach { assertTrue(it, !GatewayNews.SESSION_ID.matches(it)) }
    }
}
