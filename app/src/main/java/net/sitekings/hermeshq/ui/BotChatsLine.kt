package net.sitekings.hermeshq.ui

import androidx.compose.foundation.Canvas
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.settings.BotChatsStyle
import kotlin.math.max
import kotlin.math.min

/** A chat's state for the styles that show it (upstream `BotChatsLine.NodeStatus`). */
enum class ChatNodeStatus { QUIET, UNREAD, WAITING, WORKING }

/** The Bots page's chat rows' measures (upstream `BotChatsMetrics`): the line runs down the middle of the face column. */
object BotChatsMetrics {
    /** Under the last row, before the next bot. */
    val TAIL: Dp = 6.dp
    /** How far the connector reaches right of the line (`branch`). */
    val REACH: Dp = 11.5.dp
    /** From the line to the chat's title (`textX − lineX`). */
    val TEXT_GAP: Dp = 19.dp
}

/**
 * [chats-under] The connector down a bot's chats (upstream `BotChatsLine`), in the bot's own colour [tint], drawn in
 * [style] behind one chat row: [lineX] is the face column's middle; [first] fades in under the face, [last] ends the
 * line at its mark; [more] is the "N more" row.
 */
@Composable
fun BotChatsLine(
    style: BotChatsStyle, tint: Color, lineX: Dp, first: Boolean, last: Boolean, modifier: Modifier = Modifier,
    more: Boolean = false, status: ChatNodeStatus = ChatNodeStatus.QUIET, orange: Color = Color(0xFFFF9F0A),
) {
    if (style == BotChatsStyle.NONE) return
    Canvas(modifier) { drawBotChatsLine(style, tint, lineX.toPx(), BotChatsMetrics.REACH.toPx(), first, last, more, status, orange) }
}

