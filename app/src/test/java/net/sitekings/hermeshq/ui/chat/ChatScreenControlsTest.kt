package net.sitekings.hermeshq.ui.chat

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import net.sitekings.hermeshq.chat.Ask
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.RequestCenter
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.chat.attachments.AttachmentCenter
import net.sitekings.hermeshq.chat.attachments.AttachmentImporter
import net.sitekings.hermeshq.chat.attachments.AttachmentKind
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.model.Part
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.ui.ChatScreen
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.menus.ActionHost
import net.sitekings.hermeshq.ui.voice.ChatVoice
import net.sitekings.hermeshq.ui.voice.LocalChatVoice
import net.sitekings.hermeshq.ui.voice.rememberVoiceChatSlots
import net.sitekings.hermeshq.voice.MemoController
import net.sitekings.hermeshq.voice.MemoInput
import net.sitekings.hermeshq.voice.MemoPhase
import net.sitekings.hermeshq.voice.VoiceNotice
import net.sitekings.hermeshq.voice.VoiceNotices
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w600dp-h580dp")
class ChatScreenControlsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val anchor = ChatMessage("reply", ChatMessage.Role.ASSISTANT, listOf(Part.Text("Newest reply")))
    private val sheets = ChatSheets()
    private val opened = mutableListOf<String>()
    private var imeHeight by mutableStateOf(0.dp)
    private lateinit var chat: ChatSession
    private lateinit var center: AttachmentCenter
    private lateinit var requests: RequestCenter

    @After fun tearDown() {
        if (::chat.isInitialized) VoiceNotices.dismiss("${chat.profile}/${chat.storedId}")
        scope.cancel()
    }

    private fun fixture(id: String, hasReply: Boolean = true) {
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" }) // deliberately offline
        val dir = File(rule.activity.cacheDir, id)
        val cache = TranscriptCache(File(dir, "transcript"))
        if (hasReply) cache.write(http.account.key, "default", id, listOf(anchor))
        center = AttachmentCenter(conn, scope, File(dir, "staging"), dir, null)
        chat = ChatSession(id, "default", "Juniper", conn, cache, scope, center)
        requests = RequestCenter(conn, scope)
    }

    private fun showChat() = rule.setContent {
        HermesTheme {
            ActionHost {
                CompositionLocalProvider(LocalChatSlots provides rememberVoiceChatSlots()) {
                    // A fixed split-screen viewport with a deterministic IME inset, not a stand-in for the screen's docks.
                    Box(Modifier.width(412.dp).height(480.dp).testTag("window").windowInsetsPadding(WindowInsets(bottom = imeHeight))) {
                        ChatScreen(chat, requests, sheets, onOpenChat = { id, _ -> opened += id })
                    }
                }
            }
        }
    }

    private fun pickPhoto(): String {
        center.add(chat.attachmentScope, chat.profile, listOf("sample.png"), AttachmentKind.IMAGE) { name, folder ->
            val file = File(folder.apply { mkdirs() }, name)
            val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            try {
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                bitmap.recycle()
            }
            AttachmentImporter.Prepared(AttachmentKind.IMAGE, name, file, file.length(), 4, 4)
        }
        return center.tray(chat.attachmentScope).value.single()
    }

    private fun waitForPhoto(id: String) = rule.waitUntil(5_000) {
        // Preparation runs on IO and delivers its result on the paused Robolectric main looper.
        shadowOf(Looper.getMainLooper()).idle()
        center.items.value[id]?.localFile != null
    }

    @Test fun smallImeViewportKeepsInputAndNewestReplyAboveTheRealScrollableDocks() {
        fixture("small-viewport")
        showChat()
        val photo = rule.runOnIdle {
            chat.stop() // Exercise the real local queue while offline, without starting a turn.
            repeat(6) { chat.send("Queued example ${it + 1}") }
            assertEquals(6, chat.state.value.queued.size)
            // Supply a runtime identity alongside the approval fixture; no gateway turn is needed to render it.
            ChatSession::class.java.getDeclaredField("runtimeId").apply { isAccessible = true }.set(chat, "viewport-runtime")
            requests.showForTests(Ask.Approval("approval", "viewport-runtime", System.currentTimeMillis(), "Show report", "", false, false))
            VoiceNotices.post("${chat.profile}/${chat.storedId}", VoiceNotice.recordingFailed("Example recording notice"))
            pickPhoto()
        }
        waitForPhoto(photo)
        val closed = entry().getUnclippedBoundsInRoot()
        val window = rule.onNodeWithTag("window").getUnclippedBoundsInRoot()
        rule.runOnIdle { imeHeight = 208.dp }
        val message = entry().assertIsDisplayed().getUnclippedBoundsInRoot()
        val newest = rule.onNodeWithText("Newest reply").assertIsDisplayed().getUnclippedBoundsInRoot()
        val send = control("Send").assertIsDisplayed().assertIsEnabled().getUnclippedBoundsInRoot()
        assertTrue(message.bottom <= closed.bottom - imeHeight + 1.dp)
        assertTrue(newest.bottom <= message.top)
        assertTrue(send.bottom <= window.bottom - imeHeight && message.bottom <= window.bottom - imeHeight)
        assertTrue(send.bottom - send.top >= 47.dp)
        rule.onNodeWithText("Queued example 1").assertIsDisplayed()
        rule.onNodeWithText("Approval needed").performScrollTo().assertIsDisplayed()
        // The attachment's nearest scroll parent is its horizontal tray. Scroll the vertical dock.
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
            hasAnyDescendant(hasText("Approval needed"))).performScrollToNode(hasContentDescription("Remove sample.png"))
        control("Remove sample.png").assertIsDisplayed()
        rule.onNodeWithText("Voice Recording Failed").performScrollTo().assertIsDisplayed()
        assertEquals(message, entry().assertIsDisplayed().getUnclippedBoundsInRoot())
    }

    @Test fun normalSendWithNewPreparingAttachmentPreservesCaptionAndTray() {
        fixture("normal-attachment-race")
        showChat()
        entry().performTextInput("Keep this caption")
        val send = clickAction("Send")
        val id = rule.runOnIdle {
            val attachment = pickPhoto()
            assertTrue(!center.ready(listOf(attachment)))
            send() // In the same main-loop turn: the visible Send still reflects the empty tray.
            assertEquals(listOf(attachment), center.tray(chat.attachmentScope).value)
            assertEquals(listOf(anchor.id), chat.messages.map { it.id })
            attachment
        }
        waitForPhoto(id)
        entry().assertTextContains("Keep this caption")
        control("Remove sample.png").assertExists()
    }

    @Test fun threadReplyRejectsLiveAndAlreadyStagedAttachmentsWithoutLosingTheDraft() {
        fixture("thread-attachment-race")
        sheets.threadFrom = anchor
        showChat()
        control("Add").assertIsNotEnabled()
        control("Record Voice Memo").assertDoesNotExist()
        control("Send").assertIsNotEnabled()
        entry().performTextInput("Thread caption")
        val send = clickAction("Send")
        val id = rule.runOnIdle {
            val attachment = pickPhoto()
            send()
            assertEquals(anchor, sheets.threadFrom)
            assertEquals(listOf(attachment), center.tray(chat.attachmentScope).value)
            assertTrue(opened.isEmpty())
            attachment
        }
        waitForPhoto(id)
        control("Send").assertIsNotEnabled()
        entry().assertTextContains("Thread caption")
        entry().performTextClearance()
        control("Send").assertIsNotEnabled() // A ready photo alone isn't a thread reply either.
        entry().performTextInput("Thread caption")
        control("Cancel Thread").performClick()
        control("Add").assertIsEnabled()
        control("Send").assertIsEnabled()
        control("Remove sample.png").assertExists()
        entry().assertTextContains("Thread caption")
    }

    @Test fun realVoiceSlotAccessibilityClickRequestsHandsFreeRecording() {
        fixture("memo-slot", hasReply = false)
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO)
        var permissionAnswer: ((Boolean) -> Unit)? = null
        val voice = ChatVoice(rule.activity, chat, chat.voiceConnection, requests, { "Juniper" }, { "" }, {}).apply {
            askMic = { permissionAnswer = it }
        }
        try {
            rule.setContent {
                HermesTheme {
                    val slots = rememberVoiceChatSlots()
                    CompositionLocalProvider(LocalChatVoice provides voice) {
                        Row { slots.composerButtons(this, chat, false) }
                    }
                }
            }
            control("Record Voice Memo").performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
            rule.runOnIdle {
                assertNotNull(permissionAnswer)
                val state = MemoController.ui.value
                assertEquals(voice.scope, state.scope)
                assertEquals(MemoPhase.PRESSING, state.gesture.phase)
                assertTrue(state.gesture.released) // Once the recorder starts this transition locks, rather than holding.
                permissionAnswer!!(false)
                assertEquals(MemoPhase.IDLE, MemoController.ui.value.gesture.phase)
            }
        } finally {
            rule.runOnIdle { MemoController.input(MemoInput.Reset); MemoController.askMic = null }
        }
    }

    private fun control(description: String) = rule.onNodeWithContentDescription(description)
    private fun entry() = control("Message")
    private fun clickAction(description: String): () -> Boolean =
        control(description).assertIsEnabled().fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
}
