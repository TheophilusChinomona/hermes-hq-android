package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported from the iOS SideTasks / PendingAdmissions / QueueWords tests. */
class SideTasksTest {
    @Test fun sideTaskRowsTitleAndParse() {
        val ok = SideTaskRow.message(SideTaskKind.BTW, "t1", "what's  the\nport?", "  3000 ", 1.0)
        assertEquals("local-side-btw-t1", ok.id)
        assertEquals(ChatMessage.Role.SYSTEM, ok.role)
        assertEquals(SideTaskRow.Parsed(SideTaskKind.BTW, "By the way: what's the port?", "3000"), SideTaskRow.parse(ok.text))
        assertTrue(SideTaskRow.opensByItself(ok))
        val bad = SideTaskRow.message(SideTaskKind.BACKGROUND, "t2", "run the tests", "error: quota", 1.0)
        assertEquals(SideTaskRow.Parsed(SideTaskKind.BACKGROUND, "Background task failed: run the tests", "quota"), SideTaskRow.parse(bad.text))
        assertFalse(SideTaskRow.opensByItself(bad))
        val empty = SideTaskRow.message(SideTaskKind.BTW, "t3", null, "", 1.0)
        assertEquals(SideTaskRow.Parsed(SideTaskKind.BTW, "By the way", SideTaskRow.NO_ANSWER), SideTaskRow.parse(empty.text))
        assertNull(SideTaskRow.parse("side:nope\na\nb"))
        assertEquals("Couldn’t answer: x", SideTaskRow.title(SideTaskKind.BTW, "x", failed = true))
        assertTrue(SideTaskRow.title(SideTaskKind.BTW, "é".repeat(300), false).endsWith("…"))
    }

    @Test fun sideTaskKindsAndText() {
        assertEquals(SideTaskKind.BTW, SideTaskKind.ofEvent("btw.complete"))
        assertEquals(SideTaskKind.BACKGROUND, SideTaskKind.ofEvent("background.complete"))
        assertNull(SideTaskKind.ofEvent("message.complete"))
        assertEquals("prompt.background", SideTaskKind.BACKGROUND.method)
        assertEquals("Couldn’t ask: offline", SideTaskKind.BTW.couldNotStart("offline"))
        assertEquals("ab", SideTaskRow.coerceText(HermesJson.parseToJsonElement("""[{"type":"text","text":"a"},{"text":"b"}]""")))
        assertEquals("", SideTaskRow.coerceText(JsonPrimitive(null as String?)))
    }

    @Test fun pendingAdmissionsOfferOnlyComposerMessages() {
        val rows = PendingAdmission.parse(HermesJson.parseToJsonElement("""[
            {"admission_id":"a1","status":"queued","input_id":"hq-local-user-1","text":"next please","controls":["steer","cancel"]},
            {"admission_id":"a2","status":"queued","input_id":"[\"cron\",\"job\",\"1\"]","text":"cron wake"},
            {"admission_id":"a3","status":"queued","input_id":"x","text":"[ASYNC DELEGATION COMPLETE — done]"},
            {"admission_id":"a4","status":"queued","input_id":"x","text":"hi","automation":true},
            {"admission_id":"a5","status":"queued","input_id":"bot:${"a".repeat(32)}","text":"from a bot"},
            {"admission_id":"a6","status":"queued","input_id":"web-1","text":"typed on the web","client":{"name":"web"}},
            {"admission_id":"","text":"no id"}]"""))
        assertEquals(listOf("a1", "a2", "a3", "a4", "a5", "a6"), rows.map { it.id })
        assertEquals(listOf("a1", "a6"), rows.filter { it.isComposerMessage }.map { it.id })
        assertTrue(rows[0].canSteer)
        assertFalse(rows[5].canSteer)
    }

    @Test fun queueHeaders() {
        assertEquals("Queue Paused", QueueWords.header(1, paused = true, running = true))
        assertEquals("Queued · Sends After This Reply", QueueWords.header(1, paused = false, running = true))
        assertEquals("3 Queued · Send After This Reply", QueueWords.header(3, paused = false, running = true))
        assertEquals("2 Queued", QueueWords.header(2, paused = false, running = false))
    }
}
