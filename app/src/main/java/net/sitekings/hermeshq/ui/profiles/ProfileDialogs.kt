package net.sitekings.hermeshq.ui.profiles
import net.sitekings.hermeshq.ui.kit.HQSheet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.profiles.CreateMode
import net.sitekings.hermeshq.profiles.CreateRequest
import net.sitekings.hermeshq.profiles.DeleteResult
import net.sitekings.hermeshq.profiles.DescribeResult
import net.sitekings.hermeshq.profiles.ProfileInfo
import net.sitekings.hermeshq.profiles.ProfileNames
import net.sitekings.hermeshq.profiles.ProfilesApi
import net.sitekings.hermeshq.profiles.UnfinishedDelete
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSwitch
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

/** A profile's display name: a set display name or bot title, else the id in words (`default` reads Hermes). */
fun profileTitle(p: ProfileInfo, rosterName: String? = null): String =
    rosterName ?: p.botTitle.takeIf { it.isNotBlank() } ?: p.displayName.takeIf { it.isNotBlank() }
        ?: net.sitekings.hermeshq.model.RosterRules.readableProfile(p.name)

// ---- New Profile --------------------------------------------------------------------------------------------------

/** What New Profile starts from. TEMPLATE clones a distribution profile's config, skills and SOUL.md. */
enum class NewProfileSource(val label: String) { BLANK("Blank"), CLONE("Clone"), CLONE_ALL("Clone All"), TEMPLATE("Template") }

/** The New Profile form's typed state (kept by the sheet; screenshots seed it). */
class NewProfileDraft(source: NewProfileSource = NewProfileSource.CLONE, from: String? = "default") {
    var source by mutableStateOf(source)
    var from by mutableStateOf(from)
    var name by mutableStateOf("")
    var soul by mutableStateOf("")
    var description by mutableStateOf("")
    var bundledSkills by mutableStateOf(true)

    fun request(id: String): CreateRequest = CreateRequest(
        name = id,
        mode = when (source) {
            NewProfileSource.BLANK -> CreateMode.BLANK
            NewProfileSource.CLONE, NewProfileSource.TEMPLATE -> CreateMode.CLONE_CONFIG
            NewProfileSource.CLONE_ALL -> CreateMode.CLONE_ALL
        },
        source = if (source == NewProfileSource.BLANK) null else from,
        soul = soul.takeIf { it.isNotBlank() },
        description = description.takeIf { it.isNotBlank() },
        noSkills = source == NewProfileSource.BLANK && !bundledSkills,
    )
}

