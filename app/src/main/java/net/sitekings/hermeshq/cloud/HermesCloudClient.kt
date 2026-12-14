package net.sitekings.hermeshq.cloud

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.HttpBase
import net.sitekings.hermeshq.net.await
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.concurrent.TimeUnit

// Hermes Cloud's agents through Nous Portal's MCP server (POST https://portal.nousresearch.com/mcp, the streamable HTTP
// transport; iOS HermesKit/Cloud/HermesCloudClient.swift): `agents` reads (list, get, status, cost estimate), `agent`
// acts (create, start, stop, …). Tool arguments are read from the server's own schema (`tools/list`), so a renamed field
// or a new size shows up without an app update. Every call runs as the phone's Portal login and can only touch agents
// the person already controls on the Portal's /agents page.

/** One hosted agent. [dashboardUrl] is null until it's provisioned; it's the gateway address HQ signs in to. */
data class CloudAgent(
    val id: String,
    val name: String,
    val status: String,
    val dashboardUrl: String?,
    /** "active" | "degraded" | "down" | "unknown" (Portal's dashboardGatewayState). */
    val gatewayState: String,
    val size: String = "",
    val memoryMb: Int? = null,
    val cpus: Int? = null,
    val region: String = "",
    /** Suspended while idle (Team Gateway agents); the next request wakes it, so it isn't started first. */
    val isSleeping: Boolean = false,
    val diskGb: Int? = null,
    /** The Hermes it runs ("v0.22.5"), when the row says. */
    val version: String = "",
    val health: String = "",
    val lastError: String = "",
    /** Disk sizes Nous offers this agent, when the row lists them (grow_disk takes one larger than [diskGb]). */
    val diskChoices: List<Int> = emptyList(),
    /** Names of the environment variables set on it, when the row lists them (never their values). */
    val envNames: List<String> = emptyList(),
    /** Team Gateway (Portal's "relay" feature) on or off, when the row says. */
    val relay: Boolean? = null,
    /** Whether Nous has a newer Hermes image for it, when the row says. */
    val updateAvailable: Boolean? = null,
    /** Whether Nous allows a new size or a bigger disk right now (`changeSizeAvailable`, `diskExpansionAvailable`). */
    val canResize: Boolean? = null,
    val canGrowDisk: Boolean? = null,
) {
    private val s get() = status.lowercase()
    val isRunning: Boolean get() = s in setOf("running", "started", "active", "ready", "healthy")
    val isStopped: Boolean get() = s in setOf("stopped", "suspended", "paused", "sleeping")
    val isFailed: Boolean get() = s in setOf("failed", "error", "errored", "destroyed", "deleted")
    /** On its way somewhere (starting, stopping, provisioning…): not settled as running, stopped or failed. */
    val isChanging: Boolean get() = !isRunning && !isStopped && !isFailed
    /** Ready for a sign-in: an address and a gateway that answers, or one asleep that the sign-in wakes. */
    val isReady: Boolean get() {
        val g = gatewayState.lowercase()
        return dashboardUrl != null && (isSleeping || g == "active" || (g == "unknown" && isRunning))
    }
    /** The host of its address, lowercased. */
    val host: String? get() = dashboardUrl?.let { runCatching { URI(it).host?.lowercase() }.getOrNull() }

    companion object {
        /** Reads an agent row in any of the shapes Portal uses (camelCase on the web, snake_case in MCP text). */
        fun read(value: JsonElement?): CloudAgent? {
            if (value !is JsonObject) return null
            val id = value["id"].trimmed ?: value["agentId"].trimmed ?: value["agent_id"].trimmed ?: value["slug"].trimmed ?: return null
            val raw = value["dashboardUrl"].trimmed ?: value["dashboard_url"].trimmed ?: value["url"].trimmed
                ?: value["gatewayUrl"].trimmed ?: value["gateway_url"].trimmed
            // Only an https address with a host is kept: it's where HQ signs in.
            val url = raw?.takeIf { r -> runCatching { URI(r) }.getOrNull()?.let { it.scheme == "https" && !it.host.isNullOrEmpty() } == true }
            val status = value["status"].trimmed ?: value["state"].trimmed ?: "unknown"
            val state = value["dashboardGatewayState"].trimmed ?: value["dashboard_gateway_state"].trimmed ?: value["gatewayState"].trimmed
                ?: value["health"].trimmed?.let(::gatewayWord) ?: "unknown"
            // Portal's MCP rows carry `size` as an object ({key, cpus, memoryMb, diskGb}); plain text is the web's shape.
            val sizeObject = value["size"] as? JsonObject
            val size = sizeObject["key"].trimmed ?: sizeObject["name"].trimmed ?: value["size"].trimmed ?: value["tier"].trimmed ?: value["plan"].trimmed ?: ""
            val sleeping = (value["isSleeping"] ?: value["is_sleeping"] ?: value["sleeping"]).bool ?: false
            return CloudAgent(
                id = id, name = value["name"].trimmed ?: id, status = status, dashboardUrl = url, gatewayState = state, size = size,
                memoryMb = (sizeObject?.let { first(it, "memoryMb", "memory_mb") } ?: first(value, "memoryMb", "memory_mb")).int,
                cpus = (sizeObject?.let { first(it, "cpus", "cpu", "vcpus") } ?: first(value, "cpus", "vcpus")).int,
                region = value["region"].trimmed ?: "", isSleeping = sleeping,
                diskGb = first(value, "diskGb", "disk_gb", "diskSizeGb", "disk_size_gb", "volumeGb", "volume_gb", "volumeSizeGb").int
                    ?: sizeObject?.let { first(it, "diskGb", "disk_gb") }.int,
                version = first(value, "hermesVersion", "hermes_version", "imageVersion", "image_version", "version", "imageTag", "image_tag").trimmed ?: "",
                health = value["health"].trimmed ?: "",
                lastError = first(value, "lastError", "last_error").trimmed ?: "",
                diskChoices = (first(value, "diskOptions", "disk_options", "diskSizes", "disk_sizes", "offeredDiskGb", "offered_disk_gb") as? JsonArray)
                    ?.mapNotNull { it.int ?: it["gb"].int ?: it["sizeGb"].int ?: it["size_gb"].int }.orEmpty(),
                envNames = (first(value, "envKeys", "env_keys", "envNames", "env_names", "envVarNames", "env_var_names") as? JsonArray)?.mapNotNull { it.string }
                    ?: (value["env"] as? JsonObject)?.keys?.sorted().orEmpty(),
                relay = first(value, "relay", "relayEnabled", "relay_enabled", "teamGateway", "team_gateway", "teamGatewayEnabled").bool
                    ?: value["features"]["relay"].bool ?: (value["features"] as? JsonArray)?.let { list -> list.any { it.string == "relay" } },
                updateAvailable = first(value, "updateAvailable", "update_available", "imageOutdated", "image_outdated", "outdated").bool,
                canResize = first(value, "changeSizeAvailable", "change_size_available", "canResize", "can_resize").bool,
                canGrowDisk = first(value, "diskExpansionAvailable", "disk_expansion_available", "canGrowDisk", "can_grow_disk").bool,
            )
        }

        /** Portal's health word as the gateway state the rest of the app reads. */
        fun gatewayWord(health: String): String = when (health.lowercase()) {
            "healthy", "ok", "active", "up", "ready" -> "active"
            "degraded", "warning", "slow" -> "degraded"
            "unhealthy", "down", "error", "failed", "unreachable" -> "down"
            else -> "unknown"
        }

        private fun first(value: JsonObject, vararg keys: String): JsonElement? = keys.firstNotNullOfOrNull { k -> value[k]?.takeIf { it !is JsonNull } }

        /** Every agent row in a tool answer: a bare list, `{agents: […]}`, `{agent: {…}}`, `{data: …}` or one row. */
        fun readAll(value: JsonElement?): List<CloudAgent> {
            (value as? JsonArray)?.let { rows -> return rows.mapNotNull(::read) }
            for (key in listOf("agents", "items", "data", "results", "instances")) (value[key] as? JsonArray)?.let { rows -> return rows.mapNotNull(::read) }
            for (key in listOf("agent", "instance", "data", "result")) read(value[key])?.let { return listOf(it) }
            return listOfNotNull(read(value))
        }
    }
}

