package net.sitekings.hermeshq.more

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.chat.ChatWorkspace
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * More › Files and Changes against upstream's morepages fixture (`morepages/workspace.py`). Skipped unless
 * HERMES_MOREPAGES_CREDENTIALS names the fixture's credentials file.
 */
class MoreWorkspaceFixtureTest {
    private val credsPath = System.getenv("HERMES_MOREPAGES_CREDENTIALS")

    private suspend fun signIn(): GatewayHttp {
        val c = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val http = GatewayHttp(SignIn.password(c.str("url")!!, c.str("username")!!, c.str("password")!!), onAccountChanged = {}, onRejected = {})
        SignIn.restore(http)
        return http
    }

    @Test fun filesAndChangesRead() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val http = signIn()
        val api = MoreWorkspaceApi(http, "default")
        val cwd = api.defaultCwd()
        assertEquals("/home/hermes/projects/site", cwd)
        val root = MoreWorkspaceRoot.resolve(null, null, cwd)!!
        assertEquals(MoreWorkspaceRoot.Source.GATEWAY, root.source)
        val ws = ChatWorkspace(http, "default")
        val entries = MoreWorkspaceRoot.dedupedEntries(ws.list(root.path))
        assertTrue(entries.any { it.name == "src" && it.isDirectory })
        assertTrue(entries.any { it.name == "README.md" && !it.isDirectory })
        val big = api.readText("${root.path}/build.log")
        assertTrue(big.truncated)
        assertTrue(MoreWorkspaceRoot.truncatedNotice(big.byteSize).startsWith("Showing the first 512 KB of 3"))
        val changes = MoreWorkspaceRoot.dedupedChanges(ws.changes(root.path))
        assertTrue(changes.isNotEmpty())
        assertTrue(changes.all { MoreWorkspaceRoot.changeLine(it).isNotEmpty() })
        assertTrue(ws.diff(root.path, changes.first()).isNotBlank())
        // A folder that isn't a repository lists no changes (as Hermes does): the page says No Changes.
        assertTrue(ws.changes("/home/hermes/projects/notes").isEmpty())
        // A folder that refuses: the words, never the code.
        val refused = try { ws.list("${root.path}/private"); null } catch (e: GatewayError) { e.message }
        if (refused != null) assertTrue(MoreWorkspaceRoot.folderErrorText(refused, false).title.isNotEmpty())
    }
}
