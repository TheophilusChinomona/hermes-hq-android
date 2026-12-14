package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.JsonObjectBuilder

/** How big a pull request's change is (`size`: files, additions, deletions, each >= 0). */
data class PrSize(val files: Int, val additions: Int, val deletions: Int) {
    /** "+128 −12" (U+2212 for the minus). */
    val diffText: String get() = "+$additions −$deletions"
}

/**
 * The head commit's checks (`checks`): its state and how many passed, failed and are still running; with a
 * `detail: true` answer each run too ([runs]: failed first, then running, then passed, the add-on's order).
 */
data class PrChecks(val state: State, val passed: Int, val failed: Int, val running: Int, val runs: List<Run>? = null) {
    enum class State(val raw: String) { PASSED("passed"), FAILED("failed"), RUNNING("running") }
    /** One check run: its name, state, GitHub link and a short summary when the add-on sends them. */
    data class Run(val name: String, val state: State, val url: String? = null, val summary: String? = null)
    val total: Int get() = passed + failed + running
}

/** One changed file (`detail: true` only). [patch]: its unified diff from the first `@@` line on. */
data class PrFile(val path: String, val additions: Int, val deletions: Int, val binary: Boolean = false, val patch: String? = null, val patchCut: Boolean = false)

/**
 * [pr-multi] One pull request (GitHub's word) or branch (git's) of a chat's own, as the add-on lists it (upstream
 * `SessionPRItem`). [files] and the checks' runs come only with a `detail: true` answer.
 */
data class PrItem(
    val state: PrStatus.State,
    val repo: String? = null,
    val branch: String? = null,
    val number: Int? = null,
    val url: String? = null,
    val source: String = "git",
    val size: PrSize? = null,
    val checks: PrChecks? = null,
    val title: String? = null,
    val base: String? = null,
    val files: List<PrFile>? = null,
) {
    /** As one answer, for the marks and words a single status already has. */
    val status: PrStatus get() = PrStatus(state, repo, branch, number, url, size = size, checks = checks, title = title, base = base)

    /** "Open #12", "Draft · feat/login", "Merged · fix/x". */
    val label: String get() {
        if (number != null) return status.label
        val word = if (state == PrStatus.State.UNKNOWN) "Unknown" else status.label
        return branch?.let { "$word · $it" } ?: word
    }
}

/**
 * Where a coding chat's code stands on GitHub (upstream `SessionPRStatus`), as the HQ add-on answers
 * `POST /api/plugins/hermes-hq-push/sessions/pr-status`. Every fact is optional: an absent or ill-typed key is "not known",
 * never zero, and drops only itself.
 */
data class PrStatus(
    val state: State,
    val repo: String? = null,
    val branch: String? = null,
    val number: Int? = null,
    val url: String? = null,
    val manual: Boolean = false,
    val size: PrSize? = null,
    val checks: PrChecks? = null,
    val title: String? = null,
    val base: String? = null,
    /** [pr-multi] Every pull request and branch of the chat's own, newest first; null: an add-on that names only one answer. */
    val items: List<PrItem>? = null,
    /** Display-only cause for [State.UNKNOWN] (never kept in the saved marks). */
    val unknownReason: UnknownReason? = null,
) {
    enum class State(val raw: String) { NONE("none"), DRAFT("draft"), OPEN("open"), MERGED("merged"), CLOSED("closed"), UNKNOWN("unknown") }
    /** Why a status is unknown: still checking, the gateway out of reach, no add-on, or no repository matched. */
    enum class UnknownReason { CHECKING, UNAVAILABLE, UNSUPPORTED, UNMATCHED }

    /** True while the first check for this chat has not answered yet. */
    val isPendingCheck: Boolean get() = state == State.UNKNOWN && unknownReason == UnknownReason.CHECKING

    /** Whether a coding row or the chat's title draws a mark for it. */
    val drawsMark: Boolean get() = state != State.NONE && !isPendingCheck

    /** Plain words for an unknown mark (upstream `unknownExplanation`). */
    val unknownExplanation: String get() = when (unknownReason) {
        UnknownReason.CHECKING -> "Checking pull request status…"
        UnknownReason.UNAVAILABLE -> "Couldn’t reach the gateway to check pull request status."
        UnknownReason.UNSUPPORTED -> "Pull request tracking requires the HQ add-on on this gateway."
        UnknownReason.UNMATCHED, null -> "No linked repository matched this chat’s branch."
    }

    /** The pull requests and branches not merged yet (draft or open); the one answer when nothing is listed. */
    val waitingCount: Int get() = items?.count { it.state == State.DRAFT || it.state == State.OPEN }
        ?: if (state == State.DRAFT || state == State.OPEN) 1 else 0

    /**
     * The states a project's counts and its filter find this chat under: each listed item's (a chat with a merged PR
     * and an open one is under both), else the one answer. The owner's own Closed mark stands alone; a pending check
     * counts nowhere.
     */
    val countedStates: Set<State> get() {
        if (isPendingCheck) return emptySet()
        if (manual || items.isNullOrEmpty()) return setOf(state)
        val listed = items.map { it.state }.toSet() - State.NONE
        return listed.ifEmpty { setOf(state) }
    }

    /** "Open #12, 1 more not merged"; under the owner's own Closed mark, "Closed, 1 not merged". */
    val summary: String get() {
        val waiting = waitingCount
        if ((state == State.DRAFT || state == State.OPEN) && !manual) return if (waiting > 1) "$label, ${waiting - 1} more not merged" else label
        return if (waiting > 0) "$label, $waiting not merged" else label
    }

    /** "Open #12", "Merged", "No PR yet", "PR status unknown". */
    val label: String get() {
        val name = when (state) {
            State.NONE -> return "No PR yet"
            State.UNKNOWN -> return "PR status unknown"
            State.DRAFT -> "Draft"
            State.OPEN -> "Open"
            State.MERGED -> "Merged"
            State.CLOSED -> "Closed"
        }
        return number?.let { "$name #$it" } ?: name
    }
}

