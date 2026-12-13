package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.HermesJson

/** Favorites' tile kinds (upstream `QuickTileKind`). Unknown kinds are kept and drawn dimmed. */
object TileKind {
    const val NEW_CHAT = "new-chat"; const val MEMO = "memo"; const val TALK = "talk"; const val SEND = "send"
    const val OPEN_CHAT = "open-chat"; const val ADD_TASK = "add-task"; const val RUN_JOB = "run-job"; const val PAGE = "page"
    const val SEARCH = "search"; const val SECTION = "section"; const val LINK = "link"
    const val GATEWAY = "gateway-status"; const val USAGE = "usage"; const val ACTIVE = "active-runs"; const val JOBS = "job-card"
    const val KANBAN = "kanban"; const val NEEDS_YOU = "needs-you"; const val BOT_CARD = "bot-card"; const val CHAT = "chat-session"

    val live = setOf(GATEWAY, USAGE, ACTIVE, JOBS, KANBAN, NEEDS_YOU, BOT_CARD, CHAT)
    val actions = setOf(NEW_CHAT, MEMO, TALK, SEND, OPEN_CHAT, ADD_TASK, RUN_JOB, PAGE, SEARCH, LINK)
    val known = live + actions + SECTION
    val needsBot = setOf(NEW_CHAT, MEMO, TALK, SEND, OPEN_CHAT, BOT_CARD)

    /** Default name, glyph key and colour key. */
    fun look(kind: String, botName: String? = null): Triple<String, String, String> = when (kind) {
        NEW_CHAT -> Triple("New Chat", "square.and.pencil", "accent")
        MEMO -> Triple("Memo", "mic.fill", "red")
        TALK -> Triple("Talk", "waveform", "green")
        SEND -> Triple("Message", "paperplane.fill", "indigo")
        OPEN_CHAT -> Triple(botName ?: "Open Chat", "bubble.left.fill", "green")
        ADD_TASK -> Triple("Add Task", "checklist", "teal")
        RUN_JOB -> Triple("Run Job", "bolt.fill", "orange")
        PAGE -> Triple("Page", "square.grid.2x2.fill", "gray")
        SEARCH -> Triple("Search Chats", "magnifyingglass", "gray")
        LINK -> Triple("Link", "link", "accent")
        SECTION -> Triple("Section", "line.3.horizontal", "gray")
        GATEWAY -> Triple("Gateway", "gauge.with.dots.needle.67percent", "gray")
        USAGE -> Triple("Usage", "chart.bar.fill", "accent")
        ACTIVE -> Triple("Active Now", "bolt.horizontal.circle.fill", "accent")
        JOBS -> Triple("Upcoming Jobs", "calendar.badge.clock", "orange")
        KANBAN -> Triple("Kanban", "rectangle.split.3x1.fill", "yellow")
        NEEDS_YOU -> Triple("Needs You", "bell.badge.fill", "orange")
        BOT_CARD -> Triple(botName ?: "Bot", "person.crop.circle.fill", "accent")
        CHAT -> Triple("Chat", "bubble.left.and.bubble.right.fill", "indigo")
        else -> Triple("Unknown", "questionmark", "gray")
    }
}

enum class TileSize(val wire: String?, val columns: Int, val rows: Int) {
    SMALL(null, 1, 1), WIDE(null, 2, 1), TALL("tall-card", 1, 2), LARGE("large", 2, 2);
}

