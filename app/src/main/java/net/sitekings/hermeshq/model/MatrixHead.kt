package net.sitekings.hermeshq.model

import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The dot-matrix head (the Matrix theme; upstream App/Heads/MatrixHead.swift): a face of 20 × 20 round LEDs in one of
 * thirteen outlines, drawn by hand on a 15 × 15 grid and traced onto the finer one, lit in the bot's colour on the side
 * it turns to and fading toward the back, its slit eyes LEDs left dark. Pure value code: the grid is worked out here and
 * drawn by `ui/heads/MatrixDraw.kt`.
 */
data class MatrixDesign(
    val silhouette: MatrixSilhouette = MatrixSilhouette.ROUND,
    /** The LED colour, sRGB 0xRRGGBB. */
    val color: Long = 0x9479FF,
    /** Ink: white LEDs on a dark page, black ones on a light page. */
    val mono: Boolean = false,
    /** −1 turned to the left, +1 to the right (every head is shown turned right: [MatrixHead.SHOWN_FACING]). */
    val facing: Int = MatrixHead.SHOWN_FACING,
) {
    companion object {
        /** A head record's outline and colour (upstream `MatrixDesign(head)`): slit eyes and nothing else. */
        fun of(colour: String, form: String): MatrixDesign = MatrixDesign(
            silhouette = MatrixSilhouette.stored(form),
            color = MatrixHead.accent(colour),
            mono = colour == "ink",
        )
    }
}

/** A dot-matrix head's outline, in a record's `form`. */
enum class MatrixSilhouette(val raw: String) {
    ROUND("round"), SQUARE("square"), TALL("tall"), WIDE("wide"), PEBBLE("pebble"), CLOUD("cloud"), ARCH("arch"),
    SHIELD("shield"), DROP("drop"), LEAF("leaf"), HEX("hex"), OCTAGON("octagon"), HEART("heart");

    /** The Shapes form nearest this outline, for a dot-matrix head that becomes a Shapes head. */
    val shapesForm: String
        get() = when (this) {
            ROUND, ARCH -> "round"
            SQUARE, SHIELD -> "square"
            TALL, WIDE -> "pill"
            PEBBLE -> "blob"
            CLOUD -> "cloud"
            DROP, LEAF -> "drop"
            HEX, OCTAGON -> "hex"
            HEART -> "heart"
        }

    companion object {
        val RAW: List<String> = entries.map { it.raw }

        /** A saved `form`: an outline's own name, else a Shapes form as the outline nearest it. */
        fun stored(form: String): MatrixSilhouette = entries.firstOrNull { it.raw == form } ?: when (form) {
            "pill" -> TALL
            "blob" -> PEBBLE
            "triangle" -> DROP
            "star" -> OCTAGON
            else -> ROUND
        }
    }
}

/**
 * A moment of the face (upstream `MatrixPose`): where the eyes look in whole LEDs ([gaze] −2…2 across, [lift] −2…1 up
 * and down), the lids (0 open, 1 half, 2 shut), a [glitch] pattern, and [wide] (perked slits, a LED taller).
 */
data class MatrixPose(val gaze: Int = 0, val lift: Int = 0, val lids: Int = 0, val glitch: Int = 0, val wide: Boolean = false) {
    companion object {
        val REST = MatrixPose()
        /** How a head rests on screen: its eyes over to the right, at the words beside it. */
        val LOOK = MatrixPose(gaze = 1)

        /** LEDs row [row] slides sideways in glitch pattern [glitch]. */
        fun slide(glitch: Int, row: Int): Int {
            if (glitch <= 0) return 0
            val offsets = intArrayOf(0, 1, 0, -2, 0, 2, -1, 0)
            return offsets[(row / 3 * 3 + glitch * 5) % offsets.size]
        }

        /**
         * The face at a moment of a routine (upstream `MatrixAct.pose`): the eyes look (and follow the body as it turns
         * or tips) up to 2 LEDs sideways, 2 up or 1 down; lids narrow, shut, or perk wide open.
         */
        fun of(body: FaceBody, eyes: FaceEyes, lids: Double = eyes.lids): MatrixPose {
            val x = eyes.x + body.turn / 22
            val y = eyes.y + body.tip / 28
            val gaze = when { x >= 1.15 -> 2; x >= 0.32 -> 1; x <= -1.15 -> -2; x <= -0.32 -> -1; else -> 0 }
            val lift = when { y <= -1.15 -> -2; y <= -0.32 -> -1; y >= 0.38 -> 1; else -> 0 }
            val shut = if (lids >= 0.72) 2 else if (lids >= 0.24) 1 else 0
            val wide = shut == 0 && lift >= -1 && eyes.wide >= 0.45
            return MatrixPose(gaze, lift, shut, 0, wide)
        }
    }
}

