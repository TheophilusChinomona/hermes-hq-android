package net.sitekings.hermeshq.settings

import net.sitekings.hermeshq.ui.pageColour
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.listSurface

/** The grouped page and its cards (iOS `systemGroupedBackground` / `secondarySystemGroupedBackground`). */
object SettingsColors {
    // A skin other than Nous: its card colour under its page's (grouped lists keep a card on a page).
    val page: Color @Composable get() = if (net.sitekings.hermeshq.ui.LocalHQSkinned.current) androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainer
        else if (LocalHQDark.current) Color(0xFF000000) else Color(0xFFF2F2F7)
    val card: Color @Composable get() = if (net.sitekings.hermeshq.ui.LocalHQSkinned.current) androidx.compose.material3.MaterialTheme.colorScheme.background
        else if (LocalHQDark.current) Color(0xFF1C1C1E) else Color.White
}

/** iOS 26 inset-grouped cards are rounder than older lists (≈26 pt in the owner's screenshots). */
val CARD_CORNER = 26.dp

/** Hairlines past a row's icon tile (16 + 29 + 14). */
val ICON_DIVIDER = 59.dp

/** True inside a [SettingsGroup]: rows leave the card and dividers to it. */
val LocalInGroup = staticCompositionLocalOf { false }

/**
 * An inset grouped card, as iOS's `.insetGrouped` lists draw a section: an optional header in small capitals, the rows
 * on one rounded card with hairlines between them (from [dividerStart], past a row's icon), and an optional footer.
 */
@Composable
fun SettingsGroup(
    header: String? = null,
    footer: String? = null,
    dividerStart: Dp = 16.dp,
    content: @Composable () -> Unit,
) = DividedGroup(header, footer, dividerStart, content)

/** A [LazyListScope] section: header, card and footer as one item. */
fun LazyListScope.group(
    key: String? = null,
    header: String? = null,
    footer: String? = null,
    dividerStart: Dp = 16.dp,
    content: @Composable () -> Unit,
) {
    item(key = key) { DividedGroup(header, footer, dividerStart, content) }
}

/** A [LazyListScope] section whose header is drawn by [headerContent] (a heading with buttons on its line). */
fun LazyListScope.groupWithHeader(
    key: String? = null,
    footer: String? = null,
    headerContent: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    item(key = key) { DividedGroupBody(headerContent, footer, 16.dp, content) }
}

/** Only the directory, Appearance and Chat put headings and notes inside the panel. */
internal val LocalDirectory = staticCompositionLocalOf { false }

@Composable
internal fun Modifier.directoryPanel(): Modifier = padding(horizontal = 10.dp).padding(top = 10.dp)
    .fillMaxWidth().listSurface(RoundedCornerShape(CARD_CORNER), directoryFill(), 3.dp, panel = true)
    .padding(6.dp)

@Composable
private fun directoryFill(): Color = when {
    net.sitekings.hermeshq.ui.LocalHQSkinned.current -> androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerHigh
    LocalHQDark.current -> Color(0xFF232733)
    else -> SettingsColors.card
}.copy(alpha = 0.94f)

/** [SettingsGroup] with the hairlines drawn between its rows. */
@Composable
fun DividedGroup(header: String?, footer: String?, dividerStart: Dp = 16.dp, content: @Composable () -> Unit) =
    DividedGroupBody(header?.let { h -> { SectionHeader(h) } }, footer, dividerStart, content)

@Composable
private fun DividedGroupBody(header: (@Composable () -> Unit)?, footer: String?, dividerStart: Dp, content: @Composable () -> Unit) {
    val directory = LocalDirectory.current
    Column(if (directory) Modifier.directoryPanel() else Modifier.fillMaxWidth()) {
        if (header != null) header() else if (!directory) androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 18.dp))
        val separator = HQColors.separator
        val card = SettingsColors.card
        val cuts = remember { ArrayList<Float>() }
        Layout(
            content = { CompositionLocalProvider(LocalInGroup provides true) { content() } },
            modifier = (if (directory) Modifier.fillMaxWidth() else Modifier.padding(horizontal = 16.dp)
                .fillMaxWidth().clip(RoundedCornerShape(CARD_CORNER)).background(card))
                .drawBehind {
                    val start = dividerStart.toPx()
                    cuts.forEach { y -> drawLine(separator, Offset(start, y), Offset(size.width - 16.dp.toPx(), y), strokeWidth = 0.5.dp.toPx()) }
                },
        ) { measurables, constraints ->
            val loose = constraints.copy(minHeight = 0)
            val placeables = measurables.map { it.measure(loose) }
            val height = placeables.sumOf { it.height }
            layout(constraints.maxWidth, height) {
                cuts.clear()
                var y = 0
                val shown = placeables.filter { it.height > 0 }
                placeables.forEach { p ->
                    p.place(0, y)
                    y += p.height
                    if (p.height > 0 && p !== shown.last()) cuts += y.toFloat()
                }
            }
        }
        if (footer != null) SectionFooter(footer)
    }
}

/** A card of free content (a stage, a text block) with the group's inset and corners. */
@Composable
fun SettingsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(CARD_CORNER)).background(SettingsColors.card),
        content = content,
    )
}

/** A line of secondary words under the bar or between groups. */
@Composable
fun PageNote(text: String, modifier: Modifier = Modifier, color: Color? = null) {
    Text(text, style = HQType.footnote, color = color ?: HQColors.label2, modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 6.dp))
}

