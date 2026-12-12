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
}
