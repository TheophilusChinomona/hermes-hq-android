package net.sitekings.hermeshq.browser

import android.content.SharedPreferences
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.double
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.obj
import net.sitekings.hermeshq.net.str
import java.security.SecureRandom
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Watch Browser's wire (gateway plugin hermes-hq-browser, protocol 3; upstream HermesKit/Browser/BrowserWire.swift).
 * Pure values and parsing: no UI, no sockets. Text JSON both ways; a frame is a JPEG data URL inside a `frame` message.
 * Nothing here logs: page text, typed text and addresses never reach the log.
 */
object BrowserWire {
    /**
     * The text as characters a reader sees: a code point with the marks, variation selectors, skin tones, tags and
     * joined emoji that belong to it. Done here rather than with BreakIterator so every Android version splits alike.
     */
    fun characters(text: String): List<String> {
        fun extends(cp: Int) = cp == 0x200D || cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF || cp in 0x1F3FB..0x1F3FF ||
            cp in 0xE0020..0xE007F || Character.getType(cp).let { it == Character.NON_SPACING_MARK.toInt() || it == Character.ENCLOSING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt() }
        val out = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            val start = i
            var joined = false
            i += Character.charCount(text.codePointAt(i))
            while (i < text.length) {
                val cp = text.codePointAt(i)
                if (extends(cp) || joined) { joined = cp == 0x200D; i += Character.charCount(cp) } else break
            }
            out += text.substring(start, i)
        }
        return out
    }

    const val PLUGIN = "/api/plugins/hermes-hq-browser"
    /** The same plugin under its name before Hermes HQ (dispatch-browser 3.3 and earlier). */
    const val LEGACY_PLUGIN = "/api/plugins/dispatch-browser"
    const val PROTOCOL = 3
    const val MAX_FRAME_IMAGE = 4 * 1024 * 1024
    const val MAX_MESSAGE = MAX_FRAME_IMAGE + 4096
    /** A frame is acknowledged at most this often once drawn (the plugin sends one per ack): 30 a second. */
    const val FRAME_INTERVAL_MS = 33L
    /** A bot's own Chrome counts as in use this long after its last browser tool. */
    const val ACTIVE_FOR_S = 90.0
    /** The server pings every 10 s; a watch socket silent this long is half-open. */
    const val WATCH_SILENCE_MS = 25_000L

    fun isBrowserId(id: String?): Boolean = id != null && id.length == 24 && id.all { it in '0'..'9' || it in 'a'..'f' }

    fun watchPath(id: String, base: String = PLUGIN): String? = if (isBrowserId(id)) "$base/sessions/$id/watch" else null

    /** One id per phone, so a phone that left (or relaunched) finds a browser it still holds. */
    fun viewerId(prefs: SharedPreferences, random: SecureRandom = SecureRandom()): String {
        val key = "hq.browser.viewer"
        prefs.getString(key, null)?.takeIf { it.length == 32 && it.all { c -> c.isDigit() || c in 'a'..'f' || c in 'A'..'F' } }?.let { return it }
        val made = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
        prefs.edit().putString(key, made).apply()
        return made
    }

    /** 1, 2, 4, 8, 10, 10… seconds. */
    fun reconnectDelayMs(attempt: Int): Long = (minOf(10.0, 2.0.pow(maxOf(0, attempt - 1).toDouble())) * 1000).toLong()

    /** The stage in points times its zoom, and its pixel density, bounded (the `view` message). */
    fun viewSize(width: Double, height: Double, scale: Double): Triple<Int, Int, Double> {
        val ratio = if (scale.isFinite()) scale.coerceIn(1.0, 3.0) else 1.0
        fun size(v: Double) = if (v.isFinite()) v.roundToInt().coerceIn(64, 2048) else 64
        return Triple(size(width), size(height), ratio)
    }

    /** Clipboard text as `text` messages (at most 2000 code points each, at most 50), never splitting a character. */
    fun pasteChunks(text: String, size: Int = 2000): List<String> {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val chunks = ArrayList<String>()
        val current = StringBuilder()
        var points = 0
        for (g in characters(normalized)) {
            val n = g.codePointCount(0, g.length)
            if (points + n > size && current.isNotEmpty()) {
                chunks += current.toString()
                if (chunks.size == 50) return chunks
                current.setLength(0); points = 0
            }
            current.append(g); points += n
        }
        if (current.isNotEmpty() && chunks.size < 50) chunks += current.toString()
        return chunks
    }
}

