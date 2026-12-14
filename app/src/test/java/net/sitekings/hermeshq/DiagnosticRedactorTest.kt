package net.sitekings.hermeshq

import net.sitekings.hermeshq.diagnostics.AppLog
import net.sitekings.hermeshq.diagnostics.DiagnosticRedactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The upstream redactor's vectors (Tests/Diagnostics/RedactorTests.swift), plus Android's stricter rules. Fake values only. */
class DiagnosticRedactorTest {
    private val fixture = "FAKE-private-value"
    private fun redact(text: String) = DiagnosticRedactor.redact(text)

    private val planted: List<Pair<String, String>> get() {
        val out = ArrayList<Pair<String, String>>()
        val keys = listOf("password", "passwd", "pwd", "passphrase", "secret", "client_secret", "token", "access_token", "refresh_token",
            "id_token", "auth_token", "api_key", "apiKey", "api-key", "x-api-key", "private_key", "credential", "credentials",
            "signature", "sig", "ticket", "otp", "hermes_session", "session", "sessionid", "sid", "Authorization",
            "Proxy-Authorization", "Cookie", "Set-Cookie")
        for (key in keys) {
            out += listOf("$key=$fixture" to fixture, "$key: $fixture" to fixture, "\"$key\":\"$fixture\"" to fixture,
                "'$key': '$fixture'" to fixture, "$key=\"$fixture with spaces\"" to "$fixture with spaces", "\"$key\":\n\"$fixture\"" to fixture)
        }
        for (header in listOf("Authorization", "Proxy-Authorization", "Cookie", "Set-Cookie")) out += "$header: first=$fixture; second=FAKE-cookie-two" to fixture
        for (scheme in listOf("Bearer", "Basic", "Token")) out += "Error: $scheme $fixture" to fixture
        for (scheme in listOf("https", "http", "wss", "ws", "capacitor", "custom+app")) {
            out += "$scheme://gateway.example:9119/api/ws?ticket=$fixture&search=FAKE-search#FAKE-fragment" to fixture
            out += "$scheme://user:$fixture@gateway.example/api" to fixture
            out += "$scheme://$fixture@gateway.example/api" to fixture
        }
        out += "prefix_FAKE0123456789abcdef012345_suffix" to "FAKE0123456789abcdef012345"
        out += "/api/fs/download?path=/Users/x/Private.pdf&profile=inbox" to "/Users/x/Private.pdf"
        out += "https://gateway.example/api#FAKE-fragment" to "FAKE-fragment"
        val suffix = "FAKE0123456789abcdefFAKE0123456789abcdef"
        for (prefix in listOf("sk-", "sk-ant-", "sk_live_", "sk_test_", "rk_live_", "rk_test_", "xai-", "gsk_", "pplx-", "r8_", "hf_", "ghp_",
            "gho_", "ghu_", "ghs_", "ghr_", "github_pat_", "glpat-", "xoxa-", "xoxb-", "xoxp-", "xoxr-", "xoxs-")) out += "Failed with ${prefix + suffix}" to prefix + suffix
        for (value in listOf("AIza" + "FAKE0123456789abcdefFAKE0123456789abc", "AKIAFAKE0123456789AB", "ASIAFAKE0123456789AB",
            "eyJhbGciOiJGQUtFIn0.eyJzdWIiOiJGQUtFIn0.FAKEsignature", "AbCdEfGhIjKlMnOpQrStUv12",
            "abcdefabcdefabcdefabcdefabcdefab", "12345678901234567890123456789012", "12345678-abcd-4abc-8abc-123456789abc")) out += "Error: $value" to value
        for (type in listOf("", "RSA ", "EC ", "ENCRYPTED ")) {
            out += "-----BEGIN ${type}PRIVATE KEY-----\nFAKE-PRIVATE-MATERIAL\n-----END ${type}PRIVATE KEY-----" to "FAKE-PRIVATE-MATERIAL"
        }
        val chat = "This is made-up private chat text. ".repeat(4)
        for ((open, close) in listOf("\"" to "\"", "'" to "'", "“" to "”", "‘" to "’", "`" to "`")) out += "Error: echoed $open$chat$close" to chat
        for (key in listOf("text", "content", "body", "prompt", "transcript", "delta", "input", "output", "arguments")) {
            out += "{\"$key\":\"FAKE chat \\\"quoted\\\" text\"}" to "FAKE chat"
            out += "{'$key':'FAKE short chat'}" to "FAKE short chat"
        }
        return out
    }

