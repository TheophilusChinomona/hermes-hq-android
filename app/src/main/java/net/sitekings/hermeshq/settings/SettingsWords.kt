package net.sitekings.hermeshq.settings

/** Settings' sentences that depend on names (upstream `HermesKit/Settings/SettingsWords.swift`). */
object SettingsWords {
    const val chatSwitchHint = "A chat can still switch its own model."
    /** Android keeps each bot's own settings under Settings › Bots (iOS: Bot Info › Brain). */
    const val otherBotsHint = "Other bots keep their own in Settings › Bots."

    fun possessive(name: String): String = if (name.lastOrNull()?.let { it == 's' || it == 'S' } == true) "$name’" else "$name’s"

    /** "Applies to Hermes only." Blank: the default profile's bot, unnamed. */
    fun appliesOnly(bot: String?): String = "Applies to ${named(bot) ?: "the default bot"} only."

    /** Settings › Model's section header: whose default model it is. */
    fun mainModelHeader(defaultBot: String?): String = named(defaultBot)?.let { "${possessive(it)} Default Model" } ?: "Default Profile’s Model"

    fun mainModelFooter(defaultBot: String?, otherBots: Boolean): String =
        appliesOnly(defaultBot) + (if (otherBots) " $otherBotsHint" else "") + " $chatSwitchHint"

    fun mainDefaultsFooter(defaultBot: String?): String =
        "How hard the model thinks before answering, and the faster (pricier) service tier where the provider offers one. " +
            "${appliesOnly(defaultBot)} A chat can still change its own."

    fun botModelScope(bot: String, isDefault: Boolean): String {
        val only = appliesOnly(bot)
        return if (isDefault) "${only.dropLast(1)}, the same as Settings › Model. $chatSwitchHint" else "$only $chatSwitchHint"
    }

    fun botModelFailureTitle(bot: String): String = "Couldn’t Change ${possessive(bot)} Model"

    /** The gateway card's status line pieces joined with " · " (spec 1x-settings §3.3). */
    fun accountLine(state: String, bots: Int, version: String?): String =
        listOfNotNull(state, if (bots > 0) "$bots ${if (bots == 1) "Bot" else "Bots"}" else null, version?.let { "Hermes $it" })
            .joinToString(" · ")

    private fun named(name: String?): String? = name?.trim()?.takeIf { it.isNotEmpty() }
}
