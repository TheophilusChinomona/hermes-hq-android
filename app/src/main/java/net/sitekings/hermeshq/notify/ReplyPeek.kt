package net.sitekings.hermeshq.notify

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** One peek: the bot's name, the reply, the chat's title beside the name (empty: none), and the chat a tap opens. */
data class PeekAlert(val name: String, val body: String, val chat: String = "", val target: ChatTarget)

/**
 * The in-app counterpart of a notification banner (upstream App/Notifications/ReplyPeek.swift): another chat's
 * finished reply drops in under the status bar while HQ is on screen. A second reply while it shows takes its place and
 * counts the others ("+1"), so replies never stack up over the chat. It leaves by itself after [SHOWN_FOR_MS].
 */
class ReplyPeekState {
    data class Shown(val alert: PeekAlert, val others: Int, val serial: Long)

    private val _shown = MutableStateFlow<Shown?>(null)
    val shown: StateFlow<Shown?> = _shown
    private var serial = 0L

    val isShowing: Boolean get() = _shown.value != null

    fun show(alert: PeekAlert) {
        val current = _shown.value
        val others = when {
            current == null -> 0
            current.alert.target.key == alert.target.key -> current.others
            else -> current.others + 1
        }
        _shown.value = Shown(alert, others, ++serial)
    }

    /** Sends the peek away; with [serial], only if that one is still the one on show. */
    fun dismiss(serial: Long? = null) {
        val current = _shown.value ?: return
        if (serial == null || current.serial == serial) _shown.value = null
    }

    companion object {
        /** The iPhone's time on screen (twice that with TalkBack). */
        const val SHOWN_FOR_MS = 4_500L

        /** What TalkBack reads: "Ivy replied in Landing page: …, and 1 more reply". */
        fun spoken(alert: PeekAlert, others: Int): String {
            val place = if (alert.chat.isEmpty() || alert.chat == alert.name) "" else " in ${alert.chat}"
            val more = if (others > 0) ", and $others more ${if (others == 1) "reply" else "replies"}" else ""
            return if (alert.body.isEmpty()) "${alert.name} replied$place$more" else "${alert.name} replied$place: ${alert.body}$more"
        }
    }
}
