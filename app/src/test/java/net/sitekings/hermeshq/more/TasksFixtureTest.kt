package net.sitekings.hermeshq.more

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Tasks against upstream's pages fixture (its /api/plugins/hermes-hq-push/tasks routes): list → add → mark done (with a
 * stale rev first, so the 409 path runs) → delete. Skipped unless HERMES_MOREPAGES_CREDENTIALS names the credentials file.
 */
class TasksFixtureTest {
    private val credsPath = System.getenv("HERMES_MOREPAGES_CREDENTIALS")

    private suspend fun signIn(): GatewayHttp {
        val c = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val http = GatewayHttp(SignIn.password(c.str("url")!!, c.str("username")!!, c.str("password")!!), onAccountChanged = {}, onRejected = {})
        SignIn.restore(http)
        return http
    }

    @Test fun listAddDoneDelete() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val api = TasksApi(signIn())
        val first = api.list()
        assertNotNull(first.tasks)
        assertTrue(api.list(first.rev).unchanged)

        val made = api.create(TasksStore.newTaskFields("Android fixture task", "", "2026-11-05", null))
        assertEquals("Android fixture task", made.title)
        assertEquals("2026-11-05", made.due)
        assertTrue(api.list().tasks!!.any { it.id == made.id })

        // A stale rev: the gateway answers 409 with its copy, which didn't touch status, so the edit goes through on retry.
        val done = api.patch(made.copy(rev = made.rev - 1), mapOf("status" to JsonPrimitive("done")))
        assertTrue(done.isDone)
        assertTrue(done.rev > made.rev)

        api.delete(made.id)
        assertFalse(api.list().tasks!!.any { it.id == made.id })
    }
}
