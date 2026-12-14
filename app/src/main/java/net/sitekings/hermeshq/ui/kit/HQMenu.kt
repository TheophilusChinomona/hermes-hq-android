package net.sitekings.hermeshq.ui.kit

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import net.sitekings.hermeshq.ui.LocalHQDark
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * HQ's iOS 26 context menu, measured from the iOS app's screenshots (3x): a 250 pt plate with 26 pt corners, rows 42 pt
 * apart with a 17 pt title and a leading outline symbol in a 26 pt column (text starts 64 pt in), hairline separators
 * inset 20 pt with 10 pt above and below, tiles across the top, and submenus that open in place on a raised plate
 * ("More ⌄") or push the menu's page ("‹ Back"). It opens next to the element it is placed beside (put it in the same
 * `Box`, as with `DropdownMenu`), growing out of that element with a spring.
 */
object HQMenuMetrics {
    val width = 250.dp
    val radius = 26.dp
    val rowPadV = 10.dp
    val padH = 20.dp
    val iconColumn = 32.dp
    val iconGap = 12.dp
    val iconSize = 21.dp
    val edge = 8.dp
}

/** The plate: frosted grey over the page, as iOS draws a menu (opaque enough to read without a live blur). */
object HQMenuColors {
    val plate @Composable get() = if (LocalHQDark.current) Color(0xF5313134) else Color(0xF7F7F7F8)
    val raised @Composable get() = if (LocalHQDark.current) Color(0xFF45454A) else Color(0xFFFFFFFF)
    val separator @Composable get() = if (LocalHQDark.current) Color(0x33FFFFFF) else Color(0x26000000)
    val pressed @Composable get() = if (LocalHQDark.current) Color(0x1FFFFFFF) else Color(0x14000000)
}

internal class SubEntry(val title: String, val icon: ImageVector?, val push: Boolean, val y: Float, val content: @Composable ColumnScope.() -> Unit)

/** What rows inside an open menu share: its submenu stack and where the panel sits (for in-place submenus). */
@Immutable
class HQMenuHost internal constructor() {
    internal val stack = mutableStateListOf<SubEntry>()
    internal var panel: LayoutCoordinates? = null
    internal fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) }
}

private val LocalMenuHost = staticCompositionLocalOf<HQMenuHost?> { null }

/**
 * The menu. `expanded` shows it beside its anchor (the composable it shares a `Box` with); `onDismissRequest` runs on
 * a tap outside or Back. Rows don't close it themselves: their `onClick` does, as with Material's menus.
 */
@Composable
fun HQMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 6.dp),
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = expanded
    if (!visible.currentState && !visible.targetState) return
    val density = LocalDensity.current
    var origin by remember { mutableStateOf(TransformOrigin(0.5f, 0f)) }
    val host = remember { HQMenuHost() }
    if (!expanded && visible.isIdle) host.stack.clear()
    val provider = remember(offset, density) {
        HQMenuPosition(
            with(density) { IntOffset(offset.x.roundToPx(), offset.y.roundToPx()) },
            with(density) { HQMenuMetrics.edge.roundToPx() },
        ) { origin = it }
    }
    Popup(
        popupPositionProvider = provider,
        onDismissRequest = { host.stack.clear(); onDismissRequest() },
        properties = PopupProperties(focusable = true),
    ) {
        val t = rememberTransition(visible, "HQMenu")
        val scale by t.animateFloat({ if (targetState) spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow) else tween(140) }, "scale") { if (it) 1f else 0.6f }
        val alpha by t.animateFloat({ tween(if (targetState) 160 else 120) }, "alpha") { if (it) 1f else 0f }
        Box(Modifier.graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha; transformOrigin = origin }) {
            HQMenuPanel(host, title, modifier, content = content)
        }
    }
}

/**
 * The plate itself, without the popup: a menu drawn in place (the shot tests draw it this way too). The menu's page
 * (or a pushed submenu's), and an in-place submenu raised over it.
 */
