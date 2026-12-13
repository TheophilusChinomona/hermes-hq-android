package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors ported from the iOS app's Tests/Activity (SubagentRulesTests, TeammateWaits) and its BackgroundProcess tests. */
class ActivityModelsTest {
    private fun o(json: String): JsonObject = HermesJson.parseToJsonElement(json).jsonObject

    private fun SubagentRoster.up(json: String, create: Boolean = true, event: String = "", now: Double = 1.0) = upsert(o(json), create, event, now) ?: this

    @Test fun idFallsBackToParentIndexAndGoal() {
        assertEquals("sa_1", SubagentRules.idOf(o("""{"subagent_id":"sa_1"}""")))
        assertEquals("root:2:Scan", SubagentRules.idOf(o("""{"goal":"Scan","task_index":2}""")))
        assertEquals("p:0:Scan", SubagentRules.idOf(o("""{"goal":"Scan","parent_id":"p"}""")))
    }

    @Test fun upsertKeepsTerminalStatusStableAndCreatesOnlyOnStart() {
        var r = SubagentRoster()
            .up("""{"goal":"scan files","status":"running","subagent_id":"a1","task_index":0}""")
            .up("""{"goal":"scan files","status":"completed","subagent_id":"a1","summary":"done"}""")
        assertNull(r.upsert(o("""{"goal":"scan files","status":"running","subagent_id":"a1","text":"late"}"""), true, "", 3.0))
        assertEquals(SubagentStatus.COMPLETED, r.items.first().status)
        assertEquals("done", r.items.first().summary)
        assertNull(SubagentRoster().upsert(o("""{"subagent_id":"x","status":"running"}"""), false, "subagent.tool", 1.0))
        r = r.pruneFinished()!!
        assertTrue(r.items.isEmpty())
        // A retired child never comes back.
        assertNull(r.upsert(o("""{"goal":"scan files","status":"running","subagent_id":"a1"}"""), true, "subagent.start", 4.0))
    }

    @Test fun statusMappingFailsClosedOnCompletion() {
        var r = SubagentRoster()
        for ((id, status) in listOf("a" to "timeout", "b" to "error", "c" to "cancelled", "d" to "canceled", "e" to "running", "f" to "mystery")) {
            r = r.up("""{"goal":"$id","status":"running","subagent_id":"$id"}""", event = "subagent.start")
            r = r.up("""{"status":"$status","subagent_id":"$id"}""", create = false, event = "subagent.complete", now = 2.0)
        }
        val byId = r.items.associate { it.id to it.status }
        assertEquals(mapOf("a" to SubagentStatus.FAILED, "b" to SubagentStatus.FAILED, "c" to SubagentStatus.INTERRUPTED,
            "d" to SubagentStatus.INTERRUPTED, "e" to SubagentStatus.FAILED, "f" to SubagentStatus.FAILED), byId)
        assertEquals(0, r.liveCount)
        r = r.up("""{"goal":"g","status":"running","subagent_id":"u2"}""", event = "subagent.start", now = 3.0)
            .up("""{"status":"some_future_live_status","subagent_id":"u2","text":"still"}""", create = false, event = "subagent.progress", now = 4.0)
        assertEquals(SubagentStatus.RUNNING, r.items.last().status)
    }

    @Test fun timeoutSynthesisesItsReason() {
        val r = SubagentRoster().up("""{"goal":"scan","status":"running","subagent_id":"t1"}""", event = "subagent.start")
            .up("""{"status":"timeout","subagent_id":"t1","duration_seconds":612.3}""", create = false, event = "subagent.complete", now = 2.0)
            .up("""{"goal":"x","status":"running","subagent_id":"t2"}""", event = "subagent.start")
            .up("""{"status":"timeout","subagent_id":"t2","duration_seconds":9}""", create = false, event = "subagent.complete", now = 2.0)
        assertEquals("Timed out after 612.3s", r.items[0].summary)
        assertEquals("Timed out after 9s", r.items[1].summary)
    }

    @Test fun streamCapturesToolThinkingProgressAndSummary() {
        val item = SubagentRoster().up("""{"goal":"scan files","status":"queued","subagent_id":"a1"}""", event = "subagent.spawn_requested")
            .up("""{"status":"running","subagent_id":"a1","tool_name":"search_files","tool_preview":"pattern=hermes"}""", false, "subagent.tool", 2.0)
            .up("""{"status":"running","subagent_id":"a1","text":"plan the search order"}""", false, "subagent.thinking", 3.0)
            .up("""{"status":"running","subagent_id":"a1","text":"found candidate matches"}""", false, "subagent.progress", 4.0)
            .up("""{"status":"completed","subagent_id":"a1","summary":"search complete"}""", false, "subagent.complete", 5.0)
            .items[0]
        assertEquals(listOf(SubagentStreamEntry.Kind.TOOL, SubagentStreamEntry.Kind.THINKING, SubagentStreamEntry.Kind.PROGRESS, SubagentStreamEntry.Kind.SUMMARY), item.stream.map { it.kind })
        assertEquals("Search Files(\"pattern=hermes\")", item.stream[0].text)
        assertEquals("search complete", item.stream[3].text)
        assertNull(item.currentTool)
    }

