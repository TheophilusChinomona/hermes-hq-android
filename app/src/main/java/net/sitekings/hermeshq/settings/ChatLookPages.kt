package net.sitekings.hermeshq.settings

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.FlashAuto
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Help
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.QuestionAnswer
import androidx.compose.material.icons.rounded.RemoveCircle
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SubdirectoryArrowRight
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.chat.BackdropPicture
import net.sitekings.hermeshq.ui.chat.solid
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import net.sitekings.hermeshq.ui.kit.HQSegments
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

// Appearance › Chats (Chat Bubbles, Backgrounds, Thinking Bar) and Settings › Chat's behaviour rows (Message Bar, Open
// Links In, Swipe Left, Send While Replying, Camera). Kept on this phone (`ChatLookPrefs`).

/** Appearance › Chats: the rows and their pickers. */
internal class ChatsAppearanceUi(val rows: LazyListScope.() -> Unit, val dialogs: @Composable () -> Unit)

@Composable
internal fun rememberChatsAppearanceUi(open: (SettingsRoute) -> Unit): ChatsAppearanceUi {
    val look = ChatLookPrefs.get(LocalContext.current)
    val style by look.bubbleStyle.collectAsState()
    val chat by look.chatBackdrop.collectAsState()
    val app by look.appBackdrop.collectAsState()
    val drive by look.thinkingDrive.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val summary = (if (chat.sameAsApp) app.source else chat.source)?.title ?: "None"
    return ChatsAppearanceUi(
        rows = {
            group("chats", header = "Chats", dividerStart = ICON_DIVIDER, footer = "Thinking Bar is the look and feel of the Thinking slider in a chat’s model card.") {
                NavRow("Chat Bubbles", style.label, icon = RowIcon(Icons.Rounded.Forum, Tiles.green)) { open(SettingsRoute.ChatBubbles) }
                NavRow("Backgrounds", summary, icon = RowIcon(Icons.Rounded.Photo, Tiles.cyan)) { open(SettingsRoute.Backgrounds) }
                NavRow("Thinking Bar", drive.label, icon = RowIcon(Icons.Rounded.Tune, Tiles.indigo)) { picking = true }
            }
        },
        dialogs = {
            if (picking) ChoiceDialog(
                "Thinking Bar", ThinkingDrive.entries.map { it.raw to it.label }, drive.raw, lines = ThinkingDrive.entries.associate { it.raw to it.detail },
                onPick = { look.setThinkingDrive(ThinkingDrive.from(it)); picking = false }, onDismiss = { picking = false },
            )
        },
    )
}

/** Settings › Chat: Message Bar, Open Links In, Swipe Left, Send While Replying and Camera. */
internal class ChatBehaviourUi(val rows: LazyListScope.() -> Unit, val dialogs: @Composable () -> Unit)

