package net.sitekings.hermeshq

import android.app.Application

/** Holds the one AppModel so it outlives activity recreation. */
class HermesApp : Application() {
    val model: AppModel by lazy { modelStarted = true; AppModel(this).also { it.launch() } }

    /** The model was made in this process (a background job reads through it then, never past it). */
    @Volatile var modelStarted = false
        private set

    override fun onCreate() {
        super.onCreate()
        // [perf-log] The log and its uploader first, so a crash at launch is still recorded.
        net.sitekings.hermeshq.diagnostics.AppLog.init(this)
        net.sitekings.hermeshq.diagnostics.LogUploader.shared.init(this, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        net.sitekings.hermeshq.diagnostics.CrashRecords.install("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        net.sitekings.hermeshq.diagnostics.AppLog.note("launch", "HQ ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) on Android ${android.os.Build.VERSION.SDK_INT}")
        net.sitekings.hermeshq.diagnostics.LogUploader.shared.collectCrashRecords()
    }
}
