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

    fun start(action: MaintenanceAction) {
        val a = api ?: return
        running = action; actionError = null
        if (action == MaintenanceAction.UPDATE) more?.noteUpdate(null, true)
        scope.launch {
            try {
                val name = a.start(action)
                var last: ActionStatus? = null
                for (i in 0 until 600) {
                    delay(if (i < 10) 1_000 else 3_000)
                    val st = try { a.actionStatus(name) } catch (e: CancellationException) { throw e } catch (_: Exception) {
                        if (action == MaintenanceAction.RESTART || action == MaintenanceAction.UPDATE) null else throw IllegalStateException("Lost track of this action.")
                    }
                    if (st != null) { last = st; output = action to st; if (!st.running) break }
                }
                if (last?.exitCode?.let { it != 0 } == true) actionError = "${action.output} finished with problems."
                if (action == MaintenanceAction.UPDATE || action == MaintenanceAction.RESTART) gen++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                actionError = MoreWire.reason(e)
            } finally {
                running = null
                if (action == MaintenanceAction.UPDATE) more?.noteUpdate(null, false)
            }
        }
    }

    MorePage("Status & Maintenance", onBack) {
        val r = report
        when {
            r == null && failed != null -> FailedState("Couldn’t Load Status", "Status & Maintenance", failed!!) { failed = null; gen++ }
            r == null -> PageState("Loading…", spinner = true)
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                item {
                    MoreGroup(header = "Gateway") {
                        FactRow("Status", r.gatewayWords, valueColor = if (r.gatewayRunning == false) HQColors.red else HQColors.label2)
                        RowDivider(16); FactRow("Version", r.versionWords)
                        r.releaseDate?.let { RowDivider(16); FactRow("Released", it) }
                        RowDivider(16); FactRow("Active Chats", r.sessionsWords)
                    }
                }
                item {
                    MoreGroup(header = "Updates", footer = update?.message) {
                        FactRow("Hermes", when { checking && update == null -> "Checking…"; update == null -> "Couldn’t check"; else -> update!!.words })
                        val u = update
                        if (u != null && u.canUpdateNow && r.canUpdateHermes) {
                            RowDivider(16)
                            ActionRow(MaintenanceAction.UPDATE.title, busy = running == MaintenanceAction.UPDATE, enabled = running == null) { confirm = MaintenanceAction.UPDATE }
                        }
                        RowDivider(16)
                        ActionRow("Check Again", enabled = !checking) { gen++ }
                    }
                }
                if (r.platforms.isNotEmpty()) item {
                    MoreGroup(header = "Messaging") {
                        r.platforms.forEachIndexed { i, p ->
                            if (i > 0) RowDivider(16)
                            FactRow(p.name, p.errorMessage ?: p.words, valueColor = when { p.isDown -> HQColors.red; p.isUp -> SysColors.green(LocalHQDark.current); else -> HQColors.label2 })
                        }
                    }
                }
                item {
                    MoreGroup(header = "Maintenance", footer = "Run a health check, security audit, or backup on ${MoreWire.hostPhrase}. Nothing is sent anywhere else.") {
                        listOf(MaintenanceAction.DOCTOR, MaintenanceAction.AUDIT, MaintenanceAction.BACKUP).forEachIndexed { i, a ->
                            if (i > 0) RowDivider(16)
                            ActionRow(a.title, busy = running == a, enabled = running == null) { start(a) }
                        }
                        RowDivider(16)
                        ActionRow(MaintenanceAction.RESTART.title, color = LocalChatColors.current.danger, busy = running == MaintenanceAction.RESTART, enabled = running == null) { confirm = MaintenanceAction.RESTART }
                    }
                }
                actionError?.let { item { MoreGroup { NoteRow(it, HQColors.red) } } }
                output?.let { (a, st) ->
                    item {
                        MoreGroup(header = a.output + if (st.running) " · Running" else st.exitCode?.let { if (it == 0) " · Done" else " · Exit $it" } ?: "") {
                            Text(st.lines.takeLast(60).joinToString("\n").ifBlank { "…" }, style = HQType.caption1.copy(fontFamily = FontFamily.Monospace),
                                color = HQColors.label, modifier = Modifier.padding(14.dp))
                        }
                    }
                }
                item { MoreGroup { MoreRow("Usage", MoreGlyphs.of("chart.bar.fill"), androidx.compose.ui.graphics.Color(0xFF0A84FF)) { open("usage") } } }
            }
        }
    }
    confirm?.let { a ->
        val restart = a == MaintenanceAction.RESTART
        HQAlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (restart) "Restart Your Gateway?" else "Update Hermes?") },
            text = { Text(if (restart) "Bots stop for a moment and running replies are interrupted." else "Hermes restarts when the update finishes. Bots stop for a moment.") },
            confirmButton = { HQAlertButton(onClick = { confirm = null; start(a) }) { Text(if (restart) "Restart" else "Update", color = if (restart) LocalChatColors.current.danger else HQColors.tint) } },
            dismissButton = { HQAlertButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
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

