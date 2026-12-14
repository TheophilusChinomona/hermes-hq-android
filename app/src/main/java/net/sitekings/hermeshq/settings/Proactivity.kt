package net.sitekings.hermeshq.settings

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Textsms
import androidx.compose.material.icons.rounded.ArrowCircleDown
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Message
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material.icons.rounded.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.HttpAnswer
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.profiles.ProfileScopePicker
import net.sitekings.hermeshq.ui.profiles.scopeChoices
import net.sitekings.hermeshq.ui.profiles.scopeQuery
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

// ---- Proactivity (Beta): the words and rules (upstream `HermesKit/Plugins/ProactivityBeta.swift`) --------------------

/** A timer Hermes would not set: [job] is morning, midday, evening or radar; [kind] is refused or unsupported. */
internal data class ProSchedule(val job: String, val kind: String, val message: String? = null) {
    val canRetry: Boolean get() = kind != "unsupported"
}

/** A scheduled check-in that did not run (`missed_checkin`). */
internal data class ProMissed(val slot: String, val date: String, val reason: String)

/** The plugin's `GET /status` (every key optional, so a 0.1.0-beta.1 plugin still decodes). */
internal data class ProStatus(
    val version: String = "0.1.0-beta.1",
    val enabled: Boolean = false,
    val autonomyMode: String = "prep",
    val quietHoursActive: Boolean = false,
    val quietStart: String = "22:00",
    val quietEnd: String = "08:00",
    val timezone: String? = null,
    val morningCheckin: Boolean = true,
    val checkinTime: String = "08:00",
    val checkinDays: String = "daily",
    val middayCheckin: Boolean = false,
    val middayTime: String = "13:00",
    val liveRadarHours: Int = 0,
    val scoutToolsEnabled: Boolean = true,
    val gbrainEnabled: Boolean = false,
    val gbrainAvailable: Boolean = false,
    val morningAllClear: Boolean = true,
    val scanRecentChats: Boolean = true,
    val watchAllBots: Boolean = true,
    val findsGoTo: String = "chat",
    val chatLookup: Boolean = true,
    val focusNote: String = "",
    val skipNote: String = "",
    val inTurnEnabled: Boolean = true,
    val messagesUsed: Int = 0,
    val messagesLimit: Int = 1,
    val offersUsed: Int = 0,
    val offersLimit: Int = 6,
    val pendingOffers: Int = 0,
    val waitingOffers: Int = 0,
    val pendingTasks: Int = 0,
    val openLoops: Int = 0,
    val snoozedLoops: Int = 0,
    val lastCheckAt: Instant? = null,
    val lastCheckSummary: String? = null,
    val briefJob: String = "",
    val middayJob: String = "",
    val radarJob: String = "",
    val eveningJob: String = "",
    val inboxGoesTo: String? = null,
    val inboxToChat: Boolean = true,
    val inboxNote: String? = null,
    val hasNextCheckinField: Boolean = false,
    val nextCheckinAt: Instant? = null,
    val nextCheckinOffsetSeconds: Int? = null,
    val lastCheckinOutcome: String? = null,
    val eveningLookahead: Boolean = false,
    val eveningTime: String = "20:30",
    val pausedUntil: Instant? = null,
    val nudgesPausedUntil: Instant? = null,
    val missedCheckin: ProMissed? = null,
    val reportedScheduleTrouble: ProSchedule? = null,
    val firstScanStarted: Boolean = false,
    val idleSweepEnabled: Boolean = true,
    val allowLlmInSweep: Boolean = true,
    val scanLookbackHours: Int = 72,
    val maxContextLoops: Int = 3,
    val staleWaitingDays: Int = 3,
    val patternDetection: Boolean = false,
    val cliReadEnabled: Boolean = false,
    val watchBots: List<String> = emptyList(),
) {
    val waiting: Int get() = waitingOffers + pendingTasks
    val checkingInNow: Boolean get() = lastCheckinOutcome?.lowercase() == "running"
    val isObserveOnly: Boolean get() = autonomyMode.lowercase() == "observe"
    val overdueFirst: Boolean get() = autonomyMode.lowercase() == "full"

    companion object {
        private fun JsonObject.t(key: String): String? = str(key)?.trim()?.takeIf { it.isNotEmpty() }
        private fun JsonElement?.t(): String? = asStr()?.trim()?.takeIf { it.isNotEmpty() }

        fun decode(root: JsonObject): ProStatus {
            val budgets = root.obj("budgets")
            val counts = root.obj("counts")
            val settings = root.obj("settings")
            val inbox = root.obj("inbox")
            val lastCheck = root.obj("last_check") ?: root.obj("last_sweep")
            val next = root.obj("next_checkin")
            val checkinTime = settings?.t("checkin_time")
                ?: settings?.int("brief_hour")?.let { "%02d:00".format(it.coerceIn(0, 23)) } ?: "08:00"
            val pendingOffers = counts?.int("pending_offers") ?: 0
            val offersUsed = budgets?.int("offers_used_24h") ?: 0
            val rawOffersLimit = budgets?.int("offers_limit_24h")
            val goesTo = (inbox?.t("where") ?: inbox?.t("goes_to"))?.lowercase()
            val nextRaw = next?.t("at")
            return ProStatus(
                version = root.t("version") ?: "0.1.0-beta.1",
                enabled = root.bool("enabled") ?: settings?.bool("enabled") ?: false,
                autonomyMode = (root.t("autonomy_mode") ?: settings?.t("autonomy_mode") ?: "prep").lowercase(),
                quietHoursActive = root.bool("quiet_hours_active") ?: false,
                quietStart = settings?.t("quiet_start") ?: "22:00",
                quietEnd = settings?.t("quiet_end") ?: "08:00",
                timezone = root.t("timezone"),
                morningCheckin = settings?.bool("morning_checkin") ?: settings?.bool("daily_brief_enabled") ?: true,
                checkinTime = checkinTime,
                checkinDays = settings?.t("checkin_days")?.lowercase() ?: "daily",
                middayCheckin = settings?.bool("midday_checkin") ?: false,
                middayTime = settings?.t("midday_time") ?: "13:00",
                liveRadarHours = settings?.int("live_radar_hours") ?: 0,
                scoutToolsEnabled = settings?.bool("scout_tools_enabled") ?: true,
                gbrainEnabled = settings?.bool("gbrain_enabled") ?: false,
                gbrainAvailable = root.bool("gbrain_available") ?: false,
                morningAllClear = settings?.bool("morning_all_clear") ?: true,
                scanRecentChats = settings?.bool("scan_recent_chats") ?: true,
                watchAllBots = settings?.bool("watch_all_bots") ?: true,
                findsGoTo = (settings?.t("finds_go_to") ?: goesTo ?: "chat").lowercase(),
                chatLookup = settings?.bool("chat_lookup") ?: true,
                focusNote = settings?.t("focus_note") ?: "",
                skipNote = settings?.t("skip_note") ?: "",
                inTurnEnabled = settings?.bool("in_turn_enabled") ?: true,
                messagesUsed = budgets?.int("messages_used_today") ?: budgets?.int("messages_used_24h") ?: offersUsed,
                messagesLimit = budgets?.int("messages_limit_today") ?: budgets?.int("messages_limit_24h")
                    ?: settings?.int("daily_message_budget") ?: rawOffersLimit ?: 1,
                offersUsed = budgets?.int("offers_used_today") ?: offersUsed,
                offersLimit = budgets?.int("offers_limit_today") ?: rawOffersLimit ?: 6,
                pendingOffers = pendingOffers,
                waitingOffers = counts?.int("waiting_offers") ?: pendingOffers,
                pendingTasks = counts?.int("pending_tasks") ?: 0,
                openLoops = counts?.int("open_loops") ?: 0,
                snoozedLoops = counts?.int("snoozed_loops") ?: 0,
                lastCheckAt = ProLogic.parseInstant(lastCheck?.t("at")),
                lastCheckSummary = lastCheck?.t("summary"),
                briefJob = root.t("brief_job")?.lowercase() ?: "",
                middayJob = root.t("midday_job")?.lowercase() ?: "",
                radarJob = root.t("radar_job")?.lowercase() ?: "",
                eveningJob = root.t("evening_job")?.lowercase() ?: "",
                inboxGoesTo = goesTo,
                inboxToChat = inbox?.bool("to_chat") ?: (goesTo == null || goesTo == "chat"),
                inboxNote = inbox?.t("note"),
                hasNextCheckinField = root.containsKey("next_checkin"),
                nextCheckinAt = ProLogic.parseInstant(nextRaw),
                nextCheckinOffsetSeconds = nextRaw?.let(ProLogic::offsetSeconds),
                lastCheckinOutcome = root.obj("last_checkin")?.t("outcome"),
                eveningLookahead = settings?.bool("evening_lookahead") ?: false,
                eveningTime = settings?.t("evening_time") ?: "20:30",
                pausedUntil = ProLogic.parseInstant(root.t("paused_until")) ?: ProLogic.parseInstant(settings?.t("paused_until")),
                nudgesPausedUntil = ProLogic.parseInstant(root.t("nudges_paused_until")),
                missedCheckin = root.obj("missed_checkin")?.let {
                    ProMissed(it.t("slot")?.lowercase() ?: "morning", it.t("date") ?: "", it.t("reason")?.lowercase() ?: "")
                },
                reportedScheduleTrouble = root.obj("schedule_trouble")?.let {
                    ProSchedule(it.t("job")?.lowercase() ?: "morning", it.t("kind")?.lowercase() ?: "refused", it.t("message"))
                },
                firstScanStarted = root.bool("first_scan_started") ?: false,
                idleSweepEnabled = settings?.bool("idle_sweep_enabled") ?: true,
                allowLlmInSweep = settings?.bool("allow_llm_in_sweep") ?: true,
                scanLookbackHours = settings?.int("scan_lookback_hours") ?: 72,
                maxContextLoops = settings?.int("max_context_loops") ?: 3,
                staleWaitingDays = settings?.int("stale_waiting_days") ?: 3,
                patternDetection = settings?.bool("pattern_detection_enabled") ?: false,
                cliReadEnabled = settings?.bool("cli_read_enabled") ?: false,
                watchBots = settings?.arr("watch_bots")?.mapNotNull { it.t() } ?: emptyList(),
            )
        }
    }
}

internal enum class ProTone { On, Quiet, Busy, Warn, Off }
internal data class ProHeadline(val words: String, val tone: ProTone)
internal data class ProClashes(val morning: Boolean = false, val midday: Boolean = false, val evening: Boolean = false) {
    val any: Boolean get() = morning || midday || evening
}

internal enum class ProPace(val title: String, val detail: String, val midday: Boolean, val hours: Int, val evening: Boolean) {
    Light("Light", "A morning check-in only. No heads-ups.", false, 0, false),
    Standard("Standard", "A morning check-in, daytime heads-ups every 3 hours and a night-before heads-up.", false, 3, true),
    Attentive("Attentive", "Morning and midday check-ins, daytime heads-ups every 2 hours and a night-before heads-up.", true, 2, true),
    Custom("Custom", "Your own mix of check-ins and heads-ups.", false, 0, false);

    /** The batch one PATCH sends (every preset turns the morning check-in on); null for Custom. */
    fun fields(): Map<String, JsonElement>? = if (this == Custom) null else mapOf(
        "morning_checkin" to JsonPrimitive(true), "midday_checkin" to JsonPrimitive(midday),
        "live_radar_hours" to JsonPrimitive(hours), "evening_lookahead" to JsonPrimitive(evening),
    )

