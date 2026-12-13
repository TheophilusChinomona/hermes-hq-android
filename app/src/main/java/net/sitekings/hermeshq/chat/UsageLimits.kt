package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import net.sitekings.hermeshq.sessions.SessionInfoRow
import net.sitekings.hermeshq.sessions.SessionInfoRows
import net.sitekings.hermeshq.sessions.SessionUsage
import java.time.OffsetDateTime
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * ⋯ › Usage & Limits and ⋯ › Model Prices read the gateway's model catalog (`model.options`): each provider row's
 * subscription windows (`usage`), a usage-window plan (`plan_usage`), a rate limit (`limit`) and its prices
 * (`pricing`, `pricing_pending`). Upstream: HermesKit/Chat/UsageLimits.swift, ModelCatalog.swift. Pure, so tested alone.
 */

private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.d(k: String) = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
private fun JsonObject.objs(k: String) = (this[k] as? JsonArray)?.mapNotNull { it as? JsonObject }
private fun JsonObject.strs(k: String) = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content } ?: emptyList()

/** One subscription window (`ProviderUsageWindow`): the 5-hour session, the week, a model family's week. */
data class UsageWindow(val label: String, val usedPercent: Double, val resetsAt: Long? = null, val modelScoped: Boolean = false) {
    companion object {
        fun decode(o: JsonObject): UsageWindow? {
            val label = o.s("label") ?: return null
            val used = o.d("used_percent") ?: return null
            return UsageWindow(label, used, UsageDates.parse(o.s("resets_at")), o.s("scope") == "model")
        }
    }
}

/** One login of a provider's credential pool (`ProviderUsageAccount`). */
data class UsageAccount(val id: String, val label: String, val windows: List<UsageWindow>, val state: State, val resetsAt: Long?) {
    enum class State { READY, LIMITED, UNKNOWN, UNAVAILABLE }

    companion object {
        fun decode(o: JsonObject): UsageAccount? {
            val id = o.s("id") ?: return null
            val state = when (o.s("state")) { "ready" -> State.READY; "limited" -> State.LIMITED; "unavailable" -> State.UNAVAILABLE; else -> State.UNKNOWN }
            return UsageAccount(id, o.s("label") ?: "", o.objs("windows")?.mapNotNull(UsageWindow::decode) ?: emptyList(), state, UsageDates.parse(o.s("resets_at")))
        }
    }
}

/** `ProviderUsage`: one account's windows, or (a pool of several logins) one row per account. */
data class ProviderUsage(val windows: List<UsageWindow>, val accounts: List<UsageAccount>?) {
    companion object {
        fun decode(e: JsonElement?): ProviderUsage? {
            val o = e as? JsonObject ?: return null
            return ProviderUsage(o.objs("windows")?.mapNotNull(UsageWindow::decode) ?: emptyList(), o.objs("accounts")?.mapNotNull(UsageAccount::decode))
        }
    }
}

/** A usage-window plan's allowances (`PlanUsage`, the Nous Portal plans): what is left of each, not prices. */
data class PlanUsage(val kind: String? = null, val plan: String? = null, val gauges: List<Gauge> = emptyList(), val pausedReason: String? = null) {
    data class Gauge(val label: String, val title: String, val leftFraction: Double, val resetsAt: Long?)

    companion object {
        fun decode(e: JsonElement?): PlanUsage? {
            val o = e as? JsonObject ?: return null
            val gauges = o.objs("gauges")?.mapNotNull { g ->
                val label = g.s("label") ?: return@mapNotNull null
                val left = g.d("left_fraction") ?: return@mapNotNull null
                Gauge(label, g.s("title") ?: "", left, g.d("resets_at_ms")?.toLong())
            } ?: emptyList()
            return PlanUsage(o.s("kind"), o.s("plan"), gauges, o.s("paused_reason"))
        }
    }
}

