package net.sitekings.hermeshq.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.sitekings.hermeshq.BuildConfig
import net.sitekings.hermeshq.settings.AppPrefs
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * HQ's own updates without ADB (Settings › About › Updates): read the feed, download the APK, check its size, SHA-256,
 * package name, version and signing certificate against the installed app, then hand it to PackageInstaller. Every
 * check fails closed. Nothing here logs; addresses are shown by host only.
 */
object AppUpdates {
    sealed interface Status {
        data object Idle : Status
        data object Checking : Status
        data object UpToDate : Status
        data class Available(val info: UpdateInfo) : Status
        data class Downloading(val info: UpdateInfo, val fraction: Float) : Status
        data class Verifying(val info: UpdateInfo) : Status
        data class Installing(val info: UpdateInfo) : Status
        /** Android's "Install unknown apps" is off for HQ: explain, then open its page. */
        data class NeedsPermission(val info: UpdateInfo) : Status
        data class Failed(val title: String, val message: String, val info: UpdateInfo?) : Status
    }

    const val QUIET_INTERVAL_MS = 12L * 60 * 60 * 1000
    private const val FEED_LIMIT = 64L * 1024

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status

    private val _available = MutableStateFlow<UpdateInfo?>(null)
    /** The newer version a check found, for the About / Settings / More badges. */
    val available: StateFlow<UpdateInfo?> = _available

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val work = Mutex()
    @Volatile private var restored = false

    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
            .followSslRedirects(false) // never fall from https to http on a redirect
            .build()
    }

    /** The feed in use: the owner's Update Address, else the one built in. Empty means updates aren't set up. */
    fun feedUrl(context: Context): String =
        AppPrefs.get(context).updateFeedOverride.value.ifBlank { BuildConfig.UPDATE_FEED_URL }.trim()

    fun installedVersionCode(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    /** Brings back the last offer (so the badge shows after a restart) while it is still newer than what's installed. */
    fun restore(context: Context) {
        if (!BuildConfig.SELF_UPDATE || restored) return
        restored = true
        val prefs = AppPrefs.get(context)
        val (feed, json) = prefs.updateLastOffer ?: return
        val info = runCatching { UpdateFeed.parse(json, feed) }.getOrNull()
        if (feed == feedUrl(context) && info != null && UpdateFeed.isNewer(info, installedVersionCode(context), Build.VERSION.SDK_INT)) {
            _available.value = info
            if (_status.value == Status.Idle) _status.value = Status.Available(info)
        } else prefs.updateLastOffer = null
    }

    /** On app foreground: one quiet check per [QUIET_INTERVAL_MS], errors kept to itself. */
    fun checkIfDue(context: Context) {
        if (!BuildConfig.SELF_UPDATE) return
        val app = context.applicationContext
        restore(app)
        if (feedUrl(app).isEmpty()) return
        val prefs = AppPrefs.get(app)
        if (System.currentTimeMillis() - prefs.updateLastCheck < QUIET_INTERVAL_MS) return
        scope.launch { runCatching { check(app, quiet = true) } }
    }

    /** Settings › About › Check for Updates. Runs on HQ's own scope, so leaving the page doesn't stop it. */
    fun checkNow(context: Context) {
        if (!BuildConfig.SELF_UPDATE) return
        val app = context.applicationContext
        scope.launch { check(app, quiet = false) }
    }

    /** Download & Install, on HQ's own scope. */
    fun start(context: Context, info: UpdateInfo) {
        if (!BuildConfig.SELF_UPDATE) return
        val app = context.applicationContext
        scope.launch { downloadAndInstall(app, info) }
    }

    /** Reads the feed. Quiet checks leave the status line alone unless they find something. */
    private suspend fun check(context: Context, quiet: Boolean = false) {
        val app = context.applicationContext
        if (!work.tryLock()) return
        try {
            val feed = feedUrl(app)
            if (feed.isEmpty()) { _status.value = Status.Idle; return }
            if (!quiet) _status.value = Status.Checking
            val prefs = AppPrefs.get(app)
            try {
                val text = withContext(Dispatchers.IO) { fetchFeed(feed) }
                val info = UpdateFeed.parse(text, feed)
                prefs.updateLastCheck = System.currentTimeMillis()
                if (UpdateFeed.isNewer(info, installedVersionCode(app), Build.VERSION.SDK_INT)) {
                    _available.value = info
                    prefs.updateLastOffer = feed to text
                    _status.value = Status.Available(info)
                } else {
                    _available.value = null
                    prefs.updateLastOffer = null
                    if (!quiet || _status.value is Status.Available) _status.value = Status.UpToDate
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (!quiet) _status.value = Status.Failed("Couldn’t Check for Updates", reason(e), null)
            }
        } finally { work.unlock() }
    }

    /** Download, verify, install. Asks for "Install unknown apps" first when Android hasn't allowed it. */
    private suspend fun downloadAndInstall(context: Context, info: UpdateInfo) {
        val app = context.applicationContext
        if (!app.packageManager.canRequestPackageInstalls()) { _status.value = Status.NeedsPermission(info); return }
        if (!work.tryLock()) return
        val dir = File(app.cacheDir, "updates")
        val apk = File(dir, "hq-update.apk")
        try {
            _status.value = Status.Downloading(info, 0f)
            withContext(Dispatchers.IO) {
                dir.mkdirs()
                dir.listFiles()?.forEach { it.delete() }
                download(info, apk)
            }
            _status.value = Status.Verifying(info)
            withContext(Dispatchers.IO) { verifyApk(app, info, apk) }
            _status.value = Status.Installing(info)
            withContext(Dispatchers.IO) { install(app, apk) }
            // PackageInstaller now holds its own copy; UpdateInstallReceiver reports the result.
        } catch (e: Exception) {
            if (e is CancellationException) { _status.value = Status.Available(info); throw e }
            _status.value = Status.Failed("Couldn’t Install the Update", reason(e), info)
        } finally {
            apk.delete()
            work.unlock()
        }
    }

    /** The install finished or failed (from [UpdateInstallReceiver]). Success normally restarts HQ first. */
    internal fun installResult(ok: Boolean, message: String?) {
        val info = (_status.value as? Status.Installing)?.info ?: _available.value
        _status.value = if (ok) Status.UpToDate
        else Status.Failed("Couldn’t Install the Update", message?.takeIf { it.isNotBlank() } ?: "Android didn’t install it.", info)
    }

    /** Back from a failure or the permission page: show the offer again. */
    fun dismiss() {
        _status.value = _available.value?.let { Status.Available(it) } ?: Status.Idle
    }

    /** The Update Address changed: forget what the old feed offered. */
    fun feedChanged(context: Context) {
        AppPrefs.get(context).apply { updateLastOffer = null; updateLastCheck = 0L }
        _available.value = null
        _status.value = Status.Idle
    }

    private class UpdateError(message: String) : IOException(message)

    private fun fetchFeed(url: String): String {
        val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
        http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw UpdateError("The update feed answered ${r.code}.")
            val body = r.body ?: throw UpdateError("The update feed was empty.")
            val source = body.source()
            if (body.contentLength() > FEED_LIMIT || source.request(FEED_LIMIT + 1)) throw UpdateError("The update feed is too large.")
            return source.buffer.readUtf8()
        }
    }

    private fun download(info: UpdateInfo, into: File) {
        UpdateFeed.checkUrl(info.apkUrl)
        val request = Request.Builder().url(info.apkUrl).build()
        http.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw UpdateError("The download answered ${r.code}.")
            val body = r.body ?: throw UpdateError("The download was empty.")
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            var lastShown = -1
            body.byteStream().use { input ->
                into.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > info.size) throw UpdateError("The download is larger than the feed says.")
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                        val pct = (total * 100 / info.size).toInt()
                        if (pct != lastShown) { lastShown = pct; _status.value = Status.Downloading(info, total.toFloat() / info.size) }
                    }
                }
            }
            if (total != info.size) throw UpdateError("The download is the wrong size.")
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            if (sha != info.sha256) throw UpdateError("The download doesn’t match its checksum.")
        }
    }

    /** Same package, a newer version that matches the feed, and exactly the installed app's signing certificates. */
    private fun verifyApk(context: Context, info: UpdateInfo, apk: File) {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val archive: PackageInfo = (if (Build.VERSION.SDK_INT >= 33) pm.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(flags.toLong()))
            else @Suppress("DEPRECATION") pm.getPackageArchiveInfo(apk.path, flags))
            ?: throw UpdateError("The download isn’t a valid app.")
        if (archive.packageName != context.packageName) throw UpdateError("The download is a different app (${archive.packageName}).")
        val installed = pm.getPackageInfo(context.packageName, flags)
        if (archive.longVersionCode <= installed.longVersionCode) throw UpdateError("The download isn’t newer than this version.")
        if (archive.longVersionCode != info.versionCode.toLong()) throw UpdateError("The download’s version doesn’t match the feed.")
        val theirs = signerDigests(archive)
        val mine = signerDigests(installed)
        if (theirs.isEmpty() || mine.isEmpty() || theirs != mine) {
            throw UpdateError("The download isn’t signed with this app’s key, so it wasn’t installed.")
        }
    }

    private fun signerDigests(info: PackageInfo): Set<String> {
        val signing = info.signingInfo ?: return emptySet()
        val sigs = signing.apkContentsSigners ?: return emptySet()
        return sigs.map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }

    private fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            // Once HQ installed itself, later updates may skip the prompt; Android still asks the first time.
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("hq.apk", 0, apk.length()).use { out ->
                        input.copyTo(out, 64 * 1024)
                        session.fsync(out)
                    }
                }
                val intent = Intent(context, UpdateInstallReceiver::class.java).setPackage(context.packageName)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(context, id, intent, flags)
                session.commit(pending.intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    private fun reason(e: Exception): String = when (e) {
        is UpdateFeed.Invalid, is UpdateError -> e.message ?: "Something went wrong."
        is SecurityException -> "Android didn’t allow it."
        is java.net.UnknownHostException -> "The update address can’t be reached."
        is java.net.SocketTimeoutException -> "The update address didn’t answer in time."
        is java.net.ConnectException -> "The update address can’t be reached."
        is IOException -> "The connection failed."
        else -> "Something went wrong."
    }
}