    fun apply(s: ProStatus): ProStatus {
        if (this == Custom) return s
        val base = s.copy(morningCheckin = true, middayCheckin = midday, liveRadarHours = hours)
        return if (ProLogic.supports(s.version, ProLogic.NIGHT_BEFORE_VERSION)) base.copy(eveningLookahead = evening) else base
    }

    fun matches(s: ProStatus): Boolean {
        if (this == Custom) return false
        val ev = if (ProLogic.supports(s.version, ProLogic.NIGHT_BEFORE_VERSION)) s.eveningLookahead else evening
        return s.morningCheckin && s.middayCheckin == midday && s.liveRadarHours == hours && ev == evening
    }

    companion object { val presets = listOf(Light, Standard, Attentive) }
}

/** The words and rules, pure so they are tested (`ProactivityLogicTest`). */
internal object ProLogic {
    const val PLUGIN = "hermes-hq-proactive"
    const val SOURCE = "mrcharlesiv/hermes-hq-plugins/hermes-hq-proactive"
    const val MIN_VERSION = "0.6.0-beta.6"
    const val NIGHT_BEFORE_VERSION = "0.7.0-beta.1"
    const val PAUSE_VERSION = "0.8.0-beta.1"
    const val PAGE_ONLY_VERSION = "0.8.0-beta.1"
    const val GBRAIN_VERSION = "0.8.0-beta.3"
    const val DISCLOSURE = "It reads this bot’s 1:1 chats, its connected apps (calendar, mail, Slack, Notion) and, on your main bot, your chats with your other bots and their unanswered reports — read-only. It can optionally run read-only command-line tools. What it reads goes only to the model your bot already uses."
    const val PAGE_ONLY_TITLE = "Only on the Proactivity page"
    const val QUIET_SKIP = "It’s skipped while quiet hours are on."
    const val QUIET_RULE = "During quiet hours extra nudges wait until they end and heads-ups are skipped. A check-in set inside quiet hours still posts at its time."

    /** 24-hour clock words where the device reads one (set by the page); the wire's "22:00" is never shown. */
    @Volatile var use24: Boolean = false

    // -- versions

    /** Semver-ish compare: "0.8.0-beta.1" < "0.8.0". Null when either is not a version. */
    fun compareVersions(a: String, b: String): Int? {
        fun parse(v: String): Pair<List<Int>, List<String>>? {
            val t = v.trim().removePrefix("v")
            val dash = t.indexOf('-')
            val core = (if (dash < 0) t else t.substring(0, dash)).split('.').map { it.toIntOrNull() }
            if (core.isEmpty() || core.any { it == null }) return null
            val pre = if (dash < 0) emptyList() else t.substring(dash + 1).split('.')
            return core.map { it!! } to pre
        }
        val x = parse(a) ?: return null
        val y = parse(b) ?: return null
        for (i in 0 until maxOf(x.first.size, y.first.size)) {
            val p = x.first.getOrElse(i) { 0 }; val q = y.first.getOrElse(i) { 0 }
            if (p != q) return p.compareTo(q)
        }
        val px = x.second; val py = y.second
        if (px.isEmpty() && py.isEmpty()) return 0
        if (px.isEmpty()) return 1
        if (py.isEmpty()) return -1
        for (i in 0 until maxOf(px.size, py.size)) {
            val p = px.getOrNull(i) ?: return -1
            val q = py.getOrNull(i) ?: return 1
            val pn = p.toIntOrNull(); val qn = q.toIntOrNull()
            val c = when {
                pn != null && qn != null -> pn.compareTo(qn)
                pn != null -> -1
                qn != null -> 1
                else -> p.compareTo(q)
            }
            if (c != 0) return c
        }
        return 0
    }

    /** At least [since], or a version string that is not a version (a development build never locks the page). */
    fun supports(version: String, since: String): Boolean = (compareVersions(version, since) ?: 0) >= 0
    fun needsUpdate(version: String): Boolean = (compareVersions(version, MIN_VERSION) ?: 0) < 0

    // -- time

    fun hourMinute(hhmm: String): Pair<Int, Int>? {
        val p = hhmm.trim().split(':')
        if (p.size != 2) return null
        val h = p[0].toIntOrNull() ?: return null
        val m = p[1].toIntOrNull() ?: return null
        return if (h in 0..23 && m in 0..59) h to m else null
    }

    /** "08:00" becomes "8:00 AM" (or "08:00" on a 24-hour clock). */
    fun clockWords(hhmm: String, h24: Boolean = use24): String {
        val (h, m) = hourMinute(hhmm) ?: return hhmm
        if (h24) return "%02d:%02d".format(h, m)
        val suffix = if (h < 12) "AM" else "PM"
        val hour = if (h % 12 == 0) 12 else h % 12
        return "$hour:%02d $suffix".format(m)
    }

    /** Every half hour, plus [current] when it is off the grid. */
    fun halfHours(current: String? = null): List<String> {
        val times = (0 until 48).map { "%02d:%02d".format(it / 2, (it % 2) * 30) }.toMutableList()
        current?.let { hourMinute(it) }?.let { (h, m) ->
            val clean = "%02d:%02d".format(h, m)
            if (clean !in times) { times += clean; times.sort() }
        }
        return times
    }

    /** ISO 8601 from the plugin: seconds, minutes only, fractions, "Z" and ±HH:MM or ±HHMM. Null when it isn't one. */
    fun parseInstant(raw: String?): Instant? {
        var s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        s = s.replace('t', 'T').replace('z', 'Z')
        Regex("""^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2})(Z|[+-]\d{2}:?\d{2})?$""").matchEntire(s)?.let { m ->
            s = m.groupValues[1] + ":00" + m.groupValues[2].ifEmpty { "Z" }
        }
        s = s.replace(Regex("""([+-]\d{2})(\d{2})$"""), "$1:$2")
        return runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()
    }

    /** The explicit UTC offset of an ISO timestamp ("+02:00", "Z"), in seconds. */
    fun offsetSeconds(text: String): Int? {
        val s = text.trim()
        if (s.endsWith("Z") || s.endsWith("z")) return 0
        val t = s.indexOfFirst { it == 'T' || it == 't' }
        if (t < 0) return null
        val time = s.substring(t + 1)
        val sign = time.indexOfLast { it == '+' || it == '-' }
        if (sign < 0) return null
        val tail = time.substring(sign + 1).replace(":", "")
        if (tail.length != 4) return null
        val hh = tail.take(2).toIntOrNull() ?: return null
        val mm = tail.drop(2).toIntOrNull() ?: return null
        return (if (time[sign] == '-') -1 else 1) * (hh * 3600 + mm * 60)
    }

    /** The gateway's clock: an IANA name, UTC/GMT, the offset of `next_checkin`, else this device's. */
    fun gatewayZone(s: ProStatus): ZoneId {
        val tz = s.timezone
        if (tz != null && tz.contains("/")) runCatching { return ZoneId.of(tz) }
        if (tz?.uppercase() == "UTC" || tz?.uppercase() == "GMT") return ZoneOffset.UTC
        s.nextCheckinOffsetSeconds?.let { secs -> runCatching { return ZoneOffset.ofTotalSeconds(secs) } }
        return ZoneId.systemDefault()
    }