@Composable
internal fun rememberChatBehaviourUi(): ChatBehaviourUi {
    val look = ChatLookPrefs.get(LocalContext.current)
    val prefs = AppPrefs.get(LocalContext.current)
    val browser by prefs.fileBrowser.collectAsState()
    val strip by prefs.sessionStrip.collectAsState()
    val composer by look.composerStyle.collectAsState()
    val links by look.linkBrowser.collectAsState()
    val swipe by look.chatSwipeLeft.collectAsState()
    val send by look.sendWhileBusy.collectAsState()
    val flash by look.rememberFlash.collectAsState()
    var pick by remember { mutableStateOf<String?>(null) }
    return ChatBehaviourUi(
        rows = {
            group("toolbar", header = "Toolbar & Navigation", dividerStart = ICON_DIVIDER) {
                NavRow("Message Bar", composer.label, icon = RowIcon(Icons.Rounded.ChatBubble, Tiles.gray)) { pick = "composer" }
                SwitchRow("Files Button in Chats", browser, icon = RowIcon(Icons.Rounded.Folder, Tiles.blue)) { prefs.setFileBrowser(it) }
                SwitchRow("Other Chats at the Top", strip, icon = RowIcon(Icons.Rounded.Layers, Tiles.indigo)) { prefs.setSessionStrip(it) }
                NavRow("Open Links In", links.label, icon = RowIcon(Icons.Rounded.Explore, Tiles.cyan)) { pick = "links" }
            }
            group("swipe", header = "Swipe Left in a Bot’s Chat", dividerStart = ICON_DIVIDER,
                footer = "Swipe in from the right edge of a bot’s chat or tap the small tab at that edge.") {
                ChatSwipeLeft.entries.forEach { c ->
                    val icon = when (c) {
                        ChatSwipeLeft.CHATS -> RowIcon(Icons.Rounded.QuestionAnswer, Tiles.green)
                        ChatSwipeLeft.SIDE_QUESTION -> RowIcon(Icons.Rounded.Help, Tiles.indigo)
                        ChatSwipeLeft.THREADS -> RowIcon(Icons.Rounded.SubdirectoryArrowRight, Tiles.orange)
                        ChatSwipeLeft.OFF -> RowIcon(Icons.Rounded.RemoveCircle, Tiles.gray)
                    }
                    RadioRow(c.label, swipe == c, help = c.subtitle, icon = icon) { look.setChatSwipeLeft(c) }
                }
            }
            group("camera", header = "Camera", footer = "When off, the camera always opens with flash on Auto. This setting applies only to this device. Android’s camera app keeps its own flash setting.") {
                SwitchRow("Remember Flash Setting", flash, icon = RowIcon(Icons.Rounded.FlashAuto, Tiles.gray)) { look.setRememberFlash(it) }
            }
            group("sendWhileBusy", header = "Send While Replying", dividerStart = ICON_DIVIDER, footer = SendWhileBusy.NOTE) {
                SendWhileBusy.entries.forEach { m ->
                    val icon = when (m) {
                        SendWhileBusy.AUTO -> RowIcon(Icons.Rounded.AutoAwesome, Tiles.purple)
                        SendWhileBusy.STEER -> RowIcon(Icons.Rounded.SubdirectoryArrowRight, Tiles.orange)
                        SendWhileBusy.QUEUE -> RowIcon(Icons.Rounded.Schedule, Tiles.indigo)
                    }
                    RadioRow(m.label, send == m, help = m.detail, icon = icon) { look.setSendWhileBusy(m) }
                }
            }
        },
        dialogs = {
            when (pick) {
                "composer" -> ChoiceDialog(
                    "Message Bar", ComposerStyle.entries.map { it.raw to it.label }, composer.raw,
                    onPick = { look.setComposerStyle(ComposerStyle.from(it)); pick = null }, onDismiss = { pick = null },
                    extra = { Text(ComposerStyle.NOTE, style = HQType.footnote, color = HQColors.label2) },
                )
                "links" -> ChoiceDialog(
                    "Open Links In", LinkBrowser.entries.map { it.raw to it.label }, links.raw,
                    onPick = { look.setLinkBrowser(LinkBrowser.from(it)); pick = null }, onDismiss = { pick = null },
                )
            }
        },
    )
}

// ---- Chat Bubbles ------------------------------------------------------------------------------------------------

/** Appearance › Chat Bubbles (upstream `ChatBubblesSettingsView`): Corners, Style, Reply Bubbles and Your Message Color. */
@Composable
internal fun ChatBubblesPage(onBack: () -> Unit) {
    val look = ChatLookPrefs.get(LocalContext.current)
    val corners by look.bubbleCorners.collectAsState()
    val style by look.bubbleStyle.collectAsState()
    val plain by look.plainReplies.collectAsState()
    val colour by look.messageColour.collectAsState()
    val chat by look.chatBackdrop.collectAsState()
    val app by look.appBackdrop.collectAsState()
    val dark = LocalHQDark.current
    var custom by remember { mutableStateOf(false) }
    val hasBackground = ChatLookPrefs.chatShows(chat, app) != null
    DirectoryPage("Chat Bubbles", onBack) {
        group("corners", footer = "How round the corners of messages in chats are. 18 dp is the standard. Only on this device.") {
            var value by remember(corners) { mutableFloatStateOf(corners.toFloat()) }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Corners", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                    Text("${value.toInt()} dp", style = HQType.body, color = HQColors.label2)
                }
                WallpaperPreview(ChatLookPrefs.chatShows(chat, app), false, value.toInt())
                Slider(
                    value = value, onValueChange = { value = it }, valueRange = ChatLookPrefs.CORNER_RANGE.first.toFloat()..ChatLookPrefs.CORNER_RANGE.last.toFloat(),
                    steps = ChatLookPrefs.CORNER_RANGE.last - 1, onValueChangeFinished = { look.setBubbleCorners(value.toInt()) },
                    colors = SliderDefaults.colors(activeTrackColor = HQColors.tint, thumbColor = Color.White),
                    modifier = Modifier.semantics { contentDescription = "Corners" },
                )
            }
            if (corners != ChatLookPrefs.DEFAULT_CORNERS) ActionRow("Use Standard") { look.setBubbleCorners(ChatLookPrefs.DEFAULT_CORNERS) }
        }
        group(
            "style", header = "Style",
            footer = if (!hasBackground && (style == BubbleStyle.TINTED || style == BubbleStyle.CARD)) "Choose a Chat Background in Appearance › Backgrounds to see the wallpaper tint." else style.line,
        ) {
            BubbleStyle.entries.forEach { s -> RadioRow(s.label, style == s) { look.setBubbleStyle(s) } }
        }
        group("replies", footer = "Off: a bot’s replies have no bubble. Their words go the full width of the chat, straight on the page. Your own messages keep theirs.") {
            SwitchRow("Reply Bubbles", !plain) { look.setPlainReplies(!it) }
        }
        group(
            "colour", header = "Your Message Color",
            footer = "Color is for your own messages. Theme keeps your theme’s color. Bot’s Face gives each bot’s chat the color of its face. Override a single bot’s bubble color in Bot Info › Settings.",
        ) {
            RadioRow("Theme", colour == MessageColour.Theme) { look.setMessageColour(MessageColour.Theme) }
            RadioRow("Bot’s Face", colour == MessageColour.BotFace) { look.setMessageColour(MessageColour.BotFace) }
            ColourSwatches(colour, dark) { look.setMessageColour(it) }
            NavRow("Custom…", (colour as? MessageColour.Custom)?.let { MessageColour.hex(it.rgb) }) { custom = true }
        }
    }
    if (custom) HexColourDialog((colour as? MessageColour.Custom)?.rgb, onSave = { look.setMessageColour(MessageColour.Custom(it)); custom = false }) { custom = false }
}

