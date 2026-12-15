package net.sitekings.hermeshq.ui.more

import net.sitekings.hermeshq.ui.pageColour
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.MoreState
import net.sitekings.hermeshq.more.PluginPagesMore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.heightIn
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.GatewaySubtitle
import net.sitekings.hermeshq.ui.kit.listCapsule
import net.sitekings.hermeshq.ui.kit.workspaceCard
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.LargeTitleHeader
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap

/** One More row (upstream `MoreRow`): where it goes, how it looks, and what search finds it by. */
data class HubRow(
    val id: String, val title: String, val icon: ImageVector, val tile: Color, val route: String,
    val value: String? = null, val badge: Int = 0, val keywords: List<String> = emptyList(),
)
data class HubSection(val id: String, val header: String?, val rows: List<HubRow>)

/** Website, GitHub and Discord under the last group (upstream `MoreLinksFooter`). */
object MoreLinks {
    const val WEBSITE = "https://gethermeshq.com"
    const val GITHUB = "https://github.com/dmkjr/hermes-hq-android"
    const val DISCORD = "https://discord.gg/KP9cDXD6ET"
}

/** Match iOS MorePages and PagesTabs group order, omitting unavailable gateway routes. */
fun hubSections(model: AppModel, toolRows: List<String>, st: MoreState.State, statusWords: String?, botNames: (String) -> String, visibleBots: Int): List<HubSection> {
    fun c(hex: Long) = Color(hex)
    val missing = st.missing
    fun g(s: String) = MoreGlyphs.of(s)
    val workspace = buildList {
        add(HubRow("quick-actions", "Favorites", g("star.fill"), c(0xFFFFB300), "favorites",
            keywords = listOf("favorites", "favourites", "quick actions", "shortcuts", "launcher", "quick access")))
        // Settings › Workspace & Tasks › Tasks off hides it.
        if ("tasks" !in missing) add(HubRow("tasks", "Tasks", g("checklist"), c(0xFFFF9F0A), "tasks", keywords = listOf("tasks", "to do", "todo", "reminders", "checklist", "list")))
        toolRows.forEach { r ->
            when (r) {
                net.sitekings.hermeshq.pages.ToolTabs.KANBAN -> add(HubRow("kanban", "Kanban", g("rectangle.split.3x1.fill"), c(0xFFFF9F0A), "kanban", keywords = listOf("board", "tasks", "cards")))
                // [settings] Tabs hidden in Settings › Appearance › Tabs.
                "bots" -> add(HubRow("bots", "Bots", g("person.2.fill"), c(0xFF007AFF), "bots", keywords = listOf("bots", "profiles")))
                "sessions" -> add(HubRow("sessions", "Sessions", g("bubble.left.and.bubble.right.fill"), c(0xFF34C759), "sessions", keywords = listOf("chats", "sessions")))
                "jobs" -> add(HubRow("jobs", "Jobs", g("calendar.badge.clock"), c(0xFFFF9500), "jobs", keywords = listOf("cron", "schedule", "jobs")))
                net.sitekings.hermeshq.pages.ToolTabs.ARTIFACTS -> add(HubRow("artifacts", "Artifacts", g("photo.on.rectangle"), c(0xFFFF375F), "artifacts", keywords = listOf("files", "images", "links")))
            }
        }
        add(HubRow("pinned", "Tiles", g("rectangle.3.group.fill"), c(0xFFFF8A00), "pinned", keywords = listOf("tiles", "pinned", "dashboard", "widgets", "pins")))
    }
    val files = buildList {
        if ("files" !in missing) add(HubRow("files", "Files", g("folder"), c(0xFF0A84FF), "files", keywords = listOf("files", "browse", "folder", "documents")))
        if ("review" !in missing) add(HubRow("review", "Changes", g("plus.forwardslash.minus"), c(0xFF30B94D), "review", keywords = listOf("review", "changes", "diff", "git")))
        add(HubRow("terminal", "Terminal", g("apple.terminal.fill"), c(0xFF48484A), "terminal",
            keywords = listOf("terminal", "shell", "command line", "console", "ssh", "bash", "zsh")))
    }
    val apps = buildList {
        add(HubRow("capabilities", "Capabilities", g("square.grid.2x2.fill"), c(0xFF0A84FF), "capabilities", keywords = listOf("capabilities", "skills", "tools", "toolsets")))
        add(HubRow("marketplace", "Marketplace", g("bag.fill"), c(0xFF34C759), "marketplace", keywords = listOf("marketplace", "store", "plugins", "skills", "install")))
        add(HubRow("connectors", "Connectors", g("powerplug.fill"), c(0xFFFF9F0A), "connectors", keywords = listOf("connectors", "mcp", "servers", "integrations")))
        add(HubRow("composio", "Composio", g("app.connected.to.app.below.fill"), c(0xFF30B0C7), "composio", keywords = listOf("composio", "connect apps", "apps", "gmail", "github", "slack")))
        if ("webhooks" !in missing) add(HubRow("webhooks", "Webhooks", g("arrow.triangle.turn.up.right.diamond.fill"), c(0xFFE5446D), "webhooks",
            keywords = listOf("webhooks", "hooks", "triggers", "events", "http")))
    }
    val insights = buildList {
        if ("command-center" !in missing) add(HubRow("command-center", "Status & Maintenance", g("gauge.with.dots.needle.67percent"), c(0xFF636366), "command-center",
            value = statusWords, keywords = listOf("command center", "system", "status", "maintenance", "logs", "doctor", "restart", "update")))
        if ("usage" !in missing) add(HubRow("usage", "Usage", g("chart.bar.fill"), c(0xFF0A84FF), "usage", keywords = listOf("usage", "tokens", "cost", "spend", "analytics")))
        if ("spawn-tree" !in missing) add(HubRow("spawn-tree", "Spawn Tree", g("point.3.connected.trianglepath.dotted"), c(0xFF00A2B8), "spawn-tree",
            keywords = listOf("subagents", "agents", "helpers", "delegation")))
        if ("star-map" !in missing) add(HubRow("star-map", "Star Map", g("sparkles"), c(0xFF8E5CD9), "star-map", keywords = listOf("memory", "graph", "skills", "learning")))
    }
    val plugins = PluginPagesMore.merge(st.pluginPages, model.roster.value.bots.filter { !it.meta.hidden }.let { b -> b.filter { it.isDefault } + b.filter { !it.isDefault } }.map { it.profile })
        .map { m ->
            HubRow("plugin-page.${m.page.name}", m.page.label, MoreGlyphs.lucide(net.sitekings.hermeshq.more.PluginPage.iconKey(m.page.icon)), c(PluginPagesMore.TILE),
                "plugin-page.${m.page.name}", value = PluginPagesMore.status(m, visibleBots, botNames), keywords = listOf(m.page.name))
        }
    val personal = buildList {
        add(HubRow("passwords", "Passwords", g("key.fill"), c(0xFF5E5CE6), "passwords", keywords = listOf("passwords", "logins", "vault", "keys", "1password", "bitwarden")))
        add(HubRow("shopping", "Shopping & Payments", g("bag.fill"), c(0xFF34C759), "shopping", keywords = listOf("shopping", "payments", "stripe", "link", "shop pay", "cards")))
    }
    val channels = buildList {
        if ("profiles" !in missing) add(HubRow("profiles", "Bot Profiles", g("person.crop.circle"), c(0xFF5E5CE6), "botProfiles",
            keywords = listOf("profiles", "soul", "bots", "personas", "agents")))
        if ("messaging" !in missing) add(HubRow("messaging", "Messaging", g("message.fill"), c(0xFF30B94D), "messaging",
            keywords = listOf("telegram", "discord", "slack", "platforms", "pairing", "whatsapp", "signal", "sms", "email", "channels", "gateway")))
        if ("import-sessions" !in missing) add(HubRow("import-sessions", "Import Sessions", g("square.and.arrow.down.on.square"), c(0xFFA2845E), "import-sessions",
            keywords = listOf("import", "claude", "codex", "conversation", "sessions", "history", "claude code", "chats")))
    }
    return listOf(
        HubSection("workspace", "Workspace", workspace),
        HubSection("files", "Files & Terminal", files),
        HubSection("channels", "Bots & Channels", channels),
        HubSection("apps", "Apps & Extensions", apps),
        HubSection(PluginPagesMore.HEADER, PluginPagesMore.HEADER, plugins),
        HubSection("insights", "Insights & Status", insights),
        HubSection("personal", "Personal", personal),
    ).filter { it.rows.isNotEmpty() }
}

