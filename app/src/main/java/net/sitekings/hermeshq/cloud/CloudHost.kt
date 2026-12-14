package net.sitekings.hermeshq.cloud

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.SignIn
import net.sitekings.hermeshq.settings.SettingsColors

/**
 * The pages the gateway switcher opens over the app (iOS presents them as sheets): Hermes Cloud…, an agent's own page
 * (Manage Agent…) and Settings › Gateways (Manage Gateways…).
 */
object GatewaySheets {
    sealed class Sheet {
        /** [agentHost]: a saved Nous gateway's host; Hermes Cloud opens on that agent's page once Your Agents has loaded. */
        data class Cloud(val agentHost: String? = null) : Sheet()
        data object Gateways : Sheet()
    }

    val shown = MutableStateFlow<Sheet?>(null)

    fun openCloud(agentUrl: String? = null) {
        shown.value = Sheet.Cloud(agentUrl?.let { net.sitekings.hermeshq.settings.GatewayNaming.host(it, port = false).takeIf(String::isNotEmpty) })
    }

    fun openGateways() { shown.value = Sheet.Gateways }
    fun close() { shown.value = null }
}

/** The open sheet, drawn over whatever the app shows. Placed once by the app's host. */
@Composable
fun GatewaySheetHost(model: AppModel) {
    val sheet by GatewaySheets.shown.collectAsState()
    when (val s = sheet) {
        null -> Unit
        is GatewaySheets.Sheet.Gateways -> Box(Modifier.fillMaxSize().background(SettingsColors.page)) {
            BackHandler { GatewaySheets.close() }
            net.sitekings.hermeshq.settings.GatewayPage(model, onBack = GatewaySheets::close)
        }
        is GatewaySheets.Sheet.Cloud -> CloudSheet(model, s.agentHost)
    }
}

/** A browser sign-in that's open: returning to the app without its redirect means the person closed it. */
internal class BrowserWatch {
    @Volatile private var settled: (() -> Boolean)? = null
    @Volatile private var cancel: (() -> Unit)? = null

    fun track(settled: () -> Boolean, cancel: () -> Unit) { this.settled = settled; this.cancel = cancel }
    fun clear() { settled = null; cancel = null }

    /** Back in the app: give the redirect a moment to land, then call the sign-in off. */
    suspend fun resumed() {
        val was = cancel ?: return
        delay(1_500)
        if (cancel === was && settled?.invoke() == false) was()
    }
}

private fun openTab(context: Context, url: String) {
    CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url))
}

/** Hermes Cloud's sheet: the flow's model wired to the phone's Portal login, the browser and the saved gateways. */
@Composable
private fun CloudSheet(model: AppModel, agentHost: String?) {
    val context = LocalContext.current
    val app = context.applicationContext
    val account = (model.phase.collectAsState().value as? AppModel.Phase.SignedIn)?.account
    val watch = remember { BrowserWatch() }
    val scope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    val cloud = remember {
        val login = PortalLogin.get(app)
        val auth = PortalAuth()
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "0"
        CloudModel(
            portal = HermesCloudClient(login, appVersion = version),
            login = object : CloudLogin {
                override val isSignedIn: Boolean get() = login.isSignedIn
                override suspend fun signIn() {
                    val attempt = PortalAttempt.start(auth)
                    watch.track({ attempt.settled }, attempt::cancel)
                    try {
                        openTab(context, attempt.authorizeUrl)
                        attempt.finish(auth, login)
                    } finally { watch.clear() }
                }
                override fun signOut() = login.signOut()
            },
            connector = CloudConnector { agent ->
                val attempt = SignIn.startNous(agent.dashboardUrl ?: throw GatewayError("unreachable"))
                watch.track({ attempt.settled }, attempt::cancel)
                try {
                    openTab(context, attempt.authorizeUrl)
                    attempt.finish().let { if (it.label == null) it.copy(label = agent.name) else it }
                } finally { watch.clear() }
            },
            gateways = object : CloudGateways {
                override val accounts: List<GatewayAccount> get() = model.accounts.value
                override val currentKey: String? get() = model.connection?.http?.account?.key
                override fun rename(key: String, label: String) = model.renameAccount(key, label)
                override fun remove(key: String) = model.removeAccount(key)
            },
            pending = CloudPending.Prefs(app),
            scope = scope,
            envStore = CloudEnvNames.Prefs(app),
        ).also { it.openHost = agentHost }
    }
    cloud.onConnected = { signedIn -> GatewaySheets.close(); model.adoptAccount(signedIn) }
    // [update-flow] The agent's own Hermes version, through its saved gateway's sign-in on this phone, else the public
    // status route at its dashboard address.
    cloud.hermesVersion = { agent -> CloudVersionReader.read(agent, cloud.savedGateway(agent)?.takeIf { it.signedIn }?.let { a ->
        if (a.key == model.connection?.http?.account?.key) model.connection?.http else model.secondaryHttp(a)
    }) }
    cloud.onFeedback = { ok -> if (ok) net.sitekings.hermeshq.settings.Haptics.success(app) else net.sitekings.hermeshq.settings.Haptics.error(app) }
    DisposableEffect(Unit) { onDispose { scope.cancel() } }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) scope.launch { watch.resumed() } }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(Unit) { if (account?.isDemo != true) cloud.appear() }

    fun close() {
        if (cloud.phase == CloudModel.Phase.SUCCESS) { cloud.finish(); return }
        cloud.leave()
        GatewaySheets.close()
    }
    BackHandler {
        when {
            cloud.routes.isNotEmpty() -> cloud.back()
            cloud.closable -> close()
        }
    }
    CloudPage(cloud, demo = account?.isDemo == true, onClose = ::close, openUrl = { net.sitekings.hermeshq.settings.openUrl(context, it) })
    net.sitekings.hermeshq.ui.more.HermesUpdateCenterSheet()
}

/** [update-flow] A Nous agent's Hermes version from its own `/api/status`. Null when neither way answers. */
internal object CloudVersionReader {
    suspend fun read(agent: CloudAgent, http: net.sitekings.hermeshq.net.GatewayHttp?): String? {
        if (http != null) {
            val v = runCatching { net.sitekings.hermeshq.more.CommandCenterApi(http).status().version }.getOrNull()
            if (!v.isNullOrBlank()) return v
        }
        val base = agent.dashboardUrl ?: return null
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            runCatching {
                val url = net.sitekings.hermeshq.net.GatewayAddress.endpoint(base, "/api/status", emptyList())
                val req = okhttp3.Request.Builder().url(url).header("Accept", "application/json").build()
                net.sitekings.hermeshq.net.HttpBase.client.newBuilder().callTimeout(8, java.util.concurrent.TimeUnit.SECONDS).build()
                    .newCall(req).execute().use { r ->
                        if (r.code != 200) null
                        else (net.sitekings.hermeshq.net.HermesJson.parseToJsonElement(r.body?.string().orEmpty()) as? kotlinx.serialization.json.JsonObject)
                            ?.get("version")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }?.takeIf { it.isNotBlank() }
                    }
            }.getOrNull()
        }
    }
}
