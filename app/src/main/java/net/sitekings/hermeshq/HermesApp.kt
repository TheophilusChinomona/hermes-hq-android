package net.sitekings.hermeshq

import android.app.Application

/** Holds the one AppModel so it outlives activity recreation. */
class HermesApp : Application() {
    val model: AppModel by lazy { modelStarted = true; AppModel(this).also { it.launch() } }

    /** The model was made in this process (a background job reads through it then, never past it). */
    @Volatile var modelStarted = false
        private set
}
