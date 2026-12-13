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
    /** Bots muted on this device: profile → until (epoch ms; [FOREVER] for Always). Past times are dropped on read. */
    val muted: StateFlow<Map<String, Long>> = _muted

    private fun readMutes(now: Long = System.currentTimeMillis()): Map<String, Long> =
        prefs.all.filterKeys { it.startsWith(MUTE) }.mapNotNull { (k, v) -> (v as? Long)?.takeIf { it > now }?.let { k.removePrefix(MUTE) to it } }.toMap()

    fun isMuted(profile: String, now: Long = System.currentTimeMillis()): Boolean = (_muted.value[profile] ?: 0L) > now

    /** Mutes a bot's alerts until `until` (epoch ms), or unmutes it with null. */
    fun setMuted(profile: String, until: Long?) {
        prefs.edit().apply { if (until == null) remove(MUTE + profile) else putLong(MUTE + profile, until) }.apply()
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
    }
}
