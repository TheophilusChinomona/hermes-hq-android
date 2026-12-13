package net.sitekings.hermeshq.shots

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import net.sitekings.hermeshq.settings.AppPrefs
import net.sitekings.hermeshq.settings.ThemeMode
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.kit.HQColors
import net.sitekings.hermeshq.ui.kit.HQType
import net.sitekings.hermeshq.ui.kit.glass
import net.sitekings.hermeshq.ui.voice.HoldingCircle
import net.sitekings.hermeshq.ui.voice.HoldingCover
import net.sitekings.hermeshq.ui.voice.LockedRow
import net.sitekings.hermeshq.ui.voice.MemoBubble
import net.sitekings.hermeshq.ui.voice.TalkBar
import net.sitekings.hermeshq.ui.voice.TalkCircle
import net.sitekings.hermeshq.ui.voice.TalkIntroContent
import net.sitekings.hermeshq.ui.voice.TalkNoticeCard
import net.sitekings.hermeshq.ui.voice.VoiceSettingsScreen
import net.sitekings.hermeshq.voice.MemoController
import net.sitekings.hermeshq.voice.MemoFiles
import net.sitekings.hermeshq.voice.MemoGestureState
import net.sitekings.hermeshq.voice.MemoPhase
import net.sitekings.hermeshq.voice.MemoText
import net.sitekings.hermeshq.voice.TalkDockState
import net.sitekings.hermeshq.voice.TalkPauseCause
import net.sitekings.hermeshq.voice.TalkSilence
import net.sitekings.hermeshq.voice.TalkStatus
import net.sitekings.hermeshq.voice.VoiceMemo
import net.sitekings.hermeshq.voice.Talk
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.net.str
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.sin

