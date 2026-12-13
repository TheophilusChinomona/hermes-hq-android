package net.sitekings.hermeshq.pages.jobs

import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuHeader
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.LocalChatColors

/**
 * New Job / Edit Job (docs/spec/3x-jobs.md §4): one page for both. Bot (create, two or more bots), Prompt and Name,
 * Schedule (frequency, time and day, or a custom line), Send Results To, Model, and Run Once Now (create). An edit
 * sends only what changed (D-J1).
 */
@Composable
internal fun JobEditorScreen(
    store: JobsStore, job: CronJob?, bots: List<Bot>, pageProfile: String, jobs: List<CronJob>,
    onDirty: (Boolean) -> Unit, onClose: () -> Unit, onSaved: () -> Unit,
) {
    val colors = LocalChatColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isEdit = job != null
    val scriptOnly = job?.let(JobWords::jobIsScriptOnly) ?: false
    val opened = remember(job?.key) { job?.let(JobEditor::formFor) ?: JobForm(profile = pageProfile) }
    var baseline by remember(job?.key) { mutableStateOf(opened) }
    var form by remember(job?.key) { mutableStateOf(opened) }
    var targets by remember { mutableStateOf<List<DeliveryTarget>>(emptyList()) }
    var targetsFailed by remember { mutableStateOf(false) }
    var providers by remember { mutableStateOf<List<JobModelProvider>>(emptyList()) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var runOnce by remember { mutableStateOf(false) }

    val dirty = form != baseline || runOnce
    LaunchedEffect(dirty) { onDirty(dirty) }

    // Edit opens on the list's copy, then takes the gateway's fresh one while the form is untouched.
    LaunchedEffect(job?.key) {
        if (job != null) store.reload(job)?.let { fresh -> if (form == baseline) { val f = JobEditor.formFor(fresh); form = f; baseline = f } }
    }
    LaunchedEffect(form.profile) {
        try { targets = store.api.deliveryTargets(form.profile); targetsFailed = false } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { targets = emptyList(); targetsFailed = true }
        if (!scriptOnly) try { providers = store.api.modelProviders(form.profile) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { providers = emptyList() }
    }

    val invalid = JobEditor.validate(form, scriptOnly)
    val updates = if (isEdit) JobEditor.updates(form, baseline, scriptOnly) else null
    val canSave = !saving && invalid == null && (!isEdit || updates != null)
    val botNames = bots.associate { it.profile to it.name }

    fun save() {
        if (!canSave) return
        saving = true
        failure = null
        scope.launch {
            val result = if (job != null) store.update(job, updates!!) else store.create(JobEditor.createBody(form), form.profile)
            saving = false
            when (result) {
                is JobsStore.EditResult.Done -> {
                    baseline = form
                    if (job == null && runOnce) result.job?.let { made -> store.notice("Job Created"); launch { store.runNow(made) } } ?: store.notice("Job Created")
                    else store.notice(if (isEdit) "Job Saved" else "Job Created")
                    onSaved()
                }
                is JobsStore.EditResult.Failed -> failure = "Could not save the job\n${result.reason}"
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onClose, enabled = !saving) { Text("✕", fontSize = 18.sp) }
            Text(if (isEdit) "Edit Job" else "New Job", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.weight(1f))
            if (saving) net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.padding(end = 16.dp).size(20.dp), strokeWidth = 2.dp)
            else TextButton(onClick = ::save, enabled = canSave) { Text(if (isEdit) "Save" else "Create", fontWeight = FontWeight.SemiBold) }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            failure?.let {
                Text(
                    it, color = colors.danger, fontSize = 15.sp,
                    modifier = Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(12.dp)).background(colors.danger.copy(alpha = 0.10f)).padding(12.dp),
                )
            }
            Text(if (isEdit) JobEditor.EDIT_INTRO else JobEditor.CREATE_INTRO, fontSize = 13.sp, color = colors.secondaryText, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))

            if (!isEdit && bots.size >= 2) {
                EditorHeader("Bot")
                BotPicker(bots, form.profile, enabled = !saving) { form = form.copy(profile = it) }
            }

            EditorHeader(if (scriptOnly) "Script" else "Prompt")
            if (scriptOnly) {
                Text(JobEditor.SCRIPT_NOTE, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            } else {
                net.sitekings.hermeshq.ui.kit.HQField(
                    form.prompt, { form = form.copy(prompt = it) }, enabled = !saving, minLines = 3,
                    placeholder = { Text(JobEditor.PROMPT_PLACEHOLDER) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
            }
            EditorHeader("Name", trailing = "Optional")
            net.sitekings.hermeshq.ui.kit.HQField(
                form.name, { form = form.copy(name = it) }, enabled = !saving, singleLine = true,
                placeholder = { Text(JobEditor.suggestedName(form) ?: JobEditor.NAME_PLACEHOLDER) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )

            EditorHeader("Schedule")
            ScheduleControls(form, saving, DateFormat.is24HourFormat(context)) { form = it }
            val hostOffset = JobEditor.hostOffset(jobs, form.profile)
            JobEditor.nextRunWords(form, isEdit, hostOffset)?.let { Note(it) }
            if (hostOffset != null) Note(JobSchedule.CLOCK_NOTE)

            EditorHeader("Send Results To")
            val rows = JobDelivery.rows(targets, form.deliver, job?.origin, JobWords.knownChatNames(jobs), botNames)
            val groups = JobDelivery.groups(JobDelivery.historyOnlyBeside(rows))
            DeliveryList(groups.places, saving) { form = form.copy(deliver = JobDelivery.pick(form.deliver, it)) }
            if (groups.bots.isNotEmpty()) {
                EditorHeader("Bot Chats")
                DeliveryList(groups.bots, saving) { form = form.copy(deliver = JobDelivery.pick(form.deliver, it)) }
            }
            JobDelivery.needsHomeNote(groups.needsHome)?.let { Note(it) }
            if (targetsFailed) Note("Couldn’t load the places this bot can send to.")

            if (!scriptOnly) {
                EditorHeader("Model", trailing = "Optional")
                ModelPicker(providers, form.model, saving) { form = form.copy(model = it) }
                val bot = botNames[form.profile]
                Note(if (bot.isNullOrBlank()) "Applies to this job only. Default uses the bot’s own model." else "Applies to this job only. Default uses $bot’s own model.")
            }

            if (!isEdit) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Run Once Now", fontSize = 16.sp, modifier = Modifier.weight(1f))
                    net.sitekings.hermeshq.ui.kit.HQSwitch(runOnce, if (saving) null else ({ runOnce = it }))
                }
            }
            if (invalid != null && dirty) Note(invalid)
        }
    }
}

@Composable
private fun EditorHeader(text: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp)) {
        Text(text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, fontSize = 13.sp, color = LocalChatColors.current.secondaryText) }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, fontSize = 13.sp, color = LocalChatColors.current.secondaryText, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
}