/** One LED: [hole] an eye LED left dark; [light] how lit (0 grey … 1 full); [hot] how near the glint. */
data class MatrixDot(val col: Int, val row: Int, val hole: Boolean, val light: Double, val hot: Double)

object MatrixHead {
    /** LEDs across (and down) a head. */
    const val GRID = 20
    /** The grid the outlines are drawn on. */
    const val DRAWN = 15
    /** Every head turns to the right, toward the words beside it. */
    const val SHOWN_FACING = 1

    data class Cell(val col: Int, val row: Int)
    data class Box(val cx: Double, val cy: Double, val hw: Double, val hh: Double)

    /** A colour's accent (upstream `HeadTones.accent`): ink's is teal, paper's its cream. */
    fun accent(colour: String): Long = when (colour) {
        "ink" -> 0x2EC4B6
        "paper" -> 0xEFE9DB
        else -> (Head.FILL[colour] ?: 0xFF078267) and 0xFFFFFF
    }

    /** The bounds of the cells set in [body] (`[row][col]`, square). */
    fun box(body: List<BooleanArray>): Box {
        val size = body.size
        val rows = body.indices.filter { body[it].any { c -> c } }
        val cols = (0 until size).filter { col -> body.any { it[col] } }
        if (rows.isEmpty() || cols.isEmpty()) return Box(size / 2.0, size / 2.0, 1.0, 1.0)
        return Box((cols.first() + cols.last() + 1) / 2.0, (rows.first() + rows.last() + 1) / 2.0,
            (cols.last() - cols.first() + 1) / 2.0, (rows.last() - rows.first() + 1) / 2.0)
    }

    /** One outline as drawn (15 × 15, facing right): its LEDs and where the eyes go. */
    class Outline(val body: List<BooleanArray>, val eyeRow: Int, val left: Int, val right: Int) {
        fun contains(c: Cell) = c.row in 0 until DRAWN && c.col in 0 until DRAWN && body[c.row][c.col]

        companion object {
            fun parse(drawing: List<String>): Outline {
                val eyes = drawing.flatMapIndexed { row, line -> line.indices.filter { line[it] == 'o' }.map { Cell(it, row) } }
                return Outline(
                    drawing.map { line -> BooleanArray(line.length) { line[it] != '.' } },
                    eyes.firstOrNull()?.row ?: (DRAWN / 2), eyes.firstOrNull()?.col ?: (DRAWN / 2 - 2), eyes.lastOrNull()?.col ?: (DRAWN / 2 + 2),
                )
            }
        }
    }

    private val outlines = MatrixSilhouette.entries.associateWith { Outline.parse(drawing(it)) }
    private val traced = HashMap<MatrixSilhouette, List<BooleanArray>>()

    fun outline(s: MatrixSilhouette): Outline = outlines.getValue(s)

    /** The head's LEDs on the 20 × 20 grid, `[row][col]`, facing right. */
    fun leds(s: MatrixSilhouette): List<BooleanArray> = synchronized(traced) { traced.getOrPut(s) { trace(outline(s)) } }

