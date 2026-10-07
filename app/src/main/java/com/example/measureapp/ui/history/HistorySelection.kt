package com.example.measureapp.ui.history

/** Multi-select state behind History's "Select" (canvas). Pure, so it is unit-tested. */
data class HistorySelection(val active: Boolean = false, val ids: Set<Long> = emptySet()) {
    fun start() = HistorySelection(active = true)
    fun cancel() = HistorySelection()
    fun toggle(id: Long) = copy(ids = if (id in ids) ids - id else ids + id)

    /** Only rows still on screen count: a filter change hides the rest from Delete. */
    fun visible(sections: List<HistorySection>): Set<Long> {
        val shown = HashSet<Long>()
        for (s in sections) for (item in s.items) shown += item.id
        return ids.filterTo(LinkedHashSet()) { it in shown }
    }
}
