package net.sitekings.hermeshq.ui.sessions

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.sessions.PrChecks
import net.sitekings.hermeshq.sessions.PrStatus
import net.sitekings.hermeshq.sessions.PullRequestCard
import net.sitekings.hermeshq.sessions.PullRequestDiffLines
import net.sitekings.hermeshq.sessions.SessionsCenter
import net.sitekings.hermeshq.settings.SettingsColors
import net.sitekings.hermeshq.settings.SettingsGroup
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.kit.ActivitySpinner
import net.sitekings.hermeshq.ui.kit.HQAlertButton
import net.sitekings.hermeshq.ui.kit.HQAlertDialog
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQTextField
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.kit.tap

/** The chat the PR card is about, as the card names it (upstream `PullRequestCardSheet.Chat`). */
data class PrCardChat(val profile: String, val id: String, val title: String, val botName: String, val working: Boolean = false)

/**
 * [coding-pr-review] The PR card as a sheet (upstream `PullRequestCardView` + `PullRequestCardPages`): the state line,
 * the name and place, Checks and Changes, Actions, Also in This Chat; its own pages pushed inside it (another of the
 * chat's pull requests, the check runs, one file's diff). Opened, it asks for this one chat with `detail: true`,
 * shows what it has at once, and fills in Checks and Changes when the answer comes. Ask <bot> to Merge… and Ask <bot>
 * to Fix Checks… show their exact words first; nothing is sent without Send. [send] gets the words after the sheet
 * has closed.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PullRequestCardSheet(
    status: PrStatus,
    chat: PrCardChat,
    onDismiss: () -> Unit,
    send: (String) -> Unit,
    fetch: (suspend (manual: Boolean) -> PrStatus)? = null,
    onMarkClosed: (suspend (Boolean) -> PrStatus?)? = null,
    onOpenChat: (() -> Unit)? = null,
    onRepository: (() -> Unit)? = null,
    focus: PullRequestCard.Focus = PullRequestCard.Focus.Lead,
) {
    val opened = remember { PullRequestCard.of(status, focus, chat.title, chat.botName) } ?: run { LaunchedEffect(Unit) { onDismiss() }; return }
    HQSheet(onDismissRequest = onDismiss) {
        PullRequestCardContent(status, chat, opened, onDismiss, send, fetch, onMarkClosed, onOpenChat, onRepository)
    }
}

private sealed class CardPage {
    data class Card(val focus: PullRequestCard.Focus) : CardPage()
    data class Runs(val runs: List<PrChecks.Run>) : CardPage()
    data class Diff(val file: PullRequestCard.FileRow) : CardPage()
}

@Composable
internal fun PullRequestCardContent(
    initial: PrStatus,
    chat: PrCardChat,
    opened: PullRequestCard,
    onDismiss: () -> Unit,
    send: (String) -> Unit,
    fetch: (suspend (manual: Boolean) -> PrStatus)?,
    onMarkClosed: (suspend (Boolean) -> PrStatus?)?,
    onOpenChat: (() -> Unit)?,
    onRepository: (() -> Unit)?,
) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    var status by remember { mutableStateOf(initial) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var marking by remember { mutableStateOf(false) }
    var markFailed by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Pair<String, String>?>(null) }
    val stack = remember { mutableStateListOf<CardPage>(CardPage.Card(opened.focus)) }
    fun refresh(manual: Boolean) {
        val ask = fetch ?: return
        if (loading) return
        loading = true
        if (manual) error = null
        scope.launch {
            try {
                status = PullRequestCard.refreshed(status, ask(manual)); error = null
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = if ((e as? SessionsCenter.PrDetailException)?.unsupported == true) "Checks and file diffs require the HQ add-on." else "Couldn’t load latest checks and changes."
            } finally { loading = false }
        }
    }
    LaunchedEffect(Unit) { refresh(false) }
    fun close(then: () -> Unit) { onDismiss(); then() }
    BackHandler(enabled = stack.size > 1) { stack.removeAt(stack.lastIndex) }

    val page = stack.last()
    val card = (page as? CardPage.Card)?.let { PullRequestCard.of(status, it.focus, chat.title, chat.botName) ?: opened }
        ?: (stack.lastOrNull { it is CardPage.Card } as? CardPage.Card)?.let { PullRequestCard.of(status, it.focus, chat.title, chat.botName) } ?: opened
    val title = when (page) {
        is CardPage.Card -> card.title
        is CardPage.Runs -> "Checks"
        is CardPage.Diff -> page.file.name
    }
    Column(Modifier.fillMaxWidth().heightIn(min = 320.dp).testTag("prcard")) {
        CardBar(title, back = if (stack.size > 1) ({ stack.removeAt(stack.lastIndex) }) else null, close = onDismiss,
            refresh = if (page is CardPage.Card && fetch != null) ({ refresh(true) }) else null, refreshing = loading)
        when (page) {
            is CardPage.Card -> {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                    CardHead(card, loading)
                    card.unknownNotice?.let { notice ->
                        SettingsGroup {
                            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag("prcard.unknownNotice")) {
                                Text(notice, style = HQType.subheadline, color = HQColors.label2)
                                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                    if (fetch != null) Text("Try Again", style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (loading) HQColors.label3 else HQColors.tintText, modifier = Modifier.tap(enabled = !loading) { refresh(true) }.testTag("prcard.retry"))
                                    if (status.unknownReason == PrStatus.UnknownReason.UNMATCHED && onRepository != null) Text("Link Repository…",
                                        style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tintText,
                                        modifier = Modifier.tap { close(onRepository) }.testTag("prcard.linkRepository"))
                                }
                            }
                        }
                    }
                    if (error != null && card.unknownNotice == null) SettingsGroup {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).testTag("prcard.error"), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.WarningAmber, null, tint = HQColors.orange, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(error!!, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.weight(1f))
                            if (fetch != null) Text("Retry", style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold),
                                color = if (loading) HQColors.label3 else HQColors.tintText, modifier = Modifier.padding(start = 8.dp).tap(enabled = !loading) { refresh(true) })
                        }
                    }
                    card.checksRow?.let { checks ->
                        SettingsGroup(header = "Checks") {
                            Row(
                                Modifier.fillMaxWidth().let { m -> checks.runs?.let { runs -> m.tap { stack.add(CardPage.Runs(runs)) } } ?: m }
                                    .padding(horizontal = 16.dp, vertical = 12.dp).semantics { contentDescription = checks.words }.testTag("prcard.checks"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PrCheckMark(checks.state)
                                Spacer(Modifier.width(10.dp))
                                Text(checks.words, style = HQType.body, color = if (checks.state == PrChecks.State.FAILED) HQColors.red else HQColors.label, modifier = Modifier.weight(1f))
                                if (checks.runs != null) Chevron()
                            }
                        }
                    }
                    card.changesLabel?.let { label ->
                        SettingsGroup(header = label) {
                            card.fileRows.forEachIndexed { i, file -> FileLine(file, Modifier.testTag("prcard.file.$i")) { stack.add(CardPage.Diff(file)) } }
                            card.moreFilesWords?.let { Text(it, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp).testTag("prcard.moreFiles")) }
                        }
                    }
                    val actions = card.actions
                    val pinned = pinnedAction(card)
                    val listed = actions.filter { a ->
                        !(pinned is PinnedAction.Fix && a is PullRequestCard.Action.AskToFixChecks) && !(pinned is PinnedAction.Merge && a is PullRequestCard.Action.AskToMerge)
                    }
                    val openChatInList = pinned == null && onOpenChat != null
                    val toggle = if (onMarkClosed != null) card.markClosedToggle else null
                    if (listed.isNotEmpty() || openChatInList || toggle != null) SettingsGroup(header = "Actions") {
                        listed.forEach { a ->
                            when (a) {
                                is PullRequestCard.Action.OpenOnGitHub -> ActionLine("Open on GitHub", "prcard.openOnGitHub") { runCatching { uri.openUri(a.url) } }
                                is PullRequestCard.Action.AskToFixChecks -> ActionLine(card.fixChecksTitle, "prcard.askToFixChecks") { confirm = card.fixChecksTitle to a.words }
                                is PullRequestCard.Action.AskToMerge -> ActionLine(card.mergeTitle, "prcard.askToMerge") { confirm = card.mergeConfirmTitle(chat.working) to a.words }
                            }
                        }
                        if (openChatInList) ActionLine("Open Chat", "prcard.openChat") { close(onOpenChat!!) }
                        if (toggle != null) ActionLine(if (toggle) "Mark as Closed" else "Reopen", if (toggle) "prcard.markClosed" else "prcard.reopen",
                            color = if (toggle) HQColors.label else HQColors.tintText, enabled = !marking) {
                            val mark = onMarkClosed ?: return@ActionLine
                            marking = true
                            scope.launch {
                                try { mark(toggle)?.let { status = it; error = null } }
                                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                catch (e: Exception) { markFailed = (if (toggle) "Couldn’t Mark as Closed" else "Couldn’t Reopen") + "\u0000" + (e.message ?: "Try again.") }
                                finally { marking = false }
                            }
                        }
                    }
                    val others = card.others
                    if (others.isNotEmpty()) SettingsGroup(header = "Also in This Chat") {
                        others.forEachIndexed { i, o ->
                            Row(Modifier.fillMaxWidth().tap { stack.add(CardPage.Card(o.focus)) }.padding(horizontal = 16.dp, vertical = 12.dp).testTag("prcard.other.$i"),
                                verticalAlignment = Alignment.CenterVertically) {
                                PrGlyph(o.state, 16.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(o.label, style = HQType.body, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Chevron()
                            }
                        }
                    }
                }
                pinnedAction(card)?.let { PinnedBar(it, card, chat, onOpenChat?.let { open -> { close(open) } }) { t, w -> confirm = t to w } }
            }
            is CardPage.Runs -> RunsPage(page.runs) { runCatching { uri.openUri(it) } }
            is CardPage.Diff -> DiffPage(page.file, chat.botName) { message -> close { send(message) } }
        }
    }
    confirm?.let { (t, words) ->
        HQAlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(t.replace("…", "")) },
            text = { Text(words) },
            confirmButton = { HQAlertButton(onClick = { confirm = null; close { send(words) } }, modifier = Modifier.testTag("prcard.confirm.send")) { Text("Send") } },
            dismissButton = { HQAlertButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
    markFailed?.let { text ->
        val (t, reason) = text.split("\u0000").let { it[0] to it.getOrElse(1) { "" } }
        HQAlertDialog(
            onDismissRequest = { markFailed = null },
            title = { Text(t) }, text = { Text(reason) },
            confirmButton = { HQAlertButton(onClick = { markFailed = null }) { Text("OK") } },
        )
    }
}

@Composable
private fun CardBar(title: String, back: (() -> Unit)?, close: () -> Unit, refresh: (() -> Unit)?, refreshing: Boolean) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Box(Modifier.size(44.dp).glass(CircleShape, 2.dp).tap { (back ?: close)() }
            .semantics { contentDescription = if (back != null) "Back" else "Close" }.align(Alignment.CenterStart), Alignment.Center) {
            Icon(if (back != null) Icons.AutoMirrored.Rounded.ArrowBack else Icons.Rounded.Close, null, tint = HQColors.label, modifier = Modifier.size(22.dp))
        }
        Text(title, style = HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).widthIn(max = 220.dp))
        if (refresh != null) Box(Modifier.size(44.dp).glass(CircleShape, 2.dp).tap(enabled = !refreshing, onClick = refresh)
            .semantics { contentDescription = "Refresh Pull Request" }.align(Alignment.CenterEnd).testTag("prcard.refresh"), Alignment.Center) {
            Icon(Icons.Rounded.Refresh, null, tint = if (refreshing) HQColors.label3 else HQColors.label, modifier = Modifier.size(22.dp))
        }
    }
}

/** Words in a state's colour, darkened in the light look so they read on the card (upstream `PullRequestInk`). */
@Composable
fun prInk(state: PrStatus.State): Color {
    val dark = LocalHQDark.current
    return when (state) {
        PrStatus.State.OPEN -> if (dark) Color(0xFF30D158) else Color(0xFF248A3D)
        PrStatus.State.MERGED -> if (dark) Color(0xFFBF5AF2) else Color(0xFF8944AB)
        PrStatus.State.CLOSED -> if (dark) Color(0xFFFF453A) else Color(0xFFD70015)
        else -> HQColors.label2
    }
}

