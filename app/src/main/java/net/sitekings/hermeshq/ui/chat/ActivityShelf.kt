package net.sitekings.hermeshq.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.chat.ActivityPillWords
import net.sitekings.hermeshq.chat.BackgroundProcess
import net.sitekings.hermeshq.chat.BotDeliveryRow
import net.sitekings.hermeshq.chat.ChatActivity
import net.sitekings.hermeshq.chat.SubagentProgress
import net.sitekings.hermeshq.chat.SubagentRules
import net.sitekings.hermeshq.chat.SubagentStatus
import net.sitekings.hermeshq.chat.SubagentStreamEntry
import net.sitekings.hermeshq.chat.ToolWords
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.kit.ActivitySpinner
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQField
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQSheetColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap

/**
 * The chat's activity shelf (upstream `App/Chat/Activity`): a glass pill above the composer naming what runs beside
 * the reply ("2 helpers · 1 background"), opening a sheet with the reply's steps, the helpers (each with its page:
 * output, Steer, Stop), the background commands (Stop Task) and the teammates the bot waits on.
 */
@Composable
fun ActivityPill(state: ChatActivity.State, onOpen: () -> Unit) {
    val entries = state.pill
    if (entries.isEmpty()) return
    val running = entries.any { it.running }
    val attention = entries.any { it.attention }
    val words = ActivityPillWords.words(entries)
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), Alignment.Center) {
        Row(
            Modifier.height(34.dp).glass(CircleShape, 3.dp).tap(onClick = onOpen).padding(horizontal = 14.dp)
                .semantics { contentDescription = words + if (running) ", running" else "" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                attention -> Icon(Icons.Rounded.ErrorOutline, null, tint = LocalChatColors.current.attention, modifier = Modifier.size(16.dp))
                running -> ActivitySpinner(Modifier.size(14.dp), strokeWidth = 1.5.dp)
            }
            if (attention || running) Spacer(Modifier.width(8.dp))
            Text(words, style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The shelf opened: the overview, or one helper's page. [steps] are the running reply's (null when there is none). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ActivityShelfSheet(activity: ChatActivity, steps: List<Part.Tool>?, onSteps: (List<Part.Tool>) -> Unit, onDismiss: () -> Unit) {
    val state by activity.state.collectAsState()
    var helper by remember { mutableStateOf<String?>(null) }
    DisposableEffect(helper) {
        activity.openHelper(helper)
        onDispose { activity.openHelper(null) }
    }
    HQSheet(onDismissRequest = onDismiss) {
        val open = helper?.let { id -> state.roster.items.firstOrNull { it.id == id } }
        if (open != null) HelperPage(activity, state, open, onBack = { helper = null })
        else Overview(activity, state, steps, onSteps, onHelper = { helper = it }, onDismiss)
    }
}

@Composable
private fun ColumnScope.Overview(
    activity: ChatActivity, state: ChatActivity.State, steps: List<Part.Tool>?, onSteps: (List<Part.Tool>) -> Unit,
    onHelper: (String) -> Unit, onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var confirmKill by remember { mutableStateOf<BackgroundProcess?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val now = System.currentTimeMillis() / 1000.0
    SheetHeader("Activity", onDismiss)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
        if (!steps.isNullOrEmpty()) ShelfGroup("This Reply") {
            ShelfRow(onClick = { onSteps(steps) }) {
                Leading(running = steps.any { it.running })
                Column(Modifier.weight(1f)) {
                    Text("Steps", style = HQType.body, color = HQColors.label)
                    Text(ToolWords.summary(steps), style = HQType.footnote, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Chevron()
            }
        }
        if (state.roster.items.isNotEmpty()) {
            val live = state.roster.liveCount
            ShelfGroup("Helpers", trailing = if (live > 0) "$live running" else null) {
                state.roster.items.forEachIndexed { i, s ->
                    if (i > 0) Hairline()
                    ShelfRow(onClick = { onHelper(s.id) }) {
                        HelperIcon(s.status)
                        Column(Modifier.weight(1f)) {
                            Text(s.goal, style = HQType.body, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(SubagentRules.rowDetail(s), style = HQType.footnote, color = if (s.status == SubagentStatus.FAILED) LocalChatColors.current.danger else HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Chevron()
                    }
                }
            }
        }
        if (state.processes.isNotEmpty()) ShelfGroup("Background Tasks") {
            state.processes.forEachIndexed { i, p ->
                if (i > 0) Hairline()
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Leading(running = true)
                    Column(Modifier.weight(1f)) {
                        Text(p.command.ifBlank { p.id }, style = HQType.subheadline, fontFamily = FontFamily.Monospace, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val detail = listOfNotNull("Running", p.uptimeSeconds?.let(BackgroundProcess::uptime), p.watchHit?.let { "matched “$it”" }).joinToString(" · ")
                        Text(detail, style = HQType.footnote, color = HQColors.label2)
                        p.tail.lineSequence().lastOrNull { it.isNotBlank() }?.let {
                            Text(it.trim(), style = HQType.caption1, fontFamily = FontFamily.Monospace, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    val stopping = p.id in state.stopping
                    Text(
                        if (stopping) "Stopping…" else "Stop", style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold),
                        color = if (stopping) HQColors.label3 else LocalChatColors.current.danger,
                        modifier = Modifier.clip(CircleShape).background(HQColors.fill3).tap(enabled = !stopping) { confirmKill = p }.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
        if (state.teammates.isNotEmpty()) ShelfGroup("Teammates", footer = BotDeliveryRow.NEVER_RESENT_NOTICE) {
            state.teammates.forEachIndexed { i, t ->
                if (i > 0) Hairline()
                TeammateRow(t, now) { activity.dismiss(t) }
            }
        }
        if (steps.isNullOrEmpty() && state.isEmpty) Text(
            "Nothing is running beside this chat.", style = HQType.body, color = HQColors.label2,
            modifier = Modifier.fillMaxWidth().padding(32.dp),
        )
    }
    confirmKill?.let { p ->
        HQAlertDialog(
            onDismissRequest = { confirmKill = null }, title = { Text("Stop This Task?") },
            text = { Text("The command stops. The reply and any other tasks keep running.") },
            confirmButton = { HQAlertButton(onClick = {
                confirmKill = null
                scope.launch { runCatching { activity.kill(p.id) }.onFailure { e -> failure = (e as? GatewayError)?.friendly ?: e.message ?: "Couldn’t stop it." } }
            }) { Text("Stop Task", color = LocalChatColors.current.danger) } },
            dismissButton = { HQAlertButton(onClick = { confirmKill = null }) { Text("Cancel") } },
        )
    }
    failure?.let { why ->
        HQAlertDialog(
            onDismissRequest = { failure = null }, title = { Text("Couldn’t Stop the Task") }, text = { Text(why) },
            confirmButton = { HQAlertButton(onClick = { failure = null }) { Text("OK") } },
        )
    }
}

@Composable
private fun TeammateRow(t: BotDeliveryRow, now: Double, onDismiss: () -> Unit) {
    val colors = LocalChatColors.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        when {
            t.needsAttention -> Icon(Icons.Rounded.ErrorOutline, null, tint = if (t.isFailed) colors.danger else colors.attention, modifier = Modifier.size(20.dp))
            t.isWorking -> ActivitySpinner(Modifier.size(18.dp), strokeWidth = 1.5.dp)
            else -> Icon(Icons.Rounded.Schedule, null, tint = HQColors.label3, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t.targetHandle.takeIf { it != t.target } ?: BotDeliveryRow.fallbackDisplayName(t.target), style = HQType.body, color = HQColors.label,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                Text(" · " + BotDeliveryRow.compactAge(t.since, now), style = HQType.footnote, color = HQColors.label3)
            }
            Text(t.statusLine, style = HQType.footnote, color = if (t.needsAttention) (if (t.isFailed) colors.danger else colors.attention) else HQColors.label2)
            if (t.preview.isNotBlank()) Text(t.preview.trim(), style = HQType.footnote, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(36.dp).clip(CircleShape).tap(onClick = onDismiss).semantics { contentDescription = "Dismiss" }, Alignment.Center) {
            Icon(Icons.Rounded.Close, null, tint = HQColors.label3, modifier = Modifier.size(18.dp))
        }
    }
}

/** One helper: its status, output, the words it was sent, Steer and Stop. */
@Composable
private fun ColumnScope.HelperPage(activity: ChatActivity, state: ChatActivity.State, s: SubagentProgress, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var words by remember(s.id) { mutableStateOf("") }
    var sending by remember(s.id) { mutableStateOf(false) }
    var confirmStop by remember(s.id) { mutableStateOf(false) }
    val colors = LocalChatColors.current
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Box(Modifier.size(44.dp).glass(CircleShape, 2.dp).tap(onClick = onBack).semantics { contentDescription = "Back" }.align(Alignment.CenterStart), Alignment.Center) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = HQColors.label, modifier = Modifier.size(22.dp))
        }
        Text("Helper", style = HQType.headline, color = HQColors.label, modifier = Modifier.align(Alignment.Center))
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
        Text(s.goal, style = HQType.title3, color = HQColors.label, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        val facts = listOfNotNull(
            SubagentRules.statusWord(s.status),
            s.routeLabel ?: s.model?.let { net.sitekings.hermeshq.chat.ModelNames.displayName(it) },
            s.toolCount?.toInt()?.takeIf { it > 0 }?.let { "$it ${if (it == 1) "step" else "steps"}" },
            s.durationSeconds?.let { BackgroundProcess.uptime(it.toInt()) },
        )
        Text(facts.joinToString(" · "), style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp))
        val tail = state.tails[s.id]
        if (tail != null && tail.available && tail.text.isNotBlank()) ShelfGroup(if (tail.truncated) "Output (latest)" else "Output") {
            Text(
                tail.text.trimEnd(), fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp, color = HQColors.label,
                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(14.dp),
            )
        } else if (s.stream.isNotEmpty()) ShelfGroup("Steps") {
            s.stream.forEachIndexed { i, e ->
                if (i > 0) Hairline()
                Text(
                    e.text, style = if (e.kind == SubagentStreamEntry.Kind.TOOL) HQType.footnote.copy(fontFamily = FontFamily.Monospace) else HQType.subheadline,
                    color = if (e.isError) colors.danger else if (e.kind == SubagentStreamEntry.Kind.THINKING) HQColors.label2 else HQColors.label,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
        }
        if (s.filesWritten.isNotEmpty() || s.filesRead.isNotEmpty()) ShelfGroup("Files") {
            (s.filesWritten.map { it to "Changed" } + s.filesRead.map { it to "Read" }).forEachIndexed { i, (f, how) ->
                if (i > 0) Hairline()
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp)) {
                    Text(f, style = HQType.footnote, fontFamily = FontFamily.Monospace, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(how, style = HQType.footnote, color = HQColors.label2)
                }
            }
        }
        if (s.isLive) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                HQField(words, { words = it }, Modifier.fillMaxWidth(), placeholder = { Text("Steer this helper") }, maxLines = 4)
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                    Text(
                        "Stop", style = HQType.body, color = colors.danger,
                        modifier = Modifier.clip(CircleShape).background(HQColors.fill3).tap { confirmStop = true }.padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                    val canSend = words.isNotBlank() && !sending
                    Text(
                        if (sending) "Sending…" else "Steer", style = HQType.headline, color = if (canSend) Color.White else HQColors.label3,
                        modifier = Modifier.clip(CircleShape).background(if (canSend) HQColors.tint else HQColors.fill3).tap(enabled = canSend) {
                            sending = true
                            scope.launch { if (activity.steer(s.id, words)) words = ""; sending = false }
                        }.padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
            }
        }
        state.feedback[s.id]?.let { (text, error) ->
            Text(text, style = HQType.footnote, color = if (error) colors.danger else HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp))
        }
    }
    if (confirmStop) HQAlertDialog(
        onDismissRequest = { confirmStop = false }, title = { Text("Stop This Helper?") },
        text = { Text("It stops where it is. The reply keeps running.") },
        confirmButton = { HQAlertButton(onClick = { confirmStop = false; scope.launch { activity.stop(s.id) } }) { Text("Stop Helper", color = colors.danger) } },
        dismissButton = { HQAlertButton(onClick = { confirmStop = false }) { Text("Cancel") } },
    )
}

// ---- Small parts ---------------------------------------------------------------------------------------------------

@Composable
internal fun ShelfGroup(header: String, trailing: String? = null, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 18.dp, bottom = 6.dp)) {
        Text(header, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, style = HQType.subheadline, color = HQColors.label3)
    }
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(HQSheetColors.card), content = content)
    if (footer != null) Text(footer, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 6.dp))
}

@Composable
private fun ShelfRow(onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, content = content)

@Composable
private fun Hairline() = Box(Modifier.padding(start = 48.dp).fillMaxWidth().height(0.5.dp).background(HQColors.separator))

@Composable
private fun Chevron() = Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.padding(start = 6.dp).size(20.dp))

@Composable
private fun Leading(running: Boolean) {
    Box(Modifier.size(20.dp), Alignment.Center) {
        if (running) ActivitySpinner(Modifier.size(18.dp), strokeWidth = 1.5.dp)
        else Icon(Icons.Rounded.CheckCircle, null, tint = LocalChatColors.current.success, modifier = Modifier.size(20.dp))
    }
    Spacer(Modifier.width(12.dp))
}

@Composable
private fun HelperIcon(status: SubagentStatus) {
    val colors = LocalChatColors.current
    Box(Modifier.size(20.dp), Alignment.Center) {
        when (status) {
            SubagentStatus.RUNNING -> ActivitySpinner(Modifier.size(18.dp), strokeWidth = 1.5.dp)
            SubagentStatus.QUEUED -> Icon(Icons.Rounded.Schedule, null, tint = HQColors.label3, modifier = Modifier.size(20.dp))
            SubagentStatus.COMPLETED -> Icon(Icons.Rounded.CheckCircle, null, tint = colors.success, modifier = Modifier.size(20.dp))
            SubagentStatus.FAILED -> Icon(Icons.Rounded.ErrorOutline, null, tint = colors.danger, modifier = Modifier.size(20.dp))
            SubagentStatus.INTERRUPTED -> Icon(Icons.Rounded.Cancel, null, tint = HQColors.label3, modifier = Modifier.size(20.dp))
        }
    }
    Spacer(Modifier.width(12.dp))
}
