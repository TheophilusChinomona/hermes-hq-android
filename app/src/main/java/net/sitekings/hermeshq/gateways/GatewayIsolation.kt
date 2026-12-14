package net.sitekings.hermeshq.gateways

import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.Head

/**
 * [all-gateways] What a row from another gateway may draw. The app's photo and face stores are the gateway in use's,
 * keyed by profile name alone, so another gateway's "default" must never pick up this one's photo or face state.
 */
object GatewayIsolation {
    /** The bot's own head record (from its own gateway's roster), never a photo looked up by profile name. */
    fun head(bot: Bot): Head = Head.forBot(bot).copy(photo = null)
}
