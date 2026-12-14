package net.sitekings.hermeshq.ui.more

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import net.sitekings.hermeshq.diagnostics.AppLog
import net.sitekings.hermeshq.more.ActionStatus
import net.sitekings.hermeshq.more.CommandCenterApi
import net.sitekings.hermeshq.more.HermesUpdateEnd
import net.sitekings.hermeshq.more.HermesUpdateLog
import net.sitekings.hermeshq.more.HermesUpdateProgress
import net.sitekings.hermeshq.more.HermesUpdateRefusal
import net.sitekings.hermeshq.more.HermesUpdateStep
import net.sitekings.hermeshq.more.HermesUpdateStepState
import net.sitekings.hermeshq.more.HermesUpdateWords
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQType

/**
 * One Hermes update as the Update sheet shows it (upstream App/Pages/More/CommandCenter/HermesUpdate.swift): of a
 * gateway (Check → Wait for Bots → Install → Restart → Confirm, read from the action's status) or of a Nous agent (Ask
 * Nous → Nous Reinstalls → Hermes Answers → Confirm Version, read from what Nous says and the agent's own Hermes), and
 * how it ended. [name]: the gateway's or agent's name, [from]/[to]: the versions the check read, [place]: where it is
 * ("Saved gateway, not in use · studio.example.com"). A run started from Status & Maintenance begins [Phase.WORKING]
 * (its question was the page's own); one started from a gateway row or a Nous agent begins [Phase.CHECKING] and asks
 * in the sheet.
 */