    /**
     * A drawn outline on the head's grid: each drawn LED a square blurred by 0.85 of one, an LED lit where it is more
     * than half covered; then an LED touching fewer than two others is dropped.
     */
    fun trace(outline: Outline): List<BooleanArray> {
        val step = DRAWN.toDouble() / GRID
        val spread = 0.85 * sqrt(2.0)
        fun share(lo: Double, x: Double) = 0.5 * (erf((lo + 1 - x) / spread) - erf((lo - x) / spread))
        val body = List(GRID) { row ->
            BooleanArray(GRID) { col ->
                val x = (col + 0.5) * step
                val y = (row + 0.5) * step
                var covered = 0.0
                for (r in max(0, y.toInt() - 3)..min(DRAWN - 1, y.toInt() + 3)) {
                    val down = share(r.toDouble(), y)
                    for (c in max(0, x.toInt() - 3)..min(DRAWN - 1, x.toInt() + 3)) if (outline.body[r][c]) covered += down * share(c.toDouble(), x)
                }
                covered > 0.5
            }
        }
        var changed = true
        while (changed) {
            changed = false
            for (row in 0 until GRID) for (col in 0 until GRID) {
                if (!body[row][col]) continue
                var touching = 0
                for (dr in -1..1) for (dc in -1..1) {
                    if ((dr != 0 || dc != 0) && row + dr in 0 until GRID && col + dc in 0 until GRID && body[row + dr][col + dc]) touching++
                }
                if (touching < 2) { body[row][col] = false; changed = true }
            }
        }
        return body
    }

