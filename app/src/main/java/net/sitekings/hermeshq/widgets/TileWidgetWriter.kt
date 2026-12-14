package net.sitekings.hermeshq.widgets

import android.annotation.SuppressLint
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.GatewayTileDisk
import net.sitekings.hermeshq.more.TilesApi
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.ui.more.LiveTilePage
import java.io.File
import kotlin.coroutines.resume

/**
 * [tile-widgets] The app's side of the Tile widget (upstream App/Widgets/TileWidgetWriter.swift): while HQ is on
 * screen, writes the signed-in account's index and draws the pictures the placed widgets show (and, once each, the
 * first few tiles, so a tile picked in the widget's settings shows at once). A picture comes from the gateway's
 * optional `/api/tiles/widget-snapshot`, else from the page drawn here in a web view as a Grid tile draws it (no
 * scripts, no network). In the background (no service, `updatePeriodMillis` 0) a JobScheduler job brings the index and
 * the gateway's snapshots up to date about every 30 minutes (TileWidgetRefresh). A widget not drawn yet says "Drawn
 * when you open HQ", as on iOS.
 */
object TileWidgetWriter {
    /** A placed widget's picture is drawn again at most this often (each time HQ comes to the front). */
    const val REDRAW_AFTER_MS = 10 * 60_000L
    /** Tiles drawn ahead of a choice, once each (upstream draws 12; a web view per picture costs more here). */
    const val AHEAD = 4
    private const val DRAW_LIMIT_MS = 8_000L

    private var job: Job? = null
    /** Tests: write the index, draw no pictures (no web view under Robolectric). */
    @Volatile var drawPictures = true
    /** Accounts whose gateway has no widget-snapshot route, this run. */
    private val noRemote = HashSet<String>()

    /** HQ came to the front, or signed in or out: the store follows. One pass at a time. */
    fun refresh(activity: androidx.activity.ComponentActivity, model: AppModel) {
        val context = activity.applicationContext
        val manager = AppWidgetManager.getInstance(context) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(context, TileWidgetProvider::class.java)) ?: IntArray(0)
        val store = TileWidgetStore(context)
        TileWidgetRefresh.schedule(context)
        val phase = model.phase.value
        if (phase is AppModel.Phase.SignedOut) {
            job?.cancel()
            if (store.index()?.state != TileWidgetIndex.State.SIGNED_OUT) { store.signOut(); TileWidgetProvider.updateAll(context) }
            return
        }
        if (phase !is AppModel.Phase.SignedIn || job?.isActive == true) return
        val accountKey = phase.account.key
        job = activity.lifecycleScope.launch {
            try {
                val doc = TilesApi(model).load()
                // The bots' names, once the roster is in (a widget names its tile's bot).
                withTimeoutOrNull(10_000) { model.roster.first { it.bots.isNotEmpty() || !it.loading } }
                val index = TileWidgetIndex.of(doc, model.roster.value.bots, accountKey)
                val changed = store.write(index)
                TileWidgetProvider.updateAll(context)
                if (index.tiles.isEmpty() || !drawPictures) return@launch
                val http = model.connection?.http ?: return@launch
                val placed = ids.toList().mapNotNull { id -> index.tile(store.choice(id))?.let { it to size(manager.getAppWidgetOptions(id)) } }
                val sizes = LinkedHashMap<String, Pair<Int, Int>>()
                for ((tile, s) in placed) sizes.merge(tile.id, s) { a, b -> maxOf(a.first, b.first) to maxOf(a.second, b.second) }
                val due = sizes.filter { (key, _) -> changed || (store.pictureAge(key) ?: Long.MAX_VALUE) > REDRAW_AFTER_MS }.toMutableMap()
                index.tiles.take(AHEAD).forEach { t -> if (!store.hasPicture(t.id) && t.id !in due) due[t.id] = DEFAULT_SIZE }
                for ((key, s) in due) {
                    val tile = index.tiles.firstOrNull { it.id == key } ?: continue
                    val pin = doc.pins.firstOrNull { TileWidgetIndex.key(it.id) == tile.id } ?: continue
                    val path = pin.gatewayPath ?: continue
                    if (draw(activity, http, store, accountKey, key, path, pin.profile, s)) TileWidgetProvider.updateAll(context)
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) {
                // The widgets keep what they show; the next time HQ comes to the front tries again.
            }
        }
    }

