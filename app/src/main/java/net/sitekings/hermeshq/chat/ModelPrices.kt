package net.sitekings.hermeshq.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.HermesJson
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/*
 * ⋯ › Model Prices (upstream HermesKit/Chat/ModelPrices.swift): what each model of the signed-in providers costs per
 * million tokens. The gateway's own prices first (`model.options` rows' `pricing`); a provider it has none for takes
 * models.dev's list prices (the catalog Hermes itself bills direct providers by). Subscriptions say "Included".
 */

data class PriceRow(val id: String, val model: String, val name: String, val detail: String, val priced: Boolean, val current: Boolean)

data class PriceSection(val id: String, val title: String, val rows: List<PriceRow>, val footer: String?)

object ModelPricesModel {
    const val PER_MILLION = "Per million tokens."
    const val NO_PRICE = "No price listed"
    const val INCLUDED = "Included"
    const val FALLBACK_FAILED = "Couldn’t reach models.dev for list prices."

    /** Plans paid by subscription, not by the token: their models say "Included". */
    fun isSubscription(slug: String): Boolean {
        val s = slug.lowercase()
        return s == "openai-codex" || s == "copilot" || s == "copilot-acp" || s.endsWith("-oauth") || s.startsWith("claude-subscription") ||
            s == "claude-code" || s == "moa"
    }

    /** The sections, the chat's provider first; `fallback` fills providers the gateway has no prices for. */
    fun sections(
        providers: List<CatalogProvider>, fallback: ModelsDevPrices?, fallbackFailed: Boolean = false, query: String = "",
        current: Pair<String, String>?,
    ): List<PriceSection> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val out = ArrayList<PriceSection>()
        for (row in providers) {
            if (row.authenticated == false || row.models.isEmpty()) continue
            val title = UsageLimitsModel.providerTitle(row)
            val subscription = isSubscription(row.slug) || row.plan != null
            val listed = if (!subscription && row.pricing.isEmpty()) fallback?.prices(row.slug, row.models) ?: emptyMap() else emptyMap()
            val twins = HashMap<String, Int>()
            val rows = ArrayList<PriceRow>()
            for (id in row.models) {
                val name = ModelNames.displayName(id)
                if (words.isNotEmpty()) {
                    val text = "$id $name $title ${row.slug}".lowercase()
                    if (!words.all { it in text }) continue
                }
                val price = row.pricing[id] ?: listed[id]
                val detail = if (subscription) INCLUDED else if (price?.known == true) price.line else NO_PRICE
                val isCurrent = current?.let { it.first == id && row.matches(it.second) } ?: false
                val priceRow = PriceRow("${row.slug}::$id", id, name.ifEmpty { id }, detail, subscription || price?.known == true, isCurrent)
                val keys = listOf("id:$id", "name:" + priceRow.name.lowercase())
                val twin = keys.firstNotNullOfOrNull { twins[it] }
                if (twin != null) {
                    // The chat's model wins its name's place, then a priced row over an unpriced one.
                    val held = rows[twin]
                    if ((isCurrent && !held.current) || (!held.current && priceRow.priced && !held.priced)) rows[twin] = priceRow
                } else {
                    keys.forEach { twins[it] = rows.size }
                    rows += priceRow
                }
            }
            if (rows.isEmpty()) continue
            val footer = when {
                subscription -> if (row.plan != null) "Included in your plan’s allowance (see Usage & Limits)." else "Included with your subscription."
                row.pricing.isNotEmpty() -> PER_MILLION
                listed.isNotEmpty() -> "$PER_MILLION List prices from models.dev."
                row.pricingPending -> "Prices are still loading on the computer running Hermes."
                fallbackFailed && fallback == null && ModelsDevPrices.catalogId(row.slug) != null -> FALLBACK_FAILED
                else -> null
            }
            out += PriceSection(row.slug, title, rows, footer)
        }
        if (current == null) return out
        val mine = providers.firstOrNull { it.matches(current.second) }?.slug
        return out.filter { it.id == mine } + out.filter { it.id != mine }
    }

    /** Providers whose prices only models.dev knows (so the page asks it). */
    fun needsFallback(providers: List<CatalogProvider>) = providers.any { row ->
        row.authenticated != false && row.models.isNotEmpty() && row.pricing.isEmpty() && row.plan == null &&
            !isSubscription(row.slug) && ModelsDevPrices.catalogId(row.slug) != null
    }

    /** The gateway warms its prices in the background: a provider it prices with none yet is asked once more. */
    fun worthAskingAgain(providers: List<CatalogProvider>) = providers.any { row ->
        row.authenticated != false && row.pricing.isEmpty() && row.plan == null &&
            (row.pricingPending || row.slug == "openrouter" || row.slug == "nous" || row.slug.startsWith("custom"))
    }

    /** The ⋯ row's subtitle: the chat's model's price ("$5.00 in · $25.00 out"), "Included", or null. */
    fun menuSubtitle(providers: List<CatalogProvider>?, model: String, provider: String, fallback: ModelsDevPrices? = null): String? {
        val row = providers?.firstOrNull { it.matches(provider) } ?: return null
        if (isSubscription(row.slug) || row.plan != null) return INCLUDED
        val listed = if (row.pricing.isEmpty()) fallback?.prices(row.slug, listOf(model))?.get(model) else null
        val price = (row.pricing[model] ?: listed)?.takeIf { it.known } ?: return null
        if (price.free) return "Free"
        return listOfNotNull(price.input.takeIf { it.isNotEmpty() }?.let { "$it in" }, price.output.takeIf { it.isNotEmpty() }?.let { "$it out" }).joinToString(" · ")
    }
}