    /** "today, 1:00 PM", "tomorrow, 8:00 AM", "Monday, 8:00 AM". */
    fun dayAndTime(at: Instant, now: Instant, zone: ZoneId): String {
        val a = at.atZone(zone)
        val days = ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), a.toLocalDate())
        val time = clockWords("%02d:%02d".format(a.hour, a.minute))
        return when {
            days <= 0 -> "today, $time"
            days == 1L -> "tomorrow, $time"
            else -> "${a.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())}, $time"
        }
    }

    fun dayAtTime(at: Instant, now: Instant, zone: ZoneId): String = dayAndTime(at, now, zone).replace(", ", " at ")

    /** The next midnight on [zone]'s clock (Pause Until Tomorrow). */
    fun nextMidnight(now: Instant, zone: ZoneId): Instant =
        now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()

    fun pausedWords(s: ProStatus, now: Instant): String? {
        val until = s.pausedUntil?.takeIf { it.isAfter(now) } ?: return null
        val zone = gatewayZone(s)
        val u = until.atZone(zone)
        val days = ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), u.toLocalDate())
        val atMidnight = u.hour == 0 && u.minute == 0
        if (days == 1L && atMidnight) return "Paused until tomorrow"
        return "Paused until ${dayAndTime(until, now, zone)}"
    }

    // -- quiet hours

    /** True when [hhmm] is inside the half-open window [start, end), which wraps midnight when start > end. */
    fun isInQuietHours(hhmm: String, start: String, end: String): Boolean {
        val (th, tm) = hourMinute(hhmm) ?: return false
        val (sh, sm) = hourMinute(start) ?: return false
        val (eh, em) = hourMinute(end) ?: return false
        val t = th * 60 + tm; val s = sh * 60 + sm; val e = eh * 60 + em
        if (s == e) return false
        return if (s < e) t in s until e else t >= s || t < e
    }

    fun pageOnly(s: ProStatus): Boolean = s.findsGoTo.lowercase() == "page" && supports(s.version, PAGE_ONLY_VERSION)

    fun quietClashes(s: ProStatus): ProClashes {
        if (s.isObserveOnly || pageOnly(s)) return ProClashes()
        fun inQuiet(t: String) = isInQuietHours(t, s.quietStart, s.quietEnd)
        return ProClashes(
            morning = s.morningCheckin && inQuiet(s.checkinTime),
            midday = s.middayCheckin && inQuiet(s.middayTime),
            evening = s.eveningLookahead && supports(s.version, NIGHT_BEFORE_VERSION) && inQuiet(s.eveningTime),
        )
    }

    fun quietClashWords(s: ProStatus, slot: String): String = when (slot) {
        "evening" -> QUIET_SKIP
        "midday" -> "It still posts at ${clockWords(s.middayTime)}, inside quiet hours."
        else -> "It still posts at ${clockWords(s.checkinTime)}, inside quiet hours."
    }

    fun quietOverlapNote(s: ProStatus): String? {
        val c = quietClashes(s)
        val out = mutableListOf<String>()
        when {
            c.morning && c.midday -> out += "The morning and midday check-ins still post at their times, inside quiet hours."
            c.morning -> out += "The morning check-in still posts at ${clockWords(s.checkinTime)}, inside quiet hours."
            c.midday -> out += "The midday check-in still posts at ${clockWords(s.middayTime)}, inside quiet hours."
        }
        if (c.evening) out += "The night-before heads-up is skipped while quiet hours are on."
        return out.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    fun quietHoursSummary(s: ProStatus): String = "${clockWords(s.quietStart)} – ${clockWords(s.quietEnd)}"
    fun clockZoneNote(s: ProStatus): String =
        s.timezone?.takeIf { it.isNotEmpty() }?.let { "Times use your gateway’s clock ($it)." } ?: "Times use your gateway’s clock."

    // -- schedule trouble and the headline

    /** The timer Hermes would not set for something that is on, or null. The plugin's own report wins. */
    fun scheduleProblem(s: ProStatus): ProSchedule? {
        if (!s.enabled || s.isObserveOnly) return null
        s.reportedScheduleTrouble?.let { return it }
        val jobs = listOf(
            Triple("morning", s.morningCheckin, s.briefJob),
            Triple("midday", s.middayCheckin, s.middayJob),
            Triple("evening", s.eveningLookahead, s.eveningJob),
            Triple("radar", s.liveRadarHours > 0 && s.scoutToolsEnabled, s.radarJob),
        ).filter { it.second }
        jobs.firstOrNull { it.third == "unavailable" }?.let { return ProSchedule(it.first, "unsupported") }
        jobs.firstOrNull { it.third == "degraded" }?.let { return ProSchedule(it.first, "refused") }
        return null
    }

    fun jobWord(job: String): String = when (job.lowercase()) {
        "midday" -> "midday"; "evening" -> "night-before"; "radar" -> "daytime heads-up"; else -> "morning"
    }

    fun scheduleTroubleWords(p: ProSchedule): String =
        if (!p.canRetry) "This Hermes can’t run scheduled jobs" else "Hermes refused the ${jobWord(p.job)} timer"

    fun missedCheckinWords(m: ProMissed): String {
        val what = when (m.slot) { "midday" -> "The midday check-in"; "evening" -> "The night-before heads-up"; else -> "The morning check-in" }
        return when (m.reason) {
            "host_offline" -> "$what didn’t run because Hermes was offline."
            "schedule_refused" -> "$what didn’t run because Hermes refused its timer."
            else -> "$what didn’t run."
        }
    }

    fun headsUpsOnly(s: ProStatus): Boolean =
        !s.morningCheckin && !s.middayCheckin && (s.eveningLookahead || (s.liveRadarHours > 0 && s.scoutToolsEnabled))

    /** The next morning or midday check-in after [now] on [zone]'s clock; both follow Active Days. */
    fun nextCheckin(s: ProStatus, now: Instant, zone: ZoneId): Instant? {
        val slots = mutableListOf<String>()
        if (s.morningCheckin) slots += s.checkinTime
        if (s.middayCheckin) slots += s.middayTime
        if (slots.isEmpty()) return null
        val today = now.atZone(zone).toLocalDate()
        for (offset in 0L until 8L) {
            val day = today.plusDays(offset)
            val weekend = day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY
            if (s.checkinDays == "weekdays" && weekend) continue
            val best = slots.mapNotNull { t -> hourMinute(t)?.let { (h, m) -> ZonedDateTime.of(day, LocalTime.of(h, m), zone).toInstant() } }
                .filter { it.isAfter(now) }.minOrNull()
            if (best != null) return best
        }
        return null
    }

    fun nextCheckinSummary(s: ProStatus, now: Instant): String? {
        if (s.isObserveOnly) return null
        val zone = gatewayZone(s)
        val at = s.nextCheckinAt
        if (s.hasNextCheckinField) {
            return at?.takeIf { it.isAfter(now.minusSeconds(60)) }?.let { dayAndTime(it, now, zone) }
        }
        if (at != null && at.isAfter(now.minusSeconds(60))) return dayAndTime(at, now, zone)
        return nextCheckin(s, now, zone)?.let { dayAndTime(it, now, zone) }
    }

    fun headline(s: ProStatus, now: Instant): ProHeadline {
        if (!s.enabled) return ProHeadline("Off · Nothing is read, noted or sent", ProTone.Off)
        scheduleProblem(s)?.let { return ProHeadline(scheduleTroubleWords(it), ProTone.Warn) }
        if (s.checkingInNow) return ProHeadline("Checking in now…", ProTone.Busy)
        pausedWords(s, now)?.let { return ProHeadline(it, ProTone.Quiet) }
        if (s.isObserveOnly) return ProHeadline("On · Keeping track quietly", ProTone.On)
        if (pageOnly(s)) return ProHeadline("On · $PAGE_ONLY_TITLE", ProTone.On)
        val next = nextCheckinSummary(s, now)
        if (s.quietHoursActive) {
            val until = "Quiet until ${clockWords(s.quietEnd)}"
            return ProHeadline(next?.let { "$until · Next check-in $it" } ?: until, ProTone.Quiet)
        }
        if (next != null) return ProHeadline("On · Next check-in $next", ProTone.On)
        if (headsUpsOnly(s)) return ProHeadline("On · Heads-ups only", ProTone.On)
        return ProHeadline("On · No check-in scheduled", ProTone.Warn)
    }

    /** Settings' row value: Off, Paused, On, or "On · Next 8:00 AM". */
    fun rootRowValue(s: ProStatus, now: Instant): String {
        if (!s.enabled) return "Off"
        if (s.isObserveOnly || s.pausedUntil?.isAfter(now) == true) return "Paused"
        val next = s.nextCheckinAt?.takeIf { it.isAfter(now) } ?: return "On"
        val t = next.atZone(gatewayZone(s))
        return "On · Next ${clockWords("%02d:%02d".format(t.hour, t.minute))}"
    }

    fun speakUpSubtitle(s: ProStatus, bot: String): String = when {
        s.isObserveOnly -> "Keeping track quietly"
        pageOnly(s) -> "Check-ins, heads-ups and nudges stay on the Proactivity page"
        else -> "Check-ins, heads-ups and nudges in $bot’s chat"
    }

    fun turnedOnWords(s: ProStatus, bot: String, now: Instant): String {
        val first = s.nextCheckinAt?.takeIf { !s.isObserveOnly && it.isAfter(now) }
            ?.let { "First check-in ${dayAtTime(it, now, gatewayZone(s))}." }
        return listOfNotNull(first ?: "On for $bot.", "It’s reading your recent chats now. Nothing is sent.".takeIf { s.firstScanStarted }).joinToString(" ")
    }

    // -- the numbers

    fun openItemsWords(s: ProStatus): String {
        val parts = listOfNotNull("${s.openLoops} open".takeIf { s.openLoops > 0 }, "${s.snoozedLoops} snoozed".takeIf { s.snoozedLoops > 0 })
        return if (parts.isEmpty()) "None" else parts.joinToString(" · ")
    }

    fun usageTodayLabel(s: ProStatus): String = if (s.inboxToChat) "Nudges Today" else "Suggestions Today"
    fun messagesTodayWords(s: ProStatus): String =
        if (s.inboxToChat) "${s.messagesUsed} of ${s.messagesLimit}" else "${s.offersUsed} of ${s.offersLimit}"
    fun messagesADayWords(n: Int): String = if (n <= 0) "None" else "$n"

    fun lastLookedWords(at: Instant?, now: Instant): String {
        at ?: return "Not yet"
        val sec = ChronoUnit.SECONDS.between(at, now)
        return when {
            sec < 60 -> "Just now"
            sec < 3600 -> "${sec / 60}m ago"
            sec < 86400 -> "${sec / 3600}h ago"
            else -> (sec / 86400).let { if (it == 1L) "Yesterday" else "${it}d ago" }
        }
    }

    fun chatsScannedWords(at: Instant?, now: Instant): String {
        at ?: return "No chats scanned yet"
        val w = lastLookedWords(at, now)
        return "Chats scanned " + if (w == "Just now" || w == "Yesterday") w.replaceFirstChar { it.lowercase() } else w
    }

    val dayChoices = listOf("daily" to "Every day", "weekdays" to "Weekdays")
    val lookChoices = listOf(0 to "Off", 2 to "Every 2 hours", 3 to "Every 3 hours", 4 to "Every 4 hours")
    fun daysWords(d: String) = dayChoices.firstOrNull { it.first == d }?.second ?: "Every day"
    fun looksWords(h: Int) = lookChoices.firstOrNull { it.first == h }?.second ?: "Every $h hours"

    fun lookbackChoices(current: Int): List<Int> {
        val hours = mutableListOf(24, 48, 72, 168, 336)
        if (current > 0 && current !in hours) { hours += current; hours.sort() }
        return hours
    }

    fun lookbackWords(h: Int): String = when {
        h == 168 -> "1 week"
        h == 336 -> "2 weeks"
        h > 0 && h % 24 == 0 -> if (h == 24) "1 day" else "${h / 24} days"
        else -> if (h == 1) "1 hour" else "$h hours"
    }

    fun pace(s: ProStatus): ProPace = ProPace.presets.firstOrNull { it.matches(s) } ?: ProPace.Custom

    fun morningSummary(s: ProStatus): String = if (!s.morningCheckin) "Off" else clockWords(s.checkinTime)

    fun sourcesSummary(s: ProStatus, isMain: Boolean): String {
        val gbrain = s.gbrainAvailable || s.gbrainEnabled
        val total = (if (isMain) 3 else 2) + (if (gbrain) 1 else 0)
        val active = (if (s.scanRecentChats) 1 else 0) + (if (s.scoutToolsEnabled) 1 else 0) +
            (if (isMain && s.watchAllBots) 1 else 0) + (if (gbrain && s.gbrainEnabled) 1 else 0)
        return when (active) { 0 -> "Off"; total -> "All on"; else -> "$active of $total on" }
    }

    fun sourcesList(s: ProStatus, isMain: Boolean): String {
        val names = listOfNotNull(
            "Your chats".takeIf { s.scanRecentChats }, "Connected apps".takeIf { s.scoutToolsEnabled },
            "Other bots".takeIf { isMain && s.watchAllBots }, "GBrain".takeIf { s.gbrainEnabled },
        )
        return if (names.isEmpty()) "Not reading any sources" else names.joinToString(", ")
    }

    data class Place(val value: String, val title: String, val detail: String)

    fun placeChoices(bot: String) = listOf(
        Place("chat", "In $bot’s Chat", "Messages you right in chat when something needs you."),
        Place("ideas", "Tasks › Ideas", "Saves cards in Tasks › Ideas to review on your own time."),
        Place("page", PAGE_ONLY_TITLE, "Nothing is posted in chat: check-ins, heads-ups and nudges all wait on the Proactivity page."),
    )

    fun placeWords(place: String, bot: String?): String = when (place.lowercase()) {
        "ideas" -> "Tasks › Ideas"
        "page" -> PAGE_ONLY_TITLE
        else -> if (!bot.isNullOrEmpty()) "In $bot’s Chat" else "Bot Chat"
    }

    /** The real place differs from the pick (no chat, no Ideas…): the plugin's own words for why. */
    fun deliveryNote(s: ProStatus): String? {
        val real = s.inboxGoesTo ?: return null
        return if (real != s.findsGoTo) s.inboxNote?.takeIf { it.isNotEmpty() } else null
    }

    val watchForStarters = listOf("Replies I owe people", "Anything with a date this week", "Invoices and renewals")
    val leaveAloneStarters = listOf("Family plans", "Passing ideas", "Routine updates")

    fun guidanceSubtitle(s: ProStatus, bot: String): String = when {
        s.focusNote.isNotEmpty() -> "Watch for: ${s.focusNote}"
        s.skipNote.isNotEmpty() -> "Leave alone: ${s.skipNote}"
        else -> "Tell $bot what to highlight or ignore"
    }

    fun appendStarter(starter: String, current: String): String {
        val t = current.trim()
        if (t.isEmpty()) return starter
        if (t.contains(starter, ignoreCase = true)) return t
        val clean = if (t.endsWith(",") || t.endsWith(".")) t.dropLast(1).trim() else t
        return if (clean.isEmpty()) starter else "$clean, $starter"
    }

    fun speakUpMode(on: Boolean, overdueFirst: Boolean): String = if (on) (if (overdueFirst) "full" else "prep") else "observe"

    // -- errors

    /** `detail`, else `error`, else `message` of a JSON error body. */
    fun bodyDetail(body: String?): String? {
        val o = runCatching { net.sitekings.hermeshq.net.HermesJson.parseToJsonElement(body ?: "") }.getOrNull() as? JsonObject ?: return null
        return listOf("detail", "error", "message").firstNotNullOfOrNull { k -> o.str(k)?.trim()?.takeIf { it.isNotEmpty() } }
    }

    fun errorWords(status: Int?, body: String?, fallback: String = "Couldn’t reach Hermes."): String {
        if (status == null) return fallback
        bodyDetail(body)?.let { return it }
        return if (status == 409) "The chat is busy right now. Try again in a moment." else "Hermes answered HTTP $status."
    }

    /** A failed Check In Now in plain words: the cause, never a promise of a retry. */
    fun checkInFailureWords(detail: String?): String {
        val fallback = "Couldn’t start a check-in. Try Check In Now again in a moment."
        val d = detail?.trim()?.takeIf { it.isNotEmpty() } ?: return fallback
        if (d.startsWith("Could not start check-in (")) return fallback
        val lower = d.lowercase()
        if (listOf("next check", "tried again", "reconciled", "try again later").none { lower.contains(it) }) return d
        val cause = d.split(", so ").first().trim(' ', '.')
        return if (cause.isEmpty()) fallback else "$cause. Try Check In Now again in a moment."
    }

    fun checkInErrorWords(status: Int?, body: String?): String {
        if (status == null) return checkInFailureWords(null)
        bodyDetail(body)?.let { return checkInFailureWords(it) }
        return if (status == 409) "The chat is busy right now. Try Check In Now again in a moment." else checkInFailureWords(null)
    }
}

