package net.sitekings.hermeshq.profiles

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.chat.attachments.StagedFile
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.HttpAnswer
import okhttp3.Headers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** Request and answer shapes of [ProfilesApi], against `hermes_cli/web_routers/profiles.py` and the Desktop's api/profiles.ts. */
class ProfilesApiTest {
    private class Fake : ProfilesTransport {
        val calls = ArrayList<Triple<String, String, JsonElement?>>()
        val answers = ArrayDeque<HttpAnswer>()
        var timeoutNext = false
        val staged = ArrayList<String>()
        val released = ArrayList<String>()
        fun answer(status: Int, body: String) { answers.addLast(HttpAnswer(status, body, Headers.headersOf())) }
        override suspend fun request(method: String, path: String, body: JsonElement?, timeoutS: Long): HttpAnswer {
            calls += Triple(method, path, body)
            if (timeoutNext) { timeoutNext = false; throw GatewayError("timeout") }
            return answers.removeFirst()
        }
        override suspend fun download(path: String, to: File, ceiling: Long, body: JsonElement): HttpAnswer {
            calls += Triple("POST", path, body)
            val a = answers.removeFirst()
            if (a.ok) to.writeText("archive")
            return a
        }
        override suspend fun stage(file: File, name: String): StagedFile {
            staged += name
            return StagedFile("/home/demo/files/.dispatch-attachments/ABC/$name", "/home/demo/files/.dispatch-attachments/ABC")
        }
        override suspend fun release(folder: String) { released += folder }
    }

    private fun obj(e: JsonElement?): JsonObject = e!!.jsonObject

    @Test fun listParsesRowsAndUnfinishedDeletes() = runBlocking {
        val t = Fake()
        t.answer(200, """{"profiles":[{"name":"coder","path":"/h/.hermes/profiles/coder","is_default":false,"model":"m","provider":"p",
            "has_env":true,"skill_count":3,"description":"d","description_auto":true,"display_name":"","distribution_name":"kit",
            "distribution_version":"1.0","has_alias":true},{"name":"default","is_default":true,"skill_count":"7"}],
            "unfinished_deletes":[{"name":"old","path":"/h/x","message":"Deletion of profile 'old' did not finish"}]}""")
        val list = ProfilesApi(t).list()
        assertEquals(listOf("default", "coder"), list.profiles.map { it.name })
        assertEquals(7, list.profiles[0].skillCount)
        val coder = list.profiles[1]
        assertTrue(coder.isDistribution && coder.hasEnv && coder.descriptionAuto && coder.hasAlias)
        assertEquals("old", list.unfinished.single().name)
        assertEquals(setOf("default", "coder", "old"), list.takenNames)
        assertEquals(Triple("GET", "/api/profiles", null), t.calls.single())
    }

    @Test fun createBodiesPerMode() {
        assertEquals(HermesJson.parseToJsonElement("""{"name":"a","clone_from":null}"""), CreateRequest("a", CreateMode.BLANK).body())
        assertEquals(HermesJson.parseToJsonElement("""{"name":"a","clone_from":null,"no_skills":true}"""), CreateRequest("a", CreateMode.BLANK, noSkills = true).body())
        assertEquals(HermesJson.parseToJsonElement("""{"name":"a","clone_from":"coder"}"""), CreateRequest(" a ", CreateMode.CLONE_CONFIG, "coder").body())
        assertEquals(HermesJson.parseToJsonElement("""{"name":"a","clone_from":"coder","clone_all":true,"soul":"# A","description":"Helps"}"""),
            CreateRequest("a", CreateMode.CLONE_ALL, "coder", soul = "# A", description = " Helps ").body())
    }

    @Test fun createWritesTheSoulWhenAnOlderGatewayDidNot() = runBlocking {
        val t = Fake()
        t.answer(200, """{"ok":true,"name":"a","path":"/p"}""") // no soul_set: older backend
        t.answer(200, """{"ok":true}""")
        assertEquals("a", ProfilesApi(t).create(CreateRequest("A", CreateMode.BLANK, soul = "# A")))
        assertEquals(Triple("PUT", "/api/profiles/a/soul", JsonObject(mapOf("content" to JsonPrimitive("# A")))), t.calls[1])

        val t2 = Fake()
        t2.answer(200, """{"ok":true,"name":"a","path":"/p","soul_set":true}""")
        ProfilesApi(t2).create(CreateRequest("a", CreateMode.BLANK, soul = "# A"))
        assertEquals(1, t2.calls.size)
    }

    @Test fun createSettlesALostAnswerByReading() = runBlocking {
        val t = Fake()
        t.timeoutNext = true
        t.answer(200, """{"profiles":[{"name":"default","is_default":true},{"name":"slow"}]}""")
        assertEquals("slow", ProfilesApi(t).create(CreateRequest("slow", CreateMode.CLONE_CONFIG, "default")))

        val t2 = Fake()
        t2.timeoutNext = true
        t2.answer(200, """{"profiles":[{"name":"default","is_default":true}]}""")
        try { ProfilesApi(t2).create(CreateRequest("slow", CreateMode.BLANK)); fail() } catch (e: GatewayError) { assertEquals("timeout", e.code) }
    }

    @Test fun createRefusalCarriesTheGatewaysDetail() = runBlocking {
        val t = Fake()
        t.answer(400, """{"detail":"A profile named 'a' already exists."}""")
        try { ProfilesApi(t).create(CreateRequest("a", CreateMode.BLANK)); fail() } catch (e: ProfileApiError) {
            assertEquals(400, e.status); assertEquals("A profile named 'a' already exists.", e.reason)
        }
    }

