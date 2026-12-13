package net.sitekings.hermeshq.ui.more

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.model.Bot
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.more.ComposioAccount
import net.sitekings.hermeshq.more.ComposioAlias
import net.sitekings.hermeshq.more.ComposioCatalog
import net.sitekings.hermeshq.more.ComposioClient
import net.sitekings.hermeshq.more.ComposioConnect
import net.sitekings.hermeshq.more.ComposioError
import net.sitekings.hermeshq.more.ComposioModel
import net.sitekings.hermeshq.more.ComposioTool
import net.sitekings.hermeshq.more.ComposioToolkit
import net.sitekings.hermeshq.ui.HeadView
import net.sitekings.hermeshq.ui.LocalHQDark
import net.sitekings.hermeshq.ui.SearchField
import net.sitekings.hermeshq.ui.TabBarClearance
import net.sitekings.hermeshq.ui.kit.GlassCircleButton
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQMenu
import net.sitekings.hermeshq.ui.kit.HQMenuDivider
import net.sitekings.hermeshq.ui.kit.HQMenuItem
import net.sitekings.hermeshq.ui.kit.HQSwitch
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.tap

private const val COMPOSIO_SITE = "https://platform.composio.dev"

/** Where More › Composio is: its home, the bots, a category of apps, one app. */
private sealed class ComposioPlace {
    data object Home : ComposioPlace()
    data object Bots : ComposioPlace()
    data class Category(val category: ComposioCatalog.Category) : ComposioPlace()
    data class App(val toolkit: ComposioToolkit, val from: ComposioPlace) : ComposioPlace()
}

/**
 * More › Composio, Connect Apps (upstream `App/ConnectApps/ConnectAppsViews.swift`, spec 3x-capabilities §10): set up
 * with your own Composio key, connect apps by signing in on Composio's page, and choose which bots use them.
 */
@Composable
fun ComposioScreen(model: AppModel, onBack: () -> Unit) {
    val conn = model.connection
    if (conn == null) { MorePage("Composio", onBack) { PageState("Not Connected", "Composio shows once this gateway is connected.") }; return }
    val context = LocalContext.current
    val cm = remember(conn) { ComposioModel(model, context) }
    var place by remember { mutableStateOf<ComposioPlace>(ComposioPlace.Home) }
    LaunchedEffect(cm) { cm.start() }
    val back: () -> Unit = {
        when (val p = place) {
            ComposioPlace.Home -> onBack()
            is ComposioPlace.App -> place = p.from
            else -> place = ComposioPlace.Home
        }
    }
    BackHandler(enabled = place != ComposioPlace.Home, onBack = back)
    when (val p = place) {
        ComposioPlace.Home -> ComposioHome(cm, onBack) { place = it }
        ComposioPlace.Bots -> ComposioBots(cm, back)
        is ComposioPlace.Category -> ComposioCategoryPage(cm, p.category, back) { place = ComposioPlace.App(it, p) }
        is ComposioPlace.App -> ComposioAppPage(cm, p.toolkit, back) { place = ComposioPlace.Bots }
    }
}

