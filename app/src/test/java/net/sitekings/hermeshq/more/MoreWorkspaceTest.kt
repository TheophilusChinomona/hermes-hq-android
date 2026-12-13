package net.sitekings.hermeshq.more

import kotlinx.serialization.json.JsonNull
import net.sitekings.hermeshq.chat.ChatWorkspace
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported from upstream Tests/Pages/More/MoreWorkspaceRootTests.swift (the parts that aren't UserDefaults). */
class MoreWorkspaceTest {
    private val R = MoreWorkspaceRoot
    private fun root(p: String, s: MoreWorkspaceRoot.Source) = MoreWorkspaceRoot.Root(p, s)

    @Test fun precedenceIsChosenThenChatThenGateway() {
        assertEquals(root("/a", MoreWorkspaceRoot.Source.CHOSEN), R.resolve("/a", "/b", "/c"))
        assertEquals(root("/b", MoreWorkspaceRoot.Source.CHAT), R.resolve(null, "/b", "/c"))
        assertEquals(root("/c", MoreWorkspaceRoot.Source.GATEWAY), R.resolve(null, null, "/c"))
        assertNull(R.resolve(null, null, null))
        assertEquals(root("/c", MoreWorkspaceRoot.Source.GATEWAY), R.resolve("relative/path", "  ", "/c/"))
        assertEquals(root("/b", MoreWorkspaceRoot.Source.CHAT), R.resolve("", " /b/ ", null))
        assertEquals(root("/", MoreWorkspaceRoot.Source.CHOSEN), R.resolve("/", "/b", null))
        assertTrue(R.needsGatewayDefault(null, null))
        assertTrue(R.needsGatewayDefault("x", ""))
        assertFalse(R.needsGatewayDefault(null, "/b"))
        assertFalse(R.needsGatewayDefault("/a", null))
        assertEquals("pages.filesRoot.gw|me.inbox", R.key("gw|me", "inbox"))
        assertEquals("pages.filesRoot.gw|me.default", R.key("gw|me", ""))
    }

    @Test fun folderErrorsAreSaidInWords() {
        assertEquals(MoreWorkspaceRoot.Words("Folder Not Found", "This chat’s folder no longer exists on the computer running Hermes."), R.folderErrorText("ENOENT", true))
        assertEquals("This folder no longer exists on the computer running Hermes.", R.folderErrorText("ENOENT", false).body)
        assertEquals("The computer running Hermes doesn’t allow HQ to read this chat’s folder.", R.folderErrorText("EACCES", true).body)
        assertEquals("The computer running Hermes doesn’t allow HQ to read this folder.", R.folderErrorText("EACCES", false).body)
        assertEquals("Can’t Open This Folder", R.folderErrorText("EPERM", false).title)
        assertEquals("Not a Folder", R.folderErrorText("ENOTDIR", false).title)
        assertEquals("This chat’s folder is a file on the computer running Hermes, not a folder.", R.folderErrorText("ENOTDIR", true).body)
        assertEquals(MoreWorkspaceRoot.Words("Couldn’t Read This Folder", "Gateway timed out"), R.folderErrorText("Gateway timed out", false))
        assertEquals("Folder Not Found", R.folderErrorText("  ENOENT: no such file or directory ", false).title)
        assertEquals("Couldn’t Read This Folder", R.folderErrorText("ENOENTISH", false).title)
        assertEquals("The computer running Hermes did not say why.", R.folderErrorText("", false).body)
        for (code in listOf("ENOENT", "EACCES", "EPERM", "ENOTDIR")) {
            val w = R.folderErrorText(code, true)
            assertFalse(w.title.contains(code) || w.body.contains(code))
        }
    }

    @Test fun pathsAreShortenedOnlyInsideTheGatewayHome() {
        val home = R.gatewayHome("/Users/me/.hermes")
        assertEquals("/Users/me", home)
        assertEquals("/Users/me", R.gatewayHome("/Users/me/.hermes/profiles/x"))
        assertNull(R.gatewayHome("/srv/hermes-home"))
        assertNull(R.gatewayHome("/Users/a/.hermesx"))
        assertNull(R.gatewayHome(null as String?))
        assertEquals("~/Projects/hermes-ios-final", R.display("/Users/me/Projects/hermes-ios-final", home))
        assertEquals("~", R.display("/Users/me", home))
        assertEquals("/Users/bots/gbrain", R.display("/Users/bots/gbrain", home))
        assertEquals("/Users/mex/a", R.display("/Users/mex/a", home))
        assertEquals("/Users/bots/gbrain", R.display("/Users/bots/gbrain/", null))
        val profiles = HermesJson.parseToJsonElement("""{"profiles":[{"name":"inbox","path":"/Users/me/.hermes/profiles/inbox"},{"name":"default","path":"/Users/me/.hermes","is_default":true}]}""")
        assertEquals("/Users/me", R.gatewayHome(profiles))
        assertNull(R.gatewayHome(HermesJson.parseToJsonElement("""{"profiles":"nope"}""")))
        assertNull(R.gatewayHome(JsonNull))
        assertEquals("site", R.name("/home/hermes/projects/site"))
        assertEquals("/", R.name("/"))
        assertEquals("/home/hermes/projects", R.parent("/home/hermes/projects/site"))
        assertEquals("/", R.parent("/home"))
        assertNull(R.parent("/"))
        assertNull(R.parent("relative"))
        assertEquals("Folder you chose", R.sourceLine(MoreWorkspaceRoot.Source.CHOSEN, "x"))
        assertEquals("The folder of “Release 2.4”", R.sourceLine(MoreWorkspaceRoot.Source.CHAT, " Release 2.4 "))
        assertEquals("The folder of your last chat", R.sourceLine(MoreWorkspaceRoot.Source.CHAT, null))
        assertEquals("The default folder on the computer running Hermes", R.sourceLine(MoreWorkspaceRoot.Source.GATEWAY, null))
    }

    @Test fun largeFileNoticeSaysHowMuchOfHowMuch() {
        assertEquals("Showing the first 512 KB of 2.5 MB.", R.truncatedNotice(2_621_440))
        assertEquals("Showing the first 512 KB of 3 MB.", R.truncatedNotice(3_145_748))
        assertEquals("Showing the first 512 KB of 700 KB.", R.truncatedNotice(700L * 1024))
        assertEquals("Showing the first 512 KB.", R.truncatedNotice(null))
        assertEquals("Showing the first 512 KB.", R.truncatedNotice(100))
        assertEquals("1 MB", R.fileSize(1_048_576))
    }

    @Test fun reviewWordsAndFileOpening() {
        assertEquals(MoreWorkspaceRoot.Words("No Changes", "Nothing has changed in this folder since its last saved version."), R.noChanges)
        assertEquals(MoreWorkspaceRoot.Words("Not a Git Folder", "Changes shows what changed in a project that uses Git."), R.notGit)
        assertTrue(R.isNotGit("fatal: not a git repository (or any of the parent directories): .git"))
        assertFalse(R.isNotGit("Gateway timed out"))
        assertEquals("+3 −1", R.counts(3, 1))
        assertEquals("+5", R.counts(5, 0))
        assertEquals("−3", R.counts(0, 3))
        assertEquals("+0", R.counts(-4, 0))
        assertEquals("Binary", R.linesWord(0, 0, "M", "assets/logo.bin"))
        assertEquals("Binary", R.linesWord(0, 0, "A", "photo.png"))
        assertEquals("", R.linesWord(0, 0, "R", "src/header.js"))
        assertEquals("—", R.linesWord(0, 0, "M", "run.sh"))
        assertNull(R.linesWord(2, 0, "M", "logo.bin"))
        assertNull(R.linesWord(0, 1, "R", "a.js"))
        assertEquals("M", R.statusLetter(" m "))
        assertEquals("?", R.statusLetter("?"))
        assertEquals("M", R.statusLetter("weird"))
        assertEquals(MoreWorkspaceRoot.Opening.TEXT, R.opening("README.md"))
        assertEquals(MoreWorkspaceRoot.Opening.TEXT, R.opening("Makefile"))
        assertEquals(MoreWorkspaceRoot.Opening.TEXT, R.opening(".gitignore"))
        assertEquals(MoreWorkspaceRoot.Opening.TEXT, R.opening("index.html"))
        assertEquals(MoreWorkspaceRoot.Opening.DOWNLOAD, R.opening("reel.mov"))
        assertEquals(MoreWorkspaceRoot.Opening.DOWNLOAD, R.opening("report.PDF"))
        val entries = listOf(ChatWorkspace.Entry("a", "/a", true), ChatWorkspace.Entry("a", "/a", true), ChatWorkspace.Entry("b", "/b", false))
        assertEquals(listOf("/a", "/b"), R.dedupedEntries(entries).map { it.path })
        val change = ChatWorkspace.Change("x.js", 1, 0, "M", false)
        assertEquals(2, R.dedupedChanges(listOf(change, change, change.copy(staged = true))).size)
        // The row's second line.
        assertEquals("Changed · +15 −1", R.changeLine(ChatWorkspace.Change("src/app.js", 15, 1, "M", false)))
        assertEquals("New file · +394", R.changeLine(ChatWorkspace.Change("src/new.js", 394, 0, "?", false)))
    }
}
