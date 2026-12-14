package net.sitekings.hermeshq.ui.more

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.IndeterminateCheckBox
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.chat.ChatWorkspace
import net.sitekings.hermeshq.chat.attachments.MediaLoader
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.more.MoreWorkspaceApi
import net.sitekings.hermeshq.more.MoreWorkspaceRoot
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.attachments.MediaIntents
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap
import java.io.File

/** More › Files and More › Changes (spec 3x-morepages §11): one page kind, two lists over the same folder. */
enum class WorkspaceKind { FILES, CHANGES }

@Composable fun FilesScreen(model: AppModel, onBack: () -> Unit) = WorkspaceScreen(model, WorkspaceKind.FILES, onBack)
@Composable fun ChangesScreen(model: AppModel, onBack: () -> Unit) = WorkspaceScreen(model, WorkspaceKind.CHANGES, onBack)

/** What is pushed over the root list. */
private sealed class WsPage {
    data class Folder(val path: String) : WsPage()
    data class FileText(val path: String) : WsPage()
    data class Diff(val change: ChatWorkspace.Change) : WsPage()
    data class Choose(val path: String) : WsPage()
}

/** A project page's ⋯ › Files (upstream `ProjectSheets.files`): its folder, as the bot that holds it sees it. */
@Composable fun ProjectFilesScreen(model: AppModel, profile: String, folder: String, onBack: () -> Unit) =
    WorkspaceScreen(model, WorkspaceKind.FILES, onBack, fixedProfile = profile, fixedFolder = folder)

