package net.sitekings.hermeshq.ui.more

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.TasksApi
import net.sitekings.hermeshq.more.TasksStore
import net.sitekings.hermeshq.more.TodoGroupKind
import net.sitekings.hermeshq.more.TodoIdea
import net.sitekings.hermeshq.more.TodoTask
import net.sitekings.hermeshq.more.TodoUserSection
import net.sitekings.hermeshq.more.TodoView
import net.sitekings.hermeshq.more.TodoViews
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuHeader
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSwitch
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap
import java.time.Instant
import java.time.ZoneId

/** Where the Tasks page is: its overview, a view's list, a task, a new task, Suggested or Goals. */
internal sealed class TasksRoute {
    data object Overview : TasksRoute()
    data class View(val view: TodoView) : TasksRoute()
    data class Task(val id: String) : TasksRoute()
    data class New(val section: String?, val due: String?) : TasksRoute()
    data object Suggested : TasksRoute()
    data object Goals : TasksRoute()
    data class Goal(val id: String) : TasksRoute()
    data object NewGoal : TasksRoute()
    data class EditGoal(val id: String) : TasksRoute()
    data class GoalTeam(val id: String) : TasksRoute()
    data class GoalNumber(val id: String) : TasksRoute()
    data class History(val id: String) : TasksRoute()
    data class Tags(val id: String) : TasksRoute()
    data object Logbook : TasksRoute()
    data object Settings : TasksRoute()
}

/** What the Tasks pages share: the store, the bots, the route stack and the way to a chat. */
internal class TasksEnv(
    val store: TasksStore,
    val model: AppModel,
    val zone: ZoneId,
    val bots: List<Pair<String, String>>,
    val botName: (String?) -> String,
    val push: (TasksRoute) -> Unit,
    val pop: () -> Unit,
    val replaceTop: (TasksRoute) -> Unit,
    /** Drops a deleted goal's page from under the top. */
    val popGoal: (String) -> Unit,
    val openChat: (String, String, String) -> Unit,
) {
    /** With the add-on's goal bots (lead, helpers, check-ins, the goal's chat). */
    val goalBots: Boolean get() = store.state.value.goalBots
    fun connection(): net.sitekings.hermeshq.net.GatewayConnection =
        model.connection ?: throw net.sitekings.hermeshq.net.GatewayError("signed-out", "Not connected.")
    fun notice(words: String) = store.notice(words)
}

/** The smart views' looks (upstream `TasksSmartTileModel.uiTint` / `TasksNavigationLayout.symbol`). */
internal object TasksLook {
    fun icon(v: TodoView): ImageVector = when (v) {
        TodoView.Today -> Icons.Outlined.WbSunny
        TodoView.Upcoming -> Icons.Outlined.CalendarMonth
        TodoView.Inbox -> Icons.Outlined.Inbox
        TodoView.Goals -> Icons.Filled.RadioButtonChecked
        TodoView.Suggested -> Icons.Filled.AutoAwesome
        TodoView.Bots -> Icons.Filled.Groups
        is TodoView.List -> Icons.Rounded.FormatListBulleted
    }

    @Composable
    fun tint(v: TodoView): Color {
        val dark = LocalHQDark.current
        return when (v) {
            TodoView.Today -> if (dark) Color(0xFF0A84FF) else Color(0xFF007AFF)
            TodoView.Upcoming -> HQColors.red
            TodoView.Inbox -> HQColors.label2
            TodoView.Goals -> SysColors.green(dark)
            TodoView.Suggested -> if (dark) Color(0xFFFF9F0A) else Color(0xFFFF9500)
            else -> HQColors.tint
        }
    }

    @Composable
    fun listTint(s: TodoUserSection?): Color {
        val dark = LocalHQDark.current
        return when (s?.color) {
            null, "", "blue" -> if (dark) Color(0xFF0A84FF) else Color(0xFF007AFF)
            "purple" -> if (dark) Color(0xFFBF5AF2) else Color(0xFFAF52DE)
            "brown" -> Color(0xFFA2845E)
            else -> SysColors.named(s.color, dark, HQColors.tint)
        }
    }
}

