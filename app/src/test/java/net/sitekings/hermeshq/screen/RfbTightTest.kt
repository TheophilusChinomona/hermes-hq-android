package net.sitekings.hermeshq.screen

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater

/** Tight (Fill, JPEG, Basic with copy / palette / gradient filters and its four zlib streams) from crafted byte vectors. */
class RfbTightTest {
    private class Bytes {
        val out = ByteArrayOutputStream()
        fun u8(v: Int) = apply { out.write(v) }
        fun u16(v: Int) = apply { out.write(v shr 8); out.write(v and 0xFF) }
        fun u32(v: Int) = apply { out.write(v ushr 24); out.write((v ushr 16) and 0xFF); out.write((v ushr 8) and 0xFF); out.write(v and 0xFF) }
        fun raw(b: ByteArray) = apply { out.write(b) }
        fun text(s: String) = raw(s.toByteArray())
        /** Tight's compact length. */
        fun compact(n: Int) = apply {
            if (n < 0x80) u8(n) else if (n < 0x4000) { u8((n and 0x7F) or 0x80); u8(n shr 7) }
            else { u8((n and 0x7F) or 0x80); u8(((n shr 7) and 0x7F) or 0x80); u8(n shr 14) }
        }
        fun build(): ByteArray = out.toByteArray()
    }

    /** Server-side zlib streams, as a Tight encoder keeps them: one per stream id, sync-flushed per rect. */
    private class Encoder {
        val deflaters = Array(4) { Deflater() }
        fun chunk(stream: Int, data: ByteArray): ByteArray {
            val d = deflaters[stream]
            d.setInput(data)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (true) {
                val n = d.deflate(buf, 0, buf.size, Deflater.SYNC_FLUSH)
                out.write(buf, 0, n)
                if (n < buf.size) break
            }
            return out.toByteArray()
        }
        fun reset(stream: Int) { deflaters[stream].end(); deflaters[stream] = Deflater() }
    }

    private fun handshake(w: Int, h: Int): ByteArray = Bytes().text("RFB 003.008\n").u8(1).u8(1).u32(0)
        .u16(w).u16(h).raw(ByteArray(16)).u32(1).text("t").build()

    private fun rect(x: Int, y: Int, w: Int, h: Int) = Bytes().u16(x).u16(y).u16(w).u16(h).u32(7)
    private fun update(vararg rects: ByteArray): ByteArray = Bytes().u8(0).u8(0).u16(rects.size).apply { rects.forEach { raw(it) } }.build()

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun rgbBlock(w: Int, h: Int, colour: (Int, Int) -> Triple<Int, Int, Int>): ByteArray {
        val out = ByteArray(w * h * 3)
        for (y in 0 until h) for (x in 0 until w) {
            val (r, g, b) = colour(x, y)
            val at = (y * w + x) * 3
            out[at] = r.toByte(); out[at + 1] = g.toByte(); out[at + 2] = b.toByte()
        }
        return out
    }

    private fun parser(w: Int, h: Int, jpeg: RfbJpeg = RfbJpeg { _, _, _ -> null }) = RfbParser(jpeg).apply { feed(handshake(w, h)) }

    /** The client asks for Tight first, then CopyRect and Raw, JPEG quality 7 and compression 2. */
    @Test fun asksForTight() {
        val hello = RfbParser().feed(handshake(4, 4))
        val encodings = hello.send.first { it[0] == 2.toByte() }
        assertArrayEquals(RfbMessage.setEncodings(intArrayOf(7, 1, 0, -25, -254, -224, -223, -308)), encodings)
    }

    @Test fun fillPaintsTheRect() {
        val p = parser(4, 3)
        val out = p.feed(update(rect(1, 1, 2, 2).u8(0x80).u8(10).u8(20).u8(30).build()))
        assertEquals(1, out.updates)
        val fb = p.framebuffer!!
        assertEquals(argb(10, 20, 30), fb.pixels[1 * 4 + 1])
        assertEquals(argb(10, 20, 30), fb.pixels[2 * 4 + 2])
        assertEquals(0, fb.pixels[0])
        assertEquals(0, fb.pixels[1 * 4 + 3])
    }

    /** Fewer than 12 bytes of pixel data are sent as they are, never compressed. */
    @Test fun smallBasicRectIsUncompressed() {
        val px = rgbBlock(3, 1) { x, _ -> Triple(x * 10, 0, 255) }
        assertEquals(9, px.size)
        val p2 = parser(3, 1)
        p2.feed(update(rect(0, 0, 3, 1).u8(0x00).raw(px).build()))
        assertEquals(argb(0, 0, 255), p2.framebuffer!!.pixels[0])
        assertEquals(argb(20, 0, 255), p2.framebuffer!!.pixels[2])
        p2.close()
    }

