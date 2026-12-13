package net.sitekings.hermeshq.settings

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str
import java.net.URLEncoder

/** A gateway answer of `{"ok": false}`: the change wasn't saved. */
class SettingsRefused(message: String = BotMetaWrite.notSavedReason) : Exception(message)

/**
 * The gateway calls behind Settings, as upstream `GatewaySettingsAPI` makes them. [profile] scopes the REST config and
 * model routes to one bot (`?profile=`); null is the gateway's own (the default bot's) settings. Nothing here logs a
 * value: callers see only which call failed and why.
 */
class SettingsApi(private val conn: GatewayConnection, val profile: String? = null) {
    private val http get() = conn.http

    /** The signed-in gateway account (HQ's own per-gateway choices, such as `ProviderPrefs`, are kept under it). */
    val accountKey: String get() = conn.http.account.key
    private val scoped: List<Pair<String, String>> get() = profile?.let { listOf("profile" to it) } ?: emptyList()

    // ---- Config ----------------------------------------------------------------------------------------------

    /** [live voice] The voices of the gateway's ElevenLabs account; null when it can't list them. */
    suspend fun elevenLabsVoices() = net.sitekings.hermeshq.voice.LiveVoiceGateway.elevenLabsVoices(http, profile)

    suspend fun config(): JsonElement = http.json("GET", "/api/config", scoped)
    suspend fun schema(): Map<String, FieldSchema> = FieldSchema.fields(http.json("GET", "/api/config/schema", scoped))
    suspend fun defaults(): JsonElement = http.json("GET", "/api/config/defaults", scoped)

    /** `PUT /api/config {config: patch}` (deep-merged by the gateway). */
    suspend fun saveConfig(patch: JsonObject) {
        val answer = http.json("PUT", "/api/config", scoped, buildJsonObject { put("config", patch) })
        if (answer.asObj()?.bool("ok") == false) throw SettingsRefused()
    }

    // ---- Models ----------------------------------------------------------------------------------------------

    suspend fun modelInfo(): ModelChoice? = ModelChoice.from(http.json("GET", "/api/model/info", scoped))

    suspend fun modelOptions(): List<ProviderOption> =
        ProviderOption.list(http.json("GET", "/api/model/options", listOf("explicit_only" to "1") + scoped))

    /** `POST /api/model/set` with scope `main`. A [ModelSetOutcome.Confirm] answer is sent again with [confirm]. */
    suspend fun setMainModel(choice: ModelChoice, baseUrl: String?, confirm: Boolean): ModelSetOutcome {
        val body = buildJsonObject {
            put("scope", "main"); put("provider", choice.provider); put("model", choice.model)
            if (!baseUrl.isNullOrBlank()) put("base_url", baseUrl)
            if (confirm) put("confirm_expensive_model", true)
        }
        return ModelSetOutcome.read(http.json("POST", "/api/model/set", scoped, body), choice)
    }

    // ---- Provider keys ---------------------------------------------------------------------------------------

    suspend fun env(): List<EnvKey> = EnvKey.list(http.json("GET", "/api/env", scoped))

    /** `PUT /api/env {key, value}`. The value goes to the gateway once and is not kept or logged here. */
    suspend fun setEnv(key: String, value: String, providerSetup: Boolean) {
        val body = buildJsonObject {
            put("key", key); put("value", value)
            if (providerSetup) put("provider_setup", true)
        }
        val answer = http.json("PUT", "/api/env", scoped, body)
        if (answer.asObj()?.bool("ok") == false) throw SettingsRefused()
    }

    suspend fun deleteEnv(key: String) {
        val answer = http.json("DELETE", "/api/env", scoped, buildJsonObject { put("key", key) })
        if (answer.asObj()?.bool("ok") == false) throw SettingsRefused()
    }

    // ---- Per bot (always for [profile]; "default" for the gateway's own bot) ---------------------------------

    private val botName: String get() = profile ?: "default"
    private val botQuery: List<Pair<String, String>> get() = listOf("profile" to botName)

    /** `GET /api/tools/toolsets?profile=`; null when this Hermes has no toolset routes (404). */
    suspend fun toolsets(): List<Toolset>? {
        val a = http.request("GET", "/api/tools/toolsets", botQuery)
        if (a.status == 404) return null
        if (!a.ok) throw httpError(a.status, a.json())
        return Toolset.list(a.json())
    }

