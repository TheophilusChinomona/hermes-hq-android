package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/** One full-text hit (`GET /api/sessions/search?q=…&profile=…`, upstream `SessionSearchHit`). */
data class SessionSearchHit(
    val sessionId: String,
    val profile: String,
    val title: String? = null,
    val snippet: String = "",
    val source: String? = null,
    val lastActive: Double? = null,
    val started: Double? = null,
    val hidden: Boolean? = null,
) {
    /** A bot's own chat or a group chat is not listed (upstream `isHidden`). */
    val isHidden: Boolean get() = hidden == true || (title?.trim()?.let { it == "Bot Chat" || it.startsWith("Group: ") } ?: false)

    companion object {
        private fun s(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        private fun d(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

        fun decode(json: JsonElement?, profile: String): List<SessionSearchHit> {
            val list = (json as? JsonObject)?.get("results") as? JsonArray ?: return emptyList()
            return list.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val id = s(o, "session_id") ?: return@mapNotNull null
                SessionSearchHit(
                    sessionId = id, profile = s(o, "profile") ?: profile, title = (o["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content,
                    snippet = (o["snippet"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "", source = s(o, "source"),
                    lastActive = d(o, "last_active"), started = d(o, "session_started"),
                    hidden = (o["hidden"] as? JsonPrimitive)?.booleanOrNull,
                )
            }
        }
    }
}

/** Sessions search's pure parts (upstream `SessionSearch`, spec 02 §9). */
object SessionSearch {
    const val markOpen = ''
    const val markClose = ''

    /** The profiles' hits one from each in turn, without repeats. */
    fun merge(perProfile: List<List<SessionSearchHit>>): List<SessionSearchHit> {
        val out = ArrayList<SessionSearchHit>()
        val seen = HashSet<String>()
        val longest = perProfile.maxOfOrNull { it.size } ?: 0
        for (i in 0 until longest) for (list in perProfile) {
            val h = list.getOrNull(i) ?: continue
            if (seen.add(h.profile + "\u001F" + h.sessionId)) out += h
        }
        return out
    }

    private val stop = setOf("the", "a", "an", "and", "or", "of", "to", "in", "on", "for", "with", "is", "it", "my", "me", "i")

    fun terms(query: String): List<String> =
        query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 && it !in stop }.distinct()

    /** Order of fit: hits whose title holds more of the query's words first, then whose snippet does; stable otherwise. */
    fun rank(hits: List<SessionSearchHit>, query: String): List<SessionSearchHit> {
        val t = terms(query)
        if (t.isEmpty()) return hits
        fun score(h: SessionSearchHit): Int {
            val title = h.title?.lowercase().orEmpty(); val snip = h.snippet.lowercase()
            return t.sumOf { (if (title.contains(it)) 3 else 0) + (if (snip.contains(it)) 1 else 0) }
        }
        return hits.withIndex().sortedWith(compareBy({ -score(it.value) }, { it.index })).map { it.value }
    }

    /** A loaded chat matches when every word of the query is in its title or preview. */
    fun localMatch(s: SessionItem, query: String): Boolean {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return false
        val hay = (SessionListPipeline.displayTitle(s) + " " + (s.preview ?: "")).lowercase()
        return words.all { hay.contains(it) }
    }

    /** Readable words of an FTS snippet: escapes, Markdown and JSON brackets out, spaces folded. */
    fun cleanText(snippet: String): String {
        var t = snippet.replace(Regex("\\\\[nr]"), " ").replace("\\t", " ").replace(Regex("\\\\([\"\\\\/])"), "$1")
        t = t.replace(Regex("\\[([^\\]\\n]+)\\]\\([^)\\s]+\\)"), "$1")
        t = t.replace(Regex("\"[A-Za-z0-9_.$@-]+\"\\s*:"), " ")
        t = t.replace(Regex("[{}\\[\\]\"]+"), " ")
        t = t.replace(Regex("\\*\\*|__|`"), "")
        t = t.replace(Regex("(^|\\n)[ \\t]*(?:(?:#{1,6}|[-*+>•])[ \\t]+)+"), "$1")
        t = t.replace(Regex("^[\\s.…,:;]+|[\\s,:;]+$"), "")
        t = t.replace(Regex("\\s+"), " ")
        return t.replace(Regex("\\s+…$"), "…")
    }

    /**
     * `matchSnippet`: cleaned, windowed to open about 20 characters before the first match (with "…"), each match
     * wrapped in U+E000…U+E001. The gateway marks matches `>>>…<<<`; without them the query's first word is marked.
     */
    fun matchSnippet(snippet: String, query: String = "", max: Int = 140): String {
        val open = markOpen.toString(); val close = markClose.toString()
        var text = cleanText(snippet.replace(">>>", open).replace("<<<", close))
        text = text.replace(Regex("$open\\s*$close"), "").replace(Regex("$open\\s+"), open).replace(Regex("\\s+$close"), close)
        var chars = text.toMutableList()
        if (markOpen !in chars) {
            val word = query.trim().split(Regex("\\s+")).firstOrNull { it.length > 1 }
            if (word != null) {
                val at = text.lowercase().indexOf(word.lowercase())
                if (at >= 0 && text.lowercase().length == chars.size) { chars.add(at + word.length, markClose); chars.add(at, markOpen) }
            }
        }
        val lead = 20
        var prefix = ""
        val first = chars.indexOf(markOpen)
        if (first > lead) {
            var start = first - lead
            val before = (start downTo 0).firstOrNull { chars[it] == ' ' }
            val after = (start until chars.size).firstOrNull { chars[it] == ' ' }
            if (before != null && start - before <= 12) start = before + 1 else if (after != null && after < first) start = after + 1
            chars = chars.subList(start, chars.size).toMutableList()
            prefix = "…"
        }
        val visible = chars.count { it != markOpen && it != markClose }
        if (visible + prefix.length > max) {
            var count = prefix.length; var cut = 0
            while (cut < chars.size && count < max - 1) { if (chars[cut] != markOpen && chars[cut] != markClose) count++; cut++ }
            var kept = chars.subList(0, cut).joinToString("").trimEnd()
            val o = kept.lastIndexOf(markOpen); val c = kept.lastIndexOf(markClose)
            if (o >= 0 && o > c) kept += close
            return prefix + kept + "…"
        }
        return prefix + chars.joinToString("")
    }

    /** A marked snippet as runs of plain and matched text. */
    fun parts(text: String): List<Pair<String, Boolean>> {
        val out = ArrayList<Pair<String, Boolean>>()
        val cur = StringBuilder(); var inside = false
        for (ch in text) {
            if (ch == markOpen || ch == markClose) {
                if (cur.isNotEmpty()) { out += cur.toString() to inside; cur.clear() }
                inside = ch == markOpen
            } else cur.append(ch)
        }
        if (cur.isNotEmpty()) out += cur.toString() to inside
        return out
    }
}
