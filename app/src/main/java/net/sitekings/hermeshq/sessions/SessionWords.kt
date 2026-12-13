package net.sitekings.hermeshq.sessions

import java.util.Locale

/** What a Sessions row says (upstream `SessionRowWords`, docs/spec/3x-sessions.md §9). Pure. */
object SessionRowWords {
    fun showMoreLabel(more: Int): String = if (more > 0) "Show $more more ${if (more == 1) "chat" else "chats"}" else "Show fewer chats"

    /** 0 → nothing; 999 → "999"; 1,230 → "1.2k"; 1,500,000 → "1.5M". */
    fun compactTokens(value: Long): String? {
        if (value <= 0) return null
        val n = value.toDouble()
        fun scaled(v: Double, suffix: String): String {
            var t = String.format(Locale.US, "%.1f", v)
            if (t.endsWith(".0")) t = t.dropLast(2)
            return t + suffix
        }
        return when {
            n >= 999_950 -> scaled(n / 1_000_000, "M")
            n >= 999.5 -> scaled(n / 1_000, "k")
            else -> value.toString()
        }
    }

    /** Below a cent → nothing; else "$0.34". */
    fun cost(value: Double): String? = if (!value.isFinite() || value < 0.01) null else "$" + String.format(Locale.US, "%.2f", value)

    fun figures(s: SessionItem, detail: Set<SessionRowDetail>): List<String> = listOfNotNull(
        if (SessionRowDetail.TOKENS in detail) compactTokens(s.tokens) else null,
        if (SessionRowDetail.COST in detail) cost(s.cost) else null,
    )

    fun trailing(s: SessionItem, detail: Set<SessionRowDetail>, time: String): String? {
        val parts = figures(s, detail) + if (SessionRowDetail.TIME in detail && time.isNotEmpty()) listOf(time) else emptyList()
        return if (parts.isEmpty()) null else parts.joinToString(" · ")
    }

    /** `git_branch · model · N messages · N tool calls`, each only with a value; the model's last path part. */
    fun metadata(branch: String?, model: String?, messages: Long?, toolCalls: Long?): String {
        val parts = ArrayList<String>()
        branch?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += it }
        model?.trim()?.takeIf { it.isNotEmpty() }?.let { m -> m.split("/").last().takeIf { it.isNotEmpty() }?.let { parts += it } }
        if (messages != null && messages > 0) parts += if (messages == 1L) "1 message" else "$messages messages"
        if (toolCalls != null && toolCalls > 0) parts += if (toolCalls == 1L) "1 tool call" else "$toolCalls tool calls"
        return parts.joinToString(" · ")
    }

    fun statusWords(status: SessionStatus): String? = when (status) {
        SessionStatus.NEEDS_INPUT -> "Needs Your Input"
        SessionStatus.WORKING -> "Working…"
        else -> null
    }

    /** The second line's words after the owner: live status, then the pending line, then preview or metadata. */
    fun detailText(s: SessionItem, detail: Set<SessionRowDetail>): String? {
        statusWords(s.status)?.let { return it }
        s.pending?.let { return it.prefix + " " + it.text }
        val titled = s.title.isNotBlank()
        if (SessionRowDetail.PREVIEW in detail && titled) {
            val p = net.sitekings.hermeshq.model.RosterRules.rowPreview(s.preview)
            if (p.isNotEmpty()) return p
        }
        return s.metadata.ifEmpty { null }
    }

    /** "3 chats", "3 chats, 1 unread": a closed header's count for VoiceOver/TalkBack. */
    fun countWords(total: Int, unread: Int, unit: String = "chat"): String =
        "$total ${if (total == 1) unit else unit + "s"}" + if (unread > 0) ", $unread unread" else ""
}

/** What the Filter & Sort menu, its button and the strip say (upstream `SessionFilterWords`, §5, §6). */
data class SessionFilterState(
    val prefs: SessionsViewPrefs = SessionsViewPrefs(),
    val botFilter: String? = null,
    val projects: List<SessionProjectEntry> = emptyList(),
    val botCount: Int = 1,
    val anySpend: Boolean = false,
    val hasUnread: Boolean = false,
    val statusCounts: Map<SessionStatus, Int> = emptyMap(),
)