    suspend fun setToolset(name: String, enabled: Boolean) {
        val answer = http.json("PUT", "/api/tools/toolsets/${segment(name)}", botQuery, buildJsonObject { put("enabled", enabled) })
        if (answer.asObj()?.bool("ok") == false) throw SettingsRefused()
    }

    /** `GET /api/profiles/<name>/soul`; null when this Hermes has no such route (404). */
    suspend fun soul(): SoulDocument? {
        val a = http.request("GET", "/api/profiles/${segment(botName)}/soul")
        if (a.status == 404) return null
        if (!a.ok) throw httpError(a.status, a.json())
        return SoulDocument.from(a.json()) ?: throw GatewayError("not-hermes")
    }

    /** `PUT /api/profiles/<name>/soul {content}`: a large file on a slow link may take a while. */
    suspend fun saveSoul(content: String) {
        http.json("PUT", "/api/profiles/${segment(botName)}/soul", body = buildJsonObject { put("content", content) }, timeoutS = 120)
    }

    /**
     * Edit Bot's save (spec 1x-settings §6.3): the title into `ui_meta['hermes-bots']` after a fresh slim read (merge
     * per §2.2 step 3, so another device's pin or section is never overwritten), and the description, in one
     * `profiles.configure`. Throws when the fresh read fails (nothing was sent).
     */
    suspend fun saveIdentity(title: String?, description: String?): IdentityOutcome {
        val params = LinkedHashMap<String, JsonElement>()
        params["name"] = JsonPrimitive(botName)
        if (title != null) {
            val list = conn.call("profiles.list", buildJsonObject { put("include_sessions", false) }, 30_000)
            val (listed, server) = BotMetaWrite.serverMeta(list, botName)
            if (!listed) throw GatewayError("gone", "Your gateway no longer lists this bot.")
            // This app keeps no device copy of the meta, so the fresh server copy is the base the title goes on.
            val merged = BotMetaWrite.merge(JsonObject(emptyMap()), server)
            val next = JsonObject(merged + ("title" to JsonPrimitive(title)))
            params["ui_meta"] = buildJsonObject { put(BotMetaWrite.KEY, BotMetaWrite.sendable(next)) }
        }
        if (description != null) params["description"] = JsonPrimitive(description)
        val result = conn.call("profiles.configure", JsonObject(params), 30_000)
        val titleReason = if (title != null) (BotMetaWrite.metaOutcome(result) as? BotMetaWrite.Outcome.Failed)?.reason else null
        val descriptionReason = if (description != null) {
            when (BotMetaWrite.descriptionApplied(result)) {
                true -> null
                false -> BotMetaWrite.notSavedReason
                null -> BotMetaWrite.unsupportedReason
            }
        } else null
        return IdentityOutcome(titleReason, descriptionReason)
    }

    /** Each part's refusal reason, null when it was saved or not sent. */
    data class IdentityOutcome(val titleReason: String?, val descriptionReason: String?) {
        val saved: Boolean get() = titleReason == null && descriptionReason == null
    }

    // ---- Status ----------------------------------------------------------------------------------------------

    /** `GET /api/status` → version, a leading `v` and anything from the first `+` or `-` removed. */
    suspend fun hermesVersion(): String? = http.json("GET", "/api/status").asObj()?.str("version")?.let(::cleanVersion)

    companion object {
        fun segment(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        fun cleanVersion(raw: String): String? =
            raw.trim().removePrefix("v").substringBefore('+').substringBefore('-').takeIf { it.isNotEmpty() }

        private fun httpError(status: Int, body: JsonElement?): GatewayError {
            val detail = body.asObj()?.let { it.str("detail") ?: it.str("error") }
            return GatewayError("http-$status", "Gateway HTTP $status" + (detail?.let { ": ${it.take(240)}" } ?: ""), status)
        }

        /** Words for a failed read or save. */
        fun errorText(e: Throwable): String = when (e) {
            is SettingsRefused -> e.message ?: BotMetaWrite.notSavedReason
            is GatewayError -> e.friendly.ifBlank { BotMetaWrite.notSavedReason }
            else -> BotMetaWrite.reason(e)
        }
    }
}
