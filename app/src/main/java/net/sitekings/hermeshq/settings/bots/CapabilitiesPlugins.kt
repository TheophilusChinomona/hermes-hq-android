package net.sitekings.hermeshq.settings.bots

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.settings.ActionRow
import net.sitekings.hermeshq.settings.ChoiceDialog
import net.sitekings.hermeshq.settings.ConfirmDialog
import net.sitekings.hermeshq.settings.FailureAlert
import net.sitekings.hermeshq.settings.FailureCard
import net.sitekings.hermeshq.settings.FieldRow
import net.sitekings.hermeshq.settings.Haptics
import net.sitekings.hermeshq.settings.InfoRow
import net.sitekings.hermeshq.settings.LoadingRow
import net.sitekings.hermeshq.settings.NavRow
import net.sitekings.hermeshq.settings.SectionFooter
import net.sitekings.hermeshq.settings.SettingsApi
import net.sitekings.hermeshq.settings.SettingsGroup
import net.sitekings.hermeshq.settings.SettingsPage
import net.sitekings.hermeshq.settings.SheetPage
import net.sitekings.hermeshq.settings.SwitchRow
import net.sitekings.hermeshq.settings.TextEditDialog
import net.sitekings.hermeshq.ui.kit.HQColors

/** What a plugin call's answer says beyond "done": a restart owed, keys it still needs, its warnings. */
internal fun pluginNotice(r: PluginResult): String? = listOfNotNull(
    if (r.needsRestart) "Restart your gateway to finish." else null,
    r.missingEnv.takeIf { it.isNotEmpty() }?.let { "It needs ${it.joinToString(", ")}. Set ${if (it.size == 1) "it" else "them"} in its settings or in API Keys." },
    r.warnings.takeIf { it.isNotEmpty() }?.joinToString("\n"),
).joinToString("\n").ifEmpty { null }

/** Capabilities › Plugins (upstream `PluginsSections`): installed plugins with their switches, Find Plugins and Install from Git. */
@Composable
internal fun PluginsBody(api: CapabilitiesApi, bot: String, open: (CapPage) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<PluginInfo>?>(null) }
    var tooOld by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(api, reload) {
        try { list = api.plugins(); error = null } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (isUnknownMethod(e)) tooOld = true else error = SettingsApi.errorText(e)
        }
    }
    val rows = list
    Column {
        SettingsGroup(footer = "Install only from sources you trust. A plugin is code that runs on ${MoreWire.hostPhrase}.") {
            NavRow("Find Plugins", help = "Hermes’ reviewed plugin catalog") { open(CapPage.FindPlugins) }
            NavRow("Install from Git", help = "A repository address or owner/repo") { open(CapPage.InstallPlugin) }
        }
        notice?.let { SettingsGroup { NoteLine(it, HQColors.tint) } }
        when {
            tooOld -> SectionFooter("This gateway’s Hermes is too old to manage plugins here. Update Hermes on ${MoreWire.hostPhrase}.")
            rows == null && error != null -> FailureCard("Plugins failed to load. $error", onRetry = { error = null; reload++ })
            rows == null -> LoadingRow()
            rows.isEmpty() -> SectionFooter("No plugins on $bot yet.")
            else -> SettingsGroup(header = "Plugins for $bot", footer = "Plugin changes take effect after your gateway restarts.") {
                rows.sortedBy { it.title.lowercase() }.forEach { p ->
                    val words = listOfNotNull(
                        p.description.takeIf { it.isNotBlank() },
                        listOfNotNull(p.version.takeIf { it.isNotBlank() }?.let { "Version $it" }, p.sourceWords).joinToString(" · ").ifEmpty { null },
                        p.servers.mapNotNull { s -> s.words?.let { "${s.name}: $it" } }.joinToString("\n").ifEmpty { null },
                    ).joinToString("\n")
                    SwitchNavRow(p.title, words, p.enabled, enabled = p.key != null, badge = if (p.updateAvailable) "Update" else null,
                        onOpen = { open(CapPage.Plugin(p.name)) },
                        onToggle = p.key?.let { key -> { on: Boolean ->
                            list = rows.map { if (it.name == p.name) it.copy(enabled = on) else it }
                            scope.launch {
                                guarded({ list = rows; failure = "Couldn’t Change ${p.title}" to it }) {
                                    val r = api.plugin(PluginAction.Toggle(key, on))
                                    if (!r.ok) throw IllegalStateException(r.error ?: "Your gateway didn’t change it.")
                                    Haptics.success(context); notice = pluginNotice(r)
                                }
                            }
                        } })
                }
            }
        }
    }
    failure?.let { (t, m) -> FailureAlert(t, m, null) { failure = null } }
}

