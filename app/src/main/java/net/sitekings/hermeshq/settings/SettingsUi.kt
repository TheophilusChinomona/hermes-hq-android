package net.sitekings.hermeshq.settings

import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.sitekings.hermeshq.ui.LocalChatColors
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.pageColour

/** A settings page: a top bar with Back (small title, as iOS pushed pages), then a grouped list. */
@Composable
internal fun DirectoryPage(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalDirectory provides true) {
        SettingsPage(title, onBack, actions, content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPage(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}, content: LazyListScope.() -> Unit) {
    // The iOS page header: a round glass Back, the title centred, any actions on the right.
    Column(if (LocalDirectory.current) Modifier.fillMaxSize().pageColour(SettingsColors.page) else Modifier.fillMaxSize().background(SettingsColors.page)) {
        Box(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 4.dp).heightIn(min = 48.dp)) {
            Box(Modifier.align(Alignment.CenterStart)) {
                net.sitekings.hermeshq.ui.kit.GlassCircleButton(
                    androidx.compose.material.icons.Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", onClick = onBack,
                )
            }
            Text(
                title, style = net.sitekings.hermeshq.ui.kit.HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 60.dp),
            )
            Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) { actions() }
        }
        LazyColumn(
            Modifier.fillMaxSize().imePadding(), state = rememberLazyListState(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = net.sitekings.hermeshq.ui.TabBarClearance), content = content,
        )
    }
}

@Composable
fun SectionHeader(text: String) {
    // iOS 26 grouped lists: the header in sentence case, semibold and grey, over the card's inset.
    Text(
        text, style = HQType.headline, color = HQColors.label2,
        modifier = if (LocalDirectory.current) Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            else Modifier.fillMaxWidth().padding(start = 36.dp, end = 32.dp, top = 22.dp, bottom = 8.dp),
    )
}

@Composable
fun SectionFooter(text: String) {
    Text(
        text, style = HQType.footnote, color = HQColors.label2,
        modifier = if (LocalDirectory.current) Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            else Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 6.dp, bottom = 4.dp),
    )
}

/** A row's leading picture: a glyph on a coloured rounded tile (iOS Settings), or a plain tinted glyph. */
data class RowIcon(val icon: ImageVector, val tile: Color? = null)

@Composable
internal fun RowIconView(icon: RowIcon) {
    if (icon.tile != null) {
        Box(Modifier.size(29.dp).clip(RoundedCornerShape(7.dp)).background(icon.tile), Alignment.Center) {
            Icon(icon.icon, null, tint = Color.White, modifier = Modifier.size(19.dp))
        }
    } else {
        Box(Modifier.size(29.dp), Alignment.Center) { Icon(icon.icon, null, tint = HQColors.tint, modifier = Modifier.size(22.dp)) }
    }
    Spacer(Modifier.width(14.dp))
}

/** Outside a [SettingsGroup] a row draws its own inset card strip and divider. */
@Composable
private fun Modifier.rowFrame(): Modifier =
    if (LocalInGroup.current) this else this.padding(horizontal = 16.dp).background(SettingsColors.card)

@Composable
internal fun RowDivider() {
    if (!LocalInGroup.current) HorizontalDivider(Modifier.padding(start = 32.dp, end = 16.dp), thickness = 0.5.dp, color = HQColors.separator)
}

