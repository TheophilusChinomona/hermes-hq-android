package net.sitekings.hermeshq.ui.more
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.AutoAwesome
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQSheet

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.more.CommandCenterApi
import net.sitekings.hermeshq.more.GatewayStatusReport
import net.sitekings.hermeshq.more.MoreState
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.QuickTile
import net.sitekings.hermeshq.more.QuickTileGrid
import net.sitekings.hermeshq.more.QuickTileList
import net.sitekings.hermeshq.more.QuickTileRules
import net.sitekings.hermeshq.more.SpawnStatus
import net.sitekings.hermeshq.more.SpawnTree
import net.sitekings.hermeshq.more.TileKind
import net.sitekings.hermeshq.more.TileSize
import net.sitekings.hermeshq.more.UsageReport
import net.sitekings.hermeshq.pages.jobs.JobWords
import net.sitekings.hermeshq.pages.jobs.JobsStore
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap

/** Favorites' list per gateway account (upstream `QuickTileStore`, key `hq.quickActions.<account>`). */
object FavoritesStore {
    private fun prefs(c: Context) = c.getSharedPreferences("favorites", Context.MODE_PRIVATE)
    fun key(account: String) = "hqn.quickActions.$account"
    fun load(c: Context, account: String): QuickTileList? = QuickTileList.decode(prefs(c).getString(key(account), null))
    fun save(c: Context, account: String, list: QuickTileList) { prefs(c).edit().putString(key(account), list.encode()).apply() }
}

private val CELL = 92.dp
private val GAP = 12.dp

