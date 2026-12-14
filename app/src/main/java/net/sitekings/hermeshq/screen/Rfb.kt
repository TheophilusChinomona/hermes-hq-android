package net.sitekings.hermeshq.screen

// A view-only RFB 3.8 client (upstream HermesKit/Screen/RFBProtocol.swift and RFBDecoders.swift, docs/spec/3x-screen.md
// §2.3): an incremental parser over a growing byte buffer (RFB messages do not line up with WebSocket frames, so it
// gives the same result fed one byte at a time), the handshake, the server messages, the decoders (Raw, CopyRect,
// Tight Fill / JPEG / Basic with its four zlib streams) and the client messages. Bad data ends in a typed error, never
// a crash, and never grows memory without bound. Pure Kotlin but for the JPEG decoder, which is passed in.

import java.util.zip.DataFormatException
import java.util.zip.Inflater

class RfbException(val reason: String) : Exception(reason)

/** The picture: one ARGB int per pixel (the 32-bit little-endian BGRX the client asks for, made opaque). */
class RfbFramebuffer private constructor(val width: Int, val height: Int) {
    val pixels = IntArray(width * height)

    fun contains(x: Int, y: Int, w: Int, h: Int) = x >= 0 && y >= 0 && w >= 0 && h >= 0 && x + w <= width && y + h <= height

