package net.sitekings.hermeshq.models

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import net.sitekings.hermeshq.net.HermesJson

// [ui-prefs-sync] The pure half of upstream `HermesKit/Store/UiPreferencesSync.swift`: the managed keys of Hermes
// Desktop's `ui-preferences.json`, the snapshot `GET`/`PATCH /api/ui-preferences` answers, upstream's exact 3-way list
// and record rebase (`apps/desktop/src/lib/ui-preferences/merge.ts`) and the model-visibility translation
// (`apps/desktop/src/store/model-visibility.ts`) to and from HQ's provider choices.

object UiPreferencesKeys {
    const val FAVORITE_MODELS = "hermes.desktop.favorite-models"
    const val VISIBLE_MODELS = "hermes.desktop.visible-models"
    const val KNOWN_MODELS = "hermes.desktop.known-models"
    const val COLLAPSED_PROVIDERS = "hermes.desktop.collapsed-providers"
    const val MODEL_PRESETS = "hermes.desktop.model-presets"

    val managed = listOf(FAVORITE_MODELS, VISIBLE_MODELS, KNOWN_MODELS, COLLAPSED_PROVIDERS, MODEL_PRESETS)
}

/** The store as a channel answers it: whether it exists, its generation and revision, and its string values. */
data class UiPreferencesSnapshot(val exists: Boolean, val generation: String = "", val revision: Int = 0, val values: Map<String, String> = emptyMap()) {
    companion object {
        val MISSING = UiPreferencesSnapshot(exists = false)

        fun from(json: JsonElement?): UiPreferencesSnapshot? {
            val o = json as? JsonObject ?: return null
            val values = (o["values"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.takeIf { it.isString }?.let { k to it.content } }?.toMap() ?: emptyMap()
            return UiPreferencesSnapshot(
                exists = (o["exists"] as? JsonPrimitive)?.booleanOrNull ?: true,
                generation = (o["generation"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "",
                revision = (o["revision"] as? JsonPrimitive)?.intOrNull ?: 0,
                values = values,
            )
        }
    }
}

object UiPreferencesMerge {
    /** Two ordered lists without duplicates: [primary]'s order first, then [secondary]'s unseen items. */
    fun unionList(primary: List<String>, secondary: List<String>): List<String> {
        val seen = HashSet<String>()
        return (primary + secondary).filter { it.isNotEmpty() && seen.add(it) }
    }

    /**
     * Upstream `rebaseList`: removals from either [theirs] or [mine] relative to [base] take effect, additions from both
     * survive. Order follows [mine] unless only [theirs] reordered [base].
     */
    fun rebaseList(base: List<String>, theirs: List<String>, mine: List<String>): List<String> {
        val baseSet = base.toSet()
        val theirsSet = theirs.toSet()
        val mineSet = mine.toSet()
        fun reordered(list: List<String>): Boolean {
            val listSet = list.toSet()
            return list.filter { it in baseSet } != base.filter { it in listSet }
        }
        val (first, second) = if (reordered(theirs) && !reordered(mine)) theirs to mine else mine to theirs
        val removed = base.filter { it !in theirsSet || it !in mineSet }.toSet()
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for (item in first) if (item !in removed && seen.add(item)) out += item
        for (item in second) if (item !in seen && item !in baseSet && seen.add(item)) out += item
        return out
    }

    /** Upstream `rebaseRecord`: properties [mine] changed or deleted against [base] win; the rest inherit [theirs]. */
    fun rebaseRecord(base: Map<String, JsonElement>, theirs: Map<String, JsonElement>, mine: Map<String, JsonElement>): Map<String, JsonElement> {
        val result = LinkedHashMap(theirs)
        for (key in base.keys + mine.keys) {
            if (base[key] != mine[key]) {
                val m = mine[key]
                if (m != null) result[key] = m else result.remove(key)
            }
        }
        return result
    }

    private object Unparsable

    private fun parse(raw: String?): Any = if (raw == null) JsonNull else runCatching { HermesJson.parseToJsonElement(raw) }.getOrElse { Unparsable }

    /** Rebases a JSON list or record string from [base] onto [theirs], keeping [mine]'s changes. */
    fun rebaseJSONString(base: String?, theirs: String?, mine: String?): String? {
        if (theirs == base) return mine
        val b = parse(base) as? JsonElement ?: return mine
        val t = parse(theirs) as? JsonElement ?: return mine
        val m = parse(mine) as? JsonElement ?: return mine
        val shape = listOf(b, t, m).firstOrNull { it !is JsonNull } ?: return mine
        if (shape is JsonArray) {
            if (listOf(b, t, m).any { it !is JsonNull && it !is JsonArray }) return mine
            fun strings(e: JsonElement) = (e as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()
            val merged = rebaseList(strings(b), strings(t), strings(m))
            if (mine == null && merged.isEmpty()) return null
            return encodeStringArray(merged)
        }
        if (shape is JsonObject) {
            if (listOf(b, t, m).any { it !is JsonNull && it !is JsonObject }) return mine
            val merged = rebaseRecord(b as? JsonObject ?: emptyMap(), t as? JsonObject ?: emptyMap(), m as? JsonObject ?: emptyMap())
            if (mine == null && merged.isEmpty()) return null
            return encodeJSONObject(merged)
        }
        return mine
    }

    fun decodeStringArray(raw: String?): List<String>? {
        val a = raw?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() } as? JsonArray ?: return null
        return a.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.ifEmpty { null } }
    }

    /** A string array allowing empty-model sentinels (`"provider::"`). */
    fun decodeVisibilitySet(raw: String?): Set<String>? = decodeStringArray(raw)?.toSet()

    fun encodeStringArray(items: List<String>): String = JsonArray(items.map(::JsonPrimitive)).toString()

    fun encodeJSONObject(o: Map<String, JsonElement>): String = JsonObject(o).toString()

    fun decodeObject(raw: String?): Map<String, JsonElement> =
        raw?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() } as? JsonObject ?: emptyMap()
}

/** A provider row of the loaded catalog: its slug and model ids. */
data class CatalogRow(val slug: String, val models: List<String>)

/**
 * HQ's model visibility as upstream `ProviderPrefs.hidden` keeps it: `provider::model` keys left out of the menus, and
 * `provider::*` for a provider turned off. Android keeps the two apart (`ProviderPrefs.State.off` / `.hidden`).
 */
data class VisibilityPrefs(val hidden: Set<String> = emptySet()) {
    fun isHidden(provider: String, model: String) = modelKey(provider, model) in hidden
    fun isOff(provider: String) = offKey(provider) in hidden
    val offProviders: Set<String> get() = hidden.filter { it.endsWith("::$EVERY") }.map { it.dropLast(EVERY.length + 2) }.toSet()
    /** The hidden models, the off-provider entries left out. */
    val hiddenModels: Set<String> get() = hidden.filterNot { it.endsWith("::$EVERY") }.toSet()

