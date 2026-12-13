package net.sitekings.hermeshq.ui.attachments

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.chat.attachments.AttachmentHydration
import net.sitekings.hermeshq.chat.attachments.MediaKinds
import net.sitekings.hermeshq.chat.attachments.MediaLayout
import net.sitekings.hermeshq.chat.attachments.MediaLoadError
import net.sitekings.hermeshq.chat.attachments.MediaRefs
import net.sitekings.hermeshq.chat.attachments.MessageAttachment
import net.sitekings.hermeshq.chat.attachments.UploadState
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.ui.LocalChatColors
import java.io.File

/** A local file's picture (tray tiles, your sent bubble before the stored row). */
@Composable
fun LocalImage(file: File, px: Int, modifier: Modifier, scale: ContentScale) {
    val media = LocalChatMedia.current ?: return
    var bmp by remember(file) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file, px) { bmp = runCatching { media.center.media.local(file, px) }.getOrNull() }
    bmp?.let { Image(it.asImageBitmap(), null, modifier, contentScale = scale) }
}

/**
 * One picture of a message (spec §7.4): the frame first, a spinner after 0.6 s, then the picture; on failure a retry
 * tile (tap, or the gateway reconnecting, tries again). A picture the gateway refuses reports [onUnavailable].
 */
@Composable
fun MediaImage(
    a: MessageAttachment,
    px: Int,
    modifier: Modifier,
    scale: ContentScale = ContentScale.Crop,
    onUnavailable: ((String) -> Unit)? = null,
    backdrop: Color = LocalChatColors.current.codeBackground,
) {
    val media = LocalChatMedia.current ?: return
    val colors = LocalChatColors.current
    val local = (a.source as? MessageAttachment.Source.Local)?.file
    val path = a.gatewayPath
    var bmp by remember(a.source) { mutableStateOf(path?.let { media.center.media.cached(MediaLoaderKeys.key(media, it), px) }) }
    var failed by remember(a.source) { mutableStateOf(false) }
    var spinner by remember(a.source) { mutableStateOf(false) }
    var attempt by remember(a.source) { mutableIntStateOf(0) }
    val ready by media.center.readyCount.collectAsState()
    var failedAt by remember(a.source) { mutableStateOf<Int?>(null) }
    // Once per trigger: the gateway reconnecting retries a picture that failed (spec §7.4).
    LaunchedEffect(ready) { if (failedAt != null && ready != failedAt) attempt++ }
    LaunchedEffect(a.source, attempt) {
        if (bmp != null) return@LaunchedEffect
        failed = false; failedAt = null
        val timer = launch { delay(600); spinner = true }
        try {
            bmp = when {
                local != null -> media.center.media.local(local, px)
                path != null -> media.center.media.image(media.profile, path, media.storedId, px)
                else -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: MediaLoadError) {
            val words = e.unavailableWords
            if (words != null && onUnavailable != null) onUnavailable(words) else { failed = true; failedAt = ready }
        } catch (e: Exception) {
            failed = true; failedAt = ready
        } finally {
            timer.cancel(); spinner = false
        }
    }
    Box(modifier.background(backdrop), Alignment.Center) {
        val b = bmp
        when {
            b != null -> Image(b.asImageBitmap(), a.name, Modifier.fillMaxSize(), contentScale = scale,
                alignment = if (scale == ContentScale.Crop) Alignment.TopCenter else Alignment.Center)
            failed -> Column(
                Modifier.fillMaxSize().clickable { attempt++ }.semantics { contentDescription = "Couldn't load ${a.name}. Tap to try again." },
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("↻", fontSize = 22.sp, color = colors.secondaryText)
                Text("Couldn't load photo", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text("Tap to try again", fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
            }
            spinner -> net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(16.dp), strokeWidth = 2.dp)
        }
    }
}

internal object MediaLoaderKeys {
    fun key(media: ChatMediaContext, path: String) = net.sitekings.hermeshq.chat.attachments.MediaLoader.gatewayKey(media.profile, path)
}

/** Photos as one frame (one photo) or a two-column grid with "+N" on the 4th tile (spec §7.3). */
@Composable
fun PhotoGrid(
    images: List<MessageAttachment>,
    maxWidth: Dp,
    upload: (MessageAttachment) -> UploadState? = { null },
    onOpen: (Int) -> Unit,
) {
    val radius = RoundedCornerShape(12.dp)
    val sep = LocalChatColors.current.secondaryText.copy(alpha = 0.25f)
    @Composable
    fun tile(i: Int, w: Dp, h: Dp, extra: Int = 0) {
        val a = images[i]
        Box(
            Modifier.size(w, h).clip(radius).border(0.5.dp, sep, radius).clickable { onOpen(i) }
                .semantics { contentDescription = "Photo, ${a.name}" + if (extra > 0) ", and $extra more" else "" },
        ) {
            MediaImage(a, (maxOf(w.value, h.value) * 3).toInt(), Modifier.fillMaxSize())
            upload(a)?.let { Box(Modifier.fillMaxSize(), Alignment.Center) { UploadOverlay(it) } }
            if (extra > 0) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), Alignment.Center) {
                Text("+$extra", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
    if (images.size == 1) {
        val a = images[0]
        val (w, h) = MediaLayout.single(maxWidth.value, a.pixelWidth, a.pixelHeight)
        tile(0, w.dp, h.dp)
        return
    }
    val width = minOf(maxWidth.value, 520f)
    val side = MediaLayout.tileSide(width).dp
    val shown = MediaLayout.shownTiles(images.size)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        var i = 0
        if (shown == 3) { tile(0, side * 2 + 8.dp, side); i = 1 }
        while (i < shown) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tile(i, side, side, if (i == 3) MediaLayout.extra(images.size) else 0)
                if (i + 1 < shown) tile(i + 1, side, side, if (i + 1 == 3) MediaLayout.extra(images.size) else 0)
            }
            i += 2
        }
    }
}

/**
 * A file row (spec §7.3): kind badge, name, "PDF · 2.4 MB". Tap downloads it through the gateway and opens it in an app
 * (pictures open in the viewer); folders are not tappable.
 */
@Composable
fun FileRow(a: MessageAttachment, mine: Boolean, detailOverride: String? = null, onOpenImage: (() -> Unit)? = null) {
    val media = LocalChatMedia.current
    val ctx = LocalContext.current
    val colors = LocalChatColors.current
    val scope = rememberCoroutineScope()
    var busy by remember(a.source) { mutableStateOf(false) }
    val ink = if (mine) colors.onUserBubble else colors.onBotBubble
    val sub = if (mine) colors.onUserBubble.copy(alpha = 0.75f) else colors.secondaryText
    val fill = if (mine) Color.White.copy(alpha = 0.22f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
    val tappable = a.kind != MessageAttachment.Kind.FOLDER && media != null
    val detail = when {
        busy -> "Downloading…"
        detailOverride != null -> detailOverride
        a.kind == MessageAttachment.Kind.FOLDER -> "Folder"
        else -> MediaKinds.detail(a.name, a.byteSize)
    }
    Row(
        Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(14.dp))
            .then(if (tappable) Modifier.clickable(enabled = !busy) {
                if (onOpenImage != null && MediaKinds.isImage(a.name)) { onOpenImage(); return@clickable }
                busy = true
                scope.launch {
                    val file = runCatching { media!!.namedFile(a) }.getOrNull()
                    busy = false
                    if (file != null) MediaIntents.open(ctx, file, a.name)
                    else Toast.makeText(ctx, "Couldn’t download “${a.name}”.", Toast.LENGTH_SHORT).show()
                }
            } else Modifier)
            .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)
            .semantics { contentDescription = "File, ${a.name}, $detail" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (a.kind == MessageAttachment.Kind.FOLDER) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).background(fill), Alignment.Center) { Text("DIR", color = ink, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
        } else {
            KindBadge(a.name, Modifier.size(40.dp), fill, ink, circle = true)
        }
        Column(Modifier.padding(start = 10.dp)) {
            Text(a.name, color = ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, color = sub, fontSize = 12.sp, maxLines = 1)
        }
    }
}

