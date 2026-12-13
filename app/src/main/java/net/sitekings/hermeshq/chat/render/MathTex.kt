package net.sitekings.hermeshq.chat.render

/**
 * TeX read into a tree the chat's typesetter lays out (upstream `App/Chat/Render/MathTypeset`, which hands the same
 * prepared TeX to SwiftMath): fractions, roots, scripts, big operators with limits, `\left…\right`, accents, and the
 * environments chat models write (aligned, cases, matrices, gather). Anything it can't read gives null, and the reply
 * shows the readable text ([MathText.readable]) or the source instead: never a half-set formula.
 */
object MathTex {
    /** TeX that only typesetting shows as written (stacked, rooted, with limits, or laid out in rows). */
    val structures = listOf(
        "\\frac", "\\dfrac", "\\tfrac", "\\sqrt", "\\sum", "\\prod", "\\int", "\\oint", "\\lim", "\\binom",
        "\\begin", "\\over", "\\under", "\\hat", "\\vec", "\\bar", "\\tilde", "\\dot", "\\mathbb",
        "\\mathcal", "\\mathfrak", "\\left", "\\big", "\\Big", "\\substack", "\\stackrel", "\\boldsymbol", "\\bm",
    )
    private val deepScript = Regex("""[\^_]\{[^{}]{2,}\}|[\^_]\{[^{}]*[\^_]""")

    /** An inline formula without any structure (E = mc², x₁ + x₂, α ≤ β) stays readable text in the sentence. */
    fun needsTypesetting(source: String): Boolean = structures.any { source.contains(it) } || deepScript.containsMatchIn(source)

    /** TeX the chat models write in words the typesetter knows: numbered environments unnumbered, labels and tags out. */
    fun prepared(source: String): String {
        var out = source.trim()
        for (name in listOf("equation*", "equation", "displaymath", "math")) {
            out = out.replace("\\begin{$name}", "").replace("\\end{$name}", "")
        }
        for ((from, to) in listOf(
            "align*" to "aligned", "align" to "aligned", "gather*" to "gather", "gathered" to "gather",
            "multline*" to "gather", "multline" to "gather", "eqnarray*" to "eqnarray",
            "dcases" to "cases", "pmatrix*" to "pmatrix", "bmatrix*" to "bmatrix", "matrix*" to "matrix",
        )) {
            out = out.replace("\\begin{$from}", "\\begin{$to}").replace("\\end{$from}", "\\end{$to}")
        }
        out = Regex("""\\begin\{array\}(?:\s*\[[^\]]*\])?\s*\{[^{}]*\}""").replace(out, "\\\\begin{matrix}").replace("\\end{array}", "\\end{matrix}")
        for (name in listOf("\\boxed", "\\underbrace", "\\overbrace", "\\displaystyle", "\\textstyle")) out = out.replace(name, "")
        for (p in listOf("""\\label\{[^{}]*\}""", """\\tag\*?\{[^{}]*\}""", """\\(nonumber|notag)\b""")) out = Regex(p).replace(out, "")
        for ((from, to) in listOf(
            "\\dfrac" to "\\frac", "\\tfrac" to "\\frac", "\\dbinom" to "\\binom", "\\tbinom" to "\\binom",
            "\\lVert" to "\\|", "\\rVert" to "\\|", "\\lvert" to "|", "\\rvert" to "|",
            "\\mathds" to "\\mathbb", "\\bigl" to "", "\\bigr" to "", "\\Bigl" to "", "\\Bigr" to "",
            "\\biggl" to "", "\\biggr" to "", "\\Biggl" to "", "\\Biggr" to "",
        )) out = out.replace(from, to)
        return out.trim()
    }

    // ---- The tree ----------------------------------------------------------------------------------------------------

    enum class Kind { VAR, NUM, ORD, BIN, REL, OPEN, CLOSE, PUNCT, LARGE, FUNC, TEXT }

    sealed class Node {
        data class Row(val items: List<Node>) : Node()
        /** A symbol or word; [bold] for `\mathbf`. VAR is set italic. */
        data class Sym(val text: String, val kind: Kind, val bold: Boolean = false) : Node()
        data class Frac(val num: Node, val den: Node, val bar: Boolean = true) : Node()
        data class Sqrt(val body: Node, val index: Node?) : Node()
        data class Scripts(val base: Node, val sub: Node?, val sup: Node?) : Node()
        /** Something stacked over and under a base (`\overset`, `\underset`, a big operator's limits). */
        data class Stack(val base: Node, val below: Node?, val above: Node?) : Node()
        data class Fenced(val left: String, val body: Node, val right: String) : Node()
        enum class Grid { MATRIX, ALIGNED, CASES, GATHER }
        data class Matrix(val rows: List<List<Node>>, val grid: Grid) : Node()
        data class Accent(val body: Node, val mark: String, val over: Boolean = true) : Node()
        /** Space in ems. */
        data class Space(val em: Float) : Node()
    }

