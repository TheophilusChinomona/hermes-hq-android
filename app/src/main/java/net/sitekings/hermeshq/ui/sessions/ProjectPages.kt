package net.sitekings.hermeshq.ui.sessions

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.pages.jobs.JobModelProvider
import net.sitekings.hermeshq.sessions.PrRepo
import net.sitekings.hermeshq.sessions.ProjectAutoDone
import net.sitekings.hermeshq.sessions.ProjectColors
import net.sitekings.hermeshq.sessions.ProjectLook
import net.sitekings.hermeshq.sessions.ProjectNewChat
import net.sitekings.hermeshq.sessions.ProjectNotify
import net.sitekings.hermeshq.sessions.SessionProjects
import net.sitekings.hermeshq.sessions.SessionsCenter
import net.sitekings.hermeshq.settings.ActionRow
import net.sitekings.hermeshq.settings.ChoiceDialog
import net.sitekings.hermeshq.settings.FieldRow
import net.sitekings.hermeshq.settings.Haptics
import net.sitekings.hermeshq.settings.InfoRow
import net.sitekings.hermeshq.settings.NavRow
import net.sitekings.hermeshq.settings.PageNote
import net.sitekings.hermeshq.settings.SettingsPage
import net.sitekings.hermeshq.settings.SwitchRow
import net.sitekings.hermeshq.settings.card
import net.sitekings.hermeshq.settings.group
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

/** A project page's own pages, opened from its ⋯ (upstream `ProjectSheets`). */
internal sealed class ProjectSheet {
    abstract val key: String
    data class Settings(override val key: String) : ProjectSheet()
    data class Look(override val key: String) : ProjectSheet()
    data class Repository(override val key: String, val fromSettings: Boolean = false) : ProjectSheet()
    data class Files(override val key: String, val profile: String) : ProjectSheet()
}

/**
 * ⋯ › Project Settings… (upstream `ProjectSettingsPage`): titled with the project's name, every change kept at once.
 * Look (Icon & Color), Chats (Move Quiet Chats to Done), Coding (Coding Project, Repository), Notifications and New
 * Chats (Model, Reasoning); Home keeps Done and Notifications.
 */
