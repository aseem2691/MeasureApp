package com.example.measureapp.ui.history

import com.example.measureapp.data.local.entities.MeasurementEntity
import com.example.measureapp.data.models.MeasurementType
import com.example.measureapp.engine.format.FormattedValue
import com.example.measureapp.engine.format.MeasureFormatter
import com.example.measureapp.engine.format.Units
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class HistoryFilter(val label: String) { ALL("All"), LINES("Lines"), AREAS("Areas"), HEIGHTS("Heights"), PEOPLE("People") }

enum class HistoryKind(val label: String) { LINE("Line"), AREA("Area"), HEIGHT("Height"), PERSON("Person") }

data class HistoryItem(
    val id: Long,
    val title: String,
    val subtitle: String,
    val value: FormattedValue,
    val kind: HistoryKind,
    val thumbnailPath: String?,
)

data class HistorySection(val header: String, val items: List<HistoryItem>)

/** Turns stored rows into day sections for the History overlay. Pure, so it is unit-tested. */
object HistoryGrouping {

    fun kindOf(type: MeasurementType): HistoryKind = when (type) {
        MeasurementType.POINT_TO_POINT, MeasurementType.PATH, MeasurementType.LEVEL -> HistoryKind.LINE
        MeasurementType.AREA, MeasurementType.RECTANGLE -> HistoryKind.AREA
        MeasurementType.HEIGHT -> HistoryKind.HEIGHT
        MeasurementType.PERSON_HEIGHT -> HistoryKind.PERSON
    }

    fun matches(filter: HistoryFilter, kind: HistoryKind): Boolean = when (filter) {
        HistoryFilter.ALL -> true
        HistoryFilter.LINES -> kind == HistoryKind.LINE
        HistoryFilter.AREAS -> kind == HistoryKind.AREA
        HistoryFilter.HEIGHTS -> kind == HistoryKind.HEIGHT
        HistoryFilter.PEOPLE -> kind == HistoryKind.PERSON
    }

    fun build(
        entities: List<MeasurementEntity>,
        filter: HistoryFilter,
        units: Units,
        zone: ZoneId,
        now: Instant,
        locale: Locale,
    ): List<HistorySection> {
        val today = now.atZone(zone).toLocalDate()
        val time = DateTimeFormatter.ofPattern("h:mm a", locale)
        val sameYear = DateTimeFormatter.ofPattern("MMM d", locale)
        val otherYear = DateTimeFormatter.ofPattern("MMM d, yyyy", locale)
        return entities
            .map { it to kindOf(it.type) }
            .filter { matches(filter, it.second) }
            .sortedByDescending { it.first.timestamp }
            .groupBy { Instant.ofEpochMilli(it.first.timestamp).atZone(zone).toLocalDate() }
            .map { (date, rows) ->
                HistorySection(
                    header = header(date, today, sameYear, otherYear, locale),
                    items = rows.map { (e, kind) ->
                        val clock = time.format(Instant.ofEpochMilli(e.timestamp).atZone(zone))
                        HistoryItem(
                            id = e.id,
                            title = e.label.ifBlank { kind.label },
                            subtitle = if (e.label.isBlank()) clock else "${kind.label} · $clock",
                            value = if (kind == HistoryKind.AREA) MeasureFormatter.area(e.value, units) else MeasureFormatter.distance(e.value, units),
                            kind = kind,
                            thumbnailPath = e.imageUri,
                        )
                    },
                )
            }
    }

    private fun header(date: LocalDate, today: LocalDate, sameYear: DateTimeFormatter, otherYear: DateTimeFormatter, locale: Locale): String = when {
        date == today -> "TODAY"
        date == today.minusDays(1) -> "YESTERDAY"
        date.year == today.year -> sameYear.format(date).uppercase(locale)
        else -> otherYear.format(date).uppercase(locale)
    }
}
