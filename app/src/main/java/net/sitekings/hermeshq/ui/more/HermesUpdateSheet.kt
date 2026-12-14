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
 * One gateway update as the Update sheet shows it (upstream App/Pages/More/CommandCenter/HermesUpdate.swift): its
 * steps Check → Wait for Bots → Install → Restart → Confirm, read from the action's status, and how it ended. [name]:
 * the gateway's name, [from]/[to]: the versions the check read.
 */
class HermesUpdateRun(val name: String, val from: String?, val to: String?) {
    class Step(val id: HermesUpdateStep, val state: HermesUpdateStepState = HermesUpdateStepState.WAITING, val detail: String? = null)

    var steps by mutableStateOf(HermesUpdateStep.entries.map { Step(it) })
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

    val working: Boolean get() = end == null

    val headline: String get() = end?.let { HermesUpdateWords.headline(it, name) }
        ?: if (steps.firstOrNull { it.state == HermesUpdateStepState.ACTIVE }?.id == HermesUpdateStep.DRAIN) "Waiting for Bots…" else "Updating Hermes on $name…"

    val line: String get() = end?.let { HermesUpdateWords.line(it, name, note) } ?: HermesUpdateWords.KEEPS_GOING

    val versions: String? get() = when (val e = end) {
        is HermesUpdateEnd.Updated -> HermesUpdateWords.versions(from, e.to)
        is HermesUpdateEnd.UpToDate -> e.version?.let(HermesUpdateEnd::normalized)
        is HermesUpdateEnd.Unchanged -> (e.version ?: from)?.let(HermesUpdateEnd::normalized)
        else -> HermesUpdateWords.versions(from, to)
    }

    private fun step(id: HermesUpdateStep, state: HermesUpdateStepState, detail: String? = null) {
        steps = steps.map { if (it.id == id) Step(id, state, if (state == HermesUpdateStepState.DONE) null else detail) else it }
    }

    private fun state(id: HermesUpdateStep) = steps.first { it.id == id }.state

    /** The steps from the progress. */
    fun apply(p: HermesUpdateProgress, botName: (String) -> String) {
        if (!working) return
        lines = p.lines
        p.actionId?.let { actionId = it }
        canCancel = p.canCancel && !p.cancelling
        waiting = p.waitingForIdle || (p.drain?.over == false)
        for (id in HermesUpdateStep.entries) {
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

    fun finish(ending: HermesUpdateEnd, note: String? = null) {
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
        AppLog.note("config", "update flow ended: ${ending.javaClass.simpleName.lowercase()}")
    }

    /** Copy Details: what the sheet says, for a support message (no addresses: the gateway's name only). */
    val details: String get() = (listOf("Update Hermes on $name", headline) + listOfNotNull(versions, line) +
        steps.map { "${it.id.title}: ${it.state.name.lowercase()}${it.detail?.let { d -> " ($d)" } ?: ""}" }).joinToString("\n")

    companion object {
        /**
         * Starts the update and follows it to its end ([force]: stop running work rather than wait). [botName] maps a
         * profile to its bot's name. Returns once the sheet says how it ended.
         */
        suspend fun follow(run: HermesUpdateRun, api: CommandCenterApi, force: Boolean, botName: (String) -> String) {
            val progress = HermesUpdateProgress()
            run.step(HermesUpdateStep.CHECK, HermesUpdateStepState.DONE)
            run.apply(progress, botName)
            val start = try { api.startUpdate(force = force) } catch (e: CancellationException) { throw e } catch (e: HermesUpdateRefusal) {
                AppLog.note("config", "update flow: refused (${AppLog.scrub(e.code)})")
                run.finish(HermesUpdateEnd.CantUpdateHere(HermesUpdateWords.method(e.code) ?: e.message, e.command))
                return
            } catch (e: Exception) {
                run.finish(HermesUpdateEnd.Failed(net.sitekings.hermeshq.more.MoreWire.reason(e)))
                return
            }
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
 * The Update sheet: the headline, the versions, the steps with their lines, and its buttons. While it runs: Stop
 * Waiting and Update Now (the wait for bots, Hermes v1.0.0) and Cancel Update (before it commits). Closing it while it
 * runs only hides it; the update keeps going and the Status page's row brings it back.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HermesUpdateSheet(run: HermesUpdateRun, onClose: () -> Unit, onStopWaiting: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    var output by androidx.compose.runtime.remember { mutableStateOf(false) }
    var copied by androidx.compose.runtime.remember { mutableStateOf(false) }
    HQSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp).testTag("hermes-update.sheet")) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Update Hermes", style = HQType.headline, color = HQColors.label, modifier = Modifier.weight(1f))
                GlassTextButton(if (run.working) "Hide" else "Done", bold = !run.working, tint = HQColors.tint, onClick = onClose)
            }
            Spacer(Modifier.height(12.dp))
            Text(run.headline, style = HQType.title2, color = HQColors.label, modifier = Modifier.padding(horizontal = 20.dp).testTag("hermes-update.headline"))
            run.versions?.let { Text(it, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)) }
            Text(run.line, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp).testTag("hermes-update.line"))
            (run.end as? HermesUpdateEnd.CantUpdateHere)?.command?.let { cmd ->
                MoreGroup {
                    Text(cmd, style = HQType.footnote.copy(fontFamily = FontFamily.Monospace), color = HQColors.label, modifier = Modifier.padding(14.dp))
                    RowDivider(16)
                    ActionRow(if (copied) "Copied" else "Copy Command") { copyText(context, "Update command", cmd); copied = true }
                }
            }
            if (run.end !is HermesUpdateEnd.CantUpdateHere) MoreGroup {
                run.steps.forEachIndexed { i, s ->
                    if (i > 0) RowDivider(52)
                    StepRow(s)
                }
            }
            MoreGroup {
                if (run.working && run.waiting) {
                    ActionRow("Stop Waiting and Update Now", onClick = onStopWaiting)
                    RowDivider(16)
                }
                if (run.working && run.canCancel) {
                    ActionRow("Cancel Update", color = HQColors.red, onClick = onCancel)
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