object SessionFilterWords {
    fun name(s: SessionSortBy) = when (s) {
        SessionSortBy.UPDATED -> "Updated"; SessionSortBy.CREATED -> "Created"; SessionSortBy.STATUS -> "Status"
        SessionSortBy.TOKENS -> "Tokens"; SessionSortBy.COST -> "Cost"; SessionSortBy.MANUAL -> "Manual"
    }
    fun name(g: SessionGroupBy) = when (g) {
        SessionGroupBy.DATE -> "Recent"; SessionGroupBy.PROJECT -> "Project"; SessionGroupBy.BOT -> "Bot"; SessionGroupBy.STATUS -> "Status"
    }
    fun name(d: SessionRowDetail) = when (d) {
        SessionRowDetail.TIME -> "Time"; SessionRowDetail.PREVIEW -> "Preview"; SessionRowDetail.TOKENS -> "Tokens"; SessionRowDetail.COST -> "Cost"
    }
    fun name(s: SessionStatus) = when (s) {
        SessionStatus.NEEDS_INPUT -> "Needs Input"; SessionStatus.WORKING -> "Working"; SessionStatus.UNREAD -> "Unread"
        SessionStatus.DRAFT -> "Draft"; SessionStatus.IDLE -> "Idle"
    }

    fun effectiveProjects(st: SessionFilterState): Set<String> = st.prefs.projectFilter.intersect(st.projects.map { it.key }.toSet())
    fun countedProjects(st: SessionFilterState): Set<String> = if (st.prefs.pills == SessionPills.PROJECTS) emptySet() else effectiveProjects(st)
    fun filterCount(st: SessionFilterState): Int = st.prefs.statusFilter.size + countedProjects(st).size
    fun filtersActive(st: SessionFilterState): Boolean = filterCount(st) > 0 || st.botFilter != null || effectiveProjects(st).isNotEmpty()

    fun buttonLabel(st: SessionFilterState): String {
        val c = filterCount(st)
        return if (c == 0) "Filter and Sort" else "Filter and Sort, $c ${if (c == 1) "filter" else "filters"} on"
    }

    fun token(st: SessionFilterState): String? {
        val c = filterCount(st)
        if (c == 0) return null
        val picked = countedProjects(st)
        val names = SessionStatus.entries.filter { it in st.prefs.statusFilter }.map(::name) + st.projects.filter { it.key in picked }.map { it.displayName }
        return if (names.size == c && c <= 2) names.joinToString(" · ") else "$c ${if (c == 1) "Filter" else "Filters"}"
    }

    /** The strip under the chips: statuses in menu order, then "Project" / "N Projects"; never the chip's bot. */
    fun stripText(st: SessionFilterState): String? {
        val projects = countedProjects(st).size
        val names = SessionStatus.entries.filter { it in st.prefs.statusFilter }.map(::name) +
            (if (projects == 0) emptyList() else listOf(if (projects == 1) "Project" else "$projects Projects"))
        if (names.isEmpty()) return null
        return if (names.size <= 2) names.joinToString(" · ") else "${names.size} Filters"
    }

    fun picked(names: List<String>, none: String = "Any"): String =
        if (names.isEmpty()) none else if (names.size > 2) "${names.size} Selected" else names.joinToString(", ")

    fun detailSubtitle(st: SessionFilterState) = picked(detailOptions(st).filter { it in st.prefs.shownDetail }.map(::name), none = "None")
    fun statusSubtitle(st: SessionFilterState) = picked(SessionStatus.entries.filter { it in st.prefs.statusFilter }.map(::name))
    fun projectSubtitle(st: SessionFilterState): String? =
        if (st.projects.isEmpty()) null else picked(st.projects.filter { it.key in st.prefs.projectFilter }.map { it.displayName })

