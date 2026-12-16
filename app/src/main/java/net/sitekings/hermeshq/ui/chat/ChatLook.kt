package net.sitekings.hermeshq.ui.chat


import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.chat.ChatThread
import net.sitekings.hermeshq.chat.MessageReactions
import net.sitekings.hermeshq.chat.ThreadRules
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.settings.Backdrop
import net.sitekings.hermeshq.settings.BackdropPreset
import net.sitekings.hermeshq.settings.BackdropSource
import net.sitekings.hermeshq.settings.BubbleStyle
import net.sitekings.hermeshq.settings.ChatLookPrefs
import net.sitekings.hermeshq.settings.ChatSwipeLeft
import net.sitekings.hermeshq.settings.LinkBrowser
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.kit.BubbleShape
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQType

// Appearance › Chats in a chat: Chat Bubbles (corners, style, Reply Bubbles, colour), the Chat Background, Tapback
// badges, threads in place, the right-edge swipe and where links open.

/** How this chat draws its bubbles (Appearance › Chats › Chat Bubbles), and whether a background is behind them. */
@Immutable
data class ChatLook(
    val corners: Dp = ChatLookPrefs.DEFAULT_CORNERS.dp,
    val style: BubbleStyle = BubbleStyle.SOLID,
    val plainReplies: Boolean = false,
    val hasBackground: Boolean = false,
    /** Message Reactions on: your badge taps off. */
    val reactions: Boolean = false,
) {
    /** Tinted takes its colours from the Chat Background: without one, messages are solid. */
    val appliedStyle: BubbleStyle get() = if (style == BubbleStyle.TINTED && !hasBackground) BubbleStyle.SOLID else style
}

val LocalChatLook = staticCompositionLocalOf { ChatLook() }

/** A bubble's fill, edge and shadow for its style. */
@Composable
fun Modifier.bubbleFill(mine: Boolean, shape: Shape): Modifier {
    val look = LocalChatLook.current
    val colors = LocalChatColors.current
    val fill = if (mine) colors.userBubble else colors.botBubble
    return when (look.appliedStyle) {
        BubbleStyle.SOLID -> this.clip(shape).background(fill)
        BubbleStyle.GLASS -> this.shadow(3.dp, shape, ambientColor = Color(0x22000000), spotColor = Color(0x22000000))
            .clip(shape).background(fill.copy(alpha = if (mine) 0.82f else 0.7f)).border(0.5.dp, Color.White.copy(alpha = 0.28f), shape)
        BubbleStyle.TINTED -> this.clip(shape).background(fill.copy(alpha = if (mine) 0.78f else 0.62f))
        BubbleStyle.CARD -> if (mine) this.clip(shape).background(fill.copy(alpha = if (look.hasBackground) 0.78f else 1f))
        else this.shadow(2.dp, shape, ambientColor = Color(0x1A000000), spotColor = Color(0x1A000000))
            .clip(shape).background(MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.94f)).border(0.5.dp, HQColors.separator, shape)
    }
}

/** The bubble shape at Chat Bubbles › Corners. */
@Composable
fun lookBubbleShape(mine: Boolean, tail: Boolean): Shape {
    val corners = LocalChatLook.current.corners
    return remember(mine, tail, corners) { BubbleShape(mine, tail, radius = corners) }
}

// ---- Chat Background ---------------------------------------------------------------------------------------------

private class Wash(val stops: List<Pair<Float, Long>>, val blobs: List<Blob>)
private class Blob(val x: Float, val y: Float, val radius: Float, val color: Long, val alpha: Float)