/**
 * Pictures of the voice surfaces, light and dark, to compare with upstream's .github/readme/talk.png and memo.png:
 * a memo being held and locked, memo bubbles, the Talk bar's states and its notice, the Talk intro, and Settings › Voice.
 * Pictures go to HERMES_SHOTS_DIR (default build/shots/voice). No gateway is needed.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class VoiceShotsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dir = (System.getenv("HERMES_SHOTS_DIR") ?: "build/shots") + "/voice"

    private var page by mutableStateOf("")

    private val peaks = List(48) { i -> (0.25 + 0.75 * abs(sin(i / 3.0)) * (0.6 + 0.4 * sin(i / 11.0))).coerceIn(0.05, 1.0) }
    private val memoPath = "/fixture-home/attachments/voice-memo.m4a"

    @Composable
    private fun Composer(content: @Composable () -> Unit) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp).glass(RoundedCornerShape(26.dp), 8.dp).padding(8.dp)) { content() }
    }

    @Composable
    private fun Page() {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(top = 40.dp)) {
            when (page) {
                "memo-recording" -> {
                    Spacer(Modifier.weight(1f))
                    Text("Locked (a quick tap):", style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 16.dp))
                    Composer {
                        LockedRow(MemoController.Ui(gesture = MemoGestureState.IDLE.copy(phase = MemoPhase.LOCKED, seconds = 7.4), levels = peaks.map { it * 0.8 }))
                    }
                    Spacer(Modifier.height(120.dp))
                    Text("Holding:", style = HQType.footnote, color = HQColors.label2, modifier = Modifier.padding(start = 16.dp))
                    Composer {
                        Row(Modifier.fillMaxWidth().height(40.dp)) {
                            HoldingCover(MemoController.Ui(gesture = MemoGestureState.IDLE.copy(phase = MemoPhase.HOLDING, seconds = 3.2, dx = -30.0)), Modifier.weight(1f).height(40.dp))
                        }
                    }
                    HoldingCircle(0.6, cancelArmed = false, lockNear = false, dy = -10.0)
                    Spacer(Modifier.height(24.dp))
                }
                "memo-bubble" -> Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    val stored = VoiceMemo.parse(MemoText.reference(memoPath, MemoText.Said.Text("Pick up milk on the way home, and check whether the build finished before you leave.")))!!
                    Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) { MemoBubble(stored, mine = true, pending = false, failed = false, known = MemoFiles.Shape(peaks, 12.0)) }
                    val pending = VoiceMemo.parse(MemoText.optimistic("/data/memos/1/voice-memo.m4a", typed = ""))!!
                    Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) { MemoBubble(pending, mine = true, pending = true, failed = false, known = MemoFiles.Shape(peaks.reversed(), 4.0)) }
                    val off = VoiceMemo.parse(MemoText.reference(memoPath, MemoText.Said.Off))!!
                    Box(Modifier.fillMaxWidth(), Alignment.CenterStart) { MemoBubble(off, mine = false, pending = false, failed = false, known = MemoFiles.Shape(peaks, 31.0)) }
                }
                "talk-dock" -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Composer {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Message", style = HQType.body, color = HQColors.label3, modifier = Modifier.weight(1f).padding(start = 8.dp))
                            TalkCircle("Ivy", {}, {})
                        }
                    }
                    fun ui(status: TalkStatus, muted: Boolean = false, problem: String? = null, silence: TalkSilence = TalkSilence.OK) = Talk.Ui(
                        live = true, name = "Ivy", status = status, muted = muted, elapsed = 134.0, level = 0.55, problem = problem,
                        view = TalkDockState.view(status, muted, false, false, silence, true, "Ivy"),
                    )
                    TalkBar(ui(TalkStatus.LISTENING))
                    TalkBar(ui(TalkStatus.SPEAKING))
                    TalkBar(ui(TalkStatus.THINKING))
                    TalkBar(ui(TalkStatus.LISTENING, muted = true))
                    TalkBar(ui(TalkStatus.LISTENING, problem = "Voice Transcription Failed. No speech provider"))
                    Box(Modifier.padding(horizontal = 12.dp)) {
                        TalkNoticeCard(TalkDockState.pausedNotice(TalkPauseCause.SILENCE, "Ivy")) {}
                    }
                }
                "talk-intro" -> TalkIntroContent("Ivy", info = false, sendOnRelease = true, onStart = {}, onLater = {})
                "voice-settings" -> VoiceSettingsScreen(onBack = {}, connection = null)
            }
        }
    }

    @Test fun shots() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = AppPrefs.get(app)
        rule.setContent { HermesTheme { Page() } }
        for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
            prefs.setThemeMode(mode)
            val suffix = if (mode == ThemeMode.LIGHT) "light" else "dark"
            for (name in listOf("memo-recording", "memo-bubble", "talk-dock", "talk-intro", "voice-settings")) {
                page = name
                rule.mainClock.advanceTimeBy(700)
                rule.waitForIdle()
                captureScreenRoboImage("$dir/$name-$suffix.png")
            }
        }
    }

    /** The real composer with the voice slots, signed in to the voice fixture (HERMES_VOICE_FIXTURE): empty (mic and Talk), with words (Send). */
    @Test fun composerShots() {
        val creds = System.getenv("HERMES_VOICE_FIXTURE")
        org.junit.Assume.assumeTrue("voice fixture not running", creds != null && java.io.File(creds).exists())
        val c = net.sitekings.hermeshq.net.HermesJson.parseToJsonElement(java.io.File(creds!!).readText()).jsonObject
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefs = AppPrefs.get(app)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val dir2 = java.nio.file.Files.createTempDirectory("voice-shots").toFile()
        try {
            val chat = kotlinx.coroutines.runBlocking {
                val account = net.sitekings.hermeshq.net.SignIn.password(c.str("url")!!, c.str("username")!!, c.str("password")!!)
                val http = net.sitekings.hermeshq.net.GatewayHttp(account, onAccountChanged = {}, onRejected = {})
                net.sitekings.hermeshq.net.SignIn.restore(http)
                val conn = net.sitekings.hermeshq.net.GatewayConnection(http, scope, defaultProfile = { "default" })
                conn.start()
                check(conn.awaitReady(20_000))
                val r = conn.call("session.list", kotlinx.serialization.json.buildJsonObject { put("profile", "default"); put("limit", 5); put("include_hidden", true) })
                val stored = r.jsonObject["sessions"]!!.jsonArray.first().jsonObject.str("id")!!
                net.sitekings.hermeshq.chat.ChatSession(stored, "default", "Hermes", conn, net.sitekings.hermeshq.chat.TranscriptCache(java.io.File(dir2, "tc")), scope)
                    .also { it.open(); kotlinx.coroutines.withTimeout(20_000) { it.state.first { s -> !s.loading } } }
            }
            val composer = net.sitekings.hermeshq.ui.chat.ComposerState("")
            rule.setContent {
                HermesTheme {
                    androidx.compose.runtime.CompositionLocalProvider(
                        net.sitekings.hermeshq.ui.menus.LocalBotName provides "Hermes",
                        net.sitekings.hermeshq.ui.chat.LocalChatSlots provides net.sitekings.hermeshq.ui.voice.rememberVoiceChatSlots(),
                    ) {
                        val voice = net.sitekings.hermeshq.ui.voice.rememberChatVoice(chat, null, composer)
                        androidx.compose.runtime.CompositionLocalProvider(net.sitekings.hermeshq.ui.voice.LocalChatVoice provides voice) {
                            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                                Spacer(Modifier.weight(1f))
                                net.sitekings.hermeshq.ui.voice.VoiceComposerFrame(voice) {
                                    net.sitekings.hermeshq.ui.chat.ChatComposer(
                                        chat, composer, "Hermes", busy = false, sendOnEnter = false, hasAttachments = false, attachmentsReady = true,
                                        onPlus = {}, onSend = {}, onStop = {}, onSaveEdit = {}, onCancelEdit = {}, onPickCommand = { _, _ -> },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            for (mode in listOf(ThemeMode.LIGHT, ThemeMode.DARK)) {
                prefs.setThemeMode(mode)
                val suffix = if (mode == ThemeMode.LIGHT) "light" else "dark"
                composer.set("")
                rule.waitForIdle()
                captureScreenRoboImage("$dir/composer-empty-$suffix.png")
                composer.set("Remind me about the venue")
                rule.waitForIdle()
                captureScreenRoboImage("$dir/composer-words-$suffix.png")
            }
        } finally {
            scope.cancel()
            dir2.deleteRecursively()
        }
    }
}
