package net.sitekings.hermeshq.ui.chat
import net.sitekings.hermeshq.ui.kit.HQTextField
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQSheet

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.KeyboardCommandKey
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import net.sitekings.hermeshq.settings.ThinkingDrive
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

import kotlin.math.roundToInt
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.CommandsCatalog
import net.sitekings.hermeshq.chat.LinkText
import net.sitekings.hermeshq.chat.ModelNames
import net.sitekings.hermeshq.chat.SlashCatalog
import net.sitekings.hermeshq.chat.ThinkingLevels
import net.sitekings.hermeshq.chat.attachments.AttachmentImporter
import net.sitekings.hermeshq.chat.attachments.AttachmentLimits
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.settings.ProviderOption
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.attachments.ChatMediaContext
import net.sitekings.hermeshq.ui.attachments.MediaIntents
import net.sitekings.hermeshq.ui.attachments.RecentPhotos
import net.sitekings.hermeshq.ui.LocalHQDark

import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass

/** A sheet's header: ✕ on the left in a glass circle, the title centred, an optional action on the right. */
@Composable
internal fun SheetHeader(title: String, onClose: () -> Unit, action: String? = null, onAction: () -> Unit = {}) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Box(Modifier.size(44.dp).glass(CircleShape, 2.dp).clickable(onClick = onClose).semantics { contentDescription = "Close" }.align(Alignment.CenterStart), Alignment.Center) {
            Icon(Icons.Rounded.Close, null, tint = HQColors.label, modifier = Modifier.size(22.dp))
        }
        Text(title, style = HQType.headline, color = HQColors.label, modifier = Modifier.align(Alignment.Center))
        if (action != null) Text(action, style = HQType.body, color = HQColors.label, modifier = Modifier.align(Alignment.CenterEnd).clip(CircleShape).clickable(onClick = onAction).padding(horizontal = 8.dp, vertical = 8.dp))
    }
}

