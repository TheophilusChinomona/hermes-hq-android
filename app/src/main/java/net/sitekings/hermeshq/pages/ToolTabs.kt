package net.sitekings.hermeshq.pages

import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.pages.kanban.KanbanApi
import net.sitekings.hermeshq.pages.kanban.KanbanBoards
import net.sitekings.hermeshq.net.asObj
import java.util.concurrent.ConcurrentHashMap

/** Is Kanban on? (docs/spec/1x-pages.md §4.2, D-P2; upstream `KanbanAvailability`). */
enum class KanbanAvailability {
    /** The Kanban API answers and a board holds a task: the tool tab is Kanban, Artifacts is a More row. */
    ON,
    /** The API answers but no board holds a task: the tool tab is Artifacts, Kanban is a More row. */
    UNUSED,
    /** 404/403: the tool tab is Artifacts and there is no Kanban anywhere. */
    ABSENT,
}

/**
 * Which tool pages a gateway shows after Bots and Chats, mirroring upstream `App/Pages/PagesTabs.swift` (`buildTabs`,
 * `moreSections`): [tab] is the one tool tab ("kanban" or "artifacts"); [moreRows] are the other tool pages, in order,
 * that belong on More's Workspace list.
 */
data class ToolTabs(val tab: String, val moreRows: List<String>) {
    companion object {
        const val KANBAN = "kanban"
        const val ARTIFACTS = "artifacts"

        fun of(availability: KanbanAvailability): ToolTabs = when (availability) {
            KanbanAvailability.ON -> ToolTabs(KANBAN, listOf(ARTIFACTS))
            KanbanAvailability.UNUSED -> ToolTabs(ARTIFACTS, listOf(KANBAN))
            KanbanAvailability.ABSENT -> ToolTabs(ARTIFACTS, emptyList())
        }

        /** The last decision per account (in memory): a transport failure keeps it. */
        private val decided = ConcurrentHashMap<String, KanbanAvailability>()

        /**
         * `GET /api/plugins/kanban/boards` (10 s). 2xx with Σ total > 0 → ON, 2xx with none → UNUSED, 404/403 → ABSENT,
         * anything else (offline, timeout, 5xx) → null: keep the last decision.
         */
        suspend fun probe(http: GatewayHttp): KanbanAvailability? {
            val a = try {
                http.request("GET", "${KanbanApi.BASE}/boards", timeoutS = 10)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return null
            }
            if (a.status == 404 || a.status == 403) return KanbanAvailability.ABSENT
            if (!a.ok) return null
            val boards = a.json().asObj()?.let(KanbanBoards::from) ?: return null
            return if (boards.taskCount > 0) KanbanAvailability.ON else KanbanAvailability.UNUSED
        }

        /** The decision last taken for [accountKey] (ABSENT until a probe answers), without a request. */
        fun cached(accountKey: String): ToolTabs = of(decided[accountKey] ?: KanbanAvailability.ABSENT)

        internal fun remember(accountKey: String, found: KanbanAvailability?): KanbanAvailability =
            (found?.also { decided[accountKey] = it } ?: decided[accountKey]) ?: KanbanAvailability.ABSENT
    }
}

/**
 * The tool tabs for the signed-in gateway: probes the Kanban API (after sign-in, a gateway switch, or on foreground
 * when the last probe is over 10 minutes old, per §4.2) and returns which tab to show and which pages go to More.
 * Without a connection it answers the cached decision.
 */
suspend fun toolTabs(model: AppModel): ToolTabs {
    val http = model.connection?.http ?: return ToolTabs.of(KanbanAvailability.ABSENT)
    val key = http.account.key
    return ToolTabs.of(ToolTabs.remember(key, ToolTabs.probe(http)))
}
