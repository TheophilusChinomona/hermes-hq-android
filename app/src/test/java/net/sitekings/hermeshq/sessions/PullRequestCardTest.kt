package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.chat.ChatWorkspace
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The PR card's model, its detail wire, Mark as Closed, the saved marks and the project's count line. */
class PullRequestCardTest {
    private fun parse(text: String) = HermesJson.parseToJsonElement(text)

    private val detail = """
    {"sessions": [{"profile": "deploys", "id": "s1", "state": "open", "repo": "example/app", "branch": "fix/crash", "number": 24,
     "url": "https://github.com/example/app/pull/24", "title": "Fix crash", "base": "main",
     "size": {"files": 3, "additions": 10, "deletions": 2},
     "checks": {"state": "failed", "passed": 1, "failed": 1, "running": 0,
       "runs": [{"name": "Unit tests", "state": "failed", "url": "https://github.com/example/app/actions/runs/1", "summary": "2 failed"},
                {"name": "Lint", "state": "passed", "url": "https://evil.example.com/x"}]},
     "items": [
       {"state": "open", "repo": "example/app", "branch": "fix/crash", "number": 24, "url": "https://github.com/example/app/pull/24",
        "title": "Fix crash", "base": "main", "size": {"files": 3, "additions": 10, "deletions": 2},
        "checks": {"state": "failed", "passed": 1, "failed": 1, "running": 0, "runs": [{"name": "Unit tests", "state": "failed"}]},
        "files": [{"path": "app/src/Main.kt", "additions": 8, "deletions": 2, "patch": "@@ -1,2 +1,3 @@\n fun a() {\n-  old()\n+  new()\n+  more()\n"},
                  {"path": "logo.png", "additions": 0, "deletions": 0, "binary": true}]},
       {"state": "merged", "repo": "example/app", "branch": "docs", "number": 20, "url": "https://github.com/example/app/pull/20"}
     ]}]}
    """

    private fun detailStatus(): PrStatus = PullRequests.answers(parse(detail), setOf(PullRequests.key("deploys", "s1")), detail = true)!!.values.single()

    @Test fun aDetailAnswerReadsRunsAndFilesOnlyWithDetail() {
        val s = detailStatus()
        // Upstream: never `checks.runs` on the top-level answer; they are on the lead's entry of `items`.
        assertNull(s.checks!!.runs)
        val runs = PullRequests.checks(parse("""{"state": "failed", "passed": 1, "failed": 1, "running": 0,
            "runs": [{"name": "Unit tests", "state": "failed", "url": "https://github.com/example/app/actions/runs/1"},
                     {"name": "Lint", "state": "passed", "url": "https://evil.example.com/x"}, {"name": " ", "state": "passed"}]}"""), runs = true)!!.runs!!
        assertEquals(2, runs.size)
        assertEquals("https://github.com/example/app/actions/runs/1", runs[0].url)
        assertNull("only github.com links are kept", runs[1].url)
        assertEquals(1, s.items!![0].checks!!.runs!!.size)
        assertEquals(2, s.items!![0].files!!.size)
        val plain = PullRequests.answers(parse(detail), setOf(PullRequests.key("deploys", "s1")))!!.values.single()
        assertNull(plain.items!![0].checks!!.runs); assertNull(plain.items!![0].files)
        val kept = PullRequests.withoutDetail(s)
        assertNull(kept.items!![0].checks!!.runs); assertNull(kept.items!![0].files)
    }

    @Test fun theCardShowsChecksChangesActionsAndOthers() {
        val card = PullRequestCard.of(detailStatus(), chatTitle = "Crash fix", botName = "Otto")!!
        assertEquals("Pull Request", card.title)
        assertEquals("Fix crash", card.name)
        assertEquals("example/app · fix/crash → main", card.place)
        assertEquals("1 of 2 checks failing", card.checksRow!!.words)
        assertEquals("Changes · 3 files · +10 −2", card.changesLabel)
        assertEquals("and 1 more file", card.moreFilesWords)
        val rows = card.fileRows
        assertEquals("Main.kt", rows[0].name); assertEquals("app/src", rows[0].folder); assertEquals("+8 −2", rows[0].counts)
        assertEquals("Binary file", rows[1].note); assertNull(rows[1].counts)
        assertTrue(card.actions.any { it is PullRequestCard.Action.AskToFixChecks })
        assertEquals("Checks Are Failing — Merge Anyway?", card.mergeConfirmTitle())
        assertEquals("Ask Otto to Fix Checks…", card.fixChecksTitle)
        assertEquals(1, card.others.size)
        assertEquals(true, card.markClosedToggle)
        val other = PullRequestCard.of(detailStatus(), card.others[0].focus, "Crash fix", "Otto")!!
        assertNull("only the lead is marked", other.markClosedToggle)
        assertTrue(other.actions.none { it is PullRequestCard.Action.AskToMerge })
    }

