package net.sitekings.hermeshq

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.chat.attachments.AttachmentCenter
import net.sitekings.hermeshq.chat.attachments.AttachmentHydration
import net.sitekings.hermeshq.chat.attachments.AttachmentImporter
import net.sitekings.hermeshq.chat.attachments.AttachmentKind
import net.sitekings.hermeshq.chat.attachments.AttachmentSender
import net.sitekings.hermeshq.chat.attachments.MediaKinds
import net.sitekings.hermeshq.chat.attachments.MediaLoader
import net.sitekings.hermeshq.chat.attachments.MessageAttachment
import net.sitekings.hermeshq.chat.attachments.UploadState
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.model.parseRoster
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * End to end against upstream's attachments fixture (windows/ci/fixtures/attachments-gateway.py): upload by multipart,
 * attach by path, submit, staging cleanup, the stored `@image:` row, an authenticated download, and a stale runtime
 * during attach. Skipped unless HERMES_ATTACH_FIXTURE_CREDENTIALS names the credentials file the fixture wrote.
 */
class AttachmentsFixtureTest {
    private val credsPath = System.getenv("HERMES_ATTACH_FIXTURE_CREDENTIALS")
    private val plain = OkHttpClient()

    private fun fixture(url: String, path: String, body: JsonObject? = null): JsonObject {
        val rb = Request.Builder().url(url + path)
        if (body != null) rb.post(body.toString().toRequestBody("application/json".toMediaType()))
        return plain.newCall(rb.build()).execute().use { HermesJson.parseToJsonElement(it.body!!.string()).jsonObject }
    }

    private suspend fun <T : Any> poll(timeoutMs: Long = 10_000, probe: () -> T?): T = withTimeout(timeoutMs) {
        var value = probe()
        while (value == null) { delay(100); value = probe() }
        value
    }

