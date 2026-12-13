package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The More tab's red count (upstream `MainTabController.showIssueCount`): connectors that need the owner
 * (`ServerIssues`), plus one for Hermes's add-on needing an install or update (`AddOnReminder`), plus one per plugin
 * with an update (`PluginUpdateReminder`).
 */
object MoreBadge {
    fun count(serverIssues: Int, addOnNeeded: Boolean, pluginUpdates: Int) = serverIssues + (if (addOnNeeded) 1 else 0) + pluginUpdates

    /** A connector's issue: "needs-auth" counts at once; "error" only after two failed reads ≥ 10 s apart. */
    fun issueKind(server: JsonObject, status: String?): String? {
        if (server["enabled"].strictBool() == false) return null
        if (server["auth"].trimmedText() == "oauth" && server["oauth_tokens_present"].strictBool() == false) return "needs-auth"
        if ((status ?: server["status"].trimmedText()) == "failed") return "error"
        return null
    }

    /** `mcp.servers.list` + `mcp.servers.status` → (name, kind) for each server with an issue. */
    fun issues(list: JsonElement?, status: JsonElement?): List<Pair<String, String>> {
        val st = ((status as? JsonObject)?.get("servers") as? JsonArray)?.mapNotNull { it as? JsonObject }
            ?.mapNotNull { o -> o["name"].trimmedText()?.let { it to o["status"].trimmedText() } }?.toMap() ?: emptyMap()
        return ((list as? JsonObject)?.get("servers") as? JsonArray)?.mapNotNull { it as? JsonObject }?.mapNotNull { s ->
            val name = s["name"].trimmedText() ?: return@mapNotNull null
            issueKind(s, st[name])?.let { name to it }
        } ?: emptyList()
    }

    private val ownAddOns = setOf("hermes-hq-push", "hermes-hq-browser", "dispatch-push", "dispatch-browser")

    /** `plugins.manage {action:list}` → names of plugins with an update (HQ's own add-ons are not counted). */
    fun pluginUpdates(e: JsonElement?): Set<String> {
        val rows = when (e) { is JsonArray -> e; is JsonObject -> (e["plugins"] as? JsonArray) ?: JsonArray(emptyList()); else -> JsonArray(emptyList()) }
        return rows.mapNotNull { it as? JsonObject }.filter { it["update_available"].strictBool() == true }
            .mapNotNull { it["name"].trimmedText() }.filter { it !in ownAddOns }.toSet()
    }

    const val WANTED_ADDON = "0.9.94"

    /** `GET /api/plugins/hermes-hq-push/status`: 404 → missing; an older `pluginVersion` → outdated; else fine. */
    fun addOnNeeded(status: Int, body: JsonElement?): Boolean? = when {
        status == 404 -> true
        status !in 200..299 -> null
        else -> ((body as? JsonObject)?.get("pluginVersion")).trimmedText()?.let { !versionAtLeast(it, WANTED_ADDON) } ?: true
    }

    fun versionAtLeast(v: String, want: String): Boolean {
        val a = v.trim().removePrefix("v").split('.', '-').map { it.toIntOrNull() ?: 0 }
        val b = want.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) { val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }; if (x != y) return x > y }
        return true
    }

    /** The red count for unread chats on Sessions: listed, not background runs, not archived. */
    fun sessionsUnread(rows: List<net.sitekings.hermeshq.model.SessionRow>) = rows.count { it.unread && !it.isBackgroundRun && !it.archived }
}
