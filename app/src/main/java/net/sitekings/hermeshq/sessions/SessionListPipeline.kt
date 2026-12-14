package net.sitekings.hermeshq.sessions

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** Everything the list is drawn from (upstream `SessionListInput`, the parts Android has). */
data class SessionListInput(
    /** The listed chats: no bots' own chats, no hidden runs. */
    val live: List<SessionItem> = emptyList(),
    /** Archived chats, listed with the rest while Show › Archived is on. */
    val archived: List<SessionItem> = emptyList(),
    val prefs: SessionsViewPrefs = SessionsViewPrefs(),
    val botFilter: String? = null,
    val projectsByProfile: Map<String, List<SessionProject>> = emptyMap(),
    /** Filter › Project's list (Home last). */
    val projects: List<SessionProjectEntry> = emptyList(),
    /** Messaging-platform chats and background runs (Show › Outside Chats / Background Runs on), for the folders. */
    val outside: List<SessionItem> = emptyList(),
    val openSources: Set<String> = emptySet(),
    val shownPerSource: Map<String, Int> = emptyMap(),
    /** Titled groups the user closed. */
    val collapsedGroups: Set<String> = emptySet(),
    /** Groups the user opened (projects, Older). */
    val openGroups: Set<String> = emptySet(),
    /** Chats read since the page was last left: they stay in New for You until then. */
    val keepNew: Set<String> = emptySet(),
    /** Groups whose "Show More" was tapped. */
    val expandedGroups: Set<String> = emptySet(),
    val favoriteProjects: Set<String> = emptySet(),
    /** The projects' hand-picked order (keys), Edit's; empty for the default (newest chat first, Home last). */
    val projectOrder: List<String> = emptyList(),
    /** The order the favorites were starred in. */
    val favoriteOrder: List<String> = emptyList(),
    val botNames: Map<String, String> = emptyMap(),
    val statusChip: SessionStatusChip? = null,
    /** [pr-buckets] A coding project page's pull request filter: only the chats it keeps are shown. */
    val projectPrFilter: ((SessionItem) -> Boolean)? = null,
    /** A project's row opens its page: under Group By Project a closed project keeps its live chats under its row. */
    val liveUnderProjects: Boolean = false,
    /** A project's row opens its page: the page lifts the chats waiting on the owner above Pinned. */
    val projectRowsOpenPages: Boolean = false,
    /** [project-sort] Each project page's ⋯ › Sort (absent: Needs Me First). */
    val projectSorts: Map<String, ProjectSort> = emptyMap(),
    /** [project-auto-done] Each project page's Move Quiet Chats to Done. */
    val projectAutoDone: Map<String, ProjectAutoDone> = emptyMap(),
    /** Seconds. */
    val now: Double = System.currentTimeMillis() / 1000.0,
    val zone: ZoneId = ZoneId.systemDefault(),
)

/**
 * The Sessions list as one pure pipeline (upstream `HermesKit/Model/SessionListPipeline.swift`; docs/spec/3x-sessions.md
 * §3.5): pool → filter → triage / New for You / Pinned → sort → group → fold. Ported for Hermes gateways; OpenClaw,
 * the chats' manual order, kept/archived projects, project pins and the coding pipeline are not on Android.
 */
object SessionListPipeline {
    const val flatId = "all"
    const val folderPrefix = "source-"
    const val otherAppsId = "other-apps"
    const val folderFirstRows = 3
    const val projectFirstRows = 5
    const val newId = "new"
    const val newTitle = "New for You"
    const val newFirstRows = 3
    const val triageNeedsId = "triage-needs"
    const val triageWorkingId = "triage-working"
    const val recentId = "recent"
    val recentParts = listOf("today" to "Today", "yesterday" to "Yesterday", "week" to "This Week", "older" to "Older")
    const val recentOlderId = "recent-older"
    const val projectLiveRows = 3
    const val recentTitle = "Recent"
    const val freshPinnedRows = 3
    const val freshProjectRows = 2
    const val projectsId = "projects"
    const val projectsTitle = "Projects"
    const val chipId = "chip"
    const val projectPrefix = "project-"
    const val botPrefix = "bot-"
    const val pageId = "page"
    const val statePrefix = "state-"
    const val pageFirstRows = 15
    val pageStartsClosed = setOf(statePrefix + "done")

    fun isTriage(id: String) = id == triageNeedsId || id == triageWorkingId
    fun isRecent(id: String) = id == recentId || id.startsWith("$recentId-")
    fun isProject(id: String) = id.startsWith(projectPrefix)
    fun isCard(id: String) = isProject(id)
    fun isPageSection(id: String) = id.startsWith(statePrefix)
    fun projectKey(id: String): String? = if (id.startsWith(projectPrefix)) id.removePrefix(projectPrefix) else null
    fun botProfile(id: String): String? = if (id.startsWith(botPrefix)) id.removePrefix(botPrefix) else null

