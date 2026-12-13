package net.sitekings.hermeshq.ui.more

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.more.Goal
import net.sitekings.hermeshq.more.GoalBots
import net.sitekings.hermeshq.more.GoalMeasure
import net.sitekings.hermeshq.more.GoalMilestone
import net.sitekings.hermeshq.more.GoalOffer
import net.sitekings.hermeshq.more.GoalPace
import net.sitekings.hermeshq.more.GoalPlanWith
import net.sitekings.hermeshq.more.GoalReview
import net.sitekings.hermeshq.more.GoalSource
import net.sitekings.hermeshq.more.GoalState
import net.sitekings.hermeshq.more.GoalTeamPick
import net.sitekings.hermeshq.more.GoalViews
import net.sitekings.hermeshq.more.GoalWire
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.TaskChats
import net.sitekings.hermeshq.more.TasksStore
import net.sitekings.hermeshq.more.TodoChat
import net.sitekings.hermeshq.more.TodoDates
import net.sitekings.hermeshq.more.TodoIDs
import net.sitekings.hermeshq.more.TodoTask
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQSubmenu
import net.sitekings.hermeshq.ui.kit.HQSwitch
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** A goal's colour by name (upstream `TodoListColor`'s system colours). */
@Composable
internal fun goalTint(name: String?): Color {
    val dark = LocalHQDark.current
    return when (name) {
        null, "", "blue" -> if (dark) Color(0xFF0A84FF) else Color(0xFF007AFF)
        "purple" -> if (dark) Color(0xFFBF5AF2) else Color(0xFFAF52DE)
        else -> SysColors.named(name, dark, if (dark) Color(0xFF0A84FF) else Color(0xFF007AFF))
    }
}

@Composable
private fun paceColor(p: GoalPace?): Color = when (p?.tone) {
    "late" -> HQColors.red
    "behind" -> HQColors.orange
    "good" -> SysColors.green(LocalHQDark.current)
    else -> HQColors.label2
}

/** The ring: the goal's fraction in its colour over a faint track; an empty ring for no plan yet. */
@Composable
internal fun GoalRing(fraction: Double?, tint: Color, size: Dp = 28.dp, stroke: Dp = 3.5.dp) {
    val track = HQColors.fill3
    Canvas(Modifier.size(size)) {
        val w = stroke.toPx()
        val inset = w / 2
        val arcSize = Size(this.size.width - w, this.size.height - w)
        drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(w))
        val f = (fraction ?: 0.0).toFloat()
        if (f > 0f) drawArc(tint, -90f, 360f * f, false, Offset(inset, inset), arcSize, style = Stroke(w, cap = StrokeCap.Round))
    }
}

/** What Not Yet was said to on this device (upstream `GoalNotYet`, by offer key → what was under it). */
internal object GoalNotYet {
    val said = mutableStateMapOf<String, String>()
}

