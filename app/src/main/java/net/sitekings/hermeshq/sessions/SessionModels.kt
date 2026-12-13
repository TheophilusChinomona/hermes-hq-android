package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import net.sitekings.hermeshq.model.SessionRow

/**
 * The Sessions tab's values (upstream `HermesKit/Contracts+sessions.swift`, `SessionListPipeline.swift`,
 * `SessionFilterWords.swift`; docs/spec/3x-sessions.md §3). Pure: no Android types.
 */

/** A chat's one status (`V/store/session-dot-state.ts`), in menu order; the order is Sort By Status's rank. */
enum class SessionStatus(val raw: String) {
    NEEDS_INPUT("needs-input"), WORKING("working"), UNREAD("unread"), DRAFT("draft"), IDLE("idle");
    val rank: Int get() = ordinal
    companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } }
}

/** Sort By. Manual is decoded (a file from iOS may hold it) but not offered: Android has no row dragging. */
enum class SessionSortBy(val raw: String) {
    UPDATED("updated"), CREATED("created"), STATUS("status"), TOKENS("tokens"), COST("cost"), MANUAL("manual");
    companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } }
}

/** Group By: Recent (`date`), Project, Bot, Status. */
enum class SessionGroupBy(val raw: String) {
    DATE("date"), PROJECT("project"), BOT("bot"), STATUS("status");
    companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } }
}

/** Row Detail: what the row's trailing text and second line may show. Menu order. */
enum class SessionRowDetail(val raw: String) {
    TIME("updated"), PREVIEW("preview"), TOKENS("tokens"), COST("cost");
    companion object { fun of(raw: String?) = entries.firstOrNull { it.raw == raw } }
}

/** The header's status chips (Needs You, Working, New); Done is the archived chats. */
enum class SessionStatusChip { NEEDS_YOU, WORKING, NEW, DONE;
    companion object { val liveChips = listOf(NEEDS_YOU, WORKING, NEW) }
}

/** The pills under the bar: the bots (the Chats side) or the projects (Group By Project). */
enum class SessionPills { BOTS, PROJECTS }

