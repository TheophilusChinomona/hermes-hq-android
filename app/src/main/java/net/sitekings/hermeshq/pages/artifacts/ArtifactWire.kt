package net.sitekings.hermeshq.pages.artifacts

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.model.RosterRules
import net.sitekings.hermeshq.pages.pgString
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

enum class ArtifactKind { IMAGE, FILE, LINK }

/** One file, image or link a bot produced (docs/spec/1x-pages.md §5.1; upstream `ArtifactRecord`). */
data class ArtifactRecord(
    /** "<profile>\u001F<sessionId>:<value>" (profile "default" when unset: ids repeat across profiles). */
    val id: String,
    val kind: ArtifactKind,
    val value: String,
    val href: String,
    val label: String,
    val sessionId: String,
    val profile: String?,
    val sessionTitle: String,
    /** Milliseconds since the epoch. */
    val timestamp: Double,
    /** How many times this chat named the file or link. */
    val repeats: Int = 1,
) {
    /** "×3" on a file or link row named more than once. */
    val repeatBadge: String? get() = if (kind != ArtifactKind.IMAGE && repeats > 1) "×$repeats" else null

    companion object {
        fun sessionKey(profile: String?, id: String): String = (profile?.trim()?.ifEmpty { null } ?: "default") + "\u001F" + id
    }
}