/** More › Tasks (upstream `TasksViewController`'s phone overview and its pushed views). */
@Composable
fun TasksScreen(model: AppModel, onBack: () -> Unit, openChat: (String, String, String) -> Unit) {
    val http = model.connection?.http
    if (http == null) {
        MorePage("Tasks", onBack) { PageState("Not Connected", "Tasks shows once this gateway is connected.") }
        return
    }
    val scope = rememberCoroutineScope()
    val store = remember(http) { TasksStore(TasksApi(http), scope) }
    LaunchedEffect(store) { store.reload() }
    // Another device or a bot changed the list (`tasks.changed`), or the gateway came back: read it again.
    LaunchedEffect(store, model.connection) {
        model.connection?.events?.collect { e -> if (e.type == "tasks.changed" || e.type == "gateway.ready") store.tasksChanged() }
    }
    val stack = remember { mutableStateListOf<TasksRoute>(TasksRoute.Overview) }
    fun push(r: TasksRoute) { stack.add(r) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) else onBack() }
    BackHandler { pop() }
    val st by store.state.collectAsState()
    val zone = remember { ZoneId.systemDefault() }
    val roster by model.roster.collectAsState()
    val bots = roster.bots.filter { !it.meta.hidden }.let { b -> b.filter { it.isDefault } + b.filter { !it.isDefault } }
    val botName: (String?) -> String = { p -> model.ownerName(p ?: "default") }
    val env = TasksEnv(store, model, zone, bots.map { it.profile to it.name }, botName, ::push, ::pop,
        replaceTop = { r -> stack[stack.lastIndex] = r },
        popGoal = { id -> stack.removeAll { it == TasksRoute.Goal(id) || it == TasksRoute.EditGoal(id) }; if (stack.isEmpty()) stack.add(TasksRoute.Overview) },
        openChat = openChat)

    when (val top = stack.last()) {
        TasksRoute.Overview -> TasksOverview(store, zone, botName, ::push, ::pop)
        is TasksRoute.View -> TaskListPage(store, top.view, zone, botName, ::push, ::pop, env)
        is TasksRoute.Task -> st.tasks.firstOrNull { it.id == top.id }?.let { t ->
            TaskEditor(store, t, bots.map { it.profile to it.name }, zone, ::pop, openChat, env = env)
        } ?: run { LaunchedEffect(top) { pop() } }
        is TasksRoute.New -> TaskEditor(store, null, bots.map { it.profile to it.name }, zone, ::pop, openChat, newSection = top.section, newDue = top.due, env = env)
        TasksRoute.Suggested -> SuggestedPage(store, botName, ::pop)
        TasksRoute.Goals -> GoalsPage(env)
        is TasksRoute.Goal -> GoalPage(env, top.id)
        TasksRoute.NewGoal -> NewGoalPage(env)
        is TasksRoute.EditGoal -> EditGoalPage(env, top.id)
        is TasksRoute.GoalTeam -> GoalTeamPage(env, top.id)
        is TasksRoute.GoalNumber -> GoalNumberPage(env, top.id)
        is TasksRoute.History -> TaskHistoryPage(env, top.id)
        is TasksRoute.Tags -> TaskTagsPage(env, top.id)
        TasksRoute.Logbook -> TaskLogbookPage(env)
        TasksRoute.Settings -> TasksSettingsPage(env)
    }
    st.notice?.let { n ->
        net.sitekings.hermeshq.ui.kit.HQAlertDialog(onDismissRequest = store::clearNotice, confirmButton = { net.sitekings.hermeshq.ui.kit.HQAlertButton(onClick = store::clearNotice) { Text("OK") } },
            title = { Text("Tasks") }, text = { Text(n) })
    }
}

/** The bar: round Back, the centred title, an action capsule on the right. */
@Composable
internal fun TasksBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    Box(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 4.dp).height(52.dp)) {
        Box(Modifier.align(Alignment.CenterStart)) { GlassCircleButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", onClick = onBack) }
        Text(title, style = HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).padding(horizontal = 120.dp))
        Box(Modifier.align(Alignment.CenterEnd)) { actions() }
    }
}

