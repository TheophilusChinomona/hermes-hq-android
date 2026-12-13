package net.sitekings.hermeshq.browser

import androidx.compose.ui.geometry.Offset
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Watch Browser's wire (upstream BrowserWire.swift, BrowserTrackpadMath.swift); invented example data only. */
class BrowserWireTest {
    private val id = "0123456789abcdef01234567"
    private fun json(text: String) = HermesJson.parseToJsonElement(text)

    @Test fun idsAndPaths() {
        assertTrue(BrowserWire.isBrowserId(id))
        assertFalse(BrowserWire.isBrowserId(id.uppercase()))
        assertFalse(BrowserWire.isBrowserId("abc"))
        assertEquals("/api/plugins/hermes-hq-browser/sessions/$id/watch", BrowserWire.watchPath(id))
        assertEquals("/api/plugins/dispatch-browser/sessions/$id/watch", BrowserWire.watchPath(id, BrowserWire.LEGACY_PLUGIN))
        assertNull(BrowserWire.watchPath("../x"))
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 10_000L, 10_000L), (1..6).map(BrowserWire::reconnectDelayMs))
        assertEquals(Triple(64, 2048, 3.0), BrowserWire.viewSize(10.0, 5000.0, 4.0))
        assertEquals(Triple(390, 700, 1.0), BrowserWire.viewSize(389.6, 700.0, 0.5))
    }

    @Test fun theActivityList() {
        val list = json("""{"schema":"dispatch-browser.list.v3","browsers":[
            {"id":"$id","profile":"ivy","session_id":"s2","session_ids":["s1","s2"],"url":"https://www.example.com/a","busy":1,"control":"bot","agent_at":100},
            {"id":"bbbbbbbbbbbbbbbbbbbbbbbb","profile":"ivy","agent_at":200,"control":"person","ask":"  Sign in please  "},
            {"id":"bad","profile":"ivy"}]}""")
        val rows = BrowserRow.parseList(list)!!
        assertEquals(2, rows.size)
        assertEquals(listOf("s1", "s2"), rows[0].sessionIds)
        assertTrue(rows[0].active)
        assertEquals("Sign in please", rows[1].ask)
        assertEquals(BrowserControl.PERSON, rows[1].control)
        assertTrue(rows[1].inUse)
        assertEquals("bbbbbbbbbbbbbbbbbbbbbbbb", BrowserRow.forBot(rows, "ivy")?.id)
        assertNull(BrowserRow.forBot(rows, "max"))
        assertNull(BrowserRow.parseList(json("""{"schema":"other","browsers":[]}""")))
        // Idle long enough: not in use.
        val idle = BrowserRow.parse(json("""{"id":"$id","profile":"ivy","agent_at":100}"""), nowS = 1000.0)!!
        assertFalse(idle.active)
        assertFalse(idle.inUse)
    }

    @Test fun watchMessages() {
        val state = BrowserServerMessage.parse("""{"type":"state","tabs":[{"id":"t1","title":"Example","url":"https://example.com"},{"id":"t2","title":"","url":"about:blank"}],
            "tab":"t1","follow":false,"control":{"state":"person","mine":true,"epoch":7},"ask":" "}""") as BrowserServerMessage.State
        assertEquals(2, state.state.tabs.size)
        assertEquals("Example", state.state.currentTab?.title)
        assertFalse(state.state.follow)
        assertEquals(BrowserControlState(BrowserControl.PERSON, true, 7), state.state.control)
        assertNull(state.state.ask)
        val jpeg = java.util.Base64.getEncoder().encodeToString(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3))
        val frame = BrowserServerMessage.parse("""{"type":"frame","seq":3,"tab":"t1","width":1280,"height":800,"image":"data:image/jpeg;base64,$jpeg"}""") as BrowserServerMessage.Frame
        assertEquals(3, frame.frame.seq)
        assertEquals(7, frame.frame.jpeg.size)
        assertNull(BrowserServerMessage.parse("""{"type":"frame","seq":0,"width":1,"height":1,"image":"data:image/jpeg;base64,$jpeg"}"""))
        assertNull(BrowserServerMessage.parse("""{"type":"frame","seq":1,"width":1,"height":1,"image":"data:image/png;base64,AAAA"}"""))
        assertEquals(BrowserServerMessage.Ping, BrowserServerMessage.parse("""{"type":"ping"}"""))
        assertEquals(BrowserServerMessage.Ended("closed"), BrowserServerMessage.parse("""{"type":"ended"}"""))
        assertEquals(BrowserServerMessage.Ended("unresponsive"), BrowserServerMessage.parse("""{"type":"ended","reason":"unresponsive"}"""))
        assertEquals(BrowserServerMessage.Error("The browser didn’t take that."), BrowserServerMessage.parse("""{"type":"error"}"""))
        assertNull(BrowserServerMessage.parse("not json"))
        assertNull(BrowserServerMessage.parse("""{"type":"state","tabs":[],"control":{"state":"robot"}}"""))
    }

    @Test fun whatThePhoneSends() {
        assertEquals("""{"type":"hello","viewer":"abc"}""", BrowserClientMessage.hello("abc"))
        assertEquals("""{"type":"view","width":390,"height":700,"scale":3.0}""", BrowserClientMessage.view(390, 700, 3.0))
        assertEquals("""{"type":"ack","seq":4}""", BrowserClientMessage.ack(4))
        assertEquals("""{"type":"give"}""", BrowserClientMessage.give)
        assertEquals("""{"type":"tab","id":"t2"}""", BrowserClientMessage.tab("t2"))
        assertEquals("""{"type":"tap","x":0.1235,"y":1.0,"epoch":7}""", BrowserClientMessage.input(BrowserInput.Tap(0.123456, 1.4), 7))
        assertEquals("""{"type":"scroll","x":0.5,"y":0.5,"dx":0,"dy":-120,"epoch":2}""", BrowserClientMessage.input(BrowserInput.Scroll(0.5, 0.5, 0, -120), 2))
        assertEquals("""{"type":"key","key":"Enter"}""", BrowserClientMessage.input(BrowserInput.Key("Enter"), null))
        assertEquals("""{"type":"nav","action":"back","epoch":1}""", BrowserClientMessage.input(BrowserInput.Nav("back"), 1))
        assertEquals("""{"type":"select_all","epoch":1}""", BrowserClientMessage.input(BrowserInput.SelectAll, 1))
    }

    @Test fun pluginHealth() {
        assertEquals(BrowserSetup.READY, BrowserHealth.setup(json("""{"installed":true,"protocol":3,"features":{"control":true}}""")))
        assertEquals(BrowserSetup.UPDATE, BrowserHealth.setup(json("""{"installed":true,"protocol":2}""")))
        assertEquals(BrowserSetup.DRIFT, BrowserHealth.setup(json("""{"installed":false,"protocol":3,"drift":["browser tools unavailable"]}""")))
        assertEquals(BrowserSetup.UPDATE, BrowserHealth.setup(json("""{"installed":false,"protocol":3,"missing":["websockets"],"drift":["x"]}""")))
        assertEquals(BrowserSetup.MISSING, BrowserHealth.setup(json("""{"installed":false}""")))
        assertEquals(BrowserSetup.MISSING, BrowserHealth.setup(null))
    }

    @Test fun whyThereIsNoBrowser() {
        val bots = json("""{"schema":"dispatch-browser.bots.v1","bots":[{"profile":"ivy","status":"port_taken","error":"Port 9222 is in use."}]}""")
        val own = OwnBrowser.parse(bots, "ivy")!!
        assertEquals("port_taken", own.status)
        assertEquals("unknown", OwnBrowser.parse(bots, "max")?.status)
        assertNull(OwnBrowser.parse(json("""{"schema":"x"}"""), "ivy"))
        val copy = BrowserEmptyCopy.noBrowser(own.status, own.error, "Ivy")
        assertEquals("Ivy’s Browser Can’t Start", copy.title)
        assertTrue(copy.body.endsWith("\n\nPort 9222 is in use."))
        assertTrue(BrowserEmptyCopy.noBrowser("loading", null, "Ivy").waiting)
        assertEquals("Opening Ivy’s Browser", BrowserEmptyCopy.noBrowser("ready", null, "Ivy").title)
        assertEquals("No Browser Open", BrowserEmptyCopy.noBrowser("whatever", null, "Ivy").title)
    }

    @Test fun addressesAndPaste() {
        assertEquals(BrowserAddress("example.com", true), BrowserAddress.of("https://www.example.com/path?q=1"))
        assertEquals(BrowserAddress("example.com:8080", false), BrowserAddress.of("http://example.com:8080/"))
        assertEquals(BrowserAddress("New Tab", false), BrowserAddress.of("about:blank"))
        assertEquals(BrowserAddress("Local page", false), BrowserAddress.of("data:text/html,hi"))
        assertEquals("", BrowserAddress.of(null).host)
        assertTrue(BrowserAddress.isBlank("chrome://newtab/"))
        assertEquals(listOf("ab\nc"), BrowserWire.pasteChunks("ab\r\nc"))
        assertEquals(listOf("abc", "de"), BrowserWire.pasteChunks("abcde", size = 3))
        // A character with its modifier stays in one chunk.
        assertEquals(listOf("a", "\uD83D\uDC4B\uD83C\uDFFD"), BrowserWire.pasteChunks("a\uD83D\uDC4B\uD83C\uDFFD", size = 2))
        assertEquals(listOf("e\u0301", "\uD83D\uDC69\u200D\uD83D\uDCBB", "x"), BrowserWire.characters("e\u0301\uD83D\uDC69\u200D\uD83D\uDCBBx"))
        assertEquals(50, BrowserWire.pasteChunks("x".repeat(200), size = 1).size)
    }

    @Test fun trackpad() {
        assertEquals(Offset(0.75f, 0.5f), BrowserTrackpad.move(Offset(0.5f, 0.5f), 100f, 0f, 400f, 300f))
        assertEquals(Offset(0f, 1f), BrowserTrackpad.move(Offset(0.1f, 0.9f), -400f, 300f, 400f, 300f))
        assertEquals(0 to 200, BrowserTrackpad.scroll(0f, -100f, 400f, 300f, 800f, 600f))
        BrowserTrackpad.Finger().apply { assertEquals(listOf(BrowserTrackpad.Out.TAP), lifted()) }
        BrowserTrackpad.Finger().apply { travelled(); assertTrue(lifted().isEmpty()) }
        BrowserTrackpad.Finger().apply {
            assertEquals(listOf(BrowserTrackpad.Out.DOWN), held())
            travelled()
            assertEquals(listOf(BrowserTrackpad.Out.UP), lifted())
        }
        BrowserTrackpad.Finger().apply { held(); assertEquals(listOf(BrowserTrackpad.Out.UP), cancelled()); assertTrue(lifted().isEmpty()) }
        assertNotNull(BrowserTrackpad.Finger().held().firstOrNull())
    }
}