class HermesUpdateRun(
    val name: String,
    from: String?,
    to: String?,
    val kind: Kind = Kind.GATEWAY,
    val place: String? = null,
    phase: Phase = Phase.WORKING,
) {
    enum class Kind { GATEWAY, CLOUD }
    enum class Phase { CHECKING, ASKING, WORKING, ENDED }

    class Step(val id: HermesUpdateStep, val state: HermesUpdateStepState = HermesUpdateStepState.WAITING, val detail: String? = null)

    var from by mutableStateOf(from)
        internal set
    var to by mutableStateOf(to)
        internal set
    var phase by mutableStateOf(phase)
        private set
    var steps by mutableStateOf(
        if (kind == Kind.CLOUD) HermesUpdateStep.CLOUD.map { Step(it, detail = it.plan(name)) }
        else if (phase == Phase.CHECKING) listOf(Step(HermesUpdateStep.CHECK, HermesUpdateStepState.ACTIVE))
        else HermesUpdateStep.GATEWAY.map { Step(it) },
    )
        private set
    /** null while it runs. */
    var end by mutableStateOf<HermesUpdateEnd?>(null)
        private set
    var note by mutableStateOf<String?>(null)
        private set
    /** The action's output so far (Show Update Output). */
    var lines by mutableStateOf<List<String>>(emptyList())
        private set
    var actionId by mutableStateOf<String?>(null)
    var canCancel by mutableStateOf(false)
        private set
    var waiting by mutableStateOf(false)
        private set
    /** What the gateway said was running before the question (Hermes v1.0.0's active work). */
    var activeWork by mutableStateOf(net.sitekings.hermeshq.more.HermesActiveWork.EMPTY)
        internal set
    /** The update itself was started on the gateway (a failure after this is the update's, not the check's). */
    var started = false
        private set

    val working: Boolean get() = end == null
    val isRunning: Boolean get() = phase == Phase.CHECKING || phase == Phase.WORKING

    /** The check before the question failed: nothing was started on the gateway (the sheet offers Try Again). */
    val checkFailed: Boolean get() = kind == Kind.GATEWAY && asksFirst && !started && end is HermesUpdateEnd.Failed

    /** It checks and asks in the sheet (a gateway row, a Nous agent), rather than after the Status page's question. */
    private val asksFirst = phase == Phase.CHECKING

    private val what: String get() = if (kind == Kind.CLOUD) name else "Hermes on $name"

    val title: String get() = if (kind == Kind.CLOUD) "Update Agent" else "Update Hermes"

    val headline: String get() {
        end?.let { e ->
            return if (e is HermesUpdateEnd.Failed && checkFailed) "Couldn’t Check for Updates" else HermesUpdateWords.headline(e, name)
        }
        return when (phase) {
            Phase.CHECKING -> "Checking $name…"
            Phase.ASKING -> "Update $what"
            else -> if (steps.firstOrNull { it.state == HermesUpdateStepState.ACTIVE }?.id == HermesUpdateStep.DRAIN) "Waiting for Bots…" else "Updating $what…"
        }
    }

    val line: String? get() {
        val e = end
        if (e != null) {
            if (kind == Kind.CLOUD) when (e) {
                is HermesUpdateEnd.Updated -> return note ?: "$name answers on its new Hermes."
                is HermesUpdateEnd.Unchanged -> return cloudUnchanged(name, e.version)
                HermesUpdateEnd.Unconfirmed -> return "Nous restarted $name, but HQ couldn’t read its Hermes version, so it can’t say whether it changed."
                else -> Unit
            }
            return HermesUpdateWords.line(e, name, note)
        }
        return when (phase) {
            Phase.CHECKING -> null
            Phase.ASKING -> if (kind == Kind.CLOUD) net.sitekings.hermeshq.cloud.CloudCopy.UPDATE_MESSAGE else HermesUpdateWords.ASKING
            else -> HermesUpdateWords.KEEPS_GOING
        }
    }

    val versions: String? get() = when (val e = end) {
        is HermesUpdateEnd.Updated -> HermesUpdateWords.versions(from, e.to)
        is HermesUpdateEnd.UpToDate -> e.version?.let(HermesUpdateEnd::normalized)
        is HermesUpdateEnd.Unchanged -> (e.version ?: from)?.let(HermesUpdateEnd::normalized)
        null -> if (phase == Phase.CHECKING) null else HermesUpdateWords.versions(from, to)
        else -> HermesUpdateWords.versions(from, to)
    }

    /** The steps card: not while it checks, nor for an end that never got to the steps. */
    val showsSteps: Boolean get() = when (val e = end) {
        null -> phase != Phase.CHECKING && steps.size > 1
        is HermesUpdateEnd.UpToDate, is HermesUpdateEnd.CantUpdateHere -> false
        is HermesUpdateEnd.Failed -> steps.any { it.id != HermesUpdateStep.CHECK && it.state == HermesUpdateStepState.DONE } || started || kind == Kind.CLOUD
        else -> steps.size > 1
    }

    /** Settings' gateway row while it runs: "Checking Studio for Updates…", "Updating Studio…". */
    val rowTitle: String get() = if (phase == Phase.CHECKING) "Checking $name for Updates…" else "Updating $name…"

    /** And under it: the step under way ("Install: Installing the new Hermes"), or how it ended. */
    val rowStatus: String? get() = when {
        end != null -> headline
        phase != Phase.WORKING -> null
        else -> steps.firstOrNull { it.state == HermesUpdateStepState.ACTIVE }?.let { s -> s.detail?.let { "${s.id.title}: $it" } ?: s.id.title }
    }

    /** What a row shows for it: the step or end while it's under way (or ended and unseen), else its title. */
    val rowLine: String get() = if (isRunning) rowStatus?.let { "$rowTitle $it" } ?: rowTitle else headline

    private fun step(id: HermesUpdateStep, state: HermesUpdateStepState, detail: String? = null) {
        steps = steps.map { if (it.id == id) Step(id, state, if (state == HermesUpdateStepState.DONE) null else detail) else it }
    }

    private fun state(id: HermesUpdateStep) = steps.firstOrNull { it.id == id }?.state ?: HermesUpdateStepState.WAITING

    /** The check found an update this gateway can install: its steps with what each will do, and the question. */
    fun ask(work: net.sitekings.hermeshq.more.HermesActiveWork = net.sitekings.hermeshq.more.HermesActiveWork.EMPTY, rollbackTo: String? = null) {
        if (phase != Phase.CHECKING) return
        activeWork = work
        if (kind == Kind.GATEWAY) {
            steps = HermesUpdateStep.GATEWAY.map { if (it == HermesUpdateStep.CHECK) Step(it, HermesUpdateStepState.DONE) else Step(it, detail = it.plan(name)) }
            note = when {
                rollbackTo != null -> "This moves $name back to release $rollbackTo."
                work.isBusy -> maxOf(work.count, work.labels.size).let { n -> "$n active ${if (n == 1) "task is" else "tasks are"} running — Hermes will wait for them unless forced." }
                else -> null
            }
        }
        phase = Phase.ASKING
    }

    /** Update (in the sheet, or the Status page's own question): the run is under way. */
    fun begin() {
        if (phase == Phase.ENDED) return
        phase = Phase.WORKING
        note = null
        if (kind == Kind.CLOUD) step(HermesUpdateStep.ASK, HermesUpdateStepState.ACTIVE)
        else steps = steps.map { if (it.id == HermesUpdateStep.CHECK) it else Step(it.id, it.state) }
    }

    /** The steps from the progress. */
    fun apply(p: HermesUpdateProgress, botName: (String) -> String) {
        if (!working || kind != Kind.GATEWAY) return
        lines = p.lines
        p.actionId?.let { actionId = it }
        canCancel = p.canCancel && !p.cancelling
        waiting = p.waitingForIdle || (p.drain?.over == false)
        for (id in HermesUpdateStep.GATEWAY) {
            if (id == HermesUpdateStep.CONFIRM) continue
            val s = p.state(id)
            val detail = when (id) {
                HermesUpdateStep.DRAIN -> p.drainDetail(botName)
                HermesUpdateStep.INSTALL -> if (s == HermesUpdateStepState.ACTIVE) HermesUpdateWords.INSTALLING else null
                HermesUpdateStep.RESTART -> if (s == HermesUpdateStepState.ACTIVE) HermesUpdateWords.restarting(name) else null
                else -> null
            }
            step(id, s, detail)
        }
    }

    /** The run finished without an error: what's left is ticked, and Confirm reads the version. */
    fun confirming(p: HermesUpdateProgress) {
        for (id in listOf(HermesUpdateStep.CHECK, HermesUpdateStep.DRAIN, HermesUpdateStep.INSTALL, HermesUpdateStep.RESTART)) {
            val s = state(id)
            if (s == HermesUpdateStepState.ACTIVE || s == HermesUpdateStepState.WAITING) {
                step(id, if (id == HermesUpdateStep.DRAIN && p.drain == null) HermesUpdateStepState.SKIPPED else HermesUpdateStepState.DONE)
            }
        }
        step(HermesUpdateStep.CONFIRM, HermesUpdateStepState.ACTIVE, HermesUpdateWords.reading(name))
    }

    /** What Nous says while an agent updates (upstream `HermesUpdate.cloud(_:)`). */
    fun cloud(signal: net.sitekings.hermeshq.cloud.CloudUpdateSignal) {
        if (phase != Phase.WORKING || kind != Kind.CLOUD) return
        when (signal) {
            net.sitekings.hermeshq.cloud.CloudUpdateSignal.Asked -> {
                step(HermesUpdateStep.ASK, HermesUpdateStepState.DONE)
                step(HermesUpdateStep.REINSTALL, HermesUpdateStepState.ACTIVE, net.sitekings.hermeshq.cloud.CloudCopy.doing(net.sitekings.hermeshq.cloud.CloudAction.UPDATE_IMAGE))
            }
            is net.sitekings.hermeshq.cloud.CloudUpdateSignal.Settling ->
                if (state(HermesUpdateStep.REINSTALL) == HermesUpdateStepState.ACTIVE) step(HermesUpdateStep.REINSTALL, HermesUpdateStepState.ACTIVE, signal.words)
            is net.sitekings.hermeshq.cloud.CloudUpdateSignal.Failed -> finish(HermesUpdateEnd.Failed(signal.reason))
            net.sitekings.hermeshq.cloud.CloudUpdateSignal.Ready -> {
                step(HermesUpdateStep.ASK, HermesUpdateStepState.DONE)
                step(HermesUpdateStep.REINSTALL, HermesUpdateStepState.DONE)
                step(HermesUpdateStep.ANSWER, HermesUpdateStepState.ACTIVE, HermesUpdateWords.reading(name))
            }
        }
    }

    /** The agent's Hermes answered after Nous's reinstall (or didn't, [after] null): Confirm Version says how it ended. */
    fun cloudAnswered(after: String?) {
        if (phase != Phase.WORKING || kind != Kind.CLOUD) return
        step(HermesUpdateStep.ANSWER, if (after != null) HermesUpdateStepState.DONE else HermesUpdateStepState.SKIPPED)
        step(HermesUpdateStep.VERSION, HermesUpdateStepState.ACTIVE)
        finish(HermesUpdateEnd.cloud(from, after))
    }

    internal fun markStarted() { started = true }

    fun finish(ending: HermesUpdateEnd, note: String? = null) {
        if (end != null) return
        this.note = note
        steps = steps.map { s ->
            when {
                s.state == HermesUpdateStepState.ACTIVE && (ending is HermesUpdateEnd.Updated || ending is HermesUpdateEnd.Unchanged) -> Step(s.id, HermesUpdateStepState.DONE)
                // No "Installing the new Hermes" under the failed step's red mark.
                s.state == HermesUpdateStepState.ACTIVE && ending is HermesUpdateEnd.Failed -> Step(s.id, HermesUpdateStepState.FAILED)
                s.state == HermesUpdateStepState.ACTIVE || s.state == HermesUpdateStepState.WAITING -> Step(s.id, HermesUpdateStepState.WAITING)
                else -> s
            }
        }
        canCancel = false; waiting = false
        end = ending
        phase = Phase.ENDED
        AppLog.note("config", "update flow ended: ${ending.javaClass.simpleName.lowercase()}")
    }

    /** Copy Details: what the sheet says, for a support message (no addresses: the gateway's name only). */
    val details: String get() = (listOf("Update Hermes on $name", headline) + listOfNotNull(versions, line) +
        steps.map { "${it.id.title}: ${it.state.name.lowercase()}${it.detail?.let { d -> " ($d)" } ?: ""}" }).joinToString("\n")

    companion object {
        /** A Nous agent that came back on the same Hermes. */
        fun cloudUnchanged(name: String, version: String?): String =
            "Nous restarted $name on ${version?.let(HermesUpdateEnd::normalized) ?: "the same Hermes"}. Nous hasn’t released a newer Hermes yet."

        fun unreachable(name: String, reason: String) = "Couldn’t check $name for updates. $reason"

        const val NOT_IN_PLACE = "Hermes here wasn’t installed in a way it can update itself"

        /**
         * The check before the question (upstream `HermesUpdate.check()`): up to date, can't update here, couldn't
         * check, or the question with what the update would wait for. [onCheck]: the check, for the rows.
         */
        suspend fun check(run: HermesUpdateRun, api: CommandCenterApi, onCheck: (net.sitekings.hermeshq.more.HermesUpdateCheck) -> Unit = {}) {
            val check = try { api.updateCheck(force = true) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                run.finish(HermesUpdateEnd.Failed(unreachable(run.name, net.sitekings.hermeshq.more.MoreWire.reason(e))))
                return
            }
            onCheck(check)
            run.from = check.currentVersion ?: try { api.status().version } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            run.to = check.sourceVersion ?: check.rollbackTo
            when {
                check.couldNotCheck -> run.finish(HermesUpdateEnd.Failed(check.message ?: "Hermes couldn’t reach its update source. Try again later."))
                !check.updateAvailable -> run.finish(HermesUpdateEnd.UpToDate(run.from))
                !check.canApply -> run.finish(HermesUpdateEnd.CantUpdateHere(HermesUpdateWords.method(check.installMethod) ?: check.message ?: NOT_IN_PLACE, check.command))
                else -> {
                    val work = try { api.updateActiveWork() } catch (e: CancellationException) { throw e } catch (_: Exception) { net.sitekings.hermeshq.more.HermesActiveWork.EMPTY }
                    run.ask(work, check.rollbackTo)
                }
            }
        }

        /**
         * Starts the update and follows it to its end ([force]: stop running work rather than wait). [botName] maps a
         * profile to its bot's name. Returns once the sheet says how it ended.
         */
        suspend fun follow(run: HermesUpdateRun, api: CommandCenterApi, force: Boolean, botName: (String) -> String) {
            run.begin()
            val progress = HermesUpdateProgress()
            run.step(HermesUpdateStep.CHECK, HermesUpdateStepState.DONE)
            run.apply(progress, botName)
            AppLog.note("config", "update flow: gateway update confirmed (force=$force)")
            val start = try { api.startUpdate(force = force) } catch (e: CancellationException) { throw e } catch (e: HermesUpdateRefusal) {
                AppLog.note("config", "update flow: refused (${AppLog.scrub(e.code)})")
                run.finish(HermesUpdateEnd.CantUpdateHere(HermesUpdateWords.method(e.code) ?: e.message, e.command))
                return
            } catch (e: Exception) {
                run.markStarted()
                run.finish(HermesUpdateEnd.Failed(net.sitekings.hermeshq.more.MoreWire.reason(e)))
                return
            }
            run.markStarted()
            run.actionId = start.actionId
            // The bot wait alone can be half an hour: up to three hours, the steps say where it is.
            val deadline = System.currentTimeMillis() + 3 * 3_600_000L
            var i = 0
            while (System.currentTimeMillis() < deadline) {
                delay(if (i++ < 10) 1_000 else 3_000)
                val st: ActionStatus? = try { api.actionStatus(start.name, actionId = start.actionId) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                if (st == null) progress.unanswered() else progress.read(st)
                run.apply(progress, botName)
                if (progress.finished) break
            }
            val exit = progress.exitCode
            val stopped = (exit ?: 0) != 0 || progress.receipt?.failed == true
            if (!stopped) run.confirming(progress)
            val receipt = progress.receipt ?: api.updateReceipt()
            // The dashboard restarts last: read until the version moves, for up to a minute and a half.
            var after: String? = null
            for (attempt in 0 until 18) {
                val read = try { api.status().version } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                if (read != null) {
                    after = read
                    if (run.from?.let { !HermesUpdateEnd.versionsMatch(it, read) } != false) break
                    if (HermesUpdateEnd.stopsReading(attempt, exit)) break
                }
                delay(5_000)
            }
            val ending = HermesUpdateEnd.gateway(exit, receipt, run.from, after, progress.lines)
            val installed = receipt?.postVersion ?: HermesUpdateLog.completed(progress.lines)?.second
            val note = when (ending) {
                is HermesUpdateEnd.Unchanged -> if (installed != null && ending.version != null && !HermesUpdateEnd.versionsMatch(installed, ending.version))
                    "Hermes says it installed $installed, but ${run.name} still reports ${ending.version}. Restarting Hermes may finish it." else null
                is HermesUpdateEnd.Updated -> receipt?.owed
                else -> null
            }
            run.finish(ending, note)
        }
    }
}

/**
 * The Update sheet: the headline, where it is, the versions, the steps with their lines, and its buttons. While it
 * asks: Update (and Stop Them and Update when bots are busy) and Not Now. While it runs: Stop Waiting and Update Now
 * (the wait for bots, Hermes v1.0.0) and Cancel Update (before it commits). Closing it while it runs only hides it; the
 * update keeps going and the row it came from brings it back.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HermesUpdateSheet(
    run: HermesUpdateRun,
    onClose: () -> Unit,
    onStopWaiting: () -> Unit,
    onCancel: () -> Unit,
    onConfirm: (force: Boolean) -> Unit = {},
    onTryAgain: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var output by androidx.compose.runtime.remember { mutableStateOf(false) }
    var copied by androidx.compose.runtime.remember { mutableStateOf(false) }
    HQSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp).testTag("hermes-update.sheet")) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(run.title, style = HQType.headline, color = HQColors.label, modifier = Modifier.weight(1f))
                val closeWord = when { run.phase == HermesUpdateRun.Phase.ASKING -> "Not Now"; run.working -> "Hide"; else -> "Done" }
                GlassTextButton(closeWord, bold = !run.working, tint = HQColors.tint, onClick = onClose)
            }
            Spacer(Modifier.height(12.dp))
            if (run.phase == HermesUpdateRun.Phase.CHECKING) {
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(run.headline, style = HQType.title2, color = HQColors.label, modifier = Modifier.testTag("hermes-update.headline"))
                }
            } else {
                Text(run.headline, style = HQType.title2, color = HQColors.label, modifier = Modifier.padding(horizontal = 20.dp).testTag("hermes-update.headline"))
            }
            run.place?.let { Text(it, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp).testTag("hermes-update.place")) }
            run.versions?.let { Text(it, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)) }
            run.line?.let { Text(it, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("hermes-update.line")) }
            if (run.phase == HermesUpdateRun.Phase.ASKING) run.note?.let {
                Text(it, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp).testTag("hermes-update.note"))
            }
            (run.end as? HermesUpdateEnd.CantUpdateHere)?.command?.let { cmd ->
                MoreGroup {
                    Text(cmd, style = HQType.footnote.copy(fontFamily = FontFamily.Monospace), color = HQColors.label, modifier = Modifier.padding(14.dp))
                    RowDivider(16)
                    ActionRow(if (copied) "Copied" else "Copy Command") { copyText(context, "Update command", cmd); copied = true }
                }
            }
            if (run.showsSteps) MoreGroup {
                run.steps.forEachIndexed { i, s ->
                    if (i > 0) RowDivider(52)
                    StepRow(s)
                }
            }
            if (run.phase == HermesUpdateRun.Phase.ASKING) MoreGroup {
                if (run.activeWork.isBusy) {
                    ActionRow("Stop Them and Update", color = HQColors.red) { onConfirm(true) }
                    RowDivider(16)
                    ActionRow("Update When They Finish") { onConfirm(false) }
                } else {
                    ActionRow("Update") { onConfirm(false) }
                }
            }
            if (run.phase == HermesUpdateRun.Phase.WORKING || run.phase == HermesUpdateRun.Phase.ENDED) MoreGroup {
                if (run.working && run.waiting) {
                    ActionRow("Stop Waiting and Update Now", onClick = onStopWaiting)
                    RowDivider(16)
                }
                if (run.working && run.canCancel) {
                    ActionRow("Cancel Update", color = HQColors.red, onClick = onCancel)
                    RowDivider(16)
                }
                if (onTryAgain != null && run.end is HermesUpdateEnd.Failed) {
                    ActionRow("Try Again", onClick = onTryAgain)
                    RowDivider(16)
                }
                if (run.lines.isNotEmpty()) {
                    ActionRow(if (output) "Hide Update Output" else "Show Update Output") { output = !output }
                    RowDivider(16)
                }
                ActionRow("Copy Details") { copyText(context, "Update details", run.details) }
            }
            if (output && run.lines.isNotEmpty()) MoreGroup(header = "Update Output") {
                Text(run.lines.takeLast(60).joinToString("\n"), style = HQType.caption1.copy(fontFamily = FontFamily.Monospace),
                    color = HQColors.label, modifier = Modifier.padding(14.dp).testTag("hermes-update.output"))
            }
        }
    }
}

@Composable
private fun StepRow(s: HermesUpdateRun.Step) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).testTag("hermes-update.step.${s.id.name.lowercase()}"), verticalAlignment = Alignment.Top) {
        val box = Modifier.size(24.dp)
        when (s.state) {
            HermesUpdateStepState.DONE -> Icon(Icons.Rounded.CheckCircle, "Done", box, tint = SysColors.green(net.sitekings.hermeshq.ui.LocalHQDark.current))
            HermesUpdateStepState.ACTIVE -> net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.padding(3.dp).size(18.dp))
            HermesUpdateStepState.SKIPPED -> Icon(Icons.Outlined.RemoveCircleOutline, "Not needed", box, tint = HQColors.label3)
            HermesUpdateStepState.WAITING -> Icon(Icons.Outlined.Circle, "Waiting", box, tint = HQColors.label3)
            HermesUpdateStepState.FAILED -> Icon(Icons.Rounded.Cancel, "Failed", box, tint = HQColors.red)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val quiet = s.state == HermesUpdateStepState.WAITING || s.state == HermesUpdateStepState.SKIPPED
            Text(s.id.title, style = HQType.body, color = if (quiet) HQColors.label2 else HQColors.label)
            val detail = if (s.state == HermesUpdateStepState.SKIPPED) s.id.skippedWords else s.detail
            if (detail != null && s.state != HermesUpdateStepState.DONE) Text(detail, style = HQType.footnote, color = HQColors.label2)
        }
    }
}
