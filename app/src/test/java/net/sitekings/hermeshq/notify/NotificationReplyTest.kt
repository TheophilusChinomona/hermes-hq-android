package net.sitekings.hermeshq.notify

import android.app.NotificationManager
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A reply alert carries Reply with a text field; approvals and questions don't. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NotificationReplyTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val target = ChatTarget("chat-nova", "nova", "Nova")

    @Test fun aReplyAlertHasAReplyField() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val notifier = Notifier(app)
        notifier.post(NotificationCopy("Nova", body = "Draft ready."), target, needsYou = false, reply = true)
        val nm = app.getSystemService(NotificationManager::class.java)
        val n = shadowOf(nm).allNotifications.single()
        val action = n.actions.single()
        assertEquals("Reply", action.title)
        assertEquals(ReplyReceiver.KEY_TEXT, action.remoteInputs.single().resultKey)
        assertEquals(android.app.Notification.Action.SEMANTIC_ACTION_REPLY, action.semanticAction)
        assertTrue(action.isAuthenticationRequired)
        // The chat rides in the data, so a fill-in can't point the words at another chat.
        val sent = shadowOf(action.actionIntent).savedIntent
        assertEquals(target, ReplyReceiver.target(sent))
        val filled = Intent(sent).putExtra("stored", "other")
        assertEquals(target, ReplyReceiver.target(filled))

        notifier.post(NotificationCopy("Nova", body = "Needs you"), target, needsYou = true)
        assertNull(shadowOf(nm).allNotifications.last().actions)
    }

    @Test fun onlyItsOwnDataIsTaken() {
        assertNull(ReplyReceiver.target(Intent()))
        assertNull(ReplyReceiver.target(Intent().setData(android.net.Uri.parse("hermes://session/abc"))))
        assertNull(ReplyReceiver.target(Intent().setData(android.net.Uri.parse("hq-reply://chat?profile=nova"))))
        val words = Intent(ReplyReceiver.intent(app, target))
        RemoteInput.addResultsToIntent(arrayOf(RemoteInput.Builder(ReplyReceiver.KEY_TEXT).build()), words, Bundle().apply { putCharSequence(ReplyReceiver.KEY_TEXT, "On it") })
        assertNotNull(RemoteInput.getResultsFromIntent(words))
        assertEquals(target, ReplyReceiver.target(words))
    }
}
