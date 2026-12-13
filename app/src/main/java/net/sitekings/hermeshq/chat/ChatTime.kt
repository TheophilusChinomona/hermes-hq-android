package net.sitekings.hermeshq.chat

import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * Dates, times and runs in the transcript (upstream `ChatRow` "Runs, corners, tails, times, gaps" and "Time and day
 * labels"): a centred separator at the first timed message, a local date change or a gap of 30 minutes; two messages
 * join a run when they share a role and come within 5 minutes; the run's last bubble carries the tail and the time.
 */
object ChatTime {
    const val RUN_SECONDS = 300.0
    const val DAY_GAP_SECONDS = 1800.0

    /** "9:14 AM" in the locale's hour cycle. */
    fun clock(seconds: Double, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String =
        DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(Instant.ofEpochMilli((seconds * 1000).toLong()).atZone(zone))
            .replace(' ', ' ')

    /** "Today", "Yesterday", "Sep 26" (with the year when not this year). */
    fun dayName(seconds: Double, now: Double, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        val day = localDay(seconds, zone)
        val today = localDay(now, zone)
        if (day == today) return "Today"
        if (day == today.minusDays(1)) return "Yesterday"
        val pattern = if (day.year == today.year) "MMM d" else "MMM d, yyyy"
        return DateTimeFormatter.ofPattern(pattern, locale).format(day)
    }

    fun localDay(seconds: Double, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli((seconds * 1000).toLong()).atZone(zone).toLocalDate()

    /** A separator goes at the first timed message, a local date change, or after a gap of 30 minutes. */
    fun needsBreak(previous: Double?, current: Double, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        if (previous == null) return true
        return current - previous >= DAY_GAP_SECONDS || localDay(previous, zone) != localDay(current, zone)
    }

    /** "Today 9:14 AM" on a date change or the first message; "11:09 AM" after a gap within the same day. */
    fun separator(previous: Double?, current: Double, now: Double, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String? {
        if (!needsBreak(previous, current, zone)) return null
        val sameDay = previous != null && localDay(previous, zone) == localDay(current, zone)
        return if (sameDay) clock(current, zone, locale) else "${dayName(current, now, zone, locale)} ${clock(current, zone, locale)}"
    }

    /** Two messages join a run: the same (non-system) role, each within 300 s of the one before. */
    fun joins(a: ChatMessage, b: ChatMessage): Boolean {
        if (a.role != b.role || a.role == ChatMessage.Role.SYSTEM || a.systemNotice || b.systemNotice) return false
        if (a.deliveryFrom != b.deliveryFrom) return false
        val ta = a.timestamp ?: return true
        val tb = b.timestamp ?: return true
        return tb - ta <= RUN_SECONDS
    }

    /** What the transcript draws around one message (oldest-first [messages]). */
    data class Layout(
        /** The centred day/time line above it, or null. */
        val separator: String?,
        /** It continues the run above (a tighter gap). */
        val joinsAbove: Boolean,
        /** It is the last in its run: its last bubble has the tail (and, on a reply, the time). */
        val endsRun: Boolean,
    )

    fun layout(messages: List<ChatMessage>, now: Double, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): Map<String, Layout> {
        val out = HashMap<String, Layout>(messages.size * 2)
        var lastTime: Double? = null
        for ((i, m) in messages.withIndex()) {
            val t = m.timestamp?.takeIf { it > 0 }
            val sep = if (t != null && !m.systemNotice) separator(lastTime, t, now, zone, locale) else null
            if (t != null) lastTime = t
            val prev = messages.getOrNull(i - 1)
            val next = messages.getOrNull(i + 1)
            val nextSep = next?.timestamp?.takeIf { it > 0 }?.let { nt -> needsBreak(t ?: lastTime, nt, zone) } ?: false
            val joinsAbove = sep == null && prev != null && joins(prev, m)
            val endsRun = next == null || nextSep || !joins(m, next)
            out[m.id] = Layout(sep, joinsAbove, endsRun)
        }
        return out
    }

    /** The newest time a message carries (its own, else its last text part's). */
    fun time(m: ChatMessage): Double? = m.timestamp ?: m.parts.filterIsInstance<Part.Text>().lastOrNull()?.timestamp
}
