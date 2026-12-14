package net.sitekings.hermeshq.settings.bots

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.int

/*
 * Wire types of the capabilities pages (upstream HermesKit/Contracts+capabilities.swift, McpToolFilter.swift,
 * McpEntryMask.swift, ConfigIssues.swift, Contracts+settings.swift). Decoding is lenient everywhere: an unknown key is
 * ignored, a missing optional field never fails a page. Nothing here logs a value.
 */

internal fun JsonElement?.text(): String? = asStr()?.trim()?.takeIf { it.isNotEmpty() }
internal fun JsonObject.t(key: String): String? = this[key].text()
internal fun JsonObject.words(key: String): String = this[key].asStr()?.trim() ?: ""
internal fun JsonObject.strings(key: String): List<String> = (this[key] as? JsonArray)?.mapNotNull { it.text() } ?: emptyList()
internal fun JsonObject.rows(key: String): List<JsonObject> = (this[key] as? JsonArray)?.mapNotNull { it.asObj() } ?: emptyList()

// ---- Skills ------------------------------------------------------------------------------------------------------

/** One Skills Hub search hit (`GET /api/skills/hub/search`). */
data class HubSkill(val name: String, val description: String, val identifier: String, val source: String, val trust: String, val repo: String?) {
    val trustWord: String get() = when (trust) { "official" -> "Official"; "trusted", "verified" -> "Trusted"; else -> "Community" }
}

data class HubSearch(val results: List<HubSkill>, val installed: Set<String>) {
    companion object {
        fun read(e: JsonElement?): HubSearch {
            val o = e.asObj() ?: return HubSearch(emptyList(), emptySet())
            val seen = HashSet<String>()
            val hits = o.rows("results").mapNotNull { r ->
                val name = r.t("name") ?: return@mapNotNull null
                val id = r.t("identifier") ?: return@mapNotNull null
                if (!seen.add(id)) return@mapNotNull null
                HubSkill(name, r.words("description"), id, r.t("source") ?: "", r.t("trust_level") ?: "community", r.t("repo"))
            }
            return HubSearch(hits, o.obj("installed")?.keys ?: emptySet())
        }
        private fun JsonObject.obj(k: String) = this[k] as? JsonObject
    }
}

/** A hub skill with a newer upstream version (`GET /api/skills/hub/updates`). */
data class SkillHubUpdate(val name: String, val identifier: String, val source: String) {
    companion object {
        fun list(e: JsonElement?): List<SkillHubUpdate> {
            val seen = HashSet<String>()
            return e.asObj()?.rows("updates")?.mapNotNull { r ->
                val name = r.t("name") ?: return@mapNotNull null
                val id = r.t("identifier") ?: name
                if (!seen.add(id)) return@mapNotNull null
                SkillHubUpdate(name, id, r.t("source") ?: "")
            } ?: emptyList()
        }
    }
}

// ---- Tools -------------------------------------------------------------------------------------------------------

data class ToolEnvVar(val key: String, val prompt: String, val url: String?, val placeholder: String?, val isSet: Boolean)

data class ToolProvider(
    val name: String, val badge: String, val tag: String, val isActive: Boolean, val status: String?, val postSetup: String?,
    val envVars: List<ToolEnvVar>, val webBackend: String?, val capabilities: List<String>,
) {
    /** "Ready" / "Needs keys" / "Setup required" / "Needs sign-in"; null for an older gateway that sends no status. */
    val statusWord: String? get() = when (status) {
        "ready" -> "Ready"; "needs_keys" -> "Needs keys"; "needs_setup" -> "Setup required"; "needs_auth" -> "Needs sign-in"; else -> null
    }
}

/** `GET /api/tools/toolsets/<name>/config`. */
data class ToolsetConfig(val hasCategory: Boolean, val providers: List<ToolProvider>, val searchBackend: String?, val extractBackend: String?) {
    companion object {
        fun read(e: JsonElement?): ToolsetConfig {
            val o = e.asObj() ?: JsonObject(emptyMap())
            val providers = o.rows("providers").mapNotNull { row ->
                val name = row.t("name") ?: return@mapNotNull null
                val vars = row.rows("env_vars").mapNotNull { item ->
                    val key = item.t("key") ?: return@mapNotNull null
                    val url = item.t("url")?.takeIf { it.lowercase().startsWith("https://") }
                    // A default that looks like a credential is never shown, even as a placeholder.
                    val hint = item.t("default")?.takeIf { McpEntryMask.text(it) == it }
                    ToolEnvVar(key, item.t("prompt") ?: key, url, hint, item.bool("is_set") ?: false)
                }
                ToolProvider(
                    name, row.words("badge"), row.words("tag"), row.bool("is_active") ?: false, row.t("status"), row.t("post_setup"),
                    vars, row.t("web_backend"), row.strings("capabilities"),
                )
            }
            return ToolsetConfig(o.bool("has_category") ?: false, providers, o.t("active_search_backend"), o.t("active_extract_backend"))
        }
    }
}

data class ToolModel(val id: String, val display: String, val caption: String)

/** `GET /api/tools/toolsets/<name>/models?provider=`; null when the provider has no model choice. */
data class ToolModels(val provider: String, val current: String?, val fallback: String?, val models: List<ToolModel>) {
    companion object {
        fun read(e: JsonElement?): ToolModels? {
            val o = e.asObj() ?: return null
            if (o.bool("has_models") != true) return null
            val models = o.rows("models").mapNotNull { r ->
                val id = r.t("id") ?: return@mapNotNull null
                ToolModel(id, r.t("display") ?: id, listOf("speed", "strengths", "price").mapNotNull { r.t(it) }.joinToString(" · "))
            }
            if (models.isEmpty()) return null
            return ToolModels(o.words("provider"), o.t("current"), o.t("default"), models)
        }
    }
}

