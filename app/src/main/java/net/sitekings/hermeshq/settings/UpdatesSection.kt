package net.sitekings.hermeshq.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import net.sitekings.hermeshq.BuildConfig
import net.sitekings.hermeshq.update.AppUpdates
import net.sitekings.hermeshq.update.UpdateFeed

/** What the About page's Updates group needs from composition: the status, the feed and the address editor's toggle. */
internal class UpdatesUiState(
    val status: AppUpdates.Status,
    val feed: String,
    val editAddress: () -> Unit,
    val check: () -> Unit,
    val install: (net.sitekings.hermeshq.update.UpdateInfo) -> Unit,
)

/** Settings › About › Updates: Update Address and Check for Updates; an offer shows its notes and Download & Install. */
@Composable
internal fun rememberUpdatesUi(): Pair<UpdatesUiState, @Composable () -> Unit> {
    val context = LocalContext.current
    val prefs = remember { AppPrefs.get(context) }
    val override by prefs.updateFeedOverride.collectAsState()
    val status by AppUpdates.status.collectAsState()
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { AppUpdates.restore(context) }
    val feed = override.ifBlank { BuildConfig.UPDATE_FEED_URL }.trim()
    val state = UpdatesUiState(
        status, feed, editAddress = { editing = true }, check = { AppUpdates.checkNow(context) },
        install = { AppUpdates.start(context, it) },
    )
    val dialogs: @Composable () -> Unit = {
        if (editing) TextEditDialog(
            title = "Update Address", initial = override, placeholder = "https://example.com/hq/update.json",
            help = "Where HQ reads update.json. Leave empty to use the address built into this version.",
            validate = { t -> if (t.isBlank()) null else runCatching { UpdateFeed.checkUrl(t) }.exceptionOrNull()?.message },
            onSave = { t ->
                editing = false
                if (t.trim() != override) { prefs.setUpdateFeedOverride(t); AppUpdates.feedChanged(context) }
            },
            onDismiss = { editing = false },
        )
        when (val s = status) {
            is AppUpdates.Status.Failed -> FailureAlert(s.title, s.message, null) { AppUpdates.dismiss() }
            is AppUpdates.Status.NeedsPermission -> ConfirmDialog(
                "Allow HQ to Install Updates",
                "Android asks before an app installs updates. Turn on “Allow from this source” for HQ, then come back and tap Download & Install again.",
                "Open Settings",
                onConfirm = {
                    AppUpdates.dismiss()
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
                onDismiss = { AppUpdates.dismiss() },
            )
            else -> Unit
        }
    }
    return state to dialogs
}

internal fun LazyListScope.updatesGroup(ui: UpdatesUiState) {
    if (!net.sitekings.hermeshq.BuildConfig.SELF_UPDATE) return // Play builds update through Google Play.
    val s = ui.status
    val offer = when (s) {
        is AppUpdates.Status.Available -> s.info
        is AppUpdates.Status.Downloading -> s.info
        is AppUpdates.Status.Verifying -> s.info
        is AppUpdates.Status.Installing -> s.info
        is AppUpdates.Status.NeedsPermission -> s.info
        is AppUpdates.Status.Failed -> s.info
        else -> null
    }
    val footer = when {
        ui.feed.isEmpty() -> "Updates aren’t set up. Add an Update Address to check for new versions."
        offer != null -> offer.notes
        BuildConfig.DEBUG -> "This is the debug build. Updates install only into the release app."
        else -> "HQ checks quietly twice a day. Updates are checked against this app’s signing key before they install."
    }
    group("updates", header = "Updates", footer = footer) {
        NavRow("Update Address", if (ui.feed.isEmpty()) "Not Set" else UpdateFeed.displayHost(ui.feed)) { ui.editAddress() }
        if (ui.feed.isNotEmpty()) {
            val busy = s is AppUpdates.Status.Checking || s is AppUpdates.Status.Downloading || s is AppUpdates.Status.Verifying ||
                s is AppUpdates.Status.Installing
            val value = when (s) {
                AppUpdates.Status.Checking -> "Checking…"
                AppUpdates.Status.UpToDate -> "HQ is up to date"
                else -> null
            }
            NavRow("Check for Updates", value, enabled = !busy, chevron = false) { ui.check() }
            if (offer != null) {
                InfoRow("Version ${offer.versionName} available", sizeText(offer.size))
                val label = when (s) {
                    is AppUpdates.Status.Downloading -> "Downloading… ${(s.fraction * 100).toInt()}%"
                    is AppUpdates.Status.Verifying -> "Verifying…"
                    is AppUpdates.Status.Installing -> "Installing…"
                    else -> "Download & Install"
                }
                ActionRow(label, enabled = !busy) { ui.install(offer) }
            }
        }
    }
}

private fun sizeText(bytes: Long): String = "%.1f MB".format(bytes / (1024.0 * 1024.0))
