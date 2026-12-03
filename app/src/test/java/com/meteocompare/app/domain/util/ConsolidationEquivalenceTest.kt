package com.meteocompare.app.domain.util

import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.usecase.ForecastConsensus
import com.meteocompare.app.domain.usecase.ForecastEngineV3
import java.time.LocalDate
import java.time.ZoneId
import java.util.LinkedList
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class ConsolidationEquivalenceTest {
    private val date = LocalDate.of(2028, 2, 29)
    private val city = City("test", "Test", country = "Test", latitude = 0.0, longitude = 0.0, timezone = "UTC")
    private val models = listOf(WeatherModel.GFS, WeatherModel.ECMWF, WeatherModel.ICON_GLOBAL)
    private fun series(model: WeatherModel, max: Double?, min: Double?) = ForecastSeries(model,
        HourlyForecast(emptyList(), emptyList(), emptyList(), emptyList()),
        DailyForecast(listOf(date), listOf(max), listOf(min), emptyList(), emptyList()))
    private fun forecast(vararg rows: ForecastSeries) = CityForecast(city, rows.associateBy { it.model })
    private val normal = DayNormals(2, 29, 20.0, 10.0)
    private val normals = mapOf(normal.key to normal)

    @Test fun `daily lookup matches first linear match and handles copies`() {
        val dates = listOf(date.plusDays(1), date, date.minusDays(1), date)
        for (list in listOf(dates, dates.sorted(), LinkedList(dates), emptyList())) {
            val daily = DailyForecast(list, emptyList(), emptyList(), emptyList(), emptyList())
            for (offset in -3L..3L) assertEquals(list.indexOf(date.plusDays(offset)), daily.indexOfDate(date.plusDays(offset)))
            assertEquals(0, daily.copy(dates = listOf(date)).indexOfDate(date))
        }
    }

    @Test fun `physical extremes partial pairs equal temperatures and reference validity`() {
        val extremes = forecast(series(models[0], 70.0, -100.0)).dailyThermalAnomalies(date, normals)!!
        assertEquals(50.0, extremes.max!!.deltaC, 0.0)
        assertEquals(-110.0, extremes.min!!.deltaC, 0.0)
        val equal = forecast(series(models[0], 20.0, 20.0)).dailyThermalAnomalies(date, normals)!!
        assertEquals(0.0, equal.max!!.deltaC, 0.0)
        assertEquals(10.0, equal.min!!.deltaC, 0.0)
        val partial = forecast(series(models[0], 70.01, -100.01), series(models[1], Double.POSITIVE_INFINITY, Double.NaN),
            series(models[2], 22.0, null)).dailyThermalAnomalies(date, normals)!!
        assertEquals(1, partial.max!!.modelCount)
        assertNull(partial.min)
        assertNull(forecast(series(models[0], 0.0, 1.0)).dailyThermalAnomalies(date, normals))
        val f = forecast(series(models[0], 20.0, 10.0))
        for (bad in listOf(normal.copy(tempMaxNormal = 71.0), normal.copy(tempMinNormal = -101.0),
            normal.copy(tempMinNormal = 21.0), normal.copy(day = 28), normal.copy(tempMaxNormal = Double.NEGATIVE_INFINITY))) {
            assertNull(f.dailyThermalAnomalies(date, mapOf(normal.key to bad)))
        }
        assertNull(f.dailyThermalAnomalies(date, emptyMap()))
    }

    @Test fun `even odd median outlier order and engine selection remain independent`() {
        val f = forecast(series(models[0], 24.0, 10.0), series(models[1], 28.0, 18.0), series(models[2], 69.0, 60.0))
        val odd = f.dailyThermalAnomalies(date, normals)!!
        assertEquals(28.0, odd.max!!.forecastC, 0.0)
        assertEquals(18.0, odd.min!!.forecastC, 0.0)
        val even = f.copy(seriesByModel = f.seriesByModel.filterKeys { it != models[2] }).dailyThermalAnomalies(date, normals)!!
        assertEquals(26.0, even.max!!.forecastC, 0.0)
        assertEquals(14.0, even.min!!.forecastC, 0.0)
        for (engine in ForecastEngine.entries) {
            val entries = f.seriesByModel.map { (model, row) -> ForecastConsensus.Entry(model, row.daily.tempMax.single()!!) }
            ForecastEngineV3.continuous(entries, ForecastEngineV3.ContinuousOptions(engine = engine))
            assertEquals(odd, f.dailyThermalAnomalies(date, normals))
        }
        assertEquals(odd, f.copy(seriesByModel = f.seriesByModel.toList().reversed().toMap()).dailyThermalAnomalies(date, normals))
        assertEquals(-9.0, WeatherUnits(UnitSystem.IMPERIAL).temperatureDelta(-5.0), 0.0)
        assertEquals(5.0, WeatherUnits(UnitSystem.METRIC).temperatureDelta(5.0), 0.0)
    }

    @Test fun `grouped daily convection equals separate days with gaps duplicates and civil transitions`() {
        var executed = 0
        val random = Random(60)
        for ((zoneName, firstDate) in listOf("Europe/Paris" to LocalDate.of(2026, 10, 24),
            "Australia/Lord_Howe" to LocalDate.of(2026, 4, 4), "Pacific/Apia" to LocalDate.of(2011, 12, 29),
            "Asia/Kathmandu" to date)) {
            val zone = ZoneId.of(zoneName)
            val start = firstDate.atStartOfDay(zone).toInstant()
            repeat(20) { trial ->
                val rows = models.map { model ->
                    val original = (-2..80).filter { random.nextInt(5) != 0 }.map { start.plusSeconds(it * 3600L) }
                    val times = if (trial % 2 == 0) (original + original.take(3)).sorted() else (original + original.take(3)).shuffled(random)
                    val h = HourlyForecast(times, emptyList(), List(times.size) { listOf(null, 0.0, 0.1, 3.0).random(random) }, emptyList(),
                        weatherCode = List(times.size) { listOf(null, 0, 61, 95, 99).random(random) },
                        cape = List(times.size) { listOf(null, 0.0, 1000.0, 3000.0, 20001.0, Double.NaN).random(random) })
                    series(model, 20.0, 10.0).copy(hourly = h)
                }
                val f = forecast(*rows.toTypedArray())
                val grouped = f.dailyConvectivePotentials(firstDate, 3, zone)
                assertEquals(3, grouped.size)
                for ((d, summary) in grouped) {
                    val a = d.atStartOfDay(zone).toInstant()
                    val b = d.plusDays(1).atStartOfDay(zone).toInstant()
                    val hours = f.convectiveHours(a, b)
                    // Independent original time union and original ranking implementation.
                    val candidateTimes = rows.flatMap { it.hourly.timestamps }.filter { it >= a && it < b }.distinct().sorted()
                    val expectedTimes = candidateTimes.filter { time -> rows.any { row ->
                        val index = row.hourly.timestamps.indexOf(time)
                        ForecastPhysicalLimits.cape(row.hourly.cape.getOrNull(index)) != null || row.hourly.weatherCode.getOrNull(index) in listOf(95, 96, 99)
                    } }
                    assertEquals(expectedTimes, hours.map { it.instant })
                    val peak = hours.filter { it.capeMedian != null }.maxByOrNull { it.capeMedian!! }
                    val strongest = hours.filter { it.signal != ConvectiveSignal.NO_ELEVATED_SIGNAL }.maxWithOrNull(
                        compareBy<ConvectiveHour> { it.signal.ordinal }.thenBy { it.thunderstormModelCount }
                            .thenBy { it.coLocatedWetModelCount }.thenBy { it.unstableModelCount }.thenBy { it.capeMedian ?: -1.0 })
                    assertEquals(DailyConvectivePotential(peak, strongest, hours.count { it.capeMedian != null }), summary)
                    assertEquals(f.dailyConvectivePotential(d, zone), summary)
                    executed++
                }
            }
        }
        assertEquals(240, executed)
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=convection cases=$executed")
    }
}
