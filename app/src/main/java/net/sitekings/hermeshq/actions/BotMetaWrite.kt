package net.sitekings.hermeshq.actions

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str

/**
 * A bot setting on the wire (upstream `BotStore.performBotMetaWrite`, spec 1x-settings §5.2): a fresh slim
 * `profiles.list` read of the bot's `ui_meta['hermes-bots']`; the patch worked out over it; the whole merged object sent
 * with `profiles.configure` (last writer wins, as the web and desktop Hermes do). Saved only when the gateway answers
 * `applied.ui_meta == true`. On failure one best-effort write puts the old values back (a timed-out write may still have
 * landed) and an [ActionError] says why.
 */
object BotMetaWrite {
    const val KEY = "hermes-bots"

    /** Writes `patch` (null or empty: nothing to change) and returns the meta the gateway now holds. */
    suspend fun write(
        t: SessionTransport, profile: String, undoScope: CoroutineScope,
        patch: (Map<String, JsonElement>) -> Map<String, JsonElement>?,
    ): Map<String, JsonElement> {
        val base: Map<String, JsonElement> = try {
            val fresh = t.call("profiles.list", buildJsonObject { put("include_sessions", false) }, 30_000)
            val row = fresh.asObj()?.arr("profiles")?.mapNotNull { it.asObj() }?.firstOrNull { it.str("name") == profile }
                ?: throw ActionError("Your gateway no longer lists this bot.")
            (row.obj("ui_meta")?.obj(KEY) ?: JsonObject(emptyMap())) - "chat"
        } catch (e: Exception) {
            throw ActionError(ActionText.botReason(e))
        }
        val final = patch(base)?.takeIf { it.isNotEmpty() } ?: return base
        val next = PinnedSection.apply(final, base)
        val reason: String? = try {
            val applied = t.call("profiles.configure", configure(profile, next), 30_000).asObj()?.obj("applied")
            when {
                applied == null -> ActionText.UNSUPPORTED
                (applied["ui_meta"] as? JsonPrimitive)?.content != "true" -> ActionText.NOT_SAVED
                else -> null
            }
        } catch (e: Exception) {
            ActionText.botReason(e)
        }
        if (reason == null) return next
        val restored = PinnedSection.apply(PinnedSection.undoOf(base, final), next)
        undoScope.launch { runCatching { t.call("profiles.configure", configure(profile, restored), 10_000) } }
        throw ActionError(reason)
    }

    /** `profiles.configure` with the meta as it may be sent (the picture and pet never ride along). */
    fun configure(name: String, meta: Map<String, JsonElement>) = buildJsonObject {
        put("name", name)
        put("ui_meta", JsonObject(mapOf(KEY to JsonObject(meta - "image" - "pet"))))
    }
}
