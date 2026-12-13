package net.sitekings.hermeshq.ui.render

import android.content.ClipData
import android.content.Context
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.chat.render.MRect
import net.sitekings.hermeshq.chat.render.MermaidDiagram
import net.sitekings.hermeshq.chat.render.MermaidLayout
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.attachments.MediaIntents
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQContextMenuBox
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQSegments
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.combinedTap
import net.sitekings.hermeshq.ui.kit.tap
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The diagram's colours (upstream MermaidRenderer palette). */
data class MermaidPalette(
    val background: Color, val nodeFill: Color, val stroke: Color, val edge: Color, val text: Color, val text2: Color,
    val accent: Color, val subgraphFill: Color, val slices: List<Color>,
)

@Composable
fun rememberMermaidPalette(): MermaidPalette {
    val dark = LocalHQDark.current
    val colors = LocalChatColors.current
    val accent = MaterialTheme.colorScheme.primary
    val stroke = HQColors.separator
    val label = HQColors.label
    val label2 = HQColors.label2
    return remember(dark, colors.codeBackground, accent, stroke, label, label2) {
        MermaidPalette(
            background = colors.codeBackground,
            nodeFill = if (dark) Color.White.copy(alpha = 0.17f) else Color.White,
            stroke = stroke, edge = label2, text = label, text2 = label2, accent = accent,
            subgraphFill = accent.copy(alpha = if (dark) 0.10f else 0.06f),
            slices = listOf(accent, Color(0xFF30B0C7), Color(0xFFFF9500), Color(0xFFAF52DE), Color(0xFF34C759), Color(0xFFFF2D55), Color(0xFF5856D6)),
        )
    }
}

/** A diagram laid out in points, drawn by [draw] at any scale (the card, the page, and the PNG). */
class MermaidScene(val diagram: MermaidDiagram, private val measurer: TextMeasurer, private val palette: MermaidPalette) {
    private val unit = Density(1f, 1f)

    private fun style(size: Float, weight: FontWeight = FontWeight.Normal, color: Color = palette.text) =
        TextStyle(fontSize = size.sp, fontWeight = weight, color = color, lineHeight = (size * 1.22f).sp)

    fun text(t: String, size: Float, weight: FontWeight = FontWeight.Normal, color: Color = palette.text, width: Float? = null,
             align: TextAlign = TextAlign.Center, maxLines: Int = Int.MAX_VALUE): TextLayoutResult =
        measurer.measure(AnnotatedString(t), style(size, weight, color).copy(textAlign = align), overflow = TextOverflow.Ellipsis,
            softWrap = width != null, maxLines = maxLines,
            constraints = if (width != null) Constraints(maxWidth = max(1, width.toInt())) else Constraints(), density = unit)

    private val measure = object : MermaidLayout.Measure {
        override fun width(text: String, size: Float) = text(text, size, FontWeight.Medium).size.width.toFloat()
        override fun wrappedHeight(text: String, size: Float, width: Float) = text(text, size, FontWeight.Medium, width = width).size.height.toFloat()
    }

    private val flow: MermaidLayout.Flow? = when (val k = diagram.kind) {
        is MermaidDiagram.Kind.Flowchart -> MermaidLayout.flow(k.direction, k.nodes, k.edges, k.subgraphs, measure)
        is MermaidDiagram.Kind.State -> MermaidLayout.flow(MermaidDiagram.Direction.TOP_DOWN, k.nodes, k.edges, emptyList(), measure)
        else -> null
    }
    private val sequence: MermaidLayout.Sequence? = (diagram.kind as? MermaidDiagram.Kind.Sequence)?.let { MermaidLayout.sequence(it.participants, it.messages, measure) }

    val width: Float
    val height: Float
    init {
        val (w, h) = when {
            flow != null -> flow.width to flow.height
            sequence != null -> sequence.width to sequence.height
            else -> MermaidLayout.naturalSize(diagram, measure)
        }
        width = w; height = h
    }

    fun draw(scope: DrawScope) = with(scope) {
        drawRect(palette.background, size = Size(width, height))
        when (val k = diagram.kind) {
            is MermaidDiagram.Kind.Flowchart -> drawFlow(flow!!, k.edges)
            is MermaidDiagram.Kind.State -> drawFlow(flow!!, k.edges)
            is MermaidDiagram.Kind.Sequence -> drawSequence(sequence!!)
            is MermaidDiagram.Kind.Pie -> drawPie(k)
        }
    }