/**
 * The + sheet ("Add", the owner's screenshot): Photos at the top right; Camera, Files, Link and Commands tiles; the
 * chat's model card (head, model, provider, All Models) with the Thinking slider.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSheet(chat: ChatSession, media: ChatMediaContext?, head: Head, sheets: ChatSheets, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val state by chat.state.collectAsState()
    val scope = rememberCoroutineScope()
    var cameraUri by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Uri?>(null) }
    var recent by remember(media) { mutableStateOf(media?.recentPhotos.orEmpty()) }
    var selected by remember(media) { mutableStateOf(emptyList<Uri>()) }
    var notice by remember(media) { mutableStateOf<String?>(null) }
    val ids = media?.center?.tray(media.chatKey)?.collectAsState()?.value.orEmpty()
    val room = (AttachmentLimits.MAX_PER_MESSAGE - ids.size).coerceIn(0, AttachmentLimits.MAX_PER_PICK)
    fun choose(uris: List<Uri>) {
        val picks = uris.distinct()
        selected = picks.take(room)
        notice = if (picks.size > room) "Only $room more can be selected. Deselect a photo or add these first." else null
    }
    fun launchPicker(action: () -> Unit) {
        notice = null
        try { action() } catch (_: android.content.ActivityNotFoundException) {
            notice = "No app is available for this action. Try Files instead."
        } catch (_: SecurityException) {
            notice = "Access denied. Choose another source or check permissions."
        }
    }
    fun add(uris: List<Uri>, origin: AttachmentImporter.Origin) {
        if (media != null && uris.isNotEmpty()) media.center.add(media.chatKey, media.profile, uris, origin)
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(AttachmentLimits.MAX_PER_PICK)) { picks ->
        if (picks.isNotEmpty()) {
            choose(selected + picks)
            recent = (selected + picks + recent).distinct().take(AttachmentLimits.MAX_PER_MESSAGE)
            media?.recentPhotos = recent
        }
    }
    fun browse() = launchPicker { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { add(it, AttachmentImporter.Origin.FILES); onDismiss() }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = cameraUri
        cameraUri = null
        if (saved && uri != null) add(listOf(uri), AttachmentImporter.Origin.CAMERA)
        onDismiss()
    }
    val shape = RoundedCornerShape(34.dp)
    val surface = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh
    val wash = if (LocalHQDark.current) Color(0xFF202431) else Color(0xFFE7EAF2)
    HQSheet(onDismissRequest = onDismiss, containerColor = Color.Transparent, grabber = false) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(8.dp).clip(shape)
            .background(Brush.verticalGradient(listOf(surface,
                if (net.sitekings.hermeshq.ui.LocalHQSkinned.current) surface else wash)))
            .border(1.dp, HQColors.glassEdge, shape).verticalScroll(rememberScrollState()).padding(vertical = 10.dp)) {
            SheetHeader(if (selected.isEmpty()) "Add" else "Photos", onDismiss, action = when {
                media == null -> null
                selected.isNotEmpty() -> "Add (${selected.size})"
                else -> "Photos"
            }) {
                if (selected.isEmpty()) browse() else {
                    add(selected, AttachmentImporter.Origin.PHOTOS)
                    onDismiss()
                }
            }
            if (media != null) {
                RecentPhotos(recent, selected, ::browse) { uri ->
                    choose(if (uri in selected) selected - uri else selected + uri)
                }
                val hint = notice ?: when {
                    room == 0 -> "Remove an attachment to add more."
                    selected.isNotEmpty() -> "${selected.size} of $room selected · Tap Add to attach"
                    else -> null
                }
                if (hint != null) Text(hint, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(horizontal = 18.dp))
            }
            val available = selected.isEmpty()
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                AddTile("Camera", Icons.Outlined.CameraAlt, Color(0xFF0A84FF), enabled = available && media != null && room > 0) {
                    launchPicker {
                        val uri = MediaIntents.uri(ctx, MediaIntents.cameraFile(ctx))
                        cameraUri = uri
                        camera.launch(uri)
                    }
                }
                AddTile("Files", Icons.Outlined.Description, Color(0xFF30D158), enabled = available && media != null && room > 0) {
                    launchPicker { files.launch(arrayOf("*/*")) }
                }
                AddTile("Link", Icons.Rounded.Link, Color(0xFF64D2FF), available) { onDismiss(); sheets.link = true }
                AddTile("Commands", Icons.Rounded.KeyboardCommandKey, Color(0xFFFF9F0A), available) { onDismiss(); sheets.commands = true }
            }
            ModelCard(chat, state.model.model, state.model.provider, state.model.reasoningEffort, head, onAllModels = {
                if (available) { onDismiss(); sheets.models = true } else notice = "Add or deselect your photos before changing models."
            }) { level ->
                scope.launch { chat.setReasoning(level) }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.AddTile(title: String, icon: ImageVector, tint: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).height(84.dp).addSurface().clickable(enabled = enabled, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = if (enabled) tint else HQColors.label3, modifier = Modifier.size(26.dp))
        Spacer(Modifier.height(8.dp))
        Text(title, style = HQType.footnote, color = if (enabled) HQColors.label else HQColors.label3, maxLines = 2, textAlign = TextAlign.Center)
    }
}

/** The model card: head, model name, provider, All Models; then Thinking with its eight stops. */
@Composable
fun ModelCard(chat: ChatSession, model: String, provider: String, effort: String, head: Head, onAllModels: () -> Unit, onThinking: (String) -> Unit) {
    var context by remember(chat, model) { mutableStateOf<String?>(null) }
    LaunchedEffect(chat, model) {
        val percent = runCatching { chat.activeContextPercent() }.getOrNull()
        if (percent != null) context = "${percent.roundToInt()}% context"
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).addSurface().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HeadView(head, 34.dp)
            Spacer(Modifier.width(12.dp))
            Text(if (model.isBlank()) "Model" else ModelNames.displayName(model), style = HQType.headline, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Row(
                Modifier.clip(CircleShape).background(HQColors.tint.copy(alpha = 0.15f)).border(1.dp, HQColors.tint.copy(alpha = 0.4f), CircleShape).clickable(onClick = onAllModels).padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, null, tint = HQColors.tintText, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(4.dp))
                Text("All Models", style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tintText)
            }
        }
        if (provider.isNotBlank()) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = HQColors.label2, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            val balance = net.sitekings.hermeshq.chat.UsageLimitsModel.menuSubtitle(chat.usageCatalog, provider)
            Text(listOfNotNull(providerName(provider), context, balance).joinToString(" · "), style = HQType.footnote, color = HQColors.label2)
        }
        ThinkingSlider(effort, onThinking)
    }
}

@Composable
private fun Modifier.addSurface(): Modifier {
    val shape = RoundedCornerShape(22.dp)
    return clip(shape).background(HQColors.fill3).border(1.dp, Brush.verticalGradient(listOf(HQColors.label.copy(alpha = 0.18f), HQColors.glassEdge)), shape)
}