/** One field the server's schema takes for an action (create's size, region …), for the form. */
data class CloudField(
    val name: String,
    val title: String,
    val detail: String,
    val choices: List<String>,
    /** Words for a choice when its key alone doesn't read well ("iad" → "Virginia, US"; "pro" → "Pro · 4 GB"). */
    val choiceTitles: Map<String, String> = emptyMap(),
    val defaultValue: String?,
    val required: Boolean,
    val kind: Kind,
) {
    enum class Kind { TEXT, CHOICE, NUMBER, TOGGLE }

    fun titleOf(choice: String): String = choiceTitles[choice] ?: CloudToolSchema.title(choice)
}

/** What a tool's `inputSchema` says about one action (e.g. `agent` + action "create"). */
data class CloudToolSchema(
    /** The property naming the action ("action", "operation" …); null when the tool takes none. */
    val actionKey: String?,
    val actions: List<String>,
    val properties: Map<String, JsonElement>,
    val required: Set<String>,
    /** Per-action branches (`oneOf`/`anyOf` with a const action) when the schema has them. */
    val branches: Map<String, Pair<Map<String, JsonElement>, Set<String>>> = emptyMap(),
) {
    /** The fields [action] takes, minus the action key and anything naming an existing agent. */
    fun fields(action: String, skip: Set<String> = UNASKED): List<CloudField> {
        val (props, req) = branches[action] ?: (properties to required)
        val names = props.keys.sortedWith { a, b ->
            val ra = ORDER.indexOf(a).let { if (it < 0) ORDER.size else it }
            val rb = ORDER.indexOf(b).let { if (it < 0) ORDER.size else it }
            if (ra != rb) ra.compareTo(rb) else a.compareTo(b)
        }
        return names.mapNotNull { name ->
            val prop = props[name]
            if (name == actionKey || name in skip || prop == null) return@mapNotNull null
            val detail = prop["description"].string ?: ""
            if (action !in branches.keys && !applies(detail, action, actions)) return@mapNotNull null
            var choices = ((prop["enum"] ?: prop["items"]["enum"]) as? JsonArray ?: JsonArray(emptyList())).mapNotNull { e ->
                e.string ?: e.number?.takeIf { it == Math.floor(it) && kotlin.math.abs(it) < 1e15 }?.toLong()?.toString()
            }
            var titles = mapOf<String, String>()
            var fallback = prop["default"]?.let { d -> d.string ?: d.number?.takeIf { it == Math.floor(it) }?.toLong()?.toString() ?: d.bool?.let { if (it) "true" else "false" } }
            val type = prop["type"].string ?: ((prop["type"] as? JsonArray)?.mapNotNull { it.string }?.firstOrNull { it != "null" } ?: "string")
            if (choices.isEmpty() && type == "string") describedChoices(detail)?.let { described ->
                // "e.g. 'standard' (default, 2 GB) or 'pro' (4 GB)": a free string the description lists the values of.
                choices = described.map { it.key }
                titles = described.associate { it.key to it.title }
                fallback = fallback ?: described.firstOrNull { it.isDefault }?.key
                if (name == "size") {
                    // Its sizes are examples ("e.g."): Portal also sells Max (8 GB), which the description leaves out.
                    val known = CloudPrices.sizes.entries.sortedBy { it.value.perDay }.map { it.key }
                    choices = choices + known.filter { k -> choices.none { it.lowercase() == k } }
                }
            }
            if (name == "region") titles = REGION_NAMES.filterKeys { it in choices } + titles
            if (fallback == null) statedDefault(detail)?.takeIf { it in choices }?.let { fallback = it }
            val kind = when {
                choices.isNotEmpty() -> CloudField.Kind.CHOICE
                type == "boolean" -> CloudField.Kind.TOGGLE
                type == "integer" || type == "number" -> CloudField.Kind.NUMBER
                else -> CloudField.Kind.TEXT
            }
            // Objects and arrays without choices (env maps, image refs) aren't for a phone form.
            if (kind == CloudField.Kind.TEXT && (type == "object" || type == "array")) return@mapNotNull null
            CloudField(name, prop["title"].trimmed ?: title(name), detail, choices, titles, fallback, name in req, kind)
        }
    }

    /** The property that names an existing agent for [action] ("id", "agent_id", "agentId", "name"). */
    fun idKey(action: String): String {
        val props = branches[action]?.first ?: properties
        return listOf("id", "agent_id", "agentId", "agent", "name").firstOrNull { props.containsKey(it) } ?: "id"
    }

    data class Described(val key: String, val title: String, val isDefault: Boolean)

    companion object {
        /** Left out of create's form: compute_provider (production refuses all but one), model (set in HQ once connected). */
        val UNASKED = setOf("id", "agent_id", "agentId", "name", "compute_provider", "computeProvider", "model")
        /** Form order: what changes the bill first. */
        private val ORDER = listOf("size", "region")
        private val KEYS = listOf("action", "operation", "op", "command")

        /** Fly's region codes in the Portal's create schema. */
        val REGION_NAMES = mapOf(
            "iad" to "Virginia, US", "sjc" to "California, US", "ord" to "Chicago, US", "dfw" to "Dallas, US", "lhr" to "London",
            "ams" to "Amsterdam", "fra" to "Frankfurt", "cdg" to "Paris", "nrt" to "Tokyo", "sin" to "Singapore", "syd" to "Sydney",
            "gru" to "São Paulo", "yyz" to "Toronto",
        )

        fun read(schema: JsonElement?): CloudToolSchema {
            val properties: Map<String, JsonElement> = (schema["properties"] as? JsonObject) ?: emptyMap()
            val required = (schema["required"] as? JsonArray)?.mapNotNull { it.string }?.toSet() ?: emptySet()
            var actionKey = KEYS.firstOrNull { properties.containsKey(it) }
            val actions = actionKey?.let { k -> (properties[k]["enum"] as? JsonArray)?.mapNotNull { it.string } }.orEmpty().toMutableList()
            val branches = LinkedHashMap<String, Pair<Map<String, JsonElement>, Set<String>>>()
            // Discriminated unions: each branch pins the action with const/enum and lists its own fields.
            val alternatives = ((schema["oneOf"] as? JsonArray).orEmpty()) + ((schema["anyOf"] as? JsonArray).orEmpty())
            for (branch in alternatives) {
                val props: Map<String, JsonElement> = (branch["properties"] as? JsonObject) ?: emptyMap()
                val key = actionKey ?: KEYS.firstOrNull { props.containsKey(it) } ?: continue
                val name = props[key]["const"].string ?: props[key]["enum"][0].string ?: continue
                actionKey = key
                if (name !in actions) actions += name
                branches[name] = (properties + props) to (required + ((branch["required"] as? JsonArray)?.mapNotNull { it.string }.orEmpty()))
            }
            return CloudToolSchema(actionKey, actions, properties, required, branches)
        }

        /** Values a description lists as `'key' (note)`, two or more of them; a note saying "default" marks the default. */
        fun describedChoices(description: String): List<Described>? {
            val out = ArrayList<Described>()
            for (m in Regex("'([A-Za-z0-9_-]+)'\\s*\\(([^)]*)\\)").findAll(description)) {
                val key = m.groupValues[1]
                val note = m.groupValues[2]
                if (out.any { it.key == key }) continue
                val isDefault = Regex("\\bdefault\\b", RegexOption.IGNORE_CASE).containsMatchIn(note)
                val rest = note.split(",").map { it.trim() }.filter { it.lowercase() != "default" && it.isNotEmpty() }.joinToString(", ")
                out += Described(key, if (rest.isEmpty()) title(key) else "${title(key)} · $rest", isDefault)
            }
            return out.takeIf { it.size >= 2 }
        }

        /** "Defaults to iad." → "iad". */
        fun statedDefault(description: String): String? = Regex("[Dd]efaults? (?:to|is) '?([A-Za-z0-9_-]+)'?").find(description)?.groupValues?.get(1)

        /** Whether a shared field's description lets it apply to [action]: no actions named = applies to all. */
        fun applies(description: String, action: String, actions: List<String>): Boolean {
            val lower = description.lowercase()
            val named = actions.filter { Regex("\\b${Regex.escape(it.lowercase())}\\b").containsMatchIn(lower) }
            return named.isEmpty() || named.any { it.lowercase() == action.lowercase() }
        }

        /** "server_size" → "Server Size", "cpuKind" → "Cpu Kind". */
        fun title(name: String): String {
            val words = ArrayList<String>()
            val current = StringBuilder()
            for (ch in name) {
                if (ch == '_' || ch == '-' || ch == ' ') { if (current.isNotEmpty()) words += current.toString(); current.clear(); continue }
                if (ch.isUpperCase() && current.isNotEmpty() && !current.last().isUpperCase()) { words += current.toString(); current.clear() }
                current.append(ch)
            }
            if (current.isNotEmpty()) words += current.toString()
            return words.joinToString(" ") { it.take(1).uppercase() + it.drop(1) }
        }
    }
}

