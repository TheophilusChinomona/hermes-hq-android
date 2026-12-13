package net.sitekings.hermeshq.more

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.asObj
import java.net.URLEncoder

/**
 * The Tasks add-on's routes (upstream `TasksAPI`, hermes-hq-push 0.9.32+):
 *   GET    /api/plugins/hermes-hq-push/tasks[?since=<rev>]   → {rev, tasks, settings, sections, unchanged, ideas, goals}
 *   POST   /tasks                                            {title, notes?, who?, bot?, due?, section?, priority?, steps?} → task
 *   PATCH  /tasks/{id}                                       {rev, …fields} → task (409 {detail:{task}} on a stale rev)
 *   DELETE /tasks/{id}
 *   GET/PUT /tasks/settings · PUT /tasks/sections {sections:[…]} · GET /tasks/ideas · POST /tasks/ideas/{id}/add|dismiss
 *   POST   /goals {title, why?}
 * No value a person typed is logged.
 */
class TasksApi(private val http: GatewayHttp) {
    private fun seg(id: String) = URLEncoder.encode(id, "UTF-8").replace("+", "%20")
    private fun path(id: String) = "$BASE/${seg(id)}"

    suspend fun list(since: Int? = null): TodoListAnswer =
        TodoListAnswer.from(http.json("GET", BASE, since?.let { listOf("since" to it.toString()) } ?: emptyList()))
            ?: throw GatewayError("shape", "The gateway sent a task list this app can’t read.")

    suspend fun create(fields: Map<String, JsonElement>): TodoTask = task(http.json("POST", BASE, body = JsonObject(fields)))

    /** One PATCH with the task's rev; on a 409 the current task, and once more when the other edit touched other fields. */
    suspend fun patch(current: TodoTask, fields: Map<String, JsonElement>): TodoTask {
        val first = http.request("PATCH", path(current.id), body = JsonObject(fields + ("rev" to JsonPrimitive(current.rev))))
        if (first.ok) return task(first.json())
        if (first.status == 409) {
            val theirs = conflictTask(first.json()) ?: throw GatewayError("http-409", "This task changed on another device. Try again.", 409, first.body)
            if (TaskEdits.clashes(current, theirs, fields.keys)) return theirs
            val again = http.request("PATCH", path(theirs.id), body = JsonObject(fields + ("rev" to JsonPrimitive(theirs.rev))))
            if (again.ok) return task(again.json())
            throw GatewayError("http-${again.status}", "This task changed on another device. Try again.", again.status, again.body)
        }
        throw GatewayError("http-${first.status}", "Gateway HTTP ${first.status}", first.status, first.body)
    }

    suspend fun delete(id: String) { http.json("DELETE", path(id)) }

    suspend fun settings(): TodoSettings = TodoSettings(http.json("GET", "$BASE/settings").asObj() ?: JsonObject(emptyMap()))

    suspend fun saveSettings(s: TodoSettings): TodoSettings =
        http.json("PUT", "$BASE/settings", body = s.raw).asObj()?.let(::TodoSettings) ?: s

    suspend fun saveSections(sections: List<TodoUserSection>): List<TodoUserSection> {
        val body = JsonObject(mapOf("sections" to JsonArray(sections.map { it.json() })))
        return (http.json("PUT", "$BASE/sections", body = body).asObj()?.get("sections") as? JsonArray)?.mapNotNull(TodoUserSection::from) ?: sections
    }

    suspend fun ideas(): TodoIdeasPage {
        val o = http.json("GET", "$BASE/ideas").asObj() ?: JsonObject(emptyMap())
        return TodoIdeasPage((o["on"] as? JsonPrimitive)?.content == "true", (o["ideas"] as? JsonArray)?.mapNotNull(TodoIdea::from) ?: emptyList(),
            (o["looking"] as? JsonPrimitive)?.content == "true")
    }

    suspend fun answerIdea(id: String, add: Boolean) {
        http.json("POST", "$BASE/ideas/${seg(id)}/${if (add) "add" else "dismiss"}", body = JsonObject(emptyMap()))
    }

    suspend fun addGoal(title: String, why: String): TodoGoal? =
        TodoGoal.from(http.json("POST", GOALS, body = JsonObject(mapOf("title" to JsonPrimitive(title), "why" to JsonPrimitive(why)))))

    companion object {
        const val BASE = "/api/plugins/hermes-hq-push/tasks"
        const val GOALS = "/api/plugins/hermes-hq-push/goals"

        /** A route's task answer: the task itself, or `{task: …}`. */
        fun task(e: JsonElement?): TodoTask {
            val o = e.asObj()
            return TodoTask.from(o?.takeIf { it.containsKey("id") }) ?: TodoTask.from(o?.get("task"))
                ?: throw GatewayError("shape", "The gateway sent a task this app can’t read.")
        }

        /** A 409's current task: `{detail: {task}}` as FastAPI sends it, or bare `{task}`. */
        fun conflictTask(e: JsonElement?): TodoTask? {
            val o = e.asObj() ?: return null
            return TodoTask.from(o["task"]) ?: TodoTask.from(o["detail"].asObj()?.get("task"))
        }
    }
}

/** Upstream `TodoEdits.resolve`: a 409's other edit wins only where it touched the same fields. */
object TaskEdits {
    private val wire = mapOf(
        "title" to { t: TodoTask -> t.title }, "notes" to { t: TodoTask -> t.notes }, "status" to { t: TodoTask -> t.status },
        "due" to { t: TodoTask -> t.due }, "section" to { t: TodoTask -> t.section }, "priority" to { t: TodoTask -> t.priority },
        "who" to { t: TodoTask -> t.who }, "bot" to { t: TodoTask -> t.bot }, "steps" to { t: TodoTask -> t.steps },
        "starts" to { t: TodoTask -> t.starts }, "position" to { t: TodoTask -> t.position },
    )

