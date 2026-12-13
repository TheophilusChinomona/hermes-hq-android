package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.RpcException
import java.time.Instant

/** A Claude Code or Codex conversation on the Hermes computer (upstream `ForeignSessions.swift`). */
data class ForeignSession(
    val id: String, val source: String, val label: String, val title: String?, val cwd: String?, val mtime: Double?,
    val turnCount: Int, val excerpt: String?,
)

data class ForeignPage(val sessions: List<ForeignSession>, val nextOffset: Int?, val host: String?, val unreadable: Int) {
    companion object {
        fun from(e: JsonElement?): ForeignPage {
            val o = e as? JsonObject ?: return ForeignPage(emptyList(), null, null, 0)
            val rows = (o["sessions"] as? JsonArray)?.mapNotNull { r ->
                val x = r as? JsonObject ?: return@mapNotNull null
                val id = x["id"].trimmedText() ?: return@mapNotNull null
                val source = x["source"].trimmedText() ?: ""
                ForeignSession(id, source, x["label"].trimmedText() ?: Foreign.sourceName(source), x["title"].text(),
                    x["cwd"].trimmedText(), x["mtime"].doubleValue(), maxOf(0, x["turn_count"].intValue() ?: 0), x["excerpt"].text())
            } ?: emptyList()
            return ForeignPage(rows, o["next_offset"].intValue()?.takeIf { it > 0 }, o["host"].trimmedText(), maxOf(0, o["unreadable"].intValue() ?: 0))
        }
    }
}

data class ForeignPreview(val messages: List<Pair<String, String>>, val total: Int, val truncated: Boolean, val alreadyImported: String?) {
    companion object {
        fun from(e: JsonElement?): ForeignPreview {
            val o = e as? JsonObject ?: throw IllegalStateException("The gateway’s answer could not be read.")
            val msgs = (o["messages"] as? JsonArray)?.mapNotNull { m ->
                val x = m as? JsonObject ?: return@mapNotNull null
                val c = x["content"].text()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                (x["role"].trimmedText() ?: "assistant") to c
            } ?: emptyList()
            return ForeignPreview(msgs, o["total"].intValue() ?: msgs.size, o["truncated"].strictBool() ?: false, o["already_imported"].trimmedText())
        }
    }
}

object Foreign {
    enum class Source(val title: String, val wire: String?) { ALL("All", null), CLAUDE("Claude Code", "claude"), CODEX("Codex", "codex") }

    fun sourceName(s: String) = when (s) { "claude" -> "Claude Code"; "codex" -> "Codex"; "" -> "Another App"; else -> s.replaceFirstChar { it.uppercase() } }

    fun listParams(profile: String?, source: String?, offset: Int): JsonObject {
        val m = LinkedHashMap<String, JsonElement>()
        if (!profile.isNullOrEmpty() && profile != "default") m["profile"] = JsonPrimitive(profile)
        if (source == "claude" || source == "codex") m["source"] = JsonPrimitive(source)
        if (offset > 0) m["offset"] = JsonPrimitive(offset)
        m["limit"] = JsonPrimitive(50)
        return JsonObject(m)
    }

    fun idParams(profile: String?, id: String): JsonObject {
        val m = LinkedHashMap<String, JsonElement>()
        m["id"] = JsonPrimitive(id)
        if (!profile.isNullOrEmpty() && profile != "default") m["profile"] = JsonPrimitive(profile)
        return JsonObject(m)
    }

    /** `session.foreign.import` → the new chat's id and whether it was there already. */
    fun importResult(e: JsonElement?): Pair<String, Boolean> {
        val o = e as? JsonObject ?: throw IllegalStateException("The gateway did not say which chat it made.")
        val id = o["session_id"].trimmedText() ?: throw IllegalStateException("The gateway did not say which chat it made.")
        return id to (o["already_imported"].strictBool() ?: false)
    }

    fun merge(old: List<ForeignSession>, new: List<ForeignSession>): List<ForeignSession> {
        val out = LinkedHashMap<String, ForeignSession>()
        old.forEach { out.putIfAbsent(it.id, it) }
        new.forEach { out[it.id] = it }
        return out.values.toList()
    }

    fun oneLine(s: String?) = (s ?: "").replace(Regex("\\s+"), " ").trim()

    fun title(r: ForeignSession): String = oneLine(r.title).ifEmpty {
        r.label.takeIf { it.isNotBlank() }?.let { "$it Conversation" } ?: "Untitled Conversation"
    }

    fun excerpt(r: ForeignSession) = oneLine(r.excerpt).take(400).ifEmpty { null }

