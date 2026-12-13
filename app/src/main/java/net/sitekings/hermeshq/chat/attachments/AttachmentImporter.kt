package net.sitekings.hermeshq.chat.attachments

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream

/**
 * Turns a pick into a local, prepared copy (spec §5): photos become a JPEG of at most 3072 px on the long side with
 * orientation applied and no metadata (PNG when it really has transparency; animated GIF passes through); files are
 * copied as they are. Everything runs off the main thread.
 */
class AttachmentImporter(private val resolver: ContentResolver, private val appName: String) {
    enum class Origin { PHOTOS, CAMERA, FILES }

    class Prepared(val kind: AttachmentKind, val name: String, val file: File, val byteSize: Long, val width: Int?, val height: Int?)

    /** Prepares [uri] into [folder] (created; deleted again on failure). */
    fun prepare(uri: Uri, origin: Origin, folder: File): Prepared {
        folder.mkdirs()
        try {
            val meta = meta(uri)
            val mime = resolver.getType(uri) ?: meta.second?.let { MediaKinds.mime(it) }
            val rawName = meta.second ?: ""
            val image = when (origin) {
                Origin.PHOTOS, Origin.CAMERA -> true
                Origin.FILES -> (mime?.startsWith("image/") == true && mime != "image/svg+xml") || MediaKinds.isImage(rawName)
            }
            return if (image) preparePhoto(uri, origin, rawName, mime, folder) else prepareFile(uri, rawName, meta.first, folder)
        } catch (e: Exception) {
            folder.deleteRecursively()
            throw e
        }
    }

    private fun meta(uri: Uri): Pair<Long?, String?> = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE, OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val size = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) }
            val name = c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { c.getString(it) }
            size to name
        }
    }.getOrNull() ?: (null to uri.lastPathSegment)

    private fun open(uri: Uri): () -> InputStream? = { runCatching { resolver.openInputStream(uri) }.getOrNull() }

    private fun preparePhoto(uri: Uri, origin: Origin, rawName: String, mime: String?, folder: File): Prepared {
        val stem = when (origin) {
            Origin.PHOTOS -> "photo"
            Origin.CAMERA -> "camera"
            Origin.FILES -> SafeName.stem(SafeName.of(rawName.ifEmpty { "photo" }))
        }
        if (mime == "image/gif") {
            // Animated GIFs keep their frames: copied unchanged.
            val name = SafeName.of("$stem.gif")
            val bounds = ImageDecode.bounds(open(uri))
            val out = copy(uri, File(folder, name), name, AttachmentPrepareError.unreadablePhoto)
            return Prepared(AttachmentKind.IMAGE, name, out, out.length(), bounds?.width, bounds?.height)
        }
        val bmp = ImageDecode.decode(open(uri), AttachmentLimits.PHOTO_LONG_SIDE)
            ?: throw if (origin == Origin.CAMERA) AttachmentPrepareError.cameraNotSaved else AttachmentPrepareError.unreadablePhoto
        try {
            val png = hasTransparency(bmp)
            val name = SafeName.of(stem + if (png) ".png" else ".jpg")
            val out = File(folder, name)
            // Bitmap.compress writes no EXIF, GPS or maker data.
            val ok = out.outputStream().use { bmp.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, AttachmentLimits.JPEG_QUALITY, it) }
            if (!ok) throw AttachmentPrepareError.unreadablePhoto
            if (out.length() > AttachmentLimits.MAX_ITEM_BYTES) throw AttachmentPrepareError.tooLarge(name, appName)
            return Prepared(AttachmentKind.IMAGE, name, out, out.length(), bmp.width, bmp.height)
        } finally {
            bmp.recycle()
        }
    }

    private fun prepareFile(uri: Uri, rawName: String, size: Long?, folder: File): Prepared {
        val name = SafeName.of(rawName.ifEmpty { "attachment" })
        if (size != null && size > AttachmentLimits.MAX_ITEM_BYTES) throw AttachmentPrepareError.tooLarge(name, appName)
        val out = copy(uri, File(folder, name), name, AttachmentPrepareError.unreadableFile)
        return Prepared(AttachmentKind.FILE, name, out, out.length(), null, null)
    }

    private fun copy(uri: Uri, target: File, name: String, unreadable: AttachmentPrepareError): File {
        val input = open(uri)() ?: throw unreadable
        input.use { inp ->
            target.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var count = 0L
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    count += n
                    if (count > AttachmentLimits.MAX_ITEM_BYTES) throw AttachmentPrepareError.tooLarge(name, appName)
                    out.write(buf, 0, n)
                }
            }
        }
        return target
    }

    /** Alpha that is really used: some pixel of a 64×64 downscale below 255. */
    private fun hasTransparency(bmp: Bitmap): Boolean {
        if (!bmp.hasAlpha()) return false
        val small = Bitmap.createScaledBitmap(bmp, 64, 64, true)
        val px = IntArray(64 * 64)
        small.getPixels(px, 0, 64, 0, 0, 64, 64)
        if (small !== bmp) small.recycle()
        return px.any { (it ushr 24) < 255 }
    }
}
