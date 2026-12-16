package net.sitekings.hermeshq.ui.kit

import net.sitekings.hermeshq.settings.WallpaperCards
import androidx.compose.runtime.collectAsState

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * HQ's iOS look on Android (upstream spec 06 and the README screenshots): iOS type sizes, glass capsules and
 * circles, large titles with an action capsule, the floating tab bar and iMessage-style bubbles.
 */
object HQType {
    val largeTitle get() = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFace.current, fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
    val title2 get() = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFace.current, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)
    val title3 get() = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFace.current, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp)
    val headline get() = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFace.current, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp)
    val body get() = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFace.current, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.2).sp)
    val callout get() = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFace.current, fontSize = 16.sp, lineHeight = 21.sp, letterSpacing = (-0.15).sp)
    val subheadline get() = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFace.current, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.1).sp)
    val footnote get() = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFace.current, fontSize = 13.sp, lineHeight = 18.sp)
    val caption1 get() = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFace.current, fontSize = 12.sp, lineHeight = 16.sp)
    val caption2 get() = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFace.current, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium)
}

/** Tokens from spec 06 §2 that Material has no slot for: iOS's system colours (label, fill, separator, glass). */
object HQColors {
    private val dark @Composable get() = net.sitekings.hermeshq.ui.LocalHQDark.current
    private val skinned @Composable get() = net.sitekings.hermeshq.ui.LocalHQSkinned.current
    val tint @Composable get() = MaterialTheme.colorScheme.primary
    val tintText @Composable get() = MaterialTheme.colorScheme.primary
    val label @Composable get() = MaterialTheme.colorScheme.onSurface
    val label2 @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    /** iOS tertiaryLabel (placeholders, disabled words, chevrons); a skin's ink at the same share. */
    val label3 @Composable get() = if (skinned) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
        else if (dark) Color(0x4DEBEBF5) else Color(0x4D3C3C43)
    val fill @Composable get() = if (dark) Color(0x5C787880) else Color(0x33787880)
    val fill3 @Composable get() = if (dark) Color(0x3D767680) else Color(0x1F767680)
    val separator @Composable get() = if (dark) Color(0x99545458) else Color(0x4A3C3C43)
    val red @Composable get() = if (dark) Color(0xFFFF453A) else Color(0xFFFF3B30)
    val orange @Composable get() = if (dark) Color(0xFFFF9F0A) else Color(0xFFC93400)
    val badge = Color(0xFFFF3B30)
    /** iOS 26 Liquid Glass without a live backdrop blur: a translucent plate over the page. */
    val glass @Composable get() = if (dark) Color(0xE0262628) else Color(0xE6FFFFFF)
    val glassEdge @Composable get() = if (dark) Color(0x24FFFFFF) else Color(0x14000000)
    /** The chosen segment's or tab's soft pill inside a glass capsule. */
    val glassSelected @Composable get() = if (dark) Color(0xB300020B) else Color(0x14000000)
}

/** A frosted surface: translucent fill, hairline edge and a soft shadow, like iOS 26's glass controls. */
@Composable
fun Modifier.glass(shape: Shape, elevation: Dp = 6.dp): Modifier = this
    .shadow(elevation, shape, ambientColor = Color(0x22000000), spotColor = Color(0x22000000))
    .clip(shape)
    .background(HQColors.glass)
    .border(0.5.dp, HQColors.glassEdge, shape)

/** A brighter lip at the top and a reflected lower edge, without a live blur over scrolling rows. */
@Composable
internal fun Modifier.listSurface(shape: Shape, fill: Color, elevation: Dp, panel: Boolean): Modifier {
    val dark = net.sitekings.hermeshq.ui.LocalHQDark.current
    val edge = if (dark) Color.White else Color.Black
    val strength = if (panel) 0.6f else 1f
    val rim = remember(dark, panel) {
        Brush.verticalGradient(
            0f to edge.copy(alpha = (if (dark) 0.33f else 0.08f) * strength),
            0.22f to edge.copy(alpha = 0.08f * strength),
            0.78f to edge.copy(alpha = 0.06f * strength),
            1f to edge.copy(alpha = (if (dark) 0.26f else 0.16f) * strength),
        )
    }
    val sheen = remember(panel) {
        val lip = if (panel) 0.025f else 0.12f
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.08f * strength), lip to Color.Transparent,
            1f - lip to Color.Transparent, 1f to Color.White.copy(alpha = 0.06f * strength),
        )
    }
    return shadow(elevation, shape, clip = false, ambientColor = Color(0x33000000), spotColor = Color(0x44000000))
        .clip(shape).background(fill).background(sheen).border(0.7.dp, rim, shape)
}

