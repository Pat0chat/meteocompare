package com.meteocompare.app.performance

import com.meteocompare.app.data.remote.dto.ArchiveDailyDto
import com.meteocompare.app.data.remote.dto.ArchiveResponseDto
import com.meteocompare.app.data.repository.ClimateArchiveAggregation
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.util.*
import com.meteocompare.app.ui.citydetail.DisplayMode
import com.meteocompare.app.ui.citydetail.buildSimplifiedTimeline
import com.meteocompare.app.ui.citydetail.withAdaptationMetrics
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Test

/** Opt-in JVM measurements; inputs built outside measured batches. Not Android timings. */
class WeatherPerformanceTest {
    private val date = LocalDate.of(2028, 2, 29)
    private val start = date.atStartOfDay(ZoneOffset.UTC).toInstant()
    private val dates = List(10) { date.plusDays(it.toLong()) }
    private val hours = List(241) { start.plusSeconds(it * 3600L) }
    private val models = listOf(WeatherModel.GFS, WeatherModel.ECMWF, WeatherModel.ICON_GLOBAL)
    private val city = City("perf", "Synthetic", country = "Test", latitude = 0.0, longitude = 0.0, timezone = "UTC")
    private val forecast = CityForecast(city, models.mapIndexed { m, model ->
        model to ForecastSeries(model, HourlyForecast(hours,
            hours.indices.map { 20.0 + m }, hours.indices.map { 1.0 }, hours.indices.map { 10.0 },
            weatherCode = hours.indices.map { 61 }, cape = hours.indices.map { 1000.0 + m * 200 }),
            DailyForecast(dates, dates.indices.map { 25.0 + m }, dates.indices.map { 15.0 + m },
                dates.indices.map { 24.0 }, dates.indices.map { 20.0 }))
    }.toMap(), fetchedAt = start)
    private val normals = dates.map { DayNormals(it.monthValue, it.dayOfMonth, 20.0, 10.0) }.associateBy { it.key }
    private val archiveStart = LocalDate.of(2016, 1, 1)
    private val archiveEnd = LocalDate.of(2025, 12, 31)
    private val history = generateSequence(archiveStart) { it.plusDays(1).takeIf { d -> d <= archiveEnd } }.toList()
    private val archive = ArchiveResponseDto(0.0, 0.0, "UTC", ArchiveDailyDto(
        history.map(LocalDate::toString), List(history.size) { 25.0 }, List(history.size) { 15.0 }))

    private val verificationPairs = (1..30).flatMap { day -> models.flatMap { model ->
        listOf("TEMPERATURE", "PRECIPITATION", "WIND_SPEED").map { variable ->
            HistoricalPair(model.name, variable, date.minusDays(day.toLong()).toString(), 1,
                12.0, 10.0, day.toLong(), model.apiKey, HistoricalSource.ARCHIVE_REFERENCE)
        }
    } }

    @Volatile private var sink: Any? = null

    @Test fun deterministicWorkloads() {
        val measure = System.getenv("METEOCOMPARE_PERFORMANCE") == "1"
        val convection = { forecast.dailyConvectivePotentials(date, 10, ZoneOffset.UTC).also {
            check(it.size == 10 && it.all { (_, day) -> day.capeHours == 24 && day.peakCape?.capeMedian == 1200.0 })
        } }
        val anomaly = { dates.map { forecast.dailyThermalAnomalies(it, normals)!! }.also {
            check(it.size == 10 && it.all { day -> day.max?.deltaC == 6.0 && day.min?.deltaC == 6.0 })
        } }
        val aggregation = { checkNotNull(ClimateArchiveAggregation.completeNormals(archive, archiveStart, archiveEnd)).also {
            check(it.size == 366 && it.all { day -> day.tempMaxNormal == 25.0 && day.tempMinNormal == 15.0 })
        } }
        val timeline = { buildSimplifiedTimeline(forecast, DisplayMode.DAILY, start, dailyHorizonDays = 10)
            .withAdaptationMetrics(forecast, DisplayMode.DAILY, start).also { check(it.size == 10) } }
        val hourly = { forecast.convectiveHours(start, start.plusSeconds(86400)).also {
            check(it.size == 24 && it.all { hour -> hour.capeMedian == 1200.0 })
        } }
        val verification = { historicalAccuracy(verificationPairs, date, 30, 1).also {
            check(it.size == models.size * 3 && it.all { row -> row.count == 30 && row.meanAbsoluteError == 2.0 && row.bias == 2.0 })
        } }
        val workloads = listOf(Triple("cape_24h", 20, hourly), Triple("convection_10d", 5, convection),
            Triple("thermal_10d", 100, anomaly), Triple("era5_10y", 5, aggregation), Triple("timeline_10d", 3, timeline),
            Triple("history_accuracy_30d", 20, verification))
        for ((name, batch, operation) in workloads) {
            sink = operation() // Always validate results, even in normal CI.
            if (measure) sample(name, batch, operation)
        }
    }

    private fun sample(name: String, batch: Int, operation: () -> Any) {
        val bean = ManagementFactory.getThreadMXBean() as? ThreadMXBean
        check(bean != null && bean.isThreadAllocatedMemorySupported) { "Thread allocation counter unavailable" }
        if (!bean.isThreadAllocatedMemoryEnabled) bean.isThreadAllocatedMemoryEnabled = true
        repeat(5) { repeat(batch) { sink = operation() } }
        repeat(12) { index ->
            val bytesBefore = bean.getCurrentThreadAllocatedBytes()
            val before = System.nanoTime()
            repeat(batch) { sink = operation() }
            val elapsed = System.nanoTime() - before
            val bytes = bean.getCurrentThreadAllocatedBytes() - bytesBefore
            check(elapsed > 0 && bytes >= 0)
            println("METEOCOMPARE_PERF_V1 $name $index $batch $elapsed $bytes")
        }
    }
}
