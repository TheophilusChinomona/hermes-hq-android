package net.sitekings.hermeshq.settings

import net.sitekings.hermeshq.models.TileModelSettings
import net.sitekings.hermeshq.models.TileModels

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.ArrowCircleDown
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.ImportExport
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.ManageAccounts
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.ViewInAr
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.R
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.settings.bots.CapabilitiesScreen
import net.sitekings.hermeshq.settings.bots.CapabilityTab
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/**
 * The actions Settings hands to pages other parts of the app own. A null hook hides its row.
 *  - [openRoute]: "passwords" and "shopping" (the More pages, built elsewhere).
 *  - [voiceScreen]: Settings › Voice; the merge points it at `ui/voice/VoiceSettingsScreen`.
 */
data class SettingsHooks(
    val openRoute: ((String) -> Unit)? = null,
    val voiceScreen: (@Composable (onBack: () -> Unit) -> Unit)? = null,
    val scopePicker: @Composable () -> Unit = {},
)

internal sealed class SettingsRoute {
    data object Gateway : SettingsRoute()
    data object AddOn : SettingsRoute()
    data object PluginUpdates : SettingsRoute()
    data object Appearance : SettingsRoute()
    data object Chat : SettingsRoute()
    data object ToolCalls : SettingsRoute()
    data object Attachments : SettingsRoute()
    data object Notifications : SettingsRoute()
    data object Sounds : SettingsRoute()
    data object DeviceAccess : SettingsRoute()
    data object Proactivity : SettingsRoute()
    data object Models : SettingsRoute()
    data object MainModel : SettingsRoute()
    data object Terminal : SettingsRoute()
    data object Sessions : SettingsRoute()
    data object Voice : SettingsRoute()
    data object Capabilities : SettingsRoute()
    data object Providers : SettingsRoute()
    data object Keys : SettingsRoute()
    data object Billing : SettingsRoute()
    data object About : SettingsRoute()
    data object BrowserCloud : SettingsRoute()
    data object Backup : SettingsRoute()
    data object Diagnostics : SettingsRoute()
    data object TabOrder : SettingsRoute()
    data object AppIcon : SettingsRoute()
    data object Skins : SettingsRoute()
    data object ChatTextSize : SettingsRoute()
    data object ChatsUnderBots : SettingsRoute()
    data object Moa : SettingsRoute()
    data object TileModel : SettingsRoute()
    data object ChatBubbles : SettingsRoute()
    data object Backgrounds : SettingsRoute()
    data class Section(val id: String) : SettingsRoute()
    data class Config(val page: ConfigPage) : SettingsRoute()
}

/** The row tiles' colours (iOS system colours, as the Settings screenshots show them). */
internal object Tiles {
    val green = Color(0xFF34C759)
    val purple = Color(0xFFAF52DE)
    val red = Color(0xFFFF3B30)
    val pink = Color(0xFFFF2D55)
    val blue = Color(0xFF007AFF)
    val orange = Color(0xFFFF9500)
    val indigo = Color(0xFF5856D6)
    val cyan = Color(0xFF32ADE6)
    val rose = Color(0xFFE0436B)
    val teal = Color(0xFF30B0C7)
    val gray = Color(0xFF8E8E93)
    val gray2 = Color(0xFF636366)
}

/**
 * Settings (spec 1x-settings §3; the iOS root as the owner's iPhone shows it): the gateway card, the add-on and plugin
 * update rows, then App, Hermes, Accounts Keys & Passwords, Plugin Updates and Backup & About. Back steps out of the
 * page open inside it, then calls [onClose].
 */
