package net.sitekings.hermeshq.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.LocalChatColors

/**
 * One bot's settings: its name and description (Edit Bot), its default model, its system prompt (SOUL.md), how it
 * asks for approval, its personality and reasoning, and which tool groups it can use. Back closes the page, or the
 * sub-page open inside it.
 */
@Composable
fun BotSettingsScreen(model: AppModel, profile: String, onClose: () -> Unit) {
    val conn = model.connection
    if (conn == null) {
        SettingsPage("Bot Settings", onClose) { item { SectionFooter("Not connected to your gateway.") } }
        return
    }
    BotSettingsContent(model, conn, profile, onClose)
}

private enum class BotPage { MODEL, SOUL }

@Composable
private fun BotSettingsContent(model: AppModel, conn: GatewayConnection, profile: String, onClose: () -> Unit) {
    val roster by model.roster.collectAsState()
    val bot = roster.bots.firstOrNull { it.profile == profile }
    val scope = rememberCoroutineScope()
    val isDefault = profile == "default"
    // The default bot's config and model are the gateway's own (no `?profile=`), as upstream scopes them.
    val api = remember(conn, profile) { SettingsApi(conn, if (isDefault) null else profile) }
    val store = remember(api) { ConfigStore.over(api, scope) }
    val config by store.state.collectAsState()
    LaunchedEffect(store) { store.load() }
    DisposableEffect(store) { onDispose { store.flush() } }

    var page by remember { mutableStateOf<BotPage?>(null) }
    var shownTitle by remember { mutableStateOf<String?>(null) }
    var shownDescription by remember { mutableStateOf<String?>(null) }
    var shownModel by remember { mutableStateOf<ModelChoice?>(null) }
    var identityBusy by remember { mutableStateOf(false) }
    var identityError by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var editTitle by remember { mutableStateOf(false) }
    var editDescription by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ConfigField?>(null) }

    val name = bot?.name ?: net.sitekings.hermeshq.model.RosterRules.readableProfile(profile)
    val title = shownTitle ?: bot?.meta?.title ?: ""
    val description = shownDescription ?: bot?.description ?: ""
    val currentModel = shownModel ?: bot?.model?.let { ModelChoice(bot.provider ?: "", it) }

    fun saveIdentity(newTitle: String?, newDescription: String?) {
        identityBusy = true; identityError = null
        scope.launch {
            val failTitle = if (newTitle != null && newDescription == null) "Couldn’t Rename $name" else "Couldn’t Save Changes"
            try {
                val outcome = api.saveIdentity(newTitle, newDescription)
                if (newTitle != null && outcome.titleReason == null) shownTitle = newTitle
                if (newDescription != null && outcome.descriptionReason == null) shownDescription = newDescription
                if (!outcome.saved) {
                    val reason = outcome.titleReason ?: outcome.descriptionReason ?: BotMetaWrite.notSavedReason
                    identityError = "$failTitle. $reason" to { saveIdentity(newTitle, newDescription) }
                } else {
                    model.refreshRoster()
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                identityError = "$failTitle. ${SettingsApi.errorText(e)}" to { saveIdentity(newTitle, newDescription) }
            } finally { identityBusy = false }
        }
    }

    when (page) {
        BotPage.MODEL -> {
            BackHandler { page = null }
            ModelChooserScreen(
                api, title = "Default Model", note = SettingsWords.botModelScope(name, isDefault), current = currentModel,
                failureTitle = SettingsWords.botModelFailureTitle(name),
                onBack = { page = null },
                onSaved = { shownModel = it; page = null; model.refreshRoster() },
            )
            return
        }
        BotPage.SOUL -> {
            SoulEditorScreen(api, name, onClose = { page = null })
            return
        }
        null -> Unit
    }

    SettingsPage(name, onClose) {
        item {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                HeadView(bot?.let { Head.forBot(it) } ?: Head.default(profile), 56.dp)
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(name, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text("@${bot?.handle ?: profile}", fontSize = 14.sp, color = LocalChatColors.current.secondaryText)
                }
            }
        }
        identityError?.let { (text, again) -> item { FailureCard(text, onRetry = again, onDismiss = { identityError = null }) } }

        item { SectionHeader("Name & Role") }
        item { NavRow("Display Name", title.ifBlank { name }, enabled = !identityBusy) { editTitle = true } }
        item { NavRow("Description", description.ifBlank { "None" }, enabled = !identityBusy) { editDescription = true } }
        item { SectionFooter("Leave blank to use ${defaultName(bot, profile)}.") }

        item { SectionHeader("Brain") }
        item { NavRow("Default Model", currentModel?.let { ModelCatalog.describe(emptyList(), it) } ?: "Not Set") { page = BotPage.MODEL } }
        item { NavRow("Instructions", help = "What $name is told about who it is and how to work. Changes apply to its next chat.") { page = BotPage.SOUL } }
        item { SectionFooter(SettingsWords.botModelScope(name, isDefault)) }

        configStatus(config, store)
        if (config.config != null) {
            item { SectionHeader("Behavior") }
            listOf("approvals.mode", "display.personality", "agent.reasoning_effort").forEach { key ->
                store.field(key)?.let { f ->
                    item(key = "f-$key") {
                        val value = if (key == "approvals.mode") ConfigCopy.optionLines[key]?.get(configText(f.value)) else null
                        NavRow(f.label, ConfigRenderer.summary(f), help = value ?: f.description) { editing = f }
                    }
                }
            }
            item { SectionFooter("Applies to every chat with $name.") }
        }

        toolsetSection(api, name)
    }

    editing?.let { f -> ConfigFieldEditor(f, onDone = { editing = null }) { store.set(f.key, it) } }
    if (editTitle) TextEditDialog(
        title = "Display Name", initial = title, placeholder = name,
        validate = { if (it.trim().length > 80) "Use 80 characters or fewer." else null },
        onSave = { editTitle = false; val t = it.trim(); if (t != title.trim()) saveIdentity(t, null) },
        onDismiss = { editTitle = false },
    )
    if (editDescription) TextEditDialog(
        title = "Description", initial = description, placeholder = "What should this bot help with?", multiline = true,
        onSave = { editDescription = false; val d = it.trim(); if (d != description.trim()) saveIdentity(null, d) },
        onDismiss = { editDescription = false },
    )
}