// ---- the wire -------------------------------------------------------------------------------------------------

/** A non-2xx answer from the plugin's routes. */
internal class ProHttpError(val status: Int, val body: String) : Exception("HTTP $status")

/** The opt-in Proactivity plugin's REST routes (upstream `ProactivityBetaAPI`). Every call carries `?profile=` except for the main bot. */
class ProactivityApi(private val conn: GatewayConnection, val profile: String) {
    private val query: List<Pair<String, String>> get() = scopeQuery(profile)?.let { listOf("profile" to it) } ?: emptyList()

    private suspend fun send(method: String, path: String, body: JsonElement? = null): HttpAnswer {
        val a = conn.http.request(method, "$ROUTE$path", query, body)
        if (a.status !in 200..299) throw ProHttpError(a.status, a.body)
        return a
    }

    internal suspend fun fetchStatus(): ProStatus =
        ProStatus.decode(send("GET", "/status").json().asObj() ?: JsonObject(emptyMap()))

    /** One PATCH of one or more settings; the answer's status replaces ours (re-read when it carries none). */
    internal suspend fun patch(fields: Map<String, JsonElement>): ProStatus {
        val root = send("PATCH", "/settings", JsonObject(fields)).json().asObj()
        val status = root?.obj("status")
        if (status != null) {
            val decoded = ProStatus.decode(status)
            return if (root.bool("first_scan_started") == true) decoded.copy(firstScanStarted = true) else decoded
        }
        return fetchStatus()
    }

    internal suspend fun checkIn() { send("POST", "/checkin", buildJsonObject { put("slot", "manual") }) }

    /** `GET /api/dashboard/plugins`: the plugin's web page path ("Open Items & History"), when it is listed. */
    internal suspend fun pagePath(): String? {
        val a = conn.http.request("GET", "/api/dashboard/plugins", query)
        if (a.status !in 200..299) return null
        val rows = (a.json() as? JsonArray) ?: (a.json().asObj()?.arr("plugins"))
        val row = rows?.mapNotNull { it.asObj() }?.firstOrNull { it.str("name") == ProLogic.PLUGIN } ?: return null
        val tab = row.obj("tab")
        if (tab?.bool("hidden") == true) return null
        return tab?.str("path")?.trim()?.takeIf { it.isNotEmpty() }?.let { if (it.startsWith("/")) it else "/$it" }
    }

    internal suspend fun rescan() { runCatching { conn.http.request("GET", "/api/dashboard/plugins/rescan", query) } }

    /** The Settings row's value: Off, Paused, On or "On · Next 8:00 AM"; nothing when not installed, the last one when it can't be read. */
    suspend fun summary(): String? {
        val key = "${conn.http.account.key}|$profile"
        return try {
            ProLogic.rootRowValue(fetchStatus(), Instant.now()).also { rowCache[key] = it }
        } catch (e: ProHttpError) {
            if (e.status == 404) { rowCache.remove(key); null } else rowCache[key]
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            rowCache[key]
        }
    }

    companion object {
        const val TITLE = "Proactivity (Beta)"
        const val ROUTE = "/api/plugins/hermes-hq-proactive"
        private val rowCache = ConcurrentHashMap<String, String>()
    }
}

// ---- the page model ------------------------------------------------------------------------------------------

internal enum class ProPlace { Setup, Main, RightNow, Schedule, Limits, Sources, Delivery, Guidance, Advanced }
internal enum class ProAction(val title: String) { CheckInNow("Check In Now"), RetrySchedule("Try Again"), OpenChat("Open Chat") }
internal data class ProFeedback(val words: String, val isError: Boolean, val place: ProPlace, val action: ProAction? = null, val problem: ProSchedule? = null)

internal sealed interface ProPhase {
    data object Loading : ProPhase
    data object NotInstalled : ProPhase
    data object NeedsRestart : ProPhase
    data class Failed(val message: String) : ProPhase
    data class Ready(val status: ProStatus) : ProPhase
}

private data class InFlight(val id: Int, val key: String, val dispatched: Boolean, val apply: (ProStatus) -> ProStatus)

/**
 * One bot's Proactivity page (upstream `ProactivityBetaModel`). Every setting is one PATCH through a single serial
 * queue; the change shows at once and the gateway's returned status replaces it, or it is dropped with a red line.
 */
