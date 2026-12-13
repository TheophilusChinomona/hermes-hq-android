package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Upstream `SessionFilterWordsTests`, `SessionRowWordsTests`, `SessionInfoRowsTests` and the search snippet's vectors.
 * Android differs on two points, both asserted here: Sort By has no Manual (no row dragging), and Preview under Recent
 * starts on (the owner's list).
 */
class SessionWordsTest {
    private val projects = listOf(SessionProjectEntry("/r", "Reading"), SessionProjectEntry("/s", "Site"), SessionProjectEntry("/t", "Trips"), SessionProjectEntry("home", "Home"))
    private fun state(edit: SessionFilterState.() -> SessionFilterState = { this }) =
        SessionFilterState(projects = projects, botCount = 3, anySpend = true, hasUnread = true).edit()
    private fun SessionFilterState.p(change: SessionsViewPrefs.() -> SessionsViewPrefs) = copy(prefs = prefs.change())
    private fun node(id: String, nodes: List<SessionFilterNode>): SessionFilterNode? {
        for (n in nodes) { if (n.id == id) return n; node(id, n.children)?.let { return it } }
        return null
    }

    @Test fun menuShapeAndWords() {
        val nodes = SessionFilterMenuModel.nodes(state())
        assertEquals(listOf("sessions.filter.view", "sessions.filter.filters", "sessions.filter.end"), nodes.map { it.id })
        assertEquals("Filter", nodes[1].title)
        assertEquals(listOf("Sort By", "Group By", "Row Detail"), nodes[0].children.map { it.title })
        assertEquals(listOf("Updated", "Recent", "Time, Preview"), nodes[0].children.map { it.subtitle })
        assertEquals(listOf("Status", "Project", "All Bots", "Show"), nodes[1].children.map { it.title })
        assertEquals(listOf("Any", "Any", null, "Chats"), nodes[1].children.map { it.subtitle })
        assertEquals(listOf("Mark All as Read"), nodes[2].children.map { it.title })
        val sort = node("sessions.filter.sort", nodes)!!
        assertTrue(sort.single)
        assertEquals(listOf("Updated", "Created", "Status", "Tokens", "Cost"), sort.children.map { it.title })
        assertEquals(listOf("Recent", "Project", "Bot", "Status"), node("sessions.filter.group", nodes)!!.children.map { it.title })
        val detail = node("sessions.filter.detail", nodes)!!
        assertEquals(listOf("sessions.filter.detail.time", "sessions.filter.detail.preview", "sessions.filter.detail.tokens", "sessions.filter.detail.cost"), detail.children.map { it.id })
        assertTrue(detail.children.all { it.keepsOpen })
        assertEquals(listOf("Needs Input", "Working", "Unread", "Draft", "Idle"), node("sessions.filter.status", nodes)!!.children.map { it.title })
        val counted = SessionFilterMenuModel.nodes(state { copy(statusCounts = mapOf(SessionStatus.NEEDS_INPUT to 2, SessionStatus.WORKING to 1, SessionStatus.UNREAD to 3)) })
        assertEquals(listOf("Needs Input (2)", "Working (1)", "Unread (3)", "Draft", "Idle"), node("sessions.filter.status", counted)!!.children.map { it.title })
        val project = node("sessions.filter.project", nodes)!!
        assertEquals(listOf("Reading", "Site", "Trips", "Home", ""), project.children.map { it.title })
        assertEquals(listOf("New Project…"), project.children.last().children.map { it.title })
        val show = node("sessions.filter.show", nodes)!!
        assertEquals(listOf("Bot Faces", "Projects", "Outside Chats", "Background Runs", "Archived"), show.children.map { it.title })
        val shown = SessionFilterApply.apply(SessionFilterAction.ShowProjects, state(), "default").first
        assertTrue(shown.prefs.showProjects); assertEquals(0, SessionFilterWords.filterCount(shown))
        assertEquals(listOf("Bot Faces", "Projects", "Project Chats in Recent"), node("sessions.filter.show", SessionFilterMenuModel.nodes(shown))!!.children.map { it.title }.take(3))
        assertTrue(SessionFilterApply.clear(shown).prefs.showProjects)
        val byProject = SessionFilterMenuModel.nodes(state { p { copy(groupBy = SessionGroupBy.PROJECT) } })
        assertTrue(node("sessions.filter.faces", byProject) != null)
        assertNull(node("sessions.filter.projects", byProject))
        assertNull(node("sessions.filter.faces", SessionFilterMenuModel.nodes(state { p { copy(groupBy = SessionGroupBy.STATUS) } })))
        assertEquals(true, node("sessions.filter.allbots", nodes)?.checked)
    }

    @Test fun optionsThatComeAndGo() {
        val bare = SessionFilterMenuModel.nodes(SessionFilterState(botCount = 1))
        assertNull(node("sessions.filter.allbots", bare))
        assertEquals(listOf("New Project…"), node("sessions.filter.project", bare)!!.children.map { it.title })
        assertNull(node("sessions.filter.project", bare)!!.subtitle)
        assertEquals(listOf("Recent", "Status"), node("sessions.filter.group", bare)!!.children.map { it.title })
        assertEquals(listOf("Updated", "Created", "Status", "Tokens"), node("sessions.filter.sort", bare)!!.children.map { it.title })
        assertEquals(listOf("Time", "Preview", "Tokens"), node("sessions.filter.detail", bare)!!.children.map { it.title })
        val chosen = SessionFilterState(botCount = 1).p { copy(sortBy = SessionSortBy.COST, rowDetail = rowDetail + SessionRowDetail.COST, groupBy = SessionGroupBy.PROJECT) }
        val kept = SessionFilterMenuModel.nodes(chosen)
        assertEquals("Cost", node("sessions.filter.sort", kept)!!.children.last().title)
        assertEquals("Cost", node("sessions.filter.detail", kept)!!.children.last().title)
        assertEquals(listOf("Recent", "Project", "Status"), node("sessions.filter.group", kept)!!.children.map { it.title })
        assertNull(node("sessions.filter.faces", kept))
        assertEquals("None", node("sessions.filter.group", kept)!!.subtitle)
        assertTrue(node("sessions.filter.group", kept)!!.children.all { it.disabled })
    }

    @Test fun subtitlesButtonAndStrip() {
        assertEquals("Any", SessionFilterWords.picked(emptyList()))
        assertEquals("3 Selected", SessionFilterWords.picked(listOf("a", "b", "c")))
        assertEquals("None", SessionFilterWords.detailSubtitle(state { p { copy(rowDetail = emptySet(), recentPreview = false) } }))
        assertEquals("Working, Unread", SessionFilterWords.statusSubtitle(state { p { copy(statusFilter = setOf(SessionStatus.UNREAD, SessionStatus.WORKING)) } }))
        assertEquals("Site", SessionFilterWords.projectSubtitle(state { p { copy(projectFilter = setOf("/s")) } }))
        assertEquals("Filter and Sort", SessionFilterWords.buttonLabel(state()))
        val one = state { p { copy(statusFilter = setOf(SessionStatus.UNREAD)) } }
        assertEquals("Filter and Sort, 1 filter on", SessionFilterWords.buttonLabel(one)); assertEquals("Unread", SessionFilterWords.token(one))
        val two = state { p { copy(statusFilter = setOf(SessionStatus.UNREAD, SessionStatus.WORKING)) } }
        assertEquals("Working · Unread", SessionFilterWords.token(two))
        assertEquals("3 Filters", SessionFilterWords.token(state { p { copy(statusFilter = setOf(SessionStatus.UNREAD, SessionStatus.WORKING), projectFilter = setOf("/r")) } }))
        val chip = state { copy(botFilter = "research").p { copy(showRuns = true, showOutside = true, showArchived = true) } }
        assertEquals(0, SessionFilterWords.filterCount(chip)); assertTrue(SessionFilterWords.filtersActive(chip))
        assertFalse(SessionFilterWords.filtersActive(state { p { copy(projectFilter = setOf("/gone")) } }))
        assertNull(SessionFilterWords.stripText(state()))
        assertEquals("Project", SessionFilterWords.stripText(state { p { copy(projectFilter = setOf("/r")) } }))
        assertEquals("3 Projects", SessionFilterWords.stripText(state { p { copy(projectFilter = setOf("/r", "/s", "/t")) } }))
        assertEquals("3 Filters", SessionFilterWords.stripText(state { p { copy(statusFilter = setOf(SessionStatus.WORKING, SessionStatus.UNREAD), projectFilter = setOf("/r")) } }))
        assertNull(SessionFilterWords.stripText(state { copy(botFilter = "research") }))
        val says = listOf(SessionFilterAction.Outside, SessionFilterAction.Runs, SessionFilterAction.Archived, SessionFilterAction.Outside, SessionFilterAction.Runs, SessionFilterAction.Archived)
            .runningFold(state()) { s, a -> SessionFilterApply.apply(a, s, "default").first }.drop(1).map { SessionFilterWords.showSubtitle(it) }
        assertEquals(listOf("Outside Chats", "Outside, Background", "Outside, Background, Archived", "Background, Archived", "Archived", "Chats"), says)
    }

    @Test fun endRowAndApplying() {
        val opened = state()
        assertEquals(SessionFilterMenuModel.End.READ_ALL, SessionFilterMenuModel.end(opened))
        val filtered = state { p { copy(statusFilter = setOf(SessionStatus.UNREAD)) } }
        assertEquals(true, node("sessions.filter.readall", SessionFilterMenuModel.nodes(filtered, SessionFilterMenuModel.End.READ_ALL))?.disabled)
        assertEquals(SessionFilterMenuModel.End.CLEAR, SessionFilterMenuModel.end(filtered))
        assertEquals(true, node("sessions.filter.clear", SessionFilterMenuModel.nodes(opened, SessionFilterMenuModel.End.CLEAR))?.disabled)
        var s = state { p { copy(sortBy = SessionSortBy.TOKENS, showRuns = true) } }
        s = SessionFilterApply.apply(SessionFilterAction.Status(SessionStatus.UNREAD), s, "default").first
        assertEquals(setOf(SessionStatus.UNREAD), s.prefs.statusFilter)
        s = SessionFilterApply.apply(SessionFilterAction.AllBots, s, "default").first
        assertEquals("default", s.botFilter)
        assertFalse(SessionFilterApply.apply(SessionFilterAction.NewProject, s, "default").second)
        s = s.p { copy(projectFilter = setOf("/r"), showArchived = true) }.copy(botFilter = "research")
        val strip = SessionFilterApply.clearStrip(s)
        assertTrue(strip.prefs.statusFilter.isEmpty() && strip.prefs.projectFilter.isEmpty() && strip.prefs.showArchived && strip.botFilter == "research")
        s = SessionFilterApply.apply(SessionFilterAction.Clear, s, "default").first
        assertFalse(SessionFilterWords.filtersActive(s))
        assertTrue(s.prefs.sortBy == SessionSortBy.TOKENS && s.prefs.showRuns && s.prefs.showArchived)
    }

    @Test fun previewUnderRecentIsItsOwnSwitch() {
        var s = state()
        assertTrue(SessionRowDetail.PREVIEW in s.prefs.shownDetail)                  // on here by default
        s = SessionFilterApply.apply(SessionFilterAction.Detail(SessionRowDetail.PREVIEW), s, "default").first
        assertFalse(s.prefs.recentPreview); assertEquals(setOf(SessionRowDetail.TIME), s.prefs.shownDetail)
        assertEquals(setOf(SessionRowDetail.PREVIEW, SessionRowDetail.TIME), s.prefs.rowDetail)
        s = s.p { copy(groupBy = SessionGroupBy.STATUS) }
        s = SessionFilterApply.apply(SessionFilterAction.Detail(SessionRowDetail.PREVIEW), s, "default").first
        assertEquals(setOf(SessionRowDetail.TIME), s.prefs.rowDetail)
    }

    @Test fun prefsRoundTripAndReadLeniently() {
        val prefs = SessionsViewPrefs(sortBy = SessionSortBy.COST, groupBy = SessionGroupBy.PROJECT, rowDetail = setOf(SessionRowDetail.TOKENS),
            statusFilter = setOf(SessionStatus.NEEDS_INPUT, SessionStatus.DRAFT), projectFilter = setOf("/r", "home"), showArchived = true, showRuns = true)
        val text = prefs.toJson().toString()
        assertEquals(prefs, SessionsViewPrefs.fromJson(Json.parseToJsonElement(text)))
        assertTrue(text.contains("\"needs-input\""))
        val odd = """{"sortBy":"shuffle","groupBy":7,"rowDetail":["updated","sparkles"],"statusFilter":"all","projectFilter":["/r"],"showArchived":"yes","new":1}"""
        val read = SessionsViewPrefs.fromJson(Json.parseToJsonElement(odd))
        assertEquals(SessionSortBy.UPDATED, read.sortBy); assertEquals(SessionGroupBy.DATE, read.groupBy)
        assertEquals(setOf(SessionRowDetail.TIME), read.rowDetail); assertTrue(read.statusFilter.isEmpty())
        assertEquals(setOf("/r"), read.projectFilter); assertFalse(read.showArchived)
        assertEquals(SessionsViewPrefs(), SessionsViewPrefs.fromJson(Json.parseToJsonElement("[]")))
    }

    @Test fun projectsKeysEntriesAndIdentity() {
        assertEquals("/w/site", SessionProjects.key(SessionProject("p", "Site", " /w/site/ ", emptyList()), "x"))
        assertEquals("id:x/p", SessionProjects.key(SessionProject("p", "Odd", "", emptyList()), "x"))
        assertTrue(SessionProjects.menuEntries(emptyMap(), emptyList()).isEmpty())
        val by = mapOf("b" to listOf(SessionProject("1", "site 10", "/w/10", listOf("/w/10"))), "a" to listOf(SessionProject("2", "Site 2", "/w/2", listOf("/w/2"))))
        assertEquals(listOf("Site 2", "site 10", "Home"), SessionProjects.menuEntries(by, listOf("a", "b")).map { it.label })
        assertEquals("/w/2", SessionProjects.key("/w/2/src", "a", by))
        assertEquals(SessionProjects.homeKey, SessionProjects.key("/w/20", "a", by))
        // The chat header's project: the holder of the chat's folder, none for Home or another bot's project.
        assertEquals("/w/2" to "Site 2", SessionProjects.holder("/w/2/src", "a", by)?.let { (k, p) -> k to p.label })
        assertEquals(null, SessionProjects.holder("/w/20", "a", by))
        assertEquals(null, SessionProjects.holder("/w/10", "a", by))
        assertEquals(null, SessionProjects.holder(null, "a", by))
        val twins = SessionProjects.pathSuffixes(listOf(SessionProjectEntry("/a/x/site", "Site"), SessionProjectEntry("/b/x/site", "Site"), SessionProjectEntry("/c", "Other")))
        assertEquals(mapOf("/a/x/site" to "a/x/site", "/b/x/site" to "b/x/site"), twins)
        assertEquals("~/Projects/sales-playbook", SessionProject.autoFolder("Sales Playbook!"))
        assertEquals("~/Projects/project-2", SessionProject.autoFolder("???", 2))
        assertEquals("SP", SessionProjects.initials("Sales Playbook"))
    }

    @Test fun decodeTreeSkipsHomeAndFindsRoots() {
        val tree = buildJsonObject {
            putJsonArray("projects") {
                add(buildJsonObject { put("id", "none"); put("label", "No project"); put("isNoProject", true) })
                add(buildJsonObject { put("id", "w"); put("label", "Website"); put("path", "/home/hermes/site"); put("sessionCount", 3) })
                add(buildJsonObject {
                    put("id", "r"); put("name", "Repo")
                    putJsonArray("repos") { add(buildJsonObject { put("path", "/src/repo"); putJsonArray("groups") { add(buildJsonObject { put("path", "/src/repo/lane") }) } }) }
                })
                add(buildJsonObject { put("id", "x") })
            }
        }
        val p = SessionProject.decodeTree(tree)
        assertEquals(listOf("w", "r"), p.map { it.id })
        assertEquals(3, p[0].sessionCount)
        assertEquals("/src/repo", p[1].root); assertEquals(listOf("/src/repo", "/src/repo/lane"), p[1].paths)
        assertEquals("r", SessionProject.owner("/src/repo/lane/a", p))
    }

    @Test fun rowWords() {
        assertEquals("Show 1 more chat", SessionRowWords.showMoreLabel(1))
        assertEquals("Show 4 more chats", SessionRowWords.showMoreLabel(4))
        assertEquals("Show fewer chats", SessionRowWords.showMoreLabel(0))
        assertNull(SessionRowWords.compactTokens(0)); assertEquals("999", SessionRowWords.compactTokens(999))
        assertEquals("1.2k", SessionRowWords.compactTokens(1_230)); assertEquals("1.5M", SessionRowWords.compactTokens(1_500_000))
        assertNull(SessionRowWords.cost(0.004)); assertEquals("$0.34", SessionRowWords.cost(0.34))
        assertEquals("main · claude-opus · 14 messages · 1 tool call", SessionRowWords.metadata("main", "anthropic/claude-opus", 14, 1))
        val s = SessionItem("x", "default", title = "T", preview = "the words", tokens = 1_500, cost = 0.5)
        assertEquals("1.5k · $0.50 · 9:05 AM", SessionRowWords.trailing(s, setOf(SessionRowDetail.TOKENS, SessionRowDetail.COST, SessionRowDetail.TIME), "9:05 AM"))
        assertEquals("Needs Your Input", SessionRowWords.detailText(s.copy(status = SessionStatus.NEEDS_INPUT), setOf(SessionRowDetail.PREVIEW)))
        assertEquals("Not Delivered: hi", SessionRowWords.detailText(s.copy(pending = SessionPending.pending("hi", "draft")), setOf(SessionRowDetail.PREVIEW)))
        assertEquals("Draft: typed", SessionRowWords.detailText(s.copy(pending = SessionPending.pending(null, " typed ")), setOf(SessionRowDetail.PREVIEW)))
        assertNull(SessionPending.pending(null, "  "))
        assertEquals("the words", SessionRowWords.detailText(s, setOf(SessionRowDetail.PREVIEW)))
    }

    @Test fun infoRows() {
        val rows = SessionInfoRows.rows(
            SessionInfoSource(
                model = "anthropic/claude-opus-5.5", provider = "anthropic",
                usage = SessionUsage(total = 15_400, input = 14_200, output = 1_200, contextUsed = 48_200, contextMax = 200_000, contextPercent = 24.0),
                cwd = "/home/hermes/reading", gitBranch = "main", estimatedCostUsd = 0.34, messageCount = 14, source = "telegram",
                profile = "bike-shop", sessionId = "20260101_090000_aa0003", gateway = "127.0.0.1:9970", gatewayNote = "Connected",
            ),
            botName = { if (it == "bike-shop") "Bike Shop" else it },
        )
        assertEquals(listOf("Model", "Context", "Tokens", "Cost", "Messages", "Folder", "Bot", "Source", "Gateway", "Chat ID"), rows.map { it.label })
        fun r(l: String) = rows.first { it.label == l }
        assertEquals("24%", r("Context").value); assertEquals("48.2K of 200K · 151.8K left", r("Context").note)
        assertEquals("15.4K", r("Tokens").value); assertEquals("14.2K in · 1.2K out", r("Tokens").note)
        assertEquals("$0.34", r("Cost").value); assertEquals("Estimated", r("Cost").note)
        assertEquals("Bot: Bike Shop (bike-shop)", r("Bot").copy); assertEquals("Telegram", r("Source").value)
        assertEquals("info.row.chat-id", r("Chat ID").identifier)
        assertEquals(listOf("Model", "Bot", "Gateway", "Chat ID"),
            SessionInfoRows.rows(SessionInfoSource(model = "hermes-4", profile = "default", sessionId = "s1", gateway = "gw", gatewayNote = "Offline", source = "desktop")).map { it.label })
        assertTrue(SessionInfoRows.rows(SessionInfoSource()).isEmpty())
        assertEquals("999", SessionInfoRows.count(999)); assertEquals("1M", SessionInfoRows.count(999_950)); assertEquals("999T+", SessionInfoRows.count(Long.MAX_VALUE))
        assertEquals("$0.0042", SessionInfoRows.cost(0.0042))
        assertEquals("Chat ID: s1", SessionInfoRows.copyText(listOf(SessionInfoRow("Chat ID", "s1", mono = true))))
        val usage = SessionUsage.decode(buildJsonObject { put("total", 10); put("context_max", "x"); put("cost_usd", 0.5) })!!
        assertEquals(10L, usage.total); assertNull(usage.contextMax); assertEquals(0.5, usage.costUsd!!, 0.0)
    }

    @Test fun searchSnippetsAndHits() {
        val o = SessionSearch.markOpen; val c = SessionSearch.markClose
        assertEquals("the ${o}dahlias${c} bloom", SessionSearch.matchSnippet("the >>>dahlias<<< bloom"))
        assertEquals("plant ${o}tulips${c} now", SessionSearch.matchSnippet("plant tulips now", "tulips"))
        val long = "a ".repeat(30) + ">>>match<<< tail"
        val windowed = SessionSearch.matchSnippet(long)
        assertTrue(windowed.startsWith("…")); assertTrue(windowed.contains("${o}match${c}"))
        assertTrue(SessionSearch.matchSnippet("word ".repeat(60), "word").length <= 142)
        assertEquals(listOf("the " to false, "dahlias" to true, " bloom" to false), SessionSearch.parts("the ${o}dahlias${c} bloom"))
        assertEquals("Hello world", SessionSearch.cleanText("**Hello** `world`"))
        val json = buildJsonObject {
            put("results", buildJsonArray {
                add(buildJsonObject { put("session_id", "a"); put("title", "Trip"); put("snippet", "x"); put("last_active", 5) })
                add(buildJsonObject { put("session_id", "b"); put("title", "Bot Chat") })
                add(buildJsonObject { put("title", "no id") })
            })
        }
        val hits = SessionSearchHit.decode(json, "travel")
        assertEquals(listOf("a", "b"), hits.map { it.sessionId }); assertEquals("travel", hits[0].profile)
        assertTrue(hits[1].isHidden); assertFalse(hits[0].isHidden)
        val merged = SessionSearch.merge(listOf(listOf(SessionSearchHit("1", "p"), SessionSearchHit("2", "p")), listOf(SessionSearchHit("3", "q"))))
        assertEquals(listOf("1", "3", "2"), merged.map { it.sessionId })
        val ranked = SessionSearch.rank(listOf(SessionSearchHit("x", "p", title = "Notes", snippet = "tulips"), SessionSearchHit("y", "p", title = "Tulips bed", snippet = "tulips")), "the tulips")
        assertEquals(listOf("y", "x"), ranked.map { it.sessionId })
        assertTrue(SessionSearch.localMatch(SessionItem("x", "p", title = "Garden plan", preview = "tulips"), "garden TULIPS"))
    }

    @Test fun pillsSwitchGrouping() {
        val p = SessionsViewPrefs()
        assertEquals(SessionPills.BOTS, p.pills)
        assertEquals(SessionGroupBy.PROJECT, p.withPills(SessionPills.PROJECTS).groupBy)
        assertEquals(SessionGroupBy.DATE, p.withPills(SessionPills.PROJECTS).withPills(SessionPills.BOTS).groupBy)
        assertEquals(SessionGroupBy.STATUS, p.copy(groupBy = SessionGroupBy.STATUS).withPills(SessionPills.BOTS).groupBy)
        assertTrue(p.copy(groupBy = SessionGroupBy.PROJECT).recentRows)
        val fromRow = SessionItem.of(net.sitekings.hermeshq.model.SessionRow("s", "T", "p", "desktop", "default", 1.0, 2.0, 3, "m", false, true, false, "recents",
            inputTokens = 10, outputTokens = 5, estimatedCostUsd = 0.2), waiting = true)
        assertEquals(SessionStatus.NEEDS_INPUT, fromRow.status); assertEquals(15L, fromRow.tokens); assertEquals(0.2, fromRow.cost, 0.0)
        assertTrue(fromRow.isRunning)
    }

}
