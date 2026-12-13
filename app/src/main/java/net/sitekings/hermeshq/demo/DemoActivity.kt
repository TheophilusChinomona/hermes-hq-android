package net.sitekings.hermeshq.demo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The demo's activity shelf (invented, nothing real): the homepage chat's helpers while its reply runs, Scout's
 * uptime check running in the background, and Quill waiting on Scout. Answers `subagent.list` / `tail` / `steer` /
 * `interrupt`, `process.list` / `kill` and `bot_delivery.list`; [DemoGateway] holds the lock.
 */
internal class DemoActivity(private val state: DemoState) {
    private val stopped = HashSet<String>()
    private val killed = HashSet<String>()
    private val steered = HashMap<String, MutableList<String>>()

    private data class Helper(val id: String, val goal: String, val tool: String, val tools: Int, val lines: List<String>)

    private val helpers = mapOf(
        DemoState.HERO_CHAT to listOf(
            Helper("sa-demo-copy", "Draft three hero headlines in the site’s voice", "read_file", 4, listOf(
                "Reading the style guide (docs/voice.md)…",
                "Option A: Your work, in one calm place",
                "Option B: Less busywork, more done",
                "Comparing against the current hero copy",
            )),
            Helper("sa-demo-shots", "Take before/after screenshots of the hero at 3 widths", "browser_screenshot", 7, listOf(
                "Opened https://www.example.com at 390 px",
                "Saved hero-390.png",
                "Opened https://www.example.com at 1280 px",
            )),
        ),
    )

    fun subagentList(chat: DemoChat): JsonObject = buildJsonObject {
        val now = state.now()
        put("subagents", JsonArray((helpers[chat.id] ?: emptyList()).mapIndexed { i, h ->
            val live = chat.running && h.id !in stopped
            buildJsonObject {
                put("subagent_id", h.id); put("goal", h.goal); put("task_index", i); put("task_count", 2)
                put("status", if (h.id in stopped) "interrupted" else if (live) "running" else "completed")
                put("model", "claude-haiku-4.5"); put("started_at", now - 95 + i * 20)
                put("tool_count", h.tools); put("last_tool", h.tool)
                if (!live) put("summary", if (h.id in stopped) "Stopped by you" else h.lines.last())
                if (i == 1) put("files_written", buildJsonArray { add(JsonPrimitive("shots/hero-390.png")); add(JsonPrimitive("shots/hero-1280.png")) })
            }
        }))
    }

    fun tail(chat: DemoChat, id: String): JsonObject {
        val h = helpers[chat.id]?.firstOrNull { it.id == id } ?: return buildJsonObject { put("available", false); put("text", ""); put("truncated", false) }
        val lines = h.lines + steered[id].orEmpty().map { "→ Steered: $it" }
        return buildJsonObject { put("available", true); put("text", lines.joinToString("\n")); put("truncated", false) }
    }

    fun steer(chat: DemoChat, id: String, text: String): JsonObject {
        val live = chat.running && helpers[chat.id]?.any { it.id == id } == true && id !in stopped
        if (live) steered.getOrPut(id) { ArrayList() } += text
        return buildJsonObject { put("status", if (live) "queued" else "rejected") }
    }

    fun interrupt(chat: DemoChat, id: String): JsonObject {
        val live = chat.running && helpers[chat.id]?.any { it.id == id } == true && id !in stopped
        if (live) stopped += id
        return buildJsonObject { put("found", live) }
    }

    fun processes(chat: DemoChat): JsonObject = buildJsonObject {
        val rows = if (chat.id == DemoState.SCOUT_CHAT && UPTIME !in killed) listOf(buildJsonObject {
            put("session_id", UPTIME); put("command", "python3 watch_uptime.py --sites sites.txt --every 60")
            put("status", "running"); put("uptime_seconds", (state.now() % 3600).toInt() + 3600); put("pid", 41817)
            put("cwd", "/home/demo/monitoring")
            put("output_tail", "03:12 eu.example.com 840 ms\n03:13 www.example.com 212 ms\n03:14 shop.example.com 198 ms")
        }) else emptyList()
        put("processes", JsonArray(rows))
    }

    fun kill(id: String): JsonObject {
        if (id != UPTIME || !killed.add(id)) throw DemoGateway.RpcError(4004, "No such process")
        return buildJsonObject { put("ok", true) }
    }

    fun deliveries(profile: String?): JsonElement = buildJsonObject {
        val now = state.now()
        val rows = if (profile == "quill") listOf(
            buildJsonObject {
                put("delivery_id", "dl-demo-1"); put("target", "scout"); put("target_handle", "Scout"); put("state", "working")
                put("since", now - 240); put("preview", "Check the new hero loads under 1 s on mobile")
            },
            buildJsonObject {
                put("delivery_id", "dl-demo-2"); put("target", "juniper"); put("target_handle", "Juniper"); put("state", "waiting_on_you")
                put("waiting_on", "clarify"); put("since", now - 900); put("preview", "Book a review call with the design team")
            },
        ) else emptyList()
        put("deliveries", JsonArray(rows))
    }

    companion object { const val UPTIME = "proc_demo_uptime" }
}