/** What a coding row says at its second line's end about its pull request, draft or open only (upstream `PRVerdict`). */
sealed class PrVerdict {
    data class Passed(val size: PrSize?) : PrVerdict()
    data class Failing(val count: Int) : PrVerdict()
    data object Running : PrVerdict()
    data class Size(val size: PrSize) : PrVerdict()

    /** The words after the mark; null: the mark alone. */
    val words: String? get() = when (this) {
        is Passed -> size?.diffText
        is Failing -> if (count == 1) "1 check failing" else "$count checks failing"
        Running -> "checks running"
        is Size -> size.diffText
    }

    /** What TalkBack says. */
    val spoken: String get() = when (this) {
        is Passed -> (listOf("Checks passed") + listOfNotNull(size?.let(::spokenSize))).joinToString(", ")
        is Failing -> if (count == 1) "1 check failing" else "$count checks failing"
        Running -> "Checks running"
        is Size -> spokenSize(size)
    }

    companion object {
        fun of(status: PrStatus?): PrVerdict? {
            if (status == null || status.manual || status.state !in setOf(PrStatus.State.DRAFT, PrStatus.State.OPEN)) return null
            status.checks?.let { c ->
                return when (c.state) {
                    PrChecks.State.FAILED -> Failing(maxOf(1, c.failed))
                    PrChecks.State.RUNNING -> Running
                    PrChecks.State.PASSED -> Passed(status.size)
                }
            }
            return status.size?.let { Size(it) }
        }

        fun spokenSize(size: PrSize) = "${size.additions} ${if (size.additions == 1) "line" else "lines"} added, ${size.deletions} removed"
    }
}

/** The `pr-status` wire (upstream `SessionStore.askPullRequests` / `prStatus` / `PRFacts`). */
object PullRequests {
    const val PATH = "/api/plugins/hermes-hq-push/sessions/pr-status"
    /** Chats per request, and requests at once. */
    const val CHUNK = 32
    const val PARALLEL = 3
    /** A chat's status is asked again at most once a minute unless asked for by hand. */
    const val MIN_INTERVAL_MS = 60_000L
    private const val TITLE_LIMIT = 200
    /** [pr-review-facts] The contract's limits: runs, a run's name, files, one file's patch, and listed items. */
    const val RUN_LIMIT = 30
    const val RUN_NAME_LIMIT = 120
    const val FILE_LIMIT = 50
    const val PATCH_LIMIT = 20_000
    const val ITEM_LIMIT = 12
    /** `detail: true` is honoured for this many chats or fewer. */
    const val DETAIL_MAX = 4

    fun key(profile: String, id: String) = "$profile/$id"

