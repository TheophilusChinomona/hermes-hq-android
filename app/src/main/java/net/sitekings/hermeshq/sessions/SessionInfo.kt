package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.util.Locale

/** `session.usage`'s figures (upstream `SessionUsage`); every one optional. */
data class SessionUsage(
    val total: Long? = null,
    val input: Long? = null,
    val output: Long? = null,
    val contextUsed: Long? = null,
    val contextMax: Long? = null,
    val contextPercent: Double? = null,
    val contextEstimated: Boolean? = null,
    val costUsd: Double? = null,
    val prompt: Long? = null,
    val reasoning: Long? = null,
    val compressions: Long? = null,
) {
    companion object {
        /** Lenient: a figure of the wrong type is left out. */
        fun decode(json: JsonElement?): SessionUsage? {
            val o = json as? JsonObject ?: return null
            fun d(vararg k: String) = k.firstNotNullOfOrNull { (o[it] as? JsonPrimitive)?.takeIf { p -> !p.isString }?.doubleOrNull?.takeIf { v -> v.isFinite() } }
            fun n(vararg k: String) = d(*k)?.toLong()
            return SessionUsage(
                total = n("total", "total_tokens"), input = n("input", "input_tokens"), output = n("output", "output_tokens"),
                contextUsed = n("context_used"), contextMax = n("context_max"), contextPercent = d("context_percent"),
                contextEstimated = (o["context_estimated"] as? JsonPrimitive)?.booleanOrNull,
                costUsd = d("cost_usd", "estimated_cost_usd"), prompt = n("prompt", "prompt_tokens"),
                reasoning = n("reasoning", "reasoning_tokens"), compressions = n("compressions"),
            )
        }
    }
}

/** One Chat Info row: its label, the value shown, a grey note, and the line Copy Chat Info writes. */
data class SessionInfoRow(
    val label: String,
    val value: String,
    val note: String? = null,
    val mono: Boolean = false,
    val copy: String? = null,
    val copiesValue: Boolean = false,
    val bar: Double? = null,
) {
    val identifier: String get() = "info.row." + label.lowercase().replace(' ', '-')
    val copyLine: String get() = copy ?: ("$label: $value" + (note?.let { " ($it)" } ?: ""))
}

/** What Chat Info is drawn from: the stored row, the live usage, and the gateway. */
data class SessionInfoSource(
    val model: String? = null,
    val provider: String? = null,
    val reasoning: String? = null,
    val fast: Boolean = false,
    val usage: SessionUsage? = null,
    val rowModel: String? = null,
    val cwd: String? = null,
    val gitBranch: String? = null,
    val actualCostUsd: Double? = null,
    val estimatedCostUsd: Double? = null,
    val messageCount: Long? = null,
    val source: String? = null,
    val handoffPlatform: String? = null,
    val profile: String? = null,
    val sessionId: String? = null,
    val gateway: String? = null,
    val gatewayNote: String? = null,
)

/** Chat Info's rows (upstream `SessionInfoRows`, docs/spec/3x-sessions.md §10): each only when it has a value. */
object SessionInfoRows {
    /** "999", "1K", "15.4K", "1.5M", "2.5B", "3T", "999T+". */
    fun count(value: Long): String {
        if (value < 1_000) return value.toString()
        var scaled = value.toDouble() / 1_000
        for (suffix in listOf("K", "M", "B", "T")) {
            if (scaled < 999.95) {
                var t = String.format(Locale.US, "%.1f", scaled)
                if (t.endsWith(".0")) t = t.dropLast(2)
                return t + suffix
            }
            scaled /= 1_000
        }
        return "999T+"
    }

    fun cost(value: Double): String = "$" + String.format(Locale.US, if (value < 0.01) "%.4f" else "%.2f", value)

    fun rows(s: SessionInfoSource, botName: (String) -> String = { it }, modelName: (String) -> String = { it }): List<SessionInfoRow> {
        fun text(v: String?) = v?.trim()?.takeIf { it.isNotEmpty() }
        val rows = ArrayList<SessionInfoRow>()
        text(s.model ?: s.rowModel)?.let { asked ->
            val provider = text(s.provider)
            rows += SessionInfoRow("Model", text(modelName(asked)) ?: asked, provider, copy = "Model: $asked" + (provider?.let { " ($it)" } ?: ""))
        }
        val reasoning = listOfNotNull(text(s.reasoning), if (s.fast) "Fast" else null)
        if (reasoning.isNotEmpty()) rows += SessionInfoRow("Reasoning", reasoning.joinToString(" · "))
        rows += usageRows(s.usage, s.actualCostUsd ?: s.estimatedCostUsd, s.actualCostUsd != null)
        s.messageCount?.takeIf { it > 0 }?.let { rows += SessionInfoRow("Messages", it.toString()) }
        text(s.cwd)?.let { rows += SessionInfoRow("Folder", it, text(s.gitBranch), mono = true) }
        text(s.profile)?.let { p ->
            val shown = text(botName(p)) ?: p
            rows += SessionInfoRow("Bot", shown, copy = if (shown == p) null else "Bot: $shown ($p)")
        }
        ChatSource.label(text(s.handoffPlatform) ?: s.source)?.let { rows += SessionInfoRow("Source", it) }
        text(s.gateway)?.let { rows += SessionInfoRow("Gateway", it, text(s.gatewayNote)) }
        text(s.sessionId)?.let { rows += SessionInfoRow("Chat ID", it, mono = true, copiesValue = true) }
        return rows
    }

    fun usageRows(usage: SessionUsage?, storedCost: Double? = null, storedCostIsActual: Boolean = false): List<SessionInfoRow> {
        val rows = ArrayList<SessionInfoRow>()
        val max = usage?.contextMax
        if (usage != null && max != null && max > 0) {
            val used = minOf(usage.contextUsed ?: 0, max)
            val percent = usage.contextPercent ?: (used.toDouble() / max * 100)
            val shown = Math.round(maxOf(0.0, minOf(100.0, if (percent.isFinite()) percent else 0.0))).toInt()
            var note = "${count(used)} of ${count(max)} · ${count(max - used)} left"
            usage.compressions?.takeIf { it > 0 }?.let { note += " · compressed $it×" }
            rows += SessionInfoRow("Context", (if (usage.contextEstimated == true) "~" else "") + "$shown%", note, bar = shown / 100.0)
        }
        val total = usage?.total
        if (usage != null && total != null && total > 0) {
            val sent = usage.prompt?.takeIf { it > 0 } ?: usage.input ?: 0
            val parts = ArrayList<String>()
            if (sent > 0 || (usage.output ?: 0) > 0) parts += "${count(sent)} in · ${count(usage.output ?: 0)} out"
            usage.reasoning?.takeIf { it > 0 }?.let { parts += "${count(it)} reasoning" }
            rows += SessionInfoRow("Tokens", count(total), parts.takeIf { it.isNotEmpty() }?.joinToString(" · "))
        }
        val live = usage?.costUsd
        val c = live ?: storedCost
        if (c != null && c.isFinite() && c > 0) {
            rows += SessionInfoRow("Cost", cost(c), if (live == null && !storedCostIsActual) "Estimated" else null)
        }
        return rows
    }

    /** Copy Chat Info: every row as `Label: value (note)`. */
    fun copyText(rows: List<SessionInfoRow>): String = rows.joinToString("\n") { it.copyLine }
}
