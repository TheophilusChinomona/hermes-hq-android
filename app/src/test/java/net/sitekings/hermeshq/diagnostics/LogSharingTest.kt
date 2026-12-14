package net.sitekings.hermeshq.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

/** Diagnostics › Share Logs: the Logs folder as one zip, and the line under the button (upstream LogSharing). */
class LogSharingTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun theLineSaysHowManyCrashRecords() {
        val logs = tmp.newFolder("Logs")
        assertTrue(LogSharing.summary(logs).startsWith("The app keeps a log of what it did and any crashes, on this phone only."))
        assertTrue(LogSharing.summary(null).contains("No messages or passwords"))
        val crashes = File(logs, "Crashes").apply { mkdirs() }
        File(crashes, "exception-000000000000001.txt").writeText("IllegalStateException")
        assertTrue(LogSharing.summary(logs).startsWith("1 crash record; latest "))
        File(crashes, "exception-000000000000002.txt").writeText("IOException")
        assertTrue(LogSharing.summary(logs).startsWith("2 crash records; latest "))
        assertTrue(LogSharing.summary(logs).endsWith("Share them with the developer. No messages or passwords are in the log."))
    }

    @Test fun theZipHoldsTheLogAndItsCrashRecords() {
        val logs = tmp.newFolder("Logs")
        File(logs, "app.log").writeText("2026-12-14 09:30:00.000 +00:00 [net] connection ready\n")
        File(logs, "Crashes").apply { mkdirs() }.let { File(it, "exception-000000000000001.txt").writeText("IllegalStateException") }
        val share = tmp.newFolder("shared")
        File(share, "logs-export").apply { mkdirs() }.let { File(it, "old.zip").writeText("x") }
        val zip = LogSharing.zip(logs, share, now = 1_765_704_600_000)!!
        assertEquals("logs-export", zip.parentFile!!.name)
        assertTrue(zip.name.startsWith("HQ Logs ") && zip.name.endsWith(".zip"))
        assertEquals(listOf(zip.name), zip.parentFile!!.list()!!.toList()) // the earlier export went first
        val names = ZipFile(zip).use { z -> z.entries().toList().map { it.name }.sorted() }
        assertEquals(listOf("Logs/Crashes/exception-000000000000001.txt", "Logs/app.log"), names)
    }

    @Test fun noLogIsNoZip() {
        assertNull(LogSharing.zip(null, tmp.newFolder("a")))
        assertNull(LogSharing.zip(tmp.newFolder("Empty"), tmp.newFolder("b")))
    }
}
