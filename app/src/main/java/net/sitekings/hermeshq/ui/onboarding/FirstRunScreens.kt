package net.sitekings.hermeshq.ui.onboarding

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Laptop
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.R
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.onboarding.FirstRun
import net.sitekings.hermeshq.onboarding.FirstRunCopy
import net.sitekings.hermeshq.settings.SettingsColors
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQSheet
import net.sitekings.hermeshq.ui.kit.HQType

/**
 * The signed-out root (upstream `OnboardingFlow` in the root mode with the redrawn first run): the welcome for a first
 * run, else [form] as before. Back walks the stack (the step on show is a no-op, a step on the stack pops to it).
 */
@Composable
fun FirstRunRoot(model: AppModel, prefillAddress: String?, notice: String?, form: @Composable (back: (() -> Unit)?) -> Unit) {
    val context = LocalContext.current
    remember { FirstRun.init(context) }
    val accounts by model.accounts.collectAsState()
    val entry = remember {
        FirstRun.entry(model.signInAddress.value, prefillAddress, notice, FirstRun.signedInBefore, accounts.size)
    }
    if (entry == FirstRun.Entry.FORM) { FirstRun.drawn = false; form(null); return }
    FirstRunFlow(form)
}

@Composable
internal fun FirstRunFlow(form: @Composable (back: (() -> Unit)?) -> Unit, start: FirstRun.Step = FirstRun.Step.HELLO) {
    val stack = remember { mutableStateListOf(start) }
    LaunchedEffect(Unit) { FirstRun.drawn = true }
    fun go(step: FirstRun.Step) {
        val at = stack.indexOf(step)
        if (at >= 0) { while (stack.size > at + 1) stack.removeAt(stack.lastIndex) } else stack.add(step)
    }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    BackHandler(enabled = stack.size > 1) { back() }
    AnimatedContent(stack.last(), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "first-run") { step ->
        Box(Modifier.fillMaxSize().background(SettingsColors.page)) {
            when (step) {
                FirstRun.Step.HELLO -> HelloPage(go = ::go)
                FirstRun.Step.WHERE -> WherePage(go = ::go, back = ::back)
                FirstRun.Step.NOTE -> NotePage(go = ::go, back = ::back)
                FirstRun.Step.GET_HERMES -> GetHermesPage(go = ::go, back = ::back)
                FirstRun.Step.CONNECT -> form(::back)
            }
        }
    }
}

// MARK: - The kit (the mock's page: words up top, the ways on pinned at the foot)

@Composable
private fun FirstRunPage(back: (() -> Unit)?, tag: String, footer: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().testTag(tag)) {
        Box(Modifier.fillMaxWidth().height(52.dp)) { if (back != null) BackCircle(back, Modifier.align(Alignment.CenterStart).padding(start = 16.dp)) }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { content() } }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { footer() }
    }
}

@Composable
internal fun BackCircle(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(44.dp).clip(CircleShape).background(HQColors.fill3).clickable(onClick = onClick)
            .semantics { contentDescription = FirstRunCopy.BACK },
        Alignment.Center,
    ) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = HQColors.label, modifier = Modifier.size(22.dp)) }
}

@Composable
private fun Eyebrow(text: String) =
    Text(text.uppercase(), style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp), color = HQColors.tint,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp), textAlign = TextAlign.Center)

@Composable
private fun Heading(text: String, big: Boolean = false) =
    Text(text, style = if (big) HQType.largeTitle else HQType.largeTitle.copy(fontSize = 28.sp, lineHeight = 34.sp), color = HQColors.label,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).semantics { heading() })

@Composable
private fun Lead(text: String) =
    Text(text, style = HQType.body, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))

/** iOS's `GuideActionButton`: a 50 pt capsule, tinted when prominent, else grey with tinted words. */
@Composable
internal fun GuideButton(title: String, prominent: Boolean = true, icon: ImageVector? = null, tag: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().widthIn(max = 440.dp).height(50.dp).clip(CircleShape)
            .background(if (prominent) HQColors.tint else HQColors.fill3).clickable(onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = if (prominent) Color.White else HQColors.tint
        if (icon != null) { Icon(icon, null, tint = color, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)) }
        Text(title, style = HQType.headline, color = color)
    }
}

@Composable
private fun QuietButton(title: String, onClick: () -> Unit) = TextButton(onClick = onClick) { Text(title, style = HQType.subheadline, color = HQColors.tint) }

/** The mock's `.card`: a tinted tile, a bold title over a line, a chevron; 82 pt at least. */
@Composable
private fun ChoiceRow(icon: ImageVector, title: String, text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 82.dp).clip(RoundedCornerShape(22.dp)).background(SettingsColors.card).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(HQColors.tint.copy(alpha = 0.14f)), Alignment.Center) {
            Icon(icon, null, tint = HQColors.tint, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = HQType.headline, color = HQColors.label)
            Text(text, style = HQType.subheadline, color = HQColors.label2)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = HQColors.label3, modifier = Modifier.size(22.dp))
    }
}

