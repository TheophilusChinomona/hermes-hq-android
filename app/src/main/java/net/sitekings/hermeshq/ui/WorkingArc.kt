package net.sitekings.hermeshq.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.settings.AppearancePrefs
import net.sitekings.hermeshq.ui.kit.HQColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * [working-ring] The desktop's running arc (upstream App/Kit/WorkingArc.swift, `.arc-border.arc-row`): a thin ring round a
 * working bot's row, its pinned face or a working chat's row, with three bright spikes and their tails travelling round
 * it, 2.23 s a lap. A gradient three times the ring's box slides from (−10 %, −10 %) to (−50 %, −50 %) of its own size
 * under the ring. Settings › Appearance › Working Ring turns it on (off by default); a still picture keeps it where it
 * starts.
 */
object WorkingArc {
    /** One lap, ms (`--arc-duration`). */
    const val LAP_MS = 2230
    /** The gradient runs 160° (CSS: 0° up, clockwise). */
    const val ANGLE = 160.0
    val LINE: Dp = 1.25.dp
    /** The row ring's corner (`rowCorner`, 14 pt) and how far in it sits from the row's box (`rowInsets`). */
    val ROW_CORNER: Dp = 14.dp
    val ROW_INSET_V: Dp = 6.dp
    val ROW_INSET_H: Dp = 8.dp
    /** How far outside a face its ring sits (`faceOutset`). */
    val FACE_OUTSET: Dp = 3.dp

    /** The colour stops: clear, a bright spike and its 40 % tail, three times round (`travel.colors` / `locations`). */
    fun stops(bright: Color): Array<Pair<Float, Color>> {
        val clear = bright.copy(alpha = 0f)
        val tail = bright.copy(alpha = 0.4f)
        val at = floatArrayOf(0f, 0.15f, 0.20f, 0.25f, 0.35f, 0.40f, 0.55f, 0.60f, 0.65f, 0.75f, 0.80f, 0.95f, 1f)
        val colours = listOf(clear, clear, bright, tail, clear, clear, clear, bright, tail, clear, clear, clear, bright)
        return Array(at.size) { at[it] to colours[it] }
    }

    /**
     * The CSS gradient line for [ANGLE] across a [size] box whose top-left is [origin]: through its centre and
     * `|w·sin a| + |h·cos a|` long, so the 0 % and 100 % stops land on the box's far corners (`ends`).
     */
    fun ends(origin: Offset, size: Size): Pair<Offset, Offset> {
        val a = ANGLE * PI / 180
        val dx = sin(a)
        val dy = -cos(a)
        val length = abs(size.width * dx) + abs(size.height * dy)
        val cx = origin.x + size.width / 2
        val cy = origin.y + size.height / 2
        val hx = (dx * length / 2).toFloat()
        val hy = (dy * length / 2).toFloat()
        return Offset(cx - hx, cy - hy) to Offset(cx + hx, cy + hy)
    }

    /** Where the travelling gradient's box sits at [phase] (0…1 of a lap) for a ring of [size]. */
    fun travelOrigin(size: Size, phase: Float): Offset {
        val k = 0.1f + 0.4f * phase
        return Offset(-size.width * 3 * k, -size.height * 3 * k)
    }
}

/**
 * Rings this element with the travelling arc while [on] and Settings › Appearance › Working Ring is on. [shape] is the
 * ring's outline inside the element's box, [inset] how far in from the box it sits (negative: outside it).
 */
@Composable
fun Modifier.workingArc(on: Boolean, shape: Shape, insetH: Dp = 0.dp, insetV: Dp = 0.dp, halo: Boolean = false): Modifier {
    val context = LocalContext.current
    val enabled by remember(context) { AppearancePrefs.get(context) }.workingRing.collectAsState()
    if (!on || !enabled) return this
    val still = net.sitekings.hermeshq.ui.sessions.StillRings.current || !net.sitekings.hermeshq.ui.heads.LocalHeadMotion.current
    val phase = if (still) 0f else rememberInfiniteTransition(label = "arc")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(WorkingArc.LAP_MS, easing = LinearEasing), RepeatMode.Restart), label = "lap").value
    val bright = if (LocalHQDark.current) HQColors.label else HQColors.tint
    val stops = remember(bright) { WorkingArc.stops(bright) }
    return this.drawWithContent {
        drawContent()
        val line = WorkingArc.LINE.toPx()
        val ix = insetH.toPx() + line / 2
        val iy = insetV.toPx() + line / 2
        val box = Size(size.width - 2 * ix, size.height - 2 * iy)
        if (box.width <= 0 || box.height <= 0) return@drawWithContent
        val path = Path()
        when (val o = shape.createOutline(box, layoutDirection, this)) {
            is Outline.Rectangle -> path.addRect(o.rect)
            is Outline.Rounded -> path.addRoundRect(o.roundRect)
            is Outline.Generic -> path.addPath(o.path)
        }
        path.translate(Offset(ix, iy))
        val travelSize = Size(size.width * 3, size.height * 3)
        val (start, end) = WorkingArc.ends(WorkingArc.travelOrigin(size, phase), travelSize)
        val arc = Brush.linearGradient(*stops, start = start, end = end)
        if (halo) drawPath(path, arc, alpha = 0.12f, style = Stroke(line * 3))
        drawPath(path, arc, style = Stroke(line))
    }
}

/** A face's ring: a circle round a round face, else the app-icon corner (22.37 %) of a tile, [WorkingArc.FACE_OUTSET] out. */
fun workingFaceShape(round: Boolean, side: Dp): Shape =
    if (round) CircleShape else RoundedCornerShape((side + WorkingArc.FACE_OUTSET * 2) * 0.2237f)
