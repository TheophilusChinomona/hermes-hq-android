package net.sitekings.hermeshq.more

import kotlin.math.ceil
import kotlin.math.max

/**
 * The pure half of the step-by-step Update sheet (upstream HermesKit/Pages/More/HermesUpdateFlow.swift): what an
 * update's log lines say about where it is (the wait for bots, the install, the restart), how a run of status answers
 * turns into steps, and how it ends ("Updated to 0.23.0" only when the version really changed).
 */

/** The bots an update is waiting on before it may stop their gateway. */
data class HermesUpdateDrain(
    /** Profile names where the gateway's label names one ("ai.hermes.gateway-finance" → "finance"). */
    val profiles: List<String>,
    /** The longest Hermes waits, in seconds ("Waiting up to 1905s"). */
    val budget: Int,
    /** The newest "still draining — 1875s left". */
    val left: Int? = null,
    /** "waiting on 2 active work unit(s)". */
    val units: Int? = null,
    /** A later line says the wait is over. */
    val over: Boolean = false,
)

object HermesUpdateLog {
    enum class Stage { CHECK, DRAIN, INSTALL, RESTART, DONE }

    /** A gateway's label in a drain line → its profile name, null when the label names none ("gateway PID 4012"). */
    fun profile(label: String): String? {
        var name = label.trim()
        for (suffix in listOf(".service", ".plist")) if (name.endsWith(suffix)) name = name.dropLast(suffix.length)
        for (prefix in listOf("ai.hermes.gateway", "hermes-gateway")) {
            if (!name.startsWith(prefix)) continue
            val rest = name.drop(prefix.length)
            if (rest.isEmpty()) return "default"
            if (rest[0] == '-' || rest[0] == '@' || rest[0] == '.') return rest.drop(1).ifEmpty { "default" }
        }
        return null
    }

    private fun isDrainDetail(line: String): Boolean {
        val t = line.trim()
        return t.isEmpty() || t.startsWith("•") || t.contains("still draining") || t.startsWith("waiting on ") ||
            t.startsWith("finish or kill") || t.contains("draining (up to") || t.contains("for in-flight turns on")
    }

    private val pause = Regex("""Waiting up to (\d+)s for in-flight turns on (.+?) to finish""")
    private val fleet = Regex("""→ (\S+): draining \(up to (\d+)s\)""")
    private val left = Regex("""still draining\D+(\d+)s left""")
    private val units = Regex("""waiting on (\d+) active work unit""")

    /** The wait for bots, if one started: the POSIX pause's line or the fleet restart's. */
    fun drain(lines: List<String>): HermesUpdateDrain? {
        var drain: HermesUpdateDrain? = null
        var last = -1
        lines.forEachIndexed { index, line ->
            val p = pause.find(line)
            val f = if (p == null) fleet.find(line) else null
            when {
                p != null -> {
                    val profiles = p.groupValues[2].split(",").map { it.trim() }.filter { it.isNotEmpty() }.map { profile(it) ?: it }
                    drain = HermesUpdateDrain(merge(if (drain?.over == false) drain!!.profiles else emptyList(), profiles), p.groupValues[1].toIntOrNull() ?: 0)
                    last = index
                }
                f != null -> {
                    val name = profile(f.groupValues[1]) ?: f.groupValues[1]
                    val budget = f.groupValues[2].toIntOrNull() ?: 0
                    val open = drain
                    drain = if (open != null && !open.over) open.copy(profiles = merge(open.profiles, listOf(name)), budget = max(open.budget, budget))
                    else HermesUpdateDrain(listOf(name), budget)
                    last = index
                }
                drain != null && left.containsMatchIn(line) -> { drain = drain!!.copy(left = left.find(line)!!.groupValues[1].toIntOrNull()); last = index }
                drain != null && units.containsMatchIn(line) -> { drain = drain!!.copy(units = units.find(line)!!.groupValues[1].toIntOrNull()); last = index }
            }
        }
        val d = drain ?: return null
        return if (lines.drop(last + 1).any { !isDrainDetail(it) }) d.copy(over = true) else d
    }

    private fun merge(a: List<String>, b: List<String>): List<String> = a + b.filter { it !in a }.distinct()

    private val installSigns = listOf("⏸ Paused", "Restoring local changes", "Preparing Node", "Building the", "Syncing bundled skills",
        "Checking configuration", "stale __pycache__", "Installing", "dependencies", "Refreshed installer", "Updating config format", "Model catalog cache")
    private val restartSigns = listOf("Restarted paused gateway", "Restarting gateway", "Restarted ", "⟲ Stopping", "=== hermes-update completed",
        "Update complete!", "Fleet version check", "Handed gateway profile")