class CloudToolError(message: String) : Exception(message)

/** What `agent` does to an agent that exists (create has its own call). Values are Portal's action names. */
enum class CloudAction(val wire: String) {
    START("start"), STOP("stop"), RESTART("restart"), DESTROY("destroy"), RENAME("rename"), RESIZE("resize"),
    UPDATE_IMAGE("update_image"), UPDATE_ENV("update_env"), GROW_DISK("grow_disk"), SET_FEATURE("set_feature");

    /** How long the answer may take: these hold it while Nous stops and starts the machine. */
    val timeoutS: Long get() = when (this) {
        RENAME -> 60
        START, STOP, DESTROY, SET_FEATURE -> 150
        RESTART, RESIZE, UPDATE_IMAGE, UPDATE_ENV, GROW_DISK -> 300
    }

    /** The agent restarts to apply it (a running one goes down and comes back). */
    val restarts: Boolean get() = this in setOf(RESTART, RESIZE, UPDATE_IMAGE, UPDATE_ENV)
}

/** `team_gateway` status: Portal's connector that puts an agent on Discord, Telegram, Slack and WhatsApp. */
data class CloudTeamGateway(val enabled: Boolean, val platforms: List<String> = emptyList()) {
    companion object {
        fun read(value: JsonElement?): CloudTeamGateway? {
            val roots = listOf(value["teamGateway"], value["team_gateway"], value["status"], value["data"], value).filterIsInstance<JsonObject>()
            for (root in roots) {
                val enabled = listOf("enabled", "isEnabled", "is_enabled", "relay", "relayEnabled", "relay_enabled", "on")
                    .firstNotNullOfOrNull { root[it].bool } ?: continue
                val platforms = ArrayList<String>()
                for (key in listOf("platforms", "linkedPlatforms", "linked_platforms", "accounts", "identities", "links", "linked")) {
                    for (item in (root[key] as? JsonArray).orEmpty()) {
                        val name = item.string ?: item["platform"].trimmed ?: continue
                        if (name.lowercase() !in platforms) platforms += name.lowercase()
                    }
                }
                return CloudTeamGateway(enabled, platforms)
            }
            return null
        }
    }
}

