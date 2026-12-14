package net.sitekings.hermeshq.models

import net.sitekings.hermeshq.more.TileJobs
import net.sitekings.hermeshq.more.Tiles
import net.sitekings.hermeshq.pages.jobs.CronJob
import net.sitekings.hermeshq.pages.jobs.JobsApi

/**
 * [tile-models] Puts Settings › Tile Model and each tile's own model onto the tiles' jobs (upstream TileModelSync), with
 * the Jobs page's own write (`PUT /api/cron/jobs/<id>`), at most one write per job per change:
 *  - Settings › Tile Model changed: every tile on the account ([reconcileAll]).
 *  - A tile's Updates › Model picked: that tile (`reconcile(force = true)`).
 *  - The Tiles page read its jobs: any job that drifted, once ([quiet]; a failed write isn't tried again until the settings change).
 */
object TileModelSync {
    sealed class Outcome {
        data object Unchanged : Outcome()
        data object Changed : Outcome()
        data class Failed(val reason: String) : Outcome()
    }

    private val inFlight = HashSet<String>()
    private val tried = HashMap<String, TileModels.Plan>()

    /** One job's change, written when it needs one. [force]: the owner just asked, so a change that failed before is tried again. */
    suspend fun reconcile(job: CronJob, accountId: String, settings: TileModelSettings, api: JobsApi, force: Boolean): Outcome {
        val key = "$accountId|${job.key}"
        val plan = settings.plan(job)
        if (plan == null) { synchronized(this) { tried.remove(key) }; return Outcome.Unchanged }
        synchronized(this) {
            if (key in inFlight) return Outcome.Unchanged
            if (!force && tried[key] == plan) return Outcome.Unchanged
            inFlight += key
            tried[key] = plan
        }
        return try {
            api.update(job, plan.updates)
            settings.wrote(plan, job.key)
            Outcome.Changed
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            Outcome.Failed(JobsApi.reason(e))
        } finally { synchronized(this) { inFlight -= key } }
    }

    /** The tiles' jobs, each once: the job each page tile names (or the best of its bot's jobs naming its file). */
    fun tileJobs(pins: List<Tiles.Pin>, jobs: List<CronJob>): List<CronJob> {
        val seen = HashSet<String>()
        return pins.filter { it.isPage }.mapNotNull { pin ->
            val path = pin.gatewayPath ?: return@mapNotNull null
            TileJobs.match(path, pin.profile, pin.jobId, jobs)?.takeIf { seen.add(it.key) }
        }
    }

    /** Every tile on the account, after Settings › Tile Model changed: how many jobs changed, and why any failed. */
    suspend fun reconcileAll(accountId: String, settings: TileModelSettings, api: JobsApi, pins: List<Tiles.Pin>, jobs: List<CronJob>): Pair<Int, List<String>> {
        var changed = 0
        val failed = ArrayList<String>()
        for (job in tileJobs(pins, jobs)) when (val o = reconcile(job, accountId, settings, api, force = true)) {
            Outcome.Unchanged -> Unit
            Outcome.Changed -> changed++
            is Outcome.Failed -> failed += o.reason
        }
        return changed to failed
    }

    /** The Tiles page read its jobs: any that drifted from the settings is changed once. True when one was. */
    suspend fun quiet(accountId: String, settings: TileModelSettings, api: JobsApi, pins: List<Tiles.Pin>, jobs: List<CronJob>): Boolean {
        var any = false
        for (job in tileJobs(pins, jobs)) if (reconcile(job, accountId, settings, api, force = false) == Outcome.Changed) any = true
        return any
    }

    private class KeptCatalog(val picks: List<TileModelPick>, val at: Long)
    private val catalogs = HashMap<String, KeptCatalog>()
    private const val CATALOG_KEEP_MS = 600_000L

    /**
     * The bot's own models, for a tile's Model menu when the account has no starred or recent ones (upstream
     * `shortList`): its catalog's first few, kept ten minutes per account and bot. Empty when the catalog can't be read.
     */
    suspend fun catalogFallback(accountId: String, profile: String, now: Long = System.currentTimeMillis(), read: suspend () -> List<net.sitekings.hermeshq.settings.ProviderOption>): List<TileModelPick> {
        val key = "$accountId|$profile"
        synchronized(this) { catalogs[key]?.takeIf { now - it.at < CATALOG_KEEP_MS }?.let { return it.picks } }
        val picks = try { TileModels.catalogPicks(read()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { return emptyList() }
        synchronized(this) { catalogs[key] = KeptCatalog(picks, now) }
        return picks
    }

    /** Tests. */
    fun reset() = synchronized(this) { inFlight.clear(); tried.clear(); catalogs.clear() }
}
