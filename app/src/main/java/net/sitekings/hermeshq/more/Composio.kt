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
 * that bot's env (`COMPOSIO_API_KEY`). The key goes to a bot only as its env value; the server entry names it as
 * `${COMPOSIO_API_KEY}`, never the key itself.
 */
object Composio {
    const val META_KEY = "dispatch-composio"
    const val SERVER = "composio"
    const val ENV_KEY = "COMPOSIO_API_KEY"

    data class Record(val userId: String, val sessionId: String, val allBots: Boolean) {
        val json get() = buildJsonObject { put("userId", userId); put("sessionId", sessionId); put("allBots", allBots) }
    }

    /** The web app's own id shape ("dispatch-" and 12 hex digits), so either app recognises the other's record. */
    fun newUserId(random: java.util.Random = java.security.SecureRandom()): String =
        "dispatch-" + (0 until 6).joinToString("") { "%02x".format(random.nextInt(256)) }

    /** The entry a bot gets: the session's MCP URL and the literal `${COMPOSIO_API_KEY}` reference, never the key. */
    fun entry(mcpUrl: String) = buildJsonObject {
        put("url", mcpUrl)
        put("headers", buildJsonObject { put("x-api-key", "\${$ENV_KEY}") })
    }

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

    /** The shared record on the default bot; null clears it. */
    suspend fun write(record: Composio.Record?) {
        val r = conn.call("profiles.configure", buildJsonObject {
            put("name", "default")
            put("ui_meta", buildJsonObject { put(Composio.META_KEY, record?.json ?: kotlinx.serialization.json.JsonNull) })
        }, 30_000)
        val applied = r.asObj()?.get("applied").asObj()?.bool("ui_meta")
        if (applied != true) throw GatewayError("gateway-error", "This gateway couldn’t save the Composio setting.")
    }

    /** Gives a bot the apps: the key into its env, the server (replacing an old one), then a reload. */
    suspend fun turnOn(profile: String, key: String, mcpUrl: String) {
        val a = conn.http.request("PUT", "/api/env", MoreWire.profileQuery(profile), buildJsonObject { put("key", Composio.ENV_KEY); put("value", key) }, timeoutS = 30)
        if (!a.ok) throw GatewayError("http-${a.status}", "Hermes didn’t save the Composio key (HTTP ${a.status}).")
        removeServer(profile)
        conn.call("mcp.servers.add", buildJsonObject {
            put("profile", profile); put("name", Composio.SERVER); put("config", Composio.entry(mcpUrl))
        }, 30_000)
        runCatching { conn.call("reload.mcp", buildJsonObject { put("confirm", true) }, 30_000) }
    }

    /** The key a bot already holds (an explicit tap only; Hermes allows 5 of these per 30 s). Held in memory only. */
    suspend fun revealKey(profile: String): String? {
        val a = conn.http.request("POST", "/api/env/reveal", MoreWire.profileQuery(profile), buildJsonObject { put("key", Composio.ENV_KEY) }, timeoutS = 30)
        if (a.status == 404) return null
        if (a.status == 429) throw GatewayError("http-429", "Your gateway is busy. Wait half a minute, then try again.")
        if (!a.ok) throw GatewayError("http-${a.status}", "Hermes didn’t answer (HTTP ${a.status}).")
        return a.json().asObj()?.str("value")?.trim()?.ifEmpty { null }
    }

    private suspend fun removeServer(profile: String) {
        val p = buildJsonObject { put("profile", profile); put("name", Composio.SERVER) }
        try { conn.call("mcp.servers.remove", p, 30_000) } catch (e: net.sitekings.hermeshq.net.RpcException) {
            if (!(e.code == 4064 || e.message.contains("not found", ignoreCase = true) || e.message.contains("no such", ignoreCase = true))) throw e
        }
    }

    /** Takes a bot's apps away: its server, then its key, then a reload. Connected accounts stay with Composio. */
    suspend fun turnOff(profile: String) {
        removeServer(profile)
        val a = conn.http.request("DELETE", "/api/env", MoreWire.profileQuery(profile), buildJsonObject { put("key", Composio.ENV_KEY) }, timeoutS = 30)
        if (!a.ok && a.status != 404) throw GatewayError("http-${a.status}", "Hermes didn’t remove the Composio key (HTTP ${a.status}).")
        runCatching { conn.call("reload.mcp", buildJsonObject { put("confirm", true) }, 30_000) }
    }

}
