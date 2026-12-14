package net.sitekings.hermeshq.settings.bots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.BuildConfig
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.net.LoopbackRelay
import net.sitekings.hermeshq.settings.ActionRow
import net.sitekings.hermeshq.settings.ConfirmDialog
import net.sitekings.hermeshq.settings.FailureAlert
import net.sitekings.hermeshq.settings.FailureCard
import net.sitekings.hermeshq.settings.FieldRow
import net.sitekings.hermeshq.settings.Haptics
import net.sitekings.hermeshq.settings.InfoRow
import net.sitekings.hermeshq.settings.LoadingRow
import net.sitekings.hermeshq.settings.NavRow
import net.sitekings.hermeshq.settings.SectionFooter
import net.sitekings.hermeshq.settings.SettingsApi
import net.sitekings.hermeshq.settings.SettingsCard
import net.sitekings.hermeshq.settings.SettingsGroup
import net.sitekings.hermeshq.settings.SettingsPage
import net.sitekings.hermeshq.settings.SheetPage
import net.sitekings.hermeshq.settings.SwitchRow
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/** Capabilities › Connectors (upstream connectors list): Add a Connector, then each MCP server with its state and switch. */
@Composable
internal fun ConnectorsBody(api: CapabilitiesApi, bot: String, open: (CapPage) -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<McpServer>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(api, reload) {
        while (true) {
            try { list = api.servers(); error = null } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (list == null) error = SettingsApi.errorText(e)
            }
            delay(10_000)
        }
    }
    val rows = list
    Column {
        SettingsGroup {
            ActionRow("Add a Connector") { open(CapPage.AddConnector) }
        }
        when {
            rows == null && error != null -> FailureCard("Connectors failed to load. $error", onRetry = { error = null; reload++ })
            rows == null -> LoadingRow()
            rows.isEmpty() -> SectionFooter("No connectors on $bot yet. Add one with its web address or command.")
            else -> SettingsGroup(header = "Connectors", footer = "A connector brings an app’s tools to $bot. Changes apply to new chats.") {
                rows.forEach { c ->
                    val words = listOfNotNull(c.statusWords, c.plugin?.takeIf { c.fromPlugin }?.let { "From plugin $it" }).joinToString("\n")
                    SwitchNavRow(c.title, words, c.enabled, enabled = !c.fromPlugin, onOpen = { open(CapPage.Connector(c.name)) },
                        onToggle = if (c.fromPlugin) null else { on ->
                            list = rows.map { if (it.name == c.name) it.copy(enabled = on) else it }
                            scope.launch {
                                guarded({ list = rows; failure = "Couldn’t Change ${c.title}" to it }) { api.setConnector(c.name, on); reload++ }
                            }
                        })
                }
            }
        }
    }
    failure?.let { (t, m) -> FailureAlert(t, m, null) { failure = null } }
}

/**
 * Signing in to a connector with OAuth (upstream `McpSignIn`): the app listens on loopback ([LoopbackRelay]), the
 * gateway starts the flow with that redirect, the provider's page opens in a Custom Tab, the relay hands the callback
 * to the gateway and the gateway's poll says when it is done. The code and state go to the gateway only, never a log.
 */
object McpSignIn {
    sealed class Outcome {
        data class SignedIn(val tools: Int) : Outcome()
        data object Cancelled : Outcome()
        data class Failed(val reason: String) : Outcome()
    }

    const val TOO_OLD = "This gateway’s Hermes is too old to sign in to connectors from your phone. Update Hermes on the computer running Hermes, or sign in there."

    @Volatile private var running = false