@Composable
private fun CardHead(card: PullRequestCard, loading: Boolean) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("prcard.state")) {
            PrGlyph(card.markState, 16.dp)
            Spacer(Modifier.width(6.dp))
            Text(card.stateWords, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = prInk(card.markState))
            if (loading) { Spacer(Modifier.width(8.dp)); ActivitySpinner(Modifier.size(12.dp).testTag("prcard.loading"), color = HQColors.label3, strokeWidth = 1.5.dp) }
        }
        Text(card.name, style = HQType.title3.copy(fontWeight = FontWeight.Bold), color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp).testTag("prcard.name"))
        card.place?.let {
            Text(it, style = HQType.footnote, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp).testTag("prcard.place"))
        }
    }
}

@Composable
private fun Chevron() = Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(20.dp))

@Composable
private fun ActionLine(text: String, tag: String, color: Color = HQColors.tintText, enabled: Boolean = true, onClick: () -> Unit) {
    Text(text, style = HQType.body, color = if (enabled) color else HQColors.label3,
        modifier = Modifier.fillMaxWidth().tap(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp).testTag(tag))
}

@Composable
private fun FileLine(file: PullRequestCard.FileRow, modifier: Modifier, onOpen: () -> Unit) {
    val spoken = listOfNotNull(file.path, file.counts?.let { c ->
        val (a, r) = c.split(' ').let { it.getOrElse(0) { "+0" }.drop(1) to it.getOrElse(1) { "−0" }.drop(1) }
        "$a added, $r removed"
    }, file.note).joinToString(", ")
    Row(
        modifier.fillMaxWidth().let { if (file.patch != null) it.tap(onClick = onOpen) else it }.padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(file.name, style = HQType.subheadline.copy(fontFamily = FontFamily.Monospace), color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            listOfNotNull(file.folder, file.note).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                Text(it, style = HQType.caption1, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        file.counts?.let { Text(it, style = HQType.footnote.copy(fontFeatureSettings = "tnum"), color = HQColors.label2, modifier = Modifier.padding(start = 8.dp)) }
        if (file.patch != null) Chevron()
    }
}

/** A check run's state mark: a check, a red cross, or the Working quarter ring (upstream `PullRequestCheckMark`). */
@Composable
fun PrCheckMark(state: PrChecks.State) {
    val ink = HQColors.label2
    Box(Modifier.size(16.dp), Alignment.Center) {
        when (state) {
            PrChecks.State.PASSED -> Icon(Icons.Rounded.Check, null, tint = ink, modifier = Modifier.size(15.dp))
            PrChecks.State.FAILED -> Icon(Icons.Rounded.Close, null, tint = HQColors.red, modifier = Modifier.size(15.dp))
            PrChecks.State.RUNNING -> Canvas(Modifier.size(11.dp)) {
                val w = 1.6.dp.toPx()
                val inset = Offset(w / 2, w / 2); val box = Size(size.width - w, size.height - w)
                drawArc(ink.copy(alpha = 0.32f), 0f, 360f, false, inset, box, style = Stroke(w))
                drawArc(ink, -90f, 90f, false, inset, box, style = Stroke(w, cap = StrokeCap.Round))
            }
        }
    }
}

private sealed class PinnedAction {
    data class Merge(val words: String, val ready: Boolean) : PinnedAction()
    data class Fix(val words: String) : PinnedAction()
}

private fun pinnedAction(card: PullRequestCard): PinnedAction? {
    card.actions.filterIsInstance<PullRequestCard.Action.AskToFixChecks>().firstOrNull()?.let { return PinnedAction.Fix(it.words) }
    card.actions.filterIsInstance<PullRequestCard.Action.AskToMerge>().firstOrNull()?.let {
        val ready = card.markState == PrStatus.State.OPEN && card.checksRow?.state.let { s -> s != PrChecks.State.FAILED && s != PrChecks.State.RUNNING }
        return PinnedAction.Merge(it.words, ready)
    }
    return null
}

/** The primary ask, pinned under the card: green Merge when ready, red Fix Checks while they fail; Open Chat beside it. */
@Composable
private fun PinnedBar(action: PinnedAction, card: PullRequestCard, chat: PrCardChat, openChat: (() -> Unit)?, ask: (String, String) -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    val green = if (LocalHQDark.current) Color(0xFF30D158) else Color(0xFF34C759)
    Column(Modifier.fillMaxWidth().background(SettingsColors.page)) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(HQColors.separator))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val (label, fill, ink, tag) = when (action) {
                is PinnedAction.Merge -> listOf(card.mergeTitle, if (action.ready) green else HQColors.tint, Color.White, "prcard.askToMerge")
                is PinnedAction.Fix -> listOf(card.fixChecksTitle, HQColors.red, Color.White, "prcard.askToFixChecks")
            }
            Box(Modifier.weight(1f).height(46.dp).clip(shape).background(fill as Color).tap {
                when (action) {
                    is PinnedAction.Merge -> ask(card.mergeConfirmTitle(chat.working), action.words)
                    is PinnedAction.Fix -> ask(card.fixChecksTitle, action.words)
                }
            }.testTag(tag as String), Alignment.Center) {
                Text(label as String, style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = ink as Color, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp))
            }
            if (openChat != null) Box(Modifier.height(46.dp).clip(shape).background(SettingsColors.card).border(0.75.dp, HQColors.separator, shape)
                .tap(onClick = openChat).padding(horizontal = 14.dp).testTag("prcard.openChat"), Alignment.Center) {
                Text("Open Chat", style = HQType.subheadline.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label)
            }
        }
    }
}

