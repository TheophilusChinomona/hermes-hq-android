package net.sitekings.hermeshq.chat

import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.demo.DemoUsage
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Ported from the iOS UsageLimitsTests / ModelPricesTests vectors. */
class UsageLimitsTest {
    private val now = Instant.parse("2026-10-30T12:00:00Z").toEpochMilli()
    private fun catalog(json: String) = CatalogProvider.list(HermesJson.parseToJsonElement(json))

    @Test fun untilWords() {
        assertEquals("soon", UsageDates.until(now - 1, now))
        assertEquals("in 5m", UsageDates.until(now + 5 * 60_000, now))
        assertEquals("in 2h 14m", UsageDates.until(now + (2 * 60 + 14) * 60_000L, now))
        assertEquals("in 6d 3h", UsageDates.until(now + (6 * 24 + 3) * 3_600_000L, now))
        assertEquals("in 1d", UsageDates.until(now + 24 * 3_600_000L, now))
        assertEquals(Instant.parse("2026-10-30T17:46:00Z").toEpochMilli(), UsageDates.parse("2026-10-30T17:46:00+00:00"))
        assertEquals(Instant.parse("2026-10-30T17:46:00.5Z").toEpochMilli(), UsageDates.parse("2026-10-30T17:46:00.500000+00:00"))
        assertNull(UsageDates.parse("soon"))
    }

    @Test fun blocksFromWindowsPlansPoolsAndLimits() {
        val rows = catalog("""{"providers":[
          {"slug":"openrouter","name":"OpenRouter","models":["a"],"authenticated":true,"limit":{"scope":"model","resets_at":"2026-10-30T14:00:00+00:00","models":{"a":{},"b":{}}}},
          {"slug":"anthropic","name":"Anthropic (Claude)","models":["m"],"authenticated":true,"usage":{"windows":[
             {"label":"Current session","used_percent":40,"resets_at":"2026-10-30T13:00:00+00:00"},
             {"label":"Current week","used_percent":14,"resets_at":"2026-10-29T00:00:00+00:00"}]}},
          {"slug":"nous","name":"Nous Portal","models":["n"],"plan_usage":{"kind":"usage_window","plan":"Plus","paused_reason":"Paused for billing","gauges":[{"label":"week","left_fraction":0.08,"resets_at_ms":${now + 86_400_000}}]}},
          {"slug":"openai-codex","name":"","models":["c"],"usage":{"accounts":[{"id":"x","label":"","state":"unknown"},{"id":"y","label":"Work","state":"limited","resets_at":"2026-10-30T15:00:00+00:00"},{"id":"z","state":"unavailable"}]}},
          {"slug":"gone","name":"Gone","models":["g"],"authenticated":false,"usage":{"windows":[{"label":"Weekly","used_percent":1}]}}]}""")
        val blocks = UsageLimitsModel.blocks(rows, "anthropic", now)
        assertEquals(listOf("anthropic", "openrouter", "nous.plan", "openai-codex.x", "openai-codex.y", "openai-codex.z"), blocks.map { it.id })
        val claude = blocks[0]
        assertTrue(claude.current)
        assertEquals("Anthropic", claude.title)
        assertEquals("60% left", claude.gauges[0].leftText)
        assertEquals("resets in 1h", claude.gauges[0].reset)
        assertEquals(1.0, claude.gauges[1].left, 0.0) // its reset passed: refilled
        assertEquals("refilled", claude.gauges[1].reset)
        assertEquals(listOf("2 models rate limited · back in 2h"), blocks[1].notes)
        assertEquals("This Week", blocks[2].gauges[0].title)
        assertEquals("Plus", blocks[2].account)
        assertEquals(listOf("Paused for billing"), blocks[2].notes)
        assertTrue(blocks[2].gauges[0].low)
        assertEquals("OpenAI Codex", blocks[3].title)
        assertEquals("Account 1", blocks[3].account)
        assertEquals(listOf(UsageLimitsModel.NOT_REPORTED), blocks[3].notes)
        assertEquals(listOf("Used up · resets in 3h"), blocks[4].notes)
        assertEquals(listOf("Signed out"), blocks[5].notes)
        assertEquals("Current session · 60% left", UsageLimitsModel.menuSubtitle(rows, "anthropic", now))
        assertEquals("Current session", UsageLimitsModel.headline(blocks)!!.second.title)
        assertTrue(UsageLimitsModel.worthAskingAgain(rows))
    }