@Composable
fun SettingsScreen(model: AppModel, hooks: SettingsHooks = SettingsHooks(), onClose: () -> Unit) {
    val stack = remember { mutableStateListOf<SettingsRoute>() }
    val phase by model.phase.collectAsState()   // a sign-in or switch brings a new connection
    val conn = remember(phase) { model.connection }
    val scope = rememberCoroutineScope()
    val gatewayApi = remember(conn) { conn?.let { SettingsApi(it) } }
    val gatewayStore = remember(gatewayApi) { gatewayApi?.let { ConfigStore.over(it, scope) } }
    fun pop() { stack.removeAt(stack.lastIndex) }
    fun open(r: SettingsRoute) { stack.add(r) }

    BackHandler(enabled = stack.isNotEmpty()) { pop() }
    val store = gatewayStore
    val api = gatewayApi
    // [SettingsBotScope] The Models and Advanced pages edit one bot's config: the default bot shares the gateway's
    // store, any other bot gets its own (`?profile=`), flushed when the pick changes.
    var botScope by remember(conn) { mutableStateOf("default") }
    val scopedApi = remember(conn, botScope) { conn?.let { c -> net.sitekings.hermeshq.ui.profiles.scopeQuery(botScope)?.let { SettingsApi(c, it) } } ?: gatewayApi }
    val scopedStore = remember(scopedApi) { if (scopedApi === gatewayApi) gatewayStore else scopedApi?.let { ConfigStore.over(it, scope) } }
    val picker: @Composable () -> Unit = {
        if (conn != null) net.sitekings.hermeshq.ui.profiles.ProfileScopePicker(model, botScope, onSelect = { scopedStore?.flush(); botScope = it })
    }
    fun perBot(page: ConfigPage) = page.id.startsWith("model.") || page.id.startsWith("advanced.")
    when (val top = stack.lastOrNull()) {
        null -> SettingsRoot(model, conn, api, store, hooks, onClose, ::open)
        SettingsRoute.Gateway -> GatewayPage(model, onBack = ::pop)
        SettingsRoute.AddOn -> AddOnPage(model, onBack = ::pop)
        SettingsRoute.PluginUpdates -> PluginUpdatesPage(model, onBack = ::pop)
        SettingsRoute.Appearance -> AppearancePage(open = ::open, onBack = ::pop)
        SettingsRoute.Chat -> ChatPrefsPage(model, store, ::open, onBack = ::pop)
        SettingsRoute.ToolCalls -> ToolCallsPage(onBack = ::pop)
        SettingsRoute.Attachments -> LargestAttachmentPage(onBack = ::pop)
        SettingsRoute.Notifications -> NotificationsPage(model, onBack = ::pop)
        SettingsRoute.Sounds -> SoundsHapticsPage(onBack = ::pop)
        SettingsRoute.DeviceAccess -> DeviceAccessPage(onBack = ::pop)
        SettingsRoute.Proactivity -> ProactivityPage(model, onBack = ::pop)
        SettingsRoute.Voice -> hooks.voiceScreen?.invoke(::pop) ?: VoicePlaceholder(::pop)
        SettingsRoute.Capabilities -> CapabilitiesScreen(model, "default", CapabilityTab.SKILLS, onBack = ::pop)
        SettingsRoute.About -> AboutPage(api, onDiagnostics = { open(SettingsRoute.Diagnostics) }, onBack = ::pop)
        SettingsRoute.Diagnostics -> DiagnosticsPage(model, onBack = ::pop)
        SettingsRoute.BrowserCloud -> BrowserCloudPage(model, onUpdateAddOn = { open(SettingsRoute.PluginUpdates) }, onBack = ::pop)
        SettingsRoute.TabOrder -> TabOrderPage(model, onBack = ::pop)
        SettingsRoute.AppIcon -> AppIconPage(onBack = ::pop)
        SettingsRoute.Skins -> SkinsPage(onBack = ::pop)
        SettingsRoute.ChatTextSize -> ChatTextSizePage(onBack = ::pop)
        SettingsRoute.ChatsUnderBots -> ChatsUnderBotsPage(onBack = ::pop)
        SettingsRoute.ChatBubbles -> ChatBubblesPage(onBack = ::pop)
        SettingsRoute.Backgrounds -> BackgroundsPage(onBack = ::pop)
        SettingsRoute.Moa -> MixtureOfAgentsPage(model, botScope, onBack = ::pop, scopePicker = picker)
        SettingsRoute.Backup -> if (api != null && store != null) BackupResetPage(api, store, onBack = ::pop) else NotConnected("Backup & Reset", ::pop)
        SettingsRoute.Keys -> if (api != null) KeysScreen(api, onBack = ::pop) else NotConnected("Keys", ::pop)
        SettingsRoute.Providers -> if (api != null) ProvidersPage(api, onKeys = { open(SettingsRoute.Keys) }, onBack = ::pop, conn = conn) else NotConnected("Providers", ::pop)
        SettingsRoute.Billing -> if (conn != null) BillingPage(conn, onBack = ::pop) else NotConnected("Billing", ::pop)
        SettingsRoute.Models -> ModelsPage(picker, ::open, onBack = ::pop, tileModel = conn?.http?.account?.key?.let { TileModelSettings(LocalContext.current, it).defaultModel.let(TileModels::defaultValue) })
        SettingsRoute.TileModel -> if (api != null) TileModelPage(model, api, onBack = ::pop) else NotConnected("Tile Model", ::pop)
        SettingsRoute.MainModel -> {
            val roster by model.roster.collectAsState()
            if (scopedApi != null && scopedStore != null) {
                GatewayModelScreen(
                    scopedApi, scopedStore, defaultBot = model.botFor(botScope)?.name, otherBots = roster.bots.size > 1,
                    onModelChanged = { model.refreshRoster() }, onBack = ::pop,
                )
            } else NotConnected("Main Model", ::pop)
        }
        SettingsRoute.Terminal -> if (scopedStore != null) {
            val state by scopedStore.state.collectAsState()
            val page = ConfigCatalog.terminal(state.config)
            ConfigPageScreen(page.title, scopedStore, page, scopePicker = picker, onBack = ::pop)
        } else NotConnected("Terminal Backend", ::pop)
        SettingsRoute.Sessions -> if (store != null) SessionsPage(model, store, onBack = ::pop) else NotConnected("Sessions", ::pop)
        is SettingsRoute.Section -> ConfigSectionPage(top.id, if (top.id == "advanced") picker else ({}), ::open, onBack = ::pop, model = model)
        is SettingsRoute.Config -> {
            val pageStore = if (perBot(top.page)) scopedStore else store
            if (pageStore != null) {
                ConfigPageScreen(top.page.title, pageStore, top.page, scopePicker = if (perBot(top.page)) picker else hooks.scopePicker, onBack = ::pop)
            } else NotConnected(top.page.title, ::pop)
        }
    }
}

