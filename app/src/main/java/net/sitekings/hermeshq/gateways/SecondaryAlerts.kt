package net.sitekings.hermeshq.gateways

import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.net.GatewayEvent
import net.sitekings.hermeshq.notify.ChatTarget
import net.sitekings.hermeshq.notify.NotificationText

// [all-gateways] A reply that finishes on a gateway that isn't in use (iOS `notificationsSecondaryTurnEnded` and
// `NotificationHub.observeSecondaryTurnEnd`): its pooled socket's `message.complete` or `error` becomes an alert (HQ
// in the background) or a peek (HQ on screen), named for the gateway and tagged with its account key, so the tap
// switches to that gateway before the chat opens. Pure: AppModel posts what [SecondaryAlerts.decide] says.

/** One finished turn on another gateway, ready to show. */
data class SecondaryAlert(
    /** The chat a tap opens: always tagged with the gateway's account key. */
    val target: ChatTarget,
    val sender: String,
    /** The gateway's name (the alert's second line, as iOS's `NotificationWho.chat`). */
    val gatewayTitle: String,
    val text: String,
    val failed: Boolean,
    /** `gw:<account>:<runtime>:<seq or text>:<kind>`: one alert per turn end, however often the frame arrives. */
    val dedupKey: String,
) {
    val kind: String get() = if (failed) "turnError" else "message.complete"
}

object SecondaryAlerts {
    enum class Decision { SKIP, PEEK, POST }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    /**
     * The alert for [event] (a `message.complete` or `error` on [accountKey]'s own socket), or null when it names no chat
     * this phone could open. The chat is the frame's `stored_session_id`, else the bot's Bot Chat, else a session id the
     * REST routes accept, as iOS picks it.
     */
    fun from(accountKey: String, gatewayTitle: String, event: GatewayEvent, profile: String, bot: Bot?): SecondaryAlert? {
        if (event.type != "message.complete" && event.type != "error") return null
        if (event.replayed) return null
        val p = event.payload
        val failed = event.type == "error" || p.text("status") == "error"
        val text = if (failed) {
            val surface = p.obj("error_surface")
            NotificationText.errorReason(
                p.text("error") ?: p.text("message") ?: p.text("text") ?: "",
                code = surface?.text("code"), provider = surface?.text("provider_label") ?: surface?.text("provider"),
            )
        } else (p.text("text") ?: p.text("rendered") ?: "").take(4000)
        val stored = p.text("stored_session_id")?.takeIf { it.isNotBlank() }
            ?: bot?.canonical?.openId?.takeIf { it.isNotBlank() }
            ?: event.sessionId.takeIf { GatewayNews.SESSION_ID.matches(it) }
            ?: return null
        if (!GatewayNews.SESSION_ID.matches(stored)) return null
        val sender = bot?.name?.takeIf { it.isNotBlank() } ?: profile
        val kind = if (failed) "turnError" else "message.complete"
        val stamp = event.seq?.toString() ?: text.hashCode().toString()
        return SecondaryAlert(
            ChatTarget(stored, profile, bot?.name ?: "", accountKey = accountKey),
            sender, gatewayTitle, text, failed,
            dedupKey = "gw:$accountKey:${event.sessionId}:$stamp:$kind",
        )
    }

    /**
     * What to do with [alert]: nothing when All Gateways Together isn't in effect, when its gateway is the one in use (that
     * gateway's own alerts cover it, so never twice), when that gateway mutes the bot, or when it was already shown;
     * a peek while HQ is on screen; an alert otherwise.
     */
    fun decide(alert: SecondaryAlert, allGatewaysOn: Boolean, currentKey: String?, muted: Boolean, foreground: Boolean, firstSight: Boolean): Decision = when {
        !allGatewaysOn -> Decision.SKIP
        alert.target.accountKey == null || alert.target.accountKey == currentKey -> Decision.SKIP
        !firstSight -> Decision.SKIP
        muted -> Decision.SKIP
        foreground -> Decision.PEEK
        else -> Decision.POST
    }
}

/** The turn ends already shown (iOS `NotificationHub.remember`), oldest forgotten first. */
class SeenTurnEnds(private val max: Int = 500) {
    private val seen = LinkedHashSet<String>()

    /** True the first time [key] is seen. */
    @Synchronized
    fun remember(key: String): Boolean {
        if (!seen.add(key)) return false
        while (seen.size > max) seen.remove(seen.first())
        return true
    }

    @Synchronized
    fun clear() = seen.clear()
}

/** Where a tapped alert or peek leads (iOS `openScopedNotifiedChat`). */
object AlertRoute {
    sealed class Step {
        /** The gateway in use: open the chat now. */
        data class Open(val target: ChatTarget) : Step()
        /** Another saved gateway: switch to it, then open the chat there. */
        data class Switch(val accountKey: String, val target: ChatTarget) : Step()
        /** A gateway no longer on this phone: nothing opens (never under another gateway). */
        data object Gone : Step()
    }

    /** An untagged target (an older alert, a link, a share) belongs to the gateway in use. */
    fun route(target: ChatTarget, currentKey: String?, savedKeys: Set<String>): Step {
        val key = target.accountKey ?: return Step.Open(target)
        return when {
            key == currentKey -> Step.Open(target)
            key in savedKeys -> Step.Switch(key, target)
            else -> Step.Gone
        }
    }

    const val GONE = "That alert came from a gateway you’re no longer using, so its chat can’t open here."
}