@Composable
private fun ComposioHome(cm: ComposioModel, onBack: () -> Unit, go: (ComposioPlace) -> Unit) {
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val context = LocalContext.current
    MorePage("Composio", onBack, actions = {
        if (cm.phase == ComposioModel.Phase.Ready) Box {
            GlassCircleButton(Icons.Rounded.MoreHoriz, "Composio Options") { menu = true }
            HQMenu(menu, { menu = false }) {
                val hint = cm.keys.status().second
                HQMenuItem(if (hint.isEmpty()) "Composio Key Saved" else "Composio Key · •••• $hint", enabled = false) {}
                HQMenuItem("Open Composio") { menu = false; openLink(context, COMPOSIO_SITE) }
                HQMenuDivider()
                HQMenuItem("Remove Composio", destructive = true) { menu = false; confirmRemove = true }
            }
        }
    }) {
        when (val phase = cm.phase) {
            ComposioModel.Phase.Loading -> PageState("Loading…", spinner = true)
            ComposioModel.Phase.Setup -> ComposioSetup(cm)
            is ComposioModel.Phase.Failed -> FailedState("Couldn’t Load Composio", "Composio", phase.reason) { scope.launch { cm.start() } }
            ComposioModel.Phase.Ready -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                item { Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { SearchField(cm.query, cm::search, "Search apps") } }
                if (cm.query.isNotBlank()) {
                    item {
                        MoreGroup(header = "Results") {
                            val results = cm.results
                            when {
                                results == null -> NoteRow("Searching…", spinner = true)
                                cm.searchError != null -> NoteRow(cm.searchError!!, HQColors.red)
                                results.isEmpty() -> NoteRow("No Results for “${cm.query.trim()}”")
                                else -> AppRows(results) { go(ComposioPlace.App(it, ComposioPlace.Home)) }
                            }
                        }
                    }
                } else homeLists(cm, go) { scope.launch { cm.connected = null; cm.loadHome() } }
            }
        }
    }
    if (confirmRemove) MoreConfirm(MoreDialog(
        "Remove Composio?", "Your bots lose these apps, and this phone forgets the key. Connected accounts stay in your Composio project.",
        "Remove", destructive = true,
    ) { removing = true; scope.launch { cm.remove(); removing = false } }) { confirmRemove = false }
    if (removing) Box(Modifier.fillMaxSize(), Alignment.Center) { net.sitekings.hermeshq.ui.kit.ActivitySpinner() }
}

private fun LazyListScope.homeLists(cm: ComposioModel, go: (ComposioPlace) -> Unit, retry: () -> Unit) {
    item {
        val (title, subtitle, choose) = cm.botsRow
        MoreGroup {
            Row(Modifier.fillMaxWidth().tap { go(ComposioPlace.Bots) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Filled.Hub, Color(0xFF30B0C7))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = HQType.body, color = HQColors.label)
                    if (subtitle.isNotEmpty()) Text(subtitle, style = HQType.subheadline, color = if (choose) HQColors.tint else HQColors.label2)
                }
            }
        }
    }
    val connected = cm.connected
    when {
        connected == null -> item { MoreGroup(header = "Connected") { NoteRow("Loading…", spinner = true) } }
        connected.isEmpty() && cm.connectedError == null -> item {
            MoreGroup {
                Column(Modifier.padding(16.dp)) {
                    Text("Connect Your First App", style = HQType.headline, color = HQColors.label)
                    Text("Tap an app below to sign in to it. Then choose which bots can use it.", style = HQType.subheadline, color = HQColors.label2)
                }
            }
        }
        else -> item {
            MoreGroup(header = "Connected") {
                cm.connectedError?.let { e -> NoteRow(e, HQColors.red); ActionRow("Try Again", onClick = retry) }
                AppRows(connected) { go(ComposioPlace.App(it, ComposioPlace.Home)) }
            }
        }
    }
    item {
        MoreGroup(header = "Popular") {
            val shown = cm.popularShown
            when {
                cm.popular == null -> NoteRow("Loading…", spinner = true)
                shown.isEmpty() -> NoteRow("You’ve connected every popular app. Find more under Browse.")
                else -> AppRows(shown) { go(ComposioPlace.App(it, ComposioPlace.Home)) }
            }
        }
    }
    item {
        MoreGroup(header = "Browse") {
            ComposioCatalog.categories.forEachIndexed { i, c ->
                if (i > 0) RowDivider()
                MoreRow(c.title, Icons.Filled.Hub, Color(c.color)) { go(ComposioPlace.Category(c)) }
            }
        }
    }
}

