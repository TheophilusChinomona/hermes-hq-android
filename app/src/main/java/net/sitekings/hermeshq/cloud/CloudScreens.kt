package net.sitekings.hermeshq.cloud

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.RemoveCircle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocalOffer
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.settings.BarButton
import net.sitekings.hermeshq.settings.CARD_CORNER
import net.sitekings.hermeshq.settings.ConfirmDialog
import net.sitekings.hermeshq.settings.SettingsColors
import net.sitekings.hermeshq.settings.TextEditDialog
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.kit.ActivitySpinner
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQType

// Hermes Cloud's screens (iOS CloudGatewayScreens.swift, CloudAgentScreens.swift): one root that follows the model's
// phase (welcome, your agents or the first agent's form, progress, ready, failed) and the New Agent, agent and Delete
// pages pushed over it, on iOS's grouped page with its rounded cards.

private val GUTTER = 20.dp
private val GREEN = Color(0xFF34C759)

/** The face these screens wear: a dot-matrix head like a new bot's, the same on every phone. */
private val MASCOT = Head.default("hermes-cloud")

private fun Modifier.cloudCard(): Modifier = this

@Composable
private fun Modifier.card(): Modifier = this.fillMaxWidth().clip(RoundedCornerShape(CARD_CORNER)).background(SettingsColors.card)

/** The sheet: its bar (Cancel or Back, the page's title, ⋯) over the page the model is on. */
@Composable
fun CloudPage(model: CloudModel, demo: Boolean, onClose: () -> Unit, openUrl: (String) -> Unit) {
    val top = model.routes.lastOrNull()
    val title = when (top) {
        CloudModel.Route.Compose -> CloudCopy.NEW_AGENT
        is CloudModel.Route.Agent -> model.agent(top.id)?.name ?: CloudCopy.TITLE
        is CloudModel.Route.Delete -> CloudCopy.DELETE_TITLE
        is CloudModel.Route.Resize -> CloudCopy.CHANGE_SIZE
        is CloudModel.Route.Variables -> CloudCopy.VARIABLES
        null -> CloudCopy.TITLE
    }
    val modal = model.phase in setOf(CloudModel.Phase.SIGNING_IN, CloudModel.Phase.WORKING, CloudModel.Phase.SUCCESS)
    Column(Modifier.fillMaxSize().background(SettingsColors.page)) {
        Box(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 6.dp).heightIn(min = 48.dp)) {
            Box(Modifier.align(Alignment.CenterStart)) {
                if (top == null) BarButton("Cancel", enabled = model.closable, onClick = onClose)
                else GlassCircleButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "Back", onClick = model::back)
            }
            Text(title, style = HQType.headline, color = HQColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 96.dp))
            if (model.signedIn && !demo) Box(Modifier.align(Alignment.CenterEnd)) {
                var open by remember { mutableStateOf(false) }
                if (!modal) GlassCircleButton(Icons.Rounded.MoreHoriz, "More") { open = true }
                HQMenu(open, { open = false }) {
                    HQMenuItem(CloudCopy.MANAGE, Icons.Rounded.OpenInNew) { open = false; openUrl(Portal.AGENTS_PAGE) }
                    if (!CloudCopy.storeBuild) HQMenuItem(CloudCopy.PRICES, Icons.Rounded.LocalOffer) { open = false; openUrl(Portal.NEW_AGENT_PAGE) }
                    HQMenuItem(CloudCopy.SIGN_OUT, Icons.AutoMirrored.Rounded.Logout, destructive = true) { open = false; model.signOut() }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                demo -> DemoView()
                top == CloudModel.Route.Compose -> ComposeView(model, first = false, openUrl)
                top is CloudModel.Route.Agent -> model.agent(top.id)?.let { AgentPage(model, it, openUrl) }
                top is CloudModel.Route.Delete -> model.agent(top.id)?.let { DeletePage(model, it) }
                top is CloudModel.Route.Resize -> model.agent(top.id)?.let { ResizePage(model, it) }
                top is CloudModel.Route.Variables -> model.agent(top.id)?.let { VariablesPage(model, it) }
                else -> when (model.phase) {
                    CloudModel.Phase.START, CloudModel.Phase.SIGNING_IN -> WelcomeView(model)
                    CloudModel.Phase.LOADING -> Centered {
                        Hero(72.dp, working = true)
                        Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            ActivitySpinner(Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(CloudCopy.LOADING, style = HQType.subheadline, color = HQColors.label2)
                        }
                    }
                    CloudModel.Phase.HOME -> if (model.agents.isEmpty()) ComposeView(model, first = true, openUrl) else HomeView(model)
                    CloudModel.Phase.WORKING -> ProgressView(model)
                    CloudModel.Phase.SUCCESS -> ReadyView(model)
                    CloudModel.Phase.FAILED -> FailedView(model, openUrl)
                }
            }
        }
    }
}

// ---- Pieces ----------------------------------------------------------------------------------------------------

@Composable
private fun Hero(size: Dp, working: Boolean = false, head: Head = MASCOT, profile: String = "hermes-cloud") {
    HeadView(head, size, working = working, profile = profile)
}

/** A page that scrolls, with its buttons pinned under it (iOS's action bar). */
@Composable
private fun Paged(bar: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().imePadding()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = GUTTER, vertical = 12.dp), content = content)
        if (bar != null) Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = GUTTER, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp), content = bar,
        )
    }
}

