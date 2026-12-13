package net.sitekings.hermeshq.voice

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/**
 * Where memos live on this phone (1x-voice §3.6, §6): recordings under `files/memos/<account>/`, drafts by chat,
 * the shapes (48 peaks and the length) by path, and the playback cache of gateway files under `cache/memos/<account>/`
 * (LRU 64 files / 128 MB). Gateway paths are aliased to the local recording after a send, so a bubble keeps playing the
 * same file. Everything is per account; sign-out purges the cache.
 */
class MemoFiles(context: Context, accountKey: String) {
    private val account = sha(accountKey).take(16)
    val root = File(context.filesDir, "memos/$account")
    private val cacheDir = File(context.cacheDir, "memos/$account")
    private val shapesFile = File(root, "shapes.json")
    private val draftsFile = File(root, "drafts.json")
    private val aliasFile = File(root, "aliases.json")
    private val lock = Any()
    private val shapes = LinkedHashMap<String, Shape>()
    private val aliases = HashMap<String, String>()
    private val drafts = HashMap<String, MutableList<Draft>>()
    private val flights = ConcurrentHashMap<String, CompletableDeferred<File>>()
    private val failedShapes = ConcurrentHashMap.newKeySet<String>()
    private val shapeLine = Mutex()

    data class Shape(val peaks: List<Double>, val seconds: Double)
    data class Draft(val path: String, val seconds: Double, val text: String?)

    init { load() }

    /** A new take's file: `<root>/<uuid>/voice-memo.m4a` (the name every client recognises). */
    fun newTake(): File = File(root, UUID.randomUUID().toString()).also { it.mkdirs() }.let { File(it, "voice-memo.m4a") }

    fun isLocal(path: String): Boolean = path.startsWith(root.absolutePath + "/")

    /** The local file for a path: a recording here, an alias of a sent memo, or a cached download. */
    fun localFor(path: String): File? {
        if (isLocal(path)) return File(path).takeIf { it.exists() }
        synchronized(lock) { aliases[path] }?.let { File(it).takeIf { f -> f.exists() }?.let { f -> return f } }
        return cached(path)
    }

    fun alias(gatewayPath: String, local: File) {
        synchronized(lock) {
            aliases[gatewayPath] = local.absolutePath
            shapes[local.absolutePath]?.let { shapes[gatewayPath] = it }
            saveLocked()
        }
    }

    // ---- Shapes ----

    fun shape(path: String): Shape? = synchronized(lock) { shapes[path] }

    fun putShape(path: String, shape: Shape) = synchronized(lock) {
        shapes.remove(path)
        shapes[path] = shape
        while (shapes.size > 64) shapes.remove(shapes.keys.first())
        saveLocked()
    }

    /** The memo's shape: stored, else fetched and computed off the main thread, one at a time. Null when it can't be. */
    suspend fun loadShape(path: String, http: GatewayHttp?, profile: String): Shape? {
        shape(path)?.let { return it }
        if (path in failedShapes) return null
        return shapeLine.withLock {
            shape(path)?.let { return@withLock it }
            try {
                val file = resolve(path, http, profile)
                val computed = withContext(Dispatchers.Default) { MemoWaveform.compute(file) }
                putShape(path, computed)
                computed
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                failedShapes.add(path)
                null
            }
        }
    }

    // ---- Playback cache (§6.2) ----

    private fun cacheFile(path: String): File = File(cacheDir, sha(path) + "." + path.substringAfterLast('.', "m4a").lowercase().take(5))

    private fun cached(path: String): File? = cacheFile(path).takeIf { it.exists() }?.also { it.setLastModified(System.currentTimeMillis()) }

    /** The local file, a cache hit, or a download (`GET /api/fs/download`); concurrent asks share one flight. */
    suspend fun resolve(path: String, http: GatewayHttp?, profile: String): File {
        localFor(path)?.let { return it }
        if (http == null) throw GatewayError("unavailable", "Couldn’t load audio")
        flights[path]?.let { return it.await() }
        val flight = CompletableDeferred<File>()
        flights[path] = flight
        try {
            val to = cacheFile(path)
            val a = http.download("/api/fs/download", listOf("path" to path) + VoiceWire.profileQuery(profile), to, 32L shl 20)
            if (!a.ok || !to.exists()) throw GatewayError("http-${a.status}", "Couldn’t load audio", a.status)
            trimCache()
            flight.complete(to)
            return to
        } catch (e: Exception) {
            flight.completeExceptionally(e)
            throw e
        } finally {
            flights.remove(path)
        }
    }

    private fun trimCache() {
        val files = cacheDir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
        var bytes = 0L
        files.forEachIndexed { i, f ->
            bytes += f.length()
            if (i >= 64 || bytes > 128L shl 20) f.delete()
        }
    }

    fun purgeCache() { cacheDir.deleteRecursively() }

    // ---- Drafts (§3.6): never loses audio; the newest first ----