/** More search: rows whose title or words hold the query, in More's order (upstream `MoreSearch`, Go To only). */
fun searchRows(sections: List<HubSection>, query: String): List<HubRow> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return emptyList()
    val all = sections.flatMap { it.rows } + HubRow("settings", "Settings", Icons.Filled.Settings, Color(0xFF8E8E93), "settings", keywords = listOf("settings", "preferences", "gateway"))
    val starts = all.filter { it.title.lowercase().startsWith(q) }
    val rest = all.filter { it !in starts && (it.title.lowercase().contains(q) || it.keywords.any { k -> k.contains(q) }) }
    return starts + rest
}

/** The More tab's root. */
@Composable
fun MoreHub(model: AppModel, toolRows: List<String>, open: (String) -> Unit) {
    val context = LocalContext.current
    val more = remember(model.phase.collectAsState().value) { MoreState.forModel(model) }
    LaunchedEffect(more) { more?.attach(context) }
    val st by (more?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(MoreState.State()) }).collectAsState()
    val roster by model.roster.collectAsState()
    val appUpdate = if (net.sitekings.hermeshq.update.AppUpdates.available.collectAsState().value != null) 1 else 0
    LaunchedEffect(roster.bots.size) { if (roster.bots.isNotEmpty()) more?.refresh(force = false) }
    val visible = roster.bots.count { !it.meta.hidden }
    val sections = hubSections(model, toolRows, st, more?.statusWords, { p -> model.ownerName(p) }, visible)
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    fun browse(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    BackHandler(enabled = searching) { searching = false; query = "" }
    val hubList = androidx.compose.foundation.lazy.rememberLazyListState()
    net.sitekings.hermeshq.ui.kit.GroupedColors {
    Column(Modifier.fillMaxSize().pageColour(MaterialTheme.colorScheme.background)) {
    if (searching) SearchBar(query, { query = it }) { searching = false; query = "" }
    else LargeTitleHeader("More", collapsed = net.sitekings.hermeshq.ui.kit.rememberTitleCollapsed(hubList), subtitle = { GatewaySubtitle(model) }) {
        Box(Modifier.heightIn(min = 44.dp).listCapsule().tap { open("edit-tabs") }.padding(horizontal = 16.dp), Alignment.Center) {
            Text("Edit Tabs", style = HQType.subheadline, color = HQColors.label, maxLines = 1)
        }
        Spacer(Modifier.width(10.dp))
        GlassCircleButton(Icons.Filled.Search, "Search More") { searching = true }
    }
    LazyColumn(Modifier.fillMaxSize(), state = hubList, verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 6.dp, bottom = TabBarClearance)) {
        if (searching) {
            val hits = searchRows(sections, query)
            if (query.isNotBlank()) item {
                if (hits.isEmpty()) PageState("No Results", "Nothing in More matches “${query.trim()}”.", Icons.Filled.Search)
                else HubCard(header = "Go To") {
                    hits.forEachIndexed { i, r ->
                        if (i > 0) RowDivider()
                        MoreRow(r.title, r.icon, r.tile, r.value, badge = r.badge) { open(r.route) }
                    }
                }
            }
            return@LazyColumn
        }
        item { AccountCard(model, st.reminders + appUpdate, st.update?.currentVersion, onGateway = { open("gateway") }, onSettings = { open("settings") }) }
        sections.forEach { s ->
            item(key = s.id) {
                HubCard(header = s.header) {
                    s.rows.forEachIndexed { i, r ->
                        if (i > 0) RowDivider()
                        MoreRow(r.title, r.icon, r.tile, r.value, badge = r.badge) { open(r.route) }
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 40.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                LinkPill("Website", Icons.Filled.Language) { browse(MoreLinks.WEBSITE) }
                LinkPill("GitHub", Icons.Filled.Code) { browse(MoreLinks.GITHUB) }
                LinkPill("Discord", Icons.Filled.Forum) { browse(MoreLinks.DISCORD) }
            }
        }
    }
    }
    }
}

@Composable
private fun HubCard(header: String?, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().workspaceCard().padding(horizontal = 6.dp, vertical = 4.dp)) {
        if (header != null) Text(header, style = HQType.footnote, color = HQColors.label2,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, top = 10.dp, bottom = 4.dp))
        content()
    }
}

