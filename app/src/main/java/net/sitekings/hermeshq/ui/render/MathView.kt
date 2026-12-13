package net.sitekings.hermeshq.ui.render

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.sitekings.hermeshq.chat.render.MathTex
import net.sitekings.hermeshq.chat.render.MathTex.Kind
import net.sitekings.hermeshq.chat.render.MathTex.Node
import net.sitekings.hermeshq.chat.render.MathText
import kotlin.math.max

/**
 * A formula set the way a book sets it (upstream `MathTypeset`, which hands the TeX to SwiftMath): every piece is a
 * box with a width, a height above the baseline and a depth below, drawn in the serif. Pixels throughout.
 */
abstract class MathBox {
    abstract val width: Float
    abstract val ascent: Float
    abstract val descent: Float
    val height get() = ascent + descent
    /** Draws with the baseline's left end at ([x], [y]). */
    abstract fun DrawScope.paint(x: Float, y: Float)
    fun draw(scope: DrawScope, x: Float, y: Float) = with(scope) { paint(x, y) }
}

private class GlyphBox(val layout: TextLayoutResult, val kind: Kind?) : MathBox() {
    private val baseline = layout.firstBaseline
    override val width = layout.size.width.toFloat()
    override val ascent = baseline
    override val descent = layout.size.height - baseline
    override fun DrawScope.paint(x: Float, y: Float) { drawText(layout, topLeft = Offset(x, y - baseline)) }
}

private class SpaceBox(override val width: Float) : MathBox() {
    override val ascent = 0f
    override val descent = 0f
    override fun DrawScope.paint(x: Float, y: Float) {}
}

private class RowBox(val items: List<Pair<Float, MathBox>>) : MathBox() {
    override val width = items.lastOrNull()?.let { it.first + it.second.width } ?: 0f
    override val ascent = items.maxOfOrNull { it.second.ascent } ?: 0f
    override val descent = items.maxOfOrNull { it.second.descent } ?: 0f
    override fun DrawScope.paint(x: Float, y: Float) { for ((dx, b) in items) b.draw(this, x + dx, y) }
}

/** Boxes placed at offsets from the baseline's left end (dy down positive). */
private class Placed(override val width: Float, override val ascent: Float, override val descent: Float,
                     val parts: List<Triple<Float, Float, MathBox>>, val extra: DrawScope.(Float, Float) -> Unit = { _, _ -> }) : MathBox() {
    override fun DrawScope.paint(x: Float, y: Float) {
        for ((dx, dy, b) in parts) b.draw(this, x + dx, y + dy)
        extra(x, y)
    }
}

/** Lays a [Node] out as boxes with the given measurer, ink and size. */
class MathTypesetter(private val measurer: TextMeasurer, private val color: Color, private val fontPx: Float, private val density: Float) {
    private class Style(val scale: Float, val display: Boolean, val script: Int)

    private fun px2sp(px: Float): TextUnit = (px / density).sp

    private fun glyph(text: String, size: Float, italic: Boolean = false, bold: Boolean = false, upright: Boolean = false, kind: Kind? = null): GlyphBox {
        val style = TextStyle(
            color = color, fontSize = px2sp(size), fontFamily = if (upright && kind == Kind.TEXT) FontFamily.Default else FontFamily.Serif,
            fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        )
        return GlyphBox(measurer.measure(AnnotatedString(text), style, softWrap = false, maxLines = 1), kind)
    }

    fun layout(node: Node, display: Boolean): MathBox = box(node, Style(1f, display, 0))

    private fun em(s: Style) = fontPx * s.scale
    private fun axis(s: Style) = em(s) * 0.25f
    private fun rule(s: Style) = max(1f, em(s) * 0.055f)
    private fun smaller(s: Style) = Style(max(0.5f, s.scale * if (s.script == 0) 0.72f else 0.8f), false, s.script + 1)
    private fun fracStyle(s: Style) = if (s.display) Style(s.scale, false, s.script) else smaller(s)

