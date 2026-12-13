package net.sitekings.hermeshq.settings.bots

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonElement
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.notify.AlertPrefs
import net.sitekings.hermeshq.screen.ScreenKind
import net.sitekings.hermeshq.settings.ConfigPage
import net.sitekings.hermeshq.settings.ConfigPath
import net.sitekings.hermeshq.settings.ConfigRenderer
import net.sitekings.hermeshq.settings.SettingsColors
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What Bot Info opens outside itself (the Bots row menu passes them; the chat's own Bot Info passes none). A tile or row
 * whose action is missing is not shown.
 */
data class BotInfoActions(
    val onTalk: ((Bot) -> Unit)? = null,
    val onMemo: ((Bot) -> Unit)? = null,
    /** "All Chats with <bot>": the Sessions list with this bot's chip picked. */
    val onAllChats: ((Bot) -> Unit)? = null,
)

/** The header's live status line (upstream `BotList.infoStatus`): working, else how long ago it was active. */
object BotInfoStatus {
    enum class Tone { TINT, SECONDARY }

    data class Line(val text: String, val tone: Tone)

    /** [lastActive] in unix seconds (0 or null: never). Offline says so, as nothing else is known then. */
    fun line(
        working: Boolean, lastActive: Double?, online: Boolean, nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(),
    ): Line? {
        if (!online) return Line("Offline", Tone.SECONDARY)
        if (working) return Line("Working…", Tone.TINT)
        val last = lastActive?.takeIf { it > 0 } ?: return null
        val seconds = maxOf(0.0, nowMs / 1000.0 - last)
        return Line(
            when {
                seconds < 60 -> "Active now"
                seconds < 3600 -> "Active ${(seconds / 60).toInt()} min ago"
                seconds < 86_400 -> "Active ${(seconds / 3600).toInt()} hr ago"
                else -> {
                    val days = java.time.temporal.ChronoUnit.DAYS.between(
                        Instant.ofEpochMilli((last * 1000).toLong()).atZone(zone).toLocalDate(), Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate(),
                    )
                    if (days <= 1) "Active yesterday" else "Active $days days ago"
                }
            },
            Tone.SECONDARY,
        )
    }
}

/** Mute Notifications' words (upstream `BotMutes`, `MuteChoice`). The store is [AlertPrefs]' per-bot mutes. */
object BotMuteWords {
    const val SCOPE = "Only on this phone. Approval requests still notify you."

    /** "Off", "Always", "Until 6:30 PM" (within 20 hours), "Until Tue, Oct 6". [until] epoch ms or null. */
    fun value(until: Long?, nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        if (until == null || until <= nowMs) return "Off"
        if (until == AlertPrefs.FOREVER) return "Always"
        val at = Instant.ofEpochMilli(until).atZone(zone)
        val pattern = if (until - nowMs < 20 * 3_600_000L) "h:mm a" else "EEE, MMM d"
        return "Until " + DateTimeFormatter.ofPattern(pattern, locale).format(at)
    }

    /** The choice to check: Off, Always, or none for a timed mute (its end time shows checked above them). */
    fun choice(until: Long?, nowMs: Long = System.currentTimeMillis()): String? = when {
        until == null || until <= nowMs -> "off"
        until == AlertPrefs.FOREVER -> AlertPrefs.MuteChoice.ALWAYS.name
        else -> null
    }
}

/** The header's tiles (upstream `BotInfoTiles.actions`): Talk · Memo · Screen · Mute; an absent feature has no tile. */
object BotInfoTileRules {
    enum class Id { TALK, MEMO, SCREEN, MUTE }

    data class Tile(val id: Id, val label: String, val disabled: Boolean = false, val value: String? = null)

    fun tiles(talk: Boolean, memo: Boolean, screen: Boolean, muted: Boolean, online: Boolean): List<Tile> = buildList {
        if (talk) add(Tile(Id.TALK, "Talk", disabled = !online))
        if (memo) add(Tile(Id.MEMO, "Memo", disabled = !online))
        // Never disabled offline: the Screen explains itself.
        if (screen) add(Tile(Id.SCREEN, "Screen"))
        // The glyph is the state; the label stays the action.
        add(Tile(Id.MUTE, if (muted) "Unmute" else "Mute", value = if (muted) "Muted" else "Not Muted"))
    }
}

/**
 * A bot's own Text to Speech voice (upstream `BotModelPages.openVoice`'s Standard engine page, `VoiceSettingsCatalog`'s
 * speech keys): the provider, then only the selected provider's fields, as the web shows one provider at a time.
 */
object BotVoice {
    val TTS_KEYS = listOf(
        "tts.provider", "tts.edge.voice", "tts.openai.model", "tts.openai.voice", "tts.elevenlabs.voice_id", "tts.elevenlabs.model_id",
        "tts.xai.voice_id", "tts.xai.language", "tts.xai.speed", "tts.minimax.model", "tts.minimax.voice_id", "tts.mistral.model",
        "tts.mistral.voice_id", "tts.gemini.model", "tts.gemini.voice", "tts.neutts.model", "tts.kittentts.model", "tts.kittentts.voice",
        "tts.piper.voice", "tts.deepinfra.model", "tts.deepinfra.voice", "voice.auto_tts",
    )

    fun provider(config: JsonElement?): String? = ConfigPath.get(config, "tts.provider").asStr()?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    /** The keys the page shows now: the provider, the chosen provider's fields, and Read Replies Aloud. */
    fun keys(config: JsonElement?): List<String> {
        val chosen = provider(config)
        return TTS_KEYS.filter { key ->
            val parts = key.split('.')
            parts.size < 3 || parts[0] != "tts" || parts[1] == chosen
        }
    }

    fun page(config: JsonElement?) = ConfigPage("voice.speech", "Voice", keys(config))

    /** The row's value: the chosen voice ("nova · OpenAI"), else the provider, else nil until the config is read. */
    fun value(config: JsonElement?): String? {
        if (config == null) return null
        val chosen = provider(config) ?: return "Default"
        val voice = TTS_KEYS.filter { it.startsWith("tts.$chosen.") && (it.endsWith(".voice") || it.endsWith(".voice_id")) }
            .firstNotNullOfOrNull { ConfigPath.get(config, it).asStr()?.trim()?.takeIf { v -> v.isNotEmpty() } }
        val name = ConfigRenderer.pretty(chosen)
        return if (voice != null) "$voice · $name" else name
    }

    fun footer(bot: String, isDefault: Boolean): String =
        if (isDefault) "How $bot sounds when it reads replies aloud. The same as Settings › Voice on your gateway."
        else "How $bot sounds when it reads replies aloud. Applies to $bot only."
}

/** The tiles under Bot Info's header: equal tiles across the sheet, a glyph over its label, in a card. */
@Composable
internal fun BotInfoTilesRow(tiles: List<BotInfoTileRules.Tile>, screenKind: ScreenKind, muted: Boolean, onTap: (BotInfoTileRules.Id) -> Unit) {
    if (tiles.isEmpty()) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        tiles.forEach { t ->
            val icon: ImageVector = when (t.id) {
                BotInfoTileRules.Id.TALK -> Icons.Rounded.GraphicEq
                BotInfoTileRules.Id.MEMO -> Icons.Rounded.Mic
                BotInfoTileRules.Id.SCREEN -> if (screenKind == ScreenKind.SCREENSHOTS) Icons.Rounded.PhotoLibrary else Icons.Rounded.DesktopWindows
                BotInfoTileRules.Id.MUTE -> if (muted) Icons.Outlined.NotificationsOff else Icons.Outlined.Notifications
            }
            Column(
                Modifier.weight(1f).heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).background(SettingsColors.card)
                    .clickable(enabled = !t.disabled, interactionSource = remember { MutableInteractionSource() },
                        indication = net.sitekings.hermeshq.ui.kit.IosPress(net.sitekings.hermeshq.ui.kit.HQPressColor)) { onTap(t.id) }
                    .alpha(if (t.disabled) 0.35f else 1f).padding(vertical = 10.dp)
                    .semantics { role = Role.Button; t.value?.let { stateDescription = it } },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(icon, null, tint = HQColors.tint, modifier = Modifier.size(22.dp))
                Spacer(Modifier.height(6.dp))
                Text(t.label, style = HQType.footnote.copy(fontWeight = FontWeight.Medium), color = HQColors.tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