    /** The furthest stage the lines show. */
    fun stage(lines: List<String>): Stage {
        var stage = Stage.CHECK
        drain(lines)?.let { stage = if (it.over) Stage.INSTALL else Stage.DRAIN }
        for (line in lines) {
            if (restartSigns.any { line.contains(it) }) stage = maxOf(stage, Stage.RESTART)
            else if (installSigns.any { line.contains(it) }) stage = maxOf(stage, Stage.INSTALL)
        }
        return stage
    }

    private val complete = Regex("""Update complete!\s*\(v?([^\s)]+)\s*→\s*v?([^\s)]+)\)""")

    /** "✓ Update complete! (v0.22.2 → v0.22.5)" → ("0.22.2", "0.22.5"). */
    fun completed(lines: List<String>): Pair<String, String>? =
        lines.asReversed().firstNotNullOfOrNull { complete.find(it) }?.let { it.groupValues[1] to it.groupValues[2] }

    /** Why a run failed, in Hermes's own words: its last "✗" line, else its last line. */
    fun failure(lines: List<String>): String? {
        val trimmed = lines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("===") }
        trimmed.lastOrNull { it.startsWith("✗") || it.startsWith("✘") || it.startsWith("Error") }?.let { cross ->
            return cross.dropWhile { it == '✗' || it == '✘' || it == ' ' }
        }
        return trimmed.lastOrNull()
    }
}

enum class HermesUpdateStep(val title: String) {
    CHECK("Check"), DRAIN("Wait for Bots"), INSTALL("Install"), RESTART("Restart"), CONFIRM("Confirm"),
    // A Nous agent's update (upstream `HermesUpdateStepID.cloud`): Nous reinstalls it, then its own Hermes is read.
    ASK("Ask Nous"), REINSTALL("Nous Reinstalls"), ANSWER("Hermes Answers"), VERSION("Confirm Version");

    /** What the step is, under it while it waits (upstream `HermesUpdate.plan`). */
    val plan: String? get() = when (this) {
        DRAIN -> "Bots finish the replies they’re working on first. This can take a while."
        RESTART -> "Replies pause for a minute or two."
        else -> null
    }

    /** [plan] with the gateway's or agent's name where the words need it. */
    fun plan(name: String): String? = if (this == REINSTALL) "Nous moves $name to its newest Hermes and restarts it." else plan

    companion object {
        val GATEWAY = listOf(CHECK, DRAIN, INSTALL, RESTART, CONFIRM)
        val CLOUD = listOf(ASK, REINSTALL, ANSWER, VERSION)
    }

    /** A skipped step's line. */
    val skippedWords: String get() = if (this == DRAIN) "No bots were busy" else "Not needed"
}

enum class HermesUpdateStepState { WAITING, ACTIVE, DONE, SKIPPED, FAILED }

/** How a run of status answers turns into the gateway update's steps. Fed each poll (or a read that got no answer). */
class HermesUpdateProgress {
    var stage = HermesUpdateLog.Stage.CHECK; private set
    var drain: HermesUpdateDrain? = null; private set
    var drainDeadlineMs: Long? = null; private set
    var sawGap = false; private set
    var exitCode: Int? = null; private set
    var finished = false; private set
    var receipt: HermesUpdateReceipt? = null; private set
    var lines: List<String> = emptyList(); private set
    var actionId: String? = null; private set
    var waitingForIdle = false; private set
    var canCancel = false; private set
    var cancelling = false; private set
    var cancelled = false; private set

    fun read(status: ActionStatus, nowMs: Long = System.currentTimeMillis()) {
        if (status.lines.isNotEmpty()) lines = status.lines
        status.receipt?.let { receipt = it }
        status.actionId?.let { actionId = it }
        waitingForIdle = status.waitingForIdle
        canCancel = status.canCancel
        cancelling = status.cancelling
        cancelled = status.cancelled
        var next = HermesUpdateLog.stage(lines)
        if (status.waitingForIdle) next = maxOf(next, HermesUpdateLog.Stage.DRAIN)
        HermesUpdateLog.drain(lines)?.let { found ->
            val was = drain
            if (was == null || was.budget != found.budget || was.profiles != found.profiles) drainDeadlineMs = nowMs + found.budget * 1000L
            if (found.left != null && found.left != was?.left) drainDeadlineMs = nowMs + found.left * 1000L
            drain = found
        }
        status.waitRemainingSeconds?.let { drainDeadlineMs = nowMs + max(0, it) * 1000L }
        // Back after a gap the install had started: the restart happened.
        if (sawGap && (next >= HermesUpdateLog.Stage.INSTALL || stage >= HermesUpdateLog.Stage.INSTALL)) next = maxOf(next, HermesUpdateLog.Stage.RESTART)
        if (!status.running && (status.exitCode != null || status.cancelled || status.receipt?.outcome?.let { it != "running" } == true)) {
            finished = true
            val code = status.exitCode ?: if (status.cancelled) 1 else if (status.receipt?.succeeded == true) 0 else 1
            exitCode = code
            // A failed run stays on the step it stopped on (the sheet marks that one failed).
            if (code == 0 && !status.cancelled && receipt?.failed != true) next = HermesUpdateLog.Stage.DONE
        }
        stage = maxOf(stage, next)
    }

