package net.sitekings.hermeshq.actions

import net.sitekings.hermeshq.chat.HistoryFold
import net.sitekings.hermeshq.chat.HistoryPage
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * A chat and its messages as text (upstream `HermesKit/Chat/TranscriptText.swift`, spec 1x §4.4, §9.2): the transcript
 * for Share, Copy's Markdown, Share and Select Text's readable text, the hold menu's title, and the whole-chat read.
 */
object TranscriptText {
    const val PAGE_LIMIT = 500
    /** The web stops when the JSON passes this many characters (`getAllSessionMessages`). */
    const val CHARACTER_CAP = 32_000_000
    const val TOO_LONG = "This chat is too long to share from this phone."

    /** The message's text blocks: consecutive text parts run together, a tool call ends a block, reasoning skipped. */
    fun blocks(m: ChatMessage): String {
        val out = ArrayList<String>()
        var current: StringBuilder? = null
        for (p in m.parts) when (p) {
            is Part.Text -> (current ?: StringBuilder().also { current = it }).append(p.text)
            is Part.Reasoning -> Unit
            is Part.Tool -> current?.let { out.add(it.toString()); current = null }
        }
        current?.let { out.add(it.toString()) }
        return out.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
    }

    /** The title, a blank line, then "You:" / "<Bot>:" over each message; notices and tool rows left out. */
    fun text(title: String?, botName: String, messages: List<ChatMessage>): String {
        val lines = ArrayList<String>()
        title?.trim()?.takeIf { it.isNotEmpty() }?.let { lines += listOf(it, "") }
        val bot = botName.trim().ifEmpty { "Hermes" }
        for (m in messages) {
            if (m.systemNotice || (m.role != ChatMessage.Role.USER && m.role != ChatMessage.Role.ASSISTANT)) continue
            val body = blocks(m).replace(Regex("\n{3,}"), "\n\n").trim()
            if (body.isEmpty()) continue
            lines += listOf(if (m.role == ChatMessage.Role.USER) "You:" else "$bot:", body, "")
        }
        return lines.joinToString("\n").trim() + "\n"
    }

