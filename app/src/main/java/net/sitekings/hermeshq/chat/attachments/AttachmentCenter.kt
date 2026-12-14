package net.sitekings.hermeshq.chat.attachments

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.R
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.RpcException
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Photos and files for one signed-in account (spec 1x-attachments §6): each chat's tray, the local copies, one upload
 * at a time (eager, as soon as a tile is ready), and the attach steps of a send. A tray's uploads keep going while
 * its chat is off screen. Drafts live for the app run only.
 */
class AttachmentCenter(
    private val conn: GatewayConnection,
    private val scope: CoroutineScope,
    /** Local copies, one `<draft id>/<name>` folder each. */
    val stagingRoot: File,
    cacheRoot: File,
    private val importer: AttachmentImporter?,
) {
    /** Local copies in `files/attachments/<account>/` (the app keeps no backups); caches in `cache/{uploads,media}/<account>/`. */
    constructor(context: Context, conn: GatewayConnection, scope: CoroutineScope) : this(
        conn, scope,
        File(context.filesDir, "attachments/" + hash(conn.http.account.key)),
        context.cacheDir,
        AttachmentImporter(context.applicationContext.contentResolver, context.getString(R.string.app_name)),
    )

    private val accountHash = hash(conn.http.account.key)
    val stager = AttachmentStager(conn.http, File(cacheRoot, "uploads/$accountHash"))
    val media = MediaLoader(conn.http, File(cacheRoot, "media/$accountHash"))

    private val _items = MutableStateFlow<Map<String, DraftAttachment>>(emptyMap())
    /** Every draft attachment of this account, by id (tray tiles and sends in flight read their state here). */
    val items: StateFlow<Map<String, DraftAttachment>> = _items
    private val trays = ConcurrentHashMap<String, MutableStateFlow<List<String>>>()
    private val profiles = ConcurrentHashMap<String, String>()
    private val pickErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val pendingPickErrors: StateFlow<Map<String, String>> = pickErrors

    private val queue = Channel<String>(Channel.UNLIMITED)
    // A single full-size decode can require multiple bitmaps. Keep multi-pick memory bounded.
    private val preparation = Semaphore(1)
    private var current: Pair<String, Job>? = null
    private val worker: Job = scope.launch { for (id in queue) runUpload(id) }

    /** The gateway's connection count: a picture that failed retries once when it moves (spec §7.4). */
    val readyCount get() = conn.readyCount

    init {
        // Launch sweep: copies left by an earlier run (no drafts survive a restart) and older than 10 minutes.
        scope.launch(Dispatchers.IO) {
            val cutoff = System.currentTimeMillis() - 600_000
            stagingRoot.listFiles()?.filter { it.isDirectory && it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
        }
    }

    fun tray(chatKey: String): StateFlow<List<String>> = trays.getOrPut(chatKey) { MutableStateFlow(emptyList()) }

    fun consumePickError(chatKey: String) { pickErrors.update { it - chatKey } }

    private fun reportPickError(chatKey: String, reason: String) {
        pickErrors.update { it + (chatKey to reason) }
    }

    private fun update(id: String, change: (DraftAttachment) -> DraftAttachment) {
        _items.update { m -> m[id]?.let { m + (id to change(it)) } ?: m }
    }

    // ---- Picking ------------------------------------------------------------------------------------------------

    /** Adds picks to a chat's tray: tiles appear at once as Preparing, then upload one at a time. */
    fun add(chatKey: String, profile: String, uris: List<Uri>, origin: AttachmentImporter.Origin) {
        val importer = importer ?: return
        add(chatKey, profile, uris, if (origin == AttachmentImporter.Origin.FILES) AttachmentKind.FILE else AttachmentKind.IMAGE) { uri, folder ->
            importer.prepare(uri, origin, folder)
        }
    }

    /** Adds [sources] to a chat's tray, each prepared off the main thread into its own folder by [prepare]. */
    fun <T> add(chatKey: String, profile: String, sources: List<T>, kindGuess: AttachmentKind, prepare: (T, File) -> AttachmentImporter.Prepared) {
        val tray = trays.getOrPut(chatKey) { MutableStateFlow(emptyList()) }
        val room = AttachmentLimits.MAX_PER_MESSAGE - tray.value.size
        val taken = sources.take(minOf(room.coerceAtLeast(0), AttachmentLimits.MAX_PER_PICK))
        if (sources.size > taken.size) {
            val reason = if (room < AttachmentLimits.MAX_PER_PICK) AttachmentPrepareError.limitReached.message
                else "Select up to ${AttachmentLimits.MAX_PER_PICK} items at a time."
            reportPickError(chatKey, reason)
        }
        for (source in taken) {
            val id = UUID.randomUUID().toString().uppercase()
            _items.update { it + (id to DraftAttachment(id, kindGuess, "", null)) }
            profiles[id] = profile
            tray.update { it + id }
            scope.launch {
                val folder = File(stagingRoot, id)
                runCatching {
                    preparation.withPermit {
                        if (_items.value[id] == null) return@launch
                        withContext(Dispatchers.IO) { prepare(source, folder) }
                    }
                }
                    .onSuccess { p ->
                        if (_items.value[id] == null) { withContext(Dispatchers.IO) { folder.deleteRecursively() }; return@onSuccess }
                        update(id) { it.copy(kind = p.kind, name = p.name, localFile = p.file, byteSize = p.byteSize, pixelWidth = p.width, pixelHeight = p.height, upload = UploadState.Waiting) }
                        queue.trySend(id)
                    }
                    .onFailure { e ->
                        if (_items.value[id] != null && e !is CancellationException) {
                            reportPickError(chatKey, (e as? AttachmentPrepareError)?.message ?: AttachmentPrepareError.unreadableFile.message)
                        }
                        drop(id)
                        profiles.remove(id)
                    }
            }
        }
    }

    /** Removes a tile: cancels its upload, deletes the local copy and, if uploaded, the gateway staging folder. */
    fun remove(id: String) {
        val item = _items.value[id] ?: return
        current?.takeIf { it.first == id }?.second?.cancel()
        drop(id)
        (item.upload as? UploadState.Uploaded)?.let { up -> profiles[id]?.let { p -> scope.launch { stager.release(up.folder, p) } } }
        profiles.remove(id)
    }

    private fun drop(id: String) {
        _items.update { it - id }
        trays.values.forEach { t -> t.update { it - id } }
        scope.launch(Dispatchers.IO) { File(stagingRoot, id).deleteRecursively() }
    }

    /** Try Again on a failed tile. */
    fun retry(id: String) {
        while (true) {
            val items = _items.value
            val item = items[id] ?: return
            if ((item.upload as? UploadState.Failed)?.retryable != true) return
            if (_items.compareAndSet(items, items + (id to item.copy(upload = UploadState.Waiting)))) break
        }
        queue.trySend(id)
    }

    /** Ready to send: no tile still preparing. */
    fun ready(ids: List<String>) = ids.none { _items.value[it]?.upload is UploadState.Preparing }

    /** Takes a chat's tray for a send (the composer clears it in the same frame). */
    fun takeForSend(chatKey: String): List<DraftAttachment> {
        val tray = trays[chatKey] ?: return emptyList()
        val ids = tray.value
        val all = _items.value
        val items = ids.map { all[it] ?: return emptyList() }
        if (items.any { it.upload is UploadState.Preparing }) return emptyList()
        return if (tray.compareAndSet(ids, emptyList())) items else emptyList()
    }

    /** A refused or withdrawn send's attachments go back in front of the tray (dedupe by id), upload state kept. */
    fun restore(chatKey: String, items: List<DraftAttachment>) {
        if (items.isEmpty()) return
        val tray = trays.getOrPut(chatKey) { MutableStateFlow(emptyList()) }
        val ids = items.map { it.id }.filter { _items.value[it] != null }
        tray.update { now -> ids + now.filter { it !in ids } }
    }

    // ---- Uploads ------------------------------------------------------------------------------------------------

    private suspend fun runUpload(id: String) {
        val item = _items.value[id] ?: return
        if (item.upload !is UploadState.Waiting) return
        val file = item.localFile ?: return
        val profile = profiles[id] ?: return
        // Starts when the connection is ready; until then the tile shows Waiting.
        while (!conn.awaitReady(20_000)) { if (_items.value[id] == null) return }
        if (_items.value[id]?.upload != UploadState.Waiting) return
        val job = scope.launch {
            var retried = false
            while (true) {
                try {
                    var lastPercent = -1
                    val staged = stager.stage(file, item.name, profile) { sent, total ->
                        val pct = if (total > 0) (sent * 100 / total).toInt() else 0
                        if (pct != lastPercent) {
                            lastPercent = pct
                            // Progress never overwrites the outcome (callbacks can land after it).
                            update(id) { if (it.upload == UploadState.Waiting || it.upload is UploadState.Uploading) it.copy(upload = UploadState.Uploading(sent, total)) else it }
                        }
                    }
                    if (_items.value[id] == null) { stager.release(staged.folder, profile); return@launch }
                    update(id) { it.copy(upload = UploadState.Uploaded(staged.path, staged.folder)) }
                    return@launch
                } catch (e: AttachmentUploadError) {
                    when {
                        e.kind == AttachmentUploadError.Kind.RETRYABLE && !retried -> { retried = true; delay(2_000) }
                        e.kind == AttachmentUploadError.Kind.WAITING -> {
                            update(id) { it.copy(upload = UploadState.Waiting) }
                            conn.awaitReady(20_000); delay(2_000)
                        }
                        else -> {
                            val retryable = e.kind == AttachmentUploadError.Kind.RETRYABLE || e.reason == AttachmentUploadError.NO_FOLDER
                            update(id) { it.copy(upload = UploadState.Failed(e.reason, retryable)) }
                            return@launch
                        }
                    }
                }
            }
        }
        current = id to job
        job.join()
        current = null
        // A cancelled upload (the tile was removed) leaves its state alone; nothing else to do.
    }

    /**
     * Waits until [id] is uploaded. A failed retryable upload is tried once more when [retryFailed]. Returns the staged
     * file, or the refusal words.
     */
    suspend fun awaitUploaded(id: String, retryFailed: Boolean): Result<StagedFile> {
        var retried = false
        while (true) {
            when (val s = _items.value[id]?.upload) {
                null -> return Result.failure(Exception(GONE))
                is UploadState.Uploaded -> return Result.success(StagedFile(s.path, s.folder))
                is UploadState.Failed -> {
                    if (!retryFailed || retried || !s.retryable) return Result.failure(Exception(s.reason))
                    retried = true
                    retry(id)
                }
                else -> _items.first { m -> m[id]?.upload.let { it == null || it is UploadState.Uploaded || it is UploadState.Failed } }
            }
        }
    }

    // ---- Send (spec §6.4 steps 3–7) ------------------------------------------------------------------------------

    /** What a send attached: photos (draft id → path Hermes keeps), file refs, and staging folders to release. */
    class AttachedSend {
        val photos = ArrayList<Pair<String, String>>()
        val fileRefs = ArrayList<String>()
        val releasedFolders = ArrayList<String>()
        /** The refs the stored row will carry (leading `@file:` lines, then one `@image:` line per photo). */
        val refs: List<String> get() = fileRefs + photos.map { "@image:" + it.second }
    }

    sealed interface Prepared {
        class Ready(val sent: AttachedSend) : Prepared
        class Refused(val reason: String) : Prepared
        data object Stopped : Prepared
    }

    /**
     * Awaits uploads, then `image.attach` per photo and `file.attach` per file in tray order. A stale runtime resumes
     * once ([runtime] with force) and starts again from the first. Any other failure detaches the photos already
     * attached and refuses the send.
     */
    suspend fun attachForSend(
        items: List<DraftAttachment>,
        profile: String,
        runtime: suspend (force: Boolean) -> String,
        stopped: () -> Boolean,
    ): Prepared {
        var resumed = false
        var rid = runtime(false)
        outer@ while (true) {
            val sent = AttachedSend()
            for (a in items) {
                if (stopped()) { detach(sent, rid, profile); return Prepared.Stopped }
                val staged = awaitUploaded(a.id, retryFailed = true).getOrElse { e ->
                    detach(sent, rid, profile)
                    return if (stopped()) Prepared.Stopped else Prepared.Refused(e.message ?: GONE)
                }
                if (stopped()) { detach(sent, rid, profile); return Prepared.Stopped }
                try {
                    if (a.kind == AttachmentKind.IMAGE) {
                        val r = conn.call("image.attach", AttachmentSender.imageAttachParams(rid, staged.path, profile), 60_000)
                        val done = AttachmentSender.parseImageAttach(r, staged.path)
                            ?: run { detach(sent, rid, profile); return Prepared.Refused(AttachmentSender.refusal(r, a.name)) }
                        sent.photos += a.id to done.storedPath
                    } else {
                        val r = conn.call("file.attach", AttachmentSender.fileAttachParams(rid, staged.path, a.name, profile), 60_000)
                        val done = AttachmentSender.parseFileAttach(r, staged.path)
                            ?: run { detach(sent, rid, profile); return Prepared.Refused(AttachmentSender.refusal(r, a.name)) }
                        done.refText?.let { sent.fileRefs += it }
                        if (AttachmentStager.stagedCopyReleased(done.uploaded, done.storedPath, staged.folder)) sent.releasedFolders += staged.folder
                    }
                } catch (e: RpcException) {
                    if (AttachmentSender.isStale(e.code, e.message) && !resumed) {
                        resumed = true
                        rid = runtime(true)
                        continue@outer
                    }
                    detach(sent, rid, profile)
                    return if (stopped()) Prepared.Stopped else Prepared.Refused(e.message.ifBlank { AttachmentSender.notAccepted(a.name) })
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    detach(sent, rid, profile)
                    return Prepared.Refused(AttachmentSender.notAccepted(a.name))
                }
            }
            if (stopped()) { detach(sent, rid, profile); return Prepared.Stopped }
            return Prepared.Ready(sent)
        }
    }

    /** After a stale `prompt.submit` and its resume: the photos again on the new runtime (A5). Null when all attached. */
    suspend fun reattachPhotos(sent: AttachedSend, rid: String, profile: String): String? {
        val again = ArrayList<Pair<String, String>>()
        for ((id, path) in sent.photos) {
            val name = MediaKinds.name(path, true)
            val reason = try {
                val r = conn.call("image.attach", AttachmentSender.imageAttachParams(rid, path, profile), 60_000)
                val done = AttachmentSender.parseImageAttach(r, path)
                if (done != null) { again += id to done.storedPath; null } else AttachmentSender.refusal(r, name)
            } catch (e: RpcException) {
                e.message.ifBlank { AttachmentSender.notAccepted(name) }
            }
            if (reason != null) {
                sent.photos.clear(); sent.photos += again
                detach(sent, rid, profile)
                return reason
            }
        }
        sent.photos.clear(); sent.photos += again
        return null
    }

    /** `image.detach` for each photo attached in a send that won't be submitted (A6), errors ignored. */
    suspend fun detach(sent: AttachedSend, rid: String?, profile: String) {
        if (rid == null) return
        for ((_, path) in sent.photos) {
            runCatching { conn.call("image.detach", AttachmentSender.imageDetachParams(rid, path, profile), 15_000) }
        }
    }

    /** After the ack: seed the media cache with the local copies, release copied files' staging folders, drop the local copies. */
    suspend fun finish(sent: AttachedSend, items: List<DraftAttachment>, profile: String) {
        val photoPaths = sent.photos.toMap()
        for (a in items) {
            val local = a.localFile ?: continue
            photoPaths[a.id]?.let { media.seed(profile, it, local) }
        }
        for (folder in sent.releasedFolders) stager.release(folder, profile)
        items.forEach { profiles.remove(it.id); drop(it.id) }
    }

    /** Ends this account's work (switching accounts): uploads stop; local copies stay until the next sweep. */
    fun close() {
        current?.second?.cancel()
        worker.cancel()
        queue.close()
        media.clearMemory()
    }

    /** Sign-out: everything of this account on this phone goes. */
    fun purge() {
        close()
        scope.launch(Dispatchers.IO) {
            stagingRoot.deleteRecursively()
            media.purge()
        }
    }

    companion object {
        const val GONE = "This attachment is no longer on this phone."
        private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    }
}
