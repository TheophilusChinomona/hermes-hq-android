package net.sitekings.hermeshq.actions

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test

class BotMetaWriteTest {
    private val roster = HermesJson.parseToJsonElement("""{"profiles":[{"name":"ivy","ui_meta":{"hermes-bots":
        {"title":"Ivy","sectionId":"sec-work","sectionName":"Work","image":"data:x","chat":{"id":"c"}}}}]}""")
    private fun hide(meta: Map<String, JsonElement>) = if (PinnedSection.truthy(meta["hidden"])) null else mapOf("hidden" to JsonPrimitive(true))

    @Test fun sendsTheWholeMergedObjectWithoutPictureOrChat() = runTest {
        val t = FakeTransport()
        t.onCall("profiles.list", { roster })
        t.onCall("profiles.configure", { buildJsonObject { put("applied", buildJsonObject { put("ui_meta", true) }) } })
        val saved = BotMetaWrite.write(t, "ivy", this, ::hide)
        val sent = t.calls.last().params["ui_meta"]!!.jsonObject["hermes-bots"]!!.jsonObject
        assertEquals(setOf("title", "sectionId", "sectionName", "hidden"), sent.keys)
        assertEquals(JsonPrimitive(true), saved["hidden"])
        assertEquals(JsonPrimitive(false), t.calls[0].params["include_sessions"])
    }

    @Test fun nothingToChangeSendsNothing() = runTest {
        val t = FakeTransport()
        t.onCall("profiles.list", { roster })
        BotMetaWrite.write(t, "ivy", this) { null }
        assertEquals(listOf("profiles.list"), t.calls.map { it.method })
    }

    @Test fun aGatewayThatDidNotApplyItIsUndone() = runTest {
        for ((answer, reason) in listOf(
            buildJsonObject { put("ok", true) } to ActionText.UNSUPPORTED,
            buildJsonObject { put("applied", JsonObject(emptyMap())) } to ActionText.NOT_SAVED,
        )) {
            val t = FakeTransport()
            t.onCall("profiles.list", { roster })
            t.onCall("profiles.configure", { answer })
            try {
                BotMetaWrite.write(t, "ivy", this, ::hide)
                fail("expected a failure")
            } catch (e: ActionError) {
                assertEquals(reason, e.reason)
            }
            testScheduler.advanceUntilIdle()
            val undo = t.calls.last().params["ui_meta"]!!.jsonObject["hermes-bots"]!!.jsonObject
            assertEquals(2, t.calls.count { it.method == "profiles.configure" })
            assertFalse(PinnedSection.truthy(undo["hidden"]))
        }
    }
}
