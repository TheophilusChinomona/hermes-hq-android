package net.sitekings.hermeshq.actions

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RowFenceTest {
    private data class Row(val id: String, val pinned: Boolean = false)

    @Test fun aReadSentBeforeTheWriteSettledKeepsTheEdit() {
        val fence = RowFence<Row> { it.id }
        val early = fence.issue()
        fence.hold("a") { it.copy(pinned = true) }
        fence.hold("b") { null }
        val rows = listOf(Row("a"), Row("b"), Row("c"))
        assertEquals(listOf(Row("a", true), Row("c")), fence.apply(rows, early))
        fence.settle("a")
        fence.settle("b")
        // Issued before the settle: still the old values, so the edits stay.
        assertEquals(listOf(Row("a", true), Row("c")), fence.apply(rows, early))
        val late = fence.issue()
        assertEquals(listOf(Row("a", false), Row("b"), Row("c")), fence.apply(rows, late))
        assertFalse(fence.holds("a"))
    }

    @Test fun aReleasedEditShowsTheGatewayAgain() {
        val fence = RowFence<Row> { it.id }
        fence.hold("a") { null }
        assertTrue(fence.holds("a"))
        fence.release("a")
        assertEquals(listOf(Row("a")), fence.apply(listOf(Row("a")), fence.issue()))
    }

    @Test fun deleteWithUndoSendsNothingWhenUndone() = runTest {
        val log = ArrayList<String>()
        val pending = DeferredDelete({ log += "hide" }, { log += "restore" }, { log += "commit" }) { log += "failed" }
        pending.undo()
        assertEquals(null, pending.expire(this))
        assertEquals(listOf("hide", "restore"), log)
        assertEquals(DeferredDelete.State.UNDONE, pending.state)
    }

    @Test fun deleteWithUndoCommitsOnceWhenTheLineEnds() = runTest {
        val log = ArrayList<String>()
        val pending = DeferredDelete({ log += "hide" }, { log += "restore" }, { log += "commit" }) { log += "failed" }
        pending.expire(this)!!.join()
        assertEquals(null, pending.expire(this))
        pending.undo()
        assertEquals(listOf("hide", "commit"), log)
        assertEquals(DeferredDelete.State.DONE, pending.state)
    }

    @Test fun aFailedDeleteRestoresTheRowAndSaysWhy() = runTest {
        val log = ArrayList<String>()
        val pending = DeferredDelete({ log += "hide" }, { log += "restore" }, { throw ActionError("nope") }) { log += "failed:" + it.message }
        pending.expire(this)!!.join()
        assertEquals(listOf("hide", "restore", "failed:nope"), log)
        assertEquals(DeferredDelete.State.FAILED, pending.state)
    }
}
