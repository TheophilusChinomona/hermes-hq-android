package net.sitekings.hermeshq.settings

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Handyman
import androidx.compose.material.icons.rounded.InsertEmoticon
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.BuildConfig
import net.sitekings.hermeshq.notify.Notifier
import net.sitekings.hermeshq.net.asStr
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

// ---- Appearance ------------------------------------------------------------------------------------------------

// Settings › Appearance is in AppearancePages.kt.

// ---- Chat ------------------------------------------------------------------------------------------------------

private val CHAT_FONTS = listOf("OpenDyslexic", "Atkinson Hyperlegible", "Lexend", "Inter", "IBM Plex Sans", "Source Sans 3", "Noto Sans", "SF Pro Text")

/** Settings › Chat (upstream `ChatSettingsPage`): how chats look and behave on this phone. */
@Composable
internal fun ChatPrefsPage(model: AppModel, store: ConfigStore?, open: (SettingsRoute) -> Unit, onBack: () -> Unit) {
    val prefs = AppPrefs.get(LocalContext.current)
    val style by prefs.toolCallStyle.collectAsState()
    val files by prefs.fileChanges.collectAsState()
    val reactions by prefs.messageReactions.collectAsState()
    val intro by prefs.introSplash.collectAsState()
    val direction by prefs.textDirection.collectAsState()
    val embeds by prefs.inlineEmbeds.collectAsState()
    val allowed by prefs.embedAllowed.collectAsState()
    val limit by prefs.attachmentLimitMb.collectAsState()
    val asks by prefs.newChatAsksProject.collectAsState()
    val tips by prefs.inAppTips.collectAsState()
    val hearts by prefs.vibeHearts.collectAsState()
    val config = store?.state?.collectAsState()?.value?.config
    var pick by remember { mutableStateOf<String?>(null) }
    val behaviour = rememberChatBehaviourUi()
    val context = androidx.compose.ui.platform.LocalContext.current
    var waitForModels by remember { mutableStateOf(net.sitekings.hermeshq.models.ModelPrefs.waitForModels(context)) }
    val modelAccount = model.connection?.http?.account?.key
    var modelsCleared by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(store) { store?.load() }
    // Reopen Last Chat on Launch reads this phone's copy at launch, before the gateway answers.
    LaunchedEffect(config) { val key = model.connection?.http?.account?.key; if (config != null && key != null) prefs.setResumeLastChat(key, LaunchChat.resumeFrom(config)) }
    val font = ConfigPath.get(config, "desktop.font_family").asStr()?.takeIf { it.isNotBlank() } ?: "System"

    DirectoryPage("Chat", onBack) {
        group("display", header = "Conversation Display", dividerStart = ICON_DIVIDER) {
            NavRow("Tool Calls", style.label, icon = RowIcon(Icons.Rounded.Handyman, Tiles.gray)) { open(SettingsRoute.ToolCalls) }
            NavRow("File Changes", files.label, icon = RowIcon(Icons.Rounded.Description, Tiles.teal)) { pick = "files" }
            SwitchRow("Message Reactions", reactions, icon = RowIcon(Icons.Rounded.InsertEmoticon, Tiles.pink)) { prefs.setMessageReactions(it) }
            SwitchRow("Greeting on Empty Chats", intro, icon = RowIcon(Icons.Rounded.WavingHand, Tiles.green)) { prefs.setIntroSplash(it) }
        }
        behaviour.rows(this)
        group("sending", header = "Sending & New Chats", dividerStart = ICON_DIVIDER) {
            SwitchRow("New Chat Asks for a Project", asks, icon = RowIcon(Icons.Rounded.Folder, Tiles.blue)) { prefs.setNewChatAsksProject(it) }
            NavRow("Largest Attachment", "$limit MB", icon = RowIcon(Icons.Rounded.AttachFile, Tiles.gray)) { open(SettingsRoute.Attachments) }
        }
        group("messages", header = "Messages") {
            SwitchRow("Vibe Hearts", hearts) { prefs.setVibeHearts(it) }
            NavRow("Text Direction", direction.label) { pick = "direction" }
            if (store != null) NavRow("Chat Font", font) { pick = "font" }
        }
        group("embeds", header = "Inline Embeds", footer = "Ask shows a link as a card until you allow its service. Always shows them all. Off keeps links as links.") {
            NavRow("Inline Embeds", embeds.label) { pick = "embeds" }
            if (allowed.isNotEmpty()) ActionRow("Reset ${allowed.size} Allowed ${if (allowed.size == 1) "Service" else "Services"}") { prefs.resetEmbedAllowed() }
        }
        // Startup & Models (upstream ChatSettingsPage): Reopen Last Chat is `display.resume_last_session` on the gateway.
        group("startup", header = "Startup & Models") {
            if (store != null) {
                val account = model.connection?.http?.account?.key
                val resume = if (config != null) LaunchChat.resumeFrom(config) else account?.let { prefs.resumeLastChat(it) } ?: true
                SwitchRow("Reopen Last Chat on Launch", resume, help = "Saved on the computer running Hermes.") { on ->
                    store.set("display.resume_last_session", JsonPrimitive(on))
                    account?.let { prefs.setResumeLastChat(it, on) }
                }
            }
            SwitchRow("In-App Tips", tips) { prefs.setInAppTips(it) }
            // [ghost-stars] Favorites Wait for Models and Clear Favorite & Recent Models… (upstream ChatSettingsPage).
            SwitchRow("Favorites Wait for Models", waitForModels) { on -> waitForModels = on; net.sitekings.hermeshq.models.ModelPrefs.setWaitForModels(context, on) }
            if (modelAccount != null) ActionRow("Clear Favorite & Recent Models…") { pick = "clear-models" }
        }
        modelsCleared?.let { item(key = "models-cleared") { SectionFooter(it) } }
    }

    behaviour.dialogs()
    when (pick) {
        "clear-models" -> modelAccount?.let { key ->
            val modelPrefs = net.sitekings.hermeshq.models.ModelPrefs.get(context, key)
            ConfirmDialog(
                "Clear Favorite & Recent Models?", net.sitekings.hermeshq.models.ModelPrefs.clearMessage(modelPrefs.favorites.size, modelPrefs.recents.size), "Clear",
                destructive = true,
                onConfirm = { modelPrefs.clearFavoritesAndRecents(); modelsCleared = "Favorite and recent models cleared."; pick = null },
                onDismiss = { pick = null },
            )
        }
        "files" -> ChoiceDialog("File Changes", FileChangesLook.entries.map { it.raw to it.label }, files.raw,
            onPick = { v -> prefs.setFileChanges(FileChangesLook.from(v)); pick = null }, onDismiss = { pick = null })
        "direction" -> ChoiceDialog("Text Direction", TextDirection.entries.map { it.raw to it.label }, direction.raw,
            onPick = { v -> prefs.setTextDirection(TextDirection.from(v)); pick = null }, onDismiss = { pick = null })
        "embeds" -> ChoiceDialog("Inline Embeds", EmbedMode.entries.map { it.raw to it.label }, embeds.raw,
            onPick = { v -> prefs.setInlineEmbeds(EmbedMode.from(v)); pick = null }, onDismiss = { pick = null })
        "font" -> ChoiceDialog(
            "Chat Font", listOf("" to "System") + CHAT_FONTS.map { it to it }, if (font == "System") "" else font,
            onPick = { v ->
                store?.set("desktop.font_family", JsonPrimitive(v))
                prefs.rememberChatFont("default", v)
                pick = null
            },
            onDismiss = { pick = null },
            extra = { Text("Choose a font for chat, or pick System. It’s saved with this profile’s settings on your gateway.", style = HQType.footnote, color = HQColors.label2) },
        )
    }
}