    private fun box(node: Node, s: Style): MathBox = when (node) {
        is Node.Row -> row(node.items, s)
        is Node.Sym -> sym(node, s)
        is Node.Space -> SpaceBox(node.em * em(s))
        is Node.Frac -> frac(node, s)
        is Node.Sqrt -> sqrt(node, s)
        is Node.Scripts -> scripts(node, s)
        is Node.Stack -> stack(node, s)
        is Node.Fenced -> fenced(node, s)
        is Node.Matrix -> matrix(node, s)
        is Node.Accent -> accent(node, s)
    }

    private fun sym(n: Node.Sym, s: Style): MathBox = when (n.kind) {
        Kind.VAR -> glyph(n.text, em(s), italic = !n.bold && n.text.length == 1 && n.text[0].isLetter() || n.text.length > 1 && !n.bold, bold = n.bold)
        Kind.LARGE -> glyph(n.text, em(s) * if (s.display) 1.55f else 1.15f, kind = Kind.LARGE)
        Kind.TEXT -> glyph(n.text, em(s), bold = n.bold, upright = true, kind = Kind.TEXT)
        else -> glyph(n.text, em(s), bold = n.bold, kind = n.kind)
    }

    private fun kindOf(n: Node): Kind = when (n) {
        is Node.Sym -> n.kind
        is Node.Scripts -> kindOf(n.base)
        is Node.Stack -> kindOf(n.base)
        is Node.Fenced -> Kind.ORD
        else -> Kind.ORD
    }

    private fun row(items: List<Node>, s: Style): MathBox {
        val placed = ArrayList<Pair<Float, MathBox>>()
        var x = 0f
        var prev: Kind? = null
        val e = em(s)
        for ((i, n) in items.withIndex()) {
            var k = kindOf(n)
            // A binary sign at the start or after an operator or opening is a plain sign (−x, (−1)).
            if (k == Kind.BIN && (prev == null || prev == Kind.BIN || prev == Kind.REL || prev == Kind.OPEN || prev == Kind.PUNCT)) k = Kind.ORD
            val gap = if (s.script > 0 || prev == null || n is Node.Space || items.getOrNull(i - 1) is Node.Space) 0f else when {
                k == Kind.REL && prev != Kind.REL && prev != Kind.OPEN -> 5f / 18 * e
                prev == Kind.REL && k != Kind.REL && k != Kind.CLOSE && k != Kind.PUNCT -> 5f / 18 * e
                k == Kind.BIN || prev == Kind.BIN -> 4f / 18 * e
                prev == Kind.PUNCT -> 3f / 18 * e
                k == Kind.FUNC && prev != Kind.OPEN -> 3f / 18 * e
                (prev == Kind.FUNC || prev == Kind.LARGE) && k != Kind.OPEN && k != Kind.PUNCT && k != Kind.CLOSE -> 3f / 18 * e
                k == Kind.LARGE && prev != Kind.OPEN -> 3f / 18 * e
                else -> 0f
            }
            x += gap
            val b = box(n, s)
            placed += x to b
            x += b.width
            prev = k
        }
        return RowBox(placed)
    }

    private fun frac(n: Node.Frac, s: Style): MathBox {
        val inner = fracStyle(s)
        val num = box(n.num, inner)
        val den = box(n.den, inner)
        val pad = em(s) * 0.12f
        val w = max(num.width, den.width) + pad * 2
        val a = axis(s)
        val t = if (n.bar) rule(s) else 0f
        val gap = em(s) * if (s.display) 0.2f else 0.12f
        val numY = -(a + t / 2 + gap + num.descent)
        val denY = -a + t / 2 + gap + den.ascent
        return Placed(w, -numY + num.ascent, denY + den.descent,
            listOf(Triple((w - num.width) / 2, numY, num), Triple((w - den.width) / 2, denY, den))) { x, y ->
            if (n.bar) drawLine(color, Offset(x + pad * 0.5f, y - a), Offset(x + w - pad * 0.5f, y - a), t)
        }
    }