internal class ProactivityModel(
    private val conn: GatewayConnection,
    private val app: AppModel,
    private val scope: CoroutineScope,
    private val context: Context,
) {
    var profile by mutableStateOf("default"); private set
    var phase by mutableStateOf<ProPhase>(ProPhase.Loading); private set
    var feedback by mutableStateOf<ProFeedback?>(null); private set
    var pending by mutableStateOf<Map<String, Int>>(emptyMap()); private set
    var tabPath by mutableStateOf("/proactive"); private set
    var updating by mutableStateOf(false); private set

    private var api = ProactivityApi(conn, profile)
    private var confirmed: ProStatus? = null
    private val inFlight = mutableListOf<InFlight>()
    private var editSerial = 0
    private var feedbackSerial = 0
    private val saveLock = Mutex()
    private val debounced = mutableMapOf<String, Pair<Job, () -> Unit>>()
    private var pollJob: Job? = null
    private var needsReturnRefresh = false
    private val prefs = context.getSharedPreferences("hermeshq_proactivity", Context.MODE_PRIVATE)

    val status: ProStatus? get() = (phase as? ProPhase.Ready)?.status
    val botName: String get() = bot(profile)
    val mainName: String get() = bot("default")
    val isMain: Boolean get() = profile.trim().lowercase() == "default"

    fun bot(p: String): String = app.botFor(p)?.name ?: "Hermes"
    fun isPending(key: String) = (pending[key] ?: 0) > 0

    private fun bump(key: String, by: Int) {
        val next = maxOf(0, (pending[key] ?: 0) + by)
        pending = if (next == 0) pending - key else pending + (key to next)
    }

    private fun recompute() {
        var base = confirmed ?: return
        inFlight.forEach { base = it.apply(base) }
        phase = ProPhase.Ready(base)
        syncPoll(base)
    }

    // -- the check-in poll: every 5 s up to 36 times while a check-in is running

    private fun syncPoll(s: ProStatus) {
        if (!s.checkingInNow) { pollJob?.cancel(); pollJob = null; return }
        if (pollJob != null) return
        val asked = profile
        pollJob = scope.launch {
            try {
                repeat(36) {
                    delay(5_000)
                    if (profile != asked) return@launch
                    val fresh = try { api.fetchStatus() } catch (e: Exception) { if (e is CancellationException) throw e; null }
                    if (fresh != null && profile == asked) {
                        confirmed = fresh; recompute()
                        if (!fresh.checkingInNow) return@launch
                    }
                }
            } finally { pollJob = null }
        }
    }

    fun shutdown() {
        pollJob?.cancel(); pollJob = null
        debounced.values.forEach { (job, flush) -> job.cancel(); flush() }
        debounced.clear()
    }

    // -- feedback: a notice clears after 4 s (10 with a button); an error stays until the next action

    fun say(words: String, place: ProPlace, error: Boolean = false, action: ProAction? = null, problem: ProSchedule? = null) {
        val serial = ++feedbackSerial
        feedback = ProFeedback(words, error, place, action, problem)
        if (error) return
        scope.launch { delay(if (action == null) 4_000 else 10_000); if (feedbackSerial == serial) feedback = null }
    }

    fun clearFeedback() { feedbackSerial++; feedback = null }

    fun perform(action: ProAction, problem: ProSchedule?) {
        when (action) {
            ProAction.CheckInNow -> scope.launch { checkIn() }
            ProAction.RetrySchedule -> problem?.let { retrySchedule(it) }
            ProAction.OpenChat -> openChat()
        }
    }

    /** Open Chat: the bot's own chat opens over Settings (upstream `openChat`). */
    fun openChat() {
        val key = conn.http.account.key
        app.pendingBot.value = AppModel.PendingBot(key, profile)
    }

    val canAskRestart: Boolean get() = MainBotRequest.canAsk(app)
    val mainBotName: String get() = MainBotRequest.mainBotName(app)

    /** "Ask <main> to Restart Hermes": the request goes to the main bot's chat, which opens (upstream `askToRestart`). */
    suspend fun askToRestart() {
        if (isPending("restart")) return
        bump("restart", 1)
        clearFeedback()
        try {
            MainBotRequest.queue(app, MainBotRequest.restartPrompt(ProactivityApi.TITLE, ProLogic.PLUGIN, botName), MainBotRequest.restartTitle(ProactivityApi.TITLE))
            say("Asked $mainBotName to restart Hermes. Tap Check Again once it’s back.", ProPlace.Setup)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            say((e as? MainBotRequest.Failure)?.message ?: MainBotRequest.COULD_NOT_SEND, ProPlace.Setup, error = true)
        } finally { bump("restart", -1) }
    }

    // -- loading

    fun selectProfile(next: String) {
        if (next == profile) return
        profile = next
        api = ProactivityApi(conn, next)
        pending = emptyMap(); confirmed = null; inFlight.clear()
        debounced.values.forEach { it.first.cancel() }; debounced.clear()
        pollJob?.cancel(); pollJob = null
        clearFeedback()
        phase = ProPhase.Loading
        scope.launch { refresh() }
    }

    /** Reads the status again. The page blanks only the first time (or for another bot); a refresh keeps what is shown. */
    suspend fun refresh() {
        val asked = profile
        val mine = api
        if (phase !is ProPhase.Ready && phase !is ProPhase.Loading) phase = ProPhase.Loading
        try {
            val s = mine.fetchStatus()
            if (asked != profile) return
            confirmed = s; recompute()
            mine.pagePath()?.let { if (asked == profile) tabPath = it }
            return
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (asked != profile) return
            if (!(e is ProHttpError && e.status == 404)) {
                val words = wordsFor(e)
                if (phase is ProPhase.Ready) say(words, ProPlace.Main, error = true) else phase = ProPhase.Failed(words)
                return
            }
        }
        // 404: the plugin is not installed, or it is installed and Hermes has not restarted with it yet.
        val found = try { listed(asked) } catch (e: Exception) { if (e is CancellationException) throw e; null }
        if (asked != profile) return
        if (found != null) {
            if (found.str("status") != "enabled") {
                runCatching {
                    conn.call("plugins.manage", buildJsonObject {
                        put("action", "toggle"); put("key", found.str("key") ?: ProLogic.PLUGIN); put("enable", true); put("profile", asked)
                    }, 60_000)
                }
            }
            phase = ProPhase.NeedsRestart
            return
        }
        phase = ProPhase.NotInstalled
    }

    private suspend fun listed(p: String): JsonObject? {
        val rows = conn.call("plugins.manage", buildJsonObject { put("action", "list"); put("profile", p) }, 30_000).asObj()?.arr("plugins")
        return rows?.mapNotNull { it.asObj() }?.firstOrNull { it.str("name") == ProLogic.PLUGIN || it.str("catalog_name") == ProLogic.PLUGIN }
    }

    private fun wordsFor(e: Throwable, fallback: String = "Couldn’t reach Hermes."): String = when (e) {
        is ProHttpError -> ProLogic.errorWords(e.status, e.body, fallback)
        is RpcException -> e.message.ifBlank { fallback }
        is GatewayError -> e.friendly.ifBlank { fallback }
        else -> fallback
    }

    // -- install

    suspend fun install() {
        if (isPending("install")) return
        bump("install", 1); clearFeedback()
        val asked = profile
        try {
            // A forced call never answers null: a blocked scan then throws.
            val result = installCall(false) ?: installCall(true)!!
            if (result.consentRequired) {
                say("Hermes asks to confirm this one in its terminal: hermes plugins install ${ProLogic.SOURCE} --enable", ProPlace.Setup, error = true)
                return
            }
            if (!result.ok && !result.named) {
                say(result.warning ?: "Couldn’t install Proactivity.", ProPlace.Setup, error = true)
                return
            }
            api.rescan()
            if (asked != profile) return
            refresh()
            say("Installed for $botName. It starts off, so turn it on when you’re ready.",
                if (phase == ProPhase.NeedsRestart) ProPlace.Setup else ProPlace.Main)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            say(wordsFor(e, "Couldn’t install Proactivity."), ProPlace.Setup, error = true)
        } finally { bump("install", -1) }
    }

    private class InstallResult(val ok: Boolean, val named: Boolean, val consentRequired: Boolean, val warning: String?)

    /** `plugins.manage install`; null means Hermes's "caution" scan (RPC 5026) blocked it and a forced retry is wanted. */
    private suspend fun installCall(force: Boolean): InstallResult? {
        val answer = try {
            conn.call("plugins.manage", buildJsonObject {
                put("action", "install"); put("profile", profile); put("identifier", ProLogic.SOURCE)
                put("force", force); put("enable", true)
            }, 120_000).asObj()
        } catch (e: RpcException) {
            if (!force && e.code == 5026 && e.message.contains("caution", ignoreCase = true)) return null
            throw e
        }
        return InstallResult(
            ok = answer?.bool("ok") == true,
            named = answer?.str("plugin_name") != null || answer?.str("name") != null,
            consentRequired = answer?.bool("consent_required") == true,
            warning = answer?.arr("warnings")?.firstOrNull()?.asStr()?.takeIf { it.isNotBlank() },
        )
    }

    /** Update Proactivity (a plugin older than the page needs): `plugins.manage update`, then a re-read. */
    suspend fun updatePlugin() {
        if (updating) return
        updating = true; clearFeedback()
        try {
            val s = status
            PluginWatch.update(app, PluginUpdate(profile, botName, ProLogic.PLUGIN, s?.version ?: "", null))
            say("Updated. Restart Hermes to use the new version.", ProPlace.Setup)
            refresh()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            say(SettingsApi.errorText(e), ProPlace.Setup, error = true)
        } finally { updating = false }
    }

    // -- the serial edit queue

    fun set(
        key: String, value: JsonElement, place: ProPlace, note: String? = null, debounceMs: Long = 0,
        saved: ((ProStatus) -> Unit)? = null, apply: (ProStatus) -> ProStatus,
    ) = setMany(mapOf(key to value), key, place, note, debounceMs, saved, apply)

    fun setMany(
        fields: Map<String, JsonElement>, pendingKey: String, place: ProPlace, note: String? = null, debounceMs: Long = 0,
        saved: ((ProStatus) -> Unit)? = null, apply: (ProStatus) -> ProStatus,
    ) {
        if (confirmed == null) return
        if (feedback?.isError == true) clearFeedback()
        val editId = ++editSerial
        debounced.remove(pendingKey)?.let { (job, _) ->
            job.cancel()
            inFlight.removeAll { it.key == pendingKey && !it.dispatched }
        }
        inFlight += InFlight(editId, pendingKey, debounceMs == 0L, apply)
        recompute()
        val asked = profile
        val mine = api
        val enqueue: () -> Unit = enqueue@{
            if (profile != asked) return@enqueue
            inFlight.indexOfFirst { it.id == editId }.takeIf { it >= 0 }?.let { inFlight[it] = inFlight[it].copy(dispatched = true) }
            bump(pendingKey, 1)
            scope.launch {
                try {
                    saveLock.withLock {
                        if (profile != asked) return@withLock
                        try {
                            val updated = mine.patch(fields)
                            if (asked != profile) return@withLock
                            confirmed = updated
                            inFlight.removeAll { it.id == editId }
                            recompute()
                            note?.let { say(it, place) }
                            saved?.invoke(updated)
                        } catch (e: Exception) {
                            if (e is CancellationException) throw e
                            if (asked != profile) return@withLock
                            inFlight.removeAll { it.id == editId }
                            recompute()
                            say(wordsFor(e, "Couldn’t save that change."), place, error = true)
                        }
                    }
                } finally { bump(pendingKey, -1) }
            }
        }
        if (debounceMs > 0) {
            val job = scope.launch {
                delay(debounceMs)
                debounced.remove(pendingKey)
                enqueue()
            }
            debounced[pendingKey] = job to enqueue
        } else enqueue()
    }

    /** Sends a debounced edit waiting under [key] now (leaving a text page). */
    fun flushPending(key: String) {
        val (job, flush) = debounced.remove(key) ?: return
        job.cancel(); flush()
    }

    // -- actions

    fun applyPace(p: ProPace) {
        val fields = p.fields() ?: return
        setMany(fields, "pace", ProPlace.Schedule, "Pace set to ${p.title}.") { p.apply(it) }
    }

    fun setEnabled(next: Boolean) {
        val name = botName
        set("enabled", JsonPrimitive(next), ProPlace.Main, note = if (next) null else "Off for $name.", saved = { updated ->
            if (next && updated.enabled) {
                say(ProLogic.turnedOnWords(updated, name, Instant.now()), ProPlace.Main, action = if (updated.isObserveOnly) null else ProAction.CheckInNow)
            }
        }) { it.copy(enabled = next) }
    }

    suspend fun checkIn() {
        if (isPending("checkin")) return
        bump("checkin", 1)
        if (feedback?.isError == true) clearFeedback()
        val asked = profile
        try {
            api.checkIn()
            if (asked != profile) return
            say("Check-in started.", ProPlace.RightNow, action = ProAction.OpenChat)
            try { api.fetchStatus().let { if (asked == profile) { confirmed = it; recompute() } } } catch (e: Exception) { if (e is CancellationException) throw e }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (asked != profile) return
            val words = if (e is ProHttpError) ProLogic.checkInErrorWords(e.status, e.body) else ProLogic.checkInFailureWords(null)
            say(words, ProPlace.RightNow, error = true)
        } finally { bump("checkin", -1) }
    }

    private val speakUpKey: String get() = "speakUpMode.${conn.http.account.key}|$profile"
    private val rememberedOnMode: String get() = if (prefs.getString(speakUpKey, null) == "full") "full" else "prep"

    fun setSpeakUp(on: Boolean) {
        val s = status ?: return
        val mode = if (on) rememberedOnMode else {
            if (!s.isObserveOnly) prefs.edit().putString(speakUpKey, s.autonomyMode).apply()
            "observe"
        }
        set("autonomy_mode", JsonPrimitive(mode), ProPlace.Schedule) { it.copy(autonomyMode = mode) }
    }

    fun setOverdueFirst(on: Boolean) {
        val mode = ProLogic.speakUpMode(true, on)
        prefs.edit().putString(speakUpKey, mode).apply()
        set("autonomy_mode", JsonPrimitive(mode), ProPlace.Advanced) { it.copy(autonomyMode = mode) }
    }

    fun pauseUntilTomorrow() {
        val s = status ?: return
        val midnight = ProLogic.nextMidnight(Instant.now(), ProLogic.gatewayZone(s))
        set("paused_until", JsonPrimitive("tomorrow"), ProPlace.Schedule) { it.copy(pausedUntil = midnight) }
    }

    fun resume() = set("paused_until", JsonPrimitive(""), ProPlace.Schedule) { it.copy(pausedUntil = null) }

    /** Try Again on a refused timer: the same setting saved again makes the plugin set its timers again. */
    fun retrySchedule(p: ProSchedule) {
        val s = status ?: return
        val fields: Map<String, JsonElement> = when (p.job) {
            "midday" -> mapOf("midday_checkin" to JsonPrimitive(s.middayCheckin))
            "evening" -> mapOf("evening_lookahead" to JsonPrimitive(s.eveningLookahead))
            "radar" -> mapOf("live_radar_hours" to JsonPrimitive(s.liveRadarHours))
            else -> mapOf("morning_checkin" to JsonPrimitive(s.morningCheckin))
        }
        setMany(fields, "schedule-retry", ProPlace.Main, saved = { updated ->
            val still = ProLogic.scheduleProblem(updated)
            if (still != null) say("${ProLogic.scheduleTroubleWords(still)}${if (still.canRetry) " again" else ""}.", ProPlace.Main, error = true)
            else say("Timer set.", ProPlace.Main)
        }) { it }
    }

    /** Open Items & History: the plugin's web page in the browser; the status is read again on return. */
    fun openHistory() {
        needsReturnRefresh = true
        openUrl(context, conn.http.baseUrl.trimEnd('/') + tabPath + (scopeQuery(profile)?.let { "?profile=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""))
    }

    fun onResume() {
        if (needsReturnRefresh) { needsReturnRefresh = false; scope.launch { refresh() } }
    }
}

// ---- the page ------------------------------------------------------------------------------------------------

private enum class ProSub { Morning, QuietHours, Sources, Delivery, Guidance, Advanced }

@Composable
fun ProactivityPage(model: AppModel, onBack: () -> Unit) {
    val conn = model.connection ?: return NotConnected(ProactivityApi.TITLE, onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pm = remember(conn) { ProactivityModel(conn, model, scope, context.applicationContext) }
    var stack by remember { mutableStateOf(listOf<ProSub>()) }
    ProLogic.use24 = android.text.format.DateFormat.is24HourFormat(context)
    BackHandler(enabled = stack.isNotEmpty()) { stack = stack.dropLast(1) }
    DisposableEffect(pm) { onDispose { pm.shutdown() } }
    LaunchedEffect(pm) { pm.refresh() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(pm, lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) pm.onResume() }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    val pop = { if (stack.isEmpty()) onBack() else stack = stack.dropLast(1) }
    val open = { sub: ProSub -> stack = stack + sub }
    when (stack.lastOrNull()) {
        null -> ProRoot(model, pm, onBack, open)
        ProSub.Morning -> ProMorningPage(pm, pop)
        ProSub.QuietHours -> ProQuietPage(pm, pop)
        ProSub.Sources -> ProSourcesPage(pm, pop)
        ProSub.Delivery -> ProDeliveryPage(pm, pop)
        ProSub.Guidance -> ProGuidancePage(pm, pop)
        ProSub.Advanced -> ProAdvancedPage(model, pm, pop)
    }
}

// ---- small pieces

@Composable
private fun Foot(text: String, color: Color? = null) {
    Text(text, style = HQType.footnote, color = color ?: HQColors.label2, modifier = Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 6.dp, bottom = 4.dp))
}

/** A section's footer: [extra] lines, then the notice or error for this [place] (with its button). */
@Composable
private fun ProFooter(pm: ProactivityModel, place: ProPlace, extra: @Composable () -> Unit = {}) {
    val context = LocalContext.current
    Column {
        extra()
        pm.feedback?.takeIf { it.place == place }?.let { f ->
            Foot(f.words, if (f.isError) HQColors.red else null)
            f.action?.let { a ->
                TextButton(onClick = { Haptics.selection(context); pm.perform(a, f.problem) }, modifier = Modifier.padding(start = 20.dp)) { Text(a.title) }
            }
        }
    }
}

private fun LazyListScope.section(key: String, header: String? = null, footer: @Composable () -> Unit = {}, rows: @Composable () -> Unit) {
    item(key = key) { Column { DividedGroup(header, null, content = rows); footer() } }
}

@Composable
private fun icon(i: androidx.compose.ui.graphics.vector.ImageVector) = RowIcon(i)

/** A row whose value is picked from a list (the iOS menu rows). */
@Composable
private fun <T> ChoiceRowPro(
    title: String, icon: RowIcon, options: List<Pair<T, String>>, selected: T, help: String? = null,
    valueColor: Color? = null, enabled: Boolean = true, onPick: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val label = options.firstOrNull { it.first == selected }?.second ?: ""
    NavRow(title, value = label, help = help, icon = icon, valueColor = valueColor, enabled = enabled) { open = true }
    if (open) ChoiceDialog(
        title, options.mapIndexed { i, o -> i.toString() to o.second }, options.indexOfFirst { it.first == selected }.takeIf { it >= 0 }?.toString(),
        onPick = { v -> open = false; options.getOrNull(v.toInt())?.first?.let(onPick) }, onDismiss = { open = false },
    )
}

@Composable
private fun TimeRow(title: String, icon: RowIcon, time: String, help: String? = null, valueColor: Color? = null, onPick: (String) -> Unit) =
    ChoiceRowPro(title, icon, ProLogic.halfHours(time).map { it to ProLogic.clockWords(it) }, time, help, valueColor, onPick = onPick)

@Composable
private fun StepperRow(title: String, icon: RowIcon, value: Int, valueText: String, range: IntRange, help: String? = null, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(29.dp), Alignment.Center) { Icon(icon.icon, null, tint = HQColors.tint, modifier = Modifier.size(22.dp)) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = HQType.body, color = HQColors.label)
            help?.let { Text(it, style = HQType.footnote, color = HQColors.label2) }
        }
        Text(valueText, style = HQType.body, color = HQColors.label2, textAlign = TextAlign.End, modifier = Modifier.padding(horizontal = 8.dp))
        StepButton(Icons.Rounded.Remove, "Fewer", value > range.first) { onChange(value - 1) }
        Spacer(Modifier.width(6.dp))
        StepButton(Icons.Rounded.Add, "More", value < range.last) { onChange(value + 1) }
    }
}

