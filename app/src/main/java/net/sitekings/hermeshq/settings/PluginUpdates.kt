package net.sitekings.hermeshq.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import net.sitekings.hermeshq.net.RpcException
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/** One plugin Hermes says has a newer version (`plugins.manage list` → `update_available`). */
data class PluginUpdate(val profile: String, val bot: String, val name: String, val from: String, val to: String?)

/**
 * What the last check found (upstream `AddOnReminder` + `PluginUpdateReminder`): the main bot's add-on state, the
 * other bots without the add-on, and plugins with an update.
 */
data class PluginReport(
    val main: AddOnNeed? = null,
    val lacking: List<String> = emptyList(),
    val updates: List<PluginUpdate> = emptyList(),
) {
    enum class AddOnNeed { MISSING, OUTDATED }

    val addOnTitle: String?
        get() = when {
            main == AddOnNeed.MISSING -> "Add-on Needed"
            main != null || lacking.isNotEmpty() -> "Add-on Update Available"
            else -> null
        }

    val addOnFooter: String?
        get() = when {
            main == AddOnNeed.MISSING -> "Hermes needs a small add-on so HQ can alert you while it’s closed and bots can ask you things on a card."
            main == AddOnNeed.OUTDATED -> "Hermes’s add-on for HQ is out of date, so some alerts and features don’t work."
            lacking.isNotEmpty() -> {
                val one = lacking.size == 1
                "${PluginWords.names(lacking)} ${if (one) "doesn’t" else "don’t"} have Hermes’s add-on for HQ yet, so ${if (one) "its" else "their"} approvals and questions can’t reach you."
            }
            else -> null
        }

    /** Plugin names with an update, once each. */
    val updateNames: List<String> get() = updates.map { PluginWords.title(it.name) }.distinct()

    val pluginTitle: String?
        get() = when (updateNames.size) { 0 -> null; 1 -> "Plugin Update Available"; else -> "${updateNames.size} Plugin Updates Available" }

    val pluginFooter: String?
        get() = updateNames.takeIf { it.isNotEmpty() }?.let { n ->
            if (n.size == 1) "${n[0]} has a newer version." else "${PluginWords.names(n)} have newer versions."
        }
}

object PluginWords {
    const val AUTO_FOOTER = "Checks your bots for plugin updates after launch. Turn off on slow gateways to check only when you ask or open Plugins."

    /** "Weather Now" for weather-now. */
    fun title(name: String): String = name.split('-', '_').filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

    /** "A, B and 2 more" (upstream `AddOnReminder.names`). */
    fun names(names: List<String>): String {
        val shown = names.take(2)
        val rest = names.size - shown.size
        if (rest > 0) return shown.joinToString(", ") + " and $rest more"
        return if (shown.size == 2) "${shown[0]} and ${shown[1]}" else shown.firstOrNull() ?: ""
    }

    /** "0.9.12" ≥ "0.9.9"; a missing part is 0 and an unreadable version too old. */
    fun versionAtLeast(version: String, minimum: String): Boolean {
        fun parts(t: String) = t.trim().split('.').map { it.toIntOrNull() }.takeIf { p -> p.isNotEmpty() && p.none { it == null } }?.map { it!! }
        val have = parts(version) ?: return false
        val need = parts(minimum) ?: return false
        for (i in 0 until maxOf(have.size, need.size)) {
            val a = have.getOrElse(i) { 0 }; val b = need.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return true
    }
}

/** Reads every bot's plugin list, one at a time, and keeps what it found for the Settings rows. */
object PluginWatch {
    const val PUSH = "hermes-hq-push"
    const val EVERY_BOT_VERSION = "0.9.93"
    const val WANTED_VERSION = "0.9.94"
    private val OWN = setOf(PUSH, "hermes-hq-browser", "dispatch-push", "dispatch-browser")

    private val _report = MutableStateFlow<PluginReport?>(null)
    val report: StateFlow<PluginReport?> = _report
    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking
    private var checkedAccount: String? = null

    /** The quiet check after Settings opens: once per account per launch, and only when Check Automatically is on. */
    fun checkQuietly(model: AppModel, prefs: AppPrefs) {
        val account = model.connection?.http?.account?.key ?: return
        if (checkedAccount == account || !prefs.pluginAutoCheck(account)) return
        checkedAccount = account
        model.scope.launch { runCatching { check(model) } }
    }