enum class BrowserControl(val wire: String) {
    BOT("bot"), WAITING("waiting"), PERSON("person");
    companion object { fun of(s: String?) = entries.firstOrNull { it.wire == s } }
}

/** One bot browser as the gateway lists it (the `/activity` socket). */
data class BrowserRow(
    val id: String, val profile: String, val sessionId: String = "", val sessionIds: List<String> = emptyList(), val url: String? = null,
    val busy: Int = 0, val control: BrowserControl = BrowserControl.BOT, val ask: String? = null, val agentAt: Double = 0.0, val active: Boolean = false,
) {
    /** A bot using it, asking for the person, or the person holding it. */
    val inUse: Boolean get() = active || ask != null || control != BrowserControl.BOT

    companion object {
        fun parse(value: JsonElement?, nowS: Double = System.currentTimeMillis() / 1000.0): BrowserRow? {
            val o = value.asObj() ?: return null
            val id = o.str("id")?.takeIf(BrowserWire::isBrowserId) ?: return null
            val profile = o.str("profile")?.takeIf { it.isNotEmpty() } ?: return null
            val ids = (o.arr("session_ids") ?: emptyList()).mapNotNull { it.asStr()?.takeIf { s -> s.isNotEmpty() && s.length <= 512 } }.takeLast(16)
            val busy = o.double("busy")?.let { if (it > 0) it.toInt() else 0 } ?: 0
            val agentAt = o.double("agent_at")?.takeIf { it.isFinite() } ?: 0.0
            val ask = o.str("ask")?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
            return BrowserRow(
                id, profile.take(128), (o.str("session_id") ?: "").take(512), ids, o.str("url")?.take(4096), busy,
                BrowserControl.of(o.str("control")) ?: BrowserControl.BOT, ask, agentAt,
                o.bool("active") ?: (busy > 0 || (agentAt > 0 && nowS - agentAt < BrowserWire.ACTIVE_FOR_S)),
            )
        }

        /** `dispatch-browser.list.v3` (the plugin kept its wire names under the new name); null for anything else. */
        fun parseList(value: JsonElement?): List<BrowserRow>? {
            val o = value.asObj() ?: return null
            if (o.str("schema") != "dispatch-browser.list.v3") return null
            return (o.arr("browsers") ?: return null).take(64).mapNotNull { parse(it) }
        }

        /** The browser Watch Browser opens for a bot: its newest-used browser. */
        fun forBot(rows: List<BrowserRow>, profile: String): BrowserRow? = rows.sortedByDescending { it.agentAt }.firstOrNull { it.profile == profile }
    }
}

data class BrowserTab(val id: String, val title: String, val url: String)
data class BrowserControlState(val state: BrowserControl, val mine: Boolean, val epoch: Int?)
/**
 * Something the watched page has open that Chrome draws outside the page, so no frame shows it (plugin 3.7.0+): the
 * page's own alert boxes (the page is stopped until one is answered), or a "Sign in with…" account chooser.
 */
