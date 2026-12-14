package net.sitekings.hermeshq.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.chat.ModelNames
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/**
 * [visible-models] A provider page's Models (upstream `ProviderPageView.modelsSection`): each model the provider lists
 * with a Show switch, Show All and Hide All on the heading's line, a search past twelve models. What is hidden is
 * `ProviderPrefs`' hidden list, out of every model menu and synced as Hermes Desktop's `visible-models`.
 */
object ProviderModelList {
    const val SEARCH_AFTER = 12
    const val FOOTER = "A model a bot is using still shows in model menus."
    const val FOOTER_OFF = "None of these show while the provider is off. Switch it on above to choose which do."
    const val NONE_LISTED = "Hermes lists no models for this provider yet."
    fun noMatch(query: String) = "No model matches “$query”."

    fun name(id: String): String = ModelNames.displayName(id)

    /** The models a search shows: by id or by name, case aside. */
    fun filter(models: List<String>, query: String): List<String> {
        val words = query.trim().lowercase()
        if (words.isEmpty()) return models
        return models.filter { it.lowercase().contains(words) || name(it).lowercase().contains(words) }
    }

    /** The line under a model's name: its own id when the name differs. */
    fun note(id: String): String? = id.takeIf { name(it) != it }

    fun footer(shown: List<String>, query: String, off: Boolean): String = when {
        query.isNotBlank() && shown.isEmpty() -> noMatch(query.trim())
        off -> FOOTER_OFF
        else -> FOOTER
    }
}

internal fun LazyListScope.providerModels(
    providerId: String, models: List<String>, state: ProviderPrefs.State, prefs: ProviderPrefs,
    query: String, onQuery: (String) -> Unit,
) {
    val off = state.isOff(providerId)
    val shown = ProviderModelList.filter(models, query)
    val anyHidden = models.any { state.isHidden(providerId, it) }
    val anyShown = models.any { !state.isHidden(providerId, it) }
    groupWithHeader(
        "models", footer = if (models.isEmpty()) null else ProviderModelList.footer(shown, query, off),
        headerContent = {
            Row(
                Modifier.fillMaxWidth().padding(start = 36.dp, end = 20.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Models", style = HQType.headline, color = HQColors.label2, modifier = Modifier.weight(1f).padding(top = 10.dp, bottom = 8.dp))
                if (models.size > 1 && !off) {
                    TextButton(onClick = { prefs.setHidden(providerId, models, hide = false) }, enabled = anyHidden,
                        modifier = Modifier.testTag("provider-models.show-all")) {
                        Text("Show All", style = HQType.subheadline, color = if (anyHidden) HQColors.tint else HQColors.label3)
                    }
                    TextButton(onClick = { prefs.setHidden(providerId, models, hide = true) }, enabled = anyShown,
                        modifier = Modifier.testTag("provider-models.hide-all")) {
                        Text("Hide All", style = HQType.subheadline, color = if (anyShown) HQColors.tint else HQColors.label3)
                    }
                }
            }
        },
    ) {
        if (models.size > ProviderModelList.SEARCH_AFTER) {
            Box(Modifier.padding(vertical = 4.dp)) { net.sitekings.hermeshq.ui.SearchField(query, onQuery, "Search Models") }
        }
        if (models.isEmpty()) {
            Text(ProviderModelList.NONE_LISTED, style = HQType.body, color = HQColors.label2, modifier = Modifier.padding(16.dp))
        }
        shown.forEach { id ->
            val hidden = state.isHidden(providerId, id)
            Box(Modifier.alpha(if (off) 0.5f else 1f).testTag("provider-model.$id")) {
                SwitchRow(ProviderModelList.name(id), !hidden, help = ProviderModelList.note(id), enabled = !off) { on ->
                    prefs.setHidden(providerId, listOf(id), hide = !on)
                }
            }
        }
    }
}
