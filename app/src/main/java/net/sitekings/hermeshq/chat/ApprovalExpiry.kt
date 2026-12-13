package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.obj
import kotlin.math.ceil

/** The approval card's countdown (upstream `ApprovalExpiry`, W:src/approval-expiry.ts). Times are seconds. */
object ApprovalExpiry {
    const val DEFAULT_TIMEOUT = 300.0
    const val EXPIRED = "Expired"

    /** "Expires within 0:42", "Expires within 4 min", "Expires within 2 h", or "Expired". */
    fun label(seenAt: Double, timeout: Double, now: Double): String {
        val remaining = seenAt + timeout - now
        if (remaining.isNaN() || remaining <= 0) return EXPIRED
        val left = ceil(minOf(remaining, 365.0 * 100.0 * 86_400.0)).toLong()
        if (left <= 0) return EXPIRED
        if (left > 99 * 60) return "Expires within ${ceil(left / 3600.0).toLong()} h"
        if (left > 90) return "Expires within ${ceil(left / 60.0).toLong()} min"
        return "Expires within %d:%02d".format(left / 60, left % 60)
    }

    /** A countdown whose timeout was read before it was due waits at 0:00 until a fresh read agrees. */
    fun countdown(seenAt: Double, timeout: Double?, readAt: Double?, now: Double): Pair<String, Boolean> {
        if (timeout == null || readAt == null) return "" to false
        val due = seenAt + timeout
        val stale = now >= due && readAt < due
        val text = label(seenAt, timeout, now)
        return (if (stale && text == EXPIRED) "Expires within 0:00" else text) to stale
    }

    /** `approvals.timeout` from a `/api/config` answer: absent or non-positive → 300. */
    fun timeout(config: JsonElement?): Double {
        val v = config.asObj()?.obj("approvals")?.get("timeout") as? JsonPrimitive ?: return DEFAULT_TIMEOUT
        val d = v.content.toDoubleOrNull() ?: return DEFAULT_TIMEOUT
        return if (d.isFinite() && d > 0) d else DEFAULT_TIMEOUT
    }
}
