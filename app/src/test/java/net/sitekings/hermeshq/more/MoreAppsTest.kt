package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.ui.more.controlOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Terminal wire and screen, Tiles, Marketplace and Composio rules (upstream vectors where upstream has them). */
class MoreAppsTest {
    // MARK: Terminal

    @Test fun terminalSocketAddressAndFrames() {
        val id = TerminalWire.newSession()
        assertTrue(TerminalWire.isSession(id))
        assertFalse(TerminalWire.isSession("XYZ"))
        assertFalse(TerminalWire.isSession(null))
        assertEquals(listOf("session" to id, "cols" to "80", "rows" to "24"), TerminalWire.query(id, 80, 24, null))
        assertEquals("since" to "1200", TerminalWire.query(id, 80, 24, 1200).last())
        assertEquals("2", TerminalWire.query(id, 1, 1, 0)[1].second)
        assertEquals("wss://gw.example/api/x?a=1", TerminalWire.socketUrl("https://gw.example/api/x?a=1"))
        assertEquals("ws://127.0.0.1:9786/x", TerminalWire.socketUrl("http://127.0.0.1:9786/x"))
        assertEquals(TerminalWire.Frame.Ready(42, "zsh", true), TerminalWire.parse("""{"type":"ready","session":"s","offset":42,"shell":"zsh","resumed":true}"""))
        assertEquals(TerminalWire.Frame.Exit(3), TerminalWire.parse("""{"type":"exit","code":3}"""))
        assertEquals(TerminalWire.Frame.Ping, TerminalWire.parse("""{"type":"ping"}"""))
        assertEquals(TerminalWire.Frame.Other, TerminalWire.parse("not json"))
        val resize = HermesJson.parseToJsonElement(TerminalWire.resize(100, 30)).jsonObject
        assertEquals("resize", resize.str("type")); assertEquals("100", resize["cols"].toString()); assertEquals("30", resize["rows"].toString())
        assertEquals("end", HermesJson.parseToJsonElement(TerminalWire.end).jsonObject.str("type"))
    }

    @Test fun terminalClosesAndBackoff() {
        assertEquals(TerminalWire.Ending.ENDED, TerminalWire.ending(1000))
        assertEquals(TerminalWire.Ending.REPLACED, TerminalWire.ending(4409))
        assertEquals(TerminalWire.Ending.OFF, TerminalWire.ending(4403))
        assertEquals(TerminalWire.Ending.UNSUPPORTED, TerminalWire.ending(4501))
        assertEquals(TerminalWire.Ending.FULL, TerminalWire.ending(4429))
        assertEquals(TerminalWire.Ending.REFUSED, TerminalWire.ending(4400))
        assertEquals(TerminalWire.Ending.REFUSED, TerminalWire.ending(4500))
        assertEquals(TerminalWire.Ending.BLOCKED, TerminalWire.ending(null, 404))
        assertEquals(TerminalWire.Ending.RETRY, TerminalWire.ending(1006))
        assertEquals(TerminalWire.Ending.RETRY, TerminalWire.ending(null, 502))
        assertEquals("socket ended: close 4409 → replaced", TerminalWire.logLine(4409, null))
        assertEquals("socket ended: HTTP 404 → blocked", TerminalWire.logLine(null, 404))
        assertEquals(listOf(500L, 1000L, 2000L, 4000L, 8000L, 8000L), (0..5).map(TerminalWire::backoffMs))
        assertEquals("You ended this shell.", TerminalWire.words(TerminalWire.Ending.ENDED, 0, true).body)
        assertEquals("The shell exited with code 2.", TerminalWire.words(TerminalWire.Ending.ENDED, 2, false).body)
        fun status(s: String) = HermesJson.parseToJsonElement(s) as JsonObject
        assertEquals(TerminalWire.Support.UPDATE_ADDON, TerminalWire.support(status("""{"ok":true}""")))
        assertEquals(TerminalWire.Support.UPDATE_ADDON, TerminalWire.support(null))
        assertEquals(TerminalWire.Support.READY, TerminalWire.support(status("""{"terminal":true,"terminalOff":false}""")))
        assertEquals(TerminalWire.Support.OFF, TerminalWire.support(status("""{"terminal":true,"terminalOff":true}""")))
        assertEquals(TerminalWire.Support.UNSUPPORTED, TerminalWire.support(status("""{"terminal":false}""")))
        assertEquals("\u0003", controlOf('c'))
        assertEquals("\u0004", controlOf('D'))
        assertEquals("\u001B", controlOf('['))
        assertEquals("7", controlOf('7'))
    }

