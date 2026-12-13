package net.sitekings.hermeshq.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.model.BotMood
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.ui.heads.HeadPose
import net.sitekings.hermeshq.ui.heads.HeadSeat
import net.sitekings.hermeshq.ui.heads.drawActingHead
import net.sitekings.hermeshq.ui.heads.rememberHeadPlayer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import net.sitekings.hermeshq.ui.heads.drawThemedHead
import net.sitekings.hermeshq.ui.heads.MatrixDraw
import net.sitekings.hermeshq.model.MatrixPose
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A bot's robot head (spec 02 §10.4): outline, fill and slit eyes, drawn in a 1024 space. At rest it keeps still, looking
 * to the right at the words beside it. [moods] While its bot works ([working]; [liveWork] for a chat header whose chat
 * is busy, which keeps moving under Power Saver) it acts out [mood], else thinking (upstream HeadView.swift): the body
 * turns, tips, hops and squashes, the eyes look about, narrow and blink, in a shuffled order seeded by [profile] so
 * different bots never move in step. Each frame only redraws the head; `LocalHeadMotion` false keeps it still.
 */
@Composable
fun HeadView(
    head: Head,
    size: Dp,
    modifier: Modifier = Modifier,
    working: Boolean = false,
    profile: String? = null,
    mood: BotMood? = null,
    liveWork: Boolean = false,
) {
    // [photoheads] A bot that wears a photo shows it as an app-icon tile (corner 22.37 %), aspect-filled, still.
    head.photo?.let { profile ->
        val photo = net.sitekings.hermeshq.BotFaces.photos.collectAsState().value[profile]
        if (photo != null) {
            androidx.compose.foundation.Image(
                photo, null, modifier.size(size).clip(androidx.compose.foundation.shape.RoundedCornerShape(size * net.sitekings.hermeshq.BotPhotoRules.CORNER_SHARE)),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            )
            return
        }
    }
    val dark = LocalHQDark.current
    val shape = remember(head) { HeadGeometry.outline(head) }
    val compact = size < 64.dp
    // [matrix] A dot-matrix head: its LEDs drawn each frame it acts, a still picture otherwise.
    head.matrix?.let { design ->
        val shownMood = mood ?: if (working || liveWork) BotMood.THINKING else null
        val player = rememberHeadPlayer(head, profile, shownMood, liveWork)
        val points = size.value
        Canvas(modifier.size(size)) {
            val canvas = drawContext.canvas.nativeCanvas
            val side = this.size.minDimension
            val pose = player?.pose()
            if (player == null || pose == null || shownMood == null && pose.act <= 0.0) {
                MatrixDraw.draw(canvas, design, side, points, dark)
            } else {
                val effect = shownMood?.let { MatrixDraw.effect(it, design, player.frameNanos / 1e9) }
                MatrixDraw.draw(canvas, design, side, points, dark, MatrixPose.of(pose.body, pose.eyes, max(pose.eyes.lids, (pose.lidsLeft + pose.lidsRight) / 2)), effect)
            }
        }
        return
    }
    // [themes] A drawn theme's pictures, made once per head and size (drawHead then finds them cached).
    head.themed?.let { record ->
        val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }
        remember(record, px, compact) { net.sitekings.hermeshq.ui.heads.ThemedPictures.of(record, px, compact) }
    }
    val shown = mood ?: if (working || liveWork) BotMood.THINKING else null
    val player = rememberHeadPlayer(head, profile, shown, liveWork)
    if (player == null) {
        Canvas(modifier.size(size)) { drawHead(head, shape, dark, compact) }
    } else {
        Canvas(modifier.size(size)) { drawHead(head, shape, dark, compact, player.pose()) }
    }
}

/** A head drawn at one [pose] of an act (null: still), for pictures and tests of its motion. */
@Composable
internal fun HeadFrame(head: Head, size: Dp, pose: HeadPose?, modifier: Modifier = Modifier) {
    val dark = LocalHQDark.current
    val shape = remember(head) { HeadGeometry.outline(head) }
    Canvas(modifier.size(size)) { drawHead(head, shape, dark, size < 64.dp, pose) }
}

