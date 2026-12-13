package net.sitekings.hermeshq.ui.more

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.SpaceDashboard
import androidx.compose.material.icons.filled.Power
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.EventRepeat
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SystemUpdateAlt
import androidx.compose.material.icons.filled.ViewKanban
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap

/** iOS SF Symbol names (as upstream stores them) drawn with the nearest Material glyph. */
object MoreGlyphs {
    fun of(symbol: String?): ImageVector = when (symbol) {
        "star.circle.fill", "star.fill", "star" -> Icons.Filled.Star
        "person.crop.circle", "person.crop.circle.fill" -> Icons.Filled.AccountCircle
        "square.and.arrow.down.on.square" -> Icons.Filled.SystemUpdateAlt
        "gauge.with.dots.needle.67percent", "gauge.with.dots.needle.33percent" -> Icons.Filled.Speed
        "chart.bar.fill", "chart.bar" -> Icons.Filled.BarChart
        "chart.xyaxis.line" -> Icons.Filled.ShowChart
        "point.3.connected.trianglepath.dotted" -> Icons.Filled.AccountTree
        "sparkles" -> Icons.Filled.AutoAwesome
        "key.fill", "key" -> Icons.Filled.Key
        "bag.fill", "bag" -> Icons.Filled.ShoppingBag
        "creditcard", "creditcard.and.123" -> Icons.Filled.CreditCard
        "gearshape" -> Icons.Filled.Settings
        "photo.on.rectangle" -> Icons.Filled.PhotoLibrary
        "rectangle.split.3x1.fill", "rectangle.split.3x1" -> Icons.Filled.ViewKanban
        "calendar.badge.clock" -> Icons.Filled.EventRepeat
        "calendar" -> Icons.Filled.CalendarMonth
        "bolt.horizontal.circle.fill", "bolt.fill" -> Icons.Filled.Bolt
        "square.and.pencil" -> Icons.Filled.EditNote
        "mic.fill" -> Icons.Filled.Mic
        "waveform" -> Icons.Filled.GraphicEq
        "paperplane.fill" -> Icons.Filled.Send
        "bubble.left.fill", "bubble.left.and.bubble.right.fill" -> Icons.Filled.ChatBubble
        "checklist" -> Icons.Filled.Checklist
        "magnifyingglass" -> Icons.Filled.Search
        "link" -> Icons.Filled.Link
        "bell.badge.fill" -> Icons.Filled.NotificationsActive
        "house.fill" -> Icons.Filled.Home
        "square.grid.2x2.fill", "square.grid.2x2" -> Icons.Filled.GridView
        "globe" -> Icons.Filled.Language
        "brain" -> Icons.Filled.Psychology
        "forum" -> Icons.Filled.Forum
        "folder", "folder.fill" -> Icons.Filled.Folder
        "plus.forwardslash.minus" -> Icons.Filled.Difference
        "apple.terminal.fill", "terminal" -> Icons.Filled.Terminal
        "rectangle.3.group.fill" -> Icons.Filled.SpaceDashboard
        "powerplug.fill" -> Icons.Filled.Power
        "app.connected.to.app.below.fill" -> Icons.Filled.Hub
        "message.fill" -> Icons.Filled.ChatBubble
        "arrow.triangle.turn.up.right.diamond.fill" -> Icons.Filled.Directions
        "storefront", "bag.badge.plus" -> Icons.Filled.Storefront
        "cpu" -> Icons.Filled.Memory
        "clock" -> Icons.Filled.Schedule
        "macwindow" -> Icons.Filled.DesktopWindows
        "wrench.and.screwdriver" -> Icons.Filled.Build
        else -> Icons.Filled.Dashboard
    }

