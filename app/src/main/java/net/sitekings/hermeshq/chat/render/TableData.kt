package net.sitekings.hermeshq.chat.render

import java.text.Collator
import java.util.Locale
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.ceil

/**
 * What the table card and the Table page work out from a table's words (upstream `HermesKit/Chat/Transcript/TableData`):
 * which columns hold numbers (they read right-aligned), the order a tapped column sorts in, column widths fitted to a
 * screen, the CSV and Markdown copies, and the words above a table that name it.
 */
object TableData {
    /** An optional sign and currency, the digits, then an optional unit; group 5 is whatever follows. */
    private val leading = Regex("""^\s*([+\-−]?)\s*[$€£¥]?\s*([+\-−]?)(\d[\d,]*(?:\.\d+)?|\.\d+)\s?(GB|MB|KB|TB|bn|pts?|pp|ms|%|x|×|k|K|M|B|s|h)?(.*)$""")

    /** Cells that stand for "no value" and don't stop a column of numbers being one. */
    private val blanks = setOf("", "-", "–", "—", "n/a", "N/A", "NA", "?")

    /** A bracketed note after a number: "14.3% (9 booked)". */
    private val note = Regex("""^\s*\([^()]*\)\s*$""")

    /**
     * The number a cell starts with ("20.7%" → 20.7, "$1,234" → 1234, "−3" → -3, "1.2M" → 1,200,000,
     * "14.3% (9 booked)" → 14.3); null when it doesn't start with one.
     */
    fun number(text: String): Double? {
        val g = leading.find(text)?.groups ?: return null
        val digits = g[3]?.value ?: return null
        val value = digits.replace(",", "").toDoubleOrNull() ?: return null
        val minus = setOf("-", "−")
        val negative = (g[1]?.value ?: "") in minus || (g[2]?.value ?: "") in minus
        val rest = g[5]?.value ?: ""
        // "1.2M" scales; "3 Bedrooms" (a word goes on after the letter) does not.
        val scale = if (rest.firstOrNull()?.isLetter() == true) 1.0 else when (g[4]?.value) {
            "k", "K" -> 1_000.0
            "M" -> 1_000_000.0
            "B", "bn" -> 1_000_000_000.0
            else -> 1.0
        }
        return (if (negative) -value else value) * scale
    }

    /** A cell that is just a number (with its sign, currency or unit, and maybe a bracketed note). */
    fun isNumber(text: String): Boolean {
        val g = leading.find(text)?.groups ?: return false
        if (g[3] == null) return false
        val rest = (g[5]?.value ?: "").trim()
        return rest.isEmpty() || note.matches(rest)
    }

    private fun cellAt(row: List<String>, c: Int) = if (c < row.size) row[c].trim() else ""

    /** Columns whose filled body cells are all numbers (and at least one is): they read right-aligned. */
    fun numericColumns(rows: List<List<String>>, columns: Int): List<Boolean> = (0 until columns).map { c ->
        var any = false
        for (row in rows) {
            val cell = cellAt(row, c)
            if (cell in blanks) continue
            if (!isNumber(cell)) return@map false
            any = true
        }
        any
    }

    private val collator: Collator = Collator.getInstance(Locale.getDefault()).apply { strength = Collator.SECONDARY }

    /** Words as Finder sorts names: runs of digits by value ("Item 2" before "Item 10"), the rest case-blind. */
    fun naturalCompare(a: String, b: String): Int {
        val split = Regex("""\d+|\D+""")
        val x = split.findAll(a).map { it.value }.toList()
        val y = split.findAll(b).map { it.value }.toList()
        for (i in 0 until min(x.size, y.size)) {
            val p = x[i]; val q = y[i]
            val r = if (p[0].isDigit() && q[0].isDigit()) {
                val pn = p.trimStart('0'); val qn = q.trimStart('0')
                if (pn.length != qn.length) pn.length.compareTo(qn.length) else pn.compareTo(qn)
            } else collator.compare(p, q)
            if (r != 0) return r
        }
        return x.size.compareTo(y.size)
    }

    /**
     * The body rows' order sorted by [column]: by value when most of its filled cells start with a number, else by
     * their words as Finder sorts names. Empty cells go last either way; equal cells keep their order.
     */
    fun order(rows: List<List<String>>, column: Int, ascending: Boolean): List<Int> {
        val cells = rows.map { cellAt(it, column) }
        val numbers = cells.map(::number)
        val filled = cells.count { it !in blanks }
        val byNumber = filled > 0 && numbers.count { it != null } * 2 >= filled
        return cells.indices.sortedWith { a, b ->
            val emptyA = cells[a] in blanks
            val emptyB = cells[b] in blanks
            if (emptyA != emptyB) return@sortedWith if (emptyB) -1 else 1
            if (emptyA) return@sortedWith a.compareTo(b)
            val na = numbers[a]; val nb = numbers[b]
            val result = if (byNumber && na != null && nb != null) {
                if (na < nb) -1 else if (na > nb) 1 else naturalCompare(cells[a], cells[b])
            } else if (byNumber && (na == null) != (nb == null)) {
                return@sortedWith if (na != null) -1 else 1   // numbers before words, both ways
            } else naturalCompare(cells[a], cells[b])
            if (result == 0) a.compareTo(b) else if (ascending) result else -result
        }
    }