    /** A row's identity in the saved sets: its profile and stored id. */
    fun key(s: SessionItem) = s.profile + "\u001F" + s.id

    fun isFlat(p: SessionsViewPrefs) = p.sortBy == SessionSortBy.TOKENS || p.sortBy == SessionSortBy.COST
    fun isFresh(p: SessionsViewPrefs) = p.groupBy == SessionGroupBy.DATE && !isFlat(p)

    fun recency(s: SessionItem): Double = s.lastActive ?: s.startedAt ?: Double.NEGATIVE_INFINITY
    fun created(s: SessionItem): Double = s.startedAt ?: s.lastActive ?: Double.NEGATIVE_INFINITY

    fun isNew(s: SessionItem, keep: Set<String> = emptySet()): Boolean =
        !s.archived && (s.unread || s.status == SessionStatus.NEEDS_INPUT || key(s) in keep)

    private fun projectState(s: SessionItem) = SessionProjectState.primary(s)

    /** Triage chips and project pages keep Needs You, Working, New and Done apart. */
    fun matches(chip: SessionStatusChip, s: SessionItem, keep: Set<String> = emptySet(), onProjectPage: Boolean = false): Boolean {
        if (onProjectPage) {
            val state = projectState(s)
            if (chip == SessionStatusChip.DONE) return s.archived && state == SessionProjectState.QUIET
            if (s.archived && state == SessionProjectState.QUIET) return false
            return when (chip) {
                SessionStatusChip.NEEDS_YOU -> state == SessionProjectState.NEEDS_YOU
                SessionStatusChip.WORKING -> state == SessionProjectState.WORKING
                SessionStatusChip.NEW -> state == SessionProjectState.READY || (state == SessionProjectState.QUIET && key(s) in keep)
                SessionStatusChip.DONE -> false
            }
        }
        return when (chip) {
            SessionStatusChip.NEEDS_YOU -> !s.archived && s.status == SessionStatus.NEEDS_INPUT
            SessionStatusChip.WORKING -> !s.archived && s.status != SessionStatus.NEEDS_INPUT && (s.isRunning || s.status == SessionStatus.WORKING)
            SessionStatusChip.NEW -> !s.archived && s.status != SessionStatus.NEEDS_INPUT && (s.unread || key(s) in keep)
            SessionStatusChip.DONE -> s.archived
        }
    }

    private fun picked(input: SessionListInput): Set<String> = input.prefs.projectFilter.intersect(input.projects.map { it.key }.toSet())

    /** The status chips' counts under the bot chip (the Filter menu's filters do not narrow them). */
    fun chipCounts(input: SessionListInput): Map<SessionStatusChip, Int> {
        val counts = HashMap<SessionStatusChip, Int>()
        val picked = if (input.prefs.pills == SessionPills.PROJECTS) picked(input) else emptySet()
        for (s in input.live) {
            if (input.botFilter != null && s.profile != input.botFilter) continue
            if (picked.isNotEmpty() && SessionProjects.key(s.cwd, s.profile, input.projectsByProfile) !in picked) continue
            for (chip in SessionStatusChip.liveChips) if (matches(chip, s)) counts[chip] = (counts[chip] ?: 0) + 1
        }
        val done = input.archived.count { input.botFilter == null || it.profile == input.botFilter }
        if (done > 0) counts[SessionStatusChip.DONE] = done
        return counts
    }

    /** Filter › Status's counts, over the pool and scope that `statusFilter` narrows. */
    fun statusCounts(input: SessionListInput): Map<SessionStatus, Int> {
        val pool = if (input.prefs.showArchived) input.live + input.archived else input.live
        val picked = picked(input)
        val seen = HashSet<String>()
        val counts = HashMap<SessionStatus, Int>()
        for (s in pool) {
            if (input.botFilter != null && s.profile != input.botFilter) continue
            if (!seen.add(key(s))) continue
            if (picked.isNotEmpty() && SessionProjects.key(s.cwd, s.profile, input.projectsByProfile) !in picked) continue
            counts[s.status] = (counts[s.status] ?: 0) + 1
        }
        return counts
    }

    fun groups(input: SessionListInput): List<SessionGroup> {
        val out = foldedProjects(folded(listed(input), input), input).toMutableList()
        val folders = out.filter { it.source != null }
        out.removeAll { it.source != null }
        if (folders.isEmpty()) return out
        val listedHere = folders.mapNotNull { it.source }.toSet()
        val order = appSections(input).mapNotNull { it.source }.filter { it in listedHere }
        val apps = SessionGroup(
            id = otherAppsId, title = "", sessions = emptyList(), total = folders.sumOf { it.total }, platforms = order,
            newest = folders.mapNotNull { it.newest }.maxOrNull(), waiting = folders.any { it.waiting },
        )
        if (input.prefs.groupBy == SessionGroupBy.PROJECT && !isFlat(input.prefs)) return out + apps
        val at = out.takeWhile { isTriage(it.id) || it.id == newId || it.id == "pinned" }.size
        out.add(at, apps)
        return out
    }