    /** [rows] full rows of BGRX bytes at [offset] into the rect at ([x], [y]). */
    fun writeRaw(x: Int, y: Int, w: Int, rows: Int, from: ByteArray, offset: Int) {
        var at = offset
        for (row in 0 until rows) {
            var p = (y + row) * width + x
            repeat(w) {
                val b = from[at].toInt() and 0xFF
                val g = from[at + 1].toInt() and 0xFF
                val r = from[at + 2].toInt() and 0xFF
                pixels[p++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                at += 4
            }
        }
    }

    /** Tight Fill: one colour over the rect. */
    fun fill(x: Int, y: Int, w: Int, h: Int, r: Int, g: Int, b: Int) {
        if (w <= 0 || h <= 0) return
        val colour = (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
        for (row in 0 until h) java.util.Arrays.fill(pixels, (y + row) * width + x, (y + row) * width + x + w, colour)
    }

    /** Tight's 3-byte RGB pixels, row by row. */
    fun writeRGB(x: Int, y: Int, w: Int, h: Int, rgb: ByteArray) {
        var at = 0
        for (row in 0 until h) {
            var p = (y + row) * width + x
            repeat(w) {
                pixels[p++] = (0xFF shl 24) or ((rgb[at].toInt() and 0xFF) shl 16) or ((rgb[at + 1].toInt() and 0xFF) shl 8) or (rgb[at + 2].toInt() and 0xFF)
                at += 3
            }
        }
    }

    /** A decoded JPEG drawn into the rect (scaled to it when its size differs). */
    fun draw(image: RfbImage, x: Int, y: Int, w: Int, h: Int) {
        if (w <= 0 || h <= 0 || image.width <= 0 || image.height <= 0) return
        for (row in 0 until h) {
            val sy = if (image.height == h) row else row * image.height / h
            val line = (y + row) * width + x
            if (image.width == w) System.arraycopy(image.pixels, sy * image.width, pixels, line, w)
            else for (col in 0 until w) pixels[line + col] = image.pixels[sy * image.width + col * image.width / w] or (0xFF shl 24)
        }
    }

    /** Overlap-safe: rows go bottom-up when the copy moves down. */
    fun copyRect(x: Int, y: Int, w: Int, h: Int, fromX: Int, fromY: Int) {
        if (w <= 0 || h <= 0) return
        val rows = if (y > fromY) (h - 1 downTo 0) else (0 until h)
        for (row in rows) System.arraycopy(pixels, (fromY + row) * width + fromX, pixels, (y + row) * width + x, w)
    }

    companion object {
        const val MAX_SIDE = 8192
        const val MAX_BYTES = 64 * 1024 * 1024

        fun allowed(width: Int, height: Int) =
            width > 0 && height > 0 && width <= MAX_SIDE && height <= MAX_SIDE && width.toLong() * height * 4 <= MAX_BYTES

        /** Null for a size outside the limits (bad data can never make the app reserve more than 64 MB). */
        fun create(width: Int, height: Int): RfbFramebuffer? = if (allowed(width, height)) RfbFramebuffer(width, height) else null
    }
}

/** What the client sends: 0, 2 and 3, and 4, 5 and 6 while this phone holds the screen (docs/spec/3x-screen.md §2.3). */
object RfbMessage {
    /**
     * Tight, CopyRect, Raw, quality 7, compression 2, LastRect, DesktopSize, ExtendedDesktopSize: in this order. Never
     * Cursor, ExtendedMouseButtons, ContinuousUpdates, Fence, XVP or H.264 (they break the gateway's framing or the pull
     * model).
     */
    val ENCODINGS = intArrayOf(7, 1, 0, -25, -254, -224, -223, -308)

    /** 32 bits per pixel, depth 24, little-endian, true colour, 255/255/255, shifts R 16 · G 8 · B 0 (BGRX in memory). */
    fun setPixelFormat(): ByteArray = byteArrayOf(0, 0, 0, 0, 32, 24, 0, 1, 0, 255.toByte(), 0, 255.toByte(), 0, 255.toByte(), 16, 8, 0, 0, 0, 0)

    fun setEncodings(list: IntArray = ENCODINGS): ByteArray {
        val out = ArrayList<Byte>()
        out += listOf(2, 0, (list.size shr 8).toByte(), (list.size and 0xFF).toByte())
        list.forEach { out += be32(it) }
        return out.toByteArray()
    }

    fun updateRequest(incremental: Boolean, width: Int, height: Int): ByteArray =
        (listOf<Byte>(3, if (incremental) 1 else 0, 0, 0, 0, 0) + be16(width) + be16(height)).toByteArray()

    /** ClientCutText's limit (`MAX_PASTE_CUT_TEXT`); longer text is typed instead. */
    const val MAX_CUT_TEXT = 262_144

    /** KeyEvent `[4, down, 0, 0, keysym]`. */
    fun key(keysym: Int, down: Boolean): ByteArray = (listOf<Byte>(4, if (down) 1 else 0, 0, 0) + be32(keysym)).toByteArray()

    /** PointerEvent `[5, mask, x, y]`: mask bit 0 left, 1 middle, 2 right, 3 wheel up, 4 wheel down. */
    fun pointer(mask: Int, x: Int, y: Int): ByteArray = (listOf<Byte>(5, (mask and 0xFF).toByte()) + be16(x) + be16(y)).toByteArray()

    /** ClientCutText `[6, 0, 0, 0, length, latin-1 bytes]`. */
    fun cutText(latin1: ByteArray): ByteArray = (listOf<Byte>(6, 0, 0, 0) + be32(latin1.size)).toByteArray() + latin1

    private fun be16(v: Int): List<Byte> { val c = v.coerceIn(0, 65535); return listOf((c shr 8).toByte(), (c and 0xFF).toByte()) }
    private fun be32(v: Int): List<Byte> = listOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
}

/** A decoded picture: one opaque ARGB int per pixel. */
class RfbImage(val width: Int, val height: Int, val pixels: IntArray)

/** Decodes a Tight JPEG rect. Null when the bytes are not a JPEG that decodes, or its size is over [maxW] × [maxH]. */
fun interface RfbJpeg {
    fun decode(data: ByteArray, maxW: Int, maxH: Int): RfbImage?
}

/** Tight's four zlib streams. They live as long as the connection: a rect continues the stream an earlier one left. */
class TightStreams {
    private val streams = arrayOfNulls<Inflater>(4)

    fun reset(index: Int) { streams[index]?.end(); streams[index] = null }

    fun close() { for (i in 0 until 4) reset(i) }

    /** Inflates [length] bytes at [offset] of [input] on stream [index] into exactly [count] bytes. */
    fun inflate(index: Int, input: ByteArray, offset: Int, length: Int, count: Int): ByteArray {
        val stream = streams[index] ?: Inflater().also { streams[index] = it }
        val out = ByteArray(count)
        try {
            stream.setInput(input, offset, length)
            var got = 0
            var idle = 0
            while (got < count) {
                val n = stream.inflate(out, got, count - got)
                if (n == 0) {
                    if (stream.needsInput() || stream.needsDictionary() || stream.finished() || ++idle > 8) throw RfbException("zlib")
                } else idle = 0
                got += n
            }
            // The sync marker after the last byte may still be unread: take it in, so the next rect starts clean.
            val scratch = ByteArray(16)
            var rounds = 0
            while (stream.remaining > 0 && !stream.finished() && rounds < 4) {
                rounds++
                if (stream.inflate(scratch) != 0) throw RfbException("zlib") // more pixels than the rect holds
            }
            if (stream.remaining > 0) throw RfbException("zlib")
        } catch (e: DataFormatException) {
            throw RfbException("zlib")
        }
        return out
    }
}

/** Tight's palette and gradient filters (upstream `TightFilter`). */
object TightFilter {
    /** The palette filter's index data → RGB triples. Null when an index points past the palette. */
    fun palette(data: ByteArray, palette: ByteArray, w: Int, h: Int): ByteArray? {
        val colours = palette.size / 3
        val out = ByteArray(w * h * 3)
        if (colours == 2) {
            val rowBytes = (w + 7) / 8
            if (data.size < rowBytes * h) return null
            for (row in 0 until h) for (col in 0 until w) {
                val index = ((data[row * rowBytes + col / 8].toInt() and 0xFF) shr (7 - col % 8)) and 1
                val at = (row * w + col) * 3
                System.arraycopy(palette, index * 3, out, at, 3)
            }
        } else {
            if (data.size < w * h) return null
            for (i in 0 until w * h) {
                val index = data[i].toInt() and 0xFF
                if (index >= colours) return null
                System.arraycopy(palette, index * 3, out, i * 3, 3)
            }
        }
        return out
    }

    /** The gradient filter: each component is stored as its difference from left + up − up-left (clamped). */
    fun gradient(data: ByteArray, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h * 3)
        for (row in 0 until h) for (col in 0 until w) {
            val at = (row * w + col) * 3
            for (c in 0 until 3) {
                val left = if (col > 0) out[at - 3 + c].toInt() and 0xFF else 0
                val up = if (row > 0) out[at - w * 3 + c].toInt() and 0xFF else 0
                val corner = if (row > 0 && col > 0) out[at - w * 3 - 3 + c].toInt() and 0xFF else 0
                val predicted = (left + up - corner).coerceIn(0, 255)
                out[at + c] = (((data[at + c].toInt() and 0xFF) + predicted) and 0xFF).toByte()
            }
        }
        return out
    }
}

/** One connection's parser. Owned by the stream's reader (not thread-safe). [close] it when the stream ends. */
class RfbParser(private val jpeg: RfbJpeg = AndroidRfbJpeg) {
    class Output {
        /** Bytes to send now (handshake replies, then SetPixelFormat, SetEncodings and the first request). */
        val send = ArrayList<ByteArray>()
        /** ServerInit arrived: the desktop's size and name. */
        var ready = false
        /** FramebufferUpdates completed in this feed. */
        var updates = 0
        var rects = 0
        /** The desktop changed size: the next request must ask for the whole picture. */
        var resized = false
    }

