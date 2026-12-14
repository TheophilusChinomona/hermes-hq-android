package net.sitekings.hermeshq.models

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import net.sitekings.hermeshq.net.HermesJson

/** A model as the menus show it (upstream `ModelChoice`): its id, its name, its provider and the provider's name. */
data class ModelEntry(val id: String, val name: String, val provider: String, val providerName: String? = null) {
    /** The `provider::model` key favourites and presets use. */
    val key: String get() = ModelPrefs.key(provider, id)
}

/** Reasoning and Fast remembered per model (upstream `ModelPreset`, the web's `model-presets`). */
data class ModelPreset(val effort: String? = null, val fast: Boolean? = null)

/**
 * Favourite models, recent models, per-model presets and folded providers (upstream `HermesKit/Store/ModelPrefs.swift`):
 * the web app's stores with the same keys and JSON formats, kept per gateway account as "<web key>|<account>". Every
 * change calls the account's listeners at once (the cross-device sync and the menus), on the caller's thread.
 */
class ModelPrefs internal constructor(private val prefs: SharedPreferences, val accountId: String) {
    private val _version = MutableStateFlow(0)
    /** Bumped on every change, for Compose to redraw the menus. */
    val version: StateFlow<Int> = _version

    private fun storageKey(web: String) = "$web|$accountId"

    private fun posted() {
        _version.value += 1
        val each = synchronized(listeners) { listeners[accountId]?.toList() } ?: return
        each.forEach { it() }
    }

