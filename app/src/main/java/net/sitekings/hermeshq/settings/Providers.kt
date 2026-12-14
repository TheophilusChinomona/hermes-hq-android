package net.sitekings.hermeshq.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import java.net.URI

// ---- Data and pure rules (upstream ProviderList.swift, CredentialPool.swift, OAuth rows) ---------------------------

internal data class OAuthRow(
    val id: String, val name: String, val connected: Boolean, val detail: String?, val disconnectable: Boolean,
    val flow: String, val splitSignOut: Boolean, val inherited: Boolean, val discontinued: Boolean, val subtitle: String?,
    val signInLabel: String?, val signOutLabel: String?, val signOutConfirm: String?,
    val disconnectLabel: String?, val disconnectConfirm: String?,
    val connectionsLabel: String?, val connectionsUrl: String?,
)

internal data class PoolEntry(
    val index: Int, val id: String, val label: String, val authType: String, val source: String, val priority: Int,
    val lastStatus: String?, val requestCount: Int, val tokenPreview: String,
) { val isOAuth: Boolean get() = authType.lowercase() == "oauth" }

internal data class EnvRow(val key: String, val provider: String?, val providerLabel: String?, val isSet: Boolean)

internal data class EndpointRow(val id: String, val name: String, val baseUrl: String, val model: String?)

internal data class ProviderRow(
    val id: String, val name: String,
    val endpoint: EndpointRow? = null, val keys: List<EnvRow> = emptyList(), val account: OAuthRow? = null,
    val listed: Boolean = false, val models: List<String> = emptyList(), val pool: List<PoolEntry> = emptyList(),
) {
    val hasKey: Boolean get() = keys.any { it.isSet }
    val listedOnly: Boolean get() = endpoint == null && keys.isEmpty() && account == null

    /** What it is, in a few words, under its name. */
    val sourceLine: String get() {
        endpoint?.let { return "Your own · ${ProviderLogic.shortAddress(it.baseUrl)}" }
        if (pool.size > 1) return "${pool.size} accounts · Auto-switch"
        account?.takeIf { it.connected }?.let { a ->
            val who = a.detail?.let { " · $it" } ?: ""
            return if (hasKey) "Signed in and key saved$who" else "Signed in$who"
        }
        return if (listedOnly) "Set up in Hermes" else "Built into Hermes · Key saved"
    }
}

internal object ProviderLogic {
    val strategies = listOf(
        Triple("fill_first", "Use one until it runs out", "Recommended. Stays on one account until it hits a limit, then jumps to the next automatically. Keeps prompt caching warm."),
        Triple("round_robin", "Alternate evenly", "Cycles through your accounts in order on each request."),
        Triple("least_used", "Least used first", "Always picks the healthy account with the fewest requests so far."),
        Triple("random", "Random", "Spreads requests randomly across your healthy accounts."),
    )
    val oauthCapable = setOf("anthropic", "nous", "openai-codex", "xai-oauth", "qwen-oauth", "minimax-oauth", "openrouter")
    val apiKeyExcluded = setOf("nous", "openai-codex", "xai-oauth", "qwen-oauth", "minimax-oauth", "copilot", "copilot-acp", "moa")

    fun key(id: String): String = id.trim().lowercase()

    /** The pool key a catalog row id stands for (`claude-code` and `claude-subscription*` are `anthropic`). */
    fun poolKey(id: String): String {
        val k = key(id)
        return if (k == "claude-code" || k.startsWith("claude-subscription")) "anthropic" else k
    }

    fun supportsApiKeyAdd(id: String): Boolean = poolKey(id).let { it.isNotEmpty() && it !in apiKeyExcluded }
    fun supportsOAuthAdd(id: String): Boolean = poolKey(id) in oauthCapable

    fun strategyTitle(raw: String?): String = strategies.firstOrNull { it.first == raw?.trim()?.lowercase() }?.second ?: strategies[0].second