    private fun DrawScope.drawFlow(f: MermaidLayout.Flow, edges: List<MermaidDiagram.FlowEdge>) {
        for ((title, box) in f.subgraphBoxes) {
            drawRoundRect(palette.subgraphFill, Offset(box.x, box.y), Size(box.w, box.h), CornerRadius(10f))
            drawRoundRect(palette.stroke, Offset(box.x, box.y), Size(box.w, box.h), CornerRadius(10f),
                style = Stroke(1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 3f))))
            val t = text(title, 11f, FontWeight.SemiBold, palette.accent, width = box.w - 16, maxLines = 1, align = TextAlign.Start)
            drawText(t, topLeft = Offset(box.x + 8, box.y + 4))
        }
        val horizontal = f.direction == MermaidDiagram.Direction.LEFT_RIGHT || f.direction == MermaidDiagram.Direction.RIGHT_LEFT
        var tier = 0
        val labels = ArrayList<Pair<Offset, String>>()
        for (e in edges) {
            val a = f.frames[e.from] ?: continue
            val b = f.frames[e.to] ?: continue
            val path = Path()
            var end: Offset
            var from: Offset
            var mid: Offset
            if (e.from == e.to) {
                val s = Offset(a.maxX, a.midY - 8); end = Offset(a.maxX, a.midY + 8)
                path.moveTo(s.x, s.y); path.cubicTo(a.maxX + 30, a.midY - 24, a.maxX + 30, a.midY + 24, end.x, end.y)
                from = Offset(a.maxX + 30, a.midY + 24); mid = Offset(a.maxX + 24, a.midY)
            } else {
                // Only an arrow running with the flow goes straight; one running back (a retry, a loop) arches.
                val forward = when (f.direction) {
                    MermaidDiagram.Direction.LEFT_RIGHT -> b.x >= a.maxX - 0.5f
                    MermaidDiagram.Direction.RIGHT_LEFT -> b.maxX <= a.x + 0.5f
                    MermaidDiagram.Direction.TOP_DOWN -> b.y >= a.maxY - 0.5f
                    MermaidDiagram.Direction.BOTTOM_UP -> b.maxY <= a.y + 0.5f
                }
                val start: Offset
                if (horizontal) {
                    val right = b.x >= a.maxX - 0.5f
                    start = Offset(if (right) a.maxX else a.x, a.midY); end = Offset(if (right) b.x else b.maxX, b.midY)
                } else {
                    val down = b.y >= a.maxY - 0.5f
                    start = Offset(a.midX, if (down) a.maxY else a.y); end = Offset(b.midX, if (down) b.y else b.maxY)
                }
                val blocked = forward && f.frames.any { (id, r) ->
                    id != e.from && id != e.to && (1..9).any { i ->
                        val t = i / 10f
                        val p = Offset(start.x + (end.x - start.x) * t, start.y + (end.y - start.y) * t)
                        p.x > r.x && p.x < r.maxX && p.y > r.y && p.y < r.maxY
                    }
                }
                if (forward && !blocked) {
                    path.moveTo(start.x, start.y)
                    if (horizontal) {
                        val dx = (end.x - start.x) / 2
                        path.cubicTo(start.x + dx, start.y, end.x - dx, end.y, end.x, end.y); from = Offset(end.x - dx, end.y)
                    } else {
                        val dy = (end.y - start.y) / 2
                        path.cubicTo(start.x, start.y + dy, end.x, end.y - dy, end.x, end.y); from = Offset(end.x, end.y - dy)
                    }
                    mid = Offset((start.x + end.x) / 2, (start.y + end.y) / 2)
                } else {
                    // Around the others: an arch on the near side, each next one a step further out.
                    val step = (min(tier, MermaidLayout.ARCH_TIERS - 1)) * MermaidLayout.ARCH_STEP
                    tier++
                    if (horizontal) {
                        // In the room kept above every node, so it never crosses one.
                        val archY = max(8f, f.frames.values.minOf { it.y } - 30 - step)
                        // Out of the node's far side, so it never climbs through one stacked above it.
                        val out = if (b.midX <= a.midX) a.maxX else a.x
                        val s = Offset(out, a.midY); end = Offset(b.midX, b.y)
                        // Out past every node, up into the room above them, along it, and down into the target.
                        val right = out == a.maxX
                        val clear = if (right) f.frames.values.maxOf { it.maxX } + 14f else f.frames.values.minOf { it.x } - 14f
                        val r = 10f
                        val k = if (right) 1f else -1f
                        path.moveTo(s.x, s.y)
                        path.quadraticTo(clear, s.y, clear, s.y - r)
                        path.lineTo(clear, archY + r)
                        path.quadraticTo(clear, archY, clear - k * r, archY)
                        path.lineTo(end.x + k * r, archY)
                        path.quadraticTo(end.x, archY, end.x, archY + r)
                        path.lineTo(end.x, end.y)
                        from = Offset(end.x, archY + r); mid = Offset((a.midX + end.x) / 2, archY)
                    } else {
                        // In the room kept right of every node: out past them all, along it, and back into the target's side.
                        val archX = min(f.width - 6f, f.frames.values.maxOf { it.maxX } + 14f + step)
                        val r = 10f
                        val k = if (b.midY <= a.midY) -1f else 1f
                        val s = Offset(a.maxX, a.midY); end = Offset(b.maxX, b.midY)
                        path.moveTo(s.x, s.y)
                        path.lineTo(archX - r, s.y)
                        path.quadraticTo(archX, s.y, archX, s.y + k * r)
                        path.lineTo(archX, end.y - k * r)
                        path.quadraticTo(archX, end.y, archX - r, end.y)
                        path.lineTo(end.x, end.y)
                        from = Offset(archX - r, end.y); mid = Offset(archX, (s.y + end.y) / 2)
                    }
                }
            }
            val width = if (e.style == MermaidDiagram.EdgeStyle.THICK) 2.5f else 1.5f
            val effect = if (e.style == MermaidDiagram.EdgeStyle.DASHED) PathEffect.dashPathEffect(floatArrayOf(5f, 4f)) else null
            drawPath(path, palette.edge, style = Stroke(width, pathEffect = effect))
            if (e.directed) arrowHead(from, end, palette.edge)
            if (e.label.isNotEmpty()) labels += mid to e.label
        }
        for ((at, words) in labels) pill(at, words)
        val nodes = f.nodes
        for (n in nodes) {
            val r = f.frames[n.id] ?: continue
            node(n, r)
        }
    }

    private fun DrawScope.pill(at: Offset, words: String) {
        val t = text(words, MermaidLayout.EDGE_FONT, color = palette.text2, width = 180f, maxLines = 3)
        val w = t.size.width + 10f
        val h = t.size.height + 4f
        drawRoundRect(palette.background, Offset(at.x - w / 2, at.y - h / 2), Size(w, h), CornerRadius(h / 2))
        drawText(t, topLeft = Offset(at.x - t.size.width / 2, at.y - t.size.height / 2))
    }

    private fun DrawScope.arrowHead(from: Offset, to: Offset, color: Color, filled: Boolean = true) {
        val angle = atan2(to.y - from.y, to.x - from.x)
        val len = 8f
        val spread = (PI / 6).toFloat()
        val p1 = Offset(to.x - len * cos(angle - spread), to.y - len * sin(angle - spread))
        val p2 = Offset(to.x - len * cos(angle + spread), to.y - len * sin(angle + spread))
        if (filled) {
            drawPath(Path().apply { moveTo(to.x, to.y); lineTo(p1.x, p1.y); lineTo(p2.x, p2.y); close() }, color)
        } else {
            drawLine(color, to, p1, 1.5f); drawLine(color, to, p2, 1.5f)
        }
    }

    private fun DrawScope.node(n: MermaidDiagram.FlowNode, r: MRect) {
        val fill = palette.nodeFill
        val stroke = Stroke(1f)
        val tl = Offset(r.x, r.y)
        val sz = Size(r.w, r.h)
        val terminal = n.shape == MermaidDiagram.NodeShape.CIRCLE && (n.label == "Start" || n.label == "End" || n.label == "●")
        when (n.shape) {
            MermaidDiagram.NodeShape.RECT, MermaidDiagram.NodeShape.ROUNDED, MermaidDiagram.NodeShape.STADIUM -> {
                val rad = when (n.shape) { MermaidDiagram.NodeShape.RECT -> 6f; MermaidDiagram.NodeShape.ROUNDED -> 12f; else -> r.h / 2 }
                drawRoundRect(fill, tl, sz, CornerRadius(rad)); drawRoundRect(palette.stroke, tl, sz, CornerRadius(rad), style = stroke)
            }
            MermaidDiagram.NodeShape.CIRCLE -> {
                if (terminal) {
                    val c = Offset(r.midX, r.midY)
                    if (n.label == "End") {
                        drawCircle(palette.text, 11f, c, style = Stroke(2f)); drawCircle(palette.text, 6.5f, c)
                    } else drawCircle(palette.text, 9f, c)
                    return
                }
                drawOval(fill, tl, sz); drawOval(palette.stroke, tl, sz, style = stroke)
            }
            MermaidDiagram.NodeShape.DIAMOND -> {
                val p = Path().apply { moveTo(r.midX, r.y); lineTo(r.maxX, r.midY); lineTo(r.midX, r.maxY); lineTo(r.x, r.midY); close() }
                drawPath(p, fill); drawPath(p, palette.stroke, style = stroke)
            }
            MermaidDiagram.NodeShape.HEXAGON -> {
                val k = min(16f, r.w / 4)
                val p = Path().apply { moveTo(r.x + k, r.y); lineTo(r.maxX - k, r.y); lineTo(r.maxX, r.midY); lineTo(r.maxX - k, r.maxY); lineTo(r.x + k, r.maxY); lineTo(r.x, r.midY); close() }
                drawPath(p, fill); drawPath(p, palette.stroke, style = stroke)
            }
            MermaidDiagram.NodeShape.CYLINDER -> {
                val e = min(10f, r.h / 4)
                drawRoundRect(fill, Offset(r.x, r.y + e / 2), Size(r.w, r.h - e), CornerRadius(0f))
                drawOval(fill, Offset(r.x, r.maxY - e), Size(r.w, e))
                drawOval(fill, tl, Size(r.w, e))
                drawLine(palette.stroke, Offset(r.x, r.y + e / 2), Offset(r.x, r.maxY - e / 2), 1f)
                drawLine(palette.stroke, Offset(r.maxX, r.y + e / 2), Offset(r.maxX, r.maxY - e / 2), 1f)
                drawArc(palette.stroke, 0f, 180f, false, Offset(r.x, r.maxY - e), Size(r.w, e), style = stroke)
                drawOval(palette.stroke, tl, Size(r.w, e), style = stroke)
            }
        }
        val inset = MermaidLayout.LABEL_INSET + if (n.shape == MermaidDiagram.NodeShape.DIAMOND) 10f else 0f
        val t = text(n.label, MermaidLayout.NODE_FONT, FontWeight.Medium, width = r.w - inset * 2, maxLines = max(1, ((r.h - 8) / 16.5f).toInt()))
        drawText(t, topLeft = Offset(r.midX - t.size.width / 2, r.midY - t.size.height / 2))
    }

    private fun DrawScope.drawSequence(s: MermaidLayout.Sequence) {
        val pad = 24f
        val top = pad
        val bottom = s.height - pad
        for (p in s.participants) {
            val x = s.x[p] ?: continue
            drawLine(palette.stroke, Offset(x, top + s.headerHeight), Offset(x, bottom), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)))
            val t = text(p, 13f, FontWeight.SemiBold, width = s.columnSpacing - 16, maxLines = 1)
            val w = min(s.columnSpacing - 12, t.size.width + 20f)
            drawRoundRect(palette.nodeFill, Offset(x - w / 2, top), Size(w, s.headerHeight), CornerRadius(8f))
            drawRoundRect(palette.accent, Offset(x - w / 2, top), Size(w, s.headerHeight), CornerRadius(8f), style = Stroke(1.2f))
            drawText(t, topLeft = Offset(x - t.size.width / 2, top + (s.headerHeight - t.size.height) / 2))
        }
        s.messages.forEachIndexed { i, m ->
            val y = top + s.headerHeight + 20 + i * s.rowHeight + s.rowHeight / 2 + 6
            val x1 = s.x[m.from] ?: return@forEachIndexed
            val x2 = s.x[m.to] ?: return@forEachIndexed
            val effect = if (m.dashed) PathEffect.dashPathEffect(floatArrayOf(5f, 4f)) else null
            if (m.from == m.to) {
                val p = Path().apply { moveTo(x1, y - 9); lineTo(x1 + 30, y - 9); lineTo(x1 + 30, y + 9); lineTo(x1 + 4, y + 9) }
                drawPath(p, palette.edge, style = Stroke(1.5f, pathEffect = effect))
                arrowHead(Offset(x1 + 30, y + 9), Offset(x1, y + 9), palette.edge, !m.openArrow)
                if (m.text.isNotEmpty()) {
                    val t = text(m.text, MermaidLayout.EDGE_FONT, color = palette.text2, width = s.columnSpacing - 40, maxLines = 1, align = TextAlign.Start)
                    drawText(t, topLeft = Offset(x1 + 36, y - t.size.height / 2))
                }
            } else {
                drawLine(palette.edge, Offset(x1, y), Offset(x2, y), 1.5f, pathEffect = effect)
                arrowHead(Offset(x1, y), Offset(x2, y), palette.edge, !m.openArrow)
                if (m.text.isNotEmpty()) {
                    val span = abs(x2 - x1) - 8
                    val t = text(m.text, MermaidLayout.EDGE_FONT, color = palette.text2, width = span, maxLines = 1)
                    drawText(t, topLeft = Offset((x1 + x2) / 2 - t.size.width / 2, y - t.size.height - 3))
                }
            }
        }
    }

    private fun DrawScope.drawPie(p: MermaidDiagram.Kind.Pie) {
        var top = 16f
        if (p.title.isNotEmpty()) {
            val t = text(p.title, 15f, FontWeight.SemiBold, width = width - 32, maxLines = 1)
            drawText(t, topLeft = Offset(width / 2 - t.size.width / 2, top))
            top += 30f
        }
        val radius = 78f
        val bodyH = height - top
        val center = Offset(24 + radius, top + bodyH / 2 - 4)
        val total = p.slices.sumOf { it.value }.takeIf { it > 0 } ?: 1.0
        var angle = -90f
        p.slices.forEachIndexed { i, s ->
            val sweep = (s.value / total * 360).toFloat()
            drawArc(palette.slices[i % palette.slices.size], angle, sweep, true, Offset(center.x - radius, center.y - radius), Size(radius * 2, radius * 2))
            drawArc(palette.background, angle, sweep, true, Offset(center.x - radius, center.y - radius), Size(radius * 2, radius * 2), style = Stroke(1.5f))
            angle += sweep
        }
        val legendX = center.x + radius + 28
        var y = center.y - (p.slices.size * 26f) / 2
        p.slices.forEachIndexed { i, s ->
            val pct = s.value / total * 100
            val pctText = if (pct >= 10 || pct == Math.rint(pct)) "${Math.round(pct)}%" else String.format(java.util.Locale.US, "%.1f%%", pct)
            val words = if (p.showData) "${s.label} (${MermaidLayout.formatNumber(s.value)} · $pctText)" else "${s.label} ($pctText)"
            drawRoundRect(palette.slices[i % palette.slices.size], Offset(legendX, y + 6), Size(12f, 12f), CornerRadius(3f))
            val t = text(words, 13f, width = width - legendX - 40, maxLines = 1, align = TextAlign.Start)
            drawText(t, topLeft = Offset(legendX + 20, y + 12 - t.size.height / 2))
            y += 26f
        }
    }

    /** The diagram as a PNG-ready bitmap at [scale] pixels per point. */
    fun bitmap(scale: Float = 3f): Bitmap {
        val w = (width * scale).toInt().coerceIn(1, 6000)
        val h = (height * scale).toInt().coerceIn(1, 6000)
        val image = ImageBitmap(w, h)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(image), Size(w.toFloat(), h.toFloat())) {
            scale(min(w / width, h / height), Offset.Zero) { this@MermaidScene.draw(this) }
        }
        return image.asAndroidBitmap()
    }
}

