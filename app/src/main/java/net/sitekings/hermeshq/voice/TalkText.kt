package net.sitekings.hermeshq.voice

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.text.Normalizer

// Words in and out of a voice: spoken stop phrases (§4.1), the echo guard (§4.1), and the text a voice should say
// (§3.3, §7). Ported from upstream HermesKit/Voice/TalkStopWord.swift, TalkEcho.swift and SpeechText.swift.

object TalkStopWord {
    sealed class Config {
        /** `voice.stop_phrases` unset or still Hermes' own default: the built-in English list. */
        object Standard : Config()
        /** An explicit empty list: saying "stop" is just a message. */
        object Disabled : Config()
        data class Custom(val phrases: List<String>) : Config()
    }

    val phrases = listOf(
        "stop", "stop listening", "stop it", "stop please", "please stop", "stop stop", "that is all", "that's all",
        "never mind", "nevermind", "end conversation", "end the conversation", "goodbye", "good bye", "bye", "cancel",
    )
    val addressPrefixes = listOf("hey hermes", "hey hermes,", "hermes", "hermes,", "ok", "okay", "hey")
    /** Hermes' own default for `voice.stop_phrases`. */
    val backendDefault = listOf("stop")

    private val punctuation = Regex("""\p{P}+""")
    private val spaces = Regex("""\s+""")

    /** Compose (NFKC), lowercase, punctuation of any script to spaces, collapse whitespace. */
    fun normalize(text: String): String {
        var v = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()
        v = punctuation.replace(v, " ")
        v = spaces.replace(v, " ")
        return v.trim()
    }

    private fun stripAddress(text: String): String {
        for (prefix in addressPrefixes) {
            if (text != prefix && text.startsWith("$prefix ")) return text.substring(prefix.length + 1).trim()
        }
        return text
    }

    private val standardPhrases by lazy { phrases.map(::normalize) }

    /** True when the entire utterance is a stop command. */
    fun isStop(transcript: String, config: Config = Config.Standard): Boolean {
        val list = when (config) {
            Config.Disabled -> return false
            Config.Standard -> standardPhrases
            is Config.Custom -> config.phrases.map(::normalize).filter { it.isNotEmpty() }
        }
        if (list.isEmpty()) return false
        val n = normalize(transcript)
        if (n.isEmpty()) return false
        return n in list || stripAddress(n) in list
    }

    /** A bare stop phrase typed while a conversation is live ends it instead of being sent (§6.7). */
    fun interceptsTyped(active: Boolean, text: String, attachments: Int = 0, config: Config = Config.Standard) =
        active && attachments == 0 && isStop(text, config)

    /** `voice.stop_phrases`: a bare string is one phrase, entries that are not text or numbers are skipped. */
    fun list(raw: JsonElement?): List<String>? {
        val entries: List<JsonElement> = when {
            raw is JsonPrimitive && raw.isString -> listOf(raw)
            raw is JsonArray -> raw
            else -> return null
        }
        return entries.mapNotNull { e ->
            val p = e as? JsonPrimitive ?: return@mapNotNull null
            when {
                p.isString -> p.content.trim()
                p.booleanOrNull != null -> null
                else -> p.doubleOrNull?.let { n -> if (n == Math.rint(n) && kotlin.math.abs(n) < 9.2e18) n.toLong().toString() else n.toString() }
            }
        }.filter { it.isNotEmpty() }
    }

    fun config(raw: JsonElement?, defaults: JsonElement? = null): Config {
        val phrases = list(raw) ?: return Config.Standard
        if (phrases.isEmpty()) return Config.Disabled
        val usual = list(defaults) ?: backendDefault
        val same = phrases.size == usual.size && phrases.zip(usual).all { (a, b) -> a.lowercase() == b.lowercase() }
        return if (same) Config.Standard else Config.Custom(phrases)
    }
}