    /** The provider's page must be https (loopback http only in debug builds) and send its redirect to this phone's listener. */
    fun accepts(authUrl: String, redirect: String, debug: Boolean = BuildConfig.DEBUG): Boolean {
        val uri = runCatching { java.net.URI(authUrl) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase()
        val allowed = scheme == "https" || (debug && scheme == "http" && (uri.host == "127.0.0.1" || uri.host == "localhost"))
        if (!allowed) return false
        val param = uri.rawQuery?.split('&')?.firstOrNull { it.substringBefore('=') == "redirect_uri" }?.substringAfter('=', "") ?: return false
        return runCatching { java.net.URLDecoder.decode(param, "UTF-8") }.getOrNull() == redirect
    }

    suspend fun run(api: CapabilitiesApi, server: String, openPage: (String) -> Unit, lifetimeMs: Long = 360_000): Outcome {
        if (running) return Outcome.Failed("Another sign-in is still open. Finish or close it first.")
        running = true
        val relay = try { LoopbackRelay.start() } catch (e: Exception) { running = false; return Outcome.Failed("Couldn’t open the sign-in page. Try again.") }
        val redirect = "http://127.0.0.1:${relay.port}/callback"
        var session: String? = null
        var outcome: Outcome = Outcome.Cancelled
        try {
            val started = api.oauthStart(server, redirect)
            session = started.sessionId
            if (!accepts(started.authUrl, redirect)) return Outcome.Failed(TOO_OLD).also { outcome = it }
            openPage(started.authUrl)
            outcome = coroutineScope {
                val relayed = async {
                    val cb = runCatching { relay.result.await() }.getOrNull() ?: return@async
                    if (cb.code == null && (cb.error == null || cb.state == null)) return@async
                    runCatching { api.oauthCallback(server, started.sessionId, cb.code, cb.error, cb.state, cb.iss) }
                }
                val deadline = System.currentTimeMillis() + lifetimeMs
                var failures = 0
                var result: Outcome? = null
                while (result == null) {
                    if (System.currentTimeMillis() > deadline) { result = Outcome.Failed("The sign-in took too long. Try again."); break }
                    try {
                        val poll = api.oauthPoll(server, started.sessionId)
                        failures = 0
                        when (poll.status) {
                            "approved" -> result = Outcome.SignedIn(poll.tools)
                            "error" -> result = Outcome.Failed(poll.errorMessage.ifEmpty { "The sign-in didn’t finish. Try again." }.let(McpEntryMask::text))
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        if (++failures >= 3) result = Outcome.Failed("Lost the gateway while signing in. Try again.")
                    }
                    if (result == null) delay(1_000)
                }
                relayed.cancel()
                result ?: Outcome.Cancelled
            }
            return outcome
        } catch (e: Exception) {
            outcome = if (e is CancellationException) Outcome.Cancelled else Outcome.Failed(if (isUnknownMethod(e)) TOO_OLD else SettingsApi.errorText(e))
            if (e is CancellationException) throw e
            return outcome
        } finally {
            relay.close()
            if (outcome !is Outcome.SignedIn) session?.let { s -> kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { api.oauthCancel(server, s) } }
            running = false
        }
    }
}

internal fun openInCustomTab(context: android.content.Context, url: String) {
    runCatching { androidx.browser.customtabs.CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, android.net.Uri.parse(url)) }
}

/**
 * A connector's page (upstream `ConnectorPageController`): its state, switch and sign-in; the tools it brings, each with
 * a switch saved as the connector's tool rules (`tools.include` / `tools.exclude`); Advanced; and Remove.
 */
@Composable
internal fun ConnectorPage(api: CapabilitiesApi, bot: String, name: String, open: (CapPage) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf<McpServer?>(null) }
    var gone by remember { mutableStateOf(false) }
    var probe by remember { mutableStateOf<McpProbe?>(null) }
    var probing by remember { mutableStateOf(false) }
    var entry by remember { mutableStateOf<JsonObject?>(null) }
    var draft by remember { mutableStateOf(ToolDraft()) }
    var levels by remember { mutableStateOf(ToolLevelSupport.NONE) }
    var filter by remember { mutableStateOf<McpToolPermission?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var signing by remember { mutableStateOf<Job?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var refresh by remember { mutableStateOf(false) }
    val title = ConnectorTitle.title(name)

    LaunchedEffect(api, name, reload) {
        try {
            val s = api.servers().firstOrNull { it.name == name }
            server = s; gone = s == null; error = null
            if (s != null && s.enabled) {
                probing = true
                val p = runCatching { api.mcpTest(name, refresh) }.getOrElse { e ->
                    if (e is CancellationException) throw e
                    McpProbe(false, emptyList(), SettingsApi.errorText(e), false, null)
                }
                probe = p
                val e = runCatching { api.mcpEntry(name) }.getOrNull()
                entry = e
                draft = ToolDraft.read(p.tools.map { it.name }, e, draft)
                probing = false; refresh = false
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = SettingsApi.errorText(e); probing = false
        }
    }
    DisposableEffect(Unit) { onDispose { signing?.cancel() } }
    // The asking levels only where this computer's add-on enforces them (a level nobody enforces would be an empty promise).
    LaunchedEffect(api, name) { levels = api.addOnToolLevels(); if (!levels.enforced) filter = null }

    fun signIn() {
        signing = scope.launch {
            when (val o = McpSignIn.run(api, name, { openInCustomTab(context, it) })) {
                is McpSignIn.Outcome.SignedIn -> { Haptics.success(context); notice = "Signed in. ${o.tools} ${if (o.tools == 1) "tool" else "tools"} ready."; api.reloadMcp(); refresh = true; reload++ }
                is McpSignIn.Outcome.Failed -> failure = "Couldn’t Sign In to $title" to o.reason
                McpSignIn.Outcome.Cancelled -> Unit
            }
            signing = null
        }
    }

    SettingsPage(title, onBack) {
        val s = server
        when {
            gone -> item { SectionFooter("This connector is no longer on your gateway.") }
            s == null && error != null -> item { FailureCard("Couldn’t load this connector. $error", onRetry = { error = null; reload++ }) }
            s == null -> item { LoadingRow() }
            else -> {
                item {
                    SettingsGroup(footer = s.description ?: if (s.fromPlugin) "Provided by the ${s.plugin} plugin." else null) {
                        SwitchRow("On for $bot", s.enabled, enabled = !s.fromPlugin && !busy) { on ->
                            server = s.copy(enabled = on)
                            scope.launch { guarded({ server = s; failure = "Couldn’t Change $title" to it }) { api.setConnector(name, on); reload++ } }
                        }
                        InfoRow("Status", s.statusWords)
                        if (s.transport.isNotBlank()) InfoRow("Type", s.transport)
                    }
                }
                notice?.let { n -> item { SettingsGroup { NoteLine(n, HQColors.tint) } } }
                if (s.usesOAuth || probe?.needsSignIn == true) item {
                    SettingsGroup(footer = "The sign-in page opens in your browser. Its tokens stay on ${MoreWire.hostPhrase}.") {
                        if (signing != null) {
                            NoteLine("Waiting for the sign-in to finish…")
                            ActionRow("Cancel Sign-In") { signing?.cancel(); signing = null }
                        } else ActionRow(if (s.oauthTokensPresent == true) "Sign In Again" else "Sign In") { signIn() }
                    }
                }
                item {
                    val p = probe
                    val names = p?.tools?.map { it.name }.orEmpty()
                    val footer = when {
                        !s.enabled -> "$title is off. Turn it on with the switch above to read the tools it brings."
                        p == null || probing -> null
                        p.needsSignIn -> "Sign in to $title to read its tools."
                        !p.ok -> ConnectorTitle.failureDetail(p.error.orEmpty(), s.command != null, s.url != null)
                        names.isEmpty() -> "No tools."
                        levels.enforced && !s.fromPlugin && levels.asks -> "Auto-review asks before a call that changes something. Needs approval asks every time. $bot waits for your answer."
                        levels.enforced && !s.fromPlugin -> "Hermes on ${MoreWire.hostPhrase} is too old to ask you. Until it is updated, a tool set to Auto-review or Needs approval is refused when it would have asked."
                        else -> "${names.size - draft.off.size} of ${names.size} on. A tool that is off is hidden from $bot."
                    }
                    SettingsGroup(header = "Tools", footer = footer) {
                        if (s.enabled && (p == null || probing)) LoadingRow()
                        p?.tools?.takeIf { s.enabled && !probing }?.let { tools ->
                            ConnectorToolRows(tools, draft, levels.enforced && !s.fromPlugin, filter, enabled = !busy, onFilter = { filter = it }) { draft = it }
                        }
                        if (s.enabled && !probing) ActionRow("Refresh Tools", enabled = !busy) { refresh = true; reload++ }
                    }
                }
                if (draft.dirty) item {
                    SettingsGroup(footer = draft.summary(levels.enforced && !s.fromPlugin)) {
                        ActionRow(if (busy) "Saving…" else "Save Tool Changes", enabled = !busy) {
                            busy = true
                            scope.launch {
                                val names = draft.tools
                                guarded({ failure = "Couldn’t Save" to it }) {
                                    when (val o = api.saveToolPolicies(name, draft.policies(), names)) {
                                        ToolRulesOutcome.Saved, ToolRulesOutcome.Unchanged -> {
                                            draft = draft.committed(); Haptics.success(context)
                                            entry = runCatching { api.mcpEntry(name) }.getOrNull()
                                            draft = ToolDraft.read(names, entry, null)
                                        }
                                        ToolRulesOutcome.Gone -> { gone = true }
                                        is ToolRulesOutcome.RolledBack -> { draft = draft.discard(); failure = "Couldn’t Save" to "${o.reason} The connector was put back as it was." }
                                        is ToolRulesOutcome.Lost -> failure = "Couldn’t Save" to "${o.reason} The connector is off this bot. Add it again on ${MoreWire.hostPhrase}."
                                    }
                                }
                                busy = false
                            }
                        }
                        ActionRow("Discard Changes", enabled = !busy) { draft = draft.discard() }
                    }
                }
                item {
                    SettingsGroup {
                        NavRow("Advanced", help = "The configuration and logs") { open(CapPage.ConnectorAdvanced(name)) }
                    }
                }
                if (!s.fromPlugin) item {
                    SettingsGroup {
                        ActionRow("Remove $title", destructive = true, enabled = !busy) { confirmRemove = true }
                    }
                }
            }
        }
    }
    if (confirmRemove) ConfirmDialog("Remove $title?", "$bot loses its tools in new chats. You can add it again later.", "Remove", destructive = true, onConfirm = {
        confirmRemove = false; busy = true
        scope.launch {
            val done = guarded({ failure = "Couldn’t Remove $title" to it }) { api.mcpRemove(name); api.reloadMcp(); true }
            busy = false
            if (done == true) { Haptics.success(context); onBack() }
        }
    }, onDismiss = { confirmRemove = false })
    failure?.let { (t, m) -> FailureAlert(t, m, null) { failure = null } }
}

/** The lines after the last "===== starting MCP server 'name' =====" marker, up to the next marker (the web's rule). */
internal fun mcpLogSection(lines: List<String>, name: String): List<String>? {
    val marker = Regex("^=+ starting MCP server '(.+)' =+$")
    val start = lines.indexOfLast { marker.matchEntire(it.trim())?.groupValues?.get(1) == name }.takeIf { it >= 0 } ?: return null
    return lines.drop(start + 1).takeWhile { !marker.matches(it.trim()) }
}

/** Connector › Advanced (upstream `ConnectorAdvancedController`): its entry and its log, read only, credentials masked. */
@Composable
internal fun ConnectorAdvancedPage(api: CapabilitiesApi, name: String, onBack: () -> Unit) {
    var config by remember { mutableStateOf<String?>(null) }
    var configState by remember { mutableStateOf("loading") }
    var lines by remember { mutableStateOf<List<String>?>(null) }
    var logsFailed by remember { mutableStateOf(false) }

    LaunchedEffect(api, name) {
        val server = runCatching { api.servers().firstOrNull { it.name == name } }.getOrNull()
        if (server?.fromPlugin == true) configState = "plugin" else try {
            val e = api.mcpEntry(name)
            if (e == null) configState = "missing" else { config = McpEntryMask.pretty(e); configState = "shown" }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            configState = "failed"
        }
        val stdio = server?.command != null || server?.transport == "stdio"
        while (true) {
            try {
                var raw: List<String>? = null
                if (stdio) raw = mcpLogSection(api.logs("mcp", 500, null), name)
                if (raw == null) raw = api.logs("agent", 300, name)
                lines = raw.takeLast(300).map { if (it.length > 2000) it.take(2000) + "…" else it }
                logsFailed = false
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (lines == null) logsFailed = true
            }
            delay(4_000)
        }
    }
    SettingsPage("Advanced", onBack) {
        item {
            net.sitekings.hermeshq.settings.SectionHeader("Configuration")
            SettingsCard {
                Text(
                    when (configState) {
                        "shown" -> config.orEmpty()
                        "plugin" -> "This connector comes with a plugin. Its configuration is part of the plugin."
                        "missing" -> "This connector isn’t in the gateway’s configuration."
                        "failed" -> "Couldn’t load the configuration."
                        else -> "Loading…"
                    },
                    style = HQType.footnote.copy(fontFamily = FontFamily.Monospace), color = HQColors.label, modifier = Modifier.padding(14.dp),
                )
            }
            SectionFooter("Read-only on your phone, with keys, tokens and passwords hidden. Edit this connector’s configuration on ${MoreWire.hostPhrase}.")
        }
        item {
            net.sitekings.hermeshq.settings.SectionHeader("Logs")
            SettingsCard {
                Text(
                    when {
                        logsFailed -> "Couldn’t load the logs."
                        lines == null -> "Loading…"
                        lines!!.isEmpty() -> "Nothing logged for this connector yet."
                        else -> lines!!.takeLast(120).joinToString("\n")
                    },
                    style = HQType.caption1.copy(fontFamily = FontFamily.Monospace), color = HQColors.label2, modifier = Modifier.padding(14.dp),
                )
            }
        }
    }
}

/** "Add a Connector" (upstream `AddConnectorController`): a web address (with OAuth or a bearer token) or a command. */
@Composable
internal fun AddConnectorPage(api: CapabilitiesApi, bot: String, onDone: (String?) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(ConnectorDraft()) }
    var existing by remember { mutableStateOf<List<String>>(emptyList()) }
    var refused by remember { mutableStateOf<Set<String>>(emptySet()) }
    var adding by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<Pair<String, String>?>(null) }
    var discard by remember { mutableStateOf(false) }

    LaunchedEffect(api) { existing = runCatching { api.servers().map { it.name } }.getOrDefault(emptyList()) }
    val taken = existing + refused
    val canAdd = draft.isComplete(taken) && !adding
    androidx.activity.compose.BackHandler { if (draft != ConnectorDraft() && !adding) discard = true else onCancel() }

    SheetPage("Add a Connector", "Cancel", { if (draft != ConnectorDraft() && !adding) discard = true else onCancel() }, if (adding) "Adding…" else "Add", canAdd, onTrailing = {
        val name = draft.trimmedName
        val config = draft.config
        val bearer = draft.bearer
        adding = true
        scope.launch {
            try {
                api.mcpAdd(name, config, bearer)
                draft = draft.copy(token = "")
                api.reloadMcp()
                Haptics.success(context)
                adding = false
                onDone(name)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                adding = false
                val why = ConnectorDraft.reason(e)
                if (why == null) { Haptics.error(context); refused = refused + name } else failure = "Couldn’t Add $name" to why
            }
        }
    }) {
        item {
            val nameNote = when {
                draft.trimmedName.isNotEmpty() && !draft.nameValid -> "Use letters, numbers, dots, dashes and underscores (64 at most)."
                draft.trimmedName.isNotEmpty() && draft.nameTaken(taken) -> "That name is already used."
                else -> "How $bot and its chats refer to it."
            }
            SettingsGroup(footer = nameNote) { FieldRow(draft.name, { draft = draft.copy(name = it) }, "Name") }
        }
        item { Segmented(null, listOf("web", "command"), mapOf("web" to "Web Address", "command" to "Command"), if (draft.web) "web" else "command") { draft = draft.copy(web = it == "web") } }
        if (draft.web) {
            item {
                SettingsGroup(footer = if (draft.url.isNotBlank() && !draft.urlValid) "Enter an http or https address." else null) {
                    FieldRow(draft.url, { draft = draft.copy(url = it) }, "https://mcp.example.com/mcp", label = "Address")
                }
            }
            item {
                SettingsGroup(header = "Sign-In", footer = when (draft.auth) {
                    ConnectorDraft.Auth.OAUTH -> "After it’s added, open it and sign in. The page opens in your browser."
                    ConnectorDraft.Auth.BEARER -> "The token is sent to your gateway once and never shown again."
                    ConnectorDraft.Auth.NONE -> null
                }) {
                    ConnectorDraft.Auth.entries.forEach { a ->
                        net.sitekings.hermeshq.settings.RadioRow(a.title, draft.auth == a) { draft = draft.copy(auth = a) }
                    }
                }
            }
            if (draft.auth == ConnectorDraft.Auth.BEARER) item {
                SettingsGroup {
                    SecretField(draft.token, { draft = draft.copy(token = it) }, "Token")
                }
            }
            item {
                PairsGroup("Headers", "Add Header", draft.headers, secretValues = true) { draft = draft.copy(headers = it) }
            }
        } else {
            item {
                SettingsGroup(footer = "The command runs on ${MoreWire.hostPhrase}.") {
                    FieldRow(draft.command, { draft = draft.copy(command = it) }, "npx", label = "Command")
                    draft.args.forEachIndexed { i, a ->
                        FieldRow(a, { v -> draft = draft.copy(args = draft.args.toMutableList().also { l -> l[i] = v }) }, "Argument", label = "Argument ${i + 1}")
                    }
                    ActionRow("Add Argument") { draft = draft.copy(args = draft.args + "") }
                    if (draft.args.isNotEmpty()) ActionRow("Remove Last Argument", destructive = true) { draft = draft.copy(args = draft.args.dropLast(1)) }
                }
            }
            item { PairsGroup("Environment", "Add Variable", draft.env, secretValues = true) { draft = draft.copy(env = it) } }
            item { SettingsGroup { FieldRow(draft.cwd, { draft = draft.copy(cwd = it) }, "Optional", label = "Working Folder") } }
        }
        item { SectionFooter("Add only servers you trust: a connector’s tools run for $bot.") }
    }
    if (discard) ConfirmDialog("Discard Changes?", "This connector isn’t added yet.", "Discard", destructive = true, onConfirm = { discard = false; onCancel() }, onDismiss = { discard = false })
    failure?.let { (t, m) -> FailureAlert(t, m, null) { failure = null } }
}

@Composable
private fun SecretField(value: String, onChange: (String) -> Unit, placeholder: String) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        androidx.compose.foundation.text.BasicTextField(
            value, onChange, singleLine = true, textStyle = HQType.body.copy(color = HQColors.label),
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(HQColors.tint),
            decorationBox = { inner -> if (value.isEmpty()) Text(placeholder, style = HQType.body, color = HQColors.label3); inner() },
            modifier = Modifier.padding(0.dp),
        )
    }
}

/** Key/value pairs (headers, env): a secret-looking key's value is typed into a masked field. */
@Composable
private fun PairsGroup(title: String, add: String, pairs: List<Pair<String, String>>, secretValues: Boolean, onChange: (List<Pair<String, String>>) -> Unit) {
    SettingsGroup(header = title) {
        pairs.forEachIndexed { i, (k, v) ->
            FieldRow(k, { nk -> onChange(pairs.toMutableList().also { it[i] = nk to v }) }, "Name")
            val secret = secretValues && Regex("(?:key|token|secret|passw(?:or)?d|authorization|cookie|credential|bearer)", RegexOption.IGNORE_CASE).containsMatchIn(k)
            if (secret) SecretField(v, { nv -> onChange(pairs.toMutableList().also { it[i] = k to nv }) }, "Value")
            else FieldRow(v, { nv -> onChange(pairs.toMutableList().also { it[i] = k to nv }) }, "Value")
        }
        ActionRow(add) { onChange(pairs + ("" to "")) }
        if (pairs.isNotEmpty()) ActionRow("Remove Last", destructive = true) { onChange(pairs.dropLast(1)) }
    }
}
