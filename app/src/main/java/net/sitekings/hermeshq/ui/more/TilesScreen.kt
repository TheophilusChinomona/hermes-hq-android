package net.sitekings.hermeshq.ui.more

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Web
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.chat.attachments.MediaLoader
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.more.GatewayTileDisk
import net.sitekings.hermeshq.more.LiveTileRules
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.MoreWorkspaceApi
import net.sitekings.hermeshq.more.MoreWorkspaceRoot
import net.sitekings.hermeshq.more.TileAsks
import net.sitekings.hermeshq.more.TileHead
import net.sitekings.hermeshq.more.TileJobs
import net.sitekings.hermeshq.more.TileMaker
import net.sitekings.hermeshq.more.TileMakers
import net.sitekings.hermeshq.more.TileVersion
import net.sitekings.hermeshq.more.Tiles
import net.sitekings.hermeshq.more.TilesApi
import net.sitekings.hermeshq.pages.jobs.CronJob
import net.sitekings.hermeshq.pages.jobs.JobsApi
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.attachments.MediaIntents
import net.sitekings.hermeshq.ui.kit.ActivitySpinner
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQContextMenuBox
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQSubmenu
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.combinedTap
import net.sitekings.hermeshq.ui.kit.tap
import java.io.File

/** A page tile's page as last read, and what its head says. */
private data class TilePage(val html: String, val head: TileHead.Head)

/** A live tile's ask, waiting for the person to say Send. */
private data class TileAsk(val pin: Tiles.Pin, val prompt: String, val answer: (Boolean, String?) -> Unit)

private data class TileChange(val pin: Tiles.Pin, val mode: ChangeTileMode, val what: String = "")

