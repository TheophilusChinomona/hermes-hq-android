package net.sitekings.hermeshq.diagnostics

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Settings › Troubleshooting › Diagnostics › Share Logs (upstream AboutView.swift `LogSharing`): the Logs folder (the
 * app log and its crash records, each line already made safe as [AppLog] wrote it) as one zip for the share sheet.
 */
object LogSharing {
    const val TITLE = "Share Logs…"

    /** The line under the button: how many crash records there are and when the newest is from. */
    fun summary(logs: File?): String {
        val records = logs?.let { File(it, "Crashes").listFiles()?.filter { f -> f.isFile } }.orEmpty().sortedByDescending { it.lastModified() }
        val last = records.firstOrNull()
            ?: return "The app keeps a log of what it did and any crashes, on this phone only. No messages or passwords are in it."
        val date = if (last.lastModified() > 0) SimpleDateFormat("MMM d, yyyy 'at' h:mm a", Locale.US).format(Date(last.lastModified())) else "recently"
        val n = records.size
        return "$n crash record${if (n == 1) "" else "s"}; latest $date. Share them with the developer. No messages or passwords are in the log."
    }

    fun fileName(now: Long): String = "HQ Logs ${SimpleDateFormat("yyyy-MM-dd HHmmss", Locale.US).format(Date(now))}.zip"

    /**
     * Zips [logs] into a fresh `logs-export` folder under [shareDir] (earlier exports there go first). Null when there is
     * no log yet or the zip couldn't be made.
     */
    fun zip(logs: File?, shareDir: File, now: Long = System.currentTimeMillis()): File? {
        if (logs == null || !logs.isDirectory) return null
        AppLog.flush()
        val files = logs.walkTopDown().filter { it.isFile }.toList()
        if (files.isEmpty()) return null
        val outDir = File(shareDir, "logs-export").apply { deleteRecursively(); mkdirs() }
        val out = File(outDir, fileName(now))
        return runCatching {
            ZipOutputStream(out.outputStream().buffered()).use { zip ->
                for (f in files) {
                    zip.putNextEntry(ZipEntry("Logs/" + f.relativeTo(logs).invariantSeparatorsPath))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
            out
        }.onFailure { AppLog.note("screen", "share logs failed (${it.javaClass.simpleName})"); out.delete() }.getOrNull()
    }
}
