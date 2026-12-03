package com.meteocompare.app.ui.citydetail

import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.util.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class TimelineAdaptationDataTest {
    private val date = LocalDate.of(2026, 7, 15)
    private fun fixture(zone: ZoneId, date: LocalDate = this.date): CityForecast {
        val start = date.atStartOfDay(zone).toInstant()
        val times = List(3) { start.plusSeconds(it * 3600L) }
        fun model(model: WeatherModel, rain: List<Double?>, cape: List<Double?>, codes: List<Int?> = emptyList()) =
            ForecastSeries(model, HourlyForecast(times, listOf(20.0, 21.0, null), rain, emptyList(), weatherCode = codes, cape = cape),
                DailyForecast(listOf(date), listOf(24.0), listOf(16.0), listOf(30.0), listOf(5.0)))
        val a = model(WeatherModel.GFS, listOf(99.0, 2.0, 24.0), listOf(1000.0, 3000.0, null))
        val b = model(WeatherModel.ECMWF, listOf(99.0, 8.0, 0.0), listOf(3000.0, 0.0, null))
        val c = model(WeatherModel.ICON_EU, listOf(null, null, -1.0), listOf(null, Double.NaN, null), listOf(95, null, null))
        return CityForecast(City("fixture", "Fixture", country = "Test", latitude = 0.0, longitude = 0.0, timezone = zone.id),
            listOf(a,b,c).associateBy { it.model })
    }

    @Test fun `hourly and daily readings distinguish max across models from median of daily maxima`() {
        val zone = ZoneId.of("Asia/Manila")
        val forecast = fixture(zone)
        val start = date.atStartOfDay(zone).toInstant()
        val hourly = emptyList<SimplifiedTimelinePoint>().withAdaptationMetrics(forecast, DisplayMode.HOURLY, start)
        val first = hourly.first()
        assertEquals(start, first.instant)
        assertEquals(AdaptationReading(8.0, 2.0, 8.0, 2), first.adaptationReading(DisplayMode.HOURLY, AdaptationMetric.RAIN_PEAK))
        assertEquals(AdaptationReading(2000.0, 1000.0, 3000.0, 2), first.adaptationReading(DisplayMode.HOURLY, AdaptationMetric.CAPE))
        assertEquals(ConvectiveSignal.THUNDERSTORM_CODE, first.convectivePotential!!.strongestSignal!!.signal)
        assertEquals(mapOf(WeatherModel.GFS to 1000.0, WeatherModel.ECMWF to 3000.0), first.convectivePotential.peakCape!!.capeByModel)
        assertEquals(24.0, hourly[1].precipitationPeak!!.maxMm!!, 0.0)
        val daily = emptyList<SimplifiedTimelinePoint>().withAdaptationMetrics(forecast, DisplayMode.DAILY, start).single()
        assertEquals(AdaptationReading(16.0, 8.0, 24.0, 2), daily.adaptationReading(DisplayMode.DAILY, AdaptationMetric.RAIN_PEAK))
        assertEquals(2000.0, daily.convectivePotential!!.peakCape!!.capeMedian!!, 0.0)
        assertEquals(0, daily.precipitationPeak!!.completeModels)
    }

    @Test fun `all existing consensus and condition fields survive display enrichment`() {
        val zone = ZoneId.of("UTC")
        val forecast = fixture(zone)
        val start = date.atStartOfDay(zone).toInstant()
        for (mode in DisplayMode.entries) {
            val original = buildSimplifiedTimeline(forecast, mode, start)
            val enriched = original.withAdaptationMetrics(forecast, mode, start)
            original.forEach { point ->
                val actual = enriched.single { sameTimelinePoint(it, point) }
                assertEquals(point, actual.copy(precipitationPeak = null, convectivePotential = null))
            }
            assertTrue(original.all { it.precipitationPeak == null && it.convectivePotential == null })
        }
    }

    @Test fun `diagnostics retain correct local grid in thirteen climates and repeated DST hours`() {
        val zones = listOf("Europe/Paris", "Asia/Manila", "Asia/Bangkok", "Europe/Oslo", "America/Phoenix",
            "Australia/Sydney", "Asia/Tokyo", "Asia/Kolkata", "Europe/Zurich", "Europe/Prague",
            "Pacific/Auckland", "Pacific/Honolulu", "America/Cayenne")
        for (id in zones) {
            val zone = ZoneId.of(id)
            val start = date.atStartOfDay(zone).toInstant()
            val forecast = fixture(zone)
            val hourly = emptyList<SimplifiedTimelinePoint>().withAdaptationMetrics(forecast, DisplayMode.HOURLY, start)
            assertEquals(id, start, hourly.first().instant)
            assertEquals(id, 8.0, hourly.first().precipitationPeak!!.maxMm!!, 0.0)
            assertEquals(id, start.plusSeconds(3600), hourly[1].instant)
            val daily = emptyList<SimplifiedTimelinePoint>().withAdaptationMetrics(forecast, DisplayMode.DAILY, start).single()
            assertEquals(id, date, daily.date)
            assertEquals(id, 24.0, daily.precipitationPeak!!.maxMm!!, 0.0)
        }
        val zone = ZoneId.of("Europe/Paris")
        val dstDate = LocalDate.of(2026, 10, 25)
        val forecast = fixture(zone, dstDate)
        // Move data into the two real 02:00 slots (different UTC offsets).
        val start = Instant.parse("2026-10-25T00:00:00Z")
        val shifted = forecast.copy(seriesByModel = forecast.seriesByModel.mapValues { (_, series) ->
            series.copy(hourly = series.hourly.copy(timestamps = List(3) { start.plusSeconds(it * 3600L) }))
        })
        val hours = emptyList<SimplifiedTimelinePoint>().withAdaptationMetrics(shifted, DisplayMode.HOURLY, start)
        assertEquals(2, hours[0].instant!!.atZone(zone).hour)
        assertEquals(2, hours[1].instant!!.atZone(zone).hour)
        assertNotEquals(hours[0].instant, hours[1].instant)
        assertEquals(24.0, hours[1].precipitationPeak!!.maxMm!!, 0.0)
    }

    @Test fun `missing next accumulation never uses preceding value and zero remains present`() {
        val zone = ZoneId.of("UTC")
        val start = date.atStartOfDay(zone).toInstant()
        val forecast = fixture(zone)
        val source = forecast.seriesByModel.getValue(WeatherModel.GFS)
        val missing = forecast.copy(seriesByModel = mapOf(source.model to source.copy(hourly = source.hourly.copy(
            timestamps = listOf(start, start.plusSeconds(7200)), precipitation = listOf(99.0, 0.0), cape = emptyList()))))
        assertNull(missing.precipitationIntensityForHour(start).maxMm)
        val zero = forecast.copy(seriesByModel = mapOf(source.model to source.copy(hourly = source.hourly.copy(precipitation = listOf(99.0, 0.0)))))
        assertEquals(0.0, zero.precipitationIntensityForHour(start).maxMm!!, 0.0)
        assertNull(zero.precipitationIntensityForHour(start.plusSeconds(3600)).maxMm)
        assertNull(SimplifiedTimelinePoint().adaptationReading(DisplayMode.HOURLY, AdaptationMetric.CAPE).value)
    }

    @Test fun `graph geometry uses common scale and canonical units`() {
        assertEquals(0.5f, adaptationFraction(0.0, -5.0, 5.0))
        assertEquals(0f, adaptationFraction(-10.0, -5.0, 5.0))
        assertEquals(1f, adaptationFraction(10.0, -5.0, 5.0))
        val zone = ZoneId.of("UTC")
        val points = emptyList<SimplifiedTimelinePoint>().withAdaptationMetrics(fixture(zone), DisplayMode.HOURLY, date.atStartOfDay(zone).toInstant())
        assertEquals(24.0, adaptationScale(points, AdaptationMetric.RAIN_PEAK), 0.0)
        assertEquals(3000.0, adaptationScale(points, AdaptationMetric.CAPE), 0.0)
        val imperial = WeatherUnits(UnitSystem.IMPERIAL)
        assertEquals("1.00 in/h", imperial.format(25.4, WeatherUnit.PRECIPITATION_RATE, 1, Locale.US))
        assertEquals("+9.0 °F", imperial.signedDelta(5.0, WeatherUnit.TEMPERATURE, 1, Locale.US))
    }
}
