package net.sitekings.hermeshq.profiles

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.GZIPInputStream

/**
 * The phone's side of profile export and import: archives live in `cache/shared/profiles/` (served read-only by the
 * app's FileProvider for Share) and leave through the Storage Access Framework. Archive contents are never read
 * into memory or logged; only the tar headers are looked at, to learn the profile's folder name.
 */
object ProfileShare {
    const val MIME = "application/gzip"
    /** The import upload's ceiling: the managed-files upload takes at most 100 MB per file. */
    const val IMPORT_CEILING: Long = 100L * 1024 * 1024

    fun exportDir(context: Context): File = File(context.cacheDir, "shared/profiles").apply { mkdirs() }

    /** Where an export of [name] is written (`<id>.tar.gz`, the gateway's own filename). */
    fun exportFile(context: Context, name: String): File = File(exportDir(context), "${ProfileNames.sanitize(name).ifEmpty { "profile" }}.tar.gz")

    /** Copies a finished export to a document the person picked (SAF CreateDocument). */
    suspend fun saveTo(context: Context, file: File, target: Uri) = withContext(Dispatchers.IO) {
        val out = context.contentResolver.openOutputStream(target, "wt") ?: throw IOException("Couldn’t open the chosen file.")
        out.use { o -> file.inputStream().use { it.copyTo(o, 64 * 1024) } }
    }

    /** A Share sheet for a finished export (read-only grant through the app's FileProvider). */
    fun shareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).setType(MIME).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, "Share ${file.name}")
    }

    /** A picked archive, copied into the cache so it can be uploaded; refused past [IMPORT_CEILING]. */
    data class Picked(val file: File, val displayName: String, val rootName: String?)

    suspend fun copyIn(context: Context, uri: Uri): Picked = withContext(Dispatchers.IO) {
        val display = displayName(context, uri) ?: "profile.tar.gz"
        val dir = File(context.cacheDir, "profile-import").apply { mkdirs() }
        val file = File(dir, "import-${UUID.randomUUID()}.tar.gz")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Couldn’t read the chosen file.")
            input.use { i ->
                file.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > IMPORT_CEILING) throw IOException("That archive is larger than 100 MB, the most HQ can send.")
                        o.write(buf, 0, n)
                    }
                }
            }
            Picked(file, safeName(display), file.inputStream().use { ArchivePeek.rootName(it) })
        } catch (e: Exception) {
            file.delete(); throw e
        }
    }

    /** A filename fit for a multipart header and the gateway's files folder. */
    fun safeName(display: String): String {
        val cleaned = display.replace(Regex("[\\\\/\"\\r\\n:*?<>|]"), "-").trim().ifEmpty { "profile.tar.gz" }
        return if (cleaned.endsWith(".tar.gz") || cleaned.endsWith(".tgz")) cleaned else "$cleaned.tar.gz"
    }

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /** Removes cached exports and picked archives (on leaving the page). */
    fun clearCache(context: Context) {
        runCatching { File(context.cacheDir, "profile-import").deleteRecursively() }
        runCatching { exportDir(context).listFiles()?.forEach { it.delete() } }
    }
}

/**
 * The top-level folder of a profile `.tar.gz` (what `import_profile` names the profile after), from the tar headers
 * alone. null when the archive has no single root or isn't a tar.gz.
 */
object ArchivePeek {
    fun rootName(input: InputStream, maxEntries: Int = 4096): String? = try {
        GZIPInputStream(input, 64 * 1024).use { gz -> roots(gz, maxEntries)?.singleOrNull() }
    } catch (_: IOException) {
        null
    }

    private fun roots(tar: InputStream, maxEntries: Int): Set<String>? {
        val roots = LinkedHashSet<String>()
        val header = ByteArray(512)
        var longName: String? = null
        var paxPath: String? = null
        repeat(maxEntries) {
            if (!readFully(tar, header)) return roots.ifEmpty { null }
            if (header.all { it.toInt() == 0 }) return roots.ifEmpty { null }
            val size = octal(header, 124, 12)
            val type = header[156].toInt().toChar()
            when (type) {
                'L' -> { longName = text(readData(tar, size)) ; return@repeat }
                'x' -> { paxPath = paxField(text(readData(tar, size)), "path"); return@repeat }
                'g' -> { skip(tar, size); return@repeat }
            }
            val name = paxPath ?: longName ?: run {
                val base = cString(header, 0, 100)
                val magic = cString(header, 257, 6)
                val prefix = if (magic.startsWith("ustar")) cString(header, 345, 155) else ""
                if (prefix.isNotEmpty()) "$prefix/$base" else base
            }
            paxPath = null; longName = null
            name.trimStart('.', '/').substringBefore('/').takeIf { it.isNotEmpty() }?.let(roots::add)
            skip(tar, size)
        }
        return roots.ifEmpty { null }
    }

    private fun readFully(input: InputStream, buf: ByteArray): Boolean {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n < 0) return false
            off += n
        }
        return true
    }

    private fun readData(input: InputStream, size: Long): ByteArray {
        if (size > 1 shl 20) throw IOException("header too large")
        val data = ByteArray(size.toInt())
        if (!readFully(input, data)) throw IOException("truncated")
        skipPadding(input, size)
        return data
    }

    private fun skip(input: InputStream, size: Long) {
        var left = size + padding(size)
        while (left > 0) {
            val n = input.skip(left)
            if (n <= 0) { if (input.read() < 0) return; left-- } else left -= n
        }
    }

    private fun skipPadding(input: InputStream, size: Long) {
        var left = padding(size)
        while (left > 0) { if (input.read() < 0) return; left-- }
    }

    private fun padding(size: Long): Long = (512 - size % 512) % 512

    private fun octal(b: ByteArray, off: Int, len: Int): Long =
        cString(b, off, len).trim().ifEmpty { "0" }.toLongOrNull(8) ?: 0L

    private fun cString(b: ByteArray, off: Int, len: Int): String {
        var end = off
        while (end < off + len && b[end].toInt() != 0) end++
        return String(b, off, end - off, Charsets.UTF_8)
    }

    private fun text(b: ByteArray): String = String(b, Charsets.UTF_8).trimEnd('\u0000')

    /** A pax record list: `"<len> <key>=<value>\n"` repeated. */
    private fun paxField(records: String, key: String): String? =
        records.lineSequence().mapNotNull { line ->
            val kv = line.substringAfter(' ', "")
            if (kv.startsWith("$key=")) kv.removePrefix("$key=") else null
        }.firstOrNull()
}
