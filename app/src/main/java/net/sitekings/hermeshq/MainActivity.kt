package net.sitekings.hermeshq

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.notify.ChatTarget
import net.sitekings.hermeshq.ui.AppHost
import net.sitekings.hermeshq.ui.HermesTheme

class MainActivity : ComponentActivity() {
    private val model get() = (application as HermesApp).model
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handle(intent, fresh = savedInstanceState == null)
        setContent { HermesTheme { AppHost(model) } }
        // [tile-widgets] The Home Screen's Tile widgets follow sign-in and sign-out while HQ is on screen.
        lifecycleScope.launch {
            model.phase.collect { if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) net.sitekings.hermeshq.widgets.TileWidgetWriter.refresh(this@MainActivity, model) }
        }
        // Ask for alerts once there is something to alert about: after the first sign-in.
        lifecycleScope.launch {
            model.phase.first { it is AppModel.Phase.SignedIn }
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /**
     * A tapped alert, a hermes:// link, or a share from another app. Link and share data are untrusted: they are parsed
     * and bounded (links/), never forwarded as an intent, and a share is only offered to pick a chat. [fresh]: not a
     * re-creation, and not a relaunch from Recents, which would hand the same link or share over again.
     */
    private fun handle(intent: Intent?, fresh: Boolean = true) {
        ChatTarget.from(intent)?.let { model.pendingOpen.value = it; return }
        if (intent == null || !fresh || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (intent.action) {
            Intent.ACTION_VIEW -> model.openLink(intent.dataString)
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE ->
                net.sitekings.hermeshq.links.SharedItems.from(intent, ownAuthorities())?.let { model.pendingShare.value = it }
        }
    }

    /** HQ's own content providers: a share naming one of them is refused. */
    private fun ownAuthorities(): Set<String> = runCatching {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, PackageManager.GET_PROVIDERS).providers
            ?.flatMap { (it.authority ?: "").split(';') }?.filter { it.isNotBlank() }?.toSet()
    }.getOrNull().orEmpty() + "$packageName.files"

    override fun onStart() {
        super.onStart(); model.onForeground(); net.sitekings.hermeshq.update.AppUpdates.checkIfDue(this)
        net.sitekings.hermeshq.widgets.TileWidgetWriter.refresh(this, model) // [tile-widgets]
    }
    override fun onStop() { super.onStop(); model.onBackground() }
}
