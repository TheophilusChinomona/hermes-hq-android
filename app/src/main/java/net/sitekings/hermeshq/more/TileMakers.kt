package net.sitekings.hermeshq.more

import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.net.GatewayError

/**
 * A bot at work on a tile in a chat of its own (upstream `TileMaker`): New Tile, Change…, Duplicate…, Keep Updated…, a
 * live tile's button and the turn after a roll back. The chat is hidden from every list; the Tiles page shows the work,
 * and its tile's Open Chat goes there. What came of it is said through [TileMakers.outcomes].
 */
class TileMaker internal constructor(
    val id: Long,
    val profile: String,
    val botName: String,
    val work: Work,
) {
    sealed class Work {
        /** The words the person gave. */
        abstract val what: String

        data class New(override val what: String, val size: Tiles.Size?, val schedule: TileSchedule, val page: String?, val prompt: String? = null) : Work()
        data class Change(val pinId: String, val path: String, val name: String, override val what: String, val sessionId: String) : Work()
        /** A hidden ask about a tile whose answer changes it in place: a button, a roll back, Keep Updated… */
        data class Act(val pinId: String, val path: String, val name: String, override val what: String, val prompt: String, val sessionId: String) : Work()
    }

    val pinId: String? get() = (work as? Work.Change)?.pinId ?: (work as? Work.Act)?.pinId
    val isChange: Boolean get() = work is Work.Change
    val acting: Boolean get() = work is Work.Act

    /** The row's title while it works. */
    val title: String get() = when (val w = work) {
        is Work.New -> w.what
        is Work.Change -> "${w.name}: ${w.what}"
        is Work.Act -> "Updating ${w.name}: ${w.what}"
    }

    /** "Starting…", then "Working…". */
    val status = MutableStateFlow("Starting…")
    /** The chat it works in, once the gateway made it. */
    @Volatile var storedId: String? = null
        internal set
    internal var session: ChatSession? = null
    internal var job: Job? = null

    fun cancel() {
        session?.stop()
        job?.cancel()
        TileMakers.remove(this)
    }
}

object TileMakers {
    /** How long an ask may take to start (a refused send, a gateway away) before it is given up. */
    const val START_GRACE_MS = 40_000L
    /** How long a turn that ended with no page waits for its reply to be read. */
    const val REPLY_GRACE_MS = 12_000L

    sealed class Outcome {
        /** A short line over the page (upstream PagesHUD). */
        data class Hud(val words: String, val failed: Boolean = false) : Outcome()
        /** A question or problem in the chat: Not Now / Open Chat (and Try Again). */
        data class Offer(val title: String, val words: String, val storedId: String?, val profile: String, val retry: (() -> Unit)? = null) : Outcome()
        /** A tile's page changed: read it again. */
        data class Redraw(val pinId: String?) : Outcome()
    }

    private val _working = MutableStateFlow<List<TileMaker>>(emptyList())
    val working: StateFlow<List<TileMaker>> = _working
    private val _outcomes = MutableSharedFlow<Outcome>(extraBufferCapacity = 16)
    val outcomes: SharedFlow<Outcome> = _outcomes
    private var next = 1L

    fun workingOn(pinId: String): TileMaker? = _working.value.firstOrNull { it.pinId == pinId }

    internal fun remove(maker: TileMaker) { _working.value = _working.value.filter { it !== maker } }

    /** New Tile (and Duplicate…, with its own prompt): the bot makes the page, and the app pins it. */
    fun start(model: AppModel, profile: String, botName: String, what: String, size: Tiles.Size?, schedule: TileSchedule, page: String?, prompt: String? = null) =
        launch(model, TileMaker(next++, profile, botName, TileMaker.Work.New(what, size, schedule, page, prompt)))

    /** Change…: in the tile's own chat when it has one, else a new one. */
    fun change(model: AppModel, pin: Tiles.Pin, path: String, name: String, botName: String, what: String) =
        launch(model, TileMaker(next++, pin.profile, botName, TileMaker.Work.Change(pin.id, path, name, what, pin.sessionId)))

