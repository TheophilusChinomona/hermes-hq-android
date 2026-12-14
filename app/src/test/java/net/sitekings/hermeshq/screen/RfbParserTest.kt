package net.sitekings.hermeshq.screen

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

/** The view-only RFB client (upstream RFBProtocolTests): handshake, Raw, CopyRect, resize, and byte-at-a-time feeding. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RfbParserTest {
    private class Bytes {
        val out = ByteArrayOutputStream()
        fun u8(v: Int) = apply { out.write(v) }
        fun u16(v: Int) = apply { out.write(v shr 8); out.write(v and 0xFF) }
        fun u32(v: Int) = apply { out.write(v ushr 24); out.write((v ushr 16) and 0xFF); out.write((v ushr 8) and 0xFF); out.write(v and 0xFF) }
        fun raw(b: ByteArray) = apply { out.write(b) }
        fun text(s: String) = raw(s.toByteArray())
        fun build(): ByteArray = out.toByteArray()
    }

    /** Version, None offered, OK, ServerInit 4×2 named "demo". */
    private fun handshake(): ByteArray = Bytes().text("RFB 003.008\n").u8(1).u8(1).u32(0)
        .u16(4).u16(2).raw(ByteArray(16)).u32(4).text("demo").build()

    /** One update: a 2×1 Raw rect at (1,0) red, green; then a CopyRect of it to (1,1). */
    private fun update(): ByteArray = Bytes().u8(0).u8(0).u16(2)
        .u16(1).u16(0).u16(2).u16(1).u32(0).raw(byteArrayOf(0, 0, 0xFF.toByte(), 0, 0, 0xFF.toByte(), 0, 0))
        .u16(1).u16(1).u16(2).u16(1).u32(1).u16(1).u16(0).build()

    @Test fun handshakeThenRawAndCopyRect() {
        val p = RfbParser()
        val hello = p.feed(handshake())
        assertTrue(hello.ready)
        assertEquals("demo", p.name)
        assertArrayEquals("RFB 003.008\n".toByteArray(), hello.send[0])
        assertArrayEquals(byteArrayOf(1), hello.send[1])   // None
        assertArrayEquals(byteArrayOf(1), hello.send[2])   // shared
        assertArrayEquals(RfbMessage.setEncodings(), hello.send[4])
        assertArrayEquals(RfbMessage.updateRequest(false, 4, 2), hello.send[5])

        val out = p.feed(update())
        assertEquals(1, out.updates)
        assertEquals(2, out.rects)
        val fb = p.framebuffer!!
        assertEquals(0xFFFF0000.toInt(), fb.pixels[1])
        assertEquals(0xFF00FF00.toInt(), fb.pixels[2])
        assertEquals(0xFFFF0000.toInt(), fb.pixels[4 + 1])
        assertEquals(0xFF00FF00.toInt(), fb.pixels[4 + 2])
        assertEquals(0, fb.pixels[0])
    }

    @Test fun sameResultOneByteAtATime() {
        val whole = RfbParser().apply { feed(handshake()); feed(update()) }
        val drip = RfbParser()
        var updates = 0
        (handshake() + update()).forEach { updates += drip.feed(byteArrayOf(it)).updates }
        assertEquals(1, updates)
        assertArrayEquals(whole.framebuffer!!.pixels, drip.framebuffer!!.pixels)
    }

    @Test fun desktopSizeResizes() {
        val p = RfbParser().apply { feed(handshake()) }
        val out = p.feed(Bytes().u8(0).u8(0).u16(1).u16(0).u16(0).u16(8).u16(6).u32(-223).build())
        assertTrue(out.resized)
        assertEquals(8, p.framebuffer!!.width)
        assertEquals(6, p.framebuffer!!.height)
    }

    @Test fun badDataFailsClosed() {
        fun fails(bytes: ByteArray, reason: String) {
            try { RfbParser().feed(bytes); fail("expected $reason") } catch (e: RfbException) { assertTrue(e.reason, e.reason.startsWith(reason)) }
        }
        fails("HTTP/1.1 200\n".toByteArray(), "bad-version")
        fails(Bytes().text("RFB 003.008\n").u8(1).u8(2).build(), "no-security")
        fails(Bytes().text("RFB 003.008\n").u8(0).u32(4).text("nope").build(), "security-failed")
        fails(handshake() + Bytes().u8(0).u8(0).u16(1).u16(3).u16(0).u16(4).u16(1).u32(0).build(), "rect-outside")
        fails(handshake() + Bytes().u8(0).u8(0).u16(1).u16(0).u16(0).u16(1).u16(1).u32(16).build(), "unknown-encoding")
        fails(handshake() + Bytes().u8(9).build(), "unknown-message")
        assertNull(RfbFramebuffer.create(9000, 10))
        assertNull(RfbFramebuffer.create(0, 10))
    }
}
