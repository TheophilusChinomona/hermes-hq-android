package net.sitekings.hermeshq.actions

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.sitekings.hermeshq.model.SessionRow

/**
 * [chats-under] Each bot's own chats listed under its row on the Bots page (upstream `BotChatsUnder.swift`): Off (the
 * default), Active (working or unread), Pinned Only, or Pinned + Recent with 1, 2, 3 or 5 recent chats. Filter › Chats
 * Under Bots picks it for every bot; a bot's hold menu can set its own.
 */
enum class BotChatsMode(val wire: String, val title: String, val detail: String?) {
    OFF("off", "Off", "Only chats you choose to show under a bot"),
    ACTIVE("active", "Active", "Working, waiting for you, or unread"),
    PINNED("pinned", "Pinned Only", "Chats you pin"),
    RECENT("recent", "Pinned + Recent", null),
}

data class BotChatsChoice(val mode: BotChatsMode, val count: Int = STANDARD_COUNT) {
    /** Stored as "off", "pinned" or "recent:2". */
    val stored: String get() = if (mode == BotChatsMode.RECENT) "recent:$count" else mode.wire

    /** The Filter menu's value: "Off", "Pinned only", "Pinned + 2 recent". */
    val summary: String get() = when (mode) {
        BotChatsMode.OFF -> "Off"
        BotChatsMode.ACTIVE -> "Active chats"
        BotChatsMode.PINNED -> "Pinned only"
        BotChatsMode.RECENT -> "Pinned + $count recent"
    }

    companion object {
        val COUNTS = listOf(1, 2, 3, 5)
        const val STANDARD_COUNT = 2
        val INITIAL = BotChatsChoice(BotChatsMode.OFF)

        fun parse(stored: String?): BotChatsChoice? {
            val parts = stored?.split(":", limit = 2) ?: return null
            val mode = BotChatsMode.entries.firstOrNull { it.wire == parts[0] } ?: return null
            val n = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in COUNTS } ?: STANDARD_COUNT
            return BotChatsChoice(mode, n)
        }
    }
}

object BotChatsUnder {
    /** Pinned (or active) chats shown at most, so one bot doesn't take the page. */
    const val MAX_PINNED = 5

    fun isActive(r: SessionRow) = r.isActive || r.unread

    /**
     * `rows`: the Sessions list. The bot's pinned chats (up to [MAX_PINNED]), then for Pinned + Recent its newest others;
     * Active lists unread or working chats. `more`: the bot's chats not shown.
     */
    fun pick(rows: List<SessionRow>, profile: String, choice: BotChatsChoice): Pair<List<SessionRow>, Int> {
        if (choice.mode == BotChatsMode.OFF) return emptyList<SessionRow>() to 0
        val own = rows.filter { it.profile == profile && !it.archived && !it.isBackgroundRun }.sortedByDescending { it.sortTime }
        val shown = when (choice.mode) {
            BotChatsMode.ACTIVE -> own.filter(::isActive).take(MAX_PINNED)
            else -> {
                val pinned = own.filter { it.pinned }.take(MAX_PINNED)
                if (choice.mode == BotChatsMode.RECENT) pinned + own.filter { !it.pinned }.take(choice.count) else pinned
            }
        }
        return shown to (own.size - shown.size)
    }
}

/** The choices, kept on this device: one for every bot, and any bot's own. */
class BotChatsPrefs private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("bots-chats-under", Context.MODE_PRIVATE)
    private val _all = MutableStateFlow(BotChatsChoice.parse(prefs.getString(ALL, null)) ?: BotChatsChoice.INITIAL)
    val all: StateFlow<BotChatsChoice> = _all
    private val _own = MutableStateFlow(readOwn())
    val own: StateFlow<Map<String, BotChatsChoice>> = _own

    private fun readOwn() = prefs.all.filterKeys { it.startsWith(BOT) }
        .mapNotNull { (k, v) -> BotChatsChoice.parse(v as? String)?.let { k.removePrefix(BOT) to it } }.toMap()

    fun choice(profile: String): BotChatsChoice = _own.value[profile] ?: _all.value

    fun setAll(choice: BotChatsChoice) { prefs.edit().putString(ALL, choice.stored).apply(); _all.value = choice }

    /** A bot's own choice; null follows every bot's. */
    fun setOwn(profile: String, choice: BotChatsChoice?) {
        prefs.edit().apply { if (choice == null) remove(BOT + profile) else putString(BOT + profile, choice.stored) }.apply()
        _own.value = readOwn()
    }

    companion object {
        private const val ALL = "all"
        private const val BOT = "bot|"
        @Volatile private var shared: BotChatsPrefs? = null
        fun get(context: Context): BotChatsPrefs = shared ?: synchronized(this) { shared ?: BotChatsPrefs(context.applicationContext).also { shared = it } }
    }
}
