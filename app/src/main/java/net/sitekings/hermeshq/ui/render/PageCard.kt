package net.sitekings.hermeshq.ui.render

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.stateDescription
import net.sitekings.hermeshq.ui.kit.glass
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.chat.attachments.MediaKinds
import net.sitekings.hermeshq.chat.attachments.MediaRefs
import net.sitekings.hermeshq.chat.attachments.MessageAttachment
import net.sitekings.hermeshq.ui.attachments.ChatMediaContext
import net.sitekings.hermeshq.ui.attachments.LocalChatMedia
import net.sitekings.hermeshq.ui.attachments.MediaIntents
import net.sitekings.hermeshq.ui.kit.ActivitySpinner
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQSheetColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap
import java.io.ByteArrayInputStream
import java.io.File

/** Where a page lives: its folder on the bot's computer, read through the gateway, and nothing else (upstream HTMLPageSheet). */
object HtmlPages {
    const val HOST = "page.hermes-hq.invalid"
    /** The strict policy for a page's own document: its folder's files, inline scripts and styles, no network (upstream localDocumentCSP). */
    const val CSP = "default-src 'none'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; " +
        "img-src 'self' data: blob:; font-src 'self' data: blob:; media-src 'self' data: blob:; " +
        "connect-src 'none'; frame-src 'none'; object-src 'none'; base-uri 'none'; form-action 'none';"
    const val PAGE_CEILING = 16L shl 20

    /** The gateway path a request on the page's origin names: inside [folder] only (no `..`), else null. */
    fun resolve(folder: String, requestPath: String): String? {
        if (!requestPath.startsWith("/p/")) return null
        val rel = Uri.decode(requestPath.removePrefix("/p/"))
        val parts = rel.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." || it.contains('\\') }) return null
        return folder.trimEnd('/') + "/" + parts.joinToString("/")
    }

    private val titleTag = Regex("""<title[^>]*>([\s\S]*?)</title>""", RegexOption.IGNORE_CASE)

    /** The page's own `<title>`, when it has one. */
    fun title(html: String): String? = titleTag.find(html.take(64 * 1024))?.groupValues?.get(1)
        ?.let { net.sitekings.hermeshq.chat.render.LinkPreviewParsing.decodeEntities(it) }?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null }
}

/** A private origin serving one page and its own folder's files through the gateway; any other address is refused. */
private class PageServer(private val media: ChatMediaContext, private val path: String, private val talkAccent: String? = null) {
    val folder = path.substringBeforeLast('/', "")
    val entry = path.substringAfterLast('/')
    val url = "https://${HtmlPages.HOST}/p/${Uri.encode(entry)}"

    fun serve(req: WebResourceRequest): WebResourceResponse {
        val u = req.url
        if (u.scheme != "https" || u.host != HtmlPages.HOST || !req.method.equals("GET", true)) return respond(403, "text/plain", ByteArray(0))
        val full = HtmlPages.resolve(folder, u.encodedPath ?: "") ?: return respond(404, "text/plain", ByteArray(0))
        val file = runCatching { runBlocking { media.originalFile(MediaRefs.attachment(full), HtmlPages.PAGE_CEILING) } }.getOrNull()
            ?: return respond(404, "text/plain", ByteArray(0))
        val name = full.substringAfterLast('/')
        val type = when (name.substringAfterLast('.', "").lowercase()) {
            "html", "htm" -> "text/html"; "js", "mjs" -> "application/javascript"; "css" -> "text/css"; "svg" -> "image/svg+xml"
            "json" -> "application/json"; "woff2" -> "font/woff2"; "woff" -> "font/woff"; else -> MediaKinds.mime(name)
        }
        // [page-talk] The page itself (not its other files) gets the talk-back and comment scripts first.
        if (talkAccent != null && type == "text/html" && full == folder.trimEnd('/') + "/" + entry) {
            return respond(200, type, PageTalk.inject(file.readText(), talkAccent).toByteArray())
        }
        return respond(200, type, file.readBytes())
    }

