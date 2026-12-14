package net.sitekings.hermeshq.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.models.ModelCatalogCache
import net.sitekings.hermeshq.models.ModelEntry
import net.sitekings.hermeshq.models.ModelMenus
import net.sitekings.hermeshq.models.ModelPrefs
import net.sitekings.hermeshq.settings.ProviderOption
import net.sitekings.hermeshq.settings.ProviderPrefs
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQMenuHeader
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQSubmenu

/** What a chat's menus offer from the account's stores: its favourites and recents, and whether its model is starred. */
data class MenuModels(val favorites: List<ModelEntry>, val recents: List<ModelEntry>, val currentStarred: Boolean)

/**
 * The chat's starred and recent models (upstream `ModelMenuContext.input`): resolved against this bot's catalog when
 * one was read in this app run (read once here when it wasn't), else from the stars' keys as the last read left them,
 * or none with Favorites Wait for Models on.
 */
@Composable
fun rememberMenuModels(chat: ChatSession): MenuModels {
    val context = LocalContext.current
    val state by chat.state.collectAsState()
    val prefs = remember(chat.accountKey) { ModelPrefs.get(context, chat.accountKey) }
    val version by prefs.version.collectAsState()
    val chosen by ProviderPrefs.get(context, chat.accountKey).state.collectAsState()
    var raw by remember(chat) { mutableStateOf(ModelCatalogCache.cached(chat.accountKey, chat.profile)) }
    LaunchedEffect(chat) {
        if (raw != null) return@LaunchedEffect
        runCatching { ProviderOption.list(chat.modelOptions()) }.onSuccess { read ->
            ModelCatalogCache.store(chat.accountKey, chat.profile, read)
            ModelMenus.noteCatalog(prefs, chat.profile, read)
            raw = read
        }
    }
    return remember(raw, chosen, version, state.model.model, state.model.provider) {
        val wait = ModelPrefs.waitForModels(context)
        val named = raw?.map { it.copy(name = chosen.name(it.slug, it.name)) }
        val favorites = ModelMenus.favorites(prefs.favorites, named?.let(ModelMenus::choices), prefs.knownProviders(chat.profile), prefs.missingStars(chat.profile), wait)
        val shown = raw?.let { ProviderPrefs.apply(it, chosen, keep = state.model.provider.ifBlank { null }, keepModel = state.model.model) }
        val recents = ModelMenus.recents(prefs.recents, shown?.let(ModelMenus::choices))
        MenuModels(favorites, recents, state.model.model.isNotEmpty() && prefs.isFavorite(state.model.provider, state.model.model))
    }
}

private fun ChatSession.isCurrent(m: ModelEntry): Boolean {
    val s = state.value.model
    return m.id == s.model && (s.provider.isBlank() || s.provider.equals(m.provider, ignoreCase = true))
}

/**
 * The title menu's Favorite Models (upstream `ComposerPlusMenu.favoriteSectionMenu`): six one-tap rows, the rest under
 * More Favorites; nothing offline or with none starred.
 */
/**
 * A one-tap switch from a favourite or recent row: `config.set model` on the chat, an expensive model confirmed first, a
 * failure said in an alert. Returns the pick; draw [ModelSwitchDialogs] beside it.
 */
class ModelSwitcher(private val chat: ChatSession, private val scope: kotlinx.coroutines.CoroutineScope) {
    var confirm by mutableStateOf<Pair<ModelEntry, String>?>(null)
    var failed by mutableStateOf<String?>(null)

    fun pick(m: ModelEntry, confirmed: Boolean = false) {
        if (chat.isCurrent(m)) return
        scope.launch {
            when (val r = chat.switchModel(m.id, m.provider, confirmed)) {
                is ChatSession.SwitchResult.Failed -> failed = r.message
                is ChatSession.SwitchResult.Confirm -> confirm = m to r.message
                ChatSession.SwitchResult.Done -> Unit
            }
        }
    }
}

