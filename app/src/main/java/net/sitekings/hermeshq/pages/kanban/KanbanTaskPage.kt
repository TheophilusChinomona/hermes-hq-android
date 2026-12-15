package net.sitekings.hermeshq.pages.kanban
import androidx.compose.material.icons.rounded.MoreHoriz
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuHeader
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.pages.PagesRest
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.MarkdownText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val stampFormat = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)
private fun stamp(seconds: Double?): String =
    seconds?.let { stampFormat.format(Instant.ofEpochMilli((it * 1000).toLong()).atZone(ZoneId.systemDefault())) } ?: ""

/** A failed deliberate write: its title, the reason and the write to try again (UX study #134). */
private data class WriteFailure(val title: String, val reason: String, val retry: () -> Unit)

/** The task page (docs/spec/1x-pages.md §4.6; upstream `App/Pages/Kanban/KanbanTaskSheet.swift`). */
@Composable
internal fun KanbanTaskPage(
    model: AppModel,
    store: KanbanStore,
    id: String,
    back: () -> Unit,
    openTask: (String) -> Unit,
    notify: (KanbanNotice) -> Unit,
) {
    val state by store.state.collectAsState()
    val colors = LocalChatColors.current
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    var detail by remember(id) { mutableStateOf<KanbanTaskDetail?>(null) }
    var loadError by remember(id) { mutableStateOf<String?>(null) }
    var logExists by remember(id) { mutableStateOf(false) }
    var log by remember(id) { mutableStateOf("") }
    var busy by remember(id) { mutableStateOf(setOf<String>()) }
    var failure by remember { mutableStateOf<WriteFailure?>(null) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var tab by remember(id) { mutableStateOf("comments") }
    var reload by remember(id) { mutableStateOf(0) }
    val slug = state.slug

    suspend fun read() {
        try {
            detail = store.api.task(id, slug)
            loadError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (detail == null) loadError = PagesRest.reason(e)
        }
    }

    // §4.6: the task every 30 s while open (and at once after a write).
    LaunchedEffect(id, slug, reload) {
        while (true) {
            read()
            runCatching { logExists = store.api.log(id, slug).first }
            delay(30_000)
        }
    }
    val running = detail?.task?.status == "running"
    // The log every 3 s while its tab shows and the task runs, 15 s otherwise.
    LaunchedEffect(id, slug, tab == "log", running) {
        if (tab != "log") return@LaunchedEffect
        while (true) {
            runCatching { store.api.log(id, slug) }.getOrNull()?.let { (exists, text) -> logExists = exists; log = text }
            delay(if (running) 3_000 else 15_000)
        }
    }

    /** One write per key at a time; refresh the task after each; a failure gets an alert with Try Again. */
    fun write(key: String, block: suspend KanbanStore.() -> String?) {
        if (key in busy) return
        busy = busy + key
        store.run(block) { reason ->
            busy = busy - key
            reload++
            if (reason == null) {
                if (key in setOf("move", "assign", "delete")) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            } else {
                failure = WriteFailure(KanbanModel.failureTitle(key) ?: "Couldn’t Save", reason) { write(key, block) }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        net.sitekings.hermeshq.ui.kit.GlassNavBar("Task", onBack = back) {
            Box {
                net.sitekings.hermeshq.ui.kit.GlassCircleButton(androidx.compose.material.icons.Icons.Rounded.MoreHoriz, "More") { if (detail != null) menu = true }
                val t = detail?.task
                HQMenu(expanded = menu && t != null, onDismissRequest = { menu = false }) {
                    if (t != null) {
                        HQMenuItem("Copy Title", Icons.Outlined.ContentCopy) { menu = false; clipboard.setText(AnnotatedString(t.title)); notify(KanbanNotice("Copied")) }
                        HQMenuItem("Copy Task ID", Icons.Outlined.Tag) { menu = false; clipboard.setText(AnnotatedString(t.id)); notify(KanbanNotice("Copied")) }
                        HQMenuDivider()
                        HQMenuItem("Archive", Icons.Outlined.Archive) {
                            menu = false
                            store.run({ archive(t) }) { (reason, left) ->
                                if (reason != null) {
                                    failure = WriteFailure(KanbanModel.failureTitle("archive")!!, reason) { reload++ }
                                } else {
                                    back()
                                    notify(KanbanNotice("Archived. Archived tasks are on the desktop board.", "Undo", {
                                        store.run({ unarchive(t.id, t.status, left) }) { r -> r?.let { notify(KanbanNotice(it)) } }
                                    }, millis = 4000))
                                }
                            }
                        }
                        HQMenuItem("Delete", Icons.Outlined.Delete, destructive = true) { menu = false; confirmDelete = true }
                    }
                }
            }
        }
        val d = detail
        when {
            d == null && loadError != null -> Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text("Couldn’t Load This Task", style = MaterialTheme.typography.titleMedium)
                Text(loadError!!, color = colors.secondaryText)
                Spacer(Modifier.height(12.dp))
                Button(onClick = { loadError = null; reload++ }) { Text("Try Again") }
            }
            d == null -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                net.sitekings.hermeshq.ui.kit.ActivitySpinner()
                Text("Loading…", color = colors.secondaryText, modifier = Modifier.padding(top = 8.dp))
            }
            else -> TaskBody(model, store, d, state, busy, logExists, log, tab, { tab = it }, ::write, openTask, notify)
        }
    }

    failure?.let { f ->
        HQAlertDialog(
            onDismissRequest = { failure = null },
            title = { Text(f.title) },
            text = { Text(f.reason) },
            confirmButton = { HQAlertButton(onClick = { failure = null; f.retry() }) { Text("Try Again") } },
            dismissButton = { HQAlertButton(onClick = { failure = null }) { Text("OK") } },
        )
    }
    if (confirmDelete) detail?.task?.let { t ->
        DeleteTaskDialog(t, dismiss = { confirmDelete = false }) {
            confirmDelete = false
            store.run({ delete(t) }) { reason ->
                if (reason == null) { haptics.performHapticFeedback(HapticFeedbackType.LongPress); back() }
                else failure = WriteFailure(KanbanModel.failureTitle("delete")!!, reason) { confirmDelete = true }
            }
        }
    }
}

@Composable
private fun TaskBody(
    model: AppModel,
    store: KanbanStore,
    d: KanbanTaskDetail,
    state: KanbanStore.State,
    busy: Set<String>,
    logExists: Boolean,
    log: String,
    tab: String,
    setTab: (String) -> Unit,
    write: (String, suspend KanbanStore.() -> String?) -> Unit,
    openTask: (String) -> Unit,
    notify: (KanbanNotice) -> Unit,
) {
    val t = d.task
    val colors = LocalChatColors.current
    val clipboard = LocalClipboardManager.current
    var editing by remember(t.id) { mutableStateOf<String?>(null) }
    var comment by remember(t.id) { mutableStateOf("") }
    var otherPriority by remember { mutableStateOf(false) }
    var estimate by remember(t.id) { mutableStateOf<String?>(null) }
    var estimating by remember(t.id) { mutableStateOf(false) }
    val fallbackName = state.fallback.takeIf { it.isNotEmpty() }?.let { model.ownerName(it) } ?: ""
    val columns = (state.board?.columns?.map { it.name } ?: KanbanModel.statusOrder).let(KanbanModel::chipOrder)

    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = net.sitekings.hermeshq.ui.TabBarClearance), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    StatusButton(t.status, columns, busy = "move" in busy) { to -> write("move") { move(t, to) } }
                    AssignFact(model, t, state, fallbackName) { p -> write("assign") { assign(t, p) } }
                    PriorityFact(t.priority ?: 0, onPick = { p -> write("priority") { plainWrite { b -> api.patch(t.id, buildJsonObject { put("priority", p) }, b) } } }, onOther = { otherPriority = true })
                }
                SelectionContainer { Text(t.title, style = MaterialTheme.typography.headlineSmall) }
                Text(
                    if (t.status == "blocked") KanbanModel.blockReason(t.blockKind) + "."
                    else KanbanModel.statusLine(t.status, t.assignee?.let { model.ownerName(it) }),
                    color = colors.secondaryText,
                )
                KanbanModel.quickMove(t.status)?.takeIf { !KanbanModel.isLocked(it.first) }?.let { (to, label) ->
                    if (t.status == "done") {
                        FinishedPanel(t.completedAt?.let { stamp(it) }, "move" in busy) { write("move") { move(t, to) } }
                    } else Button(onClick = { write("move") { move(t, to) } }, enabled = "move" !in busy, modifier = Modifier.fillMaxWidth()) {
                        Text(if ("move" in busy) "Moving…" else label)
                    }
                }
                if (t.status == "ready" && t.assignee == null && state.fallback.isEmpty()) {
                    Text(
                        "No one is assigned and this board has no default bot, so this task won’t run. Assign it to a bot.",
                        color = colors.danger, fontSize = 14.sp,
                    )
                }
            }
        }
        t.diagnostics.orEmpty().forEach { dg ->
            item { Diagnostic(dg, onReclaim = { write("move") { plainWrite { b -> api.reclaim(t.id, b) } } },
                onUnblock = { write("move") { move(t, "ready") } },
                onCopy = { cmd -> clipboard.setText(AnnotatedString(cmd)); notify(KanbanNotice("Copied")) }) }
        }

        if (d.parents.isNotEmpty()) item { LinkGroup("Waiting On", d.parents, d.linkTitles, openTask) }
        if (d.children.isNotEmpty()) item { LinkGroup("Holding Up", d.children, d.linkTitles, openTask) }
        item { Column {
            Header("Description")
            Group {
                val draft = editing
                if (draft != null) {
                    net.sitekings.hermeshq.ui.kit.HQField(draft, { editing = it }, minLines = 8, modifier = Modifier.fillMaxWidth().padding(12.dp))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { editing = null }) { Text("Cancel") }
                        TextButton(onClick = {
                            editing = null
                            write("body") { plainWrite { b -> api.patch(t.id, buildJsonObject { put("body", draft) }, b) } }
                        }) { Text("Save") }
                    }
                } else {
                    val body = t.body?.takeIf { it.isNotBlank() }
                    Column(Modifier.padding(16.dp)) {
                        if (body != null) FoldedMarkdown(body) else Text("No description.", color = colors.secondaryText)
                    }
                    TextButton(onClick = { editing = t.body ?: "" }, enabled = "body" !in busy, modifier = Modifier.padding(start = 4.dp)) { Text("Edit") }
                }
            }
        } }
        t.result?.takeIf { it.isNotBlank() }?.let { r -> item { Column { Header("Result"); Group { Text(r, modifier = Modifier.padding(16.dp)) } } } }
        t.latestSummary?.takeIf { it.isNotBlank() && it != t.result && !KanbanModel.isAdminSummary(it) }?.let { s ->
            item { Column { Header("Latest Update"); Group { Text(s, modifier = Modifier.padding(16.dp)) } } }
        }
        t.lastFailureError?.takeIf { it.isNotBlank() }?.let { e ->
            item { Column { Header("Last Error"); Group { Text(e, fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.padding(16.dp)) } } }
        }
        history(model, d, logExists, log, tab, setTab, comment, { comment = it }, busy, write)
        item { Column {
            Header("Details")
            Group {
                if (t.status == "running") Fact("Running For", KanbanModel.runningFor(t.currentRunStartedAt ?: t.startedAt))
                if (t.createdAt != null) Fact("Created", stamp(t.createdAt))
                t.createdBy?.takeIf { it.isNotEmpty() }?.let { Fact("Created By", if (it == "desktop") "You" else model.ownerName(it)) }
                if ((t.consecutiveFailures ?: 0) > 0) Fact("Failed Runs in a Row", "${t.consecutiveFailures}")
                Fact("Model", t.modelOverride?.takeIf { it.isNotEmpty() } ?: "The bot’s own")
                t.workspacePath?.takeIf { it.isNotEmpty() }?.let { path ->
                    Column(Modifier.fillMaxWidth().clickable { clipboard.setText(AnnotatedString(path)); notify(KanbanNotice("Copied")) }.padding(16.dp)) {
                        Text("Workspace")
                        Text(path, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = colors.secondaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Fact("Task ID", t.id) { clipboard.setText(AnnotatedString(t.id)); notify(KanbanNotice("Copied")) }
            }
            Spacer(Modifier.height(12.dp))
            Group {
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !estimating) {
                        estimating = true
                        store.run({ runCatching { api.estimate(t.id, state.slug) } }) { r ->
                            estimating = false
                            r.onSuccess { estimate = it }.onFailure { notify(KanbanNotice(PagesRest.reason(it))) }
                        }
                    }.padding(16.dp),
                ) {
                    Text("Estimate Effort", color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                    Text(if (estimating) "Estimating…" else estimate ?: "", color = colors.secondaryText)
                }

            }
            Text("Asks a model for a rough size of the work.", fontSize = 12.sp, color = colors.secondaryText, modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp))
        } }
    }

    if (otherPriority) {
        var text by remember { mutableStateOf("${t.priority ?: 0}") }
        HQAlertDialog(
            onDismissRequest = { otherPriority = false },
            title = { Text("Priority") },
            text = {
                net.sitekings.hermeshq.ui.kit.HQField(text, { text = it.filter(Char::isDigit).take(4) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text("Higher goes first") })
            },
            confirmButton = {
                HQAlertButton(enabled = text.toIntOrNull() != null, onClick = {
                    otherPriority = false
                    val p = text.toInt()
                    write("priority") { plainWrite { b -> api.patch(t.id, buildJsonObject { put("priority", p) }, b) } }
                }) { Text("Set") }
            },
            dismissButton = { HQAlertButton(onClick = { otherPriority = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
private fun LazyListScope.history(
    model: AppModel,
    d: KanbanTaskDetail,
    logExists: Boolean,
    log: String,
    tab: String,
    setTab: (String) -> Unit,
    comment: String,
    setComment: (String) -> Unit,
    busy: Set<String>,
    write: (String, suspend KanbanStore.() -> String?) -> Unit,
) {
    val t = d.task
    val tabs = buildList {
        add("comments" to "Comments ${d.comments.size}")
        if (d.events.isNotEmpty()) add("activity" to "Activity")
        if (d.runs.isNotEmpty()) add("runs" to "Runs")
        if (logExists) add("log" to "Log")
    }
    val shown = tabs.firstOrNull { it.first == tab }?.first ?: "comments"
    item {
        Column {
            Header("History")
            if (tabs.size > 1) {
                net.sitekings.hermeshq.ui.kit.HQSegments(
                    tabs.map { it.second }, tabs.indexOfFirst { it.first == shown }.coerceAtLeast(0), { setTab(tabs[it].first) },
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }
    when (shown) {
        "comments" -> {
            items(d.comments, key = { "c-" + it.id }) { c ->
                FeedRow(if (c.author == "desktop") "You" else model.ownerName(c.author), KanbanModel.ago(c.createdAt), c.body)
            }
            item {
                val runningNow = t.status == "running"
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        net.sitekings.hermeshq.ui.kit.HQField(
                            comment, setComment, modifier = Modifier.weight(1f),
                            placeholder = { Text(if (runningNow) "Message the bot working on this" else "Add a comment") },
                        )
                        TextButton(enabled = comment.isNotBlank() && "comment" !in busy, onClick = {
                            val text = comment.trim()
                            setComment("")
                            write("comment") { plainWrite { b -> api.comment(t.id, text, b) } }
                        }) { Text("↑", fontSize = 20.sp) }
                    }
                    if (runningNow) {
                        TextButton(enabled = comment.isNotBlank() && "restart" !in busy, onClick = {
                            val text = comment.trim()
                            setComment("")
                            write("restart") { plainWrite { b -> api.comment(t.id, text, b); api.reclaim(t.id, b) } }
                        }) { Text("Post and Start Over") }
                    }
                    Text(
                        if (runningNow) "The bot reads new comments while it works." else "Comments are part of what the bot reads when it picks this up.",
                        fontSize = 12.sp, color = LocalChatColors.current.secondaryText,
                    )
                }
            }
        }
        "activity" -> items(d.events.reversed(), key = { "e-" + it.id }) { e ->
            val (label, detail) = KanbanModel.activityLine(e.kind, e.payload, KanbanModel.eventText(e.kind, e.payload)) { model.ownerName(it) }
            FeedRow(label, KanbanModel.ago(e.createdAt), detail)
        }
        "runs" -> items(d.runs.reversed(), key = { "r-" + it.id }) { r ->
            val who = r.profile?.let { model.ownerName(it) } ?: ""
            val words = (r.outcome ?: r.status).replace("_", " ").replaceFirstChar { it.uppercase() }
            FeedRow(listOf(words, who).filter { it.isNotEmpty() }.joinToString(" · "), KanbanModel.ago(r.endedAt ?: r.startedAt), r.error ?: r.summary, alert = r.error != null)
        }
        "log" -> item {
            Text(
                log.ifEmpty { "The log is empty." }, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(10.dp))
                    .background(LocalChatColors.current.codeBackground).padding(12.dp),
            )
        }
    }
}

@Composable
private fun FeedRow(title: String, age: String, body: String?, alert: Boolean = false) {
    val colors = LocalChatColors.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(age, fontSize = 12.sp, color = colors.secondaryText)
        }
        body?.takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 14.sp, color = if (alert) colors.danger else MaterialTheme.colorScheme.onSurface) }
    }
    HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp)
}

