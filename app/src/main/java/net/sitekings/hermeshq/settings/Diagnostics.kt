package net.sitekings.hermeshq.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import net.sitekings.hermeshq.diagnostics.AppLog
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.BuildConfig
import net.sitekings.hermeshq.net.GatewayConnection
import java.security.MessageDigest
import java.time.Instant

/**
 * Settings › About › Diagnostics (upstream `DiagnosticsView` + `DiagnosticsReport`): a read-only report with no checks,
 * built from what this phone knows. Copied text names the gateway by a short hash, never its address.
 */
object DiagnosticsReport {
    data class Row(val label: String, val value: String, val private: Boolean = false)
    data class Section(val title: String, val rows: List<Row>)

    const val INTRO = "Copy this and send it with a bug report. Passwords, tokens, cookies and web-address details are removed, but error text is included, so read it before you share it."

    fun linkWords(link: GatewayConnection.Link?): String = when (link) {
        null, GatewayConnection.Link.SignedOut -> "Signed Out"
        GatewayConnection.Link.Ready -> "Connected"
        GatewayConnection.Link.Connecting -> "Connecting…"
        GatewayConnection.Link.Paused -> "Paused"
        is GatewayConnection.Link.Down -> "Offline"
    }

    fun build(online: Boolean, address: String?, link: GatewayConnection.Link?, hermes: String?, bots: Int, now: Long): List<Section> {
        val app = Section("App", listOf(
            Row("Version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"),
            Row("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"),
            Row("Network", if (online) "Online" else "Offline"),
        ))
        val gateway = Section("Gateway", listOfNotNull(
            address?.let { Row("Address", it, private = true) },
            Row("Connection", linkWords(link)),
            (link as? GatewayConnection.Link.Down)?.let { Row("Offline for", "${((now - it.since) / 1000).coerceAtLeast(0)} s") },
            hermes?.let { Row("Hermes", it) },
            Row("Bots", bots.toString()),
        ))
        val errors = Section("Recent errors", (link as? GatewayConnection.Link.Down)?.let { listOf(Row("Connection", redact(it.reason).take(300))) } ?: emptyList())
        return listOf(app, gateway, errors)
    }

    /** Removes what [DiagnosticsReport] never shares: URLs' paths and queries, bearer tokens, cookies, emails. */
    fun redact(text: String): String = text
        .replace(Regex("""(?i)(bearer|token|cookie|password|secret|key)[=: ]+\S+"""), "$1 [removed]")
        .replace(Regex("""https?://[^\s/]+(/\S*)?"""), "[address]")
        .replace(Regex("""[\w.+-]+@[\w-]+\.[\w.]+"""), "[email]")

    fun tag(address: String): String =
        "gw-" + MessageDigest.getInstance("SHA-256").digest(address.toByteArray()).take(4).joinToString("") { "%02x".format(it) }

    fun text(sections: List<Section>, now: Long): String = buildString {
        appendLine("HQ diagnostics"); appendLine(Instant.ofEpochMilli(now).toString())
        sections.forEach { s ->
            appendLine(if (s.title == "Recent errors") "Recent errors (${s.rows.size})" else s.title)
            if (s.rows.isEmpty()) appendLine("  None since launch")
            s.rows.forEach { r -> appendLine("  ${r.label}: ${if (r.private) tag(r.value) else redact(r.value)}") }
        }
    }.trimEnd()

    fun online(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(false)
}

@Composable
fun DiagnosticsPage(model: AppModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val conn = model.connection
    val link by (conn?.link ?: remember { kotlinx.coroutines.flow.MutableStateFlow<GatewayConnection.Link?>(null) }).collectAsState()
    val roster by model.roster.collectAsState()
    var hermes by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(conn) { hermes = conn?.let { c -> runCatching { SettingsApi(c).hermesVersion() }.getOrNull() } }
    LaunchedEffect(copied) { if (copied) { delay(2000); copied = false } }
    val now = System.currentTimeMillis()
    val sections = DiagnosticsReport.build(DiagnosticsReport.online(context), conn?.http?.baseUrl, link, hermes, roster.bots.size, now)
    SettingsPage("Diagnostics", onBack) {
        item(key = "intro") { SectionFooter(DiagnosticsReport.INTRO) }
        group("copy") {
            ActionRow(if (copied) "Copied" else "Copy Diagnostics") {
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?.setPrimaryClip(ClipData.newPlainText("HQ diagnostics", DiagnosticsReport.text(sections, now)))
                copied = true
            }
            // Share Logs: the redacted app log and crash records as one zip (upstream LogSharing).
            ActionRow(net.sitekings.hermeshq.diagnostics.LogSharing.TITLE) {
                if (sharing) return@ActionRow
                sharing = true
                AppLog.note("screen", "share logs")
                scope.launch {
                    val zip = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        net.sitekings.hermeshq.diagnostics.LogSharing.zip(AppLog.directory, java.io.File(context.cacheDir, "shared"))
                    }
                    sharing = false
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        if (zip != null) {
                            type = "application/zip"
                            putExtra(android.content.Intent.EXTRA_STREAM, net.sitekings.hermeshq.ui.attachments.MediaIntents.uri(context, zip))
                            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        } else {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_TEXT, DiagnosticsReport.text(sections, now))
                        }
                    }
                    runCatching { context.startActivity(android.content.Intent.createChooser(send, "Share Logs").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { AppLog.note("screen", "share logs: no app to share with") }
                }
            }
        }
        item(key = "share-logs-note") { SectionFooter(remember { net.sitekings.hermeshq.diagnostics.LogSharing.summary(AppLog.directory) }) }
        sections.forEach { s ->
            group("s-${s.title}", header = s.title) {
                if (s.rows.isEmpty()) InfoRow("None since launch.", "")
                s.rows.forEach { r -> InfoRow(r.label, r.value) }
            }
        }
    }
}
