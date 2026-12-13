package net.sitekings.hermeshq.settings

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str

/** One field of `GET /api/config/schema` → `fields` (upstream `ConfigFieldSchema`). */
data class FieldSchema(
    val kind: Kind?,
    val description: String? = null,
    val options: List<String>? = null,
) {
    enum class Kind { BOOLEAN, LIST, NUMBER, SELECT, STRING, TEXT }

    companion object {
        fun from(o: JsonObject): FieldSchema = FieldSchema(
            kind = when (o.str("type")) {
                "boolean" -> Kind.BOOLEAN; "list" -> Kind.LIST; "number" -> Kind.NUMBER
                "select" -> Kind.SELECT; "string" -> Kind.STRING; "text" -> Kind.TEXT
                else -> null
            },
            description = o.str("description"),
            options = (o["options"] as? JsonArray)?.map { configText(it) },
        )

        /** The schema's answer: `{fields: {key: schema}}` (a bare map is accepted too). */
        fun fields(response: JsonElement?): Map<String, FieldSchema> {
            val map = response.asObj()?.obj("fields") ?: response.asObj() ?: return emptyMap()
            return map.mapNotNull { (k, v) -> v.asObj()?.let { k to from(it) } }.toMap()
        }

        /** What the web infers for a key the schema omits but the record has. */
        fun inferred(value: JsonElement): FieldSchema = when {
            value is JsonArray -> FieldSchema(Kind.LIST)
            value is JsonPrimitive && !value.isString && value.content in setOf("true", "false") -> FieldSchema(Kind.BOOLEAN)
            value is JsonPrimitive && !value.isString && value.content.toDoubleOrNull() != null -> FieldSchema(Kind.NUMBER)
            else -> FieldSchema(Kind.STRING)
        }
    }
}

/** How a field is drawn. */
sealed class FieldControl {
    data object Toggle : FieldControl()
    data class Choice(val options: List<String>) : FieldControl()
    data object Number : FieldControl()
    data object Text : FieldControl()
    /** A long string (a persona, a prompt): its own editor. */
    data object LongText : FieldControl()
    /** Comma-separated in one field. */
    data object ListField : FieldControl()
}

/** One row a config page draws. */
data class ConfigField(
    val key: String,
    val label: String,
    val description: String?,
    val control: FieldControl,
    val value: JsonElement?,
    val defaultValue: JsonElement?,
) {
    val canReset: Boolean get() = defaultValue != null && !ConfigPath.same(value, defaultValue)
}

/** Labels, help and choice lists, worded as upstream `HermesKit/Settings/ConfigCopy.swift` words them. */
object ConfigCopy {
    val reasoningEfforts = listOf("none", "minimal", "low", "medium", "high", "xhigh", "max", "ultra")

    val labels = mapOf(
        "toolsets" to "Tool Groups Bots Can Use",
        "timezone" to "Time Zone",
        "display.personality" to "Personality",
        "display.show_reasoning" to "Reasoning Blocks",
        "agent.max_turns" to "Max Agent Steps",
        "agent.api_max_retries" to "API Retries",
        "agent.service_tier" to "Fast Mode",
        "agent.tool_use_enforcement" to "Make Models Use Tools",
        "agent.reasoning_effort" to "Reasoning Effort",
        "agent.clarify_timeout" to "Question Timeout",
        "approvals.mode" to "Approval Mode",
        "approvals.timeout" to "Approval Timeout",
        "approvals.mcp_reload_confirm" to "Ask Before Reloading Connectors",
        "command_allowlist" to "Command Allowlist",
        "security.redact_secrets" to "Redact Secrets",
        "security.allow_private_urls" to "Web Tools Open Private Addresses",
        "checkpoints.enabled" to "File Checkpoints",
        "memory.memory_enabled" to "Save Memories",
        "memory.user_profile_enabled" to "User Profile",
        "memory.memory_char_limit" to "Memory Budget",
        "memory.user_char_limit" to "Profile Budget",
        "memory.provider" to "Memory Provider",
    )

