package net.sitekings.hermeshq.more

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Vectors from upstream `Tests/Pages/More/CommandCenterTests.swift` and the check/status decoding in
 * `Tests/Pages/More/HermesUpdateFlowTests.swift`.
 */
class CommandCenterTest {
    private val statusGolden = """
        {"version": "0.21.5", "release_date": "2026.10.01", "config_version": 17, "latest_config_version": 17, "can_update_hermes": true,
         "gateway_running": true, "gateway_state": "running", "gateway_pid": 4242, "gateway_updated_at": "2026-10-13T19:18:09-05:00",
         "gateway_exit_reason": null, "gateway_heartbeat_stale_s": null, "active_agents": 1, "active_sessions": 3,
         "hermes_home": "/home/hermes/.hermes", "overall": "degraded", "auth_required": true,
         "gateway_platforms": {"telegram": {"state": "connected", "updated_at": "2026-10-13T19:18:09-05:00"},
           "discord": {"state": "error", "updated_at": "2026-10-13T19:18:09-05:00", "error_message": "Login failed: the bot token was refused."},
           "slack": {"state": "disconnected", "updated_at": "2026-10-13T19:18:09-05:00"}}}
    """

    private val usageGolden = """
        {"daily": [{"input_tokens": 167271, "output_tokens": 17577, "cache_read_tokens": 55757, "reasoning_tokens": 3515, "estimated_cost": 0.7655,
                    "actual_cost": 0, "sessions": 3, "api_calls": 18, "day": "2026-10-07"},
                   {"input_tokens": 47826, "output_tokens": 7270, "cache_read_tokens": 15942, "reasoning_tokens": 1454, "estimated_cost": 0.2525,
                    "actual_cost": 0, "sessions": 2, "api_calls": 10, "day": "2026-10-08"},
                   {"input_tokens": 707895, "output_tokens": 76140, "cache_read_tokens": 235965, "reasoning_tokens": 15228, "estimated_cost": 3.2658,
                    "actual_cost": 0, "sessions": 15, "api_calls": 90, "day": "2026-10-09"}],
         "by_model": [{"model": "hermes-4", "input_tokens": 572055, "output_tokens": 62611, "estimated_cost": 2.6559, "sessions": 12, "api_calls": 73},
                      {"model": "claude-opus-5", "input_tokens": 249117, "output_tokens": 27266, "estimated_cost": 1.1566, "sessions": 5, "api_calls": 31}],
         "by_task": [], "period_days": 7,
         "totals": {"total_input": 922992, "total_output": 100987, "total_cache_read": 307664, "total_reasoning": 20197,
                    "total_estimated_cost": 4.2838, "total_actual_cost": 0, "total_sessions": 20, "total_api_calls": 118},
         "skills": {"summary": {"total_skill_loads": 6, "total_skill_edits": 0, "total_skill_actions": 6, "distinct_skills_used": 2},
                    "top_skills": [{"skill": "release-notes", "view_count": 3, "manage_count": 1, "total_count": 4, "percentage": 66.7, "last_used_at": 1791900000.5},
                                   {"skill": "inbox-triage", "view_count": 2, "manage_count": 0, "total_count": 2, "percentage": 33.3, "last_used_at": null}]},
         "tools": [{"tool": "terminal", "count": 120, "percentage": 60.0}]}
    """

    // MARK: status

    @Test fun decodesTheGatewaysStatus() {
        val status = GatewayStatusReport.from(json(statusGolden))
        assertEquals("Hermes 0.21.5", status.versionWords)
        assertEquals("Running", status.gatewayWords)
        assertEquals("3", status.sessionsWords)
        assertTrue(status.canUpdateHermes)
        assertEquals(listOf("Discord", "Slack", "Telegram"), status.platforms.map { it.name })
        assertEquals(listOf("Error", "Disconnected", "Connected"), status.platforms.map { it.words })
        assertEquals("Login failed: the bot token was refused.", status.platforms[0].errorMessage)
        assertTrue(status.platforms[0].isDown); assertFalse(status.platforms[0].isUp)
        assertTrue(status.platforms[2].isUp)
    }

    @Test fun aTrimmedOldGatewayStillReads() {
        val status = GatewayStatusReport.from(json("""{"version": "0.19.0", "gateway_running": false, "active_sessions": "2"}"""))
        assertEquals("Hermes 0.19.0", status.versionWords)
        assertEquals("Stopped", status.gatewayWords)
        assertEquals("2", status.sessionsWords)
        assertTrue(status.platforms.isEmpty())
        assertTrue(status.canUpdateHermes)
    }

    @Test fun badStatusNeverCrashes() {
        for (text in listOf("{}", "[]", "null", "7", "\"text\"", """{"version": null, "gateway_running": "yes", "active_sessions": {}, "gateway_platforms": []}""",
            """{"version": 21, "gateway_platforms": {"": {"state": "x"}, "sms": "connected", "api_server": {"state": 3}, "x": null}}""")) {
            val status = GatewayStatusReport.from(json(text))
            assertEquals(text, "—", status.gatewayWords)
            assertEquals(text, "—", status.sessionsWords)
            if (text.contains("sms")) {
                assertEquals("Hermes 21", status.versionWords)
                assertEquals(listOf("API Server", "SMS", "X"), status.platforms.map { it.name })
                assertEquals(listOf("3", "Connected", "—"), status.platforms.map { it.words })
            } else {
                assertEquals(text, "—", status.versionWords)
                assertTrue(text, status.platforms.isEmpty())
            }
        }
    }

