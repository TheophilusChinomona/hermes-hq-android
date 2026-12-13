package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors from upstream `Tests/Intents/QuickTilesTests.swift` and `Tests/Intents/FavoritesExpandedTests.swift`. */
class FavoritesTest {
    private var serial = 0
    private fun tile(kind: String, id: String = "t-${serial++}", bot: String? = null, wide: Boolean = false) =
        QuickTile.make(kind, id, bot, bot?.replaceFirstChar { it.uppercase() }).copy(wide = wide)

    private fun stored(list: QuickTileList) = QuickTileList.decode(list.encode())!!
    private fun rawTiles(list: QuickTileList) = json(list.encode()).jsonObject["tiles"]!!.jsonArray.map { it.jsonObject }

    // MARK: store

    @Test fun aListIsStoredAndReadBack() {
        val list = QuickTileList(emptyList(), false)
            .add(tile(TileKind.NEW_CHAT, "a", "otto", wide = true).copy(message = "Morning", flag = false))
            .add(tile(TileKind.MEMO, "b", "ivy"))
        val back = stored(list)
        assertEquals(list.tiles, back.tiles)
        assertTrue(back.seeded)
        assertEquals(1, json(list.encode()).jsonObject["version"].intValue())
    }

    @Test fun shortIsStoredOnlyWhenSetAndOlderTilesReadTall() {
        var list = QuickTileList(emptyList(), false).add(tile(TileKind.MEMO, "a", "ivy")).add(tile(TileKind.TALK, "b", "ivy"))
        list = list.replace(QuickTileList.setShort(list.tiles[1], true))
        assertEquals(listOf(false, true), stored(list).tiles.map { it.short })
        assertEquals(2, list.encode().split("\"short\"").size)
        val old = QuickTile.from(json("""{"id":"c","kind":"memo","name":"Memo","symbol":"mic.fill","color":"red"}""").jsonObject)
        assertFalse(old.short)
    }

    @Test fun unknownKindsAreKept() {
        // Upstream's third row {"id":7,"name":"Broken"} is left out: see the port report.
        val list = QuickTileList.decode("""
            {"version":3,"seeded":true,"tiles":[
              {"id":"a","kind":"memo","name":"Memo","symbol":"mic.fill","color":"red","bot":"ivy"},
              {"id":"b","kind":"teleport","name":"Beam Me","symbol":"sparkles","color":"pink","where":"orbit"}
            ]}
        """)!!
        assertEquals(listOf("Memo", "Beam Me"), list.tiles.map { it.name })
        assertTrue(list.tiles[0].isKnown)
        assertFalse(list.tiles[1].isKnown); assertEquals("teleport", list.tiles[1].kind)
        assertEquals("This action needs a newer version of HQ.", QuickTileRules.missing(list.tiles[1], setOf("ivy"), emptySet(), emptySet()))
        assertEquals("needs a newer app", list.tiles[1].subtitle)
        val edited = list.replace(list.tiles[0].copy(wide = true))
        assertEquals(3, json(edited.encode()).jsonObject["version"].intValue())
        val raw = rawTiles(edited)
        assertEquals(JsonPrimitive("teleport"), raw[1]["kind"])
        assertEquals(listOf("a", "b"), QuickTileList.decode(edited.encode())!!.tiles.map { it.id })
    }

    @Test fun aNewerKindsOwnFieldsAreKept() {
        val list = QuickTileList.decode("""
            {"version":1,"seeded":true,"tiles":[
              {"id":"a","kind":"memo","name":"Memo","symbol":"mic.fill","color":"red","bot":"ivy"},
              {"id":"b","kind":"teleport","name":"Beam Me","symbol":"sparkles","color":"pink","where":"orbit","crew":["otto","wren"]}
            ]}
        """)!!
        val edited = list.replace(list.tiles[0].copy(wide = true)).replace(list.tiles[1].copy(wide = true))
        val raw = rawTiles(edited)
        assertEquals(JsonPrimitive("teleport"), raw[1]["kind"])
        assertEquals(JsonPrimitive("orbit"), raw[1]["where"])
        assertEquals(JsonArray(listOf(JsonPrimitive("otto"), JsonPrimitive("wren"))), raw[1]["crew"])
        assertEquals(JsonPrimitive(true), raw[1]["wide"])
        assertNull(raw[0]["where"])
    }