/**
 * More › Tiles (upstream `PinnedView` / Dashboard): the pins the owner's devices keep in sync, a page at a time, packed
 * as Home Screen widgets. [tiles-v2] New Tile has a bot make one; a page tile's menu changes it, duplicates it, shows
 * its versions, its updates and its own chat; pages that ask to run live do, three at a time, with the iOS bridge.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun TilesScreen(model: AppModel, onBack: () -> Unit, openChat: (String, String, String) -> Unit) {
    val http = model.connection?.http
    if (http == null) { MorePage("Tiles", onBack) { PageState("Not Connected", "Tiles show once this gateway is connected.") }; return }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember(model) { TilesApi(model) }
    val jobsApi = remember(http) { JobsApi(http) }
    val media = remember(http) { MediaLoader(http, File(context.cacheDir, "more-tiles")) }
    val bots = model.roster.collectAsState().value.bots
    val working by TileMakers.working.collectAsState()
    var doc by remember { mutableStateOf<Tiles.Doc?>(null) }
    /** [tile-models] Updates › Model › Other Model…: the tile and job whose own model is being chosen. */
    var otherModel by remember { mutableStateOf<Pair<Tiles.Pin, CronJob>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf(Tiles.MAIN) }
    var open by remember { mutableStateOf<Tiles.Pin?>(null) }
    var dialog by remember { mutableStateOf<MoreDialog?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var newTile by remember { mutableStateOf(false) }
    var change by remember { mutableStateOf<TileChange?>(null) }
    var versions by remember { mutableStateOf<Tiles.Pin?>(null) }
    var hud by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var offer by remember { mutableStateOf<TileMakers.Outcome.Offer?>(null) }
    var asking by remember { mutableStateOf<TileAsk?>(null) }
    var jobs by remember { mutableStateOf<List<CronJob>?>(null) }
    val pages = remember { mutableStateMapOf<String, TilePage>() }
    val reads = remember { mutableStateMapOf<String, Int>() }
    val lastAsk = remember { HashMap<String, Long>() }

    LaunchedEffect(tick) {
        error = null
        try { doc = api.load() } catch (e: CancellationException) { throw e } catch (e: Exception) { error = MoreWire.reason(e) }
        jobs = runCatching { jobsApi.list("all") }.getOrNull()
        // [tile-models] A tile's job that drifted from Settings › Tile Model (or its own pick) is changed once.
        val pins = doc?.pins; val read = jobs; val account = model.connection?.http?.account?.key
        if (pins != null && read != null && account != null &&
            net.sitekings.hermeshq.models.TileModelSync.quiet(account, net.sitekings.hermeshq.models.TileModelSettings(context, account), jobsApi, pins, read)) {
            jobs = runCatching { jobsApi.list("all") }.getOrNull() ?: read
        }
    }
    LaunchedEffect(Unit) {
        TileMakers.outcomes.collect { o ->
            when (o) {
                is TileMakers.Outcome.Hud -> hud = o.words to o.failed
                is TileMakers.Outcome.Offer -> offer = o
                is TileMakers.Outcome.Redraw -> { o.pinId?.let { reads[it] = (reads[it] ?: 0) + 1 }; tick++ }
            }
        }
    }
    LaunchedEffect(hud) { if (hud != null) { delay(2_200); hud = null } }
    // [tile-widgets] A widget's tap on a tile: it opens over Tiles once the pins are in.
    val widgetLink by net.sitekings.hermeshq.widgets.TileWidgetRoute.pending.collectAsState()
    LaunchedEffect(doc, widgetLink) {
        val pins = doc?.pins ?: return@LaunchedEffect
        if (widgetLink?.link !is net.sitekings.hermeshq.widgets.WidgetLink.Tile) return@LaunchedEffect
        val account = (model.phase.value as? AppModel.Phase.SignedIn)?.account?.key
        net.sitekings.hermeshq.widgets.TileWidgetRoute.pinFor(pins, account)?.let { open = it }
    }

    fun botOf(profile: String): Bot? = bots.firstOrNull { it.profile == profile }
    fun botName(profile: String) = botOf(profile)?.name ?: profile
    fun nameOf(pin: Tiles.Pin) = pin.title?.takeIf { it.isNotEmpty() } ?: pages[pin.id]?.head?.title ?: pin.name
    fun jobOf(pin: Tiles.Pin): CronJob? {
        val path = pin.gatewayPath ?: return null
        return TileJobs.match(path, pin.profile, pin.jobId ?: pages[pin.id]?.head?.jobId, jobs ?: return null)
    }
    fun redraw(pin: Tiles.Pin) { reads[pin.id] = (reads[pin.id] ?: 0) + 1 }

    // A live tile's ask: refused, busy or too soon is said to the page; otherwise the person is asked first.
    fun ask(pin: Tiles.Pin, prompt: String, answer: (Boolean, String?) -> Unit) {
        LiveTileRules.refusal(prompt)?.let { answer(false, it); return }
        if (TileMakers.workingOn(pin.id) != null || asking != null) { answer(false, "busy"); return }
        scope.launch {
            val wait = (lastAsk[pin.id] ?: 0L) + LiveTileRules.INTENT_GAP_MS - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            lastAsk[pin.id] = System.currentTimeMillis()
            asking = TileAsk(pin, prompt.trim(), answer)
        }
    }

    fun rolledBack(pin: Tiles.Pin, v: TileVersion) {
        val name = nameOf(pin)
        hud = "$name Is on ${v.title}" to false
        redraw(pin)
        scope.launch {
            runCatching { TileMakers.notePin(model, pin.id, mapOf("version" to JsonPrimitive(v.number))) }
            val path = pin.gatewayPath ?: return@launch
            // A job keeps it up to date: its bot makes the job keep this version.
            if (jobOf(pin) != null) TileMakers.act(model, pin, path, name, botName(pin.profile), "its updates follow ${v.title}",
                TileAsks.rolledBackPrompt(path, name, v.number))
            tick++
        }
    }

    fun updateJob(job: CronJob, words: String, work: suspend () -> Unit) {
        scope.launch {
            try { work(); hud = words to false; tick++ } catch (e: CancellationException) { throw e } catch (e: Exception) { hud = "Couldn’t Change Updates" to true }
        }
    }

    /** [tile-models] The tile's own model (null: the tile default), kept and put on its job at once. */
    fun setTileModel(job: CronJob, pick: net.sitekings.hermeshq.models.TileModelPick?) {
        val account = model.connection?.http?.account?.key ?: return
        val settings = net.sitekings.hermeshq.models.TileModelSettings(context, account)
        settings.setOverride(pick, job.key)
        scope.launch {
            when (val o = net.sitekings.hermeshq.models.TileModelSync.reconcile(job, account, settings, jobsApi, force = true)) {
                is net.sitekings.hermeshq.models.TileModelSync.Outcome.Failed -> hud = "Couldn’t Change the Model" to true
                else -> { hud = (if (o == net.sitekings.hermeshq.models.TileModelSync.Outcome.Changed) "Model Changed" else "Model Unchanged") to false; tick++ }
            }
        }
    }

    open?.let { pin ->
        TileViewer(http, media, pin, nameOf(pin), { open = null }, openChat, live = pages[pin.id]?.head?.live == true,
            onAsk = { p, a -> ask(pin, p, a) })
        asking?.let { AskDialog(it, botName(it.pin.profile)) { send -> asking = null; if (send) deliver(model, it, nameOf(it.pin), botName(it.pin.profile)) else it.answer(false, "declined") } }
        return
    }

    Box(Modifier.fillMaxSize()) {
        MorePage("Tiles", onBack, actions = {
            GlassCircleButton(Icons.Filled.Refresh, "Reload") { pages.keys.forEach { reads[it] = (reads[it] ?: 0) + 1 }; tick++ }
            if (bots.isNotEmpty()) GlassCircleButton(Icons.Filled.Add, "New Tile") { newTile = true }
        }) {
            val d = doc
            val making = working.filter { it.work is TileMaker.Work.New }
            when {
                d == null && error != null -> FailedState("Can’t Load Tiles", "Tiles", error!!) { tick++ }
                d == null -> PageState("Loading…", spinner = true)
                d.pins.isEmpty() && making.isEmpty() -> PageState("No Tiles", "Pin a page, picture, file or link from Artifacts or a chat, or have a bot make a tile.", Icons.Filled.PushPin,
                    extra = if (bots.isNotEmpty()) ({ Spacer(Modifier.size(12.dp)); GlassTextButton("New Tile", bold = true, tint = HQColors.tint) { newTile = true } }) else null)
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                    if (d.pages.size > 1) item {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            d.pages.forEach { p ->
                                val on = p.id == page
                                Box(Modifier.clip(RoundedCornerShape(50)).background(if (on) HQColors.tint else MaterialTheme.colorScheme.surfaceContainer)
                                    .tap { page = p.id }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                                    Text(p.name, style = HQType.subheadline, color = if (on) Color.White else HQColors.label)
                                }
                            }
                        }
                    }
                    making.forEach { maker -> item(key = "making-${maker.id}") { MakingRow(maker, botName(maker.profile), { maker.storedId?.let { openChat(it, maker.profile, "New Chat") } }) { maker.cancel() } } }
                    item {
                        val shown = d.pins.filter { Tiles.pageOf(it, d.pages) == page }
                        val live = shown.filter { pages[it.id]?.head?.live == true }.take(LiveTileRules.LIMIT).map { it.id }.toSet()
                        if (shown.isEmpty()) NoteRow("Nothing is pinned to this page.")
                        else TileGrid(shown) { pin, modifier ->
                            HQContextMenuBox(menuFor == pin.id, { menuFor = null }, title = nameOf(pin), modifier = modifier, row = {
                                Tile(pin, nameOf(pin), media, http, pages, reads[pin.id] ?: 0, pin.id in live, working.firstOrNull { it.pinId == pin.id }, botName(pin.profile),
                                    Modifier.fillMaxSize(), open = { open = pin }, hold = { menuFor = pin.id }, ask = { p, a -> ask(pin, p, a) })
                            }) {
                                val close = { menuFor = null }
                                val maker = working.firstOrNull { it.pinId == pin.id }
                                HQMenuItem("Open", if (pin.isPage) Icons.Filled.Web else Icons.AutoMirrored.Filled.OpenInNew) { close(); open = pin }
                                if (pin.isPage && (pin.sessionId.isNotEmpty() || maker != null)) {
                                    HQMenuItem("Open Chat", Icons.Filled.Forum) {
                                        close()
                                        val stored = maker?.storedId ?: pin.sessionId
                                        if (stored.isNotEmpty()) openChat(stored, pin.profile, pin.sessionTitle.ifEmpty { "New Chat" })
                                    }
                                } else if (pin.sessionId.isNotEmpty()) HQMenuItem("Show in Chat", Icons.Filled.Dashboard) { close(); openChat(pin.sessionId, pin.profile, pin.sessionTitle) }
                                if (pin.isPage && pin.gatewayPath != null) {
                                    HQMenuDivider()
                                    UpdatesMenu(pin, nameOf(pin), botName(pin.profile), jobs, jobOf(pin), close,
                                        keep = { f ->
                                            TileMakers.act(model, pin, pin.gatewayPath!!, nameOf(pin), botName(pin.profile), "keep it updated ${f.short}",
                                                TileJobs.schedulePrompt(pin.gatewayPath!!, nameOf(pin), f))
                                        },
                                        often = { job, f -> updateJob(job, "Updates ${f.title}") { jobsApi.update(job, buildJsonObject { put("schedule", f.cron) }) } },
                                        now = { job ->
                                            hud = "Updating…" to false
                                            scope.launch {
                                                try { jobsApi.runNow(job); redraw(pin); tick++ } catch (e: CancellationException) { throw e } catch (e: Exception) { hud = "Couldn’t Update" to true }
                                            }
                                        },
                                        pause = { job, p -> updateJob(job, if (p) "Updates Paused" else "Updates Resumed") { jobsApi.setPaused(job, p) } },
                                        fix = { job -> change = TileChange(pin, ChangeTileMode.CHANGE, TileJobs.fixPrefill(job.lastError)) },
                                        modelMenu = { job -> TileModelMenu(model, pin.profile, model.connection?.http?.account?.key, job, botName(pin.profile), botOf(pin.profile)?.model, close,
                                            onOther = { otherModel = pin to job }) { pick -> setTileModel(job, pick) } },
                                    )
                                    if (maker?.isChange == true) HQMenuItem("Changing…", Icons.Filled.AutoFixHigh) { close(); maker.storedId?.let { openChat(it, pin.profile, "New Chat") } }
                                    else HQMenuItem("Change…", Icons.Filled.AutoFixHigh, enabled = botOf(pin.profile) != null) { close(); change = TileChange(pin, ChangeTileMode.CHANGE) }
                                    HQMenuItem("Duplicate…", Icons.Filled.ContentCopy, enabled = botOf(pin.profile) != null) { close(); change = TileChange(pin, ChangeTileMode.DUPLICATE) }
                                    HQMenuItem("Versions", Icons.Filled.Layers, value = pin.version?.let { "Version $it" }) { close(); versions = pin }
                                    if (maker != null) HQMenuItem("Stop Updating", Icons.Filled.StopCircle, destructive = true) { close(); maker.cancel() }
                                }
                                HQMenuDivider()
                                HQMenuItem("Unpin", Icons.Filled.PushPin) {
                                    close()
                                    scope.launch {
                                        try { api.unpin(pin.id); tick++ } catch (e: CancellationException) { throw e } catch (e: Exception) {
                                            dialog = MoreDialog("Couldn’t Unpin", MoreWire.reason(e))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        hud?.let { (words, failed) ->
            Row(Modifier.align(Alignment.Center).clip(RoundedCornerShape(22.dp)).background(HQColors.glass).padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(if (failed) Icons.Filled.WarningAmber else Icons.Filled.PushPin, null, tint = if (failed) HQColors.orange else HQColors.tint, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(words, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label)
            }
        }
    }

    dialog?.let { MoreConfirm(it) { dialog = null } }
    asking?.let { AskDialog(it, botName(it.pin.profile)) { send -> asking = null; if (send) deliver(model, it, nameOf(it.pin), botName(it.pin.profile)) else it.answer(false, "declined") } }
    offer?.let { o ->
        HQAlertDialog(
            onDismissRequest = { offer = null },
            title = { Text(o.title) }, text = { Text(o.words) },
            confirmButton = {
                Column {
                    HQAlertButton({ offer = null; o.storedId?.let { openChat(it, o.profile, "New Chat") } }) { Text("Open Chat", color = HQColors.tintText, fontWeight = FontWeight.SemiBold) }
                    o.retry?.let { r -> HQAlertButton({ offer = null; r() }) { Text("Try Again", color = HQColors.tintText) } }
                }
            },
            dismissButton = { HQAlertButton({ offer = null }) { Text("Not Now") } },
        )
    }
    otherModel?.let { (pin, job) ->
        val account = http.account.key
        HQSheet({ otherModel = null }) {
            net.sitekings.hermeshq.settings.TileModelChooserSheet(model, pin.profile, botName(pin.profile),
                remember(job.key) { net.sitekings.hermeshq.models.TileModelSettings(context, account).override(job.key) }, onClose = { otherModel = null }) { pick ->
                otherModel = null
                setTileModel(job, pick)
            }
        }
    }
    if (newTile) HQSheet({ newTile = false }) {
        NewTileSheet(bots, doc?.pages ?: emptyList(), page, { newTile = false }) { r ->
            newTile = false
            TileMakers.start(model, r.bot.profile, r.bot.name, r.what, r.size.takeIf { it != Tiles.Size.SMALL }, r.schedule, r.page)
            hud = "${r.bot.name} is making your tile" to false
        }
    }
    change?.let { c ->
        val pin = c.pin
        val path = pin.gatewayPath
        HQSheet({ change = null }) {
            ChangeTileSheet(nameOf(pin), botName(pin.profile), jobOf(pin)?.let { TileJobs.status(it) }, c.mode, c.what, { change = null }) { words ->
                change = null
                if (path == null) return@ChangeTileSheet
                if (c.mode == ChangeTileMode.CHANGE) {
                    TileMakers.change(model, pin, path, nameOf(pin), botName(pin.profile), words)
                    hud = "${botName(pin.profile)} is changing your tile" to false
                } else {
                    TileMakers.start(model, pin.profile, botName(pin.profile), words, pin.size.takeIf { it != Tiles.Size.SMALL }, net.sitekings.hermeshq.more.TileSchedule.Auto, Tiles.pageOf(pin, doc?.pages ?: emptyList()),
                        prompt = TileJobs.duplicatePrompt(path, nameOf(pin), words, pin.size.takeIf { it != Tiles.Size.SMALL }))
                    hud = "${botName(pin.profile)} is making your tile" to false
                }
            }
        }
    }
    versions?.let { pin ->
        val path = pin.gatewayPath
        if (path != null) HQSheet({ versions = null }) {
            TileVersionsSheet(nameOf(pin), botOf(pin.profile)?.name, path, remember(pin.id) { GatewayTileDisk(http, pin.profile) }, writable = true,
                onDone = { versions = null }) { v -> rolledBack(pin, v) }
        }
    }
}

/** The ask goes to the tile's bot, hidden, as its button's turn; the tile says "Updating…" while it works. */
private fun deliver(model: AppModel, a: TileAsk, name: String, botName: String) {
    val path = a.pin.gatewayPath
    if (path == null || TileMakers.workingOn(a.pin.id) != null) { a.answer(false, "busy"); return }
    TileMakers.act(model, a.pin, path, name, botName, a.prompt, TileAsks.actionPrompt(path, name, a.prompt))
    a.answer(true, null)
}

@Composable
private fun AskDialog(a: TileAsk, botName: String, done: (Boolean) -> Unit) {
    val who = a.pin.profile.takeIf { it.isNotEmpty() && it != "default" } ?: "the bot"
    val label = a.pin.label.ifEmpty { "This tile" }
    HQAlertDialog(
        onDismissRequest = { done(false) },
        title = { Text("Send Message to $who?") },
        text = { Text("“$label” wants to send this message:\n\n${a.prompt}") },
        confirmButton = { HQAlertButton({ done(true) }) { Text("Send", color = HQColors.tintText, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { HQAlertButton({ done(false) }) { Text("Cancel") } },
    )
}

/** A tile's Updates: Keep Updated… when no job rewrites it, else how often, Update Now, Pause, and a failed update's fix. */
@Composable
private fun UpdatesMenu(
    pin: Tiles.Pin, name: String, botName: String, jobs: List<CronJob>?, job: CronJob?, close: () -> Unit,
    keep: (TileJobs.Frequency) -> Unit, often: (CronJob, TileJobs.Frequency) -> Unit, now: (CronJob) -> Unit,
    pause: (CronJob, Boolean) -> Unit, fix: (CronJob) -> Unit,
    modelMenu: (@Composable (CronJob) -> Unit)? = null,
) {
    when {
        jobs == null -> HQMenuItem("Couldn’t Read Updates", Icons.Filled.Schedule, enabled = false) {}
        job == null -> HQSubmenu("Keep Updated…", Icons.Filled.Schedule) {
            TileJobs.frequencies.forEach { f -> HQMenuItem(f.title) { close(); keep(f) } }
        }
        else -> HQSubmenu("Updates", Icons.Filled.History, subtitle = TileJobs.status(job)) {
            val current = TileJobs.frequency(job)
            HQSubmenu("How Often", Icons.Filled.Schedule, value = TileJobs.howOften(job)) {
                TileJobs.frequencies.forEach { f -> HQMenuItem(f.title, checked = f == current) { close(); if (f != current) often(job, f) } }
            }
            val failed = TileJobs.failed(job)
            HQMenuItem(if (failed) "Retry Now" else "Update Now", Icons.Filled.Refresh) { close(); now(job) }
            val paused = TileJobs.isPaused(job)
            HQMenuItem(if (paused) "Resume Updates" else "Pause Updates", if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause) { close(); pause(job, !paused) }
            modelMenu?.invoke(job)
            if (failed) {
                HQMenuItem("Last Update Failed", Icons.Filled.WarningAmber, enabled = false, subtitle = job.lastError?.lineSequence()?.firstOrNull()) {}
                HQMenuItem("Fix with $botName…", Icons.Filled.Build) { close(); fix(job) }
            }
        }
    }
}

/**
 * [tile-models] A tile's Updates › Model (upstream TileModelSync.shortList): Use Tile Default, then the account's
 * starred and recent models; a pick is this tile's own model, put on its job at once.
 */
@Composable
private fun TileModelMenu(model: AppModel, profile: String, account: String?, job: CronJob, botName: String, botModel: String?, close: () -> Unit, onOther: () -> Unit,
                          onPick: (net.sitekings.hermeshq.models.TileModelPick?) -> Unit) {
    if (account == null || net.sitekings.hermeshq.models.TileModels.isScriptOnly(job)) return
    val context = LocalContext.current
    val settings = remember(account) { net.sitekings.hermeshq.models.TileModelSettings(context, account) }
    val prefs = remember(account) { net.sitekings.hermeshq.models.ModelPrefs.get(context, account) }
    val own = settings.override(job.key)
    // With nothing starred or recent, the bot's own catalog fills the list (read once, kept ten minutes).
    val recents = prefs.recents.map { net.sitekings.hermeshq.models.TileModelPick.of(it.provider, it.id) }
    var catalog by remember(account, profile) { mutableStateOf<List<net.sitekings.hermeshq.models.TileModelPick>>(emptyList()) }
    val conn = model.connection
    if (prefs.favorites.isEmpty() && recents.isEmpty()) LaunchedEffect(account, profile, conn) {
        conn ?: return@LaunchedEffect
        catalog = net.sitekings.hermeshq.models.TileModelSync.catalogFallback(account, profile) {
            net.sitekings.hermeshq.settings.SettingsApi(conn, profile.takeIf { it.isNotEmpty() && it != "default" }).modelOptions()
        }
    }
    val list = net.sitekings.hermeshq.models.TileModels.shortList(prefs.favorites, recents, catalog, own)
    HQSubmenu("Model", Icons.Filled.AutoFixHigh, subtitle = net.sitekings.hermeshq.models.TileModels.modelSubtitle(job, botName, botModel)) {
        HQMenuItem(net.sitekings.hermeshq.models.TileModels.useDefaultTitle(settings.defaultModel, botName, botModel), checked = own == null) { close(); if (own != null) onPick(null) }
        list.forEach { p -> HQMenuItem(net.sitekings.hermeshq.models.TileModels.name(p), subtitle = p.provider.ifEmpty { null }, checked = own == p) { close(); if (own != p) onPick(p) } }
        HQMenuDivider()
        HQMenuItem("Other Model…", Icons.Filled.MoreHoriz) { close(); onOther() }
    }
}

/** A New Tile the bot is making: its words, how far it is, Stop; a tap opens its chat. */
@Composable
private fun MakingRow(maker: TileMaker, botName: String, open: () -> Unit, stop: () -> Unit) {
    val status by maker.status.collectAsState()
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
        .tap(onClick = open).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        ActivitySpinner(Modifier.size(22.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(maker.title, style = HQType.body, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("$botName · $status", style = HQType.footnote, color = HQColors.label2, maxLines = 1)
        }
        Text("Stop", style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.red,
            modifier = Modifier.clip(RoundedCornerShape(50)).tap(onClick = stop).padding(horizontal = 10.dp, vertical = 6.dp))
    }
}

@Composable
private fun TileGrid(pins: List<Tiles.Pin>, cell: @Composable (Tiles.Pin, Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        val columns = if (maxWidth >= 600.dp) 4 else 2
        val gap = 12.dp
        val size = (maxWidth - gap * (columns - 1)) / columns
        val (cells, rows) = Tiles.place(pins.map { it.size.columns to it.size.rows }, columns)
        Box(Modifier.fillMaxWidth().height(if (rows == 0) 0.dp else size * rows + gap * (rows - 1))) {
            pins.forEachIndexed { i, pin ->
                val c = cells[i]
                cell(pin, Modifier.offset(x = (size + gap) * c.column, y = (size + gap) * c.row)
                    .size(size * c.columns + gap * (c.columns - 1), size * c.rows + gap * (c.rows - 1)))
            }
        }
    }
}

@Composable
private fun Tile(
    pin: Tiles.Pin, name: String, media: MediaLoader, http: net.sitekings.hermeshq.net.GatewayHttp, pages: MutableMap<String, TilePage>, read: Int,
    live: Boolean, maker: TileMaker?, botName: String, modifier: Modifier, open: () -> Unit, hold: () -> Unit, ask: (String, (Boolean, String?) -> Unit) -> Unit,
) {
    var picture by remember(pin.id) { mutableStateOf<Bitmap?>(null) }
    var again by remember(pin.id) { mutableIntStateOf(0) }
    val path = pin.gatewayPath
    LaunchedEffect(pin.id, read, again) {
        try {
            when {
                path == null -> Unit
                pin.kind == Tiles.Kind.IMAGE -> picture = media.image(pin.profile, path, pin.sessionId.ifEmpty { null }, 600)
                pin.isPage -> GatewayTileDisk(http, pin.profile).read(path)?.let { pages[pin.id] = TilePage(it, TileHead.head(it)) }
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* the tile keeps its icon */ }
    }
    val shown = pages[pin.id]
    // `<meta name="hq-tile-refresh">`: read again while it shows.
    LaunchedEffect(pin.id, shown?.head?.refreshSeconds) {
        val every = shown?.head?.refreshSeconds ?: return@LaunchedEffect
        while (true) { delay(every * 1000L); again++ }
    }
    Box(modifier.clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) {
        when {
            shown != null -> {
                TilePageView(shown.html, live = live, modifier = Modifier.fillMaxSize(), inGrid = true, onAsk = ask, onRefresh = { again++ }, onOpen = open, onHold = hold)
                // A page that doesn't run: the tile itself takes taps and holds.
                if (!live) Box(Modifier.fillMaxSize().combinedTap(onClick = open, onLongClick = hold))
            }
            else -> {
                Box(Modifier.fillMaxSize().combinedTap(onClick = open, onLongClick = hold)) {
                    picture?.let { Image(it.asImageBitmap(), name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                    if (picture == null) Icon(when {
                        pin.kind == Tiles.Kind.LINK -> Icons.Filled.Link
                        pin.kind == Tiles.Kind.IMAGE -> Icons.Filled.Image
                        pin.isPage -> Icons.Filled.Web
                        else -> Icons.AutoMirrored.Filled.InsertDriveFile
                    }, null, tint = HQColors.tint, modifier = Modifier.align(Alignment.Center).size(34.dp))
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color.Black.copy(alpha = if (picture != null) 0.45f else 0f)).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(name, style = HQType.footnote, color = if (picture != null) Color.White else HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        // Its bot at work on it: the tile says so until it's drawn again.
        if (maker != null) Column(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).combinedTap(onClick = {}, onLongClick = hold),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            ActivitySpinner(Modifier.size(24.dp), color = Color.White, strokeWidth = 2.dp)
            Spacer(Modifier.height(8.dp))
            Text(if (maker.acting) "Updating…" else "$botName is changing it…", style = HQType.footnote, color = Color.White, maxLines = 2)
        }
    }
}

/** A pin opened: a picture, a page (live when it asks to be), text, or a link handed to the browser. */
@Composable
private fun TileViewer(
    http: net.sitekings.hermeshq.net.GatewayHttp, media: MediaLoader, pin: Tiles.Pin, name: String, onBack: () -> Unit,
    openChat: (String, String, String) -> Unit, live: Boolean, onAsk: (String, (Boolean, String?) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember(pin.profile) { MoreWorkspaceApi(http, pin.profile) }
    var text by remember { mutableStateOf<String?>(null) }
    var truncated by remember { mutableStateOf<MoreWorkspaceApi.Text?>(null) }
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var again by remember { mutableIntStateOf(0) }
    val path = pin.gatewayPath
    BackHandler(onBack = onBack)
    LaunchedEffect(pin.id, again) {
        try {
            when {
                path == null -> Unit
                pin.kind == Tiles.Kind.IMAGE -> picture = media.image(pin.profile, path, pin.sessionId.ifEmpty { null }, 1600)
                pin.isPage -> text = GatewayTileDisk(http, pin.profile).read(path) ?: ""
                MoreWorkspaceRoot.opening(path) == MoreWorkspaceRoot.Opening.TEXT -> truncated = api.readText(path)
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = MoreWire.reason(e) }
    }
    fun openOut() {
        if (path == null) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(pin.value))) }; return }
        scope.launch {
            try { MediaIntents.open(context, media.namedFile(pin.profile, path, pin.sessionId.ifEmpty { null }, pin.label), pin.label) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { error = MoreWire.reason(e) }
        }
    }
    MorePage(name, onBack, actions = {
        if (pin.sessionId.isNotEmpty()) GlassCircleButton(Icons.Filled.Forum, if (pin.isPage) "Open Chat" else "Show in Chat") { openChat(pin.sessionId, pin.profile, pin.sessionTitle.ifEmpty { "New Chat" }) }
        GlassCircleButton(Icons.AutoMirrored.Filled.OpenInNew, "Open In…") { openOut() }
    }) {
        when {
            error != null -> FailedState("Can’t Open This Tile", "Tiles", error!!) { error = null; openOut() }
            path == null -> PageState(name, pin.value, Icons.Filled.Language, extra = { Spacer(Modifier.size(12.dp)); GlassTextButton("Open Link", bold = true, tint = HQColors.tint) { openOut() } })
            pin.kind == Tiles.Kind.IMAGE -> picture?.let { Image(it.asImageBitmap(), name, Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.FillWidth) }
                ?: PageState("Loading…", spinner = true)
            pin.isPage -> text?.let { t -> TilePageView(t, live = live, modifier = Modifier.fillMaxSize(), onAsk = onAsk, onRefresh = { again++ }) }
                ?: PageState("Loading…", spinner = true)
            MoreWorkspaceRoot.opening(path) == MoreWorkspaceRoot.Opening.TEXT -> truncated?.let { t ->
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, TabBarClearance)) {
                    if (t.truncated) item { Text(MoreWorkspaceRoot.truncatedNotice(t.byteSize), style = HQType.footnote, color = HQColors.label2) }
                    item { Text(t.text, style = HQType.footnote.copy(fontFamily = FontFamily.Monospace), color = HQColors.label) }
                }
            } ?: PageState("Loading…", spinner = true)
            else -> PageState(name, "Open it in another app on this phone.", Icons.AutoMirrored.Filled.InsertDriveFile,
                extra = { Spacer(Modifier.size(12.dp)); GlassTextButton("Open In…", bold = true, tint = HQColors.tint) { openOut() } })
        }
    }
}
