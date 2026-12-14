package net.sitekings.hermeshq.settings

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.str
import org.json.JSONArray
import org.json.JSONObject

// [custom-providers] Your own providers (upstream HermesKit/Settings/CustomProviders.swift, ProviderPresets.swift and
// App/Settings/Config/AddProviderPages.swift, CustomProviderPages.swift): OpenAI-compatible services added by hand, kept
// in the gateway's config.yaml under `providers:`, through the Hermes desktop app's Custom Endpoints calls:
//   GET    /api/providers/custom-endpoints                {endpoints: [row], current: {...}}
//   POST   /api/providers/custom-endpoints {draft}        add or edit (`id` keeps an edit on its own entry)
//   POST   /api/providers/custom-endpoints/validate       Test Connection
//   DELETE /api/providers/custom-endpoints/{id}
// A key is sent only when typed (left out: kept; "": removed). Hermes keeps it in its .env. Nothing here logs a value.
//
// [provider-off] Show in Model Menus and a provider's name are HQ's own (`ProviderPrefs`), kept on this phone per gateway.

/** How Hermes talks to the service (`api_mode`); automatic lets Hermes work it out from the address. */
enum class CustomProviderMode(val wire: String, val title: String) {
    AUTOMATIC("", "Automatic"),
    CHAT_COMPLETIONS("chat_completions", "Chat Completions"),
    RESPONSES("codex_responses", "Responses API"),
    ANTHROPIC("anthropic_messages", "Anthropic Messages");

    companion object { fun of(raw: String?): CustomProviderMode = entries.firstOrNull { it.wire == (raw ?: "") } ?: AUTOMATIC }
}

private fun JsonObject.trimmedText(key: String): String? = str(key)?.trim()?.takeIf { it.isNotEmpty() }

/** One row of `GET /api/providers/custom-endpoints`. */
data class CustomProvider(
    val id: String, val name: String, val baseUrl: String, val model: String, val models: List<String> = emptyList(),
    val mode: CustomProviderMode = CustomProviderMode.AUTOMATIC, val contextLength: Int? = null, val discoverModels: Boolean = true,
    val hasKey: Boolean = false, val isCurrent: Boolean = false, val source: String = "providers",
) {
    /** The default model's own address isn't an entry: there's nothing to delete. */
    val canDelete: Boolean get() = source != "direct-config"

    companion object {
        fun from(o: JsonObject): CustomProvider? {
            val id = o.trimmedText("id") ?: return null
            val base = o.trimmedText("base_url") ?: return null
            val model = o.trimmedText("model") ?: ""
            val models = ArrayList<String>()
            (o.arr("models") ?: JsonArray(emptyList())).mapNotNull { it.asStr()?.trim()?.takeIf(String::isNotEmpty) }.forEach { if (it !in models) models += it }
            if (model.isNotEmpty() && model !in models) models.add(0, model)
            return CustomProvider(
                id, o.trimmedText("name") ?: id, base, model, models, CustomProviderMode.of(o.str("api_mode")),
                o.int("context_length")?.takeIf { it > 0 }, o.bool("discover_models") ?: true, o.bool("has_api_key") ?: false,
                o.bool("is_current") ?: false, o.str("source") ?: "providers",
            )
        }

        fun list(answer: JsonElement?): List<CustomProvider> = answer.asObj()?.arr("endpoints")?.mapNotNull { it.asObj()?.let(::from) } ?: emptyList()
    }
}

/** The Test Connection answer (`POST …/validate`). */
data class CustomProviderTest(
    val ok: Boolean, val reachable: Boolean = true, val message: String = "", val models: List<String> = emptyList(),
    val modelDetails: List<JsonElement> = emptyList(), val resolvedBaseUrl: String? = null, val transport: CustomProviderMode? = null,
) {
    /** The result in words, under the Test Connection button. */
    val summary: String get() {
        if (!ok) return message.ifEmpty { if (reachable) "The service answered, but not as expected." else "Couldn’t reach this address." }
        val via = transport?.let { if (it == CustomProviderMode.AUTOMATIC) "" else " using ${it.title}" } ?: ""
        return when (models.size) {
            0 -> "Connected$via."
            1 -> "Connected$via. Found 1 model."
            else -> "Connected$via. Found ${models.size} models."
        }
    }

    companion object {
        fun from(answer: JsonElement?): CustomProviderTest {
            val o = answer.asObj() ?: return CustomProviderTest(ok = false, reachable = false)
            return CustomProviderTest(
                ok = o.bool("ok") ?: false, reachable = o.bool("reachable") ?: false, message = o.trimmedText("message") ?: "",
                models = o.arr("models")?.mapNotNull { it.asStr()?.trim()?.takeIf(String::isNotEmpty) } ?: emptyList(),
                modelDetails = o.arr("model_details") ?: emptyList(), resolvedBaseUrl = o.trimmedText("resolved_base_url"),
                transport = o.str("transport_checked")?.let { raw -> CustomProviderMode.entries.firstOrNull { it.wire == raw } },
            )
        }
    }
}

