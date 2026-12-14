package net.sitekings.hermeshq.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.models.TileModelPick
import net.sitekings.hermeshq.models.TileModelSettings
import net.sitekings.hermeshq.models.TileModelSync
import net.sitekings.hermeshq.models.TileModels
import net.sitekings.hermeshq.more.TileActivitySummary
import net.sitekings.hermeshq.more.TilesApi
import net.sitekings.hermeshq.pages.jobs.CronJob
import net.sitekings.hermeshq.pages.jobs.JobsApi
import net.sitekings.hermeshq.ui.kit.ActivitySpinner
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/**
 * Settings › Models › Tile Model (upstream TileModelPage): the model the tiles' jobs run (Default Model) and the one they
 * fall back to (Fallback Model), each "each bot's own" until one is picked. Kept per gateway account (settings sync
 * carries them to the owner's other devices), and put on every tile's job at once (`TileModelSync.reconcileAll`).
 * [tiles-v2] Tile Activity: how many tiles' jobs run and about how many model runs a day, with Pause / Resume All.
 */
@Composable
internal fun TileModelPage(model: AppModel, api: SettingsApi, onBack: () -> Unit) {
    val conn = model.connection ?: return NotConnected("Tile Model", onBack)
    val account = conn.http.account.key
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember(account) { TileModelSettings(context, account) }
    val jobsApi = remember(conn) { JobsApi(conn.http) }
    var chosen by remember(account) { mutableStateOf(settings.defaultModel) }
    var fallback by remember(account) { mutableStateOf(settings.fallbackModel) }
    var providers by remember { mutableStateOf<List<ProviderOption>?>(null) }
    var applying by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var choosing by remember { mutableStateOf<Boolean?>(null) } // true: the fallback, false: the default
    var activity by remember { mutableStateOf<TileActivitySummary?>(null) }
    var togglingAll by remember { mutableStateOf(false) }

    fun providerName(slug: String) = providers?.firstOrNull { it.slug.equals(slug, ignoreCase = true) }?.name ?: slug

    /** The tiles' jobs now, each once. */
    suspend fun tileJobs(): List<CronJob> = TileModelSync.tileJobs(TilesApi(model).load().pins, jobsApi.list("all"))

    suspend fun loadActivity() {
        activity = try { TileActivitySummary.summarize(tileJobs()) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }

    LaunchedEffect(api) {
        providers = runCatching { api.modelOptions() }.getOrNull()
        loadActivity()
    }

    /** Every tile's job, at once. */
    fun apply() {
        applying = true; status = null
        scope.launch {
            try {
                val pins = TilesApi(model).load().pins
                val jobs = jobsApi.list("all")
                val (changed, failed) = TileModelSync.reconcileAll(account, settings, jobsApi, pins, jobs)
                status = TileModels.appliedWords(changed, failed) to failed.isNotEmpty()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                status = "Couldn’t update your tiles. ${SettingsApi.errorText(e)}" to true
            } finally { applying = false }
            loadActivity()
        }
    }

    /** Pause All Tile Updates, or Resume All: each tile's job that isn't already so. */
    fun toggleAll(pause: Boolean) {
        togglingAll = true
        scope.launch {
            try {
                var failed = 0
                for (job in TileActivitySummary.toToggle(tileJobs(), pause)) {
                    try { jobsApi.setPaused(job, pause) } catch (e: CancellationException) { throw e } catch (e: Exception) { failed++ }
                }
                status = if (failed == 0) null else "Couldn’t ${if (pause) "pause" else "resume"} ${if (failed == 1) "1 tile" else "$failed tiles"}." to true
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                status = "Couldn’t ${if (pause) "pause" else "resume"} your tiles. ${SettingsApi.errorText(e)}" to true
            } finally { togglingAll = false }
            loadActivity()
        }
    }

    choosing?.let { isFallback ->
        BackHandler { choosing = null }
        val current = if (isFallback) fallback else chosen
        TileModelChooser(
            title = if (isFallback) "Fallback Model" else "Default Model",
            note = if (isFallback) "Tried when a tile’s picked model fails." else "Every tile’s job runs this unless the tile has its own.",
            providers = providers, current = current, onBack = { choosing = null },
        ) { pick ->
            choosing = null
            if (pick == current) return@TileModelChooser
            if (isFallback) { fallback = pick; settings.fallbackModel = pick } else { chosen = pick; settings.defaultModel = pick }
            apply()
        }
        return
    }

    SettingsPage("Tile Model", onBack) {
        item(key = "scope") { SectionFooter("All bots on this gateway") }
        group("default", header = "Default Model", footer = TileModels.DEFAULT_FOOTER) {
            RadioRow(TileModels.EACH_BOTS_MODEL, selected = chosen == null) {
                if (chosen != null) { chosen = null; settings.defaultModel = null; apply() }
            }
            RadioRow(chosen?.let(TileModels::name) ?: "Choose a Model…", selected = chosen != null, help = chosen?.let { providerName(it.provider) }) { choosing = false }
        }
        group("fallback", header = "Fallback Model", footer = TileModels.footer(chosen, fallback)) {
            RadioRow(TileModels.EACH_BOTS_FALLBACK, selected = fallback == null) {
                if (fallback != null) { fallback = null; settings.fallbackModel = null; apply() }
            }
            RadioRow(fallback?.let(TileModels::name) ?: "Choose a Model…", selected = fallback != null, help = fallback?.let { providerName(it.provider) }) { choosing = true }
        }
        activity?.takeIf { it.totalJobs > 0 }?.let { a ->
            group("activity", header = "Tile Activity") {
                Text(a.headline, style = HQType.body, color = HQColors.label,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 12.dp).testTag("tile-model.activity"))
                ToggleAllRow(a.willPause, togglingAll) { toggleAll(a.willPause) }
            }
            a.detail?.let { d ->
                item(key = "activity-detail") {
                    Text(d, style = HQType.footnote, color = if (a.failingJobs > 0) HQColors.red else HQColors.label2,
                        modifier = Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 6.dp, bottom = 4.dp))
                }
            }
        }
        when {
            applying -> item(key = "status") { SectionFooter("Updating your tiles…") }
            status != null -> item(key = "status") { SectionFooter(status!!.first) }
        }
    }
}