    val descriptions = mapOf(
        "toolsets" to "Groups of tools, like web search, files and the terminal, that bots can use.",
        "display.personality" to "Default assistant style for new chats.",
        "display.show_reasoning" to "Show reasoning sections when the model provides them.",
        "agent.max_turns" to "The most tool-calling steps Hermes takes before it stops a run.",
        "agent.reasoning_effort" to "How hard the model thinks before it answers, for models that support it.",
        "agent.service_tier" to "Answers sooner on providers that offer it, and may cost more.",
        "agent.tool_use_enforcement" to "Push models to call tools instead of describing what they would do.",
        "agent.clarify_timeout" to "How long the bot waits for your answers to its questions before it moves on. 0 waits until you answer.",
        "approvals.mode" to "How Hermes handles commands that need your approval.",
        "approvals.timeout" to "How long approval prompts wait before timing out.",
        "security.redact_secrets" to "Hide detected secrets from what the model sees, when possible.",
        "security.allow_private_urls" to "Lets web tools reach addresses on your own network, like localhost.",
        "checkpoints.enabled" to "Create rollback snapshots before file edits.",
        "memory.memory_enabled" to "Save lasting memories that can help future chats.",
        "memory.user_profile_enabled" to "Keep a compact profile of your preferences.",
        "memory.memory_char_limit" to "How much Hermes’s saved memories can hold.",
        "memory.user_char_limit" to "How much your profile can hold.",
    )

    val enumOptions = mapOf(
        "agent.service_tier" to listOf("normal", "fast"),
        "agent.reasoning_effort" to reasoningEfforts,
        "approvals.mode" to listOf("manual", "smart", "off"),
    )

    val optionLabels = mapOf(
        "agent.tool_use_enforcement" to mapOf("auto" to "Auto (Recommended)", "true" to "Every Model", "false" to "Never"),
        "agent.reasoning_effort" to mapOf("none" to "Off", "xhigh" to "Extra High"),
        "agent.service_tier" to mapOf("normal" to "Off", "fast" to "On"),
    )

    /** A choice's second line where upstream gives one (`ModelPanelModel.approvalModes`). */
    val optionLines = mapOf(
        "approvals.mode" to mapOf(
            "manual" to "Ask before actions that require approval",
            "smart" to "Automatically assess actions and ask when needed",
            "off" to "Run without approval prompts",
        ),
    )

    val listNouns = mapOf(
        "toolsets" to ("toolset" to "toolsets"),
        "command_allowlist" to ("command" to "commands"),
    )

    val builtinPersonalities = listOf(
        "helpful", "concise", "technical", "creative", "teacher", "kawaii", "catgirl", "pirate",
        "shakespeare", "surfer", "noir", "uwu", "philosopher", "hype",
    )

    /** `agent.reasoning_effort` as its picker shows it (`false`/`disabled` read as Off; unset as Medium). */
    fun reasoningEffort(value: JsonElement?): String {
        val raw = configText(value).trim().lowercase()
        if (raw == "false" || raw == "disabled") return "none"
        return raw.ifEmpty { "medium" }
    }
}

/** A Settings page over the config record: its title and the keys it lists, in order. */
data class ConfigPage(val id: String, val title: String, val keys: List<String>)

object ConfigRenderer {
    fun fields(page: ConfigPage, schema: Map<String, FieldSchema>, config: JsonElement?, defaults: JsonElement?): List<ConfigField> =
        page.keys.mapNotNull { field(it, schema, config, defaults) }

    /** A key shows when the schema describes it or the record has it. */
    fun field(key: String, schema: Map<String, FieldSchema>, config: JsonElement?, defaults: JsonElement?): ConfigField? {
        val value = ConfigPath.get(config, key)
        val s = schema[key] ?: value?.let { FieldSchema.inferred(it) } ?: return null
        val label = ConfigCopy.labels[key] ?: pretty(key.substringAfterLast('.'))
        return ConfigField(
            key = key, label = label, description = description(key, s, label),
            control = control(key, s, value, config), value = value,
            defaultValue = defaults?.let { ConfigPath.get(it, key) },
        )
    }

    fun description(key: String, schema: FieldSchema, label: String): String? {
        val raw = (ConfigCopy.descriptions[key] ?: schema.description ?: "").trim()
        val normal = normalized(raw)
        return raw.takeIf { it.isNotEmpty() && normal != normalized(label) && normal != normalized(key) }
    }

    fun control(key: String, schema: FieldSchema, value: JsonElement?, config: JsonElement?): FieldControl {
        if (schema.kind == FieldSchema.Kind.BOOLEAN) return FieldControl.Toggle
        options(key, schema, value, config)?.let { return FieldControl.Choice(it) }
        if (schema.kind == FieldSchema.Kind.NUMBER) return FieldControl.Number
        if (schema.kind == FieldSchema.Kind.LIST) return FieldControl.ListField
        if (schema.kind == FieldSchema.Kind.TEXT || configText(value).length > 100) return FieldControl.LongText
        return FieldControl.Text
    }

