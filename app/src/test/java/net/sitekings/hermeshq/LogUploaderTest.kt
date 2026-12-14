package net.sitekings.hermeshq

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.sitekings.hermeshq.diagnostics.CrashRecords
import net.sitekings.hermeshq.diagnostics.LogUploader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The performance log's outbox and sends (upstream LogUploader.swift). Invented values only. */
class LogUploaderTest {
    @get:Rule val tmp = TemporaryFolder()
    private var clock = 1_000_000L
    private val sent = ArrayList<JsonObject>()
    private var answer = 200

    private fun uploader() = LogUploader({ tmp.root }, now = { clock })
    private val sender = LogUploader.Sender { body -> sent += body; answer }
    private fun JsonObject.lines() = this["lines"]!!.jsonArray.map { Json.parseToJsonElement(it.jsonPrimitive.content).jsonObject }

    @Test fun sendsWaitingLinesToTheSignedInGatewayOnly() = runBlocking {
        val u = uploader()
        u.noteLine("net", "socket ready in 120 ms", clock)
        u.noteLine("net", "roster read", clock)
        u.setSender(sender, "account-a").join()
        assertEquals(1, sent.size)
        val body = sent[0]
        assertEquals(listOf("note.net", "note.net"), body.lines().map { it["k"]!!.jsonPrimitive.content })
        assertEquals("socket ready in 120 ms", body.lines()[0]["m"]!!.jsonPrimitive.content)
        assertFalse(body["lost"]!!.jsonPrimitive.boolean)
        assertTrue(body["device"]!!.jsonPrimitive.content.startsWith("HQN_Android"))
        assertEquals(0L, u.pendingBytes())
        // Lines logged after leaving a gateway wait for it: never sent to the next one signed in to.
        u.setSender(null).join()
        u.noteLine("net", "left a", clock)
        u.setSender(sender, "account-b").join()
        assertEquals(1, sent.size)
        u.noteLine("net", "on b", clock)
        u.kick("b", force = true).join()
        assertEquals(listOf("on b"), sent[1].lines().map { it["m"]!!.jsonPrimitive.content })
        u.setSender(sender, "account-a").join()
        assertEquals(listOf("left a"), sent[2].lines().map { it["m"]!!.jsonPrimitive.content })
        assertNotEquals(LogUploader.ownerKey("account-a"), LogUploader.ownerKey("account-b"))
    }

    @Test fun aFailedSendWaitsAndTriesTheSameLinesAgain() = runBlocking {
        val u = uploader()
        u.noteLine("net", "one", clock)
        answer = 500
        u.setSender(sender, "account-a").join()
        assertEquals(1, sent.size)
        assertTrue(u.pendingBytes() > 0)
        answer = 200
        u.kick("again").join()
        assertEquals("held for 30 s", 1, sent.size)
        clock += 31_000
        u.kick("again").join()
        assertEquals(2, sent.size)
        assertEquals(listOf("one"), sent[1].lines().map { it["m"]!!.jsonPrimitive.content })
        assertEquals(0L, u.pendingBytes())
    }

    @Test fun aRefusedBatchIsLetGoAndTheNextOneSaysLost() = runBlocking {
        val u = uploader()
        u.noteLine("net", "too big", clock)
        answer = 413
        u.setSender(sender, "account-a").join()
        assertEquals(0L, u.pendingBytes())
        answer = 200
        u.noteLine("net", "next", clock)
        u.kick("again").join()
        assertTrue(sent.last()["lost"]!!.jsonPrimitive.boolean)
    }

    @Test fun aGatewayWithoutTheRouteIsAskedAgainHoursLater() = runBlocking {
        val u = uploader()
        u.noteLine("net", "x", clock)
        answer = 404
        u.setSender(sender, "account-a").join()
        answer = 200
        clock += 3_600_000
        u.kick("again").join()
        assertEquals(1, sent.size)
        clock += 5 * 3_600_000L
        u.kick("again").join()
        assertEquals(2, sent.size)
    }

    @Test fun switchingOffDeletesWhatWaitedAndQueuesNothing() = runBlocking {
        val u = uploader()
        u.noteLine("net", "x", clock)
        u.idle()
        assertTrue(u.pendingBytes() > 0)
        u.setEnabled(false).join()
        assertEquals(0L, u.pendingBytes())
        u.noteLine("net", "y", clock)
        u.markMoment()
        u.idle()
        assertEquals(0L, u.pendingBytes())
    }

    @Test fun forgetDropsOnlyThatAccountsLines() = runBlocking {
        val u = uploader()
        u.setSender(null, "account-a").join()
        u.noteLine("net", "a", clock)
        u.idle()
        u.forget("account-a").join()
        assertEquals(0L, u.pendingBytes())
    }

    @Test fun aMarkIsSentAtOnce() = runBlocking {
        val u = uploader()
        u.setSender(sender, "account-a").join()
        u.hold(clock + 60_000)
        u.markMoment()
        u.idle(); u.idle()
        val line = sent.last().lines().single()
        assertEquals("mark", line["k"]!!.jsonPrimitive.content)
        assertEquals("user", line["by"]!!.jsonPrimitive.content)
    }

    @Test fun eventsSplitLongStringsAndKeepSixteenFields() {
        val e = Json.parseToJsonElement(LogUploader.event("note.net", 5, listOf("m" to "x".repeat(250)))!!).jsonObject
        assertEquals(120, e["m"]!!.jsonPrimitive.content.length)
        assertEquals(120, e["m2"]!!.jsonPrimitive.content.length)
        assertEquals(10, e["m3"]!!.jsonPrimitive.content.length)
        assertEquals("n", e["s"]!!.jsonPrimitive.content)
        val many = Json.parseToJsonElement(LogUploader.event("x", 5, (1..30).map { "f$it" to it })!!).jsonObject
        assertEquals(16 + 3, many.size)
    }

    @Test fun deviceLabelAndOwnerKey() {
        assertEquals("HQN_Android_Pixel_9_Pro-0a1b2c3d", LogUploader.deviceLabel("Pixel 9 Pro", "0a1b2c3d"))
        assertTrue(LogUploader.deviceLabel("A very long phone model name here", "0a1b2c3d").substringBefore("-0a1b").length <= 24)
        assertEquals(LogUploader.ownerKey("account-a"), LogUploader.ownerKey("account-a"))
        assertTrue(Regex("^[0-9a-f]{16}$").matches(LogUploader.ownerKey("account-a")))
    }

    @Test fun crashRecordBecomesEvents() {
        val text = "build 1.0 (1)\nname java.lang.IllegalStateException\nthread main\nwhy [redacted]\nframe a.B.c(B.kt:1)\nframe a.B.d(B.kt:2)\n"
        val events = CrashRecords.events(text, "000000000000001", 5).map { Json.parseToJsonElement(it).jsonObject }
        assertEquals(listOf("crash.exc", "crash.frame", "crash.frame"), events.map { it["k"]!!.jsonPrimitive.content })
        assertEquals("java.lang.IllegalStateException", events[0]["nm"]!!.jsonPrimitive.content)
        assertEquals("a.B.d(B.kt:2)", events[2]["f"]!!.jsonPrimitive.content)
    }
}
