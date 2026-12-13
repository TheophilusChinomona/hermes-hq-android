package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** A subagent's state (upstream `SpawnStatus`): anything unknown counts as running. */
enum class SpawnStatus(val words: String) {
    RUNNING("Running"), QUEUED("Queued"), DONE("Done"), FAILED("Failed");

    companion object {
        fun from(raw: JsonElement?): SpawnStatus {
            val s = (raw as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content?.lowercase() ?: return RUNNING
            return when (s) {
                "queued", "pending", "waiting", "starting" -> QUEUED
                "done", "completed", "complete", "finished", "success", "succeeded" -> DONE
                "failed", "error", "errored", "interrupted", "timeout", "timed_out", "cancelled", "canceled", "killed" -> FAILED
                else -> RUNNING
            }
        }
    }
}

data class SpawnRecord(
    val id: String,
    val parentId: String? = null,
    val depth: Int? = null,
    val goal: String? = null,
    val model: String? = null,
    val startedAt: Double? = null,
    val status: SpawnStatus = SpawnStatus.RUNNING,
    val toolCount: Int? = null,
    val ownerSession: String? = null,
)

/** `delegation.status`: {active, paused, max_spawn_depth, max_concurrent_children}. */
data class SpawnStatusAnswer(val active: List<SpawnRecord>, val paused: Boolean) {
    companion object {
        val EMPTY = SpawnStatusAnswer(emptyList(), false)

        fun from(e: JsonElement?): SpawnStatusAnswer {
            val o = e as? JsonObject ?: return EMPTY
            val active = (o["active"] as? JsonArray)?.mapNotNull { r ->
                val x = r as? JsonObject ?: return@mapNotNull null
                val id = x["subagent_id"].trimmedText() ?: return@mapNotNull null
                SpawnRecord(
                    id = id,
                    parentId = x["parent_id"].trimmedText(),
                    depth = x["depth"].intValue(),
                    goal = x["goal"].trimmedText(),
                    model = x["model"].trimmedText(),
                    startedAt = x["started_at"].doubleValue()?.takeIf { it >= 0 },
                    status = SpawnStatus.from(x["status"]),
                    toolCount = x["tool_count"].intValue()?.coerceAtLeast(0),
                    ownerSession = x["owner_agent_session_id"].trimmedText(),
                )
            } ?: emptyList()
            return SpawnStatusAnswer(active, o["paused"].strictBool() ?: false)
        }
    }
}

data class SpawnRow(val id: String, val record: SpawnRecord, val level: Int) {
    val indent: Int get() = minOf(level, 4)
}
data class SpawnChat(val id: String, val sessionId: String?, val title: String, val rows: List<SpawnRow>)
data class SpawnBot(val profile: String, val chats: List<SpawnChat>)

data class SpawnTree(val bots: List<SpawnBot>, val paused: Boolean) {
    val rows: List<SpawnRow> get() = bots.flatMap { b -> b.chats.flatMap { it.rows } }
    val total: Int get() = rows.size
    val active: Int get() = rows.count { it.record.status == SpawnStatus.RUNNING }
    val isEmpty: Boolean get() = total == 0
    val header: String get() = "$total ${if (total == 1) "subagent" else "subagents"} · $active active"

    companion object {
        val EMPTY = SpawnTree(emptyList(), false)

        /** Parents above their children, depth-first, oldest first; orphans and cycles still listed once. */
        fun flatten(records: List<SpawnRecord>): List<Pair<SpawnRecord, Int>> {
            val list = LinkedHashMap<String, SpawnRecord>()
            records.forEach { list.putIfAbsent(it.id, it) }
            val all = list.values.toList()
            val pos = all.withIndex().associate { it.value.id to it.index }
            val cmp = Comparator<SpawnRecord> { a, b ->
                val x = a.startedAt ?: Double.POSITIVE_INFINITY; val y = b.startedAt ?: Double.POSITIVE_INFINITY
                if (x != y) x.compareTo(y) else pos[a.id]!!.compareTo(pos[b.id]!!)
            }
            val children = HashMap<String, MutableList<SpawnRecord>>()
            val roots = ArrayList<SpawnRecord>()
            all.forEach { r ->
                val p = r.parentId
                if (p != null && p != r.id && list.containsKey(p)) children.getOrPut(p) { ArrayList() }.add(r) else roots.add(r)
            }
            val out = ArrayList<Pair<SpawnRecord, Int>>()
            val seen = HashSet<String>()
            fun walk(r: SpawnRecord, level: Int) {
                if (!seen.add(r.id)) return
                out.add(r to level)
                children[r.id]?.sortedWith(cmp)?.forEach { walk(it, level + 1) }
            }
            roots.sortedWith(cmp).forEach { walk(it, 0) }
            while (true) {
                val next = all.filter { it.id !in seen }.minWithOrNull(cmp) ?: break
                walk(next, 0)
            }
            return out
        }

        /** [answers] in bot order; [sessions] the app's known chats: id → (profile, title). */
        fun build(answers: List<Pair<String, SpawnStatusAnswer>>, sessions: Map<String, Pair<String, String?>>): SpawnTree {
            val firstSeen = LinkedHashMap<String, Pair<String, SpawnRecord>>()   // id → (owner bot, record)
            answers.forEach { (profile, ans) ->
                ans.active.forEach { r ->
                    if (!firstSeen.containsKey(r.id)) {
                        val owner = r.ownerSession?.let { sessions[it]?.first } ?: profile
                        firstSeen[r.id] = owner to r
                    }
                }
            }
            val order = ArrayList<String>()
            answers.forEach { if (it.first !in order) order.add(it.first) }
            firstSeen.values.forEach { if (it.first !in order) order.add(it.first) }
            val bots = order.mapNotNull { profile ->
                val recs = firstSeen.values.filter { it.first == profile }.map { it.second }
                if (recs.isEmpty()) return@mapNotNull null
                val groups = LinkedHashMap<String, MutableList<SpawnRecord>>()
                recs.forEach { groups.getOrPut(it.ownerSession ?: "") { ArrayList() }.add(it) }
                SpawnBot(profile, groups.map { (key, list) ->
                    val title = sessions[key]?.second?.trim()?.takeIf { it.isNotEmpty() } ?: "Chat"
                    SpawnChat("$profile|$key", key.ifEmpty { null }, title,
                        flatten(list).map { (r, l) -> SpawnRow("$profile|${r.id}", r, l) })
                })
            }
            return SpawnTree(bots, answers.any { it.second.paused })
        }

        fun duration(seconds: Double?): String? {
            if (seconds == null || !seconds.isFinite() || seconds < 0 || seconds >= 3.2e9) return null
            val s = seconds.toLong()
            return when {
                s < 60 -> "${s}s"
                s < 3600 -> "${s / 60}m ${s % 60}s"
                s < 86400 -> "${s / 3600}h ${(s % 3600) / 60}m"
                else -> "${s / 86400}d ${(s % 86400) / 3600}h"
            }
        }

        fun tools(n: Int) = if (n == 1) "1 tool" else "$n tools"

        fun detail(r: SpawnRecord, now: Double): String {
            val parts = ArrayList<String>()
            r.model?.let { parts.add(ModelName.display(it)) }
            r.toolCount?.let { parts.add(tools(it)) }
            parts.add(when (r.status) {
                SpawnStatus.RUNNING -> duration(r.startedAt?.let { now - it })?.let { "running $it" } ?: "running"
                SpawnStatus.QUEUED -> "queued"
                SpawnStatus.DONE -> "done"
                SpawnStatus.FAILED -> "failed"
            })
            return parts.joinToString(" · ")
        }
    }
}
