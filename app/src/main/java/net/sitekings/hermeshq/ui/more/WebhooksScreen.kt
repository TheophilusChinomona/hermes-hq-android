package net.sitekings.hermeshq.ui.more

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Webhook
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.GatewayRestart
import net.sitekings.hermeshq.more.MoreRest
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.WebhookCreated
import net.sitekings.hermeshq.more.WebhookDeliver
import net.sitekings.hermeshq.more.WebhookForm
import net.sitekings.hermeshq.more.WebhookRoute
import net.sitekings.hermeshq.more.WebhookWords
import net.sitekings.hermeshq.more.WebhooksAnswer
import net.sitekings.hermeshq.more.WebhooksApi
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQChip
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSwitch
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap
import java.text.DateFormat
import java.util.Date

/**
 * More › Webhooks (docs/spec/3x-morepages.md §13; upstream `App/Pages/More/Webhooks/WebhooksPages.swift`): the
 * receiver switch, each webhook with its switch, Copy URL and Delete, and New Webhook. A created webhook's secret is
 * shown once in the "Webhook Created" sheet and kept nowhere else.
 */
@Composable
fun WebhooksScreen(model: AppModel, onBack: () -> Unit) {
    val http = model.connection?.http
    val scope = rememberCoroutineScope()
    val vm = remember(http) { WebhooksVm(http?.let(::WebhooksApi), http?.let(MoreRest::of), scope) }
    val link = model.connection?.link?.collectAsState()?.value
    val online = link is GatewayConnection.Link.Ready

    LaunchedEffect(vm, vm.gen) { vm.load() }
    vm.dialog?.let { d -> MoreConfirm(d) { vm.dialog = null } }
    vm.created?.let { c -> Dialog({}, DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false)) { WebhookCreatedSheet(c) { vm.created = null } } }

    val open = vm.openName?.let { n -> vm.answer?.subscriptions?.firstOrNull { it.name == n } }
    when {
        vm.form != null -> WebhookFormPage(vm, online) { vm.form = null }
        vm.openName != null -> WebhookDetailPage(vm, open, online) { vm.openName = null }
        else -> WebhooksList(vm, online, onBack)
    }
}

internal class WebhooksVm(private val api: WebhooksApi?, private val rest: MoreRest?, private val scope: CoroutineScope) {
    var answer by mutableStateOf<WebhooksAnswer?>(null)
    var failed by mutableStateOf<String?>(null)
    var gen by mutableIntStateOf(0)
    var query by mutableStateOf("")
    var openName by mutableStateOf<String?>(null)
    var form by mutableStateOf<WebhookForm?>(null)
    var creating by mutableStateOf(false)
    var created by mutableStateOf<WebhookCreated?>(null)
    var dialog by mutableStateOf<MoreDialog?>(null)
    var enabling by mutableStateOf(false)
    var restartNeeded by mutableStateOf(false)
    var restartPhase by mutableStateOf<GatewayRestart.Phase>(GatewayRestart.Phase.Idle)
    var note by mutableStateOf<String?>(null)
    val busy = mutableStateMapOf<String, Boolean>()
    private var restartJob: Job? = null

    suspend fun load() {
        val a = api ?: return
        try { answer = a.list(); failed = null }
        catch (e: CancellationException) { throw e } catch (e: Exception) { if (answer == null) failed = MoreWire.reason(e) }
    }

    fun refresh() { gen++ }

    fun turnOn() {
        val a = api ?: return
        if (enabling) return
        enabling = true
        scope.launch {
            try {
                val r = a.enable()
                restartNeeded = r.showsRestartNotice
                note = if (r.restartStarted) "Your gateway is restarting." else r.restartError
                load()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                dialog = MoreDialog("Couldn’t Turn On Webhooks", MoreWire.reason(e))
            } finally { enabling = false }
        }
    }

