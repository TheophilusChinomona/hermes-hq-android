package net.sitekings.hermeshq.actions

import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.RpcTransportException

/** A failure whose words are already the reason to show. */
class ActionError(val reason: String) : Exception(reason)

/** The words a failed list or chat action shows (upstream `SessionActionText`, `BotWriteOutcome.reason`). */
object ActionText {
    const val NO_ANSWER = "Your gateway didn’t answer in time. Try again in a moment."
    const val CONNECTION_LOST = "The connection dropped before your gateway answered. Check that it went through, then try again."
    const val NOT_FOUND = "The gateway couldn’t find this chat."
    const val NOT_SAVED = "Your gateway didn’t save the change."
    const val UNSUPPORTED = "This gateway can’t save bot settings yet. Update Hermes on your gateway, then try again."
    const val NOT_CONNECTED = "Not connected to your gateway. Try again when it’s back."

    /** Hermes's bare `permission_denied` on a chat edit: the chat belongs to another sign-in. */
    const val REFUSED = "Hermes says this chat belongs to another sign-in. If you made it in HQ, update Hermes’s notification add-on, then try again."
    /** The same refusal on a chat the old password sign-in made (`basic:<username>`). */
    const val REFUSED_PASSWORD_CHAT = "Only the old password sign-in can change this chat. Update Hermes’s notification add-on, then ask your bot to give these chats to you."

    private val olderGateway = Regex("unknown|unsupported|invalid param|method not found|-3260", RegexOption.IGNORE_CASE)

    fun refused(owner: String?) = if (owner?.startsWith("basic:") == true) REFUSED_PASSWORD_CHAT else REFUSED

    /** The gateway's words, with Hermes's bare refusals said plainly. */
    fun plain(text: String, owner: String? = null): String = when (text.trim().lowercase()) {
        "permission_denied" -> refused(owner)
        "session_busy" -> SessionWrite.BUSY_WORDS
        else -> text
    }

    /** The reason a session action's failure alert shows. */
    fun reason(e: Throwable, owner: String? = null): String = when {
        e is ActionError -> e.reason
        SessionWrite.isBusy(e) -> SessionWrite.BUSY_WORDS
        e is SessionHttpError && e.status == 404 -> NOT_FOUND
        e is SessionHttpError -> e.detail?.let { plain(it, owner) } ?: "Your gateway refused the change (HTTP ${e.status})."
        e is RpcTransportException -> transport(e)
        e is RpcException -> plain(e.message, owner)
        e is GatewayError -> if (e.code == "timeout") NO_ANSWER else e.friendly
        else -> e.message ?: "Something went wrong."
    }

    /** The reason a bot setting's failure alert shows: an older gateway's rejection is "can't save yet". */
    fun botReason(e: Throwable): String = when (e) {
        is ActionError -> e.reason
        is RpcTransportException -> transport(e)
        is RpcException -> if (olderGateway.containsMatchIn(e.message)) UNSUPPORTED else e.message.ifEmpty { NOT_SAVED }
        is GatewayError -> e.friendly
        else -> e.message ?: NOT_SAVED
    }

    private fun transport(e: RpcTransportException): String {
        val m = e.message ?: ""
        return when {
            m.contains("timed out") || m == "timeout" -> NO_ANSWER
            m.contains("unavailable") || m.contains("not connected") -> NOT_CONNECTED
            else -> CONNECTION_LOST
        }
    }
}