    fun unanswered() { if (stage >= HermesUpdateLog.Stage.INSTALL || drain?.over == true) sawGap = true }

    val drainSkipped: Boolean get() = drain == null && stage >= HermesUpdateLog.Stage.INSTALL

    fun state(step: HermesUpdateStep): HermesUpdateStepState {
        val mine = when (step) {
            HermesUpdateStep.CHECK -> HermesUpdateLog.Stage.CHECK
            HermesUpdateStep.DRAIN -> HermesUpdateLog.Stage.DRAIN
            HermesUpdateStep.INSTALL -> HermesUpdateLog.Stage.INSTALL
            HermesUpdateStep.RESTART -> HermesUpdateLog.Stage.RESTART
            HermesUpdateStep.CONFIRM -> HermesUpdateLog.Stage.DONE
            // A Nous agent's steps come from Nous, not from a gateway's log.
            else -> return HermesUpdateStepState.WAITING
        }
        if (step == HermesUpdateStep.DRAIN && drainSkipped) return HermesUpdateStepState.SKIPPED
        if (step == HermesUpdateStep.CONFIRM) return if (finished) HermesUpdateStepState.ACTIVE else HermesUpdateStepState.WAITING
        if (stage > mine) return HermesUpdateStepState.DONE
        if (step == HermesUpdateStep.CHECK) return HermesUpdateStepState.DONE // done once the update was started
        return if (stage == mine) HermesUpdateStepState.ACTIVE else HermesUpdateStepState.WAITING
    }

    /** "Finishing replies on Finance and Gym · up to 32 min". [names] maps a profile to its bot's name. */
    fun drainDetail(names: (String) -> String, nowMs: Long = System.currentTimeMillis()): String? {
        val d = drain ?: return null
        if (d.over) return null
        val who = HermesUpdateWords.list(d.profiles.map(names))
        var line = if (who.isEmpty()) "Finishing replies" else "Finishing replies on $who"
        drainDeadlineMs?.let { line += " · up to ${HermesUpdateWords.minutes(max(0L, it - nowMs) / 1000.0)}" }
        return line
    }
}

/** How a gateway update ended. */
sealed class HermesUpdateEnd {
    data class Updated(val to: String) : HermesUpdateEnd()
    data class UpToDate(val version: String?) : HermesUpdateEnd()
    data class CantUpdateHere(val method: String, val command: String?) : HermesUpdateEnd()
    data class Unchanged(val version: String?) : HermesUpdateEnd()
    data object Unconfirmed : HermesUpdateEnd()
    data class Failed(val reason: String) : HermesUpdateEnd()

    companion object {
        /** [before]: the version before; [after]: what `/api/status` says now (null: no answer). */
        fun gateway(exitCode: Int?, receipt: HermesUpdateReceipt?, before: String?, after: String?, lines: List<String>): HermesUpdateEnd {
            if (after != null && before != null && !versionsMatch(after, before)) return Updated(after)
            val ok = receipt?.succeeded ?: (exitCode == 0)
            if (ok && receipt?.failed != true) {
                after ?: return Unconfirmed
                if (before == null) {
                    // No version from before: only the receipt can say the code moved and landed on this version.
                    val pre = receipt?.preSha; val post = receipt?.postSha
                    if (pre != null && post != null && pre != post && receipt.postVersion?.let { versionsMatch(it, after) } == true) return Updated(after)
                    return Unconfirmed
                }
                return Unchanged(after)
            }
            val reason = receipt?.owed ?: HermesUpdateLog.failure(lines) ?: exitCode?.let { "Hermes stopped with an error (exit $it)." }
            return Failed(reason ?: "The update didn’t finish.")
        }

        /** A Nous agent's end, from its own Hermes's version before and after Nous reinstalled it. */
        fun cloud(before: String?, after: String?): HermesUpdateEnd {
            after ?: return Unconfirmed
            if (before != null && versionsMatch(before, after)) return Unchanged(after)
            if (before == null) return Unconfirmed
            return Updated(after)
        }

        /** Still the old version after the run: give up early (after 4 reads) only when Hermes said it failed. */
        fun stopsReading(attempt: Int, exitCode: Int?): Boolean = exitCode != null && attempt >= 3 && exitCode != 0

        fun versionsMatch(a: String, b: String) = normalized(a) == normalized(b)

        fun normalized(version: String): String {
            var t = version.trim().lowercase()
            if (t.startsWith("hermes ")) t = t.drop(7)
            if (t.startsWith("v")) t = t.drop(1)
            return t
        }
    }
}