/** The nine named colours as round swatches; the chosen one ticked. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColourSwatches(selected: MessageColour?, dark: Boolean, onPick: (MessageColour) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MessageColourPreset.entries.forEach { p ->
            val on = (selected as? MessageColour.Preset)?.preset == p
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Color(p.argb(dark))).clickable { onPick(MessageColour.Preset(p)) }
                    .semantics { contentDescription = p.label },
                Alignment.Center,
            ) { if (on) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(20.dp)) }
        }
    }
}

/** A colour typed as `#RRGGBB`. */
@Composable
internal fun HexColourDialog(initial: Int?, onSave: (Int) -> Unit, onDismiss: () -> Unit) {
    TextEditDialog(
        title = "Custom Color", initial = initial?.let { MessageColour.hex(it) } ?: "#", placeholder = "#3A7DFF",
        help = "A color as six hex digits. Your messages keep white words, so pick a deep one.",
        validate = { if (MessageColour.parseHex(it) != null) null else "Enter a color like #3A7DFF." },
        onSave = { t -> MessageColour.parseHex(t)?.let(onSave) }, onDismiss = onDismiss,
    )
}

// ---- Backgrounds -------------------------------------------------------------------------------------------------

/**
 * Appearance › Backgrounds (upstream `BackgroundsSettingsView`): the Chat Background and the App Background, each one of
 * the app's pictures, a color or a photo, with Dim and Blur. Chats can use the App Background. Kept on this device.
 */
