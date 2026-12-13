package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The project page's choices as the synced sessions document carries them (upstream `ProjectSettings` parts). */
class ProjectSettingsTest {
    private val doc = HermesJson.parseToJsonElement(
        """{"codingProjects":{"/w":true,"/x":false},"projectSorts":{"/w":"newest","/x":"bogus"},
           "projectAutoDone":{"/w":"7+merged","/x":"never"},"projectNotify":{"/w":"mute"},
           "projectNewChat":{"/w":{"model":"example-model","provider":"example","reasoning":"high"}},
           "projectLooks":{"/w":{"emoji":"🚀","symbol":"star","color":3}},"projectOrder":["/w"]}""",
    ).jsonObject

    @Test fun decodesEachPart() {
        val s = ProjectSettings.decode(doc)
        assertTrue(s.coding("/w")); assertFalse(s.coding("/x"))
        assertEquals(ProjectSort.NEWEST, s.sort("/w")); assertEquals(ProjectSort.NEEDS_ME_FIRST, s.sort("/x"))
        assertEquals(ProjectAutoDone(7, onMerge = true), s.autoDone("/w")); assertEquals(ProjectAutoDone(), s.autoDone("/x"))
        assertEquals(ProjectNotify.MUTE, s.notify("/w")); assertEquals(ProjectNotify.ALL, s.notify("/y"))
        assertEquals(mapOf("model" to "example-model", "provider" to "example", "reasoning_effort" to "high"), s.newChat("/w").createParams)
        assertEquals(ProjectLook("🚀", null, 3), s.look("/w")); assertEquals(mapOf("/w" to 3), s.colors)
    }

    @Test fun roundTripsAndKeepsOtherDevicesProjects() {
        val s = ProjectSettings.decode(doc)
        assertEquals(s, ProjectSettings.decode(s.toJson()))
        val mine = ProjectSettings(projectSorts = mapOf("/z" to "by-status"))
        val parts = mine.mergedParts(doc)
        assertEquals(JsonPrimitive("newest"), (parts["projectSorts"] as JsonObject)["/w"])
        assertEquals(JsonPrimitive("by-status"), (parts["projectSorts"] as JsonObject)["/z"])
        val env = buildJsonObject { put("v", 1); put("at", 1.0); put("by", "iPhone"); put("data", doc) }
        val next = SessionSyncedProjects.amended(env, listOf("/w"), emptyList(), 2.0, "Android", parts)!!
        val data = next["data"]!!.jsonObject
        assertEquals(JsonPrimitive("by-status"), data["projectSorts"]!!.jsonObject["/z"])
        assertTrue("projectOrder" in data)
    }

    @Test fun linkedRepositories() {
        val list = PrRepo.list(HermesJson.parseToJsonElement(
            """{"repos":[{"project":"/w","path":"/home/demo/w","main":"trunk","public_repo":"example/w","mirror":true},{"path":""}]}""",
        ))!!
        assertEquals(listOf(PrRepo("/w", "/home/demo/w", "trunk", "example/w", true)), list)
        assertNull(PrRepo.list(buildJsonObject { put("ok", true) }))
        assertEquals("example/app", PrRepo.ownerRepo("https://github.com/example/app.git"))
        assertEquals("example/app", PrRepo.ownerRepo("git@github.com:example/app"))
        assertEquals("example/app", PrRepo.ownerRepo(" example/app/ "))
        assertNull(PrRepo.ownerRepo("just-a-name")); assertNull(PrRepo.ownerRepo("bad name/x"))
        assertEquals("app", PrRepo.folderName("/home/demo/app/"))
    }
}
