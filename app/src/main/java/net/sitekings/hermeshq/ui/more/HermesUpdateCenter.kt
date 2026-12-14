package net.sitekings.hermeshq.ui.more

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.cloud.CloudUpdateSignal
import net.sitekings.hermeshq.diagnostics.AppLog
import net.sitekings.hermeshq.more.CommandCenterApi
import net.sitekings.hermeshq.more.HermesUpdateCheck
import net.sitekings.hermeshq.more.HermesUpdateEnd
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.settings.GatewayNaming

/**
 * [update-flow] Every Hermes update this app run knows of (upstream `HermesUpdateCenter`), keyed by gateway account
 * key (or "cloud:<agent id>" for a Nous agent), and each saved gateway's last update check and Hermes version (Settings
 * › Gateways' rows). A run outlives the page it started on: the sheet may be hidden and the rows say "Updating Studio…"
 * and bring the same sheet back. Each gateway's run talks only to that gateway's own client.
 */
object HermesUpdateCenter {
    val runs = mutableStateMapOf<String, HermesUpdateRun>()
    /** The newest update check per gateway account key. */
    val checks = mutableStateMapOf<String, HermesUpdateCheck>()
    /** Each saved gateway's Hermes version (`/api/status`), by account key. */
    val versions = mutableStateMapOf<String, String>()
    /** The run whose sheet is on screen. */
    var shown by mutableStateOf<String?>(null)
        private set

    private val apis = HashMap<String, CommandCenterApi>()
    private val again = HashMap<String, () -> Unit>()
    private val cloudGo = HashMap<String, ((CloudUpdateSignal) -> Unit) -> Unit>()
    private val cloudRead = HashMap<String, suspend () -> String?>()
    private val botNames = HashMap<String, (String) -> String>()
    private val reading = HashSet<String>()
    private val refreshed = HashSet<String>()

    /** Where runs live: the app's, not a page's (tests swap it for their own). */
    internal var scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** How long a Nous agent's Hermes is given to answer after Nous restarted it, between reads. */
    internal var cloudReadPauseMs = 5_000L

    fun run(key: String): HermesUpdateRun? = runs[key]

    /** Under way, or ended and not closed yet: a tap brings the sheet back instead of starting another. */
    fun busy(key: String): Boolean = runs[key]?.let { it.isRunning || it.end != null || shown == key } == true

    fun note(check: HermesUpdateCheck, key: String) {
        checks[key] = check
        check.currentVersion?.let { versions[key] = it }
    }

    fun show(key: String) { if (runs.containsKey(key)) shown = key }

    /** "Gateway in use · studio.example.com:9119", "Saved gateway, not in use · …". */
    fun place(account: GatewayAccount, inUse: Boolean): String {
        val host = GatewayNaming.host(account.url, port = true)
        return if (inUse) "Gateway in use · $host" else "Saved gateway, not in use · $host"
    }