    @Test fun platformNamesAndStates() {
        assertEquals("WhatsApp", GatewayStatusReport.platformName("whatsapp"))
        assertEquals("Home Assistant", GatewayStatusReport.platformName("home_assistant"))
        assertEquals("Matrix", GatewayStatusReport.platformName("matrix"))
        assertEquals("Connecting…", GatewayStatusReport.stateWords("retrying"))
        assertEquals("Rate limited", GatewayStatusReport.stateWords("rate_limited"))
        assertEquals("—", GatewayStatusReport.stateWords(""))
    }

    // MARK: update check

    @Test fun updateCheckWords() {
        val behind3 = HermesUpdateCheck.from(json("""{"install_method":"git","current_version":"0.21.5","behind":3,"update_available":true,"can_apply":true,"update_command":"hermes update","message":null,"commits":[{"sha":"abc1230","summary":"x","author":"y","at":1}]}"""))
        assertEquals("3 Updates Available", behind3.words)
        assertTrue(behind3.canUpdateNow)
        assertEquals("1 Update Available", HermesUpdateCheck.from(json("""{"behind":1,"update_available":true,"can_apply":true}""")).words)
        val current = HermesUpdateCheck.from(json("""{"behind":0,"update_available":false,"can_apply":true,"message":"You're on the latest version."}"""))
        assertEquals("Up to Date", current.words)
        assertFalse(current.canUpdateNow)
        assertEquals("Update Available", HermesUpdateCheck.from(json("""{"behind":-1,"update_available":true,"can_apply":true}""")).words)
        val unknown = HermesUpdateCheck.from(json("""{"behind":null,"update_available":false,"can_apply":true,"message":"Couldn't reach the update source — try again later."}"""))
        assertEquals("Couldn’t Check", unknown.words)
        assertFalse(unknown.canUpdateNow)
        assertTrue(unknown.couldNotCheck)
        assertFalse(current.couldNotCheck)
        assertFalse(behind3.couldNotCheck)
        val docker = HermesUpdateCheck.from(json("""{"install_method":"docker","behind":"2","update_available":true,"can_apply":false,"message":"Pull the new image."}"""))
        assertEquals("2 Updates Available", docker.words)
        assertFalse(docker.canUpdateNow)
        assertEquals("Pull the new image.", docker.message)
        for (bad in listOf("{}", "[]", "null", """{"behind":{},"can_apply":"yes","message":""}""")) {
            val check = HermesUpdateCheck.from(json(bad))
            assertEquals(bad, "Couldn’t Check", check.words)
            assertFalse(check.canUpdateNow)
            assertTrue(check.couldNotCheck)
            assertNull(check.message)
        }
    }

    @Test fun decodesTheCheckWithCommits() {
        val check = HermesUpdateCheck.from(json("""
            {"install_method": "git", "current_version": "0.22.5", "behind": 3, "update_available": true, "can_apply": true,
             "update_command": "hermes update", "channel": "stable", "source_version": "0.23.0", "held": null,
             "commits": [{"sha": "2bd378e", "summary": "Gateways drain first", "author": "teknium", "at": 1762300000}]}
        """))
        assertEquals("0.22.5", check.currentVersion)
        assertEquals("0.23.0", check.sourceVersion)
        assertEquals(3, check.behind)
        assertTrue(check.updateAvailable)
    }

    @Test fun anOlderCheckStillDecodes() {
        val check = HermesUpdateCheck.from(json("""{"behind": 0, "update_available": false, "current_version": ""}"""))
        assertNull(check.currentVersion)
        assertFalse(check.updateAvailable)
    }

    // MARK: usage

    @Test fun decodesTheGatewaysUsage() {
        val usage = UsageReport.from(json(usageGolden), 30)!!
        assertEquals(7, usage.days)
        assertEquals(1_023_979L, usage.tokens)
        assertEquals(20L, usage.sessions)
        assertEquals("$4.28", UsageFormat.cost(usage.cost))
        assertEquals(listOf("2026-10-07", "2026-10-08", "2026-10-09").map(LocalDate::parse), usage.daily.map { it.day })
        assertEquals(listOf(184_848L, 55_096L, 784_035L), usage.daily.map { it.tokens })
        assertEquals(listOf("hermes-4", "claude-opus-5"), usage.models.map { it.name })
        assertEquals(634_666L, usage.models[0].tokens)
        assertEquals(listOf("release-notes" to 4L, "inbox-triage" to 2L), usage.skills)
        assertFalse(usage.isEmpty)
    }