/** Your message's photos and files (spec §7.3), drawn above its words; tapping a photo opens the viewer on it. */
@Composable
fun MessageAttachments(m: ChatMessage) {
    val all = remember(m.localAttachments, m.attachmentRefs) { AttachmentHydration.of(m) }
    if (all.isEmpty() || LocalChatMedia.current == null) return
    val media = LocalChatMedia.current!!
    val items by media.center.items.collectAsState()
    val colors = LocalChatColors.current
    var viewer by remember { mutableStateOf<Int?>(null) }
    val images = all.filter { it.kind == MessageAttachment.Kind.IMAGE }
    val files = all.filter { it.kind != MessageAttachment.Kind.IMAGE }
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(vertical = 2.dp)) {
        if (images.isNotEmpty()) BoxWithConstraints(Modifier.widthIn(max = 320.dp)) {
            PhotoGrid(images, minOf(maxWidth, 320.dp), upload = { a ->
                (a.source as? MessageAttachment.Source.Local)?.let { items[it.draftId]?.upload }
                    ?.takeIf { it is UploadState.Uploading || it is UploadState.Failed }
            }) { viewer = it }
        }
        if (files.isNotEmpty()) Column(
            Modifier.clip(RoundedCornerShape(18.dp)).background(colors.userBubble).padding(2.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) { files.forEach { FileRow(it, mine = true) } }
    }
    viewer?.let { ImageViewer(images, it, media) { viewer = null } }
}