    /** Big operators whose limits stack above and below in a display formula. */
    private val largeOps = mapOf("sum" to "∑", "prod" to "∏", "coprod" to "∐", "int" to "∫", "oint" to "∮", "iint" to "∬", "iiint" to "∭",
        "bigcup" to "⋃", "bigcap" to "⋂", "bigoplus" to "⨁", "bigotimes" to "⨂", "bigvee" to "⋁", "bigwedge" to "⋀")
    private val limitFunctions = setOf("lim", "max", "min", "sup", "inf", "det", "gcd", "Pr", "liminf", "limsup", "argmax", "argmin")
    private val functions = setOf("sin", "cos", "tan", "cot", "sec", "csc", "sinh", "cosh", "tanh", "coth", "arcsin", "arccos", "arctan",
        "log", "ln", "lg", "exp", "arg", "deg", "dim", "hom", "ker", "mod") + limitFunctions

    private val relations = mapOf(
        "leq" to "≤", "le" to "≤", "geq" to "≥", "ge" to "≥", "neq" to "≠", "ne" to "≠", "approx" to "≈", "equiv" to "≡", "sim" to "∼",
        "simeq" to "≃", "cong" to "≅", "propto" to "∝", "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "gets" to "←",
        "Rightarrow" to "⇒", "Leftarrow" to "⇐", "leftrightarrow" to "↔", "Leftrightarrow" to "⇔", "implies" to "⟹", "iff" to "⟺",
        "longrightarrow" to "⟶", "longleftarrow" to "⟵", "Longrightarrow" to "⟹", "mapsto" to "↦", "hookrightarrow" to "↪",
        "uparrow" to "↑", "downarrow" to "↓", "in" to "∈", "notin" to "∉", "ni" to "∋", "subset" to "⊂", "subseteq" to "⊆",
        "subsetneq" to "⊊", "supset" to "⊃", "supseteq" to "⊇", "ll" to "≪", "gg" to "≫", "perp" to "⊥", "parallel" to "∥",
        "mid" to "∣", "models" to "⊨", "vdash" to "⊢", "prec" to "≺", "succ" to "≻", "preceq" to "⪯", "succeq" to "⪰",
        "lt" to "<", "gt" to ">", "leqslant" to "⩽", "geqslant" to "⩾", "doteq" to "≐", "coloneqq" to "≔",
    )
    private val binaries = mapOf(
        "times" to "×", "cdot" to "⋅", "pm" to "±", "mp" to "∓", "div" to "÷", "cup" to "∪", "cap" to "∩", "circ" to "∘",
        "oplus" to "⊕", "otimes" to "⊗", "ominus" to "⊖", "setminus" to "∖", "land" to "∧", "lor" to "∨", "wedge" to "∧", "vee" to "∨",
        "ast" to "∗", "star" to "⋆", "bullet" to "∙", "cdotp" to "⋅", "bmod" to "mod", "triangleq" to "≜",
    )
    private val ordinary = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ϵ", "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η",
        "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ", "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π",
        "varpi" to "ϖ", "rho" to "ρ", "varrho" to "ϱ", "sigma" to "σ", "varsigma" to "ς", "tau" to "τ", "upsilon" to "υ", "phi" to "ϕ",
        "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Upsilon" to "Υ",
        "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
        "infty" to "∞", "partial" to "∂", "nabla" to "∇", "forall" to "∀", "exists" to "∃", "nexists" to "∄", "emptyset" to "∅",
        "varnothing" to "∅", "angle" to "∠", "degree" to "°", "ldots" to "…", "cdots" to "⋯", "dots" to "…", "vdots" to "⋮", "ddots" to "⋱",
        "hbar" to "ℏ", "ell" to "ℓ", "prime" to "′", "neg" to "¬", "lnot" to "¬", "Re" to "ℜ", "Im" to "ℑ", "aleph" to "ℵ", "wp" to "℘",
        "top" to "⊤", "bot" to "⊥", "triangle" to "△", "square" to "□", "Box" to "□", "checkmark" to "✓", "dagger" to "†",
        "ddagger" to "‡", "S" to "§", "P" to "¶", "colon" to ":", "backslash" to "∖", "surd" to "√", "flat" to "♭", "sharp" to "♯",
        "clubsuit" to "♣", "heartsuit" to "♡", "spadesuit" to "♠", "diamondsuit" to "♢", "imath" to "ı", "jmath" to "ȷ",
        "%" to "%", "$" to "$", "&" to "&", "#" to "#", "_" to "_", "{" to "{", "}" to "}", "|" to "‖",
    )
    private val delimiters = mapOf(
        "(" to "(", ")" to ")", "[" to "[", "]" to "]", "|" to "|", "." to "", "/" to "/", "<" to "⟨", ">" to "⟩",
        "\\{" to "{", "\\}" to "}", "\\lbrace" to "{", "\\rbrace" to "}", "\\langle" to "⟨", "\\rangle" to "⟩", "\\|" to "‖",
        "\\Vert" to "‖", "\\vert" to "|", "\\lfloor" to "⌊", "\\rfloor" to "⌋", "\\lceil" to "⌈", "\\rceil" to "⌉",
        "\\lbrack" to "[", "\\rbrack" to "]", "\\lvert" to "|", "\\rvert" to "|",
    )
    private val spaces = mapOf("," to 3f / 18, ":" to 4f / 18, ">" to 4f / 18, ";" to 5f / 18, "!" to -3f / 18, " " to 0.33f,
        "quad" to 1f, "qquad" to 2f, "enspace" to 0.5f, "thinspace" to 3f / 18, "medspace" to 4f / 18, "thickspace" to 5f / 18)
    private val accents = mapOf("hat" to "ˆ", "widehat" to "ˆ", "vec" to "→", "overrightarrow" to "→", "bar" to "‾", "overline" to "‾",
        "dot" to "˙", "ddot" to "¨", "tilde" to "˜", "widetilde" to "˜", "check" to "ˇ", "breve" to "˘", "acute" to "ˊ", "grave" to "ˋ",
        "mathring" to "˚")
    private val environments = mapOf(
        "matrix" to ("" to ""), "smallmatrix" to ("" to ""), "pmatrix" to ("(" to ")"), "bmatrix" to ("[" to "]"),
        "vmatrix" to ("|" to "|"), "Vmatrix" to ("‖" to "‖"), "Bmatrix" to ("{" to "}"),
        "cases" to ("{" to ""), "aligned" to ("" to ""), "split" to ("" to ""), "gather" to ("" to ""), "eqnarray" to ("" to ""),
    )

    private fun letterMap(c: Char, style: String): String? {
        val bb = mapOf('C' to "ℂ", 'H' to "ℍ", 'N' to "ℕ", 'P' to "ℙ", 'Q' to "ℚ", 'R' to "ℝ", 'Z' to "ℤ")
        val cal = mapOf('B' to "ℬ", 'E' to "ℰ", 'F' to "ℱ", 'H' to "ℋ", 'I' to "ℐ", 'L' to "ℒ", 'M' to "ℳ", 'R' to "ℛ")
        val frak = mapOf('C' to "ℭ", 'H' to "ℌ", 'I' to "ℑ", 'R' to "ℜ", 'Z' to "ℨ")
        fun math(base: Int, off: Int) = String(Character.toChars(base + off))
        return when (style) {
            "mathbb" -> bb[c] ?: when { c in 'A'..'Z' -> math(0x1D538, c - 'A'); c in 'a'..'z' -> math(0x1D552, c - 'a'); c in '0'..'9' -> math(0x1D7D8, c - '0'); else -> null }
            "mathcal", "mathscr" -> cal[c] ?: when { c in 'A'..'Z' -> math(0x1D49C, c - 'A'); else -> null }
            "mathfrak" -> frak[c] ?: when { c in 'A'..'Z' -> math(0x1D504, c - 'A'); c in 'a'..'z' -> math(0x1D51E, c - 'a'); else -> null }
            else -> null
        }
    }

    /** The prepared TeX as a tree; null when it holds anything outside what the typesetter sets. */
    fun parse(source: String): Node? {
        if (source.length > MathText.MAX_LENGTH) return null
        val latex = prepared(source)
        if (latex.isEmpty()) return null
        return runCatching {
            val p = P(latex)
            val top = p.cells(null)
            if (p.at < latex.length) null else top
        }.getOrNull()
    }

    private class Fail : Exception()

    private class P(val s: String) {
        var at = 0
        var steps = 0

        fun fail(): Nothing = throw Fail()
        fun peek() = if (at < s.length) s[at] else null
        fun skipSpaces() { while (at < s.length && s[at].isWhitespace()) at++ }

        /** Rows and cells (`&`, `\\`) until [end] (`\end{…}`, or the end of the text). One cell alone is that cell. */
        fun cells(env: String?): Node {
            val rows = ArrayList<List<Node>>()
            var row = ArrayList<Node>()
            var anyBreak = false
            var anyAmp = false
            while (true) {
                val cell = row(stopAtCellEnd = true)
                row += cell
                skipSpaces()
                when {
                    s.startsWith("&", at) -> { at++; anyAmp = true }
                    s.startsWith("\\\\", at) -> {
                        at += 2
                        // `\\[4pt]`: the extra space is dropped.
                        if (peek() == '[') { val close = s.indexOf(']', at); if (close > 0) at = close + 1 }
                        anyBreak = true; rows += row; row = ArrayList()
                    }
                    env != null && s.startsWith("\\end{", at) -> {
                        val close = s.indexOf('}', at)
                        if (close < 0 || s.substring(at + 5, close) != env) fail()
                        at = close + 1
                        break
                    }
                    at >= s.length -> { if (env != null) fail(); break }
                    else -> fail()
                }
            }
            if (row.isNotEmpty() && !(row.size == 1 && row[0] == EMPTY && rows.isNotEmpty())) rows += row
            if (env == null) {
                if (!anyBreak && !anyAmp) return rows.singleOrNull()?.singleOrNull() ?: fail()
                return Node.Matrix(rows, if (anyAmp) Node.Grid.ALIGNED else Node.Grid.GATHER)
            }
            val grid = when (env) {
                "cases" -> Node.Grid.CASES
                "aligned", "split", "eqnarray" -> Node.Grid.ALIGNED
                "gather" -> Node.Grid.GATHER
                else -> Node.Grid.MATRIX
            }
            val m = Node.Matrix(rows, grid)
            val (l, r) = environments[env] ?: fail()
            return if (l.isEmpty() && r.isEmpty()) m else Node.Fenced(l, m, r)
        }

        /** A row of atoms until `}`, `&`, `\\`, `\end`, `\right` or the end. */
        fun row(stopAtCellEnd: Boolean): Node {
            val items = ArrayList<Node>()
            while (true) {
                if (++steps > 4000) fail()
                skipSpaces()
                val c = peek() ?: break
                if (c == '}') break
                if (stopAtCellEnd && (c == '&' || s.startsWith("\\\\", at) || s.startsWith("\\end{", at))) break
                if (s.startsWith("\\right", at) && !s.startsWith("\\rightarrow", at) && !s.startsWith("\\rightleftharpoons", at)) break
                if (c == '^' || c == '_') {
                    val base = if (items.isEmpty()) EMPTY else items.removeAt(items.size - 1)
                    items += scripts(base)
                    continue
                }
                if (c == '\'') {
                    at++
                    val base = if (items.isEmpty()) EMPTY else items.removeAt(items.size - 1)
                    items += addScript(base, sub = null, sup = Node.Sym("′", Kind.ORD))
                    continue
                }
                items += atom() ?: continue
            }
            return if (items.size == 1) items[0] else Node.Row(items)
        }

        private fun addScript(base: Node, sub: Node?, sup: Node?): Node = when (base) {
            is Node.Scripts -> Node.Scripts(base.base, sub ?: base.sub, sup ?: base.sup)
            is Node.Stack -> if (base.below == null && base.above == null || isLimitBase(base.base))
                Node.Stack(base.base, sub ?: base.below, sup ?: base.above) else Node.Scripts(base, sub, sup)
            else -> Node.Scripts(base, sub, sup)
        }

        private fun isLimitBase(n: Node) = n is Node.Sym && (n.kind == Kind.LARGE || (n.kind == Kind.FUNC && n.text in limitFunctions))

        private fun scripts(base: Node): Node {
            var sub: Node? = null
            var sup: Node? = null
            var b = base
            while (true) {
                skipSpaces()
                val c = peek()
                if (c == '_' && sub == null) { at++; sub = argument() }
                else if (c == '^' && sup == null) { at++; sup = argument() }
                else break
            }
            if (isLimitBase(b)) return Node.Stack(b, sub, sup)
            if (b is Node.Stack && isLimitBase(b.base)) return Node.Stack(b.base, sub ?: b.below, sup ?: b.above)
            if (b is Node.Scripts) { val inner = b; b = inner.base; sub = sub ?: inner.sub; sup = sup ?: inner.sup }
            return Node.Scripts(b, sub, sup)
        }

        /** One argument: a group, a command, or a single character. */
        fun argument(): Node {
            skipSpaces()
            val c = peek() ?: fail()
            if (c == '{') return group()
            if (c == '\\') return atom() ?: fail()
            at++
            return symbolFor(c)
        }

        fun group(): Node {
            if (peek() != '{') fail()
            at++
            val inner = row(stopAtCellEnd = false)
            if (peek() != '}') fail()
            at++
            return inner
        }

        fun rawGroup(): String {
            skipSpaces()
            if (peek() != '{') fail()
            var level = 0
            val out = StringBuilder()
            while (at < s.length) {
                val c = s[at++]
                if (c == '{') { level++; if (level == 1) continue }
                if (c == '}') { level--; if (level == 0) return out.toString() }
                out.append(c)
            }
            fail()
        }

        fun symbolFor(c: Char): Node = when {
            c.isLetter() -> Node.Sym(c.toString(), Kind.VAR)
            c.isDigit() || c == '.' -> Node.Sym(c.toString(), Kind.NUM)
            c in "+*" -> Node.Sym(if (c == '*') "∗" else "+", Kind.BIN)
            c == '-' -> Node.Sym("−", Kind.BIN)
            c in "=<>" -> Node.Sym(c.toString(), Kind.REL)
            c in "([" -> Node.Sym(c.toString(), Kind.OPEN)
            c in ")]" -> Node.Sym(c.toString(), Kind.CLOSE)
            c in ",;" -> Node.Sym(c.toString(), Kind.PUNCT)
            c == '~' -> Node.Space(0.33f)
            c == ':' -> Node.Sym(":", Kind.REL)
            c == '|' || c == '/' || c == '!' || c == '?' || c == '@' || c == '"' -> Node.Sym(c.toString(), Kind.ORD)
            c == '&' || c == '#' || c == '$' || c == '%' -> fail()
            else -> Node.Sym(c.toString(), Kind.ORD)
        }

        fun atom(): Node? {
            val c = peek() ?: return null
            if (c == '{') return group()
            if (c != '\\') {
                at++
                if (c.isDigit()) {
                    val start = at - 1
                    while (at < s.length && (s[at].isDigit() || (s[at] == '.' && at + 1 < s.length && s[at + 1].isDigit()))) at++
                    return Node.Sym(s.substring(start, at), Kind.NUM)
                }
                return symbolFor(c)
            }
            return command()
        }

        fun name(): String {
            if (peek() != '\\') fail()
            at++
            val c = peek() ?: fail()
            if (c.isLetter() && c.code < 128) {
                val start = at
                while (at < s.length && s[at].isLetter() && s[at].code < 128) at++
                return s.substring(start, at)
            }
            at++
            return c.toString()
        }

        fun delimiter(): String {
            skipSpaces()
            val c = peek() ?: fail()
            if (c == '\\') {
                val start = at
                val n = name()
                return delimiters["\\$n"] ?: delimiters[s.substring(start, at)] ?: fail()
            }
            at++
            return delimiters[c.toString()] ?: fail()
        }

        fun command(): Node? {
            val n = name()
            relations[n]?.let { return Node.Sym(it, Kind.REL) }
            binaries[n]?.let { return Node.Sym(it, Kind.BIN) }
            ordinary[n]?.let { return Node.Sym(it, if (n.length > 1 && n[0].isLowerCase() && it.length == 1 && Character.isLetter(it[0])) Kind.VAR else Kind.ORD) }
            largeOps[n]?.let { return Node.Sym(it, Kind.LARGE) }
            if (n in functions) return Node.Sym(n, Kind.FUNC)
            spaces[n]?.let { return Node.Space(it) }
            delimiters["\\$n"]?.let { d -> return Node.Sym(d, if (d in setOf("(", "[", "{", "⟨", "⌊", "⌈")) Kind.OPEN else if (d in setOf(")", "]", "}", "⟩", "⌋", "⌉")) Kind.CLOSE else Kind.ORD) }
            accents[n]?.let { mark -> return Node.Accent(argument(), mark) }
            return when (n) {
                "frac", "cfrac" -> Node.Frac(argument(), argument())
                "binom" -> Node.Fenced("(", Node.Frac(argument(), argument(), bar = false), ")")
                "sqrt" -> {
                    skipSpaces()
                    var index: Node? = null
                    if (peek() == '[') {
                        val close = s.indexOf(']', at)
                        if (close < 0) fail()
                        index = P(s.substring(at + 1, close)).let { sub -> sub.row(false).also { if (sub.at < sub.s.length) fail() } }
                        at = close + 1
                    }
                    Node.Sqrt(argument(), index)
                }
                "text", "textrm", "textnormal", "mbox", "textup", "texttt", "textsf" -> Node.Sym(rawGroup(), Kind.TEXT)
                "textbf" -> Node.Sym(rawGroup(), Kind.TEXT, bold = true)
                "textit", "emph" -> Node.Sym(rawGroup(), Kind.VAR)
                "mathrm", "mathsf", "mathtt", "mathup" -> Node.Sym(rawGroup().replace(Regex("\\\\[,;: ]"), " ").trim(), Kind.TEXT)
                "operatorname" -> {
                    if (peek() == '*') at++
                    Node.Sym(rawGroup().trim(), Kind.FUNC)
                }
                "mathit" -> Node.Sym(rawGroup(), Kind.VAR)
                "mathbf", "boldsymbol", "bm", "pmb" -> bolden(argument())
                "mathbb", "mathcal", "mathscr", "mathfrak" -> {
                    val raw = rawGroup().trim()
                    val mapped = raw.map { ch -> if (ch == ' ') "" else letterMap(ch, n) ?: ch.toString() }.joinToString("")
                    Node.Sym(mapped, Kind.ORD)
                }
                "left" -> {
                    val l = delimiter()
                    val body = row(stopAtCellEnd = false)
                    if (!s.startsWith("\\right", at)) fail()
                    at += 6
                    Node.Fenced(l, body, delimiter())
                }
                "big", "Big", "bigg", "Bigg", "bigm", "Bigm" -> Node.Sym(delimiter(), Kind.ORD)
                "begin" -> {
                    val env = rawGroup()
                    if (env !in environments) fail()
                    // A matrix's column spec (`{cc}` after `array`, already turned into matrix) is not here.
                    cells(env)
                }
                "overset", "stackrel" -> { val top = argument(); Node.Stack(argument(), null, top) }
                "underset" -> { val bottom = argument(); Node.Stack(argument(), bottom, null) }
                "underline" -> Node.Accent(argument(), "_", over = false)
                "substack" -> {
                    val g = rawGroup()
                    val sub = P(g)
                    sub.cells(null)
                }
                "pmod" -> Node.Row(listOf(Node.Space(0.5f), Node.Sym("(", Kind.OPEN), Node.Sym("mod", Kind.FUNC), Node.Space(0.33f), argument(), Node.Sym(")", Kind.CLOSE)))
                "pod" -> Node.Row(listOf(Node.Space(0.5f), Node.Sym("(", Kind.OPEN), argument(), Node.Sym(")", Kind.CLOSE)))
                "not" -> {
                    skipSpaces()
                    val next = argument()
                    if (next is Node.Sym) Node.Sym(when (next.text) { "=" -> "≠"; "∈" -> "∉"; "≡" -> "≢"; "⊂" -> "⊄"; "⊆" -> "⊈"; else -> next.text + "\u0338" }, Kind.REL) else fail()
                }
                "limits", "nolimits", "displaystyle", "textstyle", "scriptstyle", "nonumber", "notag", "relax", "strut" -> Node.Space(0f)
                "color" -> { rawGroup(); Node.Space(0f) }
                "textcolor", "colorbox" -> { rawGroup(); argument() }
                "hspace", "kern", "mkern", "mspace" -> { rawGroup(); Node.Space(0.33f) }
                "phantom", "hphantom", "vphantom" -> { argument(); Node.Space(0.5f) }
                else -> fail()
            }
        }

        private fun bolden(n: Node): Node = when (n) {
            is Node.Sym -> n.copy(bold = true)
            is Node.Row -> Node.Row(n.items.map(::bolden))
            is Node.Scripts -> Node.Scripts(bolden(n.base), n.sub, n.sup)
            is Node.Accent -> n.copy(body = bolden(n.body))
            else -> n
        }
    }

    val EMPTY: Node = Node.Row(emptyList())
}
