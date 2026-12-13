package net.sitekings.hermeshq.demo

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.chat.ChatDrafts
import net.sitekings.hermeshq.links.SharedItems
import net.sitekings.hermeshq.model.BOT_CHAT_TITLE
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.net.AccountVault
import net.sitekings.hermeshq.notify.ChatTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator

/**
 * In the demo: a hermes://session link opens its chat, a connect link asks or says it is already connected, an
 * unknown link says it isn't on Android, a reply from an alert goes through the chat's own send, and a share lands
 * in the composer's draft. The app model runs on the main looper, its one thread, as in the app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DemoSystemLinksTest {
    private fun signedIn(): AppModel {
        AccountVault.keyForTests = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val model = AppModel(ApplicationProvider.getApplicationContext())
        runBlocking { model.signInDemo() }
        pumpUntil { model.roster.value.bots.size == 7 && !model.sessions.value.loading && model.roster.value.refreshedAt > 0 }
        return model
    }

    @Test fun linksOpenAskOrSay() {
        val model = signedIn()
        model.openLink("hermes://session/${DemoState.HERO_CHAT}")
        pumpUntil { model.pendingOpen.value != null }
        assertEquals(ChatTarget(DemoState.HERO_CHAT, "quill", "Homepage hero refresh"), model.pendingOpen.value)
        model.pendingOpen.value = null

        // A bot's own chat opens as its Bot Chat.
        model.openLink("hermes://session/chat-nova")
        pumpUntil { model.pendingOpen.value != null }
        assertEquals(ChatTarget("chat-nova", "nova", BOT_CHAT_TITLE), model.pendingOpen.value)
        model.pendingOpen.value = null

        // A chat no list knows opens nothing.
        model.openLink("hermes://session/no-such-chat")
        repeat(10) { ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS) }
        assertNull(model.pendingOpen.value)

        model.openLink("hermes://connect?url=https://demo.hq")
        assertEquals("Already connected to HQ Demo", model.linkNotice.value)
        model.openLink("hermes://connect?url=https://gw.example.com")
        assertEquals("https://gw.example.com", model.connectAsk.value)
        assertTrue("nothing switched", model.phase.value is AppModel.Phase.SignedIn)
        model.connectAsk.value = null

        model.openLink("hermes://blueprint/weekly?team=core")
        assertEquals("That isn’t available on Android yet.", model.linkNotice.value)
        model.linkNotice.value = null
        model.openLink("hermes://Bad_Kind/x")
        assertNull(model.linkNotice.value)
    }

    @Test fun aReplyFromAnAlertGoesThroughTheChat() {
        val model = signedIn()
        val target = ChatTarget("chat-nova", "nova", "Nova")
        val sent = runBlocking { model.replyFromNotification(target, "Hello from the alert") }
        assertTrue(sent)
        val chat = model.chat(target.storedId, target.profile, target.title)
        pumpUntil { chat.messages.any { it.role == Role.USER && it.text.trim() == "Hello from the alert" } }
        pumpUntil(30) { !chat.state.value.busy && chat.messages.last().role == Role.ASSISTANT }
        assertEquals(DemoGateway.REPLY, chat.messages.last { it.role == Role.ASSISTANT }.text.trim())
        // Its turn over and not on screen, the chat is let go.
        pumpUntil { model.openChats().none { it.storedId == target.storedId } }
    }

    @Test fun aShareWaitsInTheComposer() {
        val model = signedIn()
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val account = (model.phase.value as AppModel.Phase.SignedIn).account
        val key = ChatDrafts.key(account.key, "nova", "chat-nova")
        ChatDrafts.get(app).write(key, "Before")
        model.attachShare(SharedItems("https://example.com/notes", emptyList(), 0), "nova", "chat-nova")
        assertEquals("Before\n\nhttps://example.com/notes", ChatDrafts.get(app).read(key))
        // Nothing was sent.
        assertTrue(model.openChats().none { it.storedId == "chat-nova" && it.messages.any { m -> m.text.contains("example.com/notes") } })
    }

    private fun pumpUntil(seconds: Int = 20, done: () -> Boolean) {
        repeat(seconds * 20) {
            ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(50)
        }
        fail("never happened")
    }
}
