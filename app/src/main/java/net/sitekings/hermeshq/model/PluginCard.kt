package net.sitekings.hermeshq.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * [alerts] A display-only card a plugin posted into the chat (`ctx.post_card`, a stored row's `display_kind:
 * "plugin_card"`), as HermesKit's `PluginCard`: which plugin, which card, and the optional directive it names with
 * its string attributes. An alert directive here draws an alert card instead of the notice line.
 */
@Serializable
data class PluginCard(
    val pluginId: String,
    val cardId: String,
    val directiveName: String? = null,
    val directiveAttrs: Map<String, String> = emptyMap(),
) {
    companion object {
        /** `{plugin_id, card_id, directive: {name, attrs}}`; nil without a plugin id and a card id. */
        fun parse(raw: JsonElement?): PluginCard? {
            val o = raw as? JsonObject ?: return null
            val pluginId = str(o["plugin_id"])?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val cardId = str(o["card_id"])?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            var name: String? = null
            val attrs = LinkedHashMap<String, String>()
            val dir = o["directive"] as? JsonObject
            val dirName = str(dir?.get("name"))?.trim()
            if (dir != null && !dirName.isNullOrEmpty()) {
                name = dirName
                (dir["attrs"] as? JsonObject)?.forEach { (k, v) -> str(v)?.let { attrs[k] = it } }
            }
            return PluginCard(pluginId, cardId, name, attrs)
        }

        private fun str(v: JsonElement?): String? = (v as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}
