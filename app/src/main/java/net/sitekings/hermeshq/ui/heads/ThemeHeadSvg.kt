package net.sitekings.hermeshq.ui.heads

import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.settings.bots.HeadRecord
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** How a themed head is posed (upstream `HeadState`): the app draws it plain, so only Dots' lamps read it. */
enum class HeadState(val raw: String) { IDLE("idle"), THINKING("thinking"), SPEAKING("speaking"), DONE("done"), OFFLINE("offline") }

/**
 * The Robot, Dots, Orb, Pixel and Emoji heads (upstream App/Heads/ThemeHeadSVG.swift, itself ported line for line from
 * the web app's `src/ui-heads/robot.ts`, `parts.ts` and `render.ts`). Each builds the same SVG markup the web builds,
 * numbers printed as JavaScript prints them; [SvgMini] draws it. Pure value code.
 */
object ThemeHeadSvg {
    private const val TAU = PI * 2
    private data class P(val x: Double, val y: Double)

    // MARK: JavaScript number semantics

    /** `Math.round`: halves go up, toward +∞. */
    fun round(v: Double): Double = floor(v + 0.5)
    /** A number as a template literal prints it (integers without ".0", -0 as "0"). */
    fun js(v: Double): String {
        if (v == floor(v) && abs(v) < 1e21) return (v.toLong()).toString()
        return v.toBigDecimal().stripTrailingZeros().toPlainString()
    }
    /** robot.ts / parts.ts `n`: a whole number. */
    fun n(v: Double): String = js(round(v))
    /** render.ts `n`: one decimal place. */
    fun n1(v: Double): Double = round(v * 10) / 10

    // MARK: Tones (`robot.ts:11-37`)

    data class Tone(val panel: String, val accent: String, val light: String, val deep: String)
    const val INK = "#0A0A0A"
    val tones: Map<String, Tone> = mapOf(
        "ink" to Tone("#F7F5F0", "#2EC4B6", "#A8F0E8", "#148F86"),
        "mint" to Tone("#BDEEDF", "#078267", "#B4F8E4", "#045845"),
        "teal" to Tone("#AEE6EE", "#057E93", "#B8F2FB", "#005564"),
        "sky" to Tone("#BCD9FF", "#2770D9", "#CBE0FF", "#0048A2"),
        "lilac" to Tone("#D7CCFF", "#795CDF", "#DDD3FF", "#5321B5"),
        "pink" to Tone("#FFC7E1", "#CC3582", "#FFD3E8", "#9C025D"),
        "coral" to Tone("#FFC4B6", "#CD422C", "#FFD5CB", "#9F1B04"),
        "peach" to Tone("#FFDAB6", "#C15003", "#FFE3C4", "#8E3901"),
        "butter" to Tone("#FFDAB6", "#C15003", "#FFE3C4", "#8E3901"),
        "lime" to Tone("#B3E8C6", "#03843C", "#C2ECD1", "#065B28"),
        "paper" to Tone("#E7E1D3", "#EFE9DB", "#FFFFFF", "#8F8672"),
        "red" to Tone("#F9B8B7", "#DE2627", "#FAC6C5", "#9B1B1A"),
        "grass" to Tone("#B3E8C6", "#03843C", "#C2ECD1", "#065B28"),
        "forest" to Tone("#B0CEBF", "#23784E", "#BFD8CC", "#195437"),
        "cobalt" to Tone("#B4C4FF", "#2E5BFF", "#C2CFFF", "#2040B3"),
        "denim" to Tone("#B8C4E0", "#3A5BA8", "#C6CFE6", "#294076"),
        "grape" to Tone("#D0B8F9", "#7C3AED", "#D9C6FA", "#5729A6"),
        "plum" to Tone("#D5BAD9", "#8A3F96", "#DDC7E1", "#612C69"),
        "magenta" to Tone("#F4AFD5", "#D91585", "#F6BFDD", "#980F5C"),
        "rose" to Tone("#FFC7E1", "#CC3582", "#FFD3E8", "#9C025D"),
        "wine" to Tone("#E3B4C2", "#B03055", "#E8C3CE", "#7B223C"),
        "caramel" to Tone("#D5C2B7", "#8A5638", "#DDCEC5", "#613C27"),
        "cocoa" to Tone("#D5C2B7", "#8A5638", "#DDCEC5", "#613C27"),
        "slate" to Tone("#CACED4", "#6B7688", "#D4D7DC", "#4B535F"),
    )
    fun tone(color: String): Tone = tones[color] ?: tones.getValue("mint")

    // MARK: The icon's parts (`parts.ts:8-19`)

    const val FRAME = "M350 0h324c101 0 151 0 205 17 60 22 106 68 128 128 17 54 17 104 17 205v324c0 101 0 151-17 205-22 60-68 106-128 128-54 17-104 17-205 17h-324c-101 0-151 0-205-17-60-22-106-68-128-128-17-54-17-104-17-205v-324c0-101 0-151 17-205 22-60 68-106 128-128 54-17 104-17 205-17z"
    const val PANEL = "M322 54h380c77 0 116 0 157 13 46 17 81 52 98 98 13 41 13 80 13 157v380c0 77 0 116-13 157-17 46-52 81-98 98-41 13-80 13-157 13h-380c-77 0-116 0-157-13-46-17-81-52-98-98-13-41-13-80-13-157v-380c0-77 0-116 13-157 17-46 52-81 98-98 41-13 80-13 157-13z"
    private const val DOME = "M600 199c99 3 198 34 252 123 28 46 41 103 44 156 4 55-2 110-32 158-14 23-34 45-58 61-49 33-147 51-206 60-34 5-67 8-100 10-32 2-64 6-95 5-69-1-95-5-153-44-21-14-41-29-56-48-34-42-47-95-49-148-1-28 0-56 6-84 14-65 40-105 90-148 18-16 35-27 57-38 74-37 217-65 300-63z"
    private const val VISOR = "M725 364c13-1 22-2 33-1 10 0 21 3 31 7 45 16 69 50 80 95 3 14 6 30 8 45 4 34-1 64-21 92-19 28-48 44-79 55-17 5-41 10-62 15-20 5-41 11-61 15-42 8-83 14-125 18-21 3-46 6-63 6-58 3-109-18-135-72-4-10-7-22-10-31-3-15-6-31-8-46-5-45 7-86 43-116 17-15 36-22 58-27 17-4 42-8 62-11 42-8 83-15 125-22 21-4 41-7 62-11 21-4 45-9 62-11z"
    private const val SHOULDERS = "M205 1034l7-34c7-26 13-51 24-75 15-32 35-60 64-82 26-19 60-33 92-40 61-14 160-13 223-6 19 2 36 4 53 9 78 22 129 76 154 152 5 14 7 28 10 42l8 34z"
    private const val NECK = "M410 728c26-20 163-25 186-6 11 9 4 28 6 40 2 9 3 17 6 24 3 7 13 16 10 20-4 7-43-1-63 0-19 1-37 4-55 7-18 3-37 8-55 13-18 6-45 25-53 20-10-6 3-67 6-78 3-14 0-31 12-40z"
    private const val SHOULDER_LIGHTS = "M240 968c20-48 36-86 79-118 13-10 27-18 41-26-53 20-87 41-108 96-6 16-9 31-12 48zM352 858c64-25 136-50 205-54 23-1 47 1 71 2-24-4-47-8-71-8-24-1-48 3-72 8-49 11-89 28-133 52zM503 968c9-34 15-72 43-98 12-11 30-18 46-24 17-6 35-10 53-11 17-1 36 1 52 7 16 5 31 17 44 29 13 11 25 26 35 41 9 15 14 33 21 50-5-18-8-37-16-53-9-16-21-32-34-45-13-13-29-26-46-32-36-14-77-9-112 5-17 6-36 15-49 27-12 13-21 32-27 50-6 17-7 36-10 54z"
    private const val NECK_LIGHT_A = "M522 772c9 1 17 1 26 0 41-1 35-9 49 32 1-4 2-9 2-13 0-29-16-30-39-27-13 2-25 4-38 8z"
    private const val NECK_LIGHT_B = "M414 772c-9 14-13 30-11 46 10-14 15-29 11-46z"
    private const val TUFT = "M262 302l26-13 16-7 23-12 9-3 28-4-4-13 28 11 18 1-5-14 31 21 18 6 8 3-4-12 30 22 22 9 10 9 14 4 67 34 25 15-4 1-16-4-34 8 8-16-8-2-56 20 14-35-8-3-55 32 17-46-6-2-43 34 13-43-6-2-56 42 14-51-6-1-34 35 10-38-6-1-38 32 10-30-6 1-33 20 9-14-36 7z"
    private const val DOME_LIGHTS = "M278 293c-7 4-15 7-22 11-36 20-66 55-82 93-6 15-9 32-12 48 6-15 12-31 19-45 22-43 61-76 97-107zM268 330c-9 7-18 14-26 22-22 27-32 61-38 94 13-30 26-61 45-89 6-9 13-18 19-27zM296 346c-32 26-50 57-62 96 20-33 41-64 62-96zM455 241c48-2 92-7 141 0 15 3 31 6 46 9-72-27-113-27-187-9zM566 252c39 10 77 18 115 33 9 4 18 8 27 12 9 4 18 9 26 14 18 9 34 21 50 33-15-14-29-27-46-39-9-5-18-10-27-15-52-28-87-33-145-38zM738 240c20 10 41 18 58 32 52 42 69 116 79 178 0-38-2-64-14-101-12-33-29-65-59-85-19-13-42-18-64-24zM860 634c-9 9-18 19-27 27-16 14-36 25-53 37 40-12 61-25 80-64z"