    fun showSubtitle(st: SessionFilterState): String {
        val on = listOfNotNull(
            if (st.prefs.showOutside) "Outside Chats" else null,
            if (st.prefs.showRuns) "Background Runs" else null,
            if (st.prefs.showArchived) "Archived" else null,
        )
        return if (on.size > 1) on.joinToString(", ") { it.split(" ")[0] } else on.firstOrNull() ?: "Chats"
    }

    fun groupSubtitle(st: SessionFilterState) = if (SessionListPipeline.isFlat(st.prefs)) "None" else name(st.prefs.groupBy)

    /** Manual is left out: Android has no row dragging. Cost only once a chat reports spend. */
    fun sortOptions(st: SessionFilterState): List<SessionSortBy> = SessionSortBy.entries.filter {
        it != SessionSortBy.MANUAL && (it != SessionSortBy.COST || st.anySpend || st.prefs.sortBy == SessionSortBy.COST)
    }

    fun groupOptions(st: SessionFilterState): List<SessionGroupBy> = SessionGroupBy.entries.filter {
        when (it) {
            SessionGroupBy.PROJECT -> st.projects.isNotEmpty() || st.prefs.groupBy == SessionGroupBy.PROJECT
            SessionGroupBy.BOT -> st.botCount > 1 || st.prefs.groupBy == SessionGroupBy.BOT
            else -> true
        }
    }

    fun detailOptions(st: SessionFilterState): List<SessionRowDetail> =
        SessionRowDetail.entries.filter { it != SessionRowDetail.COST || st.anySpend || SessionRowDetail.COST in st.prefs.rowDetail }
}

sealed class SessionFilterAction {
    data class Sort(val value: SessionSortBy) : SessionFilterAction()
    data class Group(val value: SessionGroupBy) : SessionFilterAction()
    data class Detail(val value: SessionRowDetail) : SessionFilterAction()
    data class Status(val value: SessionStatus) : SessionFilterAction()
    data class Project(val key: String) : SessionFilterAction()
    data object NewProject : SessionFilterAction()
    data object AllBots : SessionFilterAction()
    data object Runs : SessionFilterAction()
    data object Outside : SessionFilterAction()
    data object Archived : SessionFilterAction()
    data object BotFaces : SessionFilterAction()
    data object ProjectChatsInRecent : SessionFilterAction()
    data object ShowProjects : SessionFilterAction()
    data object Clear : SessionFilterAction()
    data object ReadAll : SessionFilterAction()
}

/** A menu node: an action row, a submenu (single or multiple choice) or an inline section. */
data class SessionFilterNode(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val symbol: String? = null,
    val checked: Boolean = false,
    val disabled: Boolean = false,
    val keepsOpen: Boolean = false,
    val action: SessionFilterAction? = null,
    val submenu: Boolean = false,
    val single: Boolean = false,
    val children: List<SessionFilterNode> = emptyList(),
)

/** The Filter & Sort menu as plain nodes (upstream `SessionFilterMenuModel.nodes`), so the words are unit-tested. */
object SessionFilterMenuModel {
    enum class End { CLEAR, READ_ALL }
    fun end(st: SessionFilterState) = if (SessionFilterWords.filtersActive(st)) End.CLEAR else End.READ_ALL