/** The provider page's fields, and the body Save sends. */
data class CustomProviderDraft(
    /** The entry being edited; "" while new (Hermes makes one from the name). */
    val id: String = "",
    val name: String = "",
    val baseUrl: String = "",
    val model: String = "",
    /** Every model the page knows (saved, found by Test Connection, typed): the Default Model choices. Not sent. */
    val models: List<String> = emptyList(),
    val modelDetails: List<JsonElement> = emptyList(),
    val mode: CustomProviderMode = CustomProviderMode.AUTOMATIC,
    /** Typed digits; "" clears a saved pin when editing a provider that had one. */
    val contextLength: String = "",
    val hadContextLength: Boolean = false,
    val discoverModels: Boolean = true,
    /** A new key, typed; "" sends none (the saved one stays). */
    val key: String = "",
    /** Remove Key: sends "" so the gateway deletes it. */
    val removeKey: Boolean = false,
    /** Add Model…: ids typed, sent as `models`, which Hermes adds to the endpoint's saved list (it can't take one away). */
    val addModels: List<String> = emptyList(),
) {
    val isNew: Boolean get() = id.isEmpty()

    /** Why the address can't be saved, or null. */
    val addressProblem: String? get() {
        val text = baseUrl.trim()
        if (text.isEmpty()) return null
        val uri = runCatching { java.net.URI(text) }.getOrNull()
        val scheme = uri?.scheme?.lowercase()
        return if (uri == null || (scheme != "http" && scheme != "https") || uri.host.isNullOrEmpty()) "Enter the whole address, starting with http:// or https://." else null
    }

    /** The typed context window, null when empty or not a number. */
    val contextValue: Int? get() = contextLength.trim().toIntOrNull()?.takeIf { it > 0 }

    val contextProblem: String? get() = if (contextLength.trim().isEmpty() || contextValue != null) null else "Enter a whole number of tokens, like 128000."

    val canSave: Boolean get() = name.isNotBlank() && baseUrl.isNotBlank() && model.isNotBlank() && addressProblem == null && contextProblem == null

    /** Something Save would change: a field, a typed key or Remove Key. */
    fun differs(from: CustomProviderDraft): Boolean = compared() != from.compared()

    private fun compared() = copy(
        name = name.trim(), baseUrl = baseUrl.trim().trimEnd('/'), model = model.trim(), contextLength = contextLength.trim(),
        key = key.trim(), models = emptyList(), modelDetails = emptyList(), addModels = emptyList(),
    )

    /** Makes [picked] the default model, adding it to the choices when it is new. */
    fun choose(picked: String): CustomProviderDraft {
        val m = picked.trim()
        if (m.isEmpty()) return this
        return copy(model = m, models = if (m in models) models else models + m)
    }

    /** What Test Connection found: its models join the list, its address replaces a typed root, the first model is the default when there is none. */
    fun apply(test: CustomProviderTest): CustomProviderDraft {
        if (!test.ok) return this
        val merged = models + test.models.filter { it !in models }
        val resolved = test.resolvedBaseUrl?.takeIf { it != baseUrl.trim().trimEnd('/') } ?: baseUrl
        return copy(models = merged, modelDetails = test.modelDetails, baseUrl = resolved, model = model.ifBlank { test.models.firstOrNull() ?: "" })
    }

    /** `POST /api/providers/custom-endpoints` (and `…/validate`, which reads the same fields). */
    fun body(): JsonObject = buildJsonObject {
        put("name", name.trim())
        put("base_url", baseUrl.trim().trimEnd('/'))
        put("model", model.trim())
        put("api_mode", mode.wire)
        put("discover_models", discoverModels)
        put("make_default", false)
        if (id.isNotEmpty()) put("id", id)
        val typed = key.trim()
        if (typed.isNotEmpty()) put("api_key", typed) else if (removeKey) put("api_key", "")
        val context = contextValue
        if (context != null) put("context_length", context)
        else if (!isNew && hadContextLength && contextLength.trim().isEmpty()) put("context_length", JsonNull)
        // Only the default's routing goes (an alias is saved as what it stands for), never the whole catalogue.
        val chosen = modelDetails.filter { row ->
            val o = row.asObj() ?: return@filter false
            o.str("id")?.trim() == model.trim() && o.keys.any { it != "id" }
        }
        if (chosen.isNotEmpty()) put("model_details", JsonArray(chosen))
        val added = addModels.map { it.trim() }.filter { it.isNotEmpty() }
        if (added.isNotEmpty()) put("models", JsonArray(added.map { JsonPrimitive(it) }))
    }

    companion object {
        fun of(p: CustomProvider) = CustomProviderDraft(
            id = p.id, name = p.name, baseUrl = p.baseUrl, model = p.model, models = p.models, mode = p.mode,
            contextLength = p.contextLength?.toString() ?: "", hadContextLength = p.contextLength != null, discoverModels = p.discoverModels,
        )
    }
}