/** Favorites (upstream `QuickActionsPage`): actions, live widgets and pages on a two-column grid, edited in place. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoritesScreen(model: AppModel, onBack: () -> Unit, open: (String) -> Unit, openChat: (String, String, String) -> Unit) {
    val context = LocalContext.current
    val account = (model.phase.collectAsState().value as? AppModel.Phase.SignedIn)?.account?.key ?: return
    val roster by model.roster.collectAsState()
    val bots = roster.bots.filter { !it.meta.hidden }.let { b -> b.filter { it.isDefault } + b.filter { !it.isDefault } }
    val first = bots.firstOrNull()?.let { it.profile to it.name }
    var list by remember(account) { mutableStateOf(QuickTileList.listToShow(FavoritesStore.load(context, account), first)) }
    LaunchedEffect(first) { if (!list.seeded && list.tiles.isEmpty() && first != null) list = QuickTileList.listToShow(null, first) }
    fun save(next: QuickTileList) { list = next; FavoritesStore.save(context, account, next) }
    var editing by remember { mutableStateOf(false) }
    var gallery by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var editTile by remember { mutableStateOf<QuickTile?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var runJob by remember { mutableStateOf<QuickTile?>(null) }
    val scope = rememberCoroutineScope()
    BackHandler { if (editing) editing = false else onBack() }

    val jobsStore = remember(model.connection) { model.connection?.let { JobsStore.forConnection(it, model.scope) } }
    val jobs by (jobsStore?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(JobsStore.State()) }).collectAsState()
    androidx.compose.runtime.DisposableEffect(jobsStore) { jobsStore?.show(); onDispose { jobsStore?.hide() } }
    val more = MoreState.forModel(model)
    val mst by (more?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(MoreState.State()) }).collectAsState()
    val pageIds = (mst.pluginPages.values.flatten().map { "plugin-page." + it.name } + listOf("usage", "command-center", "spawn-tree", "star-map", "passwords", "shopping", "import-sessions", "kanban", "artifacts", "settings")).toSet()

    fun run(t: QuickTile) {
        if (editing) { editTile = t; return }
        val why = QuickTileRules.missing(t, bots.map { it.profile }.toSet(), if (jobs.loaded) jobs.jobs.map { it.key }.toSet() else null, pageIds)
        if (why != null) { notice = why; return }
        val bot = t.bot?.let { model.botFor(it) } ?: bots.firstOrNull()
        when (t.kind) {
            TileKind.NEW_CHAT -> bot?.let { b -> scope.launch { runCatching { model.newChat(b) }.onSuccess { openChat(it, b.profile, "New Chat") }.onFailure { notice = MoreWire.reason(it) } } }
            TileKind.OPEN_CHAT, TileKind.BOT_CARD, TileKind.MEMO, TileKind.TALK, TileKind.SEND ->
                bot?.let { b -> scope.launch { runCatching { model.botChatId(b) }.onSuccess { openChat(it, b.profile, b.name) }.onFailure { notice = MoreWire.reason(it) } } }
            TileKind.CHAT -> t.sessionId?.let { openChat(it, t.bot ?: "default", t.sessionTitle ?: "Chat") }
            TileKind.RUN_JOB -> runJob = t
            TileKind.PAGE -> t.page?.let(open)
            TileKind.LINK -> t.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { u ->
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            TileKind.GATEWAY -> open("command-center")
            TileKind.USAGE -> open("usage")
            TileKind.ACTIVE -> open("spawn-tree")
            TileKind.KANBAN -> open("kanban")
            TileKind.JOBS, TileKind.NEEDS_YOU, TileKind.SEARCH, TileKind.ADD_TASK -> notice = "This action isn’t in HQ for Android yet."
        }
    }

    MorePage("Favorites", onBack, actions = {
        Row(Modifier.height(44.dp).glass(CircleShape).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).tap { gallery = true }, Alignment.Center) { Icon(Icons.Filled.Add, "Add to Favorites", tint = HQColors.label) }
            Box {
                Box(Modifier.size(44.dp).clip(CircleShape).tap { menu = true }, Alignment.Center) { Icon(Icons.Filled.MoreHoriz, "More", tint = HQColors.label) }
                HQMenu(menu, { menu = false }) {
                    HQMenuItem("Add Builder & Ops Widgets", Icons.Outlined.Dashboard) {
                        menu = false
                        val have = list.tiles.map { it.kind }.toSet()
                        save(QuickTile.builderOps().filter { it.kind !in have }.fold(list) { l, t -> l.add(t) })
                    }
                    HQMenuItem("Add Starter Actions", Icons.Outlined.AutoAwesome) { menu = false; save(QuickTile.starter(first?.first, first?.second).fold(list) { l, t -> l.add(t.copy(id = "tile-" + java.util.UUID.randomUUID().toString().take(8))) }) }
                }
            }
        }
        GlassTextButton(if (editing) "Done" else "Edit", bold = editing) { editing = !editing }
    }) {
        if (list.tiles.isEmpty()) {
            PageState("No Favorites", "Add actions, live widgets, Dashboard tiles, and pages.", Icons.Filled.Star) {
                Spacer(Modifier.height(14.dp)); GlassTextButton("Add to Favorites", tint = HQColors.tint) { gallery = true }
            }
        } else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = TabBarClearance)) {
            QuickTileGrid.rows(list.tiles).forEach { row ->
                item(key = row.joinToString { list.tiles[it].id }) {
                    Row(Modifier.fillMaxWidth().padding(bottom = GAP), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                        row.forEach { i ->
                            val t = list.tiles[i]
                            val size = t.effectiveSize
                            val h: Dp = when { t.short -> 58.dp; size.rows == 2 -> CELL * 2 + GAP; else -> CELL }
                            Box(Modifier.weight(size.columns.coerceAtMost(2).toFloat()).height(h)) {
                                TileCard(model, t, editing, jobs, { run(t) })
                                if (editing) Box(Modifier.align(Alignment.TopStart).padding(2.dp).size(24.dp).clip(CircleShape).background(HQColors.red)
                                    .tap { save(list.remove(t.id)) }, Alignment.Center) {
                                    Icon(Icons.Filled.Remove, "Remove ${t.shownName}", tint = Color.White, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        val used = row.sumOf { list.tiles[it].effectiveSize.columns.coerceAtMost(2) }
                        if (used < 2) Spacer(Modifier.weight((2 - used).toFloat()))
                    }
                }
            }
        }
    }

    editTile?.let { t ->
        HQSheet(onDismissRequest = { editTile = null }) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text(t.shownName, style = HQType.title3, color = HQColors.label)
                Spacer(Modifier.height(12.dp))
                MoreGroup(header = "Size") {
                    TileSize.entries.forEachIndexed { i, s ->
                        if (i > 0) RowDivider(16)
                        val title = when (s) { TileSize.SMALL -> "Small"; TileSize.WIDE -> "Wide"; TileSize.TALL -> "Tall"; TileSize.LARGE -> "Large" }
                        ActionRow(title + if (t.effectiveSize == s) "  ✓" else "") {
                            val n = QuickTileList.setSize(t, s); save(list.replace(n)); editTile = n
                        }
                    }
                    if (!t.isLive) {
                        RowDivider(16)
                        ActionRow(if (t.short) "Full Height" else "Short") { val n = QuickTileList.setShort(t, !t.short); save(list.replace(n)); editTile = n }
                    }
                }
                MoreGroup {
                    ActionRow("Move Earlier") { list.step(t.id, -1)?.let(::save) }
                    RowDivider(16)
                    ActionRow("Move Later") { list.step(t.id, 1)?.let(::save) }
                    RowDivider(16)
                    ActionRow("Duplicate") { save(list.duplicate(t.id)); editTile = null }
                    RowDivider(16)
                    ActionRow("Remove", color = HQColors.red) { save(list.remove(t.id)); editTile = null }
                }
            }
        }
    }

    if (gallery) HQSheet(onDismissRequest = { gallery = false }) {
        Gallery(model, bots.map { it.profile to it.name }, mst, more) { t -> save(list.add(t)); gallery = false }
    }

    notice?.let { HQAlertDialog(onDismissRequest = { notice = null }, confirmButton = { HQAlertButton(onClick = { notice = null }) { Text("OK") } }, text = { Text(it) }) }

    runJob?.let { t ->
        val job = jobs.jobs.firstOrNull { it.key == t.job }
        HQAlertDialog(
            onDismissRequest = { runJob = null },
            title = { Text("Run “${t.jobName ?: job?.name ?: "Job"}” Now?") },
            text = { Text("The job runs once now. Its schedule doesn’t change.") },
            confirmButton = {
                HQAlertButton(onClick = {
                    runJob = null
                    if (job != null && jobsStore != null) scope.launch {
                        when (val r = jobsStore.runNow(job)) {
                            is JobsStore.RunResult.Failed -> notice = r.reason
                            is JobsStore.RunResult.AlreadyRunning -> notice = r.reason
                            else -> {}
                        }
                    }
                }) { Text("Run") }
            },
            dismissButton = { HQAlertButton(onClick = { runJob = null }) { Text("Cancel") } },
        )
    }
}

/** One tile: an action (glyph and name) or a live card. */
@Composable
private fun TileCard(model: AppModel, t: QuickTile, editing: Boolean, jobs: JobsStore.State, onTap: () -> Unit) {
    val dark = LocalHQDark.current
    val color = SysColors.named(t.color, dark, HQColors.tint)
    Column(Modifier.fillMaxSize().clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainer).tap(onClick = onTap)
        .padding(horizontal = 14.dp, vertical = if (t.short) 8.dp else 12.dp)) {
        if (!t.isLive) {
            if (t.short || t.effectiveSize == TileSize.WIDE) Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Icon(MoreGlyphs.of(t.symbol), null, tint = color, modifier = Modifier.size(26.dp)); Spacer(Modifier.width(12.dp))
                Text(t.shownName, style = HQType.body.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Icon(MoreGlyphs.of(t.symbol), null, tint = color, modifier = Modifier.size(28.dp))
                Spacer(Modifier.weight(1f))
                Text(t.shownName, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                t.subtitle.takeIf { it.isNotEmpty() }?.let { Text(it, style = HQType.caption1, color = HQColors.label2, maxLines = 1) }
            }
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(MoreGlyphs.of(t.symbol), null, tint = color, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp))
            Text(t.shownName, style = HQType.headline, color = HQColors.label, maxLines = 1, modifier = Modifier.weight(1f))
            if (t.kind == TileKind.USAGE) Pill("${t.days ?: 7}d")
            if (t.kind == TileKind.GATEWAY) Box(Modifier.size(9.dp).clip(CircleShape).background(SysColors.green(dark)))
        }
        Spacer(Modifier.height(6.dp))
        if (editing) return@Column
        when (t.kind) {
            TileKind.GATEWAY -> GatewayCard(model)
            TileKind.USAGE -> UsageCard(model, t.days ?: 7)
            TileKind.ACTIVE -> ActiveCard(model)
            TileKind.JOBS -> JobsCard(jobs)
            TileKind.KANBAN -> KanbanCard(model)
            TileKind.NEEDS_YOU -> {
                val asks by (model.requests?.open ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList()) }).collectAsState()
                Text(if (asks.isEmpty()) "Nothing needs you." else if (asks.size == 1) "1 request waiting" else "${asks.size} requests waiting", style = HQType.subheadline, color = HQColors.label)
            }
            TileKind.BOT_CARD -> {
                val b = t.bot?.let { model.botFor(it) }
                val unread by model.unreadBots.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HeadView(b?.let { Head.forBot(it) } ?: Head.default(t.bot ?: "default"), 34.dp); Spacer(Modifier.width(10.dp))
                    Column {
                        Text(b?.name ?: t.botName ?: "Bot", style = HQType.headline, color = HQColors.label, maxLines = 1)
                        Text(if (t.bot in unread) "New reply" else "Open chat", style = HQType.footnote, color = HQColors.label2)
                    }
                }
            }
            TileKind.CHAT -> Text(t.sessionTitle ?: "Chat", style = HQType.subheadline, color = HQColors.label, maxLines = 3)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.GatewayCard(model: AppModel) {
    var r by remember { mutableStateOf<GatewayStatusReport?>(null) }
    val more = MoreState.forModel(model)
    val mst by (more?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(MoreState.State()) }).collectAsState()
    LaunchedEffect(Unit) {
        val http = model.connection?.http ?: return@LaunchedEffect
        while (true) {
            try { r = CommandCenterApi(http).status() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            delay(60_000)
        }
    }
    val helpers = model.sessions.collectAsState().value.rows.count { it.isBackgroundRun && !it.archived }
    Text(r?.gatewayWords?.takeIf { it != "—" } ?: "Checking…", style = HQType.title2.copy(fontWeight = FontWeight.SemiBold),
        color = if (r?.gatewayRunning == false) HQColors.red else HQColors.label)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Column { Text(r?.activeSessions?.toString() ?: "—", style = HQType.headline, color = HQColors.label); Text("Active", style = HQType.caption1, color = HQColors.label2) }
        Column { Text("$helpers", style = HQType.headline, color = HQColors.label); Text("Helpers", style = HQType.caption1, color = HQColors.label2) }
    }
    Spacer(Modifier.weight(1f))
    r?.version?.let { Pill("Hermes $it" + if (mst.update?.updateAvailable == true) " · Update" else "") }
}

