package net.sitekings.hermeshq.notify

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Notification choices: keep the gateway connection open in the background, and show message text in alerts. */
class AlertPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("alerts", Context.MODE_PRIVATE)
    private val _keepConnected = MutableStateFlow(prefs.getBoolean(KEEP, true))
    val keepConnected: StateFlow<Boolean> = _keepConnected
    private val _previews = MutableStateFlow(prefs.getBoolean(PREVIEWS, true))
    val previews: StateFlow<Boolean> = _previews

    fun setKeepConnected(on: Boolean) { prefs.edit().putBoolean(KEEP, on).apply(); _keepConnected.value = on }
    fun setPreviews(on: Boolean) { prefs.edit().putBoolean(PREVIEWS, on).apply(); _previews.value = on }

    private val _muted = MutableStateFlow(readMutes())
    /**
     * Bots muted on this device, each gateway's apart ([all-gateways]: "default" muted on one gateway is not muted on
     * another): "<gateway scope>|profile" → until (epoch ms; [FOREVER] for Always). Past times are dropped on read. Read one
     * with [lookup].
     */
    val muted: StateFlow<Map<String, Long>> = _muted

    private fun readMutes(now: Long = System.currentTimeMillis()): Map<String, Long> =
        prefs.all.filterKeys { it.startsWith(MUTE) }.mapNotNull { (k, v) -> (v as? Long)?.takeIf { it > now }?.let { k.removePrefix(MUTE) to it } }.toMap()

    fun isMuted(account: String?, profile: String, now: Long = System.currentTimeMillis()): Boolean = (lookup(_muted.value, account, profile) ?: 0L) > now

    /** Mutes a bot's alerts on [account] until `until` (epoch ms), or unmutes it with null. */
    fun setMuted(account: String?, profile: String, until: Long?) {
        account ?: return
        prefs.edit().apply {
            if (until == null) remove(MUTE + scoped(account, profile)) else putLong(MUTE + scoped(account, profile), until)
            remove(MUTE + profile) // an unscoped mute from before gateways were kept apart gives way to the choice made now
        }.apply()
        _muted.value = readMutes()
    }

    /**
     * Mutes saved before they were kept per gateway applied on every gateway: once the saved gateways are known, each such
     * mute is kept for each of them, so nothing that was quiet starts alerting.
     */
    fun adoptUnscopedMutes(accountKeys: Collection<String>) {
        val legacy = prefs.all.filter { (k, v) -> k.startsWith(MUTE) && '|' !in k.removePrefix(MUTE) && v is Long }
        if (legacy.isEmpty() || accountKeys.isEmpty()) return
        prefs.edit().apply {
            for ((k, v) in legacy) {
                val profile = k.removePrefix(MUTE)
                accountKeys.forEach { a -> if (!prefs.contains(MUTE + scoped(a, profile))) putLong(MUTE + scoped(a, profile), v as Long) }
                remove(k)
            }
        }.commit()
        _muted.value = readMutes()
    }

    /** The row menu's Mute durations (upstream `BotExtrasRules.menuMuteChoices`): For 1 Hour, For 8 Hours, For 1 Week, Always. */
    enum class MuteChoice(val title: String, val millis: Long?) {
        HOUR("For 1 Hour", 3_600_000L), HOURS8("For 8 Hours", 8 * 3_600_000L), WEEK("For 1 Week", 7 * 24 * 3_600_000L), ALWAYS("Always", null);

        fun until(now: Long = System.currentTimeMillis()): Long = millis?.let { now + it } ?: FOREVER
    }

    companion object {
        const val FOREVER = Long.MAX_VALUE
        private const val KEEP = "keep_connected"
        private const val PREVIEWS = "previews"
        private const val MUTE = "mute|"

        private fun scoped(account: String, profile: String) = net.sitekings.hermeshq.gateways.AccountScope.id(account) + "|" + profile

        /** [account]'s mute for [profile] in [mutes] (an unscoped one from before still counts until it is adopted). */
        fun lookup(mutes: Map<String, Long>, account: String?, profile: String): Long? {
            val own = account?.let { mutes[scoped(it, profile)] }
            val old = mutes[profile]
            return if (own == null) old else if (old == null) own else maxOf(own, old)
        }
    }
}