data class BrowserPageDialog(
    val id: Int, val kind: Kind, val site: String?, val message: String, val defaultText: String?, val title: String?, val accounts: List<Account>,
) {
    enum class Kind(val wire: String) {
        ALERT("alert"), CONFIRM("confirm"), PROMPT("prompt"), LEAVE("leave"), ACCOUNTS("accounts"), SIGNIN("signin"), SIGNIN_ERROR("signin_error");
        companion object { fun of(s: String?) = entries.firstOrNull { it.wire == s } }
    }

    data class Account(val name: String, val email: String)

    /** One button of the phone's alert: its words, whether it is the cancel, and the answer it sends. */
    data class Choice(val title: String, val cancel: Boolean = false, val destructive: Boolean = false, val accept: Boolean, val account: Int? = null, val withText: Boolean = false)

    /** The alert's title (upstream `dialogAlert`). */
    val heading: String get() = when (kind) {
        Kind.ALERT, Kind.CONFIRM, Kind.PROMPT -> "${site ?: "This page"} says"
        Kind.LEAVE -> "Leave This Page?"
        Kind.ACCOUNTS, Kind.SIGNIN -> title ?: "Sign In"
        Kind.SIGNIN_ERROR -> title ?: "Couldn’t Sign In"
    }

    /** The alert's message (a leave box says what Chrome says). */
    val body: String? get() = if (kind == Kind.LEAVE) "Changes you made may not be saved." else message.ifEmpty { null }

    /** The buttons, in iOS's order. */
    val choices: List<Choice> get() = when (kind) {
        Kind.ALERT -> listOf(Choice("OK", accept = true))
        Kind.CONFIRM -> listOf(Choice("Cancel", cancel = true, accept = false), Choice("OK", accept = true))
        Kind.PROMPT -> listOf(Choice("Cancel", cancel = true, accept = false), Choice("OK", accept = true, withText = true))
        Kind.LEAVE -> listOf(Choice("Stay", cancel = true, accept = false), Choice("Leave", destructive = true, accept = true))
        Kind.ACCOUNTS -> accounts.mapIndexed { i, a ->
            val who = a.email.ifEmpty { a.name }
            Choice(if (accounts.size == 1) "Continue as ${a.name.ifEmpty { who }}" else who, accept = true, account = i)
        } + Choice("Cancel", cancel = true, accept = false)
        Kind.SIGNIN -> listOf(Choice("Cancel", cancel = true, accept = false), Choice("Continue", accept = true))
        Kind.SIGNIN_ERROR -> listOf(Choice("OK", accept = true))
    }

    /** What someone watching (not holding the browser) is told. */
    val watchingNotice: String get() =
        "${site ?: "The page"} ${if (kind == Kind.ACCOUNTS || kind == Kind.SIGNIN) "is asking which account to sign in with" else "is showing a message"}. Take control to answer it."

    /** The answer a choice sends. */
    fun answer(choice: Choice, text: String? = null): BrowserInput.Answer =
        BrowserInput.Answer(id, choice.accept, if (choice.withText) text ?: "" else null, choice.account)

    companion object {
        fun parse(d: JsonObject?): BrowserPageDialog? {
            d ?: return null
            val id = d.double("id")?.takeIf { it.isFinite() && kotlin.math.abs(it) < 9e15 && it == kotlin.math.floor(it) }?.toInt() ?: return null
            val kind = Kind.of(d.str("kind")) ?: return null
            fun text(key: String, limit: Int) = d.str(key)?.trim()?.take(limit)?.takeIf { it.isNotEmpty() }
            val accounts = (d.arr("accounts") ?: emptyList()).take(20).mapNotNull { v ->
                val a = v.asObj() ?: return@mapNotNull null
                val name = (a.str("name") ?: "").take(200); val email = (a.str("email") ?: "").take(200)
                if (name.isEmpty() && email.isEmpty()) null else Account(name, email)
            }
            if (kind == Kind.ACCOUNTS && accounts.isEmpty()) return null
            return BrowserPageDialog(id, kind, text("site", 253), text("message", 2000) ?: "",
                if (kind == Kind.PROMPT) d.str("default")?.take(2000) else null, text("title", 300), accounts)
        }
    }
}

data class BrowserViewState(
    val tabs: List<BrowserTab>, val tab: String?, val follow: Boolean, val control: BrowserControlState, val ask: String?,
    val dialog: BrowserPageDialog? = null,
) {
    val currentTab: BrowserTab? get() = tabs.firstOrNull { it.id == tab }
}

/** A frame as the socket carried it: the page's CSS size and the JPEG bytes (not yet decoded). */
class BrowserFrame(val seq: Int, val tab: String?, val epoch: Int?, val width: Double, val height: Double, val jpeg: ByteArray)

sealed class BrowserServerMessage {
    data class State(val state: BrowserViewState) : BrowserServerMessage()
    class Frame(val frame: BrowserFrame) : BrowserServerMessage()
    data class Ended(val reason: String) : BrowserServerMessage()
    data class Error(val text: String) : BrowserServerMessage()
    data object Ping : BrowserServerMessage()
    data class Copied(val text: String) : BrowserServerMessage()