/** The drawing itself, in points scaled to pixels (upstream `draw(in:size:)`). */
internal fun DrawScope.drawBotChatsLine(
    style: BotChatsStyle, tint: Color, lineX: Float, reach: Float, first: Boolean, last: Boolean, more: Boolean,
    status: ChatNodeStatus, orange: Color,
) {
    val pt = density
    val h = size.height
    if (h <= 0) return
    val content = max(1f, h - if (last) BotChatsMetrics.TAIL.toPx() else 0f)
    val middle = content / 2
    val endX = lineX + reach
    val fadeTop = min(7 * pt, middle * 0.55f)
    val width = 1.5f * pt

    fun shade(height: Float, opacity: Float): Brush {
        if (!first || height <= 0) return androidx.compose.ui.graphics.SolidColor(tint.copy(alpha = opacity))
        val stop = min(1f, max(0.05f, fadeTop / height))
        return Brush.verticalGradient(
            0f to tint.copy(alpha = 0f), stop to tint.copy(alpha = opacity), 1f to tint.copy(alpha = opacity),
            startY = 0f, endY = height,
        )
    }
    fun line(x0: Float, y0: Float, x1: Float, y1: Float) = Path().apply { moveTo(x0, y0); lineTo(x1, y1) }
    fun dot(x: Float, y: Float, r: Float, color: Color) = drawCircle(color, r, Offset(x, y))

    /** Trunk then a quarter-curve arm out to [tipX] (branch, arrows). */
    fun elbow(r: Float, tipX: Float, alpha: Float, lineW: Float) {
        val brush = shade(h, alpha)
        val trunkEnd = if (last) max(0f, middle - r) else h
        if (trunkEnd > 0) drawPath(line(lineX, 0f, lineX, trunkEnd), brush, style = Stroke(lineW, cap = StrokeCap.Butt))
        val sy = max(0f, middle - r)
        val cr = middle - sy
        val arm = Path().apply {
            moveTo(lineX, sy)
            quadraticTo(lineX, middle, lineX + cr, middle)
            lineTo(tipX, middle)
        }
        drawPath(arm, brush, style = Stroke(lineW, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    when (style) {
        BotChatsStyle.NONE -> return
        BotChatsStyle.BRANCH -> {
            val r = min(8.5f * pt, min(reach * 0.72f, max(2 * pt, middle - pt)))
            elbow(r, if (more) endX - 2 * pt else endX, 0.64f, width)
        }
        BotChatsStyle.ARROWS -> {
            val r = min(8.5f * pt, min(reach * 0.66f, max(2 * pt, middle - pt)))
            val tipX = if (more) endX - 2.5f * pt else endX
            elbow(r, tipX, 0.56f, 1.4f * pt)
            if (!more) {
                val aw = 3.4f * pt
                val ah = 2.9f * pt
                val chevron = Path().apply { moveTo(tipX - aw, middle - ah); lineTo(tipX, middle); lineTo(tipX - aw, middle + ah) }
                drawPath(chevron, tint.copy(alpha = 0.88f), style = Stroke(1.45f * pt, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        BotChatsStyle.SPLINES -> {
            val sy = max(0f, middle - min(12 * pt, middle - pt))
            val tipX = endX - 2 * pt
            val spineEnd = if (last) sy else h
            if (spineEnd > 0) drawPath(line(lineX, 0f, lineX, spineEnd), shade(h, 0.4f), style = Stroke(1.3f * pt))
            val curve = Path().apply {
                moveTo(lineX, sy)
                cubicTo(lineX, sy + (middle - sy) * 0.72f, lineX + (tipX - lineX) * 0.22f, middle, tipX, middle)
            }
            drawPath(curve, tint.copy(alpha = if (more) 0.44f else 0.62f), style = Stroke(1.35f * pt, cap = StrokeCap.Round))
            if (!more) {
                val hot = status == ChatNodeStatus.UNREAD || status == ChatNodeStatus.WAITING
                val c = if (status == ChatNodeStatus.WAITING) orange else tint
                val r = (if (hot) 2.5f else 2f) * pt
                if (hot) dot(tipX, middle, r + 2.2f * pt, c.copy(alpha = 0.24f))
                dot(tipX, middle, r, c.copy(alpha = if (hot) 0.98f else 0.78f))
            }
        }
        BotChatsStyle.QUILL -> {
            val r = min(9.5f * pt, min(reach * 0.74f, max(2 * pt, middle - pt)))
            val sy = max(0f, middle - r)
            val cr = middle - sy
            val tipX = if (more) endX - 2 * pt else endX + 0.5f * pt
            val brush = shade(h, if (more) 0.56f else 0.74f)
            val trunkEnd = if (last) max(0f, sy + 1.5f * pt) else h
            if (trunkEnd > 0) {
                val topW = (if (first) 1.1f else 0.72f) * pt
                val botW = 0.72f * pt
                drawPath(Path().apply {
                    moveTo(lineX - topW, 0f); lineTo(lineX + topW, 0f); lineTo(lineX + botW, trunkEnd); lineTo(lineX - botW, trunkEnd); close()
                }, brush)
            }
            val w = 0.86f * pt
            val tipR = 0.35f * pt
            val midTailX = lineX + cr + (tipX - (lineX + cr)) * 0.55f
            val nib = Path().apply {
                moveTo(lineX - w * 0.78f, sy)
                cubicTo(lineX - w * 0.78f, sy + cr * 0.68f, lineX + cr * 0.32f, middle + w * 0.92f, lineX + cr, middle + w * 0.72f)
                quadraticTo(midTailX, middle + w * 0.52f, tipX, middle + tipR)
                lineTo(tipX + tipR, middle)
                lineTo(tipX, middle - tipR)
                quadraticTo(midTailX, middle - w * 0.52f, lineX + cr, middle - w * 0.62f)
                cubicTo(lineX + cr * 0.45f, middle - w * 0.64f, lineX + w * 0.72f, sy + cr * 0.55f, lineX + w * 0.72f, sy)
                close()
            }
            drawPath(nib, brush)
        }
        BotChatsStyle.DOTS -> {
            if (more) {
                val stubEnd = max(0f, middle - 6 * pt)
                if (!first && stubEnd > 0) drawPath(line(lineX, 0f, lineX, stubEnd), tint.copy(alpha = 0.4f), style = Stroke(width))
                listOf(-3f to 0.55f, 0.5f to 0.38f, 4f to 0.22f).forEach { (dy, op) -> dot(lineX, middle + dy * pt, 1.15f * pt, tint.copy(alpha = op)) }
            } else {
                val solid = status == ChatNodeStatus.UNREAD || status == ChatNodeStatus.WAITING
                val gapR = (if (solid) 5f else 4.2f) * pt
                val upperEnd = max(0f, middle - gapR)
                if (upperEnd > 0) drawPath(line(lineX, 0f, lineX, upperEnd), shade(h, 0.44f), style = Stroke(width))
                if (!last) {
                    val lowerStart = min(h, middle + gapR)
                    if (lowerStart < h) drawPath(line(lineX, lowerStart, lineX, h), tint.copy(alpha = 0.4f), style = Stroke(width))
                }
                val r = 3.2f * pt
                if (solid) dot(lineX, middle, r, (if (status == ChatNodeStatus.WAITING) orange else tint).copy(alpha = 0.94f))
                else drawCircle(tint.copy(alpha = 0.8f), r, Offset(lineX, middle), style = Stroke(1.6f * pt))
                val cx = lineX + reach * 0.72f
                val tick = Path().apply { moveTo(cx - 2.1f * pt, middle - 2.5f * pt); lineTo(cx + 0.9f * pt, middle); lineTo(cx - 2.1f * pt, middle + 2.5f * pt) }
                drawPath(tick, tint.copy(alpha = 0.55f), style = Stroke(1.35f * pt, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        BotChatsStyle.RAIL -> {
            val barTop = if (first) 3 * pt else 0f
            val barBot = if (last) min(content, middle + 5 * pt) else h
            if (barBot > barTop) {
                val brush = if (last) Brush.verticalGradient(listOf(tint.copy(alpha = 0.4f), tint.copy(alpha = 0.18f)), startY = barTop, endY = barBot)
                else androidx.compose.ui.graphics.SolidColor(tint.copy(alpha = 0.4f))
                val top = if (first) CornerRadius(pt) else CornerRadius.Zero
                val bottom = if (last) CornerRadius(pt) else CornerRadius.Zero
                drawPath(Path().apply { addRoundRect(RoundRect(lineX - pt, barTop, lineX + pt, barBot, top, top, bottom, bottom)) }, brush)
            }
            val gx = lineX + max(4.2f * pt, min(5.5f * pt, reach - 7 * pt))
            if (more) dot(gx + 2.8f * pt, middle, 1.3f * pt, tint.copy(alpha = 0.56f))
            else {
                val op = if (status == ChatNodeStatus.UNREAD || status == ChatNodeStatus.WAITING) 0.82f else 0.54f
                val stroke = Stroke(1.35f * pt, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val stem = Path().apply {
                    moveTo(gx, middle - 4.2f * pt); lineTo(gx, middle - 1.5f * pt)
                    quadraticTo(gx, middle + 0.6f * pt, gx + 2.1f * pt, middle + 0.6f * pt); lineTo(gx + 6.4f * pt, middle + 0.6f * pt)
                }
                val head = Path().apply { moveTo(gx + 4.2f * pt, middle - 1.6f * pt); lineTo(gx + 6.7f * pt, middle + 0.6f * pt); lineTo(gx + 4.2f * pt, middle + 2.8f * pt) }
                drawPath(stem, tint.copy(alpha = op), style = stroke)
                drawPath(head, tint.copy(alpha = op), style = stroke)
            }
        }
        BotChatsStyle.LINE, BotChatsStyle.DIVIDERS -> {
            val end = if (last) max(0f, content - 7 * pt) else h
            if (end > 0) drawPath(line(lineX, 0f, lineX, end), shade(end, 0.58f), style = Stroke(width, cap = if (last) StrokeCap.Round else StrokeCap.Butt))
        }
    }
}

/** A style's little picture for its row in Settings (upstream `BotChatsStyleGlyph`): two chats' worth of its line. */
@Composable
fun BotChatsStyleGlyph(style: BotChatsStyle, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val half = Size(size.width, size.height / 2)
        val x = 8.dp.toPx()
        val reach = (size.width - x - 2.dp.toPx()).coerceAtLeast(4f)
        clipRect(0f, 0f, half.width, half.height) {
            drawBotChatsLineIn(half, style, tint, x, reach, first = true, last = false)
        }
        translate(0f, half.height) {
            clipRect(0f, 0f, half.width, half.height) {
                drawBotChatsLineIn(half, style, tint, x, reach, first = false, last = true)
            }
        }
    }
}

private fun DrawScope.drawBotChatsLineIn(box: Size, style: BotChatsStyle, tint: Color, x: Float, reach: Float, first: Boolean, last: Boolean) {
    val scope = this
    val saved = scope.drawContext.size
    scope.drawContext.size = box
    try {
        drawBotChatsLine(style, tint, x, reach, first, last, more = false, status = ChatNodeStatus.QUIET, orange = Color(0xFFFF9F0A))
    } finally {
        scope.drawContext.size = saved
    }
}
