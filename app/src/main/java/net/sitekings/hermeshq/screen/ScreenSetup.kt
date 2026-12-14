package net.sitekings.hermeshq.screen

import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.AppModel
import net.sitekings.hermeshq.diagnostics.AppLog
import net.sitekings.hermeshq.model.ChatMessage.Role
import net.sitekings.hermeshq.net.RpcException
import java.io.InputStream
import java.security.MessageDigest

// [screen] "Set up with Hermes" and Enable Screen Control (upstream HermesKit/Screen/ScreenSetup.swift,
// LiveChatSession+ScreenSetup.swift, App/Screen/AppModel+Screen.swift, docs/spec/3x-screen.md §5.13): the words, the
// installer the app carries, and the request the bot's own chat receives. The app never unpacks or runs the
// installer: it is opaque data handed to the owner's own gateway, exactly as the iPhone hands it over.

object ScreenSetupPrompt {
    /** The iPhone's prompt, word for word (the gateway stores it as the message, so it can be read in the chat later). */
    val paragraphs: List<String> = listOf(
        "Set up live Mac screen sharing for me in Hermes HQ on ${net.sitekings.hermeshq.more.MoreWire.hostPhrase} for this chat. Do the setup yourself and verify it; do not send me a list of terminal commands.",
        "The attached hermes-hq-screen-setup source bundle came with Hermes HQ. Verify its SHA-256 against the value below before extracting it to a fresh directory with /usr/bin/ditto -x -k so executable permissions are preserved. Read hermes-hq-screen-setup/SETUP.md and scripts/setup-screen-helper.py, then run the installer by its absolute path with python3 and --control --wait-permissions 60 --json. Run it on the Mac hosting this gateway using an available host execution route; if your terminal runs in Docker or over SSH, verify the host route first and report a missing route as a blocker. If the bundle includes a signed Hermes HQ Screen.app, prefer that app and pass its absolute extracted path with --app so no compiler or signing identity is required on this Mac. The working directory is not assumed to contain the Hermes HQ repository. Use the attached bundle; do not invent a download URL or require a preexisting checkout. If the source attachment is unavailable, explain that exact blocker.",
        "Set up both viewing and remote control. This click authorizes installing the helper and plugin and enabling screen sharing and remote input with --control. Preserve the existing profile access and signing-team restrictions. The Mac's whole console will be visible to gateway users who have access to Screen. Keep its visible Stop sharing control. Ask me only for actions macOS requires me to take locally, such as approving Screen Recording, Accessibility, or an administrator password. Explain both permissions up front in one short checklist: Screen Recording lets me see the Mac; Accessibility lets me move its pointer, click, and type. Do not bypass macOS permissions, weaken signing checks, use ad hoc signing for the installed helper. If this Mac still has the older screen plugin or helper app from before the rename, the installer carries their settings over and removes them so only one helper runs (macOS keeps the existing permissions); if it reports it could not remove the old plugin, run the removal command it reports yourself. If Xcode, a suitable signing identity, or permission is missing, report the precise remaining requirement without claiming success.",
        "While I approve permissions, keep checking with the installer rather than asking me to send a new message after each approval. If macOS requires Quit & Reopen, relaunch only this helper using its existing launcher and check again. After a bounded wait, report the exact outstanding permission with a single next action; never claim it is ready early.",
        "Use the installer's check mode (--check --json --control) and hermes hq-screen doctor to verify the helper signature, plugin compatibility and Screen Recording. If Hermes must restart to load the plugin, use its existing managed service or launcher, preserve its arguments and profile, and make the restart survive this chat's connection closing. Do not kill unmanaged processes or restart unrelated services. After any restart, reconnect and verify the actual gateway answering Hermes HQ: /api/plugins/hermes-hq-screen/health must report installed and enabled, no drift or blocker, and a live helper with ok and tcc.screen true; this bot's display.status must report supported, installed, no missing dependencies or blocker, and This Mac. Start the display normally if the helper is idle. Verify health.control is true and helper.tcc.events is true for Accessibility. Viewing alone does not complete this request. Local setup is verified only after these live checks succeed. A successful build or installer exit alone is insufficient; report a pending restart or permission honestly. Then tell me to open this bot's Screen. Confirm live sharing only after an actual screen frame appears; the health checks alone do not prove the stream works.",
    )

