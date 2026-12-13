package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str

/**
 * More › Tiles (upstream `ArtifactPins`, `DashboardPage`, `PinGridPacking`, `TileNames`): the pins the owner's devices
 * keep in the synced document `ui_meta["hermes-hq-sync.pins"]` on the default bot, `{v, at, by, data: {pins, pages}}`.
 */
object Tiles {
    const val META_KEY = "hermes-hq-sync.pins"
    const val MAIN = "main"

    enum class Kind { IMAGE, FILE, LINK }
    enum class Size(val raw: String, val columns: Int, val rows: Int) {
        SMALL("small", 1, 1), MEDIUM("medium", 2, 1), TALL("tall", 1, 2), BANNER("banner", WHOLE, 1), LARGE("large", 2, 2), EXTRA_LARGE("extraLarge", WHOLE, 3);
        companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } ?: SMALL }
    }
    const val WHOLE = 99

    data class Pin(
        val id: String, val kind: Kind, val value: String, val label: String, val profile: String, val sessionId: String,
        val sessionTitle: String, val pinnedAt: Double, val size: Size, val page: String?, val title: String?, val pageTitle: String?,
    ) {
        val name: String get() = title?.takeIf { it.isNotEmpty() } ?: pageTitle?.takeIf { it.isNotEmpty() } ?: if (kind == Kind.LINK) label else pretty(label)
        val isPage: Boolean get() = kind == Kind.FILE && value.substringAfterLast('.', "").lowercase() in setOf("html", "htm")
        /** A path on the bot's computer the app can read straight; null for a link. */
        val gatewayPath: String? get() = when {
            kind == Kind.LINK || value.startsWith("http://") || value.startsWith("https://") || value.startsWith("data:") -> null
            value.startsWith("file://") -> java.net.URI(value).path
            else -> value
        }
    }

    data class Page(val id: String, val name: String, val symbol: String?)
    data class Doc(val pins: List<Pin>, val pages: List<Page>)

    fun decode(envelope: JsonElement?): Doc? {
        val data = envelope.asObj()?.get("data").asObj() ?: return null
        val pins = (data["pins"] as? JsonArray)?.mapNotNull { e ->
            val o = e.asObj() ?: return@mapNotNull null
            val value = o.str("value")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val kind = when (o.str("kind")) { "image" -> Kind.IMAGE; "link" -> Kind.LINK; "file" -> Kind.FILE; else -> return@mapNotNull null }
            val profile = o.str("profile")?.trim()?.ifEmpty { null } ?: "default"
            Pin(o.str("id") ?: key(profile, value), kind, value, o.str("label")?.ifEmpty { null } ?: value.substringAfterLast('/'), profile,
                o.str("sessionId") ?: "", o.str("sessionTitle") ?: "", o["pinnedAt"].doubleValue() ?: 0.0, Size.of(o.str("size")),
                o.str("page"), o.str("title"), o.str("pageTitle"))
        } ?: emptyList()
        val remote = (data["pages"] as? JsonArray)?.mapNotNull { e -> e.asObj()?.let { o -> o.str("id")?.let { Page(it, o.str("name") ?: it, o.str("symbol")) } } } ?: emptyList()
        val pages = listOf(remote.firstOrNull { it.id == MAIN } ?: Page(MAIN, "Main", null)) + remote.filter { it.id != MAIN }
        return Doc(pins, pages)
    }

    fun key(profile: String?, value: String) = (profile?.trim()?.ifEmpty { null } ?: "default") + "\u001F" + value

    /** The page a pin shows on: its own when that page is still there, else Main. */
    fun pageOf(pin: Pin, pages: List<Page>) = pin.page?.takeIf { p -> pages.any { it.id == p } } ?: MAIN

    /**
     * The document with [pinId] taken out, every other part kept as it was (unknown keys included), the envelope's
     * `at` past the old one. null when the pin is already gone.
     */
    fun withoutPin(envelope: JsonElement?, pinId: String, now: Long, by: String): JsonObject? {
        val env = envelope.asObj() ?: return null
        val data = env["data"].asObj() ?: return null
        val pins = data["pins"] as? JsonArray ?: return null
        val kept = pins.filter { it.asObj()?.str("id") != pinId }
        if (kept.size == pins.size) return null
        val oldAt = env["at"].doubleValue()?.toLong() ?: 0L
        return buildJsonObject {
            env.forEach { (k, v) -> if (k != "data" && k != "at" && k != "by") put(k, v) }
            if (!env.containsKey("v")) put("v", 1)
            put("at", maxOf(now, oldAt + 1))
            put("by", by)
            put("data", JsonObject(data + ("pins" to JsonArray(kept))))
        }
    }

    // MARK: Names (upstream `TileNames.pretty`)

    private val small = setOf("a", "an", "and", "as", "at", "by", "for", "in", "of", "on", "or", "the", "to", "vs", "with")

    fun pretty(fileName: String): String {
        var base = fileName.substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        if (dot > 0) { val ext = base.substring(dot + 1); if (ext.isNotEmpty() && ext.length <= 5) base = base.substring(0, dot) }
        val spaced = StringBuilder()
        var previous: Char? = null
        for (ch in base) {
            if (ch == '-' || ch == '_' || ch == '.' || ch == '+') spaced.append(' ')
            else { if (previous != null && previous.isLowerCase() && ch.isUpperCase()) spaced.append(' '); spaced.append(ch) }
            previous = ch
        }
        val words = spaced.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return fileName
        return words.mapIndexed { i, w ->
            when {
                w.any { it.isUpperCase() || it.isDigit() } -> w
                i > 0 && w in small -> w
                else -> w.replaceFirstChar { it.uppercase() }
            }
        }.joinToString(" ")
    }

    // MARK: Grid (upstream `PinGridPacking.place`)

    data class Cell(val column: Int, val row: Int, val columns: Int, val rows: Int)

    /** Each span in the first place from the top where it fits, as Home Screen widgets pack; wider than the grid is cut. */
    fun place(spans: List<Pair<Int, Int>>, columns: Int): Pair<List<Cell>, Int> {
        val width = maxOf(1, columns)
        val taken = ArrayList<BooleanArray>()
        val cells = ArrayList<Cell>()
        fun free(c: Int, r: Int, across: Int, down: Int): Boolean {
            for (y in r until r + down) { if (y >= taken.size) continue; for (x in c until c + across) if (taken[y][x]) return false }
            return true
        }
        for ((sc, sr) in spans) {
            val across = minOf(maxOf(1, sc), width); val down = maxOf(1, sr)
            var row = 0
            search@ while (true) {
                for (column in 0..(width - across)) {
                    if (!free(column, row, across, down)) continue
                    while (taken.size < row + down) taken.add(BooleanArray(width))
                    for (y in row until row + down) for (x in column until column + across) taken[y][x] = true
                    cells.add(Cell(column, row, across, down))
                    break@search
                }
                row++
            }
        }
        return cells to taken.size
    }
}

