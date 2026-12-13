package net.sitekings.hermeshq.more

import net.sitekings.hermeshq.ui.more.TerminalScreenWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Sign In in Terminal's command (upstream `TerminalViewController.sanitizeInitialCommand`). */
class TerminalCommandTest {
    @Test fun oneVisibleLineOnly() {
        assertEquals("hermes auth add example", TerminalScreenWords.initialCommand("  hermes auth add example \n"))
        assertNull(TerminalScreenWords.initialCommand(null))
        assertNull(TerminalScreenWords.initialCommand("   "))
        assertNull(TerminalScreenWords.initialCommand("echo a\necho b"))
        assertNull(TerminalScreenWords.initialCommand("echo \u001b[2J"))
        assertNull(TerminalScreenWords.initialCommand("echo ​hidden"))
        assertNull(TerminalScreenWords.initialCommand("x".repeat(301)))
    }
}