    /** Reads a gateway's version and update check once per app run (Settings' rows). Quiet on failure. */
    fun refresh(key: String, api: CommandCenterApi) {
        if (key in refreshed || !reading.add(key)) return
        scope.launch {
            try {
                val version = try { api.status().version } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                version?.let { versions[key] = it }
                if (version != null) try { note(api.updateCheck(force = false), key) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            } finally {
                reading.remove(key)
                refreshed.add(key)
            }
        }
    }

    // ---- Gateways ----------------------------------------------------------------------------------------------

    /**
     * Update Hermes on a gateway: the sheet opens on "Checking…" and asks before anything changes. A run already under
     * way for it comes back instead. [api]: that gateway's own client (the one in use, or its saved sign-in's).
     */
    fun update(key: String, name: String, place: String, api: CommandCenterApi, botName: (String) -> String = ::defaultBotName) {
        if (busy(key)) { shown = key; return }
        val run = HermesUpdateRun(name, null, null, place = place, phase = HermesUpdateRun.Phase.CHECKING)
        runs[key] = run; apis[key] = api; botNames[key] = botName
        again[key] = { update(key, name, place, api, botName) }
        shown = key
        scope.launch { HermesUpdateRun.check(run, api) { note(it, key) } }
    }

    /**
     * A run Status & Maintenance asked about itself: kept here so it outlives that page and Settings' row shows it.
     * Returns the job following it.
     */
    fun start(key: String, run: HermesUpdateRun, api: CommandCenterApi, force: Boolean, botName: (String) -> String): Job {
        runs[key] = run; apis[key] = api; botNames[key] = botName
        return scope.launch { follow(key, run, api, force, botName) }
    }

    /** The sheet's Update ([force]: stop running work rather than wait for it). */
    fun confirm(key: String, force: Boolean) {
        val run = runs[key] ?: return
        if (run.phase != HermesUpdateRun.Phase.ASKING) return
        if (run.kind == HermesUpdateRun.Kind.CLOUD) { confirmCloud(key, run); return }
        val api = apis[key] ?: return
        scope.launch { follow(key, run, api, force, botNames[key] ?: ::defaultBotName) }
    }

    private suspend fun follow(key: String, run: HermesUpdateRun, api: CommandCenterApi, force: Boolean, botName: (String) -> String) {
        HermesUpdateRun.follow(run, api, force, botName)
        val end = run.end
        if (end is HermesUpdateEnd.Updated) {
            versions[key] = end.to
            checks[key]?.let { checks[key] = it.copy(updateAvailable = false, behind = 0, currentVersion = end.to) }
        }
    }

    /** Stop Waiting and Update Now: Hermes stops the work it was waiting on. */
    fun stopWaiting(key: String) {
        val run = runs[key] ?: return
        val api = apis[key] ?: return
        scope.launch {
            try { api.startUpdate(force = true, escalate = true, actionId = run.actionId) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { AppLog.note("config", "update flow: escalate failed (${AppLog.scrub(MoreWire.reason(e))})") }
        }
    }

    /** Cancel Update, while Hermes still allows it. */
    fun cancel(key: String) {
        val run = runs[key] ?: return
        val api = apis[key] ?: return
        scope.launch {
            try { api.cancelUpdate(run.actionId) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { AppLog.note("config", "update flow: cancel failed (${AppLog.scrub(MoreWire.reason(e))})") }
        }
    }

    // ---- Nous agents -------------------------------------------------------------------------------------------

    /**
     * Update a Nous agent's Hermes. [read]: its own Hermes's version (null: couldn't be read); [go]: sends
     * `update_image` and reports Nous's progress back through the function it's given.
     */
    fun updateCloud(id: String, name: String, read: suspend () -> String?, go: ((CloudUpdateSignal) -> Unit) -> Unit) {
        val key = cloudKey(id)
        if (busy(key)) { shown = key; return }
        val run = HermesUpdateRun(name, null, null, kind = HermesUpdateRun.Kind.CLOUD, place = CLOUD_PLACE, phase = HermesUpdateRun.Phase.CHECKING)
        runs[key] = run; cloudRead[key] = read; cloudGo[key] = go
        again[key] = { updateCloud(id, name, read, go) }
        shown = key
        scope.launch {
            run.from = safeRead(read)
            run.ask()
        }
    }

    private fun confirmCloud(key: String, run: HermesUpdateRun) {
        val go = cloudGo[key] ?: return
        val read = cloudRead[key] ?: { null }
        AppLog.note("config", "update flow: cloud update confirmed (force=false)")
        run.begin()
        go { signal ->
            run.cloud(signal)
            if (signal == CloudUpdateSignal.Ready) scope.launch {
                var after: String? = null
                for (i in 0 until 12) {
                    after = safeRead(read)
                    if (after != null) break
                    delay(cloudReadPauseMs)
                }
                run.cloudAnswered(after)
            }
        }
    }

    private suspend fun safeRead(read: suspend () -> String?): String? =
        try { read() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    // ---- The sheet ---------------------------------------------------------------------------------------------

    /** The sheet closed: an ended run that's been seen is done; one that only asked (Not Now) started nothing. */
    fun close(key: String) {
        if (shown == key) shown = null
        val run = runs[key] ?: return
        if (run.end != null || run.phase == HermesUpdateRun.Phase.ASKING || run.phase == HermesUpdateRun.Phase.CHECKING) forget(key)
    }

    /** A failed check or update, again: a fresh check, then the question. */
    fun tryAgain(key: String) {
        val restart = again[key] ?: return
        forget(key)
        restart()
    }

    fun canTryAgain(key: String): Boolean = again.containsKey(key)

    fun forget(key: String) {
        runs.remove(key); apis.remove(key); cloudGo.remove(key); cloudRead.remove(key); again.remove(key); botNames.remove(key)
        if (shown == key) shown = null
    }

    /** Tests: a fresh centre. */
    internal fun reset() {
        runs.clear(); checks.clear(); versions.clear(); apis.clear(); again.clear(); cloudGo.clear(); cloudRead.clear()
        botNames.clear(); reading.clear(); refreshed.clear(); shown = null
    }

    /**
     * A Settings gateway row's Hermes (upstream `GatewayPageModel.update(_:)`): its version, an update that's out (and
     * whether it gets an Update button), or the update running. A Nous agent updates through Nous (its page's Update),
     * never through Hermes's own update route, so its row gets no Update here. Null: nothing to show yet.
     */
    fun rowUpdate(key: String, nous: Boolean, signedIn: Boolean): GatewayRowUpdate? {
        runs[key]?.let { return GatewayRowUpdate(null, null, it, false) }
        val version = versions[key]
        val check = checks[key]
        val available = if (check?.updateAvailable == true)
            (check.sourceVersion ?: check.rollbackTo)?.let { "${HermesUpdateEnd.normalized(it)} available" } ?: "Update available" else null
        if (version == null && available == null) return null
        return GatewayRowUpdate(version?.let { "Hermes ${HermesUpdateEnd.normalized(it)}" }, available, null, available != null && signedIn && !nous)
    }

    fun cloudKey(id: String) = "cloud:$id"

    const val CLOUD_PLACE = "Nous Hermes Cloud agent"

    private fun defaultBotName(profile: String): String = profile.replaceFirstChar { it.uppercase() }
}

/** What a gateway row shows about its Hermes: "Hermes 0.22.5 · 0.23.0 available", or the run under way. */
data class GatewayRowUpdate(val version: String?, val available: String?, val run: HermesUpdateRun?, val canUpdate: Boolean) {
    val text: String get() = run?.rowLine ?: listOfNotNull(version, available).joinToString(" · ")
}

/** The centre's sheet, for the run on screen (Settings › Gateways, a Nous agent's page). */
@Composable
fun HermesUpdateCenterSheet() {
    val key = HermesUpdateCenter.shown ?: return
    val run = HermesUpdateCenter.runs[key] ?: return
    HermesUpdateSheet(
        run,
        onClose = { HermesUpdateCenter.close(key) },
        onStopWaiting = { HermesUpdateCenter.stopWaiting(key) },
        onCancel = { HermesUpdateCenter.cancel(key) },
        onConfirm = { force -> HermesUpdateCenter.confirm(key, force) },
        onTryAgain = if (HermesUpdateCenter.canTryAgain(key)) ({ HermesUpdateCenter.tryAgain(key) }) else null,
    )
}