/**
 * New Profile (Desktop CreateProfileDialog + the API's clone-all): blank, clone settings, clone everything or a
 * template, a name checked exactly as the gateway checks it, an optional SOUL.md and description.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewProfileSheet(
    profiles: List<ProfileInfo>,
    taken: Set<String>,
    onCreate: suspend (CreateRequest) -> Result<String>?,
    onCreated: (String) -> Unit,
    onDismiss: () -> Unit,
    initialSource: NewProfileSource = NewProfileSource.CLONE,
    initialFrom: String? = "default",
    title: String = "New Profile",
) {
    val draft = remember { NewProfileDraft(initialSource, initialFrom) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    HQSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = sheet, containerColor = ProfileColors.page) {
        NewProfileContent(draft, profiles, taken, busy, error, title, onCancel = { if (!busy) onDismiss() }) { id ->
            busy = true; error = null
            scope.launch {
                val r = onCreate(draft.request(id))
                busy = false
                r?.onSuccess { onCreated(it); onDismiss() }?.onFailure { error = ProfilesApi.reason(it) }
            }
        }
    }
}

@Composable
internal fun NewProfileContent(
    draft: NewProfileDraft, profiles: List<ProfileInfo>, taken: Set<String>, busy: Boolean, error: String?, title: String,
    onCancel: () -> Unit, onSubmit: (String) -> Unit,
) {
    val check = ProfileNames.check(draft.name, taken)
    val templates = profiles.filter { it.isDistribution }
    val sourceOk = draft.source == NewProfileSource.BLANK || profiles.any { it.name == draft.from } &&
        (draft.source != NewProfileSource.TEMPLATE || templates.any { it.name == draft.from })
    Column(Modifier.fillMaxWidth().fillMaxSize().imePadding()) {
        SheetBar(title, if (busy) "Creating…" else "Create", !busy && check is ProfileNames.Check.Ok && sourceOk, onCancel) {
            (check as? ProfileNames.Check.Ok)?.let { onSubmit(it.id) }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(
                "Profiles are independent Hermes environments: separate config, skills, and SOUL.md.",
                style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp),
            )
            Spacer(Modifier.height(8.dp))
            Segmented(NewProfileSource.entries.map { it.label }, draft.source.ordinal) { i ->
                draft.source = NewProfileSource.entries[i]
                if (draft.source == NewProfileSource.TEMPLATE && templates.none { it.name == draft.from }) draft.from = templates.firstOrNull()?.name
                if (draft.source != NewProfileSource.TEMPLATE && draft.source != NewProfileSource.BLANK && profiles.none { it.name == draft.from }) draft.from = "default"
            }
            val (hint, hintColor) = when (check) {
                is ProfileNames.Check.Invalid -> ProfileNames.HINT to HQColors.red
                ProfileNames.Check.Taken -> "A profile named “${ProfileNames.normalize(draft.name)}” already exists." to HQColors.red
                else -> ProfileNames.HINT to null
            }
            ProfileCard(header = "Name", footer = hint, footerColor = hintColor) {
                FieldRow(draft.name, { draft.name = ProfileNames.sanitize(it) }, "my-agent", mono = true, error = check is ProfileNames.Check.Invalid, enabled = !busy, plainKeyboard = true)
            }
            when (draft.source) {
                NewProfileSource.BLANK -> ProfileCard(footer = "A fresh profile. Bundled skills are Hermes’ own starter skills.") {
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Bundled Skills", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                        HQSwitch(draft.bundledSkills) { draft.bundledSkills = it }
                    }
                }
                NewProfileSource.TEMPLATE -> ProfileCard(
                    header = "Template",
                    footer = if (templates.isEmpty()) "No templates are installed on your gateway. Install one on its computer with “hermes profile install <git-url>”, then it shows here."
                    else "Copies the template’s config, skills, and SOUL.md.",
                ) {
                    templates.forEachIndexed { i, p ->
                        if (i > 0) RowSeparator()
                        SourceRow(p, listOfNotNull(p.distributionName, p.distributionVersion?.let { "v$it" }).joinToString(" "), draft.from == p.name) { draft.from = p.name }
                    }
                }
                else -> ProfileCard(
                    header = "Clone From",
                    footer = if (draft.source == NewProfileSource.CLONE) "Copies config, skills, and SOUL.md from the selected source profile."
                    else "Copies everything the source holds: config, skills, SOUL.md, memory and sessions. Messaging channels stay with the source.",
                ) {
                    profiles.forEachIndexed { i, p ->
                        if (i > 0) RowSeparator()
                        SourceRow(p, p.name, draft.from == p.name) { draft.from = p.name }
                    }
                }
            }
            ProfileCard(header = "SOUL.md (optional)") {
                FieldRow(
                    draft.soul, { draft.soul = it }, minLines = 4, mono = true, enabled = !busy,
                    placeholder = "The system prompt / persona for this profile.\nLeave blank to keep the ${if (draft.source == NewProfileSource.BLANK) "empty" else "cloned"} default.",
                )
            }
            ProfileCard(header = "Description (optional)", footer = "What this bot is for. Kanban uses it to route work.") {
                FieldRow(draft.description, { draft.description = it }, "What should this bot help with?", minLines = 2, enabled = !busy)
            }
            error?.let { ErrorText(it) }
        }
    }
}

@Composable
private fun SourceRow(p: ProfileInfo, detail: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).tap(onClick = onClick).padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        HeadView(Head.default(p.name), 29.dp)
        Spacer(Modifier.width(15.dp))
        Column(Modifier.weight(1f)) {
            Text(profileTitle(p), style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, style = HQType.footnote, color = HQColors.label2, maxLines = 1)
        }
        if (selected) Icon(Icons.Rounded.Check, "Selected", tint = HQColors.tint)
    }
}

// ---- Rename -------------------------------------------------------------------------------------------------------

/**
 * Rename (Desktop RenameProfileDialog, iOS "Rename Bot"): the new id checked as typed; the default profile takes a
 * display name instead (its id stays `default`).
 */
@Composable
fun RenameProfileDialog(
    profile: ProfileInfo, taken: Set<String>,
    onRename: suspend (String) -> Result<String>?, onRenamed: (String) -> Unit, onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(if (profile.isDefault) profile.displayName else profile.name) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    HQAlert(
        title = if (profile.isDefault) "Name This Bot" else "Rename Bot", message = null, onDismiss = onDismiss, dismissible = !busy,
        buttons = renameButtons(profile, name, taken, busy, onDismiss) { value ->
            busy = true; error = null
            scope.launch {
                val r = onRename(value)
                busy = false
                r?.onSuccess { onRenamed(it); onDismiss() }?.onFailure { error = ProfilesApi.reason(it) }
            }
        },
    ) { RenameBody(profile, name, taken, error) { name = it } }
}