    /** The Other Apps page: a section per platform, every chat in it, the platform with the newest chat first. */
    fun appSections(input: SessionListInput): List<SessionGroup> {
        val all = input.outside.map { it.copy(pinned = false) }
        val open = all.map { ChatSource.id(it.source) }.toSet()
        return folders(
            input.copy(outside = all, openSources = open, shownPerSource = open.associateWith { Int.MAX_VALUE },
                prefs = input.prefs.copy(showArchived = false, groupBy = SessionGroupBy.DATE)),
            emptySet(),
        )
    }

    private fun listed(input: SessionListInput): List<SessionGroup> {
        val prefs = input.prefs
        val picked = picked(input)
        val foldersShown = picked.isEmpty()
        val includeArchived = prefs.showArchived || input.statusChip == SessionStatusChip.DONE
        var pool = if (includeArchived) input.live + input.archived else input.live
        if (foldersShown) pool = pool + input.outside.filter { it.pinned }
        val isPage = prefs.pills == SessionPills.PROJECTS && picked.size == 1 && !isFlat(prefs)
        if (isPage && !includeArchived) pool = pool + input.archived
        val needsProject = picked.isNotEmpty() || isFresh(prefs) || (prefs.groupBy == SessionGroupBy.PROJECT && !isFlat(prefs))
        val projectOf = HashMap<String, String>()
        fun project(s: SessionItem) = projectOf[key(s)] ?: SessionProjects.homeKey

        val seen = HashSet<String>()
        val rows = ArrayList<SessionItem>(pool.size)
        val countsWhole = input.botFilter != null && (prefs.groupBy == SessionGroupBy.PROJECT || isFresh(prefs)) && !isFlat(prefs)
        val wholeByProject = HashMap<String, Int>()
        val wholeSeen = HashSet<String>()
        for (s in pool) {
            if (countsWhole && (prefs.statusFilter.isEmpty() || s.status in prefs.statusFilter)) {
                val found = SessionProjects.key(s.cwd, s.profile, input.projectsByProfile)
                if ((!s.pinned || found != SessionProjects.homeKey) && wholeSeen.add(key(s)) && (picked.isEmpty() || found in picked)) {
                    wholeByProject[found] = (wholeByProject[found] ?: 0) + 1
                }
            }
            if (input.botFilter != null && s.profile != input.botFilter) continue
            if (prefs.statusFilter.isNotEmpty() && s.status !in prefs.statusFilter) continue
            val id = key(s)
            if (needsProject) {
                val found = SessionProjects.key(s.cwd, s.profile, input.projectsByProfile)
                if (picked.isNotEmpty() && found !in picked) continue
                projectOf[id] = found
            }
            if (!seen.add(id)) continue
            rows += s
        }
        if (isPage) return projectPage(picked.first(), rows, input)
        fun asks(s: SessionItem) = s.status == SessionStatus.NEEDS_INPUT
        input.statusChip?.let { chip ->
            val run = sort(rows.filter { matches(chip, it, input.keepNew) }, SessionSortBy.UPDATED)
            return if (run.isEmpty()) emptyList() else listOf(SessionGroup(chipId, "", run))
        }
        val folders = if (foldersShown) folders(input, seen) else emptyList()
        if (rows.isEmpty() && prefs.groupBy != SessionGroupBy.PROJECT) return folders

        val sorted = sort(rows, prefs.sortBy)
        val lifts = !isFlat(prefs) && prefs.statusFilter.isEmpty() && !isFresh(prefs)
        val triages = isFresh(prefs) && prefs.statusFilter.isEmpty()
        val triageNeeds = if (triages) sort(rows.filter { !it.archived && asks(it) }, SessionSortBy.UPDATED) else emptyList()
        val needsKeys = triageNeeds.map(::key).toSet()
        val triageWorking = if (triages) sort(rows.filter {
            !it.archived && key(it) !in needsKeys && (it.isRunning || it.status == SessionStatus.WORKING)
        }, SessionSortBy.UPDATED) else emptyList()
        val triageKeys = needsKeys + triageWorking.map(::key)
        val fresh = if (lifts) sort(rows.filter { isNew(it, input.keepNew) }, SessionSortBy.UPDATED) else emptyList()
        val lifted = fresh.map(::key).toSet() + triageKeys
        val pinned = sorted.filter { it.pinned && key(it) !in lifted }
        val keepsNew = prefs.groupBy == SessionGroupBy.PROJECT
        val rest = sorted.filter { !it.pinned && (keepsNew || key(it) !in lifted) }
        val out = ArrayList<SessionGroup>()
        if (triageNeeds.isNotEmpty()) out += SessionGroup(triageNeedsId, "Needs You", triageNeeds)
        if (triageWorking.isNotEmpty()) out += SessionGroup(triageWorkingId, "Working", triageWorking)
        if (fresh.isNotEmpty()) out += SessionGroup(newId, newTitle, fresh)
        if (pinned.isNotEmpty()) out += SessionGroup("pinned", "Pinned", pinned)
        if (isFlat(prefs)) return out + (if (rest.isEmpty()) emptyList() else listOf(SessionGroup(flatId, "", rest))) + folders
        val newLifted = fresh.map(::key).toSet()
        val projectRows = sorted.filter {
            if (it.pinned) project(it) != SessionProjects.homeKey && (keepsNew || key(it) !in newLifted) else keepsNew || key(it) !in newLifted
        }
        if (rest.isEmpty() && projectRows.isEmpty() && prefs.groupBy != SessionGroupBy.PROJECT) return out + folders

        fun projectGroups(rows: List<SessionItem>): List<SessionGroup> {
            val entries = input.projects.associateBy { it.key }
            var groups = bucketed(rows) { s -> val k = project(s); (projectPrefix + k) to (entries[k]?.label ?: SessionProjects.homeLabel) }.toMutableList()
            if (prefs.groupBy == SessionGroupBy.PROJECT && prefs.statusFilter.isEmpty() && picked.isEmpty()) {
                val present = groups.map { it.id }.toSet()
                val saved = input.projectsByProfile.flatMap { (profile, projects) ->
                    if (input.botFilter != null && profile != input.botFilter) emptyList()
                    else projects.filter { !it.isAuto }.map { SessionProjects.key(it, profile) }
                }.toSet()
                for (e in input.projects) {
                    if (e.key != SessionProjects.homeKey && e.key in saved && (projectPrefix + e.key) !in present) {
                        groups += SessionGroup(projectPrefix + e.key, e.label, emptyList())
                    }
                }
            }
            val home = projectPrefix + SessionProjects.homeKey
            val newest = groups.associate { g -> g.id to (g.sessions.maxOfOrNull(::recency) ?: Double.NEGATIVE_INFINITY) }
            val order = groups.withIndex().associate { (i, g) -> g.id to i }
            groups = groups.sortedWith { a, b ->
                when {
                    (a.id == home) != (b.id == home) -> if (b.id == home) -1 else 1
                    newest[a.id] != newest[b.id] -> (newest[b.id] ?: 0.0).compareTo(newest[a.id] ?: 0.0)
                    else -> (order[a.id] ?: 0).compareTo(order[b.id] ?: 0)
                }
            }.toMutableList()
            groups = SessionManualOrder.groups(groups, { projectKey(it.id) ?: "" }, input.projectOrder, input.favoriteProjects).toMutableList()
            val empty = SessionProjects.verifiedEmpty(input.projectsByProfile, input.botFilter)
            return groups.map { g ->
                val k = projectKey(g.id) ?: ""
                g.copy(
                    favorite = k in input.favoriteProjects, pathSuffix = entries[k]?.pathSuffix,
                    verifiedEmpty = g.sessions.isEmpty() && k in empty,
                    whole = if (countsWhole) wholeByProject[k] ?: g.sessions.size else null,
                )
            }
        }

        when (prefs.groupBy) {
            SessionGroupBy.DATE -> {
                var projects = if (prefs.showProjects) projectGroups(projectRows).filter { it.id != projectPrefix + SessionProjects.homeKey } else emptyList()
                if (projects.isNotEmpty()) {
                    val narrowed = prefs.statusFilter.isNotEmpty() || picked.isNotEmpty()
                    if (!narrowed) {
                        val starred = projects.filter { it.favorite }
                        projects = if (starred.isEmpty()) projects.take(freshProjectRows) else starred
                    }
                }
                out += projects
                val shownProjects = projects.mapNotNull { projectKey(it.id) }.toSet()
                if (projects.isNotEmpty() && prefs.statusFilter.isEmpty() && picked.isEmpty()) {
                    val homeRows = sorted.filter { project(it) == SessionProjects.homeKey }
                    if (homeRows.isNotEmpty()) out += SessionGroup(projectPrefix + SessionProjects.homeKey, SessionProjects.homeLabel, homeRows)
                }
                val recent = if (prefs.projectChatsInRecent) rest else rest.filter { project(it) !in shownProjects }
                val sortedRecent = sort(recent, prefs.sortBy)
                if (prefs.sortBy == SessionSortBy.UPDATED || prefs.sortBy == SessionSortBy.CREATED) {
                    val parts = LinkedHashMap<String, MutableList<SessionItem>>()
                    val today = Instant.ofEpochMilli((input.now * 1000).toLong()).atZone(input.zone).toLocalDate()
                    for (s in sortedRecent) {
                        val t = if (prefs.sortBy == SessionSortBy.CREATED) s.startedAt ?: s.lastActive else s.lastActive ?: s.startedAt
                        val days = t?.takeIf { it > 0 && it.isFinite() }?.let {
                            ChronoUnit.DAYS.between(Instant.ofEpochMilli((it * 1000).toLong()).atZone(input.zone).toLocalDate(), today)
                        } ?: Long.MAX_VALUE
                        val part = when { days <= 0 -> "today"; days == 1L -> "yesterday"; days < 7 -> "week"; else -> "older" }
                        parts.getOrPut(part) { ArrayList() }.add(s)
                    }
                    for ((part, title) in recentParts) parts[part]?.let { out += SessionGroup("$recentId-$part", title, it) }
                } else if (sortedRecent.isNotEmpty()) {
                    out += SessionGroup(recentId, recentTitle, sortedRecent)
                }
            }
            SessionGroupBy.STATUS -> {
                val working = rest.filter { it.status == SessionStatus.WORKING || it.status == SessionStatus.NEEDS_INPUT }
                val done = rest.filter { it.status != SessionStatus.WORKING && it.status != SessionStatus.NEEDS_INPUT }
                if (working.isNotEmpty()) out += SessionGroup("status-working", "Working", working)
                if (done.isNotEmpty()) out += SessionGroup("status-done", "Done", done)
            }
            SessionGroupBy.PROJECT -> {
                val outsideKeys = input.outside.map(::key).toSet()
                val groups = projectGroups(if (outsideKeys.isEmpty()) sorted else sorted.filter { key(it) !in outsideKeys })
                out.clear()
                val stars = HashMap<String, Int>()
                (input.projectOrder + input.favoriteOrder).forEachIndexed { i, k -> stars.putIfAbsent(projectPrefix + k, i) }
                out += groups.filter { it.favorite }.sortedWith(compareBy({ stars[it.id] ?: Int.MAX_VALUE }, { it.id }))
                val home = projectPrefix + SessionProjects.homeKey
                val homeLast = SessionProjects.homeKey !in input.projectOrder
                val waiting = ArrayList<SessionGroup>(); val remaining = ArrayList<SessionGroup>(); val last = ArrayList<SessionGroup>()
                for (g in groups) {
                    if (g.favorite) continue
                    when {
                        g.sessions.any { projectState(it) == SessionProjectState.NEEDS_YOU } -> waiting += g
                        homeLast && g.id == home -> last += g
                        else -> remaining += g
                    }
                }
                out += waiting + remaining + last
            }
            SessionGroupBy.BOT -> {
                var groups = bucketed(rest) { s -> (botPrefix + s.profile) to (input.botNames[s.profile] ?: s.profile) }
                val newest = groups.associate { g -> g.id to (g.sessions.maxOfOrNull(::recency) ?: Double.NEGATIVE_INFINITY) }
                val order = groups.withIndex().associate { (i, g) -> g.id to i }
                groups = groups.sortedWith { a, b ->
                    if (newest[a.id] != newest[b.id]) (newest[b.id] ?: 0.0).compareTo(newest[a.id] ?: 0.0) else (order[a.id] ?: 0).compareTo(order[b.id] ?: 0)
                }
                out += groups
            }
        }
        return out + folders
    }

