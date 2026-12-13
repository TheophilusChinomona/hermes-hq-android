package net.sitekings.hermeshq.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.ChevronRight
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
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

/**
 * HQ's iOS look on Android (upstream spec 06 and the README screenshots): iOS type sizes, glass capsules and
 * circles, large titles with an action capsule, the floating tab bar and iMessage-style bubbles.
 */
object HQType {
    val largeTitle = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFont, fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
    val title2 = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFont, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp)
    val title3 = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFont, fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp)
    val headline = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFont, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp)
    val body = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFont, fontSize = 17.sp, lineHeight = 22.sp, letterSpacing = (-0.2).sp)
    val callout = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFont, fontSize = 16.sp, lineHeight = 21.sp, letterSpacing = (-0.15).sp)
    val subheadline = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFont, fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = (-0.1).sp)
    val footnote = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFont, fontSize = 13.sp, lineHeight = 18.sp)
    val caption1 = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFont, fontSize = 12.sp, lineHeight = 16.sp)
    val caption2 = TextStyle(fontFamily = net.sitekings.hermeshq.ui.HQFont, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium)
}

/** Tokens from spec 06 §2 that Material has no slot for. */
object HQColors {
    val tint @Composable get() = MaterialTheme.colorScheme.primary
    val tintText @Composable get() = if (net.sitekings.hermeshq.ui.LocalHQSkinned.current) MaterialTheme.colorScheme.primary
        else if (net.sitekings.hermeshq.ui.LocalHQDark.current) Color(0xFF0A84FF) else Color(0xFF0040DD)
    val label @Composable get() = MaterialTheme.colorScheme.onSurface
    val label2 @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val label3 @Composable get() = if (net.sitekings.hermeshq.ui.LocalHQDark.current) Color(0x5CE6EDF3) else Color(0x5C1F2328)
    val fill @Composable get() = if (net.sitekings.hermeshq.ui.LocalHQDark.current) Color(0x52787880) else Color(0x29787880)
    val fill3 @Composable get() = if (net.sitekings.hermeshq.ui.LocalHQDark.current) Color(0x3D767680) else Color(0x1F767680)
    val separator @Composable get() = if (net.sitekings.hermeshq.ui.LocalHQDark.current) Color(0x99545458) else Color(0x4A3C3C43)
    val red @Composable get() = if (net.sitekings.hermeshq.ui.LocalHQDark.current) Color(0xFFFF453A) else Color(0xFFD70015)
    val orange @Composable get() = if (net.sitekings.hermeshq.ui.LocalHQDark.current) Color(0xFFFF9F0A) else Color(0xFFC93400)
    val badge = Color(0xFFFF3B30)
    val glass @Composable get() = if (net.sitekings.hermeshq.ui.LocalHQDark.current) Color(0xE62A2C31) else Color(0xEBFFFFFF)
    val glassEdge @Composable get() = if (net.sitekings.hermeshq.ui.LocalHQDark.current) Color(0x1FFFFFFF) else Color(0x14000000)
}

/** A frosted surface: translucent fill, hairline edge and a soft shadow, like iOS 26's glass controls. */
@Composable
fun Modifier.glass(shape: Shape, elevation: Dp = 6.dp): Modifier = this
    .shadow(elevation, shape, ambientColor = Color(0x22000000), spotColor = Color(0x22000000))
    .clip(shape)
    .background(HQColors.glass)
    .border(0.5.dp, HQColors.glassEdge, shape)

/** A press without Material's ripple: the iOS-style dim. */
@Composable
fun Modifier.tap(enabled: Boolean = true, onClick: () -> Unit): Modifier = this.clickable(
    interactionSource = remember { MutableInteractionSource() },
    indication = ripple(bounded = true, color = HQColors.label2),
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

/** A list page's header: the large title, with its action capsule on the right. */
@Composable
fun LargeTitleHeader(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = HQType.largeTitle, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        actions()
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
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth().height(64.dp).glass(CircleShape, 10.dp).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, item ->
                val on = i == selected
                val color = if (on) HQColors.tint else HQColors.label
                Box(
                    Modifier.weight(1f).fillMaxWidth().height(56.dp).clip(CircleShape)
                        .background(if (on) HQColors.fill3 else Color.Transparent).tap { onSelect(i) },
                    Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Box {
                            Icon(item.icon, null, tint = color, modifier = Modifier.size(26.dp))
                            if (item.badge > 0) Badge(item.badge, Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-4).dp))
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(item.title, style = HQType.caption2.copy(fontWeight = FontWeight.SemiBold), color = color, maxLines = 1)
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
    indication = ripple(bounded = true, color = HQColors.label2),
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

/** The iOS switch: green when on, a white knob, no Material thumb icon. */
@Composable
fun HQSwitch(on: Boolean, onChange: ((Boolean) -> Unit)?) {
    val green = if (net.sitekings.hermeshq.ui.LocalHQDark.current) Color(0xFF30D158) else Color(0xFF34C759)
    androidx.compose.material3.Switch(
        checked = on, onCheckedChange = onChange,
        colors = androidx.compose.material3.SwitchDefaults.colors(
            checkedTrackColor = green, checkedThumbColor = Color.White, checkedBorderColor = Color.Transparent,
            uncheckedTrackColor = HQColors.fill, uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent,
        ),
    )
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