@Composable
private fun StatusButton(status: String, columns: List<String>, busy: Boolean, move: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.height(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer)
                .clickable(enabled = !busy) { open = true }.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(statusTone(status)))
            Spacer(Modifier.width(6.dp))
            Text(KanbanModel.label(status), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text("  ▾", fontSize = 12.sp)
        }
        HQMenu(expanded = open, onDismissRequest = { open = false }, title = "Move To") {
            columns.forEach { c ->
                HQMenuItem(
                    KanbanModel.label(c), leading = { Box(Modifier.size(9.dp).clip(CircleShape).background(statusTone(c))) },
                    checked = c == status, enabled = c == status || !KanbanModel.isLocked(c),
                ) { open = false; if (c != status) move(c) }
            }
        }
    }
}

@Composable
private fun Diagnostic(dg: KanbanDiagnostic, onReclaim: () -> Unit, onUnblock: () -> Unit, onCopy: (String) -> Unit) {
    val colors = LocalChatColors.current
    var expanded by remember { mutableStateOf(false) }
    val tone = if (dg.severity == "error" || dg.severity == "critical") colors.danger else colors.attention
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(14.dp))
            .background(tone.copy(alpha = 0.12f)).padding(14.dp),
    ) {
        Text(dg.title + if (dg.count > 1) " ×${dg.count}" else "", fontWeight = FontWeight.SemiBold, color = tone)
        if (dg.detail.isNotEmpty()) {
            val long = dg.detail.length > 180
            Text(if (long && !expanded) dg.detail.take(180) + "…" else dg.detail, fontSize = 14.sp)
            if (long) TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Show Less" else "Show More") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            dg.actions.forEach { a ->
                when (a.kind) {
                    "reclaim" -> TextButton(onClick = onReclaim) { Text(a.label) }
                    "unblock" -> TextButton(onClick = onUnblock) { Text(a.label) }
                    "cli_hint" -> a.command?.let { cmd -> TextButton(onClick = { onCopy(cmd) }) { Text("Copies $cmd", maxLines = 1, overflow = TextOverflow.Ellipsis) } }
                }
            }
        }
    }
}

