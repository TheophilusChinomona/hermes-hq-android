package net.sitekings.hermeshq.cloud

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayError

// Hermes Cloud, the flow (iOS App/Gateways/CloudGatewayFlow.swift + CloudAgentControls.swift): sign in to Nous Portal
// once, pick one of your agents or make one (name, size with prices, region nearest you; fields from Portal's own
// schema), watch it come up step by step, then Sign in with Nous to its dashboard with no typing. Success saves the
// gateway and switches to it. Nous can take a quarter of an hour: the page may be closed while it builds, and opening
// Hermes Cloud again picks the same agent back up (CloudPending). An agent's own page starts, stops, restarts, renames
// and deletes it.

/** The phone's Portal login, as the flow sees it. */
interface CloudLogin {
    val isSignedIn: Boolean
    /** Signs in in the browser; throws [PortalError] (kind CANCELLED when the person closed it). */
    suspend fun signIn()
    fun signOut()
}

/** Sign in with Nous to an agent's own dashboard: the account it made (not yet adopted by the app). */
fun interface CloudConnector {
    suspend fun signIn(agent: CloudAgent): GatewayAccount
}

/** The phone's saved gateways, as the flow needs them. */
interface CloudGateways {
    val accounts: List<GatewayAccount>
    val currentKey: String?
    fun rename(key: String, label: String)
    fun remove(key: String)
}

data class CloudBusy(val action: CloudAction, val words: String, val startedMs: Long)

/** Names of the variables this phone set on an agent (never their values): Nous's agent row may not list them. */
object CloudEnvNames {
    fun key(id: String) = "hqn.cloud.env.$id"

    interface Store {
        fun load(id: String): List<String>
        fun save(names: List<String>, id: String)
    }

    /** Device preferences: names only. */
    class Prefs(context: android.content.Context) : Store {
        private val prefs = context.applicationContext.getSharedPreferences("hq_cloud", android.content.Context.MODE_PRIVATE)
        override fun load(id: String): List<String> = prefs.getStringSet(key(id), null)?.sorted().orEmpty()
        override fun save(names: List<String>, id: String) {
            if (names.isEmpty()) prefs.edit().remove(key(id)).apply() else prefs.edit().putStringSet(key(id), names.toSortedSet()).apply()
        }
    }

    class Memory : Store {
        val held = HashMap<String, List<String>>()
        override fun load(id: String) = held[id].orEmpty()
        override fun save(names: List<String>, id: String) { if (names.isEmpty()) held.remove(id) else held[id] = names.toSortedSet().toList() }
    }

    /** A shell variable name: ASCII letters, digits and underscores, not starting with a digit. */
    fun isValid(name: String): Boolean =
        name.isNotEmpty() && !name[0].isDigit() && name.all { (it in 'a'..'z') || (it in 'A'..'Z') || (it in '0'..'9') || it == '_' }
}

