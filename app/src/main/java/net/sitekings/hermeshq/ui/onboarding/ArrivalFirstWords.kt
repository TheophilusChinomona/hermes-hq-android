package net.sitekings.hermeshq.ui.onboarding

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.cards.CardText
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.onboarding.FirstRun
import net.sitekings.hermeshq.onboarding.FirstRunCopy
import net.sitekings.hermeshq.settings.Haptics
import net.sitekings.hermeshq.ui.LocalChatColors
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass

/**
 * [first-run] The first run's last beat in the arriving bot's chat, after the hidden greeting (upstream
 * `App/Onboarding/Arrival/ArrivalFirstWords.swift`): three starters above the message bar at once, and once Hermes has
 * said hello in a chat still untouched, "Get a Ping When It's Done" while Android can still ask. Typing, a send or a
 * queued message ends it.
 */
class FirstWordsBeat(private val initialAssistant: String?, private val initialUser: String?) {
    var step by mutableStateOf(FirstRun.FirstWordsStep.STARTERS)
        private set
    /** The system can still be asked for notifications (and the card hasn't asked yet). */
    var canAsk by mutableStateOf(false)

    /** Follows the chat: the card shows once the greeting has landed; anything the person does ends the beat. */
    fun update(state: ChatSession.UiState, typed: String) {
        if (step == FirstRun.FirstWordsStep.DONE) return
        val engaged = typed.isNotEmpty() || state.queued.isNotEmpty() ||
            state.messages.lastOrNull { it.role == ChatMessage.Role.USER }?.id != initialUser
        val last = state.messages.lastOrNull()
        val replied = last != null && last.role == ChatMessage.Role.ASSISTANT && last.id != initialAssistant &&
            !last.pending && !CardText.streaming(last) && last.error == null
        when (FirstRun.firstWordsStep(replied, state.busy, engaged, canAsk)) {
            FirstRun.FirstWordsStep.DONE -> step = FirstRun.FirstWordsStep.DONE
            FirstRun.FirstWordsStep.PING -> if (step == FirstRun.FirstWordsStep.STARTERS) step = FirstRun.FirstWordsStep.PING
            FirstRun.FirstWordsStep.STARTERS -> Unit
        }
    }

    /** The card closed or answered: the starters stay. */
    fun closePing() {
        if (step != FirstRun.FirstWordsStep.PING) return
        canAsk = false
        step = FirstRun.FirstWordsStep.STARTERS
    }

    fun finish() { step = FirstRun.FirstWordsStep.DONE }

    companion object {
        /** Whether Android can still be asked: 13 and later, not allowed yet, and the card hasn't asked on this phone. */
        fun canAsk(context: android.content.Context): Boolean =
            Build.VERSION.SDK_INT >= 33 && !FirstRun.pingAsked &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    }
}

@Composable
fun ArrivalFirstWordsDock(beat: FirstWordsBeat, onPick: (String) -> Unit) {
    if (beat.step == FirstRun.FirstWordsStep.DONE) return
    val context = LocalContext.current
    val view = LocalView.current
    LaunchedEffect(beat) { beat.canAsk = FirstWordsBeat.canAsk(context) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            Haptics.success(context)
            view.announceForAccessibility(FirstRunCopy.PINGS_ON)
        }
        beat.closePing()
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).testTag("chat.firstRun"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (beat.step == FirstRun.FirstWordsStep.PING) {
            LaunchedEffect(Unit) {
                // Asked here, in context: from now on the card doesn't offer again.
                FirstRun.pingAsked = true
                view.announceForAccessibility("${FirstRunCopy.PING_TITLE}. ${FirstRunCopy.PING_BODY}")
            }
            PingCard(onTurnOn = { if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else beat.closePing() }, onClose = beat::closePing)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("chat.firstRun.starters"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FirstRunCopy.STARTERS.forEachIndexed { i, title ->
                val shape = RoundedCornerShape(50)
                Box(
                    Modifier.heightIn(min = 44.dp).glass(shape, elevation = 2.dp)
                        .clickable { Haptics.selection(context); onPick(title) }
                        .padding(horizontal = 16.dp, vertical = 10.dp).testTag("chat.firstRun.starter.$i"),
                    contentAlignment = Alignment.Center,
                ) { Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = HQColors.label, maxLines = 1) }
            }
        }
    }
}

@Composable
private fun PingCard(onTurnOn: () -> Unit, onClose: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(LocalChatColors.current.botBubble, RoundedCornerShape(20.dp))
            .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 8.dp).testTag("chat.firstRun.ping"),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Rounded.NotificationsActive, null, tint = HQColors.tint, modifier = Modifier.padding(top = 2.dp).size(22.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(FirstRunCopy.PING_TITLE, style = HQType.headline, color = HQColors.label)
                Text(FirstRunCopy.PING_BODY, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(top = 2.dp))
            }
            IconButton(onClick = onClose, modifier = Modifier.size(36.dp).testTag("chat.firstRun.ping.close")) {
                Icon(Icons.Rounded.Close, "Close", tint = HQColors.label2, modifier = Modifier.size(18.dp))
            }
        }
        TextButton(onClick = onTurnOn, modifier = Modifier.padding(start = 22.dp).testTag("chat.firstRun.ping.action")) {
            Text(FirstRunCopy.PING_ON, style = HQType.headline, color = HQColors.tint)
        }
    }
}
