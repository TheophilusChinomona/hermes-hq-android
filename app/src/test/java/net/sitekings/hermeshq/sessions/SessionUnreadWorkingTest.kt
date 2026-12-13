package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import net.sitekings.hermeshq.model.SessionRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Upstream vectors: `SessionUnreadState` (HermesKit/Model/RosterSessions.swift; Tests/ReadSync/ReadSyncSessionTests.swift),
 * `SessionStore.sharesRead`, `WorkingLedgerWatch.ids`/`rosterCounts` (Tests/Activity/WorkingLedgerWatchTests.swift),
 * `SubagentRules.liveWorkPhrase` (Tests/Activity/ActivityRulesTests.swift) and `SessionLatestRules.latest`
 * (Tests/Sessions/SessionLatestTests.swift).
 */
class SessionUnreadWorkingTest {
    private fun row(id: String = "a", count: Long = 4, active: Double = 100.0, unread: Boolean? = null, readAt: Double? = null, profile: String = "default"): SessionRow =
        SessionRow.from(buildJsonObject {
            put("id", id); put("profile", profile); put("message_count", count); put("last_active", active); put("started_at", 1.0)
            unread?.let { put("unread", it) }
            readAt?.let { put("last_read_at", it) }
        })!!

    // ---- Unread ------------------------------------------------------------------------------------------------------

    @Test fun freshInstallSeedsWatermarksAndShowsNothing() {
        val s = SessionUnreadState().observe(listOf(row(count = 9)))
        assertFalse(s.isUnread(row(count = 9), serverUnread = false))
        assertTrue("a new message passes the watermark", s.isUnread(row(count = 10), serverUnread = false))
        assertFalse("never seen: no local verdict", SessionUnreadState().isUnread(row(), serverUnread = false))
    }

    @Test fun runningChatHoldsNoDotUntilItEnds() {
        val s = SessionUnreadState().observe(listOf(row(count = 2)))
        val grown = row(count = 8, unread = true, readAt = 50.0)
        assertFalse(s.isUnread(grown, serverUnread = true, running = true))
        assertTrue(s.isUnread(grown, serverUnread = true, running = false))
        assertTrue("a marker shows anyway", s.mark(grown).isUnread(grown, serverUnread = false, running = true))
    }

    @Test fun onScreenAndSelected() {
        val s = SessionUnreadState().observe(listOf(row(count = 2)))
        val behind = row(count = 5, unread = true, readAt = 10.0)
        assertTrue(s.isUnread(behind, serverUnread = true) && !s.isUnread(behind, serverUnread = true, onScreen = true))
        val marked = s.mark(behind)
        assertTrue("marked unread stays unread on screen", marked.isUnread(behind, serverUnread = false, onScreen = true))
        assertFalse("selected skips the local half", s.isUnread(row(count = 5), serverUnread = false, selected = true))
        assertTrue("…but the server's flag still counts", s.isUnread(row(count = 5), serverUnread = true, selected = true))
        val zero = row(count = 5, unread = true, readAt = 0.0)
        assertTrue("watermark 0 is Mark as Unread on another device", s.isUnread(zero, serverUnread = true, onScreen = true))
    }

    @Test fun openedClearsMarkerAndWatermark() {
        val r = row(count = 7)
        val s = SessionUnreadState().observe(listOf(row(count = 3))).mark(r).opened(r, clearServerLocally = false)
        assertFalse(s.isUnread(r, serverUnread = false))
        assertTrue(s.markers.isEmpty())
        val local = SessionUnreadState().opened(r, clearServerLocally = true)
        assertFalse("a read-only gateway's flag is ignored until the chat moves", local.isUnread(r, serverUnread = true))
        assertTrue(local.isUnread(row(count = 8, active = 200.0), serverUnread = true))
    }

