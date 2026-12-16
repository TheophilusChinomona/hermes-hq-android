package net.sitekings.hermeshq.ui.more
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowCircleUp
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import net.sitekings.hermeshq.more.LogLevel
import net.sitekings.hermeshq.more.LogLines
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.tap
import net.sitekings.hermeshq.settings.directoryPanel
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.ActionStatus
import net.sitekings.hermeshq.more.HermesActiveWork
import net.sitekings.hermeshq.more.HermesUpdateChannel
import net.sitekings.hermeshq.more.CommandCenterApi
import net.sitekings.hermeshq.more.GatewayStatusReport
import net.sitekings.hermeshq.more.MaintenanceAction
import net.sitekings.hermeshq.more.MoreState
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.UsageFormat
import net.sitekings.hermeshq.more.UsageReport
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.HQChip
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/** Status & Maintenance (upstream `CommandCenterPage`): gateway status, Hermes updates, platforms, and maintenance. */
@Composable
fun StatusScreen(model: AppModel, onBack: () -> Unit, open: (String) -> Unit) {
    BackHandler(onBack = onBack)
    val http = model.connection?.http
    val api = remember(http) { http?.let(::CommandCenterApi) }
    val more = MoreState.forModel(model)
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<GatewayStatusReport?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var update by remember { mutableStateOf(more?.state?.value?.update) }
    var checking by remember { mutableStateOf(false) }
    var gen by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf<MaintenanceAction?>(null) }
    var running by remember { mutableStateOf<MaintenanceAction?>(null) }
    var output by remember { mutableStateOf<Pair<MaintenanceAction, ActionStatus>?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    // The update flow (upstream HermesUpdateFlow): what it would wait for, a note after Cancel Update, the channel.
    var activeWork by remember { mutableStateOf<HermesActiveWork?>(null) }
    var updateNote by remember { mutableStateOf<String?>(null) }
    var pickChannel by remember { mutableStateOf(false) }
    // The step-by-step Update sheet (upstream HermesUpdate): the run it follows, and whether it is on screen.
    // A run started from Settings › Gateways (or before this page last closed) comes back here too.
    val accountKey = http?.account?.key
    var updateSheet by remember { mutableStateOf(accountKey?.let { HermesUpdateCenter.run(it) }?.takeIf { it.phase == HermesUpdateRun.Phase.WORKING || it.phase == HermesUpdateRun.Phase.ENDED }) }
    var showUpdate by remember { mutableStateOf(false) }
    var channelBusy by remember { mutableStateOf(false) }

    LaunchedEffect(api, gen) {
        api ?: return@LaunchedEffect
        try { report = api.status(); failed = null; more?.markMissing("command-center", false) }
        catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (report == null) failed = MoreWire.reason(e)
            if (MoreWire.isMissingRoute(e)) more?.markMissing("command-center", true)
        }
        checking = true
        try { update = api.updateCheck(force = gen > 0); more?.noteUpdate(update, false) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        checking = false
    }

    fun startUpdate(force: Boolean) {
        val a = api ?: return
        val name = http?.account?.displayHost ?: "your gateway"
        val run = HermesUpdateRun(name, from = update?.currentVersion ?: report?.version, to = update?.sourceVersion,
            place = http?.account?.let { HermesUpdateCenter.place(it, inUse = true) })
        updateSheet = run; showUpdate = true
        running = MaintenanceAction.UPDATE; actionError = null; updateNote = null
        more?.noteUpdate(null, true)
        // Followed by the update centre, so it keeps going when this page closes (Settings' row shows it meanwhile).
        val job = HermesUpdateCenter.start(accountKey ?: "current", run, a, force) { profile -> model.botFor(profile)?.name ?: profile.replaceFirstChar { it.uppercase() } }
        scope.launch {
            try { job.join() } finally {
                running = null
                more?.noteUpdate(null, false)
                gen++
            }
        }
    }

    fun start(action: MaintenanceAction, force: Boolean = false) {
        if (action == MaintenanceAction.UPDATE) { startUpdate(force); return }
        val a = api ?: return
        running = action; actionError = null
        scope.launch {
            try {
                val name = a.start(action)
                var last: ActionStatus? = null
                for (i in 0 until 600) {
                    delay(if (i < 10) 1_000 else 3_000)
                    val st = try { a.actionStatus(name) } catch (e: CancellationException) { throw e } catch (_: Exception) {
                        if (action == MaintenanceAction.RESTART) null else throw IllegalStateException("Lost track of this action.")
                    }
                    if (st != null) { last = st; output = action to st; if (!st.running) break }
                }
                if (last?.exitCode?.let { it != 0 } == true) actionError = "${action.output} finished with problems."
                if (action == MaintenanceAction.RESTART) gen++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                actionError = MoreWire.reason(e)
            } finally {
                running = null
            }
        }
    }

    MorePage("Status & Maintenance", onBack) {
        val r = report
        when {
            r == null && failed != null -> FailedState("Couldn’t Load Status", "Status & Maintenance", failed!!) { failed = null; gen++ }
            r == null -> PageState("Loading…", spinner = true)
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                // Owner's screenshot (upstream `CommandCenterSystem`): Version, Messaging with its dot, Active Sessions.
                item {
                    StatusGroup(header = "Status") {
                        StatusFact("Version", r.versionWords)
                        RowDivider(16)
                        StatusFact("Messaging", r.gatewayWords, dot = r.gatewayRunning?.let { if (it) SysColors.green(LocalHQDark.current) else HQColors.red })
                        RowDivider(16)
                        StatusFact("Active Sessions", r.sessionsWords)
                    }
                }
                if (r.platforms.isNotEmpty()) item {
                    StatusGroup(header = "Messaging Platforms", footer = "For the whole gateway, all bots together. Each bot’s apps are set up in Messaging.") {
                        r.platforms.forEachIndexed { i, p ->
                            if (i > 0) RowDivider(16)
                            if (p.isUp && !p.isDown && p.errorMessage == null) {
                                StatusFact(p.name, p.words, SysColors.green(LocalHQDark.current))
                            } else {
                                FactRow(p.name, p.errorMessage ?: p.words, valueColor = if (p.isDown) HQColors.red else HQColors.label2,
                                    onClick = { open("messaging") })
                            }
                        }
                    }
                }
                // One Maintenance list (upstream `CommandCenterMaintenance` on the phone): Restart and Update lead it,
                // the three checks, then Recent Logs; every row with its mark.
                item {
                    val u = update
                    val footer = listOfNotNull(
                        u?.message?.takeIf { (!u.canUpdateNow || !r.canUpdateHermes) && u.behind != 0 },
                        "Run a health check, security audit, or backup on ${MoreWire.hostPhrase}. Nothing is sent anywhere else.",
                    ).joinToString("\n")
                    StatusGroup(header = "Maintenance", footer = footer) {
                        MaintenanceRow(MaintenanceAction.RESTART.title, Icons.Rounded.Refresh, busy = running == MaintenanceAction.RESTART, enabled = running == null) {
                            confirm = MaintenanceAction.RESTART
                        }
                        RowDivider(60)
                        val canUpdate = u != null && u.canUpdateNow && r.canUpdateHermes
                        MaintenanceRow(
                            MaintenanceAction.UPDATE.title, Icons.Outlined.ArrowCircleUp, tint = canUpdate,
                            value = when { checking && u == null -> "Checking…"; u == null -> "Couldn’t Check"; else -> u.updateWords },
                            busy = running == MaintenanceAction.UPDATE || updateSheet?.isRunning == true, enabled = (canUpdate && running == null) || updateSheet != null,
                        ) {
                            // A run under way (or just ended): its sheet comes back.
                            if (updateSheet != null) { showUpdate = true; return@MaintenanceRow }
                            // Pre-flight (Hermes v1.0.0): what the update would wait for, said before it starts.
                            scope.launch {
                                activeWork = try { api?.updateActiveWork() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                                confirm = MaintenanceAction.UPDATE
                            }
                        }
                        if (u != null && u.channelSelectable) {
                            RowDivider(60)
                            MaintenanceRow("Update Channel", Icons.Outlined.ArrowCircleUp, value = if (channelBusy) "Switching…" else HermesUpdateChannel.parse(u.channel)?.title ?: u.channel ?: "Stable",
                                enabled = running == null && !channelBusy, chevron = true) { pickChannel = true }
                        }
                        if (!checking && (u == null || u.couldNotCheck)) {
                            RowDivider(60)
                            ActionRow("Check Again") { gen++ }
                        }
                        listOf(MaintenanceAction.DOCTOR, MaintenanceAction.AUDIT, MaintenanceAction.BACKUP).forEach { a ->
                            RowDivider(60)
                            MaintenanceRow(a.title, a.mark, busy = running == a, enabled = running == null) { start(a) }
                        }
                        RowDivider(60)
                        MaintenanceRow("Recent Logs", Icons.Outlined.Description, chevron = true) { open("command-center.logs") }
                    }
                }
                updateNote?.let { item { MoreGroup { NoteRow(it, HQColors.tint) } } }
                actionError?.let { item { MoreGroup { NoteRow(it, HQColors.red) } } }
                output?.let { (a, st) ->
                    item {
                        MoreGroup(header = a.output + if (st.running) " · Running" else st.exitCode?.let { if (it == 0) " · Done" else " · Exit $it" } ?: "") {
                            Text(st.lines.takeLast(60).joinToString("\n").ifBlank { "…" }, style = HQType.caption1.copy(fontFamily = FontFamily.Monospace),
                                color = HQColors.label, modifier = Modifier.padding(14.dp))
                        }
                    }
                }
            }
        }
    }
    confirm?.let { a ->
        val restart = a == MaintenanceAction.RESTART
        val busy = !restart && activeWork?.isBusy == true
        HQAlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (restart) "Restart Your Gateway?" else "Update Hermes?") },
            text = { Text(when {
                restart -> "Bots stop for a moment and running replies are interrupted."
                busy -> updateBusyWords(activeWork!!)
                else -> "Hermes restarts when the update finishes. Bots stop for a moment."
            }) },
            confirmButton = {
                if (busy) HQAlertButton(onClick = { confirm = null; start(a, force = true) }) { Text("Stop Them and Update", color = LocalChatColors.current.danger) }
                HQAlertButton(onClick = { confirm = null; start(a) }) { Text(if (restart) "Restart" else if (busy) "Update When They Finish" else "Update", color = if (restart) LocalChatColors.current.danger else HQColors.tint) }
            },
            dismissButton = { HQAlertButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
    updateSheet?.takeIf { showUpdate }?.let { run ->
        HermesUpdateSheet(
            run,
            onClose = {
                showUpdate = false
                // An ended run that's been seen is done: the row goes back to the gateway's own state.
                if (!run.working) { updateSheet = null; accountKey?.let { if (HermesUpdateCenter.run(it) === run) HermesUpdateCenter.forget(it) } }
            },
            onStopWaiting = {
                scope.launch {
                    try { api?.startUpdate(force = true, escalate = true, actionId = run.actionId) }
                    catch (e: CancellationException) { throw e } catch (e: Exception) { actionError = MoreWire.reason(e) }
                }
            },
            onCancel = {
                scope.launch {
                    try {
                        val stopped = api?.cancelUpdate(run.actionId) == true
                        updateNote = if (stopped) "Cancelling the update…" else "The update is past the point where it can be cancelled."
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { actionError = MoreWire.reason(e) }
                }
            },
        )
    }
    if (pickChannel) {
        val current = HermesUpdateChannel.parse(update?.channel) ?: HermesUpdateChannel.STABLE
        net.sitekings.hermeshq.settings.ChoiceDialog("Update Channel", HermesUpdateChannel.entries.map { it.wire to it.title }, current.wire,
            lines = mapOf("stable" to "Tested releases", "canary" to "Release candidates, a little ahead", "main" to "Every change as it lands"),
            onPick = { wire ->
                pickChannel = false
                val next = HermesUpdateChannel.parse(wire) ?: return@ChoiceDialog
                if (next == current) return@ChoiceDialog
                channelBusy = true
                scope.launch {
                    try { update = api?.setUpdateChannel(next); more?.noteUpdate(update, false) }
                    catch (e: CancellationException) { throw e } catch (e: Exception) { actionError = (e as? IllegalStateException)?.message ?: MoreWire.reason(e) }
                    channelBusy = false
                }
            }, onDismiss = { pickChannel = false })
    }
}

/** The pre-flight words when work is still running (Hermes v1.0.0 active work). */
internal fun updateBusyWords(w: HermesActiveWork): String {
    val n = maxOf(w.count, w.labels.size)
    val list = w.labels.take(4).joinToString("\n") { "• $it" } + if (w.labels.size > 4) "\n• and ${w.labels.size - 4} more" else ""
    return "${if (n == 1) "1 thing is" else "$n things are"} still running:\n$list\n\nHermes can wait for ${if (n == 1) "it" else "them"} to finish before it updates, or stop ${if (n == 1) "it" else "them"} now."
}

/** A Status row: its label, and at the far right its value (after a coloured dot for Messaging). */
@Composable
private fun StatusGroup(header: String, footer: String? = null, content: @Composable () -> Unit) {
    Column(Modifier.directoryPanel()) {
        Text(header, style = HQType.headline, color = HQColors.label2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        content()
        if (footer != null) Text(footer, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
    }
}

@Composable
private fun StatusFact(label: String, value: String, dot: Color? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = HQType.subheadline, color = HQColors.label, modifier = Modifier.weight(1f))
        dot?.let { Box(Modifier.padding(start = 12.dp, end = 8.dp).size(9.dp).clip(CircleShape).background(it)) }
        Text(value, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(start = if (dot == null) 12.dp else 0.dp))
    }
}

/** A maintenance action's mark (upstream `MaintenanceAction.symbol`). */
private val MaintenanceAction.mark: ImageVector get() = when (this) {
    MaintenanceAction.DOCTOR -> Icons.Outlined.MonitorHeart
    MaintenanceAction.AUDIT -> Icons.Outlined.Shield
    MaintenanceAction.BACKUP -> Icons.Outlined.Storage
    MaintenanceAction.RESTART -> Icons.Rounded.Refresh
    MaintenanceAction.UPDATE -> Icons.Outlined.ArrowCircleUp
}

/**
 * One Maintenance row (upstream `MaintenanceMark` and its row): the glyph on a quiet 28 dp tile, the title, then a
 * value ("Up to Date"), a spinner while it runs, or a chevron. [tint] marks an update that can be applied now.
 */
@Composable
private fun MaintenanceRow(
    title: String, icon: ImageVector, value: String? = null, tint: Boolean = false, chevron: Boolean = false,
    busy: Boolean = false, enabled: Boolean = true, onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().tap(enabled = enabled && !busy, onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp)
            .testTag("command-center.row.$title"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(HQColors.fill3), Alignment.Center) {
            Icon(icon, null, tint = if (tint) HQColors.tint else HQColors.label2, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(14.dp))
        Text(title, style = HQType.body, color = if (tint) HQColors.tint else HQColors.label, maxLines = 1, modifier = Modifier.weight(1f))
        value?.let { Text(it, style = HQType.body, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp)) }
        if (busy) net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.padding(start = 8.dp).size(18.dp), strokeWidth = 2.dp)
        if (chevron) Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(22.dp))
    }
}

