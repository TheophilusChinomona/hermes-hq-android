package net.sitekings.hermeshq.pages.jobs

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.sitekings.hermeshq.ui.ErrorState
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.MarkdownText

/** A job's page (docs/spec/1x-pages.md §3.5): header, Run Now / Pause tiles, last error, schedule, delivery, prompt, runs, Delete. */
@Composable
internal fun JobDetailScreen(
    store: JobsStore, job: CronJob, title: String, actions: JobActionsState, state: JobsStore.State,
    onBack: () -> Unit, onEdit: () -> Unit, onOpenRun: (CronRun) -> Unit,
) {
    val colors = LocalChatColors.current
    val now = rememberMinuteClock()
    var runs by remember(job.key) { mutableStateOf<List<CronRun>?>(null) }
    var runsError by remember(job.key) { mutableStateOf<String?>(null) }
    var errorOpen by remember(job.key) { mutableStateOf(false) }
    var promptOpen by remember(job.key) { mutableStateOf(false) }

    LaunchedEffect(job.key) { store.reload(job) }
    // Runs: on open, when the job's last run changes, and every 60 s while the page shows.
    LaunchedEffect(job.key, job.lastRunAt, job.latestRunStatus) {
        while (true) {
            try {
                runs = store.runs(job)
                runsError = null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                runsError = JobsApi.reason(e)
            }
            delay(60_000)
        }
    }

    val busy = job.key in state.busy
    val running = job.key in state.running
    val paused = JobWords.isPaused(job)
    val status = JobWords.statusWord(job, now)
    val jobState = JobWords.jobState(job)
    val scriptOnly = JobWords.jobIsScriptOnly(job)

    net.sitekings.hermeshq.ui.kit.GroupedColors { Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        JobsPageBar("", onBack) { net.sitekings.hermeshq.ui.more.GlassTextButton("Edit", onClick = onEdit) }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp)) {
            item("header") {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp)
                    val raw = (job.name ?: "").trim()
                    if (raw.isNotEmpty() && raw != title) SelectionContainer { Text(raw, fontSize = 13.sp, color = colors.secondaryText) }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Text(
                            if (running) "Running" else status, fontSize = 15.sp,
                            color = when {
                                running || status == "Running" -> MaterialTheme.colorScheme.primary
                                status == "Last run failed" -> colors.danger
                                status == "Overdue" -> colors.attention
                                else -> colors.secondaryText
                            },
                        )
                        if (scriptOnly) Text(
                            "Script", fontSize = 12.sp, color = colors.secondaryText,
                            modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(50))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            item("tiles") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Tile("⚡", "Run Now", spinning = running, enabled = !busy && !running, modifier = Modifier.weight(1f)) { actions.askRun(job, title) }
                    Tile(if (paused) "▶" else "⏸", if (paused) "Resume" else "Pause", spinning = busy && !running, enabled = !busy, modifier = Modifier.weight(1f)) {
                        actions.pauseResume(job)
                    }
                }
            }
            if (!job.lastError.isNullOrEmpty()) item("error") {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(14.dp))
                        .background(colors.danger.copy(alpha = 0.10f)).clickable { errorOpen = !errorOpen }.padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text("⚠ Last run failed: ${JobWords.lastErrorSummary(job.lastError)}", color = colors.danger, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Text(if (errorOpen) "⌃" else "⌄", color = colors.danger, modifier = Modifier.padding(start = 8.dp))
                    }
                    if (errorOpen) SelectionContainer {
                        Text(job.lastError!!, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = colors.danger, modifier = Modifier.padding(top = 8.dp))
                    }
                    Row {
                        TextButton(onClick = { actions.askRun(job, title) }, enabled = !busy && !running) { Text("Run Again") }
                        TextButton(onClick = onEdit) { Text("Edit Job") }
                    }
                }
            }
            item("schedule") {
                Group("Schedule") {
                    Field("Repeats", JobWords.scheduleWords(job, now))
                    when {
                        jobState == "completed" || jobState == "disabled" -> Unit
                        paused -> Field("Next Run", "Paused")
                        JobWords.nextRunOverdue(job, now) != null -> Field("Overdue Since", JobWords.relativeDateTime(job.nextRunAt, now))
                        else -> JobWords.relativeDateTime(job.nextRunAt, now).takeIf { it.isNotEmpty() }?.let { Field("Next Run", it) }
                    }
                    JobWords.relativeDateTime(job.lastRunAt, now).takeIf { it.isNotEmpty() }?.let {
                        Field("Last Run", "$it · ${if (JobWords.hasFailedResult(job)) "Failed" else "OK"}")
                    }
                    job.model?.takeIf { it.isNotBlank() }?.let { Field("Model", it) }
                }
            }
            item("delivery") {
                Group("Delivery") {
                    Field("Delivers To", JobWords.humanDeliver(job.deliver ?: "", job.origin, JobDelivery.labels, JobWords.knownChatNames(state.jobs)))
                }
            }
            val promptText = job.prompt?.takeIf { it.isNotBlank() } ?: if (scriptOnly) job.script else null
            if (!promptText.isNullOrBlank()) item("prompt") {
                Group(if (job.prompt.isNullOrBlank() && scriptOnly) "Script" else "Prompt") {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        if (promptOpen || promptText.lines().size <= 6) MarkdownText(promptText, MaterialTheme.colorScheme.onSurface)
                        else Text(promptText, fontSize = 16.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
                    }
                    if (!promptOpen && promptText.lines().size > 6) TextButton(onClick = { promptOpen = true }, modifier = Modifier.padding(start = 4.dp)) { Text("Show All") }
                }
            }
            item("runs") {
                val list = runs
                Group("Run History · ${list?.size ?: 0}", JobWords.lastRunNote(job, now)) {
                    when {
                        list == null && runsError != null -> Text(runsError!!, color = colors.secondaryText, modifier = Modifier.padding(16.dp))
                        list == null -> Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(20.dp), strokeWidth = 2.dp) }
                        list.isEmpty() -> Text("No saved runs yet", color = colors.secondaryText, modifier = Modifier.padding(16.dp))
                        else -> list.forEachIndexed { i, run ->
                            if (i > 0) HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp)
                            RunRow(run, job, onOpenRun)
                        }
                    }
                }
            }
            item("delete") {
                Spacer(Modifier.height(24.dp))
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer).clickable(enabled = !busy) { actions.askDelete(job, title) }
                        .padding(16.dp),
                ) { Text("Delete Job", color = colors.danger, fontSize = 16.sp) }
            }
        }
    } }
}

