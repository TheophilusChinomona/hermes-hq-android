package net.sitekings.hermeshq.ui.chat.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

// [shopping] [travel] [proactive-deck] What the product, order, flight, hotel and deck cards share beyond CardKit: the
// big filled button, the quiet "done" line, follow-up chips, a price with its struck list price, and the page sheet.

internal val GREEN = Color(0xFF34C759)

/** The page's main button, filled in the tint (or [color]); outlined and quiet when not [filled]. */
@Composable
internal fun BigButton(title: String, filled: Boolean = true, enabled: Boolean = true, color: Color? = null, leading: ImageVector? = null, onClick: () -> Unit) {
    val fill = color ?: HQColors.tint
    val ink = if (filled) Color.White else HQColors.tintText
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(CircleShape)
            .background(if (!enabled) HQColors.fill else if (filled) fill else HQColors.tint.copy(alpha = 0.12f))
            .tap(enabled = enabled, onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let { Icon(it, null, tint = if (enabled) ink else HQColors.label3, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
        Text(title, style = HQType.headline, color = if (enabled) ink else HQColors.label3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The quiet line that stands where a button was once you asked ("Asked to buy", "Booking Requested"). */
@Composable
internal fun DoneLine(words: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.CheckCircle, null, tint = HQColors.tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(words, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2)
    }
}

/** A card's follow-up chips: suggestions that go out as your message when tapped. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FollowUpChips(chips: List<String>, onTap: (String) -> Unit) {
    if (chips.isEmpty()) return
    FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 4.dp).widthIn(max = 560.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        chips.forEach { c ->
            Text(c, style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = HQColors.tintText, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.heightIn(min = 32.dp).clip(CircleShape).background(HQColors.tint.copy(alpha = 0.10f)).tap { onTap(c) }
                    .padding(horizontal = 12.dp, vertical = 6.dp))
        }
    }
}

/** "$129.99  $159.99" with the old price struck; empty without a price. */
@Composable
internal fun priceWords(price: String?, was: String?, strong: SpanStyle = SpanStyle(fontWeight = FontWeight.SemiBold, color = HQColors.label)): AnnotatedString {
    val quiet = HQColors.label2
    return buildAnnotatedString {
        price?.let { withStyle(strong) { append(it) } }
        was?.let {
            if (price != null) append(" ")
            withStyle(SpanStyle(color = quiet, textDecoration = TextDecoration.LineThrough)) { append(it) }
        }
    }
}

/** A section's small caps label on a page ("WHY IT FITS"). */
@Composable
internal fun PageSection(title: String, color: Color = HQColors.label2) {
    Text(title.uppercase(), style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = color, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp, start = 4.dp))
}

/** A grouped block of lines on a page. */
@Composable
internal fun PageBlock(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(HQColors.fill3).padding(horizontal = 14.dp, vertical = 6.dp), content = content)
}

/** "Colour   Navy": a label and its value on one line of a page block. */
@Composable
internal fun PageRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Text(label, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.weight(0.4f))
        Text(value, style = HQType.subheadline, color = HQColors.label, modifier = Modifier.weight(0.6f))
    }
}

/** Reasons it fits (a green check) and things to note (an orange warning). */
@Composable
internal fun ReasonLines(why: List<String>, caution: List<String>) {
    why.forEach { Bullet(it, Icons.Rounded.CheckCircle, GREEN) }
    caution.forEach { Bullet(it, Icons.Rounded.Warning, HQColors.orange) }
}

@Composable
private fun Bullet(words: String, icon: ImageVector, tint: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Icon(icon, null, tint = tint, modifier = Modifier.padding(top = 2.dp).size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(words, style = HQType.subheadline, color = HQColors.label)
    }
}

/** A card's page: a sheet holding a scrolling column. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun CardPage(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    HQSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).navigationBarsPadding().padding(bottom = 18.dp), content = content)
    }
}

/** A small word on the photo's corner (a badge, the stock). */
@Composable
internal fun PhotoPill(words: String, quiet: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.clip(CircleShape).background(if (quiet) Color(0xCC1C1C1E) else HQColors.tint).padding(horizontal = 8.dp, vertical = 3.dp)) {
        Text(words, style = HQType.caption2, color = Color.White, maxLines = 1)
    }
}

/** [proactive-deck] A screen reader is on: timed pills stay until the next action (the iPhone's VoiceOver check). */
object CardA11y {
    fun screenReader(context: android.content.Context): Boolean =
        (context.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager)?.isTouchExplorationEnabled == true
}
