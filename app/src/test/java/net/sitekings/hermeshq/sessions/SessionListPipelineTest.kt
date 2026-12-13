package net.sitekings.hermeshq.sessions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Upstream `Tests/Sessions/SessionListPipelineTests.swift`'s vectors, for what Android ports (no OpenClaw, no manual order). */
class SessionListPipelineTest {
    private val now = 1_791_590_400.0                          // a fixed "today" (UTC midnight)
    private val today = SessionListPipeline.recentId + "-yesterday"   // minutes-old chats fall on Yesterday here

    private fun chat(
        id: String, profile: String = "default", ago: Double = 60.0, started: Double? = null, tokens: Long = 0, cost: Double = 0.0,
        status: SessionStatus = SessionStatus.IDLE, pinned: Boolean = false, cwd: String? = null,
    ) = SessionItem(
        id = id, profile = profile, title = id, preview = "words", lastActive = now - ago, startedAt = started?.let { now - it },
        source = "desktop", unread = status == SessionStatus.UNREAD, isRunning = status == SessionStatus.WORKING,
        tokens = tokens, cost = cost, status = status, pinned = pinned, cwd = cwd,
    )

    private fun run(live: List<SessionItem>, archived: List<SessionItem> = emptyList(), edit: (SessionListInput) -> SessionListInput = { it }): List<SessionGroup> =
        SessionListPipeline.groups(edit(SessionListInput(live = live, archived = archived, now = now, zone = SessionListPipeline.utc,
            openGroups = setOf(SessionListPipeline.recentOlderId))))

    private fun ids(g: List<SessionGroup>) = g.flatMap { it.sessions }.map { it.id }
    private fun recent(g: List<SessionGroup>) = ids(g.filter { SessionListPipeline.isRecent(it.id) })
    private fun SessionListInput.p(change: SessionsViewPrefs.() -> SessionsViewPrefs) = copy(prefs = prefs.change())

    @Test fun defaultIsPinnedThenDateGroupsNewestFirst() {
        val groups = run(listOf(chat("old", ago = 86_400.0 * 40), chat("new", ago = 60.0), chat("pin", ago = 86_400.0 * 3, pinned = true), chat("mid", ago = 3_600.0)))
        assertEquals("pinned", groups.first().id); assertEquals("Pinned", groups.first().title)
        assertEquals(listOf("pin", "new", "mid", "old"), ids(groups))
        assertTrue(groups.drop(1).all { it.title.isNotEmpty() })
        assertFalse(SessionListPipeline.isFlat(SessionsViewPrefs()))
    }

    private fun outside(id: String, source: String, ago: Double, profile: String = "default", pinned: Boolean = false) =
        chat(id, profile, ago, pinned = pinned).copy(source = source, outside = true)

    @Test fun otherAppsRowSitsUnderPinnedAndItsPageHasASectionPerPlatform() {
        val out = listOf(outside("tg1", "telegram", 500.0), outside("dc1", "discord", 100.0), outside("tg2", "telegram", 50.0), outside("pin", "discord", 900.0, pinned = true))
        var groups = run(listOf(chat("a"))) { it.copy(outside = out) }
        assertEquals(listOf("pinned", SessionListPipeline.otherAppsId), groups.map { it.id }.take(2))
        assertEquals(listOf("pin"), groups.first().sessions.map { it.id })
        val apps = groups[1]
        assertEquals(listOf("telegram", "discord"), apps.platforms); assertEquals(3, apps.total); assertTrue(apps.sessions.isEmpty())
        assertEquals(now - 50, apps.newest!!, 0.0)
        val sections = SessionListPipeline.appSections(SessionListInput(outside = out, now = now, zone = SessionListPipeline.utc))
        assertEquals(listOf("Telegram", "Discord"), sections.map { it.title })
        assertEquals(listOf(listOf("tg2", "tg1"), listOf("dc1", "pin")), sections.map { s -> s.sessions.map { it.id } })
        assertEquals(SessionListPipeline.otherAppsId, run(listOf(chat("a"))) { it.copy(outside = listOf(outside("x", "slack", 5.0))) }.first().id)
        groups = run(listOf(chat("a"))) { it.copy(outside = listOf(outside("x", "telegram", 5.0, profile = "other")), botFilter = "default") }
        assertFalse(groups.any { it.id == SessionListPipeline.otherAppsId })
        groups = run(listOf(chat("a"))) { it.copy(outside = out).p { copy(groupBy = SessionGroupBy.PROJECT) } }
        assertEquals(listOf("project-home", SessionListPipeline.otherAppsId), groups.map { it.id })
        assertEquals(1, groups[0].total)
        groups = run(listOf(chat("a"))) { it.copy(outside = out, projects = listOf(SessionProjectEntry("p", "P"))).p { copy(projectFilter = setOf("p")) } }
        assertFalse(groups.any { it.id == SessionListPipeline.otherAppsId })
        assertEquals(listOf(SessionListPipeline.otherAppsId), run(emptyList()) { it.copy(outside = listOf(outside("only", "slack", 5.0))) }.map { it.id })
    }

