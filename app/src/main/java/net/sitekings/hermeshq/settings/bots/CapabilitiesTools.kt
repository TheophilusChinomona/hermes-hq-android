package net.sitekings.hermeshq.settings.bots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.settings.ActionRow
import net.sitekings.hermeshq.settings.ConfirmDialog
import net.sitekings.hermeshq.settings.FailureAlert
import net.sitekings.hermeshq.settings.FailureCard
import net.sitekings.hermeshq.settings.Haptics
import net.sitekings.hermeshq.settings.LoadingRow
import net.sitekings.hermeshq.settings.NavRow
import net.sitekings.hermeshq.settings.RadioRow
import net.sitekings.hermeshq.settings.SectionFooter
import net.sitekings.hermeshq.settings.SettingsApi
import net.sitekings.hermeshq.settings.SettingsGroup
import net.sitekings.hermeshq.settings.SettingsPage
import net.sitekings.hermeshq.settings.SwitchRow
import net.sitekings.hermeshq.settings.TextEditDialog
import net.sitekings.hermeshq.settings.Toolset
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/** Compact counts as the web writes them: 999 → "999", 1 200 → "1.2K", 1 500 000 → "1.5M". */
internal fun compactCount(n: Int): String {
    val v = maxOf(0, n)
    fun short(x: Double, unit: String): String {
        val r = Math.round(x * 10) / 10.0
        return (if (x < 10 && r != Math.floor(r)) String.format(java.util.Locale.US, "%.1f", r) else Math.round(x).toString()) + unit
    }
    return when {
        v < 1000 -> v.toString()
        v < 1_000_000 -> short(v / 1000.0, "K")
        else -> short(v / 1_000_000.0, "M")
    }
}

/** Capabilities › Tools (upstream `ToolsetsSections`): each tool group with its switch and use count; a row opens its setup. */
@Composable
internal fun ToolsBody(api: CapabilitiesApi, bot: String, open: (CapPage) -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Pair<Toolset, List<String>>>?>(null) }
    var tooOld by remember { mutableStateOf(false) }
    var usage by remember { mutableStateOf<Map<String, Int>>(emptyMap()) }
    var issues by remember { mutableStateOf<List<ConfigIssue>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(api, reload) {
        try {
            val read = api.toolsets()
            if (read == null) tooOld = true else list = read
            error = null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = SettingsApi.errorText(e)
        }
        usage = runCatching { api.toolUsage() }.getOrDefault(emptyMap())
        issues = runCatching { api.configIssues() }.getOrDefault(emptyList())
    }
    val rows = list
    Column {
        if (issues.isNotEmpty()) SettingsGroup(header = "Configuration Issues", footer = "Hermes found these in its configuration when it started. Fix them on ${MoreWire.hostPhrase}.") {
            issues.forEach { i ->
                NoteLine((if (i.isError) "Error: " else "Warning: ") + i.message + (i.hint?.let { "\n$it" } ?: ""), if (i.isError) HQColors.red else HQColors.label2)
            }
        }
        when {
            tooOld -> SectionFooter("This gateway’s Hermes is too old to list tools here. Update Hermes on ${MoreWire.hostPhrase}.")
            rows == null && error != null -> FailureCard("Tools failed to load. $error", onRetry = { error = null; reload++ })
            rows == null -> LoadingRow()
            rows.isEmpty() -> SectionFooter("No tools on $bot.")
            else -> {
                SettingsGroup(header = "Tools") {
                    rows.forEach { (t, tools) ->
                        val calls = tools.sumOf { usage[it] ?: 0 } + (usage[t.name] ?: 0)
                        val caption = listOfNotNull(
                            t.description.takeIf { it.isNotBlank() },
                            listOfNotNull(
                                if (!t.configured) "Needs setup" else null,
                                if (tools.isNotEmpty()) "${tools.size} ${if (tools.size == 1) "tool" else "tools"}" else null,
                                if (calls > 0) "×${compactCount(calls)}" else null,
                            ).joinToString(" · ").takeIf { it.isNotEmpty() },
                        ).joinToString("\n")
                        SwitchNavRow(t.label, caption, t.enabled, onOpen = { open(CapPage.Tool(t.name, t.label)) }) { on ->
                            list = rows.map { if (it.first.name == t.name) it.first.copy(enabled = on) to it.second else it }
                            scope.launch {
                                guarded({ list = rows; failure = "Couldn’t Update ${t.label}" to it }) { api.setToolset(t.name, on) }
                            }
                        }
                    }
                }
                SectionFooter("Changes apply to new chats.")
            }
        }
    }
    failure?.let { (t, m) -> FailureAlert(t, m, null) { failure = null } }
}