@Composable
private fun Centered(bar: (@Composable ColumnScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) =
    Paged(bar) {
        Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, content = content)
    }

@Composable
private fun CloudButton(title: String, prominent: Boolean = true, enabled: Boolean = true, destructive: Boolean = false, onClick: () -> Unit) {
    val ink = if (destructive) HQColors.red else HQColors.tint
    Box(
        Modifier.fillMaxWidth().widthIn(max = 460.dp).height(50.dp).clip(CircleShape)
            .background(if (prominent) ink.copy(alpha = if (enabled) 1f else 0.4f) else HQColors.fill3)
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(title, style = HQType.headline, color = if (prominent) Color.White else ink.copy(alpha = if (enabled) 1f else 0.4f))
    }
}

@Composable
private fun Label(text: String, top: Dp = 0.dp) {
    Text(text, style = HQType.subheadline.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = HQColors.label2,
        modifier = Modifier.padding(start = 16.dp, top = top, bottom = 6.dp))
}

@Composable
private fun Tile(icon: ImageVector, tint: Color = HQColors.tint) {
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)).background(tint.copy(alpha = 0.14f)), Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(21.dp))
    }
}

@Composable
private fun Hairline(start: Dp = 16.dp) {
    Box(Modifier.padding(start = start).fillMaxWidth().height(0.5.dp).background(HQColors.separator))
}

@Composable
private fun PointRow(icon: ImageVector, title: String, text: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.Top) {
        Tile(icon)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = HQType.headline, color = HQColors.label)
            Text(text, style = HQType.subheadline, color = HQColors.label2)
        }
    }
}

@Composable
private fun Heading(text: String, big: Boolean = false, top: Dp = 0.dp) {
    Text(text, style = if (big) HQType.largeTitle else HQType.title2, color = HQColors.label, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = top).semantics { heading() })
}

@Composable
private fun Lead(text: String, top: Dp = 6.dp, color: Color = HQColors.label2) {
    Text(text, style = HQType.subheadline, color = color, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = top))
}

/** "4:05 so far", ticking. */
@Composable
private fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); now = System.currentTimeMillis() } }
    return now
}

private fun statusColor(agent: CloudAgent): Color = when {
    agent.isReady -> GREEN
    agent.isFailed -> Color(0xFFFF3B30)
    agent.isStopped -> Color(0xFF8E8E93)
    else -> Color(0xFFFF9500)
}

// ---- Demo ------------------------------------------------------------------------------------------------------

@Composable
private fun DemoView() = Centered {
    Hero(84.dp)
    Heading(CloudCopy.HEADING, big = true, top = 16.dp)
    Lead(CloudCopy.DEMO, top = 10.dp)
}

// ---- Welcome ---------------------------------------------------------------------------------------------------

private val POINT_ICONS = listOf(Icons.Rounded.Bolt, Icons.Rounded.AutoFixHigh, Icons.Rounded.CreditCard)

@Composable
private fun WelcomeView(model: CloudModel) = Paged(bar = {
    CloudButton(CloudCopy.SIGN_IN, enabled = model.phase != CloudModel.Phase.SIGNING_IN, onClick = model::signIn)
    if (model.phase == CloudModel.Phase.SIGNING_IN) ActivitySpinner(Modifier.size(22.dp))
    Text(model.failure.ifEmpty { CloudCopy.SIGN_IN_NOTE }, style = HQType.footnote,
        color = if (model.failure.isEmpty()) HQColors.label2 else HQColors.red, textAlign = TextAlign.Center)
}) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Hero(84.dp)
        Heading(CloudCopy.HEADING, big = true, top = 12.dp)
        Lead(CloudCopy.LEAD, top = 10.dp)
    }
    Column(Modifier.padding(top = 28.dp).card()) {
        CloudCopy.points.forEachIndexed { i, p ->
            if (i > 0) Hairline(64.dp)
            PointRow(POINT_ICONS[i], p.title, p.text)
        }
    }
}

// ---- Your agents -----------------------------------------------------------------------------------------------

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun HomeView(model: CloudModel) {
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    PullToRefreshBox(refreshing, onRefresh = { scope.launch { refreshing = true; model.refresh(); refreshing = false } }, Modifier.fillMaxSize()) {
        Paged {
            Label(CloudCopy.YOUR_AGENTS)
            Column(Modifier.card()) {
                model.agents.forEachIndexed { i, a ->
                    if (i > 0) Hairline(68.dp)
                    AgentRow(model, a)
                }
            }
            Row(
                Modifier.padding(top = 16.dp).card().clickable(onClick = model::compose).padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Tile(Icons.Rounded.Add)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(CloudCopy.NEW_AGENT, style = HQType.headline, color = HQColors.label)
                    Text(CloudCopy.NEW_AGENT_DETAIL, style = HQType.subheadline, color = HQColors.label2)
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3)
            }
            if (!CloudCopy.storeBuild) Text(CloudCopy.HOME_FOOT, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
        }
    }
}

