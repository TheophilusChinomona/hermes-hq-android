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
 *   POST   /goals {title, why?, due?, color?, measure?, milestones?, lead?, helpers?, adds?, review?} → goal
 *   PATCH  /goals/{id} {rev, …fields} → goal (409 {detail:{goal}} on a stale rev) · DELETE /goals/{id}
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

    suspend fun createGoal(fields: Map<String, JsonElement>): Goal = goal(http.json("POST", GOALS, body = JsonObject(fields)))

    /** One PATCH on [rev]; a 409 throws [GoalConflict] with the gateway's current goal. */
    suspend fun patchGoal(id: String, rev: Int, fields: Map<String, JsonElement>): Goal {
        val r = http.request("PATCH", "$GOALS/${seg(id)}", body = JsonObject(fields + ("rev" to JsonPrimitive(rev))))
        if (r.ok) return goal(r.json())
        if (r.status == 409) conflictGoal(r.json())?.let { throw GoalConflict(it) }
        throw GatewayError("http-${r.status}", "Gateway HTTP ${r.status}", r.status, r.body)
    }

    suspend fun deleteGoal(id: String) { http.json("DELETE", "$GOALS/${seg(id)}") }

    /** `POST /tasks/offers/{id}`: your tap on a bot's offer; `plan` / `in_goal` only for a goal's offer. */
    suspend fun answerOffer(id: String, action: String, list: Boolean = true, goal: Pair<Boolean, Boolean>? = null): TodoOfferAnswer {
        val body = buildMap<String, JsonElement> {
            put("action", JsonPrimitive(action)); put("list", JsonPrimitive(list))
            goal?.let { (plan, inGoal) -> put("plan", JsonPrimitive(plan)); put("in_goal", JsonPrimitive(inGoal)) }
        }
        return TodoOfferAnswer.from(http.json("POST", "$BASE/offers/${seg(id)}", body = JsonObject(body)))
            ?: throw GatewayError("shape", "The gateway sent an answer this app can’t read.")
    }

    companion object {
        const val BASE = "/api/plugins/hermes-hq-push/tasks"
        const val GOALS = "/api/plugins/hermes-hq-push/goals"

        /** A route's task answer: the task itself, or `{task: …}`. */
        fun task(e: JsonElement?): TodoTask {
            val o = e.asObj()
            return TodoTask.from(o?.takeIf { it.containsKey("id") }) ?: TodoTask.from(o?.get("task"))
                ?: throw GatewayError("shape", "The gateway sent a task this app can’t read.")
        }

        /** A route's goal answer: the goal itself, or `{goal: …}`. */
        fun goal(e: JsonElement?): Goal {
            val o = e.asObj()
            return Goal.from(o?.takeIf { it.containsKey("id") }) ?: Goal.from(o?.get("goal")) ?: Goal.from(o?.get("detail").asObj()?.get("goal"))
                ?: throw GatewayError("shape", "The gateway sent a goal this app can’t read.")
        }

        fun conflictGoal(e: JsonElement?): Goal? {
            val o = e.asObj() ?: return null
            return Goal.from(o["goal"]) ?: Goal.from(o["detail"].asObj()?.get("goal"))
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
        "tags" to { t: TodoTask -> t.tags }, "goal" to { t: TodoTask -> t.goal }, "milestone" to { t: TodoTask -> t.milestone },
        "chat" to { t: TodoTask -> t.chat },
    )

    /** True when the gateway's copy changed one of [fields] since [mine] was read. */
    fun clashes(mine: TodoTask, theirs: TodoTask, fields: Set<String>): Boolean =
        fields.any { k -> wire[k]?.let { f -> f(mine) != f(theirs) } ?: false }
}

/** A goal PATCH met a newer goal on the gateway. */
class GoalConflict(val current: Goal) : Exception("This goal changed somewhere else.")

