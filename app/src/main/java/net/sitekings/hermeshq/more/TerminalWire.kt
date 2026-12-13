package net.sitekings.hermeshq.more

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str
import java.security.SecureRandom

/**
 * More › Terminal's wire (docs/spec/terminal.md; hermes-hq-push 0.9.25 `terminal.py`): the socket's address, its text
 * frames, what each close means, and the redial backoff. Pure rules; the socket lives in the screen.
 */
object TerminalWire {
    const val PATH = "/api/plugins/hermes-hq-push/terminal"
    const val STATUS = "/api/plugins/hermes-hq-push/status"
    const val FIRST_OPEN_DIALS = 8

    /** A new session id: 32 lower-case hex characters. */
    fun newSession(random: SecureRandom = SecureRandom()): String = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
    fun isSession(id: String?) = id != null && Regex("^[0-9a-f]{32}$").matches(id)

    fun query(session: String, cols: Int, rows: Int, since: Long?): List<Pair<String, String>> = buildList {
        add("session" to session); add("cols" to cols.coerceIn(2, 500).toString()); add("rows" to rows.coerceIn(2, 300).toString())
        if (since != null && since > 0) add("since" to since.toString())
    }

    /** "https://gw/x?…" → "wss://gw/x?…". */
    fun socketUrl(httpUrl: String): String = when {
        httpUrl.startsWith("https://") -> "wss://" + httpUrl.removePrefix("https://")
        httpUrl.startsWith("http://") -> "ws://" + httpUrl.removePrefix("http://")
        else -> httpUrl
    }

    fun resize(cols: Int, rows: Int): String = buildJsonObject { put("type", "resize"); put("cols", cols); put("rows", rows) }.toString()
    val end: String = buildJsonObject { put("type", "end") }.toString()
    val ping: String = buildJsonObject { put("type", "ping") }.toString()

    sealed class Frame {
        data class Ready(val offset: Long, val shell: String?, val resumed: Boolean) : Frame()
        data class Exit(val code: Int?) : Frame()
        data object Ping : Frame()
        data object Other : Frame()
    }

    fun parse(text: String): Frame {
        val o = runCatching { Json.parseToJsonElement(text) }.getOrNull().asObj() ?: return Frame.Other
        return when (o.str("type")) {
            "ready" -> Frame.Ready(o["offset"].doubleValue()?.toLong() ?: 0L, o.str("shell"), o.bool("resumed") ?: false)
            "exit" -> Frame.Exit(o["code"].doubleValue()?.toInt())
            "ping" -> Frame.Ping
            else -> Frame.Other
        }
    }

    /** How a socket ended (spec "Closes"). */
    enum class Ending { ENDED, REPLACED, OFF, UNSUPPORTED, FULL, REFUSED, BLOCKED, RETRY }

    fun ending(code: Int?, httpStatus: Int? = null): Ending = when {
        httpStatus == 404 -> Ending.BLOCKED
        code == 1000 -> Ending.ENDED
        code == 4409 -> Ending.REPLACED
        code == 4403 -> Ending.OFF
        code == 4501 -> Ending.UNSUPPORTED
        code == 4429 -> Ending.FULL
        code == 4400 || code == 4500 -> Ending.REFUSED
        else -> Ending.RETRY
    }

    /** The log line for an ending: the code and its meaning, never the reason text. */
    fun logLine(code: Int?, httpStatus: Int?): String =
        "socket ended: " + (if (httpStatus != null) "HTTP $httpStatus" else "close ${code ?: "none"}") + " → " + ending(code, httpStatus).name.lowercase()

    /** Redial waits: 0.5 s doubling to 8 s. */
    fun backoffMs(attempt: Int): Long = (500L shl attempt.coerceIn(0, 4)).coerceAtMost(8_000L)

    /** What the add-on's status says about the terminal. */
    enum class Support { READY, OFF, UNSUPPORTED, UPDATE_ADDON }

    fun support(status: JsonObject?): Support {
        if (status == null || !status.containsKey("terminal")) return Support.UPDATE_ADDON
        if (status.bool("terminalOff") == true) return Support.OFF
        return if (status.bool("terminal") == true) Support.READY else Support.UNSUPPORTED
    }

    data class Words(val title: String, val body: String)

    fun words(e: Ending, exitCode: Int?, endedHere: Boolean): Words = when (e) {
        Ending.ENDED -> Words("Shell Ended", if (endedHere) "You ended this shell." else exitCode?.let { "The shell exited with code $it." } ?: "The shell exited.")
        Ending.REPLACED -> Words("Open in Another Window", "This shell was opened on another screen.")
        Ending.OFF -> Words("Turned Off on ${MoreWire.hostPhrase.replaceFirstChar { it.uppercase() }}", "The terminal is turned off in the Hermes HQ add-on’s settings.")
        Ending.UNSUPPORTED -> Words("No Terminal Here", "This computer can’t open a shell for HQ. On Windows, run “hermes pm repair” to install what the terminal needs.")
        Ending.FULL -> Words("Too Many Shells Open", "8 shells are open on this computer. End one on another device, then try again.")
        Ending.REFUSED -> Words("Couldn’t Open a Shell", "${MoreWire.hostPhrase.replaceFirstChar { it.uppercase() }} refused to open a shell.")
        Ending.BLOCKED -> Words("Terminal Blocked on the Way", "A relay between this phone and Hermes doesn’t pass the terminal. Run the connect command again on the Hermes computer.")
        Ending.RETRY -> Words("Can’t Reach the Shell", "The connection to the shell keeps dropping.")
    }
}

