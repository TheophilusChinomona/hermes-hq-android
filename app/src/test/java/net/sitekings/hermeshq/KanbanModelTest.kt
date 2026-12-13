package net.sitekings.hermeshq

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.pages.KanbanAvailability
import net.sitekings.hermeshq.pages.PagesRest
import net.sitekings.hermeshq.pages.ToolTabs
import net.sitekings.hermeshq.pages.kanban.KanbanBoard
import net.sitekings.hermeshq.pages.kanban.KanbanBoards
import net.sitekings.hermeshq.pages.kanban.KanbanColumn
import net.sitekings.hermeshq.pages.kanban.KanbanModel
import net.sitekings.hermeshq.pages.kanban.KanbanStore
import net.sitekings.hermeshq.pages.kanban.KanbanTask
import net.sitekings.hermeshq.pages.kanban.KanbanTaskDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** The board model, ported from upstream `Tests/Pages/KanbanModelTests.swift`. */
class KanbanModelTest {
    private fun task(id: String, title: String, status: String, body: String? = null) = KanbanTask(id, title, status, body = body)

    private val board = KanbanBoard(listOf(
        KanbanColumn("triage", emptyList()),
        KanbanColumn("todo", listOf(task("t_1", "Write the brief", "todo"))),
        KanbanColumn("blocked", listOf(task("t_2", "Fix scene picker", "blocked", body = "needs the room list"))),
        KanbanColumn("done", listOf(task("t_3", "Old", "done"))),
    ))

    private fun whereIs(b: KanbanBoard) = b.columns.flatMap { c -> c.tasks.map { it.id to c.name } }.toMap()

    @Test fun statusHeadingHasNoFullStop() {
        assertEquals("2 Tasks · Waiting on something, often you", KanbanModel.groupHeading(2, "blocked"))
        assertEquals("1 Task · Finished. The result is on the task", KanbanModel.groupHeading(1, "done"))
        assertEquals("3 Tasks", KanbanModel.groupHeading(3, "parked"))
    }

    @Test fun putsBlockedFirstThenWorkflowOrderThenStatusesTheBackendAdds() {
        assertEquals(
            listOf("blocked", "triage", "todo", "ready", "running", "done", "parked"),
            KanbanModel.chipOrder(listOf("triage", "todo", "ready", "running", "blocked", "done", "archived", "parked")),
        )
    }

    @Test fun opensOnTheFirstStatusWithWorkDoneOnlyWhenNothingElseHasAny() {
        assertEquals("todo", KanbanModel.defaultStatus(listOf("blocked", "todo", "done"), mapOf("blocked" to 0, "todo" to 2, "done" to 9)))
        assertEquals("done", KanbanModel.defaultStatus(listOf("blocked", "todo", "done"), mapOf("done" to 9)))
        assertEquals("blocked", KanbanModel.defaultStatus(listOf("blocked", "todo"), emptyMap()))
    }

    @Test fun countsAndSearchesAcrossTitleDescriptionAndId() {
        assertEquals(mapOf("triage" to 0, "todo" to 1, "blocked" to 1, "done" to 1), KanbanModel.statusCounts(board))
        assertEquals(mapOf("triage" to 0, "todo" to 0, "blocked" to 1, "done" to 0), KanbanModel.statusCounts(KanbanModel.filter(board, "room LIST")))
        assertEquals(1, KanbanModel.statusCounts(KanbanModel.filter(board, "t_3"))["done"])
        assertEquals(board, KanbanModel.filter(board, "  "))
    }

    @Test fun movesAndRemovesCardsInASnapshot() {
        val moved = KanbanModel.moveCard(board, "t_2", "todo")
        assertEquals(listOf("t_2" to "todo", "t_1" to "todo"), moved.columns.first { it.name == "todo" }.tasks.map { it.id to it.status })
        assertTrue(moved.columns.first { it.name == "blocked" }.tasks.isEmpty())
        assertEquals(board, KanbanModel.moveCard(board, "missing", "todo"))
        assertTrue(KanbanModel.removeCard(board, "t_1").columns[1].tasks.isEmpty())
    }

