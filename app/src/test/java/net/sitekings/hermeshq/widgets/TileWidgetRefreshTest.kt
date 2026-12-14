package net.sitekings.hermeshq.widgets

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.NousTokens
import net.sitekings.hermeshq.net.SavedCookie
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Tile widgets' background refresh (upstream WidgetRefresh.swift): the job, when it runs, and what it reads. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TileWidgetRefreshTest {
    private val app get() = ApplicationProvider.getApplicationContext<Context>()
    private val scheduler get() = app.getSystemService(JobScheduler::class.java)

    @Before fun clean() { TileWidgetStore(app).clearForTests(); scheduler.cancelAll() }
    @After fun after() { TileWidgetStore(app).clearForTests(); scheduler.cancelAll() }

    @Test fun theJobIsBatteryFriendly() {
        val job = TileWidgetRefresh.job(app)
        assertTrue(job.isPeriodic)
        assertEquals(30 * 60_000L, job.intervalMillis)
        assertEquals(10 * 60_000L, job.flexMillis)
        assertEquals(JobInfo.NETWORK_TYPE_ANY, job.networkType)
        assertTrue(job.isRequireBatteryNotLow)
        assertFalse(job.isPersisted)
        assertEquals(TileWidgetRefreshJob::class.java.name, job.service.className)
    }

    @Test fun scheduledOnlyWhileAWidgetIsPlaced() {
        TileWidgetRefresh.schedule(app)
        assertNull(scheduler.getPendingJob(TileWidgetRefresh.JOB_ID))

        val manager = shadowOf(android.appwidget.AppWidgetManager.getInstance(app))
        val provider = android.content.ComponentName(app, TileWidgetProvider::class.java)
        val info = android.appwidget.AppWidgetProviderInfo().apply { this.provider = provider }
        manager.addInstalledProvider(info)
        manager.createWidget(TileWidgetProvider::class.java, net.sitekings.hermeshq.R.layout.widget_tile)
        TileWidgetRefresh.schedule(app)
        assertEquals(30 * 60_000L, scheduler.getPendingJob(TileWidgetRefresh.JOB_ID)?.intervalMillis)
        TileWidgetRefresh.schedule(app) // idempotent
        assertEquals(1, scheduler.allPendingJobs.size)

        // The last widget went (the provider's onDisabled).
        TileWidgetRefresh.cancel(app)
        assertNull(scheduler.getPendingJob(TileWidgetRefresh.JOB_ID))
    }

    @Test fun nothingPlacedNothingRead() = runBlocking {
        assertEquals(TileWidgetRefresh.Outcome.UNCHANGED, TileWidgetRefresh.refresh(app))
        assertNull(TileWidgetStore(app).index())
    }

    @Test fun signedOutOrDueForRenewalFailsQuietly() {
        val now = 1_000_000L
        val cookie = SavedCookie("hermes_session", "x", "gw.example.com", "/")
        val signedIn = GatewayAccount("https://gw.example.com", "ivy", cookies = listOf(cookie))
        assertEquals(TileWidgetRefresh.Source.Quiet, TileWidgetRefresh.source(null, null, now))
        assertEquals(TileWidgetRefresh.Source.Quiet, TileWidgetRefresh.source(null, signedIn.copy(rejected = true), now))
        assertEquals(TileWidgetRefresh.Source.Quiet, TileWidgetRefresh.source(null, signedIn.copy(cookies = emptyList()), now))
        assertEquals(TileWidgetRefresh.Source.Saved(signedIn), TileWidgetRefresh.source(null, signedIn, now))

        val fresh = NousTokens("a", "r", expiresAt = now + 3600, userId = "u", obtainedAt = now - 60)
        val stale = fresh.copy(expiresAt = now + 30, obtainedAt = now - 3570)
        val nous = GatewayAccount("https://gw.example.com", "nous:u", nous = fresh)
        assertFalse(TileWidgetRefresh.renewalDue(fresh, now))
        assertTrue(TileWidgetRefresh.renewalDue(stale, now))
        assertTrue(TileWidgetRefresh.renewalDue(fresh.copy(obtainedAt = null, expiresAt = now + 30), now))
        assertFalse(TileWidgetRefresh.renewalDue(fresh.copy(expiresAt = 0), now))
        assertEquals(TileWidgetRefresh.Source.Saved(nous), TileWidgetRefresh.source(null, nous, now))
        // Renewal is HQ's own job: the background never races it for a refresh token.
        assertEquals(TileWidgetRefresh.Source.Quiet, TileWidgetRefresh.source(null, nous.copy(nous = stale), now))
    }

    @Test fun theDocumentComesFromTheMainBotsRow() {
        val rows = (HermesJson.parseToJsonElement("""[
            {"name":"otto","ui_meta":{"hermes-hq-sync.pins":{"v":1,"data":{"pins":[{"id":"p0","kind":"file","value":"/x/other.html","profile":"otto"}]}}}},
            {"name":"default","ui_meta":{"hermes-hq-sync.pins":{"v":1,"data":{"pins":[{"id":"p1","kind":"file","value":"/home/example/agenda.html","profile":"otto","title":"Agenda"}],"pages":[]}}}}
        ]""") as kotlinx.serialization.json.JsonArray).map { it as JsonObject }
        val doc = TileWidgetRefresh.doc(rows)
        assertEquals(listOf("p1"), doc.pins.map { it.id })
        assertEquals("Agenda", doc.pins[0].name)
        val index = TileWidgetIndex.of(doc, emptyList(), "https://gw.example.com\nivy")
        assertEquals(1, index.tiles.size)
        assertEquals(TileWidgetIndex.State.LIVE, index.state)
        // No main row: an empty document, never another bot's.
        assertTrue(TileWidgetRefresh.doc(rows.take(1)).pins.isEmpty())
    }
}
