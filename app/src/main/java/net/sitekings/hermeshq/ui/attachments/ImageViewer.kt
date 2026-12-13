package net.sitekings.hermeshq.ui.attachments

import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.chat.attachments.AttachmentLimits
import net.sitekings.hermeshq.chat.attachments.MessageAttachment
import kotlin.math.abs

/**
 * Full-screen photos (spec §9): paging across the message's photos, pinch to 5×, double-tap 2.5×, drag down or up to
 * close when not zoomed, Share and Save.
 */
@Composable
fun ImageViewer(images: List<MessageAttachment>, start: Int, media: ChatMediaContext, onDismiss: () -> Unit) {
    if (images.isEmpty()) return
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage = start.coerceIn(0, images.lastIndex)) { images.size }
    val drag = remember { Animatable(0f) }
    val closeAt = with(LocalDensity.current) { 120.dp.toPx() }
    var zoomed by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = (1f - abs(drag.value) / (closeAt * 3)).coerceIn(0.3f, 1f)))
                .draggable(
                    rememberDraggableState { d -> scope.launch { drag.snapTo(drag.value + d) } },
                    Orientation.Vertical, enabled = !zoomed,
                    onDragStopped = { v -> if (abs(drag.value) > closeAt || abs(v) > 2_500f) onDismiss() else drag.animateTo(0f) },
                ),
        ) {
            HorizontalPager(pager, Modifier.fillMaxSize().graphicsLayer { translationY = drag.value }, userScrollEnabled = !zoomed, key = { it }) { page ->
                ZoomablePhoto(images[page], media) { zoomed = it }
            }
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().background(Color.Black.copy(alpha = 0.35f)).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = onDismiss) { Text("Close", color = Color.White) }
                if (images.size > 1) Text("${pager.currentPage + 1} of ${images.size}", color = Color.White, fontSize = 15.sp)
                Row {
                    val current = images[pager.currentPage]
                    TextButton(onClick = {
                        scope.launch {
                            val file = runCatching { media.originalFile(current, AttachmentLimits.IMAGE_DOWNLOAD_BYTES) }.getOrNull()
                            if (file == null) { Toast.makeText(ctx, "Couldn’t load this photo.", Toast.LENGTH_SHORT).show(); return@launch }
                            MediaIntents.share(ctx, MediaIntents.shareCopy(ctx, file, current.name), current.name)
                        }
                    }) { Text("Share", color = Color.White) }
                    if (MediaIntents.canSave) TextButton(onClick = {
                        scope.launch {
                            val file = runCatching { media.originalFile(current, AttachmentLimits.IMAGE_DOWNLOAD_BYTES) }.getOrNull()
                            val ok = file != null && MediaIntents.saveToPhotos(ctx, file, current.name)
                            Toast.makeText(ctx, if (ok) "Saved to Photos" else "Couldn’t save this photo.", Toast.LENGTH_SHORT).show()
                        }
                    }) { Text("Save", color = Color.White) }
                }
            }
        }
    }
}

@Composable
private fun ZoomablePhoto(a: MessageAttachment, media: ChatMediaContext, onZoomed: (Boolean) -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    fun set(s: Float, o: Offset) {
        scale = s.coerceIn(1f, 5f)
        offset = if (scale == 1f) Offset.Zero else o
        onZoomed(scale > 1f)
    }
    Box(
        Modifier.fillMaxSize()
            .pointerInput(a) {
                detectTapGestures(onDoubleTap = { tap ->
                    if (scale > 1f) set(1f, Offset.Zero)
                    else set(2.5f, (Offset(size.width / 2f, size.height / 2f) - tap) * 1.5f)
                })
            }
            .pointerInput(a) {
                // Pinch always; one-finger pan only while zoomed, so the pager and the close drag get it otherwise.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pinching = event.changes.count { it.pressed } > 1
                        if (pinching || scale > 1f) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val s = (scale * zoom).coerceIn(1f, 5f)
                            val maxX = size.width * (s - 1) / 2
                            val maxY = size.height * (s - 1) / 2
                            val o = offset + pan
                            set(s, Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY)))
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        Alignment.Center,
    ) {
        MediaImage(
            a, 2048,
            Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
            ContentScale.Fit,
            backdrop = Color.Transparent,
        )
    }
}

private fun androidx.compose.ui.input.pointer.PointerInputChange.positionChanged() = position != previousPosition
