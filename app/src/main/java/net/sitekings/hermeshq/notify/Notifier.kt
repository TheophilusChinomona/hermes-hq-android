package net.sitekings.hermeshq.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import net.sitekings.hermeshq.MainActivity
import net.sitekings.hermeshq.R

/**
 * Where a tapped alert leads: a chat by its stored id, on the gateway [accountKey] names ([all-gateways]: a tap on another
 * gateway's alert switches to that gateway first; null: the gateway in use, as older alerts and links say).
 */
data class ChatTarget(val storedId: String, val profile: String, val title: String, val accountKey: String? = null) {
    /** The chat within its gateway (what the open chat is compared with). */
    val key get() = "$profile/$storedId"

    /** One alert per chat per gateway: the same chat id on two gateways is two alerts. */
    val notificationId: Int get() = "${accountKey.orEmpty()}\u0000$key".hashCode()

    fun toIntent(context: Context) = Intent(context, MainActivity::class.java)
        .setAction(ACTION_OPEN)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        .putExtra(EXTRA_STORED, storedId).putExtra(EXTRA_PROFILE, profile).putExtra(EXTRA_TITLE, title)
        .apply { accountKey?.let { putExtra(EXTRA_ACCOUNT, it) } }

    companion object {
        const val ACTION_OPEN = "net.sitekings.hermeshq.OPEN_CHAT"
        private const val EXTRA_STORED = "stored"
        private const val EXTRA_PROFILE = "profile"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_ACCOUNT = "account"

        /** An account key as alerts carry it (bounded; anything else is dropped, and the alert then opens nothing foreign). */
        fun account(raw: String?): String? = raw?.takeIf { it.isNotBlank() && it.length <= 2048 }

        fun from(intent: Intent?): ChatTarget? {
            if (intent?.action != ACTION_OPEN) return null
            val stored = intent.getStringExtra(EXTRA_STORED)?.takeIf { it.isNotBlank() && it.length <= 256 } ?: return null
            val profile = intent.getStringExtra(EXTRA_PROFILE)?.takeIf { it.isNotBlank() && it.length <= 128 } ?: return null
            val rawAccount = intent.getStringExtra(EXTRA_ACCOUNT)
            val account = account(rawAccount)
            if (rawAccount != null && account == null) return null
            return ChatTarget(stored, profile, intent.getStringExtra(EXTRA_TITLE)?.take(120) ?: "", account)
        }
    }
}

/** Posts HQ's alerts: replies, approvals and questions, and the quiet "connected" notice for the background service. */
class Notifier(internal val context: Context) {
    private val nm = context.getSystemService(NotificationManager::class.java)

    init {
        nm.createNotificationChannels(listOf(
            NotificationChannel(CH_REPLIES, "Replies", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "Replies from your bots" },
            NotificationChannel(CH_NEEDS_YOU, "Needs you", NotificationManager.IMPORTANCE_HIGH).apply { description = "Approvals and questions waiting for you" },
            NotificationChannel(CH_CONNECTION, "Connection", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Shown while HQ stays connected in the background"; setShowBadge(false)
            },
        ))
    }

    val allowed: Boolean get() =
        (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            nm.areNotificationsEnabled()

    fun post(copy: NotificationCopy, target: ChatTarget?, needsYou: Boolean, approve: ApprovalAction? = null, reply: Boolean = false) {
        if (!allowed) return
        val id = target?.notificationId ?: copy.title.hashCode()
        val b = android.app.Notification.Builder(context, if (needsYou) CH_NEEDS_YOU else CH_REPLIES)
            .setSmallIcon(R.drawable.ic_stat_hq)
            .setContentTitle(copy.title.ifEmpty { "HQ" })
            .setContentText(copy.body)
            .setStyle(android.app.Notification.BigTextStyle().bigText(copy.body))
            .setAutoCancel(true)
            .setCategory(if (needsYou) android.app.Notification.CATEGORY_MESSAGE else android.app.Notification.CATEGORY_MESSAGE)
        if (copy.subtitle.isNotEmpty()) b.setSubText(copy.subtitle)
        target?.let {
            b.setContentIntent(PendingIntent.getActivity(context, id, it.toIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        if (approve != null) {
            for ((choice, label) in listOf("once" to "Approve", "deny" to "Deny")) {
                val i = Intent(context, ApprovalReceiver::class.java)
                    .putExtra(ApprovalReceiver.EXTRA_REQUEST, approve.requestId)
                    .putExtra(ApprovalReceiver.EXTRA_CHOICE, choice)
                    .putExtra(ApprovalReceiver.EXTRA_NOTIFICATION, id)
                val pi = PendingIntent.getBroadcast(context, (approve.requestId + choice).hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                b.addAction(android.app.Notification.Action.Builder(null, label, pi).build())
            }
        }
        if (reply && target != null) b.addAction(replyAction(target))
        nm.notify(id, b.build())
    }

    /**
     * Reply, typed in the alert itself: the words go to [ReplyReceiver], which sends them through the chat's own send.
     * The chat rides in the intent's data (a mutable intent's fill-in can't replace data that is set), and the phone
     * must be unlocked to send.
     */
    private fun replyAction(target: ChatTarget): android.app.Notification.Action {
        val pi = PendingIntent.getBroadcast(
            context, target.notificationId, ReplyReceiver.intent(context, target),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
        )
        val input = android.app.RemoteInput.Builder(ReplyReceiver.KEY_TEXT).setLabel(REPLY).build()
        return android.app.Notification.Action.Builder(null, REPLY, pi)
            .addRemoteInput(input)
            .setAllowGeneratedReplies(false)
            .setSemanticAction(android.app.Notification.Action.SEMANTIC_ACTION_REPLY)
            .apply { if (Build.VERSION.SDK_INT >= 31) setAuthenticationRequired(true) }
            .build()
    }

    /** A reply from an alert that couldn't go: the words wait in the chat's draft, and this says so. */
    fun replyFailed(target: ChatTarget) {
        if (!allowed) return
        val id = target.notificationId
        val b = android.app.Notification.Builder(context, CH_REPLIES)
            .setSmallIcon(R.drawable.ic_stat_hq)
            .setContentTitle(target.title.ifEmpty { "HQ" })
            .setContentText(REPLY_FAILED)
            .setAutoCancel(true)
            .setCategory(android.app.Notification.CATEGORY_MESSAGE)
            .setContentIntent(PendingIntent.getActivity(context, id, target.toIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        nm.notify(id, b.build())
    }

    fun cancel(target: ChatTarget) = nm.cancel(target.notificationId)
    fun cancel(id: Int) = nm.cancel(id)

    fun connectionNotice(host: String): android.app.Notification =
        android.app.Notification.Builder(context, CH_CONNECTION)
            .setSmallIcon(R.drawable.ic_stat_hq)
            .setContentTitle("HQ is connected")
            .setContentText("Listening for replies from $host")
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()

    data class ApprovalAction(val requestId: String)

    companion object {
        const val CH_REPLIES = "replies"
        const val CH_NEEDS_YOU = "needs_you"
        const val CH_CONNECTION = "connection"
        const val CONNECTION_ID = 1
        const val REPLY = "Reply"
        const val REPLY_FAILED = "Couldn’t send your reply. It’s saved in the chat."
    }
}
