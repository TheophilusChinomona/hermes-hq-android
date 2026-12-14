package net.sitekings.hermeshq.settings.bots

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.actions.ActionError
import net.sitekings.hermeshq.actions.ActionText
import net.sitekings.hermeshq.actions.BotMetaWrite
import net.sitekings.hermeshq.actions.setBotHidden
import net.sitekings.hermeshq.actions.setBotPinned
import net.sitekings.hermeshq.actions.setScreenNotice
import net.sitekings.hermeshq.actions.transport
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.notify.AlertPrefs
import net.sitekings.hermeshq.settings.BarButton
import net.sitekings.hermeshq.settings.BotSettingsScreen
import net.sitekings.hermeshq.settings.ChoiceDialog
import net.sitekings.hermeshq.settings.ConfirmDialog
import net.sitekings.hermeshq.settings.FailureAlert
import net.sitekings.hermeshq.settings.FieldRow
import net.sitekings.hermeshq.settings.GatewayNaming
import net.sitekings.hermeshq.settings.Haptics
import net.sitekings.hermeshq.settings.InfoRow
import net.sitekings.hermeshq.settings.NavRow
import net.sitekings.hermeshq.settings.ActionRow
import net.sitekings.hermeshq.settings.RowIcon
import net.sitekings.hermeshq.settings.SectionFooter
import net.sitekings.hermeshq.settings.SettingsApi
import net.sitekings.hermeshq.settings.SettingsColors
import net.sitekings.hermeshq.settings.SettingsPage
import net.sitekings.hermeshq.settings.SheetPage
import net.sitekings.hermeshq.settings.SwitchRow
import net.sitekings.hermeshq.settings.TextEditDialog
import net.sitekings.hermeshq.settings.group
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.model.RosterRules
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.profiles.ProfilesController
import net.sitekings.hermeshq.settings.ConfigCatalog
import net.sitekings.hermeshq.settings.ConfigPage
import net.sitekings.hermeshq.settings.ConfigPageScreen
import net.sitekings.hermeshq.settings.ConfigPath
import net.sitekings.hermeshq.settings.ConfigRenderer
import net.sitekings.hermeshq.settings.ConfigStore
import net.sitekings.hermeshq.settings.ModelChoice
import net.sitekings.hermeshq.ui.profiles.NewProfileSheet
import net.sitekings.hermeshq.ui.profiles.NewProfileSource
import net.sitekings.hermeshq.ui.profiles.RenameProfileDialog
import net.sitekings.hermeshq.ui.profiles.DeleteProfileDialog
import net.sitekings.hermeshq.ui.profiles.profileTitle
import net.sitekings.hermeshq.ui.profiles.scopeQuery
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import java.io.File

private sealed class BotRoute {
    data object Edit : BotRoute()
    data object Head : BotRoute()
    data object Settings : BotRoute()
    data class Capabilities(val tab: CapabilityTab) : BotRoute()
    /** One of the bot's own model pages (Context Window, Fallback, Auxiliary, Subagents), `?profile=` scoped. */
    data class Config(val page: ConfigPage) : BotRoute()
    /** Settings › Talk › Voice: the bot's own Text to Speech voice. */
    data object Voice : BotRoute()
    /** The Screen tile: the bot's screen, over Bot Info (closing it comes back here, upstream UX study #94). */
    data object Screen : BotRoute()
    /** All Artifacts: Artifacts for this bot alone, opening [start] first when a tile or row was tapped. */
    data class Artifacts(val start: net.sitekings.hermeshq.pages.artifacts.ArtifactRecord?) : BotRoute()
}

/**
 * The bot lifecycle actions Bot Info offers. With every hook null (the default) Bot Info runs them itself through the
 * Bot Profiles dialogs (`ui/profiles/ProfileDialogs.kt` via `ProfilesController`); a caller can pass its own. A row
 * shows when its hook is set or the default can run.
 */
