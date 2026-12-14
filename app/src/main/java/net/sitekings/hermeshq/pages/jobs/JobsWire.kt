package net.sitekings.hermeshq.pages.jobs

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.obj
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

// Wire shapes for the Jobs page (upstream docs/spec/1x-pages.md §3.1, HermesKit/Pages/PagesWire.swift). Decoded leniently:
// unknown keys ignored, every documented key optional.

/** A string, or a number written as one (`"chat_id": 100000001` → "100000001"); null for null/absent. */
internal fun JsonElement?.pgString(): String? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    if (p.isString) return p.content
    p.booleanOrNull?.let { return if (it) "true" else "false" }
    val n = p.doubleOrNull ?: return p.contentOrNull
    return if (n == Math.rint(n) && Math.abs(n) < 9.007e15) n.toLong().toString() else n.toString()
}

/** A JSON string only (numbers and bools are not strings here). */
internal fun JsonElement?.jsonString(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonElement?.jsonBool(): Boolean? = (this as? JsonPrimitive)?.takeIf { !it.isString && it !is JsonNull }?.booleanOrNull

internal fun JsonElement?.jsonDouble(): Double? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() }

internal fun JsonElement?.jsonInt(): Int? = jsonDouble()?.takeIf { it.isFinite() }?.toInt()

/** Seconds since the epoch from a number or numeric string; null when absent or not positive. */
internal fun JsonElement?.pgSeconds(): Double? = jsonDouble()?.takeIf { it.isFinite() && it > 0 }

internal fun String.pgTrim(): String = trim()

data class CronSchedule(
    val kind: String? = null,
    val expr: String? = null,
    val display: String? = null,
    val minutes: Double? = null,
    val runAt: String? = null,
) {
    companion object {
        fun from(json: JsonElement?): CronSchedule? {
            val o = json as? JsonObject ?: return null
            return CronSchedule(o["kind"].jsonString(), o["expr"].jsonString(), o["display"].jsonString(), o["minutes"].jsonDouble(), o["run_at"].jsonString())
        }
    }
}

data class CronOrigin(
    val platform: String? = null,
    val chatId: String? = null,
    val chatName: String? = null,
    val threadId: String? = null,
) {
    companion object {
        fun from(json: JsonElement?): CronOrigin? {
            val o = json as? JsonObject ?: return null
            return CronOrigin(o["platform"].pgString(), o["chat_id"].pgString(), o["chat_name"].pgString(), o["thread_id"].pgString())
        }
    }
}

data class CronJob(
    val id: String,
    val name: String? = null,
    val prompt: String? = null,
    val script: String? = null,
    val noAgent: Boolean = false,
    val schedule: CronSchedule? = null,
    val scheduleDisplay: String? = null,
    val enabled: Boolean? = null,
    val state: String? = null,
    val nextRunAt: String? = null,
    val lastRunAt: String? = null,
    val lastStatus: String? = null,
    val lastError: String? = null,
    val deliver: String? = null,
    val origin: CronOrigin? = null,
    val model: String? = null,
    val provider: String? = null,
    val profile: String? = null,
    val profileName: String? = null,
    val hermesHome: String? = null,
    /** The latest run attempt's status (`latest_execution`, Hermes 0.21+): claimed, running, completed, failed. */
    val latestRunStatus: String? = null,
    val latestRunClaimedAt: String? = null,
    /** [tile-models] The job's own `fallback_providers` (`[{provider, model}]`); null when the job doesn't say. */
    val fallbackProviders: JsonElement? = null,
) {
    /** The profile that owns the job: per-job calls name it. */
    val owner: String get() = profile?.takeIf { it.isNotEmpty() } ?: profileName?.takeIf { it.isNotEmpty() } ?: "default"

    /** `<profile>|<id>`: ids repeat across profiles. */
    val key: String get() = "$owner|$id"

    companion object {
        fun from(json: JsonElement?): CronJob? {
            val o = json as? JsonObject ?: return null
            val id = o["id"].pgString()?.takeIf { it.isNotEmpty() } ?: return null
            val latest = o.obj("latest_execution")
            return CronJob(
                id = id,
                name = o["name"].jsonString(),
                prompt = o["prompt"].jsonString(),
                script = o["script"].jsonString(),
                noAgent = o["no_agent"].jsonBool() ?: false,
                schedule = CronSchedule.from(o["schedule"]),
                scheduleDisplay = o["schedule_display"].jsonString(),
                enabled = o["enabled"].jsonBool(),
                state = o["state"].jsonString(),
                nextRunAt = o["next_run_at"].jsonString(),
                lastRunAt = o["last_run_at"].jsonString(),
                lastStatus = o["last_status"].jsonString(),
                lastError = o["last_error"].jsonString(),
                deliver = o["deliver"].jsonString(),
                origin = CronOrigin.from(o["origin"]),
                model = o["model"].jsonString(),
                provider = o["provider"].jsonString(),
                profile = o["profile"].jsonString(),
                profileName = o["profile_name"].jsonString(),
                hermesHome = o["hermes_home"].jsonString(),
                latestRunStatus = latest?.get("status").jsonString(),
                latestRunClaimedAt = latest?.get("claimed_at").jsonString(),
                fallbackProviders = o["fallback_providers"]?.takeIf { it is kotlinx.serialization.json.JsonArray },
            )
        }

        /** A bare array, or `{"jobs": [...]}`. */
        fun list(json: JsonElement?): List<CronJob> {
            val rows = (json as? JsonArray) ?: (json.asObj()?.get("jobs") as? JsonArray) ?: return emptyList()
            return rows.mapNotNull(::from)
        }
    }
}