/** A barge-in utterance whose words are the bot's own speech, picked up by the microphone, is dropped (difflib's ratio). */
object TalkEcho {
    const val SIMILARITY = 0.6
    /** Fragments shorter than this are never treated as an echo of part of the reply. */
    const val MIN_FRAGMENT = 10

    private val spaces = Regex("""\s+""")

    private fun normalize(text: String): IntArray = spaces.replace(text, " ").trim().lowercase().codePoints().toArray()

    /** difflib's ratio: 2 × matches / total, with the same "popular character" pruning for long texts. */
    fun ratio(a: IntArray, b: IntArray): Double {
        val total = a.size + b.size
        if (total == 0) return 1.0
        var places = HashMap<Int, MutableList<Int>>()
        b.forEachIndexed { i, c -> places.getOrPut(c) { ArrayList() }.add(i) }
        if (b.size >= 200) {
            val limit = b.size / 100 + 1
            places = HashMap(places.filterValues { it.size <= limit })
        }
        fun longest(alo: Int, ahi: Int, blo: Int, bhi: Int): Triple<Int, Int, Int> {
            var besti = alo; var bestj = blo; var bestsize = 0
            var lengths = HashMap<Int, Int>()
            for (i in alo until ahi) {
                val next = HashMap<Int, Int>()
                for (j in places[a[i]] ?: emptyList<Int>()) {
                    if (j < blo) continue
                    if (j >= bhi) break
                    val k = (lengths[j - 1] ?: 0) + 1
                    next[j] = k
                    if (k > bestsize) { besti = i - k + 1; bestj = j - k + 1; bestsize = k }
                }
                lengths = next
            }
            while (besti > alo && bestj > blo && a[besti - 1] == b[bestj - 1]) { besti--; bestj--; bestsize++ }
            while (besti + bestsize < ahi && bestj + bestsize < bhi && a[besti + bestsize] == b[bestj + bestsize]) bestsize++
            return Triple(besti, bestj, bestsize)
        }
        var matches = 0
        val queue = ArrayList<IntArray>()
        queue.add(intArrayOf(0, a.size, 0, b.size))
        while (queue.isNotEmpty()) {
            val (alo, ahi, blo, bhi) = queue.removeAt(queue.size - 1)
            if (alo >= ahi || blo >= bhi) continue
            val (i, j, k) = longest(alo, ahi, blo, bhi)
            if (k <= 0) continue
            matches += k
            if (alo < i && blo < j) queue.add(intArrayOf(alo, i, blo, j))
            if (i + k < ahi && j + k < bhi) queue.add(intArrayOf(i + k, ahi, j + k, bhi))
        }
        return 2.0 * matches / total
    }

    fun ratio(a: String, b: String): Double = ratio(a.codePoints().toArray(), b.codePoints().toArray())

    /** True when `transcript` is (part of) `spoken`. */
    fun isEcho(transcript: String, spoken: String, threshold: Double = SIMILARITY): Boolean {
        val a = normalize(transcript)
        val b = normalize(spoken)
        if (a.isEmpty() || b.isEmpty()) return false
        if (ratio(a, b) >= threshold) return true
        if (a.size < MIN_FRAGMENT || a.size >= b.size) return false
        val step = if (b.size > 1_500) maxOf(1, a.size / 8) else 1
        var start = 0
        while (start <= b.size - a.size) {
            if (ratio(a, b.copyOfRange(start, start + a.size)) >= threshold) return true
            start += step
        }
        if (step > 1 && ratio(a, b.copyOfRange(b.size - a.size, b.size)) >= threshold) return true
        return false
    }
}

