package net.sitekings.hermeshq.ui.voice

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureScreenRoboImage
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.voice.LiveTranscriptFragment
import net.sitekings.hermeshq.voice.VoiceChatRecord
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** [voice record] A live voice chat's line in the chat, folded and opened on its words (invented words). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h600dp-xxhdpi")
class VoiceRecordRowShotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun record(seconds: Double, vararg said: Pair<Boolean, String>): ChatMessage {
        val turns = ArrayList<VoiceChatRecord.Turn>()
        said.forEach { (user, text) ->
            VoiceChatRecord.add(LiveTranscriptFragment(if (user) LiveTranscriptFragment.Speaker.USER else LiveTranscriptFragment.Speaker.ASSISTANT, text, 0, 0), turns)
        }
        val text = VoiceChatRecord.message(turns, seconds)!!
        return ChatMessage("m$seconds", ChatMessage.Role.USER, listOf(Part.Text(text)), timestamp = 100.0)
    }

    @Test fun rows() {
        val dir = File(System.getenv("HERMES_SHOTS_DIR") ?: "build/shots", "voice").apply { mkdirs() }
        val folded = record(65.0, true to "Book the dentist for Friday.", false to "Done, Friday at ten.")
        val opened = record(252.0, false to "Hi there.", true to "What's on my calendar?", false to "Two things: lunch at noon and a call at three.")
        rule.setContent {
            HermesTheme {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    VoiceRecordRow(folded, VoiceChatRecord.parse(folded.text)!!)
                    VoiceRecordRow(opened, VoiceChatRecord.parse(opened.text)!!)
                }
            }
        }
        rule.onNodeWithText("Voice Chat · 4:12").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("You: What's on my calendar?", substring = true).assertExists()
        captureScreenRoboImage(File(dir, "record.png").path)
    }
}