data class BotLifecycleHooks(
    val onDuplicateBot: ((profile: String) -> Unit)? = null,
    val onDeleteBot: ((profile: String) -> Unit)? = null,
    val onRenameBot: ((profile: String) -> Unit)? = null,
) {
    val isEmpty get() = onDuplicateBot == null && onDeleteBot == null && onRenameBot == null
}

/** Bot Info as a full-screen sheet over the Bots list (the row menu's Info, and the chat's). */
@Composable
fun BotInfoSheet(
    model: AppModel, profile: String, hooks: BotLifecycleHooks = BotLifecycleHooks(), actions: BotInfoActions = BotInfoActions(),
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(SettingsColors.page)) { BotInfoFlow(model, profile, hooks, actions, onDismiss) }
    }
}

/**
 * Bot Info and the pages inside it (upstream `BotInfoSheet`): the header, then About, Brain, Chats, Artifacts and Settings tabs;
 * Edit Bot, Edit Head, the bot's settings, its model pages, Skills and Connectors push inside it. Back steps out of the
 * page open inside it, then calls [onClose].
 */
@Composable
fun BotInfoFlow(
    model: AppModel, profile: String, hooks: BotLifecycleHooks = BotLifecycleHooks(), actions: BotInfoActions = BotInfoActions(), onClose: () -> Unit,
) {
    val roster by model.roster.collectAsState()
    val bot = roster.bots.firstOrNull { it.profile == profile }
    val stack = remember { mutableStateListOf<BotRoute>() }
    var headSaved by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(BotInfoTab.ABOUT) }
    val scope = rememberCoroutineScope()
    fun pop() { stack.removeAt(stack.lastIndex) }
    if (bot == null) {
        SettingsPage("Bot Info", onClose) { item { SectionFooter("This bot is no longer on your gateway.") } }
        return
    }
    val lifecycle = if (hooks.isEmpty) rememberProfileLifecycle(model, onGone = onClose) else null
    val wired = lifecycle?.hooks ?: hooks
    BackHandler(enabled = stack.isNotEmpty() && stack.last().let { it !is BotRoute.Edit && it !is BotRoute.Head && it !is BotRoute.Screen }) { pop() }
    when (val top = stack.lastOrNull()) {
        null -> BotInfoPage(model, bot, wired, actions, tab, { tab = it }, onClose, open = { stack.add(it) })
        BotRoute.Edit -> EditBotPage(model, bot, headSaved, onClose = { headSaved = false; pop() }, onEditHead = { stack.add(BotRoute.Head) })
        BotRoute.Head -> EditHeadScreen(model, bot, onCancel = ::pop, onSaved = { headSaved = true; pop() })
        BotRoute.Settings -> BotSettingsScreen(model, profile, onClose = ::pop)
        is BotRoute.Artifacts -> Column(Modifier.fillMaxSize().background(SettingsColors.page)) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                net.sitekings.hermeshq.ui.kit.GlassBackButton("Bot Info", ::pop)
            }
            Box(Modifier.weight(1f)) {
                // Show in Chat closes Bot Info and opens the chat behind it.
                net.sitekings.hermeshq.pages.artifacts.ArtifactsScreen(
                    model, { id, p, title -> model.pendingOpen.value = net.sitekings.hermeshq.notify.ChatTarget(id, p, title); onClose() },
                    showTitle = false, fixedProfile = profile, startWith = top.start,
                )
            }
        }
        is BotRoute.Capabilities -> CapabilitiesScreen(model, profile, top.tab, onBack = ::pop)
        is BotRoute.Config -> {
            val conn = model.connection
            val store = remember(conn, profile) { conn?.let { ConfigStore.over(SettingsApi(it, scopeQuery(profile)), scope) } }
            if (store != null) ConfigPageScreen(top.page.title, store, top.page, footer = BotInfoWords.modelScope(bot.name, bot.isDefault), onBack = ::pop)
            else SettingsPage(top.page.title, ::pop) { item { SectionFooter("Not connected to your gateway.") } }
        }
        BotRoute.Voice -> {
            val conn = model.connection
            val store = remember(conn, profile) { conn?.let { ConfigStore.over(SettingsApi(it, scopeQuery(profile)), scope) } }
            if (store != null) {
                val state by store.state.collectAsState()
                val context = androidx.compose.ui.platform.LocalContext.current
                val chosen by net.sitekings.hermeshq.voice.VoicePrefs.get(context).engine.collectAsState()
                // [bot voices] The live engine's voices for this bot; for Standard, its own Text to Speech page.
                val engine = net.sitekings.hermeshq.voice.LiveVoices.engine(chosen, state.config)
                if (state.config != null && engine.isLive) net.sitekings.hermeshq.ui.voice.BotLiveVoicePage(bot.name, engine, store, onBack = ::pop)
                else ConfigPageScreen("Voice", store, BotVoice.page(state.config), footer = BotVoice.footer(bot.name, bot.isDefault || profile == "default"), onBack = ::pop)
            } else SettingsPage("Voice", ::pop) { item { SectionFooter("Not connected to your gateway.") } }
        }
        BotRoute.Screen -> net.sitekings.hermeshq.screen.BotScreenPage(model.connection, profile, bot.name, model, onClose = ::pop)
    }
    lifecycle?.Dialogs()
}

