package net.sitekings.hermeshq.chat.attachments

import java.io.File
import java.util.Locale

/** Limits (spec 1x-attachments §3.9; upstream `AttachmentLimit.swift` and `AttachmentStaging.swift` win where they differ). */
object AttachmentLimits {
    /** Per item after preparation. Upstream raised the spec's 32 MB to 100 MB (Hermes' own upload-stream cap). */
    const val MAX_ITEM_MB = 100
    const val MAX_ITEM_BYTES: Long = MAX_ITEM_MB.toLong() * 1024 * 1024
    /** Hermes expands at most 16 `@`-references per message (A11). */
    const val MAX_PER_MESSAGE = 16
    /** Photos `selectionLimit`, the first Files picks. */
    const val MAX_PER_PICK = 8
    /** Photo long side and JPEG quality (§5.1). */
    const val PHOTO_LONG_SIDE = 3072
    const val JPEG_QUALITY = 85
    /** History images load inline up to the attachment limit; file previews up to 512 MB (§3.9). */
    const val IMAGE_DOWNLOAD_BYTES: Long = MAX_ITEM_BYTES
    const val FILE_DOWNLOAD_BYTES: Long = 512L * 1024 * 1024
    /** Images over 100 MP are refused (§8.2). */
    const val MAX_IMAGE_PIXELS: Long = 100_000_000
}

enum class AttachmentKind { IMAGE, FILE }

/** Where a draft attachment is on its way to the gateway (spec §6.1). */
sealed interface UploadState {
    data object Preparing : UploadState
    /** Ready; not started yet (offline, or behind another upload). */
    data object Waiting : UploadState
    data class Uploading(val sent: Long, val total: Long) : UploadState {
        val fraction: Float get() = if (total > 0) (sent.toFloat() / total).coerceIn(0f, 1f) else 0f
    }
    data class Uploaded(val path: String, val folder: String) : UploadState
    data class Failed(val reason: String, val retryable: Boolean) : UploadState
}

/** One photo or file in the composer's tray (spec §6.1). Never persisted: the local copy lives in the app's own files. */
data class DraftAttachment(
    val id: String,
    val kind: AttachmentKind,
    /** Safe name, as uploaded. */
    val name: String,
    val localFile: File?,
    val byteSize: Long = 0,
    val pixelWidth: Int? = null,
    val pixelHeight: Int? = null,
    val upload: UploadState = UploadState.Preparing,
) {
    fun asMessageAttachment() = MessageAttachment(
        kind = if (kind == AttachmentKind.IMAGE) MessageAttachment.Kind.IMAGE else MessageAttachment.Kind.FILE,
        source = MessageAttachment.Source.Local(id, localFile),
        name = name, pixelWidth = pixelWidth, pixelHeight = pixelHeight, byteSize = byteSize,
    )
}

/** What a message shows: your local copies before the stored row arrives, or gateway paths from history (spec §7.2). */
data class MessageAttachment(
    val kind: Kind,
    val source: Source,
    val name: String,
    val pixelWidth: Int? = null,
    val pixelHeight: Int? = null,
    val byteSize: Long? = null,
) {
    enum class Kind { IMAGE, FILE, FOLDER }

    sealed interface Source {
        /** `@image:`/`@file:`/`MEDIA:` path, absolute or session-relative. */
        data class Gateway(val path: String) : Source
        /** Your send from this phone, before the stored row replaces it. */
        data class Local(val draftId: String, val file: File?) : Source
    }

    val gatewayPath: String? get() = (source as? Source.Gateway)?.path
}

/** File kinds by extension (spec §7.5–7.6; upstream `MediaKinds`). */
object MediaKinds {
    enum class Kind { IMAGE, VIDEO, AUDIO, PDF, TEXT, TABLE, ARCHIVE, OTHER }