    /**
     * A project's page: a header group (its name, bots and counts), then Pinned, Active (what needs the owner first)
     * and Done (its archived chats, closed until tapped).
     */
    fun projectPage(key: String, rows: List<SessionItem>, input: SessionListInput): List<SessionGroup> {
        val rule = input.projectAutoDone[key]
        val done = rows.filter { isDoneOnProject(it, rule, input.keepNew, input.now) }
        val doneKeys = done.map(::key).toSet()
        val live = rows.filter { key(it) !in doneKeys }
        val counts = live.groupingBy { projectState(it) }.eachCount()
        val entry = input.projects.firstOrNull { it.key == key }
        val newestFirst = sort(live, SessionSortBy.UPDATED)
        val page = SessionGroup(
            id = pageId, title = "", sessions = emptyList(), pageKey = key, latestTitle = entry?.label ?: key,
            pathSuffix = entry?.pathSuffix, total = live.size,
            verifiedEmpty = rows.isEmpty() && key in SessionProjects.verifiedEmpty(input.projectsByProfile, input.botFilter),
            newest = newestFirst.firstOrNull()?.let { it.lastActive ?: it.startedAt },
            profiles = newestFirst.map { it.profile }.distinct(),
            needs = counts[SessionProjectState.NEEDS_YOU] ?: 0, ready = counts[SessionProjectState.READY] ?: 0,
            busy = counts[SessionProjectState.WORKING] ?: 0,
        )
        val byPref = if (input.prefs.sortBy == SessionSortBy.MANUAL) SessionSortBy.UPDATED else input.prefs.sortBy
        fun rank(s: SessionItem): Int {
            val st = projectState(s)
            return if (st == SessionProjectState.QUIET && key(s) in input.keepNew) SessionProjectState.READY.ordinal else st.ordinal
        }
        // [project-sort] ⋯ › Sort › Newest: one run by the list's sort, reading moves nothing; By Status: a section per state.
        val sortChoice = input.projectSorts[key] ?: ProjectSort.NEEDS_ME_FIRST
        val byNewest = sortChoice == ProjectSort.NEWEST
        val byStatus = sortChoice == ProjectSort.BY_STATUS
        val ordered = if (byNewest) sort(live, byPref) else sort(live, byPref).withIndex().sortedWith(compareBy({ rank(it.value) }, { it.index })).map { it.value }
        val chipped = input.statusChip?.let { chip -> ordered.filter { matches(chip, it, input.keepNew, onProjectPage = true) } } ?: ordered
        val shown = input.projectPrFilter?.let { keep -> chipped.filter(keep) } ?: chipped
        val decisions = if (input.projectRowsOpenPages && sortChoice == ProjectSort.NEEDS_ME_FIRST) shown.filter { projectState(it) == SessionProjectState.NEEDS_YOU } else emptyList()
        val rest = if (decisions.isEmpty()) shown else shown.filter { projectState(it) != SessionProjectState.NEEDS_YOU }
        val pinnedChats = rest.filter { it.pinned || it.projectPinned }
        val active = rest.filter { !it.pinned && !it.projectPinned }
        val chip = input.statusChip
        val middle = if (byStatus) listOf(
            Triple("needs", "Needs You", active.filter { rank(it) == SessionProjectState.NEEDS_YOU.ordinal }) to false,
            Triple("new", "New", active.filter { rank(it) == SessionProjectState.READY.ordinal }) to false,
            Triple("working", "Working", active.filter { rank(it) == SessionProjectState.WORKING.ordinal }) to true,
            Triple("earlier", "Earlier", active.filter { rank(it) == SessionProjectState.QUIET.ordinal }) to true,
        ) else listOf(Triple("active", "Active", active) to true)
        val sections = listOf(
            Triple("needs", "", decisions) to false,
            Triple("pinned", "Pinned", if (chip == SessionStatusChip.DONE) emptyList() else pinnedChats) to false,
        ) + (if (chip == SessionStatusChip.DONE) emptyList() else middle) + listOf(
            Triple("done", "Done", if (chip == null || chip == SessionStatusChip.DONE) sort(done, SessionSortBy.UPDATED).let { d -> input.projectPrFilter?.let { d.filter(it) } ?: d } else emptyList()) to true,
        )
        val filtered = input.prefs.statusFilter.isNotEmpty() || chip != null || input.projectPrFilter != null
        val out = arrayListOf(page)
        for ((section, capped) in sections) {
            val (id, title, chats) = section
            if (chats.isEmpty()) continue
            var g = SessionGroup(statePrefix + id, title, chats, total = chats.size, unread = chats.count { it.unread })
            if (!filtered && title.isNotEmpty()) {
                if (g.id in input.collapsedGroups || (g.id in pageStartsClosed && g.id !in input.openGroups)) {
                    g = g.copy(collapsed = true, sessions = emptyList())
                } else if (capped && g.sessions.size > pageFirstRows + 1) {
                    g = if (g.id in input.expandedGroups) g.copy(expanded = true)
                    else g.copy(more = g.sessions.size - pageFirstRows, sessions = g.sessions.take(pageFirstRows))
                }
            }
            out += g
        }
        return out
    }

