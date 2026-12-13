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
        setWhole(HeadRecord.roll({ Math.random() }, draft.theme).forSaving)
        round += 1
    }

    /** A new seed: a new blob, creature, light or pattern. */
    fun remix() = setWhole(draft.copy(seed = 1 + floor(Math.random() * 1e6).toLong()))

    /** The draft in another theme; the ideas move on with it. */
    fun pickTheme(theme: String) {
        if (theme == draft.theme) return
        set(themed(draft, theme))
        round += 1
    }

    /** The head the editor shows for a fresh read of the bot (its revision moves on; an unsaved draft is kept). */
    fun reopen(record: HeadRecord?, rev: Int) {
        val untouched = !dirty
        opened = record
        revision = rev
        start = startOf(record, profile)
        if (untouched) draft = start
    }

    companion object {
        /** Themes this build draws and edits; a Character head opens as a Shapes head. */
        fun edits(theme: String): Boolean = theme == "shape" || theme == "matrix" || theme in net.sitekings.hermeshq.ui.heads.ThemeHeadSvg.DRAWN_THEMES

        fun startOf(record: HeadRecord?, profile: String): HeadRecord = when {
            record == null -> HeadRecord.defaultShapeRecord(profile)
            edits(record.theme) -> record.forSaving
            else -> record.themedAsShape
        }

        /**
         * The draft in another theme (upstream `EditHeadModel.themed`): a Shapes head starts with no board and a
         * dot-matrix head never has one; another theme can't go without one. A Shapes form and a dot-matrix outline carry
         * over as the nearest one.
         */
        fun themed(head: HeadRecord, theme: String): HeadRecord = head.copy(
            theme = theme,
            tile = if (theme == "shape" || theme == "matrix") "none" else if (head.tile == "none") "dark" else head.tile,
            form = when {
                theme == "matrix" -> net.sitekings.hermeshq.model.MatrixSilhouette.stored(head.form).raw
                head.form in HeadRecord.FORMS -> head.form
                else -> net.sitekings.hermeshq.model.MatrixSilhouette.stored(head.form).shapesForm
            },
        )

        /** Edit Head's colours: 20 for a Shapes or dot-matrix head, the theme colours (plus the draft's own) for the others. */
        fun palette(draft: HeadRecord): List<String> {
            if (draft.theme == "shape" || draft.theme == "matrix") return HeadRecord.PICKER_SHAPE_COLORS
            val own = HeadRecord.offered(draft.color)
            return if (own in HeadRecord.PICKER_THEME_COLORS) HeadRecord.PICKER_THEME_COLORS else HeadRecord.PICKER_THEME_COLORS + own
        }
    }
}

