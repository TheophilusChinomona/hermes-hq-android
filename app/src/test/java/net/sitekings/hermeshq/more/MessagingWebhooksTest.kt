package net.sitekings.hermeshq.more

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.net.GatewayError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * More › Messaging and Webhooks (docs/spec/3x-morepages.md §12, §13), ported from upstream
 * `Tests/Pages/More/MessagingTests.swift` and `WebhooksTests.swift`.
 */
class MessagingWebhooksTest {
    private class Call(val method: String, val path: String, val query: List<Pair<String, String>>, val body: JsonElement?) {
        val line: String get() = "$method $path" + if (query.isEmpty()) "" else "?" + query.joinToString("&") { "${it.first}=${it.second}" }
    }

    private class FakeRest(val answer: (Call) -> JsonElement) : MoreRest {
        val log = mutableListOf<Call>()
        override suspend fun json(method: String, path: String, query: List<Pair<String, String>>, body: JsonElement?, timeoutS: Long): JsonElement {
            val c = Call(method, path, query, body); log += c; return answer(c)
        }
    }

    private fun keys(e: JsonElement?) = (e as? JsonObject)?.keys?.sorted() ?: emptyList()
    private fun http(status: Int, detail: String?) = GatewayError("http-$status", "Gateway HTTP $status", status, detail?.let { "{\"detail\":\"$it\"}" })

    private fun platform(configured: Boolean = true, enabled: Boolean = true, running: Boolean = true, state: String? = "connected", error: String? = null, updated: Double? = 1.0) =
        MessagingPlatform("chirp", "Chirp", configured = configured, enabled = enabled, gatewayRunning = running, state = state, errorMessage = error, updatedAt = updated)

    // Messaging status

    @Test fun statusRuleTable() {
        val W = MessagingStatus.Tone.WARN; val G = MessagingStatus.Tone.GOOD; val B = MessagingStatus.Tone.BAD; val M = MessagingStatus.Tone.MUTED
        val table = listOf(
            Triple(platform(), "Connected", G),
            Triple(platform(configured = false, enabled = false, state = "disabled"), "Needs setup", W),
            Triple(platform(configured = false, enabled = true, state = "not_configured"), "Needs setup", W),
            Triple(platform(enabled = false, state = "disabled"), "Off", M),
            Triple(platform(enabled = false, state = "disabled", error = "Old failure"), "Off", M),
            Triple(platform(state = "fatal", error = "Sign-in was refused. Check the bot token."), "Sign-in was refused. Check the bot token.", B),
            Triple(platform(state = "connected", error = "   "), "Connected", G),
            Triple(platform(running = false, state = "gateway_stopped"), "Not running", W),
            Triple(platform(running = false, state = null), "Not running", W),
            Triple(platform(running = false, state = "startup_failed"), "Startup failed", B),
            Triple(platform(state = "connecting"), "Connecting…", W),
            Triple(platform(state = "retrying"), "Retrying…", W),
            Triple(platform(state = "fatal"), "Error", B),
            Triple(platform(state = "pending_restart"), "Restart needed", W),
            Triple(platform(state = "pending_restart", updated = null), "Status unknown", W),
            Triple(platform(state = null), "Status unknown", W),
            Triple(platform(state = "CONNECTED"), "Connected", G),
            Triple(platform(state = "half_open"), "Half Open", W),
        )
        for ((row, text, tone) in table) {
            assertEquals("${row.state}", text, row.status.text)
            assertEquals(text, tone, row.status.tone)
        }
    }

    @Test fun pairingAgeWords() {
        fun age(m: Double?) = PairingPerson("chirp", "1", ageMinutes = m).age
        assertNull(age(null))
        assertEquals("Just now", age(0.0)); assertEquals("Just now", age(0.4)); assertEquals("12 min ago", age(12.0))
        assertEquals("59 min ago", age(59.9)); assertEquals("2 hr ago", age(125.0)); assertEquals("3 days ago", age(60.0 * 24 * 3))
        assertEquals("Just now", age(-5.0))
    }

