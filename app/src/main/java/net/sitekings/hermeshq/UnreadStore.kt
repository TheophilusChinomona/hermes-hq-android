package net.sitekings.hermeshq

import android.content.Context
import net.sitekings.hermeshq.model.Bot

/**
 * Device-local bot unread dots (spec 02 §4): a baseline of each Bot Chat's last activity; a newer activity
 * marks it unread. The first sight of a bot only records its baseline, so a fresh install shows no dots.
 */
class UnreadStore(context: Context) {
    private val prefs = context.getSharedPreferences("unread", Context.MODE_PRIVATE)

    private fun k(account: String, profile: String) = "${net.sitekings.hermeshq.gateways.AccountScope.id(account)}|$profile"

    @Synchronized
    fun update(account: String, bots: List<Bot>, openChatKey: String?): Set<String> {
        val e = prefs.edit()
        val out = HashSet<String>()
        for (b in bots) {
            val c = b.canonical ?: continue
            val stamp = c.lastActive ?: continue
            val key = k(account, b.profile)
            val baseline = prefs.getLong("b|$key", -1L)
            val stampMs = (stamp * 1000).toLong()
            val open = openChatKey == "${b.profile}/${c.openId}"
            val isUnread = when {
                open -> false
                baseline >= 0 && stampMs > baseline && (c.messageCount ?: 1) != 0L -> true
                else -> prefs.getBoolean("u|$key", false)
            }
            e.putBoolean("u|$key", isUnread)
            e.putLong("b|$key", maxOf(baseline, stampMs))
            if (isUnread && !b.meta.hidden) out += b.profile
        }
        e.apply()
        return out
    }

    @Synchronized
    fun markRead(account: String, bot: Bot, nowMs: Long): Set<String> {
        // Move the baseline past what was read too, or the next roster (whose activity is newer than the last
        // baseline) brings the dot straight back.
        val key = k(account, bot.profile)
        val seen = maxOf(prefs.getLong("b|$key", -1L), ((bot.canonical?.lastActive ?: 0.0) * 1000).toLong(), nowMs)
        prefs.edit().putLong("b|$key", seen).commit()
        return mark(account, bot, false)
    }

    /** The row menu's Mark as Unread: the dot stays until the bot's chat is opened (or Mark as Read). */
    @Synchronized
    fun markUnread(account: String, bot: Bot): Set<String> = mark(account, bot, true)

    /** [all-gateways] What this phone last saw of [profile]'s Bot Chat on [account], in epoch ms (null: never seen). */
    @Synchronized
    fun baselineMs(account: String, profile: String): Long? = prefs.getLong("b|${k(account, profile)}", -1L).takeIf { it >= 0 }

    /** [all-gateways] The bots of [account] still unread on this phone (its own dots, kept while another gateway is in use). */
    @Synchronized
    fun unreadSet(account: String): Set<String> = prefs.all.filter { it.key.startsWith("u|${net.sitekings.hermeshq.gateways.AccountScope.id(account)}|") && it.value == true }
        .map { it.key.substringAfterLast('|') }.toSet()

    private fun mark(account: String, bot: Bot, unread: Boolean): Set<String> {
        prefs.edit().putBoolean("u|${k(account, bot.profile)}", unread).commit()
        return prefs.all.filter { it.key.startsWith("u|${net.sitekings.hermeshq.gateways.AccountScope.id(account)}|") && it.value == true }
            .map { it.key.substringAfterLast('|') }.toSet()
    }
}
