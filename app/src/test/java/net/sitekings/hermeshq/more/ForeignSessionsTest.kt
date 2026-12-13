package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.RpcException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors from upstream `Tests/Pages/More/ForeignSessionsTests.swift`. */
class ForeignSessionsTest {
    private fun obj(vararg pairs: Pair<String, Any>) = JsonObject(pairs.associate { (k, v) ->
        k to when (v) { is Int -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) }
    })

    private fun row(id: String, title: String = "T", source: String = "claude", cwd: String? = "/home/hermes/projects/site",
                    turns: Int = 12, excerpt: String = "", mtime: Double? = null) =
        ForeignSession(id, source, Foreign.sourceName(source), title, cwd, mtime, turns, excerpt)

    @Test fun listParamsSendOnlyTheAllowedKeys() {
        assertEquals(obj("limit" to 50), Foreign.listParams(null, null, 0))
        assertEquals(obj("limit" to 50), Foreign.listParams("default", null, 0))
        assertEquals(obj("limit" to 50), Foreign.listParams("", "", 0))
        assertEquals(obj("profile" to "inbox", "source" to "codex", "offset" to 50, "limit" to 50), Foreign.listParams("inbox", "codex", 50))
        assertEquals(obj("source" to "claude", "limit" to 50), Foreign.listParams(null, "claude", 0))
        assertEquals(listOf("limit", "offset"), Foreign.listParams(null, "all", 100).keys.sorted())
        val allowed = setOf("profile", "source", "offset", "limit")
        for (profile in listOf(null, "default", "inbox")) for (source in listOf(null, "claude", "codex", "all", "gemini")) for (offset in listOf(0, 50, 1950)) {
            assertTrue(allowed.containsAll(Foreign.listParams(profile, source, offset).keys))
        }
    }

    @Test fun previewAndImportParamsAreTheIdAndTheBot() {
        assertEquals(obj("id" to "fs-0001"), Foreign.idParams(null, "fs-0001"))
        assertEquals(obj("id" to "fs-0001"), Foreign.idParams("default", "fs-0001"))
        assertEquals(obj("id" to "fs-0001", "profile" to "inbox"), Foreign.idParams("inbox", "fs-0001"))
    }

    @Test fun decodersSurviveBadData() {
        // Upstream also lists {"id": 7, "title": 9} (skipped there) and "excerpt": 4 on "ok" (read as "" there): see the port report.
        val page = ForeignPage.from(json("""
            {"sessions": [null, "text", {"source": "claude"}, [], {"id": "  "},
                          {"id": "ok", "source": "codex", "title": null, "cwd": "", "mtime": "1760000000", "turn_count": "12", "label": ""},
                          {"id": "neg", "turn_count": -3, "mtime": "soon"}],
             "next_offset": "50", "host": "", "unreadable": "3"}
        """))
        assertEquals(listOf("ok", "neg"), page.sessions.map { it.id })
        val ok = page.sessions[0]
        assertEquals("Codex", ok.label); assertNull(ok.cwd); assertEquals(12, ok.turnCount)
        assertEquals(1_760_000_000.0, ok.mtime!!, 0.0)
        assertEquals(0, page.sessions[1].turnCount); assertNull(page.sessions[1].mtime)
        assertEquals(50, page.nextOffset); assertNull(page.host); assertEquals(3, page.unreadable)
        assertTrue(ForeignPage.from(json("{}")).sessions.isEmpty()); assertNull(ForeignPage.from(json("{}")).nextOffset)
        assertEquals(ForeignPage.from(json("{}")), ForeignPage.from(json("""{"sessions": {"a": 1}, "next_offset": 0, "unreadable": -2}""")))
        assertTrue(ForeignPage.from(json("[1, 2, 3]")).sessions.isEmpty())

        val preview = ForeignPreview.from(json("""
            {"messages": [{"role": "user", "content": "hi"}, {"content": "no role"}, {"role": "assistant"}, 5, null, {"role": "assistant", "content": ""}],
             "total": "90", "truncated": true, "already_imported": "", "cwd": null}
        """))
        assertEquals(listOf("user" to "hi", "assistant" to "no role"), preview.messages)
        assertEquals(90, preview.total); assertTrue(preview.truncated); assertNull(preview.alreadyImported)
        assertEquals("s-9", ForeignPreview.from(json("""{"already_imported": "s-9"}""")).alreadyImported)
        assertTrue(ForeignPreview.from(json("{}")).messages.isEmpty())
        assertThrows(Exception::class.java) { ForeignPreview.from(json("\"nope\"")) }
        assertThrows(Exception::class.java) { ForeignPreview.from(json("[1]")) }
        assertThrows(Exception::class.java) { Foreign.importResult(json("{}")) }
        assertThrows(Exception::class.java) { Foreign.importResult(json("""{"session_id": ""}""")) }
        assertThrows(Exception::class.java) { Foreign.importResult(json("null")) }
        assertEquals("s" to false, Foreign.importResult(json("""{"session_id": "s", "already_imported": "yes"}""")))
    }

    @Test fun pagesMergeWithoutDuplicates() {
        val first = (0 until 50).map { row("fs-$it") }
        val second = (49 until 100).map { row("fs-$it", title = "newer") } + row("fs-99", title = "again")
        val merged = Foreign.merge(first, second)
        assertEquals(100, merged.size)
        assertEquals(100, merged.map { it.id }.toSet().size)
        assertEquals((0 until 100).map { "fs-$it" }, merged.map { it.id })
        assertEquals("newer", merged[49].title); assertEquals("again", merged[99].title)
        assertTrue(Foreign.merge(emptyList(), emptyList()).isEmpty())
        assertEquals(listOf("a", "b", "c"), Foreign.merge(listOf(row("a"), row("a"), row("b")), listOf(row("b"), row("c"))).map { it.id })
        var all = emptyList<ForeignSession>()
        for (page in 0 until 40) all = Foreign.merge(all, (maxOf(0, page * 50 - 1) until (page + 1) * 50).map { row("r$it") })
        assertEquals(2000, all.size); assertEquals("r1999", all.last().id)
    }

    @Test fun rowTextNamesTheFolderTheCountAndTheAge() {
        val now = 1_760_000_000.0
        val session = row("a", title = "  Fix the\nflaky   login test ", turns = 12, excerpt = " Let’s look\n\n at it.  ", mtime = now - 7200)
        assertEquals("Fix the flaky login test", Foreign.title(session))
        assertEquals("site · 12 messages · 2 hours ago", Foreign.detail(session, showLabel = false, now = now))
        assertEquals("Let’s look at it.", Foreign.excerpt(session))
        assertEquals("1 message", Foreign.detail(row("b", cwd = null, turns = 1), false, now))
        assertEquals("0 messages · just now", Foreign.detail(row("c", cwd = "/", turns = 0, mtime = now - 5), false, now))
        assertEquals("site · 2 messages · just now", Foreign.detail(row("d", turns = 2, mtime = now + 900), false, now))
        assertEquals("Codex Conversation", Foreign.title(row("e", title = " \n ", source = "codex")))
        assertEquals("Untitled Conversation", Foreign.title(ForeignSession("f", "", "", "", null, null, 0, "")))
        assertNull(Foreign.excerpt(row("g")))
        assertEquals(400, Foreign.excerpt(row("h", excerpt = "x".repeat(5000)))?.length)
        assertEquals("Claude Code", Foreign.sourceName("claude")); assertEquals("Codex", Foreign.sourceName("codex"))
        assertEquals(listOf("All", "Claude Code", "Codex"), Foreign.Source.entries.map { it.title })
        assertEquals(listOf(null, "claude", "codex"), Foreign.Source.entries.map { it.wire })
    }

    @Test fun searchLooksAtTitleFolderAndExcerpt() {
        val rows = listOf(row("a", title = "Pricing page", cwd = "/w/site"), row("b", title = "Other", cwd = "/w/Billing"),
            row("c", title = "Third", cwd = null, excerpt = "about PRICING tiers"))
        assertEquals(listOf("a", "c"), Foreign.filter(rows, "pricing").map { it.id })
        assertEquals(listOf("b"), Foreign.filter(rows, " billing ").map { it.id })
        assertEquals(3, Foreign.filter(rows, "   ").size)
        assertTrue(Foreign.filter(rows, "nothing").isEmpty())
    }

    @Test fun scanHelpComesFromTheErrorItself() {
        val base = "Check your connection to Hermes, then try again. An older Hermes may need an update."
        val signIn = "Your sign-in to Hermes has expired or was rejected. Sign in again, then try again."
        val slow = "Reading the Claude Code and Codex logs on the computer running Hermes took too long. Try again in a moment."
        val unreachable = "HQ can’t reach the computer running Hermes. Check the connection, then try again."
        fun help(message: String) = Foreign.scanHelp(Exception(message))
        assertEquals(signIn, help("HTTP 401"))
        assertEquals(signIn, help("Authentication expired"))
        assertEquals("This Hermes doesn’t offer importing sessions yet. Update Hermes on the computer running Hermes to use it.", help("404 Not Found"))
        assertEquals(slow, help("request timed out"))
        assertEquals(slow, help("504"))
        assertEquals(unreachable, help("Load failed"))
        assertEquals(unreachable, help("The network connection was lost."))
        assertEquals("$base (disk is full)", help("disk  is\nfull"))
        assertEquals(base, help("x".repeat(200)))
        assertEquals(base, help(""))
        assertEquals(signIn, Foreign.scanHelp(GatewayError("http-403", "Gateway HTTP 403", 403, null)))
        assertEquals(MoreWire.olderHermes, Foreign.scanHelp(RpcException(-32601, "Method not found: session.foreign.list")))
        assertEquals("$base (the scan broke)", Foreign.scanHelp(RpcException(-32000, "the scan broke")))
    }

    @Test fun hostAndPreviewWords() {
        assertEquals("Demo’s Mac mini", Foreign.friendlyHost("Demos-Mac-mini.local"))
        assertEquals("studio", Foreign.friendlyHost("studio.example.com"))
        assertEquals("192.168.1.20", Foreign.friendlyHost("192.168.1.20"))
        assertEquals("build box", Foreign.friendlyHost("build-box"))
        assertEquals("", Foreign.friendlyHost(null))
        assertEquals("Reading from Demo’s Mac mini", Foreign.readingFrom("Demos-Mac-mini.local"))
        assertEquals("Reading from the computer running Hermes", Foreign.readingFrom(" "))
        assertEquals("Done.\nUsed read_file (2×) and terminal\nNext.",
            Foreign.previewText("Done.\n[ran tool: read_file]\n[ran tool: read_file]\n\n[ran tool: terminal]\nNext."))
        assertEquals("plain [ran tool: x] inline", Foreign.previewText("plain [ran tool: x] inline"))
        assertFalse(Foreign.previewText("x").contains("Used"))
    }
}