    @Test fun chatSourceNames() {
        assertEquals("API", ChatSource.label("api_server")); assertEquals("iMessage", ChatSource.label("bluebubbles"))
        assertEquals("Home Lab Bot", ChatSource.label("home_lab-bot"))
        assertEquals("One-off Runs", ChatSource.folderLabel("oneshot")); assertEquals("Telegram", ChatSource.folderLabel("telegram"))
        assertTrue(ChatSource.hasFolder("oneshot") && ChatSource.hasFolder("telegram") && !ChatSource.hasFolder("tool"))
        assertEquals("Scheduled Runs", ChatSource.folderLabel("cron"))
    }

    @Test fun sortByCreatedUsesStartedAt() {
        val a = chat("a", ago = 30.0, started = 86_400.0 * 2); val b = chat("b", ago = 600.0, started = 700.0)
        assertEquals(listOf("a", "b"), ids(run(listOf(a, b))))
        val created = run(listOf(a, b)) { it.p { copy(sortBy = SessionSortBy.CREATED) } }
        assertEquals(listOf("b", "a"), ids(created))
        assertEquals(listOf(today, "recent-week"), created.map { it.id })
        assertEquals(listOf("Yesterday", "This Week"), created.map { it.title })
    }

    @Test fun sortByStatusRanksRecent() {
        val day = 86_400.0
        val rows = listOf(chat("idle-now", ago = 60.0), chat("idle-now2", ago = 120.0), chat("working-old", ago = day * 9 + 500, status = SessionStatus.WORKING),
            chat("idle-old", ago = day * 9), chat("working-now", ago = 300.0, status = SessionStatus.WORKING))
        val updated = run(rows)
        assertEquals(listOf(SessionListPipeline.triageWorkingId, today, SessionListPipeline.recentOlderId), updated.map { it.id })
        assertEquals(listOf("working-now", "working-old", "idle-now", "idle-now2", "idle-old"), ids(updated))
        val status = run(rows) { it.p { copy(sortBy = SessionSortBy.STATUS) } }
        assertEquals(listOf(SessionListPipeline.triageWorkingId, SessionListPipeline.recentId), status.map { it.id })
        assertEquals(listOf("working-now", "working-old", "idle-now", "idle-now2", "idle-old"), ids(status))
        val pinned = run(rows + listOf(chat("pin-idle", ago = 10.0, pinned = true), chat("pin-working", ago = day * 20, status = SessionStatus.WORKING, pinned = true))) {
            it.p { copy(sortBy = SessionSortBy.STATUS) }
        }
        assertEquals(listOf("Working", "Pinned", "Recent"), pinned.map { it.title })
        assertEquals(listOf("working-now", "working-old", "pin-working"), pinned[0].sessions.map { it.id })
        assertEquals(listOf("pin-idle"), pinned[1].sessions.map { it.id })
    }