    private fun respond(status: Int, type: String, bytes: ByteArray): WebResourceResponse {
        val reason = when (status) { 200 -> "OK"; 403 -> "Forbidden"; else -> "Not Found" }
        return WebResourceResponse(type, "utf-8", status, reason,
            mapOf("Cache-Control" to "no-store", "Content-Security-Policy" to HtmlPages.CSP, "X-Content-Type-Options" to "nosniff"),
            ByteArrayInputStream(bytes))
    }
}

/** A locked-down web view for a page: scripts on, nothing kept, only its own folder, links leave for the browser. */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
private fun pageWebView(
    ctx: Context, server: PageServer, interactive: Boolean, bg: Int, openLink: (String) -> Unit, onTitle: (String?) -> Unit,
    /** [page-talk] The page's posts (raw, untrusted), on the main thread; null: the page doesn't talk. */
    onPost: ((String) -> Unit)? = null,
): WebView {
    val w = WebView(ctx)
    if (onPost != null) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        w.addJavascriptInterface(object {
            @android.webkit.JavascriptInterface
            fun post(message: String) {
                if (message.length > PageTalk.MAX_POST) return
                main.post {
                    // Only the page itself on its private origin (frames are refused by its policy).
                    val at = runCatching { Uri.parse(w.url) }.getOrNull()
                    if (at?.scheme == "https" && at.host == HtmlPages.HOST) onPost(message)
                }
            }
        }, PageTalk.CHANNEL)
    }
    w.setBackgroundColor(bg)
    w.settings.javaScriptEnabled = true
    w.settings.domStorageEnabled = false
    w.settings.databaseEnabled = false
    w.settings.allowFileAccess = false
    w.settings.allowContentAccess = false
    w.settings.setGeolocationEnabled(false)
    w.settings.javaScriptCanOpenWindowsAutomatically = false
    w.settings.setSupportMultipleWindows(false)
    w.settings.loadWithOverviewMode = !interactive
    w.settings.useWideViewPort = !interactive
    android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)
    w.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    if (!interactive) { w.isClickable = false; w.isFocusable = false; w.setOnTouchListener { _, _ -> true }; w.isVerticalScrollBarEnabled = false }
    w.webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse = server.serve(request)
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val u = request.url
            // The page itself (and its own anchors) stays; any other address opens outside it, on a tap only.
            if (u.scheme == "https" && u.host == HtmlPages.HOST && u.encodedPath == Uri.parse(server.url).encodedPath) return false
            if (interactive && request.hasGesture() && u.scheme in setOf("http", "https", "mailto")) openLink(u.toString())
            return true
        }
        override fun onPageFinished(view: WebView, url: String?) { onTitle(view.title?.takeIf { !it.startsWith("https://") }) }
    }
    w.loadUrl(server.url)
    return w
}

private sealed class PageState {
    data object Building : PageState()
    data class Ready(val title: String?) : PageState()
    data object Unavailable : PageState()
}

/**
 * An HTML page a reply shows (upstream PageCardView: `::preview{file=…}` or a `MEDIA:` page alone on its line): a live
 * picture of the page, its name (the page's own title when that differs) and what it is; a tap opens the page.
 */