/**
 * The drawing itself, in any [DrawScope] (a view, or an offscreen bitmap for the desktop copy): [dark] is the page mode,
 * [compact] draws bolder eyes for a small picture.
 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawHead(
    head: Head, shape: HeadShape, dark: Boolean, compact: Boolean, pose: HeadPose? = null,
) {
    head.matrix?.let { design ->
        val matrixPose = pose?.let { MatrixPose.of(it.body, it.eyes, max(it.eyes.lids, (it.lidsLeft + it.lidsRight) / 2)) } ?: MatrixPose.LOOK
        MatrixDraw.draw(drawContext.canvas.nativeCanvas, design, this.size.minDimension, this.size.minDimension / density, dark, matrixPose)
        return
    }
    head.themed?.let { record ->
        val pictures = net.sitekings.hermeshq.ui.heads.ThemedPictures.of(record, this.size.minDimension.toInt(), compact) ?: return
        drawThemedHead(pictures, pose)
        return
    }
    val scale = this.size.minDimension / 1024f
    // A backdrop (v6 `tile`, upstream HeadGeometry.layout): the icon's board behind the head, which then keeps its
    // own size instead of filling the picture.
    val board = head.tile != "none"
    val darkTile = head.tile == "dark"
    val fill = when (head.color) {
        "ink" -> if (darkTile || (!board && dark)) Color(0xFFF4F4F2) else Color(0xFF0A0A0A)
        "paper" -> when (head.tile) { "color" -> Color(0xFFFFFDF8); "light" -> Color(0xFFD9D0BD); else -> Color(0xFFEFE9DB) }
        else -> Color(Head.FILL[head.color] ?: 0xFF078267)
    }
    val inkFill = head.color == "ink" && (darkTile || (!board && dark))
    val eye = if (dark || head.color == "paper" || inkFill) Color(0xFF1A1A1A) else Color.White
    withTransform({ scale(scale, scale, Offset.Zero) }) {
        if (board) {
            val frame = if (darkTile) Color.Black else Color(0xFF0A0A0A)
            val panel = when (head.tile) {
                "dark" -> Color(0xFF1C1C1E)
                "color" -> Color(HeadTiles.PANEL[head.color] ?: 0xFFF7F5F0)
                else -> Color(0xFFF7F5F0)
            }
            drawRoundRect(frame, Offset.Zero, Size(1024f, 1024f), androidx.compose.ui.geometry.CornerRadius(300f))
            drawRoundRect(panel, Offset(54f, 54f), Size(916f, 916f), androidx.compose.ui.geometry.CornerRadius(250f))
        }
        if (pose != null) {
            drawActingHead(head, shape.path, shape.seat, shape.face, fill, eye, !board && head.color == "paper", compact, pose)
            return@withTransform
        }
        drawPath(shape.path, fill)
        if (!board && head.color == "paper") drawPath(shape.path, Color(0xFFB8AD95), style = Stroke(14f))
        // Slit eyes, idle pose, leaning −20°.
        val (fx, fy, fsize) = shape.face
        val s = 300f * fsize
        val bold = if (compact) 1.2f else 1f
        val cx = 512f + (fx + 0.3f * fsize) * 300f
        val cy = 512f + (fy - 0.28f * fsize) * 300f
        val gap = 0.2f * s
        for (side in listOf(-1f, 1f)) {
            val x = cx + side * gap
            val w = 0.15f * s * bold
            val h = 0.38f * s
            rotate(-20f, pivot = Offset(x, cy)) {
                drawRoundRect(eye, topLeft = Offset(x - w / 2, cy - h / 2), size = Size(w, h), cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 2))
            }
        }
    }
}

/** A head's outline and face box, worked out once per head. */
internal typealias HeadShape = HeadGeometry.Shape

internal fun headShape(head: Head): HeadShape = HeadGeometry.outline(head)

/**
 * The desktop copy of a head (spec 1x-settings §7.5 Mirror): drawn for a light page, not compact, [px] square, as PNG.
 * 288 px is the size other clients recognise as this app's copy.
 */
fun headPng(head: Head, px: Int = 288): ByteArray {
    val image = androidx.compose.ui.graphics.ImageBitmap(px, px)
    val canvas = androidx.compose.ui.graphics.Canvas(image)
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(
        androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr, canvas, Size(px.toFloat(), px.toFloat()),
    ) { drawHead(head, headShape(head), dark = false, compact = false) }
    val out = java.io.ByteArrayOutputStream()
    image.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
    return out.toByteArray()
}

