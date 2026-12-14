package net.sitekings.hermeshq.models

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.pages.jobs.CronJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Vectors from upstream `Tests/Pages/TileModelsTests.swift`. */
class TileModelsTest {
    private val sonnet = TileModelPick.of("anthropic", "claude-sonnet-5")
    private val opus = TileModelPick.of("anthropic", "claude-opus-5-5")
    private val astra = TileModelPick.of("openai", "gpt-6.2-astra")
    private val haiku = TileModelPick.of("anthropic", "claude-haiku-5-5")

    private fun job(model: String? = null, provider: String? = null, prompt: String? = "Update ~/dashboards/x.html", script: String? = null,
                    noAgent: Boolean = false, fallback: List<TileModelPick>? = null) =
        CronJob(id = "j1", profile = "otto", prompt = prompt, script = script, noAgent = noAgent, model = model, provider = provider,
            fallbackProviders = fallback?.let { f -> JsonArray(f.map { it.json }) })

    private fun pinned(p: TileModelPick, fallback: List<TileModelPick>? = null) = job(p.model, p.provider, fallback = fallback)

    @Test fun scriptJobsAreNeverTouched() {
        for (script in listOf(job(noAgent = true), job(prompt = "  ", script = "~/dashboards/x.refresh.py"))) {
            assertTrue(TileModels.isScriptOnly(script))
            assertNull(TileModels.desired(script, astra, sonnet, opus, null))
        }
        assertFalse(TileModels.isScriptOnly(job(script = "~/collect.py")))
    }

    @Test fun nothingPickedLeavesEveryJobAlone() {
        assertNull(TileModels.desired(job(), null, null, null, null))
        assertNull(TileModels.desired(pinned(sonnet), null, null, null, null))
        assertNull(TileModels.desired(job(), null, null, opus, null))
    }

    @Test fun aDefaultPinsAnUnpinnedJobAndItsFallbackGoesWithIt() {
        val plan = TileModels.desired(job(), null, sonnet, null, null)!!
        assertEquals(sonnet, plan.pin)
        assertEquals(TileModels.Fallback.Leave, plan.fallback)
        assertEquals(TileModelApplied(sonnet, null), plan.record)
        assertEquals(mapOf("model" to JsonPrimitive("claude-sonnet-5"), "provider" to JsonPrimitive("anthropic")), plan.updates.toMap())
        val withFallback = TileModels.desired(job(), null, sonnet, opus, null)!!
        assertEquals(TileModels.Fallback.Set(opus), withFallback.fallback)
        assertEquals(JsonArray(listOf(opus.json)), withFallback.updates["fallback_providers"])
    }

    @Test fun aJobAlreadyRightGetsNoWriteAndANewFallbackIsSentOnce() {
        assertNull(TileModels.desired(pinned(sonnet), null, sonnet, null, TileModelApplied(sonnet, null)))
        val both = TileModelApplied(sonnet, opus)
        assertNull(TileModels.desired(pinned(sonnet, listOf(opus)), null, sonnet, opus, both))
        assertNull(TileModels.desired(pinned(sonnet), null, sonnet, opus, both))
        val plan = TileModels.desired(pinned(sonnet), null, sonnet, opus, TileModelApplied(sonnet, null))!!
        assertEquals(TileModels.Fallback.Set(opus), plan.fallback)
        assertNull(TileModels.desired(pinned(sonnet, listOf(opus)), null, sonnet, opus, plan.record))
        assertEquals(TileModels.Fallback.Set(opus), TileModels.desired(pinned(sonnet, listOf(haiku)), null, sonnet, opus, plan.record)!!.fallback)
    }

    @Test fun backToEachBotsOwnTakesOnlyTheAppsPinAndFallback() {
        val plan = TileModels.desired(pinned(sonnet), null, null, null, TileModelApplied(sonnet, null))!!
        assertNull(plan.pin); assertNull(plan.record)
        assertEquals(mapOf("model" to JsonNull, "provider" to JsonNull), plan.updates.toMap())
        assertNull(TileModels.desired(pinned(sonnet), null, null, null, null))
        val unpin = TileModels.desired(pinned(sonnet, listOf(opus)), null, null, null, TileModelApplied(sonnet, opus))!!
        assertEquals(TileModels.Fallback.Clear, unpin.fallback)
        assertEquals(JsonNull, unpin.updates["fallback_providers"])
        val keepPin = TileModels.desired(pinned(sonnet, listOf(opus)), null, sonnet, null, TileModelApplied(sonnet, opus))!!
        assertEquals(TileModels.Fallback.Clear, keepPin.fallback)
        assertNull(TileModels.desired(pinned(sonnet, listOf(haiku)), null, sonnet, null, TileModelApplied(sonnet, opus)))
    }