/** The classic washes (upstream `BackdropArt`): a vertical wash and soft glows, Light and Dark. */
private fun wash(p: BackdropPreset, dark: Boolean): Wash = when (p) {
    BackdropPreset.AURORA -> if (dark) Wash(listOf(0f to 0xFF03060F, 0.55f to 0xFF070C1C, 1f to 0xFF010308), listOf(Blob(0.2f, 0.3f, 0.7f, 0xFF19C99A, 0.42f), Blob(0.75f, 0.55f, 0.7f, 0xFF8C6CFF, 0.38f)))
    else Wash(listOf(0f to 0xFF5FE3C0, 0.45f to 0xFF6FC3EC, 1f to 0xFFBBA0EE), listOf(Blob(0.2f, 0.3f, 0.7f, 0xFF12A37E, 0.5f), Blob(0.8f, 0.6f, 0.7f, 0xFF6C3FD1, 0.42f)))
    BackdropPreset.SUNSET -> if (dark) Wash(listOf(0f to 0xFF3B1B4A, 0.4f to 0xFF6B2350, 0.7f to 0xFF3A1740, 1f to 0xFF160B22), listOf(Blob(0.5f, 0.2f, 0.9f, 0xFFFF8A5C, 0.45f), Blob(0.65f, 0.45f, 0.8f, 0xFFD988FF, 0.35f)))
    else Wash(listOf(0f to 0xFFFFB37A, 0.5f to 0xFFFF7FA6, 1f to 0xFF8C5FD9), listOf(Blob(0.5f, 0.18f, 0.9f, 0xFFFFE29A, 0.55f), Blob(0.35f, 0.45f, 0.8f, 0xFFFF5C93, 0.38f)))
    BackdropPreset.OCEAN -> if (dark) Wash(listOf(0f to 0xFF042430, 0.5f to 0xFF0B5068, 1f to 0xFF010B12), listOf(Blob(0.5f, 0.75f, 0.9f, 0xFF1D7E96, 0.35f)))
    else Wash(listOf(0f to 0xFF3FD0DE, 0.5f to 0xFF1C98C4, 1f to 0xFF0B5A86), listOf(Blob(0.5f, 0.7f, 0.9f, 0xFF9FEFEF, 0.3f)))
    BackdropPreset.MEADOW -> if (dark) Wash(listOf(0f to 0xFF163A22, 0.6f to 0xFF0F2817, 1f to 0xFF040A05), listOf(Blob(0.25f, 0.25f, 0.9f, 0xFFFFC65C, 0.4f), Blob(0.8f, 0.8f, 0.85f, 0xFF4FB868, 0.44f)))
    else Wash(listOf(0f to 0xFF8FD36A, 1f to 0xFFF4C94A), listOf(Blob(0.22f, 0.22f, 0.9f, 0xFF4FAE4A, 0.42f), Blob(0.8f, 0.82f, 0.9f, 0xFFFFB703, 0.44f)))
    BackdropPreset.BLOSSOM -> if (dark) Wash(listOf(0f to 0xFF3D1830, 0.55f to 0xFF2A1226, 1f to 0xFF100810), listOf(Blob(0.6f, 0.25f, 0.9f, 0xFFFF6FA0, 0.42f), Blob(0.2f, 0.78f, 0.85f, 0xFFB3449A, 0.36f)))
    else Wash(listOf(0f to 0xFFFF9EC4, 0.5f to 0xFFFFBB8A, 1f to 0xFFFFE6B0), listOf(Blob(0.82f, 0.25f, 0.9f, 0xFFFFA94D, 0.4f), Blob(0.2f, 0.8f, 0.9f, 0xFFF6568F, 0.36f)))
    BackdropPreset.DUNES -> if (dark) Wash(listOf(0f to 0xFF2B1740, 0.5f to 0xFF3B2354, 1f to 0xFF160E22), listOf(Blob(0.5f, 0.85f, 1f, 0xFF6A3F7A, 0.4f)))
    else Wash(listOf(0f to 0xFFFFE2AE, 0.5f to 0xFFFBC983, 1f to 0xFFE2A355), listOf(Blob(0.5f, 0.85f, 1f, 0xFFC98838, 0.35f)))
    BackdropPreset.NEBULA -> if (dark) Wash(listOf(0f to 0xFF0A0B1C, 0.5f to 0xFF15123A, 1f to 0xFF030308), listOf(Blob(0.3f, 0.3f, 0.9f, 0xFF7A4DFF, 0.38f), Blob(0.78f, 0.75f, 0.8f, 0xFF3A7DFF, 0.3f), Blob(0.72f, 0.18f, 0.6f, 0xFFC94DFF, 0.24f)))
    else Wash(listOf(0f to 0xFF8FA0F2, 0.5f to 0xFFA98CE8, 1f to 0xFFD48CE0), listOf(Blob(0.3f, 0.3f, 0.9f, 0xFF8F5FE0, 0.4f), Blob(0.78f, 0.75f, 0.8f, 0xFF4F7FEF, 0.3f)))
    else -> Wash(listOf(0f to solid(p, dark), 1f to solid(p, dark)), emptyList())
}

