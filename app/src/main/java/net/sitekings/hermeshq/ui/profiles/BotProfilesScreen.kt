package net.sitekings.hermeshq.ui.profiles

import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Delete
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.profiles.ProfileInfo
import net.sitekings.hermeshq.profiles.ProfilesController
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.GlassActions
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.combinedTap
import java.io.File

/** Names and heads from the app's roster, by profile id (the page draws profiles as the Bots list draws bots). */
data class ProfileLook(val name: String?, val head: Head)

internal val LocalProfileLook = staticCompositionLocalOf<(String) -> ProfileLook> { { ProfileLook(null, Head.default(it)) } }

/** Which sheet or alert is up. */
sealed class ProfileSheet {
    data class New(val source: NewProfileSource = NewProfileSource.CLONE, val from: String? = "default", val title: String = "New Profile") : ProfileSheet()
    data class Rename(val name: String) : ProfileSheet()
    data class Delete(val name: String) : ProfileSheet()
    data class Active(val name: String) : ProfileSheet()
    data class Setup(val name: String) : ProfileSheet()
    data class Export(val name: String) : ProfileSheet()
    data object Import : ProfileSheet()
    data class Description(val name: String) : ProfileSheet()
    data class Soul(val name: String) : ProfileSheet()
}

/**
 * More › Bot Profiles (route `botProfiles`; iOS ProfilesViews, the Desktop's agent directory and overview): every Hermes
 * profile on the gateway, with New, Import, and per profile its facts, SOUL.md, description, Duplicate, Export, Make
 * Active, setup command, Rename and Delete. [onOpenBot] opens a profile's Bot Chat.
 */
@Composable
fun BotProfilesScreen(model: AppModel, onOpenBot: (Bot) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember(model.connection) { ProfilesController.forModel(model, scope, File(context.cacheDir, "profile-upload")) }
    if (controller == null) { onBack(); return }
    val state by controller.state.collectAsState()
    val roster by model.roster.collectAsState()
    val link by (model.connection?.link ?: remember { kotlinx.coroutines.flow.MutableStateFlow(GatewayConnection.Link.Ready) }).collectAsState()
    val online = link !is GatewayConnection.Link.Down && link !is GatewayConnection.Link.SignedOut
    var open by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<ProfileSheet?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(controller) { controller.load() }
    DisposableEffect(Unit) { onDispose { net.sitekings.hermeshq.profiles.ProfileShare.clearCache(context) } }
    BackHandler(enabled = open != null) { open = null }
    val look: (String) -> ProfileLook = { id -> roster.bots.firstOrNull { it.profile == id }?.let { ProfileLook(it.name, Head.forBot(it)) } ?: ProfileLook(null, Head.default(id)) }

    CompositionLocalProvider(LocalProfileLook provides look) {
        val detail = open?.let { state.profile(it) }
        if (open != null && detail != null) {
            ProfileDetailPage(
                detail, active = state.active == detail.name, canWrite = online && state.busy == null, busy = state.busy,
                hasChat = model.botFor(detail.name) != null, notice = notice,
                onBack = { open = null }, onSheet = { sheet = it },
                onOpenChat = { model.botFor(detail.name)?.let(onOpenBot) },
            )
        } else {
            BotProfilesList(
                state, canWrite = online && state.busy == null, onBack = onBack, onOpen = { open = it.name; notice = null },
                onSheet = { sheet = it }, onRefresh = { controller.read() },
            )
        }
    }

    val taken = state.list.takenNames
    fun profileOf(name: String) = state.profile(name)
    fun title(p: ProfileInfo) = profileTitle(p, model.botFor(p.name)?.name)
    when (val s = sheet) {
        null -> {}
        is ProfileSheet.New -> NewProfileSheet(
            state.profiles, taken, onCreate = { controller.create(it) },
            onCreated = { id -> open = id; notice = "Created." }, onDismiss = { sheet = null },
            initialSource = s.source, initialFrom = s.from, title = s.title,
        )
        is ProfileSheet.Rename -> profileOf(s.name)?.let { p ->
            RenameProfileDialog(p, taken, onRename = { controller.rename(p.name, it) }, onRenamed = { id -> if (open == p.name) open = id }, onDismiss = { sheet = null })
        }
        is ProfileSheet.Delete -> profileOf(s.name)?.let { p ->
            DeleteProfileDialog(
                p, state.list.unfinished, title(p), onDelete = { controller.delete(p.name) },
                onDeleted = { r ->
                    model.editRoster { bots -> bots.filterNot { it.profile == p.name } }
                    if (open == p.name) open = null
                    if (r.settlementPending) notice = "Deleted. Finish on the gateway’s computer with: ${r.retryCommand ?: "hermes profile delete ${p.name}"}"
                },
                onDismiss = { sheet = null },
            )
        }
        is ProfileSheet.Active -> profileOf(s.name)?.let { p ->
            SetActiveProfileDialog(p, title(p), onConfirm = { controller.setActive(p.name) }, onDone = { notice = "“${title(p)}” is the active profile." }, onDismiss = { sheet = null })
        }
        is ProfileSheet.Setup -> profileOf(s.name)?.let { p -> SetupCommandDialog(p, load = { controller.api.setupCommand(p.name) }, onDismiss = { sheet = null }) }
        is ProfileSheet.Export -> profileOf(s.name)?.let { p -> ExportProfileDialog(p, title(p), export = { controller.api.export(p.name, it) }, onDismiss = { sheet = null }) }
        ProfileSheet.Import -> ImportProfileDialog(
            taken, onImport = { f, n, name -> controller.importArchive(f, n, name) },
            onImported = { id -> open = id; notice = "Imported." }, onDismiss = { sheet = null },
        )
        is ProfileSheet.Description -> profileOf(s.name)?.let { p ->
            DescriptionSheet(p, onSave = { controller.saveDescription(p.name, it) }, onDescribe = { controller.describeAuto(p.name, it) }, onDismiss = { sheet = null })
        }
        is ProfileSheet.Soul -> profileOf(s.name)?.let { p ->
            SoulEditorSheet(p, title(p), controller.api, onSaved = { notice = "SOUL Saved" }, onDismiss = { sheet = null })
        }
    }
}

