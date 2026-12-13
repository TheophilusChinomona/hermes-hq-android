package net.sitekings.hermeshq.chat

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import net.sitekings.hermeshq.model.ChatMessage
import net.sitekings.hermeshq.net.HermesJson
import java.io.File
import java.security.MessageDigest

/**
 * Disk tail cache so a chat opens painted (spec 03 §7.2): newest 40 messages per chat, ≤ 256 KiB an entry,
 * 64 entries per device, written off the main thread. Holds no image bytes and no secrets.
 */
class TranscriptCache(private val root: File) {
    constructor(context: Context) : this(File(context.filesDir, "transcripts"))
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val memory = object : LinkedHashMap<String, List<ChatMessage>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<ChatMessage>>?) = size > 8
    }
    private val serializer = ListSerializer(ChatMessage.serializer())

    private fun file(accountKey: String, profile: String, storedId: String): File {
        val acct = hash(accountKey)
        return File(root, "$acct/${hash(profile)}/${hash(storedId)}.json")
    }

    private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    @Synchronized
    fun read(accountKey: String, profile: String, storedId: String): List<ChatMessage>? {
        val f = file(accountKey, profile, storedId)
        memory[f.path]?.let { return it }
        if (!f.exists()) return null
        return runCatching { HermesJson.decodeFromString(serializer, f.readText()) }.getOrNull()?.also { memory[f.path] = it }
    }

    @Synchronized
    fun write(accountKey: String, profile: String, storedId: String, messages: List<ChatMessage>) {
        if (messages.isEmpty()) return
        val f = file(accountKey, profile, storedId)
        memory[f.path] = messages
        io.launch {
            runCatching {
                var list = messages
                var text = HermesJson.encodeToString(serializer, list)
                for (n in listOf(8, 3, 1)) {
                    if (text.length <= 256 * 1024) break
                    list = messages.takeLast(n); text = HermesJson.encodeToString(serializer, list)
                }
                if (text.length > 256 * 1024) return@runCatching
                f.parentFile?.mkdirs()
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(text)
                tmp.renameTo(f)
                trim()
            }
        }
    }

    private fun trim() {
        val files = root.walkTopDown().filter { it.isFile && it.name.endsWith(".json") }.sortedByDescending { it.lastModified() }.toList()
        files.drop(64).forEach { it.delete() }
    }

    @Synchronized
    fun purge(accountKey: String) {
        memory.clear()
        File(root, hash(accountKey)).deleteRecursively()
    }
}