/** One row of `GET /api/tools/terminal/backends`. */
data class TerminalBackend(val name: String, val label: String, val description: String, val active: Boolean, val status: String, val detail: String) {
    val isReady: Boolean get() = status == "ready"
    val statusWord: String get() = if (isReady) "Ready" else if (status == "unavailable") "Unavailable" else "Needs setup"

    companion object {
        fun list(e: JsonElement?): List<TerminalBackend> {
            val o = e.asObj() ?: return emptyList()
            val active = o.t("active")
            return o.rows("backends").mapNotNull { r ->
                val name = r.t("name") ?: return@mapNotNull null
                TerminalBackend(name, r.t("label") ?: name, r.words("description"), r.bool("active") ?: (name == active), r.t("status") ?: "ready", r.words("detail"))
            }
        }
    }
}

// ---- Connectors --------------------------------------------------------------------------------------------------

/** One connector: `mcp.servers.list` joined with `mcp.servers.status`. */
data class McpServer(
    val name: String, val transport: String, val enabled: Boolean, val source: String, val plugin: String?,
    val status: String?, val tools: Int?, val auth: String?, val oauthTokensPresent: Boolean?, val url: String?,
    val command: String?, val hasHeaders: Boolean, val description: String?,
) {
    val title: String get() = ConnectorTitle.title(name)
    val fromPlugin: Boolean get() = source == "plugin" && plugin != null
    val usesOAuth: Boolean get() = auth == "oauth"

    /** The connector's state in words (spec 3x-capabilities §9.2). */
    val statusWords: String get() = when {
        !enabled -> "Off"
        usesOAuth && oauthTokensPresent == false -> "Needs sign-in"
        status == "connected" -> "Connected · ${tools ?: 0} ${if (tools == 1) "tool" else "tools"}"
        status == "connecting" -> "Connecting…"
        status == "failed" || status == "error" -> "Couldn’t connect"
        status == "configured" || status == "lazy" -> "Starts when needed"
        else -> "Not started"
    }

    companion object {
        fun list(servers: JsonElement?, status: JsonElement?): List<McpServer> {
            val states = (status.asObj()?.rows("servers") ?: emptyList()).associateBy { it.t("name") }
            return (servers.asObj()?.rows("servers") ?: emptyList()).mapNotNull { row ->
                val name = row.t("name") ?: return@mapNotNull null
                val s = states[name]
                McpServer(
                    name = name, transport = row.words("transport"), enabled = row.bool("enabled") ?: (s?.bool("disabled") != true),
                    source = row.t("source") ?: s?.t("source") ?: "config", plugin = row.t("plugin") ?: s?.t("plugin"),
                    status = s?.t("status"), tools = s?.let { it.int("tools") ?: (it["tools"] as? JsonArray)?.size },
                    auth = row.t("auth"), oauthTokensPresent = row.bool("oauth_tokens_present"), url = row.t("url"),
                    command = row.t("command"),
                    hasHeaders = ((row["headers"] as? JsonObject)?.isNotEmpty() == true) || row.t("auth") == "header",
                    description = row.t("description"),
                )
            }.sortedBy { it.name.lowercase() }
        }
    }
}

data class McpTool(val name: String, val description: String)

/** `mcp.servers.test`: whether it answered and the tools it brings. */
data class McpProbe(val ok: Boolean, val tools: List<McpTool>, val error: String?, val oauthNeeded: Boolean, val oauthTokensPresent: Boolean?) {
    /** True only when the probe failed for missing OAuth credentials (an `auth: oauth` server always says oauth_needed). */
    val needsSignIn: Boolean get() = oauthNeeded && (!ok || oauthTokensPresent == false)

    companion object {
        fun read(e: JsonElement?): McpProbe {
            val o = e.asObj() ?: JsonObject(emptyMap())
            return McpProbe(
                o.bool("ok") ?: false,
                o.rows("tools").mapNotNull { r -> r.t("name")?.let { McpTool(it, r.words("description")) } },
                o.t("error"), o.bool("oauth_needed") ?: false, o.bool("oauth_tokens_present"),
            )
        }
    }
}

data class McpOAuthStart(val sessionId: String, val authUrl: String)
data class McpOAuthPoll(val status: String, val errorMessage: String, val tools: Int)

/** What saving a connector's tool rules ended as. */
sealed class ToolRulesOutcome {
    data object Saved : ToolRulesOutcome()
    data object Unchanged : ToolRulesOutcome()
    data object Gone : ToolRulesOutcome()
    data class RolledBack(val reason: String) : ToolRulesOutcome()
    data class Lost(val reason: String) : ToolRulesOutcome()
}

/**
 * How far a bot may go with one tool of a connector (`tools.permissions[tool]` in its entry; upstream
 * `McpToolPermission`). Hermes itself knows only on and off (`tools.include` / `tools.exclude`, which [BLOCKED] is
 * written as); the two asking levels are enforced by the HQ add-on (its `toolPermissions` status flag, 0.9.86), which
 * puts Hermes's own approval in front of the call. A tool with nothing stored runs without asking, as it always has.
 */
