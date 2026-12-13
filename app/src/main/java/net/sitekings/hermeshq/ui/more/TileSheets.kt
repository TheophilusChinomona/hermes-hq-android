package net.sitekings.hermeshq.ui.more

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.more.TileChangeWords
import net.sitekings.hermeshq.more.TileDisk
import net.sitekings.hermeshq.more.TileIdeas
import net.sitekings.hermeshq.more.TileSchedule
import net.sitekings.hermeshq.more.TileVersion
import net.sitekings.hermeshq.more.TileVersionError
import net.sitekings.hermeshq.more.TileVersionFiles
import net.sitekings.hermeshq.more.TileVersionList
import net.sitekings.hermeshq.more.TileVersionStore
import net.sitekings.hermeshq.more.Tiles
import net.sitekings.hermeshq.settings.FieldRow
import net.sitekings.hermeshq.settings.PageNote
import net.sitekings.hermeshq.settings.SheetPage
import net.sitekings.hermeshq.settings.group
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.kit.ActivitySpinner
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQChip
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

/** What New Tile hands back. */
data class NewTileRequest(val bot: Bot, val what: String, val size: Tiles.Size, val schedule: TileSchedule, val page: String)

/**
 * New Tile (upstream `NewTileView`): what it should show, the bot that makes it, ideas fitting that bot while the field
 * is empty, and its size, updates and page. Make hands it to the bot; the tile pins itself when it's ready.
 */
@Composable
fun NewTileSheet(bots: List<Bot>, pages: List<Tiles.Page>, page: String, onCancel: () -> Unit, onMake: (NewTileRequest) -> Unit) {
    var what by remember { mutableStateOf("") }
    var bot by remember { mutableStateOf(bots.firstOrNull { it.isDefault } ?: bots.firstOrNull()) }
    var size by remember { mutableStateOf(Tiles.Size.SMALL) }
    var schedule by remember { mutableStateOf<TileSchedule>(TileSchedule.Auto) }
    var pageId by remember { mutableStateOf(page) }
    var allIdeas by remember { mutableStateOf(false) }
    val canMake = what.isNotBlank() && bot != null
    SheetPage("New Tile", "Cancel", onCancel, trailing = "Make", trailingEnabled = canMake, onTrailing = {
        bot?.let { onMake(NewTileRequest(it, what.trim(), size, schedule, pageId)) }
    }) {
        group(header = "On the Tile", footer = "The bot makes a live tile that fits any size and keeps it up to date. It pins itself here when it’s ready.") {
            FieldRow(what, { what = it }, "What should it show?", singleLine = false, minLines = 2)
        }
        group(header = "Made By", footer = "Pick a bot that can reach the data, for example one signed in to your mail or calendar.") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                bots.forEach { b ->
                    HQChip(b.name, b.profile == bot?.profile, leading = { HeadView(Head.forBot(b), 26.dp) }) { bot = b }
                }
            }
        }
        if (what.isBlank()) {
            val all = TileIdeas.ranked(listOfNotNull(bot?.name, bot?.role))
            val shown = if (allIdeas) all else all.take(TileIdeas.FIRST)
            group(header = "Ideas", dividerStart = 52.dp) {
                shown.forEach { idea ->
                    Row(Modifier.fillMaxWidth().tap { what = idea.words }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.AutoAwesome, null, tint = HQColors.tint, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(16.dp))
                        Text(idea.words, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                        if (idea.matched) Text("Fit", style = HQType.caption2.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tintText,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(HQColors.tint.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
                if (!allIdeas) Row(Modifier.fillMaxWidth().tap { allIdeas = true }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.MoreHoriz, null, tint = HQColors.tint, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(16.dp))
                    Text("More Ideas", style = HQType.body, color = HQColors.tintText)
                }
            }
        }
        group(header = "Layout & Updates") {
            PickerRow("Size", size.title, Tiles.Size.entries.map { it.title }, Tiles.Size.entries.indexOf(size)) { size = Tiles.Size.entries[it] }
            val choices = TileSchedule.all
            PickerRow("Updates", schedule.title, choices.map { it.title }, choices.indexOf(schedule)) { schedule = choices[it] }
            if (pages.size > 1) PickerRow("Page", pages.firstOrNull { it.id == pageId }?.name ?: "Main", pages.map { it.name }, pages.indexOfFirst { it.id == pageId }) { pageId = pages[it].id }
        }
    }
}

/** A form's picker row: its title, the choice in grey, and the choices in a menu. */
@Composable
private fun PickerRow(title: String, value: String, options: List<String>, selected: Int, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().tap { open = true }.padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
            Text(value, style = HQType.body, color = HQColors.label2)
        }
        HQMenu(open, { open = false }, modifier = Modifier.align(Alignment.TopEnd)) {
            options.forEachIndexed { i, o -> HQMenuItem(o, checked = i == selected) { open = false; onPick(i) } }
        }
    }
}

