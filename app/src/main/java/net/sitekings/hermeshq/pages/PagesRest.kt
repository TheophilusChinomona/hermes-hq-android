package net.sitekings.hermeshq.pages

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.str
import java.net.URLEncoder

/** Paths, values and error words the pages share (upstream `HermesKit/Pages/PagesWire.swift` `PagesREST`). */
object PagesRest {
    /** One path segment, percent-encoded like `encodeURIComponent` (a job id "job/1" → "job%2F1"). */
    fun segment(raw: String): String = URLEncoder.encode(raw, "UTF-8")
        .replace("+", "%20").replace("%21", "!").replace("%27", "'").replace("%28", "(").replace("%29", ")")
        .replace("%7E", "~")

    /** The HTTP status of a gateway refusal, or null for a transport failure. */
    fun status(e: Throwable): Int? = (e as? GatewayError)?.status

    /** `detail` of an HTTP error body (a string, or an object's `message`), else `error`; null when there is none. */
    fun detail(body: String?): String? {
        val text = body?.trim().orEmpty()
        if (text.isEmpty()) return null
        val value = runCatching { HermesJson.parseToJsonElement(text) }.getOrNull()
            ?: return if (text.startsWith("<") || text.length > 300) null else text
        val o = value as? JsonObject ?: return null
        when (val d = o["detail"]) {
            null, JsonNull -> {}
            is JsonPrimitive -> d.contentOrNull?.takeIf { it.isNotEmpty() }?.let { return it }
            is JsonObject -> d.str("message")?.takeIf { it.isNotEmpty() }?.let { return it }
            else -> {}
        }
        return o.str("error")?.takeIf { it.isNotEmpty() }
    }

    /** The reason in words: the gateway's own `detail`, else the transport's words. */
    fun reason(e: Throwable): String {
        val g = e as? GatewayError ?: return e.message ?: "Something went wrong."
        if (g.status != null) return detail(g.body) ?: "The gateway couldn’t do that."
        return g.friendly.ifEmpty { g.message ?: "Something went wrong." }
    }
}

/** A JSON value as text: strings as is, numbers without a trailing ".0", booleans as words (upstream `pgString`). */
fun JsonElement?.pgString(): String? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    if (p.isString) return p.content
    p.doubleOrNull?.let { n -> return if (n == Math.rint(n) && kotlin.math.abs(n) < 9.007e15) n.toLong().toString() else n.toString() }
    return p.contentOrNull
}

/** Seconds since the epoch from a number or numeric string; null when absent or not positive (upstream `pgSeconds`). */
fun JsonElement?.pgSeconds(): Double? {
    val p = this as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    val v = p.contentOrNull?.toDoubleOrNull() ?: return null
    return if (v.isFinite() && v > 0) v else null
}