    @Test fun tokensAndCostAreOneUntitledRunWithPinnedFirst() {
        val rows = listOf(chat("small", tokens = 900, cost = 0.004), chat("big", ago = 9_000.0, tokens = 1_500_000, cost = 12.5),
            chat("none", ago = 10.0), chat("pin", ago = 99_000.0, tokens = 5, pinned = true))
        val tokens = run(rows) { it.p { copy(sortBy = SessionSortBy.TOKENS) } }
        assertEquals(listOf("pinned", SessionListPipeline.flatId), tokens.map { it.id }); assertTrue(tokens[1].title.isEmpty())
        assertEquals(listOf("pin", "big", "small", "none"), ids(tokens))
        val cost = run(rows) { it.p { copy(sortBy = SessionSortBy.COST, groupBy = SessionGroupBy.STATUS) } }
        assertEquals(listOf("Pinned", ""), cost.map { it.title })
        assertEquals(listOf("pin", "big", "small", "none"), ids(cost))
        assertTrue(SessionListPipeline.isFlat(SessionsViewPrefs(sortBy = SessionSortBy.COST)))
    }

    @Test fun sortByStatusRanksThenRecency() {
        val rows = listOf(chat("idle", ago = 1.0), chat("draft", ago = 2.0, status = SessionStatus.DRAFT), chat("unread", ago = 3.0, status = SessionStatus.UNREAD),
            chat("working", ago = 4.0, status = SessionStatus.WORKING), chat("needs", ago = 5.0, status = SessionStatus.NEEDS_INPUT),
            chat("working-newer", ago = 2.0, status = SessionStatus.WORKING))
        assertEquals(listOf("needs", "working-newer", "working", "unread", "draft", "idle"), SessionListPipeline.sort(rows, SessionSortBy.STATUS).map { it.id })
    }

    @Test fun groupByStatusIsWorkingThenDone() {
        val rows = listOf(chat("a"), chat("b", ago = 500.0, status = SessionStatus.WORKING), chat("c", ago = 900.0, status = SessionStatus.NEEDS_INPUT),
            chat("d", ago = 20.0, status = SessionStatus.UNREAD))
        val groups = run(rows) { it.p { copy(groupBy = SessionGroupBy.STATUS) } }
        assertEquals(listOf(SessionListPipeline.newTitle, "Working", "Done"), groups.map { it.title })
        assertEquals(listOf(SessionListPipeline.newId, "status-working", "status-done"), groups.map { it.id })
        assertEquals(listOf(listOf("d", "c"), listOf("b"), listOf("a")), groups.map { g -> g.sessions.map { it.id } })
        assertEquals(listOf("Done"), run(listOf(chat("a"))) { it.p { copy(groupBy = SessionGroupBy.STATUS) } }.map { it.title })
    }

    private val projects = mapOf(
        "default" to listOf(SessionProject("p1", "Reading", "/home/hermes/reading", listOf("/home/hermes/reading")),
            SessionProject("p2", "Site", "/home/hermes/site/", listOf("/home/hermes/site"))),
        "research" to listOf(SessionProject("r1", "Reading (research)", "/home/hermes/reading", listOf("/home/hermes/reading"))),
    )

    @Test fun groupByProjectOrdersByNewestChatWithHomeLast() {
        val entries = SessionProjects.menuEntries(projects, listOf("default", "research"))
        assertEquals(listOf("Reading", "Site", "Home"), entries.map { it.label })
        assertEquals(listOf("/home/hermes/reading", "/home/hermes/site", SessionProjects.homeKey), entries.map { it.key })
        val rows = listOf(chat("home-new", ago = 5.0), chat("site", ago = 100.0, cwd = "/home/hermes/site/src"),
            chat("reading", ago = 50.0, cwd = "/home/hermes/reading"), chat("reading-r", profile = "research", ago = 700.0, cwd = "/home/hermes/reading/notes"))
        val groups = run(rows) {
            it.copy(projectsByProfile = projects, projects = entries, openGroups = entries.map { e -> SessionListPipeline.projectPrefix + e.key }.toSet())
                .p { copy(groupBy = SessionGroupBy.PROJECT) }
        }
        assertEquals(listOf("Reading", "Site", "Home"), groups.map { it.title })
        assertEquals(listOf("reading", "reading-r"), groups[0].sessions.map { it.id })
        assertEquals(listOf("home-new"), groups.last().sessions.map { it.id })
    }

