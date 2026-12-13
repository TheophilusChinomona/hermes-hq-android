package net.sitekings.hermeshq.screen

import kotlinx.serialization.json.Json
import net.sitekings.hermeshq.net.RpcException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneOffset

/** Bot Screen's wire rules (upstream ScreenWireTests, ScreenshotFeedTests): status, tone, kind, socket URL, screenshots. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ScreenWireTest {
    private fun json(s: String) = Json.parseToJsonElement(s)

    @Test fun statusParsesAndPhases() {
        val s = ScreenStatus.parse(json("""{"supported":true,"installed":true,"running":false,"display":":7","geometry":"1920x1080","blocker":"Dispatch Screen needs permission."}"""))!!
        assertEquals("Hermes HQ Screen needs permission.", s.blocker)
        assertEquals(ScreenPhase.Fallback(ScreenFallback.BLOCKED), ScreenWire.phase(false, s))
        assertEquals(ScreenPhase.Off, ScreenWire.phase(false, s.copy(blocker = null)))
        assertEquals(ScreenPhase.Missing, ScreenWire.phase(false, s.copy(installed = false)))
        assertEquals(ScreenPhase.Fallback(ScreenFallback.UNSUPPORTED), ScreenWire.phase(false, s.copy(supported = false)))
        assertEquals(ScreenPhase.Fallback(ScreenFallback.UNAVAILABLE), ScreenWire.phase(true, null))
        assertEquals(ScreenPhase.Attaching, ScreenWire.phase(false, s.copy(running = true)))
        assertNull(ScreenStatus.parse(json("[]")))
        assertEquals("1920×1080", ScreenWire.screenLabel(s))
        assertEquals("This Mac · 1280×800", ScreenWire.screenLabel(s.copy(display = "This Mac", geometry = "1280x800")))
    }

    @Test fun toneAndKind() {
        val live = ScreenStatus(supported = true, installed = true, running = true)
        assertEquals(ScreenTone.LIVE, ScreenWire.tone(false, live))
        val held = live.copy(lease = ScreenLease(ScreenHolder.HUMAN, ScreenWire.viewerHash("viewer-1")))
        assertEquals(ScreenTone.HUMAN, ScreenWire.tone(false, held, "viewer-1"))
        assertEquals(ScreenTone.OTHER, ScreenWire.tone(false, held, "viewer-2"))
        assertEquals(ScreenTone.UNAVAILABLE, ScreenWire.tone(true, null))
        assertEquals(ScreenKind.SCREENSHOTS to ScreenKind.SCREENSHOTS, ScreenWire.kind(ScreenTone.UNSUPPORTED, null))
        assertEquals(ScreenKind.LIVE to null, ScreenWire.kind(ScreenTone.UNKNOWN, ScreenKind.LIVE))
        assertEquals(12, ScreenWire.viewerHash("x").length)

        ScreenKinds.clear()
        assertEquals("View Screen", ScreenKinds.kind("acct").menuTitle)
        ScreenKinds.note("acct", ScreenTone.UNSUPPORTED)
        assertEquals("Latest Screenshots", ScreenKinds.kind("acct").menuTitle)
        ScreenKinds.note("acct", ScreenTone.OFF)
        assertEquals("Watch Screen", ScreenKinds.kind("acct").menuTitle)
        ScreenKinds.clear()
    }

    @Test fun observedAndSocketUrl() {
        val o = ScreenObserved.parse(json("""{"supported":true,"installed":true,"running":true,"ticket":"t 1","path":"/api/display/ws","viewer_id":"v1"}"""))!!
        assertEquals("v1", o.viewerId)
        assertNull(ScreenObserved.parse(json("""{"supported":true,"ticket":"","path":"/api/display/ws","viewer_id":"v1"}""")))
        assertEquals("wss://gw.example.com/hermes/api/display/ws?display_ticket=t%201", ScreenWire.socketUrl("https://gw.example.com/hermes/", o.path, o.ticket))
        assertEquals("ws://192.0.2.5:8642/api/display/ws?display_ticket=abc", ScreenWire.socketUrl("http://192.0.2.5:8642", "/api/display/ws", "abc"))
        assertNull(ScreenWire.socketUrl("https://gw.example.com", "/api/other", "abc"))
        assertNull(ScreenWire.socketUrl("ftp://gw.example.com", "/api/display/ws", "abc"))
        assertEquals("""{"profile":"ivy","viewer_id":"v1"}""", ScreenWire.observeParams("ivy", "v1").toString())
        assertEquals("""{"profile":"ivy"}""", ScreenWire.observeParams("ivy", null).toString())
    }

    @Test fun unavailableAndWords() {
        assertTrue(ScreenWire.isUnavailable(RpcException(-32601, "nope")))
        assertTrue(ScreenWire.isUnavailable(RpcException(1, "Unknown method display.status")))
        assertFalse(ScreenWire.isUnavailable(RpcException(4000, "bad param")))
        assertEquals("Lost.", ScreenWire.sentence("Lost.."))
        assertEquals("Screen Stopped", ScreenWire.ending(ScreenWire.Close.NOT_RUNNING, "Ivy").first)
    }

    @Test fun latestScreenshotFromStoredRows() {
        val rows = json(
            """{"messages":[
              {"role":"assistant","tool_calls":[{"id":"c1","function":{"name":"computer_use","arguments":"{\"action\":\"left_click\",\"app\":\"Safari\"}"}}]},
              {"role":"tool","tool_name":"computer_use","tool_call_id":"c1","timestamp":1700000000,"content":"done, screenshot saved to /Users/me/.hermes/shots/a.png"},
              {"role":"tool","tool_name":"terminal","content":"screenshot saved to /tmp/x.png"}
            ]}""",
        )
        val shot = ScreenshotRules.latestShot(ScreenshotRules.rows(rows))!!
        assertEquals("c1", shot.id)
        assertEquals("/Users/me/.hermes/shots/a.png", shot.src)
        assertEquals("Clicked in Safari", shot.caption)
        assertEquals(1_700_000_000.0, shot.at)
        assertNull(ScreenshotRules.latestShot(emptyList()))

        val inline = ToolScreenshots.storedScreenshot(json("""{"content":[{"type":"image_url","image_url":{"url":"data:image/png;base64,AAAA"}}]}"""))
        assertTrue(ToolScreenshots.isInline(inline))
        assertEquals("/s/b.jpg", ToolScreenshots.storedScreenshot("""{"meta":{"screenshot_path":"/s/b.jpg"}}"""))
        assertEquals("Opened example.com:8080", ScreenshotRules.shotCaption("browser_navigate", json("""{"url":"https://Example.com:8080/a"}""")))
        assertEquals("Looked at the page", ScreenshotRules.shotCaption("browser_vision", null))
    }

    @Test fun shotAgeAndHeadings() {
        assertEquals("just now", ScreenshotRules.shotAge(100.0, 105.0))
        assertEquals("30 s ago", ScreenshotRules.shotAge(100.0, 130.0))
        assertEquals("3 min ago", ScreenshotRules.shotAge(0.0, 200.0))
        assertEquals("2 h ago", ScreenshotRules.shotAge(0.0, 7300.0))
        assertEquals("Nov 14", ScreenshotRules.shotAge(1_700_000_000.0, 1_700_000_000.0 + 5 * 86_400, ZoneOffset.UTC))
        assertEquals("", ScreenshotRules.shotAge(null, 0.0))
        val (title, detail) = ScreenshotRules.heading(ScreenFallback.BLOCKED, "Ivy", "Needs Screen Recording.")
        assertEquals("Screen sharing needs attention", title)
        assertEquals("Needs Screen Recording. Meanwhile, Ivy’s latest screenshot shows here.", detail)
        assertTrue(ScreenshotRules.emptyLine(ShotState.NONE, "Ivy").startsWith("No screenshots yet."))
        assertEquals(listOf("b", "a"), ScreenshotRules.sessions(json("""{"sessions":[{"id":"a","last_active":1},{"id":"b","last_active":5},{"id":""}]}""")).map { it.first })
    }
}
