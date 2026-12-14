package net.sitekings.hermeshq.diagnostics

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.regex.Pattern

/**
 * The app's own log (upstream HermesKit/Diagnostics/DiagnosticLog.swift `AppLog`): short lines by category ("launch",
 * "net", "settings", "error"…) written to this phone's log file (cache/Logs/app.log, rolled past 4 MB) and handed to
 * [LogUploader]. Every line is made safe as it is written ([scrub]-ed callers' words, then [logged]): URL hosts and
 * id-like words become short tags. Callers never pass message text, prompts or names: only what happened, timings and
 * counts. [trace] lines are written only while Settings › About › Detailed Logging is on (the default, as upstream).
 */
object AppLog {
    const val DETAILED_KEY = "hqn.log.detailed"
    private const val MAX_BYTES = 4L shl 20

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "hq-log").apply { isDaemon = true } }
    @Volatile private var prefs: SharedPreferences? = null
    @Volatile private var dir: File? = null
    @Volatile var detailed: Boolean = true
        private set

    /** Once, from the Application: where the log lives and the Detailed Logging switch. */
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.getSharedPreferences(LogUploader.PREFS, Context.MODE_PRIVATE)
        prefs = p
        detailed = p.getBoolean(DETAILED_KEY, true)
        dir = File(context.cacheDir, "Logs").apply { mkdirs() }
    }

    val directory: File? get() = dir

    fun setDetailed(on: Boolean) {
        prefs?.edit()?.putBoolean(DETAILED_KEY, on)?.apply()
        detailed = on
        note("settings", "detailed logging ${if (on) "on" else "off"}")
    }

    fun note(category: String, message: String) = write(category, message, code = false)

    /** A detailed line: written only while Detailed Logging is on, and the message is not even built otherwise. */
    fun trace(category: String, message: () -> String) { if (detailed) write(category, message(), code = false) }

    fun error(where: String, error: Throwable) = write("error", "$where: ${scrub(error.toString())}", code = false)

    /** A line that names code (a stack frame): only hosts are tagged, so class and method names stay readable. */
    fun traceCode(category: String, message: () -> String) { if (detailed) write(category, message(), code = true) }

    private val stamp = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS ZZZZZ", Locale.US)
    }

    private fun write(category: String, raw: String, code: Boolean) {
        val now = System.currentTimeMillis()
        val thread = if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) "main" else "bg"
        io.execute {
            // Logging must never take the app down: a line that can't be made safe is dropped, never written as-is.
            try {
                val message = logged(raw, code)
                dir?.let { d ->
                    runCatching {
                        val file = File(d, "app.log")
                        if (file.length() > MAX_BYTES) file.renameTo(File(d, "app.1.log"))
                        file.appendText("${stamp.get()!!.format(Date(now))} [$category] ($thread) $message\n")
                    }
                }
                LogUploader.shared.noteLine(category, message, now)
            } catch (e: Throwable) {
                android.util.Log.w("HQ", "log line dropped: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Waits for lines already written (tests, the crash handler). */
    fun flush() { runCatching { io.submit {}.get() } }

    // ---- Making words safe --------------------------------------------------------------------------------------

    /** A line as the log keeps it: the redactor, hosts tagged, the stricter rules, then (unless it names code) ids tagged. */
    fun logged(message: String, code: Boolean): String {
        val safe = strict(tagHosts(DiagnosticRedactor.redact(message)))
        return if (code) safe else tagIds(safe)
    }

    /** Gateway or error words made safe for the log (upstream `AppLog.scrub`, plus [strict]). */
    fun scrub(text: String): String = logged(text, code = false)

    private val email = Pattern.compile("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val ipv4 = Pattern.compile("""(?<![\d.])(?:25[0-5]|2[0-4]\d|1?\d?\d)(?:\.(?:25[0-5]|2[0-4]\d|1?\d?\d)){3}(?![\d.])""")
    private val ipv6 = Pattern.compile("""(?<![\w:])(?:(?:[0-9A-Fa-f]{1,4}:){7}[0-9A-Fa-f]{1,4}|(?:[0-9A-Fa-f]{1,4}:){1,6}:(?:[0-9A-Fa-f]{1,4}:){0,5}[0-9A-Fa-f]{1,4})(?![\w:])""")
    private val phone = Pattern.compile("""(?<![\w#])\+?\d(?:[ .-]?\d){8,}(?![\w:])""")

    /**
     * Stricter than upstream: email addresses, IP addresses and phone-length digit runs go too, wherever they stand
     * (upstream keeps a bare "100.101.102.103:9119"; a phone's log has no use for anyone's address or number).
     */
    fun strict(text: String): String {
        var t = text
        for (p in listOf(email, ipv4, ipv6, phone)) t = p.matcher(t).replaceAll(DiagnosticRedactor.MASK)
        return t
    }

    private val urlHost = Pattern.compile("""\b([a-z][a-z0-9+.-]{0,31}://)(?:[^\s/?#@"'<>]*@)?(\[[0-9a-f:.]+\]|[^\s/?#:"'<>,;)\]}]+)(:\d+)?""", Pattern.CASE_INSENSITIVE)

    /** Every `scheme://host[:port]` written `scheme://#tag`, port dropped: the gateway's address never reaches the log. */
    fun tagHosts(text: String): String {
        if (!text.contains("://")) return text
        val m = urlHost.matcher(text)
        val out = StringBuilder()
        var last = 0
        while (m.find()) {
            val host = m.group(2)
            if (host.startsWith("#")) continue
            out.append(text, last, m.start()).append(m.group(1)).append(tag(host.lowercase(Locale.US)))
            last = m.end()
        }
        if (last == 0) return text
        return out.append(text, last, text.length).toString()
    }

    private val idWord = Pattern.compile("""\b[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\b|(?<![#\w])[A-Za-z0-9_]{8,}""", Pattern.CASE_INSENSITIVE)

    /** Every id-like word (a UUID, or 8+ letters/digits/underscores with 3+ digits) swapped for its tag. */
    fun tagIds(text: String): String {
        if (text.toByteArray().size < 8) return text
        val m = idWord.matcher(text)
        val out = StringBuilder()
        var last = 0
        while (m.find()) {
            val word = m.group()
            val digits = word.count { it.isDigit() }
            if (!(word.contains('-') || digits >= 3 && (word.any { it.isLetter() } || word.length >= 14))) continue
            out.append(text, last, m.start()).append(tag(word))
            last = m.end()
        }
        if (last == 0) return text
        return out.append(text, last, text.length).toString()
    }

    /** A short stable tag for an id: `#` + 6 hex of its SHA-256, never the id itself. Null or empty reads `#-`. */
    fun tag(id: String?): String {
        if (id.isNullOrEmpty()) return "#-"
        val d = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
        return "#" + d.take(3).joinToString("") { "%02x".format(it) }
    }

    /** A request's path for a trace line: id-like parts tagged, the query dropped ("?…"). */
    fun path(path: String): String {
        val base = path.substringBefore('?')
        val parts = base.split('/').map { if (looksLikeId(it)) tag(runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)) else it }
        return parts.joinToString("/") + if (path.contains('?')) "?…" else ""
    }

    /** A path part that is an id or a user-chosen name rather than a fixed route word. */
    fun looksLikeId(s: String): Boolean {
        if (s.isEmpty()) return false
        if (s.length > 40) return true
        if (s.contains('%') || (s.contains('.') && s.length > 12)) return true
        val digits = s.count { it.isDigit() }
        if (digits >= 3) return true
        if (s.length >= 16 && (digits > 0 || s.contains('_'))) return true // not a long route word ("hermes-hq-browser")
        return s.any { it.isUpperCase() } && s.length >= 8
    }
}
