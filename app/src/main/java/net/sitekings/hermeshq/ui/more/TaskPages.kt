package net.sitekings.hermeshq.ui.more

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.more.GoalViews
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.TaskChats
import net.sitekings.hermeshq.more.TodoBook
import net.sitekings.hermeshq.more.TodoTagPicker
import net.sitekings.hermeshq.more.TodoTask
import net.sitekings.hermeshq.more.TodoWords
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuColors
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQSegments
import net.sitekings.hermeshq.ui.kit.HQSubmenu
import net.sitekings.hermeshq.ui.kit.HQSwitch
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap
import java.time.Instant
import java.time.LocalTime

/**
 * The task's bot, on its page (upstream `TaskPage`'s chat): "Message <bot>" and Help, sent in the task's own chat — the
 * one it keeps, else a new hidden one with the bot that knows the task — then the chat opens. A first message carries
 * the task's details for the bot; the task keeps the chat's link.
 */
@Composable
internal fun TaskBotGroup(env: TasksEnv, task: TodoTask) {
    val bot = remember(task.id, env.bots) { TaskChats.bot(task, env.bots.map { it.first }) } ?: return
    val name = env.botName(task.chat?.profile ?: bot)
    val scope = rememberCoroutineScope()
    var text by remember(task.id) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    fun send(words: String) {
        val clean = words.trim()
        if (clean.isEmpty() || sending) return
        sending = true
        scope.launch {
            try {
                val kept = task.chat
                val chat = kept ?: TaskChats.create(env.connection(), bot, TodoWords.sessionTitle(task)).also { env.store.setChat(task, it) }
                env.model.chat(chat.sessionId, chat.profile, task.title).send(if (kept == null) TodoWords.askMessage(clean, task) else clean)
                text = ""
                env.openChat(chat.sessionId, chat.profile, task.title)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                env.notice("Couldn’t send it to $name. ${MoreWire.reason(e)}")
            } finally { sending = false }
        }
    }
    MoreGroup(header = name, footer = "Ask anything about this task.") {
        task.chat?.let { c ->
            ActionRow("Open Chat") { env.openChat(c.sessionId, c.profile, task.title) }
            RowDivider(16)
        }
        if (!task.isDone && task.chat == null) {
            ActionRow("Help me with “${task.title.ifBlank { "this" }}”", busy = sending) { send(TodoWords.HELP_QUESTION) }
            RowDivider(16)
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
                if (text.isEmpty()) Text("Message $name", style = HQType.body, color = HQColors.label3)
                BasicTextField(text, { text = it }, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send(text) }),
                    modifier = Modifier.fillMaxWidth())
            }
            val can = text.isNotBlank() && !sending
            Box(Modifier.size(34.dp).clip(CircleShape).background(if (can) HQColors.tint else HQColors.fill3).tap(enabled = can) { send(text) }, Alignment.Center) {
                Icon(Icons.Rounded.ArrowUpward, "Send", tint = if (can) Color.White else HQColors.label3, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** The task's goal (and milestone): No Goal, each goal, a goal's milestones in a submenu (upstream "Add to Goal"). */
@Composable
internal fun TaskGoalRow(env: TasksEnv, task: TodoTask) {
    val st by env.store.state.collectAsState()
    val goals = st.goals ?: return
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    val goal = goals.firstOrNull { it.id == task.goal }
    val words = goal?.let { g -> g.title + (g.milestone(task.milestone)?.let { " · ${it.title}" } ?: "") } ?: "No Goal"
    Box {
        FactRow("Goal", words, valueColor = HQColors.tint) { menu = true }
        HQMenu(menu, { menu = false }) {
            HQMenuItem("No Goal", checked = goal == null) { menu = false; scope.launch { env.store.setGoal(task, null, null) } }
            val open = GoalViews.groups(goals).let { it.active + it.someday }
            if (open.isNotEmpty()) HQMenuDivider()
            open.forEach { g ->
                if (g.milestones.isEmpty()) HQMenuItem(g.title, checked = g.id == task.goal) { menu = false; scope.launch { env.store.setGoal(task, g.id, null) } }
                else HQSubmenu(g.title, value = if (g.id == task.goal) "✓" else null) {
                    HQMenuItem("No Milestone", checked = g.id == task.goal && task.milestone == null) { menu = false; scope.launch { env.store.setGoal(task, g.id, null) } }
                    g.milestones.forEach { m ->
                        HQMenuItem(m.title, checked = g.id == task.goal && task.milestone == m.id) { menu = false; scope.launch { env.store.setGoal(task, g.id, m.id) } }
                    }
                }
            }
        }
    }
}

/** History (upstream `TodoHistory`): what it watches for, then what happened to it, newest first, and where it came from. */
@Composable
internal fun TaskHistoryPage(env: TasksEnv, id: String) {
    val st by env.store.state.collectAsState()
    val task = st.tasks.firstOrNull { it.id == id }
    if (task == null) { LaunchedEffect(Unit) { env.pop() }; return }
    val now = Instant.now()
    androidx.activity.compose.BackHandler(onBack = env.pop)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TasksBar("History", env.pop)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            TodoWords.watching(task)?.let { w ->
                item {
                    MoreGroup {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Visibility, null, tint = HQColors.tint, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(w, style = HQType.body, color = HQColors.label)
                        }
                    }
                }
            }
            item {
                MoreGroup(footer = TodoWords.origin(task, now, env.zone, env.botName).ifEmpty { null }) {
                    val entries = task.log.sortedByDescending { it.at }
                    if (entries.isEmpty()) NoteRow("Nothing has happened yet.")
                    entries.forEachIndexed { i, e ->
                        if (i > 0) RowDivider(16)
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Row {
                                Text(if (e.by == "you" || e.by.isEmpty()) "You" else env.botName(e.by), style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold),
                                    color = HQColors.label2, modifier = Modifier.weight(1f))
                                Text(TodoWords.ago(e.at, now, env.zone), style = HQType.footnote, color = HQColors.label3)
                            }
                            Text(e.text, style = HQType.body, color = HQColors.label, modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                }
            }
        }
    }
}

