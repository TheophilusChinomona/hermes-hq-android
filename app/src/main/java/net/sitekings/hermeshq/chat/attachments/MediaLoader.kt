package net.sitekings.hermeshq.chat.attachments

import android.graphics.Bitmap
import android.util.LruCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import java.io.File
import java.security.MessageDigest

/** Why a gateway picture or file didn't load (spec §7.4–7.5). */
class MediaLoadError(val kind: Kind) : Exception(kind.name) {
    enum class Kind { NOT_FOUND, PRIVATE, TOO_LARGE, UNDECODABLE, FAILED }

    /** The detail words a picture the gateway refuses shows as a file row, or null for the retry tile. */
    val unavailableWords: String? get() = when (kind) {
        Kind.NOT_FOUND -> "Image · not on your gateway"
        Kind.PRIVATE -> "Image · your gateway keeps this file private"
        else -> null
    }
}

/**
 * Gateway media for one account (spec §8): `GET /api/fs/download` through the account's authenticated [GatewayHttp]
 * (cookies or bearer, no redirects), originals kept in a small disk cache (LRU by bytes), decoded downsampled with
 * BitmapFactory off the main thread into a small in-memory LRU. At most 3 downloads at once; one download per file.
 */
class MediaLoader(private val http: GatewayHttp, private val dir: File) {
    private val memory = object : LruCache<String, Bitmap>(memoryBudgetKb()) {
        override fun sizeOf(key: String, value: Bitmap) = maxOf(1, value.allocationByteCount / 1024)
    }
    private val gate = Semaphore(3)
    private val lock = Mutex()
    private val inflight = HashMap<String, CompletableDeferred<File>>()

    fun memoryKey(key: String, bucket: Int) = "$key@$bucket"

    /** A decoded picture already in memory (draws without a placeholder). */
    fun cached(key: String, px: Int): Bitmap? = memory.get(memoryKey(key, ImageDecode.bucket(px)))

    /** A gateway picture decoded for about [px] pixels on its long side. */
    suspend fun image(profile: String, path: String, sessionId: String?, px: Int): Bitmap {
        val key = gatewayKey(profile, path)
        val bucket = ImageDecode.bucket(px)
        memory.get(memoryKey(key, bucket))?.let { return it }
        val file = original(profile, path, sessionId, AttachmentLimits.IMAGE_DOWNLOAD_BYTES)
        return decodeInto(key, file, bucket)
    }

    /** A local file (your tray, your sent bubble) decoded for about [px] pixels. */
    suspend fun local(file: File, px: Int): Bitmap {
        val bucket = ImageDecode.bucket(px)
        val key = "l|" + file.path
        memory.get(memoryKey(key, bucket))?.let { return it }
        return decodeInto(key, file, bucket)
    }

    private suspend fun decodeInto(key: String, file: File, bucket: Int): Bitmap = withContext(Dispatchers.IO) {
        val bmp = ImageDecode.decode(file, bucket) ?: throw MediaLoadError(MediaLoadError.Kind.UNDECODABLE)
        memory.put(memoryKey(key, bucket), bmp)
        bmp
    }

    /** A gateway file on disk (downloaded once; later calls reuse it). */
    suspend fun original(profile: String, path: String, sessionId: String?, ceiling: Long): File {
        val key = gatewayKey(profile, path)
        val target = File(dir, "originals/" + hash(key))
        if (target.exists()) { target.setLastModified(System.currentTimeMillis()); return target }
        val (deferred, owner) = lock.withLock {
            inflight[key]?.let { it to false } ?: CompletableDeferred<File>().also { inflight[key] = it }.let { it to true }
        }
        if (!owner) return deferred.await()
        try {
            val file = gate.withPermit { fetch(path, profile, sessionId, target, ceiling) }
            deferred.complete(file)
            trim()
            return file
        } catch (e: Throwable) {
            deferred.completeExceptionally(e)
            throw e
        } finally {
            lock.withLock { inflight.remove(key) }
        }
    }

    /** A gateway file under its own name, for opening or sharing it (`files/<hash>/<name>`). */
    suspend fun namedFile(profile: String, path: String, sessionId: String?, name: String): File {
        val original = original(profile, path, sessionId, AttachmentLimits.FILE_DOWNLOAD_BYTES)
        return withContext(Dispatchers.IO) {
            val named = File(dir, "files/${hash(gatewayKey(profile, path))}/${SafeName.of(name)}")
            if (!named.exists()) { named.parentFile?.mkdirs(); original.copyTo(named, overwrite = true) }
            named
        }
    }

    private suspend fun fetch(path: String, profile: String, sessionId: String?, target: File, ceiling: Long): File {
        val answer = try {
            http.download("/api/fs/download", downloadQuery(path, profile, sessionId), target, ceiling)
        } catch (e: GatewayError) {
            throw if (e.code == "response-too-large") MediaLoadError(MediaLoadError.Kind.TOO_LARGE) else e
        }
        return when {
            answer.ok -> target
            answer.status == 404 -> throw MediaLoadError(MediaLoadError.Kind.NOT_FOUND)
            answer.status == 403 -> throw MediaLoadError(MediaLoadError.Kind.PRIVATE)
            else -> throw MediaLoadError(MediaLoadError.Kind.FAILED)
        }
    }

    /** Your sent photo or file, moved in under its gateway path so the stored row shows it with no download (§6.4 step 7). */
    suspend fun seed(profile: String, path: String, local: File) = withContext(Dispatchers.IO) {
        val key = gatewayKey(profile, path)
        // The pictures already decoded for your bubble serve the stored row too (no placeholder flash).
        for (b in intArrayOf(256, 512, 1024, 2048)) memory.get(memoryKey("l|" + local.path, b))?.let { memory.put(memoryKey(key, b), it) }
        val target = File(dir, "originals/" + hash(key))
        if (target.exists() || !local.exists()) return@withContext
        target.parentFile?.mkdirs()
        runCatching { local.copyTo(target, overwrite = true) }.onFailure { target.delete() }
    }

    /** Keeps the disk cache under 256 MiB, oldest first. */
    private suspend fun trim() = withContext(Dispatchers.IO) {
        val files = File(dir, "originals").listFiles()?.filter { it.isFile && !it.name.endsWith(".part") } ?: return@withContext
        var total = files.sumOf { it.length() }
        if (total <= DISK_BUDGET) return@withContext
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= DISK_BUDGET) break
            total -= f.length(); f.delete()
        }
        File(dir, "files").deleteRecursively()
    }

    fun clearMemory() = memory.evictAll()

    fun purge() { clearMemory(); dir.deleteRecursively() }

    companion object {
        const val DISK_BUDGET = 256L * 1024 * 1024

        fun gatewayKey(profile: String, path: String) = "g|$profile|$path"

        /** `session_id` only for a relative path (A8): with an absolute one Hermes would look the session up and 404. */
        fun isRelative(path: String): Boolean =
            !(path.startsWith("/") || path.startsWith("~") || path.startsWith("file:") || Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(path))

        fun downloadQuery(path: String, profile: String, sessionId: String?): List<Pair<String, String>> = buildList {
            add("path" to path)
            if (profile.isNotEmpty()) add("profile" to profile)
            if (sessionId != null && isRelative(path)) add("session_id" to sessionId)
        }

        fun hash(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

        /** A small LRU: an eighth of the heap, at most 48 MB. */
        private fun memoryBudgetKb(): Int = (minOf(Runtime.getRuntime().maxMemory() / 8, 48L * 1024 * 1024) / 1024).toInt().coerceAtLeast(4 * 1024)
    }
}
