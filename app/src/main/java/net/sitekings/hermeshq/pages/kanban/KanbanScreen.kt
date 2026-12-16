package net.sitekings.hermeshq.pages.kanban
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuHeader
import net.sitekings.hermeshq.ui.kit.HQSubmenu
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Archive
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.listPanelColor
import net.sitekings.hermeshq.ui.kit.glass
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Add
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.ui.EmptyState
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.SearchField

private sealed class KanbanRoute {
    data class Task(val id: String) : KanbanRoute()
    data class New(val start: String) : KanbanRoute()
}

/** A short line under the board (the glass notice of §2.6), with an optional action (Undo). */
internal data class KanbanNotice(val text: String, val action: String? = null, val run: (() -> Unit)? = null, val millis: Long = 3000)

/**
 * The Kanban tool tab (docs/spec/1x-pages.md §4; upstream `App/Pages/Kanban`): a board picker, status chips, the
 * chosen status's tasks, the task page and New Task, each pushed on this tab's own stack (Back pops it).
 * [openChat] matches the other tool pages' signature; the board itself opens no chat (as on iOS).
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun KanbanScreen(model: AppModel, openChat: (storedId: String, profile: String, title: String) -> Unit) {
    val http = model.connection?.http
    if (http == null) {
        EmptyState("Not Connected", "Kanban shows once this gateway is connected.")
        return
    }
    val store = remember(http) { KanbanStore.forGateway(http, model.scope) }
    val stack = remember { mutableStateListOf<KanbanRoute>() }
    var notice by remember { mutableStateOf<KanbanNotice?>(null) }
    BackHandler(enabled = stack.isNotEmpty()) { stack.removeAt(stack.lastIndex) }

    Box(Modifier.fillMaxSize()) {
        when (val top = stack.lastOrNull()) {
            null -> KanbanBoardPage(
                model, store,
                openTask = { stack.add(KanbanRoute.Task(it)) },
                newTask = { stack.add(KanbanRoute.New(it)) },
                notify = { notice = it },
            )
            is KanbanRoute.Task -> KanbanTaskPage(
                model, store, top.id,
                back = { stack.removeAt(stack.lastIndex) },
                openTask = { stack.add(KanbanRoute.Task(it)) },
                notify = { notice = it },
            )
            is KanbanRoute.New -> KanbanNewTaskPage(
                model, store, top.start,
                close = { stack.removeAt(stack.lastIndex) },
                notify = { notice = it },
            )
        }
        notice?.let { n ->
            LaunchedEffect(n) { delay(n.millis); if (notice == n) notice = null }
            NoticeBar(n, Modifier.align(Alignment.BottomCenter)) { notice = null }
        }
    }
}

@Composable
private fun NoticeBar(n: KanbanNotice, modifier: Modifier, dismiss: () -> Unit) {
    Row(
        modifier.padding(bottom = net.sitekings.hermeshq.ui.TabBarClearance).padding(horizontal = 16.dp).glass(RoundedCornerShape(22.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(n.text.substringBefore(". Archived tasks"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            if (n.text.startsWith("Archived. ")) Text(n.text.removePrefix("Archived. "), fontSize = 13.sp)
        }
        if (n.action != null && n.run != null) {
            TextButton(onClick = { dismiss(); n.run.invoke() }) { Text(n.action, color = MaterialTheme.colorScheme.primary) }
        }
    }
}

/** The tone of a status's dot (§4.3). */
@Composable
internal fun statusTone(status: String): Color {
    val c = LocalChatColors.current
    return when (status) {
        "blocked" -> c.danger
        "triage", "done" -> c.secondaryText.copy(alpha = 0.55f)
        "todo" -> c.secondaryText
        "scheduled" -> Color(0xFFAF52DE)
        "ready" -> Color(0xFF007AFF)
        "running" -> c.success
        "review" -> Color(0xFFFF9500)
        else -> c.secondaryText
    }
}