/** One tile (upstream `QuickTile`); keys this build doesn't know ride along in [extra] and are written back. */
data class QuickTile(
    val id: String,
    val kind: String,
    val name: String,
    val symbol: String,
    val color: String,
    val wide: Boolean = false,
    val short: Boolean = false,
    val size: String? = null,
    val bot: String? = null,
    val botName: String? = null,
    val job: String? = null,
    val jobName: String? = null,
    val page: String? = null,
    val pageName: String? = null,
    val message: String? = null,
    val flag: Boolean? = null,
    val url: String? = null,
    val days: Int? = null,
    val sessionId: String? = null,
    val sessionTitle: String? = null,
    val collapsed: Boolean = false,
    val extra: Map<String, JsonElement> = emptyMap(),
) {
    val isLive: Boolean get() = kind in TileKind.live
    val isKnown: Boolean get() = kind in TileKind.known

    val effectiveSize: TileSize get() = when {
        kind == TileKind.SECTION -> TileSize.WIDE
        size == "large" || size == "extra-large" -> if (isLive) TileSize.LARGE else TileSize.WIDE
        size == "tall-card" -> if (isLive) TileSize.TALL else TileSize.WIDE
        wide || size == "banner" -> TileSize.WIDE
        else -> TileSize.SMALL
    }

    val shownName: String get() = name.ifBlank { TileKind.look(kind, botName).first }

    /** The grey line under an action tile's name. */
    val subtitle: String get() = when (kind) {
        TileKind.MEMO -> botName?.let { "to $it" } ?: "voice memo"
        TileKind.TALK, TileKind.NEW_CHAT -> botName?.let { "with $it" } ?: ""
        TileKind.SEND -> botName?.let { if (flag == true) "with $it" else "asks $it" } ?: ""
        TileKind.OPEN_CHAT -> botName?.let { "chat with $it" } ?: ""
        TileKind.ADD_TASK -> botName?.let { "for $it" } ?: "for me"
        TileKind.RUN_JOB -> "run job"
        TileKind.PAGE -> "page"
        TileKind.SEARCH -> "all chats"
        TileKind.LINK -> url?.let { runCatching { java.net.URI(it).host }.getOrNull()?.removePrefix("www.") } ?: "link"
        else -> if (!isKnown) "needs a newer app" else ""
    }

    fun toJson(): JsonObject {
        val m = LinkedHashMap<String, JsonElement>(extra)
        m["id"] = JsonPrimitive(id); m["kind"] = JsonPrimitive(kind); m["name"] = JsonPrimitive(name)
        m["symbol"] = JsonPrimitive(symbol); m["color"] = JsonPrimitive(color)
        fun put(k: String, v: String?) { if (v != null) m[k] = JsonPrimitive(v) else m.remove(k) }
        fun flag(k: String, v: Boolean) { if (v) m[k] = JsonPrimitive(true) else m.remove(k) }
        flag("wide", wide); flag("short", short); flag("collapsed", collapsed)
        put("size", size); put("bot", bot); put("botName", botName); put("job", job); put("jobName", jobName)
        put("page", page); put("pageName", pageName); put("message", message); put("url", url)
        put("sessionId", sessionId); put("sessionTitle", sessionTitle)
        if (flag != null) m["flag"] = JsonPrimitive(flag) else m.remove("flag")
        if (days != null) m["days"] = JsonPrimitive(days) else m.remove("days")
        return JsonObject(m)
    }

    companion object {
        private val KNOWN_KEYS = setOf("id", "kind", "name", "symbol", "color", "wide", "short", "size", "bot", "botName", "job", "jobName",
            "page", "pageName", "message", "flag", "url", "days", "sessionId", "sessionTitle", "collapsed")

        fun from(o: JsonObject): QuickTile {
            val id = o["id"].trimmedText() ?: ("unreadable-" + java.lang.Long.toHexString(StarLayout.stableHash(o.toString()).toLong()))
            val kind = o["kind"].trimmedText() ?: "unknown"
            val look = TileKind.look(kind)
            return QuickTile(
                id = id, kind = kind, name = o["name"].text() ?: "", symbol = o["symbol"].text() ?: look.second, color = o["color"].text() ?: look.third,
                wide = o["wide"].strictBool() ?: false, short = o["short"].strictBool() ?: false, size = o["size"].trimmedText(),
                bot = o["bot"].trimmedText(), botName = o["botName"].text(), job = o["job"].trimmedText(), jobName = o["jobName"].text(),
                page = o["page"].trimmedText(), pageName = o["pageName"].text(), message = o["message"].text(), flag = o["flag"].strictBool(),
                url = o["url"].text(), days = o["days"].intValue(), sessionId = o["sessionId"].trimmedText(), sessionTitle = o["sessionTitle"].text(),
                collapsed = o["collapsed"].strictBool() ?: false,
                extra = o.filterKeys { it !in KNOWN_KEYS },
            )
        }

        fun make(kind: String, id: String = "tile-" + java.util.UUID.randomUUID().toString().take(8), botProfile: String? = null, botName: String? = null): QuickTile {
            val look = TileKind.look(kind, botName)
            return QuickTile(id, kind, if (kind == TileKind.OPEN_CHAT || kind == TileKind.BOT_CARD) look.first else "", look.second, look.third,
                bot = botProfile, botName = botName, days = if (kind == TileKind.USAGE) 7 else null)
        }

        /** Offered once, for the roster's first bot: Memo, Talk, New Chat (Wide), Add Task, Search Chats. */
        fun starter(bot: String?, botName: String?): List<QuickTile> = listOf(
            make(TileKind.MEMO, "starter-memo", bot, botName).copy(name = "Memo"),
            make(TileKind.TALK, "starter-talk", bot, botName).copy(name = "Talk"),
            make(TileKind.NEW_CHAT, "starter-new-chat", bot, botName).copy(name = "New Chat", wide = true, flag = true),
            make(TileKind.ADD_TASK, "starter-add-task").copy(name = "Add Task"),
            make(TileKind.SEARCH, "starter-search").copy(name = "Search Chats"),
        )

        /** "Builder & Ops": the live cards a gateway owner watches. */
        fun builderOps(): List<QuickTile> = listOf(
            make(TileKind.GATEWAY).copy(size = TileSize.TALL.wire), make(TileKind.USAGE).copy(size = TileSize.TALL.wire),
            make(TileKind.ACTIVE).copy(wide = true, size = TileSize.LARGE.wire),
            make(TileKind.JOBS).copy(wide = true, size = TileSize.LARGE.wire), make(TileKind.KANBAN).copy(wide = true, size = TileSize.LARGE.wire),
        )
    }
}

