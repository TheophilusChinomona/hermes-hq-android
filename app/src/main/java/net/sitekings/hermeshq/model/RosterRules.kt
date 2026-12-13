package net.sitekings.hermeshq.model

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Naming, preview and time rules shared by the Bots and Sessions lists (spec 02 §4, §6). */
object RosterRules {

    fun botName(profile: String, metaTitle: String?, displayName: String?): String {
        metaTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        displayName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return readableProfile(profile)
    }

    /** `default` → Hermes; `research-buddy` → Research Buddy. */
    fun readableProfile(profile: String): String {
        if (profile == "default") return "Hermes"
        val spaced = profile.replace(Regex("[-_]+"), " ").trim()
        val sb = StringBuilder(spaced.length)
        var prevWord = false
        for (c in spaced) {
            val isWord = c.isLetterOrDigit() || c == '_'
            sb.append(if (isWord && !prevWord) c.uppercaseChar() else c)
            prevWord = isWord
        }
        return sb.toString()
    }

    private val deliveryPrefix = Regex("""^\s*(?:\[\s*)?Message from (?:agent '[^']+'|🤖[^:\]]+)\]?:?\s*""", RegexOption.IGNORE_CASE)
    private val deliverySender = Regex("""^Message from (?:agent '([^']+)'|🤖\s*([^\s(@]+))""", RegexOption.IGNORE_CASE)
    private val modelSwitch = Regex("""^\s*\[System: The active model for this chat has changed to ([^\s\]…]+)""", RegexOption.IGNORE_CASE)
    private val runContext = Regex("""\n?#{1,3}\s*Run Context[\s\S]*$""")
    private val bracketNote = Regex("""\[\s*(?:system(?: note)?|runtime note|note to self|context|internal)\s*:[^\]]*(?:\]|$)""", RegexOption.IGNORE_CASE)
    private val sentinels = Regex("""\[\s*(?:SILENT|CRON_FAILURE|NO_REPLY|SYSTEM)\s*\]""", RegexOption.IGNORE_CASE)
    private val machineTag = Regex("""^\s*<([A-Za-z][\w-]*)>[\s\S]*?</\1>\s*""")
    private val kanbanTask = Regex("""work kanban task t_\S+""", RegexOption.IGNORE_CASE)

    /** The handle a delivered message came from, if any. */
    fun deliverySender(raw: String?): String? {
        val m = deliverySender.find(raw?.trim() ?: return null) ?: return null
        val h = (m.groupValues[1].ifEmpty { m.groupValues[2] }).trim().lowercase()
        return if (h == "default") "hermes" else h
    }

    /** The cleaned one-line preview (spec 02 §4 "Preview text pipeline", step 2). */
    fun rowPreview(raw: String?): String {
        var s = raw ?: return ""
        modelSwitch.find(s)?.let { m ->
            return "Model changed to ${m.groupValues[1].substringAfterLast('/')}"
        }
        if (s.trimStart().startsWith("[System: The active model", ignoreCase = true)) return "Model changed"
        s = deliveryPrefix.replace(s, "")
        s = runContext.replace(s, "")
        s = bracketNote.replace(s, "")
        s = sentinels.replace(s, "")
        while (true) {
            val next = machineTag.replace(s, "")
            if (next == s) break
            s = next
        }
        s = kanbanTask.replace(s, "Kanban task")
        s = stripMarkdown(s)
        s = s.replace("|", " · ")
        return s.replace(Regex("\\s+"), " ").trim()
    }

    fun stripMarkdown(input: String): String {
        var s = input
        s = s.replace(Regex("```[a-zA-Z0-9_+-]*"), "")
        s = s.replace(Regex("`([^`]*)`"), "$1").replace("`", "")
        s = s.replace(Regex("""!\[([^\]]*)\]\([^)]*\)?"""), "$1")
        s = s.replace(Regex("""\[([^\]]*)\]\([^)]*\)?"""), "$1")
        s = s.replace(Regex("""(\*\*|__|~~)(.+?)\1"""), "$2")
        s = s.replace(Regex("""(?<![\w*])[*_](\S(?:.*?\S)?)[*_](?![\w*])"""), "$1")
        s = s.replace(Regex("""\*\*|~~"""), "")
        s = s.replace(Regex("""(?m)^\s{0,3}#{1,6}\s+"""), "")
        s = s.replace(Regex("""(?m)^\s*>\s?"""), "")
        s = s.replace(Regex("""(?m)^\s*(?:[-*+]|\d+[.)])\s+"""), "")
        s = s.replace(Regex("""(?m)^\s*\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)*\|?\s*$"""), "")
        return s
    }

    /** `listTime` (spec 02 §4): "9:05 AM", "Yesterday", "Mon", "Aug 7", "Aug 7, 2025". */
    fun listTime(epochMs: Long, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        if (epochMs <= 0) return ""
        val then = Instant.ofEpochMilli(epochMs).atZone(zone)
        val today = now.atZone(zone).toLocalDate()
        val day = then.toLocalDate()
        val locale = Locale.getDefault()
        return when {
            !day.isBefore(today) -> then.format(DateTimeFormatter.ofPattern("h:mm a", locale))
            day == today.minusDays(1) -> "Yesterday"
            ChronoUnit.DAYS.between(day, today) <= 6 -> then.format(DateTimeFormatter.ofPattern("EEE", locale))
            day.year == today.year -> then.format(DateTimeFormatter.ofPattern("MMM d", locale))
            else -> then.format(DateTimeFormatter.ofPattern("MMM d, yyyy", locale))
        }
    }

    /** Pinned first, then newest; a stable sort keeps the roster's order for ties. */
    fun sorted(bots: List<Bot>): List<Bot> =
        bots.sortedWith(compareByDescending<Bot> { it.meta.pinned }.thenByDescending { it.sortTime })

    /**
     * The phone's Sessions list today (upstream HermesKit/Model/SessionListPipeline.swift, [sessions-shape]): by the
     * calendar day of the row's own time, Today, Yesterday, This Week (the five days before) and Older.
     */
    fun recentPart(epochMs: Long, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        if (epochMs <= 0) return "Older"
        val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate(), now.atZone(zone).toLocalDate())
        return when {
            days <= 0 -> "Today"
            days == 1L -> "Yesterday"
            days < 7 -> "This Week"
            else -> "Older"
        }
    }
    val recentParts = listOf("Today", "Yesterday", "This Week", "Older")

    /** The Sessions list's date groups with a 4 AM rollover (spec 02 §6). */
    fun dateGroup(epochMs: Long, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        fun logicalDay(i: Instant): LocalDate = i.atZone(zone).minusHours(4).toLocalDate()
        val day = logicalDay(Instant.ofEpochMilli(epochMs))
        val today = logicalDay(now)
        val weekStart = today.minusDays((today.dayOfWeek.value % 7).toLong())
        return when {
            !day.isBefore(today) -> "Earlier today"
            day == today.minusDays(1) -> "Yesterday"
            !day.isBefore(weekStart) -> "Earlier this week"
            !day.isBefore(weekStart.minusWeeks(1)) -> "Last week"
            day.year == today.year && day.month == today.month -> "Earlier this month"
            day.year == today.year -> day.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault())
            else -> day.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault()) + " " + day.year
        }
    }
}