    @Test fun basicCopyFilterInflatesAndContinuesTheStream() {
        val enc = Encoder()
        val first = rgbBlock(4, 2) { x, y -> Triple(x * 40, y * 100, 7) }
        val second = rgbBlock(4, 2) { x, y -> Triple(200, x * 10, y * 50) }
        val c1 = enc.chunk(1, first)
        val c2 = enc.chunk(1, second)
        // Stream 1 (bits 4–5 = 01), no explicit filter: copy.
        val bytes = update(rect(0, 0, 4, 2).u8(0x10).compact(c1.size).raw(c1).build()) +
            update(rect(0, 2, 4, 2).u8(0x10).compact(c2.size).raw(c2).build())
        val p = parser(4, 4)
        assertEquals(2, p.feed(bytes).updates)
        val fb = p.framebuffer!!
        assertEquals(argb(120, 100, 7), fb.pixels[1 * 4 + 3])
        assertEquals(argb(200, 30, 50), fb.pixels[3 * 4 + 3])

        // The same bytes one at a time give the same picture.
        val drip = parser(4, 4)
        var updates = 0
        bytes.forEach { updates += drip.feed(byteArrayOf(it)).updates }
        assertEquals(2, updates)
        assertArrayEquals(fb.pixels, drip.framebuffer!!.pixels)
    }

    @Test fun resetBitStartsTheStreamOver() {
        val enc = Encoder()
        val a = rgbBlock(4, 1) { _, _ -> Triple(1, 2, 3) }
        val b = rgbBlock(4, 1) { _, _ -> Triple(9, 8, 7) }
        val c1 = enc.chunk(0, a)
        enc.reset(0)
        val c2 = enc.chunk(0, b)
        val p = parser(4, 2)
        p.feed(update(rect(0, 0, 4, 1).u8(0x00).compact(c1.size).raw(c1).build()))
        // Control 0x01: reset stream 0 before this rect (the encoder began a new zlib stream with a header).
        p.feed(update(rect(0, 1, 4, 1).u8(0x01).compact(c2.size).raw(c2).build()))
        assertEquals(argb(1, 2, 3), p.framebuffer!!.pixels[0])
        assertEquals(argb(9, 8, 7), p.framebuffer!!.pixels[4])
    }

    @Test fun twoColourPaletteIsOneBitPerPixel() {
        // 10×2: rows of (10 + 7) / 8 = 2 bytes; under 12 bytes, so uncompressed.
        val bits = byteArrayOf(0b1010_0000.toByte(), 0b0100_0000, 0xFF.toByte(), 0b1100_0000.toByte())
        val p = parser(10, 2)
        // Explicit filter (bit 6), stream 0; filter 1 = palette, 2 colours: red, blue.
        p.feed(update(rect(0, 0, 10, 2).u8(0x40).u8(1).u8(1).raw(byteArrayOf(255.toByte(), 0, 0, 0, 0, 255.toByte())).raw(bits).build()))
        val fb = p.framebuffer!!
        val red = argb(255, 0, 0); val blue = argb(0, 0, 255)
        assertEquals(blue, fb.pixels[0]); assertEquals(red, fb.pixels[1]); assertEquals(blue, fb.pixels[2]); assertEquals(red, fb.pixels[3])
        assertEquals(red, fb.pixels[8]); assertEquals(blue, fb.pixels[9])
        (10 until 20).forEach { assertEquals(blue, fb.pixels[it]) }
    }

    @Test fun manyColourPaletteIsOneBytePerPixelAndChecksIndexes() {
        val enc = Encoder()
        val indexes = ByteArray(16) { (it % 3).toByte() }
        val c = enc.chunk(2, indexes)
        val palette = byteArrayOf(10, 0, 0, 0, 20, 0, 0, 0, 30)
        val p = parser(4, 4)
        p.feed(update(rect(0, 0, 4, 4).u8(0x60).u8(1).u8(2).raw(palette).compact(c.size).raw(c).build()))
        val fb = p.framebuffer!!
        assertEquals(argb(10, 0, 0), fb.pixels[0])
        assertEquals(argb(0, 20, 0), fb.pixels[1])
        assertEquals(argb(0, 0, 30), fb.pixels[2])

        val bad = Encoder().chunk(0, ByteArray(16) { 5 })
        try {
            parser(4, 4).feed(update(rect(0, 0, 4, 4).u8(0x40).u8(1).u8(2).raw(palette).compact(bad.size).raw(bad).build()))
            fail("an index past the palette")
        } catch (e: RfbException) { assertEquals("bad-filter", e.reason) }
    }