    /** A dashboard plugin's lucide icon (upstream `PluginDashboardPage.symbol(forLucide:)`, Material twins). */
    fun lucide(key: String): ImageVector = when (key) {
        "book", "bookopen", "library", "notebook" -> Icons.AutoMirrored.Filled.MenuBook
        "notebookpen", "filetext" -> Icons.Filled.EditNote
        "barchart", "barchart3", "chartbar", "chartcolumn" -> Icons.Filled.BarChart
        "linechart", "chartline", "activity" -> Icons.Filled.ShowChart
        "brain" -> Icons.Filled.Psychology
        "puzzle" -> Icons.Filled.Extension
        "trophy", "award" -> Icons.Filled.EmojiEvents
        "star" -> Icons.Filled.Star
        "sparkles" -> Icons.Filled.AutoAwesome
        "gauge" -> Icons.Filled.Speed
        "calendar" -> Icons.Filled.CalendarMonth
        "code", "terminal" -> Icons.Filled.Code
        "key", "lock", "shield" -> Icons.Filled.Key
        "zap" -> Icons.Filled.Bolt
        "kanban" -> Icons.Filled.ViewKanban
        "search" -> Icons.Filled.Search
        "messagesquare", "messagecircle" -> Icons.Filled.ChatBubble
        "globe" -> Icons.Filled.Language
        else -> Icons.Filled.GridView
    }
}

/** A page pushed on More's stack: a round Back, the page's title beside it, its actions on the right. */
@Composable
fun MorePage(title: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            GlassCircleButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", onClick = onBack)
            Spacer(Modifier.width(14.dp))
            Text(title, style = HQType.title3.copy(fontSize = androidx.compose.ui.unit.TextUnit(22f, androidx.compose.ui.unit.TextUnitType.Sp)), color = HQColors.label,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { actions() }
        }
        content()
    }
}

/** A glass capsule with words (iOS's "Edit" / "Done" bar button). */
@Composable
fun GlassTextButton(text: String, bold: Boolean = false, tint: Color = HQColors.label, onClick: () -> Unit) {
    Box(Modifier.height(44.dp).glass(CircleShape).tap(onClick = onClick).padding(horizontal = 18.dp), Alignment.Center) {
        Text(text, style = HQType.headline.copy(fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal), color = tint)
    }
}

/** An inset grouped card with its header and footer. */
@Composable
fun MoreGroup(header: String? = null, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        header?.let { Text(it, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.padding(start = 20.dp, bottom = 8.dp, top = 8.dp)) }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) { content() }
        footer?.let { Text(it, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp)) }
    }
}

/** The line between two rows of a group, inset past the tile. */
@Composable
fun RowDivider(inset: Int = 62) = HorizontalDivider(Modifier.padding(start = inset.dp), thickness = 0.5.dp, color = HQColors.separator)

/** A coloured rounded tile with a white glyph. */
@Composable
fun IconTile(icon: ImageVector, tile: Color, size: Int = 30, dim: Boolean = false) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.27f).dp)).background(if (dim) tile.copy(alpha = 0.55f) else tile), Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size((size * 0.64f).dp))
    }
}

/** More's row: tile, title, an optional value or red count, chevron. */
@Composable
fun MoreRow(
    title: String, icon: ImageVector, tile: Color, value: String? = null, valueIsIssue: Boolean = false, badge: Int = 0,
    chevron: Boolean = true, dim: Boolean = false, onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(icon, tile, dim = dim)
        Spacer(Modifier.width(16.dp))
        Text(title, style = HQType.body, color = if (dim) HQColors.label2 else HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        value?.let { Text(it, style = HQType.body, color = if (valueIsIssue) HQColors.red else HQColors.label2, maxLines = 1, modifier = Modifier.padding(start = 8.dp)) }
        if (badge > 0) net.sitekings.hermeshq.ui.kit.Badge(badge, Modifier.padding(start = 8.dp))
        if (chevron) Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(24.dp))
    }
}

