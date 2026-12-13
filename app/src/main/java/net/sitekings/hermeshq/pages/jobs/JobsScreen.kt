package net.sitekings.hermeshq.pages.jobs
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuHeader
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Delete
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.MarkEmailUnread
import net.sitekings.hermeshq.ui.kit.glass
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.ui.EmptyState
import net.sitekings.hermeshq.ui.ErrorState
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.SearchField
import java.text.Normalizer
import java.time.Instant

/** Where the Jobs tab is: the list, a job's page, the editor, or a script run's saved output. */
private sealed class JobsRoute {
    data class Detail(val key: String) : JobsRoute()
    data class Editor(val editKey: String?) : JobsRoute()
    data class Document(val key: String, val run: CronRun) : JobsRoute()
    data class FromBlueprint(val key: String) : JobsRoute()
    data object Inbox : JobsRoute()
}

/**
 * The Jobs tab (upstream App/Pages/Jobs, docs/spec/1x-pages.md §3, docs/spec/3x-jobs.md): the scheduled jobs of every
 * bot (or one), sectioned by what needs attention; a job's page with Run Now, Pause / Resume, its run history and
 * Delete; and the New Job / Edit Job editor. Runs open as chats through [openChat].
 */
@Composable
fun JobsScreen(model: AppModel, openChat: (storedId: String, profile: String, title: String) -> Unit) {
    val conn = model.connection ?: run { EmptyState("Not Connected", "Sign in to a gateway to see its jobs."); return }
    val store = remember(conn) { JobsStore.forConnection(conn, model.scope) }
    DisposableEffect(store) {
        store.show()
        onDispose { store.hide() }
    }
    val context = LocalContext.current
    LaunchedEffect(store) { store.notices.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() } }

    val stack = remember(store) { mutableStateListOf<JobsRoute>() }
    val actions = remember(store) { JobActionsState(store, model.scope) }
    var discardAsk by remember { mutableStateOf<(() -> Unit)?>(null) }
    val editorDirty = remember { mutableStateOf(false) }

    LaunchedEffect(store) {
        store.removed.collect { key ->
            if (stack.any { (it as? JobsRoute.Detail)?.key == key || (it as? JobsRoute.Editor)?.editKey == key }) {
                stack.removeAll { (it as? JobsRoute.Detail)?.key == key || (it as? JobsRoute.Editor)?.editKey == key || (it as? JobsRoute.Document)?.key == key }
                store.notice("Job Removed")
            }
        }
    }

    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
    fun back() {
        if ((stack.lastOrNull() is JobsRoute.Editor || stack.lastOrNull() is JobsRoute.FromBlueprint) && editorDirty.value) discardAsk = { editorDirty.value = false; pop() } else pop()
    }
    BackHandler(enabled = stack.isNotEmpty()) { back() }

    val state by store.state.collectAsState()
    val roster by model.roster.collectAsState()
    val bots = remember(roster.bots) { roster.bots.sortedBy { if (it.profile == "default") 0 else 1 } }
    val casing = remember(state.jobs) { JobWords.knownWordCasing(state.jobs.map(JobWords::jobTitle)) }
    val titleOf = { job: CronJob -> JobWords.humanJobTitle(JobWords.jobTitle(job), casing) }
    val pageProfile = state.scope.takeIf { it != "all" } ?: bots.firstOrNull()?.profile ?: "default"
    val inboxProfile = state.scope.takeIf { it != "all" }
    val blueprints by store.blueprints.collectAsState()
    LaunchedEffect(store, pageProfile) { store.loadBlueprints(pageProfile) }
    LaunchedEffect(store, inboxProfile, stack.size) { if (stack.isEmpty()) store.loadInbox(inboxProfile) }

    Box(Modifier.fillMaxSize()) {
        when (val top = stack.lastOrNull()) {
            null -> JobsList(model, store, state, bots, actions, titleOf,
                onOpen = { stack.add(JobsRoute.Detail(it.key)) },
                onNew = { stack.add(JobsRoute.Editor(null)) },
                onEdit = { stack.add(JobsRoute.Editor(it.key)) },
                blueprints = blueprints,
                onBlueprint = { stack.add(JobsRoute.FromBlueprint(it.key)) },
                onInbox = { stack.add(JobsRoute.Inbox) })
            is JobsRoute.Detail -> {
                val job = state.jobs.firstOrNull { it.key == top.key }
                if (job == null) EmptyState("Job Removed", "This job is no longer on your gateway.")
                else JobDetailScreen(
                    store, job, titleOf(job), actions, state, onBack = ::back,
                    onEdit = { stack.add(JobsRoute.Editor(job.key)) },
                    onOpenRun = { run ->
                        when (val opens = run.opens) {
                            CronRun.Opens.Chat -> openChat(run.id, run.profile ?: job.owner, titleOf(job))
                            is CronRun.Opens.Document -> if (!job.hermesHome.isNullOrEmpty()) stack.add(JobsRoute.Document(job.key, run))
                            CronRun.Opens.Nothing -> Unit
                        }
                    },
                )
            }
            is JobsRoute.Editor -> {
                val job = top.editKey?.let { k -> state.jobs.firstOrNull { it.key == k } }
                if (top.editKey != null && job == null) EmptyState("Job Removed", "This job is no longer on your gateway.")
                else {
                    JobEditorScreen(
                        store, job, bots, pageProfile, state.jobs, onDirty = { editorDirty.value = it }, onClose = ::back,
                        onSaved = { editorDirty.value = false; pop() },
                    )
                }
            }
            is JobsRoute.Document -> {
                val job = state.jobs.firstOrNull { it.key == top.key }
                if (job == null) EmptyState("Job Removed", "This job is no longer on your gateway.")
                else RunDocumentScreen(store, job, top.run, titleOf(job), onBack = ::back)
            }
            is JobsRoute.FromBlueprint -> {
                val blueprint = blueprints.firstOrNull { it.key == top.key }
                if (blueprint == null) EmptyState("Blueprint Unavailable", "This blueprint is no longer on your gateway.")
                else BlueprintJobScreen(store, blueprint, bots, pageProfile, onDirty = { editorDirty.value = it }, onClose = ::back,
                    onCreated = { editorDirty.value = false; pop() })
            }
            JobsRoute.Inbox -> CronInboxScreen(store.inbox, inboxProfile, onBack = ::back,
                onOpen = { item -> openChat(item.sessionId, item.profile ?: inboxProfile ?: "default", item.jobName) })
        }
    }
    JobActionDialogs(actions, titleOf, state.jobs, onDeleted = { key -> stack.removeAll { (it as? JobsRoute.Detail)?.key == key } })
    discardAsk?.let { discard ->
        HQAlertDialog(
            onDismissRequest = { discardAsk = null },
            title = { Text("Discard Changes?") },
            confirmButton = { HQAlertButton(onClick = { discardAsk = null; discard() }) { Text("Discard Changes", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { HQAlertButton(onClick = { discardAsk = null }) { Text("Keep Editing") } },
        )
    }
}

private fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

/** The list's minute clock: re-renders the rows at the top of each minute ("in 12 min" → "in 11 min"). */
@Composable
internal fun rememberMinuteClock(): Instant {
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000 - System.currentTimeMillis() % 60_000 + 50)
            now = Instant.now()
        }
    }
    return now
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JobsList(
    model: AppModel, store: JobsStore, state: JobsStore.State, bots: List<Bot>, actions: JobActionsState,
    titleOf: (CronJob) -> String, onOpen: (CronJob) -> Unit, onNew: () -> Unit, onEdit: (CronJob) -> Unit,
    blueprints: List<Blueprint>, onBlueprint: (Blueprint) -> Unit, onInbox: () -> Unit,
) {
    val colors = LocalChatColors.current
    val now = rememberMinuteClock()
    var query by remember { mutableStateOf("") }
    var showCompleted by remember { mutableStateOf(false) }
    val q = fold(query.trim())
    val sorted = remember(state.jobs) { state.jobs.sortedWith { a, b -> titleOf(a).compareTo(titleOf(b), ignoreCase = true) } }
    val shown = if (q.isEmpty()) sorted else sorted.filter { job ->
        listOf(JobWords.jobTitle(job), titleOf(job), job.prompt ?: "", JobWords.scheduleDisplay(job), job.schedule?.expr ?: "", job.deliver ?: "")
            .any { fold(it).contains(q) }
    }
    val sections = shown.groupBy { JobWords.section(it, now) }
    val scopeBot = bots.firstOrNull { it.profile == state.scope }
    val inboxUnread by store.inboxUnread.collectAsState()
    val templates = if (state.loaded) blueprints.filter { JobBlueprints.matches(it, query.trim().lowercase()) } else emptyList()

    Column(Modifier.fillMaxSize()) {
        var searching by remember { mutableStateOf(false) }
        val jobsList = androidx.compose.foundation.lazy.rememberLazyListState()
        net.sitekings.hermeshq.ui.kit.LargeTitleHeader("Jobs", collapsed = net.sitekings.hermeshq.ui.kit.rememberTitleCollapsed(jobsList)) {
            if (bots.size >= 2) { ScopePill(bots, state.scope, onPick = { store.setScope(it) }); Spacer(Modifier.width(8.dp)) }
            val search = androidx.compose.material.icons.Icons.Rounded.Search to ("Search" to { searching = !searching; if (!searching) query = "" })
            val add = androidx.compose.material.icons.Icons.Rounded.Add to ("New Job" to onNew)
            val unread = inboxUnread
            if (unread == null) net.sitekings.hermeshq.ui.kit.GlassActions(search, add)
            else net.sitekings.hermeshq.ui.kit.GlassActions(
                (if (unread > 0) androidx.compose.material.icons.Icons.Rounded.MarkEmailUnread else androidx.compose.material.icons.Icons.Rounded.Inbox) to
                    ((if (unread > 0) "Inbox, $unread unread" else "Inbox") to onInbox),
                search, add,
            )
        }
        if (searching) SearchField(query, { query = it }, "Search jobs", autoFocus = true)
        when {
            !state.loaded && state.error == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { net.sitekings.hermeshq.ui.kit.ActivitySpinner() }
            !state.loaded -> ErrorState("Couldn’t Load Jobs\n${state.error}") { store.refresh() }
            state.jobs.isEmpty() && templates.isEmpty() -> EmptyState("No Jobs", "Jobs run a prompt${scopeBot?.let { " for ${it.name}" } ?: ""} on a schedule. Tap + to make one.")
            state.jobs.isEmpty() -> LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = net.sitekings.hermeshq.ui.TabBarClearance)) {
                item("empty") { net.sitekings.hermeshq.settings.SectionFooter("Jobs run a prompt${scopeBot?.let { " for ${it.name}" } ?: ""} on a schedule. Tap + to write one, or start from a blueprint.") }
                item("blueprints") { BlueprintsGroup(templates, onBlueprint) }
            }
            shown.isEmpty() && templates.isEmpty() -> EmptyState("No Results for “${query.trim()}”", "Check the spelling, or try another word.")
            else -> PullToRefreshBox(isRefreshing = state.loading, onRefresh = { store.refresh() }, modifier = Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize(), state = jobsList, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = net.sitekings.hermeshq.ui.TabBarClearance)) {
                    if (state.error != null) item("stale") {
                        Text(
                            "Couldn’t refresh. Showing what was saved.", fontSize = 13.sp, color = colors.secondaryText,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }
                    for (section in JobWords.Section.entries) {
                        val rows = sections[section] ?: continue
                        val folded = section == JobWords.Section.COMPLETED && !showCompleted && q.isEmpty()
                        item("h-${section.name}") {
                            SectionHeader(section, rows.size, folded = section == JobWords.Section.COMPLETED && q.isEmpty(), open = showCompleted) {
                                showCompleted = !showCompleted
                            }
                        }
                        if (!folded) items(rows, key = { it.key }) { job ->
                            JobRow(job, titleOf(job), now, state, bots, actions, onOpen = { onOpen(job) }, onEdit = { onEdit(job) })
                        }
                    }
                    if (templates.isNotEmpty()) item("blueprints") { BlueprintsGroup(templates, onBlueprint) }
                }
            }
        }
    }
}