/** Bot Info's tabs (upstream `BotInfoTab`). */
enum class BotInfoTab(val title: String) { ABOUT("About"), BRAIN("Brain"), CHATS("Chats"), ARTIFACTS("Artifacts"), SETTINGS("Settings") }

/** Bot Info's words (upstream `BotInfoWords`, `SettingsWords.botModelScope`). */
object BotInfoWords {
    private const val CHAT_SWITCH_HINT = "A chat can still switch its own model."
    fun modelScope(bot: String, isDefault: Boolean): String =
        if (isDefault) "Applies to $bot only, the same as Settings › Model. $CHAT_SWITCH_HINT" else "Applies to $bot only. $CHAT_SWITCH_HINT"
    fun instructionsFooter(bot: String) = "What $bot is told about who it is and how to work. Changes apply to its next chat."
    fun readTitle(unread: Boolean) = if (unread) "Mark Bot Chat as Read" else "Mark Bot Chat as Unread"
    fun allChats(bot: String) = "All Chats with $bot"
    /** The role line only when it says something the name and About don't. */
    fun headerRole(name: String, role: String?, about: String?): String? =
        role?.trim()?.takeIf { it.isNotEmpty() && !it.equals(name, true) && it != about?.trim() }
    /** "Inherits the gateway’s default" when the bot has no model of its own. */
    const val INHERITED = "From the gateway’s default"
}

/**
 * The bot's model as Bot Info shows it: its own (`/api/model/info?profile=`, else the roster row), else the gateway's
 * default (`/api/model/info`), which a profile without its own model runs on.
 */
data class BotModel(val choice: ModelChoice?, val inherited: Boolean) {
    companion object {
        fun resolve(own: ModelChoice?, roster: ModelChoice?, gateway: ModelChoice?): BotModel = when {
            own != null -> BotModel(own, false)
            roster != null -> BotModel(roster, false)
            else -> BotModel(gateway, gateway != null)
        }
        fun fromRoster(bot: Bot): ModelChoice? = bot.model?.trim()?.takeIf { it.isNotEmpty() }?.let { ModelChoice(bot.provider?.trim() ?: "", it) }
    }
}

/** The alert a failed action shows, and the action to run again. */
private data class Failure(val title: String, val reason: String, val again: (() -> Unit)?)