    /** A widget's size in dp (portrait width, its tallest height), as the launcher says. */
    fun size(options: Bundle?): Pair<Int, Int> {
        val w = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) ?: 0
        val h = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) ?: 0
        return if (w > 0 && h > 0) w to h else DEFAULT_SIZE
    }

    private val DEFAULT_SIZE = 170 to 170

    private suspend fun draw(activity: Activity, http: GatewayHttp, store: TileWidgetStore, account: String, key: String, path: String, profile: String, dp: Pair<Int, Int>): Boolean {
        val density = activity.resources.displayMetrics.density
        val scale = density.toInt().coerceIn(1, 3)
        if (account !in noRemote) {
            var any = false
            for (dark in listOf(false, true)) {
                val (outcome, bytes) = remote(http, path, profile, dp, dark, scale, activity.cacheDir)
                when (outcome) {
                    TileWidgetRemote.Outcome.PICTURE -> any = store.savePicture(key, dark, bytes!!) || any
                    TileWidgetRemote.Outcome.UNSUPPORTED -> { noRemote += account; break }
                    TileWidgetRemote.Outcome.UNAVAILABLE -> Unit
                }
            }
            if (any) return true
        }
        val html = GatewayTileDisk(http, profile).read(path) ?: return false
        val wPx = (dp.first * density).toInt().coerceIn(120, 1000)
        val hPx = (dp.second * density).toInt().coerceIn(120, 1000)
        var any = false
        for (dark in listOf(false, true)) {
            val bitmap = withTimeoutOrNull(DRAW_LIMIT_MS) { snapshot(activity, html, wPx, hPx, dark) } ?: continue
            any = withContext(Dispatchers.IO) { store.savePicture(key, dark, bitmap) } || any
            bitmap.recycle()
        }
        return any
    }

    private suspend fun remote(http: GatewayHttp, path: String, profile: String, dp: Pair<Int, Int>, dark: Boolean, scale: Int, cache: File): Pair<TileWidgetRemote.Outcome, ByteArray?> {
        val file = File(cache, "widget-snapshot.jpg")
        return try {
            val answer = http.download(TileWidgetRemote.ENDPOINT, TileWidgetRemote.query(path, profile, dp.first, dp.second, dark, scale), file, TileWidgetRemote.MAX_BYTES)
            val bytes = if (answer.status in 200..299) withContext(Dispatchers.IO) { file.readBytes() } else null
            TileWidgetRemote.outcome(answer.status, bytes).let { it to bytes.takeIf { _ -> it == TileWidgetRemote.Outcome.PICTURE } }
        } catch (e: CancellationException) { throw e } catch (_: Exception) {
            TileWidgetRemote.Outcome.UNAVAILABLE to null
        } finally { file.delete() }
    }

    /**
     * The page drawn as a Grid tile draws it (no scripts, no network, no files), at [w]×[h] pixels, in the light or
     * dark look. The web view sits behind HQ's own screen while it draws (a web view off any window paints nothing).
     */
    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun snapshot(activity: Activity, html: String, w: Int, h: Int, dark: Boolean): Bitmap? = withContext(Dispatchers.Main) {
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return@withContext null
        val themed = android.view.ContextThemeWrapper(activity, if (dark) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        val web = WebView(themed)
        val frame = FrameLayout(activity).apply { addView(web, FrameLayout.LayoutParams(w, h)) }
        try {
            web.settings.apply {
                javaScriptEnabled = false; allowFileAccess = false; allowContentAccess = false; blockNetworkLoads = true
                domStorageEnabled = false; cacheMode = WebSettings.LOAD_NO_CACHE; setGeolocationEnabled(false)
            }
            web.isVerticalScrollBarEnabled = false
            web.isHorizontalScrollBarEnabled = false
            root.addView(frame, 0, ViewGroup.LayoutParams(w, h))
            suspendCancellableCoroutine { cont ->
                web.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest) = true
                    override fun onPageFinished(view: WebView, url: String?) {
                        view.postVisualStateCallback(1, object : WebView.VisualStateCallback() {
                            override fun onComplete(requestId: Long) { if (cont.isActive) cont.resume(Unit) }
                        })
                    }
                }
                web.loadDataWithBaseURL(null, LiveTilePage.document(html, false), "text/html", "utf-8", null)
            }
            delay(250)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmap ->
                val canvas = Canvas(bitmap)
                canvas.drawColor(if (dark) 0xFF1C1C1E.toInt() else 0xFFFFFFFF.toInt())
                web.draw(canvas)
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { null } finally {
            root.removeView(frame)
            web.stopLoading(); web.destroy()
        }
    }

    /** Tests: forget the run's memory. */
    fun resetForTests() { job?.cancel(); job = null; noRemote.clear() }
}