/**
 * A small VT screen: enough of ECMA-48 for a shell prompt and line editing (CR, LF, BS, TAB, cursor moves, erase in
 * line/display, scroll). Colours and modes are read and dropped; OSC and DCS strings are skipped whole. Lines that
 * scroll off the top go to a bounded scrollback.
 */
class TerminalBuffer(cols: Int, rows: Int, private val scrollbackLimit: Int = 2000) {
    var cols = cols.coerceAtLeast(2); private set
    var rows = rows.coerceAtLeast(2); private set
    private var grid = Array(this.rows) { CharArray(this.cols) { ' ' } }
    val scrollback = ArrayDeque<String>()
    var cursorRow = 0; private set
    var cursorCol = 0; private set
    private var state = 0 // 0 text, 1 ESC, 2 CSI, 3 OSC/DCS string, 4 ESC inside a string, 5 charset select
    private val params = StringBuilder()
    /** The string of an OSC being read (null for DCS and the like, which are skipped). */
    private var osc: StringBuilder? = null
    /** What the program in it called the window (OSC 0 or 2), as a tab's name shows. */
    var title = ""; private set
    private var pendingWrap = false
    private val utf8 = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE)
    private val carry = java.io.ByteArrayOutputStream()

    fun write(bytes: ByteArray) {
        carry.write(bytes)
        val all = carry.toByteArray()
        // Keep an incomplete UTF-8 sequence at the end for the next frame.
        var cut = all.size
        var back = 0
        while (back < 3 && cut - back - 1 >= 0) {
            val b = all[cut - back - 1].toInt() and 0xFF
            if (b and 0xC0 == 0x80) { back++; continue }
            val need = when { b >= 0xF0 -> 4; b >= 0xE0 -> 3; b >= 0xC0 -> 2; else -> 1 }
            if (need > back + 1) cut -= back + 1
            break
        }
        carry.reset()
        if (cut < all.size) carry.write(all, cut, all.size - cut)
        write(utf8.decode(java.nio.ByteBuffer.wrap(all, 0, cut)).toString())
    }

    fun write(text: String) { for (ch in text) feed(ch) }

    fun clear() { grid = Array(rows) { CharArray(cols) { ' ' } }; scrollback.clear(); cursorRow = 0; cursorCol = 0; state = 0; pendingWrap = false; carry.reset() }

    fun resize(newCols: Int, newRows: Int) {
        val c = newCols.coerceAtLeast(2); val r = newRows.coerceAtLeast(2)
        if (c == cols && r == rows) return
        val lines = visibleLines()
        // Rows that don't fit go to scrollback from the top, keeping the cursor's row on screen.
        val drop = maxOf(0, cursorRow + 1 - r)
        lines.take(drop).forEach(::pushScrollback)
        val kept = lines.drop(drop)
        grid = Array(r) { i -> CharArray(c) { j -> kept.getOrNull(i)?.getOrNull(j) ?: ' ' } }
        cols = c; rows = r
        cursorRow = (cursorRow - drop).coerceIn(0, r - 1); cursorCol = cursorCol.coerceIn(0, c - 1); pendingWrap = false
    }

    fun visibleLines(): List<String> = grid.map { String(it).trimEnd() }

    /** Screen and scrollback as plain text, trailing blank rows dropped (Copy All). */
    fun allText(): String = (scrollback + visibleLines()).joinToString("\n").trimEnd()

    private fun pushScrollback(line: String) {
        scrollback.addLast(line)
        while (scrollback.size > scrollbackLimit) scrollback.removeFirst()
    }

    private fun scrollUp() {
        pushScrollback(String(grid[0]).trimEnd())
        for (i in 0 until rows - 1) grid[i] = grid[i + 1]
        grid[rows - 1] = CharArray(cols) { ' ' }
    }

    private fun lineFeed() { if (cursorRow == rows - 1) scrollUp() else cursorRow++ }

    private fun feed(ch: Char) {
        when (state) {
            1 -> { escape(ch); return }
            2 -> { csi(ch); return }
            3 -> { if (ch == '\u0007') endString() else if (ch == '\u001B') state = 4 else osc?.let { if (it.length < 512) it.append(ch) }; return }
            4 -> { if (ch == '\\') endString() else state = 3; return }
            5 -> { state = 0; return }
        }
        when (ch) {
            '\u001B' -> state = 1
            '\r' -> { cursorCol = 0; pendingWrap = false }
            '\n', '\u000B', '\u000C' -> { lineFeed(); pendingWrap = false }
            '\b' -> { if (cursorCol > 0) cursorCol--; pendingWrap = false }
            '\t' -> { cursorCol = minOf(cols - 1, (cursorCol / 8 + 1) * 8); pendingWrap = false }
            '\u0007', '\u0000', '\u000E', '\u000F' -> Unit
            else -> if (ch >= ' ') put(ch)
        }
    }

    private fun endString() {
        state = 0
        val text = osc?.toString() ?: return
        osc = null
        val code = text.substringBefore(';', "")
        if (code == "0" || code == "2") title = text.substringAfter(';').filter { it >= ' ' }.take(120)
    }

    private fun put(ch: Char) {
        if (pendingWrap) { cursorCol = 0; lineFeed(); pendingWrap = false }
        grid[cursorRow][cursorCol] = ch
        if (cursorCol == cols - 1) pendingWrap = true else cursorCol++
    }

    private fun escape(ch: Char) {
        state = 0
        when (ch) {
            '[' -> { params.setLength(0); state = 2 }
            ']' -> { osc = StringBuilder(); state = 3 }
            'P', '_', '^', 'X' -> { osc = null; state = 3 }
            '(', ')', '*', '+', '#' -> state = 5
            'D' -> lineFeed()
            'E' -> { cursorCol = 0; lineFeed() }
            'M' -> if (cursorRow > 0) cursorRow-- else { for (i in rows - 1 downTo 1) grid[i] = grid[i - 1]; grid[0] = CharArray(cols) { ' ' } }
            'c' -> clear()
        }
    }

    private fun csi(ch: Char) {
        if (ch in '0'..'9' || ch == ';' || ch == '?' || ch == '>' || ch == '=' || ch == ':' || ch == ' ' || ch == '!' || ch == '"' || ch == '$' || ch == '\'') {
            if (params.length < 64) params.append(ch); return
        }
        state = 0
        val private = params.startsWith("?") || params.startsWith(">") || params.startsWith("=")
        val ps = params.toString().trimStart('?', '>', '=').split(';').map { it.filter(Char::isDigit).toIntOrNull() }
        fun n(i: Int, d: Int = 1) = ps.getOrNull(i)?.takeIf { it > 0 } ?: d
        pendingWrap = false
        if (private) return
        when (ch) {
            'A' -> cursorRow = maxOf(0, cursorRow - n(0))
            'B', 'e' -> cursorRow = minOf(rows - 1, cursorRow + n(0))
            'C', 'a' -> cursorCol = minOf(cols - 1, cursorCol + n(0))
            'D' -> cursorCol = maxOf(0, cursorCol - n(0))
            'E' -> { cursorRow = minOf(rows - 1, cursorRow + n(0)); cursorCol = 0 }
            'F' -> { cursorRow = maxOf(0, cursorRow - n(0)); cursorCol = 0 }
            'G', '`' -> cursorCol = (n(0) - 1).coerceIn(0, cols - 1)
            'd' -> cursorRow = (n(0) - 1).coerceIn(0, rows - 1)
            'H', 'f' -> { cursorRow = (n(0) - 1).coerceIn(0, rows - 1); cursorCol = (n(1) - 1).coerceIn(0, cols - 1) }
            'J' -> when (ps.getOrNull(0) ?: 0) {
                0 -> { eraseLine(cursorRow, cursorCol, cols); for (r in cursorRow + 1 until rows) eraseLine(r, 0, cols) }
                1 -> { for (r in 0 until cursorRow) eraseLine(r, 0, cols); eraseLine(cursorRow, 0, cursorCol + 1) }
                2 -> for (r in 0 until rows) eraseLine(r, 0, cols)
                3 -> scrollback.clear()
            }
            'K' -> when (ps.getOrNull(0) ?: 0) {
                0 -> eraseLine(cursorRow, cursorCol, cols)
                1 -> eraseLine(cursorRow, 0, cursorCol + 1)
                2 -> eraseLine(cursorRow, 0, cols)
            }
            'X' -> eraseLine(cursorRow, cursorCol, minOf(cols, cursorCol + n(0)))
            'P' -> { val k = minOf(n(0), cols - cursorCol); val row = grid[cursorRow]
                for (i in cursorCol until cols) row[i] = if (i + k < cols) row[i + k] else ' ' }
            '@' -> { val k = minOf(n(0), cols - cursorCol); val row = grid[cursorRow]
                for (i in cols - 1 downTo cursorCol) row[i] = if (i - k >= cursorCol) row[i - k] else ' ' }
            'S' -> repeat(n(0)) { scrollUp() }
        }
    }

    private fun eraseLine(row: Int, from: Int, to: Int) { for (i in from.coerceAtLeast(0) until to.coerceAtMost(cols)) grid[row][i] = ' ' }
}