@Composable
private fun AgentRow(model: CloudModel, agent: CloudAgent) {
    val busy = model.busy[agent.id]
    val saved = model.isSaved(agent)
    val details = listOf(CloudCopy.statusWord(agent), agent.size.takeIf { it.isNotEmpty() }?.let(CloudCopy::sizeWord)).filterNotNull().joinToString(" · ")
    val spent = if (CloudCopy.storeBuild) null else model.spend[agent.id]?.let { s ->
        s.toDate?.let { "${CloudPrices.dollars(it)} so far" } ?: s.monthly?.let { "about ${CloudPrices.dollars(it)} a month" }
    }
    val place = listOfNotNull(agent.region.takeIf { it.isNotEmpty() }?.let(CloudCopy::regionWord), spent).joinToString(" · ")
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable { model.open(agent) }, verticalAlignment = Alignment.CenterVertically) {
            HeadView(Head.default(agent.name), 40.dp, working = busy != null, profile = agent.name)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(agent.name, style = HQType.headline, color = HQColors.label, maxLines = 2)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (busy != null) ActivitySpinner(Modifier.size(10.dp)) else Box(Modifier.size(7.dp).clip(CircleShape).background(statusColor(agent)))
                    Spacer(Modifier.width(6.dp))
                    Text(busy?.words ?: details, style = HQType.subheadline, color = if (busy != null) HQColors.tintText else HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (place.isNotEmpty()) Text(place, style = HQType.footnote, color = HQColors.label3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!agent.isFailed) {
            Spacer(Modifier.width(8.dp))
            val word = when { saved -> CloudCopy.OPEN; agent.isStopped && !agent.isSleeping -> CloudCopy.START; else -> CloudCopy.CONNECT }
            Box(
                Modifier.height(32.dp).clip(CircleShape).background(if (!saved) HQColors.tint else HQColors.fill3)
                    .clickable(enabled = busy == null) { model.connect(agent) }.padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(word, style = HQType.subheadline.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = if (!saved) Color.White else HQColors.tint) }
        }
    }
}

// ---- New agent -------------------------------------------------------------------------------------------------

@Composable
private fun ComposeView(model: CloudModel, first: Boolean, openUrl: (String) -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    Paged(bar = { CloudButton(CloudCopy.CREATE, enabled = model.canCreate) { confirming = true } }) {
        if (first) Column(Modifier.fillMaxWidth().padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Hero(64.dp)
            Heading(CloudCopy.FIRST_HEADING, top = 8.dp)
            Lead(CloudCopy.FIRST_LEAD)
        }
        Label(CloudCopy.NAME)
        Box(Modifier.card().heightIn(min = 54.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
            if (model.name.isEmpty()) Text(CloudCopy.NAME_PLACEHOLDER, style = HQType.title3.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), color = HQColors.label3)
            BasicTextField(
                model.name, { model.name = it.take(model.nameLimit) }, singleLine = true,
                textStyle = HQType.title3.copy(color = HQColors.label, fontWeight = androidx.compose.ui.text.font.FontWeight.Normal),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false),
                cursorBrush = SolidColor(HQColors.tint), modifier = Modifier.fillMaxWidth(),
            )
        }
        if (model.nameTaken) Text(CloudCopy.NAME_TAKEN, style = HQType.footnote, color = HQColors.red, modifier = Modifier.padding(start = 16.dp, top = 6.dp))
        model.sizeField?.let { field ->
            Label(CloudCopy.SIZE, top = 14.dp)
            val big = field.choices.firstOrNull { it.lowercase() == "max" }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                field.choices.filter { it != big }.forEach { key ->
                    SizeCard(key, field.titleOf(key), model.values[field.name] == key, Modifier.weight(1f).fillMaxHeight()) { model.values[field.name] = key }
                }
            }
            big?.let { key -> SizeCard(key, field.titleOf(key), model.values[field.name] == key, Modifier.padding(top = 12.dp).fillMaxWidth()) { model.values[field.name] = key } }
        }
        model.regionField?.let { field ->
            Label(CloudCopy.REGION, top = 14.dp)
            ChoiceBox(field, model.values[field.name] ?: "", model.closestRegion) { model.values[field.name] = it }
        }
        model.otherFields.forEach { field ->
            Label(field.title, top = 14.dp)
            FieldBox(field, model.values[field.name] ?: "") { model.values[field.name] = it }
        }
        CostCard(model.chosenSize, openUrl)
    }
    if (confirming) ConfirmDialog(
        CloudCopy.confirmTitle(model.trimmedName),
        CloudCopy.confirmMessage(model.values["size"]?.let(CloudCopy::sizeWord) ?: "", model.values["region"]?.let(CloudCopy::regionWord), model.chosenSize),
        "Create", onConfirm = { confirming = false; model.create() }, onDismiss = { confirming = false },
    )
}

@Composable
private fun SizeCard(key: String, fallback: String, selected: Boolean, modifier: Modifier, choose: () -> Unit) {
    val info = CloudPrices.size(key)
    Column(
        modifier.clip(RoundedCornerShape(CARD_CORNER)).background(SettingsColors.card)
            .border(if (selected) 2.dp else 0.dp, if (selected) HQColors.tint else Color.Transparent, RoundedCornerShape(CARD_CORNER))
            .clickable(onClick = choose).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(CloudCopy.sizeWord(key), style = HQType.headline, color = HQColors.label, modifier = Modifier.weight(1f))
            Icon(if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, if (selected) "Selected" else null,
                tint = if (selected) HQColors.tint else HQColors.label3, modifier = Modifier.size(22.dp))
        }
        if (info != null) {
            Text(CloudCopy.specs(info) + if (key == "max") " · 100 GB disk" else "", style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(top = 4.dp))
            Text(CloudCopy.chats(info), style = HQType.footnote, color = HQColors.label3)
            if (!CloudCopy.storeBuild) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.Bottom) {
                Text(CloudPrices.dollars(info.perDay), style = HQType.title2, color = HQColors.label)
                Spacer(Modifier.width(4.dp))
                Text("a day", style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(bottom = 2.dp))
            }
        } else Text(fallback, style = HQType.subheadline, color = HQColors.label2, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun ChoiceBox(field: CloudField, chosen: String, closest: String?, pick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.card().heightIn(min = 52.dp).clickable { open = true }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (chosen.isEmpty()) "" else field.titleOf(chosen), style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
            if (chosen.isNotEmpty() && chosen == closest) Text(CloudCopy.CLOSEST, style = HQType.footnote, color = HQColors.label3, modifier = Modifier.padding(end = 8.dp))
            Icon(Icons.Rounded.UnfoldMore, null, tint = HQColors.label3, modifier = Modifier.size(18.dp))
        }
        HQMenu(open, { open = false }) {
            field.choices.forEach { key ->
                HQMenuItem(field.titleOf(key), checked = key == chosen, subtitle = if (key == closest) CloudCopy.CLOSEST else null) { open = false; pick(key) }
            }
        }
    }
}