    @Test fun gatewayReadsAbsorbed() {
        val before = row(count = 3, unread = true, readAt = 50.0)
        val s = SessionUnreadState().observe(listOf(before)).mark(before)
        val read = row(count = 6, unread = false, readAt = 150.0, active = 120.0)
        val next = s.absorbGatewayReads(listOf(read), mapOf("default/a" to before))
        assertEquals(6L, next.seen["default"]?.get("a"))
        assertTrue("the watermark moved: the marker goes", next.markers.isEmpty())
        val kept = s.absorbGatewayReads(listOf(read), mapOf("default/a" to read))
        assertEquals("a watermark that didn't move keeps a later marker", listOf("a"), kept.markers["default"])
    }

    @Test fun stateRoundTrips() {
        val r = row()
        val s = SessionUnreadState().observe(listOf(r)).mark(row(id = "b")).opened(row(id = "c"), clearServerLocally = true)
        assertEquals(s, SessionUnreadState.fromJson(s.toJson()))
        assertEquals(SessionUnreadState(), SessionUnreadState.fromJson(JsonNull))
    }

    @Test fun sharesRead() {
        assertFalse("no read state on the gateway", SessionUnreadState.sharesRead(row()))
        assertTrue("never read", SessionUnreadState.sharesRead(row(unread = true)))
        assertTrue(SessionUnreadState.sharesRead(row(unread = true, readAt = 0.0)))
        assertTrue("behind its activity", SessionUnreadState.sharesRead(row(unread = true, readAt = 50.0, active = 100.0)))
        assertFalse("covers it", SessionUnreadState.sharesRead(row(unread = false, readAt = 100.0, active = 100.0)))
        assertTrue("through a later point", SessionUnreadState.sharesRead(row(unread = false, readAt = 100.0, active = 100.0), through = 130.0))
        assertTrue(SessionUnreadState.markedUnread(row(unread = true, readAt = 0.0), SessionUnreadState()))
    }

    // ---- Working -----------------------------------------------------------------------------------------------------

    @Test fun ledgerIds() {
        val json = buildJsonObject {
            putJsonArray("sessions") {
                addJsonObject { put("id", "a"); put("profile", "herald") }
                addJsonObject { put("id", "") }
                addJsonObject { put("runtime", "r") }
                addJsonObject { put("id", "b") }
            }
        }
        assertEquals(setOf("a", "b"), WorkingLedger.ids(json))
        assertTrue(WorkingLedger.ids(buildJsonObject { put("sessions", buildJsonArray { }) }).isEmpty())
        assertTrue(WorkingLedger.ids(JsonNull).isEmpty())
    }

    @Test fun rosterCountsAndSteps() {
        val hq = buildJsonObject {
            putJsonArray("sessions") {
                addJsonObject { put("session_id", "desk"); put("subagents", 0); put("background", 2) }
                addJsonObject { put("session_id", "idle"); put("subagents", 0); put("background", 0) }
            }
        }
        val other = buildJsonObject {
            putJsonArray("sessions") {
                addJsonObject { put("session_id", "kid"); put("subagents", 0); putJsonArray("tasks") { addJsonObject { put("subagent_id", "s1") } } }
            }
        }
        val merged = WorkingLedger.merge(listOf(WorkingLedger.rosterCounts(hq), WorkingLedger.rosterCounts(other)))
        assertEquals(mapOf("desk" to WorkingLedger.RosterWork(0, 2), "kid" to WorkingLedger.RosterWork(1, 0)), merged)
        assertEquals(mapOf("desk" to "2 background tasks", "kid" to "1 helper working"), WorkingLedger.steps(merged, emptySet()))
        assertEquals("a running turn names its own step", mapOf("desk" to "2 background tasks"), WorkingLedger.steps(merged, setOf("kid")))
        assertEquals("2 background tasks…", LiveStepLine.line("2 background tasks"))
    }

