package net.sitekings.hermeshq.widgets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import net.sitekings.hermeshq.net.HermesJson
import java.io.File

/**
 * [tile-widgets] The widget's store, in the app's private files (never backed up: `allowBackup="false"`): the index,
 * one picture per tile and look, and which tile each placed widget shows. The app writes it; the provider reads it.
 * Upstream keeps it in Keychain for the extension; here the provider is the app itself.
 */
class TileWidgetStore(context: Context) {
    private val dir = File(context.applicationContext.filesDir, "widgets/tile")
    private val pictures = File(dir, "pictures")
    private val prefs = context.applicationContext.getSharedPreferences("hq_tile_widgets", Context.MODE_PRIVATE)

    @Synchronized fun index(): TileWidgetIndex? = runCatching {
        File(dir, INDEX).takeIf { it.isFile }?.readText()?.let { TileWidgetIndex.from(HermesJson.parseToJsonElement(it)) }
    }.getOrNull()

    /** Writes the index; false when it was already so (no widget needs drawing again for it). */
    @Synchronized fun write(index: TileWidgetIndex): Boolean {
        val text = index.json().toString()
        val file = File(dir, INDEX)
        if (file.isFile && runCatching { file.readText() }.getOrNull() == text) return false
        dir.mkdirs()
        val part = File(dir, "$INDEX.part")
        part.writeText(text)
        if (!part.renameTo(file)) { part.delete(); return false }
        // Another account's (or a removed tile's) pictures go.
        val keep = index.tiles.map { it.id }.toSet()
        pictures.listFiles()?.forEach { f -> if (f.name.substringBefore('-') !in keep) f.delete() }
        return true
    }

    /** Sign-out: the widgets say "Open HQ"; every picture of the account goes. */
    @Synchronized fun signOut() {
        pictures.deleteRecursively()
        write(TileWidgetIndex.signedOut())
    }

    private fun pictureFile(key: String, dark: Boolean) = File(pictures, "$key-${if (dark) "dark" else "light"}.jpg")

    fun hasPicture(key: String): Boolean = WidgetLink.valid(key) && (pictureFile(key, false).isFile || pictureFile(key, true).isFile)

    /** The picture in this look, else the other look's. */
    fun picture(key: String, dark: Boolean): Bitmap? {
        if (!WidgetLink.valid(key)) return null
        val file = pictureFile(key, dark).takeIf { it.isFile } ?: pictureFile(key, !dark).takeIf { it.isFile } ?: return null
        return runCatching { file.readBytes().let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull()
    }

    fun pictureAge(key: String, now: Long = System.currentTimeMillis()): Long? =
        pictureFile(key, false).takeIf { it.isFile }?.let { now - it.lastModified() }

    /** A JPEG over the cap is refused (a widget's picture travels in a RemoteViews parcel). */
    @Synchronized fun savePicture(key: String, dark: Boolean, jpeg: ByteArray): Boolean {
        if (!WidgetLink.valid(key) || !TileWidgetRemote.isJpeg(jpeg)) return false
        pictures.mkdirs()
        val file = pictureFile(key, dark)
        if (file.isFile && file.length() == jpeg.size.toLong() && file.readBytes().contentEquals(jpeg)) { file.setLastModified(System.currentTimeMillis()); return false }
        val part = File(pictures, file.name + ".part")
        part.writeBytes(jpeg)
        return part.renameTo(file).also { if (!it) part.delete() }
    }

    fun savePicture(key: String, dark: Boolean, bitmap: Bitmap): Boolean {
        var quality = 85
        while (quality >= 40) {
            val out = java.io.ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (out.size() <= TileWidgetRemote.MAX_BYTES) return savePicture(key, dark, out.toByteArray())
            quality -= 15
        }
        return false
    }

    fun choice(widgetId: Int): String? = prefs.getString("choice.$widgetId", null)?.takeIf(WidgetLink::valid)
    fun choose(widgetId: Int, key: String?) { prefs.edit().apply { if (key == null) remove("choice.$widgetId") else putString("choice.$widgetId", key) }.apply() }
    fun forget(widgetId: Int) = choose(widgetId, null)

    /** Tests: nothing kept. */
    fun clearForTests() { dir.deleteRecursively(); prefs.edit().clear().commit() }

    private companion object { const val INDEX = "index.json" }
}