@Composable
internal fun FinishedPanel(time: String?, busy: Boolean, reopen: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(androidx.compose.ui.graphics.Color(0x2434C759))
        .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Finished", fontWeight = FontWeight.SemiBold)
            if (time != null) Text(time, fontSize = 13.sp, color = LocalChatColors.current.secondaryText)
        }
        TextButton(onClick = reopen, enabled = !busy) { Text(if (busy) "Moving…" else "Reopen") }
    }
}

@Composable
private fun Header(text: String) {
    Text(
        text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = LocalChatColors.current.secondaryText,
        modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun Group(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) { content() }
}

@Composable
private fun Fact(label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Text(value, color = if (onClick != null) MaterialTheme.colorScheme.primary else LocalChatColors.current.secondaryText)
    }
}

@Composable
private fun AssignFact(model: AppModel, t: KanbanTask, state: KanbanStore.State, fallbackName: String, assign: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer).clickable { open = true }.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {

            if (t.assignee != null) { AssigneeHead(model, t.assignee, 24.dp); Spacer(Modifier.width(6.dp)) }
            Text(t.assignee?.let { model.ownerName(it) } ?: KanbanModel.nobodyWords(fallbackName), color = MaterialTheme.colorScheme.primary)
        }
        HQMenu(expanded = open, onDismissRequest = { open = false }) {
            state.profiles.forEach { p ->
                HQMenuItem(model.ownerName(p.name), leading = { AssigneeHead(model, p.name, 24.dp) }, checked = p.name == t.assignee) {
                    open = false; if (p.name != t.assignee) assign(p.name)
                }
            }
            HQMenuDivider()
            HQMenuItem("No One", checked = t.assignee == null) { open = false; if (t.assignee != null) assign("") }
        }
    }
}