@Composable
fun ToolCallsPage(onBack: () -> Unit) {
    val prefs = AppPrefs.get(LocalContext.current)
    val style by prefs.toolCallStyle.collectAsState()
    val after by prefs.toolCallsAfterReply.collectAsState()
    SettingsPage("Tool Calls", onBack) {
        group("style", header = "While a Bot Works") {
            ToolCallStyle.entries.forEach { s -> RadioRow(s.label, style == s, help = s.detail) { prefs.setToolCallStyle(s) } }
        }
        group("after", header = "After the Reply") {
            ToolCallsAfterReply.entries.forEach { a -> RadioRow(a.label, after == a) { prefs.setToolCallsAfterReply(a) } }
        }
    }
}

@Composable
fun LargestAttachmentPage(onBack: () -> Unit) {
    val prefs = AppPrefs.get(LocalContext.current)
    val mb by prefs.attachmentLimitMb.collectAsState()
    SettingsPage("Largest Attachment", onBack) {
        group(
            "limit",
            footer = "The largest file HQ attaches or previews, in MB. Up to 32, which is the default. Set on this device only, whichever profile it applies to.",
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("$mb MB", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                BarButton("−", enabled = mb > AppPrefs.ATTACHMENT_RANGE.first) { prefs.setAttachmentLimitMb(mb - 1) }
                androidx.compose.foundation.layout.Spacer(Modifier.padding(4.dp))
                BarButton("+", enabled = mb < AppPrefs.ATTACHMENT_RANGE.last) { prefs.setAttachmentLimitMb(mb + 1) }
            }
            if (mb != AppPrefs.ATTACHMENT_DEFAULT_MB) ActionRow("Use Default") { prefs.setAttachmentLimitMb(AppPrefs.ATTACHMENT_DEFAULT_MB) }
        }
    }
}