    val text: String = paragraphs.joinToString("\n\n")
    /** SHA-256 of [text], the iPhone's (a unit test holds the text to it). */
    const val SHA256 = "fb7b7a4dc80eae6c0a0ca41068874f2e22e22d494d9345c3f59009aca11c6107"
    /** What the chat shows for the request. */
    const val QUEUE_TITLE = "Set up live screen sharing on my Mac and verify it."

    /** The message sent: the prompt, then where the gateway put the installer, its hash and the signed helper's path. */
    fun message(refText: String, sha256: String, helperAppPath: String?): String {
        var out = "$text\n\nInstaller source: $refText\nSHA-256: $sha256"
        if (!helperAppPath.isNullOrEmpty()) out += "\nSigned helper inside the bundle: $helperAppPath"
        return out
    }
}

/** Why a setup request did not start. The words are the iPhone's. */
sealed class ScreenSetupError(val message: String) {
    data object NotConnected : ScreenSetupError("This bot’s gateway is no longer connected.")
    data object ChatDidNotOpen : ScreenSetupError("Hermes could not open this bot’s chat. Try again.")
    data object NotReady : ScreenSetupError("This bot’s chat did not become ready for setup. Try again.")
    data class Installer(val said: String?) : ScreenSetupError(said?.takeIf { it.isNotBlank() } ?: "Hermes could not receive the Mac screen installer. Try again.")
    data object ChangedBeforeStart : ScreenSetupError("The chat connection changed before setup could start. Try again.")
    data object NotQueued : ScreenSetupError("Hermes could not queue the setup request in this chat. Try again.")

    class Thrown(val error: ScreenSetupError) : Exception(error.message)

    companion object { const val ALERT_TITLE = "Couldn’t Start Screen Setup" }
}