/** The Tasks page's state for one gateway: the list painted at once, re-read on open and after every write. */
class TasksStore(private val api: TasksApi, private val scope: CoroutineScope) {
    data class State(
        val loaded: Boolean = false,
        val tasks: List<TodoTask> = emptyList(),
        val sections: List<TodoUserSection> = emptyList(),
        val settings: TodoSettings = TodoSettings(),
        val goals: List<Goal>? = null,
        val goalBots: Boolean = false,
        /** [goals step 3] Bots' offers, as last read. */
        val offers: List<TodoOffer> = emptyList(),
        val ideas: Int? = null,
        val rev: Int? = null,
        val error: String? = null,
        val notice: String? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    fun refresh() = scope.launch { reload() }

    private var changedJob: kotlinx.coroutines.Job? = null

    /** A live `tasks.changed` (another device or a bot edited the list): read again, at most once a second (iOS). */
    fun tasksChanged() {
        if (changedJob?.isActive == true) return
        changedJob = scope.launch { kotlinx.coroutines.delay(1_000); reload() }
    }

    suspend fun reload() {
        try {
            val a = api.list(_state.value.rev.takeIf { _state.value.loaded })
            if (a.unchanged) return
            _state.value = _state.value.copy(
                loaded = true, tasks = a.tasks ?: _state.value.tasks, sections = a.sections ?: _state.value.sections,
                settings = a.settings ?: _state.value.settings, goals = a.goals, goalBots = a.goals != null && a.goalBots,
                offers = if (offersWriting > 0) _state.value.offers else a.offers ?: _state.value.offers, ideas = a.ideas, rev = a.rev, error = null,
            )
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _state.value = _state.value.copy(error = MoreWire.reason(e))
        }
    }

    private var offersWriting = 0

    /**
     * [goals step 3] Your tap on a goal's offer: the card changes at once, then shows the gateway's answer and the list
     * is read again. A 409 (answered on another device) puts it back and says so. False when it didn't go.
     */
    suspend fun answerOffer(id: String, action: String, plan: Boolean = true, inGoal: Boolean = true): Boolean {
        val before = _state.value.offers.firstOrNull { it.id == id } ?: return false
        fun put(o: TodoOffer) { _state.value = _state.value.copy(offers = _state.value.offers.map { if (it.id == id) o else it }) }
        put(GoalOffers.shown(before, action, plan, inGoal))
        offersWriting++
        return try {
            val answer = api.answerOffer(id, action, goal = if (before.isGoal) plan to inGoal else null)
            put(answer.offer)
            answer.goals?.let { _state.value = _state.value.copy(goals = it) }
            offersWriting--
            reload()
            true
        } catch (e: CancellationException) { offersWriting--; throw e } catch (e: Exception) {
            offersWriting--
            put(before)
            _state.value = _state.value.copy(notice = if ((e as? GatewayError)?.status == 409) "That was already answered on another device."
                else "Couldn’t answer. ${MoreWire.reason(e)}")
            if ((e as? GatewayError)?.status == 409) reload()
            false
        }
    }

    fun clearNotice() { _state.value = _state.value.copy(notice = null) }
    fun notice(words: String) { _state.value = _state.value.copy(notice = words) }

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

    private suspend fun saveSetting(key: String, value: JsonElement): Boolean = saveSettings(mapOf(key to value))

    /** Tasks Settings: the changed keys, shown at once, put back if the gateway refuses. */
    suspend fun saveSettings(changes: Map<String, JsonElement>): Boolean {
        val before = _state.value.settings
        _state.value = _state.value.copy(settings = TodoSettings(JsonObject(before.raw + changes)))
        return write("Couldn’t save Tasks settings.", { _state.value = _state.value.copy(settings = before) }) {
            val saved = api.saveSettings(TodoSettings(JsonObject(changes)))
            _state.value = _state.value.copy(settings = TodoSettings(JsonObject(before.raw + changes + saved.raw)))
        }
    }

    // ---- Goals (hermes-hq-push 0.9.65) ------------------------------------------------------------------------

    fun goal(id: String): Goal? = _state.value.goals?.firstOrNull { it.id == id }

    private fun putGoal(g: Goal) {
        val list = _state.value.goals ?: emptyList()
        _state.value = _state.value.copy(goals = if (list.any { it.id == g.id }) list.map { if (it.id == g.id) g else it } else list + g)
    }

    /** Adds a goal ([GoalWire.newGoal]'s body plus team fields): shown at once, then the gateway's. Null when it failed. */
    suspend fun addGoal(fields: Map<String, JsonElement>): Goal? {
        val localId = TodoIDs.local()
        val stamp = java.time.Instant.now().toString()
        val goals = _state.value.goals ?: emptyList()
        var shown = GoalWire.applying(fields, Goal(id = localId, rev = 0, title = "", color = null,
            position = System.currentTimeMillis() / 1000.0, createdAt = stamp, updatedAt = stamp))
        if (shown.color == null) shown = shown.copy(color = GoalViews.nextColor(goals))
        _state.value = _state.value.copy(goals = goals + shown)
        return try {
            var made = api.createGoal(GoalWire.createBody(fields))
            val left = GoalWire.teamLeft(fields, made)
            if (left.isNotEmpty()) runCatching { api.patchGoal(made.id, made.rev, left) }.getOrNull()?.let { made = it }
            _state.value = _state.value.copy(goals = (_state.value.goals ?: emptyList()).filterNot { it.id == localId })
            putGoal(made)
            made
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _state.value = _state.value.copy(goals = (_state.value.goals ?: emptyList()).filterNot { it.id == localId },
                notice = "Couldn’t add the goal. ${MoreWire.reason(e)}")
            null
        }
    }

    /** Changes a goal's fields; shown at once. A 409 is sent again on the current rev when the other edit left these fields. */
    suspend fun patchGoal(id: String, fields: Map<String, JsonElement>): Boolean {
        val base = goal(id) ?: return false
        if (TodoIDs.isLocal(id)) { _state.value = _state.value.copy(notice = "This goal is still being added. Try again in a moment."); return false }
        val tasksBefore = _state.value.tasks
        putGoal(GoalWire.applying(fields, base))
        if (fields.containsKey("milestones")) releaseTasks(id, goal(id)?.milestones?.map { it.id }?.toSet())
        return try {
            putGoal(api.patchGoal(id, base.rev, fields)); true
        } catch (e: CancellationException) { throw e } catch (c: GoalConflict) {
            val r = GoalWire.resolve(base, c.current, fields)
            val again = (r as? GoalWire.Resolution.Resend)?.let { runCatching { api.patchGoal(id, it.rev, fields) }.getOrNull() }
            if (again != null) { putGoal(again); true } else {
                putGoal(c.current); _state.value = _state.value.copy(tasks = tasksBefore, notice = "This goal changed somewhere else. Showing the latest.")
                false
            }
        } catch (e: Exception) {
            putGoal(base)
            _state.value = _state.value.copy(tasks = tasksBefore, notice = "Couldn’t save the change. ${MoreWire.reason(e)}")
            false
        }
    }

    /** Deletes a goal; its tasks stay, with no goal (the gateway clears them too). */
    suspend fun deleteGoal(id: String): Boolean {
        val before = _state.value
        _state.value = before.copy(goals = before.goals?.filterNot { it.id == id })
        releaseTasks(id, null)
        return try { api.deleteGoal(id); reload(); true } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if ((e as? GatewayError)?.status == 404) return true
            _state.value = before.copy(notice = "Couldn’t delete the goal. ${MoreWire.reason(e)}"); false
        }
    }

    /** The goal's tasks lose a milestone not in [keeping]; with [keeping] null they lose the goal too (shown here only). */
    private fun releaseTasks(goal: String, keeping: Set<String>?) {
        _state.value = _state.value.copy(tasks = _state.value.tasks.map { t ->
            when {
                t.goal != goal -> t
                keeping == null -> t.copy(goal = null, milestone = null)
                t.milestone != null && t.milestone !in keeping -> t.copy(milestone = null)
                else -> t
            }
        })
    }

    /** Puts a task in a goal (null: none), under one of its milestones or none. */
    suspend fun setGoal(task: TodoTask, goal: String?, milestone: String?): Boolean {
        val fields = GoalViews.assign(goal, milestone, _state.value.goals ?: emptyList())
        val m = (fields["milestone"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return update(task, fields, task.copy(goal = goal, milestone = m))
    }

    suspend fun setTags(task: TodoTask, tags: List<String>): Boolean =
        update(task, mapOf("tags" to JsonArray(tags.map(::JsonPrimitive))), task.copy(tags = tags))

    /** Saves the task's own chat link. */
    suspend fun setChat(task: TodoTask, chat: TodoChat): Boolean = update(task, mapOf("chat" to chat.json()), task.copy(chat = chat))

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
