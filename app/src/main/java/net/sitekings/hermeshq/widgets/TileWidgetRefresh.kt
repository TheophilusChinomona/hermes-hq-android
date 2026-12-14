package net.sitekings.hermeshq.widgets

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.HermesApp
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.more.Tiles
import net.sitekings.hermeshq.more.TilesApi
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayAddress
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.NousTokens
import net.sitekings.hermeshq.net.RpcSocket
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import java.io.File

/**
 * [tile-widgets] The Tile widgets brought up to date while HQ is away (upstream App/Widgets/WidgetRefresh.swift, its
 * `BGAppRefreshTask` about every 30 minutes): a JobScheduler job, every 30 minutes at the earliest with 10 minutes of
 * slack, only with a network and not on low battery, and only while a Tile widget is placed. The system decides when
 * (Doze and App Standby space it further). No foreground service and no new library, so both flavors carry it.
 *
 * As upstream, the background refreshes what it can without a screen: the current gateway's index (its tiles, names
 * and bots) and pictures from the gateway's own `/api/tiles/widget-snapshot`. A page drawn here in a web view waits for
 * HQ on screen (a web view off any window paints nothing). Signed out, a sign-in that ended, a Nous session due for
 * renewal (renewed by HQ itself, so a spent refresh token is never raced), or no answer: nothing is written, quietly.
 */
object TileWidgetRefresh {
    const val JOB_ID = 0x48510001
    const val EVERY_MS = 30 * 60_000L
    const val FLEX_MS = 10 * 60_000L
    private const val TAG = "HQWidgets"
    private const val PASS_LIMIT_MS = 60_000L

    enum class Outcome { CHANGED, UNCHANGED, FAILED }

    /** The periodic job as it is asked for (pure, so a test can read it). */
    fun job(context: Context): JobInfo = JobInfo.Builder(JOB_ID, ComponentName(context, TileWidgetRefreshJob::class.java))
        .setPeriodic(EVERY_MS, FLEX_MS)
        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        .setRequiresBatteryNotLow(true)
        .build()

    /** Asks for the job while a Tile widget is placed, and drops it once none is. Idempotent. */
    fun schedule(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        if (placed(context).isEmpty()) { scheduler.cancel(JOB_ID); return }
        val pending = scheduler.getPendingJob(JOB_ID)
        if (pending != null && pending.intervalMillis == EVERY_MS) return
        runCatching { scheduler.schedule(job(context)) }.onFailure { Log.i(TAG, "background refresh not asked for: ${it.javaClass.simpleName}") }
    }

