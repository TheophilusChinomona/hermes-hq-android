package net.sitekings.hermeshq.diagnostics

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.pow

/**
 * Sends the diagnostic log home by itself (upstream HermesKit/Diagnostics/LogUploader.swift): to the owner's own
 * computer through the gateway's hermes-hq-push add-on (`POST /api/plugins/hermes-hq-push/logs`), which writes
 * ~/.hermes/hq-logs/<device>/<day>.jsonl. Nothing goes anywhere else.
 *
 * The add-on keeps only short fields (strings of 120 characters at most, 16 fields at most), so each log line is its
 * own small event: `note.<category> {m, m2…}`, `mark {by, id}` (Mark a Slow Moment), `crash.exc {rec, bld, nm, thr,
 * why}` and `crash.frame {rec, i, f}` (a crash, written as it happened and sent on the next launch). Every string was
 * made safe by [AppLog] before it got here: no tokens, passwords, message text, addresses or names.
 *
 * Unsent events wait in Logs/outbox-<account>.jsonl (16 MB at most), one per gateway account: lines logged while signed
 * in to one gateway (or after leaving it, until the next sign-in) go to that gateway only. A failed send waits 30 s,
 * doubling to 30 min; a gateway without the route (404) is asked again after 6 h. A batch the add-on refuses for good
 * (400, 413, 422), or one that failed 8 times in a row, is let go (the next batch says `lost`).
 *
 * Settings › About › Send Performance Logs to Hermes (on by default) turns it off: nothing is queued or sent then, and
 * what was waiting is deleted. All file work runs on one thread of its own, in order.
 */