/** The page's top: a round Back, and the page's glass action capsule. */
@Composable
private fun PageBar(onBack: () -> Unit, actions: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassCircleButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", onClick = onBack)
        Spacer(Modifier.weight(1f))
        actions?.invoke()
    }
}

// ---- The list -------------------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BotProfilesList(
    state: ProfilesController.State, canWrite: Boolean, onBack: () -> Unit, onOpen: (ProfileInfo) -> Unit,
    onSheet: (ProfileSheet) -> Unit, onRefresh: suspend () -> Unit,
) {
    val look = LocalProfileLook.current
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().background(ProfileColors.page)) {
        PageBar(onBack) {
            GlassActions(
                Icons.Rounded.FileDownload to ("Import Profile" to { if (canWrite) onSheet(ProfileSheet.Import) }),
                Icons.Rounded.Add to ("New Profile" to { if (canWrite) onSheet(ProfileSheet.New()) }),
            )
        }
        PullToRefreshBox(refreshing, onRefresh = { refreshing = true; scope.launch { onRefresh(); refreshing = false } }, modifier = Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                item { Text("Bot Profiles", style = HQType.largeTitle, color = HQColors.label, modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 8.dp)) }
                item { SearchField(query) { query = it } }
                if (state.list.unfinished.isNotEmpty()) item {
                    ProfileCard {
                        state.list.unfinished.forEachIndexed { i, u ->
                            if (i > 0) RowSeparator()
                            NoticeRow("${u.name} · Delete did not finish", u.message, Icons.Rounded.Warning, ProfileColors.tileOrange)
                        }
                    }
                }
                when {
                    state.loading && state.profiles.isEmpty() -> item {
                        Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { net.sitekings.hermeshq.ui.kit.ActivitySpinner() }
                    }
                    state.error != null && state.profiles.isEmpty() -> item { LoadFailed(state.error) { scope.launch { onRefresh() } } }
                    else -> {
                        val words = query.trim().lowercase()
                        val shown = state.profiles.filter { p ->
                            words.isEmpty() || listOfNotNull(p.name, profileTitle(p, look(p.name).name), p.model, p.provider, p.distributionName)
                                .any { it.lowercase().contains(words) }
                        }
                        item {
                            ProfileCard(
                                footer = listOfNotNull(
                                    if (state.profiles.size == 1) "1 profile" else "${state.profiles.size} profiles",
                                    state.stale?.let { "Couldn’t refresh: $it" },
                                    state.busy,
                                ).joinToString(" · "),
                            ) {
                                if (shown.isEmpty()) Text("No Results", style = HQType.body, color = HQColors.label2, modifier = Modifier.padding(16.dp))
                                shown.forEachIndexed { i, p ->
                                    if (i > 0) RowSeparator(inset = true)
                                    ProfileListRow(p, state.active == p.name, canWrite, onOpen = { onOpen(p) }, onSheet = onSheet)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).height(38.dp).clip(RoundedCornerShape(10.dp))
            .background(HQColors.fill3).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, null, tint = HQColors.label2, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text("Search Profiles", style = HQType.body, color = HQColors.label2)
            BasicTextField(query, onChange, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun LoadFailed(reason: String, retry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Can’t Load Profiles", style = HQType.title3, color = HQColors.label)
        Spacer(Modifier.height(6.dp))
        Text(reason, style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Button(onClick = retry, shape = CircleShape) { Text("Try Again", style = HQType.headline) }
    }
}

/** One profile: head, name, then "id · model · N skills" under it; hold for the same actions as the detail page. */
@Composable
private fun ProfileListRow(p: ProfileInfo, active: Boolean, canWrite: Boolean, onOpen: () -> Unit, onSheet: (ProfileSheet) -> Unit) {
    val look = LocalProfileLook.current(p.name)
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).combinedTap(onOpen) { menu = true }.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HeadView(look.head, 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(profileTitle(p, look.name), style = HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (p.isDefault) Badge("Default")
                    if (active) Badge("Active", ProfileColors.green)
                    if (p.isDistribution) Badge("Template", ProfileColors.purple)
                }
                Text(rowDetail(p), style = HQType.subheadline, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(22.dp))
        }
        HQMenu(menu, onDismissRequest = { menu = false }, title = p.name) {
            profileMenu(p, active, canWrite).forEach { (label, s) ->
                if (s is ProfileSheet.Delete) HQMenuDivider()
                HQMenuItem(label, profileIcon(s), destructive = s is ProfileSheet.Delete) { menu = false; onSheet(s) }
            }
        }
    }
}

/** The SF Symbol each profile verb carries upstream, drawn with its Material look-alike. */
private fun profileIcon(s: ProfileSheet): androidx.compose.ui.graphics.vector.ImageVector? = when (s) {
    is ProfileSheet.New -> androidx.compose.material.icons.Icons.Outlined.ContentCopy
    is ProfileSheet.Export -> androidx.compose.material.icons.Icons.Outlined.IosShare
    is ProfileSheet.Active -> androidx.compose.material.icons.Icons.Outlined.CheckCircle
    is ProfileSheet.Setup -> androidx.compose.material.icons.Icons.Outlined.Terminal
    is ProfileSheet.Rename -> androidx.compose.material.icons.Icons.Outlined.Edit
    is ProfileSheet.Description, is ProfileSheet.Soul -> androidx.compose.material.icons.Icons.Outlined.Description
    is ProfileSheet.Delete -> androidx.compose.material.icons.Icons.Outlined.Delete
    else -> null
}

/** The row menu and the detail page offer the same verbs (iOS: "the row ⋯/hold menu offers the same"). */
internal fun profileMenu(p: ProfileInfo, active: Boolean, canWrite: Boolean): List<Pair<String, ProfileSheet>> = buildList {
    if (canWrite) add("Duplicate…" to ProfileSheet.New(NewProfileSource.CLONE, p.name, "Duplicate Profile"))
    add("Export…" to ProfileSheet.Export(p.name))
    if (canWrite && !active) add("Make Active Profile" to ProfileSheet.Active(p.name))
    add("Set Up in a Terminal…" to ProfileSheet.Setup(p.name))
    if (canWrite) add((if (p.isDefault) "Name This Bot…" else "Rename Bot…") to ProfileSheet.Rename(p.name))
    if (canWrite && !p.isDefault) add("Delete Bot…" to ProfileSheet.Delete(p.name))
}

internal fun rowDetail(p: ProfileInfo): String = listOfNotNull(
    p.name, p.model ?: "No model", if (p.skillCount == 0) "No skills" else if (p.skillCount == 1) "1 skill" else "${p.skillCount} skills",
).joinToString(" · ")

@Composable
private fun Badge(text: String, color: androidx.compose.ui.graphics.Color = HQColors.label2) {
    Text(
        text, style = HQType.caption2.copy(fontWeight = FontWeight.SemiBold), color = color, maxLines = 1,
        modifier = Modifier.padding(start = 6.dp).clip(CircleShape).background(color.copy(alpha = 0.14f)).padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

// ---- The detail page ------------------------------------------------------------------------------------------------

@Composable
internal fun ProfileDetailPage(
    p: ProfileInfo, active: Boolean, canWrite: Boolean, busy: String?, hasChat: Boolean, notice: String?,
    onBack: () -> Unit, onSheet: (ProfileSheet) -> Unit, onOpenChat: () -> Unit,
) {
    val look = LocalProfileLook.current(p.name)
    val title = profileTitle(p, look.name)
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().background(ProfileColors.page)) {
        PageBar(onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    HeadView(look.head, 76.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(title, style = HQType.title2, color = HQColors.label, maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Text(p.name, style = HQType.footnote.copy(fontFamily = FontFamily.Monospace), color = HQColors.label2)
                        if (p.isDefault) Badge("Default")
                        if (active) Badge("Active", ProfileColors.green)
                        if (p.isDistribution) Badge("Template", ProfileColors.purple)
                    }
                    (notice ?: copied ?: busy)?.let { Spacer(Modifier.height(6.dp)); Text(it, style = HQType.footnote, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp)) }
                }
            }
            item {
                ProfileCard {
                    ActionRow("Open Chat", Icons.AutoMirrored.Rounded.Chat, ProfileColors.blue, enabled = hasChat, onClick = onOpenChat)
                }
            }
            item {
                ProfileCard(header = "Profile") {
                    FactRow("Model", p.model ?: "Not Set")
                    RowSeparator(false)
                    FactRow("Provider", p.provider ?: "Not Set")
                    RowSeparator(false)
                    FactRow("Skills", p.skillCount.toString())
                    RowSeparator(false)
                    FactRow("Keys", if (p.hasEnv) "Set" else "Not Set")
                    if (p.isDistribution) {
                        RowSeparator(false)
                        FactRow("Template", listOfNotNull(p.distributionName, p.distributionVersion?.let { "v$it" }).joinToString(" "))
                    }
                    if (p.hasAlias && !p.isDefault) {
                        RowSeparator(false)
                        FactRow("Command", p.name, mono = true)
                    }
                    if (p.path.isNotBlank()) {
                        RowSeparator(false)
                        FactRow("Folder", middleTruncate(p.path, 26), mono = true) { clipboard.setText(AnnotatedString(p.path)); copied = "Folder path copied." }
                    }
                }
            }
            item {
                ProfileCard(header = "Persona", footer = if (p.descriptionAuto && p.description.isNotBlank()) "Written by Hermes." else null) {
                    ActionRow("SOUL.md", Icons.Rounded.TextSnippet, ProfileColors.purple, onClick = { onSheet(ProfileSheet.Soul(p.name)) })
                    RowSeparator()
                    ActionRow("Description", Icons.AutoMirrored.Rounded.Notes, ProfileColors.teal, value = p.description.ifBlank { "None" }, enabled = canWrite,
                        onClick = { onSheet(ProfileSheet.Description(p.name)) })
                }
            }
            item {
                ProfileCard(header = "Manage") {
                    ActionRow("Duplicate…", Icons.Rounded.ContentCopy, ProfileColors.indigo, enabled = canWrite,
                        onClick = { onSheet(ProfileSheet.New(NewProfileSource.CLONE, p.name, "Duplicate Profile")) })
                    RowSeparator()
                    ActionRow("Export…", Icons.Rounded.FileUpload, ProfileColors.tileGreen, onClick = { onSheet(ProfileSheet.Export(p.name)) })
                    RowSeparator()
                    ActionRow(if (active) "Active Profile" else "Make Active Profile", Icons.Rounded.Star, ProfileColors.tileOrange,
                        enabled = canWrite && !active, chevron = !active, onClick = { onSheet(ProfileSheet.Active(p.name)) })
                    RowSeparator()
                    ActionRow("Set Up in a Terminal…", Icons.Rounded.Terminal, ProfileColors.grey, onClick = { onSheet(ProfileSheet.Setup(p.name)) })
                }
            }
            item {
                ProfileCard(footer = if (p.isDefault) "The default profile can’t be renamed or deleted. Its name here is a display name." else null) {
                    ActionRow(if (p.isDefault) "Name This Bot…" else "Rename Bot…", enabled = canWrite, onClick = { onSheet(ProfileSheet.Rename(p.name)) })
                    if (!p.isDefault) {
                        RowSeparator(false)
                        ActionRow("Delete Bot…", destructive = true, enabled = canWrite, onClick = { onSheet(ProfileSheet.Delete(p.name)) })
                    }
                }
            }
        }
    }
}