/** Pause All Tile Updates / Resume All Tile Updates, with a spinner while the jobs change. */
@Composable
private fun ToggleAllRow(willPause: Boolean, busy: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(enabled = !busy, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp).testTag("tile-model.toggle-all"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (willPause) Icons.Outlined.PauseCircle else Icons.Outlined.PlayCircle, null, tint = HQColors.tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Text(if (willPause) "Pause All Tile Updates" else "Resume All Tile Updates", style = HQType.body, color = HQColors.tint, modifier = Modifier.weight(1f))
        if (busy) ActivitySpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
    }
}

/** The app's model chooser for a tile model: the gateway's providers and models (Settings › Providers' choices applied). */
@Composable
internal fun TileModelChooser(title: String, note: String, providers: List<ProviderOption>?, current: TileModelPick?, onBack: () -> Unit, onPick: (TileModelPick) -> Unit) {
    SettingsPage(title, onBack) { tileModelChoices(note, providers, current, onPick) }
}

/**
 * [tile-models] A tile's Updates › Model › Other Model… (upstream `TileModelSync.openChooser`): the tile's bot's models,
 * as a sheet with Close; a pick is this tile's own model.
 */
@Composable
fun TileModelChooserSheet(model: AppModel, profile: String, botName: String, current: TileModelPick?, onClose: () -> Unit, onPick: (TileModelPick) -> Unit) {
    val conn = model.connection
    var providers by remember(profile) { mutableStateOf<List<ProviderOption>?>(null) }
    LaunchedEffect(conn, profile) {
        providers = conn?.let { c -> runCatching { SettingsApi(c, profile.takeIf { it.isNotEmpty() && it != "default" }).modelOptions() }.getOrNull() } ?: emptyList()
    }
    SheetPage("Tile Model", leading = "Close", onLeading = onClose) {
        tileModelChoices("This tile alone. $botName keeps its own model for everything else.", providers, current, onPick)
    }
}

private fun LazyListScope.tileModelChoices(note: String, providers: List<ProviderOption>?, current: TileModelPick?, onPick: (TileModelPick) -> Unit) {
    item(key = "note") { SectionFooter(note) }
    when {
        providers == null -> item(key = "loading") { LoadingRow() }
        providers.none { it.isReady } -> item(key = "none") { SectionFooter("No providers are set up on your gateway yet.") }
        else -> providers.filter { it.isReady && it.models.isNotEmpty() }.forEach { p ->
            group("p-${p.slug}", header = p.name) {
                p.models.forEach { m ->
                    val on = current != null && current.model == m && current.provider.equals(p.slug, ignoreCase = true)
                    RadioRow(net.sitekings.hermeshq.chat.ModelNames.displayName(m), selected = on, help = m) { onPick(TileModelPick.of(p.slug, m)) }
                }
            }
        }
    }
}