@Composable
private fun BotPicker(bots: List<Bot>, profile: String, enabled: Boolean, onPick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        bots.forEach { bot ->
            val chosen = bot.profile == profile
            Column(
                Modifier.clip(RoundedCornerShape(16.dp))
                    .background(if (chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                    .clickable(enabled = enabled) { onPick(bot.profile) }.padding(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                HeadView(Head.forBot(bot), 40.dp)
                Text(bot.name, fontSize = 13.sp, maxLines = 1, fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun ScheduleControls(form: JobForm, saving: Boolean, uses24Hour: Boolean, onChange: (JobForm) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        JobFrequency.entries.forEach { f ->
            net.sitekings.hermeshq.ui.kit.HQChip(f.title, selected = form.frequency == f) { if (!saving) onChange(JobEditor.setFrequency(form, f)) }
        }
    }
    val fields = JobEditor.fields(form)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        when (form.frequency) {
            JobFrequency.CUSTOM -> {
                net.sitekings.hermeshq.ui.kit.HQField(
                    form.schedule, { onChange(form.copy(schedule = it)) }, enabled = !saving, singleLine = true,
                    label = { Text("Custom Schedule") }, placeholder = { Text(JobSchedule.CUSTOM_PLACEHOLDER) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(JobSchedule.customPreview(form.schedule) ?: JobSchedule.CUSTOM_HINT, fontSize = 13.sp, color = LocalChatColors.current.secondaryText, modifier = Modifier.padding(top = 4.dp))
            }
            JobFrequency.EVERY15 -> Unit
            JobFrequency.HOURLY -> Picker("Minutes Past the Hour", ":" + "%02d".format(fields.minute), JobSchedule.minuteChoices(fields.minute).map { ":" + "%02d".format(it) to it }, !saving) {
                onChange(JobEditor.setFields(form, fields.copy(minute = it)))
            }
            else -> {
                if (form.frequency == JobFrequency.WEEKLY) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1, 2, 3, 4, 5, 6, 0).forEach { d ->
                            net.sitekings.hermeshq.ui.kit.HQChip(JobWords.shortDays[d], selected = d in fields.weekdays) { if (!saving) onChange(JobEditor.toggleWeekday(form, d)) }
                        }
                    }
                }
                if (form.frequency == JobFrequency.MONTHLY) {
                    Picker("Day of the Month", "${fields.day}", (1..31).map { "$it" to it }, !saving) { onChange(JobEditor.setFields(form, fields.copy(day = it))) }
                    JobSchedule.skipNote(form.frequency, fields)?.let { Text(it, fontSize = 13.sp, color = LocalChatColors.current.secondaryText) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Picker("Time", hourLabel(fields.hour, uses24Hour), (0 until 24).map { hourLabel(it, uses24Hour) to it }, !saving) {
                        onChange(JobEditor.setFields(form, fields.copy(hour = it)))
                    }
                    Spacer(Modifier.width(8.dp))
                    Picker(null, ":" + "%02d".format(fields.minute), JobSchedule.minuteChoices(fields.minute).map { ":" + "%02d".format(it) to it }, !saving) {
                        onChange(JobEditor.setFields(form, fields.copy(minute = it)))
                    }
                }
            }
        }
        JobSchedule.summary(form.frequency, form.schedule, uses24Hour).takeIf { it.isNotEmpty() }?.let {
            Text(it, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/** "9 AM" or "09". */
private fun hourLabel(hour: Int, uses24Hour: Boolean): String =
    if (uses24Hour) "%02d".format(hour) else "${if (hour % 12 == 0) 12 else hour % 12} ${if (hour < 12) "AM" else "PM"}"

@Composable
private fun <T> Picker(label: String?, value: String, options: List<Pair<String, T>>, enabled: Boolean, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
        label?.let { Text(it, fontSize = 15.sp, modifier = Modifier.padding(end = 12.dp)) }
        Box {
            OutlinedButton(onClick = { open = true }, enabled = enabled) { Text(value) }
            HQMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { (text, v) -> HQMenuItem(text, checked = text == value) { open = false; onPick(v) } }
            }
        }
    }
}

@Composable
private fun DeliveryList(rows: List<DeliveryRow>, saving: Boolean, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) {
        rows.forEachIndexed { i, row ->
            if (i > 0) HorizontalDivider(Modifier.padding(start = 54.dp), thickness = 0.5.dp, color = net.sitekings.hermeshq.ui.kit.HQColors.separator)
            Row(
                Modifier.fillMaxWidth().clickable(enabled = row.selectable && !saving) { onPick(row.id) }.padding(end = 16.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) { net.sitekings.hermeshq.ui.kit.HQCheckCircle(row.checked, enabled = row.selectable && !saving) }
                Column(Modifier.weight(1f)) {
                    Text(row.title, fontSize = 16.sp)
                    row.note?.let { Text(it, fontSize = 13.sp, color = LocalChatColors.current.secondaryText) }
                }
            }
        }
    }
}

@Composable
private fun ModelPicker(providers: List<JobModelProvider>, model: JobModelChoice?, saving: Boolean, onPick: (JobModelChoice?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    // A model the gateway no longer lists stays a choice, so a save never changes it.
    val unlisted = model?.takeIf { m -> providers.none { it.slug == m.provider && m.model in it.models } }
    Box(Modifier.padding(horizontal = 16.dp)) {
        OutlinedButton(onClick = { open = true }, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text(JobEditor.modelWords(model)) }
        HQMenu(expanded = open, onDismissRequest = { open = false }) {
            HQMenuItem(JobEditor.DEFAULT_MODEL, checked = model == null) { open = false; onPick(null) }
            unlisted?.let { m -> HQMenuItem(m.model, checked = true) { open = false } }
            providers.forEach { p ->
                HQMenuDivider()
                HQMenuHeader(p.name)
                p.models.forEach { m ->
                    val chosen = model?.provider == p.slug && model.model == m
                    HQMenuItem(m, checked = chosen) { open = false; onPick(JobModelChoice(p.slug, m)) }
                }
            }
        }
    }
    Spacer(Modifier.height(4.dp))
}