    /** An auth URL the app may open: https, a host, no userinfo, no control characters. Null otherwise. */
    fun safeAuthUrl(raw: String?): String? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty() || s.any { it.isISOControl() || it.isWhitespace() }) return null
        val uri = runCatching { URI(s) }.getOrNull() ?: return null
        if (!"https".equals(uri.scheme, ignoreCase = true)) return null
        if (uri.host.isNullOrBlank() || uri.rawUserInfo != null) return null
        return s
    }

    fun shortAddress(url: String): String = url.substringAfter("://").substringBefore('/').ifBlank { url }

    fun accountOAuthTitle(id: String): String = when (poolKey(id)) {
        "anthropic" -> "Claude Account"; "openai-codex" -> "ChatGPT / Codex Account"; "nous" -> "Nous Account"
        "xai-oauth" -> "xAI Grok Account"; "qwen-oauth" -> "Qwen Account"; "minimax-oauth" -> "MiniMax Account"
        "openrouter" -> "OpenRouter Browser Sign-In"; else -> "Provider Account"
    }

    fun displayName(entry: PoolEntry, providerId: String, index: Int): String {
        val key = poolKey(providerId)
        return when (entry.label.trim().lowercase()) {
            "", "hermes_pkce", "anthropic_oauth" -> if (key == "anthropic") "Claude Account $index" else "Account $index"
            "claude_code" -> "Claude Code"
            "anthropic_api_key" -> "Anthropic API Key"
            "openrouter_api_key" -> "OpenRouter API Key"
            "openai_api_key" -> "OpenAI API Key"
            "device_code" -> if (key == "openai-codex") "Codex Account $index" else "Account $index"
            else -> entry.label.trim()
        }
    }

    fun sourceLabel(entry: PoolEntry): String {
        val src = entry.source.lowercase()
        return when {
            src.startsWith("env:") -> "Environment key (${entry.source.drop(4)})"
            "claude_code" in src -> "Claude Code login"
            "hermes_pkce" in src -> "Hermes sign-in"
            "device_code" in src -> "Device sign-in"
            "openrouter_pkce" in src -> "Browser sign-in"
            src == "manual" -> if (entry.isOAuth) "Added account" else "Added API key"
            else -> if (entry.isOAuth) "Signed-in account" else "API key"
        }
    }

    /** One account's detail line: its state, then its token preview or where it came from. */
    fun detailLine(entry: PoolEntry, first: Boolean, count: Int): String {
        val state = when (entry.lastStatus) {
            "dead" -> "Sign-in expired"
            "exhausted" -> "Cooling down"
            else -> if (first && count > 1) "Active" else "Ready"
        }
        return "$state · ${entry.tokenPreview.ifEmpty { sourceLabel(entry) }}"
    }

    fun sectionFooter(provider: String, count: Int, host: String): String = when (count) {
        0 -> "Add accounts or API keys for $provider. With two or more, Hermes jumps to the next one automatically when one hits a limit."
        1 -> "Add a second $provider account and Hermes will automatically jump to it if this one runs out. Stored on $host."
        else -> "Hermes automatically jumps to the next healthy account if one hits a rate limit or quota. Stored on $host."
    }

    fun sanitizeLabel(raw: String): String =
        raw.filter { it.isLetterOrDigit() || it in " -_." }.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").take(40)

    fun oauthAddCommand(providerId: String, label: String?): String {
        val parts = mutableListOf("hermes", "auth", "add", poolKey(providerId), "--type", "oauth")
        val safe = label?.let(::sanitizeLabel).orEmpty()
        if (safe.isNotEmpty()) { parts += "--label"; parts += if (' ' in safe) "'$safe'" else safe }
        return parts.joinToString(" ")
    }

    fun keyPlaceholder(providerId: String): String = when (poolKey(providerId)) {
        "anthropic" -> "sk-ant-api03-..."; "openrouter" -> "sk-or-v1-..."; "openai" -> "sk-..."; else -> "Paste API key"
    }

    fun pretty(slug: String): String = ConfigRenderer.pretty(slug)

    /** Every provider you have, one row each, by name (A to Z): endpoints, keyed built-ins, sign-ins, catalog rows, pools. */
    fun merge(
        endpoints: List<EndpointRow>, env: List<EnvRow>, accounts: List<OAuthRow>,
        catalog: List<ProviderOption>, pools: Map<String, List<PoolEntry>>,
    ): List<ProviderRow> {
        val rows = ArrayList<ProviderRow>()
        val index = HashMap<String, Int>()
        fun add(row: ProviderRow) {
            val at = index[row.id]
            if (at == null) { index[row.id] = rows.size; rows += row; return }
            val old = rows[at]
            rows[at] = old.copy(
                keys = old.keys.ifEmpty { row.keys }, account = old.account ?: row.account,
                endpoint = old.endpoint ?: row.endpoint, name = if (old.endpoint == null && row.endpoint != null) row.name else old.name,
                listed = old.listed || row.listed, models = old.models.ifEmpty { row.models },
            )
        }
        val catalogIds = catalog.map { key(it.slug) }.toSet()
        for (e in endpoints) {
            val prefixed = key(e.id).replace(' ', '-').let { if (it.startsWith("custom:")) it else "custom:$it" }
            val bare = prefixed.removePrefix("custom:")
            add(ProviderRow(if (prefixed !in catalogIds && bare in catalogIds) bare else prefixed, e.name, endpoint = e))
        }
        val groups = env.filter { !it.provider.isNullOrBlank() }.groupBy { key(it.provider!!) }
        for ((id, keys) in groups) if (keys.any { it.isSet }) {
            add(ProviderRow(id, keys.firstNotNullOfOrNull { it.providerLabel?.takeIf(String::isNotBlank) } ?: pretty(id), keys = keys))
        }
        for (a in accounts) if (a.connected) {
            val id = key(a.id).let { k ->
                if (k in catalogIds) k else catalog.firstOrNull { it.name.equals(a.name, ignoreCase = true) }?.let { key(it.slug) } ?: k
            }
            add(ProviderRow(id, a.name, account = a))
        }
        for (c in catalog) if (c.authenticated != false && c.models.isNotEmpty()) add(ProviderRow(key(c.slug), c.name, listed = true, models = c.models))
        for ((provider, entries) in pools) if (entries.isNotEmpty()) {
            val k = poolKey(provider)
            if (index[k] == null) add(ProviderRow(k, pretty(k), listed = true))
        }
        return rows.map { r ->
            val entries = pools.entries.filter { poolKey(it.key) == poolKey(r.id) }.flatMap { it.value }
            val models = r.models.ifEmpty { catalog.firstOrNull { key(it.slug) == r.id }?.models ?: emptyList() }
            r.copy(pool = entries.sortedWith(compareBy({ it.priority }, { it.index })), models = models)
        }.sortedWith(compareBy<ProviderRow, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id })
    }
}

// ---- The wire ------------------------------------------------------------------------------------------------------

private class ProviderWire(private val conn: GatewayConnection) {
    private val http get() = conn.http

    private fun JsonObject.t(k: String): String? = str(k)?.trim()?.takeIf { it.isNotEmpty() }

