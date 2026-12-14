package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * [coding-pr-review] The PR card (upstream `PullRequestCard` + `PullRequestCardDetail`): what a coding chat's card shows,
 * apart from its drawing. The state line, the name, the place (repo · branch → base), Checks and Changes from a
 * `detail: true` answer, the actions (Open on GitHub, Ask <bot> to Fix Checks…, Ask <bot> to Merge…), and the chat's
 * other pull requests ("Also in This Chat").
 */
class PullRequestCard private constructor(
    val status: PrStatus,
    val focus: Focus,
    /** What the card is about: the lead or the focused item, as one item. */
    val shown: PrItem,
    val chatTitle: String,
    val botName: String,
) {
    /** Which of the chat's pull requests or branches the card shows: the lead, or one of `items` by its place. */
    sealed class Focus {
        data object Lead : Focus()
        data class Item(val index: Int) : Focus()
    }

    sealed class Action {
        data class OpenOnGitHub(val url: String) : Action()
        data class AskToMerge(val words: String) : Action()
        data class AskToFixChecks(val words: String) : Action()
    }

    data class Other(val focus: Focus, val state: PrStatus.State, val label: String)

    data class ChecksRow(val words: String, val state: PrChecks.State, val runs: List<PrChecks.Run>?)

    data class FileRow(val path: String, val name: String, val folder: String?, val counts: String?, val patch: String?, val binary: Boolean, val tooLarge: Boolean) {
        /** What the row says under its name instead of a diff. */
        val note: String? get() = when { binary -> "Binary file"; tooLarge -> "Too large to show here"; else -> null }
    }

    /** "Pull Request", or "Branch" when there is no number. */
    val title: String get() = if (shown.number == null) "Branch" else "Pull Request"

    private val onLead: Boolean get() = focus == Focus.Lead || focus == leadFocus(status)

    /** The owner's manual Closed mark applies to the lead only. */
    val isLeadManual: Boolean get() = onLead && status.manual

    val stateWords: String get() = when {
        isLeadManual -> "Closed, marked by you"
        shown.state == PrStatus.State.UNKNOWN -> "Status Unknown"
        else -> shown.status.label
    }

    val markState: PrStatus.State get() = if (isLeadManual) PrStatus.State.CLOSED else shown.state

    val unknownNotice: String? get() = if (shown.state == PrStatus.State.UNKNOWN && !isLeadManual) status.unknownExplanation else null

    /** true: Mark as Closed; false: Reopen; null: neither (not the lead, or a state that can't be marked). */
    val markClosedToggle: Boolean? get() {
        if (!onLead) return null
        if (status.manual) return false
        val eligible = if (status.items != null) setOf(PrStatus.State.DRAFT, PrStatus.State.OPEN, PrStatus.State.NONE, PrStatus.State.UNKNOWN)
        else setOf(PrStatus.State.DRAFT, PrStatus.State.NONE, PrStatus.State.UNKNOWN)
        return if (status.state in eligible) true else null
    }

    val name: String get() = shown.title?.trim()?.takeIf { it.isNotEmpty() } ?: chatTitle.trim().ifEmpty { "Untitled Chat" }

    /** "example/app · fix/reconnect-crash → main", each part only when known. */
    val place: String? get() {
        val parts = ArrayList<String>()
        shown.repo?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += it }
        val base = shown.base?.trim().orEmpty()
        shown.branch?.trim()?.takeIf { it.isNotEmpty() }?.let { parts += if (base.isEmpty()) it else "$it → $base" }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    private val waiting: Boolean get() = shown.state == PrStatus.State.DRAFT || shown.state == PrStatus.State.OPEN

    val actions: List<Action> get() = buildList {
        shown.url?.let { add(Action.OpenOnGitHub(it)) }
        fixChecksWords?.let { add(Action.AskToFixChecks(it)) }
        if (waiting && !isLeadManual) mergeWords(shown.number, shown.branch, shown.base)?.let { add(Action.AskToMerge(it)) }
    }

    /** The confirmation's title for Ask to Merge: a warning when merging now carries risk. */
    fun mergeConfirmTitle(chatWorking: Boolean = false): String = when {
        shown.checks?.state == PrChecks.State.FAILED -> "Checks Are Failing — Merge Anyway?"
        shown.state == PrStatus.State.DRAFT -> if (shown.number == null) "Merge Unopened Branch?" else "Merge Draft Pull Request?"
        chatWorking -> "$botName Is Still Working — Merge?"
        else -> mergeTitle.replace("…", "")
    }

    val mergeTitle: String get() = "Ask $botName to Merge…"
    val fixChecksTitle: String get() = "Ask $botName to Fix Checks…"

    val fixChecksWords: String? get() {
        if (!waiting || isLeadManual || shown.checks?.state != PrChecks.State.FAILED) return null
        val number = shown.number ?: return null
        return "The checks on pull request #$number are failing. Fix them."
    }

    /** Every other pull request or branch of the chat (only when it lists more than one). */
    val others: List<Other> get() {
        val items = status.items ?: return emptyList()
        if (items.size <= 1) return emptyList()
        val current = (focus as? Focus.Item)?.index ?: leadIndex(status)
        return items.mapIndexedNotNull { i, it -> if (i == current || it.state == PrStatus.State.NONE) null else Other(Focus.Item(i), it.state, it.label) }
    }

    val checksRow: ChecksRow? get() {
        if (!waiting) return null
        val c = shown.checks ?: return null
        val total = c.total
        val noun = if (total == 1) "check" else "checks"
        val words = when (c.state) {
            PrChecks.State.PASSED -> if (total == 1) "1 check passed" else "$total checks passed"
            PrChecks.State.FAILED -> "${maxOf(1, c.failed)} of $total $noun failing"
            PrChecks.State.RUNNING -> "${maxOf(1, c.running)} of $total $noun running"
        }
        return ChecksRow(words, c.state, c.runs?.takeIf { it.isNotEmpty() })
    }

    val fileRows: List<FileRow> get() {
        if (shown.state !in setOf(PrStatus.State.DRAFT, PrStatus.State.OPEN, PrStatus.State.MERGED)) return emptyList()
        val files = shown.files ?: return emptyList()
        return files.map { f ->
            val parts = f.path.split('/').filter { it.isNotEmpty() }
            FileRow(
                f.path, parts.lastOrNull() ?: f.path, if (parts.size > 1) parts.dropLast(1).joinToString("/") else null,
                if (f.binary) null else "+${f.additions} −${f.deletions}", f.patch, f.binary, f.patchCut,
            )
        }
    }

    val changesLabel: String? get() {
        if (fileRows.isEmpty()) return null
        val size = shown.size ?: return "Changes"
        return "Changes · ${if (size.files == 1) "1 file" else "${size.files} files"} · ${size.diffText}"
    }

    val moreFilesWords: String? get() {
        val rows = fileRows.size
        val size = shown.size ?: return null
        if (rows == 0) return null
        val more = maxOf(0, size.files - rows)
        return when (more) { 0 -> null; 1 -> "and 1 more file"; else -> "and $more more files" }
    }

    companion object {
        /** No card where the row draws no mark (no status, or no code changes). */
        fun of(status: PrStatus?, focus: Focus = Focus.Lead, chatTitle: String, botName: String): PullRequestCard? {
            if (status == null || status.state == PrStatus.State.NONE) return null
            val items = status.items.orEmpty()
            val resolved = if (focus is Focus.Item && focus.index !in items.indices) Focus.Lead else focus
            val shown = if (resolved is Focus.Item) items[resolved.index] else lead(status)
            if (shown.state == PrStatus.State.NONE) return null
            return PullRequestCard(status, resolved, shown, chatTitle, botName)
        }

        fun lead(status: PrStatus): PrItem = leadIndex(status)?.let { status.items?.get(it) }
            ?: PrItem(status.state, status.repo, status.branch, status.number, status.url, if (status.number != null) "github" else "git",
                status.size, status.checks, status.title, status.base)

        /** The place in `items` of the entry the top-level answer was picked from: same number, else same repo and branch. */
        fun leadIndex(status: PrStatus): Int? {
            val items = status.items?.takeIf { it.isNotEmpty() } ?: return null
            status.number?.let { n -> items.indexOfFirst { it.number == n }.takeIf { it >= 0 }?.let { return it } }
            if (status.number == null && status.branch != null) {
                items.indexOfFirst { it.number == null && it.branch == status.branch && it.repo == status.repo }.takeIf { it >= 0 }?.let { return it }
            }
            return null
        }

        private fun leadFocus(status: PrStatus): Focus? = leadIndex(status)?.let { Focus.Item(it) }

        /** "Merge pull request #24.", else "Merge the branch <branch> into <base>." (or without a known base). */
        fun mergeWords(number: Int?, branch: String?, base: String?): String? {
            if (number != null) return "Merge pull request #$number."
            val b = branch?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val into = base?.trim()?.takeIf { it.isNotEmpty() }
            return if (into != null) "Merge the branch $b into $into." else "Merge the branch $b."
        }

        /** One Chat Info row under the info: its title, the mark it draws, its words, and the focus the card opens on. */
        data class InfoRow(val title: String, val state: PrStatus.State, val label: String, val focus: Focus)

        /**
         * [pr-multi] Chat Info's pull request rows: the one answer, or each pull request and branch when there are several
         * (with "Code Changes · Closed, marked by you" first under the owner's own mark).
         */
        fun infoRows(pr: PrStatus?): List<InfoRow> {
            if (pr == null) return emptyList()
            val items = pr.items.orEmpty()
            if (!(items.size > 1 || (pr.manual && items.isNotEmpty()))) return listOf(InfoRow("Pull Request", pr.state, pr.summary, Focus.Lead))
            val listed = items.mapIndexed { i, it -> InfoRow(if (it.number == null) "Branch" else "Pull Request", it.state, it.label, Focus.Item(i)) }
            return if (pr.manual) listOf(InfoRow("Code Changes", pr.state, "Closed, marked by you", Focus.Lead)) + listed else listed
        }

        /** [pr-buckets] The project's count line: chats counted under each state they hold (upstream `pullRequestCounts`). */
        fun counts(statuses: List<PrStatus?>): Map<PrStatus.State, Int> {
            val out = HashMap<PrStatus.State, Int>()
            statuses.forEach { s -> s?.countedStates?.forEach { out[it] = (out[it] ?: 0) + 1 } }
            return out
        }

        /** The count line's states, in order: a state at zero is not drawn unless it is the picked one. */
        fun shownStates(counts: Map<PrStatus.State, Int>, selected: PrStatus.State?): List<PrStatus.State> =
            listOf(PrStatus.State.NONE, PrStatus.State.DRAFT, PrStatus.State.OPEN, PrStatus.State.MERGED, PrStatus.State.CLOSED, PrStatus.State.UNKNOWN)
                .filter { (counts[it] ?: 0) > 0 || it == selected }

        /** The picked state's word in its ring ("58 Merged"). */
        fun stateWord(state: PrStatus.State): String = when (state) {
            PrStatus.State.NONE -> "No PR"; PrStatus.State.DRAFT -> "Draft"; PrStatus.State.OPEN -> "Open"
            PrStatus.State.MERGED -> "Merged"; PrStatus.State.CLOSED -> "Closed"; PrStatus.State.UNKNOWN -> "Unknown"
        }

        /** What TalkBack says for a count: "Open PR, 3 loaded chats". */
        fun spokenCount(state: PrStatus.State, count: Int): String {
            val status = when (state) {
                PrStatus.State.NONE -> "No PR yet"; PrStatus.State.UNKNOWN -> "PR status unknown"
                else -> PrStatus(state).label + " PR"
            }
            return "$status, $count loaded ${if (count == 1) "chat" else "chats"}"
        }

        /** The card's status with a fresh answer: the new one, unless the chat's code is gone from it. */
        fun refreshed(old: PrStatus, new: PrStatus?): PrStatus =
            if (new == null || new.state == PrStatus.State.NONE || new.state == PrStatus.State.UNKNOWN) old else new
    }
}