    companion object {
        private const val JPEG_HEAD = "data:image/jpeg;base64,/9j/"

        /** One text message; null for anything malformed. */
        fun parse(text: String): BrowserServerMessage? {
            if (text.length > BrowserWire.MAX_MESSAGE) return null
            val o = runCatching { HermesJson.parseToJsonElement(text) }.getOrNull().asObj() ?: return null
            fun words(key: String, max: Int) = o.str(key)?.take(max)
            return when (o.str("type")) {
                "ping" -> Ping
                "ended" -> Ended(words("reason", 32)?.takeIf { it.isNotEmpty() } ?: "closed")
                "error" -> Error(words("message", 300)?.takeIf { it.isNotEmpty() } ?: "The browser didn’t take that.")
                "copied" -> Copied(words("text", 65536) ?: "")
                "state" -> state(o)?.let(::State)
                "frame" -> frame(o)?.let(::Frame)
                else -> null
            }
        }

        fun state(o: JsonObject): BrowserViewState? {
            val tabs = o.arr("tabs") ?: return null
            val control = o.obj("control") ?: return null
            val state = BrowserControl.of(control.str("state")) ?: return null
            val parsed = tabs.take(64).mapNotNull { t ->
                val to = t.asObj() ?: return@mapNotNull null
                val id = to.str("id")?.takeIf { it.isNotEmpty() && it.length <= 256 } ?: return@mapNotNull null
                BrowserTab(id, (to.str("title") ?: "").take(300), (to.str("url") ?: "").take(4096))
            }
            val epoch = control.double("epoch")?.takeIf { it.isFinite() && kotlin.math.abs(it) < 9e15 }?.toInt()
            return BrowserViewState(parsed, o.str("tab"), o.bool("follow") != false, BrowserControlState(state, control.bool("mine") == true, epoch),
                o.str("ask")?.trim()?.takeIf { it.isNotEmpty() }?.take(200), BrowserPageDialog.parse(o.obj("dialog")))
        }

        fun frame(o: JsonObject): BrowserFrame? {
            val seq = o.double("seq")?.takeIf { it.isFinite() && it >= 1 && it < 9e15 }?.toInt() ?: return null
            val width = o.double("width")?.takeIf { it > 0 && it <= 8192 } ?: return null
            val height = o.double("height")?.takeIf { it > 0 && it <= 8192 } ?: return null
            val image = o.str("image")?.takeIf { it.length <= BrowserWire.MAX_FRAME_IMAGE && it.startsWith(JPEG_HEAD) } ?: return null
            val jpeg = runCatching { java.util.Base64.getDecoder().decode(image.substring("data:image/jpeg;base64,".length)) }.getOrNull() ?: return null
            if (jpeg.size <= 4) return null
            return BrowserFrame(seq, o.str("tab"), o.double("epoch")?.toInt(), width, height, jpeg)
        }
    }
}

/** Input while the phone holds the browser. Points are fractions of the page. */
sealed class BrowserInput {
    data class Move(val x: Double, val y: Double) : BrowserInput()
    data class Tap(val x: Double, val y: Double) : BrowserInput()
    data class Down(val x: Double, val y: Double) : BrowserInput()
    data class Up(val x: Double, val y: Double) : BrowserInput()
    data class Scroll(val x: Double, val y: Double, val dx: Int, val dy: Int) : BrowserInput()
    data class Text(val text: String) : BrowserInput()
    data class Key(val key: String) : BrowserInput()
    data class Go(val url: String) : BrowserInput()
    /** back, forward, reload */
    data class Nav(val action: String) : BrowserInput()
    data object Copy : BrowserInput()
    data object SelectAll : BrowserInput()
    /** The person's answer to the page's open [BrowserPageDialog]: OK/Cancel, a prompt's text, the account picked. */
    data class Answer(val id: Int, val accept: Boolean, val text: String? = null, val account: Int? = null) : BrowserInput()

