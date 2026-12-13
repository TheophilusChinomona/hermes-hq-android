package net.sitekings.hermeshq.chat.render

/**
 * Math in a reply (upstream `HermesKit/Chat/Transcript/MathText`). Formulas are found (`\(…\)`, `\[…\]`, `$$…$$`, a
 * `$…$` that reads as math, a bare math environment), taken out before Markdown sees them, and set by the typesetter
 * ([MathTex]); what it can't set reads as Unicode text ([readable]) and, failing that, as its TeX source.
 */
object MathText {
    const val MAX_LENGTH = 2_000

    /** A formula in the text: [start] until [end] (delimiters included), its TeX, whether it is a display formula. */
    data class Span(val start: Int, val end: Int, val source: String, val block: Boolean)

    /** A formula taken out of a reply ([extract]). [written] is as written, delimiters included. */
    data class Taken(val source: String, val block: Boolean, val ownParagraph: Boolean, val written: String)

    // ---- Finding formulas --------------------------------------------------------------------------------------

    private fun mayHold(text: String) = text.contains('$') || text.contains("\\(") || text.contains("\\[") || text.contains("\\begin{")

    /**
     * The formulas in [text], in order, never overlapping. `\(…\)`, `\[…\]` and `$$…$$` always; a single `$…$` only
     * when it reads as math ("It costs $5 and $10" stays text). An unclosed delimiter is text.
     */
    fun spans(text: String): List<Span> {
        if (!mayHold(text)) return emptyList()
        val out = ArrayList<Span>()
        val closers = HashMap<String, Int>()   // needle → last found index (-1 none)
        fun find(needle: String, from: Int): Int {
            val known = closers[needle]
            if (known != null && (known == -1 || known >= from)) return known
            val at = text.indexOf(needle, from)
            closers[needle] = at
            return at
        }
        var i = 0
        val end = text.length
        while (i < end) {
            val c = text[i]
            if (c == '\\') {
                val next = i + 1
                if (next >= end) break
                if (text[next] == '(' || text[next] == '[') {
                    val block = text[next] == '['
                    val open = next + 1
                    val close = find(if (block) "\\]" else "\\)", open)
                    if (close >= 0) {
                        val doubleBreak = text.indexOf("\n\n", open).let { it >= 0 && it + 2 <= close }
                        if (block || !doubleBreak) {
                            val source = text.substring(open, close).trim()
                            if (source.isNotEmpty()) {
                                out += Span(i, close + 2, source, block)
                                i = close + 2
                                continue
                            }
                        }
                    }
                }
                // A math environment written bare (`\begin{align}…\end{align}` on its own lines): a display formula.
                if (text[next] == 'b') {
                    val name = bareEnvironment(text, i)
                    if (name != null) {
                        val closeAt = find("\\end{$name}", next)
                        if (closeAt >= 0) {
                            val stop = closeAt + "\\end{$name}".length
                            if (stop - i <= MAX_LENGTH) {
                                out += Span(i, stop, text.substring(i, stop), true)
                                i = stop
                                continue
                            }
                        }
                    }
                }
                // An escaped character (including "\$") is never a delimiter.
                i = next + 1
                continue
            }
            if (c == '$') {
                val next = i + 1
                if (next < end && text[next] == '$') {
                    val open = next + 1
                    if (open < end && !priceTier(text, open)) {
                        val close = find("$$", open)
                        if (close >= 0) {
                            val source = text.substring(open, close).trim()
                            if (source.isNotEmpty()) {
                                out += Span(i, close + 2, source, true)
                                i = close + 2
                                continue
                            }
                        }
                    }
                    i = next + 1
                    continue
                }
                val close = inlineClose(text, i)
                if (close != null) {
                    out += Span(i, close + 1, text.substring(next, close), false)
                    i = close + 1
                    continue
                }
            }
            i++
        }
        return out
    }

    /** The environments that are math wherever they stand. */
    val bareEnvironments = setOf(
        "align", "align*", "aligned", "equation", "equation*", "gather", "gather*", "gathered", "multline", "multline*",
        "eqnarray", "eqnarray*", "cases", "matrix", "pmatrix", "bmatrix", "vmatrix", "Bmatrix", "Vmatrix", "split",
    )

