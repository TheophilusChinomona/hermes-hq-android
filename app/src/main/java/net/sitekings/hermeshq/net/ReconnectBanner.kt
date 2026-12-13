package net.sitekings.hermeshq.net

/**
 * [offline] The reconnect notice (upstream HermesKit/Offline/ReconnectBanner.swift, spec 3x-offline §5.1). A socket
 * error holds the notice for 4 s, so a socket that drops and comes straight back shows nothing but the header's
 * subtitle; a lost network shows it at once. It says only "Reconnecting to the computer running Hermes…" until a
 * reconnect attempt has actually failed, then why. A reconnect tried while the app was in the background ("paused")
 * says nothing.
 */
object ReconnectNotice {
    private const val PHRASE = "the computer running Hermes"
    private const val SENTENCE = "The computer running Hermes"
    const val NETWORK_DOWN = "Network unavailable. Check your network or VPN connection."
    const val RECONNECTING = "Reconnecting to $PHRASE…"

    /** The sentence for the state. `failed == false`: no reconnect attempt has failed yet in this outage. */
    fun text(networkDown: Boolean, reason: String? = null, failed: Boolean? = null, offline: Boolean = false): String {
        if (networkDown) return NETWORK_DOWN
        if (offline) return "${offlineCause(reason, failed)} HQ keeps trying."
        if (failed == false) return RECONNECTING
        return when (reason) {
            "tailscale-off" -> "Turn on Tailscale to reach $PHRASE. Reconnecting…"
            "timeout" -> "$SENTENCE is slow to answer — still trying…"
            "rate-limited" -> "$SENTENCE is busy — still trying…"
            null, "", "unreachable" -> "Can’t reach $PHRASE. Check your network or VPN connection. Reconnecting…"
            else -> "Can’t connect to $PHRASE right now. Reconnecting…"
        }
    }

    private fun offlineCause(reason: String?, failed: Boolean?): String {
        if (failed == false) return "$SENTENCE is out of reach."
        return when (reason) {
            "tailscale-off" -> "Turn on Tailscale to reach $PHRASE."
            "timeout" -> "$SENTENCE is slow to answer."
            "rate-limited" -> "$SENTENCE is busy."
            null, "", "unreachable" -> "Can’t reach $PHRASE. Check your network or VPN connection."
            else -> "Can’t connect to $PHRASE right now."
        }
    }

    /** The network sentence wears the Wi-Fi symbol, the others the reconnecting arrows. */
    fun networkSymbol(text: String): Boolean = text == NETWORK_DOWN
}

/** The header's words for the link (upstream HeaderLink): "Reconnecting…", then "Offline" after 120 s of it. */
object HeaderLink {
    const val OFFLINE_AFTER_MS = 120_000L
    /** A reconnect that finishes inside this wait shows nothing at all (upstream ReconnectWordsGate). */
    const val WORDS_DELAY_MS = 2_000L
    const val RECONNECTING = "Reconnecting…"
    const val OFFLINE = "Offline"

    /** The line for a link down since [downSince] (ms), nil while it is fine or inside the first two seconds. */
    fun words(link: GatewayConnection.Link, downSince: Long?, now: Long): String? {
        if (link !is GatewayConnection.Link.Down || downSince == null) return null
        val down = now - downSince
        return when {
            down >= OFFLINE_AFTER_MS -> OFFLINE
            down >= WORDS_DELAY_MS -> RECONNECTING
            else -> null
        }
    }
}

/** A cancellable wait, so tests can drive the 4 s hold by hand. */
fun interface NoticeTimer { fun cancel() }

/** The notice's state machine; [show] and [clear] put the sentence on screen and take it down. */
class ReconnectBanner(
    private val holdMs: Long = HOLD_MS,
    private val schedule: (Long, () -> Unit) -> NoticeTimer,
    private val offline: () -> Boolean = { false },
    private val show: (String) -> Unit,
    private val clearView: () -> Unit,
) {
    private var networkDown = false
    private var failed = false
    private var reason: String? = null
    private var openAttempt = 0
    private var holdTimer: NoticeTimer? = null
    private var stopped = false

    /** The sentence on show ("" = none). */
    var shown = ""
        private set

    private fun cancelHold() { holdTimer?.cancel(); holdTimer = null }

    private fun render() {
        if (stopped || reason == "paused") return
        val next = ReconnectNotice.text(networkDown, reason, failed, offline())
        if (next == shown) return
        shown = next
        show(next)
    }

    private fun clear() {
        cancelHold()
        if (shown.isEmpty()) return
        shown = ""
        clearView()
    }

    /** A gateway socket failed: the open one dropping (its own attempt number), or a reconnect attempt (a later one). */
    fun socketError(attempt: Int? = null) {
        if ((attempt ?: openAttempt) > openAttempt) failed = true
        if (shown.isNotEmpty()) return render()
        if (holdTimer != null || stopped) return
        holdTimer = schedule(holdMs) {
            holdTimer = null
            render()
        }
    }

    /** The connection could not open a socket and says why; "paused" is the app in the background. */
    fun failure(reason: String?) {
        this.reason = reason
        if (reason == "paused") return
        failed = true
        if (shown.isNotEmpty()) render()
    }

    fun foreground() { if (reason == "paused") reason = null }

    fun network(reachable: Boolean) {
        networkDown = !reachable
        if (reachable) return clear()
        cancelHold()
        render()
    }

    fun open(attempt: Int? = null) {
        if (attempt != null) openAttempt = attempt
        networkDown = false; failed = false; reason = null
        clear()
    }

    /** The header's reading changed (a retry cycle turned offline): a notice on show says so too. */
    fun refresh() { if (shown.isNotEmpty()) render() }

    /** Signed out: the notice goes for good. */
    fun stop() { clear(); stopped = true }

    val isStopped: Boolean get() = stopped

    companion object {
        /** A dropped socket that is back within this long raises no notice. */
        const val HOLD_MS = 4_000L
        /** How long one sentence stays before it leaves by itself (upstream ConnectionBanner.stay). */
        const val STAY_MS = 6_000L
    }
}