    private val safe = listOf(
        "Error: Your gateway took too long to answer. It may be busy — try again. [timeout, NSURLErrorDomain -1001]",
        "Error: Gateway connection failed (code -1001). The request timed out.",
        "TypeError: undefined is not an object (evaluating 'state.sessions.find')",
        "Gateway HTTP 404: Session not found", "Error: Load failed", "Address: 100.101.102.103:9119",
        "https://gateway.example.ts.net:9119/api/sessions", "2026-09-27T04:03:00.000Z",
        "socket.handshake", "auth.restore", "native.loaded", "Connected in 360 ms", "Failed: no connection ticket after 8.0 s",
        "Voice is paused (interrupted)", "Audio session unavailable (iOS error 561017449)",
        "NotAllowedError: The request is not allowed by the user agent or the platform in the current context",
    )

    @Test fun removesEveryPlantedValue() {
        assertTrue(planted.size > 250)
        for ((input, secret) in planted) {
            val output = redact(input)
            assertFalse("$input → $output", output.contains(secret))
            assertTrue("$input → $output", output.contains("[redacted]"))
            assertEquals("not idempotent: $input", output, redact(output))
        }
    }

    @Test fun preservesUsefulContext() { for (input in safe) assertEquals(input, redact(input)) }

    @Test fun idempotentWhenOverlappingRulesMakeAQuotedRunLonger() {
        val output = redact("'" + "x".repeat(61) + "\"content\":\"a\"'")
        assertEquals("'[redacted]'", output)
        assertEquals(output, redact(output))
    }

    @Test fun removesEveryCookiePairAndWholeQueryAndFragment() {
        assertEquals("Cookie: [redacted]", redact("Cookie: first=FAKE-one; second=FAKE-two"))
        assertEquals("Set-Cookie: [redacted]", redact("Set-Cookie: first=FAKE-one; Path=/; HttpOnly"))
        assertEquals("https://[redacted]@host:9119/path?[redacted]", redact("https://user:FAKE-pass@host:9119/path?q=FAKE-query#FAKE-hash"))
        assertEquals("/api/fs/download?[redacted]", redact("/api/fs/download?path=/Users/x/Private.pdf&profile=inbox"))
    }

    @Test fun keepsWordsThatOnlyLookLikeASchemeOrKeyName() {
        for (input in listOf("Error: Token expired", "Basic auth is not enabled on this gateway", "Token refresh failed; sign in again",
            "Did you mean /help?", "Session setup [native session]: 12 ms", "Connection ticket [native socket.ticket]: 260 ms", "max_tokens: 4096")) {
            assertEquals(input, redact(input))
        }
        for (input in listOf("db_password=$fixture", "userPassword: $fixture", "refreshToken=$fixture", "ws_ticket=$fixture",
            "{\\\"password\\\":\\\"$fixture\\\"}", "{\\\"text\\\":\\\"$fixture chat\\\"}", "Basic dXNlcjpGQUtFMTIz", "Token FAKEabcdefGHIJKL")) {
            val output = redact(input)
            assertFalse("$input → $output", output.contains("FAKE") || output.contains("dXNlcjpGQUtFMTIz"))
        }
        assertEquals("{\\\"password\\\":[redacted]}", redact("{\\\"password\\\":\\\"$fixture\\\"}"))
    }

    @Test fun staysFastAndCutsLongText() {
        val size = 64 * 1024
        for (text in listOf("-/".repeat(size / 2), "a-".repeat(size / 2), "-eyJ".repeat(size / 4), "“".repeat(size),
            "'\\'".repeat(size / 3), "“".repeat(65535) + "\"", "\"".repeat(65535), "‘“".repeat(32767) + "`")) {
            val started = System.nanoTime()
            redact(text)
            assertTrue("slow on ${text.take(8)}", System.nanoTime() - started < 3_000_000_000L)
        }
        assertEquals("Error: echoed \"[redacted]", redact("Error: echoed \"" + "private chat ".repeat(10_000)))
        assertEquals("JSON Parse error: Unexpected token in \"[redacted]", redact("JSON Parse error: Unexpected token in \"" + "private chat ".repeat(8)))
        val apostrophe = "Error: Couldn't reach the gateway. Check that it is running, that Tailscale is on, and that the address is right."
        assertEquals(apostrophe, redact(apostrophe))
    }

    @Test fun masksACredentialWhoseQuoteWasNeverClosed() {
        for (input in listOf("Error: password=\"hunter2", "{\"password\":\"hunter2", "token='abc123xyz", "Error: secret=“FAKE value", "{\\\"token\\\":\\\"FAKEabc")) {
            val output = redact(input)
            assertFalse("$input → $output", output.contains("hunter2") || output.contains("abc123xyz") || output.contains("FAKE"))
        }
    }

    @Test fun masksChatInsideAContentArrayOrObject() {
        for (input in listOf("{\"content\":[\"My private chat\"]}", "{\"arguments\":{\"query\":\"My private search\"}}",
            "{\"content\":[{\"type\":\"text\",\"text\":\"hello ] there\"}],\"status\":\"ok\"}", "{\"input\":[\"cut off")) {
            val output = redact(input)
            assertFalse("$input → $output", output.contains("private") || output.contains("hello") || output.contains("cut off"))
        }
        assertEquals("{\"content\":[redacted],\"status\":\"error\"}", redact("{\"content\":[\"My private chat\"],\"status\":\"error\"}"))
        assertEquals("{\"content\":[redacted]}", redact("{\"content\":[redacted]}"))
    }

