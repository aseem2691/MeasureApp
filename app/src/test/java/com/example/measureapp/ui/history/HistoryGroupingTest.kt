package com.example.measureapp.ui.history

import com.example.measureapp.data.local.entities.MeasurementEntity
import com.example.measureapp.data.models.MeasurementType
import com.example.measureapp.data.models.UnitType
import com.example.measureapp.engine.format.Units
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

class HistoryGroupingTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = LocalDateTime.of(2026, 10, 4, 15, 0).atZone(zone).toInstant()

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private fun entity(id: Long, type: MeasurementType, value: Float, ts: Long, label: String = "", image: String? = null) =
        MeasurementEntity(id = id, type = type, value = value, unit = UnitType.METRIC, label = label, imageUri = image, timestamp = ts)

    private val rows = listOf(
        entity(1, MeasurementType.POINT_TO_POINT, 0.21f, at(2026, 10, 4, 14, 41), label = "Notebook", image = "/t/1.jpg"),
        entity(2, MeasurementType.AREA, 0.86f, at(2026, 10, 4, 14, 38)),
        entity(3, MeasurementType.HEIGHT, 2.03f, at(2026, 10, 3, 18, 12), label = "Doorway"),
        entity(4, MeasurementType.PERSON_HEIGHT, 1.78f, at(2025, 9, 30, 17, 58)),
    )

    @Test fun groupsByDayNewestFirst() {
        val sections = HistoryGrouping.build(rows, HistoryFilter.ALL, Units.METRIC, zone, now, Locale.US)
        assertEquals(listOf("TODAY", "YESTERDAY", "SEP 30, 2025"), sections.map { it.header })
        val first = sections[0].items[0]
        assertEquals("Notebook", first.title)
        assertEquals("Line · 2:41 PM", first.subtitle)
        assertEquals("21.0 cm", first.value.text)
        assertEquals("/t/1.jpg", first.thumbnailPath)
        val area = sections[0].items[1]
        assertEquals("Area", area.title)
        assertEquals("2:38 PM", area.subtitle)
        assertEquals("8600 cm²", area.value.text)
    }

    @Test fun filtersByKind() {
        val heights = HistoryGrouping.build(rows, HistoryFilter.HEIGHTS, Units.METRIC, zone, now, Locale.US)
        assertEquals(listOf(3L), heights.flatMap { it.items }.map { it.id })
        val people = HistoryGrouping.build(rows, HistoryFilter.PEOPLE, Units.METRIC, zone, now, Locale.US)
        assertEquals(listOf(4L), people.flatMap { it.items }.map { it.id })
    }

    @Test fun formatsInCurrentUnits() {
        val sections = HistoryGrouping.build(rows, HistoryFilter.HEIGHTS, Units.IMPERIAL, zone, now, Locale.US)
        assertEquals("6′ 8″", sections[0].items[0].value.text)
    }

    @Test fun sameYearDatesOmitTheYear() {
        val older = listOf(entity(9, MeasurementType.POINT_TO_POINT, 1f, at(2026, 9, 28, 9, 5)))
        assertEquals("SEP 28", HistoryGrouping.build(older, HistoryFilter.ALL, Units.METRIC, zone, now, Locale.US)[0].header)
    }
}
