package net.sitekings.hermeshq.ui.more

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.GatewayRestart
import net.sitekings.hermeshq.more.MessagingApi
import net.sitekings.hermeshq.more.MessagingBodies
import net.sitekings.hermeshq.more.MessagingEnvVar
import net.sitekings.hermeshq.more.MessagingPairing
import net.sitekings.hermeshq.more.MessagingPlatform
import net.sitekings.hermeshq.more.MessagingStatus
import net.sitekings.hermeshq.more.MessagingTestResult
import net.sitekings.hermeshq.more.MessagingUpdateResult
import net.sitekings.hermeshq.more.MoreRest
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.PairingPerson
import net.sitekings.hermeshq.more.TelegramSetup
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.HQChip
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSwitch
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap

/**
 * More › Messaging (docs/spec/3x-morepages.md §12; upstream `App/Pages/More/Messaging`): a bot's messaging apps,
 * each with its On switch, keys, Test Connection, the people who may message the bot, and Telegram's guided setup.
 * Typed key values stay in this page's memory only until they are sent in the PUT body.
 */
@Composable
fun MessagingScreen(model: AppModel, onBack: () -> Unit) {
    val http = model.connection?.http
    val api = remember(http) { http?.let(::MessagingApi) }
    val rest = remember(http) { http?.let(MoreRest::of) }
    val scope = rememberCoroutineScope()
    val roster by model.roster.collectAsState()
    val bots = remember(roster) { roster.bots.filter { !it.meta.hidden }.let { b -> b.filter { it.isDefault } + b.filter { !it.isDefault } } }
    var profile by rememberSaveable { mutableStateOf<String?>(null) }
    val bot = profile ?: bots.firstOrNull()?.profile ?: "default"
    val link = model.connection?.link?.collectAsState()?.value
    val online = link is GatewayConnection.Link.Ready
    val vm = remember(api, bot) { MessagingVm(api, rest, bot, scope) }

    LaunchedEffect(vm, vm.gen) { vm.load() }

    val dialog = vm.dialog
    if (dialog != null) MoreConfirm(dialog) { vm.dialog = null }

    val key = vm.editing
    val open = vm.openId?.let { id -> vm.platforms?.firstOrNull { it.id == id } }
    when {
        vm.telegram != null -> TelegramSetupPage(vm.telegram!!, model.ownerName(bot)) { vm.closeTelegram() }
        key != null && open != null -> KeyEntryPage(vm, open, key) { vm.editing = null }
        vm.openId != null -> PlatformPage(vm, open, online) { vm.openId = null }
        else -> MessagingList(vm, bots.map { it.profile to it.name }, bot, model.ownerName(bot), online, { profile = it }, onBack)
    }
}

/** The page's state and calls for one bot. */
internal class MessagingVm(private val api: MessagingApi?, private val rest: MoreRest?, val profile: String, private val scope: CoroutineScope) {
    var platforms by mutableStateOf<List<MessagingPlatform>?>(null)
    var pairing by mutableStateOf(MessagingPairing())
    var failed by mutableStateOf<String?>(null)
    var gen by mutableIntStateOf(0)
    var query by mutableStateOf("")
    var openId by mutableStateOf<String?>(null)
    var editing by mutableStateOf<MessagingEnvVar?>(null)
    var dialog by mutableStateOf<MoreDialog?>(null)
    var telegram by mutableStateOf<TelegramSetup?>(null)
    val busy = mutableStateMapOf<String, Boolean>()
    val tests = mutableStateMapOf<String, MessagingTestResult?>()
    val restartReasons = mutableStateMapOf<String, String>()
    val credentialsHints = mutableStateMapOf<String, String>()
    var restartPhase by mutableStateOf<GatewayRestart.Phase>(GatewayRestart.Phase.Idle)
    private var restartJob: Job? = null

    val restartNeeded: Boolean get() = restartReasons.isNotEmpty()
    val showsRestartNotice: Boolean get() = restartNeeded || restartPhase != GatewayRestart.Phase.Idle

    fun restartText(platformId: String?): String {
        val reason = (platformId?.let { restartReasons[it] } ?: restartReasons.values.firstOrNull())?.trim()
        return if (!reason.isNullOrEmpty()) "Restart your gateway to use this change ($reason)." else GatewayRestart.notice
    }