    @Test fun keyValueWords() {
        assertEquals("Not Set", MessagingEnvVar("A").valueWords)
        assertEquals("Required", MessagingEnvVar("A", required = true).valueWords)
        assertTrue(MessagingEnvVar("A", isSet = true).valueWords.startsWith("Set"))
        assertEquals("Set · abc…wxyz", MessagingEnvVar("A", isSet = true, redactedValue = "«redacted:abc…wxyz»").valueWords)
        assertEquals("Set", MessagingEnvVar("A", isSet = true, redactedValue = "«redacted»").valueWords)
        assertEquals("A_TOKEN", MessagingEnvVar("A_TOKEN", prompt = "  ").label)
        assertEquals("Bot Token", MessagingEnvVar("A_TOKEN", prompt = "Bot Token").label)
    }

    @Test fun connectedWords() {
        assertEquals("Connected to @demo_bot", TelegramSetup.connectedText("demo_bot"))
        assertEquals("Connected to @demo_bot", TelegramSetup.connectedText("@demo_bot"))
        assertEquals("Connected to Telegram", TelegramSetup.connectedText(null))
        assertEquals("Connected to Telegram", TelegramSetup.connectedText("  "))
    }

    // Messaging bodies and calls

    @Test fun bodiesCarryExactlyTheirKeys() {
        assertEquals(json("""{"enabled":false}"""), MessagingBodies.enabled(false))
        assertEquals(json("""{"enabled":true}"""), MessagingBodies.enabled(true))
        assertEquals(json("""{"env":{"CHIRP_BOT_TOKEN":"v"}}"""), MessagingBodies.env("CHIRP_BOT_TOKEN", "v"))
        assertEquals(json("""{"clear_env":["CHIRP_PROXY"]}"""), MessagingBodies.clear("CHIRP_PROXY"))
        assertEquals(json("{}"), MessagingBodies.telegramStart(null))
        assertEquals(json("{}"), MessagingBodies.telegramStart("  "))
        assertEquals(json("""{"bot_name":"Hermes"}"""), MessagingBodies.telegramStart("Hermes"))
    }

    @Test fun profileGoesInTheBody() {
        assertEquals(json("""{"platform":"chirp","request_id":"req-1","profile":"inbox"}"""), MessagingBodies.approve("chirp", "req-1", "inbox"))
        assertEquals(listOf("platform", "request_id"), keys(MessagingBodies.approve("chirp", "req-1", null)))
        assertEquals(listOf("platform", "request_id"), keys(MessagingBodies.approve("chirp", "req-1", "default")))
        assertEquals(json("""{"platform":"chirp","user_id":"1001","profile":"inbox"}"""), MessagingBodies.revoke("chirp", "1001", "inbox"))
        assertEquals(listOf("platform", "user_id"), keys(MessagingBodies.revoke("chirp", "1001", "")))
        assertEquals(json("""{"allowed_user_ids":["42"],"profile":"inbox"}"""), MessagingBodies.telegramApply(listOf("42"), "inbox"))
        assertEquals(listOf("allowed_user_ids"), keys(MessagingBodies.telegramApply(listOf("42"), null)))
    }

    @Test fun messagingCallsGoWhereTheSpecSays() = runBlocking {
        val rest = FakeRest { c ->
            when (c.path) {
                "/api/messaging/platforms" -> json("""{"platforms":[]}""")
                "/api/messaging/telegram/onboarding/start" -> json("""{"pairing_id":"p 1","deep_link":"https://t.me/x?start=1","qr_payload":"https://t.me/x?start=1","expires_at":"2099-01-01T00:00:00Z"}""")
                else -> json("""{"ok":true,"hot_served":true,"message":"Chirp is connected.","status":"waiting"}""")
            }
        }
        val api = MessagingApi(rest)
        api.platforms("inbox")
        assertTrue(api.update("chi/rp", MessagingBodies.enabled(false), "inbox").appliedLive)
        assertEquals("Chirp is connected.", api.test("chirp", null).message)
        api.pairing("default")
        api.approve("chirp", "req-1", "inbox")
        api.revoke("chirp", "1001", "inbox")
        val start = api.telegramStart(null, "inbox")
        api.telegramStatus(start.pairingId, "inbox")
        api.telegramApply(start.pairingId, listOf("42"), "inbox")
        api.telegramCancel(start.pairingId, "inbox")
        assertEquals(listOf(
            "GET /api/messaging/platforms?profile=inbox",
            "PUT /api/messaging/platforms/chi%2Frp?profile=inbox",
            "POST /api/messaging/platforms/chirp/test",
            "GET /api/pairing",
            "POST /api/pairing/approve",
            "POST /api/pairing/revoke",
            "POST /api/messaging/telegram/onboarding/start?profile=inbox",
            "GET /api/messaging/telegram/onboarding/p%201?profile=inbox",
            "POST /api/messaging/telegram/onboarding/p%201/apply?profile=inbox",
            "DELETE /api/messaging/telegram/onboarding/p%201?profile=inbox",
        ), rest.log.map { it.line })
        assertEquals(json("""{"enabled":false}"""), rest.log[1].body)
        assertNull(rest.log[2].body)
        assertEquals(listOf("platform", "profile", "request_id"), keys(rest.log[4].body))
        assertEquals(listOf("platform", "profile", "user_id"), keys(rest.log[5].body))
        assertEquals(json("{}"), rest.log[6].body)
        assertEquals(json("""{"allowed_user_ids":["42"],"profile":"inbox"}"""), rest.log[8].body)
    }