    suspend fun check(model: AppModel) {
        val conn = model.connection ?: return
        if (_checking.value) return
        _checking.value = true
        try {
            val bots = model.roster.value.bots
            val updates = mutableListOf<PluginUpdate>()
            var main: PluginReport.AddOnNeed? = null
            val lacking = mutableListOf<String>()
            val ordered = bots.sortedBy { if (it.isDefault || it.profile == "default") 0 else 1 }
            for (bot in ordered) {
                val list = try { list(conn, bot.profile) } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    continue   // A failed read says nothing either way.
                }
                val push = list.firstOrNull { it.str("name") == PUSH }
                val isMain = bot.isDefault || bot.profile == "default"
                if (isMain) {
                    main = when {
                        push == null -> PluginReport.AddOnNeed.MISSING
                        !PluginWords.versionAtLeast(push.str("version") ?: "", WANTED_VERSION) -> PluginReport.AddOnNeed.OUTDATED
                        else -> null
                    }
                } else if (main == null && !hasPush(push)) {
                    lacking += bot.name
                }
                list.forEach { row ->
                    val name = row.str("name") ?: return@forEach
                    if (row.bool("update_available") == true && name !in OWN) {
                        updates += PluginUpdate(bot.profile, bot.name, name, row.str("version") ?: "", row.str("catalog_version") ?: row.str("update_target")?.take(7))
                    }
                }
            }
            _report.value = PluginReport(main, if (main == null) lacking else emptyList(), updates)
        } finally {
            _checking.value = false
        }
    }

    internal fun hasPush(row: JsonObject?): Boolean =
        row != null && row.str("status") == "enabled" && PluginWords.versionAtLeast(row.str("version") ?: "", EVERY_BOT_VERSION)

    internal suspend fun list(conn: net.sitekings.hermeshq.net.GatewayConnection, profile: String): List<JsonObject> {
        val answer = conn.call("plugins.manage", buildJsonObject { put("action", "list"); put("profile", profile) }, 30_000).asObj()
        val rows = answer?.get("plugins") as? JsonArray ?: throw IllegalStateException("No plugin list")
        return rows.mapNotNull { it.asObj() }
    }

    /** `plugins.manage {action: update, name, profile}`; an answer of `ok: false` says why. */
    suspend fun update(model: AppModel, u: PluginUpdate) {
        val conn = model.connection ?: throw IllegalStateException("Not connected to your gateway.")
        val answer = conn.call("plugins.manage", buildJsonObject {
            put("action", "update"); put("name", u.name); put("profile", u.profile)
        }, 180_000).asObj()
        if (answer?.bool("ok") == false) throw SettingsRefused(answer.str("error") ?: answer.str("message") ?: "Hermes didn’t update it.")
        _report.value = _report.value?.let { r -> r.copy(updates = r.updates - u) }
    }

    /** Signed out or switched: the next account starts fresh. */
    fun forget() { _report.value = null; checkedAccount = null }
}

// ---- The add-on install (upstream `PushSetupOffer.installDirectly` + `AddOnUpdate`) ---------------------------------

enum class AddOnStepState { Pending, Active, Done, Skipped }
data class AddOnStep(val title: String, val detail: String? = null, val state: AddOnStepState = AddOnStepState.Pending)

/** What the install shows: the headline, one line, the four steps, and whether it is still working or watching. */
data class AddOnRun(
    val headline: String,
    val line: String?,
    val steps: List<AddOnStep>,
    val working: Boolean,
    val failed: Boolean = false,
    /** Installed; the owner restarts Hermes and the page watches the status route (while it is open). */
    val watching: Boolean = false,
)

/** The question before it starts: the headline, why, the button, and the planned steps. */
data class AddOnAsk(val headline: String, val why: String, val button: String, val steps: List<AddOnStep>)

/**
 * Puts Hermes's push add-on in from the app with `plugins.manage` (spec 3x-addon §B3 steps 5.1-5.6): the main bot, then
 * every other bot's own copy, the old name removed, the version read back and the status route looked at. Hermes then
 * restarts; upstream asks the main bot to do that from its chat, which this app can't (no helper sends a chat message
 * from Settings), so the owner restarts and the app watches the route.
 */