/** What is said aloud: Markdown cleaned for a voice, and sentence cutting for the one-clip fallback. */
object SpeechText {
    private fun re(p: String) = Regex(p)
    private val emoji = re("""(?:[\x{1F000}-\x{1FAFF}\x{2600}-\x{27BF}]|[\x{FE0F}\x{200D}]|[\x{E0020}-\x{E007F}])+""")
    private val fencedCode = re("""```[\s\S]*?(?:```|\z)""")
    private val inlineCode = re("""`([^`]+)`""")
    private val markdownLink = re("""\[([^\]]+)\]\(([^)]+)\)""")
    private val paragraphBreak = re("""[ \t]*\n{2,}[ \t]*""")
    private val punctuatedParagraphBreak = re("""([.!?])([*_~`>"'’”)}\]]*)[ \t]*\n{2,}[ \t]*""")
    private val softBreak = re("""[ \t]*\n[ \t]*""")
    private val mediaPath = re("""[ \t]*MEDIA:\S+?(?=[.,;:!?)\]]*(?:\s|\z))""")
    private val directiveLine = re("""(?m)^[ \t]*::[a-z][\w-]*\{[^}\n]*\}[ \t]*$""")
    private val lineFinalColon = re("""(?m):\s*$""")
    private val thinkingPrefix = re(
        """(?i)^\s*(?:\([^)\n]{1,48}\)\s*)?(?:processing|thinking|reasoning|analyzing|pondering|contemplating|musing|cogitating|ruminating|deliberating|mulling|reflecting|computing|synthesizing|formulating|brainstorming)\.\.\.\s*""",
    )
    private val url = re("""(?i)\bhttps?://\S+""")
    private val hyphenBreak = re("""(\p{L})-\n(\p{L})""")
    private val heading = re("""(?m)^#{1,6}\s+""")
    private val markup = re("""[*_~>#]""")
    private val bullet = re("""(?m)^\s*[-+*]\s+""")
    private val trailingColon = re(""":\s*\z""")
    private val whitespace = re("""(?U)\s+""")
    /** A full stop left standing alone where a code block was taken out ("Here is the command. . Then…"). */
    private val orphanStop = re("""(?:(?<=[.!?…])\s+|^\s*)\.(?=\s|\z)""")
    private val tableDelimiter = re("""^:?-{3,}:?$""")
    private val sentenceCut = re("""[.!?…。！？]+["'”’)\]]*\s+""")
    private val trailingWs = re("""\s+\z""")
    const val MIN_SENTENCE = 24

    private class TableRow(val depth: Int, val cells: List<String>)

    private fun unescapedPipes(row: String): List<Int> = row.indices.filter { index ->
        if (row[index] != '|') return@filter false
        var slashes = 0
        var cursor = index - 1
        while (cursor >= 0 && row[cursor] == '\\') { slashes++; cursor-- }
        slashes % 2 == 0
    }

    private fun tableRow(line: String): TableRow? {
        var row = line
        var depth = 0
        while (true) {
            val indentation = row.takeWhile { it == ' ' || it == '\t' }
            if (indentation.contains('\t') || indentation.length > 3) return null
            row = row.substring(indentation.length)
            if (!row.startsWith(">")) break
            depth++
            row = row.substring(1)
            if (row.startsWith(" ")) row = row.substring(1)
        }
        var chars = trailingWs.replace(row, "")
        val pipes = unescapedPipes(chars)
        val first = pipes.firstOrNull() ?: return null
        val last = pipes.last()
        val leading = first == 0
        val trailing = last == chars.length - 1
        if (trailing) chars = chars.dropLast(1)
        if (leading && chars.isNotEmpty()) chars = chars.drop(1)
        val cells = ArrayList<String>()
        var start = 0
        for (index in unescapedPipes(chars)) {
            cells.add(chars.substring(start, index).trim(' ', '\t'))
            start = index + 1
        }
        cells.add(chars.substring(start).trim(' ', '\t'))
        if (cells.size < 2 && !(leading && trailing && cells.size == 1)) return null
        return TableRow(depth, cells)
    }

    private fun tableHeader(cells: List<String>): String {
        val header = cells.map { it.replace("\\|", " ").trim(' ', '\t') }.filter { it.isNotEmpty() }.joinToString(", ")
        val last = header.lastOrNull() ?: return header
        return if (last in ".!?:") header else "$header."
    }

