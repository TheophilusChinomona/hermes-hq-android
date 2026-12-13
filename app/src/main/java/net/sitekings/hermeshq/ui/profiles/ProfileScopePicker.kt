package net.sitekings.hermeshq.ui.profiles

import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.UnfoldMore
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

/** One choice in [ProfileScopePicker]: a profile id, the name shown, its head. */
data class ScopeChoice(val profile: String, val name: String, val head: Head)

/**
 * The bot a settings page edits (iOS `MoreBotPicker` inside `SettingsBotScope`): a card row "Bot" with the chosen
 * bot's head and name; tapping lists every bot, default first. Put it at the top of a gateway settings page and
 * scope that page's config reads and writes to [selection] (the gateway's `?profile=` for anything but `default`).
 * Switching never retargets a write already out: the page flushes the old profile's pending edits first.
 */
@Composable
fun ProfileScopePicker(model: AppModel, selection: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier, title: String = "Bot") {
    val roster by model.roster.collectAsState()
    ProfileScopePicker(scopeChoices(roster.bots), selection, onSelect, modifier, title)
}

/** The bots as picker choices: the default profile first, then by name. */
fun scopeChoices(bots: List<Bot>): List<ScopeChoice> =
    bots.filter { !it.meta.hidden || it.isDefault }
        .sortedWith(compareBy<Bot>({ !it.isDefault }, { it.name.lowercase() }))
        .map { ScopeChoice(it.profile, it.name, Head.forBot(it)) }
        .ifEmpty { listOf(ScopeChoice("default", "Hermes", Head.default("default"))) }

/** The `?profile=` a scoped settings call sends: none for the default profile (iOS `SettingsBotScope.apiProfile`). */
fun scopeQuery(profile: String): String? = profile.takeIf { it.isNotBlank() && it != "default" }

@Composable
fun ProfileScopePicker(choices: List<ScopeChoice>, selection: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier, title: String = "Bot") {
    var open by remember { mutableStateOf(false) }
    val chosen = choices.firstOrNull { it.profile == selection } ?: ScopeChoice(selection, net.sitekings.hermeshq.model.RosterRules.readableProfile(selection), Head.default(selection))
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).background(ProfileColors.card)
                .tap { open = true }.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
            Box {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HeadView(chosen.head, 24.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(chosen.name, style = HQType.body, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
                    Icon(Icons.Rounded.UnfoldMore, null, tint = HQColors.label3, modifier = Modifier.size(18.dp))
                }
                HQMenu(open, onDismissRequest = { open = false }) {
                    choices.forEach { c ->
                        HQMenuItem(c.name, leading = { HeadView(c.head, 24.dp) }, checked = c.profile == selection) {
                            open = false; if (c.profile != selection) onSelect(c.profile)
                        }
                    }
                }
            }
        }
    }
}