/** Completed Logbook (upstream `TaskLogbookSheet`): finished tasks by when, a search, Reopen on each. */
@Composable
internal fun TaskLogbookPage(env: TasksEnv) {
    val st by env.store.state.collectAsState()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    val now = Instant.now()
    val groups = TodoBook.logbook(st.tasks, query, now, env.zone)
    androidx.activity.compose.BackHandler(onBack = env.pop)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TasksBar("Completed Logbook", env.pop)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(44.dp).clip(CircleShape).background(HQColors.fill3).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Search, null, tint = HQColors.label2, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text("Search Completed Tasks", style = HQType.body, color = HQColors.label3)
                BasicTextField(query, { query = it }, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth())
            }
            if (query.isNotEmpty()) Icon(Icons.Rounded.Close, "Clear", tint = HQColors.label2, modifier = Modifier.size(18.dp).tap { query = "" })
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            if (groups.isEmpty()) item {
                if (query.isBlank()) PageState("No Completed Tasks", "Tasks you and your bots finish show up here, grouped by when they were done.", Icons.Outlined.Book)
                else PageState("No Matching Tasks", "Try a different word or clear your search.", Icons.Rounded.Search)
            }
            groups.forEach { g ->
                item(key = g.id) {
                    MoreGroup(header = "${g.title}  ${g.tasks.size}") {
                        g.tasks.forEachIndexed { i, t ->
                            if (i > 0) RowDivider(58)
                            Row(Modifier.fillMaxWidth().tap { env.push(TasksRoute.Task(t.id)) }.padding(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(36.dp).clip(CircleShape).tap { scope.launch { env.store.setDone(t, false) } }
                                    .semantics { contentDescription = "Reopen ${t.title}" }, Alignment.Center) {
                                    Icon(Icons.Filled.CheckCircle, null, tint = HQColors.tint, modifier = Modifier.size(26.dp))
                                }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(t.title.ifBlank { "Untitled" }, style = HQType.body, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val meta = listOfNotNull(st.sections.firstOrNull { it.id == t.section }?.name,
                                        st.goals?.firstOrNull { it.id == t.goal }?.title, t.helper?.takeIf { t.whoKind != "me" }?.let(env.botName)).joinToString(" · ")
                                    if (meta.isNotEmpty()) Text(meta, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(TodoBook.finishedLabel(t, now, env.zone), style = HQType.footnote, color = HQColors.label3)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Tags (upstream `TaskTagPickerSheet`): the task's tags, the ones in use, a field to filter or add; ten at most. */
@Composable
internal fun TaskTagsPage(env: TasksEnv, id: String) {
    val st by env.store.state.collectAsState()
    val task = st.tasks.firstOrNull { it.id == id }
    val scope = rememberCoroutineScope()
    if (task == null) { LaunchedEffect(Unit) { env.pop() }; return }
    var saved by remember { mutableStateOf<List<String>?>(null) }
    val picker = remember(id) { TodoTagPicker(task.tags, TodoBook.allTags(st.tasks)) { saved = it } }
    var tick by remember { mutableIntStateOf(0) }
    fun changed() { tick++ }
    fun save() {
        if (!picker.commit()) { changed(); return }
        val tags = saved ?: return
        env.pop()
        if (tags != task.tags) scope.launch { env.store.setTags(task, tags) }
    }
    androidx.activity.compose.BackHandler(onBack = env.pop)
    // The picker is plain state: the page reads a copy of it, taken again on each change.
    var input by remember { mutableStateOf("") }
    val footer = remember(tick) { picker.footer() }
    val selected = remember(tick) { picker.selected }
    val known = remember(tick, input) { picker.input = input; picker.filteredKnown }
    val canAdd = remember(tick, input) { picker.input = input; picker.canAddTyped && picker.slots > 0 }
    fun add() { picker.input = input; picker.addFromInput(); input = picker.input; changed() }
    fun toggle(tag: String) { picker.toggle(tag); changed() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        TasksBar("Tags", env.pop) { GlassTextButton("Save", bold = true, tint = HQColors.tint) { picker.input = input; save(); input = picker.input } }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            MoreGroup(footer = footer) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        if (input.isEmpty()) Text("Filter or add tags (e.g. hiring, q4)", style = HQType.body, color = HQColors.label3)
                        BasicTextField(input, { input = it }, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label),
                            cursorBrush = SolidColor(HQColors.tint), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { add() }), modifier = Modifier.fillMaxWidth())
                    }
                    GlassTextButton("Add", bold = true, tint = if (canAdd) HQColors.tint else HQColors.label3) { if (canAdd) add() }
                }
            }
            if (selected.isNotEmpty()) MoreGroup(header = "Tags (${selected.size}/${TodoTagPicker.MAX})") {
                selected.forEachIndexed { i, tag ->
                    if (i > 0) RowDivider(16)
                    TagRow(tag, true) { toggle(tag) }
                }
            }
            if (known.isNotEmpty()) MoreGroup(header = "Existing Tags") {
                known.forEachIndexed { i, tag ->
                    if (i > 0) RowDivider(16)
                    TagRow(tag, selected.any { it.equals(tag, ignoreCase = true) }) { toggle(tag) }
                }
            }
        }
    }
}

@Composable
private fun TagRow(tag: String, on: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("#$tag", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
        if (on) Icon(Icons.Rounded.Check, "Selected", tint = HQColors.tint, modifier = Modifier.size(20.dp))
    }
}

/**
 * Tasks Settings (upstream `TodoSettingsSheet`): Catch Tasks in Chats, Getting Tasks Ready (times a day, quiet hours) and,
 * with an add-on that has them, Suggested Tasks. Each change saves as it is made.
 */
@Composable
internal fun TasksSettingsPage(env: TasksEnv) {
    val st by env.store.state.collectAsState()
    val s = st.settings
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf<String?>(null) }
    var whoMenu by remember { mutableStateOf(false) }
    var maxMenu by remember { mutableStateOf(false) }
    fun save(vararg pairs: Pair<String, JsonElement>) { scope.launch { env.store.saveSettings(mapOf(*pairs)) } }
    androidx.activity.compose.BackHandler(onBack = env.pop)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TasksBar("Tasks Settings", env.pop) { GlassTextButton("Done", bold = true, tint = HQColors.tint) { env.pop() } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                val modes = listOf("ask" to "Ask First", "auto" to "Automatic", "off" to "Off")
                MoreGroup(header = "Catch Tasks in Chats", footer = when (s.capture) {
                    "auto" -> "When you say you need to do something, a bot adds it to Tasks, takes the part it can do, and tells you. Undo takes it back."
                    "off" -> "Bots add tasks only when you ask them to."
                    else -> "When you say you need to do something, a bot asks what it could do for it first. Pick what it should do, or just add it; skip, and nothing goes on your list."
                }) {
                    HQSegments(modes.map { it.second }, modes.indexOfFirst { it.first == s.capture }.coerceAtLeast(0), { i -> save("capture" to JsonPrimitive(modes[i].first)) },
                        Modifier.fillMaxWidth().padding(12.dp))
                }
            }
            item {
                MoreGroup(header = "Getting Tasks Ready", footer = "How often your bots may work on tasks set to get ready, across every bot. Nothing runs in the quiet hours.") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Times a Day", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                        Text(if (s.prepPerDay == 0) "Never" else "${s.prepPerDay}", style = HQType.body, color = HQColors.label2, modifier = Modifier.padding(end = 12.dp))
                        Stepper(s.prepPerDay, 0..24) { save("prep_per_day" to JsonPrimitive(it)) }
                    }
                    RowDivider(16)
                    FactRow("Quiet From", GoalBotsTime.words(s.quietStart), valueColor = HQColors.tint) { picking = "quiet_start" }
                    RowDivider(16)
                    FactRow("Quiet Until", GoalBotsTime.words(s.quietEnd), valueColor = HQColors.tint) { picking = "quiet_end" }
                }
            }
            if (s.hasIdeas) item {
                val who = env.bots.firstOrNull { it.first == s.ideasBot }?.second ?: env.botName(s.ideasBot)
                MoreGroup(header = "Suggested Tasks",
                    footer = "Once a day, $who looks through your recent chats and whatever else it can reach, like your calendar or email, and suggests a few tasks. It can’t put anything on your list itself: nothing goes there until you add it.") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Suggest Tasks", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                        HQSwitch(s.ideas) { on -> save("ideas" to JsonPrimitive(on)) }
                    }
                    if (s.ideas) {
                        if (env.bots.size > 1) {
                            RowDivider(16)
                            Box {
                                FactRow("Who Looks", who, valueColor = HQColors.tint) { whoMenu = true }
                                HQMenu(whoMenu, { whoMenu = false }) {
                                    env.bots.forEach { (p, n) -> HQMenuItem(n, checked = p == s.ideasBot) { whoMenu = false; save("ideas_bot" to JsonPrimitive(p)) } }
                                }
                            }
                        }
                        RowDivider(16)
                        FactRow("Each Day At", GoalBotsTime.words(s.ideasAt), valueColor = HQColors.tint) { picking = "ideas_at" }
                        RowDivider(16)
                        Box {
                            FactRow("Ideas a Day", "Up to ${s.ideasMax}", valueColor = HQColors.tint) { maxMenu = true }
                            HQMenu(maxMenu, { maxMenu = false }) {
                                (1..5).forEach { n -> HQMenuItem("Up to $n", checked = n == s.ideasMax) { maxMenu = false; save("ideas_max" to JsonPrimitive(n)) } }
                            }
                        }
                    }
                }
            }
        }
    }
    picking?.let { key ->
        val start = when (key) { "quiet_start" -> s.quietStart; "quiet_end" -> s.quietEnd; else -> s.ideasAt }
        TimeDialog(GoalBotsTime.parse(start), { picking = null }) { t -> picking = null; save(key to JsonPrimitive(GoalBotsTime.wire(t))) }
    }
}