    /** erf to about 1e-7 (Numerical Recipes' Chebyshev erfc). */
    internal fun erf(x: Double): Double {
        val z = abs(x)
        val t = 1 / (1 + 0.5 * z)
        val r = t * exp(-z * z - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418 + t * (-0.18628806 +
            t * (0.27886807 + t * (-1.13520398 + t * (1.48851587 + t * (-0.82215223 + t * 0.17087277)))))))))
        return if (x >= 0) 1 - r else r - 1
    }

    /** Each part of the face (the two slit eyes) on the drawn grid at [lids]. */
    private fun eyeParts(o: Outline, lids: Int): List<Set<Cell>> = listOf(o.left, o.right).map { x ->
        eyeShape(lids).map { Cell(x + it.first, o.eyeRow + it.second) }.filter(o::contains).toSet()
    }.filter { it.isNotEmpty() }

    /** A slit eye's dark cells about its centre, the lids [lids] steps down. */
    fun eyeShape(lids: Int): List<Pair<Int, Int>> = when {
        lids >= 2 -> listOf(0 to 0)
        lids == 1 -> listOf(0 to 0, 0 to 1)
        else -> listOf(0 to -1, 0 to 0, 0 to 1)
    }

    private val faceCache = HashMap<String, Set<Cell>>()

    /**
     * The face's dark LEDs on the head's grid (facing right): each eye worked out on the drawn grid and scaled up on its
     * own, then moved whole LEDs for a glance or a look; perked slits gain a LED at the top.
     */
    fun faceLEDs(s: MatrixSilhouette, pose: MatrixPose): Set<Cell> = synchronized(faceCache) {
        faceCache.getOrPut("${s.raw}|${pose.gaze}|${pose.lift}|${pose.lids}|${pose.wide}") {
            val gaze = pose.gaze.coerceIn(-2, 2)
            val lift = pose.lift.coerceIn(-2, 1)
            val perk = pose.wide && pose.lids == 0 && lift >= -1
            val out = HashSet<Cell>()
            eyeParts(outline(s), pose.lids).forEachIndexed { index, part ->
                val cells = scaled(part).map { Cell(it.col + gaze, it.row + lift) }.toMutableSet()
                if (perk && index < 2 && cells.isNotEmpty()) cells += Cell(cells.first().col, cells.minOf { it.row } - 1)
                out += cells
            }
            out
        }
    }

    /**
     * One part on the head's grid: scaled to the nearest whole number of LEDs each way and centred, each LED taken where
     * the part covers more than half of it.
     */
    fun scaled(part: Set<Cell>): Set<Cell> {
        if (part.isEmpty()) return emptySet()
        val first = part.minOf { it.col }; val last = part.maxOf { it.col }
        val top = part.minOf { it.row }; val bottom = part.maxOf { it.row }
        val scale = GRID.toDouble() / DRAWN
        val samples = 4
        val w = last - first + 1; val h = bottom - top + 1
        val wide = max(1, roundHalfAway(w * scale).toInt()); val high = max(1, roundHalfAway(h * scale).toInt())
        fun start(from: Int, span: Int, count: Int): Int {
            val middle = (from + span / 2.0) * scale
            val centre = if (count % 2 == 1) roundHalfAway(middle - 0.5) + 0.5 else roundHalfAway(middle)
            return (centre - count / 2.0).toInt()
        }
        val left = start(first, w, wide); val upper = start(top, h, high)
        val out = HashSet<Cell>()
        for (row in upper until upper + high) for (col in left until left + wide) {
            var count = 0
            for (sy in 0 until samples) for (sx in 0 until samples) {
                val fx = ((col - left) + (sx + 0.5) / samples) / wide
                val fy = ((row - upper) + (sy + 0.5) / samples) / high
                if (Cell(first + (fx * w).toInt(), top + (fy * h).toInt()) in part) count++
            }
            if (count * 2 > samples * samples) out += Cell(col, row)
        }
        return out
    }

    fun smooth(a: Double, b: Double, x: Double): Double {
        val t = ((x - a) / (b - a)).coerceIn(0.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    /** Lit from above on the side the face turns to: (how lit, how near the glint). */
    fun lighting(facing: Int, box: Box, x: Double, y: Double): Pair<Double, Double> {
        val u = (x - box.cx) / max(box.hw, 1.0)
        val v = (y - box.cy) / max(box.hh, 1.0)
        val f = facing.toDouble()
        val shadow = 0.6 * v - 0.38 * f * u + 0.38 * (u * u + v * v)
        return (1 - smooth(0.25, 1.25, shadow)) to (1 - smooth(0.0, 0.62, hypot(u - 0.32 * f, v + 0.5)))
    }

    /** Every LED of [design] at [pose], row by row (mirrored for a head turned left). */
    fun dots(design: MatrixDesign, pose: MatrixPose = MatrixPose.REST): List<MatrixDot> {
        val body = leds(design.silhouette)
        val box = box(body)
        val left = design.facing < 0
        val face = faceLEDs(design.silhouette, if (left) pose.copy(gaze = -pose.gaze) else pose)
        val out = ArrayList<MatrixDot>(200)
        for (row in 0 until GRID) for (col in 0 until GRID) {
            val src = if (left) GRID - 1 - col else col
            if (!body[row][src]) continue
            val (light, hot) = lighting(design.facing, box.let { if (left) it.copy(cx = GRID - it.cx) else it }, col + 0.5, row + 0.5)
            out += MatrixDot(col, row, Cell(src, row) in face, light, hot)
        }
        return out
    }

    /** The LEDs at the outline's edge, [depth] deep (a light running round it flares these). */
    fun rim(s: MatrixSilhouette, depth: Int = 2): List<Cell> {
        val body = leds(s)
        fun lit(c: Int, r: Int) = r in 0 until GRID && c in 0 until GRID && body[r][c]
        val out = ArrayList<Cell>()
        for (row in 0 until GRID) for (col in 0 until GRID) {
            if (!body[row][col]) continue
            if ((1..depth).any { d -> !lit(col - d, row) || !lit(col + d, row) || !lit(col, row - d) || !lit(col, row + d) }) out += Cell(col, row)
        }
        return out
    }

    /** Each outline LED by LED, facing right: `#` an LED, `o` the LED an eye is centred on. */
    fun drawing(s: MatrixSilhouette): List<String> = when (s) {
        MatrixSilhouette.ROUND -> listOf(
            ".....#####.....", "...#########...", "..###########..", ".#############.", ".#############.", "###############",
            "######o###o####", "###############", "###############", "###############", ".#############.", ".#############.",
            "..###########..", "...#########...", ".....#####.....")
        MatrixSilhouette.SQUARE -> listOf(
            "...............", "...#########...", "..###########..", ".#############.", ".#############.", ".#############.",
            ".#####o###o###.", ".#############.", ".#############.", ".#############.", ".#############.", ".#############.",
            "..###########..", "...#########...", "...............")
        MatrixSilhouette.TALL -> listOf(
            "......###......", "....#######....", "...#########...", "...#########...", "..###########..", "..###########..",
            "..###########..", "..###o###o###..", "..###########..", "..###########..", "..###########..", "...#########...",
            "...#########...", "....#######....", "......###......")
        MatrixSilhouette.WIDE -> listOf(
            "...............", "...............", "....#######....", "..###########..", ".#############.", ".#############.",
            "#####o###o#####", "###############", "###############", ".#############.", ".#############.", "..###########..",
            "....#######....", "...............", "...............")
        MatrixSilhouette.PEBBLE -> listOf(
            "...............", ".......#####...", ".....#########.", "...###########.", "..#############", ".##############",
            "######o###o####", "###############", "###############", "##############.", "#############..", ".###########...",
            "..#########....", "....#####......", "...............")
        MatrixSilhouette.CLOUD -> listOf(
            "...............", ".........####..", "..###...######.", ".#####.#######.", "###############", "###############",
            "###############", "######o###o####", "###############", "###############", "###############", "###############",
            "###############", ".#############.", "...#########...")
        MatrixSilhouette.ARCH -> listOf(
            ".....#####.....", "...#########...", "..###########..", "..###########..", ".#############.", ".#############.",
            ".#############.", ".#####o###o###.", ".#############.", ".#############.", ".#############.", ".#############.",
            ".#############.", ".#############.", "..###########..")
        MatrixSilhouette.SHIELD -> listOf(
            ".#############.", "###############", "###############", "###############", "###############", "######o###o####",
            "###############", "###############", ".#############.", ".#############.", "..###########..", "...#########...",
            "....#######....", ".....#####.....", "......###......")
        MatrixSilhouette.DROP -> listOf(
            ".......#.......", "......###......", ".....#####.....", "....#######....", "...#########...", "..###########..",
            ".#############.", ".#############.", "###############", "#####o###o#####", "###############", ".#############.",
            ".#############.", "..###########..", "....#######....")
        MatrixSilhouette.LEAF -> listOf(
            "...............", "......########.", "....##########.", "...###########.", "..############.", "..############.",
            ".#####o###o###.", ".#############.", ".#############.", ".############..", ".############..", ".###########...",
            ".##########....", ".########......", "...............")
        MatrixSilhouette.HEX -> listOf(
            ".......#.......", ".....#####.....", "...#########...", ".#############.", ".#############.", ".#############.",
            ".#####o###o###.", ".#############.", ".#############.", ".#############.", ".#############.", ".#############.",
            "...#########...", ".....#####.....", ".......#.......")
        MatrixSilhouette.OCTAGON -> listOf(
            ".....#####.....", "....#######....", "...#########...", "..###########..", ".#############.", "###############",
            "###############", "######o###o####", "###############", "###############", ".#############.", "..###########..",
            "...#########...", "....#######....", ".....#####.....")
        MatrixSilhouette.HEART -> listOf(
            "...............", "..####...####..", ".######.######.", "###############", "###############", "###############",
            "#####o###o#####", ".#############.", ".#############.", "..###########..", "...#########...", "....#######....",
            ".....#####.....", "......###......", ".......#.......")
    }
}

/** Björn Ottosson's OKLab (upstream `OKLab`): colours mixed in it stay vivid in between. */
data class OKLab(val l: Double, val a: Double, val b: Double) {
    fun mixed(o: OKLab, t: Double) = OKLab(l + (o.l - l) * t, a + (o.a - a) * t, b + (o.b - b) * t)

    /** ARGB with [alpha] 0…1, clipped to sRGB. */
    fun argb(alpha: Double = 1.0): Int {
        val l_ = l + 0.3963377774 * a + 0.2158037573 * b
        val m_ = l - 0.1055613458 * a - 0.0638541728 * b
        val s_ = l - 0.0894841775 * a - 1.2914855480 * b
        val ll = l_ * l_ * l_; val mm = m_ * m_ * m_; val ss = s_ * s_ * s_
        fun gamma(c: Double): Int {
            val v = if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1 / 2.4) - 0.055
            return (v.coerceIn(0.0, 1.0) * 255).roundToInt()
        }
        val r = gamma(4.0767416621 * ll - 3.3077115913 * mm + 0.2309699292 * ss)
        val g = gamma(-1.2684380046 * ll + 2.6097574011 * mm - 0.3413193965 * ss)
        val bl = gamma(-0.0041960863 * ll - 0.7034186147 * mm + 1.7076147010 * ss)
        return ((alpha.coerceIn(0.0, 1.0) * 255).roundToInt() shl 24) or (r shl 16) or (g shl 8) or bl
    }

    companion object {
        fun of(rgb: Long): OKLab {
            fun linear(c: Double) = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            val r = linear(((rgb shr 16) and 0xFF) / 255.0)
            val g = linear(((rgb shr 8) and 0xFF) / 255.0)
            val bl = linear((rgb and 0xFF) / 255.0)
            val l_ = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * bl)
            val m_ = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * bl)
            val s_ = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * bl)
            return OKLab(
                0.2104542553 * l_ + 0.7936177850 * m_ - 0.0040720468 * s_,
                1.9779984951 * l_ - 2.4285922050 * m_ + 0.4505937099 * s_,
                0.0259040371 * l_ + 0.7827717662 * m_ - 0.8086757660 * s_,
            )
        }
    }
}

