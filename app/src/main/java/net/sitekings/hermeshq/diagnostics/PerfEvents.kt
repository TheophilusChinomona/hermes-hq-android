package net.sitekings.hermeshq.diagnostics

/**
 * [perf-returns] One dial's steps for the phone's performance log (upstream HermesKit/Net/ConnectSteps.swift), so a
 * slow return can be pinned on the ticket or the socket's handshake. Content-free: durations and a failure code only.
 *
 *   connect: ticket 412 ms, handshake 690 ms, total 1105 ms (return after 312 s, active to ready 1180 ms)
 *   connect failed (timeout): wait 1500 ms, ticket 15003 ms (auth refreshed), total 16505 ms (first)
 */
data class ConnectSteps(
    /** The back-off waited out before the dial. */
    val waitedMs: Long = 0,
    /** Minting the socket ticket. */
    val ticketMs: Long? = null,
    /** The ticket waited for a credentials refresh. */
    val refreshed: Boolean = false,
    /** The socket's upgrade and the gateway's first frame (`gateway.ready`), together. */
    val handshakeMs: Long? = null,
    val totalMs: Long = 0,
    /** No socket was ever ready on this connection yet: the launch's (or a sign-in's) first dial. */
    val first: Boolean = false,
    /** The app had been in the background this long before the return that led to this dial. */
    val awayMs: Long? = null,
    /** From the app coming to the front to this dial's end. */
    val sinceActiveMs: Long? = null,
) {
    /** "connect: …" when the gateway said ready (`outcome == "ok"`), else "connect failed (<code>): …". */
    fun line(outcome: String): String {
        val parts = ArrayList<String>()
        if (waitedMs > 0) parts += "wait $waitedMs ms"
        ticketMs?.let { parts += "ticket $it ms" + if (refreshed) " (auth refreshed)" else "" }
        handshakeMs?.let { parts += "handshake $it ms" }
        parts += "total $totalMs ms"
        val context = ArrayList<String>()
        if (first) context += "first"
        awayMs?.let { context += "return after ${Math.round(it / 1000.0)} s" }
        sinceActiveMs?.let { context += "active to ${if (outcome == "ok") "ready" else "failure"} $it ms" }
        val head = if (outcome == "ok") "connect" else "connect failed (${code(outcome)})"
        return head + ": " + parts.joinToString(", ") + if (context.isEmpty()) "" else " (" + context.joinToString(", ") + ")"
    }

    companion object {
        private val CODE = Regex("^[A-Za-z][A-Za-z_-]{0,30}(-\\d{1,5})?$")

        /**
         * A failure code as the log keeps it ("timeout", "auth-rejected", "rpc-4001", "IOException"): words of letters
         * and dashes with at most a short number after them. Anything else (a server's sentence, a token) reads "other".
         */
        fun code(raw: String): String = raw.trim().takeIf { CODE.matches(it) } ?: "other"
    }
}

/**
 * The performance log's other lines (upstream DiagnosticLog's callers): built here, so each is content-free by
 * construction (tags, counts, durations and codes; never a token, a message's text, an address or a name) and its
 * redaction can be tested.
 */
object PerfEvents {
    /** "connection ready", "connection down (timeout)": the gateway in use's link, as it changes. */
    fun connection(state: String, reason: String? = null): String = "connection $state" + (reason?.let { " (${ConnectSteps.code(it)})" } ?: "")

    /** "auth refresh (cookie): renewed in 220 ms", "auth refresh (nous) failed (unavailable) in 8000 ms". */
    fun authRefresh(what: String, ms: Long, failure: String? = null, how: String = "renewed"): String =
        if (failure == null) "auth refresh ($what): $how in $ms ms" else "auth refresh ($what) failed (${ConnectSteps.code(failure)}) in $ms ms"

    /** "open #1a2b3c: first page 40 rows in 310 ms", or its failure with the error's code. */
    fun historyOpened(storedId: String, rows: Int?, ms: Long, failure: String? = null): String =
        if (failure == null) "open ${AppLog.tag(storedId)}: first page ${rows ?: 0} rows in $ms ms"
        else "open ${AppLog.tag(storedId)}: first page failed after $ms ms (${ConnectSteps.code(failure)})"

    /** "send #1a2b3c: accepted in 95 ms (queued)", or refused with the gateway's code. */
    fun sendAnswered(runtime: String?, ms: Long, queued: Boolean, failure: String? = null): String =
        "send ${AppLog.tag(runtime)}: " + (if (failure == null) "accepted" else "refused (${ConnectSteps.code(failure)})") +
            " in $ms ms" + if (queued) " (queued)" else ""

    /** "turn #1a2b3c: first reply after 1830 ms". */
    fun firstReply(runtime: String?, ms: Long): String = "turn ${AppLog.tag(runtime)}: first reply after $ms ms"

    fun ms(sinceNanos: Long): Long = (System.nanoTime() - sinceNanos) / 1_000_000
}