/** A fact row: label, value; a long value wraps. */
@Composable
fun FactRow(label: String, value: String?, valueColor: Color = HQColors.label2, mono: Boolean = false, leading: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().let { m -> if (onClick != null) m.tap(onClick = onClick) else m }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
        leading?.invoke()
        value?.let {
            Text(it, style = if (mono) HQType.footnote.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace) else HQType.body,
                color = valueColor, textAlign = TextAlign.End, maxLines = 4, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp).weight(1f, fill = false))
        }
        if (onClick != null) Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(22.dp))
    }
}

/** Plain words on a group (a loading line, a note). */
@Composable
fun NoteRow(text: String, color: Color = HQColors.label2, spinner: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (spinner) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)) }
        Text(text, style = HQType.subheadline, color = color)
    }
}

/** A text button row in a group. */
@Composable
fun ActionRow(text: String, color: Color = HQColors.tint, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(enabled = enabled && !busy, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = HQType.body, color = if (enabled) color else HQColors.label3, modifier = Modifier.weight(1f))
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
    }
}

/** Whole-page states: loading, failed (with Try Again / Copy Details), empty. */
@Composable
fun PageState(title: String, body: String? = null, icon: ImageVector? = null, spinner: Boolean = false, retry: (() -> Unit)? = null, details: String? = null, extra: (@Composable () -> Unit)? = null) {
    val clip = LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (spinner) { CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp); Spacer(Modifier.height(14.dp)) }
        icon?.let { Icon(it, null, tint = HQColors.label3, modifier = Modifier.size(44.dp)); Spacer(Modifier.height(12.dp)) }
        Text(title, style = HQType.title3, color = HQColors.label, textAlign = TextAlign.Center)
        body?.let { Spacer(Modifier.height(6.dp)); Text(it, style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center) }
        if (retry != null || details != null) {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                retry?.let { GlassTextButton("Try Again", tint = HQColors.tint, onClick = it) }
                details?.let { d -> GlassTextButton("Copy Details", onClick = { clip.setText(AnnotatedString(d)) }) }
            }
        }
        extra?.invoke()
    }
}

/** A failed read's page: the older-Hermes words for a missing route, else the reason with Try Again. */
@Composable
fun FailedState(title: String, page: String, reason: String, retry: () -> Unit) {
    if (reason == net.sitekings.hermeshq.more.MoreWire.olderHermes) {
        PageState(net.sitekings.hermeshq.more.MoreWire.notAvailableTitle, net.sitekings.hermeshq.more.MoreWire.notAvailableBody(page), Icons.Filled.WarningAmber)
    } else PageState(title, reason, Icons.Filled.WarningAmber, retry = retry, details = reason)
}

/** A small rounded word on a fill ("7d", "Hermes 1.0.2"). */
@Composable
fun Pill(text: String, color: Color = HQColors.label2, modifier: Modifier = Modifier) {
    Text(text, style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = color, maxLines = 1,
        modifier = modifier.clip(CircleShape).background(HQColors.fill3).padding(horizontal = 10.dp, vertical = 4.dp))
}

/** iOS system colours by name. */
object SysColors {
    fun named(key: String, dark: Boolean, tint: Color): Color = when (key) {
        "red" -> if (dark) Color(0xFFFF453A) else Color(0xFFFF3B30)
        "orange" -> if (dark) Color(0xFFFF9F0A) else Color(0xFFFF9500)
        "yellow" -> if (dark) Color(0xFFFFD60A) else Color(0xFFFFCC00)
        "green" -> if (dark) Color(0xFF30D158) else Color(0xFF34C759)
        "teal" -> if (dark) Color(0xFF40CBE0) else Color(0xFF30B0C7)
        "indigo" -> if (dark) Color(0xFF5E5CE6) else Color(0xFF5856D6)
        "pink" -> if (dark) Color(0xFFFF375F) else Color(0xFFFF2D55)
        "gray" -> Color(0xFF8E8E93)
        else -> tint
    }
    fun green(dark: Boolean) = named("green", dark, Color.Unspecified)
}