/** The LED colours of one head on one page (upstream `MatrixPalette`); [hole] null leaves the eyes as gaps. */
data class MatrixPalette(val lit: OKLab, val hot: OKLab, val unlit: OKLab, val shade: OKLab, val hole: OKLab?, val flare: OKLab) {
    companion object {
        fun make(design: MatrixDesign, dark: Boolean): MatrixPalette {
            if (design.mono) {
                val lit = OKLab(if (dark) 0.94 else 0.25, 0.0, 0.0)
                return MatrixPalette(lit, OKLab(if (dark) 1.0 else 0.36, 0.0, 0.0), OKLab(if (dark) 0.5 else 0.8, 0.0, 0.0),
                    OKLab(if (dark) 0.38 else 0.88, 0.0, 0.0), null, OKLab(if (dark) 1.0 else 0.12, 0.0, 0.0))
            }
            val base = OKLab.of(design.color)
            var lit = base.copy(l = if (dark) base.l.coerceIn(0.68, 0.80) else base.l.coerceIn(0.55, 0.64))
            val chroma = hypot(lit.a, lit.b)
            if (chroma > 0.02) {
                val want = max(chroma, 0.11)
                lit = lit.copy(a = lit.a * want / chroma, b = lit.b * want / chroma)
            }
            val hot = OKLab(min(0.97, lit.l + if (dark) 0.15 else 0.1), lit.a * 0.62, lit.b * 0.62)
            val unlit = OKLab(if (dark) 0.56 else 0.72, lit.a * 0.14, lit.b * 0.14)
            val shade = OKLab(if (dark) 0.44 else 0.78, lit.a * 0.06, lit.b * 0.06)
            val ink = OKLab(0.24, lit.a * 0.18, lit.b * 0.18)
            val flare = if (dark) OKLab(min(0.95, lit.l + 0.16), lit.a * 0.8, lit.b * 0.8)
            else OKLab(max(0.4, lit.l - 0.12), lit.a * 1.25, lit.b * 1.25)
            return MatrixPalette(lit, hot, unlit, shade, if (dark) null else ink, flare)
        }
    }
}