    /** A tiny valid RGB PNG (the fixture checks the image extension and reads its size). */
    private fun png(w: Int, h: Int): ByteArray {
        fun chunk(type: String, data: ByteArray): ByteArray {
            val body = type.toByteArray() + data
            val crc = java.util.zip.CRC32().apply { update(body) }.value
            return java.nio.ByteBuffer.allocate(4).putInt(data.size).array() + body + java.nio.ByteBuffer.allocate(4).putInt(crc.toInt()).array()
        }
        val ihdr = java.nio.ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(2).put(0).put(0).put(0).array()
        val raw = java.io.ByteArrayOutputStream()
        repeat(h) { y -> raw.write(0); repeat(w) { x -> raw.write(x * 6); raw.write(y * 8); raw.write(200) } }
        val idat = java.io.ByteArrayOutputStream().also { out -> java.util.zip.DeflaterOutputStream(out).use { it.write(raw.toByteArray()) } }.toByteArray()
        return byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10) +
            chunk("IHDR", ihdr) + chunk("IDAT", idat) + chunk("IEND", ByteArray(0))
    }

    @Test fun photosAndFilesGoUpAttachAndComeBack() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val creds = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val url = creds.str("url")!!
        fixture(url, "/__fixture/attach-reset", JsonObject(emptyMap()))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dir = Files.createTempDirectory("attach-e2e").toFile()
        try {
            val account = SignIn.password(url, creds.str("username")!!, creds.str("password")!!)
            val http = GatewayHttp(account, onAccountChanged = {}, onRejected = {})
            SignIn.restore(http)
            val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
            conn.start()
            assertTrue("socket ready", conn.awaitReady(20_000))
            val center = AttachmentCenter(conn, scope, File(dir, "staging"), File(dir, "cache"), null)

            val roster = parseRoster(conn.call("profiles.list", buildJsonObject { put("include_sessions", false) }))
            val bot = roster.firstOrNull { it.profile == "default" } ?: roster.first()
            val stored = bot.canonical?.openId ?: run {
                val r = conn.call("session.list", buildJsonObject { put("profile", bot.profile); put("limit", 50); put("include_hidden", true) })
                r.asObj()!!["sessions"]!!.jsonArray.first().asObj()!!.str("id")!!
            }
            val chat = ChatSession(stored, bot.profile, bot.name, conn, TranscriptCache(File(dir, "tc")), scope, center)
            chat.open()
            withTimeout(20_000) { chat.state.first { !it.loading } }

            val png = File(dir, "src/chart.png").apply { parentFile!!.mkdirs(); writeBytes(png(40, 30)) }
            val pdf = File(dir, "src/report.pdf").apply { writeText("%PDF-1.4 demo report for Herald") }

            fun stage(files: List<File>) = center.add(chat.attachmentScope, bot.profile, files, AttachmentKind.FILE) { f, folder ->
                folder.mkdirs()
                val out = f.copyTo(File(folder, f.name))
                val image = MediaKinds.isImage(f.name)
                AttachmentImporter.Prepared(if (image) AttachmentKind.IMAGE else AttachmentKind.FILE, f.name, out, out.length(), if (image) 40 else null, if (image) 30 else null)
            }

            suspend fun uploadedTray(count: Int) = withTimeout(30_000) {
                center.items.first { m ->
                    val ids = center.tray(chat.attachmentScope).value
                    ids.size == count && ids.all { m[it]?.upload is UploadState.Uploaded }
                }
                center.takeForSend(chat.attachmentScope)
            }

            suspend fun turn(text: String, items: List<net.sitekings.hermeshq.chat.attachments.DraftAttachment>): String {
                val before = chat.messages.count { it.role == Role.ASSISTANT }
                chat.send(text, items)
                withTimeout(60_000) {
                    while (true) {
                        val s = chat.state.value
                        if (!s.busy && s.messages.count { it.role == Role.ASSISTANT } > before) break
                        s.notice?.let { throw AssertionError("send refused: $it") }
                        delay(100)
                    }
                }
                return chat.messages.last { it.role == Role.ASSISTANT }.text
            }

            // 1. A photo and a file with words.
            stage(listOf(png, pdf))
            val items = uploadedTray(2)
            assertEquals("Received 1 image(s) and 1 file(s).", turn("look", items))
            var state = fixture(url, "/__fixture/state")
            val uploads = state["uploads"]!!.jsonArray.map { it.jsonObject }
            assertEquals(2, uploads.count { it["status"]!!.jsonPrimitive.int == 200 })
            assertTrue(uploads.all { it.str("path")!!.startsWith("/fixture/uploads/.dispatch-attachments/") })
            val prompt = state["prompts"]!!.jsonArray.last().jsonObject
            assertTrue(prompt.str("text")!!.matches(Regex("@file:/fixture-home/attachments/report(-\\d+)?\\.pdf\n\nlook")))
            assertEquals(1, prompt["images"]!!.jsonArray.size)
            // The copied file's staging folder was released; the photo's never is.
            val deletes = state["deletes"]!!.jsonArray.map { it.jsonObject }
            assertEquals(1, deletes.size)
            assertEquals(200, deletes[0]["status"]!!.jsonPrimitive.int)
            val pdfUpload = uploads.first { it.str("path")!!.endsWith("/report.pdf") }.str("path")!!
            assertEquals(pdfUpload.substringBeforeLast('/'), deletes[0].str("path"))

            // 2. The stored row carries the photo as `@image:`; it downloads with the account's auth.
            chat.refreshTail()
            val mine = poll {
                chat.messages.lastOrNull { it.role == Role.USER && it.rowId != null && it.localAttachments.isEmpty() && it.attachmentRefs.any { r -> r.startsWith("@image:") } }
            }
            assertEquals("look", mine.text)
            val shown = AttachmentHydration.of(mine)
            assertEquals(listOf(MessageAttachment.Kind.FILE, MessageAttachment.Kind.IMAGE), shown.map { it.kind })
            val photoPath = shown.last().gatewayPath!!
            val got = File(dir, "dl/chart.png")
            val answer = http.download("/api/fs/download", MediaLoader.downloadQuery(photoPath, bot.profile, stored), got, 1L shl 20)
            assertEquals(200, answer.status)
            assertArrayEquals(png.readBytes(), got.readBytes())

            // 3. A photo alone asks the default question; a stale runtime during attach resumes once and still sends.
            fixture(url, "/__fixture/attach-control", buildJsonObject { put("imageAttach", "stale-once") })
            stage(listOf(png))
            assertEquals("Received 1 image(s) and 0 file(s).", turn("", uploadedTray(1)))
            state = fixture(url, "/__fixture/state")
            assertEquals(AttachmentSender.DEFAULT_QUESTION, state["prompts"]!!.jsonArray.last().jsonObject.str("text"))
            val ledger = state["attachLedger"]!!.jsonArray.map { it.jsonObject }
            assertTrue(ledger.any { it.str("method") == "image.attach" && it["error"]?.jsonPrimitive?.int == 4001 })
            assertEquals("no strict-param rejections", 0, ledger.count { it["error"]?.jsonPrimitive?.int == 4000 })
            assertTrue(ledger.filter { it.str("method") == "image.attach" }.all { it["params"]!!.jsonObject.keys == setOf("session_id", "path", "profile") })
            assertTrue(ledger.filter { it.str("method") == "file.attach" }.all { it["params"]!!.jsonObject.keys == setOf("session_id", "path", "name", "profile") })
            // Local copies are gone once the sends were acknowledged.
            poll { File(dir, "staging").listFiles().isNullOrEmpty().takeIf { it } }
            chat.close(); center.close(); conn.stop()
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }
}
