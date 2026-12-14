package net.sitekings.hermeshq.settings.bots

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.pages.PagesRest

/*
 * The capabilities pages' calls (upstream HermesKit/Store/CapabilitiesStore+More.swift, McpCatalog.swift and
 * GatewaySettingsAPI.configIssues): tools and their setup, connector add / remove / test / sign-in / tool rules / entry /
 * logs, plugins, skill pages, hub search and updates. REST is scoped with `?profile=`, RPC with a `profile` param, and
 * only the params each method lists are ever sent (an unknown param is refused with 4000). Secrets (keys, bearer
 * tokens, OAuth codes) go to the gateway once and are never logged or kept here.
 */

private fun seg(s: String) = PagesRest.segment(s)

/** A slash-delimited plugin server name, segment by segment (FastAPI `{name:path}` routes). */
private fun segPath(s: String) = s.split('/').joinToString("/") { seg(it) }

internal fun isNotFound(e: Throwable) = (e as? GatewayError)?.status == 404
private fun isStatus(e: Throwable, vararg codes: Int) = (e as? GatewayError)?.status in codes.toSet()
internal fun isUnknownMethod(e: Throwable): Boolean {
    val rpc = e as? RpcException ?: return false
    val m = rpc.message.lowercase()
    return rpc.code == -32601 || m.contains("method not found") || m.contains("unknown method")
}

/** A gateway action's progress (`GET /api/actions/<name>/status`). */
data class CapAction(val running: Boolean, val exitCode: Int?, val lines: List<String>) {
    val ok: Boolean get() = !running && (exitCode ?: 0) == 0
}

private suspend fun CapabilitiesApi.rest(method: String, path: String, extra: List<Pair<String, String>> = emptyList(), body: JsonElement? = null, timeoutS: Long = 30): JsonElement {
    val a = conn.http.request(method, path, extra + q, body, timeoutS)
    if (!a.ok) {
        val detail = a.json().asObj()?.let { it.str("detail") ?: it.str("error") }
        throw GatewayError("http-${a.status}", detail?.take(240) ?: "Gateway HTTP ${a.status}", a.status, a.body)
    }
    return if (a.body.isBlank()) JsonObject(emptyMap()) else a.json() ?: JsonObject(emptyMap())
}

private fun profileParams(profile: String, more: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) = buildJsonObject { put("profile", profile); more() }

