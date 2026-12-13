package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.pages.PagesRest

/** The words and params every More page shares (upstream `HermesKit/Pages/More/MoreWire.swift`). */
object MoreWire {
    /** JSON-RPC params naming a bot: {} for the default bot, else {"profile": id}. No other keys (Hermes answers 4000). */
    fun profileParams(profile: String?): JsonObject =
        if (profile.isNullOrEmpty() || profile == "default") JsonObject(emptyMap()) else JsonObject(mapOf("profile" to JsonPrimitive(profile)))

    /** REST query naming a bot: none for the default bot. */
    fun profileQuery(profile: String?): List<Pair<String, String>> =
        if (profile.isNullOrEmpty() || profile == "default") emptyList() else listOf("profile" to profile)

    /** HTTP 404 / 405, or JSON-RPC -32601: this Hermes has no such route. */
    fun isMissingRoute(e: Throwable?): Boolean = when (e) {
        is GatewayError -> e.status == 404 || e.status == 405
        is RpcException -> e.code == -32601
        else -> false
    }

    /** A 404 Hermes wrote itself ("Session not found") is its words, not a missing route. */
    private fun hermesWrote(e: Throwable): Boolean {
        val body = (e as? GatewayError)?.body ?: return false
        val o = runCatching { net.sitekings.hermeshq.net.HermesJson.parseToJsonElement(body) as? kotlinx.serialization.json.JsonObject }.getOrNull() ?: return false
        return o["detail"] is JsonPrimitive && (o["detail"] as JsonPrimitive).isString && (o["detail"] as JsonPrimitive).content !in setOf("Not Found", "Method Not Allowed")
    }

    const val olderHermes = "Not available on this Hermes. Updating Hermes may add it."
    const val notAvailableTitle = "Not Available on This Hermes"
    fun notAvailableBody(page: String) = "This Hermes doesn’t have $page. Updating Hermes may add it."
    const val offlineFooter = "You can change this once your gateway is back."
    const val hostPhrase = "the computer running Hermes"

    /** The reason in words for a failed read: the older-Hermes sentence for a missing route. */
    fun reason(e: Throwable): String = if (isMissingRoute(e) && !hermesWrote(e)) olderHermes else when (e) {
        is RpcException -> e.message.ifBlank { "The gateway couldn’t do that." }
        else -> PagesRest.reason(e)
    }

    fun plural(n: Int, one: String, many: String = one + "s") = if (n == 1) "1 $one" else "$n $many"
}

/** Lenient JSON readers the More wire shares (upstream `pgString`, `pgInt`, `pgBool`). */
internal fun JsonElement?.text(): String? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.contentOrNull
}

internal fun JsonElement?.trimmedText(): String? = text()?.trim()?.takeIf { it.isNotEmpty() }

internal fun JsonElement?.intValue(): Int? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    if (p.booleanOrNull != null && !p.isString) return null
    return p.contentOrNull?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }?.toLong()?.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())?.toInt()
}

internal fun JsonElement?.doubleValue(): Double? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    return p.contentOrNull?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() }
}

/** A real JSON boolean only ("yes" and 1 are not). */
internal fun JsonElement?.strictBool(): Boolean? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull || p.isString) return null
    return p.booleanOrNull
}

/** Model ids as people read them: a short port of upstream `ModelNames.displayModelName`. */
object ModelName {
    private val datePin = Regex("-\\d{8}$")
    private val dashedDate = Regex("-\\d{4}-\\d{2}-\\d{2}$")
    private val vendor = listOf(
        "\\bDeepseek\\b" to "DeepSeek", "\\bGlm\\b" to "GLM", "\\bMinimax\\b" to "MiniMax", "\\bOpenai\\b" to "OpenAI",
        "\\bAi\\b" to "AI", "\\bOss\\b" to "OSS", "\\bVl\\b" to "VL",
    ).map { Regex(it.first) to it.second }
    private val params = Regex("\\b(a?)(\\d+(?:\\.\\d+)?)b\\b", RegexOption.IGNORE_CASE)

    private fun titleCase(s: String) = Regex("\\b\\w").replace(s) { it.value.uppercase() }.trim()
    private fun spaces(s: String) = s.replace(Regex("[-–—]+"), " ").replace(Regex("\\s+"), " ").trim()
    private fun cased(s: String): String {
        var t = params.replace(s) { "${it.groupValues[1].uppercase()}${it.groupValues[2]}B" }
        vendor.forEach { (r, w) -> t = r.replace(t, w) }
        return t
    }

    fun display(model: String): String {
        val trimmed = model.trim()
        if (trimmed.isEmpty()) return "No model"
        var base = trimmed.substringAfterLast('/')
        base = datePin.replace(base, "")
        base = dashedDate.replace(base, "")
        val pretty = when {
            base.startsWith("claude-", ignoreCase = true) ->
                cased(titleCase(spaces(base.substring(7).replace(Regex("(\\d)-(?=\\d)"), "$1."))))
            base.startsWith("gpt-", ignoreCase = true) -> cased(titleCase(spaces("GPT " + base.substring(4))))
            base.startsWith("gemini-", ignoreCase = true) -> cased(titleCase(spaces("Gemini " + base.substring(7))))
            else -> cased(titleCase(spaces(base)))
        }
        return pretty.ifEmpty { spaces(trimmed) }
    }
}

/** A raw id as a title: "software-development" → "Software Development"; a word with capitals stays. */
object DisplayName {
    fun title(raw: String?): String {
        val words = (raw ?: "").split('-', '_', ' ', '/').filter { it.isNotEmpty() }
        if (words.isEmpty()) return "General"
        return words.joinToString(" ") { w -> if (w.any { it.isUpperCase() }) w else w.replaceFirstChar { it.uppercase() } }
    }
}