    fun settingHidden(hide: Boolean, provider: String, model: String) = copy(hidden = if (hide) hidden + modelKey(provider, model) else hidden - modelKey(provider, model))
    fun settingOff(off: Boolean, provider: String) = copy(hidden = if (off) hidden + offKey(provider) else hidden - offKey(provider))

    companion object {
        const val EVERY = "*"
        fun providerKey(provider: String) = provider.trim().lowercase()
        fun modelKey(provider: String, model: String) = "${providerKey(provider)}::${model.trim()}"
        fun offKey(provider: String) = modelKey(provider, EVERY)
        fun of(off: Set<String>, hidden: Set<String>) = VisibilityPrefs(hidden + off.map { offKey(it) })
    }
}

/** Upstream `model-visibility.ts`, translated both ways to and from [VisibilityPrefs]. */
object DesktopModelVisibility {
    const val DEFAULT_VISIBLE_PER_PROVIDER = 50

    data class ModelFamily(val id: String, val fastId: String?)

    fun key(provider: String, model: String) = "$provider::$model"
    fun emptyProviderSentinel(provider: String) = "$provider::"
    fun isProviderSentinel(key: String) = key.endsWith("::")

    fun split(key: String): Pair<String, String>? {
        val at = key.indexOf("::")
        if (at <= 0) return null
        return key.substring(0, at) to key.substring(at + 2)
    }

    /** Upstream `collapseModelFamilies`: `…-fast` and `…-YYYYMMDD` fold into their base when the base is listed too. */
    fun collapseModelFamilies(models: List<String>): List<ModelFamily> {
        val present = models.toSet()
        val families = ArrayList<ModelFamily>()
        val consumed = HashSet<String>()
        for (model in models) {
            if (model in consumed) continue
            val fastBase = stripFast(model)
            if (fastBase != null && fastBase in present) continue
            val dateBase = stripDate(model)
            if (dateBase != null && dateBase in present) continue
            val fast = "$model-fast"
            val hasFast = fast in present
            families += ModelFamily(model, if (hasFast) fast else null)
            consumed += model
            if (hasFast) consumed += fast
        }
        return families
    }

    fun familyId(model: String, present: Set<String>): String {
        stripFast(model)?.let { if (it in present) return it }
        stripDate(model)?.let { if (it in present) return it }
        return model
    }

    private fun stripFast(model: String): String? =
        if (model.length > 5 && model.takeLast(5).equals("-fast", ignoreCase = true)) model.dropLast(5) else null

    private fun stripDate(model: String): String? {
        if (model.length <= 9) return null
        val idx = model.length - 9
        if (model[idx] != '-') return null
        if (!model.substring(idx + 1).all { it in '0'..'9' }) return null
        return model.substring(0, idx)
    }

    fun defaultVisibleKeys(providers: List<CatalogRow>): Set<String> =
        providers.flatMap { p -> collapseModelFamilies(p.models).take(DEFAULT_VISIBLE_PER_PROVIDER).map { key(p.slug, it.id) } }.toSet()

