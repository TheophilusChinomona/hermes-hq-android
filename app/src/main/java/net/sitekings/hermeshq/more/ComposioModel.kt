package net.sitekings.hermeshq.more

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Bot

/**
 * More › Composio's state (upstream `App/ConnectApps/ComposioModel.swift`, spec 3x-capabilities §10): setup with the
 * owner's key (pasted, or the one a bot on the gateway holds), the connected and popular apps, search, which bots use
 * the apps, connecting an app, and Remove Composio. Setup never writes to the gateway; turning a bot on does.
 */
class ComposioModel(private val app: AppModel, context: Context, val keys: ComposioKeys = ComposioKeys(context.applicationContext)) {
    sealed class Phase {
        data object Loading : Phase()
        data object Setup : Phase()
        data object Ready : Phase()
        data class Failed(val reason: String) : Phase()
    }
    data class Notice(val title: String, val message: String, val isError: Boolean)
    sealed class BotState {
        data object On : BotState()
        data object Off : BotState()
        data class Failed(val on: Boolean, val reason: String) : BotState()
    }

    val client = ComposioClient(keys)
    private val prefs = context.applicationContext.getSharedPreferences("composio", Context.MODE_PRIVATE)
    private val api get() = app.connection?.let(::ComposioApi)
    private val accountId get() = app.connection?.http?.account?.key ?: ""

    var phase by mutableStateOf<Phase>(Phase.Loading)
    var session by mutableStateOf<ComposioSession?>(null)
    var record by mutableStateOf<Composio.Record?>(null)
    var setupNotice by mutableStateOf<Notice?>(null)
    var settingUp by mutableStateOf(false)
    var gatewayKeyProfile by mutableStateOf<String?>(null)
    var connected by mutableStateOf<List<ComposioToolkit>?>(null)
    var connectedError by mutableStateOf<String?>(null)
    var popular by mutableStateOf<List<ComposioToolkit>?>(null)
    var query by mutableStateOf("")
        private set
    var results by mutableStateOf<List<ComposioToolkit>?>(null)
    var searchError by mutableStateOf<String?>(null)
    var botStates by mutableStateOf<Map<String, BotState>?>(null)
    var botBusy by mutableStateOf(setOf<String>())
    var applyingAll by mutableStateOf(false)
    var botsNotice by mutableStateOf<Notice?>(null)
    private var searchJob: Job? = null

    val bots: List<Bot> get() = app.roster.value.bots.filter { !it.meta.hidden }.let { b -> b.filter { it.isDefault } + b.filter { !it.isDefault } }
    val allBots get() = record?.allBots == true
    val onBots get() = bots.filter { botStates?.get(it.profile) == BotState.On }
    val userId get() = record?.userId ?: session?.userId?.ifEmpty { null } ?: cached?.first ?: ""

    private val cacheKey get() = "session.$accountId"
    private val cached: Pair<String, String>?
        get() = prefs.getString(cacheKey, null)?.split('\u0000')?.takeIf { it.size == 2 }?.let { it[0] to it[1] }
    private fun cache(s: ComposioSession, user: String) = prefs.edit().putString(cacheKey, user + '\u0000' + s.id).apply()

    // ---- Opening ----------------------------------------------------------------------------------------------------

    suspend fun start() {
        phase = Phase.Loading
        if (!keys.status().first) { phase = Phase.Setup; findGatewayKey(); return }
        try {
            val rec = runCatching { api?.record() }.getOrNull()
            record = rec
            val user = rec?.userId ?: cached?.first ?: Composio.newUserId()
            val known = rec?.sessionId?.ifEmpty { null } ?: cached?.second
            val made = sessionFor(user, known)
            session = made
            cache(made, user)
            phase = Phase.Ready
            coroutineScope { launch { loadHome() }; launch { loadBots() } }
        } catch (e: CancellationException) { throw e } catch (e: ComposioError) {
            when (e.kind) {
                ComposioError.Kind.BAD_KEY, ComposioError.Kind.NO_KEY -> {
                    phase = Phase.Setup
                    setupNotice = Notice("Key Not Accepted", "Composio didn’t accept the key saved on this phone. Paste a new one below.", true)
                }
                ComposioError.Kind.NETWORK -> phase = Phase.Failed("${e.message}. Check your connection, then try again.")
                else -> phase = Phase.Failed(e.message)
            }
        }
    }