    fun drafts(scope: String): List<Draft> = synchronized(lock) { drafts[scope]?.toList().orEmpty() }

    fun pushDraft(scope: String, draft: Draft) = synchronized(lock) {
        val list = drafts.getOrPut(scope) { ArrayList() }
        list.removeAll { it.path == draft.path }
        list.add(0, draft)
        saveLocked()
    }

    /** The draft leaves the store (sent, or Remove). [deleteFile]: Remove deletes the recording too. */
    fun dropDraft(scope: String, path: String, deleteFile: Boolean) = synchronized(lock) {
        drafts[scope]?.removeAll { it.path == path }
        if (drafts[scope]?.isEmpty() == true) drafts.remove(scope)
        saveLocked()
        if (deleteFile && isLocal(path)) File(path).parentFile?.deleteRecursively()
    }

    private fun load() = synchronized(lock) {
        runCatching {
            if (shapesFile.exists()) HermesJson.parseToJsonElement(shapesFile.readText()).jsonObject.forEach { (k, v) ->
                val o = v.jsonObject
                val peaks = o["peaks"]?.jsonArray?.mapNotNull { it.jsonPrimitive.doubleOrNull } ?: return@forEach
                shapes[k] = Shape(peaks, o["seconds"]?.jsonPrimitive?.doubleOrNull ?: 0.0)
            }
        }
        runCatching {
            if (aliasFile.exists()) HermesJson.parseToJsonElement(aliasFile.readText()).jsonObject.forEach { (k, v) -> aliases[k] = v.jsonPrimitive.content }
        }
        runCatching {
            if (draftsFile.exists()) HermesJson.parseToJsonElement(draftsFile.readText()).jsonObject.forEach { (scope, v) ->
                drafts[scope] = (v as JsonArray).mapNotNull { d ->
                    val o = d as? JsonObject ?: return@mapNotNull null
                    val p = (o["path"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                    if (!File(p).exists()) return@mapNotNull null
                    Draft(p, (o["seconds"] as? JsonPrimitive)?.doubleOrNull ?: 0.0, (o["text"] as? JsonPrimitive)?.content)
                }.toMutableList()
            }
        }
    }

    private fun saveLocked() {
        runCatching {
            root.mkdirs()
            shapesFile.writeText(buildJsonObject {
                shapes.forEach { (k, s) -> put(k, buildJsonObject { put("peaks", buildJsonArray { s.peaks.forEach { add(JsonPrimitive(it)) } }); put("seconds", s.seconds) }) }
            }.toString())
            aliasFile.writeText(buildJsonObject { aliases.forEach { (k, v) -> put(k, v) } }.toString())
            draftsFile.writeText(buildJsonObject {
                drafts.forEach { (scope, list) ->
                    put(scope, buildJsonArray {
                        list.forEach { d -> add(buildJsonObject { put("path", d.path); put("seconds", d.seconds); d.text?.let { put("text", it) } }) }
                    })
                }
            }.toString())
        }
    }

    companion object {
        private val shared = ConcurrentHashMap<String, MemoFiles>()
        fun forAccount(context: Context, accountKey: String): MemoFiles =
            shared.getOrPut(accountKey) { MemoFiles(context.applicationContext, accountKey) }

        fun sha(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/** A memo's 48 peaks (normalised to the loudest) and its length, decoded here (1x-voice §6.3). Refuses over 660 s. */
object MemoWaveform {
    suspend fun compute(file: File): MemoFiles.Shape {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw IllegalStateException("Audio could not be decoded.")
            val format = extractor.getTrackFormat(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            if (durationUs <= 0 || durationUs > 660_000_000L) throw IllegalStateException("Audio is empty or exceeds the memo limit.")
            extractor.selectTrack(track)
            val c = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = c
            c.configure(format, null, null, 0)
            c.start()
            val peaks = DoubleArray(48)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val i = c.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val buf = c.getInputBuffer(i)!!
                        val n = extractor.readSampleData(buf, 0)
                        if (n < 0) { c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { c.queueInputBuffer(i, 0, n, extractor.sampleTime, 0); extractor.advance() }
                    }
                }
                val o = c.dequeueOutputBuffer(info, 10_000)
                if (o >= 0) {
                    val out = c.getOutputBuffer(o)
                    if (out != null && info.size > 0) {
                        out.position(info.offset)
                        val shorts = out.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                        val bin = ((info.presentationTimeUs * 48) / durationUs).toInt().coerceIn(0, 47)
                        var peak = peaks[bin]
                        while (shorts.hasRemaining()) peak = maxOf(peak, abs(shorts.get() / 32768.0))
                        peaks[bin] = peak
                    }
                    c.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                }
            }
            val maximum = peaks.maxOrNull() ?: 0.0
            val normalised = if (maximum > 0) peaks.map { Math.round(it / maximum * 1000) / 1000.0 } else peaks.toList()
            return MemoFiles.Shape(normalised, durationUs / 1_000_000.0)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }
}
