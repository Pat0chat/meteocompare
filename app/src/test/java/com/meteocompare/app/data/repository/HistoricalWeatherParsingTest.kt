package com.meteocompare.app.data.repository

import com.meteocompare.app.data.remote.dto.*
import com.meteocompare.app.domain.model.HistoricalSource
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class HistoricalWeatherParsingTest {
    @Test fun `archive keeps zeros and rejects invalid duplicate or out of range days`() {
        val date = LocalDate.of(2026, 12, 10)
        val response = ArchiveResponseDto(48.85, 2.35, "Europe/Paris", ArchiveDailyDto(
            listOf("2026-12-10", "2026-12-09", "2026-12-09", "2026-12-11"),
            listOf(12.0, 11.0, 12.0, 14.0), listOf(7.0), listOf(0.0), listOf(20.0),
            gustMax = listOf(15.0), sunshineDuration = listOf(90000.0), weatherCode = listOf(3)))
        val row = parseHistory(response, listOf(date.minusDays(1), date), HistoricalSource.ARCHIVE_REFERENCE).single()
        assertEquals(0.0, row.precipitation)
        assertNull(row.gust)
        assertNull(row.sunshineSeconds)
        assertEquals(3, row.weatherCode)
        assertEquals(date.toString(), row.date)
    }
    @Test fun `enriched archive maps measurements without inventing forecast diagnostics`() {
        val date = LocalDate.of(2026, 12, 10)
        val response = ArchiveResponseDto(48.85, 2.35, "Europe/Paris", ArchiveDailyDto(
            listOf(date.toString()), listOf(12.0), listOf(7.0),
            apparentMax = listOf(11.0), apparentMin = listOf(4.0),
            cloudCoverMean = listOf(70.4), humidityMean = listOf(0.0),
            dewPointMean = listOf(3.0), pressureMean = listOf(1013.0), windDirection = listOf(270.0),
            uvIndexMax = listOf(3.0), capeMax = listOf(0.0)),
            utcOffsetSeconds = 3600,
            hourly = ArchiveHourlyDto((0..24).map { date.atStartOfDay().plusHours(it.toLong()).toString() },
                (0..24).map { if (it == 0) 99.0 else if (it == 24) 8.0 else 0.0 }))
        val archive = parseHistory(response, listOf(date), HistoricalSource.ARCHIVE_REFERENCE).single()
        assertEquals(11.0, archive.apparentMax)
        assertEquals(4.0, archive.apparentMin)
        assertEquals(70, archive.cloudCoverPercent)
        assertEquals(0, archive.humidityPercent)
        assertEquals(3.0, archive.dewPointC)
        assertEquals(1013.0, archive.pressureHpa)
        assertEquals(270, archive.windDirectionDeg)
        assertEquals(8.0, archive.precipitationPeakMm)
        assertNull(archive.uvIndex)
        assertNull(archive.capeMax)
        val recent = parseHistory(response, listOf(date), HistoricalSource.RECENT_MODEL_ESTIMATE).single()
        assertEquals(3.0, recent.uvIndex)
        assertEquals(0.0, recent.capeMax)
    }

    @Test fun `invalid extended readings and incomplete peak stay unknown`() {
        val date = LocalDate.of(2026, 12, 10)
        val response = ArchiveResponseDto(48.85, 2.35, "UTC", ArchiveDailyDto(
            listOf(date.toString()), listOf(10.0), apparentMax = listOf(2.0), apparentMin = listOf(3.0),
            cloudCoverMean = listOf(101.0), humidityMean = listOf(Double.NaN), dewPointMean = listOf(11.0),
            pressureMean = listOf(700.0), windDirection = listOf(-1.0), uvIndexMax = listOf(-1.0), capeMax = listOf(-1.0)),
            utcOffsetSeconds = 0,
            hourly = ArchiveHourlyDto((0..23).map { date.atTime(it, 0).toString() }, List(24) { 0.0 }))
        val day = parseHistory(response, listOf(date), HistoricalSource.RECENT_MODEL_ESTIMATE).single()
        assertNull(day.apparentMax); assertNull(day.apparentMin)
        assertNull(day.cloudCoverPercent); assertNull(day.humidityPercent); assertNull(day.dewPointC)
        assertNull(day.pressureHpa); assertNull(day.windDirectionDeg); assertNull(day.uvIndex); assertNull(day.capeMax)
        assertNull(day.precipitationPeakMm)
    }

    @Test fun `peak uses actual civil day including DST and requires all hours`() {
        val zone = java.time.ZoneId.of("Europe/Paris")
        for (date in listOf(LocalDate.of(2026, 3, 29), LocalDate.of(2026, 10, 25))) {
            val start = date.atStartOfDay(zone).toInstant()
            val end = date.plusDays(1).atStartOfDay(zone).toInstant()
            val values = generateSequence(start.plusSeconds(3600)) { it.plusSeconds(3600) }
                .takeWhile { it <= end }.associateWith { if (it == end) 4.0 else 0.0 }
            assertEquals(4.0, historicalPrecipitationPeak(date, zone, values))
            assertNull(historicalPrecipitationPeak(date, zone, values - end))
        }
    }
}