internal object HeadGeometry {
    /** A bare round head, ringed by a circle while it works (upstream `SessionsHeaderView.isRound`); anything else by its tile's corner. */
    fun isRound(head: Head): Boolean = head.form == "round" && head.tile == "none" && head.photo == null
    data class Shape(val path: Path, val face: Triple<Float, Float, Float>, val k: Float, val points: List<Offset> = emptyList()) {
        /** Its body as something round, for seating the eyes while it acts (worked out the first time it acts). */
        val seat: HeadSeat by lazy { HeadSeat(points) }
    }

    private fun around(n: Int, f: (Double) -> Pair<Double, Double>) = (0 until n).map { i -> f(i.toDouble() / n * 2 * PI - PI / 2) }

    private fun sampled(n: Int, f: (Double) -> Pair<Double, Double>) = (0 until n).map { i -> f(i.toDouble() / n * 2 * PI) }

    /** `rounded`: each corner cut to two points [c] of the way along its edges. */
    private fun cut(corners: List<Pair<Double, Double>>, c: Double) = corners.indices.flatMap { i ->
        val p = corners[i]; val a = corners[(i + corners.size - 1) % corners.size]; val b = corners[(i + 1) % corners.size]
        listOf(p.first + (a.first - p.first) * c to p.second + (a.second - p.second) * c, p.first + (b.first - p.first) * c to p.second + (b.second - p.second) * c)
    }