@Composable
private fun StepButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    Box(
        Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(HQColors.fill3)
            .clickable(enabled = enabled, onClickLabel = label) { Haptics.selection(context); onClick() },
        Alignment.Center,
    ) { Icon(icon, label, tint = if (enabled) HQColors.tint else HQColors.label3, modifier = Modifier.size(20.dp)) }
}

// ---- root

@Composable
private fun ProRoot(app: AppModel, pm: ProactivityModel, onBack: () -> Unit, open: (ProSub) -> Unit) {
    val plugin by PluginWatch.report.collectAsState()
    val scope = rememberCoroutineScope()
    SettingsPage(ProactivityApi.TITLE, onBack) {
        item(key = "scope") { ProfileScopePicker(app, pm.profile, pm::selectProfile) }
        item(key = "head") { ProHeader(pm) }
        when (val phase = pm.phase) {
            ProPhase.Loading -> item(key = "loading") { LoadingRow() }
            is ProPhase.Failed -> item(key = "failed") { FailureCard(phase.message, onRetry = { scope.launch { pm.refresh() } }) }
            ProPhase.NotInstalled -> { pitch(pm, "What It Does"); installRow(pm, scope) }
            ProPhase.NeedsRestart -> restartRows(pm, scope)
            is ProPhase.Ready -> ready(pm, phase.status, plugin, scope, open)
        }
    }
}

@Composable
private fun toneColor(t: ProTone): Color = when (t) {
    ProTone.On -> Tiles.green
    ProTone.Busy -> HQColors.tint
    ProTone.Warn -> HQColors.orange
    ProTone.Quiet, ProTone.Off -> HQColors.label2
}

/** The tile, the name with its Beta mark and the status line. */
@Composable
private fun ProHeader(pm: ProactivityModel) {
    val line = when (val p = pm.phase) {
        ProPhase.Loading -> ProHeadline("Checking…", ProTone.Quiet)
        is ProPhase.Failed -> ProHeadline("Can’t check right now", ProTone.Warn)
        ProPhase.NotInstalled -> ProHeadline("Not installed", ProTone.Quiet)
        ProPhase.NeedsRestart -> ProHeadline("Almost ready", ProTone.Warn)
        is ProPhase.Ready -> ProLogic.headline(p.status, Instant.now())
    }
    Column {
        Spacer(Modifier.size(10.dp))
        SettingsCard {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(11.dp)).background(Tiles.orange), Alignment.Center) {
                    Icon(Icons.Rounded.WbTwilight, null, tint = Color.White, modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Proactivity", style = HQType.headline, color = HQColors.label)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Beta", style = HQType.caption2, color = HQColors.label2,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(HQColors.fill3).padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    Text(line.words, style = HQType.subheadline, color = toneColor(line.tone))
                }
            }
        }
    }
}

@Composable
private fun PitchRow(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, title: String, detail: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(29.dp).clip(RoundedCornerShape(7.dp)).background(tint), Alignment.Center) {
            Icon(icon, null, tint = Color.White, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = HQType.body, color = HQColors.label)
            Text(detail, style = HQType.footnote, color = HQColors.label2)
        }
    }
}

/** What it does, then what it reads (the disclosure every turn-on screen shows). */
private fun LazyListScope.pitch(pm: ProactivityModel, header: String?) {
    section("pitch", header, footer = { Foot(ProLogic.DISCLOSURE) }) {
        PitchRow(Icons.Rounded.Checklist, Tiles.blue, "Keeps Track", "Notices what you’ve left open in your chats: replies you owe, deadlines, trips.")
        PitchRow(Icons.Rounded.WbTwilight, Tiles.orange, "Morning Check-Ins", "One calm message in ${pm.botName}’s chat each morning with what needs you.")
        PitchRow(Icons.Rounded.VerifiedUser, Tiles.green, "Read-Only, Always", "It only reads; it never sends, books or changes anything for you.")
    }
}

private fun LazyListScope.installRow(pm: ProactivityModel, scope: CoroutineScope) {
    section("install", footer = { ProFooter(pm, ProPlace.Setup) { Foot("Starts off by default. You choose when to turn it on.") } }) {
        val busy = pm.isPending("install")
        ActionRow(if (busy) "Installing…" else "Install for ${pm.botName}", enabled = !busy) { scope.launch { pm.install() } }
    }
}

/** Installed but not loaded yet: "Ask <main bot> to Restart Hermes" (its chat, with the request) and Check Again. */
private fun LazyListScope.restartRows(pm: ProactivityModel, scope: CoroutineScope) {
    section("restart", footer = { ProFooter(pm, ProPlace.Setup) }) {
        Text(
            "Hermes needs a restart to finish installing.", style = HQType.subheadline, color = HQColors.label2,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        )
        if (pm.canAskRestart) {
            val asking = pm.isPending("restart")
            ActionRow(if (asking) "Asking…" else "Ask ${pm.mainBotName} to Restart Hermes", enabled = !asking) { scope.launch { pm.askToRestart() } }
        }
        ActionRow("Check Again") { scope.launch { pm.refresh() } }
    }
}

private fun LazyListScope.ready(pm: ProactivityModel, s: ProStatus, plugin: PluginReport?, scope: CoroutineScope, open: (ProSub) -> Unit) {
    val problem = ProLogic.scheduleProblem(s)
    section("top", footer = {
        ProFooter(pm, ProPlace.Main) {
            if (!s.enabled) Foot("Turn on to track open items and check in.")
            if (problem != null) {
                Foot("${ProLogic.scheduleTroubleWords(problem)}. Check In Now still works.", HQColors.orange)
                if (problem.canRetry && pm.feedback?.action == null) {
                    TextButton(onClick = { pm.perform(ProAction.RetrySchedule, problem) }, enabled = !pm.isPending("schedule-retry"), modifier = Modifier.padding(start = 20.dp)) {
                        Text(if (pm.isPending("schedule-retry")) "Trying…" else "Try Again")
                    }
                }
            }
        }
    }) {
        SwitchRow("Proactivity for ${pm.botName}", s.enabled, icon = icon(Icons.Rounded.WbTwilight)) { pm.setEnabled(it) }
    }
    if (ProLogic.needsUpdate(s.version)) {
        section("outdated", footer = {
            ProFooter(pm, ProPlace.Setup) {
                Foot("${pm.botName} has version ${s.version}. These settings need Proactivity ${ProLogic.MIN_VERSION} or newer. Until then, use its own page.")
            }
        }) {
            ActionRow(if (pm.updating) "Updating Proactivity…" else "Update Proactivity", enabled = !pm.updating, icon = icon(Icons.Rounded.ArrowCircleDown)) {
                scope.launch { pm.updatePlugin() }
            }
        }
        offOverview(pm, s)
        return
    }
    if (plugin?.updates?.any { it.profile == pm.profile && it.name == ProLogic.PLUGIN } == true) {
        section("update", footer = { Foot("A newer Proactivity is ready for ${pm.botName}. Tap to update.") }) {
            NavRow(if (pm.updating) "Updating Proactivity…" else "Update Available", icon = icon(Icons.Rounded.ArrowCircleDown), badge = if (pm.updating) null else 1, chevron = false, enabled = !pm.updating) {
                scope.launch { pm.updatePlugin() }
            }
        }
    }
    if (!s.enabled) { offOverview(pm, s); return }
    todaySection(pm, s, scope)
    whenSection(pm, s, open)
    reachSection(pm, s, open)
    watchSection(pm, s, open)
    section("advanced", footer = { Foot("${ProactivityApi.TITLE} ${s.version} · for ${pm.botName}") }) {
        NavRow("Advanced", help = "Overdue items, the hourly chat check, reading tools", icon = icon(Icons.Rounded.Tune)) { open(ProSub.Advanced) }
    }
}

private fun LazyListScope.offOverview(pm: ProactivityModel, s: ProStatus) {
    pitch(pm, "What It Does")
    section("history", footer = { Foot("${ProactivityApi.TITLE} ${s.version} · for ${pm.botName}") }) {
        NavRow("Open Items & History", help = "Past items and check-in history", icon = icon(Icons.Rounded.Layers)) { pm.openHistory() }
    }
}

// ---- 1. Today

@Composable
private fun MetricsStrip(s: ProStatus) {
    val now = Instant.now()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            Metric(s.waiting.toString(), "Waiting", if (s.waiting > 0) HQColors.orange else HQColors.label, Modifier.weight(1f))
            Metric(s.openLoops.toString(), "Open Items", HQColors.label, Modifier.weight(1f))
            Metric(ProLogic.messagesTodayWords(s), ProLogic.usageTodayLabel(s), HQColors.label, Modifier.weight(1f))
        }
        val quiet = ProLogic.chatsScannedWords(s.lastCheckAt, now) +
            (" · ${s.snoozedLoops} snoozed".takeIf { s.snoozedLoops > 0 } ?: "") +
            (s.lastCheckSummary?.let { " · $it" } ?: "")
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Schedule, null, tint = HQColors.label3, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
            Text(quiet, style = HQType.footnote, color = HQColors.label2)
        }
    }
}

@Composable
private fun Metric(value: String, label: String, color: Color, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = HQType.title3, color = color)
        Text(label, style = HQType.caption1, color = HQColors.label2)
    }
}

