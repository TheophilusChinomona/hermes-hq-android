package net.sitekings.hermeshq.more

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Bot
import java.util.concurrent.ConcurrentHashMap

/**
 * What More knows about one signed-in gateway, read in the background (upstream `MorePages.attach`,
 * `PluginPagesMore.refresh`, `HermesUpdateCenter.refresh`, `ServerIssueSweep`, `PluginUpdateReminder`, `AddOnReminder`):
 * the plugin pages per bot, the Hermes update check, the pages this Hermes lacks, and the More tab's count.
 */
class MoreState private constructor(private val model: AppModel, val accountKey: String) {
    data class State(
        val pluginPages: Map<String, List<PluginPage>> = emptyMap(),
        val update: HermesUpdateCheck? = null,
        val updating: Boolean = false,
        val missing: Set<String> = emptySet(),
        val serverIssues: Int = 0,
        val pluginUpdates: Set<String> = emptySet(),
        val addOnNeeded: Boolean = false,
    ) {
        val reminders: Int get() = (if (addOnNeeded) 1 else 0) + pluginUpdates.size
        val badge: Int get() = MoreBadge.count(serverIssues, addOnNeeded, pluginUpdates.size)
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var lastPluginRead: Long? = null
    private var lastSweep = 0L
    private var job: Job? = null
    /** First failure time per "profile::server", so an error counts only once it is seen twice ≥ 10 s apart. */
    private val firstFailure = HashMap<String, Long>()
    private val issues = HashMap<String, Set<String>>()

    /** Bots in the scope pill's order: the default first, then the roster's, hidden ones left out. */
    fun bots(): List<Bot> = model.roster.value.bots.filter { !it.meta.hidden }.let { b -> b.filter { it.isDefault } + b.filter { !it.isDefault } }

    fun markMissing(row: String, missing: Boolean) {
        val now = _state.value.missing
        val next = if (missing) now + row else now - row
        if (next != now) {
            _state.value = _state.value.copy(missing = next)
            prefs()?.edit()?.putStringSet(MISSING_KEY + accountKey, next)?.apply()
        }
    }

    /** Reads everything once; again on [refresh] when due. */
    fun attach(context: Context) {
        appContext = context.applicationContext
        if (_state.value.missing.isEmpty()) prefs()?.getStringSet(MISSING_KEY + accountKey, null)?.let { _state.value = _state.value.copy(missing = it.toSet()) }
        refresh(force = false)
    }

    fun refresh(force: Boolean) {
        if (job?.isActive == true) return
        job = model.scope.launch {
            val now = System.currentTimeMillis()
            if (force || PluginPagesMore.isDue(lastPluginRead, now)) readPluginPages()
            readUpdate()
            probeRows()
            if (force || now - lastSweep >= SWEEP_MS) { lastSweep = now; sweepBadge() }
        }
    }

    private suspend fun readPluginPages() {
        val http = model.connection?.http ?: return
        val gate = Semaphore(2)
        val bots = bots().map { it.profile }.ifEmpty { listOf("default") }
        val read = coroutineScope {
            bots.map { b -> async { gate.withPermit { b to runCatching { PluginPagesMore.list(http, b) }.getOrNull() } } }.awaitAll()
        }
        val next = _state.value.pluginPages.toMutableMap()
        var any = false
        read.forEach { (b, pages) -> if (pages != null) { next[b] = pages; any = true } }
        lastPluginRead = if (any) System.currentTimeMillis() else null
        if (next != _state.value.pluginPages) _state.value = _state.value.copy(pluginPages = next)
    }

    suspend fun readUpdate(force: Boolean = false) {
        val http = model.connection?.http ?: return
        try {
            val check = CommandCenterApi(http).updateCheck(force)
            _state.value = _state.value.copy(update = check)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* quiet: the row just says nothing */ }
    }

    fun noteUpdate(check: HermesUpdateCheck?, updating: Boolean) { _state.value = _state.value.copy(update = check ?: _state.value.update, updating = updating) }

    /** Cheap first reads: a page whose route answers 404 / -32601 leaves More until the gateway has it. */
    private suspend fun probeRows() {
        val conn = model.connection ?: return
        val http = conn.http
        suspend fun probe(row: String, block: suspend () -> Unit) {
            try { block(); markMissing(row, false) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (MoreWire.isMissingRoute(e) || e is EmptyAnswer) markMissing(row, true) }
        }
        probe("profiles") { http.json("GET", "/api/profiles", timeoutS = 20) }
        probe("command-center") { http.json("GET", "/api/status", timeoutS = 20) }
        probe("usage") { http.json("GET", "/api/analytics/usage", listOf("days" to "7"), timeoutS = 30) }
        probe("spawn-tree") { conn.call("delegation.status", JsonObject(emptyMap()), 15_000) }
        probe("import-sessions") { conn.call("session.foreign.list", JsonObject(mapOf("limit" to JsonPrimitive(1))), 60_000) }
        probe("messaging") { present(http.json("GET", "/api/messaging/platforms", timeoutS = 20)) }
        probe("webhooks") { present(http.json("GET", "/api/webhooks", timeoutS = 20)) }
        // Files and Changes both stand on the folder routes (upstream `MorePages.probes`).
        try { present(http.json("GET", "/api/fs/default-cwd", timeoutS = 20)); markMissing("files", false); markMissing("review", false) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { if (MoreWire.isMissingRoute(e) || e is EmptyAnswer) { markMissing("files", true); markMissing("review", true) } }
        if ("star-map" in _state.value.missing) probe("star-map") { http.json("GET", "/api/learning/graph", timeoutS = 30) }
    }

    /** An empty answer (`{}`, as a Hermes without the route may give) is the page not being there (upstream `MorePages.present`). */
    private class EmptyAnswer : Exception()
    private fun present(e: kotlinx.serialization.json.JsonElement) {
        if (e is JsonObject && e.isEmpty()) throw EmptyAnswer()
    }

    /** The More tab's count: connector issues, plugin updates and the add-on, per bot (default first, ≤ 30, two at a time). */
    private suspend fun sweepBadge() {
        val conn = model.connection ?: return
        val http = conn.http
        val bots = bots().map { it.profile }.ifEmpty { listOf("default") }.take(30)
        val gate = Semaphore(2)
        val now = System.currentTimeMillis()
        val updates = HashSet<String>()
        coroutineScope {
            bots.map { b ->
                async {
                    gate.withPermit {
                        val p = JsonObject(mapOf("profile" to JsonPrimitive(b)))
                        runCatching {
                            val list = conn.call("mcp.servers.list", p, 30_000)
                            val status = runCatching { conn.call("mcp.servers.status", p, 30_000) }.getOrNull()
                            val found = MoreBadge.issues(list, status)
                            synchronized(firstFailure) {
                                val counted = found.filter { (name, kind) ->
                                    if (kind == "needs-auth") true else {
                                        val key = "$b::$name"
                                        val first = firstFailure.getOrPut(key) { now }
                                        now - first >= 10_000 || issues[b]?.contains(name) == true
                                    }
                                }.map { it.first }.toSet()
                                firstFailure.keys.removeAll { k -> k.startsWith("$b::") && found.none { "$b::${it.first}" == k } }
                                issues[b] = counted
                            }
                        }
                        runCatching {
                            val names = MoreBadge.pluginUpdates(conn.call("plugins.manage", JsonObject(mapOf("action" to JsonPrimitive("list"), "profile" to JsonPrimitive(b))), 30_000))
                            synchronized(updates) { updates.addAll(names) }
                        }
                    }
                }
            }.awaitAll()
        }
        val addOn = runCatching {
            val a = http.request("GET", "/api/plugins/hermes-hq-push/status", timeoutS = 20)
            MoreBadge.addOnNeeded(a.status, a.json())
        }.getOrNull()
        val issueCount = synchronized(firstFailure) { issues.values.sumOf { it.size } }
        _state.value = _state.value.copy(serverIssues = issueCount, pluginUpdates = updates, addOnNeeded = addOn ?: _state.value.addOnNeeded)
    }

    /** More's Status & Maintenance row value (upstream `HermesUpdateCenter.moreStatus`). */
    val statusWords: String? get() = when {
        _state.value.updating -> "Updating…"
        _state.value.update?.updateAvailable == true -> "Update"
        else -> null
    }

    companion object {
        private const val SWEEP_MS = 10 * 60_000L
        private const val MISSING_KEY = "more.unavailable."
        private var appContext: Context? = null
        private fun prefs() = appContext?.getSharedPreferences("more", Context.MODE_PRIVATE)
        private val states = ConcurrentHashMap<String, MoreState>()

        fun forModel(model: AppModel): MoreState? {
            val account = (model.phase.value as? AppModel.Phase.SignedIn)?.account ?: return null
            return states.getOrPut(account.key) { MoreState(model, account.key) }
        }
    }
}
