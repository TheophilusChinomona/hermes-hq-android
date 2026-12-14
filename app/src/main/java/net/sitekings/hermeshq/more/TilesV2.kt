package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.pages.jobs.CronJob
import net.sitekings.hermeshq.pages.jobs.PagesDate
import java.security.MessageDigest
import java.time.Instant

// Tiles v2 (upstream `TileVersions`, `TileNames.head`, `TileJobs`, `TileMaker`'s words, `TileChangeWords`,
// `TileIdeaMatcher`, `TileChats`): the rules, with no screen. The screens are ui/more/TilesScreen.kt and TileSheets.kt;
// the bot's work for a tile is TileMakers.kt.

// MARK: Versions (upstream HermesKit/Pages/TileVersions.swift)

/**
 * One look of a tile's page, kept as a copy beside it on the bot's computer:
 * `~/dashboards/revenue.versions/v3.html`, listed in `versions.json` there.
 */
data class TileVersion(val number: Int, val at: Double, val kind: Kind, val what: String?, val file: String, val design: String) {
    enum class Kind(val raw: String) {
        /** New Tile made it. */
        MADE("made"),
        /** Change… in Tiles. */
        CHANGED("changed"),
        /** The page looked different from the version that showed: edited in a chat or by hand. */
        OUTSIDE("outside"),
        /** The tile as the app first saw it (made before versions were kept). */
        FIRST("first");
        companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } }
    }

    /** "Version 3". */
    val title: String get() = "Version $number"

    /** The row's second line: what was asked, or how it came to be. */
    val words: String get() {
        val asked = (what ?: "").trim()
        return when (kind) {
            Kind.MADE -> asked.ifEmpty { "The tile as it was made" }
            Kind.CHANGED -> asked.ifEmpty { "Changed in Tiles" }
            Kind.OUTSIDE -> "Changed in a chat"
            Kind.FIRST -> "The tile when versions began"
        }
    }

    fun json(): JsonObject = buildJsonObject {
        put("at", at); put("design", design); put("file", file); put("kind", kind.raw); put("number", number)
        what?.let { put("what", it) }
    }

    companion object {
        fun from(e: JsonElement?): TileVersion? {
            val o = e.asObj() ?: return null
            val number = (o["number"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: return null
            return TileVersion(
                number, (o["at"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0, Kind.of(o.str("kind")) ?: return null,
                o.str("what"), o.str("file") ?: return null, o.str("design") ?: return null,
            )
        }
    }
}

data class TileVersionList(val current: Int, val versions: List<TileVersion>) {
    val shown: TileVersion? get() = versions.firstOrNull { it.number == current }
    val next: Int get() = (versions.maxOfOrNull { it.number } ?: 0) + 1
    /** Newest first, as Versions lists them. */
    val newestFirst: List<TileVersion> get() = versions.sortedByDescending { it.number }

    fun json(): JsonObject = buildJsonObject {
        put("current", current)
        put("versions", JsonArray(versions.map { it.json() }))
    }

    companion object {
        val EMPTY = TileVersionList(0, emptyList())
        fun from(e: JsonElement?): TileVersionList? {
            val o = e.asObj() ?: return null
            val current = (o["current"] as? JsonPrimitive)?.content?.toDoubleOrNull()?.toInt() ?: return null
            val versions = (o["versions"] as? JsonArray)?.map { TileVersion.from(it) ?: return null } ?: return null
            return TileVersionList(current, versions)
        }
    }
}

object TileVersionFiles {
    /** The most kept for one tile: the oldest after the first give way (their copies stay on the bot's computer). */
    const val LIMIT = 60

    /** "~/dashboards/revenue.html" → "~/dashboards/revenue.versions". */
    fun folder(tile: String): String {
        val slash = tile.lastIndexOf('/')
        val directory = if (slash >= 0) tile.substring(0, slash) else ""
        val last = tile.substring(slash + 1)
        val dot = last.lastIndexOf('.')
        val stem = if (dot > 0) last.substring(0, dot) else last
        val name = stem.ifEmpty { "tile" } + ".versions"
        if (slash < 0) return name
        if (directory.isEmpty()) return "/$name"
        return "$directory/$name"
    }

    fun indexPath(tile: String) = folder(tile) + "/versions.json"
    fun fileName(number: Int) = "v$number.html"
    fun path(version: TileVersion, tile: String) = folder(tile) + "/" + version.file

    private val dataBlock = Regex("""<script\b[^>]*type\s*=\s*["']?application/json["']?[^>]*>.*?</script\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /**
     * The page less its data: the JSON blocks the tile skill keeps the data in are emptied and runs of white space
     * made one, so a refresh (new numbers, a new "updated" time) leaves it the same and an edit doesn't.
     */
    fun design(html: String): String {
        val text = dataBlock.replace(html, "<script type=\"application/json\"></script>")
        val out = StringBuilder()
        var word = false
        for (ch in text) {
            if (Character.isWhitespace(ch) || Character.isSpaceChar(ch)) { word = false; continue }
            if (!word && out.isNotEmpty()) out.append(' ')
            out.append(ch); word = true
        }
        return out.toString()
    }

    fun designHash(html: String): String =
        MessageDigest.getInstance("SHA-256").digest(design(html).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.take(20)

    /**
     * The list after the app saw the tile's page as [html]: unchanged when the version that shows has that look, else
     * with a new version (the first when there were none). The second value is the version to write a copy for.
     */
    fun noting(html: String, list: TileVersionList, kind: TileVersion.Kind, what: String?, at: Double = System.currentTimeMillis() / 1000.0): Pair<TileVersionList, TileVersion?> {
        val design = designHash(html)
        if (list.shown?.design == design) return list to null
        val first = list.versions.isEmpty()
        val number = list.next
        val asked = (what ?: "").trim()
        val version = TileVersion(
            number, at, if (first && kind == TileVersion.Kind.OUTSIDE) TileVersion.Kind.FIRST else kind,
            asked.ifEmpty { null }?.take(600), fileName(number), design,
        )
        var versions = list.versions + version
        if (versions.size > LIMIT) {
            val sorted = versions.sortedBy { it.number }
            versions = listOf(sorted[0]) + sorted.takeLast(LIMIT - 1)
        }
        return TileVersionList(number, versions) to version
    }
}

/** Why a version couldn't be kept or put back. */
class TileVersionError(val words: String) : Exception(words) {
    companion object {
        val UNREADABLE = TileVersionError("This tile’s page couldn’t be read, or is too large to keep versions of.")
        val MISSING = TileVersionError("That version’s copy is gone from the bot’s computer.")
        fun words(e: Throwable): String = (e as? TileVersionError)?.words ?: MoreWire.reason(e)
    }
}

/** The three routes a tile's versions use on the bot's computer (a fake one in tests). */
interface TileDisk {
    /** A file's text whole; null when there is no such file. */
    suspend fun read(path: String): String?
    suspend fun write(path: String, content: String)
    suspend fun mkdir(path: String)
}

/** The gateway's `/api/fs/download`, `/api/fs/write-text`, `/api/files/mkdir` for one bot. */
class GatewayTileDisk(private val http: GatewayHttp, private val profile: String) : TileDisk {
    private val query get() = if (profile.isEmpty()) emptyList() else listOf("profile" to profile)

    private fun fail(a: net.sitekings.hermeshq.net.HttpAnswer): GatewayError {
        val detail = a.json().asObj()?.let { it.str("detail") ?: it.str("error") }
        return GatewayError("http-${a.status}", "Gateway HTTP ${a.status}" + (detail?.let { ": ${it.take(240)}" } ?: ""), a.status, a.body)
    }

    /** The download route, not `/api/fs/read-text`, which stops at 512 KB (a tile with its data inline can be 1 MB). */
    override suspend fun read(path: String): String? {
        val a = http.request("GET", "/api/fs/download", listOf("path" to path) + query, timeoutS = 60)
        if (a.status == 404) return null
        if (!a.ok) throw fail(a)
        if (a.body.length > TileVersionStore.LARGEST) throw TileVersionError.UNREADABLE
        return a.body
    }

    override suspend fun write(path: String, content: String) {
        val a = http.request("POST", "/api/fs/write-text", query, buildJsonObject { put("path", path); put("content", content) })
        if (!a.ok) throw fail(a)
        // A 200 that isn't Hermes's own answer (a proxy's page) wrote nothing.
        val answer = a.json().asObj()
        if (answer == null || (answer["ok"] as? JsonPrimitive)?.content == "false" || answer["error"] != null) {
            throw TileVersionError("The gateway didn’t keep the file.")
        }
    }

    override suspend fun mkdir(path: String) {
        val a = http.request("POST", "/api/files/mkdir", query, buildJsonObject { put("path", path) })
        if (!a.ok) throw fail(a)
    }
}

/** A tile's versions on its bot's computer (upstream `TileVersionStore`). */
class TileVersionStore(private val disk: TileDisk, val tile: String) {
    companion object {
        /** The most of a page kept as a version (the gateway takes a text write up to 8 MB). */
        const val LARGEST = 6 * 1024 * 1024
    }

    /** The tile's versions as kept (empty when none are yet). */
    suspend fun list(): TileVersionList {
        val text = disk.read(TileVersionFiles.indexPath(tile)) ?: return TileVersionList.EMPTY
        return runCatching { TileVersionList.from(HermesJson.parseToJsonElement(text)) }.getOrNull() ?: TileVersionList.EMPTY
    }

    /** The page as it is now. */
    suspend fun page(): String = disk.read(tile)?.takeIf { it.isNotBlank() } ?: throw TileVersionError.UNREADABLE

    /** The tile's page read now and kept as a new version when its look isn't the one that shows. The list after. */
    suspend fun note(kind: TileVersion.Kind, what: String?): TileVersionList {
        val html = page()
        val list = list()
        val (noted, added) = TileVersionFiles.noting(html, list, kind, what)
        added ?: return list
        if (list.versions.isEmpty()) disk.mkdir(TileVersionFiles.folder(tile))
        disk.write(TileVersionFiles.path(added, tile), html)
        disk.write(TileVersionFiles.indexPath(tile), noted.json().toString())
        return noted
    }

    /** Version [number]'s page written back over the tile; what shows now is kept first when it isn't a version yet. */
    suspend fun rollBack(number: Int): TileVersionList {
        val list = note(TileVersion.Kind.OUTSIDE, null)
        val version = list.versions.firstOrNull { it.number == number } ?: throw TileVersionError.MISSING
        val html = disk.read(TileVersionFiles.path(version, tile)) ?: throw TileVersionError.MISSING
        disk.write(tile, html)
        val after = list.copy(current = number)
        disk.write(TileVersionFiles.indexPath(tile), after.json().toString())
        return after
    }
}

// MARK: A page's head (upstream TileNames.head / cleanTitle)

object TileHead {
    /** The longest name kept from a page's title. */
    const val LONGEST = 40
    /** The shortest refresh a page may ask for (a file read over the gateway each time). */
    const val SHORTEST_REFRESH = 30

    data class Head(val title: String? = null, val jobId: String? = null, val live: Boolean = false, val refreshSeconds: Int? = null)

    fun cleanTitle(title: String?): String? {
        title ?: return null
        var text = title.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        for (ext in listOf(".html", ".htm")) if (text.lowercase().endsWith(ext)) {
            text = text.dropLast(ext.length).trim()
            if (!text.contains(' ')) text = Tiles.pretty(text)
        }
        if (!text.any { it.isLetterOrDigit() }) return null
        if (text.length > LONGEST) {
            val cut = text.take(LONGEST)
            val atWord = cut.lastIndexOf(' ').let { if (it >= 0) cut.substring(0, it) else cut }
            text = atWord.trim(' ', '-', '–', '—', ':', '·', '|', ',') + "…"
        }
        return text
    }

    private val titleTag = Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
    private val jobTag = Regex("<meta[^>]*hq-tile-job[^>]*>", RegexOption.IGNORE_CASE)
    private val refreshTag = Regex("<meta[^>]*hq-tile-refresh[^>]*>", RegexOption.IGNORE_CASE)
    private val content = Regex("content\\s*=\\s*[\"']([^\"']+)[\"']")
    private val seconds = Regex("content\\s*=\\s*[\"']\\s*(\\d+)")
    private val liveMeta = Regex("<meta[^>]*name\\s*=\\s*[\"']hq-tile[\"'][^>]*content\\s*=\\s*[\"']live[\"']", RegexOption.IGNORE_CASE)

    /** The `<title>`, `<meta name="hq-tile-job">`, and whether the page runs live (only its start is read). */
    fun head(html: String): Head {
        val text = html.take(64_000)
        val title = titleTag.find(text)?.groupValues?.get(1)?.let { cleanTitle(entities(it)) }
        val jobId = jobTag.find(text)?.value?.let { content.find(it)?.groupValues?.get(1)?.trim() }?.ifEmpty { null }
        val refresh = refreshTag.find(text)?.value?.let { seconds.find(it)?.groupValues?.get(1)?.toIntOrNull() }?.takeIf { it > 0 }
            ?.let { maxOf(SHORTEST_REFRESH, it) }
        val live = liveMeta.containsMatchIn(text) || refresh != null || text.contains("data-hermes-send") || text.contains("hermes.send(")
        return Head(title, jobId, live, refresh)
    }

    private fun entities(text: String): String {
        var out = text
        for ((from, to) in listOf("&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&#39;" to "'", "&apos;" to "'",
            "&nbsp;" to " ", "&middot;" to "·", "&mdash;" to "—", "&ndash;" to "–")) out = out.replace(from, to)
        return out
    }
}

// MARK: The job that keeps a tile up to date (upstream TileJobs)

object TileJobs {
    data class Frequency(val title: String, val short: String, val cron: String, val minutes: Int)

    val frequencies = listOf(
        Frequency("Every 15 Minutes", "every 15 min", "*/15 * * * *", 15),
        Frequency("Every 30 Minutes", "every 30 min", "*/30 * * * *", 30),
        Frequency("Every Hour", "hourly", "0 * * * *", 60),
        Frequency("Every 3 Hours", "every 3 hours", "0 */3 * * *", 180),
        Frequency("Every 6 Hours", "every 6 hours", "0 */6 * * *", 360),
        Frequency("Once a Day", "daily", "0 8 * * *", 1440),
    )

    /** The job keeping [path] up to date: the one the page names, else the best of the bot's jobs naming the file. */
    fun match(path: String, profile: String, jobId: String?, jobs: List<CronJob>): CronJob? {
        val own = jobs.filter { it.owner == profile }
        if (jobId != null) (own.firstOrNull { it.id == jobId } ?: jobs.firstOrNull { it.id == jobId })?.let { return it }
        val file = path.substringAfterLast('/')
        if (file.isEmpty()) return null
        val stem = file.substringBeforeLast('.', file)
        val paths = mutableListOf(path)
        if (path.startsWith("~/")) paths += path.drop(1)
        else Regex("^/(home|Users)/[^/]+/").find(path)?.let { paths += "~/" + path.substring(it.range.last + 1) }
        var best: Pair<CronJob, Int>? = null
        for (job in own) {
            val text = listOfNotNull(job.prompt, job.script, job.name).joinToString("\n")
            val score = when {
                paths.any { text.contains(it) } -> 3
                text.contains("$stem.refresh") || text.contains("${stem}_refresh") -> 2
                text.contains(file) -> 1
                else -> 0
            }
            if (score == 0) continue
            val rank = score * 2 + if (isPaused(job)) 0 else 1
            if (rank > (best?.second ?: 0)) best = job to rank
        }
        return best?.first
    }

    fun isPaused(job: CronJob) = job.enabled == false || job.state?.lowercase() == "paused"

    /** [tiles-v2] About how many times a day the job runs (Settings › Tile Model's activity); null when paused or unknown. */
    fun estimatedRunsPerDay(job: CronJob): Double? {
        if (isPaused(job)) return null
        frequency(job)?.takeIf { it.minutes > 0 }?.let { return 1440.0 / it.minutes }
        job.schedule?.minutes?.takeIf { it > 0 }?.let { return 1440.0 / it }
        val expr = job.schedule?.expr?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val fields = expr.split(Regex("\\s+"))
        if (fields.size != 5) return null
        val (minF, hourF) = fields[0] to fields[1]
        val dowF = fields[4]
        val dayFactor = if (dowF == "1-5" || dowF.lowercase() == "mon-fri") 5.0 / 7.0 else 1.0
        if (minF.startsWith("*/") && hourF == "*") minF.drop(2).toDoubleOrNull()?.takeIf { it > 0 }?.let { return 1440.0 / it * dayFactor }
        if (hourF.startsWith("*/")) hourF.drop(2).toDoubleOrNull()?.takeIf { it > 0 }?.let { return 24.0 / it * dayFactor }
        if (hourF == "*") {
            val perHour = if (minF == "*") 60.0 else minF.split(',').size.toDouble()
            return perHour * 24.0 * dayFactor
        }
        val hours = hourF.split(',').size.toDouble()
        val minutes = if (minF == "*") 60.0 else minF.split(',').size.toDouble()
        return maxOf(0.0, hours * minutes * dayFactor)
    }

    /** The last run failed and nothing is running now (upstream `TileJobs.health` == `.failed`). */
    fun failing(job: CronJob) = !isPaused(job) && !net.sitekings.hermeshq.pages.jobs.JobWords.runIsOut(job) && failed(job)

    fun frequency(job: CronJob): Frequency? {
        job.schedule?.expr?.trim()?.let { expr -> frequencies.firstOrNull { it.cron == expr }?.let { return it } }
        job.schedule?.minutes?.let { m -> frequencies.firstOrNull { it.minutes.toDouble() == m }?.let { return it } }
        val display = (job.scheduleDisplay ?: job.schedule?.display ?: "").lowercase().replace(" ", "")
        val words = mapOf("every15m" to 15, "every30m" to 30, "every60m" to 60, "every1h" to 60, "every180m" to 180, "every3h" to 180,
            "every360m" to 360, "every6h" to 360, "every1440m" to 1440, "every24h" to 1440, "every1d" to 1440)
        return words[display]?.let { m -> frequencies.firstOrNull { it.minutes == m } }
    }

    /** "every 15 min", "weekdays at 9:00 AM". */
    fun howOften(job: CronJob): String {
        frequency(job)?.let { return it.short }
        val shown = (job.scheduleDisplay ?: job.schedule?.display ?: job.schedule?.expr ?: "").trim()
        if (shown.isEmpty()) return "on a schedule"
        return shown.take(1).lowercase() + shown.drop(1)
    }

    fun failed(job: CronJob) = job.lastStatus?.lowercase() in setOf("error", "failed")

    /** "Updated 5 min ago · every 15 min", "Updates paused", "Not updated yet · hourly". */
    fun status(job: CronJob, now: Instant = Instant.now()): String {
        if (isPaused(job)) return "Updates paused"
        val often = howOften(job)
        val last = PagesDate.parse(job.lastRunAt) ?: return "Not updated yet · $often"
        return (if (failed(job)) "Update failed " else "Updated ") + ago(last, now) + " · " + often
    }

    /** The opened tile's line: "updated 5 min ago", "updates paused". */
    fun shortStatus(job: CronJob, now: Instant = Instant.now()): String {
        if (isPaused(job)) return "updates paused"
        val last = PagesDate.parse(job.lastRunAt) ?: return "not updated yet"
        return "updated " + ago(last, now)
    }

    fun ago(date: Instant, now: Instant): String {
        val seconds = maxOf(0L, now.epochSecond - date.epochSecond)
        return when {
            seconds < 60 -> "just now"
            seconds < 3600 -> "${seconds / 60} min ago"
            seconds < 86_400 -> (seconds / 3600).let { if (it == 1L) "1 hour ago" else "$it hours ago" }
            else -> (seconds / 86_400).let { if (it == 1L) "yesterday" else "$it days ago" }
        }
    }

    /** Who updates the tile: "Sonnet 5", "Sonnet 5 (Otto’s model)", "A script, no model". */
    fun modelWords(job: CronJob, botName: String, botModel: String?): String {
        if (job.noAgent || ((job.prompt ?: "").isBlank() && !job.script.isNullOrEmpty())) return "A script, no model"
        job.model?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        if (!botModel.isNullOrEmpty()) return "$botModel ($botName’s model)"
        return "$botName’s own model"
    }

    /** Asks the bot to attach a scheduled refresh job to an existing static pinned tile. */
    fun schedulePrompt(path: String, name: String, frequency: Frequency): String =
        "Keep my Hermes HQ Dashboard tile “$name” ($path) up to date automatically ${frequency.short} " +
            "(cron: ${frequency.cron}).\n\n" +
            "Use the hermes-hq-push:dashboard-tile skill (open it with skill_view first). Create a scheduled job that " +
            "refreshes this tile’s data ${frequency.short} and add its <meta name=\"hq-tile-job\"> tag to $path while " +
            "keeping the tile’s look, layout and path unchanged. Run the refresh once now to verify, then end your reply " +
            "with: MEDIA:$path"

    /** Change Tile's words when recovering from a failed tile update. */
    fun fixPrefill(error: String?): String {
        val trimmed = error?.trim().orEmpty()
        if (trimmed.isEmpty()) return "Fix why this tile’s last update failed and verify the refresh job runs cleanly"
        val line = trimmed.lineSequence().first()
        val short = if (line.length > 140) line.take(139) + "…" else line
        return "Fix why this tile’s update failed (“$short”) and verify the refresh job runs cleanly"
    }

    /** A new tile modeled on an existing one. */
    fun duplicatePrompt(sourcePath: String, sourceName: String, what: String, size: Tiles.Size? = null, scheduleWords: String? = null): String {
        val sizeLine = size?.let { " Design it to look great especially at ${it.shapeWords}." } ?: ""
        val scheduleLine = scheduleWords ?: "Keep it up to date with its own scheduled job on a sensible schedule, and tell me how often."
        return "Make me a new live tile for my Hermes HQ Dashboard based on my existing tile “$sourceName” ($sourcePath), " +
            "but changed to show: $what\n\n" +
            "Use the hermes-hq-push:dashboard-tile skill (open it with skill_view first). Read $sourcePath for its visual " +
            "style and structure, then write the new tile to a NEW .html file (do not overwrite $sourcePath).$sizeLine " +
            "$scheduleLine Run check_tile.py until it passes and look at the pictures it makes.\n\n" +
            "When it's ready, end your reply with the new page alone on its own line: MEDIA:/absolute/path/to/the/new-tile.html " +
            "(the app pins it to my Dashboard by itself, so don't tell me how to pin it)"
    }
}

// MARK: How often a new tile updates (upstream TileScheduleChoice)

sealed class TileSchedule {
    data object Auto : TileSchedule()
    data object OneTime : TileSchedule()
    data class Every(val frequency: TileJobs.Frequency) : TileSchedule()

    val title: String get() = when (this) {
        Auto -> "Automatic"
        OneTime -> "One-Time (Static)"
        is Every -> frequency.title
    }

    val promptSentence: String get() = when (this) {
        Auto -> "Keep it up to date with a scheduled job on a sensible schedule, and tell me how often."
        OneTime -> "Make it a one-time static tile (do not create a scheduled job)."
        is Every -> "Keep it up to date with a scheduled job running ${frequency.short} (cron: ${frequency.cron}), and tell me how often."
    }

    companion object {
        val all: List<TileSchedule> get() = listOf(Auto) + TileJobs.frequencies.map { Every(it) } + OneTime
    }
}

// MARK: What the bot is asked (upstream TileMaker's static words)

object TileAsks {
    /** New Tile: the skill, the person's words, the hand-over line the app looks for, and the rules in short. */
    fun prompt(what: String, size: Tiles.Size? = null, schedule: TileSchedule = TileSchedule.Auto): String {
        val sizeNote = size?.let { " Design it to look great especially at ${it.shapeWords}." } ?: ""
        return "Make me a live tile for my Hermes HQ Dashboard showing: $what\n\n" +
            "Use the hermes-hq-push:dashboard-tile skill (open it with skill_view first) and follow it: make the tile " +
            "the way it says, with the real numbers in, run its check_tile.py until it passes, and look at the pictures " +
            "it makes.$sizeNote ${schedule.promptSentence}\n\n" +
            "If that skill isn't there: one self-contained .html file that fills its window exactly at any size from " +
            "about 160×160 to 800×600 (100vw/100vh, text in em from a size that grows with the window, charts in SVG " +
            "with a viewBox, no scrolling, nothing loaded from the network), with a light and a dark look.\n\n" +
            "When it's ready, end your reply with the page alone on its own line: MEDIA:/absolute/path/to/the/tile.html " +
            "(the app pins it to my Dashboard by itself, so don't tell me how to pin it)"
    }

    fun display(what: String) = "New tile: $what"

    /** Change…: the same file changed in place, its name, job and the rest of its look kept. */
    fun changePrompt(path: String, what: String): String =
        "Change my Hermes HQ Dashboard tile $path: $what\n\n" +
            "Use the hermes-hq-push:dashboard-tile skill (open it with skill_view first). Change that same tile in place, " +
            "the way the skill says: keep its path, its name (unless I asked for a new one), the job that keeps it fresh " +
            "(its <meta name=\"hq-tile-job\">) and everything I didn't ask to change. If a " +
            "scheduled job or a refresh script rewrites this tile, change it too so the next update keeps the change. Run " +
            "check_tile.py until it passes and look at the pictures it makes.\n\n" +
            "If you need something from me first (which data, a sign-in), ask me and leave out the MEDIA line. When it's " +
            "done, say in a line or two what you changed, then end your reply with the page alone on its own line: " +
            "MEDIA:$path"

    fun changeDisplay(name: String, what: String) = "Change tile $name: $what"

    /** A live tile's button, as its bot gets it. */
    fun actionPrompt(path: String, name: String, prompt: String): String =
        "$prompt\n\n" +
            "(Asked from my Hermes HQ tile “$name”, $path. Do it, then give that tile its new data in place so it " +
            "shows the result (the way the hermes-hq-push:dashboard-tile skill says); keep its look, its name and its " +
            "job. Reply in a line or two.)"

    /** After a roll back, for a tile a job keeps up to date. */
    fun rolledBackPrompt(path: String, name: String, version: Int): String =
        "I rolled my Hermes HQ tile “$name” ($path) back to its version $version. The file is already restored and " +
            "looks the way I want: don't change its look, layout, <title> or <meta> tags.\n\n" +
            "If a scheduled job or a refresh script rewrites this tile, make sure its next run keeps this version's look and " +
            "fills in the data this version shows (change the script or the job's prompt if it would bring the newer look " +
            "back). Then refresh the tile's data once so it's current. Reply in a line or two."

    private val mediaLine = Regex("""MEDIA:\s*`?((?:/|~/)[^\s`"'<>]+?\.html?)`?(?=\s|$)""")
    private val anyPath = Regex("""(?:^|[\s`("'])((?:/|~/)[^\s`"'<>()]+?\.html?)(?=[\s`)"'.,:;]|$)""")

    /** The newest page a reply named: `MEDIA:/…/x.html` first, else any absolute .html path. */
    fun pagePath(text: String): String? =
        mediaLine.findAll(text).lastOrNull()?.groupValues?.get(1) ?: anyPath.findAll(text).lastOrNull()?.groupValues?.get(1)

    /** A problem's first line, ending in a full stop. */
    fun firstLine(problem: String): String {
        val line = problem.lineSequence().firstOrNull()?.trim().orEmpty()
        val short = if (line.length > 160) line.take(159) + "…" else line
        val last = short.lastOrNull() ?: return ""
        return if (last in ".!?…") short else "$short."
    }
}

// MARK: Change Tile's quick changes (upstream TileChangeWords)

object TileChangeWords {
    data class Quick(val label: String, val words: String)

    val quick = listOf(
        Quick("Bar Chart", "Make it a bar chart"),
        Quick("Vs Last Month", "Compare with last month"),
        Quick("Trend", "Show the trend over time"),
        Quick("Bigger Numbers", "Bigger numbers, fewer words"),
        Quick("More Detail", "Show more detail"),
        Quick("New Colors", "Change the colors"),
        Quick("Fix What’s Wrong", "Fix anything that looks wrong"),
        Quick("Update More Often", "Update it more often"),
    )

    fun contains(text: String, change: String) = fold(text).contains(fold(change))

    private fun fold(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

    fun adding(change: String, text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return change
        if (contains(trimmed, change)) return text
        val last = trimmed.last()
        val joiner = if (last in ".,;:!?") " " else ", "
        val start = if (last in ".!?") change else lowerFirst(change)
        return trimmed + joiner + start
    }

    fun removing(change: String, text: String): String {
        val at = fold(text).indexOf(fold(change))
        if (at < 0) return text
        var lower = at
        var upper = at + change.length
        val before = text.substring(0, lower)
        val comma = before.indexOfLast { !it.isWhitespace() }
        if (comma >= 0 && (text[comma] == ',' || text[comma] == ';')) lower = comma
        else {
            var after = upper
            while (after < text.length && text[after].isWhitespace()) after++
            if (after < text.length && (text[after] == ',' || text[after] == ';')) {
                after++
                while (after < text.length && text[after].isWhitespace()) after++
                upper = after
            }
        }
        var left = (text.substring(0, lower) + text.substring(upper)).trim()
        while (left.firstOrNull() == ',' || left.firstOrNull() == ';') left = left.drop(1).trim()
        return left.replaceFirstChar { it.uppercase() }
    }

    fun toggling(change: String, text: String) = if (contains(text, change)) removing(change, text) else adding(change, text)

    private fun lowerFirst(words: String): String {
        val first = words.takeWhile { !it.isWhitespace() }
        if (first.length > 1 && first == first.uppercase()) return words
        return words.replaceFirstChar { it.lowercase() }
    }
}

// MARK: New Tile's ideas (upstream TileIdeaMatcher)

object TileIdeas {
    data class Idea(val words: String, val keywords: List<String>)
    data class Ranked(val words: String, val matched: Boolean)

    const val FIRST = 6

    val catalog = listOf(
        Idea("Revenue this week, with a chart by day", listOf("revenue", "sales", "stripe", "finance", "billing", "business", "money", "metrics")),
        Idea("Today’s calendar and the next meeting", listOf("calendar", "schedule", "meeting", "assistant", "agenda", "google", "outlook")),
        Idea("Unread emails that need a reply", listOf("mail", "email", "gmail", "inbox", "outlook", "assistant")),
        Idea("Weather here for the next 12 hours", listOf("weather", "home", "daily", "assistant", "morning")),
        Idea("My open tasks, due soonest first", listOf("task", "todo", "kanban", "project", "linear", "jira", "assistant")),
        Idea("Jobs that ran today, and any that failed", listOf("ops", "devops", "job", "cron", "monitor", "infra", "hermes")),
        Idea("Deals closing this month and their total", listOf("sales", "crm", "hubspot", "deal", "revenue", "finance")),
        Idea("Spending this month against last month", listOf("finance", "budget", "spend", "expense", "money", "bank")),
        Idea("My stocks and crypto, today’s change", listOf("finance", "stock", "crypto", "market", "portfolio", "trading")),
        Idea("Messages that mention me in Slack", listOf("slack", "discord", "chat", "comms", "team")),
        Idea("GitHub pull requests waiting on me", listOf("github", "git", "code", "dev", "engineer", "pr", "repo", "coding")),
        Idea("Website and server status", listOf("ops", "devops", "server", "infra", "uptime", "site", "cloud", "monitor")),
        Idea("My next trip: flights, hotel and times", listOf("travel", "flight", "trip", "calendar", "mail", "assistant")),
        Idea("Birthdays and follow-ups due this week", listOf("crm", "contact", "people", "calendar", "assistant", "social")),
        Idea("Steps, sleep and workouts this week", listOf("health", "fitness", "workout", "sleep", "meal", "nutrition", "whoop", "oura")),
        Idea("Top headlines in my industry today", listOf("news", "research", "brief", "digest", "media", "web")),
        Idea("A countdown to a date that matters", listOf("launch", "event", "calendar", "goal", "milestone")),
        Idea("Quote or word of the day", listOf("daily", "quote", "journal", "morning")),
    )

    /** Ideas matching the bot's name or role first, catalog order kept within each group. */
    fun ranked(signals: List<String>): List<Ranked> {
        val haystack = signals.joinToString(" ").lowercase()
        val tokens = haystack.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toSet()
        if (tokens.isEmpty()) return catalog.map { Ranked(it.words, false) }
        val (hit, rest) = catalog.map { idea -> Ranked(idea.words, idea.keywords.any { it in tokens || haystack.contains(it) }) }.partition { it.matched }
        return hit + rest
    }
}

// MARK: A tile's own chat (upstream TileChats)

object TileChats {
    val openings = listOf(
        "Make me a live tile for my Hermes HQ Dashboard",
        "Change my Hermes HQ Dashboard tile",
        "I rolled my Hermes HQ tile",
    )

    fun isTileChat(preview: String?): Boolean {
        val text = preview?.trim().orEmpty()
        return text.isNotEmpty() && openings.any { text.startsWith(it) }
    }
}

// MARK: A live tile's asks (upstream HTMLPageSheet.isForbiddenPrompt / maxIntentLength)

object LiveTileRules {
    /** A sentence at human speed: longer asks are refused, never cut. */
    const val MAX_INTENT = 500
    /** One ask a second from a tile. */
    const val INTENT_GAP_MS = 1_000L
    /** Live web views at once on a phone (each is a web content process' worth of memory). */
    const val LIMIT = 3

    /** The CSP every tile page gets: inline scripts and styles, local media, nothing from the network, no frames. */
    const val CSP = "default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; " +
        "img-src 'self' data: blob:; font-src 'self' data: blob:; media-src 'self' data: blob:; " +
        "connect-src 'none'; frame-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none';"

    /** Card-approval and system wire prefixes a tile may never send. */
    fun isForbiddenPrompt(prompt: String): Boolean {
        val cleaned = prompt.dropWhile { c ->
            c.isWhitespace() || c.code < 0x20 || c.code == 0x7F || c.code in 0x200B..0x200F || c.code in 0x202A..0x202E ||
                c.code in 0x2060..0x2069 || c.code == 0xFEFF
        }.lowercase()
        return listOf("[hermes hq ", "[system:", "[system]", "[system note:", "[runtime note:", "[tool:", "[tool result:", "[developer:", "[assistant:")
            .any { cleaned.startsWith(it) }
    }

    /** Why an ask is refused before it is shown ("empty", "refused", "too_long"); null when it may be asked. */
    fun refusal(prompt: String): String? = when {
        prompt.isBlank() -> "empty"
        isForbiddenPrompt(prompt) -> "refused"
        prompt.trim().length > MAX_INTENT -> "too_long"
        else -> null
    }

    /** The page with the CSP put first in its head, so it holds before anything of the page runs. */
    fun sandboxed(html: String): String {
        val meta = "<meta http-equiv=\"Content-Security-Policy\" content=\"$CSP\">"
        val head = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html)
        return if (head != null) html.substring(0, head.range.last + 1) + meta + html.substring(head.range.last + 1) else meta + html
    }
}

// MARK: Pins document edits (upstream ArtifactPins: pin, setPage, setSize, noteChat, noteVersion, notePage)

object TilePins {
    /** The most pins kept (upstream `ArtifactPins.limit`). */
    const val LIMIT = 120

    /** A new pin record as the synced document keeps it (Swift's `ArtifactPin` encoding: nil fields left out). */
    fun record(profile: String, value: String, label: String, sessionId: String, sessionTitle: String, size: Tiles.Size?, page: String?, at: Double): JsonObject {
        val owner = profile.trim().ifEmpty { "default" }
        return buildJsonObject {
            put("id", Tiles.key(owner, value)); put("kind", "file"); put("value", value)
            put("label", label.ifEmpty { value.substringAfterLast('/') }); put("profile", owner)
            put("sessionId", sessionId); put("sessionTitle", sessionTitle); put("pinnedAt", at)
            size?.let { put("size", it.raw) }
            page?.takeIf { it != Tiles.MAIN }?.let { put("page", it) }
        }
    }

    /** The pins with [record] added (first), or null when it is already there or every pin is taken. */
    fun adding(pins: JsonArray, record: JsonObject): JsonArray? {
        val id = record.str("id")
        if (pins.any { it.asObj()?.str("id") == id }) return null
        if (pins.size >= LIMIT) throw GatewayError("pins-full", "Every pin is taken ($LIMIT). Unpin one first.")
        return JsonArray(listOf(record) + pins)
    }

    /** The pins with [id]'s fields changed (a null value takes the field away); null when nothing changes. */
    fun patching(pins: JsonArray, id: String, fields: Map<String, JsonElement?>): JsonArray? {
        var changed = false
        val out = pins.map { e ->
            val o = e.asObj() ?: return@map e
            if (o.str("id") != id) return@map e
            val next = o.toMutableMap()
            fields.forEach { (k, v) -> if (v == null) next.remove(k) else next[k] = v }
            val made = JsonObject(next)
            if (made != o) changed = true
            made
        }
        return if (changed) JsonArray(out) else null
    }

    /** The fields of Open Chat's chat (upstream `noteChat`). */
    fun chatFields(sessionId: String, title: String, now: Double): Map<String, JsonElement?> = buildMap {
        put("sessionId", JsonPrimitive(sessionId))
        if (title.isNotEmpty()) put("sessionTitle", JsonPrimitive(title))
        put("chatAt", JsonPrimitive(now))
    }
}

/** A list of JSON strings, as prefs keep a small list. */
internal fun jsonList(items: List<JsonObject>): String = buildJsonArray { items.forEach { add(it) } }.toString()

/** [tiles-v2] What the tiles' jobs do, for Settings › Tile Model › Tile Activity (upstream `TileActivitySummary`). */
data class TileActivitySummary(
    val totalJobs: Int, val activeJobs: Int, val pausedJobs: Int, val failingJobs: Int, val scriptJobs: Int, val estimatedModelRunsPerDay: Int,
) {
    /** "4 active tiles · ~64 model runs/day". */
    val headline: String get() {
        if (totalJobs == 0) return "No scheduled tiles yet"
        val active = if (activeJobs == 1) "1 active tile" else "$activeJobs active tiles"
        if (activeJobs == 0) return if (pausedJobs == 1) "1 tile paused" else "$pausedJobs tiles paused"
        if (estimatedModelRunsPerDay > 0) return "$active · ~$estimatedModelRunsPerDay model runs/day"
        return if (scriptJobs == activeJobs) "$active (scripts only)" else active
    }

    /** "1 failing · 1 paused · 1 script-only", or null. */
    val detail: String? get() {
        val parts = ArrayList<String>()
        if (failingJobs > 0) parts += if (failingJobs == 1) "1 failing" else "$failingJobs failing"
        if (pausedJobs > 0 && activeJobs > 0) parts += "$pausedJobs paused"
        if (scriptJobs in 1 until activeJobs) parts += "$scriptJobs script-only"
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** Pause All (some are running) or Resume All (every one is paused). */
    val willPause: Boolean get() = activeJobs > 0

    companion object {
        fun summarize(jobs: List<CronJob>): TileActivitySummary {
            var active = 0; var paused = 0; var failing = 0; var scripts = 0
            var runs = 0.0
            for (job in jobs) {
                val script = net.sitekings.hermeshq.models.TileModels.isScriptOnly(job)
                if (script) scripts++
                if (TileJobs.isPaused(job)) { paused++; continue }
                active++
                if (TileJobs.failing(job)) failing++
                if (!script) TileJobs.estimatedRunsPerDay(job)?.let { runs += it }
            }
            return TileActivitySummary(jobs.size, active, paused, failing, scripts, Math.round(runs).toInt())
        }

        /** The jobs that change for Pause All ([pause]) or Resume All. */
        fun toToggle(jobs: List<CronJob>, pause: Boolean): List<CronJob> = jobs.filter { TileJobs.isPaused(it) != pause }
    }
}
