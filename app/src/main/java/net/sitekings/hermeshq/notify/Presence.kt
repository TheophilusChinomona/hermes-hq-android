package net.sitekings.hermeshq.notify

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** [presence] Which tools use the bot's computer (upstream HermesKit/Presence/PresenceRules.swift ScreenTools). */
object ScreenTools {
    private val prefixes = listOf("computer_use", "browser_")

    /** Case-sensitive, as on the web; null and "" are not screen tools. */
    fun isScreenTool(name: String?): Boolean = !name.isNullOrEmpty() && prefixes.any { name.startsWith(it) }
    fun isBrowserTool(name: String?): Boolean = name?.startsWith("browser_") == true

    /** One notice per bot in this long. */
    const val NOTICE_COOLDOWN_MS = 30_000L
    /** A notice left alone leaves after this long. */
    const val NOTICE_MS = 8_000L
}

/**
 * Whether a `tool.start` raises the "<bot> is using its browser / screen" notice, and which (upstream NoticeGate): the
 * web's checks in the web's order. The reason a notice is not shown is a log word, never shown to the person.
 */
class NoticeGate {
    data class Input(
        val replayed: Boolean,
        val toolName: String?,
        /** null: no bot owns the session. */
        val profile: String?,
        /** The bot's switch ("Alert When It Uses Its Computer"). */
        val noticeOn: Boolean,
        /** The bot of the chat on screen, null when no chat is on screen. */
        val visibleChatProfile: String?,
        val screenViewerOpen: Boolean = false,
        val watchingThisBrowser: Boolean = false,
        val canWatchScreen: Boolean = true,
    )

    sealed class Outcome {
        data class None(val reason: String) : Outcome()
        data object Browser : Outcome()
        data object Screen : Outcome()
    }

    private val last = HashMap<String, Long>()

    fun decide(input: Input, now: Long): Outcome {
        if (input.replayed) return Outcome.None("replayed")
        if (!ScreenTools.isScreenTool(input.toolName)) return Outcome.None("not a screen tool")
        val profile = input.profile?.takeIf { it.isNotEmpty() } ?: return Outcome.None("no owner")
        if (!input.noticeOn) return Outcome.None("off for this bot")
        val browser = ScreenTools.isBrowserTool(input.toolName)
        // The chat's own browser card already says it there.
        if (browser && input.visibleChatProfile == profile) return Outcome.None("its chat is on screen")
        if (!browser && !input.canWatchScreen) return Outcome.None("no screen viewer")
        if (input.screenViewerOpen) return Outcome.None("screen viewer open")
        last[profile]?.let { if (now - it < ScreenTools.NOTICE_COOLDOWN_MS) return Outcome.None("cooldown") }
        last[profile] = now
        // As on the web, the cooldown is stamped before this check.
        if (browser && input.watchingThisBrowser) return Outcome.None("already watching")
        return if (browser) Outcome.Browser else Outcome.Screen
    }

    fun reset() = last.clear()
}

/** The notice on show, and the viewer its Watch opened. */
class PresenceState {
    data class Alert(val profile: String, val name: String, val screen: Boolean, val serial: Long) {
        /** The exact words (upstream PresenceNotice.message). */
        val message: String get() = if (screen) "$name is using its screen" else "$name is using its browser"
        val hint: String get() = if (screen) "Opens its screen" else "Opens its browser"
    }

    private val _notice = MutableStateFlow<Alert?>(null)
    val notice: StateFlow<Alert?> = _notice
    /** Watch was tapped: the viewer for this alert is open over the app. */
    val watching = MutableStateFlow<Alert?>(null)
    private var serial = 0L

    fun show(profile: String, name: String, screen: Boolean) { _notice.value = Alert(profile, name, screen, ++serial) }

    fun dismiss(serial: Long? = null) {
        val current = _notice.value ?: return
        if (serial == null || current.serial == serial) _notice.value = null
    }

    companion object { const val WATCH = "Watch" }
}
