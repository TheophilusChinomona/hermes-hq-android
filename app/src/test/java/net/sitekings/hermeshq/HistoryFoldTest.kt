package net.sitekings.hermeshq

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.chat.HistoryFold
import net.sitekings.hermeshq.chat.ToolWords
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryFoldTest {
    private fun rows(json: String): List<JsonObject> = HermesJson.parseToJsonElement(json).jsonArray.map { it.jsonObject }

    @Test fun toolOnlyRowsFoldIntoTheTurn() {
        val out = HistoryFold.fold(rows("""[
          {"id":1,"role":"user","content":"list files","timestamp":100},
          {"id":2,"role":"assistant","content":"","tool_calls":[{"id":"c1","function":{"name":"terminal","arguments":"{\"command\":\"ls -la\"}"}}],"timestamp":101},
          {"id":3,"role":"tool","tool_call_id":"c1","content":"{\"output\":\"a\\nb\",\"exit_code\":0}","timestamp":102},
          {"id":4,"role":"assistant","content":"Two files: a and b.","timestamp":103},
          {"id":5,"role":"user","content":"thanks","display_kind":"hidden"}
        ]"""))
        assertEquals(2, out.size)
        assertEquals(Role.USER, out[0].role)
        assertEquals("list files", out[0].text)
        val a = out[1]
        assertEquals(Role.ASSISTANT, a.role)
        assertEquals(4L, a.rowId) // spec 03: absorbed tool-only rows take the prose row's id
        assertEquals(3, a.serverRowSpan)
        val tool = a.parts[0] as Part.Tool
        assertEquals("terminal", tool.toolName)
        assertFalse(tool.running)
        assertFalse(tool.isError)
        assertEquals("Ran 1 command", ToolWords.title(tool))
        assertEquals("Running ls -la", ToolWords.title(tool, live = true))
        assertEquals("Two files: a and b.", (a.parts[1] as Part.Text).text)
    }

    @Test fun deliveredMessagesKeepTheirSender() {
        val out = HistoryFold.fold(rows("""[{"id":9,"role":"user","content":"Message from agent 'juno': status is green"}]"""))
        assertEquals("juno", out.single().deliveryFrom)
        assertEquals("status is green", out.single().text)
    }

    @Test fun failedResultsAreErrors() {
        val out = HistoryFold.fold(rows("""[
          {"id":1,"role":"assistant","content":"Trying.","tool_calls":[{"id":"x","name":"terminal","arguments":{"command":"false"}}]},
          {"id":2,"role":"tool","tool_call_id":"x","content":"{\"success\":false,\"error\":\"exit 1\"}"}
        ]"""))
        val tool = out.single().parts.filterIsInstance<Part.Tool>().single()
        assertTrue(tool.isError)
    }
}