/** A reply paragraph that is only media (spec §7.5): its pictures as a grid (max 280 dp) and its files as rows. */
@Composable
fun ReplyMedia(all: List<MessageAttachment>) {
    val media = LocalChatMedia.current ?: return
    var viewer by remember { mutableStateOf<Int?>(null) }
    var unavailable by remember(all) { mutableStateOf<Map<String, String>>(emptyMap()) }
    val images = all.filter { it.kind == MessageAttachment.Kind.IMAGE && it.gatewayPath !in unavailable }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (images.size == 1) {
            val a = images[0]
            val (w, h) = MediaLayout.single(280f, a.pixelWidth, a.pixelHeight)
            MediaImage(a, (w * 3).toInt(), Modifier.size(w.dp, h.dp).clip(RoundedCornerShape(12.dp)).clickable { viewer = 0 },
                onUnavailable = { words -> unavailable = unavailable + ((a.gatewayPath ?: "") to words) })
        } else if (images.isNotEmpty()) {
            PhotoGrid(images, 280.dp) { viewer = it }
        }
        all.filter { it.kind != MessageAttachment.Kind.IMAGE || it.gatewayPath in unavailable }.forEach { a ->
            FileRow(a, mine = false, detailOverride = unavailable[a.gatewayPath],
                onOpenImage = images.indexOf(a).takeIf { it >= 0 }?.let { i -> { viewer = i } })
        }
    }
    viewer?.let { ImageViewer(images, it, media) { viewer = null } }
}

/**
 * Inline media links in a reply (`#media:` and file paths): tapping one opens the viewer or the file. Null outside a
 * chat (links then stay plain text). Other links go to [LocalUriHandler]'s handler.
 */
@Composable
fun rememberMediaLinkHandler(): UriHandler? {
    val media = LocalChatMedia.current ?: return null
    val fallback = LocalUriHandler.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var image by remember { mutableStateOf<MessageAttachment?>(null) }
    image?.let { ImageViewer(listOf(it), 0, media) { image = null } }
    return remember(media, fallback) {
        object : UriHandler {
            override fun openUri(uri: String) {
                val path = MediaRefs.gatewayPath(uri) ?: return fallback.openUri(uri)
                val a = MediaRefs.attachment(path)
                if (a.kind == MessageAttachment.Kind.IMAGE) { image = a; return }
                scope.launch {
                    val file = runCatching { media.namedFile(a) }.getOrNull()
                    if (file != null) MediaIntents.open(ctx, file, a.name)
                    else Toast.makeText(ctx, "Couldn’t download “${a.name}”.", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}