object AddOnInstall {
    private const val APP = "HQ"
    private const val OLD = "dispatch-push"
    private const val SOURCE = "mrcharlesiv/hermes-hq-plugins/hermes-hq-push"
    private const val OWNER_RESTARTS = "You do it on Hermes’s computer. The app waits for it."
    private const val TOO_OLD_LINE = "This Hermes is too old to add plugins, so notifications can’t be set up yet. Update Hermes on that computer, then try again from Settings › Notifications."
    private const val UNREACHABLE_LINE = "Hermes didn’t answer. It may be restarting. Try again in a moment."
    private const val FOUR_MINUTES = 4 * 60_000L
    private const val FIFTEEN_MINUTES = 15 * 60_000L

    private val _run = MutableStateFlow<AddOnRun?>(null)
    val run: StateFlow<AddOnRun?> = _run
    private var job: Job? = null
    private var target: Target? = null

    private class Target(val want: String, val mainReplaced: Boolean, val profiles: List<String>, val main: String, val version: String?)

    private sealed interface Route { data object Down : Route; data object Outdated : Route; data class Live(val version: String) : Route }

    fun ask(report: PluginReport, model: AppModel): AddOnAsk? {
        val need = report.main ?: if (report.lacking.isNotEmpty()) PluginReport.AddOnNeed.OUTDATED else return null
        val missing = report.main == PluginReport.AddOnNeed.MISSING
        val bots = model.roster.value.bots
        val installDetail = if (report.main != null) "For all ${bots.size} bots" else "For ${PluginWords.names(report.lacking)}"
        val plural = report.main != null && bots.size > 1 || report.lacking.size > 1
        val why = when {
            missing -> "$APP works through a small add-on in Hermes. It alerts you while the app is closed and lets bots ask you things on a card."
            need == PluginReport.AddOnNeed.OUTDATED && report.main != null ->
                "$APP works through a small add-on in Hermes. This version of the app needs a newer one, or some alerts and features won’t work."
            else -> {
                val one = report.lacking.size == 1
                "${PluginWords.names(report.lacking)} ${if (one) "doesn’t" else "don’t"} have the add-on yet, so ${if (one) "its" else "their"} alerts and questions can’t reach you."
            }
        }
        return AddOnAsk(
            headline = if (missing) "Set Up the Add-on?" else "Update the Add-on?",
            why = why,
            button = if (missing) "Set Up" else "Update",
            steps = steps(missing, plural).mapIndexed { i, st -> if (i == 1) st.copy(detail = installDetail) else if (i == 2) st.copy(detail = OWNER_RESTARTS) else st },
        )
    }

    private fun steps(missing: Boolean, plural: Boolean) = listOf(
        AddOnStep("Check Hermes"),
        AddOnStep(if (missing) "Install the add-on" else "Install the update"),
        AddOnStep("Restart Hermes"),
        AddOnStep(if (plural) "Check they’re on" else "Check it’s on"),
    )

    fun dismiss(model: AppModel) {
        if (_run.value?.working == true) return
        _run.value = null; target = null
        model.scope.launch { runCatching { PluginWatch.check(model) } }
    }

    fun start(model: AppModel, report: PluginReport) {
        if (_run.value != null) return
        val missing = report.main == PluginReport.AddOnNeed.MISSING
        val plural = report.main != null && model.roster.value.bots.size > 1 || report.lacking.size > 1
        _run.value = AddOnRun("Checking Hermes…", null, steps(missing, plural).mapIndexed { i, s -> if (i == 0) s.copy(state = AddOnStepState.Active) else s }, working = true)
        job = model.scope.launch {
            try { install(model, report, missing) } catch (e: Exception) {
                if (e is CancellationException) throw e
                end(AddOnRun("Couldn’t Reach Hermes", UNREACHABLE_LINE, _run.value?.steps.orEmpty(), working = false, failed = true))
            }
        }
    }

    private fun step(i: Int, state: AddOnStepState, detail: String? = null) {
        val r = _run.value ?: return
        _run.value = r.copy(steps = r.steps.mapIndexed { n, s -> if (n == i) s.copy(state = state, detail = detail ?: s.detail) else s })
    }

    private fun detail(i: Int, text: String?) {
        val r = _run.value ?: return
        _run.value = r.copy(steps = r.steps.mapIndexed { n, s -> if (n == i) s.copy(detail = text) else s })
    }

    private fun headline(text: String) { _run.value = _run.value?.copy(headline = text) }
    private fun end(run: AddOnRun) { _run.value = run }

    private fun fail(title: String, line: String) =
        end(AddOnRun(title, line, _run.value?.steps.orEmpty(), working = false, failed = true))

