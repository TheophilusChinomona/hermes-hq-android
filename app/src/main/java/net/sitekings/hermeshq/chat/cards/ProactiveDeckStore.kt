package net.sitekings.hermeshq.chat.cards

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.chat.cards.ProactiveDeckCards.PendingAction
import net.sitekings.hermeshq.chat.cards.ProactiveDeckCards.States

/**
 * [proactive-deck] What you did with a bot's deck cards, kept on this device per bot (`account|profile`) and told to the
 * plugin (the iPhone's ProactiveDeckStore):
 * - the plugin learns that this app draws the deck (`PUT …/cards`, once per bot a run), then the started, hidden and
 *   expired cards are read back (`GET …/tasks/states`) so the phone and other devices stay in step;
 * - a Hide is kept here first and sent at once (`POST …/tasks/<id>/hide`); one that didn't get through waits and goes
 *   out the next time the chat opens;
 * - right after a Hide, "Hidden · Fewer like this" shows for 5 seconds, with Undo when the plugin can take a Hide back
 *   (0.8.0 and later, `POST …/tasks/<id>/unhide`) or the Hide never left this device.
 * Start is not sent from here: the chat message is the start (the plugin records it when its turn reaches it).
 *
 * All of it runs on [scope] (the main thread in the app), so it needs no locking.
 */
class ProactiveDeckStore(private val prefs: SharedPreferences, private val scope: CoroutineScope) {
    /** The plugin's REST routes for one bot; a status and a body, or an exception when there was no answer at all. */
    fun interface Client {
        suspend fun rest(method: String, path: String, query: List<Pair<String, String>>): Pair<Int, String>
    }

    private class HideOffer(val id: String, val local: Boolean, val timer: Job?)

    private val statesByScope = HashMap<String, States>()
    private val waitingByScope = HashMap<String, List<PendingAction>>()
    private val announced = HashSet<String>()
    private val missing = HashSet<String>()
    private val sending = HashSet<String>()
    private val inFlight = HashMap<String, PendingAction>()
    private val versionByScope = HashMap<String, String>()
    private val unhideMissing = HashSet<String>()
    private val offers = HashMap<String, HideOffer>()

    private val _revision = MutableStateFlow(0)
    /** Goes up whenever what the decks show changes: the chat draws them again. */
    val revision: StateFlow<Int> = _revision

    init {
        fun read(key: String): Map<String, List<String>> = runCatching {
            (HermesJson.parseToJsonElement(prefs.getString(key, null) ?: "{}") as JsonObject).mapValues { e ->
                (e.value as? JsonArray)?.mapNotNull { CardText.str(it) } ?: emptyList()
            }
        }.getOrDefault(emptyMap())
        val started = read(STARTED_KEY); val hidden = read(HIDDEN_KEY); val expired = read(EXPIRED_KEY)
        for (s in started.keys + hidden.keys + expired.keys) {
            statesByScope[s] = States(started[s] ?: emptyList(), hidden[s] ?: emptyList(), expired[s] ?: emptyList())
        }
        for ((s, list) in read(WAITING_KEY)) list.mapNotNull(PendingAction::of).takeIf { it.isNotEmpty() }?.let { waitingByScope[s] = it }
    }

    /** The started, hidden and expired cards the decks are drawn with, which deck is newest, and the Hide pill. */
    fun rowsInput(messages: List<ChatMessage>, queued: List<String>, scope: String): ProactiveDeckCards.RowsInput {
        val kept = statesByScope[scope] ?: States()
        val started = ProactiveDeckCards.startedIds(messages, queued) + kept.started
        val hidden = kept.hidden.toSet() - started
        val offer = offers[scope]?.takeIf { it.id in hidden }
        return ProactiveDeckCards.RowsInput(
            startedIds = started, hiddenIds = hidden, expiredIds = kept.expired.toSet() - started - hidden,
            newestDeck = ProactiveDeckCards.newestDeckRowId(messages), undoId = offer?.id,
            canUndo = offer != null && (offer.local || canUndoHide(scope)),
        )
    }

    fun states(scope: String): States = statesByScope[scope]?.copy() ?: States()
    fun waiting(scope: String): List<PendingAction> = waitingByScope[scope] ?: emptyList()

    /** Hidden cards whose Hide this device has handed over (none waiting or on its way). */
    fun settledHidden(scope: String): Set<String> {
        val busy = waiting(scope).filter { !it.start }.map { it.id }.toMutableSet()
        inFlight[scope]?.let { if (!it.start) busy += it.id }
        return states(scope).hidden.toSet() - busy
    }