    var framebuffer: RfbFramebuffer? = null
        private set
    var name = ""
        private set

    private sealed class Phase {
        data object Version : Phase()
        data object SecurityTypes : Phase()
        data object SecurityResult : Phase()
        data object LegacySecurity : Phase()
        data object FailReason : Phase()
        data object ServerInit : Phase()
        data object Message : Phase()
        data object Rect : Phase()
        data class RawRows(val x: Int, val y: Int, val w: Int, val h: Int, val row: Int) : Phase()
        data class Skip(val left: Int) : Phase()
    }

    private var phase: Phase = Phase.Version
    private var bytes = ByteArray(0)
    private var size = 0
    private var head = 0
    private var minor = 8
    private var rectsLeft = 0
    private var jpegRun = 0
    private val streams = TightStreams()

    /** JPEG rects that did not decode (three in a row end the stream). */
    var failedJPEGs = 0
        private set

    /** Lets go of the zlib streams. */
    fun close() = streams.close()

    private val available get() = size - head
    private fun u8(o: Int) = bytes[head + o].toInt() and 0xFF
    private fun u16(o: Int) = (u8(o) shl 8) or u8(o + 1)
    private fun u32(o: Int): Long = (u8(o).toLong() shl 24) or (u8(o + 1).toLong() shl 16) or (u8(o + 2).toLong() shl 8) or u8(o + 3).toLong()

