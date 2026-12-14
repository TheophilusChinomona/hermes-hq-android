package net.sitekings.hermeshq.demo

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * [plugin-card] The demo's plugin card: a message that mentions a build gets an invented CI plugin's card while the
 * reply streams (`plugin.card`), stored as its `plugin_card` row, as Hermes' `ctx.post_card` does.
 */
object DemoPluginCards {
    const val PLUGIN = "ci-notify"
    const val TEXT = "Build 128 passed on main."

    fun wanted(prompt: String): Boolean = prompt.contains("build", ignoreCase = true)

    /** The card's identity and directive (`plugin_id`, `card_id`, `directive`), as the event and the row carry it. */
    fun card(cardId: String): JsonObject = buildJsonObject {
        put("plugin_id", PLUGIN)
        put("card_id", cardId)
        put("directive", buildJsonObject {
            put("name", "notification_card")
            put("attrs", buildJsonObject {
                put("app", "GitHub")
                put("from", "Example CI")
                put("where", "example/launch-site")
                put("body", "Build 128 passed: all 42 checks are green.")
            })
        })
    }

    fun event(cardId: String): JsonObject = JsonObject(card(cardId) + ("text" to JsonPrimitive(TEXT)))

    /** The stored row's extra fields. */
    fun row(cardId: String): Map<String, kotlinx.serialization.json.JsonElement> = mapOf(
        "display_kind" to JsonPrimitive("plugin_card"),
        "display_metadata" to buildJsonObject { put("plugin_card", card(cardId)) },
    )
}
