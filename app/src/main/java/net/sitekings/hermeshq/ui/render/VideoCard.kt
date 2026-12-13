package net.sitekings.hermeshq.ui.render

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.ViewGroup
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.chat.attachments.MediaKinds
import net.sitekings.hermeshq.chat.attachments.MediaLoadError
import net.sitekings.hermeshq.chat.attachments.MessageAttachment
import net.sitekings.hermeshq.ui.attachments.LocalChatMedia
import net.sitekings.hermeshq.ui.attachments.MediaIntents
import net.sitekings.hermeshq.ui.kit.ActivitySpinner
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap
import java.io.File

/** Inline video limits and words (upstream InlineVideoCardView). */
object InlineVideo {
    /** Read ahead for the poster when the file is at most this big; larger ones wait for a tap. */
    const val PREFETCH_CEILING = 64L * 1024 * 1024
    /** Never downloaded past this. */
    const val DOWNLOAD_CEILING = 512L * 1024 * 1024

    /** h:mm:ss, else m:ss. */
    fun formatDuration(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    /** "MP4 · 0:45 · 4.2 MB". */
    fun detail(name: String, durationMs: Long?, bytes: Long?): String = listOfNotNull(
        MediaKinds.typeWord(name) ?: "Video",
        durationMs?.let(::formatDuration),
        bytes?.takeIf { it > 0 }?.let(MediaKinds::sizeText),
    ).joinToString(" · ")

    /** One inline video plays at a time: the card that starts takes the turn from the one before. */
    val playing = MutableStateFlow<String?>(null)
}

private sealed class VideoState {
    data object LoadingPoster : VideoState()
    data class Ready(val file: File, val poster: ImageBitmap?, val durationMs: Long?) : VideoState()
    data object NeedsTap : VideoState()
    data object Downloading : VideoState()
    data class Unplayable(val file: File) : VideoState()
    data class Unavailable(val words: String) : VideoState()
    data object Failed : VideoState()
}

private suspend fun probe(file: File): Pair<ImageBitmap?, Long?>? = withContext(Dispatchers.IO) {
    val r = MediaMetadataRetriever()
    try {
        r.setDataSource(file.absolutePath)
        val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        val hasVideo = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
        if (!hasVideo) return@withContext null
        val frame = runCatching { r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) }.getOrNull()
        frame?.asImageBitmap() to duration
    } catch (e: RuntimeException) {
        null
    } finally {
        runCatching { r.release() }
    }
}

/**
 * A video a reply names (upstream InlineVideoCardView): a 16:9 stage with the first frame, its length and a play
 * badge; plays in place with play/pause, scrubbing, mute and Expand to the full player; a file over 64 MB waits for a
 * tap, one over 512 MB is not fetched; the footer names the file with its type, length and size.
 */