    private fun sqrt(n: Node.Sqrt, s: Style): MathBox {
        val body = box(n.body, s)
        val e = em(s)
        val t = rule(s)
        val gap = e * 0.12f
        val top = body.ascent + gap + t
        val bottom = body.descent + e * 0.05f
        val sign = e * 0.6f
        val index = n.index?.let { box(it, smaller(smaller(s))) }
        val lead = max(0f, (index?.width ?: 0f) - sign * 0.5f)
        val w = lead + sign + body.width + e * 0.1f
        val parts = ArrayList<Triple<Float, Float, MathBox>>()
        parts += Triple(lead + sign, 0f, body)
        if (index != null) parts += Triple(0f, -(top * 0.5f) - index.descent, index)
        return Placed(w, top + t, bottom, parts) { x, y ->
            val p = Path().apply {
                moveTo(x + lead, y - (top - bottom) * 0.35f)
                lineTo(x + lead + sign * 0.3f, y - (top - bottom) * 0.45f)
                lineTo(x + lead + sign * 0.55f, y + bottom)
                lineTo(x + lead + sign, y - top)
                lineTo(x + w, y - top)
            }
            drawPath(p, color, style = Stroke(width = t * 1.1f))
        }
    }

    private fun scripts(n: Node.Scripts, s: Style): MathBox {
        val base = box(n.base, s)
        val small = smaller(s)
        val sup = n.sup?.let { box(it, small) }
        val sub = n.sub?.let { box(it, small) }
        val e = em(s)
        var supY = 0f
        var subY = 0f
        if (sup != null) supY = -max(e * 0.4f, base.ascent - sup.ascent * 0.45f).coerceAtMost(base.ascent + 0f).coerceAtLeast(e * 0.38f)
        if (sub != null) subY = max(e * 0.18f, base.descent * 0.5f + sub.ascent * 0.4f)
        if (sup != null && sub != null) {
            val clash = (subY - sub.ascent) - (supY + sup.descent)
            if (clash < e * 0.1f) { val push = (e * 0.1f - clash) / 2; supY -= push; subY += push }
        }
        val italicKern = if (n.base is Node.Sym && (n.base as Node.Sym).kind == Kind.VAR) e * 0.04f else 0f
        val x = base.width + e * 0.03f
        val parts = ArrayList<Triple<Float, Float, MathBox>>()
        parts += Triple(0f, 0f, base)
        sup?.let { parts += Triple(x + italicKern, supY, it) }
        sub?.let { parts += Triple(x - italicKern * 0.5f, subY, it) }
        val w = x + max(sup?.width?.plus(italicKern) ?: 0f, sub?.width ?: 0f) + e * 0.05f
        val asc = max(base.ascent, sup?.let { -supY + it.ascent } ?: 0f)
        val desc = max(base.descent, sub?.let { subY + it.descent } ?: 0f)
        return Placed(w, asc, desc, parts)
    }

    private fun stack(n: Node.Stack, s: Style): MathBox {
        val isLimit = n.base is Node.Sym && ((n.base as Node.Sym).kind == Kind.LARGE || (n.base as Node.Sym).kind == Kind.FUNC)
        if (isLimit && !s.display) return scripts(Node.Scripts(n.base, n.below, n.above), s)
        val base = box(n.base, s)
        val small = smaller(s)
        val above = n.above?.let { box(it, small) }
        val below = n.below?.let { box(it, small) }
        val gap = em(s) * 0.12f
        val w = maxOf(base.width, above?.width ?: 0f, below?.width ?: 0f)
        val parts = ArrayList<Triple<Float, Float, MathBox>>()
        parts += Triple((w - base.width) / 2, 0f, base)
        var asc = base.ascent
        var desc = base.descent
        if (above != null) {
            val y = -(base.ascent + gap + above.descent)
            parts += Triple((w - above.width) / 2, y, above)
            asc = -y + above.ascent
        }
        if (below != null) {
            val y = base.descent + gap + below.ascent
            parts += Triple((w - below.width) / 2, y, below)
            desc = y + below.descent
        }
        return Placed(w, asc, desc, parts)
    }

    private fun fenced(n: Node.Fenced, s: Style): MathBox {
        val body = box(n.body, s)
        val e = em(s)
        val a = axis(s)
        // Delimiters reach as far above the axis as below it, around the body.
        val half = max(max(body.ascent - a, body.descent + a), e * 0.5f) + e * 0.08f
        val small = half <= e * 0.62f
        val left = delimiter(n.left, half, s, small)
        val right = delimiter(n.right, half, s, small)
        val pad = if (n.left.isEmpty() && n.right.isEmpty()) 0f else e * 0.04f
        val parts = ArrayList<Triple<Float, Float, MathBox>>()
        var x = 0f
        left?.let { parts += Triple(0f, 0f, it); x += it.width + pad }
        parts += Triple(x, 0f, body)
        x += body.width
        right?.let { parts += Triple(x + pad, 0f, it); x += pad + it.width }
        return Placed(x, maxOf(body.ascent, left?.ascent ?: 0f, right?.ascent ?: 0f), maxOf(body.descent, left?.descent ?: 0f, right?.descent ?: 0f), parts)
    }

