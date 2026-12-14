package net.sitekings.hermeshq.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.chat.ListContinuation
import net.sitekings.hermeshq.chat.SendMode
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass

/** An opaque, skin-colored plate with a painted highlight, not backdrop blur. */
@Composable
internal fun Modifier.composerCapsule(): Modifier {
    val shape = RoundedCornerShape(28.dp)
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val dark = LocalHQDark.current
    return glass(shape, 6.dp)
        .background(
            Brush.verticalGradient(
                0f to lerp(surface, Color.White, if (dark) 0.075f else 0.24f),
                0.32f to surface,
                0.93f to lerp(surface, Color.Black, if (dark) 0.13f else 0.035f),
                1f to lerp(surface, Color.White, if (dark) 0.065f else 0.24f),
            ),
        )
}

@Composable
internal fun ComposerEntry(
    state: ComposerState, modifier: Modifier, placeholder: String, sendOnEnter: Boolean,
    busy: Boolean, defaultMode: SendMode, onSubmit: (SendMode) -> Unit,
) {
    BasicTextField(
        state.field, { state.field = it },
        modifier = modifier.heightIn(min = 48.dp, max = 148.dp)
            .semantics { contentDescription = "Message" }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || (event.key != Key.Enter && event.key != Key.NumPadEnter)) {
                    return@onPreviewKeyEvent false
                }
                val field = state.field
                // Let the IME handle Return while it is composing a word.
                if (field.composition != null) return@onPreviewKeyEvent false
                val alternate = event.nativeKeyEvent.isCtrlPressed || event.nativeKeyEvent.isMetaPressed
                if (!event.isShiftPressed && (sendOnEnter || alternate)) {
                    if (event.nativeKeyEvent.repeatCount == 0) {
                        val mode = when {
                            !alternate || !busy -> defaultMode
                            defaultMode == SendMode.QUEUE -> SendMode.STEER
                            else -> SendMode.QUEUE
                        }
                        onSubmit(mode)
                    }
                    true
                } else if (!alternate) {
                    // Shift+Enter (or plain Enter with Send on Enter off): continue a list when appropriate.
                    val edit = ListContinuation.newline(field.text, field.selection.start, field.selection.end)
                        ?: return@onPreviewKeyEvent false
                    state.field = TextFieldValue(
                        field.text.replaceRange(edit.start, edit.end, edit.text),
                        TextRange(edit.start + edit.text.length),
                    )
                    true
                } else false
            },
        textStyle = HQType.body.copy(color = HQColors.label),
        cursorBrush = SolidColor(HQColors.tint),
        singleLine = false,
        // The text field scrolls internally after this cap so the caret stays visible.
        maxLines = 5,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = if (sendOnEnter) ImeAction.Send else ImeAction.Default,
        ),
        keyboardActions = KeyboardActions(onSend = { if (sendOnEnter) onSubmit(defaultMode) }),
        decorationBox = { inner ->
            Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), Alignment.CenterStart) {
                if (state.text.isEmpty()) Text(
                    placeholder, modifier = Modifier.clearAndSetSemantics { }, style = HQType.body,
                    color = lerp(HQColors.label2, HQColors.label, 0.45f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                inner()
            }
        },
    )
}

internal enum class ComposerControlTone { Neutral, Primary, Stop }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ComposerControl(
    label: String, tone: ComposerControlTone = ComposerControlTone.Neutral, enabled: Boolean = true,
    onClick: () -> Unit, onLongClick: (() -> Unit)? = null, icon: @Composable (Color) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val surface = colors.surfaceContainerLow
    val plate = when {
        !enabled -> HQColors.fill3.compositeOver(surface)
        tone == ComposerControlTone.Primary -> HQColors.tint
        tone == ComposerControlTone.Stop -> lerp(surface, HQColors.label, 0.87f)
        else -> HQColors.fill3.compositeOver(surface)
    }
    val top = lerp(plate, Color.White, if (tone == ComposerControlTone.Neutral) 0.055f else 0.045f)
    val bottom = lerp(plate, Color.Black, 0.055f)
    val preferredInk = when {
        tone == ComposerControlTone.Primary -> colors.onPrimary
        tone == ComposerControlTone.Stop -> surface
        else -> HQColors.label
    }
    val ink = if (!enabled) HQColors.label2 else composerControlInk(preferredInk, plate)
    Box(
        Modifier.size(48.dp).combinedClickable(
            interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button,
            onClick = onClick, onLongClick = onLongClick,
            onLongClickLabel = if (onLongClick != null) "Send options" else null,
        ).semantics { contentDescription = label },
        Alignment.Center,
    ) {
        // Keep the 40 dp artwork inside a real 48 dp target. Focus and press change paint only, never layout or motion.
        Box(
            Modifier.size(40.dp).clip(CircleShape)
                .background(if (pressed) Brush.verticalGradient(listOf(bottom, plate)) else Brush.verticalGradient(listOf(top, plate, bottom)))
                .border(if (focused) 2.dp else 0.5.dp, if (focused) ink else HQColors.glassEdge, CircleShape),
            Alignment.Center,
        ) { icon(ink) }
    }
}

private fun composerControlInk(preferred: Color, plate: Color): Color {
    val base = plate.luminance()
    fun contrast(color: Color): Float {
        val ink = color.luminance()
        return (maxOf(base, ink) + 0.05f) / (minOf(base, ink) + 0.05f)
    }
    if (contrast(preferred) >= 4.5f) return preferred
    return if (contrast(Color.Black) > contrast(Color.White)) Color.Black else Color.White
}

@Composable
internal fun SendCircle(enabled: Boolean, label: String, onClick: () -> Unit, onLong: (() -> Unit)? = null) {
    ComposerControl(label, ComposerControlTone.Primary, enabled, onClick, onLong) {
        Icon(if (label == "Save") Icons.Rounded.Check else Icons.Rounded.ArrowUpward, null, tint = it, modifier = Modifier.size(22.dp))
    }
}

@Composable
internal fun ComposerModelPill(label: String, onClick: () -> Unit) {
    Box(
        Modifier.widthIn(min = 48.dp, max = 150.dp).defaultMinSize(minHeight = 48.dp)
            .clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Change model", onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        Alignment.Center,
    ) {
        Text(
            label, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clip(CircleShape).background(HQColors.fill3).padding(horizontal = 8.dp, vertical = 8.dp),
        )
    }
}
