package net.sitekings.hermeshq

import android.app.Application

/** Holds the one AppModel so it outlives activity recreation. */
class HermesApp : Application() {
    val model: AppModel by lazy { AppModel(this).also { it.launch() } }
}
