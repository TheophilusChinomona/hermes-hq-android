package net.sitekings.hermeshq.notify

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.HermesApp

/**
 * Reply from a reply alert: the typed words go through the chat's own send (the composer's path, with its
 * submission id), once this process is signed in. Words that can't go are kept as the chat's draft and the alert says so.
 */
class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val target = target(intent) ?: return
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString()?.trim()
            ?.take(net.sitekings.hermeshq.chat.ChatDrafts.MAX_CHARS)
        if (text.isNullOrEmpty()) return
        val model = (context.applicationContext as HermesApp).model
        val pending = goAsync()
        model.scope.launch {
            try {
                if (!model.replyFromNotification(target, text)) {
                    model.keepReplyAsDraft(target, text)
                    model.notifier.replyFailed(target)
                }
            } finally { pending.finish() }
        }
    }

    companion object {
        const val KEY_TEXT = "reply_text"
        private const val SCHEME = "hq-reply"

        /** The chat rides in the data (stored id, profile, title, gateway), so a fill-in can't point the words elsewhere. */
        fun intent(context: Context, target: ChatTarget): Intent = Intent(context, ReplyReceiver::class.java)
            .setData(Uri.Builder().scheme(SCHEME).authority("chat")
                .appendQueryParameter("stored", target.storedId)
                .appendQueryParameter("profile", target.profile)
                .appendQueryParameter("title", target.title)
                .apply { target.accountKey?.let { appendQueryParameter("account", it) } }.build())

        fun target(intent: Intent): ChatTarget? {
            val data = intent.data ?: return null
            if (data.scheme != SCHEME || data.authority != "chat") return null
            val stored = data.getQueryParameter("stored")?.takeIf { it.isNotBlank() && it.length <= 256 } ?: return null
            val profile = data.getQueryParameter("profile")?.takeIf { it.isNotBlank() && it.length <= 128 } ?: return null
            val rawAccount = data.getQueryParameter("account")
            val account = ChatTarget.account(rawAccount)
            if (rawAccount != null && account == null) return null
            return ChatTarget(stored, profile, data.getQueryParameter("title")?.take(120) ?: "", account)
        }
    }
}