@Composable
private fun FieldBox(field: CloudField, value: String, change: (String) -> Unit) {
    when (field.kind) {
        CloudField.Kind.CHOICE -> ChoiceBox(field, value, null, change)
        CloudField.Kind.TOGGLE -> Row(Modifier.card().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(field.title, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
            net.sitekings.hermeshq.ui.kit.HQSwitch(value == "true") { change(if (it) "true" else "false") }
        }
        else -> Box(Modifier.card().heightIn(min = 52.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(if (field.required) field.title else "${field.title} (optional)", style = HQType.body, color = HQColors.label3)
            BasicTextField(
                value, change, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint),
                keyboardOptions = KeyboardOptions(keyboardType = if (field.kind == CloudField.Kind.NUMBER) KeyboardType.Number else KeyboardType.Text),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun CostCard(size: CloudSize?, openUrl: (String) -> Unit) {
    Column(Modifier.padding(top = 24.dp).card().padding(16.dp)) {
        when {
            CloudCopy.storeBuild -> Row(verticalAlignment = Alignment.Top) {
                Icon(Icons.Rounded.CreditCard, null, tint = HQColors.tint, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(CloudCopy.COST_NOTE, style = HQType.footnote, color = HQColors.label2)
            }
            size != null -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CreditCard, null, tint = HQColors.tint, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(CloudCopy.perDay(size), style = HQType.headline, color = HQColors.label)
                }
                Text(CloudCopy.costDetail(size), style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(top = 6.dp))
            }
            else -> Text(CloudCopy.costUnknown, style = HQType.footnote, color = HQColors.label2)
        }
        if (!CloudCopy.storeBuild) Text(CloudCopy.PRICES, style = HQType.footnote.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = HQColors.tintText,
            modifier = Modifier.padding(top = 8.dp).clickable { openUrl(Portal.NEW_AGENT_PAGE) })
    }
}

// ---- Progress, ready, failed -----------------------------------------------------------------------------------

private val TIP_ICONS = listOf(Icons.Rounded.NightsStay, Icons.Rounded.Key, Icons.Rounded.PauseCircle, Icons.Rounded.Layers)

@Composable
private fun ProgressView(model: CloudModel) {
    val now = rememberNow()
    val signing = model.steps.any { it.id == "signin" && it.state == CloudModel.Step.State.ACTIVE }
    Centered {
        Hero(132.dp, working = true, head = Head.default(model.agentName.ifEmpty { "hermes-cloud" }), profile = model.agentName)
        Heading(model.workTitle, top = 14.dp)
        Lead(when { model.slow -> CloudCopy.SLOW; model.building -> CloudCopy.USUALLY_TAKES; else -> CloudCopy.CONNECT_TAKES })
        Column(Modifier.padding(top = 24.dp).card()) {
            model.steps.forEachIndexed { i, step ->
                if (i > 0) Hairline(54.dp)
                StepRow(step)
            }
        }
        Text("${CloudCopy.elapsed((now - model.workStartedMs) / 1000)} so far", style = HQType.footnote, color = HQColors.label3, modifier = Modifier.padding(top = 10.dp))
        if (model.building) {
            val tips = CloudCopy.tips
            val index = (((now - model.workStartedMs) / 7_000).coerceAtLeast(0) % tips.size).toInt()
            Column(Modifier.padding(top = 20.dp).card().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(CloudCopy.WHILE_YOU_WAIT, style = HQType.footnote.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = HQColors.label2, modifier = Modifier.weight(1f))
                    tips.indices.forEach { d -> Box(Modifier.padding(start = 6.dp).size(6.dp).clip(CircleShape).background(if (d == index) HQColors.tint else HQColors.label3)) }
                }
                Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.Top) {
                    Tile(TIP_ICONS[index])
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(tips[index].title, style = HQType.headline, color = HQColors.label)
                        Text(tips[index].text, style = HQType.subheadline, color = HQColors.label2)
                    }
                }
            }
            if (!signing) Text(CloudCopy.LEAVE_NOTE, style = HQType.footnote, color = HQColors.label2, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp, start = 8.dp, end = 8.dp))
        }
    }
}