    @Test fun groupByProjectListsAProjectWithNoChatYet() {
        val more = projects + ("atlas" to listOf(SessionProject("a1", "Side Gig", "/home/hermes/sidegig", listOf("/home/hermes/sidegig"))))
        val entries = SessionProjects.menuEntries(more, listOf("default", "research", "atlas"))
        val rows = listOf(chat("home-new", ago = 5.0), chat("site", ago = 100.0, cwd = "/home/hermes/site/src"))
        fun go(change: (SessionListInput) -> SessionListInput = { it }) = run(rows) {
            change(it.copy(projectsByProfile = more, projects = entries).p { copy(groupBy = SessionGroupBy.PROJECT) })
        }
        val groups = go()
        assertEquals(listOf("Site", "Reading", "Side Gig", "Home"), groups.map { it.title })
        assertTrue(groups.first { it.title == "Side Gig" }.let { it.sessions.isEmpty() && it.total == 0 })
        assertFalse(go { it.p { copy(statusFilter = setOf(SessionStatus.UNREAD)) } }.any { it.title == "Side Gig" })
        assertFalse(go { it.p { copy(projectFilter = setOf("/home/hermes/site")) } }.any { it.title == "Side Gig" })
        val found = more + ("atlas" to listOf(more.getValue("atlas")[0].copy(isAuto = true)))
        assertFalse(run(rows) { it.copy(projectsByProfile = found, projects = entries).p { copy(groupBy = SessionGroupBy.PROJECT) } }.any { it.title == "Side Gig" })
    }

    @Test fun aProjectPageWithNoChatYetIsVerifiedEmpty() {
        val saved = SessionProject("a", "Website", "/work/site", listOf("/work/site"), sessionCount = 0)
        val twin = SessionProject("b", "Website", "/home/site", listOf("/home/site"))
        val folder = SessionProject("c", "Scratch", "/scratch", listOf("/scratch"), isAuto = true)
        val byProfile = mapOf("ivy" to listOf(saved, twin, folder))
        var input = SessionListInput(projectsByProfile = byProfile, projects = SessionProjects.menuEntries(byProfile, emptyList()), prefs = SessionsViewPrefs(groupBy = SessionGroupBy.PROJECT))
        val groups = SessionListPipeline.groups(input)
        assertEquals(2, groups.size)
        val first = groups.first { it.id == "project-/work/site" }
        assertEquals("work/site", first.pathSuffix); assertTrue(first.verifiedEmpty); assertEquals(0, first.total)
        assertEquals(false, groups.first { it.id == "project-/home/site" }.verifiedEmpty)
        input = input.p { copy(statusFilter = setOf(SessionStatus.WORKING)) }
        assertTrue(SessionListPipeline.groups(input).isEmpty())
        input = input.p { copy(statusFilter = emptySet(), projectFilter = setOf("/work/site")) }
        val header = SessionListPipeline.groups(input).first()
        assertEquals("/work/site", header.pageKey); assertTrue(header.verifiedEmpty); assertEquals("work/site", header.pathSuffix)
        assertTrue(SessionProjects.verifiedEmpty(mapOf("ivy" to listOf(saved), "otto" to listOf(saved.copy(hasMore = true))), null).isEmpty())
    }

