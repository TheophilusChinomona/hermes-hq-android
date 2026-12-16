package net.sitekings.hermeshq.demo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.BuildConfig
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SavedCookie
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.long
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.Buffer
import okio.ByteString
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The built-in demo gateway (Google Play review, and anyone without a Hermes): answers the app's REST calls through an
 * OkHttp [interceptor] and its `/api/ws` JSON-RPC through an in-process [sockets] factory, from invented data in
 * [DemoState]. Nothing leaves the phone. The screens run unchanged above it; what can't work offline (voice, terminal,
 * the computer's screen, files) answers "Not available in the demo".
 */
class DemoGateway internal constructor(scheduleSeededHero: (Long, () -> Unit) -> Unit) {
    constructor() : this(Companion::later)

    private val lock = Any()
    internal val state = DemoState(System.currentTimeMillis() / 1000.0)
    private val activity = DemoActivity(state)
    private val kanban = DemoKanban()
    private val open = CopyOnWriteArraySet<DemoSocket>()
    /** Each chat's turn counter: a stop or a new turn makes the old turn's scheduled frames stale. */
    private val turns = HashMap<String, Int>()
    /** The update channel the demo's Hermes follows (`POST /api/hermes/update/channel`). */
    private var updateChannel = "stable"

    private fun updateCheck() = buildJsonObject {
        put("behind", 0); put("update_available", false); put("can_apply", false); put("current_version", STATUS.str("version"))
        put("install_method", "git"); put("channel", updateChannel); put("channel_selectable", true)
    }

    /** [groups] The demo's gateway-hosted group chats. */
    private val groups = DemoGroups(state.startedAt, { state.bots.keys.toSet() }, lock, { ms, work -> later(ms, work) }) { roomId ->
        emit("groups.changed", "", buildJsonObject {
            put("room_ids", buildJsonArray { add(JsonPrimitive(roomId)) }); put("broadcast_id", nextGroupsBroadcast())
        })
    }
    private fun nextGroupsBroadcast(): String = synchronized(lock) { groups.nextBroadcast() }

    /** Cron Inbox deliveries marked read (`inbox.read`). */
    private val inboxRead = HashSet<String>()