/**
 * Edit Head (spec 1x-settings §7; upstream `EditHeadView`): the draft on a stage with Shuffle and Undo, then Theme,
 * Ideas for the bot, the theme's own parts, the Color grid, Extras, My Style and Reset Head. Save is a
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
    val draft = state.draft
    val ideas = remember(bot.profile, state.round, about, draft.theme) {
        HeadRecord.ideas(bot.profile, about, state.round, draft.theme).map { it.forSaving }
    }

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
        if (theme != null && !EditHeadState.edits(theme)) item {
            Text(
                "This bot wears a ${HeadLabels.themes[theme] ?: theme} head, which HQ on Android doesn’t draw. Saving makes it a Shapes head.",
                style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
        }
        item { Heading("Theme") }
        item { ThemeGrid(draft) { Haptics.selection(context); state.pickTheme(it) } }
        item { Heading("Ideas for ${bot.name}") }
        item {
            HeadStrip(ideas.mapIndexed { i, idea -> "idea-$i" to idea }, selected = null, label = { i, idea -> "Idea ${i + 1}: ${HeadLabels.summary(idea)}" }) {
                Haptics.selection(context); state.setWhole(it)
            }
        }
        // The theme's own parts (no Eyes, Mouth or Blush on any theme: every face has its own normal eyes).
        fun strip(title: String, options: List<String>, names: Map<String, String>, value: String, with: (String) -> HeadRecord) {
            item { Heading(title, names[value]) }
            item {
                HeadStrip(options.map { it to with(it) }, selected = value, label = { i, _ -> names[options[i]] ?: options[i] }) {
                    Haptics.selection(context); state.set(it)
                }
            }
        }
        when (draft.theme) {
            "robot" -> {
                val shapes = if (draft.shape in HeadRecord.OFFERED_SHAPES) HeadRecord.OFFERED_SHAPES else HeadRecord.OFFERED_SHAPES + draft.shape
                strip("Head", shapes, HeadLabels.shapes, draft.shape) { draft.copy(shape = it) }
                strip("Visor", HeadRecord.VISORS, HeadLabels.visors, draft.visor) { draft.copy(visor = it) }
                strip("Shell", HeadRecord.SHELLS, HeadLabels.shells, draft.shell) { draft.copy(shell = it) }
            }
            "dots" -> strip("Pattern", HeadRecord.PATTERNS, HeadLabels.patterns, draft.pattern) { draft.copy(pattern = it) }
            "glyph" -> {
                item { Heading("Emoji or Letters") }
                item { GlyphField(draft.glyph) { text -> state.set(draft.copy(glyph = HeadRecord.cleanGlyph(kotlinx.serialization.json.JsonPrimitive(text)))) } }
            }
            "shape" -> strip("Shape", HeadRecord.FORMS, HeadLabels.forms, draft.form) { draft.copy(form = it) }
            "matrix" -> strip("Shape", HeadRecord.OUTLINES, HeadLabels.outlines, draft.form) { draft.copy(form = it) }
        }
        item { Heading("Color", HeadLabels.colors[draft.color]) }
        item {
            ColorGrid(EditHeadState.palette(draft), HeadRecord.offered(draft.color)) { c -> Haptics.selection(context); state.set(draft.copy(color = c)) }
        }
        // A dot-matrix head has no extras (every head turns to the right, toward the words beside it).
        if (draft.theme != "matrix") item { Heading("Extras") }
        fun remixRow(label: String) = item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Remix", style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                net.sitekings.hermeshq.settings.BarButton(label) { Haptics.selection(context); state.remix() }
            }
        }
        if (draft.theme != "matrix") when (draft.theme) {
            "robot" -> {
                item {
                    Segmented("Antenna", HeadRecord.ANTENNAS, HeadLabels.antennas, draft.antenna) { v -> Haptics.selection(context); state.set(draft.copy(antenna = v)) }
                }
                item {
                    Segmented("Ears", HeadRecord.EARS, HeadLabels.ears, draft.ears) { v -> Haptics.selection(context); state.set(draft.copy(ears = v)) }
                }
            }
            "shape" -> {
                item {
                    Segmented("Backdrop", listOf("none", "dark", "light", "color"), HeadLabels.tiles, draft.tile) { t ->
                        Haptics.selection(context); state.set(draft.copy(tile = t))
                    }
                }
                if (draft.form == "blob") remixRow("New Blob")
            }
            else -> {
                item {
                    Segmented("Tile", listOf("dark", "light", "color"), HeadLabels.tiles, draft.tile) { t -> Haptics.selection(context); state.set(draft.copy(tile = t)) }
                }
                if (draft.theme == "orb" || (draft.theme == "dots" && (draft.pattern == "ring" || draft.pattern == "bloom"))) item {
                    Segmented("Eyes", listOf("off", "on"), mapOf("off" to "Off", "on" to "On"), if (draft.eyes) "on" else "off") { v ->
                        Haptics.selection(context); state.set(draft.copy(eyes = v == "on"))
                    }
                }
                when {
                    draft.theme == "pixel" -> remixRow("New Creature")
                    draft.theme == "orb" -> remixRow("New Light")
                    draft.theme == "dots" && draft.pattern != "face" -> remixRow("New Pattern")
                }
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

/** Every theme in view at once, each a picture of this bot in it (three to a row). */
@Composable
private fun ThemeGrid(draft: HeadRecord, onPick: (String) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HeadRecord.OFFERED_THEMES.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { theme ->
                    val on = draft.theme == theme
                    val name = HeadLabels.themes[theme] ?: theme
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(SettingsColors.card)
                            .border(2.5.dp, if (on) HQColors.tint else Color.Transparent, RoundedCornerShape(14.dp))
                            .clickable { onPick(theme) }.padding(vertical = 10.dp)
                            .semantics { contentDescription = name; this.selected = on },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        HeadView((if (on) draft else EditHeadState.themed(draft, theme)).head, 56.dp)
                        Spacer(Modifier.height(6.dp))
                        Text(name, style = HQType.footnote, color = if (on) HQColors.tint else HQColors.label, maxLines = 1)
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Emoji or Letters: what's typed is kept as typed while the head takes one emoji or up to two letters from it. */
@Composable
private fun GlyphField(glyph: String, onChange: (String) -> Unit) {
    var text by remember { mutableStateOf(glyph) }
    // Shuffle, Undo or an idea changed the head: show what it wears now.
    LaunchedEffect(glyph) { if (HeadRecord.cleanGlyph(kotlinx.serialization.json.JsonPrimitive(text)) != glyph) text = glyph }
    Column(Modifier.padding(horizontal = 20.dp)) {
        androidx.compose.foundation.text.BasicTextField(
            value = text,
            onValueChange = { value ->
                val trimmed = value.take(16)
                text = trimmed
                if (trimmed.isNotBlank() && HeadRecord.cleanGlyph(kotlinx.serialization.json.JsonPrimitive(trimmed)) != glyph) onChange(trimmed)
            },
            singleLine = true,
            textStyle = HQType.title3.copy(color = HQColors.label),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(HQColors.tint),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(SettingsColors.card)
                .padding(horizontal = 14.dp, vertical = 12.dp).semantics { contentDescription = "Emoji or letters" },
        )
        Spacer(Modifier.height(8.dp))
        Text("Leaving this empty keeps the current emoji or letters.", style = HQType.footnote, color = HQColors.label2)
    }
}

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

/** The picker colours, six to a row ([EditHeadState.palette]). */
@Composable
private fun ColorGrid(colours: List<String>, selected: String, onPick: (String) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        colours.chunked(6).forEach { row ->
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
