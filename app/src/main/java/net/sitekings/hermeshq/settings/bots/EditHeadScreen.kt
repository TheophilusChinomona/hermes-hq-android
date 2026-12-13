package net.sitekings.hermeshq.settings.bots

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.actions.transport
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ConfirmDialog
import net.sitekings.hermeshq.settings.Haptics
import net.sitekings.hermeshq.settings.SettingsColors
import net.sitekings.hermeshq.settings.SheetPage
import net.sitekings.hermeshq.ui.HeadTiles
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import kotlin.math.floor

/** Edit Head's state (upstream `EditHeadModel`): the head it opened with, the draft, one Undo, the ideas round. */
class EditHeadState(val profile: String, opened: HeadRecord?, revision: Int) {
    var opened by mutableStateOf(opened)
    var revision by mutableIntStateOf(revision)
    var start by mutableStateOf(startOf(opened, profile))
    var draft by mutableStateOf(start)
    var undo by mutableStateOf<HeadRecord?>(null)
    var round by mutableIntStateOf(0)
    var notice by mutableStateOf<String?>(null)
    var saving by mutableStateOf(false)

    val dirty: Boolean get() = draft.forSaving != start.forSaving

    /** A change of the whole head (an idea, Shuffle, New Blob, My Style): Undo brings back the one before. */
    fun setWhole(next: HeadRecord) { undo = draft; draft = next; notice = null }
    fun set(next: HeadRecord) { draft = next; notice = null }
    fun undoLast() { undo?.let { draft = it }; undo = null }

    fun shuffle() {
        setWhole(HeadRecord.roll({ Math.random() }, "shape"))
        round += 1
    }

    fun newBlob() = setWhole(draft.copy(seed = 1 + floor(Math.random() * 1e6).toLong()))

    /** The head the editor shows for a fresh read of the bot (its revision moves on; an unsaved draft is kept). */
    fun reopen(record: HeadRecord?, rev: Int) {
        val untouched = !dirty
        opened = record
        revision = rev
        start = startOf(record, profile)
        if (untouched) draft = start
    }

    companion object {
        fun startOf(record: HeadRecord?, profile: String): HeadRecord = record?.themedAsShape ?: HeadRecord.defaultShapeRecord(profile)
    }
}

/**
 * Edit Head (spec 1x-settings §7; upstream `EditHeadView`): the draft on a stage with Shuffle and Undo, then Ideas for
 * the bot, the Shape strip, the Color grid, Extras (Backdrop, New Blob), My Style and Reset Head. Save is a
 * compare-and-swap on the head's revision.
 */
@Composable
fun EditHeadScreen(model: AppModel, bot: Bot, onCancel: () -> Unit, onSaved: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { AppPrefs.get(context) }
    val scope = rememberCoroutineScope()
    val state = remember(bot.profile) { EditHeadState(bot.profile, HeadRecord.parse(bot.headRecord), 0) }
    var discard by remember { mutableStateOf(false) }
    var style by remember { mutableStateOf(prefs.headStyle?.let { runCatching { HeadRecord.parse(Json.parseToJsonElement(it)) }.getOrNull() }) }

    // The revision the save is fenced on comes from a fresh read, as the editor opens.
    LaunchedEffect(bot.profile) {
        runCatching { BotOps.readHead(model.transport(), bot.profile) }.onSuccess { state.reopen(it.record, it.revision) }
    }
    BackHandler { if (state.dirty) discard = true else onCancel() }

    fun save(record: HeadRecord?) {
        state.saving = true
        scope.launch {
            val outcome = try {
                model.saveBotHead(bot.profile, record, state.revision)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                BotOps.HeadOutcome.Failed(net.sitekings.hermeshq.actions.ActionText.botReason(e))
            }
            state.saving = false
            when (outcome) {
                is BotOps.HeadOutcome.Saved -> { Haptics.success(context); state.revision = outcome.revision; onSaved() }
                is BotOps.HeadOutcome.Conflict -> { Haptics.error(context); state.revision = outcome.actual; state.notice = BotOps.HEAD_CONFLICT }
                is BotOps.HeadOutcome.Failed -> { Haptics.error(context); state.notice = outcome.notice }
            }
        }
    }

    val about = "${bot.name} ${bot.description ?: ""}"
    val ideas = remember(bot.profile, state.round, about) { HeadRecord.ideas(bot.profile, about, state.round) }
    val draft = state.draft

    SheetPage(
        "Edit Head", leading = "Cancel", onLeading = { if (state.dirty) discard = true else onCancel() },
        trailing = if (state.saving) "Saving…" else "Save", trailingEnabled = state.dirty && !state.saving,
        onTrailing = { save(state.draft) },
        below = { Stage(state) },
    ) {
        state.notice?.let { n ->
            item { Text(n, style = HQType.callout, color = HQColors.red, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
        }
        val theme = state.opened?.theme
        if (theme != null && theme != "shape") item {
            Text(
                "This bot wears a ${themeName(theme)} head, which HQ no longer draws. Saving makes it a Shapes head.",
                style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }
        item { Heading("Ideas for ${bot.name}") }
        item {
            HeadStrip(ideas.mapIndexed { i, idea -> "idea-$i" to idea }, selected = null, label = { i, idea -> "Idea ${i + 1}: ${HeadLabels.summary(idea)}" }) {
                Haptics.selection(context); state.setWhole(it)
            }
        }
        item { Heading("Shape", HeadLabels.forms[draft.form]) }
        item {
            HeadStrip(HeadRecord.FORMS.map { it to draft.copy(form = it) }, selected = draft.form, label = { _, h -> HeadLabels.forms[h.form] ?: h.form }) {
                Haptics.selection(context); state.set(it)
            }
        }
        item { Heading("Color", HeadLabels.colors[draft.color]) }
        item {
            ColorGrid(HeadRecord.offered(draft.color)) { c -> Haptics.selection(context); state.set(draft.copy(color = c)) }
        }
        item { Heading("Extras") }
        item {
            Segmented("Backdrop", listOf("none", "dark", "light", "color"), HeadLabels.tiles, draft.tile) { t ->
                Haptics.selection(context); state.set(draft.copy(tile = t))
            }
        }
        if (draft.form == "blob") item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Remix", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                net.sitekings.hermeshq.settings.BarButton("New Blob") { Haptics.selection(context); state.newBlob() }
            }
        }
        item { Heading("My Style") }
        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text("Keep one look for all your bots. Each bot keeps its own color.", style = HQType.footnote, color = HQColors.label2)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    net.sitekings.hermeshq.settings.BarButton("Set as My Style") {
                        Haptics.selection(context)
                        prefs.headStyle = draft.forSaving.stored.toString()
                        style = draft.forSaving
                    }
                    net.sitekings.hermeshq.settings.BarButton("Use My Style", enabled = style != null) {
                        style?.let { Haptics.selection(context); state.setWhole(draft.applyingStyle(it)) }
                    }
                }
            }
        }
        if (state.opened != null) item {
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp)) {
                Text(
                    "Reset Head", style = HQType.body, color = HQColors.red,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(HQColors.fill3)
                        .clickable(enabled = !state.saving) { save(null) }.padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }

    if (discard) ConfirmDialog(
        title = "Discard Changes?", message = "The head you picked isn’t saved.", action = "Discard Changes", destructive = true,
        onConfirm = { discard = false; onCancel() }, onDismiss = { discard = false },
    )
}

