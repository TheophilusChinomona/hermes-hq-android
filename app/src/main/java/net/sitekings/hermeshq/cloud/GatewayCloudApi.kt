package net.sitekings.hermeshq.cloud

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HttpAnswer
import net.sitekings.hermeshq.settings.SettingsApi

// The gateway's own Hermes Cloud bridge (iOS HermesKit/Gateways/GatewayCloudAPI.swift): `/api/cloud/machines(/refresh)`,
// `/api/cloud/agents` and `/api/cloud/agents/{id}/{start,connect,token}`, run as the gateway's sign-in. Additive beside
// the phone's own Portal login (HermesCloudClient).

/** Structured error from the `/api/cloud` routes (`{ detail: { code, message } }`). */
class GatewayCloudError(val status: Int, val code: String?, message: String) : Exception(message) {
    companion object {
        fun from(answer: HttpAnswer): GatewayCloudError {
            val json = answer.json()
            val plain = "Gateway HTTP ${answer.status}"
            (json["detail"] as? JsonObject)?.let { d -> return GatewayCloudError(answer.status, d["code"].trimmed, d["message"].trimmed ?: plain) }
            json["detail"].trimmed?.let { return GatewayCloudError(answer.status, null, it) }
            return GatewayCloudError(answer.status, null, plain)
        }
    }
}

/** One machine / agent row from `/api/cloud/machines` or `/api/cloud/agents`. */
data class CloudMachineAgent(val id: String, val name: String, val status: String, val url: String?, val accountId: String?, val orgId: String?) {
    companion object {
        fun read(value: JsonElement?): CloudMachineAgent? {
            val id = value["agent_id"].trimmed ?: value["id"].trimmed ?: return null
            return CloudMachineAgent(
                id, value["name"].trimmed ?: value["label"].trimmed ?: id,
                value["status"].trimmed ?: value["state"].trimmed ?: "unknown",
                value["url"].trimmed ?: value["gateway_url"].trimmed,
                value["account_id"].trimmed ?: value["accountId"].trimmed,
                value["org_id"].trimmed ?: value["orgId"].trimmed,
            )
        }
    }
}

/** `GET /api/cloud/machines` and `POST /api/cloud/machines/refresh`. */
data class CloudMachinesSnapshot(val accountId: String?, val loggedIn: Boolean, val machines: List<CloudMachineAgent>, val stale: Boolean) {
    companion object {
        fun read(value: JsonElement?): CloudMachinesSnapshot {
            val rows = ((value["machines"] ?: value["agents"]) as? JsonArray).orEmpty().mapNotNull(CloudMachineAgent::read)
            return CloudMachinesSnapshot(
                value["account_id"].trimmed ?: value["accountId"].trimmed,
                value["logged_in"].bool ?: value["loggedIn"].bool ?: rows.isNotEmpty(),
                rows, value["stale"].bool ?: false,
            )
        }
    }
}

/** `POST /api/cloud/agents/{id}/start` or `/connect`. */
data class CloudAgentConnectResult(val status: String, val url: String?, val ready: Boolean) {
    companion object {
        fun read(value: JsonElement?): CloudAgentConnectResult {
            val status = value["status"].trimmed ?: value["state"].trimmed ?: "ok"
            return CloudAgentConnectResult(status, value["url"].trimmed ?: value["gateway_url"].trimmed,
                value["ready"].bool ?: (status == "running" || status == "connected" || status == "ok"))
        }
    }
}

/** The machine pass from `POST /api/cloud/agents/{id}/token`. Never logged. */
data class CloudAgentMachineToken(val token: String, val expiresAt: Double?, val url: String?) {
    override fun toString(): String = "CloudAgentMachineToken(expiresAt=$expiresAt)"

    companion object {
        fun read(value: JsonElement?): CloudAgentMachineToken? {
            val token = value["token"].trimmed ?: value["access_token"].trimmed ?: return null
            return CloudAgentMachineToken(token, value["expires_at"].number ?: value["expiresAt"].number, value["url"].trimmed ?: value["gateway_url"].trimmed)
        }
    }
}

class GatewayCloudApi(private val http: GatewayHttp) {
    private suspend fun call(method: String, path: String, query: List<Pair<String, String>> = emptyList(), body: JsonElement? = null): JsonElement {
        val answer = http.request(method, path, query, body)
        if (!answer.ok) throw GatewayCloudError.from(answer)
        return if (answer.body.isBlank()) JsonObject(emptyMap()) else answer.json() ?: throw GatewayCloudError(answer.status, null, "Unexpected answer.")
    }

    private fun account(account: String?) = account?.takeIf { it.isNotEmpty() }?.let { listOf("account" to it) }.orEmpty()

    suspend fun machines(): CloudMachinesSnapshot = CloudMachinesSnapshot.read(call("GET", "/api/cloud/machines"))

    suspend fun refreshMachines(accountId: String? = null): CloudMachinesSnapshot {
        val body = accountId?.takeIf { it.isNotEmpty() }?.let { buildJsonObject { put("accountId", it) } }
        return CloudMachinesSnapshot.read(call("POST", "/api/cloud/machines/refresh", body = body))
    }

    suspend fun discoverAgents(org: String? = null, account: String? = null): List<CloudMachineAgent> {
        val q = buildList {
            org?.takeIf { it.isNotEmpty() }?.let { add("org" to it) }
            account?.takeIf { it.isNotEmpty() }?.let { add("account" to it) }
        }
        val json = call("GET", "/api/cloud/agents", q)
        return ((json["agents"] ?: json["machines"] ?: json) as? JsonArray).orEmpty().mapNotNull(CloudMachineAgent::read)
    }

    suspend fun startAgent(agentId: String, account: String? = null): CloudAgentConnectResult =
        CloudAgentConnectResult.read(call("POST", "/api/cloud/agents/${SettingsApi.segment(agentId)}/start", account(account)))

    suspend fun connectAgent(agentId: String, account: String? = null): CloudAgentConnectResult =
        CloudAgentConnectResult.read(call("POST", "/api/cloud/agents/${SettingsApi.segment(agentId)}/connect", account(account)))

    /** Mints or reuses an agent-audience machine token. Pass [rejectedToken] after a 401 from the agent to force a new one. */
    suspend fun mintAgentToken(agentId: String, account: String? = null, rejectedToken: String? = null): CloudAgentMachineToken? {
        val body = rejectedToken?.takeIf { it.isNotEmpty() }?.let { buildJsonObject { put("rejectedToken", it) } }
        return CloudAgentMachineToken.read(call("POST", "/api/cloud/agents/${SettingsApi.segment(agentId)}/token", account(account), body))
    }
}