    @Test fun aKeyValueNeverRidesInTheUrl() = runBlocking {
        val rest = FakeRest { json("""{"ok":true}""") }
        val secret = "chp-live-SECRET-value-123"
        MessagingApi(rest).update("chirp", MessagingBodies.env("CHIRP_BOT_TOKEN", secret), "inbox")
        val sent = rest.log.single()
        assertFalse(sent.line.contains(secret))
        assertEquals(json("""{"env":{"CHIRP_BOT_TOKEN":"$secret"}}"""), sent.body)
    }

    @Test fun updateResultWords() {
        assertTrue(MessagingUpdateResult.from(json("""{"hot_served":true}""")).appliedLive)
        assertFalse(MessagingUpdateResult.from(json("""{"hot_served":true,"live":{"applied":false,"detail":" bot token changed "}}""")).appliedLive)
        assertEquals("bot token changed", MessagingUpdateResult.from(json("""{"live":{"applied":false,"detail":" bot token changed "}}""")).restartDetail)
        assertTrue(MessagingUpdateResult.from(json("""{"live":{"applied":false,"state":"not_configured"}}""")).needsCredentials)
    }

    // Messaging decoders

    @Test fun platformsDecodeLeniently() {
        val rows = MessagingPlatform.list(json("""
        {"platforms":[
          {"id":"chirp","name":"Chirp","enabled":true,"configured":true,"gateway_running":true,"state":"connected",
           "env_vars":[{"key":"A","prompt":"Token","is_password":true,"is_set":true,"redacted_value":"abc…wxyz","required":true,"url":"https://example.com"},
                       {"key":"A"},{"prompt":"no key"},null,7,{"key":"B","advanced":true}]},
          {"id":"chirp","name":"A repeat"},
          {"name":"no id"}, null, "text", 12, [],
          {"id":77,"name":null,"enabled":"yes","env_vars":"none","docs_url":17,"error_message":null},
          {"id":"   "}
        ]}
        """))
        assertEquals(listOf("chirp", "77"), rows.map { it.id })
        assertEquals(listOf("A", "B"), rows[0].envVars.map { it.key })
        assertEquals(listOf("A"), rows[0].keys.map { it.key }); assertEquals(listOf("B"), rows[0].advancedKeys.map { it.key })
        assertTrue(rows[0].envVars[0].isPassword && rows[0].envVars[0].isSet && rows[0].envVars[0].url == "https://example.com")
        assertTrue(rows[1].name == "77" && !rows[1].enabled && rows[1].envVars.isEmpty() && rows[1].guide == null)
        assertEquals("Needs setup", rows[1].status.text)
        for (bad in listOf("{}", "[]", "null", "7", "\"x\"", """{"platforms":{}}""", """{"platforms":null}""")) assertTrue(bad, MessagingPlatform.list(json(bad)).isEmpty())
    }

    @Test fun anUnreadableListIsAnErrorNotAnEmptyPage() = runBlocking {
        try { MessagingApi(FakeRest { json("""{"oops":true}""") }).platforms(null); fail("no error") } catch (_: UnreadableAnswer) { }
    }