    /** A hidden ask that changes the tile in place (a button, after a roll back, Keep Updated…). */
    fun act(model: AppModel, pin: Tiles.Pin, path: String, name: String, botName: String, what: String, prompt: String) =
        launch(model, TileMaker(next++, pin.profile, botName, TileMaker.Work.Act(pin.id, path, name, what, prompt, pin.sessionId)))

    private fun launch(model: AppModel, maker: TileMaker): TileMaker {
        _working.value = _working.value + maker
        maker.job = model.scope.launch {
            try {
                run(model, maker)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val words = MoreWire.reason(e)
                _outcomes.tryEmit(when (val w = maker.work) {
                    is TileMaker.Work.New -> TileMakers.Outcome.Offer("Couldn’t Make the Tile",
                        "${maker.botName} stopped with a problem: ${TileAsks.firstLine(words)} Open the chat to see what happened.", maker.storedId, maker.profile)
                    is TileMaker.Work.Change -> TileMakers.Outcome.Offer("Couldn’t Change ${w.name}",
                        "${maker.botName} stopped with a problem: ${TileAsks.firstLine(words)} Open the chat to see what happened, or ask again.",
                        maker.storedId, maker.profile)
                    is TileMaker.Work.Act -> TileMakers.Outcome.Hud("Couldn’t Update ${w.name}", failed = true)
                })
            } finally {
                remove(maker)
                maker.storedId?.let { model.leaveChat(it, maker.profile) }
            }
        }
        return maker
    }

