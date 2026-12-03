package com.meteocompare.app.domain.model

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class OfficialVigilanceStatusTest {
    private val city = City("paris", "Paris", country = "France", latitude = 48.86, longitude = 2.35, countryCode = "FR")
    private val start = Instant.parse("2026-07-15T00:00:00Z")
    private fun h(n: Long) = start.plusSeconds(n * 3600)
    private fun period(a: Instant?, b: Instant?, color: VigilanceColor = VigilanceColor.GREEN,
                       phenomena: List<VigilancePhenomenonAlert> = emptyList()) =
        VigilancePeriod(null, a, b, color, color, null, phenomena)
    private fun forecast(vararg periods: VigilancePeriod) =
        VigilanceForecast("test", "75", false, start, start, start, periods.toList(), start)
    private fun status(f: VigilanceForecast?, end: Instant = h(24)) = officialVigilanceStatus(city, f, start, end)
    @Test fun `loading null stale and empty periods are not all clear`() {
        assertEquals(OfficialVigilanceStatus.LOADING, officialVigilanceStatus(city, null, start, h(24), true))
        assertEquals(OfficialVigilanceStatus.UNAVAILABLE, status(null))
        assertEquals(OfficialVigilanceStatus.STALE, status(forecast(period(start, h(24))).copy(isStale = true)))
        assertEquals(OfficialVigilanceStatus.INCOMPLETE_PERIOD, status(forecast()))
    }
    @Test fun `only continuous coverage permits a green status`() {
        assertEquals(OfficialVigilanceStatus.NO_ALERT, status(forecast(period(start, h(24)))))
        assertEquals(OfficialVigilanceStatus.NO_ALERT, status(forecast(period(h(12), h(24)), period(start, h(12)))))
        assertEquals(OfficialVigilanceStatus.INCOMPLETE_PERIOD, status(forecast(period(start, h(12)), period(h(13), h(24)))))
        assertEquals(OfficialVigilanceStatus.INCOMPLETE_PERIOD, status(forecast(period(start, h(24))), h(240)))
        assertEquals(OfficialVigilanceStatus.INCOMPLETE_PERIOD, status(forecast(period(h(-24), start))))
        assertEquals(OfficialVigilanceStatus.INCOMPLETE_PERIOD, status(forecast(period(null, h(24)))))
    }
    @Test fun `known and undated active alerts never show green`() {
        val alert = VigilancePhenomenonAlert(VigilancePhenomenon.THUNDERSTORMS, VigilanceColor.ORANGE,
            listOf(VigilanceInterval(h(2), h(5), VigilanceColor.ORANGE, VigilanceScope.DEPARTMENT)))
        assertEquals(OfficialVigilanceStatus.ALERT, status(forecast(period(start, h(24), VigilanceColor.ORANGE, listOf(alert)))))
        assertEquals(OfficialVigilanceStatus.ALERT, status(forecast(period(start, h(24), VigilanceColor.ORANGE,
            listOf(alert.copy(intervals = emptyList()))))))
        assertEquals(OfficialVigilanceStatus.INCOMPLETE_PERIOD, status(forecast(period(start, h(24), VigilanceColor.ORANGE))))
        assertEquals(OfficialVigilanceStatus.UNSUPPORTED_LOCATION,
            officialVigilanceStatus(city.copy(countryCode = "PH"), forecast(period(start, h(24))), start, h(24)))
    }
}