    @Test fun setupGuideIsOnlyAWebLink() {
        fun guide(u: String?) = MessagingPlatform("x", docsUrl = u).guide
        assertTrue(guide("https://example.com/docs") != null && guide("http://example.com/docs") != null)
        assertNull(guide("javascript:alert(1)")); assertNull(guide("file:///etc/passwd")); assertNull(guide("")); assertNull(guide(null))
    }

    @Test fun listOrderPutsProblemsFirst() {
        val list = listOf(
            MessagingPlatform("b", "Bravo", configured = true, enabled = false),
            MessagingPlatform("a", "Alpha", configured = true, enabled = true, gatewayRunning = true, state = "connected"),
            MessagingPlatform("c", "Charlie", configured = true, enabled = true, gatewayRunning = true, state = "fatal", errorMessage = "Bad"),
            MessagingPlatform("d", "Delta"),
        )
        assertEquals(listOf("c", "d", "a", "b"), MessagingPlatform.sorted(list).map { it.id })
        assertEquals(listOf("a"), MessagingPlatform.sorted(list, "alp").map { it.id })
    }

    @Test fun pairingDecodesLeniently() {
        val p = MessagingPairing.from(json("""
        {"pending":[{"platform":"Chirp","user_id":2001,"user_name":"Ada","request_id":"r1","age_minutes":"12"},
                    {"platform":"chirp","user_id":"2001","request_id":"r1-again"},
                    {"platform":"chirp","user_id":"2002"},
                    {"platform":"","user_id":"x","request_id":"r"}, {"user_id":"y"}, null, 4,
                    {"platform":"pigeon","user_id":"9","request_id":"r9","age_minutes":null}],
         "approved":[{"platform":"chirp","user_id":"1001","user_name":""},{"platform":"chirp","user_id":"1001"},"x"]}
        """))
        assertEquals(listOf("chirp:2001", "pigeon:9"), p.pending.map { it.id })
        assertEquals("12 min ago", p.pending[0].age); assertEquals("Ada", p.pending[0].name)
        assertEquals(listOf("chirp:1001"), p.approved.map { it.id }); assertEquals("1001", p.approved[0].name)
        assertEquals(1, p.pending("CHIRP").size); assertTrue(p.approved("pigeon").isEmpty())
        for (bad in listOf("{}", "[]", "null", """{"pending":7,"approved":{}}""")) {
            val e = MessagingPairing.from(json(bad)); assertTrue(e.pending.isEmpty() && e.approved.isEmpty())
        }
    }

    @Test fun telegramShapesDecodeLeniently() {
        assertNull(TelegramSetupStart.from(json("{}")))
        assertNull(TelegramSetupStart.from(json("""{"pairing_id":"p"}""")))
        val start = TelegramSetupStart.from(json("""{"pairing_id":12,"qr_payload":"https://t.me/x","expires_at":"2026-10-14T00:35:03+00:00"}"""))!!
        assertEquals("12", start.pairingId); assertEquals("https://t.me/x", start.deepLink); assertTrue(start.openUrl != null)
        assertEquals(1_791_938_103.0, start.expiresAt!!, 0.001)
        assertNull(TelegramSetupStart("p", "javascript:alert(1)", "x").openUrl)
        assertTrue(TelegramSetupStart("p", "tg://resolve?domain=x", "x").openUrl != null)
        assertEquals(TelegramSetupStatus.Waiting, TelegramSetupStatus.from(json("""{"status":"waiting"}""")))
        assertEquals(TelegramSetupStatus.Waiting, TelegramSetupStatus.from(json("{}")))
        assertEquals(TelegramSetupStatus.Ready("demo_bot", "42"), TelegramSetupStatus.from(json("""{"status":"ready","bot_username":"demo_bot","owner_user_id":42}""")))
        assertEquals(TelegramSetupStatus.Ready(null, null), TelegramSetupStatus.from(json("""{"status":"ready","owner_user_id":"not a number"}""")))
        assertEquals(TelegramSetupApplied(needsRestart = true), TelegramSetupApplied.from(json("""{"needs_restart":true}""")))
        assertEquals(TelegramSetupApplied(), TelegramSetupApplied.from(json("null")))
        assertEquals(MessagingTestResult(true, "Chirp is connected."), MessagingTestResult.from(json("""{"ok":true,"message":"Chirp is connected."}""")))
        assertFalse(MessagingTestResult.from(json("null")).ok); assertTrue(MessagingTestResult.from(json("null")).message.isNotEmpty())
    }