@Composable
private fun CapsuleButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(Modifier.size(width = 52.dp, height = 44.dp).clip(CircleShape).tap(onClick = onClick), Alignment.Center) {
        Icon(icon, description, tint = HQColors.label, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun TasksOverview(store: TasksStore, zone: ZoneId, botName: (String?) -> String, push: (TasksRoute) -> Unit, back: () -> Unit) {
    val st by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var naming by remember { mutableStateOf<Pair<String?, String>?>(null) }   // (list id or null for new, name)
    var deleting by remember { mutableStateOf<TodoUserSection?>(null) }
    val now = Instant.now()
    val counts = TodoViews.counts(st.tasks, st.sections, now, zone)

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TasksBar("Tasks", back) {
            Box {
                Row(Modifier.height(44.dp).glass(CircleShape).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    CapsuleButton(Icons.Rounded.MoreHoriz, "More") { menu = true }
                    CapsuleButton(Icons.Rounded.Search, "Search Tasks") { searching = !searching; query = "" }
                    CapsuleButton(Icons.Rounded.Add, "New Task") { push(TasksRoute.New(null, null)) }
                }
                HQMenu(menu, { menu = false }) {
                    HQMenuHeader("Sort By")
                    listOf("smart" to "Default", "due" to "Due Date", "priority" to "Priority", "added" to "Date Added").forEach { (k, w) ->
                        HQMenuItem(w, checked = st.settings.sort == k) { menu = false; scope.launch { store.setSort(k) } }
                    }
                    HQMenuDivider()
                    HQMenuItem("New List…", Icons.Rounded.Add) { menu = false; naming = null to "" }
                    if (st.settings.hasIdeas) HQMenuItem(if (st.settings.ideas) "Turn Off Suggested Tasks" else "Turn On Suggested Tasks", Icons.Filled.AutoAwesome) {
                        menu = false; scope.launch { store.setIdeas(!st.settings.ideas) }
                    }
                    HQMenuDivider()
                    HQMenuItem("Completed Logbook…", Icons.Outlined.Book) { menu = false; push(TasksRoute.Logbook) }
                    HQMenuItem("Tasks Settings…", Icons.Outlined.Settings) { menu = false; push(TasksRoute.Settings) }
                    HQMenuItem("Refresh", Icons.Rounded.Refresh) { menu = false; scope.launch { store.reload() } }
                }
            }
        }
        if (searching) SearchField(query, { query = it })
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            when {
                !st.loaded && st.error == null -> item { PageState("Loading Tasks…", spinner = true) }
                !st.loaded -> item { FailedState("Can’t Load Tasks", "Tasks", st.error ?: "") { scope.launch { store.reload() } } }
                searching && query.isNotBlank() -> {
                    val q = query.trim().lowercase()
                    val hits = st.tasks.filter { it.title.lowercase().contains(q) || it.notes.lowercase().contains(q) }
                    if (hits.isEmpty()) item { PageState("No Results", "No task matches “${query.trim()}”.", Icons.Rounded.Search) }
                    else item { TaskGroupCard(null, hits, store, st.sections, zone, botName) { push(TasksRoute.Task(it.id)) } }
                }
                else -> {
                    item {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            listOf(listOf(TodoView.Today, TodoView.Upcoming), listOf(TodoView.Inbox, TodoView.Goals)).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    pair.forEach { v ->
                                        val n = if (v == TodoView.Goals) (st.goals?.count { it.isActive } ?: 0) else counts[v.key] ?: 0
                                        SmartCard(TodoViews.title(v, st.sections), TasksLook.icon(v), TasksLook.tint(v), n, Modifier.weight(1f)) {
                                            push(if (v == TodoView.Goals) TasksRoute.Goals else TasksRoute.View(v))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item { OverviewHeader("My Lists") }
                    if (st.sections.isNotEmpty()) item {
                        OutlinedCard {
                            st.sections.forEachIndexed { i, s ->
                                if (i > 0) RowDivider(66)
                                ListRow(s, counts[TodoView.List(s.id).key] ?: 0, onRename = { naming = s.id to s.name }, onDelete = { deleting = s }) {
                                    push(TasksRoute.View(TodoView.List(s.id)))
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    item {
                        OutlinedCard(Modifier.tap { naming = null to "" }) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                GlyphBox(Icons.Rounded.Add, TasksLook.tint(TodoView.Today))
                                Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("New List", style = HQType.title3.copy(fontWeight = FontWeight.Medium), color = TasksLook.tint(TodoView.Today))
                                    Text("Group tasks your way, like Home, Work or Errands.", style = HQType.subheadline, color = HQColors.label2)
                                }
                            }
                        }
                    }
                    item { OverviewHeader("Agents") }
                    item {
                        OutlinedCard {
                            val sub = when {
                                !st.settings.ideas -> "Off"
                                (st.ideas ?: 0) == 0 -> "No ideas right now"
                                else -> "${st.ideas} ${if (st.ideas == 1) "idea" else "ideas"}"
                            }
                            AgentRow("Suggested", sub, Icons.Filled.AutoAwesome, TasksLook.tint(TodoView.Suggested)) { push(TasksRoute.Suggested) }
                            if (TodoViews.showsBots(st.tasks)) {
                                RowDivider(66)
                                val n = counts[TodoView.Bots.key] ?: 0
                                AgentRow("Bots’ Tasks", "$n ${if (n == 1) "task" else "tasks"}", Icons.Filled.Groups, HQColors.tint) { push(TasksRoute.View(TodoView.Bots)) }
                            }
                        }
                    }
                    if (st.tasks.none { !it.isDone }) item {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Filled.Checklist, null, tint = HQColors.label3, modifier = Modifier.size(64.dp))
                            Spacer(Modifier.height(14.dp))
                            Text("No Tasks", style = HQType.title2, color = HQColors.label)
                            Spacer(Modifier.height(8.dp))
                            Text("Add what you need to do. Bots add tasks from your chats too, and get their part ready for you.",
                                style = HQType.callout.copy(fontSize = 17.sp, lineHeight = 23.sp), color = HQColors.label2, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(20.dp))
                            Box(Modifier.height(48.dp).clip(CircleShape).background(TasksLook.tint(TodoView.Today)).tap { push(TasksRoute.New(null, null)) }.padding(horizontal = 26.dp), Alignment.Center) {
                                Text("New Task", style = HQType.headline.copy(fontSize = 19.sp), color = Color.White)
                            }
                        }
                    }
                }
            }
        }
    }
    naming?.let { (id, start) ->
        NameDialog(if (id == null) "New List" else "Rename List", start, if (id == null) "Add" else "Save", { naming = null }) { name ->
            naming = null
            scope.launch { if (id == null) store.addList(name) else store.renameList(id, name) }
        }
    }
    deleting?.let { s ->
        ConfirmDialog("Delete “${s.name}”?", "Its tasks stay, in Inbox.", "Delete List", { deleting = null }) {
            deleting = null; scope.launch { store.deleteList(s.id) }
        }
    }
}

@Composable
private fun OverviewHeader(text: String) =
    Text(text, style = HQType.headline.copy(fontSize = 19.sp), color = HQColors.label2, modifier = Modifier.padding(start = 22.dp, top = 18.dp, bottom = 10.dp))

/** A card with the overview's hairline edge (the iOS Tasks cards). */
@Composable
private fun OutlinedCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceContainer)
        .border(0.5.dp, HQColors.separator, shape).then(modifier)) { content() }
}