    // MARK: Outline helpers (`parts.ts:21-63`)

    private fun around(count: Int, at: (Double) -> P): List<P> = (0 until count).map { at(it.toDouble() / count * TAU - PI / 2) }

    private fun cloud(): List<P> {
        val puffs = listOf(Triple(-0.58, -0.02, 0.44), Triple(-0.14, -0.36, 0.5), Triple(0.4, -0.26, 0.44), Triple(0.72, 0.08, 0.36))
        val origin = P(0.0, 0.12)
        return around(72) { t ->
            val d = P(cos(t), sin(t))
            var reach = 1 / sqrt((d.x / 0.98).pow(2) + (d.y / 0.4).pow(2))
            for ((cx, cy, r) in puffs) {
                val x = cx - origin.x
                val y = cy - origin.y
                val b = d.x * x + d.y * y
                val q = b * b - (x * x + y * y - r * r)
                if (q >= 0) reach = max(reach, b + sqrt(q))
            }
            P(origin.x + d.x * reach, origin.y + d.y * reach)
        }
    }

    private fun sign(v: Double): Double = if (v > 0) 1.0 else if (v < 0) -1.0 else v

    private fun superellipse(w: Double, h: Double, power: Double, count: Int = 40): List<P> = around(count) { t ->
        val c = cos(t)
        val s = sin(t)
        P(sign(c) * abs(c).pow(power) * w, sign(s) * abs(s).pow(power) * h)
    }

    private fun wobble(points: List<P>, seed: Long, amount: Double): List<P> {
        val a = (seed % 997).toDouble() / 997 * TAU
        val b = (seed % 613).toDouble() / 613 * TAU
        return points.map { p ->
            val t = atan2(p.y, p.x)
            val k = 1 + amount * (sin(3 * t + a) * 0.6 + sin(5 * t + b) * 0.4)
            P(p.x * k, p.y * k)
        }
    }

    /** A closed Catmull-Rom spline through the points, as a path and as a dense outline to cut highlights from. */
    private fun spline(p: List<P>): Pair<String, List<P>> {
        val count = p.size
        val dense = ArrayList<P>()
        val d = StringBuilder("M${n(p[0].x)} ${n(p[0].y)}")
        for (i in 0 until count) {
            val p0 = p[(i - 1 + count) % count]; val p1 = p[i]; val p2 = p[(i + 1) % count]; val p3 = p[(i + 2) % count]
            val c1 = P(p1.x + (p2.x - p0.x) / 6, p1.y + (p2.y - p0.y) / 6)
            val c2 = P(p2.x - (p3.x - p1.x) / 6, p2.y - (p3.y - p1.y) / 6)
            d.append("C${n(c1.x)} ${n(c1.y)} ${n(c2.x)} ${n(c2.y)} ${n(p2.x)} ${n(p2.y)}")
            for (step in 0 until 6) {
                val t = step / 6.0
                val u = 1 - t
                dense.add(P(
                    u.pow(3) * p1.x + 3 * u * u * t * c1.x + 3 * u * t * t * c2.x + t.pow(3) * p2.x,
                    u.pow(3) * p1.y + 3 * u * u * t * c1.y + 3 * u * t * t * c2.y + t.pow(3) * p2.y,
                ))
            }
        }
        return d.append("Z").toString() to dense
    }

    // MARK: Faces (`parts.ts:65-111`)

    private data class Paint(val ink: String, val accent: String, val light: String, val deep: String, val paper: String)
    private const val HEART = "M0 .8C-.6 .4-1 0-1-.35C-1-.75-.55-.95-.25-.8C-.1-.72 0-.6 0-.5C0-.6 .1-.72 .25-.8C.55-.95 1-.75 1-.35C1 0 .6 .4 0 .8Z"
    private const val SPARK = "M0-1Q.14-.14 1 0Q.14 .14 0 1Q-.14 .14-1 0Q-.14-.14 0-1Z"
    private val LEFT = P(-115.0, 31.0)
    private val RIGHT = P(162.0, -18.0)

    private fun iconEyes(c: Paint) =
        "<g transform=\"translate(-595 -534)\"><path d=\"M553 556a73 111-7 1 1-145 18 73 111-7 1 1 145-18z\" fill=\"${c.accent}\"/><path d=\"M454 458a73 111-7 0 1 97 90 260 260 0 0 1-97-90z\" fill=\"${c.light}\"/><path d=\"M554 584a73 111-7 1 1-142-70 73 111-7 0 0 142 70z\" fill=\"${c.deep}\"/><ellipse cx=\"446\" cy=\"516\" rx=\"25\" ry=\"31\" fill=\"#FFF\"/><ellipse cx=\"480\" cy=\"554\" rx=\"10\" ry=\"11\" fill=\"#FFF\"/><ellipse cx=\"533\" cy=\"614\" rx=\"10\" ry=\"11\" fill=\"#FFF\"/><path d=\"M817 509a60 110-7 1 1-120 14 60 110-7 1 1 120-14z\" fill=\"${c.accent}\"/><path d=\"M730 412a60 110-7 0 1 85 86 240 240 0 0 1-85-86z\" fill=\"${c.light}\"/><path d=\"M818 543a60 110-7 1 1-117-86 60 110-7 0 0 117 86z\" fill=\"${c.deep}\"/><ellipse cx=\"730\" cy=\"466\" rx=\"22\" ry=\"29\" fill=\"#FFF\"/><ellipse cx=\"763\" cy=\"504\" rx=\"9\" ry=\"10\" fill=\"#FFF\"/><ellipse cx=\"801\" cy=\"568\" rx=\"10\" ry=\"11\" fill=\"#FFF\"/></g>"

