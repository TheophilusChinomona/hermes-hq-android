package net.sitekings.hermeshq.actions

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * The Pinned section rules (upstream `HermesKit/Model/PinnedSection.swift`, spec 1x-settings §5.2): a pinned bot is
 * filed in the "Pinned" section so desktop Hermes, which has no pinned area, shows what the phone does. A meta is the
 * bot's `ui_meta['hermes-bots']` object; a patch is the keys to set (JSON null is a value, sent as null).
 */
object PinnedSection {
    const val ID = "hermes-hq-pinned"
    const val NAME = "Pinned"
    const val HOME_KEY = "pinnedFrom"

    sealed class PinHome {
        /** Missing, false, or not a usable object. */
        data object Unrecorded : PinHome()
        /** null: came from no section. */
        data object NoSection : PinHome()
        data class Section(val id: String, val name: String?) : PinHome()
    }

    fun pinHome(meta: Map<String, JsonElement>?): PinHome {
        val v = meta?.get(HOME_KEY) ?: return PinHome.Unrecorded
        if (v is JsonNull) return PinHome.NoSection
        val o = v as? JsonObject ?: return PinHome.Unrecorded
        val id = o.string("id")?.takeIf { it.isNotEmpty() } ?: return PinHome.Unrecorded
        return PinHome.Section(id, o.string("name"))
    }

    /** The section name the bot's own pin recorded for `id`, when it recorded one. */
    fun recordedName(meta: Map<String, JsonElement>?, id: String): String? =
        (pinHome(meta) as? PinHome.Section)?.takeIf { it.id == id }?.name?.takeIf { it.isNotBlank() }

    /** JavaScript truthiness, as the web reads `ui_meta`. */
    fun truthy(v: JsonElement?): Boolean = when (v) {
        null, is JsonNull -> false
        is JsonObject, is JsonArray -> true
        is JsonPrimitive -> when {
            v.isString -> v.content.isNotEmpty()
            v.booleanOrNull != null -> v.booleanOrNull!!
            else -> v.doubleOrNull?.let { it != 0.0 && !it.isNaN() } ?: false
        }
    }

    private fun Map<String, JsonElement>.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun current(meta: Map<String, JsonElement>): String? = meta.string("sectionId")?.takeIf { it.isNotEmpty() }

    /** The write that makes a bot's section agree with its pin, or null when they agree. */
    fun pinnedSectionPatch(meta: Map<String, JsonElement>?, sectionName: (String) -> String?): Map<String, JsonElement>? {
        meta ?: return null
        val home = pinHome(meta)
        val current = current(meta)
        val homeUndefined = home == PinHome.Unrecorded
        if (truthy(meta["pinned"])) {
            if (current != ID) {
                val name: JsonElement = meta.string("sectionName")?.let(::JsonPrimitive) ?: JsonNull
                val from: JsonElement = current?.let { JsonObject(mapOf("id" to JsonPrimitive(it), "name" to name)) } ?: JsonNull
                return mapOf("sectionId" to JsonPrimitive(ID), "sectionName" to JsonPrimitive(NAME), HOME_KEY to from)
            }
            if (meta["sectionName"] != JsonPrimitive(NAME)) {
                return buildMap {
                    put("sectionName", JsonPrimitive(NAME))
                    if (homeUndefined) put(HOME_KEY, JsonNull)
                }
            }
            return if (homeUndefined) mapOf(HOME_KEY to JsonNull) else null
        }
        if (current != ID) return if (homeUndefined) null else mapOf(HOME_KEY to JsonPrimitive(false))
        if (homeUndefined) return mapOf("pinned" to JsonPrimitive(true), "sectionName" to JsonPrimitive(NAME), HOME_KEY to JsonNull)
        if (home is PinHome.Section) sectionName(home.id)?.let { back ->
            return mapOf("sectionId" to JsonPrimitive(home.id), "sectionName" to JsonPrimitive(back), HOME_KEY to JsonPrimitive(false))
        }
        return mapOf("sectionId" to JsonNull, "sectionName" to JsonNull, HOME_KEY to JsonPrimitive(false))
    }

    /** A pin or unpin, as one write: the flag and the section it implies. */
    fun pinPatch(meta: Map<String, JsonElement>?, pinned: Boolean, sectionName: (String) -> String?): Map<String, JsonElement> {
        val next = (meta ?: emptyMap()) + ("pinned" to JsonPrimitive(pinned))
        return mapOf<String, JsonElement>("pinned" to JsonPrimitive(pinned)) + (pinnedSectionPatch(next, sectionName) ?: emptyMap())
    }

    /** The values `patch` replaces, to put back if the gateway refuses it. */
    fun undoOf(meta: Map<String, JsonElement>?, patch: Map<String, JsonElement>): Map<String, JsonElement> =
        patch.keys.associateWith { key -> meta?.get(key)?.takeIf { it !is JsonNull } ?: if (key == HOME_KEY) JsonPrimitive(false) else JsonNull }

    /** `{...meta, ...patch}`. */
    fun apply(patch: Map<String, JsonElement>?, meta: Map<String, JsonElement>): Map<String, JsonElement> = meta + (patch ?: emptyMap())
}