@Composable
private fun PriorityFact(priority: Int, onPick: (Int) -> Unit, onOther: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Text(if (priority == 0) "None  ▾" else "Priority $priority  ▾", fontSize = 14.sp,
            modifier = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainer)
                .clickable { open = true }.padding(horizontal = 12.dp, vertical = 8.dp))
        HQMenu(expanded = open, onDismissRequest = { open = false }, title = "Priority · Higher Goes First") {
            (listOf(0, 1, 2, 3, 5, 10) + priority).distinct().sorted().forEach { p ->
                HQMenuItem(if (p == 0) "None" else "$p", checked = p == priority) { open = false; if (p != priority) onPick(p) }
            }
            HQMenuDivider()
            HQMenuItem("Other Number…", Icons.Outlined.Edit) { open = false; onOther() }
        }
    }
}

@Composable
private fun LinkGroup(title: String, ids: List<String>, titles: Map<String, String>, open: (String) -> Unit) = Column {
    Header(title)
    Group {
        ids.forEachIndexed { i, linked ->
            if (i > 0) HorizontalDivider(thickness = 0.5.dp)
            Text(
                titles[linked] ?: linked, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().clickable { open(linked) }.padding(16.dp),
            )
        }
    }
}

/** A description in Markdown, folded at about 12 lines with Show More/Less. */
@Composable
private fun FoldedMarkdown(text: String) {
    var expanded by remember(text) { mutableStateOf(false) }
    val lines = text.lines()
    val long = lines.size > 12
    MarkdownText(if (long && !expanded) lines.take(12).joinToString("\n") else text, MaterialTheme.colorScheme.onSurface)
    if (long) TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Show Less" else "Show More") }
}