internal fun jobsCount(n: Int) = if (n == 1) "1 Job" else "$n Jobs"

@Composable
private fun ScopePill(bots: List<Bot>, scope: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = if (scope == "all") "All Bots" else bots.firstOrNull { it.profile == scope }?.name ?: "All Bots"
    Box {
        Text(
            label, style = net.sitekings.hermeshq.ui.kit.HQType.subheadline.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.height(44.dp).glass(RoundedCornerShape(50)).clickable { open = true }
                .padding(horizontal = 14.dp).wrapContentHeight(Alignment.CenterVertically),
        )
        HQMenu(expanded = open, onDismissRequest = { open = false }) {
            HQMenuItem("All Bots", checked = scope == "all") { open = false; onPick("all") }
            HQMenuDivider()
            bots.forEach { bot ->
                HQMenuItem(bot.name, leading = { HeadView(Head.forBot(bot), 24.dp) }, checked = scope == bot.profile) { open = false; onPick(bot.profile) }
            }
        }
    }
}

@Composable
private fun SectionHeader(section: JobWords.Section, count: Int, folded: Boolean, open: Boolean, onToggle: () -> Unit) {
    val colors = LocalChatColors.current
    if (folded && !open) {
        Text(
            "Show $count Completed ⌄", color = MaterialTheme.colorScheme.primary, fontSize = 15.sp,
            modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 20.dp, vertical = 14.dp),
        )
        return
    }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 20.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        when (section) {
            JobWords.Section.NEEDS_ATTENTION -> Text("⚠ ", color = colors.danger, fontSize = 14.sp)
            JobWords.Section.RUNNING -> { net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(12.dp), strokeWidth = 1.5.dp); Spacer(Modifier.width(6.dp)) }
            else -> Unit
        }
        Text(section.title, style = net.sitekings.hermeshq.ui.kit.HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = MaterialTheme.colorScheme.onSurface)
        Text("  $count", style = net.sitekings.hermeshq.ui.kit.HQType.subheadline, color = colors.secondaryText, modifier = Modifier.weight(1f))
        if (folded) TextButton(onClick = onToggle) { Text("Hide", fontSize = 13.sp) }
    }
}