    /** Upstream `resolveVisibleKeys`: the working set (sentinels kept). */
    fun resolveVisibleKeys(stored: Set<String>?, providers: List<CatalogRow>, known: Set<String>?): Set<String> {
        if (stored == null) return defaultVisibleKeys(providers)
        if (stored.isEmpty()) return emptySet()
        val next = stored.toMutableSet()
        for (provider in providers) {
            val prefix = "${provider.slug}::"
            val lowerPrefix = "${VisibilityPrefs.providerKey(provider.slug)}::"
            val hasSentinel = stored.any { isProviderSentinel(it) && (it == prefix || it.lowercase() == lowerPrefix) }
            if (hasSentinel) continue
            val hasStoredProvider = stored.any { !isProviderSentinel(it) && (it.startsWith(prefix) || it.lowercase().startsWith(lowerPrefix)) }
            val defaults = collapseModelFamilies(provider.models).take(DEFAULT_VISIBLE_PER_PROVIDER)
            if (!hasStoredProvider) {
                defaults.forEach { next += key(provider.slug, it.id) }
            } else if (known != null) {
                val lowerKnown = known.map(ModelPrefs::lowercasedKey).toSet()
                for (family in defaults) {
                    val k = key(provider.slug, family.id)
                    if (k !in known && ModelPrefs.lowercasedKey(k) !in lowerKnown) next += k
                }
            }
        }
        return next
    }

    /** Desktop's `(visible-models, known-models)` into HQ's hidden models and off providers. */
    fun applyToProviderPrefs(visible: Set<String>?, known: Set<String>?, previousVisible: Set<String>?, providers: List<CatalogRow>, prefs: VisibilityPrefs): VisibilityPrefs {
        if (visible == null) return prefs
        var p = prefs
        val resolved = resolveVisibleKeys(visible, providers, known)
        val resolvedLower = resolved.map(ModelPrefs::lowercasedKey).toSet()
        fun sentinels(set: Set<String>?) = (set ?: emptySet()).mapNotNull { e -> if (isProviderSentinel(e)) split(e)?.let { VisibilityPrefs.providerKey(it.first) } else null }.toSet()
        val newSentinels = sentinels(visible)
        val oldSentinels = sentinels(previousVisible)
        val active = visible.mapNotNull { e -> if (!isProviderSentinel(e)) split(e)?.let { VisibilityPrefs.providerKey(it.first) } else null }.toSet()
        for (slug in newSentinels) p = p.settingOff(true, slug)
        for (slug in oldSentinels - newSentinels) p = p.settingOff(false, slug)
        for (slug in active) if (slug !in newSentinels) p = p.settingOff(false, slug)
        for (provider in providers) {
            val pKey = VisibilityPrefs.providerKey(provider.slug)
            if (pKey in newSentinels) { p = p.settingOff(true, pKey); continue }
            p = p.settingOff(false, pKey)
            val present = provider.models.toSet()
            for (model in provider.models) {
                val k = key(provider.slug, familyId(model, present))
                val shown = k in resolved || ModelPrefs.lowercasedKey(k) in resolvedLower
                p = p.settingHidden(!shown, pKey, model)
            }
        }
        return p
    }

    /** HQ's hidden models and off providers as Desktop's sets; `visible` null while neither side customized it. */
    fun exportFromProviderPrefs(prefs: VisibilityPrefs, providers: List<CatalogRow>, existingVisible: Set<String>?, existingKnown: Set<String>?): Pair<Set<String>?, Set<String>?> {
        if (existingVisible == null && prefs.hidden.isEmpty()) return null to existingKnown
        val nextVisible = (existingVisible ?: defaultVisibleKeys(providers)).toMutableSet()
        val nextKnown = (existingKnown ?: emptySet()).toMutableSet()
        val catalogSlugs = providers.map { VisibilityPrefs.providerKey(it.slug) }.toSet()
        val offSlugs = prefs.offProviders
        for (entry in nextVisible.toList()) if (isProviderSentinel(entry)) {
            split(entry)?.let { (prov, _) ->
                val pKey = VisibilityPrefs.providerKey(prov)
                if (pKey !in catalogSlugs && pKey !in offSlugs) nextVisible -= entry
            }
        }
        for (slug in offSlugs) if (slug !in catalogSlugs) {
            nextVisible.removeAll { e -> split(e)?.let { VisibilityPrefs.providerKey(it.first) == slug } ?: false }
            nextVisible += emptyProviderSentinel(slug)
        }
        for (provider in providers) {
            val slug = provider.slug
            val pKey = VisibilityPrefs.providerKey(slug)
            val families = collapseModelFamilies(provider.models)
            families.forEach { nextKnown += key(slug, it.id) }
            nextVisible.removeAll { e -> split(e)?.let { VisibilityPrefs.providerKey(it.first) == pKey } ?: false }
            if (prefs.isOff(slug)) { nextVisible += emptyProviderSentinel(slug); continue }
            val visibleFamilies = families.filter { f -> !prefs.isHidden(slug, f.id) || (f.fastId != null && !prefs.isHidden(slug, f.fastId)) }
            if (visibleFamilies.isEmpty() && families.isNotEmpty()) nextVisible += emptyProviderSentinel(slug)
            else visibleFamilies.forEach { nextVisible += key(slug, it.id) }
        }
        return nextVisible to nextKnown.ifEmpty { null }
    }
}
