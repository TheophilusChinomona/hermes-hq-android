package net.sitekings.hermeshq.settings

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.RpcTransportException
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.obj

// The parsed answers and pure rules behind Settings' gateway calls, as upstream reads them
// (HermesKit/Settings/GatewaySettingsAPI.swift, HermesKit/Store/BotStore+Editing.swift, Contracts+capabilities.swift,
// HermesKit/Pages/More/ProfilesAPI.swift). Nothing here logs or keeps a secret value.

/** One provider of `GET /api/model/options` (`ModelProviderOption`). */
data class ProviderOption(
    val slug: String,
    val name: String,
    val models: List<String>,
    val authenticated: Boolean?,
    val keyEnv: String?,
    val apiUrl: String?,
    /** What the catalog says each model can do (`capabilities`, by model id); empty when it says nothing. */
    val capabilities: Map<String, net.sitekings.hermeshq.models.ModelCaps> = emptyMap(),
    /** The provider the bot's own model is on (`is_current`). */
    val isCurrent: Boolean = false,
) {
    /** Usable now: signed in, or it lists models. */
    val isReady: Boolean get() = authenticated != false || models.isNotEmpty()

    companion object {
        fun from(o: JsonObject): ProviderOption? {
            val slug = o.trimmed("slug") ?: return null
            return ProviderOption(
                slug = slug,
                name = o.trimmed("name") ?: slug,
                models = (o["models"] as? JsonArray)?.mapNotNull { it.asStr() } ?: emptyList(),
                authenticated = o.bool("authenticated"),
                keyEnv = o.trimmed("key_env"),
                apiUrl = o.trimmed("api_url"),
                capabilities = net.sitekings.hermeshq.models.ModelCaps.map(o["capabilities"]),
                isCurrent = o.bool("is_current") ?: false,
            )
        }

        fun list(answer: JsonElement?): List<ProviderOption> =
            answer.asObj()?.arr("providers")?.mapNotNull { it.asObj()?.let(::from) } ?: emptyList()
    }
}

/** A model choice: provider slug and model id. */
data class ModelChoice(val provider: String, val model: String) {
    companion object {
        /** `GET /api/model/info` (or a roster row): `provider` and `model`. */
        fun from(answer: JsonElement?): ModelChoice? {
            val o = answer.asObj() ?: return null
            val model = o.trimmed("model") ?: return null
            return ModelChoice(o.trimmed("provider") ?: "", model)
        }
    }
}

/** What the model catalog shows: providers, ready ones first, and how a choice reads. */
object ModelCatalog {
    /** Ready providers first, each group in the gateway's order. */
    fun ordered(providers: List<ProviderOption>): List<ProviderOption> =
        providers.filter { it.isReady } + providers.filterNot { it.isReady }

    /** "claude-opus-5.5 · Anthropic"; "Not Set" without a model. */
    fun describe(providers: List<ProviderOption>, choice: ModelChoice?): String {
        if (choice == null || choice.model.isBlank()) return "Not Set"
        val provider = providers.firstOrNull { it.slug.equals(choice.provider, ignoreCase = true) }?.name
            ?: choice.provider.takeIf { it.isNotBlank() }?.let { ConfigRenderer.pretty(it) }
        return if (provider == null) choice.model else "${choice.model} · $provider"
    }

    /** The models a provider lists, keeping the one in use when the list leaves it out (so it is never lost). */
    fun models(provider: ProviderOption, current: ModelChoice?): List<String> {
        val listed = provider.models
        val keep = current?.takeIf { it.provider.equals(provider.slug, ignoreCase = true) && it.model.isNotBlank() && it.model !in listed }
        return if (keep != null) listOf(keep.model) + listed else listed
    }
}

/** `POST /api/model/set`'s answer. */
sealed class ModelSetOutcome {
    data class Saved(val choice: ModelChoice) : ModelSetOutcome()
    /** The gateway asks first (an expensive model): send again with confirmation. */
    data class Confirm(val message: String) : ModelSetOutcome()
    data object Refused : ModelSetOutcome()

    companion object {
        fun read(answer: JsonElement?, sent: ModelChoice): ModelSetOutcome {
            val o = answer.asObj() ?: return Saved(sent)
            if (o.bool("confirm_required") == true) {
                return Confirm(o.trimmed("confirm_message") ?: "This model costs more than most. Use it anyway?")
            }
            if (o.bool("ok") == false) return Refused
            return Saved(ModelChoice(o.trimmed("provider") ?: sent.provider, o.trimmed("model") ?: sent.model))
        }
    }
}

/**
 * One key of `GET /api/env`. Only whether it is set is kept: the redacted value the gateway sends is never read into
 * this app, and a key typed here is sent once and forgotten.
 */
data class EnvKey(val key: String, val description: String?, val category: String?, val isSet: Boolean, val isPassword: Boolean) {
    companion object {
        fun list(answer: JsonElement?): List<EnvKey> = answer.asObj()?.mapNotNull { (key, v) ->
            val o = v.asObj() ?: return@mapNotNull null
            EnvKey(key, o.trimmed("description"), o.trimmed("category"), o.bool("is_set") ?: false, o.bool("is_password") ?: true)
        }?.sortedBy { it.key } ?: emptyList()
    }
}