/** Goals: Active, Someday (paused), Achieved and Let Go, each goal with its ring and line; + New Goal. */
@Composable
internal fun GoalsPage(env: TasksEnv) {
    val st by env.store.state.collectAsState()
    val now = Instant.now()
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TasksBar("Goals", env.pop) { if (st.goals != null) GlassCircleButton(Icons.Rounded.Add, "New Goal") { env.push(TasksRoute.NewGoal) } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            val goals = st.goals
            when {
                goals == null -> item { PageState("Goals Need an Update", "Update the Hermes HQ add-on on your gateway to keep goals.", Icons.Filled.RadioButtonChecked) }
                goals.isEmpty() -> item {
                    PageState("No Goals Yet", GoalViews.EMPTY_TEXT, Icons.Filled.RadioButtonChecked, extra = {
                        Spacer(Modifier.height(16.dp))
                        GlassTextButton("New Goal", bold = true, tint = HQColors.tint) { env.push(TasksRoute.NewGoal) }
                    })
                }
                else -> {
                    val g = GoalViews.groups(goals)
                    listOf("Active" to g.active, "Someday" to g.someday, "Achieved" to g.achieved, "Let Go" to g.letGo).filter { it.second.isNotEmpty() }.forEach { (h, list) ->
                        item(key = h) {
                            MoreGroup(header = h) {
                                list.forEachIndexed { i, goal ->
                                    if (i > 0) RowDivider(58)
                                    GoalCardRow(goal, st.tasks, now, env)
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
private fun GoalCardRow(goal: Goal, tasks: List<TodoTask>, now: Instant, env: TasksEnv) {
    val tint = goalTint(goal.tint)
    val spoken = GoalViews.spoken(goal, tasks, now, env.zone)
    Row(Modifier.fillMaxWidth().tap { env.push(TasksRoute.Goal(goal.id)) }.padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically) {
        GoalRing(GoalViews.fraction(goal, tasks), if (goal.isActive) tint else tint.copy(alpha = 0.5f), 30.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(goal.title.ifBlank { "Untitled Goal" }, style = HQType.headline, color = if (goal.isActive) HQColors.label else HQColors.label2,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            val status = GoalViews.statusLine(goal, now, env.zone)
            if (status != null) Text(status, style = HQType.footnote, color = HQColors.label2)
            else {
                val pace = GoalViews.pace(goal, tasks, now, env.zone)
                Row {
                    Text(GoalViews.line(goal, tasks, now, env.zone), style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    pace?.let { Text(" · " + it.words, style = HQType.footnote, color = paceColor(it), maxLines = 1) }
                }
                GoalViews.nextTask(goal, tasks)?.let { Text("Next: " + it.title, style = HQType.footnote, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        if (env.goalBots && goal.team.isNotEmpty()) Text(env.botName(goal.team.first()).take(1), style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold),
            color = Color.White, modifier = Modifier.padding(start = 8.dp).size(22.dp).clip(CircleShape).background(tint).padding(top = 3.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Where "Add a task" is open on a goal's page: under a milestone, or under No Milestone (null). */
private data class AddSpot(val milestone: String?)

/**
 * A goal's page (upstream `GoalPlainView` + `GoalPageModel`): offers, the title led by its ring, where it stands, the
 * number with Update, the date with what is left, the Bots row, the why, the bar with one line under it, the lead's
 * "where it stands", then Milestones (the current one open with its tasks) and No Milestone (or Tasks).
 */
@Composable
internal fun GoalPage(env: TasksEnv, id: String) {
    val st by env.store.state.collectAsState()
    val scope = rememberCoroutineScope()
    var lastSeen by remember { mutableStateOf<Goal?>(null) }
    val live = st.goals?.firstOrNull { it.id == id }
    if (live != null) lastSeen = live
    val goal = live ?: lastSeen
    val gone = st.loaded && live == null
    val now = Instant.now()
    val zone = env.zone
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var editingWhy by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }
    var settingMine by remember { mutableStateOf(false) }
    var removingNumber by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var pickingDate by remember { mutableStateOf(false) }
    var milestoneDate by remember { mutableStateOf<GoalMilestone?>(null) }
    var renamingMilestone by remember { mutableStateOf<GoalMilestone?>(null) }
    var deletingMilestone by remember { mutableStateOf<GoalMilestone?>(null) }
    var adding by remember { mutableStateOf<AddSpot?>(null) }
    var newTask by remember { mutableStateOf("") }
    var addingMilestone by remember { mutableStateOf(false) }
    var newMilestone by remember { mutableStateOf("") }
    val opened = remember { mutableStateMapOf<String, Boolean>() }
    var asking by remember { mutableStateOf(false) }

    fun patch(fields: Map<String, JsonElement>) { scope.launch { env.store.patchGoal(id, fields) } }
    fun setStatus(s: GoalState) = patch(mapOf("status" to JsonPrimitive(s.wire)))
    fun saveMilestones(list: List<GoalMilestone>) = patch(mapOf("milestones" to GoalWire.milestones(list)))
    /** Sends [prompt] to the goal's lead in its own chat (made the first time and kept on the goal), then opens it. */
    fun talkToLead(prompt: String?) {
        val g = goal ?: return
        val lead = g.lead ?: return
        if (asking) return
        asking = true
        scope.launch {
            try {
                val chat = g.chat ?: TaskChats.create(env.connection(), lead, GoalBots.sessionTitle(g)).also { env.store.patchGoal(g.id, mapOf("chat" to it.json())) }
                if (prompt != null) env.model.chat(chat.sessionId, chat.profile, g.title).send(prompt)
                env.openChat(chat.sessionId, chat.profile, g.title)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                env.notice("Couldn’t open the goal’s chat. ${MoreWire.reason(e)}")
            } finally { asking = false }
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        TasksBar("Goal", env.pop) {
            if (goal != null && !gone) Box {
                GlassCircleButton(Icons.Rounded.MoreHoriz, "More") { menu = true }
                HQMenu(menu, { menu = false }) {
                    if (env.goalBots && goal.lead != null) {
                        HQMenuItem("Ask for an Update", Icons.Rounded.Refresh) { menu = false; talkToLead(GoalBots.updateRequest(goal)) }
                        HQMenuDivider()
                    }
                    if (env.goalBots && env.bots.isNotEmpty()) {
                        HQMenuItem(if (goal.team.isEmpty()) "Add Bots…" else "Bots…", Icons.Rounded.Groups) { menu = false; env.push(TasksRoute.GoalTeam(id)) }
                        HQMenuDivider()
                    }
                    HQMenuItem("Edit Goal…", Icons.Rounded.Edit) { menu = false; env.push(TasksRoute.EditGoal(id)) }
                    HQMenuDivider()
                    when (goal.state) {
                        GoalState.ACTIVE -> HQMenuItem("Pause", Icons.Outlined.PauseCircle) { menu = false; setStatus(GoalState.PAUSED) }
                        GoalState.PAUSED -> HQMenuItem("Resume", Icons.Outlined.PlayCircle) { menu = false; setStatus(GoalState.ACTIVE) }
                        else -> HQMenuItem("Make Active Again", Icons.Rounded.Undo) { menu = false; setStatus(GoalState.ACTIVE) }
                    }
                    if (goal.state != GoalState.ACHIEVED) HQMenuItem("Mark Achieved", Icons.Rounded.Verified) { menu = false; setStatus(GoalState.ACHIEVED) }
                    if (goal.state != GoalState.LET_GO) HQMenuItem("Let It Go", Icons.Outlined.Flag) { menu = false; setStatus(GoalState.LET_GO) }
                    HQMenuDivider()
                    HQMenuItem("Delete Goal…", Icons.Rounded.DeleteOutline, destructive = true) { menu = false; deleting = true }
                }
            }
        }
        if (goal == null) { PageState("Loading…", spinner = true); return@Column }
        val tasks = st.tasks
        val tint = goalTint(goal.tint)
        val fraction = GoalViews.fraction(goal, tasks)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            // The lead's "this looks done", then rule 5's own offer.
            if (!gone && env.goalBots) GoalBots.looksDone(goal)?.let { o ->
                item(key = "looks") {
                    OfferCard(GoalBots.looksDoneText(o, goal, env.botName), GoalBots.looksDoneYes(o), "Not Yet",
                        yes = { patch(mapOf("offer_answer" to JsonPrimitive("done"))) }, no = { patch(mapOf("offer_answer" to JsonPrimitive("keep"))) })
                }
            }
            // [goals step 3] Its bots' offers: what waits for it, and what you accepted (with Undo).
            if (!gone && env.goalBots) net.sitekings.hermeshq.more.GoalOffers.onGoal(st.offers, goal.id).forEach { o ->
                item(key = "goal-offer-${o.id}") { GoalOfferHost(env, o) { talkToLead(null) } }
            }
            if (!gone) GoalViews.offer(goal, tasks, GoalNotYet.said)?.let { o ->
                item(key = "offer") {
                    OfferCard(o.text, o.yes, "Not Yet", yes = {
                        when (o) {
                            is GoalOffer.Milestone -> saveMilestones(goal.milestones.map { if (it.id == o.milestone.id) it.copy(done = true) else it })
                            GoalOffer.Achieved -> setStatus(GoalState.ACHIEVED)
                        }
                    }, no = { GoalNotYet.said[o.key(goal)] = GoalViews.signature(o, goal, tasks) })
                }
            }
            item(key = "title") {
                Row(Modifier.fillMaxWidth().tap(enabled = !gone) { renaming = true }.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(contentAlignment = Alignment.Center) {
                        GoalRing(fraction, tint, 40.dp, 4.5.dp)
                    }
                    Spacer(Modifier.width(14.dp))
                    Text(goal.title.ifBlank { "Untitled Goal" }, style = HQType.title2, color = HQColors.label, modifier = Modifier.weight(1f))
                }
            }
            item(key = "facts") {
                MoreGroup {
                    var first = true
                    @Composable fun divider() { if (!first) RowDivider(52); first = false }
                    GoalViews.statusLine(goal, now, zone)?.let { words ->
                        divider()
                        GoalFactRow(if (goal.state == GoalState.PAUSED) Icons.Outlined.PauseCircle else if (goal.state == GoalState.ACHIEVED) Icons.Rounded.Verified else Icons.Outlined.Flag,
                            words, if (goal.state == GoalState.PAUSED) "Resume" else null, onEnd = { setStatus(GoalState.ACTIVE) })
                    }
                    goal.measure?.let { m ->
                        divider()
                        val bot = m.source.bot
                        GoalFactRow(Icons.Rounded.ArrowUpward, GoalViews.measureWords(m, unit = true),
                            end = if (bot == null) "Update" else listOfNotNull(m.source.what.ifBlank { null }, env.botName(bot)).joinToString(" · "),
                            endTint = bot == null, onEnd = { if (bot != null && env.goalBots) settingMine = true else updating = true },
                            sub = bot?.let { "Read by ${env.botName(it)}" + (m.source.what.takeIf { w -> w.isNotBlank() }?.let { w -> ": $w" } ?: "") })
                    }
                    GoalViews.dateRow(goal, now, zone)?.let { row ->
                        divider()
                        GoalFactRow(Icons.Outlined.CalendarMonth, row, GoalViews.left(goal, now, zone), endTint = false,
                            endColor = if (GoalViews.pace(goal, tasks, now, zone) is GoalPace.Late) HQColors.red else HQColors.label2, onClick = { pickingDate = true })
                    }
                    if (env.goalBots && env.bots.isNotEmpty()) {
                        divider()
                        val who = GoalBots.whoLine(goal, env.botName)
                        GoalFactRow(Icons.Outlined.Person, who ?: GoalBots.JUST_ME,
                            end = if (who == null) "Add Bots" else if (goal.lead != null && goal.review != null) GoalBots.reviewWords(goal.review) else null,
                            endTint = who == null, onClick = { env.push(TasksRoute.GoalTeam(id)) }, onEnd = { env.push(TasksRoute.GoalTeam(id)) })
                    }
                    if (goal.why.isNotBlank()) {
                        divider()
                        GoalFactRow(Icons.Rounded.Edit, "Why: " + goal.why, onClick = { editingWhy = true })
                    }
                    if (first) NoteRow("No plan yet")
                }
            }
            item(key = "bar") {
                Column(Modifier.padding(horizontal = 24.dp, vertical = 6.dp)) {
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(HQColors.fill3)) {
                        if ((fraction ?: 0.0) > 0) Box(Modifier.fillMaxWidth(fraction!!.toFloat()).height(8.dp).clip(CircleShape).background(tint))
                        GoalViews.evenPace(goal, now, zone)?.takeIf { goal.isActive && it in 0.0..1.0 }?.let { even ->
                            Box(Modifier.fillMaxWidth(even.toFloat().coerceAtLeast(0.01f)).height(8.dp), Alignment.CenterEnd) {
                                Box(Modifier.width(2.dp).height(8.dp).background(HQColors.label2))
                            }
                        }
                    }
                    val pace = GoalViews.pace(goal, tasks, now, zone)
                    Text(GoalViews.barLine(goal, tasks, now, zone), style = HQType.footnote, color = if (pace is GoalPace.Late) HQColors.red else HQColors.label2,
                        modifier = Modifier.padding(top = 6.dp))
                }
            }
            if (env.goalBots) goal.stands?.takeIf { it.text.isNotBlank() }?.let { s ->
                item(key = "stands") {
                    MoreGroup {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(env.botName(s.by) + (GoalBots.standsWhen(s, now, zone)?.let { " · $it" } ?: ""), style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label)
                            Text(s.text, style = HQType.subheadline, color = HQColors.label, modifier = Modifier.padding(top = 4.dp))
                            if (s.next.isNotBlank()) Text("Next: " + s.next, style = HQType.footnote, color = HQColors.label, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
            // Quiet words for what is not set.
            if (!gone) item(key = "quiet") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (goal.measure == null) QuietWord("+ Number") { env.push(TasksRoute.GoalNumber(id)) }
                    if (goal.due == null) QuietWord("+ Date") { pickingDate = true }
                    if (goal.why.isBlank()) QuietWord("+ Why") { editingWhy = true }
                    if (goal.milestones.isEmpty()) QuietWord("+ Milestones") { addingMilestone = true }
                }
            }
            if (gone) item { MoreGroup { NoteRow("This goal was deleted.") } }
            if (!gone && env.goalBots && GoalBots.showsAsk(goal, tasks)) item(key = "ask") {
                MoreGroup(footer = "Opens the goal's chat and asks for milestones and a first week of tasks.") {
                    NoteRow("No plan yet")
                    RowDivider(16)
                    ActionRow(GoalBots.askWords(env.botName(goal.lead)), busy = asking) { talkToLead(GoalBots.planRequest(goal, goal.title, now, zone)) }
                }
            }
            if (!gone && env.goalBots && goal.lead != null) item(key = "chat") {
                MoreGroup { ActionRow("Chat with ${env.botName(goal.lead)}", busy = asking) { talkToLead(null) } }
            }
            if (goal.milestones.isNotEmpty() || addingMilestone) item(key = "milestones") {
                MoreGroup(header = "Milestones") {
                    goal.milestones.forEachIndexed { i, m ->
                        if (i > 0) RowDivider(52)
                        val under = GoalViews.tasks(goal, m.id, tasks)
                        val open = opened[m.id] ?: (m.id == GoalViews.current(goal)?.id)
                        MilestoneRow(m, under, open, i, goal.milestones.size, gone,
                            toggle = { saveMilestones(goal.milestones.map { if (it.id == m.id) it.copy(done = !it.done) else it }) },
                            fold = { opened[m.id] = !open },
                            rename = { renamingMilestone = m }, date = { milestoneDate = m },
                            clearDate = { saveMilestones(goal.milestones.map { if (it.id == m.id) it.copy(due = null) else it }) },
                            move = { by -> val l = goal.milestones.toMutableList(); val to = i + by; if (to in l.indices) { java.util.Collections.swap(l, i, to); saveMilestones(l) } },
                            delete = { deletingMilestone = m }, now = now, zone = zone)
                        if (open) {
                            under.forEach { t ->
                                RowDivider(52)
                                Box(Modifier.padding(start = 28.dp)) { TaskRow(t, env.store, zone, env.botName, null, null) { env.push(TasksRoute.Task(t.id)) } }
                            }
                            if (!gone) {
                                RowDivider(52)
                                AddLine("Add a task", adding == AddSpot(m.id), newTask, { newTask = it }, { adding = AddSpot(m.id); newTask = "" }, indent = 40) {
                                    val words = newTask.trim(); newTask = ""
                                    if (words.isNotEmpty()) scope.launch { env.store.add(TasksStore.newTaskFields(words, "", null, null) + goalFields(goal.id, m.id)) }
                                }
                            }
                        }
                    }
                    if (!gone && goal.milestones.size < 30) {
                        if (goal.milestones.isNotEmpty()) RowDivider(52)
                        AddLine("Add a Milestone", addingMilestone, newMilestone, { newMilestone = it }, { addingMilestone = true; newMilestone = "" }) {
                            val words = newMilestone.trim().take(120); newMilestone = ""
                            if (words.isNotEmpty()) saveMilestones(goal.milestones + GoalMilestone(TodoIDs.local(), words))
                        }
                    }
                }
            }
            item(key = "loose") {
                val loose = GoalViews.looseTasks(goal, tasks)
                val head = if (goal.milestones.isEmpty()) "Tasks" else "No Milestone"
                MoreGroup(header = GoalViews.count(loose)?.let { "$head  $it" } ?: head) {
                    loose.forEachIndexed { i, t ->
                        if (i > 0) RowDivider(58)
                        TaskRow(t, env.store, zone, env.botName, null, null) { env.push(TasksRoute.Task(t.id)) }
                    }
                    if (!gone) {
                        if (loose.isNotEmpty()) RowDivider(58)
                        AddLine("Add a task", adding == AddSpot(null), newTask, { newTask = it }, { adding = AddSpot(null); newTask = "" }) {
                            val words = newTask.trim(); newTask = ""
                            if (words.isNotEmpty()) scope.launch { env.store.add(TasksStore.newTaskFields(words, "", null, null) + goalFields(goal.id, null)) }
                        }
                    }
                }
            }
        }

        if (renaming) NameDialog("Rename", goal.title, "Rename", { renaming = false }) { name ->
            renaming = false
            val clean = name.trim().take(200)
            if (clean.isNotEmpty() && clean != goal.title) patch(mapOf("title" to JsonPrimitive(clean)))
        }
        if (editingWhy) TextDialog("Why It Matters", goal.why, "Why it matters to you (optional)", "Done", { editingWhy = false }) { why ->
            editingWhy = false
            val clean = why.trim().replace("\n", " ").take(300)
            if (clean != goal.why) patch(mapOf("why" to JsonPrimitive(clean)))
        }
        if (updating) goal.measure?.let { m ->
            NumberDialog("Update", m, { updating = false }) { v -> updating = false; patch(mapOf("measure_now" to JsonPrimitive(v))) }
        }
        if (settingMine) goal.measure?.source?.bot?.let { bot ->
            val m = goal.measure
            HQAlertDialog(onDismissRequest = { settingMine = false }, title = { Text("Set It Yourself?") },
                text = { Text("${env.botName(bot)} reads this number${if (m.source.what.isBlank()) "" else " from ${m.source.what}"}. If you set it, the number is yours from now on and ${env.botName(bot)} stops reading it.") },
                confirmButton = { HQAlertButton(onClick = { settingMine = false; updating = true }) { Text("Set It Myself") } },
                dismissButton = { HQAlertButton(onClick = { settingMine = false }) { Text("Cancel") } })
        }
        if (removingNumber) ConfirmDialog("Remove the Number?", "The ring follows the milestones, or the tasks, instead.", "Remove Number", { removingNumber = false }) {
            removingNumber = false; patch(mapOf("measure" to JsonNull))
        }
        if (deleting) ConfirmDialog("Delete “${goal.title}”?", "Its tasks stay on your list, with no goal.", "Delete Goal", { deleting = false }) {
            deleting = false
            scope.launch { if (env.store.deleteGoal(id)) env.pop() }
        }
        if (pickingDate) DayPicker(goal.due?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }, { pickingDate = false }) { day ->
            pickingDate = false
            patch(mapOf("due" to (day?.let { JsonPrimitive(it.toString()) } ?: JsonNull)))
        }
        milestoneDate?.let { m ->
            DayPicker(m.due?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }, { milestoneDate = null }) { day ->
                milestoneDate = null
                saveMilestones(goal.milestones.map { if (it.id == m.id) it.copy(due = day?.toString()) else it })
            }
        }
        renamingMilestone?.let { m ->
            NameDialog("Rename Milestone", m.title, "Rename", { renamingMilestone = null }) { name ->
                renamingMilestone = null
                val clean = name.trim().take(120)
                if (clean.isNotEmpty() && clean != m.title) saveMilestones(goal.milestones.map { if (it.id == m.id) it.copy(title = clean) else it })
            }
        }
        deletingMilestone?.let { m ->
            ConfirmDialog("Delete “${m.title}”?", "Its tasks stay in this goal, under No Milestone.", "Delete Milestone", { deletingMilestone = null }) {
                deletingMilestone = null; saveMilestones(goal.milestones.filter { it.id != m.id })
            }
        }
    }
}

private fun goalFields(goal: String, milestone: String?): Map<String, JsonElement> =
    buildMap { put("goal", JsonPrimitive(goal)); milestone?.let { put("milestone", JsonPrimitive(it)) } }

@Composable
private fun QuietWord(text: String, onClick: () -> Unit) =
    Text(text, style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = HQColors.tint, modifier = Modifier.tap(onClick = onClick).padding(vertical = 6.dp))

@Composable
private fun GoalFactRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, end: String? = null, endTint: Boolean = true, endColor: Color = HQColors.label2,
    sub: String? = null, onClick: (() -> Unit)? = null, onEnd: (() -> Unit)? = null,
) {
    Row(Modifier.fillMaxWidth().let { if (onClick != null) it.tap(onClick = onClick) else it }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = HQColors.label2, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = HQType.body, color = HQColors.label)
            sub?.let { Text(it, style = HQType.footnote, color = HQColors.label2) }
        }
        end?.let {
            Text(it, style = if (endTint) HQType.subheadline.copy(fontWeight = FontWeight.Medium) else HQType.footnote,
                color = if (endTint) HQColors.tint else endColor, maxLines = 1,
                modifier = Modifier.padding(start = 8.dp).let { m -> if (onEnd != null) m.tap(onClick = onEnd) else m })
        }
    }
}

/** A goal's offer card wired to the store: a tap answers it (Change opens the goal's chat), Undo takes it back. */
@Composable
internal fun GoalOfferHost(env: TasksEnv, offer: net.sitekings.hermeshq.more.TodoOffer, onAnswered: () -> Unit = {}, change: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember(offer.id) { mutableStateOf(false) }
    val goal = (offer.goal ?: offer.madeGoal)?.let { id -> env.store.state.value.goals?.firstOrNull { it.id == id } }
    fun answer(action: String, plan: Boolean = true, inGoal: Boolean = true) {
        if (busy) return
        busy = true
        onAnswered()
        scope.launch { try { env.store.answerOffer(offer.id, action, plan, inGoal) } finally { busy = false } }
    }
    GoalOfferCard(offer, goal, env.botName, busy, env.zone,
        tap = { b -> if (b.action == null) change() else answer(b.action, b.plan, b.inGoal) },
        undo = { answer("undo") })
}

/** A question card: the words, the filled yes and the plain no (upstream `TaskCloseOfferCard`). */
@Composable
internal fun OfferCard(text: String, yesWord: String, noWord: String, yes: () -> Unit, no: () -> Unit) {
    MoreGroup {
        Column(Modifier.padding(16.dp)) {
            Text(text, style = HQType.subheadline, color = HQColors.label)
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.height(36.dp).clip(CircleShape).background(HQColors.tint).tap(onClick = yes).padding(horizontal = 16.dp), Alignment.Center) {
                    Text(yesWord, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
                }
                Box(Modifier.height(36.dp).clip(CircleShape).background(HQColors.fill3).tap(onClick = no).padding(horizontal = 16.dp), Alignment.Center) {
                    Text(noWord, style = HQType.subheadline, color = HQColors.label)
                }
            }
        }
    }
}

@Composable
private fun MilestoneRow(
    m: GoalMilestone, under: List<TodoTask>, open: Boolean, index: Int, count: Int, gone: Boolean,
    toggle: () -> Unit, fold: () -> Unit, rename: () -> Unit, date: () -> Unit, clearDate: () -> Unit, move: (Int) -> Unit, delete: () -> Unit,
    now: Instant, zone: ZoneId,
) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().tap(onClick = fold).padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).tap(enabled = !gone, onClick = toggle), Alignment.Center) {
            Icon(if (m.done) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, if (m.done) "Mark ${m.title} Not Done" else "Mark ${m.title} Done",
                tint = if (m.done) HQColors.tint else HQColors.label3, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(m.title, style = HQType.body, color = if (m.done) HQColors.label2 else HQColors.label, textDecoration = if (m.done) TextDecoration.LineThrough else null)
            val sub = listOfNotNull(m.due?.let { d -> TodoDates.day(d.take(10), zone)?.let { net.sitekings.hermeshq.more.TodoWords.monthDay(it, now, zone) } },
                GoalViews.count(under)?.let { "Tasks $it" }).joinToString(" · ")
            if (sub.isNotEmpty()) Text(sub, style = HQType.footnote, color = HQColors.label2)
        }
        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) "Hides its tasks" else "Shows its tasks", tint = HQColors.label3, modifier = Modifier.size(20.dp))
        if (!gone) Box {
            Box(Modifier.size(36.dp).tap { menu = true }, Alignment.Center) { Icon(Icons.Rounded.MoreHoriz, "Milestone", tint = HQColors.label2, modifier = Modifier.size(20.dp)) }
            HQMenu(menu, { menu = false }) {
                HQMenuItem(if (m.done) "Mark Not Done" else "Mark Done", Icons.Rounded.Check) { menu = false; toggle() }
                HQMenuItem("Rename…", Icons.Rounded.Edit) { menu = false; rename() }
                HQMenuItem("Set Date…", Icons.Outlined.CalendarMonth) { menu = false; date() }
                if (m.due != null) HQMenuItem("No Date", Icons.Outlined.CalendarMonth) { menu = false; clearDate() }
                HQMenuDivider()
                if (index > 0) HQMenuItem("Move Up", Icons.Rounded.ArrowUpward) { menu = false; move(-1) }
                if (index < count - 1) HQMenuItem("Move Down", Icons.Rounded.ArrowDownward) { menu = false; move(1) }
                HQMenuDivider()
                HQMenuItem("Delete Milestone…", Icons.Rounded.DeleteOutline, destructive = true) { menu = false; delete() }
            }
        }
    }
}

/** "Add a task" / "Add a Milestone": a tinted + line that opens to a field; Return adds and keeps it open. */
@Composable
private fun AddLine(label: String, open: Boolean, value: String, onChange: (String) -> Unit, onOpen: () -> Unit, indent: Int = 0, onAdd: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(enabled = !open, onClick = onOpen).padding(start = (12 + indent).dp, end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).tap(onClick = { if (open) onAdd() else onOpen() }), Alignment.Center) { Icon(Icons.Rounded.Add, label, tint = HQColors.tint, modifier = Modifier.size(22.dp)) }
        Spacer(Modifier.width(8.dp))
        if (!open) Text(label, style = HQType.body, color = HQColors.tint)
        else Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(label, style = HQType.body, color = HQColors.label3)
            BasicTextField(value, onChange, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint),
                keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { onAdd() }), modifier = Modifier.fillMaxWidth())
        }
    }
}

/** A day, or none (upstream `TodoDatePicker` with dayOnly). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DayPicker(start: LocalDate?, dismiss: () -> Unit, done: (LocalDate?) -> Unit) {
    val state = rememberDatePickerState(initialSelectedDateMillis = (start ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
        onDismissRequest = dismiss,
        confirmButton = { TextButton(onClick = { done(state.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }) }) { Text("Done") } },
        dismissButton = { TextButton(onClick = { done(null) }) { Text("No Date") } },
    ) { DatePicker(state) }
}

/** A text alert with one field (the why). */
@Composable
internal fun TextDialog(title: String, start: String, hint: String, confirm: String, dismiss: () -> Unit, message: String? = null, done: (String) -> Unit) {
    var text by remember { mutableStateOf(start) }
    HQAlertDialog(
        onDismissRequest = dismiss, title = { Text(title) },
        text = {
            Column {
            message?.let { Text(it, modifier = Modifier.padding(bottom = 10.dp)) }
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(HQColors.fill3).padding(12.dp)) {
                if (text.isEmpty()) Text(hint, style = HQType.body, color = HQColors.label3)
                BasicTextField(text, { text = it }, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth())
            }
            }
        },
        confirmButton = { HQAlertButton(onClick = { done(text) }) { Text(confirm) } },
        dismissButton = { HQAlertButton(onClick = dismiss) { Text("Cancel") } },
    )
}

