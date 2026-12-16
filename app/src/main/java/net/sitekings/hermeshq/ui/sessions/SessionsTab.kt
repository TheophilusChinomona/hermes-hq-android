package net.sitekings.hermeshq.ui.sessions

import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Info
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.actions.SessionMenuItem
import net.sitekings.hermeshq.model.BOT_CHAT_TITLE
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.model.RosterRules
import net.sitekings.hermeshq.model.SessionRow
import net.sitekings.hermeshq.sessions.ChatSource
import net.sitekings.hermeshq.sessions.SessionFilterAction
import net.sitekings.hermeshq.sessions.SessionFilterApply
import net.sitekings.hermeshq.sessions.SessionFilterMenuModel
import net.sitekings.hermeshq.sessions.SessionFilterState
import net.sitekings.hermeshq.sessions.SessionFilterWords
import net.sitekings.hermeshq.sessions.SessionGroup
import net.sitekings.hermeshq.sessions.SessionGroupBy
import net.sitekings.hermeshq.sessions.SessionInfoRows
import net.sitekings.hermeshq.sessions.SessionInfoSource
import net.sitekings.hermeshq.sessions.SessionItem
import net.sitekings.hermeshq.sessions.SessionListInput
import net.sitekings.hermeshq.sessions.SessionListPipeline
import net.sitekings.hermeshq.sessions.SessionPills
import net.sitekings.hermeshq.sessions.ProjectRowWords
import net.sitekings.hermeshq.sessions.SessionProjects
import net.sitekings.hermeshq.sessions.SessionRowDetail
import net.sitekings.hermeshq.sessions.SessionRowWords
import net.sitekings.hermeshq.sessions.SessionSearch
import net.sitekings.hermeshq.sessions.SessionStatusChip
import net.sitekings.hermeshq.sessions.SessionUsage
import net.sitekings.hermeshq.sessions.SessionsCenter
import net.sitekings.hermeshq.sessions.ProjectAutoDone
import net.sitekings.hermeshq.sessions.ProjectSort
import net.sitekings.hermeshq.sessions.sessionsCenter
import net.sitekings.hermeshq.ui.EmptyState
import net.sitekings.hermeshq.ui.ErrorState
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.SearchField
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSubmenu
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.LargeTitleHeader
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.listCapsule
import net.sitekings.hermeshq.ui.kit.workspaceCard
import net.sitekings.hermeshq.ui.kit.WorkspaceCardPart as SessionCardPart
import net.sitekings.hermeshq.ui.kit.ListActions
import net.sitekings.hermeshq.ui.kit.tap
import net.sitekings.hermeshq.ui.menus.LocalActionUi
import net.sitekings.hermeshq.ui.menus.SessionRowMenu


/** Where the Sessions tab is: its list, a project's page, the Other Apps page. */
sealed class SessionsPlace {
    data object List : SessionsPlace()
    data class Project(val key: String) : SessionsPlace()
    data object OtherApps : SessionsPlace()
}

