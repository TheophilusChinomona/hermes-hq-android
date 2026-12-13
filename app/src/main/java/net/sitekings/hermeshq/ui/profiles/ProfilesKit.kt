package net.sitekings.hermeshq.ui.profiles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.combinedTap
import net.sitekings.hermeshq.ui.kit.tap

/** iOS grouped-list colours: a grey page under white cards (light), black page under raised cards (dark). */
internal object ProfileColors {
    val page @Composable get() = if (LocalHQDark.current) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surfaceContainer
    val card @Composable get() = if (LocalHQDark.current) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLowest
    val green @Composable get() = if (LocalHQDark.current) Color(0xFF30D158) else Color(0xFF248A3D)
    /** The iOS tile colours (system indigo, blue, green, orange, red, grey, teal). */
    val indigo = Color(0xFF5E5CE6)
    val blue = Color(0xFF0A84FF)
    val tileGreen = Color(0xFF34C759)
    val tileOrange = Color(0xFFFF9500)
    val tileRed = Color(0xFFFF3B30)
    val grey = Color(0xFF8E8E93)
    val teal = Color(0xFF30B0C7)
    val purple = Color(0xFFAF52DE)
}

/** An inset grouped card with an optional header and footer, rows separated by inset hairlines. */
@Composable
internal fun ProfileCard(header: String? = null, footer: String? = null, footerColor: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        header?.let {
            Text(it.uppercase(), style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 16.dp, bottom = 6.dp))
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(ProfileColors.card), content = content)
        footer?.let {
            Text(it, style = HQType.footnote, color = footerColor ?: HQColors.label2, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp))
        }
    }
}

/** The hairline between two rows of a card, inset to the text (past a tile when there is one). */
@Composable
internal fun RowSeparator(inset: Boolean = true) {
    HorizontalDivider(Modifier.padding(start = if (inset) 60.dp else 16.dp), thickness = 0.5.dp, color = HQColors.separator)
}

/** A coloured rounded tile with a white glyph (iOS Settings). */
@Composable
internal fun Tile(icon: ImageVector, color: Color, size: Int = 29) {
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.24f).dp)).background(color), Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size((size * 0.62f).dp))
    }
}

/** A tappable card row: tile, title, optional value, chevron. */
@Composable
internal fun ActionRow(
    title: String, icon: ImageVector? = null, tile: Color = ProfileColors.blue, value: String? = null,
    destructive: Boolean = false, enabled: Boolean = true, chevron: Boolean = true, busy: Boolean = false, onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).tap(enabled = enabled && !busy, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) { Tile(icon, if (enabled) tile else ProfileColors.grey); Spacer(Modifier.width(15.dp)) }
        Text(
            title, style = HQType.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            color = when { !enabled -> HQColors.label3; destructive -> HQColors.red; icon == null -> HQColors.tintText; else -> HQColors.label },
        )
        if (busy) net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
        value?.let { Text(it, style = HQType.body, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp)) }
        if (chevron && !destructive && icon != null) Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(22.dp))
    }
}

/** A read-only fact: label on the left, value on the right (long-press copies when [onLongPress] is set). */
@Composable
internal fun FactRow(label: String, value: String, mono: Boolean = false, onLongPress: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).let { if (onLongPress != null) it.combinedTap({}, onLongPress) else it }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = HQType.body, color = HQColors.label)
        Spacer(Modifier.width(16.dp))
        Text(
            value, style = if (mono) HQType.subheadline.copy(fontFamily = FontFamily.Monospace) else HQType.body,
            color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f),
        )
    }
}

/** A long path cut in its middle, so both the root and the profile's own folder stay readable. */
internal fun middleTruncate(text: String, max: Int = 34): String =
    if (text.length <= max) text else text.take(max / 2 - 1) + "…" + text.takeLast(max - max / 2)

/** A plain text field in a card row (iOS form field: no outline, placeholder in tertiary grey). */
@Composable
internal fun FieldRow(
    value: String, onChange: (String) -> Unit, placeholder: String, label: String? = null, mono: Boolean = false,
    minLines: Int = 1, error: Boolean = false, enabled: Boolean = true, plainKeyboard: Boolean = false,
) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = if (minLines > 1) Alignment.Top else Alignment.CenterVertically) {
        label?.let { Text(it, style = HQType.body, color = HQColors.label, modifier = Modifier.width(96.dp)) }
        val style: TextStyle = (if (mono) HQType.subheadline.copy(fontFamily = FontFamily.Monospace) else HQType.body)
            .copy(color = if (error) HQColors.red else HQColors.label)
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, style = style.copy(color = HQColors.label3), maxLines = if (minLines > 1) Int.MAX_VALUE else 1)
            BasicTextField(
                value, onChange, enabled = enabled, textStyle = style, minLines = minLines, singleLine = minLines == 1,
                cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth(),
                keyboardOptions = if (plainKeyboard) KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii)
                else KeyboardOptions.Default,
            )
        }
    }
}

