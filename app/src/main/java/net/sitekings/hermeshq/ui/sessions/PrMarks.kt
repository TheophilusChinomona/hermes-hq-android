package net.sitekings.hermeshq.ui.sessions

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.sessions.PrStatus
import net.sitekings.hermeshq.sessions.PrVerdict
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/** The state's colour (upstream `SessionPRGlyph.color`, the system colours): green open, purple merged, red closed, else secondary. */
@Composable
fun prColor(state: PrStatus.State): Color {
    val dark = net.sitekings.hermeshq.ui.LocalHQDark.current
    return when (state) {
        PrStatus.State.OPEN -> if (dark) Color(0xFF30D158) else Color(0xFF34C759)
        PrStatus.State.MERGED -> if (dark) Color(0xFFBF5AF2) else Color(0xFFAF52DE)
        PrStatus.State.CLOSED -> HQColors.red
        else -> HQColors.label2
    }
}

/**
 * A tiny git graph (upstream `SessionPRGlyph`, drawn on a 16-point grid): shape, not just colour, tells each state apart.
 * A branch arcing off (none), a dotted (draft) or solid (open) line pulling back, a cross (closed), the arc returning
 * with an arrow (merged), or a ring with a question mark (unknown).
 */
@Composable
fun PrGlyph(state: PrStatus.State, size: Dp = 16.dp, color: Color = prColor(state), modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) { drawPrGlyph(state, color) }
}

private fun DrawScope.drawPrGlyph(state: PrStatus.State, color: Color) {
    val k = this.size.width / 16f
    fun p(x: Float, y: Float) = Offset(x * k, y * k)
    val stroke = Stroke(width = 1.55f * k, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun line(pts: List<Offset>) {
        val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
        drawPath(path, color, style = stroke)
    }
    fun node(x: Float, y: Float) = drawCircle(color, 1.7f * k, p(x, y), style = stroke)
    if (state == PrStatus.State.UNKNOWN) {
        drawCircle(color, 6.5f * k, p(8f, 8f), style = stroke)
        val q = Path().apply {
            moveTo(5.9f * k, 6.2f * k); cubicTo(6.2f * k, 3.8f * k, 10.8f * k, 4.2f * k, 9.8f * k, 6.6f * k)
            quadraticBezierTo(8f * k, 8f * k, 8f * k, 9f * k)
        }
        drawPath(q, color, style = stroke)
        drawCircle(color, 0.8f * k, p(8f, 11.4f))
        return
    }
    node(3.5f, 3f); node(3.5f, 13f); line(listOf(p(3.5f, 5f), p(3.5f, 11f)))
    when (state) {
        PrStatus.State.NONE, PrStatus.State.MERGED -> {
            val flipped = state == PrStatus.State.MERGED
            node(12f, if (flipped) 13f else 3f)
            val arc = Path().apply {
                val s = p(12f, if (flipped) 11f else 5f); moveTo(s.x, s.y)
                quadraticBezierTo(12f * k, 8f * k, 3.8f * k, 8f * k)
            }
            drawPath(arc, color, style = stroke)
            if (flipped) line(listOf(p(6.4f, 5.6f), p(3.8f, 8f), p(6.4f, 10.4f)))
        }
        else -> {
            node(12f, 13f)
            if (state == PrStatus.State.CLOSED) {
                line(listOf(p(9.4f, 2.2f), p(13.4f, 6.2f))); line(listOf(p(13.4f, 2.2f), p(9.4f, 6.2f))); line(listOf(p(12f, 8.8f), p(12f, 11f)))
            } else {
                val back = Path().apply { moveTo(12f * k, 11f * k); lineTo(12f * k, 6f * k); quadraticBezierTo(12f * k, 3.5f * k, 9f * k, 3.5f * k) }
                val dash = if (state == PrStatus.State.DRAFT) PathEffect.dashPathEffect(floatArrayOf(1f * k, 2.4f * k + 1.55f * k)) else null
                drawPath(back, color, style = Stroke(stroke.width, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash))
                line(listOf(p(9.5f, 1.5f), p(7.5f, 3.5f), p(9.5f, 5.5f)))
            }
        }
    }
}

/**
 * What a coding row says at its second line's end about its pull request (upstream `PRVerdictView`): a check, a red
 * cross, or the quarter ring, then "+128 −12" / "2 checks failing" / "checks running" in the line's own quiet ink.
 */
@Composable
fun PrVerdictView(verdict: PrVerdict, ink: Color = HQColors.label2) {
    val failing = verdict is PrVerdict.Failing
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        when (verdict) {
            is PrVerdict.Passed -> Icon(Icons.Rounded.Check, null, tint = ink, modifier = Modifier.size(11.dp))
            is PrVerdict.Failing -> Icon(Icons.Rounded.Close, null, tint = HQColors.red, modifier = Modifier.size(11.dp))
            PrVerdict.Running -> Canvas(Modifier.size(8.dp)) {
                val w = 1.5.dp.toPx()
                val inset = Offset(w / 2, w / 2); val box = Size(this.size.width - w, this.size.height - w)
                drawArc(ink.copy(alpha = 0.32f), 0f, 360f, false, inset, box, style = Stroke(w))
                drawArc(ink, -90f, 90f, false, inset, box, style = Stroke(w, cap = StrokeCap.Round))
            }
            is PrVerdict.Size -> Unit
        }
        verdict.words?.let {
            Text(it, style = HQType.caption1.copy(fontFeatureSettings = "tnum"), color = if (failing) HQColors.red else ink, maxLines = 1, softWrap = false)
        }
    }
}