internal fun renameButtons(profile: ProfileInfo, name: String, taken: Set<String>, busy: Boolean, onDismiss: () -> Unit, send: (String) -> Unit): List<AlertButton> {
    val ok = if (profile.isDefault) name.isNotBlank() && name.trim() != profile.displayName
    else ProfileNames.check(name, taken - profile.name, current = profile.name) is ProfileNames.Check.Ok
    return listOf(
        AlertButton("Cancel", enabled = !busy, onClick = onDismiss),
        AlertButton(if (busy) "Renaming…" else "Rename", bold = true, enabled = ok && !busy) { send(name.trim()) },
    )
}

@Composable
internal fun RenameBody(profile: ProfileInfo, name: String, taken: Set<String>, error: String?, onChange: (String) -> Unit) {
    val check = if (profile.isDefault) null else ProfileNames.check(name, taken - profile.name, current = profile.name)
    val text = when {
        profile.isDefault -> "Sets a display name shown across the app. The internal profile ID stays “default”."
        check == ProfileNames.Check.Taken -> ProfileNames.TAKEN
        else -> ProfileNames.HINT + " Renaming moves the profile’s folder and its command."
    }
    Text(
        text, style = HQType.footnote, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        color = if (check is ProfileNames.Check.Invalid || check == ProfileNames.Check.Taken) HQColors.red else HQColors.label,
    )
    Spacer(Modifier.height(10.dp))
    AlertField(
        name, { onChange(if (profile.isDefault) it else ProfileNames.sanitize(it)) },
        if (profile.isDefault) "Display name" else profile.name, error = check is ProfileNames.Check.Invalid, mono = !profile.isDefault,
    )
    error?.let { Spacer(Modifier.height(8.dp)); Text(it, style = HQType.footnote, color = HQColors.red) }
}

// ---- Delete -------------------------------------------------------------------------------------------------------

/**
 * Delete (the CLI's "Type '<name>' to confirm", the Desktop's delete copy): the profile's folder goes with its chats,
 * memory and skills. Never offered for the default profile. Earlier deletes that didn't finish are listed with the
 * gateway's own remedy.
 */
@Composable
fun DeleteProfileDialog(
    profile: ProfileInfo, unfinished: List<UnfinishedDelete>, displayName: String,
    onDelete: suspend () -> Result<DeleteResult>?, onDeleted: (DeleteResult) -> Unit, onDismiss: () -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    if (profile.isDefault) {
        HQAlert("Can’t Delete", "The default profile can’t be renamed or deleted.", onDismiss, buttons = listOf(AlertButton("OK", bold = true, onClick = onDismiss)))
        return
    }
    HQAlert(
        title = "Delete “$displayName”?", message = deleteMessage(displayName), onDismiss = onDismiss, dismissible = !busy,
        buttons = listOf(
            AlertButton("Cancel", enabled = !busy, onClick = onDismiss),
            AlertButton(if (busy) "Deleting…" else "Delete Bot", bold = true, destructive = true, enabled = typed == profile.name && !busy) {
                busy = true; error = null
                scope.launch {
                    val r = onDelete()
                    busy = false
                    r?.onSuccess { onDeleted(it); onDismiss() }?.onFailure { error = ProfilesApi.reason(it) }
                }
            },
        ),
    ) { DeleteBody(profile, unfinished, typed, error) { typed = it } }
}

internal fun deleteMessage(name: String) = "$name’s memory, skills, settings and chats are deleted from your gateway. This can’t be undone."

@Composable
internal fun DeleteBody(profile: ProfileInfo, unfinished: List<UnfinishedDelete>, typed: String, error: String?, onType: (String) -> Unit) {
    if (profile.path.isNotBlank()) {
        Text(middleTruncate(profile.path, 40), style = HQType.caption1.copy(fontFamily = FontFamily.Monospace), color = HQColors.label2)
        Spacer(Modifier.height(8.dp))
    }
    Text("Type “${profile.name}” to confirm.", style = HQType.footnote, color = HQColors.label)
    Spacer(Modifier.height(8.dp))
    AlertField(typed, { onType(it.trim()) }, profile.name, mono = true)
    if (unfinished.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        Text("Deletes that didn’t finish", style = HQType.footnote.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = HQColors.orange)
        unfinished.take(3).forEach { u -> Text("${u.name} · ${u.message}", style = HQType.caption1, color = HQColors.label2, maxLines = 4, overflow = TextOverflow.Ellipsis) }
    }
    error?.let { Spacer(Modifier.height(8.dp)); Text(it, style = HQType.footnote, color = HQColors.red) }
}

