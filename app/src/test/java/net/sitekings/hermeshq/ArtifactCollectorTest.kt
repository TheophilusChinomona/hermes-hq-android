package net.sitekings.hermeshq

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.pages.artifacts.ArtifactCollector
import net.sitekings.hermeshq.pages.artifacts.ArtifactKind
import net.sitekings.hermeshq.pages.artifacts.ArtifactRecord
import net.sitekings.hermeshq.pages.artifacts.ArtifactSessionRow
import net.sitekings.hermeshq.pages.artifacts.ArtifactWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** The Artifacts collector, cases ported from upstream `Tests/Pages/ArtifactCollectorTests.swift`. */
class ArtifactCollectorTest {
    private fun session(id: String = "session-1", cwd: String? = null, cwdPresent: Boolean = false) =
        ArtifactSessionRow(id, null, "Session", null, 1, 1000.0, 1000.0, cwd, cwdPresent)

    private fun assistant(text: String, ts: Double? = 2000.0) = buildJsonObject {
        put("role", "assistant"); put("content", text); ts?.let { put("timestamp", it) }
    }

    private fun tool(name: String, content: JsonElement, ts: Double = 1_781_774_001.0) = JsonObject(mapOf(
        "role" to JsonPrimitive("tool"), "tool_name" to JsonPrimitive(name), "content" to content, "timestamp" to JsonPrimitive(ts),
    ))

    private fun tool(name: String, text: String) = tool(name, JsonPrimitive(text))
    private fun json(raw: String): JsonElement = JsonPrimitive(HermesJson.parseToJsonElement(raw).toString())

    private fun values(vararg messages: JsonObject, s: ArtifactSessionRow = session()) =
        ArtifactCollector.collect(s, messages.toList()).map { it.value }

    @Test fun generatedDownloadsKeepTheSameGatewayPath() {
        assertEquals(
            listOf("/mnt/data/plot A.png", "/mnt/data/notes.pdf"),
            values(
                assistant("[Get the image](sandbox:/mnt/data/plot%20A.png)"),
                assistant("![Same output](sandbox:/mnt/data/plot%20A.png)"),
                assistant("[Download](sandbox:///mnt/data/notes.pdf)"),
                assistant("[Invalid](sandbox://host/result.png)"),
            ),
        )
    }

    @Test fun indexesPlainLinksAndStripsCodeDelimiters() {
        val a = ArtifactCollector.collect(session(), listOf(assistant("Reference: https://example.com/docs/getting-started")))
        assertEquals(1, a.size)
        assertEquals(ArtifactKind.LINK, a[0].kind)
        assertEquals("Getting Started", a[0].label)
        assertEquals(listOf("https://voice.example.com"), values(assistant("Preview URL: `https://voice.example.com`")))
        assertEquals(listOf("https://voice.example.com"), values(assistant("Deployed at `https://voice.example.com`, take a look.")))
    }

    @Test fun doesNotIndexPassiveLinksAndPathsObservedInToolOutput() {
        val found = values(
            tool("web_search", json("""{"results":[{"cache_path":"/home/example/.cache/node.v24.18.1/bin","source_url":"https://example.com/changelog/latest"}]}""")),
            tool("discord_read_messages", json("""{"attachments":[{"url":"https://cdn.example.com/passive/photo.png"}],"image":"https://cdn.example.com/passive/thumbnail.png"}""")),
            tool("browser_snapshot", "External documentation example: MEDIA:/tmp/passive-example.png"),
            s = session("session-2"),
        )
        assertTrue(found.toString(), found.isEmpty())
    }

    @Test fun indexesFilesFromTerminalOutput() {
        val found = values(tool("terminal", json("""{"output":"wrote: /home/example/project/figure_variance.png and /home/example/project/report.pdf","exit_code":0}""")))
        assertFalse(found.contains("/home/example/project/figure_variance.png"))
        assertTrue(found.contains("/home/example/project/report.pdf"))
        assertTrue(values(tool("terminal", json("""{"output":"done\nMEDIA:/tmp/plot.png","exit_code":0}"""))).isEmpty())
        assertTrue(values(tool("web_search", json("""{"output":"see /tmp/generated/figure.png for details","query":"x"}"""))).isEmpty())
        assertTrue(values(tool("terminal", json("""{"path":"/tmp/generated/results.csv","exit_code":0}"""))).contains("/tmp/generated/results.csv"))
    }