/** Starts an action, then reads its status every 1.2 s until it ends (or [ceilingMs]). */
internal suspend fun CapabilitiesApi.runAction(path: String, body: JsonObject, lines: Int = 200, ceilingMs: Long = 600_000, onStatus: (CapAction) -> Unit = {}): CapAction {
    val started = rest("POST", path, body = body).asObj()
    val name = started?.str("name") ?: started?.str("action") ?: throw GatewayError("gateway-error", "Your gateway didn’t start it.")
    val deadline = System.currentTimeMillis() + ceilingMs
    while (true) {
        delay(1_200)
        val s = rest("GET", "/api/actions/${seg(name)}/status", listOf("lines" to "$lines")).asObj() ?: continue
        val status = CapAction(s.bool("running") == true, s.int("exit_code"), (s["lines"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList())
        onStatus(status)
        if (!status.running) return status
        if (System.currentTimeMillis() > deadline) throw GatewayError("timeout", "It’s taking too long. It may still finish on your gateway.")
    }
}

// ---- Skills (§3) -------------------------------------------------------------------------------------------------

/** `GET /api/skills/content?name=`: the skill's SKILL.md. */
suspend fun CapabilitiesApi.skillContent(name: String): String = rest("GET", "/api/skills/content", listOf("name" to name)).asObj()?.str("content") ?: ""

/** `PUT /api/skills/lock {name, locked}` (Hermes 0.23.4+): lock a skill against agent edits. */
suspend fun CapabilitiesApi.setSkillLocked(name: String, locked: Boolean) {
    rest("PUT", "/api/skills/lock", body = buildJsonObject { put("name", name); put("locked", locked) })
}

/** `GET /api/skills/hub/search?q=&limit=20`; null when this Hermes has no hub search (404). */
suspend fun CapabilitiesApi.searchHub(query: String): HubSearch? = try {
    HubSearch.read(rest("GET", "/api/skills/hub/search", listOf("q" to query, "limit" to "20"), timeoutS = 45))
} catch (e: GatewayError) { if (isNotFound(e)) null else throw e }

/** `GET /api/skills/hub/updates` (Hermes 0.23.2+, 120 s); empty on an older Hermes. */
suspend fun CapabilitiesApi.skillUpdates(): List<SkillHubUpdate> = try {
    SkillHubUpdate.list(rest("GET", "/api/skills/hub/updates", timeoutS = 120))
} catch (e: GatewayError) { if (isNotFound(e)) emptyList() else throw e }

/** `POST /api/skills/hub/update`, then the action until it ends. Null: it finished well; else why not. */
suspend fun CapabilitiesApi.updateSkills(): String? {
    val s = runAction("/api/skills/hub/update", JsonObject(emptyMap()))
    return if (s.ok) null else CapabilitiesApi.failureLine(JsonArray(s.lines.map(::JsonPrimitive)))
}

// ---- Tools (§4) --------------------------------------------------------------------------------------------------

/** `GET /api/tools/toolsets?profile=` with each toolset's tools; null on a Hermes without the route (404). */
suspend fun CapabilitiesApi.toolsets(): List<Pair<net.sitekings.hermeshq.settings.Toolset, List<String>>>? = try {
    val e = rest("GET", "/api/tools/toolsets")
    val rows = (e as? JsonArray) ?: e.asObj()?.get("toolsets") as? JsonArray ?: JsonArray(emptyList())
    rows.mapNotNull { r ->
        val o = r.asObj() ?: return@mapNotNull null
        val t = net.sitekings.hermeshq.settings.Toolset.from(o) ?: return@mapNotNull null
        if (t.name in net.sitekings.hermeshq.settings.Toolset.hidden) null else t to o.strings("tools")
    }
} catch (e: GatewayError) { if (isNotFound(e)) null else throw e }

suspend fun CapabilitiesApi.setToolset(name: String, enabled: Boolean) {
    rest("PUT", "/api/tools/toolsets/${seg(name)}", body = buildJsonObject { put("enabled", enabled) })
}

/** Calls per tool over the last year (best effort). */
suspend fun CapabilitiesApi.toolUsage(): Map<String, Int> = rest("GET", "/api/analytics/usage", listOf("days" to "365")).asObj()
    ?.rows("tools")?.mapNotNull { r -> r.t("tool")?.let { t -> r.int("count")?.let { t to maxOf(0, it) } } }?.toMap() ?: emptyMap()

/** Null: this Hermes has no tool setup routes (404). */
suspend fun CapabilitiesApi.toolsetConfig(name: String): ToolsetConfig? = try {
    ToolsetConfig.read(rest("GET", "/api/tools/toolsets/${seg(name)}/config"))
} catch (e: GatewayError) { if (isNotFound(e)) null else throw e }

/** True when the gateway says the provider needs a Nous sign-in before it works. */
suspend fun CapabilitiesApi.selectProvider(toolset: String, provider: String, capability: String?): Boolean =
    rest("PUT", "/api/tools/toolsets/${seg(toolset)}/provider", body = buildJsonObject {
        put("provider", provider); capability?.let { put("capability", it) }
    }).asObj()?.bool("needs_nous_auth") ?: false

suspend fun CapabilitiesApi.toolModels(toolset: String, provider: String): ToolModels? = try {
    ToolModels.read(rest("GET", "/api/tools/toolsets/${seg(toolset)}/models", listOf("provider" to provider)))
} catch (e: GatewayError) { if (isNotFound(e)) null else throw e }

suspend fun CapabilitiesApi.setToolModel(toolset: String, model: String, provider: String) {
    rest("PUT", "/api/tools/toolsets/${seg(toolset)}/model", body = buildJsonObject { put("model", model); put("provider", provider) })
}

/** `GET /api/tools/terminal/backends`. */
suspend fun CapabilitiesApi.terminalBackends(): List<TerminalBackend> = TerminalBackend.list(rest("GET", "/api/tools/terminal/backends"))

/** `PUT /api/tools/terminal/backend {backend}`. */
suspend fun CapabilitiesApi.setTerminalBackend(name: String) {
    rest("PUT", "/api/tools/terminal/backend", body = buildJsonObject { put("backend", name) })
}

/** `POST …/post-setup {key}`, then its action until it ends (10 minutes at most). */
suspend fun CapabilitiesApi.postSetup(toolset: String, key: String, onStatus: (CapAction) -> Unit = {}): CapAction =
    runAction("/api/tools/toolsets/${seg(toolset)}/post-setup", buildJsonObject { put("key", key) }, lines = 300, onStatus = onStatus)

/** `PUT /api/env {key, value}` for this bot. The value is sent once and not kept here. */
suspend fun CapabilitiesApi.setEnv(key: String, value: String) {
    rest("PUT", "/api/env", body = buildJsonObject { put("key", key); put("value", value) })
}

/** `DELETE /api/env {key}`; a key already gone counts as removed. */
suspend fun CapabilitiesApi.deleteEnv(key: String) {
    try { rest("DELETE", "/api/env", body = buildJsonObject { put("key", key) }) } catch (e: GatewayError) { if (!isNotFound(e)) throw e }
}

// ---- Connectors (§5) ---------------------------------------------------------------------------------------------

suspend fun CapabilitiesApi.servers(): List<McpServer> {
    val p = profileParams(profile)
    val list = conn.call("mcp.servers.list", p, 30_000)
    val status = runCatching { conn.call("mcp.servers.status", p, 30_000) }.getOrNull()
    return McpServer.list(list, status)
}

suspend fun CapabilitiesApi.reloadMcp() {
    runCatching { conn.call("reload.mcp", buildJsonObject { put("confirm", true) }, 30_000) }
}

/** `mcp.servers.add`. [bearer] goes in `bearer_token`, never inside `config`. */
suspend fun CapabilitiesApi.mcpAdd(name: String, config: JsonObject, bearer: String?) {
    conn.call("mcp.servers.add", profileParams(profile) {
        put("name", name); put("config", config)
        if (!bearer.isNullOrEmpty()) put("bearer_token", bearer)
    }, 30_000)
}

/** `mcp.servers.remove`; a server that is already gone (4064) counts as removed. */
suspend fun CapabilitiesApi.mcpRemove(name: String) {
    try { conn.call("mcp.servers.remove", profileParams(profile) { put("name", name) }, 30_000) }
    catch (e: RpcException) { if (e.code != 4064) throw e }
}

/** `mcp.servers.test`; [refresh] (Hermes v1.0.0+) forces a live re-probe, dropped on an older gateway that refuses it. */
suspend fun CapabilitiesApi.mcpTest(name: String, refresh: Boolean = false): McpProbe = try {
    McpProbe.read(conn.call("mcp.servers.test", profileParams(profile) { put("name", name); if (refresh) put("refresh", true) }, 60_000))
} catch (e: RpcException) {
    if (refresh && e.code == 4000) McpProbe.read(conn.call("mcp.servers.test", profileParams(profile) { put("name", name) }, 60_000)) else throw e
}

/** The server's own entry from `GET /api/config` (`mcp_servers[name]`); the rest of the body is dropped at once. */
suspend fun CapabilitiesApi.mcpEntry(name: String): JsonObject? {
    val cfg = rest("GET", "/api/config").asObj() ?: throw GatewayError("not-hermes", "Your gateway’s answer wasn’t a configuration.")
    val servers = cfg["mcp_servers"] ?: return null
    val map = servers as? JsonObject ?: throw GatewayError("not-hermes", "Your gateway’s answer wasn’t a configuration.")
    return map[name] as? JsonObject
}

/**
 * Saves which tools a connector registers: atomic `PUT /api/mcp/servers/<name>/tools` (v1.0.0, config and plugin
 * servers), else (404/405) the older remove-then-add with one rollback.
 */
suspend fun CapabilitiesApi.saveToolRules(name: String, disabled: List<String>, discovered: List<String>): ToolRulesOutcome {
    val old = mcpEntry(name)
    val include: List<String>?
    val exclude: List<String>?
    if (old != null) {
        val next = McpToolFilter.setDisabled(old, disabled, discovered)
        if (next == old) return ToolRulesOutcome.Unchanged
        McpToolFilter.read(next).let { include = it.first; exclude = it.second }
    } else { include = null; exclude = disabled.ifEmpty { null } }
    val body = profileParams(profile) {
        include?.let { put("include", JsonArray(it.map(::JsonPrimitive))) }
        exclude?.let { put("exclude", JsonArray(it.map(::JsonPrimitive))) }
    }
    try {
        rest("PUT", "/api/mcp/servers/${seg(name)}/tools", body = body)
        reloadMcp()
        return ToolRulesOutcome.Saved
    } catch (e: GatewayError) {
        if (!isStatus(e, 404, 405)) throw e
    }
    old ?: return ToolRulesOutcome.Gone
    if (McpToolFilter.looksRedacted(old)) throw GatewayError("gateway-error", "This connector’s tool list can be changed on ${net.sitekings.hermeshq.more.MoreWire.hostPhrase}.")
    return replaceEntry(name, old, McpToolFilter.setDisabled(old, disabled, discovered))
}

/**
 * Whether the add-on on this computer puts an approval in front of a tool set to ask (`toolPermissions` in its status,
 * hermes-hq-push 0.9.86), and whether its Hermes can ask at all. Without it the levels would be saved and do nothing, so
 * the page offers only on and off. [ToolLevelSupport.NONE] when the status can't be read.
 */
suspend fun CapabilitiesApi.addOnToolLevels(): ToolLevelSupport = try {
    val a = conn.http.request("GET", "/api/plugins/hermes-hq-push/status", timeoutS = 15)
    if (a.ok) ToolLevelSupport.read(a.json()) else ToolLevelSupport.NONE
} catch (e: Exception) {
    if (e is kotlinx.coroutines.CancellationException) throw e
    ToolLevelSupport.NONE
}

/**
 * Saves each tool's level (Always allow / Auto-review / Needs approval / Blocked; upstream `saveToolPolicies`). The
 * asking levels live in the connector's own entry (`tools.permissions`), which the atomic tools route can't write, so a
 * change to them goes through the remove-then-add with one rollback; on/off alone keeps the atomic route. A plugin
 * connector (no entry) has on and off only.
 */
suspend fun CapabilitiesApi.saveToolPolicies(name: String, permissions: Map<String, McpToolPermission>, discovered: List<String>): ToolRulesOutcome {
    val blocked = discovered.filter { permissions[it] == McpToolPermission.BLOCKED }
    val old = mcpEntry(name) ?: return saveToolRules(name, blocked, discovered)
    val next = McpToolFilter.setPermissions(old, permissions, discovered)
    if (next == old) return ToolRulesOutcome.Unchanged
    val oldLevels = (old["tools"] as? JsonObject)?.get("permissions")
    val newLevels = (next["tools"] as? JsonObject)?.get("permissions")
    if (oldLevels == newLevels) return saveToolRules(name, blocked, discovered)
    if (McpToolFilter.looksRedacted(old)) throw GatewayError("gateway-error", "This connector’s tool list can be changed on ${net.sitekings.hermeshq.more.MoreWire.hostPhrase}.")
    return replaceEntry(name, old, next)
}

/** The older remove-then-add with one rollback: [Lost] only when the gateway refused to put the old entry back. */
private suspend fun CapabilitiesApi.replaceEntry(name: String, old: JsonObject, next: JsonObject): ToolRulesOutcome {
    conn.call("mcp.servers.remove", profileParams(profile) { put("name", name) }, 30_000)
    try {
        conn.call("mcp.servers.add", profileParams(profile) { put("name", name); put("config", next) }, 30_000)
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        val reason = net.sitekings.hermeshq.settings.SettingsApi.errorText(e)
        return try {
            conn.call("mcp.servers.add", profileParams(profile) { put("name", name); put("config", old) }, 30_000)
            reloadMcp()
            ToolRulesOutcome.RolledBack(reason)
        } catch (again: Exception) {
            if (again is kotlinx.coroutines.CancellationException) throw again
            ToolRulesOutcome.Lost(reason)
        }
    }
    reloadMcp()
    return ToolRulesOutcome.Saved
}

/** Lines of a gateway log file (`GET /api/logs?file=&lines=&search=`), masked before they are shown. */
suspend fun CapabilitiesApi.logs(file: String, lines: Int, search: String?): List<String> =
    (rest("GET", "/api/logs", listOfNotNull("file" to file, "lines" to "$lines", search?.takeIf { it.isNotEmpty() }?.let { "search" to it }))
        .asObj()?.get("lines") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.map(McpEntryMask::text) ?: emptyList()

suspend fun CapabilitiesApi.oauthStart(name: String, redirect: String): McpOAuthStart {
    val o = conn.call("mcp.servers.oauth.start", profileParams(profile) { put("name", name); put("client_redirect_uri", redirect) }, 30_000).asObj()
        ?: JsonObject(emptyMap())
    return McpOAuthStart(o.words("session_id"), o.words("auth_url"))
}

/** Sends `code`/`state` or `error`; `iss` only when present. */
suspend fun CapabilitiesApi.oauthCallback(name: String, session: String, code: String?, error: String?, state: String?, iss: String?) {
    conn.call("mcp.servers.oauth.callback", profileParams(profile) {
        put("name", name); put("session_id", session)
        if (!error.isNullOrEmpty()) put("error", error) else if (code != null) put("code", code)
        state?.let { put("state", it) }
        if (!iss.isNullOrEmpty()) put("iss", iss)
    }, 30_000)
}

suspend fun CapabilitiesApi.oauthPoll(name: String, session: String): McpOAuthPoll {
    val o = conn.call("mcp.servers.oauth.poll", profileParams(profile) { put("name", name); put("session_id", session) }, 10_000).asObj()
        ?: JsonObject(emptyMap())
    return McpOAuthPoll(o.t("status") ?: "pending", o.words("error_message"), (o["tools"] as? JsonArray)?.size ?: 0)
}

suspend fun CapabilitiesApi.oauthCancel(name: String, session: String) {
    runCatching { conn.call("mcp.servers.oauth.cancel", profileParams(profile) { put("name", name); put("session_id", session) }, 10_000) }
}

// ---- Plugins (§9) ------------------------------------------------------------------------------------------------

/** `plugins.manage {action: list}`; a reply without a list is an error, never "no plugins". */
suspend fun CapabilitiesApi.plugins(): List<PluginInfo> =
    PluginInfo.list(conn.call("plugins.manage", buildJsonObject { put("action", "list"); put("profile", profile) }, 30_000))
        ?: throw GatewayError("not-hermes", "Your gateway’s answer couldn’t be read.")

suspend fun CapabilitiesApi.plugin(action: PluginAction): PluginResult = PluginResult.read(conn.call("plugins.manage", action.params(profile), action.timeoutMs))

/** Pre-install inspection (v1.0.2); null on a gateway without `inspect` (-32601 / 4000). */
suspend fun CapabilitiesApi.inspectPlugin(identifier: String, ref: String?): PluginResult? = try {
    plugin(PluginAction.Inspect(identifier, ref))
} catch (e: RpcException) { if (e.code == -32601 || e.code == 4000) null else throw e }

/** True when `plugins.manage install` threw 5026 for a "caution" scan (never "dangerous"): it can be forced. */
fun isCautionScanBlock(e: Throwable): Boolean {
    val rpc = e as? RpcException ?: return false
    if (rpc.code != 5026) return false
    val m = rpc.message.lowercase()
    return !m.contains("dangerous") && (m.contains("caution verdict") || m.contains("verdict: caution"))
}

// ---- Configuration issues ----------------------------------------------------------------------------------------

/** `GET /api/config/issues?profile=` (v1.0.0): startup `config.yaml` warnings and errors; empty on an older Hermes. */
suspend fun CapabilitiesApi.configIssues(): List<ConfigIssue> = try {
    ConfigIssue.list(rest("GET", "/api/config/issues"))
} catch (e: GatewayError) { if (isNotFound(e)) emptyList() else throw e }