    fun json(epoch: Int?): JsonObject = buildJsonObject {
        fun point(type: String, x: Double, y: Double) { put("type", type); put("x", round4(x)); put("y", round4(y)) }
        when (val i = this@BrowserInput) {
            is Move -> point("move", i.x, i.y)
            is Tap -> point("tap", i.x, i.y)
            is Down -> point("down", i.x, i.y)
            is Up -> point("up", i.x, i.y)
            is Scroll -> { point("scroll", i.x, i.y); put("dx", i.dx); put("dy", i.dy) }
            is Text -> { put("type", "text"); put("text", i.text) }
            is Key -> { put("type", "key"); put("key", i.key) }
            is Go -> { put("type", "go"); put("url", i.url) }
            is Nav -> { put("type", "nav"); put("action", i.action) }
            Copy -> put("type", "copy")
            SelectAll -> put("type", "select_all")
            is Answer -> {
                put("type", "answer"); put("id", i.id); put("accept", i.accept)
                i.text?.let { put("text", it) }
                i.account?.let { put("account", it) }
            }
        }
        if (epoch != null) put("epoch", epoch)
    }

    private fun round4(v: Double) = (v.coerceIn(0.0, 1.0) * 10_000).roundToInt() / 10_000.0
}

/** What the phone sends on the watch socket. */
object BrowserClientMessage {
    private fun of(type: String, more: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) = buildJsonObject { put("type", type); more() }.toString()
    fun hello(viewer: String) = of("hello") { put("viewer", viewer) }
    fun view(width: Int, height: Int, scale: Double) = of("view") { put("width", width); put("height", height); put("scale", scale) }
    fun ack(seq: Int) = of("ack") { put("seq", seq) }
    val pong = of("pong")
    val take = of("take")
    val give = of("give")
    val follow = of("follow")
    fun tab(id: String) = of("tab") { put("id", id) }
    fun input(input: BrowserInput, epoch: Int?) = input.json(epoch).toString()
}

/** What the gateway's plugin can do: watch and take over (protocol 3), an older plugin, none, or switched itself off. */
enum class BrowserSetup { READY, MISSING, UPDATE, DRIFT }

object BrowserHealth {
    fun setup(health: JsonElement?): BrowserSetup {
        val o = health.asObj() ?: return BrowserSetup.MISSING
        val protocol = (o["protocol"] as? JsonPrimitive)?.content?.toDoubleOrNull()
        val current = protocol == BrowserWire.PROTOCOL.toDouble()
        if (o.bool("installed") == true) return if (current && o.obj("features")?.bool("control") == true) BrowserSetup.READY else BrowserSetup.UPDATE
        if (current && !hasMissing(o["missing"]) && !(o.arr("drift").isNullOrEmpty())) return BrowserSetup.DRIFT
        return if (protocol != null) BrowserSetup.UPDATE else BrowserSetup.MISSING
    }

    /** Plugin 3.7+: the page's popups and boxes reach the phone (`dialog` in the state, `answer` from the phone). */
    fun relaysPopups(health: JsonElement?): Boolean = health.asObj()?.obj("features")?.bool("dialogs") == true

    /** Where the add-on version last offered an update for popups is kept (offered once per version). */
    const val POPUPS_OFFER_KEY = "browser.popupsUpdateOffered"

    /** The version to offer an update for: a working add-on that can't send popups, not offered already. Else null. */
    fun popupsUpdate(health: JsonElement?, offered: String?): String? {
        if (setup(health) != BrowserSetup.READY || relaysPopups(health)) return null
        val version = (health.asObj()?.str("version") ?: "older").take(40)
        return if (version == offered) null else version
    }

    private val errorName = Regex("""\s*\((?:[A-Za-z_][\w.]*)?(?:Error|Exception|Warning)\b[^()]*\)""")

    /** The add-on's own words for what Hermes changed: trimmed, joined and capped (null when it gave none as text). */
    fun driftWords(health: JsonElement?, limit: Int = 240): String? {
        val items = (health.asObj()?.arr("drift") ?: emptyList()).mapNotNull { it.asStr()?.replace(errorName, "")?.trim()?.takeIf { w -> w.isNotEmpty() } }
        var joined = items.joinToString("; ").trimEnd('.')
        if (joined.length > limit) joined = joined.take(limit - 1).trim() + "\u2026"
        return joined.ifEmpty { null }
    }

