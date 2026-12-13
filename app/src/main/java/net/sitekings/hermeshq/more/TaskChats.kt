package net.sitekings.hermeshq.more

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.str

/**
 * A task's or goal's own chat (upstream `TaskChatLinks` / `GoalChatPage`): the one it keeps, else a new hidden one with
 * its bot, titled "Task: <name> · <id>" or "Goal: <name> · <id>" (a taken title reopens that chat on the gateway, so two
 * devices making it at once land in one). The caller saves the link on the task or goal.
 */
object TaskChats {
    suspend fun create(conn: GatewayConnection, profile: String, title: String): TodoChat {
        val made = conn.call("session.create", buildJsonObject {
            put("profile", profile); put("title", title); put("hidden", true); put("follow_profile_config", true)
        }, 60_000).asObj() ?: throw GatewayError("gateway-error", "Couldn’t start the chat.")
        val stored = made.str("stored_session_id") ?: made.str("session_key") ?: made.str("session_id")
            ?: throw GatewayError("gateway-error", "Couldn’t start the chat.")
        return TodoChat(profile, stored)
    }

    /** [tile-chats] A tile's chat (upstream `tileChat`): hidden from every list, untitled; its stored id. */
    suspend fun createHidden(conn: GatewayConnection, profile: String): String {
        val made = conn.call("session.create", buildJsonObject {
            put("profile", profile); put("hidden", true); put("follow_profile_config", true)
        }, 60_000).asObj() ?: throw GatewayError("gateway-error", "Couldn’t start the chat.")
        return made.str("stored_session_id") ?: made.str("session_key") ?: made.str("session_id")
            ?: throw GatewayError("gateway-error", "Couldn’t start the chat.")
    }

    /** The bot with the task's context: its helper, else the bot whose chat it came from or that added it, else the root bot. */
    fun bot(task: TodoTask, bots: List<String>): String? =
        listOfNotNull(task.helper, task.sourceProfile, task.createdBy, "default").firstOrNull { it in bots } ?: bots.firstOrNull()
}
