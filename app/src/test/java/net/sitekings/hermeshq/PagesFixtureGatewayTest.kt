package net.sitekings.hermeshq

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.int
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.pages.KanbanAvailability
import net.sitekings.hermeshq.pages.ToolTabs
import net.sitekings.hermeshq.pages.artifacts.ArtifactKind
import net.sitekings.hermeshq.pages.artifacts.ArtifactsStore
import net.sitekings.hermeshq.pages.kanban.KanbanStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * End to end against upstream's pages fixture (windows/ci/fixtures/pages-fixture-gateway.py): the tab probe, the
 * board, moves (one the gateway refuses), a new task, a comment, and the Artifacts index with a file open. Skipped
 * unless HERMES_PAGES_FIXTURE_CREDENTIALS names the credentials file the fixture wrote.
 */
class PagesFixtureGatewayTest {
    private val credsPath = System.getenv("HERMES_PAGES_FIXTURE_CREDENTIALS")

    private suspend fun signIn(): GatewayHttp {
        val creds = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val account = SignIn.password(creds.str("url")!!, creds.str("username")!!, creds.str("password")!!)
        val http = GatewayHttp(account, onAccountChanged = {}, onRejected = {})
        SignIn.restore(http)
        return http
    }

    @Test fun kanbanBoardMovesAndNewTasks() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val http = signIn()
            assertEquals(KanbanAvailability.ON, ToolTabs.probe(http))
            assertEquals(ToolTabs("kanban", listOf("artifacts")), ToolTabs.of(KanbanAvailability.ON))

            val store = KanbanStore(http, scope)
            store.refresh(force = true)
            val s = store.state.value
            assertNull(s.error)
            assertEquals("release-2-4", s.effectiveSlug)
            assertEquals("Release 2.4", s.title)
            assertTrue(s.profiles.any { it.name == "deploys" })
            assertEquals("default", s.resolvedDefault)
            val board = s.board!!
            val approve = board.allTasks.first { it.title == "Approve the 2.4 release notes" }
            assertEquals("blocked", approve.status)

            // A move the gateway refuses (a running task's child into Ready) comes back with its reason.
            val changelog = board.allTasks.first { it.title == "Publish the 2.4 changelog" }
            val refused = store.move(changelog, "ready")
            assertNotNull(refused)
            assertEquals(changelog.status, store.state.value.board!!.task(changelog.id)!!.status)

            // An allowed move lands.
            val record = board.allTasks.first { it.title == "Record the export demo" }
            assertNull(store.move(record, "ready"))
            assertEquals("ready", store.state.value.board!!.task(record.id)!!.status)

            // A new task, assigned, in Triage.
            val warning = store.create(KanbanStore.NewTask("Draft the 2.5 plan", "Outline only.", "research", 2, emptyList(), "triage", false))
            assertNull(warning)
            val made = store.state.value.board!!.allTasks.first { it.title == "Draft the 2.5 plan" }
            assertEquals("triage", made.status)
            assertEquals("research", made.assignee)

            // A comment shows on the task page.
            store.api.comment(approve.id, "Looks good to me.", "")
            val detail = store.api.task(approve.id, "")
            assertTrue(detail.comments.any { it.body == "Looks good to me." && it.author == "desktop" })

            val state = http.json("GET", "/__fixture/state").asObj()!!
            assertTrue(state["rest"]!!.jsonArray.isNotEmpty())
            delay(600)
            assertTrue("a move nudges the dispatcher", (http.json("GET", "/__fixture/state").asObj()!!.int("dispatch") ?: 0) >= 1)
        } finally {
            scope.cancel()
        }
    }

    @Test fun artifactsIndexAndOpen() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val http = signIn()
            val store = ArtifactsStore(http, scope)
            store.refresh(listOf("default", "inbox", "deploys", "research", "finance"), { it }, force = true)
            val done = withTimeout(60_000) { store.state.first { it.loaded && !it.refreshing } }
            assertNull(done.error)
            val values = done.all.map { it.value }
            assertTrue(values.toString(), "/home/hermes/reading/results.png" in values)
            assertTrue(values.toString(), "/home/hermes/out/report.pdf" in values)
            assertTrue(values.toString(), "https://example.org/papers/open-planning" in values)
            assertTrue("no cut-off link", values.none { it.endsWith("…") })

            val picture = done.all.first { it.value == "/home/hermes/reading/results.png" }
            assertEquals(ArtifactKind.IMAGE, picture.kind)
            assertEquals("research", picture.profile)
            assertTrue(store.imageDataUrl(picture).startsWith("data:image/png;base64,"))

            val summary = done.all.first { it.value == "/home/hermes/reading/summary.md" }
            assertTrue(store.text(summary).contains("# Morning reading"))
        } finally {
            scope.cancel()
        }
    }
}