@Composable
fun rememberModelSwitcher(chat: ChatSession): ModelSwitcher {
    val scope = rememberCoroutineScope()
    return remember(chat) { ModelSwitcher(chat, scope) }
}

@Composable
fun ModelSwitchDialogs(s: ModelSwitcher) {
    s.confirm?.let { (m, message) ->
        HQAlertDialog(
            onDismissRequest = { s.confirm = null },
            title = { Text("Switch to ${net.sitekings.hermeshq.chat.ModelNames.pillLabel(m.id)}?") }, text = { Text(message) },
            confirmButton = { HQAlertButton(onClick = { s.confirm = null; s.pick(m, confirmed = true) }) { Text("Switch") } },
            dismissButton = { HQAlertButton(onClick = { s.confirm = null }) { Text("Cancel") } },
        )
    }
    s.failed?.let {
        HQAlertDialog(onDismissRequest = { s.failed = null }, title = { Text("Couldn’t Switch Models") }, text = { Text(it) },
            confirmButton = { HQAlertButton(onClick = { s.failed = null }) { Text("OK") } })
    }
}

/**
 * The title menu's Favorite Models (upstream `ComposerPlusMenu.favoriteSectionMenu`): six one-tap rows, the rest under
 * More Favorites; nothing offline or with none starred.
 */
@Composable
fun TitleMenuFavorites(chat: ChatSession, offline: Boolean, switcher: ModelSwitcher, onDismiss: () -> Unit) {
    val models = rememberMenuModels(chat)
    if (offline || models.favorites.isEmpty()) return
    val split = ModelMenus.titleFavorites(models.favorites, chat::isCurrent)
    fun pick(m: ModelEntry) { onDismiss(); switcher.pick(m) }
    HQMenuHeader("Favorite Models")
    split.shown.forEach { m -> HQMenuItem(m.name, subtitle = m.providerName ?: m.provider, checked = chat.isCurrent(m)) { pick(m) } }
    if (split.overflow.isNotEmpty()) HQSubmenu("More Favorites", Icons.Rounded.StarBorder) {
        split.overflow.forEach { m -> HQMenuItem(m.name, subtitle = m.providerName ?: m.provider, checked = chat.isCurrent(m)) { pick(m) } }
    }
}

/**
 * Thinking & Controls' Switch Model (upstream `ModelPanelModel`): every favourite (the chat's checked), a row that stars
 * or unstars the chat's model, then recent models that aren't favourites.
 */
@Composable
fun ModelQuickList(chat: ChatSession, onPick: (ModelEntry) -> Unit) {
    val context = LocalContext.current
    val models = rememberMenuModels(chat)
    val state by chat.state.collectAsState()
    val current = state.model.provider to state.model.model
    val (favorites, recents) = ModelMenus.panel(models.favorites, models.recents, current)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(24.dp)).background(HQColors.fill3).padding(vertical = 6.dp)) {
        Text("Favorites", style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 2.dp))
        favorites.forEach { m -> QuickRow(m, chat.isCurrent(m), Icons.Rounded.Star) { onPick(m) } }
        if (state.model.model.isNotEmpty()) {
            val starred = models.currentStarred
            Row(Modifier.fillMaxWidth().clickable { ModelPrefs.get(context, chat.accountKey).toggleFavorite(state.model.provider, state.model.model) }
                .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (starred) Icons.Rounded.Star else Icons.Rounded.StarBorder, null, tint = HQColors.tint, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text(if (starred) "Remove from Favorites" else "Add to Favorites", style = HQType.body, color = HQColors.tintText)
            }
        }
        if (recents.isNotEmpty()) {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).height(0.5.dp).background(HQColors.separator))
            Text("Recent", style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 2.dp))
            recents.forEach { m -> QuickRow(m, false, Icons.Rounded.History) { onPick(m) } }
        }
    }
}

@Composable
private fun QuickRow(m: ModelEntry, current: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = !current, onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(m.name, style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(m.providerName ?: m.provider, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (current) Icon(Icons.Rounded.Check, "Current", tint = HQColors.tint)
    }
}
