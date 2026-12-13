package net.sitekings.hermeshq.attachments

import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.chat.HistoryFold
import net.sitekings.hermeshq.chat.attachments.AttachmentHydration
import net.sitekings.hermeshq.chat.attachments.AttachmentKind
import net.sitekings.hermeshq.chat.attachments.AttachmentSender
import net.sitekings.hermeshq.chat.attachments.AttachmentStager
import net.sitekings.hermeshq.chat.attachments.DraftAttachment
import net.sitekings.hermeshq.chat.attachments.ImageDecode
import net.sitekings.hermeshq.chat.attachments.MediaKinds
import net.sitekings.hermeshq.chat.attachments.MediaLayout
import net.sitekings.hermeshq.chat.attachments.MediaLoader
import net.sitekings.hermeshq.chat.attachments.MediaRefs
import net.sitekings.hermeshq.chat.attachments.MessageAttachment
import net.sitekings.hermeshq.chat.attachments.MultipartBody
import net.sitekings.hermeshq.chat.attachments.SafeName
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Pure attachment rules, mirroring upstream `Tests/Attachments/AttachmentPureTests.swift` where it has them. */
class AttachmentPureTest {
    private fun tmp(): File = Files.createTempDirectory("att").toFile()

    // ---- Multipart body (spec §3.3) -------------------------------------------------------------------------

    @Test fun bodyIsByteExact() {
        val dir = tmp()
        val src = File(dir, "src.txt").apply { writeText("hello") }
        val built = MultipartBody.build(src, "/root/.dispatch-attachments/F/report.pdf", "report.pdf", "hermes-B", File(dir, "out"))
        val expected = "--hermes-B\r\nContent-Disposition: form-data; name=\"path\"\r\n\r\n/root/.dispatch-attachments/F/report.pdf\r\n" +
            "--hermes-B\r\nContent-Disposition: form-data; name=\"overwrite\"\r\n\r\nfalse\r\n" +
            "--hermes-B\r\nContent-Disposition: form-data; name=\"file\"; filename=\"report.pdf\"\r\n" +
            "Content-Type: application/octet-stream\r\n\r\nhello\r\n--hermes-B--\r\n"
        assertEquals(expected, built.file.readText())
        assertEquals(expected.toByteArray().size.toLong(), built.length)
        assertEquals("multipart/form-data; boundary=hermes-B", built.contentType)
        assertTrue(MultipartBody.boundary().matches(Regex("hermes-[0-9A-F-]{36}")))
    }

    @Test fun unsafeNamesAreRefusedAndAWindowsFolderIsSent() {
        val dir = tmp()
        val src = File(dir, "src.txt").apply { writeText("x") }
        for (bad in listOf("a\"b.txt", "a\\b.txt", "a\rb.txt", "a\nb.txt")) {
            try { MultipartBody.build(src, "/r/a", bad, "b", dir); fail(bad) } catch (e: MultipartBody.Failure) {
                assertEquals(MultipartBody.Failure.Reason.UNSAFE_NAME, e.reason)
            }
        }
        val win = "C:\\Users\\wren/.dispatch-attachments/F/a.txt"
        val built = MultipartBody.build(src, win, "a.txt", "b", dir)
        assertTrue(built.file.readText().contains("name=\"path\"\r\n\r\n$win\r\n"))
        try { MultipartBody.build(src, "/r/a\n", "a.txt", "b", dir); fail() } catch (e: MultipartBody.Failure) {
            assertEquals(MultipartBody.Failure.Reason.UNSAFE_NAME, e.reason)
        }
    }

    @Test fun tooLargeStopsAndLeavesNoBody() {
        val dir = tmp()
        val src = File(dir, "big.bin").apply { writeBytes(ByteArray(200_000)) }
        val out = File(dir, "out")
        try { MultipartBody.build(src, "/r/big.bin", "big.bin", "b", out, limit = 100_000); fail() } catch (e: MultipartBody.Failure) {
            assertEquals(MultipartBody.Failure.Reason.TOO_LARGE, e.reason)
        }
        assertTrue(out.listFiles().isNullOrEmpty())
    }

    // ---- Names, kinds, words ----------------------------------------------------------------------------------