@Composable
private fun AppRows(items: List<ComposioToolkit>, onOpen: (ComposioToolkit) -> Unit) {
    items.forEachIndexed { i, t ->
        if (i > 0) RowDivider()
        Row(Modifier.fillMaxWidth().tap { onOpen(t) }.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            AppLogo(t, 30)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(t.name, style = HQType.body, color = HQColors.label, maxLines = 1)
                if (t.needsSignIn) Text("Needs a new sign-in", style = HQType.subheadline, color = HQColors.orange)
                else if (t.description.isNotEmpty() && !t.connected) Text(t.description, style = HQType.subheadline, color = HQColors.label2, maxLines = 1)
            }
            if (t.connected && !t.needsSignIn) Text("Connected", style = HQType.subheadline, color = HQColors.label2)
        }
    }
}

/** An app's tile: its initial on a colour of its own (Composio's logo pictures aren't fetched on Android yet). */
@Composable
private fun AppLogo(t: ComposioToolkit, size: Int) {
    val hue = (t.slug.hashCode() and 0x7fffffff) % 360
    Box(Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.27f).dp)).background(Color.hsv(hue.toFloat(), 0.55f, 0.78f)), Alignment.Center) {
        Text(t.name.take(1).uppercase(), style = HQType.headline.copy(fontWeight = FontWeight.Bold), color = Color.White)
    }
}

@Composable
private fun ComposioSetup(cm: ComposioModel) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var typed by remember { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                IconTile(Icons.Filled.Hub, Color(0xFF30B0C7), size = 56)
                Spacer(Modifier.size(12.dp))
                Text("Let Your Bots Use Your Apps", style = HQType.title2.copy(fontWeight = FontWeight.Bold), color = HQColors.label, textAlign = TextAlign.Center)
                Text("All it takes is your Composio API key. Paste it to connect Gmail, Calendar, GitHub and hundreds more, then choose which bots can use them.",
                    style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
            }
        }
        cm.setupNotice?.let { n ->
            item {
                MoreGroup {
                    Column(Modifier.padding(16.dp)) {
                        Text(n.title, style = HQType.headline, color = if (n.isError) HQColors.red else HQColors.label)
                        Text(n.message, style = HQType.subheadline, color = HQColors.label2)
                    }
                }
            }
        }
        if (cm.gatewayKeyProfile != null) item {
            MoreGroup(footer = "Your gateway already has a Composio key. To use a different one, paste it below.") {
                ActionRow(if (cm.settingUp) "Setting Up…" else "Use the Key on Your Gateway", enabled = !cm.settingUp) { scope.launch { cm.setUp(null) } }
            }
        }
        item {
            MoreGroup(header = "Your Composio API Key", footer = "Your key stays on this phone, encrypted. Nothing changes on your gateway until you turn on a bot.") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Lock, null, tint = HQColors.label2, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) {
                        if (typed.isEmpty()) Text("Composio API key", style = HQType.body, color = HQColors.label3)
                        BasicTextField(typed, { typed = it }, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label),
                            visualTransformation = PasswordVisualTransformation(), cursorBrush = SolidColor(HQColors.tint),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth())
                    }
                }
                RowDivider(16)
                ActionRow(if (cm.settingUp) "Checking Your Key…" else "Continue", enabled = typed.isNotBlank() && !cm.settingUp, busy = cm.settingUp) {
                    scope.launch { cm.setUp(typed); if (cm.phase == ComposioModel.Phase.Ready) typed = "" }
                }
            }
        }
        item {
            MoreGroup {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Don’t have a key?", style = HQType.body, color = HQColors.label)
                        Text("Composio is free. Sign up, then copy a key from Settings › API Keys.", style = HQType.subheadline, color = HQColors.label2)
                    }
                    SmallButton("Open", HQColors.tint) { openLink(context, COMPOSIO_SITE) }
                }
            }
        }
    }
}