    @Test fun recentShowsTheStarredProjects() {
        val three = mapOf("default" to listOf("a", "b", "c").map { SessionProject(it, it.uppercase(), "/p/$it", listOf("/p/$it")) })
        val entries = SessionProjects.menuEntries(three, listOf("default"))
        val rows = listOf("a", "b", "c").mapIndexed { i, id -> chat(id, ago = (i + 1) * 60.0, status = if (id == "c") SessionStatus.UNREAD else SessionStatus.IDLE, cwd = "/p/$id") } +
            chat("home", ago = 600.0)
        fun groups(edit: (SessionListInput) -> SessionListInput = { it }) = run(rows) { edit(it.copy(projectsByProfile = three, projects = entries).p { copy(showProjects = true) }) }
        fun proj(g: List<SessionGroup>) = g.mapNotNull { SessionListPipeline.projectKey(it.id) }.filter { it != SessionProjects.homeKey }
        assertEquals(listOf("/p/a", "/p/b", SessionProjects.homeKey), groups().mapNotNull { SessionListPipeline.projectKey(it.id) })
        assertEquals(listOf("/p/a", "/p/b"), proj(groups()))
        assertEquals(listOf("/p/c"), proj(groups { it.copy(favoriteProjects = setOf("/p/c")) }))
        assertEquals(listOf("/p/a", "/p/b", "/p/c"), proj(groups { it.copy(favoriteProjects = setOf("/p/a", "/p/b", "/p/c")) }))
        assertEquals(listOf("/p/c"), proj(groups { it.copy(favoriteProjects = setOf("/p/a")).p { copy(statusFilter = setOf(SessionStatus.UNREAD)) } }))
        assertEquals(listOf("a", "b", "c", "home"), recent(groups { it.copy(favoriteProjects = setOf("/p/c")) }))
        assertEquals(listOf("a", "b", "home"), recent(groups { it.copy(favoriteProjects = setOf("/p/c")).p { copy(projectChatsInRecent = false) } }))
        assertTrue(groups { it.copy(liveUnderProjects = true) }.filter { SessionListPipeline.isProject(it.id) }.all { it.collapsed && it.sessions.isEmpty() })
    }

    @Test fun recentIsSplitByTheDayAndOlderStartsClosed() {
        val day = 86_400.0
        val rows = listOf(chat("a", ago = 60.0), chat("b", ago = day + 60), chat("c", ago = day * 3), chat("d", ago = day * 30))
        val shut = SessionListPipeline.groups(SessionListInput(live = rows, now = now, zone = SessionListPipeline.utc))
        assertEquals(listOf("recent-yesterday", "recent-week", "recent-older"), shut.map { it.id })
        val older = shut.last()
        assertTrue(older.collapsed); assertEquals(1, older.total); assertTrue(older.sessions.isEmpty())
    }

    @Test fun projectPageHasPinnedActiveAndAClosedDone() {
        val rows = listOf(chat("p", ago = 10.0, pinned = true, cwd = "/w"), chat("a", ago = 20.0, cwd = "/w"),
            chat("n", ago = 30.0, status = SessionStatus.NEEDS_INPUT, cwd = "/w"))
        val gone = chat("old", ago = 900.0, cwd = "/w").copy(archived = true)
        val byProfile = mapOf("default" to listOf(SessionProject("w", "Work", "/w", listOf("/w"))))
        val groups = SessionListPipeline.groups(SessionListInput(live = rows, archived = listOf(gone), projectsByProfile = byProfile,
            projects = SessionProjects.menuEntries(byProfile, listOf("default")), now = now, zone = SessionListPipeline.utc,
            prefs = SessionsViewPrefs(groupBy = SessionGroupBy.PROJECT, projectFilter = setOf("/w"))))
        assertEquals(listOf(SessionListPipeline.pageId, "state-pinned", "state-active", "state-done"), groups.map { it.id })
        assertEquals(3, groups[0].total); assertEquals(1, groups[0].needs)
        assertEquals(listOf("n", "a"), groups[2].sessions.map { it.id })                // what needs the owner first
        assertTrue(groups[3].collapsed); assertEquals(1, groups[3].total)
    }