    private fun isDelimiterRow(r: TableRow) = r.cells.all { tableDelimiter.containsMatchIn(it) }

    fun summarizeTables(text: String): String {
        val lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        val tableLines = HashSet<Int>()
        val headers = HashMap<Int, String>()
        var index = 1
        while (index < lines.size) {
            val delimiter = tableRow(lines[index])
            val header = tableRow(lines[index - 1])
            if (delimiter == null || header == null || !isDelimiterRow(delimiter) || header.cells.size != delimiter.cells.size || header.depth != delimiter.depth) {
                index++
                continue
            }
            tableLines.add(index - 1)
            tableLines.add(index)
            headers[index - 1] = tableHeader(header.cells)
            var row = index + 1
            while (row < lines.size) {
                val body = tableRow(lines[row]) ?: break
                if (body.depth != delimiter.depth) break
                tableLines.add(row)
                row++
            }
            index = row
        }
        return lines.mapIndexedNotNull { i, line ->
            if (i !in tableLines) line else headers[i]?.takeIf { it.isNotEmpty() }
        }.joinToString("\n")
    }

    private fun normalizeLineBreaks(text: String): String {
        var v = text.replace("\r\n", "\n").replace("\r", "\n")
        v = hyphenBreak.replace(v, "$1$2")
        v = punctuatedParagraphBreak.replace(v, "$1$2 ")
        v = paragraphBreak.replace(v, ". ")
        return softBreak.replace(v, " ")
    }

    /** The text a voice should say for this Markdown. Empty when nothing is speakable. */
    fun sanitizeForSpeech(text: String): String {
        var v = lineFinalColon.replace(summarizeTables(directiveLine.replace(text, "")), ".")
        v = normalizeLineBreaks(v)
        v = fencedCode.replace(v, "")
        v = thinkingPrefix.replace(v, " ")
        v = markdownLink.replace(v, "$1")
        v = inlineCode.replace(v, "$1")
        v = url.replace(v, "")
        v = mediaPath.replace(v, "")
        v = emoji.replace(v, " ")
        v = heading.replace(v, "")
        v = markup.replace(v, "")
        v = bullet.replace(v, "")
        v = trailingColon.replace(v, ".")
        v = whitespace.replace(v, " ")
        v = orphanStop.replace(v, "")
        return v.trim()
    }

    private val closedCodeBlock = re("""```[\s\S]*?```""")

    /** Written text with its finished code blocks taken out; `held` is a code block that has not closed yet. */
    fun withoutCodeBlocks(text: String): Pair<String, String> {
        val closed = closedCodeBlock.replace(text, "\n")
        val open = closed.indexOf("```")
        return if (open < 0) closed to "" else closed.substring(0, open) to closed.substring(open)
    }

    /** Whole sentences of at least `minimum` characters, and what is left. `flush` returns the tail as a sentence too. */
    fun cutSentences(buffer: String, flush: Boolean, minimum: Int = MIN_SENTENCE): Pair<List<String>, String> {
        val sentences = ArrayList<String>()
        var start = 0
        for (m in sentenceCut.findAll(buffer)) {
            val end = m.range.last + 1
            val candidate = buffer.substring(start, end).trim()
            if (candidate.codePointCount(0, candidate.length) >= minimum) {
                sentences.add(candidate)
                start = end
            }
        }
        var rest = buffer.substring(start)
        if (flush) {
            val tail = rest.trim()
            if (tail.isNotEmpty()) sentences.add(tail)
            rest = ""
        }
        return sentences to rest
    }
}

/** Sentences out of text that arrives a piece at a time. */
class SentenceBuffer {
    private var buffer = ""
    fun append(delta: String): List<String> {
        val (s, rest) = SpeechText.cutSentences(buffer + delta, flush = false)
        buffer = rest
        return s
    }
    fun flush(): List<String> {
        val (s, _) = SpeechText.cutSentences(buffer, flush = true)
        buffer = ""
        return s
    }
}
