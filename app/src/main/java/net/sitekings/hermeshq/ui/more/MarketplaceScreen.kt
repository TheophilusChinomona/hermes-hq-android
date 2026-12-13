package net.sitekings.hermeshq.ui.more

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.Marketplace
import net.sitekings.hermeshq.more.MarketplaceApi
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.net.HttpBase
import net.sitekings.hermeshq.settings.bots.CapabilitiesApi
import net.sitekings.hermeshq.settings.bots.OfficialSkill
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

/**
 * More › Marketplace (upstream `Marketplace.swift`, `PluginCatalogPages.swift`): Hermes' reviewed plugins from the
 * public catalog, and the official skills the bot's gateway offers. Install always asks first, naming the bot.
 */
@Composable
fun MarketplaceScreen(model: AppModel, onBack: () -> Unit) {
    val conn = model.connection
    if (conn == null) { MorePage("Marketplace", onBack) { PageState("Not Connected", "Marketplace opens once this gateway is connected.") }; return }
    val roster by model.roster.collectAsState()
    val bots = roster.bots.filter { !it.meta.hidden }.let { b -> b.filter { it.isDefault } + b.filter { !it.isDefault } }
    var profile by remember { mutableStateOf(bots.firstOrNull()?.profile ?: "default") }
    val api = remember(conn) { MarketplaceApi(conn, HttpBase.client) }
    var segment by remember { mutableStateOf(0) }
    var catalog by remember { mutableStateOf<List<Marketplace.Entry>?>(null) }
    var catalogError by remember { mutableStateOf<String?>(null) }
    var installed by remember(profile) { mutableStateOf<Set<String>>(emptySet()) }
    var skills by remember(profile) { mutableStateOf<List<OfficialSkill>?>(null) }
    var skillsError by remember(profile) { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var shelf by remember { mutableStateOf<Marketplace.Category?>(null) }
    var open by remember { mutableStateOf<Marketplace.Entry?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<MoreDialog?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(tick) {
        catalogError = null
        try { catalog = api.catalog() } catch (e: CancellationException) { throw e } catch (e: Exception) { catalogError = MoreWire.reason(e) }
    }
    LaunchedEffect(profile, tick) {
        installed = try { api.installed(profile) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptySet() }
        skillsError = null
        try { skills = CapabilitiesApi(conn, profile).official() } catch (e: CancellationException) { throw e } catch (e: Exception) { skillsError = MoreWire.reason(e) }
    }
    fun confirmInstall(e: Marketplace.Entry) {
        val bot = model.ownerName(profile)
        dialog = MoreDialog("Install ${e.title} on $bot?",
            listOfNotNull("Hermes downloads the version Nous reviewed and turns it on for $bot.", e.disclosure).joinToString("\n\n"), "Install") {
            busy = e.name
            scope.launch {
                try {
                    val note = api.install(e, profile)
                    installed = installed + e.name
                    dialog = MoreDialog("${e.title} Installed", note ?: "It’s on for $bot.")
                } catch (x: CancellationException) { throw x } catch (x: Exception) {
                    dialog = MoreDialog("Couldn’t Install ${e.title}", MoreWire.reason(x))
                }
                busy = null
            }
        }
    }
    fun confirmSkill(s: OfficialSkill) {
        val bot = model.ownerName(profile)
        dialog = MoreDialog("Install ${s.name} on $bot?", "Hermes installs this official skill from its skills hub for $bot.", "Install") {
            busy = s.identifier
            scope.launch {
                try {
                    val fail = CapabilitiesApi(conn, profile).runHub(true, s.identifier)
                    if (fail == null) { tick++; dialog = MoreDialog("${s.name} Installed", "$bot can use it in new chats.") }
                    else dialog = MoreDialog("Couldn’t Install ${s.name}", fail)
                } catch (x: CancellationException) { throw x } catch (x: Exception) {
                    dialog = MoreDialog("Couldn’t Install ${s.name}", MoreWire.reason(x))
                }
                busy = null
            }
        }
    }

    open?.let { e ->
        BackHandler { open = null }
        PluginPage(model, e, profile, e.name in installed, busy == e.name, { open = null }) { confirmInstall(e) }
        dialog?.let { MoreConfirm(it) { dialog = null } }
        return
    }

    MorePage("Marketplace", onBack) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            if (bots.size > 1) item { BotPickerCard(model, bots.map { it.profile }, profile) { profile = it } }
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainer).padding(3.dp)) {
                    listOf("Plugins", "Skills").forEachIndexed { i, label ->
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(50)).background(if (segment == i) MaterialTheme.colorScheme.surface else Color.Transparent)
                            .tap { segment = i }.padding(vertical = 8.dp), Alignment.Center) {
                            Text(label, style = HQType.subheadline.copy(fontWeight = if (segment == i) FontWeight.SemiBold else FontWeight.Normal), color = HQColors.label)
                        }
                    }
                }
            }
            item { MoreSearchField(query) { query = it } }
            if (segment == 0) {
                item {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (listOf<Marketplace.Category?>(null) + Marketplace.Category.entries).forEach { c ->
                            val on = shelf == c
                            Text(c?.title ?: "All", style = HQType.subheadline, color = if (on) Color.White else HQColors.label,
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) HQColors.tint else MaterialTheme.colorScheme.surfaceContainer)
                                    .tap { shelf = c }.padding(horizontal = 14.dp, vertical = 7.dp))
                        }
                    }
                }
                val list = catalog
                when {
                    list == null && catalogError != null -> item { FailedState("Can’t Load the Marketplace", "Marketplace", catalogError!!) { tick++ } }
                    list == null -> item { PageState("Loading…", spinner = true) }
                    else -> {
                        val shown = Marketplace.search(list.filter { shelf == null || it.category == shelf }, query).take(200)
                        if (shown.isEmpty()) item { PageState("No Results", "No plugin matches “${query.trim()}”.") }
                        else item {
                            MoreGroup(header = shelf?.title ?: if (query.isBlank()) "Most Starred" else "Results", footer = shelf?.blurb) {
                                shown.forEachIndexed { i, e ->
                                    if (i > 0) RowDivider(66)
                                    PluginRow(e, e.name in installed) { open = e }
                                }
                            }
                        }
                    }
                }
            } else {
                val list = skills
                when {
                    list == null && skillsError != null -> item { FailedState("Can’t Load Skills", "Marketplace", skillsError!!) { tick++ } }
                    list == null -> item { PageState("Loading…", spinner = true) }
                    list.isEmpty() -> item { PageState("No Official Skills", "This Hermes has no skills hub to install from.") }
                    else -> {
                        val q = query.trim().lowercase()
                        val shown = list.filter { q.isEmpty() || it.name.lowercase().contains(q) || it.description.lowercase().contains(q) }
                        item {
                            MoreGroup(header = "Official Skills") {
                                shown.forEachIndexed { i, s ->
                                    if (i > 0) RowDivider(66)
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        IconTile(Icons.Filled.AutoAwesome, Color(0xFF5E5CE6))
                                        Spacer(Modifier.width(14.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(s.name, style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (s.description.isNotBlank()) Text(Marketplace.firstSentence(s.description), style = HQType.footnote, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        if (s.installed) Text("Installed", style = HQType.footnote, color = HQColors.label2)
                                        else SmallButton(if (busy == s.identifier) "Installing…" else "Install", HQColors.tint, enabled = busy == null) { confirmSkill(s) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    dialog?.let { MoreConfirm(it) { dialog = null } }
}

private fun categoryTile(c: Marketplace.Category): Pair<androidx.compose.ui.graphics.vector.ImageVector, Color> = when (c) {
    Marketplace.Category.MEMORY -> MoreGlyphs.of("brain") to Color(0xFFAF52DE)
    Marketplace.Category.TOOLS -> MoreGlyphs.of("wrench.and.screwdriver") to Color(0xFF0A84FF)
    Marketplace.Category.MODELS -> MoreGlyphs.of("cpu") to Color(0xFF5E5CE6)
    Marketplace.Category.WEB -> MoreGlyphs.of("globe") to Color(0xFF30B0C7)
    Marketplace.Category.VOICE -> MoreGlyphs.of("waveform") to Color(0xFFFF375F)
    Marketplace.Category.PLATFORM -> MoreGlyphs.of("message.fill") to Color(0xFF30B94D)
    Marketplace.Category.AUTOMATION -> MoreGlyphs.of("clock") to Color(0xFFFF9F0A)
    Marketplace.Category.GENERAL -> Icons.Filled.Extension to Color(0xFF8E8E93)
    Marketplace.Category.DESKTOP -> MoreGlyphs.of("macwindow") to Color(0xFF636366)
}

@Composable
private fun PluginRow(e: Marketplace.Entry, installed: Boolean, onClick: () -> Unit) {
    val (icon, color) = categoryTile(e.category)
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon, color)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(e.title, style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                e.tierWord?.let { Spacer(Modifier.width(6.dp)); Pill(it, HQColors.tint) }
            }
            Text(e.summary, style = HQType.footnote, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        if (installed) Text("Installed", style = HQType.footnote, color = HQColors.label2)
        else e.stars?.let { s ->
            Icon(Icons.Filled.Star, null, tint = HQColors.label3, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(2.dp))
            Text(Marketplace.starWords(s), style = HQType.footnote, color = HQColors.label2)
        }
    }
}

@Composable
private fun PluginPage(model: AppModel, e: Marketplace.Entry, profile: String, installed: Boolean, busy: Boolean, onBack: () -> Unit, install: () -> Unit) {
    val context = LocalContext.current
    val dark = LocalHQDark.current
    val (icon, color) = categoryTile(e.category)
    MorePage(e.title, onBack) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconTile(icon, color)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.title, style = HQType.title2, color = HQColors.label)
                        Text(listOfNotNull(e.maintainer.ifEmpty { null }, e.tierWord, e.stars?.let { "★ " + Marketplace.starWords(it) }).joinToString(" · "), style = HQType.footnote, color = HQColors.label2)
                    }
                }
            }
            item {
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    if (installed) GlassTextButton("Installed on ${model.ownerName(profile)}", tint = SysColors.green(dark)) {}
                    else GlassTextButton(if (busy) "Installing…" else "Install on ${model.ownerName(profile)}", bold = true, tint = HQColors.tint) { if (!busy) install() }
                }
            }
            item { MoreGroup(header = "About") { Text(e.about, style = HQType.body, color = HQColors.label, modifier = Modifier.padding(16.dp)) } }
            e.disclosure?.let { d -> item { MoreGroup(header = "What It Sends and Runs") { Text(d, style = HQType.body, color = HQColors.label, modifier = Modifier.padding(16.dp)) } } }
            item {
                MoreGroup(header = "Details") {
                    FactRow("Kind", e.category.title)
                    e.version.takeIf { it.isNotEmpty() }?.let { RowDivider(16); FactRow("Version", it) }
                    e.hermesWords?.let { RowDivider(16); FactRow("Hermes", it) }
                    e.platformWords?.let { RowDivider(16); FactRow("Runs On", it) }
                    if (e.providesTools.isNotEmpty()) { RowDivider(16); FactRow("Tools", e.providesTools.joinToString(", ")) }
                    if (e.requiresEnv.isNotEmpty()) { RowDivider(16); FactRow("Needs", e.requiresEnv.joinToString(", "), mono = true) }
                    if (e.sha.isNotEmpty()) { RowDivider(16); FactRow("Reviewed Commit", e.sha.take(12), mono = true) }
                }
            }
            item {
                MoreGroup {
                    ActionRow("View in the Hermes Marketplace") { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(e.pageUrl))) } }
                    e.docsUrl?.let { u -> RowDivider(16); ActionRow("Documentation") { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) } } }
                }
            }
        }
    }
}

