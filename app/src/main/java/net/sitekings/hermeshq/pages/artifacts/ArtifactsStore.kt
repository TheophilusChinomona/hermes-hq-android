package net.sitekings.hermeshq.pages.artifacts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.pages.PagesRest
import java.util.concurrent.ConcurrentHashMap

/**
 * One gateway's Artifacts (docs/spec/1x-pages.md §5.2–§5.3; upstream `HermesKit/Pages/ArtifactsStore.swift` and
 * `ArtifactIndex.swift`, trimmed): lists each bot's recent chats, reads the ones whose stamp changed (3 at a time),
 * collects their artifacts and keeps them in memory for the app's run.
 */
class ArtifactsStore(private val http: GatewayHttp, parent: CoroutineScope) {
    private val scope = CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext[Job]))

    data class State(
        /** Every artifact found, newest first, before the scope filter. */
        val all: List<ArtifactRecord> = emptyList(),
        /** A pass is in flight. */
        val refreshing: Boolean = false,
        /** The last pass failed (shown only when nothing was found). */
        val error: String? = null,
        /** A pass has finished at least once. */
        val loaded: Boolean = false,
        /** A one-line notice for the page (skipped sessions, a bot whose chats couldn't be listed). */
        val notice: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private data class Entry(val stamp: String?, val artifacts: List<ArtifactRecord>, val safeLoadFailed: Boolean)
    private val index = ConcurrentHashMap<String, Entry>()
    private var pass: Job? = null
    private var lastPass = 0L

    /** On show: a pass on the first show, then when the last one is over 60 s old; [force] for pull to refresh. */
    fun refresh(profiles: List<String>, displayName: (String) -> String, force: Boolean = false) {
        if (pass?.isActive == true) return
        if (!force && lastPass != 0L && System.currentTimeMillis() - lastPass < 60_000) return
        pass = scope.launch { runPass(profiles, displayName) }
    }

    fun clearNotice() = _state.update { it.copy(notice = null) }

    private suspend fun runPass(profiles: List<String>, displayName: (String) -> String) {
        _state.update { it.copy(refreshing = true) }
        try {
            val listing = listSessions(profiles)
            if (listing.failed.isNotEmpty()) {
                _state.update { it.copy(notice = "Couldn’t list ${listing.failed.joinToString(", ") { n -> displayName(n) }}’s chats, so their artifacts are missing.") }
            }
            val failures = readSessions(listing)
            _state.update { s ->
                s.copy(
                    all = shown(), refreshing = false, error = null, loaded = true,
                    notice = if (failures > 0) "Skipped $failures of ${listing.sessions.size} recent sessions while indexing artifacts." else s.notice,
                )
            }
        } catch (e: CancellationException) {
            _state.update { it.copy(refreshing = false) }
            throw e
        } catch (e: Exception) {
            _state.update { s ->
                s.copy(
                    refreshing = false, error = PagesRest.reason(e), loaded = true,
                    notice = if (s.all.isNotEmpty()) "Couldn’t refresh. Showing what was saved." else s.notice,
                )
            }
        } finally {
            lastPass = System.currentTimeMillis()
        }
    }

    private fun shown(): List<ArtifactRecord> = ArtifactCollector.unique(index.values.flatMap { it.artifacts })

    private data class Listing(val sessions: List<ArtifactSessionRow>, val listed: Set<String>, val failed: List<String>, val perProfile: Boolean)

    private suspend fun list(profile: String): List<ArtifactSessionRow> {
        val o = http.json("GET", SESSIONS_PATH, listOf(
            "limit" to "$WINDOW", "offset" to "0", "min_messages" to "1", "archived" to "exclude", "order" to "recent", "profile" to profile,
        ), timeoutS = 60)
        val rows = (o.asObj()?.get("sessions") as? JsonArray) ?: (o as? JsonArray) ?: JsonArray(emptyList())
        val listed = if (profile == "all") null else profile
        return rows.mapNotNull { (it as? JsonObject)?.let { r -> ArtifactSessionRow.from(r, listed) } }
    }

    /** Each bot's recent window (two or more bots: one listing each, 3 at a time), merged newest first. */
    private suspend fun listSessions(profiles: List<String>): Listing = coroutineScope {
        val names = profiles.map { it.ifEmpty { "default" } }.distinct().sorted()
        if (names.size < 2) return@coroutineScope Listing(list("all"), names.toSet(), emptyList(), perProfile = false)
        val gate = Semaphore(3)
        val pages = names.map { name ->
            async { name to runCatching { gate.withPermit { list(name) } }.onFailure { if (it is CancellationException) throw it } }
        }.awaitAll()
        val ok = pages.filter { it.second.isSuccess }
        if (ok.isEmpty()) throw pages.first().second.exceptionOrNull() ?: GatewayError("unavailable", "No bot’s chats could be listed.")
        val seen = HashSet<String>()
        val rows = ArrayList<ArtifactSessionRow>()
        for ((name, result) in ok) {
            for (row in result.getOrThrow()) {
                val r = if (row.profile.isNullOrBlank()) row.copy(profile = name) else row
                if (seen.add(ArtifactRecord.sessionKey(r.profile, r.id))) rows += r
            }
        }
        rows.sortByDescending { it.recency }
        Listing(rows, ok.map { it.first }.toSet(), pages.filter { it.second.isFailure }.map { it.first }, perProfile = true)
    }

    /** Reads the sessions whose stamp changed; returns how many failed. Shows results as they land (at most once a second). */
    private suspend fun readSessions(listing: Listing): Int = coroutineScope {
        // Sessions that left a successfully listed bot's window are dropped; a failed bot's are kept.
        val live = listing.sessions.map { ArtifactRecord.sessionKey(it.profile, it.id) }.toSet()
        index.keys.filter { key ->
            val profile = key.substringBefore('\u001F')
            key !in live && (!listing.perProfile || profile in listing.listed)
        }.forEach { index.remove(it) }

        val stale = listing.sessions.filter { s ->
            val e = index[ArtifactRecord.sessionKey(s.profile, s.id)]
            val stamp = s.stamp
            when {
                e == null || stamp == null -> true
                e.safeLoadFailed -> e.stamp?.substringBefore('|')?.toIntOrNull()?.let { (s.messageCount ?: 0) > it } ?: true
                else -> e.stamp != stamp
            }
        }
        val gate = Semaphore(3)
        var lastShown = 0L
        val results = stale.map { s ->
            async {
                gate.withPermit {
                    val key = ArtifactRecord.sessionKey(s.profile, s.id)
                    try {
                        val found = loadSession(s)
                        index[key] = Entry(s.stamp, found, safeLoadFailed = false)
                        val now = System.currentTimeMillis()
                        if (now - lastShown > 1000) { lastShown = now; _state.update { it.copy(all = shown()) } }
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (e is ArtifactLoadException) index[key] = Entry(s.stamp, emptyList(), safeLoadFailed = true)
                        false
                    }
                }
            }
        }.awaitAll()
        results.count { !it }
    }

    /** Reads one session page by page (oldest first, 100 at a time), collecting as it goes. */
    private suspend fun loadSession(session: ArtifactSessionRow): List<ArtifactRecord> {
        val collected = ArrayList<ArtifactRecord>()
        val seen = HashMap<String, Int>()
        var offset = 0
        while (true) {
            val page = try {
                http.json("GET", "/api/sessions/${PagesRest.segment(session.id)}/messages", listOf(
                    "profile" to (session.profile ?: "default"), "limit" to "${ArtifactCollector.PAGE_SIZE}", "offset" to "$offset",
                    "order" to "oldest", "include_compacted" to "true",
                ), timeoutS = 60)
            } catch (e: GatewayError) {
                if (e.code == "response-too-large") throw ArtifactLoadException(ArtifactCollector.SAFE_LOAD_MESSAGE)
                throw e
            }
            for (a in ArtifactCollector.collect(session, ArtifactCollector.pageMessages(page))) {
                val i = seen[a.id]
                if (i != null) { collected[i] = collected[i].copy(repeats = collected[i].repeats + a.repeats); continue }
                seen[a.id] = collected.size
                collected += a
            }
            offset = ArtifactCollector.nextOffset(page, offset) ?: break
        }
        return collected
    }

    // ---- Opening (§5.6) -----------------------------------------------------------------------------------------

    /** The failure words for an open, from the gateway's answer. */
    class OpenFailure(message: String) : Exception(message)

    private fun fileQuery(record: ArtifactRecord) = listOf(
        "path" to record.value, "session_id" to record.sessionId, "profile" to (record.profile ?: "default"),
    )

    /** `GET /api/fs/read-data-url`: the picture's `data:` URL (bounded by the gateway at 16 MiB). */
    suspend fun imageDataUrl(record: ArtifactRecord): String {
        cached(record.id)?.let { return it }
        val a = http.request("GET", "/api/fs/read-data-url", fileQuery(record), timeoutS = 60)
        if (!a.ok) throw OpenFailure(ArtifactWords.openFailure(a.status, PagesRest.detail(a.body), image = true))
        val url = a.json().asObj()?.str("dataUrl") ?: throw OpenFailure("The gateway sent a picture this app can’t read.")
        remember(record.id, url)
        return url
    }

    /** `GET /api/fs/download` for a text file, up to 2 MiB. */
    suspend fun text(record: ArtifactRecord): String {
        val a = http.request("GET", "/api/fs/download", fileQuery(record), timeoutS = 60)
        if (!a.ok) throw OpenFailure(ArtifactWords.openFailure(a.status, PagesRest.detail(a.body), image = false))
        if (a.body.length > TEXT_LIMIT) throw OpenFailure("This file is too large to show here.")
        return a.body
    }

    /** Decoded previews' data URLs, least recently used dropped past about 8 M characters. */
    private val images = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = values.sumOf { it.length } > IMAGE_CACHE_CHARS
    }

    @Synchronized private fun cached(id: String): String? = images[id]

    @Synchronized private fun remember(id: String, url: String) {
        if (url.length <= 2_000_000) images[id] = url
    }

    companion object {
        const val SESSIONS_PATH = "/api/profiles/sessions"
        const val WINDOW = 50
        const val TEXT_LIMIT = 2 * 1024 * 1024
        private const val IMAGE_CACHE_CHARS = 8_000_000

        private val stores = ConcurrentHashMap<String, Pair<GatewayHttp, ArtifactsStore>>()

        /** The store for this signed-in gateway, made on first use. */
        fun forGateway(http: GatewayHttp, scope: CoroutineScope): ArtifactsStore =
            stores.compute(http.account.key) { _, old ->
                if (old != null && old.first === http) old else http to ArtifactsStore(http, scope)
            }!!.second
    }
}