    @Test fun aHandPinIsKeptUnlessTheTileHasItsOwn() {
        assertNull(TileModels.desired(pinned(opus), null, sonnet, opus, null))
        val applied = TileModelApplied(sonnet, null)
        assertNull(TileModels.desired(pinned(haiku), null, sonnet, null, applied))
        assertFalse(TileModels.isAppPin(pinned(haiku), applied))
        assertEquals(astra, TileModels.desired(pinned(haiku), astra, sonnet, null, null)!!.pin)
        assertEquals(astra, TileModels.desired(pinned(sonnet), null, astra, null, applied)!!.pin)
    }

    @Test fun aMissingProviderMatchesAnyAndShortListOrders() {
        assertTrue(TileModelPick.of("", "claude-sonnet-5").same(sonnet))
        assertEquals(listOf(TileModelPick.of("anthropic", "x"), TileModelPick.of("", "y")), TileModelPick.list(JsonArray(listOf(JsonPrimitive("anthropic:x"), JsonPrimitive("y")))))
        val list = TileModels.shortList(listOf("anthropic::claude-opus-5-5", "openai::gpt-6.2-astra"), listOf(sonnet, opus), listOf(haiku), keep = astra)
        assertEquals(listOf(astra, opus, sonnet), list)
        assertEquals(listOf(haiku), TileModels.shortList(emptyList(), emptyList(), listOf(haiku), keep = null))
        assertNotNull(TileModels.footer(sonnet, null))
        assertEquals("1 tile’s job changed.", TileModels.appliedWords(1, emptyList()))
        assertEquals("Couldn’t change 2 tiles: busy 1 other tile was changed.", TileModels.appliedWords(1, listOf("busy", "busy")))
    }

    @Test fun withNothingStarredTheBotsCatalogFillsTheTileList() {
        val providers = net.sitekings.hermeshq.settings.ProviderOption.list(net.sitekings.hermeshq.net.HermesJson.parseToJsonElement("""
            {"providers":[{"slug":"openai","name":"OpenAI","models":[],"authenticated":false},
              {"slug":"openrouter","name":"OpenRouter","models":["a","b","c","d","e","f","g","h"],"authenticated":true},
              {"slug":"anthropic","name":"Anthropic","models":["m1","m2"],"authenticated":true,"is_current":true}]}
        """))
        // The bot's current provider first, its first models (six at most), skipping a provider that isn't ready.
        assertEquals(listOf("m1", "m2"), TileModels.catalogPicks(providers).map { it.model })
        assertEquals("anthropic", TileModels.catalogPicks(providers).first().provider)
        assertEquals(listOf("a", "b", "c", "d", "e", "f"), TileModels.catalogPicks(providers.filterNot { it.slug == "anthropic" }).map { it.model })
        assertTrue(TileModels.catalogPicks(emptyList()).isEmpty())
        // As the list: nothing starred or recent, so the catalog shows; with a pick of its own that stays first.
        assertEquals(listOf("m1", "m2"), TileModels.shortList(emptyList(), emptyList(), TileModels.catalogPicks(providers), null).map { it.model })
    }

    @Test fun theCatalogFallbackIsKeptTenMinutesAndFailsToNothing() = kotlinx.coroutines.runBlocking {
        TileModelSync.reset()
        var reads = 0
        val read: suspend () -> List<net.sitekings.hermeshq.settings.ProviderOption> = {
            reads++
            listOf(net.sitekings.hermeshq.settings.ProviderOption("anthropic", "Anthropic", listOf("m1"), true, null, null))
        }
        assertEquals(listOf("m1"), TileModelSync.catalogFallback("acct", "default", now = 0, read = read).map { it.model })
        TileModelSync.catalogFallback("acct", "default", now = 599_000, read = read)
        assertEquals(1, reads)
        TileModelSync.catalogFallback("acct", "default", now = 601_000, read = read)
        assertEquals(2, reads)
        TileModelSync.catalogFallback("acct", "other-bot", now = 601_000, read = read)
        assertEquals(3, reads)
        assertTrue(TileModelSync.catalogFallback("acct2", "default", now = 0) { throw java.io.IOException("offline") }.isEmpty())
        TileModelSync.reset()
    }
}