@Composable
private fun JobRow(
    job: CronJob, title: String, now: Instant, state: JobsStore.State, bots: List<Bot>, actions: JobActionsState, onOpen: () -> Unit, onEdit: () -> Unit,
) {
    val colors = LocalChatColors.current
    val running = job.key in state.running
    val lead = JobWords.rowLead(job, now, running)
    val paused = JobWords.isPaused(job)
    val subtitle = buildAnnotatedString {
        if (lead != JobWords.RowLead.NONE) {
            val tint = when (lead) {
                JobWords.RowLead.RUNNING -> MaterialTheme.colorScheme.primary
                JobWords.RowLead.FAILED -> colors.danger
                JobWords.RowLead.OVERDUE -> colors.attention
                else -> colors.secondaryText
            }
            withStyle(SpanStyle(color = tint)) { append(if (running) "Running… " else lead.text) }
        }
        append(JobWords.rowSubtitle(job, now, running = running))
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 20.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
        val bot = bots.firstOrNull { it.profile == job.owner }
        HeadView(bot?.let { Head.forBot(it) } ?: Head.default(job.owner), 22.dp, Modifier.padding(top = 1.dp).alpha(if (paused) 0.55f else 1f))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).alpha(if (paused) 0.55f else 1f)) {
            Text(title, style = net.sitekings.hermeshq.ui.kit.HQType.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = net.sitekings.hermeshq.ui.kit.HQType.footnote, color = colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        JobMenuButton(job, title, state, actions, onEdit)
    }
}