/** [fixedFolder] (with [fixedProfile]): a project's folder, shown with no bot picker or folder card. */
@Composable
fun WorkspaceScreen(model: AppModel, kind: WorkspaceKind, onBack: () -> Unit, fixedProfile: String? = null, fixedFolder: String? = null) {
    val title = if (kind == WorkspaceKind.FILES) "Files" else "Changes"
    val http = model.connection?.http
    if (http == null) {
        MorePage(title, onBack) { PageState("Not Connected", "$title shows once this gateway is connected.") }
        return
    }
    val context = LocalContext.current
    val roster by model.roster.collectAsState()
    val sessions by model.sessions.collectAsState()
    val bots = roster.bots.filter { !it.meta.hidden }.let { b -> b.filter { it.isDefault } + b.filter { !it.isDefault } }
    var profile by remember { mutableStateOf(fixedProfile ?: bots.firstOrNull()?.profile ?: "default") }
    val api = remember(http, profile) { MoreWorkspaceApi(http, profile) }
    val ws = remember(http, profile) { ChatWorkspace(http, profile) }
    val media = remember(http) { MediaLoader(http, File(context.cacheDir, "more-files")) }
    val account = http.account.key
    // The bot's newest chat with a folder stands in for "the chat last on screen" (upstream `MoreChatFolderRecord`).
    val lastChat = sessions.rows.filter { it.profile == profile && !it.archived && !it.cwd.isNullOrBlank() }.maxByOrNull { it.lastActive }
    var chosen by remember(profile) { mutableStateOf(MoreWorkspaceRoot.chosen(context, account, profile)) }
    var gatewayDefault by remember(profile) { mutableStateOf<String?>(null) }
    var home by remember { mutableStateOf<String?>(null) }
    var rootError by remember(profile) { mutableStateOf<String?>(null) }
    val stack = remember(profile) { mutableStateListOf<WsPage>() }
    LaunchedEffect(api) { if (home == null) home = api.home() }
    LaunchedEffect(api, chosen, lastChat?.cwd) {
        if (fixedFolder == null && MoreWorkspaceRoot.needsGatewayDefault(chosen, lastChat?.cwd) && gatewayDefault == null) {
            try { gatewayDefault = api.defaultCwd(); rootError = null } catch (e: CancellationException) { throw e } catch (e: Exception) { rootError = MoreWire.reason(e) }
        }
    }
    val root = fixedFolder?.let { MoreWorkspaceRoot.Root(it, MoreWorkspaceRoot.Source.CHOSEN) } ?: MoreWorkspaceRoot.resolve(chosen, lastChat?.cwd, gatewayDefault)
    BackHandler(enabled = stack.isNotEmpty()) { stack.removeAt(stack.lastIndex) }
    fun pop() { if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex) else onBack() }

    when (val top = stack.lastOrNull()) {
        is WsPage.FileText -> { FilePage(api, media, profile, top.path, home, ::pop); return }
        is WsPage.Diff -> { DiffPage(ws, root?.path ?: "/", top.change, ::pop); return }
        is WsPage.Choose -> {
            ChooseFolderPage(ws, top.path, home, onOpen = { stack[stack.lastIndex] = WsPage.Choose(it) }, onBack = ::pop) { picked ->
                MoreWorkspaceRoot.setChosen(context, picked, account, profile); chosen = MoreWorkspaceRoot.folder(picked)
                stack.clear()
            }
            return
        }
        else -> Unit
    }
    val folder = (stack.lastOrNull() as? WsPage.Folder)?.path ?: root?.path
    MorePage(if (folder != null && folder != root?.path) MoreWorkspaceRoot.name(folder) else title, ::pop) {
        when {
            root == null && rootError != null -> FailedState("Can’t Load $title", title, rootError!!) { rootError = null; gatewayDefault = null; chosen = MoreWorkspaceRoot.chosen(context, account, profile) }
            root == null -> PageState("Loading…", spinner = true)
            else -> {
                val header: @Composable () -> Unit = {
                    if (stack.isEmpty() && fixedFolder == null) {
                        if (bots.size > 1) BotPickerCard(model, bots.map { it.profile }, profile) { profile = it }
                        FolderCard(root.path, home, chosenSet = chosen != null,
                            onChoose = { stack.add(WsPage.Choose(MoreWorkspaceRoot.parent(root.path) ?: root.path)) },
                            onUseChat = { MoreWorkspaceRoot.setChosen(context, null, account, profile); chosen = null })
                        Text(MoreWorkspaceRoot.sourceLine(root.source, lastChat?.displayTitle), style = HQType.footnote, color = HQColors.label2,
                            modifier = Modifier.padding(start = 36.dp, end = 36.dp, top = 2.dp, bottom = 6.dp))
                    }
                }
                if (kind == WorkspaceKind.FILES) FolderList(ws, folder!!, root.source == MoreWorkspaceRoot.Source.CHAT, header,
                    openFolder = { stack.add(WsPage.Folder(it)) }, openFile = { stack.add(WsPage.FileText(it)) },
                    onChoose = { stack.add(WsPage.Choose(MoreWorkspaceRoot.parent(root.path) ?: root.path)) })
                else ChangeList(ws, root.path, header, openDiff = { stack.add(WsPage.Diff(it)) },
                    onChoose = { stack.add(WsPage.Choose(MoreWorkspaceRoot.parent(root.path) ?: root.path)) })
            }
        }
    }
}

/** "Bot  ·  Hermes ⇕": the bot whose folder the page shows (Files and Changes are per bot). */
@Composable
internal fun BotPickerCard(model: AppModel, profiles: List<String>, current: String, pick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val bot = model.botFor(current)
    Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surfaceContainer).tap { open = true }
            .padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            HeadView(bot?.let { Head.forBot(it) } ?: Head.default(current), 30.dp)
            Spacer(Modifier.width(14.dp))
            Text("Bot", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
            Text(model.ownerName(current), style = HQType.body, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Filled.UnfoldMore, null, tint = HQColors.label2, modifier = Modifier.size(20.dp))
        }
        HQMenu(open, { open = false }) {
            profiles.forEach { p -> HQMenuItem(model.ownerName(p), checked = p == current) { open = false; pick(p) } }
        }
    }
}

