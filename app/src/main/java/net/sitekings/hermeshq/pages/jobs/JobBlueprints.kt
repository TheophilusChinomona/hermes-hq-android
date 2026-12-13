package net.sitekings.hermeshq.pages.jobs

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.RpcException

/** One field a blueprint asks for (upstream HermesKit/Pages/JobBlueprints.swift `BlueprintField`). */
data class BlueprintField(
    val name: String,
    val type: String = "text",
    val label: String = "",
    val defaultValue: String? = null,
    val options: List<String> = emptyList(),
    val optional: Boolean = false,
    val help: String = "",
) {
    /** The row's label: the field's own, else its name in words. */
    val title: String get() = label.ifEmpty { JobWords.titleCase(name) }

    companion object {
        fun from(json: JsonElement?): BlueprintField? {
            val o = json as? JsonObject ?: return null
            val name = o["name"].pgString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return BlueprintField(
                name = name,
                type = o["type"].jsonString()?.trim()?.lowercase() ?: "text",
                label = o["label"].pgString()?.trim().orEmpty(),
                defaultValue = o["default"].pgString(),
                options = (o["options"] as? JsonArray)?.mapNotNull { it.pgString() }.orEmpty(),
                optional = o["optional"].jsonBool() ?: false,
                help = o["help"].pgString().orEmpty(),
            )
        }
    }
}

/** A job template from the gateway's catalog (`GET /api/cron/blueprints`), decoded leniently. */
data class Blueprint(
    val key: String,
    val title: String,
    val description: String = "",
    val category: String = "",
    val fields: List<BlueprintField> = emptyList(),
    /** Server-computed first values (Hermes v1.0.0 `prefill`). */
    val prefill: Map<String, String>? = null,
) {
    companion object {
        fun from(json: JsonElement?): Blueprint? {
            val o = json as? JsonObject ?: return null
            val key = o["key"].pgString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val seen = HashSet<String>()
            val prefill = (o["prefill"] as? JsonObject)?.mapNotNull { (k, v) -> v.pgString()?.let { k to it } }?.toMap()?.takeIf { it.isNotEmpty() }
            return Blueprint(
                key = key,
                title = o["title"].pgString()?.trim()?.takeIf { it.isNotEmpty() } ?: JobWords.titleCase(key),
                description = o["description"].pgString()?.trim().orEmpty(),
                category = o["category"].pgString().orEmpty(),
                fields = (o["fields"] as? JsonArray)?.mapNotNull(BlueprintField::from)?.filter { seen.add(it.name) }.orEmpty(),
                prefill = prefill,
            )
        }

        fun list(json: JsonElement?): List<Blueprint> {
            val rows = ((json as? JsonObject)?.get("blueprints") as? JsonArray) ?: (json as? JsonArray) ?: return emptyList()
            val seen = HashSet<String>()
            return rows.mapNotNull(::from).filter { seen.add(it.key) }
        }
    }
}

/** The rules for asking a blueprint's fields (upstream `JobBlueprints`). */
object JobBlueprints {
    const val DELIVER_FIELD = "deliver"

    enum class Control { TIME, CHOICE, DELIVER, TEXT }

    fun control(field: BlueprintField): Control = when {
        field.name == DELIVER_FIELD -> Control.DELIVER
        field.type == "time" -> Control.TIME
        // A choice field the catalog gave no choices is asked as text (never an empty menu).
        field.type == "enum" || field.type == "weekdays" -> if (field.options.isEmpty()) Control.TEXT else Control.CHOICE
        else -> Control.TEXT
    }

    private val exampleDefault = Regex("^(?:an?|two or three|one or two|some)\\s.*(?:\\sor\\s|,)", RegexOption.IGNORE_CASE)

    /** A text default that describes what to type ("a product URL or exact listing description"). */
    fun isExampleDefault(field: BlueprintField) = field.type == "text" && exampleDefault.containsMatchIn((field.defaultValue ?: "").trim())

    /**
     * The form's first values: the server's `prefill` when sent, else each field's default — except the deliver slot's
     * '' or 'origin' (a phone is not a chat a job can come from) → 'local', and an example default → ''.
     */
    fun initialValues(b: Blueprint): Map<String, String> = b.fields.associate { f ->
        val seeded = b.prefill?.get(f.name) ?: f.defaultValue ?: ""
        f.name to when {
            f.name == DELIVER_FIELD && (seeded.isEmpty() || seeded == "origin") -> JobDelivery.FALLBACK
            b.prefill?.containsKey(f.name) != true && isExampleDefault(f) -> ""
            else -> seeded
        }
    }

    private val weekdayWords = mapOf("everyday" to "Every day", "weekdays" to "Weekdays", "weekends" to "Weekends")

    /** A choice in words: "everyday" → "Every day", "sunday" → "Sunday", start hour "7" → "7 AM", "30" minutes → "Every 30 minutes". */
    fun optionLabel(field: BlueprintField, option: String): String {
        val v = option.trim()
        weekdayWords[v]?.let { return it }
        JobWords.days.firstOrNull { it.equals(v, ignoreCase = true) }?.let { return it }
        val n = v.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull()
        if (n != null) {
            if (field.name.endsWith("_hour") && n <= 23) return "${if (n % 12 == 0) 12 else n % 12} ${if (n < 12) "AM" else "PM"}"
            if (Regex("^interval_(?:min|minutes)$").matches(field.name)) return if (n == 60) "Every hour" else "Every $n minutes"
            if (Regex("^interval_(?:h|hours)$").matches(field.name)) return when (n) { 1 -> "Every hour"; 24 -> "Once a day"; else -> "Every $n hours" }
            return v
        }
        return v.replaceFirstChar { it.uppercase() }
    }

