package com.example.measureapp.ui.history

import com.example.measureapp.engine.format.FormattedValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySelectionTest {
    private fun item(id: Long) = HistoryItem(id, "Line", "Line · 2:41 PM", FormattedValue("21.0", "cm"), HistoryKind.LINE, null)
    private val sections = listOf(HistorySection("TODAY", listOf(item(1), item(2))))

    @Test fun toggleAddsAndRemoves() {
        val s = HistorySelection().start().toggle(1).toggle(2).toggle(1)
        assertTrue(s.active)
        assertEquals(setOf(2L), s.ids)
    }

    @Test fun cancelClearsEverything() {
        assertEquals(HistorySelection(), HistorySelection().start().toggle(1).cancel())
    }

    @Test fun hiddenRowsAreNotDeleted() {
        val s = HistorySelection().start().toggle(1).toggle(7)
        assertEquals(setOf(1L), s.visible(sections))
    }
}