/** models.dev's list prices reduced to what the page reads: per provider, per model, dollars per million tokens. */
class ModelsDevPrices(val costs: Map<String, Map<String, Cost>>) {
    data class Cost(val input: Double?, val output: Double?, val cacheRead: Double?)

    fun prices(slug: String, models: List<String>): Map<String, ModelPrice> {
        val table = table(slug) ?: return emptyMap()
        val out = HashMap<String, ModelPrice>()
        for (model in models) {
            val cost = entry(table, model) ?: continue
            val price = ModelPrice.perMillion(cost.input, cost.output, cost.cacheRead)
            if (price.known) out[model] = price
        }
        return out
    }

    private fun table(slug: String): Map<String, Cost>? {
        val id = catalogId(slug) ?: return null
        return costs[id]?.mapKeys { it.key.lowercase() }
    }

    /** The id as is, then without a vendor prefix, then without a context suffix ("claude-opus-5-5[1m]"). */
    private fun entry(lower: Map<String, Cost>, model: String): Cost? {
        val bare = model.substringAfterLast('/')
        val noSuffix = bare.replace(Regex("""\[[^\]]*]$"""), "")
        return listOf(model, bare, noSuffix).firstNotNullOfOrNull { lower[it.lowercase()] }
    }

    /** The reduced catalog as stored on the device (a few hundred KB, not the multi-MB file). */
    fun encoded(): String = buildJsonObject {
        for ((p, models) in costs) put(p, buildJsonObject {
            for ((m, c) in models) put(m, buildJsonObject { c.input?.let { put("input", it) }; c.output?.let { put("output", it) }; c.cacheRead?.let { put("cache_read", it) } })
        })
    }.toString()