enum class McpToolPermission(val wire: String, val title: String, val shortTitle: String, val subtitle: String) {
    ALWAYS_ALLOW("always_allow", "Always allow", "Always", "Runs without asking"),
    AUTO_REVIEW("auto_review", "Auto-review", "Auto", "Asks before a call that changes something"),
    NEEDS_APPROVAL("needs_approval", "Needs approval", "Approve", "Asks you every time"),
    BLOCKED("blocked", "Blocked", "Blocked", "Hidden from this bot");

    val asks: Boolean get() = this == AUTO_REVIEW || this == NEEDS_APPROVAL

    companion object {
        fun parse(raw: String?): McpToolPermission? = entries.firstOrNull { it.wire == raw }
    }
}

/** The add-on's tool-level answer (`GET /api/plugins/hermes-hq-push/status`): whether it enforces levels, and whether that Hermes can ask. */
data class ToolLevelSupport(val enforced: Boolean, val asks: Boolean) {
    companion object {
        val NONE = ToolLevelSupport(enforced = false, asks = true)

        /** `toolPermissions` must be true; `toolPermissionsAsk` is false only when the add-on says so (Hermes before v0.21.6). */
        fun read(e: JsonElement?): ToolLevelSupport {
            val o = e.asObj() ?: return NONE
            return ToolLevelSupport(o.bool("toolPermissions") == true, o.bool("toolPermissionsAsk") != false)
        }
    }
}

/**
 * A connector page's tool levels while they are being changed (upstream `ConnectorPageController`'s draft): what was
 * saved, what the page now asks for, and the level each switched-off tool comes back as.
 */
data class ToolDraft(
    val tools: List<String> = emptyList(),
    val entry: JsonObject? = null,
    val saved: Map<String, McpToolPermission> = emptyMap(),
    val draft: Map<String, McpToolPermission> = emptyMap(),
    val lastEnabled: Map<String, McpToolPermission> = emptyMap(),
) {
    fun permission(tool: String): McpToolPermission = draft[tool] ?: saved[tool] ?: McpToolFilter.permission(entry, tool)
    val off: Set<String> get() = tools.filter { permission(it) == McpToolPermission.BLOCKED }.toSet()
    private val savedOff: Set<String> get() = tools.filter { (saved[it] ?: McpToolPermission.ALWAYS_ALLOW) == McpToolPermission.BLOCKED }.toSet()
    val dirty: Boolean get() = tools.any { permission(it) != (saved[it] ?: McpToolPermission.ALWAYS_ALLOW) }
    fun count(level: McpToolPermission): Int = tools.count { permission(it) == level }
    val changedCount: Int get() = tools.count { permission(it) != (saved[it] ?: McpToolPermission.ALWAYS_ALLOW) }

    /** The bar's line. With levels: "2 changes · 1 asks every time, 3 blocked". Without: "3 tools off, none back on". */
    fun summary(levels: Boolean): String {
        val blocked = off.size
        if (!levels) {
            val back = (savedOff - off).size
            return "$blocked ${if (blocked == 1) "tool" else "tools"} off, ${if (back == 0) "none" else back.toString()} back on"
        }
        val approval = count(McpToolPermission.NEEDS_APPROVAL)
        val auto = count(McpToolPermission.AUTO_REVIEW)
        val parts = buildList {
            if (approval > 0) add("$approval ${if (approval == 1) "asks" else "ask"} every time")
            if (auto > 0) add("$auto auto-review")
            if (blocked > 0) add("$blocked blocked")
            if (isEmpty()) add("all run without asking")
        }
        return "$changedCount ${if (changedCount == 1) "change" else "changes"} · " + parts.joinToString(", ")
    }

    private fun restored(tool: String): McpToolPermission =
        (lastEnabled[tool] ?: McpToolFilter.storedLevel(entry, tool)).let { if (it == McpToolPermission.BLOCKED) McpToolPermission.ALWAYS_ALLOW else it }

    private fun put(level: McpToolPermission, tool: String, last: MutableMap<String, McpToolPermission>, next: MutableMap<String, McpToolPermission>) {
        val current = next[tool] ?: saved[tool] ?: McpToolFilter.permission(entry, tool)
        if (level == McpToolPermission.BLOCKED) { if (current != McpToolPermission.BLOCKED) last[tool] = current } else last[tool] = level
        next[tool] = level
    }

    fun set(level: McpToolPermission, tool: String): ToolDraft {
        val last = lastEnabled.toMutableMap(); val next = draft.toMutableMap()
        put(level, tool, last, next)
        return copy(draft = next, lastEnabled = last)
    }

    fun setAll(level: McpToolPermission): ToolDraft {
        val last = lastEnabled.toMutableMap(); val next = draft.toMutableMap()
        tools.forEach { put(level, it, last, next) }
        return copy(draft = next, lastEnabled = last)
    }

    /** A tool's switch: on brings it back at the level it had before. */
    fun setOn(tool: String, on: Boolean): ToolDraft = set(if (on) restored(tool) else McpToolPermission.BLOCKED, tool)

    /** The All Tools switch: on brings back only the tools that are off, each at its own level. */
    fun setAllOn(on: Boolean): ToolDraft {
        var d = this
        tools.forEach { t -> if (!on) d = d.set(McpToolPermission.BLOCKED, t) else if (d.permission(t) == McpToolPermission.BLOCKED) d = d.set(d.restored(t), t) }
        return d
    }

    fun discard(): ToolDraft = copy(draft = saved, lastEnabled = emptyMap())
    fun policies(): Map<String, McpToolPermission> = tools.associateWith { permission(it) }

    /** After a save: what the page asked for is now what is stored. */
    fun committed(): ToolDraft = copy(saved = policies(), draft = policies(), lastEnabled = emptyMap())

    companion object {
        /** A fresh read of the entry and the tools; a draft with changes keeps them. */
        fun read(tools: List<String>, entry: JsonObject?, before: ToolDraft?): ToolDraft {
            val perms = McpToolFilter.permissions(entry, tools)
            return if (before != null && before.dirty && before.tools == tools) before.copy(entry = entry, saved = perms)
            else ToolDraft(tools, entry, perms, perms)
        }
    }
}