/** "22:00" ⇄ 10:00 PM, as Tasks Settings shows and sends its times. */
internal object GoalBotsTime {
    fun parse(hhmm: String): LocalTime = runCatching {
        val (h, m) = hhmm.split(":").map { it.trim().toInt() }
        LocalTime.of(h.coerceIn(0, 23), m.coerceIn(0, 59))
    }.getOrDefault(LocalTime.of(8, 0))
    fun wire(t: LocalTime): String = String.format(java.util.Locale.US, "%02d:%02d", t.hour, t.minute)
    fun words(hhmm: String): String = parse(hhmm).format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US))
}

@Composable
private fun Stepper(value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(Modifier.height(32.dp).clip(RoundedCornerShape(8.dp)).background(HQColors.fill3), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(46.dp).height(32.dp).tap(enabled = value > range.first) { onChange(value - 1) }, Alignment.Center) {
            Text("−", style = HQType.title3, color = if (value > range.first) HQColors.label else HQColors.label3)
        }
        Box(Modifier.width(1.dp).height(18.dp).background(HQColors.label3))
        Box(Modifier.width(46.dp).height(32.dp).tap(enabled = value < range.last) { onChange(value + 1) }, Alignment.Center) {
            Text("+", style = HQType.title3, color = if (value < range.last) HQColors.label else HQColors.label3)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(start: LocalTime, dismiss: () -> Unit, done: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(start.hour, start.minute)
    AlertDialog(
        onDismissRequest = dismiss,
        confirmButton = { TextButton(onClick = { done(LocalTime.of(state.hour, state.minute)) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        text = { TimePicker(state) },
        shape = RoundedCornerShape(32.dp), containerColor = HQMenuColors.plate, tonalElevation = 0.dp,
    )
}