    /** Whether a quiet chat is in the page's Done pile: archived, or quiet longer than the project's rule allows. */
    fun isDoneOnProject(s: SessionItem, rule: ProjectAutoDone?, keepNew: Set<String>, now: Double): Boolean {
        if (projectState(s) != SessionProjectState.QUIET) return false
        if (s.archived) return true
        if (rule == null || s.pinned || s.projectPinned || key(s) in keepNew) return false
        val days = rule.days ?: return false
        val last = s.lastActive ?: s.startedAt ?: return false
        return now - last > days * 86_400.0
    }

    fun folds(g: SessionGroup): Boolean {
        if (g.source != null || g.title.isEmpty() || g.id == otherAppsId) return false
        return isTriage(g.id) || g.id == newId || g.id == "pinned" || isRecent(g.id) || g.id == projectsId || isPageSection(g.id) ||
            g.id.startsWith("status-") || g.id.startsWith(projectPrefix) || g.id.startsWith(botPrefix)
    }

    fun folded(groups: List<SessionGroup>, input: SessionListInput): List<SessionGroup> {
        val filtered = input.prefs.statusFilter.isNotEmpty() || picked(input).isNotEmpty()
        val olderStartsClosed = groups.any { isRecent(it.id) && it.id != recentOlderId }
        return groups.map { group ->
            if (group.source != null || group.title.isEmpty() || isPageSection(group.id)) return@map group
            var g = group.copy(total = group.sessions.size, unread = group.sessions.count { it.unread })
            if (isCard(g.id)) {
                val newest = g.sessions.maxByOrNull(::recency)
                var needs = 0; var busy = 0; var ready = 0
                for (s in g.sessions) when (projectState(s)) {
                    SessionProjectState.NEEDS_YOU -> needs++
                    SessionProjectState.WORKING -> busy++
                    SessionProjectState.READY -> ready++
                    SessionProjectState.QUIET -> {}
                }
                val top = g.sessions.sortedWith(compareBy<SessionItem>({ projectState(it).ordinal }, { -recency(it) }, { it.id }, { it.profile })).firstOrNull()
                g = g.copy(
                    newest = newest?.let { it.lastActive ?: it.startedAt }, latestTitle = newest?.let(::displayTitle),
                    profiles = g.sessions.sortedByDescending(::recency).map { it.profile }.distinct(),
                    needs = needs, busy = busy, ready = ready, working = busy > 0,
                    digestTitle = top?.let(::displayTitle), digestState = top?.let(::projectState), digestProfile = top?.profile,
                    digestSubtitle = top?.let { if (projectState(it) == SessionProjectState.WORKING) it.step?.let(LiveStepLine::line) ?: displayTitle(it) else displayTitle(it) },
                )
            }
            if (filtered) return@map g
            val freshPinned = isFresh(input.prefs) && g.id == "pinned"
            val closed = when {
                isProject(g.id) -> g.id !in input.openGroups
                (g.id == recentOlderId && olderStartsClosed) -> g.id !in input.openGroups || g.id in input.collapsedGroups
                else -> g.id in input.collapsedGroups
            }
            val first = if (g.id == newId) newFirstRows else if (freshPinned) freshPinnedRows else projectFirstRows
            if (folds(g) && closed) {
                if (input.liveUnderProjects && isProject(g.id) && input.prefs.groupBy == SessionGroupBy.PROJECT) {
                    val live = g.sessions.filter { projectState(it) != SessionProjectState.QUIET }.withIndex()
                        .sortedWith(compareBy({ projectState(it.value).ordinal }, { -recency(it.value) }, { it.index })).map { it.value }
                    return@map g.copy(collapsed = true, sessions = live.take(projectLiveRows))
                }
                g.copy(collapsed = true, sessions = emptyList())
            } else if ((isCard(g.id) || g.id.startsWith(botPrefix) || g.id == newId || freshPinned) && g.sessions.size > first) {
                if (g.id in input.expandedGroups) g.copy(expanded = true) else g.copy(more = g.sessions.size - first, sessions = g.sessions.take(first))
            } else g
        }
    }