@Composable
private fun JobMenuButton(job: CronJob, title: String, state: JobsStore.State, actions: JobActionsState, onEdit: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val colors = LocalChatColors.current
    val busy = job.key in state.busy
    Box {
        IconButton(onClick = { open = true }) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.MoreHoriz, "Actions", tint = colors.secondaryText)
        }
        HQMenu(expanded = open, onDismissRequest = { open = false }, title = title) {
            HQMenuItem("Run Now", Icons.Outlined.PlayArrow, enabled = !busy && job.key !in state.running) { open = false; actions.askRun(job, title) }
            val paused = JobWords.isPaused(job)
            HQMenuItem(if (paused) "Resume" else "Pause", if (paused) Icons.Outlined.PlayCircle else Icons.Outlined.PauseCircle, enabled = !busy) {
                open = false; actions.pauseResume(job)
            }
            HQMenuItem("Edit Job…", Icons.Outlined.Edit) { open = false; onEdit() }
            HQMenuDivider()
            HQMenuItem("Delete Job", Icons.Outlined.Delete, destructive = true, enabled = !busy) { open = false; actions.askDelete(job, title) }
        }
    }
}

/** A job action's question or failure, shown as a dialog. */
internal data class JobAlert(val title: String, val message: String, val retry: (() -> Unit)? = null)