    private fun hasMissing(v: JsonElement?): Boolean = when (v) {
        null, kotlinx.serialization.json.JsonNull -> false
        is JsonPrimitive -> v.content.isNotBlank()
        is kotlinx.serialization.json.JsonArray -> v.isNotEmpty()
        else -> true
    }
}

/** The bot's own Chrome (`/bots`, `dispatch-browser.bots.v1`): its status and the plugin's error words. */
data class OwnBrowser(val status: String, val error: String?) {
    companion object {
        fun parse(value: JsonElement?, profile: String): OwnBrowser? {
            val o = value.asObj() ?: return null
            if (o.str("schema") != "dispatch-browser.bots.v1") return null
            val bot = (o.arr("bots") ?: return null).mapNotNull { it.asObj() }.firstOrNull { it.str("profile") == profile }
            return OwnBrowser((bot?.str("status") ?: "unknown").take(40), bot?.str("error")?.takeIf { it.isNotEmpty() }?.take(300))
        }
    }
}

/** What the viewer says while a bot has no browser to show (upstream `BrowserEmptyCopy`). */
data class BrowserEmptyCopy(val title: String, val body: String, val waiting: Boolean = false, val action: Action? = null) {
    /** The next step the viewer offers as a button. */
    enum class Action { INSTALL, UPDATE }

    companion object {
        private val host = MoreWire.hostPhrase

        /** [status]: the own-Chrome status, "loading" before it is known, "older" from a plugin without `/bots`. */
        fun noBrowser(status: String, error: String?, name: String): BrowserEmptyCopy = when (status) {
            "ready", "starting", "external", "unknown", "loading" -> BrowserEmptyCopy("Opening $name’s Browser", "It shows here in a moment.", waiting = true)
            "not_responding" -> BrowserEmptyCopy("$name’s Browser Isn’t Responding", "It restarts on its own within a minute.", waiting = true)
            "no_chrome" -> BrowserEmptyCopy("Chrome Isn’t Installed", "$name needs Google Chrome on $host for a browser you can watch. On that computer, download it from google.com/chrome; once it’s installed, $name’s browser starts by itself.")
            "port_taken", "no_port" -> {
                val lead = "Another app on $host is using what $name’s browser needs. Once it’s free, the browser starts by itself."
                BrowserEmptyCopy("$name’s Browser Can’t Start", error?.let { "$lead\n\n$it" } ?: lead)
            }
            "config_error" -> BrowserEmptyCopy("$name’s Browser Can’t Start", "$name’s settings file on $host has a mistake in it. Once it’s fixed, the browser starts by itself.")
            "camofox" -> BrowserEmptyCopy("Browser Can’t Be Shown", "$name uses Camofox, a browser HQ can’t show.")
            "remote", "fixed" -> BrowserEmptyCopy("Browser Can’t Be Shown", "$name is connected to a browser HQ can’t reach.")
            "real_profile" -> BrowserEmptyCopy("No Browser Open", "$name browses with a copy of your browser profile that Hermes opens for each task. When it opens a page, you’ll see it here.")
            "released" -> BrowserEmptyCopy("No Browser of Its Own", "$name’s browser was set up by hand, so HQ leaves it alone. When it opens a page HQ can show, you’ll see it here.")
            "off" -> BrowserEmptyCopy("Browser Watching Is Off", "The browser add-on is turned off in $name’s plugins. Turn it on there to watch $name’s browser here.")
            "older" -> BrowserEmptyCopy("No Browser Open", "When $name opens a web page, you’ll see it here live. Update the browser add-on and every bot keeps a browser of its own, ready to watch any time.")
            else -> BrowserEmptyCopy("No Browser Open", "When $name opens a web page, you’ll see it here live.")
        }
    }
}