    fun mergeRemoteStates(remote: Map<String, ProactiveDeckCards.CardStatus>, scope: String): Boolean = change(scope) { it.merge(remote) }

    /** Cards the plugin has pending again after an Undo elsewhere: back here too (only from a plugin that can undo). */
    fun mergeTakenBack(ids: Set<String>, settled: Set<String>, scope: String): Boolean {
        if (!ProactiveDeckCards.supportsUnhide(versionByScope[scope])) return false
        val back = ids intersect settled intersect settledHidden(scope)
        if (back.isEmpty()) return false
        return change(scope) { s -> back.sorted().fold(false) { c, id -> s.unhide(id) || c } }
    }

    fun noteVersion(version: String?, scope: String) {
        version?.trim()?.takeIf { it.isNotEmpty() }?.let { versionByScope[scope] = it }
    }

    fun canUndoHide(scope: String): Boolean = scope !in unhideMissing && ProactiveDeckCards.supportsUnhide(versionByScope[scope])

    private fun change(scope: String, body: (States) -> Boolean): Boolean {
        val s = statesByScope[scope]?.copy() ?: States()
        if (!body(s)) return false
        statesByScope[scope] = s
        fun save(key: String, pick: (States) -> List<String>) =
            prefs.edit().putString(key, JsonObject(statesByScope.mapValues { e -> JsonArray(pick(e.value).map(::JsonPrimitive)) }).toString()).apply()
        save(STARTED_KEY) { it.started }; save(HIDDEN_KEY) { it.hidden }; save(EXPIRED_KEY) { it.expired }
        _revision.value++
        return true
    }

    private fun setWaiting(actions: List<PendingAction>, scope: String) {
        if (actions.isEmpty()) waitingByScope.remove(scope) else waitingByScope[scope] = actions
        prefs.edit().putString(WAITING_KEY, JsonObject(waitingByScope.mapValues { e -> JsonArray(e.value.map { JsonPrimitive(it.stored) }) }).toString()).apply()
    }

    // ---- Hide and Undo ----

    /**
     * A Hide from the chat's deck: hidden here and told to the plugin at once (it waits when there is no signal), then
     * "Hidden · Fewer like this" shows for [ProactiveDeckCards.UNDO_MILLIS] ([timed] false: until the next Hide, for a
     * screen reader). With no [client] (the demo) nothing is sent and Undo stays on this device.
     */
    fun hide(id: String, scope: String, client: Client?, query: List<Pair<String, String>>, timed: Boolean = true) {
        closeHideOffer(scope)
        change(scope) { it.hide(id) }
        if (client != null) {
            setWaiting(ProactiveDeckCards.queueing(PendingAction(id, false), waiting(scope)), scope)
            this.scope.launch { sendWaiting(client, query, scope) }
        }
        val timer = if (!timed) null else this.scope.launch {
            delay(ProactiveDeckCards.UNDO_MILLIS)
            if (offers[scope]?.id == id) closeHideOffer(scope)
        }
        offers[scope] = HideOffer(id, client == null, timer)
        _revision.value++
    }

    /** The pill goes (its time is up, a newer Hide or an Undo came, or the chat closed). */
    fun closeHideOffer(scope: String) {
        val offer = offers.remove(scope) ?: return
        offer.timer?.cancel()
        _revision.value++
    }

    /**
     * Takes a Hide back. One that hasn't gone out is dropped (nothing sent); with no client nothing ever was. One the
     * plugin has stays hidden until it answers the Undo: [onChanged] true once it is back (pending, or settled as
     * expired), false when the plugin would not take it back (an older plugin's 404, a refusal, no answer).
     */
    fun undoHide(id: String, scope: String, client: Client?, query: List<Pair<String, String>>, onChanged: (Boolean) -> Unit) {
        if (offers[scope]?.id == id) closeHideOffer(scope)
        if (id !in states(scope).hidden) return onChanged(false)
        val hide = PendingAction(id, false)
        if (hide in waiting(scope) && inFlight[scope] != hide) {
            setWaiting(waiting(scope) - hide, scope)
            change(scope) { it.unhide(id) }
            return onChanged(true)
        }
        if (client == null) { change(scope) { it.unhide(id) }; return onChanged(true) }
        this.scope.launch {
            var tries = 0
            while (inFlight[scope] == hide && tries < 100) { delay(100); tries++ }
            if (hide in waiting(scope) && inFlight[scope] != hide) {
                setWaiting(waiting(scope) - hide, scope)
                change(scope) { it.unhide(id) }
                return@launch onChanged(true)
            }
            val answer = runCatching { client.rest("POST", ProactiveDeckCards.taskPath(id, "unhide"), query) }.getOrNull()
            if (answer == null || answer.first !in 200..299) {
                if (answer?.first == 404) unhideMissing += scope
                return@launch onChanged(false)
            }
            if (ProactiveDeckCards.unhiddenStatus(answer.second) == ProactiveDeckCards.CardStatus.EXPIRED) {
                change(scope) { s -> val unhid = s.unhide(id); s.expire(id) || unhid }
            } else {
                change(scope) { it.unhide(id) }
            }
            onChanged(true)
        }
    }