/** Numbered unified-diff lines for a file's page (upstream `PullRequestDiffLines`): tap a line to comment on it. */
object PullRequestDiffLines {
    enum class Kind { HUNK, CONTEXT, ADDED, REMOVED }
    data class Line(val id: Int, val number: Int?, val kind: Kind, val text: String)

    private val hunk = Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@""")

    fun parse(raw: String): List<Line> {
        val out = ArrayList<Line>()
        var id = 0
        var old = 1
        var new = 1
        var inHunk = false
        for (s in raw.replace("\r\n", "\n").split('\n')) {
            if (s.startsWith("diff --git") || s.startsWith("index ") || s.startsWith("--- ") || s.startsWith("+++ ")) continue
            if (s.startsWith("@@")) {
                val m = hunk.find(s) ?: continue
                old = m.groupValues[1].toInt(); new = m.groupValues[2].toInt(); inHunk = true
                out += Line(id++, null, Kind.HUNK, s)
                continue
            }
            if (s.startsWith("\\")) continue
            if (!inHunk) {
                val kind = when { s.startsWith("+") -> Kind.ADDED; s.startsWith("-") -> Kind.REMOVED; else -> Kind.CONTEXT }
                out += Line(id, id + 1, kind, s); id++
                continue
            }
            when {
                s.startsWith("+") -> { out += Line(id++, new, Kind.ADDED, s); new++ }
                s.startsWith("-") -> { out += Line(id++, old, Kind.REMOVED, s); old++ }
                else -> { out += Line(id++, new, Kind.CONTEXT, s); old++; new++ }
            }
        }
        // A patch's trailing newline is not a line of its own.
        if (out.lastOrNull()?.let { it.kind == Kind.CONTEXT && it.text.isEmpty() } == true) out.removeAt(out.lastIndex)
        return out
    }

    /** The targeted comment sent to the chat's bot. */
    fun commentMessage(path: String, lineNumber: Int, codeLine: String, note: String): String {
        val n = note.trim()
        val code = codeLine.trim()
        return if (code.isEmpty()) "In `$path` line $lineNumber:\n\n$n" else "In `$path` line $lineNumber (`$code`):\n\n$n"
    }
}

/** [pr-manage] The owner's own label on a chat (`PUT …/sessions/pr-mark`): nothing in any repository changes. */
object PrMark {
    const val PATH = "/api/plugins/hermes-hq-push/sessions/pr-mark"
    fun body(profile: String, id: String, closed: Boolean): JsonObject = buildJsonObject { put("profile", profile); put("id", id); put("closed", closed) }
}
