package net.sitekings.hermeshq.pages.jobs

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.settings.ChoiceDialog
import net.sitekings.hermeshq.settings.FailureAlert
import net.sitekings.hermeshq.settings.FailureCard
import net.sitekings.hermeshq.settings.FieldRow
import net.sitekings.hermeshq.settings.Haptics
import net.sitekings.hermeshq.settings.LoadingRow
import net.sitekings.hermeshq.settings.NavRow
import net.sitekings.hermeshq.settings.SectionFooter
import net.sitekings.hermeshq.settings.SettingsGroup
import net.sitekings.hermeshq.settings.SettingsPage
import net.sitekings.hermeshq.settings.SheetPage
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSegments
import net.sitekings.hermeshq.ui.kit.HQType
import java.time.Duration
import java.time.Instant

/**
 * A new job from a blueprint (upstream "Start from" in JobEditorSheet, docs/spec/3x-jobs.md §6.6): the bot, each field
 * the template asks for (a time, a choice, where to deliver, or words) and Create, which sends
 * `POST /api/cron/blueprints/instantiate`. A refusal that names a field marks that field.
 */
@Composable
internal fun BlueprintJobScreen(store: JobsStore, blueprint: Blueprint, bots: List<Bot>, profile: String, onDirty: (Boolean) -> Unit, onClose: () -> Unit, onCreated: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val first = remember(blueprint) { JobBlueprints.initialValues(blueprint) }
    var slots by remember(blueprint) { mutableStateOf(first) }
    var owner by remember { mutableStateOf(profile) }
    var targets by remember { mutableStateOf<List<DeliveryTarget>>(emptyList()) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var failedField by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf<BlueprintField?>(null) }
    LaunchedEffect(owner) { targets = runCatching { store.api.deliveryTargets(owner) }.getOrDefault(emptyList()) }
    LaunchedEffect(slots) { onDirty(slots != first) }
    val incomplete = JobBlueprints.isIncomplete(blueprint, slots)

    SheetPage(blueprint.title, "Cancel", onClose, if (saving) "Creating…" else "Create", !saving && !incomplete, onTrailing = {
        saving = true; failure = null; failedField = null
        scope.launch {
            when (val r = store.instantiate(blueprint, JobBlueprints.values(blueprint, slots), owner)) {
                is JobsStore.EditResult.Done -> { Haptics.success(context); onDirty(false); store.notice("Job Created"); onCreated() }
                is JobsStore.EditResult.Failed -> {
                    Haptics.error(context)
                    failure = JobBlueprints.cleanFieldError(r.reason)
                    failedField = JobBlueprints.fieldNamed(r.reason, blueprint)
                }
            }
            saving = false
        }
    }) {
        if (blueprint.description.isNotEmpty()) item { SectionFooter(blueprint.description) }
        if (bots.size >= 2) item {
            SettingsGroup {
                NavRow("Bot", value = bots.firstOrNull { it.profile == owner }?.name ?: owner) {
                    picking = BlueprintField("__bot", "enum", "Bot", options = bots.map { it.profile })
                }
            }
        }
        blueprint.fields.forEach { f ->
            item(f.name) {
                val value = slots[f.name].orEmpty()
                val marked = failedField == f.name
                SettingsGroup(footer = if (marked) failure else JobBlueprints.fieldHelp(f)) {
                    when (JobBlueprints.control(f)) {
                        JobBlueprints.Control.TEXT -> FieldRow(value, { slots = slots + (f.name to it) }, JobBlueprints.placeholder(f), label = f.title + if (f.optional) " (Optional)" else "")
                        JobBlueprints.Control.CHOICE -> NavRow(f.title, value = value.takeIf { it.isNotEmpty() }?.let { JobBlueprints.optionLabel(f, it) } ?: "Choose") { picking = f }
                        JobBlueprints.Control.TIME -> NavRow(f.title, value = value.ifEmpty { "Choose" }) {
                            picking = f.copy(options = (0..23).flatMap { h -> listOf(0, 15, 30, 45).map { m -> JobBlueprints.timeValue(h, m) } })
                        }
                        JobBlueprints.Control.DELIVER -> NavRow(f.title, value = deliverWords(value, targets)) {
                            picking = f.copy(options = listOf(JobDelivery.FALLBACK) + targets.filter { it.homeTargetSet }.map { it.id })
                        }
                    }
                }
            }
        }
        if (failure != null && failedField == null) item { SectionFooter(failure!!) }
    }
    picking?.let { f ->
        val options = if (f.name == "__bot") bots.map { it.profile to it.name }
            else if (f.name == JobBlueprints.DELIVER_FIELD) f.options.map { it to deliverWords(it, targets) }
            else if (JobBlueprints.control(f) == JobBlueprints.Control.TIME) f.options.map { it to it }
            else f.options.map { it to JobBlueprints.optionLabel(f, it) }
        ChoiceDialog(f.title, options, if (f.name == "__bot") owner else slots[f.name], onPick = { v ->
            picking = null
            if (f.name == "__bot") owner = v else { slots = slots + (f.name to v); if (failedField == f.name) failedField = null }
        }, onDismiss = { picking = null })
    }
}