/**
 * A tool group's setup (upstream `ToolsetSetupSections`): its switch and tools, which provider it runs on, that
 * provider's keys (typed once into a masked field and never shown again), its one-time install, its model, and for the
 * terminal the execution backend.
 */
@Composable
internal fun ToolPage(api: CapabilitiesApi, bot: String, name: String, label: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var toolset by remember { mutableStateOf<Pair<Toolset, List<String>>?>(null) }
    var config by remember { mutableStateOf<ToolsetConfig?>(null) }
    var noSetup by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }
    var models by remember { mutableStateOf<ToolModels?>(null) }
    var backends by remember { mutableStateOf<List<TerminalBackend>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var editKey by remember { mutableStateOf<ToolEnvVar?>(null) }
    var removeKey by remember { mutableStateOf<ToolEnvVar?>(null) }
    var anyway by remember { mutableStateOf<TerminalBackend?>(null) }
    var install by remember { mutableStateOf<CapAction?>(null) }
    var installing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val terminal = name == "terminal"

    LaunchedEffect(api, name, reload) {
        try {
            toolset = api.toolsets()?.firstOrNull { it.first.name == name }
            val c = api.toolsetConfig(name)
            if (c == null) noSetup = true else config = c
            val active = c?.providers?.firstOrNull { it.isActive }
            if (viewing == null) viewing = active?.name ?: c?.providers?.firstOrNull()?.name
            models = active?.let { runCatching { api.toolModels(name, it.name) }.getOrNull() }
            if (terminal) backends = runCatching { api.terminalBackends() }.getOrNull()
            error = null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = SettingsApi.errorText(e)
        }
    }

    fun write(title: String, work: suspend () -> Unit) {
        busy = true
        scope.launch {
            guarded({ failure = title to it }) { work(); Haptics.success(context); reload++ }
            busy = false
        }
    }

    SettingsPage(label, onBack) {
        val c = config
        when {
            error != null && toolset == null && c == null -> item { FailureCard("Couldn’t load this tool’s setup. $error", onRetry = { error = null; reload++ }) }
            toolset == null && c == null && !noSetup -> item { LoadingRow() }
            else -> {
                toolset?.let { (t, tools) ->
                    item {
                        SettingsGroup(footer = t.description.takeIf { it.isNotBlank() }) {
                            SwitchRow("On for $bot", t.enabled, enabled = !busy) { on ->
                                toolset = t.copy(enabled = on) to tools
                                scope.launch { guarded({ toolset = t to tools; failure = "Couldn’t Update $label" to it }) { api.setToolset(name, on) } }
                            }
                        }
                    }
                    if (tools.isNotEmpty()) item {
                        SettingsGroup(header = "Tools · ${tools.size}") { tools.forEach { NoteLine(it, HQColors.label) } }
                    }
                }
                notice?.let { n -> item { SettingsGroup { NoteLine(n, HQColors.tint) } } }
                if (c != null) {
                    if (c.providers.isEmpty()) item { SectionFooter("This toolset has no provider options — enable it and it works with your current setup.") }
                    else item {
                        val search = if (c.hasCategory && (c.searchBackend != null || c.extractBackend != null))
                            "Search: ${c.searchBackend ?: "not set"} · Extract: ${c.extractBackend ?: "not set"}" else null
                        SettingsGroup(header = "Runs On", footer = search) {
                            c.providers.forEach { p ->
                                val line = listOfNotNull(p.badge.takeIf { it.isNotBlank() }, p.tag.takeIf { it.isNotBlank() }, p.statusWord).joinToString(" · ")
                                RadioRow(p.name + if (p.isActive) " · In Use" else "", selected = viewing == p.name, help = line.ifEmpty { null }) {
                                    viewing = p.name
                                }
                            }
                        }
                    }
                    val p = c.providers.firstOrNull { it.name == viewing }
                    if (p != null) {
                        if (!p.isActive) item {
                            SettingsGroup {
                                val kinds = p.capabilities.ifEmpty { listOf<String?>(null) }
                                kinds.forEach { kind ->
                                    ActionRow("Use ${p.name}" + (kind?.let { " for ${it.replaceFirstChar(Char::uppercase)}" } ?: ""), enabled = !busy) {
                                        write("Couldn’t Select ${p.name}") {
                                            if (api.selectProvider(name, p.name, kind)) notice = "Sign in with your Nous account. ${p.name} is saved but will only work once you sign in with your Nous account."
                                        }
                                    }
                                }
                            }
                        }
                        item {
                            SettingsGroup(header = if (p.envVars.isEmpty()) "Keys" else "Keys for ${p.name}", footer = "A key is saved on ${MoreWire.hostPhrase} and never shown again here.") {
                                if (p.envVars.isEmpty()) NoteLine("No API key required.")
                                p.envVars.forEach { v ->
                                    NavRow(v.prompt, value = if (v.isSet) "Set" else "Not Set", help = v.key, enabled = !busy) { editKey = v }
                                    if (v.url != null) ActionRow("Get a Key") { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(v.url))) } }
                                    if (v.isSet) ActionRow("Remove ${v.key}", destructive = true, enabled = !busy) { removeKey = v }
                                }
                            }
                        }
                        p.postSetup?.let { key ->
                            item {
                                val st = install
                                val words = when {
                                    installing -> "Installing…"
                                    st != null && st.ok -> "Setup complete. $key installed."
                                    st != null -> "Setup finished with errors. Setting up $key did not finish. Run it again, or check ${MoreWire.hostPhrase}."
                                    else -> "This backend needs a one-time install ($key). It runs on ${MoreWire.hostPhrase} and may take a few minutes."
                                }
                                SettingsGroup(header = "One-Time Install", footer = words) {
                                    ActionRow(if (installing) "Installing…" else if (st?.ok == true) "Run Again" else "Install", enabled = !installing && !busy) {
                                        installing = true
                                        scope.launch {
                                            guarded({ failure = "Couldn’t Install $key" to it }) { install = api.postSetup(name, key) { install = it } }
                                            installing = false
                                            if (install?.ok == true) { Haptics.success(context); reload++ }
                                        }
                                    }
                                    install?.lines?.takeLast(8)?.takeIf { it.isNotEmpty() }?.let { lines ->
                                        Text(lines.joinToString("\n") { McpEntryMask.text(it) }, style = HQType.caption1.copy(fontFamily = FontFamily.Monospace),
                                            color = HQColors.label2, modifier = Modifier.padding(14.dp))
                                    }
                                }
                            }
                        }
                        val m = models
                        if (m != null && p.isActive) item {
                            SettingsGroup(header = "Model · ${m.models.size} ${if (m.models.size == 1) "model" else "models"}", footer = "For $bot’s new chats.") {
                                m.models.forEach { mo ->
                                    RadioRow(mo.display, selected = (m.current ?: m.fallback) == mo.id, help = mo.caption.ifEmpty { null }, enabled = !busy) {
                                        write("Couldn’t Select ${mo.display}") { api.setToolModel(name, mo.id, p.name) }
                                    }
                                }
                            }
                        }
                    }
                } else if (noSetup) item { SectionFooter("Update Hermes on ${MoreWire.hostPhrase} to change these here.") }
                if (terminal) item {
                    val b = backends
                    SettingsGroup(header = "Execution Backend", footer = b?.firstOrNull { it.active && !it.isReady }?.let {
                        "This backend is currently selected without full setup — commands will fail until setup is complete."
                    }) {
                        when {
                            b == null -> NoteLine("Couldn’t load terminal backends.")
                            else -> b.forEach { be ->
                                RadioRow(be.label, selected = be.active, help = listOf(be.statusWord, be.description, be.detail).filter { it.isNotBlank() }.joinToString(" · "), enabled = !busy) {
                                    if (be.active) return@RadioRow
                                    if (!be.isReady) anyway = be else write("Couldn’t Select ${be.label}") { api.setTerminalBackend(be.name) }
                                }
                            }
                        }
                    }
                }
                item { SectionFooter("Changes apply to $bot’s new chats.") }
            }
        }
    }
    editKey?.let { v ->
        TextEditDialog(v.prompt, "", help = v.key, placeholder = v.placeholder, secret = true, validate = { if (it.isBlank()) "Enter a value." else null },
            onSave = { value -> editKey = null; write("Couldn’t Save the Key") { api.setEnv(v.key, value.trim()) } }, onDismiss = { editKey = null })
    }
    removeKey?.let { v ->
        ConfirmDialog("Remove ${v.key}?", "$label stops working until a key is set again.", "Remove", destructive = true,
            onConfirm = { removeKey = null; write("Couldn’t Remove ${v.key}") { api.deleteEnv(v.key) } }, onDismiss = { removeKey = null })
    }
    anyway?.let { be ->
        ConfirmDialog("Select ${be.label} Anyway?", be.detail.ifBlank { "It isn’t set up yet: commands will fail until setup is complete." }, "Select",
            onConfirm = { anyway = null; write("Couldn’t Select ${be.label}") { api.setTerminalBackend(be.name) } }, onDismiss = { anyway = null })
    }
    failure?.let { (t, m) -> FailureAlert(t, m, null) { failure = null } }
}
