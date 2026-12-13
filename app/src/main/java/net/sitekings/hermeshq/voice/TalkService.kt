package net.sitekings.hermeshq.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import net.sitekings.hermeshq.MainActivity
import net.sitekings.hermeshq.R
import net.sitekings.hermeshq.notify.ChatTarget

/**
 * Keeps a spoken conversation going while HQ is off screen (3x-talk-background.md): a foreground service of types
 * microphone|mediaPlayback, started when Talk starts (HQ is on screen then, as Android requires for a microphone
 * service) and stopped when it ends. Its notification is the Android stand-in for the iOS Live Activity: the bot,
 * the status and the time, End, and a tap that opens the chat.
 */
class TalkService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) { Talk.end(); return START_NOT_STICKY }
        val notice = build(this, Talk.ui.value, intent?.getStringExtra(EXTRA_NAME))
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else startForeground(ID, notice)
        } catch (e: Exception) {
            // Android refused a microphone service (HQ was not on screen): the conversation still runs while it is.
            VoiceEvents.note("background service refused: ${e.javaClass.simpleName}")
            stopSelf()
            return START_NOT_STICKY
        }
        // A conversation that ended before the service came up.
        if (!Talk.isLive()) { stopSelf(); return START_NOT_STICKY }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // The person swiped HQ away: the conversation ends with it.
        Talk.end()
        stopSelf()
    }

    companion object {
        const val CHANNEL = "voice"
        const val ID = 7_301
        private const val EXTRA_NAME = "name"
        private const val ACTION_END = "net.sitekings.hermeshq.voice.END_TALK"
        @Volatile private var running = false
        private var lastText: String? = null

        private fun channel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Voice conversation", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while you talk with a bot"
                    setShowBadge(false)
                })
            }
        }

        fun build(context: Context, ui: Talk.Ui, name: String? = null): Notification {
            channel(context)
            val open = ui.storedId?.let { ChatTarget(it, ui.profile.orEmpty(), ui.title).toIntent(context) } ?: Intent(context, MainActivity::class.java)
            val end = Intent(context, TalkService::class.java).setAction(ACTION_END)
            val who = ui.name.ifEmpty { name ?: "Hermes" }
            val status = ui.view?.let { TalkDockState.pillStatus(ui.status, ui.muted) } ?: "Starting"
            return Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_hq)
                .setContentTitle("Talking with $who")
                .setContentText("$status · ${TalkDockState.formatElapsed(ui.elapsed)}")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_CALL)
                .setContentIntent(PendingIntent.getActivity(context, ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .addAction(Notification.Action.Builder(null, "End", PendingIntent.getService(context, ID, end, PendingIntent.FLAG_IMMUTABLE)).build())
                .build()
        }

        fun start(context: Context, name: String) {
            if (!net.sitekings.hermeshq.BuildConfig.FOREGROUND_SERVICES) {
                VoiceEvents.note("background service off in this build: Talk pauses when HQ leaves the screen")
                return
            }
            running = true
            lastText = null
            runCatching { context.startForegroundService(Intent(context, TalkService::class.java).putExtra(EXTRA_NAME, name)) }
                .onFailure { VoiceEvents.note("background service did not start: ${it.javaClass.simpleName}") }
        }

        /** Refreshes the notification when what it says changes (once a second at most: the time). */
        fun update(context: Context, ui: Talk.Ui) {
            if (!running) return
            val text = "${ui.status}|${ui.muted}|${ui.elapsed.toLong()}"
            if (text == lastText) return
            lastText = text
            context.getSystemService(NotificationManager::class.java)?.notify(ID, build(context, ui))
        }

        fun stop(context: Context) {
            running = false
            if (net.sitekings.hermeshq.BuildConfig.FOREGROUND_SERVICES) context.stopService(Intent(context, TalkService::class.java))
            context.getSystemService(NotificationManager::class.java)?.cancel(ID)
        }
    }
}