// ---- Notifications ---------------------------------------------------------------------------------------------

@Composable
fun NotificationsPage(model: AppModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val keep by model.alertPrefs.keepConnected.collectAsState()
    val previews by model.alertPrefs.previews.collectAsState()
    val allowed = notificationsAllowed(context)
    val manager = context.getSystemService(NotificationManager::class.java)
    var channels by remember { mutableStateOf(manager.notificationChannels) }
    ResumeEffect { channels = manager.notificationChannels }
    DirectoryPage("Notifications", onBack) {
        group("system", footer = "Android controls which alerts HQ can send. Turning notifications off silences all channels.") {
            NavRow("Allow Notifications", if (allowed) "On" else "Off") { openNotificationSettings(context) }
        }
        if (channels.isNotEmpty()) group("channels") {
            for (id in listOf(Notifier.CH_NEEDS_YOU, Notifier.CH_REPLIES, Notifier.CH_CONNECTION)) {
                val channel = channels.firstOrNull { it.id == id } ?: continue
                val enabled = allowed && channel.importance != NotificationManager.IMPORTANCE_NONE
                NavRow(channel.name.toString(), if (enabled) "On" else "Off", help = channel.description) {
                    openNotificationSettings(context, if (allowed) id else null)
                }
            }
        }
        group("previews", footer = "Turn off to hide message text in notifications.") {
            SwitchRow("Show Previews", previews) { model.alertPrefs.setPreviews(it) }
        }
        group("alerts", footer = "Stay Connected keeps HQ linked to your gateway in the background so replies and questions reach you. It shows a quiet ongoing notification.") {
            SwitchRow("Stay Connected", keep) { model.setKeepConnected(it) }
        }
    }
}

private fun openNotificationSettings(context: Context, channel: String? = null) {
    val intent = Intent(if (channel == null) Settings.ACTION_APP_NOTIFICATION_SETTINGS else Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    if (channel != null) intent.putExtra(Settings.EXTRA_CHANNEL_ID, channel)
    runCatching { context.startActivity(intent) }.onFailure { openAppSettings(context) }
}

// ---- Sounds & Haptics ------------------------------------------------------------------------------------------

@Composable
fun SoundsHapticsPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = AppPrefs.get(context)
    val sound by prefs.completionSound.collectAsState()
    val variant by prefs.completionSoundVariant.collectAsState()
    val haptics by prefs.haptics.collectAsState()
    val saver by prefs.powerSaver.collectAsState()
    var picking by remember { mutableStateOf(false) }
    if (picking && sound) {
        BackHandler { picking = false }
        DirectoryPage("Sound", { picking = false }) {
            group("variant", footer = "Tap a sound to select it and hear a preview.") {
                CompletionSoundVariant.entries.forEach { v ->
                    RadioRow(v.label, variant == v) { prefs.setCompletionSoundVariant(v); CompletionCue.preview(v.id) }
                }
            }
        }
        return
    }
    DirectoryPage("Sounds & Haptics", onBack) {
        group("sound", dividerStart = ICON_DIVIDER) {
            SwitchRow("Completion Sound", sound, icon = RowIcon(Icons.AutoMirrored.Rounded.VolumeUp, Tiles.pink)) { prefs.setCompletionSound(it) }
            if (sound) NavRow("Sound", variant.label, icon = RowIcon(Icons.Rounded.MusicNote, Tiles.red)) { picking = true }
            SwitchRow("Haptics", haptics, icon = RowIcon(Icons.Rounded.TouchApp, Tiles.rose)) { prefs.setHaptics(it) }
        }
        group("power", header = "Power Saver", footer = "Automatic keeps moving decorations still while Android’s Battery Saver is on.") {
            PowerSaverMode.entries.forEach { m -> RadioRow(m.label, saver == m) { prefs.setPowerSaver(m) } }
        }
    }
}