@Composable
internal fun NotConnected(title: String, onBack: () -> Unit) {
    SettingsPage(title, onBack) { item { SectionFooter("Not connected to your gateway.") } }
}

@Composable
private fun SettingsRoot(
    model: AppModel,
    conn: GatewayConnection?,
    api: SettingsApi?,
    store: ConfigStore?,
    hooks: SettingsHooks,
    onClose: () -> Unit,
    open: (SettingsRoute) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember { AppPrefs.get(context) }
    val skinId by AppearancePrefs.get(context).skin.collectAsState()
    val notifications = notificationsAllowed(context)
    val variant by prefs.completionSoundVariant.collectAsState()
    val soundOn by prefs.completionSound.collectAsState()
    val roster by model.roster.collectAsState()
    val report by PluginWatch.report.collectAsState()
    val appUpdate by net.sitekings.hermeshq.update.AppUpdates.available.collectAsState()
    val checking by PluginWatch.checking.collectAsState()
    var version by remember { mutableStateOf<String?>(null) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var proactivity by remember { mutableStateOf<String?>(null) }
    val account = conn?.http?.account?.key
    var autoCheck by remember(account) { mutableStateOf(account?.let { prefs.pluginAutoCheck(it) } ?: true) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(api) {
        store?.load()
        version = api?.let {
            try { it.hermesVersion() } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                null // Unknown: the card and About leave the version out.
            }
        }
    }
    LaunchedEffect(conn) {
        PluginWatch.checkQuietly(model, prefs)
        proactivity = conn?.let { ProactivityApi(it, "default").summary() }
    }
    BackHandler(enabled = searching) { searching = false; query = "" }

    val hasGateway = conn != null
    DirectoryPage(
        "Settings", onClose,
        actions = { net.sitekings.hermeshq.ui.kit.GlassCircleButton(Icons.Rounded.Search, "Search Settings") { searching = !searching; query = "" } },
    ) {
        if (searching) {
            item(key = "search-field") {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(CARD_CORNER)).background(SettingsColors.card)) {
                    FieldRow(query, { query = it }, placeholder = "Search Settings")
                }
            }
            val hits = SettingsSearch.find(query, hasGateway)
            when {
                query.isBlank() -> Unit
                hits.isEmpty() -> item { SectionFooter("No Results for “${query.trim()}”") }
                else -> group("hits", dividerStart = 16.dp) {
                    hits.forEach { h -> NavRow(h.label, help = h.context) { searching = false; query = ""; open(h.route) } }
                }
            }
            return@DirectoryPage
        }

        item(key = "card") {
            GatewayCard(conn, roster.bots.size, version) { open(SettingsRoute.Gateway) }
        }
        report?.addOnTitle?.let { title ->
            group("addon", footer = report?.addOnFooter, dividerStart = ICON_DIVIDER) {
                NavRow(title, icon = RowIcon(Icons.Rounded.Extension, Tiles.green), badge = if (report?.main != null || report?.lacking?.isNotEmpty() == true) 1 else null) { open(SettingsRoute.AddOn) }
            }
        }
        report?.pluginTitle?.let { title ->
            group("plugins", footer = report?.pluginFooter, dividerStart = ICON_DIVIDER) {
                NavRow(title, icon = RowIcon(Icons.Rounded.Extension, Tiles.green), badge = report?.updateNames?.size) { open(SettingsRoute.PluginUpdates) }
            }
        }

        group("app", header = "App", dividerStart = ICON_DIVIDER) {
            NavRow("Appearance", net.sitekings.hermeshq.ui.SkinCatalog.resolved(skinId).label, icon = RowIcon(Icons.Rounded.Brush, Tiles.purple)) { open(SettingsRoute.Appearance) }
            NavRow("Chat", icon = RowIcon(Icons.Rounded.Forum, Tiles.green)) { open(SettingsRoute.Chat) }
            NavRow("Notifications", if (notifications) "On" else "Off", icon = RowIcon(Icons.Rounded.NotificationsActive, Tiles.red)) { open(SettingsRoute.Notifications) }
            NavRow("Sounds & Haptics", if (soundOn) variant.label else "Off", icon = RowIcon(Icons.AutoMirrored.Rounded.VolumeUp, Tiles.pink)) { open(SettingsRoute.Sounds) }
            NavRow("Device Access", DeviceAccess.summary(context), icon = RowIcon(Icons.Rounded.PanTool, Tiles.blue)) { open(SettingsRoute.DeviceAccess) }
        }

        // The current upstream directory (SettingsDirectory): Models & Providers, Bot Behavior, Tools & Workspace, Personal.
        if (hasGateway) {
            group("models", header = "Models & Providers", dividerStart = ICON_DIVIDER) {
                NavRow("Models", icon = RowIcon(Icons.Rounded.ViewInAr, Tiles.purple)) { open(SettingsRoute.Models) }
                NavRow("Providers", icon = RowIcon(Icons.Rounded.Bolt, Tiles.orange)) { open(SettingsRoute.Providers) }
                NavRow("Keys", icon = RowIcon(Icons.Rounded.Key, Tiles.gray2)) { open(SettingsRoute.Keys) }
                NavRow("Billing", icon = RowIcon(Icons.Rounded.CreditCard, Tiles.green)) { open(SettingsRoute.Billing) }
            }
            group("behavior", header = "Bot Behavior", dividerStart = ICON_DIVIDER) {
                NavRow("Replies & Attachments", icon = RowIcon(Icons.AutoMirrored.Rounded.Chat, Tiles.green)) { open(SettingsRoute.Section("chat")) }
                NavRow("Voice", icon = RowIcon(Icons.Rounded.Mic, Tiles.orange)) { open(SettingsRoute.Voice) }
                NavRow("Memory", icon = RowIcon(Icons.Rounded.Psychology, Tiles.rose)) { open(SettingsRoute.Section("memory")) }
                NavRow(ProactivityApi.TITLE, proactivity, icon = RowIcon(Icons.Rounded.WbTwilight, Tiles.orange)) { open(SettingsRoute.Proactivity) }
            }
            group("tools", header = "Tools & Workspace", dividerStart = ICON_DIVIDER) {
                NavRow("Capabilities", icon = RowIcon(Icons.Rounded.GridView, Tiles.blue)) { open(SettingsRoute.Capabilities) }
                NavRow("Workspace & Tasks", icon = RowIcon(Icons.Rounded.Folder, Tiles.blue)) { open(SettingsRoute.Section("workspace")) }
                NavRow("Browser", icon = RowIcon(Icons.Rounded.Language, Tiles.cyan)) { open(SettingsRoute.Section("browser")) }
                NavRow("Safety", icon = RowIcon(Icons.Rounded.Shield, Tiles.indigo)) { open(SettingsRoute.Section("safety")) }
                NavRow("Advanced", icon = RowIcon(Icons.Rounded.Settings, Tiles.gray)) { open(SettingsRoute.Section("advanced")) }
            }
            hooks.openRoute?.let { go ->
                group("personal", header = "Personal", dividerStart = ICON_DIVIDER) {
                    NavRow("Passwords", icon = RowIcon(Icons.Rounded.ManageAccounts, Tiles.teal)) { go("passwords") }
                    NavRow("Shopping & Payments", icon = RowIcon(Icons.Rounded.ShoppingBag, Tiles.gray)) { go("shopping") }
                }
            }
            group("plugin-updates", header = "Plugin Updates", footer = PluginWords.AUTO_FOOTER, dividerStart = ICON_DIVIDER) {
                SwitchRow("Check Automatically", autoCheck, icon = RowIcon(Icons.Rounded.Sync, Tiles.teal)) { on ->
                    autoCheck = on
                    account?.let { prefs.setPluginAutoCheck(it, on) }
                }
                NavRow(if (checking) "Checking for Plugin Updates…" else "Check for Plugin Updates", icon = RowIcon(Icons.Rounded.ArrowCircleDown, Tiles.blue)) {
                    scope.launch { runCatching { PluginWatch.check(model) } }
                    open(SettingsRoute.PluginUpdates)
                }
            }
        }
        group("about", header = "Backup & About", dividerStart = ICON_DIVIDER) {
            if (hasGateway) NavRow("Backup & Reset", icon = RowIcon(Icons.Rounded.ImportExport, Tiles.gray)) { open(SettingsRoute.Backup) }
            NavRow("About", icon = RowIcon(Icons.Rounded.Info, Tiles.gray), badge = if (appUpdate != null) 1 else null) { open(SettingsRoute.About) }
        }
    }
}

