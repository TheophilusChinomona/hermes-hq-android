package net.sitekings.hermeshq.screen

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.RpcTransportException
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import java.security.MessageDigest

// Bot Screen's wire (upstream HermesKit/Screen/ScreenWire.swift, docs/spec/3x-screen.md §2): the display status as Hermes
// sends it, the exact params of the `display.*` calls (Hermes answers an unknown param with error 4000), the tone and
// kind rules and the display socket's URL. Pure values; nothing here talks to the network.

enum class ScreenHolder { AGENT, HUMAN }

data class ScreenLease(val holder: ScreenHolder = ScreenHolder.AGENT, val viewerHash: String? = null, val epoch: Int = 0) {
    /** A lease whose epoch is lower than the one held is stale (`isOlderLease`). */
    fun isOlder(than: ScreenLease?): Boolean = than != null && epoch < than.epoch

    companion object {
        /** Null unless it is an object with a known holder (a wrong shape is "no lease known"). */
        fun parse(value: JsonElement?): ScreenLease? {
            val o = value.asObj() ?: return null
            val holder = when (o.str("holder")) { "agent" -> ScreenHolder.AGENT; "human" -> ScreenHolder.HUMAN; else -> return null }
            return ScreenLease(holder, o.str("viewer_hash")?.takeIf { it.isNotEmpty() }, maxOf(0, o.int("epoch") ?: 0))
        }
    }
}