@Composable
private fun rememberScene(diagram: MermaidDiagram): MermaidScene {
    val measurer = rememberTextMeasurer(cacheSize = 256)
    val palette = rememberMermaidPalette()
    return remember(diagram, palette) { MermaidScene(diagram, measurer, palette) }
}

/** The scene at [scale] (points to dp). */
@Composable
private fun SceneCanvas(scene: MermaidScene, scale: Float, modifier: Modifier = Modifier) {
    val d = LocalDensity.current
    Canvas(modifier.size((scene.width * scale).dp, (scene.height * scale).dp)) {
        scale(scale * d.density, Offset.Zero) { scene.draw(this) }
    }
}

private suspend fun pngFile(ctx: Context, scene: MermaidScene): File? = runCatching {
    withContext(Dispatchers.Default) {
        val bmp = scene.bitmap()
        val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
        File(dir, scene.diagram.kindLabel.replace(' ', '-') + ".png").also { f -> f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }
}.getOrNull()

private suspend fun copyImage(ctx: Context, scene: MermaidScene) {
    val file = pngFile(ctx, scene)
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
    if (file == null || cm == null) { Toast.makeText(ctx, "Couldn’t copy the image.", Toast.LENGTH_SHORT).show(); return }
    cm.setPrimaryClip(ClipData.newUri(ctx.contentResolver, scene.diagram.kindLabel, MediaIntents.uri(ctx, file)))
    Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
}

/**
 * A Mermaid diagram drawn in the reply (upstream MermaidCardView): a header with the kind, Copy Image and Expand; the
 * diagram fitted to the bubble down to 72 % and scrolling sideways past that; a tap opens the page, a hold the menu.
 */
@Composable
fun MermaidCard(diagram: MermaidDiagram) {
    val scene = rememberScene(diagram)
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val colors = LocalChatColors.current
    var open by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    HQContextMenuBox(menu, { menu = false }, title = diagram.kindLabel, row = {
        Column(Modifier.fillMaxWidth().clip(shape).border(0.5.dp, HQColors.separator, shape).background(colors.codeBackground)
            .combinedTap(onClick = { open = true }, onLongClick = { menu = true })
            .semantics { contentDescription = "${diagram.kindLabel} diagram. Opens the diagram." }) {
            Row(Modifier.fillMaxWidth().height(34.dp).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(diagram.kindLabel, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.secondaryText, modifier = Modifier.weight(1f))
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).tap { scope.launch { copyImage(ctx, scene) } }.semantics { contentDescription = "Copy Image" }, Alignment.Center) {
                    Icon(Icons.Rounded.Image, null, tint = colors.secondaryText, modifier = Modifier.size(16.dp))
                }
                Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).tap { open = true }.semantics { contentDescription = "Expand" }, Alignment.Center) {
                    Icon(Icons.Rounded.OpenInFull, null, tint = colors.secondaryText, modifier = Modifier.size(15.dp))
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val (view, canvasW, canvasH) = MermaidLayout.inlineCanvas(scene.width to scene.height, maxWidth.value)
                val scale = min(canvasW / scene.width, canvasH / scene.height).coerceAtMost(1f)
                Box(Modifier.width(view.dp).height(canvasH.dp).then(if (canvasW > view + 0.5f) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
                    contentAlignment = Alignment.Center) {
                    SceneCanvas(scene, scale)
                }
            }
        }
    }) {
        HQMenuItem("Expand Diagram", Icons.Rounded.OpenInFull) { menu = false; open = true }
        HQMenuItem("Copy Image", Icons.Rounded.Image) { menu = false; scope.launch { copyImage(ctx, scene) } }
        HQMenuItem("Copy Mermaid Source", Icons.Rounded.ContentCopy) {
            menu = false; clipboard.setText(AnnotatedString(diagram.source)); Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
        }
    }
    if (open) MermaidSheet(scene) { open = false }
}