    suspend fun env(): List<EnvRow> = http.json("GET", "/api/env").asObj()?.mapNotNull { (key, v) ->
        val o = v.asObj() ?: return@mapNotNull null
        EnvRow(key, o.t("provider"), o.t("provider_label"), o.bool("is_set") ?: false)
    } ?: emptyList()

    suspend fun oauth(): List<OAuthRow> {
        val answer = http.json("GET", "/api/providers/oauth")
        val list = (answer as? JsonArray) ?: answer.asObj()?.arr("providers") ?: return emptyList()
        return list.mapNotNull { e ->
            val o = e.asObj() ?: return@mapNotNull null
            val id = o.t("id") ?: o.t("provider") ?: return@mapNotNull null
            val status = o.obj("status")
            fun url(k: String) = ProviderLogic.safeAuthUrl(o.str(k))
            OAuthRow(
                id = id, name = o.t("name") ?: o.t("label") ?: ProviderLogic.pretty(id),
                connected = o.bool("logged_in") ?: o.bool("connected") ?: status?.bool("logged_in") ?: false,
                detail = o.t("account") ?: status?.t("account_tier") ?: o.t("description"),
                disconnectable = o.bool("disconnectable") ?: false, flow = o.t("flow") ?: "external",
                splitSignOut = o.bool("split_sign_out") ?: false, inherited = status?.bool("inherited") ?: false,
                discontinued = o.t("completion") == "saved_model", subtitle = o.t("subtitle"),
                signInLabel = o.t("sign_in_label"), signOutLabel = o.t("sign_out_label"), signOutConfirm = o.t("sign_out_confirm"),
                disconnectLabel = o.t("disconnect_label"), disconnectConfirm = o.t("disconnect_confirm"),
                connectionsLabel = o.t("connections_label"), connectionsUrl = url("connections_url"),
            )
        }
    }

    /** Null when this Hermes has no pool routes (404): the pool UI hides. */
    suspend fun pool(): Map<String, List<PoolEntry>>? {
        val a = http.request("GET", "/api/credentials/pool")
        if (a.status == 404) return null
        if (!a.ok) throw net.sitekings.hermeshq.net.GatewayError("http-${a.status}", "Gateway HTTP ${a.status}", a.status)
        val list = a.json().asObj()?.arr("providers") ?: return emptyMap()
        return list.mapNotNull { p ->
            val o = p.asObj() ?: return@mapNotNull null
            val provider = o.t("provider")?.lowercase() ?: return@mapNotNull null
            provider to (o.arr("entries") ?: JsonArray(emptyList())).mapIndexedNotNull { i, e ->
                val x = e.asObj() ?: return@mapIndexedNotNull null
                val idx = x.int("index") ?: (i + 1)
                PoolEntry(
                    idx, x.t("id") ?: "entry-$idx", x.t("label") ?: "", x.t("auth_type") ?: "api_key", x.t("source") ?: "",
                    x.int("priority") ?: maxOf(0, idx - 1), x.t("last_status")?.lowercase(), x.int("request_count") ?: 0, x.t("token_preview") ?: "",
                )
            }
        }.toMap()
    }

    suspend fun endpoints(): List<CustomProvider> = try {
        CustomProvider.list(http.json("GET", "/api/providers/custom-endpoints"))
    } catch (e: Exception) { if (e is CancellationException) throw e; emptyList() }

    suspend fun strategy(poolKey: String): String? {
        val answer = http.json("GET", "/api/config")
        val config = answer.asObj()?.let { it.obj("config") ?: it }
        return config?.obj("credential_pool_strategies")?.str(poolKey)
    }

    suspend fun setStrategy(poolKey: String, value: String) {
        val body = buildJsonObject { put("config", buildJsonObject { put("credential_pool_strategies", buildJsonObject { put(poolKey, value) }) }) }
        refuseIfNotOk(http.json("PUT", "/api/config", body = body))
    }

    /** The key goes to the gateway once; nothing here keeps or logs it. */
    suspend fun addPoolKey(provider: String, apiKey: String, label: String?) {
        val body = buildJsonObject { put("provider", provider); put("api_key", apiKey); if (!label.isNullOrBlank()) put("label", label) }
        refuseIfNotOk(http.json("POST", "/api/credentials/pool", body = body))
    }

    suspend fun removePoolEntry(provider: String, index: Int) {
        refuseIfNotOk(http.json("DELETE", "/api/credentials/pool/${SettingsApi.segment(provider)}/$index"))
    }

    suspend fun signOut(id: String, mode: String?) {
        val q = if (mode == null) emptyList() else listOf("mode" to mode)
        refuseIfNotOk(http.json("DELETE", "/api/providers/oauth/${SettingsApi.segment(id)}", q))
    }

    suspend fun start(id: String): JsonObject =
        http.json("POST", "/api/providers/oauth/${SettingsApi.segment(id)}/start", body = JsonObject(emptyMap())).asObj() ?: throw SettingsRefused()

    suspend fun poll(id: String, session: String): JsonObject? =
        http.json("GET", "/api/providers/oauth/${SettingsApi.segment(id)}/poll/${SettingsApi.segment(session)}").asObj()

    suspend fun submit(id: String, session: String, code: String): JsonObject? =
        http.json("POST", "/api/providers/oauth/${SettingsApi.segment(id)}/submit", body = buildJsonObject { put("session_id", session); put("code", code) }).asObj()