/** The solids' colours (upstream `BackdropPreset` solids). */
fun solid(p: BackdropPreset, dark: Boolean): Long = when (p) {
    BackdropPreset.STONE -> if (dark) 0xFF312F2B else 0xFFDCD6CB
    BackdropPreset.GRAPHITE -> if (dark) 0xFF23272F else 0xFFBDC2CA
    BackdropPreset.SLATE -> if (dark) 0xFF223447 else 0xFFAEC1D2
    BackdropPreset.COBALT -> if (dark) 0xFF1B3669 else 0xFF8AB0EA
    BackdropPreset.SPRUCE -> if (dark) 0xFF143F40 else 0xFF8CC2BC
    BackdropPreset.SAGE -> if (dark) 0xFF203E2C else 0xFFA5C59F
    BackdropPreset.SAND -> if (dark) 0xFF47361E else 0xFFE3C692
    BackdropPreset.TERRACOTTA -> if (dark) 0xFF502920 else 0xFFDC9C84
    BackdropPreset.ROSEWOOD -> if (dark) 0xFF4A2434 else 0xFFE0AEBA
    BackdropPreset.PLUM -> if (dark) 0xFF322450 else 0xFFBFAEDE
    BackdropPreset.LAKE, BackdropPreset.CITY, BackdropPreset.HILLS, BackdropPreset.VILLAGE -> 0xFF142144
    else -> wash(p, dark).stops.first().second
}

/** One of the app's pictures, drawn to fill the box. */
@Composable
fun BackdropPicture(preset: BackdropPreset, dark: Boolean, modifier: Modifier = Modifier) {
    if (preset.illustrated) {
        Canvas(modifier) { drawPoster(preset) }
        return
    }
    val w = remember(preset, dark) { wash(preset, dark) }
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(*w.stops.map { (at, c) -> at to Color(c) }.toTypedArray()))
        val unit = maxOf(size.width, size.height)
        w.blobs.forEach { b ->
            val center = Offset(size.width * b.x, size.height * b.y)
            drawCircle(Brush.radialGradient(listOf(Color(b.color).copy(alpha = b.alpha), Color.Transparent), center, unit * b.radius * 0.6f), unit * b.radius * 0.6f, center)
        }
    }
}

/** A stored photo, read off the main thread at most 2560 px on its long side. */
@Composable
fun rememberBackdropPhoto(context: Context, app: Boolean, name: String): ImageBitmap? {
    val photo by produceState<ImageBitmap?>(null, name, app) {
        value = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(ChatLookPrefs.get(context).photoFile(app, name).path)?.asImageBitmap() }.getOrNull()
        }
    }
    return photo
}

/** Behind a chat: its background (or the app's), under the page colour at Dim, blurred when asked (Android 12+). */
@Composable
fun ChatBackdropView(backdrop: Backdrop, dark: Boolean, context: Context, modifier: Modifier = Modifier) {
    val source = backdrop.source ?: return
    val blur = if (backdrop.blur && !source.isSolid && Build.VERSION.SDK_INT >= 31) Modifier.blur(24.dp) else Modifier
    Box(modifier) {
        when (source) {
            is BackdropSource.Preset -> BackdropPicture(source.preset, dark, Modifier.fillMaxSize().then(blur))
            is BackdropSource.Colour -> Box(Modifier.fillMaxSize().background(Color(0xFF000000 or (source.rgb.toLong() and 0xFFFFFF))))
            is BackdropSource.Photo -> rememberBackdropPhoto(context, backdrop.sameAsApp, source.file)?.let {
                Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().then(blur))
            }
        }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = backdrop.dim / 100f)))
    }
}

// ---- Reactions ---------------------------------------------------------------------------------------------------