@Composable
internal fun ProjectSettingsScreen(
    model: AppModel, center: SessionsCenter, key: String, name: String, bot: Pair<String, String>?,
    onBack: () -> Unit, onLook: () -> Unit, onRepository: () -> Unit,
) {
    val settings by center.settings.collectAsState()
    val repos by center.repos.collectAsState()
    val home = key == SessionProjects.homeKey
    val coding = settings.coding(key)
    var picking by remember { mutableStateOf<String?>(null) }
    var providers by remember { mutableStateOf<List<JobModelProvider>>(emptyList()) }
    var modelsLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(bot?.first) {
        if (home || bot == null) { modelsLoaded = true; return@LaunchedEffect }
        val http = model.connection?.http
        providers = try {
            http?.let { JobModelProvider.list(it.json("GET", "/api/model/options", listOf("explicit_only" to "1") + if (bot.first == "default") emptyList() else listOf("profile" to bot.first))) }.orEmpty()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
        modelsLoaded = true
    }
    LaunchedEffect(coding) { if (coding && repos.list == null && !repos.unsupported) center.loadRepos() }
    BackHandler(onBack = onBack)
    val autoDone = settings.autoDone(key)
    val newChat = settings.newChat(key)
    SettingsPage(name, onBack) {
        if (!home) group(header = "Look") {
            val look = settings.look(key)
            NavRow("Icon & Color", value = look.summary, onClick = onLook)
        }
        group(header = "Chats", footer = "Only on this page. Nothing is archived.") {
            NavRow("Move Quiet Chats to Done", value = ProjectAutoDone.title(autoDone.days)) { picking = "autoDone" }
        }
        if (!home) group(header = "Coding", footer = "Shows pull request status, checks, and diff size on this project’s chats.") {
            SwitchRow("Coding Project", coding) { center.setCodingProject(key, it) }
            if (coding && repos.available) {
                val repo = repos.forProject(key)
                val needsLink = repo == null && key in repos.autoLinkFailed
                NavRow("Repository", value = repo?.let { PrRepo.folderName(it.path) } ?: "Not Linked",
                    valueColor = if (needsLink) HQColors.orange else null, onClick = onRepository)
            }
        }
        group(header = "Notifications", footer = "Approval requests and questions always notify you. New chats are included once this phone has seen them.") {
            NavRow("Notifications", value = settings.notify(key).title) { picking = "notify" }
        }
        if (!home) {
            val start = "New chats you start in this project use these."
            val footer = when {
                bot == null -> start
                modelsLoaded && providers.isEmpty() -> "$start ${bot.second}’s models couldn’t be listed."
                else -> "$start The models are ${bot.second}’s."
            }
            group(header = "New Chats", footer = footer) {
                NavRow("Model", value = newChat.model?.let { net.sitekings.hermeshq.chat.ModelNames.displayName(it) } ?: "Bot’s Default") { picking = "model" }
                NavRow("Reasoning", value = newChat.reasoning?.let(ProjectNewChat::reasoningTitle) ?: "Bot’s Default") { picking = "reasoning" }
            }
        }
    }
    val context = LocalContext.current
    fun done() { Haptics.selection(context); picking = null }
    when (picking) {
        "autoDone" -> ChoiceDialog(
            "Move Quiet Chats to Done", listOf("0" to ProjectAutoDone.title(null)) + ProjectAutoDone.DAY_CHOICES.map { "$it" to ProjectAutoDone.title(it) },
            (autoDone.days ?: 0).toString(), onPick = { center.setAutoDone(key, autoDone.copy(days = it.toInt().takeIf { d -> d > 0 })); done() },
            onDismiss = { picking = null },
        )
        "notify" -> ChoiceDialog(
            "Notifications", ProjectNotify.entries.map { it.raw to it.title }, settings.notify(key).raw,
            onPick = { center.setNotify(key, ProjectNotify.of(it)); done() }, onDismiss = { picking = null },
        )
        "model" -> {
            val tag = { p: String?, m: String? -> if (m == null) "" else (p ?: "") + "\u001F" + m }
            val options = listOf("" to "Bot’s Default") +
                (newChat.model?.takeIf { m -> providers.none { it.slug == newChat.provider && m in it.models } }?.let { listOf(tag(newChat.provider, it) to it) } ?: emptyList()) +
                providers.flatMap { p -> p.models.map { m -> tag(p.slug, m) to net.sitekings.hermeshq.chat.ModelNames.displayName(m) } }
            val lines = providers.flatMap { p -> p.models.map { m -> tag(p.slug, m) to p.name } }.toMap()
            ChoiceDialog("Model", options, tag(newChat.provider, newChat.model), lines, onPick = { t ->
                val parts = t.split("\u001F")
                center.setNewChat(key, if (parts.size != 2) newChat.copy(provider = null, model = null) else newChat.copy(provider = parts[0].ifEmpty { null }, model = parts[1]))
                done()
            }, onDismiss = { picking = null })
        }
        "reasoning" -> ChoiceDialog(
            "Reasoning", listOf("" to "Bot’s Default") + ProjectNewChat.REASONING.map { it to ProjectNewChat.reasoningTitle(it) }, newChat.reasoning ?: "",
            onPick = { center.setNewChat(key, newChat.copy(reasoning = it.ifEmpty { null })); done() }, onDismiss = { picking = null },
        )
    }
}

/** Icon & Color (upstream `StoreProjectLookPickerView`): an emoji or none, and a colour or the project's own tint. */
@Composable
internal fun ProjectLookScreen(center: SessionsCenter, key: String, name: String, onBack: () -> Unit) {
    val settings by center.settings.collectAsState()
    val look = settings.look(key)
    val context = LocalContext.current
    BackHandler(onBack = onBack)
    SettingsPage("Icon & Color", onBack) {
        card {
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                ProjectTile(key, false, 56.dp, look.color, name = name, emoji = look.emoji)
                Text(look.summary, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(top = 8.dp))
            }
        }
        card(header = "Emoji") {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf<String?>(null) + ProjectLook.EMOJIS).chunked(6).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        row.forEach { e ->
                            val on = look.emoji == e && (e != null || look.symbol == null)
                            Box(
                                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(if (on) HQColors.fill3 else Color.Transparent)
                                    .border(2.dp, if (on) HQColors.tint else Color.Transparent, RoundedCornerShape(12.dp))
                                    .tap { Haptics.selection(context); center.setLook(key, look.copy(emoji = e, symbol = null)) }
                                    .semantics { contentDescription = e ?: "No Emoji"; selected = on },
                                Alignment.Center,
                            ) { Text(e ?: "—", style = HQType.title3, color = HQColors.label2) }
                        }
                        repeat(6 - row.size) { Spacer(Modifier.size(44.dp)) }
                    }
                }
            }
        }
        card(header = "Color", footer = "Without a colour, the project keeps its own quiet tint.") {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                (listOf<Int?>(null) + ProjectColors.names.indices).chunked(7).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        row.forEach { c ->
                            val on = look.color == c
                            val fill = c?.let { ProjectColors.rgb(it) }?.let { (r, g, b) -> Color(r.toFloat(), g.toFloat(), b.toFloat()) } ?: HQColors.fill3
                            Box(
                                Modifier.size(38.dp).clip(CircleShape).border(2.5.dp, if (on) HQColors.tint else Color.Transparent, CircleShape)
                                    .padding(4.dp).clip(CircleShape).background(fill)
                                    .tap { Haptics.selection(context); center.setLook(key, look.copy(color = c)) }
                                    .semantics { contentDescription = c?.let { ProjectColors.names[it] } ?: "Default"; selected = on },
                            )
                        }
                        repeat(7 - row.size) { Spacer(Modifier.size(38.dp)) }
                    }
                }
            }
        }
    }
}

