package net.sitekings.hermeshq.widgets

import android.net.Uri
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.more.Tiles
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str

/**
 * [tile-widgets] What the Tile widget can show (upstream HomeWidgetsKit/TileWidgetStore.swift `TileWidgetIndex`): the
 * signed-in account's page tiles in the Tiles page's order, keyed by a hash of each pin's id so no path is in a
 * widget's settings or a link. Only what a tile shows: its name, its bot's name and its Dashboard page. No address, no
 * token, no path.
 */
data class TileWidgetIndex(val state: State, val account: String, val tiles: List<Tile> = emptyList()) {
    enum class State(val raw: String) { LIVE("live"), SIGNED_OUT("signedOut") }

    /** [pin]: the pin's own id, in memory only (an id may hold a path); the store keeps [id], its hash. */
    data class Tile(val id: String, val pin: String, val name: String, val bot: String, val profile: String, val page: String, val pageName: String, val order: Int)

    /** A widget with no tile chosen: the first tile of Main (else the first tile there is). */
    val defaultTile: Tile? get() = tiles.firstOrNull { it.page == MAIN_PAGE } ?: tiles.firstOrNull()

    /** The chosen tile; none chosen: the default; chosen and gone: null. */
    fun tile(key: String?): Tile? = if (key == null) defaultTile else tiles.firstOrNull { it.id == key }

    fun json(): JsonElement = buildJsonObject {
        put("version", 1); put("state", state.raw); put("account", account)
        put("tiles", buildJsonArray {
            tiles.forEach { t -> add(buildJsonObject {
                put("id", t.id); put("name", t.name); put("bot", t.bot); put("profile", t.profile)
                put("page", t.page); put("pageName", t.pageName); put("order", t.order)
            }) }
        })
    }