/** The gateway card (spec 1x-settings §3.2–3.3; iOS `GatewayCardView`): the app icon, name and a status line. */
@Composable
private fun GatewayCard(conn: GatewayConnection?, bots: Int, version: String?, onClick: () -> Unit) {
    val link = conn?.link?.collectAsState()?.value
    val colors = LocalChatColors.current
    val (words, dot) = when (link) {
        null, GatewayConnection.Link.SignedOut -> "Signed Out" to Color.Gray
        GatewayConnection.Link.Ready -> "Connected" to colors.success
        GatewayConnection.Link.Connecting -> "Connecting…" to colors.attention
        GatewayConnection.Link.Paused -> "Paused" to Color.Gray
        is GatewayConnection.Link.Down -> "Offline" to colors.danger
    }
    val account = conn?.http?.account
    Row(
        Modifier.directoryPanel().clickable(onClick = onClick).heightIn(min = 92.dp).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(painterResource(R.drawable.hq_app_icon), null, Modifier.size(46.dp).clip(RoundedCornerShape(11.dp)))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(account?.let { GatewayNaming.title(it) } ?: "No Gateway", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = HQColors.label, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(6.dp))
                Text(SettingsWords.accountLine(words, bots, version), style = HQType.footnote, color = HQColors.label2)
            }
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(24.dp))
    }
}