/** The runs of a pull request's checks: failed first, then running, then passed (the add-on's order). */
@Composable
private fun RunsPage(runs: List<PrChecks.Run>, onOpen: (String) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp).testTag("prcard.runs")) {
        SettingsGroup {
            runs.forEachIndexed { i, run ->
                val word = when (run.state) { PrChecks.State.PASSED -> "Passed"; PrChecks.State.FAILED -> "Failed"; PrChecks.State.RUNNING -> "Running" }
                Row(
                    Modifier.fillMaxWidth().let { m -> run.url?.let { u -> m.tap { onOpen(u) } } ?: m }.padding(horizontal = 16.dp, vertical = 11.dp)
                        .semantics(mergeDescendants = true) { contentDescription = "${run.name}, $word" }.testTag("prcard.run.$i"),
                    verticalAlignment = if (run.summary == null) Alignment.CenterVertically else Alignment.Top,
                ) {
                    PrCheckMark(run.state)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(run.name, style = HQType.body, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        run.summary?.let { Text(it, style = HQType.footnote, color = if (run.state == PrChecks.State.FAILED) HQColors.red else HQColors.label2, maxLines = 3) }
                    }
                    if (run.url != null) Icon(Icons.Rounded.NorthEast, null, tint = HQColors.label3, modifier = Modifier.padding(start = 8.dp).size(14.dp))
                }
            }
        }
    }
}