// ---- Device Access ---------------------------------------------------------------------------------------------

/** What HQ may use on this phone: Android's runtime permissions, each opened in Android Settings to change. */
object DeviceAccess {
    data class Item(val title: String, val permission: String?, val icon: RowIcon)

    val items: List<Item> = listOfNotNull(
        Item("Contacts", Manifest.permission.READ_CONTACTS, RowIcon(Icons.Rounded.AccountCircle, Tiles.gray)),
        Item("Location", Manifest.permission.ACCESS_FINE_LOCATION, RowIcon(Icons.Rounded.LocationOn, Tiles.blue)),
        Item("Calendars", Manifest.permission.READ_CALENDAR, RowIcon(Icons.Rounded.CalendarToday, Tiles.red)),
        Item("Photos", if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE, RowIcon(Icons.Rounded.Photo, Tiles.cyan)),
        Item("Microphone", Manifest.permission.RECORD_AUDIO, RowIcon(Icons.Rounded.Mic, Tiles.orange)),
        Item("Camera", Manifest.permission.CAMERA, RowIcon(Icons.Rounded.CameraAlt, Tiles.gray)),
        Item("Notifications", null, RowIcon(Icons.Rounded.NotificationsActive, Tiles.red)),
    )

    fun granted(context: Context, permission: String?): Boolean =
        if (permission == null) context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        else ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /** "5 On" for the Settings row. */
    fun summary(context: Context): String = "${items.count { granted(context, it.permission) }} On"
}

@Composable
fun DeviceAccessPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    ResumeEffect { tick++ }
    DirectoryPage("Device Access", onBack) {
        group("access", dividerStart = ICON_DIVIDER, footer = "What HQ can use on this phone. Change one in Android Settings.") {
            @Suppress("UNUSED_EXPRESSION") tick
            DeviceAccess.items.forEach { i ->
                NavRow(i.title, if (DeviceAccess.granted(context, i.permission)) "On" else "Off", icon = i.icon) {
                    if (i.permission == null) openNotificationSettings(context) else openAppSettings(context)
                }
            }
        }
    }
}

private fun openAppSettings(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
internal fun notificationsAllowed(context: Context): Boolean {
    val manager = remember(context) { androidx.core.app.NotificationManagerCompat.from(context) }
    var allowed by remember(manager) { mutableStateOf(manager.areNotificationsEnabled()) }
    ResumeEffect { allowed = manager.areNotificationsEnabled() }
    return allowed
}

/** Runs [onResume] each time the screen comes back (a trip to Android Settings). */
@Composable
private fun ResumeEffect(onResume: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) onResume() }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

// ---- About -----------------------------------------------------------------------------------------------------

