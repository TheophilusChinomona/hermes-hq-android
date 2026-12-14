package net.sitekings.hermeshq.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.browser.BrowserCloud
import net.sitekings.hermeshq.browser.BrowserCloudApi
import net.sitekings.hermeshq.diagnostics.AppLog
import net.sitekings.hermeshq.more.MoreWire
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType

/**
 * Settings › Browser › Browser Use Cloud (upstream BrowserCloudSettings.swift): the person's Browser Use API key and
 * "Use for All Bots", which puts every bot on the computer in Browser Use Cloud, new bots too (browser add-on 3.10+).
 * The key goes to the computer running Hermes only and is never shown again (the add-on answers with a short hint).
 * [onUpdateAddOn] opens Plugin Updates; a gateway without the add-on gets the main bot's install request instead.
 */
@Composable
fun BrowserCloudPage(model: AppModel, onUpdateAddOn: () -> Unit, onBack: () -> Unit) {
    val http = model.connection?.http
    val api = remember(http) { http?.let { BrowserCloudApi(it) } }
    val host = MoreWire.hostPhrase
    val hostSentence = host.replaceFirstChar { it.uppercase() }
    val scope = rememberCoroutineScope()
    var cloud by remember { mutableStateOf<BrowserCloud?>(null) }
    var offersAll by remember { mutableStateOf(false) }
    var hosted by remember { mutableStateOf(false) }
    var addOnMissing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var loadFailure by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var skipped by remember { mutableStateOf(emptyList<String>()) }
    var askingKey by remember { mutableStateOf<Boolean?>(null) } // non-null: the key dialog, true: then Use for All Bots
    var confirmingForget by remember { mutableStateOf(false) }
    var confirmingOff by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    val otherBrowser = if (hosted) "the browser Hermes Cloud gives it" else "its own browser on $host"

    LaunchedEffect(api, reload) {
        loading = true; loadFailure = null
        try {
            val found = api?.settings()
            cloud = found?.cloud; offersAll = found?.offersAll ?: false; hosted = found?.hosted ?: false; addOnMissing = false
        } catch (e: CancellationException) { throw e } catch (e: BrowserCloudApi.AddOnMissing) {
            cloud = null; addOnMissing = true
        } catch (e: Exception) {
            AppLog.note("browser", "read Browser Use Cloud failed: ${(e as? GatewayError)?.status ?: e.javaClass.simpleName}")
            loadFailure = MoreWire.reason(e)
        } finally { loading = false }
    }

    fun refused(e: Exception, fallback: String): String = BrowserCloudApi.detail(e) ?: fallback

    fun applyAll(on: Boolean) {
        val a = api ?: return
        if (working != null) return
        working = if (on) "Switching every bot to Browser Use Cloud…" else if (hosted) "Switching every bot back to Hermes Cloud’s browser…" else "Giving every bot its own browser back…"
        scope.launch {
            try {
                val answer = a.setAll(on)
                cloud = answer
                skipped = if (on) answer.skipped else emptyList()
                AppLog.note("browser", "cloud for all bots: ${if (on) "on" else "off"}, ${answer.skipped.size} skipped")
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                AppLog.note("browser", "cloud for all bots: failed${(e as? GatewayError)?.status?.let { " (HTTP $it)" } ?: ""}")
                failure = refused(e, "$hostSentence didn’t make that change. Try again.")
            } finally { working = null }
        }
    }

    fun saveKey(typed: String, thenAll: Boolean) {
        val key = typed.trim()
        val a = api ?: return
        if (key.isEmpty() || working != null) return
        working = "Checking the key with Browser Use…"
        scope.launch {
            try {
                cloud = a.saveKey(key)
                AppLog.note("browser", "cloud key: saved")
                working = null
                if (thenAll) applyAll(true)
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                working = null
                AppLog.note("browser", "cloud key: ${(e as? GatewayError)?.status?.let { "refused (HTTP $it)" } ?: "failed"}")
                failure = refused(e, "$hostSentence couldn’t check the key. Try again.")
            }
        }
    }

    fun forgetKey() {
        val a = api ?: return
        if (working != null) return
        working = "Removing the key…"
        scope.launch {
            try {
                // All bots first: without a key none of them could open a browser.
                if (cloud?.all == true) a.setAll(false)
                cloud = a.saveKey("")
                skipped = emptyList()
                AppLog.note("browser", "cloud key: removed")
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                AppLog.note("browser", "cloud key: remove failed")
                failure = "$hostSentence couldn’t remove the key. Try again."
            } finally { working = null }
        }
    }

    fun setAll(on: Boolean) {
        val c = cloud ?: return
        if (c.all == on) return
        when {
            !on -> confirmingOff = true
            c.keySet -> applyAll(true)
            else -> askingKey = true
        }
    }

    Box(Modifier.fillMaxSize()) {
        SettingsPage("Browser Use Cloud", onBack) {
            val c = cloud
            when {
                loading && c == null -> item(key = "loading") { LoadingRow() }
                c == null && loadFailure != null -> item(key = "failed") {
                    net.sitekings.hermeshq.ui.more.PageState("Couldn’t Load Browser Use Cloud", loadFailure, retry = { reload++ })
                }
                c != null -> {
                    group("key", footer = "Your key from browser-use.com, saved on $host only. Browser Use bills your account by the minute while a bot’s cloud browser is open.") {
                        Box(Modifier.testTag("settings.cloud.key")) {
                            NavRow("API Key", value = if (c.keySet) (c.keyHint ?: "Saved") else "Add", chevron = false, enabled = working == null) { askingKey = false }
                        }
                        if (c.keySet) Box(Modifier.testTag("settings.cloud.forget")) {
                            ActionRow("Remove API Key", destructive = true, enabled = working == null) { confirmingForget = true }
                        }
                    }
                    if (offersAll) {
                        val about = if (c.all) {
                            if (hosted) "Every bot on $host browses in Browser Use Cloud, and so does any bot you add. To put one bot back, choose Hermes Cloud’s Browser in its Bot Info › Browser."
                            else "Every bot on $host browses in Browser Use Cloud, and so does any bot you add. To keep one bot on its own browser, choose Its Own Profile in its Bot Info › Browser."
                        } else "Puts every bot on $host in a Browser Use Cloud browser, and any bot you add later. You can watch and take over as before. To switch just one bot, use its Bot Info › Browser."
                        val line = BrowserCloud.skippedLine(skipped)
                        group("all", footer = if (line != null) "$line\n\n$about" else about) {
                            Box(Modifier.testTag("settings.cloud.all")) {
                                SwitchRow("Use for All Bots", c.all, enabled = working == null) { setAll(it) }
                            }
                        }
                    } else {
                        group("all") {
                            Text("Update the browser add‑on on $host to switch every bot at once. Until then, choose Browser Use Cloud for each bot in its Bot Info › Browser.",
                                style = HQType.body, color = HQColors.label2, modifier = Modifier.padding(16.dp).testTag("settings.cloud.all.unavailable"))
                        }
                    }
                }
                else -> group("unavailable") {
                    Text(
                        if (addOnMissing) "Your bots can browse in cloud browsers on your own Browser Use account, where you can watch them and take over. It needs Hermes HQ’s small browser add‑on on $host."
                        else "The browser add‑on on $host doesn’t offer this yet. Once it’s updated you can add your Browser Use API key here and have your bots browse in the cloud.",
                        style = HQType.body, color = HQColors.label2, modifier = Modifier.padding(16.dp).testTag("settings.cloud.unavailable"),
                    )
                    if (addOnMissing) {
                        if (MainBotRequest.canAsk(model)) Box(Modifier.testTag("settings.cloud.setup")) {
                            ActionRow("Ask ${MainBotRequest.mainBotName(model)} to Install It", enabled = working == null) {
                                scope.launch {
                                    try { MainBotRequest.queue(model, MainBotRequest.browserInstall, MainBotRequest.BROWSER_TITLE) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                                        failure = (e as? MainBotRequest.Failure)?.message ?: MainBotRequest.COULD_NOT_SEND
                                    }
                                }
                            }
                        }
                    } else Box(Modifier.testTag("settings.cloud.setup")) {
                        ActionRow("Update the Browser Add‑on", enabled = working == null) { onUpdateAddOn() }
                    }
                }
            }
        }
        working?.let { w ->
            Row(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 24.dp).clip(RoundedCornerShape(50)).background(HQColors.fill3)
                    .padding(horizontal = 20.dp, vertical = 12.dp).testTag("settings.cloud.working"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(18.dp))
                Text(w, style = HQType.subheadline, color = HQColors.label)
            }
        }
    }

    askingKey?.let { thenAll ->
        TextEditDialog(
            title = if (cloud?.keySet == true) "Change the Browser Use API Key" else "Browser Use API Key",
            initial = "",
            help = "Paste a key from your Browser Use account (browser-use.com). It’s saved on $host only, and bots there use it to open cloud browsers that Browser Use bills to you.",
            placeholder = "API key", secret = true,
            validate = { if (it.isBlank()) "" else null },
            onSave = { key -> askingKey = null; saveKey(key, thenAll) },
            onDismiss = { askingKey = null },
        )
    }
    failure?.let { f ->
        HQAlert(onDismissRequest = { failure = null }, title = { Text("Couldn’t Change Browser Use Cloud") }, text = { Text(f) },
            confirmButton = { TextButton(onClick = { failure = null }) { Text("OK") } })
    }
    if (confirmingForget) ConfirmDialog(
        "Remove the Browser Use API Key?",
        when {
            cloud?.all == true -> "Use for All Bots turns off and every bot goes back to $otherBrowser."
            hosted -> "Bots set to Browser Use Cloud can’t open a browser until you add a key again or switch them back to Hermes Cloud’s browser."
            else -> "Bots set to Browser Use Cloud can’t open a browser until you add a key again or switch them back to their own."
        },
        "Remove", destructive = true, onConfirm = { confirmingForget = false; forgetKey() }, onDismiss = { confirmingForget = false },
    )
    if (confirmingOff) ConfirmDialog(
        "Turn Off Browser Use Cloud for All Bots?",
        if (hosted) "Every bot goes back to the browser Hermes Cloud gives it, which can’t be watched here. You can still choose Browser Use Cloud for one bot in Bot Info › Browser."
        else "Every bot goes back to its own browser on $host, with the sign-ins it had there. You can still choose Browser Use Cloud for one bot in Bot Info › Browser.",
        "Turn Off", onConfirm = { confirmingOff = false; applyAll(false) }, onDismiss = { confirmingOff = false },
    )
}