    /** A delimiter tall enough for its contents: the font's own glyph at text height, drawn strokes when taller. */
    private fun delimiter(d: String, half: Float, s: Style, small: Boolean): MathBox? {
        if (d.isEmpty()) return null
        val e = em(s)
        if (small || d !in setOf("(", ")", "[", "]", "{", "}", "|", "‖", "⟨", "⟩", "⌊", "⌋", "⌈", "⌉")) {
            if (small) return glyph(d, e)
            val g = glyph(d, e)
            val k = (half * 2) / max(1f, g.height)
            return Placed(g.width, half + axis(s), half - axis(s), emptyList()) { x, y ->
                scale(1f, k, pivot = Offset(x, y - axis(s))) { g.draw(this, x, y - axis(s) + (g.ascent - g.descent) / 2) }
            }
        }
        val t = rule(s) * 1.15f
        val w = when (d) { "(", ")" -> e * 0.38f + half * 0.06f; "{", "}" -> e * 0.45f; "|" -> e * 0.3f; "‖" -> e * 0.45f; else -> e * 0.36f }
        val a = axis(s)
        return Placed(w, half + a, half - a, emptyList()) { x, y ->
            val top = y - a - half
            val bot = y - a + half
            val mid = y - a
            val l = x + w * 0.2f
            val r = x + w * 0.8f
            val p = Path()
            when (d) {
                "(" -> { p.moveTo(r, top); p.cubicTo(l - w * 0.1f, top + half * 0.35f, l - w * 0.1f, bot - half * 0.35f, r, bot) }
                ")" -> { p.moveTo(l, top); p.cubicTo(r + w * 0.1f, top + half * 0.35f, r + w * 0.1f, bot - half * 0.35f, l, bot) }
                "[", "⌊", "⌈" -> { if (d != "⌊") { p.moveTo(r, top); p.lineTo(l, top) } else p.moveTo(l, top); p.lineTo(l, bot); if (d != "⌈") p.lineTo(r, bot) }
                "]", "⌋", "⌉" -> { if (d != "⌋") { p.moveTo(l, top); p.lineTo(r, top) } else p.moveTo(r, top); p.lineTo(r, bot); if (d != "⌉") p.lineTo(l, bot) }
                "|" -> { p.moveTo(x + w / 2, top); p.lineTo(x + w / 2, bot) }
                "‖" -> { p.moveTo(x + w * 0.3f, top); p.lineTo(x + w * 0.3f, bot); p.moveTo(x + w * 0.7f, top); p.lineTo(x + w * 0.7f, bot) }
                "⟨" -> { p.moveTo(r, top); p.lineTo(l, mid); p.lineTo(r, bot) }
                "⟩" -> { p.moveTo(l, top); p.lineTo(r, mid); p.lineTo(l, bot) }
                "{" -> {
                    val c = x + w * 0.5f
                    p.moveTo(r, top); p.quadraticTo(c, top, c, top + half * 0.2f); p.lineTo(c, mid - half * 0.2f)
                    p.quadraticTo(c, mid, l, mid); p.quadraticTo(c, mid, c, mid + half * 0.2f); p.lineTo(c, bot - half * 0.2f)
                    p.quadraticTo(c, bot, r, bot)
                }
                "}" -> {
                    val c = x + w * 0.5f
                    p.moveTo(l, top); p.quadraticTo(c, top, c, top + half * 0.2f); p.lineTo(c, mid - half * 0.2f)
                    p.quadraticTo(c, mid, r, mid); p.quadraticTo(c, mid, c, mid + half * 0.2f); p.lineTo(c, bot - half * 0.2f)
                    p.quadraticTo(c, bot, l, bot)
                }
            }
            drawPath(p, color, style = Stroke(width = t))
        }
    }