/** `ProviderLimit`: the whole login is rate-limited until a time, or only some of its models are. */
data class ProviderLimit(val account: Boolean, val resetsAt: Long?, val models: List<String>) {
    companion object {
        fun decode(e: JsonElement?): ProviderLimit? {
            val o = e as? JsonObject ?: return null
            val scope = o.s("scope") ?: return null
            return ProviderLimit(scope == "account", UsageDates.parse(o.s("resets_at")), (o["models"] as? JsonObject)?.keys?.sorted() ?: emptyList())
        }
    }
}

/** One model's prices as the gateway formats them (`ModelPricing`): "$3.00", "free", or "" when unknown. */
data class ModelPrice(val input: String, val output: String, val cache: String? = null, val free: Boolean = false) {
    val known: Boolean get() = free || input.isNotEmpty() || output.isNotEmpty()

    /** "$3.00 in · $15.00 out · $0.30 cached", "Free". */
    val line: String
        get() {
            if (free) return "Free"
            val parts = ArrayList<String>()
            if (input.isNotEmpty()) parts += "${if (input == "free") "Free" else input} in"
            if (output.isNotEmpty()) parts += "${if (output == "free") "Free" else output} out"
            cache?.let { parts += "$it cached" }
            return parts.joinToString(" · ")
        }

    companion object {
        fun decode(e: JsonElement?): ModelPrice? {
            val o = e as? JsonObject ?: return null
            return ModelPrice(o.s("input") ?: "", o.s("output") ?: "", o.s("cache")?.takeIf { it.isNotEmpty() }, o.b("free") ?: false)
        }

        /** Per-million prices in dollars, formatted as the gateway does (`_format_price_per_mtok`). */
        fun perMillion(input: Double?, output: Double?, cacheRead: Double?) = ModelPrice(
            input?.let(::format) ?: "", output?.let(::format) ?: "", cacheRead?.takeIf { it > 0 }?.let(::format), input == 0.0 && (output ?: 0.0) == 0.0,
        )

        /** "$3.00"; "free" at 0; below a cent, as many places as it takes to show a digit ("$0.0042"). */
        fun format(perMillion: Double): String {
            if (!perMillion.isFinite() || perMillion <= 0) return "free"
            if (perMillion >= 0.01) return "$" + String.format(Locale.US, "%.2f", perMillion)
            var places = 3
            while (places < 12 && Math.round(perMillion * Math.pow(10.0, places.toDouble())) == 0L) places++
            var text = String.format(Locale.US, "%.${min(places + 1, 12)}f", perMillion).trimEnd('0').trimEnd('.')
            if (text.isEmpty()) text = "0"
            return "$$text"
        }
    }
}

/** One provider row of `model.options`, with the fields these two sheets read. */
data class CatalogProvider(
    val slug: String,
    val name: String,
    val models: List<String>,
    val aliases: List<String> = emptyList(),
    val authenticated: Boolean? = null,
    val pricing: Map<String, ModelPrice> = emptyMap(),
    val pricingPending: Boolean = false,
    val usage: ProviderUsage? = null,
    val plan: PlanUsage? = null,
    val limit: ProviderLimit? = null,
) {
    /** A row matches a slug by slug, display name, or alias. */
    fun matches(provider: String) = provider.isNotEmpty() && (slug == provider || name == provider || provider in aliases)

    companion object {
        fun list(answer: JsonElement?): List<CatalogProvider> = (answer as? JsonObject)?.objs("providers")?.mapNotNull { row ->
            val slug = row.s("slug") ?: return@mapNotNull null
            CatalogProvider(
                slug = slug, name = row.s("name") ?: "", models = row.strs("models"), aliases = row.strs("aliases"),
                authenticated = row.b("authenticated"),
                pricing = (row["pricing"] as? JsonObject)?.mapNotNull { (id, v) -> ModelPrice.decode(v)?.let { id to it } }?.toMap() ?: emptyMap(),
                pricingPending = row.b("pricing_pending") ?: false,
                usage = ProviderUsage.decode(row["usage"]), plan = PlanUsage.decode(row["plan_usage"]), limit = ProviderLimit.decode(row["limit"]),
            )
        } ?: emptyList()
    }
}

