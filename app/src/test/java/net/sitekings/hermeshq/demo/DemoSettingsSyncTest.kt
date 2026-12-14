package net.sitekings.hermeshq.demo

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.models.TileModelPick
import net.sitekings.hermeshq.models.TileModelSettings
import net.sitekings.hermeshq.models.TileModelSync
import net.sitekings.hermeshq.more.TileActivitySummary
import net.sitekings.hermeshq.more.Tiles
import net.sitekings.hermeshq.pages.jobs.CronJob
import net.sitekings.hermeshq.sync.GatewaySync
import net.sitekings.hermeshq.sync.GatewaySyncTransport
import net.sitekings.hermeshq.sync.SettingsSync
import net.sitekings.hermeshq.sync.SyncedSettings
import net.sitekings.hermeshq.sync.SyncedSettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The demo gateway shows settings sync (a Tile Model set on "another device") and Tile Activity, with invented data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DemoSettingsSyncTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun theDemosTileModelArrivesFromAnotherDeviceAndThisPhonesChangesAreKept() = runBlocking {
        val demo = DemoGateway()
        val transport = object : GatewaySyncTransport {
            override suspend fun profiles(): JsonElement = demo.rpc("profiles.list", buildJsonObject { put("include_sessions", false) })
            override suspend fun configure(params: JsonObject): JsonElement = demo.rpc("profiles.configure", params)
        }
        val tag = "demo-sync-${System.nanoTime()}"
        val account = DemoGateway.account().key
        fun prefs(file: String) = context.getSharedPreferences("$tag-$file", Context.MODE_PRIVATE)
        val book = prefs("book")
        val store = SyncedSettingsStore(::prefs, account)
        val sync = GatewaySync(transport, account, "Android", book, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)).also { it.debounceMs = 3_600_000 }
        val settings = SettingsSync(false, account, store, book).also { d -> d.syncChanged = { sync.changed(d.syncName) }; sync.register(d) }
        sync.pulled(transport.profiles())
        val tiles = TileModelSettings(prefs(SyncedSettings.TILE_MODELS), account)
        assertEquals(TileModelPick.of("anthropic", "claude-haiku-4.5"), tiles.defaultModel)

        tiles.fallbackModel = TileModelPick.of("anthropic", "claude-sonnet-4.5")
        settings.checkNow()
        sync.flushNow()
        val doc = demo.state.bots.getValue("default").uiMeta[GatewaySync.KEY_PREFIX + "settings"] as JsonObject
        assertEquals("Android", (doc["by"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertTrue((doc["data"] as JsonObject).containsKey("hq.tileModels.fallback|${SyncedSettings.ACCOUNT_TOKEN}"))
    }

    @Test fun theDemosTilesHaveActivityToShowAndPause() {
        val s = DemoGateway().state
        val pins = Tiles.decode(s.bots.getValue("default").uiMeta[Tiles.META_KEY])!!.pins
        val jobs = s.jobs.mapNotNull { CronJob.from(it) }
        val summary = TileActivitySummary.summarize(TileModelSync.tileJobs(pins, jobs))
        assertEquals("1 active tile · ~24 model runs/day", summary.headline)
        assertTrue(summary.willPause)
    }
}
