package net.sitekings.hermeshq.ui.more

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.more.MoreState
import net.sitekings.hermeshq.more.PluginPage
import net.sitekings.hermeshq.more.PluginPageBridge
import net.sitekings.hermeshq.more.PluginPagesMore
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQChip
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

/**
 * A dashboard plugin's page (upstream `PluginWebPageController`): the plugin's own bundle in a WebView on a private
 * origin, under HQ's page plugin host. The page reaches only its own plugin's routes, through HQ's signed-in client; the
 * WebView never holds the gateway's cookies.
 */
@Composable
fun PluginPageScreen(model: AppModel, name: String, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val more = MoreState.forModel(model)
    val st by (more?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(MoreState.State()) }).collectAsState()
    val bots = more?.bots()?.map { it.profile } ?: listOf("default")
    val merged = PluginPagesMore.merge(st.pluginPages, bots).firstOrNull { it.page.name == name }
    var profile by rememberSaveable(name) { mutableStateOf<String?>(null) }
    val chosen = profile?.takeIf { merged?.profiles?.contains(it) == true } ?: merged?.profiles?.firstOrNull()
    var reloads by remember { mutableIntStateOf(0) }
    val http = model.connection?.http
    MorePage(merged?.page?.label ?: "Plugin Page", onBack, actions = {
        if (merged != null) GlassCircleButton(Icons.Filled.Refresh, "Reload") { reloads++ }
    }) {
        val page = merged?.page
        if (page == null || chosen == null || http == null) {
            PageState("Page Not Available", "This plugin page isn’t on this gateway any more.", Icons.Filled.WarningAmber)
            return@MorePage
        }
        if (merged.profiles.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            merged.profiles.forEach { p -> HQChip(model.ownerName(p), p == chosen) { profile = p } }
        }
        Box(Modifier.fillMaxSize().padding(bottom = TabBarClearance)) {
            PluginWeb(http, page, chosen, LocalHQDark.current, reloads)
        }
    }
}

private sealed class WebPhase { data object Loading : WebPhase(); data object Ready : WebPhase(); data class Failed(val title: String, val words: String) : WebPhase() }

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PluginWeb(http: GatewayHttp, page: PluginPage, profile: String, dark: Boolean, reloads: Int) {
    var phase by remember(page.name, profile, reloads) { mutableStateOf<WebPhase>(WebPhase.Loading) }
    val bg = MaterialTheme.colorScheme.background.toArgb()
    val vars = themeCss(dark)
    val host = remember(page.name, profile, reloads) { PluginHost(http, page, profile, vars) { phase = it } }
    LaunchedEffect(host) { delay(15_000); if (phase == WebPhase.Loading) phase = WebPhase.Failed("${page.label} Didn’t Start", "Its page took too long to load.") }
    DisposableEffect(host) { onDispose { host.close() } }
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { ctx -> host.makeView(ctx, bg) }, update = { }, modifier = Modifier.fillMaxSize())
        when (val p = phase) {
            WebPhase.Loading -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { PageState("Loading ${page.label}…", spinner = true) }
            is WebPhase.Failed -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { PageState(p.title, p.words, Icons.Filled.WarningAmber) }
            WebPhase.Ready -> {}
        }
    }
}