@Composable
private fun GlyphBox(icon: ImageVector, tint: Color) {
    Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(HQColors.fill3).border(0.5.dp, HQColors.separator, RoundedCornerShape(10.dp)), Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun SmartCard(title: String, icon: ImageVector, tint: Color, count: Int, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Box(modifier.height(108.dp).clip(shape).background(MaterialTheme.colorScheme.surfaceContainer).border(0.5.dp, HQColors.separator, shape).tap(onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 14.dp)) {
        Box(Modifier.align(Alignment.TopStart)) { GlyphBox(icon, tint) }
        Text("$count", style = HQType.title2.copy(fontSize = 28.sp), color = HQColors.label, modifier = Modifier.align(Alignment.TopEnd))
        Text(title, style = HQType.title3.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.align(Alignment.BottomStart))
        Box(Modifier.align(Alignment.BottomEnd).padding(bottom = 6.dp).size(7.dp).clip(CircleShape).background(tint))
    }
}

@Composable
private fun ListRow(s: TodoUserSection, count: Int, onRename: () -> Unit, onDelete: () -> Unit, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(TasksLook.listTint(s)), Alignment.Center) {
            Icon(Icons.Rounded.FormatListBulleted, null, tint = Color.White, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(16.dp))
        Text(s.name, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("$count", style = HQType.body, color = HQColors.label2)
        Box {
            Box(Modifier.size(36.dp).clip(CircleShape).tap { menu = true }, Alignment.Center) {
                Icon(Icons.Rounded.MoreHoriz, "List actions", tint = HQColors.label2, modifier = Modifier.size(20.dp))
            }
            HQMenu(menu, { menu = false }) {
                HQMenuItem("Rename…", Icons.Rounded.Edit) { menu = false; onRename() }
                HQMenuItem("Delete List…", Icons.Rounded.DeleteOutline, destructive = true) { menu = false; onDelete() }
            }
        }
    }
}

@Composable
private fun AgentRow(title: String, subtitle: String, icon: ImageVector, tint: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        GlyphBox(icon, tint)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = HQType.title3.copy(fontWeight = FontWeight.Medium), color = HQColors.label)
            Text(subtitle, style = HQType.subheadline, color = HQColors.label2)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(24.dp))
    }
}