@Composable
private fun ComposioBots(cm: ComposioModel, onBack: () -> Unit) {
    val dark = LocalHQDark.current
    LaunchedEffect(Unit) { if (cm.botStates == null) cm.loadBots() }
    MorePage("Bots", onBack) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            cm.botsNotice?.let { n -> item { MoreGroup { NoteRow("${n.title}. ${n.message}", if (n.isError) HQColors.red else HQColors.label2) } } }
            item {
                MoreGroup(footer = if (cm.allBots) "Every bot can use your apps. When you add a bot, HQ gives it your apps too; a bot made on another computer gets them the next time HQ opens."
                    else "Or choose bots one by one. A bot that’s on can use every app you connect.") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("All Bots", style = HQType.body, color = HQColors.label)
                            Text("Includes bots you create later", style = HQType.subheadline, color = HQColors.label2)
                        }
                        if (cm.applyingAll) net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
                        else HQSwitch(cm.allBots) { cm.setAllBots(it) }
                    }
                }
            }
            item {
                val n = cm.bots.size
                MoreGroup(header = if (n == 1) "1 bot" else "$n bots",
                    footer = "Turning a bot on adds Composio to it on your gateway. Turning it off takes Composio away again; your connected apps stay.") {
                    if (cm.botStates == null) NoteRow("Checking Bots…", spinner = true)
                    else cm.bots.forEachIndexed { i, b -> if (i > 0) RowDivider(58); BotRow(cm, b, dark) }
                }
            }
        }
    }
}

@Composable
private fun BotRow(cm: ComposioModel, bot: Bot, dark: Boolean) {
    val state = cm.botStates?.get(bot.profile)
    val on = state == ComposioModel.BotState.On || (state as? ComposioModel.BotState.Failed)?.on == false
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HeadView(Head.forBot(bot), 30.dp)
            Spacer(Modifier.width(12.dp))
            Text(bot.name, style = HQType.body, color = HQColors.label, modifier = Modifier.weight(1f))
            when {
                bot.profile in cm.botBusy -> net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(18.dp), strokeWidth = 2.dp)
                cm.allBots && state == ComposioModel.BotState.On -> Text("On", style = HQType.subheadline, color = SysColors.green(dark))
                else -> HQSwitch(on) { cm.setBot(bot.profile, it) }
            }
        }
        (state as? ComposioModel.BotState.Failed)?.let { f ->
            Text("Couldn’t turn ${if (f.on) "on" else "off"}: ${f.reason}", style = HQType.caption1, color = HQColors.red, modifier = Modifier.padding(start = 42.dp, top = 4.dp))
            Box(Modifier.padding(start = 42.dp, top = 6.dp)) { SmallButton("Try Again", HQColors.tint) { cm.setBot(bot.profile, f.on) } }
        }
    }
}

@Composable
private fun ComposioCategoryPage(cm: ComposioModel, category: ComposioCatalog.Category, onBack: () -> Unit, open: (ComposioToolkit) -> Unit) {
    var items by remember { mutableStateOf<List<ComposioToolkit>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) {
        error = null
        val s = cm.session ?: return@LaunchedEffect
        try {
            val order = category.slugs.withIndex().associate { it.value to it.index }
            items = cm.client.toolkits(s.id, slugs = category.slugs, limit = 30).items.sortedBy { order[it.slug] ?: 99 }
        } catch (e: CancellationException) { throw e } catch (e: ComposioError) { error = e.message }
    }
    MorePage(category.title, onBack) {
        val list = items
        when {
            list == null && error != null -> FailedState("Couldn’t Load Apps", "Composio", error!!) { tick++ }
            list == null -> PageState("Loading…", spinner = true)
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
                item { MoreGroup(footer = "Tap an app to see what your bots can do with it, then connect it.") { AppRows(list, open) } }
            }
        }
    }
}