/**
 * A server's optional `tools.include` (whitelist) / `tools.exclude` (denylist) decide which discovered tools the agent
 * registers (upstream `McpToolFilter`, the web's lib/mcp-tool-filter.ts): `include` wins, no filter means all.
 */
object McpToolFilter {
    private fun tools(server: JsonObject?): JsonObject = server?.get("tools") as? JsonObject ?: JsonObject(emptyMap())
    private fun names(e: JsonElement?): List<String>? = (e as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }

    fun read(server: JsonObject?): Pair<List<String>?, List<String>?> = tools(server).let { names(it["include"]) to names(it["exclude"]) }

    /** An explicit `include` (even []) is a whitelist: the runtime registers nothing for `[]`. */
    fun isEnabled(server: JsonObject?, name: String): Boolean {
        val (include, exclude) = read(server)
        if (include != null) return name in include
        return exclude?.contains(name) != true
    }

    fun countEnabled(server: JsonObject?, names: List<String>): Int = names.count { isEnabled(server, it) }

    /** `setDisabledTools`: keeps the entry's mode and every stored name that was not discovered this time. */
    fun setDisabled(server: JsonObject, disabled: List<String>, discovered: List<String>): JsonObject {
        val (include, exclude) = read(server)
        val off = disabled.toSet()
        val seen = discovered.toSet()
        val t = tools(server).toMutableMap()
        fun kept(stored: List<String>?) = stored.orEmpty().filter { it !in seen }
        if (include != null) {
            t["include"] = JsonArray((discovered.filter { it !in off } + kept(include)).map(::JsonPrimitive))
        } else {
            val list = discovered.filter { it in off } + kept(exclude)
            if (list.isEmpty()) t.remove("exclude") else t["exclude"] = JsonArray(list.map(::JsonPrimitive))
        }
        val next = server.toMutableMap()
        if (t.isEmpty()) next.remove("tools") else next["tools"] = JsonObject(t)
        return JsonObject(next)
    }

    /** The stored `tools.permissions` map (tool name → level); values in any other shape are skipped. */
    fun readPermissions(server: JsonObject?): Map<String, McpToolPermission> {
        val map = tools(server)["permissions"] as? JsonObject ?: return emptyMap()
        return map.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.takeIf { it.isString }?.let { McpToolPermission.parse(it.content) }?.let { k to it } }.toMap()
    }

    /** The level stored for [name] whether or not it is on: what it comes back as when unblocked. Nothing stored runs without asking. */
    fun storedLevel(server: JsonObject?, name: String): McpToolPermission =
        (readPermissions(server)[name] ?: McpToolPermission.ALWAYS_ALLOW).let { if (it == McpToolPermission.BLOCKED) McpToolPermission.ALWAYS_ALLOW else it }

    /** The effective level: a tool that is off is [McpToolPermission.BLOCKED], whatever is stored for it. */
    fun permission(server: JsonObject?, name: String): McpToolPermission =
        if (!isEnabled(server, name)) McpToolPermission.BLOCKED else storedLevel(server, name)

    fun permissions(server: JsonObject?, discovered: List<String>): Map<String, McpToolPermission> = discovered.associateWith { permission(server, it) }

    /**
     * Writes the levels: blocked tools through `tools.include` / `tools.exclude` ([setDisabled]), the two asking levels
     * into `tools.permissions`. Kept as they are: entries for tools not in [discovered], and a blocked tool's own stored
     * level, so unblocking a tool that needed approval never leaves it running unasked.
     */
    fun setPermissions(server: JsonObject, permissions: Map<String, McpToolPermission>, discovered: List<String>): JsonObject {
        val blocked = discovered.filter { permissions[it] == McpToolPermission.BLOCKED }
        val updated = setDisabled(server, blocked, discovered)
        val t = tools(updated).toMutableMap()
        val levels = LinkedHashMap<String, JsonElement>()
        // Only well-formed asking levels are written back; a value some other hand left in the wrong shape goes.
        readPermissions(updated).forEach { (name, level) -> if (level.asks) levels[name] = JsonPrimitive(level.wire) }
        discovered.forEach { name ->
            when (val level = permissions[name]) {
                McpToolPermission.AUTO_REVIEW, McpToolPermission.NEEDS_APPROVAL -> levels[name] = JsonPrimitive(level.wire)
                McpToolPermission.ALWAYS_ALLOW -> levels.remove(name)
                McpToolPermission.BLOCKED, null -> Unit // keeps what was stored
            }
        }
        if (levels.isEmpty()) t.remove("permissions") else t["permissions"] = JsonObject(levels)
        val next = updated.toMutableMap()
        if (t.isEmpty()) next.remove("tools") else next["tools"] = JsonObject(t)
        return JsonObject(next)
    }

    /** A future Hermes that redacts `/api/config` must never have a redacted secret written back. */
    fun looksRedacted(e: JsonElement): Boolean = when (e) {
        is JsonPrimitive -> e.isString && (e.content.contains("•") || e.content.contains("***") || e.content == McpEntryMask.MASK)
        is JsonArray -> e.any(::looksRedacted)
        is JsonObject -> e.values.any(::looksRedacted)
        else -> false
    }
}