object UsageDates {
    /** Python's `isoformat()`: "2026-10-30T17:46:00+00:00", with or without fractional seconds; epoch ms. */
    fun parse(text: String?): Long? {
        if (text.isNullOrEmpty()) return null
        return runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.Instant.parse(text).toEpochMilli() }.getOrNull()
    }

    /** "in 6d 3h", "in 2h 14m", "in 5m", "soon" (under a minute or past). */
    fun until(at: Long, now: Long): String {
        val minutes = ceil((at - now) / 60_000.0).toInt()
        if (minutes <= 0) return "soon"
        val days = minutes / 1440; val hours = (minutes % 1440) / 60; val mins = minutes % 60
        if (days > 0) return if (hours > 0) "in ${days}d ${hours}h" else "in ${days}d"
        if (hours > 0) return if (mins > 0) "in ${hours}h ${mins}m" else "in ${hours}h"
        return "in ${mins}m"
    }
}

/** Whether an allowance lasts until it fills again, at the rate it has been used this window. */
sealed class UsagePace {
    data object Steady : UsagePace()
    data class RunsOut(val whenText: String) : UsagePace()
    data object UsedUp : UsagePace()

    val text: String
        get() = when (this) {
            Steady -> "On pace to last until it resets"
            is RunsOut -> "Runs out $whenText at this pace"
            UsedUp -> "Used up"
        }
}

/** One allowance as a bar: how much is left, and when it fills again. */
data class UsageGauge(
    val id: String,
    val title: String,
    val left: Double,
    val reset: String? = null,
    val resetsAt: Long? = null,
    val elapsed: Double? = null,
    val pace: UsagePace? = null,
) {
    val leftText: String get() = "${UsageLimitsModel.percent(left)} left"
    val detail: String get() = listOfNotNull(leftText, reset).joinToString(" · ")
    val low: Boolean get() = left < 0.1
    val warning: Boolean get() = left < 0.25
}

/** One provider (or one login of a pool) on the page. */
data class UsageBlock(
    val id: String,
    val provider: String,
    val title: String,
    val account: String?,
    val current: Boolean,
    val gauges: List<UsageGauge>,
    val notes: List<String>,
)

/** A pay-as-you-go login's credits as Hermes gives them. Never a number Hermes didn't give. */
sealed class UsageBalance {
    data object Checking : UsageBalance()
    data class Amount(val text: String) : UsageBalance()
    data object Unlimited : UsageBalance()
    data object Unavailable : UsageBalance()
    data object Offline : UsageBalance()
    data class Failed(val why: String) : UsageBalance()
}

/** One read the page makes: still out, its answer, why it failed, or not made. */
sealed class UsageRead<out T> {
    data object NotAsked : UsageRead<Nothing>()
    data object Pending : UsageRead<Nothing>()
    data class Done<T>(val value: T) : UsageRead<T>()
    data class Failed(val why: String) : UsageRead<Nothing>()
}

/** One pay-as-you-go login on the page: whose, and its balance. */
data class UsageBalanceRow(val provider: String, val title: String, val current: Boolean, val balance: UsageBalance, val note: String?) {
    val label: String get() = if (current) "$title · This Chat" else title
    /** No balance and nothing coming: folded so a page of logins paid by key doesn't bury the figures. */
    val quiet: Boolean get() = balance == UsageBalance.Unavailable && note != UsageLimitsModel.BALANCE_NOT_STARTED
    val value: String
        get() = when (balance) {
            UsageBalance.Checking -> "Checking…"
            is UsageBalance.Amount -> balance.text
            UsageBalance.Unlimited -> "Unlimited"
            UsageBalance.Unavailable -> "Balance not available"
            UsageBalance.Offline -> "Offline"
            is UsageBalance.Failed -> "Couldn’t check"
        }
}

