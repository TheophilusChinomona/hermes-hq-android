package net.sitekings.hermeshq.ui.chat.cards

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.sitekings.hermeshq.chat.cards.CardGlyph
import net.sitekings.hermeshq.chat.cards.DraftCards
import net.sitekings.hermeshq.settings.SettingsColors
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

// [cards] What the Ask, Draft and Alert cards share: the one flat card surface with a hairline edge (the iPhone's
// `decisionCard`), the app's tile, the quiet one-line fold, the small word pills and the thread sheet.

internal val CARD_SHAPE = RoundedCornerShape(18.dp)

/** The card: one flat surface on the readable rail, a hairline edge, no shadow. */
@Composable
internal fun CardSurface(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.padding(horizontal = 10.dp, vertical = 4.dp).widthIn(max = 560.dp).fillMaxWidth()
            .clip(CARD_SHAPE).background(SettingsColors.card).border(0.5.dp, HQColors.separator, CARD_SHAPE).then(modifier),
        content = content,
    )
}

@Composable
internal fun CardDivider() { Box(Modifier.fillMaxWidth().height(0.5.dp).background(HQColors.separator)) }

/** A known app's tile colour (the iPhone draws the app's own icon here); nil keeps the plain mark. */
internal fun brandColor(app: String): Color? {
    val a = DraftCards.split(app).first.lowercase()
    return when {
        a.contains("slack") -> Color(0xFF4A154B)
        a.contains("gmail") -> Color(0xFFD93025)
        a.contains("outlook") || a.contains("teams") -> Color(0xFF0F6CBD)
        a.contains("github") -> Color(0xFF24292F)
        a.contains("gitlab") -> Color(0xFFE24329)
        a.contains("linear") -> Color(0xFF5E6AD2)
        a.contains("jira") -> Color(0xFF0C66E4)
        a.contains("google calendar") || a == "calendar" -> Color(0xFF1A73E8)
        a.contains("zoom") -> Color(0xFF0B5CFF)
        a.contains("discord") -> Color(0xFF5865F2)
        a.contains("telegram") -> Color(0xFF229ED9)
        a.contains("whatsapp") -> Color(0xFF25D366)
        a.contains("sentry") -> Color(0xFF362D59)
        a.contains("pagerduty") -> Color(0xFF06AC38)
        a.contains("stripe") -> Color(0xFF635BFF)
        a.contains("notion") -> Color(0xFF191919)
        a.contains("figma") -> Color(0xFFA259FF)
        a.contains("messages") || a.contains("imessage") || a.contains("sms") -> Color(0xFF34C759)
        else -> null
    }
}

/** The app's tile: a rounded square in its colour with its first letter. */
@Composable
internal fun BrandTile(app: String, size: Dp) {
    val color = brandColor(app) ?: return
    val name = DraftCards.split(app).first
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.24f)).background(color).semantics { contentDescription = name }, Alignment.Center) {
        Text(name.take(1).uppercase(), color = Color.White, fontSize = (size.value * 0.52f).sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

internal fun glyphIcon(g: CardGlyph): ImageVector = when (g) {
    CardGlyph.MAIL -> Icons.Outlined.Email
    CardGlyph.CHAT -> Icons.AutoMirrored.Outlined.Chat
    CardGlyph.QUESTION -> Icons.AutoMirrored.Outlined.HelpOutline
    CardGlyph.PENCIL -> Icons.Outlined.Edit
}

/** The app's tile, else the kind's quiet mark. */
@Composable
internal fun SourceMark(app: String, glyph: CardGlyph, size: Dp) {
    if (brandColor(app) != null) BrandTile(app, size)
    else Icon(glyphIcon(glyph), null, tint = HQColors.label2, modifier = Modifier.size(size))
}

/**
 * [calm-chat] The quiet one-line disclosure of a card the chat moved past (a revised or unsent draft, an unanswered
 * ask): its mark, one line, a chevron. Tapping opens it.
 */
@Composable
internal fun QuietFold(mark: @Composable () -> Unit, label: AnnotatedString, open: Boolean, spoken: String, onToggle: () -> Unit) {
    Row(
        Modifier.padding(horizontal = 12.dp, vertical = 3.dp).clip(CircleShape).background(HQColors.fill3.copy(alpha = 0.5f))
            .tap(onClick = onToggle).padding(horizontal = 10.dp, vertical = 6.dp).semantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp), Alignment.Center) { mark() }
        Spacer(Modifier.width(7.dp))
        Text(label, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(6.dp))
        Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = HQColors.label3, modifier = Modifier.size(16.dp))
    }
}

/** A word on a small soft pill (the alert card's actions); [tinted] for the one that acts. */
@Composable
internal fun WordPill(title: String, tinted: Boolean, enabled: Boolean = true, leading: ImageVector? = null, trailing: ImageVector? = null, onClick: () -> Unit) {
    val color = if (!enabled) HQColors.label3 else if (tinted) HQColors.tintText else HQColors.label2
    Row(
        Modifier.heightIn(min = 32.dp).clip(CircleShape).background(if (tinted && enabled) HQColors.tint.copy(alpha = 0.12f) else HQColors.fill3)
            .tap(enabled = enabled, onClick = onClick).padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.let { Icon(it, null, tint = color, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)) }
        Text(title, style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = color, maxLines = 1)
        trailing?.let { Spacer(Modifier.width(3.dp)); Icon(it, null, tint = color, modifier = Modifier.size(13.dp)) }
    }
}

/** A text button in the card's tint ("Show All", "More", "Show Conversation (3)"). */
@Composable
internal fun TintWord(title: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(title, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tintText,
        modifier = modifier.clip(CircleShape).tap(onClick = onClick).padding(horizontal = 4.dp, vertical = 6.dp))
}

/** The earlier messages a draft or an alert answers, whole, in a sheet; the newest last. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun CardThreadSheet(title: String, messages: List<DraftCards.Message>, onDismiss: () -> Unit) {
    HQSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(title, style = HQType.headline, color = HQColors.label, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp))
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState(Int.MAX_VALUE))) {
                messages.forEach { m ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(14.dp)).background(HQColors.fill3).padding(12.dp)) {
                        val head = listOf(m.from, m.`when`).filter { it.isNotEmpty() }.joinToString(" · ")
                        if (head.isNotEmpty()) Text(head, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.padding(bottom = 4.dp))
                        SelectionContainer { Text(m.text, style = HQType.subheadline, color = HQColors.label) }
                    }
                }
            }
        }
    }
}
