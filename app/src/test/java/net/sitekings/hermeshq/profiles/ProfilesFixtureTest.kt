package net.sitekings.hermeshq.profiles

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.net.str
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Every profile call through the real [GatewayHttp] (cookie sign-in, uploads, POST download) against the stand-in
 * gateway `tools/profiles-gateway.py --credentials <file>`. Skipped unless HERMES_PROFILES_FIXTURE_CREDENTIALS names
 * that file.
 */
class ProfilesFixtureTest {
    private val credsPath = System.getenv("HERMES_PROFILES_FIXTURE_CREDENTIALS")

    @Test fun profileManagementEndToEnd() = runBlocking {
        assumeTrue("fixture not running", credsPath != null && File(credsPath).exists())
        val creds = HermesJson.parseToJsonElement(File(credsPath!!).readText()).jsonObject
        val url = creds.str("url")!!
        OkHttpClient().newCall(Request.Builder().url("$url/__profiles/reset").post(ByteArray(0).toRequestBody()).build()).execute().close()
        val http = GatewayHttp(SignIn.password(url, creds.str("username")!!, creds.str("password")!!), onAccountChanged = {}, onRejected = {})
        SignIn.restore(http)
        val temp = Files.createTempDirectory("profiles-fixture").toFile()
        val api = ProfilesApi(GatewayProfilesTransport(http, temp))
        try {
            val first = api.list()
            assertEquals("default", first.profiles.first().name)
            assertTrue(first.profiles.single { it.name == "research" }.isDistribution)

            // Create: clone config from a profile, with a SOUL; a taken name is refused with the gateway's words.
            assertEquals("writer", api.create(CreateRequest("Writer", CreateMode.CLONE_CONFIG, "inbox-triage", soul = "# Writer\n")))
            assertEquals("# Writer\n" to true, api.soul("writer"))
            try { api.create(CreateRequest("writer", CreateMode.BLANK)); fail() } catch (e: ProfileApiError) {
                assertEquals(400, e.status); assertTrue(e.reason, e.reason.startsWith("A profile named 'writer' already exists."))
            }
            assertEquals("everything", api.create(CreateRequest("everything", CreateMode.CLONE_ALL, "research")))
            assertEquals("fresh", api.create(CreateRequest("fresh", CreateMode.BLANK, noSkills = true)))
            assertEquals(0, api.list().profiles.single { it.name == "fresh" }.skillCount)

            // Rename, then the default's display name.
            assertEquals("author", api.rename("writer", "author"))
            assertEquals("default", api.rename("default", "Ivy"))
            assertEquals("Ivy", api.list().profiles.first().displayName)

            // SOUL, description, describe-auto (asks before replacing a written one), model.
            api.saveSoul("author", "# Author\n")
            assertEquals("# Author\n", api.soul("author").first)
            assertEquals("Writes posts", api.setDescription("author", "Writes posts"))
            assertFalse(api.describeAuto("author", overwrite = false).ok)
            assertTrue(api.describeAuto("author", overwrite = true).ok)
            api.setModel("author", "anthropic", "claude-sonnet-5")
            assertEquals("claude-sonnet-5", api.list().profiles.single { it.name == "author" }.model)

            // Active profile and setup command.
            assertEquals("author", api.setActive("author"))
            assertEquals("author", api.active().active)
            assertEquals("author setup", api.setupCommand("author"))
            assertEquals("hermes setup", api.setupCommand("default"))

            // Export → the archive's folder is the profile → import it under a new name; the upload is cleaned up.
            val archive = File(temp, "author.tar.gz")
            api.export("author", archive)
            assertEquals("author", archive.inputStream().use { ArchivePeek.rootName(it) })
            try { api.importArchive(archive, "author.tar.gz", null); fail() } catch (e: ProfileApiError) { assertEquals(400, e.status) }
            assertEquals("author-copy", api.importArchive(archive, "author.tar.gz", "author-copy"))
            assertEquals("# Author\n", api.soul("author-copy").first)
            val state = OkHttpClient().newCall(Request.Builder().url("$url/__profiles/state").build()).execute().use {
                HermesJson.parseToJsonElement(it.body!!.string()).jsonObject
            }
            assertEquals("[]", state["files"].toString())

            // Delete (never default), and an unfinished delete shows in the list.
            api.delete("author-copy")
            assertFalse(api.list().profiles.any { it.name == "author-copy" })
            try { api.delete("default"); fail() } catch (_: ProfileApiError) {}
            OkHttpClient().newCall(Request.Builder().url("$url/__profiles/unfinished")
                .post("""{"name":"ghost"}""".toRequestBody()).build()).execute().close()
            val withGhost = api.list()
            assertEquals("ghost", withGhost.unfinished.single().name)
            assertTrue("ghost" in withGhost.takenNames)
        } finally {
            temp.deleteRecursively()
        }
    }
}