/** One file's diff; tapping a code line opens a comment box that sends a `file:line` comment to the chat's bot. */
@Composable
private fun DiffPage(file: PullRequestCard.FileRow, botName: String, onComment: (String) -> Unit) {
    val lines = remember(file.patch) { PullRequestDiffLines.parse(file.patch.orEmpty()) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var note by remember { mutableStateOf("") }
    val dark = LocalHQDark.current
    val green = if (dark) Color(0xFF30D158) else Color(0xFF248A3D)
    val red = HQColors.red
    val tint = HQColors.tint
    LazyColumn(Modifier.fillMaxSize().testTag("prcard.diffPage")) {
        item {
            Text(file.path, style = HQType.footnote.copy(fontFamily = FontFamily.Monospace), color = HQColors.label2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            Row(Modifier.padding(horizontal = 20.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.TouchApp, null, tint = HQColors.tintText, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text("Tap any line to send a comment to $botName.", style = HQType.caption1, color = HQColors.label2)
            }
            Spacer(Modifier.height(8.dp))
        }
        items(lines, key = { it.id }) { line ->
            val canComment = line.kind != PullRequestDiffLines.Kind.HUNK && line.number != null
            val picked = selected == line.id
            val bg = when {
                picked -> tint.copy(alpha = 0.18f)
                line.kind == PullRequestDiffLines.Kind.ADDED -> green.copy(alpha = 0.12f)
                line.kind == PullRequestDiffLines.Kind.REMOVED -> red.copy(alpha = 0.12f)
                line.kind == PullRequestDiffLines.Kind.HUNK -> tint.copy(alpha = 0.08f)
                else -> Color.Transparent
            }
            val ink = when (line.kind) {
                PullRequestDiffLines.Kind.ADDED -> green; PullRequestDiffLines.Kind.REMOVED -> red
                PullRequestDiffLines.Kind.HUNK -> HQColors.tintText; PullRequestDiffLines.Kind.CONTEXT -> HQColors.label
            }
            Column(Modifier.padding(horizontal = 14.dp).fillMaxWidth().background(SettingsColors.card)) {
                Row(
                    Modifier.fillMaxWidth().background(bg).let { if (canComment) it.tap { selected = if (picked) null else line.id; note = "" } else it }
                        .padding(horizontal = 10.dp, vertical = 5.dp).testTag("prcard.diffLine.${line.kind.name.lowercase()}.${line.number ?: line.id}"),
                ) {
                    Text(line.number?.toString() ?: "···", style = HQType.caption2.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Normal),
                        color = HQColors.label3, modifier = Modifier.width(30.dp))
                    Text(line.text, style = HQType.caption1.copy(fontFamily = FontFamily.Monospace), color = ink, modifier = Modifier.weight(1f))
                }
                if (picked && line.number != null) Column(Modifier.fillMaxWidth().background(tint.copy(alpha = 0.08f)).padding(10.dp).testTag("prcard.diffComment")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${file.name}:${line.number}", style = HQType.caption2.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold), color = HQColors.tintText, modifier = Modifier.weight(1f))
                        Text("Cancel", style = HQType.caption1, color = HQColors.label2, modifier = Modifier.tap { selected = null })
                    }
                    HQTextField(note, { note = it }, "Ask $botName about this line…", Modifier.padding(top = 8.dp).testTag("prcard.diffComment.field"), singleLine = false, minLines = 2, autoFocus = true)
                    val ready = note.isNotBlank()
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                        Row(Modifier.clip(CircleShape).background(if (ready) HQColors.tint else HQColors.label3).tap(enabled = ready) {
                            val message = PullRequestDiffLines.commentMessage(file.path, line.number, line.text, note)
                            selected = null; note = ""
                            onComment(message)
                        }.padding(horizontal = 12.dp, vertical = 8.dp).testTag("prcard.diffComment.send"), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Rounded.Send, null, tint = Color.White, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Send to $botName", style = HQType.caption1.copy(fontWeight = FontWeight.Bold), color = Color.White)
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(28.dp)) }
    }
}
