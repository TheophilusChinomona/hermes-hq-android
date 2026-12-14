package net.sitekings.hermeshq.browser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str

/**
 * Browser Use Cloud on the computer (upstream `BrowserCloud`, browser add-on 3.9+): whether the person's API key is
 * saved (never the key itself: [keyHint] is "…" and its last four characters), "Use for All Bots" (3.10+), and the
 * bots the computer left as they were after switching it.
 */
data class BrowserCloud(val keySet: Boolean, val keyHint: String? = null, val all: Boolean = false, val skipped: List<String> = emptyList()) {
    companion object {
        const val SCHEMA = "hermes-hq-browser.cloud.v1"

        fun parse(value: JsonElement?): BrowserCloud? {
            val o = value.asObj() ?: return null
            if (o.str("schema") != SCHEMA) return null
            return BrowserCloud(
                keySet = o.bool("key_set") == true,
                keyHint = o.str("key_hint")?.take(8),
                all = o.bool("all") == true,
                skipped = (o.arr("skipped") ?: emptyList()).take(50).mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.take(60) },
            )
        }

        /** "otto" · "otto and ivy" · "otto, ivy and 2 more": the bots left as they were. */
        fun skippedLine(names: List<String>): String? {
            val first = names.firstOrNull() ?: return null
            val who = when (names.size) {
                1 -> first
                2 -> "$first and ${names[1]}"
                else -> "$first, ${names[1]} and ${names.size - 2} more"
            }
            val one = names.size == 1
            return "$who ${if (one) "was" else "were"} left as ${if (one) "it was" else "they were"}: " +
                "${if (one) "its" else "their"} browser tools or the browser add‑on are turned off."
        }
    }
}

/** What the browser add-on's `/health` says about Browser Use Cloud (upstream `BrowserHealth.offersCloud…`). */
object BrowserCloudHealth {
    fun offersCloud(health: JsonElement?): Boolean = health.asObj()?.obj("features")?.bool("cloud") == true
    fun offersCloudForAll(health: JsonElement?): Boolean = offersCloud(health) && health.asObj()?.obj("features")?.bool("cloud_all") == true
    /** Hermes is hosted (Hermes Cloud, add-on 3.11+): a bot off Browser Use Cloud uses the browser Hermes Cloud gives it. */
    fun hosted(health: JsonElement?): Boolean = health.asObj()?.bool("hosted") == true
}

/** Settings › Browser Use Cloud's calls, on the browser add-on (hermes-hq-browser, else the old dispatch-browser name). */
class BrowserCloudApi(private val http: GatewayHttp) {
    data class Settings(val cloud: BrowserCloud, val offersAll: Boolean, val hosted: Boolean)

    /** The add-on isn't on the gateway at all (or only under its old name, which has no cloud). */
    class AddOnMissing : Exception("The browser add-on isn’t on this gateway.")

    private var base = BrowserWire.PLUGIN

    private suspend fun health(): Pair<String, JsonElement> {
        for (candidate in listOf(BrowserWire.PLUGIN, BrowserWire.LEGACY_PLUGIN)) {
            try {
                return candidate to withContext(Dispatchers.IO) { http.json("GET", "$candidate/health", timeoutS = 8) }
            } catch (e: GatewayError) {
                if (e.status == 404) continue
                throw e
            }
        }
        throw AddOnMissing()
    }

    /** null: the add-on doesn't offer Browser Use Cloud yet. Throws [AddOnMissing] when it isn't there to update. */
    suspend fun settings(): Settings? {
        val (candidate, health) = health()
        val setup = BrowserHealth.setup(health)
        if (candidate == BrowserWire.LEGACY_PLUGIN || setup == BrowserSetup.MISSING) throw AddOnMissing()
        base = candidate
        if (setup != BrowserSetup.READY || !BrowserCloudHealth.offersCloud(health)) return null
        val cloud = BrowserCloud.parse(withContext(Dispatchers.IO) { http.json("GET", "$base/cloud") }) ?: return null
        return Settings(cloud, BrowserCloudHealth.offersCloudForAll(health), BrowserCloudHealth.hosted(health))
    }

    /** Saves the key once Browser Use accepts it ("" forgets it). The key goes to the person's own computer only. */
    suspend fun saveKey(key: String): BrowserCloud = post(buildJsonObject { put("key", key) }, 30)

    /** "Use for All Bots": every bot browses in Browser Use Cloud, new bots too; off gives each its own browser back. */
    suspend fun setAll(on: Boolean): BrowserCloud = post(buildJsonObject { put("all", on) }, 120)

    private suspend fun post(body: JsonObject, timeoutS: Long): BrowserCloud =
        BrowserCloud.parse(withContext(Dispatchers.IO) { http.json("POST", "$base/cloud", body = body, timeoutS = timeoutS) })
            ?: throw GatewayError("not-hermes")

    companion object {
        /** The add-on's own words for a refusal (`detail`, 200 characters at most), or null. */
        fun detail(e: Throwable): String? {
            val body = (e as? GatewayError)?.body ?: return null
            return runCatching { HermesJson.parseToJsonElement(body).asObj()?.str("detail") }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
        }
    }
}
