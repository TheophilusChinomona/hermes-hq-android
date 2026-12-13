package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.GatewayHttp
import java.time.LocalDate
import java.util.Locale

/** `GET /api/status` (upstream `GatewayStatusReport`). */
data class GatewayStatusReport(
    val version: String? = null,
    val releaseDate: String? = null,
    val gatewayRunning: Boolean? = null,
    val gatewayState: String? = null,
    val activeSessions: Int? = null,
    val canUpdateHermes: Boolean = true,
    val platforms: List<Platform> = emptyList(),
) {
    data class Platform(val id: String, val state: String, val errorMessage: String?) {
        val name: String get() = platformName(id)
        val words: String get() = stateWords(state)
        val isUp: Boolean get() = state.lowercase() in UP
        val isDown: Boolean get() = state.lowercase() in DOWN || errorMessage != null
    }

    val versionWords: String get() = version?.let { "Hermes $it" } ?: "—"
    val gatewayWords: String get() = when (gatewayRunning) { true -> "Running"; false -> "Stopped"; null -> "—" }
    val sessionsWords: String get() = activeSessions?.toString() ?: "—"

    companion object {
        private val UP = setOf("connected", "running", "ready", "ok")
        private val DOWN = setOf("error", "fatal", "failed", "crashed")
        private val NAMES = mapOf(
            "whatsapp" to "WhatsApp", "imessage" to "iMessage", "sms" to "SMS", "api_server" to "API Server",
            "homeassistant" to "Home Assistant", "dingtalk" to "DingTalk", "wecom" to "WeCom", "bluebubbles" to "BlueBubbles",
            "qqbot" to "QQ Bot",
        )

        fun platformName(id: String): String = NAMES[id.lowercase()]
            ?: id.split('_', '-').filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }

        fun stateWords(state: String): String = when (val s = state.lowercase()) {
            "connected", "running", "ready", "ok" -> "Connected"
            "connecting", "starting", "retrying", "reconnecting" -> "Connecting…"
            "disconnected", "stopped", "disabled" -> "Disconnected"
            "error", "fatal", "failed", "crashed" -> "Error"
            "", "unknown" -> "—"
            else -> s.replace('_', ' ').replaceFirstChar { it.uppercase() }
        }

        fun from(e: JsonElement?): GatewayStatusReport {
            val o = e as? JsonObject ?: return GatewayStatusReport()
            val seen = HashSet<String>()
            val platforms = (o["gateway_platforms"] as? JsonObject)?.mapNotNull { (id, v) ->
                if (id.isEmpty() || !seen.add(id)) return@mapNotNull null
                when (v) {
                    is JsonObject -> Platform(id, v["state"].text() ?: "", v["error_message"].trimmedText())
                    is JsonPrimitive -> Platform(id, v.text() ?: "", null)
                    else -> null
                }
            }?.sortedBy { it.name.lowercase() } ?: emptyList()
            return GatewayStatusReport(
                version = o["version"].trimmedText(),
                releaseDate = o["release_date"].trimmedText(),
                gatewayRunning = o["gateway_running"].strictBool(),
                gatewayState = o["gateway_state"].trimmedText(),
                activeSessions = o["active_sessions"].intValue(),
                canUpdateHermes = o["can_update_hermes"].strictBool() ?: true,
                platforms = platforms,
            )
        }
    }
}

/** `GET /api/hermes/update/check` (upstream `HermesUpdateCheck`). */
data class HermesUpdateCheck(
    val behind: Int?,
    val updateAvailable: Boolean,
    val canApply: Boolean,
    val message: String?,
    val currentVersion: String?,
    val sourceVersion: String?,
    val rollbackTo: String?,
) {
    val words: String get() = when {
        behind == null -> if (updateAvailable) "Update Available" else "Couldn’t Check"
        behind == 0 && !updateAvailable -> "Up to Date"
        behind > 0 -> if (behind == 1) "1 Update Available" else "$behind Updates Available"
        else -> "Update Available"
    }
    val canUpdateNow: Boolean get() = canApply && updateAvailable
    val couldNotCheck: Boolean get() = behind == null && !updateAvailable

    /** The row's value: "0.23.0 Available · 3 changes" when the version is known. */
    val updateWords: String get() {
        val v = (sourceVersion ?: rollbackTo)?.let(::normalized)
        if (!updateAvailable || v.isNullOrEmpty()) return words
        val changes = behind?.takeIf { it > 0 }?.let { if (it == 1) " · 1 change" else " · $it changes" } ?: ""
        return "$v Available$changes"
    }

    companion object {
        fun normalized(v: String): String = v.trim().lowercase(Locale.US).removePrefix("hermes ").removePrefix("v")

        fun from(e: JsonElement?): HermesUpdateCheck {
            val o = e as? JsonObject ?: JsonObject(emptyMap())
            val behind = o["behind"].intValue()
            return HermesUpdateCheck(
                behind = behind,
                updateAvailable = o["update_available"].strictBool() ?: (behind != null && behind != 0),
                canApply = o["can_apply"].strictBool() ?: false,
                message = o["message"].trimmedText(),
                currentVersion = o["current_version"].trimmedText(),
                sourceVersion = o["source_version"].trimmedText(),
                rollbackTo = o["rollback_to"].trimmedText(),
            )
        }
    }
}