private fun LazyListScope.todaySection(pm: ProactivityModel, s: ProStatus, scope: CoroutineScope) {
    val checking = pm.isPending("checkin") || s.checkingInNow
    section("today", "Today", footer = {
        ProFooter(pm, ProPlace.RightNow) { s.missedCheckin?.let { Foot(ProLogic.missedCheckinWords(it)) } }
    }) {
        MetricsStrip(s)
        ActionRow(if (checking) "Checking In…" else "Check In Now", enabled = !checking, icon = icon(Icons.Rounded.Bolt)) { scope.launch { pm.checkIn() } }
        NavRow("Open Items & History", help = "Cards, open items and check-in history", icon = icon(Icons.Rounded.Layers)) { pm.openHistory() }
    }
}

// ---- 2. When It Checks In

private fun LazyListScope.whenSection(pm: ProactivityModel, s: ProStatus, open: (ProSub) -> Unit) {
    val speaking = !s.isObserveOnly
    val clashes = ProLogic.quietClashes(s)
    section("when", "When It Checks In", footer = {
        ProFooter(pm, ProPlace.Schedule) {
            if (speaking && clashes.any) {
                val lines = listOfNotNull(
                    ProLogic.quietClashWords(s, "morning").takeIf { clashes.morning },
                    ProLogic.quietClashWords(s, "midday").takeIf { clashes.midday },
                    ProLogic.quietClashWords(s, "evening").takeIf { clashes.evening },
                ).joinToString(" ")
                Foot(lines, HQColors.orange)
            }
            if (s.quietHoursActive) Foot("Quiet hours are active until ${ProLogic.clockWords(s.quietEnd)}.")
            Foot(if (speaking) "${ProLogic.clockZoneNote(s)} Nothing arrives during quiet hours." else "Keeping track quietly. Nothing is posted until you turn Speak Up back on.")
        }
    }) {
        SwitchRow("Speak Up", speaking, help = ProLogic.speakUpSubtitle(s, pm.botName), icon = icon(Icons.Rounded.Textsms)) { pm.setSpeakUp(it) }
        if (speaking) {
            if (ProLogic.supports(s.version, ProLogic.PAUSE_VERSION)) PauseRow(pm, s)
            TimingRows(pm, s, clashes, open)
        }
        NavRow(
            "Quiet Hours", value = ProLogic.quietHoursSummary(s), icon = icon(Icons.Rounded.Bedtime),
            help = if (s.quietHoursActive) "Active until ${ProLogic.clockWords(s.quietEnd)}" else null,
            valueColor = if (clashes.any) HQColors.orange else null,
        ) { open(ProSub.QuietHours) }
    }
}

@Composable
private fun PauseRow(pm: ProactivityModel, s: ProStatus) {
    val busy = pm.isPending("paused_until")
    val paused = ProLogic.pausedWords(s, Instant.now())
    if (paused != null) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(29.dp), Alignment.Center) { Icon(Icons.Rounded.PauseCircle, null, tint = HQColors.tint, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(14.dp))
            Text(paused, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
            TextButton(onClick = { pm.resume() }, enabled = !busy) { Text("Resume") }
        }
    } else {
        NavRow("Pause Until Tomorrow", help = "Keeps track, posts nothing until midnight", icon = icon(Icons.Rounded.PauseCircle), chevron = false, enabled = !busy) { pm.pauseUntilTomorrow() }
    }
}

@Composable
private fun TimingRows(pm: ProactivityModel, s: ProStatus, clashes: ProClashes, open: (ProSub) -> Unit) {
    val current = ProLogic.pace(s)
    val paceOptions = (ProPace.presets + if (current == ProPace.Custom) listOf(ProPace.Custom) else emptyList()).map { it to it.title }
    ChoiceRowPro("Pace", icon(Icons.Rounded.AutoAwesome), paceOptions, current, help = current.detail) { pm.applyPace(it) }

    NavRow(
        "Morning Check-In", value = ProLogic.morningSummary(s), icon = icon(Icons.Rounded.WbTwilight),
        help = if (clashes.morning) ProLogic.quietClashWords(s, "morning") else null,
        valueColor = if (clashes.morning) HQColors.orange else null,
    ) { open(ProSub.Morning) }

    SwitchRow("Midday Check-In", s.middayCheckin, help = if (clashes.midday) ProLogic.quietClashWords(s, "midday") else null, icon = icon(Icons.Rounded.WbSunny)) { on ->
        pm.set("midday_checkin", JsonPrimitive(on), ProPlace.Schedule) { it.copy(middayCheckin = on) }
    }
    if (s.middayCheckin) TimeRow("Midday Time", icon(Icons.Rounded.Schedule), s.middayTime, valueColor = if (clashes.midday) HQColors.orange else null) { t ->
        pm.set("midday_time", JsonPrimitive(t), ProPlace.Schedule) { it.copy(middayTime = t) }
    }

    if (ProLogic.supports(s.version, ProLogic.NIGHT_BEFORE_VERSION)) {
        SwitchRow(
            "Night-Before Heads-Up", s.eveningLookahead, icon = icon(Icons.Rounded.NightsStay),
            help = if (clashes.evening) ProLogic.quietClashWords(s, "evening") else "Only when something early tomorrow needs it",
        ) { on -> pm.set("evening_lookahead", JsonPrimitive(on), ProPlace.Schedule) { it.copy(eveningLookahead = on) } }
        if (s.eveningLookahead) TimeRow("Night-Before Time", icon(Icons.Rounded.Schedule), s.eveningTime, valueColor = if (clashes.evening) HQColors.orange else null) { t ->
            pm.set("evening_time", JsonPrimitive(t), ProPlace.Schedule) { it.copy(eveningTime = t) }
        }
    }

    if (!s.scoutToolsEnabled) {
        NavRow("Daytime Heads-Ups", value = "Off", help = "Needs Connected Apps", icon = icon(Icons.Rounded.Visibility)) { open(ProSub.Sources) }
    } else {
        val held = s.liveRadarHours > 0 && s.nudgesPausedUntil?.isAfter(Instant.now()) == true
        ChoiceRowPro(
            "Daytime Heads-Ups", icon(Icons.Rounded.Visibility), ProLogic.lookChoices, s.liveRadarHours,
            help = if (held) "Paused until tomorrow" else "Between check-ins",
        ) { h -> pm.set("live_radar_hours", JsonPrimitive(h), ProPlace.Schedule) { it.copy(liveRadarHours = h) } }
    }

    ChoiceRowPro("Active Days", icon(Icons.Rounded.CalendarMonth), ProLogic.dayChoices, s.checkinDays, help = "For every check-in and heads-up") { d ->
        pm.set("checkin_days", JsonPrimitive(d), ProPlace.Schedule) { it.copy(checkinDays = d) }
    }
}

// ---- 3. How It Reaches You and 4. What It Watches

private fun LazyListScope.reachSection(pm: ProactivityModel, s: ProStatus, open: (ProSub) -> Unit) {
    val note = if (pm.isPending("finds_go_to")) null else ProLogic.deliveryNote(s)
    section("reach", "How It Reaches You", footer = {
        ProFooter(pm, ProPlace.Limits) {
            note?.let { Foot(it) }
            Foot("Beyond scheduled check-ins")
        }
    }) {
        NavRow("Where It Tells You", value = ProLogic.placeWords(s.findsGoTo, pm.botName), help = note, icon = icon(Icons.Rounded.Forum)) { open(ProSub.Delivery) }
        StepperRow("Extra Nudges a Day", icon(Icons.Rounded.Message), s.messagesLimit, ProLogic.messagesADayWords(s.messagesLimit), 0..10) { n ->
            pm.set("daily_message_budget", JsonPrimitive(n), ProPlace.Limits, debounceMs = 400) { it.copy(messagesLimit = n) }
        }
    }
}

private fun LazyListScope.watchSection(pm: ProactivityModel, s: ProStatus, open: (ProSub) -> Unit) {
    section("watch", "What It Watches", footer = { Foot("Read-only, always. It never sends, books or changes anything for you.") }) {
        NavRow(
            "What It May Read", value = ProLogic.sourcesSummary(s, pm.isMain), help = ProLogic.sourcesList(s, pm.isMain),
            icon = icon(Icons.Rounded.Search),
        ) { open(ProSub.Sources) }
        NavRow("Watch For & Leave Alone", help = ProLogic.guidanceSubtitle(s, pm.botName), icon = icon(Icons.Rounded.Checklist)) { open(ProSub.Guidance) }
    }
}

// ---- subpages

/** A subpage waits for the status; it has one whenever it was opened from the ready root. */
@Composable
private fun ProSubPage(title: String, pm: ProactivityModel, onBack: () -> Unit, content: LazyListScope.(ProStatus) -> Unit) {
    val s = pm.status
    SettingsPage(title, onBack) {
        if (s == null) item(key = "loading") { LoadingRow() } else content(s)
    }
}

@Composable
private fun ProMorningPage(pm: ProactivityModel, onBack: () -> Unit) = ProSubPage("Morning Check-In", pm, onBack) { s ->
    val clash = ProLogic.quietClashes(s).morning
    section("morning", footer = { ProFooter(pm, ProPlace.Schedule) { Foot("One short summary in ${pm.botName}’s chat each morning.") } }) {
        SwitchRow("Morning Check-In", s.morningCheckin, icon = icon(Icons.Rounded.WbTwilight)) { on ->
            pm.set("morning_checkin", JsonPrimitive(on), ProPlace.Schedule) { it.copy(morningCheckin = on) }
        }
    }
    if (s.morningCheckin) section("timing", "Timing", footer = {
        Column {
            if (clash) Foot(ProLogic.quietClashWords(s, "morning"), HQColors.orange)
            Foot("${ProLogic.clockZoneNote(s)} Its days are the main page’s Active Days. Say So on a Quiet Morning sends a one-line all-clear when nothing needs you.")
        }
    }) {
        TimeRow("Time", icon(Icons.Rounded.Schedule), s.checkinTime, valueColor = if (clash) HQColors.orange else null) { t ->
            pm.set("checkin_time", JsonPrimitive(t), ProPlace.Schedule) { it.copy(checkinTime = t) }
        }
        SwitchRow("Say So on a Quiet Morning", s.morningAllClear, help = "Send a one-line all-clear when nothing needs you.", icon = icon(Icons.Rounded.Check)) { on ->
            pm.set("morning_all_clear", JsonPrimitive(on), ProPlace.Schedule) { it.copy(morningAllClear = on) }
        }
    }
}

@Composable
private fun ProQuietPage(pm: ProactivityModel, onBack: () -> Unit) = ProSubPage("Quiet Hours", pm, onBack) { s ->
    section("quiet", "Quiet Window", footer = {
        ProFooter(pm, ProPlace.Schedule) {
            if (s.quietHoursActive) Foot("Quiet hours are active right now until ${ProLogic.clockWords(s.quietEnd)}.", HQColors.tint)
            ProLogic.quietOverlapNote(s)?.let { Foot(it, HQColors.orange) }
            Foot("${ProLogic.QUIET_RULE} ${ProLogic.clockZoneNote(s)}")
        }
    }) {
        TimeRow("Quiet From", icon(Icons.Rounded.Bedtime), s.quietStart) { t -> pm.set("quiet_start", JsonPrimitive(t), ProPlace.Schedule) { it.copy(quietStart = t) } }
        TimeRow("Quiet Until", icon(Icons.Rounded.WbSunny), s.quietEnd) { t -> pm.set("quiet_end", JsonPrimitive(t), ProPlace.Schedule) { it.copy(quietEnd = t) } }
    }
}

