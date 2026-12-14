package net.sitekings.hermeshq.gateways

import net.sitekings.hermeshq.groups.GroupWords
import net.sitekings.hermeshq.groups.HostedRoom
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.RosterRules

// [all-gateways] The merged Bots list across gateways (iOS GatewayRosterModel.swift): every gateway's bots under its own
// header in the saved order, pinned bots gathered at the top as "Name · Gateway", hidden bots in one Hidden section at
// the bottom. Every row carries the account key of the gateway it belongs to, so a bot named "default" on two gateways
// stays two rows that never share a key, a dot or an action.

/** One bot scoped to the gateway it lives on. */
data class ScopedBot(
    val accountKey: String,
    val gatewayTitle: String,
    val bot: Bot,
    val unread: Boolean,
    /** Global sections and same-name bots name their gateway even when its header has scrolled away. */
    val disambiguate: Boolean,
) {
    /** Unique across gateways: the account key and the profile. Never shown. */
    val wireKey: String get() = scopedKey(accountKey, bot.profile)
    val displayName: String get() = GatewayDisambiguation.label(bot.name, gatewayTitle.takeIf { disambiguate }, disambiguate)
    /** A menu or confirmation has no header to say which gateway. */
    val actionName: String get() = GatewayDisambiguation.label(bot.name, gatewayTitle, true)

    companion object {
        fun scopedKey(accountKey: String, profile: String) = "$accountKey\u0000$profile"
    }
}

/** One group chat scoped to the gateway that hosts it (iOS `ScopedRoomItem`): the same room key on two gateways stays two rows. */
data class ScopedRoom(
    val accountKey: String,
    val gatewayTitle: String,
    val room: HostedRoom,
    /** Its gateway's bot names by profile (the row's second line and search name members by these, never another gateway's). */
    val labels: Map<String, String>,
    val disambiguate: Boolean,
) {
    val wireKey: String get() = scopedKey(accountKey, room.key)
    val displayName: String get() = GatewayDisambiguation.label(room.name, gatewayTitle.takeIf { disambiguate }, disambiguate)

    companion object {
        fun scopedKey(accountKey: String, roomKey: String) = "$accountKey\u0000room\u0000$roomKey"
    }
}

/** One row of a gateway's section: bots and group chats merged by recent activity (iOS `ScopedListRow`). */
sealed class ScopedRow {
    abstract val wireKey: String
    data class BotRow(val item: ScopedBot) : ScopedRow() { override val wireKey get() = item.wireKey }
    data class RoomRow(val item: ScopedRoom) : ScopedRow() { override val wireKey get() = item.wireKey }
}

/** A gateway's header. */
data class GatewaySectionMeta(
    val accountKey: String,
    val title: String,
    val hostAndPort: String,
    val isCloud: Boolean,
    val tone: GatewayTone,
    val statusLabel: String?,
    val isPrimary: Boolean,
    val isHydrating: Boolean,
    val itemCount: Int,
)

data class GatewayRosterGroup(val meta: GatewaySectionMeta, val bots: List<ScopedBot>, val rooms: List<ScopedRoom> = emptyList()) {
    /** Bots and group chats by newest activity, as iOS `mergedRows` lays them (bots first on a tie). */
    fun mergedRows(): List<ScopedRow> {
        if (rooms.isEmpty()) return bots.map { ScopedRow.BotRow(it) }
        val out = ArrayList<ScopedRow>(bots.size + rooms.size)
        var b = 0; var r = 0
        while (b < bots.size && r < rooms.size) {
            val botMs = ((bots[b].bot.canonical?.lastActive ?: 0.0) * 1000).toLong()
            if (botMs >= rooms[r].room.lastAt) out += ScopedRow.BotRow(bots[b++]) else out += ScopedRow.RoomRow(rooms[r++])
        }
        while (b < bots.size) out += ScopedRow.BotRow(bots[b++])
        while (r < rooms.size) out += ScopedRow.RoomRow(rooms[r++])
        return out
    }
}

data class UnifiedGatewayRoster(
    val pinned: List<ScopedBot> = emptyList(),
    val gateways: List<GatewayRosterGroup> = emptyList(),
    val hidden: List<ScopedBot> = emptyList(),
    val search: List<ScopedBot> = emptyList(),
    val isFiltered: Boolean = false,
    val byWireKey: Map<String, ScopedBot> = emptyMap(),
    /** Group chats that match Search or the Activity filter, every gateway's. */
    val searchRooms: List<ScopedRoom> = emptyList(),
    val roomsByWireKey: Map<String, ScopedRoom> = emptyMap(),
) {
    val orderedAccountKeys: List<String> get() = gateways.map { it.meta.accountKey }
    val totalBots: Int get() = byWireKey.size
}

