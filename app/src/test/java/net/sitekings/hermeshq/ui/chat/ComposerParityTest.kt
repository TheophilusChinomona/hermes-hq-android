package net.sitekings.hermeshq.ui.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.SendMode
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.settings.ComposerStyle
import net.sitekings.hermeshq.ui.HermesTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ComposerParityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var busy by mutableStateOf(false)
    private var attached by mutableStateOf(false)
    private var ready by mutableStateOf(true)
    private var bottomInset by mutableStateOf(0.dp)
    private val draft = ComposerState("")
    private val sent = mutableListOf<SendMode>()
    private var stops = 0
    private var saves = 0
    private var adds = 0

    @After fun tearDown() { scope.cancel() }

    private fun show(
        sendOnEnter: Boolean = true, voice: Boolean = false, fontScale: Float = 1f,
        style: ComposerStyle = ComposerStyle.COMPACT, withTranscript: Boolean = false,
    ) {
        // Presentation only: an unopened offline demo session and callbacks recording local actions.
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
        val chat = ChatSession("example-chat", "default", "Juniper", conn,
            TranscriptCache(File(rule.activity.cacheDir, "composer-parity")), scope)
        val slots = if (voice) ChatSlots(
            composerButtons = { _, hasWords ->
                // The voice layer owns real recording. This verifies the layout and replacement contract of its slot.
                if (!hasWords && !attached) {
                    ComposerControl("Record Voice Memo", onClick = {}) {
                        Icon(Icons.Rounded.Mic, null, tint = it)
                    }
                    if (!busy) ComposerControl("Talk with Juniper", onClick = {}) {
                        Icon(Icons.Rounded.GraphicEq, null, tint = it)
                    }
                }
            },
            talkReplacesIdleSend = { !busy && !attached },
        ) else ChatSlots()
        rule.setContent {
            HermesTheme {
                CompositionLocalProvider(
                    LocalChatSlots provides slots,
                    LocalDensity provides Density(LocalDensity.current.density, fontScale),
                ) {
                    val composer: @Composable () -> Unit = {
                        ChatComposer(
                            chat, draft, "Juniper", busy, sendOnEnter, attached, ready,
                            onPlus = { adds++ }, onSend = { sent.add(it) }, onStop = { stops++; busy = false },
                            onSaveEdit = { saves++ }, onCancelEdit = {}, onPickCommand = { _, _ -> },
                            defaultMode = SendMode.QUEUE, style = style, modelPill = "Example model name that needs room",
                        )
                    }
                    if (withTranscript) {
                        // Fixed insets simulate the keyboard reducing the chat's measure space without opening an IME.
                        Column(Modifier.width(280.dp).height(380.dp).testTag("chat").windowInsetsPadding(WindowInsets(bottom = bottomInset))) {
                            Box(Modifier.weight(1f)) {
                                LazyColumn(Modifier.fillMaxSize(), reverseLayout = true) {
                                    item { Text("Newest reply") }
                                    items(16) { Text("Earlier message $it") }
                                }
                            }
                            Text("Queued message")
                            composer()
                        }
                    } else Box(Modifier.width(280.dp)) { composer() }
                }
            }
        }
    }

    private fun control(label: String) = rule.onNodeWithContentDescription(label)
    private fun entry() = control("Message")

    @Test fun idleTalkAndMicGiveWayToBusyStopAndTypedSend() {
        show(voice = true)
        control("Add").performClick()
        control("Record Voice Memo").assertIsDisplayed()
        control("Talk with Juniper").assertIsDisplayed()
        control("Send").assertDoesNotExist()

        rule.runOnIdle { busy = true }
        control("Talk with Juniper").assertDoesNotExist()
        control("Stop").assertIsEnabled().performClick()
        control("Stop").assertDoesNotExist()
        control("Record Voice Memo").assertIsDisplayed()

        entry().performTextInput("Invented draft")
        control("Record Voice Memo").assertDoesNotExist()
        control("Send").assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(1, adds)
            assertEquals(1, stops)
            assertEquals(listOf(SendMode.QUEUE), sent)
            assertEquals("Invented draft", draft.text) // only the screen's send callback owns clearing
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun pendingAttachmentBlocksBothSendPathsAndReadyAttachmentCanQueueWithoutCaption() {
        busy = true; attached = true; ready = false; draft.set("A caption")
        show()
        control("Stop").assertDoesNotExist()
        control("Send").assertIsNotEnabled()
        entry().performClick().performImeAction()
        rule.runOnIdle {
            assertEquals(emptyList<SendMode>(), sent)
            assertEquals("A caption", draft.text)
            draft.set("")
            ready = true
        }
        entry().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        control("Send").assertIsEnabled().performSemanticsAction(SemanticsActions.OnLongClick) { it() }
        rule.onNodeWithText("Steer").assertIsNotEnabled()
        rule.onNodeWithText("Queue").assertIsEnabled().performClick()
        rule.runOnIdle { assertEquals(listOf(SendMode.QUEUE, SendMode.QUEUE), sent) }
    }

    @Test fun editButtonAndImeBothSaveInsteadOfSendingAndIgnoreEmptyEdit() {
        draft.editingQueued = 0; draft.set("Revised wording"); busy = true
        show()
        control("Stop").assertDoesNotExist()
        control("Save").assertIsEnabled().performClick()
        entry().performClick().performImeAction()
        rule.runOnIdle { draft.set("  ") }
        control("Save").assertIsNotEnabled()
        entry().performImeAction()
        rule.runOnIdle {
            assertEquals(2, saves)
            assertTrue(sent.isEmpty())
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun shiftEnterContinuesListAndCtrlEnterUsesAlternateBusyMode() {
        busy = true; draft.set("- First item")
        show()
        entry().performClick()
        rule.runOnIdle { draft.set("- First item") } // a pointer tap may move the caret
        entry().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        rule.runOnIdle {
            assertEquals("- First item\n- ", draft.text)
            assertTrue(sent.isEmpty())
        }
        entry().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        rule.runOnIdle { assertEquals(listOf(SendMode.STEER), sent) }
    }

    @Test fun compactEntryGrowsButKeepsControlsSeparateAtLargeType() {
        show(sendOnEnter = false, fontScale = 1.8f)
        val idle = entry().getUnclippedBoundsInRoot()
        val idleHeight = idle.bottom - idle.top
        rule.runOnIdle { draft.set((1..24).joinToString("\n") { "Line $it" }) }
        val field = entry().getUnclippedBoundsInRoot()
        val plus = control("Add").assertIsDisplayed().getUnclippedBoundsInRoot()
        val send = control("Send").assertIsDisplayed().getUnclippedBoundsInRoot()
        val fieldHeight = field.bottom - field.top
        assertTrue(fieldHeight > idleHeight && fieldHeight <= 149.dp)
        assertTrue(plus.right - plus.left >= 47.dp && send.right - send.left >= 47.dp) // allow a pixel of density rounding
        assertTrue(plus.right <= field.left && field.right <= send.left)
    }

    @Test fun reducedImeViewportKeepsNewestReplyQueueAndControlsInOrder() {
        show(withTranscript = true)
        val closed = entry().getUnclippedBoundsInRoot()
        val chat = rule.onNodeWithTag("chat").getUnclippedBoundsInRoot()
        val keyboardHeight = 144.dp
        rule.runOnIdle { bottomInset = keyboardHeight }
        val opened = entry().assertIsDisplayed().getUnclippedBoundsInRoot()
        val newest = rule.onNodeWithText("Newest reply").assertIsDisplayed().getUnclippedBoundsInRoot()
        val queue = rule.onNodeWithText("Queued message").assertIsDisplayed().getUnclippedBoundsInRoot()
        val send = control("Send").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(opened.bottom <= closed.bottom - keyboardHeight + 1.dp)
        assertTrue(newest.bottom <= queue.top && queue.bottom <= opened.top)
        assertTrue(send.bottom <= chat.bottom - keyboardHeight && opened.bottom <= chat.bottom - keyboardHeight)
    }

    @Test fun classicModelYieldsSpaceToControls() {
        draft.set("An example message")
        show(fontScale = 1.8f, style = ComposerStyle.CLASSIC)
        val field = entry().getUnclippedBoundsInRoot()
        val add = control("Add").assertIsDisplayed().getUnclippedBoundsInRoot()
        val commands = control("Commands").assertIsDisplayed().getUnclippedBoundsInRoot()
        val model = rule.onNodeWithText("Example model name that needs room").assertIsDisplayed().getUnclippedBoundsInRoot()
        val send = control("Send").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(field.bottom <= add.top && add.right <= commands.left)
        assertTrue(commands.right <= model.left && model.right <= send.left)
    }
}