/** One row of a job's run history (`GET /api/cron/jobs/<id>/runs`). */
data class CronRun(
    val id: String,
    val source: String? = null,
    val title: String? = null,
    val preview: String? = null,
    val messageCount: Int? = null,
    val startedAt: Double? = null,
    val lastActive: Double? = null,
    val endedAt: Double? = null,
    val isActive: Boolean = false,
    val profile: String? = null,
) {
    /** What tapping the row opens. */
    sealed class Opens {
        data object Chat : Opens()
        data class Document(val stem: String) : Opens()
        data object Nothing : Opens()
    }

    val opens: Opens get() {
        if (source != "cron_output") return Opens.Chat
        // cron_output:<job>:<stem> | cron_output:<job>:exec:<n> | cron_output:<job>:latest
        val parts = id.split(":")
        if (parts.size < 3 || parts[0] != "cron_output") return Opens.Nothing
        if (parts.size >= 4 && parts[2] == "exec") return Opens.Nothing
        val stem = parts.drop(2).joinToString(":")
        if (stem == "latest" || stem.isEmpty()) return Opens.Nothing
        return Opens.Document(stem)
    }

    companion object {
        fun from(json: JsonElement?): CronRun? {
            val o = json as? JsonObject ?: return null
            val id = o["id"].pgString()?.takeIf { it.isNotEmpty() } ?: return null
            return CronRun(
                id = id,
                source = o["source"].jsonString(),
                title = o["title"].jsonString(),
                preview = o["preview"].jsonString(),
                messageCount = o["message_count"].jsonInt(),
                startedAt = o["started_at"].pgSeconds(),
                lastActive = o["last_active"].pgSeconds(),
                endedAt = o["ended_at"].pgSeconds(),
                isActive = o["is_active"].jsonBool() ?: false,
                profile = o["profile"].jsonString(),
            )
        }

        fun list(json: JsonElement?): List<CronRun> {
            val rows = (json.asObj()?.get("runs") as? JsonArray) ?: (json as? JsonArray) ?: return emptyList()
            return rows.mapNotNull(::from)
        }
    }
}