object GatewayRosterBuilder {
    data class Source(
        val accountKey: String,
        val title: String,
        val hostAndPort: String,
        val isCloud: Boolean,
        val tone: GatewayTone,
        val statusLabel: String?,
        val isPrimary: Boolean,
        val isHydrating: Boolean,
        val bots: List<Bot>,
        val unread: Set<String>,
        /** The gateway's group chats (its own socket's, or the last it listed). */
        val rooms: List<HostedRoom> = emptyList(),
    )

    /**
     * [matches] is the Bots list's Activity filter for a gateway's bot (null: Any Time). [query] searches names, handles,
     * roles, previews and the gateway's name across every gateway.
     */
    fun build(
        sources: List<Source>,
        savedOrder: List<String>,
        query: String = "",
        matches: ((ScopedBot) -> Boolean)? = null,
        showHiddenInSearch: Boolean = false,
        /** The Activity filter for a group chat (null: Any Time). */
        roomMatches: ((ScopedRoom) -> Boolean)? = null,
    ): UnifiedGatewayRoster {
        val byKey = LinkedHashMap<String, Source>().apply { sources.forEach { putIfAbsent(it.accountKey, it) } }
        val ordered = GatewayDisambiguation.mergedOrder(savedOrder, byKey.keys.toList()).mapNotNull { byKey[it] }
        val multiple = ordered.size > 1

        // Collisions are found before filtering, so opening Search or hiding a sibling never changes an identity.
        val seenNames = HashSet<String>(); val shared = HashSet<String>()
        val gatewayNames = HashSet<String>(); val twins = HashSet<String>()
        if (multiple) for (s in ordered) {
            if (!gatewayNames.add(s.title.lowercase())) twins += s.title.lowercase()
            for (n in s.bots.map { it.name.lowercase() }.toSet()) if (!seenNames.add(n)) shared += n
        }

        val needle = query.trim().removePrefix("@").lowercase()
        val filtering = needle.isNotEmpty() || matches != null
        val pinned = ArrayList<ScopedBot>(); val hidden = ArrayList<ScopedBot>(); val all = ArrayList<ScopedBot>()
        val groups = ArrayList<GatewayRosterGroup>()
        val byWire = LinkedHashMap<String, ScopedBot>()
        val allRooms = ArrayList<ScopedRoom>(); val roomsByWire = LinkedHashMap<String, ScopedRoom>()

        for (s in ordered) {
            val gateway = if (s.title.lowercase() in twins && s.hostAndPort.isNotEmpty()) "${s.title} (${s.hostAndPort})" else s.title
            val groupBots = ArrayList<ScopedBot>()
            val seen = HashSet<String>()
            for (bot in RosterRules.sorted(s.bots)) {
                if (!seen.add(bot.profile)) continue
                val scoped = ScopedBot(
                    s.accountKey, gateway, bot, unread = bot.profile in s.unread && !bot.meta.hidden,
                    disambiguate = multiple && (bot.meta.pinned || bot.meta.hidden || filtering || bot.name.lowercase() in shared),
                )
                byWire[scoped.wireKey] = scoped
                all += scoped
                when {
                    bot.meta.hidden -> hidden += scoped
                    bot.meta.pinned -> pinned += scoped
                    else -> groupBots += scoped
                }
            }
            val labels = s.bots.associate { it.profile to it.name }
            val groupRooms = ArrayList<ScopedRoom>()
            val seenRooms = HashSet<String>()
            for (room in s.rooms.sortedWith(compareByDescending<HostedRoom> { it.lastAt }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })) {
                if (!seenRooms.add(room.key)) continue
                val scoped = ScopedRoom(s.accountKey, gateway, room, labels, disambiguate = multiple && filtering)
                roomsByWire[scoped.wireKey] = scoped
                allRooms += scoped
                groupRooms += scoped
            }
            val meta = GatewaySectionMeta(s.accountKey, s.title, s.hostAndPort, s.isCloud, s.tone, s.statusLabel, s.isPrimary, s.isHydrating, groupBots.size + groupRooms.size)
            groups += GatewayRosterGroup(meta, groupBots, groupRooms)
        }

        val search = if (!filtering) emptyList() else all.filter { item ->
            if (!showHiddenInSearch && item.bot.meta.hidden) return@filter false
            if (matches != null && !matches(item)) return@filter false
            if (needle.isEmpty()) return@filter true
            listOf(item.bot.name, item.bot.profile, item.bot.handle, item.bot.role ?: "", item.gatewayTitle, RosterRules.rowPreview(item.bot.canonical?.preview))
                .any { it.lowercase().contains(needle) }
        }
        val words = needle.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val searchRooms = if (!filtering) emptyList() else allRooms.filter { item ->
            if (roomMatches != null && !roomMatches(item)) return@filter false
            if (words.isEmpty()) return@filter true
            val hay = (listOf(item.room.name, item.gatewayTitle) + GroupWords.names(item.room, item.labels)).joinToString(" ").lowercase()
            words.all { hay.contains(it) }
        }
        return UnifiedGatewayRoster(pinned, groups, hidden, search, filtering, byWire, searchRooms, roomsByWire)
    }
}