@Composable
internal fun Modifier.listCapsule(elevation: Dp = 6.dp): Modifier {
    val plate = when {
        net.sitekings.hermeshq.ui.LocalHQSkinned.current -> MaterialTheme.colorScheme.surfaceContainerHigh
        net.sitekings.hermeshq.ui.LocalHQDark.current -> Color(0xEB24252C)
        else -> HQColors.glass
    }
    return listSurface(CircleShape, plate.copy(alpha = minOf(plate.alpha, 0.9f)), elevation, panel = false)
}

/** A content-sized group. The scrolling container owns horizontal and system insets. */
@Composable
internal fun Modifier.workspaceCard(): Modifier {
    val base = listPanelColor()
    val fill = if (net.sitekings.hermeshq.ui.LocalPageBackdrop.current) base.copy(alpha = 0.84f) else base
    return listSurface(RoundedCornerShape(26.dp), fill, 4.dp, panel = true)
}

@Composable
internal fun ListActions(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.height(44.dp).listCapsule().padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        content = content)
}

@Composable
internal fun listPanelColor(): Color {
    val colors = MaterialTheme.colorScheme
    return when {
        net.sitekings.hermeshq.ui.LocalHQSkinned.current -> colors.surfaceContainer
        net.sitekings.hermeshq.ui.LocalHQDark.current -> Color(0xFF111218)
        else -> colors.surfaceContainerLow
    }
}

private val TabHeight = 64.dp
private val TabMargin = 8.dp
internal val LocalAwayPillHeight = androidx.compose.runtime.compositionLocalOf { 0.dp }

@Composable
internal fun Modifier.wallpaperPanel(mode: WallpaperCards): Modifier {
    val shape = RoundedCornerShape(26.dp)
    val base = listPanelColor()
    return when (mode) {
        WallpaperCards.OFF -> this
        WallpaperCards.TINTED -> clip(shape).background(base.copy(alpha = 0.78f))
        WallpaperCards.GLASS -> listSurface(shape, base.copy(alpha = 0.68f), 4.dp, panel = true)
        WallpaperCards.SOLID -> listSurface(shape, base, 4.dp, panel = true)
    }
}

/** Both the bar and panel consume system navigation insets; reserve only the app controls here. */
@Composable
internal fun Modifier.listPanel(): Modifier {
    val clearance = TabHeight + TabMargin + LocalAwayPillHeight.current + 10.dp
    val cards = if (net.sitekings.hermeshq.ui.LocalPageBackdrop.current) {
        net.sitekings.hermeshq.settings.ChatLookPrefs.get(androidx.compose.ui.platform.LocalContext.current).cards.collectAsState().value
    } else WallpaperCards.SOLID
    return fillMaxWidth().navigationBarsPadding().padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = clearance)
        .wallpaperPanel(cards)
}

/** The grey a pressed row or button takes on iOS (a cell's highlight), over whatever it is drawn on. */
val HQPressColor @Composable get() = if (net.sitekings.hermeshq.ui.LocalHQDark.current) Color(0x2BFFFFFF) else Color(0x1F000000)

/**
 * iOS's press feedback in place of Material's ripple: the pressed element greys at once and fades back on release,
 * clipped to whatever shape the element is clipped to. HermesTheme makes it the app's default indication.
 */
data class IosPress(val color: Color) : androidx.compose.foundation.IndicationNodeFactory {
    override fun create(interactionSource: androidx.compose.foundation.interaction.InteractionSource): androidx.compose.ui.node.DelegatableNode =
        PressDimNode(interactionSource, color)
}

private class PressDimNode(
    private val interactions: androidx.compose.foundation.interaction.InteractionSource,
    private val color: Color,
) : Modifier.Node(), androidx.compose.ui.node.DrawModifierNode {
    private val shade = androidx.compose.animation.core.Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            var held = 0
            interactions.interactions.collect { i ->
                when (i) {
                    is androidx.compose.foundation.interaction.PressInteraction.Press -> held++
                    is androidx.compose.foundation.interaction.PressInteraction.Release,
                    is androidx.compose.foundation.interaction.PressInteraction.Cancel -> held = (held - 1).coerceAtLeast(0)
                    else -> return@collect
                }
                val on = held > 0
                launch { shade.animateTo(if (on) 1f else 0f, androidx.compose.animation.core.tween(if (on) 40 else 260)) }
            }
        }
    }

    override fun androidx.compose.ui.graphics.drawscope.ContentDrawScope.draw() {
        drawContent()
        val a = shade.value
        if (a > 0f) drawRect(color.copy(alpha = color.alpha * a))
    }
}