    /** "Projects" closed: every project shown as one closed header counting them. */
    fun foldedProjects(groups: List<SessionGroup>, input: SessionListInput): List<SessionGroup> {
        val filtered = input.prefs.statusFilter.isNotEmpty() || picked(input).isNotEmpty()
        if (filtered || projectsId !in input.collapsedGroups) return groups
        val first = groups.indexOfFirst { isProject(it.id) }
        if (first < 0) return groups
        var end = first
        while (end < groups.size && isProject(groups[end].id)) end++
        val projects = groups.subList(first, end)
        val closed = SessionGroup(projectsId, projectsTitle, emptyList(), collapsed = true, total = projects.size,
            unread = projects.sumOf { it.unread }, working = projects.any { it.working })
        return groups.subList(0, first) + closed + groups.subList(end, groups.size)
    }

    fun displayTitle(s: SessionItem): String {
        val raw = s.title.trim()
        if (raw.isNotEmpty() && !isFileLine(raw)) return raw
        val preview = s.preview?.trim().orEmpty()
        if (preview.isNotEmpty() && !isFileLine(preview)) {
            val cleaned = net.sitekings.hermeshq.model.RosterRules.rowPreview(preview).trim()
            if (cleaned.isNotEmpty() && !isFileLine(cleaned)) return cleaned
        }
        if (isFileLine(raw) || isFileLine(preview)) {
            val probe = (raw.ifEmpty { preview }).lowercase()
            if (probe.contains("/voice") || listOf(".m4a", ".ogg", ".mp3", ".wav", ".aac", ".opus").any { probe.contains(it) }) return "Voice Memo"
            return "Attachment"
        }
        return "Untitled Chat"
    }