    fun cancel(context: Context) { context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID) }

    fun placed(context: Context): IntArray {
        val manager = AppWidgetManager.getInstance(context) ?: return IntArray(0)
        return manager.getAppWidgetIds(ComponentName(context, TileWidgetProvider::class.java)) ?: IntArray(0)
    }

    /** Upstream `GatewayHttp.renewIfDue`'s rule: a Nous access token this close to its end would be renewed by the call. */
    fun renewalDue(nous: NousTokens?, nowS: Long): Boolean {
        val n = nous ?: return false
        if (n.expiresAt <= 0) return false
        val obtained = n.obtainedAt ?: return n.expiresAt - nowS < 60
        val lifetime = n.expiresAt - obtained
        return lifetime > 0 && nowS >= obtained + maxOf(lifetime - 60, lifetime / 2)
    }

    /** Which source a pass reads from: HQ's own signed-in model when this process has one, else the saved current gateway. */
    sealed class Source {
        data object Quiet : Source()
        data class Model(val model: AppModel) : Source()
        data class Saved(val account: GatewayAccount) : Source()
    }

    fun source(model: AppModel?, saved: GatewayAccount?, nowS: Long): Source {
        if (model != null) {
            val phase = model.phase.value
            return if (phase is AppModel.Phase.SignedIn && model.connection != null) Source.Model(model) else Source.Quiet
        }
        val account = saved ?: return Source.Quiet
        if (!account.signedIn || renewalDue(account.nous, nowS)) return Source.Quiet
        return Source.Saved(account)
    }

    /** One pass. Never throws; whatever fails leaves the widgets as they are. */
    suspend fun refresh(context: Context): Outcome {
        val app = context.applicationContext
        val ids = placed(app)
        if (ids.isEmpty()) return Outcome.UNCHANGED
        val running = (app as? HermesApp)?.takeIf { it.modelStarted }?.model
        val saved = if (running == null) withContext(Dispatchers.IO) { AccountVault(app).load().currentAccount } else null
        return try {
            withTimeout(PASS_LIMIT_MS) {
                when (val s = source(running, saved, System.currentTimeMillis() / 1000)) {
                    Source.Quiet -> { Log.i(TAG, "background refresh: nobody signed in, nothing to refresh"); Outcome.FAILED }
                    is Source.Model -> {
                        val http = s.model.connection?.http ?: return@withTimeout Outcome.FAILED
                        pass(app, ids, http, TilesApi(s.model).load(), s.model.roster.value.bots, http.account.key)
                    }
                    is Source.Saved -> {
                        val vault = AccountVault(app)
                        val http = GatewayHttp(s.account, onAccountChanged = { a -> runCatching { vault.replace(a) } }, onRejected = { })
                        val rows = profiles(http)
                        pass(app, ids, http, doc(rows), rows.mapNotNull { Bot.from(it) }, s.account.key)
                    }
                }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Log.i(TAG, "background refresh: ${e.javaClass.simpleName}")
            Outcome.FAILED
        }
    }

    /** The index, then the placed widgets' pictures that are due, from the gateway's snapshot route. */
    private suspend fun pass(context: Context, ids: IntArray, http: GatewayHttp, doc: Tiles.Doc, bots: List<Bot>, accountKey: String): Outcome {
        val store = TileWidgetStore(context)
        val manager = AppWidgetManager.getInstance(context)
        val index = TileWidgetIndex.of(doc, bots, accountKey)
        var changed = withContext(Dispatchers.IO) { store.write(index) }
        if (changed) TileWidgetProvider.updateAll(context)
        val density = context.resources.displayMetrics.density.toInt().coerceIn(1, 3)
        val sizes = LinkedHashMap<String, Pair<Int, Int>>()
        for (id in ids) {
            val tile = index.tile(store.choice(id)) ?: continue
            sizes.merge(tile.id, TileWidgetWriter.size(manager?.getAppWidgetOptions(id))) { a, b -> maxOf(a.first, b.first) to maxOf(a.second, b.second) }
        }
        for ((key, dp) in sizes) {
            if (!changed && (store.pictureAge(key) ?: Long.MAX_VALUE) <= TileWidgetWriter.REDRAW_AFTER_MS) continue
            val tile = index.tiles.firstOrNull { it.id == key } ?: continue
            val pin = doc.pins.firstOrNull { TileWidgetIndex.key(it.id) == tile.id } ?: continue
            val path = pin.gatewayPath ?: continue
            var any = false
            for (dark in listOf(false, true)) {
                val file = File(context.cacheDir, "widget-snapshot-bg.jpg")
                try {
                    val answer = http.download(TileWidgetRemote.ENDPOINT, TileWidgetRemote.query(path, pin.profile, dp.first, dp.second, dark, density), file, TileWidgetRemote.MAX_BYTES)
                    val bytes = if (answer.status in 200..299) withContext(Dispatchers.IO) { file.readBytes() } else null
                    when (TileWidgetRemote.outcome(answer.status, bytes)) {
                        TileWidgetRemote.Outcome.PICTURE -> any = withContext(Dispatchers.IO) { store.savePicture(key, dark, bytes!!) } || any
                        TileWidgetRemote.Outcome.UNSUPPORTED -> return finish(context, changed)
                        TileWidgetRemote.Outcome.UNAVAILABLE -> Unit
                    }
                } finally { file.delete() }
            }
            if (any) { changed = true; TileWidgetProvider.updateAll(context) }
        }
        return finish(context, changed)
    }

    private fun finish(context: Context, changed: Boolean): Outcome {
        Log.i(TAG, "background refresh: ${if (changed) "tiles changed" else "tiles unchanged"}")
        return if (changed) Outcome.CHANGED else Outcome.UNCHANGED
    }

    /** The Tiles document from a `profiles.list` answer's main row (upstream `TilesApi.load`). */
    fun doc(rows: List<JsonObject>): Tiles.Doc {
        val row = rows.firstOrNull { it.str("name") == "default" } ?: rows.firstOrNull { (it["is_default"] as? JsonPrimitive)?.content == "true" }
        return row?.get("ui_meta").asObj()?.get(Tiles.META_KEY).let(Tiles::decode) ?: Tiles.Doc(emptyList(), listOf(Tiles.Page(Tiles.MAIN, "Main", null)))
    }

    /** `profiles.list` over a socket of its own, closed as soon as it answers. */
    private suspend fun profiles(http: GatewayHttp): List<JsonObject> {
        val ticket = http.wsTicket()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val ready = CompletableDeferred<Unit>()
        val socket = RpcSocket(
            http = http.sockets, url = GatewayAddress.socketUrl(http.baseUrl, "default", ticket), scope = scope,
            onEvent = {}, onServerRequest = {}, onReady = { ready.complete(Unit) }, onClosed = { _, _, _ -> ready.complete(Unit) },
        )
        try {
            socket.connect()
            val answer: JsonElement = socket.call("profiles.list", buildJsonObject { put("include_sessions", false) }, 30_000)
            return (answer.asObj()?.get("profiles") as? JsonArray)?.mapNotNull { it.asObj() } ?: emptyList()
        } finally {
            runCatching { socket.close(1000, "done") }
            http.saveCookiesIfChanged()
            scope.cancel()
        }
    }
}

/** The job: one pass on its own scope; the system's stop cancels it (and it runs again at the next period). */
class TileWidgetRefreshJob : JobService() {
    private var work: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartJob(params: JobParameters): Boolean {
        work = scope.launch {
            val outcome = TileWidgetRefresh.refresh(applicationContext)
            if (TileWidgetRefresh.placed(applicationContext).isEmpty()) TileWidgetRefresh.cancel(applicationContext)
            jobFinished(params, false)
            Log.i("HQWidgets", "background refresh done: ${outcome.name.lowercase()}")
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