@Composable
private fun StepRow(step: CloudModel.Step) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(24.dp), Alignment.Center) {
            when (step.state) {
                CloudModel.Step.State.DONE -> Icon(Icons.Rounded.CheckCircle, "Done", tint = GREEN, modifier = Modifier.size(24.dp))
                CloudModel.Step.State.ACTIVE -> ActivitySpinner(Modifier.size(18.dp))
                CloudModel.Step.State.WAITING -> Icon(Icons.Rounded.RadioButtonUnchecked, "Waiting", tint = HQColors.label3, modifier = Modifier.size(24.dp))
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(step.title, style = HQType.body, color = if (step.state == CloudModel.Step.State.WAITING) HQColors.label3 else HQColors.label)
            if (step.state == CloudModel.Step.State.ACTIVE) step.detail?.let { Text(it, style = HQType.footnote, color = HQColors.tintText) }
        }
        val started = step.startedMs
        val finished = step.finishedMs
        if (step.state == CloudModel.Step.State.DONE && started != null && finished != null) {
            Text(CloudCopy.elapsed((finished - started) / 1000), style = HQType.footnote, color = HQColors.label3)
        }
    }
}

@Composable
private fun ReadyView(model: CloudModel) {
    val agent = model.connectedAgent
    val name = agent?.name ?: CloudCopy.TITLE
    val rows = buildList {
        agent?.host?.let { add(CloudCopy.ADDRESS to it) }
        model.connectedSize?.let { s -> add(CloudCopy.SIZE to (CloudPrices.size(s)?.let { "${CloudCopy.sizeWord(s)} · ${it.memory}" } ?: CloudCopy.sizeWord(s))) }
        agent?.region?.takeIf { it.isNotEmpty() }?.let { add(CloudCopy.REGION to CloudCopy.regionWord(it)) }
        if (!CloudCopy.storeBuild) CloudPrices.size(model.connectedSize)?.let { add(CloudCopy.COST to "${CloudPrices.dollars(it.perDay)} a day") }
    }
    Centered(bar = { CloudButton(CloudCopy.openAgent(name), onClick = model::finish) }) {
        Hero(112.dp, head = Head.default(model.agentName.ifEmpty { "hermes-cloud" }), profile = model.agentName)
        Heading(CloudCopy.ready(name), top = 14.dp)
        Lead(CloudCopy.READY_LEAD)
        Column(Modifier.padding(top = 28.dp).card()) {
            rows.forEachIndexed { i, (title, value) ->
                if (i > 0) Hairline()
                val long = value.length > 22
                if (long) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                    Text(title, style = HQType.body, color = HQColors.label)
                    Text(value, style = HQType.subheadline, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                    Text(title, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
                    Text(value, style = HQType.body, color = HQColors.label2)
                }
            }
        }
    }
}

@Composable
private fun FailedView(model: CloudModel, openUrl: (String) -> Unit) = Centered(bar = {
    CloudButton(CloudCopy.TRY_AGAIN, onClick = model::retry)
    CloudButton(CloudCopy.MANAGE, prominent = false) { openUrl(Portal.AGENTS_PAGE) }
}) {
    Box(Modifier.size(84.dp).clip(CircleShape).background(HQColors.orange.copy(alpha = 0.12f)), Alignment.Center) {
        Icon(Icons.Rounded.Warning, null, tint = HQColors.orange, modifier = Modifier.size(34.dp))
    }
    Heading(CloudCopy.FAILED_TITLE, top = 20.dp)
    Lead(model.failure, top = 8.dp)
}

// ---- An agent's own page ---------------------------------------------------------------------------------------

@Composable
private fun AgentPage(model: CloudModel, agent: CloudAgent, openUrl: (String) -> Unit) {
    val busy = model.busy[agent.id]
    val size = CloudPrices.size(agent.size)
    val now = rememberNow()
    var asking by remember { mutableStateOf<CloudAction?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var growing by remember { mutableStateOf<Int?>(null) }
    val up = agent.isReady || agent.isRunning || agent.isSleeping
    Paged(bar = if (agent.isFailed) null else ({
        CloudButton(CloudCopy.connectTitle(agent, model.isSaved(agent)), enabled = busy == null) { model.connect(agent) }
    })) {
        Column(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            HeadView(Head.default(agent.name), 72.dp, working = busy != null, profile = agent.name)
            Heading(agent.name, top = 10.dp)
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (busy != null) ActivitySpinner(Modifier.size(12.dp)) else Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor(agent)))
                Spacer(Modifier.width(6.dp))
                val line = listOfNotNull(CloudCopy.statusWord(agent), agent.size.takeIf { it.isNotEmpty() }?.let(CloudCopy::sizeWord)).joinToString(" · ")
                Text(busy?.words ?: line, style = HQType.subheadline, color = if (busy != null) HQColors.tintText else HQColors.label2)
            }
            busy?.let { Text("${CloudCopy.elapsed((now - it.startedMs) / 1000)} so far", style = HQType.footnote, color = HQColors.label3) }
            model.actionFailure[agent.id]?.let { Lead(it, color = HQColors.red) }
        }
        Label(CloudCopy.COST, top = 24.dp)
        Column(Modifier.card().padding(16.dp)) {
            when {
                CloudCopy.storeBuild -> Text(CloudCopy.COST_NOTE, style = HQType.subheadline, color = HQColors.label2)
                size != null -> {
                    Text("${CloudPrices.dollars(if (up) size.perDay else size.stoppedPerDay)} ${if (up) "a day while it runs" else "a day while stopped"}",
                        style = HQType.headline, color = HQColors.label)
                    if (!up) Text("${CloudPrices.dollars(size.perDay)} a day once it’s started.", style = HQType.footnote, color = HQColors.label2)
                }
                else -> Text(CloudCopy.costUnknown, style = HQType.subheadline, color = HQColors.label2)
            }
            CloudCopy.spendLine(model.spend[agent.id])?.let { Text(it, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(top = 4.dp)) }
        }
        Label(CloudCopy.POWER, top = 24.dp)
        Column(Modifier.card()) {
            var first = true
            fun sep(): Boolean { val f = first; first = false; return !f }
            if (agent.isStopped && !agent.isSleeping && model.can(CloudAction.START)) {
                if (sep()) Hairline(66.dp)
                ActionRow(Icons.Rounded.PlayArrow, GREEN, CloudCopy.START_WORD, CloudCopy.startDetail(size), busy == null) { model.start(agent) }
            }
            if ((agent.isRunning || agent.isReady || agent.isChanging) && !agent.isStopped && model.can(CloudAction.STOP)) {
                if (sep()) Hairline(66.dp)
                ActionRow(Icons.Rounded.Stop, HQColors.orange, CloudCopy.STOP_WORD, CloudCopy.stopDetail(size), busy == null) { asking = CloudAction.STOP }
            }
            if (!agent.isStopped && model.can(CloudAction.RESTART)) {
                if (sep()) Hairline(66.dp)
                ActionRow(Icons.Rounded.Refresh, HQColors.tint, CloudCopy.RESTART_WORD, CloudCopy.RESTART_DETAIL, busy == null) { asking = CloudAction.RESTART }
            }
            if (model.can(CloudAction.UPDATE_IMAGE)) {
                if (sep()) Hairline(66.dp)
                ActionRow(Icons.Rounded.ArrowDownward, HQColors.tint, CloudCopy.UPDATE_WORD, CloudCopy.updateDetail(agent), busy == null) { asking = CloudAction.UPDATE_IMAGE }
            }
        }
        Label(CloudCopy.SETTINGS_LABEL, top = 24.dp)
        Column(Modifier.card()) {
            ValueRow(CloudCopy.NAME, agent.name, chevron = model.can(CloudAction.RENAME), enabled = busy == null) { if (model.can(CloudAction.RENAME)) renaming = true }
            Hairline()
            val sizeValue = agent.size.takeIf { it.isNotEmpty() }?.let { s ->
                agent.memoryMb?.takeIf { it > 0 }?.let { "${CloudCopy.sizeWord(s)} · ${it / 1024} GB" } ?: size?.let { "${CloudCopy.sizeWord(s)} · ${it.memory}" } ?: CloudCopy.sizeWord(s)
            } ?: ""
            val canResize = busy == null && model.can(CloudAction.RESIZE) && agent.canResize != false
            ValueRow(CloudCopy.SIZE, sizeValue, chevron = true, enabled = canResize) { if (canResize) model.routes += CloudModel.Route.Resize(agent.id) }
            Hairline()
            DiskRow(model, agent, enabled = busy == null) { growing = it }
            Hairline()
            val count = model.envNames(agent).size
            val canEnv = busy == null && model.can(CloudAction.UPDATE_ENV)
            ValueRow(CloudCopy.VARIABLES, if (count == 0) "" else "$count", chevron = true, enabled = canEnv) { if (canEnv) model.routes += CloudModel.Route.Variables(agent.id) }
            if (model.can(CloudAction.SET_FEATURE)) {
                Hairline()
                TeamGatewayRow(model, agent, enabled = busy == null)
            }
        }
        val details = buildList {
            agent.host?.let { add(CloudCopy.ADDRESS to it) }
            agent.region.takeIf { it.isNotEmpty() }?.let { add(CloudCopy.REGION to CloudCopy.regionWord(it)) }
            agent.version.takeIf { it.isNotEmpty() }?.let { add(CloudCopy.VERSION to it) }
        }
        if (details.isNotEmpty()) {
            Label(CloudCopy.DETAILS, top = 24.dp)
            Column(Modifier.card()) {
                details.forEachIndexed { i, (title, value) -> if (i > 0) Hairline(); ValueRow(title, value) }
            }
        }
        if (model.can(CloudAction.DESTROY)) Box(
            Modifier.padding(top = 24.dp).card().heightIn(min = 50.dp).clickable(enabled = busy == null) { model.routes += CloudModel.Route.Delete(agent.id) },
            contentAlignment = Alignment.Center,
        ) { Text(CloudCopy.DELETE_TITLE, style = HQType.body, color = if (busy == null) HQColors.red else HQColors.label3) }
        Text(CloudCopy.MANAGE, style = HQType.footnote.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = HQColors.tintText,
            modifier = Modifier.padding(start = 16.dp, top = 14.dp).clickable { openUrl(Portal.AGENTS_PAGE) })
    }
    when (asking) {
        CloudAction.STOP -> ConfirmDialog(CloudCopy.stopTitle(agent.name), CloudCopy.stopMessage(agent.name, size, model.isCurrent(agent)), CloudCopy.STOP_WORD,
            destructive = true, onConfirm = { asking = null; model.stop(agent) }, onDismiss = { asking = null })
        CloudAction.RESTART -> ConfirmDialog(CloudCopy.restartTitle(agent.name), CloudCopy.RESTART_MESSAGE, CloudCopy.RESTART_WORD,
            destructive = true, onConfirm = { asking = null; model.restart(agent) }, onDismiss = { asking = null })
        CloudAction.UPDATE_IMAGE -> ConfirmDialog(CloudCopy.updateTitle(agent.name), CloudCopy.UPDATE_MESSAGE, "Update",
            onConfirm = { asking = null; model.updateHermes(agent) }, onDismiss = { asking = null })
        else -> Unit
    }
    growing?.let { gb ->
        ConfirmDialog(CloudCopy.diskTitle(gb), CloudCopy.diskMessage, "Grow", onConfirm = { growing = null; model.growDisk(agent, gb) }, onDismiss = { growing = null })
    }
    if (renaming) TextEditDialog(
        title = CloudCopy.renameTitle(agent.name), initial = agent.name, help = CloudCopy.RENAME_MESSAGE, placeholder = CloudCopy.NAME_PLACEHOLDER,
        saveLabel = CloudCopy.RENAME_WORD,
        validate = { t -> when { t.trim().isEmpty() || t.trim() == agent.name -> ""; t.trim().length > model.nameLimit -> "Use ${model.nameLimit} characters or fewer."; else -> null } },
        onSave = { renaming = false; model.rename(agent, it) }, onDismiss = { renaming = false },
    )
}

