package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.str

/**
 * [v1.0.0] One git worktree of a chat (`session.worktrees`, upstream `SessionWorktree`): its folder, branch, repository,
 * and the helper and goal it was made for. Upstream reads these on the wire only; no page lists them yet.
 */
data class SessionWorktree(val path: String, val branch: String?, val repo: String, val subagentId: String?, val goal: String?) {
    val id: String get() = "$repo|$path|${subagentId.orEmpty()}"

    companion object {
        private fun JsonObject.trimmed(key: String) = str(key)?.trim()?.takeIf { it.isNotEmpty() }

        fun read(v: JsonElement?): SessionWorktree? {
            val o = v.asObj() ?: return null
            return SessionWorktree(o.trimmed("path") ?: return null, o.trimmed("branch"), o.trimmed("repo") ?: return null, o.trimmed("subagent_id"), o.trimmed("goal"))
        }

        /** `{worktrees: [...]}`; an entry without a path or repository is left out. */
        fun list(answer: JsonElement?): List<SessionWorktree> = (answer.asObj()?.get("worktrees") as? JsonArray)?.mapNotNull(::read) ?: emptyList()

        fun params(sessionId: String, profile: String?): JsonObject = buildJsonObject {
            put("session_id", sessionId)
            profile?.takeIf { it.isNotEmpty() }?.let { put("profile", it) }
        }

        /** The chat's worktrees; a gateway before v1.0.0 (-32601) has none. */
        suspend fun fetch(conn: GatewayConnection, sessionId: String, profile: String?): List<SessionWorktree> = try {
            list(conn.call("session.worktrees", params(sessionId, profile), 15_000))
        } catch (e: RpcException) {
            if (e.code == -32601) emptyList() else throw e
        }
    }
}

/** [v1.0.0] A GitHub pull request's live preview (`GET /api/git/github-pr`, upstream `GitHubPRPreview`). */
data class GitHubPrPreview(
    val owner: String, val repo: String, val number: Int, val title: String, val state: String, val draft: Boolean, val merged: Boolean,
    val url: String?, val author: String?, val headBranch: String?, val baseBranch: String?, val additions: Int?, val deletions: Int?,
    val changedFiles: Int?, val reviewDecision: String?,
) {
    companion object {
        const val PATH = "/api/git/github-pr"

        private fun JsonElement?.trimmed(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull

        fun read(v: JsonElement?, owner: String = "", repo: String = "", number: Int = 0): GitHubPrPreview? {
            val o = v.asObj() ?: return null
            val n = o.int("number") ?: number
            val title = o["title"].trimmed() ?: ""
            if (n <= 0 && title.isEmpty()) return null
            val state = o["state"].trimmed() ?: "open"
            return GitHubPrPreview(
                o["owner"].trimmed() ?: owner, o["repo"].trimmed() ?: repo, n, title, state,
                o.flag("draft") ?: o.flag("is_draft") ?: false, o.flag("merged") ?: (state.lowercase() == "merged"),
                o["url"].trimmed() ?: o["html_url"].trimmed(), o["author"].trimmed() ?: o["author"].asObj()?.get("login").trimmed(),
                o["head_branch"].trimmed() ?: o["head"].trimmed(), o["base_branch"].trimmed() ?: o["base"].trimmed(),
                o.int("additions"), o.int("deletions"), o.int("changed_files"), o["review_decision"].trimmed() ?: o["reviewDecision"].trimmed(),
            )
        }

        fun query(owner: String, repo: String, number: Int, profile: String?): List<Pair<String, String>> =
            listOf("owner" to owner, "repo" to repo, "number" to number.toString()) + listOfNotNull(profile?.takeIf { it.isNotEmpty() }?.let { "profile" to it })

        /** Null on 404 (not found, no credentials, or a gateway before v1.0.0). */
        suspend fun fetch(http: GatewayHttp, owner: String, repo: String, number: Int, profile: String?): GitHubPrPreview? {
            val a = http.request("GET", PATH, query(owner, repo, number, profile))
            if (a.status == 404) return null
            if (a.status !in 200..299) throw GatewayError("http-${a.status}", "Couldn’t read the pull request.")
            return read(a.json(), owner, repo, number)
        }
    }
}
