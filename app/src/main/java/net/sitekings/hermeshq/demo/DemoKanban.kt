package net.sitekings.hermeshq.demo

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str

/** In-memory fixture and REST adapter for the existing Kanban plugin wire contract. */
internal class DemoKanban {
    private var boardName = "Launch board"
    private val columns = linkedMapOf(
        "done" to mutableListOf(task("done-notes", "Publish the welcome guide", "done", "default")),
        "ready" to mutableListOf(task("ready-copy", "Review launch copy", "ready", "scout")),
        "running" to mutableListOf(task("running-check", "Check onboarding flow", "running", "default")),
        "blocked" to mutableListOf(task("blocked-assets", "Collect product screenshots", "blocked", "scout", "waiting")),
        "triage" to mutableListOf(task("triage-a11y", "Audit keyboard navigation", "triage", null)),
    )
    private val archived = mutableMapOf<String, JsonObject>()
    private val comments = mutableMapOf<String, MutableList<JsonObject>>()
    private val events = mutableMapOf<String, MutableList<JsonObject>>()
    private val runs = mutableMapOf<String, MutableList<JsonObject>>()
    private var serial = 1
    private val now get() = System.currentTimeMillis() / 1000.0

    init {
        comments["running-check"] = mutableListOf(buildJsonObject {
            put("id", "comment-demo-1"); put("author", "scout")
            put("body", "The first-run path looks clear."); put("created_at", now - 600)
        })
        events["running-check"] = mutableListOf(buildJsonObject {
            put("id", "event-demo-1"); put("kind", "status_changed")
            put("payload", buildJsonObject { put("from", "ready"); put("to", "running") })
            put("created_at", now - 540)
        })
        runs["running-check"] = mutableListOf(buildJsonObject {
            put("id", "run-demo-1"); put("profile", "default"); put("status", "completed")
            put("outcome", "success"); put("summary", "Onboarding flow checked with demo data.")
            put("started_at", now - 900); put("ended_at", now - 840)
        })
    }

    private fun task(id: String, title: String, status: String, assignee: String?, block: String? = null, body: String = "A small invented demo task.") = buildJsonObject {
        put("id", id); put("title", title); put("status", status); put("body", body)
        put("created_at", now); put("comment_count", if (id == "running-check") 1 else 0)
        assignee?.let { put("assignee", it) }
        block?.let { put("block_kind", it) }
        if (status == "done") put("completed_at", now)
        if (status == "running") put("current_run_started_at", now)
    }

    private fun fail(code: Int, message: String): Nothing = throw DemoGateway.DemoRefusal(code, message)

    private fun taskRow(id: String): JsonObject =
        columns.values.asSequence().flatten().firstOrNull { it.str("id") == id }
            ?: archived[id] ?: fail(404, "Task not found")

    private fun columnFor(id: String): MutableList<JsonObject> = columns.values.firstOrNull { list ->
        list.any { it.str("id") == id }
    } ?: fail(404, "Task not found")

    private fun meta() = buildJsonObject {
        put("slug", "demo"); put("name", boardName)
        put("total", columns.values.sumOf { it.size } + archived.size)
        put("is_current", true)
    }

    private fun boardJson() = buildJsonObject {
        put("columns", JsonArray(columns.map { (name, tasks) ->
            buildJsonObject { put("name", name); put("tasks", JsonArray(tasks.toList())) }
        }))
        put("assignees", JsonArray(listOf("default", "juniper", "scout", "ledger", "nova", "quill", "sage").map(::JsonPrimitive)))
        put("latest_event_id", 1)
    }

