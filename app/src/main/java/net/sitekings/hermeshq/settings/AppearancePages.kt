package net.sitekings.hermeshq.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DensitySmall
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PanoramaFishEye
import androidx.compose.material.icons.rounded.SubdirectoryArrowRight
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.model.SessionRow
import net.sitekings.hermeshq.settings.bots.Segmented
import net.sitekings.hermeshq.ui.BotChatsStyleGlyph
import net.sitekings.hermeshq.ui.BotChatsMoreRow
import net.sitekings.hermeshq.ui.BotChatRow
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.Skin
import net.sitekings.hermeshq.ui.SkinCatalog
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/** The words Appearance's rows and footers share (upstream AppearancePage, ThemeSettingsView, SettingsSearch). */
internal object AppearanceWords {
    const val SCALE_NOTE = "Makes text, faces and rows larger or smaller, on top of the font size set in Android Settings."
    const val COMPACT_NOTE = "Compact fits more on the Bots and Sessions pages: smaller faces, shorter rows and one line of preview."
    const val WORKING_RING_NOTE = "Working Ring is the moving line around a bot or chat while it works. Off, its working dots and “Working…” still show."
    const val RESET_MESSAGE = "Resets the theme, Light or Dark, UI Scale, Chat Text Size, density and the Working Ring."
    const val RESET_FOOTER = "These settings stay on this phone."
    const val CHATS_UNDER_NOTE = "How the line beside each bot's chats looks on the Bots page. To show chats under your bots, open Bots, tap Filter, then Chats Under Bots."
}

/**
 * Settings › Appearance (upstream `AppearancePage`, regrouped by what each setting changes): Look (Light or Dark,
 * Theme), Text Size (UI Scale, Chat Text Size), Bots & Sessions (Density, Chats Under Bots, Working Ring), Keyboard,
 * App (Tabs, App Icon), then Reset Appearance….
 */
@Composable
internal fun AppearancePage(open: (SettingsRoute) -> Unit = {}, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = AppPrefs.get(context)
    val looks = AppearancePrefs.get(context)
    val theme by prefs.themeMode.collectAsState()
    val size by prefs.chatTextSize.collectAsState()
    val enter by prefs.sendOnEnter.collectAsState()
    val skinId by looks.skin.collectAsState()
    val scale by looks.uiScale.collectAsState()
    val density by looks.density.collectAsState()
    val lineStyle by looks.chatsUnderStyle.collectAsState()
    val ring by looks.workingRing.collectAsState()
    val skin = SkinCatalog.resolved(skinId)
    var confirmReset by remember { mutableStateOf(false) }
    val chats = rememberChatsAppearanceUi(open)
    val chatLook = ChatLookPrefs.get(context)
    val plain by chatLook.plainReplies.collectAsState()
    DirectoryPage("Appearance", onBack) {
        // [desktoplook2] A skin with one look: the group says so instead of offering a choice that does nothing.
        group("look", header = "Look", footer = skin.onlyModeTag?.let { "${skin.label} has only a ${if (skin.light.rendersDark) "dark" else "light"} look." }) {
            ReplyPreviews(plain, chatLook::setPlainReplies)
            val icon = RowIcon(Icons.Rounded.Contrast, Tiles.blue)
            if (skin.hasOneLook) {
                InfoRow("Light or Dark", if (skin.light.rendersDark) "Dark" else "Light", icon)
            } else {
                AppearanceOptions("Light or Dark", icon) {
                    Segmented(null, ThemeMode.entries.map { it.raw }, ThemeMode.entries.associate { it.raw to it.label }, theme.raw) {
                        prefs.setThemeMode(ThemeMode.from(it))
                    }
                }
            }
            NavRow("Theme", skin.label, icon = RowIcon(Icons.Rounded.Palette, Tiles.purple)) { open(SettingsRoute.Skins) }
        }
        group("size", header = "Text Size", footer = AppearanceWords.SCALE_NOTE) {
            AppearanceOptions("UI Scale", RowIcon(Icons.Rounded.TextFields, Tiles.blue)) {
                ScaleOptions(scale) {
                    Haptics.selection(context); looks.setUiScale(it)
                }
            }
            NavRow("Chat Text Size", size.label, icon = RowIcon(Icons.Rounded.FormatSize, Tiles.blue)) { open(SettingsRoute.ChatTextSize) }
        }
        chats.rows(this)
        group("lists", header = "Bots & Sessions", dividerStart = ICON_DIVIDER, footer = "${AppearanceWords.COMPACT_NOTE} ${AppearanceWords.WORKING_RING_NOTE}") {
            AppearanceOptions("Density", RowIcon(Icons.Rounded.DensitySmall, Tiles.teal)) {
                Segmented(null, ListDensity.entries.map { it.raw }, ListDensity.entries.associate { it.raw to it.label }, density.raw) {
                    Haptics.selection(context); looks.setDensity(ListDensity.from(it))
                }
            }
            NavRow("Chats Under Bots", lineStyle.title, icon = RowIcon(Icons.Rounded.SubdirectoryArrowRight, Tiles.orange)) { open(SettingsRoute.ChatsUnderBots) }
            SwitchRow("Working Ring", ring, icon = RowIcon(Icons.Rounded.PanoramaFishEye, Tiles.orange)) { looks.setWorkingRing(it) }
        }
        group("keyboard", footer = "On: the keyboard’s Enter key sends. Off: it starts a new line.") {
            SwitchRow("Send with Enter", enter, icon = RowIcon(Icons.Rounded.Keyboard, Tiles.gray)) { prefs.setSendOnEnter(it) }
        }
        group("app", header = "App", dividerStart = ICON_DIVIDER) {
            NavRow("Tabs", icon = RowIcon(Icons.Rounded.Tab, Tiles.teal)) { open(SettingsRoute.TabOrder) }
            NavRow("App Icon", AppIcons.worn(context).title, icon = RowIcon(Icons.Rounded.Apps, Tiles.indigo)) { open(SettingsRoute.AppIcon) }
        }
        group("reset", footer = AppearanceWords.RESET_FOOTER) {
            ActionRow("Reset Appearance…", destructive = true) { confirmReset = true }
        }
    }
    chats.dialogs()
    if (confirmReset) ConfirmDialog(
        title = "Reset Appearance?", message = AppearanceWords.RESET_MESSAGE, action = "Reset Appearance", destructive = true,
        onConfirm = { confirmReset = false; Haptics.selection(context); resetAppearance(prefs, looks) }, onDismiss = { confirmReset = false },
    )
}

