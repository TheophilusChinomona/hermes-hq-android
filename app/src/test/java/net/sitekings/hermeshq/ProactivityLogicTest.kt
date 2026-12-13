package net.sitekings.hermeshq

import kotlinx.serialization.json.JsonObject
import net.sitekings.hermeshq.net.HermesJson
import net.sitekings.hermeshq.settings.ProLogic
import net.sitekings.hermeshq.settings.ProPace
import net.sitekings.hermeshq.settings.ProSchedule
import net.sitekings.hermeshq.settings.ProStatus
import net.sitekings.hermeshq.settings.ProTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ProactivityLogicTest {
    private val now = Instant.parse("2026-12-12T10:00:00Z")

    private fun status(json: String): ProStatus = ProStatus.decode(HermesJson.parseToJsonElement(json) as JsonObject)

    @Test fun versionsCompareLikeSemver() {
        assertTrue(ProLogic.needsUpdate("0.6.0-beta.5"))
        assertFalse(ProLogic.needsUpdate("0.6.0-beta.6"))
        assertFalse(ProLogic.needsUpdate("0.6.0"))
        assertFalse(ProLogic.needsUpdate("dev-build"))
        assertTrue(ProLogic.supports("0.8.0-beta.1", ProLogic.PAUSE_VERSION))
        assertFalse(ProLogic.supports("0.7.9", ProLogic.PAUSE_VERSION))
        assertEquals(1, ProLogic.compareVersions("0.8.0", "0.8.0-beta.9"))
        assertEquals(-1, ProLogic.compareVersions("0.8.0-beta.2", "0.8.0-beta.10"))
    }

    @Test fun clockWordsAreTwelveHour() {
        assertEquals("8:00 AM", ProLogic.clockWords("08:00", false))
        assertEquals("12:30 PM", ProLogic.clockWords("12:30", false))
        assertEquals("12:00 AM", ProLogic.clockWords("00:00", false))
        assertEquals("22:00", ProLogic.clockWords("22:00", true))
        assertTrue("08:15" in ProLogic.halfHours("08:15"))
        assertEquals(48, ProLogic.halfHours().size)
    }

    @Test fun quietWindowWrapsMidnight() {
        assertTrue(ProLogic.isInQuietHours("23:00", "22:00", "08:00"))
        assertTrue(ProLogic.isInQuietHours("07:59", "22:00", "08:00"))
        assertFalse(ProLogic.isInQuietHours("08:00", "22:00", "08:00"))
        assertFalse(ProLogic.isInQuietHours("12:00", "22:00", "08:00"))
        assertTrue(ProLogic.isInQuietHours("13:00", "12:00", "14:00"))
        assertFalse(ProLogic.isInQuietHours("13:00", "08:00", "08:00"))
    }

    @Test fun decodeUsesDefaultsAndFallbacks() {
        val s = status("""{"version":"0.8.0-beta.2","settings":{"brief_hour":7,"daily_brief_enabled":false},"budgets":{"offers_limit_24h":4},"next_checkin":null}""")
        assertEquals("07:00", s.checkinTime)
        assertFalse(s.morningCheckin)
        assertEquals(4, s.messagesLimit)
        assertTrue(s.hasNextCheckinField)
        assertEquals("prep", s.autonomyMode)
        assertEquals("chat", s.findsGoTo)
        val old = status("{}")
        assertEquals("0.1.0-beta.1", old.version)
        assertFalse(old.hasNextCheckinField)
        assertEquals(1, old.messagesLimit)
    }

    @Test fun datesParseInEveryShape() {
        assertEquals(Instant.parse("2026-11-28T14:00:00Z"), ProLogic.parseInstant("2026-11-28T08:00:00-06:00"))
        assertEquals(Instant.parse("2026-11-28T14:00:00Z"), ProLogic.parseInstant("2026-11-28T08:00-06:00"))
        assertEquals(Instant.parse("2026-11-28T08:00:00Z"), ProLogic.parseInstant("2026-11-28T08:00:00.123456+00:00").let { it?.truncatedTo(java.time.temporal.ChronoUnit.SECONDS) })
        assertEquals(Instant.parse("2026-11-28T06:00:00Z"), ProLogic.parseInstant("2026-11-28T08:00:00+0200"))
        assertNull(ProLogic.parseInstant("tomorrow"))
        assertEquals(-21600, ProLogic.offsetSeconds("2026-11-28T08:00:00-06:00"))
        assertEquals(0, ProLogic.offsetSeconds("2026-11-28T08:00:00Z"))
    }

    @Test fun headlineFollowsPriority() {
        assertEquals("Off · Nothing is read, noted or sent", ProLogic.headline(status("{}"), now).words)
        val on = status("""{"enabled":true,"timezone":"UTC","next_checkin":{"at":"2026-12-13T08:00:00+00:00","slot":"morning"}}""")
        assertEquals("On · Next check-in tomorrow, ${ProLogic.clockWords("08:00")}", ProLogic.headline(on, now).words)
        assertEquals("On · Keeping track quietly", ProLogic.headline(on.copy(autonomyMode = "observe"), now).words)
        assertEquals("Checking in now…", ProLogic.headline(on.copy(lastCheckinOutcome = "running"), now).words)
        assertEquals("Paused until tomorrow", ProLogic.headline(on.copy(pausedUntil = Instant.parse("2026-12-13T00:00:00Z")), now).words)
        val quiet = ProLogic.headline(on.copy(quietHoursActive = true, quietEnd = "08:00"), now)
        assertEquals(ProTone.Quiet, quiet.tone)
        assertEquals("Quiet until ${ProLogic.clockWords("08:00")} · Next check-in tomorrow, ${ProLogic.clockWords("08:00")}", quiet.words)
        val none = on.copy(morningCheckin = false, hasNextCheckinField = true, nextCheckinAt = null)
        assertEquals("On · No check-in scheduled", ProLogic.headline(none, now).words)
        assertEquals("On · Heads-ups only", ProLogic.headline(none.copy(liveRadarHours = 3), now).words)
        val refused = on.copy(briefJob = "degraded")
        assertEquals("Hermes refused the morning timer", ProLogic.headline(refused, now).words)
        assertEquals(ProSchedule("morning", "unsupported"), ProLogic.scheduleProblem(on.copy(briefJob = "unavailable")))
    }

    @Test fun rowValueWords() {
        assertEquals("Off", ProLogic.rootRowValue(status("{}"), now))
        val on = status("""{"enabled":true,"timezone":"UTC","next_checkin":{"at":"2026-12-13T08:00:00+00:00"}}""")
        assertEquals("On · Next ${ProLogic.clockWords("08:00")}", ProLogic.rootRowValue(on, now))
        assertEquals("Paused", ProLogic.rootRowValue(on.copy(autonomyMode = "observe"), now))
        assertEquals("Paused", ProLogic.rootRowValue(on.copy(pausedUntil = Instant.parse("2026-12-13T00:00:00Z")), now))
        assertEquals("On", ProLogic.rootRowValue(on.copy(nextCheckinAt = null), now))
    }

    @Test fun paceMatchesPresetsAndNightBeforeVersion() {
        val s = status("""{"version":"0.8.0","settings":{"morning_checkin":true,"midday_checkin":false,"live_radar_hours":3,"evening_lookahead":true}}""")
        assertEquals(ProPace.Standard, ProLogic.pace(s))
        assertEquals(ProPace.Custom, ProLogic.pace(s.copy(liveRadarHours = 4)))
        val older = s.copy(version = "0.6.0", eveningLookahead = false)
        assertEquals(ProPace.Standard, ProLogic.pace(older))
        assertEquals(false, ProPace.Light.apply(s).eveningLookahead)
        assertEquals(true, ProPace.Attentive.apply(s).middayCheckin)
        assertEquals(setOf("morning_checkin", "midday_checkin", "live_radar_hours", "evening_lookahead"), ProPace.Light.fields()!!.keys)
    }

    @Test fun quietClashesAndNotes() {
        val s = status("""{"version":"0.8.0","enabled":true,"settings":{"quiet_start":"22:00","quiet_end":"08:00","checkin_time":"07:00","midday_checkin":true,"midday_time":"13:00","evening_lookahead":true,"evening_time":"23:00"}}""")
        val c = ProLogic.quietClashes(s)
        assertTrue(c.morning); assertFalse(c.midday); assertTrue(c.evening)
        assertEquals("It still posts at ${ProLogic.clockWords("07:00")}, inside quiet hours.", ProLogic.quietClashWords(s, "morning"))
        assertEquals(
            "The morning check-in still posts at ${ProLogic.clockWords("07:00")}, inside quiet hours. The night-before heads-up is skipped while quiet hours are on.",
            ProLogic.quietOverlapNote(s),
        )
        assertFalse(ProLogic.quietClashes(s.copy(autonomyMode = "observe")).any)
        assertFalse(ProLogic.quietClashes(s.copy(findsGoTo = "page")).any)
    }

    @Test fun sourcesAndGuidanceWords() {
        val s = ProStatus(scanRecentChats = true, scoutToolsEnabled = false, watchAllBots = true)
        assertEquals("2 of 3 on", ProLogic.sourcesSummary(s, true))
        assertEquals("1 of 2 on", ProLogic.sourcesSummary(s, false))
        assertEquals("Your chats, Other bots", ProLogic.sourcesList(s, true))
        assertEquals("Replies I owe people, Invoices and renewals", ProLogic.appendStarter("Invoices and renewals", "Replies I owe people,"))
        assertEquals("Replies I owe people", ProLogic.appendStarter("replies i owe people", "Replies I owe people"))
        assertEquals("Tell Hermes what to highlight or ignore", ProLogic.guidanceSubtitle(s, "Hermes"))
        assertEquals("1 week", ProLogic.lookbackWords(168))
        assertEquals("3 days", ProLogic.lookbackWords(72))
        assertEquals("36 hours", ProLogic.lookbackWords(36))
        assertEquals("3 open · 1 snoozed", ProLogic.openItemsWords(ProStatus(openLoops = 3, snoozedLoops = 1)))
        assertEquals("None", ProLogic.openItemsWords(ProStatus()))
    }

    @Test fun errorAndCheckInWords() {
        assertEquals("Hermes answered HTTP 500.", ProLogic.errorWords(500, ""))
        assertEquals("The chat is busy right now. Try again in a moment.", ProLogic.errorWords(409, ""))
        assertEquals("Nope", ProLogic.errorWords(400, """{"detail":"Nope"}"""))
        assertEquals("Couldn’t start a check-in. Try Check In Now again in a moment.", ProLogic.checkInFailureWords("Could not start check-in (shared_chat)."))
        assertEquals("You were talking to the bot. Try Check In Now again in a moment.", ProLogic.checkInFailureWords("You were talking to the bot, so it will be tried again at the next check-in."))
        assertEquals("The chat is busy right now. Try Check In Now again in a moment.", ProLogic.checkInErrorWords(409, ""))
    }

    @Test fun turnedOnAndMissedWords() {
        val s = status("""{"enabled":true,"timezone":"UTC","first_scan_started":true,"next_checkin":{"at":"2026-12-13T08:00:00+00:00"}}""")
        assertEquals("First check-in tomorrow at ${ProLogic.clockWords("08:00")}. It’s reading your recent chats now. Nothing is sent.", ProLogic.turnedOnWords(s, "Hermes", now))
        assertEquals("On for Gym.", ProLogic.turnedOnWords(s.copy(nextCheckinAt = null, firstScanStarted = false), "Gym", now))
        val missed = status("""{"missed_checkin":{"slot":"evening","reason":"host_offline"}}""").missedCheckin!!
        assertEquals("The night-before heads-up didn’t run because Hermes was offline.", ProLogic.missedCheckinWords(missed))
    }
}
