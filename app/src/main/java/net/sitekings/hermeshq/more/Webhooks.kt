package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.pages.PagesRest
import net.sitekings.hermeshq.pages.pgString

/**
 * More › Webhooks (docs/spec/3x-morepages.md §13; upstream `HermesKit/Pages/More/WebhooksAPI.swift`). A created
 * webhook's secret is shown once by the page that created it: never stored, never logged.
 */

data class WebhookRoute(
    val name: String, val description: String = "", val events: List<String> = emptyList(), val skills: List<String> = emptyList(),
    val deliver: String = "log", val deliverOnly: Boolean = false, val prompt: String = "", val enabled: Boolean = true,
    val secretSet: Boolean = false, val url: String? = null, val createdAt: Double? = null,
) {
    private val eventWords: String get() = if (events.isEmpty()) "All Events" else events.joinToString(", ")
    val summary: String get() = "$eventWords → ${WebhookDeliver.label(deliver)}"
    val spokenSummary: String get() = "$eventWords to ${WebhookDeliver.label(deliver)}"

    fun matches(query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return (listOf(name, description, deliver, WebhookDeliver.label(deliver)) + events).any { it.contains(q, ignoreCase = true) }
    }

    companion object {
        private fun strings(e: JsonElement?) = (e as? JsonArray).orEmpty().mapNotNull { it.pgString()?.trim()?.takeIf(String::isNotEmpty) }

        fun from(e: JsonElement?): WebhookRoute? {
            val o = e as? JsonObject ?: return null
            val name = o["name"].pgString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return WebhookRoute(
                name, o["description"].text()?.trim() ?: "", strings(o["events"]), strings(o["skills"]),
                o["deliver"].text()?.trim()?.takeIf { it.isNotEmpty() } ?: "log", o["deliver_only"].strictBool() == true,
                o["prompt"].text() ?: "", o["enabled"].strictBool() != false, o["secret_set"].strictBool() == true,
                o["url"].text()?.takeIf { it.isNotBlank() }, MessagingDates.parse(o["created_at"]),
            )
        }
    }
}

data class WebhooksAnswer(val enabled: Boolean, val baseUrl: String?, val subscriptions: List<WebhookRoute>) {
    companion object {
        /** Null unless an object with `enabled` or `subscriptions`. */
        fun from(e: JsonElement?): WebhooksAnswer? {
            val o = e as? JsonObject ?: return null
            if ("enabled" !in o && "subscriptions" !in o) return null
            return WebhooksAnswer(o["enabled"].strictBool() == true, o["base_url"].text()?.takeIf { it.isNotBlank() },
                (o["subscriptions"] as? JsonArray).orEmpty().mapNotNull(WebhookRoute::from).distinctBy { it.name })
        }
    }
}

data class WebhookEnableResult(val needsRestart: Boolean = false, val restartStarted: Boolean = false, val restartError: String? = null) {
    val showsRestartNotice: Boolean get() = needsRestart && !restartStarted

    companion object {
        fun from(e: JsonElement?): WebhookEnableResult {
            val o = e as? JsonObject ?: return WebhookEnableResult()
            return WebhookEnableResult(o["needs_restart"].strictBool() == true, o["restart_started"].strictBool() == true, o["restart_error"].text()?.takeIf { it.isNotBlank() })
        }
    }
}

/** What `POST /api/webhooks` answers. [secret] lives only as long as the sheet that shows it. */
class WebhookCreated(val name: String, val url: String, val secret: String) {
    override fun toString() = "WebhookCreated($name)"

    companion object {
        fun from(e: JsonElement?): WebhookCreated? {
            val o = e as? JsonObject ?: return null
            return WebhookCreated(o["name"].pgString() ?: "", o["url"].text() ?: "", o["secret"].text() ?: "")
        }
    }
}

object WebhookDeliver {
    val options = listOf("log", "telegram", "discord", "slack", "email", "github_comment")

    fun label(deliver: String): String = when (deliver) {
        "log" -> "Log Only"; "telegram" -> "Telegram"; "discord" -> "Discord"; "slack" -> "Slack"
        "email" -> "Email"; "github_comment" -> "GitHub Comment"; "" -> "Log Only"; else -> deliver
    }

    fun isChat(deliver: String) = deliver == "telegram" || deliver == "discord" || deliver == "slack"
}

/** The New Webhook form. */
data class WebhookForm(
    val name: String = "", val description: String = "", val events: String = "", val skills: String = "",
    val deliver: String = "log", val deliverChatId: String = "", val deliverOnly: Boolean = false, val prompt: String = "",
) {
    val normalizedName: String get() = name.trim().lowercase().replace(" ", "-")
    val nameIsValid: Boolean get() = nameRule.matches(normalizedName)
    val canCreate: Boolean get() = nameIsValid
    val canDeliverOnly: Boolean get() = deliver != "log"

    /** Always name, deliver and deliver_only; the rest only when filled in. */
    val payload: JsonObject get() = buildJsonObject {
        put("name", name.trim())
        description.trim().takeIf { it.isNotEmpty() }?.let { put("description", it) }
        list(events).takeIf { it.isNotEmpty() }?.let { put("events", JsonArray(it.map(::JsonPrimitive))) }
        list(skills).takeIf { it.isNotEmpty() }?.let { put("skills", JsonArray(it.map(::JsonPrimitive))) }
        put("deliver", deliver)
        if (WebhookDeliver.isChat(deliver)) deliverChatId.trim().takeIf { it.isNotEmpty() }?.let { put("deliver_chat_id", it) }
        put("deliver_only", deliverOnly && canDeliverOnly)
        prompt.trim().takeIf { it.isNotEmpty() }?.let { put("prompt", it) }
    }

    companion object {
        private val nameRule = Regex("^[a-z0-9][a-z0-9_-]*$")

        /** Comma- or line-separated words, trimmed, empties dropped. */
        fun list(typed: String): List<String> = typed.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    }
}

object WebhookWords {
    const val nameTaken = "A webhook with that name already exists."
    const val restartSentence = "Webhooks are enabled, but the gateway still needs a restart before the receiver can come online."
    const val footer = "Changes take effect right away once the receiver is running. A webhook that is off rejects incoming events."

    fun createFailure(e: Throwable): String = if (PagesRest.status(e) == 409) nameTaken else PagesRest.reason(e)
    fun toggleFailure(name: String, on: Boolean) = "Couldn’t turn “$name” ${if (on) "on" else "off"}"
}

/** Webhooks' REST calls. */
class WebhooksApi(private val rest: MoreRest) {
    constructor(http: GatewayHttp) : this(MoreRest.of(http))

    suspend fun list(): WebhooksAnswer = WebhooksAnswer.from(rest.json("GET", "/api/webhooks", emptyList(), null, 30)) ?: throw UnreadableAnswer()

    suspend fun enable(): WebhookEnableResult = WebhookEnableResult.from(rest.json("POST", "/api/webhooks/enable", emptyList(), null, 60))

    suspend fun create(form: WebhookForm): WebhookCreated =
        WebhookCreated.from(rest.json("POST", "/api/webhooks", emptyList(), form.payload, 30)) ?: throw UnreadableAnswer()

    suspend fun setEnabled(name: String, on: Boolean) {
        rest.json("PUT", "/api/webhooks/${PagesRest.segment(name)}/enabled", emptyList(), buildJsonObject { put("enabled", on) }, 30)
    }

    suspend fun delete(name: String) {
        rest.json("DELETE", "/api/webhooks/${PagesRest.segment(name)}", emptyList(), null, 30)
    }

    suspend fun restart(): String = GatewayRestart.start(rest, null)
}