    private fun matrix(n: Node.Matrix, s: Style): MathBox {
        val cellStyle = if (n.grid == Node.Grid.MATRIX) Style(s.scale, false, s.script) else Style(s.scale, s.display, s.script)
        val cells = n.rows.map { r -> r.map { box(it, cellStyle) } }
        val cols = cells.maxOfOrNull { it.size } ?: 0
        val e = em(s)
        val colW = (0 until cols).map { c -> cells.maxOf { it.getOrNull(c)?.width ?: 0f } }
        val gapAfter = (0 until cols).map { c ->
            when (n.grid) {
                Node.Grid.ALIGNED -> if (c % 2 == 0) 0f else e * 1.2f
                Node.Grid.CASES -> e * 1.0f
                else -> e * 0.9f
            }
        }
        val rowGap = e * if (n.grid == Node.Grid.MATRIX) 0.3f else 0.35f
        val rowsAsc = cells.map { r -> max(r.maxOfOrNull { it.ascent } ?: 0f, e * 0.7f) }
        val rowsDesc = cells.map { r -> max(r.maxOfOrNull { it.descent } ?: 0f, e * 0.25f) }
        val total = rowsAsc.sum() + rowsDesc.sum() + rowGap * max(0, cells.size - 1)
        val parts = ArrayList<Triple<Float, Float, MathBox>>()
        val a = axis(s)
        var y = -(total / 2) - a
        val width = colW.sum() + gapAfter.dropLast(1).sum()
        for ((ri, r) in cells.withIndex()) {
            y += rowsAsc[ri]
            var x = 0f
            for (c in 0 until cols) {
                val b = r.getOrNull(c)
                if (b != null) {
                    val dx = when (n.grid) {
                        Node.Grid.ALIGNED -> if (c % 2 == 0) colW[c] - b.width else 0f
                        Node.Grid.CASES -> 0f
                        else -> (colW[c] - b.width) / 2
                    }
                    parts += Triple(x + dx, y, b)
                }
                x += colW[c] + gapAfter[c]
            }
            y += rowsDesc[ri] + rowGap
        }
        if (n.grid == Node.Grid.GATHER) {
            // One centred column.
            return Placed(width, total / 2 + a, total / 2 - a, parts)
        }
        return Placed(width, total / 2 + a, total / 2 - a, parts)
    }

    private fun accent(n: Node.Accent, s: Style): MathBox {
        val body = box(n.body, s)
        val e = em(s)
        val t = rule(s)
        if (!n.over) {
            val y = body.descent + e * 0.08f
            return Placed(body.width, body.ascent, y + t, listOf(Triple(0f, 0f, body))) { x, by ->
                drawLine(color, Offset(x, by + y), Offset(x + body.width, by + y), t)
            }
        }
        val top = body.ascent + e * 0.08f
        return when (n.mark) {
            "‾" -> Placed(body.width, top + t * 2, body.descent, listOf(Triple(0f, 0f, body))) { x, y ->
                drawLine(color, Offset(x + e * 0.03f, y - top - t), Offset(x + body.width, y - top - t), t)
            }
            "→" -> {
                val h = e * 0.22f
                Placed(max(body.width, e * 0.5f), top + h, body.descent, listOf(Triple(0f, 0f, body))) { x, y ->
                    val ay = y - top - h / 2
                    val w = max(body.width, e * 0.5f)
                    drawLine(color, Offset(x + e * 0.05f, ay), Offset(x + w, ay), t)
                    drawLine(color, Offset(x + w - h * 0.6f, ay - h * 0.45f), Offset(x + w, ay), t)
                    drawLine(color, Offset(x + w - h * 0.6f, ay + h * 0.45f), Offset(x + w, ay), t)
                }
            }
            else -> {
                val mark = glyph(n.mark, e)
                val lift = top - mark.ascent * 0.55f
                Placed(max(body.width, mark.width), top + mark.ascent * 0.5f, body.descent,
                    listOf(Triple(max(0f, (mark.width - body.width) / 2), 0f, body),
                        Triple(max(0f, (body.width - mark.width) / 2) + e * 0.04f, -lift, mark)))
            }
        }
    }
}

