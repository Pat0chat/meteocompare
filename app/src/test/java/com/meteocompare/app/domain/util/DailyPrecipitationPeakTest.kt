package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test

class DailyPrecipitationPeakTest {
    private val day = LocalDate.of(2026, 7, 15)
    private val zone = ZoneId.of("Asia/Manila")
    private val start = day.atStartOfDay(zone).toInstant()
    private fun h(n: Long) = start.plusSeconds(n * 3600)
    private fun hourly(times: List<Instant>, amounts: List<Double?>) = HourlyForecast(times, emptyList(), amounts, emptyList())

    @Test fun `midnight ends previous day and never leaks neighbouring totals`() {
        val series = hourly(listOf(start, h(1), h(24), h(25)), listOf(99.0, 1.0, 18.0, 88.0))
        val peak = series.dailyPrecipitationPeak(day, zone)!!
        assertEquals(18.0, peak.amountMm, 0.0)
        assertEquals(h(23), peak.start)
        assertEquals(h(24), peak.end)
        assertEquals(2, peak.validHours)
        assertFalse(peak.complete)
        assertEquals(88.0, series.dailyPrecipitationPeak(day.plusDays(1), zone)!!.amountMm, 0.0)
    }
    @Test fun `null negative nonfinite missing and duplicate values do not masquerade as valid coverage`() {
        val series = hourly(listOf(h(3), h(2), h(1), h(1), h(4), h(5), h(6), h(7)),
            listOf(Double.NaN, -2.0, 0.0, 99.0, null, Double.POSITIVE_INFINITY, 3.0))
        val peak = series.dailyPrecipitationPeak(day, zone)!!
        assertEquals(3.0, peak.amountMm, 0.0)
        assertEquals(2, peak.validHours)
        assertEquals(24, peak.expectedHours)
        assertNull(hourly(listOf(h(1)), listOf(null)).dailyPrecipitationPeak(day, zone))
        assertEquals(0.0, hourly(listOf(h(1)), listOf(0.0)).dailyPrecipitationPeak(day, zone)!!.amountMm, 0.0)
    }
    @Test fun `day length respects both DST transitions and half hour offsets`() {
        val fixtures = listOf(Triple("Europe/Paris", LocalDate.of(2026, 3, 29), 23),
            Triple("Europe/Paris", LocalDate.of(2026, 10, 25), 25),
            Triple("Asia/Kolkata", day, 24), Triple("Pacific/Chatham", day, 24))
        for ((id, date, expected) in fixtures) {
            val z = ZoneId.of(id)
            val a = date.atStartOfDay(z).toInstant()
            val b = date.plusDays(1).atStartOfDay(z).toInstant()
            assertEquals(expected.toLong(), Duration.between(a, b).toHours())
            val times = (1..expected).map { a.plusSeconds(it * 3600L) }
            val peak = hourly(times, List(expected) { it.toDouble() }).dailyPrecipitationPeak(date, z)!!
            assertTrue(peak.complete)
            assertEquals(expected, peak.validHours)
            assertEquals(b, peak.end)
        }
    }
    @Test fun `median range and contributing model count do not include missing values`() {
        val city = City("el", "El Nido", country = "Philippines", latitude = 11.2, longitude = 119.4, timezone = zone.id)
        fun series(model: WeatherModel, value: Double?) = ForecastSeries(model, hourly(listOf(h(1)), listOf(value)),
            DailyForecast(listOf(day), emptyList(), emptyList(), listOf(24.0), emptyList()))
        val series = listOf(series(WeatherModel.GFS, 2.0), series(WeatherModel.ECMWF, 18.0), series(WeatherModel.ICON_GLOBAL, null))
        val forecast = CityForecast(city, series.associateBy { it.model })
        val peak = forecast.dailyPrecipitationPeak(day, zone)
        assertEquals(2, peak.byModel.size)
        assertEquals(0, peak.completeModels)
        assertEquals(10.0, peak.medianMm!!, 0.0)
        assertEquals(2.0, peak.minMm!!, 0.0)
        assertEquals(18.0, peak.maxMm!!, 0.0)
        assertEquals(18.0, peak.strongest!!.amountMm, 0.0)
        assertNull(forecast.copy(seriesByModel = emptyMap()).dailyPrecipitationPeak(day, zone).medianMm)
    }
    @Test fun `daily and hourly peaks reject the same corrupt samples and use the first duplicate`() {
        val raw = hourly(listOf(start, h(1), h(1), h(2), h(3), h(4)),
            listOf(0.0, null, 90.0, ForecastPhysicalLimits.MAX_PRECIPITATION_MM + 1, 0.0, 12.0))
        val model = WeatherModel.GFS
        val city = City("el", "El Nido", country = "Philippines", latitude = 11.2, longitude = 119.4, timezone = zone.id)
        val series = ForecastSeries(model, raw, DailyForecast(listOf(day), emptyList(), emptyList(), emptyList(), emptyList()))
        val forecast = CityForecast(city, mapOf(model to series))
        val daily = forecast.dailyPrecipitationPeak(day, zone)
        assertEquals(12.0, daily.maxMm!!, 0.0)
        assertEquals(2, daily.byModel.getValue(model).validHours)
        assertNull(forecast.precipitationIntensityForHour(start).maxMm)
        assertNull(forecast.precipitationIntensityForHour(h(1)).maxMm)
        assertEquals(0.0, forecast.precipitationIntensityForHour(h(2)).maxMm!!, 0.0)
        assertEquals(12.0, forecast.precipitationIntensityForHour(h(3)).maxMm!!, 0.0)
    }

    @Test fun `equal precipitation peaks select the earliest hour without increasing coverage`() {
        val series = hourly(listOf(h(4), h(2), h(2), h(1)), listOf(8.0, 8.0, 30.0, 1.0))
        val peak = series.dailyPrecipitationPeak(day, zone)!!
        assertEquals(8.0, peak.amountMm, 0.0)
        assertEquals(h(1), peak.start)
        assertEquals(3, peak.validHours)
    }

    @Test fun `single pass peak matches original sorted reference on varied snapshots`() {
        val random = kotlin.random.Random(125)
        val candidates = listOf(null, -0.0, 0.0, -1.0, 1.0, 9.0, Double.NaN, Double.POSITIVE_INFINITY, 5001.0)
        repeat(400) { run ->
            val times = List(80) { h(random.nextLong(-3, 29)) }.let { if (run % 2 == 0) it.sorted() else it }
            val amounts = List(random.nextInt(0, 81)) { candidates.random(random) }
            val seen = hashSetOf<Instant>()
            val reference = sortedMapOf<Instant, Double>()
            times.forEachIndexed { index, timestamp ->
                if (timestamp > start && timestamp <= h(24) && seen.add(timestamp)) {
                    ForecastPhysicalLimits.precipitation(amounts.getOrNull(index))?.let { reference[timestamp] = it }
                }
            }
            val expected = reference.entries.maxByOrNull { it.value }?.let {
                HourlyPrecipitationPeak(it.value, it.key.minusSeconds(3600), it.key, reference.size, 24)
            }
            assertEquals("fixture $run", expected, hourly(times, amounts).dailyPrecipitationPeak(day, zone))
        }
    }

}