    private suspend fun install(model: AppModel, report: PluginReport, missing: Boolean) {
        val conn = model.connection ?: return fail("Couldn’t Reach Hermes", UNREACHABLE_LINE)
        val bots = model.roster.value.bots
        val main = bots.firstOrNull { it.isMainBot }
            ?: return fail("Couldn’t Start the Update", "Couldn’t find the main bot on Hermes. Open Bots and try again.")
        val mainName = main.name
        val replacesMain = report.main != null
        val others = bots.filter { !it.isMainBot }
        val want = if (replacesMain) PluginWatch.WANTED_VERSION else PluginWatch.EVERY_BOT_VERSION

        // 5.1 The plugin manager answers on the main bot's list.
        val listed = try { PluginWatch.list(conn, "default") } catch (e: RpcException) {
            return if (e.code == -32601 || e.message.contains("unknown method", ignoreCase = true)) fail("Update Hermes First", TOO_OLD_LINE) else unavailable()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return fail("Couldn’t Reach Hermes", UNREACHABLE_LINE)
        }
        step(0, AddOnStepState.Done)
        headline(if (missing) "Setting Up…" else "Updating…")
        step(1, AddOnStepState.Active)

        // 5.2 The main bot, then 5.3 every other bot that needs its own copy.
        val total = (if (replacesMain) 1 else 0) + others.size
        var index = 0
        var probe: String? = null
        if (replacesMain) {
            index++; detail(1, "$mainName · $index of $total")
            if (!installCopy(conn, "default")) return unavailable()
            if (listed.any { it.str("name") == OLD }) removeOld(conn, "default")
            probe = "default"
        }
        var added = 0; var missed = 0
        for (bot in others) {
            index++; detail(1, "${bot.name} · $index of $total")
            val theirs = try { PluginWatch.list(conn, bot.profile) } catch (e: Exception) { if (e is CancellationException) throw e; continue }
            if (PluginWatch.hasPush(theirs.firstOrNull { it.str("name") == PluginWatch.PUSH })) continue
            if (!installCopy(conn, bot.profile)) { missed++; continue }
            if (theirs.any { it.str("name") == OLD }) removeOld(conn, bot.profile)
            added++
            if (probe == null) probe = bot.profile
        }
        // 5.4 Only other bots needed it and none of theirs went in.
        if (!replacesMain && added == 0 && missed > 0) return unavailable()

        // 5.5 The version Hermes got.
        var version: String? = null
        probe?.let { p ->
            version = runCatching { PluginWatch.list(conn, p) }.getOrNull()?.firstOrNull { it.str("name") == PluginWatch.PUSH }?.str("version")
            val have = version
            if (have != null && !PluginWords.versionAtLeast(have, want)) {
                step(1, AddOnStepState.Done)
                return end(AddOnRun(
                    "Add-on $want Isn’t Out Yet",
                    "This version of the app needs add-on $want, but the newest one out is $have, and Hermes has it now. Nothing needs restarting. Some new features won’t work until $want is out.",
                    _run.value?.steps.orEmpty(), working = false, failed = true,
                ))
            }
        }

        // 5.6 Its routes, up to four looks, two seconds apart.
        detail(1, "Checking it loaded")
        var loaded = false
        for (n in 0 until 4) {
            val live = route(conn)
            if (live is Route.Live && PluginWords.versionAtLeast(live.version, want)) { loaded = true; break }
            delay(2_000)
        }
        step(1, AddOnStepState.Done)
        detail(1, null)
        // Routes up and no other bot's copy added: nothing to restart.
        if (loaded && added == 0) return ready(model, version)
        // The owner restarts Hermes; the page watches the route for it.
        target = Target(want, replacesMain, bots.map { it.profile }, mainName, version)
        step(2, AddOnStepState.Active, OWNER_RESTARTS)
        end(AddOnRun(
            "Restart Hermes to Finish",
            "The add-on is installed. Now restart Hermes on its computer (hermes dashboard or hermes serve, and the gateway if it runs on its own). The app finishes once it’s back.",
            _run.value?.steps.orEmpty(), working = false, watching = true,
        ))
    }

    private fun unavailable() = fail(
        "Couldn’t Install the Add-on",
        "Hermes wouldn’t take it from the app. Install it from Hermes on your computer (hermes plugins install $SOURCE --enable), then restart Hermes.",
    )

