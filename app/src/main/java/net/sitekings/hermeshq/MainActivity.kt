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
        handle(intent)
        setContent { HermesTheme { AppHost(model) } }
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

    private fun handle(intent: Intent?) {
        ChatTarget.from(intent)?.let { model.pendingOpen.value = it }
    }

    override fun onStart() { super.onStart(); model.onForeground(); net.sitekings.hermeshq.update.AppUpdates.checkIfDue(this) }
    override fun onStop() { super.onStop(); model.onBackground() }
}