    private suspend fun sessionFor(user: String, known: String?): ComposioSession {
        if (!known.isNullOrEmpty()) {
            try { return client.readSession(known) } catch (e: ComposioError) { if (e.kind != ComposioError.Kind.NOT_FOUND) throw e }
        }
        return client.createSession(user)
    }

    /** Whether a bot on this gateway already has Composio (shows "Use the Key on Your Gateway"). */
    private suspend fun findGatewayKey() {
        val api = api ?: return
        for (bot in bots.take(12)) {
            if (runCatching { api.server(bot.profile) }.getOrNull() != null) { gatewayKeyProfile = bot.profile; return }
        }
    }

    // ---- Setup (never writes to the gateway) ------------------------------------------------------------------------

    /** [typed] null: the key a bot on the gateway holds. A key Composio refuses is never saved. */
    suspend fun setUp(typed: String?) {
        if (settingUp) return
        settingUp = true
        setupNotice = null
        try {
            var key = typed?.trim() ?: ""
            if (typed == null) {
                val profile = gatewayKeyProfile
                val revealed = try { profile?.let { api?.revealKey(it) } } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    fail("Couldn’t Set Up Composio", MoreWire.reason(e)); return
                }
                if (revealed.isNullOrEmpty()) { fail("Couldn’t Set Up Composio", "No bot on your gateway holds a Composio key now. Paste yours instead."); return }
                key = revealed
            }
            if (!ComposioKeys.plausible(key)) { fail("Key Not Accepted", "That doesn’t look like a Composio key."); return }
            try {
                val rec = runCatching { api?.record() }.getOrNull()
                record = rec
                val user = rec?.userId ?: cached?.first ?: Composio.newUserId()
                val made = client.check(key, user, rec?.sessionId ?: cached?.second)
                keys.save(key)
                session = made
                cache(made, user)
                phase = Phase.Ready
                coroutineScope { launch { loadHome() }; launch { loadBots() } }
            } catch (e: ComposioError) {
                fail(if (e.kind == ComposioError.Kind.BAD_KEY) "Key Not Accepted" else "Couldn’t Set Up Composio", e.message)
            }
        } finally { settingUp = false }
    }

    private fun fail(title: String, message: String) { setupNotice = Notice(title, message, true) }

    // ---- Home ---------------------------------------------------------------------------------------------------------

    suspend fun loadHome() {
        val s = session ?: return
        connectedError = null
        try {
            val all = mutableListOf<ComposioToolkit>()
            var cursor = ""
            for (i in 0 until 10) {
                val page = client.toolkits(s.id, cursor = cursor, limit = 50, connectedOnly = true)
                all += page.items.filter { t -> t.connected && all.none { it.slug == t.slug } }
                cursor = page.next
                if (cursor.isEmpty()) break
            }
            connected = all.sortedBy { it.name.lowercase() }
        } catch (e: CancellationException) { throw e } catch (e: ComposioError) {
            connectedError = e.message
            if (connected == null) connected = emptyList()
        }
        popular = try {
            val order = ComposioCatalog.popular.withIndex().associate { it.value to it.index }
            client.toolkits(s.id, slugs = ComposioCatalog.popular, limit = 30).items.sortedBy { order[it.slug] ?: 99 }
        } catch (e: CancellationException) { throw e } catch (e: ComposioError) { popular ?: emptyList() }
    }

    val popularShown: List<ComposioToolkit>
        get() {
            val taken = connected.orEmpty().map { it.slug }.toSet()
            return popular.orEmpty().filter { it.slug !in taken }.take(ComposioCatalog.POPULAR_SHOWN)
        }

    /** Search, 300 ms after the last keystroke; an answer for an older query is dropped. */
    fun search(text: String) {
        query = text
        searchJob?.cancel()
        searchError = null
        val q = text.trim()
        val s = session
        if (q.isEmpty() || s == null) { results = null; return }
        results = null
        searchJob = app.scope.launch {
            delay(300)
            try { results = client.toolkits(s.id, search = q, limit = 30).items } catch (e: CancellationException) { throw e } catch (e: ComposioError) {
                searchError = e.message; results = emptyList()
            }
        }
    }

    fun toolkit(slug: String): ComposioToolkit? =
        connected.orEmpty().firstOrNull { it.slug == slug } ?: popular.orEmpty().firstOrNull { it.slug == slug } ?: results.orEmpty().firstOrNull { it.slug == slug }

    // ---- Bots ---------------------------------------------------------------------------------------------------------

    suspend fun loadBots() {
        val api = api ?: run { botStates = emptyMap(); return }
        runCatching { api.record() }.getOrNull()?.let { record = it }
        val states = (botStates ?: emptyMap()).toMutableMap()
        bots.map { it.profile }.chunked(3).forEach { slice ->
            val answers = coroutineScope { slice.map { id -> async { id to runCatching { api.server(id) != null }.getOrNull() } }.awaitAll() }
            for ((id, on) in answers) {
                if (on == null) continue
                if (states[id] is BotState.Failed && !on) continue
                states[id] = if (on) BotState.On else BotState.Off
            }
        }
        botStates = states
    }

    fun setBot(profile: String, on: Boolean) {
        if (profile in botBusy) return
        botBusy = botBusy + profile
        app.scope.launch {
            try { apply(profile, on) } finally { botBusy = botBusy - profile }
        }
    }

    /** One bot, independent of the others: a failure shows on its row only. */
    private suspend fun apply(profile: String, on: Boolean) {
        val api = api ?: return
        val s = session ?: return
        try {
            if (on) {
                val key = keys.read() ?: throw ComposioError.noKey
                api.turnOn(profile, key, s.mcpUrl)
                if (record == null) {
                    val fresh = Composio.Record(s.userId.ifEmpty { cached?.first ?: Composio.newUserId() }, s.id, false)
                    api.write(fresh)
                    record = fresh
                }
            } else api.turnOff(profile)
            botStates = (botStates ?: emptyMap()) + (profile to if (on) BotState.On else BotState.Off)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            val reason = (e as? ComposioError)?.message ?: MoreWire.reason(e)
            botStates = (botStates ?: emptyMap()) + (profile to BotState.Failed(on, reason))
        }
    }

    fun setAllBots(on: Boolean) {
        val api = api ?: return
        val s = session ?: return
        if (applyingAll) return
        applyingAll = true
        botsNotice = null
        app.scope.launch {
            try {
                val next = (record ?: Composio.Record(s.userId.ifEmpty { cached?.first ?: Composio.newUserId() }, s.id, false)).copy(allBots = on, sessionId = s.id)
                try { api.write(next) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    botsNotice = Notice("Couldn’t Change All Bots", MoreWire.reason(e), true); return@launch
                }
                record = next
                if (!on) return@launch
                val pending = bots.map { it.profile }.filter { botStates?.get(it) != BotState.On }
                pending.chunked(3).forEach { slice ->
                    botBusy = botBusy + slice
                    coroutineScope { slice.map { id -> async { apply(id, true) } }.awaitAll() }
                    botBusy = botBusy - slice.toSet()
                }
                val failed = pending.count { botStates?.get(it) is BotState.Failed }
                if (failed > 0) botsNotice = Notice(if (failed == 1) "1 Bot Not Updated Yet" else "$failed Bots Not Updated Yet",
                    "HQ tries them again the next time it opens. Each one says why below.", false)
            } finally { applyingAll = false }
        }
    }

    // ---- Remove -------------------------------------------------------------------------------------------------------

    /** Turns every bot off, clears the record and forgets the key; null when all of it worked, else why not. */
    suspend fun remove(): String? {
        var reason: String? = null
        val api = api
        if (api != null) {
            if (botStates == null) loadBots()
            bots.map { it.profile }.filter { botStates?.get(it) != BotState.Off }.forEach { id ->
                try { api.turnOff(id) } catch (e: CancellationException) { throw e } catch (e: Exception) { reason = MoreWire.reason(e) }
            }
            try { api.write(null) } catch (e: CancellationException) { throw e } catch (e: Exception) { reason = reason ?: MoreWire.reason(e) }
        } else reason = "the gateway isn’t connected"
        keys.clear()
        prefs.edit().remove(cacheKey).apply()
        session = null; record = null; connected = null; popular = null; botStates = null; results = null
        phase = Phase.Setup
        setupNotice = reason?.let {
            Notice("Removed From This Phone Only", "HQ couldn’t update every bot ($it). If Capabilities › Connectors still lists “composio” on a bot, remove it there.", false)
        }
        return reason
    }

    /** "Used by All Bots" / "No Bots Use Your Apps Yet" / "Used by Hermes and Scout", its second line, and whether it asks to choose. */
    val botsRow: Triple<String, String, Boolean>
        get() {
            if (botStates == null) return Triple("Checking Bots…", "", false)
            val total = bots.size
            val on = onBots
            val count = if (total == 1) "1 bot" else "$total bots"
            if (allBots) return Triple("Used by All Bots", "$count, including new ones", false)
            if (on.isEmpty()) return Triple("No Bots Use Your Apps Yet", "Choose Bots", true)
            return Triple("Used by ${ComposioCatalog.nameList(on.map { it.name })}", "${on.size} of $count", false)
        }
}

