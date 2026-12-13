package net.sitekings.hermeshq.ui

import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.net.GatewayAccount
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.ProbeResult
import net.sitekings.hermeshq.net.SignIn

/** Address → probe → Sign in with Nous and/or username + password (spec 01 §8). */
@Composable
fun SignInScreen(model: AppModel, prefill: GatewayAccount?, reason: String?, onCancel: (() -> Unit)?) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(prefill?.url ?: "") }
    var username by remember { mutableStateOf(prefill?.username?.takeIf { !it.startsWith("nous:") } ?: "") }
    var password by remember { mutableStateOf("") }
    var probe by remember { mutableStateOf(if (prefill?.isNous == true) ProbeResult(true, nous = true) else ProbeResult(false)) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(reason) }
    var attempt by remember { mutableStateOf<SignIn.NousAttempt?>(null) }

    // [links] A connect link (hermes://connect?url=…) fills the address; it never signs in by itself.
    val linked by model.signInAddress.collectAsState()
    LaunchedEffect(linked) {
        val given = linked ?: return@LaunchedEffect
        model.signInAddress.value = null
        address = given; username = ""; password = ""; error = null
    }

    // Probe 600 ms after typing stops; apply only if the field still holds the same text.
    LaunchedEffect(address) {
        if (!SignIn.let { net.sitekings.hermeshq.net.GatewayAddress.shouldProbe(address) }) return@LaunchedEffect
        delay(600)
        val asked = address
        val r = SignIn.probe(asked)
        if (address == asked) probe = r
    }

    // Returning from the browser without the redirect landing means the person cancelled.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                val a = attempt ?: return@LifecycleEventObserver
                scope.launch {
                    delay(1500)
                    if (attempt === a && !a.settled) { a.cancel(); attempt = null; busy = false }
                }
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    fun fail(e: Throwable) {
        busy = false
        val own = probe.ownLoginProvider != null
        error = when (e) {
            is GatewayError -> SignInCopy.message(e.code, own) ?: e.friendly
            is net.sitekings.hermeshq.net.GatewayAddress.Invalid -> SignInCopy.message(e.code, own)
            else -> SignInCopy.message("gateway-error", own)
        }?.ifEmpty { null }
    }

    fun signInNous() {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try {
                val a = model.startNous(address)
                attempt = a
                CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(ctx, Uri.parse(a.authorizeUrl))
                model.finishNous(a)
                attempt = null
            } catch (e: Exception) {
                attempt = null
                fail(e)
            }
        }
    }

    fun signInPassword() {
        if (busy || address.isBlank() || username.isBlank() || password.isEmpty()) return
        busy = true; error = null
        scope.launch {
            try {
                model.signInPassword(address, username, password)
                password = ""
            } catch (e: Exception) { fail(e) }
        }
    }

    fun tryDemo() {
        if (busy) return
        busy = true; error = null
        scope.launch {
            try { model.signInDemo() } catch (e: Exception) { fail(e) }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(40.dp))
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(net.sitekings.hermeshq.R.drawable.hq_app_icon),
                contentDescription = null,
                modifier = Modifier.size(72.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)),

            )
            Text("HQ", style = MaterialTheme.typography.headlineLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Text(
                SignInCopy.subtitle(probe),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            HQField(
                label = "Hermes Address", value = address, onChange = { address = it; error = null }, placeholder = "my-mac.tail1234.ts.net",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = if (probe.known && !probe.showPassword) ImeAction.Go else ImeAction.Next),
                keyboardActions = KeyboardActions(onGo = { signInNous() }),
            )
            if (probe.showBrowser) {
                HQCapsuleButton(probe.ownLoginLabel ?: "Sign in with Nous", prominent = true, enabled = !busy && address.isNotBlank(), onClick = ::signInNous)
            }
            if (probe.showBrowser && probe.showPassword) {
                Text("or with a password", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (probe.showPassword) {
                HQField(
                    label = "Username", value = username, onChange = { username = it; error = null },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                )
                HQField(
                    label = "Password", value = password, onChange = { password = it; error = null },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { signInPassword() }),
                )
                HQCapsuleButton(
                    if (busy) "Signing In…" else "Sign In", prominent = !probe.showBrowser,
                    enabled = !busy && address.isNotBlank() && username.isNotBlank() && password.isNotEmpty(), onClick = ::signInPassword,
                )
            }
            if (busy) net.sitekings.hermeshq.ui.kit.ActivitySpinner(Modifier.size(28.dp))
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
            Spacer(Modifier.height(4.dp))
            HQCapsuleButton("Try the Demo", prominent = false, enabled = !busy, onClick = ::tryDemo)
            Text(
                SignInCopy.DEMO_NOTE,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            // [cloud] A Hermes that Nous hosts: Hermes Cloud lists the account's agents or makes the first.
            HQCapsuleButton(net.sitekings.hermeshq.cloud.CloudCopy.ONBOARD_TITLE, prominent = false, enabled = !busy) { net.sitekings.hermeshq.cloud.GatewaySheets.openCloud() }
            Text(
                net.sitekings.hermeshq.cloud.CloudCopy.ONBOARD_TEXT,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            if (onCancel != null) TextButton(onClick = onCancel) { Text("Cancel") }
            Spacer(Modifier.height(24.dp))
            Text(
                SignInCopy.footnote(probe),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
        }
    }
}

/** The form's words, from upstream App/SignIn/SignInDriving.swift (SignInCopy), with "this phone" for the device. */
object SignInCopy {
    private const val DEVICE = "This phone"
    const val DEMO_NOTE = "No Hermes yet? Try HQ with invented bots. The demo runs on this phone and sends nothing anywhere."
    private val messages = mapOf(
        "auth-rejected" to "Hermes didn’t accept that username or password.",
        "bad-credentials" to "Hermes didn’t accept that username or password.",
        "no-password" to "No password sign-in here: try Sign in with Nous, or add HERMES_DASHBOARD_BASIC_AUTH_USERNAME and HERMES_DASHBOARD_BASIC_AUTH_PASSWORD to ~/.hermes/.env on the computer running Hermes and restart the Hermes dashboard.",
        "signed-out" to "Sign in to Hermes to continue.",
        "session-ended" to "Your session on this Hermes ended. Enter your password to sign in again.",
        "insecure-url" to "Use an https:// address. Plain http:// works only for private addresses: your local network, a VPN such as Tailscale or WireGuard, and names ending in .local, .lan, .internal or .home.arpa.",
        "invalid-url" to "Enter the full address, like https://my-mac.tail1234.ts.net.",
        "missing-fields" to "Enter the address, username and password.",
        "unreachable" to "Can’t reach that address. Check that it’s typed right and that the computer running Hermes is on. If you use Tailscale, check that it’s on here too.",
        "timeout" to "Hermes didn’t answer in time. Check that the computer running it is on and awake, and that Tailscale is on if you use it.",
        "tls" to "$DEVICE doesn’t trust the HTTPS certificate at this address. Use a certificate from a public authority, such as Tailscale HTTPS.",
        "not-hermes" to "That address answered, but it isn’t Hermes. Check the address, including any :port at the end.",
        "rate-limited" to "Hermes is limiting sign-in attempts. Wait a minute, then try again.",
        "gateway-error" to "Couldn’t sign in. Check the Hermes address and try again.",
        "tailscale-off" to "Turn on Tailscale to reach your Hermes, then try again.",
        "gateway-outdated" to "The computer running Hermes runs a version of Hermes that’s too old for HQ. Update Hermes on it, then try again.",
        "host-rejected" to "Hermes doesn’t accept connections at this address yet. On the computer running Hermes, set HERMES_DASHBOARD_PUBLIC_URL in ~/.hermes/.env to this exact address, restart the Hermes dashboard, then try again.",
        "nous-unavailable" to "This Hermes doesn’t offer Sign in with Nous yet. Sign in with its username and password.",
        "nous-cancelled" to "",
        "nous-failed" to "Nous sign-in didn’t finish. Try again.",
        "not-owner" to "This Nous account isn’t allowed in. Sign in with the one this Hermes was set up with.",
    )
    private val ownLogin = mapOf(
        "nous-failed" to "The sign-in didn’t finish. Try again.",
        "not-owner" to "This account isn’t allowed in. Sign in with the one this Hermes was set up for.",
        "nous-unavailable" to "This Hermes doesn’t offer a browser sign-in to apps. Sign in with its username and password.",
    )

    fun message(code: String, ownLoginProvider: Boolean): String? =
        (if (ownLoginProvider) ownLogin[code] else null) ?: messages[code]

    private fun ways(p: ProbeResult) = when {
        !p.known -> "both"
        (p.nous || p.ownLoginProvider != null) && !p.password -> "nous"
        p.password && !(p.nous || p.ownLoginProvider != null) -> "password"
        else -> "both"
    }

    fun subtitle(p: ProbeResult): String {
        val own = p.ownLoginProvider != null
        return when (ways(p)) {
            "password" -> "This Hermes uses a username and password. To sign in with your Nous account instead, it needs a one-time setup on its computer."
            "nous" -> if (own) "This Hermes uses its own sign-in page. Use the account it was set up with." else "This Hermes uses Nous sign-in. Use the Nous account it was set up with."
            else -> if (own && p.known) "This Hermes has its own sign-in page, and a username and password." else "Paste or type the address of your Hermes, then sign in."
        }
    }

    fun footnote(p: ProbeResult): String = when {
        ways(p) == "nous" && p.ownLoginProvider != null -> "You sign in on your own sign-in page, in a secure browser tab; HQ never sees that password. Your session stays encrypted on this phone to reconnect."
        ways(p) == "nous" -> "Nous handles the sign-in in a secure browser tab; HQ never sees your Nous password. Your session stays encrypted on this phone to reconnect."
        else -> "HQ keeps your session encrypted on this phone to reconnect. Your password is never stored."
    }
}

/** iOS's sign-in field: a small grey label over a filled, rounded field. */
@Composable
private fun HQField(
    label: String, value: String, onChange: (String) -> Unit, placeholder: String = "",
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default, keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = net.sitekings.hermeshq.ui.kit.HQType.footnote.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
            color = net.sitekings.hermeshq.ui.kit.HQColors.label2, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
        Box(
            Modifier.fillMaxWidth().height(50.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                .background(net.sitekings.hermeshq.ui.kit.HQColors.fill3).padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, style = net.sitekings.hermeshq.ui.kit.HQType.body, color = net.sitekings.hermeshq.ui.kit.HQColors.label3)
            androidx.compose.foundation.text.BasicTextField(
                value, onChange, singleLine = true, visualTransformation = visualTransformation,
                keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
                textStyle = net.sitekings.hermeshq.ui.kit.HQType.body.copy(color = net.sitekings.hermeshq.ui.kit.HQColors.label),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(net.sitekings.hermeshq.ui.kit.HQColors.tint),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** A full-width capsule: tinted when [prominent], else a grey fill with tinted words. */
@Composable
private fun HQCapsuleButton(title: String, prominent: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val tint = net.sitekings.hermeshq.ui.kit.HQColors.tint
    Box(
        Modifier.fillMaxWidth().height(50.dp).clip(androidx.compose.foundation.shape.CircleShape)
            .background(if (prominent) tint.copy(alpha = if (enabled) 1f else 0.4f) else net.sitekings.hermeshq.ui.kit.HQColors.fill3)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title, style = net.sitekings.hermeshq.ui.kit.HQType.headline,
            color = if (prominent) androidx.compose.ui.graphics.Color.White else tint.copy(alpha = if (enabled) 1f else 0.4f),
        )
    }
}