    fun answer(method: String, path: String, q: (String) -> String?, body: JsonObject): Pair<Int, JsonElement> {
        val parts = path.split('/').filter(String::isNotEmpty)
        if (parts.take(3) != listOf("api", "plugins", "kanban")) fail(404, "Not found")
        val tail = parts.drop(3)
        if (!q("board").isNullOrEmpty() && q("board") != "demo") fail(404, "Board not found")
        fun ok() = 200 to buildJsonObject { put("ok", true) }

        when {
            tail == listOf("boards") && method == "GET" -> return 200 to buildJsonObject {
                put("boards", JsonArray(listOf(meta()))); put("current", "demo")
            }
            tail == listOf("board") && method == "GET" -> return 200 to boardJson()
            tail == listOf("profiles") && method == "GET" -> return 200 to buildJsonObject {
                put("profiles", JsonArray(listOf("default", "juniper", "scout", "ledger", "nova", "quill", "sage").map { name ->
                    buildJsonObject { put("name", name); put("is_default", name == "default") }
                }))
            }
            tail == listOf("orchestration") && method == "GET" -> return 200 to buildJsonObject {
                put("default_assignee", "default"); put("resolved_default_assignee", "default")
            }
            tail == listOf("dispatch") && method == "POST" -> return ok()
            tail.size == 2 && tail[0] == "boards" && tail[1] == "demo" && method == "PATCH" -> {
                boardName = body.str("name")?.trim()?.takeIf(String::isNotEmpty) ?: fail(422, "name is required")
                return ok()
            }
            tail.size == 2 && tail[0] == "boards" && tail[1] == "demo" && method == "DELETE" ->
                fail(503, DemoGateway.NOT_AVAILABLE)
            tail == listOf("tasks") && method == "POST" -> {
                val title = body.str("title")?.trim()?.takeIf(String::isNotEmpty) ?: fail(422, "title is required")
                val id = "demo-new-${serial++}"
                val status = if (body.bool("triage") == true) "triage" else "ready"
                val assignee = body.str("assignee")?.takeIf(String::isNotEmpty)
                val made = task(id, title, status, assignee, body = body.str("body") ?: "")
                columns.getValue(status).add(made)
                return 200 to buildJsonObject { put("task", made) }
            }
            tail.firstOrNull() == "tasks" && tail.size >= 2 -> {
                val id = tail[1]
                val current = taskRow(id)
                when {
                    tail.size == 2 && method == "GET" -> return taskDetail(current, id)
                    tail.size == 3 && tail[2] == "log" && method == "GET" ->
                        return 200 to buildJsonObject { put("exists", false); put("content", "") }
                    tail.size == 3 && tail[2] == "comments" && method == "POST" -> {
                        val text = body.str("body")?.trim()?.takeIf(String::isNotEmpty) ?: fail(422, "body is required")
                        val added = buildJsonObject {
                            put("id", "comment-${serial++}"); put("author", body.str("author") ?: "desktop")
                            put("body", text); put("created_at", now)
                        }
                        comments.getOrPut(id) { mutableListOf() }.add(added)
                        updateTask(id) { JsonObject(it + ("comment_count" to JsonPrimitive(comments.getValue(id).size))) }
                        return ok()
                    }
                    tail.size == 3 && tail[2] == "reassign" && method == "POST" -> {
                        val name = body.str("profile") ?: fail(422, "profile is required")
                        if (name.isNotEmpty() && name !in listOf("default", "juniper", "scout", "ledger", "nova", "quill", "sage")) {
                            fail(422, "Unknown profile")
                        }
                        updateTask(id) { task ->
                            if (name.isEmpty()) JsonObject(task - "assignee")
                            else JsonObject(task + ("assignee" to JsonPrimitive(name)))
                        }
                        return ok()
                    }
                    tail.size == 3 && tail[2] == "reclaim" && method == "POST" -> return ok()
                    tail.size == 3 && tail[2] == "estimate" && method == "POST" -> fail(503, DemoGateway.NOT_AVAILABLE)
                    tail.size == 2 && method == "PATCH" -> return patchTask(id, current, body)
                    tail.size == 2 && method == "DELETE" -> {
                        if (archived.remove(id) == null) columnFor(id).removeAll { it.str("id") == id }
                        return ok()
                    }
                    else -> fail(405, "Unsupported Kanban operation")
                }
            }
            else -> fail(503, DemoGateway.NOT_AVAILABLE)
        }
    }

    private fun taskDetail(task: JsonObject, id: String): Pair<Int, JsonElement> = 200 to buildJsonObject {
        put("task", task)
        put("comments", JsonArray(comments[id].orEmpty().toList()))
        put("events", JsonArray(events[id].orEmpty().toList()))
        put("runs", JsonArray(runs[id].orEmpty().toList()))
        put("links", buildJsonObject { put("parents", JsonArray(emptyList())); put("children", JsonArray(emptyList())) })
        put("link_tasks", JsonArray(emptyList()))
    }

    private fun patchTask(id: String, current: JsonObject, body: JsonObject): Pair<Int, JsonElement> {
        val status = body.str("status")
        if (status == "archived") {
            val source = columnFor(id)
            val archivedTask = JsonObject(current + body)
            source.removeAll { it.str("id") == id }
            archived[id] = archivedTask
            return 200 to buildJsonObject { put("task", archivedTask) }
        }
        if (status != null) {
            val target = columns[status] ?: fail(422, "Unsupported status: $status")
            val next = JsonObject(current + body)
            if (archived.remove(id) == null) columnFor(id).removeAll { it.str("id") == id }
            target.removeAll { it.str("id") == id }
            target.add(next)
            return 200 to buildJsonObject { put("task", next) }
        }
        val next = JsonObject(current + body)
        updateTask(id) { next }
        return 200 to buildJsonObject { put("task", next) }
    }

    private fun updateTask(id: String, transform: (JsonObject) -> JsonObject) {
        val hidden = archived[id]
        if (hidden != null) {
            archived[id] = transform(hidden)
        } else {
            val column = columnFor(id)
            val index = column.indexOfFirst { it.str("id") == id }
            column[index] = transform(column[index])
        }
    }
}