/** Readable connector names (upstream `ConnectorTitle`). */
object ConnectorTitle {
    private val known = mapOf(
        "github" to "GitHub", "gitlab" to "GitLab", "linkedin" to "LinkedIn", "youtube" to "YouTube", "hubspot" to "HubSpot",
        "clickup" to "ClickUp", "openai" to "OpenAI", "postgresql" to "PostgreSQL", "mongodb" to "MongoDB", "icloud" to "iCloud",
        "paypal" to "PayPal", "bigquery" to "BigQuery", "wordpress" to "WordPress", "airtable" to "Airtable", "composio" to "Composio",
    )

    fun title(name: String): String {
        known[name.lowercase()]?.let { return it }
        val words = name.split('_', '-', ' ').filter { it.isNotEmpty() }.map { w ->
            when (val lower = w.lowercase()) {
                "mcp" -> "MCP"; "api" -> "API"
                else -> known[lower] ?: (w.take(1).uppercase() + w.drop(1))
            }
        }
        return if (words.isEmpty()) name else words.joinToString(" ")
    }

    /** Safe, actionable guidance for a failed check: never the provider's URLs, headers or tokens. */
    fun failureDetail(error: String, hasCommand: Boolean, hasUrl: Boolean): String {
        val text = error.lowercase()
        return when {
            Regex("took too long to answer|didn.t answer in time|may be busy|too busy|gateway (?:is |was )?busy").containsMatchIn(text) ->
                "The gateway was too busy to check this connector. Try again."
            !hasCommand && !hasUrl -> "This connector has no server address or launch command. Correct its gateway configuration, then try again."
            Regex("no such file|enoent|cannot find module|module not found").containsMatchIn(text) ->
                "A required program or file is missing on the gateway. Install it or correct the launch path there, then try again."
            Regex("401|403|unauthori[sz]ed|token|oauth|api.?key|authentication").containsMatchIn(text) ->
                "The connector needs valid credentials on the gateway. Update its sign-in or API key there, then try again."
            Regex("timeout|timed out").containsMatchIn(text) ->
                "The gateway could not reach this connector in time. Check the server address and network, then try again."
            Regex("reset|refused|closed|connect").containsMatchIn(text) ->
                "The connector ended or refused the connection. Check that its server is running and its address is correct, then try again."
            else -> "The gateway could not start this connector. Check its launch command, server address and gateway logs, then try again."
        }
    }
}

/**
 * Connector › Advanced shows a server's entry read only with every credential replaced (upstream `McpEntryMask`, the
 * web's src/mcp-entry-mask.ts, condensed): header and env values, secret-looking keys, query parameters and URL user
 * parts, the value after a secret flag, Bearer credentials, known key shapes and random-looking runs.
 */
object McpEntryMask {
    const val MASK = "••••••"
    private val SECRET_KEY = Regex("(?:key|token|secret|passw(?:or)?d|authorization|cookie|credential|bearer)", RegexOption.IGNORE_CASE)
    private val SECRET_PARAM = Regex("^(?:auth|sig|signature|code|session(?:[-_]?id)?|hmac|hash|access|customer[-_]?id|user[-_]?id)$", RegexOption.IGNORE_CASE)
    private val SECRET_MAPS = setOf("headers", "env", "environment")
    private val SAFE_HEADER = Regex("^(?:content-type|accept(?:-[a-z]+)?)$", RegexOption.IGNORE_CASE)
    private val SECRET_VALUE = Regex("\\b(?:sk-[A-Za-z0-9_-]{8,}|gh[pousr]_[A-Za-z0-9_]{8,}|xox[abprs]-[A-Za-z0-9-]{8,}|eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+)\\b")
    private val SECRET_FLAG = Regex("^--?[\\w-]*(?:key|token|secret|passw(?:or)?d|auth|cookie|credential)[\\w-]*$", RegexOption.IGNORE_CASE)
    private val HEADER_FLAG = Regex("^(?:--header|-H)$")
    private val TOKEN_RUN = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|[A-Za-z0-9]{16,}", RegexOption.IGNORE_CASE)
    private val URL_IN_TEXT = Regex("\\b[a-z][a-z0-9+.-]*://[^\\s\"'<>]+", RegexOption.IGNORE_CASE)
    private val URL_PARTS = Regex("^([a-z][a-z0-9+.-]*://)([^/?#]*)([^?#]*)(\\?[^#]*)?(#.*)?$", RegexOption.IGNORE_CASE)
    private val NAMED = Regex("\\b([\\w-]*(?:api[-_]?key|token|secret|passw(?:or)?d|authorization|cookie|credential)[\"']?\\s*[:=]\\s*)(?:(?:Bearer|Basic|Token)\\s+)?(\"[^\"]*\"|'[^']*'|[^\\s,;\"']+)", RegexOption.IGNORE_CASE)
    private val BEARER = Regex("\\b(Bearer|Basic)\\s+(?!••)[^\\s,;\"']+", RegexOption.IGNORE_CASE)
    private val HEADER_LINE = Regex("^\\s*([A-Za-z0-9_-]+)\\s*:\\s*(\\S.*)$")
    private val ASSIGNED = Regex("^([^=\\s]*(?:key|token|secret|passw(?:or)?d|auth|cookie|credential)[^=\\s]*=)(.+)$", RegexOption.IGNORE_CASE)
    private val AUTH_METHOD = Regex("^(?:none|oauth|bearer|basic|header)$", RegexOption.IGNORE_CASE)