data class ScreenStatus(
    val supported: Boolean = false,
    val installed: Boolean = false,
    val running: Boolean = false,
    val display: String? = null,
    val geometry: String? = null,
    val installCommand: String? = null,
    val blocker: String? = null,
    val placement: String? = null,
    val lease: ScreenLease? = null,
    /** How Hermes names this screen in its `display.*` events. */
    val profileKey: String? = null,
    /** Dependencies the desktop still lacks (`missing`). */
    val missing: List<String> = emptyList(),
) {
    /** The Mac's own console, shared by every bot on it. */
    val isMac: Boolean get() = display == "This Mac"

    companion object {
        /** Null unless the answer is an object. Every field is optional on read. */
        fun parse(value: JsonElement?): ScreenStatus? {
            val o = value.asObj() ?: return null
            fun text(k: String) = o.str(k)?.let(ScreenWire::plain)?.takeIf { it.isNotEmpty() }
            return ScreenStatus(
                supported = o.bool("supported") == true, installed = o.bool("installed") == true, running = o.bool("running") == true,
                display = o.str("display"), geometry = o.str("geometry"), installCommand = o.str("install_command")?.takeIf { it.isNotBlank() },
                blocker = text("blocker"), placement = o.str("placement"), lease = ScreenLease.parse(o["lease"]),
                profileKey = o.str("profile_key")?.takeIf { it.isNotEmpty() },
                missing = (o["missing"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }.orEmpty(),
            )
        }
    }
}

/** `display.observe`'s answer: the status, a single-use ticket, the socket path and this viewer's id. */
data class ScreenObserved(val status: ScreenStatus, val ticket: String, val path: String, val viewerId: String) {
    companion object {
        fun parse(value: JsonElement?): ScreenObserved? {
            val status = ScreenStatus.parse(value) ?: return null
            val o = value.asObj() ?: return null
            val ticket = o.str("ticket")?.takeIf { it.isNotEmpty() } ?: return null
            val path = o.str("path") ?: return null
            val id = o.str("viewer_id")?.takeIf { it.isNotEmpty() } ?: return null
            return ScreenObserved(status, ticket, path, id)
        }
    }
}

/** What a bot's screen is doing (`V/screen-portal.tsx` portalTone). */
enum class ScreenTone { UNKNOWN, UNAVAILABLE, UNSUPPORTED, MISSING, OFF, LIVE, HUMAN, OTHER }

/** What the Screen entry opens (`S/bot-screen-phone.tsx` screenMenuLabel). */
enum class ScreenKind(val menuTitle: String) {
    UNKNOWN("View Screen"), LIVE("Watch Screen"), SCREENSHOTS("Latest Screenshots");
}

/** What the viewer shows (upstream `ScreenSession.Phase`, view only). */
sealed class ScreenPhase {
    data object Connecting : ScreenPhase()
    data class NoAnswer(val reason: String?) : ScreenPhase()
    data class Fallback(val reason: ScreenFallback) : ScreenPhase()
    data object Missing : ScreenPhase()
    data object Off : ScreenPhase()
    data object Attaching : ScreenPhase()
    data object Live : ScreenPhase()
    data class Ended(val title: String, val detail: String?) : ScreenPhase()
}

enum class ScreenFallback { UNSUPPORTED, UNAVAILABLE, BLOCKED }

object ScreenWire {
    const val DISPLAY_PATH = "/api/display/ws"
    const val STATUS_TIMEOUT_MS = 20_000L
    const val START_TIMEOUT_MS = 30_000L
    const val OBSERVE_TIMEOUT_MS = 15_000L
    const val LEASE_TIMEOUT_MS = 10_000L

    /** The gateway's display socket close codes. */
    object Close {
        const val CONTROL_TAKEN = 4000
        const val NOT_RUNNING = 4001
        const val TICKET = 4401
        const val NOT_ALLOWED = 4403
    }

    // ---- Params (exactly these keys) --------------------------------------------------------------------------

    fun profileParams(profile: String): JsonObject = buildJsonObject { put("profile", profile) }

    fun observeParams(profile: String, viewerId: String?): JsonObject = buildJsonObject {
        put("profile", profile)
        if (!viewerId.isNullOrEmpty()) put("viewer_id", viewerId)
    }

    /** `display.lease.acquire {profile, viewer_id}` (Take Control). */
    fun acquireParams(profile: String, viewerId: String): JsonObject = buildJsonObject { put("profile", profile); put("viewer_id", viewerId) }

    /**
     * `display.lease.release`: `{profile, viewer_id}` (Give Back), `{profile, viewer_id, force: true}` (a hold whose
     * stream is down), `{profile, force: true}` (End Their Control).
     */
    fun releaseParams(profile: String, viewerId: String?, force: Boolean): JsonObject = buildJsonObject {
        put("profile", profile)
        if (!viewerId.isNullOrEmpty()) put("viewer_id", viewerId)
        if (force) put("force", true)
    }

    /** A lease call's answer `{lease}`. */
    fun leaseAnswer(value: JsonElement?): ScreenLease? = ScreenLease.parse(value.asObj()?.get("lease"))

    /** A `display.status` / `display.lease` event about this screen (by `profile_key` once known): its lease, else null. */
    fun eventLease(type: String, payload: JsonObject, profileKey: String?): ScreenLease? {
        if (type != "display.status" && type != "display.lease") return null
        val key = payload.str("profile_key")
        if (profileKey == null || key != profileKey) return null
        return ScreenLease.parse(payload["lease"])
    }

    // ---- Rules ------------------------------------------------------------------------------------------------

    /** Older Hermes has no `display.*`: error -32601, or a message saying so. */
    fun isUnavailable(e: Throwable): Boolean {
        val rpc = e as? RpcException ?: return false
        if (rpc.code == -32601) return true
        val text = rpc.message.lowercase()
        return "method not found" in text || "unknown method" in text
    }

    /** First 12 hex characters of SHA-256 of the viewer id (`HA/tools/bot_desktop/lease.py` public_view). */
    fun viewerHash(id: String): String =
        MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }.take(12)

    fun holds(lease: ScreenLease?, viewerId: String?): Boolean =
        lease != null && viewerId != null && lease.holder == ScreenHolder.HUMAN && lease.viewerHash == viewerHash(viewerId)

    fun tone(unavailable: Boolean, status: ScreenStatus?, viewerId: String? = null): ScreenTone = when {
        unavailable -> ScreenTone.UNAVAILABLE
        status == null -> ScreenTone.UNKNOWN
        !status.supported -> ScreenTone.UNSUPPORTED
        !status.installed -> ScreenTone.MISSING
        !status.running -> ScreenTone.OFF
        status.lease?.holder == ScreenHolder.HUMAN -> if (holds(status.lease, viewerId)) ScreenTone.HUMAN else ScreenTone.OTHER
        else -> ScreenTone.LIVE
    }

    /** The kind a tone means, and what to remember for the gateway (null: remember nothing). */
    fun kind(tone: ScreenTone, remembered: ScreenKind?): Pair<ScreenKind, ScreenKind?> = when (tone) {
        ScreenTone.UNSUPPORTED, ScreenTone.UNAVAILABLE -> ScreenKind.SCREENSHOTS to ScreenKind.SCREENSHOTS
        ScreenTone.UNKNOWN -> (remembered ?: ScreenKind.UNKNOWN) to null
        else -> ScreenKind.LIVE to ScreenKind.LIVE
    }

    /** The viewer's phase for a status (upstream `ScreenSession.phase(for:)`, before the stream attaches). */
    fun phase(unavailable: Boolean, status: ScreenStatus?): ScreenPhase = when {
        unavailable -> ScreenPhase.Fallback(ScreenFallback.UNAVAILABLE)
        status == null -> ScreenPhase.NoAnswer(null)
        !status.supported -> ScreenPhase.Fallback(ScreenFallback.UNSUPPORTED)
        !status.installed -> ScreenPhase.Missing
        !status.running -> if (status.blocker == null) ScreenPhase.Off else ScreenPhase.Fallback(ScreenFallback.BLOCKED)
        else -> ScreenPhase.Attaching
    }

    /** "This Mac · 1920×1080": an X display number (":7") says nothing to a person and is left out. */
    fun screenLabel(status: ScreenStatus?): String {
        if (status == null) return ""
        var geometry = status.geometry ?: ""
        val sides = geometry.split("x")
        if (sides.size == 2 && sides.all { s -> s.isNotEmpty() && s.all { it in '0'..'9' } }) geometry = "${sides[0]}×${sides[1]}"
        var display = (status.display ?: "").trim()
        if (display.length > 1 && display.startsWith(":") && display.drop(1).all { it in '0'..'9' || it == '.' }) display = ""
        return listOf(display, geometry).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** `ws(s)://<gateway><prefix>/api/display/ws?display_ticket=<ticket>`; null (never dialled) for any other path. */
    fun socketUrl(base: String, path: String, ticket: String): String? {
        if (path != DISPLAY_PATH || ticket.isEmpty()) return null
        val uri = runCatching { java.net.URI(base.trim()) }.getOrNull() ?: return null
        val scheme = when (uri.scheme?.lowercase()) { "https" -> "wss"; "http" -> "ws"; else -> return null }
        val host = uri.host?.takeIf { it.isNotEmpty() } ?: return null
        val port = if (uri.port > 0) ":${uri.port}" else ""
        val prefix = (uri.rawPath ?: "").trimEnd('/')
        val query = java.net.URLEncoder.encode(ticket, "UTF-8").replace("+", "%20")
        val shownHost = if (':' in host && !host.startsWith("[")) "[$host]" else host
        return "$scheme://$shownHost$port$prefix$path?display_ticket=$query"
    }

    /** Words for a socket the gateway closed (upstream `ScreenSession` endings, view only). */
    fun ending(code: Int?, bot: String): Pair<String, String?> = when (code) {
        Close.NOT_RUNNING -> "Screen Stopped" to "$bot’s screen was turned off."
        Close.TICKET -> "Couldn’t Connect" to "The screen’s ticket expired. Reconnect to try again."
        Close.NOT_ALLOWED -> "Screen Not Allowed" to "Your gateway doesn’t let this account watch screens."
        Close.CONTROL_TAKEN -> "Someone Else Took Over" to "Another viewer is controlling $bot’s screen."
        else -> "Disconnected" to "The connection to the screen was lost."
    }

    private val oldHelper = Regex("dispatch[ \\u00A0]screen", RegexOption.IGNORE_CASE)
    private val oldPlugin = Regex("dispatch-screen", RegexOption.IGNORE_CASE)
    private val oldName = Regex("dispatch", RegexOption.IGNORE_CASE)

    /** Gateway-written text before it is shown: an older helper words its messages with the pre-rename name. */
    fun plain(text: String): String =
        text.replace(oldHelper, "Hermes HQ Screen").replace(oldPlugin, "hermes-hq-screen").replace(oldName, "HQ").trim()

    /** A failed call in words a person can read. */
    fun message(e: Throwable): String = when (e) {
        is RpcTransportException -> "The connection to the gateway was lost."
        is RpcException -> plain(e.message).ifEmpty { "The gateway refused the request." }
        is GatewayError -> e.friendly.ifBlank { "The gateway refused the request." }
        is kotlinx.coroutines.TimeoutCancellationException -> "The gateway took too long to answer."
        else -> plain(e.message ?: "").ifEmpty { "Something went wrong." }
    }

    /** `<text without its trailing period>.` (one period, not two). */
    fun sentence(text: String): String = text.trim().trimEnd('.') + "."
}

// ---- Latest screenshots (upstream ScreenshotFeed.swift, ToolScreenshots.swift) --------------------------------

data class ScreenShot(val id: String, val src: String, val caption: String, val at: Double?)

object ToolScreenshots {
    const val EXPIRED_NOTE = "This screenshot has expired: the gateway keeps only its 20 most recent screenshots."

    fun isScreenshotTool(name: String?): Boolean = name != null && (name.startsWith("computer_use") || name.startsWith("browser_"))

    /** `data:`, `blob:` and `http(s):` sources are never files on the gateway. */
    fun isRemote(source: String): Boolean {
        val lower = source.take(8).lowercase()
        return lower.startsWith("data:") || lower.startsWith("blob:") || lower.startsWith("http:") || lower.startsWith("https:")
    }

    fun isInline(source: String): Boolean = source.take(11).lowercase() == "data:image/"

    private val saved = Regex("""screenshot (?:saved to|path:)\s*(\S+\.(?:png|jpe?g|webp))""", RegexOption.IGNORE_CASE)

    /** The path a text summary names ("… screenshot saved to <path>"), "" when it names none. */
    fun savedScreenshot(text: String): String = saved.find(text)?.groupValues?.getOrNull(1) ?: ""

    /** The image of a multimodal tool result: an inline `data:image/…`, else the path it names. "" when none. */
    fun multimodalToolImage(result: JsonElement?): String = when (result) {
        null -> ""
        is JsonPrimitive -> result.asStr()?.let(::savedScreenshot) ?: ""
        is JsonArray -> result.firstNotNullOfOrNull { e -> e.asStr()?.let(::savedScreenshot)?.takeIf { it.isNotEmpty() } } ?: ""
        is JsonObject -> run {
            result.arr("content")?.forEach { part ->
                val o = part.asObj() ?: return@forEach
                val value = o.str("image_url") ?: o.obj("image_url")?.str("url")
                if (value != null && isInline(value)) return@run value
            }
            result.obj("meta")?.str("screenshot_path")?.let { return@run it }
            result.str("screenshot_path")?.let { return@run it }
            result.keys.sorted().forEach { k ->
                val text = (result[k] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@forEach
                val path = savedScreenshot(text)
                if (path.isNotEmpty()) return@run path
            }
            ""
        }
    }

    /** The screenshot a STORED tool result names: a string is read as JSON when it is one, else as the summary. */
    fun storedScreenshot(result: JsonElement?): String {
        val text = (result as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return multimodalToolImage(result)
        return storedScreenshot(text)
    }

    fun storedScreenshot(text: String): String {
        val first = text.trimStart().firstOrNull()
        if (first == '{' || first == '[') {
            val parsed = runCatching { HermesJson.parseToJsonElement(text) }.getOrNull()
            if (parsed is JsonObject || parsed is JsonArray) return multimodalToolImage(parsed)
        }
        return savedScreenshot(text)
    }
}

object ScreenshotRules {
    private val actions = mapOf(
        "capture" to "Looked at the screen", "screenshot" to "Looked at the screen",
        "click" to "Clicked", "left_click" to "Clicked", "double_click" to "Double-clicked", "right_click" to "Right-clicked",
        "middle_click" to "Clicked", "type" to "Typed", "key" to "Pressed keys", "hotkey" to "Pressed keys",
        "press_key" to "Pressed keys", "scroll" to "Scrolled", "drag" to "Dragged", "move" to "Moved the pointer",
        "mouse_move" to "Moved the pointer", "zoom" to "Zoomed in", "wait" to "Waited",
    )
    private val browser = mapOf(
        "browser_vision" to "Looked at the page", "browser_screenshot" to "Looked at the page",
        "browser_click" to "Clicked in the browser", "browser_type" to "Typed in the browser",
        "browser_scroll" to "Scrolled the page", "browser_snapshot" to "Read the page", "browser_back" to "Went back",
    )

    /** Tool arguments arrive as an object, or as the JSON text of one. */
    fun arguments(args: JsonElement?): JsonObject = when (args) {
        is JsonObject -> args
        is JsonPrimitive -> args.asStr()?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() }.asObj() ?: JsonObject(emptyMap())
        else -> JsonObject(emptyMap())
    }

    /** What the bot did, in plain words ("Clicked in Safari", "Opened example.com"). */
    fun shotCaption(tool: String, args: JsonElement?): String {
        val record = arguments(args)
        if (tool.startsWith("computer_use")) {
            val did = actions[(record.str("action") ?: "").lowercase()] ?: "Used the computer"
            val app = record.str("app")
            return if (!app.isNullOrEmpty()) "$did in $app" else did
        }
        if (tool == "browser_navigate") {
            val uri = record.str("url")?.let { runCatching { java.net.URI(it) }.getOrNull() }
            val host = uri?.host?.takeIf { !uri.scheme.isNullOrEmpty() && it.isNotEmpty() }
            return if (host != null) "Opened ${host.lowercase()}${if (uri.port > 0) ":${uri.port}" else ""}" else "Opened a page"
        }
        return browser[tool] ?: "Used the browser"
    }

    /** The arguments of each tool call in the rows, by call id (assistant rows' `tool_calls[].function.arguments`). */
    fun callArgs(rows: List<JsonElement>): Map<String, JsonElement> {
        val found = HashMap<String, JsonElement>()
        rows.forEach { row ->
            row.asObj()?.arr("tool_calls")?.forEach { call ->
                val c = call.asObj() ?: return@forEach
                val id = c.str("id")?.takeIf { it.isNotEmpty() } ?: return@forEach
                c.obj("function")?.get("arguments")?.let { found[id] = it }
            }
        }
        return found
    }

    /** The newest stored screenshot in a page of rows (chronological, so the newest is the last that qualifies). */
    fun latestShot(rows: List<JsonElement>): ScreenShot? {
        val args = callArgs(rows)
        for (index in rows.indices.reversed()) {
            val row = rows[index].asObj() ?: continue
            if (row.str("role") != "tool") continue
            val tool = row.str("tool_name")?.takeIf { it.isNotEmpty() } ?: row.str("name") ?: ""
            if (!ToolScreenshots.isScreenshotTool(tool)) continue
            val src = ToolScreenshots.storedScreenshot(row["content"])
            if (src.isEmpty()) continue
            val at = (row["timestamp"] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()
            val callId = row.str("tool_call_id")?.takeIf { it.isNotEmpty() }
            val id = callId ?: "$tool-${at?.let(::stamp) ?: index.toString()}"
            val own = row["args"]?.takeIf { it !is kotlinx.serialization.json.JsonNull }
            return ScreenShot(id, src, shotCaption(tool, own ?: callId?.let { args[it] }), at)
        }
        return null
    }

    private fun stamp(value: Double): String =
        if (value == Math.rint(value) && kotlin.math.abs(value) < 9e15) value.toLong().toString() else value.toString()

    /** "just now", "12 s ago", "3 min ago", "2 h ago", else a short date. "" without a time. */
    fun shotAge(at: Double?, now: Double, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
        if (at == null) return ""
        val seconds = Math.round((now - at).coerceIn(0.0, 4e9)).toInt()
        return when {
            seconds < 10 -> "just now"
            seconds < 60 -> "$seconds s ago"
            seconds < 3600 -> "${seconds / 60} min ago"
            seconds < 86_400 -> "${seconds / 3600} h ago"
            else -> java.time.format.DateTimeFormatter.ofPattern("MMM d").format(java.time.Instant.ofEpochSecond(at.toLong()).atZone(zone))
        }
    }

    /** Heading and sub-line of the latest screenshots view (§5.14). */
    fun heading(reason: ScreenFallback, name: String, blocker: String?): Pair<String, String> = when (reason) {
        ScreenFallback.UNSUPPORTED -> "Screen sharing isn’t set up on your gateway" to
            "Instead, $name’s latest screenshot shows here and updates while the bot works."
        ScreenFallback.BLOCKED -> {
            val lead = blocker?.takeIf { it.isNotEmpty() }?.let { it.removeSuffix(".") + ". " } ?: ""
            "Screen sharing needs attention" to "${lead}Meanwhile, $name’s latest screenshot shows here."
        }
        ScreenFallback.UNAVAILABLE -> "Screen needs a newer Hermes" to
            "Update Hermes on your gateway to watch live. Meanwhile, $name’s latest screenshot shows here."
    }

    /** The newest session ids of `GET /api/profiles/sessions`, newest activity first. */
    fun sessions(answer: JsonElement?): List<Pair<String, Double>> =
        (answer.asObj()?.arr("sessions") ?: JsonArray(emptyList())).mapNotNull { row ->
            val o = row.asObj() ?: return@mapNotNull null
            val id = o.str("id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            id to ((o["last_active"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0)
        }.sortedByDescending { it.second }

    fun rows(answer: JsonElement?): List<JsonElement> = answer.asObj()?.arr("messages") ?: emptyList()

    /** The line the picture frame holds when there is no picture. */
    fun emptyLine(state: ShotState, name: String): String = when (state) {
        ShotState.SEARCHING -> "Looking for screenshots…"
        ShotState.NONE -> "No screenshots yet. When $name uses its computer or browser, the newest one appears here."
        ShotState.UNREACHABLE -> "Can’t reach the gateway to look for screenshots. Trying again…"
        ShotState.LOADING -> "Loading the screenshot…"
        ShotState.UNLOADABLE -> "Can’t load the screenshot. Trying again…"
        ShotState.EXPIRED -> ToolScreenshots.EXPIRED_NOTE
        ShotState.SHOWN -> ""
    }
}

enum class ShotState { SEARCHING, NONE, UNREACHABLE, LOADING, EXPIRED, SHOWN, UNLOADABLE }

/** What a bot's Screen entry is called, remembered per gateway for this run (upstream `ScreenHolds.rememberedKind`). */
object ScreenKinds {
    private val remembered = java.util.concurrent.ConcurrentHashMap<String, ScreenKind>()

    fun kind(account: String?): ScreenKind = account?.let { remembered[it] } ?: ScreenKind.UNKNOWN

    /** Notes what a status said for [account]: a gateway that can't share a screen shows Latest Screenshots next time. */
    fun note(account: String?, tone: ScreenTone) {
        if (account == null) return
        ScreenWire.kind(tone, remembered[account]).second?.let { remembered[account] = it }
    }

    internal fun clear() = remembered.clear()
}