    suspend fun cancel(session: String) {
        http.request("DELETE", "/api/providers/oauth/sessions/${SettingsApi.segment(session)}")
    }

    private fun refuseIfNotOk(answer: JsonElement) { if (answer.asObj()?.bool("ok") == false) throw SettingsRefused() }
}

private data class Loaded(
    val rows: List<ProviderRow>, val poolAvailable: Boolean, val signInError: String?, val custom: List<CustomProvider> = emptyList(),
)

private suspend fun loadAll(wire: ProviderWire, api: SettingsApi): Loaded {
    val env = wire.env()
    val catalog = api.modelOptions()
    var signInError: String? = null
    val accounts = try { wire.oauth() } catch (e: Exception) { if (e is CancellationException) throw e; signInError = SettingsApi.errorText(e); emptyList() }
    val pool = try { wire.pool() } catch (e: Exception) { if (e is CancellationException) throw e; emptyMap() }
    val custom = wire.endpoints()
    val endpoints = custom.map { EndpointRow(it.id, it.name, it.baseUrl, it.model.takeIf(String::isNotEmpty)) }
    return Loaded(ProviderLogic.merge(endpoints, env, accounts, catalog, pool ?: emptyMap()), pool != null, signInError, custom)
}

// ---- The pages -----------------------------------------------------------------------------------------------------

/**
 * Providers: the ones you have (own endpoints, keyed built-ins, sign-ins, whatever the catalog lists, pooled accounts),
 * each with its keys, accounts and sign-in, Show in Model Menus and its name. + adds one (Add Provider: presets, Hermes'
 * built-in keys, your own endpoint). Pass [conn] for the full pages; without it only the plain list shows.
 */
@Composable
fun ProvidersPage(api: SettingsApi, onKeys: () -> Unit, onBack: () -> Unit, conn: GatewayConnection? = null) {
    if (conn == null) { PlainProvidersPage(api, onKeys, onBack); return }
    val wire = remember(conn) { ProviderWire(conn) }
    var loaded by remember(conn) { mutableStateOf<Loaded?>(null) }
    var error by remember(conn) { mutableStateOf<String?>(null) }
    var reload by remember(conn) { mutableIntStateOf(0) }
    var open by remember(conn) { mutableStateOf<String?>(null) }
    var adding by remember(conn) { mutableStateOf(false) }
    val context = LocalContext.current
    val prefs = remember(conn) { ProviderPrefs.get(context, conn.http.account.key) }
    val chosen by prefs.state.collectAsState()

    LaunchedEffect(wire, reload) {
        try { loaded = loadAll(wire, api); error = null } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (loaded == null) error = SettingsApi.errorText(e)
        }
    }
    val rows = loaded?.rows
    if (adding) {
        BackHandler { adding = false }
        AddProviderPage(conn, api, onAdded = { adding = false; reload++ }, onBack = { adding = false })
        return
    }
    val selected = open?.let { id -> rows?.firstOrNull { it.id == id } }
    if (selected != null) {
        BackHandler { open = null }
        val custom = selected.endpoint?.let { e -> loaded?.custom?.firstOrNull { it.id == e.id } }
        ProviderPage(wire, api, conn, selected, loaded?.poolAvailable == true, prefs, custom, onKeys, onChanged = { reload++ }, onBack = { open = null })
        return
    }
    SettingsPage("Providers", onBack, actions = { BarButton("Add", enabled = rows != null) { adding = true } }) {
        when {
            rows == null && error != null -> item { FailureCard("Couldn’t Load Providers. $error", onRetry = { error = null; reload++ }) }
            rows == null -> item { LoadingRow() }
            else -> {
                loaded?.signInError?.let { item { FailureCard("Couldn’t Load Your Sign-Ins. $it", onRetry = { reload++ }) } }
                if (rows.isEmpty()) item { SectionFooter("No providers yet. Add one, or add a provider’s key in Keys.") }
                else group("list", footer = "${rows.size} ${if (rows.size == 1) "provider" else "providers"}. A provider that’s off is in no model menu; its key stays on your gateway.") {
                    rows.forEach { p ->
                        val count = when {
                            chosen.isOff(p.id) -> "Off"
                            else -> (p.models + chosen.extraModels(p.id)).distinct().size.takeIf { it > 0 }
                                ?.let { "$it ${if (it == 1) "model" else "models"}" }
                        }
                        NavRow(chosen.name(p.id, p.name), value = count, help = p.sourceLine) { open = p.id }
                    }
                }
                group("add") { ActionRow("Add Provider…") { adding = true } }
                group("keys") { NavRow("Keys") { onKeys() } }
            }
        }
    }
}

/** The plain list used when no connection is given: what `GET /api/model/options` shows, ready or not. */
@Composable
private fun PlainProvidersPage(api: SettingsApi, onKeys: () -> Unit, onBack: () -> Unit) {
    var list by remember { mutableStateOf<List<ProviderOption>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(api, reload) {
        try { list = api.modelOptions(); error = null } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = SettingsApi.errorText(e)
        }
    }
    SettingsPage("Providers", onBack) {
        val rows = list
        when {
            rows == null && error != null -> item { FailureCard("Couldn’t Load Providers. $error", onRetry = { error = null; reload++ }) }
            rows == null -> item { LoadingRow() }
            else -> {
                val (ready, other) = rows.partition { it.isReady }
                if (ready.isNotEmpty()) group("ready", header = "Ready") {
                    ready.forEach { p -> InfoRow(p.name, if (p.models.isEmpty()) "Signed In" else "${p.models.size} ${if (p.models.size == 1) "model" else "models"}") }
                }
                if (other.isNotEmpty()) group("other", header = "Needs a Key or Sign-In", footer = "Add a provider’s key in Keys.") {
                    other.forEach { p -> NavRow(p.name, p.keyEnv ?: "Not Set Up") { onKeys() } }
                }
            }
        }
    }
}

