package net.sitekings.hermeshq.pages.kanban

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** Focused surface-contract checks for the task and creation flows. */
class KanbanTaskSurfaceTest {
    @Test fun workflowLabelsMatchTheTaskSurface() {
        assertEquals("Triage", KanbanModel.label("triage"))
        assertEquals("Ready", KanbanModel.label("ready"))
        assertEquals("Done", KanbanModel.label("done"))
        assertNotNull(KanbanModel.statusHelp["triage"])
        assertNotNull(KanbanModel.statusHelp["ready"])
    }
}
