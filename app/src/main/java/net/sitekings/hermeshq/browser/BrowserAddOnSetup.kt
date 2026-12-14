package net.sitekings.hermeshq.browser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str
import net.sitekings.hermeshq.settings.PluginWords

/**
 * Installing or updating the browser add-on from Watch Browser (upstream `PushSetupOffer.installBrowser` /
 * `updateBrowser` and the add-on sheet's steps): `plugins.manage install` of hermes-hq-browser over the main profile's
 * copy (forced, switched on), its version read back, then Hermes restarts and the add-on's `/health` is watched until it
 * answers at the version this build wants. Only the main profile: once Hermes restarts, the add-on adds itself to every
 * other bot. Upstream asks the main bot to restart Hermes from its chat; this app can't send that message from here, so
 * the owner restarts it, as the notification add-on's install on Android does. When Hermes's plugin manager won't take
 * it (too old, a refused scan, the old dispatch-browser still there), the page offers upstream's request for the main
 * bot to copy.
 */
class BrowserAddOnSetup(
    private val scope: CoroutineScope,
    private val call: suspend (method: String, params: JsonObject, timeoutMs: Long) -> JsonElement,
    private val health: suspend () -> JsonElement?,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    sealed class Phase {
        data object Idle : Phase()
        data object Checking : Phase()
        data object Installing : Phase()
        /** Installed ([version] when the list gave one); the owner restarts Hermes, the page watches `/health`. */
        data class Restart(val version: String?) : Phase()
        /** On at the version wanted: the viewer checks again and opens. */
        data class Done(val version: String?) : Phase()
        /** The newest add-on out ([have]) is still older than this build asks for ([want]). Nothing needs restarting. */
        data class NotOut(val have: String, val want: String) : Phase()
        /** The manager can't or won't install it: the request for the main bot instead. */
        data class Refused(val update: Boolean, val why: String) : Phase()
        /** Hermes didn't come back with the add-on in time. */
        data class TimedOut(val update: Boolean) : Phase()
    }

    var phase: Phase = Phase.Idle
        private set(value) { field = value; onChange?.invoke(value) }
    /** Told every phase change (the page mirrors it into Compose state). */
    var onChange: ((Phase) -> Unit)? = null
    private var job: Job? = null

    val busy: Boolean get() = phase == Phase.Checking || phase == Phase.Installing || phase is Phase.Restart

    fun start(update: Boolean) {
        if (busy) return
        phase = Phase.Checking
        job = scope.launch {
            try { run(update) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                phase = Phase.Refused(update, UNREACHABLE)
            }
        }
    }

    fun reset() { job?.cancel(); job = null; phase = Phase.Idle }

    private suspend fun run(update: Boolean) {
        // The plugin manager answers on the main bot's list.
        val listed = try { list() } catch (e: RpcException) {
            phase = Phase.Refused(update, if (e.code == -32601 || e.message.contains("unknown method", ignoreCase = true)) TOO_OLD else UNREACHABLE)
            return
        }
        // The old dispatch-browser needs its browser toolsets kept while it goes: that is the main bot's job.
        if (listed.any { it.str("name") == BrowserAddOn.OLD_NAME }) { phase = Phase.Refused(update, OLD_COPY); return }
        phase = Phase.Installing
        val answer = try {
            call("plugins.manage", buildJsonObject {
                put("action", "install"); put("profile", "default"); put("identifier", BrowserAddOn.SOURCE); put("force", true); put("enable", true)
            }, 120_000).asObj()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        val ok = answer != null && (answer.bool("ok") == true || answer.str("plugin_name") != null || answer.str("name") != null) && answer.bool("consent_required") != true
        if (!ok) { phase = Phase.Refused(update, REFUSED); return }
        val version = try { list().firstOrNull { it.str("name") == BrowserAddOn.NAME }?.str("version")?.takeIf { PluginWords.versionAtLeast(it, "0") } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (version != null && !PluginWords.versionAtLeast(version, BrowserAddOn.WANTED_VERSION)) {
            phase = Phase.NotOut(version, BrowserAddOn.WANTED_VERSION)
            return
        }
        phase = Phase.Restart(version)
        watch(update, version)
    }

    /** `/health` every 3 s for 4 minutes, then every 20 s up to 15, until it answers on at the version wanted. */
    private suspend fun watch(update: Boolean, version: String?) {
        val began = clock()
        while (true) {
            val elapsed = clock() - began
            if (elapsed > FIFTEEN_MINUTES) break
            val now = try { health() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (BrowserAddOn.isOn(now)) { phase = Phase.Done(BrowserAddOn.version(now).ifEmpty { version }); return }
            sleep(if (elapsed < FOUR_MINUTES) 3_000 else 20_000)
        }
        phase = Phase.TimedOut(update)
    }

    private suspend fun list(): List<JsonObject> {
        val answer = call("plugins.manage", buildJsonObject { put("action", "list"); put("profile", "default") }, 30_000).asObj()
        val rows = answer?.get("plugins") as? JsonArray ?: throw IllegalStateException("No plugin list")
        return rows.mapNotNull { it.asObj() }
    }

    companion object {
        const val FOUR_MINUTES = 4 * 60_000L
        const val FIFTEEN_MINUTES = 15 * 60_000L
        const val TOO_OLD = "This Hermes is too old to add plugins from the app."
        const val UNREACHABLE = "Hermes didn’t answer. It may be restarting."
        const val REFUSED = "Hermes wouldn’t take the add-on from the app."
        const val OLD_COPY = "Hermes still has the browser add-on under its old name, dispatch-browser, which needs a careful swap."
        const val RESTART_LINE = "The add-on is installed. Now restart Hermes on its computer (hermes dashboard or hermes serve, and the gateway if it runs on its own). Watch Browser opens once it’s back."

        /** The button that starts it, by what the add-on needs. */
        fun button(update: Boolean) = if (update) BrowserAddOn.UPDATE_BUTTON else "Install the Add‑on"

        /** The page's words for a phase: title and line. */
        fun words(phase: Phase): Pair<String, String?> = when (phase) {
            Phase.Idle -> "" to null
            Phase.Checking -> "Checking Hermes…" to null
            Phase.Installing -> "Installing the Browser Add‑on…" to null
            is Phase.Restart -> "Restart Hermes to Finish" to RESTART_LINE
            is Phase.Done -> (phase.version?.let { "Browser Add‑on $it Is On" } ?: "Browser Add‑on Is On") to null
            is Phase.NotOut -> "Add‑on ${phase.want} Isn’t Out Yet" to
                "This version of the app needs browser add‑on ${phase.want}, but the newest one out is ${phase.have}, and Hermes has it now. Nothing needs restarting."
            is Phase.Refused -> (if (phase.update) "Couldn’t Update the Add‑on" else "Couldn’t Install the Add‑on") to
                "${phase.why} Copy this request and send it to your main bot in its chat, and it does the rest."
            is Phase.TimedOut -> "Browser Add‑on Isn’t On Yet" to "Hermes hasn’t restarted with the add‑on. Restart it on its computer, then try again."
        }
    }
}