@Composable
internal fun SearchField(query: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(44.dp).glass(CircleShape).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, tint = HQColors.label2, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text("Search Tasks", style = HQType.body, color = HQColors.label3)
            BasicTextField(query, onChange, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth())
        }
        if (query.isNotEmpty()) Icon(Icons.Rounded.Close, "Clear", tint = HQColors.label2, modifier = Modifier.size(18.dp).tap { onChange("") })
    }
}

/** One view's tasks (Today, Upcoming, Inbox, a list, Bots' Tasks), grouped as upstream's `TodoViews.groups`. */
@Composable
private fun TaskListPage(store: TasksStore, view: TodoView, zone: ZoneId, botName: (String?) -> String, push: (TasksRoute) -> Unit, back: () -> Unit, env: TasksEnv) {
    val st by store.state.collectAsState()
    var answeredToday by remember { mutableStateOf<String?>(null) }
    val now = Instant.now()
    val groups = TodoViews.groups(st.tasks, view, st.sections, emptyList(), now, st.settings.sort, zone = zone)
    val title = TodoViews.title(view, st.sections)
    val section = (view as? TodoView.List)?.id
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TasksBar(title, back) {
            GlassCircleButton(Icons.Rounded.Add, "New Task") {
                push(TasksRoute.New(section, if (view == TodoView.Today) java.time.LocalDate.now(zone).toString() else null))
            }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            // [goals step 3] A goal's offer at the top of Today, one at a time; the one you just answered keeps its Undo.
            if (view == TodoView.Today && st.goalBots) {
                val offer = net.sitekings.hermeshq.more.GoalOffers.today(st.offers, st.goals.orEmpty())
                    ?: answeredToday?.let { id -> st.offers.firstOrNull { it.id == id && !it.isWaiting } }
                if (offer != null) item(key = "offer-${offer.id}") {
                    GoalOfferHost(env, offer, onAnswered = { answeredToday = offer.id }) {
                        offer.goal?.let { push(TasksRoute.Goal(it)) } ?: offer.sessionId?.let { env.openChat(it, offer.bot, offer.title) }
                    }
                }
            }
            if (view == TodoView.Today && net.sitekings.hermeshq.more.GoalShelf.shows(false, st.goals)) item(key = "goals") {
                GoalShelfRow(env, st.goals.orEmpty(), st.tasks)
            }
            if (groups.isEmpty()) item { PageState(title, TodoViews.emptyText(view, title), TasksLook.icon(view)) }
            groups.forEach { g ->
                item(key = g.kind.toString()) {
                    val head = TodoViews.heading(g.kind, now, zone, st.sections, botName)
                    TaskGroupCard(head, g.tasks, store, st.sections, zone, botName, more = g.more) { push(TasksRoute.Task(it.id)) }
                }
            }
        }
    }
}

@Composable
private fun TaskGroupCard(
    header: String?, tasks: List<TodoTask>, store: TasksStore, sections: List<TodoUserSection>, zone: ZoneId, botName: (String?) -> String,
    more: Int = 0, open: (TodoTask) -> Unit,
) {
    val listName = { id: String? -> sections.firstOrNull { it.id == id }?.name }
    MoreGroup(header = header, footer = if (more > 0) "$more more" else null) {
        tasks.forEachIndexed { i, t ->
            if (i > 0) RowDivider(58)
            TaskRow(t, store, zone, botName, sections.firstOrNull { it.id == t.section }, listName(t.section)) { open(t) }
        }
    }
}

@Composable
internal fun TaskRow(t: TodoTask, store: TasksStore, zone: ZoneId, botName: (String?) -> String, list: TodoUserSection?, listName: String?, onClick: () -> Unit) {
    val scope = rememberCoroutineScope()
    val now = Instant.now()
    val tint = TasksLook.listTint(list)
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(CircleShape).tap { scope.launch { store.setDone(t, !t.isDone) } }, Alignment.Center) {
            if (t.isDone) Icon(Icons.Filled.CheckCircle, "Mark Not Done", tint = tint, modifier = Modifier.size(26.dp))
            else Icon(Icons.Rounded.RadioButtonUnchecked, "Mark Done", tint = HQColors.label3, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            val mark = TodoViews.priorityMark(if (t.isDone) 0 else t.priority)
            Text((mark?.let { "$it " } ?: "") + t.title.ifBlank { "Untitled" }, style = HQType.body,
                color = if (t.isDone) HQColors.label2 else HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis,
                textDecoration = if (t.isDone) TextDecoration.LineThrough else null)
            val sub = listOfNotNull(TodoViews.subtitle(t, now, zone, botName), listName).joinToString(" · ").ifEmpty { null }
            sub?.let {
                Text(it, style = HQType.footnote, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = when {
                        TodoViews.overdue(t, now, zone) -> HQColors.red
                        !t.isDone && (t.status == "needs_you" || t.status == "ready") && t.whoKind != "me" -> HQColors.orange
                        else -> HQColors.label2
                    })
            }
        }
    }
}

