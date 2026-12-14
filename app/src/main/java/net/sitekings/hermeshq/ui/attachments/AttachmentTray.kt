package net.sitekings.hermeshq.ui.attachments
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Folder
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.rounded.Add
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.sitekings.hermeshq.chat.attachments.AttachmentImporter
import net.sitekings.hermeshq.chat.attachments.AttachmentKind
import net.sitekings.hermeshq.chat.attachments.AttachmentLimits
import net.sitekings.hermeshq.chat.attachments.DraftAttachment
import net.sitekings.hermeshq.chat.attachments.MediaKinds
import net.sitekings.hermeshq.chat.attachments.UploadState
import net.sitekings.hermeshq.ui.LocalChatColors

/** A chat's tray, as the composer reads it: the attachments in order and whether Send can go. */
class TrayState(val items: List<DraftAttachment>) {
    val isEmpty get() = items.isEmpty()
    /** No tile still preparing (failed ones don't block: the send retries their upload once). */
    val ready get() = items.none { it.upload is UploadState.Preparing }
}

@Composable
fun rememberTray(media: ChatMediaContext?): TrayState {
    if (media == null) return remember { TrayState(emptyList()) }
    val ids by media.center.tray(media.chatKey).collectAsState()
    val all by media.center.items.collectAsState()
    return remember(ids, all) { TrayState(ids.mapNotNull { all[it] }) }
}

