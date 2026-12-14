package net.sitekings.hermeshq.voice

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

// The voices GPT-Live and Grok Live speak with, and where each bot keeps its choice (upstream HermesKit/Voice/
// LiveVoices.swift). Both read the voice from the bot's own config.yaml when a conversation starts:
// `voice.gpt_live.voice` (default marin) and `voice.grok_live.voice` (default eve). Every voice has a short recorded
// sample in the app (res/raw/voice_<engine>_<id>.m4a, "Hi, I'm <name>. This is how I'll sound when we talk.").

/** One live voice: what config.yaml holds (lower case), its name, and a few words on how it sounds. */
data class LiveVoice(val id: String, val name: String, val feel: String)

/** One bot's voice as its own config.yaml has it written; [voice] null: none written. */
data class BotLiveVoice(val id: String, val name: String, val voice: String?)

object LiveVoices {
    fun key(engine: TalkEngine): String? = when (engine) {
        TalkEngine.GPT_LIVE -> "voice.gpt_live.voice"
        TalkEngine.GROK_LIVE -> "voice.grok_live.voice"
        TalkEngine.STANDARD -> null
    }

    fun defaultVoice(engine: TalkEngine): String = when (engine) {
        TalkEngine.GPT_LIVE -> "marin"
        TalkEngine.GROK_LIVE -> "eve"
        TalkEngine.STANDARD -> ""
    }

    /** In the order the list shows them: higher voices first. */
    fun voices(engine: TalkEngine): List<LiveVoice> = when (engine) {
        TalkEngine.GPT_LIVE -> gptLive
        TalkEngine.GROK_LIVE -> grokLive
        TalkEngine.STANDARD -> emptyList()
    }

    private val gptLive = listOf(
        LiveVoice("delta", "Delta", "Higher"),
        LiveVoice("bossa", "Bossa", "Higher"),
        LiveVoice("quartz", "Quartz", "Higher"),
        LiveVoice("marin", "Marin", "Higher"),
        LiveVoice("willow", "Willow", "Middle"),
        LiveVoice("gleam", "Gleam", "Middle"),
        LiveVoice("cedar", "Cedar", "Lower"),
        LiveVoice("beacon", "Beacon", "Lower"),
        LiveVoice("cinder", "Cinder", "Lower"),
        LiveVoice("stone", "Stone", "Lower"),
        LiveVoice("vesper", "Vesper", "Lower"),
        LiveVoice("tempo", "Tempo", "Lower"),
        LiveVoice("ripple", "Ripple", "Deep"),
        LiveVoice("meridian", "Meridian", "Deep"),
    )

    private val grokLive = listOf(
        LiveVoice("ara", "Ara", "Higher · warm, friendly"),
        LiveVoice("eve", "Eve", "Higher · energetic, upbeat"),
        LiveVoice("sal", "Sal", "Middle · smooth, balanced"),
        LiveVoice("leo", "Leo", "Lower"),
        LiveVoice("rex", "Rex", "Lower · confident, clear"),
    )

    private fun at(config: JsonElement?, key: String): JsonElement? {
        var v = config
        for (k in key.split('.')) v = (v as? JsonObject)?.get(k) ?: return null
        return v
    }

    /** The voice a bot's config names, else the engine's default. A voice the list does not know is kept as written. */
    fun current(engine: TalkEngine, config: JsonElement?): String {
        val key = key(engine) ?: return ""
        return normalized(at(config, key).jsonString, engine)
    }

    fun normalized(raw: String?, engine: TalkEngine): String {
        val text = raw.orEmpty().trim()
        return if (text.isEmpty()) defaultVoice(engine) else text.lowercase()
    }

    fun name(id: String, engine: TalkEngine): String =
        voices(engine).firstOrNull { it.id == id }?.name ?: id.replaceFirstChar { it.uppercase() }

    /** `PUT /api/config` deep-merges objects, so only the one voice changes. */
    fun patch(engine: TalkEngine, voice: String): JsonObject? = when (engine) {
        TalkEngine.GPT_LIVE -> buildJsonObject { putJsonObject("voice") { putJsonObject("gpt_live") { put("voice", voice) } } }
        TalkEngine.GROK_LIVE -> buildJsonObject { putJsonObject("voice") { putJsonObject("grok_live") { put("voice", voice) } } }
        TalkEngine.STANDARD -> null
    }

    /** The bundled sample's resource name (res/raw has no dashes). */
    fun sampleName(engine: TalkEngine, id: String): String = "voice_${engine.raw.replace('-', '_')}_$id"

    /** The voice a bot's own config names (lower case); null when it names none. */
    fun written(engine: TalkEngine, config: JsonElement?): String? {
        val key = key(engine) ?: return null
        return at(config, key).jsonString?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()
    }

    /** The engine Talk would start with for a bot: this device's choice, else the bot's own `voice.voice_chat_mode`. */
    fun engine(chosen: TalkEngine?, config: JsonElement?): TalkEngine = chosen ?: TalkEngine.fromMode(at(config, "voice.voice_chat_mode").jsonString)

    /** The bots a pick for all bots would take a voice of their own away from. */
    fun ownVoices(shared: String, picking: String, bots: List<BotLiveVoice>): List<BotLiveVoice> =
        bots.filter { bot -> bot.voice != null && bot.voice != shared && bot.voice != picking }

    /** The question's second line: who would lose a voice. Three names at most, then a count. */
    fun ownVoicesMessage(bots: List<BotLiveVoice>, engine: TalkEngine): String {
        val named = bots.take(3).map { "${it.name} (${name(it.voice.orEmpty(), engine)})" }
        val rest = bots.size - named.size
        val items = named + if (rest > 0) listOf("$rest more") else emptyList()
        val list = when (items.size) {
            0 -> ""
            1 -> items[0]
            2 -> "${items[0]} and ${items[1]}"
            else -> items.dropLast(1).joinToString(", ") + ", and " + items.last()
        }
        return if (bots.size == 1) "$list has a voice of its own." else "$list have voices of their own."
    }

    fun keepOwnTitle(count: Int): String = if (count == 1) "Keep Its Own Voice" else "Keep Their Own Voices"

    /** Settings' footer under the list. */
    /** Bot Info › Settings › Voice, under a bot's own live voices. */
    fun botFooter(bot: String): String = "Heard the next time you talk with $bot. Your other bots keep their voices."

    /** Bot Info's row for a bot Talk would use Standard with: its voice is its Text to Speech voice. */
    const val STANDARD_VALUE = "Text to Speech"

    /**
     * Bot Info's Voice row: the voice's name with the engine Talk would start with here (this phone's choice, else the
     * bot's own mode), or [STANDARD_VALUE]. Null until the bot's settings are read.
     */
    fun botValue(chosen: TalkEngine?, config: JsonElement?): String? {
        if (config == null) return null
        val engine = engine(chosen, config)
        return if (engine.isLive) name(current(engine, config), engine) else STANDARD_VALUE
    }

    const val SHARED_FOOTER = "Heard the next time you talk. A bot can have a voice of its own: Bot Info › Settings › Voice."
}
