package net.sitekings.hermeshq.net

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID

/**
 * A gateway-hosted Hermes (its own sign-in page, the browser Desktop, a Team Gateway) serves /api/ws from its session
 * authority: `gateway.ready` says `session_authority: true`, and each verb takes a closed set of keys (iOS
 * HermesKit/Net/AuthorityWire.swift). Without this every send there fails with "invalid_params".
 *  - `prompt.submit` needs a request id (`submission_id`); the plain sidecar refuses that key, so it goes out only here.
 *  - `session.redirect` / `session.steer` / `session.interrupt` / `approval.respond` name the running turn
 *    (`execution_generation`); `approval.respond` names its prompt `prompt_id`, with no `request_id` / `all`.
 *  - `session.activate` isn't served: `session.resume` takes the same params.
 *  - `session.create` takes `source: "gui"`, a retry key as `request_id`, and `follow_profile_config` for `room_plumbing`.
 */
object AuthorityWire {
    private val turnControls = setOf("session.redirect", "session.steer", "session.interrupt", "approval.respond")

    /** The frame as this socket's server takes it. [generation] is the session's latest known turn. */
    fun adapt(method: String, params: JsonObject, authority: Boolean, generation: Int? = null): Pair<String, JsonObject> {
        val o = params.toMutableMap()
        if (!authority) {
            // The plain sidecar refuses unknown keys (4000).
            if (method == "prompt.submit" && o.remove("submission_id") != null) return method to JsonObject(o)
            if (method == "session.interrupt" && o.remove("hold_queue") != null) return method to JsonObject(o)
            return method to params
        }
        var verb = method
        when (method) {
            "prompt.submit" ->
                if ((o["submission_id"] as? JsonPrimitive)?.content.isNullOrEmpty()) o["submission_id"] = JsonPrimitive(newSubmissionId())
            "session.activate" -> verb = "session.resume"
            "session.create" -> {
                if ((o.remove("room_plumbing") as? JsonPrimitive)?.content == "true") o["follow_profile_config"] = JsonPrimitive(true)
                val key = o.remove("idempotency_key")
                if (key != null && o["request_id"] == null) o["request_id"] = key
                o["source"] = JsonPrimitive("gui")
                o.remove("cols")
            }
            "approval.respond" -> {
                if (o["prompt_id"] == null) o["request_id"]?.let { o["prompt_id"] = it }
                o.remove("request_id"); o.remove("all")
            }
        }
        if (method in turnControls && o["execution_generation"] == null && generation != null) {
            o["execution_generation"] = JsonPrimitive(generation)
        }
        return verb to JsonObject(o)
    }

    /** One id per send, kept through its retries so a retry replays the same admission instead of adding a turn. */
    fun newSubmissionId(): String = "hq-" + UUID.randomUUID().toString().lowercase()
}
