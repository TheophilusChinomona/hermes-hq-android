package net.sitekings.hermeshq.more

import android.content.Context
import android.hardware.biometrics.BiometricPrompt
import androidx.test.core.app.ApplicationProvider
import net.sitekings.hermeshq.ui.more.TerminalScreenWords
import net.sitekings.hermeshq.ui.more.TerminalUnlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** More › Terminal's tabs and lock (upstream `TerminalSettings`, `TerminalTabStrip`, `TerminalUnlock`; spec terminal.md). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TerminalTabsTest {
    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("terminal-tabs-test", Context.MODE_PRIVATE)
    private val a = "0123456789abcdef0123456789abcdef"
    private val b = "fedcba9876543210fedcba9876543210"

    @Test fun aDeviceFromBeforeTabsKeepsItsShellAsTheFirstTab() {
        prefs.edit().clear().putString("hq.terminal.session.acct", a).apply()
        assertEquals(listOf(a), TerminalTabs.sessions(prefs, "acct"))
        assertNull(prefs.getString("hq.terminal.session.acct", null))
        assertEquals(listOf(a), TerminalTabs.sessions(prefs, "acct"))
    }

    @Test fun aFirstOpenMakesOneShellAndTabsRoundTripInOrder() {
        prefs.edit().clear().apply()
        val first = TerminalTabs.sessions(prefs, "acct")
        assertEquals(1, first.size)
        assertTrue(TerminalWire.isSession(first[0]))
        TerminalTabs.setSessions(prefs, listOf(b, a, "not-a-session"), "acct")
        assertEquals(listOf(b, a), TerminalTabs.sessions(prefs, "acct"))
        TerminalTabs.setSessions(prefs, List(12) { a }, "acct")
        assertEquals(TerminalTabs.MAX_TABS, TerminalTabs.sessions(prefs, "acct").size)
    }

    @Test fun namesAreKeptByPositionAndAllEmptyForgetsThem() {
        prefs.edit().clear().apply()
        TerminalTabs.setNames(prefs, listOf("", "logs"), "acct")
        assertEquals(listOf("", "logs"), TerminalTabs.names(prefs, "acct"))
        TerminalTabs.setNames(prefs, listOf("", ""), "acct")
        assertFalse(prefs.contains("hq.terminal.names.acct"))
        assertEquals(emptyList<String>(), TerminalTabs.names(prefs, "acct"))
        TerminalTabs.setSelected(prefs, 2, "acct")
        assertEquals(2, TerminalTabs.selected(prefs, "acct"))
    }

    @Test fun theLockIsOnAtFirst() {
        prefs.edit().clear().apply()
        assertTrue(TerminalTabs.requiresUnlock(prefs))
        TerminalTabs.setRequiresUnlock(prefs, false)
        assertFalse(TerminalTabs.requiresUnlock(prefs))
    }

    @Test fun tabTitles() {
        assertEquals("1 zsh", TerminalTabs.title(0, "", TerminalTabs.name("", "/bin/zsh")))
        assertEquals("2 vim notes.txt", TerminalTabs.title(1, "", TerminalTabs.name(" vim notes.txt ", "/bin/zsh")))
        assertEquals("Shell 3", TerminalTabs.title(2, "", TerminalTabs.name("", null)))
        assertEquals("logs", TerminalTabs.title(0, "logs", "zsh"))
        assertEquals("pwsh.exe", TerminalTabs.name("", "C:\\Program Files\\PowerShell\\7\\pwsh.exe"))
        assertEquals("x".repeat(TerminalTabs.MAX_NAME), TerminalTabs.cleanName("  " + "x".repeat(60)))
        assertEquals("", TerminalTabs.cleanName("   "))
    }

    @Test fun movingAndClosingKeepTheRightTabInFront() {
        assertEquals(listOf("b", "a", "c"), TerminalTabs.moved(listOf("a", "b", "c"), 0, 1))
        assertEquals(listOf("c", "a", "b"), TerminalTabs.moved(listOf("a", "b", "c"), 2, 0))
        assertEquals(listOf("a", "b"), TerminalTabs.moved(listOf("a", "b"), 0, 5))
        // Three tabs, the second in front.
        assertEquals(0, TerminalTabs.frontAfterRemove(removed = 0, current = 1, countAfter = 2))
        assertEquals(1, TerminalTabs.frontAfterRemove(removed = 1, current = 1, countAfter = 2))
        assertEquals(1, TerminalTabs.frontAfterRemove(removed = 2, current = 1, countAfter = 2))
        // The last tab in front, and it goes.
        assertEquals(1, TerminalTabs.frontAfterRemove(removed = 2, current = 2, countAfter = 2))
    }

    @Test fun aProgramsWindowTitleNamesItsTab() {
        val buffer = TerminalBuffer(40, 5)
        buffer.write("\u001B]0;vim notes.txt\u0007hello")
        assertEquals("vim notes.txt", buffer.title)
        assertEquals("hello", buffer.visibleLines()[0])
        buffer.write("\u001B]2;htop\u001B\\")
        assertEquals("htop", buffer.title)
        buffer.write("\u001B]7;file://example.com/home\u0007")
        assertEquals("htop", buffer.title)
        buffer.write("\u001BPq#0\u001B\\after")
        assertEquals("htop", buffer.title)
        assertEquals("helloafter", buffer.visibleLines()[0])
    }

    @Test fun theUnlocksAnswers() {
        assertEquals(TerminalUnlock.Answer.REFUSED, TerminalUnlock.answerFor(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED))
        assertEquals(TerminalUnlock.Answer.REFUSED, TerminalUnlock.answerFor(BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT))
        assertEquals(TerminalUnlock.Answer.UNAVAILABLE, TerminalUnlock.answerFor(BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE))
        assertEquals(TerminalUnlock.Answer.UNAVAILABLE, TerminalUnlock.answerFor(BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL))
        assertTrue(TerminalScreenWords.consent(true).endsWith("is asked each time the Terminal opens."))
        assertFalse(TerminalScreenWords.consent(false).contains("asked each time"))
    }
}
