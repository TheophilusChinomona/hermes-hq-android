package net.sitekings.hermeshq.ui.menus
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQTextField
import net.sitekings.hermeshq.ui.kit.HQAlertDialog

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.sitekings.hermeshq.actions.ActionText
import net.sitekings.hermeshq.actions.DeferredDelete
import net.sitekings.hermeshq.actions.MenuRow
import net.sitekings.hermeshq.ui.LocalChatColors

/**
 * What every list and chat action shares: a failure alert with Try Again (upstream `FailureAlert`), the Undo line
 * (`UndoPill`, `DeferredDelete`'s toast), Copy and the share sheet. Lives above the tabs and the open chat, so an Undo
 * outlasts the chat screen it was started from; leaving the signed-in app cancels a pending delete (nothing is sent).
 */
class ActionUi(private val scope: CoroutineScope, val snackbar: SnackbarHostState, private val context: Context) {
    data class Failure(val title: String, val reason: String, val retry: (() -> Unit)?)

    var failure by mutableStateOf<Failure?>(null)
        internal set
    private val busy = HashSet<String>()

    /**
     * Runs a write; a failure shows "<title>" with the reason and Try Again. `once`: a key that ignores a second tap
     * while the first is still running (Share, which reads the whole chat).
     */
    fun run(title: String, owner: String? = null, once: String? = null, work: suspend () -> Unit) {
        if (once != null && !busy.add(once)) return
        scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = Failure(title, ActionText.reason(e, owner)) { run(title, owner, once, work) }
            } finally {
                once?.let { busy.remove(it) }
            }
        }
    }

    /** A line with Undo for about 8 s (any other line replacing it ends it). True when Undo was tapped. */
    suspend fun undoable(label: String): Boolean {
        snackbar.currentSnackbarData?.dismiss()
        val result = withTimeoutOrNull(DeferredDelete.SECONDS * 1000) {
            snackbar.showSnackbar(label, actionLabel = "Undo", duration = SnackbarDuration.Indefinite)
        }
        return result == SnackbarResult.ActionPerformed
    }

    /** Shows "<label> · Undo"; `undo` runs when it is tapped. */
    fun offerUndo(label: String, undo: () -> Unit) {
        scope.launch { if (undoable(label)) undo() }
    }

    /**
     * Delete with Undo: `hide` now, "Chat Deleted · Undo" for about 8 s, then `commit` unless Undo was tapped. A failed
     * delete puts the row back (`restore`) and says why, with Try Again.
     */
    fun deleteWithUndo(hide: () -> Unit, restore: () -> Unit, owner: String? = null, commit: suspend () -> Unit) {
        val pending = DeferredDelete(hide, restore, commit) { e ->
            failure = Failure("Couldn’t Delete Chat", ActionText.reason(e, owner)) { deleteWithUndo(hide, restore, owner, commit) }
        }
        scope.launch { if (undoable("Chat Deleted")) pending.undo() else pending.expire(scope) }
    }

    /** Copy: the clipboard, and "Copied" where the system doesn't confirm it itself (before Android 13). */
    fun copy(text: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Hermes", text))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
    }

    /** The system share sheet with plain text. */
    fun share(text: String, title: String?) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            title?.takeIf { it.isNotBlank() }?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
        }
        context.startActivity(Intent.createChooser(send, title?.takeIf { it.isNotBlank() } ?: "Chat").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

val LocalActionUi = staticCompositionLocalOf<ActionUi> { error("ActionHost is missing") }

/** Hosts [ActionUi] for everything inside it: the Undo line at the bottom and the failure alert. */
@Composable
fun ActionHost(content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val ui = remember { ActionUi(scope, SnackbarHostState(), context) }
    CompositionLocalProvider(LocalActionUi provides ui) {
        Box(Modifier.fillMaxSize()) {
            content()
            SnackbarHost(ui.snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 72.dp))
        }
        ui.failure?.let { f ->
            HQAlertDialog(
                onDismissRequest = { ui.failure = null },
                title = { Text(f.title) },
                text = { Text(f.reason) },
                confirmButton = {
                    if (f.retry != null) HQAlertButton(onClick = { ui.failure = null; f.retry.invoke() }) { Text("Try Again") }
                    else HQAlertButton(onClick = { ui.failure = null }) { Text("OK") }
                },
                dismissButton = if (f.retry != null) ({ HQAlertButton(onClick = { ui.failure = null }) { Text("OK") } }) else null,
            )
        }
    }
}

/** A menu's rows in groups, separated by a hairline; each with its symbol, destructive rows in red. */
@Composable
fun <I> MenuSections(sections: List<List<MenuRow<I>>>, icon: (I) -> androidx.compose.ui.graphics.vector.ImageVector? = { null }, onPick: (I) -> Unit) {
    sections.filter { it.isNotEmpty() }.forEachIndexed { index, rows ->
        if (index > 0) HQMenuDivider()
        rows.forEach { row ->
            HQMenuItem(row.title, icon(row.id), enabled = !row.disabled, destructive = row.destructive) { onPick(row.id) }
        }
    }
}

/** Rename Chat (upstream `TextPrompt`, spec 1x §4.5): the title in a field; Save waits until it changes. */
@Composable
fun RenameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) =
    TextPromptDialog("Rename Chat", current, "Untitled Chat", "Save", requireChange = true, onDismiss = onDismiss, onSave = onSave)

/**
 * A one-field prompt (upstream `TextPrompt`): the title, a rounded field, Cancel and the action. With `requireChange` the
 * action waits until the text differs; otherwise until it holds something.
 */
@Composable
fun TextPromptDialog(
    title: String, initial: String, placeholder: String, action: String, requireChange: Boolean = false,
    onDismiss: () -> Unit, onSave: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val ready = if (requireChange) text.trim() != initial.trim() else text.isNotBlank()
    HQAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { HQTextField(text, { text = it }, placeholder, capitalization = KeyboardCapitalization.Sentences, autoFocus = true) },
        confirmButton = { HQAlertButton(enabled = ready, onClick = { onDismiss(); onSave(text.trim()) }) { Text(action) } },
        dismissButton = { HQAlertButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