    /** A title or preview that is only a stored file's path (an upload's line). */
    fun isFileLine(text: String): Boolean {
        val t = text.trim()
        if (t.contains(' ') || t.contains('\n')) return false
        return (t.startsWith("/") || t.startsWith("~/") || t.startsWith("file://")) && Regex("\\.[A-Za-z0-9]{2,5}$").containsMatchIn(t)
    }

    private fun folders(input: SessionListInput, listed: Set<String>): List<SessionGroup> {
        val byPlatform = LinkedHashMap<String, MutableList<SessionItem>>()
        val seen = HashSet(listed)
        for (s in input.outside) {
            if (s.pinned || !ChatSource.hasFolder(s.source)) continue
            if (input.botFilter != null && s.profile != input.botFilter) continue
            if (input.prefs.statusFilter.isNotEmpty() && s.status !in input.prefs.statusFilter) continue
            if (!seen.add(key(s))) continue
            byPlatform.getOrPut(ChatSource.id(s.source)) { ArrayList() }.add(s)
        }
        val groups = byPlatform.map { (platform, rows) ->
            val all = sort(rows, SessionSortBy.UPDATED)
            val open = platform in input.openSources
            val shown = if (open) minOf(all.size, maxOf(1, input.shownPerSource[platform] ?: folderFirstRows)) else 0
            SessionGroup(
                id = folderPrefix + platform, title = ChatSource.folderLabel(platform), sessions = all.take(shown), source = platform,
                collapsed = !open, total = all.size, more = if (open) all.size - shown else 0,
                newest = all.firstOrNull()?.let { it.lastActive ?: it.startedAt }, waiting = all.any { it.status == SessionStatus.NEEDS_INPUT },
            )
        }
        val newest = byPlatform.mapValues { (_, v) -> v.maxOf(::recency) }
        return groups.sortedWith { a, b ->
            val ta = newest[a.source] ?: Double.NEGATIVE_INFINITY; val tb = newest[b.source] ?: Double.NEGATIVE_INFINITY
            if (ta != tb) tb.compareTo(ta) else a.id.compareTo(b.id)
        }
    }

