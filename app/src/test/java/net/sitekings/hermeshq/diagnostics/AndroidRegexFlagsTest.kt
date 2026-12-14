package net.sitekings.hermeshq.diagnostics

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Android's java.util.regex refuses UNICODE_CHARACTER_CLASS and the inline (?U) flag, while the desktop JVM that runs
 * these tests accepts both, so a pattern using them passes here and crashes on a phone (0.4.21–0.4.22 closed at launch).
 * This scans the app's sources so neither can come back.
 */
class AndroidRegexFlagsTest {
    @Test fun appSourcesUseNoRegexFlagsAndroidRefuses() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val offenders = root.walkTopDown().filter { it.extension == "kt" || it.extension == "java" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                if ("UNICODE_CHARACTER_CLASS" in line || "(?U)" in line || Regex("""\(\?[a-zA-Z]*U[a-zA-Z]*[):]""").containsMatchIn(line)) "${f.path}:${i + 1}" else null
            }
        }.toList()
        assertTrue("Regex flags Android refuses: $offenders", offenders.isEmpty())
    }
}