private fun deliverWords(value: String, targets: List<DeliveryTarget>): String = when (value) {
    "", JobDelivery.FALLBACK -> "Save to Jobs"
    else -> targets.firstOrNull { it.id == value }?.name ?: JobWords.titleCase(value)
}

/** The Jobs list's Blueprints group (after the jobs, filtered by the search). */
@Composable
internal fun BlueprintsGroup(blueprints: List<Blueprint>, onOpen: (Blueprint) -> Unit) {
    SettingsGroup(header = "Start from a Blueprint") {
        blueprints.forEach { b -> NavRow(b.title, help = b.description.ifEmpty { null }) { onOpen(b) } }
    }
}

/** "3h ago" from a delivery time (seconds). */
internal fun inboxAge(at: Double?, now: Instant = Instant.now()): String {
    if (at == null || at <= 0) return ""
    val s = Duration.between(Instant.ofEpochMilli((at * 1000).toLong()), now).seconds.coerceAtLeast(0)
    return when {
        s < 60 -> "now"
        s < 3600 -> "${s / 60}m ago"
        s < 86_400 -> "${s / 3600}h ago"
        else -> "${s / 86_400}d ago"
    }
}

/**
 * The Cron Inbox (upstream CronInboxViewController, `inbox.list` / `inbox.read`): scheduled job deliveries, All or
 * Unread, a dot on the unread. Opening one marks it read and opens its chat; a long press marks it read or unread.
 */
@Composable
internal fun CronInboxScreen(api: CronInboxApi, profile: String?, onBack: () -> Unit, onOpen: (InboxItem) -> Unit) {
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf<InboxPage?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var unreadOnly by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(api, reload) {
        try { page = api.list(profile) ?: InboxPage(emptyList(), 0); error = null } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = JobsApi.reason(e)
        }
    }

    fun setRead(item: InboxItem, read: Boolean) {
        val before = page ?: return
        page = before.copy(items = before.items.map { if (it.sessionId == item.sessionId) it.copy(unread = !read) else it },
            unreadCount = (before.unreadCount + if (read && item.unread) -1 else if (!read && !item.unread) 1 else 0).coerceAtLeast(0))
        scope.launch {
            try { api.setRead(item.sessionId, read, profile) } catch (e: Exception) {
                if (e is CancellationException) throw e
                page = before; failure = JobsApi.reason(e)
            }
        }
    }

    val p = page
    SettingsPage("Inbox", onBack) {
        item {
            HQSegments(listOf("All", if ((p?.unreadCount ?: 0) > 0) "Unread (${p!!.unreadCount})" else "Unread"), if (unreadOnly) 1 else 0, { unreadOnly = it == 1 },
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
        }
        val shown = p?.items?.filter { !unreadOnly || it.unread }
        when {
            p == null && error != null -> item { FailureCard("Couldn’t Load Inbox. $error", onRetry = { error = null; reload++ }) }
            p == null -> item { LoadingRow() }
            shown.isNullOrEmpty() -> item {
                SettingsGroup(footer = if (unreadOnly) "You have no unread scheduled job deliveries." else "Scheduled jobs delivering to Inbox will appear here.") {
                    Text(if (unreadOnly) "All Caught Up" else "No Inbox Deliveries Yet", style = HQType.headline, color = HQColors.label, modifier = Modifier.padding(16.dp))
                }
            }
            else -> item {
                SettingsGroup(footer = "Touch and hold a delivery to mark it read or unread.") {
                    shown.forEach { item -> InboxRow(item, onOpen = { if (item.unread) setRead(item, true); onOpen(item) }, onToggle = { setRead(item, item.unread) }) }
                }
            }
        }
    }
    failure?.let { FailureAlert("Couldn’t Change It", it, null) { failure = null } }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun InboxRow(item: InboxItem, onOpen: () -> Unit, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().combinedClickable(onClick = onOpen, onLongClick = onToggle).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 7.dp).size(8.dp).clip(CircleShape).background(if (item.unread) HQColors.tint else androidx.compose.ui.graphics.Color.Transparent))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.jobName, style = HQType.body.copy(fontWeight = if (item.unread) FontWeight.SemiBold else FontWeight.Normal), color = HQColors.label,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (item.running) Text("  Running", style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2)
                Spacer(Modifier.weight(1f))
                Text(inboxAge(item.deliveredAt), style = HQType.caption1, color = HQColors.label2)
            }
            if (item.preview.isNotEmpty()) Text(item.preview, style = HQType.footnote, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