    @Test fun diffLinesNumberTheNewSideAndCommentsNameTheLine() {
        val lines = PullRequestDiffLines.parse("diff --git a/x b/x\n--- a/x\n+++ b/x\n@@ -10,3 +10,4 @@\n keep\n-gone\n+came\n+also\n\\ No newline at end of file\n")
        assertEquals(PullRequestDiffLines.Kind.HUNK, lines[0].kind)
        assertEquals(listOf(10, 11, 11, 12), lines.drop(1).map { it.number })
        assertEquals("In `x` line 11 (`+came`):\n\nWhy?", PullRequestDiffLines.commentMessage("x", 11, "+came", " Why? "))
    }

    @Test fun markClosedBodyAndSavedMarksRoundTrip() {
        assertEquals("""{"profile":"p","id":"s","closed":true}""", PrMark.body("p", "s", true).toString())
        val marks = mapOf(
            "a" to PullRequests.withoutDetail(detailStatus()),
            "b" to PrStatus(PrStatus.State.UNKNOWN),
        )
        val back = PullRequests.decodeMarks(PullRequests.encodeMarks(marks))
        assertEquals(setOf("a"), back.keys)
        assertEquals(marks["a"]!!.number, back["a"]!!.number)
        assertEquals(2, back["a"]!!.items!!.size)
    }

    @Test fun infoRowsAndCounts() {
        assertEquals(listOf("Pull Request"), PullRequestCard.infoRows(PrStatus(PrStatus.State.OPEN, number = 3)).map { it.title })
        val multi = PullRequestCard.infoRows(detailStatus())
        assertEquals(listOf("Pull Request", "Pull Request"), multi.map { it.title })
        assertTrue(PullRequestCard.infoRows(null).isEmpty())
        val counts = PullRequestCard.counts(listOf(PrStatus(PrStatus.State.OPEN), PrStatus(PrStatus.State.OPEN), PrStatus(PrStatus.State.MERGED), null))
        assertEquals(2, counts[PrStatus.State.OPEN])
        assertEquals(listOf(PrStatus.State.OPEN, PrStatus.State.MERGED), PullRequestCard.shownStates(counts, null))
        assertEquals(listOf(PrStatus.State.DRAFT, PrStatus.State.OPEN, PrStatus.State.MERGED), PullRequestCard.shownStates(counts, PrStatus.State.DRAFT))
        assertEquals("No PR", PullRequestCard.stateWord(PrStatus.State.NONE))
        assertEquals("No PR yet, 1 loaded chat", PullRequestCard.spokenCount(PrStatus.State.NONE, 1))
        assertEquals("PR status unknown, 2 loaded chats", PullRequestCard.spokenCount(PrStatus.State.UNKNOWN, 2))
    }

    @Test fun worktreesGitHubPreviewAndGitRoot() {
        val list = SessionWorktree.list(parse("""{"worktrees": [{"path": " /w/a ", "repo": "/r", "branch": "b", "subagent_id": "sub-1", "goal": "g"},
            {"path": "/w/b"}, {"repo": "/r"}]}"""))
        assertEquals(1, list.size); assertEquals("/w/a", list[0].path); assertEquals("sub-1", list[0].subagentId)
        assertEquals("""{"session_id":"s","profile":"p"}""", SessionWorktree.params("s", "p").toString())
        assertEquals("""{"session_id":"s"}""", SessionWorktree.params("s", "").toString())
        val pr = GitHubPrPreview.read(parse("""{"title": "Add docs", "state": "closed", "merged": true, "html_url": "https://github.com/example/app/pull/7",
            "author": {"login": "octo"}, "additions": 4}"""), "example", "app", 7)!!
        assertEquals(7, pr.number); assertTrue(pr.merged); assertEquals("octo", pr.author); assertEquals(4, pr.additions)
        assertNull(GitHubPrPreview.read(parse("{}")))
        assertEquals(listOf("owner" to "o", "repo" to "r", "number" to "1"), GitHubPrPreview.query("o", "r", 1, null))
        assertEquals(true, ChatWorkspace.gitRoot(buildJsonObject { put("root", "/r") }))
        assertEquals(false, ChatWorkspace.gitRoot(buildJsonObject { put("root", "") }))
        assertEquals(false, ChatWorkspace.gitRoot(buildJsonObject { put("root", kotlinx.serialization.json.JsonNull) }))
        assertNull(ChatWorkspace.gitRoot(buildJsonObject { }))
        assertNull(ChatWorkspace.gitRoot(buildJsonArray { add(JsonPrimitive(1)) }))
        assertFalse(list.isEmpty())
    }
}