    private fun bareEnvironment(text: String, at: Int): String? {
        if (!text.startsWith("\\begin{", at)) return null
        val nameStart = at + 7
        val limit = minOf(text.length, nameStart + 16)
        val close = text.indexOf('}', nameStart).takeIf { it in nameStart until limit } ?: return null
        val name = text.substring(nameStart, close)
        return name.takeIf { it in bareEnvironments }
    }

    /** A price tier, not a formula: "$$," "$$$" "$$-$$$". [open] is just past the opening `$$`. */
    private fun priceTier(text: String, open: Int): Boolean {
        val c = text[open]
        if (c in "$,.;:)!?") return true
        return c == '-' && open + 1 < text.length && text[open + 1] == '$'
    }

    /**
     * The closing `$` of an inline formula opened at [open], when the piece reads as math: no whitespace inside either
     * `$`, not followed by a digit, at most 200 characters on one line, holding at least one of `\ ^ _ = { }`.
     */
    private fun inlineClose(text: String, open: Int): Int? {
        var i = open + 1
        val end = text.length
        if (i >= end || text[i].isWhitespace()) return null
        var count = 0
        var mathy = false
        while (i < end && count <= 200) {
            val c = text[i]
            if (c == '\n' || c == '\r') return null
            if (c == '\\') {
                mathy = true
                if (i + 1 >= end) return null
                i += 2; count += 2
                continue
            }
            if (c == '$') {
                val before = text[i - 1]
                if (before.isWhitespace() || count == 0) return null
                if (i + 1 < end && text[i + 1].isDigit()) return null
                return if (mathy) i else null
            }
            if (c in "^_={}") mathy = true
            i++; count++
        }
        return null
    }

    // ---- Taking formulas out before Markdown sees them ---------------------------------------------------------

    const val INLINE_OPEN = ''
    const val BLOCK_OPEN = ''
    const val CLOSE = ''

    data class Extracted(val text: String, val formulas: List<Taken>)

    /** A code-fence opener (a backtick fence's info string can't hold another backtick). */
    fun opensCodeFence(trimmedLine: String): String? {
        if (trimmedLine.startsWith("```")) {
            val fence = trimmedLine.takeWhile { it == '`' }
            return if (trimmedLine.drop(fence.length).contains('`')) null else fence
        }
        if (trimmedLine.startsWith("~~~")) return trimmedLine.takeWhile { it == '~' }
        return null
    }

    /**
     * Markdown would eat a formula's `_`, `*` and `\(`, so each formula is taken out first and a token put in its place:
     * [INLINE_OPEN] + index + [CLOSE], or [BLOCK_OPEN] + index + [CLOSE] on its own paragraph for a display formula that
     * had its own lines. Fenced code and inline code are left as they are.
     */
    fun extract(text: String): Extracted {
        // Untrusted private-use sentinels never spoof a token.
        val clean = if (text.any { it == INLINE_OPEN || it == CLOSE || it == BLOCK_OPEN }) text.filter { it != INLINE_OPEN && it != CLOSE && it != BLOCK_OPEN } else text
        if (!mayHold(clean)) return Extracted(clean, emptyList())
        val formulas = ArrayList<Taken>()
        val out = StringBuilder()
        val prose = StringBuilder()
        var fence: String? = null
        fun flushProse() {
            if (prose.isEmpty()) return
            out.append(takeFormulas(prose.toString(), formulas))
            prose.clear()
        }
        val lines = clean.split("\n")
        lines.forEachIndexed { n, raw ->
            val line = raw.trim()
            val piece = raw + if (n < lines.size - 1) "\n" else ""
            val f = fence
            if (f != null) {
                out.append(piece)
                if (line.startsWith(f) && line.trim { it == f[0] }.isEmpty()) fence = null
                return@forEachIndexed
            }
            val opened = opensCodeFence(line)
            if (opened != null) {
                flushProse()
                fence = opened
                out.append(piece)
                return@forEachIndexed
            }
            prose.append(piece)
        }
        flushProse()
        return Extracted(out.toString(), formulas)
    }

