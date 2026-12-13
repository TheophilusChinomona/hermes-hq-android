package net.sitekings.hermeshq.settings

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

/**
 * Picks a provider's model and saves it as the default (`POST /api/model/set` with scope `main`, `?profile=` for a
 * bot's own). A provider that isn't set up offers its API key (masked, sent once, never shown again). A model the
 * gateway marks as expensive is confirmed first.
 */
@Composable
fun ModelChooserScreen(
    api: SettingsApi,
    title: String,
    note: String?,
    current: ModelChoice?,
    failureTitle: String,
    onBack: () -> Unit,
    onSaved: (ModelChoice) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var providers by remember { mutableStateOf<List<ProviderOption>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf(current) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableStateOf<(() -> Unit)?>(null) }
    var confirm by remember { mutableStateOf<Pair<ModelChoice, String>?>(null) }
    var keyFor by remember { mutableStateOf<ProviderOption?>(null) }

    fun load() {
        scope.launch {
            loadError = null
            try { providers = api.modelOptions() } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                loadError = SettingsApi.errorText(e)
            }
        }
    }
    LaunchedEffect(api) { load() }

    fun apply(choice: ModelChoice, confirmed: Boolean) {
        val baseUrl = providers?.firstOrNull { it.slug == choice.provider }?.apiUrl
        busy = true; error = null
        scope.launch {
            try {
                when (val outcome = api.setMainModel(choice, baseUrl, confirmed)) {
                    is ModelSetOutcome.Saved -> { selected = outcome.choice; onSaved(outcome.choice) }
                    is ModelSetOutcome.Confirm -> confirm = choice to outcome.message
                    ModelSetOutcome.Refused -> { error = "$failureTitle. ${BotMetaWrite.notSavedReason}"; retry = { apply(choice, confirmed) } }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                error = "$failureTitle. ${SettingsApi.errorText(e)}"; retry = { apply(choice, confirmed) }
            } finally { busy = false }
        }
    }

    fun saveKey(provider: ProviderOption, value: String) {
        val key = provider.keyEnv ?: return
        busy = true; error = null
        scope.launch {
            try {
                api.setEnv(key, value.trim(), providerSetup = true)
                providers = api.modelOptions()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                // The typed key is not kept for Try Again: it is asked for again.
                error = "Couldn’t save the ${provider.name} key. ${SettingsApi.errorText(e)}"; retry = null
            } finally { busy = false }
        }
    }

    // [provider-off] Providers turned off in Settings › Providers are left out (the one in use stays), HQ's names shown.
    val context = androidx.compose.ui.platform.LocalContext.current
    val providerPrefs = remember(api) { ProviderPrefs.get(context, api.accountKey) }
    val chosenProviders by providerPrefs.state.collectAsState()
    SettingsPage(title, onBack) {
        error?.let { item { FailureCard(it, onRetry = retry, onDismiss = { error = null }) } }
        note?.let { item { SectionFooter(it) } }
        val list = providers?.let { ProviderPrefs.apply(it, chosenProviders, keep = selected?.provider) }
        when {
            list == null && loadError != null -> item { FailureCard("Couldn’t load models. $loadError", onRetry = { load() }) }
            list == null -> item { LoadingRow() }
            list.isEmpty() -> item { SectionFooter("No providers are set up on your gateway yet.") }
            else -> ModelCatalog.ordered(list).forEach { p ->
                item(key = "h-${p.slug}") { SectionHeader(if (p.isReady) p.name else "${p.name} (Not Set Up)") }
                if (!p.isReady && p.keyEnv != null) {
                    item(key = "k-${p.slug}") { NavRow("Add API Key", enabled = !busy) { keyFor = p } }
                }
                val models = ModelCatalog.models(p, selected)
                models.forEach { m ->
                    item(key = "m-${p.slug}-$m") {
                        val choice = ModelChoice(p.slug, m)
                        val on = selected?.let { it.model == m && it.provider.equals(p.slug, ignoreCase = true) } == true
                        RadioRow(m, selected = on, enabled = !busy && p.isReady) { if (!on) apply(choice, false) }
                    }
                }
                if (models.isEmpty() && p.isReady) item(key = "e-${p.slug}") { SectionFooter("This provider lists no models.") }
            }
        }
    }

    confirm?.let { (choice, message) ->
        ConfirmDialog(
            title = "Use ${choice.model}?", message = message, action = "Use It",
            onConfirm = { confirm = null; apply(choice, true) }, onDismiss = { confirm = null },
        )
    }
    keyFor?.let { p ->
        TextEditDialog(
            title = "${p.name} API Key", initial = "", secret = true, placeholder = p.keyEnv,
            help = "Saved on your gateway. HQ doesn’t keep or show it.",
            validate = { if (it.isBlank()) "Paste the key." else null },
            onSave = { v -> keyFor = null; saveKey(p, v) }, onDismiss = { keyFor = null },
        )
    }
}

/** Settings › Model: the default bot's default model, its reasoning effort and Fast Mode (the gateway's own config). */
@Composable
fun GatewayModelScreen(
    api: SettingsApi,
    store: ConfigStore,
    defaultBot: String?,
    otherBots: Boolean,
    onModelChanged: () -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state by store.state.collectAsState()
    var current by remember { mutableStateOf<ModelChoice?>(null) }
    var providers by remember { mutableStateOf<List<ProviderOption>>(emptyList()) }
    var infoError by remember { mutableStateOf<String?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ConfigField?>(null) }

    fun loadInfo() {
        scope.launch {
            infoError = null
            try {
                current = api.modelInfo()
                providers = api.modelOptions()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                infoError = SettingsApi.errorText(e)
            }
        }
    }
    LaunchedEffect(api) { loadInfo(); store.load() }
    DisposableEffect(store) { onDispose { store.flush() } }

    if (choosing) {
        BackHandler { choosing = false }
        ModelChooserScreen(
            api, title = "Model", note = SettingsWords.mainModelFooter(defaultBot, otherBots), current = current,
            failureTitle = SettingsWords.botModelFailureTitle(defaultBot ?: "the Default Bot"),
            onBack = { choosing = false },
            onSaved = { current = it; choosing = false; onModelChanged() },
        )
        return
    }

    SettingsPage("Model", onBack) {
        infoError?.let { item { FailureCard("Couldn’t load the model. $it", onRetry = { loadInfo() }) } }
        item { SectionHeader(SettingsWords.mainModelHeader(defaultBot)) }
        item { NavRow("Model", ModelCatalog.describe(providers, current)) { choosing = true } }
        item { SectionFooter(SettingsWords.mainModelFooter(defaultBot, otherBots)) }
        configStatus(state, store)
        if (state.config != null) {
            item { SectionHeader("Defaults") }
            store.field("agent.reasoning_effort")?.let { f -> item { NavRow(f.label, ConfigRenderer.summary(f)) { editing = f } } }
            item {
                SwitchRow("Fast Mode", isFastTier(store.value("agent.service_tier"))) { on ->
                    store.set("agent.service_tier", JsonPrimitive(if (on) "fast" else "normal"))
                }
            }
            item { SectionFooter(SettingsWords.mainDefaultsFooter(defaultBot)) }
        }
    }
    editing?.let { f -> ConfigFieldEditor(f, onDone = { editing = null }) { store.set(f.key, it) } }
}

/** `agent.service_tier` values that mean Fast. */
fun isFastTier(value: kotlinx.serialization.json.JsonElement?): Boolean =
    configText(value).trim().lowercase() in setOf("fast", "priority", "on", "ultrafast")