    @Test fun duplicateTileIdsAreHealedOnLoad() {
        val loaded = QuickTileList.decode("""
            {"version":1,"seeded":true,"tiles":[
              {"id":"m1","kind":"memo","name":"Memo","symbol":"mic.fill","color":"red","bot":"otto"},
              {"id":"dup-pro","kind":"proactivity","name":"Proactivity","symbol":"sun.horizon","color":"orange","wide":true},
              {"id":"dup-pro","kind":"proactivity","name":"Proactivity","symbol":"sun.horizon","color":"orange","wide":true}
            ]}
        """)!!
        assertEquals(listOf("m1", "dup-pro"), loaded.tiles.map { it.id })
    }

    // MARK: seeding

    @Test fun theStarterSetIsMadeForTheFirstBot() {
        val shown = QuickTileList.listToShow(QuickTileList(emptyList(), false), "otto" to "Otto")
        assertTrue(shown.seeded)
        assertEquals(listOf(TileKind.MEMO, TileKind.TALK, TileKind.NEW_CHAT, TileKind.ADD_TASK, TileKind.SEARCH), shown.tiles.map { it.kind })
        assertEquals(listOf("Memo", "Talk", "New Chat", "Add Task", "Search Chats"), shown.tiles.map { it.name })
        assertEquals(listOf(false, false, true, false, false), shown.tiles.map { it.wide })
        assertTrue(shown.tiles.take(3).all { it.bot == "otto" && it.botName == "Otto" })
        assertEquals(listOf("to Otto", "with Otto", "with Otto", "for me", "all chats"), shown.tiles.map { it.subtitle })
    }

    @Test fun neverReseededAfterAnEdit() {
        assertFalse(QuickTileList.listToShow(QuickTileList(emptyList(), false), null).seeded)
        var list = QuickTileList.listToShow(QuickTileList(emptyList(), false), "otto" to "Otto")
        list.tiles.map { it.id }.forEach { list = list.remove(it) }
        val back = stored(list)
        assertTrue(back.tiles.isEmpty() && back.seeded)
        assertTrue(QuickTileList.listToShow(back, "ivy" to "Ivy").tiles.isEmpty())
    }

    @Test fun aListWithoutTheFlagCountsAsSeededWhenItHasTiles() {
        assertEquals(true, QuickTileList.decode("""{"version":1,"tiles":[{"id":"a","kind":"search","name":"Search Chats","symbol":"magnifyingglass","color":"gray"}]}""")?.seeded)
        assertEquals(false, QuickTileList.decode("""{"version":1,"tiles":[]}""")?.seeded)
    }

    // MARK: missing targets

    private val bots = setOf("otto", "herald")
    private val jobs = setOf("otto|brief")
    private val pages = setOf("files")

    @Test fun missingTargetsSayOneSentence() {
        assertEquals("Ivy isn’t on this gateway.", QuickTileRules.missing(tile(TileKind.TALK, bot = "ivy"), bots, jobs, pages))
        val job = tile(TileKind.RUN_JOB).copy(job = "wren|nightly", jobName = "Nightly")
        assertEquals("“Nightly” isn’t on this gateway.", QuickTileRules.missing(job, bots, jobs, pages))
        val page = tile(TileKind.PAGE).copy(page = "terminal", pageName = "Terminal")
        assertEquals("Terminal isn’t on this gateway.", QuickTileRules.missing(page, bots, jobs, pages))
        assertEquals("Choose a bot for this action in Edit.", QuickTileRules.missing(tile(TileKind.MEMO), bots, jobs, pages))
        assertNull(QuickTileRules.missing(tile(TileKind.TALK, bot = "otto"), bots, jobs, pages))
    }

    @Test fun anUnknownRosterIsNeverMissing() {
        assertNull(QuickTileRules.missing(tile(TileKind.TALK, bot = "ivy"), null, null, null))
        assertNull(QuickTileRules.missing(tile(TileKind.RUN_JOB).copy(job = "wren|nightly"), null, null, null))
        assertNull(QuickTileRules.missing(tile(TileKind.ADD_TASK), bots, jobs, pages))
        assertEquals("Juno isn’t on this gateway.", QuickTileRules.missing(tile(TileKind.ADD_TASK, bot = "juno"), bots, jobs, pages))
    }