    private fun takeFormulas(prose: String, formulas: MutableList<Taken>): String {
        if (!mayHold(prose)) return prose
        val out = StringBuilder()
        val plain = StringBuilder()
        fun flushPlain() {
            if (plain.isEmpty()) return
            val p = plain.toString()
            var cursor = 0
            for (span in spans(p)) {
                val before = p.substring(cursor, span.start)
                val lineBefore = before.substringAfterLast('\n')
                val lineAfter = p.substring(span.end).substringBefore('\n')
                val ownLine = span.block && lineBefore.isBlank() && lineAfter.isBlank()
                out.append(before)
                val index = formulas.size
                formulas += Taken(span.source, span.block, ownLine, p.substring(span.start, span.end))
                if (ownLine) out.append("\n\n").append(BLOCK_OPEN).append(index).append(CLOSE).append("\n\n")
                else out.append(INLINE_OPEN).append(index).append(CLOSE)
                cursor = span.end
            }
            out.append(p.substring(cursor))
            plain.clear()
        }
        val noCloseTicks = HashSet<Int>()
        var i = 0
        while (i < prose.length) {
            if (prose[i] == '`') {
                var j = i
                while (j < prose.length && prose[j] == '`') j++
                val ticks = prose.substring(i, j)
                if (ticks.length !in noCloseTicks) {
                    val endAt = prose.indexOf(ticks, j)
                    if (endAt >= 0) {
                        flushPlain()
                        out.append(prose, i, endAt + ticks.length)
                        i = endAt + ticks.length
                        continue
                    }
                    noCloseTicks += ticks.length
                }
                plain.append(ticks)
                i = j
                continue
            }
            plain.append(prose[i])
            i++
        }
        flushPlain()
        return out.toString()
    }

    /** The token's formula index, when [text] is exactly one display-formula token (its paragraph). */
    fun blockToken(text: String): Int? {
        val t = text.trim()
        if (t.length < 3 || t.first() != BLOCK_OPEN || t.last() != CLOSE) return null
        return t.substring(1, t.length - 1).toIntOrNull()?.takeIf { it >= 0 }
    }

    sealed class Piece {
        data class Text(val text: String) : Piece()
        data class Formula(val index: Int) : Piece()
    }