class CloudModel(
    private val portal: CloudPortal,
    private val login: CloudLogin,
    private val connector: CloudConnector,
    private val gateways: CloudGateways,
    private val pending: CloudPending.Store,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val envStore: CloudEnvNames.Store = CloudEnvNames.Memory(),
) {
    enum class Phase { START, SIGNING_IN, LOADING, HOME, WORKING, SUCCESS, FAILED }

    sealed class Route {
        data object Compose : Route()
        data class Agent(val id: String) : Route()
        data class Delete(val id: String) : Route()
        data class Resize(val id: String) : Route()
        data class Variables(val id: String) : Route()
    }

    data class Step(val id: String, val title: String, val state: State = State.WAITING, val startedMs: Long? = null,
                    val finishedMs: Long? = null, val detail: String? = null) {
        enum class State { WAITING, ACTIVE, DONE }
    }

    var phase by mutableStateOf(Phase.START); private set
    var agents by mutableStateOf<List<CloudAgent>>(emptyList()); private set
    val spend = mutableStateMapOf<String, CloudSpend>()
    var fields by mutableStateOf<List<CloudField>>(emptyList()); private set
    val values = mutableStateMapOf<String, String>()
    var name by mutableStateOf("")
    var nameLimit by mutableStateOf(64); private set
    var failure by mutableStateOf(""); private set
    var steps by mutableStateOf<List<Step>>(emptyList()); private set
    var workTitle by mutableStateOf(""); private set
    var workStartedMs by mutableStateOf(0L); private set
    var slow by mutableStateOf(false); private set
    /** Whether the agent is being built (minutes) rather than connected (seconds). */
    var building by mutableStateOf(false); private set
    var agentName by mutableStateOf(""); private set
    var connectedAgent by mutableStateOf<CloudAgent?>(null); private set
    var connectedSize by mutableStateOf<String?>(null); private set
    var finishedAtMs by mutableStateOf<Long?>(null); private set
    var signedIn by mutableStateOf(false); private set
    val busy = mutableStateMapOf<String, CloudBusy>()
    val actionFailure = mutableStateMapOf<String, String>()
    var offered by mutableStateOf<Set<CloudAction>>(emptySet()); private set
    val routes = mutableStateListOf<Route>()
    /** The sizes resize takes, and the disk sizes a grow_disk refusal listed. */
    var sizeChoices by mutableStateOf<List<String>>(emptyList()); private set
    var diskChoices by mutableStateOf<List<Int>>(emptyList()); private set
    val teamGateways = mutableStateMapOf<String, CloudTeamGateway>()
    /** An action finished (true) or failed (false): the sheet plays the haptic. */
    var onFeedback: (Boolean) -> Unit = {}
    /** The agent to open once the list loads (opened from a Nous gateway's Manage Agent…). */
    var openHost: String? = null
    /** Called with the dashboard's account when Open is tapped: the app saves it and switches to it. */
    var onConnected: (GatewayAccount) -> Unit = {}

    private var connectedAccount: GatewayAccount? = null
    private var work: Job? = null
    private val actionJobs = HashMap<String, Job>()

    val trimmedName: String get() = name.trim()
    /** Names must differ: after a create that outlasted the wait, the new agent is found by its name. */
    val nameTaken: Boolean get() = agents.any { it.name.equals(trimmedName, ignoreCase = true) }
    val canCreate: Boolean get() = trimmedName.isNotEmpty() && !nameTaken && fields.all { !it.required || !values[it.name].isNullOrEmpty() }
    val sizeField: CloudField? get() = fields.firstOrNull { it.name == "size" }
    val regionField: CloudField? get() = fields.firstOrNull { it.name == "region" }
    val otherFields: List<CloudField> get() = fields.filter { it.name != "size" && it.name != "region" }
    val chosenSize: CloudSize? get() = CloudPrices.size(values["size"])
    val closestRegion: String? get() = regionField?.let { CloudRegions.closest(it.choices) }
    /** Sign-in to the new gateway is running: nothing may close the page halfway. */
    val closable: Boolean get() = phase != Phase.SIGNING_IN && !(phase == Phase.WORKING && steps.any { it.id == "signin" && it.state == Step.State.ACTIVE })

    fun agent(id: String): CloudAgent? = agents.firstOrNull { it.id == id }

    /** The saved gateway that is this agent (same host), if the phone has one. */
    fun savedGateway(agent: CloudAgent): GatewayAccount? {
        val host = agent.host ?: return null
        return gateways.accounts.firstOrNull { net.sitekings.hermeshq.settings.GatewayNaming.host(it.url, port = false) == host }
    }

    fun isSaved(agent: CloudAgent) = savedGateway(agent) != null
    val currentKey: String? get() = gateways.currentKey
    fun isCurrent(agent: CloudAgent) = savedGateway(agent)?.key?.let { it == gateways.currentKey } == true
    fun can(action: CloudAction) = offered.isEmpty() || action in offered

    // ---- Opening, signing in, the list ---------------------------------------------------------------------------

    fun appear() {
        if (phase != Phase.START) return
        if (login.isSignedIn) { signedIn = true; load() }
    }

    fun signIn() {
        if (phase != Phase.START) return
        phase = Phase.SIGNING_IN
        failure = ""
        work = scope.launch {
            try {
                login.signIn()
                signedIn = true
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failure = if (e is PortalError && e.kind == PortalError.Kind.CANCELLED) "" else words(e)
                phase = Phase.START
            }
        }
    }

    fun signOut() {
        work?.cancel()
        login.signOut()
        agents = emptyList(); fields = emptyList(); spend.clear(); failure = ""
        busy.clear(); actionFailure.clear(); routes.clear()
        signedIn = false
        phase = Phase.START
    }

    fun load() {
        phase = Phase.LOADING
        work = scope.launch {
            try {
                val (found, made) = coroutineScope {
                    val list = async { portal.listAgents() }
                    val form = async { portal.createFields() }
                    list.await() to form.await()
                }
                nameLimit = portal.nameLimit()
                agents = found
                net.sitekings.hermeshq.gateways.CloudSleepTracker.update(found) // [all-gateways]
                fields = made
                for (field in made) if (values[field.name] == null) {
                    val near = if (field.name == "region") CloudRegions.closest(field.choices) else null
                    (near ?: field.defaultValue ?: field.choices.takeIf { field.kind == CloudField.Kind.CHOICE }?.firstOrNull())?.let { values[field.name] = it }
                }
                phase = Phase.HOME
                loadSpend(found)
                resumePending(found)
                openHost?.let { host ->
                    openHost = null
                    found.firstOrNull { it.host == host }?.let(::open)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                handle(e)
            }
        }
    }

    /** Pull to refresh on Your Agents: the list again; a failure keeps the rows already shown. */
    suspend fun refresh() {
        if (phase != Phase.HOME) return
        try {
            val found = portal.listAgents()
            agents = found
            net.sitekings.hermeshq.gateways.CloudSleepTracker.update(found) // [all-gateways]
            loadSpend(found)
        } catch (e: PortalError) {
            if (e.kind == PortalError.Kind.SIGNED_OUT) handle(e)
        } catch (e: CloudToolError) {
            // The rows shown stay.
        }
    }

    private fun loadSpend(list: List<CloudAgent>) {
        list.filter { !it.isFailed }.forEach { a -> scope.launch { portal.spend(a.id)?.let { spend[a.id] = it } } }
    }

    /** An agent this phone asked for and stopped waiting on: back to its progress. */
    private fun resumePending(found: List<CloudAgent>) {
        val p = pending.load() ?: return
        val agent = found.firstOrNull(p::matches)
        if (agent == null) {
            if (clock() - p.madeMs > 3_600_000) pending.clear()
            return
        }
        if (agent.isFailed || isSaved(agent)) { pending.clear(); return }
        connect(agent, p)
    }

    fun compose() { if (routes.isEmpty()) routes += Route.Compose }

    fun open(agent: CloudAgent) {
        routes += Route.Agent(agent.id)
        loadDetails(agent)
    }

    /** The actions offered, the sizes resize takes, Team Gateway's state and a live row. */
    fun loadDetails(agent: CloudAgent) {
        scope.launch {
            if (offered.isEmpty()) offered = runCatching { portal.offered() }.getOrDefault(emptySet())
            if (sizeChoices.isEmpty()) sizeChoices = runCatching { portal.sizeChoices() }.getOrDefault(emptyList())
            runCatching { portal.teamGateway(agent.id) }.getOrNull()?.let { teamGateways[agent.id] = it }
            if (busy[agent.id] == null) runCatching { portal.agent(agent.id, live = true) }.getOrNull()?.let(::update)
        }
    }

    /** The variable names known for an agent: Nous's row, and the ones this phone set. */
    fun envNames(agent: CloudAgent): List<String> = (agent.envNames + envStore.load(agent.id)).toSortedSet().toList()

    /** Disk sizes to offer: Nous's when it has said, else the usual steps, all larger than the disk it has. */
    fun diskOffers(agent: CloudAgent): List<Int> {
        val known = agent.diskChoices.ifEmpty { diskChoices.ifEmpty { listOf(10, 20, 40, 80, 160) } }
        return known.filter { it > (agent.diskGb ?: 0) }.sorted()
    }

    /** The sizes the Change Size page offers, the one it has first when Nous doesn't list it. */
    fun resizeChoices(agent: CloudAgent): List<String> {
        val choices = sizeChoices.ifEmpty { CloudPrices.sizes.entries.sortedBy { it.value.perDay }.map { it.key } }
        val current = agent.size.lowercase()
        return if (current.isNotEmpty() && current !in choices) listOf(current) + choices else choices
    }

    fun back() { if (routes.isNotEmpty()) routes.removeAt(routes.lastIndex) }

    /** An existing agent: start it if it's stopped, wait until it answers, sign in. */
    fun connect(agent: CloudAgent, resuming: CloudPending? = null) {
        if (phase != Phase.HOME || busy[agent.id] != null) return
        routes.clear()
        val starts = agent.isStopped && !agent.isSleeping
        val build = resuming != null || (!agent.isReady && !agent.isStopped)
        val list = buildList {
            if (resuming != null) add(Step("create", CloudCopy.STEP_CREATE, Step.State.DONE))
            add(Step("start", when { build -> CloudCopy.stepBuild(agent.name); starts -> CloudCopy.stepStart(agent.name); else -> CloudCopy.STEP_CHECK }))
            add(Step("signin", CloudCopy.STEP_SIGN_IN))
        }
        agentName = agent.name
        begin(if (build) CloudCopy.settingUp(agent.name) else CloudCopy.connecting(agent.name), list, resuming?.madeMs, build)
        connectedSize = agent.size.ifEmpty { resuming?.size }
        work = scope.launch {
            try {
                step("start", Step.State.ACTIVE)
                if (starts) portal.act(CloudAction.START, agent.id)
                val ready = if (agent.isReady) agent else waitUntilReady(agent)
                step("start", Step.State.DONE)
                signInTo(ready)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                handle(e)
            }
        }
    }

    fun create() {
        if (phase != Phase.HOME || !canCreate) return
        val agentName = trimmedName
        connectedSize = values["size"]
        this.agentName = agentName
        begin(CloudCopy.settingUp(agentName), listOf(
            Step("create", CloudCopy.STEP_CREATE), Step("start", CloudCopy.stepBuild(agentName)), Step("signin", CloudCopy.STEP_SIGN_IN),
        ), building = true)
        routes.clear()
        // Remembered before it's sent: if the phone stops waiting, the next visit finds the agent by name and carries on.
        val asked = CloudPending(null, agentName, values["size"], clock())
        pending.save(asked)
        val typed = typedValues()
        work = scope.launch {
            try {
                step("create", Step.State.ACTIVE, CloudCopy.asking(values["region"]?.let(CloudCopy::regionWord)))
                var made: CloudAgent? = try {
                    portal.create(agentName, typed)
                } catch (e: PortalError) {
                    // The answer didn't come back in time, but the create carries on at Portal: never send it again.
                    if (!e.mayHaveRun) throw e
                    null
                }
                if (made == null) made = findCreated(agentName)
                if (made == null) throw CloudToolError("Nous Portal didn’t say which agent it made. Check Nous Portal, then try again.")
                pending.save(asked.copy(id = made.id))
                step("create", Step.State.DONE)
                step("start", Step.State.ACTIVE)
                val ready = if (made.isReady) made else waitUntilReady(made)
                step("start", Step.State.DONE)
                signInTo(ready)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                handle(e)
            }
        }
    }

    /** Done: switch to the new gateway (the host closes the page). */
    fun finish() { connectedAccount?.let(onConnected) }

    fun retry() {
        failure = ""
        if (login.isSignedIn) load() else phase = Phase.START
    }

    /** Close while Nous builds: stop waiting here. The agent carries on; CloudPending brings it back next time. */
    fun leave() {
        work?.cancel(); work = null
        actionJobs.values.forEach { it.cancel() }; actionJobs.clear()
        scope.cancel()
    }

    private fun begin(title: String, list: List<Step>, sinceMs: Long? = null, building: Boolean = false) {
        workTitle = title
        steps = list
        workStartedMs = sinceMs ?: clock()
        this.building = building
        slow = false
        failure = ""
        finishedAtMs = null
        phase = Phase.WORKING
    }

    private fun step(id: String, state: Step.State, detail: String? = null) {
        steps = steps.map {
            if (it.id != id) it else it.copy(
                state = state, detail = if (state == Step.State.DONE) null else detail,
                startedMs = if (state == Step.State.ACTIVE) clock() else it.startedMs,
                finishedMs = if (state == Step.State.DONE) clock() else it.finishedMs,
            )
        }
    }

    private fun detail(id: String, words: String) {
        steps = steps.map { if (it.id == id && it.detail != words) it.copy(detail = words) else it }
    }

    /** The agent a create made, by name; a few minutes for it to show up. */
    private suspend fun findCreated(name: String): CloudAgent? {
        val deadline = clock() + 5 * 60_000
        while (true) {
            try {
                portal.listAgents().firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return it }
            } catch (e: PortalError) {
                if (e.kind != PortalError.Kind.NETWORK) throw e
            }
            if (clock() >= deadline) return null
            delay(5_000)
        }
    }

    /** Polls until the agent answers: up to 30 minutes, "taking longer than usual" after 20. */
    private suspend fun waitUntilReady(agent: CloudAgent): CloudAgent {
        val deadline = clock() + 30 * 60_000
        detail("start", CloudCopy.live(agent))
        while (clock() < deadline) {
            delay(if (building) 5_000 else 3_000)
            if (building && clock() - workStartedMs > 20 * 60_000) slow = true
            val now = portal.agent(agent.id) ?: continue
            detail("start", CloudCopy.live(now))
            if (now.isReady) return now
            if (now.isFailed) throw CloudToolError("${now.name} didn’t start on Nous’s side. Check it on Nous Portal.")
        }
        throw CloudToolError(CloudCopy.STUCK)
    }

    /** Sign in with Nous to the agent's own dashboard. Just after it comes up its address can answer 502 for a few seconds. */
    private suspend fun signInTo(agent: CloudAgent) {
        if (agent.dashboardUrl == null) throw CloudToolError(CloudCopy.STUCK)
        step("signin", Step.State.ACTIVE)
        var attempt = 0
        var account: GatewayAccount? = null
        while (account == null) {
            try {
                account = connector.signIn(agent)
            } catch (e: GatewayError) {
                if (e.code !in RETRIED || attempt >= 6) throw e
                attempt++
                delay(5_000)
            }
        }
        step("signin", Step.State.DONE)
        connectedAgent = agent
        connectedAccount = account
        if (pending.load()?.matches(agent) == true) pending.clear()
        finishedAtMs = clock()
        phase = Phase.SUCCESS
    }

    fun handle(error: Throwable) {
        if (error is GatewayError && error.code == "nous-cancelled") { phase = Phase.HOME; return }
        if (error is PortalError && error.kind == PortalError.Kind.SIGNED_OUT) {
            agents = emptyList()
            signedIn = false
            failure = error.message ?: ""
            routes.clear()
            phase = Phase.START
            return
        }
        failure = words(error)
        routes.clear()
        phase = Phase.FAILED
    }

    private fun typedValues(): Map<String, JsonElement> = buildMap<String, JsonElement> {
        for (field in fields) {
            val raw = this@CloudModel.values[field.name]?.takeIf { it.isNotEmpty() } ?: continue
            when (field.kind) {
                CloudField.Kind.NUMBER -> raw.toDoubleOrNull()?.let { n -> put(field.name, JsonPrimitive(n)) }
                CloudField.Kind.TOGGLE -> put(field.name, JsonPrimitive(raw == "true"))
                CloudField.Kind.CHOICE, CloudField.Kind.TEXT -> put(field.name, JsonPrimitive(raw))
            }
        }
    }

    // ---- Managing an agent that exists ---------------------------------------------------------------------------

    /** A fresher row for one agent. Fields the new row doesn't carry keep what was known. */
    fun update(fresh: CloudAgent) {
        val i = agents.indexOfFirst { it.id == fresh.id }.takeIf { it >= 0 } ?: return
        val old = agents[i]
        val merged = fresh.copy(
            size = fresh.size.ifEmpty { old.size }, region = fresh.region.ifEmpty { old.region },
            diskGb = fresh.diskGb ?: old.diskGb, version = fresh.version.ifEmpty { old.version },
            dashboardUrl = fresh.dashboardUrl ?: if (fresh.isChanging || fresh.isRunning) old.dashboardUrl else null,
            diskChoices = fresh.diskChoices.ifEmpty { old.diskChoices }, envNames = fresh.envNames.ifEmpty { old.envNames },
            relay = fresh.relay ?: old.relay, updateAvailable = fresh.updateAvailable ?: old.updateAvailable,
            canResize = fresh.canResize ?: old.canResize, canGrowDisk = fresh.canGrowDisk ?: old.canGrowDisk,
        )
        if (merged != old) agents = agents.toMutableList().also { it[i] = merged }
    }

    private fun renamed(id: String, to: String) { agents = agents.map { if (it.id == id) it.copy(name = to) else it } }

    private fun drop(id: String) {
        agents = agents.filter { it.id != id }
        spend.remove(id); busy.remove(id)
    }

    fun stop(agent: CloudAgent) = perform(CloudAction.STOP, agent)
    fun start(agent: CloudAgent) = perform(CloudAction.START, agent)
    fun restart(agent: CloudAgent) = perform(CloudAction.RESTART, agent)
    fun destroy(agent: CloudAgent) = perform(CloudAction.DESTROY, agent)

    /** Rename: names stay unique (a create that outlasts its wait finds its agent by name). */
    fun rename(agent: CloudAgent, to: String) {
        val trimmed = to.trim().take(nameLimit)
        if (trimmed.isEmpty() || trimmed == agent.name) return
        if (agents.any { it.id != agent.id && it.name.equals(trimmed, ignoreCase = true) }) { actionFailure[agent.id] = CloudCopy.NAME_TAKEN; return }
        perform(CloudAction.RENAME, agent, mapOf("name" to JsonPrimitive(trimmed)))
    }

    fun resize(agent: CloudAgent, to: String) {
        if (to.lowercase() == agent.size.lowercase()) return
        perform(CloudAction.RESIZE, agent, mapOf("size" to JsonPrimitive(to)))
    }

    fun growDisk(agent: CloudAgent, to: Int) = perform(CloudAction.GROW_DISK, agent, mapOf("disk_gb" to JsonPrimitive(to)))

    fun setTeamGateway(agent: CloudAgent, on: Boolean) =
        perform(CloudAction.SET_FEATURE, agent, mapOf("feature_key" to JsonPrimitive("relay"), "enabled" to JsonPrimitive(on)))

    /** The value goes to Nous only: never logged, never kept on the phone (only the name is). */
    fun setVariable(agent: CloudAgent, name: String, value: String) =
        perform(CloudAction.UPDATE_ENV, agent, mapOf("env" to kotlinx.serialization.json.JsonObject(mapOf(name to JsonPrimitive(value)))))

    fun removeVariable(agent: CloudAgent, name: String) =
        perform(CloudAction.UPDATE_ENV, agent, mapOf("deleted_keys" to kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(name)))))

    /**
     * `update_image`, with a "latest" version or image only when Portal's schema clearly offers one. [progress]
     * ([update-flow]): what Nous says, for the Update sheet.
     */
    fun updateHermes(agent: CloudAgent, progress: ((CloudUpdateSignal) -> Unit)? = null) {
        if (busy[agent.id] != null) {
            progress?.invoke(CloudUpdateSignal.Failed("${agent.name} is busy with something else. Try again when it’s done."))
            return
        }
        scope.launch {
            val extra = CloudUpdateImage.latest(runCatching { portal.fields(CloudAction.UPDATE_IMAGE) }.getOrDefault(emptyList()))
            perform(CloudAction.UPDATE_IMAGE, agent, extra, progress)
        }
    }

    /**
     * [update-flow] The agent's own Hermes version (its `/api/status`), for the Update sheet's before and after: set by
     * the screen that owns the saved gateways (their sign-ins), null when it can't be read. Portal's rows carry none.
     */
    var hermesVersion: (suspend (CloudAgent) -> String?)? = null

    /** [update-flow] The shared Update sheet: it reads the agent's own Hermes, asks, then follows Nous's update. */
    fun askUpdate(agent: CloudAgent) {
        net.sitekings.hermeshq.ui.more.HermesUpdateCenter.updateCloud(
            id = agent.id, name = agent.name,
            read = { hermesVersion?.invoke(agent) },
            go = { onSignal -> updateHermes(agent, onSignal) },
        )
    }

    /** One action: sent once (a timed-out answer is never re-sent), then the agent is watched until it settles. */
    fun perform(action: CloudAction, agent: CloudAgent, extra: Map<String, JsonElement> = emptyMap(), progress: ((CloudUpdateSignal) -> Unit)? = null) {
        if (busy[agent.id] != null) return
        val enabling = (extra["enabled"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
        busy[agent.id] = CloudBusy(action, CloudCopy.doing(action, enabling), clock())
        actionFailure.remove(agent.id)
        val wasUp = agent.isReady || agent.isRunning || agent.isSleeping
        val saved = savedGateway(agent)
        actionJobs[agent.id] = scope.launch {
            try {
                try {
                    portal.act(action, agent.id, extra)?.let(::update)
                } catch (e: PortalError) {
                    if (!e.mayHaveRun) throw e
                }
                progress?.invoke(CloudUpdateSignal.Asked)
                settle(action, agent, wasUp, extra, progress)
                finished(action, agent, extra, saved)
                progress?.invoke(CloudUpdateSignal.Ready)
            } catch (e: CancellationException) {
                busy.remove(agent.id)
                // Hermes Cloud closed while Nous worked: the update carries on there, but this run can't follow it.
                progress?.invoke(CloudUpdateSignal.Failed(CloudCopy.stillWorking(agent.name)))
                throw e
            } catch (e: Throwable) {
                busy.remove(agent.id)
                actionJobs.remove(agent.id)
                progress?.invoke(CloudUpdateSignal.Failed(words(e)))
                if (e is PortalError && e.kind == PortalError.Kind.SIGNED_OUT) { handle(e); return@launch }
                if (action == CloudAction.GROW_DISK) diskSizes(words(e))?.let { diskChoices = it }
                actionFailure[agent.id] = words(e)
                onFeedback(false)
                // What it got to, so the card doesn't keep a half-done state under the error.
                runCatching { portal.agent(agent.id) }.getOrNull()?.let(::update)
            }
        }
    }

    /** Until the action shows: stopped for stop; up and answering for start and restart; gone from the list for delete. */
    private suspend fun settle(action: CloudAction, agent: CloudAgent, wasUp: Boolean, extra: Map<String, JsonElement>,
                               progress: ((CloudUpdateSignal) -> Unit)? = null) {
        when (action) {
            CloudAction.RENAME -> {
                (extra["name"] as? JsonPrimitive)?.content?.let { renamed(agent.id, it) }
                runCatching { portal.agent(agent.id) }.getOrNull()?.let(::update)
                return
            }
            CloudAction.SET_FEATURE -> {
                delay(1_000)
                val found = runCatching { portal.teamGateway(agent.id) }.getOrNull()
                val on = (extra["enabled"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
                when {
                    found != null -> teamGateways[agent.id] = found
                    on != null -> teamGateways[agent.id] = CloudTeamGateway(on, teamGateways[agent.id]?.platforms.orEmpty())
                }
                runCatching { portal.agent(agent.id, live = true) }.getOrNull()?.let(::update)
                return
            }
            CloudAction.DESTROY -> {
                val deadline = clock() + 5 * 60_000
                while (clock() < deadline) {
                    try {
                        if (portal.listAgents().none { it.id == agent.id }) return
                    } catch (e: PortalError) {
                        if (e.kind != PortalError.Kind.NETWORK) throw e
                    }
                    delay(3_000)
                }
                throw CloudToolError(CloudCopy.stillWorking(agent.name))
            }
            else -> Unit
        }
        val wantsUp = action == CloudAction.START || action == CloudAction.RESTART || (wasUp && action != CloudAction.STOP)
        val started = clock()
        val deadline = started + (if (action == CloudAction.STOP) 5 else 20) * 60_000L
        var sawChange = false
        delay(2_000)
        while (clock() < deadline) {
            // Portal's live status reads the machine and can drop while Nous stops and starts it: keep watching.
            val now = try {
                portal.agent(agent.id, live = true)
            } catch (e: PortalError) {
                if (e.kind != PortalError.Kind.NETWORK) throw e
                delay(4_000)
                continue
            } ?: throw CloudToolError("Nous Portal doesn’t list ${agent.name} any more.")
            update(now)
            if (now.isChanging || !now.isReady) sawChange = true
            val words = CloudCopy.settling(action, now, wantsUp)
            busy[agent.id]?.let { busy[agent.id] = it.copy(words = words) }
            progress?.invoke(CloudUpdateSignal.Settling(words))
            if (now.isFailed) throw CloudToolError("${now.name} didn’t come back on Nous’s side. Check it on Nous Portal.")
            if (action == CloudAction.STOP) {
                if (now.isStopped) return
            } else if (wantsUp) {
                // A restart can answer before the machine goes down: settled once it was seen down, or after 15 s up.
                if (now.isReady && (!action.restarts || sawChange || clock() - started > 15_000)) return
            } else if (now.isStopped || now.isReady) return
            delay(4_000)
        }
        throw CloudToolError(CloudCopy.stillWorking(agent.name))
    }

    private fun finished(action: CloudAction, agent: CloudAgent, extra: Map<String, JsonElement>, saved: GatewayAccount?) {
        busy.remove(agent.id)
        actionJobs.remove(agent.id)
        when (action) {
            CloudAction.DESTROY -> {
                drop(agent.id)
                envStore.save(emptyList(), agent.id)
                if (pending.load()?.matches(agent) == true) pending.clear()
                routes.clear()
                // The deleted agent's saved gateway goes too, unless HQ is using it.
                if (saved != null && saved.key != gateways.currentKey) gateways.remove(saved.key)
            }
            CloudAction.RENAME -> {
                // The saved gateway keeps a name given on the phone; one that was still the agent's old name follows it.
                val newName = (extra["name"] as? JsonPrimitive)?.content
                if (saved != null && newName != null && (saved.label.isNullOrBlank() || saved.label == agent.name)) gateways.rename(saved.key, newName)
            }
            CloudAction.UPDATE_ENV -> {
                val added = (extra["env"] as? kotlinx.serialization.json.JsonObject)?.keys.orEmpty()
                val gone = (extra["deleted_keys"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty().toSet()
                val names = (envStore.load(agent.id) + added).filter { it !in gone }
                agents = agents.map { if (it.id == agent.id) it.copy(envNames = it.envNames.filter { n -> n !in gone }) else it }
                envStore.save(names, agent.id)
            }
            else -> Unit
        }
        if (action != CloudAction.DESTROY) this.agent(agent.id)?.let { loadSpend(listOf(it)) }
        onFeedback(true)
    }

    /** Test and preview states: agents and fields as Portal might list them, nothing sent. */
    internal fun show(phase: Phase, agents: List<CloudAgent> = this.agents, fields: List<CloudField> = this.fields) {
        this.agents = agents
        this.fields = fields
        signedIn = phase != Phase.START
        this.phase = phase
    }

    internal fun showWork(title: String, steps: List<Step>, startedMs: Long, building: Boolean, agentName: String) {
        workTitle = title; this.steps = steps; workStartedMs = startedMs; this.building = building; this.agentName = agentName
        phase = Phase.WORKING
    }

    internal fun showSuccess(agent: CloudAgent, size: String?) {
        connectedAgent = agent; connectedSize = size; agentName = agent.name; finishedAtMs = clock(); phase = Phase.SUCCESS
    }

    internal fun showFailure(words: String) { failure = words; phase = Phase.FAILED }

    companion object {
        /** A sign-in to a just-started agent that answers these is tried again (a 502 for a few seconds). */
        private val RETRIED = setOf("unreachable", "timeout", "gateway-error", "not-hermes", "unavailable")

        /** Disk sizes a grow_disk refusal lists ("one of 10, 20, 50 GB"): offered next time instead of the usual steps. */
        fun diskSizes(message: String): List<Int>? {
            val lower = message.lowercase()
            if (!lower.contains("gb") && !lower.contains("disk")) return null
            val numbers = Regex("[0-9]+").findAll(message).mapNotNull { it.value.toIntOrNull() }.filter { it in 1..4096 }.toSortedSet().toList()
            return numbers.takeIf { it.size >= 2 }
        }

        fun words(error: Throwable): String = when (error) {
            is PortalError -> error.message?.takeIf { it.isNotEmpty() } ?: "Nous Portal had a problem. Try again."
            is CloudToolError -> error.message ?: "Nous Portal refused that."
            is GatewayError -> error.friendly.ifEmpty { "Something went wrong. Try again." }
            else -> "Something went wrong. Try again."
        }
    }
}

/** [update-flow] What Nous says while an agent updates (CloudModel → the Update sheet's run). */
sealed class CloudUpdateSignal {
    data object Asked : CloudUpdateSignal()
    data class Settling(val words: String) : CloudUpdateSignal()
    data object Ready : CloudUpdateSignal()
    data class Failed(val reason: String) : CloudUpdateSignal()
}