@Composable
internal fun AssigneeHead(model: AppModel, profile: String?, size: Dp) {
    if (profile == null) {
        val stroke = LocalChatColors.current.secondaryText.copy(alpha = 0.5f)
        Canvas(Modifier.size(size)) {
            drawRoundRect(
                stroke, cornerRadius = CornerRadius(8.dp.toPx()),
                style = Stroke(width = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
            )
        }
    } else {
        HeadView(model.botFor(profile)?.let { Head.forBot(it) } ?: Head.default(profile), size)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KanbanBoardPage(
    model: AppModel,
    store: KanbanStore,
    openTask: (String) -> Unit,
    newTask: (String) -> Unit,
    notify: (KanbanNotice) -> Unit,
) {
    val state by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var managing by remember { mutableStateOf(false) }
    fun closeSearch() { searching = false; query = "" }
    BackHandler(searching) { closeSearch() }
    var refreshing by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<KanbanTask?>(null) }
    var renaming by remember { mutableStateOf<KanbanBoardMeta?>(null) }
    var deletingBoard by remember { mutableStateOf<KanbanBoardMeta?>(null) }
    val list = rememberLazyListState()

    // §4.8: on show, then every 30 s while the board is on screen.
    LaunchedEffect(store, state.slug) {
        while (true) {
            store.refresh()
            delay(30_000)
        }
    }

    val board = state.board
    val filtered = board?.let { KanbanModel.filter(it, query) }
    val order = KanbanModel.chipOrder(board?.columns?.map { it.name } ?: KanbanModel.statusOrder)
    val counts = filtered?.let { KanbanModel.statusCounts(it) } ?: emptyMap()
    val picked = state.chosen[state.effectiveSlug]?.takeIf { it in order }
    // A search that empties the picked chip drops the pick.
    val status = if (picked != null && (query.isBlank() || (counts[picked] ?: 0) > 0)) picked else KanbanModel.defaultStatus(order, counts)
    val tasks = filtered?.columns?.firstOrNull { it.name == status }?.tasks ?: emptyList()
    LaunchedEffect(status, state.slug) { list.scrollToItem(0) }
    val fallbackName = state.fallback.takeIf { it.isNotEmpty() }?.let { model.ownerName(it) } ?: ""

    fun write(task: KanbanTask, key: String, block: suspend KanbanStore.() -> String?) {
        store.run(block) { reason ->
            if (reason == null) {
                if (key != "archive") haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            } else {
                notify(KanbanNotice(reason))
            }
            if (reason == null && key == "archive") {
                val was = task.status
                val left = state.slug
                notify(KanbanNotice("Archived. Archived tasks are on the desktop board.", "Undo", {
                    store.run({ unarchive(task.id, was, left) }) { r -> r?.let { notify(KanbanNotice(it)) } }
                }, millis = 4000))
            }
        }
    }

    BackHandler(managing) { managing = false }
    if (managing) {
        ManageBoards(state, allowDelete = model.connection?.http?.isDemo == false, back = { managing = false }, select = {
            store.choose(it.slug)
            managing = false
            closeSearch()
        }, rename = { renaming = it }, delete = { deletingBoard = it })
    } else Column(Modifier.fillMaxSize().imePadding()) {
        if (searching) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SearchField(query, { query = it }, "Search Tasks", autoFocus = true) }
                GlassCircleButton(Icons.Rounded.Close, "Close search", onClick = ::closeSearch)
            }
        } else net.sitekings.hermeshq.ui.kit.LargeTitleHeader("Kanban", collapsed = net.sitekings.hermeshq.ui.kit.rememberTitleCollapsed(list),
            subtitle = if (model.accounts.collectAsState().value.size > 1) ({ net.sitekings.hermeshq.ui.GatewaySubtitle(model) }) else null) {
            net.sitekings.hermeshq.ui.kit.GlassActions(
                androidx.compose.material.icons.Icons.Outlined.Info to ("About Kanban" to { showHelp = true }),
                Icons.Rounded.Search to ("Search Tasks" to { searching = true }),
                androidx.compose.material.icons.Icons.Rounded.Add to ("New Task" to { newTask(if (status == "ready") "ready" else "triage") }),
            )
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(26.dp)).background(listPanelColor().copy(alpha = 0.84f)).padding(vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                BoardPicker(state, store, onRename = { renaming = it }, manage = { managing = true }, onPick = { query = "" })
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(order, key = { it }) { s ->
                    StatusChip(s, counts[s] ?: 0, selected = s == status) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        store.chooseStatus(s)
                    }
                }
            }
        }
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; store.refresh(force = true); refreshing = false } },
            modifier = Modifier.fillMaxSize(),
        ) {
            when {
                board == null && state.error != null -> LoadFailed(state.error!!) { scope.launch { store.refresh(force = true) } }
                board == null -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    net.sitekings.hermeshq.ui.kit.ActivitySpinner()
                    Text("Loading…", color = LocalChatColors.current.secondaryText, modifier = Modifier.padding(top = 8.dp))
                }
                tasks.isEmpty() -> EmptyChip(status, query) { newTask(if (status == "ready") "ready" else "triage") }
                else -> LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = net.sitekings.hermeshq.ui.TabBarClearance)) {
                    val groups = if (status == "done") KanbanModel.groupBy(tasks) { KanbanModel.doneGroup(it.completedAt) }
                    else listOf(KanbanModel.groupHeading(tasks.size, status) to tasks)
                    groups.forEach { (heading, rows) ->
                        item(key = "h-$heading-${rows.first().id}") {
                            Text(
                                heading, fontSize = 13.sp, color = LocalChatColors.current.secondaryText,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 12.dp)
                                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                                    .background(listPanelColor().copy(alpha = 0.84f)).padding(start = 20.dp, top = 14.dp, bottom = 4.dp),
                            )
                        }
                        itemsIndexed(rows, key = { _, task -> "${state.effectiveSlug}:${task.id}" }) { index, t ->
                            TaskRow(
                                model, t, state, fallbackName, last = index == rows.lastIndex,
                                open = { openTask(t.id) },
                                move = { to -> write(t, "move") { move(t, to) } },
                                assign = { p -> write(t, "assign") { assign(t, p) } },
                                archive = { write(t, "archive") { archive(t).first } },
                                delete = { pendingDelete = t },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showHelp) HowKanbanWorks { showHelp = false }
    pendingDelete?.let { t ->
        DeleteTaskDialog(t, dismiss = { pendingDelete = null }) {
            pendingDelete = null
            write(t, "delete") { delete(t) }
        }
    }
    renaming?.let { meta ->
        RenameBoardDialog(meta, dismiss = { renaming = null }) { name ->
            renaming = null
            store.run({ renameBoard(meta.slug, name) }) { r -> r?.let { notify(KanbanNotice("Couldn’t Rename Board. $it")) } }
        }
    }
    deletingBoard?.let { meta ->
        val title = KanbanModel.boardTitle(meta.slug, meta.name)
        HQAlertDialog(
            onDismissRequest = { deletingBoard = null },
            title = { Text("Delete Board?") },
            text = { Text(KanbanModel.deleteBoardMessage(title, meta.total)) },
            confirmButton = {
                HQAlertButton(onClick = {
                    deletingBoard = null
                    store.run({ deleteBoard(meta.slug) }) { r -> r?.let { notify(KanbanNotice("Couldn’t Delete Board. $it")) } }
                }) { Text("Delete Board", color = LocalChatColors.current.danger) }
            },
            dismissButton = { HQAlertButton(onClick = { deletingBoard = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun BoardPicker(
    state: KanbanStore.State,
    store: KanbanStore,
    onRename: (KanbanBoardMeta) -> Unit,
    manage: () -> Unit,
    onPick: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    Box {
        TextButton(onClick = { open = true }, enabled = state.boards != null) {
            Text(state.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("  ▾", fontSize = 16.sp)
        }
        HQMenu(expanded = open, onDismissRequest = { open = false }) {
            state.boards?.boards?.forEach { meta ->
                val total = meta.total ?: 0
                HQMenuItem(
                    KanbanModel.boardTitle(meta.slug, meta.name), subtitle = if (total == 1) "1 task" else "$total tasks",
                    checked = meta.slug == state.effectiveSlug,
                ) {
                    open = false
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onPick()
                    store.choose(meta.slug)
                }
            }
            val current = state.meta
            if (current != null) {
                HQMenuDivider()
                HQMenuItem("Rename Board…", Icons.Outlined.Edit) { open = false; onRename(current) }
            }
            HQMenuItem("Manage Boards…", Icons.AutoMirrored.Outlined.DriveFileMove) { open = false; manage() }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ManageBoards(
    state: KanbanStore.State, allowDelete: Boolean, back: () -> Unit, select: (KanbanBoardMeta) -> Unit,
    rename: (KanbanBoardMeta) -> Unit, delete: (KanbanBoardMeta) -> Unit,
) {
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp)) {
        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            GlassCircleButton(Icons.Rounded.Close, "Close boards", onClick = back)
            Text("Boards", fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
        }
        LazyColumn(contentPadding = PaddingValues(bottom = net.sitekings.hermeshq.ui.TabBarClearance)) {
            items(state.boards?.boards.orEmpty(), key = { it.slug }) { meta ->
                var open by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(22.dp))
                    .background(listPanelColor()).combinedClickable(onClick = { select(meta) }, onLongClick = { open = true })
                    .padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(KanbanModel.boardTitle(meta.slug, meta.name), fontWeight = FontWeight.Medium)
                        meta.total?.let { Text(if (it == 1) "1 task" else "$it tasks", color = LocalChatColors.current.secondaryText, fontSize = 13.sp) }
                    }
                    if (state.effectiveSlug == meta.slug) Icon(Icons.Rounded.Check, "Selected", tint = MaterialTheme.colorScheme.primary)
                    Box {
                        androidx.compose.material3.IconButton(onClick = { open = true }) { Icon(Icons.Rounded.MoreHoriz, "Board actions") }
                        HQMenu(open, { open = false }) {
                            HQMenuItem("Rename Board…", Icons.Outlined.Edit) { open = false; rename(meta) }
                            if (allowDelete && KanbanModel.canDelete(meta.slug)) HQMenuItem("Delete Board…", Icons.Outlined.Delete, destructive = true) {
                                open = false; delete(meta)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusChip(status: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalChatColors.current
    val tint = MaterialTheme.colorScheme.primary
    val alertBlocked = status == "blocked" && count > 0 && !selected
    val text = when {
        selected -> tint
        alertBlocked -> colors.danger
        count == 0 -> colors.secondaryText
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        Modifier.height(36.dp).clip(CircleShape)
            .background(if (selected) tint.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(statusTone(status)))
        Spacer(Modifier.width(6.dp))
        Text(KanbanModel.label(status), color = text, fontSize = 14.sp, fontWeight = if (count == 0) FontWeight.Normal else FontWeight.SemiBold)
        Spacer(Modifier.width(6.dp))
        Text("$count", color = if (alertBlocked) colors.danger else colors.secondaryText, fontSize = 14.sp)
    }
}

private enum class RowMenu { MAIN, MOVE, ASSIGN }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TaskRow(
    model: AppModel,
    task: KanbanTask,
    state: KanbanStore.State,
    fallbackName: String,
    last: Boolean,
    open: () -> Unit,
    move: (String) -> Unit,
    assign: (String) -> Unit,
    archive: () -> Unit,
    delete: () -> Unit,
) {
    val colors = LocalChatColors.current
    var menu by remember { mutableStateOf<RowMenu?>(null) }
    val haptics = LocalHapticFeedback.current
    val who = task.assignee?.let { model.ownerName(it) } ?: ""
    val bits = KanbanModel.rowMeta(task, who, fallbackName)
    val head = task.assignee ?: state.fallback.takeIf { task.status == "ready" && it.isNotEmpty() }
    val radius = if (last) 26.dp else 0.dp
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)
        .clip(RoundedCornerShape(bottomStart = radius, bottomEnd = radius))
        .background(listPanelColor().copy(alpha = 0.84f))) {
        TaskSwipe(task.status, move, { menu = RowMenu.MAIN }, archive, delete) {
            Row(
                Modifier.fillMaxWidth()
                    .combinedClickable(onClick = open, onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); menu = RowMenu.MAIN })
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.Top,
            ) {
                AssigneeHead(model, head, 32.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(task.title, fontSize = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(
                        buildAnnotatedString {
                            (if (task.status == "done") bits.take(1) else bits).forEachIndexed { i, bit ->
                                if (i > 0) append(" · ")
                                if (bit.alert) withStyle(SpanStyle(color = colors.danger, fontWeight = FontWeight.SemiBold)) { append(bit.text) }
                                else append(bit.text)
                            }
                        },
                        fontSize = 13.sp, color = colors.secondaryText,
                    )
                }
                if (task.status == "done") {
                    Column(horizontalAlignment = Alignment.End) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.CheckCircle, "Done", tint = Color(0xFF34C759), modifier = Modifier.size(14.dp))
                            Text(KanbanModel.shortAge(task.completedAt ?: task.createdAt), fontSize = 12.sp, color = colors.secondaryText, modifier = Modifier.padding(start = 4.dp))
                        }
                        task.commentCount?.takeIf { it > 0 }?.let { Text(if (it == 1) "1 comment" else "$it comments", color = colors.secondaryText, fontSize = 12.sp) }
                    }
                }
            }
        }
        if (!last) HorizontalDivider(Modifier.padding(start = 62.dp), thickness = 0.5.dp)
        HQMenu(expanded = menu != null, onDismissRequest = { menu = null }, title = task.title) {
            KanbanModel.quickMove(task.status)?.takeIf { !KanbanModel.isLocked(it.first) }?.let { (to, label) ->
                HQMenuItem(label, Icons.Outlined.CheckCircle) { menu = null; move(to) }
            }
            HQSubmenu("Move To", Icons.AutoMirrored.Outlined.DriveFileMove) {
                val targets = (state.board?.columns?.map { it.name } ?: KanbanModel.statusOrder)
                    .let(KanbanModel::chipOrder).filter { it != task.status && !KanbanModel.isLocked(it) }
                targets.forEach { to ->
                    HQMenuItem(KanbanModel.label(to), leading = { Box(Modifier.size(9.dp).clip(CircleShape).background(statusTone(to))) }) { menu = null; move(to) }
                }
            }
            HQSubmenu("Assign To", Icons.Outlined.PersonOutline) {
                state.profiles.forEach { p ->
                    HQMenuItem(model.ownerName(p.name), leading = { AssigneeHead(model, p.name, 24.dp) }, checked = p.name == task.assignee) {
                        menu = null; if (p.name != task.assignee) assign(p.name)
                    }
                }
                HQMenuDivider()
                HQMenuItem("No One", checked = task.assignee == null) {
                    menu = null
                    if (task.assignee != null) assign("")
                }
            }
            HQMenuDivider()
            if (task.status == "done") HQMenuItem("Archive", Icons.Outlined.Archive) { menu = null; archive() }
            HQMenuItem("Delete Task…", Icons.Outlined.Delete, destructive = true) { menu = null; delete() }
        }
    }
}

@Composable
private fun LoadFailed(reason: String, retry: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text("Couldn’t Load the Board", style = MaterialTheme.typography.titleMedium)
        Text("Check your connection, then try again.", color = LocalChatColors.current.secondaryText, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Button(onClick = retry) { Text("Try Again") }
        Text(reason, fontSize = 12.sp, color = LocalChatColors.current.secondaryText, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun EmptyChip(status: String, query: String, newTask: () -> Unit) {
    val colors = LocalChatColors.current
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (query.isNotBlank()) {
            Text("No Results for “${query.trim()}”", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text("Try another word, or another status.", color = colors.secondaryText, textAlign = TextAlign.Center)
            return@Column
        }
        Text("Nothing in ${KanbanModel.label(status)}", style = MaterialTheme.typography.titleMedium)
        KanbanModel.statusHelp[status]?.let { Text(it, color = colors.secondaryText, textAlign = TextAlign.Center) }
        if (!KanbanModel.isLocked(status) && status != "done") {
            Spacer(Modifier.height(12.dp))
            Button(onClick = newTask) { Text("New Task") }
        }
    }
}

@Composable
private fun HowKanbanWorks(dismiss: () -> Unit) {
    HQAlertDialog(
        onDismissRequest = dismiss,
        title = { Text("How Kanban Works") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("You don’t run the tasks; your bots do. Put a task in Ready with someone assigned and that bot picks it up within a minute.")
                KanbanModel.statusOrder.forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(statusTone(s)))
                        Spacer(Modifier.width(8.dp))
                        Text("${KanbanModel.label(s)}: ${KanbanModel.statusHelp[s]}", fontSize = 14.sp)
                    }
                }
                Text("Hold a task for Move To, Assign To and Delete.", color = LocalChatColors.current.secondaryText, fontSize = 14.sp)
            }
        },
        confirmButton = { HQAlertButton(onClick = dismiss) { Text("Done") } },
    )
}

@Composable
internal fun DeleteTaskDialog(task: KanbanTask, dismiss: () -> Unit, confirm: () -> Unit) {
    HQAlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Delete This Task?") },
        text = { Text("“${task.title}” is deleted for every bot and device. This can’t be undone.") },
        confirmButton = { HQAlertButton(onClick = confirm) { Text("Delete Task", color = LocalChatColors.current.danger) } },
        dismissButton = { HQAlertButton(onClick = dismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RenameBoardDialog(meta: KanbanBoardMeta, dismiss: () -> Unit, save: (String) -> Unit) {
    var name by remember { mutableStateOf(KanbanModel.boardTitle(meta.slug, meta.name)) }
    HQAlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Rename Board") },
        text = { net.sitekings.hermeshq.ui.kit.HQField(name, { name = it }, singleLine = true, label = { Text("Name") }) },
        confirmButton = { HQAlertButton(onClick = { save(name) }, enabled = name.isNotBlank()) { Text("Rename") } },
        dismissButton = { HQAlertButton(onClick = dismiss) { Text("Cancel") } },
    )
}