// MARK: - Hello

@Composable
internal fun HelloPage(go: (FirstRun.Step) -> Unit) {
    FirstRunPage(back = null, tag = "onboarding.welcome", footer = {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
            Icon(Icons.Rounded.Lock, null, tint = HQColors.label2, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
            Text(FirstRunCopy.TRUST, style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center)
        }
        GuideButton(FirstRunCopy.START, tag = "onboarding.welcome.start") { go(FirstRun.Step.WHERE) }
        GuideButton(FirstRunCopy.HAVE_ADDRESS, prominent = false, tag = "onboarding.welcome.address") { go(FirstRun.Step.CONNECT) }
    }) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
            Image(painterResource(R.drawable.hq_app_icon), null, Modifier.size(22.dp).clip(RoundedCornerShape(5.dp)))
            Spacer(Modifier.width(8.dp))
            Text(FirstRunCopy.BRAND, style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp), color = HQColors.label2)
        }
        Spacer(Modifier.height(72.dp))
        Image(painterResource(R.drawable.hq_app_icon), null, Modifier.size(96.dp).clip(RoundedCornerShape(22.dp)))
        Spacer(Modifier.height(28.dp))
        Heading(FirstRunCopy.HEADING_1 + "\n" + FirstRunCopy.HEADING_2, big = true)
        Lead(FirstRunCopy.HELLO_LEAD)
    }
}

// MARK: - Where

@Composable
internal fun WherePage(go: (FirstRun.Step) -> Unit, back: () -> Unit) {
    FirstRunPage(back = back, tag = "onboarding.start", footer = {}) {
        Eyebrow(FirstRunCopy.WHERE_EYEBROW)
        Heading(FirstRunCopy.WHERE_HEADING)
        Lead(FirstRunCopy.WHERE_LEAD)
        Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ChoiceRow(Icons.Rounded.Laptop, FirstRunCopy.COMPUTER_TITLE, FirstRunCopy.COMPUTER_TEXT) { go(FirstRun.Step.NOTE) }
            ChoiceRow(Icons.Rounded.Cloud, FirstRunCopy.CLOUD_TITLE, FirstRunCopy.CLOUD_TEXT) { net.sitekings.hermeshq.cloud.GatewaySheets.openCloud() }
            ChoiceRow(Icons.Rounded.Add, FirstRunCopy.NONE_TITLE, FirstRunCopy.NONE_TEXT) { go(FirstRun.Step.GET_HERMES) }
        }
    }
}

// MARK: - The note

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun NotePage(go: (FirstRun.Step) -> Unit, back: () -> Unit, startSent: Boolean = false) {
    val context = LocalContext.current
    var sent by remember { mutableStateOf(startSent) }
    var status by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    FirstRunPage(back = back, tag = "onboarding.hermes", footer = {
        if (sent) {
            GuideButton(FirstRunCopy.NOTE_HAVE_ADDRESS, prominent = false, tag = "onboarding.hermes.have-address") { go(FirstRun.Step.CONNECT) }
        } else {
            GuideButton(FirstRunCopy.SEND, icon = Icons.AutoMirrored.Rounded.Send, tag = "onboarding.hermes.share") {
                if (shareNote(context)) { sent = true; status = null } else status = FirstRunCopy.COULD_NOT_SHARE
            }
            GuideButton(FirstRunCopy.COPY, prominent = false, icon = Icons.Rounded.ContentCopy, tag = "onboarding.hermes.copy") {
                copyNote(context); sent = true; status = FirstRunCopy.COPIED
            }
        }
    }) {
        Eyebrow(FirstRunCopy.NOTE_EYEBROW)
        Heading(if (sent) FirstRunCopy.SENT_HEADING else FirstRunCopy.NOTE_HEADING)
        Lead(if (sent) FirstRunCopy.SENT_LEAD else FirstRunCopy.NOTE_LEAD)
        Spacer(Modifier.height(24.dp))
        if (sent) NextSteps() else NoteCard { reading = true }
        status?.let { Text(it, style = HQType.footnote, color = if (sent) HQColors.label2 else HQColors.red, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp)) }
    }
    if (reading) HQSheet(onDismissRequest = { reading = false }) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(FirstRunCopy.WHOLE_NOTE, style = HQType.headline, color = HQColors.label, modifier = Modifier.weight(1f))
                TextButton(onClick = { reading = false }) { Text(FirstRunCopy.DONE, fontWeight = FontWeight.SemiBold) }
            }
            Text(FirstRunCopy.note, style = HQType.footnote.copy(fontFamily = FontFamily.Monospace), color = HQColors.label,
                modifier = Modifier.padding(top = 12.dp).clip(RoundedCornerShape(12.dp)).background(HQColors.fill3).padding(14.dp))
        }
    }
}