@Composable
private fun UsageCard(model: AppModel, days: Int) {
    var r by remember { mutableStateOf<UsageReport?>(null) }
    LaunchedEffect(days) {
        val http = model.connection?.http ?: return@LaunchedEffect
        try { r = CommandCenterApi(http).usage(days) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }
    r?.let { UsageSummary(it, compact = true) } ?: Text("Loading…", style = HQType.footnote, color = HQColors.label2)
}

@Composable
private fun ActiveCard(model: AppModel) {
    var tree by remember { mutableStateOf<SpawnTree?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            readSpawnTree(model).onSuccess { tree = it }
            delay(if ((tree?.active ?: 0) > 0) 3_000 else 15_000)
        }
    }
    val rows = tree?.bots?.flatMap { b -> b.chats.flatMap { it.rows } }?.filter { it.record.status == SpawnStatus.RUNNING || it.record.status == SpawnStatus.QUEUED } ?: emptyList()
    if (rows.isEmpty()) {
        Text("All Quiet", style = HQType.headline, color = HQColors.label)
        Text("Running bots and background helpers stream live here.", style = HQType.caption1, color = HQColors.label2, maxLines = 2)
    } else rows.take(3).forEach { r ->
        Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(12.dp), strokeWidth = 1.5.dp); Spacer(Modifier.width(8.dp))
            Text(r.record.goal ?: "Subagent", style = HQType.footnote, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun JobsCard(jobs: JobsStore.State) {
    val upcoming = jobs.jobs.filter { !JobWords.isPaused(it) }.sortedBy { it.nextRunAt ?: "~" }.take(3)
    if (!jobs.loaded) { Text("Loading…", style = HQType.footnote, color = HQColors.label2); return }
    if (upcoming.isEmpty()) { Text("No scheduled jobs yet.", style = HQType.footnote, color = HQColors.label2); return }
    upcoming.forEach { j ->
        val running = JobWords.isRunning(j)
        Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (running) HQColors.tint else HQColors.orange)); Spacer(Modifier.width(8.dp))
            Column {
                Text(j.name ?: "Job", style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 1)
                Text(JobWords.rowSubtitle(j, running = running), style = HQType.caption2, color = HQColors.label2, maxLines = 1)
            }
        }
    }
}