    private fun runs(value: String): String = TOKEN_RUN.replace(value) { m ->
        val run = m.value
        if (run.contains('-') || (run.any(Char::isDigit) && run.any(Char::isLetter))) MASK else run
    }

    private fun url(value: String): String {
        val m = URL_PARTS.matchEntire(value) ?: return runs(value)
        val (scheme, authority, path) = Triple(m.groupValues[1], m.groupValues[2], m.groupValues[3])
        val query = m.groupValues[4]; val hash = m.groupValues[5]
        val at = authority.lastIndexOf('@')
        val host = if (at >= 0) authority.substring(0, at).split(':').joinToString(":") { if (it.isEmpty()) it else MASK } + authority.substring(at) else authority
        val route = path.split('/').joinToString("/") { runs(it) }
        val search = if (query.isEmpty()) "" else "?" + query.drop(1).split('&').joinToString("&") { pair ->
            val eq = pair.indexOf('=')
            if (eq < 0) return@joinToString pair
            val name = runCatching { java.net.URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrDefault(pair.substring(0, eq))
            val param = pair.substring(eq + 1)
            val secret = param.isNotEmpty() && (SECRET_KEY.containsMatchIn(name) || SECRET_PARAM.matches(name) || runs(param) != param)
            if (secret) pair.substring(0, eq) + "=" + MASK else pair
        }
        return scheme + host + route + search + hash
    }

    /** Free text (an argument, a log line): named secrets, Bearer credentials, key shapes, URL credentials, random runs. */
    fun text(value: String): String {
        val urls = ArrayList<String>()
        val shielded = URL_IN_TEXT.replace(value) { m -> urls += url(m.value); "\u0000${urls.size - 1}\u0000" }
        var out = NAMED.replace(shielded) { it.groupValues[1] + MASK }
        out = BEARER.replace(out) { it.groupValues[1] + " " + MASK }
        out = SECRET_VALUE.replace(out, MASK)
        out = runs(out)
        return Regex("\u0000(\\d+)\u0000").replace(out) { urls[it.groupValues[1].toInt()] }
    }

    private fun header(value: String, always: Boolean): String? {
        val m = HEADER_LINE.matchEntire(value) ?: return null
        val name = m.groupValues[1]
        if (!always && !SECRET_KEY.containsMatchIn(name)) return null
        return if (SAFE_HEADER.matches(name)) value else "$name: $MASK"
    }

    private fun arg(value: String, previous: String?): String {
        if (previous != null && SECRET_FLAG.matches(previous)) return if (value.isEmpty()) value else MASK
        if (previous != null && HEADER_FLAG.matches(previous)) return header(value, always = true) ?: MASK
        ASSIGNED.matchEntire(value)?.let { return it.groupValues[1] + MASK }
        if (value.startsWith("--header=")) return "--header=" + (header(value.removePrefix("--header="), always = true) ?: MASK)
        header(value, always = false)?.let { return it }
        return if (Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE).containsMatchIn(value)) url(value) else text(value)
    }

    /** The entry with every credential replaced, keys kept. */
    fun entry(e: JsonElement, key: String? = null, inSecretMap: Boolean = false): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { (k, v) ->
            if (k.lowercase() in SECRET_MAPS && v is JsonObject) {
                JsonObject(v.mapValues { (hk, hv) -> if (hv is JsonPrimitive && hv.isString && SAFE_HEADER.matches(hk)) hv else if (hv is JsonNull) hv else JsonPrimitive(MASK) })
            } else entry(v, k, inSecretMap)
        })
        is JsonArray -> if (key == "args") {
            JsonArray(e.mapIndexed { i, v ->
                val prev = (e.getOrNull(i - 1) as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (v is JsonPrimitive && v.isString) JsonPrimitive(arg(v.content, prev)) else entry(v)
            })
        } else JsonArray(e.map { entry(it, key) })
        is JsonPrimitive -> when {
            !e.isString -> e
            key != null && key == "auth" && AUTH_METHOD.matches(e.content) -> e
            key != null && SECRET_KEY.containsMatchIn(key) && e.content.isNotEmpty() -> JsonPrimitive(MASK)
            key == "url" || Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE).containsMatchIn(e.content) -> JsonPrimitive(url(e.content))
            else -> JsonPrimitive(text(e.content))
        }
        else -> e
    }

    /** The masked entry as indented lines for the Advanced page. */
    fun pretty(e: JsonElement): String = PrettyJson.encodeToString(JsonElement.serializer(), entry(e))

    private val PrettyJson = kotlinx.serialization.json.Json { prettyPrint = true }
}

