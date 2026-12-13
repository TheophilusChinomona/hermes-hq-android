package net.sitekings.hermeshq.screen

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Screen control (docs/spec/3x-screen.md §2.3, §5.5, §5.6, §5.8): the wire, keys, the trackpad and the lease rules. */
class ScreenControlTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun keys(list: List<ByteArray>) = list.map { (it[1].toInt() == 1) to ((it[4].toInt() and 0xFF shl 24) or (it[5].toInt() and 0xFF shl 16) or (it[6].toInt() and 0xFF shl 8) or (it[7].toInt() and 0xFF)) }

    @Test fun inputMessages() {
        assertArrayEquals(bytes(4, 1, 0, 0, 0, 0, 0xff, 0xe3), RfbMessage.key(0xffe3, true))
        assertArrayEquals(bytes(5, 1, 0x02, 0x80, 0x01, 0x90), RfbMessage.pointer(1, 640, 400))
        assertArrayEquals(bytes(6, 0, 0, 0, 0, 0, 0, 5, 0x48, 0x65, 0x6c, 0x6c, 0x6f), RfbMessage.cutText("Hello".toByteArray()))
    }

    @Test fun keysyms() {
        assertEquals(0x48, ScreenKeys.keysym('H'.code))
        assertEquals(0xe9, ScreenKeys.keysym('é'.code))
        assertEquals(0x010020AC, ScreenKeys.keysym('€'.code))
        // Ctrl then c: (0xffe3 down) (0x63 down) (0x63 up) (0xffe3 up).
        assertEquals(listOf(true to 0xffe3, true to 0x63, false to 0x63, false to 0xffe3), keys(ScreenKeys.chord(0x63, setOf(ScreenKeys.Mod.CTRL))))
        // Modifiers go down shift, ctrl, alt, meta and come up in reverse.
        assertEquals(listOf(0xffe1, 0xffe3, 0xffeb, 0x41, 0x41, 0xffeb, 0xffe3, 0xffe1),
            keys(ScreenKeys.chord(0x41, setOf(ScreenKeys.Mod.META, ScreenKeys.Mod.SHIFT, ScreenKeys.Mod.CTRL))).map { it.second })
        val typed = keys(ScreenKeys.text("Hi é €\r\n")).filter { it.first }.map { it.second }
        assertEquals(listOf(0x48, 0x69, 0x20, 0xe9, 0x20, 0x010020AC, ScreenKeys.ENTER), typed)
        assertEquals(listOf(0x1F44B), keys(ScreenKeys.text("\uD83D\uDC4B")).filter { it.first }.map { it.second - 0x01000000 })
    }

    @Test fun paste() {
        assertEquals(ScreenKeys.Paste.Empty, ScreenKeys.paste("", mac = true))
        assertEquals(ScreenKeys.Paste.Empty, ScreenKeys.paste(null, mac = false))
        val mac = ScreenKeys.paste("Hello", mac = true) as ScreenKeys.Paste.Clipboard
        assertArrayEquals(RfbMessage.cutText("Hello".toByteArray()), mac.messages[0])
        assertEquals(listOf(true to 0xffeb, true to 0x76, false to 0x76, false to 0xffeb), keys(mac.messages.drop(1)))
        assertEquals(ScreenKeys.Paste.Typed("héllo \uD83D\uDC4B"), ScreenKeys.paste("héllo \uD83D\uDC4B", mac = true))
        assertEquals(ScreenKeys.Paste.Typed("Hello"), ScreenKeys.paste("Hello", mac = false))
        assertNull(ScreenKeys.latin1("x".repeat(RfbMessage.MAX_CUT_TEXT + 1)))
    }

    @Test fun pointerStartsInTheMiddleAndStaysOnTheDesktop() {
        val p = ScreenPointer()
        assertEquals(640 to 400, p.wire(1280, 800))
        p.moveBy(-10_000f, 50f, 320f, 200f, 1280, 800)
        assertEquals(0 to 600, p.wire(1280, 800))
        p.moveBy(10_000f, 10_000f, 320f, 200f, 1280, 800)
        assertEquals(1279 to 799, p.wire(1280, 800))
    }

    @Test fun gestures() {
        // A tap clicks.
        assertEquals(listOf(ScreenGesture.Out.CLICK), ScreenGesture().lifted())
        // A swipe only moves.
        ScreenGesture().apply { assertTrue(travelled().isEmpty()); assertTrue(lifted().isEmpty()) }
        // Hold still, then lift: right click.
        ScreenGesture().apply { assertEquals(listOf(ScreenGesture.Out.HAPTIC), held()); assertEquals(listOf(ScreenGesture.Out.RIGHT_CLICK), lifted()) }
        // Hold, then move: a drag, released on lift.
        ScreenGesture().apply {
            held()
            assertEquals(listOf(ScreenGesture.Out.PRESS), travelled())
            assertTrue(dragging)
            assertEquals(listOf(ScreenGesture.Out.RELEASE), lifted())
        }
        // A second finger ends a drag where it is, and nothing clicks after.
        ScreenGesture().apply { held(); travelled(); assertEquals(listOf(ScreenGesture.Out.RELEASE), cancelled()); assertTrue(lifted().isEmpty()) }
        ScreenGesture().apply { assertTrue(cancelled().isEmpty()); assertTrue(lifted().isEmpty()) }
        // A moved finger doesn't arm a hold.
        ScreenGesture().apply { travelled(); assertTrue(held().isEmpty()) }
    }

    @Test fun pointerWireAndWheel() {
        val click = ScreenPointerWire.messages(ScreenGesture.Out.CLICK, 10, 20).map { it[1].toInt() }
        assertEquals(listOf(0, 1, 0), click)
        assertEquals(listOf(0, 4, 0), ScreenPointerWire.messages(ScreenGesture.Out.RIGHT_CLICK, 10, 20).map { it[1].toInt() })
        assertEquals(listOf(16, 0), ScreenPointerWire.wheel(down = true, mask = 0, x = 1, y = 1).map { it[1].toInt() })
        assertEquals(listOf(9, 1), ScreenPointerWire.wheel(down = false, mask = 1, x = 1, y = 1).map { it[1].toInt() })
        // 96 pt up at 24 pt a step: 4 steps down; fingers down scroll up.
        assertEquals(4, ScreenGesture.wheelSteps(-96f, 24f))
        assertEquals(-2, ScreenGesture.wheelSteps(50f, 24f))
        assertEquals(0, ScreenGesture.wheelSteps(10f, 24f))
        assertTrue(ScreenGesture.isPinch(1.1f))
        assertFalse(ScreenGesture.isPinch(1.05f))
    }

    @Test fun leaseCallsSendExactlyTheirKeys() {
        assertEquals("""{"profile":"default","viewer_id":"v_9f"}""", ScreenWire.acquireParams("default", "v_9f").toString())
        assertEquals("""{"profile":"default","viewer_id":"v_9f"}""", ScreenWire.releaseParams("default", "v_9f", force = false).toString())
        assertEquals("""{"profile":"default","viewer_id":"v_old","force":true}""", ScreenWire.releaseParams("default", "v_old", force = true).toString())
        assertEquals("""{"profile":"default","force":true}""", ScreenWire.releaseParams("default", null, force = true).toString())
        val answer = HermesJson.parseToJsonElement("""{"lease":{"holder":"human","viewer_hash":"3c1a0b9d2e7f","since":1.0,"epoch":4,"reason":""}}""")
        assertEquals(ScreenLease(ScreenHolder.HUMAN, "3c1a0b9d2e7f", 4), ScreenWire.leaseAnswer(answer))
    }

    @Test fun leaseEventsAndOrdering() {
        val payload = HermesJson.parseToJsonElement("""{"profile_key":"/home/example/.hermes","lease":{"holder":"agent","epoch":5}}""").jsonObject
        assertEquals(ScreenLease(ScreenHolder.AGENT, null, 5), ScreenWire.eventLease("display.lease", payload, "/home/example/.hermes"))
        assertNull(ScreenWire.eventLease("display.lease", payload, "/home/other/.hermes"))
        assertNull(ScreenWire.eventLease("display.lease", payload, null))
        assertNull(ScreenWire.eventLease("message.delta", payload, "/home/example/.hermes"))
        assertTrue(ScreenLease(epoch = 3).isOlder(ScreenLease(epoch = 4)))
        assertFalse(ScreenLease(epoch = 4).isOlder(ScreenLease(epoch = 4)))
        assertFalse(ScreenLease(epoch = 1).isOlder(null))
        val status = ScreenStatus.parse(HermesJson.parseToJsonElement("""{"profile_key":"/home/example/.hermes","supported":true}"""))
        assertEquals("/home/example/.hermes", status?.profileKey)
        assertEquals(null, ScreenStatus.parse(JsonObject(emptyMap()))?.profileKey)
    }

    @Test fun captions() {
        val hash = ScreenWire.viewerHash("v_1")
        val mine = ScreenLease(ScreenHolder.HUMAN, hash, 2)
        assertTrue(ScreenWire.holds(mine, "v_1"))
        assertEquals("You are in control", ControlWords.screenCaption(mine, ScreenWire.holds(mine, "v_1"), "Ivy"))
        assertEquals("Another viewer is in control", ControlWords.screenCaption(mine, ScreenWire.holds(mine, "v_2"), "Ivy"))
        assertEquals("Ivy is in control", ControlWords.screenCaption(ScreenLease(), false, "Ivy"))
        assertEquals("The bot is in control", ControlWords.screenCaption(null, false, ""))
    }
}