object HermesUpdateWords {
    /** "Finance", "Finance and Gym", "Finance, Gym and Home". */
    fun list(names: List<String>): String = when (names.size) {
        0 -> ""
        1 -> names[0]
        else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
    }

    /** "32 min", "1 hr 5 min", "under a minute". */
    fun minutes(seconds: Double): String {
        val total = ceil(seconds / 60).toInt()
        if (total < 1) return "under a minute"
        if (total < 60) return "$total min"
        val hours = total / 60; val rest = total % 60
        return if (rest == 0) "$hours hr" else "$hours hr $rest min"
    }

    /** "0.22.5 → 0.23.0" (either side may be missing). */
    fun versions(from: String?, to: String?): String? {
        val a = from?.let(HermesUpdateEnd::normalized); val b = to?.let(HermesUpdateEnd::normalized)
        return when {
            a != null && b != null && a != b -> "$a → $b"
            a != null -> a
            b != null -> "→ $b"
            else -> null
        }
    }

    const val INSTALLING = "Installing the new Hermes"
    fun restarting(name: String) = "Waiting for $name to come back"
    fun reading(name: String) = "Reading $name’s version"
    const val ASKING = "Bots finish the replies they’re working on, then Hermes installs the update and restarts. Hermes can’t skip that wait."
    const val KEEPS_GOING = "You can close this. The update keeps going, and Status & Maintenance shows how it’s doing."

    /** The sheet's headline once it ended. */
    fun headline(end: HermesUpdateEnd, name: String): String = when (end) {
        is HermesUpdateEnd.Updated -> "Updated to ${HermesUpdateEnd.normalized(end.to)}"
        is HermesUpdateEnd.UpToDate -> "Hermes Is Up to Date"
        is HermesUpdateEnd.CantUpdateHere -> "$name Can’t Update Itself"
        is HermesUpdateEnd.Unchanged -> end.version?.let { "Still on ${HermesUpdateEnd.normalized(it)}" } ?: "Version Unchanged"
        HermesUpdateEnd.Unconfirmed -> "Couldn’t Confirm the Version"
        is HermesUpdateEnd.Failed -> "The Update Didn’t Finish"
    }

    /** The line under it ([note]: what the receipt or the version read added). */
    fun line(end: HermesUpdateEnd, name: String, note: String?): String = when (end) {
        is HermesUpdateEnd.Updated -> note ?: "$name is back and running the new Hermes."
        is HermesUpdateEnd.UpToDate -> "$name runs the newest Hermes. Nothing to do."
        is HermesUpdateEnd.CantUpdateHere -> if (end.command == null) "${end.method}, so it’s updated wherever it’s run from, not from here." else "${end.method}. Run this on $name to update it:"
        is HermesUpdateEnd.Unchanged -> note ?: "The update finished, but $name still reports the same version."
        HermesUpdateEnd.Unconfirmed -> "The update finished, but $name didn’t answer with its version. Check Status & Maintenance in a minute."
        is HermesUpdateEnd.Failed -> end.reason
    }

    /** What an install method (or a refusal code) means, in plain words; null for one that updates in place. */
    fun method(code: String?): String? = when (code.orEmpty().lowercase()) {
        "docker", "image-marker", "image-marker-invalid", "docker_update_unsupported" -> "Hermes runs in a Docker container here"
        "apt", "apt_update_required" -> "Hermes was installed with the system’s package manager (APT)"
        "nix", "nixos", "nix_update_unsupported" -> "Hermes was installed with Nix"
        "commit-build", "desktop-app" -> "Hermes here is a fixed build that came with an app"
        "managed-runtime", "dashboard_update_managed_externally" -> "Hermes here is updated by whatever runs it"
        "update_not_in_place" -> "Hermes here wasn’t installed in a way it can update itself"
        else -> null
    }
}