    @Test fun findsAnOpenQuote() {
        assertEquals("Error: “[redacted]", redact("Error: “" + "x".repeat(100)))
        assertEquals("Error: “quoted” then “[redacted]", redact("Error: “quoted” then “" + "x".repeat(100)))
        assertEquals("Error: “" + "x".repeat(10), redact("Error: “" + "x".repeat(10)))
    }

    @Test fun plantedTicketAndBearer() {
        assertEquals("POST https://x.example/a?[redacted] Authorization: [redacted]",
            redact("POST https://x.example/a?ticket=abc123DEF456ghi789JKL012 Authorization: Bearer sk-live-0123456789abcdef"))
    }

    // ---- What the log keeps (AppLog) ------------------------------------------------------------------------------

    @Test fun tagIsShortStableAndMatchesTheReader() {
        assertEquals("#ba7816", AppLog.tag("abc"))
        assertEquals("#-", AppLog.tag(null))
        assertEquals("#-", AppLog.tag(""))
    }

    @Test fun pathTagsIdsAndDropsTheQuery() {
        assertEquals("/api/sessions/${AppLog.tag("20251027_101010_ab12cd")}/messages?…", AppLog.path("/api/sessions/20251027_101010_ab12cd/messages?limit=50"))
        assertEquals("/api/plugins/hermes-hq-push/logs", AppLog.path("/api/plugins/hermes-hq-push/logs"))
        assertEquals("/api/plugins/hermes-hq-browser/health", AppLog.path("/api/plugins/hermes-hq-browser/health"))
    }

    @Test fun scrubTagsIdsButKeepsModelNamesAndCounts() {
        assertEquals("Details: session ${AppLog.tag("20251027_101010_ab12cd")} opened by cli, retry in 30 s",
            AppLog.scrub("Details: session 20251027_101010_ab12cd opened by cli, retry in 30 s"))
        assertEquals("permission_denied: not the owner", AppLog.scrub("permission_denied: not the owner"))
        assertEquals("model gpt-4o-2024-08-06, 12345678 B in 250 ms, #3fa9b2", AppLog.tagIds("model gpt-4o-2024-08-06, 12345678 B in 250 ms, #3fa9b2"))
    }

    @Test fun scrubTagsEveryHostSoTheGatewayAddressNeverReachesTheLog() {
        val raw = "failed: NSErrorFailingURLStringKey=https://my-mac.tail1234.ts.net:9119/api/auth/ws-ticket, NSErrorFailingURLKey=https://my-mac.tail1234.ts.net:9119/api/auth/ws-ticket"
        val logged = AppLog.scrub(raw)
        assertFalse(logged, logged.contains("my-mac") || logged.contains("9119") || logged.contains("tail1234"))
        assertTrue(AppLog.tagHosts(raw).contains("NSErrorFailingURLStringKey=https://${AppLog.tag("my-mac.tail1234.ts.net")}/api/auth/ws-ticket"))
        assertEquals("ws://${AppLog.tag("[fd7a:115c::1]")}/x and http://${AppLog.tag("10.0.0.5")}/y", AppLog.tagHosts("ws://[fd7a:115c::1]:8080/x and http://user@10.0.0.5/y"))
        assertEquals("no address here, 3 of 4", AppLog.tagHosts("no address here, 3 of 4"))
        assertEquals("https://#20f234/api", AppLog.tagHosts("https://#20f234/api"))
    }

    /** Stricter than upstream: no email address, IP address or phone number survives, wherever it stands. */
    @Test fun strictRulesDropEmailsAddressesAndPhoneNumbers() {
        val line = AppLog.scrub("sync for pat@example.com from 100.101.102.103:9119 and fd7a:115c:a1e0::1:2, call +1 555 010 1234 or 5550101234")
        for (gone in listOf("pat@example.com", "example.com", "100.101.102.103", "fd7a:115c", "555 010 1234", "5550101234")) {
            assertFalse("$gone in $line", line.contains(gone))
        }
        assertEquals("Connected in 360 ms, 12 of 4096 tokens, HTTP 404", AppLog.scrub("Connected in 360 ms, 12 of 4096 tokens, HTTP 404"))
        assertEquals("2026-09-27T04:03:00.000Z", AppLog.strict("2026-09-27T04:03:00.000Z"))
    }

    @Test fun scrubbedLinesKeepNoPlantedValue() {
        for ((input, secret) in planted) assertFalse(input, AppLog.scrub(input).contains(secret))
    }
}
