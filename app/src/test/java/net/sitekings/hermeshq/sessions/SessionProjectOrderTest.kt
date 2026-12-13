package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Projects side's order, favorites, colours and rows (upstream `Tests/Sessions/SessionManualOrderTests.swift`'s
 * project vectors, `ProjectTileTint`, `SessionColors`, the synced "sessions" document, the live digest).
 */
class SessionProjectOrderTest {
    private val now = 1_791_590_400.0
    private val projects = mapOf(
        "default" to listOf(
            SessionProject("p1", "Site", "/home/hermes/site", listOf("/home/hermes/site")),
            SessionProject("p2", "Reading", "/home/hermes/reading", listOf("/home/hermes/reading")),
        ),
    )

    private fun chat(id: String, ago: Double, cwd: String? = null, status: SessionStatus = SessionStatus.IDLE, step: String? = null) = SessionItem(
        id = id, profile = "default", title = id, preview = "words", lastActive = now - ago, source = "desktop",
        cwd = cwd, status = status, isRunning = status == SessionStatus.WORKING, unread = status == SessionStatus.UNREAD, step = step,
    )

    private val rows = listOf(chat("home", 5.0), chat("site", 100.0, "/home/hermes/site"), chat("reading", 50.0, "/home/hermes/reading"))

    private fun projectGroups(live: List<SessionItem> = rows, edit: (SessionListInput) -> SessionListInput = { it }) = SessionListPipeline.groups(edit(
        SessionListInput(
            live = live, now = now, zone = SessionListPipeline.utc, prefs = SessionsViewPrefs(groupBy = SessionGroupBy.PROJECT),
            projectsByProfile = projects, projects = SessionProjects.menuEntries(projects, listOf("default")), projectRowsOpenPages = true,
        ),
    ))

    @Test fun unknownIdsFoldInByPosition() {
        assertEquals(listOf("a", "b", "c", "d"), SessionManualOrder.ordered(listOf("a", "c", "b", "d"), { it }, listOf("b", "c", "gone")))
        assertEquals(listOf("x", "y"), SessionManualOrder.ordered(listOf("x", "y"), { it }, emptyList()))
        assertEquals(listOf("x", "y"), SessionManualOrder.ordered(listOf("x", "y"), { it }, listOf("gone")))
        assertEquals(listOf("y", "x"), SessionManualOrder.ordered(listOf("x", "y", "x"), { it }, listOf("y", "x", "y")))
        assertEquals(listOf("b", "c", "a"), SessionManualOrder.moved(listOf("a", "b", "c"), 0, 2))
        assertEquals(listOf("c", "a", "b"), SessionManualOrder.moved(listOf("a", "b", "c"), 2, 0))
        assertEquals(listOf("a", "b"), SessionManualOrder.moved(listOf("a", "b"), 5, 0))
    }

    @Test fun projectsFollowTheUsersOrderAndHomeCanGoFirst() {
        assertEquals(listOf("Reading", "Site", "Home"), projectGroups().map { it.title })
        val groups = projectGroups { it.copy(projectOrder = listOf(SessionProjects.homeKey, "/home/hermes/site", "/home/hermes/reading")) }
        assertEquals(listOf("Home", "Site", "Reading"), groups.map { it.title })
        assertTrue(groups.none { it.favorite })
    }

    @Test fun favoriteProjectsStayOnTopAndShowTheirStar() {
        val groups = projectGroups { it.copy(favoriteProjects = setOf("/home/hermes/site")) }
        assertEquals(listOf("Site", "Reading", "Home"), groups.map { it.title })
        assertEquals(listOf(true, false, false), groups.map { it.favorite })
        val both = projectGroups {
            it.copy(favoriteProjects = setOf("/home/hermes/site", SessionProjects.homeKey),
                projectOrder = listOf(SessionProjects.homeKey, "/home/hermes/reading", "/home/hermes/site"))
        }
        assertEquals(listOf("Home", "Site", "Reading"), both.map { it.title })
    }

    @Test fun theProjectsSideIsOneRowPerProjectWithItsDigest() {
        val live = rows + chat("busy", 400.0, "/home/hermes/site", SessionStatus.WORKING, step = "running grep -n \"def\" routes.py")
        val groups = projectGroups(live)
        // No chat under a project's row: each one opens its page.
        assertTrue(groups.all { it.sessions.isEmpty() && it.collapsed })
        val site = groups.first { it.title == "Site" }
        assertEquals(2, site.total); assertEquals(1, site.busy)
        assertEquals(SessionProjectState.WORKING, site.digestState)
        assertEquals("Running grep -n \"def\" routes.py…", site.digestSubtitle)
        assertEquals("site", site.latestTitle)
        val reading = groups.first { it.title == "Reading" }
        assertEquals(SessionProjectState.QUIET, reading.digestState); assertEquals("reading", reading.latestTitle)
        // Working with no step known: the chat's title, as upstream.
        assertEquals("busy", projectGroups(rows + chat("busy", 400.0, "/home/hermes/site", SessionStatus.WORKING)).first { it.title == "Site" }.digestSubtitle)
        assertEquals("Working…", LiveStepLine.line("  "))
        assertEquals("Reading package.json…", LiveStepLine.line("reading package.json…"))
    }

