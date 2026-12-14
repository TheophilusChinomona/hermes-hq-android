package net.sitekings.hermeshq.ui.sessions
import androidx.compose.ui.semantics.contentDescription
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQSheet

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import net.sitekings.hermeshq.sessions.ProjectColors
import net.sitekings.hermeshq.sessions.SessionManualOrder
import net.sitekings.hermeshq.sessions.SessionProjectState
import net.sitekings.hermeshq.sessions.SessionProjects
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap
import kotlin.math.roundToInt

/** A project's colour: the owner's pick, else the key's muted tint (upstream `ProjectFolderTile`, saturation 0.65). */
@Composable
internal fun projectColor(key: String, color: Int?): Color {
    val (r, g, b) = ProjectColors.of(key, color, LocalHQDark.current)
    val lum = 0.299 * r + 0.587 * g + 0.114 * b
    fun muted(c: Double) = (lum + 0.65 * (c - lum)).coerceIn(0.0, 1.0).toFloat()
    return Color(muted(r), muted(g), muted(b))
}

/**
 * A project's mark: its colour's faint rounded square with a filled folder in the colour (a house for Home). Given the
 * project's [name] and no colour of the owner's, its initials stand in the colour instead (upstream `ProjectFolderTile`).
 */
@Composable
internal fun ProjectTile(key: String, home: Boolean, size: Dp, color: Int? = null, name: String? = null, emoji: String? = null) {
    val accent = if (home) HQColors.label2 else projectColor(key, color)
    val fill = if (home) HQColors.fill3 else accent.copy(alpha = if (LocalHQDark.current) (if (emoji != null) 0.3f else 0.22f) else (if (emoji != null) 0.24f else 0.14f))
    val initials = if (!home && color == null) name?.let(SessionProjects::initials) else null
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.27f)).background(fill), Alignment.Center) {
        // [project-look] The owner's emoji (Icon & Color) stands in for the folder or initials.
        if (!home && emoji != null) Text(emoji, maxLines = 1, style = HQType.body.copy(fontSize = with(LocalDensity.current) { (size * 0.5f).toSp() }))
        else if (initials != null) Text(
            initials, color = accent, maxLines = 1,
            style = HQType.body.copy(fontSize = with(LocalDensity.current) { (size * 0.39f).toSp() }, fontWeight = FontWeight.SemiBold),
        )
        else Icon(if (home) Icons.Rounded.Home else Icons.Rounded.Folder, null, tint = accent, modifier = Modifier.size(size * 0.56f))
    }
}

/** "Projects  14" over the first project, with New Project and Edit (Reorder Projects) or See All on the right. */
@Composable
internal fun ProjectsCaption(count: Int?, action: String?, onAction: (() -> Unit)?, onCreate: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp).testTag("sessions.projects.caption"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Projects", style = HQType.callout.copy(fontWeight = FontWeight.Medium), color = HQColors.label2)
        count?.let { Spacer(Modifier.width(8.dp)); Text("$it", style = HQType.callout, color = HQColors.label3) }
        Spacer(Modifier.weight(1f))
        if (onCreate != null) Box(Modifier.size(44.dp).tap(onClick = onCreate).testTag("sessions.projects.create"), Alignment.Center) {
            Icon(Icons.Outlined.CreateNewFolder, "New Project", tint = HQColors.tintText, modifier = Modifier.size(24.dp))
        }
        if (action != null && onAction != null) Text(
            action, style = HQType.callout, color = HQColors.tintText,
            modifier = Modifier.padding(start = 8.dp).tap(onClick = onAction).padding(vertical = 4.dp).testTag("sessions.projects.edit"),
        )
    }
}

/**
 * One project on the Projects side (owner's screenshot, upstream directory row): its tile (initials unless the owner
 * gave it a colour), the name, under it a short status ("Working" in grey, "3 new" in the tint, "Needs you" in orange)
 * ahead of the row's line, and a plain + at the right that starts a chat in it. The row opens the project's page.
 */