@Composable
internal fun BackgroundsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val look = ChatLookPrefs.get(context)
    val chat by look.chatBackdrop.collectAsState()
    val app by look.appBackdrop.collectAsState()
    val scope = rememberCoroutineScope()
    var colourFor by remember { mutableStateOf<Boolean?>(null) }
    var photoFor by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val toApp = photoFor
            val name = withContext(Dispatchers.IO) { runCatching { BackdropPhotos.store(context, uri, look.folder(if (toApp) ChatLookPrefs.APP else ChatLookPrefs.CHAT)) }.getOrNull() }
            if (name != null) look.setBackdropSource(toApp, BackdropSource.Photo(name)) else failure = "Couldn’t use that photo."
        }
    }
    val toApp = editing
    if (toApp == null) {
        DirectoryPage("Backgrounds", onBack) {
            group("backgrounds", footer = "Choose a picture for the app and one for chats, or use the same picture for both. Photos stay on this device.") {
                WallpaperRow("App Background", app.copy(sameAsApp = true), app.source?.title ?: "None") { editing = true }
                WallpaperRow("Chat Background", ChatLookPrefs.chatShows(chat, app), if (chat.sameAsApp) "Same as App" else chat.source?.title ?: "None") { editing = false }
            }
        }
        return
    }
    val close = { editing = null; failure = null }
    BackHandler(onBack = close)
    val b = if (toApp) app else chat
    val shown = if (toApp) app.copy(sameAsApp = true) else ChatLookPrefs.chatShows(chat, app)
    val cards by look.cards.collectAsState()
    var dim by remember(toApp, b.dim) { mutableFloatStateOf(b.dim.toFloat()) }
    DirectoryPage(if (toApp) "App Background" else "Chat Background", close) {
        item { Box(Modifier.padding(12.dp)) { WallpaperPreview(shown?.copy(dim = dim.toInt()), toApp) } }
        if (shown?.source != null) group("adjust") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Wash", style = HQType.subheadline, color = HQColors.label)
                Slider(value = dim, onValueChange = { dim = it }, valueRange = 0f..Backdrop.DIM_RANGE.last.toFloat(),
                    onValueChangeFinished = { look.setBackdropDim(toApp, dim.toInt()) },
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp).semantics { contentDescription = "Wash" })
                Text("${dim.toInt()}%", style = HQType.footnote, color = HQColors.label2)
            }
            if (android.os.Build.VERSION.SDK_INT >= 31 && !shown.source.isSolid) SwitchRow("Blur", b.blur) { look.setBackdropBlur(toApp, it) }
            if (toApp) Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text("Cards", style = HQType.subheadline, color = HQColors.label, modifier = Modifier.padding(bottom = 6.dp))
                HQSegments(WallpaperCards.entries.map { it.label }, cards.ordinal, { look.setCards(WallpaperCards.entries[it]) }, Modifier.fillMaxWidth())
            }
        }
        if (!toApp) group("link", footer = "Chats can use the app picture with their own wash and blur.") {
            SwitchRow("Use App Background", chat.sameAsApp) { look.setChatsUseAppBackground(it) }
        }
        if (toApp || !chat.sameAsApp) group("picker", footer = failure) {
            BackdropChooser(b.source, onPick = { failure = null; look.setBackdropSource(toApp, it) }, onColour = { colourFor = toApp }) {
                photoFor = toApp
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        }
    }
    colourFor?.let { toApp ->
        HexColourDialog((((if (toApp) app else chat).source) as? BackdropSource.Colour)?.rgb, onSave = { look.setBackdropSource(toApp, BackdropSource.Colour(it)); colourFor = null }) { colourFor = null }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackdropChooser(current: BackdropSource?, onPick: (BackdropSource?) -> Unit, onColour: () -> Unit, onPhoto: () -> Unit) {
    val dark = LocalHQDark.current
    val preset = (current as? BackdropSource.Preset)?.preset
    val tabs = listOf("Classic", "Solids", "Illustrated")
    var tab by rememberSaveable { mutableStateOf(when { preset?.illustrated == true -> 2; current?.isSolid == true -> 1; else -> 0 }) }
    Column(Modifier.fillMaxWidth().padding(10.dp)) {
        HQSegments(tabs, tab, { tab = it }, Modifier.fillMaxWidth())
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 14.dp)) {
            val columns = (maxWidth / 80.dp).toInt().coerceIn(2, 4)
            val width = (maxWidth - 10.dp * (columns - 1)) / columns - 1.dp
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val choices = BackdropPreset.entries.filter { when (tab) { 1 -> it.solid; 2 -> it.illustrated; else -> !it.solid && !it.illustrated } }
                for (p in choices) {
                    val selected = p == preset
                    val shape = RoundedCornerShape(12.dp)
                    Column(Modifier.width(width).selectable(selected, role = Role.RadioButton) { onPick(BackdropSource.Preset(p)) }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().aspectRatio(0.6f).border(if (selected) 2.5.dp else 0.5.dp,
                            if (selected) HQColors.tint else HQColors.separator, shape).padding(4.dp).clip(RoundedCornerShape(9.dp))) {
                            if (p.solid) Box(Modifier.matchParentSize().background(Color(solid(p, dark)))) else BackdropPicture(p, dark, Modifier.matchParentSize())
                            if (selected) Icon(Icons.Rounded.Check, null, tint = HQColors.label, modifier = Modifier.align(Alignment.BottomEnd).background(SettingsColors.card, CircleShape).size(20.dp))
                        }
                        Text(p.label, style = HQType.caption1, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }
    }
    RadioRow("None", current == null) { onPick(null) }
    NavRow("Photo…", if (current is BackdropSource.Photo) "Chosen" else null) { onPhoto() }
    NavRow("Color…", (current as? BackdropSource.Colour)?.let { MessageColour.hex(it.rgb) }) { onColour() }
}

/** A chosen photo kept as one JPEG, at most 2560 px on its long side, with no metadata (re-encoded). */
internal object BackdropPhotos {
    const val MAX_PIXEL = 2560

    /** The sample size that brings [w]×[h] to at most [max] on its long side (a power of two, the decoder's rule). */
    fun sampleSize(w: Int, h: Int, max: Int = MAX_PIXEL): Int {
        var s = 1
        while (maxOf(w, h) / (s * 2) >= max) s *= 2
        return s
    }

    fun store(context: Context, uri: Uri, folder: java.io.File): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "not an image" }
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
        var bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: error("unreadable")
        val long = maxOf(bmp.width, bmp.height)
        if (long > MAX_PIXEL) {
            val k = MAX_PIXEL.toFloat() / long
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true)
        }
        folder.mkdirs()
        val name = "photo-${System.currentTimeMillis()}.jpg"
        java.io.File(folder, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        return name
    }
}