    fun nodes(st: SessionFilterState, end: End? = null): List<SessionFilterNode> {
        val w = SessionFilterWords
        val p = st.prefs
        fun check(id: String, title: String, on: Boolean, a: SessionFilterAction, symbol: String? = null) =
            SessionFilterNode(id, title, symbol = symbol, checked = on, keepsOpen = true, action = a)
        val sort = SessionFilterNode("sessions.filter.sort", "Sort By", w.name(p.sortBy), "arrow.up.arrow.down", submenu = true, single = true,
            children = w.sortOptions(st).map { SessionFilterNode("sessions.filter.sort.${it.raw}", w.name(it), checked = it == p.sortBy, action = SessionFilterAction.Sort(it)) })
        val group = SessionFilterNode("sessions.filter.group", "Group By", w.groupSubtitle(st), "rectangle.grid.1x2", submenu = true, single = true,
            children = w.groupOptions(st).map {
                SessionFilterNode("sessions.filter.group.${it.raw}", w.name(it), checked = it == p.groupBy,
                    disabled = SessionListPipeline.isFlat(p), action = SessionFilterAction.Group(it))
            })
        val detail = SessionFilterNode("sessions.filter.detail", "Row Detail", w.detailSubtitle(st), "text.alignleft", submenu = true,
            children = w.detailOptions(st).map {
                check("sessions.filter.detail.${if (it == SessionRowDetail.TIME) "time" else it.raw}", w.name(it), it in p.shownDetail, SessionFilterAction.Detail(it))
            })
        val status = SessionFilterNode("sessions.filter.status", "Status", w.statusSubtitle(st), "circle.dashed", submenu = true,
            children = SessionStatus.entries.map { s ->
                val c = st.statusCounts[s] ?: 0
                check("sessions.filter.status.${s.raw}", if (c > 0) "${w.name(s)} ($c)" else w.name(s), s in p.statusFilter, SessionFilterAction.Status(s))
            })
        val newProject = SessionFilterNode("sessions.filter.project.new", "New Project…", symbol = "folder.badge.plus", action = SessionFilterAction.NewProject)
        val projectRows = st.projects.mapIndexed { i, e -> check("sessions.filter.project.$i", e.displayName, e.key in p.projectFilter, SessionFilterAction.Project(e.key)) }
        val project = SessionFilterNode("sessions.filter.project", "Project", w.projectSubtitle(st), "folder", submenu = true,
            children = if (projectRows.isEmpty()) listOf(newProject)
            else projectRows + SessionFilterNode("sessions.filter.project.create", "", children = listOf(newProject)))
        val filter = arrayListOf(status, project)
        if (st.botCount > 1) filter += check("sessions.filter.allbots", "All Bots", st.botFilter == null, SessionFilterAction.AllBots, "person.2")
        val faces = ArrayList<SessionFilterNode>()
        if (p.recentRows) faces += check("sessions.filter.faces", "Bot Faces", p.botFaces, SessionFilterAction.BotFaces, "face.smiling")
        if (SessionListPipeline.isFresh(p)) {
            faces += check("sessions.filter.projects", "Projects", p.showProjects, SessionFilterAction.ShowProjects, "folder")
            if (p.showProjects) faces += check("sessions.filter.projectchats", "Project Chats in Recent", p.projectChatsInRecent, SessionFilterAction.ProjectChatsInRecent, "folder")
        }
        filter += SessionFilterNode("sessions.filter.show", "Show", w.showSubtitle(st), "eye", submenu = true, children = faces + listOf(
            check("sessions.filter.outside", "Outside Chats", p.showOutside, SessionFilterAction.Outside, "bubble.left.and.bubble.right"),
            check("sessions.filter.runs", "Background Runs", p.showRuns, SessionFilterAction.Runs, "gearshape.2"),
            check("sessions.filter.archived", "Archived", p.showArchived, SessionFilterAction.Archived, "archivebox"),
        ))
        val active = w.filtersActive(st)
        val last = when (end ?: end(st)) {
            End.CLEAR -> SessionFilterNode("sessions.filter.clear", "Clear Filters", symbol = "xmark.circle", disabled = !active, action = SessionFilterAction.Clear)
            End.READ_ALL -> SessionFilterNode("sessions.filter.readall", "Mark All as Read", symbol = "envelope.open",
                disabled = active || !st.hasUnread, action = SessionFilterAction.ReadAll)
        }
        return listOf(
            SessionFilterNode("sessions.filter.view", "", children = listOf(sort, group, detail)),
            SessionFilterNode("sessions.filter.filters", "Filter", children = filter),
            SessionFilterNode("sessions.filter.end", "", children = listOf(last)),
        )
    }
}

