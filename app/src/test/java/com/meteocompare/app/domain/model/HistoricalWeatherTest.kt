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

    @Test fun `per day coverage survives expanding the window and midnight`() {
        val dates = historicalDates(today, 3)
        val attempts = dates.associate { it.toString() to HistoricalAttempt(0, HISTORY_COMPLETE_TTL) }
        assertEquals(historicalDates(today, 5).take(2), missingHistoryDates(historicalDates(today, 5), attempts, 1))
        assertEquals(listOf(today), missingHistoryDates(historicalDates(today.plusDays(1), 3), attempts, 1))
        assertTrue(missingHistoryDates(dates, attempts, 23 * 3600000L).isEmpty())
        assertEquals(dates, missingHistoryDates(dates, attempts, 24 * 3600000L))
        assertEquals(dates, missingHistoryDates(dates, attempts, -1))
        assertFalse(HistoricalAttempt(0, HISTORY_PARTIAL_TTL).fresh(6 * 3600000L))
        assertFalse(HistoricalAttempt(0, HISTORY_FAILURE_TTL).fresh(120000))
    }

    @Test fun `missing ranges never request already covered days`() {
        val days = historicalDates(today, 5)
        assertEquals(listOf(days.take(2), days.takeLast(1)), historyRanges(listOf(days[4], days[0], days[1], days[0])))
    }

    @Test fun `archive merge retains full fields and never mixes provisional values`() {
        val date = today.minusDays(1).toString()
        val full = HistoricalDay(date, HistoricalSource.ARCHIVE_REFERENCE, tempMax = 12.0, tempMin = 5.0,
            precipitation = 0.0, wind = 15.0, gust = 30.0, sunshineSeconds = 1200.0, weatherCode = 3, fetchedAtEpochMs = 1,
            apparentMax = 11.0, apparentMin = 4.0, cloudCoverPercent = 40, humidityPercent = 70,
            dewPointC = 3.0, pressureHpa = 1013.0, windDirectionDeg = 90, precipitationPeakMm = 0.0)
        val partial = HistoricalDay(date, HistoricalSource.ARCHIVE_REFERENCE, tempMax = 13.0, fetchedAtEpochMs = 2)
        val provisional = HistoricalDay(date, HistoricalSource.RECENT_MODEL_ESTIMATE, tempMax = 42.0, fetchedAtEpochMs = 3)
        val merged = mergeHistoricalDays(listOf(full, provisional), listOf(partial))
        assertEquals(2, merged.size)
        val archive = merged.first { it.source == HistoricalSource.ARCHIVE_REFERENCE }
        assertTrue(archive.completeDaily())
        assertEquals(13.0, archive.tempMax)
        assertEquals(5.0, archive.tempMin)
        assertEquals(70, archive.humidityPercent)
        assertEquals(0.0, archive.precipitationPeakMm)
        assertEquals(0.0, archive.precipitation)
        assertEquals(42.0, merged.first { it.source == HistoricalSource.RECENT_MODEL_ESTIMATE }.tempMax)
    }

    @Test fun `previous runs plan uses exact model date variable and lead coverage`() {
        val dates = historicalDates(today, 3)
        val model = WeatherModel.GFS
        val complete = dates.flatMap { date -> (1..7).flatMap { lead -> BiasVariable.entries.map { variable -> HistoricalForecastCell(model, date, variable, lead) } } }.toSet()
        assertTrue(missingPreviousRuns(listOf(model), dates, complete).isEmpty())
        val missing = HistoricalForecastCell(model, dates[1], BiasVariable.PRECIPITATION, 3)
        assertEquals(mapOf(model to listOf(dates[1]), WeatherModel.ECMWF to dates), missingPreviousRuns(listOf(model, WeatherModel.ECMWF), dates, complete - missing))
    }

    @Test fun `combined statistics match individual windows`() {
        val rows = (1L..30L).map { pair(it, 12.0 + it % 4, 12.0) }
        val (week, month) = historicalAccuracies(rows, today, 1)
        assertEquals(historicalAccuracy(rows, today, 7, 1), week)
        assertEquals(historicalAccuracy(rows, today, 30, 1), month)
        assertEquals(7, week.single().count)
        assertEquals(30, month.single().count)
    }
}