    @Test fun liveWorkPhrase() {
        assertNull(WorkingLedger.liveWorkPhrase(0, 0, 0))
        assertEquals("1 helper working", WorkingLedger.liveWorkPhrase(1))
        assertEquals("2 helpers working", WorkingLedger.liveWorkPhrase(2))
        assertEquals("1 helper queued", WorkingLedger.liveWorkPhrase(0, queuedHelpers = 1))
        assertEquals("2 helpers working", WorkingLedger.liveWorkPhrase(1, queuedHelpers = 1))
        assertEquals("1 background task", WorkingLedger.liveWorkPhrase(0, backgroundTasks = 1))
        assertEquals("3 background tasks", WorkingLedger.liveWorkPhrase(0, backgroundTasks = 3))
        assertEquals("1 helper working · 1 background task", WorkingLedger.liveWorkPhrase(1, backgroundTasks = 1))
    }

    @Test fun lineageMatchesRunningSegment() {
        val r = SessionRow.from(buildJsonObject {
            put("id", "tip"); putJsonArray("_lineage_ids") { add(kotlinx.serialization.json.JsonPrimitive("root")); add(kotlinx.serialization.json.JsonPrimitive("tip")) }
            put("_lineage_root_id", "root")
        })!!
        assertEquals("root", r.liveId { it == "root" })
        assertNull(r.liveId { it == "other" })
    }

    // ---- Newest message ----------------------------------------------------------------------------------------------

    private fun msg(id: Int, role: String, content: String): JsonObject = buildJsonObject { put("id", id); put("role", role); put("content", content) }

    @Test fun newestMessageRules() {
        val rows = listOf(msg(1, "user", "first"), msg(2, "assistant", "the  real\nanswer"), msg(3, "tool", "{}"),
            msg(4, "assistant", " [SILENT] "), msg(5, "assistant", ""))
        assertEquals("the real answer" to "assistant", SessionLatestRules.latest(rows))
        val parts = buildJsonObject { put("id", 9); put("role", "user"); putJsonArray("content") { addJsonObject { put("type", "text"); put("text", "parts") } } }
        assertEquals("parts", SessionLatestRules.latest(listOf(parts))?.first)
        val photo = buildJsonObject {
            put("id", 10); put("role", "user")
            putJsonArray("content") {
                addJsonObject { put("type", "text"); put("text", "Check this receipt") }
                addJsonObject { put("type", "image_url"); put("image_url", buildJsonObject { put("url", "data:image/png;base64,AAAA") }) }
                addJsonObject { put("type", "text"); put("text", "<memory-context>\n- tea\n</memory-context>\n\n[Proactivity]\nIf one obvious read-only check...") }
            }
        }
        assertEquals("Check this receipt", SessionLatestRules.latest(listOf(photo))?.first)
        assertNull(SessionLatestRules.latest(emptyList()))
        val wake = buildJsonObject { put("id", 11); put("role", "user"); put("display_kind", "scheduled_wake"); put("content", "wake") }
        assertEquals("first", SessionLatestRules.latest(listOf(msg(1, "user", "first"), wake))?.first)
        val shown = buildJsonObject { put("id", 12); put("role", "assistant"); put("display_content", "shown"); put("content", "summary") }
        assertEquals("shown", SessionLatestRules.latest(listOf(shown))?.first)
    }

    @Test fun latestCandidates() {
        val a = row(id = "a", active = 100.0, count = 3)
        val b = row(id = "b", active = 200.0, count = 0)
        val kept = mapOf("default/a" to SessionLatestMessage(100.0, "x", "assistant", 3))
        assertTrue(SessionLatestRules.candidates(listOf(a, b), kept, emptyMap(), emptySet()).isEmpty())
        val moved = row(id = "a", active = 100.0, count = 4)
        assertEquals(listOf("a"), SessionLatestRules.candidates(listOf(moved), kept, emptyMap(), emptySet()).map { it.id })
        assertEquals(kept["default/a"], SessionLatestMessage.fromJson(kept["default/a"]!!.toJson()))
    }
}