/** What a pick does to the state (upstream `SessionFilterApply`). Returns false for picks the screen handles. */
object SessionFilterApply {
    fun apply(a: SessionFilterAction, st: SessionFilterState, homeBot: String): Pair<SessionFilterState, Boolean> {
        val p = st.prefs
        val next: SessionFilterState = when (a) {
            is SessionFilterAction.Sort -> st.copy(prefs = p.copy(sortBy = a.value))
            is SessionFilterAction.Group -> {
                val moved = p.copy(groupBy = a.value)
                st.copy(prefs = if (moved.pills != p.pills && moved.pills == SessionPills.BOTS) moved.copy(projectFilter = emptySet()) else moved)
            }
            is SessionFilterAction.Detail -> if (a.value == SessionRowDetail.PREVIEW && p.recentRows) st.copy(prefs = p.copy(recentPreview = !p.recentPreview))
                else st.copy(prefs = p.copy(rowDetail = if (a.value in p.rowDetail) p.rowDetail - a.value else p.rowDetail + a.value))
            is SessionFilterAction.Status -> st.copy(prefs = p.copy(statusFilter = if (a.value in p.statusFilter) p.statusFilter - a.value else p.statusFilter + a.value))
            is SessionFilterAction.Project -> st.copy(prefs = p.copy(projectFilter = if (a.key in p.projectFilter) p.projectFilter - a.key else p.projectFilter + a.key))
            SessionFilterAction.AllBots -> st.copy(botFilter = if (st.botFilter == null) homeBot else null)
            SessionFilterAction.Runs -> st.copy(prefs = p.copy(showRuns = !p.showRuns))
            SessionFilterAction.Outside -> st.copy(prefs = p.copy(showOutside = !p.showOutside))
            SessionFilterAction.Archived -> st.copy(prefs = p.copy(showArchived = !p.showArchived))
            SessionFilterAction.BotFaces -> st.copy(prefs = p.copy(botFaces = !p.botFaces))
            SessionFilterAction.ProjectChatsInRecent -> st.copy(prefs = p.copy(projectChatsInRecent = !p.projectChatsInRecent))
            SessionFilterAction.ShowProjects -> st.copy(prefs = p.copy(showProjects = !p.showProjects))
            SessionFilterAction.Clear -> clear(st)
            SessionFilterAction.NewProject, SessionFilterAction.ReadAll -> return st to false
        }
        return next to true
    }

    /** Clear Filters: status, project and the chip's bot go; sort, grouping, detail, runs and Archived stay. */
    fun clear(st: SessionFilterState) = clearStrip(st).copy(botFilter = null)

    /** The strip's tap: status and project go; the chip's bot stays. */
    fun clearStrip(st: SessionFilterState) = st.copy(prefs = st.prefs.copy(statusFilter = emptySet(), projectFilter = emptySet()))
}

/**
 * A project's row on the Projects side and its page's counts (upstream `SessionProjectSummary.statusWords` / `preview`
 * and `ProjectPageHeader.location`): a short status ahead of the row's line ("Working", "3 new", "Needs you"), then
 * the shortest path that tells it apart from a namesake, else what its top chat is doing, else its newest chat.
 */
object ProjectRowWords {
    fun status(g: SessionGroup): String? = when (g.digestState) {
        SessionProjectState.NEEDS_YOU -> if (g.needs > 1) "${g.needs} need you" else "Needs you"
        SessionProjectState.READY -> "${maxOf(1, g.ready)} new"
        SessionProjectState.WORKING -> if (g.busy > 1) "${g.busy} working" else "Working"
        SessionProjectState.QUIET, null -> null
    }

    fun preview(g: SessionGroup, home: Boolean): String? {
        g.pathSuffix?.let { return it }
        if (home) return "Chats without a project"
        val chats = g.whole ?: g.total
        if (chats == 0) return if (g.verifiedEmpty) "No chats yet" else "No recent chats"
        return g.digestSubtitle?.trim()?.takeIf { it.isNotEmpty() } ?: g.latestTitle
    }

    /** "12 open chats" over a project's page. */
    fun openChats(total: Int): String = "$total open ${if (total == 1) "chat" else "chats"}"
}