/**
 * ⋯ › Repository… (upstream `ProjectRepositoryPage`): the git folder on the computer running Hermes that the project's
 * chats work in, and the public GitHub repository it shows as. Link Repository / Update Link, and Unlink.
 */
@Composable
internal fun ProjectRepositoryScreen(center: SessionsCenter, key: String, folders: List<String>, onBack: () -> Unit) {
    val repos by center.repos.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val linked = repos.forProject(key)
    var loaded by remember { mutableStateOf(repos.list != null) }
    var folder by remember { mutableStateOf(linked?.path ?: key.takeIf { it.startsWith("/") || it.startsWith("~/") } ?: "") }
    var publicRepo by remember { mutableStateOf(linked?.publicRepo ?: "") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        center.loadRepos()
        loaded = true
        center.repos.value.forProject(key)?.let { folder = it.path; publicRepo = it.publicRepo ?: "" }
    }
    BackHandler(onBack = onBack)
    val changed = linked == null || folder.trim() != linked.path || publicRepo.trim() != (linked.publicRepo ?: "")
    val known = (folders + (repos.list?.map { it.path } ?: emptyList())).distinct().filter { it.isNotBlank() }
    fun link() {
        val owner = publicRepo.trim().takeIf { it.isNotEmpty() }?.let { PrRepo.ownerRepo(it) ?: run { error = "Write the public repository as owner/repo."; return } }
        busy = true; error = null
        scope.launch {
            try {
                val repo = center.linkRepo(key, folder, owner)
                publicRepo = repo.publicRepo ?: ""
                Haptics.success(context)
                status = "Linked to ${PrRepo.folderName(repo.path)} (${repo.main}). Checking pull requests…"
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                Haptics.error(context)
                error = (e as? GatewayError)?.message?.takeIf { e.code == SessionsCenter.REPO_NOT_GIT || e.code == "invalid_public_repo" }
                    ?: "Couldn’t link the repository. Check the folder and try again."
            }
            busy = false
        }
    }
    SettingsPage("Repository", onBack) {
        if (repos.failed && repos.list == null) item {
            PageNote("Couldn’t load linked repositories from the gateway.", color = HQColors.red)
            Text("Retry", style = HQType.body, color = HQColors.tint, modifier = Modifier.padding(horizontal = 32.dp).tap { scope.launch { center.loadRepos() } })
        }
        if (repos.unsupported) item { PageNote("This gateway doesn’t keep linked repositories. Update the HQ add-on on the computer running Hermes.") }
        group(header = "Folder", footer = "The git repository on the computer running Hermes that this project’s chats work in. Each chat’s mark is read from the branches it made there.") {
            FieldRow(folder, { folder = it; status = null }, "/Users/you/Projects/app", label = "Folder")
            status?.let { Text(it, style = HQType.footnote, color = net.sitekings.hermeshq.ui.more.SysColors.green(net.sitekings.hermeshq.ui.LocalHQDark.current), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
            known.forEach { path ->
                NavRow(PrRepo.folderName(path), help = path, value = if (path == folder.trim()) "✓" else null, chevron = false) { folder = path; status = null }
            }
        }
        group(header = "Public Repository") {
            FieldRow(publicRepo, { publicRepo = it }, "owner/repo or a GitHub link")
            NavRow("The Folder’s Own", help = "Whatever GitHub repository its origin is", value = if (publicRepo.isBlank()) "✓" else null, chevron = false) { publicRepo = "" }
        }
        if (linked != null) group(header = "Linked") {
            InfoRow("Main Branch", linked.main)
            linked.publicRepo?.let { InfoRow(if (linked.mirror) "Publishes To" else "On GitHub", it) }
        }
        error?.let { item { PageNote(it, color = HQColors.red) } }
        group {
            ActionRow(if (linked == null) "Link Repository" else "Update Link",
                enabled = !busy && folder.isNotBlank() && changed && (linked != null || loaded) && !repos.unsupported) { link() }
            if (linked != null) ActionRow("Unlink", destructive = true, enabled = !busy) {
                busy = true; error = null
                scope.launch {
                    try { center.unlinkRepo(key); status = null; Haptics.success(context) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        Haptics.error(context); error = "Couldn’t unlink the repository. Try again."
                    }
                    busy = false
                }
            }
        }
    }
}
