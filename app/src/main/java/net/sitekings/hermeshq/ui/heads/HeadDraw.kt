package net.sitekings.hermeshq.ui.heads

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import net.sitekings.hermeshq.model.FaceEyes
import net.sitekings.hermeshq.model.Head
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

// Drawing a Shapes head while it acts, in the head's 1024 space (upstream HeadView.swift `bodyTransform`,
// `playVectorEyes`, `lidScale`). A soft head (no backdrop) keeps its outline facing you and slides its face over its
// round front as it turns and tips, its eyes each seated on it; it squashes, rolls, hops and wobbles on after each move.
// A head on a backdrop turns as a flat picture in perspective inside the board, its eyes gliding and blinking as one.

private const val SIDE = 1024.0
/** From where a head stands (0.94 of the way down) up to its middle (upstream stage anchor and `middle`). */
private const val FOOT_Y = 0.94 * SIDE
private const val MIDDLE = 0.44 * SIDE
private const val DEGREE = PI / 180

/**
 * A soft head's body as something round (upstream `FaceSolid`, simplified to one cushion): its middle, how far its
 * edge is each way facing ahead, and how far its front stands out, so a point on the face can be seated as it turns.
 */
internal class HeadSeat(points: List<Offset>) {
    val middleX: Double = points.sumOf { it.x.toDouble() } / max(points.size, 1)
    val middleY: Double = points.sumOf { it.y.toDouble() } / max(points.size, 1)
    /** Where its soft body stands, for its wobble: under its middle, at its lowest point. */
    val footX: Double = middleX
    val footY: Double = points.maxOfOrNull { it.y.toDouble() } ?: SIDE
    private val rest = DoubleArray(BINS)
    val depth: Double

    init {
        val n = points.size
        for (b in 0 until BINS) {
            val a = 2 * PI * b / BINS
            val dx = cos(a)
            val dy = sin(a)
            var far = 0.0
            for (i in 0 until n) {
                val p = points[i]
                val q = points[(i + 1) % n]
                val ax = p.x - middleX
                val ay = p.y - middleY
                val ex = (q.x - p.x).toDouble()
                val ey = (q.y - p.y).toDouble()
                val denom = dx * ey - dy * ex
                if (abs(denom) < 1e-9) continue
                val t = (ax * ey - ay * ex) / denom
                val s = (ax * dy - ay * dx) / denom
                if (t > 0 && s >= -1e-9 && s <= 1 + 1e-9) far = max(far, t)
            }
            rest[b] = far
        }
        for (b in 0 until BINS) if (rest[b] <= 0) rest[b] = max(rest[(b + BINS - 1) % BINS], rest[(b + 1) % BINS])
        val radius = if (n == 0) 1.0 else points.sumOf { hypot(it.x - middleX, it.y - middleY) } / n
        depth = 0.6 * radius
    }

    /** How a face drawn at a point moves as the body turns and tips (degrees): how far; how wide and high it shows; how
     *  far it faces you; and how much nearer it is. */
    class Seat(val dx: Double, val dy: Double, val wide: Double, val high: Double, val facing: Double, val scale: Double)

    fun seat(px: Double, py: Double, turn: Double, tip: Double): Seat {
        val qx = px - middleX
        val qy = py - middleY
        var at = atan2(qy, qx) / (2 * PI) * BINS
        if (at < 0) at += BINS
        val low = at.toInt() % BINS
        val k = at - at.toInt()
        val r = max(rest[low] * (1 - k) + rest[(low + 1) % BINS] * k, 1e-6)
        val share = min(hypot(qx, qy) / r, 0.95)
        val pz = depth * sqrt(max(0.0, 1 - share.pow(2 / FULLNESS)))
        val ct = cos(tip * DEGREE); val st = sin(tip * DEGREE); val cu = cos(turn * DEGREE); val su = sin(turn * DEGREE)
        fun turned(x: Double, y: Double, z: Double): DoubleArray {
            val y2 = y * ct + z * st
            val z2 = -y * st + z * ct
            return doubleArrayOf(x * cu + z2 * su, y2, -x * su + z2 * cu)
        }
        fun near(z: Double) = 1 / max(0.2, 1 - z / (SIDE * 2.5))
        val rot = turned(qx, qy, pz)
        val nowNear = near(rot[2])
        val restNear = near(pz)
        var nx = qx / (r * r)
        var ny = qy / (r * r)
        var nz = pz / max(depth * depth, 1e-9)
        val len = max(sqrt(nx * nx + ny * ny + nz * nz), 1e-12)
        nx /= len; ny /= len; nz /= len
        val across = turned(1.0, 0.0, -nx / nz)
        val down = turned(0.0, 1.0, -ny / nz)
        return Seat(
            rot[0] * nowNear - qx * restNear, rot[1] * nowNear - qy * restNear,
            abs(across[0]), abs(down[1]), turned(nx, ny, nz)[2], min(max(nowNear / restNear, 0.78), 1.18),
        )
    }