    private suspend fun ready(model: AppModel, version: String?) {
        step(1, AddOnStepState.Done)
        step(2, AddOnStepState.Skipped, "Not needed")
        step(3, AddOnStepState.Done)
        end(AddOnRun(
            version?.let { "Add-on $it Is On" } ?: "Add-on Set Up",
            "Hermes has the newest add-on for $APP, and every bot has its own copy.",
            _run.value?.steps.orEmpty(), working = false,
        ))
        runCatching { PluginWatch.check(model) }
    }

    /** `plugins.manage install` (forced, enabled): Hermes still refuses a "dangerous" scan. False when it won't. */
    private suspend fun installCopy(conn: net.sitekings.hermeshq.net.GatewayConnection, profile: String): Boolean {
        val answer = try {
            conn.call("plugins.manage", buildJsonObject {
                put("action", "install"); put("profile", profile); put("identifier", SOURCE); put("force", true); put("enable", true)
            }, 120_000).asObj()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return false
        }
        return (answer?.bool("ok") == true || answer?.str("plugin_name") != null || answer?.str("name") != null) && answer.bool("consent_required") != true
    }

    private suspend fun removeOld(conn: net.sitekings.hermeshq.net.GatewayConnection, profile: String) {
        runCatching { conn.call("plugins.manage", buildJsonObject { put("action", "remove"); put("name", OLD); put("profile", profile) }, 60_000) }
    }

    /** `GET /api/plugins/hermes-hq-push/status`, else the legacy route; the live add-on version when current. */
    private suspend fun route(conn: net.sitekings.hermeshq.net.GatewayConnection): Route = try {
        val a = conn.http.request("GET", "/api/plugins/${PluginWatch.PUSH}/status", timeoutS = 15)
        when {
            a.status in 200..299 -> a.json().asObj()?.str("pluginVersion")?.let { Route.Live(it) } ?: Route.Outdated
            a.status == 404 -> {
                val legacy = conn.http.request("GET", "/api/plugins/$OLD/status", timeoutS = 15)
                if (legacy.status in 200..299) Route.Outdated else Route.Down
            }
            else -> Route.Down
        }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        Route.Down
    }

    /**
     * After the owner restarts Hermes: the status route every 3 s for 4 minutes, then every 20 s up to 15, while the
     * page is open. Up means answering at the wanted version, and (when only other bots' copies were added) after it
     * was seen down once, since the main copy answered before the restart.
     */
    suspend fun watch(model: AppModel) {
        val t = target ?: return
        val conn = model.connection ?: return
        val began = System.nanoTime()
        var sawDown = false
        while (true) {
            val elapsed = (System.nanoTime() - began) / 1_000_000
            if (elapsed > FIFTEEN_MINUTES) break
            val live = route(conn)
            if (live is Route.Live && PluginWords.versionAtLeast(live.version, t.want) && (t.mainReplaced || sawDown)) return verify(model, t)
            if (live !is Route.Live) sawDown = true
            delay(if (elapsed < FOUR_MINUTES) 3_000 else 20_000)
        }
        target = null
        step(2, AddOnStepState.Pending)
        fail("Notifications Aren’t Set Up Yet", "Hermes hasn’t restarted with the add-on. Restart it on its computer, then update again from Settings › Notifications.")
    }

    private suspend fun verify(model: AppModel, t: Target) {
        val conn = model.connection ?: return
        target = null
        step(1, AddOnStepState.Done); step(2, AddOnStepState.Done)
        _run.value = _run.value?.copy(headline = "Almost Done…", line = null, working = true, watching = false)
        step(3, AddOnStepState.Active, "Checking each bot’s copy")
        val bots = model.roster.value.bots.filter { it.profile in t.profiles }
        val lacking = mutableListOf<String>()
        for (bot in bots.filter { !it.isMainBot }) {
            val list = try { PluginWatch.list(conn, bot.profile) } catch (e: Exception) { if (e is CancellationException) throw e; continue }
            if (!PluginWatch.hasPush(list.firstOrNull { it.str("name") == PluginWatch.PUSH })) lacking += bot.name
        }
        if (lacking.isNotEmpty()) {
            val one = lacking.size == 1
            step(3, AddOnStepState.Pending)
            return fail(
                "${PluginWords.names(lacking)} ${if (one) "Still Needs It" else "Still Need It"}",
                "Hermes restarted with the add-on, but ${if (one) "that bot’s own copy" else "those bots’ own copies"} didn’t go in. Try again, or ask ${t.main} in its chat.",
            )
        }
        ready(model, t.version)
    }
}