    @Test fun groupsDoneByWhenItFinished() {
        val zone = ZoneId.of("America/Chicago")
        val now = LocalDateTime.of(2026, 9, 3, 12, 0).atZone(zone).toInstant()
        fun at(y: Int, m: Int, d: Int) = LocalDateTime.of(y, m, d, 9, 0).atZone(zone).toEpochSecond().toDouble()
        assertEquals("Today", KanbanModel.doneGroup(at(2026, 9, 3), now, zone))
        assertEquals("Yesterday", KanbanModel.doneGroup(at(2026, 9, 2), now, zone))
        assertEquals("This Week", KanbanModel.doneGroup(at(2026, 8, 29), now, zone))
        assertEquals("May", KanbanModel.doneGroup(at(2026, 5, 6), now, zone))
        assertEquals("November 2025", KanbanModel.doneGroup(at(2025, 11, 1), now, zone))
        assertEquals("Earlier", KanbanModel.doneGroup(null, now, zone))
        assertEquals(listOf("1:2", "2:1", "1:1"), KanbanModel.groupBy(listOf(1, 1, 2, 1)) { it.toString() }.map { "${it.first}:${it.second.size}" })
    }

    @Test fun saysAgesBlockReasonsAndQuickMovesInWords() {
        val now = Instant.ofEpochSecond(1_800_000_000)
        val s = 1_800_000_000.0
        assertEquals("now", KanbanModel.shortAge(s - 30, now))
        assertEquals("1h", KanbanModel.shortAge(s - 90 * 60, now))
        assertEquals("3d", KanbanModel.shortAge(s - 3 * 86_400, now))
        assertEquals("3mo", KanbanModel.shortAge(s - 119 * 86_400, now))
        assertEquals("", KanbanModel.shortAge(null, now))
        assertEquals("Needs your input", KanbanModel.blockReason("needs_input"))
        assertEquals("Needs you", KanbanModel.blockReason(null))
        assertEquals("ready" to "Unblock", KanbanModel.quickMove("blocked"))
        assertEquals("ready" to "Reopen", KanbanModel.quickMove("done"))
        assertEquals("ready" to "Mark Ready", KanbanModel.quickMove("todo"))
        assertNull(KanbanModel.quickMove("running"))
    }

    @Test fun runningForSpellsItsUnitsOut() {
        val now = Instant.ofEpochSecond(1_800_000_000)
        val s = 1_800_000_000.0
        assertEquals("Just started", KanbanModel.runningFor(s - 30, now))
        assertEquals("12 min", KanbanModel.runningFor(s - 12 * 60, now))
        assertEquals("3 hr", KanbanModel.runningFor(s - 3 * 3600 - 60, now))
        assertEquals("1 day", KanbanModel.runningFor(s - 86_400 - 60, now))
        assertEquals("9 days", KanbanModel.runningFor(s - 9 * 86_400, now))
        assertEquals("", KanbanModel.runningFor(null, now))
    }

    @Test fun rowMetaSaysWhoWhyAndHowLong() {
        val now = Instant.ofEpochSecond(1_800_000_000)
        val s = 1_800_000_000.0
        val blocked = KanbanTask("t", "T", "blocked", assignee = "ivy", blockKind = "needs_input", commentCount = 2, createdAt = s - 3600)
        assertEquals(
            listOf(KanbanModel.MetaBit("Ivy"), KanbanModel.MetaBit("Needs your input", alert = true), KanbanModel.MetaBit("2 comments")),
            KanbanModel.rowMeta(blocked, "Ivy", "", now),
        )
        val idle = KanbanTask("t", "T", "ready", createdAt = s - 7200)
        assertEquals(listOf(KanbanModel.MetaBit("No One"), KanbanModel.MetaBit("No one assigned, won’t run", alert = true)), KanbanModel.rowMeta(idle, "", "", now))
        assertEquals(listOf(KanbanModel.MetaBit("Otto"), KanbanModel.MetaBit("2h")), KanbanModel.rowMeta(idle, "", "Otto", now))
        val running = KanbanTask("t", "T", "running", assignee = "wren", currentRunStartedAt = s - 12 * 60)
        assertEquals(listOf(KanbanModel.MetaBit("Wren"), KanbanModel.MetaBit("Running 12m")), KanbanModel.rowMeta(running, "Wren", "", now))
    }

    @Test fun anUnassignedTaskNamesTheDefaultBotWhenThereIsOne() {
        assertEquals("No One", KanbanModel.nobodyWords(""))
        assertEquals("Herald (default)", KanbanModel.nobodyWords("Herald"))
    }