/** What a page address shows: the site's host ("example.com"), and whether it is https. */
data class BrowserAddress(val host: String, val secure: Boolean) {
    companion object {
        fun of(url: String?): BrowserAddress {
            if (url.isNullOrEmpty()) return BrowserAddress("", false)
            val uri = runCatching { java.net.URI(url) }.getOrNull()
            val scheme = uri?.scheme?.lowercase() ?: return BrowserAddress(url.take(80), false)
            return when (scheme) {
                "data", "blob" -> BrowserAddress("Local page", false)
                "about" -> BrowserAddress(if (url == "about:blank") "New Tab" else url.take(80), false)
                else -> {
                    var h = uri.host ?: ""
                    if (h.startsWith("www.")) h = h.drop(4)
                    if (uri.port > 0) h += ":${uri.port}"
                    BrowserAddress(h.ifEmpty { url.take(80) }, scheme == "https")
                }
            }
        }

        fun isBlank(url: String) = url.isEmpty() || url == "about:blank" || url.startsWith("chrome://newtab")

        private val web = Regex("^https?://", RegexOption.IGNORE_CASE)
        private val bareHost = Regex("""^[a-z0-9-]+(\.[a-z0-9-]+)+(:\d+)?(/\S*)?$""", RegexOption.IGNORE_CASE)

        /** What a typed address means: a URL as is, a bare host as https, anything else a web search. */
        fun url(input: String): String? {
            val value = input.trim()
            if (value.isEmpty()) return null
            if (web.containsMatchIn(value)) return value.take(2048)
            if (bareHost.matches(value)) return "https://$value".take(2048)
            val query = buildString {
                value.toByteArray(Charsets.UTF_8).forEach { b ->
                    val c = b.toInt() and 0xFF
                    if (c in 0x30..0x39 || c in 0x41..0x5A || c in 0x61..0x7A) append(c.toChar()) else append("%%%02X".format(c))
                }
            }
            return "https://duckduckgo.com/?q=$query".take(2048)
        }
    }
}

/**
 * The browser add-on (hermes-hq-browser) this build wants (upstream `BrowserAddOn`): 3.8.0 was the first that works on
 * Hermes 0.22.6+ (3.7.0 switches itself off there: `drift`); 3.13.1 is the newest the iPhone app asks for.
 */
object BrowserAddOn {
    const val WANTED_VERSION = "3.13.1"
    const val NAME = "hermes-hq-browser"
    const val OLD_NAME = "dispatch-browser"
    const val SOURCE = "mrcharlesiv/hermes-hq-plugins/hermes-hq-browser"

    /** Why an installed browser add-on needs the update. */
    enum class Need { OUTDATED, OFF }

    /** What `/health` says about updating it. Null when an update can't help (current, not protocol 3, or current and off). */
    fun need(health: JsonElement?): Need? {
        val o = health.asObj() ?: return null
        if ((o["protocol"] as? JsonPrimitive)?.content?.toDoubleOrNull() != BrowserWire.PROTOCOL.toDouble()) return null
        if (net.sitekings.hermeshq.settings.PluginWords.versionAtLeast(version(health), WANTED_VERSION)) return null
        return if (BrowserHealth.setup(health) == BrowserSetup.DRIFT) Need.OFF else Need.OUTDATED
    }

    /** The version `/health` gives ("" when none: older than any version asked for). */
    fun version(health: JsonElement?): String = (health.asObj()?.str("version") ?: "").trim().take(40)

    /** The update is on: [target] or newer, installed, no drift. */
    fun isOn(health: JsonElement?, target: String = WANTED_VERSION): Boolean {
        val o = health.asObj() ?: return false
        return net.sitekings.hermeshq.settings.PluginWords.versionAtLeast(version(health), target) && o.bool("installed") == true && o.arr("drift").isNullOrEmpty()
    }

    /** The request a person can give the main bot when Hermes's plugin manager won't take the add-on (upstream `BrowserSetupPrompt`). */
    fun request(update: Boolean): String = if (update) UPDATE_REQUEST else INSTALL_REQUEST