/** A well-known OpenAI-compatible service the Add Provider chooser offers (checked 2026-11-04 upstream). */
data class ProviderPreset(
    val id: String, val name: String, val baseUrl: String, val detail: String, val local: Boolean = false,
    /** Hermes' own key for this service, used instead of an entry when the gateway lists it as a provider key. */
    val envKey: String? = null,
) {
    val draft: CustomProviderDraft get() = CustomProviderDraft(name = name, baseUrl = baseUrl)
    val host: String? get() = runCatching { java.net.URI(baseUrl).host?.lowercase() }.getOrNull()
    val port: Int get() = runCatching { java.net.URI(baseUrl).port }.getOrDefault(-1)

    companion object {
        val ALL = listOf(
            ProviderPreset("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "Hundreds of models with one key", envKey = "OPENROUTER_API_KEY"),
            ProviderPreset("together", "Together AI", "https://api.together.xyz/v1", "Open models, hosted"),
            ProviderPreset("groq", "Groq", "https://api.groq.com/openai/v1", "Very fast open models"),
            ProviderPreset("deepseek", "DeepSeek", "https://api.deepseek.com/v1", "DeepSeek’s own models", envKey = "DEEPSEEK_API_KEY"),
            ProviderPreset("fireworks", "Fireworks AI", "https://api.fireworks.ai/inference/v1", "Open models, hosted", envKey = "FIREWORKS_API_KEY"),
            ProviderPreset("mistral", "Mistral", "https://api.mistral.ai/v1", "Mistral’s own models"),
            ProviderPreset("ollama", "Ollama", "http://127.0.0.1:11434/v1", "Models you run with Ollama", local = true),
            ProviderPreset("lmstudio", "LM Studio", "http://127.0.0.1:1234/v1", "Models you run with LM Studio", local = true),
        )
        val online get() = ALL.filter { !it.local }
        val local get() = ALL.filter { it.local }
    }
}

/** What picking a choice opens. */
sealed class ProviderAddRoute {
    /** One of Hermes' own provider keys, pasted in place. */
    data class Key(val key: EnvKey) : ProviderAddRoute()
    data class Custom(val draft: CustomProviderDraft) : ProviderAddRoute()
}

object ProviderAdding {
    /** The gateway's provider key a preset opens, or an entry with its name and address. */
    fun route(preset: ProviderPreset, keys: List<EnvKey>): ProviderAddRoute {
        val key = preset.envKey?.let { name -> keys.firstOrNull { it.key == name && it.category == "provider" } }
        return if (key != null) ProviderAddRoute.Key(key) else ProviderAddRoute.Custom(preset.draft)
    }

    /** Is the preset's service added already: its key set, or one of your providers at its address? */
    fun isAdded(preset: ProviderPreset, keys: List<EnvKey>, custom: List<CustomProvider>): Boolean {
        val r = route(preset, keys)
        if (r is ProviderAddRoute.Key) return r.key.isSet
        val host = preset.host ?: return false
        return custom.any { p ->
            val uri = runCatching { java.net.URI(p.baseUrl) }.getOrNull() ?: return@any false
            // A local server is told apart by its port (Ollama 11434, LM Studio 1234 on the same computer).
            uri.host?.lowercase() == host && (!preset.local || uri.port == preset.port)
        }
    }

    /** Hermes' built-in provider keys a person can paste (secret `*_API_KEY`s), without those a preset already opens. */
    fun builtIns(keys: List<EnvKey>): List<EnvKey> {
        val presetKeys = ProviderPreset.ALL.mapNotNull { it.envKey }.toSet()
        return keys.filter { it.category == "provider" && it.isPassword && it.key.endsWith("_API_KEY") && it.key !in presetKeys }
    }

    /** "OPENAI_API_KEY" → "OpenAI"-ish: the description's first words, else the key without its suffix. */
    fun builtInName(key: EnvKey): String =
        key.description?.substringBefore(" API key")?.substringBefore(" api key")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 32 }
            ?: ConfigRenderer.pretty(key.key.removeSuffix("_API_KEY").lowercase())
}

