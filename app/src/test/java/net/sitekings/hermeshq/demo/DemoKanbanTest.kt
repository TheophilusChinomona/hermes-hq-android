package net.sitekings.hermeshq.demo

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.pages.kanban.KanbanBoard
import net.sitekings.hermeshq.pages.kanban.KanbanBoards
import net.sitekings.hermeshq.pages.kanban.KanbanTaskDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DemoKanbanTest {
    private val demo = DemoKanban()

    private fun call(method: String, path: String, body: JsonObject = buildJsonObject {}) =
        demo.answer(method, path, { null }, body).second

    private fun board() = KanbanBoard.from(call("GET", "/api/plugins/kanban/board").asObj()!!)
    private fun patch(id: String, status: String) = call("PATCH", "/api/plugins/kanban/tasks/$id", buildJsonObject {
        put("status", status)
    })

    @Test fun boardPopulatesStatusesAndDetailWireModels() {
        val boards = KanbanBoards.from(call("GET", "/api/plugins/kanban/boards").asObj()!!)
        assertEquals("demo", boards.current)
        assertEquals("Launch board", boards.boards.single().name)
        val snapshot = board()
        assertTrue(snapshot.columns.any { it.name == "done" })
        assertTrue(snapshot.columns.any { it.name == "blocked" })
        assertTrue(snapshot.columns.any { it.name == "running" })
        val detail = KanbanTaskDetail.from(call("GET", "/api/plugins/kanban/tasks/running-check").asObj()!!)!!
        assertEquals("Check onboarding flow", detail.task.title)
        assertEquals(1, detail.comments.size)
        assertEquals(1, detail.events.size)
        assertEquals(1, detail.runs.size)
    }

    @Test fun archiveAndRestoreUsePatchWireShapeAndDecodedBoard() {
        val original = board().task("ready-copy")!!
        assertEquals("ready", original.status)
        val archivedResponse = patch(original.id, "archived").asObj()!!
        assertEquals("archived", archivedResponse["task"]?.asObj()?.str("status"))
        assertNull(board().task(original.id))
        val detail = KanbanTaskDetail.from(call("GET", "/api/plugins/kanban/tasks/${original.id}").asObj()!!)!!
        assertEquals("archived", detail.task.status)

        val restoredResponse = patch(original.id, original.status).asObj()!!
        assertEquals(original.status, restoredResponse["task"]?.asObj()?.str("status"))
        assertEquals(original.title, board().task(original.id)?.title)
    }

    @Test fun unsupportedDestinationDoesNotRemoveTask() {
        val before = board().task("ready-copy")!!
        try {
            patch(before.id, "not-a-column")
            fail("unknown destination must be rejected")
        } catch (e: DemoGateway.DemoRefusal) {
            assertEquals(422, e.status)
        }
        assertEquals(before, board().task(before.id))
    }

    @Test fun createsCommentsAssignsAndRenamesViaApiPayloads() {
        val made = call("POST", "/api/plugins/kanban/tasks", buildJsonObject {
            put("title", "Demo addition"); put("triage", true); put("assignee", "scout")
        }).asObj()!!["task"]!!.asObj()!!
        val id = made.str("id")!!
        assertEquals("scout", board().task(id)?.assignee)
        call("POST", "/api/plugins/kanban/tasks/$id/reassign", buildJsonObject {
            put("profile", ""); put("reclaim_first", true)
        })
        assertNull(board().task(id)?.assignee)
        call("POST", "/api/plugins/kanban/tasks/$id/comments", buildJsonObject {
            put("author", "desktop"); put("body", "Looks good")
        })
        val detail = KanbanTaskDetail.from(call("GET", "/api/plugins/kanban/tasks/$id").asObj()!!)!!
        assertEquals(1, detail.task.commentCount)
        assertEquals("Looks good", detail.comments.single().body)
        call("PATCH", "/api/plugins/kanban/boards/demo", buildJsonObject { put("name", "Demo renamed") })
        assertEquals("Demo renamed", KanbanBoards.from(call("GET", "/api/plugins/kanban/boards").asObj()!!).boards.single().name)
    }

    @Test fun unsupportedEstimateRefusesExplicitly() {
        try {
            call("POST", "/api/plugins/kanban/tasks/ready-copy/estimate")
            fail("estimate should be unavailable")
        } catch (e: DemoGateway.DemoRefusal) {
            assertEquals(503, e.status)
            assertEquals(DemoGateway.NOT_AVAILABLE, e.message)
        }
    }
}
