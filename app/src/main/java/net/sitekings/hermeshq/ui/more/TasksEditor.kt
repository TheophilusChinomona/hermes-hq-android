package net.sitekings.hermeshq.ui.more

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.more.TasksStore
import net.sitekings.hermeshq.more.TodoDates
import net.sitekings.hermeshq.more.TodoStep
import net.sitekings.hermeshq.more.TodoTask
import net.sitekings.hermeshq.more.TodoViews
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQMenu
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Tag
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A task's page (upstream `TaskDetailView`), and New Task when [task] is null: title, notes, due (day and optional time),
 * list, who does it, priority, steps; Mark Done and Delete (which asks first). Edits save on Done or Back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskEditor(
    store: TasksStore, task: TodoTask?, bots: List<Pair<String, String>>, zone: ZoneId, back: () -> Unit,
    openChat: (String, String, String) -> Unit, newSection: String? = null, newDue: String? = null, env: TasksEnv,
) {
    val st by store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val startDue = TodoDates.due(task?.due ?: newDue, zone)
    var title by remember(task?.id) { mutableStateOf(task?.title ?: "") }
    var notes by remember(task?.id) { mutableStateOf(task?.notes ?: "") }
    var day by remember(task?.id) { mutableStateOf(startDue?.date?.atZone(zone)?.toLocalDate()) }
    var time by remember(task?.id) { mutableStateOf(startDue?.takeIf { it.hasTime }?.date?.atZone(zone)?.toLocalTime()) }
    var section by remember(task?.id) { mutableStateOf(task?.section ?: newSection) }
    var who by remember(task?.id) { mutableStateOf(task?.whoKind ?: "me") }
    var bot by remember(task?.id) { mutableStateOf(task?.helper ?: bots.firstOrNull()?.first ?: "default") }
    var priority by remember(task?.id) { mutableStateOf(task?.priority ?: 0) }
    val steps = remember(task?.id) { mutableStateListOf<TodoStep>().apply { addAll(task?.steps ?: emptyList()) } }
    var newStep by remember { mutableStateOf("") }
    var pickDay by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var listMenu by remember { mutableStateOf(false) }
    var whoMenu by remember { mutableStateOf(false) }
    var priorityMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pageMenu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    val due: String? = day?.let { TodoDates.wire(it, time, zone) }
    fun changes(t: TodoTask): Map<String, JsonElement> = buildMap {
        if (title.trim() != t.title) put("title", JsonPrimitive(title.trim()))
        if (notes != t.notes) put("notes", JsonPrimitive(notes))
        val was = TodoDates.due(t.due, zone)
        val now = due?.let { TodoDates.due(it, zone) }
        if (was != now) put("due", due?.let(::JsonPrimitive) ?: JsonNull)
        if (section != t.section) put("section", section?.let(::JsonPrimitive) ?: JsonNull)
        if (who != t.whoKind) put("who", JsonPrimitive(who))
        if (who != "me" && bot != t.helper) put("bot", JsonPrimitive(bot))
        if (priority != t.priority) put("priority", JsonPrimitive(priority))
        if (steps.toList() != t.steps) put("steps", TasksStore.stepsJson(steps.toList()))
    }
    fun local(t: TodoTask) = t.copy(title = title.trim(), notes = notes, due = due, section = section, who = who,
        bot = if (who == "me") t.bot else bot, priority = priority, steps = steps.toList())

    fun finish() {
        if (busy) return
        if (task == null) {
            if (title.isBlank()) { back(); return }
            busy = true
            scope.launch {
                val made = store.add(TasksStore.newTaskFields(title, notes, due, section, who, bot, priority))
                if (made != null && steps.isNotEmpty()) store.update(made, mapOf("steps" to TasksStore.stepsJson(steps.toList())), made.copy(steps = steps.toList()))
                busy = false
                if (made != null) back()
            }
        } else {
            val fields = changes(task)
            if (fields.isEmpty() || title.isBlank()) { back(); return }
            busy = true
            back()
            scope.launch { store.update(task, fields, local(task)) }
        }
    }
    androidx.activity.compose.BackHandler { finish() }
    /** Saves what was typed, then opens another page over this one (History, Tags). */
    fun go(route: TasksRoute) {
        if (task != null) {
            val fields = changes(task)
            if (fields.isNotEmpty() && title.isNotBlank()) scope.launch { store.update(task, fields, local(task)) }
        }
        env.push(route)
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        TasksBar(if (task == null) "New Task" else "", ::finish) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (task != null) Box {
                    GlassCircleButton(Icons.Rounded.MoreHoriz, "More") { pageMenu = true }
                    HQMenu(pageMenu, { pageMenu = false }) {
                        HQMenuItem("History", Icons.Rounded.History) { pageMenu = false; go(TasksRoute.History(task.id)) }
                        HQMenuItem("Tags…", Icons.Rounded.Tag) { pageMenu = false; go(TasksRoute.Tags(task.id)) }
                    }
                }
                GlassTextButton(if (task == null) "Add" else "Done", bold = true, tint = HQColors.tint) { finish() }
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
            MoreGroup {
                Field(title, { title = it }, "Title", HQType.title3.copy(fontWeight = FontWeight.SemiBold, color = HQColors.label))
                RowDivider(16)
                Field(notes, { notes = it }, "Notes", HQType.body.copy(color = HQColors.label), single = false)
            }
            if (task != null && task.whoKind != "me" && task.statusNote.isNotBlank() && !task.isDone) {
                MoreGroup(header = model(task, bots)) { NoteRow(task.statusNote.trim()) }
            }
            if (task != null) TaskBotGroup(env, task)
            MoreGroup(header = "Details") {
                PickRow("Date", day?.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)) ?: "None") { pickDay = true }
                if (day != null) {
                    RowDivider(16)
                    PickRow("Time", time?.format(DateTimeFormatter.ofPattern("h:mm a", Locale.US)) ?: "None") { pickTime = true }
                }
                RowDivider(16)
                Box {
                    PickRow("List", st.sections.firstOrNull { it.id == section }?.name ?: "Inbox") { listMenu = true }
                    HQMenu(listMenu, { listMenu = false }) {
                        HQMenuItem("Inbox", checked = section == null) { section = null; listMenu = false }
                        st.sections.forEach { s -> HQMenuItem(s.name, checked = section == s.id) { section = s.id; listMenu = false } }
                    }
                }
                RowDivider(16)
                Box {
                    val words = when (who) { "bot" -> "${botWord(bot, bots)} alone"; "together" -> "Me and ${botWord(bot, bots)}"; else -> "Me" }
                    PickRow("Who", words) { whoMenu = true }
                    HQMenu(whoMenu, { whoMenu = false }) {
                        HQMenuItem("Me", checked = who == "me") { who = "me"; whoMenu = false }
                        bots.forEach { (p, name) ->
                            HQMenuDivider()
                            HQMenuItem("Me and $name", checked = who == "together" && bot == p) { who = "together"; bot = p; whoMenu = false }
                            HQMenuItem("$name alone", checked = who == "bot" && bot == p) { who = "bot"; bot = p; whoMenu = false }
                        }
                    }
                }
                if (task != null) {
                    if (st.goals != null) { RowDivider(16); TaskGoalRow(env, task) }
                    RowDivider(16)
                    PickRow("Tags", task.tags.takeIf { it.isNotEmpty() }?.joinToString(", ") { "#$it" } ?: "None") { go(TasksRoute.Tags(task.id)) }
                }
                RowDivider(16)
                Box {
                    PickRow("Priority", TodoViews.priorityWord(priority)) { priorityMenu = true }
                    HQMenu(priorityMenu, { priorityMenu = false }) {
                        listOf(0, 1, 2, 3).forEach { p -> HQMenuItem(TodoViews.priorityWord(p), checked = priority == p) { priority = p; priorityMenu = false } }
                    }
                }
            }
            MoreGroup(header = "Steps") {
                steps.forEachIndexed { i, s ->
                    if (i > 0) RowDivider(58)
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(36.dp).tap { steps[i] = s.copy(done = !s.done) }, Alignment.Center) {
                            Icon(if (s.done) Icons.Filled.CheckCircle else Icons.Rounded.RadioButtonUnchecked, if (s.done) "Step done" else "Step not done",
                                tint = if (s.done) HQColors.tint else HQColors.label3, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.title, style = HQType.body, color = if (s.done) HQColors.label2 else HQColors.label,
                                textDecoration = if (s.done) TextDecoration.LineThrough else null)
                            if (s.who != "me") Text(botWord(task?.helper ?: bot, bots), style = HQType.footnote, color = HQColors.label2)
                        }
                        Box(Modifier.size(36.dp).tap { steps.removeAt(i) }, Alignment.Center) {
                            Icon(Icons.Rounded.Close, "Remove step", tint = HQColors.label3, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                if (steps.isNotEmpty()) RowDivider(58)
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(36.dp).tap {
                        if (newStep.isNotBlank()) { steps.add(TodoStep("s" + (System.currentTimeMillis() % 1_000_000), newStep.trim())); newStep = "" }
                    }, Alignment.Center) { Icon(Icons.Rounded.Add, "Add step", tint = HQColors.tint, modifier = Modifier.size(22.dp)) }
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) { Field(newStep, { newStep = it }, "Add Step", HQType.body.copy(color = HQColors.label), pad = false) }
                }
            }
            if (task != null) {
                if (task.chat == null && task.chatSession != null && task.chatProfile != null) {
                    MoreGroup { ActionRow("Open Chat") { openChat(task.chatSession, task.chatProfile, task.title) } }
                }
                MoreGroup {
                    ActionRow(if (task.isDone) "Mark Not Done" else "Mark Done") {
                        val t = task
                        back()
                        scope.launch { store.setDone(t, !t.isDone) }
                    }
                    RowDivider(16)
                    ActionRow("Delete Task", color = HQColors.red) { confirmDelete = true }
                }
                listOfNotNull(task.createdAt?.let { TodoDates.moment(it) }?.let { "Added " + it.atZone(zone).format(DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)) },
                    task.createdBy?.takeIf { it != "you" && it.isNotEmpty() }?.let { "by ${botWord(it, bots)}" })
                    .joinToString(" ").takeIf { it.isNotEmpty() }?.let {
                        Text(it, style = HQType.footnote, color = HQColors.label3, modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp))
                    }
            }
        }
    }

    if (pickDay) {
        val state = rememberDatePickerState(initialSelectedDateMillis = (day ?: LocalDate.now(zone)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickDay = false },
            confirmButton = { TextButton(onClick = {
                day = state.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                if (day == null) time = null
                pickDay = false
            }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { day = null; time = null; pickDay = false }) { Text("No Date") } },
        ) { DatePicker(state) }
    }
    if (pickTime) {
        val start = time ?: LocalTime.of(9, 0)
        val state = rememberTimePickerState(start.hour, start.minute)
        AlertDialog(
            onDismissRequest = { pickTime = false },
            confirmButton = { TextButton(onClick = { time = LocalTime.of(state.hour, state.minute); pickTime = false }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { time = null; pickTime = false }) { Text("No Time") } },
            text = { TimePicker(state) },
            shape = androidx.compose.foundation.shape.RoundedCornerShape(32.dp), containerColor = net.sitekings.hermeshq.ui.kit.HQMenuColors.plate, tonalElevation = 0.dp,
        )
    }
    if (confirmDelete && task != null) {
        ConfirmDialog("Delete “${task.title.ifBlank { "this task" }}”?", "This can’t be undone.", "Delete Task", { confirmDelete = false }) {
            confirmDelete = false
            back()
            scope.launch { store.delete(task) }
        }
    }
}