/** The custom-endpoint calls. Nothing here logs a value. */
class CustomProviderApi(private val conn: GatewayConnection) {
    private val http get() = conn.http
    private val base = "/api/providers/custom-endpoints"

    suspend fun list(): List<CustomProvider> = CustomProvider.list(http.json("GET", base))

    /** Adds or edits one; answers the list as it now stands. */
    suspend fun save(draft: CustomProviderDraft): List<CustomProvider> {
        val answer = http.json("POST", base, body = draft.body())
        if (answer.asObj()?.bool("ok") == false) throw SettingsRefused()
        return CustomProvider.list(answer)
    }

    suspend fun test(draft: CustomProviderDraft): CustomProviderTest = CustomProviderTest.from(http.json("POST", "$base/validate", body = draft.body(), timeoutS = 45))

    suspend fun delete(id: String): List<CustomProvider> {
        val answer = http.json("DELETE", "$base/${SettingsApi.segment(id)}")
        if (answer.asObj()?.bool("ok") == false) throw SettingsRefused()
        return CustomProvider.list(answer)
    }
}

/**
 * HQ's own provider choices (upstream `ProviderPrefs`), on this phone per gateway: providers turned off (out of every
 * model menu, their keys untouched) and names given in HQ. A pick still sends the real ids.
 */
class ProviderPrefs(context: Context, private val account: String) {
    private val prefs = context.getSharedPreferences("provider_prefs", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<State> = _state

    /**
     * [hidden] `provider::model` keys (provider lowercased) left out of the model menus: Hermes Desktop's model lists,
     * brought in by the cross-app sync (`UiPreferencesSync`). The model in use still shows.
     */
    data class State(
        val off: Set<String> = emptySet(), val names: Map<String, String> = emptyMap(), val hidden: Set<String> = emptySet(),
        /** `provider::model` → the name HQ shows for it (Rename Model). */
        val modelNames: Map<String, String> = emptyMap(),
        /** Provider key → model ids added by hand (Add Model…), in the order added. */
        val extras: Map<String, List<String>> = emptyMap(),
    ) {
        fun isOff(id: String) = ProviderLogic.key(id) in off
        fun name(id: String, original: String) = names[ProviderLogic.key(id)] ?: original
        fun isHidden(id: String, model: String) = "${ProviderLogic.key(id)}::${model.trim()}" in hidden
        /** The name given to [model] under provider [id]; null when it has none. */
        fun modelName(id: String, model: String): String? = modelNames["${ProviderLogic.key(id)}::${model.trim()}"]
        /** A model's name when only its id is known: the one name given to it, if every provider that renamed it agrees. */
        fun modelNameAny(model: String): String? {
            val suffix = "::${model.trim()}"
            if (modelNames.isEmpty() || suffix == "::") return null
            return modelNames.entries.filter { it.key.endsWith(suffix) }.map { it.value }.toSet().singleOrNull()
        }
        fun extraModels(id: String): List<String> = extras[ProviderLogic.key(id)] ?: emptyList()
    }

    private fun read(): State {
        fun set(key: String) = runCatching { JSONArray(prefs.getString("$account|$key", "[]")) }.getOrNull()
            ?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()
        val names = runCatching { JSONObject(prefs.getString("$account|names", "{}") ?: "{}") }.getOrNull()
            ?.let { o -> o.keys().asSequence().associateWith { o.getString(it) } } ?: emptyMap()
        val modelNames = runCatching { JSONObject(prefs.getString("$account|modelNames", "{}") ?: "{}") }.getOrNull()
            ?.let { o -> o.keys().asSequence().associateWith { o.getString(it) } } ?: emptyMap()
        val extras = runCatching { JSONObject(prefs.getString("$account|extras", "{}") ?: "{}") }.getOrNull()?.let { o ->
            o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { a -> (0 until a.length()).map { a.getString(it) } } }
        } ?: emptyMap()
        return State(set("off"), names, set("hidden"), modelNames, extras)
    }

