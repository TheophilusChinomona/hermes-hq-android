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

/** How big a pull request's change is (`size`: files, additions, deletions, each >= 0). */
data class PrSize(val files: Int, val additions: Int, val deletions: Int) {
    /** "+128 −12" (U+2212 for the minus). */
    val diffText: String get() = "+$additions −$deletions"
}

/** The head commit's checks (`checks`): its state and how many passed, failed and are still running. */
data class PrChecks(val state: State, val passed: Int, val failed: Int, val running: Int) {
    enum class State { PASSED, FAILED, RUNNING }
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
) {
    enum class State { NONE, DRAFT, OPEN, MERGED, CLOSED, UNKNOWN }

    /** Whether a coding row or the chat's title draws a mark for it. */
    val drawsMark: Boolean get() = state != State.NONE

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

    fun key(profile: String, id: String) = "$profile/$id"

    /** `{"sessions": [{"profile","id"}…], "fresh"?: true}`: fresh asks GitHub again rather than the add-on's cache. */
    fun body(chats: List<Pair<String, String>>, fresh: Boolean): JsonObject = buildJsonObject {
        putJsonArray("sessions") { chats.forEach { (p, i) -> addJsonObject { put("profile", p); put("id", i) } } }
        if (fresh) put("fresh", true)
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

    fun checks(v: JsonElement?): PrChecks? {
        val o = v.obj() ?: return null
        val state = when (o["state"].text()) { "passed" -> PrChecks.State.PASSED; "failed" -> PrChecks.State.FAILED; "running" -> PrChecks.State.RUNNING; else -> return null }
        val passed = count(o["passed"]) ?: return null
        val failed = count(o["failed"]) ?: return null
        val running = count(o["running"]) ?: return null
        return if (passed + failed + running > 0) PrChecks(state, passed, failed, running) else null
    }

    /** Only `https://github.com/<owner>/<repo>/pull/<n>`, nothing else. */
    fun validUrl(text: String?): String? {
        val t = text ?: return null
        val m = Regex("""^https://github\.com/([A-Za-z0-9-]+)/([A-Za-z0-9._-]+)/pull/(\d+)$""", RegexOption.IGNORE_CASE).find(t) ?: return null
        return t.takeIf { m.groupValues[3].any { it != '0' } }
    }

    fun status(item: JsonObject): PrStatus {
        val state = when (item["state"].text()) {
            "none" -> PrStatus.State.NONE; "draft" -> PrStatus.State.DRAFT; "open" -> PrStatus.State.OPEN
            "merged" -> PrStatus.State.MERGED; "closed" -> PrStatus.State.CLOSED; else -> PrStatus.State.UNKNOWN
        }
        return PrStatus(
            state, item["repo"].text(), item["branch"].text(), count(item["number"]), validUrl(item["url"].text()),
            (item["manual"] as? JsonPrimitive)?.booleanOrNull ?: false, size(item["size"]), checks(item["checks"]),
            item["title"].text()?.trim()?.takeIf { it.isNotEmpty() }?.take(TITLE_LIMIT),
            item["base"].text()?.trim()?.takeIf { it.isNotEmpty() && !it.contains('\n') },
        )
    }

    /** The answer's statuses by [key], only for the chats asked about. Null: not an answer. */
    fun answers(json: JsonElement?, asked: Set<String>): Map<String, PrStatus>? {
        val list = json.obj()?.get("sessions") as? JsonArray ?: return null
        val out = HashMap<String, PrStatus>()
        for (e in list) {
            val o = e.obj() ?: continue
            val k = key(o["profile"].text() ?: continue, o["id"].text() ?: continue)
            if (k in asked) out[k] = status(o)
        }
        return out
    }
}
