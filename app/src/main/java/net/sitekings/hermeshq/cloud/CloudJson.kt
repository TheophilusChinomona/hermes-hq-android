package net.sitekings.hermeshq.cloud

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import net.sitekings.hermeshq.net.HermesJson

// Loose readers for Nous Portal's answers, as the iPhone's JSONValue reads them: a string is only a string, a number
// only a number, a flag only true or false. Portal's agent rows aren't documented, so every field is optional.

internal operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
internal operator fun JsonElement?.get(index: Int): JsonElement? = (this as? JsonArray)?.getOrNull(index)

internal val JsonElement?.isNull: Boolean get() = this == null || this is JsonNull
internal val JsonElement?.objOrNull: JsonObject? get() = this as? JsonObject
internal val JsonElement?.arrOrNull: JsonArray? get() = this as? JsonArray

/** A string value, as written. */
internal val JsonElement?.string: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** A string value with its spaces trimmed; null when empty (RosterText.trimmed). */
internal val JsonElement?.trimmed: String? get() = string?.trim()?.takeIf { it.isNotEmpty() }

/** A number value (never a quoted one). */
internal val JsonElement?.number: Double? get() = (this as? JsonPrimitive)?.takeIf { !it.isString && it !is JsonNull }?.doubleOrNull

internal val JsonElement?.int: Int? get() = number?.takeIf { it.isFinite() && kotlin.math.abs(it) < 2.1e9 }?.toInt()

internal val JsonElement?.bool: Boolean? get() = (this as? JsonPrimitive)?.takeIf { !it.isString && it !is JsonNull }?.booleanOrNull

/** Parses [text] as JSON, or null. */
internal fun parseJson(text: String): JsonElement? = runCatching { HermesJson.parseToJsonElement(text) }.getOrNull()