@Composable
fun PageCard(a: MessageAttachment) {
    val media = LocalChatMedia.current ?: return
    val path = a.gatewayPath ?: return
    var state by remember(path) { mutableStateOf<PageState>(PageState.Building) }
    var attempt by remember(path) { mutableIntStateOf(0) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(path, attempt) {
        state = PageState.Building
        state = try {
            val file = media.originalFile(a, HtmlPages.PAGE_CEILING)
            if (file == null) PageState.Unavailable
            else PageState.Ready(withContext(Dispatchers.IO) { HtmlPages.title(file.readText()) })
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { PageState.Unavailable }
    }
    val shape = RoundedCornerShape(12.dp)
    val ready = state as? PageState.Ready
    val name = ready?.title?.takeIf { it != a.name } ?: a.name
    val hint = when (state) {
        PageState.Building -> "Building page…"
        is PageState.Ready -> "Interactive page · ${a.name}"
        PageState.Unavailable -> "Preview unavailable · Tap to open"
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val w = minOf(maxWidth, 340.dp)
        Column(Modifier.width(w).clip(shape).border(0.5.dp, HQColors.separator, shape).background(HQColors.fill3)
            .tap {
                when (state) {
                    is PageState.Ready -> open = true
                    PageState.Unavailable -> attempt++
                    PageState.Building -> {}
                }
            }.semantics { contentDescription = "Page, $name. $hint" }) {
            Box(Modifier.fillMaxWidth().height(200.dp).background(HQSheetColors.card), Alignment.Center) {
                when (state) {
                    is PageState.Ready -> PagePicture(media, path)
                    PageState.Building -> ActivitySpinner()
                    PageState.Unavailable -> Icon(Icons.Rounded.Description, null, tint = HQColors.label3, modifier = Modifier.size(40.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Description, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, style = HQType.subheadline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(hint, style = HQType.caption1, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Rounded.OpenInFull, null, tint = HQColors.label2, modifier = Modifier.size(14.dp))
            }
        }
    }
    if (open) HtmlPageSheet(media, path, ready?.title ?: a.name, a.name) { open = false }
}

/** The page drawn small and still (taps go to the card). */
@Composable
private fun PagePicture(media: ChatMediaContext, path: String) {
    val bg = HQSheetColors.card.toArgb()
    val server = remember(path) { PageServer(media, path) }
    var view by remember { mutableStateOf<WebView?>(null) }
    DisposableEffect(path) { onDispose { view?.let { it.stopLoading(); it.destroy() }; view = null } }
    AndroidView({ c -> pageWebView(c, server, interactive = false, bg = bg, openLink = {}, onTitle = {}).also { view = it } }, Modifier.fillMaxSize())
}

/**
 * The page opened (upstream HTMLPageSheet): drawn live with its scripts, nothing kept, reading only its own folder;
 * a tapped link opens outside it. Its own title over the file's name. Opened from a chat ([LocalPageTalk]) it talks
 * back: `window.hermes.send` asks the person first with the exact words (nothing is sent without Send), and Comment on
 * the Page names a tapped part of the page for a comment to the chat's bot. ⋯ has Find in Page, Reload and Share….
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HtmlPageSheet(media: ChatMediaContext, path: String, title: String, fileName: String, onClose: () -> Unit) {
    val talk = LocalPageTalk.current
    HQSheet(onDismissRequest = onClose) {
        HtmlPageContent(media, path, title, fileName, talk, onClose)
    }
}

@Composable
internal fun androidx.compose.foundation.layout.ColumnScope.HtmlPageContent(
    media: ChatMediaContext?, path: String, title: String, fileName: String, talk: PageTalkTarget?, onClose: () -> Unit,
) {
    val uri = LocalUriHandler.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val bg = HQSheetColors.page.toArgb()
    val accent = HQColors.tint.let { c -> String.format("#%02x%02x%02x", (c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()) }
    val server = remember(path) { media?.let { PageServer(it, path, talkAccent = if (talk != null) accent else null) } }
    var view by remember { mutableStateOf<WebView?>(null) }
    var shown by remember { mutableStateOf(title) }
    var commenting by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var findCount by remember { mutableIntStateOf(0) }
    var findAt by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<PageTalk.Post.Prompt?>(null) }
    var target by remember { mutableStateOf<PageTalk.Target?>(null) }
    val gate = remember { PageTalk.Gate() }
    fun js(code: String) { view?.evaluateJavascript(code, null) }
    fun ack(id: Int, ok: Boolean, error: String? = null) {
        js("window.__hermesAck&&window.__hermesAck($id,${if (ok) "{ok:true}" else "{ok:false,error:'${error ?: "undelivered"}'}"})")
    }
    fun setCommenting(on: Boolean) {
        if (on == commenting) return
        commenting = on
        js("window.__hqComment&&window.__hqComment.set($on)")
        if (on) status = "Tap anything on the page to comment" else { target = null; if (status?.endsWith("to comment") == true) status = null }
    }
    LaunchedEffect(status) { val s = status; if (s != null && s.endsWith("to comment")) { kotlinx.coroutines.delay(4000); if (status == s) status = null } }
    val onPost: (String) -> Unit = post@{ raw ->
        val t = talk
        when (val p = PageTalk.read(raw)) {
            null -> Unit
            is PageTalk.Post.Escape -> setCommenting(false)
            is PageTalk.Post.Comment -> if (commenting && target == null && t != null) target = p.target
            is PageTalk.Post.Prompt -> {
                if (t == null) { ack(p.id, false, "undelivered"); return@post }
                val refused = gate.check(p.prompt)
                if (refused != null) ack(p.id, false, refused) else asking = p.copy(prompt = p.prompt.trim())
            }
        }
    }
    DisposableEffect(path) { onDispose { view?.let { it.stopLoading(); it.destroy() }; view = null } }
    // The bar: Close, the page's name, Comment (when a chat hears it), ⋯.
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Box(Modifier.size(44.dp).glass(CircleShape, 2.dp).tap(onClick = onClose).semantics { contentDescription = "Close" }.align(Alignment.CenterStart), Alignment.Center) {
            Icon(Icons.Rounded.Close, null, tint = HQColors.label, modifier = Modifier.size(22.dp))
        }
        Text(shown, style = HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).widthIn(max = 200.dp))
        Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (talk != null) Box(
                Modifier.size(44.dp).let { if (commenting) it.clip(CircleShape).background(HQColors.tint) else it.glass(CircleShape, 2.dp) }
                    .tap { setCommenting(!commenting) }
                    .semantics { contentDescription = "Comment on the Page"; if (commenting) stateDescription = "On" }.testTag("page.comment"),
                Alignment.Center,
            ) {
                Icon(if (commenting) Icons.Rounded.ChatBubble else Icons.Rounded.ChatBubbleOutline, null,
                    tint = if (commenting) androidx.compose.ui.graphics.Color.White else HQColors.label, modifier = Modifier.size(20.dp))
            }
            Box {
                Box(Modifier.size(44.dp).glass(CircleShape, 2.dp).tap { more = true }.semantics { contentDescription = "More" }.testTag("page.more"), Alignment.Center) {
                    Icon(Icons.Rounded.MoreHoriz, null, tint = HQColors.label, modifier = Modifier.size(22.dp))
                }
                net.sitekings.hermeshq.ui.kit.HQMenu(more, { more = false }) {
                    net.sitekings.hermeshq.ui.kit.HQMenuItem("Find in Page", Icons.Rounded.Search, modifier = Modifier.testTag("page.find")) {
                        more = false; setCommenting(false); finding = true
                    }
                    net.sitekings.hermeshq.ui.kit.HQMenuItem("Reload", Icons.Rounded.Refresh) { more = false; view?.reload() }
                    net.sitekings.hermeshq.ui.kit.HQMenuDivider()
                    net.sitekings.hermeshq.ui.kit.HQMenuItem("Share…", Icons.Rounded.IosShare, enabled = media != null) {
                        more = false
                        val m = media ?: return@HQMenuItem
                        val a = MediaRefs.attachment(path)
                        scope.launch {
                            val file: File? = runCatching { m.namedFile(a) }.getOrNull()
                            if (file != null) MediaIntents.share(ctx, file, a.name)
                        }
                    }
                }
            }
        }
    }
    if (shown != fileName) Text(fileName, style = HQType.caption1, color = HQColors.label2, maxLines = 1,
        modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 6.dp))
    if (finding) net.sitekings.hermeshq.ui.chat.FindBar(
        findQuery, { q -> findQuery = q; findAt = 0; if (q.isEmpty()) { view?.clearMatches(); findCount = 0 } else view?.findAllAsync(q) },
        if (findQuery.isEmpty()) "" else if (findCount == 0) "No Matches" else "${findAt + 1} of $findCount", findCount,
        onPrev = { view?.findNext(false) }, onNext = { view?.findNext(true) },
        onClose = { finding = false; findQuery = ""; findCount = 0; view?.clearMatches() },
        placeholder = "Find in Page",
    )
    status?.let { Text(it, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.align(Alignment.CenterHorizontally).padding(horizontal = 20.dp, vertical = 4.dp).testTag("page.status")) }
    if (server != null) AndroidView({ c ->
        pageWebView(c, server, interactive = true, bg = bg, openLink = { runCatching { uri.openUri(it) } }, onTitle = { t -> if (t != null) shown = t },
            onPost = if (talk != null) { m -> onPost(m) } else null)
            .also { w ->
                w.setFindListener { active, count, done -> if (done) { findCount = count; findAt = active } }
                view = w
            }
    }, Modifier.fillMaxWidth().weight(1f).height(640.dp))
    else Box(Modifier.fillMaxWidth().weight(1f).height(640.dp))
    target?.let { part ->
        PageCommentBox(part, onSend = { note ->
            val t = talk
            val name = fileName.ifEmpty { "the page" }
            target = null
            if (t == null) { js("window.__hqComment&&window.__hqComment.release()"); status = "Couldn’t send the comment"; return@PageCommentBox }
            // Your own message: the bot gets the part of the page as well, the bubble shows the shorter words.
            val (text, display) = PageTalk.message(note, part, name)
            t.comment(text, display)
            js("window.__hqComment&&window.__hqComment.sent()")
            status = PageTalk.sentStatus(t.botName)
        }, onClose = { target = null; js("window.__hqComment&&window.__hqComment.release()") })
    }
    asking?.let { ask ->
        val t = talk
        val page = shown.ifEmpty { fileName.ifEmpty { "This page" } }
        net.sitekings.hermeshq.ui.kit.HQAlertDialog(
            onDismissRequest = { asking = null; gate.answered(false); ack(ask.id, false, "declined") },
            title = { Text(PageTalk.confirmTitle(t?.botName ?: "the bot")) },
            text = { Text(PageTalk.confirmMessage(page, ask.prompt)) },
            confirmButton = { net.sitekings.hermeshq.ui.kit.HQAlertButton(onClick = {
                asking = null; gate.answered(true)
                if (t == null) { ack(ask.id, false, "undelivered"); return@HQAlertButton }
                t.send(ask.prompt)
                status = PageTalk.sentStatus(t.botName)
                ack(ask.id, true)
            }, modifier = Modifier.testTag("page.send.confirm")) { Text("Send") } },
            dismissButton = { net.sitekings.hermeshq.ui.kit.HQAlertButton(onClick = { asking = null; gate.answered(false); ack(ask.id, false, "declined") }) { Text("Cancel") } },
        )
    }
}

/** The small box that asks for the comment (upstream `PageCommentBox`): the part named, the words, Send Comment. */
@Composable
internal fun PageCommentBox(target: PageTalk.Target, onSend: (String) -> Unit, onClose: () -> Unit) {
    var note by remember { mutableStateOf("") }
    androidx.compose.ui.window.Dialog(onClose) {
        val shape = RoundedCornerShape(20.dp)
        Column(Modifier.width(300.dp).clip(shape).background(net.sitekings.hermeshq.ui.kit.HQMenuColors.plate).padding(14.dp).testTag("page.comment.box")) {
            Text(target.caption, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.Bottom) {
                Box(Modifier.weight(1f)) {
                    net.sitekings.hermeshq.ui.kit.HQTextField(note, { note = it }, "Add a comment", Modifier.testTag("page.comment.field"),
                        singleLine = false, minLines = 1, autoFocus = true)
                }
                val ready = note.isNotBlank()
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(32.dp).clip(CircleShape).background(if (ready) HQColors.tint else HQColors.fill)
                    .tap(enabled = ready) { onSend(note.trim()) }.semantics { contentDescription = "Send Comment" }.testTag("page.comment.send"), Alignment.Center) {
                    Icon(Icons.Rounded.ArrowUpward, null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