@Composable
private fun ProviderPage(
    wire: ProviderWire, api: SettingsApi, conn: GatewayConnection, p: ProviderRow, poolAvailable: Boolean,
    prefs: ProviderPrefs, custom: CustomProvider?,
    onKeys: () -> Unit, onChanged: () -> Unit, onBack: () -> Unit,
) {
    val chosen by prefs.state.collectAsState()
    var renaming by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val host = conn.http.account.displayHost
    val poolKey = ProviderLogic.poolKey(p.id)
    val account = p.account
    var strategy by remember(p.id) { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<Pair<String, (() -> Unit)?>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var removeEntry by remember { mutableStateOf<PoolEntry?>(null) }
    var pickStrategy by remember { mutableStateOf(false) }
    var addKey by remember { mutableStateOf(false) }
    var addAccount by remember { mutableStateOf(false) }
    // Sign In in Terminal: HQ's Terminal runs the add-account command; back here, the accounts are read again.
    var terminal by remember { mutableStateOf<String?>(null) }
    var signIn by remember { mutableStateOf(false) }
    var confirmOut by remember { mutableStateOf<String?>(null) }  // "plain" | "sign_out" | "disconnect"
    var modelQuery by remember(p.id) { mutableStateOf("") }
    var renamingModel by remember(p.id) { mutableStateOf<String?>(null) }
    var addingModel by remember(p.id) { mutableStateOf(false) }

    terminal?.let { command ->
        androidx.activity.compose.BackHandler { terminal = null; onChanged() }
        net.sitekings.hermeshq.ui.more.TerminalScreen(conn.http, onBack = { terminal = null; onChanged() }, initialCommand = command)
        return
    }

    LaunchedEffect(p.id, poolAvailable) {
        if (poolAvailable && p.pool.size > 1) strategy = runCatching { wire.strategy(poolKey) }.getOrNull()
    }

    fun run(failure: String, retry: (() -> Unit)?, block: suspend () -> Unit) {
        busy = true
        scope.launch {
            try { block(); error = null; onChanged() } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = "$failure ${SettingsApi.errorText(e)}" to retry
            } finally { busy = false }
        }
    }

    if (signIn && account != null) {
        BackHandler { signIn = false }
        OAuthSignInSheet(wire, account, p.name, host, device = account.flow == "device_code",
            onClose = { signIn = false }, onSignedIn = { signIn = false; onChanged() })
        return
    }

    if (editing && custom != null) {
        BackHandler { editing = false }
        CustomProviderEditor(conn, custom.name, CustomProviderDraft.of(custom), custom, onSaved = { editing = false; onChanged() }, onBack = { editing = false })
        return
    }

    val off = chosen.isOff(p.id)
    SettingsPage(chosen.name(p.id, p.name), onBack) {
        error?.let { (text, retry) -> item { FailureCard(text, onRetry = retry, onDismiss = { error = null }) } }

        group(
            "on", footer = if (off) "Its models are out of every model menu. A chat already on one keeps it, and its key stays on $host."
            else "Off takes its models out of every model menu. Its key stays on $host.",
        ) { SwitchRow("Show in Model Menus", !off) { on -> prefs.setOff(p.id, !on) } }
        group("name", footer = if (p.endpoint == null && chosen.names.containsKey(ProviderLogic.key(p.id))) "Hermes calls it ${p.name}." else null) {
            NavRow("Name", chosen.name(p.id, p.name), enabled = !busy, chevron = false) { renaming = true }
        }

        p.endpoint?.let { e ->
            group("endpoint", header = "Your Own Provider", footer = "Saved on $host.") {
                InfoRow("Address", ProviderLogic.shortAddress(e.baseUrl))
                e.model?.let { InfoRow("Default Model", it) }
                if (custom != null) NavRow("Address, Key and Models", enabled = !busy) { editing = true }
            }
        }
        // Add Model…: your own endpoint keeps it on the gateway; a built-in's is HQ's, offered in the model menus.
        val canAddModel = p.endpoint == null || custom != null
        if (p.endpoint == null || p.models.isNotEmpty() || canAddModel) {
            providerModels(
                p.id, (p.models + chosen.extraModels(p.id)).distinct(), chosen, prefs, modelQuery,
                onRename = { renamingModel = it }, onAdd = if (canAddModel && !busy) ({ addingModel = true }) else null,
                ownEndpoint = p.endpoint != null,
            ) { modelQuery = it }
        }

        if (p.keys.isNotEmpty()) {
            group("keys", header = if (p.keys.size == 1) "Key" else "Keys", footer = "Saved on $host, never in HQ.") {
                p.keys.forEach { k -> NavRow(k.key, if (k.isSet) "Saved" else "Not Set") { onKeys() } }
            }
        }

        if (account != null) {
            val footer = when {
                account.discontinued -> "OAuth sign-in for ${account.name} has been discontinued. Your saved model configuration remains available via API key."
                account.inherited -> "Inherited from the default profile on $host"
                account.connected -> account.subtitle ?: "Connected on $host"
                else -> "You sign in to ${account.name} on $host."
            }
            group("account", header = "Account", footer = footer) {
                InfoRow("Account", account.detail ?: if (account.connected) "Signed In" else "Not Signed In")
                if (!account.discontinued && (account.flow == "pkce" || account.flow == "device_code") && !account.connected) {
                    ActionRow(account.signInLabel ?: "Sign In", enabled = !busy) { signIn = true }
                }
                if (account.connected && account.disconnectable && account.splitSignOut) {
                    ActionRow(account.signOutLabel ?: "Sign Out", enabled = !busy) { confirmOut = "sign_out" }
                    ActionRow(account.disconnectLabel ?: "Disconnect", destructive = true, enabled = !busy) { confirmOut = "disconnect" }
                } else if (account.connected && account.disconnectable) {
                    ActionRow(account.signOutLabel ?: "Sign Out", destructive = true, enabled = !busy) { confirmOut = "plain" }
                }
                if (account.connected && account.connectionsUrl != null) {
                    ActionRow(account.connectionsLabel ?: "Manage Connections") { openUrl(context, account.connectionsUrl) }
                }
            }
        }

        val showAccounts = poolAvailable && p.endpoint == null &&
            (p.pool.isNotEmpty() || ProviderLogic.supportsOAuthAdd(p.id) || p.keys.isNotEmpty())
        if (showAccounts) {
            group("accounts", header = "Accounts", footer = ProviderLogic.sectionFooter(p.name, p.pool.size, host)) {
                if (p.pool.size >= 2) InfoRow("Auto-Switch", "On")
                if (p.pool.isEmpty()) {
                    Text("No accounts added yet.", style = HQType.body, color = HQColors.label2, modifier = Modifier.padding(16.dp))
                }
                p.pool.forEachIndexed { i, e ->
                    NavRow(
                        ProviderLogic.displayName(e, p.id, i + 1), help = ProviderLogic.detailLine(e, i == 0, p.pool.size),
                        chevron = false, enabled = !busy,
                    ) { removeEntry = e }
                }
                if (ProviderLogic.supportsOAuthAdd(p.id)) {
                    ActionRow(when (p.pool.size) { 0 -> "Add Account…"; 1 -> "Add Backup Account…"; else -> "Add Another Account…" }, enabled = !busy) { addAccount = true }
                }
                if (ProviderLogic.supportsApiKeyAdd(p.id)) {
                    ActionRow(if (p.pool.isEmpty()) "Add API Key…" else "Add Backup API Key…", enabled = !busy) { addKey = true }
                }
                if (p.pool.size >= 2) {
                    NavRow("When an Account Runs Out", ProviderLogic.strategyTitle(strategy), enabled = !busy) { pickStrategy = true }
                }
            }
            if (p.pool.size >= 2) item { SectionFooter("Hermes uses this rule whenever ${p.name} has two or more accounts. Saved on $host.") }
        }
    }

    if (renaming) {
        val ownEndpoint = custom?.takeIf { p.endpoint != null }
        val own = ownEndpoint != null
        TextEditDialog(
            title = "Rename Provider", initial = chosen.name(p.id, p.name), placeholder = p.name, saveLabel = "Rename",
            help = if (own) "Renamed on $host, so your other apps show the new name too." else "Only HQ shows the new name. Hermes still calls it ${p.name}.",
            validate = { if (it.isBlank()) "Give the provider a name." else null },
            onSave = { name ->
                renaming = false
                if (own) run("Couldn’t rename ${p.name}.", null) { ownEndpoint?.let { CustomProviderApi(conn).save(CustomProviderDraft.of(it).copy(name = name.trim())) } }
                else prefs.setName(p.id, name, p.name)
            },
            onDismiss = { renaming = false },
            extra = if (!own && chosen.names.containsKey(ProviderLogic.key(p.id))) {
                { TextButton(onClick = { renaming = false; prefs.setName(p.id, null, p.name) }) { Text("Reset to Original") } }
            } else null,
        )
    }
    renamingModel?.let { id ->
        val original = ProviderModelList.name(id)
        val own = chosen.modelName(p.id, id)
        val added = id in chosen.extraModels(p.id)
        TextEditDialog(
            title = "Rename Model", initial = own ?: original, placeholder = original, saveLabel = "Rename",
            help = "The model’s ID stays $id. Only HQ shows the new name.",
            validate = { if (it.isBlank()) "Give the model a name." else if (it.length > 80) "Keep it to 80 characters." else null },
            onSave = { name -> renamingModel = null; prefs.setModelName(p.id, id, name, original) },
            onDismiss = { renamingModel = null },
            extra = if (own != null || added) {
                {
                    Row {
                        if (own != null) TextButton(onClick = { renamingModel = null; prefs.setModelName(p.id, id, null, original) }) { Text("Reset to Original") }
                        if (added) TextButton(onClick = { renamingModel = null; prefs.removeExtra(p.id, id) }) { Text("Remove Model") }
                    }
                }
            } else null,
        )
    }
    if (addingModel) {
        val own = custom?.takeIf { p.endpoint != null }
        TextEditDialog(
            title = "Add Model", initial = "", placeholder = "Model ID", saveLabel = "Add",
            help = if (own != null) "Type the model’s ID as the service spells it. It’s saved with this provider on $host."
            else "Type the model’s ID as ${chosen.name(p.id, p.name)} spells it. HQ offers it in the model menus.",
            validate = { if (it.isBlank()) "Type the model’s ID." else if (it.length > 200) "Keep it to 200 characters." else null },
            onSave = { typed ->
                addingModel = false
                val id = typed.trim()
                if (own != null) run("Couldn’t add the model.", null) {
                    CustomProviderApi(conn).save(CustomProviderDraft.of(own).copy(addModels = listOf(id)))
                    prefs.setHidden(p.id, listOf(id), hide = false)
                } else prefs.addExtra(p.id, id)
            },
            onDismiss = { addingModel = false },
        )
    }
    removeEntry?.let { e ->
        val name = ProviderLogic.displayName(e, p.id, p.pool.indexOf(e) + 1)
        ConfirmDialog(
            "Remove $name?", "Hermes removes this credential from ${p.name}’s rotation on $host.", "Remove", destructive = true,
            onConfirm = {
                removeEntry = null
                run("Couldn’t remove the account.", null) { wire.removePoolEntry(poolKey, e.index) }
            },
            onDismiss = { removeEntry = null },
        )
    }
    if (pickStrategy) {
        ChoiceDialog(
            "When an Account Runs Out", ProviderLogic.strategies.map { it.first to it.second }, strategy ?: "fill_first",
            lines = ProviderLogic.strategies.associate { it.first to it.third },
            onPick = { v ->
                pickStrategy = false
                val before = strategy
                strategy = v
                run("Couldn’t save the rule.", null) {
                    try { wire.setStrategy(poolKey, v) } catch (e: Exception) { strategy = before; throw e }
                }
            },
            onDismiss = { pickStrategy = false },
        )
    }
    if (addKey) {
        AddKeyDialog(p.name, ProviderLogic.keyPlaceholder(p.id), onDismiss = { addKey = false }) { label, key ->
            addKey = false
            run("Couldn’t add the key.", null) { wire.addPoolKey(poolKey, key, label) }
        }
    }
    if (addAccount) AddAccountDialog(p.id, p.name, host, onDismiss = { addAccount = false },
        onTerminal = if (conn.http.isDemo) null else ({ command -> addAccount = false; terminal = command }))
    confirmOut?.let { mode ->
        val a = account
        if (a != null) {
            val (title, message, action) = when (mode) {
                "sign_out" -> Triple(a.signOutLabel ?: "Sign Out", a.signOutConfirm ?: "Sign out on $host without revoking the provider grant.", a.signOutLabel ?: "Sign Out")
                "disconnect" -> Triple(a.disconnectLabel ?: "Disconnect", a.disconnectConfirm ?: "Sign out and revoke the OAuth grant for ${a.name}.", a.disconnectLabel ?: "Disconnect")
                else -> Triple("${a.signOutLabel ?: "Sign Out"} of ${a.name}?", a.signOutConfirm ?: "Hermes on $host forgets this sign-in. Bots that use ${a.name} stop working until you sign in again there.", a.signOutLabel ?: "Sign Out")
            }
            ConfirmDialog(
                title, message, action, destructive = mode != "sign_out",
                onConfirm = {
                    confirmOut = null
                    run("Couldn’t sign out.", null) { wire.signOut(a.id, if (mode == "plain") null else mode) }
                },
                onDismiss = { confirmOut = null },
            )
        }
    }
}