    fun relative(mtime: Double?, now: Double): String? {
        mtime ?: return null
        val d = now - mtime
        if (d < 60) return "just now"
        val s = d.toLong()
        return when {
            s < 3600 -> MoreWire.plural((s / 60).toInt(), "minute") + " ago"
            s < 86400 -> MoreWire.plural((s / 3600).toInt(), "hour") + " ago"
            s < 7 * 86400 -> MoreWire.plural((s / 86400).toInt(), "day") + " ago"
            s < 30 * 86400 -> MoreWire.plural((s / (7 * 86400)).toInt(), "week") + " ago"
            s < 365 * 86400 -> MoreWire.plural((s / (30 * 86400)).toInt(), "month") + " ago"
            else -> MoreWire.plural((s / (365 * 86400)).toInt(), "year") + " ago"
        }
    }

    fun detail(r: ForeignSession, showLabel: Boolean, now: Double = Instant.now().epochSecond.toDouble()): String {
        val folder = r.cwd?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }
        return listOfNotNull(if (showLabel) r.label else null, folder, MoreWire.plural(r.turnCount, "message"), relative(r.mtime, now)).joinToString(" · ")
    }

    fun filter(rows: List<ForeignSession>, query: String): List<ForeignSession> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return rows
        return rows.filter { "${title(it)} ${it.cwd ?: ""} ${excerpt(it) ?: ""}".lowercase().contains(q) }
    }

    fun friendlyHost(host: String?): String {
        var h = host?.trim() ?: return ""
        if (h.isEmpty()) return ""
        listOf(".local", ".lan", ".home", ".localdomain").forEach { if (h.endsWith(it, true)) h = h.dropLast(it.length) }
        if (Regex("^\\d{1,3}(\\.\\d{1,3}){3}$").matches(h)) return h
        h = h.substringBefore('.')
        h = h.replace(Regex("^([A-Z][a-z]+)s-"), "$1’s-")
        return h.replace('-', ' ')
    }

    fun readingFrom(host: String?) = "Reading from ${friendlyHost(host).ifEmpty { MoreWire.hostPhrase }}"

    fun scanHelp(e: Throwable): String {
        if (MoreWire.isMissingRoute(e)) return MoreWire.olderHermes
        val msg = (e.message ?: "")
        val m = msg.lowercase()
        val status = (e as? GatewayError)?.status
        val base = "Check your connection to Hermes, then try again. An older Hermes may need an update."
        return when {
            status == 401 || status == 403 || listOf("401", "403", "authentication expired", "rejected", "sign in again").any { m.contains(it) } ->
                "Your sign-in to Hermes has expired or was rejected. Sign in again, then try again."
            m.contains("404") -> "This Hermes doesn’t offer importing sessions yet. Update Hermes on ${MoreWire.hostPhrase} to use it."
            listOf("timeout", "timed out", "408", "504").any { m.contains(it) } ->
                "Reading the Claude Code and Codex logs on ${MoreWire.hostPhrase} took too long. Try again in a moment."
            listOf("offline", "could not connect", "network", "load failed", "unavailable", "unreachable").any { m.contains(it) } ->
                "HQ can’t reach ${MoreWire.hostPhrase}. Check the connection, then try again."
            else -> {
                val one = oneLine((e as? RpcException)?.message ?: msg)
                if (one.length in 1..160) "$base ($one)" else base
            }
        }
    }

    /** Runs of "[ran tool: X]" lines become "Used X (2×) and Y". */
    fun previewText(text: String): String {
        val lines = text.split('\n')
        val out = ArrayList<String>()
        var i = 0
        val tool = Regex("^\\[ran tool: (.+)]$")
        while (i < lines.size) {
            if (tool.matches(lines[i].trim())) {
                val names = LinkedHashMap<String, Int>()
                var j = i
                var last = i
                while (j < lines.size && (tool.matches(lines[j].trim()) || lines[j].isBlank())) {
                    tool.find(lines[j].trim())?.let { names[it.groupValues[1]] = (names[it.groupValues[1]] ?: 0) + 1; last = j }
                    j++
                }
                val parts = names.map { (n, c) -> if (c > 1) "$n ($c×)" else n }
                out.add("Used " + when (parts.size) { 1 -> parts[0]; 2 -> "${parts[0]} and ${parts[1]}"; else -> parts.dropLast(1).joinToString(", ") + ", and " + parts.last() })
                i = last + 1
            } else { out.add(lines[i]); i++ }
        }
        return out.joinToString("\n")
    }

}