    private companion object {
        const val BINS = 72
        /** How round its front is (1 a lens; less, fuller toward its edge, like a cushion). */
        const val FULLNESS = 0.72
    }
}

/** Smooth soft clamp into (−1, 1) when a leading look overshoots 1 (upstream `softUnit`). */
internal fun softUnit(v: Double): Double {
    val a = abs(v)
    if (a <= 0.85) return v
    return (if (v < 0) -1 else 1) * (0.85 + 0.15 * tanh((a - 0.85) / 0.15))
}

/** A look past 1 eased on a little further (upstream `beyond`). */
private fun beyond(v: Double): Double = if (abs(v) <= 1) v else (if (v < 0) -1 else 1) * (1 + 0.35 * tanh((abs(v) - 1) / 0.35))

private fun clamp(v: Double, lo: Double, hi: Double) = min(max(v, lo), hi)

/** One eye: where its middle is, its size, its lean (degrees, + clockwise) and how much it shows. */
private class EyeDraw(val x: Double, val y: Double, val w: Double, val h: Double, val angle: Double, val alpha: Double) {
    fun mixed(o: EyeDraw, k: Double): EyeDraw {
        fun m(a: Double, b: Double) = a + (b - a) * k
        return EyeDraw(m(x, o.x), m(y, o.y), m(w, o.w), m(h, o.h), m(angle, o.angle), m(alpha, o.alpha))
    }
}

private fun DrawScope.drawEye(color: Color, e: EyeDraw) {
    if (e.alpha <= 0.01) return
    val w = e.w.toFloat()
    val h = e.h.toFloat()
    val x = e.x.toFloat()
    val y = e.y.toFloat()
    rotate(e.angle.toFloat(), pivot = Offset(x, y)) {
        drawRoundRect(color, Offset(x - w / 2, y - h / 2), Size(w, h), CornerRadius(min(w, h) / 2), alpha = e.alpha.toFloat())
    }
}

/**
 * The head acting [pose], drawn in its 1024 space (the board, when it has one, already drawn): its outline in [fill]
 * (with [paperEdge] round a paper head off a board), its eyes in [eye], bolder when [compact].
 */