class LogUploader internal constructor(
    private val directory: () -> File?,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Sends one request body; answers the HTTP status (2xx: taken). A thrown error counts as no answer. */
    fun interface Sender { suspend fun send(body: JsonObject): Int }

    private val thread = Executors.newSingleThreadExecutor { r -> Thread(r, "hq-log-upload").apply { isDaemon = true } }.asCoroutineDispatcher()
    // A failure while queueing or sending logs is noted and dropped; it never reaches the app's crash handler.
    private val scope = CoroutineScope(SupervisorJob() + thread + kotlinx.coroutines.CoroutineExceptionHandler { _, e ->
        android.util.Log.w("HQ", "log upload step dropped: ${e.javaClass.simpleName}")
    })

    // Touched only on [thread].
    private var sender: Sender? = null
    private var inFlight = false
    private var failures = 0
    private var batchFailures = 0
    private var notBefore = 0L
    private var lastKick = 0L
    private var lostLines = false
    private var owner = ""
    private var ownerRead = false
    @Volatile private var quietUntil = 0L
    @Volatile var lastStatus: Int? = null
        private set

    @Volatile var enabled: Boolean = true
        private set
    @Volatile private var prefs: android.content.SharedPreferences? = null
    @Volatile var device: String = "HQN_Android-00000000"
        private set
    @Volatile var appLabel: String = "HQN Android"
        private set

    /** Once, from the Application: the switch, this phone's log id (random, never the hardware's) and the app's version. */
    fun init(context: Context, version: String, build: Int) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        enabled = p.getBoolean(ENABLED_KEY, true)
        var id = p.getString(DEVICE_KEY, null).orEmpty()
        if (!Regex("^[0-9a-f]{8}$").matches(id)) {
            id = "%08x".format(java.security.SecureRandom().nextInt())
            p.edit().putString(DEVICE_KEY, id).apply()
        }
        device = deviceLabel(Build.MODEL ?: "", id)
        appLabel = "HQN Android $version ($build)"
    }

    /** The Settings switch. Off deletes what was waiting to be sent; on sends the next batch soon. */
    fun setEnabled(on: Boolean): Job {
        prefs?.edit()?.putBoolean(ENABLED_KEY, on)?.apply()
        enabled = on
        if (on) return kick("enabled")
        return scope.launch {
            dir()?.listFiles()?.forEach { f ->
                if (f.name.endsWith(".jsonl") && (f.name.startsWith("outbox") || f.name.startsWith("sending"))) {
                    if (inFlight && f == sending(owner)) return@forEach
                    f.delete()
                }
            }
            lostLines = false
        }
    }

    /** "That was slow just now": a marker in the log on the owner's computer, sent straight away. Returns its id. */
    fun markMoment(by: String = "user"): String {
        val id = (0 until 12).joinToString("") { "%x".format(java.security.SecureRandom().nextInt(16)) }
        if (!enabled) return id
        scope.launch { event("mark", now(), listOf("by" to by, "id" to id))?.let { append(listOf(it)) }; notBefore = 0 }
        kick("mark", force = true)
        return id
    }

    /** Every log line, from [AppLog]'s thread (already made safe). */
    fun noteLine(category: String, message: String, at: Long) {
        if (!enabled) return
        val kind = "note." + category.lowercase().filter { it.isLetterOrDigit() || it == '-' }.take(30)
        scope.launch {
            event(kind, at, listOf("m" to message))?.let { append(listOf(it)) }
            if (now() - lastKick > 300_000 && now() >= quietUntil) kick("periodic")
        }
    }

    /** One named event with short, content-free fields ("crash.exc"): queued like a log line. */
    fun record(kind: String, fields: List<Pair<String, Any?>>, at: Long = now()): Job? {
        if (!enabled) return null
        return scope.launch { event(kind, at, fields)?.let { append(listOf(it)) } }
    }

    /** Bytes waiting to be sent (Diagnostics). */
    fun pendingBytes(): Long = (dir()?.listFiles()?.filter { it.name.endsWith(".jsonl") }?.sumOf { it.length() }) ?: 0L

    /** [account]: the gateway account it sends to; lines logged from now on wait for that account's sends. */
    fun setSender(sender: Sender?, account: String? = null): Job {
        val job = scope.launch {
            loadOwner()
            if (account != null) use(ownerKey(account))
            this@LogUploader.sender = sender
        }
        return if (sender != null) kick("signed-in") else job
    }

    /** Remove Gateway: what waited for that account goes (it is never sent anywhere else). */
    fun forget(account: String): Job = scope.launch {
        val key = ownerKey(account)
        outbox(key).delete()
        if (!(inFlight && key == owner)) sending(key).delete()
    }

    /** No upload before [untilMs] unless forced (the lists' refresh has a link that just came back to itself). */
    fun hold(untilMs: Long) { quietUntil = untilMs }

    /** Waits for the work queued so far and any upload it started (tests). */
    suspend fun idle() {
        while (scope.async { inFlight }.await()) kotlinx.coroutines.delay(5)
    }

    /**
     * Sends what is waiting (when there is a gateway, nothing is in flight and no back-off holds it). [force] ignores a
     * [hold] (leaving the app, a mark, a crash record). The job ends once this kick's upload has ended.
     */
    fun kick(reason: String, force: Boolean = false): Job = scope.launch {
        loadOwner()
        if (!force && now() < quietUntil) return@launch
        lastKick = now()
        val send = sender
        if (!enabled || send == null || inFlight || now() < notBefore || dir() == null) return@launch
        val outbox = outbox(owner)
        val batch = sending(owner)
        if (!batch.exists()) {
            if (!outbox.exists()) return@launch
            outbox.renameTo(batch)
        }
        val lost = lostLines
        lostLines = false
        inFlight = true
        val lines = runCatching { batch.readLines().filter { it.isNotEmpty() } }.getOrDefault(emptyList())
        var status = 0
        var start = 0
        withContext(Dispatchers.IO) {
            try {
                while (start < lines.size) {
                    var end = start
                    var bytes = 0
                    while (end < lines.size && end - start < BATCH_LINES && (end == start || bytes + lines[end].length <= BATCH_BYTES)) {
                        bytes += lines[end].length; end++
                    }
                    val body = buildJsonObject {
                        put("device", device)
                        put("lines", JsonArray(lines.subList(start, end).map(::JsonPrimitive)))
                        put("app", appLabel)
                        put("reason", reason)
                        put("lost", lost && start == 0)
                    }
                    val answer = send.send(body)
                    if (answer !in 200..299) { status = answer; break }
                    start = end
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                status = -1
            }
        }
        finish(status, batch, if (status == 0 || start == 0) null else lines.drop(start))
    }

    private fun finish(status: Int, batch: File, rest: List<String>?) {
        inFlight = false
        lastStatus = status
        val refused = status in setOf(400, 413, 422)
        // Part of it arrived: only what didn't goes again.
        if (rest != null && enabled && !refused) runCatching { batch.writeText(rest.joinToString("") { it + "\n" }) }
        if (batch != sending(owner)) {
            // Signed in elsewhere meanwhile: that account's batch waits for its own sign-in.
            if (status == 0) batch.delete()
            return
        }
        val letGo = when {
            status == 0 -> { failures = 0; batchFailures = 0; notBefore = 0; true }
            refused -> { failures = 0; batchFailures = 0; lostLines = true; true }
            else -> {
                failures += 1
                batchFailures = if (rest == null) batchFailures + 1 else 1
                notBefore = now() + if (status == 404) 6 * 3_600_000L else min(1_800_000.0, 30_000 * 2.0.pow(failures - 1)).toLong()
                if (batchFailures >= MAX_BATCH_FAILURES) { batchFailures = 0; lostLines = true; true } else false
            }
        }
        if (letGo) batch.delete()
    }

    // ---- Files (only on [thread]) -------------------------------------------------------------------------------

    private fun dir(): File? = directory()?.also { it.mkdirs() }
    private fun outbox(owner: String) = File(dir() ?: File("."), if (owner.isEmpty()) "outbox.jsonl" else "outbox-$owner.jsonl")
    private fun sending(owner: String) = File(dir() ?: File("."), if (owner.isEmpty()) "sending.jsonl" else "sending-$owner.jsonl")
    private fun ownerFile() = dir()?.let { File(it, "outbox-owner.txt") }

    private fun loadOwner() {
        if (ownerRead) return
        ownerRead = true
        owner = runCatching { ownerFile()?.readText()?.trim() }.getOrNull().orEmpty()
    }

    private fun use(next: String) {
        if (next == owner) return
        if (owner.isEmpty()) {
            // Lines from before the first sign-in go with the first account named.
            for ((from, to) in listOf(outbox("") to outbox(next), sending("") to sending(next))) {
                if (from.exists() && !to.exists()) from.renameTo(to)
            }
        }
        runCatching { ownerFile()?.writeText(next) }
        owner = next
        // The other gateway's back-off and failed tries are not this one's.
        failures = 0; batchFailures = 0; notBefore = 0
    }

    private fun append(lines: List<String>) {
        if (lines.isEmpty() || !enabled || dir() == null) return
        loadOwner()
        val file = outbox(owner)
        if (file.length() >= MAX_OUTBOX) { lostLines = true; return }
        runCatching { file.appendText(lines.joinToString("") { it + "\n" }) }
    }

    // ---- Crash records ----------------------------------------------------------------------------------------

    /** Turns every crash record not sent yet into events (once each). Run at launch. */
    fun collectCrashRecords(): Job = scope.launch {
        if (!enabled) return@launch
        val d = CrashRecords.directory(dir() ?: return@launch)
        val sentFile = File(dir(), "sent-records.txt")
        val sent = runCatching { sentFile.readLines().toSet() }.getOrDefault(emptySet())
        val done = ArrayList<String>()
        d.listFiles()?.filter { it.name.endsWith(".txt") }?.sortedBy { it.name }?.forEach { f ->
            if (f.name in sent) return@forEach
            val rec = f.nameWithoutExtension.takeLast(15)
            append(CrashRecords.events(runCatching { f.readText() }.getOrDefault(""), rec, f.lastModified()))
            done += f.name
        }
        if (done.isNotEmpty()) {
            runCatching { sentFile.writeText((sent + done).sorted().takeLast(200).joinToString("\n")) }
            kick("crash", force = true)
        }
    }

    companion object {
        const val ROUTE = "/api/plugins/hermes-hq-push/logs"
        const val PREFS = "hq_logs"
        const val ENABLED_KEY = "hqn.perfLog.enabled"
        const val DEVICE_KEY = "hqn.log.device"
        const val MAX_OUTBOX = 16L shl 20
        const val BATCH_LINES = 800
        const val BATCH_BYTES = 256 shl 10
        const val MAX_BATCH_FAILURES = 8
        const val MAX_STRING = 120

        val shared = LogUploader({ AppLog.directory })

        /** FNV-1a: stable across launches, and no account ids in file names. */
        fun ownerKey(accountId: String): String {
            var hash = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
            for (b in accountId.toByteArray()) hash = (hash xor (b.toLong() and 0xff)) * 0x100000001b3L
            return "%016x".format(hash)
        }

        /** "HQN_Android_<model>-<id>": letters and digits only, the label 24 characters at most. */
        fun deviceLabel(model: String, id: String): String =
            ("HQN_Android_" + model).map { if (it.isLetterOrDigit() && it.code < 128) it else '_' }.joinToString("").take(24) + "-" + id

        /** One event line: long strings split into 120-character parts (`why`, `why2`…), 16 fields at most, 2000 bytes at most. */
        fun event(kind: String, at: Long, fields: List<Pair<String, Any?>>): String? {
            val out = LinkedHashMap<String, JsonElement>()
            out["k"] = JsonPrimitive(kind); out["s"] = JsonPrimitive("n"); out["t"] = JsonPrimitive(at)
            for ((key, value) in fields) {
                if (out.size - 3 >= 16) break
                when (value) {
                    null -> Unit
                    is String -> {
                        var rest = value.replace("\n", " ⏎ ")
                        var part = 1
                        do {
                            out[if (part == 1) key else "$key$part"] = JsonPrimitive(rest.take(MAX_STRING))
                            rest = rest.drop(MAX_STRING)
                            part++
                        } while (rest.isNotEmpty() && out.size - 3 < 16)
                    }
                    is Number -> out[key] = JsonPrimitive(value)
                    is Boolean -> out[key] = JsonPrimitive(value)
                    else -> out[key] = JsonPrimitive(value.toString().take(MAX_STRING))
                }
            }
            val text = JsonObject(out.toSortedMap()).toString()
            return text.takeIf { it.toByteArray().size <= 2000 }
        }
    }
}