    /** `{"sessions": [{"profile","id"}…], "fresh"?: true}`: fresh asks GitHub again rather than the add-on's cache. */
    fun body(chats: List<Pair<String, String>>, fresh: Boolean, detail: Boolean = false): JsonObject = buildJsonObject {
        putJsonArray("sessions") { chats.forEach { (p, i) -> addJsonObject { put("profile", p); put("id", i) } } }
        if (fresh) put("fresh", true)
        // [pr-review-facts] Files and check runs: only for the chat whose PR card is open.
        if (detail && chats.size <= DETAIL_MAX) put("detail", true)
    }

    private fun JsonElement?.obj() = this as? JsonObject
    private fun JsonElement?.text() = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    /** A count: a whole JSON number, 0 or more. A string, a fraction or a negative number is not one. */
    fun count(v: JsonElement?): Int? {
        val p = v as? JsonPrimitive ?: return null
        if (p.isString) return null
        val n = p.doubleOrNull ?: return null
        return if (n.isFinite() && n >= 0 && n < 9.0e15 && n == Math.floor(n)) n.toInt() else null
    }

    fun size(v: JsonElement?): PrSize? {
        val o = v.obj() ?: return null
        return PrSize(count(o["files"]) ?: return null, count(o["additions"]) ?: return null, count(o["deletions"]) ?: return null)
    }

    private fun checkState(text: String?) = PrChecks.State.entries.firstOrNull { it.raw == text }

    /** [runs]: read `checks.runs` too (a `detail: true` answer); a run that doesn't read is left out, not the list. */
    fun checks(v: JsonElement?, runs: Boolean = false): PrChecks? {
        val o = v.obj() ?: return null
        val state = checkState(o["state"].text()) ?: return null
        val passed = count(o["passed"]) ?: return null
        val failed = count(o["failed"]) ?: return null
        val running = count(o["running"]) ?: return null
        if (passed + failed + running <= 0) return null
        val list = if (runs) (o["runs"] as? JsonArray)?.take(RUN_LIMIT)?.mapNotNull { e ->
            val r = e.obj() ?: return@mapNotNull null
            val name = r["name"].text()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val st = checkState(r["state"].text()) ?: return@mapNotNull null
            PrChecks.Run(name.take(RUN_NAME_LIMIT), st, validCheckUrl(r["url"].text()), r["summary"].text()?.trim()?.takeIf { it.isNotEmpty() }?.take(TITLE_LIMIT))
        } else null
        return PrChecks(state, passed, failed, running, list)
    }

    /** A check run's link: https on github.com only, no user, password or port. */
    fun validCheckUrl(text: String?): String? {
        val t = text ?: return null
        val u = runCatching { java.net.URI(t) }.getOrNull() ?: return null
        if (u.scheme?.lowercase() != "https" || u.host?.lowercase() != "github.com" || u.rawUserInfo != null || u.port != -1) return null
        return t.takeIf { !u.rawPath.isNullOrEmpty() }
    }

    /** At most 50 files; a file that doesn't read is left out, not the list. A patch is cut at 20,000 characters. */
    fun files(v: JsonElement?): List<PrFile>? {
        val rows = v as? JsonArray ?: return null
        return rows.take(FILE_LIMIT).mapNotNull { e ->
            val r = e.obj() ?: return@mapNotNull null
            val path = r["path"].text()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val add = count(r["additions"]) ?: return@mapNotNull null
            val del = count(r["deletions"]) ?: return@mapNotNull null
            val binary = (r["binary"] as? JsonPrimitive)?.booleanOrNull == true
            val patch = if (binary) null else r["patch"].text()?.takeIf { it.isNotEmpty() }?.take(PATCH_LIMIT)
            PrFile(path, add, del, binary, patch, !binary && patch == null && (r["patch_cut"] as? JsonPrimitive)?.booleanOrNull == true)
        }
    }

    private fun state(text: String?): PrStatus.State? = PrStatus.State.entries.firstOrNull { it.raw == text }

    /** [pr-multi] The add-on's list, at most 12, each read like the one answer; an entry with no known state is left out. */
    fun items(v: JsonElement?, detail: Boolean): List<PrItem>? {
        val rows = v as? JsonArray ?: return null
        return rows.take(ITEM_LIMIT).mapNotNull { e ->
            val r = e.obj() ?: return@mapNotNull null
            val st = state(r["state"].text()) ?: return@mapNotNull null
            PrItem(
                st, r["repo"].text(), r["branch"].text(), count(r["number"])?.takeIf { it > 0 }, validUrl(r["url"].text()),
                if (r["source"].text() == "github") "github" else "git", size(r["size"]), checks(r["checks"], runs = detail),
                title(r["title"]), base(r["base"]), if (detail) files(r["files"]) else null,
            )
        }
    }