    /** The hint under a field: a time follows the gateway computer's clock; "(24h)" is dropped; none for text or deliver. */
    fun fieldHelp(field: BlueprintField): String? {
        if (field.name == DELIVER_FIELD) return null
        if (field.type == "time") return JobSchedule.CLOCK_NOTE
        if (control(field) == Control.TEXT) return null
        return field.help.replace(Regex("\\s*\\(24h\\)", RegexOption.IGNORE_CASE), "").trim().ifEmpty { null }?.replaceFirstChar { it.uppercase() }
    }

    /** A text field's placeholder: its help, else its label. */
    fun placeholder(field: BlueprintField) = field.help.trim().ifEmpty { null }?.replaceFirstChar { it.uppercase() } ?: field.title

    /** "422: missing required value: time" → "missing required value: time". */
    fun cleanFieldError(message: String) = message.replaceFirst(Regex("^\\d+:\\s*"), "")

    /** The field a gateway refusal names. */
    fun fieldNamed(error: String, b: Blueprint): String? {
        val names = b.fields.map { it.name }
        Regex("missing required value:\\s*([\\w-]+)").find(error)?.groupValues?.get(1)?.takeIf { it in names }?.let { return it }
        Regex("^([\\w-]+)=").find(error)?.groupValues?.get(1)?.takeIf { it in names }?.let { return it }
        if (Regex("invalid time|a time is required", RegexOption.IGNORE_CASE).containsMatchIn(error)) return b.fields.firstOrNull { it.type == "time" }?.name
        if (Regex("unknown recurrence", RegexOption.IGNORE_CASE).containsMatchIn(error) && "recurrence" in names) return "recurrence"
        if (Regex("unknown day", RegexOption.IGNORE_CASE).containsMatchIn(error) && "day" in names) return "day"
        return null
    }

    /** "08:15" → (8, 15); null for anything that is not a 24 h time. */
    fun time(value: String): Pair<Int, Int>? {
        val m = Regex("^(\\d{1,2}):(\\d{2})").find(value.trim()) ?: return null
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) h to min else null
    }

    fun timeValue(hour: Int, minute: Int) = "%02d:%02d".format(hour, minute)

    /** A non-optional field is still blank (Create waits). */
    fun isIncomplete(b: Blueprint, values: Map<String, String>) = b.fields.any { !it.optional && values[it.name].orEmpty().isBlank() }

    /** What is sent: every field, an optional blank one left out, the deliver slot never '' or 'origin'. */
    fun values(b: Blueprint, slots: Map<String, String>): Map<String, String> = buildMap {
        for (f in b.fields) {
            var v = slots[f.name].orEmpty().trim()
            if (f.name == DELIVER_FIELD && (v.isEmpty() || v == "origin")) v = JobDelivery.FALLBACK
            if (v.isEmpty() && f.optional) continue
            put(f.name, v)
        }
    }

    /** Title and description contain the words (the list's Blueprints follow the Jobs search). */
    fun matches(b: Blueprint, words: String) = words.isEmpty() || b.title.lowercase().contains(words) || b.description.lowercase().contains(words)
}

/** One delivery in the Cron Inbox (`inbox.list`, upstream HermesKit/Pages/CronInbox.swift). */
data class InboxItem(
    val sessionId: String,
    val jobId: String?,
    val jobName: String,
    val deliveredAt: Double?,
    val preview: String,
    val unread: Boolean,
    val running: Boolean,
    val profile: String? = null,
) {
    companion object {
        fun from(json: JsonElement?): InboxItem? {
            val o = json as? JsonObject ?: return null
            val sid = o["session_id"].pgString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val jobId = o["job_id"].pgString()?.trim()?.takeIf { it.isNotEmpty() }
            return InboxItem(
                sessionId = sid, jobId = jobId,
                jobName = o["job_name"].pgString()?.trim()?.takeIf { it.isNotEmpty() } ?: jobId?.let(JobWords::titleCase) ?: "Scheduled Job",
                deliveredAt = o["delivered_at"].pgSeconds(),
                preview = o["preview"].pgString()?.trim().orEmpty(),
                unread = o["unread"].jsonBool() ?: false,
                running = o["running"].jsonBool() ?: false,
                profile = o["profile"].pgString()?.trim()?.takeIf { it.isNotEmpty() },
            )
        }
    }
}

data class InboxPage(val items: List<InboxItem>, val unreadCount: Int) {
    companion object {
        fun read(json: JsonElement?): InboxPage {
            val o = json as? JsonObject
            val items = (o?.get("items") as? JsonArray)?.mapNotNull(InboxItem::from).orEmpty()
            return InboxPage(items, o?.get("unread_count").jsonInt() ?: items.count { it.unread })
        }
    }
}

/**
 * The Cron Inbox's calls (JSON-RPC `inbox.list` / `inbox.read`). A gateway without them (-32601) is [unsupported]:
 * the Inbox button stays hidden.
 */
class CronInboxApi(private val conn: GatewayConnection) {
    /** null when the gateway has no Cron Inbox. */
    suspend fun list(profile: String?): InboxPage? = try {
        InboxPage.read(conn.call("inbox.list", buildJsonObject { put("limit", 200); profile?.let { put("profile", it) } }))
    } catch (e: RpcException) {
        if (e.code == -32601) null else throw e
    }

    /** Marks one delivery read or unread; the answer's `unread`. */
    suspend fun setRead(sessionId: String, read: Boolean, profile: String?): Boolean {
        val r = conn.call("inbox.read", buildJsonObject { put("session_id", sessionId); put("read", read); profile?.let { put("profile", it) } })
        return (r as? JsonObject)?.get("unread").jsonBool() ?: !read
    }
}