@Composable
fun VideoCard(a: MessageAttachment) {
    val media = LocalChatMedia.current ?: return
    val ctx = LocalContext.current
    val key = a.gatewayPath ?: a.name
    var state by remember(key) { mutableStateOf<VideoState>(VideoState.LoadingPoster) }
    var attempt by remember(key) { mutableStateOf(0) }
    var tapped by remember(key) { mutableStateOf(false) }
    var inline by remember(key) { mutableStateOf(false) }
    var full by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key, attempt, tapped) {
        state = if (tapped) VideoState.Downloading else VideoState.LoadingPoster
        state = try {
            val file = media.originalFile(a, if (tapped) InlineVideo.DOWNLOAD_CEILING else InlineVideo.PREFETCH_CEILING)
            if (file == null) VideoState.Unavailable("Video · not on your gateway")
            else probe(file)?.let { (poster, duration) -> VideoState.Ready(file, poster, duration) } ?: VideoState.Unplayable(file)
        } catch (e: MediaLoadError) {
            when (e.kind) {
                MediaLoadError.Kind.TOO_LARGE -> if (tapped) VideoState.Unavailable("Video · larger than 512 MB") else VideoState.NeedsTap
                MediaLoadError.Kind.PRIVATE -> VideoState.Unavailable("Video · your gateway keeps this file private")
                MediaLoadError.Kind.NOT_FOUND -> VideoState.Unavailable("Video · not on your gateway")
                else -> VideoState.Failed
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            VideoState.Failed
        }
    }
    val ready = state as? VideoState.Ready
    val player = remember(key, ready?.file) {
        ready?.let { r -> ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(Uri.fromFile(r.file))); prepare() } }
    }
    DisposableEffect(player) { onDispose { player?.release() } }
    val active by InlineVideo.playing.collectAsState()
    LaunchedEffect(active) { if (active != key && player?.isPlaying == true) player.pause() }

    val shape = RoundedCornerShape(12.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val w = minOf(maxWidth, 340.dp)
        val stageH = (w * 9f / 16f).coerceIn(150.dp, 200.dp)
        Column(Modifier.width(w).clip(shape).background(HQColors.fill3)) {
            Box(Modifier.fillMaxWidth().height(stageH).background(Color.Black), Alignment.Center) {
                when (val s = state) {
                    is VideoState.Ready -> {
                        if (inline && player != null && !full) {
                            AndroidView({ c ->
                                PlayerView(c).apply {
                                    useController = false
                                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                                }
                            }, Modifier.fillMaxSize(), update = { it.player = player })
                            InlineControls(player, onExpand = { full = true })
                        } else {
                            s.poster?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                            Box(Modifier.fillMaxSize().tap {
                                inline = true; InlineVideo.playing.value = key; player?.play()
                            }.semantics { contentDescription = "Play ${a.name}" }, Alignment.Center) {
                                Box(Modifier.size(52.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), Alignment.Center) {
                                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(32.dp))
                                }
                            }
                            s.durationMs?.let {
                                Text(InlineVideo.formatDuration(it), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(RoundedCornerShape(6.dp))
                                        .background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 2.dp))
                            }
                        }
                    }
                    VideoState.LoadingPoster, VideoState.Downloading -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ActivitySpinner(color = Color.White)
                        if (s == VideoState.Downloading) Text("Downloading…", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                    VideoState.NeedsTap -> StageWords("Video · Tap to load", Icons.Rounded.PlayArrow) { tapped = true }
                    is VideoState.Unplayable -> StageWords("${a.name.substringAfterLast('.', "Video").uppercase()} · Tap to open", null) {
                        MediaIntents.open(ctx, s.file, a.name)
                    }
                    is VideoState.Unavailable -> StageWords(s.words, null, null)
                    VideoState.Failed -> StageWords("Couldn’t load video · Retry", Icons.Rounded.Refresh) { attempt++ }
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(a.name, style = HQType.subheadline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = when (val s = state) {
                    is VideoState.Ready -> InlineVideo.detail(a.name, s.durationMs, s.file.length())
                    else -> InlineVideo.detail(a.name, null, null)
                }
                Text(detail, style = HQType.caption1, color = HQColors.label2, maxLines = 1)
            }
        }
    }
    if (full && player != null) {
        Dialog({ full = false }, DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AndroidView({ c ->
                    PlayerView(c).apply {
                        useController = true
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    }
                }, Modifier.fillMaxSize(), update = { it.player = player })
                Text("Done", color = Color.White, style = HQType.headline,
                    modifier = Modifier.align(Alignment.TopStart).padding(16.dp).tap { full = false }.padding(8.dp))
            }
        }
    }
}

@Composable
private fun StageWords(words: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, onTap: (() -> Unit)?) {
    Row(Modifier.fillMaxSize().then(if (onTap != null) Modifier.tap(onClick = onTap) else Modifier).padding(16.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, tint = Color.White, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
        Text(words, color = Color.White, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun InlineControls(player: ExoPlayer, onExpand: () -> Unit) {
    var playing by remember { mutableStateOf(player.isPlaying) }
    var muted by remember { mutableStateOf(player.volume == 0f) }
    var position by remember { mutableLongStateOf(player.currentPosition) }
    var duration by remember { mutableLongStateOf(player.duration.coerceAtLeast(0)) }
    var scrub by remember { mutableFloatStateOf(-1f) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    LaunchedEffect(player) {
        while (true) { position = player.currentPosition; duration = player.duration.coerceAtLeast(0); delay(250) }
    }
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", tint = Color.White,
                modifier = Modifier.size(36.dp).tap {
                    if (player.isPlaying) player.pause() else {
                        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                        player.play()
                    }
                }.padding(6.dp))
            Slider(
                value = if (scrub >= 0) scrub else if (duration > 0) position.toFloat() / duration else 0f,
                onValueChange = { scrub = it }, onValueChangeFinished = { player.seekTo((scrub * duration).toLong()); scrub = -1f },
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.35f)),
                modifier = Modifier.weight(1f).height(28.dp),
            )
            Text(InlineVideo.formatDuration(position), color = Color.White, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp))
            Icon(if (muted) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp, if (muted) "Unmute" else "Mute", tint = Color.White,
                modifier = Modifier.size(32.dp).tap { muted = !muted; player.volume = if (muted) 0f else 1f }.padding(6.dp))
            Icon(Icons.Rounded.OpenInFull, "Expand", tint = Color.White, modifier = Modifier.size(32.dp).tap(onClick = onExpand).padding(7.dp))
        }
    }
}