private fun providerName(slug: String) = slug.split('-', '_').joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThinkingSlider(effort: String, onPick: (String) -> Unit) {
    var index by remember(effort) { mutableFloatStateOf(ThinkingLevels.index(effort.ifEmpty { "medium" }).toFloat()) }
    val level = ThinkingLevels.stops[index.toInt().coerceIn(0, ThinkingLevels.stops.lastIndex)]
    Spacer(Modifier.height(10.dp))
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(HQColors.separator))
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Thinking", style = HQType.headline, color = HQColors.label, modifier = Modifier.weight(1f))
        Text(ThinkingLevels.label(level), style = HQType.subheadline, color = HQColors.label)
    }
    // Appearance › Chats › Thinking Bar: the drive's look under the knob and its feel at each level.
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    val drive by net.sitekings.hermeshq.settings.ChatLookPrefs.get(ctx).thinkingDrive.collectAsState()
    val still = net.sitekings.hermeshq.settings.AppPrefs.get(ctx).decorativeStill(ctx) || !android.animation.ValueAnimator.areAnimatorsEnabled()
    val top = (ThinkingLevels.stops.size - 1).toFloat()
    var felt by remember(effort) { mutableIntStateOf(index.toInt()) }
    val interaction = remember { MutableInteractionSource() }
    val sky = rememberDriveEffects(drive, interaction, index / top, still)
    val calm = drive == ThinkingDrive.CALM
    val tint = HQColors.tint
    Box(Modifier.fillMaxWidth()) {
        ThinkingDriveFill(drive, index / top, still, sky.pulse, Modifier.matchParentSize())
        Slider(
            value = index,
            onValueChange = { v ->
                index = v
                val step = kotlin.math.round(v).toInt()
                if (step != felt) { felt = step; driveHaptic(view, drive, step / top) }
            },
            valueRange = 0f..top,
            steps = ThinkingLevels.stops.size - 2,
            onValueChangeFinished = { onPick(ThinkingLevels.stops[index.roundToInt()]) },
            interactionSource = interaction,
            thumb = {
                val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
                androidx.compose.foundation.Canvas(Modifier.size(32.dp).onGloballyPositioned {
                    sky.knob = it.positionInWindow() + androidx.compose.ui.geometry.Offset(it.size.width / 2f, it.size.height / 2f)
                    sky.direction = if (rtl) -1f else 1f
                }) {
                    val energy = if (still) 0f else sky.pulse.strength
                    val heat = energy * index / top
                    val radius = 15.dp.toPx() + energy * (1f + sky.pulse.flare) * 1.5.dp.toPx()
                    val ink = if (drive == ThinkingDrive.AFTERBURNER) driveFlame(tint, heat) else androidx.compose.ui.graphics.lerp(tint, Color(0xFFC9F4FF), heat)
                    drawCircle(if (calm) Color.White else Color(0xFF110F1C), radius)
                    drawCircle(ink, radius - 2.5.dp.toPx())
                }
            },
            colors = if (calm) SliderDefaults.colors(activeTrackColor = tint) else SliderDefaults.colors(
                activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent,
                activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
            modifier = Modifier.semantics { contentDescription = "Thinking" },
        )
    }
}

