package net.sitekings.hermeshq.pages.kanban

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.LaunchedEffect
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.pages.PagesRest
import net.sitekings.hermeshq.ui.LocalChatColors

/** New Task (docs/spec/1x-pages.md §4.7; upstream `App/Pages/Kanban/NewTaskSheet.swift`). */
@Composable
internal fun KanbanNewTaskPage(model: AppModel, store: KanbanStore, initialStart: String, close: () -> Unit, notify: (KanbanNotice) -> Unit) {
    val state by store.state.collectAsState()
    val colors = LocalChatColors.current
    var title by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    // null = not chosen yet (the board's resolved default); "" = No One Yet.
    var who by remember { mutableStateOf<String?>(null) }
    var start by remember { mutableStateOf(initialStart) }
    var more by remember { mutableStateOf(false) }
    var priority by remember { mutableStateOf("0") }
    var skills by remember { mutableStateOf("") }
    var goalMode by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Back does nothing while saving, as the sheet's ✕ (verify round 2).
    BackHandler(enabled = saving) {}

    val assignee = who ?: state.resolvedDefault
    val bots = (listOf(state.resolvedDefault) + state.profiles.map { it.name }).filter { it.isNotEmpty() }.distinct()

    fun add() {
        if (title.isBlank() || saving) return
        saving = true
        error = null
        val task = KanbanStore.NewTask(
            title = title, body = details, assignee = assignee.ifEmpty { null },
            priority = priority.toIntOrNull()?.coerceIn(0, 10) ?: 0,
            skills = skills.split(',').map { it.trim() }.filter { it.isNotEmpty() },
            start = start, goalMode = goalMode,
        )
        store.run({ runCatching { create(task) } }) { r ->
            saving = false
            r.onSuccess { warning ->
                close()
                warning?.takeIf { it.isNotBlank() }?.let { notify(KanbanNotice(it, millis = 5000)) }
            }.onFailure { error = "Couldn’t Add the Task. ${PagesRest.reason(it)}" }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = close, enabled = !saving) { Text("✕", fontSize = 18.sp) }
            Text("New Task", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            if (saving) net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.padding(12.dp).width(20.dp).height(20.dp), strokeWidth = 2.dp)
            else TextButton(onClick = ::add, enabled = title.isNotBlank()) { Text("Add", fontWeight = FontWeight.SemiBold) }
        }
        error?.let { Text(it, color = colors.danger, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                net.sitekings.hermeshq.ui.kit.HQField(
                    title, { title = it }, placeholder = { Text("What needs doing?") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                net.sitekings.hermeshq.ui.kit.HQField(
                    details, { details = it }, placeholder = { Text("Details (optional)") }, minLines = 3,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Label("Who Does It")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(bots, key = { it }) { p -> WhoOption(model, p, model.ownerName(p), selected = assignee == p) { who = p } }
                item(key = "") { WhoOption(model, null, "No One Yet", selected = assignee.isEmpty()) { who = "" } }
            }
            if (assignee.isEmpty()) Text("The task waits until you assign it.", fontSize = 13.sp, color = colors.secondaryText)
            Label("Start In")
            val starts = listOf("triage", "ready")
            net.sitekings.hermeshq.ui.kit.HQSegments(starts.map { KanbanModel.label(it) }, starts.indexOf(start).coerceAtLeast(0), { start = starts[it] }, Modifier.fillMaxWidth())
            Text(KanbanModel.statusHelp[start] ?: "", fontSize = 13.sp, color = colors.secondaryText)
            Text(
                if (more) "More Options ▴" else "More Options ▾", color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { more = !more }.padding(vertical = 8.dp),
            )
            if (more) {
                net.sitekings.hermeshq.ui.kit.HQField(
                    priority, { priority = it.filter(Char::isDigit).take(2) }, label = { Text("Priority (0–10)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
                net.sitekings.hermeshq.ui.kit.HQField(
                    skills, { skills = it }, label = { Text("Skills (comma separated)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Goal Mode", modifier = Modifier.weight(1f))
                    net.sitekings.hermeshq.ui.kit.HQSwitch(goalMode) { goalMode = it }
                }
                Text(
                    "The task uses this board’s workspace and the bot’s own model. Change those on the desktop board.",
                    fontSize = 13.sp, color = colors.secondaryText,
                )
            }
            Spacer(Modifier.height(net.sitekings.hermeshq.ui.TabBarClearance))
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text.uppercase(), fontSize = 12.sp, color = LocalChatColors.current.secondaryText, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun WhoOption(model: AppModel, profile: String?, name: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.width(76.dp).clip(RoundedCornerShape(12.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        AssigneeHead(model, profile, 44.dp)
        Text(name, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp))
    }
}