/** A notice card (yellow triangle tile): unfinished deletes, a stale list. */
@Composable
internal fun NoticeRow(title: String, message: String, icon: ImageVector, color: Color) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
        Tile(icon, color)
        Spacer(Modifier.width(15.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = HQType.headline, color = HQColors.label)
            Spacer(Modifier.height(2.dp))
            Text(message, style = HQType.footnote, color = HQColors.label2)
        }
    }
}

/**
 * An iOS alert: a 270 pt glass card, centred title and message, optional content (a field), and a row of buttons
 * split by hairlines; the preferred one bold, a destructive one red.
 */
@Composable
internal fun HQAlert(
    title: String, message: String?, onDismiss: () -> Unit, dismissible: Boolean = true,
    buttons: List<AlertButton>, content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Dialog(onDismissRequest = { if (dismissible) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        AlertCard(title, message, buttons, content)
    }
}

data class AlertButton(val label: String, val bold: Boolean = false, val destructive: Boolean = false, val enabled: Boolean = true, val onClick: () -> Unit)

/** The alert's card on its own (screenshots draw it without a window): iOS 26's rounded plate with capsule buttons. */
@Composable
internal fun AlertCard(title: String, message: String?, buttons: List<AlertButton>, content: (@Composable ColumnScope.() -> Unit)? = null) {
    val shape = RoundedCornerShape(32.dp)
    Column(
        Modifier.padding(horizontal = 36.dp).width(300.dp).shadow(24.dp, shape).clip(shape).background(net.sitekings.hermeshq.ui.kit.HQMenuColors.plate)
            .padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, style = HQType.headline, color = HQColors.label, textAlign = TextAlign.Center)
        message?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, style = HQType.subheadline, color = HQColors.label, textAlign = TextAlign.Center)
        }
        content?.let { Spacer(Modifier.height(12.dp)); it() }
        Spacer(Modifier.height(18.dp))
        if (buttons.size == 2) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                buttons.forEach { AlertButtonView(it, Modifier.weight(1f)) }
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                buttons.forEach { AlertButtonView(it, Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
private fun AlertButtonView(b: AlertButton, modifier: Modifier) {
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(50)).background(HQColors.fill3).tap(enabled = b.enabled, onClick = b.onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        Alignment.Center,
    ) {
        Text(
            b.label, style = (if (b.bold) HQType.headline else HQType.body).copy(textAlign = TextAlign.Center),
            color = when { !b.enabled -> HQColors.label3; b.destructive -> HQColors.red; b.bold -> HQColors.tintText; else -> HQColors.label },
        )
    }
}

/** A field inside an alert (rounded, filled, iOS 26 look). */
@Composable
internal fun AlertField(value: String, onChange: (String) -> Unit, placeholder: String, error: Boolean = false, mono: Boolean = false) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (LocalHQDark.current) Color(0xFF1C1C1E) else Color.White)
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        val style = (if (mono) HQType.subheadline.copy(fontFamily = FontFamily.Monospace) else HQType.subheadline)
            .copy(color = if (error) HQColors.red else HQColors.label)
        if (value.isEmpty()) Text(placeholder, style = style.copy(color = HQColors.label3))
        BasicTextField(
            value, onChange, singleLine = true, textStyle = style, cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
        )
    }
}

/** A sheet's bar: Cancel · title · the action (bold tint; "…ing" and disabled while busy). */
@Composable
internal fun SheetBar(title: String, action: String?, actionEnabled: Boolean, onCancel: () -> Unit, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f), Alignment.CenterStart) {
            Text("Cancel", style = HQType.body, color = HQColors.tintText, modifier = Modifier.clip(RoundedCornerShape(8.dp)).tap(onClick = onCancel).padding(8.dp))
        }
        Text(title, style = HQType.headline, color = HQColors.label, maxLines = 1)
        Box(Modifier.weight(1f), Alignment.CenterEnd) {
            if (action != null) Text(
                action, style = HQType.headline, color = if (actionEnabled) HQColors.tintText else HQColors.label3,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).tap(enabled = actionEnabled, onClick = onAction).padding(8.dp),
            )
        }
    }
}

/** An error line under a form (the gateway's words, selectable length). */
@Composable
internal fun ErrorText(text: String) {
    Text(text, style = HQType.footnote, color = HQColors.red, modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp))
}

/** A segmented control (iOS): equal segments in a grey capsule, the chosen one raised. */
@Composable
internal fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) =
    net.sitekings.hermeshq.ui.kit.HQSegments(options, selected, onSelect, Modifier.fillMaxWidth().padding(horizontal = 16.dp))