    /**
     * Comma-separated rows (RFC 4180), what a spreadsheet opens as a sheet. A leading formula prefix (`=`, `+`, `@`,
     * or a non-numeric `-`) is neutralized so a cell can never run as a formula.
     */
    fun csv(rows: List<List<String>>): String = rows.joinToString("\n") { row ->
        row.joinToString(",") { raw ->
            var cell = TableText.cell(raw)
            val first = cell.firstOrNull()
            if (first != null && first in "=+-@\t\r") {
                val plainSigned = (first == '-' || first == '+') && cell.replace(",", "").toDoubleOrNull() != null
                if (!plainSigned) cell = "'$cell"
            }
            if (cell.any { it == ',' || it == '"' }) "\"" + cell.replace("\"", "\"\"") + "\"" else cell
        }
    }

    enum class Alignment { NATURAL, CENTER, RIGHT }

    /** The table back as Markdown (header, its alignment row, the body), every row as wide as the widest. */
    fun markdown(rows: List<List<String>>, alignments: List<Alignment>): String {
        val header = rows.firstOrNull() ?: return ""
        val columns = max(header.size, rows.maxOfOrNull { it.size } ?: 0)
        if (columns <= 0) return ""
        fun line(cells: List<String>) = "| " + (0 until columns).joinToString(" | ") { c ->
            TableText.cell(if (c < cells.size) cells[c] else "").replace("|", "\\|")
        } + " |"
        val rule = "|" + (0 until columns).joinToString("|") { c ->
            when (alignments.getOrElse(c) { Alignment.NATURAL }) {
                Alignment.NATURAL -> " --- "
                Alignment.CENTER -> " :---: "
                Alignment.RIGHT -> " ---: "
            }
        } + "|"
        return (listOf(line(header), rule) + rows.drop(1).map(::line)).joinToString("\n")
    }

    /**
     * The words above a table that name it: the last line of the prose before it when that line introduces it
     * ("Rep by rep (minimum 40 orders):") or is a heading, without the colon. Null otherwise, or when too long.
     */
    fun caption(before: String, lastLineIsHeading: Boolean = false): String? {
        val last = before.split('\n', '\r').lastOrNull { it.isNotEmpty() } ?: return null
        var line = last.trim()
        val introduces = line.endsWith(":")
        if (!introduces && !lastLineIsHeading) return null
        while (line.endsWith(":")) line = line.dropLast(1)
        line = line.trim()
        // A list item's marker isn't part of the name.
        val first = line.firstOrNull()
        if (first != null && first in "•◦▪–-*☐☑") line = line.drop(1).trimStart('︎').trim()
        // An ordered item's number too: "3." and its tab.
        Regex("""^\d{1,9}[.)]\s+""").find(line)?.let { line = line.substring(it.range.last + 1).trim() }
        if (line.length < 2 || line.length > 80) return null
        return line
    }

    /**
     * Whether fitting columns to [fitted] widths would break more than a quarter of the short cells (one line at their
     * column's [natural] width) onto more lines. `cells`: each body cell's one-line width, 0 when empty.
     */
    fun squeezeBreaksShortCells(cells: List<List<Float>>, natural: List<Float>, fitted: List<Float>): Boolean {
        var short = 0
        var broken = 0
        for (row in cells) {
            row.forEachIndexed { c, w ->
                if (c < natural.size && c < fitted.size && w > 0 && w <= natural[c] + 0.5f) {
                    short++
                    if (w > fitted[c] + 0.5f) broken++
                }
            }
        }
        return short > 0 && broken * 4 > short
    }

    /**
     * Column widths that fill [available]: a table narrower than it grows each column in proportion; a wider one
     * shrinks each toward its [minimum] in proportion to how much it can give, and stays at the minimums when even
     * those don't fit (it scrolls). Whole points; the last column takes the rest.
     */
    fun fit(natural: List<Float>, minimum: List<Float>, available: Float): List<Float> {
        if (natural.isEmpty() || available <= 0) return natural
        val total = natural.sum()
        var out: List<Float>
        if (total <= available) {
            if (total <= 0) return natural
            out = natural.map { it + (available - total) * it / total }
        } else {
            val floors = natural.zip(minimum).map { (n, m) -> min(n, m) }
            val floor = floors.sum()
            if (floor >= available) return floors.map { ceil(it) }
            val slack = natural.zip(floors).map { (n, f) -> n - f }
            val slackTotal = slack.sum()
            out = floors.zip(slack).map { (f, s) -> f + s * (available - floor) / slackTotal }
        }
        val rounded = out.map { floor(it) }.toMutableList()
        rounded[rounded.size - 1] += floor(max(0f, available - rounded.sum()))
        return rounded
    }
}

/** A table as text for a spreadsheet: tabs and line breaks inside cells become spaces; rows stay tab-separated. */
object TableText {
    private val breaks = Regex("[\t\r\n]+")

    fun cell(text: String): String = breaks.replace(text, " ").trim()

    fun text(rows: List<List<String>>): String = rows.joinToString("\n") { r -> r.joinToString("\t") { cell(it) } }

    /** Shown when the table has nothing to copy. */
    const val FAILURE = "Couldn’t copy. Select the table text and try again."

    fun copyable(rows: List<List<String>>): String? = text(rows).takeIf { it.isNotBlank() }
}