/** What the user chose in Filter & Sort, kept per gateway account on the device (`SessionsViewPrefs`). */
data class SessionsViewPrefs(
    val sortBy: SessionSortBy = SessionSortBy.UPDATED,
    val groupBy: SessionGroupBy = SessionGroupBy.DATE,
    val rowDetail: Set<SessionRowDetail> = setOf(SessionRowDetail.PREVIEW, SessionRowDetail.TIME),
    val statusFilter: Set<SessionStatus> = emptySet(),
    val projectFilter: Set<String> = emptySet(),
    val showArchived: Boolean = false,
    val botFaces: Boolean = true,
    val projectChatsInRecent: Boolean = true,
    val showProjects: Boolean = false,
    /** Android shows Preview under Recent by default (the owner's list, 2026-12-12); iOS starts it off. */
    val recentPreview: Boolean = true,
    /** Show › Outside Chats and Show › Background Runs (iOS keeps them in the device state next to these). */
    val showOutside: Boolean = false,
    val showRuns: Boolean = false,
) {
    val pills: SessionPills get() = if (groupBy == SessionGroupBy.PROJECT) SessionPills.PROJECTS else SessionPills.BOTS

    fun withPills(p: SessionPills): SessionsViewPrefs = when {
        p == SessionPills.PROJECTS -> copy(groupBy = SessionGroupBy.PROJECT)
        groupBy == SessionGroupBy.PROJECT -> copy(groupBy = SessionGroupBy.DATE)
        else -> this
    }

    /** Recent's one-line rows: Group By Recent and Group By Project. */
    val recentRows: Boolean get() = SessionListPipeline.isFresh(this) || (groupBy == SessionGroupBy.PROJECT && !SessionListPipeline.isFlat(this))

    /** What the rows show: `rowDetail`, with Preview from `recentPreview` under the one-line layouts. */
    val shownDetail: Set<SessionRowDetail> get() = when {
        !recentRows -> rowDetail
        recentPreview -> rowDetail + SessionRowDetail.PREVIEW
        else -> rowDetail - SessionRowDetail.PREVIEW
    }

    fun toJson(): JsonObject = buildJsonObject {
        put("sortBy", sortBy.raw); put("groupBy", groupBy.raw)
        putJsonArray("rowDetail") { SessionRowDetail.entries.filter { it in rowDetail }.forEach { add(JsonPrimitive(it.raw)) } }
        putJsonArray("statusFilter") { SessionStatus.entries.filter { it in statusFilter }.forEach { add(JsonPrimitive(it.raw)) } }
        putJsonArray("projectFilter") { projectFilter.sorted().forEach { add(JsonPrimitive(it)) } }
        put("showArchived", showArchived); put("botFaces", botFaces); put("projectChatsInRecent", projectChatsInRecent)
        put("showProjects", showProjects); put("recentPreview", recentPreview); put("showOutside", showOutside); put("showRuns", showRuns)
    }

    companion object {
        /** Lenient: a value this build does not know reads as that field's default, never an error. */
        fun fromJson(e: JsonElement?): SessionsViewPrefs {
            val o = e as? JsonObject ?: return SessionsViewPrefs()
            val d = SessionsViewPrefs()
            fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            fun bool(k: String, def: Boolean) = (o[k] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: def
            fun list(k: String): List<String>? = (o[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            return SessionsViewPrefs(
                sortBy = SessionSortBy.of(str("sortBy")) ?: d.sortBy,
                groupBy = SessionGroupBy.of(str("groupBy")) ?: d.groupBy,
                rowDetail = list("rowDetail")?.mapNotNull(SessionRowDetail::of)?.toSet() ?: d.rowDetail,
                statusFilter = list("statusFilter")?.mapNotNull(SessionStatus::of)?.toSet() ?: d.statusFilter,
                projectFilter = list("projectFilter")?.toSet() ?: d.projectFilter,
                showArchived = bool("showArchived", d.showArchived), botFaces = bool("botFaces", d.botFaces),
                projectChatsInRecent = bool("projectChatsInRecent", d.projectChatsInRecent),
                showProjects = bool("showProjects", d.showProjects), recentPreview = bool("recentPreview", d.recentPreview),
                showOutside = bool("showOutside", d.showOutside), showRuns = bool("showRuns", d.showRuns),
            )
        }
    }
}

/** A row's pending line: a send that may never have arrived wins over words typed and not sent (§9.4). */
data class SessionPending(val failed: Boolean, val text: String) {
    val prefix: String get() = if (failed) "Not Delivered:" else "Draft:"
    companion object {
        fun pending(lost: String?, draft: String?): SessionPending? {
            if (lost != null) return SessionPending(true, lost.trim())
            val typed = (draft ?: "").trim()
            return if (typed.isEmpty()) null else SessionPending(false, typed)
        }
    }
}

/**
 * One chat as the pipeline sees it (upstream `SessionSummary`): the stored row's words and numbers, and what this app
 * knows live (status, running). Times are unix seconds; null when absent.
 */
data class SessionItem(
    val id: String,
    val profile: String,
    val title: String = "",
    val preview: String? = null,
    val lastActive: Double? = null,
    val startedAt: Double? = null,
    val source: String? = null,
    val cwd: String? = null,
    val pinned: Boolean = false,
    val unread: Boolean = false,
    val archived: Boolean = false,
    val status: SessionStatus = SessionStatus.IDLE,
    val isRunning: Boolean = false,
    val tokens: Long = 0,
    val cost: Double = 0.0,
    val metadata: String = "",
    val pending: SessionPending? = null,
    /** A messaging platform's chat or a background run: listed under Other Apps, not with the chats. */
    val outside: Boolean = false,
    val projectPinned: Boolean = false,
    /** A running chat's newest step ("Running grep -n …"), named instead of "Working…". */
    val step: String? = null,
    val row: SessionRow? = null,
) {
    companion object {
        /** A stored row and what is known live about it. */
        fun of(row: SessionRow, waiting: Boolean = false, working: Boolean = false, pending: SessionPending? = null, outside: Boolean = false, step: String? = null): SessionItem {
            val status = when {
                waiting -> SessionStatus.NEEDS_INPUT
                working -> SessionStatus.WORKING
                row.unread -> SessionStatus.UNREAD
                pending != null && !pending.failed -> SessionStatus.DRAFT
                else -> SessionStatus.IDLE
            }
            val cost = row.actualCostUsd?.takeIf { it > 0 } ?: row.estimatedCostUsd ?: 0.0
            return SessionItem(
                id = row.id, profile = row.profile, title = row.title?.trim().orEmpty(), preview = row.preview,
                lastActive = row.lastActive.takeIf { it > 0 }, startedAt = row.startedAt.takeIf { it > 0 }, source = row.source,
                cwd = row.cwd, pinned = row.pinned, unread = row.unread, archived = row.archived, status = status,
                isRunning = working || waiting, tokens = row.inputTokens + row.outputTokens, cost = if (cost.isFinite()) cost else 0.0,
                metadata = SessionRowWords.metadata(row.gitBranch, row.model, row.messageCount, row.toolCallCount),
                pending = pending, outside = outside, step = step?.takeIf { working && !waiting }, row = row,
            )
        }
    }
}

/** What a project's chats amount to: needs the owner, a reply not read, at work, nothing. */
enum class SessionProjectState(val spoken: String?) {
    NEEDS_YOU("Needs you"), READY("New"), WORKING("Working"), QUIET(null);
    companion object {
        fun primary(s: SessionItem): SessionProjectState = when {
            s.status == SessionStatus.NEEDS_INPUT -> NEEDS_YOU
            s.unread -> READY
            s.isRunning || s.status == SessionStatus.WORKING -> WORKING
            else -> QUIET
        }
    }
}

/**
 * One group the list draws (upstream `SessionGroup`): a titled section, a project's card row, the Other Apps row, or
 * an untitled run.
 */
data class SessionGroup(
    val id: String,
    val title: String,
    val sessions: List<SessionItem>,
    val collapsed: Boolean = false,
    val total: Int = 0,
    val unread: Int = 0,
    val more: Int = 0,
    val expanded: Boolean = false,
    /** A platform folder (Other Apps page). */
    val source: String? = null,
    val platforms: List<String> = emptyList(),
    val waiting: Boolean = false,
    val newest: Double? = null,
    val latestTitle: String? = null,
    val profiles: List<String> = emptyList(),
    val needs: Int = 0,
    val busy: Int = 0,
    val ready: Int = 0,
    val working: Boolean = false,
    val favorite: Boolean = false,
    val pathSuffix: String? = null,
    val verifiedEmpty: Boolean = false,
    /** Under a bot chip: how many chats the project holds under every bot. */
    val whole: Int? = null,
    /** The project page's key (the page's header group). */
    val pageKey: String? = null,
    val branch: String? = null,
    val digestTitle: String? = null,
    val digestSubtitle: String? = null,
    val digestState: SessionProjectState? = null,
    val digestProfile: String? = null,
)