/** A press without Material's ripple: the iOS-style dim. */
@Composable
fun Modifier.tap(enabled: Boolean = true, onClick: () -> Unit): Modifier = this.clickable(
    interactionSource = remember { MutableInteractionSource() },
    indication = IosPress(HQPressColor),
    enabled = enabled, onClick = onClick,
)

/** A 44 pt round glass button (back, ⋯). */
@Composable
fun GlassCircleButton(icon: ImageVector, description: String, size: Dp = 44.dp, tint: Color = HQColors.label, onClick: () -> Unit) {
    Box(Modifier.size(size).glass(CircleShape).tap(onClick = onClick), Alignment.Center) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(size * 0.5f))
    }
}

/** A capsule of icon buttons (the list pages' filter / search / compose cluster). */
@Composable
fun GlassActions(vararg actions: Pair<ImageVector, Pair<String, () -> Unit>>) {
    Row(Modifier.height(44.dp).glass(CircleShape).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        actions.forEach { (icon, a) ->
            Box(Modifier.size(44.dp).clip(CircleShape).tap(onClick = a.second), Alignment.Center) {
                Icon(icon, a.first, tint = HQColors.label, modifier = Modifier.size(23.dp))
            }
        }
    }
}

/**
 * Paints [content] as an iOS grouped page: `background` becomes the grouped page and `surfaceContainer` the card on
 * it (white cards on #F2F2F7 in light, #1C1C1E on black in dark; a skin keeps its own pair), so pages built on the
 * scheme's colours read like the iPhone's Settings.
 */
@Composable
fun GroupedColors(content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val indication = androidx.compose.foundation.LocalIndication.current
    val page = net.sitekings.hermeshq.settings.SettingsColors.page
    val card = net.sitekings.hermeshq.settings.SettingsColors.card
    MaterialTheme(colorScheme = scheme.copy(background = page, surfaceContainer = card), typography = MaterialTheme.typography, shapes = MaterialTheme.shapes) {
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.foundation.LocalIndication provides indication, content = content)
    }
}

/**
 * A list page's header: the large title, with its action capsule on the right. It stays large while the list
 * scrolls, as on the owner's iPhone (folding it to an inline title looked out of place next to the capsule).
 * [collapsed] is kept for callers and no longer changes the header.
 */
@Composable
fun LargeTitleHeader(
    title: String,
    collapsed: Boolean = false,
    subtitle: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val backdrop = if (collapsed) MaterialTheme.colorScheme.background.copy(alpha = 0.78f) else Color.Transparent
    Row(Modifier.fillMaxWidth().background(backdrop).statusBarsPadding().padding(horizontal = 16.dp, vertical = 6.dp)
        .heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 6.dp)) {
            Text(
                title, style = if (subtitle != null) HQType.title2 else HQType.largeTitle,
                color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            subtitle?.invoke()
        }
        actions()
    }
}

/** Whether a list has scrolled its first rows away: a [LargeTitleHeader]'s cue to fold to the inline title. */
@Composable
fun rememberTitleCollapsed(state: androidx.compose.foundation.lazy.LazyListState): Boolean {
    val collapsed by remember(state) {
        androidx.compose.runtime.derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 24 }
    }
    return collapsed
}

/** [rememberTitleCollapsed] for a plain scrolling column. */
@Composable
fun rememberTitleCollapsed(state: androidx.compose.foundation.ScrollState): Boolean {
    val collapsed by remember(state) { androidx.compose.runtime.derivedStateOf { state.value > 24 } }
    return collapsed
}

/**
 * iOS 26's back button: a round glass button with the chevron, or a glass capsule "‹ Projects" when [label] names the
 * page it returns to.
 */