    /** Takes more server bytes. Throws [RfbException] on bad data; after a throw the parser must not be fed again. */
    fun feed(data: ByteArray): Output {
        append(data)
        val out = Output()
        while (step(out)) Unit
        if (head > 0) {
            System.arraycopy(bytes, head, bytes, 0, size - head)
            size -= head
            head = 0
        }
        if (size > MAX_BUFFER) throw RfbException("overflow")
        return out
    }

    private fun append(data: ByteArray) {
        if (size + data.size > bytes.size) bytes = bytes.copyOf(maxOf(size + data.size, bytes.size * 2, 4096))
        System.arraycopy(data, 0, bytes, size, data.size)
        size += data.size
    }

    /** One unit of progress. False: more bytes are needed. */
    private fun step(out: Output): Boolean {
        when (val p = phase) {
            Phase.Version -> {
                if (available < 12) return false
                val line = String(bytes, head, 12, Charsets.US_ASCII)
                val major = line.substring(4, 7).toIntOrNull()
                val minorValue = line.substring(8, 11).toIntOrNull()
                if (!line.startsWith("RFB ") || !line.endsWith("\n") || major == null || minorValue == null || !(major == 3 && minorValue >= 3 || major > 3)) {
                    throw RfbException("bad-version")
                }
                head += 12
                minor = if (major > 3 || minorValue >= 8) 8 else if (minorValue == 7) 7 else 3
                out.send += "RFB 003.00$minor\n".toByteArray(Charsets.US_ASCII)
                phase = if (minor == 3) Phase.LegacySecurity else Phase.SecurityTypes
            }
            Phase.SecurityTypes -> {
                if (available < 1) return false
                val count = u8(0)
                if (count == 0) { head += 1; phase = Phase.FailReason; return true }
                if (available < 1 + count) return false
                val offered = (1..count).map { u8(it) }
                head += 1 + count
                if (1 !in offered) throw RfbException("no-security")
                out.send += byteArrayOf(1)
                if (minor == 8) phase = Phase.SecurityResult else clientInit(out)
            }
            Phase.LegacySecurity -> {
                if (available < 4) return false
                val kind = u32(0)
                head += 4
                if (kind == 0L) { phase = Phase.FailReason; return true }
                if (kind != 1L) throw RfbException("no-security")
                clientInit(out)
            }
            Phase.SecurityResult -> {
                if (available < 4) return false
                val result = u32(0)
                head += 4
                if (result != 0L) { phase = Phase.FailReason; return true }
                clientInit(out)
            }
            Phase.FailReason -> {
                if (available < 4) return false
                val length = u32(0)
                if (length > 4096) throw RfbException("security-failed")
                if (available < 4 + length) return false
                val reason = String(bytes, head + 4, length.toInt(), Charsets.UTF_8)
                head += 4 + length.toInt()
                throw RfbException("security-failed: $reason")
            }
            Phase.ServerInit -> {
                if (available < 24) return false
                val width = u16(0)
                val height = u16(2)
                val length = u32(20)
                if (length > 4096) throw RfbException("too-long")
                if (available < 24 + length) return false
                name = String(bytes, head + 24, length.toInt(), Charsets.UTF_8)
                head += 24 + length.toInt()
                framebuffer = RfbFramebuffer.create(width, height) ?: throw RfbException("bad-size")
                out.ready = true
                out.send += RfbMessage.setPixelFormat()
                out.send += RfbMessage.setEncodings()
                out.send += RfbMessage.updateRequest(false, width, height)
                phase = Phase.Message
            }
            Phase.Message -> {
                if (available < 1) return false
                when (u8(0)) {
                    0 -> {
                        if (available < 4) return false
                        rectsLeft = u16(2)
                        head += 4
                        if (rectsLeft == 0) out.updates++ else phase = Phase.Rect
                    }
                    1 -> { // SetColourMapEntries: skipped
                        if (available < 6) return false
                        val count = u16(4)
                        head += 6
                        phase = Phase.Skip(count * 6)
                    }
                    2 -> head += 1 // Bell
                    3 -> { // ServerCutText: skipped (the phone never reads the remote clipboard)
                        if (available < 8) return false
                        val length = u32(4)
                        if (length > MAX_SKIP) throw RfbException("too-long")
                        head += 8
                        phase = Phase.Skip(length.toInt())
                    }
                    else -> throw RfbException("unknown-message")
                }
            }
            is Phase.Skip -> {
                if (p.left == 0) { phase = Phase.Message; return true }
                if (available <= 0) return false
                val taken = minOf(p.left, available)
                head += taken
                phase = if (taken == p.left) Phase.Message else Phase.Skip(p.left - taken)
            }
            Phase.Rect -> return rect(out)
            is Phase.RawRows -> {
                val rowBytes = p.w * 4
                if (rowBytes == 0 || p.row >= p.h) { endRect(out); return true }
                val rows = minOf(p.h - p.row, available / rowBytes)
                val buffer = framebuffer
                if (rows <= 0 || buffer == null) return false
                buffer.writeRaw(p.x, p.y + p.row, p.w, rows, bytes, head)
                head += rows * rowBytes
                if (p.row + rows >= p.h) endRect(out) else phase = p.copy(row = p.row + rows)
            }
        }
        return true
    }