@Composable
private fun BotInfoPage(
    model: AppModel, bot: Bot, hooks: BotLifecycleHooks, actions: BotInfoActions, tab: BotInfoTab, onTab: (BotInfoTab) -> Unit,
    onClose: () -> Unit, open: (BotRoute) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val roster by model.roster.collectAsState()
    val link = model.connection?.link?.collectAsState()?.value
    val online = link == GatewayConnection.Link.Ready
    val accounts by model.accounts.collectAsState()
    val sessions by model.sessions.collectAsState()
    val unreadBots by model.unreadBots.collectAsState()
    val mutes by model.alertPrefs.muted.collectAsState()
    val muteUntil = net.sitekings.hermeshq.notify.AlertPrefs.lookup(mutes, model.connection?.http?.account?.key, bot.profile)?.takeIf { it > System.currentTimeMillis() }
    val unread = bot.profile in unreadBots
    var failure by remember { mutableStateOf<Failure?>(null) }
    var pickMute by remember { mutableStateOf(false) }
    var botConfig by remember(bot.profile) { mutableStateOf<JsonElement?>(null) }
    var pickSection by remember { mutableStateOf(false) }
    var newSection by remember { mutableStateOf(false) }
    var brain by remember(bot.profile) { mutableStateOf(BotModel(BotModel.fromRoster(bot), false)) }
    var contextWindow by remember(bot.profile) { mutableStateOf<String?>(null) }
    val sections = remember(roster.bots) { BotOps.sections(roster.bots) }
    val gatewayTitle = model.connection?.http?.account?.let { a ->
        GatewayNaming.title(accounts.firstOrNull { it.key == a.key } ?: a)
    } ?: GatewayNaming.UNNAMED
    val isDefault = bot.isDefault || bot.profile.lowercase() == "default"

    LaunchedEffect(bot.profile, online) {
        val conn = model.connection ?: return@LaunchedEffect
        val own = runCatching { SettingsApi(conn, scopeQuery(bot.profile)).modelInfo() }.getOrNull()
        val gateway = if (own == null && BotModel.fromRoster(bot) == null) runCatching { SettingsApi(conn).modelInfo() }.getOrNull() else null
        brain = BotModel.resolve(own, BotModel.fromRoster(bot), gateway)
        contextWindow = runCatching {
            val config = SettingsApi(conn, scopeQuery(bot.profile)).config()
            botConfig = config
            ConfigPath.get(config, "model_context_length").asStr()?.toLongOrNull()?.takeIf { it > 0 }?.let { n -> if (n >= 1000) "${n / 1000}K" else "$n" } ?: "Automatic"
        }.getOrNull()
    }

    fun run(title: String, action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Haptics.error(context)
                failure = Failure(title, (e as? ActionError)?.reason ?: ActionText.botReason(e)) { run(title, action) }
            }
        }
    }
    fun openChat(id: String, title: String) {
        model.pendingOpen.value = net.sitekings.hermeshq.notify.ChatTarget(id, bot.profile, title)
        onClose()
    }

    val artifacts = net.sitekings.hermeshq.pages.artifacts.rememberBotArtifacts(model, bot.profile, tab == BotInfoTab.ARTIFACTS)

    SettingsPage("Bot Info", onClose, actions = { BarButton("Edit", enabled = online) { open(BotRoute.Edit) } }) {
        item(key = "header") {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.clickable(enabled = online) { open(BotRoute.Head) }) { HeadView(Head.forBot(bot), 80.dp) }
                Text(bot.name, style = HQType.title2, color = HQColors.label, modifier = Modifier.padding(top = 10.dp), textAlign = TextAlign.Center)
                BotInfoWords.headerRole(bot.name, bot.role, bot.description)?.let {
                    Text(it, style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp, vertical = 2.dp))
                }
                val ownRows = sessions.rows.filter { it.profile == bot.profile && !it.archived }
                BotInfoStatus.line(
                    working = ownRows.any { it.isActive }, lastActive = (ownRows.map { it.lastActive } + bot.rosterTime).maxOrNull(), online = online,
                )?.let { line ->
                    Text(
                        "● ${line.text}", style = HQType.footnote, textAlign = TextAlign.Center,
                        color = if (line.tone == BotInfoStatus.Tone.TINT) HQColors.tint else HQColors.label2, modifier = Modifier.padding(top = 4.dp, start = 32.dp, end = 32.dp),
                    )
                }
            }
        }
        item(key = "tiles") {
            val tiles = BotInfoTileRules.tiles(
                talk = actions.onTalk != null, memo = actions.onMemo != null, screen = true, muted = muteUntil != null, online = online,
            )
            Box(Modifier.padding(top = 6.dp, bottom = 8.dp)) {
                BotInfoTilesRow(tiles, net.sitekings.hermeshq.screen.ScreenKinds.kind(model.connection?.http?.account?.key), muteUntil != null) { id ->
                    when (id) {
                        BotInfoTileRules.Id.TALK -> actions.onTalk?.let { f -> onClose(); f(bot) }
                        BotInfoTileRules.Id.MEMO -> actions.onMemo?.let { f -> onClose(); f(bot) }
                        BotInfoTileRules.Id.SCREEN -> open(BotRoute.Screen)
                        BotInfoTileRules.Id.MUTE -> {
                            Haptics.selection(context)
                            model.alertPrefs.setMuted(model.connection?.http?.account?.key, bot.profile, if (muteUntil == null) AlertPrefs.FOREVER else null)
                        }
                    }
                }
            }
        }
        item(key = "tabs") {
            Segmented(null, BotInfoTab.entries.map { it.name }, BotInfoTab.entries.associate { it.name to it.title }, tab.name) { onTab(BotInfoTab.valueOf(it)) }
        }
        when (tab) {
            BotInfoTab.ABOUT -> {
                group("about") {
                    bot.description?.trim()?.takeIf { it.isNotEmpty() }?.let { about ->
                        var more by remember { mutableStateOf(false) }
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp)) {
                            Text("About", style = HQType.footnote, color = HQColors.label2)
                            Text(about, style = HQType.body, color = HQColors.label, maxLines = if (more) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis)
                            if (!more && about.length > 160) Text("more", style = HQType.body, color = HQColors.tint, modifier = Modifier.padding(top = 2.dp).clickable { more = true })
                        }
                    }
                    InfoRow("Handle", "@${bot.handle}")
                }
                group("capabilities", header = "Capabilities") {
                    NavRow("Skills", icon = RowIcon(Icons.Rounded.Extension, Color(0xFF34C759))) { open(BotRoute.Capabilities(CapabilityTab.SKILLS)) }
                    NavRow("Connectors", icon = RowIcon(Icons.Rounded.Hub, Color(0xFF007AFF))) { open(BotRoute.Capabilities(CapabilityTab.CONNECTORS)) }
                }
            }
            BotInfoTab.BRAIN -> {
                group("model", footer = BotInfoWords.modelScope(bot.name, isDefault) + if (brain.inherited) " It has no model of its own, so it uses the gateway’s default." else "") {
                    NavRow("Default Model", brain.choice?.model ?: "Not Set", enabled = online) { open(BotRoute.Settings) }
                    brain.choice?.provider?.takeIf { it.isNotBlank() }?.let { InfoRow("Provider", ConfigRenderer.pretty(it)) }
                    NavRow("Context Window", contextWindow, enabled = online) { open(BotRoute.Config(ConfigCatalog.contextWindow)) }
                    NavRow("Fallback Models", enabled = online) { open(BotRoute.Config(ConfigCatalog.fallback)) }
                    NavRow("Auxiliary Models", enabled = online) { open(BotRoute.Config(ConfigCatalog.auxiliary)) }
                    NavRow("Subagents", enabled = online) { open(BotRoute.Config(ConfigCatalog.subagents)) }
                }
                group("mind", footer = BotInfoWords.instructionsFooter(bot.name)) {
                    NavRow("Skills", enabled = online) { open(BotRoute.Capabilities(CapabilityTab.SKILLS)) }
                    NavRow("Instructions", enabled = online) { open(BotRoute.Settings) }
                    NavRow("Model, Instructions & Tools", enabled = online) { open(BotRoute.Settings) }
                }
            }
            BotInfoTab.CHATS -> {
                val recent = sessions.rows.filter { it.profile == bot.profile && !it.archived && !it.isBackgroundRun && it.id != bot.canonical?.openId }
                    .sortedByDescending { it.lastActive }.take(3)
                group("conversations", header = "Conversations") {
                    ActionRow("Bot Chat", enabled = online) {
                        run("Couldn’t Open ${bot.name}’s Chat") { model.markRead(bot); openChat(model.botChatId(bot), bot.name) }
                    }
                    recent.forEach { r ->
                        NavRow(r.displayTitle, RosterRules.listTime((r.lastActive * 1000).toLong())) { openChat(r.id, r.displayTitle) }
                    }
                    actions.onAllChats?.takeIf { !bot.meta.hidden }?.let { f -> ActionRow(BotInfoWords.allChats(bot.name)) { onClose(); f(bot) } }
                    ActionRow("New Chat", enabled = online) { run("Couldn’t Start a Chat") { openChat(model.newChat(bot), "New Chat") } }
                    if (bot.canonical != null || unread) ActionRow(BotInfoWords.readTitle(unread)) {
                        Haptics.selection(context)
                        if (unread) model.markRead(bot) else model.markUnread(bot)
                    }
                }
            }
            BotInfoTab.ARTIFACTS -> item(key = "artifacts") {
                Column {
                    net.sitekings.hermeshq.pages.artifacts.BotArtifactsTab(
                        artifacts, bot.name,
                        open = { r -> open(BotRoute.Artifacts(r)) }, seeAll = { open(BotRoute.Artifacts(null)) },
                    )
                }
            }
            BotInfoTab.SETTINGS -> {
                botColourGroup(model.connection?.http?.account?.key, bot)
                group("notifications", header = "Notifications", footer = BotMuteWords.SCOPE) {
                    NavRow("Mute Notifications", BotMuteWords.value(muteUntil), chevron = false) { pickMute = true }
                }
                // [presence] The one control for the "<bot> is using its browser / screen" notice (upstream ComputerInfoSection).
                group("computer", header = "Computer") {
                    SwitchRow("Alert When It Uses Its Computer", bot.meta.screenNotice, enabled = online) { on ->
                        Haptics.selection(context)
                        run("Couldn’t Change the Alert") { model.setScreenNotice(bot, on) }
                    }
                }
                group("talk", header = "Talk") {
                    val chosenEngine by net.sitekings.hermeshq.voice.VoicePrefs.get(context).engine.collectAsState()
                    NavRow("Voice", net.sitekings.hermeshq.voice.LiveVoices.botValue(chosenEngine, botConfig), enabled = online) {
                        Haptics.selection(context); open(BotRoute.Voice)
                    }
                }
                group("organize", header = "Organize", footer = if (online) null else "You can change this bot again once its gateway is back.") {
                    SwitchRow("Pinned", bot.meta.pinned, enabled = online) { on ->
                        Haptics.selection(context)
                        run(if (on) "Couldn’t Pin ${bot.name}" else "Couldn’t Unpin ${bot.name}") { model.setBotPinned(bot, on) }
                    }
                    SwitchRow("Show in Bots", !bot.meta.hidden, enabled = online) { show ->
                        Haptics.selection(context)
                        run(if (show) "Couldn’t Show ${bot.name}" else "Couldn’t Hide ${bot.name}") { model.setBotHidden(bot, !show) }
                    }
                    val shown = BotOps.shownSectionId(bot)
                    NavRow("Section", sections.firstOrNull { it.first == shown }?.second ?: bot.meta.sectionName?.takeIf { shown != null } ?: "Unassigned", enabled = online) {
                        pickSection = true
                    }
                    hooks.onRenameBot?.let { f -> ActionRow("Rename Bot…", enabled = online) { f(bot.profile) } }
                    hooks.onDuplicateBot?.let { f -> ActionRow("Duplicate Bot", enabled = online) { f(bot.profile) } }
                }
                if (!isDefault) hooks.onDeleteBot?.let { f ->
                    group("delete") { ActionRow("Delete Bot", destructive = true, enabled = online) { f(bot.profile) } }
                }
                item(key = "id") { SectionFooter("Bot ID ${bot.profile} · $gatewayTitle") }
            }
        }
    }

    failure?.let { f -> FailureAlert(f.title, f.reason, f.again) { failure = null } }
    if (pickMute) {
        val timed = muteUntil?.takeIf { BotMuteWords.choice(it) == null }
        ChoiceDialog(
            "Mute Notifications",
            listOfNotNull(timed?.let { "timed" to BotMuteWords.value(it) }) + listOf("off" to "Off") + AlertPrefs.MuteChoice.entries.map { it.name to it.title },
            if (timed != null) "timed" else BotMuteWords.choice(muteUntil),
            onPick = { id ->
                pickMute = false
                Haptics.selection(context)
                when (id) {
                    "timed" -> Unit
                    "off" -> model.alertPrefs.setMuted(model.connection?.http?.account?.key, bot.profile, null)
                    else -> model.alertPrefs.setMuted(model.connection?.http?.account?.key, bot.profile, AlertPrefs.MuteChoice.valueOf(id).until())
                }
            },
            onDismiss = { pickMute = false },
        )
    }
    if (pickSection) {
        val options = listOf("" to "Unassigned") + sections + ("\u0000new" to "New Section…")
        ChoiceDialog(
            "Section", options, BotOps.shownSectionId(bot) ?: "",
            onPick = { id ->
                pickSection = false
                when (id) {
                    "\u0000new" -> newSection = true
                    else -> {
                        val target = id.ifEmpty { null }
                        val name = sections.firstOrNull { it.first == id }?.second
                        Haptics.selection(context)
                        run("Couldn’t Move ${bot.name}") { model.moveBotToSection(bot, target, name) }
                    }
                }
            },
            onDismiss = { pickSection = false },
        )
    }
    if (newSection) TextEditDialog(
        title = "New Section", initial = "", placeholder = "Section name", saveLabel = "Create",
        validate = { if (it.isBlank()) "Give the section a name." else null },
        onSave = { name ->
            newSection = false
            run("Couldn’t Move ${bot.name}") { model.moveBotToSection(bot, BotOps.newSectionId(), name.trim()) }
        },
        onDismiss = { newSection = false },
    )
}

