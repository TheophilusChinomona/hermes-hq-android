package net.sitekings.hermeshq.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuPanel
import net.sitekings.hermeshq.ui.kit.HQSubmenu
import net.sitekings.hermeshq.ui.kit.HQType

/** Chat-specific plate; callers retain the action, eligibility and route state. */
@Composable
internal fun ChatOverflowMenu(
    expanded: Boolean, onOpen: () -> Unit, onDismiss: () -> Unit, pinned: Boolean, pinEnabled: Boolean,
    onFind: (() -> Unit)?, onTogglePin: (() -> Unit)?, onShare: (() -> Unit)?,
    rows: @Composable ColumnScope.() -> Unit, moreRows: @Composable ColumnScope.() -> Unit,
) {
    // HQSubmenu stores the content passed when it opens. The page must still react to link and chat changes.
    val currentMoreRows = rememberUpdatedState(moreRows)
    Box {
        ChatOverflowButton(onOpen)
        GlassMenu(expanded, onDismiss) {
            ChatQuickActions(pinned, pinEnabled, onFind, onTogglePin, onShare)
            rows()
            HQMenuDivider()
            // A separate page avoids leaving visually covered, focusable actions behind the submenu.
            HQSubmenu("More", Icons.Rounded.MoreHoriz, push = true) { currentMoreRows.value(this) }
        }
    }
}

@Composable
internal fun ChatOverflowButton(onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).chatChromePlate().clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Chat Actions" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.MoreHoriz, null, tint = HQColors.label, modifier = Modifier.size(23.dp))
    }
}

/** Use in the same Box as the anchor. Removing the popup also drops the HQKit submenu stack. */
@Composable
internal fun GlassMenu(
    expanded: Boolean, onDismiss: () -> Unit, centered: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    val edge = with(LocalDensity.current) { 8.dp.roundToPx() }
    val position = remember(edge, centered) { ChatMenuPosition(edge, centered) }
    val configuration = LocalConfiguration.current
    // Keep the HQKit scroller bounded in landscape / split screen. The popup window clips to the visible app window.
    val maxWidth = (configuration.screenWidthDp.dp - 16.dp).coerceAtLeast(0.dp)
    val maxHeight = (configuration.screenHeightDp.dp - 80.dp).coerceAtLeast(0.dp)
    Popup(position, onDismiss, PopupProperties(focusable = true)) {
        HQMenuPanel(
            modifier = Modifier.widthIn(max = maxWidth).heightIn(max = maxHeight)
                .semantics { paneTitle = if (centered) "Chat identity" else "Chat actions" },
            content = content,
        )
    }
}

private class ChatMenuPosition(private val edge: Int, private val centered: Boolean) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val w = popupContentSize.width
        val h = popupContentSize.height
        val rawX = when {
            centered -> anchorBounds.center.x - w / 2
            layoutDirection == LayoutDirection.Rtl -> anchorBounds.left
            else -> anchorBounds.right - w
        }
        val below = anchorBounds.bottom + edge
        val above = anchorBounds.top - h - edge
        val rawY = if (below + h <= windowSize.height - edge || above < edge && windowSize.height - anchorBounds.bottom >= anchorBounds.top) below else above
        return IntOffset(
            rawX.coerceIn(edge, (windowSize.width - w - edge).coerceAtLeast(edge)),
            rawY.coerceIn(edge, (windowSize.height - h - edge).coerceAtLeast(edge)),
        )
    }
}

/** Null callbacks mean the action isn't available, not an inert tile. Pin remains visible while offline. */
@Composable
internal fun ChatQuickActions(
    pinned: Boolean, pinEnabled: Boolean,
    onFind: (() -> Unit)?, onTogglePin: (() -> Unit)?, onShare: (() -> Unit)?,
) {
    if (onFind == null && onTogglePin == null && onShare == null) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (onFind != null) QuickTile("Find", Icons.Rounded.Search, Modifier.weight(1f), onClick = onFind)
        if (onTogglePin != null) QuickTile(
            if (pinned) "Unpin" else "Pin", if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
            Modifier.weight(1f), enabled = pinEnabled, pinned = pinned, onClick = onTogglePin,
        )
        if (onShare != null) QuickTile("Share", Icons.Rounded.Share, Modifier.weight(1f), onClick = onShare)
    }
    HQMenuDivider()
}

@Composable
private fun QuickTile(
    label: String, icon: ImageVector, modifier: Modifier, enabled: Boolean = true, pinned: Boolean? = null, onClick: () -> Unit,
) {
    val ink = when {
        !enabled -> HQColors.label2
        pinned == true -> HQColors.tintText
        else -> HQColors.label
    }
    Column(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { if (pinned == true) stateDescription = "Pinned" }
            .padding(vertical = 7.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        Icon(icon, null, tint = ink, modifier = Modifier.size(21.dp))
        Text(label, style = HQType.footnote, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
