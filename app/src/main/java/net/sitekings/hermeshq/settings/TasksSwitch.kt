package net.sitekings.hermeshq.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.diagnostics.AppLog
import net.sitekings.hermeshq.more.MoreState
import net.sitekings.hermeshq.more.TasksApi
import net.sitekings.hermeshq.more.TodoSettings

/**
 * Settings › Tools & Workspace › Workspace & Tasks › Tasks (upstream `TasksSwitchRow`): the add-on's Tasks on or off for
 * this gateway. Off hides Tasks in More; the list stays on the gateway. A failed save puts the switch back.
 */
object TasksSwitch {
    const val FOOTER = "Off hides Tasks, and your bots stop adding tasks or working on them. Your list is kept for when you turn it back on."

    @Composable
    fun Group(model: AppModel) {
        val http = model.connection?.http ?: return
        val api = remember(http) { TasksApi(http) }
        val more = MoreState.forModel(model)
        val scope = rememberCoroutineScope()
        var settings by remember { mutableStateOf<TodoSettings?>(null) }
        var saving by remember { mutableStateOf(false) }
        LaunchedEffect(api) {
            settings = try { api.settings() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            settings?.let { more?.markMissing("tasks", !it.enabled) }
        }
        val s = settings ?: return
        DividedGroup("Tasks", FOOTER) {
            SwitchRow("Tasks", s.enabled, enabled = !saving) { on ->
                saving = true
                scope.launch {
                    try {
                        val saved = api.saveSettings(s.with("enabled", JsonPrimitive(on)))
                        settings = saved
                        more?.markMissing("tasks", !saved.enabled)
                        AppLog.note("tasks", "tasks turned ${if (saved.enabled) "on" else "off"}")
                    } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        AppLog.note("tasks", "tasks switch failed")
                    } finally { saving = false }
                }
            }
        }
    }
}