/** The folder card: blue folder, the name, the path in mono, and ⋯ (Choose Folder…, Use Chat’s Folder, Copy Path). */
@Composable
private fun FolderCard(path: String, home: String?, chosenSet: Boolean, onChoose: () -> Unit, onUseChat: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val clip = LocalClipboardManager.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(26.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
        .padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.Folder, null, tint = Color(0xFF3B8BF5), modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(14.dp))
        Text(MoreWorkspaceRoot.name(path), style = HQType.headline, color = HQColors.label, maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Text(MoreWorkspaceRoot.display(path, home), style = HQType.subheadline.copy(fontFamily = FontFamily.Monospace), color = HQColors.label2,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Box {
            Box(Modifier.size(44.dp).clip(CircleShape).tap { open = true }, Alignment.Center) { Icon(Icons.Filled.MoreHoriz, "Folder", tint = HQColors.label2) }
            HQMenu(open, { open = false }) {
                HQMenuItem("Choose Folder…", Icons.AutoMirrored.Filled.DriveFileMove) { open = false; onChoose() }
                if (chosenSet) HQMenuItem("Use Chat’s Folder", Icons.Filled.FolderOpen) { open = false; onUseChat() }
                HQMenuItem("Copy Path", Icons.Filled.ContentCopy) { open = false; clip.setText(AnnotatedString(path)) }
            }
        }
    }
}

private sealed class Load<out T> {
    data object Loading : Load<Nothing>()
    data class Ready<T>(val value: T) : Load<T>()
    data class Failed(val reason: String, val raw: String?) : Load<Nothing>()
}

@Composable
private fun FolderList(
    ws: ChatWorkspace, folder: String, chatFolder: Boolean, header: @Composable () -> Unit,
    openFolder: (String) -> Unit, openFile: (String) -> Unit, onChoose: () -> Unit,
) {
    var state by remember(ws, folder) { mutableStateOf<Load<List<ChatWorkspace.Entry>>>(Load.Loading) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(ws, folder, tick) {
        state = Load.Loading
        state = try { Load.Ready(MoreWorkspaceRoot.dedupedEntries(ws.list(folder))) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Load.Failed(MoreWire.reason(e), (e as? net.sitekings.hermeshq.net.GatewayError)?.let { if (it.code == "fs") it.message else null })
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
        item { header() }
        when (val s = state) {
            Load.Loading -> item { NoteRow("Loading…", spinner = true) }
            is Load.Failed -> item {
                if (s.raw != null) {
                    val w = MoreWorkspaceRoot.folderErrorText(s.raw, chatFolder)
                    PageState(w.title, w.body, Icons.Filled.WarningAmber, extra = { Spacer(Modifier.size(12.dp)); GlassTextButton("Choose Folder…", tint = HQColors.tint, onClick = onChoose) })
                } else FailedState("Can’t Load Files", "Files", s.reason) { tick++ }
            }
            is Load.Ready -> if (s.value.isEmpty()) item { PageState("Empty Folder", "Nothing is in this folder.", Icons.Filled.FolderOpen) }
            else item {
                MoreGroup {
                    s.value.forEachIndexed { i, e ->
                        if (i > 0) RowDivider(58)
                        EntryRow(e) { if (e.isDirectory) openFolder(e.path) else openFile(e.path) }
                    }
                }
            }
        }
    }
}

@Composable
private fun EntryRow(e: ChatWorkspace.Entry, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (e.isDirectory) Icons.Filled.Folder else Icons.AutoMirrored.Filled.InsertDriveFile, null,
            tint = if (e.isDirectory) Color(0xFF3B8BF5) else HQColors.label2, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Text(e.name, style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun ChangeList(ws: ChatWorkspace, root: String, header: @Composable () -> Unit, openDiff: (ChatWorkspace.Change) -> Unit, onChoose: () -> Unit) {
    var state by remember(ws, root) { mutableStateOf<Load<List<ChatWorkspace.Change>>>(Load.Loading) }
    var tick by remember { mutableStateOf(0) }
    // [git-root] An empty list from a folder that isn't a repository: say so, with Choose Folder…
    var notRepository by remember(ws, root) { mutableStateOf(false) }
    LaunchedEffect(ws, root, tick) {
        state = Load.Loading
        notRepository = false
        state = try {
            val changes = MoreWorkspaceRoot.dedupedChanges(ws.changes(root))
            if (changes.isEmpty()) notRepository = ws.isRepository(root) == false
            Load.Ready(changes)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            val raw = (e as? net.sitekings.hermeshq.net.GatewayError)?.let { listOfNotNull(it.message, it.body).joinToString(" ") }
            Load.Failed(MoreWire.reason(e), raw)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
        item { header() }
        when (val s = state) {
            Load.Loading -> item { NoteRow("Loading…", spinner = true) }
            is Load.Failed -> item {
                if (s.raw != null && MoreWorkspaceRoot.isNotGit(s.raw)) {
                    val w = MoreWorkspaceRoot.notGit
                    PageState(w.title, w.body, Icons.Filled.CreateNewFolder, extra = { Spacer(Modifier.size(12.dp)); GlassTextButton("Choose Folder…", tint = HQColors.tint, onClick = onChoose) })
                } else FailedState("Can’t Load Changes", "Changes", s.reason) { tick++ }
            }
            is Load.Ready -> if (s.value.isEmpty() && notRepository) item {
                val w = MoreWorkspaceRoot.notGit
                PageState(w.title, w.body, Icons.Filled.CreateNewFolder, extra = { Spacer(Modifier.size(12.dp)); GlassTextButton("Choose Folder…", tint = HQColors.tint, onClick = onChoose) })
            } else if (s.value.isEmpty()) item { PageState(MoreWorkspaceRoot.noChanges.title, MoreWorkspaceRoot.noChanges.body, Icons.Filled.Edit) }
            else item {
                MoreGroup {
                    s.value.forEachIndexed { i, c ->
                        if (i > 0) RowDivider(72)
                        ChangeRow(c) { openDiff(c) }
                    }
                }
            }
        }
    }
}

/** A changed file: orange pencil (changed), green + (new), red − (deleted); the path, "Changed · +15 −1". */
@Composable
private fun ChangeRow(c: ChatWorkspace.Change, onClick: () -> Unit) {
    val dark = LocalHQDark.current
    val letter = MoreWorkspaceRoot.statusLetter(c.status)
    Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp), Alignment.Center) {
            when (letter) {
                "A", "?" -> Icon(Icons.Filled.AddBox, null, tint = SysColors.green(dark), modifier = Modifier.size(30.dp))
                "D" -> Icon(Icons.Filled.IndeterminateCheckBox, null, tint = HQColors.red, modifier = Modifier.size(30.dp))
                "U" -> Icon(Icons.Filled.WarningAmber, null, tint = HQColors.orange, modifier = Modifier.size(28.dp))
                "R", "C" -> Icon(Icons.AutoMirrored.Filled.DriveFileMove, null, tint = HQColors.tint, modifier = Modifier.size(28.dp))
                else -> Box(Modifier.size(28.dp).clip(CircleShape).background(SysColors.named("orange", dark, Color.Unspecified)), Alignment.Center) {
                    Icon(Icons.Filled.Edit, null, tint = Color.Black.copy(alpha = 0.8f), modifier = Modifier.size(16.dp))
                }
            }
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(c.path, style = HQType.body, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(MoreWorkspaceRoot.changeLine(c), style = HQType.subheadline, color = HQColors.label2, maxLines = 1)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(22.dp))
    }
}

/** A file: text (with the 512 KB notice), a picture, or Open for anything else (through another app). */
@Composable
private fun FilePage(api: MoreWorkspaceApi, media: MediaLoader, profile: String, path: String, home: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = MoreWorkspaceRoot.name(path)
    val image = MoreWorkspaceRoot.isImage(name)
    val asText = !image && MoreWorkspaceRoot.opening(name) == MoreWorkspaceRoot.Opening.TEXT
    var text by remember(path) { mutableStateOf<Load<MoreWorkspaceApi.Text>>(Load.Loading) }
    var picture by remember(path) { mutableStateOf<Load<Bitmap>>(Load.Loading) }
    var opening by remember { mutableStateOf(false) }
    var openError by remember { mutableStateOf<String?>(null) }
    val clip = LocalClipboardManager.current
    fun openElsewhere() {
        if (opening) return
        opening = true; openError = null
        scope.launch {
            try { media.namedFile(profile, path, null, name).let { MediaIntents.open(context, it, name) } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { openError = MoreWire.reason(e) }
            opening = false
        }
    }
    LaunchedEffect(path) {
        if (asText) text = try { Load.Ready(api.readText(path)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Load.Failed(MoreWire.reason(e), null) }
        if (image) picture = try { Load.Ready(media.image(profile, path, null, 1600)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Load.Failed(MoreWire.reason(e), null) }
    }
    BackHandler(onBack = onBack)
    MorePage(name, onBack, actions = {
        GlassCircleButton(Icons.Filled.ContentCopy, "Copy Path") { clip.setText(AnnotatedString(path)) }
        GlassCircleButton(Icons.AutoMirrored.Filled.OpenInNew, "Open In…") { openElsewhere() }
    }) {
        Text(MoreWorkspaceRoot.display(path, home), style = HQType.footnote.copy(fontFamily = FontFamily.Monospace), color = HQColors.label2,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        openError?.let { Text(it, style = HQType.footnote, color = HQColors.red, modifier = Modifier.padding(horizontal = 20.dp)) }
        when {
            image -> when (val p = picture) {
                Load.Loading -> PageState("Loading…", spinner = true)
                is Load.Failed -> FailedState("Can’t Open This Picture", "Files", p.reason) { openElsewhere() }
                is Load.Ready -> Image(p.value.asImageBitmap(), name, Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.FillWidth)
            }
            asText -> when (val t = text) {
                Load.Loading -> PageState("Loading…", spinner = true)
                is Load.Failed -> FailedState("Can’t Open This File", "Files", t.reason) { openElsewhere() }
                is Load.Ready -> if (t.value.binary) PageState("Not a Text File", "Open it in another app to see it.", Icons.AutoMirrored.Filled.InsertDriveFile,
                    extra = { Spacer(Modifier.size(12.dp)); GlassTextButton("Open In…", tint = HQColors.tint) { openElsewhere() } })
                else CodeLines(t.value.text.lines(), notice = if (t.value.truncated) MoreWorkspaceRoot.truncatedNotice(t.value.byteSize) else null)
            }
            else -> PageState(name, "Open it in another app on this phone.", Icons.AutoMirrored.Filled.InsertDriveFile, spinner = opening,
                extra = { Spacer(Modifier.size(12.dp)); GlassTextButton("Open In…", tint = HQColors.tint) { openElsewhere() } })
        }
    }
}

/** Monospaced lines in one horizontal scroll; diff lines tinted (added green, removed red, hunks blue). */
@Composable
private fun CodeLines(lines: List<String>, notice: String? = null, diff: Boolean = false) {
    val dark = LocalHQDark.current
    val green = SysColors.green(dark)
    val h = rememberScrollState()
    LazyColumn(Modifier.fillMaxSize().horizontalScroll(h), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = TabBarClearance)) {
        notice?.let { n -> item { Text(n, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(bottom = 8.dp)) } }
        items(lines) { line ->
            val (bg, ink) = when {
                !diff -> Color.Transparent to HQColors.label
                line.startsWith("+++") || line.startsWith("---") -> Color.Transparent to HQColors.label2
                line.startsWith("+") -> green.copy(alpha = 0.16f) to HQColors.label
                line.startsWith("-") -> HQColors.red.copy(alpha = 0.14f) to HQColors.label
                line.startsWith("@@") -> HQColors.tint.copy(alpha = 0.12f) to HQColors.tint
                else -> Color.Transparent to HQColors.label
            }
            Text(line.ifEmpty { " " }, style = HQType.footnote.copy(fontFamily = FontFamily.Monospace), color = ink, softWrap = false,
                modifier = Modifier.background(bg).padding(vertical = 1.dp))
        }
    }
}

@Composable
private fun DiffPage(ws: ChatWorkspace, root: String, change: ChatWorkspace.Change, onBack: () -> Unit) {
    var state by remember(change) { mutableStateOf<Load<String>>(Load.Loading) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(change, tick) {
        state = try { Load.Ready(ws.diff(root, change)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Load.Failed(MoreWire.reason(e), null) }
    }
    BackHandler(onBack = onBack)
    MorePage(MoreWorkspaceRoot.name(change.path), onBack, actions = { GlassCircleButton(Icons.Filled.Refresh, "Reload") { tick++ } }) {
        Text("${change.path} · ${MoreWorkspaceRoot.changeLine(change)}", style = HQType.footnote, color = HQColors.label2,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        when (val s = state) {
            Load.Loading -> PageState("Loading…", spinner = true)
            is Load.Failed -> FailedState("Can’t Load This Change", "Changes", s.reason) { tick++ }
            is Load.Ready -> if (s.value.isBlank()) PageState("No Lines to Show", "This change has no text lines (a binary file or a rename).")
            else CodeLines(s.value.lines(), diff = true)
        }
    }
}

/** Choose Folder…: folders only, starting at the root's parent; "Use This Folder" in the bar. */
@Composable
private fun ChooseFolderPage(ws: ChatWorkspace, path: String, home: String?, onOpen: (String) -> Unit, onBack: () -> Unit, onPick: (String) -> Unit) {
    var state by remember(path) { mutableStateOf<Load<List<ChatWorkspace.Entry>>>(Load.Loading) }
    LaunchedEffect(path) {
        state = try { Load.Ready(MoreWorkspaceRoot.dedupedEntries(ws.list(path)).filter { it.isDirectory }) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Load.Failed(MoreWire.reason(e), (e as? net.sitekings.hermeshq.net.GatewayError)?.let { if (it.code == "fs") it.message else null })
        }
    }
    BackHandler(onBack = onBack)
    MorePage("Choose Folder", onBack, actions = { GlassTextButton("Use This Folder", bold = true, tint = HQColors.tint) { onPick(path) } }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            item {
                Text(MoreWorkspaceRoot.display(path, home), style = HQType.subheadline.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium),
                    color = HQColors.label2, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp))
            }
            MoreWorkspaceRoot.parent(path)?.let { up -> item { MoreGroup { EntryRow(ChatWorkspace.Entry("..", up, true)) { onOpen(up) } } } }
            when (val s = state) {
                Load.Loading -> item { NoteRow("Loading…", spinner = true) }
                is Load.Failed -> item {
                    val w = s.raw?.let { MoreWorkspaceRoot.folderErrorText(it, false) }
                    if (w != null) PageState(w.title, w.body, Icons.Filled.WarningAmber) else PageState("Can’t Load This Folder", s.reason, Icons.Filled.WarningAmber)
                }
                is Load.Ready -> if (s.value.isEmpty()) item { NoteRow("No folders inside.") }
                else item { MoreGroup { s.value.forEachIndexed { i, e -> if (i > 0) RowDivider(58); EntryRow(e) { onOpen(e.path) } } } }
            }
        }
    }
}