@Composable
private fun KanbanCard(model: AppModel) {
    val http = model.connection?.http ?: return
    val store = remember(http) { net.sitekings.hermeshq.pages.kanban.KanbanStore.forGateway(http, model.scope) }
    val st by store.state.collectAsState()
    LaunchedEffect(store) { runCatching { store.refresh() } }
    val board = st.board
    if (board == null) { Text(if (st.loading) "Loading…" else "No board yet.", style = HQType.footnote, color = HQColors.label2); return }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        board.columns.filter { it.tasks.isNotEmpty() }.take(4).forEach { c -> Pill("${net.sitekings.hermeshq.more.DisplayName.title(c.name)} ${c.tasks.size}") }
    }
    val active = board.columns.filter { it.name !in setOf("done", "archived") }.flatMap { it.tasks }
    if (active.isEmpty()) Text("No active cards.", style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(top = 4.dp))
    else active.take(2).forEach { Text(it.title, style = HQType.footnote, color = HQColors.label, maxLines = 1, modifier = Modifier.padding(top = 4.dp)) }
}

/** "Add to Favorites": live widgets, actions, pages and bots, searchable. */
@Composable
private fun Gallery(model: AppModel, bots: List<Pair<String, String>>, st: MoreState.State, more: MoreState?, add: (QuickTile) -> Unit) {
    var query by remember { mutableStateOf("") }
    val first = bots.firstOrNull()
    val widgets = listOf(TileKind.GATEWAY, TileKind.USAGE, TileKind.ACTIVE, TileKind.JOBS, TileKind.KANBAN, TileKind.NEEDS_YOU).map { k ->
        QuickTile.make(k).let { if (k == TileKind.ACTIVE || k == TileKind.JOBS || k == TileKind.KANBAN) it.copy(wide = true) else it }
    }
    val actions = listOf(TileKind.NEW_CHAT, TileKind.MEMO, TileKind.TALK, TileKind.SEARCH, TileKind.ADD_TASK).map { QuickTile.make(it, botProfile = first?.first, botName = first?.second) }
    val toolRows = listOf("kanban" to "Kanban", "artifacts" to "Artifacts")
    val pages = (hubSections(model, emptyList(), st, more?.statusWords, { model.ownerName(it) }, bots.size).flatMap { it.rows }.filter { it.route != "favorites" }.map { it.route to it.title } + toolRows)
        .distinctBy { it.first }.map { (route, title) -> QuickTile.make(TileKind.PAGE).copy(name = title, page = route, pageName = title, symbol = "square.grid.2x2.fill") }
    val botTiles = bots.flatMap { (p, n) -> listOf(QuickTile.make(TileKind.OPEN_CHAT, botProfile = p, botName = n), QuickTile.make(TileKind.BOT_CARD, botProfile = p, botName = n).copy(wide = true)) }
    val q = query.trim().lowercase()
    fun keep(t: QuickTile) = q.isEmpty() || t.shownName.lowercase().contains(q) || t.kind.contains(q)
    LazyColumn(Modifier.fillMaxWidth().height(560.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Text("Add to Favorites", style = HQType.title3, color = HQColors.label, modifier = Modifier.padding(horizontal = 20.dp))
            Row(Modifier.fillMaxWidth().padding(16.dp).height(40.dp).glass(CircleShape).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, null, tint = HQColors.label2, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text("Search widgets, tiles, actions & pages", style = HQType.body, color = HQColors.label3, maxLines = 1)
                    BasicTextField(query, { query = it }, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth())
                }
            }
        }
        listOf("Live Widgets" to widgets, "Actions" to actions, "Pages" to pages, "Bots" to botTiles).forEach { (header, tiles) ->
            val shown = tiles.filter(::keep)
            if (shown.isNotEmpty()) item(key = header) {
                MoreGroup(header = header) {
                    shown.forEachIndexed { i, t ->
                        if (i > 0) RowDivider()
                        MoreRow(t.shownName, MoreGlyphs.of(t.symbol), SysColors.named(t.color, LocalHQDark.current, HQColors.tint), value = t.subtitle.takeIf { it.isNotEmpty() }) {
                            add(t.copy(id = "tile-" + java.util.UUID.randomUUID().toString().take(8)))
                        }
                    }
                }
            }
        }
    }
}
