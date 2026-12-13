package net.sitekings.hermeshq.ui.more

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Web
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.chat.attachments.MediaLoader
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.MoreWorkspaceApi
import net.sitekings.hermeshq.more.MoreWorkspaceRoot
import net.sitekings.hermeshq.more.Tiles
import net.sitekings.hermeshq.more.TilesApi
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.attachments.MediaIntents
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.combinedTap
import net.sitekings.hermeshq.ui.kit.tap
import java.io.File

/**
 * More › Tiles (upstream `PinnedView` / Dashboard): the pins the owner's devices keep in sync, a page at a time, packed
 * as Home Screen widgets. Tap opens; hold offers Unpin, which asks first and writes the synced document back.
 */
@Composable
fun TilesScreen(model: AppModel, onBack: () -> Unit, openChat: (String, String, String) -> Unit) {
    val http = model.connection?.http
    if (http == null) { MorePage("Tiles", onBack) { PageState("Not Connected", "Tiles show once this gateway is connected.") }; return }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember(model) { TilesApi(model) }
    val media = remember(http) { MediaLoader(http, File(context.cacheDir, "more-tiles")) }
    var doc by remember { mutableStateOf<Tiles.Doc?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var page by remember { mutableStateOf(Tiles.MAIN) }
    var open by remember { mutableStateOf<Tiles.Pin?>(null) }
    var dialog by remember { mutableStateOf<MoreDialog?>(null) }
    LaunchedEffect(tick) {
        error = null
        try { doc = api.load() } catch (e: CancellationException) { throw e } catch (e: Exception) { error = MoreWire.reason(e) }
    }
    open?.let { pin -> TileViewer(http, media, pin, { open = null }, openChat); return }

    MorePage("Tiles", onBack, actions = { GlassCircleButton(Icons.Filled.Refresh, "Reload") { tick++ } }) {
        val d = doc
        when {
            d == null && error != null -> FailedState("Can’t Load Tiles", "Tiles", error!!) { tick++ }
            d == null -> PageState("Loading…", spinner = true)
            d.pins.isEmpty() -> PageState("No Tiles", "Pin a page, picture, file or link from Artifacts or a chat on your iPhone, iPad or Mac, and it shows here.", Icons.Filled.PushPin)
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                if (d.pages.size > 1) item {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        d.pages.forEach { p ->
                            val on = p.id == page
                            Box(Modifier.clip(RoundedCornerShape(50)).background(if (on) HQColors.tint else MaterialTheme.colorScheme.surfaceContainer)
                                .tap { page = p.id }.padding(horizontal = 14.dp, vertical = 8.dp)) {
                                Text(p.name, style = HQType.subheadline, color = if (on) Color.White else HQColors.label)
                            }
                        }
                    }
                }
                item {
                    val shown = d.pins.filter { Tiles.pageOf(it, d.pages) == page }
                    if (shown.isEmpty()) NoteRow("Nothing is pinned to this page.")
                    else TileGrid(shown, media, onOpen = { open = it }) { pin ->
                        dialog = MoreDialog("Unpin “${pin.name}”?", "It leaves Tiles on every device signed in to this gateway. The file itself stays.", "Unpin", destructive = true) {
                            scope.launch {
                                try { api.unpin(pin.id); tick++ } catch (e: CancellationException) { throw e } catch (e: Exception) {
                                    dialog = MoreDialog("Couldn’t Unpin", MoreWire.reason(e))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    dialog?.let { MoreConfirm(it) { dialog = null } }
}

@Composable
private fun TileGrid(pins: List<Tiles.Pin>, media: MediaLoader, onOpen: (Tiles.Pin) -> Unit, onUnpin: (Tiles.Pin) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        val columns = if (maxWidth >= 600.dp) 4 else 2
        val gap = 12.dp
        val cell = (maxWidth - gap * (columns - 1)) / columns
        val (cells, rows) = Tiles.place(pins.map { it.size.columns to it.size.rows }, columns)
        Box(Modifier.fillMaxWidth().height(if (rows == 0) 0.dp else cell * rows + gap * (rows - 1))) {
            pins.forEachIndexed { i, pin ->
                val c = cells[i]
                Tile(pin, media, Modifier.offset(x = (cell + gap) * c.column, y = (cell + gap) * c.row)
                    .size(cell * c.columns + gap * (c.columns - 1), cell * c.rows + gap * (c.rows - 1)), { onOpen(pin) }, { onUnpin(pin) })
            }
        }
    }
}

@Composable
private fun Tile(pin: Tiles.Pin, media: MediaLoader, modifier: Modifier, open: () -> Unit, unpin: () -> Unit) {
    var picture by remember(pin.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(pin.id) {
        val path = pin.gatewayPath
        if (pin.kind == Tiles.Kind.IMAGE && path != null) picture = try { media.image(pin.profile, path, pin.sessionId.ifEmpty { null }, 600) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }
    Box(modifier.clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainer).combinedTap(onClick = open, onLongClick = unpin)) {
        picture?.let { Image(it.asImageBitmap(), pin.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        if (picture == null) Icon(when {
            pin.kind == Tiles.Kind.LINK -> Icons.Filled.Link
            pin.kind == Tiles.Kind.IMAGE -> Icons.Filled.Image
            pin.isPage -> Icons.Filled.Web
            else -> Icons.AutoMirrored.Filled.InsertDriveFile
        }, null, tint = HQColors.tint, modifier = Modifier.align(Alignment.Center).size(34.dp))
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color.Black.copy(alpha = if (picture != null) 0.45f else 0f)).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(pin.name, style = HQType.footnote, color = if (picture != null) Color.White else HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A pin opened: a picture, a page (drawn with scripts off), text, or a link handed to the browser. */
@Composable
private fun TileViewer(http: net.sitekings.hermeshq.net.GatewayHttp, media: MediaLoader, pin: Tiles.Pin, onBack: () -> Unit, openChat: (String, String, String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember(pin.profile) { MoreWorkspaceApi(http, pin.profile) }
    var text by remember { mutableStateOf<MoreWorkspaceApi.Text?>(null) }
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val path = pin.gatewayPath
    BackHandler(onBack = onBack)
    LaunchedEffect(pin.id) {
        try {
            when {
                path == null -> Unit
                pin.kind == Tiles.Kind.IMAGE -> picture = media.image(pin.profile, path, pin.sessionId.ifEmpty { null }, 1600)
                pin.isPage || MoreWorkspaceRoot.opening(path) == MoreWorkspaceRoot.Opening.TEXT -> text = api.readText(path)
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = MoreWire.reason(e) }
    }
    fun openOut() {
        if (path == null) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(pin.value))) }; return }
        scope.launch {
            try { MediaIntents.open(context, media.namedFile(pin.profile, path, pin.sessionId.ifEmpty { null }, pin.label), pin.label) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { error = MoreWire.reason(e) }
        }
    }
    MorePage(pin.name, onBack, actions = {
        if (pin.sessionId.isNotEmpty()) GlassCircleButton(Icons.Filled.Dashboard, "Show in Chat") { openChat(pin.sessionId, pin.profile, pin.sessionTitle) }
        GlassCircleButton(Icons.AutoMirrored.Filled.OpenInNew, "Open In…") { openOut() }
    }) {
        when {
            error != null -> FailedState("Can’t Open This Tile", "Tiles", error!!) { error = null; openOut() }
            path == null -> PageState(pin.name, pin.value, Icons.Filled.Language, extra = { Spacer(Modifier.size(12.dp)); GlassTextButton("Open Link", bold = true, tint = HQColors.tint) { openOut() } })
            pin.kind == Tiles.Kind.IMAGE -> picture?.let { Image(it.asImageBitmap(), pin.name, Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.FillWidth) }
                ?: PageState("Loading…", spinner = true)
            pin.isPage -> text?.let { t -> HtmlPage(t.text) } ?: PageState("Loading…", spinner = true)
            MoreWorkspaceRoot.opening(path) == MoreWorkspaceRoot.Opening.TEXT -> text?.let { t ->
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, TabBarClearance)) {
                    if (t.truncated) item { Text(MoreWorkspaceRoot.truncatedNotice(t.byteSize), style = HQType.footnote, color = HQColors.label2) }
                    item { Text(t.text, style = HQType.footnote.copy(fontFamily = FontFamily.Monospace), color = HQColors.label) }
                }
            } ?: PageState("Loading…", spinner = true)
            else -> PageState(pin.name, "Open it in another app on this phone.", Icons.AutoMirrored.Filled.InsertDriveFile,
                extra = { Spacer(Modifier.size(12.dp)); GlassTextButton("Open In…", bold = true, tint = HQColors.tint) { openOut() } })
        }
    }
}

/** A pinned page drawn in a WebView with scripts, file access and network loads off: it shows, it never runs. */
@Composable
private fun HtmlPage(html: String) {
    AndroidView(factory = { c ->
        WebView(c).apply {
            settings.javaScriptEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.blockNetworkLoads = true
            loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        }
    }, modifier = Modifier.fillMaxSize())
}