    private fun clientInit(out: Output) {
        out.send += byteArrayOf(1) // shared, as noVNC asks
        phase = Phase.ServerInit
    }

    private fun endRect(out: Output) {
        out.rects++
        rectsLeft--
        if (rectsLeft <= 0) endUpdate(out) else phase = Phase.Rect
    }

    private fun endUpdate(out: Output) {
        rectsLeft = 0
        out.updates++
        phase = Phase.Message
    }

    private fun rect(out: Output): Boolean {
        val buffer = framebuffer
        if (available < 12 || buffer == null) return false
        val x = u16(0); val y = u16(2); val w = u16(4); val h = u16(6)
        val encoding = u32(8).toInt()
        when (encoding) {
            -224 -> { // LastRect
                head += 12
                out.rects++
                endUpdate(out)
                return true
            }
            -223, -308 -> { // DesktopSize / ExtendedDesktopSize
                var extra = 0
                if (encoding == -308) {
                    if (available < 16) return false
                    extra = 4 + 16 * u8(12)
                    if (available < 12 + extra) return false
                }
                head += 12 + extra
                // An ExtendedDesktopSize that answers a request of ours with an error (y != 0) changes nothing.
                if (!(encoding == -308 && y != 0) && (w != buffer.width || h != buffer.height)) {
                    framebuffer = RfbFramebuffer.create(w, h) ?: throw RfbException("bad-size")
                    out.resized = true
                }
                endRect(out)
                return true
            }
        }
        if (!buffer.contains(x, y, w, h)) throw RfbException("rect-outside")
        when (encoding) {
            0 -> {
                head += 12
                phase = Phase.RawRows(x, y, w, h, 0)
            }
            1 -> {
                if (available < 16) return false
                val fromX = u16(12); val fromY = u16(14)
                if (!buffer.contains(fromX, fromY, w, h)) throw RfbException("rect-outside")
                head += 16
                buffer.copyRect(x, y, w, h, fromX, fromY)
                endRect(out)
            }
            7 -> return tight(out, buffer, x, y, w, h)
            else -> throw RfbException("unknown-encoding")
        }
        return true
    }

    /** Tight's 1–3 byte length at [offset]: (value, bytes used), null when it has not all arrived. */
    private fun compact(offset: Int): Pair<Int, Int>? {
        if (available <= offset) return null
        var value = u8(offset) and 0x7F
        if (u8(offset) and 0x80 == 0) return value to 1
        if (available <= offset + 1) return null
        value = value or ((u8(offset + 1) and 0x7F) shl 7)
        if (u8(offset + 1) and 0x80 == 0) return value to 2
        if (available <= offset + 2) return null
        return (value or (u8(offset + 2) shl 14)) to 3
    }