/** Taps that follow Settings › Sounds & Haptics › Haptics (spec 3x-settings §1): off, nothing buzzes. */
object Haptics {
    private fun vibrator(context: Context): Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private fun play(context: Context, effect: Int) {
        if (!AppPrefs.get(context).haptics.value) return
        if (Build.VERSION.SDK_INT < 29) return
        runCatching { vibrator(context)?.vibrate(VibrationEffect.createPredefined(effect)) }
    }

    fun selection(context: Context) = play(context, VibrationEffect.EFFECT_TICK)
    fun success(context: Context) = play(context, VibrationEffect.EFFECT_CLICK)
    fun error(context: Context) = play(context, VibrationEffect.EFFECT_DOUBLE_CLICK)
    fun warning(context: Context) = play(context, VibrationEffect.EFFECT_HEAVY_CLICK)
}

/** A glass capsule with words (iOS bar buttons: Cancel, Save, Edit). [prominent] fills it with the tint. */
@Composable
fun BarButton(text: String, enabled: Boolean = true, prominent: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    val base = Modifier.height(40.dp).clip(shape)
    val look = if (prominent && enabled) base.background(HQColors.tint) else base.background(HQColors.fill3)
    androidx.compose.foundation.layout.Box(
        look.clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Text(
            text, style = HQType.headline,
            color = when { !enabled -> HQColors.label3; prominent -> Color.White; else -> HQColors.label },
        )
    }
}

/**
 * A page with words in its bar (Cancel · Title · Save), as iOS's sheets and edit pages have them, over a grouped list.
 * [trailing] null leaves the right side empty.
 */
@Composable
fun SheetPage(
    title: String,
    leading: String,
    onLeading: () -> Unit,
    trailing: String? = null,
    trailingEnabled: Boolean = true,
    onTrailing: () -> Unit = {},
    below: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize().pageColour(SettingsColors.page)) {
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 6.dp).heightIn(min = 48.dp),
        ) {
            androidx.compose.foundation.layout.Box(Modifier.align(androidx.compose.ui.Alignment.CenterStart)) { BarButton(leading, onClick = onLeading) }
            Text(
                title, style = HQType.headline, color = HQColors.label, maxLines = 1,
                modifier = Modifier.align(androidx.compose.ui.Alignment.Center).padding(horizontal = 96.dp),
            )
            if (trailing != null) androidx.compose.foundation.layout.Box(Modifier.align(androidx.compose.ui.Alignment.CenterEnd)) {
                BarButton(trailing, enabled = trailingEnabled, prominent = true, onClick = onTrailing)
            }
        }
        below?.invoke()
        androidx.compose.foundation.lazy.LazyColumn(
            Modifier.fillMaxSize().imePadding(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp), content = content,
        )
    }
}

/** A text field on a card row: [label] above when given, the placeholder in grey while empty. */
@Composable
fun FieldRow(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    label: String? = null,
    singleLine: Boolean = true,
    enabled: Boolean = true,
    minLines: Int = 1,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        if (label != null) Text(label, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(bottom = 4.dp))
        androidx.compose.foundation.layout.Box {
            if (value.isEmpty()) Text(placeholder, style = HQType.body, color = HQColors.label3)
            androidx.compose.foundation.text.BasicTextField(
                value, onChange, enabled = enabled, singleLine = singleLine, minLines = minLines,
                textStyle = HQType.body.copy(color = HQColors.label),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(HQColors.tint),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** The "Couldn’t …" alert (spec 1x-settings §2.3): the reason, Try Again (when it can) and OK. */
@Composable
fun FailureAlert(title: String, message: String, onRetry: (() -> Unit)?, onDismiss: () -> Unit) {
    HQAlert(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            if (onRetry != null) androidx.compose.material3.TextButton(onClick = { onDismiss(); onRetry() }) { Text("Try Again") }
            else androidx.compose.material3.TextButton(onClick = onDismiss) { Text("OK") }
        },
        dismissButton = if (onRetry != null) ({ androidx.compose.material3.TextButton(onClick = onDismiss) { Text("OK") } }) else null,
    )
}

/** A whole-width group of free content laid out with the group's card, for stages and strips. */
fun LazyListScope.card(key: String? = null, header: String? = null, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    item(key = key) {
        Column {
            if (header != null) SectionHeader(header) else androidx.compose.foundation.layout.Spacer(Modifier.height(18.dp))
            SettingsCard(content = content)
            if (footer != null) SectionFooter(footer)
        }
    }
}

/**
 * The settings alert (in place of Material's AlertDialog): iOS 26's alert ([net.sitekings.hermeshq.ui.kit.HQAlertDialog]),
 * a centred rounded plate with the title, the body and its buttons as capsules side by side.
 */
@Composable
fun HQAlert(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    net.sitekings.hermeshq.ui.kit.HQAlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = { AlertCapsule(confirmButton) },
        dismissButton = dismissButton?.let { d -> { AlertCapsule(d) } },
        title = title, text = text,
    )
}

/** A caller's button (a TextButton) set in the alert's grey capsule, as iOS 26 draws an alert's buttons. */
@Composable
private fun AlertCapsule(button: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(50)).background(HQColors.fill3), contentAlignment = Alignment.Center) {
        button()
    }
}