@Composable
private fun ActionRow(icon: ImageVector, tint: Color, title: String, detail: String, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Tile(icon, tint)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = HQType.body, color = if (enabled) HQColors.label else HQColors.label3)
            Text(detail, style = HQType.footnote, color = HQColors.label2)
        }
    }
}

@Composable
private fun ValueRow(title: String, value: String, chevron: Boolean = false, enabled: Boolean = true, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = HQType.body, color = HQColors.label)
        Spacer(Modifier.width(16.dp))
        Text(value, style = HQType.body, color = HQColors.label2, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        if (chevron) Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.padding(start = 4.dp).size(20.dp))
    }
}

/** Disk: a menu of the sizes larger than the one it has (Grow Disk). */
@Composable
private fun DiskRow(model: CloudModel, agent: CloudAgent, enabled: Boolean, grow: (Int) -> Unit) {
    val offers = model.diskOffers(agent)
    val can = enabled && offers.isNotEmpty() && model.can(CloudAction.GROW_DISK) && agent.canGrowDisk != false
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = can) { open = true }.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(CloudCopy.DISK, style = HQType.body, color = HQColors.label)
            Spacer(Modifier.width(16.dp))
            Text(agent.diskGb?.let { "$it GB" } ?: CloudCopy.UNKNOWN_DISK, style = HQType.body, color = HQColors.label2, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            if (can) Icon(Icons.Rounded.UnfoldMore, null, tint = HQColors.label3, modifier = Modifier.padding(start = 4.dp).size(18.dp))
        }
        HQMenu(open, { open = false }) {
            net.sitekings.hermeshq.ui.kit.HQMenuHeader(CloudCopy.GROW_DISK_WORD)
            offers.forEach { gb -> HQMenuItem("$gb GB") { open = false; grow(gb) } }
        }
    }
}

