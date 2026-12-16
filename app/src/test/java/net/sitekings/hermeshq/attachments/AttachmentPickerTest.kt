package net.sitekings.hermeshq.attachments

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import net.sitekings.hermeshq.chat.attachments.AttachmentCenter
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.TranscriptCache
import net.sitekings.hermeshq.model.Head
import net.sitekings.hermeshq.ui.chat.AddSheet
import net.sitekings.hermeshq.ui.chat.ChatSheets
import net.sitekings.hermeshq.chat.attachments.AttachmentKind
import net.sitekings.hermeshq.chat.attachments.AttachmentPrepareError
import net.sitekings.hermeshq.demo.DemoGateway
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayHttp
import net.sitekings.hermeshq.ui.HermesTheme
import net.sitekings.hermeshq.ui.attachments.AttachmentTray
import net.sitekings.hermeshq.ui.attachments.ChatMediaContext
import net.sitekings.hermeshq.ui.attachments.rememberTray
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class AttachmentPickerTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun stop() { scope.cancel() }

    @Test fun addSheetOffersPrivatePhotoSelectionAndKeepsOtherActions() {
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
        val center = AttachmentCenter(rule.activity, conn, scope)
        val chat = ChatSession("demo", "atlas", "Atlas", conn, TranscriptCache(rule.activity.cacheDir), scope, center)
        val media = ChatMediaContext(center, chat.profile, chat.storedId, chat.attachmentScope)
        val sheets = ChatSheets()
        rule.setContent { HermesTheme { AddSheet(chat, media, Head.default("atlas"), sheets) {} } }
        rule.onNodeWithText("Choose photos").assertExists()
        listOf("Camera", "Files", "Link", "Commands", "All Models").forEach { rule.onNodeWithText(it).assertExists() }
        rule.onNodeWithContentDescription("Thinking").performScrollTo().assertExists()
    }

    @Test fun selectedPhotosAreNumberedInTapOrderAndCanBeDeselectedBeforeImport() {
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
        val center = AttachmentCenter(rule.activity, conn, scope)
        val chat = ChatSession("demo", "atlas", "Atlas", conn, TranscriptCache(rule.activity.cacheDir), scope, center)
        val media = ChatMediaContext(center, chat.profile, chat.storedId, chat.attachmentScope)
        media.recentPhotos = listOf("a", "b").map { android.net.Uri.parse("content://example.com/$it") }
        val sheets = ChatSheets()
        rule.setContent { HermesTheme { AddSheet(chat, media, Head.default("atlas"), sheets) {} } }
        fun toggle(label: String) {
            rule.onNodeWithContentDescription(label).performSemanticsAction(SemanticsActions.OnClick)
        }
        toggle("Photo 2")
        rule.onNodeWithText("Add (1)").assertExists()
        toggle("Photo 1")
        rule.onNodeWithText("Add (2)").assertExists()
        rule.onNodeWithContentDescription("Photo 1, selected 2").assertExists()
        toggle("Photo 2, selected 1")
        toggle("Photo 1, selected 1")
        rule.onNodeWithText("Photos").assertExists()
        org.junit.Assert.assertTrue(center.items.value.isEmpty())
    }

    @Test fun preparingTrayIsNotConsumedAndRemovedItemsCannotBeRetried() {
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
        val center = AttachmentCenter(rule.activity, conn, scope)
        val gate = java.util.concurrent.CountDownLatch(1)
        try {
            center.add("atlas/demo", "atlas", listOf(Unit), AttachmentKind.IMAGE) { _, _ ->
                gate.await(10, java.util.concurrent.TimeUnit.SECONDS)
                throw AttachmentPrepareError.unreadablePhoto
            }
            val id = center.tray("atlas/demo").value.single()
            org.junit.Assert.assertTrue(center.takeForSend("atlas/demo").isEmpty())
            org.junit.Assert.assertEquals(listOf(id), center.tray("atlas/demo").value)
            center.remove(id)
            center.retry(id)
            org.junit.Assert.assertTrue(center.tray("atlas/demo").value.isEmpty())
        } finally { gate.countDown() }
    }

    @Test fun removalTargetFitsTheTrayAndAcceptsAnEdgeTap() {
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val center = AttachmentCenter(rule.activity, GatewayConnection(http, scope, defaultProfile = { "default" }), scope)
        val media = ChatMediaContext(center, "atlas", "demo", "atlas/demo")
        val gate = java.util.concurrent.CountDownLatch(1)
        try {
            center.add(media.chatKey, media.profile, listOf(Unit), AttachmentKind.IMAGE) { _, _ ->
                gate.await(15, java.util.concurrent.TimeUnit.SECONDS)
                throw AttachmentPrepareError.unreadablePhoto
            }
            rule.setContent { HermesTheme { AttachmentTray(media, rememberTray(media)) } }
            rule.onNodeWithContentDescription("Remove attachment")
                .assertWidthIsAtLeast(44.dp).assertHeightIsAtLeast(44.dp)
                .performTouchInput { click(androidx.compose.ui.geometry.Offset(width - 2f, 2f)) }
            rule.waitUntil(5000) { center.tray(media.chatKey).value.isEmpty() }
        } finally { gate.countDown() }
    }

    @Test fun failedImportIsShownOnceInTheOriginatingChatEvenWithAnEmptyTray() {
        val http = GatewayHttp(DemoGateway.account(), onAccountChanged = {}, onRejected = {})
        val conn = GatewayConnection(http, scope, defaultProfile = { "default" })
        val center = AttachmentCenter(rule.activity, conn, scope)
        val source = ChatMediaContext(center, "atlas", "demo", "atlas/demo")
        val other = ChatMediaContext(center, "quill", "demo", "quill/demo")
        val active = mutableStateOf(other)
        rule.setContent { HermesTheme { AttachmentTray(active.value, rememberTray(active.value)) } }
        center.add(source.chatKey, source.profile, listOf(Unit), AttachmentKind.IMAGE) { _, _ ->
            throw AttachmentPrepareError.unreadablePhoto
        }
        rule.waitUntil(5000) { center.tray(source.chatKey).value.isEmpty() }
        rule.onNodeWithText("Couldn’t Attach").assertDoesNotExist()
        rule.runOnIdle { active.value = source }
        rule.onNodeWithText("Couldn’t Attach").assertExists()
        rule.onNodeWithText("OK").performClick()
        rule.runOnIdle { active.value = other }
        rule.runOnIdle { active.value = source }
        rule.onNodeWithText("Couldn’t Attach").assertDoesNotExist()
    }
}
