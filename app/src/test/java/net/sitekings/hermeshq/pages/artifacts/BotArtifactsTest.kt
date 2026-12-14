package net.sitekings.hermeshq.pages.artifacts

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.demo.DemoRich
import net.sitekings.hermeshq.more.Tiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Bot Info › Artifacts (upstream `BotArtifactsModel` / `BotArtifactsSection`). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BotArtifactsTest {
    @get:Rule val rule = createComposeRule()

    private fun record(value: String, kind: ArtifactKind, at: Double, profile: String? = "scout", label: String = value.substringAfterLast('/')) =
        ArtifactRecord("${profile ?: "default"}\u001Fs1:$value", kind, value, ArtifactCollector.href(value), label, "s1", profile, "Launch week", at)

    private fun pin(r: ArtifactRecord) = Tiles.Pin(
        ArtifactPinning.key(r), Tiles.Kind.FILE, r.value, r.label, r.profile ?: "default", r.sessionId, r.sessionTitle, 1.0, Tiles.Size.SMALL, null, null, null,
    )

    @Test fun theBotsOwnArtifactsNewestFirst() {
        val a = record("/home/demo/a.png", ArtifactKind.IMAGE, 1.0)
        val b = record("/home/demo/b.md", ArtifactKind.FILE, 3.0)
        val other = record("/home/demo/c.png", ArtifactKind.IMAGE, 5.0, profile = "quill")
        val unset = record("/home/demo/d.md", ArtifactKind.FILE, 4.0, profile = null)
        assertEquals(listOf(b, a), BotArtifacts.forBot(listOf(a, b, other, unset), "scout"))
        assertEquals(listOf(unset), BotArtifacts.forBot(listOf(a, b, other, unset), "default"))
    }

    @Test fun gridHoldsPagesAndPicturesAndRowsHoldTheRest() {
        val images = (1..12).map { record("/home/demo/p$it.png", ArtifactKind.IMAGE, it.toDouble()) }.reversed()
        val page = record("/home/demo/dash.html", ArtifactKind.FILE, 20.0)
        val files = (1..8).map { record("/home/demo/f$it.pdf", ArtifactKind.FILE, 30.0 + it) }.reversed()
        val link = record("https://example.com/launch", ArtifactKind.LINK, 50.0)
        val all = BotArtifacts.forBot(images + page + files + link, "scout")
        assertTrue(BotArtifacts.isPage(page))
        val visual = BotArtifacts.visual(all)
        assertEquals(9, visual.size)
        assertEquals(page, visual.first())
        assertTrue(visual.all { it.kind == ArtifactKind.IMAGE || it == page })
        val others = BotArtifacts.others(all)
        assertEquals(5, others.size)
        assertEquals(link, others.first())
        assertTrue(others.none { it == page || it.kind == ArtifactKind.IMAGE })
        assertEquals("Page", BotArtifacts.kindWord(page)); assertEquals("Link", BotArtifacts.kindWord(link)); assertEquals("File", BotArtifacts.kindWord(files[0]))
    }

    @Test fun whatIsOnTilesShowsOnce() {
        val a = record("/home/demo/a.png", ArtifactKind.IMAGE, 1.0)
        val b = record("/home/demo/b.pdf", ArtifactKind.FILE, 2.0)
        val pins = BotArtifacts.pinsFor(listOf(pin(a), pin(b).copy(profile = "quill")), "scout")
        assertEquals(listOf(pin(a)), pins)
        assertEquals(listOf(b), BotArtifacts.unpinned(listOf(a, b), pins))
        val view = BotArtifactsView(listOf(a, b), pins, loaded = true)
        assertEquals(emptyList<ArtifactRecord>(), view.visual)
        assertEquals(listOf(b), view.others)
    }

    @Test fun theDemoChatsNoteAndLinkBecomeArtifacts() {
        val session = ArtifactSessionRow(DemoRich.NOTES_CHAT, "scout", "Launch checklist", null, 2, 1000.0, 1000.0)
        val found = ArtifactCollector.collect(session, listOf(buildJsonObject { put("role", "assistant"); put("content", DemoRich.NOTES_REPLY); put("timestamp", 2000.0) }))
        assertEquals(setOf(DemoRich.NOTE, "https://example.com/launch"), found.map { it.value }.toSet())
        assertEquals("# Launch checklist", String(DemoRich.file(DemoRich.NOTE)!!).lines().first())
    }

    @Test fun anEmptyTabOffersToFindThemAndASeededOneListsSections() {
        var all = 0
        rule.setContent {
            BotArtifactsTab(BotArtifactsView(emptyList(), emptyList(), loaded = true), "Scout", open = {}, seeAll = { all++ })
        }
        rule.onNodeWithText("Pages, pictures, files and links from Scout’s chats", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Artifacts", useUnmergedTree = true).performClick()
        assertEquals(1, all)
    }

    @Test fun sectionsAndOpening() {
        val note = record(DemoRich.NOTE, ArtifactKind.FILE, 1_781_774_001_000.0, label = "launch-checklist.md")
        val link = record("https://example.com/launch", ArtifactKind.LINK, 1_781_774_002_000.0, label = "Launch")
        val pinned = record("/home/demo/pages/dash.html", ArtifactKind.FILE, 1_781_774_003_000.0, label = "dash.html")
        val opened = ArrayList<ArtifactRecord>()
        var all = 0
        rule.setContent {
            BotArtifactsTab(
                BotArtifactsView(listOf(link, note, pinned), listOf(pin(pinned)), loaded = true), "Scout", open = { opened += it }, seeAll = { all++ },
            )
        }
        rule.onNodeWithText("On Tiles", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("Pages & Pictures", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithText("Files & Links", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("launch-checklist.md", useUnmergedTree = true).performClick()
        assertEquals(listOf(note), opened)
        rule.onNodeWithText("All Artifacts", useUnmergedTree = true).performClick()
        rule.onNodeWithText("3", useUnmergedTree = true).assertExists()
        assertEquals(1, all)
    }
}
