package net.sitekings.hermeshq.models

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import net.sitekings.hermeshq.settings.ProviderPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [ui-prefs-sync] The coordinator against a fake `/api/ui-preferences` store that writes as Hermes' own does
 * (`hermes_cli/ui_preferences.py`: a seed fills only absent keys, null removes, each change bumps the revision).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UiPreferencesSyncTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private class FakeStore(var exists: Boolean = true, val values: MutableMap<String, String> = linkedMapOf(), var status: Int? = null) : UiPreferencesChannel {
        override val channelId = GatewayUiPreferencesChannel.HTTP_CHANNEL
        var revision = if (exists) 1 else 0
        var reads = 0
        var patches = 0
        private fun snap() = UiPreferencesSnapshot(exists, if (exists) "gen-1" else "", revision, values.toMap())
        private fun check() { status?.let { throw UiPreferencesChannelError(GatewayUiPreferencesChannel.mapStatus(it)) } }
        override suspend fun read(): UiPreferencesSnapshot { reads++; check(); return snap() }
        override suspend fun patch(values: Map<String, String?>, seed: Boolean): UiPreferencesSnapshot {
            patches++; check()
            val before = this.values.toMap()
            for ((k, v) in values) when {
                seed -> if (v != null && k !in this.values) this.values[k] = v
                v != null -> this.values[k] = v
                else -> this.values.remove(k)
            }
            if (this.values != before || !exists) { exists = true; revision++ }
            return snap()
        }
        /** Hermes Desktop edits the store directly. */
        fun desktopWrites(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value; revision++ }
    }

    private var serial = 0
    private val catalog = listOf(
        CatalogRow("openai-codex", listOf("gpt-6.1-terra", "gpt-6.2-sol", "gpt-6.2-sol-fast", "gpt-6.2-astra", "gpt-6-luna")),
        CatalogRow("openrouter", listOf("deepseek/deepseek-v4", "qwen/qwen3-coder")),
        CatalogRow("cursor", listOf("composer-2.5", "opus-5.5", "sonnet-5.5")),
    )

    private inner class Device(val store: FakeStore, providers: List<CatalogRow> = catalog) {
        val account = "https://gw${serial++}.example.com|${System.nanoTime()}"
        val prefs = ModelPrefs.get(context, account)
        val providerPrefs = ProviderPrefs(context, account)
        val sync = UiPreferencesSync(account, prefs, providerPrefs, store, UiPreferencesSync.bookkeeping(context), scope, rawProviders = { providers })
            .also { it.debounceMs = 3_600_000 }
    }

    private val favs = UiPreferencesKeys.FAVORITE_MODELS
    private fun list(vararg s: String) = UiPreferencesMerge.encodeStringArray(s.toList())

    @Test fun firstContactAdoptsDesktopsStoreAndOnlyPushesWhatHqAdds() = runBlocking {
        val store = FakeStore(values = linkedMapOf(
            favs to list("openai-codex::gpt-6.1-terra", "openai-codex::gpt-6.2-sol"),
            UiPreferencesKeys.COLLAPSED_PROVIDERS to list("openrouter"),
            UiPreferencesKeys.MODEL_PRESETS to """{"openai-codex::gpt-6.1-terra":{"effort":"high","fast":true,"serviceTier":"priority"}}""",
            UiPreferencesKeys.VISIBLE_MODELS to list("openai-codex::gpt-6.1-terra", "openai-codex::gpt-6.2-sol", "openrouter::", "cursor::composer-2.5"),
            UiPreferencesKeys.KNOWN_MODELS to list("openai-codex::gpt-6.1-terra", "openai-codex::gpt-6.2-sol", "openai-codex::gpt-6.2-astra",
                "openai-codex::gpt-6-luna", "openrouter::deepseek/deepseek-v4", "cursor::composer-2.5", "cursor::opus-5.5", "cursor::sonnet-5.5"),
        ))
        val d = Device(store)
        d.sync.pullNow(force = true)
        assertEquals(true, d.sync.gatewaySupported)
        assertEquals(listOf("openai-codex::gpt-6.1-terra", "openai-codex::gpt-6.2-sol"), d.prefs.favorites)
        assertEquals(setOf("openrouter"), d.prefs.foldedProviders)
        assertEquals(ModelPreset("high", true), d.prefs.allPresets["openai-codex::gpt-6.1-terra"])
        val state = d.providerPrefs.state.value
        assertTrue(state.isOff("openrouter"))
        assertTrue(state.isHidden("cursor", "opus-5.5"))
        assertFalse(state.isHidden("cursor", "composer-2.5"))

        // HQ stars a model and turns OpenRouter back on: one flush writes both to the store.
        d.prefs.toggleFavorite("cursor", "composer-2.5")
        d.providerPrefs.setOff("openrouter", false)
        d.sync.flushNow()
        assertEquals(listOf("openai-codex::gpt-6.1-terra", "openai-codex::gpt-6.2-sol", "cursor::composer-2.5"), UiPreferencesMerge.decodeStringArray(store.values[favs]))
        val vis = UiPreferencesMerge.decodeVisibilitySet(store.values[UiPreferencesKeys.VISIBLE_MODELS])!!
        assertFalse(vis.contains("openrouter::"))
        assertTrue(vis.contains("openrouter::deepseek/deepseek-v4"))
    }

    @Test fun aMissingStoreIsSeededWithHqsFavorites() = runBlocking {
        val store = FakeStore(exists = false)
        val d = Device(store)
        d.prefs.setFavorites(listOf("anthropic::claude-opus-5-5"))
        d.sync.pullNow(force = true)
        assertEquals(list("anthropic::claude-opus-5-5"), store.values[favs])
        assertEquals(1, store.patches)
    }

    @Test fun concurrentUnstarHereAndStarOnDesktopBothSurvive() = runBlocking {
        val store = FakeStore(values = linkedMapOf(favs to list("a::1", "b::2", "c::3")))
        val d = Device(store, providers = emptyList())
        d.sync.pullNow(force = true)
        assertEquals(listOf("a::1", "b::2", "c::3"), d.prefs.favorites)
        // Desktop stars d::4 while this phone unstars b::2.
        store.desktopWrites(favs, list("a::1", "b::2", "c::3", "d::4"))
        d.prefs.toggleFavorite("b", "2")
        d.sync.flushNow()
        assertEquals(listOf("a::1", "c::3", "d::4"), d.prefs.favorites)
        assertEquals(list("a::1", "c::3", "d::4"), store.values[favs])
    }

    @Test fun aRemoteChangeIsAdoptedWithoutBeingEchoedBack() = runBlocking {
        val store = FakeStore(values = linkedMapOf(favs to list("a::1")))
        val d = Device(store, providers = emptyList())
        d.sync.pullNow(force = true)
        val patchesBefore = store.patches
        store.desktopWrites(favs, list("a::1", "z::9"))
        d.sync.pullNow(force = true)
        assertEquals(listOf("a::1", "z::9"), d.prefs.favorites)
        assertEquals(patchesBefore, store.patches)
        // Desktop clears its stars: HQ follows.
        store.desktopWrites(favs, null)
        d.sync.pullNow(force = true)
        assertEquals(emptyList<String>(), d.prefs.favorites)
    }

    @Test fun anOlderGatewayIsProbedOnceThenLeftAlone() = runBlocking {
        val store = FakeStore(status = 404)
        val d = Device(store)
        d.sync.pullNow(force = true)
        d.sync.pullNow(force = true)
        d.prefs.toggleFavorite("x", "y")
        d.sync.flushNow()
        assertEquals(false, d.sync.gatewaySupported)
        assertEquals(1, store.reads)
        assertEquals(0, store.patches)
    }

    @Test fun aBusyStoreKeepsTheChangeForTheNextTry() = runBlocking {
        val store = FakeStore(values = linkedMapOf(favs to list("a::1")))
        val d = Device(store, providers = emptyList())
        d.sync.pullNow(force = true)
        store.status = 503
        d.prefs.toggleFavorite("b", "2")
        d.sync.flushNow()
        assertEquals(list("a::1"), store.values[favs])
        store.status = null
        d.sync.pullNow(force = true)   // the pending push goes with the next pull
        assertEquals(list("a::1", "b::2"), store.values[favs])
    }

    @Test fun eachAccountKeepsItsOwnBookkeepingAndForgetClearsIt() = runBlocking {
        val store = FakeStore(values = linkedMapOf(favs to list("a::1")))
        val d = Device(store, providers = emptyList())
        d.sync.pullNow(force = true)
        assertTrue(d.sync.loadState(GatewayUiPreferencesChannel.HTTP_CHANNEL).hasContacted)
        UiPreferencesSync.forget(context, d.account)
        assertFalse(d.sync.loadState(GatewayUiPreferencesChannel.HTTP_CHANNEL).hasContacted)
        ModelPrefs.forget(context, d.account)
        assertEquals(emptyList<String>(), d.prefs.favorites)
        d.sync.stop()
    }
}
