package net.sitekings.hermeshq.voice

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream

/**
 * One take heard by Hermes (upstream `GatewayLiveWords`, docs/spec/3x-live-words.md §2.3):
 *
 *   app    → {"sample_rate": 16000}, then binary s16le mono PCM in ~100 ms pieces, then {"eos": true} at Stop
 *   Hermes → {"type":"partial","text"} (the whole text so far), {"type":"final","transcript","provider"},
 *            {"type":"error","message"} (also at once when the provider has no live speech to text)
 *
 * Sound said before the socket opens waits in order and goes up when it does. The final words never come from this
 * phone: a socket that won't open, an error, a drop or a slow answer leaves the take with no words, which makes the
 * recording be transcribed by Hermes after Stop. A disconnect is the wire's cancel. Never logs the words.
 */
class GatewayLiveWords(
    private val link: GatewayWordsLink,
    scope: CoroutineScope,
    private val openLimitMs: Long = GatewayWordsWire.OPEN_LIMIT_MS,
    private val settleLimitMs: Long = GatewayWordsWire.SETTLE_LIMIT_MS,
    private val post: (() -> Unit) -> Unit = { block -> main.post(block) },
    private val onText: (LiveWordsText) -> Unit,
) : LiveWordsListener, GatewayWordsEvents {
    private val lock = Any()
    private val pending = ByteArrayOutputStream()
    /** Pieces said before the socket opened, in order. */
    private val waiting = ArrayList<ByteArray>()
    private var lastPartial = ""
    private var stop: GatewayWordsStop? = null
    private var ended = false
    private var cancelled = false
    private var final: String? = null
    private var provider = ""
    private var socket: GatewayWordsSocket? = null
    private val settledOrStopped = CompletableDeferred<Unit>()
    private val opening: Job

    init {
        opening = scope.launch {
            // `open` returns once the socket is open; one that isn't open by the limit is closed by its cancellation.
            val opened = withTimeoutOrNull(openLimitMs) { runCatching { link.open(this@GatewayLiveWords) }.getOrNull() }
            if (opened == null) { stopped(GatewayWordsStop.DidNotOpen); return@launch }
            val live = synchronized(lock) {
                if (cancelled || stop != null) false else {
                    socket = opened
                    opened.send(GatewayWordsWire.startFrame())
                    waiting.forEach { opened.send(it) }
                    waiting.clear()
                    if (ended) opened.send(GatewayWordsWire.END_FRAME)
                    true
                }
            }
            if (!live) opened.close()
        }
    }

    private fun up(chunk: ByteArray) {
        // Under lock: the socket's order is the sound's order.
        val s = socket
        if (s != null) s.send(chunk) else waiting.add(chunk)
    }

    override fun feed(samples: ShortArray, count: Int) {
        if (count <= 0) return
        synchronized(lock) {
            if (ended || cancelled || stop != null) return
            for (i in 0 until count) {
                val v = samples[i].toInt()
                pending.write(v and 0xff); pending.write(v shr 8 and 0xff)
            }
            if (pending.size() >= GatewayWordsWire.CHUNK_BYTES) { up(pending.toByteArray()); pending.reset() }
        }
    }

    // MARK: What Hermes says

    override fun onText(text: String) {
        when (val frame = GatewayWordsWire.parse(text)) {
            is GatewayWordsWire.ServerFrame.Partial -> heard(frame.text)
            is GatewayWordsWire.ServerFrame.Final -> settled(frame.text, frame.provider)
            is GatewayWordsWire.ServerFrame.Error -> stopped(GatewayWordsStop.from(frame.message))
            GatewayWordsWire.ServerFrame.Unknown -> Unit
        }
    }

    override fun onGone() = stopped(GatewayWordsStop.Dropped)

    private fun heard(partial: String) {
        val text = synchronized(lock) {
            if (stop != null || cancelled || final != null) return
            GatewayWordsWire.text(partial, lastPartial).also { lastPartial = partial }
        }
        post { onText(text) }
    }

    private fun settled(words: String, said: String) {
        val s = synchronized(lock) {
            if (stop != null || cancelled || final != null) return
            final = words
            provider = said
            socket
        }
        s?.close()
        settledOrStopped.complete(Unit)
    }

    /** Hermes stopped giving words: the take has none, and the words shown so far go (they won't be what's sent). */
    private fun stopped(why: GatewayWordsStop) {
        val (s, wasEnded) = synchronized(lock) {
            if (stop != null || cancelled || final != null) return
            stop = why
            pending.reset()
            waiting.clear()
            socket to ended
        }
        s?.close()
        if (why == GatewayWordsStop.NoLiveProvider) GatewayWordsMemory.noteRefusal(link.key)
        VoiceEvents.note("words from Hermes stopped: ${why.words}")
        settledOrStopped.complete(Unit)
        if (!wasEnded) post { onText(LiveWordsText()) }
    }

    override suspend fun finish(): String {
        synchronized(lock) {
            if (ended || cancelled) return final ?: ""
            ended = true
            if (stop == null) {
                if (pending.size() > 0) { up(pending.toByteArray()); pending.reset() }
                socket?.send(GatewayWordsWire.END_FRAME)
            }
        }
        // The end frame goes up once the socket has opened (or the take stops when it can't); then Hermes settles.
        opening.join()
        if (withTimeoutOrNull(settleLimitMs) { settledOrStopped.await() } == null) stopped(GatewayWordsStop.Slow)
        val (words, said, why) = synchronized(lock) { Triple(final, provider, stop) }
        if (words != null) {
            GatewayWordsMemory.note(GatewayWordsOutcome.Hermes(said))
            VoiceEvents.note("words from Hermes settled")
            return words
        }
        GatewayWordsMemory.note(GatewayWordsOutcome.AfterStop(why ?: GatewayWordsStop.Dropped))
        return ""
    }

    override fun cancel() {
        val s = synchronized(lock) {
            if (cancelled) return
            cancelled = true
            ended = true
            socket
        }
        opening.cancel()
        s?.close()
        settledOrStopped.complete(Unit)
    }

    companion object { private val main = Handler(Looper.getMainLooper()) }
}