    /** What Copy puts on the clipboard: the text parts joined by a line break, as Markdown. */
    fun messageText(m: ChatMessage): String = m.parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text }

    private val fence = Regex("^\\s*(```|~~~)")
    private val listMarker = Regex("^(\\s*)[-*+]\\s+(\\[[ xX]\\]\\s+)?")
    private val heading = Regex("^\\s*#{1,6}\\s+")
    private val quote = Regex("^\\s*>\\s?")
    private val image = Regex("!\\[([^\\]]*)\\]\\([^)]*\\)")
    private val link = Regex("\\[([^\\]]+)\\]\\(([^)\\s]+)[^)]*\\)")
    private val strong = Regex("(\\*\\*|__)(?=\\S)(.+?)(?<=\\S)\\1")
    private val starEm = Regex("(?<![\\w*])\\*(?=\\S)([^*\\n]+?)(?<=\\S)\\*(?![\\w*])")
    private val underscoreEm = Regex("(?<![\\w])_(?=\\S)([^_\\n]+?)(?<=\\S)_(?![\\w])")
    private val strike = Regex("~~(?=\\S)(.+?)(?<=\\S)~~")
    private val inlineCode = Regex("`([^`\\n]+)`")
    private val tableDelimiter = Regex("^:?-{3,}:?$")

    /**
     * A reply as it reads on screen, for Share and Select Text: no emphasis markers or backticks, "•" bullets, a
     * heading's words, a link's words then its address, a table's cells split by tabs; code keeps its text.
     */
    fun readableText(markdown: String): String {
        var fenced = false
        val out = ArrayList<String>()
        val lines = markdown.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        val (rows, delimiters) = tables(lines)
        for ((index, raw) in lines.withIndex()) {
            if (fence.containsMatchIn(raw)) { fenced = !fenced; continue }
            if (fenced) { out += raw; continue }
            if (index in delimiters) continue
            var line = rows[index]?.joinToString("\t") { it.replace("\\|", "|") } ?: raw
            line = listMarker.replace(line, "$1• ")
            line = heading.replace(line, "")
            line = quote.replace(line, "")
            line = image.replace(line, "$1")
            line = link.replace(line) { m -> val (words, url) = m.destructured; if (words == url) words else "$words ($url)" }
            line = strong.replace(line) { it.groupValues[2] }
            line = starEm.replace(line) { it.groupValues[1] }
            line = underscoreEm.replace(line) { it.groupValues[1] }
            line = strike.replace(line) { it.groupValues[1] }
            line = inlineCode.replace(line) { it.groupValues[1] }
            out += line
        }
        return out.joinToString("\n")
    }

    private data class TableRow(val depth: Int, val cells: List<String>)

    private fun unescapedPipes(row: String): List<Int> = row.indices.filter { i ->
        if (row[i] != '|') return@filter false
        var slashes = 0
        var c = i - 1
        while (c >= 0 && row[c] == '\\') { slashes++; c-- }
        slashes % 2 == 0
    }

    private fun tableRow(line: String): TableRow? {
        var row = line
        var depth = 0
        while (true) {
            val indentation = row.takeWhile { it == ' ' || it == '\t' }
            if ('\t' in indentation || indentation.length > 3) return null
            row = row.drop(indentation.length)
            if (!row.startsWith(">")) break
            depth++
            row = row.drop(1)
            if (row.startsWith(" ")) row = row.drop(1)
        }
        var chars = row.trimEnd()
        val pipes = unescapedPipes(chars)
        if (pipes.isEmpty()) return null
        val leading = pipes.first() == 0
        val trailing = pipes.last() == chars.length - 1
        if (trailing) chars = chars.dropLast(1)
        if (leading && chars.isNotEmpty()) chars = chars.drop(1)
        val cells = ArrayList<String>()
        var start = 0
        for (i in unescapedPipes(chars)) { cells += chars.substring(start, i).trim(); start = i + 1 }
        cells += chars.substring(start).trim()
        if (cells.size < 2 && !(leading && trailing && cells.size == 1)) return null
        return TableRow(depth, cells)
    }

    /** The Markdown tables among `lines`: each table line's cells by index, and the |---| rows. */
    private fun tables(lines: List<String>): Pair<Map<Int, List<String>>, Set<Int>> {
        val rows = HashMap<Int, List<String>>()
        val delimiters = HashSet<Int>()
        var index = 1
        while (index < lines.size) {
            val delimiter = tableRow(lines[index])
            val header = tableRow(lines[index - 1])
            if (delimiter == null || header == null || !delimiter.cells.all { tableDelimiter.containsMatchIn(it) } ||
                header.cells.size != delimiter.cells.size || header.depth != delimiter.depth
            ) { index++; continue }
            rows[index - 1] = header.cells
            delimiters += index
            var row = index + 1
            while (row < lines.size) {
                val body = tableRow(lines[row]) ?: break
                if (body.depth != delimiter.depth) break
                rows[row] = body.cells
                row++
            }
            index = row
        }
        return rows to delimiters
    }

    /** "9:14 AM" today, "Yesterday 9:14 PM", "Sep 26, 9:14 PM" (the year added when it isn't this year). */
    fun whenText(epochSeconds: Double?, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        epochSeconds ?: return ""
        val date = Instant.ofEpochMilli((epochSeconds * 1000).toLong()).atZone(zone)
        val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(date)
        val days = ChronoUnit.DAYS.between(date.toLocalDate(), now.atZone(zone).toLocalDate())
        if (days == 0L) return time
        if (days == 1L) return "Yesterday $time"
        val pattern = if (date.year == now.atZone(zone).year) "MMM d" else "MMM d, yyyy"
        return DateTimeFormatter.ofPattern(pattern, locale).format(date) + ", " + time
    }

    /** "<sender> · <when>"; the sender alone without a time. */
    fun menuTitle(sender: String, epochSeconds: Double?, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()) =
        listOf(sender, whenText(epochSeconds, now, zone, locale)).filter { it.isNotEmpty() }.joinToString(" · ")

    /**
     * Every stored row, oldest first: `order=oldest&limit=500&offset=n` until a page is short, has no pagination, or is
     * empty; an error past 32,000,000 characters. Folded like history.
     */
    suspend fun fetchAll(t: SessionTransport, storedId: String, profile: String): List<ChatMessage> {
        val rows = ArrayList<kotlinx.serialization.json.JsonObject>()
        var offset = 0
        var characters = 0L
        while (true) {
            val a = t.rest("GET", SessionWrite.path(storedId) + "/messages", listOf(
                "profile" to profile, "limit" to PAGE_LIMIT.toString(), "offset" to offset.toString(),
                "order" to "oldest", "include_compacted" to "true",
            ), null)
            if (!a.ok) throw SessionHttpError(a.status, a.body)
            characters += a.body.length
            if (characters > CHARACTER_CAP) throw ActionError(TOO_LONG)
            val body = a.json() ?: throw ActionError("Your gateway sent a page this app can’t read.")
            val page = HistoryPage.parse(body, PAGE_LIMIT, offset)
            rows += page.rows
            val paginated = body is kotlinx.serialization.json.JsonObject && body["pagination"] is kotlinx.serialization.json.JsonObject
            if (page.rows.isEmpty() || !paginated || page.rows.size < PAGE_LIMIT) break
            offset += page.rows.size
        }
        return HistoryFold.fold(rows)
    }
}