internal fun DrawScope.drawActingHead(
    head: Head, path: Path, seat: HeadSeat, face: Triple<Float, Float, Float>,
    fill: Color, eye: Color, paperEdge: Boolean, compact: Boolean, pose: HeadPose,
) {
    val board = head.tile != "none"
    val body = pose.body
    val (fx, fy, fsize) = face
    val s = 300.0 * fsize
    val bold = if (compact) 1.2 else 1.0
    val gap = 0.2 * s
    val eyeW = 0.15 * s * bold
    val eyeH = 0.38 * s
    // At rest the eyes are over to the right and up, leaning −20° (HeadGeometry.pose(.idle)); acting, they're centred.
    val idleX = 512 + (fx + 0.3 * fsize) * 300
    val idleY = 512 + (fy - 0.28 * fsize) * 300
    val centreX = 512 + fx * 300.0
    val centreY = 512 + fy * 300.0

    val canvas = drawContext.canvas
    canvas.save()
    if (board) canvas.clipPath(Path().apply { addRoundRect(RoundRect(54f, 54f, 970f, 970f, CornerRadius(250f))) })
    canvas.nativeCanvas.concat(if (board) flatMatrix(body) else softMatrix(body))
    if (!board) {
        // Its soft body runs on after each move: squashed about where it stands, its top leaning on.
        val j = pose.jelly
        val m = android.graphics.Matrix()
        m.setValues(floatArrayOf((1 + j.squash).toFloat(), (-j.lean).toFloat(), 0f, 0f, (1 - j.squash).toFloat(), 0f, 0f, 0f, 1f))
        m.preTranslate(-seat.footX.toFloat(), -seat.footY.toFloat())
        m.postTranslate(seat.footX.toFloat(), seat.footY.toFloat())
        canvas.nativeCanvas.concat(m)
    }
    drawPath(path, fill)
    if (paperEdge) drawPath(path, Color(0xFFB8AD95), style = Stroke(14f))

    val eyes = pose.eyes
    if (board) {
        // Bitmap eyes: they glide as one (upstream `reachFactor`; a head on a board isn't fitted, so k is 1) and blink
        // about their middle.
        val rx = 0.065 * SIDE
        val dx = softUnit(eyes.x) * rx
        val dy = softUnit(eyes.y) * rx * 0.85
        val shut = clamp((pose.lidsLeft + pose.lidsRight) / 2, 0.0, 1.0)
        val sx = 1 + 0.1 * shut
        val sy = max(0.08, (1 + clamp(eyes.wide, 0.0, 1.0) * 0.14) * (1 - 0.9 * shut))
        for (side in listOf(-1.0, 1.0)) {
            drawEye(eye, EyeDraw(idleX + side * gap * sx + dx, idleY + dy, eyeW * sx, eyeH * sy, -20.0, 1.0))
        }
    } else {
        for ((index, sideSign) in listOf(-1.0, 1.0).withIndex()) {
            val restX = centreX + sideSign * gap
            val restY = centreY
            val totalTurn = body.turn + beyond(eyes.x) * FaceEyes.ACROSS
            val totalTip = body.tip + beyond(eyes.y) * FaceEyes.DOWN
            val seated = seat.seat(restX, restY, totalTurn, totalTip)
            // Drawing closer when leaning in, wider gazing up.
            val focus = clamp(body.tip / 20, -0.5, 1.0)
            val convergeX = -sideSign * gap * 0.055 * focus
            val shut = if (index == 0) pose.lidsLeft else pose.lidsRight
            val wideBoost = clamp(eyes.wide, 0.0, 1.0) * 0.16
            val asym = clamp(eyes.tilt, -1.0, 1.0) * 0.075 * sideSign
            val baseW = eyeW * clamp(seated.wide * seated.scale, 0.12, 1.25)
            val baseH = eyeH * clamp(seated.high * seated.scale, 0.2, 1.25)
            val w = max(eyeW * 0.22, baseW * (1 + 0.16 * shut - 0.04 * wideBoost))
            val open = max(0.0, (1 + wideBoost + asym + pose.drift[3]) * (1 - 0.9 * shut))
            val h = max(eyeW * 0.42, baseH * open)
            // The upper lid drops further than the lower one lifts.
            val lidDrop = (baseH - h) * 0.22 * shut - wideBoost * baseH * 0.06
            val x = restX + seated.dx + convergeX + SIDE * pose.drift[index]
            val y = restY + seated.dy + lidDrop + SIDE * pose.drift[2]
            val saccade = tanh(pose.gazeVelX * 0.11) * 0.08
            val dome = 0.045 * softUnit(eyes.x) * softUnit(eyes.y)
            val curious = 0.04 * clamp(eyes.tilt, -1.0, 1.0)
            val angle = 0.13 * tanh((saccade + dome + curious) / 0.13) / DEGREE
            val f = clamp((seated.facing - 0.05) / 0.25, 0.0, 1.0)
            val acting = EyeDraw(x, y, w, h, angle, f * f * (3 - 2 * f))
            val idle = EyeDraw(idleX + sideSign * gap, idleY, eyeW, eyeH, -20.0, 1.0)
            drawEye(eye, idle.mixed(acting, pose.act))
        }
    }
    canvas.restore()
}

/** A soft head's body (upstream `bodyTransform(solid: true)`): squashed about where it stands, rolled about its middle, moved. */
private fun softMatrix(b: net.sitekings.hermeshq.model.FaceBody): android.graphics.Matrix = android.graphics.Matrix().apply {
    setScale((1 + b.squash).toFloat(), (1 - b.squash).toFloat(), 512f, FOOT_Y.toFloat())
    postRotate(b.roll.toFloat(), 512f, (FOOT_Y - MIDDLE).toFloat())
    postTranslate((b.x * SIDE).toFloat(), (b.y * SIDE).toFloat())
}

/**
 * A head on a backdrop (upstream `bodyTransform(solid: false)`): squashed about where it stands, then tipped, turned and
 * rolled about its middle in perspective (a camera 2.5 sides away), then moved.
 */
internal fun flatMatrix(b: net.sitekings.hermeshq.model.FaceBody): android.graphics.Matrix {
    val cx = 512.0
    val cy = FOOT_Y - MIDDLE
    val ct = cos(b.tip * DEGREE); val st = sin(b.tip * DEGREE)
    val cu = cos(b.turn * DEGREE); val su = sin(b.turn * DEGREE)
    val cr = cos(b.roll * DEGREE); val sr = sin(b.roll * DEGREE)
    val d = SIDE * 2.5
    val tx = cx + b.x * SIDE
    val ty = cy + b.y * SIDE
    // About the middle: tip (top toward you), turn (right side away), roll, then divide by depth and move.
    val wx = su / d
    val wy = st * cu / d
    val m = android.graphics.Matrix()
    m.setValues(
        floatArrayOf(
            (cr * cu + tx * wx).toFloat(), (-cr * st * su - sr * ct + tx * wy).toFloat(), tx.toFloat(),
            (sr * cu + ty * wx).toFloat(), (-sr * st * su + cr * ct + ty * wy).toFloat(), ty.toFloat(),
            wx.toFloat(), wy.toFloat(), 1f,
        ),
    )
    m.preTranslate(-cx.toFloat(), -cy.toFloat())
    m.preScale((1 + b.squash).toFloat(), (1 - b.squash).toFloat(), 512f, FOOT_Y.toFloat())
    return m
}
