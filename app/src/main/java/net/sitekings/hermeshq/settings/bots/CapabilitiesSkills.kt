package net.sitekings.hermeshq.settings.bots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.settings.ActionRow
import net.sitekings.hermeshq.settings.FailureAlert
import net.sitekings.hermeshq.settings.FailureCard
import net.sitekings.hermeshq.settings.FieldRow
import net.sitekings.hermeshq.settings.Haptics
import net.sitekings.hermeshq.settings.LoadingRow
import net.sitekings.hermeshq.settings.SectionFooter
import net.sitekings.hermeshq.settings.SettingsApi
import net.sitekings.hermeshq.settings.SettingsCard
import net.sitekings.hermeshq.settings.SettingsGroup
import net.sitekings.hermeshq.settings.SettingsPage
import net.sitekings.hermeshq.settings.SwitchRow
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/**
 * Capabilities › Skills (upstream `CapabilitiesViewController` skills list, `HubSkillsSection`, skill updates): installed
 * skills with their switches (a row opens the skill's page), hub updates with Update All, the official catalog's Get,
 * and the Skills Hub search.
 */
@Composable
internal fun SkillsBody(api: CapabilitiesApi, open: (CapPage) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf<List<SkillRow>?>(null) }
    var offered by remember { mutableStateOf<List<OfficialSkill>>(emptyList()) }
    var updates by remember { mutableStateOf<List<SkillHubUpdate>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var hub by remember { mutableStateOf<HubSearch?>(null) }
    var hubUnsupported by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }

    LaunchedEffect(api, reload) {
        try {
            installed = api.skills(); offered = api.official(); error = null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = SettingsApi.errorText(e)
        }
        updates = runCatching { api.skillUpdates() }.getOrDefault(emptyList())
    }

    fun install(id: String, title: String) {
        busy = id
        scope.launch {
            val why = try { api.runHub(true, id) } catch (e: Exception) {
                if (e is CancellationException) throw e
                SettingsApi.errorText(e)
            }
            busy = null
            if (why == null) { Haptics.success(context); reload++; hub = hub?.let { it.copy(installed = it.installed + id) } }
            else { Haptics.error(context); failure = "Couldn’t Get $title" to why }
        }
    }

    val list = installed
    Column {
        when {
            list == null && error != null -> FailureCard("Skills failed to load. $error", onRetry = { error = null; reload++ })
            list == null -> LoadingRow()
            else -> {
                if (updates.isNotEmpty()) SettingsGroup(header = "Updates", footer = "Hub skills with a newer version upstream.") {
                    updates.forEach { u -> net.sitekings.hermeshq.settings.InfoRow(u.name, u.source.ifEmpty { "Update available" }) }
                    ActionRow(if (busy == "update-all") "Updating…" else "Update All", enabled = busy == null) {
                        busy = "update-all"
                        scope.launch {
                            val why = try { api.updateSkills() } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                SettingsApi.errorText(e)
                            }
                            busy = null
                            if (why == null) { Haptics.success(context); reload++ } else failure = "Couldn’t Update Skills" to why
                        }
                    }
                }
                SettingsGroup(header = "Installed") {
                    if (list.isEmpty()) NoteLine("No skills yet.")
                    list.sortedWith(compareByDescending<SkillRow> { it.usage }.thenBy { it.name }).forEach { s ->
                        val caption = listOfNotNull(s.category, if (s.usage > 0) "used ${s.usage}×" else null, if (s.locked) "Locked" else null).joinToString(" · ")
                        SwitchNavRow(
                            s.name, listOf(s.description, caption).filter { it.isNotBlank() }.joinToString("\n"), s.enabled, enabled = busy == null,
                            onOpen = { open(CapPage.Skill(s.name)) },
                        ) { on ->
                            installed = list.map { if (it.name == s.name) it.copy(enabled = on) else it }
                            scope.launch {
                                try { api.toggle(s.name, on) } catch (e: Exception) {
                                    if (e is CancellationException) throw e
                                    installed = list
                                    failure = "Couldn’t Change ${s.name}" to SettingsApi.errorText(e)
                                }
                            }
                        }
                    }
                }
                val available = offered.filter { !it.installed && list.none { s -> s.name == it.name } }
                if (available.isNotEmpty()) SettingsGroup(header = "Available from Hermes") {
                    available.forEach { o -> OfferRow(o.name, o.description, null, busy == o.identifier, busy == null) { install(o.identifier, o.name) } }
                }
                if (!hubUnsupported) SettingsGroup(header = "Skills Hub", footer = "Searches every hub source this bot’s Hermes knows. Read a skill before you trust its author.") {
                    FieldRow(query, { query = it }, "Search the Skills Hub")
                    ActionRow(if (searching) "Searching…" else "Search", enabled = !searching && query.trim().length >= 2) {
                        searching = true
                        scope.launch {
                            try {
                                val found = api.searchHub(query.trim())
                                if (found == null) hubUnsupported = true else hub = found
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                failure = "Couldn’t Search" to SettingsApi.errorText(e)
                            }
                            searching = false
                        }
                    }
                    hub?.let { h ->
                        if (h.results.isEmpty()) NoteLine("No skills match “${query.trim()}”.")
                        h.results.forEach { r ->
                            val have = r.identifier in h.installed || list.any { it.name == r.name }
                            OfferRow(r.name, r.description, r.trustWord, busy == r.identifier, busy == null && !have, if (have) "Installed" else "Get") {
                                install(r.identifier, r.name)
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

@Composable
private fun OfferRow(title: String, description: String, badge: String?, working: Boolean, enabled: Boolean, label: String = "Get", onGet: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(listOfNotNull(title, badge).joinToString(" · "), style = HQType.body, color = HQColors.label)
            if (description.isNotBlank()) Text(description, style = HQType.footnote, color = HQColors.label2, maxLines = 3)
        }
        Spacer(Modifier.width(10.dp))
        PillButton(if (working) "Getting…" else label, enabled = enabled, onClick = onGet)
    }
}

/** A skill's page (upstream `SkillPageController`): its SKILL.md, the Lock switch (Hermes 0.23.4+) and Uninstall for hub skills. */
@Composable
internal fun SkillPage(api: CapabilitiesApi, name: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var row by remember { mutableStateOf<SkillRow?>(null) }
    var content by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(api, name, reload) {
        try {
            row = api.skills().firstOrNull { it.name == name }
            content = api.skillContent(name); error = null
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = SettingsApi.errorText(e)
        }
    }
    SettingsPage(name, onBack) {
        val r = row
        if (error != null && content == null) item { FailureCard("Couldn’t load this skill. $error", onRetry = { error = null; reload++ }) }
        else if (content == null) item { LoadingRow() }
        else {
            item {
                SettingsGroup(footer = if (r?.supportsLock == true) "Locking prevents the agent from editing this skill. You can still edit it yourself." else null) {
                    r?.category?.let { net.sitekings.hermeshq.settings.InfoRow("Category", it) }
                    if (r != null && r.usage > 0) net.sitekings.hermeshq.settings.InfoRow("Used", "${r.usage}×")
                    if (r != null) SwitchRow("On", r.enabled, enabled = !busy) { on ->
                        row = r.copy(enabled = on)
                        scope.launch { guarded({ row = r; failure = "Couldn’t Change $name" to it }) { api.toggle(name, on) } }
                    }
                    if (r?.supportsLock == true) SwitchRow("Locked", r.locked, enabled = !busy) { on ->
                        row = r.copy(locked = on)
                        scope.launch { guarded({ row = r; failure = "Couldn’t Change $name" to it }) { api.setSkillLocked(name, on) } }
                    }
                }
            }
            item {
                net.sitekings.hermeshq.settings.SectionHeader("SKILL.md")
                SettingsCard {
                    Text(content.orEmpty().ifBlank { "This skill has no SKILL.md." }, style = HQType.footnote.copy(fontFamily = FontFamily.Monospace),
                        color = HQColors.label, modifier = Modifier.padding(14.dp))
                }
            }
            if (r?.provenance == "hub") item {
                SettingsGroup {
                    ActionRow(if (busy) "Uninstalling…" else "Uninstall", destructive = true, enabled = !busy) { confirm = true }
                }
            }
        }
    }
    if (confirm) net.sitekings.hermeshq.settings.ConfirmDialog("Uninstall $name?", "The skill is removed from this bot. You can get it again from the hub.", "Uninstall", destructive = true, onConfirm = {
        confirm = false; busy = true
        scope.launch {
            val why = try { api.runHub(false, name) } catch (e: Exception) {
                if (e is CancellationException) throw e
                SettingsApi.errorText(e)
            }
            busy = false
            if (why == null) { Haptics.success(context); onBack() } else failure = "Couldn’t Uninstall $name" to why
        }
    }, onDismiss = { confirm = false })
    failure?.let { (t, m) -> FailureAlert(t, m, null) { failure = null } }
}