    private val INSTALL_REQUEST = """
Please install Hermes HQ's browser plugin on this Hermes, so I can watch a bot's browser from my phone and take it over when it needs me. Do it yourself with your terminal tools; ask me only for what you can't do.

1. This plugin used to be called dispatch-browser. If hermes plugins list shows dispatch-browser for the main profile, remove it first so two copies never both run: note which platform_toolsets lists in the main config.yaml include browser, run hermes plugins remove dispatch-browser, and if that took browser out of any of those lists, put it back. Leave its copies in other profiles alone: the new plugin switches them off itself and keeps each bot's browser.

2. Install it once, for the main profile: run hermes plugins install $SOURCE --enable. Once the server restarts, the plugin adds itself to every other bot profile (and to bots made later) and gives each bot a Chrome of its own, so don't install it per profile. If it says hermes-hq-browser is already installed, run the same command again with --force added, to replace the older copy. If Hermes's security scan blocks the install, stop and show me what it found. Don't work around the scan.

3. An older test version of this plugin replaced the bots' browser tools with a Chrome extension. If any config.yaml on this computer (the main one and each profile's) has plugins.entries.dispatch-browser.granted_capabilities, remove that entry, and if its browser.backend is 'off', ask me what it was before changing it. Leave everything else in those files alone.

4. Check it: hermes plugins list --enabled must list hermes-hq-browser, version 3.4 or newer, and not dispatch-browser. Each bot's browser is a headless Google Chrome (or Chromium): if neither is installed on this computer, tell me.

5. Hermes loads a plugin's web routes only when its web server starts, and its hooks when a gateway starts, so restart the server Hermes HQ connects to (hermes dashboard or hermes serve) and the messaging gateway if one runs. Find how each runs first (whether a launchd, systemd or other service manages it), then restart it the same way, keeping its arguments and profile. Restarting ends this chat's connection for a moment, so tell me before you do it, and schedule the restart in the background to start about 15 seconds after your reply, so it survives this chat (for example nohup sh -c 'sleep 15; <restart command>' >/dev/null 2>&1 &). It must run exactly once: never schedule it with launchctl submit, a LaunchAgent, cron, a systemd timer or anything else that starts it again, because a restart that repeats keeps Hermes down and locks me out. Don't restart anything else.

When you're done, tell me in a sentence or two what you did.
""".trim()

    private val UPDATE_REQUEST = """
Please update Hermes HQ's browser plugin (hermes-hq-browser) on this Hermes to version $WANTED_VERSION or newer, so popups, sign-in windows and boxes a page shows reach my phone when I take over a bot's browser. Do it yourself with your terminal tools; ask me only for what you can't do.

1. Update it for the main profile only: run hermes plugins update hermes-hq-browser. If that can't update it, run hermes plugins install $SOURCE --enable --force instead. Once the server restarts, the plugin copies itself to every other bot profile, so don't update it per profile. If Hermes's security scan blocks it, stop and show me what it found. Don't work around the scan.

2. Check it: hermes plugins list --enabled must list hermes-hq-browser, version $WANTED_VERSION or newer.

3. Hermes loads a plugin's web routes only when its web server starts, so restart the server Hermes HQ connects to (hermes dashboard or hermes serve). Find how it runs first (whether a launchd, systemd or other service manages it), then restart it the same way, keeping its arguments and profile. Restarting ends this chat's connection for a moment, so tell me before you do it, and schedule the restart in the background to start about 15 seconds after your reply, so it survives this chat (for example nohup sh -c 'sleep 15; <restart command>' >/dev/null 2>&1 &). It must run exactly once: never schedule it with launchctl submit, a LaunchAgent, cron, a systemd timer or anything else that starts it again, because a restart that repeats keeps Hermes down and locks me out. Don't restart anything else.

When you're done, tell me in a sentence or two what you did.
""".trim()

    /** The Off screen when the add-on switched itself off (upstream `BrowserEmptyCopy.addOnOff`); [BrowserEmptyCopy.action] says whether the update fixes it. */
    fun offCopy(health: JsonElement?): BrowserEmptyCopy {
        val lead = "This version of Hermes changed something the browser add\u2011on needs"
        val what = BrowserHealth.driftWords(health)?.let { "$lead: $it." } ?: "$lead."
        return if (need(health) != Need.OFF) BrowserEmptyCopy("Browser Add\u2011on Is Off", "$what Reinstalling won’t help \u2014 an add\u2011on update for this Hermes is on the way.")
        else BrowserEmptyCopy("Browser Add\u2011on Is Off", "$what Add\u2011on $WANTED_VERSION fixes this. Update it to watch your bots’ browsers again.", action = BrowserEmptyCopy.Action.UPDATE)
    }

    const val UPDATE_BUTTON = "Update the Add\u2011on"
}