/** The diagram's page (upstream MermaidSheet): pinch to zoom 50 %…500 %, Preview or Source, Copy Image and Share PNG. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MermaidSheet(scene: MermaidScene, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    HQSheet(onDismissRequest = onClose) {
        net.sitekings.hermeshq.ui.chat.SheetHeader(scene.diagram.kindLabel, onClose)
        HQSegments(listOf("Preview", "Source"), tab, { tab = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp))
        Box(Modifier.fillMaxWidth().weight(1f, fill = false).height(460.dp).padding(horizontal = 16.dp).clip(RoundedCornerShape(12.dp))
            .background(LocalChatColors.current.codeBackground)) {
            if (tab == 0) {
                BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) {
                    detectTransformGestures { _, p, z, _ -> zoom = (zoom * z).coerceIn(0.5f, 5f); pan += p }
                }, contentAlignment = Alignment.Center) {
                    val fit = min(maxWidth.value / scene.width, maxHeight.value / scene.height).coerceAtMost(1.5f)
                    SceneCanvas(scene, fit, Modifier.graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y })
                }
            } else {
                SelectionContainer(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                    Text(scene.diagram.source, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = HQColors.label, modifier = Modifier.padding(12.dp))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp).navigationBarsPadding()) {
            SheetButton("Copy Image", Icons.Rounded.ContentCopy, Modifier.weight(1f)) { scope.launch { copyImage(ctx, scene) } }
            Spacer(Modifier.width(12.dp))
            SheetButton("Share PNG", Icons.Rounded.IosShare, Modifier.weight(1f)) {
                scope.launch {
                    val f = pngFile(ctx, scene)
                    if (f != null) MediaIntents.share(ctx, f, f.name) else Toast.makeText(ctx, "Couldn’t share the image.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

@Composable
internal fun SheetButton(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(modifier.height(50.dp).clip(RoundedCornerShape(25.dp)).background(HQColors.fill3).tap(onClick = onClick), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
        Icon(icon, null, tint = HQColors.tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(title, style = HQType.headline, color = HQColors.tint)
    }
}