/** Upstream `GoalNumberText`: a number as typed ("1,200.5", "$40") and as shown for editing. */
internal object GoalNumberText {
    fun read(text: String): Double? = text.replace(",", "").replace("$", "").trim().toDoubleOrNull()
    fun edit(v: Double): String = if (v == Math.floor(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString() else v.toString()
}

/** Update: where the number stands now, with its unit and what it was. */
@Composable
private fun NumberDialog(title: String, m: GoalMeasure, dismiss: () -> Unit, done: (Double) -> Unit) {
    var text by remember { mutableStateOf(GoalNumberText.edit(m.now)) }
    val value = GoalNumberText.read(text)
    HQAlertDialog(
        onDismissRequest = dismiss, title = { Text(title) },
        text = {
            Column {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(HQColors.fill3).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(text, { text = it }, singleLine = true, textStyle = HQType.title3.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    if (m.unit.isNotEmpty() && m.unit != "$") Text(m.unit, style = HQType.body, color = HQColors.label2)
                }
                Text("Was " + GoalViews.measureWords(m, unit = true) + ".", style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(top = 6.dp))
            }
        },
        confirmButton = { HQAlertButton(onClick = { value?.let(done) }, enabled = value != null) { Text("Update") } },
        dismissButton = { HQAlertButton(onClick = dismiss) { Text("Cancel") } },
    )
}

/** The number itself (+ Number, Edit Number…): unit, from, to, and where it stands now. */
@Composable
internal fun GoalNumberPage(env: TasksEnv, id: String) {
    val st by env.store.state.collectAsState()
    val goal = st.goals?.firstOrNull { it.id == id }
    val scope = rememberCoroutineScope()
    val m = goal?.measure
    var unit by remember { mutableStateOf(m?.unit ?: "") }
    var from by remember { mutableStateOf(m?.let { GoalNumberText.edit(it.start) } ?: "0") }
    var to by remember { mutableStateOf(m?.let { GoalNumberText.edit(it.target) } ?: "") }
    var now by remember { mutableStateOf(m?.let { GoalNumberText.edit(it.now) } ?: "") }
    var removing by remember { mutableStateOf(false) }
    val ok = GoalNumberText.read(from) != null && GoalNumberText.read(to) != null
    NumberForm(if (m == null) "Add a Number" else "Edit Number", unit, { unit = it }, from, { from = it }, to, { to = it }, now, { now = it }, ok, env.pop,
        onRemove = if (m != null) ({ removing = true }) else null) {
        val start = GoalNumberText.read(from) ?: return@NumberForm
        val target = GoalNumberText.read(to) ?: return@NumberForm
        val measure = GoalMeasure(unit.trim(), start, target, GoalNumberText.read(now) ?: start)
        env.pop()
        scope.launch { env.store.patchGoal(id, mapOf("measure" to GoalWire.measure(measure))) }
    }
    if (removing) ConfirmDialog("Remove the Number?", "The ring follows the milestones, or the tasks, instead.", "Remove Number", { removing = false }) {
        removing = false; env.pop(); scope.launch { env.store.patchGoal(id, mapOf("measure" to JsonNull)) }
    }
}

@Composable
private fun NumberForm(
    title: String, unit: String, onUnit: (String) -> Unit, from: String, onFrom: (String) -> Unit, to: String, onTo: (String) -> Unit,
    now: String, onNow: (String) -> Unit, ok: Boolean, back: () -> Unit, onRemove: (() -> Unit)?, save: () -> Unit,
) {
    androidx.activity.compose.BackHandler(onBack = back)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        TasksBar(title, back) { GlassTextButton("Done", bold = true, tint = if (ok) HQColors.tint else HQColors.label3) { if (ok) save() } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                MoreGroup(footer = "The ring follows this number: how far it has come from where it started. A target under the start counts down (a weight to lose).") {
                    LabeledField("Unit", unit, onUnit, "testers, lbs, \$", KeyboardType.Text)
                    RowDivider(16)
                    LabeledField("From", from, onFrom, "0", KeyboardType.Decimal)
                    RowDivider(16)
                    LabeledField("To", to, onTo, "1,000", KeyboardType.Decimal)
                    RowDivider(16)
                    LabeledField("Now", now, onNow, from.ifBlank { "0" }, KeyboardType.Decimal)
                }
            }
            onRemove?.let { item { MoreGroup { ActionRow("Remove Number", color = HQColors.red, onClick = it) } } }
        }
    }
}