/** A backup API key for the pool: a label and a masked key, sent once. */
@Composable
private fun AddKeyDialog(provider: String, placeholder: String, onDismiss: () -> Unit, onAdd: (label: String?, key: String) -> Unit) {
    var label by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    HQAlert(
        onDismissRequest = onDismiss,
        title = { Text("$provider API Key") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                net.sitekings.hermeshq.ui.kit.HQField(label, { label = it }, singleLine = true, placeholder = { Text("Label (e.g. Backup API Key)") }, modifier = Modifier.fillMaxWidth())
                net.sitekings.hermeshq.ui.kit.HQField(
                    key, { key = it }, singleLine = true, placeholder = { Text(placeholder) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Saved directly in $provider’s rotation on your gateway, never stored in HQ.", style = HQType.footnote, color = HQColors.label2)
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(label.trim().takeIf { it.isNotEmpty() }, key.trim()) }, enabled = key.isNotBlank()) { Text("Add API Key") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Another OAuth account has no gateway start route: this shows the command to run on the gateway's computer. */
@Composable
private fun AddAccountDialog(providerId: String, name: String, host: String, onDismiss: () -> Unit, onTerminal: ((String) -> Unit)? = null) {
    val context = LocalContext.current
    var label by remember { mutableStateOf("") }
    val command = ProviderLogic.oauthAddCommand(providerId, label)
    HQAlert(
        onDismissRequest = onDismiss,
        title = { Text("Add $name Account") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                net.sitekings.hermeshq.ui.kit.HQField(label, { label = it }, singleLine = true, placeholder = { Text("Nickname (e.g. Work, Personal)") }, modifier = Modifier.fillMaxWidth())
                Text(command, style = HQType.body, color = HQColors.label)
                if (onTerminal != null) {
                    Text("Sign In in Terminal", style = HQType.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = HQColors.tint,
                        modifier = Modifier.fillMaxWidth().clickable(onClick = { onTerminal(command) }).padding(vertical = 6.dp))
                    Text("Opens HQ’s Terminal and runs the sign-in flow automatically. When you finish and close Terminal, the new account appears here right away.",
                        style = HQType.footnote, color = HQColors.label2)
                } else Text("Run this command on $host, complete the browser sign-in, then pull to refresh.", style = HQType.footnote, color = HQColors.label2)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("command", command))
            }) { Text("Copy") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

// ---- OAuth sign-in -------------------------------------------------------------------------------------------------

/**
 * The browser sign-in. PKCE (Anthropic): start, open the https page, poll every 2 s, or paste the callback URL or code.
 * Device code (Nous): start, open the page, show the code, poll at its interval until it expires. Dismissing before it
 * finishes cancels the session on the gateway.
 */
@Composable
private fun OAuthSignInSheet(
    wire: ProviderWire, row: OAuthRow, providerName: String, host: String, device: Boolean,
    onClose: () -> Unit, onSignedIn: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var session by remember { mutableStateOf<String?>(null) }
    var url by remember { mutableStateOf<String?>(null) }
    var userCode by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var starting by remember { mutableStateOf(true) }
    var finished by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    var submitting by remember { mutableStateOf(false) }
    val label = row.signInLabel ?: "Sign In"

    DisposableEffect(Unit) {
        onDispose {
            val s = session
            if (!finished && s != null) {
                // Errors are ignored: the gateway drops an abandoned session by itself.
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { runCatching { wire.cancel(s) } }
            }
        }
    }

    fun succeeded() { finished = true; Haptics.success(context); onSignedIn() }

    LaunchedEffect(row.id) {
        val id = row.id
        val started = try { wire.start(id) } catch (e: Exception) {
            if (e is CancellationException) throw e
            message = SettingsApi.errorText(e); starting = false; return@LaunchedEffect
        }
        val sid = started.str("session_id")?.takeIf { it.isNotBlank() }
        val pageRaw = if (device) started.str("verification_url") ?: started.str("verification_uri_complete") ?: started.str("verification_uri")
        else started.str("auth_url") ?: started.str("verification_uri_complete") ?: started.str("verification_uri")
        val page = ProviderLogic.safeAuthUrl(pageRaw)
        if (sid == null || (pageRaw != null && page == null)) { message = BotMetaWrite.notSavedReason; starting = false; return@LaunchedEffect }
        session = sid; url = page; userCode = started.str("user_code"); starting = false
        page?.let { openUrl(context, it) }
        val interval = if (device) maxOf(2.0, started.double("poll_interval") ?: 5.0) else 2.0
        val deadline = if (device) (started.double("expires_in") ?: 900.0) else Double.MAX_VALUE
        val began = System.nanoTime()
        while (true) {
            delay((interval * 1000).toLong())
            if (device && (System.nanoTime() - began) / 1e9 >= deadline) { message = "The sign-in timed out. Try again."; return@LaunchedEffect }
            val answer = try { wire.poll(id, sid) } catch (e: Exception) { if (e is CancellationException) throw e; null } ?: continue
            val status = answer.str("status")?.lowercase() ?: if (answer.bool("ok") == true) "approved" else "error"
            when {
                status == "approved" || status == "ok" -> { succeeded(); return@LaunchedEffect }
                status == "pending" -> Unit
                device && status == "denied" -> { message = "The sign-in was turned down on the Nous page."; return@LaunchedEffect }
                device && status == "expired" -> { message = "The sign-in timed out. Try again."; return@LaunchedEffect }
                device -> { message = answer.str("error_message") ?: "Nous didn’t finish the sign-in. Try again."; return@LaunchedEffect }
                else -> {
                    message = answer.str("message") ?: answer.str("detail") ?: answer.str("error") ?: "Sign-in did not complete ($status)."
                    return@LaunchedEffect
                }
            }
        }
    }

    SheetPage("$label — $providerName", "Cancel", onLeading = onClose) {
        when {
            starting -> item { SectionFooter("Starting sign-in…") }
            session == null -> item { FailureCard(message ?: BotMetaWrite.notSavedReason, onRetry = null, onDismiss = onClose) }
            else -> {
                if (device) {
                    group("device", header = "Approve the sign-in on the Nous page.",
                        footer = userCode?.let { "Check the page shows the code $it. This updates by itself once you’ve approved." }) {
                        url?.let { u -> ActionRow("Open Sign-In Page in Browser") { openUrl(context, u) } }
                    }
                } else {
                    group("step1", header = "Step 1 · Authorize in Browser") {
                        url?.let { u -> ActionRow("Open Sign-In Page in Browser") { openUrl(context, u) } }
                        userCode?.let { InfoRow("Verification Code", it) }
                    }
                    group("step2", header = "Step 2 · Finish Sign-In",
                        footer = "If the browser redirects back to $host automatically, this sheet finishes on its own. Otherwise paste the callback URL or authorization code above.") {
                        // A pasted code is a credential: masked, sent once, never logged.
                        net.sitekings.hermeshq.ui.kit.HQField(
                            pasted, { pasted = it }, singleLine = true, placeholder = { Text("Paste callback URL or code") },
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        ActionRow(if (submitting) "Completing Sign-In…" else "Complete Sign-In", enabled = pasted.isNotBlank() && !submitting) {
                            val sid = session ?: return@ActionRow
                            submitting = true; message = null
                            scope.launch {
                                try {
                                    val a = wire.submit(row.id, sid, pasted.trim())
                                    val status = a?.str("status")?.lowercase() ?: if (a?.bool("ok") == true) "approved" else "error"
                                    if (status == "approved" || status == "ok") succeeded()
                                    else message = a?.str("message") ?: a?.str("error") ?: "Sign-in was not accepted ($status)."
                                } catch (e: Exception) {
                                    if (e is CancellationException) throw e
                                    message = SettingsApi.errorText(e)
                                } finally { submitting = false }
                            }
                        }
                    }
                }
                message?.let { m -> item { FailureCard(m, onRetry = null, onDismiss = if (device) onClose else ({ message = null })) } }
            }
        }
    }
}