@Composable
fun GlassBackButton(label: String? = null, onClick: () -> Unit) {
    if (label.isNullOrBlank()) {
        GlassCircleButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", onClick = onClick)
        return
    }
    Row(
        Modifier.height(44.dp).widthIn(max = 180.dp).glass(CircleShape).tap(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "Back to $label"; role = androidx.compose.ui.semantics.Role.Button }
            .padding(start = 12.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Rounded.ArrowBackIos, null, tint = HQColors.label, modifier = Modifier.size(20.dp).offset(x = 3.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The bar of a pushed page: the back button on the left, the inline title centred, an optional glass action on the
 * right. Matches the iPhone's navigation bar in iOS 26.
 */
@Composable
fun GlassNavBar(title: String?, onBack: () -> Unit, backLabel: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    // Centred on the screen like iOS, but never under the buttons: the title gets the room between the wider side.
    androidx.compose.ui.layout.Layout(
        content = {
            Box { GlassBackButton(backLabel, onBack) }
            Row(verticalAlignment = Alignment.CenterVertically) { actions() }
            if (title != null) Text(
                title, style = HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            ) else Box(Modifier)
        },
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 4.dp).heightIn(min = 48.dp),
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val back = measurables[0].measure(loose)
        val acts = measurables[1].measure(loose.copy(maxWidth = (constraints.maxWidth - back.width).coerceAtLeast(0)))
        val gap = 8.dp.roundToPx()
        val side = maxOf(back.width, acts.width) + gap
        val titleP = measurables[2].measure(loose.copy(maxWidth = (constraints.maxWidth - 2 * side).coerceAtLeast(0)))
        val h = maxOf(constraints.minHeight, back.height, acts.height, titleP.height)
        layout(constraints.maxWidth, h) {
            back.placeRelative(0, (h - back.height) / 2)
            acts.placeRelative(constraints.maxWidth - acts.width, (h - acts.height) / 2)
            titleP.placeRelative((constraints.maxWidth - titleP.width) / 2, (h - titleP.height) / 2)
        }
    }
}

/** A grouped list's section header: "Today ⌄", grey semibold, tappable to fold. */
@Composable
fun SectionHeader(text: String, folded: Boolean? = null, trailing: String? = null, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().let { if (onClick != null) it.tap(onClick = onClick) else it }
            .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2)
        if (folded != null) {
            Spacer(Modifier.width(6.dp))
            Icon(
                if (folded) Icons.Rounded.ChevronRight else Icons.Rounded.ExpandMore,
                null, tint = HQColors.label3, modifier = Modifier.size(18.dp),
            )
        }
        if (trailing != null) { Spacer(Modifier.width(6.dp)); Text(trailing, style = HQType.subheadline, color = HQColors.label3) }
    }
}

/** A filter chip: All (selected = tint fill) or a bot (head + name). */
@Composable
fun HQChip(label: String, selected: Boolean, leading: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val bg = if (selected) HQColors.tint else HQColors.glass
    Row(
        Modifier.height(38.dp).let { if (selected) it.clip(CircleShape).background(bg) else it.glass(CircleShape, 2.dp) }
            .tap(onClick = onClick).padding(start = if (leading != null) 6.dp else 16.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) { leading(); Spacer(Modifier.width(7.dp)) }
        Text(label, style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = if (selected) Color.White else HQColors.label, maxLines = 1)
    }
}

/**
 * iOS's segmented control as a capsule. [prominent] (a page's own switch: Artifacts' All · Images · Files) sits on a
 * glass capsule with the chosen segment filled in the tint; otherwise (inside a form) a grey track with the chosen
 * segment raised, as UISegmentedControl draws it.
 */
@Composable
fun HQSegments(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, prominent: Boolean = false) {
    val dark = net.sitekings.hermeshq.ui.LocalHQDark.current
    val track = if (prominent) modifier.heightIn(min = 40.dp).glass(CircleShape, 2.dp).padding(3.dp)
        else modifier.heightIn(min = 36.dp).clip(CircleShape).background(HQColors.fill3).padding(2.dp)
    Row(track.selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            val fill = when {
                !on -> Color.Transparent
                prominent -> HQColors.tint
                dark -> Color(0xFF636366)
                else -> Color.White
            }
            Box(
                Modifier.weight(1f).heightIn(min = if (prominent) 34.dp else 32.dp).clip(CircleShape)
                    .let { if (on && !prominent && !dark) it.shadow(1.dp, CircleShape) else it }
                    .background(fill)
                    .selectable(selected = on, role = androidx.compose.ui.semantics.Role.Tab, interactionSource = remember { MutableInteractionSource() },
                        indication = IosPress(HQPressColor)) { onSelect(i) }
                    .padding(horizontal = 8.dp),
                Alignment.Center,
            ) {
                Text(
                    label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = HQType.subheadline.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium),
                    color = if (on && prominent) Color.White else HQColors.label,
                )
            }
        }
    }
}

