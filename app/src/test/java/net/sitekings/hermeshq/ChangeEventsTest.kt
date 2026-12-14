package net.sitekings.hermeshq

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.more.TasksApi
import net.sitekings.hermeshq.more.TasksStore
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.sessions.projectsAffected
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** `projects.changed` and `tasks.changed` read the lists again (iOS SessionStore / TasksStore). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChangeEventsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() = scope.cancel()
    private fun obj(s: String) = HermesJson.parseToJsonElement(s) as JsonObject

    @Test fun projectsChangedNamesItsBots() {
        assertNull(projectsAffected(obj("{}")))                                  // a legacy `{}`: every bot
        assertNull(projectsAffected(obj("""{"profiles":["atlas"],"full_refresh":true}""")))
        assertEquals(setOf("atlas", "nova"), projectsAffected(obj("""{"profiles":[" atlas ",""],"profile_seqs":{"nova":4},"broadcast_id":"b1"}""")))
    }

    @Test fun tasksChangedReadsTheListAgain() = runBlocking {
        val store = TasksStore(TasksApi(GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})), scope)
        store.tasksChanged(); store.tasksChanged() // coalesced into one read
        withTimeout(10_000) { store.state.first { it.loaded } }
        assertTrue(store.state.value.tasks.isNotEmpty())
    }
}
