package net.sitekings.hermeshq.chat.attachments

import java.io.File
import java.util.UUID

/**
 * The upload-stream body, built on disk (spec 1x-attachments §3.3; upstream `MultipartBody.swift`): fields `path`,
 * `overwrite=false`, `file`, the file streamed in 64 KiB reads with a byte ceiling. Never in memory.
 */
object MultipartBody {
    class Built(val file: File, val boundary: String, val length: Long) {
        val contentType: String get() = "multipart/form-data; boundary=$boundary"
    }

    class Failure(val reason: Reason) : Exception(reason.name) {
        enum class Reason { UNSAFE_NAME, TOO_LARGE, UNREADABLE }
    }

    fun boundary(): String = "hermes-" + UUID.randomUUID().toString().uppercase()

    fun head(destination: String, filename: String, boundary: String): ByteArray = (
        "--$boundary\r\nContent-Disposition: form-data; name=\"path\"\r\n\r\n$destination\r\n" +
            "--$boundary\r\nContent-Disposition: form-data; name=\"overwrite\"\r\n\r\nfalse\r\n" +
            "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$filename\"\r\n" +
            "Content-Type: application/octet-stream\r\n\r\n"
        ).toByteArray(Charsets.UTF_8)

    fun tail(boundary: String): ByteArray = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)

    /**
     * Builds the body for [source] (sent as [filename], to [destination] on the gateway) in [directory]. Stops with
     * TOO_LARGE past [limit] bytes of file and leaves no body file behind on any failure.
     */
    fun build(source: File, destination: String, filename: String, boundary: String, directory: File,
              limit: Long = AttachmentLimits.MAX_ITEM_BYTES): Built {
        // The filename sits in a quoted header: quotes, backslashes and line breaks break it. The destination is a
        // field value: a Windows root's backslashes are fine, a line break is not.
        if (filename.any { it == '\r' || it == '\n' || it == '"' || it == '\\' }) throw Failure(Failure.Reason.UNSAFE_NAME)
        if (destination.any { it == '\r' || it == '\n' }) throw Failure(Failure.Reason.UNSAFE_NAME)
        directory.mkdirs()
        val output = File(directory, "upload-${UUID.randomUUID()}.multipart")
        try {
            var length = 0L
            output.outputStream().use { out ->
                val head = head(destination, filename, boundary)
                out.write(head); length += head.size
                val input = try { source.inputStream() } catch (e: Exception) { throw Failure(Failure.Reason.UNREADABLE) }
                var count = 0L
                input.use {
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val n = it.read(buf)
                        if (n < 0) break
                        count += n
                        if (count > limit) throw Failure(Failure.Reason.TOO_LARGE)
                        out.write(buf, 0, n)
                    }
                }
                length += count
                val tail = tail(boundary)
                out.write(tail); length += tail.size
            }
            return Built(output, boundary, length)
        } catch (e: Exception) {
            output.delete()
            throw e
        }
    }
}
