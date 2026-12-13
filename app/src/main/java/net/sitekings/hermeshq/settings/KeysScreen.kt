package net.sitekings.hermeshq.settings

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.ui.LocalChatColors

/**
 * Settings › API Keys: the provider and tool keys saved on the gateway (`GET /api/env`). A row says only whether a
 * key is set; a new key is typed into a masked field, sent once with `PUT /api/env`, and never shown again.
 */
@Composable
fun KeysScreen(api: SettingsApi, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var keys by remember { mutableStateOf<List<EnvKey>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<EnvKey?>(null) }
    var removing by remember { mutableStateOf<EnvKey?>(null) }

    fun load() {
        scope.launch {
            loadError = null
            try { keys = api.env() } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                loadError = SettingsApi.errorText(e)
            }
        }
    }
    LaunchedEffect(api) { load() }

    fun change(key: EnvKey, value: String?) {
        busy = true; failure = null
        scope.launch {
            try {
                if (value == null) api.deleteEnv(key.key) else api.setEnv(key.key, value.trim(), providerSetup = key.category == "provider")
                keys = api.env()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                failure = "Couldn’t ${if (value == null) "Remove" else "Save"} ${label(key)}. ${SettingsApi.errorText(e)}"
            } finally { busy = false }
        }
    }

    SettingsPage("API Keys", onBack) {
        failure?.let { item { FailureCard(it, onRetry = null, onDismiss = { failure = null }) } }
        val list = keys
        when {
            list == null && loadError != null -> item { FailureCard("Couldn’t Load Keys. $loadError", onRetry = { load() }) }
            list == null -> item { LoadingRow() }
            else -> {
                listOf(
                    Triple("provider", "Providers", "Keys for the model providers your bots use."),
                    Triple("tool", "Tools", "Keys your bots’ tools use (web search, image generation, voice…)."),
                ).forEach { (category, title, footer) ->
                    val rows = list.filter { it.category == category && it.isPassword }
                    item(key = "h-$category") { SectionHeader(title) }
                    if (rows.isEmpty()) item(key = "e-$category") { SectionFooter("No ${title.lowercase()} keys on this gateway.") }
                    rows.forEach { k ->
                        item(key = k.key) { NavRow(label(k), if (k.isSet) "Set" else "Not Set", help = k.key, enabled = !busy) { editing = k } }
                    }
                    item(key = "f-$category") { SectionFooter(footer) }
                }
            }
        }
    }

    editing?.let { k ->
        TextEditDialog(
            title = label(k), initial = "", secret = true, placeholder = k.key, saveLabel = if (k.isSet) "Replace" else "Add",
            help = "Saved on your gateway. HQ doesn’t keep or show it.",
            validate = { if (it.isBlank()) "Paste the key." else null },
            onSave = { v -> editing = null; change(k, v) }, onDismiss = { editing = null },
            extra = if (k.isSet) {
                { TextButton(onClick = { editing = null; removing = k }) { Text("Remove Key", color = LocalChatColors.current.danger) } }
            } else null,
        )
    }
    removing?.let { k ->
        ConfirmDialog(
            title = "Remove ${label(k)}?",
            message = "Removes ${k.key} from your gateway. Tools that need it stop working until you add it again.",
            action = "Remove Key", destructive = true,
            onConfirm = { removing = null; change(k, null) }, onDismiss = { removing = null },
        )
    }
}

private fun label(k: EnvKey): String = k.description ?: k.key