/** The Add-on row's page: what's missing and on which bots, and the install. */
@Composable
fun AddOnPage(model: AppModel, onBack: () -> Unit) {
    val report by PluginWatch.report.collectAsState()
    val checking by PluginWatch.checking.collectAsState()
    val run by AddOnInstall.run.collectAsState()
    val scope = rememberCoroutineScope()
    val watching = run?.watching == true
    LaunchedEffect(watching) { if (watching) AddOnInstall.watch(model) }
    SettingsPage(if (run != null) "Add-on" else report?.addOnTitle ?: "Add-on", onBack) {
        val r = report
        val live = run
        when {
            live != null -> {
                group("run", header = live.headline, footer = live.line) {
                    live.steps.forEach { StepRow(it) }
                }
                if (live.working) item { SectionFooter("You can close this. The update keeps going.") }
                else group("done") { ActionRow("Done") { AddOnInstall.dismiss(model) } }
            }
            r?.addOnFooter == null -> item { SectionFooter(if (checking) "Checking Hermes…" else "Every bot has Hermes’s add-on for HQ.") }
            else -> {
                group("addon", footer = r.addOnFooter) {
                    if (r.main != null) InfoRow(model.botFor("default")?.name ?: "Hermes", if (r.main == PluginReport.AddOnNeed.MISSING) "Not Installed" else "Out of Date")
                    r.lacking.forEach { InfoRow(it, "No Add-on") }
                }
                AddOnInstall.ask(r, model)?.let { ask ->
                    group("plan", header = ask.headline, footer = ask.why) { ask.steps.forEach { StepRow(it) } }
                    group("go") { ActionRow(ask.button) { AddOnInstall.start(model, r) } }
                }
            }
        }
        if (live == null) group("again") {
            ActionRow(if (checking) "Checking…" else "Check Again", enabled = !checking) { scope.launch { runCatching { PluginWatch.check(model) } } }
        }
    }
}

@Composable
private fun StepRow(step: AddOnStep) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp), Alignment.Center) {
            when (step.state) {
                AddOnStepState.Active -> net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
                AddOnStepState.Done -> Icon(Icons.Rounded.Check, "Done", tint = HQColors.tint, modifier = Modifier.size(20.dp))
                AddOnStepState.Skipped -> Text("–", style = HQType.body, color = HQColors.label3)
                AddOnStepState.Pending -> Box(Modifier.size(14.dp).border(1.5.dp, HQColors.label3, CircleShape))
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(step.title, style = HQType.body, color = if (step.state == AddOnStepState.Pending) HQColors.label2 else HQColors.label)
            step.detail?.let { Text(it, style = HQType.footnote, color = HQColors.label2) }
        }
    }
}

/** Plugin updates: each plugin with a newer version, with Update. */
@Composable
fun PluginUpdatesPage(model: AppModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val report by PluginWatch.report.collectAsState()
    val checking by PluginWatch.checking.collectAsState()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<PluginUpdate?>(null) }
    var done by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    SettingsPage("Plugin Updates", onBack) {
        val updates = report?.updates.orEmpty()
        when {
            report == null && checking -> item { LoadingRow() }
            updates.isEmpty() -> item { SectionFooter(if (checking) "Checking your bots…" else "Your bots’ plugins are up to date.") }
            else -> group("updates", footer = report?.pluginFooter) {
                updates.forEach { u ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(PluginWords.title(u.name), style = HQType.body, color = HQColors.label)
                            Text("${u.bot} · ${u.from}${u.to?.let { " → $it" } ?: ""}", style = HQType.footnote, color = HQColors.label2)
                        }
                        BarButton(if (busy == u) "Updating…" else "Update", enabled = busy == null) {
                            busy = u
                            scope.launch {
                                try { PluginWatch.update(model, u); Haptics.success(context); done = true } catch (e: Exception) {
                                    if (e is CancellationException) throw e
                                    Haptics.error(context)
                                    failure = "Couldn’t Update ${PluginWords.title(u.name)}" to SettingsApi.errorText(e)
                                } finally { busy = null }
                            }
                        }
                    }
                }
            }
        }
        if (done) item { SectionFooter("Restart Hermes to use the new versions.") }
        group("check") {
            ActionRow(if (checking) "Checking…" else "Check for Plugin Updates", enabled = !checking) { scope.launch { runCatching { PluginWatch.check(model) } } }
        }
    }
    failure?.let { (t, m) -> FailureAlert(t, m, null) { failure = null } }
}

internal val Bot.isMainBot: Boolean get() = isDefault || profile == "default"