@Composable
private fun NoteCard(readAll: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(SettingsColors.card).padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(FirstRunCopy.NOTE_TO.uppercase(), style = HQType.footnote.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp), color = HQColors.label2, modifier = Modifier.weight(1f))
            TextButton(onClick = readAll) { Text(FirstRunCopy.READ_ALL, style = HQType.subheadline, color = HQColors.tint) }
        }
        Text(FirstRunCopy.excerpt(FirstRunCopy.note), style = HQType.body.copy(fontFamily = FontFamily.Serif), color = HQColors.label)
    }
}

@Composable
private fun NextSteps() {
    Column(Modifier.fillMaxWidth().testTag("onboarding.hermes.next"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        FirstRunCopy.next.forEachIndexed { i, (title, text) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(30.dp).clip(CircleShape).background(HQColors.fill3), Alignment.Center) {
                    Text("${i + 1}", style = HQType.subheadline.copy(fontWeight = FontWeight.Bold), color = HQColors.label2)
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(title, style = HQType.body, color = HQColors.label)
                    Text(text, style = HQType.subheadline, color = HQColors.label2)
                }
            }
        }
    }
}

private fun shareNote(context: Context): Boolean = try {
    val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, FirstRunCopy.note) }
    context.startActivity(Intent.createChooser(send, FirstRunCopy.SEND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: Exception) { false }

private fun copyNote(context: Context) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText(FirstRunCopy.NOTE_TO, FirstRunCopy.note))
}

// MARK: - Get Hermes first

@Composable
internal fun GetHermesPage(go: (FirstRun.Step) -> Unit, back: () -> Unit) {
    val context = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }
    FirstRunPage(back = back, tag = "onboarding.get-hermes", footer = {
        GuideButton(FirstRunCopy.INSTALLED, prominent = false, tag = "onboarding.get-hermes.installed") { go(FirstRun.Step.NOTE) }
    }) {
        Heading(FirstRunCopy.GET_HEADING)
        Lead(FirstRunCopy.GET_LEAD)
        Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ChoiceRow(Icons.Rounded.Cloud, FirstRunCopy.GET_CLOUD_TITLE, FirstRunCopy.GET_CLOUD_TEXT) { net.sitekings.hermeshq.cloud.GatewaySheets.openCloud() }
            ChoiceRow(Icons.Rounded.Download, FirstRunCopy.INSTALL_TITLE, FirstRunCopy.INSTALL_TEXT) {
                error = try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FirstRunCopy.HERMES_GUIDE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); null
                } catch (e: Exception) { FirstRunCopy.couldNotOpenGuide(FirstRunCopy.HERMES_GUIDE) }
            }
        }
        Text(FirstRunCopy.GET_AFTER, style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 20.dp))
        error?.let { Text(it, style = HQType.footnote, color = HQColors.red, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp)) }
    }
}

// MARK: - Hermes is here

/**
 * After a sign-in (or Try the Demo) from the first run: the arriving bot's face, "Hermes is here.", the others that
 * came with it (only once the roster is in, with the real count), and Say Hello, which opens its chat, where its Hermes writes the first message (a hidden turn). Once.
 */
@Composable
fun FirstRunArrival(model: AppModel) {
    val arriving by FirstRun.arriving.collectAsState()
    if (!arriving) return
    val roster by model.roster.collectAsState()
    val scope = rememberCoroutineScope()
    BackHandler { FirstRun.arrived() }
    HerePage(FirstRun.arriving(roster.bots), FirstRun.others(roster.bots), known = !roster.loading || roster.bots.isNotEmpty()) {
        val bot = FirstRun.arriving(model.roster.value.bots)
        FirstRun.arrived()
        if (bot != null) scope.launch {
            runCatching { model.botChatId(bot) }.getOrNull()?.let { id ->
                // Its own Hermes writes the first message there, asked with a hidden turn (ChatScreen sends it).
                model.connection?.http?.account?.key?.let { FirstRun.expectGreeting(it, id) }
                model.pendingOpen.value = net.sitekings.hermeshq.notify.ChatTarget(id, bot.profile, bot.name)
            }
        }
    }
}

@Composable
internal fun HerePage(bot: Bot?, others: List<Bot>, known: Boolean, sayHello: () -> Unit) {
    Box(Modifier.fillMaxSize().background(SettingsColors.page)) {
        FirstRunPage(back = null, tag = "onboarding.here", footer = {
            GuideButton(FirstRunCopy.SAY_HELLO, tag = "onboarding.here.hello", onClick = sayHello)
        }) {
            Spacer(Modifier.height(64.dp))
            HeadView(bot?.let { Head.forBot(it) } ?: Head.default("default"), 200.dp, profile = bot?.profile ?: "default")
            Spacer(Modifier.height(28.dp))
            Heading(FirstRunCopy.HERE_HEADING, big = true)
            Lead(FirstRunCopy.HERE_LEAD)
            if (known && others.isNotEmpty()) {
                Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    others.take(3).forEach { HeadView(Head.forBot(it), 44.dp, profile = it.profile) }
                }
                Text(FirstRunCopy.others(others.size), style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 10.dp).testTag("onboarding.here.others"))
            }
        }
    }
}
