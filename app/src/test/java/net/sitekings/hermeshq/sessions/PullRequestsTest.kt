package net.sitekings.hermeshq.sessions

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import net.sitekings.hermeshq.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The `pr-status` wire and the row's verdict, with upstream's vectors (Tests/Sessions/CodingPRReviewTests.swift). */
class PullRequestsTest {
    private fun parse(text: String) = HermesJson.parseToJsonElement(text)
    private fun answer(text: String) = PullRequests.status(parse(text).jsonObject)

    private val example = """
    {"profile": "deploys", "id": "s-release", "state": "open", "repo": "example/app", "branch": "fix/reconnect-crash",
     "number": 24, "url": "https://github.com/example/app/pull/24",
     "size": {"files": 4, "additions": 128, "deletions": 12},
     "checks": {"state": "passed", "passed": 5, "failed": 0, "running": 0},
     "title": "Fix reconnect crash", "base": "main"}
    """

    @Test fun theContractsExampleDecodes() {
        val s = answer(example)
        assertEquals(PrSize(4, 128, 12), s.size)
        assertEquals(PrChecks(PrChecks.State.PASSED, 5, 0, 0), s.checks)
        assertEquals("Fix reconnect crash", s.title); assertEquals("main", s.base)
        assertEquals(PrStatus.State.OPEN, s.state); assertEquals(24, s.number)
        assertEquals("https://github.com/example/app/pull/24", s.url)
        assertEquals("Open #24", s.label)
    }

    @Test fun absentKeysAreNotKnownNeverZero() {
        val old = answer("""{"state": "open", "repo": "example/app", "number": 24}""")
        assertTrue(old.size == null && old.checks == null && old.title == null && old.base == null)
        assertNull(PrVerdict.of(old))
        assertEquals("example/app", old.repo)
    }

    @Test fun aBadKeyDropsOnlyItself() {
        val bad = answer("""
        {"state": "open", "number": 24, "title": 7, "base": ["main"],
         "size": {"files": 4, "additions": -1, "deletions": 12},
         "checks": {"state": "green", "passed": 5, "failed": 0, "running": 0}}
        """)
        assertTrue(bad.size == null && bad.checks == null && bad.title == null && bad.base == null)
        assertEquals(PrStatus.State.OPEN, bad.state); assertEquals(24, bad.number)
        assertNull(PullRequests.size(parse("""{"files": "4", "additions": 1, "deletions": 0}""")))
        assertNull(PullRequests.size(parse("""{"files": 4.5, "additions": 1, "deletions": 0}""")))
        assertNull(PullRequests.size(parse("""{"files": 4, "additions": 1}""")))
        assertEquals(PrSize(0, 0, 0), PullRequests.size(parse("""{"files": 0, "additions": 0, "deletions": 0}""")))
        assertNull(PullRequests.checks(parse("""{"state": "failed", "passed": 1, "failed": -2, "running": 0}""")))
        assertNull(PullRequests.checks(parse("""{"state": "passed", "passed": 0, "failed": 0, "running": 0}""")))
        assertEquals(PrChecks(PrChecks.State.RUNNING, 1, 0, 2), PullRequests.checks(parse("""{"state": "running", "passed": 1, "failed": 0, "running": 2, "extra": true}""")))
        assertEquals("Fix it", answer("""{"state":"open","title":"  Fix it  "}""").title)
        assertEquals(200, answer("""{"state":"open","title":"${"a".repeat(250)}"}""").title?.length)
        assertNull(answer("""{"state":"open","title":"   ","base":""}""").let { it.title ?: it.base })
        // An unknown state is "unknown", and only GitHub pull request links are kept.
        assertEquals(PrStatus.State.UNKNOWN, answer("""{"state":"weird"}""").state)
        assertNull(PullRequests.validUrl("https://example.com/example/app/pull/24"))
        assertNull(PullRequests.validUrl("http://github.com/example/app/pull/24"))
        assertNull(PullRequests.validUrl("https://github.com/example/app/pull/0"))
        assertNull(PullRequests.validUrl("https://github.com/example/app/pull/24?x=1"))
    }

    @Test fun answersKeepOnlyTheChatsAsked() {
        val json = parse("""{"sessions": [{"profile":"deploys","id":"a","state":"merged","number":3},
            {"profile":"deploys","id":"zzz","state":"open"}, {"id":"b","state":"open"}]}""")
        val got = PullRequests.answers(json, setOf("deploys/a", "deploys/b"))!!
        assertEquals(setOf("deploys/a"), got.keys)
        assertEquals("Merged #3", got["deploys/a"]?.label)
        assertNull(PullRequests.answers(parse("""{"other": []}"""), setOf("deploys/a")))
        val body = PullRequests.body(listOf("deploys" to "a"), fresh = true)
        assertEquals(JsonPrimitive(true), body["fresh"])
        assertEquals("a", ((body["sessions"] as kotlinx.serialization.json.JsonArray)[0] as JsonObject)["id"]?.let { (it as JsonPrimitive).content })
        assertNull(PullRequests.body(listOf("deploys" to "a"), fresh = false)["fresh"])
    }

    @Test fun theVerdictPerCase() {
        val size = PrSize(4, 128, 12)
        fun verdict(state: PrStatus.State = PrStatus.State.OPEN, size: PrSize? = null, checks: PrChecks? = null, manual: Boolean = false) =
            PrVerdict.of(PrStatus(state, number = 24, manual = manual, size = size, checks = checks))
        val passed = PrChecks(PrChecks.State.PASSED, 5, 0, 0)
        val failing = PrChecks(PrChecks.State.FAILED, 3, 2, 0)
        val one = PrChecks(PrChecks.State.FAILED, 4, 1, 0)
        val running = PrChecks(PrChecks.State.RUNNING, 2, 0, 3)
        assertEquals(PrVerdict.Passed(size), verdict(size = size, checks = passed))
        assertEquals("+128 −12", verdict(size = size, checks = passed)?.words)
        assertEquals("Checks passed, 128 lines added, 12 removed", verdict(size = size, checks = passed)?.spoken)
        assertEquals("2 checks failing", verdict(size = size, checks = failing)?.words)
        assertEquals("1 check failing", verdict(checks = one)?.words); assertEquals("1 check failing", verdict(checks = one)?.spoken)
        assertEquals("checks running", verdict(size = size, checks = running)?.words)
        assertEquals("Checks running", verdict(checks = running)?.spoken)
        val other = PrSize(9, 212, 40)
        assertEquals(PrVerdict.Size(other), verdict(PrStatus.State.DRAFT, size = other))
        assertEquals("+212 −40", verdict(PrStatus.State.DRAFT, size = other)?.words)
        assertEquals("212 lines added, 40 removed", verdict(PrStatus.State.DRAFT, size = other)?.spoken)
        assertEquals(PrVerdict.Passed(null), verdict(checks = passed)); assertNull(verdict(checks = passed)?.words)
        assertEquals("Checks passed", verdict(checks = passed)?.spoken)
        assertNull(verdict())
        for (state in listOf(PrStatus.State.MERGED, PrStatus.State.CLOSED, PrStatus.State.NONE, PrStatus.State.UNKNOWN)) {
            assertNull(state.name, verdict(state, size = size, checks = passed))
        }
        assertNull(verdict(size = size, checks = passed, manual = true))
        assertEquals("1 line added, 1 removed", PrVerdict.spokenSize(PrSize(1, 1, 1)))
    }
}
