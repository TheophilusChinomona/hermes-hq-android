package net.sitekings.hermeshq.settings

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.models.TileModelPick
import net.sitekings.hermeshq.models.TileModelSettings
import net.sitekings.hermeshq.models.TileModelSync
import net.sitekings.hermeshq.models.TileModels
import net.sitekings.hermeshq.more.TilesApi
import net.sitekings.hermeshq.pages.jobs.JobsApi

/**
 * Settings › Models › Tile Model (upstream TileModelPage): the model the tiles' jobs run (Default Model) and the one they
 * fall back to (Fallback Model), each "each bot's own" until one is picked. Kept per gateway account, and put on every
 * tile's job at once (`TileModelSync.reconcileAll`).
 */
@Composable
internal fun TileModelPage(model: AppModel, api: SettingsApi, onBack: () -> Unit) {
    val conn = model.connection ?: return NotConnected("Tile Model", onBack)
    val account = conn.http.account.key
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember(account) { TileModelSettings(context, account) }
    var chosen by remember(account) { mutableStateOf(settings.defaultModel) }
    var fallback by remember(account) { mutableStateOf(settings.fallbackModel) }
    var providers by remember { mutableStateOf<List<ProviderOption>?>(null) }
    var applying by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var choosing by remember { mutableStateOf<Boolean?>(null) } // true: the fallback, false: the default
    LaunchedEffect(api) { providers = runCatching { api.modelOptions() }.getOrNull() }

    fun providerName(slug: String) = providers?.firstOrNull { it.slug.equals(slug, ignoreCase = true) }?.name ?: slug

    /** Every tile's job, at once. */
    fun apply() {
        applying = true; status = null
        scope.launch {
            try {
                val jobsApi = JobsApi(conn.http)
                val pins = TilesApi(model).load().pins
                val jobs = jobsApi.list("all")
                val (changed, failed) = TileModelSync.reconcileAll(account, settings, jobsApi, pins, jobs)
                status = TileModels.appliedWords(changed, failed) to failed.isNotEmpty()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                status = "Couldn’t update your tiles. ${SettingsApi.errorText(e)}" to true
            } finally { applying = false }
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
        when {
            applying -> item(key = "status") { SectionFooter("Updating your tiles…") }
            status != null -> item(key = "status") { SectionFooter(status!!.first) }
        }
    }
}

/** The app's model chooser for a tile model: the gateway's providers and models (Settings › Providers' choices applied). */
@Composable
private fun TileModelChooser(title: String, note: String, providers: List<ProviderOption>?, current: TileModelPick?, onBack: () -> Unit, onPick: (TileModelPick) -> Unit) {
    SettingsPage(title, onBack) {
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
}