@Composable
private fun ComposioAppPage(cm: ComposioModel, start: ComposioToolkit, onBack: () -> Unit, onBots: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val connect = remember(start.slug) { ComposioConnect() }
    var toolkit by remember(start.slug) { mutableStateOf(start) }
    var accounts by remember(start.slug) { mutableStateOf<List<ComposioAccount>?>(null) }
    var tools by remember(start.slug) { mutableStateOf<List<ComposioTool>?>(null) }
    var showAllTools by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var dialog by remember { mutableStateOf<MoreDialog?>(null) }
    var naming by remember { mutableStateOf<ComposioAccount?>(null) }
    val name = toolkit.name
    suspend fun reload() {
        val s = cm.session ?: return
        runCatching { cm.client.toolkits(s.id, slugs = listOf(toolkit.slug), limit = 1).items.firstOrNull() }.getOrNull()?.let { toolkit = it }
        accounts = if (cm.userId.isNotEmpty()) runCatching { cm.client.accounts(cm.userId, toolkit.slug) }.getOrNull() ?: accounts else emptyList()
    }
    LaunchedEffect(start.slug) {
        launch { reload() }
        tools = try { cm.client.tools(start.slug) } catch (e: CancellationException) { throw e } catch (e: ComposioError) { emptyList() }
    }
    // Back from the browser tab: read the account until Composio says it is connected.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, connect) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME && connect.phase == ComposioConnect.Phase.SIGN_IN) scope.launch {
                connect.finish(cm.client)
                if (connect.outcome == ComposioConnect.Outcome.Connected) { reload(); cm.loadHome() }
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    fun signIn() {
        val s = cm.session ?: return
        scope.launch { connect.begin(cm.client, s.id, toolkit.slug)?.let { openLink(context, it) } }
    }
    MorePage(name, onBack) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = TabBarClearance)) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    AppLogo(toolkit, 64)
                    Spacer(Modifier.size(10.dp))
                    Text(name, style = HQType.title2.copy(fontWeight = FontWeight.Bold), color = HQColors.label)
                    when {
                        toolkit.needsSignIn -> {
                            Text("Needs a new sign-in", style = HQType.headline, color = HQColors.orange)
                            Text(toolkit.account?.reason?.ifEmpty { null } ?: "Your bots can’t use $name until you sign in again.",
                                style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center)
                        }
                        toolkit.connected -> {
                            Text("Connected", style = HQType.headline, color = SysColors.green(LocalHQDark.current))
                            Text(when {
                                cm.allBots -> "All your bots can use it now."
                                cm.onBots.isEmpty() -> "Choose which bots can use it."
                                else -> "${ComposioCatalog.nameList(cm.onBots.map { it.name })} can use it now."
                            }, style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center)
                        }
                        toolkit.description.isNotEmpty() -> Text(toolkit.description, style = HQType.subheadline, color = HQColors.label2, textAlign = TextAlign.Center)
                    }
                }
            }
            if (!toolkit.connected || toolkit.needsSignIn) item {
                val footer = when (val o = connect.outcome) {
                    is ComposioConnect.Outcome.Failed -> o.reason
                    ComposioConnect.Outcome.Unfinished -> "Sign-in not finished. Tap Connect to try again."
                    ComposioConnect.Outcome.NeedsOwnApp -> ComposioClient.ownAppMessage(name)
                    else -> "You sign in to $name in a secure browser tab. Composio keeps the sign-in; HQ never sees your password."
                }
                MoreGroup(footer = footer) {
                    if (toolkit.noAuth) NoteRow("No sign-in needed. Bots that use your apps can use $name already.")
                    else ActionRow(connect.label ?: if (toolkit.needsSignIn) "Sign In to $name Again" else "Connect $name",
                        enabled = connect.phase == ComposioConnect.Phase.IDLE || connect.phase == ComposioConnect.Phase.SIGN_IN,
                        busy = connect.phase != ComposioConnect.Phase.IDLE) {
                        if (connect.phase == ComposioConnect.Phase.SIGN_IN) scope.launch { connect.finish(cm.client) } else signIn()
                    }
                }
            }
            val list = accounts.orEmpty()
            if (toolkit.connected && list.isNotEmpty()) item {
                MoreGroup(header = if (list.size == 1) "Account" else "Accounts", footer = actionError?.let { "Couldn’t disconnect: $it" } ?: "Your bots pick an account by its name.") {
                    list.forEachIndexed { i, a ->
                        if (i > 0) RowDivider(16)
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(a.title(i + 1), style = HQType.body, color = HQColors.label)
                                Text(if (a.needsSignIn) "Needs a new sign-in" else connectedOn(a.createdAt), style = HQType.subheadline,
                                    color = if (a.needsSignIn) HQColors.orange else HQColors.label2)
                            }
                            SmallButton("Name", HQColors.tint, enabled = busy == null) { naming = a }
                            Spacer(Modifier.width(8.dp))
                            SmallButton(if (busy == a.id) "Disconnecting…" else "Disconnect", HQColors.red, enabled = busy == null) {
                                val title = if (list.size == 1) name else "${a.title(i + 1)} ($name)"
                                dialog = MoreDialog("Disconnect $title?", "Your bots lose access to this $name account. You can connect it again anytime.", "Disconnect", destructive = true) {
                                    busy = a.id; actionError = null
                                    scope.launch {
                                        try { cm.client.disconnect(a.id); reload(); cm.loadHome() } catch (e: CancellationException) { throw e } catch (e: ComposioError) { actionError = e.message }
                                        busy = null
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                MoreGroup(header = "What Your Bots Can Do") {
                    val t = tools
                    when {
                        t == null -> NoteRow("Loading…", spinner = true)
                        t.isEmpty() -> NoteRow("Composio lists no actions for this app yet")
                        else -> {
                            (if (showAllTools) t else t.take(5)).forEachIndexed { i, tool ->
                                if (i > 0) RowDivider(16)
                                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                                    Text(tool.name, style = HQType.body, color = HQColors.label)
                                    if (tool.description.isNotEmpty()) Text(tool.description, style = HQType.footnote, color = HQColors.label2, maxLines = 3)
                                }
                            }
                            if (!showAllTools && t.size > 5) { RowDivider(16); FactRow("See All Actions", t.size.toString()) { showAllTools = true } }
                        }
                    }
                }
            }
            item {
                MoreGroup(header = "Bots That Will Use It",
                    footer = if (cm.onBots.isNotEmpty()) "These are the bots you turned on. Change them under Bots on the Composio page." else null) {
                    val (title, subtitle, choose) = cm.botsRow
                    Row(Modifier.fillMaxWidth().tap(onClick = onBots).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, style = HQType.body, color = HQColors.label)
                            if (subtitle.isNotEmpty()) Text(subtitle, style = HQType.subheadline, color = if (choose) HQColors.tint else HQColors.label2)
                        }
                    }
                }
            }
        }
    }
    dialog?.let { MoreConfirm(it) { dialog = null } }
    naming?.let { a ->
        net.sitekings.hermeshq.settings.TextEditDialog(
            "Account Name", ComposioAlias.shown(a.alias), help = "Your bots pick an account by its name, like “Work”.", placeholder = "Work",
            validate = { if (it.isBlank() || ComposioAlias.normalized(it) != null) null else "Use letters and numbers." },
            onSave = { text ->
                naming = null
                scope.launch {
                    try { cm.client.rename(a.id, ComposioAlias.normalized(text) ?: ""); reload() } catch (e: CancellationException) { throw e } catch (e: ComposioError) {
                        dialog = MoreDialog("Couldn’t Rename the Account", e.message)
                    }
                }
            },
            onDismiss = { naming = null },
        )
    }
}

/** "Connected Sep 29, 2026", or "Connected" when Composio sent no time. */
private fun connectedOn(iso: String): String {
    val instant = runCatching { java.time.OffsetDateTime.parse(iso).toInstant() }.getOrNull() ?: return "Connected"
    val f = java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withZone(java.time.ZoneId.systemDefault())
    return "Connected ${f.format(instant)}"
}

/** Composio's pages open in a browser tab, never a web view inside the app. */
private fun openLink(context: android.content.Context, url: String) {
    runCatching { CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url)) }
}