/**
 * Bot Info's own Rename, Duplicate and Delete (no caller hooks): the Bot Profiles dialogs over [ProfilesController].
 * Duplicate opens New Bot cloning this profile; Delete drops the bot from the roster and closes Bot Info.
 */
private class ProfileLifecycle(val controller: ProfilesController?, val model: AppModel, val onGone: () -> Unit) {
    var sheet by mutableStateOf<Pair<String, String>?>(null)   // (kind, profile)
    val hooks = if (controller == null) BotLifecycleHooks() else BotLifecycleHooks(
        onDuplicateBot = { sheet = "duplicate" to it },
        onDeleteBot = { sheet = "delete" to it },
        onRenameBot = { sheet = "rename" to it },
    )

    @Composable
    fun Dialogs() {
        val c = controller ?: return
        val (kind, name) = sheet ?: return
        val state by c.state.collectAsState()
        val p = state.profile(name)
        val dismiss = { sheet = null }
        when {
            p == null -> LaunchedEffect(name) { c.load() }
            kind == "duplicate" -> NewProfileSheet(
                state.profiles, state.list.takenNames, onCreate = { c.create(it) },
                onCreated = { model.refreshRoster() }, onDismiss = dismiss,
                initialSource = NewProfileSource.CLONE, initialFrom = name, title = "Duplicate Bot",
            )
            kind == "rename" -> RenameProfileDialog(p, state.list.takenNames, onRename = { c.rename(name, it) }, onRenamed = { model.refreshRoster(); onGone() }, onDismiss = dismiss)
            kind == "delete" -> DeleteProfileDialog(
                p, state.list.unfinished, model.botFor(name)?.name ?: profileTitle(p), onDelete = { c.delete(name) },
                onDeleted = { model.editRoster { bots -> bots.filterNot { it.profile == name } }; onGone() }, onDismiss = dismiss,
            )
        }
    }
}