    @Test fun paceWarnsOnlyOnAClearMiss() {
        val week = 7 * 86_400_000L
        // Half the week gone, 80% used: runs out well before it resets.
        val (elapsed, pace) = UsageLimitsModel.pace(0.2, now + week / 2, week, now)
        assertEquals(0.5, elapsed!!, 0.001)
        assertTrue(pace is UsagePace.RunsOut)
        assertEquals(UsagePace.Steady, UsageLimitsModel.pace(0.6, now + week / 2, week, now).second)
        // Too early to say.
        assertEquals(UsagePace.Steady, UsageLimitsModel.pace(0.5, now + week - 60_000, week, now).second)
        assertEquals(UsagePace.UsedUp, UsageLimitsModel.pace(0.0, null, null, now).second)
        assertNull(UsageLimitsModel.pace(0.5, now + 3_600_000, null, now).second)
        assertEquals(5 * 3_600_000L, UsageLimitsModel.windowLength("Current session"))
        assertNull(UsageLimitsModel.windowLength("API key quota"))
    }

    @Test fun balances() {
        val report = UsageLimitsModel.reportedBalances("📈 Account limits\n**Provider:** openrouter\nCredits balance: $12.34\n\nProvider: nous\nTotal usable: $-1.50\nProvider: openai-codex (Plus)\nCredits balance: unlimited")
        assertEquals(mapOf("openrouter" to UsageBalance.Amount("$12.34"), "nous" to UsageBalance.Amount("-$1.50"), "openai-codex" to UsageBalance.Unlimited), report)
        assertEquals("$1,234.50", UsageLimitsModel.dollars("$1,234.50"))
        assertNull(UsageLimitsModel.dollars("\$nan"))
        fun nous(json: String) = UsageLimitsModel.nousBalance(HermesJson.parseToJsonElement(json))
        assertEquals(UsageBalance.Amount("$7.50"), nous("""{"logged_in":true,"usage":{"available":true,"total_spendable_display":"$7.50"},"balance_display":"$2.00"}"""))
        assertEquals(UsageBalance.Amount("$2.00"), nous("""{"logged_in":true,"balance_display":"$2.00"}"""))
        assertEquals(UsageBalance.Unavailable, nous("""{"free_tier_account":true,"logged_in":true,"balance_display":"$2.00"}"""))
        assertEquals(UsageBalance.Failed("portal down"), nous("""{"logged_in":true,"error":" portal down "}"""))

        val rows = catalog("""{"providers":[
          {"slug":"anthropic","name":"Anthropic","models":["m"]},
          {"slug":"openrouter","name":"OpenRouter","models":["a"]},
          {"slug":"nous","name":"Nous Portal","models":["n"]},
          {"slug":"empty","name":"Empty","models":[]}]}""")
        val shown = UsageLimitsModel.balanceRows(rows, emptyList(), "openrouter", UsageRead.Done(mapOf("openrouter" to UsageBalance.Amount("$18.40"))), UsageRead.Pending, offline = false)
        assertEquals(listOf("openrouter", "anthropic", "nous"), shown.map { it.provider })
        assertEquals("OpenRouter · This Chat", shown[0].label)
        assertEquals("$18.40", shown[0].value)
        assertTrue(shown[1].quiet)
        assertEquals("Checking…", shown[2].value)
        val notStarted = UsageLimitsModel.balanceRows(rows, emptyList(), "openrouter", UsageRead.NotAsked, UsageRead.NotAsked, offline = false)
        assertEquals(UsageLimitsModel.BALANCE_NOT_STARTED, notStarted[0].note)
        assertFalse(notStarted[0].quiet)
        val elsewhere = UsageLimitsModel.balanceRows(rows, emptyList(), "anthropic", UsageRead.Done(emptyMap()), UsageRead.NotAsked, offline = false)
        assertEquals(UsageLimitsModel.BALANCE_ELSEWHERE, elsewhere.first { it.provider == "openrouter" }.note)
        assertEquals(listOf("Balance: $3.10"), UsageLimitsModel.creditLines(HermesJson.parseToJsonElement("""{"credits_lines":["  Balance: $3.10 ","────",""]}""")))
    }

