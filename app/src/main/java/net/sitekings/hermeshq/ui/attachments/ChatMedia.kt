package net.sitekings.hermeshq.ui.attachments

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.runtime.compositionLocalOf
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.chat.attachments.AttachmentCenter
import net.sitekings.hermeshq.chat.attachments.AttachmentLimits
import net.sitekings.hermeshq.chat.attachments.MediaKinds
import net.sitekings.hermeshq.chat.attachments.MessageAttachment
import net.sitekings.hermeshq.chat.attachments.SafeName
import java.io.File

/** What a chat's media views need: the account's attachments, the bot's profile, the stored chat and its tray key. */
class ChatMediaContext(
    val center: AttachmentCenter,
    val profile: String,
    val storedId: String,
    val chatKey: String,
) {
    // Owned by the current chat screen, discarded when it leaves composition.
    internal var recentPhotos: List<Uri> = emptyList()

    /** The original on disk for a message attachment (downloaded through the gateway when needed). */
    suspend fun originalFile(a: MessageAttachment, ceiling: Long): File? = when (val s = a.source) {
        is MessageAttachment.Source.Local -> s.file?.takeIf { it.exists() }
        is MessageAttachment.Source.Gateway -> center.media.original(profile, s.path, storedId, ceiling)
    }

    /** The file under its own name, ready to open or share. */
    suspend fun namedFile(a: MessageAttachment): File? = when (val s = a.source) {
        is MessageAttachment.Source.Local -> s.file?.takeIf { it.exists() }
        is MessageAttachment.Source.Gateway -> center.media.namedFile(profile, s.path, storedId, a.name)
    }
}

/** Provided by the chat screen; null elsewhere (media then draws as plain links). */
val LocalChatMedia = compositionLocalOf<ChatMediaContext?> { null }

/** Opening, sharing and saving files with other apps through the app's FileProvider (read-only grants). */
object MediaIntents {
    private fun authority(context: Context) = context.packageName + ".files"

    fun uri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, authority(context), file)

    /** Opens [file] in an app that shows its type; the share sheet when none does (spec §10). */
    fun open(context: Context, file: File, name: String) {
        val mime = MediaKinds.mime(name)
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri(context, file), mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            context.startActivity(view)
        } catch (e: ActivityNotFoundException) {
            share(context, file, name)
        }
    }

    fun share(context: Context, file: File, name: String) {
        val send = Intent(Intent.ACTION_SEND).setType(MediaKinds.mime(name))
            .putExtra(Intent.EXTRA_STREAM, uri(context, file)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            context.startActivity(Intent.createChooser(send, null))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "No app can open “$name”.", Toast.LENGTH_SHORT).show()
        }
    }

    /** A copy under its own name in the shared cache folder (the receiving app sees the name and type). */
    suspend fun shareCopy(context: Context, file: File, name: String): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "shared").apply { deleteRecursively(); mkdirs() }
        File(dir, SafeName.of(name)).also { file.copyTo(it, overwrite = true) }
    }

    /** Saving to the photo library needs no permission from Android 10; older versions don't offer Save. */
    val canSave: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    suspend fun saveToPhotos(context: Context, file: File, name: String): Boolean = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext false
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, SafeName.of(name))
            put(MediaStore.Images.Media.MIME_TYPE, MediaKinds.mime(name).takeIf { it.startsWith("image/") } ?: "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/HQ")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext false
        val ok = runCatching {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } != null
        }.getOrDefault(false)
        if (ok) {
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } else {
            resolver.delete(uri, null, null)
        }
        ok
    }

    /** A fresh file for the camera to write into (earlier captures are already imported, so the folder is cleared). */
    fun cameraFile(context: Context): File {
        val dir = File(context.cacheDir, "camera").apply { deleteRecursively(); mkdirs() }
        return File(dir, "camera-${System.currentTimeMillis()}.jpg")
    }

    const val FILE_CEILING = AttachmentLimits.FILE_DOWNLOAD_BYTES
}