/** `update_image`'s fields: a version / image / tag field whose choices include "latest", set to it; else nothing. */
object CloudUpdateImage {
    fun latest(fields: List<CloudField>): Map<String, JsonElement> {
        for (field in fields) {
            val name = field.name.lowercase()
            if (listOf("version", "image", "tag", "release").none { name.contains(it) }) continue
            if (field.choices.any { it.lowercase() == "latest" }) return mapOf(field.name to JsonPrimitive("latest"))
        }
        return emptyMap()
    }
}

/** Everything Hermes Cloud asks of Nous Portal; [HermesCloudClient] in the app, a script in tests. */
interface CloudPortal {
    suspend fun listAgents(): List<CloudAgent>
    suspend fun agent(id: String, live: Boolean = false): CloudAgent?
    suspend fun spend(id: String): CloudSpend?
    suspend fun createFields(): List<CloudField>
    suspend fun nameLimit(): Int
    suspend fun create(name: String, values: Map<String, JsonElement>): CloudAgent?
    suspend fun act(action: CloudAction, id: String, extra: Map<String, JsonElement> = emptyMap()): CloudAgent?
    suspend fun offered(): Set<CloudAction>
    /** The sizes resize takes. */
    suspend fun sizeChoices(): List<String> = CloudPrices.sizes.entries.sortedBy { it.value.perDay }.map { it.key }
    /** Team Gateway for one agent; null when this Portal has no `team_gateway` tool or doesn't say. */
    suspend fun teamGateway(id: String): CloudTeamGateway? = null
    /** The fields an action takes beyond the agent's id, from the server's schema (empty when unread). */
    suspend fun fields(action: CloudAction): List<CloudField> = emptyList()
}

