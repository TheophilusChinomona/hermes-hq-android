package net.sitekings.hermeshq.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import net.sitekings.hermeshq.HermesApp
import net.sitekings.hermeshq.chat.Ask

/** Approve / Deny from an approval alert. Answers only a request this process still holds open; otherwise opens nothing. */
class ApprovalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_REQUEST) ?: return
        val choice = intent.getStringExtra(EXTRA_CHOICE)?.takeIf { it == "once" || it == "deny" } ?: return
        val model = (context.applicationContext as HermesApp).model
        val ask = model.requests?.open?.value?.firstOrNull { it.id == id } as? Ask.Approval
        if (ask != null) model.requests?.answerApproval(ask, choice)
        Notifier(context).cancel(intent.getIntExtra(EXTRA_NOTIFICATION, 0))
    }

    companion object {
        const val EXTRA_REQUEST = "request"
        const val EXTRA_CHOICE = "choice"
        const val EXTRA_NOTIFICATION = "notification"
    }
}