/** A red count badge. */
@Composable
fun Badge(count: Int, modifier: Modifier = Modifier) {
    if (count <= 0) return
    Box(modifier.heightIn(min = 18.dp).widthIn(min = 18.dp).clip(CircleShape).background(HQColors.badge).padding(horizontal = 5.dp), Alignment.Center) {
        Text(if (count > 99) "99+" else "$count", color = Color.White, style = HQType.caption2.copy(fontWeight = FontWeight.Bold))
    }
}

data class TabItem(val title: String, val icon: ImageVector, val badge: Int = 0)

/** The floating capsule tab bar: icons over small labels; the chosen tab sits in a soft pill, tinted. */
@Composable
fun FloatingTabBar(items: List<TabItem>, selected: Int, onSelect: (Int) -> Unit) {
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = TabMargin)) {
        Row(Modifier.fillMaxWidth().height(TabHeight).listCapsule(10.dp).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, item ->
                val on = i == selected
                val color = if (on) HQColors.tint else HQColors.label
                Box(
                    Modifier.weight(1f).fillMaxWidth().height(56.dp).clip(CircleShape)
                        .background(if (on) HQColors.glassSelected else Color.Transparent)
                        .then(if (on) Modifier.border(0.7.dp, HQColors.separator, CircleShape) else Modifier)
                        .tap { onSelect(i) }
                        .semantics { this.selected = on; role = androidx.compose.ui.semantics.Role.Tab },
                    Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Box {
                            Icon(item.icon, null, tint = color, modifier = Modifier.size(28.dp))
                            if (item.badge > 0) Badge(item.badge, Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-4).dp))
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(item.title, style = HQType.caption2.copy(fontWeight = FontWeight.Medium), color = color, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** The chat's top bar: round back button, the bot's capsule (head + name), round ⋯; an optional status pill below. */
@Composable
fun ChatTopBar(
    title: String, head: @Composable () -> Unit, onBack: () -> Unit, more: (@Composable () -> Unit)?,
    status: String? = null, statusColor: Color = HQColors.label2, onTitle: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GlassCircleButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", onClick = onBack)
            Box(Modifier.weight(1f), Alignment.Center) {
                Row(
                    Modifier.height(44.dp).widthIn(max = 240.dp).glass(CircleShape).let { if (onTitle != null) it.tap(onClick = onTitle) else it }
                        .padding(start = 8.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    head()
                    Spacer(Modifier.width(8.dp))
                    Text(title, style = HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (more != null) more() else Spacer(Modifier.width(44.dp))
        }
        if (!status.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                status, style = HQType.footnote, color = statusColor, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.glass(CircleShape, 2.dp).padding(horizontal = 12.dp, vertical = 3.dp),
            )
        }
    }
}

/** A plain list row: leading content, a title, an optional detail line and a trailing time. No separators, like HQ. */
@Composable
fun HQRow(
    title: String, detail: String? = null, time: String? = null, bold: Boolean = false,
    leading: @Composable () -> Unit, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit, onLongClick: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().let {
            if (onLongClick != null) it.combinedTap(onClick, onLongClick) else it.tap(onClick = onClick)
        }.padding(horizontal = 20.dp, vertical = if (detail != null) 8.dp else 9.dp),
        verticalAlignment = if (detail != null) Alignment.Top else Alignment.CenterVertically,
    ) {
        leading()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title, style = if (bold || detail != null) HQType.headline else HQType.body, color = HQColors.label,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (time != null) Text(time, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(start = 8.dp))
            }
            if (detail != null) Text(detail, style = HQType.subheadline, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun Modifier.combinedTap(onClick: () -> Unit, onLongClick: () -> Unit): Modifier = this.combinedClickable(
    interactionSource = remember { MutableInteractionSource() },
    indication = IosPress(HQPressColor),
    onClick = onClick, onLongClick = onLongClick,
)

/**
 * The message bubble: radius 18 with a small tail at the bottom corner on the sender's side (iMessage's shape,
 * as HQ draws it). [tailWidth] is outside the text area: pad the content by it on the tail's side.
 */
class BubbleShape(private val mine: Boolean, private val tail: Boolean = true, private val radius: Dp = 18.dp, private val tailWidth: Dp = 6.dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { radius.toPx() }.coerceAtMost(size.height / 2)
        val t = with(density) { tailWidth.toPx() }
        val w = size.width
        val h = size.height
        val p = Path()
        // Drawn for a right-hand tail, then mirrored for the bot's side.
        val right = w - t
        p.moveTo(r, 0f)
        p.lineTo(right - r, 0f)
        p.quadraticBezierTo(right, 0f, right, r)
        if (tail) {
            p.lineTo(right, h - r * 0.55f)
            p.cubicTo(right, h - r * 0.2f, right + t * 0.45f, h - 1f, w, h)
            p.cubicTo(w - t * 1.6f, h + 0.5f, right - t * 0.6f, h - t * 0.35f, right - t * 1.1f, h - t * 0.55f)
            p.quadraticBezierTo(right - r * 0.55f, h, right - r, h)
        } else {
            p.lineTo(right, h - r)
            p.quadraticBezierTo(right, h, right - r, h)
        }
        p.lineTo(r, h)
        p.quadraticBezierTo(0f, h, 0f, h - r)
        p.lineTo(0f, r)
        p.quadraticBezierTo(0f, 0f, r, 0f)
        p.close()
        if (!mine) {
            val m = androidx.compose.ui.graphics.Matrix()
            m.scale(-1f, 1f)
            m.translate(-w, 0f)
            p.transform(m)
        }
        return Outline.Generic(p)
    }
}

/** The iOS switch: a 51 × 31 capsule, green when on, a white 27 pt knob that slides across. Null [onChange] = read-only. */
@Composable
fun HQSwitch(on: Boolean, onChange: ((Boolean) -> Unit)?) {
    val dark = net.sitekings.hermeshq.ui.LocalHQDark.current
    val green = if (dark) Color(0xFF30D158) else Color(0xFF34C759)
    val track by androidx.compose.animation.animateColorAsState(if (on) green else HQColors.fill, androidx.compose.animation.core.tween(200), label = "switchTrack")
    val knob by androidx.compose.animation.core.animateDpAsState(if (on) 22.dp else 2.dp, androidx.compose.animation.core.spring(dampingRatio = 0.75f, stiffness = 900f), label = "switchKnob")
    Box(
        Modifier.androidx_minimumTouch()
            .let { m ->
                if (onChange == null) m.semantics { role = androidx.compose.ui.semantics.Role.Switch; toggleableState = androidx.compose.ui.state.ToggleableState(on) }
                else m.toggleable(on, interactionSource = remember { MutableInteractionSource() }, indication = null, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChange)
            },
        Alignment.Center,
    ) {
        Box(Modifier.size(51.dp, 31.dp).clip(CircleShape).background(track).alpha(if (onChange == null) 0.5f else 1f)) {
            Box(
                Modifier.offset(x = knob, y = 2.dp).size(27.dp).shadow(2.dp, CircleShape, ambientColor = Color(0x33000000), spotColor = Color(0x33000000))
                    .clip(CircleShape).background(Color.White),
            )
        }
    }
}

/** At least 48 dp to touch, as Android asks, however small the control draws. */
private fun Modifier.androidx_minimumTouch(): Modifier = this.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)

/** iOS's selection mark: a tinted disc with a white check when [on], an empty grey ring otherwise (22 pt). */
@Composable
fun HQCheckCircle(on: Boolean, enabled: Boolean = true) {
    val a = if (enabled) 1f else 0.4f
    if (on) Box(Modifier.size(22.dp).clip(CircleShape).background(HQColors.tint.copy(alpha = a)), Alignment.Center) {
        Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(15.dp))
    } else Box(Modifier.size(22.dp).border(1.5.dp, HQColors.label3.copy(alpha = HQColors.label3.alpha * a), CircleShape))
}

/**
 * The iOS text field: a grey rounded well (10 pt corners, 44 pt tall), 17 pt text, the placeholder in tertiary grey.
 * `minLines` above 1 makes it a multi-line box.
 */
@Composable
fun HQTextField(
    value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    singleLine: Boolean = true, minLines: Int = 1,
    capitalization: androidx.compose.ui.text.input.KeyboardCapitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
    autoFocus: Boolean = false,
    keyboardType: androidx.compose.ui.text.input.KeyboardType = androidx.compose.ui.text.input.KeyboardType.Text,
) {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { if (autoFocus) runCatching { focus.requestFocus() } }
    Box(
        modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(10.dp)).background(HQColors.fill3)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
    ) {
        if (value.isEmpty()) Text(placeholder, style = HQType.body, color = HQColors.label3, maxLines = 1)
        androidx.compose.foundation.text.BasicTextField(
            value, onValueChange, singleLine = singleLine, minLines = if (singleLine) 1 else minLines,
            textStyle = HQType.body.copy(color = HQColors.label),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(HQColors.tint),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = capitalization, keyboardType = keyboardType,
                autoCorrectEnabled = keyboardType != androidx.compose.ui.text.input.KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}

/**
 * The iOS text field in place of Material's outlined one, with `OutlinedTextField`'s common parameters: an optional
 * grey label above, a grey rounded well (12 pt corners), 17 pt text, the placeholder in tertiary grey, red when
 * [isError], and the supporting words below.
 */
@Composable
fun HQField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
) {
    Column(modifier) {
        if (label != null) androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalTextStyle provides HQType.footnote,
            androidx.compose.material3.LocalContentColor provides HQColors.label2,
        ) { Box(Modifier.padding(start = 4.dp, bottom = 4.dp)) { label() } }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).background(HQColors.fill3)
                .let { if (isError) it.border(1.dp, HQColors.red, RoundedCornerShape(12.dp)) else it }
                .padding(start = 12.dp, end = if (trailingIcon != null) 4.dp else 12.dp),
            verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
        ) {
            Box(Modifier.weight(1f).padding(vertical = 11.dp)) {
                if (value.isEmpty() && placeholder != null) androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.material3.LocalTextStyle provides HQType.body,
                    androidx.compose.material3.LocalContentColor provides HQColors.label3,
                ) { placeholder() }
                androidx.compose.foundation.text.BasicTextField(
                    value, onValueChange, enabled = enabled, readOnly = readOnly, singleLine = singleLine, maxLines = maxLines, minLines = minLines,
                    textStyle = HQType.body.copy(color = if (enabled) HQColors.label else HQColors.label2),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(HQColors.tint),
                    visualTransformation = visualTransformation, keyboardOptions = keyboardOptions,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (trailingIcon != null) Box(Modifier.heightIn(min = 44.dp), Alignment.Center) {
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides HQColors.label2) { trailingIcon() }
            }
        }
        if (supportingText != null) androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalTextStyle provides HQType.footnote,
            androidx.compose.material3.LocalContentColor provides if (isError) HQColors.red else HQColors.label2,
        ) { Box(Modifier.padding(start = 4.dp, top = 4.dp)) { supportingText() } }
    }
}