    @Test fun createRefusesAnInvalidNameBeforeSending() = runBlocking {
        val t = Fake()
        try { ProfilesApi(t).create(CreateRequest("root", CreateMode.BLANK)); fail() } catch (_: IllegalArgumentException) {}
        assertTrue(t.calls.isEmpty())
    }

    @Test fun renameAndDefaultDisplayName() = runBlocking {
        val t = Fake()
        t.answer(200, """{"ok":true,"name":"writer","path":"/p"}""")
        assertEquals("writer", ProfilesApi(t).rename("coder", " writer "))
        assertEquals(Triple("PATCH", "/api/profiles/coder", JsonObject(mapOf("new_name" to JsonPrimitive("writer")))), t.calls.single())
        t.answer(200, """{"ok":true,"name":"default","display_name":"Ivy","path":"/p"}""")
        assertEquals("default", ProfilesApi(t).rename("default", "Ivy"))
    }

    @Test fun deleteNeverSendsDefault() = runBlocking {
        val t = Fake()
        try { ProfilesApi(t).delete("Default"); fail() } catch (e: ProfileApiError) { assertEquals("The default profile cannot be deleted.", e.reason) }
        assertTrue(t.calls.isEmpty())
        t.answer(200, """{"ok":true,"path":"/p","identity_settled":false,"settlement_pending":true,"retry_command":"hermes profile delete x"}""")
        val r = ProfilesApi(t).delete("x")
        assertTrue(r.settlementPending); assertEquals("hermes profile delete x", r.retryCommand)
        assertEquals("DELETE" to "/api/profiles/x", t.calls.single().first to t.calls.single().second)
    }

    @Test fun activeSetupSoulDescriptionModelDescribe() = runBlocking {
        val t = Fake()
        val api = ProfilesApi(t)
        t.answer(200, """{"active":"coder","current":"default"}""")
        assertEquals(ActiveProfiles("coder", "default"), api.active())
        t.answer(200, """{"ok":true,"active":"coder"}""")
        assertEquals("coder", api.setActive("Coder"))
        assertEquals(JsonObject(mapOf("name" to JsonPrimitive("Coder"))), t.calls.last().third)
        t.answer(200, """{"command":"coder setup"}""")
        assertEquals("coder setup", api.setupCommand("coder"))
        t.answer(200, """{"content":"","exists":false}""")
        assertEquals("" to false, api.soul("coder"))
        t.answer(200, """{"ok":true,"description":"Writes","description_auto":false}""")
        assertEquals("Writes", api.setDescription("coder", " Writes "))
        t.answer(200, """{"ok":true,"provider":"p","model":"m"}""")
        api.setModel("coder", "p", "m")
        assertEquals(Triple("PUT", "/api/profiles/coder/model", HermesJson.parseToJsonElement("""{"provider":"p","model":"m"}""")), t.calls.last())
        t.answer(200, """{"ok":false,"reason":"has a user-authored description","description":"Writes","description_auto":false}""")
        val d = api.describeAuto("coder", overwrite = false)
        assertFalse(d.ok); assertEquals("has a user-authored description", d.reason)
        assertEquals(JsonObject(mapOf("overwrite" to JsonPrimitive(false))), t.calls.last().third)
    }

    @Test fun namesArePercentEncodedAsOneSegment() {
        assertEquals("a%2Fb", ProfilesApi.segment("a/b"))
        assertEquals("a%20b", ProfilesApi.segment("a b"))
    }

    @Test fun exportStreamsToTheFileAndNamesAnOldGateway() = runBlocking {
        val t = Fake()
        val f = File.createTempFile("export", ".tar.gz").apply { delete() }
        t.answer(200, "")
        ProfilesApi(t).export("coder", f)
        assertTrue(f.exists())
        assertEquals(Triple("POST", "/api/profiles/coder/export/download", HermesJson.parseToJsonElement("""{"extra_files":{}}""")), t.calls.single())
        f.delete()
        t.answer(405, """{"detail":"Method Not Allowed"}""")
        try { ProfilesApi(t).export("coder", f); fail() } catch (e: ProfileApiError) { assertTrue(e.unsupported) }
        t.answer(404, """{"detail":"Profile 'coder' does not exist."}""")
        try { ProfilesApi(t).export("coder", f); fail() } catch (e: ProfileApiError) { assertFalse(e.unsupported) }
    }

    @Test fun importStagesPostsAndAlwaysReleases() = runBlocking {
        val t = Fake()
        val f = File.createTempFile("import", ".tar.gz")
        t.answer(200, """{"ok":true,"name":"coder-2","path":"/p","desktop":null}""")
        assertEquals("coder-2", ProfilesApi(t).importArchive(f, "coder.tar.gz", "coder-2"))
        assertEquals(listOf("coder.tar.gz"), t.staged)
        assertEquals(Triple("POST", "/api/profiles/import", HermesJson.parseToJsonElement(
            """{"archive":"/home/demo/files/.dispatch-attachments/ABC/coder.tar.gz","name":"coder-2"}""")), t.calls.single())
        assertEquals(listOf("/home/demo/files/.dispatch-attachments/ABC"), t.released)

        t.answer(400, """{"detail":"A profile named 'coder' already exists."}""")
        try { ProfilesApi(t).importArchive(f, "coder.tar.gz", null); fail() } catch (e: ProfileApiError) { assertEquals(400, e.status) }
        assertEquals(JsonNull, obj(t.calls.last().third)["name"])
        assertEquals(2, t.released.size)
        assertTrue(f.delete())
    }

    @Test fun reasonsForPeople() {
        assertEquals("Hermes hit an error. Try again.", ProfileApiError(500, null).reason)
        assertEquals("x", ProfileApiError(500, " x ").reason)
        assertNull(ProfileApiError(404, null).detail)
        assertTrue(ProfileApiError(404, "Not Found").unsupported)
    }
}