/** The actions every entry point runs (upstream App/Pages/Jobs/JobActions.swift): Run Now asks, Pause doesn't, Delete asks. */
@Stable
internal class JobActionsState(private val store: JobsStore, private val scope: CoroutineScope) {
    var confirmRun by mutableStateOf<Pair<CronJob, String>?>(null)
    var confirmDelete by mutableStateOf<Pair<CronJob, String>?>(null)
    var alert by mutableStateOf<JobAlert?>(null)

    fun askRun(job: CronJob, title: String) { confirmRun = job to title }
    fun askDelete(job: CronJob, title: String) { confirmDelete = job to title }

    fun run(job: CronJob, title: String) {
        scope.launch {
            when (val r = store.runNow(job)) {
                JobsStore.RunResult.Started -> store.notice("Run Started")
                JobsStore.RunResult.StillRunning -> store.notice("Still Running on Your Gateway")
                is JobsStore.RunResult.AlreadyRunning -> alert = JobAlert("Couldn’t Run Job", r.reason)
                JobsStore.RunResult.RestorePauseFailed -> alert = JobAlert(
                    "Couldn’t Restore Pause", "Could not restore the job's paused state after running. Check its schedule.",
                )
                is JobsStore.RunResult.Failed -> alert = JobAlert("Couldn’t Run Job", r.reason) { askRun(job, title) }
            }
        }
    }

    fun pauseResume(job: CronJob) {
        val pause = !JobWords.isPaused(job)
        scope.launch {
            val r = store.setPaused(job, pause)
            if (r is JobsStore.WriteResult.Failed) {
                alert = JobAlert(if (pause) "Couldn’t Pause Job" else "Couldn’t Resume Job", r.reason) { pauseResume(job) }
            }
        }
    }

    fun delete(job: CronJob, onDeleted: (String) -> Unit) {
        scope.launch {
            when (val r = store.delete(job)) {
                JobsStore.WriteResult.Done -> onDeleted(job.key)
                is JobsStore.WriteResult.Failed -> alert = JobAlert("Couldn’t Delete Job", r.reason)
            }
        }
    }
}

@Composable
private fun JobActionDialogs(actions: JobActionsState, titleOf: (CronJob) -> String, jobs: List<CronJob>, onDeleted: (String) -> Unit) {
    actions.confirmRun?.let { (job, title) ->
        val copy = JobWords.runNowCopy(title, job.deliver ?: "local", job.origin, JobDelivery.labels, JobWords.knownChatNames(jobs))
        HQAlertDialog(
            onDismissRequest = { actions.confirmRun = null },
            title = { Text(JobWords.runAlertTitle(copy.title)) },
            text = { Text(copy.description) },
            confirmButton = { HQAlertButton(onClick = { actions.confirmRun = null; actions.run(job, title) }) { Text("Run") } },
            dismissButton = { HQAlertButton(onClick = { actions.confirmRun = null }) { Text("Cancel") } },
        )
    }
    actions.confirmDelete?.let { (job, title) ->
        HQAlertDialog(
            onDismissRequest = { actions.confirmDelete = null },
            title = { Text("Delete Job?") },
            text = { Text("This will remove “$title” permanently. It will stop firing immediately.") },
            confirmButton = {
                HQAlertButton(onClick = { actions.confirmDelete = null; actions.delete(job, onDeleted) }) {
                    Text("Delete Job", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { HQAlertButton(onClick = { actions.confirmDelete = null }) { Text("Cancel") } },
        )
    }
    actions.alert?.let { a ->
        HQAlertDialog(
            onDismissRequest = { actions.alert = null },
            title = { Text(a.title) },
            text = { Text(a.message) },
            confirmButton = { HQAlertButton(onClick = { actions.alert = null }) { Text("OK") } },
            dismissButton = a.retry?.let { retry -> { HQAlertButton(onClick = { actions.alert = null; retry() }) { Text("Try Again") } } },
        )
    }
}

/** A bar for the pushed pages (iOS 26): the round glass Back, the title centred, an optional trailing action. */
@Composable
internal fun JobsPageBar(title: String, onBack: () -> Unit, trailing: @Composable () -> Unit = {}) =
    net.sitekings.hermeshq.ui.kit.GlassNavBar(title.ifEmpty { null }, onBack) { trailing() }
