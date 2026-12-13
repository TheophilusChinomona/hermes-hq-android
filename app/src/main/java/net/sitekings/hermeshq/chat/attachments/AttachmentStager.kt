package net.sitekings.hermeshq.chat.attachments

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** A file on the gateway: its stored path and the staging folder it sits in. */
data class StagedFile(val path: String, val folder: String)

/** Why a stage failed, in the words the tray and the refusal show (spec §3.3 table, §6.3; upstream `AttachmentUploadError`). */
class AttachmentUploadError(val kind: Kind, val reason: String) : Exception(reason) {
    enum class Kind {
        /** No connection: the upload waits and starts by itself when it is back. */
        WAITING,
        /** Network, timeout, 5xx: one automatic retry after 2 s, then failed (retryable). */
        RETRYABLE,
        /** The gateway refused it for good (name, size, no upload folder). */
        FINAL,
        /** The session ended: the app's sign-out path takes it from here. */
        SESSION_ENDED,
    }

    companion object {
        fun connection(name: String) = AttachmentUploadError(Kind.RETRYABLE, "Couldn’t upload “$name”. Check your connection and try again.")
        fun status(name: String, status: Int) = AttachmentUploadError(Kind.RETRYABLE, "Couldn’t upload “$name” (gateway error $status).")
        val noFolder get() = AttachmentUploadError(Kind.FINAL, NO_FOLDER)
        fun tooBig(name: String) = AttachmentUploadError(Kind.FINAL, "“$name” is too big for your gateway.")
        val badName get() = AttachmentUploadError(Kind.FINAL, "This file’s name has characters your gateway can’t take.")
        fun notStored(name: String) = AttachmentUploadError(Kind.FINAL, "Your gateway didn’t store “$name”.")
        val sessionEnded get() = AttachmentUploadError(Kind.SESSION_ENDED, "Your session ended. Sign in again to send this.")
        val waiting get() = AttachmentUploadError(Kind.WAITING, "Waiting for connection")
        fun refused(name: String, body: String?): AttachmentUploadError {
            val detail = body?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() }.asObj()?.str("detail")?.trim()
            return if (detail.isNullOrEmpty()) AttachmentUploadError(Kind.FINAL, "Your gateway refused “$name” (HTTP 400).")
            else AttachmentUploadError(Kind.FINAL, "Your gateway refused “$name”: $detail")
        }
        const val NO_FOLDER = "Your gateway has no folder for uploads."
    }
}

/**
 * Managed-files staging on the gateway (spec §3.2, §3.3, §3.6; upstream `AttachmentStager.swift`): read the upload
 * root once per profile, send one file as multipart (built on disk) to `<root>/.dispatch-attachments/<UUID>/<name>`,
 * and delete a staging folder when its copy is no longer needed.
 */
class AttachmentStager(private val http: GatewayHttp, private val tempDirectory: File) {
    private val roots = ConcurrentHashMap<String, String>()

    /** The upload root for [profile] (`GET /api/files`, only `path` is read; cached for the app run). */
    suspend fun root(profile: String): String {
        roots[profile]?.let { return it }
        val answer = try {
            http.request("GET", "/api/files", profileQuery(profile))
        } catch (e: Exception) {
            throw map(e, "", reading = true)
        }
        if (!answer.ok) throw mapStatus(answer.status, answer.body, "", reading = true)
        val path = answer.json().asObj()?.str("path")?.takeIf { it.isNotEmpty() } ?: throw AttachmentUploadError.noFolder
        roots[profile] = path
        return path
    }

