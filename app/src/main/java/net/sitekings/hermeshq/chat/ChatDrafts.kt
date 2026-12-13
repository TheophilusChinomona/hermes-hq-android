package net.sitekings.hermeshq.chat

import android.content.Context
import android.content.SharedPreferences

/**
 * Each chat's unsent words, kept on this phone until sent or cleared (spec 3x-composer: drafts per chat). Keyed by
 * chat; never synced, never logged. Only text: attachments keep their own tray.
 */
class ChatDrafts private constructor(private val prefs: SharedPreferences) {
    fun read(key: String): String = prefs.getString(KEY_PREFIX + key, null) ?: ""

    fun write(key: String, text: String) {
        val e = prefs.edit()
        if (text.isBlank()) e.remove(KEY_PREFIX + key) else e.putString(KEY_PREFIX + key, text.take(MAX_CHARS))
        e.apply()
    }

    companion object {
        private const val FILE = "hq_chat_drafts"
        private const val KEY_PREFIX = "draft:"
        const val MAX_CHARS = 100_000

        @Volatile private var instance: ChatDrafts? = null

        fun get(context: Context): ChatDrafts = instance ?: synchronized(this) {
            instance ?: ChatDrafts(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)).also { instance = it }
        }

        fun key(account: String, profile: String, storedId: String) = "$account|$profile|$storedId"
    }
}