/** Reads and writes the pins document through the default bot's `profiles.list` / `profiles.configure`. */
class TilesApi(private val model: AppModel) {
    private suspend fun row(): JsonObject? {
        val conn = model.connection ?: throw GatewayError("gateway-error", "Not connected")
        val r = conn.call("profiles.list", buildJsonObject { put("include_sessions", false) }, 30_000)
        val rows = (r.asObj()?.get("profiles") as? JsonArray)?.mapNotNull { it.asObj() } ?: return null
        return rows.firstOrNull { it.str("name") == "default" } ?: rows.firstOrNull { (it["is_default"] as? JsonPrimitive)?.content == "true" }
    }

    suspend fun load(): Tiles.Doc = row()?.get("ui_meta").asObj()?.get(Tiles.META_KEY).let(Tiles::decode) ?: Tiles.Doc(emptyList(), listOf(Tiles.Page(Tiles.MAIN, "Main", null)))

    /** Unpin: compare-and-swap on the document's revision, three tries; true when the gateway kept it. */
    suspend fun unpin(pinId: String) {
        val conn = model.connection ?: throw GatewayError("gateway-error", "Not connected")
        repeat(3) {
            val row = row() ?: throw GatewayError("gateway-error", "This gateway has no Tiles to change.")
            val env = row["ui_meta"].asObj()?.get(Tiles.META_KEY)
            val next = Tiles.withoutPin(env, pinId, System.currentTimeMillis(), "Android") ?: return
            val revisions = row["ui_meta_revisions"].asObj()
            val params = buildJsonObject {
                put("name", row.str("name") ?: "default")
                put("ui_meta", buildJsonObject { put(Tiles.META_KEY, next) })
                if (revisions != null) put("ui_meta_expected_revisions", buildJsonObject {
                    put(Tiles.META_KEY, (revisions[Tiles.META_KEY] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0)
                })
            }
            val applied = conn.call("profiles.configure", params, 30_000).asObj()?.get("applied").asObj()
            if ((applied?.get("ui_meta") as? JsonPrimitive)?.content == "true") return
            if (applied?.get("ui_meta_conflicts") == null) throw GatewayError("gateway-error", "This gateway didn’t keep the change.")
        }
        throw GatewayError("gateway-error", "Tiles changed on another device. Try again.")
    }
}