    private fun tight(out: Output, buffer: RfbFramebuffer, x: Int, y: Int, w: Int, h: Int): Boolean {
        if (available < 13) return false
        val control = u8(12)
        val kind = control shr 4
        var at = 13
        if (kind == 8) { // Fill
            if (available < at + 3) return false
            resetStreams(control)
            buffer.fill(x, y, w, h, u8(at), u8(at + 1), u8(at + 2))
            head += at + 3
            endRect(out)
            return true
        }
        if (kind == 9) { // JPEG
            val (length, used) = compact(at) ?: return false
            if (length > MAX_TIGHT) throw RfbException("too-long")
            at += used
            if (available < at + length) return false
            resetStreams(control)
            val image = if (w > 0 && h > 0) jpegImage(bytes.copyOfRange(head + at, head + at + length), buffer) else null
            head += at + length
            if (image != null) { buffer.draw(image, x, y, w, h); jpegRun = 0 } else {
                jpegRun++
                failedJPEGs++
                if (jpegRun >= 3) throw RfbException("bad-jpegs")
            }
            endRect(out)
            return true
        }
        if (kind >= 8) throw RfbException("bad-filter")
        // Basic: the stream in bits 4–5, bit 6 an explicit filter byte.
        val stream = kind and 3
        var filter = 0
        var palette = ByteArray(0)
        if (kind and 4 != 0) {
            if (available < at + 1) return false
            filter = u8(at)
            at += 1
        }
        var size = w * h * 3
        when (filter) {
            0, 2 -> Unit
            1 -> {
                if (available < at + 1) return false
                val colours = u8(at) + 1
                if (colours < 2) throw RfbException("bad-filter")
                if (available < at + 1 + colours * 3) return false
                palette = bytes.copyOfRange(head + at + 1, head + at + 1 + colours * 3)
                at += 1 + colours * 3
                size = if (colours == 2) (w + 7) / 8 * h else w * h
            }
            else -> throw RfbException("bad-filter")
        }
        val data: ByteArray
        if (size < 12) {
            if (available < at + size) return false
            resetStreams(control)
            data = bytes.copyOfRange(head + at, head + at + size)
            at += size
        } else {
            val (length, used) = compact(at) ?: return false
            if (length > MAX_TIGHT) throw RfbException("too-long")
            at += used
            if (available < at + length) return false
            resetStreams(control)
            data = streams.inflate(stream, bytes, head + at, length, size)
            at += length
        }
        head += at
        val rgb = when (filter) {
            1 -> TightFilter.palette(data, palette, w, h) ?: throw RfbException("bad-filter")
            2 -> TightFilter.gradient(data, w, h)
            else -> data
        }
        if (w > 0 && h > 0) buffer.writeRGB(x, y, w, h, rgb)
        endRect(out)
        return true
    }

    /** The JPEG's picture, or null for bytes that are not one (SOI first) or that don't decode. */
    private fun jpegImage(data: ByteArray, buffer: RfbFramebuffer): RfbImage? {
        if (data.size <= 3 || data[0] != 0xFF.toByte() || data[1] != 0xD8.toByte()) return null
        val image = try { jpeg.decode(data, buffer.width, buffer.height) } catch (e: Exception) { null } ?: return null
        if (!RfbFramebuffer.allowed(image.width, image.height) || image.width > buffer.width || image.height > buffer.height) return null
        if (image.pixels.size < image.width * image.height) return null
        return image
    }

    /** The control byte's low four bits reset zlib streams 0–3 (applied once the whole rect has arrived). */
    private fun resetStreams(control: Int) {
        for (index in 0 until 4) if (control and (1 shl index) != 0) streams.reset(index)
    }

    companion object {
        const val MAX_BUFFER = 16 * 1024 * 1024
        const val MAX_TIGHT = 4 * 1024 * 1024
        const val MAX_SKIP = 16L * 1024 * 1024
    }
}

/** The platform's JPEG decoder: the size is read first, so a JPEG bigger than the screen is never decoded. */
object AndroidRfbJpeg : RfbJpeg {
    override fun decode(data: ByteArray, maxW: Int, maxH: Int): RfbImage? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > maxW || bounds.outHeight > maxH) return null
        val bitmap = android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
        return try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            RfbImage(bitmap.width, bitmap.height, pixels)
        } finally { bitmap.recycle() }
    }
}
