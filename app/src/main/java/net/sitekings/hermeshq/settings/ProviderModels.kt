package net.sitekings.hermeshq.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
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

    fun name(id: String): String = ModelNames.builtInName(id)

    /** A model's name on its provider's page: the one given in HQ (Rename Model), else the usual. */
    fun name(state: ProviderPrefs.State, provider: String, id: String): String =
        state.modelName(provider, id)?.let { ModelNames.spacesInsteadOfDashes(it) } ?: name(id)

    /** The models a search shows: by id or by name, case aside. */
    fun filter(models: List<String>, query: String, nameOf: (String) -> String = ::name): List<String> {
        val words = query.trim().lowercase()
        if (words.isEmpty()) return models
        return models.filter { it.lowercase().contains(words) || nameOf(it).lowercase().contains(words) }
    }

    /** The line under a model's name: its own id when the name differs, and "Added by you" for one typed in. */
    fun note(id: String, shownName: String = name(id), added: Boolean = false): String? =
        listOfNotNull(id.takeIf { shownName != it }, "Added by you".takeIf { added }).joinToString(" · ").ifEmpty { null }

    const val NONE_SAVED = "No models saved yet. Use Test Connection below, or Add Model…"

    fun footer(shown: List<String>, query: String, off: Boolean): String = when {
        query.isNotBlank() && shown.isEmpty() -> noMatch(query.trim())
        off -> FOOTER_OFF
        else -> FOOTER
    }
}

internal fun LazyListScope.providerModels(
    providerId: String, models: List<String>, state: ProviderPrefs.State, prefs: ProviderPrefs,
    query: String,
    /** Tapping a model's name opens Rename Model; null keeps the whole row a switch. */
    onRename: ((String) -> Unit)? = null,
    /** The Add Model… row under the list; null leaves it out. */
    onAdd: (() -> Unit)? = null,
    /** Your own endpoint with no models yet says so in its own words. */
    ownEndpoint: Boolean = false,
    onQuery: (String) -> Unit,
) {
    val off = state.isOff(providerId)
    val nameOf = { id: String -> ProviderModelList.name(state, providerId, id) }
    val shown = ProviderModelList.filter(models, query, nameOf)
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
            Text(if (ownEndpoint) ProviderModelList.NONE_SAVED else ProviderModelList.NONE_LISTED, style = HQType.body, color = HQColors.label2, modifier = Modifier.padding(16.dp))
        }
        shown.forEach { id ->
            val hidden = state.isHidden(providerId, id)
            val shownName = nameOf(id)
            val note = ProviderModelList.note(id, shownName, added = id in state.extraModels(providerId))
            Box(Modifier.alpha(if (off) 0.5f else 1f).testTag("provider-model.$id")) {
                if (onRename == null) {
                    SwitchRow(shownName, !hidden, help = note, enabled = !off) { on ->
                        prefs.setHidden(providerId, listOf(id), hide = !on)
                    }
                } else {
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(
                            Modifier.weight(1f).clickable(enabled = !off, role = Role.Button) { onRename(id) }
                                .semantics { contentDescription = shownName; onClick(label = "Renames it") { false } }
                                .testTag("provider-model.rename.$id"),
                        ) {
                            Text(shownName, style = HQType.body, color = if (hidden || off) HQColors.label2 else HQColors.label)
                            note?.let { Text(it, style = HQType.footnote, color = HQColors.label2) }
                        }
                        Spacer(Modifier.width(16.dp))
                        Box(Modifier.testTag("provider-model.show.$id")) {
                            net.sitekings.hermeshq.ui.kit.HQSwitch(!hidden, if (off) null else { on -> prefs.setHidden(providerId, listOf(id), hide = !on) })
                        }
                    }
                    RowDivider()
                }
            }
        }
        if (onAdd != null && !off) Box(Modifier.testTag("provider-models.add")) { ActionRow("Add Model…", onClick = onAdd) }
    }
}
