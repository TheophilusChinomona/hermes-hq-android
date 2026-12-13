package net.sitekings.hermeshq.ui.profiles

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.profiles.ProfileInfo
import net.sitekings.hermeshq.profiles.ProfileNames
import net.sitekings.hermeshq.profiles.ProfileShare
import net.sitekings.hermeshq.profiles.ProfilesApi
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import java.io.File

internal const val EXPORT_MESSAGE =
    "A .tar.gz of this profile’s config, skills, SOUL.md and scheduled jobs, to keep or to import on another gateway. " +
        "Keys, logins and other private files are never included."

/**
 * Export Profile: the gateway builds the archive (`POST …/export/download`), the phone keeps it in its cache, then
 * **Save to Files…** (Storage Access Framework) or **Share…**. The archive is never opened here.
 */
@Composable
fun ExportProfileDialog(profile: ProfileInfo, displayName: String, export: suspend (File) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf("ask") }
    var error by remember { mutableStateOf<String?>(null) }
    var file by remember { mutableStateOf<File?>(null) }
    var saved by remember { mutableStateOf<String?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ProfileShare.MIME)) { uri ->
        val f = file
        if (uri != null && f != null) scope.launch {
            runCatching { ProfileShare.saveTo(context, f, uri) }.onSuccess { saved = "Saved." }.onFailure { error = ProfilesApi.reason(it) }
        }
    }
    when (phase) {
        "ask", "busy" -> HQAlert(
            "Export “$displayName”", EXPORT_MESSAGE, onDismiss, dismissible = phase == "ask",
            buttons = listOf(
                AlertButton("Cancel", enabled = phase == "ask", onClick = onDismiss),
                AlertButton(if (phase == "busy") "Exporting…" else "Export", bold = true, enabled = phase == "ask") {
                    phase = "busy"; error = null
                    scope.launch {
                        val target = ProfileShare.exportFile(context, profile.name)
                        try {
                            export(target)
                            file = target; phase = "done"
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            target.delete()
                            error = if (e is net.sitekings.hermeshq.profiles.ProfileApiError && e.unsupported)
                                "Your gateway can’t send profile archives. On its computer, run: hermes profile export ${profile.name}"
                            else ProfilesApi.reason(e)
                            phase = "ask"
                        }
                    }
                },
            ),
        ) { error?.let { Text(it, style = HQType.footnote, color = HQColors.red) } }
        else -> HQAlert(
            "Profile Exported", null, onDismiss,
            buttons = listOf(
                AlertButton("Save to Files…", bold = true) { file?.let { save.launch(it.name) } },
                AlertButton("Share…") {
                    file?.let { f ->
                        try { context.startActivity(ProfileShare.shareIntent(context, f)) } catch (_: ActivityNotFoundException) { error = "No app here can take the archive." }
                    }
                },
                AlertButton("Done", onClick = onDismiss),
            ),
        ) {
            ExportedBody(file?.name ?: "", file?.length() ?: 0L, saved, error)
        }
    }
}

@Composable
internal fun ExportedBody(name: String, size: Long, saved: String?, error: String?) {
    Text(name, style = HQType.subheadline.copy(fontFamily = FontFamily.Monospace), color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(sizeText(size), style = HQType.footnote, color = HQColors.label2)
    saved?.let { Spacer(Modifier.height(6.dp)); Text(it, style = HQType.footnote, color = ProfileColors.green) }
    error?.let { Spacer(Modifier.height(6.dp)); Text(it, style = HQType.footnote, color = HQColors.red) }
}

internal fun sizeText(bytes: Long): String = when {
    bytes >= 1L shl 20 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes bytes"
}

/**
 * Import Profile: pick a `.tar.gz` (Storage Access Framework), name the new profile (the archive's folder by default,
 * checked as a new name), confirm, then upload and import. An import never replaces a profile.
 */
@Composable
fun ImportProfileDialog(
    taken: Set<String>,
    onImport: suspend (file: File, fileName: String, name: String?) -> Result<String>?,
    onImported: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<ProfileShare.Picked?>(null) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var launched by remember { mutableStateOf(false) }
    fun close() { picked?.file?.delete(); onDismiss() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) { onDismiss(); return@rememberLauncherForActivityResult }
        scope.launch {
            runCatching { ProfileShare.copyIn(context, uri) }
                .onSuccess { p -> picked = p; name = p.rootName?.let(ProfileNames::sanitize) ?: "" }
                .onFailure { error = ProfilesApi.reason(it); picked = null }
        }
    }
    LaunchedEffect(Unit) {
        if (!launched) {
            launched = true
            try { pick.launch(arrayOf(ProfileShare.MIME, "application/x-gzip", "application/x-tar", "application/octet-stream")) }
            catch (_: ActivityNotFoundException) { error = "No app here can pick a file." }
        }
    }
    val p = picked
    if (p == null) {
        if (error != null) HQAlert("Couldn’t Import", error, onDismiss, buttons = listOf(AlertButton("OK", bold = true, onClick = onDismiss)))
        return
    }
    val check = ProfileNames.check(name, taken)
    HQAlert(
        "Import Profile", "Adds a new profile from “${p.displayName}”. Nothing on your gateway is replaced.", { if (!busy) close() }, dismissible = !busy,
        buttons = listOf(
            AlertButton("Cancel", enabled = !busy) { close() },
            AlertButton(if (busy) "Importing…" else "Import", bold = true, enabled = !busy && check is ProfileNames.Check.Ok) {
                val id = (check as? ProfileNames.Check.Ok)?.id
                if (id != null) {
                busy = true; error = null
                scope.launch {
                    val r = onImport(p.file, p.displayName, id)
                    busy = false
                    r?.onSuccess { p.file.delete(); onImported(it); onDismiss() }?.onFailure { error = ProfilesApi.reason(it) }
                }
                }
            },
        ),
    ) { ImportBody(name, check, error) { name = ProfileNames.sanitize(it) } }
}

@Composable
internal fun ImportBody(name: String, check: ProfileNames.Check, error: String?, onName: (String) -> Unit) {
    val (hint, red) = when (check) {
        ProfileNames.Check.Taken -> "A profile with that name already exists. Choose another name." to true
        is ProfileNames.Check.Invalid -> ProfileNames.HINT to true
        ProfileNames.Check.Empty -> "Name the new profile." to false
        else -> "The new profile’s name." to false
    }
    Text(hint, style = HQType.footnote, color = if (red) HQColors.red else HQColors.label, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    AlertField(name, onName, "profile-name", error = check is ProfileNames.Check.Invalid, mono = true)
    error?.let { Spacer(Modifier.height(8.dp)); Text(it, style = HQType.footnote, color = HQColors.red) }
}