private fun themeName(theme: String) = mapOf(
    "robot" to "Robot", "persona" to "Character", "dots" to "Dots", "orb" to "Orb", "pixel" to "Pixel", "glyph" to "Emoji", "matrix" to "Matrix",
)[theme] ?: theme

/** The draft under the bar, with Shuffle and Undo (plain buttons: Save is the only filled one). */
@Composable
private fun Stage(state: EditHeadState) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().background(SettingsColors.page).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.semantics { contentDescription = HeadLabels.summary(state.draft) }) { HeadView(state.draft.head, 96.dp) }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(top = 6.dp)) {
            Text("Shuffle", style = HQType.body, color = HQColors.tint, modifier = Modifier.clickable(enabled = !state.saving) {
                Haptics.selection(context); state.shuffle()
            }.padding(8.dp))
            Text(
                "Undo", style = HQType.body, color = if (state.undo != null) HQColors.tint else HQColors.label3,
                modifier = Modifier.clickable(enabled = state.undo != null) { state.undoLast() }.padding(8.dp),
            )
        }
    }
}

@Composable
private fun Heading(title: String, value: String? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp)) {
        Text(title, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.weight(1f))
        value?.let { Text(it, style = HQType.subheadline, color = HQColors.label2) }
    }
}

@Composable
private fun HeadStrip(
    options: List<Pair<String, HeadRecord>>,
    selected: String?,
    label: (Int, HeadRecord) -> String,
    onPick: (HeadRecord) -> Unit,
) {
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        itemsIndexed(options, key = { _, o -> o.first }) { i, (id, head) ->
            val on = id == selected
            val words = label(i, head)
            Box(
                Modifier.clip(RoundedCornerShape(14.dp)).background(SettingsColors.card)
                    .border(2.5.dp, if (on) HQColors.tint else Color.Transparent, RoundedCornerShape(14.dp))
                    .clickable { onPick(head) }.padding(6.dp)
                    .semantics { contentDescription = words; this.selected = on },
            ) { HeadView(head.head, 56.dp) }
        }
    }
}

/** The 20 picker colours, six to a row (`SHAPE_COLORS` without the retired ones). */
@Composable
private fun ColorGrid(selected: String, onPick: (String) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HeadRecord.PICKER_SHAPE_COLORS.chunked(6).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { c ->
                    val on = c == selected
                    Box(Modifier.weight(1f), Alignment.Center) {
                        Box(
                            Modifier.size(46.dp).clip(CircleShape)
                                .border(2.5.dp, if (on) HQColors.tint else Color.Transparent, CircleShape)
                                .clickable { onPick(c) }.padding(4.dp).clip(CircleShape).background(swatch(c))
                                .semantics { contentDescription = HeadLabels.colors[c] ?: c; this.selected = on },
                        )
                    }
                }
                repeat(6 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Swatch fill: ink #0A0A0A, paper #E7E1D3, else the colour's accent. */
private fun swatch(c: String): Color = when (c) {
    "ink" -> Color(0xFF0A0A0A)
    "paper" -> Color(0xFFE7E1D3)
    else -> Color(Head.FILL[c] ?: HeadTiles.PANEL[c] ?: 0xFF078267)
}

/** A segmented control with whole labels. */
@Composable
internal fun Segmented(title: String?, options: List<String>, labels: Map<String, String>, selected: String, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
        title?.let { Text(it, style = HQType.body, color = HQColors.label, modifier = Modifier.padding(bottom = 6.dp)) }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(HQColors.fill3).padding(2.dp)) {
            options.forEach { o ->
                val on = o == selected
                Box(
                    Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (on) SettingsColors.card else Color.Transparent)
                        .clickable { onPick(o) }.semantics { this.selected = on },
                    Alignment.Center,
                ) { Text(labels[o] ?: o, style = if (on) HQType.headline else HQType.subheadline, color = HQColors.label, maxLines = 1) }
            }
        }
    }
}