    private fun page(rows: List<SessionItem>, edit: (SessionListInput) -> SessionListInput = { it }): List<SessionGroup> {
        val byProfile = mapOf("default" to listOf(SessionProject("w", "Work", "/w", listOf("/w"))))
        return SessionListPipeline.groups(edit(SessionListInput(live = rows, projectsByProfile = byProfile,
            projects = SessionProjects.menuEntries(byProfile, listOf("default")), now = now, zone = SessionListPipeline.utc,
            prefs = SessionsViewPrefs(groupBy = SessionGroupBy.PROJECT, projectFilter = setOf("/w")))))
    }

    @Test fun projectSortNewestAndByStatus() {
        val rows = listOf(chat("a", ago = 10.0, cwd = "/w"), chat("n", ago = 30.0, status = SessionStatus.NEEDS_INPUT, cwd = "/w"),
            chat("w", ago = 20.0, status = SessionStatus.WORKING, cwd = "/w"))
        assertEquals(listOf("n", "w", "a"), page(rows).first { it.id == "state-active" }.sessions.map { it.id })
        val newest = page(rows) { it.copy(projectSorts = mapOf("/w" to ProjectSort.NEWEST)) }
        assertEquals(listOf("a", "w", "n"), newest.first { it.id == "state-active" }.sessions.map { it.id })
        val byStatus = page(rows) { it.copy(projectSorts = mapOf("/w" to ProjectSort.BY_STATUS)) }
        assertEquals(listOf(SessionListPipeline.pageId, "state-needs", "state-working", "state-earlier"), byStatus.map { it.id })
        assertEquals("Needs You", byStatus[1].title)
    }

    @Test fun quietChatsMoveToDoneAfterTheProjectsDays() {
        val rows = listOf(chat("fresh", ago = 3_600.0, cwd = "/w"), chat("stale", ago = 86_400.0 * 8, cwd = "/w"),
            chat("pin", ago = 86_400.0 * 9, pinned = true, cwd = "/w"), chat("asks", ago = 86_400.0 * 9, status = SessionStatus.NEEDS_INPUT, cwd = "/w"))
        val plain = page(rows)
        assertTrue(plain.none { it.id == "state-done" })
        val ruled = page(rows) { it.copy(projectAutoDone = mapOf("/w" to ProjectAutoDone(days = 7)), openGroups = setOf("state-done")) }
        assertEquals(listOf("stale"), ruled.first { it.id == "state-done" }.sessions.map { it.id })
        assertEquals(listOf("asks", "fresh"), ruled.first { it.id == "state-active" }.sessions.map { it.id })
    }

    @Test fun chipCountsAndChipList() {
        val rows = listOf(chat("u", status = SessionStatus.UNREAD), chat("w", status = SessionStatus.WORKING), chat("n", status = SessionStatus.NEEDS_INPUT), chat("i"))
        val input = SessionListInput(live = rows, now = now, zone = SessionListPipeline.utc)
        val c = SessionListPipeline.chipCounts(input)
        assertEquals(1, c[SessionStatusChip.NEW]); assertEquals(1, c[SessionStatusChip.WORKING]); assertEquals(1, c[SessionStatusChip.NEEDS_YOU])
        val chip = SessionListPipeline.groups(input.copy(statusChip = SessionStatusChip.NEW))
        assertEquals(listOf(SessionListPipeline.chipId), chip.map { it.id }); assertEquals(listOf("u"), ids(chip))
    }

    @Test fun displayTitleFallsBack() {
        assertEquals("Untitled Chat", SessionListPipeline.displayTitle(SessionItem("x", "default")))
        assertEquals("Hello there", SessionListPipeline.displayTitle(SessionItem("x", "default", preview = "**Hello** there")))
        assertEquals("Voice Memo", SessionListPipeline.displayTitle(SessionItem("x", "default", title = "/tmp/voice/a.m4a")))
        assertEquals("Attachment", SessionListPipeline.displayTitle(SessionItem("x", "default", title = "/tmp/a.pdf")))
    }
}
