package net.sitekings.hermeshq.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [perf] The performance log's new lines (upstream ConnectSteps.swift and DiagnosticLog's callers): their words, and
 * that none can carry a token, a message's text, an address, a chat's id or a name. Invented values only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PerfEventsTest {
    private val token = "sk-live-4f9a8b7c6d5e4f3a2b1c"
    private val chatId = "20261214_093012_a1b2c3"

    /** What the log would keep: the line made safe as AppLog writes it. */
    private fun kept(line: String) = AppLog.logged(line, code = false)

    @Test fun connectLinesAreTheIphones() {
        assertEquals("connect: ticket 412 ms, handshake 690 ms, total 1105 ms (return after 312 s, active to ready 1180 ms)",
            ConnectSteps(ticketMs = 412, handshakeMs = 690, totalMs = 1105, awayMs = 312_000, sinceActiveMs = 1180).line("ok"))
        assertEquals("connect failed (timeout): wait 1500 ms, ticket 15003 ms (auth refreshed), total 16505 ms (first)",
            ConnectSteps(waitedMs = 1500, ticketMs = 15003, refreshed = true, totalMs = 16505, first = true).line("timeout"))
        assertEquals("connect failed (unreachable): ticket 3 ms, handshake 20 ms, total 23 ms (active to failure 40 ms)",
            ConnectSteps(ticketMs = 3, handshakeMs = 20, totalMs = 23, sinceActiveMs = 40).line("unreachable"))
    }

    @Test fun failureCodesNeverCarryServerWordsOrTokens() {
        for (ok in listOf("timeout", "auth-rejected", "rpc-4001", "http-503", "IOException", "tailscale-off")) assertEquals(ok, ConnectSteps.code(ok))
        for (bad in listOf("Bearer $token", token, "alex@example.com", "Your password is wrong", "studio.example.com", "http://10.0.0.7:9119", "")) {
            assertEquals("other", ConnectSteps.code(bad))
        }
        val line = ConnectSteps(totalMs = 5).line("Bearer $token")
        assertFalse(line.contains(token))
        assertEquals("connect failed (other): total 5 ms", line)
    }

    @Test fun everyLineIsAlreadySafe() {
        val lines = listOf(
            ConnectSteps(ticketMs = 412, handshakeMs = 690, totalMs = 1105, first = true).line("ok"),
            PerfEvents.connection("ready"),
            PerfEvents.connection("down", "closed"),
            PerfEvents.authRefresh("nous", 220),
            PerfEvents.authRefresh("cookie", 8000, failure = "unavailable"),
            PerfEvents.sendAnswered("rt-9f8e7d6c5b4a", 95, queued = true),
            PerfEvents.sendAnswered(null, 30, queued = false, failure = "rpc-4009"),
            PerfEvents.firstReply("rt-9f8e7d6c5b4a", 1830),
        )
        // Nothing for the log's redaction to take out: the lines carry tags, counts, durations and codes only.
        for (line in lines) assertEquals(line, kept(line))
        assertEquals("connection down (closed)", PerfEvents.connection("down", "closed"))
        assertEquals("auth refresh (nous): renewed in 220 ms", PerfEvents.authRefresh("nous", 220))
        assertEquals("auth refresh (cookie) failed (unavailable) in 8000 ms", PerfEvents.authRefresh("cookie", 8000, failure = "unavailable"))
        assertTrue(PerfEvents.sendAnswered("rt-9f8e7d6c5b4a", 95, queued = true).matches(Regex("send #[0-9a-f]{6}: accepted in 95 ms \\(queued\\)")))
        assertEquals("send #-: refused (rpc-4009) in 30 ms", PerfEvents.sendAnswered(null, 30, queued = false, failure = "rpc-4009"))
    }

    @Test fun chatsGoByTheirTagNeverTheirIdOrText() {
        val opened = PerfEvents.historyOpened(chatId, 40, 310)
        assertFalse(opened.contains(chatId))
        assertEquals("open ${AppLog.tag(chatId)}: first page 40 rows in 310 ms", opened)
        assertEquals(opened, kept(opened))
        val failed = PerfEvents.historyOpened(chatId, null, 15000, failure = "Couldn't reach alex@example.com with $token")
        assertEquals("open ${AppLog.tag(chatId)}: first page failed after 15000 ms (other)", failed)
        for (line in listOf(opened, failed, PerfEvents.firstReply(chatId, 1))) {
            assertFalse(line.contains(chatId)); assertFalse(line.contains(token)); assertFalse(line.contains("example.com"))
        }
    }
}