@Composable
fun HQMenuPanel(
    host: HQMenuHost = remember { HQMenuHost() }, title: String? = null, modifier: Modifier = Modifier,
    radius: Dp = HQMenuMetrics.radius, content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    val maxH = (LocalConfiguration.current.screenHeightDp.dp - 96.dp).coerceAtLeast(240.dp)
    val pushAt = host.stack.indexOfLast { it.push }
    val page = host.stack.getOrNull(pushAt)
    val overlay = host.stack.drop(pushAt + 1).lastOrNull()
    val rootScroll = rememberScrollState()
    // A pushed page starts at its Back row; returning to the root keeps its previous scroll position.
    val pageScroll = remember(page) { ScrollState(0) }
    CompositionLocalProvider(LocalMenuHost provides host) {
        Box(
            modifier.width(HQMenuMetrics.width)
                .shadow(28.dp, shape, ambientColor = Color(0x40000000), spotColor = Color(0x40000000))
                .clip(shape).background(HQMenuColors.plate).border(0.5.dp, HQColors.glassEdge, shape),
        ) {
            Layout(content = {
                Box(Modifier.onGloballyPositioned { host.panel = it }) {
                    Column(Modifier.heightIn(max = maxH).verticalScroll(if (page == null) rootScroll else pageScroll).padding(vertical = 8.dp).alpha(if (overlay != null) 0.4f else 1f)) {
                        if (page != null) {
                            PushHeader(page.title) { host.pop() }
                            HQMenuDivider()
                            page.content(this)
                        } else {
                            if (title != null) HQMenuHeader(title)
                            content()
                        }
                    }
                    if (overlay != null) Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null) { host.pop() })
                }
                if (overlay != null) InlinePlate(overlay, maxH, radius) { host.pop() }
            }) { measurables, c ->
                val base = measurables[0].measure(c)
                val sub = measurables.getOrNull(1)?.measure(c.copy(minHeight = 0))
                val subH = sub?.height ?: 0
                val y = (overlay?.y ?: 0f).roundToInt().coerceAtMost(base.height - subH).coerceAtLeast(0)
                layout(base.width, max(base.height, y + subH)) {
                    base.place(0, 0)
                    sub?.place(0, y)
                }
            }
        }
    }
}

