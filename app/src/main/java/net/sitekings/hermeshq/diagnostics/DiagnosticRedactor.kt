package net.sitekings.hermeshq.diagnostics

import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * What leaves the phone through the performance log keeps a failure's own words and loses recognizable private values:
 * a port of upstream HermesKit/Diagnostics/Redactor.swift (itself the web app's `src/diagnostics-redact.ts`), rule for
 * rule and in the same order. Idempotent, and linear in the text's length (longer text is cut to 64 K first). Offsets
 * are UTF-16 code units, as Kotlin strings are, so the upstream test vectors give the same answers here.
 */
object DiagnosticRedactor {
    const val MASK = "[redacted]"
    const val LIMIT = 64 * 1024

    fun redact(input: String): String {
        var text = input
        val cut = text.length > LIMIT
        if (cut) text = text.substring(0, LIMIT)
        // Overlapping rules can expose another match (a short value inside a long quote); a few passes settle it.
        for (pass in 0 until 4) {
            val safe = redactOnce(text)
            if (safe == text) break
            text = safe
        }
        // A long quote left open is still echoed input. A lone apostrophe is usually one ("can't"), so it only counts
        // after our own cut.
        return openQuote(text, if (cut) "\"'“‘`" else "\"“‘`", if (cut) "\"'”’`" else "\"”’`")
    }

    // ---- Patterns ----------------------------------------------------------------------------------------------

    private const val Q = "\""
    private val QUOTED = listOf(
        """(?<!\\)$Q[^$Q\\]*+(?:\\[\s\S][^$Q\\]*+)*+$Q""",
        """(?<!\\)'[^'\\]*+(?:\\[\s\S][^'\\]*+)*+'""",
        "“[^“”]*+”",
        "‘[^‘’]*+’",
        """\x60[^\x60]*+\x60""",
        """\\$Q[^$Q\\]*+(?:\\[^$Q][^$Q\\]*+)*+\\$Q""",
    ).joinToString("|")
    private const val KEYS = "password|passwd|pwd|passphrase|secret|token|api[ _-]?key|x-api-key|private_key|credentials?|signature|sig|ticket|otp|session|sessionid|sid|authorization|cookie"
    private val UNCLOSED = """(?<!\\)$Q[^$Q]*+\z|(?<!\\)'[^']*+\z|""" + "“[^”]*+\\z|‘[^’]*+\\z|" + """\x60[^\x60]*+\z|\\$Q[^$Q]*+\z"""

    private fun regex(pattern: String, insensitive: Boolean = false): Pattern =
        // Android's regex classes are already Unicode-aware, and it refuses the Unicode-class flag the desktop JVM accepts.
        Pattern.compile(pattern, if (insensitive) Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE else 0)

    private val pem = regex("""-----BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-----[\s\S]*?(?:-----END (?:[A-Z0-9]+ )*PRIVATE KEY-----|\z)""")
    private val quotedRun = regex(QUOTED)
    private val content = regex("""(\\?["'](?:text|content|body|prompt|transcript|delta|input|output|arguments)\\?["'][ \t\r\n]*:[ \t\r\n]*)(?:(""" + QUOTED + """)|([\[{]))""", insensitive = true)
    private val header = regex("""\b((?:Proxy-Authorization|Authorization|Set-Cookie|Cookie)[ \t]*:[ \t]*)[^\r\n]*""", insensitive = true)
    private val userInfo = regex("""\b([a-z][a-z0-9+.-]{0,31}://)[^\s/?#@"'<>\x60""" + "“”‘’" + """]*@""", insensitive = true)
    private val assigned = regex("""(\b[A-Za-z0-9_]*?(?:""" + KEYS + """)(?:\\?["'])?[ \t\r\n]*[:=][ \t\r\n]*)(?:""" + QUOTED + "|" + UNCLOSED + """|\[redacted\]|[^\s,;"'\x60}\]\)\\]+)""", insensitive = true)
    private val bearer = regex("""\b(Bearer)[ \t]+(?:\[redacted\]|[^\s,;"'`}\]\)]+)""", insensitive = true)
    private val scheme = regex("""\b(Basic|Token)[ \t]+([A-Za-z0-9+/._~-]{12,}=*)""", insensitive = true)
    private val provider = regex("""\b(?:sk-[A-Za-z0-9_-]{8,}|[rs]k_(?:live|test)_[A-Za-z0-9]{20,}|(?:xai-|gsk_|pplx-|r8_|hf_)[A-Za-z0-9]{20,}|gh[pousr]_[A-Za-z0-9_]{8,}|github_pat_[A-Za-z0-9_]{30,}|glpat-[A-Za-z0-9_-]{20,}|xox[abprs]-[A-Za-z0-9-]{8,}|AIza[0-9A-Za-z_-]{35}|(?:AKIA|ASIA)[0-9A-Z]{16}|eyJ[A-Za-z0-9_-]{2,1024}+\.[A-Za-z0-9_-]++\.[A-Za-z0-9_-]*)\b""")
    private val longRun = regex("""\b[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\b|[A-Za-z0-9]{24,}""", insensitive = true)

    // ---- One pass ----------------------------------------------------------------------------------------------

    private fun redactOnce(input: String): String {
        var text = replace(pem, input) { _, _ -> MASK }
        // Long quoted text in an error is echoed input (a message, a body), not the error's own words.
        text = replace(quotedRun, text) { m, _ ->
            val run = m.group()
            if (run.length - (if (run[0] == '\\') 4 else 2) > 80) requote(run, MASK) else null
        }
        text = redactContent(text)
        text = replace(header, text) { m, _ -> m.group(1) + MASK }
        text = replace(userInfo, text) { m, _ -> m.group(1) + MASK + "@" }
        // A URL's (or a /path's) query and fragment carry tickets, file paths and search text; the path stays.
        text = redactQueries(text)
        text = replace(assigned, text) { m, _ -> m.group(1) + MASK }
        text = replace(bearer, text) { m, _ -> m.group(1) + " " + MASK }
        // "Token expired" and "Basic auth" are words; a credential after them has a digit, padding or mixed case.
        text = replace(scheme, text) { m, _ ->
            val value = m.group(2)
            val rest = value.drop(1)
            val secret = value.any { it in '0'..'9' } || value.endsWith("=") || (value.any { it in 'a'..'z' } && rest.any { it in 'A'..'Z' })
            if (secret) m.group(1) + " " + MASK else null
        }
        text = replace(provider, text) { _, _ -> MASK }
        // UUID-shaped keys are indistinguishable from session ids in unstructured errors.
        text = replace(longRun, text) { m, _ ->
            val run = m.group()
            when {
                run.contains('-') -> MASK
                run.any { it in '0'..'9' } && run.any { it in 'a'..'z' || it in 'A'..'Z' } -> MASK
                run.length >= 32 && run.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } -> MASK
                else -> null
            }
        }
        return text
    }

    /** A quoted run with [inner] between its own quote marks (\" is two characters). */
    private fun requote(quoted: String, inner: String): String {
        val edge = if (quoted[0] == '\\') 2 else 1
        return quoted.substring(0, edge) + inner + quoted.substring(quoted.length - edge)
    }

    /** Every match replaced by what [with] answers; null keeps the match as it is. */
    private fun replace(pattern: Pattern, text: String, with: (Matcher, String) -> String?): String {
        val m = pattern.matcher(text)
        var out: StringBuilder? = null
        var last = 0
        while (m.find()) {
            if (m.end() == m.start()) continue
            val replacement = with(m, text) ?: continue
            val sb = out ?: StringBuilder(text.length).also { out = it }
            sb.append(text, last, m.start()).append(replacement)
            last = m.end()
        }
        val sb = out ?: return text
        sb.append(text, last, text.length)
        return sb.toString()
    }

    // ---- Content keys -----------------------------------------------------------------------------------------

    private fun redactContent(text: String): String {
        val m = content.matcher(text)
        val out = StringBuilder()
        var last = 0
        while (last < text.length && m.find(last)) {
            val prefixEnd = m.end(1)
            val quoteStart = m.start(2)
            val end = if (quoteStart >= 0) m.end() else bracketEnd(text, prefixEnd)
            out.append(text, last, m.start())
            out.append(m.group(1))
            out.append(if (quoteStart >= 0) requote(m.group(2), MASK) else MASK)
            last = end
        }
        if (last == 0) return text
        if (last < text.length) out.append(text, last, text.length)
        return out.toString()
    }

    /** A content key's array or object value, to its closing bracket (or the end); strings inside are skipped. */
    private fun bracketEnd(text: String, start: Int): Int {
        var depth = 0
        var at = start
        while (at < text.length) {
            val c = text[at]
            if (c == '"') {
                at += 1
                while (at < text.length && text[at] != '"') at += if (text[at] == '\\') 2 else 1
            } else if (c == '[' || c == '{') {
                depth += 1
            } else if (c == ']' || c == '}') {
                depth -= 1
                if (depth == 0) return at + 1
            }
            at += 1
        }
        return text.length
    }

    // ---- Queries and fragments ----------------------------------------------------------------------------------

    /**
     * A `?` or `#` counts when the run before it (back to a stop character or another `?`/`#`) holds a `/` that starts
     * the text or follows something that is neither a word character nor `/`. It is masked up to a stop character or `)`.
     */
    private fun redactQueries(text: String): String {
        if (text.none { it == '?' || it == '#' }) return text
        val out = StringBuilder(text.length)
        var path = false
        var at = 0
        while (at < text.length) {
            val c = text[at]
            if (c == '?' || c == '#') {
                var end = at + 1
                while (end < text.length && !isStop(text[end]) && text[end] != ')') end += 1
                if (path && end > at + 1) {
                    out.append(c).append(MASK)
                    at = end
                    path = false
                    continue
                }
                path = false
            } else if (isStop(c)) {
                path = false
            } else if (c == '/') {
                if (at == 0 || !(isWord(text[at - 1]) || text[at - 1] == '/')) path = true
            }
            out.append(c)
            at += 1
        }
        return out.toString()
    }

    private fun isWord(c: Char) = c in '0'..'9' || c in 'A'..'Z' || c in 'a'..'z' || c == '_'

    /** JavaScript's `\s` plus the quote marks and angle brackets of the web's STOP set. */
    private fun isStop(c: Char): Boolean = when (c.code) {
        in 0x09..0x0D, 0x20, 0xA0, 0x1680, in 0x2000..0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF -> true
        0x22, 0x27, 0x3C, 0x3E, 0x60, 0x201C, 0x201D, 0x2018, 0x2019 -> true
        else -> false
    }

    // ---- Open quote --------------------------------------------------------------------------------------------

    /** The first opening mark after the last closing one, with 80+ characters after it, masked to the end. */
    private fun openQuote(text: String, opens: String, closes: String): String {
        var at = text.length - 1
        while (at >= 0 && text[at] !in closes) at -= 1
        if (at < 0 || text[at] !in opens) {
            at += 1
            while (at < text.length && text[at] !in opens) at += 1
        }
        if (at >= text.length || text.length - at - 1 < 80) return text
        return text.substring(0, at + 1) + MASK
    }
}
