package net.sitekings.hermeshq.chat.attachments

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.File
import java.io.InputStream

/** Downsampled decoding with BitmapFactory (never the full-resolution bitmap of a large picture). */
object ImageDecode {
    /** Thumbnail buckets in pixels (spec §8.1). */
    private val buckets = intArrayOf(256, 512, 1024, 2048)

    /** The smallest bucket that covers [px], so one decode serves nearby sizes. */
    fun bucket(px: Int): Int = buckets.firstOrNull { it >= px } ?: buckets.last()

    /** The largest power-of-two sample that keeps the long side at or above [target]. */
    fun sampleSize(width: Int, height: Int, target: Int): Int {
        var sample = 1
        val long = maxOf(width, height)
        while (long / (sample * 2) >= target) sample *= 2
        return sample
    }

    class Bounds(val width: Int, val height: Int, val mime: String?)

    fun bounds(open: () -> InputStream?): Bounds? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val stream = open() ?: return null
        // A bounds-only decode returns null even on success; dimensions are written to the options.
        stream.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        return Bounds(o.outWidth, o.outHeight, o.outMimeType)
    }

    /** EXIF orientation as a rotation/flip matrix, or null when upright or unknown. */
    fun orientation(open: () -> InputStream?): Matrix? {
        val value = runCatching {
            open()?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        }.getOrNull() ?: return null
        val m = Matrix()
        when (value) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return null
        }
        return m
    }

    /**
     * Decodes with the long side at most [maxSide] (sampled, then scaled), orientation applied. Refuses pictures over
     * 100 MP. Call off the main thread.
     */
    fun decode(open: () -> InputStream?, maxSide: Int): Bitmap? {
        val b = bounds(open) ?: return null
        if (b.width.toLong() * b.height > AttachmentLimits.MAX_IMAGE_PIXELS) return null
        val o = BitmapFactory.Options().apply { inSampleSize = sampleSize(b.width, b.height, maxSide) }
        var bmp = open()?.use { BitmapFactory.decodeStream(it, null, o) } ?: return null
        val long = maxOf(bmp.width, bmp.height)
        if (long > maxSide) {
            val scale = maxSide.toFloat() / long
            val scaled = Bitmap.createScaledBitmap(bmp, maxOf(1, (bmp.width * scale).toInt()), maxOf(1, (bmp.height * scale).toInt()), true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        orientation(open)?.let { m ->
            val turned = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (turned !== bmp) bmp.recycle()
            bmp = turned
        }
        return bmp
    }

    fun decode(file: File, maxSide: Int): Bitmap? = decode({ runCatching { file.inputStream() }.getOrNull() }, maxSide)
}