    @Test fun namesBoardsAsPeopleReadThem() {
        assertEquals("Home HA Dashboard", KanbanModel.boardTitle("home-ha-dashboard", null))
        assertEquals("Maple SaaS Build", KanbanModel.boardTitle("maple-saas-build", "maple-saas-build"))
        assertEquals("Launch Plan", KanbanModel.boardTitle("x", "Launch Plan"))
        assertEquals("Default Board", KanbanModel.boardTitle("default", null))
        assertFalse(KanbanModel.canDelete("default"))
        assertEquals(
            "“Garden” leaves Kanban on every device. Its 3 tasks go with it. Hermes keeps an archived copy on your gateway computer.",
            KanbanModel.deleteBoardMessage("Garden", 3),
        )
    }

    @Test fun saysAProgressNoteAndTheMainBotsCommentsInWords() {
        val bot = { name: String -> if (name == "default") "Hermes" else name }
        val heartbeat = KanbanModel.activityLine("heartbeat", JsonPrimitive("""{"note":"Running the full suite"}"""), "heartbeat" to "note=Running the full suite", bot)
        assertEquals("Progress update" to "Running the full suite", heartbeat)
        assertEquals("Comment from Hermes", KanbanModel.activityLine("commented", buildJsonObject { put("author", "default") }, "comment by default" to null, bot).first)
        assertEquals("Comment from you", KanbanModel.activityLine("commented", buildJsonObject { put("author", "desktop") }, "comment by desktop" to null, bot).first)
        assertEquals("moved to Ready", KanbanModel.activityLine("status", JsonPrimitive("{bad"), "moved to Ready" to null, bot).first)
        assertEquals("moved to Ready", KanbanModel.eventText("status", buildJsonObject { put("status", "ready") }).first)
        assertEquals(
            "created in Todo · assigned to deploys",
            KanbanModel.eventText("created", buildJsonObject { put("status", "todo"); put("assignee", "deploys") }).first,
        )
        assertEquals("priority set to 3", KanbanModel.eventText("reprioritized", buildJsonObject { put("priority", 3) }).first)
        assertEquals("edited" to "field=body", KanbanModel.eventText("edited", buildJsonObject { put("field", "body") }))
    }

    @Test fun lockedStatusesAreNeverMoveTargets() {
        listOf("running", "review", "scheduled").forEach { assertTrue(KanbanModel.isLocked(it)) }
        assertFalse(KanbanModel.isLocked("ready"))
        assertEquals("A bot moves a task into Running when it starts work on it.", KanbanModel.lockedReason("running"))
    }

    @Test fun aSlowFailedMoveOfADoesNotUndoALaterSuccessfulMoveOfB() {
        val afterA = KanbanModel.moveCard(board, "t_1", "done", 1)
        val afterB = KanbanModel.moveCard(afterA, "t_2", "todo", 2)
        val undone = KanbanModel.restoreTask(afterB, board, afterA, "t_1")
        assertEquals(mapOf("t_1" to "todo", "t_2" to "todo", "t_3" to "done"), whereIs(undone))
        assertEquals(listOf("t_1", "t_2"), undone.columns.first { it.name == "todo" }.tasks.map { it.id })
    }

    @Test fun aRemovedCardComesBackAndANewerWriteOrRefetchIsLeftAlone() {
        val removed = KanbanModel.removeCard(board, "t_3")
        assertEquals("done", whereIs(KanbanModel.restoreTask(removed, board, removed, "t_3"))["t_3"])
        val afterA = KanbanModel.moveCard(board, "t_1", "done", 1)
        val newer = KanbanModel.moveCard(afterA, "t_1", "blocked", 2)
        assertEquals(newer, KanbanModel.restoreTask(newer, board, afterA, "t_1"))
        val refetched = afterA.copy(columns = afterA.columns.map { c -> KanbanColumn(c.name, c.tasks.map { it.copy(editToken = 0) }) })
        assertEquals(refetched, KanbanModel.restoreTask(refetched, board, afterA, "t_1"))
    }

    @Test fun estimateWords() {
        assertEquals("About 42K tokens · M", KanbanModel.estimateWords(42_000.0, "M"))
        assertEquals("About 1.5M tokens", KanbanModel.estimateWords(1_500_000.0, ""))
        assertEquals("About 800 tokens · S", KanbanModel.estimateWords(800.0, "S"))
    }

