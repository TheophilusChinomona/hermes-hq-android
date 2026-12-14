package net.sitekings.hermeshq.pages.artifacts

import net.sitekings.hermeshq.ui.pageColour
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuHeader
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.Icons
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.pages.PagesRest
import net.sitekings.hermeshq.ui.EmptyState
import net.sitekings.hermeshq.ui.ErrorState
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.MarkdownText
import net.sitekings.hermeshq.ui.SearchField
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.launch

private sealed class ArtifactRoute {
    data class Picture(val id: String) : ArtifactRoute()
    data class Text(val id: String) : ArtifactRoute()
    /** [linked-notes] A note another note links to (or a pin), carried whole: it isn't in the list. */
    /** [fragment]: the heading a link to this note named (`other.md#setup`), scrolled to once it shows. */
    data class Note(val record: ArtifactRecord, val linked: Boolean = false, val fragment: String? = null) : ArtifactRoute()
    data class Image(val record: ArtifactRecord) : ArtifactRoute()
    /** [pins] See All N: every pin. */
    data object Pinned : ArtifactRoute()
}

private enum class Segment(val label: String, val kind: ArtifactKind?) {
    ALL("All", null), IMAGES("Images", ArtifactKind.IMAGE), FILES("Files", ArtifactKind.FILE), LINKS("Links", ArtifactKind.LINK)
}

