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
import net.sitekings.hermeshq.ui.kit.BubbleShape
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
            group("chats", header = "Chats", footer = "Thinking Bar is the look and feel of the Thinking slider in a chat’s model card.") {
                NavRow("Chat Bubbles", style.label) { open(SettingsRoute.ChatBubbles) }
                NavRow("Backgrounds", summary) { open(SettingsRoute.Backgrounds) }
                NavRow("Thinking Bar", drive.label) { picking = true }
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
    val composer by look.composerStyle.collectAsState()
    val links by look.linkBrowser.collectAsState()
    val swipe by look.chatSwipeLeft.collectAsState()
    val send by look.sendWhileBusy.collectAsState()
    val flash by look.rememberFlash.collectAsState()
    var pick by remember { mutableStateOf<String?>(null) }
    return ChatBehaviourUi(
        rows = {
            group("toolbar", header = "Toolbar & Navigation", footer = "Web links open in this browser. Pages and files your bots make always open in the app.") {
                NavRow("Message Bar", composer.label) { pick = "composer" }
                NavRow("Open Links In", links.label) { pick = "links" }
            }
            group("swipe", header = "Swipe Left in a Bot’s Chat", footer = "Swiping in from the right edge of a bot’s chat opens this. So does a tap on the small tab at that edge.") {
                ChatSwipeLeft.entries.forEach { c -> RadioRow(c.label, swipe == c, help = c.subtitle) { look.setChatSwipeLeft(c) } }
            }
            group("sendWhileBusy", header = "Send While Replying", footer = SendWhileBusy.NOTE) {
                SendWhileBusy.entries.forEach { m -> RadioRow(m.label, send == m, help = m.detail) { look.setSendWhileBusy(m) } }
            }
            group(
                "camera", header = "Camera",
                footer = "When off, the camera always opens with flash on Auto. This setting applies only to this device. Android’s camera app keeps its own flash setting.",
            ) {
                SwitchRow("Remember Flash Setting", flash) { look.setRememberFlash(it) }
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
    SettingsPage("Chat Bubbles", onBack) {
        group("corners", footer = "How round the corners of messages in chats are. 18 dp is the standard. Only on this device.") {
            var value by remember(corners) { mutableFloatStateOf(corners.toFloat()) }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Corners", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                    Text("${value.toInt()} dp", style = HQType.body, color = HQColors.label2)
                }
                BubblePreview(value.toInt(), colour.argb(dark))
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
            footer = if (style == BubbleStyle.TINTED && !hasBackground) "Tinted takes its colors from your Chat Background. Choose one in Appearance › Backgrounds; until then, messages are solid." else style.line,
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

@Composable
private fun BubblePreview(corners: Int, mine: Long?) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier.clip(BubbleShape(false, true, corners.dp)).background(net.sitekings.hermeshq.ui.LocalChatColors.current.botBubble)
                .padding(start = 20.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
        ) { Text("How does this look?", style = HQType.subheadline, color = HQColors.label) }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Box(
                Modifier.clip(BubbleShape(true, true, corners.dp)).background(mine?.let { Color(it) } ?: net.sitekings.hermeshq.ui.LocalChatColors.current.userBubble)
                    .padding(start = 14.dp, end = 20.dp, top = 8.dp, bottom = 8.dp),
            ) { Text("Just right.", style = HQType.subheadline, color = Color.White) }
        }
    }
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
    var photoFor by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val toApp = photoFor
            val name = withContext(Dispatchers.IO) { runCatching { BackdropPhotos.store(context, uri, look.folder(if (toApp) ChatLookPrefs.APP else ChatLookPrefs.CHAT)) }.getOrNull() }
            if (name != null) look.setBackdropSource(toApp, BackdropSource.Photo(name)) else failure = "Couldn’t use that photo."
        }
    }
    SettingsPage("Backgrounds", onBack) {
        group("chat", header = "Chat Background", footer = failure ?: "Behind your chats, under the message bar. Dim lays the page’s color over it so words stay readable.") {
            SwitchRow("Use App Background", chat.sameAsApp) { look.setChatsUseAppBackground(it) }
            if (!chat.sameAsApp) BackdropChooser(chat.source, onPick = { look.setBackdropSource(false, it) }, onColour = { colourFor = false }) { photoFor = false; picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            DimAndBlur(chat, onDim = { look.setBackdropDim(false, it) }) { look.setBackdropBlur(false, it) }
        }
        group("app", header = "App Background", footer = "Chats show it while Use App Background is on. Only on this device; photos are never sent.") {
            BackdropChooser(app.source, onPick = { look.setBackdropSource(true, it) }, onColour = { colourFor = true }) { photoFor = true; picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            DimAndBlur(app, onDim = { look.setBackdropDim(true, it) }) { look.setBackdropBlur(true, it) }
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
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BackdropTile("None", current == null, { onPick(null) }) { Box(Modifier.matchParentSize().background(HQColors.fill3)) }
        BackdropPreset.entries.forEach { p ->
            BackdropTile(p.label, (current as? BackdropSource.Preset)?.preset == p, { onPick(BackdropSource.Preset(p)) }) {
                if (p.solid) Box(Modifier.matchParentSize().background(Color(solid(p, dark)))) else BackdropPicture(p, dark, Modifier.matchParentSize())
            }
        }
    }
    NavRow("Photo…", if (current is BackdropSource.Photo) "Chosen" else null) { onPhoto() }
    NavRow("Color…", (current as? BackdropSource.Colour)?.let { MessageColour.hex(it.rgb) }) { onColour() }
}

@Composable
private fun BackdropTile(label: String, selected: Boolean, onClick: () -> Unit, picture: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    Column(Modifier.width(58.dp).clickable(onClick = onClick).semantics { contentDescription = label }, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(width = 52.dp, height = 76.dp).clip(RoundedCornerShape(10.dp))
                .border(if (selected) 2.5.dp else 0.5.dp, if (selected) HQColors.tint else HQColors.separator, RoundedCornerShape(10.dp)),
        ) { picture() }
        Text(label, style = HQType.caption2, color = HQColors.label2, maxLines = 1, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 3.dp))
    }
}

@Composable
private fun DimAndBlur(b: Backdrop, onDim: (Int) -> Unit, onBlur: (Boolean) -> Unit) {
    var dim by remember(b.dim) { mutableFloatStateOf(b.dim.toFloat()) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Dim", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
            Text("${dim.toInt()}%", style = HQType.body, color = HQColors.label2)
        }
        Slider(
            value = dim, onValueChange = { dim = it }, valueRange = Backdrop.DIM_RANGE.first.toFloat()..Backdrop.DIM_RANGE.last.toFloat(),
            onValueChangeFinished = { onDim(dim.toInt()) },
            colors = SliderDefaults.colors(activeTrackColor = HQColors.tint, thumbColor = Color.White),
            modifier = Modifier.height(36.dp).semantics { contentDescription = "Dim" },
        )
    }
    SwitchRow("Blur", b.blur, help = if (android.os.Build.VERSION.SDK_INT < 31) "Needs Android 12 or later." else null) { onBlur(it) }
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