    /** True when the gateway's copy changed one of [fields] since [mine] was read. */
    fun clashes(mine: TodoTask, theirs: TodoTask, fields: Set<String>): Boolean =
        fields.any { k -> wire[k]?.let { f -> f(mine) != f(theirs) } ?: false }
}

/** The Tasks page's state for one gateway: the list painted at once, re-read on open and after every write. */
class TasksStore(private val api: TasksApi, private val scope: CoroutineScope) {
    data class State(
        val loaded: Boolean = false,
        val tasks: List<TodoTask> = emptyList(),
        val sections: List<TodoUserSection> = emptyList(),
        val settings: TodoSettings = TodoSettings(),
        val goals: List<TodoGoal>? = null,
        val ideas: Int? = null,
        val rev: Int? = null,
        val error: String? = null,
        val notice: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    fun refresh() = scope.launch { reload() }

    suspend fun reload() {
        try {
            val a = api.list(_state.value.rev.takeIf { _state.value.loaded })
            if (a.unchanged) return
            _state.value = _state.value.copy(
                loaded = true, tasks = a.tasks ?: _state.value.tasks, sections = a.sections ?: _state.value.sections,
                settings = a.settings ?: _state.value.settings, goals = a.goals, ideas = a.ideas, rev = a.rev, error = null,
            )
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _state.value = _state.value.copy(error = MoreWire.reason(e))
        }
    }

    fun clearNotice() { _state.value = _state.value.copy(notice = null) }

    private fun replace(t: TodoTask) {
        val list = _state.value.tasks
        _state.value = _state.value.copy(tasks = if (list.any { it.id == t.id }) list.map { if (it.id == t.id) t else it } else listOf(t) + list)
    }

    private suspend fun write(failWords: String, undo: () -> Unit, block: suspend () -> Unit): Boolean = try {
        block(); reload(); true
    } catch (e: CancellationException) { throw e } catch (e: Exception) {
        undo(); _state.value = _state.value.copy(notice = "$failWords ${MoreWire.reason(e)}"); false
    }

    suspend fun add(fields: Map<String, JsonElement>): TodoTask? {
        var made: TodoTask? = null
        write("Couldn’t add the task.", {}) { made = api.create(fields).also(::replace) }
        return made
    }

    /** Optimistic: the row changes at once and goes back if the gateway refuses. */
    suspend fun update(task: TodoTask, fields: Map<String, JsonElement>, local: TodoTask): Boolean {
        val before = _state.value.tasks
        replace(local)
        return write("Couldn’t save the task.", { _state.value = _state.value.copy(tasks = before) }) { replace(api.patch(task, fields)) }
    }

    suspend fun setDone(task: TodoTask, done: Boolean): Boolean {
        val status = if (done) "done" else "open"
        return update(task, mapOf("status" to JsonPrimitive(status)), task.copy(status = status, doneAt = if (done) java.time.Instant.now().toString() else null))
    }

    suspend fun delete(task: TodoTask): Boolean {
        val before = _state.value.tasks
        _state.value = _state.value.copy(tasks = before.filterNot { it.id == task.id })
        return write("Couldn’t delete the task.", { _state.value = _state.value.copy(tasks = before) }) { api.delete(task.id) }
    }

    suspend fun saveSections(next: List<TodoUserSection>): Boolean {
        val before = _state.value.sections
        _state.value = _state.value.copy(sections = next)
        return write("Couldn’t save your lists.", { _state.value = _state.value.copy(sections = before) }) {
            _state.value = _state.value.copy(sections = api.saveSections(next))
        }
    }

    suspend fun addList(name: String) = saveSections(_state.value.sections + TodoUserSection(TodoIDs.local(), name.trim()))
    suspend fun renameList(id: String, name: String) = saveSections(_state.value.sections.map { if (it.id == id) it.copy(name = name.trim()) else it })
    suspend fun deleteList(id: String) = saveSections(_state.value.sections.filterNot { it.id == id })

    suspend fun setSort(sort: String) = saveSetting("sort", JsonPrimitive(sort))
    suspend fun setIdeas(on: Boolean) = saveSetting("ideas", JsonPrimitive(on))

    private suspend fun saveSetting(key: String, value: JsonElement): Boolean {
        val before = _state.value.settings
        _state.value = _state.value.copy(settings = before.with(key, value))
        return write("Couldn’t save the setting.", { _state.value = _state.value.copy(settings = before) }) {
            _state.value = _state.value.copy(settings = api.saveSettings(TodoSettings(JsonObject(mapOf(key to value)))))
        }
    }

    suspend fun addGoal(title: String, why: String) = write("Couldn’t add the goal.", {}) { api.addGoal(title.trim(), why.trim()) }

    fun api() = api

    companion object {
        /** The fields of a new task as `POST /tasks` takes them (absent ones are not sent). */
        fun newTaskFields(title: String, notes: String, due: String?, section: String?, who: String = "me", bot: String? = null, priority: Int = 0): Map<String, JsonElement> =
            buildMap {
                put("title", JsonPrimitive(title.trim()))
                if (notes.isNotBlank()) put("notes", JsonPrimitive(notes.trim()))
                if (!due.isNullOrEmpty()) put("due", JsonPrimitive(due))
                if (!section.isNullOrEmpty()) put("section", JsonPrimitive(section))
                if (who != "me") { put("who", JsonPrimitive(who)); put("bot", JsonPrimitive(bot ?: "default")) }
                if (priority in 1..3) put("priority", JsonPrimitive(priority))
            }

        fun stepsJson(steps: List<TodoStep>) = JsonArray(steps.map { it.json() })
    }
}