    private val listeners = mutableListOf<() -> Unit>()

    /** Called at once on every change of the off providers or hidden models (the cross-app sync); returns a stop. */
    fun listen(onChange: () -> Unit): () -> Unit {
        synchronized(listeners) { listeners += onChange }
        return { synchronized(listeners) { listeners -= onChange } }
    }

    private fun changed() = synchronized(listeners) { listeners.toList() }.forEach { it() }

    fun setOff(id: String, off: Boolean) {
        val k = ProviderLogic.key(id)
        val next = if (off) _state.value.off + k else _state.value.off - k
        if (next == _state.value.off) return
        prefs.edit().putString("$account|off", JSONArray(next.sorted()).toString()).apply()
        _state.value = _state.value.copy(off = next)
        changed()
    }

    /** [visible-models] Shows or hides [models] of provider [id] in every model menu (a provider page's Show switches). */
    fun setHidden(id: String, models: Collection<String>, hide: Boolean) {
        val keys = models.map { "${ProviderLogic.key(id)}::${it.trim()}" }.filter { !it.endsWith("::") }
        val next = if (hide) _state.value.hidden + keys else _state.value.hidden - keys.toSet()
        if (next == _state.value.hidden) return
        prefs.edit().putString("$account|hidden", JSONArray(next.sorted()).toString()).apply()
        _state.value = _state.value.copy(hidden = next)
        changed()
    }

    /** Off providers and hidden models at once (the cross-app sync). */
    fun setVisibility(off: Set<String>, hidden: Set<String>) {
        if (off == _state.value.off && hidden == _state.value.hidden) return
        prefs.edit().putString("$account|off", JSONArray(off.sorted()).toString())
            .putString("$account|hidden", JSONArray(hidden.sorted()).toString()).apply()
        _state.value = _state.value.copy(off = off, hidden = hidden)
        changed()
    }

    /** A name of HQ's own; null or the original resets it. */
    fun setName(id: String, name: String?, original: String) {
        val k = ProviderLogic.key(id)
        val clean = name?.trim()?.takeIf { it.isNotEmpty() && it != original }
        val next = if (clean == null) _state.value.names - k else _state.value.names + (k to clean)
        prefs.edit().putString("$account|names", JSONObject(next).toString()).apply()
        _state.value = _state.value.copy(names = next)
    }

    /** Rename Model: a name of HQ's own for [model] under provider [id]; null, blank or the [original] resets it. */
    fun setModelName(id: String, model: String, name: String?, original: String) {
        val k = "${ProviderLogic.key(id)}::${model.trim()}"
        val clean = name?.trim()?.takeIf { it.isNotEmpty() && it != original }
        val next = if (clean == null) _state.value.modelNames - k else _state.value.modelNames + (k to clean)
        if (next == _state.value.modelNames) return
        prefs.edit().putString("$account|modelNames", JSONObject(next).toString()).apply()
        _state.value = _state.value.copy(modelNames = next)
        publish()
    }

    /** Add Model… on a built-in provider: [model] joins its list in HQ's menus (a hidden one is shown again). */
    fun addExtra(id: String, model: String) {
        val m = model.trim()
        if (m.isEmpty()) return
        val k = ProviderLogic.key(id)
        val list = _state.value.extras[k] ?: emptyList()
        val extras = if (m in list) _state.value.extras else _state.value.extras + (k to (list + m))
        val hidden = _state.value.hidden - "$k::$m"
        if (extras == _state.value.extras && hidden == _state.value.hidden) return
        prefs.edit().putString("$account|extras", extrasJson(extras)).putString("$account|hidden", JSONArray(hidden.sorted()).toString()).apply()
        _state.value = _state.value.copy(extras = extras, hidden = hidden)
        publish()
        changed()
    }