    // MARK: list edits and the grid

    private fun list(ids: List<String>) = QuickTileList(ids.map { tile(TileKind.SEARCH, it) }, true)

    @Test fun editsKeepEveryTile() {
        var tiles = list(listOf("a", "b", "c", "d"))
        tiles = tiles.move("a", 2)
        assertEquals(listOf("b", "c", "a", "d"), tiles.tiles.map { it.id })
        tiles = tiles.move("d", -4)
        assertEquals(listOf("d", "b", "c", "a"), tiles.tiles.map { it.id })
        assertNull(tiles.step("d", -1))
        tiles = tiles.step("d", 1)!!
        assertEquals(listOf("b", "d", "c", "a"), tiles.tiles.map { it.id })
        tiles = tiles.reorder(listOf("a", "missing", "c"))
        assertEquals(listOf("a", "c", "b", "d"), tiles.tiles.map { it.id })
        tiles = tiles.replace(tiles.tiles[1].copy(wide = true))
        assertTrue(tiles.tiles[1].wide)
        tiles = tiles.remove("b")
        assertEquals(listOf("a", "c", "d"), tiles.tiles.map { it.id })
        tiles = tiles.replace(tiles.tiles[0].copy(name = "Find"))
        assertEquals("Find", tiles.tiles[0].name); assertEquals(3, tiles.tiles.size)
    }

    @Test fun theGridsRows() {
        val tiles = listOf(tile(TileKind.MEMO), tile(TileKind.TALK), tile(TileKind.NEW_CHAT, wide = true), tile(TileKind.ADD_TASK),
            tile(TileKind.SEARCH, wide = true), tile(TileKind.PAGE))
        assertEquals(listOf(listOf(0, 1), listOf(2), listOf(3), listOf(4), listOf(5)), QuickTileGrid.rows(tiles, 2))
        assertEquals((0..5).map { listOf(it) }, QuickTileGrid.rows(tiles, 1))
        assertTrue(QuickTileGrid.rows(emptyList(), 2).isEmpty())
    }

    // MARK: expanded favorites

    @Test fun newKindsRoundTripThroughStore() {
        val link = QuickTile.make(TileKind.LINK, "t-link").copy(name = "Docs", url = "https://example.com/docs")
        val section = QuickTile.make(TileKind.SECTION, "t-sec").copy(name = "Work", collapsed = true)
        val usage = QuickTile.make(TileKind.USAGE, "t-usage").copy(name = "Usage", size = "tall-card", days = 30)
        val list = QuickTileList(emptyList(), false).add(link).add(section).add(usage)
        val back = stored(list)
        assertEquals(list.tiles, back.tiles)
        assertTrue(back.tiles[1].collapsed)
        assertEquals(TileSize.TALL, back.tiles[2].effectiveSize); assertEquals(30, back.tiles[2].days)
        assertEquals("example.com", back.tiles[0].subtitle)
    }

    @Test fun sizesRespectKindCapabilities() {
        var widget = QuickTile.make(TileKind.GATEWAY, "widget")
        widget = QuickTileList.setSize(widget, TileSize.LARGE)
        assertEquals(TileSize.LARGE, widget.effectiveSize); assertTrue(widget.wide)
        assertFalse(QuickTileList.setShort(widget, true).short)
        val pic = QuickTileList.setSize(QuickTile.make(TileKind.USAGE, "pic"), TileSize.TALL)
        assertEquals(TileSize.TALL, pic.effectiveSize); assertFalse(pic.wide)
    }

    @Test fun duplicateNamesTheCopy() {
        val list = QuickTileList(listOf(QuickTile.make(TileKind.SECTION, "sec1").copy(name = "Morning"),
            QuickTile.make(TileKind.SEARCH, "a").copy(name = "Search")), true)
        val copied = list.duplicate("a")
        assertEquals(3, copied.tiles.size)
        val copy = copied.tiles[2]
        assertNotNull(copy); assertEquals("Search Copy", copy.name)
        assertTrue(copy.id != "a")
    }
}