    @Test fun terminalScreenFollowsTheShell() {
        val t = TerminalBuffer(10, 3)
        t.write("abc\r\nde")
        assertEquals(listOf("abc", "de", ""), t.visibleLines())
        t.write("\b\bXY")
        assertEquals("XY", t.visibleLines()[1])
        t.write("\u001B[2K\rprompt$ ")
        assertEquals("prompt$", t.visibleLines()[1])
        assertEquals(8, t.cursorCol)
        // Colours, titles and modes are read and dropped.
        t.write("\u001B[1;32mok\u001B[0m\u001B]0;title\u0007\u001B[?2004h")
        assertEquals("prompt$ ok", t.visibleLines()[1])
        // Wrapping and scrolling into scrollback.
        t.write("\r\n0123456789AB\r\nlast")
        assertEquals(listOf("abc", "prompt$ ok"), t.scrollback.toList())
        assertEquals(listOf("0123456789", "AB", "last"), t.visibleLines())
        t.write("\u001B[H\u001B[2J")
        assertEquals(listOf("", "", ""), t.visibleLines())
        assertEquals(0, t.cursorRow)
        // A UTF-8 character split across frames.
        val bytes = "é".toByteArray()
        t.write(byteArrayOf(bytes[0])); t.write(byteArrayOf(bytes[1]))
        assertEquals("é", t.visibleLines()[0])
        t.resize(20, 2)
        assertEquals(20, t.cols)
        assertTrue(t.allText().contains("prompt$ ok"))
    }

    // MARK: Tiles

    @Test fun tileNamesReadAsWords() {
        assertEquals("Revenue Week", Tiles.pretty("revenue-week.html"))
        assertEquals("Weather of the Week", Tiles.pretty("/home/hermes/dashboards/weather_of_the_week.html"))
        assertEquals("Tasks By Stage", Tiles.pretty("tasksByStage.html"))
        assertEquals("Otto q3 Goals", Tiles.pretty("Otto-q3-goals.htm"))
        assertEquals("Tile", Tiles.pretty("tile.html"))
    }

    @Test fun gridPacksLikeWidgets() {
        var placed = Tiles.place(listOf(1 to 1, 1 to 1, 2 to 1, 2 to 2), 2)
        assertEquals(listOf(Tiles.Cell(0, 0, 1, 1), Tiles.Cell(1, 0, 1, 1), Tiles.Cell(0, 1, 2, 1), Tiles.Cell(0, 2, 2, 2)), placed.first)
        assertEquals(4, placed.second)
        placed = Tiles.place(listOf(1 to 1, 2 to 1, 1 to 1), 2)
        assertEquals(Tiles.Cell(0, 1, 2, 1), placed.first[1])
        assertEquals(Tiles.Cell(1, 0, 1, 1), placed.first[2])
        assertEquals(2, placed.second)
        placed = Tiles.place(listOf(2 to 2, 1 to 1, 1 to 1, 1 to 1, 1 to 1, 1 to 1), 4)
        assertEquals(listOf(0, 2, 3, 2, 3, 0), placed.first.map { it.column })
        assertEquals(listOf(0, 0, 0, 1, 1, 2), placed.first.map { it.row })
        placed = Tiles.place(listOf(2 to 1), 1)
        assertEquals(listOf(Tiles.Cell(0, 0, 1, 1)), placed.first)
        assertEquals(0, Tiles.place(emptyList(), 2).second)
        val sizes = Tiles.place(listOf(Tiles.Size.SMALL, Tiles.Size.EXTRA_LARGE).map { it.columns to it.rows }, 2)
        assertEquals(Tiles.Cell(0, 1, 2, 3), sizes.first[1]); assertEquals(4, sizes.second)
        val wide = Tiles.place(listOf(Tiles.Size.BANNER, Tiles.Size.TALL, Tiles.Size.SMALL).map { it.columns to it.rows }, 4)
        assertEquals(listOf(Tiles.Cell(0, 0, 4, 1), Tiles.Cell(0, 1, 1, 2), Tiles.Cell(1, 1, 1, 1)), wide.first)
    }

