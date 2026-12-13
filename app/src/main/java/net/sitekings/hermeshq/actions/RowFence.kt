package net.sitekings.hermeshq.actions

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Optimistic edits that a list read must not undo (upstream SessionStore's `leaving` set and BotStore's write fence).
 * Each edit is held from the moment it shows until a list read *sent after the write settled* has answered: a read
 * sent earlier still carries the old value, so the edit is laid over it. `change` returns null to drop the row.
 *
 * Thread-safe; the clock is a monotonic counter shared by [issue] and [settle].
 */
class RowFence<T>(private val keyOf: (T) -> String) {
    private class Entry<T>(val change: (T) -> T?, var settledAt: Long? = null)

    private val entries = HashMap<String, Entry<T>>()
    private var clock = 0L

    /** A list read starts now: the stamp to hand back to [apply] with its rows. */
    @Synchronized fun issue(): Long = ++clock

    /** Holds `change` for `key` (replacing any earlier edit of it) until settled. */
    @Synchronized fun hold(key: String, change: (T) -> T?) { entries[key] = Entry(change) }

    /** The write behind `key` was answered: a read issued from now on reflects it. */
    @Synchronized fun settle(key: String) { entries[key]?.settledAt = ++clock }

    /** The write failed or was undone: lists show what the gateway says again. */
    @Synchronized fun release(key: String) { entries.remove(key) }

    @Synchronized fun holds(key: String): Boolean = key in entries

    /** The rows of a read issued at `issuedAt`, with every edit it can't know about laid over them. */
    @Synchronized fun apply(rows: List<T>, issuedAt: Long): List<T> {
        entries.entries.removeIf { (_, e) -> e.settledAt?.let { issuedAt > it } == true }
        if (entries.isEmpty()) return rows
        return rows.mapNotNull { row -> entries[keyOf(row)]?.change?.invoke(row) ?: row.takeIf { keyOf(it) !in entries } }
    }
}

/**
 * Delete with Undo (upstream `App/Kit/DeferredDelete.swift`, owner 2026-12-05): the row goes at once and "Chat Deleted ·
 * Undo" shows for about 8 s; the delete itself is sent only when that ends without Undo. Undo puts the row back and
 * sends nothing; a failed delete puts the row back and says why.
 */
class DeferredDelete(
    hide: () -> Unit,
    private val restore: () -> Unit,
    private val commit: suspend () -> Unit,
    private val failed: (Throwable) -> Unit,
) {
    enum class State { PENDING, UNDONE, COMMITTING, DONE, FAILED }

    var state = State.PENDING
        private set

    init { hide() }

    /** Undo: the row comes back and nothing is sent. */
    fun undo() {
        if (state != State.PENDING) return
        state = State.UNDONE
        restore()
    }

    /** The toast ended without Undo: the delete goes now. Returns the job, or null when nothing was sent. */
    fun expire(scope: CoroutineScope): Job? {
        if (state != State.PENDING) return null
        state = State.COMMITTING
        return scope.launch {
            try {
                commit()
                state = State.DONE
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                state = State.FAILED
                restore()
                failed(e)
            }
        }
    }

    companion object {
        const val SECONDS = 8L
    }
}