    companion object {
        const val MAIN_PAGE = Tiles.MAIN

        fun signedOut() = TileWidgetIndex(State.SIGNED_OUT, "")

        fun from(e: JsonElement?): TileWidgetIndex? {
            val o = e.asObj() ?: return null
            val state = State.entries.firstOrNull { it.raw == o.str("state") } ?: return null
            val tiles = (o["tiles"] as? JsonArray)?.mapNotNull { t ->
                val r = t.asObj() ?: return@mapNotNull null
                val id = r.str("id")?.takeIf(WidgetLink::valid) ?: return@mapNotNull null
                Tile(id, "", r.str("name") ?: "", r.str("bot") ?: "", r.str("profile") ?: "default",
                    r.str("page") ?: MAIN_PAGE, r.str("pageName") ?: "", (r["order"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0)
            } ?: emptyList()
            return TileWidgetIndex(state, o.str("account") ?: "", tiles)
        }

        /** 16 hex digits of a 64-bit FNV-1a hash of the UTF-8 bytes (iOS's `TileWidgetIndex.key`, the same digits). */
        fun key(text: String): String {
            var hash = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
            for (b in text.toByteArray(Charsets.UTF_8)) {
                hash = hash xor (b.toLong() and 0xFF)
                hash *= 0x100000001b3L
            }
            return String.format("%016x", hash)
        }

        /** The tiles in the Tiles page's order: [pages] in order (Main where it stands), each page's tiles as they sit. */
        fun ordered(tiles: List<Tile>, pages: List<String>): List<Tile> {
            val rank = HashMap<String, Int>()
            pages.forEachIndexed { place, page -> rank.putIfAbsent(page, place) }
            val main = rank[MAIN_PAGE] ?: -1
            return tiles.withIndex().sortedWith(compareBy({ if (it.value.page == MAIN_PAGE) main else rank[it.value.page] ?: Int.MAX_VALUE }, { it.index }))
                .mapIndexed { place, item -> item.value.copy(order = place) }
        }

        /** The account's index: its page tiles on the bot's computer, named as Tiles names them (upstream `TileWidgetWriter.index`). */
        fun of(doc: Tiles.Doc, bots: List<Bot>, accountKey: String): TileWidgetIndex {
            val pageNames = doc.pages.associate { it.id to it.name }
            val tiles = doc.pins.filter { it.isPage && it.gatewayPath != null }.map { pin ->
                val page = Tiles.pageOf(pin, doc.pages)
                Tile(key(pin.id), pin.id, pin.name, bots.firstOrNull { it.profile == pin.profile }?.name ?: pin.profile, pin.profile,
                    page, pageNames[page] ?: "Main", 0)
            }
            return TileWidgetIndex(State.LIVE, key(accountKey), ordered(tiles, doc.pages.map { it.id }))
        }
    }
}

/** Where a widget's tap takes the app (upstream `WidgetLink`): `hermes://widget/tile?id=…&account=…`, `/tiles`, `/open`. */
sealed class WidgetLink {
    data class Tile(val key: String, val account: String) : WidgetLink()
    data object Tiles : WidgetLink()
    data object Open : WidgetLink()

    fun url(scheme: String = SCHEME): String = when (this) {
        is Tile -> "$scheme://widget/tile?id=${Uri.encode(key)}&account=${Uri.encode(account)}"
        Tiles -> "$scheme://widget/tiles"
        Open -> "$scheme://widget/open"
    }

    companion object {
        const val SCHEME = "hermes"
        private val idRE = Regex("^[A-Za-z0-9_.-]{1,160}$")

        /** A key or an id as a link carries it: letters, digits, `-`, `_` and `.`, at most 160. */
        fun valid(text: String?): Boolean = text != null && idRE.matches(text)

        /** What a `widget` link asks for; null: not one of ours (another scheme, another host, a bad id). */
        fun parse(raw: String?, scheme: String = SCHEME): WidgetLink? {
            val uri = runCatching { Uri.parse(raw ?: return null) }.getOrNull() ?: return null
            if (!uri.scheme.equals(scheme, ignoreCase = true) || !uri.host.equals("widget", ignoreCase = true)) return null
            return when (uri.path?.trim('/')) {
                "tile" -> {
                    val id = uri.getQueryParameter("id"); val account = uri.getQueryParameter("account")
                    if (valid(id) && valid(account)) Tile(id!!, account!!) else null
                }
                "tiles" -> Tiles
                "open" -> Open
                else -> null
            }
        }
    }
}

/** What one placed widget shows (upstream `TileWidgetEntry.Content`). */
sealed class TileWidgetContent {
    data class Picture(val name: String) : TileWidgetContent()
    data class NotDrawn(val name: String, val bot: String) : TileWidgetContent()
    data object SignedOut : TileWidgetContent()
    data object NoTiles : TileWidgetContent()
    data object Removed : TileWidgetContent()

    companion object {
        fun of(index: TileWidgetIndex?, chosen: String?, hasPicture: (String) -> Boolean): TileWidgetContent {
            if (index == null || index.state == TileWidgetIndex.State.SIGNED_OUT) return SignedOut
            if (index.tiles.isEmpty()) return NoTiles
            val tile = index.tile(chosen) ?: return Removed
            return if (hasPicture(tile.id)) Picture(tile.name) else NotDrawn(tile.name, tile.bot)
        }

        /** The link a tap opens: the tile; a removed or empty one, Tiles; signed out, the app. */
        fun link(index: TileWidgetIndex?, chosen: String?): WidgetLink {
            if (index == null || index.state == TileWidgetIndex.State.SIGNED_OUT) return WidgetLink.Open
            val tile = index.tile(chosen) ?: return WidgetLink.Tiles
            return WidgetLink.Tile(tile.id, index.account)
        }
    }
}

/** The widget's words, iOS's (TalkActivityWidget/TileWidget.swift). */
object TileWidgetCopy {
    const val NAME = "Tile"
    const val DESCRIPTION = "One of your Tiles from HQ."
    const val OPEN = "Open HQ"
    const val NO_TILES = "No Tiles Yet"
    const val NO_TILES_LINE = "Pin a page as a Tile in HQ"
    const val REMOVED = "Tile Removed"
    const val REMOVED_LINE = "Choose another tile, or open Tiles"
    fun notDrawn(bot: String) = "$bot · Drawn when you open HQ"
    const val CHOOSE = "Choose a Tile"
    const val CHOOSE_LEAD = "The widget shows its picture and opens it in HQ."
    const val SIGNED_OUT_LEAD = "Sign in to HQ, then add the widget again."
    const val ADD = "Add Widget"
    const val CANCEL = "Cancel"
}

/** The optional gateway route that draws a tile's picture itself (upstream `TileWidgetRemote`, 1x-pages §5.8 rule 10). */
object TileWidgetRemote {
    const val ENDPOINT = "/api/tiles/widget-snapshot"
    const val MAX_BYTES = 1L shl 20

    enum class Outcome { PICTURE, UNSUPPORTED, UNAVAILABLE }

    fun query(path: String, profile: String, width: Int, height: Int, dark: Boolean, scale: Int): List<Pair<String, String>> = buildList {
        add("path" to path); add("width" to "${maxOf(60, width)}"); add("height" to "${maxOf(60, height)}")
        add("theme" to if (dark) "dark" else "light"); add("scale" to "${scale.coerceIn(1, 3)}")
        if (profile.isNotEmpty() && profile != "default") add("profile" to profile)
    }

    /** 404, 501 and 405: this gateway has no such route (asked no more this run); anything else, try again later. */
    fun outcome(status: Int, bytes: ByteArray?): Outcome = when {
        status == 404 || status == 501 || status == 405 -> Outcome.UNSUPPORTED
        status in 200..299 && bytes != null && isJpeg(bytes) -> Outcome.PICTURE
        else -> Outcome.UNAVAILABLE
    }

    fun isJpeg(bytes: ByteArray): Boolean = bytes.size > 4 && bytes.size <= MAX_BYTES &&
        bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
}