    private fun title(v: JsonElement?) = v.text()?.trim()?.takeIf { it.isNotEmpty() }?.take(TITLE_LIMIT)
    private fun base(v: JsonElement?) = v.text()?.trim()?.takeIf { it.isNotEmpty() && !it.contains('\n') }

    /** Only `https://github.com/<owner>/<repo>/pull/<n>`, nothing else. */
    fun validUrl(text: String?): String? {
        val t = text ?: return null
        val m = Regex("""^https://github\.com/([A-Za-z0-9-]+)/([A-Za-z0-9._-]+)/pull/(\d+)$""", RegexOption.IGNORE_CASE).find(t) ?: return null
        return t.takeIf { m.groupValues[3].any { it != '0' } }
    }

    /** One answer. [detail]: a `detail: true` answer, whose items' files and check runs are read too. */
    fun status(item: JsonObject, detail: Boolean = false): PrStatus = PrStatus(
        state(item["state"].text()) ?: PrStatus.State.UNKNOWN, item["repo"].text(), item["branch"].text(), count(item["number"]),
        validUrl(item["url"].text()), (item["manual"] as? JsonPrimitive)?.booleanOrNull ?: false, size(item["size"]), checks(item["checks"]),
        title(item["title"]), base(item["base"]), items(item["items"], detail),
    )

    /** The answer's statuses by [key], only for the chats asked about. Null: not an answer. */
    fun answers(json: JsonElement?, asked: Set<String>, detail: Boolean = false): Map<String, PrStatus>? {
        val list = json.obj()?.get("sessions") as? JsonArray ?: return null
        val out = HashMap<String, PrStatus>()
        for (e in list) {
            val o = e.obj() ?: continue
            val k = key(o["profile"].text() ?: continue, o["id"].text() ?: continue)
            if (k in asked) out[k] = status(o, detail)
        }
        return out
    }

    /** The status without its files and check runs (what the chat's mark and the saved marks keep). */
    fun withoutDetail(s: PrStatus): PrStatus = s.copy(
        checks = s.checks?.copy(runs = null),
        items = s.items?.map { it.copy(files = null, checks = it.checks?.copy(runs = null)) },
    )

    // ---- [pr-instant] The saved marks: the answers as they stand, for the next launch (never files or runs, never unknown).

    private fun JsonObjectBuilder.facts(size: PrSize?, checks: PrChecks?, title: String?, base: String?) {
        size?.let { put("size", buildJsonObject { put("files", it.files); put("additions", it.additions); put("deletions", it.deletions) }) }
        checks?.let { put("checks", buildJsonObject { put("state", it.state.raw); put("passed", it.passed); put("failed", it.failed); put("running", it.running) }) }
        title?.let { put("title", it) }; base?.let { put("base", it) }
    }

    /** The marks as the wire spells them, keyed by [key]; read back with [decodeMarks]. */
    fun encodeMarks(marks: Map<String, PrStatus>): JsonObject = buildJsonObject {
        marks.filterValues { it.state != PrStatus.State.UNKNOWN }.forEach { (k, s) ->
            put(k, buildJsonObject {
                put("state", s.state.raw)
                s.repo?.let { put("repo", it) }; s.branch?.let { put("branch", it) }; s.number?.let { put("number", it) }
                s.url?.let { put("url", it) }; if (s.manual) put("manual", true)
                facts(s.size, s.checks, s.title, s.base)
                s.items?.let { list ->
                    putJsonArray("items") {
                        list.forEach { i ->
                            addJsonObject {
                                put("state", i.state.raw); i.repo?.let { put("repo", it) }; i.branch?.let { put("branch", it) }
                                i.number?.let { put("number", it) }; i.url?.let { put("url", it) }; put("source", i.source)
                                facts(i.size, i.checks, i.title, i.base)
                            }
                        }
                    }
                }
            })
        }
    }

    fun decodeMarks(json: JsonElement?): Map<String, PrStatus> {
        val o = json.obj() ?: return emptyMap()
        return o.mapNotNull { (k, v) -> v.obj()?.let { status(it) }?.takeIf { it.state != PrStatus.State.UNKNOWN }?.let { k to it } }.toMap()
    }
}