    fun toggle(route: WebhookRoute, on: Boolean) {
        val a = api ?: return
        if (busy[route.name] == true) return
        busy[route.name] = true
        fun set(v: Boolean) { answer = answer?.let { s -> s.copy(subscriptions = s.subscriptions.map { if (it.name == route.name) it.copy(enabled = v) else it }) } }
        set(on)
        scope.launch {
            try { a.setEnabled(route.name, on) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                set(route.enabled); dialog = MoreDialog(WebhookWords.toggleFailure(route.name, on), MoreWire.reason(e))
            } finally { busy.remove(route.name) }
        }
    }

    fun askDelete(route: WebhookRoute) {
        dialog = MoreDialog("Delete Webhook?", "This will permanently remove ${route.name}. This cannot be undone.", "Delete", destructive = true) {
            val a = api ?: return@MoreDialog
            busy[route.name] = true
            scope.launch {
                try {
                    a.delete(route.name)
                    if (openName == route.name) openName = null
                    answer = answer?.let { s -> s.copy(subscriptions = s.subscriptions.filter { it.name != route.name }) }
                    load()
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    dialog = MoreDialog("Couldn’t Delete “${route.name}”", MoreWire.reason(e))
                } finally { busy.remove(route.name) }
            }
        }
    }

    /** Create is outward: it confirms first, then the secret sheet shows the answer once. */
    fun askCreate() {
        val f = form ?: return
        if (!f.canCreate || creating) return
        dialog = MoreDialog("Create Webhook?", "This adds “${f.normalizedName}” to your gateway. Other services can send events to it once the receiver is running.", "Create") { create(f) }
    }

    private fun create(f: WebhookForm) {
        val a = api ?: return
        creating = true
        scope.launch {
            try {
                val c = a.create(f)
                form = null
                created = c
                load()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                dialog = MoreDialog("Couldn’t Create Webhook", WebhookWords.createFailure(e))
            } finally { creating = false }
        }
    }

    fun askRestart() {
        if (restartPhase == GatewayRestart.Phase.Running || restartPhase == GatewayRestart.Phase.Stalled) return
        dialog = MoreDialog(GatewayRestart.confirmTitle, GatewayRestart.confirmBody, "Restart", destructive = true) {
            val r = rest ?: return@MoreDialog
            restartJob?.cancel()
            restartJob = scope.launch {
                GatewayRestart.run(r, null) { phase ->
                    restartPhase = phase
                    if (phase is GatewayRestart.Phase.Finished && phase.ok || phase == GatewayRestart.Phase.Untracked) { restartNeeded = false; refresh() }
                }
            }
        }
    }
}

/** Copies text; a secret is marked sensitive so the keyboard's clipboard preview hides it. */
internal fun copyText(context: Context, label: String, text: String, sensitive: Boolean = false) {
    val clip = ClipData.newPlainText(label, text)
    if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(clip)
}