@Composable
private fun AppearanceOptions(title: String, icon: RowIcon, options: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            RowIconView(icon)
            Text(title, style = HQType.subheadline, color = HQColors.label)
        }
        options()
    }
}

/** Keep every percentage legible even when the current scale shrinks the available width. */
@Composable
private fun ScaleOptions(scale: Int, onPick: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        val presets = AppearancePrefs.UI_SCALES
        val cell = (44 * LocalDensity.current.fontScale + 16).dp
        val count = ((maxWidth - 4.dp) / cell).toInt().coerceIn(1, presets.size)
        Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
            for (row in presets.chunked(count)) {
                net.sitekings.hermeshq.ui.kit.HQSegments(row.map { "$it%" }, row.indexOf(scale),
                    { onPick(row[it]) }, Modifier.fillMaxWidth())
            }
        }
    }
}

/** A visual shortcut to the existing Reply Bubbles option. */
@Composable
private fun ReplyPreviews(plain: Boolean, onPick: (Boolean) -> Unit) {
    val tint = HQColors.tint
    val shape = RoundedCornerShape(13.dp)
    Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
        for (isPlain in listOf(false, true)) {
            val active = plain == isPlain
            Column(Modifier.weight(1f).clip(shape).background(SettingsColors.page)
                .border(if (active) 2.dp else 1.dp, if (active) tint else HQColors.separator, shape)
                .selectable(active, role = Role.RadioButton) { onPick(isPlain) }.padding(8.dp)) {
                Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(13.dp).background(tint, RoundedCornerShape(5.dp)))
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.fillMaxWidth(0.82f).background(if (isPlain) Color.Transparent else HQColors.fill3, RoundedCornerShape(7.dp)).padding(6.dp)) {
                        Box(Modifier.fillMaxWidth(0.9f).height(3.dp).background(HQColors.label2, CircleShape))
                        Spacer(Modifier.height(4.dp))
                        Box(Modifier.fillMaxWidth(0.6f).height(3.dp).background(HQColors.label3, CircleShape))
                    }
                }
                Box(Modifier.align(Alignment.End).fillMaxWidth(0.54f).height(17.dp).background(tint, CircleShape), Alignment.Center) {
                    Box(Modifier.fillMaxWidth(0.6f).height(3.dp).background(Color.White, CircleShape))
                }
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (isPlain) "Plain" else "Bubbles", style = HQType.subheadline, color = HQColors.label, modifier = Modifier.weight(1f))
                    if (active) Icon(Icons.Rounded.Check, null, tint = tint, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** Reset Appearance… (upstream `Theme.resetAppearance`): every look setting here back to its default. */
internal fun resetAppearance(prefs: AppPrefs, looks: AppearancePrefs) {
    looks.resetAppearance()
    prefs.setThemeMode(ThemeMode.SYSTEM)
    prefs.setChatTextSize(ChatTextSize.DEFAULT)
}

/** Appearance › Chat Text Size: the chat's own text, on top of UI Scale. */
@Composable
internal fun ChatTextSizePage(onBack: () -> Unit) {
    val prefs = AppPrefs.get(LocalContext.current)
    val size by prefs.chatTextSize.collectAsState()
    SettingsPage("Chat Text Size", onBack) {
        group("size", footer = "The size of messages in chats, on top of UI Scale.") {
            ChatTextSize.entries.forEach { s -> RadioRow(s.label, size == s) { prefs.setChatTextSize(s) } }
        }
    }
}

/**
 * Appearance › Theme (upstream `ThemeSettingsView`'s skin cards): every skin, each with a swatch of its page and accent
 * in the mode on show, its name and line. The pick paints the whole app at once.
 */
@Composable
internal fun SkinsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val looks = AppearancePrefs.get(context)
    val picked by looks.skin.collectAsState()
    DirectoryPage("Theme", onBack) {
        SkinCatalog.all.groupBy { it.onlyModeTag ?: "Light & Dark" }.forEach { (title, skins) ->
            item(key = title) {
                Column(Modifier.directoryPanel().selectableGroup()) {
                    Text(title.uppercase(), style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(6.dp))
                    for (pair in skins.chunked(2)) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).height(androidx.compose.foundation.layout.IntrinsicSize.Min),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                            for (skin in pair) {
                                SkinCard(skin, skin.id == picked, Modifier.weight(1f).fillMaxHeight()) {
                                    Haptics.selection(context)
                                    looks.setSkin(skin.id)
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SkinCard(skin: Skin, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.clip(shape).background(SettingsColors.card)
        .border(if (selected) 2.dp else 1.dp, if (selected) HQColors.tint else HQColors.separator, shape)
        .selectable(selected, role = Role.RadioButton, onClick = onClick).padding(11.dp)) {
        Row(Modifier.fillMaxWidth().height(62.dp).clip(RoundedCornerShape(10.dp))) {
            for (p in listOfNotNull(skin.light, skin.dark)) {
                Column(Modifier.weight(1f).fillMaxHeight().background(Color(p.background)).padding(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(Color(p.brand), RoundedCornerShape(4.dp)), Alignment.Center) {
                            Text("••", color = Color(p.background), style = HQType.caption2, maxLines = 1)
                        }
                        Spacer(Modifier.width(4.dp))
                        Column(Modifier.weight(1f).background(Color(p.card), RoundedCornerShape(6.dp)).padding(6.dp)) {
                            Box(Modifier.fillMaxWidth().height(3.dp).background(Color(p.foreground), CircleShape))
                            Spacer(Modifier.height(4.dp))
                            Box(Modifier.fillMaxWidth(0.65f).height(3.dp).background(Color(p.mutedForeground), CircleShape))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.align(Alignment.End).fillMaxWidth(0.54f).height(16.dp).background(Color(p.brand), CircleShape), Alignment.Center) {
                        Box(Modifier.fillMaxWidth(0.6f).height(3.dp).background(Color(p.background), CircleShape))
                    }
                }
            }
        }
        Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(skin.label, style = HQType.subheadline, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                color = HQColors.label, modifier = Modifier.weight(1f))
            if (selected) Icon(Icons.Rounded.Check, null, tint = HQColors.tintText, modifier = Modifier.size(16.dp))
        }
        Text(skin.description, style = HQType.footnote, color = HQColors.label2)
    }
}

/**
 * Appearance › Chats Under Bots (upstream `BotChatsStyleSettingsView`): a preview of a bot's chats drawn in the line's
 * style, then the nine styles, each with its little picture.
 */
@Composable
internal fun ChatsUnderBotsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val looks = AppearancePrefs.get(context)
    val style by looks.chatsUnderStyle.collectAsState()
    val density by looks.density.collectAsState()
    val tint = HQColors.tint
    val now = System.currentTimeMillis() / 1000.0
    val samples = remember {
        listOf(
            ChatsUnderSample.row("p1", "Draft the weekly newsletter", now - 3600, unread = true),
            ChatsUnderSample.row("p2", "Review release notes", now - 4 * 3600),
            ChatsUnderSample.row("p3", "Plan next week", now - 26 * 3600),
        )
    }
    SettingsPage("Chats Under Bots", onBack) {
        group("preview", header = "Preview") {
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics { contentDescription = "Preview of ${style.title}" }) {
                samples.forEachIndexed { i, r -> BotChatRow(r, showPin = false, density = density, style = style, tint = tint, first = i == 0, last = false) {} }
                BotChatsMoreRow(3, density, style, tint) {}
            }
        }
        group("style", header = "Style", footer = AppearanceWords.CHATS_UNDER_NOTE) {
            BotChatsStyle.entries.forEach { option ->
                val on = option == style
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.RadioButton) { if (!on) { Haptics.selection(context); looks.setChatsUnderStyle(option) } }
                        .heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 8.dp).semantics { selected = on },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BotChatsStyleGlyph(option, HQColors.tintText, Modifier.size(width = 28.dp, height = 28.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(option.title, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                    if (on) Icon(Icons.Rounded.Check, null, tint = HQColors.tintText, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

/** Made-up chats for the style page's preview. */
internal object ChatsUnderSample {
    fun row(id: String, title: String, at: Double, unread: Boolean = false): SessionRow =
        SessionRow(
            id = id, title = title, preview = null, source = "desktop", profile = "preview", startedAt = at, lastActive = at, messageCount = 2,
            model = null, pinned = false, unread = unread, archived = false, slice = "",
        )
}
