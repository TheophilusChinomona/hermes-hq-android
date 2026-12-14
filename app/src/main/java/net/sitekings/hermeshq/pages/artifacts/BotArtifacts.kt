package net.sitekings.hermeshq.pages.artifacts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.TilesApi
import net.sitekings.hermeshq.more.Tiles
import net.sitekings.hermeshq.settings.NavRow
import net.sitekings.hermeshq.settings.RowIcon
import net.sitekings.hermeshq.settings.SectionHeader
import net.sitekings.hermeshq.settings.SettingsColors
import net.sitekings.hermeshq.settings.SettingsGroup
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/**
 * Bot Info › Artifacts (upstream `BotArtifactsModel` / `BotArtifactsSection`, App/Pages/Artifacts/BotArtifactsSection.swift):
 * the bot's pins first (On Tiles), its newest pages and pictures as a grid of small pictures, its newest files and
 * links as rows, then All Artifacts, which opens Artifacts for this bot alone. Read from the Artifacts index this app
 * run already keeps.
 */
object BotArtifacts {
    /** Three rows of three. */
    const val GRID_LIMIT = 9
    /** The newest files and links. */
    const val ROW_LIMIT = 5
    const val FIND_TITLE = "Artifacts"
    fun findBody(botName: String) = "Pages, pictures, files and links from $botName’s chats"

    /** A web page the bot made: an HTML file. */
    fun isPage(r: ArtifactRecord) = r.kind == ArtifactKind.FILE && ArtifactWords.extension(r.value) in setOf("html", "htm")

    /** The bot's own artifacts out of every one found, newest first, each once. */
    fun forBot(all: List<ArtifactRecord>, profile: String): List<ArtifactRecord> =
        all.filter { (it.profile ?: "default") == profile }.sortedByDescending { it.timestamp }

    /** The bot's pins, in the order the document keeps them. */
    fun pinsFor(pins: List<Tiles.Pin>, profile: String): List<Tiles.Pin> = pins.filter { it.profile == profile }

    /** What is on Tiles shows once, under On Tiles, not again under Pages & Pictures or Files & Links. */
    fun unpinned(records: List<ArtifactRecord>, pins: List<Tiles.Pin>): List<ArtifactRecord> {
        val on = pins.map { it.id }.toSet()
        return records.filter { ArtifactPinning.key(it) !in on }
    }

    /** The pages and pictures for the grid, newest first. */
    fun visual(unpinned: List<ArtifactRecord>): List<ArtifactRecord> =
        unpinned.filter { it.kind == ArtifactKind.IMAGE || isPage(it) }.take(GRID_LIMIT)

    /** The newest files and links. */
    fun others(unpinned: List<ArtifactRecord>): List<ArtifactRecord> =
        unpinned.filter { it.kind != ArtifactKind.IMAGE && !isPage(it) }.take(ROW_LIMIT)

    /** The spoken kind of a tile (upstream `kindWord`). */
    fun kindWord(r: ArtifactRecord) = if (isPage(r)) "Page" else when (r.kind) { ArtifactKind.IMAGE -> "Image"; ArtifactKind.LINK -> "Link"; ArtifactKind.FILE -> "File" }
}

/** What Bot Info's Artifacts tab shows. */
class BotArtifactsView(val records: List<ArtifactRecord>, val pins: List<Tiles.Pin>, val loaded: Boolean, val store: ArtifactsStore? = null) {
    val unpinned get() = BotArtifacts.unpinned(records, pins)
    val visual get() = BotArtifacts.visual(unpinned)
    val others get() = BotArtifacts.others(unpinned)
    /** Nothing from this bot's chats yet, and no pins: the tab offers to find them. */
    val empty get() = loaded && records.isEmpty() && pins.isEmpty()
}

/** The bot's artifacts and pins for Bot Info, read while [active] (the tab is showing). */
@Composable
fun rememberBotArtifacts(model: AppModel, profile: String, active: Boolean): BotArtifactsView {
    val http = model.connection?.http ?: return BotArtifactsView(emptyList(), emptyList(), loaded = false)
    val store = remember(http) { ArtifactsStore.forGateway(http, model.scope) }
    val state by store.state.collectAsState()
    val roster by model.roster.collectAsState()
    val tilesApi = remember(model) { TilesApi(model) }
    var pins by remember(http.account.key) { mutableStateOf<List<Tiles.Pin>>(emptyList()) }
    LaunchedEffect(active, tilesApi) { if (active) runCatching { tilesApi.load() }.onSuccess { pins = it.pins } }
    // The whole roster is listed, as Artifacts does: a pass over one bot alone would drop the others' entries.
    LaunchedEffect(active, store) { if (active) store.refresh(roster.bots.map { it.profile }, model::ownerName) }
    return BotArtifactsView(BotArtifacts.forBot(state.all, profile), BotArtifacts.pinsFor(pins, profile), state.loaded, store)
}

/** The tab's sections. [name] is the bot's name; [store] draws the pictures. */
@Composable
fun BotArtifactsTab(
    view: BotArtifactsView, botName: String, open: (ArtifactRecord) -> Unit, seeAll: () -> Unit,
) {
    val store = view.store
    if (view.empty) {
        SettingsGroup {
            NavRow(BotArtifacts.FIND_TITLE, help = BotArtifacts.findBody(botName), onClick = seeAll)
        }
        return
    }
    if (view.pins.isNotEmpty()) {
        SectionHeader("On Tiles")
        Tiles(store, view.pins.map { ArtifactPinning.asRecord(it).copy(label = it.name) }, open)
    }
    if (view.visual.isNotEmpty()) {
        SectionHeader("Pages & Pictures")
        Tiles(store, view.visual, open)
    }
    if (view.others.isNotEmpty()) {
        SectionHeader("Files & Links")
        SettingsGroup(dividerStart = 59.dp) {
            for (r in view.others) {
                NavRow(
                    r.label, help = ArtifactWords.subtitle(r.sessionTitle, r.timestamp), icon = RowIcon(glyph(r)), chevron = false,
                ) { open(r) }
            }
        }
    }
    SettingsGroup {
        if (view.loaded) NavRow("All Artifacts", view.records.size.toString(), onClick = seeAll)
        else Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), Alignment.Center) { net.sitekings.hermeshq.ui.kit.ActivitySpinner() }
    }
}

/** Three across, as upstream's grid on a phone. */
@Composable
private fun Tiles(store: ArtifactsStore?, records: List<ArtifactRecord>, open: (ArtifactRecord) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (line in records.chunked(3)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (r in line) Box(Modifier.weight(1f)) { Tile(store, r, open) }
                repeat(3 - line.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Tile(store: ArtifactsStore?, r: ArtifactRecord, open: (ArtifactRecord) -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Column(
        Modifier.clickable { open(r) }.semantics { contentDescription = "${BotArtifacts.kindWord(r)}, ${r.label}" },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).background(HQColors.fill3).border(BorderStroke(0.5.dp, HQColors.separator), shape),
            Alignment.Center,
        ) {
            when {
                r.kind == ArtifactKind.IMAGE && store != null && !r.value.startsWith("http") -> ImageTile(store, r, Modifier.fillMaxWidth()) { open(r) }
                BotArtifacts.isPage(r) -> Icon(Icons.Outlined.Public, null, tint = HQColors.label3, modifier = Modifier.padding(4.dp))
                else -> Icon(glyph(r), null, tint = HQColors.label3)
            }
        }
        Text(r.label, style = HQType.caption2, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
    }
}
