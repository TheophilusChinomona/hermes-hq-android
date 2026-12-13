package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.settings.bots.CapabilitiesApi

/**
 * More › Composio (upstream `HermesKit/Composio/ComposioGateway.swift`, spec 3x-capabilities §10.6): one shared record
 * on the default bot (`ui_meta["dispatch-composio"]`) and, per bot, an MCP server named `composio` reading the key from
 * that bot's env (`COMPOSIO_API_KEY`). This app reads both and can turn a bot's apps off; the key is never read.
 */
object Composio {
    const val META_KEY = "dispatch-composio"
    const val SERVER = "composio"
    const val ENV_KEY = "COMPOSIO_API_KEY"

    data class Record(val userId: String, val sessionId: String, val allBots: Boolean)

    fun read(value: JsonElement?): Record? {
        val o = value.asObj() ?: return null
        val user = o.str("userId")?.trim()?.ifEmpty { null } ?: return null
        return Record(user, o.str("sessionId")?.trim() ?: "", o.bool("allBots") ?: false)
    }
}

class ComposioApi(private val conn: GatewayConnection) {
    suspend fun record(): Composio.Record? {
        val r = conn.call("profiles.list", buildJsonObject { put("include_sessions", false) }, 30_000)
        val rows = (r.asObj()?.get("profiles") as? JsonArray)?.mapNotNull { it.asObj() } ?: return null
        val row = rows.firstOrNull { it.str("name")?.trim() == "default" } ?: return null
        return Composio.read(row["ui_meta"].asObj()?.get(Composio.META_KEY))
    }

    /** Whether [profile] has the `composio` server, and whether it's on. null: no server. */
    suspend fun server(profile: String): Boolean? = CapabilitiesApi(conn, profile).connectors().firstOrNull { it.name == Composio.SERVER }?.enabled

    /** Takes a bot's apps away: its server, then its key, then a reload. Connected accounts stay with Composio. */
    suspend fun turnOff(profile: String) {
        val p = buildJsonObject { put("profile", profile); put("name", Composio.SERVER) }
        try { conn.call("mcp.servers.remove", p, 30_000) } catch (e: net.sitekings.hermeshq.net.RpcException) {
            if (!(e.message.contains("not found", ignoreCase = true) || e.message.contains("no such", ignoreCase = true))) throw e
        }
        val a = conn.http.request("DELETE", "/api/env", MoreWire.profileQuery(profile), buildJsonObject { put("key", Composio.ENV_KEY) }, timeoutS = 30)
        if (!a.ok && a.status != 404) throw GatewayError("http-${a.status}", "Hermes didn’t remove the Composio key (HTTP ${a.status}).")
        runCatching { conn.call("reload.mcp", buildJsonObject { put("confirm", true) }, 30_000) }
    }

}