@Composable
private fun InlinePlate(entry: SubEntry, maxH: Dp, radius: Dp, onCollapse: () -> Unit) {
    val shape = RoundedCornerShape(radius)
    Column(
        Modifier.fillMaxWidth().shadow(18.dp, shape, ambientColor = Color(0x33000000), spotColor = Color(0x33000000))
            .clip(shape).background(HQMenuColors.raised).heightIn(max = maxH).verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
    ) {
        MenuRowLayout(
            onClick = onCollapse, enabled = true,
            leading = { entry.icon?.let { Icon(it, null, tint = HQColors.label, modifier = Modifier.size(HQMenuMetrics.iconSize)) } },
            trailing = { Icon(Icons.Rounded.ExpandMore, null, tint = HQColors.label, modifier = Modifier.size(20.dp)) },
        ) { Text(entry.title, style = HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        HQMenuDivider()
        entry.content(this)
    }
}

@Composable
private fun PushHeader(title: String, onBack: () -> Unit) {
    MenuRowLayout(
        onClick = onBack, enabled = true,
        leading = { Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", tint = HQColors.label, modifier = Modifier.size(17.dp)) },
    ) { Text(title, style = HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** The row's frame: the symbol column, the title, a trailing symbol or value. */
@Composable
private fun MenuRowLayout(
    onClick: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    leading: @Composable () -> Unit,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    title: @Composable () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 42.dp)
            .clickable(enabled = enabled, interactionSource = remember { MutableInteractionSource() }, indication = net.sitekings.hermeshq.ui.kit.IosPress(net.sitekings.hermeshq.ui.kit.HQPressColor), onClick = onClick)
            .semantics { role = Role.Button }
            .alpha(if (enabled) 1f else 0.35f)
            .padding(horizontal = HQMenuMetrics.padH, vertical = HQMenuMetrics.rowPadV),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(HQMenuMetrics.iconColumn), Alignment.CenterStart) { leading() }
        Box(Modifier.weight(1f)) { title() }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
    }
}

/**
 * One row: a leading outline symbol (or a picture: a bot's head), the title, and on the right a value, a symbol or the
 * check that marks the current choice. A destructive row is red.
 */
@Composable
fun HQMenuItem(
    title: String,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    checked: Boolean = false,
    value: String? = null,
    subtitle: String? = null,
    trailingIcon: ImageVector? = null,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val ink = if (destructive) HQColors.red else HQColors.label
    MenuRowLayout(
        onClick = onClick, enabled = enabled, modifier = modifier,
        leading = {
            when {
                leading != null -> leading()
                checked && icon == null -> Icon(Icons.Rounded.Check, null, tint = ink, modifier = Modifier.size(19.dp))
                icon != null -> Icon(icon, null, tint = ink, modifier = Modifier.size(HQMenuMetrics.iconSize))
            }
        },
        trailing = when {
            checked && (icon != null || leading != null) -> ({ Icon(Icons.Rounded.Check, "Selected", tint = ink, modifier = Modifier.size(19.dp)) })
            value != null -> ({ Text(value, style = HQType.subheadline, color = HQColors.label2, maxLines = 1) })
            trailingIcon != null -> ({ Icon(trailingIcon, null, tint = HQColors.label2, modifier = Modifier.size(19.dp)) })
            else -> null
        },
    ) {
        Column {
            Text(title, style = HQType.body, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) Text(subtitle, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * A submenu row ("More ›", "Move to Section ›"). In place (the iOS default) it raises its rows on a plate over the menu,
 * headed by its own title with ⌄, the rest dimmed behind; `push` swaps the menu's page for it, with ‹ to come back.
 */
@Composable
fun HQSubmenu(
    title: String,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    value: String? = null,
    subtitle: String? = null,
    push: Boolean = false,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val host = LocalMenuHost.current
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    MenuRowLayout(
        onClick = {
            val y = runCatching { host?.panel?.let { p -> coords?.let { p.localPositionOf(it, Offset.Zero).y } } }.getOrNull() ?: 0f
            host?.stack?.add(SubEntry(title, icon, push, y, content))
        },
        enabled = enabled && host != null,
        modifier = modifier.onGloballyPositioned { coords = it },
        leading = { icon?.let { Icon(it, null, tint = HQColors.label, modifier = Modifier.size(HQMenuMetrics.iconSize)) } },
        trailing = { Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label2, modifier = Modifier.size(20.dp)) },
    ) {
        // iOS shows a submenu's current choice as a grey line under its title, so long titles keep their words.
        Column {
            Text(title, style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val second = subtitle?.takeIf { it.isNotEmpty() } ?: value
            if (!second.isNullOrEmpty()) Text(second, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Closes the open in-place or pushed submenu (a choice inside one that should leave the menu open on its page). */
@Composable
fun rememberHQMenuBack(): () -> Unit {
    val host = LocalMenuHost.current
    return { host?.pop() }
}

/** The hairline between a menu's groups, inset as iOS draws it. */
@Composable
fun HQMenuDivider() = Box(
    Modifier.fillMaxWidth().padding(horizontal = HQMenuMetrics.padH, vertical = 7.dp).height(0.5.dp).background(HQMenuColors.separator),
)

/** A menu's or group's small grey heading ("New Chat With", "Otto · 9:14 AM"). */
@Composable
fun HQMenuHeader(text: String) = Text(
    text, style = HQType.footnote, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis,
    modifier = Modifier.fillMaxWidth().padding(start = HQMenuMetrics.padH, end = HQMenuMetrics.padH, top = 4.dp, bottom = 6.dp),
)

data class HQMenuTile(val title: String, val icon: ImageVector, val disabled: Boolean = false, val onClick: () -> Unit)

/** Up to three tiles across the top (Find · Pin · Share), symbols over small labels, then a separator. */
@Composable
fun HQMenuTiles(tiles: List<HQMenuTile>) {
    if (tiles.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        tiles.forEach { t ->
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                    .clickable(enabled = !t.disabled, interactionSource = remember { MutableInteractionSource() }, indication = net.sitekings.hermeshq.ui.kit.IosPress(net.sitekings.hermeshq.ui.kit.HQPressColor), onClick = t.onClick)
                    .alpha(if (t.disabled) 0.35f else 1f).padding(vertical = 8.dp)
                    .semantics { role = Role.Button },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(t.icon, t.title, tint = HQColors.label, modifier = Modifier.size(22.dp))
                Spacer(Modifier.height(6.dp))
                Text(t.title, style = HQType.footnote.copy(fontWeight = FontWeight.Medium), color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    HQMenuDivider()
}

/** Opens above or below its anchor, whichever fits; leading-aligned under a wide row, trailing-aligned under a button on the right. */
private class HQMenuPosition(val offset: IntOffset, val margin: Int, val onOrigin: (TransformOrigin) -> Unit) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val w = popupContentSize.width
        val h = popupContentSize.height
        val wide = anchorBounds.width > windowSize.width / 2
        val rawX = when {
            wide -> anchorBounds.left + margin * 2
            anchorBounds.center.x > windowSize.width / 2 -> anchorBounds.right - w
            else -> anchorBounds.left
        } + offset.x
        val x = rawX.coerceIn(margin, (windowSize.width - w - margin).coerceAtLeast(margin))
        val below = anchorBounds.bottom + offset.y
        val above = anchorBounds.top - offset.y - h
        val down = below + h <= windowSize.height - margin || above < margin && windowSize.height - anchorBounds.bottom >= anchorBounds.top
        val y = (if (down) below else above).coerceIn(margin, (windowSize.height - h - margin).coerceAtLeast(margin))
        val px = if (w > 0) ((anchorBounds.center.x - x).toFloat() / w).coerceIn(0f, 1f) else 0.5f
        onOrigin(TransformOrigin(px, if (down) 0f else 1f))
        return IntOffset(x, y)
    }
}

// ---- Context menus (a long-pressed row) ---------------------------------------------------------------------

/**
 * A long press's menu, as iOS draws it over a list: the page dims behind, the pressed row stays sharp on a rounded card
 * where it was, and the menu (34 pt corners, the row's name as its grey heading) opens under it, or over it when there
 * is no room below. `row` draws the row (here, and again lifted); it gets the call that opens the menu.
 */
@Composable
fun HQContextMenuBox(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    title: String? = null,
    modifier: Modifier = Modifier,
    row: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier) {
        row()
        HQContextMenuLayer(expanded, onDismissRequest, title, row, content)
    }
}

@Composable
private fun HQContextMenuLayer(
    expanded: Boolean, onDismissRequest: () -> Unit, title: String?, preview: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    val visible = remember { MutableTransitionState(false) }
    visible.targetState = expanded
    if (!visible.currentState && !visible.targetState) return
    val host = remember { HQMenuHost() }
    if (!expanded && visible.isIdle) host.stack.clear()
    var anchor by remember { mutableStateOf(IntRect.Zero) }
    val provider = remember {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                anchor = anchorBounds
                return IntOffset.Zero
            }
        }
    }
    val dark = LocalHQDark.current
    Popup(popupPositionProvider = provider, onDismissRequest = { host.stack.clear(); onDismissRequest() }, properties = PopupProperties(focusable = true, clippingEnabled = false)) {
        val t = rememberTransition(visible, "HQContextMenu")
        val scale by t.animateFloat({ if (targetState) spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow) else tween(140) }, "scale") { if (it) 1f else 0.5f }
        val alpha by t.animateFloat({ tween(if (targetState) 180 else 140) }, "alpha") { if (it) 1f else 0f }
        val lift by t.animateFloat({ tween(200) }, "lift") { if (it) 1f else 0f }
        val density = LocalDensity.current
        val gap = with(density) { 8.dp.roundToPx() }
        val edge = with(density) { 12.dp.roundToPx() }
        var origin by remember { mutableStateOf(TransformOrigin(0.15f, 0f)) }
        Layout(
            content = {
                Box(
                    Modifier.graphicsLayer { this.alpha = alpha }.background(if (dark) Color(0x8C000000) else Color(0x4D000000))
                        .clickable(remember { MutableInteractionSource() }, null) { host.stack.clear(); onDismissRequest() },
                )
                Box(
                    Modifier.graphicsLayer { scaleX = 1f + 0.015f * lift; scaleY = 1f + 0.015f * lift }
                        .shadow((12 * lift).dp, RoundedCornerShape(22.dp))
                        .clip(RoundedCornerShape(22.dp)).background(if (dark) Color(0xFF1C1C1E) else Color.White),
                ) {
                    preview()
                    Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null) { host.stack.clear(); onDismissRequest() })
                }
                Box(Modifier.graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha; transformOrigin = origin }) {
                    HQMenuPanel(host, title, radius = 34.dp, content = content)
                }
            },
        ) { m, c ->
            val w = c.maxWidth
            val h = c.maxHeight
            val scrim = m[0].measure(androidx.compose.ui.unit.Constraints.fixed(w, h))
            val a = anchor
            val row = m[1].measure(androidx.compose.ui.unit.Constraints.fixed(a.width.coerceAtLeast(0), a.height.coerceAtLeast(0)))
            val menu = m[2].measure(c.copy(minWidth = 0, minHeight = 0))
            val below = a.bottom + gap
            val above = a.top - gap - menu.height
            val down = below + menu.height <= h - edge || above < edge && h - a.bottom >= a.top
            val y = (if (down) below else above).coerceIn(edge, (h - menu.height - edge).coerceAtLeast(edge))
            val x = (a.left + edge / 2).coerceIn(edge, (w - menu.width - edge).coerceAtLeast(edge))
            origin = TransformOrigin(((a.left + edge - x).toFloat() / menu.width.coerceAtLeast(1)).coerceIn(0f, 1f), if (down) 0f else 1f)
            layout(w, h) {
                scrim.place(0, 0)
                row.place(a.left, a.top)
                menu.place(x, y)
            }
        }
    }
}

// ---- Alerts ----------------------------------------------------------------------------------------------------

/**
 * The iOS 26 alert: a rounded plate (32 pt corners) with a bold title, the message and its buttons as capsules side by
 * side. Takes `AlertDialog`'s slots; buttons are [HQAlertButton]s (the confirming one tinted, Cancel plain).
 */
@Composable
fun HQAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    Dialog(onDismissRequest, DialogProperties(dismissOnBackPress = properties.dismissOnBackPress, dismissOnClickOutside = properties.dismissOnClickOutside, usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(32.dp)
        Column(
            modifier.padding(horizontal = 36.dp).width(300.dp).shadow(24.dp, shape).clip(shape).background(HQMenuColors.plate)
                .padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (title != null) CompositionLocalProvider(LocalTextStyle provides HQType.headline.copy(textAlign = TextAlign.Center), LocalContentColor provides HQColors.label) {
                Box(Modifier.fillMaxWidth(), Alignment.Center) { title() }
            }
            if (text != null) {
                if (title != null) Spacer(Modifier.height(6.dp))
                CompositionLocalProvider(LocalTextStyle provides HQType.subheadline.copy(textAlign = TextAlign.Center), LocalContentColor provides HQColors.label) {
                    Box(Modifier.fillMaxWidth(), Alignment.Center) { text() }
                }
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (dismissButton != null) Box(Modifier.weight(1f)) {
                    CompositionLocalProvider(LocalAlertRole provides false) { dismissButton() }
                }
                Box(Modifier.weight(1f)) { CompositionLocalProvider(LocalAlertRole provides true) { confirmButton() } }
            }
        }
    }
}

/** True inside the alert's confirming slot: its button reads bold and tinted. */
private val LocalAlertRole = staticCompositionLocalOf { true }

/** An alert's button: a grey capsule the width of its slot, 17 pt. Same parameters as `TextButton`. */
@Composable
fun HQAlertButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) {
    val confirm = LocalAlertRole.current
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(50)).background(HQColors.fill3)
            .clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.4f).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(
            LocalTextStyle provides (if (confirm) HQType.headline else HQType.body).copy(textAlign = TextAlign.Center),
            LocalContentColor provides if (confirm) HQColors.tintText else HQColors.label,
        ) { content() }
    }
}

// ---- Sheets ----------------------------------------------------------------------------------------------------

/** The iOS sheet's grabber: 36 × 5 pt, grey, 5 pt from the top. */
@Composable
fun HQGrabber() = Box(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp), Alignment.Center) {
    Box(Modifier.size(36.dp, 5.dp).clip(RoundedCornerShape(50)).background(HQColors.label3))
}

/**
 * The iOS sheet: 38 pt top corners, the grabber, the grouped page colour. `ModalBottomSheet`'s parameters, opening at
 * full height unless a state says otherwise.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HQSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: androidx.compose.material3.SheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor: Color = HQSheetColors.page,
    grabber: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismissRequest, modifier = modifier, sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp), containerColor = containerColor, tonalElevation = 0.dp,
        dragHandle = if (grabber) ({ HQGrabber() }) else null, content = content,
    )
}

object HQSheetColors {
    val page @Composable get() = if (LocalHQDark.current) Color(0xFF1C1C1E) else Color(0xFFF2F2F7)
    val card @Composable get() = if (LocalHQDark.current) Color(0xFF2C2C2E) else Color.White
}
