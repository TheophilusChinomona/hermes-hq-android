package net.sitekings.hermeshq.diagnostics

import java.io.File

/**
 * A crash, written as it happens (upstream `CrashCapture`'s exception records): the exception's class, the thread and
 * the top frames, each line made safe by [AppLog] first. The message of an exception can carry anything, so only its
 * redacted, tagged form is kept. [LogUploader.collectCrashRecords] sends records on the next launch as `crash.exc`
 * and `crash.frame` events.
 */
object CrashRecords {
    private const val MAX_FRAMES = 24

    fun directory(logs: File): File = File(logs, "Crashes").apply { mkdirs() }

    @Volatile private var installed = false

    /** Installed once at launch, in front of the system's own handler (which still runs: the app still crashes). */
    fun install(build: String) {
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write(error, thread.name, build) }
            previous?.uncaughtException(thread, error)
        }
    }

    fun write(error: Throwable, threadName: String, build: String, now: Long = System.currentTimeMillis()): File? {
        val logs = AppLog.directory ?: return null
        val file = File(directory(logs), "exception-%015d.txt".format(now))
        file.writeText(text(error, threadName, build))
        return file
    }

    /** The record: `build`, `name`, `thread`, `why` lines, then one `frame` line each. */
    fun text(error: Throwable, threadName: String, build: String): String = buildString {
        append("build ").append(build).append('\n')
        append("name ").append(error.javaClass.name).append('\n')
        append("thread ").append(if (threadName == "main") "main" else AppLog.logged(threadName, code = false)).append('\n')
        append("why ").append(AppLog.logged(error.message.orEmpty(), code = false).replace('\n', ' ')).append('\n')
        error.stackTrace.take(MAX_FRAMES).forEach { append("frame ").append(AppLog.logged(it.toString(), code = true)).append('\n') }
    }

    /** Events for one record (named [rec]): one `crash.exc`, then a `crash.frame` per frame. */
    fun events(text: String, rec: String, at: Long): List<String> {
        val fields = HashMap<String, String>()
        val frames = ArrayList<String>()
        text.lineSequence().forEach { line ->
            val key = line.substringBefore(' ')
            val value = line.substringAfter(' ', "")
            if (key == "frame") frames += value else if (key.isNotEmpty()) fields[key] = value
        }
        val out = ArrayList<String>()
        LogUploader.event("crash.exc", at, listOf("rec" to rec, "bld" to fields["build"], "nm" to fields["name"], "thr" to fields["thread"], "why" to fields["why"]))?.let(out::add)
        frames.forEachIndexed { i, f -> LogUploader.event("crash.frame", at, listOf("rec" to rec, "i" to i, "f" to f))?.let(out::add) }
        return out
    }
}