@Composable
private fun Tile(glyph: String, label: String, spinning: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, enabled = enabled, modifier = modifier.height(56.dp), shape = RoundedCornerShape(14.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (spinning) net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(16.dp), strokeWidth = 2.dp) else Text(glyph, fontSize = 16.sp)
            Text(label, fontSize = 13.sp)
        }
    }
}

@Composable
internal fun Group(header: String, subtitle: String? = null, content: @Composable () -> Unit) {
    val colors = LocalChatColors.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(header, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = colors.secondaryText, modifier = Modifier.padding(start = 4.dp, bottom = 2.dp))
        subtitle?.let { Text(it, fontSize = 13.sp, color = colors.secondaryText, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)) }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) { content() }
    }
}

@Composable
private fun Field(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(label, fontSize = 16.sp, modifier = Modifier.padding(end = 12.dp))
        Text(value, fontSize = 16.sp, color = LocalChatColors.current.secondaryText, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
private fun RunRow(run: CronRun, job: CronJob, onOpen: (CronRun) -> Unit) {
    val label = JobWords.cronRunLabel(run)
    val opens = when (run.opens) {
        CronRun.Opens.Chat -> true
        is CronRun.Opens.Document -> !job.hermesHome.isNullOrEmpty()
        CronRun.Opens.Nothing -> false
    }
    Row(
        Modifier.fillMaxWidth().clickable(enabled = opens) { onOpen(run) }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label.title, fontSize = 16.sp)
            if (label.detail.isNotEmpty()) Text(label.detail, fontSize = 13.sp, color = LocalChatColors.current.secondaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (opens) Text("›", fontSize = 20.sp, color = LocalChatColors.current.secondaryText)
    }
}

/** A script run's saved output, read-only, result sections first (docs/spec/1x-pages.md §3.7). */
@Composable
internal fun RunDocumentScreen(store: JobsStore, job: CronJob, run: CronRun, title: String, onBack: () -> Unit) {
    val stem = (run.opens as? CronRun.Opens.Document)?.stem ?: return
    var text by remember(run.id) { mutableStateOf<String?>(null) }
    var error by remember(run.id) { mutableStateOf<String?>(null) }
    var attempt by remember(run.id) { mutableStateOf(0) }
    LaunchedEffect(run.id, attempt) {
        error = null
        try {
            text = store.api.outputDocument(job, stem)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            error = JobsApi.reason(e)
        }
    }
    Column(Modifier.fillMaxSize()) {
        JobsPageBar(JobWords.cronRunLabel(run).title, onBack)
        Text(title, fontSize = 13.sp, color = LocalChatColors.current.secondaryText, modifier = Modifier.padding(horizontal = 20.dp))
        when {
            text != null -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                MarkdownText(text!!, MaterialTheme.colorScheme.onSurface)
            }
            error != null -> ErrorState(error!!) { attempt++ }
            else -> Box(Modifier.fillMaxSize(), Alignment.Center) { net.sitekings.hermeshq.ui.kit.ActivitySpinner() }
        }
    }
}