    @Test fun datesParse() {
        val expected = 1_791_938_103.0
        assertEquals(expected, MessagingDates.parse("2026-10-14T00:35:03Z")!!, 0.001)
        assertEquals(expected, MessagingDates.parse("2026-10-14T00:35:03+00:00")!!, 0.001)
        assertEquals(expected, MessagingDates.parse("2026-10-14T00:35:03")!!, 0.001)
        assertEquals(expected + 0.25, MessagingDates.parse("2026-10-14T00:35:03.250Z")!!, 0.001)
        assertEquals(expected, MessagingDates.parse(json("1791938103"))!!, 0.001)
        assertEquals(expected, MessagingDates.parse(json("\"1791938103\""))!!, 0.001)
        assertNull(MessagingDates.parse("soon")); assertNull(MessagingDates.parse(null as JsonElement?)); assertNull(MessagingDates.parse(json("null")))
    }

    @Test fun userIds() {
        assertEquals(listOf("42"), TelegramSetup.userIds("42"))
        assertEquals(listOf("42", "43"), TelegramSetup.userIds(" 42, 43 42\n"))
        assertNull(TelegramSetup.userIds("")); assertNull(TelegramSetup.userIds("42, me")); assertNull(TelegramSetup.userIds("-42"))
        assertNull(TelegramSetup.userIds("٤٢"))
        assertEquals("1:05", TelegramSetup.remaining(165.0, 100.0)); assertEquals("0:00", TelegramSetup.remaining(1.0, 100.0))
    }

    // Telegram onboarding state machine

