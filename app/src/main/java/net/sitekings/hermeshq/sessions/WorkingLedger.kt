package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import net.sitekings.hermeshq.net.arr
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str

/**
 * [working-ledger] Which chats the gateway itself says are at work, for the Sessions rows (upstream
 * HermesKit/Activity/WorkingLedgerWatch.swift): the Hermes HQ add-on's `GET sessions/working` (its durable ledger of
 * turns any process runs) and `GET serve/working` (turns `hermes serve` runs in memory), and Hermes core's
 * `subagent.roster` per bot ([roster-working]: chats still holding a background command or helper after their turn
 * ended, which say "1 background task…" on their row). These are the pure reads; [SessionsCenter] polls them.
 */
object WorkingLedger {
    const val LEDGER_PATH = "/api/plugins/hermes-hq-push/sessions/working"
    const val SERVE_PATH = "/api/plugins/hermes-hq-push/serve/working"

    /** Reads while some chat works or runs background work, and the slower backstop while none does (ms). */
    const val BUSY_MS = 5_000L
    const val IDLE_MS = 30_000L
    /** A route that answered 404 (older add-on) or 503 (outside the serving process) is asked again after this long. */
    const val MISSING_RECHECK_MS = 600_000L
    /** Minimum spacing between reads a `sessions.changed` asks for. */
    const val POKE_COOLDOWN_MS = 2_000L

    /** Helper and background-command counts of one chat (`RosterWork`). */
    data class RosterWork(val subagents: Int, val background: Int)

    /** The stored ids a `{"sessions": [{"id": …}]}` answer names. */
    fun ids(json: JsonElement?): Set<String> =
        json.asObj()?.arr("sessions")?.mapNotNull { it.asObj()?.str("id")?.takeIf { s -> s.isNotEmpty() } }?.toSet() ?: emptySet()

    /** `{"sessions": [{"session_id", "subagents", "background", "tasks": [...]}]}` → stored ids with live counts. */
    fun rosterCounts(json: JsonElement?): Map<String, RosterWork> {
        val out = LinkedHashMap<String, RosterWork>()
        for (e in json.asObj()?.arr("sessions") ?: return out) {
            val row = e.asObj() ?: continue
            val id = row.str("session_id")?.takeIf { it.isNotEmpty() } ?: continue
            fun count(key: String): Int {
                val n = (row[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: return 0
                return if (n.isFinite() && n > 0) kotlin.math.floor(n).toInt() else 0
            }
            val tasks = row.arr("tasks")?.count { (it as? JsonObject)?.str("subagent_id")?.isNotEmpty() == true } ?: 0
            val subagents = maxOf(count("subagents"), tasks)
            val background = count("background")
            if (subagents > 0 || background > 0) out[id] = RosterWork(subagents, background)
        }
        return out
    }

    /** Several bots' answers about one chat add up. */
    fun merge(perProfile: Collection<Map<String, RosterWork>>): Map<String, RosterWork> {
        val out = LinkedHashMap<String, RosterWork>()
        for (m in perProfile) for ((id, w) in m) {
            val had = out[id]
            out[id] = if (had == null) w else RosterWork(had.subagents + w.subagents, had.background + w.background)
        }
        return out
    }

    /** "1 helper working · 2 background tasks" (upstream `SubagentRules.liveWorkPhrase`); null when nothing runs. */
    fun liveWorkPhrase(runningHelpers: Int, queuedHelpers: Int = 0, backgroundTasks: Int = 0): String? {
        val running = maxOf(0, runningHelpers)
        val queued = maxOf(0, queuedHelpers)
        val helpers = running + queued
        val bg = maxOf(0, backgroundTasks)
        val parts = ArrayList<String>()
        if (helpers > 0) {
            parts += if (running > 0) (if (helpers == 1) "1 helper working" else "$helpers helpers working")
            else (if (queued == 1) "1 helper queued" else "$queued helpers queued")
        }
        if (bg > 0) parts += if (bg == 1) "1 background task" else "$bg background tasks"
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /**
     * The step words each chat's row says instead of bare "Working…" (AppModel.pushSteps): a chat whose turn no longer
     * runs but whose background command or helper does names it.
     */
    fun steps(work: Map<String, RosterWork>, activeTurns: Set<String>): Map<String, String> =
        work.filterKeys { it !in activeTurns }.mapNotNull { (id, w) ->
            liveWorkPhrase(w.subagents, backgroundTasks = w.background)?.let { id to it }
        }.toMap()
}