/** Team Gateway: on or off, and the chat apps linked. */
@Composable
private fun TeamGatewayRow(model: CloudModel, agent: CloudAgent, enabled: Boolean) {
    val state = model.teamGateways[agent.id]
    val on = state?.enabled ?: agent.relay ?: false
    val platforms = state?.platforms.orEmpty()
    val note = when {
        platforms.isNotEmpty() -> CloudCopy.teamGatewayLinked(platforms)
        on -> CloudCopy.TEAM_GATEWAY_LINK
        else -> CloudCopy.TEAM_GATEWAY_DETAIL
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(CloudCopy.TEAM_GATEWAY, style = HQType.body, color = HQColors.label)
            Text(note, style = HQType.footnote, color = HQColors.label2)
        }
        Spacer(Modifier.width(12.dp))
        net.sitekings.hermeshq.ui.kit.HQSwitch(on, if (enabled) ({ model.setTeamGateway(agent, it) }) else null)
    }
}

// ---- Change Size -----------------------------------------------------------------------------------------------

@Composable
private fun ResizePage(model: CloudModel, agent: CloudAgent) {
    val current = agent.size.lowercase()
    var choice by remember { mutableStateOf<String?>(null) }
    val chosen = choice ?: current
    var asking by remember { mutableStateOf(false) }
    val up = agent.isReady || agent.isRunning || agent.isSleeping
    Paged(bar = {
        CloudButton(if (chosen == current) CloudCopy.CHANGE_SIZE else CloudCopy.changeTo(chosen), enabled = chosen != current && model.busy[agent.id] == null) { asking = true }
    }) {
        Lead(CloudCopy.RESIZE_LEAD, top = 0.dp)
        Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            model.resizeChoices(agent).forEach { key ->
                Box {
                    SizeCard(key, CloudToolSchema.title(key), selected = chosen == key, modifier = Modifier.fillMaxWidth()) { choice = key }
                    if (key == current) Text(CloudCopy.NOW, style = HQType.caption1, color = HQColors.label2,
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 46.dp))
                }
            }
        }
        if (chosen != current) Column(Modifier.padding(top = 20.dp).card().padding(16.dp)) {
            CloudCopy.priceChange(CloudPrices.size(current), CloudPrices.size(chosen))?.let { change ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CreditCard, null, tint = HQColors.tint, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(change, style = HQType.headline, color = HQColors.label)
                }
                Spacer(Modifier.height(6.dp))
            }
            Text(CloudCopy.resizeNote(up), style = HQType.footnote, color = HQColors.label2)
        }
    }
    if (asking) ConfirmDialog(
        CloudCopy.resizeTitle(agent.name, chosen), CloudCopy.resizeMessage(agent.size, chosen, up), "Change",
        onConfirm = { asking = false; model.resize(agent, chosen); model.back() }, onDismiss = { asking = false },
    )
}