/** The rule the reply follows: typeset a structured formula; else its readable text; else (null) its TeX source. */
fun mathTree(source: String, block: Boolean): Node? = if (block || MathTex.needsTypesetting(source)) MathTex.parse(source) else null

/** Readable formula text in the serif, a lone letter italic (a variable), names and digits upright. */
fun readableMath(text: String, base: SpanStyle): AnnotatedString = buildAnnotatedString {
    withStyle(base.copy(fontFamily = FontFamily.Serif)) {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c.isLetter()) {
                var j = i
                while (j < text.length && text[j].isLetter()) j++
                val word = text.substring(i, j)
                if (word.length == 1 && c.code < 0x2100) withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(word) } else append(word)
                i = j
            } else { append(c); i++ }
        }
    }
}

/** A typeset formula as a fixed-size canvas (for inline placeholders and display blocks). */
@Composable
fun MathCanvas(box: MathBox, modifier: Modifier = Modifier) {
    val d = LocalDensity.current
    Canvas(modifier.size(with(d) { box.width.toDp() }, with(d) { box.height.toDp() })) {
        translate(0f, 0f) { box.draw(this, 0f, box.ascent) }
    }
}

@Composable
fun rememberMathBox(tree: Node?, color: Color, fontSize: TextUnit, display: Boolean): MathBox? {
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val d = LocalDensity.current
    return remember(tree, color, fontSize, display, d.density) {
        tree?.let { runCatching { MathTypesetter(measurer, color, with(d) { fontSize.toPx() }, d.density).layout(it, display) }.getOrNull() }
    }
}

/**
 * A display formula on its own paragraph (upstream math attachment centred in its own paragraph): typeset and
 * centred, scrolling sideways when wider than the bubble; readable text when the typesetter can't; else its TeX in a
 * code block with no language label.
 */
@Composable
fun MathBlock(source: String, color: Color, fontSize: TextUnit) {
    val tree = remember(source) { mathTree(source, block = true) }
    val box = rememberMathBox(tree, color, fontSize * 1.12f, display = true)
    if (box != null) {
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp).semantics { contentDescription = "Formula: $source" },
            contentAlignment = Alignment.Center) {
            MathCanvas(box)
        }
        return
    }
    val readable = remember(source) { MathText.readable(source, block = true) }
    if (readable != null) {
        Text(readableMath(readable, SpanStyle(color = color, fontSize = fontSize)), Modifier.fillMaxWidth().padding(vertical = 4.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    } else {
        net.sitekings.hermeshq.ui.CodeBlock("", source)
    }
}

fun inlineMathId(index: Int) = "hq-math-$index"

/**
 * Words with their formulas: a structured inline formula is typeset in place (a placeholder the size of the set
 * formula, centred on the line's maths axis), the rest already readable text in [text].
 */
@Composable
fun InlineMathText(text: AnnotatedString, style: TextStyle, formulas: List<MathText.Taken>, modifier: Modifier = Modifier) {
    if (formulas.isEmpty()) { Text(text, style = style, modifier = modifier); return }
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val d = LocalDensity.current
    val color = style.color
    val content = remember(formulas, color, style.fontSize, d.density, d.fontScale) {
        val px = with(d) { style.fontSize.toPx() }
        val typesetter = MathTypesetter(measurer, color, px, d.density)
        buildMap {
            formulas.forEachIndexed { i, f ->
                val tree = mathTree(f.source, f.block) ?: return@forEachIndexed
                val box = runCatching { typesetter.layout(tree, display = false) }.getOrNull() ?: return@forEachIndexed
                val axis = px * 0.25f
                val half = max(box.ascent - axis, box.descent + axis)
                val h = half * 2
                put(inlineMathId(i), androidx.compose.foundation.text.InlineTextContent(
                    androidx.compose.ui.text.Placeholder(with(d) { box.width.toSp() }, with(d) { h.toSp() },
                        androidx.compose.ui.text.PlaceholderVerticalAlign.TextCenter),
                ) {
                    Canvas(Modifier.size(with(d) { box.width.toDp() }, with(d) { h.toDp() }).semantics { contentDescription = "Formula: ${f.source}" }) {
                        box.draw(this, 0f, half + axis)
                    }
                })
            }
        }
    }
    Text(text, style = style, modifier = modifier, inlineContent = content)
}