/** "Add a Connector" (upstream `ConnectorDraft`): a bearer token travels as `bearer_token`, never inside `config`. */
data class ConnectorDraft(
    val name: String = "",
    val web: Boolean = true,
    val url: String = "",
    val auth: Auth = Auth.NONE,
    val token: String = "",
    val headers: List<Pair<String, String>> = emptyList(),
    val command: String = "",
    val args: List<String> = emptyList(),
    val env: List<Pair<String, String>> = emptyList(),
    val cwd: String = "",
) {
    enum class Auth(val title: String) { NONE("None"), OAUTH("OAuth"), BEARER("Bearer Token") }

    val trimmedName: String get() = name.trim()
    val nameValid: Boolean get() = NAME_RULE.matches(trimmedName)
    fun nameTaken(existing: List<String>): Boolean = existing.any { it.equals(trimmedName, ignoreCase = true) }

    val urlValid: Boolean get() = runCatching {
        val u = java.net.URI(url.trim())
        (u.scheme?.lowercase() == "http" || u.scheme?.lowercase() == "https") && !u.host.isNullOrEmpty()
    }.getOrDefault(false)

    private fun pairsComplete(p: List<Pair<String, String>>) = p.all { (k, v) -> k.isNotBlank() || v.isEmpty() }

    fun isComplete(existing: List<String>): Boolean {
        if (!nameValid || nameTaken(existing)) return false
        return if (web) urlValid && pairsComplete(headers) && (auth != Auth.BEARER || token.isNotBlank())
        else command.isNotBlank() && pairsComplete(env)
    }

    /** The mcp.json entry (`url` or `command`, `args`, `env`, `headers`, `auth`, `cwd`). The bearer token is not in it. */
    val config: JsonObject get() = buildJsonObject {
        if (web) {
            put("url", url.trim())
            if (auth == Auth.OAUTH) put("auth", "oauth")
            val h = headers.filter { it.first.isNotBlank() }
            if (h.isNotEmpty()) put("headers", JsonObject(h.associate { it.first.trim() to JsonPrimitive(it.second) }))
        } else {
            put("command", command.trim())
            val a = args.filter { it.isNotEmpty() }
            if (a.isNotEmpty()) put("args", JsonArray(a.map(::JsonPrimitive)))
            val e = env.filter { it.first.isNotBlank() }
            if (e.isNotEmpty()) put("env", JsonObject(e.associate { it.first.trim() to JsonPrimitive(it.second) }))
            if (cwd.isNotBlank()) put("cwd", cwd.trim())
        }
    }

    val bearer: String? get() = if (web && auth == Auth.BEARER) token.trim() else null

    companion object {
        val NAME_RULE = Regex("^[A-Za-z0-9._-]{1,64}$")

        /** The gateway's own refusals in the app's words; null = "That name is already used." under the name. */
        fun reason(e: Throwable): String? {
            val rpc = e as? net.sitekings.hermeshq.net.RpcException ?: return net.sitekings.hermeshq.settings.SettingsApi.errorText(e)
            val message = rpc.message.lowercase()
            return when {
                rpc.code == 4090 -> if (message.contains("already exists")) null else "A plugin already provides a connector with this name."
                rpc.code == 4063 -> "Enter a web address or a command."
                rpc.code == 4001 && message.contains("suspicious") -> "Your gateway refused this command because it looks unsafe. Check the command and its arguments."
                else -> McpEntryMask.text(rpc.message)
            }
        }
    }
}

// ---- Plugins -----------------------------------------------------------------------------------------------------

data class PluginServerState(val name: String, val state: String, val sentence: String) {
    val words: String? get() = when {
        state == "connected" -> null
        sentence.isNotEmpty() -> sentence
        else -> when (state) {
            "app_not_running" -> "App not running"; "hermes_not_connected" -> "Connection missing"
            "endpoint_unavailable" -> "Not reachable"; "no_interactive_session" -> "No session"
            "version_too_old" -> "Version too old"; "missing_app" -> "App missing"
            "unsupported_gpu" -> "This computer’s graphics can’t run it"; else -> "Status unknown"
        }
    }
}

data class PluginField(
    val key: String, val type: String, val label: String, val description: String, val required: Boolean,
    val value: JsonElement?, val fallback: JsonElement?, val choices: List<String>, val env: String?, val hasValue: Boolean,
) {
    val isSecret: Boolean get() = type == "secret"

    /** What the row shows: a secret only says whether it is set. */
    val shown: String get() = when {
        isSecret -> if (hasValue) "Set" else "Not Set"
        else -> (value ?: fallback)?.let { v -> (v as? JsonPrimitive)?.content ?: v.toString() } ?: ""
    }
}

/** One plugin of `plugins.manage {action: list}`. */
data class PluginInfo(
    val name: String, val key: String?, val version: String, val description: String, val source: String, val enabled: Boolean,
    val hasDesktopHalf: Boolean, val servers: List<PluginServerState>, val updateAvailable: Boolean, val catalogVersion: String?,
    val catalogSha: String?, val schema: List<PluginField>, val catalogName: String?, val updateTarget: String?,
) {
    val canUninstall: Boolean get() = source == "user" || source == "git" || source == "catalog"
    val title: String get() = name.split('-', '_').filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
    val sourceWords: String? get() = when (source) {
        "bundled" -> "Comes with Hermes"; "catalog" -> "From the Hermes catalog"; "git" -> "Installed from Git"; "user" -> "Installed by hand"; else -> null
    }

    /** The version an update brings: the catalog's version, else a short commit. */
    val newVersion: String? get() {
        catalogVersion?.let { return it }
        val target = catalogSha ?: updateTarget ?: return null
        return if (target.length >= 12 && target.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) target.take(7) else target
    }

    companion object {
        fun read(o: JsonObject): PluginInfo? {
            val name = o.t("name") ?: return null
            val schema = o.rows("settings_schema").mapNotNull { f ->
                val key = f.t("key") ?: return@mapNotNull null
                PluginField(
                    key, f.t("type") ?: "string", f.t("label") ?: key, f.words("description"), f.bool("required") ?: false,
                    f["value"]?.takeIf { it !is JsonNull }, f["default"]?.takeIf { it !is JsonNull }, f.strings("choices"), f.t("env"),
                    f.bool("has_value") ?: false,
                )
            }
            return PluginInfo(
                name, o.t("key"), o.words("version"), o.words("description"), o.t("source") ?: "", o.t("status") == "enabled",
                o.bool("has_desktop_half") ?: false,
                o.rows("servers").mapNotNull { s -> s.t("name")?.let { PluginServerState(it, s.t("state") ?: "unknown", s.words("sentence")) } },
                o.bool("update_available") ?: false, o.t("catalog_version"), o.t("catalog_sha"), schema, o.t("catalog_name"), o.t("update_target"),
            )
        }

        fun list(e: JsonElement?): List<PluginInfo>? = (e.asObj()?.get("plugins") as? JsonArray)?.mapNotNull { it.asObj()?.let(::read) }
    }
}