    private val pinsDoc = HermesJson.parseToJsonElement("""
        {"v":1,"at":1700,"by":"iPhone","extra":"kept","data":{"pins":[
          {"id":"default\u001F/r/rev-week.html","kind":"file","value":"/r/rev-week.html","label":"rev-week.html","profile":"default","sessionId":"s1","sessionTitle":"Rev","pinnedAt":1,"size":"medium","page":"p2"},
          {"id":"x","kind":"link","value":"https://example.com","label":"Example","profile":"","sessionId":"","sessionTitle":"","pinnedAt":2,"title":"Mine"},
          {"id":"y","kind":"image","value":"/r/a.png","label":"a.png","pageTitle":"Chart","page":"gone"},
          {"kind":"file"}, {"id":"z","kind":"video","value":"/v"}
        ],"pages":[{"id":"p2","name":"Work","symbol":"briefcase"}],"future":1}}
    """.trimIndent())

    @Test fun pinsDocumentReadsAndUnpins() {
        val doc = Tiles.decode(pinsDoc)!!
        assertEquals(listOf("default\u001F/r/rev-week.html", "x", "y"), doc.pins.map { it.id })
        assertEquals(listOf("main", "p2"), doc.pages.map { it.id })
        val (rev, link, pic) = doc.pins
        assertEquals("Rev Week", rev.name); assertTrue(rev.isPage); assertEquals(Tiles.Size.MEDIUM, rev.size); assertEquals("p2", Tiles.pageOf(rev, doc.pages))
        assertEquals("Mine", link.name); assertNull(link.gatewayPath); assertEquals("default", link.profile)
        assertEquals("Chart", pic.name); assertEquals(Tiles.Size.SMALL, pic.size); assertEquals("main", Tiles.pageOf(pic, doc.pages))
        val next = Tiles.withoutPin(pinsDoc, "x", 1000, "Android")!!
        assertEquals("1701", next["at"].toString())
        assertEquals("\"Android\"", next["by"].toString())
        assertEquals("\"kept\"", next["extra"].toString())
        val data = next["data"]!!.jsonObject
        assertEquals(4, data["pins"]!!.jsonArray.size)
        assertEquals("1", data["future"].toString())
        assertNull(Tiles.withoutPin(pinsDoc, "nope", 1000, "Android"))
        assertNull(Tiles.decode(null))
    }

    // MARK: Marketplace (upstream Tests/Capabilities/PluginCatalogTests.swift)

    private val sample = """
    [
      {"name": "mem0", "description": "Mem0 memory provider — server-side LLM fact extraction with semantic search. Maintained by Mem0. Disclosure — conversation turns go to api.mem0.ai in platform mode.",
       "repo": "https://github.com/mem0ai/mem0", "sha": "43849c6e9d4d773b83a8144b6373aedc67241a5d", "tier": "community", "category": "memory",
       "maintainer": "mem0ai", "subdir": "integrations/hermes-plugin-mem0", "requiresHermes": ">=0.22.3", "platforms": [],
       "capabilities": {"providesTools": [], "requiresEnv": ["MEM0_API_KEY"]}, "docsUrl": "https://github.com/mem0ai/mem0#readme",
       "version": "1.3.0", "image": "", "stars": 68262, "addedAt": "2026-10-06T04:17:19-07:00", "updatedAt": "2026-10-06T04:17:19-07:00"},
      {"name": "spotify", "description": "Spotify: play, queue and search music, e.g. by mood. Official.", "repo": "https://github.com/NousResearch/hermes-spotify",
       "sha": "1111111111111111111111111111111111111111", "tier": "official", "category": "tools", "maintainer": "NousResearch",
       "platforms": ["macos", "linux"], "capabilities": {"providesTools": ["spotify_play", "spotify_queue"]}, "stars": 1799},
      {"name": "panes", "description": "A pane for the desktop.", "repo": "https://github.com/acme/panes", "sha": "2222222222222222222222222222222222222222",
       "category": "desktop", "maintainer": "acme", "stars": "many"},
      {"name": "odd", "description": "Unknown shelf.", "repo": "https://github.com/acme/odd", "sha": "3333333333333333333333333333333333333333", "category": "nonsense", "maintainer": "acme"},
      {"name": "bad-repo", "description": "Not https.", "repo": "git@github.com:acme/x", "sha": "4444444444444444444444444444444444444444"},
      {"description": "no name"}
    ]
    """