    private fun readJson(web: String): JsonElement? =
        prefs.getString(storageKey(web), null)?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() }

    private fun writeJson(web: String, value: JsonElement?) {
        if (value == null) prefs.edit().remove(storageKey(web)).apply() else prefs.edit().putString(storageKey(web), value.toString()).apply()
    }

    // ---- Favourites (S:favorite-models.ts) --------------------------------------------------------------------------

    /** Starred `provider::model` keys, in starred order. */
    val favorites: List<String>
        get() = (readJson(FAVORITES) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.ifEmpty { null } } ?: emptyList()

    fun setFavorites(keys: List<String>) {
        val seen = HashSet<String>()
        val next = keys.filter { it.isNotEmpty() && seen.add(it) }
        val prior = favorites
        if (next == prior) return
        writeJson(FAVORITES, if (next.isEmpty()) null else JsonArray(next.map(::JsonPrimitive)))
        // A newly added star should not stay masked by a stale per-profile missing-stars list.
        val added = next.toSet() - prior.toSet()
        if (added.isNotEmpty()) removeMissingStars(added)
        posted()
    }

    /** Star (it joins the end) or unstar a model; unstarring matches the provider case-insensitively. */
    fun toggleFavorite(provider: String, model: String) {
        val key = key(provider, model)
        val current = favorites
        if (key in current) { setFavorites(current - key); return }
        val lower = key(provider.lowercase(), model)
        val existing = current.firstOrNull { lowercasedKey(it) == lower }
        setFavorites(if (existing != null) current - existing else current + key)
    }

    fun isFavorite(model: ModelEntry): Boolean = isFavorite(model.provider, model.id)

    fun isFavorite(provider: String, model: String): Boolean {
        val k = key(provider, model)
        val target = lowercasedKey(k)
        return favorites.any { it == k || lowercasedKey(it) == target }
    }

    // ---- Folded providers -------------------------------------------------------------------------------------------

    /** The provider slugs whose sections All Models shows folded to their heading. */
    val foldedProviders: Set<String>
        get() = (readJson(FOLDED) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.ifEmpty { null } }?.toSet() ?: emptySet()

    fun setFoldedProviders(providers: Set<String>) {
        val cleaned = providers.filter { it.isNotEmpty() }.toSet()
        if (cleaned == foldedProviders) return
        writeJson(FOLDED, if (cleaned.isEmpty()) null else JsonArray(cleaned.sorted().map(::JsonPrimitive)))
        posted()
    }

    // ---- Known providers and missing stars (per profile) -------------------------------------------------------------

    private fun profileMap(web: String): MutableMap<String, List<String>>? {
        val o = readJson(web) as? JsonObject ?: return null
        return o.mapValuesTo(LinkedHashMap()) { (_, v) -> (v as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList() }
    }

    private fun writeProfileMap(web: String, map: Map<String, List<String>>) =
        writeJson(web, if (map.isEmpty()) null else JsonObject(map.mapValues { (_, v) -> JsonArray(v.map(::JsonPrimitive)) }))

    /** The providers [profile]'s last catalog listed; null before one was read. */
    fun knownProviders(profile: String): Set<String>? {
        val all = profileMap(KNOWN_PROVIDERS) ?: return null
        val k = normalizeProfile(profile)
        all[k]?.let { return it.toSet() }
        if (k.isEmpty()) all["default"]?.let { return it.toSet() }
        return null
    }

    fun setKnownProviders(slugs: Set<String>, profile: String) {
        val k = normalizeProfile(profile)
        val all = profileMap(KNOWN_PROVIDERS) ?: LinkedHashMap()
        val next = slugs.sorted()
        val hadLegacy = k.isEmpty() && all.containsKey("default")
        if (all[k] == next && !hadLegacy) return
        all[k] = next
        if (k.isEmpty()) all.remove("default")
        writeProfileMap(KNOWN_PROVIDERS, all)
    }

    /** A provider removed in Settings › Providers: no profile lists it from now. */
    fun removeKnownProvider(slug: String) {
        val all = profileMap(KNOWN_PROVIDERS) ?: return
        var changed = false
        for ((p, slugs) in all.toMap()) if (slug in slugs) { all[p] = slugs - slug; changed = true }
        if (changed) writeProfileMap(KNOWN_PROVIDERS, all)
    }

    /** The starred keys [profile]'s last catalog didn't list. */
    fun missingStars(profile: String): Set<String> {
        val all = profileMap(MISSING_STARS) ?: return emptySet()
        val k = normalizeProfile(profile)
        all[k]?.let { return it.toSet() }
        if (k.isEmpty()) all["default"]?.let { return it.toSet() }
        return emptySet()
    }

    fun setMissingStars(keys: Set<String>, profile: String) {
        val k = normalizeProfile(profile)
        val all = profileMap(MISSING_STARS) ?: LinkedHashMap()
        val next = keys.sorted()
        val hadLegacy = k.isEmpty() && all.containsKey("default")
        if ((all[k] ?: emptyList()) == next && !hadLegacy) return
        if (next.isEmpty()) all.remove(k) else all[k] = next
        if (k.isEmpty()) all.remove("default")
        writeProfileMap(MISSING_STARS, all)
    }

    fun removeMissingStars(keys: Set<String>) {
        if (keys.isEmpty()) return
        val all = profileMap(MISSING_STARS) ?: return
        var changed = false
        for ((p, rows) in all.toMap()) {
            val kept = rows.filter { it !in keys }
            if (kept.size != rows.size) { if (kept.isEmpty()) all.remove(p) else all[p] = kept; changed = true }
        }
        if (changed) writeProfileMap(MISSING_STARS, all)
    }

    fun clearMissingStars() { prefs.edit().remove(storageKey(MISSING_STARS)).apply() }

    /** [sync] Another device's lists were written underneath: the menus and the desktop sync hear of it. */
    fun changedElsewhere() = posted()

    /** Settings › Chat › Clear Favorite & Recent Models. */
    fun clearFavoritesAndRecents() {
        prefs.edit().remove(storageKey(FAVORITES)).remove(storageKey(RECENTS)).remove(storageKey(MISSING_STARS)).apply()
        posted()
    }

    // ---- Recents (S:ui-chat/title-menu.ts:59-76) ----------------------------------------------------------------------

    /** Newest first, at most three; malformed rows are dropped. */
    val recents: List<ModelEntry>
        get() = (readJson(RECENTS) as? JsonArray)?.mapNotNull { row ->
            val o = row as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val id = s("id") ?: return@mapNotNull null
            val name = s("name") ?: return@mapNotNull null
            val provider = s("provider") ?: return@mapNotNull null
            val pn = o["providerName"]
            if (pn != null && s("providerName") == null) return@mapNotNull null
            ModelEntry(id, name, provider, s("providerName"))
        }?.take(RECENTS_LIMIT) ?: emptyList()

    /** Newest first, the same id and provider once, three at most. */
    fun remember(model: ModelEntry) {
        if (model.id.isEmpty()) return
        val next = (listOf(model) + recents.filter { it.id != model.id || it.provider != model.provider }).take(RECENTS_LIMIT)
        writeJson(RECENTS, JsonArray(next.map { m ->
            JsonObject(buildMap {
                put("id", JsonPrimitive(m.id)); put("name", JsonPrimitive(m.name)); put("provider", JsonPrimitive(m.provider))
                m.providerName?.let { put("providerName", JsonPrimitive(it)) }
            })
        }))
        posted()
    }

    // ---- Presets (V:store/model-presets.ts) -------------------------------------------------------------------------

    val allPresets: Map<String, ModelPreset>
        get() = (readJson(PRESETS) as? JsonObject)?.mapNotNull { (k, v) ->
            val o = v as? JsonObject ?: return@mapNotNull null
            val fast = (o["fast"] as? JsonPrimitive)?.booleanOrNull
                ?: (o["serviceTier"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { it != "normal" }
            k to ModelPreset((o["effort"] as? JsonPrimitive)?.takeIf { it.isString }?.content, fast)
        }?.toMap() ?: emptyMap()

    /** A model's saved Reasoning and Fast (empty when none). */
    fun preset(provider: String, model: String): ModelPreset = allPresets[key(provider, model)] ?: ModelPreset()

    /** Merge-patches one model's preset: null fields leave the stored value. */
    fun setPreset(provider: String, model: String, patch: ModelPreset) {
        val all = allPresets.toMutableMap()
        val k = key(provider, model)
        val merged = all[k] ?: ModelPreset()
        all[k] = ModelPreset(patch.effort ?: merged.effort, patch.fast ?: merged.fast)
        setAllPresets(all)
    }

    /** Replaces one model's preset as a whole (a rollback). */
    fun replacePreset(provider: String, model: String, preset: ModelPreset) {
        setAllPresets(allPresets + (key(provider, model) to preset))
    }

    /** Replaces the whole presets map (the cross-app sync). */
    fun setAllPresets(all: Map<String, ModelPreset>) {
        if (all == allPresets) return
        val o = all.mapNotNull { (k, p) ->
            val m = buildMap<String, JsonElement> {
                p.effort?.let { put("effort", JsonPrimitive(it)) }
                p.fast?.let { put("fast", JsonPrimitive(it)) }
            }
            if (m.isEmpty()) null else k to JsonObject(m)
        }.toMap()
        writeJson(PRESETS, if (o.isEmpty()) null else JsonObject(o))
        posted()
    }

    companion object {
        const val FAVORITES = "hermes.desktop.favorite-models"
        const val RECENTS = "dispatch.chat.recentModels"
        const val PRESETS = "hermes.desktop.model-presets"
        /** Ours, not the web's: the provider sections folded in All Models. */
        const val FOLDED = "hq.models.folded-providers"
        const val KNOWN_PROVIDERS = "hq.models.known-providers"
        const val MISSING_STARS = "hq.models.missing-stars"
        /** Ours, every account: Settings › Chat › Favorites Wait for Models (stored only when on). */
        const val WAIT_FOR_MODELS = "hq.models.waitForCatalog"
        const val RECENTS_LIMIT = 3
        private const val FILE = "model_prefs"
        private val ACCOUNT_KEYS = listOf(FAVORITES, RECENTS, PRESETS, FOLDED, KNOWN_PROVIDERS, MISSING_STARS)

        private val cache = HashMap<String, ModelPrefs>()
        private val listeners = HashMap<String, MutableList<() -> Unit>>()

        fun get(context: Context, accountId: String): ModelPrefs = synchronized(cache) {
            cache.getOrPut(accountId) { ModelPrefs(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE), accountId) }
        }

        /** Called on every change of [accountId]'s stores; the returned function stops it. */
        fun listen(accountId: String, onChange: () -> Unit): () -> Unit {
            synchronized(listeners) { listeners.getOrPut(accountId) { mutableListOf() }.add(onChange) }
            return { synchronized(listeners) { listeners[accountId]?.remove(onChange) } }
        }

        /** [ghost-stars] A new chat's menus list no favourites until its own catalog read answers. Off by default. */
        fun waitForModels(context: Context): Boolean =
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(WAIT_FOR_MODELS, false)

        fun setWaitForModels(context: Context, on: Boolean) {
            val e = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            if (on) e.putBoolean(WAIT_FOR_MODELS, true) else e.remove(WAIT_FOR_MODELS)
            e.apply()
        }

        /** Sign Out or Remove Gateway: this account's stores go. */
        fun forget(context: Context, accountId: String) {
            val e = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            ACCOUNT_KEYS.forEach { e.remove("$it|$accountId") }
            e.apply()
            synchronized(cache) { cache[accountId] }?.posted()
        }

        fun key(provider: String, model: String) = "$provider::$model"

        fun normalizeProfile(profile: String): String = profile.trim().let { if (it.isEmpty() || it == "default") "" else it }

        fun lowercasedKey(key: String): String {
            val at = key.indexOf("::")
            return if (at < 0) key.lowercase() else key.substring(0, at).lowercase() + "::" + key.substring(at + 2)
        }

        /** "Unstars 2 models and forgets 1 recent model. Bots, chats and each bot’s default model stay." */
        fun clearMessage(favorites: Int, recents: Int): String {
            fun count(n: Int, one: String, many: String) = if (n == 1) "1 $one" else "$n $many"
            val what = when {
                favorites == 0 && recents == 0 -> "No models are starred or recent on this device."
                recents == 0 -> "Unstars ${count(favorites, "model", "models")}."
                favorites == 0 -> "Forgets ${count(recents, "recent model", "recent models")}."
                else -> "Unstars ${count(favorites, "model", "models")} and forgets ${count(recents, "recent model", "recent models")}."
            }
            return "$what Bots, chats and each bot’s default model stay."
        }
    }
}
