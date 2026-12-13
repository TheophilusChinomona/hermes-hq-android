package net.sitekings.hermeshq.attachments

import kotlinx.coroutines.runBlocking
import net.sitekings.hermeshq.chat.attachments.AttachmentStager
import net.sitekings.hermeshq.chat.attachments.AttachmentUploadError
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The upload and download wire (spec §3.2, §3.3, §3.6, §8.2) against a local stand-in. */
class AttachmentStagerTest {
    private lateinit var server: MockWebServer
    private lateinit var http: GatewayHttp
    private lateinit var dir: File

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        http = GatewayHttp(GatewayAccount(server.url("/").toString().trimEnd('/'), "otto"), onAccountChanged = {}, onRejected = {})
        dir = Files.createTempDirectory("stager").toFile()
    }

    @After fun tearDown() { server.shutdown() }

    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test fun readsTheRootOnceAndUploadsUnderStaging() = runBlocking {
        val src = File(dir, "report.pdf").apply { writeText("%PDF-1.4 demo") }
        server.enqueue(json("""{"path":"/home/wren"}"""))
        server.enqueue(json("""{"ok":true,"path":"/home/wren/.dispatch-attachments/F1/report.pdf"}"""))
        server.enqueue(json("""{"ok":true,"path":"/home/wren/.dispatch-attachments/F2/report.pdf"}"""))
        val stager = AttachmentStager(http, File(dir, "tmp"))
        val staged = stager.stage(src, "report.pdf", "default")
        stager.stage(src, "report.pdf", "default")

        val root = server.takeRequest()
        assertEquals("/api/files?profile=default", root.path)
        val upload = server.takeRequest()
        assertEquals("POST", upload.method)
        assertEquals("/api/files/upload-stream?profile=default", upload.path)
        assertTrue(upload.getHeader("Content-Type")!!.startsWith("multipart/form-data; boundary=hermes-"))
        val body = upload.body.readUtf8()
        val dest = Regex("name=\"path\"\r\n\r\n([^\r]+)\r\n").find(body)!!.groupValues[1]
        assertTrue(dest.matches(Regex("/home/wren/\\.dispatch-attachments/[0-9A-F-]{36}/report\\.pdf")))
        assertTrue(body.contains("name=\"overwrite\"\r\n\r\nfalse\r\n"))
        assertTrue(body.contains("filename=\"report.pdf\"\r\nContent-Type: application/octet-stream\r\n\r\n%PDF-1.4 demo\r\n"))
        assertEquals("/home/wren/.dispatch-attachments/F1/report.pdf", staged.path)
        assertEquals("/home/wren/.dispatch-attachments/" + dest.split('/')[4], staged.folder)
        // The second upload reused the cached root.
        assertEquals("/api/files/upload-stream?profile=default", server.takeRequest().path)
        assertEquals(3, server.requestCount)
        // No body files are left behind.
        assertTrue(File(dir, "tmp").listFiles().isNullOrEmpty())
    }

    @Test fun aStaleRootIsReadAgainOnceAndTooBigIsFinal() = runBlocking {
        val src = File(dir, "clip.bin").apply { writeBytes(ByteArray(10)) }
        server.enqueue(json("""{"path":"/old"}"""))
        server.enqueue(json("""{"detail":"Path outside managed files root"}""", 403))
        server.enqueue(json("""{"path":"/new"}"""))
        server.enqueue(json("""{"detail":"File is too large"}""", 413))
        try {
            AttachmentStager(http, File(dir, "tmp")).stage(src, "clip.bin", "default"); fail()
        } catch (e: AttachmentUploadError) {
            assertEquals(AttachmentUploadError.Kind.FINAL, e.kind)
            assertEquals("“clip.bin” is too big for your gateway.", e.reason)
        }
        assertEquals(4, server.requestCount)
    }

    @Test fun noRootPathMeansNoFolderAnd5xxIsRetryable() = runBlocking {
        val src = File(dir, "a.txt").apply { writeText("a") }
        server.enqueue(json("""{"entries":[]}"""))
        try { AttachmentStager(http, dir).stage(src, "a.txt", "default"); fail() } catch (e: AttachmentUploadError) {
            assertEquals(AttachmentUploadError.NO_FOLDER, e.reason)
        }
        server.enqueue(json("""{"path":"/r"}"""))
        server.enqueue(json("""{"detail":"boom"}""", 500))
        try { AttachmentStager(http, File(dir, "t2")).stage(src, "a.txt", "default"); fail() } catch (e: AttachmentUploadError) {
            assertEquals(AttachmentUploadError.Kind.RETRYABLE, e.kind)
            assertEquals("Couldn’t upload “a.txt” (gateway error 500).", e.reason)
        }
    }

    @Test fun releaseDeletesOnlyStagingFolders() = runBlocking {
        val stager = AttachmentStager(http, dir)
        server.enqueue(json("""{"ok":true}"""))
        stager.release("/home/wren/.dispatch-attachments/F1", "default")
        stager.release("/home/wren/Documents", "default") // never outside staging
        val req = server.takeRequest()
        assertEquals("DELETE", req.method)
        assertEquals("/api/files?profile=default", req.path)
        assertEquals("""{"path":"/home/wren/.dispatch-attachments/F1","recursive":true}""", req.body.readUtf8())
        assertEquals(1, server.requestCount)
    }

    @Test fun downloadsStreamToAFileWithACeiling() = runBlocking {
        server.enqueue(MockResponse().setBody("x".repeat(1000)))
        val to = File(dir, "media/a")
        val ok = http.download("/api/fs/download", listOf("path" to "/u/a.png"), to, 2000)
        assertTrue(ok.ok)
        assertEquals(1000L, to.length())
        assertEquals("/api/fs/download?path=%2Fu%2Fa.png", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("x".repeat(5000)))
        val big = File(dir, "media/b")
        try { http.download("/api/fs/download", listOf("path" to "/u/b.png"), big, 2000); fail() } catch (e: GatewayError) {
            assertEquals("response-too-large", e.code)
        }
        assertFalse(big.exists())
        assertTrue(File(dir, "media").listFiles()!!.none { it.name.endsWith(".part") })

        server.enqueue(json("""{"detail":"File not found"}""", 404))
        val missing = http.download("/api/fs/download", listOf("path" to "/u/c.png"), File(dir, "media/c"), 2000)
        assertEquals(404, missing.status)
        assertFalse(File(dir, "media/c").exists())
    }
}