/** The name an empty Display Name falls back to: the profile's own display name, else its readable name. */
private fun defaultName(bot: net.sitekings.hermeshq.model.Bot?, profile: String): String =
    net.sitekings.hermeshq.model.RosterRules.botName(profile, null, bot?.displayName)

/** The bot's tool groups (`/api/tools/toolsets?profile=`), each a switch that saves at once. */
private fun androidx.compose.foundation.lazy.LazyListScope.toolsetSection(api: SettingsApi, name: String) {
    item(key = "toolsets") { ToolsetList(api, name) }
}

@Composable
private fun ToolsetList(api: SettingsApi, name: String) {
    val scope = rememberCoroutineScope()
    var sets by remember { mutableStateOf<List<Toolset>?>(null) }
    var unsupported by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(setOf<String>()) }

    fun load() {
        scope.launch {
            loadError = null
            try {
                val list = api.toolsets()
                if (list == null) unsupported = true else sets = list
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                loadError = SettingsApi.errorText(e)
            }
        }
    }
    LaunchedEffect(api) { load() }

    fun toggle(t: Toolset, on: Boolean) {
        if (t.name in busy) return
        busy = busy + t.name
        saveError = null
        sets = sets?.map { if (it.name == t.name) it.copy(enabled = on) else it }
        scope.launch {
            try {
                api.setToolset(t.name, on)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                sets = sets?.map { if (it.name == t.name) it.copy(enabled = !on) else it }
                saveError = "Couldn’t Update ${t.label}. ${SettingsApi.errorText(e)}"
            } finally { busy = busy - t.name }
        }
    }

    Column {
        SectionHeader("Tools")
        when {
            unsupported -> SectionFooter("Tool switches need a newer Hermes on your gateway.")
            loadError != null -> FailureCard("Couldn’t load tools. $loadError", onRetry = { load() })
            sets == null -> LoadingRow()
            sets!!.isEmpty() -> SectionFooter("$name has no tool groups to turn on or off.")
            else -> {
                saveError?.let { FailureCard(it, onRetry = null, onDismiss = { saveError = null }) }
                sets!!.forEach { t ->
                    val help = listOfNotNull(t.description.takeIf { it.isNotBlank() }, if (!t.configured) "Needs setup on your gateway." else null)
                        .joinToString(" ").ifBlank { null }
                    SwitchRow(t.label, t.enabled, help = help, enabled = t.name !in busy) { toggle(t, it) }
                }
                SectionFooter("Changes apply to $name’s new chats.")
            }
        }
    }
}