@Composable
private fun WebhooksList(vm: WebhooksVm, online: Boolean, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val a = vm.answer
    MorePage("Webhooks", onBack, actions = {
        if (a != null) GlassCircleButton(Icons.Rounded.Add, "New Webhook") { vm.form = WebhookForm() }
    }) {
        when {
            a == null && vm.failed != null -> FailedState("Couldn’t Load Webhooks", "Webhooks", vm.failed!!) { vm.failed = null; vm.refresh() }
            a == null -> PageState("Loading webhooks…", spinner = true)
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                if (!a.enabled) item { ReceiverOffCard(vm, online) }
                if (vm.restartNeeded || vm.restartPhase != GatewayRestart.Phase.Idle) item {
                    RestartNoticeGroup(WebhookWords.restartSentence, vm.restartPhase, online) { vm.askRestart() }
                }
                vm.note?.let { n -> item { MoreGroup { NoteRow(n) } } }
                if (a.subscriptions.isEmpty()) item {
                    PageState("No Webhooks Yet", "A webhook lets another service start a bot.", Icons.Filled.Webhook, extra = {
                        Spacer(Modifier.height(16.dp)); GlassTextButton("New Webhook", tint = HQColors.tint) { vm.form = WebhookForm() }
                    })
                } else {
                    item { MoreSearchField(vm.query) { vm.query = it } }
                    val shown = a.subscriptions.filter { it.matches(vm.query) }
                    item {
                        MoreGroup(header = "Subscriptions (${a.subscriptions.size})", footer = WebhookWords.footer) {
                            if (shown.isEmpty()) NoteRow("No webhooks match “${vm.query.trim()}”.")
                            shown.forEachIndexed { i, r ->
                                if (i > 0) RowDivider(16)
                                WebhookRow(vm, r, online)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReceiverOffCard(vm: WebhooksVm, online: Boolean) {
    MoreGroup {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Filled.Webhook, HQColors.orange)
                Spacer(Modifier.width(12.dp))
                Text("Webhook Receiver Is Off", style = HQType.headline, color = HQColors.label)
            }
            Spacer(Modifier.height(8.dp))
            Text("Turn it on to let other services send events to your bots.", style = HQType.subheadline, color = HQColors.label2)
        }
        RowDivider(16)
        ActionRow(if (vm.enabling) "Turning On…" else "Turn On Webhooks", enabled = online && !vm.enabling, busy = vm.enabling) { vm.turnOn() }
    }
}

@Composable
private fun WebhookRow(vm: WebhooksVm, r: WebhookRoute, online: Boolean) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().tap { vm.openName = r.name }.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(r.name, style = HQType.body.copy(fontWeight = FontWeight.SemiBold), color = if (r.enabled) HQColors.label else HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(r.summary, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (r.description.isNotEmpty()) Text(r.description, style = HQType.footnote, color = HQColors.label3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        HQSwitch(r.enabled, if (online && vm.busy[r.name] != true) { on -> vm.toggle(r, on) } else null)
        Box {
            Box(Modifier.size(40.dp).tap { menu = true }, Alignment.Center) { Icon(Icons.Filled.MoreHoriz, "More", tint = HQColors.label2) }
            HQMenu(menu, { menu = false }) {
                HQMenuItem("Copy URL", Icons.Filled.ContentCopy, enabled = !(r.url == null)) { menu = false; r.url?.let { copyText(context, "Webhook URL", it) } }
                HQMenuItem("Delete", Icons.Filled.Delete, enabled = !(!online), destructive = true) { menu = false; vm.askDelete(r) }
            }
        }
    }
}

@Composable
private fun WebhookDetailPage(vm: WebhooksVm, r: WebhookRoute?, online: Boolean, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    if (r == null) {
        MorePage("Webhook", onBack) { PageState("Webhook Removed", "This webhook is no longer on your gateway.", Icons.Filled.Webhook) }
        return
    }
    MorePage(r.name, onBack) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            item {
                MoreGroup(footer = "A webhook that is off rejects incoming events.") {
                    SwitchRow("On", r.enabled, enabled = online && vm.busy[r.name] != true) { vm.toggle(r, it) }
                }
            }
            item {
                MoreGroup {
                    if (r.description.isNotEmpty()) { FactRow("Description", r.description); RowDivider(16) }
                    FactRow("Events", if (r.events.isEmpty()) "All Events" else r.events.joinToString(", ")); RowDivider(16)
                    FactRow("Deliver To", WebhookDeliver.label(r.deliver)); RowDivider(16)
                    FactRow("Deliver Payload Only", if (r.deliverOnly) "Yes" else "No")
                    if (r.skills.isNotEmpty()) { RowDivider(16); FactRow("Skills", r.skills.joinToString(", ")) }
                    if (r.prompt.isNotBlank()) { RowDivider(16); FactRow("Prompt", r.prompt.trim()) }
                    RowDivider(16); FactRow("Secret", if (r.secretSet) "Set" else "Not Set")
                    RowDivider(16); FactRow("Created", r.createdAt?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date((it * 1000).toLong())) } ?: "Not Known")
                }
            }
            r.url?.let { url ->
                item {
                    MoreGroup(header = "Webhook URL") {
                        FactRow("URL", url, mono = true)
                        RowDivider(16)
                        ActionRow("Copy") { copyText(context, "Webhook URL", url) }
                    }
                }
            }
            item {
                val busy = vm.busy[r.name] == true
                MoreGroup { ActionRow(if (busy) "Deleting…" else "Delete Webhook", HQColors.red, enabled = online && !busy, busy = busy) { vm.askDelete(r) } }
            }
        }
    }
}

@Composable
private fun WebhookFormPage(vm: WebhooksVm, online: Boolean, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val f = vm.form ?: return
    fun edit(change: (WebhookForm) -> WebhookForm) { vm.form = vm.form?.let(change) }
    val can = f.canCreate && online && !vm.creating
    MorePage("New Webhook", onBack, actions = {
        GlassTextButton(if (vm.creating) "Creating…" else "Create", bold = true, tint = if (can) HQColors.tint else HQColors.label3) { if (can) vm.askCreate() }
    }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            item {
                val showRule = f.name.isNotBlank() && !f.nameIsValid
                MoreGroup(footer = if (showRule) "Use lowercase letters, numbers, hyphens and underscores, starting with a letter or number." else null) {
                    FieldRow("Name", f.name, "e.g. github-push", enabled = !vm.creating, mono = true) { v -> edit { it.copy(name = v) } }
                    RowDivider(16)
                    FieldRow("Description", f.description, "What this webhook does (optional)", enabled = !vm.creating) { v -> edit { it.copy(description = v) } }
                }
            }
            item {
                MoreGroup {
                    FieldRow("Events", f.events, "comma-separated, leave empty for all", enabled = !vm.creating, mono = true) { v -> edit { it.copy(events = v) } }
                    RowDivider(16)
                    FieldRow("Skills", f.skills, "comma-separated skill names (optional)", enabled = !vm.creating, mono = true) { v -> edit { it.copy(skills = v) } }
                }
            }
            item {
                MoreGroup(header = "Deliver To", footer = if (f.canDeliverOnly) "Payload only sends the event as it came, without a bot’s reply." else "Payload only needs somewhere to deliver to other than Log Only.") {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WebhookDeliver.options.forEach { o -> HQChip(WebhookDeliver.label(o), o == f.deliver) { if (!vm.creating) edit { it.copy(deliver = o) } } }
                    }
                    if (WebhookDeliver.isChat(f.deliver)) {
                        RowDivider(16)
                        FieldRow("Chat ID (optional)", f.deliverChatId, "Chat or channel ID", enabled = !vm.creating, mono = true) { v -> edit { it.copy(deliverChatId = v) } }
                    }
                    RowDivider(16)
                    SwitchRow("Deliver Payload Only", f.deliverOnly && f.canDeliverOnly, enabled = f.canDeliverOnly && !vm.creating) { v -> edit { it.copy(deliverOnly = v) } }
                }
            }
            item {
                MoreGroup {
                    FieldRow("Prompt", f.prompt, "Instructions for the agent when this webhook fires (optional)", enabled = !vm.creating, singleLine = false) { v -> edit { it.copy(prompt = v) } }
                }
            }
        }
    }
}