enum class ChangeTileMode { CHANGE, DUPLICATE }

/**
 * Change Tile and Duplicate Tile (upstream `ChangeTileSheet`): the tile's name, bot and updates on top, a field that grows
 * and the quick changes, which add their words to it and take them out again.
 */
@Composable
fun ChangeTileSheet(name: String, botName: String, status: String?, mode: ChangeTileMode, initialWhat: String, onCancel: () -> Unit, onSend: (String) -> Unit) {
    var what by remember { mutableStateOf(initialWhat) }
    val change = mode == ChangeTileMode.CHANGE
    SheetPage(if (change) "Change Tile" else "Duplicate Tile", "Cancel", onCancel, trailing = if (change) "Change" else "Duplicate",
        trailingEnabled = what.isNotBlank(), onTrailing = { onSend(what.trim()) }) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 12.dp)) {
                Text(name, style = HQType.headline, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (change) "Changed by $botName" else "Based on this tile · made by $botName", style = HQType.footnote, color = HQColors.label2)
                if (!status.isNullOrEmpty()) Text(status, style = HQType.footnote, color = HQColors.label2)
            }
        }
        group(
            header = if (change) "What Should Change?" else "How Should the New Tile Differ?",
            footer = if (change) "$botName changes it in a new chat. The tile stays where it is and shows it’s being changed, then it’s drawn again when it’s done."
            else "$botName copies this tile’s style into a new tile in a separate chat. The original tile stays untouched.",
        ) {
            FieldRow(what, { what = it }, if (change) "For example: make it a bar chart and add last month" else "For example: show expenses instead of revenue",
                singleLine = false, minLines = 3)
        }
        item {
            Column(Modifier.fillMaxWidth()) {
                net.sitekings.hermeshq.ui.kit.SectionHeader("Quick Changes")
                FlowChips(TileChangeWords.quick.map { it.label to TileChangeWords.contains(what, it.words) }) { i ->
                    what = TileChangeWords.toggling(TileChangeWords.quick[i].words, what)
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FlowChips(chips: List<Pair<String, Boolean>>, onTap: (Int) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        chips.forEachIndexed { i, (label, on) -> HQChip(label, on) { onTap(i) } }
    }
}

/**
 * Versions (upstream `TileVersionsSheet`): newest first, each with a picture of its page and how it came to be; the one
 * that shows is marked. Roll Back (to an older one) asks first; Restore (a newer one) doesn't.
 */
@Composable
fun TileVersionsSheet(
    name: String,
    botName: String?,
    path: String,
    disk: TileDisk,
    writable: Boolean,
    onDone: () -> Unit,
    onRolledBack: (TileVersion) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val store = remember(path) { TileVersionStore(disk, path) }
    var list by remember { mutableStateOf<TileVersionList?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<TileVersion?>(null) }
    var failed by remember { mutableStateOf<Pair<String, String>?>(null) }
    var viewing by remember { mutableStateOf<TileVersion?>(null) }
    LaunchedEffect(tick) {
        error = null
        list = try {
            // Opening Versions keeps what shows now when it isn't a version yet.
            if (writable) store.note(TileVersion.Kind.OUTSIDE, null) else store.list()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = TileVersionError.words(e); null }
    }
    fun put(v: TileVersion) {
        busy = true
        scope.launch {
            try { list = store.rollBack(v.number); onRolledBack(v) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { failed = "Couldn’t Put Version ${v.number} Back" to TileVersionError.words(e) }
            busy = false
        }
    }
    viewing?.let { v ->
        var html by remember(v.number) { mutableStateOf<String?>(null) }
        LaunchedEffect(v.number) { html = runCatching { disk.read(TileVersionFiles.path(v, path)) }.getOrNull() ?: "" }
        SheetPage(v.title, "Back", { viewing = null }) {
            item {
                Box(Modifier.fillMaxWidth().padding(16.dp).aspectRatio(1f).clip(RoundedCornerShape(22.dp)).background(HQColors.fill3)) {
                    html?.let { TilePageView(it, live = false, modifier = Modifier.fillMaxWidth().aspectRatio(1f), inGrid = true) }
                        ?: ActivitySpinner(Modifier.align(Alignment.Center))
                }
            }
            item { PageNote(v.words) }
        }
        return
    }
    SheetPage("Versions", "Done", onDone, below = {
        Text(name, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp).padding(bottom = 4.dp))
    }) {
        val l = list
        when {
            error != null -> item {
                PageState("Couldn’t Read This Tile’s Versions", error, retry = { tick++ })
            }
            l == null -> item { PageState("Reading versions…", spinner = true) }
            else -> {
                val versions = l.newestFirst
                group(dividerStart = 16.dp) {
                    versions.forEach { v ->
                        val current = v.number == l.current
                        Row(Modifier.fillMaxWidth().tap { viewing = v }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(v.title, style = HQType.body.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label)
                                    if (current) {
                                        Spacer(Modifier.width(8.dp))
                                        Text("Current", style = HQType.caption2.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tintText,
                                            modifier = Modifier.clip(RoundedCornerShape(50)).background(HQColors.tint.copy(alpha = 0.12f)).padding(horizontal = 7.dp, vertical = 2.dp))
                                    }
                                }
                                Text(v.words, style = HQType.footnote, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(net.sitekings.hermeshq.pages.jobs.JobWords.relativeDateTime(java.time.Instant.ofEpochMilli((v.at * 1000).toLong())),
                                    style = HQType.caption2, color = HQColors.label3)
                            }
                            if (current) Icon(Icons.Filled.CheckCircle, null, tint = HQColors.tint, modifier = Modifier.size(22.dp))
                            else if (writable) {
                                val back = v.number < l.current
                                Text(if (back) "Roll Back" else "Restore", style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (busy) HQColors.label3 else HQColors.tintText,
                                    modifier = Modifier.clip(RoundedCornerShape(50)).background(HQColors.fill3)
                                        .tap { if (!busy) { if (back) asking = v else put(v) } }.padding(horizontal = 12.dp, vertical = 6.dp))
                            }
                        }
                    }
                }
                item { PageNote(versionsFooter(versions.size, writable, botName)) }
            }
        }
    }
    asking?.let { v ->
        HQAlertDialog(
            onDismissRequest = { asking = null },
            title = { Text("Roll Back to This Version?") },
            text = { Text("$name goes back to how Version ${v.number} looked. The newer versions stay here, so you can restore them.") },
            confirmButton = { HQAlertButton({ asking = null; put(v) }) { Text("Roll Back", color = HQColors.tintText, fontWeight = FontWeight.SemiBold) } },
            dismissButton = { HQAlertButton({ asking = null }) { Text("Cancel") } },
        )
    }
    failed?.let { (title, words) ->
        HQAlertDialog(onDismissRequest = { failed = null }, title = { Text(title) }, text = { Text(words) },
            confirmButton = { HQAlertButton({ failed = null }) { Text("OK", color = HQColors.tintText, fontWeight = FontWeight.SemiBold) } })
    }
}

/** Versions' footer (upstream `TileVersionsSheet.footer`). */
fun versionsFooter(count: Int, writable: Boolean, botName: String?): String {
    var words = if (count == 1) "This is the only version so far. Each change makes a new one, and the ones before stay here."
    else "Tap a version to see it full size. Rolling back puts that version on the tile; the others stay here."
    if (writable && count > 1 && botName != null) words += " If a job keeps this tile up to date, $botName makes sure it keeps the version you chose."
    if (!writable) words += " This gateway is read-only, so versions can’t be rolled back from here."
    return words
}