    /** Uploads [file] as [name] (already a safe name) and returns where the gateway stored it. */
    suspend fun stage(file: File, name: String, profile: String, progress: ((Long, Long) -> Unit)? = null): StagedFile {
        var folderId = UUID.randomUUID().toString().uppercase()
        var rootRetried = false
        var conflictRetried = false
        while (true) {
            val root = root(profile)
            val folder = "$root/$STAGING_FOLDER/$folderId"
            val destination = "$folder/$name"
            val built = try {
                withContext(Dispatchers.IO) {
                    MultipartBody.build(file, destination, name, MultipartBody.boundary(), tempDirectory)
                }
            } catch (e: MultipartBody.Failure) {
                throw when (e.reason) {
                    MultipartBody.Failure.Reason.UNSAFE_NAME -> AttachmentUploadError.badName
                    MultipartBody.Failure.Reason.TOO_LARGE -> AttachmentUploadError(AttachmentUploadError.Kind.FINAL, "“$name” is larger than ${AttachmentLimits.MAX_ITEM_MB} MB.")
                    MultipartBody.Failure.Reason.UNREADABLE -> AttachmentUploadError(AttachmentUploadError.Kind.FINAL, "Couldn’t read “$name” on this phone.")
                }
            }
            try {
                val answer = try {
                    http.upload("/api/files/upload-stream", profileQuery(profile), built.contentType, built.file, progress)
                } catch (e: Exception) {
                    throw map(e, name, reading = false)
                }
                when {
                    (answer.status == 403 || answer.status == 404) && !rootRetried -> {
                        // The cached root went stale (moved, permissions): read it again once.
                        rootRetried = true; roots.remove(profile); continue
                    }
                    answer.status == 409 && !conflictRetried -> {
                        conflictRetried = true; folderId = UUID.randomUUID().toString().uppercase(); continue
                    }
                    !answer.ok -> throw mapStatus(answer.status, answer.body, name, reading = false)
                }
                val path = answer.json().asObj()?.str("path")?.takeIf { it.isNotEmpty() } ?: throw AttachmentUploadError.notStored(name)
                val parent = slashed(path).substringBeforeLast('/', "")
                return StagedFile(path, if (parent.substringAfterLast('/') == folderId) parent else folder)
            } finally {
                built.file.delete()
            }
        }
    }

    /** Deletes a staging folder, best effort, once (no retry loop; spec §3.6). */
    suspend fun release(folder: String, profile: String) {
        if (!slashed(folder).contains("/$STAGING_FOLDER/")) return
        runCatching {
            http.request("DELETE", "/api/files", profileQuery(profile), JsonObject(mapOf("path" to JsonPrimitive(folder), "recursive" to JsonPrimitive(true))))
        }
    }

    companion object {
        /** The staging folder under the gateway's files root (A13). */
        const val STAGING_FOLDER = ".dispatch-attachments"

        /**
         * A staging copy can go once the gateway stored its own copy elsewhere (`uploaded` true and the stored path
         * outside the staging folder).
         */
        fun stagedCopyReleased(uploaded: Boolean?, storedPath: String?, folder: String): Boolean {
            if (uploaded != true || storedPath.isNullOrEmpty()) return false
            val stored = slashed(storedPath)
            val f = slashed(folder)
            return !(stored == f || stored.startsWith("$f/"))
        }

        fun slashed(path: String) = path.replace('\\', '/')

        fun profileQuery(profile: String): List<Pair<String, String>> = if (profile.isEmpty()) emptyList() else listOf("profile" to profile)

        fun mapStatus(status: Int, body: String?, name: String, reading: Boolean): AttachmentUploadError {
            if (reading) return when (status) {
                400, 403, 404 -> AttachmentUploadError.noFolder
                401 -> AttachmentUploadError.sessionEnded
                else -> AttachmentUploadError(AttachmentUploadError.Kind.RETRYABLE, "Couldn’t reach your gateway’s upload folder (gateway error $status). Try again.")
            }
            return when (status) {
                400 -> AttachmentUploadError.refused(name, body)
                401 -> AttachmentUploadError.sessionEnded
                403, 404 -> AttachmentUploadError.noFolder
                413 -> AttachmentUploadError.tooBig(name)
                else -> AttachmentUploadError.status(name, status)
            }
        }

        fun map(e: Throwable, name: String, reading: Boolean): Throwable {
            if (e is AttachmentUploadError || e is kotlinx.coroutines.CancellationException) return e
            if (e is GatewayError) return when {
                e.isRejection -> AttachmentUploadError.sessionEnded
                e.code == "tailscale-off" -> AttachmentUploadError.waiting
                e.code == "response-too-large" -> if (reading) AttachmentUploadError.noFolder else AttachmentUploadError.notStored(name)
                reading -> AttachmentUploadError(AttachmentUploadError.Kind.RETRYABLE, "Couldn’t reach your gateway. Try again.")
                else -> AttachmentUploadError.connection(name)
            }
            return if (reading) AttachmentUploadError(AttachmentUploadError.Kind.RETRYABLE, "Couldn’t reach your gateway. Try again.")
            else AttachmentUploadError.connection(name)
        }
    }
}