    @Test fun decodesTheWireLeniently() {
        val boardJson = HermesJson.parseToJsonElement("""
            {"columns":[{"name":"blocked","tasks":[{"id":"t_516abdd2","title":"Approve the 2.4 release notes","status":"blocked",
             "assignee":"herald","priority":1,"created_at":1791625598,"comment_count":2,"block_kind":"needs_input","extra":{"x":1}}]},
             {"name":"done","tasks":[{"id":7,"title":"Numeric id"},{"title":"no id"}]}],"assignees":["herald"],"latest_event_id":42}
        """).jsonObject
        val b = KanbanBoard.from(boardJson)
        assertEquals(listOf("blocked", "done"), b.columns.map { it.name })
        val t = b.task("t_516abdd2")!!
        assertEquals("herald", t.assignee)
        assertEquals(1_791_625_598.0, t.createdAt!!, 0.0)
        assertEquals("needs_input", t.blockKind)
        assertEquals("7", b.columns[1].tasks.single().id)
        assertEquals(42, b.latestEventId)

        val boards = KanbanBoards.from(HermesJson.parseToJsonElement(
            """{"boards":[{"slug":"release-2-4","name":"Release 2.4","is_current":true,"total":14},{"slug":"home","total":3}],"current":"release-2-4"}""",
        ).jsonObject)
        assertEquals(17, boards.taskCount)
        assertEquals("release-2-4", boards.current)

        val detail = KanbanTaskDetail.from(HermesJson.parseToJsonElement("""
            {"task":{"id":"t_a","title":"A","status":"todo","diagnostics":[{"kind":"needs_input","title":"Waiting on you",
              "actions":[{"kind":"cli_hint","label":"Copy","payload":{"command":"hermes kanban unblock t_a"}}]}]},
             "comments":[{"id":1,"author":"desktop","body":"Go","created_at":1791625598}],
             "events":[{"id":2,"kind":"created","payload":{"status":"todo"}}],
             "links":{"parents":["t_p"],"children":[]},"link_tasks":[{"id":"t_p","title":"Cut the 2.4 branch","status":"running"}]}
        """).jsonObject)!!
        assertEquals("hermes kanban unblock t_a", detail.task.diagnostics!!.single().actions.single().command)
        assertEquals("1", detail.comments.single().id)
        assertEquals(listOf("t_p"), detail.parents)
        assertEquals("Cut the 2.4 branch", detail.linkTitles["t_p"])
        assertTrue(detail.runs.isEmpty())
    }

    @Test fun newTaskSendsOnlyWhatWasGiven() {
        val plain = KanbanStore.NewTask(" Write the release post ", "", null, 0, emptyList(), "ready", false).json()
        assertEquals(
            HermesJson.parseToJsonElement("""{"title":"Write the release post","priority":0,"triage":false,"goal_mode":false}"""),
            plain,
        )
        val full = KanbanStore.NewTask("Plan", " Notes ", "juno", 3, listOf("web", "pdf"), "triage", true).json()
        assertEquals(
            HermesJson.parseToJsonElement("""{"title":"Plan","body":"Notes","assignee":"juno","priority":3,"skills":["web","pdf"],"triage":true,"goal_mode":true}"""),
            full,
        )
    }

    @Test fun toolTabsMirrorTheKanbanRule() {
        assertEquals(ToolTabs("kanban", listOf("artifacts")), ToolTabs.of(KanbanAvailability.ON))
        assertEquals(ToolTabs("artifacts", listOf("kanban")), ToolTabs.of(KanbanAvailability.UNUSED))
        assertEquals(ToolTabs("artifacts", emptyList()), ToolTabs.of(KanbanAvailability.ABSENT))
    }

    @Test fun readsTheGatewaysReason() {
        val refuse = "Cannot move to 'ready': blocked by parent(s) not done — 'Cut the 2.4 branch' (t_x, status=running)"
        assertEquals(refuse, PagesRest.detail("""{"detail":"$refuse"}"""))
        assertEquals("Job is paused", PagesRest.detail("""{"detail":{"message":"Job is paused","code":424}}"""))
        assertEquals("nope", PagesRest.detail("""{"error":"nope"}"""))
        assertNull(PagesRest.detail("<html>502</html>"))
        assertEquals("t_a%2Fb%20c", PagesRest.segment("t_a/b c"))
    }
}