    private class Script {
        val statuses = ArrayDeque<Result<TelegramSetupStatus>>()
        val applied = mutableListOf<Pair<String, List<String>>>()
        val cancelled = mutableListOf<String>()
        var starts = 0
        var applyError: Exception? = null
        var expiresAt: Double? = 1e12
        val calls = TelegramSetup.Calls(
            start = { starts++; TelegramSetupStart("pair-$starts", "https://t.me/x", "https://t.me/x", expiresAt = expiresAt) },
            status = { statuses.removeFirstOrNull()?.getOrThrow() ?: TelegramSetupStatus.Waiting },
            apply = { id, allowed -> applied += id to allowed; applyError?.let { throw it }; TelegramSetupApplied("demo_bot", needsRestart = true) },
            cancel = { cancelled += it },
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun telegramHappyPath() {
        val scope = TestScope(StandardTestDispatcher())
        val s = Script()
        s.statuses += Result.success(TelegramSetupStatus.Waiting)
        s.statuses += Result.success(TelegramSetupStatus.Ready("demo_bot", "42"))
        val t = TelegramSetup(scope, s.calls)
        t.begin(); scope.runCurrent()
        assertTrue(t.phase.value is TelegramSetup.Phase.Waiting)
        scope.advanceTimeBy(2_100); scope.runCurrent()
        val ready = t.phase.value as TelegramSetup.Phase.Ready
        assertEquals("42", ready.owner)
        t.finish(""); scope.advanceUntilIdle()
        assertEquals(listOf("pair-1" to listOf("42")), s.applied)
        assertTrue((t.phase.value as TelegramSetup.Phase.Applied).result.needsRestart)
        t.close(); scope.advanceUntilIdle()
        assertTrue("an applied pairing is not cancelled", s.cancelled.isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun telegramNeedsAnIdWhenTelegramGaveNone() {
        val scope = TestScope(StandardTestDispatcher())
        val s = Script()
        s.statuses += Result.success(TelegramSetupStatus.Ready(null, null))
        val t = TelegramSetup(scope, s.calls)
        t.begin(); scope.runCurrent()
        t.finish("  "); scope.runCurrent()
        assertEquals("Add at least one Telegram user ID.", t.notice.value)
        assertTrue(s.applied.isEmpty())
        t.finish("42, 43"); scope.advanceUntilIdle()
        assertEquals(listOf("42", "43"), s.applied.single().second)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun telegramGoneLinkExpiresAndCloseCancelsAHeldPairing() {
        val scope = TestScope(StandardTestDispatcher())
        val s = Script()
        s.statuses += Result.failure(http(410, "gone"))
        val t = TelegramSetup(scope, s.calls)
        t.begin(); scope.runCurrent()
        assertEquals(TelegramSetup.Phase.Expired, t.phase.value)
        assertTrue("a 410 pairing is already gone", s.cancelled.isEmpty())

        val t2 = TelegramSetup(scope, s.calls)
        t2.begin(); scope.runCurrent()
        assertTrue(t2.phase.value is TelegramSetup.Phase.Waiting)
        t2.close(); scope.advanceUntilIdle()
        assertEquals(listOf("pair-2"), s.cancelled)
        assertEquals(TelegramSetup.Phase.Idle, t2.phase.value)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun telegramPastItsExpiryCancelsAndExpires() {
        val scope = TestScope(StandardTestDispatcher())
        val s = Script().apply { expiresAt = 100.0 }
        val t = TelegramSetup(scope, s.calls, now = { 200.0 })
        t.begin(); scope.advanceUntilIdle()
        assertEquals(TelegramSetup.Phase.Expired, t.phase.value)
        assertEquals(listOf("pair-1"), s.cancelled)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun telegramFinishFailureGoesBackToReady() {
        val scope = TestScope(StandardTestDispatcher())
        val s = Script().apply { applyError = http(500, "Telegram refused.") }
        s.statuses += Result.success(TelegramSetupStatus.Ready("demo_bot", "42"))
        val t = TelegramSetup(scope, s.calls)
        t.begin(); scope.runCurrent()
        t.finish(""); scope.advanceUntilIdle()
        assertTrue(t.phase.value is TelegramSetup.Phase.Ready)
        assertEquals("Telegram refused.", t.notice.value)
    }

    // Gateway restart

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun restartPostsThenPollsTheActionStatus() {
        val scope = TestScope(StandardTestDispatcher())
        var reads = 0
        val rest = FakeRest { c ->
            when {
                c.path == "/api/gateway/restart" -> json("""{"ok":true,"name":"gateway-restart"}""")
                else -> { reads++; if (reads == 1) throw GatewayError("unreachable") else json("""{"running":${reads < 3},"exit_code":${if (reads < 3) "null" else "0"},"lines":["done"]}""") }
            }
        }
        val phases = mutableListOf<GatewayRestart.Phase>()
        scope.launchRestart(rest, "inbox", phases)
        scope.advanceUntilIdle()
        assertEquals(GatewayRestart.Phase.Finished(true, "done"), phases.last())
        assertEquals("POST /api/gateway/restart?profile=inbox", rest.log[0].line)
        assertEquals("GET /api/actions/gateway-restart/status?lines=200", rest.log[1].line)
        assertEquals("Gateway Restarted", GatewayRestart.words(phases.last())!!.text)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun restartWithoutAStatusRouteIsUntracked() {
        val scope = TestScope(StandardTestDispatcher())
        val rest = FakeRest { c -> if (c.method == "POST") json("{}") else throw http(404, null) }
        val phases = mutableListOf<GatewayRestart.Phase>()
        scope.launchRestart(rest, null, phases)
        scope.advanceUntilIdle()
        assertEquals(GatewayRestart.Phase.Untracked, phases.last())
        assertEquals("POST /api/gateway/restart", rest.log[0].line)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun restartRefusedSaysWhy() {
        val scope = TestScope(StandardTestDispatcher())
        val rest = FakeRest { json("""{"ok":false,"message":"No service manager."}""") }
        val phases = mutableListOf<GatewayRestart.Phase>()
        scope.launchRestart(rest, null, phases)
        scope.advanceUntilIdle()
        assertEquals(GatewayRestart.Phase.Failed("No service manager."), phases.last())
    }

    private fun TestScope.launchRestart(rest: MoreRest, profile: String?, into: MutableList<GatewayRestart.Phase>) {
        launch { GatewayRestart.run(rest, profile) { into += it } }
    }

    // Webhooks form

    @Test fun onlyANameSendsTheThreeKeysTheWebAlwaysSends() {
        val form = WebhookForm(name = "  github-push  ")
        assertEquals(json("""{"name":"github-push","deliver":"log","deliver_only":false}"""), form.payload)
        assertTrue(form.canCreate)
    }

    @Test fun absentKeysAreNotSent() {
        val form = WebhookForm(name = "hook", description = "   ", events = " , ,", skills = "", prompt = "\n", deliverChatId = "123")
        assertEquals(listOf("deliver", "deliver_only", "name"), keys(form.payload))
    }

    @Test fun aFullFormSendsEveryKey() {
        val form = WebhookForm("github-push", " Runs the checks ", "push, pull_request ,, release\nissue", " release-checks,triage ", "telegram", " -1001234 ", true, " Summarise it. ")
        assertEquals(json("""{"name":"github-push","description":"Runs the checks","events":["push","pull_request","release","issue"],
            "skills":["release-checks","triage"],"deliver":"telegram","deliver_chat_id":"-1001234","deliver_only":true,"prompt":"Summarise it."}"""), form.payload)
    }

    @Test fun splittingLists() {
        assertEquals(emptyList<String>(), WebhookForm.list(""))
        assertEquals(listOf("a", "b", "c"), WebhookForm.list(" a ,b,, c ,"))
        assertEquals(listOf("push"), WebhookForm.list("push"))
        assertEquals(emptyList<String>(), WebhookForm.list(",,,"))
    }

    @Test fun payloadOnlyNeedsARealTarget() {
        var form = WebhookForm(name = "hook", deliverOnly = true)
        assertFalse(form.canDeliverOnly)
        assertEquals(json("false"), form.payload["deliver_only"])
        form = form.copy(deliver = "email")
        assertTrue(form.canDeliverOnly); assertEquals(json("true"), form.payload["deliver_only"])
        assertNull(form.copy(deliverChatId = "9").payload["deliver_chat_id"])
    }

    @Test fun nameRule() {
        fun valid(n: String) = WebhookForm(name = n).canCreate
        assertTrue(valid("github-push") && valid("a") && valid("9_lives") && valid("  GitHub Push  "))
        for (bad in listOf("", "   ", "-leading", "_x", "naïve", "a/b", "a.b")) assertFalse(bad, valid(bad))
        assertEquals("github-push", WebhookForm(name = " GitHub Push ").normalizedName)
    }

    @Test fun deliverLabels() {
        assertEquals(listOf("log", "telegram", "discord", "slack", "email", "github_comment"), WebhookDeliver.options)
        assertEquals(listOf("Log Only", "Telegram", "Discord", "Slack", "Email", "GitHub Comment"), WebhookDeliver.options.map(WebhookDeliver::label))
        assertEquals("matrix", WebhookDeliver.label("matrix")); assertEquals("Log Only", WebhookDeliver.label(""))
        assertEquals(listOf("telegram", "discord", "slack"), WebhookDeliver.options.filter(WebhookDeliver::isChat))
    }

    @Test fun rowWords() {
        assertEquals("All Events → Log Only", WebhookRoute("a").summary)
        assertEquals("push, pull_request → GitHub Comment", WebhookRoute("a", events = listOf("push", "pull_request"), deliver = "github_comment").summary)
        assertEquals("push to GitHub Comment", WebhookRoute("a", events = listOf("push"), deliver = "github_comment").spokenSummary)
        assertTrue(WebhookRoute("github-push", "Release checks", listOf("push"), deliver = "telegram").matches("TELE"))
        assertTrue(WebhookRoute("github-push").matches("  ")); assertFalse(WebhookRoute("github-push").matches("slack"))
        assertEquals("Couldn’t turn “a” on", WebhookWords.toggleFailure("a", true))
        assertEquals("Couldn’t turn “a” off", WebhookWords.toggleFailure("a", false))
    }

    @Test fun createFailureWords() {
        assertEquals("A webhook with that name already exists.", WebhookWords.createFailure(http(409, "Subscription changed.")))
        assertEquals("Invalid name.", WebhookWords.createFailure(http(400, "Invalid name.")))
        assertEquals("The gateway couldn’t do that.", WebhookWords.createFailure(http(500, null)))
    }

    // Webhooks wire

    @Test fun theListDecodesLeniently() {
        val a = WebhooksAnswer.from(json("""
        {"enabled":true,"base_url":"http://127.0.0.1:1","subscriptions":[
          {"name":"github-push","description":"d","events":["push",7,null,""," pr "],"skills":"none","deliver":"telegram",
           "deliver_only":true,"prompt":"p","enabled":false,"secret_set":true,"url":"http://127.0.0.1:1/webhooks/github-push",
           "created_at":"2026-10-01T08:30:00Z"},
          {"name":"github-push","description":"a repeat"},
          {"name":"bare"}, {"description":"no name"}, null, 3, "x", [], {"name":""}, {"name":42,"enabled":"no","deliver":null,"created_at":"never"}
        ]}
        """))!!
        assertTrue(a.enabled); assertEquals("http://127.0.0.1:1", a.baseUrl)
        assertEquals(listOf("github-push", "bare", "42"), a.subscriptions.map { it.name })
        val first = a.subscriptions[0]
        assertEquals(listOf("push", "7", "pr"), first.events)
        assertTrue(first.skills.isEmpty() && first.deliverOnly && !first.enabled && first.secretSet)
        assertEquals(1_790_843_400.0, first.createdAt!!, 0.001)
        assertTrue(a.subscriptions[1].enabled && a.subscriptions[1].deliver == "log" && a.subscriptions[1].createdAt == null)
        assertTrue(a.subscriptions[2].enabled && a.subscriptions[2].deliver == "log")
        assertTrue(WebhooksAnswer.from(json("""{"enabled":false}"""))!!.subscriptions.isEmpty())
        assertFalse(WebhooksAnswer.from(json("""{"subscriptions":{}}"""))!!.enabled)
        for (bad in listOf("{}", "[]", "null", "7", "\"x\"", """{"other":1}""")) assertNull(bad, WebhooksAnswer.from(json(bad)))
    }

    @Test fun enableAnswer() {
        assertTrue(WebhookEnableResult.from(json("""{"ok":true,"needs_restart":true,"restart_started":false}""")).showsRestartNotice)
        assertFalse(WebhookEnableResult.from(json("""{"needs_restart":false,"restart_started":true}""")).showsRestartNotice)
        assertFalse(WebhookEnableResult.from(json("""{"needs_restart":true,"restart_started":true}""")).showsRestartNotice)
        assertFalse(WebhookEnableResult.from(json("null")).showsRestartNotice)
        assertEquals("no service", WebhookEnableResult.from(json("""{"needs_restart":true,"restart_error":"no service"}""")).restartError)
    }

    @Test fun webhookCallsGoWhereTheSpecSays() = runBlocking {
        val rest = FakeRest { c ->
            when (c.method to c.path) {
                "GET" to "/api/webhooks" -> json("""{"enabled":true,"subscriptions":[]}""")
                "POST" to "/api/webhooks" -> json("""{"name":"github-push","url":"http://x/webhooks/github-push","secret":"s3cr3t-value"}""")
                else -> json("""{"ok":true,"needs_restart":true}""")
            }
        }
        val api = WebhooksApi(rest)
        api.list()
        assertTrue(api.enable().needsRestart)
        val created = api.create(WebhookForm(name = "github-push"))
        assertTrue(created.secret == "s3cr3t-value" && created.url.endsWith("/webhooks/github-push"))
        assertFalse("the secret never shows in a log line", created.toString().contains("s3cr3t"))
        api.setEnabled("git hub/push", false)
        api.delete("git hub/push")
        assertEquals(listOf("GET /api/webhooks", "POST /api/webhooks/enable", "POST /api/webhooks",
            "PUT /api/webhooks/git%20hub%2Fpush/enabled", "DELETE /api/webhooks/git%20hub%2Fpush"), rest.log.map { it.line })
        assertNull(rest.log[1].body)
        assertEquals(json("""{"name":"github-push","deliver":"log","deliver_only":false}"""), rest.log[2].body)
        assertEquals(json("""{"enabled":false}"""), rest.log[3].body)
        assertNull(rest.log[4].body)
    }

    @Test fun anUnreadableWebhooksAnswerIsAnError() = runBlocking {
        val rest = FakeRest { json("[1,2,3]") }
        try { WebhooksApi(rest).list(); fail("no error") } catch (_: UnreadableAnswer) { }
        try { WebhooksApi(rest).create(WebhookForm(name = "x")); fail("no error") } catch (_: UnreadableAnswer) { }
    }

}