// ---- Set active -----------------------------------------------------------------------------------------------------

/** `hermes profile use`: confirm first; it changes where new CLI runs and gateways start, not HQ's chats. */
@Composable
fun SetActiveProfileDialog(profile: ProfileInfo, displayName: String, onConfirm: suspend () -> Result<String>?, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    HQAlert(
        "Make “$displayName” the Active Profile?",
        "New hermes commands and gateways on your gateway’s computer start in “${profile.name}”. Your chats in HQ don’t change.",
        onDismiss, dismissible = !busy,
        buttons = listOf(
            AlertButton("Cancel", enabled = !busy, onClick = onDismiss),
            AlertButton(if (busy) "Switching…" else "Make Active", bold = true, enabled = !busy) {
                busy = true; error = null
                scope.launch {
                    val r = onConfirm()
                    busy = false
                    r?.onSuccess { onDone(it); onDismiss() }?.onFailure { error = ProfilesApi.reason(it) }
                }
            },
        ),
    ) { error?.let { Text(it, style = HQType.footnote, color = HQColors.red) } }
}

// ---- Setup command ------------------------------------------------------------------------------------------------

/** The profile's setup command (`GET …/setup-command`), to copy and run on the gateway's computer. */
@Composable
fun SetupCommandDialog(profile: ProfileInfo, load: suspend () -> String, onDismiss: () -> Unit) {
    var command by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    LaunchedEffect(profile.name) { runCatching { load() }.onSuccess { command = it }.onFailure { error = ProfilesApi.reason(it) } }
    HQAlert(
        "Set Up in a Terminal", "Run this on your gateway’s computer to set up keys, model and channels for this profile.", onDismiss,
        buttons = listOf(
            AlertButton("Done", onClick = onDismiss),
            AlertButton(if (copied) "Copied" else "Copy", bold = true, enabled = command != null) {
                command?.let { clipboard.setText(AnnotatedString(it)); copied = true }
            },
        ),
    ) { CommandBox(command, error) }
}

@Composable
internal fun CommandBox(command: String?, error: String?) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(HQColors.fill3).padding(10.dp), Alignment.CenterStart) {
        when {
            error != null -> Text(error, style = HQType.footnote, color = HQColors.red)
            command == null -> net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.padding(2.dp).width(16.dp).height(16.dp), strokeWidth = 2.dp)
            else -> SelectionContainer { Text(command, style = HQType.subheadline.copy(fontFamily = FontFamily.Monospace), color = HQColors.label) }
        }
    }
}

// ---- Description (+ describe-auto) --------------------------------------------------------------------------------

