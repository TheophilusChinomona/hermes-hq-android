package net.sitekings.hermeshq.actions

import kotlinx.coroutines.test.runTest
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

class TranscriptTextTest {
    @Test fun readableTextDropsMarkdown() {
        assertEquals("• Dana: you told her\nNext\nSee the doc (https://x.test) and npm i\nconst a = **b**",
            TranscriptText.readableText("- **Dana:** you told her\n## Next\nSee [the doc](https://x.test) and `npm i`\n```\nconst a = **b**\n```"))
        assertEquals("https://a.b em un gone", TranscriptText.readableText("[https://a.b](https://a.b) *em* _un_ ~~gone~~"))
    }

    @Test fun readableTextFlattensTables() {
        assertEquals("Times:\nStep\tTime\nBuild\t2 s\na | b\t3 s",
            TranscriptText.readableText("Times:\n| Step | Time |\n|---|---:|\n| **Build** | 2 s |\n| a \\| b | 3 s |"))
    }

    private val hello = ChatMessage("u1", ChatMessage.Role.USER, listOf(Part.Text("Plan the garden")))
    private val reply = ChatMessage("a1", ChatMessage.Role.ASSISTANT, listOf(
        Part.Reasoning("thinking"), Part.Text("Checking."), Part.Tool("c1", "terminal"), Part.Text("Beds go east."),
    ))
    private val notice = ChatMessage("n1", ChatMessage.Role.SYSTEM, listOf(Part.Text("Model changed")), systemNotice = true)

    @Test fun aTranscriptNamesEachSpeaker() {
        assertEquals("Garden plan\n\nYou:\nPlan the garden\n\nOtto:\nChecking.\n\nBeds go east.\n",
            TranscriptText.text("Garden plan", "Otto", listOf(hello, notice, reply)))
        assertEquals("You:\nPlan the garden\n", TranscriptText.text(null, "Otto", listOf(hello)))
        assertEquals("Checking.\nBeds go east.", TranscriptText.messageText(reply))
    }

    @Test fun theHoldMenuTitleSaysWhoAndWhen() {
        val now = Instant.parse("2026-06-15T18:00:00Z")
        val today = Instant.parse("2026-06-15T09:14:00Z").epochSecond.toDouble()
        val yesterday = Instant.parse("2026-06-14T21:14:00Z").epochSecond.toDouble()
        val lastYear = Instant.parse("2025-09-26T21:14:00Z").epochSecond.toDouble()
        val en = Locale.US
        fun title(at: Double?) = TranscriptText.menuTitle("Otto", at, now, ZoneOffset.UTC, en).replace(' ', ' ')
        assertEquals("Otto · 9:14 AM", title(today))
        assertEquals("Otto · Yesterday 9:14 PM", title(yesterday))
        assertEquals("Otto · Sep 26, 2025, 9:14 PM", title(lastYear))
        assertEquals("Otto", title(null))
    }

    @Test fun shareReadsEveryPageOldestFirst() = runTest {
        val t = FakeTransport()
        val page1 = (1..500).joinToString(",", "{\"messages\":[", "],\"pagination\":{\"total\":501}}") {
            """{"id":$it,"role":"${if (it % 2 == 1) "user" else "assistant"}","content":"m$it","timestamp":$it}"""
        }
        val page2 = """{"messages":[{"id":501,"role":"user","content":"last","timestamp":501}],"pagination":{"total":501}}"""
        t.onRest("GET", "/messages", { RestAnswer(200, page1) }, { RestAnswer(200, page2) })
        val all = TranscriptText.fetchAll(t, "s-garden", "default")
        assertEquals(501, all.size)
        assertEquals("last", all.last().text)
        val offsets = t.rests.map { r -> r.query.toMap()["offset"] }
        assertEquals(listOf("0", "500"), offsets)
        assertEquals("oldest", t.rests[0].query.toMap()["order"])
    }
}
