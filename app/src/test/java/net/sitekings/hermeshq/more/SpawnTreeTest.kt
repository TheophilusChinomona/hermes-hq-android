package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors from upstream `Tests/Pages/More/SpawnTreeTests.swift`. */
class SpawnTreeTest {
    private fun rec(id: String, parent: String? = null, at: Double? = null, owner: String? = "s1", status: SpawnStatus = SpawnStatus.RUNNING) =
        SpawnRecord(id = id, parentId = parent, startedAt = at, status = status, ownerSession = owner)

    private fun shape(records: List<SpawnRecord>) = SpawnTree.flatten(records).map { "${it.second}:${it.first.id}" }

    @Test fun decodesTheGatewaysAnswer() {
        val status = SpawnStatusAnswer.from(json("""
            {"active": [{"subagent_id": "sa-r2", "parent_id": "sa-r1", "depth": 2, "goal": "Read the networking changes", "delegation_id": "d-r2",
                         "model": "claude-opus-5", "started_at": 1791900000.25, "status": "running", "tool_count": 7,
                         "owner_agent_session_id": "s-release", "missed_steer": false}],
             "paused": true, "max_spawn_depth": 3, "max_concurrent_children": 3}
        """))
        assertTrue(status.paused)
        assertEquals(listOf(SpawnRecord("sa-r2", "sa-r1", 2, "Read the networking changes", "claude-opus-5", 1791900000.25, SpawnStatus.RUNNING, 7, "s-release")),
            status.active)
    }

    @Test fun oddRecordsAreReadOrSkipped() {
        val status = SpawnStatusAnswer.from(json("""
            {"active": [{"subagent_id": "a"}, {"subagent_id": 9, "goal": null, "depth": "2", "tool_count": "4", "started_at": "1791900000", "status": 7,
                         "parent_id": "", "owner_agent_session_id": ""},
                        {"goal": "no id"}, {"subagent_id": ""}, "text", null, 4, [],
                        {"subagent_id": "b", "goal": "  ", "tool_count": -3, "started_at": -1, "status": "FAILED", "model": ""}]}
        """))
        assertEquals(listOf("a", "9", "b"), status.active.map { it.id })
        assertEquals(SpawnRecord("a"), status.active[0])
        val nine = status.active[1]
        assertEquals(2, nine.depth); assertEquals(4, nine.toolCount); assertEquals(1_791_900_000.0, nine.startedAt!!, 0.0)
        assertNull(nine.parentId); assertNull(nine.ownerSession); assertEquals(SpawnStatus.RUNNING, nine.status)
        val b = status.active[2]
        assertNull(b.goal); assertEquals(0, b.toolCount); assertNull(b.startedAt); assertEquals(SpawnStatus.FAILED, b.status)
        assertFalse(status.paused)
        for (bad in listOf("{}", "[]", "null", """{"active": {}, "paused": "yes"}""")) {
            assertEquals(bad, SpawnStatusAnswer.EMPTY, SpawnStatusAnswer.from(json(bad)))
        }
    }

    @Test fun statusWords() {
        fun s(raw: String) = SpawnStatus.from(JsonPrimitive(raw))
        assertEquals(SpawnStatus.RUNNING, SpawnStatus.from(null))
        assertEquals(SpawnStatus.RUNNING, s("active"))
        assertEquals(SpawnStatus.QUEUED, s("queued")); assertEquals(SpawnStatus.QUEUED, s("pending"))
        assertEquals(SpawnStatus.DONE, s("completed")); assertEquals(SpawnStatus.DONE, s("Done"))
        assertEquals(SpawnStatus.FAILED, s("error")); assertEquals(SpawnStatus.FAILED, s("interrupted"))
        assertEquals(listOf("Running", "Failed", "Done", "Queued"),
            listOf(SpawnStatus.RUNNING, SpawnStatus.FAILED, SpawnStatus.DONE, SpawnStatus.QUEUED).map { it.words })
    }

    @Test fun theCallSendsOnlyTheProfile() {
        assertEquals(JsonObject(emptyMap()), MoreWire.profileParams(null))
        assertEquals(JsonObject(emptyMap()), MoreWire.profileParams("default"))
        assertEquals(JsonObject(mapOf("profile" to JsonPrimitive("deploys"))), MoreWire.profileParams("deploys"))
    }

