package net.sitekings.hermeshq.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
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
    SettingsPage("Appearance", onBack) {
        // [desktoplook2] A skin with one look: the group says so instead of offering a choice that does nothing.
        group("look", header = "Look", footer = skin.onlyModeTag?.let { "${skin.label} has only a ${if (skin.light.rendersDark) "dark" else "light"} look." }) {
            ThemeMode.entries.forEach { m -> RadioRow(m.label, theme == m, enabled = !skin.hasOneLook) { prefs.setThemeMode(m) } }
            NavRow("Theme", skin.label) { open(SettingsRoute.Skins) }
        }
        group("size", header = "Text Size", footer = AppearanceWords.SCALE_NOTE) {
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Segmented("UI Scale", AppearancePrefs.UI_SCALES.map { it.toString() }, AppearancePrefs.UI_SCALES.associate { it.toString() to "$it%" }, scale.toString()) {
                    Haptics.selection(context); looks.setUiScale(it.toInt())
                }
            }
            NavRow("Chat Text Size", size.label) { open(SettingsRoute.ChatTextSize) }
        }
        group("lists", header = "Bots & Sessions", footer = "${AppearanceWords.COMPACT_NOTE} ${AppearanceWords.WORKING_RING_NOTE}") {
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Segmented("Density", ListDensity.entries.map { it.raw }, ListDensity.entries.associate { it.raw to it.label }, density.raw) {
                    Haptics.selection(context); looks.setDensity(ListDensity.from(it))
                }
            }
            NavRow("Chats Under Bots", lineStyle.title) { open(SettingsRoute.ChatsUnderBots) }
            SwitchRow("Working Ring", ring) { looks.setWorkingRing(it) }
        }
        chats.rows(this)
        group("keyboard", footer = "On: the keyboard’s Enter key sends. Off: it starts a new line.") {
            SwitchRow("Send with Enter", enter) { prefs.setSendOnEnter(it) }
        }
        group("app", header = "App") {
            NavRow("Tabs") { open(SettingsRoute.TabOrder) }
            NavRow("App Icon", AppIcons.worn(context).title) { open(SettingsRoute.AppIcon) }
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
    val dark = LocalHQDark.current
    SettingsPage("Theme", onBack) {
        group("skins", footer = "Themes change the app’s colors. Light or Dark still picks which of a theme’s two looks you see.") {
            SkinCatalog.all.forEach { skin ->
                SkinRow(skin, dark, skin.id == picked) { Haptics.selection(context); looks.setSkin(skin.id) }
            }
        }
    }
}

@Composable
private fun SkinRow(skin: Skin, dark: Boolean, selected: Boolean, onClick: () -> Unit) {
    val p = skin.palette(dark)
    Row(
        Modifier.fillMaxWidth().background(SettingsColors.card).clickable(role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics { this.selected = selected; contentDescription = skin.label + (skin.onlyModeTag?.let { ", $it" } ?: "") },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The card's swatch: the page, a card on it, and the accent.
        Box(
            Modifier.size(width = 44.dp, height = 32.dp).clip(RoundedCornerShape(8.dp)).background(Color(p.background))
                .border(0.5.dp, Color(p.border), RoundedCornerShape(8.dp)).padding(5.dp),
        ) {
            Box(Modifier.align(Alignment.TopStart).size(width = 22.dp, height = 8.dp).clip(RoundedCornerShape(3.dp)).background(Color(p.card)))
            Box(Modifier.align(Alignment.BottomStart).size(width = 16.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(Color(p.foreground)))
            Box(Modifier.align(Alignment.BottomEnd).size(10.dp).clip(CircleShape).background(Color(p.brand)))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(skin.label, style = HQType.body, color = HQColors.label)
                skin.onlyModeTag?.let { Text("  $it", style = HQType.footnote, color = HQColors.label2) }
            }
            Text(skin.description, style = HQType.footnote, color = HQColors.label2)
        }
        if (selected) Icon(Icons.Rounded.Check, null, tint = HQColors.tintText, modifier = Modifier.padding(start = 8.dp).size(22.dp))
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