@Composable
private fun LabeledField(label: String, value: String, onChange: (String) -> Unit, hint: String, type: KeyboardType) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = HQType.body, color = HQColors.label, modifier = Modifier.width(96.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(hint, style = HQType.body, color = HQColors.label3)
            BasicTextField(value, onChange, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint),
                keyboardOptions = KeyboardOptions(keyboardType = type), modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * New Goal (upstream `NewGoalSheet`): the goal's line, why it matters, with the add-on's bots Who's Helping? (a chip per
 * bot and Just Me, a quiet line under it), the date and the number. On Add the goal's page opens; with a lead the lead
 * is asked for a plan in the goal's own chat.
 */
@Composable
internal fun NewGoalPage(env: TasksEnv) {
    val st by env.store.state.collectAsState()
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("hq.goals", android.content.Context.MODE_PRIVATE) }
    var title by remember { mutableStateOf("") }
    var why by remember { mutableStateOf("") }
    var due by remember { mutableStateOf<LocalDate?>(null) }
    var measure by remember { mutableStateOf<GoalMeasure?>(null) }
    var team by remember { mutableStateOf(GoalPlanWith.start(GoalPlanWith.read(prefs.getString("planWith", null)), env.bots.map { it.first })) }
    var dateMenu by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var numbering by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val now = Instant.now()

    fun add() {
        val clean = title.trim()
        if (clean.isEmpty() || saving) return
        saving = true
        prefs.edit().putString("planWith", GoalPlanWith.stored(team)).apply()
        val fields = GoalWire.newGoal(clean.take(200), why.trim().take(300), due?.toString(), GoalViews.nextColor(st.goals.orEmpty()), measure = measure).toMutableMap()
        if (env.goalBots && team.isNotEmpty()) {
            val pick = GoalTeamPick.of(team)
            fields["lead"] = JsonPrimitive(pick.lead!!)
            fields["helpers"] = kotlinx.serialization.json.JsonArray(pick.helpers.map(::JsonPrimitive))
        }
        scope.launch {
            val made = env.store.addGoal(fields)
            saving = false
            if (made == null) return@launch
            env.replaceTop(TasksRoute.Goal(made.id))
            val lead = made.lead ?: return@launch
            // The lead plans it: a hidden-titled chat of its own, asked for a plan.
            runCatching {
                val chat = TaskChats.create(env.connection(), lead, GoalBots.sessionTitle(made))
                env.store.patchGoal(made.id, mapOf("chat" to chat.json()))
                env.model.chat(chat.sessionId, chat.profile, made.title).send(GoalBots.planRequest(made, clean, Instant.now(), env.zone))
            }.onFailure { env.notice("Couldn’t ask ${env.botName(lead)} for a plan. ${MoreWire.reason(it)}") }
        }
    }

    androidx.activity.compose.BackHandler(onBack = env.pop)
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        TasksBar("New Goal", env.pop) {
            GlassTextButton("Add", bold = true, tint = if (title.isNotBlank() && !saving) HQColors.tint else HQColors.label3) { add() }
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                MoreGroup {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                        if (title.isEmpty()) Text("What's your goal? Like “Run a 5K”", style = HQType.title3, color = HQColors.label3)
                        BasicTextField(title, { title = it }, textStyle = HQType.title3.copy(color = HQColors.label, fontWeight = FontWeight.SemiBold),
                            cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth())
                    }
                    RowDivider(16)
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                        if (why.isEmpty()) Text("Why it matters to you (optional)", style = HQType.body, color = HQColors.label3)
                        BasicTextField(why, { why = it }, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            if (env.goalBots && env.bots.isNotEmpty()) item {
                MoreGroup(header = "Who's Helping?", footer = GoalPlanWith.note(team) { env.botName(it) }) {
                    FlowChips {
                        Chip(GoalBots.JUST_ME, team.isEmpty()) { team = emptyList() }
                        env.bots.forEach { (p, name) ->
                            val pick = GoalTeamPick.of(team)
                            Chip(if (pick.lead == p) "$name · Leads" else name, pick.has(p)) { team = pick.toggle(p).team }
                        }
                    }
                }
            }
            item {
                MoreGroup {
                    Box {
                        FactRow("Date", due?.let { "By " + it.format(java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d", java.util.Locale.US)) } ?: "No Date", valueColor = HQColors.tint) { dateMenu = true }
                        HQMenu(dateMenu, { dateMenu = false }) {
                            val today = LocalDate.now(env.zone)
                            HQMenuItem("No Date", checked = due == null) { dateMenu = false; due = null }
                            HQMenuItem("In a Month") { dateMenu = false; due = today.plusMonths(1) }
                            HQMenuItem("In 3 Months") { dateMenu = false; due = today.plusMonths(3) }
                            HQMenuItem("End of the Year") { dateMenu = false; due = LocalDate.of(today.year, 12, 31) }
                            HQMenuDivider()
                            HQMenuItem("Choose Date…", Icons.Outlined.CalendarMonth) { dateMenu = false; picking = true }
                        }
                    }
                    RowDivider(16)
                    FactRow("Number", measure?.let { GoalViews.measureWords(it, unit = true) } ?: "No Number", valueColor = HQColors.tint) { numbering = true }
                }
            }
        }
    }
    if (picking) DayPicker(due, { picking = false }) { picking = false; due = it }
    if (numbering) NumberSheetDialog(measure, { numbering = false }) { numbering = false; measure = it }
}

/** New Goal's Number: unit, from, to in one alert (null clears it). */
@Composable
private fun NumberSheetDialog(start: GoalMeasure?, dismiss: () -> Unit, done: (GoalMeasure?) -> Unit) {
    var unit by remember { mutableStateOf(start?.unit ?: "") }
    var from by remember { mutableStateOf(start?.let { GoalNumberText.edit(it.start) } ?: "0") }
    var to by remember { mutableStateOf(start?.let { GoalNumberText.edit(it.target) } ?: "") }
    val a = GoalNumberText.read(from); val b = GoalNumberText.read(to)
    HQAlertDialog(onDismissRequest = dismiss, title = { Text("Number") },
        text = {
            Column(Modifier.clip(RoundedCornerShape(12.dp)).background(HQColors.fill3)) {
                LabeledField("Unit", unit, { unit = it }, "testers", KeyboardType.Text)
                LabeledField("From", from, { from = it }, "0", KeyboardType.Decimal)
                LabeledField("To", to, { to = it }, "1,000", KeyboardType.Decimal)
            }
        },
        confirmButton = { HQAlertButton(onClick = { if (a != null && b != null) done(GoalMeasure(unit.trim(), a, b, a)) }, enabled = a != null && b != null) { Text("Set") } },
        dismissButton = { HQAlertButton(onClick = { done(null) }) { Text(if (start == null) "Cancel" else "No Number") } },
    )
}

@Composable
private fun FlowChips(content: @Composable () -> Unit) {
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
internal fun Chip(label: String, on: Boolean, onClick: () -> Unit) {
    Row(Modifier.clip(CircleShape).background(if (on) HQColors.tint.copy(alpha = 0.16f) else HQColors.fill3).tap(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (on) { Icon(Icons.Rounded.Check, null, tint = HQColors.tint, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
        Text(label, style = HQType.footnote.copy(fontWeight = FontWeight.Medium), color = if (on) HQColors.tint else HQColors.label, maxLines = 1)
    }
}

/**
 * Edit Goal… (upstream `GoalEditView`): name, colour, with the add-on's bots the Bots row, Check-in, New Tasks, Number
 * From and Tell My Other Bots; Pause Goal / Resume Goal; Delete Goal…. Each change saves as you make it.
 */
@Composable
internal fun EditGoalPage(env: TasksEnv, id: String) {
    val st by env.store.state.collectAsState()
    val goal = st.goals?.firstOrNull { it.id == id }
    val scope = rememberCoroutineScope()
    if (goal == null) { LaunchedEffect(Unit) { env.pop() }; return }
    var name by remember { mutableStateOf(goal.title) }
    var deleting by remember { mutableStateOf(false) }
    var reviewMenu by remember { mutableStateOf(false) }
    var addsMenu by remember { mutableStateOf(false) }
    var sourceMenu by remember { mutableStateOf(false) }
    var askWhere by remember { mutableStateOf<String?>(null) }
    fun patch(fields: Map<String, JsonElement>) { scope.launch { env.store.patchGoal(id, fields) } }
    fun commitName() { val c = name.trim().take(200); if (c.isNotEmpty() && c != goal.title) patch(mapOf("title" to JsonPrimitive(c))) }
    fun close() { commitName(); env.pop() }
    androidx.activity.compose.BackHandler { close() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).imePadding()) {
        TasksBar("Edit Goal", ::close) { GlassTextButton("Done", bold = true, tint = HQColors.tint) { close() } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                MoreGroup {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        GoalRing(GoalViews.fraction(goal, st.tasks), goalTint(goal.tint), 24.dp, 3.dp)
                        Spacer(Modifier.width(12.dp))
                        Box(Modifier.weight(1f)) {
                            if (name.isEmpty()) Text("Goal", style = HQType.body, color = HQColors.label3)
                            BasicTextField(name, { name = it }, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint),
                                keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { commitName() }), modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            item {
                MoreGroup(header = "Colour", footer = "The ring, the bar and the goal’s mark take this colour.") {
                    Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        GoalViews.COLORS.forEach { c ->
                            Box(Modifier.size(28.dp).clip(CircleShape).background(goalTint(c)).tap { patch(mapOf("color" to JsonPrimitive(c))) }
                                .semantics { contentDescription = c.replaceFirstChar { it.uppercase() } }, Alignment.Center) {
                                if (goal.tint == c) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
            if (env.goalBots && env.bots.isNotEmpty()) {
                item {
                    MoreGroup(footer = "The lead plans, checks in and keeps the goal’s page. Helpers take tasks.") {
                        FactRow("Bots", if (goal.team.isEmpty()) "Add Bots" else GoalBots.whoLine(goal, env.botName) ?: GoalBots.JUST_ME,
                            valueColor = if (goal.team.isEmpty()) HQColors.tint else HQColors.label2) { env.push(TasksRoute.GoalTeam(id)) }
                        if (goal.lead != null) {
                            RowDivider(16)
                            Box {
                                FactRow("Check-in", GoalBots.reviewWords(goal.review)) { reviewMenu = true }
                                HQMenu(reviewMenu, { reviewMenu = false }) {
                                    HQMenuItem("Off", checked = goal.review == null) { reviewMenu = false; patch(mapOf("review" to JsonNull)) }
                                    GoalBots.WEEKDAYS.forEachIndexed { day, dayName ->
                                        HQSubmenu(dayName + "s", value = if (goal.review?.day == day) GoalBots.time(goal.review.time) else null) {
                                            GoalBots.REVIEW_TIMES.forEach { t ->
                                                HQMenuItem(GoalBots.time(t), checked = goal.review == GoalReview(day, t)) {
                                                    reviewMenu = false; patch(mapOf("review" to GoalReview(day, t).json()))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    MoreGroup(footer = "Other bots know this goal’s name and why, so they can point things to it.") {
                        Box {
                            FactRow("New Tasks", if (goal.adds == "auto") "Add Without Asking" else "Ask First") { addsMenu = true }
                            HQMenu(addsMenu, { addsMenu = false }) {
                                HQMenuItem("Ask First", checked = goal.adds != "auto") { addsMenu = false; patch(mapOf("adds" to JsonPrimitive("ask"))) }
                                HQMenuItem("Add Without Asking", checked = goal.adds == "auto") { addsMenu = false; patch(mapOf("adds" to JsonPrimitive("auto"))) }
                            }
                        }
                        goal.measure?.let { m ->
                            RowDivider(16)
                            Box {
                                FactRow("Number From", GoalBots.numberFromWords(m, env.botName)) { sourceMenu = true }
                                HQMenu(sourceMenu, { sourceMenu = false }) {
                                    HQMenuItem("You", checked = m.source.bot == null) { sourceMenu = false; patch(mapOf("measure" to kotlinx.serialization.json.JsonObject(mapOf("source" to JsonPrimitive("you"))))) }
                                    env.bots.filter { it.first in goal.team }.forEach { (p, n) ->
                                        HQMenuItem("$n…", checked = m.source.bot == p) { sourceMenu = false; askWhere = p }
                                    }
                                }
                            }
                        }
                        RowDivider(16)
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Tell My Other Bots", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                            HQSwitch(goal.knownToAll) { on -> patch(mapOf("known_to_all" to JsonPrimitive(on))) }
                        }
                    }
                }
            }
            if (goal.state == GoalState.ACTIVE || goal.state == GoalState.PAUSED) item {
                MoreGroup(footer = if (goal.state == GoalState.PAUSED) "It goes back under your active goals." else "A paused goal waits under Someday, and its tasks stay out of Today’s next tasks.") {
                    ActionRow(if (goal.state == GoalState.PAUSED) "Resume Goal" else "Pause Goal") {
                        patch(mapOf("status" to JsonPrimitive(if (goal.state == GoalState.PAUSED) "active" else "paused")))
                    }
                }
            }
            item { MoreGroup { ActionRow("Delete Goal…", color = HQColors.red) { deleting = true } } }
        }
    }
    askWhere?.let { bot ->
        TextDialog("Where Does ${env.botName(bot)} Read It?", goal.measure?.source?.takeIf { it.bot == bot }?.what ?: "", "TestFlight", "Set", { askWhere = null },
            message = "Name the place it checks, like TestFlight or your bank. It never guesses: if it can’t check, it asks you.") { what ->
            askWhere = null
            patch(mapOf("measure" to kotlinx.serialization.json.JsonObject(mapOf("source" to GoalSource(bot, what.trim()).json()))))
        }
    }
    if (deleting) ConfirmDialog("Delete “${goal.title}”?", "Its tasks stay on your list, with no goal.", "Delete Goal", { deleting = false }) {
        deleting = false
        scope.launch { if (env.store.deleteGoal(id)) { env.pop(); env.popGoal(id) } }
    }
}

/** The team sheet (upstream `GoalTeamSheet`): a tick per bot, the first ticked leads; Make Lead swaps; check-in. */
@Composable
internal fun GoalTeamPage(env: TasksEnv, id: String) {
    val st by env.store.state.collectAsState()
    val goal = st.goals?.firstOrNull { it.id == id }
    val scope = rememberCoroutineScope()
    if (goal == null) { LaunchedEffect(Unit) { env.pop() }; return }
    val start = remember { GoalTeamPick.of(goal) }
    var pick by remember { mutableStateOf(start) }
    val leadBefore = remember { goal.lead }
    fun close() {
        val fields = pick.fields(start)
        env.pop()
        if (fields.isEmpty()) return
        scope.launch {
            if (!env.store.patchGoal(id, fields)) return@launch
            // A first lead on a goal with no plan: the lead is asked for one in the goal's own chat.
            val g = env.store.goal(id) ?: return@launch
            val lead = g.lead ?: return@launch
            if (leadBefore == null && GoalBots.showsAsk(g, env.store.state.value.tasks)) runCatching {
                val chat = g.chat ?: TaskChats.create(env.connection(), lead, GoalBots.sessionTitle(g)).also { env.store.patchGoal(id, mapOf("chat" to it.json())) }
                env.model.chat(chat.sessionId, chat.profile, g.title).send(GoalBots.planRequest(g, g.title, Instant.now(), env.zone))
            }
        }
    }
    androidx.activity.compose.BackHandler { close() }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        TasksBar("Bots", ::close) { GlassTextButton("Done", bold = true, tint = HQColors.tint) { close() } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                MoreGroup(footer = GoalBots.TEAM_NOTE) {
                    env.bots.forEachIndexed { i, (p, n) ->
                        if (i > 0) RowDivider(58)
                        Row(Modifier.fillMaxWidth().tap { pick = pick.toggle(p) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(28.dp), Alignment.Center) {
                                Icon(if (pick.has(p)) Icons.Filled.CheckCircle else Icons.Outlined.CheckBoxOutlineBlank, null,
                                    tint = if (pick.has(p)) HQColors.tint else HQColors.label3, modifier = Modifier.size(22.dp))
                            }
                            Spacer(Modifier.width(14.dp))
                            Text(n, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                            when {
                                pick.lead == p -> Pill("Leads")
                                pick.has(p) -> Text("Make Lead", style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = HQColors.tint,
                                    modifier = Modifier.tap { pick = pick.makeLead(p) })
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Today's Goals shelf (upstream `GoalShelfViews`): "Goals" with "All N ›", then a row of small cards that scrolls
 * sideways (the ring, the name, the grey line and "Next: …"). A tap on a card opens its goal; a tap on "Goals" folds the
 * shelf to its heading ("Goals 3"), kept on this device.
 */
@Composable
internal fun GoalShelfRow(env: TasksEnv, goals: List<Goal>, tasks: List<TodoTask>) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("hq.goals", android.content.Context.MODE_PRIVATE) }
    var folded by remember { mutableStateOf(prefs.getBoolean("shelfFolded", false)) }
    val cards = net.sitekings.hermeshq.more.GoalShelf.cards(goals, tasks, Instant.now(), env.zone, env.goalBots)
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (folded) "Goals ${cards.size}" else "Goals", style = HQType.title3.copy(fontWeight = FontWeight.Bold), color = HQColors.label,
                modifier = Modifier.weight(1f).tap { folded = !folded; prefs.edit().putBoolean("shelfFolded", folded).apply() }
                    .semantics { contentDescription = if (folded) "Goals ${cards.size}, shows your goals" else "Goals, folds your goals to this line" })
            Text(net.sitekings.hermeshq.more.GoalShelf.allWords(goals.size) + " ›", style = HQType.subheadline, color = HQColors.tint,
                modifier = Modifier.tap { env.push(TasksRoute.Goals) })
        }
        if (!folded) androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(cards.size, key = { cards[it].id }) { i ->
                val c = cards[i]
                Column(Modifier.width(176.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surface)
                    .tap { env.push(TasksRoute.Goal(c.id)) }.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GoalRing(c.fraction, goalTint(c.color), 22.dp, 3.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(c.title, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 2,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                    Text(c.line, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    Text(c.next, style = HQType.footnote, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