/**
 * One app's Connect (upstream `ComposioConnect`): a Connect Link opened once in a browser tab (never a web view), then
 * the account read until Composio says it is active. Android has no callback address registered, so the link is made
 * without one (as upstream does when Composio refuses a callback) and the check starts when the owner comes back.
 */
class ComposioConnect {
    enum class Phase { IDLE, LINK, SIGN_IN, CHECKING }
    sealed class Outcome {
        data object Connected : Outcome()
        data class Failed(val reason: String) : Outcome()
        data object Unfinished : Outcome()
        data object NeedsOwnApp : Outcome()
    }

    var phase by mutableStateOf(Phase.IDLE)
    var outcome by mutableStateOf<Outcome?>(null)
    private var accountId: String? = null

    val label: String?
        get() = when (phase) {
            Phase.IDLE -> null
            Phase.LINK -> "Opening…"
            Phase.SIGN_IN -> "Signing In…"
            Phase.CHECKING -> "Checking…"
        }

    /** Makes the link and returns the page to open, or null with [outcome] set. */
    suspend fun begin(client: ComposioClient, session: String, slug: String, alias: String? = null): String? {
        if (phase != Phase.IDLE) return null
        outcome = null
        phase = Phase.LINK
        val link = try { client.link(session, slug, alias) } catch (e: CancellationException) { phase = Phase.IDLE; throw e } catch (e: ComposioError) {
            phase = Phase.IDLE
            outcome = if (ComposioClient.isOwnAppRefusal(e)) Outcome.NeedsOwnApp else Outcome.Failed(e.message)
            return null
        }
        val url = ComposioClient.connectLink(link.redirectUrl)
        if (url == null || link.accountId.isEmpty()) { phase = Phase.IDLE; outcome = Outcome.Failed(ComposioError.problem.message); return null }
        accountId = link.accountId
        phase = Phase.SIGN_IN
        return url.toString()
    }

    /** Back from the browser: the account is read every second for up to [waitMs]. */
    suspend fun finish(client: ComposioClient, waitMs: Long = 20_000) {
        val id = accountId ?: return
        if (phase != Phase.SIGN_IN) return
        phase = Phase.CHECKING
        val deadline = System.currentTimeMillis() + waitMs
        try {
            while (true) {
                try {
                    val account = client.account(id)
                    if (account.isActive) { outcome = Outcome.Connected; return }
                    if (account.status == "FAILED" || account.status == "EXPIRED") {
                        outcome = Outcome.Failed(account.reason.ifEmpty { "The sign-in didn’t finish. Try again." }); return
                    }
                } catch (e: ComposioError) {
                    if (e.kind == ComposioError.Kind.NOT_FOUND) { outcome = Outcome.Failed("Composio lost this sign-in. Try again."); return }
                }
                if (System.currentTimeMillis() >= deadline) { outcome = Outcome.Unfinished; return }
                delay(1_000)
            }
        } finally { phase = Phase.IDLE; accountId = null }
    }
}