    @Test fun aTrimmedOldUsageStillReads() {
        val usage = UsageReport.from(json("""
            {"daily": [{"day": "2026-10-09", "input_tokens": "1200", "output_tokens": 300, "sessions": 1}, {"sessions": 1},
                       {"day": "2026-10-09", "input_tokens": 9}, {"day": "soon"}, "x", null],
             "by_model": [{"model": "hermes-4", "input_tokens": null, "output_tokens": "1200"}, {"sessions": 2}, {"model": "hermes-4"}, 4],
             "totals": {"total_input": "1200", "total_output": null, "total_sessions": "1"}}
        """), 30)!!
        assertEquals(30, usage.days)
        assertEquals(1200L, usage.tokens)
        assertEquals(1L, usage.sessions)
        assertEquals("—", UsageFormat.cost(usage.cost))
        assertEquals(listOf(1500L), usage.daily.map { it.tokens })
        assertEquals(listOf("hermes-4"), usage.models.map { it.name })
        assertEquals(1200L, usage.models[0].tokens)
        assertNull(usage.models[0].cost)
        assertTrue(usage.skills.isEmpty())
    }

    @Test fun nobodyUsedItYet() {
        val usage = UsageReport.from(json("""
            {"daily": [], "by_model": [], "period_days": 90, "skills": {"summary": {}, "top_skills": []},
             "totals": {"total_input": null, "total_output": null, "total_estimated_cost": 0, "total_sessions": 0, "total_api_calls": null}}
        """), 90)!!
        assertTrue(usage.isEmpty)
        assertNull(usage.tokens)
    }

    @Test fun badUsageNeverCrashes() {
        for (text in listOf("{}", """{"daily": {}, "by_model": "x", "totals": [], "skills": 4}""",
            """{"daily": [[1]], "totals": {"total_input": {}, "total_estimated_cost": "abc"}, "skills": {"top_skills": [{"skill": ""}]}}""")) {
            val usage = UsageReport.from(json(text), 7)!!
            assertTrue(text, usage.isEmpty)
            assertEquals(7, usage.days)
            assertTrue(usage.daily.isEmpty() && usage.models.isEmpty() && usage.skills.isEmpty())
        }
    }

    @Test fun numbersInWords() {
        assertEquals("0", UsageFormat.compact(0))
        assertEquals("950", UsageFormat.compact(950))
        assertEquals("1K", UsageFormat.compact(1000))
        assertEquals("12.3K", UsageFormat.compact(12_340))
        assertEquals("1000K", UsageFormat.compact(999_949))
        assertEquals("1M", UsageFormat.compact(999_950))
        assertEquals("1.2M", UsageFormat.compact(1_234_567))
        assertEquals("185K", UsageFormat.compact(184_848))
        assertEquals("2.5B", UsageFormat.compact(2_500_000_000))
        assertEquals("$12.35", UsageFormat.cost(12.3456))
        assertEquals("<$0.01", UsageFormat.cost(0.004))
        assertEquals("$0.00", UsageFormat.cost(0.0))
        assertEquals("—", UsageFormat.cost(Double.NaN))
        assertEquals("—", UsageFormat.cost(null))
        assertEquals("$12.3K", UsageFormat.cost(12_345.6))
        assertEquals("1 session", UsageFormat.sessions(1))
        assertEquals("—", UsageFormat.sessions(null))
    }

    // MARK: actions

    @Test fun actionStatusIsLenient() {
        val running = ActionStatus.from(json("""{"name":"doctor","running":true,"exit_code":null,"pid":5,"lines":["a",1,null,"b"]}"""))
        assertEquals(ActionStatus(true, null, listOf("a", "1", "b")), running)
        val done = ActionStatus.from(json("""{"exit_code":"1","lines":["oops",""," "]}"""))
        assertFalse(done.running); assertEquals(1, done.exitCode); assertEquals("oops", done.lastLine)
        val empty = ActionStatus.from(json("[]"))
        assertTrue(empty.running); assertTrue(empty.lines.isEmpty())
    }

    @Test fun theStatusCarriesItsLines() {
        val status = ActionStatus.from(json("""
            {"name": "hermes-update", "running": false, "exit_code": 0, "lines": ["✓ Update complete! (v0.22.5 → v0.23.0)"],
             "receipt": {"outcome": "success", "post_version": "0.23.0"}}
        """))
        assertFalse(status.running); assertEquals(0, status.exitCode)
        assertEquals("✓ Update complete! (v0.22.5 → v0.23.0)", status.lastLine)
    }

    @Test fun actionsPostWhatTheGatewayExpects() {
        val ops = listOf(MaintenanceAction.DOCTOR, MaintenanceAction.AUDIT, MaintenanceAction.BACKUP)
        assertEquals(listOf("doctor", "security-audit", "backup"), ops.map { it.actionName })
        assertEquals(listOf("/api/ops/doctor", "/api/ops/security-audit", "/api/ops/backup"), ops.map { it.path })
        assertEquals(listOf(true, false, true), ops.map { it.sendsBody })
        assertEquals(listOf("Run Doctor", "Security Audit", "Create Backup"), ops.map { it.title })
    }
}