/**
 * Status & Maintenance › Recent Logs (upstream `CommandCenterLogs`): the gateway's last 200 log lines, newest first, in
 * monospace (errors red, warnings orange); the level menu at the top right asks for All, Errors or Warnings.
 */
@Composable
fun RecentLogsScreen(model: AppModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val http = model.connection?.http
    var level by rememberSaveable { mutableStateOf(LogLevel.ALL) }
    var lines by remember { mutableStateOf<List<String>?>(null) }
    var shown by remember { mutableStateOf(LogLevel.ALL) }
    var failed by remember { mutableStateOf<String?>(null) }
    var gen by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(http, level, gen) {
        http ?: return@LaunchedEffect
        try { lines = CommandCenterApi(http).logs(level).asReversed(); shown = level; failed = null }
        catch (e: CancellationException) { throw e } catch (e: Exception) { failed = MoreWire.reason(e) }
    }
    MorePage("Recent Logs", onBack, actions = {
        Box {
            GlassCircleButton(Icons.Rounded.FilterList, "Level", tint = if (level != LogLevel.ALL) HQColors.tint else HQColors.label) { menu = true }
            HQMenu(menu, { menu = false }, title = "Level") {
                LogLevel.entries.forEach { l -> HQMenuItem(l.title, checked = l == level) { menu = false; level = l } }
            }
        }
    }) {
        val list = lines
        when {
            list == null && failed != null -> FailedState("Couldn’t Load Logs", "Recent Logs", failed!!) { failed = null; gen++ }
            list == null -> PageState("Loading logs…", spinner = true)
            list.isEmpty() -> PageState(if (shown == LogLevel.ALL) "No Logs" else "No ${shown.title}",
                if (shown == LogLevel.ALL) "The gateway’s log is empty." else "The gateway’s recent log has no ${shown.title.lowercase()}.", Icons.Outlined.Description)
            else -> LazyColumn(Modifier.fillMaxSize().testTag("command-center.logs.list"), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                failed?.let { reason -> item { MoreGroup { NoteRow("Couldn’t refresh. Showing the last lines. $reason", HQColors.label2) } } }
                items(list.size) { i ->
                    val line = list[i]
                    var whole by remember(line) { mutableStateOf(false) }
                    Text(
                        line.ifEmpty { " " }, style = HQType.caption1.copy(fontFamily = FontFamily.Monospace),
                        color = when (LogLines.level(line)) { LogLines.Level.ERROR -> HQColors.red; LogLines.Level.WARNING -> HQColors.orange; null -> HQColors.label },
                        maxLines = if (whole) Int.MAX_VALUE else 6, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().let { if (line.length > 120) it.tap { whole = !whole } else it }.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

/** Usage (upstream `UsagePage`): tokens, estimated cost and chats over 7 / 30 / 90 days, a daily chart, by model. */
@Composable
fun UsageScreen(model: AppModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val http = model.connection?.http
    var days by rememberSaveable { mutableIntStateOf(7) }
    var report by remember { mutableStateOf<UsageReport?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var gen by remember { mutableIntStateOf(0) }
    LaunchedEffect(http, days, gen) {
        http ?: return@LaunchedEffect
        try { report = CommandCenterApi(http).usage(days); failed = null }
        catch (e: CancellationException) { throw e } catch (e: Exception) {
            failed = MoreWire.reason(e)
            if (MoreWire.isMissingRoute(e)) MoreState.forModel(model)?.markMissing("usage", true)
        }
    }
    MorePage("Usage", onBack) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(7, 30, 90).forEach { d -> HQChip("${d}d", d == days) { if (d != days) { days = d; report = null; failed = null } } }
        }
        val r = report
        when {
            r == null && failed != null -> FailedState("Couldn’t Load Usage", "Usage", failed!!) { failed = null; gen++ }
            r == null -> PageState("Loading…", spinner = true)
            r.isEmpty -> PageState("No Usage Yet", "Chats with your bots show up here.")
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                item { UsageSummary(r) }
                if (r.models.isNotEmpty()) item {
                    MoreGroup(header = "By Model") {
                        r.models.forEachIndexed { i, m ->
                            if (i > 0) RowDivider(16)
                            FactRow(net.sitekings.hermeshq.more.ModelName.display(m.name), "${UsageFormat.compact(m.tokens)} · ${UsageFormat.cost(m.cost)}")
                        }
                    }
                }
                if (r.skills.isNotEmpty()) item {
                    MoreGroup(header = "Top Skills") {
                        r.skills.forEachIndexed { i, (n, c) -> if (i > 0) RowDivider(16); FactRow(n, c.toString()) }
                    }
                }
            }
        }
    }
}

/** Tokens, est. cost and chats over a small daily bar chart: the Usage page's head and the Favorites card. */
@Composable
fun UsageSummary(r: UsageReport, compact: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(horizontal = if (compact) 0.dp else 16.dp, vertical = if (compact) 0.dp else 8.dp)
        .let { if (compact) it else it.clip(RoundedCornerShape(26.dp)).background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer).padding(16.dp) }) {
        Row(Modifier.fillMaxWidth()) {
            Stat("Tokens", r.tokens?.let(UsageFormat::compact) ?: "—", compact, Modifier.weight(1f))
            Stat(if (compact) "Cost" else "Est. Cost", UsageFormat.cost(r.cost), compact, Modifier.weight(1f))
            Stat("Chats", r.sessions?.toString() ?: "—", compact, Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        val max = (r.daily.maxOfOrNull { it.tokens } ?: 0L).coerceAtLeast(1L)
        Row(Modifier.fillMaxWidth().height(if (compact) 44.dp else 90.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
            r.daily.takeLast(if (compact) 14 else 90).forEach { d ->
                Box(Modifier.weight(1f).fillMaxHeight((d.tokens.toFloat() / max).coerceIn(0.04f, 1f)).clip(RoundedCornerShape(3.dp)).background(HQColors.tint))
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, compact: Boolean, modifier: Modifier) {
    Column(modifier) {
        Text(value, style = (if (compact) HQType.headline else HQType.title3).copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 1)
        Text(label, style = HQType.caption1, color = HQColors.label2)
    }
}