    /** Answers every request of the demo account's client; it never calls `proceed`, so nothing reaches the network. */
    val interceptor: Interceptor = object : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response = answer(chain.request())
    }

    /** The demo `/api/ws`: an in-process socket that speaks the gateway's JSON-RPC. */
    val sockets: WebSocket.Factory = object : WebSocket.Factory {
        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket =
            DemoSocket(request, listener).also { open += it; it.start() }
    }

    init {
        // Scout is at work when the demo opens; its reply lands a little later, as a real turn would.
        later(SCOUT_FINISH_MS) { finish(DemoState.SCOUT_CHAT, 0, DemoState.SCOUT_REPLY) }
        scheduleSeededHero(HERO_FINISH_MS) { later(0) { finish(DemoState.HERO_CHAT, 0, DemoState.HERO_REPLY) } }
    }

    // ---- REST ----------------------------------------------------------------------------------------------------

    private fun answer(request: Request): Response {
        val path = "/" + request.url.pathSegments.joinToString("/")
        // The rich-reply chat's video and page (bundled, invented) come first; then the tiles' files.
        if (path == "/api/fs/download") DemoRich.file(request.url.queryParameter("path"))?.let { bytes ->
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(bytes.toResponseBody("application/octet-stream".toMediaType())).build()
        }
        // [tiles-v2] A download answers with the file's own bytes; every other file stays offline.
        if (path == "/api/fs/download" && request.method == "GET") {
            val text = synchronized(lock) { request.url.queryParameter("path")?.let { state.files[it] } }
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (text != null) 200 else 404).message(if (text != null) "OK" else "Demo")
                .body((text ?: buildJsonObject { put("detail", "File not found") }.toString()).toResponseBody(if (text != null) HTML else JSON)).build()
        }
        val body = request.body?.takeIf { it.contentType()?.subtype == "json" }?.let { b ->
            runCatching { Buffer().also { b.writeTo(it) }.readUtf8() }.getOrNull()?.let { runCatching { HermesJson.parseToJsonElement(it).asObj() }.getOrNull() }
        }
        val (status, json) = try {
            rest(request.method, path, { request.url.queryParameter(it) }, body ?: JsonObject(emptyMap()))
        } catch (e: DemoRefusal) {
            e.status to buildJsonObject { put("detail", e.message) }
        }
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message(if (status in 200..299) "OK" else "Demo")
            .body(json.toString().toResponseBody(JSON)).build()
    }

    internal class DemoRefusal(val status: Int, override val message: String) : Exception(message)

    private fun ok() = 200 to buildJsonObject { put("ok", true) }
    private fun notAvailable(): Nothing = throw DemoRefusal(503, NOT_AVAILABLE)
    private fun chatOr404(id: String) = state.chats[id] ?: throw DemoRefusal(404, "Session not found")

    internal fun rest(method: String, path: String, q: (String) -> String?, body: JsonObject): Pair<Int, JsonElement> = synchronized(lock) {
        val s = state
        val profile = q("profile")
        val bot = s.bots[profile ?: "default"] ?: s.bots.getValue("default")
        val segments = path.split('/').filter { it.isNotEmpty() }
        when {
            path.startsWith("/api/plugins/kanban") -> return kanban.answer(method, path, q, body)
            path == "/api/status" -> 200 to JsonObject(STATUS + mapOf(
                "gateway_running" to JsonPrimitive(true), "active_sessions" to JsonPrimitive(s.chats.values.count { it.running }),
                "gateway_platforms" to JsonObject(mapOf("api_server" to JsonPrimitive("running"), "telegram" to JsonPrimitive("connected"))),
            ))
            // Status & Maintenance: the update check and Recent Logs answer; the actions themselves stay offline-only.
            path == "/api/hermes/update/check" -> 200 to updateCheck()
            path == "/api/hermes/update/channel" && method == "POST" -> {
                updateChannel = body.str("channel")?.takeIf { it in setOf("stable", "canary", "main") } ?: throw DemoRefusal(422, "channel must be stable, canary or main")
                200 to updateCheck()
            }
            path == "/api/hermes/update/active-work" -> 200 to DemoExtras.ACTIVE_WORK
            path == "/api/hermes/update/receipt" -> 200 to DemoExtras.RECEIPT
            path == "/api/logs" -> 200 to buildJsonObject {
                put("file", q("file") ?: "agent")
                val floor = when (q("level")) { "ERROR" -> setOf("ERROR"); "WARNING" -> setOf("ERROR", "WARNING"); else -> null }
                put("lines", JsonArray(s.logLines().filter { line -> floor == null || floor.any { " $it " in line } }.map(::JsonPrimitive)))
            }
            path == "/api/auth/me" -> 200 to buildJsonObject { put("user", USERNAME); put("username", USERNAME); put("provider", "basic") }
            path == "/api/auth/ws-ticket" -> 200 to buildJsonObject { put("ticket", "demo-ticket") }
            path == "/auth/logout" -> ok()
            path == "/api/fs/write-text" && method == "POST" -> {
                val at = body.str("path") ?: throw DemoRefusal(400, "path is required")
                if (!at.startsWith(DemoTiles.FOLDER + "/")) notAvailable()
                if (at.substringBeforeLast('/') != DemoTiles.FOLDER && at.substringBeforeLast('/') !in s.folders) throw DemoRefusal(400, "Parent directory does not exist")
                s.files[at] = body.str("content") ?: ""
                200 to buildJsonObject { put("ok", true); put("path", at) }
            }
            path == "/api/files/mkdir" && method == "POST" -> {
                val at = body.str("path") ?: throw DemoRefusal(400, "path is required")
                if (!at.startsWith(DemoTiles.FOLDER + "/")) notAvailable()
                s.folders += at
                ok()
            }
            NOT_OFFLINE.any { path.startsWith(it) } || (path.startsWith("/api/fs/") && path != "/api/fs/default-cwd") ||
                (path.startsWith("/api/files") && method != "GET") || path.endsWith("/export/download") || path.endsWith("/setup-command") -> notAvailable()
            path == "/api/fs/default-cwd" -> 200 to buildJsonObject { put("path", HOME); put("cwd", HOME) }
            path == "/api/files" -> 200 to buildJsonObject { put("path", "$HOME/uploads") }

            // Sessions
            path == "/api/profiles/sessions/sidebar" -> {
                val visible = s.chats.values.filter { !it.archived }.sortedByDescending { it.lastActive }
                fun slice(rows: List<DemoChat>) = buildJsonObject { put("sessions", JsonArray(rows.map(s::sessionRow))); put("total", rows.size) }
                200 to buildJsonObject {
                    put("recents", slice(visible.filter { it.source != "cron" }))
                    put("cron", slice(visible.filter { it.source == "cron" }))
                    put("messaging", slice(emptyList()))
                }
            }
            path == "/api/profiles/sessions" -> {
                val archived = q("archived")
                val rows = s.chats.values.filter { c ->
                    (profile == null || profile == "all" || c.profile == profile) &&
                        when (archived) { "only" -> c.archived; "include" -> true; else -> !c.archived }
                }.sortedByDescending { it.lastActive }
                200 to buildJsonObject { put("sessions", JsonArray(rows.map(s::sessionRow))); put("total", rows.size) }
            }
            path == "/api/sessions/search" -> {
                val words = q("q").orEmpty().trim().lowercase()
                val hits = s.chats.values.filter { c -> (profile == null || c.profile == profile) && words.isNotEmpty() &&
                    c.spoken.any { it.text("content").orEmpty().lowercase().contains(words) } }
                200 to buildJsonObject {
                    put("results", JsonArray(hits.map { c ->
                        val line = c.spoken.first { it.text("content").orEmpty().lowercase().contains(words) }.text("content").orEmpty()
                        buildJsonObject {
                            put("session_id", c.id); put("profile", c.profile); c.title?.let { put("title", it) }
                            put("snippet", line.take(120)); put("source", c.source); put("last_active", c.lastActive); put("session_started", c.startedAt)
                        }
                    }))
                }
            }
            segments.size == 4 && segments[0] == "api" && segments[1] == "sessions" && segments[3] == "messages" -> {
                val c = chatOr404(segments[2])
                val limit = q("limit")?.toIntOrNull()?.coerceIn(1, 500) ?: 100
                val offset = q("offset")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                val all = c.rows
                val end = (all.size - offset).coerceAtLeast(0)
                val page = all.subList((end - limit).coerceAtLeast(0), end)
                200 to buildJsonObject {
                    put("session_id", c.id); put("profile", c.profile); put("messages", JsonArray(page.toList()))
                    put("pagination", buildJsonObject {
                        put("limit", limit); put("offset", offset); put("order", "latest"); put("returned", page.size)
                        put("has_more", offset + page.size < all.size); put("next_offset", offset + page.size); put("total", all.size)
                    })
                }
            }
            segments.size == 3 && segments[0] == "api" && segments[1] == "sessions" -> {
                val c = chatOr404(segments[2])
                when (method) {
                    "DELETE" -> { s.chats.remove(c.id); ok() }
                    "GET" -> 200 to s.sessionRow(c)
                    else -> {
                        body.str("title")?.let { c.title = it }
                        body.bool("pinned")?.let { c.pinned = it }
                        body.bool("archived")?.let { c.archived = it }
                        body.bool("unread")?.let { c.unread = it }
                        if (body["last_read_at"] != null) c.unread = false
                        200 to s.sessionRow(c)
                    }
                }
            }

            // Bots
            path == "/api/profiles" && method == "GET" -> 200 to profilesList()
            path == "/api/profiles/active" -> 200 to buildJsonObject { put("current", "default") }
            segments.size == 4 && segments[1] == "profiles" && segments[3] == "soul" -> {
                val b = s.bots[segments[2]] ?: throw DemoRefusal(404, "Unknown profile")
                if (method == "GET") 200 to buildJsonObject { put("content", b.soul); put("exists", true) }
                else { body.str("content")?.let { b.soul = it }; ok() }
            }

            // Settings
            path == "/api/config" -> when (method) {
                "GET" -> 200 to JsonObject(s.config + ("mcp_servers" to DemoExtras.MCP_CONFIG))
                else -> { body.obj("config")?.let { s.config = merged(s.config, it) }; ok() }
            }
            path == "/api/config/schema" -> 200 to HermesJson.parseToJsonElement(DemoState.SCHEMA)
            path == "/api/config/defaults" -> 200 to HermesJson.parseToJsonElement(DemoState.CONFIG)
            path == "/api/env" -> if (method == "GET") 200 to HermesJson.parseToJsonElement(DemoState.ENV) else ok()
            path == "/api/model/info" -> 200 to buildJsonObject {
                put("model", bot.model); put("provider", bot.provider)
                put("auto_context_length", 200_000); put("config_context_length", 0); put("effective_context_length", 200_000)
            }
            // [project-repository] One invented linked repository; linking and unlinking need a real computer.
            path == net.sitekings.hermeshq.sessions.PrRepo.PATH -> if (method == "GET") 200 to buildJsonObject {
                put("repos", buildJsonArray {
                    add(buildJsonObject {
                        put("project", DemoState.WEBSITE); put("path", DemoState.WEBSITE); put("main", "main")
                        put("public_repo", "example/website"); put("mirror", false)
                    })
                })
            } else notAvailable()
            // [ui-prefs-sync] Hermes Desktop's ui-preferences store, starring two invented demo models.
            path == "/api/ui-preferences" -> DemoUiPrefs.answer(method, body)
            path == "/api/model/options" -> 200 to JsonObject(
                HermesJson.parseToJsonElement(DemoState.MODEL_OPTIONS).asObj()!! + ("model" to JsonPrimitive(bot.model)) + ("provider" to JsonPrimitive(bot.provider))
            )
            path == "/api/model/set" -> {
                body.str("model")?.let { bot.model = it }
                body.str("provider")?.let { bot.provider = it }
                200 to buildJsonObject { put("ok", true); put("model", bot.model); put("provider", bot.provider) }
            }
            path == "/api/model/auxiliary" -> 200 to buildJsonObject {
                put("main", buildJsonObject { put("model", bot.model); put("provider", bot.provider) }); put("tasks", JsonArray(emptyList()))
            }
            path == "/api/model/moa" && method == "GET" -> 200 to MOA
            path == "/api/tools/toolsets" -> 200 to HermesJson.parseToJsonElement(DemoState.TOOLSETS)
            path == "/api/skills" && method == "GET" -> 200 to HermesJson.parseToJsonElement(DemoState.SKILLS)
            path == "/api/skills/hub/official" -> 200 to buildJsonObject { put("skills", JsonArray(emptyList())) }
            // Capabilities: tool setup, skill pages, hub search and updates, configuration issues (reads; writes accepted).
            segments.size == 5 && path.startsWith("/api/tools/toolsets/") && segments[4] == "config" -> 200 to DemoExtras.toolsetConfig(segments[3])
            segments.size == 5 && path.startsWith("/api/tools/toolsets/") && segments[4] == "models" -> 200 to DemoExtras.toolModels(segments[3])
            path == "/api/tools/terminal/backends" -> 200 to DemoExtras.TERMINAL_BACKENDS
            path == "/api/analytics/usage" && q("days") == "365" -> 200 to DemoExtras.TOOL_USAGE
            path == "/api/skills/content" -> 200 to DemoExtras.skillContent(q("name") ?: "skill")
            path == "/api/skills/hub/search" -> 200 to DemoExtras.hubSearch(q("q").orEmpty())
            path == "/api/skills/hub/updates" -> 200 to DemoExtras.SKILL_UPDATES
            path == "/api/config/issues" -> 200 to DemoExtras.CONFIG_ISSUES
            path == "/api/cron/blueprints" -> 200 to DemoExtras.BLUEPRINTS
            path == "/api/cron/blueprints/instantiate" && method == "POST" -> {
                val key = body.str("blueprint") ?: throw DemoRefusal(422, "blueprint is required")
                val bp = DemoExtras.BLUEPRINTS.asObj()?.arr("blueprints")?.firstOrNull { it.asObj()?.str("key") == key }?.asObj()
                    ?: throw DemoRefusal(404, "Blueprint not found")
                val job = buildJsonObject {
                    put("id", s.newId("job")); put("profile", profile ?: "default"); put("name", bp.str("title") ?: key)
                    put("prompt", bp.str("description") ?: ""); put("enabled", true); put("state", "scheduled"); put("deliver", "local")
                    put("schedule", buildJsonObject { put("kind", "cron"); put("expr", "30 7 * * *"); put("display", "Every day at 7:30") })
                }
                s.jobs += job
                200 to job
            }

            // Jobs
            path == "/api/cron/jobs" && method == "GET" ->
                200 to JsonArray(s.jobs.filter { profile == null || profile == "all" || it.str("profile") == profile })
            path == "/api/cron/jobs" && method == "POST" -> {
                val job = buildJsonObject {
                    put("id", s.newId("job")); put("profile", profile ?: "default"); put("enabled", true); put("state", "scheduled")
                    put("deliver", "local")
                    body.forEach { (k, v) -> if (k !in setOf("id", "profile")) put(k, v) }
                }
                s.jobs += job
                200 to job
            }
            path == "/api/cron/delivery-targets" -> 200 to buildJsonObject { put("targets", JsonArray(emptyList())) }
            segments.size >= 4 && segments[1] == "cron" && segments[2] == "jobs" -> {
                val i = s.jobs.indexOfFirst { it.str("id") == segments[3] }.takeIf { it >= 0 } ?: throw DemoRefusal(404, "Job not found")
                val job = s.jobs[i]
                fun store(next: JsonObject): Pair<Int, JsonElement> { s.jobs[i] = next; return 200 to next }
                when (segments.getOrNull(4)) {
                    null -> when (method) {
                        "GET" -> 200 to job
                        "DELETE" -> { s.jobs.removeAt(i); ok() }
                        else -> store(JsonObject(job + (body.obj("updates") ?: body)))
                    }
                    "runs" -> 200 to DemoExtras.runs(segments[3])
                    "pause" -> store(JsonObject(job + mapOf("enabled" to JsonPrimitive(false), "state" to JsonPrimitive("paused"))))
                    "resume" -> store(JsonObject(job + mapOf("enabled" to JsonPrimitive(true), "state" to JsonPrimitive("scheduled"))))
                    "trigger" -> store(JsonObject(job + mapOf("last_run_at" to JsonPrimitive(java.time.OffsetDateTime.now().toString()), "last_status" to JsonPrimitive("ok"))))
                    else -> notAvailable()
                }
            }

            // The Hermes HQ add-on
            path == net.sitekings.hermeshq.sessions.PullRequests.PATH && method == "POST" -> DemoPullRequests.status(s, body)
            path == net.sitekings.hermeshq.sessions.PrMark.PATH && method == "PUT" -> DemoPullRequests.mark(s, body)
            path == "$PUSH/status" -> 200 to buildJsonObject { put("ok", true); put("pluginVersion", net.sitekings.hermeshq.settings.PluginWatch.WANTED_VERSION); put("toolPermissions", true) }
            path == "$PUSH/sessions/working" -> 200 to buildJsonObject {
                put("sessions", JsonArray(s.chats.values.filter { it.running }.map { c ->
                    buildJsonObject { put("id", c.id); put("profile", c.profile); put("status", "running"); put("kind", "turn") }
                }))
            }
            // The performance log: a demo gateway takes it and keeps nothing.
            path == "$PUSH/logs" && method == "POST" -> 200 to buildJsonObject { put("ok", true) }
            path == "$PUSH/serve/working" -> 200 to buildJsonObject { put("sessions", JsonArray(emptyList())) }
            path.startsWith("$PUSH/tasks") || path.startsWith("$PUSH/goals") -> tasks(method, path.removePrefix(PUSH), body)

            method == "GET" -> 200 to JsonObject(emptyMap())
            else -> ok()
        }
    }

    private fun tasks(method: String, rest: String, body: JsonObject): Pair<Int, JsonElement> {
        val s = state
        val parts = rest.split('/').filter { it.isNotEmpty() }
        if (parts.firstOrNull() == "goals") return goals(method, parts.getOrNull(1), body)
        val now = java.time.Instant.now().toString()
        return when (parts.getOrNull(1)) {
            null -> if (method == "GET") 200 to buildJsonObject {
                put("rev", s.tasksRev); put("tasks", JsonArray(s.tasks.toList())); put("settings", s.taskSettings)
                put("sections", JsonArray(emptyList())); put("goals", JsonArray(s.goals.map(DemoGoals::json))); put("goal_bots", true)
                put("offers", JsonArray(s.offers.toList()))
                put("ideas", 0); put("unchanged", false)
            } else {
                val task = JsonObject(buildJsonObject {
                    put("id", s.newId("task")); put("rev", 1); put("status", "open"); put("who", "me"); put("created_at", now); put("created_by", "demo")
                    put("position", s.tasks.size + 1.0)
                } + body.filterKeys { it !in setOf("id", "rev") })
                s.tasks += task; s.tasksRev++
                200 to task
            }
            "settings" -> { if (method != "GET") s.taskSettings = JsonObject(s.taskSettings + body); 200 to s.taskSettings }
            "sections" -> 200 to buildJsonObject { put("sections", body.arr("sections") ?: JsonArray(emptyList())) }
            "ideas" -> 200 to buildJsonObject { put("on", false); put("ideas", JsonArray(emptyList())); put("looking", false) }
            "offers" -> offer(parts.getOrNull(2) ?: throw DemoRefusal(404, "Offer not found"), body, now)
            else -> {
                val i = s.tasks.indexOfFirst { it.str("id") == parts[1] }.takeIf { it >= 0 } ?: throw DemoRefusal(404, "Task not found")
                s.tasksRev++
                if (method == "DELETE") { s.tasks.removeAt(i); return ok() }
                val old = s.tasks[i]
                val status = body.str("status")
                val next = JsonObject(old + body.filterKeys { it != "rev" } + mapOf("rev" to JsonPrimitive((old.long("rev") ?: 0) + 1), "updated_at" to JsonPrimitive(now)) +
                    (if (status == "done" && old.str("status") != "done") mapOf("done_at" to JsonPrimitive(now)) else emptyMap()))
                s.tasks[i] = next
                200 to next
            }
        }
    }

    /** [goals step 3] POST /tasks/offers/{id}: accept adds its tasks under the goal (or not, "Just Tasks"), decline, undo. */
    private fun offer(id: String, body: JsonObject, now: String): Pair<Int, JsonElement> {
        val s = state
        val i = s.offers.indexOfFirst { it.str("id") == id }.takeIf { it >= 0 } ?: throw DemoRefusal(404, "Offer not found")
        val o = s.offers[i]
        val action = body.str("action") ?: throw DemoRefusal(400, "action is required")
        val waiting = o.str("state") == "new"
        val next: Map<String, JsonElement> = when {
            action == "accept" && waiting && o.str("kind") == "plan" && body.bool("plan") == false -> mapOf("state" to JsonPrimitive("declined"))
            action == "accept" && waiting -> {
                val inGoal = body.bool("in_goal") != false
                val made = (o["tasks"] as? JsonArray).orEmpty().mapNotNull { it.asObj() }.map { t ->
                    val task = buildJsonObject {
                        put("id", s.newId("task")); put("rev", 1); put("status", "open"); put("title", t.str("title") ?: "")
                        put("who", t.str("who") ?: "me"); t.str("bot")?.let { put("bot", it) }; t.str("due")?.let { put("due", it) }
                        if (inGoal) o.str("goal")?.let { put("goal", it) }
                        put("created_at", now); put("created_by", o.str("bot") ?: "default"); put("position", s.tasks.size + 1.0)
                    }
                    s.tasks += task
                    task.str("id")!!
                }
                mapOf("state" to JsonPrimitive("accepted"), "added" to JsonArray(made.map(::JsonPrimitive)), "plan" to JsonPrimitive(body.bool("plan") != false),
                    "in_goal" to JsonPrimitive(inGoal))
            }
            action == "decline" && waiting -> mapOf("state" to JsonPrimitive("declined"))
            action == "undo" && o.str("state") == "accepted" -> {
                val added = (o["added"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }.toSet()
                s.tasks.removeAll { it.str("id") in added }
                mapOf("state" to JsonPrimitive("undone"))
            }
            else -> throw DemoRefusal(409, "That offer was already answered.")
        }
        val answered = JsonObject(o + next + ("answered_at" to JsonPrimitive(now)))
        s.offers[i] = answered
        s.tasksRev++
        return 200 to buildJsonObject {
            put("rev", s.tasksRev); put("offer", answered); put("sections", JsonArray(emptyList())); put("goals", JsonArray(s.goals.map(DemoGoals::json)))
        }
    }

    /** POST /goals, PATCH (rev-checked, 409 with the goal as it is) and DELETE /goals/{id}; a deleted goal's tasks keep no goal. */
    private fun goals(method: String, id: String?, body: JsonObject): Pair<Int, JsonElement> {
        val s = state
        val now = java.time.Instant.now()
        if (id == null) {
            if (method != "POST") throw DemoRefusal(405, "Method not allowed")
            val made = DemoGoals.create(s.newId("goal"), body, (s.goals.maxOfOrNull { it.position } ?: 0.0) + 1, now)
            s.goals += made; s.tasksRev++
            return 200 to DemoGoals.json(made)
        }
        val i = s.goals.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: throw DemoRefusal(404, "Goal not found")
        s.tasksRev++
        if (method == "DELETE") {
            s.goals.removeAt(i)
            s.tasks.replaceAll { t -> if (t.str("goal") == id) JsonObject(t - "goal" - "milestone") else t }
            return ok()
        }
        val old = s.goals[i]
        val rev = body.long("rev")
        if (rev != null && rev.toInt() != old.rev) return 409 to buildJsonObject { put("detail", buildJsonObject { put("goal", DemoGoals.json(old)) }) }
        val next = DemoGoals.patch(old, body, now)
        s.goals[i] = next
        // Milestones that went away leave their tasks under No Milestone.
        val kept = next.milestones.map { it.id }.toSet()
        s.tasks.replaceAll { t -> if (t.str("goal") == id && t.str("milestone")?.let { it !in kept } == true) JsonObject(t - "milestone") else t }
        return 200 to DemoGoals.json(next)
    }

    private fun merged(base: JsonObject, patch: JsonObject): JsonObject = JsonObject(base + patch.mapValues { (k, v) ->
        val old = base[k]
        if (old is JsonObject && v is JsonObject) merged(old, v) else v
    })

    private fun profilesList() = buildJsonObject {
        put("active", "default")
        put("profiles", JsonArray(state.bots.values.map(state::profileRow)))
    }

    // ---- JSON-RPC ------------------------------------------------------------------------------------------------

    internal class RpcError(val code: Int, override val message: String) : Exception(message)

    private fun runtime(storedId: String) = "rt-$storedId"
    private fun chatOf(p: JsonObject): DemoChat {
        val id = p.str("session_id")?.removePrefix("rt-") ?: throw RpcError(4001, "session_id is required")
        return state.chats[id] ?: throw RpcError(4001, "Session not found")
    }

    private fun info(c: DemoChat) = buildJsonObject {
        val b = state.bots[c.profile]
        put("model", c.model ?: b?.model ?: "claude-sonnet-4.5"); put("provider", c.provider ?: b?.provider ?: "anthropic"); put("cwd", c.cwd ?: HOME)
        put("reasoning_effort", c.effort ?: "medium"); put("fast", c.fast)
        put("title", c.title?.let { JsonPrimitive(it) } ?: JsonNull); put("running", c.running); put("stored_session_id", c.id)
        put("profile_name", c.profile); put("tools", JsonObject(emptyMap())); put("skills", JsonObject(emptyMap()))
        put("mcp_servers", JsonArray(emptyList())); put("lazy", true)
    }

    private fun snapshot(c: DemoChat) = buildJsonObject {
        put("session_id", runtime(c.id)); put("resumed", c.id); put("session_key", c.id); put("stored_session_id", c.id)
        put("messages", JsonArray(emptyList())); put("messages_omitted", true); put("message_count", c.spoken.size)
        put("status", if (c.running) "running" else "idle"); put("running", c.running)
        if (c.running) put("inflight", buildJsonObject { put("user", c.prompt ?: ""); put("assistant", c.partial) }) else put("inflight", JsonNull)
        put("info", info(c))
    }

    /** One method call; unknown methods answer -32601 "Not available in the demo." */
    internal fun rpc(method: String, p: JsonObject): JsonElement = synchronized(lock) {
        val s = state
        when (method) {
            "ping", "gateway.ping", "clarify.lock", "clarify.respond", "prompt.cancel", "session.close", "reload.mcp", "mcp.servers.remove",
            "projects.create", "projects.delete", "session.save", "approval.respond", "approval.received" -> buildJsonObject { put("ok", true) }
            "approval.pending" -> buildJsonObject { put("approvals", JsonArray(emptyList())) }
            "client.capabilities" -> buildJsonObject { put("server_requests", true); put("declines_not_shown", false) }
            "profiles.list" -> profilesList()
            "profiles.configure" -> configure(p)
            "profiles.get_asset" -> buildJsonObject { put("name", p.str("name") ?: ""); put("data", JsonNull) }
            "projects.tree" -> s.projects(p.str("profile") ?: "default")
            "session.events.since" -> buildJsonObject {
                put("events", JsonArray(emptyList())); put("truncated", false); put("epoch", EPOCH); put("open_requests", JsonArray(emptyList()))
            }
            "session.active_list" -> buildJsonObject {
                put("sessions", JsonArray(s.chats.values.filter { it.running }.map { c ->
                    buildJsonObject {
                        // The live registry uses `id` for the runtime, unlike the `session_id` in a resume snapshot.
                        put("id", runtime(c.id)); put("stored_session_id", c.id); put("session_key", c.id)
                        put("profile", c.profile); put("status", "running"); put("running", true)
                    }
                }))
            }
            "session.resume", "session.activate" -> snapshot(chatOf(p))
            "session.info", "session.status" -> info(chatOf(p))
            "session.list" -> {
                val rows = s.chats.values.filter { it.profile == (p.str("profile") ?: "default") }.sortedByDescending { it.lastActive }
                buildJsonObject { put("sessions", JsonArray(rows.map(s::sessionRow))); put("total", rows.size) }
            }
            "session.create" -> {
                val profile = p.str("profile")?.takeIf { it in s.bots } ?: "default"
                val c = DemoChat(s.newId("demo-chat"), profile, p.str("title"), s.now(), s.now(), cwd = p.str("cwd"))
                if (p.bool("hidden") == true) c.archived = true
                p.arr("messages")?.forEach { e ->
                    val m = e.asObj() ?: return@forEach
                    s.append(c, m.str("role") ?: "user", m.str("content") ?: "", mapOf("display_kind" to JsonPrimitive("hidden")))
                }
                s.chats[c.id] = c
                snapshot(c)
            }
            "session.title" -> {
                val c = chatOf(p)
                p.str("title")?.trim()?.takeIf { it.isNotEmpty() }?.let { c.title = it }
                buildJsonObject { put("title", c.title ?: "") }
            }
            "session.archive" -> { chatOf(p).archived = p.bool("archived") ?: true; buildJsonObject { put("ok", true) } }
            "session.set_hidden" -> { chatOf(p).archived = p.bool("hidden") ?: true; buildJsonObject { put("ok", true) } }
            "session.delete" -> { s.chats.remove(chatOf(p).id); buildJsonObject { put("ok", true) } }
            "session.workspace.move" -> {
                val c = chatOf(p)
                (p.str("cwd") ?: p.str("path"))?.let { c.cwd = it }
                buildJsonObject { put("ok", true); put("cwd", c.cwd ?: HOME) }
            }
            "session.usage" -> DemoUsage.sessionUsage()
            "billing.state" -> DemoUsage.billingState()
            "slash.exec" -> if (p.str("command")?.trim()?.removePrefix("/") == "usage") DemoUsage.usageReport() else throw RpcError(-32601, NOT_AVAILABLE)
            "session.foreign.list" -> buildJsonObject { put("sessions", JsonArray(emptyList())) }
            "prompt.submit" -> submit(p)
            "session.interrupt" -> interrupt(chatOf(p))
            "message.react" -> react(chatOf(p), p)
            "config.get" -> buildJsonObject { put("key", p.str("key") ?: ""); put("value", "medium") }
            "config.set" -> {
                // This chat's own model, thinking and Fast (the chat's model card); other keys are just accepted.
                val chat = p.str("session_id")?.removePrefix("rt-")?.let { state.chats[it] }
                val value = p.str("value") ?: ""
                when (p.str("key")) {
                    "model" -> chat?.let {
                        it.model = value.substringBefore(" --provider ").trim()
                        value.substringAfter(" --provider ", "").trim().takeIf { v -> v.isNotEmpty() }?.let { v -> it.provider = v }
                    }
                    "fast" -> chat?.fast = value == "fast"
                    "reasoning" -> chat?.effort = value
                }
                buildJsonObject { put("ok", true); p["value"]?.let { put("value", it) } }
            }
            "commands.catalog" -> buildJsonObject { put("commands", JsonArray(emptyList())) }
            "model.options" -> DemoUsage.modelOptions(HermesJson.parseToJsonElement(DemoState.MODEL_OPTIONS).asObj()!!, System.currentTimeMillis())
            "mcp.servers.list" -> DemoExtras.MCP_SERVERS
            "mcp.servers.status" -> DemoExtras.MCP_STATUS
            "mcp.servers.test" -> DemoExtras.mcpTest(p.str("name") ?: "")
            "inbox.list" -> DemoExtras.inbox(inboxRead)
            "inbox.read" -> {
                val sid = p.str("session_id") ?: throw RpcError(4000, "session_id is required")
                if (p.bool("read") != false) inboxRead += sid else inboxRead -= sid
                buildJsonObject { put("session_id", sid); put("unread", sid !in inboxRead) }
            }
            "plugins.manage" -> if (p.str("action") == "list") buildJsonObject {
                put("plugins", buildJsonArray {
                    add(buildJsonObject {
                        put("name", net.sitekings.hermeshq.settings.PluginWatch.PUSH); put("status", "enabled")
                        put("version", net.sitekings.hermeshq.settings.PluginWatch.WANTED_VERSION); put("update_available", false)
                    })
                    add(DemoExtras.EXTRA_PLUGIN)
                })
            } else throw RpcError(-32601, NOT_AVAILABLE)
            "vault.list" -> buildJsonObject { put("items", JsonArray(emptyList())); put("entries", JsonArray(emptyList())) }
            "vault.sources" -> buildJsonObject { put("sources", JsonArray(emptyList())) }
            "subagent.roster" -> buildJsonObject { put("sessions", JsonArray(emptyList())) }
            "subagent.list" -> activity.subagentList(chatOf(p))
            "subagent.tail" -> activity.tail(chatOf(p), p.str("subagent_id") ?: "")
            "subagent.steer" -> activity.steer(chatOf(p), p.str("subagent_id") ?: "", p.str("text") ?: "")
            "subagent.interrupt" -> activity.interrupt(chatOf(p), p.str("subagent_id") ?: "")
            "process.list" -> activity.processes(chatOf(p))
            "process.kill" -> activity.kill(p.str("process_id") ?: "")
            "bot_delivery.list" -> activity.deliveries(p.str("profile"))
            "prompt.btw", "prompt.background" -> sideTask(p, btw = method == "prompt.btw")
            "delegation.status" -> buildJsonObject { put("delegations", JsonArray(emptyList())); put("active", JsonArray(emptyList())) }
            "display.status" -> buildJsonObject { put("supported", false); put("installed", false); put("running", false); put("missing", JsonArray(emptyList())) }
            else -> if (method.startsWith("groups.")) groups.rpc(method, p) else throw RpcError(-32601, NOT_AVAILABLE)
        }
    }

    private fun configure(p: JsonObject): JsonObject {
        val b = state.bots[p.str("name") ?: ""] ?: throw RpcError(4004, "Unknown profile")
        val revisions = HashMap<String, Int>()
        p.obj("ui_meta")?.forEach { (key, value) ->
            if (value is JsonNull) b.uiMeta.remove(key) else b.uiMeta[key] = value
            b.revisions[key] = (b.revisions[key] ?: 0) + 1
            revisions[key] = b.revisions.getValue(key)
        }
        p.str("description")?.let { b.description = it; (b.uiMeta["hermes-bots"] as? JsonObject)?.let { m -> b.uiMeta["hermes-bots"] = JsonObject(m + ("description" to JsonPrimitive(it))) } }
        return buildJsonObject {
            put("ok", true)
            put("applied", buildJsonObject {
                if (p.obj("ui_meta") != null) { put("ui_meta", true); put("ui_meta_revisions", JsonObject(revisions.mapValues { JsonPrimitive(it.value) })) }
                if (p.str("description") != null) put("description", true)
            })
        }
    }

    private fun submit(p: JsonObject): JsonObject {
        val c = chatOf(p)
        if (c.running) throw RpcError(4009, "A reply is still running in this chat.")
        val text = p.str("text")?.trim().orEmpty()
        if (text.isEmpty()) throw RpcError(4000, "text is required")
        // [page-talk] A hidden turn (a page's button, the first run's greeting) is stored hidden, as the gateway does.
        val hidden = p.str("display_kind") == "hidden"
        val user = state.append(c, "user", text, if (hidden) mapOf("display_kind" to JsonPrimitive("hidden")) else emptyMap())
        if (c.title.isNullOrBlank() && !hidden) c.title = text.lineSequence().first().take(40)
        c.unread = false
        c.running = true; c.partial = ""; c.prompt = text
        val turn = (turns[c.id] ?: 0) + 1
        turns[c.id] = turn
        stream(c.id, turn, DemoTiles.reply(state, text) ?: REPLY)
        if (DemoPluginCards.wanted(text)) postCard(c.id, turn)
        return buildJsonObject { put("status", "streaming"); put("user_row_id", user.long("row_id") ?: 0) }
    }

    /** The canned reply, a few words at a time after a short think, as the gateway streams a turn. */
    /** /btw and /bg: answers at once with a task id; the invented result lands a moment later as its own event. */
    private fun sideTask(p: JsonObject, btw: Boolean): JsonObject {
        val c = chatOf(p)
        val text = p.str("text")?.trim().orEmpty()
        if (text.isEmpty()) throw RpcError(4000, "text is required")
        val taskId = state.newId(if (btw) "btw" else "bg")
        val rid = runtime(c.id)
        val answer = if (btw) "From this chat so far: the draft covers the launch post and two follow-ups, and the screenshots go to www.example.com/press."
        else "Done. Checked 3 pages on www.example.com: all answered in under 400 ms, and none had broken links."
        later(if (btw) 1_800L else 4_500L) {
            emit(if (btw) "btw.complete" else "background.complete", rid, buildJsonObject {
                put("task_id", taskId); put("text", answer); put("question", text)
            })
        }
        return buildJsonObject { put("task_id", taskId); put("status", "started") }
    }

    private fun stream(chatId: String, turn: Int, text: String) {
        val rid = runtime(chatId)
        var at = THINK_MS
        later(at) { if (live(chatId, turn)) emit("message.start", rid) }
        Regex("""\S+\s*""").findAll(text).forEach { m ->
            at += WORD_MS
            later(at) {
                val go = synchronized(lock) { live(chatId, turn).also { if (it) state.chats[chatId]?.let { c -> c.partial += m.value } } }
                if (go) emit("message.delta", rid, buildJsonObject { put("text", m.value) })
            }
        }
        later(at + WORD_MS) { finish(chatId, turn, text) }
    }

    /** [plugin-card] An invented CI plugin posts its card a moment into the reply. */
    private fun postCard(chatId: String, turn: Int) {
        val cardId = synchronized(lock) { state.newId("build-card") }
        later(THINK_MS + 3 * WORD_MS) {
            val go = synchronized(lock) {
                live(chatId, turn).also { if (it) state.chats[chatId]?.let { c -> state.append(c, "system", DemoPluginCards.TEXT, DemoPluginCards.row(cardId)) } }
            }
            if (go) emit("plugin.card", runtime(chatId), DemoPluginCards.event(cardId))
        }
    }

    private fun live(chatId: String, turn: Int): Boolean = synchronized(lock) { state.chats[chatId]?.running == true && (turns[chatId] ?: 0) == turn }

    private fun finish(chatId: String, turn: Int, text: String) {
        val (row, helpers) = synchronized(lock) {
            if (!live(chatId, turn)) return
            val c = state.chats.getValue(chatId)
            c.running = false; c.partial = ""
            state.append(c, "assistant", text) to activity.subagentList(c).arr("subagents")
        }
        val rid = runtime(chatId)
        // List reads and live events describe the same completed helpers. Send their terminal frames
        // before closing the parent turn, then advertise idle only after the final row is stored.
        helpers?.mapNotNull { it.asObj() }?.forEach { emit("subagent.complete", rid, it) }
        emit("message.complete", rid, buildJsonObject { put("text", text); put("row_id", row.long("row_id") ?: 0) })
        // This is a turn heartbeat; info(c)'s bot defaults would overwrite the model picked in the chat.
        emit("session.info", rid, buildJsonObject { put("running", false) })
        emit("sessions.changed", "")
    }

    private fun interrupt(c: DemoChat): JsonObject {
        if (!c.running) return buildJsonObject { put("status", "idle") }
        turns[c.id] = (turns[c.id] ?: 0) + 1
        val said = c.partial.trim()
        c.running = false; c.partial = ""
        val row = if (said.isNotEmpty()) state.append(c, "assistant", said) else null
        later(0) {
            emit("message.complete", runtime(c.id), buildJsonObject { put("text", said); row?.long("row_id")?.let { put("row_id", it) } })
            emit("sessions.changed", "")
        }
        return buildJsonObject { put("status", "interrupted") }
    }

    private fun react(c: DemoChat, p: JsonObject): JsonObject {
        val target = p.long("row_id")
        val i = if (target != null) c.rows.indexOfFirst { it.long("row_id") == target }
        else c.rows.indexOfLast { it.str("role") == (p.str("newest_role") ?: "assistant") && it["display_kind"] == null }
        if (i < 0) throw RpcError(4004, "Message not found")
        val row = c.rows[i]
        val author = p.str("author") ?: "user"
        val others = (row["reactions"] as? JsonArray)?.filter { it.asObj()?.str("author") != author } ?: emptyList()
        val emoji = p.str("emoji")
        val next = JsonArray(others + listOfNotNull(emoji?.let { e -> buildJsonObject { put("emoji", e); put("author", author); put("at", state.now()) } }))
        c.rows[i] = JsonObject(row + ("reactions" to next))
        return buildJsonObject { put("reactions", next); put("row_id", row.long("row_id") ?: 0) }
    }

    private fun emit(type: String, sessionId: String, payload: JsonObject = JsonObject(emptyMap())) {
        val frame = buildJsonObject {
            put("jsonrpc", "2.0"); put("method", "event")
            put("params", buildJsonObject { put("type", type); put("session_id", sessionId); put("payload", payload) })
        }.toString()
        open.forEach { it.deliver(frame) }
    }

    private fun receive(socket: DemoSocket, text: String) {
        val frame = runCatching { HermesJson.parseToJsonElement(text).asObj() }.getOrNull() ?: return
        val method = frame.str("method") ?: return // answers to server requests: the demo never asks any
        val id = frame["id"] ?: return
        later(0) {
            val answer = buildJsonObject {
                put("jsonrpc", "2.0"); put("id", id)
                try {
                    put("result", rpc(method, frame.obj("params") ?: JsonObject(emptyMap())))
                } catch (e: RpcError) {
                    put("error", buildJsonObject { put("code", e.code); put("message", e.message) })
                }
            }
            socket.deliver(answer.toString())
        }
    }

    /** The in-process `/api/ws`: frames go to [receive]; answers and events come back on the demo thread, in order. */
    private inner class DemoSocket(private val request: Request, private val listener: WebSocketListener) : WebSocket {
        @Volatile private var closed = false

        fun start() {
            later(OPEN_MS) {
                if (closed) return@later
                listener.onOpen(this, Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(101).message("Switching Protocols").build())
                deliver(READY)
            }
        }

        fun deliver(text: String) = later(0) { if (!closed) listener.onMessage(this, text) }

        override fun request(): Request = request
        override fun queueSize(): Long = 0
        override fun send(text: String): Boolean { if (closed) return false; receive(this, text); return true }
        override fun send(bytes: ByteString): Boolean = !closed
        override fun close(code: Int, reason: String?): Boolean {
            if (closed) return false
            closed = true
            open.remove(this)
            later(0) { listener.onClosed(this, code, reason ?: "") }
            return true
        }
        override fun cancel() { close(1006, "cancelled") }
    }

    companion object {
        /** The demo's address: `demo.hq` (or `https://demo.hq`) typed on the sign-in screen, never a real host. */
        const val HOST = "demo.hq"
        const val URL = "https://$HOST"
        const val LABEL = "HQ Demo"
        /** What the typed sign-in expects; the password comes from the build (`HQ_DEMO_PASSWORD`). */
        const val REVIEW_USERNAME = "googlereview"
        private const val USERNAME = "demo"
        const val NOT_AVAILABLE = "Not available in the demo."
        const val NOT_AVAILABLE_TITLE = "Not Available in the Demo"
        const val REPLY = "This is the HQ demo — connect your own Hermes gateway to chat with real bots."
        private const val EPOCH = "hq-demo"
        private const val HOME = "/home/demo"
        private const val PUSH = "/api/plugins/hermes-hq-push"
        private const val OPEN_MS = 40L
        private const val THINK_MS = 700L
        private const val WORD_MS = 60L
        private const val SCOUT_FINISH_MS = 45_000L
        private const val HERO_FINISH_MS = 90_000L
        private val JSON = "application/json".toMediaType()
        private val HTML = "text/html; charset=utf-8".toMediaType()

        /** Routes that need the real computer: voice, files, the terminal, the screen, maintenance and sign-ins. */
        private val NOT_OFFLINE = listOf(
            "/api/audio/", "$PUSH/terminal", "/api/display/", "/api/ops/", "/api/hermes/update", "/api/gateway/restart",
            "/api/profiles/import", "/api/providers/oauth/", "/api/messaging/telegram/onboarding", "/api/git/",
        )

        private val STATUS = buildJsonObject {
            put("version", "0.21.5"); put("release_date", "2026.10.01"); put("auth_required", true)
            put("auth_providers", buildJsonArray { add(JsonPrimitive("basic")) }); put("auth_flows", buildJsonArray { add(JsonPrimitive("password")) })
            put("desktop_contract", 8)
        }

        private val READY = buildJsonObject {
            put("jsonrpc", "2.0"); put("method", "event")
            put("params", buildJsonObject {
                put("type", "gateway.ready")
                put("payload", buildJsonObject { put("heartbeat", true); put("change_events", true); put("replay_epoch", EPOCH) })
            })
        }.toString()

        private val MOA = HermesJson.parseToJsonElement(
            """{"default_preset":"default","active_preset":"default","enabled":false,
               "presets":{"default":{"enabled":false,"reference_models":[{"provider":"anthropic","model":"claude-sonnet-4.5","enabled":true}],
               "aggregator":{"provider":"anthropic","model":"claude-sonnet-4.5"},"degraded_reference_policy":"loud","fanout":"user_turn"}},
               "reference_models":[{"provider":"anthropic","model":"claude-sonnet-4.5","enabled":true}],
               "aggregator":{"provider":"anthropic","model":"claude-sonnet-4.5"},"degraded_reference_policy":"loud","fanout":"user_turn"}"""
        )

        /** One daemon thread runs every demo gateway's frames and timers, in order. */
        private val clock = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "hq-demo-gateway").apply { isDaemon = true } }
        private fun later(ms: Long, work: () -> Unit) { clock.schedule(work, ms, TimeUnit.MILLISECONDS) }

        /** `demo.hq` or `https://demo.hq`, as typed. */
        fun isDemoAddress(typed: String): Boolean {
            val t = typed.trim().lowercase().trimEnd('/')
            return t == HOST || t == URL
        }

        /** The demo account: labelled "HQ Demo", signed in by a stand-in cookie only the demo gateway reads. */
        fun account(): GatewayAccount = GatewayAccount(
            url = URL, username = USERNAME, label = LABEL, provider = "demo",
            cookies = listOf(SavedCookie(name = "hq_demo", value = "demo", domain = HOST, path = "/")),
        )

        /** The typed demo sign-in: [REVIEW_USERNAME] and the build's demo password. No password built in: refused. */
        fun signIn(username: String, password: String, expected: String = BuildConfig.DEMO_PASSWORD): GatewayAccount {
            val matches = expected.isNotEmpty() && username.trim() == REVIEW_USERNAME &&
                MessageDigest.isEqual(password.toByteArray(Charsets.UTF_8), expected.toByteArray(Charsets.UTF_8))
            if (!matches) throw GatewayError("bad-credentials", "That username or password isn’t right.")
            return account()
        }
    }
}

/** [ui-prefs-sync] The demo's `GET`/`PATCH /api/ui-preferences`: one store in memory, its revision counting each write. */
internal object DemoUiPrefs {
    private var revision = 1
    private val values = linkedMapOf(
        "hermes.desktop.favorite-models" to """["anthropic::claude-opus-4.5","openrouter::x-ai/grok-4"]""",
    )

    fun answer(method: String, body: JsonObject): Pair<Int, JsonElement> = synchronized(this) {
        if (method == "PATCH") {
            val patch = body["values"] as? JsonObject ?: return 400 to buildJsonObject { put("detail", "values required") }
            for ((k, v) in patch) {
                val text = (v as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (text == null) values.remove(k) else values[k] = text
            }
            revision++
        }
        200 to buildJsonObject {
            put("exists", true); put("generation", "demo"); put("revision", revision)
            put("values", JsonObject(values.mapValues { JsonPrimitive(it.value) }))
        }
    }
}
