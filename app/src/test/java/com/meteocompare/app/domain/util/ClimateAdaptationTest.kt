package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class ClimateAdaptationTest {
    private val date = LocalDate.of(2026, 7, 23)
    private val city = City("x", "Test", country = "Test", latitude = 0.0, longitude = 0.0, timezone = "UTC")
    private val start = date.atStartOfDay(ZoneId.of("UTC")).toInstant()
    private fun normals(max: Double = 30.0, min: Double = 23.0) = mapOf(723 to DayNormals(7, 23, max, min))
    private fun series(model: WeatherModel, max: Double? = 31.0, min: Double? = 24.0,
        cape: List<Double?> = emptyList(), rain: List<Double?> = emptyList(), code: List<Int?> = emptyList(),
        times: List<Instant> = listOf(start, start.plusSeconds(3600))) = ForecastSeries(model,
        HourlyForecast(times, emptyList(), rain, emptyList(), weatherCode = code, cape = cape),
        DailyForecast(listOf(date), listOf(max), listOf(min), emptyList(), emptyList()))
    private fun forecast(vararg series: ForecastSeries) = CityForecast(city, series.associateBy { it.model })

    @Test fun `same absolute temperature has different local anomaly`() {
        val f = forecast(series(WeatherModel.GFS), series(WeatherModel.ECMWF, 33.0, 26.0))
        val tropical = f.dailyThermalAnomalies(date, normals())!!
        val temperate = f.dailyThermalAnomalies(date, normals(24.0, 15.0))!!
        assertEquals(2.0, tropical.max!!.deltaC, 0.0)
        assertEquals(ThermalAnomalyBand.NEAR_REFERENCE, tropical.max.band)
        assertEquals(8.0, temperate.max!!.deltaC, 0.0)
        assertEquals(ThermalAnomalyBand.MUCH_WARMER, temperate.max.band)
        assertEquals(2, temperate.max.modelCount)
        assertEquals(10.0, temperate.min!!.deltaC, 0.0)
    }

    @Test fun `anomaly bands include boundaries and retain signs`() {
        val expected = mapOf(-5.0 to ThermalAnomalyBand.MUCH_COOLER, -3.0 to ThermalAnomalyBand.COOLER,
            0.0 to ThermalAnomalyBand.NEAR_REFERENCE, 3.0 to ThermalAnomalyBand.WARMER, 5.0 to ThermalAnomalyBand.MUCH_WARMER)
        expected.forEach { (delta, band) -> assertEquals(band, ThermalAnomaly(20 + delta, 20.0, 1).band) }
    }

    @Test fun `missing or invalid normals and date mismatch do not invent anomalies`() {
        val f = forecast(series(WeatherModel.GFS))
        assertNull(f.dailyThermalAnomalies(date, null))
        assertNull(f.dailyThermalAnomalies(date, normals(Double.NaN)))
        assertNull(f.dailyThermalAnomalies(date, normals(15.0, 25.0)))
        assertNull(f.dailyThermalAnomalies(date.plusDays(1), normals()))
        assertNull(warmAnomalyAboveDailyMax(date, 31.0, emptyMap()))
        assertEquals(1.0, warmAnomalyAboveDailyMax(date, 31.0, normals())!!, 0.0)
    }

    @Test fun `min and max use independent valid counts and discard reversed pairs`() {
        val f = forecast(series(WeatherModel.GFS, 32.0, null), series(WeatherModel.ECMWF, 20.0, 40.0))
        val result = f.dailyThermalAnomalies(date, normals())!!
        assertEquals(1, result.max!!.modelCount)
        assertNull(result.min)
    }

    @Test fun `CAPE missing invalid and zero are distinct and do not exclude model`() {
        val f = forecast(series(WeatherModel.GFS, cape = listOf(0.0, -1.0)),
            series(WeatherModel.ECMWF, cape = listOf(null, Double.NaN)))
        val hours = f.convectiveHours(start, start.plusSeconds(7200))
        assertEquals(1, hours.size)
        assertEquals(0.0, hours.single().capeMedian!!, 0.0)
        assertEquals(1, hours.single().capeModelCount)
        assertEquals(2, hours.single().modelCount)
        assertEquals(ConvectiveSignal.NO_ELEVATED_SIGNAL, hours.single().signal)
        assertNull(ForecastPhysicalLimits.cape(20_001.0))
    }

    @Test fun `CAPE and precipitation must belong to the same model and following hour`() {
        val dryUnstable = series(WeatherModel.GFS, cape = listOf(1600.0, 0.0), rain = listOf(3.0, 0.0))
        val wetStable = series(WeatherModel.ECMWF, cape = listOf(0.0, 0.0), rain = listOf(0.0, 5.0))
        val a = forecast(dryUnstable, wetStable).convectiveHours(start, start.plusSeconds(3600)).single()
        assertEquals(ConvectiveSignal.INSTABILITY, a.signal)
        assertEquals(800.0, a.capeMedian!!, 0.0)
        assertEquals(0, a.coLocatedWetModelCount)
        assertEquals(1, a.unstablePrecipitationModelCount)
        val b = forecast(dryUnstable.copy(hourly = dryUnstable.hourly.copy(precipitation = listOf(0.0, 1.0))), wetStable)
            .convectiveHours(start, start.plusSeconds(3600)).single()
        assertEquals(ConvectiveSignal.INSTABILITY_AND_PRECIPITATION, b.signal)
        assertEquals(1, b.coLocatedWetModelCount)
        assertEquals(1, b.unstablePrecipitationModelCount)
        val missing = forecast(dryUnstable.copy(hourly = dryUnstable.hourly.copy(precipitation = emptyList())))
            .convectiveHours(start, start.plusSeconds(3600)).single()
        assertEquals(0, missing.unstablePrecipitationModelCount)
        assertEquals(ConvectiveSignal.INSTABILITY, missing.signal)
    }

    @Test fun `weather codes retain thunderstorm signal even without CAPE`() {
        val f = forecast(series(WeatherModel.GFS, code = listOf(95, null)), series(WeatherModel.ECMWF, code = listOf(0, 0)))
        val result = f.dailyConvectivePotential(date, ZoneId.of("UTC"))
        assertNull(result.peakCape)
        assertEquals(ConvectiveSignal.THUNDERSTORM_CODE, result.strongestSignal!!.signal)
        assertEquals(1, result.strongestSignal.thunderstormModelCount)
        assertEquals(2, result.strongestSignal.weatherCodeModelCount)
    }

    @Test fun `peak median uses simultaneous samples and strongest signal may occur later`() {
        val f = forecast(series(WeatherModel.GFS, cape = listOf(3000.0, 1000.0), code = listOf(0, 95)),
            series(WeatherModel.ECMWF, cape = listOf(1000.0, 0.0)))
        val result = f.dailyConvectivePotential(date, ZoneId.of("UTC"))
        assertEquals(start, result.peakCape!!.instant)
        assertEquals(2000.0, result.peakCape.capeMedian!!, 0.0)
        assertEquals(start.plusSeconds(3600), result.strongestSignal!!.instant)
    }

    @Test fun `local civil day includes both repeated DST hours and excludes next midnight`() {
        val zone = ZoneId.of("Europe/Paris")
        val day = LocalDate.of(2026, 10, 25)
        val begin = day.atStartOfDay(zone).toInstant()
        val times = (0..25).map { begin.plusSeconds(it * 3600L) }
        val f = forecast(series(WeatherModel.GFS, times = times, cape = List(26) { it.toDouble() * 100 }))
        val result = f.dailyConvectivePotential(day, zone)
        assertEquals(2400.0, result.peakCape!!.capeMedian!!, 0.0)
        assertEquals(25, f.convectiveHours(begin, day.plusDays(1).atStartOfDay(zone).toInstant()).size)
    }
    @Test fun `compact CAPE reads only the selected hour including zero and missing hours`() {
        val f = forecast(series(WeatherModel.GFS, cape = listOf(0.0, 2400.0)))
        val hours = f.convectiveHours(start, start.plusSeconds(10800))
        assertEquals(0.0, hours.capeReadingAt(start)!!, 0.0)
        assertEquals(2400.0, hours.capeReadingAt(start.plusSeconds(3600))!!, 0.0)
        assertNull(hours.capeReadingAt(start.plusSeconds(7200)))
        assertNull(hours.capeReadingAt(start.minusSeconds(3600)))
    }

    @Test fun `compact CAPE distinguishes both repeated local hours and WMO-only hour`() {
        val zone = ZoneId.of("Europe/Paris")
        val begin = LocalDate.of(2026, 10, 25).atStartOfDay(zone).toInstant()
        val times = (0..4).map { begin.plusSeconds(it * 3600L) }
        val f = forecast(series(WeatherModel.GFS, times = times, cape = listOf(0.0, 0.0, 1200.0, 2200.0, null),
            code = listOf(0, 0, 0, 0, 95)))
        val hours = f.convectiveHours(begin, begin.plusSeconds(18000))
        assertEquals(times[2].atZone(zone).toLocalTime(), times[3].atZone(zone).toLocalTime())
        assertEquals(1200.0, hours.capeReadingAt(times[2])!!, 0.0)
        assertEquals(2200.0, hours.capeReadingAt(times[3])!!, 0.0)
        assertNull(hours.capeReadingAt(times[4]))
    }
    @Test fun `convection does not use a later rain accumulation across a missing hour`() {
        val f = forecast(series(WeatherModel.GFS, cape = listOf(2000.0, 2000.0),
            rain = listOf(0.0, 10.0), times = listOf(start, start.plusSeconds(7200))))
        val first = f.convectiveHours(start, start.plusSeconds(3600)).single()
        assertEquals(ConvectiveSignal.INSTABILITY, first.signal)
        assertEquals(0, first.unstablePrecipitationModelCount)
        assertEquals(0, first.coLocatedWetModelCount)
    }
}