// ---- Variables -------------------------------------------------------------------------------------------------

/** Names only: Nous keeps the values. The value field is masked and never kept, logged or learned by the keyboard. */
@Composable
private fun VariablesPage(model: CloudModel, agent: CloudAgent) {
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var setting by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<String?>(null) }
    val names = model.envNames(agent)
    val busy = model.busy[agent.id]
    val key = name.trim()
    val nameOk = CloudEnvNames.isValid(key)
    Paged(bar = { CloudButton(CloudCopy.SET_VARIABLE, enabled = nameOk && value.isNotEmpty() && busy == null) { setting = true } }) {
        Lead(CloudCopy.VARIABLES_LEAD, top = 0.dp)
        when {
            busy != null -> Row(Modifier.padding(top = 14.dp, start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                ActivitySpinner(Modifier.size(14.dp))
                Spacer(Modifier.width(8.dp))
                Text(busy.words, style = HQType.subheadline, color = HQColors.tintText)
            }
            else -> model.actionFailure[agent.id]?.let { Lead(it, top = 14.dp, color = HQColors.red) }
        }
        Label(CloudCopy.VARIABLES, top = 16.dp)
        Column(Modifier.card()) {
            if (names.isEmpty()) Text(CloudCopy.VARIABLES_NONE, style = HQType.body, color = HQColors.label2,
                modifier = Modifier.heightIn(min = 50.dp).padding(horizontal = 16.dp, vertical = 14.dp))
            names.forEachIndexed { i, n ->
                if (i > 0) Hairline()
                Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(n, style = HQType.body.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), color = HQColors.label,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    androidx.compose.material3.IconButton(onClick = { removing = n }, enabled = busy == null) {
                        Icon(Icons.Rounded.RemoveCircle, "Remove $n", tint = if (busy == null) HQColors.red else HQColors.label3, modifier = Modifier.size(24.dp))
                    }
                }
            }
        }
        Text(CloudCopy.VARIABLES_FOOT, style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
        Label(CloudCopy.ADD_VARIABLE, top = 24.dp)
        val mono = HQType.body.copy(color = HQColors.label, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        Column(Modifier.card()) {
            Box(Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                if (name.isEmpty()) Text(CloudCopy.VARIABLE_NAME_PLACEHOLDER, style = mono.copy(color = HQColors.label3))
                BasicTextField(name, { name = it }, singleLine = true, textStyle = mono, cursorBrush = SolidColor(HQColors.tint),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = CloudCopy.VARIABLE_NAME })
            }
            Hairline()
            Box(Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(CloudCopy.VARIABLE_VALUE, style = mono.copy(color = HQColors.label3))
                BasicTextField(value, { value = it }, singleLine = true, textStyle = mono, cursorBrush = SolidColor(HQColors.tint),
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = CloudCopy.VARIABLE_VALUE })
            }
        }
        if (key.isNotEmpty() && !nameOk) Text(CloudCopy.VARIABLE_BAD_NAME, style = HQType.footnote, color = HQColors.red,
            modifier = Modifier.padding(start = 16.dp, top = 6.dp))
    }
    if (setting) ConfirmDialog(
        CloudCopy.setVariableTitle(key, agent.name), CloudCopy.restartsToApply(agent.name), "Set",
        onConfirm = { setting = false; model.setVariable(agent, key, value); name = ""; value = "" }, onDismiss = { setting = false },
    )
    removing?.let { n ->
        ConfirmDialog(CloudCopy.removeVariableTitle(n), CloudCopy.restartsToApply(agent.name), "Remove", destructive = true,
            onConfirm = { removing = null; model.removeVariable(agent, n) }, onDismiss = { removing = null })
    }
}

@Composable
private fun DeletePage(model: CloudModel, agent: CloudAgent) {
    var typed by remember { mutableStateOf("") }
    val saved = model.savedGateway(agent)
    val matches = typed.trim() == agent.name
    Paged(bar = {
        CloudButton(CloudCopy.DELETE_TITLE, enabled = matches && model.busy[agent.id] == null, destructive = true) { model.destroy(agent); model.back() }
    }) {
        Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(84.dp).clip(CircleShape).background(HQColors.red.copy(alpha = 0.12f)), Alignment.Center) {
                Icon(Icons.Rounded.Warning, null, tint = HQColors.red, modifier = Modifier.size(34.dp))
            }
            Heading(CloudCopy.deleteHeading(agent.name), top = 16.dp)
            Lead(CloudCopy.DELETE_LEAD, top = 8.dp)
            if (saved != null) Lead(if (saved.key == model.currentKey) CloudCopy.DELETE_CURRENT else CloudCopy.DELETE_ALSO_GATEWAY, top = 8.dp)
        }
        Box(Modifier.padding(top = 24.dp).card().heightIn(min = 52.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
            if (typed.isEmpty()) Text(CloudCopy.deleteType(agent.name), style = HQType.body, color = HQColors.label3)
            BasicTextField(typed, { typed = it }, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label), cursorBrush = SolidColor(HQColors.tint),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth())
        }
    }
}
