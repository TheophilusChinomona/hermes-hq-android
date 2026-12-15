package net.sitekings.hermeshq.pages.kanban

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** Reveal only. A drag must never run a transition, archive or request deletion. */
@Composable
internal fun TaskSwipe(
    status: String, move: (String) -> Unit, more: () -> Unit, archive: () -> Unit,
    requestDelete: () -> Unit, content: @Composable () -> Unit,
) {
    val quick = KanbanModel.quickMove(status)?.takeUnless { KanbanModel.isLocked(it.first) }
    val done = status == "done"
    BoxWithConstraints(Modifier.fillMaxWidth().clipToBounds()) {
        val width = minOf(68.dp, maxWidth / 4)
        val unit = with(LocalDensity.current) { width.toPx() }
        val start = if (quick == null) 0f else unit
        val end = if (done) -3 * unit else -2 * unit
        var offset by remember(status, unit) { mutableFloatStateOf(0f) }
        fun run(action: () -> Unit) { offset = 0f; action() }
        @Composable fun Button(label: String, icon: ImageVector, tint: Color, action: () -> Unit) {
            Column(Modifier.width(width).clickable { run(action) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(42.dp).background(tint, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
                Text(label, fontSize = 11.sp, maxLines = 1)
            }
        }
        Box(Modifier.fillMaxWidth().draggable(
            state = rememberDraggableState { offset = (offset + it).coerceIn(end, start) },
            orientation = Orientation.Horizontal,
            reverseDirection = LocalLayoutDirection.current == LayoutDirection.Rtl,
            onDragStopped = {
                offset = when {
                    offset > unit * 0.5f -> start
                    offset < -unit * 0.5f -> end
                    else -> 0f
                }
            },
        )) {
            if (offset > 0 && quick != null) Row(Modifier.align(Alignment.CenterStart).offset { IntOffset((offset - start).roundToInt(), 0) }) {
                Button(quick.second, if (done) Icons.AutoMirrored.Outlined.Undo else Icons.Outlined.CheckCircle,
                    MaterialTheme.colorScheme.primary) { move(quick.first) }
            }
            if (offset < 0) Row(Modifier.align(Alignment.CenterEnd).offset { IntOffset((offset - end).roundToInt(), 0) }) {
                Button("More", Icons.Outlined.MoreHoriz, Color(0xFF787880), more)
                if (done) Button("Archive", Icons.Outlined.Archive, Color(0xFF5856D6), archive)
                Button("Delete", Icons.Outlined.Delete, Color(0xFFFF3B30), requestDelete)
            }
            Box(Modifier.offset { IntOffset(offset.roundToInt(), 0) }) {
                content()
                if (offset != 0f) Box(Modifier.matchParentSize().clickable { offset = 0f })
            }
        }
    }
}
