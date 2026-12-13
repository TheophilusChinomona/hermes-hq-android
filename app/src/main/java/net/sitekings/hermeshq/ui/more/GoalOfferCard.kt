package net.sitekings.hermeshq.ui.more

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.TrackChanges
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import net.sitekings.hermeshq.more.Goal
import net.sitekings.hermeshq.more.GoalOfferButton
import net.sitekings.hermeshq.more.GoalOffers
import net.sitekings.hermeshq.more.TodoDates
import net.sitekings.hermeshq.more.TodoOffer
import net.sitekings.hermeshq.more.TodoWords
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.kit.ActivitySpinner
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap
import java.time.Instant
import java.time.ZoneId

/**
 * A goal's offer (upstream `GoalOfferCard`): on Today (one at a time) and on the goal's page. Its head, what it says,
 * what a plan rests on and also sets, the milestones and this week's tasks (three of each, "N more ›" for the rest),
 * then the buttons, or once answered one line with Undo.
 */
@Composable
internal fun GoalOfferCard(
    offer: TodoOffer,
    goal: Goal?,
    botName: (String?) -> String,
    busy: Boolean,
    zone: ZoneId,
    tap: (GoalOfferButton) -> Unit,
    undo: () -> Unit,
) {
    var whole by remember(offer.id) { mutableStateOf(false) }
    val dark = LocalHQDark.current
    val good = SysColors.green(dark)
    val now = Instant.now()
    val added = offer.state == "accepted"
    val gone = offer.state == "undone" || offer.state == "declined"
    val past = offer.answeredAt?.let { TodoDates.moment(it) }?.let { now.epochSecond - it.epochSecond > 86_400 } == true
    val foot = GoalOffers.foot(offer, past)
    val shown = if (whole) Int.MAX_VALUE else GoalOffers.SHOWN

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (offer.kind == "checkin") {
            val head = GoalOffers.checkinHead(offer, goal, botName, zone)
            val parts = head.split(" · ", limit = 2)
            Text(buildAnnotatedString {
                withStyle(SpanStyle(color = HQColors.tintText, fontWeight = FontWeight.SemiBold)) { append(parts.first()) }
                if (parts.size > 1) withStyle(SpanStyle(color = HQColors.label2)) { append(" · " + parts[1]) }
            }, style = HQType.footnote, maxLines = 1)
        }
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Outlined.TrackChanges, null, tint = goalTint(goal?.tint), modifier = Modifier.padding(top = 2.dp).size(16.dp))
            Spacer(Modifier.width(8.dp))
            val spoken = GoalOffers.spoken(offer, goal, botName)
            Text(buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = HQColors.label)) { append(offer.title.ifEmpty { goal?.title ?: "A goal" }) }
                if (offer.kind != "checkin") withStyle(SpanStyle(color = HQColors.label2, fontSize = HQType.footnote.fontSize)) { append("  " + GoalOffers.tag(offer)) }
            }, style = HQType.subheadline, modifier = Modifier.semantics { heading(); contentDescription = spoken })
        }
        val words = when (offer.kind) { "checkin" -> offer.summary; "goal" -> offer.why; else -> "" }
        if (words.isNotEmpty()) Text(words, style = HQType.footnote, color = HQColors.label)
        val builtOn = GoalOffers.builtOn(offer)
        if (builtOn.isNotEmpty()) Section(GoalOffers.BUILT_ON_HEADER) {
            builtOn.forEach { Text(it, style = HQType.footnote, color = HQColors.label2, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        val setup = GoalOffers.setupRows(offer, now, zone)
        if (setup.isNotEmpty()) Section(GoalOffers.SETUP_HEADER) {
            setup.forEach { row ->
                Row(Modifier.padding(vertical = 2.dp)) {
                    Text(row.label, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.widthIn(min = 58.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(row.value, style = HQType.footnote, color = if (gone) HQColors.label2 else HQColors.label,
                        textDecoration = if (gone) TextDecoration.LineThrough else null, maxLines = 2)
                }
            }
        }
        if (offer.milestones.isNotEmpty()) Section(GoalOffers.milestoneCount(offer.milestones.size)) {
            offer.milestones.take(shown).forEach { m ->
                Line(m.title, milestone = true, added = added, gone = gone, good = good) { dayOf(m.due, now, zone)?.let { Trail(it) } }
            }
            if (offer.milestones.size > shown) More(offer.milestones.size - shown) { whole = true }
        }
        if (offer.tasks.isNotEmpty()) Section(when (offer.kind) { "tasks" -> null; "checkin" -> "This Week"; else -> "This Week · ${GoalOffers.count(offer.tasks.size)}" }) {
            offer.tasks.take(shown).forEach { t ->
                Line(t.title, milestone = false, added = added, gone = gone, good = good) {
                    val bot = t.botFor(offer)
                    val day = dayOf(t.due, now, zone)
                    Trail(if (bot != null) botName(bot) else day?.let { "You · $it" } ?: "You")
                }
            }
            if (offer.tasks.size > shown) More(offer.tasks.size - shown) { whole = true }
        }
        val main = foot.main
        if (main != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf(main) + foot.others).forEach { b ->
                    Row(Modifier.weight(1f).heightIn(min = 36.dp).clip(CircleShape).background(if (b.main) HQColors.tint else HQColors.fill3)
                        .tap(enabled = !busy) { tap(b) }.padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        if (busy && b.main) { ActivitySpinner(Modifier.size(14.dp), color = Color.White, strokeWidth = 1.5.dp); Spacer(Modifier.width(6.dp)) }
                        Text(b.title, style = HQType.subheadline.copy(fontWeight = if (b.main) FontWeight.SemiBold else FontWeight.Normal),
                            color = if (b.main) Color.White else HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                    }
                }
            }
            foot.quiet?.let { q ->
                Text(q.title, style = HQType.footnote, color = HQColors.label2, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().tap(enabled = !busy) { tap(q) }.padding(vertical = 4.dp))
            }
        } else {
            Row(Modifier.fillMaxWidth().heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) {
                if (foot.good) { Icon(Icons.Filled.CheckCircle, null, tint = good, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
                Text(foot.line ?: "Answered", style = HQType.subheadline.copy(fontWeight = if (foot.good) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (foot.good) good else HQColors.label2, maxLines = 2, modifier = Modifier.weight(1f))
                if (foot.undo) Text("Undo", style = HQType.subheadline, color = HQColors.tintText,
                    modifier = Modifier.tap(enabled = !busy, onClick = undo).padding(horizontal = 6.dp, vertical = 4.dp))
            }
        }
        if (offer.kind == "tasks") GoalOffers.leadNote(offer, goal, botName)?.let {
            Text(it, style = HQType.caption1, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }
    }
}

private fun dayOf(due: String?, now: Instant, zone: ZoneId): String? = TodoDates.due(due, zone)?.let { TodoWords.day(it.date, now, zone) }

@Composable
private fun Section(header: String?, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        header?.let { Text(it.uppercase(), style = HQType.caption2.copy(fontWeight = FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.semantics { heading() }) }
        content()
    }
}

/** A milestone's or task's line: an empty box or ring while it waits, a plus once taken (added, not done). */
@Composable
private fun Line(title: String, milestone: Boolean, added: Boolean, gone: Boolean, good: Color, trail: @Composable () -> Unit) {
    Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(when {
            milestone && added -> Icons.Filled.AddBox
            milestone -> Icons.Outlined.CropSquare
            added -> Icons.Filled.AddCircle
            else -> Icons.Outlined.Circle
        }, null, tint = if (added) good else HQColors.label3, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, style = HQType.footnote, color = if (gone) HQColors.label2 else HQColors.label, textDecoration = if (gone) TextDecoration.LineThrough else null,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        trail()
    }
}

@Composable
private fun Trail(words: String) = Text(words, style = HQType.caption1, color = HQColors.label2, maxLines = 1)

@Composable
private fun More(n: Int, open: () -> Unit) =
    Text("$n more ›", style = HQType.caption1, color = HQColors.label2, modifier = Modifier.padding(start = 24.dp).tap(onClick = open).padding(vertical = 2.dp))
