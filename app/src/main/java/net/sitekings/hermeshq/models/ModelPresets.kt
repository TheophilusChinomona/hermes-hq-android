package net.sitekings.hermeshq.models

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import net.sitekings.hermeshq.settings.ProviderOption

/** What the catalog says one model can do (upstream `ModelCapabilities`); null fields: the catalog doesn't say. */
data class ModelCaps(val fast: Boolean? = null, val reasoning: Boolean? = null) {
    companion object {
        /** A provider row's `capabilities` object, by model id. */
        fun map(raw: JsonElement?): Map<String, ModelCaps> {
            val o = raw as? JsonObject ?: return emptyMap()
            return o.mapNotNull { (id, v) ->
                val c = v as? JsonObject ?: return@mapNotNull null
                id to ModelCaps((c["fast"] as? JsonPrimitive)?.booleanOrNull, (c["reasoning"] as? JsonPrimitive)?.booleanOrNull)
            }.toMap()
        }
    }
}

/**
 * [model-presets] Re-applying a model's saved Reasoning and Fast when it is picked again (upstream `ModelSwitcher
 * .performSwitch` and `patchOption`, the web's `model-presets`): which id the switch sends (a saved Fast picks the
 * `-fast` sibling when the model has no Fast tier of its own), and what is set after it. The profile's own reasoning
 * default is read once per gateway account and bot and kept for this app run.
 */
object ModelPresets {
    /** The catalog's capabilities for a pick, null while it doesn't say (callers then assume reasoning). */
    fun capabilities(catalog: List<ProviderOption>?, provider: String, model: String): ModelCaps? =
        row(catalog, provider)?.capabilities?.get(model)

    private fun row(catalog: List<ProviderOption>?, provider: String): ProviderOption? =
        catalog?.firstOrNull { it.slug.equals(provider, ignoreCase = true) }

    /** The id a switch to [model] sends: its `-fast` sibling when Fast is saved for it and only the sibling is fast. */
    fun switchTarget(catalog: List<ProviderOption>?, provider: String, model: String, preset: ModelPreset, restorePreset: Boolean): String {
        if (!restorePreset || preset.fast != true) return model
        if (capabilities(catalog, provider, model)?.fast == true) return model
        val sibling = "$model-fast"
        return if (row(catalog, provider)?.models?.contains(sibling) == true) sibling else model
    }

    /**
     * How Fast works for the chat's model (upstream `fastControl`): the model's own tier, a `-fast` sibling id (the
     * switch goes to [variantSibling] or [variantBase]), or, with neither, only while Fast is already on so it can be
     * turned off.
     */
    data class FastControl(val supported: Boolean, val on: Boolean, val base: String? = null, val sibling: String? = null) {
        val isVariant: Boolean get() = base != null && sibling != null
    }

    fun fastControl(catalog: List<ProviderOption>?, provider: String, model: String, fastOn: Boolean): FastControl {
        if (capabilities(catalog, provider, model)?.fast == true) return FastControl(true, fastOn)
        val ids = row(catalog, provider)?.models ?: emptyList()
        val base = model.replace(Regex("-fast$", RegexOption.IGNORE_CASE), "")
        val sibling = "$base-fast"
        if (base in ids && sibling in ids) return FastControl(true, model == sibling, base, sibling)
        return FastControl(fastOn, fastOn)
    }

    /** What to set once the switch went through: the effort (null leaves the session's own) and Fast (null: not offered). */
    data class Restore(val effort: String?, val fast: Boolean?)

    fun restore(caps: ModelCaps?, preset: ModelPreset, profileDefault: String?): Restore = Restore(
        effort = if (caps?.reasoning == false) null else preset.effort ?: profileDefault,
        fast = if (caps?.fast == true) preset.fast ?: false else null,
    )

    /** `config.get reasoning`'s value as an effort (`ModelNames.normalizeConfigEffort`): false and "disabled" are none. */
    fun normalizeConfigEffort(value: JsonElement?): String? {
        val p = value as? JsonPrimitive ?: return null
        if (!p.isString) return if (p.booleanOrNull == false) "none" else null
        val effort = p.content.trim().lowercase()
        if (effort.isEmpty()) return null
        return if (effort == "false" || effort == "disabled") "none" else effort
    }

    private val profileEfforts = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun key(account: String, profile: String) = "$account\u001F${ModelPrefs.normalizeProfile(profile)}"

    fun profileEffort(account: String, profile: String): String? = profileEfforts[key(account, profile)]

    fun storeProfileEffort(account: String, profile: String, effort: String) { profileEfforts[key(account, profile)] = effort }

    /** Sign Out or Remove Gateway (and tests). */
    fun forget(account: String) { profileEfforts.keys.removeIf { it.startsWith("$account\u001F") } }
}