/** Tapback badges under a message, on its side: one capsule per emoji, a count past one; yours taps off. */
@Composable
fun ReactionChips(m: ChatMessage, mine: Boolean, botName: String, onTapMine: (() -> Unit)?) {
    if (m.reactions.isEmpty()) return
    val colors = LocalChatColors.current
    val chips = remember(m.reactions) { MessageReactions.chips(m.reactions) }
    Row(
        Modifier.padding(horizontal = 18.dp).padding(top = 1.dp, bottom = 2.dp).semantics { contentDescription = MessageReactions.spoken(m.reactions, botName) },
        horizontalArrangement = Arrangement.spacedBy(4.dp, if (mine) Alignment.End else Alignment.Start),
    ) {
        chips.forEach { c ->
            val tap = if (c.mine && onTapMine != null) Modifier.clickable(onClick = onTapMine) else Modifier
            Text(
                if (c.count > 1) "${c.emoji} ${c.count}" else c.emoji,
                style = HQType.footnote, color = if (c.mine) colors.onUserBubble else HQColors.label2,
                modifier = Modifier.clip(CircleShape).background(if (c.mine) colors.userBubble else HQColors.fill3)
                    .border(1.5.dp, MaterialTheme.colorScheme.background, CircleShape).then(tap).padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

/** The React strip at the top of a message's hold menu: the six Tapbacks, yours ringed. */
@Composable
fun ReactStrip(current: String?, onPick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        MessageReactions.quick.forEach { e ->
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(if (e == current) HQColors.tint.copy(alpha = 0.22f) else Color.Transparent)
                    .clickable { onPick(e) }.semantics { contentDescription = MessageReactions.name(e) },
                Alignment.Center,
            ) { Text(e, style = HQType.title3) }
        }
    }
}

// ---- Threads -----------------------------------------------------------------------------------------------------

/** A thread in place: open (header, your last message in it and the answer) or folded to one line. A tap opens it. */
@Composable
fun ThreadBlock(thread: ChatThread, open: Boolean, tint: Color, onOpen: () -> Unit) {
    val colors = LocalChatColors.current
    if (!open) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable(onClick = onOpen).padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.AutoMirrored.Rounded.Reply, null, tint = colors.secondaryText, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(4.dp))
            Text(ThreadRules.foldedLine(thread), style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = colors.secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Rounded.ChevronRight, null, tint = colors.secondaryText, modifier = Modifier.size(14.dp))
        }
        return
    }
    val (name, tail) = ThreadRules.header(thread)
    val (shown, _) = ThreadRules.shown(thread)
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 4.dp, bottom = 4.dp).clickable(onClick = onOpen)) {
        Box(Modifier.width(1.5.dp).fillMaxHeight().background(tint))
        Column(Modifier.padding(start = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.Reply, null, tint = tint, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(name, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                tail?.let { Text(" · $it", style = HQType.footnote, color = colors.secondaryText) }
                Icon(Icons.Rounded.ChevronRight, null, tint = colors.secondaryText, modifier = Modifier.size(16.dp))
            }
            thread.problem?.let { Text(it, style = HQType.footnote, color = colors.danger) }
            if (shown.isEmpty() && thread.problem == null) Text("Starting…", style = HQType.footnote, color = colors.secondaryText)
            shown.forEach { m ->
                val mine = m.role == ChatMessage.Role.USER
                val words = net.sitekings.hermeshq.chat.ThreadSeed.words(m)
                if (words.isNotEmpty()) Box(Modifier.fillMaxWidth().padding(vertical = 2.dp), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
                    Text(
                        words, style = HQType.subheadline, color = if (mine) colors.onUserBubble else colors.onBotBubble, maxLines = 8, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.bubbleFill(mine, RoundedCornerShape(LocalChatLook.current.corners)).padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

/** Swipe Left › Threads: this chat's threads, newest first; a tap opens one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadsSheet(threads: List<ChatThread>, onOpen: (ChatThread) -> Unit, onDismiss: () -> Unit) {
    HQSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text("Threads", style = HQType.headline, color = HQColors.label, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp))
            if (threads.isEmpty()) Text(
                "No threads in this chat yet. Hold a message and choose Reply in Thread to start one.",
                style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
            threads.sortedByDescending { it.startedAt }.forEach { t ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(14.dp)).background(HQColors.fill3).clickable { onOpen(t) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(ThreadRules.name(t), style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        t.spoken.lastOrNull()?.let { Text(net.sitekings.hermeshq.chat.ThreadSeed.words(it), style = HQType.footnote, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                    Text(ThreadRules.countWords(t.spoken.size), style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

/** Over the message field: the next send starts a thread under this message. */
@Composable
fun ThreadBanner(m: ChatMessage, onCancel: () -> Unit, hasAttachments: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.AutoMirrored.Rounded.Reply, null, tint = HQColors.tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text("Reply in Thread", style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tint)
            val detail = if (hasAttachments) "Remove attachments or cancel to send them here."
                else net.sitekings.hermeshq.chat.ThreadSeed.words(m).lineSequence().firstOrNull().orEmpty()
            Text(detail, style = HQType.footnote, color = HQColors.label2, maxLines = if (hasAttachments) 2 else 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.size(28.dp).clip(CircleShape).clickable(onClick = onCancel).semantics { contentDescription = "Cancel Thread" }, Alignment.Center) {
            Icon(Icons.Rounded.Close, null, tint = HQColors.label2, modifier = Modifier.size(16.dp))
        }
    }
}

// ---- Swipe Left and links ----------------------------------------------------------------------------------------

/**
 * Swipe Left in a Bot's Chat: a swipe in from the right edge, or a tap on the small tab there, opens [choice]'s page.
 * Off draws nothing.
 */
@Composable
fun BoxScope.SwipeLeftEdge(choice: ChatSwipeLeft, onOpen: () -> Unit) {
    if (choice == ChatSwipeLeft.OFF) return
    Box(
        Modifier.align(Alignment.CenterEnd).width(22.dp).fillMaxHeight(0.6f)
            .pointerInput(choice) {
                var travel = 0f
                detectHorizontalDragGestures(onDragStart = { travel = 0f }, onDragEnd = { if (travel < -48f) onOpen() }) { _, dx -> travel += dx }
            },
        Alignment.CenterEnd,
    ) {
        Box(
            Modifier.width(5.dp).height(44.dp).clip(RoundedCornerShape(3.dp)).background(HQColors.label3.copy(alpha = 0.5f))
                .clickable(onClick = onOpen).semantics { contentDescription = choice.label },
        )
    }
}

/** Open Links In: web links in a Custom Tab or the default browser; anything else goes to the system. */
class ChatLinkHandler(private val context: Context, private val choice: LinkBrowser) : UriHandler {
    override fun openUri(uri: String) {
        val parsed = runCatching { Uri.parse(uri) }.getOrNull() ?: return
        val web = parsed.scheme?.lowercase() in setOf("http", "https")
        runCatching {
            if (web && choice == LinkBrowser.IN_APP) CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, parsed)
            else context.startActivity(Intent(Intent.ACTION_VIEW, parsed).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    companion object {
        /** Where a link goes for a choice (pure; tested). */
        fun route(uri: String, choice: LinkBrowser): String {
            val scheme = uri.substringBefore(':', "").lowercase()
            return when {
                scheme == "http" || scheme == "https" -> if (choice == LinkBrowser.IN_APP) "in-app" else "browser"
                else -> "system"
            }
        }
    }
}

// ---- Thinking Bar ------------------------------------------------------------------------------------------------

/** Afterburner's flame at [t] (0…1): the theme's colour, magenta, orange, white-hot (upstream `DriveInk.flame`). */
fun driveFlame(tint: Color, t: Float): Color {
    val magenta = Color(0xFFFA40B8); val orange = Color(0xFFFF8F29); val white = Color(0xFFFFF5DB)
    fun mix(a: Color, b: Color, k: Float) = androidx.compose.ui.graphics.lerp(a, b, k.coerceIn(0f, 1f))
    return when {
        t < 0.45f -> mix(tint, magenta, t / 0.45f)
        t < 0.78f -> mix(magenta, orange, (t - 0.45f) / 0.33f)
        else -> mix(orange, white, (t - 0.78f) / 0.22f)
    }
}

/**
 * The Thinking slider's lit part for Appearance › Chats › Thinking Bar (upstream `ThinkingDrive`): Lightspeed streams
 * stars through it, faster and longer as it rises; Afterburner heats it from the theme's colour to white. Calm draws
 * nothing (the slider's own track). Still while decorations stand still (Power Saver).
 */
@Composable
internal fun ThinkingDriveFill(drive: net.sitekings.hermeshq.settings.ThinkingDrive, fraction: Float, still: Boolean, pulse: DrivePulse, modifier: Modifier = Modifier) {
    if (drive == net.sitekings.hermeshq.settings.ThinkingDrive.CALM) return
    val tint = HQColors.tint
    Canvas(modifier) {
        val phase = if (still) 0f else pulse.phase
        val energy = if (still) 0f else pulse.strength
        val trackH = 15.dp.toPx()
        val inset = 16.dp.toPx()
        if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl) {
            drawContext.canvas.scale(-1f, 1f)
            drawContext.canvas.translate(-size.width, 0f)
        }
        val y = size.height / 2
        val end = inset + (size.width - 2 * inset) * fraction.coerceIn(0f, 1f)
        drawLine(Color.Gray.copy(alpha = 0.22f), Offset(inset, y), Offset(size.width - inset, y), trackH, androidx.compose.ui.graphics.StrokeCap.Round)
        if (end > inset && drive == net.sitekings.hermeshq.settings.ThinkingDrive.AFTERBURNER) {
            val tip = driveFlame(tint, fraction * energy)
            drawLine(Brush.horizontalGradient(listOf(driveFlame(tint, fraction * energy * 0.48f), driveFlame(tint, fraction * energy * 0.77f), tip), inset, end),
                Offset(inset, y), Offset(end, y), trackH, androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(Color.White.copy(alpha = energy * (0.25f + 0.35f * pulse.flare)), Offset(inset, y), Offset(end, y), 4.dp.toPx())
        } else if (end > inset) {
            drawLine(tint, Offset(inset, y), Offset(end, y), trackH, androidx.compose.ui.graphics.StrokeCap.Round)
        }
        if (energy > 0f && end > inset && drive == net.sitekings.hermeshq.settings.ThinkingDrive.AFTERBURNER) {
            // Heat streams back down the plume.
            val waves = 3 + (fraction * 5).toInt()
            for (i in 0 until waves) {
                val k = ((i.toFloat() / waves) + phase) % 1f
                val x = end - (end - inset) * k
                drawLine(Color.White.copy(alpha = 0.82f * energy * (1 - k)), Offset(x, y), Offset((x + 20.dp.toPx()).coerceAtMost(end), y), (2f + 5f * pulse.flare).dp.toPx(), androidx.compose.ui.graphics.StrokeCap.Round)
            }
        } else if (energy > 0f && end > inset) {
            // Stars: dots near Off, streaks higher, lines at the top, pouring into the knob.
            val stars = 4 + (fraction * 10).toInt()
            val len = trackH * (0.4f + fraction * 6f)
            for (i in 0 until stars) {
                val k = ((i * 0.6180339f) + phase) % 1f
                val x = inset + (end - inset) * k
                val dy = ((i * 0.37f) % 1f - 0.5f) * trackH * 0.8f
                drawLine(Color(0xFFCCEDFF).copy(alpha = 0.9f * energy), Offset((x - len).coerceAtLeast(inset), y + dy), Offset(x, y + dy), strokeWidth = 1.5.dp.toPx())
            }
        }
        val last = net.sitekings.hermeshq.chat.ThinkingLevels.stops.lastIndex
        for (i in 0..last) {
            val x = inset + (size.width - 2 * inset) * i / last
            drawCircle(if (x <= end) Color(0xCC140F22) else Color.Gray, 2.6.dp.toPx(), Offset(x, y))
        }
    }
}

/** The Thinking slider's feel at each level: Calm ticks; the drives knock harder as the bar rises. */
fun driveHaptic(view: android.view.View, drive: net.sitekings.hermeshq.settings.ThinkingDrive, fraction: Float) {
    if (!net.sitekings.hermeshq.settings.AppPrefs.get(view.context).haptics.value) return
    val effect = when {
        drive == net.sitekings.hermeshq.settings.ThinkingDrive.CALM || fraction < 0.3f -> android.view.HapticFeedbackConstants.CLOCK_TICK
        fraction < 0.6f -> android.view.HapticFeedbackConstants.KEYBOARD_TAP
        fraction < 0.95f -> android.view.HapticFeedbackConstants.VIRTUAL_KEY
        else -> android.view.HapticFeedbackConstants.LONG_PRESS
    }
    view.performHapticFeedback(effect)
}