    @Test fun streamIsCappedAndDeduped() {
        var r = SubagentRoster().up("""{"goal":"g","status":"running","subagent_id":"s"}""", event = "subagent.start", now = 0.0)
        for (i in 0 until 30) repeat(2) { r = r.up("""{"status":"running","subagent_id":"s","text":"step $i"}""", false, "subagent.progress", i.toDouble()) }
        assertEquals(24, r.items[0].stream.size)
        assertEquals("step 29", r.items[0].stream.last().text)
    }

    @Test fun formatsToolsAndCompactsPreviews() {
        assertEquals("Read File(\"CHANGELOG.md\")", SubagentRules.formatTool("read_file", "CHANGELOG.md"))
        assertEquals("Terminal", SubagentRules.formatTool("terminal"))
        val compacted = SubagentRules.compact("a ".repeat(200))
        assertEquals(220, compacted.length)
        assertTrue(compacted.endsWith("…"))
    }

    @Test fun reconcileKeepsTerminalAndListedAndSeedsLastTool() {
        var r = SubagentRoster().up("""{"goal":"a","status":"running","subagent_id":"a"}""", event = "subagent.start")
            .up("""{"goal":"b","status":"running","subagent_id":"b"}""", event = "subagent.start")
            .up("""{"goal":"c","status":"completed","subagent_id":"c"}""")
        val children = listOf(
            o("""{"subagent_id":"a","goal":"a","status":"running","started_at":100,"last_tool":"terminal"}"""),
            o("""{"subagent_id":"n","goal":"new","status":"running","started_at":200,"last_tool":"read_file"}"""),
        )
        r = r.reconcile(children, 5.0)!!
        assertEquals(listOf("a", "c", "n"), r.items.map { it.id })
        assertEquals(100.0, r.items[0].startedAt, 0.0)
        assertEquals(listOf("Read File"), r.items[2].stream.map { it.text })
        // Repeated reads change nothing (so the poll backs off).
        assertNull(r.reconcile(children, 6.0))
    }

    @Test fun backgroundProcessesParse() {
        val list = BackgroundProcess.list(o("""{"processes":[
            {"session_id":"proc_1","command":"npm run dev","status":"running","uptime_seconds":245,"output_tail":"ready on :3000","watch_patterns":["error",""]},
            {"id":"proc_2","command":"pytest","status":"exited","exit_code":1},
            {"command":"no id"}]}"""))
        assertEquals(listOf("proc_1", "proc_2"), list.map { it.id })
        assertTrue(list[0].isRunning)
        assertEquals(245, list[0].uptimeSeconds)
        assertEquals(listOf("error"), list[0].watchPatterns)
        assertFalse(list[1].isRunning)
        assertEquals(1, list[1].exitCode)
        assertEquals("4m 05s", BackgroundProcess.uptime(245))
        assertEquals("1h 02m", BackgroundProcess.uptime(3725))
    }

    @Test fun teammateRowsAndSummary() {
        val rows = BotDeliveryRow.list(o("""{"deliveries":[
            {"delivery_id":"d1","target":"scout","state":"working","since":100,"preview":"Check the site"},
            {"delivery_id":"d2","target":"juniper","target_handle":"Juniper","state":"waiting_on_you","waiting_on":"clarify","since":50},
            {"delivery_id":"d3","target":"ledger","state":"failed","reason":"provider_quota_limit","since":10},
            {"delivery_id":"d4","target":"nova","state":"failed","reason":"cancelled"},
            {"delivery_id":"","target":"x","state":"working"},
            {"delivery_id":"d5","target":"x","state":"bogus"}]}"""))
        assertEquals(listOf("d1", "d2", "d3", "d4"), rows.map { it.deliveryId })
        assertEquals("scout", rows[0].targetHandle)
        assertEquals("Waiting on you — answer question", rows[1].statusLine)
        assertEquals("Failed: Provider is out of credits", rows[2].statusLine)
        assertEquals("Cancelled", rows[3].statusLine)
        val s = TeammateWaitsSummary(rows)
        assertTrue(s.needsAttention && s.isWorking)
        assertEquals("Teammate needs you", s.pillWords)
        assertEquals("1 needs you", s.overviewValue)
        assertEquals("Teammate failed", TeammateWaitsSummary(rows.drop(2).take(1)).pillWords)
        assertEquals("Teammate cancelled", TeammateWaitsSummary(rows.drop(3)).pillWords)
        assertEquals("5m", BotDeliveryRow.compactAge(0.0 + 100, 400.0))
        assertEquals("3d", BotDeliveryRow.compactAge(1.0, 1.0 + 3 * 86400))
        assertTrue(rows[0].isStale(100 + BotDeliveryRow.STALE_AFTER_SECONDS))
        assertEquals("Hermes", BotDeliveryRow.fallbackDisplayName("default"))
    }

    @Test fun pillPutsAttentionFirst() {
        val roster = SubagentRoster().up("""{"goal":"a","status":"running","subagent_id":"a"}""", event = "subagent.start")
            .up("""{"goal":"b","status":"queued","subagent_id":"b"}""", event = "subagent.start")
        val procs = listOf(BackgroundProcess("p", "x", "running"))
        val waits = listOf(BotDeliveryRow("d", "scout", "scout", BotDeliveryState.WAITING_ON_YOU, 1.0, ""))
        assertEquals("Teammate needs you · 2 helpers · 1 background", ActivityPillWords.words(ActivityPillWords.entries(roster, procs, waits)))
        assertTrue(ActivityPillWords.entries(SubagentRoster(), emptyList(), emptyList()).isEmpty())
    }
}