    // ---- Talking to the plugin ----

    /** The announcement (`PUT …/cards`) and the version once a run, then what waits, then the state sync. */
    fun sync(client: Client, query: List<Pair<String, String>>, scope: String) {
        if (scope in missing) return
        this.scope.launch {
            if (scope !in announced) {
                val put = runCatching { client.rest("PUT", ProactiveDeckCards.CARDS_PATH, query) }.getOrNull()
                if (put?.first == 404) { missing += scope; return@launch }
                if (put != null && put.first in 200..299) announced += scope
                if (versionByScope[scope] == null) {
                    runCatching { client.rest("GET", "${ProactiveDeckCards.PLUGIN_ROUTE}/status", query) }.getOrNull()
                        ?.takeIf { it.first in 200..299 }?.let { noteVersion(version(it.second), scope) }
                }
            }
            sendWaiting(client, query, scope)
            val settled = settledHidden(scope)
            val answer = runCatching { client.rest("GET", ProactiveDeckCards.STATES_PATH, query + ("limit" to ProactiveDeckCards.STATES_LIMIT.toString())) }.getOrNull()
                ?: return@launch
            if (answer.first == 404) { missing += scope; return@launch }
            if (answer.first !in 200..299) return@launch
            val (states, complete) = ProactiveDeckCards.parseStates(answer.second) ?: return@launch
            mergeRemoteStates(states, scope)
            mergeTakenBack(ProactiveDeckCards.takenBack(states, complete, settled), settled, scope)
        }
    }

    /** Sends what waits, oldest first; an action answered (done, or refused for good) is dropped, one unanswered stays. */
    suspend fun sendWaiting(client: Client, query: List<Pair<String, String>>, scope: String) {
        if (!sending.add(scope)) return
        try {
            while (true) {
                val action = waiting(scope).firstOrNull() ?: break
                inFlight[scope] = action
                val answer = runCatching { client.rest("POST", ProactiveDeckCards.taskPath(action.id, if (action.start) "start" else "hide"), query) }.getOrNull()
                if (answer == null || !(answer.first in 200..299 || refusedForGood(answer.first))) return
                inFlight.remove(scope)
                setWaiting(waiting(scope) - action, scope)
            }
        } finally { sending.remove(scope); inFlight.remove(scope) }
    }

    companion object {
        private const val HIDDEN_KEY = "hermes.proactive.deck.hidden.v1"
        private const val STARTED_KEY = "hermes.proactive.deck.started.v1"
        private const val WAITING_KEY = "hermes.proactive.deck.waiting.v1"
        private const val EXPIRED_KEY = "hermes.proactive.deck.expired.v1"

        /** The gateway answered, and asking again would get the same answer (not a sign-in, a timeout or a busy server). */
        fun refusedForGood(status: Int): Boolean = status in 400..499 && status !in setOf(401, 403, 408, 425, 429)

        /** `version` from a `/status` answer. */
        fun version(body: String): String? = runCatching { CardText.str((HermesJson.parseToJsonElement(body) as JsonObject)["version"]) }.getOrNull()

        @Volatile private var shared: ProactiveDeckStore? = null

        /** The app's one store (decks of every chat), on the main thread. */
        fun get(context: Context): ProactiveDeckStore = shared ?: synchronized(this) {
            shared ?: ProactiveDeckStore(
                context.applicationContext.getSharedPreferences("proactive-deck", Context.MODE_PRIVATE),
                CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate),
            ).also { shared = it }
        }
    }
}
