package net.sitekings.hermeshq.sessions

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.net.str
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator

/**
 * The Chats list's unread, working and newest-message rules against upstream's fixture (`--seed default`,
 * windows/ci/fixtures/sessions-gateway.py): the add-on's working ledger holds a chat's dot until its turn ends, the
 * row's second line is the chat's newest message (`order=latest`), and reading a chat writes the gateway's watermark
 * only while it doesn't already cover the chat. Skipped unless HERMES_SESSIONS_UNREAD_FIXTURE names the credentials file.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionsUnreadWorkingFixtureTest {
    private val creds = System.getenv("HERMES_SESSIONS_UNREAD_FIXTURE")
    private val client = OkHttpClient()

    private fun hook(url: String, path: String, body: String? = null): JsonObject {
        val req = Request.Builder().url(url + path)
        if (body != null) req.post(body.toRequestBody("application/json".toMediaType()))
        return client.newCall(req.build()).execute().use { HermesJson.parseToJsonElement(it.body!!.string()).jsonObject }
    }

    private fun pump(seconds: Int, until: () -> Boolean): Boolean {
        repeat(seconds * 4) {
            if (until()) return true
            Thread.sleep(250)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(250, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        return until()
    }

    private fun patches(url: String, id: String) = hook(url, "/__fixture/state")["rest"]!!.jsonArray.map { it.jsonObject }
        .count { it.str("method") == "PATCH" && it.str("path") == "/api/sessions/$id" }

    @Test fun unreadWorkingAndNewest() {
        assumeTrue("fixture not running", creds != null && File(creds).exists())
        val c = HermesJson.parseToJsonElement(File(creds!!).readText()).jsonObject
        val url = c.str("url")!!
        hook(url, "/__fixture/reset", "{}")
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val model = AppModel(app)
        model.launch()
        pump(10) { model.phase.value is AppModel.Phase.SignedOut }
        runBlocking { model.signInPassword(url, c.str("username")!!, c.str("password")!!) }
        model.onForeground()
        assertTrue("loaded", pump(30) { model.sessions.value.rows.isNotEmpty() })
        val center = model.sessionsCenter(app)
        center.attach()
        center.setListVisible(true)
        fun row(id: String) = model.sessions.value.rows.first { it.id == id }

        // The newest message, not the first request.
        assertTrue("newest read", pump(20) { row("s-trip").latest?.startsWith("Three quiet picks") == true })

        // Another device marks Garden unread while the gateway runs a turn in it: no dot until the turn ends.
        hook(url, "/__fixture/mode", """{"working":["s-garden"]}""")
        hook(url, "/__fixture/read", """{"id":"s-garden","unread":true}""")
        model.refreshSessions()
        runBlocking { center.readLedger() }
        assertTrue("working", pump(15) { "s-garden" in center.running.value && row("s-garden").serverUnread })
        assertEquals(false, row("s-garden").unread)
        hook(url, "/__fixture/mode", """{"working":[]}""")
        runBlocking { center.readLedger() }
        assertTrue("its dot once the turn ended", pump(15) { "s-garden" !in center.running.value && row("s-garden").unread })

        // Reading it writes the watermark once; a chat the watermark already covers isn't written again.
        val before = patches(url, "s-garden")
        model.markChatRead("s-garden", "default")
        assertEquals(false, row("s-garden").unread)
        assertTrue("written", pump(10) { patches(url, "s-garden") == before + 1 })
        model.refreshSessions()
        assertTrue("read on the gateway", pump(15) { row("s-garden").readOnGateway })
        model.markChatRead("s-garden", "default", leaving = true)
        Thread.sleep(500)
        assertEquals(before + 1, patches(url, "s-garden"))
        center.setListVisible(false)
        center.detach()
    }
}