    private fun bucketed(rows: List<SessionItem>, label: (SessionItem) -> Pair<String, String>): List<SessionGroup> {
        val order = ArrayList<String>()
        val titles = HashMap<String, String>()
        val members = HashMap<String, MutableList<SessionItem>>()
        for (s in rows) {
            val (id, title) = label(s)
            if (id !in members) { order += id; titles[id] = title; members[id] = ArrayList() }
            members[id]!!.add(s)
        }
        return order.map { SessionGroup(it, titles[it]!!, members[it]!!) }
    }

    /** Updated | Created | Status | Tokens | Cost; ties by recency (newest first), then id, then profile. */
    fun sort(rows: List<SessionItem>, by: SessionSortBy): List<SessionItem> {
        fun primary(s: SessionItem): Double = when (by) {
            SessionSortBy.UPDATED, SessionSortBy.MANUAL -> 0.0
            SessionSortBy.CREATED -> -created(s)
            SessionSortBy.STATUS -> s.status.rank.toDouble()
            SessionSortBy.TOKENS -> -s.tokens.toDouble()
            SessionSortBy.COST -> -(if (s.cost.isFinite()) s.cost else 0.0)
        }.let { if (it.isNaN()) 0.0 else it }
        return rows.sortedWith { a, b ->
            val pa = primary(a); val pb = primary(b)
            when {
                pa != pb -> pa.compareTo(pb)
                recency(a) != recency(b) -> recency(b).compareTo(recency(a))
                a.id != b.id -> a.id.compareTo(b.id)
                else -> a.profile.compareTo(b.profile)
            }
        }
    }

    val utc: ZoneId = ZoneOffset.UTC
}

/** Where a chat came from, for the Other Apps folders and Session Info's Source row. */
object ChatSource {
    val messaging = setOf("telegram", "discord", "slack", "whatsapp", "signal", "matrix", "mattermost", "email", "sms", "imessage",
        "teams", "bluebubbles", "photon", "homeassistant", "webhook", "api_server", "weixin", "wecom", "qqbot", "yuanbao", "dingtalk", "feishu")
    private val names = mapOf(
        "telegram" to "Telegram", "discord" to "Discord", "slack" to "Slack", "whatsapp" to "WhatsApp", "signal" to "Signal",
        "imessage" to "iMessage", "bluebubbles" to "iMessage", "sms" to "SMS", "email" to "Email", "matrix" to "Matrix",
        "mattermost" to "Mattermost", "teams" to "Microsoft Teams", "cron" to "Scheduled job", "cli" to "Terminal",
        "oneshot" to "One-off run", "subagent" to "Subagent", "webhook" to "Webhook", "api" to "API", "api_server" to "API", "tool" to "Tool",
    )

    fun id(source: String?): String = source?.trim()?.lowercase().orEmpty().ifEmpty { "other" }

    /** A platform or a run kind that gets a folder of its own. */
    fun hasFolder(source: String?): Boolean { val s = id(source); return s in messaging || s == "oneshot" || s == "cron" }

    fun folderLabel(platform: String): String = when (platform) {
        "oneshot" -> "One-off Runs"
        "cron" -> "Scheduled Runs"
        else -> names[platform] ?: label(platform) ?: platform
    }

    /** Session Info's Source: none for this app's own chats. */
    fun label(source: String?): String? {
        val s = source?.trim()?.lowercase().orEmpty()
        if (s.isEmpty() || s in setOf("desktop", "dispatch", "tui", "ios", "app", "android")) return null
        names[s]?.let { return it }
        return s.split('-', '_').filter { it.isNotEmpty() }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }
}
