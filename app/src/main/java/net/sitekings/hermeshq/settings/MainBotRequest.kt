package net.sitekings.hermeshq.settings

import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.chat.SentTitles
import net.sitekings.hermeshq.model.Bot
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.more.MoreWire

/**
 * A request for the gateway's main bot, sent in its Bot Chat from outside the chat (upstream App/Presence/
 * MainBotRequest.swift; the web's askToInstall): "Ask <main> to Restart Hermes" and "Ask <main> to Install It". The
 * request goes out at once when the bot is free, or waits in the chat's queue behind the reply that is running; then
 * the chat opens on top of what is showing. Nothing is typed into the field for the person to send, and the same
 * request asked twice is sent once.
 */
object MainBotRequest {
    class Failure(message: String) : Exception(message)

    val noMainBot get() = "Couldn’t find the main bot on ${MoreWire.hostPhrase}. Open Bots and try again."
    const val COULD_NOT_OPEN = "Couldn’t open the bot’s chat. Try again."
    const val COULD_NOT_SEND = "Couldn’t send the request to the bot. Try again."

    /** The gateway's main bot (the default profile), or the words for why there is none. */
    fun mainBot(bots: List<Bot>): Bot = bots.firstOrNull { it.profile == "default" } ?: throw Failure(noMainBot)

    enum class Step { ALREADY_QUEUED, SEND }

    /** Nothing to do when the same request already waits in the chat (asked twice). */
    fun step(queued: List<String>, text: String): Step = if (text.trim() in queued.map { it.trim() }) Step.ALREADY_QUEUED else Step.SEND

    /** Whether this gateway can be asked: not Hermes Cloud (no terminal tools to restart with), and a main bot is there. */
    fun canAsk(model: AppModel): Boolean {
        val url = model.connection?.http?.account?.url ?: return false
        return !net.sitekings.hermeshq.cloud.CloudCopy.isCloud(url) && model.roster.value.bots.any { it.profile == "default" }
    }

    /** The main bot's name, for the buttons ("Your Main Bot" while it is unknown). */
    fun mainBotName(model: AppModel): String = model.roster.value.bots.firstOrNull { it.profile == "default" }?.name ?: "Your Main Bot"

    /** What the bubble and the queue row say for Watch Browser's requests (upstream QUEUE_TITLE). */
    const val BROWSER_TITLE = "Install the HQ browser add-on on this Hermes."
    const val BROWSER_UPDATE_TITLE = "Update the HQ browser add-on on this Hermes."

    /** "Restart Hermes so <page> opens in Hermes HQ." (upstream `PluginPageRestart.title`). */
    fun restartTitle(page: String): String = "Restart Hermes so $page opens in $APP."

    /** The browser requests' titles, known from launch so a request sent before keeps its title (upstream AppModel+Presence). */
    fun noteStandingTitles() {
        SentTitles.note(net.sitekings.hermeshq.browser.BrowserAddOn.request(update = false), BROWSER_TITLE)
        SentTitles.note(net.sitekings.hermeshq.browser.BrowserAddOn.request(update = true), BROWSER_UPDATE_TITLE)
    }

    /** The title for a Watch Browser request: install or update. */
    fun browserTitle(prompt: String): String =
        if (prompt == net.sitekings.hermeshq.browser.BrowserAddOn.request(update = true)) BROWSER_UPDATE_TITLE else BROWSER_TITLE

    /**
     * Sends [text] to the main bot's Bot Chat (queued behind a running reply) and opens that chat; the bubble and the
     * queue row show [title], the stored row keeps the whole request. Throws [Failure] with the words to show.
     */
    suspend fun queue(model: AppModel, text: String, title: String) {
        val bot = mainBot(model.roster.value.bots)
        val accountKey = model.connection?.http?.account?.key ?: throw Failure(COULD_NOT_OPEN)
        val id = try { model.botChatId(bot) } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            throw Failure(COULD_NOT_OPEN)
        }
        val chat = try { model.chat(id, bot.profile, bot.name) } catch (e: IllegalStateException) { throw Failure(COULD_NOT_SEND) }
        if (step(chat.queuedPrompts, text) == Step.SEND) {
            SentTitles.note(text, title)
            chat.send(text, display = title)
        }
        model.pendingBot.value = AppModel.PendingBot(accountKey, bot.profile)
    }

    /**
     * Watch Browser's "Ask <main> to Install It": the request goes out from [scope] once the viewer has closed; a
     * failure then shows as the app's notice (the viewer is gone, so there is no button to say it under).
     */
    fun browserAsk(model: AppModel, scope: kotlinx.coroutines.CoroutineScope): net.sitekings.hermeshq.browser.BrowserAsk {
        val url = model.connection?.http?.account?.url
        return net.sitekings.hermeshq.browser.BrowserAsk(
            helper = mainBotName(model).takeIf { it != "Your Main Bot" } ?: "Hermes",
            cloud = url != null && net.sitekings.hermeshq.cloud.CloudCopy.isCloud(url),
            problem = { if (model.roster.value.bots.none { it.profile == "default" }) noMainBot else null },
        ) { prompt ->
            scope.launch {
                try { queue(model, prompt, browserTitle(prompt)) } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    model.linkNotice.value = (e as? Failure)?.message ?: COULD_NOT_SEND
                }
            }
        }
    }

    /** "Please restart Hermes so the <plugin> plugin's page (<label>) works…" (upstream `PluginPageRestart.prompt`). */
    fun restartPrompt(label: String, plugin: String, bot: String): String = """
        Please restart Hermes so the $plugin plugin's page ($label) works in $APP. It's installed and on for $bot, but the server hasn't loaded its routes yet: /api/plugins/$plugin/ answers 404. Do it yourself with your terminal tools; ask me only for what you can't do.

        Hermes loads a plugin's web routes only when its web server starts, so restart the server $APP connects to (hermes dashboard or hermes serve). Find how it runs first (whether a launchd, systemd or other service manages it), then restart it the same way, keeping its arguments and profile. Restarting ends this chat's connection for a moment, so tell me before you do it, and schedule the restart in the background to start about 15 seconds after your reply, so it survives this chat (for example nohup sh -c 'sleep 15; <restart command>' >/dev/null 2>&1 &). It must run exactly once: never schedule it with launchctl submit, a LaunchAgent, cron, a systemd timer or anything else that starts it again, because a restart that repeats keeps Hermes down and locks me out. Don't restart anything else.

        When you're done, tell me in a sentence what you did.
    """.trimIndent()

    const val APP = "Hermes HQ"
    /** "Ask <main> to Install It" in Watch Browser and Browser Use Cloud (upstream `BrowserSetupPrompt.text`). */
    val browserInstall: String get() = net.sitekings.hermeshq.browser.BrowserAddOn.request(update = false)
}