/** The host's CSS variables from HQ's palette (upstream `PluginPageTheme.css`). */
private fun themeCss(dark: Boolean): String {
    val v = if (dark) listOf(
        "--hq-scheme" to "dark", "--hq-bg" to "rgba(0,0,0,1)", "--hq-card" to "rgba(28,28,30,1)", "--hq-label" to "rgba(255,255,255,1)",
        "--hq-label2" to "rgba(235,235,245,0.6)", "--hq-label3" to "rgba(235,235,245,0.3)", "--hq-separator" to "rgba(84,84,88,0.6)",
        "--hq-tint" to "rgba(74,132,254,1)", "--hq-tint-text" to "rgba(100,152,255,1)", "--hq-on-tint" to "rgba(255,255,255,1)",
        "--hq-fill" to "rgba(118,118,128,0.24)", "--hq-segment" to "rgba(255,255,255,0.18)", "--hq-red" to "rgba(255,69,58,1)",
        "--hq-orange" to "rgba(255,159,10,1)", "--hq-green" to "rgba(48,209,88,1)", "--hq-glass" to "rgba(28,28,30,0.72)",
        "--hq-glass-edge" to "rgba(255,255,255,0.16)",
    ) else listOf(
        "--hq-scheme" to "light", "--hq-bg" to "rgba(242,242,247,1)", "--hq-card" to "rgba(255,255,255,1)", "--hq-label" to "rgba(31,35,40,0.94)",
        "--hq-label2" to "rgba(31,35,40,0.74)", "--hq-label3" to "rgba(60,60,67,0.3)", "--hq-separator" to "rgba(60,60,67,0.29)",
        "--hq-tint" to "rgba(0,83,253,1)", "--hq-tint-text" to "rgba(0,64,221,1)", "--hq-on-tint" to "rgba(255,255,255,1)",
        "--hq-fill" to "rgba(118,118,128,0.12)", "--hq-segment" to "rgba(255,255,255,1)", "--hq-red" to "rgba(215,0,21,1)",
        "--hq-orange" to "rgba(255,149,0,1)", "--hq-green" to "rgba(52,199,89,1)", "--hq-glass" to "rgba(255,255,255,0.72)",
        "--hq-glass-edge" to "rgba(0,0,0,0.08)",
    )
    val all = v + listOf("--hq-radius" to "20px", "--hq-card-border" to "0 solid transparent", "--hq-page-pad" to "16px", "--hq-body-size" to "15px", "--hq-text-min" to "0px")
    return ":root{" + all.joinToString("") { "${it.first}:${it.second};" } + "color-scheme:${if (dark) "dark" else "light"};}" +
        "*{scrollbar-width:none!important}::-webkit-scrollbar{display:none!important;width:0!important;height:0!important}"
}

