package net.sitekings.hermeshq.sync

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.util.Base64

/**
 * [sync] A setting's value as the synced documents carry it (upstream `SyncedDefaultsValue`): one tag per value, so the
 * type survives the trip — `{"b": true}`, `{"n": 18}`, `{"s": "dark"}`, `{"d": "<base64>"}` (bytes, the iPhone's Data),
 * `{"t": <seconds>}` (a date), `{"a": [...]}` and `{"o": {...}}`. Every number is kept in one form ([canon]) so a value read
 * here and the same value from another device compare equal.
 */
object SyncedValue {
    fun bool(on: Boolean): JsonObject = tag("b", JsonPrimitive(on))
    fun number(value: Double): JsonObject = tag("n", num(value))
    fun string(text: String): JsonObject = tag("s", JsonPrimitive(text))
    fun data(bytes: ByteArray): JsonObject = tag("d", JsonPrimitive(Base64.getEncoder().encodeToString(bytes)))

    private fun tag(t: String, v: JsonElement) = JsonObject(mapOf(t to v))

    /** A number as every side writes it: whole numbers without a fraction. */
    fun num(value: Double): JsonPrimitive =
        if (value.isFinite() && value == Math.rint(value) && kotlin.math.abs(value) < 1e15) JsonPrimitive(value.toLong()) else JsonPrimitive(value)

    /** The one tag and its value, or null when [e] isn't a tagged value. */
    fun untag(e: JsonElement?): Pair<String, JsonElement>? {
        val o = e as? JsonObject ?: return null
        if (o.size != 1) return null
        val (k, v) = o.entries.first()
        return k to v
    }

    fun boolOf(e: JsonElement?): Boolean? = untag(e)?.takeIf { it.first == "b" }?.second?.let { (it as? JsonPrimitive)?.booleanOrNull }
    fun numberOf(e: JsonElement?): Double? = untag(e)?.takeIf { it.first == "n" }?.second?.let { (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.doubleOrNull }
    fun stringOf(e: JsonElement?): String? = untag(e)?.takeIf { it.first == "s" }?.second?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
    fun dataOf(e: JsonElement?): ByteArray? = untag(e)?.takeIf { it.first == "d" }?.second
        ?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
        ?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }

    /** Plain JSON (a stored dictionary or list) as a tagged tree. Null: a JSON null, which no setting holds. */
    fun tree(plain: JsonElement): JsonElement? = when (plain) {
        is JsonNull -> null
        is JsonPrimitive -> when {
            plain.isString -> string(plain.content)
            plain.booleanOrNull != null -> bool(plain.booleanOrNull!!)
            else -> plain.doubleOrNull?.let(::number)
        }
        is JsonArray -> plain.map { tree(it) ?: return null }.let { tag("a", JsonArray(it)) }
        is JsonObject -> plain.mapValues { (_, v) -> tree(v) ?: return null }.let { tag("o", JsonObject(it)) }
    }

    /** A tagged tree as plain JSON, or null when it isn't one (bytes and dates have no plain form). */
    fun plain(tagged: JsonElement?): JsonElement? {
        val (t, v) = untag(tagged) ?: return null
        return when (t) {
            "b" -> (v as? JsonPrimitive)?.booleanOrNull?.let(::JsonPrimitive)
            "n" -> (v as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.let(::num)
            "s" -> (v as? JsonPrimitive)?.takeIf { it.isString }
            "a" -> (v as? JsonArray)?.map { plain(it) ?: return null }?.let(::JsonArray)
            "o" -> (v as? JsonObject)?.mapValues { (_, item) -> plain(item) ?: return null }?.let(::JsonObject)
            else -> null
        }
    }

    /** [e] with every number in its one form (a document read from the gateway, before it is compared). */
    fun canon(e: JsonElement): JsonElement = when (e) {
        is JsonNull -> e
        is JsonPrimitive -> if (e.isString || e.booleanOrNull != null) e else e.doubleOrNull?.let(::num) ?: e
        is JsonArray -> JsonArray(e.map(::canon))
        is JsonObject -> JsonObject(e.mapValues { (_, v) -> canon(v) })
    }
}