/** The Commands sheet (spec 1x-menus §7.3): the chat's commands by section, then Skills, with search. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommandsSheet(chat: ChatSession, botChat: Boolean, onPick: (SlashCatalog.Row, CommandsCatalog?) -> Unit, onDismiss: () -> Unit) {
    var catalog by remember { mutableStateOf(chat.cachedCatalog) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(attempt) {
        runCatching { chat.commandsCatalog(fresh = attempt > 0) }.onSuccess { catalog = it; error = null }
            .onFailure { if (catalog == null) error = "Couldn’t load commands." }
    }
    HQSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            SheetHeader("Commands", onDismiss)
            SearchField(query, "Search Commands") { query = it }
            val sections = catalog?.let { SlashCatalog.filter(SlashCatalog.sections(it, isBotChat = botChat), query) }
            Box(Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 560.dp)) {
                when {
                    sections == null && error != null -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error!!, style = HQType.body, color = HQColors.label2)
                        TextButton(onClick = { attempt++ }) { Text("Try Again") }
                    }
                    sections == null -> net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.align(Alignment.Center))
                    sections.isEmpty() -> Text(if (query.isEmpty()) "No Commands Available" else "No Results", style = HQType.body, color = HQColors.label2, modifier = Modifier.align(Alignment.Center))
                    else -> LazyColumn {
                        sections.forEach { s ->
                            item(key = "h" + s.title) { Text(s.title, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 2.dp)) }
                            s.rows.forEach { r -> item(key = s.title + r.command) { CommandRow(r) { onDismiss(); onPick(r, catalog) } } }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchField(value: String, placeholder: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(12.dp)).background(HQColors.fill3).padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Search, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, style = HQType.body, color = HQColors.label3)
            androidx.compose.foundation.text.BasicTextField(
                value, onChange, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth().semantics { contentDescription = placeholder },
            )
        }
    }
}

/**
 * All Models (spec 1x-menus §2; upstream ModelSheetViewController): Favorites first, then `model.options`' providers and
 * their models with search, a star on each row, and each provider's heading folding its section (folds follow the
 * owner to Hermes Desktop). A pick is `config.set model` on this chat (applies to this chat only). An expensive model asks first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsSheet(chat: ChatSession, botName: String, initialQuery: String?, onDismiss: () -> Unit) {
    val state by chat.state.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var raw by remember { mutableStateOf(net.sitekings.hermeshq.models.ModelCatalogCache.cached(chat.accountKey, chat.profile)) }
    val providerPrefs = net.sitekings.hermeshq.settings.ProviderPrefs.get(context, chat.accountKey)
    val chosen by providerPrefs.state.collectAsState()
    val modelPrefs = remember(chat.accountKey) { net.sitekings.hermeshq.models.ModelPrefs.get(context, chat.accountKey) }
    val prefsVersion by modelPrefs.version.collectAsState()
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf(initialQuery ?: "") }
    var attempt by remember { mutableStateOf(0) }
    var confirm by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(attempt) {
        error = null
        // Tries twice before it says so (spec 3x-composer §12).
        var last: Throwable? = null
        repeat(2) {
            val r = runCatching { ProviderOption.list(chat.modelOptions()) }
            if (r.isSuccess) {
                val read = r.getOrThrow()
                net.sitekings.hermeshq.models.ModelCatalogCache.store(chat.accountKey, chat.profile, read)
                net.sitekings.hermeshq.models.ModelMenus.noteCatalog(modelPrefs, chat.profile, read)
                raw = read
                return@LaunchedEffect
            }
            last = r.exceptionOrNull()
        }
        error = "Couldn’t load the models. ${(last as? net.sitekings.hermeshq.net.GatewayError)?.friendly ?: last?.message ?: ""}".trim()
    }
    // Settings › Providers › Show in Model Menus and the lists from Hermes Desktop; the model in use always stays.
    val providers = raw?.let { net.sitekings.hermeshq.settings.ProviderPrefs.apply(it, chosen, keep = state.model.provider.ifBlank { null }, keepModel = state.model.model) }
    fun pick(model: String, provider: String, confirmed: Boolean = false) {
        scope.launch {
            when (val r = chat.switchModel(model, provider, confirmed)) {
                ChatSession.SwitchResult.Done -> onDismiss()
                is ChatSession.SwitchResult.Confirm -> confirm = Triple(model, provider, r.message)
                is ChatSession.SwitchResult.Failed -> failed = r.message
            }
        }
    }
    HQSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            SheetHeader("All Models", onDismiss)
            Text("Applies to this chat only. Change $botName’s default in Bot Info.", style = HQType.footnote, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp))
            SearchField(query, "Search Models") { query = it }
            Box(Modifier.fillMaxWidth().heightIn(min = 240.dp, max = 600.dp)) {
                val list = providers
                when {
                    list == null && error != null -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error!!, style = HQType.body, color = HQColors.label2, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        TextButton(onClick = { attempt++ }) { Text("Try Again") }
                    }
                    list == null -> net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.align(Alignment.Center))
                    else -> {
                        // Favourites resolve against the whole catalog (hidden models included), as Hermes Desktop does.
                        val favorites = remember(raw, chosen, prefsVersion) {
                            val named = raw.orEmpty().map { it.copy(name = chosen.name(it.slug, it.name)) }
                            net.sitekings.hermeshq.models.ModelMenus.favoriteRows(net.sitekings.hermeshq.models.ModelMenus.choices(named), modelPrefs.favorites)
                        }
                        val folded = remember(prefsVersion) { modelPrefs.foldedProviders }
                        val sections = net.sitekings.hermeshq.models.ModelMenus.sheetSections(list, query, favorites)
                        LazyColumn {
                            sections.forEach { section ->
                                val isFolded = net.sitekings.hermeshq.models.ModelMenus.isFolded(section, query, folded)
                                item(key = "p" + section.provider) {
                                    val foldable = !section.isFavorites && query.isBlank()
                                    Row(
                                        Modifier.fillMaxWidth().then(if (foldable) Modifier.clickable {
                                            modelPrefs.setFoldedProviders(if (isFolded) folded - section.provider else folded + section.provider)
                                        } else Modifier).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(section.title, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.weight(1f))
                                        if (foldable) Icon(Icons.Rounded.ChevronRight, if (isFolded) "Show ${section.title}" else "Fold ${section.title}", tint = HQColors.label3,
                                            modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = if (isFolded) 0f else 90f })
                                    }
                                }
                                if (!isFolded) section.models.forEach { m ->
                                    item(key = section.provider + "/" + m.provider + "/" + m.id) {
                                        val current = m.id == state.model.model && (state.model.provider.isBlank() || state.model.provider.equals(m.provider, true))
                                        val starred = remember(prefsVersion, m.key) { modelPrefs.isFavorite(m) }
                                        Row(Modifier.fillMaxWidth().clickable { if (!current) pick(m.id, m.provider) }.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                                Text(m.name, style = HQType.body, color = HQColors.label)
                                                Text(if (section.isFavorites) (m.providerName ?: m.provider) else m.id, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            if (current) Icon(Icons.Rounded.Check, "Current", tint = HQColors.tint)
                                            // Stars or unstars without picking (works offline: favourites live on this phone).
                                            androidx.compose.material3.IconButton(onClick = { modelPrefs.toggleFavorite(m.provider, m.id) }) {
                                                Icon(if (starred) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                                    if (starred) "Remove from Favorites" else "Add to Favorites",
                                                    tint = if (starred) HQColors.tint else HQColors.label3, modifier = Modifier.size(22.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    confirm?.let { (m, p, message) ->
        HQAlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Switch to ${ModelNames.pillLabel(m)}?") }, text = { Text(message) },
            confirmButton = { HQAlertButton(onClick = { confirm = null; pick(m, p, confirmed = true) }) { Text("Switch") } },
            dismissButton = { HQAlertButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
    failed?.let {
        HQAlertDialog(onDismissRequest = { failed = null }, title = { Text("Couldn’t Switch Models") }, text = { Text(it) }, confirmButton = { HQAlertButton(onClick = { failed = null }) { Text("OK") } })
    }
}

/** Thinking & Controls (the title menu): Thinking, Approvals for this bot, and YOLO for this chat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThinkingSheet(chat: ChatSession, head: Head, sheets: ChatSheets, onDismiss: () -> Unit) {
    val state by chat.state.collectAsState()
    val scope = rememberCoroutineScope()
    HQSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp).verticalScroll(rememberScrollState())) {
            SheetHeader("Thinking & Controls", onDismiss)
            ModelCard(chat, state.model.model, state.model.provider, state.model.reasoningEffort, head, onAllModels = { onDismiss(); sheets.models = true }) { scope.launch { chat.setReasoning(it) } }
            // [favorites] Switch Model: favourites, the star for this chat's model, recents (upstream ModelPanelModel).
            val switcher = rememberModelSwitcher(chat)
            ModelQuickList(chat) { switcher.pick(it) }
            ModelSwitchDialogs(switcher)
            // The catalog fills in once the list above has read it; Fast waits on it to know what the model offers.
            var catalogRead by remember(chat) { mutableIntStateOf(0) }
            DisposableEffect(chat) {
                val off = net.sitekings.hermeshq.models.ModelCatalogCache.listen(chat.accountKey) { catalogRead++ }
                onDispose(off)
            }
            val fast = remember(catalogRead, state.model.model, state.model.provider, state.model.fast) {
                net.sitekings.hermeshq.models.ModelPresets.fastControl(
                    net.sitekings.hermeshq.models.ModelCatalogCache.cached(chat.accountKey, chat.profile),
                    state.model.provider, state.model.model, state.model.fast,
                )
            }
            var fastBusy by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(24.dp)).background(HQColors.fill3).padding(horizontal = 16.dp, vertical = 6.dp)) {
                val toggleFast = { on: Boolean ->
                    fastBusy = true
                    scope.launch { chat.setFast(on); fastBusy = false }
                    Unit
                }
                Row(
                    Modifier.fillMaxWidth().alpha(if (fast.supported) 1f else 0.5f)
                        .clickable(enabled = fast.supported && !fastBusy, role = androidx.compose.ui.semantics.Role.Switch) { toggleFast(!fast.on) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Bolt, null, tint = if (fast.supported && fast.on) HQColors.tintText else HQColors.label2, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Fast", style = HQType.body, color = HQColors.label)
                        Text(if (fast.supported) "The model's quicker tier, in this chat" else "Not on this model", style = HQType.footnote, color = HQColors.label2)
                    }
                    net.sitekings.hermeshq.ui.kit.HQSwitch(fast.supported && fast.on, null)
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Skip Approvals", style = HQType.body, color = HQColors.label)
                        Text("This chat runs commands without asking (YOLO).", style = HQType.footnote, color = HQColors.label2)
                    }
                    net.sitekings.hermeshq.ui.kit.HQSwitch(state.model.yolo) { scope.launch { chat.runSlash("/yolo") } }
                }
                if (state.model.approvalMode.isNotEmpty()) Text(
                    "Approvals: " + when (state.model.approvalMode) { "manual" -> "Ask Every Time"; "smart" -> "Smart"; "off" -> "Off"; else -> state.model.approvalMode },
                    style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(vertical = 6.dp),
                )
            }
        }
    }
}

/** Add Link (spec 3x-composer §4.2). */
@Composable
fun LinkDialog(onAttach: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val url = LinkText.normalised(text)
    val ok = LinkText.isLink(url)
    HQAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Link") },
        text = {
            Column {
                Text(if (text.isNotBlank() && !ok) "Include the full URL, e.g. https://…" else "The page is fetched and included with your next message.")
                HQTextField(text, { text = it }, "https://example.com/post", Modifier.padding(top = 8.dp).semantics { contentDescription = "Link" },
                    autoFocus = true, keyboardType = KeyboardType.Uri)
            }
        },
        confirmButton = { HQAlertButton(enabled = ok, onClick = { onAttach(url) }) { Text("Attach") } },
        dismissButton = { HQAlertButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Info (⋯ › More › Info): the chat's title, bot, model, folder and size. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatInfoSheet(chat: ChatSession, botName: String, onPullRequest: (net.sitekings.hermeshq.sessions.PullRequestCard.Focus) -> Unit = {}, onDismiss: () -> Unit) {
    val state by chat.state.collectAsState()
    val pr = LocalChatPullRequest.current
    HQSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp)) {
            SheetHeader("Info", onDismiss)
            val rows = listOfNotNull(
                "Title" to chat.title,
                "Bot" to botName,
                state.model.model.takeIf { it.isNotBlank() }?.let { "Model" to ModelNames.displayName(it) },
                state.model.provider.takeIf { it.isNotBlank() }?.let { "Provider" to providerName(it) },
                state.model.reasoningEffort.takeIf { it.isNotBlank() }?.let { "Thinking" to ThinkingLevels.label(it).substringBefore(" ·") },
                state.model.cwd?.let { "Folder" to it },
                "Messages" to (state.messages.count { it.role != net.sitekings.hermeshq.model.ChatMessage.Role.SYSTEM }.toString() + if (state.olderAvailable) "+" else ""),
            )
            Column(Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(18.dp)).background(HQColors.fill3)) {
                rows.forEach { (k, v) ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp)) {
                        Text(k, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                        Text(v, style = HQType.body, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1.4f), textAlign = TextAlign.End)
                    }
                }
                // [coding-pr-review] A coding chat's pull requests: each opens the PR card.
                net.sitekings.hermeshq.sessions.PullRequestCard.infoRows(pr?.status).forEachIndexed { i, row ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPullRequest(row.focus) }.padding(horizontal = 16.dp, vertical = 11.dp)
                            .semantics(mergeDescendants = true) { contentDescription = "${row.title}, ${row.label}" }
                            .testTag(if (i == 0) "info.pull-request" else "info.pull-request.$i"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        net.sitekings.hermeshq.ui.sessions.PrGlyph(row.state, 18.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(row.title, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                        Text(row.label, style = HQType.body, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
                        Icon(androidx.compose.material.icons.Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}