/** The stored list: `{"version":1,"seeded":bool,"tiles":[…]}` (upstream `QuickTileStore`), one per gateway account. */
data class QuickTileList(val tiles: List<QuickTile>, val seeded: Boolean, val version: Int = 1) {
    fun encode(): String = JsonObject(mapOf(
        "version" to JsonPrimitive(maxOf(version, 1)), "seeded" to JsonPrimitive(seeded), "tiles" to JsonArray(tiles.map { it.toJson() }),
    )).toString()

    fun move(id: String, to: Int): QuickTileList {
        val i = tiles.indexOfFirst { it.id == id }; if (i < 0) return this
        val l = tiles.toMutableList(); val t = l.removeAt(i); l.add(to.coerceIn(0, l.size), t)
        return copy(tiles = l)
    }

    /** One place up (-1) or down (+1); null when it can't move. */
    fun step(id: String, by: Int): QuickTileList? {
        val i = tiles.indexOfFirst { it.id == id }; val j = i + by
        if (i < 0 || j !in tiles.indices) return null
        return move(id, j)
    }

    /** The ids in [order] first, in that order; the rest keep theirs after. */
    fun reorder(order: List<String>): QuickTileList {
        val byId = tiles.associateBy { it.id }
        val first = order.mapNotNull { byId[it] }
        return copy(tiles = first + tiles.filter { it !in first })
    }

    fun remove(id: String) = copy(tiles = tiles.filter { it.id != id })
    fun add(t: QuickTile) = copy(tiles = tiles.filter { it.id != t.id } + t, seeded = true)
    fun replace(t: QuickTile) = copy(tiles = tiles.map { if (it.id == t.id) t else it })