/**
 * iOS's activity indicator in place of Material's spinning arc: eight rounded spokes, one bright, the rest fading
 * behind it, stepping round once a second. Takes `CircularProgressIndicator`'s indeterminate parameters; 28 dp
 * unless sized.
 */
@Composable
fun ActivitySpinner(modifier: Modifier = Modifier, color: Color = Color.Unspecified, strokeWidth: Dp = Dp.Unspecified) {
    val ink = if (color == Color.Unspecified) HQColors.label2 else color
    val turn by androidx.compose.animation.core.rememberInfiniteTransition(label = "spinner").animateFloat(
        0f, 8f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1000, easing = androidx.compose.animation.core.LinearEasing)),
        label = "spokes",
    )
    androidx.compose.foundation.Canvas(modifier.defaultMinSize(28.dp, 28.dp).semantics { contentDescription = "Loading" }) {
        val r = size.minDimension / 2f
        val w = if (strokeWidth == Dp.Unspecified) r * 0.2f else strokeWidth.toPx().coerceAtLeast(r * 0.14f)
        val lead = turn.toInt() % 8
        for (i in 0 until 8) {
            val age = (lead - i + 8) % 8
            val a = 1f - age * 0.11f
            val angle = Math.toRadians(i * 45.0 - 90.0)
            val dx = kotlin.math.cos(angle).toFloat()
            val dy = kotlin.math.sin(angle).toFloat()
            drawLine(
                ink.copy(alpha = ink.alpha * a.coerceIn(0.2f, 1f)),
                center + androidx.compose.ui.geometry.Offset(dx * r * 0.46f, dy * r * 0.46f),
                center + androidx.compose.ui.geometry.Offset(dx * (r - w / 2f), dy * (r - w / 2f)),
                strokeWidth = w, cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
        }
    }
}