    /** Remove Model: an added model goes, with its name and its hidden mark. */
    fun removeExtra(id: String, model: String) {
        val m = model.trim()
        val k = ProviderLogic.key(id)
        val list = (_state.value.extras[k] ?: return) - m
        val extras = if (list.isEmpty()) _state.value.extras - k else _state.value.extras + (k to list)
        val hidden = _state.value.hidden - "$k::$m"
        val names = _state.value.modelNames - "$k::$m"
        prefs.edit().putString("$account|extras", extrasJson(extras)).putString("$account|hidden", JSONArray(hidden.sorted()).toString())
            .putString("$account|modelNames", JSONObject(names).toString()).apply()
        _state.value = _state.value.copy(extras = extras, hidden = hidden, modelNames = names)
        publish()
        changed()
    }

    private fun extrasJson(extras: Map<String, List<String>>) = JSONObject(extras.mapValues { JSONArray(it.value) }).toString()

    /** The names this account gave models, read from anywhere ([ModelNames.displayName]). */
    private fun publish() { activeNames = _state.value }

    init { activeNames = _state.value }

    companion object {
        /** The account in use's choices, for names read from any thread (iOS `ProviderPrefs.active`). */
        @Volatile var activeNames: State = State()

        /** The model menus' providers: off ones gone (but [keep], the one in use), HQ's names shown. */
        fun apply(options: List<ProviderOption>, state: State, keep: String? = null, keepModel: String? = null): List<ProviderOption> =
            options.filter { !state.isOff(it.slug) || (keep != null && it.slug.equals(keep, ignoreCase = true)) }
                .map { p ->
                    val inUse = keep != null && p.slug.equals(keep, ignoreCase = true)
                    val all = (p.models + state.extraModels(p.slug)).distinct()
                    val models = if (state.hidden.isEmpty()) all else all.filter { m -> !state.isHidden(p.slug, m) || (inUse && m == keepModel) }
                    p.copy(name = state.name(p.slug, p.name), models = models)
                }

        private val cache = HashMap<String, ProviderPrefs>()

        fun get(context: Context, account: String): ProviderPrefs = synchronized(cache) {
            cache.getOrPut(account) { ProviderPrefs(context.applicationContext, account) }.also { activeNames = it.state.value }
        }
    }
}

// ---- Pages ------------------------------------------------------------------------------------------------------

/**
 * Add Provider (upstream `AddProviderPage`): well-known services that fill in a name and address (or open Hermes' own key
 * when it has one built in), local model servers, Other Service…, and the providers Hermes has built in.
 */