    @Test fun safeNamesMatchTheWebs() {
        assertEquals("x", SafeName.of("../x"))
        assertEquals("ab.pdf", SafeName.of("a\"b.pdf"))
        assertEquals("control", SafeName.of("con:trol"))
        assertEquals("attachment", SafeName.of("."))
        assertEquals("attachment", SafeName.of(""))
        val safe = SafeName.of("😀".repeat(100) + ".pdf")
        assertTrue(safe.toByteArray().size <= 180)
        assertTrue(safe.endsWith(".pdf"))
        assertTrue(safe.dropLast(4).codePoints().allMatch { it == "😀".codePointAt(0) })
        assertEquals("photo", SafeName.stem(""))
        assertEquals("scan", SafeName.stem("scan.heic"))
    }

    @Test fun kindsAndDetails() {
        assertEquals(MediaKinds.Kind.IMAGE, MediaKinds.kind("/a/b/Photo.JPG"))
        assertEquals(MediaKinds.Kind.OTHER, MediaKinds.kind("logo.svg")) // svg is a file, not a picture
        assertEquals(MediaKinds.Kind.PDF, MediaKinds.kind("report.pdf"))
        assertEquals("PDF · 2.4 MB", MediaKinds.detail("report.pdf", 2_400_000))
        assertEquals("PDF", MediaKinds.detail("report.pdf", null))
        assertEquals("JPEG · 812 KB", MediaKinds.detail("photo.jpg", 812_345))
        assertEquals("Photo", MediaKinds.name("/", true))
        assertEquals("a.png", MediaKinds.name("C:\\x\\a.png", true))
    }

    // ---- Prompt text and attach answers (spec §3.4–3.7) ------------------------------------------------------

    @Test fun promptTextTable() {
        val s = AttachmentSender
        assertEquals("hello", s.promptText("hello", emptyList(), true))
        assertEquals("What do you see in this image?", s.promptText("", emptyList(), true))
        assertEquals("What do you see in this image?", s.promptText("  \n ", emptyList(), true))
        assertEquals("@file:/Users/ivy/.hermes/attachments/report.pdf\n\nsummarise",
            s.promptText("summarise", listOf("@file:/Users/ivy/.hermes/attachments/report.pdf"), false))
        assertEquals("@file:/a/report.pdf\n@file:`/a/My Notes.md`", s.promptText("", listOf("@file:/a/report.pdf", "@file:`/a/My Notes.md`"), false))
        assertEquals("@file:/a/report.pdf\n\nlook", s.promptText("look", listOf("@file:/a/report.pdf"), true))
        assertEquals("", s.promptText("", emptyList(), false))
    }

    @Test fun attachParamsAreExact() {
        assertEquals(setOf("session_id", "path", "profile"), AttachmentSender.imageAttachParams("rt", "/p.jpg", "default").keys)
        assertEquals(setOf("session_id", "path", "name", "profile"), AttachmentSender.fileAttachParams("rt", "/p.pdf", "p.pdf", "default").keys)
        assertEquals(setOf("session_id", "path", "profile"), AttachmentSender.imageDetachParams("rt", "/p.jpg", "default").keys)
    }

    @Test fun attachAnswers() {
        fun j(s: String) = HermesJson.parseToJsonElement(s)
        val img = AttachmentSender.parseImageAttach(j("""{"attached":true,"path":"/u/p.jpg","width":3024,"height":4032}"""), "/x")!!
        assertEquals("/u/p.jpg", img.storedPath); assertEquals(3024, img.width)
        assertNull(AttachmentSender.parseImageAttach(j("{}"), "/x")) // stock fixtures answer {}: a refusal
        assertEquals("Your gateway didn’t accept “p.jpg”.", AttachmentSender.refusal(j("{}"), "p.jpg"))
        assertEquals("nope", AttachmentSender.refusal(j("""{"attached":false,"message":"nope"}"""), "p.jpg"))
        val file = AttachmentSender.parseFileAttach(j("""{"attached":true,"path":"/h/a/report.pdf","ref_text":"@file:/h/a/report.pdf","uploaded":true}"""), "/s/report.pdf")!!
        assertEquals("@file:/h/a/report.pdf", file.refText); assertTrue(file.uploaded); assertEquals("/h/a/report.pdf", file.storedPath)
        assertNull(AttachmentSender.parseFileAttach(j("""{"attached":true}"""), "/s"))
        assertNull(AttachmentSender.parseFileAttach(j("""{"attached":false,"ref_text":"@file:/a"}"""), "/s"))
        assertTrue(AttachmentSender.isStale(4001, "session not found"))
        assertTrue(AttachmentSender.isStale(4007, "session is no longer live"))
        assertFalse(AttachmentSender.isStale(4016, "image not found"))
        assertEquals("/a/My Notes.md", AttachmentSender.refPath("@file:`/a/My Notes.md`"))
        assertNull(AttachmentSender.refPath("@image:/a.jpg"))
    }