@Composable
internal fun ProjectDirectoryRow(
    key: String,
    title: String,
    home: Boolean,
    color: Int?,
    status: String?,
    state: SessionProjectState?,
    preview: String?,
    favorite: Boolean,
    onClick: () -> Unit,
    onNewChat: (() -> Unit)?,
    emoji: String? = null,
    working: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().tap(onClick = onClick).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp).testTag("sessions.project.$title"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProjectTile(key, home, 36.dp, color, name = title, emoji = emoji)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = HQType.body.copy(fontWeight = FontWeight.Medium), color = HQColors.label, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (favorite) Icon(Icons.Rounded.Star, "Favorite", tint = HQColors.label3, modifier = Modifier.padding(start = 4.dp).size(13.dp))
            }
            Row(Modifier.padding(top = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                if (status != null) Text(
                    status, maxLines = 1, modifier = Modifier.padding(end = 6.dp).testTag("sessions.project.status"),
                    style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold),
                    color = when (state) { SessionProjectState.NEEDS_YOU -> HQColors.orange; SessionProjectState.READY -> HQColors.tintText; else -> HQColors.label2 },
                )
                preview?.let { Text(it, style = HQType.subheadline, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        // A chat in this project is running: the same spinner a working chat's row shows, so a closed project says so.
        if (working) net.sitekings.hermeshq.ui.kit.ActivitySpinner(
            Modifier.padding(start = 6.dp).size(18.dp).semantics { contentDescription = "Working" }.testTag("sessions.project.working.$title"),
            color = HQColors.label2, strokeWidth = 2.dp,
        )
        if (onNewChat != null) Box(Modifier.padding(start = 6.dp).size(44.dp).tap(onClick = onNewChat).testTag("sessions.project.new.$title"), Alignment.Center) {
            Icon(Icons.Rounded.Add, "New Chat in $title", tint = HQColors.label, modifier = Modifier.size(24.dp))
        }
        else Spacer(Modifier.width(50.dp))
    }
}

/** A project on the Reorder page. */
internal data class ReorderItem(val key: String, val title: String, val home: Boolean, val canDelete: Boolean, val color: Int?)

/**
 * Edit (upstream `SessionGroupOrderPage`, "Reorder Projects"): each project with a drag handle, its star (a Favorite
 * stays above the rest) and, for a saved project, Remove; Use Default Order while a hand-picked order is in place.
 * Moves take effect on the list at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReorderProjectsSheet(
    items: List<ReorderItem>,
    favorites: Set<String>,
    custom: Boolean,
    onOrder: (List<String>) -> Unit,
    onFavorite: (String, Boolean) -> Unit,
    onDefault: () -> Unit,
    onDelete: (ReorderItem) -> Unit,
    onDismiss: () -> Unit,
) {
    HQSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surface) {
        ReorderProjectsContent(items, favorites, custom, onOrder, onFavorite, onDefault, onDelete, onDismiss)
    }
}

@Composable
internal fun ReorderProjectsContent(
    items: List<ReorderItem>,
    favorites: Set<String>,
    custom: Boolean,
    onOrder: (List<String>) -> Unit,
    onFavorite: (String, Boolean) -> Unit,
    onDefault: () -> Unit,
    onDelete: (ReorderItem) -> Unit,
    onDismiss: () -> Unit,
) {
    var list by remember(items) { mutableStateOf(items) }
    var removing by remember { mutableStateOf<ReorderItem?>(null) }
    val favoriteItems = list.filter { it.key in favorites }
    val otherItems = list.filter { it.key !in favorites }

    /** A move inside one lane (the favorites, or the rest), written back over the whole order. */
    fun move(lane: List<ReorderItem>, from: Int, to: Int) {
        val moved = SessionManualOrder.moved(lane.map { it.key }, from, to)
        if (moved == lane.map { it.key }) return
        val laneKeys = lane.map { it.key }.toSet()
        val byKey = list.associateBy { it.key }
        val rest = moved.iterator()
        list = list.map { if (it.key in laneKeys) byKey.getValue(rest.next()) else it }
        onOrder(list.map { it.key })
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp).testTag("sessions.reorder")) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text("Reorder Projects", style = HQType.headline, color = HQColors.label, modifier = Modifier.align(Alignment.Center))
            Box(Modifier.align(Alignment.CenterEnd).size(32.dp).clip(CircleShape).background(HQColors.fill3).tap(onClick = onDismiss), Alignment.Center) {
                Icon(Icons.Rounded.Close, "Close", tint = HQColors.label2, modifier = Modifier.size(18.dp))
            }
        }
        if (favoriteItems.isNotEmpty()) {
            SectionLabel("Favorites")
            Lane(favoriteItems, true, ::move, onFavorite, { removing = it })
            SectionLabel("Projects")
        } else Spacer(Modifier.height(12.dp))
        Lane(otherItems, false, ::move, onFavorite, { removing = it })
        Text(
            "Drag a project by its handle to move it. A starred project is a Favorite and stays on top.",
            style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
        )
        if (custom) {
            Box(
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer).tap(onClick = onDefault).padding(16.dp).testTag("sessions.reorder.default"),
            ) { Text("Use Default Order", style = HQType.body, color = HQColors.tintText) }
            Text("The project with the newest chat first, Home last. Favorites stay on top.", style = HQType.footnote,
                color = HQColors.label2, modifier = Modifier.padding(horizontal = 32.dp))
        }
    }

    removing?.let { item ->
        val folder = if (item.key.startsWith("/") || item.key.startsWith("~/")) "${item.key}\n\n" else ""
        HQAlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove “${item.title}”?") },
            text = { Text(folder + "Its chats and its folder are kept. Chats still in the folder will show under the folder’s name instead.") },
            confirmButton = { HQAlertButton({ removing = null; onDelete(item) }) { Text("Remove Saved Project", color = HQColors.red) } },
            dismissButton = { HQAlertButton({ removing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 32.dp, top = 18.dp, bottom = 6.dp))
}

private val ROW_HEIGHT = 52.dp

/** One lane's rows in a card; a row's handle drags it within the lane. */
@Composable
private fun Lane(
    lane: List<ReorderItem>,
    favorite: Boolean,
    move: (List<ReorderItem>, Int, Int) -> Unit,
    onFavorite: (String, Boolean) -> Unit,
    onRemove: (ReorderItem) -> Unit,
) {
    val rowPx = with(LocalDensity.current) { ROW_HEIGHT.toPx() }
    var dragging by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val current by rememberUpdatedState(lane)
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) {
        lane.forEachIndexed { index, item -> key(item.key) {
            val held = dragging == item.key
            if (index > 0) HorizontalDivider(Modifier.padding(start = 52.dp), color = HQColors.separator)
            Row(
                Modifier.fillMaxWidth().height(ROW_HEIGHT).zIndex(if (held) 1f else 0f)
                    .offset { IntOffset(0, if (held) offset.roundToInt() else 0) }
                    .background(if (held) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)
                    .padding(start = 14.dp, end = 4.dp)
                    .semantics {
                        customActions = listOfNotNull(
                            if (index > 0) CustomAccessibilityAction("Move Up") { move(current, index, index - 1); true } else null,
                            if (index < lane.size - 1) CustomAccessibilityAction("Move Down") { move(current, index, index + 1); true } else null,
                        )
                    }
                    .testTag("sessions.reorder.${item.title}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProjectTile(item.key, item.home, 24.dp, item.color)
                Spacer(Modifier.width(12.dp))
                Text(item.title, style = HQType.body, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (item.canDelete) Box(Modifier.size(44.dp).tap { onRemove(item) }, Alignment.Center) {
                    Icon(Icons.Outlined.Delete, "Remove ${item.title}", tint = HQColors.red, modifier = Modifier.size(20.dp))
                }
                if (!item.home) Box(Modifier.size(44.dp).tap { onFavorite(item.key, !favorite) }.testTag("sessions.reorder.star.${item.title}"), Alignment.Center) {
                    Icon(
                        if (favorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        if (favorite) "Remove ${item.title} from Favorites" else "Add ${item.title} to Favorites",
                        tint = if (favorite) HQColors.tintText else HQColors.label3, modifier = Modifier.size(22.dp),
                    )
                }
                Box(
                    Modifier.size(44.dp).pointerInput(item.key) {
                        detectDragGestures(
                            onDragStart = { dragging = item.key; offset = 0f },
                            onDragEnd = { dragging = null; offset = 0f },
                            onDragCancel = { dragging = null; offset = 0f },
                        ) { change, amount ->
                            change.consume()
                            offset += amount.y
                            val keys = current.map { it.key }
                            val at = keys.indexOf(item.key)
                            if (offset > rowPx / 2 && at < keys.size - 1) { move(current, at, at + 1); offset -= rowPx }
                            else if (offset < -rowPx / 2 && at > 0) { move(current, at, at - 1); offset += rowPx }
                        }
                    },
                    Alignment.Center,
                ) { Icon(Icons.Rounded.DragHandle, "Reorder ${item.title}", tint = HQColors.label3, modifier = Modifier.size(22.dp)) }
            }
        } }
    }
}