@Composable
fun AboutPage(api: SettingsApi?, onDiagnostics: () -> Unit = {}, onBack: () -> Unit) {
    val context = LocalContext.current
    var version by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(api) {
        version = api?.let { runCatching { it.hermesVersion() }.getOrNull() }
    }
    val (updates, updateDialogs) = rememberUpdatesUi()
    var page by remember { mutableStateOf<String?>(null) }
    var perfLog by remember { mutableStateOf(net.sitekings.hermeshq.diagnostics.LogUploader.shared.enabled) }
    var detailed by remember { mutableStateOf(net.sitekings.hermeshq.diagnostics.AppLog.detailed) }
    var marked by remember { mutableStateOf(false) }
    val markScope = rememberCoroutineScope()
    when (page) {
        "whatsNew" -> { BackHandler { page = null }; WhatsNewPage(BuildConfig.VERSION_NAME) { page = null }; return }
        "licenses" -> { BackHandler { page = null }; LicensesPage { page = null }; return }
    }
    SettingsPage("About", onBack) {
        group("versions", footer = "Your personal agent, based on Hermes Agent by Nous Research (MIT).") {
            InfoRow("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            InfoRow("Hermes on Your Gateway", version ?: "Unavailable")
        }
        updatesGroup(updates)
        group("links", footer = "HQ for Android isn’t on Google Play yet: Rate HQ opens its project page, where a star helps.") {
            NavRow("What’s New") { page = "whatsNew" }
            NavRow("Rate HQ") { openUrl(context, net.sitekings.hermeshq.ui.more.MoreLinks.GITHUB) }
            NavRow("Support") { openUrl(context, "https://gethermeshq.com/support") }
            NavRow("Privacy Policy") { openUrl(context, "https://gethermeshq.com/privacy") }
            NavRow("Open-Source Licenses") { page = "licenses" }
        }
        val logs = net.sitekings.hermeshq.diagnostics.LogUploader.shared
        val hostPhrase = net.sitekings.hermeshq.more.MoreWire.hostPhrase
        val base = "Timings and connection events go only to $hostPhrase, never anyone else, with no message content. Detailed Logging records requests and replies in this phone’s own log."
        group("troubleshooting", header = "Troubleshooting", footer = if (perfLog) "$base Mark a Slow Moment flags this moment in the log." else base) {
            NavRow("Diagnostics") { onDiagnostics() }
            SwitchRow("Send Performance Logs to Hermes", perfLog) { perfLog = it; logs.setEnabled(it) }
            // Detailed Logging writes this phone's own log, whether or not anything is sent, so it is always here.
            SwitchRow("Detailed Logging", detailed) { detailed = it; net.sitekings.hermeshq.diagnostics.AppLog.setDetailed(it) }
            if (perfLog) ActionRow(if (marked) "Marked" else MARK_SLOW_MOMENT, enabled = !marked) {
                logs.markMoment()
                net.sitekings.hermeshq.diagnostics.AppLog.note("mark", "slow moment marked")
                marked = true
                markScope.launch { kotlinx.coroutines.delay(2_000); marked = false }
            }
        }
    }
    updateDialogs()
}

/** Settings › About › Mark a Slow Moment (upstream `SettingsSearch.markLabel`). */
const val MARK_SLOW_MOMENT = "Mark a Slow Moment"

internal fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

// ---- Backup & Reset --------------------------------------------------------------------------------------------

/**
 * Backup & Reset (upstream `BackupResetPage`): export the gateway's settings as JSON (shared from this phone), import
 * them back, reset them to Hermes's defaults, and reset this phone's own preferences.
 */
@Composable
fun BackupResetPage(api: SettingsApi, store: ConfigStore, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    var done by remember { mutableStateOf<String?>(null) }

    fun run(title: String, ok: String, work: suspend () -> Unit) {
        busy = true
        scope.launch {
            try { work(); Haptics.success(context); done = ok; store.load(force = true) } catch (e: Exception) {
                if (e is CancellationException) throw e
                Haptics.error(context); failure = title to SettingsApi.errorText(e)
            } finally { busy = false }
        }
    }

    SettingsPage("Backup & Reset", onBack) {
        group("backup", header = "Backup", footer = "Exports this gateway’s settings as a file you can keep or share. Keys and passwords aren’t in it.") {
            ActionRow("Export Settings", enabled = !busy) {
                run("Couldn’t Export Settings", "Settings exported.") {
                    val json = api.config().toString()
                    val send = Intent(Intent.ACTION_SEND).setType("application/json")
                        .putExtra(Intent.EXTRA_SUBJECT, "hermes-settings.json").putExtra(Intent.EXTRA_TEXT, json)
                    context.startActivity(Intent.createChooser(send, "Export Settings").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            ActionRow("Import Settings…", enabled = !busy) { importing = true }
        }
        group("reset", header = "Reset", footer = "Reset to Defaults puts this gateway’s settings back to Hermes’s own. Reset App Settings clears this phone’s choices (look, sounds, chat).") {
            ActionRow("Reset to Defaults", destructive = true, enabled = !busy) { confirm = "gateway" }
            ActionRow("Reset App Settings", destructive = true, enabled = !busy) { confirm = "app" }
        }
        done?.let { item { SectionFooter(it) } }
    }

    if (importing) TextEditDialog(
        title = "Import Settings", initial = "", placeholder = "Paste exported settings (JSON)", multiline = true, saveLabel = "Import",
        validate = { t -> if (runCatching { kotlinx.serialization.json.Json.parseToJsonElement(t) as JsonObject }.isSuccess) null else "That isn’t a settings file." },
        onSave = { t ->
            importing = false
            val patch = kotlinx.serialization.json.Json.parseToJsonElement(t) as JsonObject
            run("Couldn’t Import Settings", "Settings imported.") { api.saveConfig(patch) }
        },
        onDismiss = { importing = false },
    )
    when (confirm) {
        "gateway" -> ConfirmDialog(
            "Reset to Defaults?", "Every setting on this gateway goes back to Hermes’s default. Keys, bots and chats stay.", "Reset", destructive = true,
            onConfirm = {
                confirm = null
                run("Couldn’t Reset Settings", "Settings reset to defaults.") { (api.defaults() as? JsonObject)?.let { api.saveConfig(it) } }
            },
            onDismiss = { confirm = null },
        )
        "app" -> ConfirmDialog(
            "Reset App Settings?", "This phone’s look, sounds and chat choices go back to their defaults.", "Reset", destructive = true,
            onConfirm = { confirm = null; AppPrefs.get(context).resetAll(); ChatLookPrefs.get(context).resetAll(); done = "App settings reset." },
            onDismiss = { confirm = null },
        )
    }
    failure?.let { (t, m) -> FailureAlert(t, m, null) { failure = null } }
}

// ---- Sessions (Workspace & Tasks) ------------------------------------------------------------------------------

/** Default Project Folder (kept on this phone, checked on the gateway) and Auto-Archive (the gateway's config). */
@Composable
fun SessionsPage(model: AppModel, store: ConfigStore, onBack: () -> Unit) {
    val context = LocalContext.current
    val prefs = AppPrefs.get(context)
    val scope = rememberCoroutineScope()
    val state by store.state.collectAsState()
    val account = model.connection?.http?.account?.key ?: ""
    var folder by remember { mutableStateOf(prefs.defaultProjectFolder(account, "default") ?: "") }
    var editFolder by remember { mutableStateOf(false) }
    var editDays by remember { mutableStateOf(false) }
    var folderError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(store) { store.load() }
    val archive = ConfigPath.get(state.config, "sessions.auto_archive").asStr() == "true"
    val days = ConfigPath.get(state.config, "sessions.auto_archive_days").asStr() ?: "30"

    SettingsPage("Sessions", onBack) {
        configStatus(state, store)
        group(
            "folder", header = "Default Project Folder",
            footer = folderError ?: "New chats start in this folder on your gateway computer unless you pick another. Leave it empty to use the gateway’s workspace. Kept on this phone.",
        ) {
            NavRow("Folder", folder.ifEmpty { "Not set" }) { editFolder = true }
        }
        if (state.config != null) group("archive", header = "Auto-Archive", footer = "Pinned chats are never archived, and nothing is deleted.") {
            SwitchRow("Auto-Archive Stale Chats", archive) { store.set("sessions.auto_archive", JsonPrimitive(it)) }
            if (archive) NavRow("Archive After", "$days days") { editDays = true }
        }
    }
    if (editFolder) TextEditDialog(
        title = "Default Project Folder", initial = folder, placeholder = "/Users/you/Projects/app",
        onSave = { path ->
            editFolder = false
            val clean = path.trim()
            if (clean.isEmpty()) { folder = ""; folderError = null; prefs.setDefaultProjectFolder(account, "default", null); return@TextEditDialog }
            scope.launch {
                val ok = runCatching {
                    model.connection?.http?.request("GET", "/api/fs/list", listOf("path" to clean, "profile" to "default"))?.status in 200..299
                }.getOrDefault(false)
                if (ok) { folder = clean; folderError = null; prefs.setDefaultProjectFolder(account, "default", clean) }
                else folderError = "Couldn’t open the folder."
            }
        },
        onDismiss = { editFolder = false },
    )
    if (editDays) TextEditDialog(
        title = "Archive After", initial = days, numeric = true, help = "Days without a message.",
        validate = { v -> if ((v.toIntOrNull() ?: 0) in 1..3650) null else "Enter a number of days from 1 to 3650." },
        onSave = { v -> editDays = false; store.set("sessions.auto_archive_days", JsonPrimitive(v.toInt())) },
        onDismiss = { editDays = false },
    )
}