    /** Splits text holding tokens into its words and formulas, in order. */
    fun pieces(text: String): List<Piece> {
        if (!text.contains(INLINE_OPEN) && !text.contains(BLOCK_OPEN)) return listOf(Piece.Text(text))
        val out = ArrayList<Piece>()
        val run = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == INLINE_OPEN || c == BLOCK_OPEN) {
                val end = text.indexOf(CLOSE, i)
                val index = if (end > i) text.substring(i + 1, end).toIntOrNull() else null
                if (index != null && index >= 0) {
                    if (run.isNotEmpty()) { out += Piece.Text(run.toString()); run.clear() }
                    out += Piece.Formula(index)
                    i = end + 1
                    continue
                }
            }
            run.append(c)
            i++
        }
        if (run.isNotEmpty()) out += Piece.Text(run.toString())
        return out
    }

    /** Tokens back to the formulas as written (Copy, the Table page's text). */
    fun restore(text: String, formulas: List<Taken>): String {
        if (formulas.isEmpty()) return text
        return pieces(text).joinToString("") { p ->
            when (p) {
                is Piece.Text -> p.text
                is Piece.Formula -> formulas.getOrNull(p.index)?.written ?: ""
            }
        }
    }

    /** A screen reader reads each formula as "Formula: " and its source. */
    fun spoken(text: String): String {
        val found = spans(text)
        if (found.isEmpty()) return text
        val out = StringBuilder()
        var cursor = 0
        for (s in found) {
            out.append(text, cursor, s.start).append("Formula: ").append(s.source)
            cursor = s.end
        }
        out.append(text.substring(cursor))
        return out.toString()
    }

    // ---- TeX → readable text ---------------------------------------------------------------------------------------

    internal val symbols: Map<String, String> = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η",
        "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ", "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π",
        "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "upsilon" to "υ", "phi" to "φ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Phi" to "Φ", "Psi" to "Ψ",
        "Omega" to "Ω",
        "times" to "×", "cdot" to "·", "pm" to "±", "mp" to "∓", "div" to "÷", "leq" to "≤", "le" to "≤", "geq" to "≥", "ge" to "≥", "neq" to "≠",
        "ne" to "≠", "approx" to "≈", "equiv" to "≡", "sim" to "∼", "propto" to "∝", "infty" to "∞", "to" to "→", "rightarrow" to "→",
        "leftarrow" to "←", "Rightarrow" to "⇒", "Leftarrow" to "⇐", "leftrightarrow" to "↔", "implies" to "⇒", "iff" to "⇔",
        "sum" to "∑", "prod" to "∏", "int" to "∫", "partial" to "∂", "nabla" to "∇", "forall" to "∀", "exists" to "∃", "in" to "∈",
        "notin" to "∉", "subset" to "⊂", "subseteq" to "⊆", "cup" to "∪", "cap" to "∩", "emptyset" to "∅", "angle" to "∠", "degree" to "°",
        "circ" to "∘", "ldots" to "…", "cdots" to "⋯", "dots" to "…", "quad" to "  ", "qquad" to "    ", "ll" to "≪", "gg" to "≫",
        "langle" to "⟨", "rangle" to "⟩", "hbar" to "ℏ", "ell" to "ℓ", "prime" to "′", "cdotp" to "·", "land" to "∧", "lor" to "∨", "neg" to "¬",
        "sin" to "sin", "cos" to "cos", "tan" to "tan", "log" to "log", "ln" to "ln", "exp" to "exp", "lim" to "lim", "max" to "max",
        "min" to "min", "det" to "det", "gcd" to "gcd", "mod" to "mod",
        "," to " ", ";" to " ", ":" to " ", "!" to "", " " to " ", "{" to "{", "}" to "}", "%" to "%", "$" to "$", "&" to "&", "#" to "#", "_" to "_",
        "|" to "‖",
    )
    private val superscripts: Map<Char, Char> = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴', '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', '−' to '⁻', '=' to '⁼', '(' to '⁽', ')' to '⁾', 'n' to 'ⁿ', 'i' to 'ⁱ',
    )
    private val subscripts: Map<Char, Char> = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄', '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', '−' to '₋', '=' to '₌', '(' to '₍', ')' to '₎', 'n' to 'ₙ', 'i' to 'ᵢ',
    )

    /** Names TeX sets upright; any other run of letters is variables, set italic. */
    val uprightNames = setOf("sin", "cos", "tan", "log", "ln", "exp", "lim", "max", "min", "det", "gcd", "mod")

    /** The raised and lowered characters: drawn as they are, never italic. */
    val scriptCharacters: Set<Char> = superscripts.values.toSet() + subscripts.values.toSet()

    /** A fraction side as written after a "/": bracketed when it has an operator or space outside any brackets. */
    fun bracketed(side: String): String {
        var level = 0
        for (c in side) {
            if (c == '(' || c == '[') level++ else if (c == ')' || c == ']') level--
            else if (level == 0 && c in " +−-=<>≤≥/,⁄±·×") return "($side)"
        }
        return side
    }

    val limitBaseOperators = setOf("∑", "∏", "∫", "lim", "max", "min", "gcd")
    const val LIMIT_BELOW_OPEN = ''
    const val LIMIT_ABOVE_OPEN = ''
    const val LIMIT_CLOSE = ''

    /**
     * The formula as readable text; null when it uses anything outside the subset (the caller then shows the source).
     * Bounded: at most 2,000 characters and a few milliseconds.
     */
    fun readable(source: String, block: Boolean = false): String? {
        if (source.length > MAX_LENGTH) return null
        val sanitized = source.filter { it != LIMIT_BELOW_OPEN && it != LIMIT_ABOVE_OPEN && it != LIMIT_CLOSE }
        val parser = Parser(sanitized, block, System.nanoTime() + 5_000_000)
        val out = parser.sequence(null) ?: return null
        if (parser.at < parser.chars.length) return null
        val tidy = out.split("\n").joinToString("\n") { line -> line.split(" ").filter { it.isNotEmpty() }.joinToString(" ") }.trim()
        return tidy.ifEmpty { null }
    }

    private class Parser(val chars: String, val block: Boolean, val deadline: Long) {
        var at = 0
        var depth = 0

        fun sequence(close: Char?): String? {
            val out = StringBuilder()
            while (at < chars.length) {
                if (System.nanoTime() > deadline) return null
                val c = chars[at]
                if (close != null && c == close) return out.toString()
                if (c == '}') return null
                when {
                    c == '{' -> out.append(group() ?: return null)
                    c == '^' || c == '_' -> {
                        at++
                        val piece = if (endsWithLimitOperator(out.toString())) limitScript(c == '_') else script(c == '_')
                        out.append(piece ?: return null)
                    }
                    c == '\\' -> out.append(command() ?: return null)
                    c == '&' || c == '~' -> { at++; out.append(' ') }
                    c == '-' -> { at++; out.append('−') }
                    c == '*' -> { at++; out.append('∗') }
                    c == '\'' -> { at++; out.append('′') }
                    else -> { out.append(c); at++ }
                }
            }
            return if (close == null) out.toString() else null
        }

        fun group(): String? {
            if (at >= chars.length || chars[at] != '{') return null
            depth++
            if (depth > 24) return null
            at++
            val inner = sequence('}') ?: return null
            if (at >= chars.length || chars[at] != '}') return null
            at++
            depth--
            return inner
        }

        fun rawGroup(): String? {
            if (at >= chars.length || chars[at] != '{') return null
            var level = 0
            val out = StringBuilder()
            while (at < chars.length) {
                val c = chars[at]
                at++
                if (c == '{') { level++; if (level == 1) continue }
                if (c == '}') { level--; if (level == 0) return out.toString() }
                out.append(c)
            }
            return null
        }

        fun argument(): String? {
            while (at < chars.length && chars[at] == ' ') at++
            if (at >= chars.length) return null
            if (chars[at] == '{') return group()
            if (chars[at] == '\\') return command()
            return chars[at++].toString()
        }

        fun script(sub: Boolean): String? {
            val arg = argument() ?: return null
            val table = if (sub) subscripts else superscripts
            val mapped = arg.map { table[it] }
            if (arg.isNotEmpty() && mapped.all { it != null }) return mapped.joinToString("")
            val plain = if (arg.length == 1) arg else "($arg)"
            return (if (sub) "_" else "^") + plain
        }

        private fun endsWithLimitOperator(out: String): Boolean {
            var s = out
            if (s.lastOrNull() == LIMIT_CLOSE) {
                var level = 0
                var idx = s.length
                while (idx > 0) {
                    idx--
                    val ch = s[idx]
                    if (ch == LIMIT_CLOSE) level++
                    else if (ch == LIMIT_BELOW_OPEN || ch == LIMIT_ABOVE_OPEN) {
                        level--
                        if (level == 0) { s = s.substring(0, idx); break }
                    }
                }
            }
            return limitBaseOperators.any { s.endsWith(it) }
        }

        fun limitScript(sub: Boolean): String? {
            val arg = argument()?.takeIf { it.isNotEmpty() } ?: return null
            return (if (sub) LIMIT_BELOW_OPEN else LIMIT_ABOVE_OPEN) + arg + LIMIT_CLOSE
        }

        fun command(): String? {
            if (at >= chars.length || chars[at] != '\\') return null
            at++
            if (at >= chars.length) return null
            val name: String
            if (chars[at].isLetter() && chars[at].code < 128) {
                val sb = StringBuilder()
                while (at < chars.length && chars[at].isLetter() && chars[at].code < 128) { sb.append(chars[at]); at++ }
                name = sb.toString()
            } else {
                name = chars[at].toString(); at++
            }
            return when (name) {
                "\\" -> if (block) "\n" else " "
                "left", "right", "big", "Big", "bigg", "Bigg", "displaystyle", "textstyle", "limits", "nolimits" -> {
                    if (at < chars.length && chars[at] == '.') at++
                    ""
                }
                "frac", "dfrac", "tfrac" -> {
                    val a = argument() ?: return null
                    val b = argument() ?: return null
                    fun simple(s: String) = s.length == 1 || (s.all { it.isLetterOrDigit() } && s.length <= 3)
                    if (simple(a) && simple(b)) "$a⁄$b" else "${bracketed(a)}/${bracketed(b)}"
                }
                "sqrt" -> {
                    if (at < chars.length && chars[at] == '[') return null
                    "√(${argument() ?: return null})"
                }
                "text", "textbf", "textit", "texttt" -> rawGroup()
                "mathrm", "mathbf", "mathit", "operatorname", "mathsf" -> group()
                "bar", "overline" -> {
                    val a = argument() ?: return null
                    if (a.length == 1) a + "̅" else "($a)̅"
                }
                "hat" -> argument()?.takeIf { it.length == 1 }?.let { it + "̂" }
                "vec" -> argument()?.takeIf { it.length == 1 }?.let { it + "⃗" }
                "dot" -> argument()?.takeIf { it.length == 1 }?.let { it + "̇" }
                "binom" -> {
                    val a = argument() ?: return null
                    val b = argument() ?: return null
                    "C($a, $b)"
                }
                else -> symbols[name]
            }
        }
    }
}