/** One toolset of `GET /api/tools/toolsets?profile=` (upstream `Toolset`). */
data class Toolset(val name: String, val label: String, val description: String, val enabled: Boolean, val configured: Boolean) {
    companion object {
        /** `isDesktopToolsetVisible`: these never show on the phone. */
        val hidden = setOf("discord", "discord_admin", "yuanbao", "context_engine", "moa")

        fun from(o: JsonObject): Toolset? {
            val name = o.trimmed("name") ?: o.trimmed("key") ?: return null
            return Toolset(
                name = name,
                label = stripLabel(o.trimmed("label") ?: name),
                description = o["description"].asStr()?.trim() ?: "",
                enabled = o.bool("enabled") ?: false,
                configured = o.bool("configured") ?: true,
            )
        }

        fun list(answer: JsonElement?): List<Toolset> =
            ((answer as? JsonArray) ?: answer.asObj()?.arr("toolsets"))?.mapNotNull { it.asObj()?.let(::from) }
                ?.filter { it.name !in hidden } ?: emptyList()

        /** Leading emoji and spaces removed (`stripToolsetLabel`); a label that is all emoji stays as sent. */
        fun stripLabel(label: String): String {
            var i = 0
            while (i < label.length) {
                val cp = label.codePointAt(i)
                val emojiLike = Character.isWhitespace(cp) || cp == 0xFE0F || cp == 0x200D || Character.isDigit(cp) ||
                    Character.getType(cp) == Character.OTHER_SYMBOL.toInt() || Character.isSurrogate(label[i]) ||
                    cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF
                if (!emojiLike) break
                i += Character.charCount(cp)
            }
            val out = label.substring(i)
            return out.ifEmpty { label }
        }
    }
}

/** `GET /api/profiles/<name>/soul`: the bot's SOUL.md (its system prompt). */
data class SoulDocument(val content: String, val exists: Boolean) {
    companion object {
        fun from(answer: JsonElement?): SoulDocument? {
            val o = answer.asObj() ?: return null
            val content = o["content"].asStr() ?: ""
            return SoulDocument(content, o.bool("exists") ?: content.isNotEmpty())
        }
    }
}

/** A bot's `ui_meta['hermes-bots']` write (spec 1x-settings §2.2): the fresh-read merge and the answer's outcome. */
object BotMetaWrite {
    const val KEY = "hermes-bots"
    const val notSavedReason = "Your gateway didn’t save the change."
    const val unsupportedReason = "This gateway can’t save bot settings yet. Update Hermes on the computer, then try again."
    const val noAnswer = "The gateway didn’t answer. Check the connection and try again."
    const val dropped = "The connection dropped before the gateway answered."
    const val notConnected = "Not connected to your gateway. Try again when it’s back."
    private val olderGateway = Regex("unknown|unsupported|invalid param|method not found|-3260", RegexOption.IGNORE_CASE)

    /**
     * The device's meta merged with the server's fresh copy (`{...local, ...server}`): the local `image` kept, `chat`
     * dropped, a local `group` scalar dropped when the server has `groups` and no `group`.
     */
    fun merge(local: JsonObject, server: JsonObject?): JsonObject {
        server ?: return local
        val merged = LinkedHashMap<String, JsonElement>(local)
        merged.putAll(server)
        local["image"]?.takeIf { it !is JsonNull && truthy(it) }?.let { merged["image"] = it }
        merged.remove("chat")
        if (server["groups"] is JsonArray && local["group"] != null && server["group"] == null) merged.remove("group")
        return JsonObject(merged)
    }

    /** The object sent: everything but the local-only `image` and `pet`. */
    fun sendable(meta: JsonObject): JsonObject = JsonObject(meta.filterKeys { it != "image" && it != "pet" })

    /** The row's `ui_meta['hermes-bots']` in a `profiles.list` answer, by profile name. */
    fun serverMeta(list: JsonElement?, profile: String): Pair<Boolean, JsonObject?> {
        val row = list.asObj()?.arr("profiles")?.mapNotNull { it.asObj() }?.firstOrNull { it.trimmed("name") == profile }
            ?: return false to null
        return true to row.obj("ui_meta")?.obj(KEY)
    }

    sealed class Outcome {
        data class Persisted(val revision: Int?) : Outcome()
        data class Failed(val reason: String) : Outcome()
    }

    /** The answer to a write that carried `ui_meta`. */
    fun metaOutcome(result: JsonElement?): Outcome {
        val applied = result.asObj()?.obj("applied") ?: return Outcome.Failed(unsupportedReason)
        if (applied.bool("ui_meta") != true) return Outcome.Failed(notSavedReason)
        return Outcome.Persisted(applied.obj("ui_meta_revisions")?.int(KEY))
    }

    /** Whether a `description` sent in the same write was applied; null when the answer has no `applied` object. */
    fun descriptionApplied(result: JsonElement?): Boolean? {
        val applied = result.asObj()?.obj("applied") ?: return null
        return applied.bool("description") == true
    }

    /** Why a call failed, in words. */
    fun reason(error: Throwable): String = when (error) {
        is RpcTransportException -> {
            val m = error.message ?: ""
            when {
                m.contains("timed out", true) || m.contains("timeout", true) -> noAnswer
                m.contains("not connected", true) || m.contains("unavailable", true) -> notConnected
                else -> dropped
            }
        }
        is GatewayError -> error.friendly.ifBlank { notSavedReason }
        is RpcException -> when {
            olderGateway.containsMatchIn(error.message) -> unsupportedReason
            error.message.isBlank() -> notSavedReason
            else -> error.message
        }
        else -> error.message?.takeIf { it.isNotBlank() } ?: notSavedReason
    }

    private fun truthy(e: JsonElement): Boolean = when (e) {
        is JsonNull -> false
        is JsonObject, is JsonArray -> true
        else -> configText(e).let { it.isNotEmpty() && it != "false" && it != "0" }
    }
}
