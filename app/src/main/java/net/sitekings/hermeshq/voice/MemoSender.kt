package net.sitekings.hermeshq.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.sitekings.hermeshq.chat.ChatSession
import net.sitekings.hermeshq.chat.attachments.AttachmentStager
import net.sitekings.hermeshq.net.GatewayConnection
import net.sitekings.hermeshq.net.GatewayError
import net.sitekings.hermeshq.net.RpcException
import net.sitekings.hermeshq.net.asObj
import net.sitekings.hermeshq.net.bool
import net.sitekings.hermeshq.net.str
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Sends one voice memo (1x-voice §4.2): the optimistic bubble at once, then (e) the STT lookup beside (a)(b) the
 * staging upload, (c) `file.attach` with exactly session_id, profile, name and path (4001 resumes once and retries the
 * attach without re-uploading), (d) the staging copy released when the gateway kept its own, (f) the transcription,
 * and (g) `prompt.submit` through the chat's own send path. One paid transcription per recording: a transcript is kept
 * by memo file; a missing one is not, so a later send tries again.
 */
class MemoSender(private val conn: GatewayConnection, private val files: MemoFiles, private val scope: CoroutineScope, tempDir: File) {
    private val stager = AttachmentStager(conn.http, tempDir)

    private class Attached(val gatewayPath: String?, val refText: String?, val storedId: String)
    /** The attach result by (memo file, stored session id), up to 8, so a retry into the same chat skips (a)–(c). */
    private val attached = object : LinkedHashMap<String, Attached>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Attached>?) = size > 8
    }
    private val transcripts = ConcurrentHashMap<String, MemoText.Said>()

    /** Why a memo came back: shown as the notice card by the caller. */
    sealed class Outcome {
        object Sent : Outcome()
        /** Sent, but without a transcript ("No Transcript for This Voice Memo"); [detail] is the gateway's reason. */
        data class SentWithoutTranscript(val detail: String?) : Outcome()
        /** Refused or failed before the prompt went out: the memo returns as this chat's draft. */
        data class Returned(val reason: String?) : Outcome()
    }

    fun send(chat: ChatSession, take: File, seconds: Double, typed: String, words: String? = null, onOutcome: (Outcome) -> Unit) {
        val profile = chat.profile
        var transcriptProblem: String? = null
        var problem = false
        val label = "Voice Memo ${MemoPolicy.total(seconds)}" + typed.trim().lineSequence().firstOrNull()?.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
        chat.sendVoice(ChatSession.VoiceSend(
            shown = MemoText.optimistic(take.absolutePath, words = words, typed = typed),
            label = label,
            prepare = { runtime ->
                coroutineScope {
                    val stt = async { VoiceGateway.memoSttEnabled(conn.http, profile, scope) }
                    val key = "${take.absolutePath}|${chat.storedId}"
                    val known = synchronized(attached) { attached[key] }
                    val result = known ?: attach(take, profile, runtime, chat.storedId).also { synchronized(attached) { attached[key] = it } }
                    val path = result.gatewayPath
                    val said: MemoText.Said = when {
                        path == null -> MemoText.Said.Failed
                        // [live words] Heard as it recorded: the transcript, with no speech-to-text check or call.
                        !words.isNullOrBlank() -> MemoText.Said.Text(words)
                        !stt.await() -> MemoText.Said.Off
                        else -> transcripts[take.absolutePath] ?: run {
                            val words = VoiceGateway.transcribe(conn.http, take, "audio/x-m4a", profile, VoiceGateway.memoTranscribeTimeoutS(take.length()))
                            words.fold(
                                { if (it.isEmpty()) MemoText.Said.Empty else MemoText.Said.Text(it) },
                                { problem = true; transcriptProblem = (it as? VoiceFailure)?.reason ?: it.message; MemoText.Said.Failed },
                            ).also { if (it !is MemoText.Said.Failed) transcripts[take.absolutePath] = it }
                        }
                    }
                    if (path != null) files.alias(path, take)
                    val reference = if (path != null) MemoText.reference(path, said) else result.refText ?: throw GatewayError("attach-refused", "Your gateway didn’t store the voice memo.")
                    MemoText.prompt(reference, typed)
                }
            },
            onDone = { error ->
                when {
                    error == null && problem -> onOutcome(Outcome.SentWithoutTranscript(transcriptProblem?.let { VoiceReport.scrub(it, 600) }))
                    error == null -> onOutcome(Outcome.Sent)
                    error is java.util.concurrent.CancellationException -> onOutcome(Outcome.Returned(null))
                    else -> onOutcome(Outcome.Returned((error as? GatewayError)?.friendly ?: error.message))
                }
            },
        ))
    }

    private suspend fun attach(take: File, profile: String, runtime: suspend (Boolean) -> String, storedId: String): Attached {
        val staged = stager.stage(take, "voice-memo.m4a", profile)
        var rid = runtime(false)
        var resumed = false
        while (true) {
            try {
                val r = conn.call("file.attach", buildJsonObject {
                    put("session_id", rid); put("profile", profile); put("name", "voice-memo.m4a"); put("path", staged.path)
                }, 30_000).asObj() ?: throw GatewayError("attach-refused", "Your gateway didn’t attach the voice memo.")
                val stored = r.str("path")
                if (AttachmentStager.stagedCopyReleased(r.bool("uploaded"), stored, staged.folder)) {
                    scope.launch { runCatching { stager.release(staged.folder, profile) }.onFailure { VoiceEvents.note("memo staging cleanup failed") } }
                }
                return Attached(MemoText.gatewayMemoPath(stored), r.str("ref_text"), storedId)
            } catch (e: RpcException) {
                if (e.code == 4001 && !resumed) { resumed = true; rid = runtime(true); continue }
                throw GatewayError("rpc-${e.code}", e.message ?: "Your gateway didn’t attach the voice memo.")
            }
        }
    }
}