/**
 * The Sessions tab (upstream `App/Sessions/SessionsView.swift`, docs/spec/3x-sessions.md): Filter & Sort, search and
 * compose in the header's glass capsule; Chats | Projects, the bot picker and the New / Work / Needs You capsules; the
 * active-filter strip; then the groups [SessionListPipeline] lays out. `onOpen` opens a chat.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SessionsTab(
    model: AppModel,
    onOpen: (SessionRow) -> Unit,
    initialPlace: SessionsPlace = SessionsPlace.List,
    initialSearch: String? = null,
    initialInfo: String? = null,
    initialMenu: Boolean = false,
    initialReorder: Boolean = false,
) {
    val context = LocalContext.current
    val center = remember(model) { model.sessionsCenter(context) }
    val ui = LocalActionUi.current
    val scope = rememberCoroutineScope()
    val state by model.sessions.collectAsState()
    val roster by model.roster.collectAsState()
    val prefs by center.prefs.collectAsState()
    val botFilter by center.botFilter.collectAsState()
    val projects by center.projects.collectAsState()
    val live by center.live.collectAsState()
    val archived by center.archived.collectAsState()
    val search by center.search.collectAsState()
    val noProjects by center.noProjects.collectAsState()
    val order by center.projectOrder.collectAsState()
    val settings by center.settings.collectAsState()
    val repos by center.repos.collectAsState()
    val steps by center.steps.collectAsState()
    val ledgerSteps by center.ledgerSteps.collectAsState()
    val running by center.running.collectAsState()
    val pullRequests by center.pullRequests.collectAsState()
    // [pr-status] The coding chats' pull requests, asked when the list or the coding projects change (each at most once a minute).
    LaunchedEffect(state.rows, settings.codingProjects, projects) {
        val coding = state.rows.filter { !it.archived && center.isCoding(it.cwd, it.profile) }.map { it.profile to it.id }
        if (coding.isNotEmpty()) center.refreshPullRequests(coding)
    }

    var place by remember { mutableStateOf(initialPlace) }
    var searching by rememberSaveable { mutableStateOf(initialSearch != null) }
    var query by rememberSaveable { mutableStateOf(initialSearch ?: "") }
    var chip by remember { mutableStateOf<SessionStatusChip?>(null) }
    var menuOpen by remember { mutableStateOf(initialMenu) }
    var collapsed by remember { mutableStateOf(setOf<String>()) }
    var opened by remember { mutableStateOf(setOf<String>()) }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var keepNew by remember { mutableStateOf(setOf<String>()) }
    var infoFor by remember { mutableStateOf<SessionRow?>(null) }
    var moveFor by remember { mutableStateOf<SessionRow?>(null) }
    var newProjectFor by remember { mutableStateOf<String?>(null) }
    var composeOpen by remember { mutableStateOf(false) }
    var reorderOpen by remember { mutableStateOf(initialReorder) }
    // A project page's status filter ("12 open chats ⌄": Needs You, New, Working).
    var pageChip by remember { mutableStateOf<SessionStatusChip?>(null) }
    // A project page's own page (⋯ › Project Settings…, Repository…, Files), over the tab.
    var sheet by remember { mutableStateOf<ProjectSheet?>(null) }
    // [coding-pr-review] The PR card of a coding chat (its row's mark, or Chat Info's pull request rows).
    var prCard by remember { mutableStateOf<Pair<SessionRow, net.sitekings.hermeshq.sessions.PullRequestCard.Focus>?>(null) }
    val prFilter by center.prFilter.collectAsState()

    val bots = remember(roster.bots) { RosterRules.sorted(roster.bots).filter { !it.meta.hidden } }
    val profiles = remember(bots) { bots.map { it.profile }.ifEmpty { listOf("default") } }
    val botNames = remember(roster.bots) { roster.bots.associate { it.profile to it.name } }

    LaunchedEffect(model.connection) { center.attach() }
    // [refresh] The list on screen: it reads again if it is stale, and the working ledger and newest messages are read.
    androidx.compose.runtime.DisposableEffect(center) {
        center.setListVisible(true)
        onDispose { center.setListVisible(false) }
    }
    val syncNote by center.syncNote.collectAsState()
    LaunchedEffect(syncNote) { syncNote?.let { center.consumeSyncNote(); ui.snackbar.showSnackbar(it) } }
    LaunchedEffect(model.connection, profiles) { if (!noProjects) center.refreshProjects(profiles) }
    LaunchedEffect(prefs.showArchived, model.connection) { if (prefs.showArchived) center.refreshArchived() }
    // Search runs from the field's own changes (the center debounces), so no effect can replay an older query.
    fun searchFor(text: String) { query = text; center.search(text, botFilter?.let { listOf(it) } ?: profiles) }
    fun endSearch() { searching = false; query = ""; center.clearSearch() }
    LaunchedEffect(Unit) { if (searching && query.isNotEmpty()) center.search(query, botFilter?.let { listOf(it) } ?: profiles) }
    LaunchedEffect(initialInfo, state.rows) { if (initialInfo != null && infoFor == null) infoFor = state.rows.firstOrNull { it.id == initialInfo } }
    fun leavePage() { keepNew = emptySet(); pageChip = null; center.setPrFilter("", null); place = SessionsPlace.List }
    BackHandler(enabled = place != SessionsPlace.List) { leavePage() }
    // Registered last, so a search on a project's page ends before the page closes.
    BackHandler(enabled = searching && place != SessionsPlace.OtherApps) { endSearch() }

    // ---- What the pipeline is given ------------------------------------------------------------------------------
    fun outsideRow(r: SessionRow) = r.slice != "recents" || r.isBackgroundRun
    fun item(r: SessionRow, outside: Boolean = false): SessionItem {
        // [working-ledger] A chat runs when the gateway, its background work or this app says so (any lineage segment);
        // one whose turn ended while a background command or helper runs on names it ("2 background tasks…").
        val step = steps[r.profile + "/" + r.id] ?: r.liveId { it in ledgerSteps }?.let { ledgerSteps[it] }
        val waiting = r.liveId { it in live.waiting } != null
        val working = r.liveId { it in running } != null || step != null
        return SessionItem.of(r, waiting = waiting, working = working, outside = outside, step = step)
    }
    val liveItems = state.rows.filter { !outsideRow(it) && !it.archived && it.title != BOT_CHAT_TITLE }.map { item(it) }
    val outsideItems = state.rows.filter { r ->
        outsideRow(r) && !r.archived && ((r.isBackgroundRun || r.slice == "cron") && prefs.showRuns || (!r.isBackgroundRun && r.slice == "messaging") && prefs.showOutside)
    }.map { item(it, outside = true) }
    val archivedItems = if (prefs.showArchived) archived.rows.map { item(it) } else emptyList()
    val entries = remember(projects, profiles) { SessionProjects.menuEntries(projects, profiles) }
    // Menus and the page tell two projects with one name apart by their folders; rows name the project alone.
    val labels = entries.associate { it.key to it.displayName }
    val names = entries.associate { it.key to it.label }
    val input = SessionListInput(
        live = liveItems, archived = archivedItems, prefs = prefs, botFilter = botFilter, projectsByProfile = projects,
        projects = entries, outside = outsideItems, collapsedGroups = collapsed, openGroups = opened, keepNew = keepNew,
        expandedGroups = expanded, botNames = botNames, statusChip = chip, liveUnderProjects = false, projectRowsOpenPages = true,
        favoriteProjects = order.favorites.toSet(), projectOrder = order.order, favoriteOrder = order.favorites,
        projectSorts = settings.projectSorts.mapValues { ProjectSort.of(it.value) },
        projectAutoDone = settings.projectAutoDone.mapValues { ProjectAutoDone.of(it.value) },
        // [pr-buckets] A coding project page filtered by a pull request state: the chats counted under it.
        projectPrFilter = prFilter?.takeIf { (k, _) -> (place as? SessionsPlace.Project)?.key == k && settings.coding(k) }?.let { (_, st) ->
            { item: SessionItem -> pullRequests[net.sitekings.hermeshq.sessions.PullRequests.key(item.profile, item.id)]?.countedStates?.contains(st) == true }
        },
    )
    val filterState = SessionFilterState(
        prefs = prefs, botFilter = botFilter, projects = entries, botCount = bots.size,
        anySpend = state.rows.any { (it.actualCostUsd ?: it.estimatedCostUsd ?: 0.0) >= 0.01 },
        hasUnread = liveItems.any { it.unread }, statusCounts = SessionListPipeline.statusCounts(input),
    )
    val counts = SessionListPipeline.chipCounts(input)
    val homeBot = bots.firstOrNull { it.isDefault }?.profile ?: profiles.first()

    fun pick(action: SessionFilterAction) {
        when (action) {
            SessionFilterAction.NewProject -> newProjectFor = botFilter ?: homeBot
            SessionFilterAction.ReadAll -> ui.run("Couldn’t Mark All as Read") {
                val failed = center.markAllRead(state.rows.filter { it.unread && !outsideRow(it) && (botFilter == null || it.profile == botFilter) })
                if (failed > 0) throw IllegalStateException("$failed chats couldn’t be marked as read.")
            }
            else -> {
                val (next, _) = SessionFilterApply.apply(action, filterState, homeBot)
                center.setPrefs(next.prefs)
                if (next.botFilter != botFilter) center.setBotFilter(next.botFilter)
                if (action == SessionFilterAction.Clear) chip = null
            }
        }
    }

    /** On a project's page, whether a chat belongs to it; elsewhere every chat does. */
    fun inPage(cwd: String?, profile: String): Boolean =
        (place as? SessionsPlace.Project)?.let { SessionProjects.key(cwd, profile, projects) == it.key } ?: true

    fun open(it: SessionItem) {
        val row = it.row ?: return
        if (place is SessionsPlace.Project && row.unread) keepNew = keepNew + SessionListPipeline.key(it)
        onOpen(row)
    }

    fun toggle(g: SessionGroup) {
        val startsClosed = SessionListPipeline.isProject(g.id) || g.id == SessionListPipeline.recentOlderId || g.id in SessionListPipeline.pageStartsClosed
        if (g.collapsed) { collapsed = collapsed - g.id; if (startsClosed) opened = opened + g.id }
        else { collapsed = collapsed + g.id; opened = opened - g.id }
    }

    sheet?.let { open ->
        val key = open.key
        val name = projectLabel(key, names)
        val back = { sheet = null }
        when (open) {
            is ProjectSheet.Settings -> {
                val owner = botFilter ?: projectOwner(projects, key) ?: homeBot
                ProjectSettingsScreen(model, center, key, name, owner to (botNames[owner] ?: RosterRules.readableProfile(owner)), back,
                    onLook = { sheet = ProjectSheet.Look(key) }, onRepository = { sheet = ProjectSheet.Repository(key, fromSettings = true) })
            }
            is ProjectSheet.Look -> ProjectLookScreen(center, key, name) { sheet = ProjectSheet.Settings(key) }
            is ProjectSheet.Repository -> ProjectRepositoryScreen(center, key, projects.values.flatten().map { it.root }.filter { it.isNotBlank() }) {
                sheet = if (open.fromSettings) ProjectSheet.Settings(key) else null
            }
            is ProjectSheet.Files -> net.sitekings.hermeshq.ui.more.ProjectFilesScreen(model, open.profile, key, back)
        }
        return
    }

    val searchesHere = searching && place != SessionsPlace.OtherApps
    val sessionsList = androidx.compose.foundation.lazy.rememberLazyListState()
    Column(Modifier.fillMaxSize().testTag("sessions.screen")) {
        when (val p = place) {
            SessionsPlace.OtherApps -> PageBar("Other Apps") { place = SessionsPlace.List }
            else -> if (searching) {
                val pageName = (p as? SessionsPlace.Project)?.let { projectLabel(it.key, names) }
                Row(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        SearchField(query, ::searchFor, pageName?.let { "Search $it" } ?: botFilter?.let { "Search ${botNames[it] ?: it}’s chats" } ?: "Search all chats",
                            autoFocus = initialSearch == null)
                    }
                    GlassCircleButton(Icons.Rounded.Close, "Cancel", onClick = { endSearch() })
                    Spacer(Modifier.width(16.dp))
                }
            } else if (p is SessionsPlace.Project) {
                // A project's page (owner's screenshot): "‹ Projects" and the same Filter, Search and Compose capsule.
                ProjectPageBar(::leavePage) {
                    Box {
                        HeaderCapsule(
                            filterLabel = SessionFilterWords.buttonLabel(filterState),
                            filterOn = SessionFilterWords.filterCount(filterState) > 0,
                            onFilter = { menuOpen = true }, onSearch = { searching = true },
                            onCompose = { composeIn(model, center, ui, botFilter ?: projectOwner(projects, p.key) ?: homeBot, p.key, onOpen) },
                        )
                        FilterSortMenu(menuOpen, SessionFilterMenuModel.nodes(filterState), { menuOpen = false }) { n -> n.action?.let(::pick) }
                    }
                }
            } else {
                LargeTitleHeader("Sessions", collapsed = net.sitekings.hermeshq.ui.kit.rememberTitleCollapsed(sessionsList), subtitle = { net.sitekings.hermeshq.ui.GatewaySubtitle(model) }) {
                    Box {
                        HeaderCapsule(
                            filterLabel = SessionFilterWords.buttonLabel(filterState),
                            filterOn = SessionFilterWords.filterCount(filterState) > 0,
                            onFilter = { menuOpen = true }, onSearch = { searching = true },
                            onCompose = { if (bots.size <= 1) composeIn(model, center, ui, homeBot, null, onOpen) else composeOpen = true },
                        )
                        FilterSortMenu(menuOpen, SessionFilterMenuModel.nodes(filterState), { menuOpen = false }) { n -> n.action?.let(::pick) }
                        HQMenu(composeOpen, { composeOpen = false }, title = "New Chat With") {
                            bots.forEach { bot ->
                                HQMenuItem(bot.name, leading = { HeadView(Head.forBot(bot), 24.dp) }) {
                                    composeOpen = false; composeIn(model, center, ui, bot.profile, null, onOpen)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (place == SessionsPlace.List) {
                ControlsRow(
                    pills = prefs.pills, showPills = !noProjects, bots = bots, botFilter = botFilter, counts = counts, chip = chip,
                    onPills = {
                        center.setPrefs(prefs.withPills(it)); collapsed = emptySet(); opened = emptySet()
                        if (it == SessionPills.PROJECTS && chip == SessionStatusChip.NEW) chip = null
                    },
                    onBot = { center.setBotFilter(it) }, onChip = { chip = if (chip == it) null else it },
                )
                SessionFilterWords.stripText(filterState)?.let { text ->
                    FilterStrip(text) {
                        val next = SessionFilterApply.clearStrip(filterState)
                        center.setPrefs(next.prefs)
                    }
                }
        }

        val loading = state.loading && state.rows.isEmpty()
        when {
            loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { net.sitekings.hermeshq.ui.kit.ActivitySpinner() }
            state.rows.isEmpty() && state.error != null -> ErrorState(state.error!!) { model.refreshSessions() }
            searchesHere && query.isNotBlank() -> SearchResults(
                query = query,
                local = liveItems.filter { (botFilter == null || it.profile == botFilter) && inPage(it.cwd, it.profile) && SessionSearch.localMatch(it, query) },
                search = if (place is SessionsPlace.Project) search.copy(hits = search.hits.filter { h ->
                    state.rows.firstOrNull { it.id == h.sessionId && it.profile == h.profile }?.let { inPage(it.cwd, it.profile) } == true
                }) else search,
                botNames = botNames, bots = bots, onOpenItem = ::open,
                onOpenHit = { hit ->
                    val known = state.rows.firstOrNull { it.id == hit.sessionId && it.profile == hit.profile }
                    onOpen(known ?: SessionRow(hit.sessionId, hit.title, null, hit.source, hit.profile, hit.started ?: 0.0, hit.lastActive ?: 0.0, 0, null, false, false, false, "search"))
                },
            )
            else -> {
                val groups = when (val p = place) {
                    is SessionsPlace.Project -> SessionListPipeline.groups(input.copy(
                        prefs = prefs.copy(groupBy = SessionGroupBy.PROJECT, projectFilter = setOf(p.key),
                            sortBy = if (SessionListPipeline.isFlat(prefs)) net.sitekings.hermeshq.sessions.SessionSortBy.UPDATED else prefs.sortBy),
                        statusChip = pageChip, projects = if (entries.any { it.key == p.key }) entries else entries + net.sitekings.hermeshq.sessions.SessionProjectEntry(p.key, projectLabel(p.key, labels)),
                    ))
                    SessionsPlace.OtherApps -> SessionListPipeline.appSections(input)
                    SessionsPlace.List -> SessionListPipeline.groups(input)
                }
                val empty = groups.all { it.sessions.isEmpty() && it.id != SessionListPipeline.otherAppsId && !SessionListPipeline.isProject(it.id) && it.id != SessionListPipeline.pageId && !it.collapsed }
                if (empty && place == SessionsPlace.List) {
                    if (SessionFilterWords.filtersActive(filterState) || chip != null) NoMatches {
                        val next = SessionFilterApply.clear(filterState)
                        center.setPrefs(next.prefs); center.setBotFilter(null); chip = null
                    } else EmptyState("No Sessions Yet", "Chats you have with your bots show up here.")
                } else {
                    val detail = prefs.shownDetail
                    val showBot = botFilter == null && bots.size > 1
                    val byProject = prefs.groupBy == SessionGroupBy.PROJECT || place is SessionsPlace.Project
                    LazyColumn(Modifier.fillMaxSize().testTag("sessions.list"), state = sessionsList,
                        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = TabBarClearance)) {
                        // The list keeps its first visible row in place; this fixed top row keeps a list at the top at
                        // the top when Needs You or Working appears above Pinned.
                        item("top") { Spacer(Modifier.fillMaxWidth().height(1.dp)) }
                        sessionGroups(
                            groups = groups, place = place, labels = labels, names = names, colors = order.colors, botNames = botNames,
                            emojis = settings.projectLooks.mapNotNull { (k, v) -> v.emoji?.let { k to it } }.toMap(),
                            directory = prefs.groupBy == SessionGroupBy.PROJECT, onEdit = { reorderOpen = true },
                            onToggle = ::toggle,
                            onMore = { g -> expanded = if (g.expanded) expanded - g.id else expanded + g.id },
                            onProject = { key -> place = SessionsPlace.Project(key) },
                            onOtherApps = { place = SessionsPlace.OtherApps },
                            onSeeAll = { center.setPrefs(prefs.withPills(SessionPills.PROJECTS)) },
                            onNewInProject = { key -> composeIn(model, center, ui, botFilter ?: projectOwner(projects, key) ?: homeBot, key, onOpen) },
                            onCreateProject = if (noProjects) null else ({ pick(SessionFilterAction.NewProject) }),
                            page = PageControls(
                                switchTo = entries.filter { e -> (place as? SessionsPlace.Project)?.key != e.key }.map { it.key to it.displayName },
                                favorites = order.favorites.toSet(), chip = pageChip,
                                onSwitch = { key -> keepNew = emptySet(); pageChip = null; center.setPrFilter(key, null); place = SessionsPlace.Project(key) },
                                onFavorite = { key, on -> center.setFavorite(key, on) },
                                onChip = { pageChip = it }, onEdit = { reorderOpen = true },
                                coding = settings.codingProjects.filterValues { it }.keys, sorts = settings.projectSorts.mapValues { ProjectSort.of(it.value) },
                                repository = repos.available,
                                onSettings = { key -> sheet = ProjectSheet.Settings(key) },
                                onCoding = { key, on -> center.setCodingProject(key, on) },
                                onSort = { key, sort -> center.setProjectSort(key, sort) },
                                onRepository = { key -> sheet = ProjectSheet.Repository(key) },
                                onFiles = { key -> sheet = ProjectSheet.Files(key, botFilter ?: projectOwner(projects, key) ?: homeBot) },
                                prCounts = (place as? SessionsPlace.Project)?.key?.takeIf { settings.coding(it) }?.let { k ->
                                    net.sitekings.hermeshq.sessions.PullRequestCard.counts(
                                        (liveItems + archivedItems).filter { SessionProjects.key(it.cwd, it.profile, projects) == k }
                                            .distinctBy { SessionListPipeline.key(it) }
                                            .map { pullRequests[net.sitekings.hermeshq.sessions.PullRequests.key(it.profile, it.id)] })
                                },
                                prPicked = prFilter?.takeIf { (k, _) -> (place as? SessionsPlace.Project)?.key == k }?.second,
                                prUnsupported = center.prRouteUnsupported,
                                onPrPick = { key, st -> center.setPrFilter(key, if (prFilter == key to st) null else st) },
                            ),
                        ) { it ->
                            val row = it.row
                            val head = model.botFor(it.profile)?.let { b -> Head.forBot(b) } ?: Head.default(it.profile)
                            val projectKey = SessionProjects.key(it.cwd, it.profile, projects)
                            val projectName = if (!byProject && projectKey != SessionProjects.homeKey) projectLabel(projectKey, names) else null
                            val botName = if (showBot) botNames[it.profile] ?: RosterRules.readableProfile(it.profile) else null
                            if (row == null) return@sessionGroups
                            SessionRowMenu(
                                model, row,
                                onMove = if (noProjects) null else ({ moveFor = row }),
                                onInfo = { infoFor = row },
                            ) { openMenu, perform ->
                                SwipeRow(
                                    row.unread, row.pinned, row.archived, row.displayTitle, onMore = openMenu,
                                    onAction = { action ->
                                        if (action == SessionMenuItem.ARCHIVE && row.archived) ui.run("Couldn’t Unarchive Chat") { center.unarchive(row) }
                                        else perform(action)
                                    },
                                ) {
                                    val rowPr = pullRequests[net.sitekings.hermeshq.sessions.PullRequests.key(it.profile, it.id)]?.takeIf { _ -> center.isCoding(it.cwd, it.profile) }
                                    SessionRowLine(it, head, botName, projectName, detail, prefs.botFaces || !prefs.recentRows, onClick = { open(it) }, onLongClick = openMenu,
                                        rowColor = Color.Transparent,
                                        pr = rowPr, onPr = rowPr?.takeIf { p -> p.drawsMark }?.let { { prCard = row to net.sitekings.hermeshq.sessions.PullRequestCard.Focus.Lead } })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    infoFor?.let { row ->
        var usage by remember(row.id) { mutableStateOf<SessionUsage?>(null) }
        var loadingUsage by remember(row.id) { mutableStateOf(true) }
        LaunchedEffect(row.id) { usage = center.usage(row); loadingUsage = false }
        val rows = SessionInfoRows.rows(
            SessionInfoSource(
                usage = usage, rowModel = row.model, cwd = row.cwd, gitBranch = row.gitBranch, actualCostUsd = row.actualCostUsd,
                estimatedCostUsd = row.estimatedCostUsd, messageCount = row.messageCount, source = row.source, handoffPlatform = row.handoffPlatform,
                profile = row.profile, sessionId = row.id, gateway = center.gatewayLabel(),
                gatewayNote = if (model.connection != null) "Connected" else "Offline",
            ),
            botName = { botNames[it] ?: it },
        )
        val infoPr = if (center.isCoding(row.cwd, row.profile)) pullRequests[net.sitekings.hermeshq.sessions.PullRequests.key(row.profile, row.id)]
            ?: net.sitekings.hermeshq.sessions.PrStatus(net.sitekings.hermeshq.sessions.PrStatus.State.UNKNOWN) else null
        ChatInfoSheet(row.displayTitle, rows, loadingUsage, onCopy = { ui.copy(it) }, onDismiss = { infoFor = null },
            pullRequests = net.sitekings.hermeshq.sessions.PullRequestCard.infoRows(infoPr),
            onPullRequest = { focus -> infoFor = null; prCard = row to focus })
    }

    prCard?.let { (row, focus) ->
        val k = net.sitekings.hermeshq.sessions.PullRequests.key(row.profile, row.id)
        val status = pullRequests[k] ?: net.sitekings.hermeshq.sessions.PrStatus(net.sitekings.hermeshq.sessions.PrStatus.State.UNKNOWN)
        val owner = botNames[row.profile] ?: RosterRules.readableProfile(row.profile)
        val projectKey = SessionProjects.key(row.cwd, row.profile, projects)
        val chat = PrCardChat(row.profile, row.id, row.displayTitle, owner, working = row.liveId { it in running } != null)
        androidx.compose.runtime.key(k, focus) {
            PullRequestCardSheet(
                status, chat, onDismiss = { prCard = null }, focus = focus,
                // Opens the chat, then the confirmed words go through its own send (queued while a reply runs).
                send = { words -> onOpen(row); runCatching { model.chat(row.id, row.profile, row.displayTitle).send(words) } },
                fetch = { manual -> center.pullRequestDetail(row.profile, row.id, manual) },
                onMarkClosed = if (repos.list != null) ({ closed -> center.setPrClosed(row.profile, row.id, closed) }) else null,
                onOpenChat = { onOpen(row) },
                onRepository = if (repos.available && projectKey != SessionProjects.homeKey) ({ sheet = ProjectSheet.Repository(projectKey) }) else null,
            )
        }
    }

    moveFor?.let { row ->
        val own = projects[row.profile].orEmpty()
        val current = SessionProjects.key(row.cwd, row.profile, projects)
        MoveToProjectDialog(
            chatTitle = row.displayTitle, from = projectLabel(current, labels),
            projects = own.map { SessionProjects.key(it, row.profile) to it.label }, currentKey = current, colors = order.colors,
            onNewProject = { moveFor = null; newProjectFor = row.profile + "\u0000" + row.id },
            onDismiss = { moveFor = null },
        ) { key ->
            moveFor = null
            val project = own.firstOrNull { SessionProjects.key(it, row.profile) == key } ?: return@MoveToProjectDialog
            ui.run("Couldn’t Move Chat") {
                center.moveToProject(row, project)
                scope.launch { ui.snackbar.showSnackbar("Moved to ${project.label}") }
            }
        }
    }

    if (reorderOpen) {
        val items = reorderItems(input, entries, names, order, center::canDelete)
        ReorderProjectsSheet(
            items = items, favorites = order.favorites.toSet(), custom = order.order.isNotEmpty(),
            onOrder = { keys -> center.setProjectOrder(keys) },
            onFavorite = { key, on -> center.setFavorite(key, on) },
            onDefault = { center.setProjectOrder(emptyList()) },
            onDelete = { item -> reorderOpen = false; ui.run("Couldn’t Remove Saved Project") {
                center.deleteProject(item.key)
                scope.launch { ui.snackbar.showSnackbar("Removed ${item.title}") }
            } },
        ) { reorderOpen = false }
    }

    newProjectFor?.let { target ->
        val (profile, chatId) = target.split("\u0000").let { it[0] to it.getOrNull(1) }
        NewProjectDialog(botNames[profile]?.takeIf { bots.size > 1 }, onDismiss = { newProjectFor = null }) { name, folder ->
            newProjectFor = null
            ui.run("Couldn’t Create Project") {
                val made = center.createProject(name, folder, profile)
                val row = chatId?.let { id -> state.rows.firstOrNull { it.id == id && it.profile == profile } }
                if (row != null) {
                    center.moveToProject(row, made)
                    scope.launch { ui.snackbar.showSnackbar("Moved to ${made.label}") }
                }
                center.refreshProjects(profiles)
            }
        }
    }
}

/**
 * Edit's items (upstream `groupOrderItems`): the projects as the Projects side lists them, then every other saved
 * project, laid out by the saved order.
 */
private fun reorderItems(
    input: SessionListInput,
    entries: List<net.sitekings.hermeshq.sessions.SessionProjectEntry>,
    names: Map<String, String>,
    order: SessionsCenter.ProjectOrder,
    canDelete: (String) -> Boolean,
): List<ReorderItem> {
    val shown = SessionListPipeline.groups(input.copy(prefs = input.prefs.copy(groupBy = SessionGroupBy.PROJECT), statusChip = null))
        .mapNotNull { SessionListPipeline.projectKey(it.id) }
    val all = entries.map { it.key }
    val keys = shown + all.filter { it !in shown }
    return net.sitekings.hermeshq.sessions.SessionManualOrder.ordered(keys, { it }, order.order).map { k ->
        val home = k == SessionProjects.homeKey
        ReorderItem(k, projectLabel(k, names), home, !home && canDelete(k), order.colors[k])
    }
}

/** Which bot owns a project key (the first whose projects hold it). */
private fun projectOwner(projects: Map<String, List<net.sitekings.hermeshq.sessions.SessionProject>>, key: String): String? =
    projects.entries.firstOrNull { (profile, list) -> list.any { SessionProjects.key(it, profile) == key } }?.key

/** Compose: a new chat with the bot (in the project's folder when on a project), opened at once. */
private fun composeIn(model: AppModel, center: SessionsCenter, ui: net.sitekings.hermeshq.ui.menus.ActionUi, profile: String, projectKey: String?, onOpen: (SessionRow) -> Unit) {
    ui.run("Couldn’t Start a New Chat", once = "new:$profile") {
        val project = projectKey?.let { k -> center.projects.value[profile]?.firstOrNull { SessionProjects.key(it, profile) == k } }
        val id = center.newChatIn(profile, project)
        onOpen(SessionRow(id, "New Chat", null, null, profile, 0.0, 0.0, 0, null, false, false, false, "new", cwd = project?.root))
    }
}

/** The groups as rows: titled sections that fold, project rows, the Other Apps row, Show More. */
private fun LazyListScope.sessionGroups(
    groups: List<SessionGroup>,
    place: SessionsPlace,
    labels: Map<String, String>,
    names: Map<String, String>,
    colors: Map<String, Int>,
    botNames: Map<String, String>,
    emojis: Map<String, String>,
    directory: Boolean,
    onEdit: () -> Unit,
    onToggle: (SessionGroup) -> Unit,
    onMore: (SessionGroup) -> Unit,
    onProject: (String) -> Unit,
    onOtherApps: () -> Unit,
    onSeeAll: () -> Unit,
    onNewInProject: (String) -> Unit,
    onCreateProject: (() -> Unit)?,
    page: PageControls,
    row: @Composable (SessionItem) -> Unit,
) {
    val lastProject = groups.lastOrNull { SessionListPipeline.isProject(it.id) }?.id
    var projectsHeader = false
    for (g in groups) {
        when {
            g.id == SessionListPipeline.otherAppsId -> item("g-" + g.id) {
                SessionCardPart(true, true) { OtherAppsLine(g.total, g.platforms.joinToString(", ") { ChatSource.folderLabel(it) }, g.waiting, onOtherApps) }
            }
            g.id == SessionListPipeline.pageId -> item("g-page") {
                Box(Modifier.fillMaxWidth().padding(top = 10.dp).workspaceCard()) {
                    ProjectPageHeader(g, names, colors, emojis, page) { onNewInProject(g.pageKey ?: SessionProjects.homeKey) }
                }
            }
            SessionListPipeline.isProject(g.id) && place == SessionsPlace.List -> {
                val key = SessionListPipeline.projectKey(g.id) ?: continue
                val home = key == SessionProjects.homeKey
                val startsCard = !projectsHeader && !directory && home
                if (!projectsHeader) {
                    projectsHeader = true
                    val count = if (directory) groups.count { SessionListPipeline.isProject(it.id) } else null
                    if (directory || !home) item("h-projects") {
                        SessionCardPart(true, false) {
                            ProjectsCaption(count, if (directory) "Edit" else "See All", if (directory) onEdit else onSeeAll,
                                onCreate = if (directory) onCreateProject else null)
                        }
                    }
                }
                item("g-" + g.id) {
                    SessionCardPart(startsCard, g.id == lastProject) {
                        ProjectDirectoryRow(
                            key = key, title = if (home) SessionProjects.homeLabel else projectLabel(key, names),
                            home = home, color = colors[key], status = ProjectRowWords.status(g), state = g.digestState,
                            preview = ProjectRowWords.preview(g, home),
                            favorite = g.favorite, onClick = { onProject(key) }, onNewChat = { onNewInProject(key) }, emoji = emojis[key], working = g.busy > 0,
                        )
                    }
                }
            }
            g.title.isEmpty() -> itemsIndexed(g.sessions, key = { _, s -> "r-" + g.id + "/" + SessionListPipeline.key(s) }) { i, s ->
                SessionCardPart(i == 0, i == g.sessions.lastIndex) { row(s) }
            }
            else -> {
                val folds = SessionListPipeline.folds(g) || g.source != null
                val footer = g.more > 0 || g.expanded
                item("g-" + g.id) {
                    SessionCardPart(true, g.sessions.isEmpty() && !footer) {
                        GroupHeader(g.title, g.total, if (folds) !g.collapsed else null, working = g.title == "Working" && g.sessions.isNotEmpty(),
                            onClick = if (folds) ({ onToggle(g) }) else null)
                    }
                }
                itemsIndexed(g.sessions, key = { _, s -> "r-" + g.id + "/" + SessionListPipeline.key(s) }) { i, s ->
                    SessionCardPart(false, i == g.sessions.lastIndex && !footer) { row(s) }
                }
                if (footer) item("m-" + g.id) {
                    SessionCardPart(false, true) {
                        Text(SessionRowWords.showMoreLabel(g.more), style = HQType.subheadline, color = HQColors.tintText,
                            modifier = Modifier.fillMaxWidth().tap { onMore(g) }.padding(start = 60.dp, top = 8.dp, bottom = 8.dp))
                    }
                }
            }
        }
    }
}

/** The header capsule: Filter & Sort (filled while a filter is on), Search, Compose. */
@Composable
private fun HeaderCapsule(filterLabel: String, filterOn: Boolean, onFilter: () -> Unit, onSearch: () -> Unit, onCompose: () -> Unit) {
    ListActions {
        listOf(Triple(Icons.Rounded.FilterList, filterLabel, onFilter), Triple(Icons.Rounded.Search, "Search", onSearch), Triple(Icons.Outlined.EditNote, "New Chat", onCompose))
            .forEachIndexed { i, (icon, label, action) ->
                val on = i == 0 && filterOn
                Box(
                    Modifier.size(44.dp).clip(CircleShape).let { if (on) it.background(HQColors.tint) else it }.tap(onClick = action).testTag("sessions.header.$i"),
                    Alignment.Center,
                ) { Icon(icon, label, tint = if (on) Color.White else HQColors.label, modifier = Modifier.size(25.dp)) }
            }
    }
}

/**
 * Under the title (owner's screenshots, upstream `iosPrimaryBar`): on Chats, Chats | Projects with their icons, then
 * "All Bots ⌄" and "● N New" on the same line; on Projects, the two words alone, with the bot picker only while a bot is
 * picked (a project's row says what is new in it). Work and Needs You stay only while one is picked, to clear it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ControlsRow(
    pills: SessionPills,
    showPills: Boolean,
    bots: List<net.sitekings.hermeshq.model.Bot>,
    botFilter: String?,
    counts: Map<SessionStatusChip, Int>,
    chip: SessionStatusChip?,
    onPills: (SessionPills) -> Unit,
    onBot: (String?) -> Unit,
    onChip: (SessionStatusChip) -> Unit,
) {
    val projectsSide = showPills && pills == SessionPills.PROJECTS
    val segments: @Composable () -> Unit = {
        if (showPills) Row(Modifier.height(34.dp).listCapsule(2.dp).padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
            Segment("Chats", Icons.Outlined.Forum.takeIf { !projectsSide }, pills == SessionPills.BOTS) { onPills(SessionPills.BOTS) }
            Segment("Projects", Icons.Outlined.Folder.takeIf { !projectsSide }, pills == SessionPills.PROJECTS) { onPills(SessionPills.PROJECTS) }
        }
    }
    val botPicker: @Composable () -> Unit = {
        if (bots.size > 1 && (!projectsSide || botFilter != null)) Box(Modifier.widthIn(max = 160.dp)) {
            var open by remember { mutableStateOf(false) }
            val name = botFilter?.let { p -> bots.firstOrNull { it.profile == p }?.name ?: p } ?: "All Bots"
            Capsule(Modifier.testTag("sessions.bots"), onClick = { open = true }) {
                botFilter?.let { p -> bots.firstOrNull { it.profile == p }?.let { HeadView(Head.forBot(it), 20.dp); Spacer(Modifier.width(6.dp)) } }
                Text(name, style = PillText, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Rounded.KeyboardArrowDown, null, tint = HQColors.label2, modifier = Modifier.size(16.dp))
            }
            HQMenu(open, { open = false }) {
                HQMenuItem("All Bots", Icons.Rounded.Forum, checked = botFilter == null) { open = false; onBot(null) }
                HQMenuDivider()
                bots.forEach { bot ->
                    HQMenuItem(bot.name, leading = { HeadView(Head.forBot(bot), 24.dp) }, checked = botFilter == bot.profile) { open = false; onBot(bot.profile) }
                }
            }
        }
    }
    val shownChips = listOf(SessionStatusChip.NEEDS_YOU, SessionStatusChip.NEW, SessionStatusChip.WORKING)
        .filter { c -> chip == c || (!projectsSide && c == SessionStatusChip.NEW && (counts[c] ?: 0) > 0) }
    val chips: @Composable (List<SessionStatusChip>) -> Unit = { list ->
        list.forEach { c ->
            val n = counts[c] ?: 0
            val on = chip == c
            val label = when (c) { SessionStatusChip.NEEDS_YOU -> "$n Needs You"; SessionStatusChip.NEW -> "$n New"; else -> "$n Work" }
            Capsule(Modifier.testTag("sessions.chip.${c.name.lowercase()}"), selected = on, onClick = { onChip(c) }) {
                when (c) {
                    SessionStatusChip.WORKING -> WorkingRing(12.dp, color = if (on) Color.White else HQColors.label2)
                    else -> Box(Modifier.size(7.dp).clip(CircleShape).background(if (on) Color.White else if (c == SessionStatusChip.NEW) UnreadBlue else HQColors.orange))
                }
                Spacer(Modifier.width(6.dp))
                Text(label, style = PillText, color = if (on) Color.White else HQColors.label, maxLines = 1)
            }
        }
    }
    val spacing = Arrangement.spacedBy(8.dp)
    // The phone's run (upstream SessionsHeaderView `iosPrimaryBar`): Chats | Projects at the left, All Bots ⌄ and
    // "● N New" at the right of the same line; Needs You and Work on the line under it.
    val first = if (projectsSide) emptyList() else shownChips.filter { it == SessionStatusChip.NEW }
    val second = shownChips - first.toSet()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("sessions.controls"), verticalArrangement = spacing) {
        // Wrap whole controls rather than squeezing the last chip down to its count.
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = spacing, verticalArrangement = spacing) {
            segments()
            botPicker()
            chips(first)
        }
        if (second.isNotEmpty()) Row(horizontalArrangement = spacing) { chips(second) }
    }
}

/** The pills' words (upstream `SessionPill`: subheadline, medium). */
private val PillText = HQType.subheadline.copy(fontWeight = FontWeight.Medium)

@Composable
private fun Segment(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.height(30.dp).clip(CircleShape).let {
            if (!on) it else if (net.sitekings.hermeshq.ui.LocalHQDark.current) it.background(HQColors.tint.copy(alpha = 0.62f))
            else it.background(HQColors.tint)
        }.tap(onClick = onClick).padding(horizontal = 10.dp)
            .testTag("sessions.pills.${label.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = if (on) Color.White else HQColors.label2, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(label, style = PillText, color = if (on) Color.White else HQColors.label, maxLines = 1)
    }
}

@Composable
private fun Capsule(modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        modifier.height(34.dp).let { if (selected) it.clip(CircleShape).background(HQColors.tint) else it.listCapsule(2.dp) }
            .tap(onClick = onClick).padding(start = 12.dp, end = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

/** The active filters in one tappable line; tapping clears them (the chip's bot stays). */
@Composable
private fun FilterStrip(text: String, onClear: () -> Unit) {
    Row(
        Modifier.padding(start = 16.dp, top = 6.dp).height(32.dp).clip(CircleShape).background(HQColors.fill3).tap(onClick = onClear)
            .padding(horizontal = 12.dp).testTag("sessions.strip"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.FilterList, null, tint = HQColors.tintText, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = HQType.subheadline, color = HQColors.tintText)
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Rounded.Close, "Clear Filters", tint = HQColors.label2, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun NoMatches(onClear: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("No Matching Chats", style = HQType.title3, color = HQColors.label)
        Text("No chats match these filters.", style = HQType.body, color = HQColors.label2, modifier = Modifier.padding(top = 6.dp))
        Text("Clear Filters", style = HQType.body, color = HQColors.tintText, modifier = Modifier.padding(top = 14.dp).tap(onClick = onClear))
    }
}

/** A page's bar: a round Back and the page's name. */
@Composable
private fun PageBar(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassCircleButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", onClick = onBack)
        Text(title, style = HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
        Spacer(Modifier.width(44.dp))
    }
}

/** A project page's bar (owner's screenshot): a glass "‹ Projects" capsule at the left, the page's capsule at the right. */
@Composable
private fun ProjectPageBar(onBack: () -> Unit, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.height(44.dp).glass(CircleShape).tap(onClick = onBack).padding(start = 8.dp, end = 16.dp).testTag("sessions.page.back")
                .semantics { contentDescription = "Back to Projects" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, null, tint = HQColors.label, modifier = Modifier.padding(start = 6.dp).size(20.dp))
            Text("Projects", style = HQType.body, color = HQColors.label, maxLines = 1)
        }
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

/** What a project page's header can do beyond showing itself: switch project, star it, filter by status, edit. */
internal data class PageControls(
    /** The other projects the name's ⌄ switches to (key, name). */
    val switchTo: List<Pair<String, String>> = emptyList(),
    val favorites: Set<String> = emptySet(),
    val chip: SessionStatusChip? = null,
    val onSwitch: (String) -> Unit = {},
    val onFavorite: (String, Boolean) -> Unit = { _, _ -> },
    val onChip: (SessionStatusChip?) -> Unit = {},
    val onEdit: () -> Unit = {},
    /** [project-menu] ⋯ › Coding Project, Sort, Repository…, Project Settings…, Files (upstream `ProjectPage.moreMenu`). */
    val coding: Set<String> = emptySet(),
    val sorts: Map<String, ProjectSort> = emptyMap(),
    /** The gateway keeps linked repositories (or its read failed and Repository… may retry it). */
    val repository: Boolean = false,
    val onSettings: (String) -> Unit = {},
    val onCoding: (String, Boolean) -> Unit = { _, _ -> },
    val onSort: (String, ProjectSort) -> Unit = { _, _ -> },
    val onRepository: (String) -> Unit = {},
    val onFiles: (String) -> Unit = {},
    /** [pr-buckets] A coding project's chats by pull request state (null: not a coding project page). */
    val prCounts: Map<net.sitekings.hermeshq.sessions.PrStatus.State, Int>? = null,
    val prPicked: net.sitekings.hermeshq.sessions.PrStatus.State? = null,
    /** The gateway has no `pr-status` route: the header says the add-on is needed. */
    val prUnsupported: Boolean = false,
    val onPrPick: (String, net.sitekings.hermeshq.sessions.PrStatus.State) -> Unit = { _, _ -> },
)

/**
 * A project page's top (owner's screenshot, upstream `ProjectPageHeader`): its tile, its name (a ⌄ switches to another
 * project), the star and ⋯; under them the working folder as people write it with ⓘ (a tap shows the exact path), and
 * at the right "12 open chats", a menu that shows only what needs you, is new or is working.
 */
@Composable
private fun ProjectPageHeader(g: SessionGroup, names: Map<String, String>, colors: Map<String, Int>, emojis: Map<String, String>, controls: PageControls, onNewChat: () -> Unit) {
    val key = g.pageKey ?: SessionProjects.homeKey
    val home = key == SessionProjects.homeKey
    val name = projectLabel(key, names)
    val folder = key.takeIf { !home && (it.startsWith("/") || it.startsWith("~")) }
    var details by remember { mutableStateOf(false) }
    var switching by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var filtering by remember { mutableStateOf(false) }
    val favorite = key in controls.favorites
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp).testTag("sessions.page")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProjectTile(key, home, 40.dp, colors[key], name = name, emoji = emojis[key])
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                Row(
                    Modifier.let { if (controls.switchTo.isNotEmpty()) it.tap { switching = true } else it }.testTag("sessions.page.switch"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(name, style = HQType.title3.copy(fontWeight = FontWeight.Bold), color = HQColors.label, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (controls.switchTo.isNotEmpty()) Icon(Icons.Rounded.KeyboardArrowDown, "Switch Project", tint = HQColors.label2,
                        modifier = Modifier.padding(start = 4.dp).size(20.dp))
                }
                HQMenu(switching, { switching = false }, title = "Switch Project") {
                    controls.switchTo.forEach { (k, label) -> HQMenuItem(label) { switching = false; controls.onSwitch(k) } }
                }
            }
            if (!home) Box(Modifier.size(44.dp).tap { controls.onFavorite(key, !favorite) }.testTag("sessions.page.favorite"), Alignment.Center) {
                Icon(if (favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (favorite) "Remove from Favorites" else "Add to Favorites",
                    tint = HQColors.label2, modifier = Modifier.size(24.dp))
            }
            Box {
                Box(Modifier.size(44.dp).tap { more = true }.testTag("sessions.page.more"), Alignment.Center) {
                    Icon(Icons.Rounded.MoreHoriz, "Actions for $name", tint = HQColors.label2, modifier = Modifier.size(24.dp))
                }
                HQMenu(more, { more = false }) {
                    HQMenuItem("New Chat", Icons.Outlined.Edit) { more = false; onNewChat() }
                    if (folder != null) {
                        HQMenuItem("Files", Icons.Outlined.Folder) { more = false; controls.onFiles(key) }
                        HQMenuItem("Folder Details", Icons.Outlined.Info) { more = false; details = true }
                    }
                    HQMenuDivider()
                    HQMenuItem("Project Settings…", Icons.Outlined.Settings) { more = false; controls.onSettings(key) }
                    val coding = key in controls.coding
                    if (!home) HQMenuItem("Coding Project", Icons.Outlined.Code, checked = coding) { more = false; controls.onCoding(key, !coding) }
                    val sort = controls.sorts[key] ?: ProjectSort.NEEDS_ME_FIRST
                    HQSubmenu("Sort", Icons.AutoMirrored.Rounded.Sort, value = sort.title) {
                        ProjectSort.entries.forEach { s -> HQMenuItem(s.title, checked = s == sort) { more = false; controls.onSort(key, s) } }
                    }
                    if (!home && coding && controls.repository) HQMenuItem("Repository…", Icons.Outlined.AccountTree) { more = false; controls.onRepository(key) }
                    HQMenuDivider()
                    HQMenuItem("Reorder Projects") { more = false; controls.onEdit() }
                }
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f, fill = false).let { if (folder != null) it.tap { details = true } else it }.testTag("sessions.page.folder"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (home) "Chats in no project" else folder?.let(::shortFolder) ?: "Working folder unavailable",
                    style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                if (folder != null) Icon(Icons.Outlined.Info, "Folder Details", tint = HQColors.label2, modifier = Modifier.padding(start = 6.dp).size(17.dp))
            }
            Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
            val choices = listOf(
                Triple(SessionStatusChip.NEEDS_YOU, "Needs You", g.needs), Triple(SessionStatusChip.NEW, "New", g.ready),
                Triple(SessionStatusChip.WORKING, "Working", g.busy),
            )
            val picked = choices.firstOrNull { it.first == controls.chip }
            val words = picked?.let { "${it.second} (${it.third})" } ?: ProjectRowWords.openChats(g.total)
            if (controls.chip != null || choices.any { it.third > 0 }) Box {
                Row(Modifier.tap { filtering = true }.padding(vertical = 8.dp).testTag("sessions.page.place"), verticalAlignment = Alignment.CenterVertically) {
                    Text(words, style = HQType.footnote, color = if (picked != null) HQColors.tintText else HQColors.label2, maxLines = 1)
                    Icon(Icons.Rounded.KeyboardArrowDown, "Filter chats by status", tint = if (picked != null) HQColors.tintText else HQColors.label2,
                        modifier = Modifier.padding(start = 2.dp).size(16.dp))
                }
                HQMenu(filtering, { filtering = false }) {
                    if (picked != null) { HQMenuItem("Show All Chats") { filtering = false; controls.onChip(null) }; HQMenuDivider() }
                    choices.forEach { (chip, label, n) ->
                        HQMenuItem("$label ($n)", checked = chip == controls.chip, enabled = n > 0 || chip == controls.chip) {
                            filtering = false; controls.onChip(if (chip == controls.chip) null else chip)
                        }
                    }
                }
            } else if (g.total > 0) Text(words, style = HQType.footnote, color = HQColors.label2, maxLines = 1, modifier = Modifier.testTag("sessions.page.place"))
        }
        controls.prCounts?.let { counts ->
            if (controls.prUnsupported) Text("Pull request tracking needs the HQ add-on.", style = HQType.footnote, color = HQColors.label2,
                modifier = Modifier.padding(vertical = 4.dp).testTag("sessions.page.prHealth"))
            else PrCountsLine(counts, controls.prPicked) { st -> controls.onPrPick(key, st) }
        }
        if (g.total == 0) Column(Modifier.padding(vertical = 8.dp)) {
            Text(if (g.verifiedEmpty) "No chats yet" else "No recent chats", style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label)
            Text(if (g.verifiedEmpty) "Tap New Chat at the top right to start a chat." else "Search this project for older chats.",
                style = HQType.footnote, color = HQColors.label2)
        }
    }
    if (details && folder != null) {
        val ui = LocalActionUi.current
        HQAlertDialog(
            onDismissRequest = { details = false },
            title = { Text(name) },
            text = { Text("Working folder\n$folder") },
            confirmButton = { HQAlertButton(onClick = { details = false; ui.copy(folder) }) { Text("Copy Path") } },
            dismissButton = { HQAlertButton(onClick = { details = false }) { Text("Done") } },
        )
    }
}

/**
 * [pr-buckets] A coding project's count line (upstream `ProjectPageHeader.pullRequestCounts`): each state's mark and
 * how many chats are under it; a tap shows only those chats, and the picked state says its name in a ring ("58 Merged").
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun PrCountsLine(counts: Map<net.sitekings.hermeshq.sessions.PrStatus.State, Int>, picked: net.sitekings.hermeshq.sessions.PrStatus.State?, onPick: (net.sitekings.hermeshq.sessions.PrStatus.State) -> Unit) {
    val states = net.sitekings.hermeshq.sessions.PullRequestCard.shownStates(counts, picked)
    if (states.isEmpty()) return
    val tint = HQColors.tint
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().testTag("sessions.page.prCounts"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        states.forEach { st ->
            val n = counts[st] ?: 0
            val on = st == picked
            Row(
                Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(50))
                    .let { if (on) it.border(1.5.dp, tint, RoundedCornerShape(50)) else it }
                    .tap { onPick(st) }.padding(horizontal = if (on) 8.dp else 4.dp)
                    .semantics { contentDescription = net.sitekings.hermeshq.sessions.PullRequestCard.spokenCount(st, n) + if (on) ", selected" else "" }
                    .testTag("sessions.page.pr.${st.raw}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PrGlyph(st, 14.dp)
                Spacer(Modifier.width(4.dp))
                Text(if (on) "$n ${net.sitekings.hermeshq.sessions.PullRequestCard.stateWord(st)}" else "$n",
                    style = HQType.caption1.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"), color = HQColors.label, maxLines = 1)
            }
        }
    }
}

/** A folder as people write it: a home folder as "~" (upstream `ProjectPageHeader.shortFolder`). */
internal fun shortFolder(path: String): String {
    val parts = path.split('/').filter { it.isNotEmpty() }
    return if ((path.startsWith("/Users/") || path.startsWith("/home/")) && parts.size >= 2) (listOf("~") + parts.drop(2)).joinToString("/") else path
}

/** Search: the loaded chats that match as you type, then the gateway's full-text hits with the match marked. */
@Composable
private fun SearchResults(
    query: String,
    local: List<SessionItem>,
    search: SessionsCenter.Search,
    botNames: Map<String, String>,
    bots: List<net.sitekings.hermeshq.model.Bot>,
    onOpenItem: (SessionItem) -> Unit,
    onOpenHit: (net.sitekings.hermeshq.sessions.SessionSearchHit) -> Unit,
) {
    if (query.trim().length < 2) {
        EmptyState("Search Chats", "Type at least two letters to search every message.")
        return
    }
    val localKeys = local.map { it.profile + "/" + it.id }.toSet()
    val hits = search.hits.filter { (it.profile + "/" + it.sessionId) !in localKeys || it.snippet.isNotBlank() }
    LazyColumn(Modifier.fillMaxSize().testTag("sessions.search"), contentPadding = PaddingValues(bottom = TabBarClearance)) {
        if (local.isNotEmpty()) {
            item("h-local") { GroupHeader("Chats", local.size, null, onClick = null) }
            items(local, key = { "l-" + it.profile + "/" + it.id }) { s ->
                val bot = bots.firstOrNull { it.profile == s.profile }
                HitLine(SessionListPipeline.displayTitle(s), null, query, botNames[s.profile], bot?.let { Head.forBot(it) } ?: Head.default(s.profile),
                    RosterRules.listTime(((s.lastActive ?: 0.0) * 1000).toLong())) { onOpenItem(s) }
            }
        }
        if (hits.isNotEmpty()) {
            item("h-hits") { GroupHeader("Messages", hits.size, null, onClick = null) }
            items(hits, key = { "s-" + it.profile + "/" + it.sessionId }) { h ->
                val bot = bots.firstOrNull { it.profile == h.profile }
                HitLine(h.title?.trim()?.takeIf { it.isNotEmpty() } ?: "Untitled Chat", SessionSearch.matchSnippet(h.snippet, query), query,
                    botNames[h.profile], bot?.let { Head.forBot(it) } ?: Head.default(h.profile),
                    RosterRules.listTime(((h.lastActive ?: h.started ?: 0.0) * 1000).toLong())) { onOpenHit(h) }
            }
        }
        item("status") {
            val words = when {
                search.searching -> "Searching…"
                search.failed -> "Couldn’t search messages. Only loaded chats were searched."
                search.answered && hits.isEmpty() && local.isEmpty() -> "No Results"
                else -> null
            }
            words?.let { Text(it, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.fillMaxWidth().padding(24.dp)) }
        }
    }
}

@Composable
private fun HitLine(title: String, snippet: String?, query: String, botName: String?, head: Head, time: String, onClick: () -> Unit) {
    val tint = HQColors.tintText
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(start = 20.dp, end = 20.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.Top) {
        HeadView(head, 26.dp, Modifier.padding(top = 1.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(highlight(title, query, tint), style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(time, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(start = 8.dp))
            }
            if (snippet != null) Text(
                buildAnnotatedString {
                    SessionSearch.parts(snippet).forEach { (text, match) ->
                        if (match) withStyle(SpanStyle(color = tint, fontWeight = FontWeight.SemiBold, background = tint.copy(alpha = 0.12f))) { append(text) } else append(text)
                    }
                },
                style = HQType.subheadline, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp),
            )
            botName?.let { Text(it, style = HQType.footnote, color = HQColors.label3, modifier = Modifier.padding(top = 2.dp)) }
        }
    }
}

/** The query's words marked in a title. */
private fun highlight(text: String, query: String, tint: Color) = buildAnnotatedString {
    val words = query.lowercase().split(Regex("\\s+")).filter { it.length > 1 }
    val lower = text.lowercase()
    val marks = BooleanArray(text.length)
    for (w in words) { var at = lower.indexOf(w); while (at >= 0) { for (i in at until minOf(text.length, at + w.length)) marks[i] = true; at = lower.indexOf(w, at + w.length) } }
    var i = 0
    while (i < text.length) {
        val m = marks[i]; var j = i
        while (j < text.length && marks[j] == m) j++
        if (m) withStyle(SpanStyle(color = tint, fontWeight = FontWeight.SemiBold)) { append(text.substring(i, j)) } else append(text.substring(i, j))
        i = j
    }
}