/** Suggested Tasks: the switch (settings.ideas), then the bots' ideas with Add and Dismiss. */
@Composable
private fun SuggestedPage(store: TasksStore, botName: (String?) -> String, back: () -> Unit) {
    val st by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    var ideas by remember { mutableStateOf<List<TodoIdea>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    suspend fun load() {
        if (!st.settings.ideas) { ideas = emptyList(); return }
        try { ideas = store.api().ideas().ideas; error = null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            error = net.sitekings.hermeshq.more.MoreWire.reason(e); ideas = emptyList()
        }
    }
    LaunchedEffect(st.settings.ideas) { load() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TasksBar("Suggested", back)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            item {
                MoreGroup(footer = "Each day your bots look through your chats and suggest tasks. They never add, send or change anything on their own.") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Suggested Tasks", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                        HQSwitch(st.settings.ideas) { on -> scope.launch { store.setIdeas(on) } }
                    }
                }
            }
            when {
                !st.settings.hasIdeas && st.loaded -> item { PageState("Not Available", "Update the Hermes HQ add-on to get suggested tasks.") }
                !st.settings.ideas -> item { PageState("Suggested Is Off", "Turn it on to have your bots suggest tasks from your chats.", Icons.Filled.AutoAwesome) }
                ideas == null -> item { PageState("Loading…", spinner = true) }
                error != null -> item { PageState("Can’t Load Suggestions", error, retry = { scope.launch { load() } }) }
                ideas!!.isEmpty() -> item { PageState("No Suggestions", TodoViews.emptyText(TodoView.Suggested, null), Icons.Filled.AutoAwesome) }
                else -> item {
                    MoreGroup(header = "Ideas") {
                        ideas!!.forEachIndexed { i, idea ->
                            if (i > 0) RowDivider(16)
                            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                                Text(idea.title, style = HQType.headline, color = HQColors.label)
                                val sub = listOfNotNull(idea.why.ifBlank { null }, idea.source.ifBlank { null }, idea.bot?.let(botName)).joinToString(" · ")
                                if (sub.isNotEmpty()) Text(sub, style = HQType.footnote, color = HQColors.label2)
                                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    GlassTextButton("Add", bold = true, tint = HQColors.tint) {
                                        scope.launch { runCatching { store.api().answerIdea(idea.id, true) }; store.reload(); load() }
                                    }
                                    GlassTextButton("Dismiss") { scope.launch { runCatching { store.api().answerIdea(idea.id, false) }; load() } }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NameDialog(title: String, start: String, confirm: String, dismiss: () -> Unit, done: (String) -> Unit) {
    var text by remember { mutableStateOf(start) }
    net.sitekings.hermeshq.ui.kit.HQAlertDialog(
        onDismissRequest = dismiss, title = { Text(title) },
        text = {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(HQColors.fill3).padding(12.dp)) {
                if (text.isEmpty()) Text("Name", style = HQType.body, color = HQColors.label3)
                BasicTextField(text, { text = it }, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { net.sitekings.hermeshq.ui.kit.HQAlertButton(onClick = { done(text) }, enabled = text.isNotBlank()) { Text(confirm) } },
        dismissButton = { net.sitekings.hermeshq.ui.kit.HQAlertButton(onClick = dismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun ConfirmDialog(title: String, body: String, confirm: String, dismiss: () -> Unit, done: () -> Unit) {
    net.sitekings.hermeshq.ui.kit.HQAlertDialog(
        onDismissRequest = dismiss, title = { Text(title) }, text = { Text(body) },
        confirmButton = { net.sitekings.hermeshq.ui.kit.HQAlertButton(onClick = done) { Text(confirm, color = HQColors.red) } },
        dismissButton = { net.sitekings.hermeshq.ui.kit.HQAlertButton(onClick = dismiss) { Text("Cancel") } },
    )
}