/** Instructions (the bot's SOUL.md, its system prompt): read, edited in place, saved with Save. Back with unsaved text asks first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SoulEditorScreen(api: SettingsApi, name: String, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var original by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var unsupported by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var askDiscard by remember { mutableStateOf(false) }

    fun load() {
        scope.launch {
            loadError = null
            try {
                val doc = api.soul()
                if (doc == null) unsupported = true else { original = doc.content; text = doc.content }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                loadError = SettingsApi.errorText(e)
            }
        }
    }
    LaunchedEffect(api) { load() }
    val changed = original != null && text != original
    fun back() { if (changed) askDiscard = true else onClose() }
    BackHandler { back() }

    fun save() {
        saving = true; saveError = null
        val content = text
        scope.launch {
            try { api.saveSoul(content); original = content } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                saveError = "Couldn’t Save Instructions. ${SettingsApi.errorText(e)}"
            } finally { saving = false }
        }
    }

    // iOS's edit page: Back · Instructions · Save, over the grouped page.
    Column(Modifier.fillMaxSize().background(SettingsColors.page)) {
        net.sitekings.hermeshq.ui.kit.GlassNavBar("Instructions", onBack = { back() }) {
            BarButton(if (saving) "Saving…" else "Save", enabled = changed && !saving, prominent = true) { save() }
        }
        Column(Modifier.fillMaxSize()) {
            saveError?.let { FailureCard(it, onRetry = { save() }, onDismiss = { saveError = null }) }
            when {
                unsupported -> SectionFooter("Your gateway’s Hermes can’t edit instructions from here yet.")
                loadError != null -> FailureCard("Couldn’t load the instructions. $loadError", onRetry = { load() })
                original == null -> LoadingRow()
                else -> {
                    SectionFooter("What $name is told about who it is and how to work. Changes apply to its next chat.")
                    SettingsCard(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Box(Modifier.fillMaxSize().padding(16.dp)) {
                            if (text.isEmpty()) Text("This bot has no instructions yet. What you write here tells the bot who it is.", style = net.sitekings.hermeshq.ui.kit.HQType.body, color = net.sitekings.hermeshq.ui.kit.HQColors.label3)
                            androidx.compose.foundation.text.BasicTextField(
                                text, { text = it }, enabled = !saving, textStyle = net.sitekings.hermeshq.ui.kit.HQType.body.copy(color = net.sitekings.hermeshq.ui.kit.HQColors.label),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(net.sitekings.hermeshq.ui.kit.HQColors.tint), modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
    if (askDiscard) ConfirmDialog(
        title = "Discard Changes?", message = "Your Instructions edits have not been saved.", action = "Discard Changes", destructive = true,
        onConfirm = { askDiscard = false; onClose() }, onDismiss = { askDiscard = false },
    )
}