    @Test fun keepsExplicitGeneratedArtifactsFromToolOutput() {
        val found = values(
            tool("image_generate", json("""{"image":"https://cdn.example.com/generated/cat.png","success":true}"""), 1_781_774_001.0),
            tool("document_export", json("""{"output_path":"/tmp/generated/report.pdf","success":true}"""), 1_781_774_002.0),
            tool("write_file", json("""{"files_modified":["/tmp/generated/notes.md"],"success":true}"""), 1_781_774_003.0),
            tool("data_export", json("""{"artifacts":[{"url":"https://cdn.example.com/generated/data.csv"}]}"""), 1_781_774_004.0),
            tool("text_to_speech", json("""{"file_path":"`/tmp/generated/transcript.md`","media_tag":"MEDIA:/tmp/generated/voice.ogg","success":true}"""), 1_781_774_005.0),
            s = session("generated-session"),
        )
        assertEquals(
            setOf("https://cdn.example.com/generated/cat.png", "/tmp/generated/report.pdf", "/tmp/generated/notes.md",
                "https://cdn.example.com/generated/data.csv", "/tmp/generated/voice.ogg", "/tmp/generated/transcript.md"),
            found.toSet(),
        )
    }

    @Test fun keepsNativeBrowserScreenshotsOutUntilSent() {
        val multimodal = HermesJson.parseToJsonElement("""
            {"_multimodal":true,"content":[{"image_url":{"url":"data:image/png;base64,AAAA"},"type":"image_url"}],
             "meta":{"screenshot_path":"/tmp/hermes-browser/native-screenshot.png"},"text_summary":"Screenshot attached"}
        """)
        val found = values(
            tool("browser_vision", multimodal),
            tool("browser_vision", "Image attached. Screenshot path: /tmp/hermes browser/summary screenshot.png"),
        )
        assertTrue(found.toString(), found.isEmpty())
    }

    @Test fun terminalOutputNamesNoWebPicturesOrPages() {
        val html = """<a href="http://www.example.org/"><img src="https://cdn.example.com/storage/photos/dafbfb5948ef.png"></a>""" +
            """ <img src="//cdn.example.com/social/in.png"> ![x](https://example.com/logo.jpg) see https://example.com/about"""
        val output = buildJsonObject { put("output", html + "\nSaved /tmp/out/chart.pdf\nGet https://example.com/dl/tool-1.0.zip"); put("exit_code", 0) }
        assertEquals(setOf("/tmp/out/chart.pdf"), values(tool("terminal", JsonPrimitive(output.toString()))).toSet())
        assertEquals(listOf("https://example.com/made.png"), values(assistant("Here it is: https://example.com/made.png")))
    }

    @Test fun anEmailFooterPrintedByAShellMakesNoArtifacts() {
        val footer = """
            <td><a href="https://www.instagram.com/somebrand/"><img src="https://scontent.cdninstagram.com/v/t51/icon.png"></a></td>
            <td><a href="https://x.com/somebrand">X</a> <a href="https://www.linkedin.com/company/somebrand">in</a></td>
            <a href="https://somebrand.us21.list-manage.com/unsubscribe?u=abc&id=def">Unsubscribe</a>
            <img src="https://u123.ct.sendgrid.net/wf/open?upn=abc" width="1" height="1">
        """.trimIndent()
        val found = values(tool("terminal", JsonPrimitive(buildJsonObject { put("output", footer); put("exit_code", 0) }.toString())), tool("terminal", footer))
        assertTrue(found.toString(), found.isEmpty())
    }

    @Test fun junkLinksAreDroppedFromTheBotsOwnWordsToo() {
        assertTrue(values(assistant("Their profile is https://www.instagram.com/somebrand/ and you can opt out at https://somebrand.com/unsubscribe?id=9.")).isEmpty())
        assertEquals(
            listOf("https://github.com/example/tool/pull/42", "https://developer.apple.com/documentation/swiftui/list"),
            values(assistant("The fix is in https://github.com/example/tool/pull/42 — see https://developer.apple.com/documentation/swiftui/list.")),
        )
    }

