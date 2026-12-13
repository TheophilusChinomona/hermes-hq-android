package net.sitekings.hermeshq.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** One JSON configuration for the whole app: the gateway adds fields freely, so unknown keys are ignored. */
val HermesJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    isLenient = true
    coerceInputValues = true
}

/** A JSON-RPC error answered by the gateway (spec 01 §11.3). */
class RpcException(
    val code: Int?,
    override val message: String,
    val data: JsonElement? = null,
) : Exception(message)

/** The socket closed or timed out before an answer came. */
class RpcTransportException(message: String) : Exception(message)

/** A server → client notification (`method == "event"`, spec 01 §11.4). */
data class GatewayEvent(
    val type: String,
    val sessionId: String,
    val payload: JsonObject,
    val seq: Long?,
    val replayed: Boolean = false,
    /** [authority] The admission (queued or running prompt) a `message.*` frame belongs to (`params.admission_id`). */
    val admissionId: String? = null,
)

/** A server → client request the agent waits on (`id` is a string like `srq-…`, spec 01 §11.6). */
data class ServerRequest(
    val id: String,
    val method: String,
    val params: JsonObject,
    val replayed: Boolean = false,
) {
    val sessionId: String get() = params.str("session_id") ?: ""
}

// Small readers used across the wire code. They never throw on a shape the gateway didn't send.
fun JsonObject.str(key: String): String? = this[key].asStr()
fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }
fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toInt() }
fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()
fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.contentOrNull?.let {
    when (it) { "true" -> true; "false" -> false; else -> null }
}
fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
fun JsonObject.arr(key: String): kotlinx.serialization.json.JsonArray? = this[key] as? kotlinx.serialization.json.JsonArray
fun JsonElement?.asObj(): JsonObject? = this as? JsonObject
fun JsonElement?.asStr(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

/** Seconds since the epoch in the gateway's mixed formats (number seconds, number ms, or ISO text) → epoch millis. */
fun JsonElement?.asEpochMillis(): Long? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    p.contentOrNull?.toDoubleOrNull()?.let { n ->
        return if (n > 1e12) n.toLong() else (n * 1000).toLong()
    }
    val text = p.contentOrNull ?: return null
    return runCatching { java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { java.time.Instant.parse(text).toEpochMilli() }.getOrNull()
        ?: runCatching { java.time.LocalDateTime.parse(text).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }.getOrNull()
}

internal fun JsonObject.idElement(): JsonElement? = this["id"]?.takeIf { it !is JsonNull }
internal fun JsonElement.idString(): String? = jsonPrimitive.contentOrNull