    private fun entries() = Marketplace.decode(HermesJson.parseToJsonElement(sample))

    @Test fun readsThePublishedList() {
        val list = entries()
        assertEquals(listOf("mem0", "spotify", "panes", "odd"), list.map { it.name })
        val mem0 = list[0]
        assertEquals(Marketplace.Category.MEMORY, mem0.category)
        assertEquals(68262, mem0.stars)
        assertEquals(listOf("MEM0_API_KEY"), mem0.requiresEnv)
        assertEquals("https://github.com/mem0ai/mem0#integrations/hermes-plugin-mem0", mem0.installIdentifier)
        assertEquals("https://github.com/NousResearch/hermes-spotify", list[1].installIdentifier)
        assertNull(list[2].stars)
        assertEquals("community", list[2].tier)
        assertEquals(Marketplace.Category.GENERAL, list[3].category)
    }

    @Test fun wordsForRowsAndPages() {
        val (mem0, spotify) = entries()
        assertEquals("Mem0 memory provider — server-side LLM fact extraction with semantic search. Maintained by Mem0.", mem0.about)
        assertEquals("Conversation turns go to api.mem0.ai in platform mode.", mem0.disclosure)
        assertEquals("Mem0 memory provider — server-side LLM fact extraction with semantic search.", mem0.summary)
        assertEquals("Play, queue and search music, e.g. by mood.", spotify.summary)
        assertNull(spotify.disclosure)
        assertEquals("Official", spotify.tierWord)
        assertNull(mem0.tierWord)
        assertEquals("macOS and Linux", spotify.platformWords)
        assertNull(mem0.platformWords)
        assertEquals("0.22.3 or newer", mem0.hermesWords)
        assertEquals("https://hermes-agent.nousresearch.com/marketplace/mem0", mem0.pageUrl)
        assertTrue(Marketplace.firstSentence("word ".repeat(60)).endsWith("…"))
        assertEquals("68k", Marketplace.starWords(68262))
        assertEquals("1.8k", Marketplace.starWords(1799))
        assertEquals("2k", Marketplace.starWords(2000))
        assertEquals("412", Marketplace.starWords(412))
        assertEquals("Mem0", mem0.title)
        assertEquals("GitHub Issues", Marketplace.title("github-issues"))
        assertEquals("Keep Me", Marketplace.title("Keep Me"))
    }

    @Test fun searchRanksNamesFirstAndNeedsEveryWord() {
        val list = entries()
        assertEquals(listOf("spotify"), Marketplace.search(list, "spot").map { it.name })
        assertEquals("mem0", Marketplace.search(list, "memory").first().name)
        assertEquals(listOf("spotify"), Marketplace.search(list, "music mood").map { it.name })
        assertTrue(Marketplace.search(list, "music nothing-like-this").isEmpty())
        assertEquals(listOf("panes", "odd"), Marketplace.search(list, "acme").map { it.name })
        assertEquals(list.size, Marketplace.search(list, "  ").size)
    }

    @Test fun installsByCatalogName() {
        val p = Marketplace.installParams("ivy", "mem0")
        assertEquals(mapOf("profile" to "\"ivy\"", "action" to "\"install\"", "catalog_name" to "\"mem0\"", "enable" to "true"), p.mapValues { it.value.toString() })
        assertTrue(Marketplace.predatesCatalogName(RpcException(4019, "plugins.install requires 'identifier' or 'repo'")))
        assertFalse(Marketplace.predatesCatalogName(RpcException(5026, "install failed")))
    }

    // MARK: Composio

    @Test fun composioRecordReads() {
        assertEquals(Composio.Record("dispatch-a1b2c3", "s", true), Composio.read(HermesJson.parseToJsonElement("""{"userId":" dispatch-a1b2c3 ","sessionId":"s","allBots":true}""")))
        assertEquals(Composio.Record("u", "", false), Composio.read(HermesJson.parseToJsonElement("""{"userId":"u"}""")))
        assertNull(Composio.read(HermesJson.parseToJsonElement("""{"userId":"  "}""")))
        assertNull(Composio.read(null))
    }
}
