package net.sitekings.hermeshq.ui.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import net.sitekings.hermeshq.settings.BackdropPreset
import kotlin.random.Random

/** Original vector scenes. Normalised coordinates keep the horizon in the same place in the picker and on the page. */
internal fun DrawScope.drawPoster(preset: BackdropPreset) {
    val random = Random(87)
    val w = size.width
    val h = size.height
    fun point(x: Float, y: Float) = Offset(x * w, y * h)
    fun shape(color: Color, vararg xy: Float) {
        val path = Path().apply {
            moveTo(xy[0] * w, xy[1] * h)
            for (i in 2 until xy.size step 2) lineTo(xy[i] * w, xy[i + 1] * h)
            close()
        }
        drawPath(path, color)
    }
    val lake = preset == BackdropPreset.LAKE
    val hills = preset == BackdropPreset.HILLS
    val city = preset == BackdropPreset.CITY
    val sky = when {
        lake -> listOf(Color(0xff041723), Color(0xff26868c), Color(0xff031822))
        hills -> listOf(Color(0xff102636), Color(0xffefbf75), Color(0xff192819))
        city -> listOf(Color(0xff090e31), Color(0xffc6748e), Color(0xff0a0922))
        else -> listOf(Color(0xff040a21), Color(0xff223e77), Color(0xff0a1234))
    }
    val shadow = sky.last()
    val snow = if (lake) Color(0xff74bfbe) else Color(0xff829ad4)
    val light = Color(0xffffd592)
    drawRect(Brush.verticalGradient(sky))
    repeat(150) { drawCircle(Color.White.copy(alpha = random.nextFloat() * .8f), w * .0014f, point(random.nextFloat(), random.nextFloat() * .5f)) }
    if (lake || hills || city) drawCircle(light, w * .055f, point(.26f, .29f))
    if (hills) {
        for (i in 0..5) {
            val y = .37f + i * .091f
            val edge = if (i % 2 == 0) .17f else -.17f
            drawPath(Path().apply {
                moveTo(0f, y * h)
                cubicTo(.46f * w, (y + edge) * h, .67f * w, (y - edge) * h, w, y * h)
                lineTo(w, h); lineTo(0f, h); close()
            }, androidx.compose.ui.graphics.lerp(Color(0xff9f9e53), shadow, i / 5f))
        }
    } else if (!city) {
        for ((x, y) in listOf(.06f to .41f, .82f to .23f, .36f to .36f)) {
            shape(shadow, x - .55f, .68f, x - .14f, y + .11f, x, y, x + .24f, .59f, x + .5f, .7f)
            shape(snow, x - .42f, y + .32f, x - .14f, y + .11f, x, y, x - .025f, y + .09f, x - .045f, y + .055f, x - .18f, y + .19f, x - .16f, y + .14f)
            shape(Color(0xff405689), x, y, x + .13f, y + .20f, x + .045f, y + .11f, x + .061f, y + .16f)
        }
    }
    if (!hills) {
        drawRect(Brush.verticalGradient(listOf(if (lake) Color(0xff19656c) else sky[1], shadow), startY = h * .65f), point(0f, .65f), Size(w, .35f * h))
        repeat(86) {
            val x = random.nextFloat(); val y = .67f + random.nextFloat() * .33f
            drawLine(snow.copy(alpha = .16f), point(x, y), point(x + random.nextFloat() * .1f, y), .001f * h)
        }
    }
    if (lake || hills) {
        repeat(92) {
            val x = random.nextFloat(); val y = if (hills) .63f + x * .26f else .66f
            val height = (.025f + random.nextFloat() * .07f) * (if (x < .1f || x > .9f) 2f else .55f)
            shape(shadow, x - height * .21f, y, x, y - height, x + height * .21f, y)
        }
        return
    }
    repeat(if (city) 42 else 20) { i ->
        val x = random.nextFloat(); val y = .65f + random.nextFloat() * .045f
        val width = .036f + random.nextFloat() * .06f
        val height = if (city) .055f + random.nextFloat() * .31f else if (i == 19) .085f else .026f
        drawRect(shadow, point(x, y - height), Size(width * w, height * h))
        if (!city) shape(if (i == 19) shadow else snow, x - .012f, y - height, x + width / 2, y - height * 1.8f, x + width + .012f, y - height)
        for (j in 1..(height * 85).toInt()) {
            if (random.nextBoolean()) drawRect(light, point(x + width * .24f, y - j * .011f), Size(w * .009f, h * .006f))
        }
        drawLine(light.copy(alpha = .24f), point(x, y), point(x, y + random.nextFloat() * .1f), .003f * w)
    }
    if (!city) {
        shape(snow, 0f, .68f, .43f, .7f, .07f, .81f, .72f, .88f, .1f, 1f, 0f, 1f)
        shape(Color(0xff344d85), 1f, .69f, .76f, .72f, .95f, .82f, .65f, .89f, .23f, 1f, 1f, 1f)
    }
}