    companion object {
        /** Hermes's provider ids as models.dev names them (H:agent/models_dev.py `PROVIDER_TO_MODELS_DEV`). */
        val catalogIds = mapOf(
            "openrouter" to "openrouter", "novita" to "novita-ai", "anthropic" to "anthropic", "openai" to "openai", "openai-api" to "openai",
            "zai" to "zai", "kimi" to "kimi-for-coding", "kimi-coding" to "kimi-for-coding", "moonshot" to "kimi-for-coding",
            "stepfun" to "stepfun", "kimi-coding-cn" to "kimi-for-coding", "minimax" to "minimax", "minimax-cn" to "minimax-cn",
            "deepseek" to "deepseek", "alibaba" to "alibaba", "ai-gateway" to "vercel", "opencode-zen" to "opencode",
            "opencode-go" to "opencode-go", "kilocode" to "kilo", "fireworks" to "fireworks-ai", "huggingface" to "huggingface",
            "gemini" to "google", "google" to "google", "xai" to "xai", "xiaomi" to "xiaomi", "nvidia" to "nvidia", "meta-ai" to "meta",
            "meta" to "meta", "groq" to "groq", "mistral" to "mistral", "togetherai" to "togetherai", "together" to "togetherai",
            "perplexity" to "perplexity", "cohere" to "cohere", "ollama-cloud" to "ollama-cloud",
        )

        fun catalogId(slug: String) = catalogIds[slug.lowercase()]

        private fun num(o: JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }

        /** The catalog file as models.dev serves it (`{provider: {models: {id: {cost: {...}}}}}`); null when it isn't one. */
        fun parseCatalog(text: String): ModelsDevPrices? {
            val root = runCatching { HermesJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
            val costs = HashMap<String, Map<String, Cost>>()
            for ((id, provider) in root) {
                val models = ((provider as? JsonObject)?.get("models") as? JsonObject) ?: continue
                val table = HashMap<String, Cost>()
                for ((model, v) in models) {
                    val cost = (v as? JsonObject)?.get("cost") as? JsonObject
                    val c = Cost(num(cost, "input"), num(cost, "output"), num(cost, "cache_read"))
                    if (c.input != null || c.output != null) table[model] = c
                }
                if (table.isNotEmpty()) costs[id] = table
            }
            return if (costs.isEmpty()) null else ModelsDevPrices(costs)
        }

        fun decodeStored(text: String): ModelsDevPrices? {
            val root = runCatching { HermesJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
            val costs = root.mapValues { (_, v) ->
                (v as? JsonObject)?.mapValues { (_, c) -> (c as? JsonObject).let { Cost(num(it, "input"), num(it, "output"), num(it, "cache_read")) } } ?: emptyMap()
            }
            return if (costs.isEmpty()) null else ModelsDevPrices(costs)
        }
    }
}

/** The device's copy of models.dev's prices: kept a day in the cache folder (reduced), fetched when missing or old; an old copy answers when a fetch fails. */
object ModelsDevCache {
    private const val URL = "https://models.dev/api.json"
    private const val FRESH_FOR_MS = 24 * 3_600_000L
    private val lock = Mutex()
    @Volatile private var memory: Pair<ModelsDevPrices, Long>? = null

    private fun file(cacheDir: File) = File(cacheDir, "models-dev-prices.json")

    /** What the device has now (memory, else the file), with no network. */
    fun stored(cacheDir: File): ModelsDevPrices? {
        memory?.let { return it.first }
        val f = file(cacheDir)
        val prices = runCatching { if (f.exists()) ModelsDevPrices.decodeStored(f.readText()) else null }.getOrNull() ?: return null
        memory = prices to f.lastModified()
        return prices
    }

    /** The prices, fetched when there are none or they are a day old; null when none could be had. */
    suspend fun load(cacheDir: File, client: OkHttpClient): ModelsDevPrices? = lock.withLock {
        val old = stored(cacheDir)
        memory?.let { if (System.currentTimeMillis() - it.second < FRESH_FOR_MS) return it.first }
        val fresh = withContext(Dispatchers.IO) {
            try {
                client.newBuilder().callTimeout(30, TimeUnit.SECONDS).build().newCall(Request.Builder().url(URL).build()).execute().use { r ->
                    if (r.code != 200) null else r.body?.string()?.let(ModelsDevPrices::parseCatalog)
                }?.also { p -> runCatching { file(cacheDir).writeText(p.encoded()) } }
            } catch (e: java.io.IOException) {
                null // offline or models.dev down: the old copy answers
            }
        }
        if (fresh != null) memory = fresh to System.currentTimeMillis()
        fresh ?: old
    }
}