    @Test fun bubbleAndQueueWords() {
        fun d(kind: AttachmentKind, name: String) = DraftAttachment(name, kind, name, null)
        val photo = d(AttachmentKind.IMAGE, "photo.jpg")
        val pdf = d(AttachmentKind.FILE, "report.pdf")
        assertEquals(AttachmentSender.DEFAULT_QUESTION, AttachmentSender.bubbleText(" ", listOf(photo)))
        assertEquals("", AttachmentSender.bubbleText("", listOf(pdf)))
        assertEquals("Photo", AttachmentSender.queueLabel("", listOf(photo)))
        assertEquals("2 Photos", AttachmentSender.queueLabel("", listOf(photo, photo.copy(id = "2"))))
        assertEquals("report.pdf", AttachmentSender.queueLabel("", listOf(pdf)))
        assertEquals("2 Attachments", AttachmentSender.queueLabel("", listOf(photo, pdf)))
        assertEquals("hi", AttachmentSender.queueLabel("hi", listOf(photo)))
    }

    @Test fun stagedCopyReleasedTable() {
        val folder = "/home/.dispatch-attachments/F"
        assertTrue(AttachmentStager.stagedCopyReleased(true, "/home/.hermes/attachments/a.pdf", folder))
        assertFalse(AttachmentStager.stagedCopyReleased(true, "$folder/a.pdf", folder))
        assertFalse(AttachmentStager.stagedCopyReleased(true, folder, folder))
        assertFalse(AttachmentStager.stagedCopyReleased(false, "/elsewhere/a.pdf", folder))
        assertFalse(AttachmentStager.stagedCopyReleased(null, "/elsewhere/a.pdf", folder))
        assertFalse(AttachmentStager.stagedCopyReleased(true, "", folder))
        assertFalse(AttachmentStager.stagedCopyReleased(true, "C:\\h\\.dispatch-attachments\\F\\a.pdf", "C:\\h/.dispatch-attachments/F"))
    }

    // ---- History (spec §7.1) -----------------------------------------------------------------------------------

    @Test fun refsBecomeAttachments() {
        val a = AttachmentHydration.fromRefs(listOf("@image:`/u/My Photo.jpg`", "@file:/h/report.pdf", "@folder:\"/h/notes\""))
        assertEquals(listOf(MessageAttachment.Kind.FILE, MessageAttachment.Kind.FOLDER, MessageAttachment.Kind.IMAGE), a.map { it.kind })
        assertEquals("/u/My Photo.jpg", a[2].gatewayPath)
        assertEquals("My Photo.jpg", a[2].name)
        assertEquals("/h/notes", a[1].gatewayPath)
    }

    @Test fun historyLiftsEveryUserForm() {
        val rows = HermesJson.parseToJsonElement("""[
          {"id":1,"role":"user","content":"@file:/h/a/report.pdf\n\nlook\n@image:/u/.dispatch-attachments/F/photo.jpg"},
          {"id":2,"role":"user","content":"[Image attached at: /u/old.png]\n[image]"},
          {"id":3,"role":"user","content":"see this\nMEDIA:\"/u/out/chart one.png\"\nMEDIA:/u/out/memo.m4a\nMEDIA:/u/out/data.csv"}
        ]""").let { it as kotlinx.serialization.json.JsonArray }.map { it.jsonObject }
        val out = HistoryFold.fold(rows)
        assertEquals("look", out[0].text)
        assertEquals(listOf("/h/a/report.pdf", "/u/.dispatch-attachments/F/photo.jpg"), AttachmentHydration.of(out[0]).map { it.gatewayPath })
        assertEquals("", out[1].text)
        assertEquals(listOf("/u/old.png"), AttachmentHydration.of(out[1]).map { it.gatewayPath })
        assertEquals("see this\nMEDIA:/u/out/memo.m4a", out[2].text) // audio stays for the voice stream
        assertEquals(listOf("/u/out/data.csv", "/u/out/chart one.png"), AttachmentHydration.of(out[2]).map { it.gatewayPath })
    }

