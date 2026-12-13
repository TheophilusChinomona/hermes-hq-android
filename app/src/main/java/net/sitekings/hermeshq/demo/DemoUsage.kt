package net.sitekings.hermeshq.demo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneOffset

/** Invented plan windows, prices and balances so ⋯ › Usage & Limits and Model Prices look alive in demo mode. */
internal object DemoUsage {
    private fun iso(ms: Long) = Instant.ofEpochMilli(ms).atOffset(ZoneOffset.UTC).toString()

    private fun price(input: String, output: String, cache: String? = null) = buildJsonObject {
        put("input", input); put("output", output); cache?.let { put("cache", it) }
    }

    /** The catalog with each signed-in provider's usage, limit and prices; reset times move with the clock. */
    fun modelOptions(base: JsonObject, now: Long): JsonObject {
        val rows = (base["providers"] as? JsonArray).orEmpty().map { row ->
            val o = row as JsonObject
            when ((o["slug"] as? JsonPrimitive)?.content) {
                "anthropic" -> JsonObject(o + mapOf(
                    "usage" to buildJsonObject {
                        put("windows", buildJsonArray {
                            add(buildJsonObject { put("label", "Current session"); put("used_percent", 38.0); put("resets_at", iso(now + (2 * 60 + 10) * 60_000L)) })
                            add(buildJsonObject { put("label", "Current week"); put("used_percent", 71.0); put("resets_at", iso(now + (3 * 24 + 4) * 3_600_000L)) })
                        })
                    },
                    "pricing" to buildJsonObject {
                        put("claude-sonnet-4.5", price("$3.00", "$15.00", "$0.30"))
                        put("claude-opus-4.5", price("$5.00", "$25.00", "$0.50"))
                        put("claude-haiku-4.5", price("$1.00", "$5.00", "$0.10"))
                    },
                ))
                "openrouter" -> JsonObject(o + mapOf(
                    "pricing" to buildJsonObject {
                        put("deepseek/deepseek-v3.2", price("$0.27", "$0.40"))
                        put("qwen/qwen3-coder", price("$0.22", "$0.95"))
                        put("x-ai/grok-4", price("$3.00", "$15.00", "$0.75"))
                    },
                    "limit" to buildJsonObject {
                        put("scope", "model"); put("resets_at", iso(now + 25 * 60_000L))
                        put("models", buildJsonObject { put("x-ai/grok-4", buildJsonObject { put("reason", "rate_limit") }) })
                    },
                ))
                else -> o
            }
        }
        return JsonObject(base + ("providers" to JsonArray(rows)))
    }

    fun sessionUsage() = buildJsonObject {
        put("calls", 3); put("input", 1_240); put("output", 386); put("total", 1_626)
        put("prompt", 18_400); put("context_used", 24_600); put("context_max", 200_000); put("cost_usd", 0.0412)
    }

    /** Signed out of Nous: no balance, no error. */
    fun billingState() = buildJsonObject { put("logged_in", false); put("free_tier_account", false) }

    fun usageReport() = buildJsonObject {
        put("output", "📈 Account limits\nProvider: openrouter\nCredits balance: $18.40\n")
    }
}
