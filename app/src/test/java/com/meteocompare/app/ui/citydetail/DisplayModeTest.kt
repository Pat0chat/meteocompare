package com.meteocompare.app.ui.citydetail

import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Contrats temporels partagés par la chronologie et les tableaux détaillés. */
class DisplayModeTest {

    @Test
    fun `resolveCityZone falls back to UTC for invalid timezone`() {
        assertEquals("UTC", resolveCityZone("not/a-timezone").id)
        assertEquals("UTC", resolveCityZone(null).id)
        assertEquals("Europe/Paris", resolveCityZone("Europe/Paris").id)
    }

    @Test
    fun `cityLocalDate uses the city timezone and not the device timezone`() {
        val now = Instant.parse("2026-01-01T11:30:00Z")

        assertEquals(LocalDate.parse("2026-01-02"), cityLocalDate("Pacific/Auckland", now))
        assertEquals(LocalDate.parse("2026-01-01"), cityLocalDate("Europe/Paris", now))
    }

    @Test
    fun `cityLocalDate uses UTC when timezone is invalid`() {
        val now = Instant.parse("2026-01-01T23:30:00Z")
        assertEquals(LocalDate.parse("2026-01-01"), cityLocalDate("invalid", now))
    }

    @Test
    fun `past timeline day age is the target date relative to today`() {
        val today = LocalDate.of(2026, 12, 26)
        assertEquals(listOf(3L, 2L, 1L), com.meteocompare.app.domain.model.historicalDates(today, 3)
            .map { pastTimelineDayAge(it, today) })
        assertEquals(listOf(5L, 4L, 3L, 2L, 1L), com.meteocompare.app.domain.model.historicalDates(today, 5)
            .map { pastTimelineDayAge(it, today) })
        assertNull(pastTimelineDayAge(today, today))
        assertNull(pastTimelineDayAge(today.plusDays(1), today))
        assertEquals(2L, pastTimelineDayAge(LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 2)))
    }

    @Test
    fun `past timeline ages follow local midnight even across timezone and DST differences`() {
        val now = Instant.parse("2026-03-29T22:30:00Z")
        val date = LocalDate.of(2026, 3, 29)
        assertEquals(1L, pastTimelineDayAge(date, cityLocalDate("Europe/Paris", now)))
        assertNull(pastTimelineDayAge(date, cityLocalDate("UTC", now)))
        // The spring transition day is 23 hours long, but still one civil day.
        val today = cityLocalDate("Europe/Paris", Instant.parse("2026-03-29T22:00:00Z"))
        assertEquals(1L, pastTimelineDayAge(date, today))
    }

    @Test
    fun `hourly horizon starts at the current city hour and spans 24 hours`() {
        val now = Instant.parse("2026-07-24T18:37:20Z")
        val (start, endExclusive) = computeHourlyHorizon("Europe/Paris", now)

        assertEquals(Instant.parse("2026-07-24T18:00:00Z"), start)
        assertEquals(Instant.parse("2026-07-25T18:00:00Z"), endExclusive)
    }
}