@Composable
private fun SearchBar(query: String, onChange: (String) -> Unit, onCancel: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).height(44.dp).glass(CircleShape).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Search, null, tint = HQColors.label2, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text("Search More", style = HQType.body, color = HQColors.label3)
                BasicTextField(query, onChange, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label),
                    cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth().focusRequester(focus))
            }
        }
        Spacer(Modifier.width(12.dp))
        Text("Cancel", style = HQType.body, color = HQColors.tint, modifier = Modifier.tap(onClick = onCancel).padding(6.dp))
    }
}

/**
 * The account card (upstream `GatewayCardView` + the Settings row M2Wiring puts in the same "account" section): the
 * gateway's name with "● Connected · N Bots · Hermes x", then Settings with its red count, one card.
 */
@Composable
private fun AccountCard(model: AppModel, reminders: Int, version: String?, onGateway: () -> Unit, onSettings: () -> Unit) {
    val phase by model.phase.collectAsState()
    val account = (phase as? AppModel.Phase.SignedIn)?.account
    val link = model.connection?.link?.collectAsState()?.value
    val roster by model.roster.collectAsState()
    val dark = net.sitekings.hermeshq.ui.LocalHQDark.current
    val (state, dot) = when (link) {
        is net.sitekings.hermeshq.net.GatewayConnection.Link.Ready -> "Connected" to SysColors.green(dark)
        is net.sitekings.hermeshq.net.GatewayConnection.Link.Down -> "Offline" to HQColors.red
        net.sitekings.hermeshq.net.GatewayConnection.Link.Paused -> "Paused" to Color.Gray
        net.sitekings.hermeshq.net.GatewayConnection.Link.Connecting -> "Connecting…" to HQColors.orange
        else -> "Signed Out" to Color.Gray
    }
    val bots = roster.bots.size
    HubCard(header = null) {
        Row(Modifier.fillMaxWidth().tap(onClick = onGateway).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(net.sitekings.hermeshq.R.drawable.hq_app_icon), null,
                Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(account?.let { net.sitekings.hermeshq.settings.GatewayNaming.title(it) } ?: "Gateway", style = HQType.headline,
                    color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
                    Spacer(Modifier.width(6.dp))
                    Text(net.sitekings.hermeshq.settings.SettingsWords.accountLine(state, bots, version), style = HQType.caption1, color = HQColors.label2,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Icon(androidx.compose.material.icons.Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(24.dp))
        }
        RowDivider(78)
        MoreRow("Settings", Icons.Filled.Settings, Color(0xFF8E8E93), badge = reminders, onClick = onSettings)
    }
}

@Composable
private fun LinkPill(text: String, icon: ImageVector, onClick: () -> Unit) {
    Row(Modifier.height(40.dp).clip(CircleShape).background(HQColors.fill3).tap(onClick = onClick).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = HQColors.label2, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = HQColors.label2)
    }
}