/** `GET /api/analytics/usage?days=N` (upstream `UsageReport`). */
data class UsageReport(
    val days: Int,
    val tokens: Long?,
    val sessions: Long?,
    val cost: Double?,
    val daily: List<Day>,
    val models: List<Model>,
    val skills: List<Pair<String, Long>>,
) {
    data class Day(val day: LocalDate, val tokens: Long, val sessions: Long)
    data class Model(val name: String, val tokens: Long, val sessions: Long, val cost: Double?)

    val isEmpty: Boolean get() = daily.all { it.tokens == 0L && it.sessions == 0L } && models.isEmpty() &&
        (sessions ?: 0) == 0L && (tokens ?: 0) == 0L

    companion object {
        private fun JsonElement?.long() = doubleValue()?.toLong()
        fun from(e: JsonElement?, asked: Int): UsageReport? {
            val o = e as? JsonObject ?: return null
            val t = o["totals"] as? JsonObject ?: JsonObject(emptyMap())
            val input = t["total_input"].long(); val output = t["total_output"].long()
            val tokens = t["total_tokens"].long() ?: if (input == null && output == null) null else (input ?: 0) + (output ?: 0)
            val seen = HashSet<LocalDate>()
            val daily = (o["daily"] as? JsonArray)?.mapNotNull { d ->
                val r = d as? JsonObject ?: return@mapNotNull null
                val day = runCatching { LocalDate.parse(r["day"].text()) }.getOrNull() ?: return@mapNotNull null
                if (!seen.add(day)) return@mapNotNull null
                Day(day, maxOf(0, r["input_tokens"].long() ?: 0) + maxOf(0, r["output_tokens"].long() ?: 0), maxOf(0, r["sessions"].long() ?: 0))
            }?.sortedBy { it.day } ?: emptyList()
            val names = HashSet<String>()
            val models = (o["by_model"] as? JsonArray)?.mapNotNull { m ->
                val r = m as? JsonObject ?: return@mapNotNull null
                val name = r["model"].trimmedText() ?: return@mapNotNull null
                if (!names.add(name)) return@mapNotNull null
                Model(name, maxOf(0, r["input_tokens"].long() ?: 0) + maxOf(0, r["output_tokens"].long() ?: 0), r["sessions"].long() ?: 0, r["estimated_cost"].doubleValue())
            } ?: emptyList()
            val skills = ((o["skills"] as? JsonObject)?.get("top_skills") as? JsonArray)?.mapNotNull { s ->
                val r = s as? JsonObject ?: return@mapNotNull null
                val name = r["skill"].trimmedText() ?: return@mapNotNull null
                name to (r["total_count"].long() ?: ((r["view_count"].long() ?: 0) + (r["manage_count"].long() ?: 0)))
            } ?: emptyList()
            return UsageReport(o["period_days"].intValue() ?: asked, tokens, t["total_sessions"].long(), t["total_estimated_cost"].doubleValue(), daily, models, skills)
        }
    }
}

/** Numbers as the usage pages write them (upstream `UsageFormat`). */
object UsageFormat {
    fun compact(n: Long): String {
        if (n < 1000) return n.toString()
        val (v, unit) = when {
            n < 999_950 -> n / 1e3 to "K"
            n < 999_950_000 -> n / 1e6 to "M"
            else -> n / 1e9 to "B"
        }
        val text = if (v >= 99.95) String.format(Locale.US, "%.0f", v) else String.format(Locale.US, "%.1f", v).removeSuffix(".0")
        return text + unit
    }

    fun cost(v: Double?): String = when {
        v == null || !v.isFinite() -> "—"
        v > 0 && v < 0.01 -> "<$0.01"
        v >= 1000 -> "$" + compact(Math.round(v))
        else -> String.format(Locale.US, "$%.2f", v)
    }

    fun sessions(n: Long?): String = when (n) { null -> "—"; 1L -> "1 session"; else -> String.format(Locale.US, "%,d sessions", n) }
}

/** A gateway action's progress (`GET /api/actions/<name>/status`). */
data class ActionStatus(val running: Boolean, val exitCode: Int?, val lines: List<String>) {
    val lastLine: String? get() = lines.lastOrNull { it.isNotBlank() }?.trim()