    @Test fun pricesSectionsAndSubtitles() {
        assertEquals("$3.00", ModelPrice.format(3.0))
        assertEquals("$0.0042", ModelPrice.format(0.0042))
        assertEquals("free", ModelPrice.format(0.0))
        assertEquals("$3.00 in · $15.00 out · $0.30 cached", ModelPrice.perMillion(3.0, 15.0, 0.3).line)
        assertEquals("Free", ModelPrice.perMillion(0.0, 0.0, null).line)
        val rows = catalog("""{"providers":[
          {"slug":"openrouter","name":"OpenRouter","models":["x/a","x/b"],"pricing":{"x/a":{"input":"$1.00","output":"$2.00"}}},
          {"slug":"anthropic","name":"Anthropic","models":["claude-opus-5-5[1m]","claude-opus-5-5"]},
          {"slug":"openai-codex","name":"Codex","models":["gpt-5.5"]},
          {"slug":"nous","name":"Nous","models":["h"],"pricing_pending":true},
          {"slug":"off","name":"Off","models":["o"],"authenticated":false}]}""")
        assertTrue(ModelPricesModel.needsFallback(rows))
        val dev = ModelsDevPrices.parseCatalog("""{"anthropic":{"models":{"claude-opus-5-5":{"cost":{"input":5,"output":25,"cache_read":0.5}}}},"x":{"models":{}}}""")!!
        val sections = ModelPricesModel.sections(rows, dev, current = "claude-opus-5-5" to "anthropic")
        assertEquals(listOf("anthropic", "openrouter", "openai-codex", "nous"), sections.map { it.id })
        assertEquals("$5.00 in · $25.00 out · $0.50 cached", sections[0].rows.first().detail)
        assertEquals("${ModelPricesModel.PER_MILLION} List prices from models.dev.", sections[0].footer)
        assertEquals(listOf("$1.00 in · $2.00 out", ModelPricesModel.NO_PRICE), sections[1].rows.map { it.detail })
        assertEquals(ModelPricesModel.INCLUDED, sections[2].rows.single().detail)
        assertEquals("Prices are still loading on the computer running Hermes.", sections[3].footer)
        assertEquals(listOf("openrouter"), ModelPricesModel.sections(rows, dev, query = "x/a", current = null).map { it.id })
        assertEquals(ModelPricesModel.FALLBACK_FAILED, ModelPricesModel.sections(rows, null, fallbackFailed = true, current = null).first { it.id == "anthropic" }.footer)
        assertEquals("$1.00 in · $2.00 out", ModelPricesModel.menuSubtitle(rows, "x/a", "openrouter"))
        assertEquals(ModelPricesModel.INCLUDED, ModelPricesModel.menuSubtitle(rows, "gpt-5.5", "openai-codex"))
        assertNull(ModelPricesModel.menuSubtitle(rows, "x/b", "openrouter"))
        // The stored copy reads back.
        assertEquals(dev.costs, ModelsDevPrices.decodeStored(dev.encoded())!!.costs)
    }

    @Test fun demoCatalogShowsPlansAndPrices() {
        val base = HermesJson.parseToJsonElement(net.sitekings.hermeshq.demo.DemoState.MODEL_OPTIONS) as kotlinx.serialization.json.JsonObject
        val rows = CatalogProvider.list(DemoUsage.modelOptions(base, now))
        val blocks = UsageLimitsModel.blocks(rows, "anthropic", now)
        assertEquals(listOf("anthropic", "openrouter"), blocks.map { it.id })
        assertEquals("Current week · 29% left", UsageLimitsModel.menuSubtitle(rows, "anthropic", now))
        assertFalse(ModelPricesModel.needsFallback(rows))
        assertEquals(JsonPrimitive("$18.40").content, UsageLimitsModel.reportedBalances((DemoUsage.usageReport()["output"] as JsonPrimitive).content)["openrouter"]!!.let { (it as UsageBalance.Amount).text })
    }
}
