package net.sitekings.hermeshq.ui.more

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.more.LiveTileRules
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str

/**
 * A tile's page in a web view (upstream `LiveTiles` / `HTMLPageSheet`): sandboxed (no file or content access, no
 * network, a CSP with no frames or connections, no other windows). [live]: its scripts run, with the bridge iOS gives a
 * tile and nothing more: `hermes.send(prompt)` and `data-hermes-send` (handed to [onAsk], answered through
 * `__hermesAck`), `hermes.refresh()`, and a tap on nothing pressable opening the tile ([onOpen]). Not live, it only shows.
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun TilePageView(
    html: String,
    live: Boolean,
    modifier: Modifier = Modifier,
    /** Grid tiles take no scrolling or zoom; an opened tile does. */
    inGrid: Boolean = false,
    onAsk: (prompt: String, answer: (ok: Boolean, error: String?) -> Unit) -> Unit = { _, answer -> answer(false, "undelivered") },
    onRefresh: () -> Unit = {},
    onOpen: () -> Unit = {},
    onHold: (() -> Unit)? = null,
) {
    val ask by rememberUpdatedState(onAsk)
    val refresh by rememberUpdatedState(onRefresh)
    val open by rememberUpdatedState(onOpen)
    val hold by rememberUpdatedState(onHold)
    val page = remember(html, live) { LiveTilePage.document(html, live) }
    val main = remember { Handler(Looper.getMainLooper()) }
    AndroidView(
        factory = { c ->
            WebView(c).apply {
                settings.javaScriptEnabled = live
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                settings.domStorageEnabled = false
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                settings.setGeolocationEnabled(false)
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                settings.setSupportZoom(!inGrid)
                isVerticalScrollBarEnabled = !inGrid
                isHorizontalScrollBarEnabled = false
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                if (inGrid) overScrollMode = WebView.OVER_SCROLL_NEVER
                webViewClient = object : WebViewClient() {
                    // Only the page itself: a link opens outside, anything else goes nowhere.
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url
                        if (request.isForMainFrame && request.hasGesture() && url.scheme in setOf("http", "https", "mailto")) {
                            runCatching { view.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url.toString())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                        return true
                    }
                }
                setOnLongClickListener { hold?.let { it(); true } ?: false }
                if (live) addJavascriptInterface(object {
                    @JavascriptInterface
                    fun post(message: String) {
                        val o = runCatching { HermesJson.parseToJsonElement(message) }.getOrNull().asObj() ?: return
                        main.post {
                            when {
                                o["refresh"] != null -> refresh()
                                o["open"] != null -> open()
                                o["prompt"] != null -> {
                                    val id = (o["id"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return@post
                                    ask(o.str("prompt") ?: "") { ok, error ->
                                        val result = buildJsonObject { put("ok", ok); error?.let { put("error", it) } }
                                        main.post { evaluateJavascript("window.__hermesAck&&window.__hermesAck($id,$result)", null) }
                                    }
                                }
                            }
                        }
                    }
                }, LiveTilePage.CHANNEL)
                tag = page
                loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
            }
        },
        update = { web -> if (web.tag != page) { web.tag = page; web.loadDataWithBaseURL(null, page, "text/html", "utf-8", null) } },
        onRelease = { it.stopLoading(); it.destroy() },
        modifier = modifier,
    )
    DisposableEffect(Unit) { onDispose { main.removeCallbacksAndMessages(null) } }
}

/** The document a tile's web view loads: the CSP first, then the bridge (live only), then the page. */
object LiveTilePage {
    const val CHANNEL = "__hqTile"

    /** Upstream `HTMLPageSheet.prelude` (talks) and `LiveTiles.tileScript`, posting to [CHANNEL]. */
    val script = """
        (function(){function post(m){try{window.$CHANNEL.post(JSON.stringify(m))}catch(e){}}
        var n=0,w={};window.__hermesAck=function(id,r){var f=w[id];delete w[id];if(f)f(r)};
        window.hermes={send:function(p){return new Promise(function(res){var id=++n;w[id]=res;
        try{window.$CHANNEL.post(JSON.stringify({id:id,prompt:String(p)}))}catch(e){delete w[id];res({ok:false,error:'undelivered'})}})}};
        document.addEventListener('click',function(e){var t=e.target&&e.target.closest&&e.target.closest('[data-hermes-send]');
        if(t){e.preventDefault();window.hermes.send(t.getAttribute('data-hermes-send'))}},true);
        var s=document.createElement('style');
        s.textContent=':where(html,body){-webkit-user-select:none;user-select:none;-webkit-touch-callout:none;overflow:hidden}';
        (document.head||document.documentElement).appendChild(s);
        window.hermes.refresh=function(){post({refresh:true})};
        function pressable(t){for(var e=t;e&&e.nodeType===1;e=e.parentElement){
        if(e.matches('a[href],button,input,select,textarea,label,summary,details,[data-hermes-send],[onclick],[role=button],[data-hq-tap]'))return true;
        if(getComputedStyle(e).cursor==='pointer')return true}return false}
        document.addEventListener('click',function(e){if(e.defaultPrevented||pressable(e.target))return;post({open:true})},false);})();
    """.trimIndent()

    fun document(html: String, live: Boolean): String {
        val sandboxed = LiveTileRules.sandboxed(html)
        if (!live) return sandboxed
        // Right after the CSP meta, before anything of the page runs.
        val at = sandboxed.indexOf('>', sandboxed.indexOf("Content-Security-Policy")) + 1
        return sandboxed.substring(0, at) + "<script>$script</script>" + sandboxed.substring(at)
    }
}
