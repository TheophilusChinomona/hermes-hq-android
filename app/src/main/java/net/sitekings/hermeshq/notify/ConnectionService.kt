package net.sitekings.hermeshq.notify

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import net.sitekings.hermeshq.HermesApp

/**
 * Keeps the process, and so the gateway socket, alive while HQ is in the background, so replies and approvals
 * can alert. Android's stand-in for the iOS push relay. Started while the app is on screen; stopped on sign-out
 * or when the person turns "Stay connected" off.
 */
class ConnectionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val model = (application as HermesApp).model
        val host = model.connection?.http?.account?.displayHost ?: "your gateway"
        val notice = model.notifier.connectionNotice(host)
        if (Build.VERSION.SDK_INT >= 34) startForeground(Notifier.CONNECTION_ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
        else startForeground(Notifier.CONNECTION_ID, notice)
        return START_STICKY
    }

    companion object {
        fun start(context: Context) {
            if (!net.sitekings.hermeshq.BuildConfig.FOREGROUND_SERVICES) return
            runCatching { context.startForegroundService(Intent(context, ConnectionService::class.java)) }
        }
        fun stop(context: Context) {
            if (net.sitekings.hermeshq.BuildConfig.FOREGROUND_SERVICES) context.stopService(Intent(context, ConnectionService::class.java))
        }
    }
}
