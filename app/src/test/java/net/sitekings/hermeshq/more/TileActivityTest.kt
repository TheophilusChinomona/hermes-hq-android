package net.sitekings.hermeshq.more

import net.sitekings.hermeshq.pages.jobs.CronJob
import net.sitekings.hermeshq.pages.jobs.CronSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [tiles-v2] Settings › Tile Model › Tile Activity (vectors from upstream `TilesV2Tests.activitySummaryEstimatesDailyModelRuns`). */
class TileActivityTest {
    private fun cron(id: String, expr: String, enabled: Boolean = true, noAgent: Boolean = false, lastStatus: String? = null) =
        CronJob(id = id, schedule = CronSchedule(kind = "cron", expr = expr), enabled = enabled, noAgent = noAgent, lastStatus = lastStatus,
            lastError = lastStatus?.let { "Timeout" })

    private val hourly = cron("j1", "0 * * * *")
    private val every15 = cron("j2", "*/15 * * * *")
    private val script = cron("j3", "*/15 * * * *", noAgent = true)
    private val paused = cron("j4", "0 * * * *", enabled = false)
    private val failed = cron("j5", "0 8 * * *", lastStatus = "error")

    @Test fun estimatesRunsADayFromTheSchedule() {
        assertEquals(24.0, TileJobs.estimatedRunsPerDay(hourly)!!, 0.0)
        assertEquals(96.0, TileJobs.estimatedRunsPerDay(every15)!!, 0.0)
        assertNull(TileJobs.estimatedRunsPerDay(paused))
        assertEquals(1.0, TileJobs.estimatedRunsPerDay(failed)!!, 0.0)
        assertEquals(5.0 / 7.0 * 2, TileJobs.estimatedRunsPerDay(cron("w", "0 9,17 * * 1-5"))!!, 1e-9)
        assertEquals(12.0, TileJobs.estimatedRunsPerDay(cron("h2", "30 */2 * * *"))!!, 0.0)
        assertNull(TileJobs.estimatedRunsPerDay(cron("odd", "@daily")))
        assertEquals(48.0, TileJobs.estimatedRunsPerDay(CronJob(id = "m", schedule = CronSchedule(kind = "interval", minutes = 30.0)))!!, 0.0)
    }

    @Test fun summarizesActivePausedFailingAndScriptJobs() {
        val s = TileActivitySummary.summarize(listOf(hourly, every15, script, paused, failed))
        assertEquals(5, s.totalJobs)
        assertEquals(4, s.activeJobs)
        assertEquals(1, s.pausedJobs)
        assertEquals(1, s.failingJobs)
        assertEquals(1, s.scriptJobs)
        assertEquals(121, s.estimatedModelRunsPerDay)
        assertEquals("4 active tiles · ~121 model runs/day", s.headline)
        assertEquals("1 failing · 1 paused · 1 script-only", s.detail)
        assertTrue(s.willPause)
    }

    @Test fun headlinesForAllPausedScriptsOnlyAndNone() {
        val allPaused = TileActivitySummary.summarize(listOf(paused, paused.copy(id = "j6")))
        assertEquals("2 tiles paused", allPaused.headline)
        assertNull(allPaused.detail)
        assertFalse(allPaused.willPause)
        assertEquals("1 tile paused", TileActivitySummary.summarize(listOf(paused)).headline)
        assertEquals("1 active tile (scripts only)", TileActivitySummary.summarize(listOf(script)).headline)
        assertEquals("No scheduled tiles yet", TileActivitySummary.summarize(emptyList()).headline)
        // A failed job running again now isn't counted as failing.
        val retrying = failed.copy(latestRunStatus = "running")
        assertEquals(0, TileActivitySummary.summarize(listOf(retrying)).failingJobs)
    }

    @Test fun pauseAllChangesOnlyTheJobsNotAlreadySo() {
        val jobs = listOf(hourly, paused, every15)
        assertEquals(listOf("j1", "j2"), TileActivitySummary.toToggle(jobs, pause = true).map { it.id })
        assertEquals(listOf("j4"), TileActivitySummary.toToggle(jobs, pause = false).map { it.id })
    }
}
