package net.sitekings.hermeshq.sessions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Projects side's row words and a project page's count (owner's screenshots, upstream `SessionProjectSummary`). */
class ProjectRowWordsTest {
    private fun g(state: SessionProjectState?, needs: Int = 0, busy: Int = 0, ready: Int = 0, total: Int = 3, subtitle: String? = null,
        latest: String? = "Newest chat", path: String? = null, empty: Boolean = false, whole: Int? = null) =
        SessionGroup("project:x", "X", emptyList(), total = total, needs = needs, busy = busy, ready = ready, digestState = state,
            digestSubtitle = subtitle, latestTitle = latest, pathSuffix = path, verifiedEmpty = empty, whole = whole)

    @Test fun statusSaysWhatTheProjectIsDoing() {
        assertEquals("Working", ProjectRowWords.status(g(SessionProjectState.WORKING, busy = 1)))
        assertEquals("2 working", ProjectRowWords.status(g(SessionProjectState.WORKING, busy = 2)))
        assertEquals("4 new", ProjectRowWords.status(g(SessionProjectState.READY, ready = 4)))
        assertEquals("1 new", ProjectRowWords.status(g(SessionProjectState.READY, ready = 0)))
        assertEquals("Needs you", ProjectRowWords.status(g(SessionProjectState.NEEDS_YOU, needs = 1)))
        assertEquals("3 need you", ProjectRowWords.status(g(SessionProjectState.NEEDS_YOU, needs = 3)))
        assertNull(ProjectRowWords.status(g(SessionProjectState.QUIET)))
        assertNull(ProjectRowWords.status(g(null)))
    }

    @Test fun previewPrefersThePathThenTheDigestThenTheNewestChat() {
        assertEquals("work/garden", ProjectRowWords.preview(g(SessionProjectState.READY, subtitle = "Plant list", path = "work/garden"), home = false))
        assertEquals("Plant list", ProjectRowWords.preview(g(SessionProjectState.WORKING, subtitle = "Plant list"), home = false))
        assertEquals("Newest chat", ProjectRowWords.preview(g(SessionProjectState.QUIET, subtitle = "  "), home = false))
        assertEquals("Chats without a project", ProjectRowWords.preview(g(SessionProjectState.QUIET), home = true))
        assertEquals("No chats yet", ProjectRowWords.preview(g(null, total = 0, empty = true), home = false))
        assertEquals("No recent chats", ProjectRowWords.preview(g(null, total = 0), home = false))
        // Under a bot chip the project still holds chats of other bots: not "No recent chats".
        assertEquals("Newest chat", ProjectRowWords.preview(g(null, total = 0, whole = 5), home = false))
    }

    @Test fun openChatsCount() {
        assertEquals("1 open chat", ProjectRowWords.openChats(1))
        assertEquals("12 open chats", ProjectRowWords.openChats(12))
    }

    @Test fun pipelineGivesTheDirectoryRowItsStatus() {
        val byProfile = mapOf("default" to listOf(
            SessionProject("g", "Garden", "/p/garden", listOf("/p/garden")),
            SessionProject("t", "Trips", "/p/trips", listOf("/p/trips")),
        ))
        val rows = listOf(
            SessionItem("a", "default", title = "Seed order", cwd = "/p/garden", lastActive = 300.0, isRunning = true),
            SessionItem("b", "default", title = "Hedge quote", cwd = "/p/garden", lastActive = 200.0),
            SessionItem("c", "default", title = "Lisbon days", cwd = "/p/trips", lastActive = 100.0, unread = true),
        )
        val groups = SessionListPipeline.groups(SessionListInput(live = rows, projectsByProfile = byProfile,
            projects = SessionProjects.menuEntries(byProfile, listOf("default")), prefs = SessionsViewPrefs(groupBy = SessionGroupBy.PROJECT)))
        val garden = groups.first { SessionListPipeline.projectKey(it.id)?.contains("garden") == true }
        val trips = groups.first { SessionListPipeline.projectKey(it.id)?.contains("trips") == true }
        assertEquals("Working", ProjectRowWords.status(garden))
        assertEquals("Seed order", ProjectRowWords.preview(garden, home = false))
        assertEquals("1 new", ProjectRowWords.status(trips))
        assertEquals("Lisbon days", ProjectRowWords.preview(trips, home = false))
    }
}