/** The WebView's private origin, its file server and the `hq` / `hqNote` bridge. */
private class PluginHost(
    private val http: GatewayHttp, private val page: PluginPage, private val profile: String, private val vars: String,
    private val onPhase: (WebPhase) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    @Volatile private var closed = false
    private var cacheDir: File? = null
    private val readOnly = false

    private val pagePath: String get() = page.tabPath.let { if (it.startsWith("/")) it else "/$it" }
    private val entryPath get() = PluginPage.assetPath(page.name, page.entry, profile)
    private val cssPath get() = page.css?.let { PluginPage.assetPath(page.name, it, profile) }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    fun makeView(ctx: Context, bg: Int): WebView {
        cacheDir = File(ctx.cacheDir, "plugin-pages").apply { mkdirs() }
        val w = WebView(ctx)
        w.setBackgroundColor(bg)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = false
        w.settings.allowFileAccess = false
        w.settings.allowContentAccess = false
        w.settings.setGeolocationEnabled(false)
        w.settings.javaScriptCanOpenWindowsAutomatically = false
        w.settings.setSupportMultipleWindows(false)
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)
        w.addJavascriptInterface(Bridge(), "HQBridge")
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = serve(request)
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.scheme == "https" && u.host == HOST) return false
                if (request.hasGesture() && u.scheme in setOf("http", "https", "mailto")) {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                return true
            }
        }
        web = w
        w.loadUrl("https://$HOST$pagePath")
        return w
    }

    fun close() {
        closed = true
        web?.let { it.removeJavascriptInterface("HQBridge"); it.stopLoading(); it.destroy() }
        web = null
    }

    private fun trusted(): Boolean = web?.url?.let { runCatching { Uri.parse(it) }.getOrNull() }?.let { it.scheme == "https" && it.host == HOST } == true

    private fun serve(req: WebResourceRequest): WebResourceResponse? {
        val u = req.url
        if (u.scheme != "https" || u.host != HOST) return respond(403, "text/plain", ByteArray(0))
        val path = u.encodedPath ?: "/"
        val query = u.encodedQuery?.let { "?$it" } ?: ""
        return when {
            path == "/__hq/plugin-host.js" -> asset("plugin-host.js", "application/javascript")
            path == "/__hq/tailwind.js" -> asset("tailwind.js", "application/javascript")
            path == pagePath || path == "/" || path == "/${page.name}" -> respond(200, "text/html", shell().toByteArray())
            else -> {
                val remote = PluginPageBridge.allowedAssetPath(path, query, page.name, profile)
                    ?: if (req.method.equals("GET", true)) PluginPageBridge.allowedPath(path + query, page.name, profile) else null
                remote ?: return respond(404, "text/plain", ByteArray(0))
                val type = if (path == entryPath) "application/javascript" else if (path == cssPath) "text/css" else PluginPageBridge.mimeType(path)
                fetch(remote, type)
            }
        }
    }

    private var hostCss: String? = null
    private fun asset(file: String, type: String): WebResourceResponse? {
        val ctx = web?.context ?: return null
        return runCatching { respond(200, type, ctx.assets.open("pluginhost/$file").use { it.readBytes() }) }.getOrNull()
    }

    private fun fetch(remote: String, type: String): WebResourceResponse {
        if (closed) return respond(404, "text/plain", ByteArray(0))
        val dir = cacheDir ?: return respond(502, "text/plain", ByteArray(0))
        val file = File.createTempFile("asset", ".bin", dir)
        return try {
            val a = runBlocking { http.download(remote.substringBefore('?'), queryPairs(remote), file, 16L shl 20) }
            if (!a.ok) { file.delete(); return respond(a.status, "text/plain", ByteArray(0)) }
            respond(200, type, DeleteOnClose(file))
        } catch (e: Exception) {
            file.delete()
            if (e is kotlinx.coroutines.CancellationException) throw e
            respond(502, "text/plain", ByteArray(0))
        }
    }

    private fun queryPairs(remote: String): List<Pair<String, String>> = remote.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.map {
        java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
    }

    private fun respond(status: Int, type: String, bytes: ByteArray) = respond(status, type, ByteArrayInputStream(bytes))
    private fun respond(status: Int, type: String, body: InputStream): WebResourceResponse {
        val reason = when (status) { 200 -> "OK"; 403 -> "Forbidden"; 404 -> "Not Found"; else -> "Error" }
        return WebResourceResponse(type.substringBefore(';'), "utf-8", status, reason,
            mapOf("Cache-Control" to "no-store", "Content-Security-Policy" to PluginPageBridge.CSP, "X-Content-Type-Options" to "nosniff"), body)
    }

    private fun shell(): String {
        val ctx = web?.context
        val css = hostCss ?: (ctx?.let { runCatching { it.assets.open("pluginhost/plugin-host.css").use { s -> s.readBytes().decodeToString() } }.getOrNull() } ?: "").also { hostCss = it }
        val info = JsonObject(mapOf("name" to JsonPrimitive(page.name), "label" to JsonPrimitive(page.label),
            "profile" to JsonPrimitive(if (profile == "default") "" else profile), "readOnly" to JsonPrimitive(readOnly))).toString()
            .replace("<", "\\u003c")
        val pluginCss = cssPath?.let { "<link rel=\"stylesheet\" href=\"${esc(it)}\">" } ?: ""
        return """<!doctype html>
<html lang="en"><head>
<meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="${PluginPageBridge.CSP}">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<title>${esc(page.label)}</title>
<style id="hq-vars">$vars</style>
<script>$SHIM</script>
<script>window.__HQ_PAGE__ = $info;</script>
<script src="/__hq/tailwind.js"></script>
<style type="text/tailwindcss">$css</style>
$pluginCss
<script src="/__hq/plugin-host.js"></script>
</head><body><div id="root"></div>
<script src="${esc(entryPath)}" data-hermes-profile="${esc(if (profile == "default") "" else profile)}" onerror="window.__HQ_HOST__ &amp;&amp; window.webkit.messageHandlers.hqNote.postMessage({kind:'state',state:'script-error',message:'The page’s script didn’t load.'})"></script>
<script>window.__HQ_HOST__ && window.__HQ_HOST__.bundleRan();</script>
</body></html>"""
    }

    private inner class Bridge {
        /** `hq.postMessage({kind:"fetch",method,path,body})` → `{status, body, words?}` or `{status:0, error}`. */
        @JavascriptInterface
        fun post(id: Int, message: String) {
            main.post {
                if (closed || !trusted()) { reply(id, """{"status":403,"body":"{\"detail\":\"Unauthorized origin\"}"}"""); return@post }
                val m = runCatching { HermesJson.parseToJsonElement(message) as? JsonObject }.getOrNull()
                val raw = (m?.get("path") as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (m == null || (m["kind"] as? JsonPrimitive)?.content != "fetch" || raw == null) { reply(id, """{"status":400,"body":"{\"detail\":\"Bad request\"}"}"""); return@post }
                val method = ((m["method"] as? JsonPrimitive)?.content ?: "GET").uppercase()
                if (!PluginPageBridge.permits(method, page.name, readOnly)) { reply(id, """{"status":403,"body":"{\"detail\":\"This gateway is read-only.\"}"}"""); return@post }
                val path = if (method in PluginPageBridge.methods) PluginPageBridge.allowedPath(raw, page.name, profile) else null
                if (path == null) { reply(id, """{"status":403,"body":"{\"detail\":\"HQ lets a plugin page call only its own plugin’s routes.\"}"}"""); return@post }
                val text = (m["body"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val body: JsonElement? = text?.let { runCatching { HermesJson.parseToJsonElement(it) }.getOrNull() }
                Thread {
                    val out = try {
                        val a = runBlocking { http.request(method, path, body = body, timeoutS = 60) }
                        if (a.ok) JsonObject(mapOf("status" to JsonPrimitive(200), "body" to JsonPrimitive(a.body)))
                        else {
                            if (PluginPageBridge.routeMissing(a.status, a.body)) main.post { onPhase(WebPhase.Failed("${page.label} Needs a Restart", "Restart your gateway so Hermes loads this plugin’s routes.")) }
                            JsonObject(mapOf("status" to JsonPrimitive(a.status), "body" to JsonPrimitive(a.body), "words" to JsonPrimitive("Hermes answered ${a.status}.")))
                        }
                    } catch (e: Exception) {
                        JsonObject(mapOf("status" to JsonPrimitive(0), "error" to JsonPrimitive("HQ couldn’t reach Hermes.")))
                    }
                    main.post { reply(id, out.toString()) }
                }.start()
            }
        }

        /** `hqNote.postMessage({kind:"state", state, message})`: ready, unregistered, script-error, crashed. */
        @JavascriptInterface
        fun note(message: String) {
            main.post {
                if (closed || !trusted()) return@post
                val m = runCatching { HermesJson.parseToJsonElement(message) as? JsonObject }.getOrNull() ?: return@post
                if ((m["kind"] as? JsonPrimitive)?.content != "state") return@post
                val detail = (m["message"] as? JsonPrimitive)?.content?.take(300)
                when ((m["state"] as? JsonPrimitive)?.content) {
                    "ready" -> main.postDelayed({ if (!closed) onPhase(WebPhase.Ready) }, 250)
                    "unregistered" -> onPhase(WebPhase.Failed("${page.label} Didn’t Start", "Its page loaded but never showed itself. It may need a newer version of HQ, or of the plugin."))
                    "script-error" -> onPhase(WebPhase.Failed("${page.label} Didn’t Start", "Its page hit an error while loading" + (detail?.let { ": $it" } ?: ".")))
                    "crashed" -> onPhase(WebPhase.Failed("${page.label} Stopped", "Its page hit an error" + (detail?.let { ": $it" } ?: ".")))
                }
            }
        }
    }

    private fun reply(id: Int, json: String) {
        web?.evaluateJavascript("window.__hqReply && window.__hqReply($id, $json)", null)
    }

    private class DeleteOnClose(private val file: File) : FileInputStream(file) {
        override fun close() { try { super.close() } finally { file.delete() } }
    }

    companion object {
        const val HOST = "hqplugin.invalid"
        private fun esc(t: String) = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

        /** WebKit's message handlers, carried over Android's JavaScript interface (replies come back by id). */
        private const val SHIM = "(function(){var b=window.HQBridge;if(!b)return;var seq=0,wait={};" +
            "window.__hqReply=function(id,r){var w=wait[id];if(!w)return;delete wait[id];w(r);};" +
            "window.webkit={messageHandlers:{hq:{postMessage:function(m){return new Promise(function(res){var id=++seq;wait[id]=res;b.post(id,JSON.stringify(m));});}}," +
            "hqNote:{postMessage:function(m){try{b.note(JSON.stringify(m));}catch(e){}}}}};" +
            "delete window.HQBridge;})();"
    }
}