    suspend fun load() {
        val a = api ?: return
        try {
            platforms = a.platforms(profile); failed = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (platforms == null) failed = MoreWire.reason(e)
            return
        }
        try { pairing = a.pairing(profile) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }

    fun refresh() { gen++ }

    private fun work(key: String, failTitle: String, block: suspend (MessagingApi) -> Unit) {
        val a = api ?: return
        if (busy[key] == true) return
        busy[key] = true
        scope.launch {
            try { block(a) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                dialog = MoreDialog(failTitle, MoreWire.reason(e))
            } finally { busy.remove(key) }
        }
    }

    private fun record(id: String, result: MessagingUpdateResult) {
        when {
            result.needsCredentials -> { restartReasons.remove(id); credentialsHints[id] = result.restartDetail ?: "Add the required credentials below to finish setup." }
            result.appliedLive -> { restartReasons.remove(id); credentialsHints.remove(id) }
            else -> { credentialsHints.remove(id); restartReasons[id] = result.restartDetail ?: "" }
        }
    }

    fun setEnabled(p: MessagingPlatform, on: Boolean) = work("platform:${p.id}", "Couldn’t Turn ${if (on) "On" else "Off"} ${p.name}") { a ->
        platforms = platforms?.map { if (it.id == p.id) it.copy(enabled = on) else it }
        try { record(p.id, a.update(p.id, MessagingBodies.enabled(on), profile)) } catch (e: Exception) {
            platforms = platforms?.map { if (it.id == p.id) it.copy(enabled = p.enabled) else it }; throw e
        }
        load()
    }

    /** Sends one key's value in the PUT body. The caller drops its copy right after. */
    fun saveKey(p: MessagingPlatform, key: MessagingEnvVar, value: String, done: () -> Unit) {
        if (value.isBlank()) { dialog = MoreDialog("Couldn’t Save ${key.label}", "Type a value first."); return }
        work("key:${p.id}:${key.key}", "Couldn’t Save ${key.label}") { a ->
            record(p.id, a.update(p.id, MessagingBodies.env(key.key, value.trim()), profile)); done(); load()
        }
    }

    fun clearKey(p: MessagingPlatform, key: MessagingEnvVar, done: () -> Unit) = work("key:${p.id}:${key.key}", "Couldn’t Remove ${key.label}") { a ->
        record(p.id, a.update(p.id, MessagingBodies.clear(key.key), profile)); done(); load()
    }

    fun test(p: MessagingPlatform) {
        val a = api ?: return
        if (busy["test:${p.id}"] == true) return
        busy["test:${p.id}"] = true; tests[p.id] = null
        scope.launch {
            tests[p.id] = try { a.test(p.id, profile) } catch (e: CancellationException) { throw e } catch (e: Exception) { MessagingTestResult(false, MoreWire.reason(e)) }
            busy.remove("test:${p.id}")
        }
    }

    fun approve(person: PairingPerson) = work("person:${person.id}", "Couldn’t Approve ${person.name}") { a ->
        a.approve(person.platform, person.requestId ?: return@work, profile); load()
    }

    fun askRemove(person: PairingPerson) {
        dialog = MoreDialog("Remove ${person.name}?", "They won’t be able to message this bot until you approve them again.", "Remove", destructive = true) {
            work("person:${person.id}", "Couldn’t Remove ${person.name}") { a -> a.revoke(person.platform, person.userId, profile); load() }
        }
    }

    fun askRestart() {
        if (restartPhase == GatewayRestart.Phase.Running || restartPhase == GatewayRestart.Phase.Stalled) return
        dialog = MoreDialog(GatewayRestart.confirmTitle, GatewayRestart.confirmBody, "Restart", destructive = true) { restart() }
    }

    private fun restart() {
        val r = rest ?: return
        restartJob?.cancel()
        restartJob = scope.launch {
            GatewayRestart.run(r, profile) { phase ->
                restartPhase = phase
                if (phase is GatewayRestart.Phase.Finished && phase.ok || phase == GatewayRestart.Phase.Untracked) { restartReasons.clear(); refresh() }
            }
        }
    }

    fun openTelegram() {
        val a = api ?: return
        val setup = TelegramSetup(scope, TelegramSetup.Calls(
            start = { a.telegramStart(null, profile) },
            status = { a.telegramStatus(it, profile) },
            apply = { id, allowed -> a.telegramApply(id, allowed, profile) },
            cancel = { a.telegramCancel(it, profile) },
        ))
        telegram = setup
        setup.begin()
    }

    fun closeTelegram() {
        val t = telegram ?: return
        val applied = t.phase.value as? TelegramSetup.Phase.Applied
        if (t.phase.value is TelegramSetup.Phase.Applying) return
        t.close()
        telegram = null
        applied?.result?.let { r ->
            if (r.needsRestart && !r.restartStarted) restartReasons["telegram"] = r.restartError ?: ""
            refresh()
        }
    }
}

/** A confirmation or an error: title, words, and the action (none for a plain notice). */
internal data class MoreDialog(val title: String, val body: String, val action: String? = null, val destructive: Boolean = false, val onConfirm: (() -> Unit)? = null)

@Composable
internal fun MoreConfirm(d: MoreDialog, dismiss: () -> Unit) {
    net.sitekings.hermeshq.ui.kit.HQAlertDialog(
        onDismissRequest = dismiss,
        title = { Text(d.title) },
        text = { Text(d.body) },
        confirmButton = {
            net.sitekings.hermeshq.ui.kit.HQAlertButton({ dismiss(); d.onConfirm?.invoke() }) {
                Text(d.action ?: "OK", color = if (d.destructive) HQColors.red else HQColors.tintText, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = if (d.action != null) ({ net.sitekings.hermeshq.ui.kit.HQAlertButton(dismiss) { Text("Cancel") } }) else null,
    )
}

/** "Restart your gateway to use this change." with Restart Gateway, then the restart's progress. */
@Composable
internal fun RestartNoticeGroup(text: String, phase: GatewayRestart.Phase, enabled: Boolean, onRestart: () -> Unit) {
    val words = GatewayRestart.words(phase)
    val busy = phase == GatewayRestart.Phase.Running || phase == GatewayRestart.Phase.Stalled
    val done = words?.ok == true
    MoreGroup {
        if (!done) NoteRow(text, HQColors.orange)
        words?.let {
            if (!done) RowDivider(16)
            NoteRow(it.text, when { it.isError -> HQColors.red; it.ok -> SysColors.green(LocalHQDark.current); else -> HQColors.label2 }, spinner = it.spinner)
        }
        if (!busy && !done) { RowDivider(16); ActionRow("Restart Gateway", enabled = enabled, onClick = onRestart) }
    }
}

/** A labelled text field in a group (secure entry when [secure]). */
@Composable
internal fun FieldRow(label: String?, value: String, placeholder: String, secure: Boolean = false, enabled: Boolean = true, mono: Boolean = false,
                      singleLine: Boolean = true, keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        label?.let { Text(it, style = HQType.footnote, color = HQColors.label2); Spacer(Modifier.height(4.dp)) }
        Box {
            if (value.isEmpty()) Text(placeholder, style = HQType.body, color = HQColors.label3)
            BasicTextField(
                value, onChange, enabled = enabled, singleLine = singleLine, minLines = if (singleLine) 1 else 3,
                textStyle = (if (mono) HQType.body.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace) else HQType.body).copy(color = HQColors.label),
                cursorBrush = SolidColor(HQColors.tint),
                visualTransformation = if (secure) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = if (secure) KeyboardType.Password else keyboard, autoCorrectEnabled = !secure && !mono),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** A row with a title on the left and a switch on the right. */
@Composable
internal fun SwitchRow(title: String, on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = HQType.body, color = if (enabled) HQColors.label else HQColors.label3, modifier = Modifier.weight(1f))
        HQSwitch(on, if (enabled) onChange else null)
    }
}

@Composable
internal fun MoreSearchField(query: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(40.dp).glass(CircleShape).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Search, null, tint = HQColors.label2, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text("Search", style = HQType.body, color = HQColors.label3)
            BasicTextField(query, onChange, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth())
        }
    }
}

private fun platformIcon(id: String): ImageVector = when (id.lowercase()) {
    "telegram" -> Icons.Filled.Send; "discord" -> Icons.Filled.SportsEsports; "slack" -> Icons.Filled.Tag
    "email" -> Icons.Filled.Email; "sms" -> Icons.Filled.Sms; "whatsapp" -> Icons.Filled.Phone
    "signal" -> Icons.Filled.ChatBubble; "matrix" -> Icons.Filled.GridView; "webhook" -> Icons.Filled.CallSplit
    "api_server" -> Icons.Filled.Dns; "homeassistant" -> Icons.Filled.Home; else -> Icons.Filled.Forum
}

@Composable
private fun platformTile(id: String): Color {
    val dark = LocalHQDark.current
    return when (id.lowercase()) {
        "telegram", "signal" -> SysColors.named("teal", dark, HQColors.tint)
        "discord", "matrix" -> SysColors.named("indigo", dark, HQColors.tint)
        "slack" -> SysColors.named("pink", dark, HQColors.tint)
        "whatsapp", "sms" -> SysColors.green(dark)
        "homeassistant", "webhook" -> SysColors.named("orange", dark, HQColors.tint)
        else -> HQColors.tint
    }
}

@Composable
internal fun toneColor(t: MessagingStatus.Tone): Color = when (t) {
    MessagingStatus.Tone.BAD -> HQColors.red
    MessagingStatus.Tone.WARN -> HQColors.orange
    MessagingStatus.Tone.GOOD -> SysColors.green(LocalHQDark.current)
    MessagingStatus.Tone.MUTED -> HQColors.label2
}

@Composable
private fun MessagingList(vm: MessagingVm, bots: List<Pair<String, String>>, bot: String, botName: String, online: Boolean, pick: (String) -> Unit, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    MorePage("Messaging", onBack) {
        if (bots.size > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                bots.forEach { (p, name) -> HQChip(name, p == bot) { if (p != bot) pick(p) } }
            }
        }
        val list = vm.platforms
        when {
            list == null && vm.failed != null -> FailedState("Couldn’t Load Messaging", "Messaging", vm.failed!!) { vm.failed = null; vm.refresh() }
            list == null -> PageState("Loading messaging apps…", spinner = true)
            list.isEmpty() -> PageState("No Messaging Apps", "This gateway has no messaging apps to set up.", Icons.Filled.Forum)
            else -> {
                MoreSearchField(vm.query) { vm.query = it }
                val shown = MessagingPlatform.sorted(list, vm.query)
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                    if (vm.showsRestartNotice) item { RestartNoticeGroup(vm.restartText(null), vm.restartPhase, online) { vm.askRestart() } }
                    item {
                        MoreGroup(header = if (bots.size > 1) "For $botName" else null, footer = if (shown.isEmpty()) "No messaging apps match “${vm.query.trim()}”." else null) {
                            shown.forEachIndexed { i, p ->
                                if (i > 0) RowDivider()
                                PlatformRow(p, vm.pairing.pending(p.id).size) { vm.openId = p.id }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlatformRow(p: MessagingPlatform, waiting: Int, onClick: () -> Unit) {
    val status = p.status
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(platformIcon(p.id), platformTile(p.id), dim = status.tone == MessagingStatus.Tone.MUTED)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(status.text, style = HQType.footnote, color = toneColor(status.tone), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (waiting > 0) net.sitekings.hermeshq.ui.kit.Badge(waiting, Modifier.padding(start = 8.dp))
        Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun PlatformPage(vm: MessagingVm, p: MessagingPlatform?, online: Boolean, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val uri = LocalUriHandler.current
    var advancedOpen by rememberSaveable { mutableStateOf(false) }
    if (p == null) {
        MorePage("Messaging", onBack) { PageState("No Longer Listed", "Your gateway no longer lists this messaging app.", Icons.Filled.Forum) }
        return
    }
    MorePage(p.name, onBack) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            item {
                MoreGroup {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        if (p.description.isNotEmpty()) { Text(p.description, style = HQType.subheadline, color = HQColors.label2); Spacer(Modifier.height(6.dp)) }
                        Text(p.status.text, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = toneColor(p.status.tone), maxLines = 6)
                    }
                }
            }
            if (p.id == "telegram" && !p.configured) item {
                MoreGroup(footer = "Hermes creates the bot and finds your Telegram user ID for you. You confirm it in Telegram.") {
                    ActionRow("Set Up with Telegram", enabled = online) { vm.openTelegram() }
                }
            }
            vm.credentialsHints[p.id]?.let { hint -> item { MoreGroup { NoteRow(hint, HQColors.orange) } } }
            if (vm.showsRestartNotice) item { RestartNoticeGroup(vm.restartText(p.id), vm.restartPhase, online) { vm.askRestart() } }
            item {
                MoreGroup(footer = if (!online) MoreWire.offlineFooter else null) {
                    SwitchRow("On", p.enabled, enabled = online && vm.busy["platform:${p.id}"] != true) { vm.setEnabled(p, it) }
                }
            }
            item {
                MoreGroup(header = "Keys") {
                    when {
                        p.envVars.isEmpty() -> NoteRow("Nothing to paste for this messaging app. Turn it on with the switch above.")
                        p.keys.isEmpty() -> NoteRow("Every key of this messaging app is under Advanced.")
                    }
                    p.keys.forEachIndexed { i, k -> if (i > 0) RowDivider(16); KeyRow(k) { vm.editing = k } }
                }
            }
            if (p.advancedKeys.isNotEmpty()) item {
                MoreGroup {
                    val turn by animateFloatAsState(if (advancedOpen) 90f else 0f, label = "advanced")
                    Row(Modifier.fillMaxWidth().tap { advancedOpen = !advancedOpen }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Advanced", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                        Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(22.dp).rotate(turn))
                    }
                    if (advancedOpen) p.advancedKeys.forEach { k -> RowDivider(16); KeyRow(k) { vm.editing = k } }
                }
            }
            item {
                val running = vm.busy["test:${p.id}"] == true
                MoreGroup {
                    ActionRow(if (running) "Testing…" else "Test Connection", enabled = online && !running, busy = running) { vm.test(p) }
                    vm.tests[p.id]?.let { r ->
                        RowDivider(16)
                        NoteRow(r.message, if (r.ok) SysColors.green(LocalHQDark.current) else HQColors.red)
                    }
                }
            }
            item { People(vm, p, online) }
            p.guide?.let { g -> item { MoreGroup { ActionRow("Setup Guide") { runCatching { uri.openUri(g) } } } } }
        }
    }
}

@Composable
private fun KeyRow(k: MessagingEnvVar, onClick: () -> Unit) {
    val issue = !k.isSet && k.required
    FactRow(k.label, k.valueWords, valueColor = if (issue) HQColors.orange else HQColors.label2, onClick = onClick)
}

@Composable
private fun People(vm: MessagingVm, p: MessagingPlatform, online: Boolean) {
    val waiting = vm.pairing.pending(p.id)
    val approved = vm.pairing.approved(p.id)
    MoreGroup(header = "Who Can Message This Bot") {
        if (waiting.isEmpty() && approved.isEmpty()) NoteRow("No one has asked to message this bot here.")
        var first = true
        waiting.forEach { person ->
            if (!first) RowDivider(16); first = false
            val busy = vm.busy["person:${person.id}"] == true
            PersonRow(person.name, person.age?.let { "Waiting · $it" } ?: "Waiting") {
                SmallButton(if (busy) "Approving…" else "Approve", HQColors.tint, enabled = online && !busy) { vm.approve(person) }
            }
        }
        approved.forEach { person ->
            if (!first) RowDivider(16); first = false
            val busy = vm.busy["person:${person.id}"] == true
            PersonRow(person.name, "Approved") {
                SmallButton("Remove", HQColors.red, enabled = online && !busy) { vm.askRemove(person) }
            }
        }
    }
}

@Composable
private fun PersonRow(name: String, detail: String, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = HQType.footnote, color = HQColors.label2, maxLines = 1)
        }
        trailing()
    }
}

@Composable
internal fun SmallButton(text: String, color: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Text(text, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = if (enabled) color else HQColors.label3,
        modifier = Modifier.glass(CircleShape, 2.dp).tap(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp))
}

/** Typing one key. The value lives in this page's memory only; it is never shown again once saved. */
@Composable
private fun KeyEntryPage(vm: MessagingVm, p: MessagingPlatform, key: MessagingEnvVar, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    var value by remember(key.key) { mutableStateOf("") }
    val busy = vm.busy["key:${p.id}:${key.key}"] == true
    val uri = LocalUriHandler.current
    val close = { value = ""; onBack() }
    MorePage(key.label, close, actions = {
        GlassTextButton(if (busy) "Saving…" else "Save", bold = true, tint = if (value.isBlank() || busy) HQColors.label3 else HQColors.tint) {
            if (!busy) vm.saveKey(p, key, value) { value = ""; onBack() }
        }
    }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            item {
                MoreGroup(footer = key.description.trim().ifEmpty { null }) {
                    FactRow("Now", key.valueWords)
                    RowDivider(16)
                    FieldRow(if (key.isSet) "New Value" else "Value", value, key.key, secure = key.isPassword, enabled = !busy, mono = true) { value = it }
                }
            }
            key.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { link ->
                item { MoreGroup { ActionRow("Where to Find This") { runCatching { uri.openUri(link) } } } }
            }
            if (key.isSet) item {
                MoreGroup {
                    ActionRow("Remove ${key.label}", HQColors.red, enabled = !busy) {
                        vm.dialog = MoreDialog("Remove ${key.label}?", "Removes ${key.key} from ${MoreWire.hostPhrase}. ${p.name} may stop working until you add it again.", "Remove", destructive = true) {
                            vm.clearKey(p, key) { value = ""; onBack() }
                        }
                    }
                }
            }
        }
    }
}

/** Set Up with Telegram: open Telegram, confirm there, then Finish with who may message the bot. */
@Composable
private fun TelegramSetupPage(setup: TelegramSetup, botName: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val phase by setup.phase.collectAsState()
    val notice by setup.notice.collectAsState()
    val uri = LocalUriHandler.current
    var ids by remember { mutableStateOf("") }
    MorePage("Set Up with Telegram", onClose) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            when (val ph = phase) {
                TelegramSetup.Phase.Idle, TelegramSetup.Phase.Starting -> item { PageState("Starting…", spinner = true) }
                is TelegramSetup.Phase.Failed -> item { PageState("Couldn’t Start Telegram Setup", ph.reason, Icons.Filled.Send, retry = { setup.begin() }) }
                TelegramSetup.Phase.Expired -> item {
                    PageState("Link Expired", "This link expired. Start again.", Icons.Filled.Send, extra = {
                        Spacer(Modifier.height(16.dp)); GlassTextButton("Start Again", tint = HQColors.tint) { setup.begin() }
                    })
                }
                is TelegramSetup.Phase.Waiting -> item {
                    var now by remember { mutableStateOf(System.currentTimeMillis() / 1000.0) }
                    LaunchedEffect(ph) { while (true) { delay(1_000); now = System.currentTimeMillis() / 1000.0 } }
                    MoreGroup(footer = "Open Telegram and confirm there. Hermes creates the bot for $botName and finds your Telegram user ID for you.") {
                        ActionRow("Open Telegram", enabled = ph.start.openUrl != null) { ph.start.openUrl?.let { runCatching { uri.openUri(it) } } }
                        RowDivider(16)
                        NoteRow("Waiting for Telegram…", spinner = true)
                        TelegramSetup.remaining(ph.start.expiresAt, now)?.let { RowDivider(16); NoteRow("Expires in $it") }
                    }
                }
                is TelegramSetup.Phase.Ready, is TelegramSetup.Phase.Applying -> item {
                    val (bot, owner) = when (ph) { is TelegramSetup.Phase.Ready -> ph.bot to ph.owner; is TelegramSetup.Phase.Applying -> ph.bot to ph.owner; else -> null to null }
                    val applying = ph is TelegramSetup.Phase.Applying
                    MoreGroup(footer = if (owner != null) "Only you (Telegram user $owner) can message this bot at first. You can approve more people later."
                        else "Telegram didn’t say who you are. Type your numeric Telegram user ID (the bot @userinfobot tells you), so only you can message this bot.") {
                        NoteRow(TelegramSetup.connectedText(bot), SysColors.green(LocalHQDark.current))
                        if (owner == null) { RowDivider(16); FieldRow("Telegram User ID", ids, "e.g. 123456789", enabled = !applying, keyboard = KeyboardType.Number) { ids = it } }
                    }
                    MoreGroup { ActionRow(if (applying) "Saving…" else "Finish", enabled = !applying, busy = applying) { setup.finish(ids) } }
                }
                is TelegramSetup.Phase.Applied -> item {
                    PageState(if (ph.result.botUsername != null) "Telegram Connected" else "Telegram Saved",
                        if (ph.result.restartStarted) "Your gateway is restarting." else ph.result.botUsername?.let { TelegramSetup.connectedText(it) },
                        Icons.Filled.Send, extra = { Spacer(Modifier.height(16.dp)); GlassTextButton("Done", bold = true, tint = HQColors.tint, onClick = onClose) })
                }
            }
            notice?.let { n -> item { MoreGroup { NoteRow(n, HQColors.orange) } } }
        }
    }
}
