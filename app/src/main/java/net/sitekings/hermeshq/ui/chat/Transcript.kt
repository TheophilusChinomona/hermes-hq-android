package net.sitekings.hermeshq.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.sitekings.hermeshq.chat.ChatTime
import net.sitekings.hermeshq.chat.ToolWords
import net.sitekings.hermeshq.chat.attachments.AttachmentHydration
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.ui.CodeBlock
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.MarkdownText
import net.sitekings.hermeshq.ui.attachments.MessageAttachments
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass

/** Tools the transcript never shows as steps (they have their own surfaces or say nothing useful). */
val SILENT_TOOLS = setOf("todo", "memory", "session_search", "clarify")

/** Centred day and time line between runs ("Today 9:14 AM"). */
@Composable
fun DaySeparator(text: String) {
    Text(
        text, style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp).semantics { contentDescription = text },
    )
}

/** "New Messages": where the unread replies start. */
@Composable
fun UnreadMarker() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(0.5.dp).background(HQColors.tint.copy(alpha = 0.6f)))
        Text("New Messages", style = HQType.caption1.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tintText, modifier = Modifier.padding(horizontal = 8.dp))
        Box(Modifier.weight(1f).height(0.5.dp).background(HQColors.tint.copy(alpha = 0.6f)))
    }
}

/** The ↓ glass circle over the transcript's bottom edge, with a count of new replies. */
@Composable
fun JumpButton(unseen: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(modifier) {
        Box(Modifier.size(40.dp).glass(CircleShape, 6.dp).clickable(onClick = onClick).semantics { contentDescription = "Jump to Latest" }, Alignment.Center) {
            Icon(Icons.Rounded.KeyboardArrowDown, null, tint = HQColors.label, modifier = Modifier.size(26.dp))
        }
        if (unseen > 0) Box(
            Modifier.align(Alignment.TopEnd).padding(start = 28.dp).clip(CircleShape).background(HQColors.tint).padding(horizontal = 5.dp, vertical = 1.dp),
        ) { Text(if (unseen > 99) "99+" else unseen.toString(), style = HQType.caption2, color = Color.White) }
    }
}

/** What a row can ask of the screen. */
class RowActions(
    val onTool: (Part.Tool) -> Unit,
    val onActivity: (List<Part.Tool>) -> Unit,
    val onRetry: (ChatMessage) -> Unit,
    val onRegenerate: () -> Unit,
    /** Your Tapback badge tapped (Message Reactions on): it comes off. */
    val onRemoveReaction: ((ChatMessage) -> Unit)? = null,
)

/**
 * One message (spec 03 §6, 1x-transcript): a system or slash line, or a bubble run. Tools render as an activity row
 * outside the bubble; reasoning as a Thinking row; the bubble's tail and its time
 * show on the last bubble of a run (a reply's time inside its bubble, bottom right).
 */