    @Test fun theJunkTable() {
        listOf(
            "https://instagram.com", "https://www.tiktok.com/@brand", "https://www.facebook.com/sharer/sharer.php?u=x",
            "https://brand.us1.list-manage.com/track/click?u=1", "https://mailchi.mp/brand/news", "https://ct.sendgrid.net/ls/click?upn=x",
            "https://ci4.googleusercontent.com/proxy/abc=s0", "https://example.com/manage-subscription?id=1", "https://brand.com/e/o/pixel.gif",
            "https://brand.com/img/1x1.gif",
        ).forEach { assertTrue(it, ArtifactCollector.isJunk(it)) }
        listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://x.com/someone/status/1234567890", "https://www.instagram.com/p/Cxyz123/",
            "https://github.com/example/tool", "https://lh3.googleusercontent.com/a/photo.png", "https://example.com/docs/open-source",
            "/tmp/unsubscribe.txt", "https://www.facebook.com/adsmanager/manage/ads?act=1",
        ).forEach { assertFalse(it, ArtifactCollector.isJunk(it)) }
    }

    @Test fun aBotsOwnScreenshotsAndStateStayOutUnlessSent() {
        val shot = "/Users/me/.hermes/profiles/app/cache/images/computer_use_f8a336f4e74048bc.png"
        assertTrue(values(assistant("I looked at $shot.")).isEmpty())
        assertEquals(listOf(shot), values(assistant("Here's the screen:\nMEDIA:$shot")))
        val saved = "/Users/me/.hermes/profiles/mail/state/attachments/gmail_1a13_cz2s/part-5.png"
        assertTrue(values(assistant("Saved the evidence to $saved")).isEmpty())
        assertEquals(listOf("/Users/me/app/state/chart.png"), values(assistant("Chart: /Users/me/app/state/chart.png")))
    }

    @Test fun protocolRelativeAndEscapedAddressesAreNotPaths() {
        assertTrue(values(assistant("Icon: //cdn.weather.example/icons/sunny.png and ![w](//ssl.gstatic.com/w/rain.png)")).isEmpty())
        assertTrue(ArtifactCollector.isSchemelessWebAddress("""\/\/cdn.example.com\/a.png"""))
        assertFalse(ArtifactCollector.isSchemelessWebAddress("""\\server\share\chart.png"""))
        assertEquals(listOf("""\\server\share\chart.png"""), values(assistant("""Saved \\server\share\chart.png""")))
        assertEquals(listOf("/tmp/out/chart.png"), values(assistant("Done: /tmp/out/chart.png //cdn.example.com/icons/sun.png")))
    }

    @Test fun compactionSummariesAndFailedToolsMakeNothing() {
        assertTrue(values(assistant("[CONTEXT SUMMARY]: wrote /tmp/a.png")).isEmpty())
        assertEquals(listOf("/tmp/out/c.png"), values(assistant("After the context compaction I saved /tmp/out/c.png")))
        val failed = """{"success": false, "image": null, "error": "Failed to download /Users/me/ref/wing.png"}"""
        assertTrue(values(tool("image_generate", failed)).isEmpty())
    }

    @Test fun proseRulesAndMediaTags() {
        assertTrue(values(assistant("Runtime discovered at /home/example/.cache/node.v24.18.1/bin")).isEmpty())
        assertEquals(
            listOf("/tmp/generated/report.pdf", "C:\\Temp\\generated-report.pdf"),
            values(assistant("Created: /tmp/generated/report.pdf", 1.0), assistant("Created: C:\\Temp\\generated-report.pdf", 2.0)),
        )
        assertEquals(
            listOf("/tmp/generated/demo.mp4", "/tmp/generated/demo clip.mp4", "/tmp/generated/quoted.mp4"),
            values(
                assistant("Finished rendering. **MEDIA: /tmp/generated/demo.mp4**", 1.0),
                assistant("Second render. MEDIA: \"/tmp/generated/demo clip.mp4\"", 2.0),
                assistant("Third render. \"MEDIA:/tmp/generated/quoted.mp4\"", 3.0),
            ),
        )
        assertEquals(listOf("/srv/site/page.html"), values(assistant("::preview{file=\"/srv/site/page.html\"}")))
    }

    @Test fun cutOffAndElidedUrlsAreDropped() {
        assertTrue(ArtifactCollector.urlCutOff("https://example.co…"))
        assertTrue(ArtifactCollector.urlCutOff("https://example.com/a/...", ""))
        assertTrue(ArtifactCollector.urlCutOff("https://example.zz/page"))
        assertFalse(ArtifactCollector.urlCutOff("https://github.com/example/tool/compare/v1...v2"))
        assertFalse(ArtifactCollector.urlCutOff("https://example.io/docs"))
    }

    @Test fun relativePathsDropWhenTheSessionHasNoFolder() {
        assertEquals(listOf("./out/report.pdf"), values(assistant("Wrote ./out/report.pdf")))
        assertTrue(values(assistant("Wrote ./out/report.pdf"), s = session(cwd = "", cwdPresent = true)).isEmpty())
    }

    @Test fun repeatsCountOnTheKeptRowAndAcrossChats() {
        val a = ArtifactCollector.collect(session("s1"), listOf(assistant("See /tmp/out/report.pdf"), assistant("Again /tmp/out/report.pdf")))
        assertEquals(2, a.single().repeats)
        assertEquals("×2", a.single().repeatBadge)
        val b = ArtifactCollector.collect(session("s2"), listOf(assistant("See /tmp/out/report.pdf", 3000.0)))
        val merged = ArtifactCollector.unique(a + b + a)
        assertEquals(1, merged.size)
        assertEquals("s2", merged.single().sessionId)
        assertEquals(3, merged.single().repeats)
    }

    @Test fun kindsLabelsAndHrefs() {
        assertEquals(ArtifactKind.IMAGE, ArtifactCollector.kind("/tmp/a.PNG"))
        assertEquals(ArtifactKind.FILE, ArtifactCollector.kind("/tmp/a.pdf"))
        assertEquals(ArtifactKind.LINK, ArtifactCollector.kind("https://example.com/x"))
        assertEquals("CHANGELOG.md", ArtifactCollector.label("https://example.com/repo/CHANGELOG.md", ArtifactKind.LINK))
        assertEquals("report.pdf", ArtifactCollector.label("/tmp/out/report.pdf", ArtifactKind.FILE))
        assertEquals("file:///tmp/a%23b.pdf", ArtifactCollector.href("/tmp/a#b.pdf"))
        assertEquals("default\u001Fs1", ArtifactRecord.sessionKey(" ", "s1"))
    }

    @Test fun readsSessionRowsAndPages() {
        val row = ArtifactSessionRow.from(HermesJson.parseToJsonElement(
            """{"id":"s1","title":"  ","preview":"Plan the launch","message_count":12,"last_active":1791625598,"cwd":""}""",
        ).jsonObject, "wren")!!
        assertEquals("wren", row.profile)
        assertEquals("Plan the launch", row.displayTitle)
        assertTrue(row.lacksCwd)
        assertEquals("12|1791625598|  ", row.stamp)
        val page = HermesJson.parseToJsonElement("""{"messages":[{"role":"assistant","content":"a"}],"pagination":{"limit":1,"offset":0}}""")
        assertEquals(1, ArtifactCollector.nextOffset(page, 0))
        assertEquals(null, ArtifactCollector.nextOffset(buildJsonObject { put("messages", buildJsonArray { }) }, 0))
    }

    @Test fun dayHeadersAndSubtitles() {
        val zone = ZoneId.of("America/Chicago")
        val now = LocalDateTime.of(2026, 9, 10, 12, 0).atZone(zone).toInstant()
        fun ms(y: Int, m: Int, d: Int, h: Int = 9) = LocalDateTime.of(y, m, d, h, 20).atZone(zone).toInstant().toEpochMilli().toDouble()
        assertEquals("Today", ArtifactWords.day(ms(2026, 9, 10), now, zone))
        assertEquals("Yesterday", ArtifactWords.day(ms(2026, 9, 9), now, zone))
        assertEquals("Monday", ArtifactWords.day(ms(2026, 9, 7), now, zone))
        assertEquals("August 10", ArtifactWords.day(ms(2026, 8, 10), now, zone))
        assertEquals("September 10, 2025", ArtifactWords.day(ms(2025, 9, 10), now, zone))
        assertEquals("Nightly report · 6:20 PM", ArtifactWords.subtitle("Nightly report · Sep 28 06:01", ms(2026, 9, 9, 18), now, zone))
        assertEquals(
            "No Images in Juno’s Recent Chats" to "Images your bots make or share appear here. Artifacts looks through Juno’s 50 most recent chats.",
            ArtifactWords.empty(ArtifactKind.IMAGE, "Juno", ""),
        )
    }

    @Test fun percentDecodingFailsOnMalformedEscapes() {
        assertEquals("plot A.png", ArtifactCollector.percentDecode("plot%20A.png"))
        assertEquals(null, ArtifactCollector.percentDecode("bad%2"))
        assertEquals(null, ArtifactCollector.percentDecode("bad%zz"))
        assertEquals("café", ArtifactCollector.percentDecode("caf%C3%A9"))
    }
}