/** A session row the Artifacts index reads (`GET /api/profiles/sessions`). */
data class ArtifactSessionRow(
    val id: String,
    val profile: String? = null,
    val title: String? = null,
    val preview: String? = null,
    val messageCount: Int? = null,
    val lastActive: Double? = null,
    val startedAt: Double? = null,
    /** `cwd` as sent: null when the row has no `cwd` key, "" when present and empty. */
    val cwd: String? = null,
    val cwdPresent: Boolean = false,
) {
    /** title → preview → "Untitled session". */
    val displayTitle: String get() = title?.trim()?.ifEmpty { null } ?: preview?.trim()?.ifEmpty { null } ?: "Untitled session"

    /** The row says it has no working directory (the key is present and empty). */
    val lacksCwd: Boolean get() = cwdPresent && cwd.isNullOrBlank()

    val recency: Double get() = maxOf(lastActive ?: 0.0, startedAt ?: 0.0)

    /** What changes when a session gains messages or a name; null when the row has no counts (never cached). */
    val stamp: String? get() {
        if (messageCount == null && lastActive == null) return null
        val active = lastActive?.let { if (it == Math.rint(it) && kotlin.math.abs(it) < 9e15) it.toLong().toString() else it.toString() } ?: ""
        return "${messageCount ?: ""}|$active|${title ?: ""}"
    }

    companion object {
        fun from(o: JsonObject, listedProfile: String?): ArtifactSessionRow? {
            val id = o["id"].pgString()?.takeIf { it.isNotEmpty() } ?: return null
            val stamped = o.str("profile") ?: o.str("profile_name")
            val cwd = o["cwd"]
            return ArtifactSessionRow(
                id = id,
                profile = stamped?.takeIf { it.isNotEmpty() } ?: listedProfile,
                title = o.str("title"),
                preview = o.str("preview"),
                messageCount = o.int("message_count"),
                lastActive = o.double("last_active"),
                startedAt = o.double("started_at"),
                cwd = if (cwd == null) null else ((cwd as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content ?: ""),
                cwdPresent = cwd != null,
            )
        }
    }
}

/** The Artifacts page's words (§5.5, §5.7; upstream `ArtifactListWords`). */
object ArtifactWords {
    private fun daysAgo(ms: Double, now: Instant, zone: ZoneId): Long {
        val date = Instant.ofEpochMilli(ms.toLong()).atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(date, now.atZone(zone).toLocalDate())
    }

    /** "Today", "Yesterday", the weekday within the week, else "September 10" ("September 10, 2025"). */
    fun day(ms: Double, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
        if (!ms.isFinite()) return "Earlier"
        val days = daysAgo(ms, now, zone)
        val date = Instant.ofEpochMilli(ms.toLong()).atZone(zone)
        return when {
            days <= 0 -> "Today"
            days == 1L -> "Yesterday"
            days < 7 -> date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
            date.year == now.atZone(zone).year -> DateTimeFormatter.ofPattern("MMMM d", Locale.US).format(date)
            else -> DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US).format(date)
        }
    }

    private val runStamp = Regex(""" · (?:[A-Z][a-z]{2,8},? )?[A-Z][a-z]{2} \d{1,2}(?:, \d{4})?,? \d{1,2}:\d{2}(?:\s?[AP]M)?$""")

    /** "Release notes · 6:20 PM": the chat it came from (a run title's own stamp removed) and when. */
    fun subtitle(sessionTitle: String, ms: Double, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String =
        listOf(chatTitle(sessionTitle), time(ms, now, zone)).filter { it.isNotEmpty() }.joinToString(" · ")

    /** The row's time on the right: "6:20 PM" within the week, else the list's date words. */
    fun time(ms: Double, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String =
        if (!ms.isFinite()) "" else if (daysAgo(ms, now, zone) < 7) DateTimeFormatter.ofPattern("h:mm a", Locale.US).format(Instant.ofEpochMilli(ms.toLong()).atZone(zone))
        else RosterRules.listTime(ms.toLong(), now, zone)

    /** The chat it came from, a run title's own stamp removed (the row's grey subtitle). */
    fun chatTitle(sessionTitle: String): String = sessionTitle.trim().replaceFirst(runStamp, "")

    /** What an empty list says (it looked only at recent chats). */
    fun empty(filter: ArtifactKind?, bot: String?, query: String): Pair<String, String> {
        val words = query.trim()
        val kind = when (filter) { ArtifactKind.IMAGE -> "images"; ArtifactKind.FILE -> "files"; ArtifactKind.LINK -> "links"; null -> "artifacts" }
        val upper = kind.replaceFirstChar { it.uppercase() }
        if (words.isNotEmpty()) {
            return "No Results for “$words”" to if (filter != null) "No $kind match. Try All, or another word." else "Check the spelling, or try another word."
        }
        val what = when (filter) {
            ArtifactKind.IMAGE -> "Images your bots make or share"
            ArtifactKind.FILE -> "Files your bots create or send"
            ArtifactKind.LINK -> "Links from your chats"
            null -> "Images, files and links from your chats"
        }
        if (bot != null) return "No $upper in $bot’s Recent Chats" to "$what appear here. Artifacts looks through $bot’s 50 most recent chats."
        return "No $upper in Recent Chats" to "$what appear here. Artifacts looks through the 50 most recent chats of each bot."
    }

    /** Extensions the text viewer opens (§5.6). */
    val textExtensions = setOf(
        "md", "markdown", "mdx", "txt", "text", "log", "json", "jsonl", "yaml", "yml", "toml", "ini", "cfg", "conf", "xml", "py", "js",
        "mjs", "cjs", "ts", "tsx", "jsx", "sh", "zsh", "bash", "swift", "rb", "go", "rs", "java", "kt", "c", "h", "cc", "cpp", "hpp", "css",
        "scss", "sql", "html", "htm", "csv",
    )

    fun extension(value: String): String = value.substringAfterLast('/').substringAfterLast('\\').substringAfterLast('.', "").substringBefore('?').lowercase()

    fun isText(record: ArtifactRecord) = record.kind == ArtifactKind.FILE && extension(record.value) in textExtensions
    fun isMarkdown(record: ArtifactRecord) = extension(record.value) in setOf("md", "markdown", "mdx")

    /** The failure words for opening a gateway file (§5.6). */
    fun openFailure(status: Int?, detail: String?, image: Boolean): String = when {
        status == 404 -> "This file is no longer on your gateway computer. It may have been moved or deleted."
        status == 403 -> "Your gateway computer does not allow reading this file."
        status == 413 -> if (image) "This image is too large to preview." else "This file is too large to open here."
        status == 400 && detail?.contains("working directory is unavailable", ignoreCase = true) == true -> "From an older session whose folder is unknown."
        status == 400 -> "The gateway can't open this file path."
        status != null && status >= 500 -> "The computer running Hermes took too long to answer. Try again in a moment."
        else -> detail ?: "Couldn’t open this file."
    }
}
