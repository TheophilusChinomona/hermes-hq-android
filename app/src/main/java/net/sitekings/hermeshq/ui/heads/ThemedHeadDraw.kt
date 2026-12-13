package net.sitekings.hermeshq.ui.heads

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import net.sitekings.hermeshq.settings.bots.HeadRecord
import kotlin.math.max
import kotlin.math.min

/**
 * [themes] A Robot, Dots, Orb, Pixel or Emoji head on screen (upstream HeadView.swift's themed layers): three cached
 * pictures, the still ground (frame, tile, a robot's shoulders), the moving body without its face, and the face alone,
 * so motion is only transforms and nothing is redrawn. At rest the face looks to the right ([ThemeHeadSvg.restLook]);
 * while its bot works the body turns and tips inside its tile and the eyes look about and blink.
 */
internal class ThemedPictures(val ground: Bitmap, val moving: Bitmap, val face: Bitmap?, val faceBox: RectF, val restLook: Double) {
    companion object {
        private val cache = object : LruCache<String, ThemedPictures>(48) {}

        /** The pictures for [record] at [px] pixels square, drawn plain (`Head.plain`), cached. */
        fun of(record: HeadRecord, px: Int, compact: Boolean): ThemedPictures? {
            if (px <= 0) return null
            val key = "${record.stored}|$px|$compact"
            cache.get(key)?.let { return it }
            val root = SvgMini.parse(ThemeHeadSvg.svg(record, compact = compact, plain = true)) ?: return null
            fun picture(parts: SvgMini.Parts): Bitmap =
                Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { SvgMini.draw(root, Canvas(it), px.toFloat(), parts) }
            val face = picture(SvgMini.Parts.FACE)
            val box = opaqueBox(face)
            val made = ThemedPictures(
                picture(SvgMini.Parts.GROUND), picture(SvgMini.Parts.MOVING), face.takeIf { box != null },
                box?.let { RectF(it.left * 1024f / px, it.top * 1024f / px, it.right * 1024f / px, it.bottom * 1024f / px) } ?: RectF(512f, 460f, 512f, 460f),
                ThemeHeadSvg.restLook(record.plain, compact),
            )
            cache.put(key, made)
            return made
        }

        /** The box round a picture's drawn pixels, null when it is empty (a head with no eyes). */
        private fun opaqueBox(b: Bitmap): RectF? {
            val w = b.width
            val h = b.height
            val row = IntArray(w)
            var l = w; var t = h; var r = -1; var bo = -1
            for (y in 0 until h) {
                b.getPixels(row, 0, w, 0, y, w, 1)
                for (x in 0 until w) if ((row[x] ushr 24) > 8) {
                    if (x < l) l = x
                    if (x > r) r = x
                    if (y < t) t = y
                    bo = y
                }
            }
            return if (r < 0) null else RectF(l.toFloat(), t.toFloat(), (r + 1).toFloat(), (bo + 1).toFloat())
        }
    }
}

private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

/** Draws a themed head's pictures over this scope's square, still ([pose] null) or acting. */
internal fun DrawScope.drawThemedHead(pictures: ThemedPictures, pose: HeadPose?) {
    val canvas = drawContext.canvas.nativeCanvas
    val side = size.minDimension
    val unit = side / 1024f
    canvas.drawBitmap(pictures.ground, 0f, 0f, bitmapPaint)
    val look = pictures.restLook.toFloat() * unit
    if (pose == null) {
        canvas.drawBitmap(pictures.moving, 0f, 0f, bitmapPaint)
        pictures.face?.let { canvas.drawBitmap(it, look, 0f, bitmapPaint) }
        return
    }
    canvas.save()
    // The body turns inside its tile, as a flat picture in perspective (upstream `bodyTransform(solid: false)`).
    canvas.clipPath(android.graphics.Path().apply { addRoundRect(RectF(54 * unit, 54 * unit, 970 * unit, 970 * unit), 250 * unit, 250 * unit, android.graphics.Path.Direction.CW) })
    canvas.scale(unit, unit)
    canvas.concat(flatMatrix(pose.body))
    canvas.scale(1 / unit, 1 / unit)
    canvas.drawBitmap(pictures.moving, 0f, 0f, bitmapPaint)
    pictures.face?.let { face ->
        val eyes = pose.eyes
        val reach = max(pictures.restLook, 24.0)
        val dx = look + (softUnit(eyes.x) * reach).toFloat() * unit
        val dy = (softUnit(eyes.y) * reach * 0.85).toFloat() * unit
        val shut = min(max((pose.lidsLeft + pose.lidsRight) / 2, 0.0), 1.0)
        val sy = max(0.08, (1 + min(max(eyes.wide, 0.0), 1.0) * 0.14) * (1 - 0.9 * shut)).toFloat()
        val box = pictures.faceBox
        canvas.save()
        canvas.translate(dx, dy)
        canvas.scale(1f, sy, 0f, box.centerY() * unit)
        canvas.drawBitmap(face, 0f, 0f, bitmapPaint)
        canvas.restore()
    }
    canvas.restore()
}