/**
 * The role description (`PUT …/description`, user-authored) and **Write With AI** (`POST …/describe-auto`): a
 * written description is only replaced after asking.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DescriptionSheet(
    profile: ProfileInfo,
    onSave: suspend (String) -> Result<String>?,
    onDescribe: suspend (overwrite: Boolean) -> Result<DescribeResult>?,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(profile.description) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var askOverwrite by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun describe(overwrite: Boolean) {
        busy = "describe"; error = null
        scope.launch {
            val r = onDescribe(overwrite)
            busy = null
            r?.onSuccess { d -> if (d.ok) text = d.description ?: text else error = "Couldn’t write one: ${d.reason ?: "no reason given"}." }
                ?.onFailure { error = ProfilesApi.reason(it) }
        }
    }
    HQSheet(onDismissRequest = { if (busy == null) onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = ProfileColors.page) {
        DescriptionContent(text, { text = it }, busy, error, changed = text.trim() != profile.description.trim(), onCancel = { if (busy == null) onDismiss() },
            onSave = {
                busy = "save"; error = null
                scope.launch {
                    val r = onSave(text)
                    busy = null
                    r?.onSuccess { onDismiss() }?.onFailure { error = ProfilesApi.reason(it) }
                }
            },
            onDescribe = { if (profile.description.isNotBlank() && !profile.descriptionAuto) askOverwrite = true else describe(overwrite = profile.descriptionAuto) },
        )
    }
    if (askOverwrite) HQAlert(
        "Replace Your Description?", "Hermes writes a new description from this bot’s SOUL.md and skills. The one you wrote is replaced.",
        { askOverwrite = false },
        buttons = listOf(AlertButton("Cancel") { askOverwrite = false }, AlertButton("Replace", bold = true, destructive = true) { askOverwrite = false; describe(true) }),
    )
}

@Composable
internal fun DescriptionContent(
    text: String, onText: (String) -> Unit, busy: String?, error: String?, changed: Boolean,
    onCancel: () -> Unit, onSave: () -> Unit, onDescribe: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().imePadding().padding(bottom = 24.dp)) {
        SheetBar("Description", if (busy == "save") "Saving…" else "Save", busy == null && changed, onCancel, onSave)
        ProfileCard(footer = "What this bot is for, in a sentence. Kanban reads it to route work to the right bot.") {
            FieldRow(text, onText, "What should this bot help with?", minLines = 3, enabled = busy == null)
        }
        ProfileCard {
            ActionRow("Write With AI", Icons.Rounded.AutoAwesome, ProfileColors.purple, busy = busy == "describe", chevron = false, enabled = busy == null || busy == "describe", onClick = onDescribe)
        }
        error?.let { ErrorText(it) }
    }
}

// ---- SOUL.md ------------------------------------------------------------------------------------------------------

/**
 * The SOUL.md editor (iOS SoulEditor): loads, edits, and on Save re-reads first; text changed on the gateway since it
 * loaded asks before replacing it. Cancel with changes asks before discarding.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoulEditorSheet(profile: ProfileInfo, displayName: String, api: ProfilesApi, onSaved: () -> Unit, onDismiss: () -> Unit) {
    var base by remember { mutableStateOf<String?>(null) }
    var exists by remember { mutableStateOf(true) }
    var text by remember { mutableStateOf("") }
    var loadError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var conflict by remember { mutableStateOf(false) }
    var askDiscard by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(profile.name) {
        runCatching { api.soul(profile.name) }.onSuccess { (t, e) -> base = t; text = t; exists = e }.onFailure { loadError = ProfilesApi.reason(it) }
    }
    fun save(force: Boolean) {
        saving = true; error = null
        scope.launch {
            try {
                if (!force) {
                    val (now, _) = api.soul(profile.name)
                    if (now != base) { conflict = true; saving = false; return@launch }
                }
                api.saveSoul(profile.name, text)
                base = text
                saving = false
                onSaved(); onDismiss()
            } catch (e: Exception) {
                saving = false
                error = "Couldn’t Save SOUL.md. " + ProfilesApi.reason(e)
            }
        }
    }
    val dirty = base != null && text != base
    HQSheet(onDismissRequest = { if (!saving) { if (dirty) askDiscard = true else onDismiss() } },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !dirty || saving }),
        containerColor = ProfileColors.page) {
        Column(Modifier.fillMaxWidth().fillMaxSize().imePadding()) {
            SheetBar("SOUL.md", if (saving) "Saving…" else "Save", dirty && !saving, onCancel = { if (dirty) askDiscard = true else onDismiss() }) { save(force = false) }
            Text(
                "The system prompt and persona for $displayName. Every new chat starts from it.",
                style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(horizontal = 32.dp, vertical = 4.dp),
            )
            error?.let { ErrorText(it) }
            when {
                loadError != null -> ErrorText(loadError!!)
                base == null -> Text("Loading SOUL.md…", style = HQType.body, color = HQColors.label2, modifier = Modifier.padding(32.dp))
                else -> ProfileCard {
                    FieldRow(text, { text = it }, if (exists) "Empty SOUL.md — start writing the persona…"
                        else "This bot has no SOUL.md yet. What you write here tells the bot who it is.", minLines = 12, mono = true, enabled = !saving)
                }
            }
        }
    }
    if (conflict) HQAlert(
        "SOUL.md Changed on Your Gateway", "Someone else changed this file since you opened it.", { conflict = false },
        buttons = listOf(AlertButton("Cancel") { conflict = false }, AlertButton("Replace It", bold = true, destructive = true) { conflict = false; save(force = true) }),
    )
    if (askDiscard) HQAlert(
        "Discard Changes?", "Your changes to SOUL.md haven’t been saved.", { askDiscard = false },
        buttons = listOf(AlertButton("Keep Editing", bold = true) { askDiscard = false }, AlertButton("Discard Changes", destructive = true) { askDiscard = false; onDismiss() }),
    )
}
