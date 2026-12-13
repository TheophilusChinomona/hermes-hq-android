package net.sitekings.hermeshq.ui.heads

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One element of the small SVG dialect [ThemeHeadSvg] writes. */
class SvgNode(val name: String, val attrs: Map<String, String>) {
    val children = mutableListOf<SvgNode>()
    var text = ""
    val classes: List<String> get() = (attrs["class"] ?: "").split(' ').filter { it.isNotEmpty() }
}

/**
 * Draws the SVG [ThemeHeadSvg] writes (upstream App/Heads/SVGMini.swift) on an Android canvas: g, path, rect, circle,
 * ellipse and text; transforms; clip paths; linear and radial gradients (bounding-box units); group opacity;
 * Gaussian-blur filters (a blur mask on each mark); stroke caps, joins and dashes; crisp edges. Anything else is
 * skipped. Pure drawing, any thread.
 */
object SvgMini {
    /** Which part of the picture to draw: all, all but the face (`dh-face`), the face alone, the still ground, or the moving body without its face. */
    enum class Parts { ALL, BODY, FACE, GROUND, MOVING }

    fun parse(svg: String): SvgNode? = runCatching {
        val parser = android.util.Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(svg))
        val stack = ArrayDeque<SvgNode>()
        var root: SvgNode? = null
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val attrs = (0 until parser.attributeCount).associate { parser.getAttributeName(it) to parser.getAttributeValue(it) }
                    val node = SvgNode(parser.name, attrs)
                    stack.lastOrNull()?.children?.add(node)
                    if (root == null) root = node
                    stack.addLast(node)
                }
                XmlPullParser.END_TAG -> stack.removeLast()
                XmlPullParser.TEXT -> stack.lastOrNull()?.let { it.text += parser.text }
            }
            event = parser.next()
        }
        root
    }.getOrNull()

    private data class Style(
        val fill: String = "#000",
        val stroke: String = "none",
        val strokeWidth: Float = 1f,
        val cap: Paint.Cap = Paint.Cap.BUTT,
        val join: Paint.Join = Paint.Join.MITER,
        val dash: FloatArray? = null,
        val crisp: Boolean = false,
        /** A blur on every mark under a filtered group, in pixels (0: none). */
        val blur: Float = 0f,
    ) {
        fun inherit(a: Map<String, String>): Style {
            var s = this
            a["fill"]?.let { s = s.copy(fill = it) }
            a["stroke"]?.let { s = s.copy(stroke = it) }
            a["stroke-width"]?.toFloatOrNull()?.let { s = s.copy(strokeWidth = it) }
            a["stroke-linecap"]?.let { s = s.copy(cap = if (it == "round") Paint.Cap.ROUND else if (it == "square") Paint.Cap.SQUARE else Paint.Cap.BUTT) }
            a["stroke-linejoin"]?.let { s = s.copy(join = if (it == "round") Paint.Join.ROUND else if (it == "bevel") Paint.Join.BEVEL else Paint.Join.MITER) }
            a["stroke-dasharray"]?.let { v -> s = s.copy(dash = numbers(v).map { it.toFloat() }.toFloatArray().takeIf { it.isNotEmpty() }) }
            a["shape-rendering"]?.let { s = s.copy(crisp = it == "crispEdges") }
            return s
        }
    }

    private class Renderer(root: SvgNode, val parts: Parts) {
        val defs = HashMap<String, SvgNode>()
        init { index(root) }
        private fun index(n: SvgNode) { n.attrs["id"]?.let { defs[it] = n }; n.children.forEach(::index) }
    }

    private val skipped = setOf("defs", "clipPath", "linearGradient", "radialGradient", "filter", "stop", "title")

    /** Draws [root] (a 1024-unit viewBox) into [canvas] over a [side]-pixel square at the origin, y down. */
    fun draw(root: SvgNode, canvas: Canvas, side: Float, parts: Parts = Parts.ALL) {
        val r = Renderer(root, parts)
        canvas.save()
        canvas.scale(side / 1024f, side / 1024f)
        for (child in root.children) draw(child, r, canvas, Style(), face = false, body = false)
        canvas.restore()
    }

    private fun wants(parts: Parts, face: Boolean, body: Boolean): Boolean = when (parts) {
        Parts.ALL -> true
        Parts.FACE -> face
        Parts.BODY -> !face
        Parts.GROUND -> !face && !body
        Parts.MOVING -> !face && body
    }

    private fun drawsAnything(node: SvgNode, parts: Parts, inFace: Boolean, inBody: Boolean): Boolean {
        if (node.name in skipped) return false
        val face = inFace || "dh-face" in node.classes
        val body = inBody || "dh-body" in node.classes
        if (node.name == "g" || node.name == "svg") return node.children.any { drawsAnything(it, parts, face, body) }
        return wants(parts, face, body)
    }

    private fun draw(node: SvgNode, r: Renderer, canvas: Canvas, parent: Style, face: Boolean, body: Boolean) {
        if (node.name in skipped) return
        val isFace = face || "dh-face" in node.classes
        val isBody = body || "dh-body" in node.classes
        if (r.parts != Parts.ALL && !drawsAnything(node, r.parts, face, body)) return
        var style = parent.inherit(node.attrs)
        val saved = canvas.save()
        try {
            node.attrs["transform"]?.let { canvas.concat(transform(it)) }
            reference(node.attrs["clip-path"])?.let { r.defs[it] }?.let { canvas.clipPath(clipPath(it)) }
            val opacity = node.attrs["opacity"]?.toFloatOrNull() ?: 1f
            val sigma = reference(node.attrs["filter"])?.let { r.defs[it] }?.children
                ?.firstOrNull { it.name == "feGaussianBlur" }?.attrs?.get("stdDeviation")?.toFloatOrNull()
            if (sigma != null && sigma > 0) {
                // The blur in device pixels: the filter's units under the canvas's scale.
                val m = canvas.matrix
                val v = FloatArray(9).also { m.getValues(it) }
                val scale = sqrt(abs(v[Matrix.MSCALE_X] * v[Matrix.MSCALE_Y] - v[Matrix.MSKEW_X] * v[Matrix.MSKEW_Y]))
                style = style.copy(blur = max(0.5f, sigma * scale * 1.7f))
            }
            if (opacity < 1f) canvas.saveLayerAlpha(null, (opacity.coerceIn(0f, 1f) * 255).toInt())
            when (node.name) {
                "g", "svg" -> node.children.forEach { draw(it, r, canvas, style, isFace, isBody) }
                "text" -> if (wants(r.parts, isFace, isBody)) drawText(node, canvas, style)
                else -> if (wants(r.parts, isFace, isBody)) shape(node)?.let { paint(it, canvas, style, r) }
            }
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    private fun number(node: SvgNode, key: String, fallback: Float = 0f): Float = node.attrs[key]?.toFloatOrNull() ?: fallback

    internal fun pathData(d: String): Path = PathParser().parsePathString(d).toPath().asAndroidPath()

    private fun shape(node: SvgNode): Path? = when (node.name) {
        "path" -> node.attrs["d"]?.takeIf { it.isNotEmpty() }?.let { runCatching { pathData(it) }.getOrNull() }
        "rect" -> {
            val w = number(node, "width")
            val h = number(node, "height")
            if (w <= 0 || h <= 0) null else {
                var rx = node.attrs["rx"]?.toFloatOrNull()
                var ry = node.attrs["ry"]?.toFloatOrNull()
                if (rx == null) rx = ry
                if (ry == null) ry = rx
                val cw = min(max(rx ?: 0f, 0f), w / 2)
                val ch = min(max(ry ?: 0f, 0f), h / 2)
                val rect = RectF(number(node, "x"), number(node, "y"), number(node, "x") + w, number(node, "y") + h)
                Path().apply { if (cw > 0 && ch > 0) addRoundRect(rect, cw, ch, Path.Direction.CW) else addRect(rect, Path.Direction.CW) }
            }
        }
        "circle" -> {
            val rr = number(node, "r")
            if (rr <= 0) null else Path().apply { addCircle(number(node, "cx"), number(node, "cy"), rr, Path.Direction.CW) }
        }
        "ellipse" -> {
            val rx = number(node, "rx")
            val ry = number(node, "ry")
            if (rx <= 0 || ry <= 0) null
            else Path().apply { addOval(RectF(number(node, "cx") - rx, number(node, "cy") - ry, number(node, "cx") + rx, number(node, "cy") + ry), Path.Direction.CW) }
        }
        else -> null
    }

    private fun basePaint(style: Style): Paint = Paint().apply {
        isAntiAlias = !style.crisp
        if (style.blur > 0) maskFilter = BlurMaskFilter(style.blur, BlurMaskFilter.Blur.NORMAL)
    }

    private fun paint(path: Path, canvas: Canvas, style: Style, r: Renderer) {
        if (style.fill != "none") {
            val gradient = reference(style.fill)?.let { r.defs[it] }
            val p = basePaint(style).apply { this.style = Paint.Style.FILL }
            if (gradient != null) {
                val box = RectF().also { path.computeBounds(it, true) }
                shader(gradient, box)?.let { p.shader = it; canvas.drawPath(path, p) }
            } else color(style.fill)?.let { p.color = it; canvas.drawPath(path, p) }
        }
        if (style.stroke != "none" && style.strokeWidth > 0) {
            val c = color(style.stroke) ?: return
            val p = basePaint(style).apply {
                this.style = Paint.Style.STROKE
                color = c
                strokeWidth = style.strokeWidth
                strokeCap = style.cap
                strokeJoin = style.join
                strokeMiter = 4f
                style.dash?.let { d -> if (d.size >= 2) pathEffect = DashPathEffect(if (d.size % 2 == 0) d else d + d, 0f) }
            }
            canvas.drawPath(path, p)
        }
    }

    /** A gradient in bounding-box units: drawn in a unit square, then stretched over [box] (as upstream does). */
    private fun shader(node: SvgNode, box: RectF): Shader? {
        val stops = node.children.filter { it.name == "stop" }
        if (stops.isEmpty() || box.width() <= 0 || box.height() <= 0) return null
        val colours = stops.map { s -> color(s.attrs["stop-color"] ?: "#000", s.attrs["stop-opacity"]?.toFloatOrNull() ?: 1f) ?: 0 }.toIntArray()
        val at = stops.map { number(it, "offset") }.toFloatArray()
        val shader = if (node.name == "linearGradient") {
            LinearGradient(number(node, "x1"), number(node, "y1"), number(node, "x2", 1f), number(node, "y2"), colours, at, Shader.TileMode.CLAMP)
        } else {
            RadialGradient(number(node, "cx", 0.5f), number(node, "cy", 0.5f), max(number(node, "r", 0.5f), 1e-4f), colours, at, Shader.TileMode.CLAMP)
        }
        shader.setLocalMatrix(Matrix().apply { setScale(box.width(), box.height()); postTranslate(box.left, box.top) })
        return shader
    }

    private fun clipPath(node: SvgNode): Path {
        val out = Path()
        fun add(child: SvgNode, t: Matrix) {
            val local = Matrix(t).apply { child.attrs["transform"]?.let { preConcat(transform(it)) } }
            if (child.name == "g") { child.children.forEach { add(it, local) }; return }
            shape(child)?.let { p -> p.transform(local); out.addPath(p) }
        }
        node.children.forEach { add(it, Matrix()) }
        return out
    }

    private fun drawText(node: SvgNode, canvas: Canvas, style: Style) {
        val text = node.text
        if (text.isEmpty()) return
        val size = number(node, "font-size", 16f)
        val emoji = node.attrs["font-family"] == null
        val p = basePaint(style).apply {
            textSize = size
            typeface = if (emoji) Typeface.DEFAULT else Typeface.create(Typeface.SANS_SERIF, if (number(node, "font-weight", 400f) >= 700) Typeface.BOLD else Typeface.NORMAL)
            color = if (emoji) android.graphics.Color.BLACK else color(style.fill) ?: android.graphics.Color.BLACK
            node.attrs["letter-spacing"]?.toFloatOrNull()?.let { letterSpacing = it / size }
            textAlign = when (node.attrs["text-anchor"]) { "middle" -> Paint.Align.CENTER; "end" -> Paint.Align.RIGHT; else -> Paint.Align.LEFT }
        }
        var y = number(node, "y")
        if (node.attrs["dominant-baseline"] == "central") {
            val fm = p.fontMetrics
            y += (-fm.ascent - fm.descent) / 2
        }
        canvas.drawText(text, number(node, "x"), y, p)
    }

    private fun reference(value: String?): String? =
        value?.takeIf { it.startsWith("url(#") && it.endsWith(")") }?.substring(5, value.length - 1)

    /** `#RGB` or `#RRGGBB` as ARGB, null for anything else. */
    fun color(value: String, alpha: Float = 1f): Int? {
        if (!value.startsWith("#")) return null
        var hex = value.substring(1)
        if (hex.length == 3) hex = hex.map { "$it$it" }.joinToString("")
        if (hex.length != 6) return null
        val v = hex.toIntOrNull(16) ?: return null
        return ((alpha.coerceIn(0f, 1f) * 255).toInt() shl 24) or v
    }

    fun numbers(text: String): List<Double> {
        val out = mutableListOf<Double>()
        val current = StringBuilder()
        fun flush() { current.toString().toDoubleOrNull()?.let(out::add); current.clear() }
        for (ch in text) {
            when {
                ch == '-' && current.isNotEmpty() && current.last() != 'e' -> { flush(); current.append('-') }
                ch == ' ' || ch == ',' -> flush()
                else -> current.append(ch)
            }
        }
        flush()
        return out
    }

    /** An SVG transform list as one matrix (each step applies inside the previous ones). */
    fun transform(text: String): Matrix {
        val result = Matrix()
        var rest = text
        while (true) {
            val open = rest.indexOf('(')
            val close = rest.indexOf(')')
            if (open < 0 || close < open) break
            val name = rest.substring(0, open).trim()
            val args = numbers(rest.substring(open + 1, close)).map { it.toFloat() }
            rest = rest.substring(close + 1)
            val step = Matrix()
            when (name) {
                "translate" -> step.setTranslate(args.getOrElse(0) { 0f }, args.getOrElse(1) { 0f })
                "scale" -> step.setScale(args.getOrElse(0) { 1f }, args.getOrElse(1) { args.getOrElse(0) { 1f } })
                "rotate" -> if (args.size >= 3) step.setRotate(args[0], args[1], args[2]) else step.setRotate(args.getOrElse(0) { 0f })
                "matrix" -> if (args.size == 6) step.setValues(floatArrayOf(args[0], args[2], args[4], args[1], args[3], args[5], 0f, 0f, 1f))
            }
            result.preConcat(step)
        }
        return result
    }
}