    fun outline(head: Head): Shape {
        val pts: List<Pair<Double, Double>> = when (head.form) {
            "blob" -> {
                val a = (head.seed % 997) / 997.0 * 2 * PI
                val b = (head.seed % 613) / 613.0 * 2 * PI
                around(40) { t -> 1.05 * cos(t) to 0.9 * sin(t) + 0.03 }.map { (x, y) ->
                    val th = atan2(y, x)
                    val m = 1 + 0.08 * (0.6 * sin(3 * th + a) + 0.4 * sin(5 * th + b))
                    x * m to y * m
                }
            }
            "square" -> around(48) { t ->
                val c = cos(t); val s = sin(t)
                sign(c) * abs(c).pow(0.3) * 0.93 to sign(s) * abs(s).pow(0.3) * 0.93
            }
            "pill" -> listOf(-1.0, 1.0).flatMap { side ->
                (0..12).map { i -> val a = side * PI / 2 + i * PI / 12; -side * 0.42 + 0.66 * cos(a) to 0.66 * sin(a) }
            }
            "hex" -> {
                val corners = (0 until 6).map { i -> val t = i * PI / 3 - PI / 2; cos(t) to sin(t) }
                corners.indices.flatMap { i ->
                    val p = corners[i]; val prev = corners[(i + 5) % 6]; val next = corners[(i + 1) % 6]
                    listOf(
                        p.first + (prev.first - p.first) * 0.2 to p.second + (prev.second - p.second) * 0.2,
                        p.first + (next.first - p.first) * 0.2 to p.second + (next.second - p.second) * 0.2,
                    )
                }
            }
            "cloud" -> {
                val circles = listOf(Triple(-.58, -.02, .44), Triple(-.14, -.36, .5), Triple(.4, -.26, .44), Triple(.72, .08, .36))
                around(72) { t ->
                    // Farthest point along the ray from the centre across the ellipse and the puffs.
                    var r = 0.0
                    val dx = cos(t); val dy = sin(t)
                    val ex = 0.98; val ey = 0.4; val oy = 0.12
                    r = max(r, rayEllipse(dx, dy, ex, ey, oy))
                    circles.forEach { (cx, cy, cr) -> r = max(r, rayCircle(dx, dy, cx, cy, cr)) }
                    (dx * r) * 1.04 - 0.06 to (dy * r) * 1.04 + 0.14
                }
            }
            // The rest of HeadGeometry.form (upstream App/Heads/HeadGeometry.swift).
            "triangle" -> cut(listOf(0.0 to -1.04, 1.06 to 0.78, -1.06 to 0.78), 0.24)
            "drop" -> sampled(48) { t -> 1.04 * sin(t) * sin(t / 2).pow(0.8) to -cos(t) * 1.06 - 0.08 }
            "star" -> cut((0 until 10).map { i ->
                val r = if (i % 2 == 1) 0.58 else 1.08
                val t = -PI / 2 + i * 2 * PI / 10
                cos(t) * r to sin(t) * r + 0.08
            }, 0.18)
            "heart" -> sampled(48) { t ->
                val s = sin(t)
                s * s * s * 1.02 to -(13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t)) / 16 - 0.12
            }
            else -> around(40) { t -> cos(t) to sin(t) }
        }
        val face = when (head.form) {
            "triangle" -> Triple(0f, 0.3f, 0.86f)
            "drop" -> Triple(0f, 0.34f, 0.9f)
            "star" -> Triple(0f, 0.12f, 0.78f)
            "heart" -> Triple(-0.04f, 0.08f, 0.9f)
            "pill" -> Triple(0f, -0.02f, 0.92f)
            "hex" -> Triple(0f, -0.02f, 1f)
            "cloud" -> Triple(-0.02f, 0.1f, 0.92f)
            else -> Triple(0f, -0.04f, 1f)
        }
        // Fit: bounds in 1024 space → k = min(984/w, 984/h), centred.
        val xs = pts.map { 512 + it.first * 300 }; val ys = pts.map { 512 + it.second * 300 }
        val w = xs.max() - xs.min(); val h = ys.max() - ys.min()
        val k = min(984 / w, 984 / h)
        val cx = (xs.max() + xs.min()) / 2; val cy = (ys.max() + ys.min()) / 2
        // On a backdrop the head is not fitted (upstream `placement` returns nil for a tiled head).
        val fitted = if (head.tile != "none") xs.indices.map { i -> xs[i].toFloat() to ys[i].toFloat() }
        else xs.indices.map { i -> ((xs[i] - cx) * k + 512).toFloat() to ((ys[i] - cy) * k + 512).toFloat() }
        val path = catmullRom(fitted)
        // Eyes stay in the unfitted 1024 space (matches the reference renderer's test vectors).
        return Shape(path, face, k.toFloat(), fitted.map { Offset(it.first, it.second) })
    }

    private fun rayEllipse(dx: Double, dy: Double, a: Double, b: Double, oy: Double): Double {
        // Solve (t dx / a)^2 + ((t dy - oy) / b)^2 = 1 for the positive t.
        val A = dx * dx / (a * a) + dy * dy / (b * b)
        val B = -2 * dy * oy / (b * b)
        val C = oy * oy / (b * b) - 1
        val d = B * B - 4 * A * C
        return if (d < 0) 0.0 else (-B + sqrt(d)) / (2 * A)
    }

    private fun rayCircle(dx: Double, dy: Double, cx: Double, cy: Double, r: Double): Double {
        val b = -2 * (dx * cx + dy * cy)
        val c = cx * cx + cy * cy - r * r
        val d = b * b - 4 * c
        return if (d < 0) 0.0 else max(0.0, (-b + sqrt(d)) / 2)
    }

    private fun catmullRom(p: List<Pair<Float, Float>>): Path {
        val path = Path()
        val n = p.size
        path.moveTo(p[0].first, p[0].second)
        for (i in 0 until n) {
            val p0 = p[(i - 1 + n) % n]; val p1 = p[i]; val p2 = p[(i + 1) % n]; val p3 = p[(i + 2) % n]
            path.cubicTo(
                p1.first + (p2.first - p0.first) / 6, p1.second + (p2.second - p0.second) / 6,
                p2.first - (p3.first - p1.first) / 6, p2.second - (p3.second - p1.second) / 6,
                p2.first, p2.second,
            )
        }
        path.close()
        return path
    }
}

/** A coloured backdrop's panel per colour (upstream `HeadTones.tones`). */
internal object HeadTiles {
    val PANEL: Map<String, Long> = mapOf(
        "ink" to 0xFFF7F5F0, "mint" to 0xFFBDEEDF, "teal" to 0xFFAEE6EE, "sky" to 0xFFBCD9FF, "lilac" to 0xFFD7CCFF,
        "pink" to 0xFFFFC7E1, "coral" to 0xFFFFC4B6, "peach" to 0xFFFFDAB6, "butter" to 0xFFFFDAB6, "lime" to 0xFFB3E8C6,
        "paper" to 0xFFE7E1D3, "red" to 0xFFF9B8B7, "grass" to 0xFFB3E8C6, "forest" to 0xFFB0CEBF, "cobalt" to 0xFFB4C4FF,
        "denim" to 0xFFB8C4E0, "grape" to 0xFFD0B8F9, "plum" to 0xFFD5BAD9, "magenta" to 0xFFF4AFD5, "rose" to 0xFFFFC7E1,
        "wine" to 0xFFE3B4C2, "caramel" to 0xFFD5C2B7, "cocoa" to 0xFFD5C2B7, "slate" to 0xFFCACED4,
    )
}