/** Settings › Models (per bot: the picker on top, SettingsBotScope): the main model, then its other model pages. */
@Composable
private fun ModelsPage(picker: @Composable () -> Unit, open: (SettingsRoute) -> Unit, onBack: () -> Unit, tileModel: String? = null) {
    SettingsPage("Models", onBack) {
        item(key = "scope") { picker() }
        group("main", footer = if (tileModel != null) "Models for the selected bot. Tile Model applies to all bots on this gateway." else "Models for the selected bot.") {
            NavRow("Main Model") { open(SettingsRoute.MainModel) }
            listOf(ConfigCatalog.contextWindow, ConfigCatalog.fallback, ConfigCatalog.auxiliary).forEach { p -> NavRow(p.title) { open(SettingsRoute.Config(p)) } }
            NavRow("Mixture of Agents") { open(SettingsRoute.Moa) }
            // [tile-models] Per gateway account, not per bot.
            if (tileModel != null) NavRow("Tile Model", tileModel) { open(SettingsRoute.TileModel) }
        }
    }
}

/** A Hermes section (Chat Behavior, Safety, …): its pages. */
@Composable
private fun ConfigSectionPage(id: String, picker: @Composable () -> Unit, open: (SettingsRoute) -> Unit, onBack: () -> Unit, model: AppModel? = null) {
    val section = ConfigCatalog.section(id) ?: return NotConnected(id, onBack)
    SettingsPage(section.title, onBack) {
        item(key = "scope") { picker() }
        group("pages") {
            section.pages.forEach { p -> NavRow(p.title) { open(SettingsRoute.Config(p)) } }
            if (id == "advanced") NavRow("Terminal Backend") { open(SettingsRoute.Terminal) }
            if (id == "workspace") NavRow("Sessions") { open(SettingsRoute.Sessions) }
            if (id == "browser") NavRow("Browser Use Cloud") { open(SettingsRoute.BrowserCloud) }
        }
        if (id == "workspace" && model != null) item(key = "tasks") { TasksSwitch.Group(model) }
    }
}

