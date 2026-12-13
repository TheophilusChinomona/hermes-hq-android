package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

/** A hand-picked order laid over a default one (upstream `HermesKit/Model/SessionManualOrder.swift`). */
object SessionManualOrder {
    /** `items` (in their default order) laid out by `order`; unknown ids fold in by position, duplicates drawn once. */
    fun <T> ordered(items: List<T>, id: (T) -> String, order: List<String>): List<T> {
        if (order.isEmpty() || items.isEmpty()) return items
        val byId = LinkedHashMap<String, T>()
        for (item in items) byId.putIfAbsent(id(item), item)
        val seen = HashSet<String>()
        val known = ArrayList<T>()
        for (key in order) { val item = byId[key] ?: continue; if (seen.add(key)) known += item }
        if (known.isEmpty()) return items
        val firstKnown = items.indexOfFirst { id(it) in seen }.coerceAtLeast(0)
        val newer = ArrayList<T>(); val older = ArrayList<T>()
        items.forEachIndexed { index, item ->
            val key = id(item)
            if (!seen.add(key)) return@forEachIndexed
            if (index < firstKnown) newer += item else older += item
        }
        return newer + known + older
    }

    /** `ids` with the one at `from` moved to `to` (clamped). */
    fun moved(ids: List<String>, from: Int, to: Int): List<String> {
        if (from !in ids.indices) return ids
        val out = ids.toMutableList()
        val id = out.removeAt(from)
        out.add(to.coerceIn(0, out.size), id)
        return out
    }

    /** Groups (already in their default order) in the user's order, favorite projects first (in that same order). */
    fun groups(groups: List<SessionGroup>, key: (SessionGroup) -> String, order: List<String>, favorites: Set<String> = emptySet()): List<SessionGroup> {
        val ordered = ordered(groups, key, order)
        if (favorites.isEmpty()) return ordered
        return ordered.filter { key(it) in favorites } + ordered.filter { key(it) !in favorites }
    }
}

/**
 * A project's colour (upstream `ProjectLook.color`, an index into `SessionColors`, and `ProjectTileTint` when none is
 * set). The owner picks it on iOS; it reaches Android in the synced "sessions" document's `projectLooks`.
 */
object ProjectColors {
    val names = listOf("Red", "Orange", "Yellow", "Lime", "Green", "Mint", "Teal", "Sky", "Blue", "Purple", "Magenta", "Pink")

    /** `SessionColors.rgb`: hsl(index·30°, 68 %, 58 %) as 0…1 RGB. */
    fun rgb(index: Int): Triple<Double, Double, Double> {
        val h = (index * 30 % 360).toDouble(); val s = 0.68; val l = 0.58
        val a = s * minOf(l, 1 - l)
        fun f(n: Double): Double {
            val k = (n + h / 30) % 12
            return l - a * maxOf(-1.0, minOf(k - 3, 9 - k, 1.0))
        }
        return Triple(f(0.0), f(8.0), f(4.0))
    }

    private val darkTints = listOf(
        Triple(0.66, 0.50, 0.86), Triple(0.34, 0.72, 0.70), Triple(0.84, 0.46, 0.56),
        Triple(0.48, 0.72, 0.56), Triple(0.76, 0.52, 0.78), Triple(0.58, 0.65, 0.74),
    )
    private val lightTints = listOf(
        Triple(0.48, 0.30, 0.72), Triple(0.14, 0.52, 0.50), Triple(0.68, 0.28, 0.38),
        Triple(0.26, 0.52, 0.35), Triple(0.58, 0.32, 0.62), Triple(0.36, 0.44, 0.54),
    )

    /** `ProjectTileTint`: FNV-1a over the lowercased key picks one of six muted tints. */
    fun tintIndex(key: String): Int {
        var hash = -0x340d631b7bdddcdbL   // 14695981039346656037 as a signed Long
        for (b in key.lowercase().toByteArray(Charsets.UTF_8)) {
            hash = hash xor (b.toLong() and 0xFF)
            hash *= 1099511628211L
        }
        return java.lang.Long.remainderUnsigned(hash, darkTints.size.toLong()).toInt()
    }

    fun tint(key: String, dark: Boolean): Triple<Double, Double, Double> = (if (dark) darkTints else lightTints)[tintIndex(key)]

    /** The tile's colour: the owner's pick, else the key's tint. */
    fun of(key: String, color: Int?, dark: Boolean): Triple<Double, Double, Double> =
        color?.takeIf { it in names.indices }?.let(::rgb) ?: tint(key, dark)
}

/**
 * The parts of the synced Sessions document (`ui_meta["hermes-hq-sync.sessions"]` on the default bot, upstream
 * `GatewaySync` / `SessionStore+Sync`) the Projects side uses: the project order, the favorites and their colours.
 */
data class SessionSyncedProjects(
    val projectOrder: List<String> = emptyList(),
    val favoriteProjects: List<String> = emptyList(),
    val colors: Map<String, Int> = emptyMap(),
) {
    companion object {
        const val metaKey = "hermes-hq-sync.sessions"

        private fun strings(e: JsonElement?): List<String> =
            (e as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.contentOrNull } ?: emptyList()

        /** The envelope `{v, at, by, data}`'s data, read leniently. */
        fun decode(envelope: JsonElement?): SessionSyncedProjects? {
            val data = (envelope as? JsonObject)?.get("data") as? JsonObject ?: return null
            val looks = (data["projectLooks"] as? JsonObject).orEmpty()
            val colors = looks.mapNotNull { (k, v) ->
                ((v as? JsonObject)?.get("color") as? JsonPrimitive)?.let { p -> (p.intOrNull ?: p.doubleOrNull?.toInt()) }
                    ?.takeIf { it in ProjectColors.names.indices }?.let { k to it }
            }.toMap()
            return SessionSyncedProjects(strings(data["projectOrder"]), strings(data["favoriteProjects"]), colors)
        }

        /** The envelope's `at` (ms), 0 when absent. */
        fun at(envelope: JsonElement?): Double = (((envelope as? JsonObject)?.get("at")) as? JsonPrimitive)?.doubleOrNull ?: 0.0

        /**
         * The document written back with a new project order and favorites: every other part kept as it was, `at` past
         * the one read. Null when there is no document to amend (this device never writes one of its own).
         */
        fun amended(
            envelope: JsonElement?, order: List<String>, favorites: List<String>, nowMs: Double, device: String,
            parts: Map<String, JsonElement> = emptyMap(),
        ): JsonObject? {
            val env = envelope as? JsonObject ?: return null
            val data = env["data"] as? JsonObject ?: return null
            val nextData = JsonObject(data + parts + mapOf(
                "projectOrder" to JsonArray(order.map(::JsonPrimitive)),
                "favoriteProjects" to JsonArray(favorites.map(::JsonPrimitive)),
            ))
            val at = maxOf(nowMs, at(env) + 1)
            return JsonObject(mapOf("v" to JsonPrimitive(1), "at" to JsonPrimitive(at.toLong()), "by" to JsonPrimitive(device), "data" to nextData))
        }
    }
}

/** A running chat's step as a row's line (upstream `LiveSteps.line`): capitalised, ending in "…" once. */
object LiveStepLine {
    fun line(phrase: String): String {
        val p = phrase.trim().trimEnd('…').trim()
        if (p.isEmpty()) return "Working…"
        return p.substring(0, 1).uppercase() + p.substring(1) + "…"
    }
}