@Composable
private fun rememberProfileLifecycle(model: AppModel, onGone: () -> Unit): ProfileLifecycle {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = remember(model.connection) {
        ProfileLifecycle(ProfilesController.forModel(model, scope, File(context.cacheDir, "profile-upload")), model, onGone)
    }
    LaunchedEffect(lifecycle) { lifecycle.controller?.load() }
    return lifecycle
}

/** Edit Bot (spec 1x-settings §6.2–6.3): the picture with Edit Head, the title and the description. */
@Composable
private fun EditBotPage(model: AppModel, bot: Bot, headSaved: Boolean, onClose: () -> Unit, onEditHead: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val startTitle = bot.meta.title ?: ""
    val startDescription = bot.description ?: ""
    var title by remember { mutableStateOf(startTitle) }
    var description by remember { mutableStateOf(startDescription) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Failure?>(null) }
    var discard by remember { mutableStateOf(false) }
    val dirty = title.trim() != startTitle.trim() || description.trim() != startDescription.trim()

    fun leave() { if (dirty) discard = true else onClose() }
    BackHandler { leave() }

    fun save() {
        val newTitle = title.trim().takeIf { it != startTitle.trim() }
        val newDescription = description.trim().takeIf { it != startDescription.trim() }
        val conn = model.connection ?: return
        saving = true
        scope.launch {
            try {
                val api = SettingsApi(conn, bot.profile)
                val outcome = api.saveIdentity(newTitle, newDescription)
                if (outcome.saved) {
                    Haptics.success(context)
                    model.editRoster { bots ->
                        bots.map {
                            if (it.profile != bot.profile) it
                            else it.copy(
                                meta = if (newTitle != null) it.meta.copy(title = newTitle) else it.meta,
                                description = newDescription ?: it.description,
                            )
                        }
                    }
                    model.refreshRoster()
                    onClose()
                } else {
                    Haptics.error(context)
                    failure = if (outcome.titleReason != null) Failure("Couldn’t Save Changes", outcome.titleReason, ::save)
                    else Failure("Couldn’t Save the Description", outcome.descriptionReason ?: net.sitekings.hermeshq.settings.BotMetaWrite.notSavedReason, ::save)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Haptics.error(context)
                failure = Failure("Couldn’t Save Changes", SettingsApi.errorText(e), ::save)
            } finally { saving = false }
        }
    }

    SheetPage(
        "Edit Bot", leading = "Cancel", onLeading = ::leave,
        trailing = if (saving) "Saving…" else "Save", trailingEnabled = dirty && !saving, onTrailing = ::save,
    ) {
        item {
            Text("Appearance and role for ${bot.name}.", style = HQType.subheadline, color = HQColors.label2,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp))
        }
        group("picture", header = "Picture", footer = if (headSaved) "Head saved. It’s on every device on this gateway." else "Your other devices and desktop Hermes show the same picture.") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                HeadView(Head.forBot(bot), 64.dp)
                Spacer(Modifier.width(16.dp))
                BarButton("Edit Head", enabled = !saving, onClick = onEditHead)
            }
        }
        group("title", header = "Title") {
            FieldRow(title, { title = it }, placeholder = bot.name, enabled = !saving)
        }
        group("description", header = "Description") {
            FieldRow(description, { description = it }, placeholder = "What should this bot help with?", singleLine = false, minLines = 3, enabled = !saving)
        }
    }
    failure?.let { f -> FailureAlert(f.title, f.reason, f.again) { failure = null } }
    if (discard) ConfirmDialog(
        title = "Discard Changes?", message = "Your changes to ${bot.name} aren’t saved.", action = "Discard Changes", destructive = true,
        onConfirm = { discard = false; onClose() }, onDismiss = { discard = false },
    )
}

