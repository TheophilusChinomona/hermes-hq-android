package net.sitekings.hermeshq.settings.bots

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.settings.BotMessageColour
import net.sitekings.hermeshq.settings.ChatLookPrefs
import net.sitekings.hermeshq.settings.ChoiceDialog
import net.sitekings.hermeshq.settings.HexColourDialog
import net.sitekings.hermeshq.settings.MessageColour
import net.sitekings.hermeshq.settings.MessageColourPreset
import net.sitekings.hermeshq.settings.NavRow
import net.sitekings.hermeshq.settings.group

/** Bot Info › Settings › Colour (upstream `BotMessageColour`): your messages' colour in this bot's chat, on this phone. */
internal fun LazyListScope.botColourGroup(account: String?, bot: Bot) {
    if (account == null) return
    group("colour", footer = "Your messages take this color in ${bot.name}’s chat. Chat Bubbles keeps the color set in Appearance › Chat Bubbles. Only on this device.") {
        BotColourRow(account, bot)
    }
}

/** The words for a bot's choice. */
internal fun botColourTitle(choice: BotMessageColour.Choice): String = when (choice) {
    BotMessageColour.Choice.App -> "Chat Bubbles"
    BotMessageColour.Choice.Face -> "Bot’s Face"
    is BotMessageColour.Choice.Colour -> choice.colour.title
}

@Composable
private fun BotColourRow(account: String, bot: Bot) {
    val look = ChatLookPrefs.get(LocalContext.current)
    val tick by look.botColoursChanged.collectAsState()
    val choice = remember(tick, account, bot.profile) { look.botColour(account, bot.profile) }
    var picking by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    NavRow("Color", botColourTitle(choice)) { picking = true }
    if (picking) {
        val options = listOf("" to "Chat Bubbles", "face" to "Bot’s Face") + MessageColourPreset.entries.map { it.raw to it.label } + ("custom" to "Custom…")
        ChoiceDialog(
            "Color", options, if (choice is BotMessageColour.Choice.Colour && choice.colour is MessageColour.Custom) "custom" else choice.stored ?: "",
            onPick = { v ->
                picking = false
                when (v) {
                    "custom" -> custom = true
                    else -> look.setBotColour(account, bot.profile, BotMessageColour.Choice.from(v.ifEmpty { null }))
                }
            },
            onDismiss = { picking = false },
        )
    }
    if (custom) HexColourDialog(
        ((choice as? BotMessageColour.Choice.Colour)?.colour as? MessageColour.Custom)?.rgb,
        onSave = { look.setBotColour(account, bot.profile, BotMessageColour.Choice.Colour(MessageColour.Custom(it))); custom = false },
    ) { custom = false }
}