object UsageLimitsModel {
    const val NOT_REPORTED = "Not reported yet"
    const val REFILLED = "Refilled"
    const val NOUS = "nous"
    const val BALANCE_ELSEWHERE = "Shows in a chat that uses it"
    const val BALANCE_NOT_STARTED = "Shows once this chat has started"
    const val BALANCE_FOOTER = "Balances as Hermes reports them. A provider paid by API key may not report one."
    /** Hermes words OpenRouter's and Codex's balance only in /usage, for the chat's own provider. */
    val balanceInItsOwnChat = setOf("openrouter", "openai-codex")

    private fun passed(at: Long?, now: Long) = at != null && at <= now

    fun providerTitle(row: CatalogProvider): String {
        val name = row.name.replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), " ").replace(Regex("\\s+"), " ").trim()
        if (name.isNotEmpty() && name != row.slug) return name
        return KNOWN_NAMES[row.slug.lowercase()] ?: row.slug.split('-', '_').joinToString(" ") { it.replaceFirstChar(Char::uppercase) }
    }

    private val KNOWN_NAMES = mapOf(
        "openrouter" to "OpenRouter", "openai" to "OpenAI", "openai-codex" to "OpenAI Codex", "anthropic" to "Anthropic",
        "nous" to "Nous Portal", "gemini" to "Google Gemini", "google" to "Google", "xai" to "xAI", "deepseek" to "DeepSeek",
        "copilot" to "GitHub Copilot", "zai" to "Z.AI", "minimax" to "MiniMax", "huggingface" to "Hugging Face",
    )

    /** Every signed-in provider that reports a plan, a window or a limit; the chat's provider first. */
    fun blocks(providers: List<CatalogProvider>, currentProvider: String, now: Long = System.currentTimeMillis()): List<UsageBlock> {
        val out = ArrayList<UsageBlock>()
        for (row in providers) {
            if (row.authenticated == false) continue
            val title = providerTitle(row)
            val current = row.matches(currentProvider)
            val limitNotes = ArrayList<String>()
            val limit = row.limit
            if (limit != null && !passed(limit.resetsAt, now)) {
                val whenText = limit.resetsAt?.let { " · back ${UsageDates.until(it, now)}" } ?: ""
                limitNotes += if (limit.account) "Rate limited$whenText"
                else "${if (limit.models.size == 1) "1 model" else "${limit.models.size} models"} rate limited$whenText"
            }
            val plan = row.plan
            val accounts = row.usage?.accounts
            val windows = row.usage?.windows
            when {
                plan != null -> {
                    val notes = ArrayList(limitNotes)
                    plan.pausedReason?.takeIf { it.isNotEmpty() }?.let { notes += it }
                    val gauges = plan.gauges.mapIndexed { i, g -> gauge("${row.slug}.plan.$i", planWord(g), g.leftFraction, g.resetsAt, now) }
                    out += UsageBlock("${row.slug}.plan", row.slug, title, plan.plan, current, gauges, notes)
                }
                !accounts.isNullOrEmpty() -> accounts.forEachIndexed { i, account ->
                    val notes = if (i == 0) ArrayList(limitNotes) else ArrayList()
                    when {
                        account.state == UsageAccount.State.UNAVAILABLE -> notes += "Signed out"
                        account.state == UsageAccount.State.UNKNOWN && account.windows.isEmpty() -> notes += NOT_REPORTED
                        account.state == UsageAccount.State.LIMITED && account.windows.isEmpty() && passed(account.resetsAt, now) -> notes += REFILLED
                        account.state == UsageAccount.State.LIMITED && account.windows.isEmpty() ->
                            notes += "Used up" + (account.resetsAt?.let { " · resets ${UsageDates.until(it, now)}" } ?: "")
                        else -> {}
                    }
                    val label = account.label.trim()
                    out += UsageBlock("${row.slug}.${account.id}", row.slug, title, label.ifEmpty { "Account ${i + 1}" }, current,
                        windowGauges(account.windows, "${row.slug}.${account.id}", now), notes)
                }
                !windows.isNullOrEmpty() -> out += UsageBlock(row.slug, row.slug, title, null, current, windowGauges(windows, row.slug, now), limitNotes)
                limitNotes.isNotEmpty() -> out += UsageBlock(row.slug, row.slug, title, null, current, emptyList(), limitNotes)
            }
        }
        return out.filter { it.current } + out.filter { !it.current }
    }

    /** The gateway refreshes usage in the background after each read: an account it hasn't heard from yet is often known a few seconds later. */
    fun worthAskingAgain(providers: List<CatalogProvider>): Boolean = providers.any { row ->
        if (row.authenticated == false || row.models.isEmpty()) return@any false
        val accounts = row.usage?.accounts
        if (accounts != null) accounts.any { it.state == UsageAccount.State.UNKNOWN && it.windows.isEmpty() } else row.usage == null && row.plan == null
    }

    /** The ⋯ row's subtitle: the chat's provider's tightest allowance ("Weekly · 86% left"), or its rate limit. */
    fun menuSubtitle(providers: List<CatalogProvider>?, provider: String, now: Long = System.currentTimeMillis()): String? {
        val row = providers?.firstOrNull { it.matches(provider) } ?: return null
        val limit = row.limit
        if (limit != null && limit.account && !passed(limit.resetsAt, now)) return "Rate limited" + (limit.resetsAt?.let { " · back ${UsageDates.until(it, now)}" } ?: "")
        val tightest = blocks(listOf(row), provider, now).flatMap { it.gauges }.minByOrNull { it.left } ?: return null
        return "${tightest.title} · ${tightest.leftText}"
    }

    /** The allowance the page leads with: the chat's provider's tightest. */
    fun headline(blocks: List<UsageBlock>): Pair<UsageBlock, UsageGauge>? =
        blocks.filter { it.current }.flatMap { b -> b.gauges.map { b to it } }.minByOrNull { it.second.left }

    private fun windowGauges(windows: List<UsageWindow>, id: String, now: Long) =
        windows.mapIndexed { i, w -> gauge("$id.$i", w.label, 1 - w.usedPercent / 100, w.resetsAt, now) }

    private fun gauge(id: String, title0: String, left: Double, resetsAt: Long?, now: Long): UsageGauge {
        val title = title0.ifEmpty { "Allowance" }
        // The catalog can be hours old: a window whose reset time has passed has filled again.
        if (passed(resetsAt, now)) return UsageGauge(id, title, 1.0, REFILLED.lowercase())
        val clamped = max(0.0, min(1.0, if (left.isFinite()) left else 0.0))
        val (elapsed, pace) = pace(clamped, resetsAt, windowLength(title), now)
        return UsageGauge(id, title, clamped, resetsAt?.let { "resets ${UsageDates.until(it, now)}" }, resetsAt, elapsed, pace)
    }

    /** A window's length in ms from its name, as Hermes words them; any other name has no known length, and no pace. */
    fun windowLength(title: String): Long? {
        val name = title.lowercase()
        return when {
            "session" in name || "5-hour" in name || "5 hour" in name || "5h" in name -> 5 * 3_600_000L
            "week" in name -> 7 * 86_400_000L
            "month" in name -> 30 * 86_400_000L
            "today" in name || "daily" in name || name == "day" -> 86_400_000L
            else -> null
        }
    }

    /** How far into its window an allowance is, and whether it lasts at the rate used so far. Only a clear miss warns. */
    fun pace(left: Double, resetsAt: Long?, length: Long?, now: Long): Pair<Double?, UsagePace?> {
        var elapsed: Double? = null
        var gone = 0.0
        var untilReset = 0.0
        if (resetsAt != null && length != null) {
            untilReset = (resetsAt - now).toDouble()
            if (untilReset > 0 && untilReset <= length * 1.05) {
                gone = max(0.0, length - untilReset)
                elapsed = min(1.0, gone / length)
            }
        }
        if (left <= 0.005) return elapsed to UsagePace.UsedUp
        if (elapsed == null || length == null) return null to null
        val used = 1 - left
        if (gone < max(length * 0.1, 600_000.0) || used <= 0.02) return elapsed to UsagePace.Steady
        val emptyIn = left * gone / used
        if (emptyIn >= untilReset * 0.8) return elapsed to UsagePace.Steady
        return elapsed to UsagePace.RunsOut(UsageDates.until(now + emptyIn.toLong(), now))
    }

    fun percent(fraction: Double) = "${(max(0.0, min(1.0, fraction)) * 100).roundToInt()}%"

    /** "Updated just now", "Updated 4 min ago"; "Offline · " first while there is no connection. */
    fun freshness(updated: Long?, now: Long, offline: Boolean): String? {
        if (updated == null) return if (offline) "Offline" else null
        val minutes = ((now - updated) / 60_000).toInt()
        val age = when {
            minutes < 1 -> "Updated just now"
            minutes < 60 -> "Updated $minutes min ago"
            else -> "Updated ${minutes / 60} h ago"
        }
        return if (offline) "Offline · " + age.replace("Updated", "updated") else age
    }

    private fun planWord(g: PlanUsage.Gauge) = when (g.label) {
        "day" -> "Today"
        "week" -> "This Week"
        "month" -> "This Month"
        "top_tier" -> "Large Models"
        else -> g.title.ifEmpty { g.label.replaceFirstChar(Char::uppercase) }
    }

    // ---- This chat ----

    /** The chat's own numbers (`session.usage`): Context, Tokens and Cost, as Chat Info shows them. */
    fun chatRows(usage: SessionUsage?): List<SessionInfoRow> = if (usage == null) emptyList() else SessionInfoRows.usageRows(usage)

    /** Nous credits as the gateway words them (`session.usage` `credits_lines`), blank and decoration-only lines out. */
    fun creditLines(answer: JsonElement?): List<String> {
        val o = answer as? JsonObject ?: return emptyList()
        val lines = (o["credits_lines"] as? JsonArray ?: (o["usage"] as? JsonObject)?.get("credits_lines") as? JsonArray) ?: return emptyList()
        return lines.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim() }.filter { l -> l.any { it.isLetterOrDigit() } }
    }

    // ---- Pay as you go ----

    /** The balances in Hermes' /usage (`slash.exec usage`): "Credits balance: $12.34" under "Provider: openrouter"; Nous's "Total usable: $7.50". */
    fun reportedBalances(text: String): Map<String, UsageBalance> {
        val out = LinkedHashMap<String, UsageBalance>()
        var provider: String? = null
        for (raw in text.lines()) {
            val line = raw.replace("**", "").trim()
            if (line.isEmpty() || line.startsWith("📈")) { provider = null; continue }
            if (line.startsWith("Provider: ")) { provider = line.removePrefix("Provider: ").split(' ').firstOrNull()?.lowercase(); continue }
            val p = provider ?: continue
            if (p in out) continue
            val label = if (p == NOUS) "Total usable:" else "Credits balance:"
            if (!line.startsWith(label)) continue
            val value = line.removePrefix(label).trim()
            if (p != NOUS && value == "unlimited") out[p] = UsageBalance.Unlimited
            else dollars(value)?.let { out[p] = UsageBalance.Amount(it) }
        }
        return out
    }

    /** Nous's balance from `billing.state`: the credits it can spend; the free tier and a signed-out login have none. */
    fun nousBalance(state: JsonElement): UsageBalance {
        val o = state as? JsonObject ?: return UsageBalance.Unavailable
        if (o.b("free_tier_account") == true) return UsageBalance.Unavailable
        if (o.b("logged_in") == true) {
            val usage = o["usage"] as? JsonObject
            val total = if (usage?.b("available") == true) usage.s("total_spendable_display")?.let(::dollars) else null
            val amount = total ?: o.s("balance_display")?.let(::dollars) ?: o.s("balance_usd")?.let { dollars("$$it") }
            if (amount != null) return UsageBalance.Amount(amount)
        }
        o.s("error")?.trim()?.takeIf { it.isNotEmpty() }?.let { return UsageBalance.Failed(it) }
        return UsageBalance.Unavailable
    }

    /** "$12.34", "$1,234.50"; a debt as Python words it ("$-1.23") turned round ("-$1.23"). Anything else is no amount. */
    fun dollars(text0: String): String? {
        val text = text0.trim()
        if (!Regex("""^(-\$|\$-?)[0-9][0-9,]*(\.[0-9]+)?$""").matches(text)) return null
        val digits = text.replace("-", "").replace("$", "")
        return (if ('-' in text) "-$" else "$") + digits
    }

    /**
     * One row per signed-in provider with no plan, window or limit to show (a name once), the chat's first. `report` is
     * this chat's /usage, `billing` is billing.state (asked only in the main bot's chats).
     */
    fun balanceRows(
        providers: List<CatalogProvider>, blocks: List<UsageBlock>, currentProvider: String,
        report: UsageRead<Map<String, UsageBalance>>, billing: UsageRead<JsonElement>, offline: Boolean,
    ): List<UsageBalanceRow> {
        val shown = blocks.map { it.provider }.toSet()
        val seen = HashSet<String>()
        val reported = (report as? UsageRead.Done)?.value ?: emptyMap()
        val billed = (billing as? UsageRead.Done)?.value?.let(::nousBalance)
        val notStarted = report == UsageRead.NotAsked && !offline
        val ordered = providers.filter { it.matches(currentProvider) } + providers.filter { !it.matches(currentProvider) }
        return ordered.mapNotNull { row ->
            val title = providerTitle(row)
            if (row.authenticated == false || row.slug in shown || row.models.isEmpty() || !seen.add(title)) return@mapNotNull null
            val current = row.matches(currentProvider)
            val reads = ArrayList<UsageBalance>()
            val figure = reported[row.slug]
            if (figure != null) reads += figure
            else if ((current && row.slug in balanceInItsOwnChat) || row.slug == NOUS) reads += waiting(report, offline)
            if (row.slug == NOUS && billing != UsageRead.NotAsked) reads += billed ?: waiting(billing, offline)
            val balance = reads.maxByOrNull(::rank) ?: UsageBalance.Unavailable
            val note = when {
                balance is UsageBalance.Failed -> balance.why
                balance == UsageBalance.Unavailable && !current && row.slug in balanceInItsOwnChat -> BALANCE_ELSEWHERE
                balance == UsageBalance.Unavailable && notStarted &&
                    ((current && row.slug in balanceInItsOwnChat) || (row.slug == NOUS && billed == null)) -> BALANCE_NOT_STARTED
                else -> null
            }
            UsageBalanceRow(row.slug, title, current, balance, note)
        }
    }

    /** The chat's own provider shown as a plan: the balance its /usage gives, a row under the bars. */
    fun blockBalance(block: UsageBlock, report: UsageRead<Map<String, UsageBalance>>): UsageBalance? {
        if (!block.current || block.account != null || block.provider !in balanceInItsOwnChat) return null
        return (report as? UsageRead.Done)?.value?.get(block.provider)
    }

    private fun waiting(read: UsageRead<*>, offline: Boolean): UsageBalance = when (read) {
        UsageRead.NotAsked -> if (offline) UsageBalance.Offline else UsageBalance.Unavailable
        UsageRead.Pending -> if (offline) UsageBalance.Offline else UsageBalance.Checking
        is UsageRead.Done -> UsageBalance.Unavailable
        is UsageRead.Failed -> if (offline) UsageBalance.Offline else UsageBalance.Failed(read.why)
    }

    private fun rank(b: UsageBalance) = when (b) {
        is UsageBalance.Amount, UsageBalance.Unlimited -> 5
        UsageBalance.Checking -> 4
        is UsageBalance.Failed -> 3
        UsageBalance.Offline -> 2
        UsageBalance.Unavailable -> 1
    }
}