/**
 * The Artifacts tool page (docs/spec/1x-pages.md §5; upstream `App/Pages/Artifacts/ArtifactsViewController.swift`):
 * images, files and links from the bots' recent chats, with a picture viewer and a text viewer pushed on this tab's
 * own stack. Show in Chat calls [openChat] with the chat the artifact came from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArtifactsScreen(
    model: AppModel, openChat: (storedId: String, profile: String, title: String) -> Unit, showTitle: Boolean = true,
    /** Bot Info › Artifacts › All Artifacts: this bot's alone (no bot pill), as upstream's `fixedProfile`. */
    fixedProfile: String? = null,
    /** An artifact to open as the page appears (a tile or row tapped in Bot Info). */
    startWith: ArtifactRecord? = null,
) {
    val http = model.connection?.http
    if (http == null) {
        EmptyState("Not Connected", "Artifacts shows once this gateway is connected.")
        return
    }
    val store = remember(http) { ArtifactsStore.forGateway(http, model.scope) }
    val state by store.state.collectAsState()
    val roster by model.roster.collectAsState()
    val stack = remember { mutableStateListOf<ArtifactRoute>() }
    BackHandler(enabled = stack.isNotEmpty()) { stack.removeAt(stack.lastIndex) }
    var scopeName by rememberSaveable(http.account.key, fixedProfile) { mutableStateOf(fixedProfile ?: "all") }
    var segment by rememberSaveable(http.account.key) { mutableStateOf(Segment.ALL) }
    var query by remember { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var copied by remember { mutableStateOf<String?>(null) }
    // [pins] The synced pins (Tiles' document): read on show, changed from a row's hold menu.
    val tilesApi = remember(model) { net.sitekings.hermeshq.more.TilesApi(model) }
    var pins by remember(http.account.key) { mutableStateOf<List<net.sitekings.hermeshq.more.Tiles.Pin>>(emptyList()) }
    val pinScope = androidx.compose.runtime.rememberCoroutineScope()
    suspend fun readPins() { runCatching { tilesApi.load() }.onSuccess { d -> pins = d.pins } }
    LaunchedEffect(tilesApi) { readPins() }
    val pinKeys = pins.map { it.id }.toSet()

    val profiles = roster.bots.map { it.profile }
    val scopeValid = scopeName == "all" || scopeName in profiles
    val inScope = state.all.filter { !scopeValid || scopeName == "all" || (it.profile ?: "default") == scopeName }
    val words = query.trim().lowercase()
    val matching = if (words.isEmpty()) inScope else inScope.filter { "${it.label} ${it.value} ${it.sessionTitle}".lowercase().contains(words) }

    // §5.3: a pass on the first show, then on later shows when the last is over 60 s old.
    LaunchedEffect(store, profiles) { store.refresh(profiles, model::ownerName) }

    fun showInChat(r: ArtifactRecord) = openChat(r.sessionId, r.profile ?: "default", r.sessionTitle)
    fun togglePin(r: ArtifactRecord) {
        val key = ArtifactPinning.key(r)
        val pinned = key in pinKeys
        pinScope.launch {
            try {
                if (pinned) tilesApi.unpin(key)
                else tilesApi.edit { list -> net.sitekings.hermeshq.more.TilePins.adding(list, ArtifactPinning.record(r, System.currentTimeMillis() / 1000.0)) }
                readPins()
                copied = if (pinned) "Unpinned" else "Pinned"
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                copied = (if (pinned) "Couldn’t unpin: " else "Couldn’t pin: ") + (e.message ?: "Try again.")
            }
        }
    }
    val clipboard = LocalClipboardManager.current
    fun copy(text: String) {
        clipboard.setText(AnnotatedString(text))
        copied = "Copied"
    }

    val context = LocalContext.current
    fun open(r: ArtifactRecord) {
        when {
            r.kind == ArtifactKind.LINK || (r.kind == ArtifactKind.IMAGE && r.value.startsWith("http")) ->
                if (!openExternal(context, r.href)) copy(r.href)
            r.kind == ArtifactKind.IMAGE -> stack.add(if (state.all.any { it.id == r.id }) ArtifactRoute.Picture(r.id) else ArtifactRoute.Image(r))
            ArtifactWords.isText(r) -> stack.add(if (state.all.any { it.id == r.id }) ArtifactRoute.Text(r.id) else ArtifactRoute.Note(r))
            else -> copied = "Android can’t preview this file here. Its path is in the ⋯ menu."
        }
    }

    LaunchedEffect(startWith?.id) { startWith?.let(::open) }

    // [linked-notes] A link in a note: the web outside, another file on the stack, a heading in the same note stays.
    fun follow(from: ArtifactRecord, kind: ArtifactLinks.Kind) {
        when (kind) {
            is ArtifactLinks.Kind.External -> if (!openExternal(context, kind.url)) copy(kind.url)
            is ArtifactLinks.Kind.File -> {
                val path = ArtifactLinks.linkedNotePath(from.value, kind.target)
                if (path.isEmpty() || path == from.value) return
                val next = ArtifactLinks.linkedRecord(from, path)
                when {
                    ArtifactWords.isText(next) -> stack.add(ArtifactRoute.Note(next, linked = true, fragment = kind.fragment))
                    ArtifactCollector.kind(path) == ArtifactKind.IMAGE -> stack.add(ArtifactRoute.Image(next.copy(kind = ArtifactKind.IMAGE)))
                    else -> copied = "Couldn’t open ${next.label} here."
                }
            }
            is ArtifactLinks.Kind.Hash, ArtifactLinks.Kind.Inert -> Unit
        }
    }

    when (val top = stack.lastOrNull()) {
        is ArtifactRoute.Picture -> state.all.firstOrNull { it.id == top.id }?.let { r ->
            PictureViewer(store, r, back = { stack.removeAt(stack.lastIndex) }, showInChat = { showInChat(r) }, copyPath = { copy(r.value) })
            return
        }
        is ArtifactRoute.Text -> state.all.firstOrNull { it.id == top.id }?.let { r ->
            TextViewer(store, r, back = { stack.removeAt(stack.lastIndex) }, showInChat = { showInChat(r) }, follow = { k -> follow(r, k) })
            return
        }
        is ArtifactRoute.Note -> {
            val r = top.record
            TextViewer(store, r, back = { stack.removeAt(stack.lastIndex) }, showInChat = { showInChat(r) }, follow = { k -> follow(r, k) },
                linked = top.linked, fragment = top.fragment)
            return
        }
        is ArtifactRoute.Image -> {
            val r = top.record
            PictureViewer(store, r, back = { stack.removeAt(stack.lastIndex) }, showInChat = { showInChat(r) }, copyPath = { copy(r.value) })
            return
        }
        ArtifactRoute.Pinned -> {
            val shownPins = ArtifactPinning.visible(pins, if (scopeValid) scopeName else "all", "")
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                net.sitekings.hermeshq.ui.kit.GlassNavBar("${shownPins.size} Pinned", onBack = { stack.removeAt(stack.lastIndex) })
                if (shownPins.isEmpty()) EmptyState("No Pins", PIN_EMPTY)
                else LazyColumn(Modifier.fillMaxSize()) {
                    items(shownPins, key = { it.id }) { pin ->
                        val r = ArtifactPinning.asRecord(pin)
                        ArtifactRow(r.copy(label = pin.name), open = { open(r) }, showInChat = { showInChat(r) }, copy = ::copy, pinned = true, togglePin = { togglePin(r) })
                    }
                }
            }
            return
        }
        null -> {}
    }

    val artifactsList = rememberLazyListState()
    Box(Modifier.fillMaxSize().pageColour(MaterialTheme.colorScheme.background)) {
        Column(Modifier.fillMaxSize()) {
            val pill: @Composable () -> Unit = { if (profiles.size >= 2 && fixedProfile == null) ScopePill(model, profiles, if (scopeValid) scopeName else "all") { scopeName = it } }
            val searchButton: @Composable () -> Unit = {
                net.sitekings.hermeshq.ui.kit.GlassCircleButton(androidx.compose.material.icons.Icons.Filled.Search, "Search Artifacts") {
                    searching = !searching; if (!searching) query = ""
                }
            }
            if (showTitle) net.sitekings.hermeshq.ui.kit.LargeTitleHeader("Artifacts", collapsed = net.sitekings.hermeshq.ui.kit.rememberTitleCollapsed(artifactsList)) { pill(); searchButton() }
            else Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) { pill(); searchButton() }
            SegmentBar(segment) { segment = it }
            if (searching) SearchField(query, { query = it }, "Search artifacts")
            PullToRefreshBox(
                isRefreshing = state.refreshing && state.loaded,
                onRefresh = { store.refresh(profiles, model::ownerName, force = true) },
                modifier = Modifier.fillMaxSize(),
            ) {
                val shown = matching.filter { segment.kind == null || it.kind == segment.kind }
                when {
                    // [pins] The shelf leads All (the segments narrow to one kind; pins are every kind).
                    shown.isNotEmpty() || (segment == Segment.ALL && pins.isNotEmpty()) -> ArtifactList(
                        model, shown, segment, store, ::open, ::showInChat, ::copy, artifactsList,
                        pinned = if (segment == Segment.ALL) ArtifactPinning.visible(pins, if (scopeValid) scopeName else "all", query) else emptyList(),
                        pinKeys = pinKeys, togglePin = ::togglePin, seeAllPins = { stack.add(ArtifactRoute.Pinned) },
                    ) { segment = Segment.IMAGES }
                    !state.loaded || (state.refreshing && state.all.isEmpty()) -> Box(Modifier.fillMaxSize(), Alignment.Center) { net.sitekings.hermeshq.ui.kit.ActivitySpinner() }
                    state.error != null && state.all.isEmpty() -> ErrorState("Couldn’t Load Artifacts. ${state.error}") {
                        store.refresh(profiles, model::ownerName, force = true)
                    }
                    else -> {
                        val bot = scopeName.takeIf { scopeValid && it != "all" }?.let(model::ownerName)
                        val (title, body) = ArtifactWords.empty(segment.kind, bot, query)
                        EmptyState(title, body)
                    }
                }
            }
        }
        val line = copied ?: state.notice
        line?.let { text ->
            LaunchedEffect(text) { delay(if (copied != null) 2000 else 10_000); copied = null; store.clearNotice() }
            Text(
                text, color = MaterialTheme.colorScheme.inverseOnSurface, fontSize = 14.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp).clip(RoundedCornerShape(22.dp))
                    .background(MaterialTheme.colorScheme.inverseSurface).padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

/** The empty Pinned page's words (upstream). */
private const val PIN_EMPTY = "Pin the pages, pictures and files your bots make, and keep them one tap away."

/** Opens a web address in the default browser; false when no app can (the caller copies it instead). */
private fun openExternal(context: android.content.Context, href: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(href)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    false
}

/** iOS's segmented control: a glass capsule, the chosen segment filled with the tint. */
@Composable
private fun SegmentBar(segment: Segment, pick: (Segment) -> Unit) {
    net.sitekings.hermeshq.ui.kit.HQSegments(
        Segment.entries.map { it.label }, Segment.entries.indexOf(segment), { pick(Segment.entries[it]) },
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), prominent = true,
    )
}

@Composable
private fun ScopePill(model: AppModel, profiles: List<String>, current: String, pick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Box(Modifier.height(44.dp).glass(CircleShape).tap { open = true }.padding(horizontal = 18.dp), Alignment.Center) {
            Text(if (current == "all") "All Bots" else model.ownerName(current), style = HQType.headline.copy(fontWeight = FontWeight.Normal), color = HQColors.label, maxLines = 1)
        }
        HQMenu(expanded = open, onDismissRequest = { open = false }) {
            val ordered = profiles.sortedBy { if (model.botFor(it)?.isDefault == true) 0 else 1 }
            (listOf("all") + ordered).forEach { p ->
                HQMenuItem(if (p == "all") "All Bots" else model.ownerName(p), checked = p == current) { open = false; pick(p) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArtifactList(
    model: AppModel,
    shown: List<ArtifactRecord>,
    segment: Segment,
    store: ArtifactsStore,
    open: (ArtifactRecord) -> Unit,
    showInChat: (ArtifactRecord) -> Unit,
    copy: (String) -> Unit,
    list: androidx.compose.foundation.lazy.LazyListState,
    pinned: List<net.sitekings.hermeshq.more.Tiles.Pin> = emptyList(),
    pinKeys: Set<String> = emptySet(),
    togglePin: (ArtifactRecord) -> Unit = {},
    seeAllPins: () -> Unit = {},
    showAllImages: () -> Unit,
) {
    val images = shown.filter { it.kind == ArtifactKind.IMAGE }
    val rows = shown.filter { it.kind != ArtifactKind.IMAGE }
    val gridImages = if (segment == Segment.ALL) images.take(24) else images
    var limit by remember(segment) { mutableStateOf(100) }
    val nearEnd by remember { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 10 } }
    LaunchedEffect(nearEnd, rows.size) { if (nearEnd && limit < rows.size) limit += 100 }
    val days = remember(rows, limit) { groupByDay(rows.take(limit)) }

    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = net.sitekings.hermeshq.ui.TabBarClearance)) {
        if (pinned.isNotEmpty()) {
            item(key = "pinned-header") { SectionTitle("Pinned") }
            items(pinned.take(ArtifactPinning.ROWS_ON_ARTIFACTS), key = { "pin-" + it.id }) { pin ->
                val r = ArtifactPinning.asRecord(pin)
                ArtifactRow(r.copy(label = pin.name), open = { open(r) }, showInChat = { showInChat(r) }, copy = copy, pinned = true, togglePin = { togglePin(r) })
            }
            if (pinned.size > ArtifactPinning.ROWS_ON_ARTIFACTS) item(key = "all-pins") {
                Text("See All ${pinned.size} ›", color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().clickable(onClick = seeAllPins).padding(16.dp).testTag("artifacts.all-pins"))
            }
        }
        if (gridImages.isNotEmpty()) item(key = "images-header") { SectionTitle("Images") }
        gridImages.chunked(3).forEachIndexed { i, chunk ->
            item(key = "img-row-$i-${chunk.first().id}") {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    chunk.forEach { r -> ImageTile(store, r, Modifier.weight(1f).clip(RoundedCornerShape(12.dp)), open = { open(r) }) }
                    repeat(3 - chunk.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (segment == Segment.ALL && images.size > gridImages.size) {
            item(key = "all-images") {
                Text(
                    "Show All ${images.size} Images ›", color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().clickable(onClick = showAllImages).padding(16.dp),
                )
            }
        }
        days.forEach { (day, records) ->
            item(key = "d-$day-${records.first().id}") { SectionTitle(day) }
            items(records, key = { it.id }) { r ->
                ArtifactRow(r, open = { open(r) }, showInChat = { showInChat(r) }, copy = copy, pinned = ArtifactPinning.key(r) in pinKeys, togglePin = { togglePin(r) })
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = HQType.title3.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2,
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, top = 18.dp, bottom = 8.dp))
}

private fun groupByDay(rows: List<ArtifactRecord>): List<Pair<String, List<ArtifactRecord>>> {
    val out = ArrayList<Pair<String, MutableList<ArtifactRecord>>>()
    for (r in rows) {
        val day = ArtifactWords.day(r.timestamp)
        if (out.lastOrNull()?.first == day) out.last().second.add(r) else out.add(day to mutableListOf(r))
    }
    return out
}

internal fun glyph(r: ArtifactRecord): androidx.compose.ui.graphics.vector.ImageVector {
    val i = androidx.compose.material.icons.Icons.Outlined
    return if (r.kind == ArtifactKind.LINK) i.Link else when (ArtifactWords.extension(r.value)) {
        "csv", "xlsx", "xls" -> i.TableChart
        "mp3", "wav", "ogg", "opus", "m4a", "flac" -> i.AudioFile
        "mp4", "mov", "mkv", "webm", "avi" -> i.VideoFile
        "zip", "tar", "gz" -> i.FolderZip
        else -> i.Description
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArtifactRow(r: ArtifactRecord, open: () -> Unit, showInChat: () -> Unit, copy: (String) -> Unit, pinned: Boolean = false, togglePin: (() -> Unit)? = null) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().combinedClickable(onClick = open, onLongClick = { menu = true }).padding(start = 18.dp, end = 18.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), Alignment.Center) {
                Icon(glyph(r), null, tint = HQColors.tint, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(middleTruncate(r.label, 34), style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    r.repeatBadge?.let { Text("  $it", style = HQType.footnote, color = HQColors.label2) }
                    if (pinned) Icon(androidx.compose.material.icons.Icons.Rounded.PushPin, "Pinned", tint = HQColors.label3, modifier = Modifier.padding(start = 6.dp).size(14.dp))
                }
                ArtifactWords.chatTitle(r.sessionTitle).takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = HQType.subheadline, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(ArtifactWords.time(r.timestamp), style = HQType.subheadline, color = HQColors.label2, maxLines = 1, modifier = Modifier.padding(start = 10.dp))
        }
        HQMenu(expanded = menu, onDismissRequest = { menu = false }) {
            HQMenuItem("Show in Chat", Icons.Outlined.ChatBubbleOutline) { menu = false; showInChat() }
            if (r.kind == ArtifactKind.LINK) HQMenuItem("Open in Browser", Icons.Outlined.Language) { menu = false; open() }
            HQMenuItem(if (r.kind == ArtifactKind.LINK) "Copy Link" else "Copy Path", Icons.Outlined.ContentCopy) {
                menu = false; copy(if (r.kind == ArtifactKind.LINK) r.href else r.value)
            }
            if (togglePin != null) {
                HQMenuDivider()
                HQMenuItem(if (pinned) "Unpin" else "Pin", if (pinned) androidx.compose.material.icons.Icons.Outlined.PushPin else androidx.compose.material.icons.Icons.Rounded.PushPin) { menu = false; togglePin() }
            }
        }
    }
    HorizontalDivider(Modifier.padding(start = 76.dp, end = 18.dp), thickness = 0.5.dp, color = HQColors.separator)
}

/** iOS's middle truncation for a file name: "local-354ec0497…nal_d26b9fd4.json". */
internal fun middleTruncate(text: String, max: Int): String {
    if (text.length <= max || max < 5) return text
    val tail = (max - 1) / 2
    val head = max - 1 - tail
    return text.take(head) + "…" + text.takeLast(tail)
}

/** A `data:image/…;base64,…` URL decoded to a bitmap, or null when it isn't one Android can draw (an SVG). */
private fun decodeDataUrl(url: String): ImageBitmap? {
    val comma = url.indexOf(',')
    if (!url.startsWith("data:image/") || comma < 0 || !url.substring(0, comma).endsWith(";base64")) return null
    val bytes = runCatching { Base64.decode(url.substring(comma + 1), Base64.DEFAULT) }.getOrNull() ?: return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}

private sealed class Loaded {
    data object Waiting : Loaded()
    data class Ready(val image: ImageBitmap) : Loaded()
    data class Failed(val reason: String) : Loaded()
}

@Composable
private fun rememberPicture(store: ArtifactsStore, r: ArtifactRecord): Loaded {
    val loaded by produceState<Loaded>(Loaded.Waiting, r.id) {
        value = try {
            val url = if (r.value.startsWith("data:")) r.value else store.imageDataUrl(r)
            withContext(Dispatchers.Default) { decodeDataUrl(url) }?.let { Loaded.Ready(it) } ?: Loaded.Failed("This picture can’t be shown here.")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Loaded.Failed(e.message?.takeIf { e is ArtifactsStore.OpenFailure } ?: PagesRest.reason(e))
        }
    }
    return loaded
}

@Composable
internal fun ImageTile(store: ArtifactsStore, r: ArtifactRecord, modifier: Modifier, open: () -> Unit) {
    Box(modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceContainerHighest).clickable(onClick = open), Alignment.Center) {
        if (r.value.startsWith("http")) {
            // A picture on another site isn't fetched with the gateway's sign-in: it opens in the browser.
            Text("🌐", fontSize = 28.sp)
        } else when (val p = rememberPicture(store, r)) {
            is Loaded.Ready -> Image(p.image, r.label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            is Loaded.Failed -> Text("⚠︎", fontSize = 24.sp, color = LocalChatColors.current.secondaryText)
            Loaded.Waiting -> {}
        }
    }
}

@Composable
private fun PictureViewer(store: ArtifactsStore, r: ArtifactRecord, back: () -> Unit, showInChat: () -> Unit, copyPath: () -> Unit) {
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val zoom = rememberTransformableState { z, pan, _ ->
        scale = (scale * z).coerceIn(1f, 6f)
        offset = if (scale == 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
    }
    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = back) { Text("‹ Back", color = Color.White, fontSize = 16.sp) }
            Text(r.label, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        Box(Modifier.weight(1f).fillMaxWidth().transformable(zoom), Alignment.Center) {
            when (val p = rememberPicture(store, r)) {
                is Loaded.Ready -> Image(
                    p.image, r.label, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
                )
                is Loaded.Failed -> Text(p.reason, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.padding(32.dp))
                Loaded.Waiting -> net.sitekings.hermeshq.ui.kit.ActivitySpinner(color = Color.White)
            }
        }
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(ArtifactWords.subtitle(r.sessionTitle, r.timestamp), color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
            Row {
                TextButton(onClick = showInChat) { Text("Show in Chat", color = Color.White) }
                TextButton(onClick = copyPath) { Text("Copy Path", color = Color.White) }
            }
        }
    }
}

@Composable
private fun TextViewer(
    store: ArtifactsStore, r: ArtifactRecord, back: () -> Unit, showInChat: () -> Unit,
    follow: (ArtifactLinks.Kind) -> Unit = {},
    /** A note opened from another note's link: its own loading and failure words (upstream `ArtifactLinkedNotes`). */
    linked: Boolean = false,
    /** [linked-notes] The heading to scroll to once the note shows (a link's `#fragment`). */
    fragment: String? = null,
) {
    val colors = LocalChatColors.current
    // [linked-notes] `#heading` links scroll the Preview to the heading (upstream `scroll(toFragment:)`).
    val scroll = rememberScrollState()
    val placed = remember(r.id) { HashMap<Int, Pair<String, androidx.compose.ui.layout.LayoutCoordinates>>() }
    var viewport by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    var pending by remember(r.id) { mutableStateOf(fragment) }
    var lastFragment by remember(r.id) { mutableStateOf<String?>(null) }
    val scrollScope = rememberCoroutineScope()
    val gap = with(androidx.compose.ui.platform.LocalDensity.current) { 12.dp.toPx() }
    val markdown = ArtifactWords.isMarkdown(r)
    var source by remember(r.id) { mutableStateOf(!markdown) }
    val loaded by produceState<Result<String>?>(null, r.id) {
        value = try {
            Result.success(store.text(r))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    Column(Modifier.fillMaxSize()) {
        net.sitekings.hermeshq.ui.kit.GlassNavBar(r.label, onBack = back) { net.sitekings.hermeshq.ui.more.GlassTextButton("Chat", onClick = showInChat) }
        if (markdown) {
            net.sitekings.hermeshq.ui.kit.HQSegments(
                listOf("Preview", "Source"), if (source) 1 else 0, { source = it == 1 }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
        val result = loaded
        when {
            result == null -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    net.sitekings.hermeshq.ui.kit.ActivitySpinner()
                    if (linked) Text("Loading ${r.label}…", style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(top = 10.dp))
                }
            }
            result.isFailure -> {
                val e = result.exceptionOrNull()
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (linked) Text("Couldn’t open ${r.label} here.", style = HQType.headline, color = HQColors.label, textAlign = TextAlign.Center)
                    Text(
                        if (e is ArtifactsStore.OpenFailure) e.message ?: "" else PagesRest.reason(e ?: Exception()),
                        color = colors.secondaryText, textAlign = TextAlign.Center, modifier = Modifier.padding(top = if (linked) 6.dp else 0.dp),
                    )
                }
            }
            else -> Column(
                Modifier.fillMaxSize().onGloballyPositioned { viewport = it }
                    .semantics { stateDescription = lastFragment?.let { "#$it" } ?: "" }.testTag("artifact.text")
                    .verticalScroll(scroll).padding(16.dp),
            ) {
                val text = result.getOrDefault("")
                /** Scrolls to the heading [frag] names; false when the note has no such heading (or it isn't placed yet). */
                fun scrollTo(frag: String): Boolean {
                    if (source) return false
                    val (words, nth) = ArtifactLinks.headingTarget(text, frag) ?: return false
                    val at = placed.entries.sortedBy { it.key }.map { it.value }
                        .filter { ArtifactLinks.plainHeading(it.first).trim() == words.trim() }.getOrNull(nth)?.second ?: return false
                    val port = viewport ?: return false
                    if (!at.isAttached || !port.isAttached) return false
                    val delta = at.positionInRoot().y - port.positionInRoot().y
                    val y = (scroll.value + delta - gap).toInt().coerceIn(0, scroll.maxValue)
                    scrollScope.launch { scroll.animateScrollTo(y) }
                    lastFragment = frag
                    return true
                }
                LaunchedEffect(text, source) {
                    val frag = pending ?: return@LaunchedEffect
                    if (source) return@LaunchedEffect
                    // After this pass's layout: the note was set a moment ago.
                    androidx.compose.runtime.withFrameNanos { }
                    pending = null
                    scrollTo(frag)
                }
                // [linked-notes] The note's links to files and headings are followed here; web links leave as before.
                if (!source) {
                    val outer = androidx.compose.ui.platform.LocalUriHandler.current
                    val handler = remember(outer, follow, text) {
                        object : androidx.compose.ui.platform.UriHandler {
                            override fun openUri(uri: String) {
                                val written = ArtifactLinks.noteLink(uri)
                                val kind = ArtifactLinks.classify(written ?: uri)
                                if (kind is ArtifactLinks.Kind.Hash) scrollTo(kind.fragment) else follow(kind)
                            }
                        }
                    }
                    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides handler) {
                        MarkdownText(remember(text) { ArtifactLinks.linkable(text) }, MaterialTheme.colorScheme.onSurface,
                            onHeading = { i, words, at -> placed[i] = words to at })
                    }
                }
                else SelectionContainer { Text(text, fontFamily = FontFamily.Monospace, fontSize = 13.sp) }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