    /** Known choices, then the schema's own for a select. The current value is always kept as a choice. */
    fun options(key: String, schema: FieldSchema, value: JsonElement?, config: JsonElement?): List<String>? {
        var options: List<String>? = when {
            key == "display.personality" -> personalityOptions(config)
            ConfigCopy.enumOptions.containsKey(key) -> ConfigCopy.enumOptions.getValue(key)
            schema.kind == FieldSchema.Kind.SELECT -> schema.options
            else -> null
        }
        if (key == "agent.tool_use_enforcement" && options == null) options = listOf("auto", "true", "false")
        val list = options?.toMutableList() ?: return null
        val current = if (key == "agent.reasoning_effort") ConfigCopy.reasoningEffort(value) else configText(value)
        if (current.isNotEmpty() && current !in list) list += current
        return list
    }

    fun personalityOptions(config: JsonElement?): List<String> {
        val names = (listOf("") + ConfigCopy.builtinPersonalities).toMutableList()
        for (key in listOf("personalities", "agent.personalities")) {
            val defined = (ConfigPath.get(config, key) as? JsonObject)?.keys?.sorted() ?: continue
            for (name in defined) {
                val folded = name.trim().lowercase()
                if (folded.isNotEmpty() && folded !in setOf("none", "default", "neutral") && folded !in names) names += folded
            }
        }
        return names
    }

    /** How a choice reads in its picker. */
    fun optionLabel(key: String, option: String): String {
        if (option.isEmpty()) return when (key) {
            "display.personality" -> "None"
            "memory.provider" -> "Built-in Only"
            "timezone" -> "System Default"
            else -> "None"
        }
        ConfigCopy.optionLabels[key]?.get(option)?.let { return it }
        if (key == "timezone") return timeZoneLabel(option)
        return pretty(option)
    }

    /** "America/New_York" → "New York (America)"; "Etc/UTC" → "UTC". The value written stays the id. */
    fun timeZoneLabel(id: String): String {
        val parts = id.split('/').map { it.replace('_', ' ') }
        if (parts.size < 2) return id.replace('_', ' ')
        return if (parts[0] == "Etc") parts.last() else "${parts.last()} (${parts[0]})"
    }

    /** The value a picked choice writes: `tool_use_enforcement`'s true/false are booleans, numbers stay numbers. */
    fun choiceValue(key: String, option: String, current: JsonElement?): JsonElement {
        if (key == "agent.tool_use_enforcement" && (option == "true" || option == "false")) return JsonPrimitive(option == "true")
        if (current is JsonPrimitive && !current.isString && current.content.toDoubleOrNull() != null) {
            option.toDoubleOrNull()?.let { return number(it) }
        }
        return JsonPrimitive(option)
    }

    /** A typed number (empty means 0, as the web's field does); null while it isn't a number. */
    fun numberValue(text: String): JsonElement? {
        val t = text.trim()
        if (t.isEmpty()) return JsonPrimitive(0)
        val n = t.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
        return number(n)
    }

    private fun number(n: Double): JsonPrimitive = if (n == Math.rint(n) && kotlin.math.abs(n) < 1e15) JsonPrimitive(n.toLong()) else JsonPrimitive(n)

    /** A comma-separated list. */
    fun listValue(text: String): JsonElement =
        JsonArray(text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { JsonPrimitive(it) })

    /** The summary a row shows for a value (pickers' labels, On/Off, counts). */
    fun summary(field: ConfigField): String = when (field.control) {
        FieldControl.Toggle -> if (field.value.asBoolOrNull() == true) "On" else "Off"
        is FieldControl.Choice -> optionLabel(field.key, if (field.key == "agent.reasoning_effort") ConfigCopy.reasoningEffort(field.value) else configText(field.value))
        FieldControl.ListField -> {
            val count = (field.value as? JsonArray)?.size ?: 0
            val noun = ConfigCopy.listNouns[field.key] ?: ("item" to "items")
            if (count == 0) "None" else "$count ${if (count == 1) noun.first else noun.second}"
        }
        else -> configText(field.value).ifEmpty { "Not Set" }
    }

    /** `display.show_reasoning` → "Show Reasoning" (snake and dashes to Title Case). */
    fun pretty(raw: String): String = raw.split('_', '-', ' ').filter { it.isNotEmpty() }
        .joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }

    private fun normalized(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
}

/** A string value from an object key, trimmed; null when blank. */
internal fun JsonObject.trimmed(key: String): String? = this[key].asStr()?.trim()?.takeIf { it.isNotEmpty() }
