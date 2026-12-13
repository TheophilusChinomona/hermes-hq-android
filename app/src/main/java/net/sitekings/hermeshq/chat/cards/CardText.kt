package net.sitekings.hermeshq.chat.cards

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.HermesJson
import java.net.URI
import java.security.MessageDigest
import java.text.BreakIterator

/**
 * [cards] What the chat cards (Ask, Draft, Alerts) share, read the way the iPhone app reads them (HermesKit `JSONValue`,
 * Swift's whitespace and newline sets, characters counted as people see them) so a card's id, its words and its answer
 * match the iPhone's and the add-on's byte for byte.
 */
internal object CardText {
    // ---- JSON values as HermesKit's JSONValue reads them ----

    /** A JSON string's words; nil for a number, a bool, null, an array or an object. */
    fun str(v: JsonElement?): String? = (v as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** A number (or a numeric string) as a whole number, as `JSONValue.int`; nil for NaN, ±inf or past Int's range. */
    fun int(v: JsonElement?): Int? {
        val p = v as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        val d = if (p.isString) p.content.trim().toDoubleOrNull() else p.content.toDoubleOrNull()
        return d?.takeIf { it.isFinite() && kotlin.math.abs(it) < 2.147e9 }?.toInt()
    }

    fun bool(v: JsonElement?): Boolean? = (v as? JsonPrimitive)?.takeIf { !it.isString && it !is JsonNull }?.content?.toBooleanStrictOrNull()
    fun arr(v: JsonElement?): JsonArray? = v as? JsonArray
    fun obj(v: JsonElement?): JsonObject? = v as? JsonObject
    fun isNull(v: JsonElement?): Boolean = v is JsonNull

    /** A tool call's arguments as an object: the parsed `args`, else its text parsed; nil when they aren't one. */
    fun args(t: Part.Tool): JsonObject? = (t.args as? JsonObject)
        ?: t.argsText.takeIf { it.isNotBlank() }?.let { runCatching { HermesJson.parseToJsonElement(it) as? JsonObject }.getOrNull() }

    // ---- Swift's character sets ----

    /** `CharacterSet.whitespaces`: Unicode Zs, the tab, and (as Foundation has it) the zero-width space U+200B. */
    fun isSpace(c: Char): Boolean = c == '\t' || c == '\u200B' || Character.getType(c) == Character.SPACE_SEPARATOR.toInt()

    /** `Character.isNewline` / `CharacterSet.newlines`: U+000A…U+000D, U+0085, U+2028, U+2029. */
    fun isNewline(c: Char): Boolean = c in '\n'..'\r' || c == '\u0085' || c == ' ' || c == ' '

    /** `CharacterSet.whitespacesAndNewlines`. */
    fun isWs(c: Char): Boolean = isSpace(c) || isNewline(c)

    /** Swift's `Character.isWhitespace` (Unicode White_Space): what `drop(while: \.isWhitespace)` drops. */
    fun isWhiteSpace(c: Char): Boolean = isWs(c) || c == ' ' || c == ' ' || c == ' ' || c == ' ' || c == '　'

    fun trim(s: String): String = s.trim(::isWs)
    fun trimSpaces(s: String): String = s.trim(::isSpace)
    fun dropLeadingWhite(s: String): String = s.dropWhile(::isWhiteSpace)

    /** `split(whereSeparator: \.isNewline)`: the lines between line breaks, empty ones left out. */
    fun lines(s: String): List<String> = s.split(NEWLINES).filter { it.isNotEmpty() }
    private val NEWLINES = Regex("[\\n\\u000B\\u000C\\r\\u0085\\u2028\\u2029]")

    /** The trimmed words of a JSON string ("" for anything else). */
    fun trimmed(v: JsonElement?): String = trim(str(v) ?: "")

    /** One line of at most [max] characters (line breaks become spaces, blank lines left out), "…" when cut. */
    fun line(v: JsonElement?, max: Int): String = clip(lines(trimmed(v)).map(::trimSpaces).filter { it.isNotEmpty() }.joinToString(" "), max)

    /** As [line], but keeping a blank line's space (AskCards' own `line` doesn't leave blank lines out). */
    fun lineKeepingBlanks(v: JsonElement?, max: Int): String = clip(lines(trimmed(v)).map(::trimSpaces).joinToString(" "), max)

    private fun clip(text: String, max: Int): String =
        if (count(text) <= max) text else trimSpaces(prefix(text, max - 1)) + "…"

    // ---- Characters as people see them (Swift's `String.count`) ----

    fun count(s: String): Int {
        if (s.isEmpty()) return 0
        val it = BreakIterator.getCharacterInstance().apply { setText(s) }
        var n = 0
        while (it.next() != BreakIterator.DONE) n++
        return n
    }

    fun prefix(s: String, n: Int): String {
        if (n <= 0) return ""
        val bi = BreakIterator.getCharacterInstance().apply { setText(s) }
        var end = 0
        repeat(n) { val next = bi.next(); if (next == BreakIterator.DONE) return s; end = next }
        return s.substring(0, end)
    }

    // ---- Ids ----

    /** The first 8 hex digits of SHA-256 over the words (UTF-8). */
    fun hash8(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).take(4).joinToString("") { "%02x".format(it) }

    // ---- Links ----

    /** An https link to a public host (HermesKit `PublicHostPolicy.publicHTTPS`), else nil. */
    fun https(text: String): URI? {
        if (text.isEmpty() || count(text) > 2048) return null
        val url = runCatching { URI(text) }.getOrNull() ?: return null
        return url.takeIf { publicHttps(it) }
    }

    fun publicHttps(url: URI): Boolean {
        if (url.scheme?.lowercase() != "https" || url.rawUserInfo != null || !(url.port == -1 || url.port == 443)) return false
        val raw = url.host?.lowercase() ?: return false
        if (raw.contains(':') || raw.startsWith("[")) return false
        val host = raw.trimEnd('.')
        if (!host.contains('.') || host.startsWith(".") || host.contains("..")) return false
        if (listOf(".local", ".localhost", ".internal", ".lan", ".home.arpa", ".ts.net").any { host.endsWith(it) }) return false
        val labels = host.split('.')
        if (!Regex("^(0x[0-9a-f]*|[0-9]+)$").matches(labels.last())) return true
        val octets = labels.mapNotNull { l -> if (l.length <= 3 && !(l.length > 1 && l.startsWith("0"))) l.toIntOrNull()?.takeIf { it in 0..255 } else null }
        return labels.size == 4 && octets.size == 4 && publicIPv4(octets)
    }

    private fun publicIPv4(b: List<Int>): Boolean {
        val (a, x, c) = Triple(b[0], b[1], b[2])
        return !(a == 0 || a == 10 || a == 127 || a >= 224 || (a == 100 && x in 64..127) || (a == 169 && x == 254) ||
            (a == 172 && x in 16..31) || (a == 192 && x == 168) || (a == 192 && x == 0 && (c == 0 || c == 2)) ||
            (a == 198 && x in 18..19) || (a == 198 && x == 51 && c == 100) || (a == 203 && x == 0 && c == 113))
    }

    // ---- Messages ----

    fun texts(m: ChatMessage): List<String> = m.parts.filterIsInstance<Part.Text>().map { it.text }
    fun tools(m: ChatMessage): List<Part.Tool> = m.parts.filterIsInstance<Part.Tool>()
    fun streaming(m: ChatMessage): Boolean = m.parts.any { (it is Part.Text && it.open) || (it is Part.Reasoning && it.open) }

    /** A collapsed one-line copy of the words for a pure "card is ready" check (whitespace runs become one space). */
    fun collapsed(text: String): String = text.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
}

/** Where a message of yours stands, for a card's receipt (the iPhone's `DeliveryState`). */
enum class CardDelivery { SENT, SENDING, QUEUED, FAILED;
    companion object {
        /** A live chat keeps an error mark on a message of yours only when its delivery is unconfirmed: it may have gone. */
        fun of(m: ChatMessage): CardDelivery = when {
            m.error != null || m.unconfirmed -> FAILED
            m.pending -> SENDING
            else -> SENT
        }
    }
}