    @Test fun displayKeyMatchesLocalInflightAndStored() {
        val local = "look"
        val inflight = "@file:/h/a/report.pdf\n\nlook"
        val stored = "@file:/h/a/report.pdf\n\nlook\n@image:/u/p.jpg"
        assertEquals(AttachmentHydration.displayKey(local), AttachmentHydration.displayKey(inflight))
        assertEquals(AttachmentHydration.displayKey(local), AttachmentHydration.displayKey(stored))
    }

    @Test fun theDefaultQuestionIsHiddenOnlyWithAPhoto() {
        val q = ChatMessage("m", ChatMessage.Role.USER, listOf(Part.Text(AttachmentSender.DEFAULT_QUESTION)))
        assertFalse(AttachmentHydration.hidesText(q))
        assertTrue(AttachmentHydration.hidesText(q.copy(attachmentRefs = listOf("@image:/u/p.jpg"))))
    }

    // ---- Replies (spec §7.5) -------------------------------------------------------------------------------------

    @Test fun mediaOnlyParagraphs() {
        val enc = java.net.URLEncoder.encode("/u/out/chart one.png", "UTF-8")
        val refs = MediaRefs.onlyMedia("[Image: chart one.png](#media:$enc)\n![plot](/u/out/plot.png) [File: r.pdf](/u/r.pdf)")!!
        assertEquals(listOf("/u/out/chart one.png", "/u/out/plot.png", "/u/r.pdf"), refs.map { it.gatewayPath })
        assertEquals(listOf(MessageAttachment.Kind.IMAGE, MessageAttachment.Kind.IMAGE, MessageAttachment.Kind.FILE), refs.map { it.kind })
        assertNull(MediaRefs.onlyMedia("Here it is: [Image: a.png](#media:%2Fa.png)")) // words: stays a sentence
        assertNull(MediaRefs.onlyMedia("![remote](https://images.example.com/a.png)")) // https stays a link
        assertNull(MediaRefs.onlyMedia("plain words"))
        assertNull(MediaRefs.gatewayPath("//evil.example.com/a.png"))
        assertEquals("C:\\out\\a.png", MediaRefs.gatewayPath("C:\\out\\a.png"))
    }

    // ---- Layout and loading -------------------------------------------------------------------------------------

    @Test fun singlePhotoRules() {
        assertEquals(260f to 173f, MediaLayout.single(320f, 1200, 800))
        assertEquals(150f to 320f, MediaLayout.single(320f, 1000, 3000)) // tall: ≥ 150 wide
        assertEquals(260f to 100f, MediaLayout.single(320f, 3000, 400)) // wide: ≥ 100 tall
        assertEquals(260f to 195f, MediaLayout.single(320f, null, null))
        assertEquals(200f to 195f, MediaLayout.single(200f, null, null))
        assertEquals(156f, MediaLayout.tileSide(320f))
        assertEquals(4, MediaLayout.shownTiles(7)); assertEquals(3, MediaLayout.extra(7))
    }

    @Test fun downloadsNameTheSessionOnlyForRelativePaths() {
        assertEquals(listOf("path" to "/u/a.png", "profile" to "default"), MediaLoader.downloadQuery("/u/a.png", "default", "s1"))
        assertEquals(listOf("path" to "out/a.png", "profile" to "default", "session_id" to "s1"), MediaLoader.downloadQuery("out/a.png", "default", "s1"))
        assertFalse(MediaLoader.isRelative("~/a.png"))
        assertFalse(MediaLoader.isRelative("C:\\a.png"))
        assertFalse(MediaLoader.isRelative("file:///a.png"))
    }

    @Test fun decodeSizing() {
        assertEquals(256, ImageDecode.bucket(100))
        assertEquals(1024, ImageDecode.bucket(700))
        assertEquals(2048, ImageDecode.bucket(5000))
        assertEquals(1, ImageDecode.sampleSize(3000, 2000, 3072))
        assertEquals(2, ImageDecode.sampleSize(8000, 6000, 3072))
        assertEquals(2, ImageDecode.sampleSize(4032, 3024, 1024))
        assertEquals(4, ImageDecode.sampleSize(4096, 3072, 1024))
    }
}