/** A plugin's page (upstream plugin page): its state, Update, its settings (secrets typed once, never shown) and Uninstall. */
@Composable
internal fun PluginPage(api: CapabilitiesApi, bot: String, name: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var plugin by remember { mutableStateOf<PluginInfo?>(null) }
    var gone by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<PluginField?>(null) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var forceFindings by remember { mutableStateOf<PluginResult?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(api, name, reload) {
        try {
            val p = api.plugins().firstOrNull { it.name == name }
            plugin = p; gone = p == null; error = null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = SettingsApi.errorText(e)
        }
    }

    fun act(label: String, title: String, action: PluginAction, after: (PluginResult) -> Unit = {}) {
        busy = label
        scope.launch {
            guarded({ failure = title to it }) {
                val r = api.plugin(action)
                when {
                    r.scanBlocked && r.scanVerdict == "caution" -> forceFindings = r
                    r.scanBlocked -> failure = title to "Hermes’ security scan stopped it (${r.scanVerdict ?: "dangerous"}). Nothing changed." +
                        r.scanFindings.takeIf { it.isNotEmpty() }?.joinToString("\n", prefix = "\n").orEmpty()
                    !r.ok -> failure = title to (r.error ?: "Your gateway didn’t do it.")
                    else -> { Haptics.success(context); notice = if (r.unchanged) "Already up to date." else pluginNotice(r); after(r); reload++ }
                }
            }
            busy = null
        }
    }

    val p = plugin
    SettingsPage(p?.title ?: name, onBack) {
        when {
            gone -> item { SectionFooter("This plugin isn’t on $bot any more.") }
            p == null && error != null -> item { FailureCard("Couldn’t load this plugin. $error", onRetry = { error = null; reload++ }) }
            p == null -> item { LoadingRow() }
            else -> {
                item {
                    SettingsGroup(footer = listOfNotNull(p.description.takeIf { it.isNotBlank() }, if (p.hasDesktopHalf) "Part of this plugin shows only in Hermes on a computer." else null).joinToString("\n\n").ifEmpty { null }) {
                        val key = p.key
                        if (key != null) SwitchRow("On for $bot", p.enabled, enabled = busy == null) { on ->
                            plugin = p.copy(enabled = on)
                            act("toggle", "Couldn’t Change ${p.title}", PluginAction.Toggle(key, on))
                        } else InfoRow("State", if (p.enabled) "On" else "Off")
                        if (p.version.isNotBlank()) InfoRow("Version", p.version)
                        p.sourceWords?.let { InfoRow("Source", it) }
                        p.servers.forEach { s -> InfoRow(s.name, s.words ?: "Connected") }
                    }
                }
                notice?.let { n -> item { SettingsGroup { NoteLine(n, HQColors.tint) } } }
                if (p.updateAvailable) item {
                    SettingsGroup(header = "Update Available", footer = p.newVersion?.let { "Moves to $it." }) {
                        ActionRow(if (busy == "update") "Updating…" else "Update", enabled = busy == null) {
                            act("update", "Couldn’t Update ${p.title}", PluginAction.Update(p.name))
                        }
                    }
                }
                val key = p.key
                if (p.schema.isNotEmpty() && key != null) item {
                    SettingsGroup(header = "Settings", footer = "Secrets are sent to ${MoreWire.hostPhrase} once and never shown here.") {
                        p.schema.forEach { f ->
                            if (f.type == "boolean") SwitchRow(f.label, (f.value ?: f.fallback)?.let { (it as? JsonPrimitive)?.content == "true" } == true, help = f.description.ifBlank { null }, enabled = busy == null) { on ->
                                act("settings", "Couldn’t Save ${p.title} Settings", PluginAction.Settings(key, mapOf(f.key to JsonPrimitive(on))))
                            } else NavRow(f.label + if (f.required) " *" else "", value = f.shown.ifEmpty { "Not Set" }, help = f.description.ifBlank { null }, enabled = busy == null && f.type in setOf("string", "number", "enum", "secret")) {
                                editing = f
                            }
                        }
                    }
                }
                if (p.canUninstall) item {
                    SettingsGroup {
                        ActionRow(if (busy == "remove") "Uninstalling…" else "Uninstall", destructive = true, enabled = busy == null) { confirm = "remove" }
                    }
                }
            }
        }
    }
    editing?.let { f ->
        val k = plugin?.key
        if (f.type == "enum" && f.choices.isNotEmpty()) {
            ChoiceDialog(f.label, f.choices.map { it to it }, f.shown, onPick = { v ->
                editing = null
                if (k != null) act("settings", "Couldn’t Save ${plugin?.title} Settings", PluginAction.Settings(k, mapOf(f.key to JsonPrimitive(v))))
            }, onDismiss = { editing = null })
        } else {
            TextEditDialog(f.label, if (f.isSecret) "" else f.shown, help = f.description.ifBlank { null }, secret = f.isSecret, numeric = f.type == "number",
                validate = { v -> if (f.type == "number" && v.isNotBlank() && v.trim().toDoubleOrNull() == null) "Enter a number." else null },
                onSave = { v ->
                    editing = null
                    val value: JsonElement = if (f.type == "number") v.trim().toDoubleOrNull()?.let { d -> if (d % 1.0 == 0.0) JsonPrimitive(d.toLong()) else JsonPrimitive(d) } ?: JsonPrimitive(v) else JsonPrimitive(v)
                    if (k != null) act("settings", "Couldn’t Save ${plugin?.title} Settings", PluginAction.Settings(k, mapOf(f.key to value)))
                }, onDismiss = { editing = null })
        }
    }
    if (confirm == "remove") ConfirmDialog("Uninstall ${plugin?.title ?: name}?", "It’s removed from $bot. Its settings may be lost.", "Uninstall", destructive = true, onConfirm = {
        confirm = null
        act("remove", "Couldn’t Uninstall ${plugin?.title ?: name}", PluginAction.Remove(name)) { onBack() }
    }, onDismiss = { confirm = null })
    forceFindings?.let { r ->
        ConfirmDialog("Update Anyway?", "Hermes’ security scan asks for caution:\n" + r.scanFindings.joinToString("\n").ifEmpty { "It found patterns to review." }, "Update Anyway",
            destructive = true, onConfirm = { forceFindings = null; act("update", "Couldn’t Update ${plugin?.title ?: name}", PluginAction.Update(name, force = true)) },
            onDismiss = { forceFindings = null })
    }
    failure?.let { (t, m) -> FailureAlert(t, m, null) { failure = null } }
}

/**
 * Install from Git (upstream Install Plugin sheet): a repository (owner/repo works), an optional pinned commit, and On
 * after Install. Hermes v1.0.2 inspects it first: what it may do is shown before it is installed, and the install
 * names the commit and capabilities agreed to.
 */
@Composable
internal fun InstallPluginPage(api: CapabilitiesApi, bot: String, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var repo by remember { mutableStateOf("") }
    var ref by remember { mutableStateOf("") }
    var enable by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<PluginResult?>(null) }
    var cautious by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    var done by remember { mutableStateOf<String?>(null) }
    val valid = PluginSource.valid(repo) && PluginSource.validRef(ref)

    fun install(force: Boolean, inspected: PluginResult?) {
        busy = true
        scope.launch {
            try {
                val r = api.plugin(PluginAction.Install(repo.trim(), force, enable, ref.trim().ifEmpty { null }, inspected?.sha, inspected?.consent))
                if (!r.ok) failure = "Couldn’t Install Plugin" to (r.error ?: "Your gateway didn’t install it.")
                else { Haptics.success(context); done = listOfNotNull("${r.name ?: "The plugin"} is installed on $bot.", pluginNotice(r)).joinToString("\n") }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!force && isCautionScanBlock(e)) cautious = (e as? net.sitekings.hermeshq.net.RpcException)?.message?.let(McpEntryMask::text)
                else failure = "Couldn’t Install Plugin" to SettingsApi.errorText(e)
            }
            busy = false
        }
    }

    SheetPage("Install from Git", if (done != null) "Done" else "Cancel", onDone, if (done != null) null else if (busy) "Checking…" else "Install", valid && !busy, onTrailing = {
        busy = true
        scope.launch {
            val inspected = try { api.inspectPlugin(repo.trim(), ref.trim().ifEmpty { null }) } catch (e: Exception) {
                if (e is CancellationException) throw e
                failure = "Couldn’t Check Plugin" to SettingsApi.errorText(e); busy = false; return@launch
            }
            busy = false
            if (inspected != null && (inspected.capabilities.isNotEmpty() || inspected.sha != null)) review = inspected else install(false, null)
        }
    }) {
        done?.let { d -> item { SettingsGroup { NoteLine(d, HQColors.tint) } }; return@SheetPage }
        item {
            SettingsGroup(header = "Repository", footer = when {
                repo.isNotBlank() && !PluginSource.valid(repo) -> "That doesn’t look like a repository address."
                PluginSource.insecure(repo) -> "This URL uses an insecure or local scheme. Prefer https:// or git@ for production installs."
                else -> "owner/repo and owner/repo/folder work too."
            }) { FieldRow(repo, { repo = it }, "https://github.com/example/plugin") }
        }
        item {
            SettingsGroup(header = "Options", footer = if (ref.isNotBlank() && !PluginSource.validRef(ref)) "Must be a full 40-character commit SHA (branches and tags are not accepted)."
            else "Pin to Commit (Optional): everyone installing this SHA gets the same code; the plugin then refuses updates until re-pinned. Leave empty for the latest commit.") {
                FieldRow(ref, { ref = it }, "Latest", label = "Pin to Commit")
                SwitchRow("Turn On After Install", enable) { enable = it }
            }
        }
        item { SectionFooter("Installs for $bot. Plugin changes take effect after your gateway restarts.") }
    }
    review?.let { r ->
        ConfirmDialog("Install This Plugin?", listOfNotNull(
            r.sha?.let { "Commit ${it.take(12)}" },
            r.capabilities.takeIf { it.isNotEmpty() }?.joinToString("\n", prefix = "It asks to:\n"),
            "A plugin is code that runs on ${MoreWire.hostPhrase}.",
        ).joinToString("\n\n"), "Install", onConfirm = { review = null; install(false, r) }, onDismiss = { review = null })
    }
    cautious?.let { why ->
        ConfirmDialog("Install Anyway?", "Hermes’ security scan asks for caution. $why", "Install Anyway", destructive = true,
            onConfirm = { cautious = null; install(true, null) }, onDismiss = { cautious = null })
    }
    failure?.let { (t, m) -> FailureAlert(t, m, null) { failure = null } }
}
