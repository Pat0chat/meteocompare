package com.meteocompare.app.domain.model

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class HistoricalWeatherTest {
    private val today = LocalDate.of(2026, 12, 11)
    private fun pair(days: Long, value: Double, ref: Double?, lead: Int = 1, issue: Long = 1,
                     source: HistoricalSource = HistoricalSource.ARCHIVE_REFERENCE) =
        HistoricalPair("GFS", "TEMPERATURE", today.minusDays(days).toString(), lead, value, ref, issue, referenceSource = source)

    @Test fun `dates are past civil days with no today or future`() {
        assertEquals(emptyList<LocalDate>(), historicalDates(today, 0))
        assertEquals(listOf(today.minusDays(3), today.minusDays(2), today.minusDays(1)), historicalDates(today, 3))
        assertEquals(5, historicalDates(today, 5).size)
        assertEquals(LocalDate.of(2024, 2, 29), historicalDates(LocalDate.of(2024, 3, 1), 3).last())
    }

    @Test fun `accuracy excludes other leads missing and provisional values and deduplicates dates`() {
        val rows = listOf(pair(1, 15.0, 12.0, issue = 1), pair(1, 14.0, 12.0, issue = 2),
            pair(2, 9.0, 12.0), pair(3, 100.0, null), pair(4, 20.0, 10.0, lead = 3),
            pair(5, 20.0, 0.0, source = HistoricalSource.RECENT_MODEL_ESTIMATE), pair(8, 12.0, 12.0), pair(0, 40.0, 0.0))
        val week = historicalAccuracy(rows, today, 7, 1).single()
        assertEquals(2, week.count)
        assertEquals(2.5, week.meanAbsoluteError, 0.0)
        assertEquals(-0.5, week.bias, 0.0)
        assertEquals(3, historicalAccuracy(rows, today, 30, 1).single().count)
        assertEquals(1, historicalAccuracy(rows, today, 7, 3).single().count)
    }

    @Test fun `zero is valid but provisional history never becomes reference`() {
        val date = today.minusDays(1).toString()
        assertEquals(0.0, HistoricalDay(date, HistoricalSource.ARCHIVE_REFERENCE, precipitation = 0.0).reference("PRECIPITATION"))
        assertNull(HistoricalDay(date, HistoricalSource.RECENT_MODEL_ESTIMATE, precipitation = 0.0).reference("PRECIPITATION"))
        assertNull(pair(1, 10.0, 12.0, source = HistoricalSource.RECENT_MODEL_ESTIMATE).error)
    }

    @Test fun `cache uses bounded TTL and date window`() {
        val dates = historicalDates(today, 3)
        val rows = dates.map { HistoricalDay(it.toString(), HistoricalSource.ARCHIVE_REFERENCE, tempMax = 10.0) }
        val last = dates.last().toString()
        assertTrue(historicalCacheFresh(last, 3, 0, 23 * 3600000L, dates, rows))
        assertFalse(historicalCacheFresh(last, 3, 0, 24 * 3600000L, dates, rows))
        assertFalse(historicalCacheFresh(last, 3, 0, 6 * 3600000L, dates, rows.dropLast(1)))
        assertFalse(historicalCacheFresh(last, 3, 0, 1, historicalDates(today.plusDays(1), 3), rows))
        assertFalse(historicalCacheFresh(last, 3, 100, 99, dates, rows))
        assertFalse(historicalCacheFresh(last, 3, 0, 1, historicalDates(today, 5), rows))
    }
}