/** The composer's + button: Camera, Photos, Files (spec §4.1). */
@Composable
fun AttachButton(media: ChatMediaContext, enabled: Boolean = true) {
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    fun add(uris: List<Uri>, origin: AttachmentImporter.Origin) {
        if (uris.isNotEmpty()) media.center.add(media.chatKey, media.profile, uris, origin)
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(AttachmentLimits.MAX_PER_PICK)) {
        add(it, AttachmentImporter.Origin.PHOTOS)
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        add(it, AttachmentImporter.Origin.FILES)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = cameraUri
        cameraUri = null
        if (saved && uri != null) add(listOf(uri), AttachmentImporter.Origin.CAMERA)
    }
    Box {
        Box(
            Modifier.size(40.dp).clip(androidx.compose.foundation.shape.CircleShape).background(net.sitekings.hermeshq.ui.kit.HQColors.fill3)
                .clickable(enabled = enabled) { open = true }.semantics { contentDescription = "Attach" },
            Alignment.Center,
        ) {
            androidx.compose.material3.Icon(
                androidx.compose.material.icons.Icons.Rounded.Add, null,
                tint = net.sitekings.hermeshq.ui.kit.HQColors.label, modifier = Modifier.size(24.dp),
            )
        }
        net.sitekings.hermeshq.ui.kit.HQMenu(expanded = open, onDismissRequest = { open = false }) {
            net.sitekings.hermeshq.ui.kit.HQMenuItem("Camera", androidx.compose.material.icons.Icons.Outlined.PhotoCamera) {
                open = false
                val uri = MediaIntents.uri(ctx, MediaIntents.cameraFile(ctx))
                cameraUri = uri
                runCatching { camera.launch(uri) }.onFailure { cameraUri = null }
            }
            net.sitekings.hermeshq.ui.kit.HQMenuItem("Photos", androidx.compose.material.icons.Icons.Outlined.PhotoLibrary) {
                open = false
                photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            net.sitekings.hermeshq.ui.kit.HQMenuItem("Files", androidx.compose.material.icons.Icons.Outlined.Folder) {
                open = false
                files.launch(arrayOf("*/*"))
            }
        }
    }
}

/** Stay mounted after the Add sheet closes, including when the last failed item disappears. */
@Composable
private fun PickError(media: ChatMediaContext) {
    val errors by media.center.pendingPickErrors.collectAsState()
    errors[media.chatKey]?.let { reason ->
        val dismiss = { media.center.consumePickError(media.chatKey) }
        HQAlertDialog(
            onDismissRequest = dismiss,
            title = { Text("Couldn’t Attach") },
            text = { Text(reason) },
            confirmButton = { HQAlertButton(onClick = dismiss) { Text("OK") } },
        )
    }
}

/** The tray above the composer row (spec §6.2): photo and file tiles with remove, upload state and failure menu. */
@Composable
fun AttachmentTray(media: ChatMediaContext, tray: TrayState) {
    androidx.compose.runtime.key(media.center, media.chatKey) { PickError(media) }
    if (tray.isEmpty) return
    var viewer by remember(media) { mutableStateOf<Int?>(null) }
    var failed by remember(media) { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val images = tray.items.filter { it.kind == AttachmentKind.IMAGE && it.localFile != null }
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).horizontalScroll(rememberScrollState())
            .padding(start = 12.dp, end = 12.dp, top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tray.items.forEach { a ->
            TrayTile(a, media,
                onTap = {
                    when {
                        a.upload is UploadState.Failed -> failed = a.id
                        a.kind == AttachmentKind.IMAGE && a.localFile != null -> viewer = images.indexOfFirst { it.id == a.id }.coerceAtLeast(0)
                        a.localFile != null -> MediaIntents.open(ctx, a.localFile, a.name)
                    }
                },
                onRemove = { media.center.remove(a.id) },
            )
        }
    }
    viewer?.let { start ->
        ImageViewer(images.map { it.asMessageAttachment() }, start, media) { viewer = null }
    }
    tray.items.firstOrNull { it.id == failed && it.upload is UploadState.Failed }?.let { a ->
        val f = a.upload as? UploadState.Failed
        HQAlertDialog(
            onDismissRequest = { failed = null },
            title = { Text("Couldn’t upload") },
            text = { Text(f?.reason.orEmpty()) },
            confirmButton = {
                if (f?.retryable == true) HQAlertButton(onClick = { failed = null; media.center.retry(a.id) }) { Text("Try Again") }
            },
            dismissButton = { HQAlertButton(onClick = { failed = null; media.center.remove(a.id) }) { Text("Remove", color = LocalChatColors.current.danger) } },
        )
    }
}

@Composable
private fun TrayTile(a: DraftAttachment, media: ChatMediaContext, onTap: () -> Unit, onRemove: () -> Unit) {
    val colors = LocalChatColors.current
    val shape = RoundedCornerShape(if (a.kind == AttachmentKind.IMAGE) 10.dp else 14.dp)
    val state = when (val u = a.upload) {
        UploadState.Preparing -> "Preparing"
        UploadState.Waiting -> "Waiting for connection"
        is UploadState.Uploading -> "Uploading, ${(u.fraction * 100).toInt()} percent"
        is UploadState.Uploaded -> "Uploaded"
        is UploadState.Failed -> "Couldn’t upload"
    }
    val label = (if (a.kind == AttachmentKind.IMAGE) "Photo, " else "File, ") + a.name.ifEmpty { "preparing" } + ", " + state
    Box(Modifier.padding(top = 8.dp, end = 8.dp)) {
        val base = Modifier.height(64.dp).clip(shape).background(colors.codeBackground)
            .border(0.5.dp, colors.secondaryText.copy(alpha = 0.3f), shape).clickable(onClick = onTap)
            .semantics { contentDescription = label }
        if (a.kind == AttachmentKind.IMAGE || a.upload == UploadState.Preparing) {
            Box(base.size(64.dp), Alignment.Center) {
                a.localFile?.let { f ->
                    LocalImage(f, 192, Modifier.fillMaxSize().alpha(if (a.upload == UploadState.Waiting) 0.6f else 1f), ContentScale.Crop)
                }
                UploadOverlay(a.upload)
            }
        } else {
            Row(base.widthIn(min = 160.dp, max = 240.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                KindBadge(a.name, Modifier.size(40.dp), colors.secondaryText.copy(alpha = 0.15f), colors.secondaryText)
                Column(Modifier.padding(start = 10.dp).weight(1f, fill = false)) {
                    Text(a.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        when (val u = a.upload) {
                            is UploadState.Uploading -> "Uploading… ${(u.fraction * 100).toInt()} %"
                            is UploadState.Failed -> "Couldn’t upload"
                            UploadState.Waiting -> "Waiting for connection"
                            else -> MediaKinds.detail(a.name, a.byteSize)
                        },
                        fontSize = 12.sp, color = if (a.upload is UploadState.Failed) colors.danger else colors.secondaryText, maxLines = 1,
                    )
                }
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-8).dp).size(26.dp).clip(CircleShape)
                .background(colors.secondaryText).clickable(onClick = onRemove)
                .semantics { contentDescription = "Remove ${a.name.ifEmpty { "attachment" }}" },
            Alignment.Center,
        ) { Text("✕", color = MaterialTheme.colorScheme.surface, fontSize = 12.sp) }
    }
}

/** Preparing spinner, upload ring over a scrim, or the failure mark. */
@Composable
fun UploadOverlay(upload: UploadState) {
    when (upload) {
        UploadState.Preparing -> net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(20.dp), strokeWidth = 2.dp)
        is UploadState.Uploading -> Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.3f)), Alignment.Center) {
            CircularProgressIndicator(progress = { upload.fraction }, modifier = Modifier.size(24.dp), color = Color.White, strokeWidth = 2.5.dp)
        }
        is UploadState.Failed -> Box(Modifier.size(24.dp).clip(CircleShape).background(LocalChatColors.current.danger), Alignment.Center) {
            Text("!", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
        else -> Unit
    }
}

/** A file's kind as a short word in a rounded badge (no image assets: the extension says it). */
@Composable
fun KindBadge(name: String, modifier: Modifier, fill: Color, ink: Color, circle: Boolean = false) {
    val word = MediaKinds.typeWord(name)?.take(4) ?: "FILE"
    Box(modifier.clip(if (circle) CircleShape else RoundedCornerShape(10.dp)).background(fill), Alignment.Center) {
        Text(word, color = ink, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.width(36.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