/** "Webhook Created": the URL and the secret, shown once, each with Copy. Only Done closes it. */
@Composable
internal fun WebhookCreatedSheet(c: WebhookCreated, onDone: () -> Unit) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.background).padding(vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Webhook Created", style = HQType.title3, color = HQColors.label, modifier = Modifier.weight(1f))
            GlassTextButton("Done", bold = true, tint = HQColors.tint, onClick = onDone)
        }
        Text("Copy the secret now. It is only shown once.", style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        MoreGroup(header = "Webhook URL") {
            FactRow("URL", c.url.ifEmpty { "—" }, mono = true)
            if (c.url.isNotEmpty()) { RowDivider(16); ActionRow(if (copied == "url") "Copied" else "Copy") { copyText(context, "Webhook URL", c.url); copied = "url" } }
        }
        MoreGroup(header = "Secret") {
            if (c.secret.isEmpty()) NoteRow("Your gateway didn’t send a secret for this webhook.")
            else {
                Text(c.secret, style = HQType.body.copy(fontFamily = FontFamily.Monospace), color = HQColors.label, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                RowDivider(16)
                ActionRow(if (copied == "secret") "Copied" else "Copy Secret") { copyText(context, "Webhook secret", c.secret, sensitive = true); copied = "secret" }
            }
        }
    }
}