    @Test fun aTreeFromFlatRecords() {
        val rows = shape(listOf(rec("c2", "c1", 30.0), rec("b", null, 20.0), rec("a", null, 10.0), rec("c1", "a", 12.0),
            rec("a2", "a", 11.0), rec("c3", "c2", 31.0)))
        assertEquals(listOf("0:a", "1:a2", "1:c1", "2:c2", "3:c3", "0:b"), rows)
    }

    @Test fun orphansAttachToTheRoot() {
        assertEquals(listOf("0:z", "0:x", "1:y"), shape(listOf(rec("x", "gone", 5.0), rec("y", "x", 6.0), rec("z", null, 1.0))))
    }

    @Test fun cyclesAreBroken() {
        val rows = shape(listOf(rec("a", "b", 2.0), rec("b", "a", 1.0), rec("c", "b", 3.0), rec("d", "d", 0.0),
            rec("e", "g", 12.0), rec("f", "e", 11.0), rec("g", "f", 10.0)))
        assertEquals(listOf("0:d", "0:b", "1:a", "1:c", "0:g", "1:e", "2:f"), rows)
        assertEquals(7, rows.toSet().size)
    }

    @Test fun repeatedIdsAreDropped() {
        assertEquals(listOf("0:a", "1:b"), shape(listOf(rec("a", at = 1.0), rec("a", at = 2.0), rec("b", "a"), rec("b", "a"))))
        assertEquals(emptyList<String>(), shape(emptyList()))
    }

    @Test fun recordsWithNoStartTimeKeepTheirOrder() {
        assertEquals(listOf("0:p", "1:k0", "1:k2", "1:k1"), shape(listOf(rec("p"), rec("k2", "p"), rec("k1", "p"), rec("k0", "p", 9.0))))
    }

    @Test fun aDeepChainIndentsFourLevelsAtMost() {
        val chain = (0 until 400).map { rec("n$it", if (it == 0) null else "n${it - 1}", it.toDouble()) }
        val tree = SpawnTree.build(listOf("default" to SpawnStatusAnswer(chain, false)), emptyMap())
        val rows = tree.bots[0].chats[0].rows
        assertEquals(400, rows.size)
        assertEquals(399, rows.last().level)
        assertEquals(listOf(0, 1, 2, 3, 4, 4, 4), rows.take(7).map { it.indent })
        assertTrue(rows.all { it.indent <= 4 })
        assertEquals("400 subagents · 400 active", tree.header)
    }

    @Test fun groupsByBotThenByOwningChat() {
        val deploys = SpawnStatusAnswer(listOf(rec("r1", owner = "s-release", status = SpawnStatus.RUNNING), rec("p1", owner = "s-report", status = SpawnStatus.QUEUED),
            rec("r2", "r1", owner = "s-release", status = SpawnStatus.FAILED), rec("n1", owner = null)), false)
        val research = SpawnStatusAnswer(listOf(rec("a1", owner = "s-reading", status = SpawnStatus.DONE), rec("u1", owner = "s-unknown")), true)
        val sessions = mapOf<String, Pair<String, String?>>("s-release" to ("deploys" to "Ship the 2.4 release notes"), "s-report" to ("deploys" to "  "),
            "s-reading" to ("research" to "Anything worth reading?"))
        val tree = SpawnTree.build(listOf("default" to SpawnStatusAnswer.EMPTY, "deploys" to deploys, "research" to research), sessions)
        assertEquals(listOf("deploys", "research"), tree.bots.map { it.profile })
        assertEquals(listOf("Ship the 2.4 release notes", "Chat", "Chat"), tree.bots[0].chats.map { it.title })
        assertEquals(listOf("s-release", "s-report", null), tree.bots[0].chats.map { it.sessionId })
        assertEquals(listOf("deploys|r1", "deploys|r2"), tree.bots[0].chats[0].rows.map { it.id })
        assertEquals(listOf(0, 1), tree.bots[0].chats[0].rows.map { it.level })
        assertEquals(listOf("Anything worth reading?", "Chat"), tree.bots[1].chats.map { it.title })
        assertEquals(6, tree.total); assertEquals(3, tree.active)
        assertEquals("6 subagents · 3 active", tree.header)
        assertTrue(tree.paused)
        assertFalse(tree.isEmpty)
    }