    private suspend fun run(model: AppModel, maker: TileMaker) {
        val conn = model.connection ?: throw GatewayError("signed-out", "Not connected.")
        val work = maker.work
        val own = when (work) { is TileMaker.Work.Change -> work.sessionId; is TileMaker.Work.Act -> work.sessionId; else -> "" }
        val stored = own.ifEmpty { TaskChats.createHidden(conn, maker.profile) }
        maker.storedId = stored
        val session = model.chat(stored, maker.profile, "New Chat")
        maker.session = session
        withTimeoutOrNull(20_000) { session.state.first { !it.loading } }
        val before = session.state.value.messages.map { it.id }.toSet()
        val asked = System.currentTimeMillis() / 1000.0

        // [tile-versions] What shows now is kept first, so a change can be rolled back.
        val disk = GatewayTileDisk(conn.http, maker.profile)
        val pinId = maker.pinId
        if (work is TileMaker.Work.Change) {
            runCatching { TileVersionStore(disk, work.path).note(TileVersion.Kind.OUTSIDE, null) }
            noteChat(model, work.pinId, stored, own.isEmpty())
        }
        if (work is TileMaker.Work.Act) noteChat(model, work.pinId, stored, own.isEmpty())

        session.send(when (work) {
            is TileMaker.Work.New -> work.prompt ?: TileAsks.prompt(work.what, work.size, work.schedule)
            is TileMaker.Work.Change -> TileAsks.changePrompt(work.path, work.what)
            is TileMaker.Work.Act -> work.prompt
        })
        fun replies(): List<ChatMessage> = session.state.value.messages.filter { it.id !in before && (it.timestamp ?: Double.MAX_VALUE) >= asked - 5 }
        fun handedOver(): String? = TileAsks.pagePath(replies().filter { it.role == ChatMessage.Role.ASSISTANT }.joinToString("\n") { it.text })
        fun problem(): String? = replies().lastOrNull { it.error != null }?.error

        // Started: the chat runs, or a reply is already in.
        val started = withTimeoutOrNull(START_GRACE_MS) {
            session.state.first { it.busy || replies().any { m -> m.role == ChatMessage.Role.ASSISTANT || m.error != null } }
        } != null
        if (started) {
            maker.status.value = "Working…"
            session.state.first { !it.busy }
        }
        // A turn that ended before its reply was read waits a moment for it.
        if (!maker.acting && started && handedOver() == null && problem() == null) {
            var waited = 0L
            for (wait in listOf(1_000L, 2_000L, 3_000L, 6_000L)) {
                delay(wait); waited += wait
                session.refreshTail()
                if (handedOver() != null || problem() != null || waited >= REPLY_GRACE_MS) break
            }
        }
        val problem = problem()
        when (work) {
            is TileMaker.Work.Act -> {
                _outcomes.tryEmit(Outcome.Redraw(pinId))
                if (problem != null) _outcomes.tryEmit(Outcome.Hud("Couldn’t Update ${work.name}", failed = true))
            }
            is TileMaker.Work.Change -> {
                _outcomes.tryEmit(Outcome.Redraw(pinId))
                runCatching { TileVersionStore(disk, work.path).note(TileVersion.Kind.CHANGED, work.what) }.getOrNull()?.let { list ->
                    if (list.current > 0) notePin(model, work.pinId, mapOf("version" to JsonPrimitive(list.current)))
                }
                when {
                    problem != null -> _outcomes.tryEmit(Outcome.Offer("Couldn’t Change ${work.name}",
                        "${maker.botName} stopped with a problem: ${TileAsks.firstLine(problem)} Open the chat to see what happened, or ask again.",
                        stored, maker.profile, retry = { change(model, work, maker.botName) }))
                    handedOver() == null -> _outcomes.tryEmit(Outcome.Offer("${maker.botName} Needs You",
                        "${maker.botName} didn’t say the change is done. It may have a question for you. Open the chat to see what it said.", stored, maker.profile))
                    else -> _outcomes.tryEmit(Outcome.Hud("${work.name} Changed"))
                }
            }
            is TileMaker.Work.New -> {
                val path = handedOver()
                if (path == null) {
                    _outcomes.tryEmit(if (problem != null) Outcome.Offer("Couldn’t Make the Tile",
                        "${maker.botName} stopped with a problem: ${TileAsks.firstLine(problem)} Open the chat to see what happened.", stored, maker.profile)
                    else Outcome.Offer("${maker.botName} Needs You", "${maker.botName} didn’t hand over a tile yet. Open the chat to see what it said.", stored, maker.profile))
                    return
                }
                val record = TilePins.record(maker.profile, path, path.substringAfterLast('/'), stored, "New Chat", work.size, work.page, System.currentTimeMillis() / 1000.0)
                try {
                    TilesApi(model).edit { pins -> TilePins.adding(pins, record) }
                } catch (e: GatewayError) {
                    if (e.code != "pins-full") throw e
                    _outcomes.tryEmit(Outcome.Offer("${maker.botName} Needs You", "${e.message} Your new page is in the chat.", stored, maker.profile))
                    return
                }
                // A new tile's page is its Version 1.
                runCatching { TileVersionStore(disk, path).note(TileVersion.Kind.MADE, work.what) }.getOrNull()?.let { list ->
                    if (list.current > 0) notePin(model, Tiles.key(maker.profile, path), mapOf("version" to JsonPrimitive(list.current)))
                }
                _outcomes.tryEmit(Outcome.Redraw(null))
                _outcomes.tryEmit(Outcome.Hud("Your New Tile Is Pinned"))
            }
        }
    }

    private fun change(model: AppModel, w: TileMaker.Work.Change, botName: String) {
        launch(model, TileMaker(next++, profileOf(w.pinId), botName, w.copy(sessionId = "")))
    }

    private fun profileOf(pinId: String) = pinId.substringBefore('\u001F')

    /** [tile-chats] The tile's Open Chat goes to the chat its bot worked on it in (only a new one is noted). */
    private suspend fun noteChat(model: AppModel, pinId: String, stored: String, fresh: Boolean) {
        if (!fresh) return
        runCatching { notePin(model, pinId, TilePins.chatFields(stored, "", System.currentTimeMillis() / 1000.0)) }
    }

    suspend fun notePin(model: AppModel, pinId: String, fields: Map<String, kotlinx.serialization.json.JsonElement?>) {
        TilesApi(model).edit { pins -> TilePins.patching(pins, pinId, fields) }
    }
}