    fun duplicate(id: String): QuickTileList {
        val i = tiles.indexOfFirst { it.id == id }; if (i < 0) return this
        val t = tiles[i]
        val copy = t.copy(id = "tile-" + java.util.UUID.randomUUID().toString().take(8), name = t.shownName + " Copy")
        return copy(tiles = tiles.toMutableList().apply { add(i + 1, copy) })
    }

    companion object {
        fun decode(text: String?): QuickTileList? {
            text ?: return null
            // A stored list that can't be read stays empty: the starter set is never laid over it.
            val o = runCatching { HermesJson.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return QuickTileList(emptyList(), true)
            val seen = HashSet<String>()
            val tiles = (o["tiles"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.let(QuickTile::from) }?.filter { seen.add(it.id) } ?: emptyList()
            return QuickTileList(tiles, o["seeded"].strictBool() ?: tiles.isNotEmpty(), o["version"].intValue() ?: 1)
        }

        /** What to show: the stored list, or the starter set once for the first bot. */
        fun listToShow(stored: QuickTileList?, firstBot: Pair<String, String>?): QuickTileList {
            if (stored != null && (stored.seeded || stored.tiles.isNotEmpty())) return stored
            if (firstBot == null) return stored ?: QuickTileList(emptyList(), false)
            return QuickTileList(QuickTile.starter(firstBot.first, firstBot.second), true, stored?.version ?: 1)
        }

        /** A size change by kind: widgets take any size, actions Small or Wide, never Short for widgets. */
        fun setSize(t: QuickTile, size: TileSize): QuickTile = when {
            t.isLive -> t.copy(wide = size.columns == 2, size = size.wire)
            size == TileSize.SMALL || size == TileSize.WIDE -> t.copy(wide = size == TileSize.WIDE, size = null)
            else -> t
        }
        fun setShort(t: QuickTile, short: Boolean): QuickTile = if (t.isLive) t.copy(short = false) else t.copy(short = short)
    }
}

/** Rows of the two-column grid (upstream `QuickTileGrid.rows`): order never changes; a Small alone keeps its half row. */
object QuickTileGrid {
    fun rows(tiles: List<QuickTile>, columns: Int = 2): List<List<Int>> {
        val out = ArrayList<List<Int>>()
        var row = ArrayList<Int>(); var used = 0
        tiles.forEachIndexed { i, t ->
            val span = minOf(columns, t.effectiveSize.columns)
            if (used + span > columns && row.isNotEmpty()) { out.add(row); row = ArrayList(); used = 0 }
            row.add(i); used += span
            if (used >= columns) { out.add(row); row = ArrayList(); used = 0 }
        }
        if (row.isNotEmpty()) out.add(row)
        return out
    }
}

/** Why a tile can't run here, in one sentence (upstream `QuickTileRules.missing`); null when it can or the world is unknown. */
object QuickTileRules {
    fun missing(t: QuickTile, bots: Set<String>?, jobs: Set<String>?, pages: Set<String>?): String? {
        if (bots == null && jobs == null && pages == null) return null
        if (!t.isKnown) return "This action needs a newer version of HQ."
        if (t.kind in TileKind.needsBot) {
            val b = t.bot ?: return "Choose a bot for this action in Edit."
            if (bots != null && b !in bots) return "${t.botName ?: DisplayName.title(b)} isn’t on this gateway."
        }
        if (t.kind == TileKind.ADD_TASK && t.bot != null && bots != null && t.bot !in bots) return "${t.botName ?: DisplayName.title(t.bot)} isn’t on this gateway."
        if (t.kind == TileKind.RUN_JOB) {
            val j = t.job ?: return "Choose a job for this action in Edit."
            if (jobs != null && j !in jobs) return "“${t.jobName ?: j}” isn’t on this gateway."
        }
        if (t.kind == TileKind.PAGE) {
            val p = t.page ?: return null
            if (pages != null && p !in pages) return "${t.pageName ?: DisplayName.title(p)} isn’t on this gateway."
        }
        return null
    }
}