/** A row that opens a page or a picker: title, optional help, and its value. */
@Composable
fun NavRow(
    title: String, value: String? = null, help: String? = null, enabled: Boolean = true, icon: RowIcon? = null,
    valueColor: Color? = null, chevron: Boolean = true, badge: Int? = null, onClick: () -> Unit,
) {
    val directory = LocalDirectory.current
    Row(
        Modifier.fillMaxWidth().rowFrame().heightIn(min = if (directory) 55.dp else 44.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { RowIconView(it) }
        Column(Modifier.weight(1f)) {
            Text(title, style = if (LocalDirectory.current) HQType.subheadline else HQType.body, color = if (enabled) HQColors.label else HQColors.label3,
                maxLines = if (value != null && !directory) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
            help?.let { Text(it, style = HQType.footnote, color = HQColors.label2) }
        }
        value?.let {
            Spacer(Modifier.width(if (directory) 8.dp else 16.dp))
            Text(it, style = if (directory) HQType.footnote else HQType.body, color = valueColor ?: HQColors.label2,
                maxLines = if (directory) 2 else 1, overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.widthIn(max = if (directory) 136.dp else 180.dp))
        }
        if (badge != null && badge > 0) {
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(24.dp).clip(androidx.compose.foundation.shape.CircleShape).background(HQColors.badge), Alignment.Center) {
                Text(badge.toString(), style = HQType.subheadline, color = Color.White)
            }
        }
        if (chevron) Icon(
            androidx.compose.material.icons.Icons.Rounded.ChevronRight, null,
            tint = HQColors.label3, modifier = Modifier.padding(start = 4.dp).size(22.dp),
        )
    }
    RowDivider()
}

@Composable
fun SwitchRow(title: String, checked: Boolean, help: String? = null, enabled: Boolean = true, icon: RowIcon? = null, onChange: (Boolean) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Row(
        Modifier.fillMaxWidth().rowFrame().heightIn(min = 44.dp)
            .clickable(enabled = enabled, role = Role.Switch) { Haptics.selection(context); onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { RowIconView(it) }
        Column(Modifier.weight(1f)) {
            Text(title, style = if (LocalDirectory.current) HQType.subheadline else HQType.body, color = if (enabled) HQColors.label else HQColors.label3)
            help?.let { Text(it, style = HQType.footnote, color = HQColors.label2) }
        }
        Spacer(Modifier.width(16.dp))
        net.sitekings.hermeshq.ui.kit.HQSwitch(checked, null)
    }
    RowDivider()
}

/** A plain label and value (read only). */
@Composable
fun InfoRow(title: String, value: String, icon: RowIcon? = null) {
    Row(Modifier.fillMaxWidth().rowFrame().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        icon?.let { RowIconView(it) }
        Text(title, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        Text(value, style = HQType.body, color = HQColors.label2, textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
    RowDivider()
}

/** A tinted (or red) action row, centred or leading, as iOS's button rows. */
@Composable
fun ActionRow(title: String, destructive: Boolean = false, enabled: Boolean = true, icon: RowIcon? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().rowFrame().heightIn(min = 44.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { RowIconView(it) }
        Text(
            title, style = HQType.body,
            modifier = if (LocalDirectory.current && destructive) Modifier.fillMaxWidth() else Modifier,
            textAlign = if (LocalDirectory.current && destructive) androidx.compose.ui.text.style.TextAlign.Center else null,
            color = when { !enabled -> HQColors.label3; destructive -> HQColors.red; else -> HQColors.tint },
        )
    }
    RowDivider()
}

/** A radio row inside a page (a choice made in place): iOS's title with a tinted checkmark on the chosen row. */
@Composable
fun RadioRow(title: String, selected: Boolean, help: String? = null, enabled: Boolean = true, icon: RowIcon? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = if (icon == null) 10.dp else 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { RowIconView(it) }
        Column(Modifier.weight(1f)) {
            Text(title, style = if (LocalDirectory.current) HQType.subheadline else HQType.body, color = if (enabled) HQColors.label else HQColors.label3)
            help?.let { Text(it, style = HQType.footnote, color = HQColors.label2) }
        }
        if (selected) Icon(
            androidx.compose.material.icons.Icons.Rounded.Check, null, tint = if (enabled) HQColors.tint else HQColors.label3,
            modifier = Modifier.padding(start = 8.dp).size(22.dp),
        )
    }
}

/** A save or load that failed: the words, Try Again, and Dismiss. */
@Composable
fun FailureCard(text: String, onRetry: (() -> Unit)?, onDismiss: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.errorContainer).padding(12.dp),
    ) {
        Text(text, fontSize = 14.sp, color = MaterialTheme.colorScheme.onErrorContainer)
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            onDismiss?.let { TextButton(onClick = it) { Text("OK") } }
            onRetry?.let { TextButton(onClick = it) { Text("Try Again") } }
        }
    }
}

@Composable
fun LoadingRow() {
    Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { net.sitekings.hermeshq.ui.kit.ActivitySpinner() }
}

/** Pick one of [options] (value to label, with an optional second line). */
@Composable
fun ChoiceDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String?,
    lines: Map<String, String> = emptyMap(),
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    HQAlert(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { (value, label) ->
                    net.sitekings.hermeshq.ui.kit.HQMenuItem(label, checked = value == selected, subtitle = lines[value]) { onPick(value) }
                }
                extra?.let { Box(Modifier.padding(top = 8.dp)) { it() } }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Edit one value in a dialog. [secret] masks the field and the typed value is never shown again after Save.
 * [validate] returns why the text can't be saved, or null.
 */
@Composable
fun TextEditDialog(
    title: String,
    initial: String,
    help: String? = null,
    placeholder: String? = null,
    numeric: Boolean = false,
    multiline: Boolean = false,
    secret: Boolean = false,
    saveLabel: String = "Save",
    validate: (String) -> String? = { null },
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    var text by remember { mutableStateOf(initial) }
    val problem = validate(text)
    HQAlert(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                help?.let { Text(it, fontSize = 14.sp, color = LocalChatColors.current.secondaryText, modifier = Modifier.padding(bottom = 8.dp)) }
                net.sitekings.hermeshq.ui.kit.HQField(
                    value = text, onValueChange = { text = it }, singleLine = !multiline,
                    minLines = if (multiline) 4 else 1, maxLines = if (multiline) 12 else 1,
                    placeholder = placeholder?.let { { Text(it) } },
                    isError = problem != null && text.isNotEmpty(),
                    supportingText = problem?.takeIf { text.isNotEmpty() }?.let { { Text(it) } },
                    visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = when { secret -> KeyboardType.Password; numeric -> KeyboardType.Decimal; else -> KeyboardType.Text },
                        autoCorrectEnabled = !secret,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                extra?.invoke()
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }, enabled = problem == null) { Text(saveLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Yes/no before something that's hard to undo. */
@Composable
fun ConfirmDialog(title: String, message: String, action: String, destructive: Boolean = false, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    HQAlert(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(action, color = if (destructive) LocalChatColors.current.danger else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