    @Test fun gradientFilterPredictsFromNeighbours() {
        // A 2×2 picture and its gradient-coded residues: each = pixel − clamp(left + up − corner).
        val picture = intArrayOf(10, 20, 30, 50, 60, 70, /**/ 100, 110, 120, 200, 210, 220)
        val residue = ByteArray(12)
        for (row in 0 until 2) for (col in 0 until 2) for (c in 0 until 3) {
            val at = (row * 2 + col) * 3 + c
            val left = if (col > 0) picture[at - 3] else 0
            val up = if (row > 0) picture[at - 6] else 0
            val corner = if (row > 0 && col > 0) picture[at - 9] else 0
            residue[at] = ((picture[at] - (left + up - corner).coerceIn(0, 255)) and 0xFF).toByte()
        }
        assertArrayEquals(picture.map { it.toByte() }.toByteArray(), TightFilter.gradient(residue, 2, 2))
        val c = Encoder().chunk(3, residue)
        val p = parser(2, 2)
        p.feed(update(rect(0, 0, 2, 2).u8(0x70).u8(2).compact(c.size).raw(c).build()))
        assertEquals(argb(200, 210, 220), p.framebuffer!!.pixels[3])
    }

    @Test fun jpegIsDecodedIntoTheRect() {
        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())
        var seen: ByteArray? = null
        val p = parser(4, 4, RfbJpeg { data, maxW, maxH ->
            seen = data
            assertEquals(4, maxW); assertEquals(4, maxH)
            RfbImage(2, 2, IntArray(4) { argb(it * 50, 0, 0) })
        })
        val out = p.feed(update(rect(2, 2, 2, 2).u8(0x90).compact(jpegBytes.size).raw(jpegBytes).build()))
        assertEquals(1, out.updates)
        assertArrayEquals(jpegBytes, seen)
        val fb = p.framebuffer!!
        assertEquals(argb(0, 0, 0), fb.pixels[2 * 4 + 2])
        assertEquals(argb(150, 0, 0), fb.pixels[3 * 4 + 3])
        assertEquals(0, p.failedJPEGs)
    }

    @Test fun threeBadJpegsInARowEndTheStream() {
        val notJpeg = byteArrayOf(1, 2, 3, 4)
        val one = rect(0, 0, 2, 2).u8(0x90).compact(notJpeg.size).raw(notJpeg).build()
        val p = parser(4, 4, RfbJpeg { _, _, _ -> fail("not a JPEG: never decoded"); null })
        p.feed(update(one))
        p.feed(update(one))
        assertEquals(2, p.failedJPEGs)
        try { p.feed(update(one)); fail("third bad JPEG") } catch (e: RfbException) { assertEquals("bad-jpegs", e.reason) }
    }

    @Test fun jpegBiggerThanTheScreenIsRefused() {
        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0, 0)
        val p = parser(4, 4, RfbJpeg { _, _, _ -> RfbImage(8, 8, IntArray(64)) })
        p.feed(update(rect(0, 0, 4, 4).u8(0x90).compact(jpegBytes.size).raw(jpegBytes).build()))
        assertEquals(1, p.failedJPEGs)
        assertEquals(0, p.framebuffer!!.pixels[0])
    }

    @Test fun badTightDataFailsClosed() {
        fun fails(rectBytes: ByteArray, reason: String) {
            try { parser(4, 4).feed(update(rectBytes)); fail("expected $reason") } catch (e: RfbException) { assertTrue(e.reason, e.reason.startsWith(reason)) }
        }
        fails(rect(0, 0, 2, 2).u8(0xA0).build(), "bad-filter")                       // no such compression kind
        fails(rect(0, 0, 2, 2).u8(0x40).u8(7).build(), "bad-filter")                 // no such filter
        fails(rect(0, 0, 2, 2).u8(0x40).u8(1).u8(0).build(), "bad-filter")           // a one-colour palette
        fails(rect(0, 0, 4, 4).u8(0x00).compact(4).raw(byteArrayOf(1, 2, 3, 4)).build(), "zlib")
        fails(rect(3, 3, 2, 2).u8(0x80).u8(0).u8(0).u8(0).build(), "rect-outside")
        // More pixels than the rect holds: the leftover inflates to something.
        val tooMany = Encoder().chunk(0, ByteArray(60))
        fails(rect(0, 0, 4, 4).u8(0x00).compact(tooMany.size).raw(tooMany).build(), "zlib")
    }
}