/** One delivery target the gateway offers (`GET /api/cron/delivery-targets`). */
data class DeliveryTarget(
    val id: String,
    val name: String,
    /** A platform without a cron home channel is listed but cannot be chosen. */
    val homeTargetSet: Boolean = true,
    val homeEnvVar: String? = null,
) {
    companion object {
        fun from(json: JsonElement?): DeliveryTarget? {
            val o = json as? JsonObject ?: return null
            val id = o["id"].pgString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val set = when (val v = o["home_target_set"]) {
                is JsonPrimitive -> when {
                    v is JsonNull -> true
                    v.isString -> v.content.lowercase() !in setOf("false", "0", "no", "")
                    v.booleanOrNull != null -> v.booleanOrNull!!
                    v.doubleOrNull != null -> v.doubleOrNull != 0.0
                    else -> true
                }
                else -> true
            }
            return DeliveryTarget(id, o["name"].pgString()?.trim() ?: "", set, o["home_env_var"].jsonString())
        }

        /** `{"targets":[…]}` (or a bare list), duplicates by id dropped. */
        fun list(json: JsonElement?): List<DeliveryTarget> {
            val rows = (json.asObj()?.get("targets") as? JsonArray) ?: (json as? JsonArray) ?: return emptyList()
            val seen = HashSet<String>()
            return rows.mapNotNull(::from).filter { seen.add(it.id) }
        }
    }
}

data class JobModelChoice(val provider: String, val model: String)

/** A provider of `GET /api/model/options?explicit_only=1` the editor can offer: signed in, with models. */
data class JobModelProvider(val slug: String, val name: String, val models: List<String>) {
    companion object {
        fun list(json: JsonElement?): List<JobModelProvider> {
            val rows = json.asObj()?.get("providers") as? JsonArray ?: return emptyList()
            val seen = HashSet<String>()
            return rows.mapNotNull { row ->
                val o = row as? JsonObject ?: return@mapNotNull null
                val slug = o["slug"].pgString()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                if (!seen.add(slug)) return@mapNotNull null
                if (o["authenticated"].jsonBool() == false) return@mapNotNull null
                val names = HashSet<String>()
                val models = (o["models"] as? JsonArray ?: JsonArray(emptyList()))
                    .mapNotNull { it.jsonString()?.trim() }.filter { it.isNotEmpty() && names.add(it) }
                if (models.isEmpty()) return@mapNotNull null
                val name = o["name"].pgString()?.trim().orEmpty()
                JobModelProvider(slug, name.ifEmpty { slug }, models)
            }
        }
    }
}

/** The gateway's ISO times, read as JS `new Date(iso)` does. */
object PagesDate {
    private val iso = Regex("""^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2})(?::(\d{2})(?:\.(\d+))?)?)?\s*(Z|[+-]\d{2}:?\d{2})?$""")

    /**
     * With a zone ("-05:00", "Z", "+0530") that instant; without one, the wall clock in [zone] (date-only strings are
     * UTC midnight, as JS reads them). Null when unreadable.
     */
    fun parse(text: String?, zone: ZoneId = ZoneId.systemDefault()): Instant? {
        val t = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val g = iso.matchEntire(t)?.groupValues ?: return null
        val y = g[1].toIntOrNull() ?: return null
        val mo = g[2].toIntOrNull() ?: return null
        val d = g[3].toIntOrNull() ?: return null
        val h = g[4].toIntOrNull() ?: 0
        val mi = g[5].toIntOrNull() ?: 0
        val s = g[6].toIntOrNull() ?: 0
        if (mo !in 1..12 || d !in 1..31 || h >= 24 || mi >= 60 || s >= 61) return null
        val nanos = if (g[7].isEmpty()) 0L else ("0." + g[7]).toDoubleOrNull()?.let { (it * 1e9).toLong() } ?: 0L
        val local = runCatching { LocalDateTime.of(y, mo, d, h, mi, minOf(s, 59)) }.getOrNull() ?: return null
        val at = when {
            g[8].isNotEmpty() -> local.toInstant(ZoneOffset.ofTotalSeconds(offsetMinutes(g[8]) * 60))
            g[4].isEmpty() -> local.toInstant(ZoneOffset.UTC)
            else -> local.atZone(zone).toInstant()
        }
        return at.plusNanos(nanos)
    }

    /** "-05:00" → -300, "Z" → 0, "+0530" → 330. */
    fun offsetMinutes(zone: String): Int {
        if (zone == "Z") return 0
        val digits = zone.drop(1).replace(":", "")
        if (digits.length != 4) return 0
        val hh = digits.take(2).toIntOrNull() ?: return 0
        val mm = digits.takeLast(2).toIntOrNull() ?: return 0
        return (if (zone.startsWith("-")) -1 else 1) * (hh * 60 + mm)
    }
}