    @Test fun aProjectPageLiftsWhatWaitsOnTheOwnerAbovePinned() {
        val waiting = chat("ask", 300.0, "/home/hermes/site", SessionStatus.NEEDS_INPUT)
        val pinned = chat("pin", 10.0, "/home/hermes/site").copy(pinned = true)
        val input = SessionListInput(
            live = listOf(waiting, pinned, chat("site", 100.0, "/home/hermes/site")), now = now, zone = SessionListPipeline.utc,
            prefs = SessionsViewPrefs(groupBy = SessionGroupBy.PROJECT, projectFilter = setOf("/home/hermes/site")),
            projectsByProfile = projects, projects = SessionProjects.menuEntries(projects, listOf("default")), projectRowsOpenPages = true,
        )
        val page = SessionListPipeline.groups(input)
        assertEquals(listOf(SessionListPipeline.pageId, "state-needs", "state-pinned", "state-active"), page.map { it.id })
        assertEquals("", page[1].title); assertEquals(listOf("ask"), page[1].sessions.map { it.id })
        val plain = SessionListPipeline.groups(input.copy(projectRowsOpenPages = false))
        assertEquals(listOf(SessionListPipeline.pageId, "state-pinned", "state-active"), plain.map { it.id })
    }

    @Test fun tileColoursAreTheOwnersPickElseTheKeysTint() {
        val red = ProjectColors.rgb(0)
        assertEquals(0.8656, red.first, 1e-4); assertEquals(0.2944, red.second, 1e-4); assertEquals(0.2944, red.third, 1e-4)
        // FNV-1a over the lowercased key, as upstream (values checked against the Swift rule).
        assertEquals(0, ProjectColors.tintIndex("/home/hermes/site"))
        assertEquals(5, ProjectColors.tintIndex("/home/hermes/reading"))
        assertEquals(2, ProjectColors.tintIndex("~/Projects/Newsletter"))
        assertEquals(Triple(0.66, 0.50, 0.86), ProjectColors.of("/home/hermes/site", null, dark = true))
        assertEquals(Triple(0.48, 0.30, 0.72), ProjectColors.of("/home/hermes/site", null, dark = false))
        assertEquals(ProjectColors.rgb(8), ProjectColors.of("/home/hermes/site", 8, dark = true))
        assertEquals(ProjectColors.tint("/x", true), ProjectColors.of("/x", 99, dark = true))     // no such colour
    }

    @Test fun theSyncedDocumentGivesOrderFavoritesAndColoursAndIsAmendedInPlace() {
        val env = HermesJson.parseToJsonElement(
            """{"v":1,"at":1790000000500,"by":"iPhone","data":{"projectOrder":["/b","/a"],"favoriteProjects":["/a"],
               "projectLooks":{"/a":{"color":4},"/b":{"emoji":"🚀"},"/c":{"color":42}},"sortBy":"updated","colors":{"x":1}}}""",
        )
        val synced = SessionSyncedProjects.decode(env)!!
        assertEquals(listOf("/b", "/a"), synced.projectOrder)
        assertEquals(listOf("/a"), synced.favoriteProjects)
        assertEquals(mapOf("/a" to 4), synced.colors)
        assertEquals(1790000000500.0, SessionSyncedProjects.at(env), 0.0)
        val next = SessionSyncedProjects.amended(env, listOf("/a", "/b"), emptyList(), nowMs = 1.0, device = "Android")!!
        assertEquals(1790000000501L, next["at"]!!.jsonPrimitive.content.toLong())
        val data = next["data"]!!.jsonObject
        assertEquals(listOf("/a", "/b"), data["projectOrder"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(JsonArray(emptyList()), data["favoriteProjects"])
        assertEquals(JsonPrimitive("updated"), data["sortBy"])                   // the other parts kept
        assertEquals(JsonObject(mapOf("x" to JsonPrimitive(1))), data["colors"])
        assertNull(SessionSyncedProjects.amended(null, listOf("/a"), emptyList(), 1.0, "Android"))
        assertNull(SessionSyncedProjects.decode(JsonPrimitive("nope")))
    }
}
