package net.sitekings.hermeshq.ui.heads

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import net.sitekings.hermeshq.model.BotMood
import net.sitekings.hermeshq.model.MatrixDesign
import net.sitekings.hermeshq.model.MatrixDot
import net.sitekings.hermeshq.model.MatrixHead
import net.sitekings.hermeshq.model.MatrixPalette
import net.sitekings.hermeshq.model.MatrixPose
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * [matrix] Draws a dot-matrix head (upstream `MatrixHeadRenderer`) into a [side]-pixel square at the canvas origin, and
 * the light an acting face plays over its LEDs (upstream `MatrixAct`'s effects, worked out per frame here: a comet round
 * the outline while thinking, a radar sweep while searching, a reading line, code rain, a pulse, twinkles, a flicker).
 */
internal object MatrixDraw {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** How much of a cell a dot fills by how far apart the dots are (points): 74 % apart, up to 90 % packed tight. */
    fun fill(pitchPoints: Double): Double = 0.74 + 0.16 * MatrixHead.smooth(0.0, 1.0, (44 - pitchPoints * 15) / 22)

    /**
     * The head at [pose]; [pointSide] its size in dp (how plump the dots are). [effect] is the act's light (0…1 per LED,
     * null at rest).
     */
    fun draw(
        canvas: Canvas, design: MatrixDesign, side: Float, pointSide: Float, dark: Boolean,
        pose: MatrixPose = MatrixPose.LOOK, effect: ((MatrixHead.Cell) -> Double)? = null,
    ) = synchronized(paint) {
        val palette = MatrixPalette.make(design, dark)
        val pitch = side / MatrixHead.GRID
        val full = fill((pointSide / MatrixHead.GRID).toDouble())
        val dots = MatrixHead.dots(design, pose)
        fun colour(d: MatrixDot): Int? = if (d.hole) palette.hole?.argb() else {
            val lit = palette.lit.mixed(palette.hot, d.hot * 0.8)
            val grey = palette.shade.mixed(palette.unlit, MatrixHead.smooth(0.0, 0.5, d.light))
            grey.mixed(lit, MatrixHead.smooth(0.1, 1.0, d.light)).argb()
        }
        fun cx(d: MatrixDot) = (d.col + MatrixPose.slide(pose.glitch, d.row) + 0.5f) * pitch
        fun cy(d: MatrixDot) = (d.row + 0.5f) * pitch
        paint.shader = null
        if (dark) {
            // The light the face gives off, pooled behind it and gone before the picture's edge.
            val box = MatrixHead.box(MatrixHead.leds(design.silhouette))
            val mx = ((box.cx + design.facing * box.hw * 0.1) * pitch).toFloat()
            val my = ((box.cy - box.hh * 0.12) * pitch).toFloat()
            val reach = minOf(mx, side - mx, my, side - my)
            if (reach > 0) {
                val glow = if (design.mono) 0.12 else 0.2
                paint.shader = RadialGradient(mx, my, reach, intArrayOf(palette.lit.argb(glow), palette.lit.argb(glow * 0.45), palette.lit.argb(0.0)),
                    floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
                canvas.drawRect(0f, 0f, side, side, paint)
                paint.shader = null
            }
            // A soft bloom under the lit LEDs, kept inside the picture.
            for (d in dots) {
                if (d.hole || d.light <= 0.4) continue
                val c = colour(d) ?: continue
                val x = cx(d); val y = cy(d)
                val r = minOf(pitch * 0.62f, x, y, side - x, side - y)
                paint.color = (c and 0xFFFFFF) or ((0.16 * d.light * 255).toInt() shl 24)
                canvas.drawCircle(x, y, r, paint)
            }
        }
        for (d in dots) {
            val c = colour(d) ?: continue
            val share = if (!d.hole) full * (0.8 + 0.2 * MatrixHead.smooth(0.0, 0.6, d.light)) else full
            paint.color = c
            canvas.drawCircle(cx(d), cy(d), (pitch * share / 2).toFloat(), paint)
        }
        if (effect != null) {
            // The flare: LEDs at full light where the effect passes (never over the eyes).
            val r = (pitch * full / 2).toFloat()
            for (d in dots) {
                if (d.hole) continue
                val k = effect(MatrixHead.Cell(d.col, d.row)).coerceIn(0.0, 1.0)
                if (k < 0.02) continue
                val x = cx(d); val y = cy(d)
                if (dark) {
                    paint.color = palette.flare.argb(k * if (design.mono) 0.18 else 0.3)
                    canvas.drawCircle(x, y, minOf(pitch * 0.72f, x, y, side - x, side - y), paint)
                }
                paint.color = palette.flare.argb(k)
                canvas.drawCircle(x, y, r, paint)
            }
        }
    }

    /**
     * [moods] The light [mood] plays over a head's LEDs at [t] seconds (upstream `MatrixAct.Effect`): 0 none … 1 full.
     * The rim of the outline carries a thinking comet; the rest light the whole head.
     */
    fun effect(mood: BotMood, design: MatrixDesign, t: Double): (MatrixHead.Cell) -> Double {
        val box = MatrixHead.box(MatrixHead.leds(design.silhouette))
        val grid = MatrixHead.GRID.toDouble()
        fun angle(c: MatrixHead.Cell): Double {
            // Clockwise from the top, 0…1.
            val a = atan2((c.col + 0.5) - box.cx, -((c.row + 0.5) - box.cy)) / (2 * PI)
            return (a + 1) % 1.0
        }
        fun behind(a: Double, head: Double, tail: Double): Double {
            val d = ((head - a) % 1.0 + 1) % 1.0
            return if (d <= tail) 1 - d / tail else 0.0
        }
        return when (mood) {
            BotMood.THINKING -> {
                val rim = MatrixHead.rim(design.silhouette).toHashSet()
                val one = (t / 1.8) % 1.0
                val two = 1 - (t / 2.7) % 1.0
                fx { c -> if (c !in rim) 0.0 else max(behind(angle(c), one, 0.34), 0.45 * behind(1 - angle(c), 1 - two, 0.24)) }
            }
            BotMood.SEARCHING -> { val head = (t / 1.4) % 1.0; fx { c -> behind(angle(c), head, 0.22) } }
            BotMood.READING -> {
                val u = (t % 3.6) / 3.6
                val y = -0.14 + u * 1.28
                val fade = min(1.0, min(u / 0.14, (1 - u) / 0.14))
                fx { c -> fade * max(0.0, 1 - abs((c.row + 0.5) / grid - y) / 0.14) * 0.68 }
            }
            BotMood.RUNNING -> {
                val seed = design.color.toInt() * 31 + design.silhouette.ordinal * 7 + design.facing
                val fast = rain(seed, 13, (t / 1.4 * grid).toInt())
                val slow = rain(seed + 7, 8, (t / 2.2 * grid).toInt())
                fx { c -> max(fast(c), 0.65 * slow(c)) }
            }
            BotMood.MAKING, BotMood.DONE -> {
                val beat = (t / 0.6).toInt()
                val phase = (t / 0.6) % 1.0
                val k = sin(phase * PI)
                fx { c -> if (hash(c.col, c.row, beat) % 9 == 0) k else 0.0 }
            }
            BotMood.FAILED -> { val on = ((t / 0.09).toInt() % 3 == 0); fx { _ -> if (on && t < 1.2) 0.6 else 0.0 } }
            BotMood.MESSAGING -> {
                val r = (t % 1.6) / 1.6
                fx { c ->
                    val d = hypot((c.col + 0.5 - box.cx) / max(box.hw, 1.0), (c.row + 0.5 - box.cy) / max(box.hh, 1.0)) / 1.4
                    (1 - r) * max(0.0, 1 - abs(d - r) / 0.12)
                }
            }
            else -> { val k = 0.35 * (1 - cos((t % 1.2) / 1.2 * 2 * PI)) / 2; fx { _ -> k } }
        }
    }

    /** Falling streaks (upstream `MatrixActMasks.rain`): a bright head and a tail fading up, moved [step] LEDs down. */
    private fun rain(seed: Int, streaks: Int, step: Int): (MatrixHead.Cell) -> Double {
        val grid = MatrixHead.GRID
        val lit = DoubleArray(grid * grid)
        val columns = (0 until grid).toMutableList()
        var dice = seed.toLong() * -7046029254386353131L + 0x2545F4914F6CDD1DL
        fun next(n: Int): Int {
            dice += -7046029254386353131L
            var z = dice
            z = (z xor (z ushr 30)) * -4658895280553007687L
            z = (z xor (z ushr 27)) * -7723592293110705685L
            z = z xor (z ushr 31)
            return java.lang.Long.remainderUnsigned(z, n.toLong()).toInt()
        }
        for (i in columns.indices.reversed()) java.util.Collections.swap(columns, i, next(i + 1))
        for (n in 0 until streaks) {
            val col = columns[n % grid]
            val head = next(grid); val length = 3 + next(5)
            for (k in 0 until length) {
                val row = (((head - k + step) % grid) + grid) % grid
                val v = if (k == 0) 1.0 else 0.75 * (1 - k.toDouble() / length)
                lit[row * grid + col] = max(lit[row * grid + col], v)
            }
        }
        return { c -> if (c.row in 0 until grid && c.col in 0 until grid) lit[c.row * grid + c.col] else 0.0 }
    }

    private fun fx(f: (MatrixHead.Cell) -> Double) = f

    private fun hash(a: Int, b: Int, c: Int): Int {
        var h = a * 73856093 xor b * 19349663 xor c * 83492791
        h = h xor (h ushr 13)
        return abs(h * 0x5bd1e995)
    }
}