@Composable
internal fun AddProviderPage(conn: GatewayConnection, api: SettingsApi, onAdded: () -> Unit, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val custom = remember(conn) { CustomProviderApi(conn) }
    var keys by remember { mutableStateOf<List<EnvKey>?>(null) }
    var mine by remember { mutableStateOf<List<CustomProvider>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    var editing by remember { mutableStateOf<Pair<String, CustomProviderDraft>?>(null) }
    var keyFor by remember { mutableStateOf<Pair<String, EnvKey>?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(reload) {
        try {
            keys = api.env()
            mine = runCatching { custom.list() }.getOrDefault(emptyList())
            error = null
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = SettingsApi.errorText(e) }
    }

    editing?.let { (title, draft) ->
        BackHandler { editing = null }
        CustomProviderEditor(conn, title, draft, saved = null, onSaved = { editing = null; onAdded() }, onBack = { editing = null })
        return
    }

    fun open(route: ProviderAddRoute, title: String) {
        when (route) {
            is ProviderAddRoute.Custom -> editing = title to route.draft
            is ProviderAddRoute.Key -> keyFor = title to route.key
        }
    }

    SettingsPage("Add Provider", onBack) {
        saveError?.let { item { FailureCard(it, onRetry = null, onDismiss = { saveError = null }) } }
        val loadedKeys = keys ?: emptyList()
        group("popular", header = "Popular", footer = "Fills in the name and address; you paste your key.") {
            ProviderPreset.online.forEach { p ->
                val added = ProviderAdding.isAdded(p, loadedKeys, mine)
                NavRow(p.name, if (added) "Added" else null, help = p.detail) { open(ProviderAdding.route(p, loadedKeys), p.name) }
            }
        }
        group("local", header = "On Your Network", footer = "127.0.0.1 is the computer Hermes runs on. If the model server is on another computer, change the address to that computer’s.") {
            ProviderPreset.local.forEach { p ->
                val added = ProviderAdding.isAdded(p, loadedKeys, mine)
                NavRow(p.name, if (added) "Added" else null, help = p.detail) { open(ProviderAdding.route(p, loadedKeys), p.name) }
            }
        }
        group("other", footer = "A company proxy, a self-hosted server or any service that speaks the OpenAI API.") {
            NavRow("Other Service…", help = "Any OpenAI-compatible address") { editing = "New Provider" to CustomProviderDraft() }
        }
        val k = keys
        when {
            k == null && error != null -> item { FailureCard("Couldn’t Load Hermes’s Providers. $error", onRetry = { error = null; reload++ }) }
            k == null -> item { LoadingRow() }
            else -> {
                val builtIns = ProviderAdding.builtIns(k)
                if (builtIns.isNotEmpty()) group("builtin", header = "Built Into Hermes", footer = "Hermes knows these services’ models already. Paste the key from your account with them.") {
                    builtIns.forEach { key ->
                        val name = ProviderAdding.builtInName(key)
                        NavRow(name, if (key.isSet) "Added" else null, help = key.key) { keyFor = name to key }
                    }
                }
            }
        }
    }

    keyFor?.let { (name, key) ->
        TextEditDialog(
            title = "$name API Key", initial = "", secret = true, placeholder = key.key,
            help = "Saved on your gateway. HQ doesn’t keep or show it.",
            validate = { if (it.isBlank()) "Paste the key." else null },
            onSave = { v ->
                keyFor = null
                scope.launch {
                    try { api.setEnv(key.key, v.trim(), providerSetup = true); reload++; onAdded() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        saveError = "Couldn’t save the $name key. ${SettingsApi.errorText(e)}"
                    }
                }
            },
            onDismiss = { keyFor = null },
        )
    }
}

/**
 * One of your own providers, new or saved (upstream `CustomProviderEditor`): Name, Address, Connection, Test Connection,
 * Key, Default Model, Find Models Automatically, Context Window; Remove Provider for a saved one.
 */
@Composable
internal fun CustomProviderEditor(
    conn: GatewayConnection, title: String, original: CustomProviderDraft, saved: CustomProvider?,
    onSaved: () -> Unit, onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val api = remember(conn) { CustomProviderApi(conn) }
    var draft by remember { mutableStateOf(original) }
    var busy by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var test by remember { mutableStateOf<CustomProviderTest?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<String?>(null) }   // which field's dialog is up
    var pickModel by remember { mutableStateOf(false) }
    var pickMode by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    val host = conn.http.account.displayHost

    fun leave() { if (draft.differs(original) && !busy) discard = true else if (!busy) onBack() }
    BackHandler { leave() }

    fun runTest() {
        testing = true; test = null
        scope.launch {
            try { val t = api.test(draft); test = t; draft = draft.apply(t) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                test = CustomProviderTest(ok = false, reachable = false, message = SettingsApi.errorText(e))
            } finally { testing = false }
        }
    }

    fun save() {
        busy = true; failure = null
        scope.launch {
            try { api.save(draft); onSaved() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                failure = "Couldn’t save ${draft.name.trim().ifEmpty { "the provider" }}. ${SettingsApi.errorText(e)}"
            } finally { busy = false }
        }
    }

    SheetPage(
        title, leading = "Cancel", onLeading = ::leave,
        trailing = when { busy -> "Saving…"; original.isNew -> "Add"; else -> "Save" },
        trailingEnabled = !busy && draft.canSave && (original.isNew || draft.differs(original)), onTrailing = ::save,
    ) {
        failure?.let { item { FailureCard(it, onRetry = ::save, onDismiss = { failure = null }) } }
        group("service", footer = draft.addressProblem ?: "The address usually ends in /v1.") {
            NavRow("Name", draft.name.ifBlank { "Required" }, enabled = !busy, chevron = false) { edit = "name" }
            NavRow("Address", draft.baseUrl.ifBlank { "Required" }, enabled = !busy, chevron = false) { edit = "address" }
            NavRow("Connection", draft.mode.title, enabled = !busy) { pickMode = true }
        }
        group("test", footer = test?.summary ?: "Automatic suits most services. Pick another only if the service says it needs it.") {
            ActionRow(if (testing) "Testing…" else "Test Connection", enabled = !testing && !busy && draft.baseUrl.isNotBlank() && draft.addressProblem == null) { runTest() }
        }
        group("key", header = "Key", footer = "Saved on $host, never in HQ.") {
            val value = when {
                draft.key.isNotBlank() -> "Typed"
                draft.removeKey -> "Removed when you save"
                saved?.hasKey == true -> "Saved · tap to replace"
                else -> "Optional"
            }
            NavRow("API Key", value, enabled = !busy, chevron = false) { edit = "key" }
            if (saved?.hasKey == true) {
                if (draft.removeKey) ActionRow("Keep Saved Key", enabled = !busy) { draft = draft.copy(removeKey = false) }
                else ActionRow("Remove Key", destructive = true, enabled = !busy) { draft = draft.copy(removeKey = true, key = "") }
            }
        }
        group("models", header = "Models") {
            NavRow("Default Model", draft.model.ifBlank { "Required" }, enabled = !busy) { pickModel = true }
            SwitchRow("Find Models Automatically", draft.discoverModels, enabled = !busy) { draft = draft.copy(discoverModels = it) }
            NavRow("Context Window", draft.contextLength.ifBlank { "Automatic" }, enabled = !busy, chevron = false) { edit = "context" }
        }
        if (saved != null && saved.canDelete) group("remove", footer = "Removes it and its saved key from $host.") {
            ActionRow("Remove Provider", destructive = true, enabled = !busy) { confirmDelete = true }
        }
    }

    when (edit) {
        "name" -> TextEditDialog("Name", draft.name, placeholder = "e.g. Home Server", onSave = { draft = draft.copy(name = it.trim()); edit = null }, onDismiss = { edit = null })
        "address" -> TextEditDialog(
            "Address", draft.baseUrl, placeholder = "http://127.0.0.1:8080/v1",
            validate = { draft.copy(baseUrl = it).addressProblem },
            onSave = { draft = draft.copy(baseUrl = it.trim()); test = null; edit = null }, onDismiss = { edit = null },
        )
        "key" -> TextEditDialog(
            "API Key", "", secret = true, placeholder = if (saved?.hasKey == true) "Type a new key to replace it" else "Optional",
            help = "Sent to $host once. HQ doesn’t keep or show it.",
            onSave = { draft = draft.copy(key = it.trim(), removeKey = false); edit = null }, onDismiss = { edit = null },
        )
        "context" -> TextEditDialog(
            "Context Window", draft.contextLength, placeholder = "Automatic", numeric = true,
            validate = { draft.copy(contextLength = it).contextProblem },
            onSave = { draft = draft.copy(contextLength = it.trim()); edit = null }, onDismiss = { edit = null },
        )
        "model" -> TextEditDialog(
            "Another Model", "", placeholder = "Model name", saveLabel = "Use This Model",
            validate = { if (it.isBlank()) "Type a model name." else null },
            onSave = { draft = draft.choose(it); edit = null }, onDismiss = { edit = null },
        )
    }
    if (pickMode) ChoiceDialog(
        "Connection", CustomProviderMode.entries.map { it.name to it.title }, draft.mode.name,
        onPick = { draft = draft.copy(mode = CustomProviderMode.valueOf(it)); pickMode = false }, onDismiss = { pickMode = false },
    )
    if (pickModel) ChoiceDialog(
        "Default Model", draft.models.map { it to it } + ("\u0000other" to "Another Model…"), draft.model,
        onPick = { picked -> pickModel = false; if (picked == "\u0000other") edit = "model" else draft = draft.choose(picked) },
        onDismiss = { pickModel = false },
    )
    if (confirmDelete && saved != null) ConfirmDialog(
        "Remove ${saved.name}?", "Hermes on $host forgets this provider and its key. Bots that use it stop working until you pick another model.",
        "Remove", destructive = true,
        onConfirm = {
            confirmDelete = false; busy = true
            scope.launch {
                try { api.delete(saved.id); onSaved() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    failure = "Couldn’t remove ${saved.name}. ${SettingsApi.errorText(e)}"
                } finally { busy = false }
            }
        },
        onDismiss = { confirmDelete = false },
    )
    if (discard) ConfirmDialog(
        "Discard Changes?", "Your changes to this provider aren’t saved.", "Discard Changes", destructive = true,
        onConfirm = { discard = false; onBack() }, onDismiss = { discard = false },
    )
}