    val imageExtensions = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "tif", "tiff")
    val videoExtensions = setOf("mp4", "mov", "m4v", "webm", "mkv", "avi")
    val audioExtensions = setOf("mp3", "m4a", "wav", "ogg", "opus", "flac", "aac", "aiff", "caf")
    private val textExtensions = setOf(
        "txt", "md", "markdown", "json", "yaml", "yml", "toml", "xml", "html", "css", "js", "ts", "tsx", "jsx", "py",
        "swift", "go", "rs", "rb", "java", "kt", "c", "h", "cpp", "sh", "log", "ini", "env", "sql",
    )
    private val tableExtensions = setOf("csv", "tsv", "xls", "xlsx", "numbers")
    private val archiveExtensions = setOf("zip", "tar", "gz", "tgz", "7z", "rar", "bz2", "xz")

    fun ext(name: String): String {
        val last = name.substringAfterLast('/').substringAfterLast('\\')
        val dot = last.lastIndexOf('.')
        return if (dot <= 0 || dot == last.lastIndex) "" else last.substring(dot + 1).lowercase(Locale.ROOT)
    }

    fun kind(name: String): Kind {
        val e = ext(name)
        return when {
            e in imageExtensions -> Kind.IMAGE
            e in videoExtensions -> Kind.VIDEO
            e in audioExtensions -> Kind.AUDIO
            e == "pdf" -> Kind.PDF
            e in tableExtensions -> Kind.TABLE
            e in textExtensions -> Kind.TEXT
            e in archiveExtensions -> Kind.ARCHIVE
            else -> Kind.OTHER
        }
    }

    fun isImage(name: String) = kind(name) == Kind.IMAGE

    /** Last path component; "Photo" / "File" when there is none. */
    fun name(path: String, image: Boolean): String =
        path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifEmpty { if (image) "Photo" else "File" }

    /** "PDF", "JPEG"…: the short type word for a detail line, or null. */
    fun typeWord(name: String): String? {
        val e = ext(name)
        if (e.isEmpty() || e.length > 8) return null
        return when (e) {
            "jpg", "jpeg" -> "JPEG"
            "md", "markdown" -> "Markdown"
            "txt" -> "Text"
            else -> e.uppercase(Locale.ROOT)
        }
    }

    /** File sizes as the system writes them (decimal units, one decimal from MB up). */
    fun sizeText(bytes: Long): String = when {
        bytes < 1000 -> "$bytes bytes"
        bytes < 1_000_000 -> "${(bytes + 500) / 1000} KB"
        bytes < 1_000_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
        else -> String.format(Locale.US, "%.1f GB", bytes / 1_000_000_000.0)
    }

    /** "PDF · 2.4 MB", "PDF", "2.4 MB" or "". */
    fun detail(name: String, bytes: Long?): String =
        listOfNotNull(typeWord(name), bytes?.takeIf { it > 0 }?.let { sizeText(it) }).joinToString(" · ")

    /** A MIME type for opening or sharing a file by its name. */
    fun mime(name: String): String = when (ext(name)) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        "bmp" -> "image/bmp"
        "tif", "tiff" -> "image/tiff"
        "pdf" -> "application/pdf"
        "txt", "log" -> "text/plain"
        "md", "markdown" -> "text/markdown"
        "csv" -> "text/csv"
        "json" -> "application/json"
        "html" -> "text/html"
        "zip" -> "application/zip"
        "mp4", "m4v" -> "video/mp4"
        "mov" -> "video/quicktime"
        "webm" -> "video/webm"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "wav" -> "audio/wav"
        "ogg", "opus" -> "audio/ogg"
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        else -> "application/octet-stream"
    }
}

/** Safe names (spec §5.5; upstream `AttachmentStaging.safeName`). */
object SafeName {
    /**
     * Last path component; control characters and `" \ / :` dropped; empty, `.` or `..` → `attachment`; at most
     * 180 UTF-8 bytes, keeping an extension of ≤ 32 bytes; cut at whole code points.
     */
    fun of(raw: String): String {
        val last = raw.substringAfterLast('/')
        val sb = StringBuilder()
        last.codePoints().forEach { cp -> if (!Character.isISOControl(cp) && cp != '"'.code && cp != '\\'.code && cp != '/'.code && cp != ':'.code) sb.appendCodePoint(cp) }
        val filtered = sb.toString()
        if (filtered.isEmpty() || filtered == "." || filtered == "..") return "attachment"
        if (utf8(filtered) <= 180) return filtered
        val dot = filtered.lastIndexOf('.')
        val ext = if (dot > 0) filtered.substring(dot + 1) else ""
        val suffix = if (ext.isNotEmpty() && utf8(ext) <= 32) ".$ext" else ""
        val stem = if (suffix.isEmpty()) filtered else filtered.dropLast(suffix.length)
        val out = StringBuilder()
        var bytes = utf8(suffix)
        var i = 0
        while (i < stem.length) {
            val cp = stem.codePointAt(i)
            val n = utf8(String(Character.toChars(cp)))
            if (bytes + n > 180) break
            out.appendCodePoint(cp); bytes += n
            i += Character.charCount(cp)
        }
        return out.toString() + suffix
    }

    /** A name's stem, for "<stem>.jpg". */
    fun stem(name: String): String {
        val dot = name.lastIndexOf('.')
        return (if (dot > 0) name.substring(0, dot) else name).ifEmpty { "photo" }
    }

    private fun utf8(s: String) = s.toByteArray(Charsets.UTF_8).size
}

/** Why a pick couldn't become an attachment (alert "Couldn't Attach", spec §4.6). */
class AttachmentPrepareError(override val message: String) : Exception(message) {
    companion object {
        fun tooLarge(name: String, app: String) =
            AttachmentPrepareError("“$name” is larger than ${AttachmentLimits.MAX_ITEM_MB} MB, the most $app can send.")
        val unreadablePhoto get() = AttachmentPrepareError("Couldn’t read the selected photo or video.")
        val unreadableFile get() = AttachmentPrepareError("Couldn’t read the selected file.")
        val cameraNotSaved get() = AttachmentPrepareError("Couldn’t save the camera photo.")
        val limitReached get() = AttachmentPrepareError("You can attach up to ${AttachmentLimits.MAX_PER_MESSAGE} items to one message.")
    }
}
