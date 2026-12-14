package net.sitekings.hermeshq.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.settings.ActionRow
import net.sitekings.hermeshq.settings.ConfirmDialog
import net.sitekings.hermeshq.settings.FieldRow
import net.sitekings.hermeshq.settings.Haptics
import net.sitekings.hermeshq.settings.SectionFooter
import net.sitekings.hermeshq.settings.SettingsColors
import net.sitekings.hermeshq.settings.SettingsPage
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.voice.LiveWords
import net.sitekings.hermeshq.voice.VoiceEvents
import net.sitekings.hermeshq.voice.WordFix
import net.sitekings.hermeshq.voice.WordFixes

/** Word Fixes' words (upstream `VoiceSettingsCatalog`), iOS's with "this phone" for "this iPhone". */
object WordFixesCopy {
    const val TITLE = "Word Fixes"
    const val ADD_TITLE = "Add Word Fix"
    private const val ONLY_HERE = "Set on this phone only."
    private const val ALWAYS = "Your bots’ names, Hermes and Claude Code are always spelled right, and “uh” and “um” are left out."

    fun value(count: Int): String? = if (count == 0) null else "$count"
    fun heard(heard: String) = "Heard as “$heard”"
    const val NOTE = "Words you fix in a voice memo before you send it are kept here, and written that way the next time you speak. $ALWAYS $ONLY_HERE"
    const val EMPTY = "No fixes yet. To fix a word, stop a voice memo before sending it, then tap its words. $ALWAYS"
    const val ADD_NOTE = "Whenever you say the first, the second is written instead."
    const val HEARD_PLACEHOLDER = "Heard as (e.g. clawed code)"
    const val MEANT_PLACEHOLDER = "Write it as (e.g. Claude Code)"
    const val REMOVE_ALL = "Remove All Word Fixes…"
    fun removeAllTitle(count: Int) = "Remove all $count word fixes?"
    const val REMOVE_ALL_MESSAGE = "Words you say are written as this phone hears them until you fix them again."

    /** Save is on once both are filled in and differ (iOS `AddWordFixPage.canSave`). */
    fun canSave(heard: String, meant: String): Boolean {
        val h = heard.trim()
        val m = meant.trim()
        return h.isNotEmpty() && m.isNotEmpty() && h != m
    }
}

/**
 * Settings › Voice › Word Fixes (upstream `WordFixesPage`, spec 3x-live-words §5): what this phone writes instead of
 * what it heard. Fixes come from memos fixed in review ([WordFixes.learn]) or Add Word Fix; a swipe removes one.
 */
@Composable
fun WordFixesScreen(onBack: () -> Unit, onAdd: () -> Unit) {
    val context = LocalContext.current
    remember { LiveWords.init(context) }
    val fixes by WordFixes.all.collectAsState()
    var confirming by remember { mutableStateOf(false) }
    SettingsPage(WordFixesCopy.TITLE, onBack) {
        item { Box(Modifier.padding(top = 18.dp)) }
        items(fixes, key = { it.heard }) { fix -> WordFixRow(fix) { Haptics.selection(context); WordFixes.remove(fix.heard) } }
        item { ActionRow(WordFixesCopy.ADD_TITLE + "…") { onAdd() } }
        item { SectionFooter(if (fixes.isEmpty()) WordFixesCopy.EMPTY else WordFixesCopy.NOTE) }
        if (fixes.isNotEmpty()) {
            item { Box(Modifier.padding(top = 18.dp)) }
            item { ActionRow(WordFixesCopy.REMOVE_ALL, destructive = true) { confirming = true } }
        }
    }
    if (confirming) ConfirmDialog(
        WordFixesCopy.removeAllTitle(fixes.size), WordFixesCopy.REMOVE_ALL_MESSAGE, "Remove All", destructive = true,
        onConfirm = { confirming = false; Haptics.selection(context); WordFixes.removeAll() },
        onDismiss = { confirming = false },
    )
}

/** One fix: the words written, and under them what was heard. A swipe toward the start deletes it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WordFixRow(fix: WordFix, onDelete: () -> Unit) {
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        if (v == SwipeToDismissBoxValue.EndToStart) onDelete()
        false
    })
    Box(Modifier.padding(horizontal = 16.dp)) {
        SwipeToDismissBox(
            state = state, enableDismissFromStartToEnd = false,
            backgroundContent = {
                Box(Modifier.fillMaxSize().background(HQColors.red).padding(horizontal = 24.dp), Alignment.CenterEnd) {
                    Text("Delete", style = HQType.body, color = Color.White)
                }
            },
        ) {
            Column(
                Modifier.fillMaxWidth().background(SettingsColors.card).heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 10.dp)
                    .testTag("voice.word-fixes.${fix.heard}")
                    .semantics { customActions = listOf(CustomAccessibilityAction("Delete") { onDelete(); true }) },
            ) {
                Text(fix.meant, style = HQType.body, color = HQColors.label)
                Text(WordFixesCopy.heard(fix.heard), style = HQType.footnote, color = HQColors.label2)
            }
        }
    }
}

/** Add Word Fix: what this phone hears, and what to write instead. */
@Composable
fun AddWordFixScreen(onBack: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    var heard by remember { mutableStateOf("") }
    var meant by remember { mutableStateOf("") }
    val canSave = WordFixesCopy.canSave(heard, meant)
    SettingsPage(WordFixesCopy.ADD_TITLE, onBack) {
        item { Box(Modifier.padding(top = 18.dp)) }
        item {
            Column(Modifier.padding(horizontal = 16.dp).background(SettingsColors.card)) {
                Box(Modifier.testTag("voice.word-fix.heard")) { FieldRow(heard, { heard = it }, WordFixesCopy.HEARD_PLACEHOLDER) }
                Box(Modifier.testTag("voice.word-fix.meant")) { FieldRow(meant, { meant = it }, WordFixesCopy.MEANT_PLACEHOLDER) }
            }
        }
        item { SectionFooter(WordFixesCopy.ADD_NOTE) }
        item { Box(Modifier.padding(top = 18.dp)) }
        item {
            ActionRow("Save", enabled = canSave) {
                if (!canSave) return@ActionRow
                Haptics.selection(context)
                WordFixes.add(WordFix(heard, meant))
                VoiceEvents.note("word fix added in Settings (${WordFixes.all.value.size} kept)")
                onDone()
            }
        }
    }
}