/** The installer source the app ships: the exact bytes the iPhone app ships (assets/screen/HermesHQScreenSetup.zip). */
data class ScreenSetupBundle(val filename: String, val dataUrl: String, val sha256: String, val helperAppPath: String) {
    companion object {
        const val FILENAME = "hermes-hq-screen-setup.zip"
        const val ASSET = "screen/HermesHQScreenSetup.zip"
        const val BYTE_COUNT = 550_200
        const val EXPECTED_SHA256 = "71ff241d0a3e803b8a457a9df5f91c14df48c1f227893d785974837af0c8de09"
        const val HELPER_APP_PATH = "hermes-hq-screen-setup/Hermes HQ Screen.app"

        fun hex(data: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

        /** The asset's bytes, refused unless they are the bytes that were reviewed (never a silent send without it). */
        fun verified(data: ByteArray?): ScreenSetupBundle {
            if (data == null || data.size != BYTE_COUNT) throw ScreenSetupError.Thrown(ScreenSetupError.Installer(null))
            val hash = hex(data)
            if (hash != EXPECTED_SHA256) throw ScreenSetupError.Thrown(ScreenSetupError.Installer(null))
            return ScreenSetupBundle(FILENAME, "data:application/zip;base64," + Base64.encodeToString(data, Base64.NO_WRAP), hash, HELPER_APP_PATH)
        }

        /** Reads and checks the installer off the main thread. */
        suspend fun load(open: () -> InputStream): ScreenSetupBundle = withContext(Dispatchers.IO) {
            verified(runCatching { open().use { it.readBytes() } }.getOrNull())
        }
    }
}

/** What the gateway answered to `file.attach`. */
object ScreenSetupAttach {
    /** The `ref_text` to name in the prompt; throws the gateway's own words when it did not take the file. */
    fun refText(answer: JsonElement?): String {
        val o = answer as? JsonObject
        val ref = (o?.get("ref_text") as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        val attached = (o?.get("attached") as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true
        if (!attached || ref.isBlank()) throw ScreenSetupError.Thrown(ScreenSetupError.Installer((o?.get("message") as? JsonPrimitive)?.takeIf { it.isString }?.content))
        return ref
    }

    fun params(runtime: String, profile: String, bundle: ScreenSetupBundle): JsonObject = buildJsonObject {
        put("session_id", runtime); put("profile", profile); put("name", bundle.filename); put("data_url", bundle.dataUrl)
    }
}

/** The setup card's words (§5.13), exact. */
object ScreenSetupCopy {
    fun heading(controlOnly: Boolean) = if (controlOnly) "Enable Screen Control" else "Set Up Viewing and Control"

    /** Three short points, each led by its first words; the sharing warning's mark in orange. */
    data class Point(val lead: String, val rest: String, val warning: Boolean = false)
    val points = listOf(
        Point("Hermes installs a small helper", " on your Mac and reports its progress in your bot’s chat."),
        Point("Your Mac asks you to approve", " Screen Recording to view, and Accessibility to click and type."),
        Point("Your whole screen is shared,", " with pointer and keyboard control, with people who have Screen access on your gateway.", warning = true),
    )
    const val UPDATE = "Hermes will also check whether your gateway needs an update."
    const val REQUESTED = "Setup was requested in your bot’s chat. Hermes will report any permissions or requirements that still need attention."
    const val OPENING = "Opening setup…"
    const val SHEET_TITLE = "Screen Control"
    const val ENABLE_ROW = "Enable Screen Control"

    fun primary(requested: Boolean, controlOnly: Boolean, working: Boolean): String = when {
        working -> OPENING
        requested -> "Continue with Hermes"
        controlOnly -> "Enable Control with Hermes"
        else -> "Set Up with Hermes"
    }

    fun check(working: Boolean) = if (working) "Checking…" else "Check Setup"
}

/** "Check Setup"'s one line, from the Mac screen plugin's health and the bot's `display.status` (upstream `MacScreenReadiness`). */
object MacScreenReadiness {
    const val READY = "Viewing and control are ready. Open Screen, then tap Take Control to use the pointer and keyboard."

    fun message(health: JsonElement?, status: ScreenStatus?): String {
        val h = health as? JsonObject
        fun flag(o: JsonObject?, k: String): Boolean? = (o?.get(k) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
        fun text(o: JsonObject?, k: String): String? = (o?.get(k) as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(ScreenWire::plain)?.takeIf { it.isNotEmpty() }
        if (flag(h, "installed") != true) return "The Mac screen plugin is not loaded in this gateway yet."
        if (text(h, "platform") != "darwin") return "Live Mac screen sharing needs a Mac gateway."
        val drift = h?.get("drift") as? kotlinx.serialization.json.JsonArray
        if (flag(h, "ok") != true || drift == null || drift.isNotEmpty()) return "The screen plugin could not verify compatibility with this Hermes version."
        if (flag(h, "enabled") != true) return "Screen sharing is not enabled on the Mac yet."
        (text(h, "blocker") ?: status?.blocker?.takeIf { it.isNotEmpty() })?.let { return it }
        if (status?.supported != true) return "This bot does not have access to the Mac’s screen."
        if (!status.installed || status.missing.isNotEmpty() || !status.isMac) return "This gateway has not finished loading the Mac screen setup."
        val helper = h["helper"] as? JsonObject
        if (helper.isNullOrEmpty()) return "The Mac screen helper has not answered yet. Open Screen to start it."
        if (flag(helper, "ok") != true) return "The Mac screen helper has not reported a healthy status yet."
        val tcc = helper["tcc"] as? JsonObject
        if (flag(tcc, "screen") != true) return "Allow Screen Recording for Hermes HQ Screen on the Mac."
        if (flag(h, "control") != true) return "Viewing is ready. Finish setup with Hermes to enable pointer, clicks, and typing."
        if (flag(tcc, "events") != true) return "Allow Accessibility for Hermes HQ Screen on the Mac to use control."
        if (flag(helper, "paused") == true) return "Resume sharing from Hermes HQ Screen’s menu on the Mac."
        text(helper, "capture_error")?.let { return it }
        if (!status.running) return "The Mac screen helper is ready. Open Screen to start sharing."
        return READY
    }
}

/**
 * Which bots had setup requested in this run, and the request in flight per bot (a second tap joins the first),
 * keyed by gateway account and profile so one gateway's request never shows under another's.
 */
object ScreenSetupLedger {
    val submitted = HashSet<String>()
    val inFlight = HashMap<String, CompletableDeferred<ScreenSetupError?>>()
    fun key(accountKey: String, profile: String) = "$accountKey|$profile"
    fun requested(key: String) = key in submitted || inFlight.containsKey(key)
}

/**
 * Hands the installer to this bot's own chat on its gateway (`file.attach`, a stale runtime resumed once) and queues
 * the setup request through the chat's normal send (queued behind a running reply, sent at once when idle), then opens
 * that chat. One request at a time per bot. Returns why it didn't start, or null.
 */
object ScreenSetupRequest {
    suspend fun request(model: AppModel, profile: String, resume: Boolean, installer: () -> InputStream): ScreenSetupError? {
        val conn = model.connection ?: return ScreenSetupError.NotConnected
        val accountKey = conn.http.account.key
        val key = ScreenSetupLedger.key(accountKey, profile)
        ScreenSetupLedger.inFlight[key]?.let { return it.await() }
        val pending = CompletableDeferred<ScreenSetupError?>()
        ScreenSetupLedger.inFlight[key] = pending
        val result = try {
            run(model, conn, accountKey, profile, key, resume, installer)
        } catch (e: CancellationException) {
            pending.complete(null); ScreenSetupLedger.inFlight.remove(key); throw e
        }
        pending.complete(result)
        ScreenSetupLedger.inFlight.remove(key)
        if (result != null) AppLog.note("screen", "setup failed")
        return result
    }

    private suspend fun run(
        model: AppModel, conn: net.sitekings.hermeshq.net.GatewayConnection, accountKey: String, profile: String, key: String,
        resume: Boolean, installer: () -> InputStream,
    ): ScreenSetupError? {
        val bot = model.botFor(profile) ?: return ScreenSetupError.ChatDidNotOpen
        val chat = try { model.chat(model.botChatId(bot), profile, bot.name) } catch (e: CancellationException) { throw e } catch (_: Exception) {
            return ScreenSetupError.ChatDidNotOpen
        }
        fun open() { model.pendingBot.value = AppModel.PendingBot(accountKey, profile) }
        // Already there: a queued request, or one made this run that is not being continued.
        if (ScreenSetupPrompt.QUEUE_TITLE in chat.state.value.queuedText || (key in ScreenSetupLedger.submitted && !resume)) {
            ScreenSetupLedger.submitted += key
            open()
            return null
        }
        return try {
            val bundle = ScreenSetupBundle.load(installer)
            var rid = try { chat.runtimeForCall() } catch (e: CancellationException) { throw e } catch (_: Exception) { return ScreenSetupError.NotReady }
            var resumed = false
            var refText: String? = null
            while (refText == null) {
                try {
                    refText = ScreenSetupAttach.refText(conn.call("file.attach", ScreenSetupAttach.params(rid, profile, bundle), ATTACH_TIMEOUT_MS))
                } catch (e: RpcException) {
                    if (e.code == 4001 && !resumed) {
                        resumed = true
                        rid = try { chat.runtimeForCall(fresh = true) } catch (c: CancellationException) { throw c } catch (_: Exception) { return ScreenSetupError.NotReady }
                        continue
                    }
                    AppLog.note("screen", "setup attach refused ${e.code}")
                    return ScreenSetupError.Installer(e.message)
                }
            }
            if (model.connection !== conn || chat.runtimeId != rid) return ScreenSetupError.ChangedBeforeStart
            val before = chat.messages.size
            chat.send(ScreenSetupPrompt.message(refText, bundle.sha256, bundle.helperAppPath), display = ScreenSetupPrompt.QUEUE_TITLE)
            val queued = ScreenSetupPrompt.QUEUE_TITLE in chat.state.value.queuedText
            val sent = chat.messages.drop(before).any { it.role == Role.USER }
            if (!queued && !sent) return ScreenSetupError.NotQueued
            ScreenSetupLedger.submitted += key
            AppLog.note("screen", "setup requested")
            open()
            null
        } catch (e: ScreenSetupError.Thrown) {
            e.error
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ScreenSetupError.Installer(null)
        }
    }

    /** The frame is about 734 KB. */
    const val ATTACH_TIMEOUT_MS = 120_000L
}