/** One `plugins.manage` call: which params each action takes is fixed here (unknown params are refused with 4000). */
sealed class PluginAction {
    data class Toggle(val key: String, val enable: Boolean) : PluginAction()
    data class Update(val name: String, val force: Boolean = false) : PluginAction()
    data class Remove(val name: String) : PluginAction()
    data class Inspect(val identifier: String, val ref: String? = null) : PluginAction()
    data class Install(val identifier: String, val force: Boolean, val enable: Boolean, val ref: String?, val inspectedSha: String? = null, val consent: Pair<String, String>? = null) : PluginAction()
    data class Settings(val key: String, val values: Map<String, JsonElement>) : PluginAction()

    fun params(profile: String): JsonObject = buildJsonObject {
        put("profile", profile)
        when (val a = this@PluginAction) {
            is Toggle -> { put("action", "toggle"); put("key", a.key); put("enable", a.enable) }
            is Update -> { put("action", "update"); put("name", a.name); if (a.force) put("force", true) }
            is Remove -> { put("action", "remove"); put("name", a.name) }
            is Inspect -> { put("action", "inspect"); put("identifier", a.identifier); a.ref?.takeIf { it.isNotEmpty() }?.let { put("ref", it) } }
            is Install -> {
                put("action", "install"); put("identifier", a.identifier); put("force", a.force); put("enable", a.enable)
                a.ref?.takeIf { it.isNotEmpty() }?.let { put("ref", it) }
                a.inspectedSha?.takeIf { it.isNotEmpty() }?.let { put("inspected_sha", it) }
                a.consent?.takeIf { it.first.isNotEmpty() && it.second.isNotEmpty() }?.let { (sha, hash) ->
                    put("capability_consent", buildJsonObject { put("sha", sha); put("hash", hash) })
                }
            }
            is Settings -> { put("action", "settings"); put("key", a.key); put("values", JsonObject(a.values)) }
        }
    }

    val timeoutMs: Long get() = when (this) { is Update -> 180_000; is Install -> 120_000; else -> 60_000 }
}

data class PluginResult(
    val ok: Boolean, val name: String?, val restartRequired: Boolean, val gatewayReloaded: Boolean, val missingEnv: List<String>,
    val warnings: List<String>, val scanBlocked: Boolean, val unchanged: Boolean, val scanVerdict: String?, val scanFindings: List<String>,
    val sha: String?, val capabilities: List<String>, val capabilityHash: String?, val error: String?,
) {
    val needsRestart: Boolean get() = restartRequired && !gatewayReloaded
    val consent: Pair<String, String>? get() = if (!sha.isNullOrEmpty() && !capabilityHash.isNullOrEmpty()) sha to capabilityHash else null

    companion object {
        fun read(e: JsonElement?): PluginResult {
            val o = e.asObj() ?: JsonObject(emptyMap())
            val caps = o["capabilities"] as? JsonObject
            val descriptions = (caps?.get("descriptions") as? JsonObject) ?: JsonObject(emptyMap())
            return PluginResult(
                o.bool("ok") ?: false, o.t("plugin_name") ?: o.t("name"), o.bool("restart_required") ?: false, o.bool("gateway_reloaded") ?: false,
                o.strings("missing_env"), o.strings("warnings"), o.bool("scan_blocked") ?: false, o.bool("unchanged") ?: false,
                o.t("scan_verdict"),
                o.rows("scan_findings").mapNotNull { f -> (f.t("description") ?: f.t("category"))?.let { w -> f.t("file")?.let { "$w ($it)" } ?: w } },
                o.t("sha"),
                caps?.strings("declared")?.map { c -> descriptions.t(c)?.let { "$c: $it" } ?: c } ?: emptyList(),
                caps?.t("hash"), o.t("error"),
            )
        }
    }
}

/** Install from Git: what the repository field takes (`owner/repo`, `owner/repo/folder`, https or git@ addresses). */
object PluginSource {
    private val SHORT = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_./-]+)?$")
    private val SHA = Regex("^[0-9a-fA-F]{40}$")

    fun valid(repo: String): Boolean {
        val r = repo.trim()
        return SHORT.matches(r) || r.startsWith("https://") || r.startsWith("http://") || r.startsWith("git@") || r.startsWith("ssh://") || r.startsWith("file://")
    }

    fun insecure(repo: String): Boolean = repo.trim().let { it.startsWith("http://") || it.startsWith("file://") }
    fun validRef(ref: String): Boolean = ref.isBlank() || SHA.matches(ref.trim())
}

// ---- Configuration issues ----------------------------------------------------------------------------------------

/** One startup `config.yaml` validation issue (`GET /api/config/issues`, Hermes v1.0.0). */
data class ConfigIssue(val severity: String, val message: String, val hint: String?) {
    val isError: Boolean get() = severity.lowercase() == "error"

    companion object {
        fun list(e: JsonElement?): List<ConfigIssue> = e.asObj()?.rows("issues")?.mapNotNull { r ->
            r.t("message")?.let { ConfigIssue(r.t("severity") ?: "warning", it, r.t("hint")) }
        } ?: emptyList()
    }
}