private fun botWord(profile: String?, bots: List<Pair<String, String>>): String =
    bots.firstOrNull { it.first == (profile ?: "default") }?.second ?: (profile ?: "default").replaceFirstChar { it.uppercase() }

private fun model(task: TodoTask, bots: List<Pair<String, String>>): String = when (task.status) {
    "needs_you" -> "${botWord(task.helper, bots)} Asks"
    "ready" -> "${botWord(task.helper, bots)} Is Ready"
    "working" -> "${botWord(task.helper, bots)} Is Working"
    else -> botWord(task.helper, bots)
}

@Composable
private fun Field(value: String, onChange: (String) -> Unit, hint: String, style: TextStyle, single: Boolean = true, pad: Boolean = true) {
    Box(Modifier.fillMaxWidth().let { if (pad) it.padding(horizontal = 16.dp, vertical = 14.dp) else it.padding(vertical = 8.dp) }
        .heightIn(min = if (single) 0.dp else 72.dp)) {
        if (value.isEmpty()) Text(hint, style = style.copy(color = HQColors.label3))
        BasicTextField(value, onChange, singleLine = single, textStyle = style, cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun PickRow(title: String, value: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        Text(title, style = HQType.body, color = HQColors.label)
        Text(value, style = HQType.body.copy(fontSize = 17.sp), color = HQColors.tint)
    }
    Spacer(Modifier.height(0.dp))
}