@Composable
fun MessageRow(
    m: ChatMessage, layout: ChatTime.Layout?, slashCommand: String?, highlight: Boolean, current: Boolean,
    latestReply: Boolean, actions: RowActions, onHold: (() -> Unit)?,
) {
    val colors = LocalChatColors.current
    val scale = LocalChatTextScale.current
    layout?.separator?.let { DaySeparator(it) }
    // [cards] Your tap right under the card it answers: the card shows the answer, so the bubble isn't drawn.
    val cards = net.sitekings.hermeshq.ui.chat.cards.LocalCards.current
    if (cards != null && m.id in cards.state.hiddenEchoes) return
    if (slashCommand != null) { SlashRow(slashCommand, m.text, onHold); return }
    if (net.sitekings.hermeshq.chat.SideTaskRow.isSideRow(m)) net.sitekings.hermeshq.chat.SideTaskRow.parse(m.text)?.let { SideResultRow(m, it); return }
    // [voice record] A live voice chat's words: one line that opens on them; the bot's NO_REPLY to it is not drawn.
    if (m.role == ChatMessage.Role.USER) net.sitekings.hermeshq.voice.VoiceChatRecord.parse(m.text)?.let { net.sitekings.hermeshq.ui.voice.VoiceRecordRow(m, it); return }
    if (m.role == ChatMessage.Role.ASSISTANT && !m.pending && m.error == null && m.parts.all { it is Part.Text && net.sitekings.hermeshq.voice.SilentWords.isMarker(it.text) } && m.parts.isNotEmpty()) return
    if (m.systemNotice || m.role == ChatMessage.Role.SYSTEM) {
        // [alerts] A plugin card with an alert directive is an alert card, not a notice line.
        TranscriptCards.pluginAlert(m)?.let { card ->
            Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 3.dp)) { TranscriptCards.Draw(card, m) }
            return
        }
        Text(
            m.text, color = colors.secondaryText, fontSize = (13 * scale).sp, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 6.dp),
        )
        return
    }
    val mine = m.role == ChatMessage.Role.USER
    val endsRun = layout?.endsRun ?: true
    val hold = onHold?.let { open -> Modifier.pointerInput(m.id) { detectTapGestures(onLongPress = { open() }) } } ?: Modifier
    val find = if (highlight) Modifier.background(HQColors.tint.copy(alpha = if (current) 0.22f else 0.1f), RoundedCornerShape(12.dp)) else Modifier
    Column(
        Modifier.fillMaxWidth().then(find).then(hold).padding(horizontal = 10.dp, vertical = if (layout?.joinsAbove == true) 1.dp else 3.dp),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        m.deliveryFrom?.let { Text("From $it", fontSize = 12.sp, color = colors.secondaryText, modifier = Modifier.padding(horizontal = 8.dp)) }
        if (mine) MessageAttachments(m)
        val hideText = mine && AttachmentHydration.hidesText(m)
        var run = ArrayList<Part.Tool>()
        val blocks = ArrayList<Any>()
        // [cards] An ask, a draft or an alert is its own card, whatever else the run holds; the stock "card is ready"
        // words beside it are left out once the reply has settled.
        val drawn = if (mine) emptyList() else TranscriptCards.cards(m)
        val drawnIds = drawn.mapTo(HashSet()) { it.callId }
        // [alerts] A settled reply with no card of its own: words that are a forwarded notification draw as cards.
        val readsText = !mine && net.sitekings.hermeshq.chat.cards.MessageAlertCards.readsText(m)
        for ((index, p) in m.parts.withIndex()) {
            val fromText = if (p is Part.Text) TranscriptCards.textBlocks(m, index, p.text, readsText,
                cards?.isOpen(net.sitekings.hermeshq.chat.cards.MessageAlertCards.originalKey(m.id, index)) == true) else null
            if (fromText != null) {
                if (run.isNotEmpty()) { blocks.add(run); run = ArrayList() }
                blocks.addAll(fromText)
                continue
            }
            if (p is Part.Tool) {
                val card = if (p.toolCallId in drawnIds) drawn.first { it.callId == p.toolCallId } else null
                when {
                    card != null -> {
                        if (run.isNotEmpty()) { blocks.add(run); run = ArrayList() }
                        blocks.add(card)
                    }
                    TranscriptCards.isRepeatedAlert(p, drawn) -> Unit
                    p.toolName !in SILENT_TOOLS -> run.add(p)
                }
            } else {
                if (p is Part.Text && !mine && TranscriptCards.isBoilerplate(m, drawn, p.text)) continue
                if (run.isNotEmpty()) { blocks.add(run); run = ArrayList() }
                blocks.add(p)
            }
        }
        if (run.isNotEmpty()) blocks.add(run)
        val lastText = blocks.indexOfLast { it is Part.Text && it.text.isNotBlank() }
        val time = if (endsRun && !m.pending) ChatTime.time(m)?.let { ChatTime.clock(it) } else null
        blocks.forEachIndexed { i, b ->
            @Suppress("UNCHECKED_CAST")
            when (b) {
                is Part.Text -> if (b.text.isNotBlank() && !hideText && !net.sitekings.hermeshq.ui.voice.MemoBubbleIfMemo(b.text, mine, m)) { // [voice] memo bubble
                    val tail = endsRun && i == lastText
                    ParityBubble(mine, tail) { inks ->
                        if (mine) Text(net.sitekings.hermeshq.chat.cards.CardWire.bubbleWords(b.text) ?: b.text, color = colors.onUserBubble, style = HQType.body.copy(fontSize = HQType.body.fontSize * scale, lineHeight = HQType.body.lineHeight * scale))
                        else Column {
                            MarkdownText(b.text, colors.onBotBubble, streaming = b.open, linkColor = inks.link, secondaryColor = inks.secondary)
                            if (tail && time != null && !b.open) Text(time, style = HQType.caption2.copy(fontWeight = FontWeight.Normal), color = inks.secondary, modifier = Modifier.align(Alignment.End).padding(top = 2.dp))
                        }
                    }
                }
                is Part.Reasoning -> ReasoningRow(b)
                is TranscriptCards.Card -> TranscriptCards.Draw(b, m)
                is ArrayList<*> -> ActivityRow(b as List<Part.Tool>, actions)
            }
        }
        ReactionChips(m, mine, net.sitekings.hermeshq.ui.menus.LocalBotName.current,
            onTapMine = if (LocalChatLook.current.reactions) actions.onRemoveReaction?.let { f -> { f(m) } } else null)
        if (m.unconfirmed) Text("Couldn’t confirm delivery", fontSize = 12.sp, color = colors.attention, modifier = Modifier.padding(horizontal = 8.dp))
        m.error?.let { err ->
            Row(Modifier.padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ErrorOutline, null, tint = colors.danger, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text(err, fontSize = 13.sp, color = colors.danger, modifier = Modifier.weight(1f, fill = false))
                val retry = if (mine) "Send Again" else if (latestReply) "Try Again" else null
                if (retry != null) Text(
                    retry, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tintText,
                    modifier = Modifier.padding(start = 8.dp).clip(CircleShape).clickable { if (mine) actions.onRetry(m) else actions.onRegenerate() }.padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun ReasoningRow(r: Part.Reasoning) {
    var open by remember { mutableStateOf(false) }
    val colors = LocalChatColors.current
    Column(Modifier.padding(horizontal = 8.dp, vertical = 3.dp).clip(RoundedCornerShape(10.dp)).clickable { open = !open }.padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (r.open) ActivityDots(colors.secondaryText)
            else Icon(Icons.Outlined.Lightbulb, null, tint = colors.secondaryText, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (r.open) "Thinking…" else "Thought", style = HQType.subheadline, color = colors.secondaryText)
            Icon(if (open) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(18.dp))
        }
        if (open || r.open) Text(
            if (open) r.text else r.text.takeLast(240).lines().takeLast(3).joinToString("\n"),
            style = HQType.footnote, color = colors.secondaryText, maxLines = if (open) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 25.dp, top = 4.dp),
        )
    }
}

/** One capsule per contiguous run, in its original place. Its details use the existing row actions. */
@Composable
private fun ActivityRow(tools: List<Part.Tool>, actions: RowActions) {
    val colors = LocalChatColors.current
    val active = ActivityPresentation.current(tools)
    val link = if (active != null) activityLinkNotice() else null
    val outcomes = ActivityPresentation.outcomes(tools)
    val total = ActivityPresentation.total(tools)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp).activityPlate(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClickLabel = "Show steps") {
                if (tools.size == 1) actions.onTool(tools[0]) else actions.onActivity(tools)
            }
            .defaultMinSize(minHeight = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp)
            .semantics { if (active != null) stateDescription = link ?: "In progress" else if (outcomes == null) stateDescription = "Completed" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            active != null && link == null -> ActivityDots()
            active != null -> Icon(Icons.Rounded.Schedule, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
            tools.any { ActivityPresentation.status(it) == ActivityPresentation.Status.FAILED } ->
                Icon(Icons.Rounded.ErrorOutline, null, tint = colors.danger, modifier = Modifier.size(18.dp))
            tools.any { ActivityPresentation.status(it) == ActivityPresentation.Status.STOPPED } ->
                Icon(Icons.Rounded.Cancel, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
            outcomes != null -> Icon(Icons.Rounded.ErrorOutline, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
            else -> Icon(Icons.Rounded.CheckCircle, null, tint = colors.success, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        val title = if (active != null) link ?: ActivityPresentation.activeLabel(active) else ActivityPresentation.stepCount(tools.size)
        Column(Modifier.weight(1f)) {
            Text(title, style = HQType.subheadline.copy(fontWeight = FontWeight.Medium), color = HQColors.label,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (active == null && outcomes != null) Text(outcomes, style = HQType.footnote, color = HQColors.label)
        }
        if (active != null) LiveStepDuration(active, connected = link == null, modifier = Modifier.padding(start = 6.dp))
        else if (total != null) ActivityDuration(total, Modifier.padding(start = 6.dp).semantics { contentDescription = "Total step time: $total" })
        Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label2, modifier = Modifier.padding(start = 4.dp).size(18.dp))
    }
}

/** A typed command's answer: the command, then its output in a card (spec 1x-menus §8.4). */
@Composable
private fun SlashRow(command: String, output: String, onHold: (() -> Unit)?) {
    val colors = LocalChatColors.current
    val error = output.startsWith("error:")
    val hold = onHold?.let { open -> Modifier.pointerInput(command + output.hashCode()) { detectTapGestures(onLongPress = { open() }) } } ?: Modifier
    Column(Modifier.fillMaxWidth().then(hold).padding(horizontal = 12.dp, vertical = 4.dp)) {
        Text(command, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace), color = HQColors.label2, modifier = Modifier.padding(start = 4.dp, bottom = 3.dp))
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.codeBackground).heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (output == "Running…" || output.endsWith("…") && output.length < 60) Row(verticalAlignment = Alignment.CenterVertically) {
                // Slash output is arbitrary prose; its punctuation doesn't prove the command is still live.
                ActivityDots(colors.secondaryText, animate = false)
                Spacer(Modifier.width(8.dp))
                Text(output, style = HQType.footnote, color = colors.secondaryText)
            } else Text(
                output, fontFamily = FontFamily.Monospace, fontSize = (13 * LocalChatTextScale.current).sp, lineHeight = 18.sp,
                color = if (error) colors.danger else HQColors.label,
            )
        }
    }
}

/** Every step of a run (the activity detail sheet): each with its status, title and, opened, its command and output. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivitySheet(tools: List<Part.Tool>, onDismiss: () -> Unit) {
    val outcomes = ActivityPresentation.outcomes(tools)
    val total = ActivityPresentation.total(tools)
    val active = ActivityPresentation.current(tools)
    val notice = if (active != null) activityLinkNotice() else null
    HQSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            SheetHeader("Steps", onDismiss)
            val detail = listOfNotNull(ActivityPresentation.stepCount(tools.size), total?.let { "$it total step time" }, outcomes).joinToString(" · ")
            Text(detail, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp), textAlign = TextAlign.Center)
            if (active != null) Text(
                listOfNotNull(notice, "Showing steps as they were when opened.").joinToString("\n"),
                style = HQType.footnote, color = HQColors.label2, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
            tools.forEach { t -> key(t.toolCallId) { StepItem(t, startOpen = tools.size == 1) } }
        }
    }
}

@Composable
private fun StepItem(t: Part.Tool, startOpen: Boolean) {
    val colors = LocalChatColors.current
    val status = ActivityPresentation.status(t)
    var open by remember(t.toolCallId) { mutableStateOf(startOpen) }
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).activityPlate(RoundedCornerShape(14.dp))) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (open) "Hide step details" else "Show step details") { open = !open }
                .defaultMinSize(minHeight = 48.dp).padding(horizontal = 12.dp, vertical = 8.dp)
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (status) {
                ActivityPresentation.Status.RUNNING -> Icon(Icons.Rounded.Schedule, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
                ActivityPresentation.Status.FAILED -> Icon(Icons.Rounded.ErrorOutline, null, tint = colors.danger, modifier = Modifier.size(18.dp))
                ActivityPresentation.Status.STOPPED -> Icon(Icons.Rounded.Cancel, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
                ActivityPresentation.Status.UNAVAILABLE -> Icon(Icons.Rounded.ErrorOutline, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
                ActivityPresentation.Status.DONE -> Icon(Icons.Rounded.CheckCircle, null, tint = colors.success, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(if (status == ActivityPresentation.Status.RUNNING) ActivityPresentation.activeLabel(t) else ToolWords.title(t, live = false),
                    style = HQType.subheadline, color = HQColors.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (status == ActivityPresentation.Status.RUNNING) "In progress when opened" else status.label,
                    style = HQType.footnote, color = HQColors.label2)
            }
            if (status != ActivityPresentation.Status.RUNNING) ActivityPresentation.seconds(t)?.let {
                ActivityDuration(ActivityPresentation.formatTime(it.toLong()), Modifier.padding(start = 6.dp))
            }
            Icon(if (open) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
        }
        t.outputRisk?.let { Text(it, color = colors.danger, fontSize = 13.sp, modifier = Modifier.padding(start = 40.dp, end = 12.dp, bottom = 8.dp)) }
        if (open) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
            ToolWords.details(t).forEach { (label, body) ->
                Text(label, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = HQColors.label2, modifier = Modifier.padding(top = 6.dp, bottom = 4.dp))
                CodeBlock(if (label == "Command") "sh" else if (label == "Changes") "diff" else "", body.take(20_000))
            }
        }
    }
}

/** Select Text: the readable text, selectable (spec 1x §9.2). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelectTextSheet(text: String, onCopy: (String) -> Unit, onDismiss: () -> Unit) {
    HQSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Copy All", style = HQType.body, color = HQColors.tintText, modifier = Modifier.clip(CircleShape).clickable { onCopy(text) }.padding(8.dp))
                Text("Select Text", style = HQType.headline, color = HQColors.label)
                Text("Done", style = HQType.body.copy(fontWeight = FontWeight.SemiBold), color = HQColors.tintText, modifier = Modifier.clip(CircleShape).clickable(onClick = onDismiss).padding(8.dp))
            }
            Box(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
                SelectionContainer { Text(text, style = HQType.body, color = HQColors.label) }
            }
        }
    }
}
