package net.sitekings.hermeshq.settings

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * The gateway's config record as Settings edits it (upstream `ConfigPath` in HermesKit/Settings/ConfigSchema.swift):
 * dotted paths, a sparse diff against the record as read (so a key another device changed is never sent back stale),
 * and the deep merge `PUT /api/config` applies.
 */
object ConfigPath {
    private val unsafe = setOf("__proto__", "constructor", "prototype")

    fun parts(path: String): List<String>? {
        val parts = path.split('.')
        return if (parts.all { it.isNotEmpty() && it !in unsafe }) parts else null
    }

    /** The value at a dotted path; null when any step is missing or not an object. */
    fun get(record: JsonElement?, path: String): JsonElement? {
        val parts = parts(path) ?: return null
        var current: JsonElement? = record
        for (part in parts) current = (current as? JsonObject)?.get(part) ?: return null
        return current
    }

    /** A copy of [record] with [value] at [path] (missing or non-object steps become objects). */
    fun set(record: JsonElement?, path: String, value: JsonElement): JsonElement {
        val parts = parts(path) ?: return record ?: JsonObject(emptyMap())
        return setIn((record as? JsonObject) ?: JsonObject(emptyMap()), parts, value)
    }

    private fun setIn(obj: JsonObject, parts: List<String>, value: JsonElement): JsonObject {
        val first = parts.first()
        val copy = obj.toMutableMap()
        copy[first] = if (parts.size == 1) value else setIn((obj[first] as? JsonObject) ?: JsonObject(emptyMap()), parts.drop(1), value)
        return JsonObject(copy)
    }

    /** Only the branches of [next] that differ from [base] (objects key by key, arrays and scalars whole). */
    fun diff(base: JsonElement?, next: JsonElement?): JsonObject {
        val baseObj = (base as? JsonObject) ?: JsonObject(emptyMap())
        val patch = LinkedHashMap<String, JsonElement>()
        for ((key, nextValue) in (next as? JsonObject) ?: return JsonObject(emptyMap())) {
            val baseValue = baseObj[key]
            if (baseValue is JsonObject && nextValue is JsonObject) {
                val nested = diff(baseValue, nextValue)
                if (nested.isNotEmpty()) patch[key] = nested
            } else if (baseValue == null) {
                if (nextValue !is JsonNull) patch[key] = nextValue
            } else if (!same(baseValue, nextValue)) {
                patch[key] = nextValue
            }
        }
        return JsonObject(patch)
    }

    /** Lays [patch] over [record] the way the gateway merges a PUT (objects merge, anything else replaces). */
    fun merge(record: JsonElement?, patch: JsonElement): JsonElement {
        val obj = record as? JsonObject ?: return patch
        val changes = patch as? JsonObject ?: return patch
        val out = obj.toMutableMap()
        for ((key, value) in changes) {
            val current = out[key]
            out[key] = if (current is JsonObject && value is JsonObject) merge(current, value) else value
        }
        return JsonObject(out)
    }

    /** Values compared as a page shows them: 1 and 1.0 alike, a missing value equal to null. */
    fun same(a: JsonElement?, b: JsonElement?): Boolean {
        val an = a ?: JsonNull
        val bn = b ?: JsonNull
        if (an is JsonNull || bn is JsonNull) return an is JsonNull && bn is JsonNull
        if (an is JsonPrimitive && bn is JsonPrimitive && !an.isString && !bn.isString) {
            val x = an.doubleOrNull
            val y = bn.doubleOrNull
            if (x != null && y != null) return x == y
        }
        return an == bn
    }

    /** Clearing a non-empty toolset list (an explicit `[]`) turns off most tools: the page confirms it first. */
    fun clearsToolsets(previous: JsonElement?, next: JsonElement?): Boolean =
        ((previous as? JsonArray)?.isNotEmpty() == true) && ((next as? JsonArray)?.isEmpty() == true)
}

/** A value as a field shows it (the web's `asText`). */
fun configText(value: JsonElement?): String = when (value) {
    null, JsonNull -> ""
    is JsonPrimitive -> {
        val d = if (value.isString) null else value.doubleOrNull
        when {
            value.isString -> value.content
            value.booleanOrNull != null -> value.content
            d != null && d == Math.rint(d) && kotlin.math.abs(d) < 1e15 -> d.toLong().toString()
            else -> value.contentOrNull ?: ""
        }
    }
    is JsonArray -> value.joinToString(", ") { configText(it) }
    is JsonObject -> value.toString()
}

fun JsonElement?.asBoolOrNull(): Boolean? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull
