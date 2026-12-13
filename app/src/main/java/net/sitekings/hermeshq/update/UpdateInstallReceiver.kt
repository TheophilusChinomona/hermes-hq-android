package net.sitekings.hermeshq.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/**
 * PackageInstaller's answer for an HQ self-update: open Android's confirm screen when it asks the owner, else report
 * success or failure to [AppUpdates]. Not exported: only the session's PendingIntent reaches it.
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirm == null) { AppUpdates.installResult(false, "Android didn’t open its installer."); return }
                try {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    AppUpdates.installResult(false, "Android didn’t open its installer. Open HQ and try again.")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> AppUpdates.installResult(true, null)
            else -> AppUpdates.installResult(false, failureText(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)))
        }
    }

    private fun failureText(status: Int, message: String?): String = when (status) {
        PackageInstaller.STATUS_FAILURE_ABORTED -> "The install was cancelled."
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android blocked the install."
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "It conflicts with the installed app (a different signing key?)."
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This phone can’t run that version."
        PackageInstaller.STATUS_FAILURE_INVALID -> "The update file isn’t valid."
        PackageInstaller.STATUS_FAILURE_STORAGE -> "There isn’t enough storage."
        else -> message?.take(200) ?: "Android didn’t install it."
    }
}
