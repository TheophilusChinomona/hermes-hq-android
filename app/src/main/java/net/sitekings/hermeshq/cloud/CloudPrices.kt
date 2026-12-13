package net.sitekings.hermeshq.cloud

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.net.HermesJson
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToLong

// What a Hermes Cloud agent costs, the region nearest the phone, and Portal's cost estimate for an agent that exists
// (iOS HermesKit/Cloud/CloudPrices.swift). Nous Portal lists its sizes and prices only on its signed-in New Agent page,
// so the New Agent form's table is the app's own: Nous's prices on 2026-11-04 — Standard 2 GB $0.60/day, Pro 4 GB
// $1.08/day, Max 8 GB $2.50/day; stopped, $0.13/day (Max $0.50/day). A size the table doesn't know shows no price.

data class CloudSize(
    val memory: String,
    val cpus: Int,
    /** Chats it runs at once (Portal's "concurrent sessions"). */
    val chats: Int,
    /** USD per day while it runs. */
    val perDay: Double,
    /** USD per day while stopped: its disk only. */
    val stoppedPerDay: Double = CloudPrices.STOPPED_PER_DAY,
)

object CloudPrices {
    /** USD per day while stopped, for the 25 GB disk Standard and Pro come with. */
    const val STOPPED_PER_DAY = 0.13
    /** Credit a deploy needs. */
    const val MINIMUM_CREDIT = 2.0

    val sizes: Map<String, CloudSize> = mapOf(
        "standard" to CloudSize("2 GB", 2, 10, 0.60),
        "pro" to CloudSize("4 GB", 4, 20, 1.08),
        "max" to CloudSize("8 GB", 4, 20, 2.50, stoppedPerDay = 0.50),
    )

    fun size(key: String?): CloudSize? = key?.let { sizes[it.lowercase()] }
    val lowestPerDay: Double? get() = sizes.values.minOfOrNull { it.perDay }

    /** "$0.56", "$2", "$17": cents only under $10, and only when there are any. */
    fun dollars(amount: Double): String {
        if (!amount.isFinite()) return "$0"
        if (amount >= 10 || amount <= -10) return "$" + Math.round(amount)
        val cents = (amount * 100).roundToLong()
        return if (cents % 100 == 0L) "$" + (cents / 100) else String.format(Locale.US, "$%.2f", cents / 100.0)
    }

    /** Running every day of a 30-day month. */
    fun month(perDay: Double): Double = perDay * 30
}

/** The create schema's Fly regions, and which is nearest the phone (by its time zone: no location asked). */
object CloudRegions {
    private val southAmerica = listOf(
        "America/Sao_Paulo", "America/Argentina", "America/Buenos_Aires", "America/Montevideo", "America/Santiago", "America/Lima",
        "America/Bogota", "America/Caracas", "America/La_Paz", "America/Asuncion", "America/Guayaquil", "America/Fortaleza",
        "America/Recife", "America/Bahia", "America/Belem", "America/Manaus", "America/Cuiaba", "America/Campo_Grande",
    )

    /** Nearest first, for this time zone; the first of those a choice list offers wins. */
    fun preferred(zone: TimeZone, now: Date = Date()): List<String> {
        val id = zone.id
        val hours = zone.getOffset(now.time) / 3_600_000.0 - (if (zone.inDaylightTime(now)) 1 else 0)
        return when {
            southAmerica.any { id.startsWith(it) } -> listOf("gru", "iad")
            id.startsWith("America/") || id.startsWith("US/") || id.startsWith("Canada/") || id == "Pacific/Honolulu" ->
                if (hours <= -7) listOf("sjc", "iad") else listOf("iad", "sjc")
            id.startsWith("Australia/") || id.startsWith("Pacific/") -> listOf("syd", "nrt")
            id.startsWith("Asia/") || id.startsWith("Indian/") -> if (hours >= 5) listOf("nrt", "sin", "syd", "lhr") else listOf("lhr", "fra", "ams")
            id.startsWith("Europe/") || id.startsWith("Africa/") || id.startsWith("Atlantic/") -> listOf("lhr", "ams", "fra", "cdg", "iad")
            else -> listOf("iad")
        }
    }

    fun closest(choices: List<String>, zone: TimeZone = TimeZone.getDefault()): String? = preferred(zone).firstOrNull { it in choices }
}

/** `agents` cost_estimate for one agent: spent so far, and a month's estimate. Keys are matched loosely. */
data class CloudSpend(val toDate: Double?, val monthly: Double?) {
    companion object {
        fun read(value: JsonElement?): CloudSpend? {
            val numbers = ArrayList<Pair<String, Double>>()
            collect(value, "", 0, numbers)
            fun first(words: List<String>, not: List<String> = emptyList()) =
                numbers.firstOrNull { (k, _) -> words.any { k.contains(it) } && not.none { k.contains(it) } }?.second
            val monthly = first(listOf("projectedmonth", "permonth", "monthly", "month"))
            val toDate = first(listOf("todate", "sofar", "accrued", "incurred", "spent", "elapsed"), not = listOf("month", "hour", "day", "rate"))
            if (monthly == null && toDate == null) return null
            return CloudSpend(toDate, monthly)
        }

        /** Every number (or "$1.23" string) under the answer, keyed by its path with the punctuation dropped. */
        private fun collect(value: JsonElement?, path: String, depth: Int, out: MutableList<Pair<String, Double>>) {
            if (depth >= 4) return
            when {
                value is JsonObject -> value.keys.sorted().forEach { k ->
                    collect(value[k], path + k.lowercase().filter { it.isLetterOrDigit() }, depth + 1, out)
                }
                value is JsonArray -> Unit
                value.number?.takeIf { it.isFinite() && abs(it) <= 1e12 } != null -> out += path to value.number!!
                value.string?.startsWith("$") == true -> value.string!!.drop(1).replace(",", "").toDoubleOrNull()
                    ?.takeIf { it.isFinite() && abs(it) <= 1e12 }?.let { out += path to it }
            }
        }
    }
}

/**
 * A Hermes Cloud agent this phone asked Nous for and hasn't signed in to yet: found again by id (or by name, when the
 * phone stopped waiting before Portal answered) the next time Hermes Cloud opens, so its progress carries on.
 */
@Serializable
data class CloudPending(val id: String? = null, val name: String, val size: String? = null, val madeMs: Long) {
    fun matches(agent: CloudAgent): Boolean = if (id != null) agent.id == id else agent.name.equals(name, ignoreCase = true)

    interface Store {
        fun load(): CloudPending?
        fun save(pending: CloudPending)
        fun clear()
    }

    /** Device preferences (no credentials: an agent's name, id and size). */
    class Prefs(context: Context) : Store {
        private val prefs = context.applicationContext.getSharedPreferences("hq_cloud", Context.MODE_PRIVATE)
        override fun load(): CloudPending? = prefs.getString(KEY, null)?.let { runCatching { HermesJson.decodeFromString<CloudPending>(it) }.getOrNull() }
        override fun save(pending: CloudPending) { prefs.edit().putString(KEY, HermesJson.encodeToString(pending)).apply() }
        override fun clear() { prefs.edit().remove(KEY).apply() }
    }

    companion object { private const val KEY = "pending" }
}