/** The Portal's MCP endpoint: initialize once, then `tools/list` and `tools/call`. One session per client. */
class HermesCloudClient(
    private val login: PortalLogin,
    private val endpoint: String = Portal.RESOURCE,
    client: OkHttpClient = HttpBase.client,
    private val appVersion: String = "0",
) : CloudPortal {
    // No silent retries: OkHttp would send a POST again after a dropped connection, and a create must go out once.
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
    private val lock = Mutex()
    @Volatile private var sessionId: String? = null
    @Volatile private var initialized = false
    /** The `initialize` in flight: calls made at once wait for it instead of each starting a Portal session of its own. */
    private var initializing: CompletableDeferred<Unit>? = null
    private var nextId = 1
    @Volatile private var tools: Map<String, JsonElement> = emptyMap()

    override suspend fun listAgents(): List<CloudAgent> = CloudAgent.readAll(call("agents", "list", emptyMap()))

    /** One agent's current row: `agents` get/status by id, else the list. [live]: status first (Portal reads the machine). */
    override suspend fun agent(id: String, live: Boolean): CloudAgent? {
        val schema = schema("agents")
        for (action in if (live) listOf("status", "get") else listOf("get", "status")) {
            if (action !in schema.actions) continue
            val rows = CloudAgent.readAll(call("agents", action, mapOf(schema.idKey(action) to JsonPrimitive(id))))
            (rows.firstOrNull { it.id == id } ?: rows.singleOrNull())?.let { return it }
        }
        return listAgents().firstOrNull { it.id == id }
    }

    /** Portal's cost estimate for one agent; null when it has none or names no amounts. */
    override suspend fun spend(id: String): CloudSpend? {
        val schema = runCatching { schema("agents") }.getOrNull() ?: return null
        if ("cost_estimate" !in schema.actions) return null
        val value = runCatching { call("agents", "cost_estimate", mapOf(schema.idKey("cost_estimate") to JsonPrimitive(id))) }.getOrNull() ?: return null
        return CloudSpend.read(value)
    }

    override suspend fun createFields(): List<CloudField> = schema("agent").fields("create")

    /** The longest name create takes (the schema's maxLength), else 64. */
    override suspend fun nameLimit(): Int {
        val schema = runCatching { schema("agent") }.getOrNull()
        val name = schema?.branches?.get("create")?.first?.get("name") ?: schema?.properties?.get("name")
        return name["maxLength"].int ?: 64
    }

    /**
     * Provisioning can take minutes. If the wait runs out the create still carries on at Portal, so a caller looks for the
     * name in the list instead of creating again (a second create makes, and bills, a second agent).
     */
    override suspend fun create(name: String, values: Map<String, JsonElement>): CloudAgent? =
        CloudAgent.readAll(call("agent", "create", values + ("name" to JsonPrimitive(name)), timeoutS = 300)).firstOrNull()

    override suspend fun act(action: CloudAction, id: String, extra: Map<String, JsonElement>): CloudAgent? {
        val args = extra + (schema("agent").idKey(action.wire) to JsonPrimitive(id))
        return CloudAgent.readAll(call("agent", action.wire, args, timeoutS = action.timeoutS)).firstOrNull { it.id == id }
    }

    /** The `agent` actions this Portal offers for an existing agent. */
    override suspend fun offered(): Set<CloudAction> {
        val schema = runCatching { schema("agent") }.getOrNull() ?: return emptySet()
        return CloudAction.entries.filter { it.wire in schema.actions }.toSet()
    }

    /** The sizes resize takes: the schema's size field (its description lists them), else the price table's. */
    override suspend fun sizeChoices(): List<String> {
        val field = runCatching { schema("agent").fields("resize").firstOrNull { it.name == "size" } }.getOrNull()
        return field?.choices?.takeIf { it.isNotEmpty() } ?: CloudPrices.sizes.entries.sortedBy { it.value.perDay }.map { it.key }
    }

    override suspend fun teamGateway(id: String): CloudTeamGateway? {
        val schema = runCatching { schema("team_gateway") }.getOrNull() ?: return null
        if ("status" !in schema.actions) return null
        val value = runCatching { call("team_gateway", "status", mapOf(schema.idKey("status") to JsonPrimitive(id))) }.getOrNull() ?: return null
        return CloudTeamGateway.read(value)
    }

    override suspend fun fields(action: CloudAction): List<CloudField> = runCatching { schema("agent").fields(action.wire) }.getOrDefault(emptyList())

    // ---- Tools ---------------------------------------------------------------------------------------------------

    suspend fun schema(tool: String): CloudToolSchema {
        if (tools.isEmpty()) loadTools()
        val found = tools[tool] ?: throw CloudToolError("Nous Portal doesn’t offer $tool to this app.")
        return CloudToolSchema.read(found["inputSchema"])
    }

    /** `tools/call`; the answer's JSON (structuredContent, else the text content parsed, else the text itself). */
    suspend fun call(tool: String, action: String, arguments: Map<String, JsonElement>, timeoutS: Long = 60): JsonElement {
        val schema = schema(tool)
        val args = schema.actionKey?.let { arguments + (it to JsonPrimitive(action)) } ?: arguments
        val result = rpc("tools/call", buildJsonObject { put("name", tool); put("arguments", JsonObject(args)) }, timeoutS)
        val text = (result["content"] as? JsonArray).orEmpty().mapNotNull { if (it["type"].string == "text") it["text"].string else null }.joinToString("\n")
        if (result["isError"].bool == true) throw CloudToolError(errorText(text).take(400))
        result["structuredContent"]?.takeIf { it !is JsonNull }?.let { return it }
        return parseJson(text) ?: JsonPrimitive(text)
    }

    private fun errorText(text: String): String {
        parseJson(text)?.let { v -> return v["error"]["message"].trimmed ?: v["message"].trimmed ?: v["error"].trimmed ?: text }
        return text.ifEmpty { "Nous Portal refused that." }
    }

    private suspend fun loadTools() {
        val result = rpc("tools/list", JsonObject(emptyMap()))
        tools = (result["tools"] as? JsonArray).orEmpty().mapNotNull { t -> t["name"].string?.let { it to t } }.toMap()
    }

    // ---- Transport -----------------------------------------------------------------------------------------------

    private suspend fun ensureInitialized() {
        if (initialized) return
        val (flight, mine) = lock.withLock {
            initializing?.let { it to false } ?: CompletableDeferred<Unit>().also { initializing = it }.let { it to true }
        }
        if (!mine) return flight.await()
        try {
            post(buildJsonObject {
                put("jsonrpc", "2.0"); put("id", takeId()); put("method", "initialize")
                put("params", buildJsonObject {
                    put("protocolVersion", PROTOCOL_VERSION); put("capabilities", JsonObject(emptyMap()))
                    put("clientInfo", buildJsonObject { put("name", "hermes-hq"); put("version", appVersion) })
                })
            })
            initialized = true
            runCatching { post(buildJsonObject { put("jsonrpc", "2.0"); put("method", "notifications/initialized") }) }
            flight.complete(Unit)
        } catch (e: Throwable) {
            flight.completeExceptionally(e)
            throw e
        } finally {
            lock.withLock { if (initializing === flight) initializing = null }
        }
    }

    private class SessionLost : Exception()

    private suspend fun rpc(method: String, params: JsonElement, timeoutS: Long = 60): JsonElement {
        ensureInitialized()
        fun message() = buildJsonObject { put("jsonrpc", "2.0"); put("id", takeId()); put("method", method); put("params", params) }
        val answer = try {
            post(message(), timeoutS = timeoutS)
        } catch (e: SessionLost) {
            // The server forgot this session (restart, idle) and ran nothing: start a new one, send once more.
            initialized = false; sessionId = null
            ensureInitialized()
            post(message(), timeoutS = timeoutS)
        }
        answer["error"]?.takeIf { it !is JsonNull }?.let { throw CloudToolError(it["message"].trimmed ?: "Nous Portal refused that.") }
        return answer["result"] ?: JsonNull
    }

    @Synchronized private fun takeId(): Int = nextId++

    /** One POST; renews the Portal login once on 401 (nothing ran). Reads a JSON body or the last `data:` of an event stream. */
    private suspend fun post(message: JsonObject, retried: Boolean = false, refused: String? = null, timeoutS: Long = 60): JsonElement {
        val token = login.accessToken(force = retried, refused = refused)
        val rb = Request.Builder().url(endpoint).post(message.toString().toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json, text/event-stream")
            .header("Authorization", "Bearer $token")
            .header("MCP-Protocol-Version", PROTOCOL_VERSION)
        sessionId?.let { rb.header("Mcp-Session-Id", it) }
        val client = http.newBuilder().callTimeout(timeoutS + 5, TimeUnit.SECONDS).readTimeout(timeoutS, TimeUnit.SECONDS).build()
        val (status, headers, body) = fetch(client, rb.build())
        headers["Mcp-Session-Id"]?.takeIf { it.isNotEmpty() }?.let { sessionId = it }
        when {
            status in 200..299 -> Unit
            status == 401 && isProxyWall(body) -> throw PortalError.problem()
            status == 401 && !retried -> return post(message, retried = true, refused = token, timeoutS = timeoutS)
            status == 401 -> { login.signOutIfMatching(token); throw PortalError.signedOut() }
            status == 404 && sessionId != null -> throw SessionLost()
            status == 403 -> throw PortalError(PortalError.Kind.REFUSED, "Your Nous account can’t manage Hermes Cloud agents.")
            status == 429 -> throw PortalError(PortalError.Kind.SERVER, "Nous Portal is busy. Try again in a minute.")
            else -> throw PortalError.problem()
        }
        if (!message.containsKey("id")) return JsonNull   // a notification: 202, no body
        return answer(body, eventStream = headers["Content-Type"]?.contains("text/event-stream") == true)
    }

    private suspend fun fetch(client: OkHttpClient, request: Request): Triple<Int, okhttp3.Headers, String> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val response = try { client.newCall(request).await() } catch (e: java.io.IOException) { throw PortalAuth.mapped(e) }
            response.use { r ->
                val text = try {
                    val source = r.body?.source()
                    if (source == null) "" else {
                        source.request(MAX_BYTES + 1)
                        if (source.buffer.size > MAX_BYTES) throw PortalError.problem()
                        source.buffer.readUtf8()
                    }
                } catch (e: java.io.IOException) { throw PortalAuth.mapped(e) }
                Triple(r.code, r.headers, text)
            }
        }

    companion object {
        const val PROTOCOL_VERSION = "2025-06-18"
        private const val MAX_BYTES = 8L shl 20

        /** True when a 401 body clearly came from Cloudflare or an HTML proxy/captive wall rather than Portal's MCP server. */
        fun isProxyWall(body: String): Boolean {
            if (body.isEmpty()) return false
            if ((parseJson(body) as? JsonObject)?.containsKey("cloudflare_error") == true) return true
            val head = body.take(128).trim().lowercase()
            return head.startsWith("<!doctype html") || head.startsWith("<html")
        }

        /** The JSON-RPC answer in a body: plain JSON, or the last `data:` event carrying a result or error. */
        fun answer(body: String, eventStream: Boolean): JsonElement {
            if (!eventStream) return parseJson(body) ?: throw PortalError.problem()
            val events = ArrayList<String>()
            val current = ArrayList<String>()
            for (raw in body.split("\n")) {
                val line = raw.removeSuffix("\r")
                if (line.isEmpty()) { if (current.isNotEmpty()) events += current.joinToString("\n"); current.clear(); continue }
                if (line.startsWith("data:")) current += line.drop(5).trim()
            }
            if (current.isNotEmpty()) events += current.joinToString("\n")
            for (event in events.asReversed()) {
                val v = parseJson(event)
                if (v is JsonObject && (v.containsKey("result") || v.containsKey("error"))) return v
            }
            throw PortalError.problem()
        }
    }
}