    private fun faceMarkup(face: String, c: Paint, id: String): String {
        var serial = 0
        /** A glossy gem cut to any outline: a deep underside, a light cap, and three specks, as the icon's eyes. */
        fun gem(at: P, k: Double, shape: String, w: Double, h: Double, paint0: Paint? = null, specks: Boolean = true, lid: Double? = null): String {
            val paint = paint0 ?: c
            val clip = "${id}e$serial"
            serial += 1
            val cut = lid?.let { "<clipPath id=\"${clip}l\"><path d=\"M-200 ${js(-28 - it * 200)}L200 ${js(-28 + it * 200)}V300H-200Z\"/></clipPath>" } ?: ""
            val out = StringBuilder("<g transform=\"translate(${js(at.x)} ${js(at.y)}) rotate(-7) scale(${js(k)})\">$cut<g${if (lid == null) "" else " clip-path=\"url(#${clip}l)\""}><clipPath id=\"$clip\">$shape</clipPath><g clip-path=\"url(#$clip)\"><rect x=\"${js(-w - 20)}\" y=\"${js(-h - 20)}\" width=\"${js(2 * w + 40)}\" height=\"${js(2 * h + 40)}\" fill=\"${paint.deep}\"/><g transform=\"translate(${n(w * 0.14)} ${n(-h * 0.16)})\" fill=\"${paint.accent}\">$shape</g><path d=\"M${js(-w * 0.4)} ${js(-h - 20)}H${js(w + 20)}V${js(h * 0.3)}A${js(w * 3.2)} ${js(w * 3.2)} 0 0 1 ${js(-w * 0.4)} ${js(-h - 20)}Z\" fill=\"${paint.light}\"/></g>")
            if (specks) {
                out.append("<ellipse cx=\"${n(-w * 0.42)}\" cy=\"${n(-h * 0.42)}\" rx=\"${n(min(w, h) * 0.32)}\" ry=\"${n(min(w, h) * 0.4)}\" fill=\"#FFF\"/><circle cx=\"${n(w * 0.02)}\" cy=\"${n(-h * 0.08)}\" r=\"${n(max(7.0, w * 0.13))}\" fill=\"#FFF\"/><circle cx=\"${n(w * 0.5)}\" cy=\"${n(h * 0.45)}\" r=\"${n(max(7.0, w * 0.13))}\" fill=\"#FFF\"/>")
            }
            out.append("</g>")
            lid?.let { out.append("<path d=\"M-92 ${n(-28 - it * 92)}L92 ${n(-28 + it * 92)}\" stroke=\"${paint.light}\" stroke-width=\"13\" stroke-linecap=\"round\"/>") }
            return out.append("</g>").toString()
        }
        fun oval(rx: Double, ry: Double) = "<ellipse rx=\"${js(rx)}\" ry=\"${js(ry)}\"/>"
        fun both(draw: (P, Double) -> String) = draw(LEFT, 1.0) + draw(RIGHT, 0.86)
        /** A lit line: the gem's three tones as a stroke. */
        fun glow(at: P, k: Double, d: String, w: Double = 36.0) =
            "<g transform=\"translate(${js(at.x)} ${js(at.y)}) rotate(-7) scale(${js(k)})\" fill=\"none\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><path d=\"$d\" stroke=\"${c.deep}\" stroke-width=\"${js(w)}\"/><path d=\"$d\" transform=\"translate(3 -6)\" stroke=\"${c.accent}\" stroke-width=\"${js(w - 10)}\"/><path d=\"$d\" transform=\"translate(5 -11)\" stroke=\"${c.light}\" stroke-width=\"${n(w * 0.22)}\" stroke-dasharray=\"${js(w * 1.6)} 999\"/></g>"
        val pinkish = c.copy(accent = "#FF5C93", light = "#FFC2D6", deep = "#C92C62")
        return when (face) {
            "visor" -> iconEyes(c)
            "pill" -> both { a, k -> gem(a, k, oval(50.0, 104.0), 50.0, 104.0) }
            "dots" -> both { a, k -> gem(a, k, oval(62.0, 62.0), 62.0, 62.0) }
            "surprised" -> both { a, k -> gem(a, k, oval(86.0, 100.0), 86.0, 100.0) }
            "happy" -> both { a, k -> glow(a, k, "M-70 38Q0 -96 70 38", 48.0) }
            "content" -> both { a, k -> glow(a, k, "M-70 -30Q0 92 70 -30", 48.0) }
            "sleepy" -> both { a, k -> glow(a, k, "M-66 10H66", 44.0) } +
                "<path d=\"M196 -150h42l-42 46h42\" fill=\"none\" stroke=\"${c.light}\" stroke-width=\"11\" stroke-linecap=\"round\" stroke-linejoin=\"round\" transform=\"rotate(-7)\"/>"
            "wink" -> gem(LEFT, 1.0, oval(62.0, 100.0), 62.0, 100.0) + glow(RIGHT, 0.86, "M-70 38Q0 -96 70 38", 48.0)
            "bars" -> both { a, k -> gem(a, k, "<rect x=\"-36\" y=\"-100\" width=\"72\" height=\"200\" rx=\"34\"/>", 36.0, 100.0) }
            "side" -> both { a, k -> gem(P(a.x + 34, a.y - 6), k, oval(58.0, 98.0), 58.0, 98.0) }
            "angry" -> gem(LEFT, 1.0, oval(70.0, 96.0), 70.0, 96.0, c, true, 0.3) + gem(RIGHT, 0.86, oval(70.0, 96.0), 70.0, 96.0, c, true, -0.3)
            "worried" -> gem(LEFT, 1.0, oval(70.0, 96.0), 70.0, 96.0, c, true, -0.26) + gem(RIGHT, 0.86, oval(70.0, 96.0), 70.0, 96.0, c, true, 0.26)
            "heart" -> both { a, k -> gem(a, k, "<path transform=\"scale(88 98)\" d=\"$HEART\"/>", 88.0, 92.0, pinkish) }
            "sparkle" -> both { a, k ->
                gem(a, k, "<path transform=\"scale(84 112)\" d=\"$SPARK\"/>", 84.0, 112.0, c, false) +
                    "<circle cx=\"${js(a.x - 16 * k)}\" cy=\"${js(a.y - 22 * k)}\" r=\"${js(12 * k)}\" fill=\"#FFF\"/>"
            }
            "dizzy" -> both { a, k -> glow(a, k, "M-56 -56L56 56M56 -56L-56 56", 42.0) }
            else -> glow(P(22.0, 8.0), 1.0, "M-200 0H200", 62.0) +
                "<path d=\"M-150 -6h120\" transform=\"rotate(-7)\" stroke=\"#FFF\" stroke-width=\"12\" stroke-linecap=\"round\"/>"
        }
    }

    private fun mouthMarkup(mouth: String, c: Paint): String {
        fun lit(d: String) =
            "<g transform=\"translate(26 112) rotate(-7)\" fill=\"none\" stroke-linecap=\"round\" stroke-linejoin=\"round\"><path d=\"$d\" stroke=\"${c.deep}\" stroke-width=\"19\"/><path d=\"$d\" transform=\"translate(1 -3)\" stroke=\"${c.light}\" stroke-width=\"11\"/></g>"
        return when (mouth) {
            "smile" -> lit("M-34 -8Q0 24 34 -8")
            "open" -> "<g transform=\"translate(26 116) rotate(-7)\"><ellipse rx=\"20\" ry=\"24\" fill=\"${c.deep}\"/><ellipse cx=\"2\" cy=\"-4\" rx=\"14\" ry=\"17\" fill=\"${c.light}\"/></g>"
            "cat" -> lit("M-40 -8Q-20 22 0 -6Q20 22 40 -8")
            "grille" -> lit("M-36 -12V14M-12 -12V14M12 -12V14M36 -12V14")
            else -> ""
        }
    }

    // MARK: Robot (`robot.ts`)

    private fun turned(a: Double, b: Double): Double = abs((((a - b) % 360) + 540) % 360 - 180)
    private fun degrees(t: Double): Double = t * 180 / PI

    /** A round head with two pointed ears. */
    private fun eared(): List<P> = around(96) { t ->
        val a = degrees(t)
        val ear = max(0.0, 1 - min(turned(a, -134.0), turned(a, -46.0)) / 21)
        P(cos(t) * (1 + 0.46 * ear) * 1.06, sin(t) * (0.86 + 0.6 * ear) + 0.1)
    }

    private fun corners(list: List<P>, cut: Double): List<P> = list.indices.flatMap { i ->
        val p = list[i]; val a = list[(i + list.size - 1) % list.size]; val b = list[(i + 1) % list.size]
        listOf(P(p.x + (a.x - p.x) * cut, p.y + (a.y - p.y) * cut), P(p.x + (b.x - p.x) * cut, p.y + (b.y - p.y) * cut))
    }

    private class Model(
        val points: () -> List<P>, val size: Double, val at: P, val eyes: Pair<Double, Double>,
        val up: P? = null, val tilt: Double? = null, val soft: Boolean = false,
    )

    private val models: Map<String, Model> = mapOf(
        "blob" to Model({
            around(40) { t ->
                val r = 1 + 0.04 * sin(2 * t + 1.3) + 0.025 * sin(3 * t + 0.4)
                P(r * cos(t) * 1.12, r * sin(t) * 0.92)
            }
        }, 0.86, P(522.0, 486.0), 0.14 to 0.78, soft = true),
        "puff" to Model({ superellipse(1.1, 0.86, 0.42, 48) }, 0.86, P(522.0, 506.0), 0.1 to 0.8),
        "pebble" to Model({ superellipse(1.2, 0.72, 0.6, 48) }, 0.86, P(522.0, 548.0), 0.04 to 0.78),
        "shield" to Model({ superellipse(1.0, 0.88, 0.4, 48).map { P(it.x * (1 - 0.17 * it.y), it.y) } }, 0.88, P(522.0, 500.0), 0.02 to 0.78),
        "diamond" to Model({ corners(around(6) { t -> P(cos(t + PI / 2) * 1.08, sin(t + PI / 2) * 0.98) }, 0.22) }, 0.9, P(522.0, 478.0), 0.06 to 0.78),
        "cat" to Model(::eared, 0.8, P(522.0, 526.0), 0.22 to 0.78, up = P(0.0, -1.0)),
        "ghost" to Model({
            (0 until 9).map { i -> val t = PI + i / 8.0 * PI; P(cos(t) * 0.9, sin(t) * 0.88 - 0.12) } +
                listOf(P(0.92, 0.35), P(0.92, 0.86), P(0.61, 0.66), P(0.3, 0.9), P(0.0, 0.7), P(-0.3, 0.9), P(-0.61, 0.66), P(-0.92, 0.86), P(-0.92, 0.35))
        }, 0.86, P(522.0, 510.0), -0.1 to 0.78, tilt = -3.0),
        "cloud" to Model(::cloud, 0.94, P(506.0, 524.0), 0.2 to 0.7, tilt = 0.0, soft = true),
        "heart" to Model({
            around(48) { t ->
                val u = t + PI / 2
                P(sin(u).pow(3) * 1.08, -(13 * cos(u) - 5 * cos(2 * u) - 2 * cos(3 * u) - cos(4 * u)) / 16 + 0.1)
            }
        }, 0.9, P(522.0, 474.0), -0.22 to 0.7, tilt = 0.0),
        "star" to Model({
            around(10) { t ->
                val r = if (round((t + PI / 2) / TAU * 10).toInt() % 2 != 0) 0.66 else 1.1
                P(cos(t) * r, sin(t) * r + 0.06)
            }
        }, 0.86, P(522.0, 548.0), 0.14 to 0.78, tilt = 0.0),
        "drop" to Model({
            listOf(P(0.0, -1.04), P(0.3, -0.62), P(0.7, -0.1), P(0.86, 0.36), P(0.64, 0.8), P(0.0, 0.98), P(-0.64, 0.8), P(-0.86, 0.36), P(-0.7, -0.1), P(-0.3, -0.62))
        }, 0.8, P(522.0, 540.0), 0.36 to 0.8, tilt = 0.0),
    )

    class Geometry(
        val d: String, val inset: String, val lights: String, val antenna: Pair<Double, Double>, val antenna2: Pair<Double, Double>,
        val ear: Pair<Double, Double>, val tuft: String, val at: Pair<Double, Double>, val k: Double,
    )
    private val domeGeometry = Geometry(DOME, DOME, DOME_LIGHTS, 0.0 to 0.0, 742.0 to 262.0, 0.0 to 0.0, "", 595.0 to 534.0, 1.0)
    private val geometryCache = ConcurrentHashMap<String, Geometry>()

    fun geometry(shape: String, seed: Long): Geometry {
        val model = models[shape] ?: return domeGeometry
        val key = "$shape:${if (model.soft) seed else 0}"
        geometryCache[key]?.let { return it }
        val r = 370 * model.size
        val cx = model.at.x
        val cy = model.at.y
        val tilt = (model.tilt ?: -5.0) * PI / 180
        fun turn(p: P) = P(p.x * cos(tilt) - p.y * sin(tilt), p.x * sin(tilt) + p.y * cos(tilt))
        var flat = model.points()
        if (model.soft) flat = wobble(flat, seed, 0.02)
        // The visor takes the head's width where the eyes sit.
        val outline = spline(flat).second
        val across = outline.filter { abs(it.y - model.eyes.first) < 0.1 }.map { it.x }
        val left = across.minOrNull() ?: 0.0
        val right = across.maxOrNull() ?: 0.0
        val tall = (outline.maxOf { it.y }) - (outline.minOf { it.y })
        val k = min((right - left) * r * model.eyes.second / 564, tall * r * 0.6 / 344)
        val eye = turn(P(right - (right - left) * 0.035 - 564 * k / r / 2, model.eyes.first))
        val unit = flat.map(::turn)
        val (d, dense) = spline(unit.map { P(cx + it.x * r, cy + it.y * r) })
        fun pull(p: P, by: Double): P {
            val dx = p.x - cx
            val dy = p.y - cy
            var len = sqrt(dx * dx + dy * dy)
            if (len == 0.0) len = 1.0
            return P(p.x - dx / len * by, p.y - dy / len * by)
        }
        fun bearing(p: P) = degrees(atan2(p.y - cy, p.x - cx))
        /** A tapered white cut just inside the edge, between two bearings (0 = right, -90 = top). */
        fun crescent(from: Double, to: Double, gap: Double, thick: Double): String {
            data class Spot(val i: Int, val p: P, val a: Double)
            val span = ArrayList<Spot>()
            dense.forEachIndexed { i, p ->
                val a = (((bearing(p) - from) % 360) + 360) % 360
                if (a <= to - from) span.add(Spot(i, p, a))
            }
            span.sortWith(compareBy<Spot>({ it.a }, { it.i }))
            if (span.size < 3) return ""
            val outer = span.map { pull(it.p, gap) }
            val inner = outer.indices.map { i ->
                val swell = max(0.0, sin(PI * i / (span.size - 1))).pow(0.6)
                pull(outer[i], gap + thick * swell)
            }
            return "M" + (outer + inner.reversed()).joinToString("L") { "${n(it.x)} ${n(it.y)}" } + "Z"
        }
        val lights = crescent(-182.0, -132.0, 26.0, 26.0) + crescent(-172.0, -140.0, 66.0, 16.0) + crescent(-100.0, -66.0, 30.0, 15.0) +
            crescent(-54.0, -8.0, 26.0, 28.0) + crescent(18.0, 54.0, 22.0, 14.0) + crescent(70.0, 112.0, 40.0, 9.0)
        fun furthest(dx: Double, dy: Double): P = dense.drop(1).fold(dense[0]) { best, p ->
            if ((p.x - cx) * dx + (p.y - cy) * dy > (best.x - cx) * dx + (best.y - cy) * dy) p else best
        }
        val up = model.up ?: P(-0.42, -0.9)
        val top = pull(furthest(up.x, up.y), 26.0)
        val negated = -up.x
        val top2 = pull(furthest(if (negated == 0.0) 0.42 else negated, up.y), 26.0)
        val side = furthest(-1.0, 0.25)
        val brow = furthest(-0.34, -0.94)
        val result = Geometry(
            d, spline(unit.map { P(cx + it.x * (r - 24), cy + it.y * (r - 24)) }).first, lights,
            (top.x - 362) to (top.y - 268), top2.x to top2.y, (side.x + 44 - 207) to (side.y - 598),
            "translate(${n(brow.x + 6)} ${n(brow.y + 60)}) scale(${js(round(model.size * 100) / 100)}) translate(-392 -262)",
            (cx + eye.x * r) to (cy + eye.y * r), k,
        )
        geometryCache[key] = result
        return result
    }

    /** The glass the eyes sit behind, around 0,0 at the icon's size. `line` keeps the keyline's weight. */
    private fun visorMarkup(kind: String, tone: Tone, line: Double, id: String): String {
        val key = "fill=\"$INK\" stroke=\"#FFF\" stroke-width=\"${js(line)}\""
        if (kind == "goggles") {
            fun lens(at: P, rx: Double, ry: Double) =
                "<g transform=\"translate(${js(at.x)} ${js(at.y)}) rotate(-7)\"><ellipse rx=\"${js(rx + 22)}\" ry=\"${js(ry + 22)}\" $key/><ellipse rx=\"${js(rx)}\" ry=\"${js(ry)}\" fill=\"${tone.deep}\" opacity=\".36\"/><ellipse rx=\"${js(rx)}\" ry=\"${js(ry)}\" fill=\"none\" stroke=\"#FFF\" stroke-width=\"${n(line * 0.7)}\" opacity=\".55\"/><path d=\"M${js(-rx * 0.8)} ${js(-ry * 0.2)}A${js(rx)} ${js(ry)} 0 0 1 ${js(-rx * 0.1)} ${js(-ry * 0.92)}\" fill=\"none\" stroke=\"#FFF\" stroke-width=\"${js(line * 1.4)}\" stroke-linecap=\"round\" opacity=\".5\"/></g>"
            return "<path d=\"M${js(LEFT.x)} ${js(LEFT.y)}L${js(RIGHT.x)} ${js(RIGHT.y)}\" stroke=\"#FFF\" stroke-width=\"${js(46 + line * 2)}\"/><path d=\"M${js(LEFT.x)} ${js(LEFT.y)}L${js(RIGHT.x)} ${js(RIGHT.y)}\" stroke=\"$INK\" stroke-width=\"46\"/>" +
                lens(LEFT, 104.0, 132.0) + lens(RIGHT, 90.0, 116.0)
        }
        if (kind == "screen") {
            return "<g transform=\"rotate(-7)\"><rect x=\"-272\" y=\"-164\" width=\"544\" height=\"328\" rx=\"78\" $key/><rect x=\"-246\" y=\"-138\" width=\"492\" height=\"276\" rx=\"54\" fill=\"${tone.deep}\" opacity=\".4\"/><path d=\"M-246 -30L-96 -138H24L-246 60Z\" fill=\"#FFF\" opacity=\".1\"/></g>"
        }
        if (kind == "none") return ""
        return "<g transform=\"translate(-595 -534)\"><clipPath id=\"${id}g\"><path d=\"$VISOR\"/></clipPath><path d=\"$VISOR\" fill=\"$INK\"/><path d=\"M300 560L640 330H760L300 650Z\" fill=\"#FFF\" opacity=\".08\" clip-path=\"url(#${id}g)\"/><path d=\"$VISOR\" fill=\"none\" stroke=\"#FFF\" stroke-width=\"${js(line)}\"/></g>"
    }

    private const val CHROME_TOP = "#FFFFFF"
    private const val CHROME_MID = "#C9D0DA"
    private const val CHROME_LOW = "#7C8592"

    /** Just the robot (no tile), for the tile to be put behind. A finished bot smiles; one that can't be reached sleeps. */
    private fun robotMarkup(head: HeadRecord, tone: Tone, state: HeadState?, id: String): String {
        val geo = geometry(head.shape, head.seed)
        val isDome = models[head.shape] == null
        val paint = Paint(INK, tone.accent, tone.light, tone.deep, tone.panel)
        fun moved(by: Pair<Double, Double>, inner: String) =
            if (by.first != 0.0 || by.second != 0.0) "<g transform=\"translate(${n(by.first)} ${n(by.second)})\">$inner</g>" else inner
        // The shell: ink like the icon, painted in the bot's colour (all of it, or just the head), or chrome.
        val painted = head.shell != "ink"
        val chrome = head.shell == "chrome"
        val skin = if (chrome) "url(#${id}m)" else tone.accent
        val under = if (chrome) CHROME_LOW else tone.deep
        val coat = if (painted && head.shell != "duo") skin else INK
        val defs = StringBuilder("<clipPath id=\"${id}n\"><rect y=\"700\" width=\"1024\" height=\"92\"/></clipPath>")
        if (chrome) defs.append("<linearGradient id=\"${id}m\" x1=\".2\" y1=\"0\" x2=\".7\" y2=\"1\"><stop offset=\"0\" stop-color=\"$CHROME_TOP\"/><stop offset=\".5\" stop-color=\"$CHROME_MID\"/><stop offset=\"1\" stop-color=\"$CHROME_LOW\"/></linearGradient>")
        if (painted) defs.append("<clipPath id=\"${id}s\"><path d=\"${geo.d}\"/></clipPath>")
        val edge = "stroke=\"$INK\" stroke-width=\"14\" stroke-linejoin=\"round\""
        val skull = if (painted) {
            "<path d=\"${geo.d}\" fill=\"$under\" $edge/><g clip-path=\"url(#${id}s)\"><path d=\"${geo.d}\" fill=\"$skin\" transform=\"translate(-22 -28)\"/></g><path d=\"${geo.d}\" fill=\"none\" $edge/>"
        } else "<path d=\"${geo.d}\" fill=\"$INK\"/>"
        fun torso(clip: String) = "<path d=\"${if (clip.isEmpty()) SHOULDERS + NECK else NECK}\" fill=\"$coat\"${if (coat == INK) "" else " $edge"}$clip/>"

        // On top: the icon's bulb, two of them, a bolt, or a halo.
        val stem = "M284 160q56 26 78 108"
        val bolt = "M286 56L384 150L338 164L392 276L282 172L330 158Z"
        val kinds = mapOf(
            "bulb" to (
                "<path d=\"$stem\" fill=\"none\" stroke=\"${tone.panel}\" stroke-width=\"56\" stroke-linecap=\"round\"/><circle cx=\"270\" cy=\"147\" r=\"62\" fill=\"${tone.panel}\"/>" to
                    "<path d=\"$stem\" fill=\"none\" stroke=\"$INK\" stroke-width=\"40\" stroke-linecap=\"round\"/><path d=\"M322 181q30 19 46 63\" fill=\"none\" stroke=\"#FFF\" stroke-width=\"9\" stroke-linecap=\"round\"/><circle cx=\"270\" cy=\"147\" r=\"54\" fill=\"$INK\"/><g class=\"dh-bulb\"><circle cx=\"270\" cy=\"147\" r=\"42\" fill=\"${tone.accent}\"/><path d=\"M306 168a42 42 0 0 1-72 0a60 60 0 0 0 72 0z\" fill=\"${tone.deep}\"/><circle cx=\"254\" cy=\"130\" r=\"11\" fill=\"#FFF\"/></g>"
                ),
            "bolt" to (
                "<path d=\"$bolt\" fill=\"${tone.panel}\" stroke=\"${tone.panel}\" stroke-width=\"44\" stroke-linejoin=\"round\"/>" to
                    "<path d=\"$bolt\" fill=\"$INK\" stroke=\"$INK\" stroke-width=\"28\" stroke-linejoin=\"round\"/><g class=\"dh-bulb\"><path d=\"$bolt\" fill=\"${tone.accent}\"/><path d=\"M286 56L384 150L338 164L310 110Z\" fill=\"${tone.light}\"/></g>"
                ),
            "ring" to (
                "<ellipse cx=\"400\" cy=\"168\" rx=\"150\" ry=\"44\" transform=\"rotate(-9 400 168)\" fill=\"none\" stroke=\"${tone.panel}\" stroke-width=\"58\"/>" to
                    "<g transform=\"rotate(-9 400 168)\" fill=\"none\"><ellipse cx=\"400\" cy=\"168\" rx=\"150\" ry=\"44\" stroke=\"$INK\" stroke-width=\"42\"/><g class=\"dh-bulb\"><ellipse cx=\"400\" cy=\"168\" rx=\"150\" ry=\"44\" stroke=\"${tone.accent}\" stroke-width=\"22\"/><path d=\"M262 150a150 44 0 0 1 150-26\" stroke=\"${tone.light}\" stroke-width=\"9\" stroke-linecap=\"round\"/></g></g>"
                ),
        )
        val kind = kinds[if (head.antenna == "twin") "bulb" else head.antenna]
        fun second(inner: String) = if (head.antenna == "twin") {
            "<g transform=\"translate(${n(geo.antenna2.first + 362 * 0.8)} ${n(geo.antenna2.second - 268 * 0.8)}) scale(-.8 .8)\">$inner</g>"
        } else ""
        // A halo floats over the crown, so it is drawn over the head; the rest grow from behind it.
        val floats = head.antenna == "ring"
        val antennaHalo = kind?.let { moved(geo.antenna, it.first) + second(it.first) } ?: ""
        val antenna = kind?.let { moved(geo.antenna, it.second) + second(it.second) } ?: ""

        // At the near ear: the icon's headset, a bolt, or a fin.
        val ears = mapOf(
            "headset" to "<path d=\"M246 594a58 95-4 1 1-116 8 58 95-4 1 1 116-8zm27 6a66 109 2 1 1-132-4 66 109 2 1 1 132 4z\" fill=\"${tone.panel}\" stroke=\"${tone.panel}\" stroke-width=\"16\" stroke-linejoin=\"round\"/><path d=\"M273 600a66 109 2 1 1-132-4 66 109 2 1 1 132 4z\" fill=\"$INK\"/><path d=\"M246 594a58 95-4 1 1-116 8 58 95-4 1 1 116-8z\" fill=\"$INK\"/><path d=\"M148 539a51 88-4 1 1 61 142 51 88-4 0 0-61-142z\" fill=\"#FFF\"/>",
            "bolts" to "<g transform=\"rotate(-6 190 600)\"><rect x=\"118\" y=\"548\" width=\"112\" height=\"104\" rx=\"26\" fill=\"${tone.panel}\" stroke=\"${tone.panel}\" stroke-width=\"16\"/><rect x=\"118\" y=\"548\" width=\"112\" height=\"104\" rx=\"26\" fill=\"$INK\"/><rect x=\"96\" y=\"574\" width=\"46\" height=\"52\" rx=\"14\" fill=\"$INK\" stroke=\"${tone.panel}\" stroke-width=\"8\"/><path d=\"M158 566v68M186 566v68\" stroke=\"#FFF\" stroke-width=\"9\" stroke-linecap=\"round\"/><circle cx=\"119\" cy=\"600\" r=\"9\" fill=\"${tone.accent}\"/></g>",
            "fins" to "<path d=\"M236 520L74 452Q116 596 226 676Z\" fill=\"${tone.panel}\" stroke=\"${tone.panel}\" stroke-width=\"30\" stroke-linejoin=\"round\"/><path d=\"M236 520L74 452Q116 596 226 676Z\" fill=\"$INK\" stroke=\"$INK\" stroke-width=\"12\" stroke-linejoin=\"round\"/><path d=\"M214 532L112 490Q140 572 206 636Z\" fill=\"${tone.accent}\"/><path d=\"M196 528L118 494Q128 528 150 560Z\" fill=\"${tone.light}\"/>",
        )
        val ear = ears[head.ears]?.let { moved(geo.ear, it) } ?: ""
        val soft = if (painted) " opacity=\".85\"" else ""
        val lights = if (isDome) "<path d=\"$TUFT${geo.lights}\" fill=\"#FFF\"$soft/>"
        else "<clipPath id=\"${id}h\"><path d=\"${geo.inset}\"/></clipPath><path d=\"${geo.lights}\" fill=\"#FFF\"$soft/><g clip-path=\"url(#${id}h)\"$soft><path d=\"$TUFT\" transform=\"${geo.tuft}\" fill=\"#FFF\"/></g>"
        val blush = if (head.blush) "<g fill=\"#FF7FA8\" transform=\"rotate(-7)\"><ellipse cx=\"-222\" cy=\"104\" rx=\"30\" ry=\"17\"/><ellipse cx=\"258\" cy=\"104\" rx=\"24\" ry=\"15\"/></g>" else ""
        val eyes = when (state) { HeadState.DONE -> "happy"; HeadState.OFFLINE -> "sleepy"; else -> head.face }
        val opener = if (isDome) "<g>" else "<clipPath id=\"${id}v\"><path d=\"${geo.d}\"/></clipPath><g clip-path=\"url(#${id}v)\">"
        val face = opener + "<g transform=\"translate(${n(geo.at.first)} ${n(geo.at.second)}) scale(${js(round(geo.k * 100) / 100)})\">" +
            visorMarkup(if (eyes == "scanner" && head.visor == "goggles") "band" else head.visor, tone, round(8 / geo.k * 1.15), id) +
            "<g class=\"dh-face\">${faceMarkup(eyes, paint, id)}</g>${mouthMarkup(head.mouth, paint)}$blush</g></g>"
        return defs.toString() + torso("") + "<path d=\"$SHOULDER_LIGHTS\" fill=\"#FFF\"${if (painted && head.shell != "duo") " opacity=\".8\"" else ""}/>" +
            "<g class=\"dh-body\">${if (floats) "" else antennaHalo}<path d=\"${geo.d}\" fill=\"${tone.panel}\" stroke=\"${tone.panel}\" stroke-width=\"${if (painted) 30 else 16}\" stroke-linejoin=\"round\"/>${if (floats) "" else antenna}" +
            torso(" clip-path=\"url(#${id}n)\"") + skull +
            "<path d=\"$NECK_LIGHT_A\" fill=\"${if (coat == INK) tone.panel else "#FFF"}\"/><path d=\"$NECK_LIGHT_B\" fill=\"#FFF\"/>$lights$ear$face${if (floats) antennaHalo + antenna else ""}</g>"
    }

    // MARK: Tiles (`render.ts:29-37`)

    private class Made(val frame: String, val panel: String, val defs: String = "", val body: String)
    private class Ground(val frame: String, val panel: String, val mark: String, val dark: Boolean, val defs: String)

    private fun ground(head: HeadRecord, tone: Tone, id: String): Ground = when (head.tile) {
        "light" -> Ground(INK, "#F7F5F0", INK, false, "")
        "color" -> Ground(INK, tone.panel, INK, false, "")
        else -> Ground(
            "#000", "url(#${id}k)", "#FFFFFF", true,
            "<radialGradient id=\"${id}k\" cx=\".5\" cy=\".12\" r=\"1\"><stop offset=\"0\" stop-color=\"#2B2B33\"/><stop offset=\".6\" stop-color=\"#121216\"/><stop offset=\"1\" stop-color=\"#08080A\"/></radialGradient>",
        )
    }

    // MARK: Dots (`render.ts:39-135`)

    private val lampEyes: Map<String, Pair<String, String>> = linkedMapOf(
        "visor" to (".........|.1111111.|.1111111.|.........|........." to ".....|11111|....."),
        "pill" to (".........|..11.11..|..11.11..|..11.11..|........." to ".....|.1.1.|.1.1."),
        "dots" to (".........|.........|..1...1..|.........|........." to ".....|.1.1.|....."),
        "surprised" to (".........|.111.111.|.111.111.|.111.111.|........." to "11.11|11.11|....."),
        "happy" to (".........|..1...1..|.1.1.1.1.|.........|........." to ".1.1.|1.1.1|....."),
        "content" to (".........|.........|.1.1.1.1.|..1...1..|........." to ".....|1.1.1|.1.1."),
        "wink" to (".........|..11.....|..11.111.|..11.....|........." to ".....|.1...|.1.11"),
        "sleepy" to (".........|.........|.........|.111.111.|........." to ".....|.....|11.11"),
        "bars" to (".........|.........|.111.111.|.111.111.|........." to ".....|11.11|....."),
        "side" to (".........|.111.111.|...1...1.|...1...1.|........." to "11.11|.1..1|....."),
        "angry" to (".........|.1.....1.|.11...11.|.111.111.|........." to "1...1|11.11|....."),
        "worried" to (".........|...1.1...|..11.11..|.111.111.|........." to ".1.1.|11.11|....."),
        "heart" to (".........|.4.4.4.4.|.444.444.|..4...4..|........." to "4.4.4|44444|.4.4."),
        "sparkle" to (".........|..1...1..|.111.111.|..1...1..|........." to ".1.1.|11111|.1.1."),
        "dizzy" to (".........|.1.1.1.1.|..1...1..|.1.1.1.1.|........." to "1.1.1|.1.1.|1.1.1"),
        "scanner" to (".........|.........|.2212222.|.........|........." to ".....|22122|....."),
    )
    private val lampMouths: Map<String, Pair<String, String>> = linkedMapOf(
        "none" to (".........|........." to ".....|....."),
        "smile" to ("..2...2..|...222..." to "2...2|.222."),
        "open" to ("...222...|...222..." to ".222.|.222."),
        "cat" to (".2.2.2.2.|..2.2.2.." to "2.2.2|.2.2."),
        "grille" to ("...222...|........." to ".222.|....."),
    )

    private class Lamp { var v = 0.0; var hot = false; var hole = false; var pink = false }

    /** Whether a Dots head shows a face (eyes over the lamps): its Face pattern, or Ring or Bloom with Eyes on. */
    fun hasFace(head: HeadRecord): Boolean = head.pattern == "face" || (head.eyes && (head.pattern == "ring" || head.pattern == "bloom"))

    private fun dots(head: HeadRecord, tone: Tone, id: String, compact: Boolean, state: HeadState?): Made {
        val small = compact
        val grid = if (small) 5 else 9
        val pitch = if (small) 158.0 else 86.0
        val mid = (grid - 1) / 2.0
        val step = if (small) 2.0 else 1.0
        val g = ground(head, tone, id)
        val random = Head.Companion.Mulberry(head.seed)
        val phase = random.next() * TAU
        val twist = random.next()
        val plain = head.color == "ink" || head.color == "paper"
        val accent = if (plain) g.mark else if (g.dark) tone.accent else tone.deep
        val lamp = Array(grid) { Array(grid) { Lamp() } }
        fun each(set: (Double, Double, Double, Double) -> Pair<Double, Boolean>) {
            for (row in 0 until grid) for (col in 0 until grid) {
                val x = (col - mid) * step
                val y = (row - mid) * step
                val (v, hot) = set(x, y, sqrt(x * x + y * y), atan2(y, x))
                lamp[row][col].v = max(0.0, min(1.0, v)); lamp[row][col].hot = hot
            }
        }
        val face = head.eyes && (head.pattern == "ring" || head.pattern == "bloom")
        when (head.pattern) {
            "grid" -> {
                val ox = (random.next() - 0.5) * 5
                val oy = (random.next() - 0.5) * 5
                val reach = 1.5 + twist * 1.6
                each { x, y, _, _ ->
                    val dx = x - ox
                    val dy = y - oy
                    val v = 0.5 + 0.5 * cos(sqrt(dx * dx + dy * dy) / reach * PI + phase)
                    (0.12 + 0.88 * v) to (v > 0.86)
                }
            }
            "bloom" -> {
                val band = 1 + floor(twist * 3)
                each { x, y, d, _ ->
                    (if (d > 4.4 || (face && abs(x) < 2.5 && abs(y) < 1.5)) 0.0 else (1 - d / 4.8).pow(0.7)) to (!face && round(d) == band)
                }
            }
            "ring" -> each { _, _, d, a ->
                val sweep = (((a - phase) % TAU) + TAU) % TAU / TAU
                val on = exp(-((d - (if (small) 4.0 else 3.4)) / (if (small) 1.1 else 0.62)).pow(2))
                (on * (0.22 + 0.78 * sweep)) to (on > 0.5 && sweep > 0.86)
            }
            "spark" -> {
                // A four-pointed star: the lamps shrink along its arms.
                val sharp = 0.72 + twist * 0.14
                each { x, y, d, _ ->
                    val v = 1 - (abs(x).pow(sharp) + abs(y).pow(sharp)) / 4.4.pow(sharp)
                    (if (v <= 0) 0.0 else 0.2 + 0.8 * v.pow(0.8)) to (d < 1.2)
                }
            }
            "wave" -> each { x, y, _, _ ->
                val tall = 0.4 + 3.6 * abs(sin(x * (0.6 + twist * 0.5) + phase)) * (1 - abs(x) * 0.1)
                (if (abs(y) <= tall) 1 - abs(y) * 0.13 else 0.0) to (x == 0.0)
            }
            else -> {
                // A face: the head's eyes over its mouth, with pink cheeks when it blushes.
                fun part(table: Map<String, Pair<String, String>>, key: String): List<String> {
                    val entry = table[key] ?: table.values.first()
                    return (if (small) entry.second else entry.first).split("|")
                }
                val rows = (if (small) part(lampEyes, head.face) + part(lampMouths, head.mouth)
                else listOf(".........") + part(lampEyes, head.face) + part(lampMouths, head.mouth) + listOf(".........")).toMutableList()
                if (head.blush) {
                    for (col in if (small) listOf(0, 4) else listOf(1, 7)) {
                        val row = if (small) 2 else 5
                        val chars = rows[row].toCharArray()
                        if (chars[col] == '.') { chars[col] = '3'; rows[row] = String(chars) }
                    }
                }
                for (row in 0 until grid) {
                    val chars = rows[row]
                    for (col in 0 until grid) {
                        val mark = chars[col]
                        lamp[row][col].v = if (mark == '.') 0.0 else if (mark == '2') 0.62 else if (mark == '3') 0.5 else 1.0
                        lamp[row][col].hot = mark == '1' || mark == '4'
                        lamp[row][col].pink = mark > '2'
                    }
                }
            }
        }
        val eyeRows = if (small) listOf(2) else listOf(3, 4)
        if (face) for (col in if (small) listOf(1, 3) else listOf(3, 5)) for (row in eyeRows) lamp[row][col].hole = true
        val moving = state == HeadState.THINKING || state == HeadState.SPEAKING
        val dim = StringBuilder(); val lit = StringBuilder(); val hot = StringBuilder(); val cheek = StringBuilder(); val love = StringBuilder()
        for (row in 0 until grid) for (col in 0 until grid) {
            val cell = lamp[row][col]
            val x = 512 + (col - mid) * pitch
            val y = 512 + (row - mid) * pitch
            if (cell.hole) {
                if (row == eyeRows[0]) {
                    hot.append("<rect x=\"${js(x - pitch * 0.32)}\" y=\"${js(y - pitch * 0.32)}\" width=\"${js(n1(pitch * 0.64))}\" height=\"${js(n1(pitch * (eyeRows.size - 1) + pitch * 0.64))}\" rx=\"${js(n1(pitch * 0.32))}\"/>")
                }
                continue
            }
            if (cell.v < 0.06) { dim.append("<circle cx=\"${js(x)}\" cy=\"${js(y)}\" r=\"${js(n1(pitch * 0.08))}\"/>"); continue }
            // A thinking matrix ripples outward and a speaking one rises by column: each lamp knows its place.
            val place = when {
                !moving -> ""
                state == HeadState.THINKING -> {
                    val dc = col - mid
                    val dr = row - mid
                    " style=\"--i:${js(round(sqrt(dc * dc + dr * dr) * step))}\""
                }
                else -> " style=\"--i:$col\""
            }
            val dot = "<circle cx=\"${js(x)}\" cy=\"${js(y)}\" r=\"${js(n1(pitch * (0.15 + 0.26 * cell.v)))}\"$place/>"
            if (cell.pink) { if (cell.hot) love.append(dot) else cheek.append(dot) } else if (cell.hot) hot.append(dot) else lit.append(dot)
        }
        val glow = if (g.dark && !plain) "<g fill=\"$accent\" filter=\"url(#${id}g)\" opacity=\".75\">$hot</g>" else ""
        val body = StringBuilder("<g fill=\"${g.mark}\" opacity=\"${if (g.dark) "0.16" else "0.13"}\">$dim</g><g class=\"dh-lamps\" fill=\"${g.mark}\">$lit</g>$glow<g class=\"dh-lamps${if (face || head.pattern == "face") " dh-face" else ""}\" fill=\"$accent\">$hot</g>")
        if (cheek.isNotEmpty()) body.append("<g class=\"dh-lamps\" fill=\"#FF7FA8\">$cheek</g>")
        if (love.isNotEmpty()) body.append("<g class=\"dh-lamps dh-face\" fill=\"#FF4D8D\">$love</g>")
        return Made(g.frame, g.panel, g.defs + "<filter id=\"${id}g\" x=\"-20%\" y=\"-20%\" width=\"140%\" height=\"140%\"><feGaussianBlur stdDeviation=\"20\"/></filter>", body.toString())
    }

    /**
     * How far to the right a drawn head's eyes rest, in the picture's 1024 units: every face looks to the right, at the
     * words beside it. A robot's as far as they look over while it works, a Dots face's one lamp, an orb's a little.
     */
    fun restLook(head: HeadRecord, compact: Boolean): Double = when (head.theme) {
        "robot" -> 22 * round(geometry(head.shape, head.seed).k * 100) / 100
        "dots" -> if (hasFace(head)) (if (compact) 158.0 else 86.0) else 0.0
        "orb" -> if (head.eyes) 34.0 else 0.0
        else -> 0.0
    }

    // MARK: Orb (`render.ts:137-166`)

    private val neighbour: Map<String, List<String>> = mapOf(
        "ink" to listOf("#2EC4B6", "#2770D9", "#795CDF"), "mint" to listOf("#078267", "#2770D9", "#D7F36B"), "teal" to listOf("#057E93", "#795CDF", "#6BF3C8"),
        "sky" to listOf("#2770D9", "#795CDF", "#22D8C8"), "lilac" to listOf("#795CDF", "#CC3582", "#2770D9"), "pink" to listOf("#CC3582", "#C15003", "#795CDF"),
        "coral" to listOf("#CD422C", "#C15003", "#CC3582"), "peach" to listOf("#C15003", "#CC3582", "#FF8A3D"), "butter" to listOf("#C15003", "#CC3582", "#FF8A3D"),
        "paper" to listOf("#D9D2C2", "#FFFFFF", "#A39A86"),
    )

    private fun orb(head: HeadRecord, tone: Tone, id: String, plain: Boolean): Made {
        val g = ground(head, tone, id)
        val random = Head.Companion.Mulberry(head.seed)
        val hues = neighbour[head.color] ?: listOf(tone.accent, tone.light, tone.deep)
        val blobs = StringBuilder()
        // Two broad drifts of the neighbouring colours, placed opposite each other so they never turn to mud.
        val turn = random.next() * TAU
        for (i in 0 until 4) {
            val angle = turn + i * TAU / 4 + (random.next() - 0.5) * 0.8
            val reach = 150 + random.next() * 130
            val cx = js(n1(512 + cos(angle) * reach))
            val cy = js(n1(512 + sin(angle) * reach))
            val rx = js(n1(190 + random.next() * 90))
            val ry = js(n1(140 + random.next() * 70))
            blobs.append("<ellipse cx=\"$cx\" cy=\"$cy\" rx=\"$rx\" ry=\"$ry\" transform=\"rotate(${js(n1(random.next() * 180))} 512 512)\" fill=\"${hues[1 + i % 2]}\" opacity=\".9\"/>")
        }
        val defs = g.defs + "<clipPath id=\"${id}c\"><circle cx=\"512\" cy=\"512\" r=\"340\"/></clipPath>" +
            "<filter id=\"${id}b\" x=\"-60%\" y=\"-60%\" width=\"220%\" height=\"220%\"><feGaussianBlur stdDeviation=\"78\"/></filter><filter id=\"${id}f\" x=\"-60%\" y=\"-60%\" width=\"220%\" height=\"220%\"><feGaussianBlur stdDeviation=\"16\"/></filter><filter id=\"${id}w\" x=\"-60%\" y=\"-60%\" width=\"220%\" height=\"220%\"><feGaussianBlur stdDeviation=\"46\"/></filter>" +
            "<radialGradient id=\"${id}e\" cx=\".4\" cy=\".34\" r=\".72\"><stop offset=\".62\" stop-color=\"#000\" stop-opacity=\"0\"/><stop offset=\"1\" stop-color=\"#000\" stop-opacity=\".5\"/></radialGradient>" +
            "<radialGradient id=\"${id}r\" cx=\".36\" cy=\".3\" r=\".78\"><stop offset=\".8\" stop-color=\"#FFF\" stop-opacity=\"0\"/><stop offset=\".95\" stop-color=\"#FFF\" stop-opacity=\".5\"/><stop offset=\"1\" stop-color=\"#FFF\" stop-opacity=\".1\"/></radialGradient>"
        fun eye(fill: String, dy: Double, opacity: Double) =
            "<g fill=\"$fill\" opacity=\"${js(opacity)}\" transform=\"translate(0 ${js(dy)})\"><rect x=\"412\" y=\"462\" width=\"54\" height=\"140\" rx=\"27\"/><rect x=\"558\" y=\"462\" width=\"54\" height=\"140\" rx=\"27\"/></g>"
        val body = StringBuilder(
            if (g.dark) "<circle cx=\"512\" cy=\"512\" r=\"350\" fill=\"${hues[0]}\" filter=\"url(#${id}w)\" opacity=\".6\"/>"
            else "<ellipse cx=\"512\" cy=\"892\" rx=\"250\" ry=\"30\" fill=\"$INK\" filter=\"url(#${id}f)\" opacity=\".22\"/>",
        )
        body.append("<g clip-path=\"url(#${id}c)\"><rect width=\"1024\" height=\"1024\" fill=\"${hues[0]}\"/><g filter=\"url(#${id}b)\"><g class=\"dh-drift\">$blobs</g></g><circle cx=\"512\" cy=\"512\" r=\"340\" fill=\"url(#${id}e)\"/><circle cx=\"512\" cy=\"512\" r=\"340\" fill=\"url(#${id}r)\"/>")
        body.append("<ellipse cx=\"408\" cy=\"330\" rx=\"150\" ry=\"74\" transform=\"rotate(-30 408 330)\" fill=\"#FFF\" filter=\"url(#${id}f)\" opacity=\".85\"/></g>")
        body.append("<ellipse cx=\"372\" cy=\"322\" rx=\"46\" ry=\"26\" transform=\"rotate(-30 372 322)\" fill=\"#FFF\" opacity=\".95\"/>")
        // The app's own drawing: the eyes' shadow is part of the face, so it goes with them where they look (`restLook`).
        if (head.eyes) {
            body.append(
                if (plain) "<g class=\"dh-face\">${eye(INK, 10.0, 0.22)}${eye("#FFF", 0.0, 1.0)}</g>"
                else eye(INK, 10.0, 0.22) + "<g class=\"dh-face\">${eye("#FFF", 0.0, 1.0)}</g>",
            )
        }
        return Made(g.frame, g.panel, defs, body.toString())
    }

    // MARK: Pixel (`render.ts:168-227`)

    private val bodies: List<List<Int>> = listOf(
        listOf(2, 3, 4, 4, 4, 4, 4, 3), // round
        listOf(3, 4, 4, 4, 4, 4, 4, 4), // ghost
        listOf(3, 4, 4, 4, 4, 4, 3), // block
        listOf(3, 4, 5, 5, 5, 5, 4), // wide
        listOf(2, 3, 3, 3, 3, 3, 3, 3, 2), // tall
    )

    private fun pixel(head: HeadRecord, tone: Tone, id: String, plain: Boolean): Made {
        val g = ground(head, tone, id)
        val random = Head.Companion.Mulberry(head.seed)
        fun pick(count: Int): Int = floor(random.next() * count).toInt()
        val size = 17
        val cell = 48.0
        val origin = 512 - size * cell / 2
        val mid = 8
        val on = Array(size) { BooleanArray(size) }
        fun put(row: Int, col: Int) {
            if (row in 0 until size && col in 0..mid) { on[row][mid - col] = true; on[row][mid + col] = true }
        }
        val body = bodies[pick(bodies.size)]
        val top = 5
        val bottom = top + body.size - 1
        body.forEachIndexed { i, reach -> for (col in 0..reach) put(top + i, col) }
        val wide = body[1]
        when (pick(5)) { // on top
            0 -> { put(top - 1, 0); put(top - 2, 0); put(top - 3, 0); put(top - 3, 1) } // one antenna with a bulb
            1 -> { put(top - 1, 2); put(top - 2, 3); put(top - 3, 3) } // two antennae
            2 -> { put(top - 1, wide); put(top - 1, wide - 1); put(top - 2, wide) } // pointed ears
            3 -> { put(top - 1, wide - 1); put(top - 1, wide - 2); put(top - 2, wide - 1); put(top - 2, wide - 2) } // round ears
        }
        val arm = top + 4
        val reach = body[4]
        when (pick(4)) { // arms
            0 -> { put(arm, reach + 1); put(arm, reach + 2) }
            1 -> { put(arm, reach + 1); put(arm - 1, reach + 2); put(arm - 2, reach + 2) }
            2 -> { put(arm, reach + 1); put(arm + 1, reach + 2) }
        }
        val feet = body[body.size - 1]
        when (pick(4)) { // underneath
            0 -> { put(bottom + 1, 1); put(bottom + 2, 1); put(bottom + 2, 2) }
            1 -> { var col = 0; while (col <= feet) { put(bottom + 1, col); col += 2 } }
            2 -> { put(bottom + 1, 0); put(bottom + 1, 2); put(bottom + 1, feet); put(bottom + 2, feet) }
            else -> { put(bottom + 1, 2); put(bottom + 1, 1) }
        }
        val inkColor = if (g.dark) "#000" else INK
        val fill = tone.accent
        val eyeRow = top + 2
        val eyeCol = 2
        val drawnTall = random.next() < 0.6
        val drawnMouth = pick(3)
        val belly = random.next() < 0.5
        // Plain: the tall eyes most creatures have and no mouth (still picked, so the belly stays the same).
        val tallEyes = drawnTall || plain
        val mouth = if (plain) 2 else drawnMouth
        val outline = StringBuilder(); val cells = StringBuilder(); val light = StringBuilder(); val shade = StringBuilder(); val tummy = StringBuilder()
        fun box(col: Int, row: Int, w: Double = 1.0, h: Double = 1.0) =
            "M${js(origin + col * cell)} ${js(origin + row * cell)}h${js(cell * w)}v${js(cell * h)}h${js(-cell * w)}z"
        fun at(row: Int, col: Int): Boolean = row in 0 until size && col in 0 until size && on[row][col]
        for (row in -1..size) for (col in -1..size) {
            if (at(row, col)) {
                cells.append(box(col, row))
                val thick = (at(row, col - 1) && at(row, col + 1)) || (at(row - 1, col) && at(row + 1, col) && (at(row, col - 1) || at(row, col + 1)))
                if (!thick) continue
                if ((!at(row - 1, col) && at(row + 1, col)) || (!at(row, col - 1) && col < mid && at(row - 1, col))) light.append(box(col, row))
                else if ((!at(row + 1, col) && at(row - 1, col)) || (!at(row, col + 1) && col > mid)) shade.append(box(col, row))
                else if (belly && row > eyeRow + 2 && row < bottom && abs(col - mid) <= 1) tummy.append(box(col, row))
            } else if ((-1..1).any { dy -> (-1..1).any { dx -> at(row + dy, col + dx) } }) {
                outline.append(box(col, row))
            }
        }
        fun eye(col: Int): String =
            "<path d=\"${box(col, eyeRow, 1.0, if (tallEyes) 2.0 else 1.0)}\" fill=\"$inkColor\"/><rect x=\"${js(if (plain) origin + (col + 1) * cell - 25 else origin + col * cell + 8)}\" y=\"${js(origin + eyeRow * cell + 8)}\" width=\"17\" height=\"17\" fill=\"#FFF\"/>"
        val smile = when (mouth) { 0 -> box(mid - 1, eyeRow + 3, 3.0, 1.0); 1 -> box(mid, eyeRow + 3); else -> "" }
        val cheeks = if (random.next() < 0.4 && !plain) "<path d=\"${box(mid - 4, eyeRow + 2)}${box(mid + 4, eyeRow + 2)}\" fill=\"#FF7FA8\" opacity=\".85\"/>" else ""
        // Centre the creature on the tile whatever parts it has.
        val rows = on.indices.filter { r -> on[r].any { it } }
        val lift = (size - 1 - rows.first() - rows.last()) * cell / 2
        return Made(
            g.frame, g.panel, g.defs,
            "<g shape-rendering=\"crispEdges\" transform=\"translate(0 ${js(n1(lift))})\">${if (g.dark) "" else "<path d=\"$outline\" fill=\"$inkColor\"/>"}<path d=\"$cells\" fill=\"$fill\"/><path d=\"$light\" fill=\"${tone.light}\" opacity=\".62\"/><path d=\"$shade\" fill=\"${tone.deep}\"/><path d=\"$tummy\" fill=\"${tone.light}\" opacity=\".7\"/>" +
                "$cheeks<g class=\"dh-face\">${eye(mid - eyeCol)}${eye(mid + eyeCol)}</g><path d=\"$smile\" fill=\"$inkColor\"/></g>",
        )
    }

    // MARK: Emoji (`render.ts:229-240`)

    fun escapeText(text: String): String {
        val out = StringBuilder()
        text.codePoints().forEach { c ->
            if (c == '&'.code || c == '<'.code || c == '>'.code || c == '"'.code || c == '\''.code) out.append("&#$c;") else out.appendCodePoint(c)
        }
        return out.toString()
    }

    private fun glyph(head: HeadRecord, tone: Tone, id: String): Made {
        val g = ground(head, tone, id)
        val text = HeadRecord.cleanGlyph(JsonPrimitive(head.glyph))
        val emoji = HeadRecord.isEmoji(text)
        val top = if (head.tile == "color") tone.light else "#FFFFFF"
        val bottom = if (head.tile == "color") tone.accent else "#E9E4D8"
        val defs = g.defs + "<linearGradient id=\"${id}t\" x1=\"0\" y1=\"0\" x2=\"0\" y2=\"1\"><stop offset=\"0\" stop-color=\"$top\"/><stop offset=\"1\" stop-color=\"$bottom\"/></linearGradient><filter id=\"${id}s\" x=\"-50%\" y=\"-50%\" width=\"200%\" height=\"200%\"><feGaussianBlur stdDeviation=\"18\"/></filter>"
        val body = StringBuilder(if (g.dark) "" else "<rect width=\"1024\" height=\"1024\" fill=\"url(#${id}t)\"/>")
        body.append("<ellipse cx=\"512\" cy=\"838\" rx=\"220\" ry=\"26\" fill=\"#000\" filter=\"url(#${id}s)\" opacity=\"${if (g.dark) "0.6" else "0.2"}\"/>")
        if (emoji) {
            body.append("<text x=\"512\" y=\"500\" text-anchor=\"middle\" dominant-baseline=\"central\" font-size=\"520\">${escapeText(text)}</text>")
        } else {
            val fill = if (g.dark) (if (head.color == "ink") "#FFF" else tone.accent) else INK
            val count = text.codePointCount(0, text.length)
            body.append("<text x=\"512\" y=\"524\" text-anchor=\"middle\" dominant-baseline=\"central\" font-family=\"ui-rounded,-apple-system,system-ui,sans-serif\" font-weight=\"800\" font-size=\"${if (count > 1) 400 else 560}\" letter-spacing=\"-12\" fill=\"$fill\">${escapeText(text)}</text>")
        }
        return Made(g.frame, g.panel, defs, body.toString())
    }

    // MARK: headSvg (`render.ts:250-264`)

    /** The themes this file draws (Shapes is HeadView's own; Character was removed upstream; Matrix is not drawn here). */
    val DRAWN_THEMES = setOf("robot", "dots", "orb", "pixel", "glyph")

    /**
     * The whole picture as an SVG document, in the icon's 1024 space. [id] prefixes every def. [plain] (the app's own
     * drawing): eyes only, always the normal ones; off, the web's.
     */
    fun svg(record: HeadRecord, state: HeadState? = null, compact: Boolean = false, id: String = "dh1", robotId: String = "rb1", plain: Boolean = false): String {
        val head = if (plain) record.plain else record
        val tone = tone(head.color)
        val made = when (head.theme) {
            "dots" -> dots(head, tone, id, compact, state)
            "orb" -> orb(head, tone, id, plain)
            "pixel" -> pixel(head, tone, id, plain)
            "glyph" -> glyph(head, tone, id)
            else -> Made(INK, tone.panel, body = robotMarkup(head, tone, if (plain) null else state, robotId))
        }
        val body = if (head.theme in setOf("dots", "orb", "pixel", "glyph")) "<g class=\"dh-body\">${made.body}</g>" else made.body
        val stated = state?.let { if (it != HeadState.IDLE) " data-state=\"${it.raw}\"" else "" } ?: ""
        val theme = if (head.theme in DRAWN_THEMES) head.theme else "robot"
        return "<svg class=\"dh dh-icon\" data-theme=\"$theme\"$stated xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 1024 1024\" aria-hidden=\"true\"><defs><clipPath id=\"${id}p\"><path d=\"$PANEL\"/></clipPath>${made.defs}</defs>" +
            "<path d=\"$FRAME\" fill=\"${made.frame}\"/><path d=\"$PANEL\" fill=\"${made.panel}\"/><g clip-path=\"url(#${id}p)\">$body</g></svg>"
    }
}
