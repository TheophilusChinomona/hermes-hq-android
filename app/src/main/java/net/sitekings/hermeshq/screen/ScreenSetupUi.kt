package net.sitekings.hermeshq.screen

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowCircleDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

/**
 * One bot's Mac setup card state (upstream `ScreenSetupCard`): Set Up / Enable Control with Hermes, Check Setup, and the
 * lines under them. The request runs in a scope of its own, so it finishes when the Screen closes under it.
 */
class ScreenSetupState(
    /** The gateway account and bot this card is for (null: not connected). */
    private val key: String?,
    private val request: suspend (resume: Boolean) -> ScreenSetupError?,
    private val check: suspend () -> String,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    constructor(model: AppModel, profile: String, context: Context, screen: ScreenController?) : this(
        key = model.connection?.http?.account?.key?.let { ScreenSetupLedger.key(it, profile) },
        request = { resume ->
            val assets = context.applicationContext.assets
            ScreenSetupRequest.request(model, profile, resume) { assets.open(ScreenSetupBundle.ASSET) }
        },
        check = { screen?.checkSetup() ?: throw IllegalStateException("Not connected to your gateway.") },
    )

    var busy by mutableStateOf(false)
        private set
    var checking by mutableStateOf(false)
        private set
    /** Setup was already requested for this bot in this run. */
    var requested by mutableStateOf(key?.let(ScreenSetupLedger::requested) == true)
        private set
    var message by mutableStateOf(if (requested) ScreenSetupCopy.REQUESTED else null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun setup(controlOnly: Boolean) {
        if (busy || checking) return
        busy = true; error = null
        scope.launch {
            val failure = try { request(requested || controlOnly) } catch (e: CancellationException) { throw e } catch (_: Exception) { ScreenSetupError.Installer(null) }
            busy = false
            if (failure != null) error = failure.message
            else { requested = true; message = ScreenSetupCopy.REQUESTED }
        }
    }

    fun checkSetup() {
        if (busy || checking) return
        checking = true; error = null
        scope.launch {
            try { message = check() } catch (e: CancellationException) { throw e } catch (e: Exception) { error = ScreenWire.message(e) }
            checking = false
        }
    }

    companion object {
        /** A live Mac screen whose input isn't ready: the Enable Screen Control row. */
        fun offersControl(status: ScreenStatus?, mac: MacScreen?): Boolean = status?.isMac == true && mac?.inputReady != true
    }
}

/** The Mac setup card (§5.13): the heading, three short points, the buttons, then the update, message and error lines. */
@Composable
fun ScreenSetupCard(state: ScreenSetupState, controlOnly: Boolean, needsUpdate: Boolean = false, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(net.sitekings.hermeshq.settings.SettingsColors.card).padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(if (controlOnly) "screen.setup.card.control" else "screen.setup.card"),
    ) {
        Text(ScreenSetupCopy.heading(controlOnly), style = HQType.headline, color = HQColors.label,
            modifier = Modifier.padding(vertical = 12.dp).semantics { heading() }.testTag("screen.setup.heading"))
        ScreenSetupCopy.points.forEachIndexed { i, point ->
            Row(Modifier.padding(bottom = 12.dp).testTag("screen.setup.point.$i"), verticalAlignment = Alignment.Top) {
                Icon(
                    when (i) { 0 -> Icons.Outlined.ArrowCircleDown; 1 -> Icons.Outlined.CheckCircle; else -> Icons.Rounded.Warning },
                    null, tint = if (point.warning) HQColors.orange else HQColors.tint, modifier = Modifier.padding(top = 1.dp).size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = HQColors.label)) { append(point.lead) }
                    append(point.rest)
                }, style = HQType.subheadline, color = HQColors.label2)
            }
        }
        Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val idle = !state.busy && !state.checking
            SetupButton(ScreenSetupCopy.primary(state.requested, controlOnly, state.busy), prominent = true, busy = state.busy, enabled = idle,
                tag = "screen.setup.primary") { state.setup(controlOnly) }
            SetupButton(ScreenSetupCopy.check(state.checking), prominent = false, busy = state.checking, enabled = idle,
                tag = "screen.setup.check") { state.checkSetup() }
        }
        if (needsUpdate) Line(ScreenSetupCopy.UPDATE, HQColors.label2, "screen.setup.update")
        state.message?.let { Line(it, HQColors.label, "screen.setup.message") }
        state.error?.let { Line(it, HQColors.red, "screen.setup.error") }
    }
}

@Composable
private fun Line(text: String, color: Color, tag: String) {
    Text(text, style = HQType.subheadline, color = color, modifier = Modifier.padding(vertical = 12.dp).testTag(tag))
}

@Composable
private fun SetupButton(text: String, prominent: Boolean, busy: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val fill = if (prominent) HQColors.tint else HQColors.tint.copy(alpha = 0.14f)
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(CircleShape).background(if (enabled || busy) fill else fill.copy(alpha = 0.4f))
            .tap(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp).testTag(tag),
        Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(16.dp), color = if (prominent) Color.White else HQColors.tint)
                Spacer(Modifier.width(8.dp))
            }
            Text(text, style = HQType.body.copy(fontWeight = FontWeight.SemiBold), color = if (prominent) Color.White else HQColors.tint)
        }
    }
}

/** Enable Screen Control: the control-only card as a sheet over a live Mac Screen, so it never covers the picture (§5.9). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ScreenControlSetupSheet(state: ScreenSetupState, onClose: () -> Unit) {
    HQSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp).testTag("screen.setup.sheet")) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(ScreenSetupCopy.SHEET_TITLE, style = HQType.headline, color = HQColors.label, modifier = Modifier.weight(1f))
                Text("Done", style = HQType.headline, color = HQColors.tint, modifier = Modifier.tap(onClick = onClose).padding(12.dp))
            }
            ScreenSetupCard(state, controlOnly = true, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        }
    }
}