    @Test fun aGatewayThatAnswersEveryBotWithTheWholeListShowsEachOnce() {
        val all = SpawnStatusAnswer(listOf(rec("r1", owner = "s-release"), rec("a1", owner = "s-reading"), rec("x1", owner = "s-unknown")), false)
        val sessions = mapOf<String, Pair<String, String?>>("s-release" to ("deploys" to "Release"), "s-reading" to ("research" to "Reading"))
        val tree = SpawnTree.build(listOf("default" to all, "deploys" to all, "research" to all), sessions)
        assertEquals(3, tree.total)
        assertEquals(listOf("default", "deploys", "research"), tree.bots.map { it.profile })
        assertEquals(listOf(listOf("x1"), listOf("r1"), listOf("a1")), tree.bots.map { b -> b.chats.flatMap { c -> c.rows.map { it.record.id } } })
        val hidden = SpawnTree.build(listOf("default" to all), sessions)
        assertEquals(listOf("default", "deploys", "research"), hidden.bots.map { it.profile })
        assertEquals(3, hidden.bots.flatMap { b -> b.chats.flatMap { c -> c.rows.map { it.id } } }.toSet().size)
    }

    @Test fun emptyAndSingular() {
        val empty = SpawnTree.build(listOf("default" to SpawnStatusAnswer.EMPTY), emptyMap())
        assertTrue(empty.isEmpty); assertEquals("0 subagents · 0 active", empty.header); assertFalse(empty.paused)
        val one = SpawnTree.build(listOf("default" to SpawnStatusAnswer(listOf(rec("a", status = SpawnStatus.QUEUED)), false)), emptyMap())
        assertEquals("1 subagent · 0 active", one.header)
        assertTrue(SpawnTree.build(emptyList(), emptyMap()).isEmpty)
    }

    @Test fun durations() {
        assertEquals("0s", SpawnTree.duration(0.0))
        assertEquals("45s", SpawnTree.duration(45.9))
        assertEquals("1m 0s", SpawnTree.duration(60.0))
        assertEquals("2m 10s", SpawnTree.duration(130.0))
        assertEquals("59m 59s", SpawnTree.duration(3599.0))
        assertEquals("1h 5m", SpawnTree.duration(3900.0))
        assertEquals("1d 2h", SpawnTree.duration(93_600.0))
        assertNull(SpawnTree.duration(-3.0))
        assertNull(SpawnTree.duration(null))
        assertNull(SpawnTree.duration(Double.POSITIVE_INFINITY)); assertNull(SpawnTree.duration(Double.NaN))
    }

    @Test fun theRowText() {
        val now = 1_791_900_130.0
        val running = SpawnRecord(id = "a", model = "hermes-4", startedAt = 1_791_900_000.0, status = SpawnStatus.RUNNING, toolCount = 3)
        assertEquals("${ModelName.display("hermes-4")} · 3 tools · running 2m 10s", SpawnTree.detail(running, now))
        assertEquals("1 tool · running", SpawnTree.detail(SpawnRecord(id = "a", status = SpawnStatus.RUNNING, toolCount = 1), now))
        assertEquals("${ModelName.display("m")} · running", SpawnTree.detail(SpawnRecord(id = "a", model = "m", startedAt = now + 50, status = SpawnStatus.RUNNING), now))
        assertEquals("${ModelName.display("m")} · 0 tools · queued",
            SpawnTree.detail(SpawnRecord(id = "a", model = "m", startedAt = 5.0, status = SpawnStatus.QUEUED, toolCount = 0), now))
        assertEquals("done", SpawnTree.detail(SpawnRecord(id = "a", status = SpawnStatus.DONE), now))
        assertEquals("12 tools · failed", SpawnTree.detail(SpawnRecord(id = "a", status = SpawnStatus.FAILED, toolCount = 12), now))
    }
}