    companion object {
        fun from(e: JsonElement?): ActionStatus {
            val o = e as? JsonObject ?: return ActionStatus(true, null, emptyList())
            val exit = o["exit_code"].intValue()
            val running = o["running"].strictBool() ?: (exit == null)
            val lines = (o["lines"] as? JsonArray)?.mapNotNull { it.text() } ?: emptyList()
            return ActionStatus(running, exit, lines)
        }
    }
}

/** Status & Maintenance's REST calls. */
class CommandCenterApi(private val http: GatewayHttp) {
    suspend fun status() = GatewayStatusReport.from(http.json("GET", "/api/status", timeoutS = 20))
    suspend fun updateCheck(force: Boolean = false) = HermesUpdateCheck.from(
        http.json("GET", "/api/hermes/update/check", if (force) listOf("force" to "true") else emptyList(), timeoutS = 45),
    )
    suspend fun usage(days: Int) = UsageReport.from(http.json("GET", "/api/analytics/usage", listOf("days" to "$days"), timeoutS = 30), days)
        ?: throw net.sitekings.hermeshq.net.GatewayError("not-hermes", "Your gateway’s answer couldn’t be read.")

    /** Starts an action; returns its tracked name. Throws the gateway's words when it says no. */
    suspend fun start(action: MaintenanceAction): String {
        val body: JsonElement? = if (action.sendsBody) JsonObject(emptyMap()) else null
        val o = http.json("POST", action.path, body = body, timeoutS = 30) as? JsonObject ?: JsonObject(emptyMap())
        if (o["ok"].strictBool() == false) throw IllegalStateException(o["message"].trimmedText() ?: o["error"].trimmedText() ?: "The gateway couldn’t start that.")
        return o["name"].trimmedText() ?: action.actionName
    }

    /** Recent Logs: `GET /api/logs?file=agent&lines=200[&level=ERROR|WARNING]`, oldest first as the gateway writes them. */
    suspend fun logs(level: LogLevel = LogLevel.ALL, lines: Int = 200): List<String> =
        LogLines.parse(http.json("GET", "/api/logs", LogLines.query(level, lines), timeoutS = 30))

    suspend fun actionStatus(name: String, lines: Int = 200): ActionStatus? {
        val a = http.request("GET", "/api/actions/${net.sitekings.hermeshq.pages.PagesRest.segment(name)}/status", listOf("lines" to "$lines"), timeoutS = 20)
        if (a.status == 404) return null
        if (!a.ok) throw net.sitekings.hermeshq.net.GatewayError("http-${a.status}", "Gateway HTTP ${a.status}", a.status, a.body)
        return ActionStatus.from(a.json())
    }
}

enum class MaintenanceAction(val title: String, val path: String, val sendsBody: Boolean, val hint: String?, val output: String) {
    RESTART("Restart Gateway", "/api/gateway/restart", false, null, "Restart"),
    UPDATE("Update Hermes", "/api/hermes/update", false, null, "Update"),
    DOCTOR("Run Doctor", "/api/ops/doctor", true, "Health-check the install, config, and providers", "Doctor"),
    AUDIT("Security Audit", "/api/ops/security-audit", false, "Scan config and skills for risky settings", "Security Audit"),
    BACKUP("Create Backup", "/api/ops/backup", true, "Zip config, memories, skills, and sessions on the computer running Hermes", "Backup");

    val actionName: String get() = when (this) {
        RESTART -> "gateway-restart"; UPDATE -> "hermes-update"; DOCTOR -> "doctor"; AUDIT -> "security-audit"; BACKUP -> "backup"
    }
}

/** Recent Logs' level menu (upstream `LogLevelFilter`): `level=` is a minimum, so Warnings lists errors too. */
enum class LogLevel(val title: String, val query: String?) { ALL("All", null), ERRORS("Errors", "ERROR"), WARNINGS("Warnings", "WARNING") }

/** The gateway's log lines (upstream `LogLines`). */
object LogLines {
    enum class Level { ERROR, WARNING }

    fun query(level: LogLevel, lines: Int = 200): List<Pair<String, String>> =
        listOf("file" to "agent", "lines" to "$lines") + listOfNotNull(level.query?.let { "level" to it })

    /** `{"file","lines":[…]}`: each line without its line ending; anything that is not text is skipped. */
    fun parse(e: JsonElement?): List<String> = ((e as? JsonObject)?.get("lines") as? JsonArray)?.mapNotNull { v ->
        (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.trimEnd('\n', '\r')
    } ?: emptyList()

    /** The level stamped on a line ("2026-10-13 09:15:02,123 ERROR gateway.run: …"), read from its first words. */
    fun level(line: String): Level? {
        for (word in line.take(60).split(' ').filter { it.isNotEmpty() }.take(4)) {
            when (word) {
                "ERROR", "CRITICAL", "[ERROR]", "[CRITICAL]" -> return Level.ERROR
                "WARNING", "WARN", "[WARNING]", "[WARN]" -> return Level.WARNING
            }
        }
        return null
    }
}