/** Settings › Voice until the Voice page is merged in. */
@Composable
fun VoicePlaceholder(onBack: () -> Unit) {
    SettingsPage("Voice", onBack) { item { SectionFooter("Voice settings open here.") } }
}

/** Settings search (upstream `SettingsSearchIndex`): page and field names, each with where it lives. */
internal object SettingsSearch {
    data class Hit(val label: String, val context: String, val route: SettingsRoute)

    private fun entries(gateway: Boolean): List<Hit> {
        val app = listOf(
            Hit("Appearance", "App", SettingsRoute.Appearance), Hit("Light or Dark", "App › Appearance", SettingsRoute.Appearance),
            Hit("Chat Text Size", "App › Appearance", SettingsRoute.ChatTextSize), Hit("Send with Enter", "App › Appearance", SettingsRoute.Appearance),
            Hit("Theme", "App › Appearance", SettingsRoute.Skins), Hit("UI Scale", "App › Appearance", SettingsRoute.Appearance),
            Hit("Density", "App › Appearance", SettingsRoute.Appearance), Hit("Working Ring", "App › Appearance", SettingsRoute.Appearance),
            Hit("Chats Under Bots", "App › Appearance", SettingsRoute.ChatsUnderBots), Hit("Reset Appearance", "App › Appearance", SettingsRoute.Appearance),
            Hit("Chat", "App", SettingsRoute.Chat), Hit("Tool Calls", "App › Chat", SettingsRoute.ToolCalls),
            Hit("Message Reactions", "App › Chat", SettingsRoute.Chat), Hit("Text Direction", "App › Chat", SettingsRoute.Chat),
            Hit("File Changes", "App › Chat", SettingsRoute.Chat), Hit("Greeting on Empty Chats", "App › Chat", SettingsRoute.Chat),
            Hit("Files Button in Chats", "App › Chat", SettingsRoute.Chat), Hit("Other Chats at the Top", "App › Chat", SettingsRoute.Chat),
            Hit("New Chat Asks for a Project", "App › Chat", SettingsRoute.Chat),
            Hit("Inline Embeds", "App › Chat", SettingsRoute.Chat), Hit("Largest Attachment", "App › Chat", SettingsRoute.Attachments),
            Hit("Chat Font", "App › Chat", SettingsRoute.Chat), Hit("File Browser", "App › Chat", SettingsRoute.Chat),
            Hit("In-App Tips", "App › Chat", SettingsRoute.Chat), Hit("Vibe Hearts", "App › Chat", SettingsRoute.Chat),
            Hit("Notifications", "App", SettingsRoute.Notifications), Hit("Sounds & Haptics", "App", SettingsRoute.Sounds),
            Hit("Completion Sound", "App › Sounds & Haptics", SettingsRoute.Sounds), Hit("Haptics", "App › Sounds & Haptics", SettingsRoute.Sounds),
            Hit("Power Saver", "App › Sounds & Haptics", SettingsRoute.Sounds), Hit("Device Access", "App", SettingsRoute.DeviceAccess),
            Hit("About", "Backup & About", SettingsRoute.About), Hit("Check for Updates", "About", SettingsRoute.About),
            Hit("Update Address", "About › Updates", SettingsRoute.About),
            Hit("Browser Use Cloud", "Tools & Workspace › Browser", SettingsRoute.BrowserCloud),
            Hit("Tasks", "Tools & Workspace › Workspace & Tasks", SettingsRoute.Section("workspace")),
            Hit("Send Performance Logs to Hermes", "About › Troubleshooting", SettingsRoute.About),
            Hit("Detailed Logging", "About › Troubleshooting", SettingsRoute.About),
            Hit(MARK_SLOW_MOMENT, "About › Troubleshooting", SettingsRoute.About),
            Hit("Chat Bubbles", "App › Appearance", SettingsRoute.ChatBubbles), Hit("Backgrounds", "App › Appearance", SettingsRoute.Backgrounds),
            Hit("Thinking Bar", "App › Appearance", SettingsRoute.Appearance), Hit("Message Bar", "App › Chat", SettingsRoute.Chat),
            Hit("Open Links In", "App › Chat", SettingsRoute.Chat), Hit("Swipe Left in a Bot’s Chat", "App › Chat", SettingsRoute.Chat),
            Hit("Send While Replying", "App › Chat", SettingsRoute.Chat), Hit("Remember Flash Setting", "App › Chat › Camera", SettingsRoute.Chat),
        )
        if (!gateway) return app
        val hermes = listOf(
            Hit("Gateway", "Settings", SettingsRoute.Gateway), Hit("Sign Out", "Gateway", SettingsRoute.Gateway),
            Hit(ProactivityApi.TITLE, "Bot Behavior", SettingsRoute.Proactivity), Hit("Models", "Models & Providers", SettingsRoute.Models),
            Hit("Main Model", "Models & Providers › Models", SettingsRoute.MainModel), Hit("Voice", "Bot Behavior", SettingsRoute.Voice),
            Hit("Capabilities", "Tools & Workspace", SettingsRoute.Capabilities), Hit("Skills", "Tools & Workspace › Capabilities", SettingsRoute.Capabilities),
            Hit("Terminal Backend", "Tools & Workspace › Advanced", SettingsRoute.Terminal), Hit("Default Project Folder", "Tools & Workspace › Workspace & Tasks", SettingsRoute.Sessions),
            Hit("Auto-Archive", "Tools & Workspace › Workspace & Tasks", SettingsRoute.Sessions), Hit("Providers", "Models & Providers", SettingsRoute.Providers),
            Hit("Keys", "Models & Providers", SettingsRoute.Keys), Hit("Billing", "Models & Providers", SettingsRoute.Billing),
            Hit("Plugin Updates", "Settings", SettingsRoute.PluginUpdates), Hit("Backup & Reset", "Backup & About", SettingsRoute.Backup),
            Hit("Export Settings", "Backup & Reset", SettingsRoute.Backup), Hit("Reset to Defaults", "Backup & Reset", SettingsRoute.Backup),
        )
        val sections = ConfigCatalog.sections.flatMap { s ->
            listOf(Hit(s.title, "Settings", SettingsRoute.Section(s.id))) + s.pages.flatMap { p ->
                listOf(Hit(p.title, s.title, SettingsRoute.Config(p))) +
                    p.keys.map { k -> Hit(ConfigCopy.labels[k] ?: ConfigRenderer.pretty(k.substringAfterLast('.')), "${s.title} › ${p.title}", SettingsRoute.Config(p)) }
            }
        }
        val models = listOf(ConfigCatalog.contextWindow, ConfigCatalog.fallback, ConfigCatalog.auxiliary)
            .map { Hit(it.title, "Models & Providers › Models", SettingsRoute.Config(it)) } +
            listOf(Hit("Mixture of Agents", "Models & Providers › Models", SettingsRoute.Moa), Hit("Tile Model", "Models & Providers › Models", SettingsRoute.TileModel),
            Hit("Favorites Wait for Models", "App › Chat", SettingsRoute.Chat), Hit("Clear Favorite & Recent Models", "App › Chat", SettingsRoute.Chat), Hit("Diagnostics", "About", SettingsRoute.Diagnostics),
                Hit("Tabs", "App › Appearance", SettingsRoute.TabOrder), Hit("App Icon", "App › Appearance", SettingsRoute.AppIcon),
                Hit("Reopen Last Chat on Launch", "App › Chat", SettingsRoute.Chat))
        return app + hermes + sections + models
    }

    fun find(query: String, gateway: Boolean): List<Hit> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        return entries(gateway).filter { it.label.lowercase().contains(q) }.distinctBy { it.label + it.context }
            .sortedBy { if (it.label.lowercase().startsWith(q)) 0 else 1 }.take(40)
    }
}