@Composable
private fun ProSourcesPage(pm: ProactivityModel, onBack: () -> Unit) = ProSubPage("What It May Read", pm, onBack) { s ->
    val gbrainShown = ProLogic.supports(s.version, ProLogic.GBRAIN_VERSION)
    val gbrainUsable = s.gbrainAvailable || s.gbrainEnabled
    section("sources", "Sources", footer = {
        ProFooter(pm, ProPlace.Sources) {
            Foot(ProLogic.DISCLOSURE)
            if (gbrainShown && !gbrainUsable) Foot(gbrainWords(false))
        }
    }) {
        SwitchRow("Your 1:1 Chats", s.scanRecentChats, help = "Private chats with ${pm.botName}. Never group chats, scheduled jobs, or helper agents.", icon = icon(Icons.Rounded.Forum)) { on ->
            pm.set("scan_recent_chats", JsonPrimitive(on), ProPlace.Sources) { it.copy(scanRecentChats = on) }
        }
        SwitchRow("Connected Apps", s.scoutToolsEnabled, help = "Calendar, email, docs, and chat apps connected to ${pm.botName}. Needed for Daytime Heads-Ups.", icon = icon(Icons.Rounded.GridView)) { on ->
            pm.set("scout_tools_enabled", JsonPrimitive(on), ProPlace.Sources) { it.copy(scoutToolsEnabled = on) }
        }
        if (pm.isMain) SwitchRow("Your Other Bots", s.watchAllBots, help = "Summarizes unanswered updates from your other bots so you hear everything in one place.", icon = icon(Icons.Rounded.Groups)) { on ->
            pm.set("watch_all_bots", JsonPrimitive(on), ProPlace.Sources) { it.copy(watchAllBots = on) }
        }
        if (gbrainShown) SwitchRow("GBrain Knowledge Base", s.gbrainEnabled, help = gbrainWords(gbrainUsable), enabled = gbrainUsable, icon = icon(Icons.Rounded.Psychology)) { on ->
            pm.set("gbrain_enabled", JsonPrimitive(on), ProPlace.Sources) { it.copy(gbrainEnabled = on) }
        }
    }
}

private fun gbrainWords(available: Boolean): String =
    if (available) "Read-only background on people, companies, and projects from your local GBrain."
    else "GBrain is unavailable on the computer running Hermes. Open GBrain in HQ for setup instructions."

@Composable
private fun ProDeliveryPage(pm: ProactivityModel, onBack: () -> Unit) = ProSubPage("Where It Tells You", pm, onBack) { s ->
    val note = if (pm.isPending("finds_go_to")) null else ProLogic.deliveryNote(s)
    section("delivery", "Delivery", footer = { ProFooter(pm, ProPlace.Delivery) { note?.let { Foot(it) } } }) {
        ProLogic.placeChoices(pm.botName).forEach { c ->
            RadioRow(c.title, s.findsGoTo == c.value, help = c.detail) {
                pm.set("finds_go_to", JsonPrimitive(c.value), ProPlace.Delivery) { it.copy(findsGoTo = c.value) }
            }
        }
    }
    if (s.findsGoTo == "chat") section("before", "Before Messaging", footer = { Foot("Before messaging about something urgent, does a quick read-only lookup first.") }) {
        SwitchRow("Look Into It First", s.chatLookup, icon = icon(Icons.Rounded.Search)) { on ->
            pm.set("chat_lookup", JsonPrimitive(on), ProPlace.Delivery) { it.copy(chatLookup = on) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StarterChips(starters: List<String>, draft: String, onPick: (String) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        starters.forEach { starter ->
            val added = draft.contains(starter, ignoreCase = true)
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(HQColors.fill3).clickable(enabled = !added, role = androidx.compose.ui.semantics.Role.Button) { onPick(starter) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (added) { Icon(Icons.Rounded.Check, null, tint = HQColors.label2, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
                Text(starter, style = HQType.footnote, color = if (added) HQColors.label2 else HQColors.tint)
            }
        }
    }
}

@Composable
private fun ProGuidancePage(pm: ProactivityModel, onBack: () -> Unit) {
    DisposableEffect(pm) { onDispose { pm.flushPending("focus_note"); pm.flushPending("skip_note") } }
    var focus by remember { mutableStateOf(pm.status?.focusNote ?: "") }
    var skip by remember { mutableStateOf(pm.status?.skipNote ?: "") }
    fun save(key: String, text: String, debounce: Long, apply: (ProStatus, String) -> ProStatus) {
        val t = text.trim()
        pm.set(key, JsonPrimitive(t), ProPlace.Guidance, note = "Saved.", debounceMs = debounce) { apply(it, t) }
    }
    ProSubPage("Watch For & Leave Alone", pm, onBack) { _ ->
        section("focus", "Watch For", footer = { ProFooter(pm, ProPlace.Guidance) { Foot("In your own words, what ${pm.botName} should look out for.") } }) {
            FieldRow(focus, { focus = it; save("focus_note", it, 800) { s, t -> s.copy(focusNote = t) } }, "Replies I owe people, anything with a date this week.", label = "Watch for", singleLine = false, minLines = 3)
            if (focus.isNotEmpty()) TextButton(onClick = { focus = ""; save("focus_note", "", 0) { s, t -> s.copy(focusNote = t) } }, modifier = Modifier.padding(start = 8.dp)) { Text("Clear") }
            StarterChips(ProLogic.watchForStarters, focus) { st -> focus = ProLogic.appendStarter(st, focus); save("focus_note", focus, 0) { s, t -> s.copy(focusNote = t) } }
        }
        section("skip", "Leave Alone", footer = { Foot("What ${pm.botName} should never bring up. Changes save automatically.") }) {
            FieldRow(skip, { skip = it; save("skip_note", it, 800) { s, t -> s.copy(skipNote = t) } }, "Family plans, passing ideas, routine updates.", label = "Leave alone", singleLine = false, minLines = 3)
            if (skip.isNotEmpty()) TextButton(onClick = { skip = ""; save("skip_note", "", 0) { s, t -> s.copy(skipNote = t) } }, modifier = Modifier.padding(start = 8.dp)) { Text("Clear") }
            StarterChips(ProLogic.leaveAloneStarters, skip) { st -> skip = ProLogic.appendStarter(st, skip); save("skip_note", skip, 0) { s, t -> s.copy(skipNote = t) } }
        }
    }
}

@Composable
private fun ProAdvancedPage(app: AppModel, pm: ProactivityModel, onBack: () -> Unit) {
    val roster by app.roster.collectAsState()
    val others = scopeChoices(roster.bots).filter { it.profile != pm.profile }
    ProSubPage("Advanced", pm, onBack) { s ->
        section("checkins", "Check-Ins", footer = { ProFooter(pm, ProPlace.Advanced) }) {
            SwitchRow(
                "Put Overdue Items First", s.overdueFirst && !s.isObserveOnly, enabled = !s.isObserveOnly, icon = icon(Icons.Rounded.PriorityHigh),
                help = if (s.isObserveOnly) "Turn on Speak Up first." else "Marks overdue items time-sensitive and brings them up first.",
            ) { pm.setOverdueFirst(it) }
        }
        section("chats", "In Chats", footer = { Foot("Controls read-only follow-ups, how many open items enter an ordinary reply, and repeated-request suggestions.") }) {
            SwitchRow("Go One Step Further in Chats", s.inTurnEnabled, help = "Does the one obvious read-only check in its reply instead of only suggesting it.", icon = icon(Icons.Rounded.AutoAwesome)) { on ->
                pm.set("in_turn_enabled", JsonPrimitive(on), ProPlace.Advanced) { it.copy(inTurnEnabled = on) }
            }
            StepperRow("Open Items per Message", icon(Icons.Rounded.FormatListNumbered), s.maxContextLoops, "${s.maxContextLoops}", 0..8, "The most it brings into one ordinary reply") { n ->
                pm.set("max_context_loops", JsonPrimitive(n), ProPlace.Advanced, debounceMs = 400) { it.copy(maxContextLoops = n) }
            }
            SwitchRow("Notice Repeated Requests", s.patternDetection, help = "Suggests turning something you ask for again and again into a skill or a scheduled job.", icon = icon(Icons.Rounded.Repeat)) { on ->
                pm.set("pattern_detection_enabled", JsonPrimitive(on), ProPlace.Advanced) { it.copy(patternDetection = on) }
            }
        }
        section("hourly", "Hourly Chat Check", footer = {
            Foot("Reads new 1:1 chats with ${pm.botName} each hour to keep open items current without posting. With the small model off, it uses fixed rules only.")
        }) {
            SwitchRow("Hourly Chat Check", s.idleSweepEnabled, help = "Reads new messages each hour to keep open items current. It never posts.", icon = icon(Icons.Rounded.History)) { on ->
                pm.set("idle_sweep_enabled", JsonPrimitive(on), ProPlace.Advanced) { it.copy(idleSweepEnabled = on) }
            }
            SwitchRow("Let the Hourly Check Use a Small Model", s.allowLlmInSweep, enabled = s.idleSweepEnabled, help = "Off: fixed rules only, at no model cost.", icon = icon(Icons.Rounded.Memory)) { on ->
                pm.set("allow_llm_in_sweep", JsonPrimitive(on), ProPlace.Advanced) { it.copy(allowLlmInSweep = on) }
            }
            SwitchRow("Read Your Recent 1:1 Chats", s.scanRecentChats, help = "Private chats with ${pm.botName}. Never group chats, scheduled jobs or helper agents.", icon = icon(Icons.Rounded.Forum)) { on ->
                pm.set("scan_recent_chats", JsonPrimitive(on), ProPlace.Advanced) { it.copy(scanRecentChats = on) }
            }
            ChoiceRowPro(
                "Initial Chat Lookback", icon(Icons.Rounded.Schedule), ProLogic.lookbackChoices(s.scanLookbackHours).map { it to ProLogic.lookbackWords(it) },
                s.scanLookbackHours, help = "How far back the first scan reads",
            ) { h -> pm.set("scan_lookback_hours", JsonPrimitive(h), ProPlace.Advanced) { it.copy(scanLookbackHours = h) } }
            StepperRow("Days Before a Stale Nudge", icon(Icons.Rounded.HourglassEmpty), s.staleWaitingDays, "${s.staleWaitingDays}", 1..30, "How long something you’re waiting on sits quiet before a check-in mentions it") { n ->
                pm.set("stale_waiting_days", JsonPrimitive(n), ProPlace.Advanced, debounceMs = 400) { it.copy(staleWaitingDays = n) }
            }
        }
        section("reading", "Reading", footer = { Foot("Lets check-ins run a few read-only command-line tools. Never a shell, never a write.") }) {
            SwitchRow("Read Mail and Calendar Directly", s.cliReadEnabled, icon = icon(Icons.Rounded.Terminal)) { on ->
                pm.set("cli_read_enabled", JsonPrimitive(on), ProPlace.Advanced) { it.copy(cliReadEnabled = on) }
            }
        }
        if (others.isNotEmpty()) section("teammates", "Teammate Bots", footer = {
            Foot(
                if (pm.isMain) "None picked: it reads all your other bots while Your Other Bots is on. Pick some to read only those."
                else "None picked: it reads only ${pm.botName}. Pick bots to include your chats with them and their unanswered reports.",
            )
        }) {
            others.forEach { b ->
                SwitchRow(b.name, b.profile in s.watchBots, icon = icon(Icons.Rounded.Person)) { on ->
                    val names = if (on) (s.watchBots + b.profile).distinct() else s.watchBots - b.profile
                    pm.set("watch_bots", JsonArray(names.map { JsonPrimitive(it) }), ProPlace.Advanced) { it.copy(watchBots = names) }
                }
            }
        }
    }
}
