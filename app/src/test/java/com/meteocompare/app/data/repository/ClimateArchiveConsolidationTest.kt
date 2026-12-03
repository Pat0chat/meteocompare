package com.meteocompare.app.data.repository

import com.meteocompare.app.data.remote.dto.ArchiveDailyDto
import com.meteocompare.app.data.remote.dto.ArchiveResponseDto
import com.meteocompare.app.domain.model.DayNormals
import java.time.LocalDate
import kotlin.math.ceil
import org.junit.Assert.*
import org.junit.Test

class ClimateArchiveConsolidationTest {
    private val start = LocalDate.of(2016, 1, 1)
    private val end = LocalDate.of(2025, 12, 31)
    private val days = generateSequence(start) { it.plusDays(1).takeIf { d -> d <= end } }.toList()
    private fun response(dates: List<String>, max: List<Double?>, min: List<Double?>?) =
        ArchiveResponseDto(48.85, 2.35, "Europe/Paris", ArchiveDailyDto(dates, max, min))

    @Test fun `valid archive is bit identical to original arithmetic in source order`() {
        val max = days.mapIndexed { i, _ -> 17.3 + i % 31 / 10.0 }
        val min = days.mapIndexed { i, _ -> 4.7 - i % 19 / 10.0 }
        val payload = response(days.map(LocalDate::toString), max, min)
        // Independent legacy oracle: group by month/day, preserve row order and arithmetic.
        val expected = days.indices.groupBy { DayNormals.key(days[it].monthValue, days[it].dayOfMonth) }
            .toSortedMap().map { (key, indices) ->
                DayNormals(key / 100, key % 100, indices.map { max[it] }.sum() / indices.size,
                    indices.map { min[it] }.sum() / indices.size)
            }
        assertEquals(366, expected.size)
        assertEquals(expected, ClimateArchiveAggregation.aggregate(payload))
        assertEquals(expected, ClimateArchiveAggregation.completeNormals(payload, start, end))
    }

    @Test fun `physical guards reject complete invalid pairs and first valid duplicate wins`() {
        val payload = response(listOf("2020-02-29", "2020-02-29", "2020-02-29", "2024-02-29", "2016-02-29",
            "2017-02-28", "2018-02-28", "2019-02-28", "2020-02-28", "bad"),
            listOf(71.0, 20.0, 50.0, 24.0, 18.0, -101.0, 0.0, 70.0, Double.POSITIVE_INFINITY, 30.0),
            listOf(1.0, 10.0, 40.0, 12.0, 9.0, -102.0, 1.0, -100.0, 0.0, 20.0))
        val normals = ClimateArchiveAggregation.aggregate(payload)
        assertEquals(listOf(DayNormals(2, 28, 70.0, -100.0), DayNormals(2, 29, 62.0 / 3, 31.0 / 3)), normals)
    }

    @Test fun `duplicate rows cannot manufacture thermal coverage at the 95 percent boundary`() {
        val required = ceil(days.size * 0.95).toInt()
        fun data(valid: Int): ArchiveResponseDto {
            val dates = days.map(LocalDate::toString) + List(500) { start.toString() }
            val max = List(days.size) { if (it < valid) 20.0 else 71.0 } + List(500) { 20.0 }
            val min = List(dates.size) { 10.0 }
            return response(dates, max, min)
        }
        assertNull(ClimateArchiveAggregation.completeNormals(data(required - 1), start, end))
        assertNotNull(ClimateArchiveAggregation.completeNormals(data(required), start, end))
    }

    @Test fun `out of period rows and malformed rows do not alter accepted normals`() {
        val clean = response(days.map(LocalDate::toString), List(days.size) { 20.0 }, List(days.size) { 10.0 })
        val extended = response(clean.daily.time + listOf("2015-01-01", "2026-01-01", "bad", "2020-02-30"),
            clean.daily.tempMax + listOf(70.0, 70.0, 60.0, 60.0), clean.daily.tempMin!! + listOf(40.0, 40.0, 30.0, 30.0))
        assertEquals(ClimateArchiveAggregation.completeNormals(clean, start, end), ClimateArchiveAggregation.completeNormals(extended, start, end))
        assertNull(ClimateArchiveAggregation.completeNormals(clean.copy(daily = clean.daily.copy(tempMin = null)), start, end))
        assertNull(ClimateArchiveAggregation.completeNormals(clean.copy(daily = clean.daily.copy(tempMin = listOf(10.0))), start, end))
        assertNull(ClimateArchiveAggregation.completeNormals(clean, end, start))
    }
}
