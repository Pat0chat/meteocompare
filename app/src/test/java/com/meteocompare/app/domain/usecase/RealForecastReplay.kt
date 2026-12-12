package com.meteocompare.app.domain.usecase

import com.meteocompare.app.domain.model.*
import com.meteocompare.app.ui.citydetail.DisplayMode
import com.meteocompare.app.ui.citydetail.SimplifiedTimelinePoint
import com.meteocompare.app.ui.citydetail.buildSimplifiedTimeline
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.*

/** Shared reader for frozen real exports. No reference is generated from the candidate engine. */
internal object RealForecastReplay {
    fun rows(fixture: String, file: String, corpus: String = "real"): List<Map<String, String>> {
        val lines = checkNotNull(RealForecastReplay::class.java.getResourceAsStream("/weather_regression/$corpus/$fixture/$file.tsv"))
            .bufferedReader(Charsets.UTF_8).use { it.readLines() }
        val header = lines.first().split('\t')
        return lines.drop(1).map { line ->
            val values = line.split('\t')
            check(values.size == header.size) { "Malformed fixture: $file" }
            header.zip(values).toMap()
        }
    }

    fun forecast(fixture: String, city: City, fetchedAt: Instant, modelOrder: List<WeatherModel>? = null, corpus: String = "real"): CityForecast {
        val hourly = rows(fixture, "hourly", corpus).groupBy { WeatherModel.valueOf(it.getValue("model")) }
        val daily = rows(fixture, "daily", corpus).groupBy { WeatherModel.valueOf(it.getValue("model")) }
        // Original Home source order; export rawModels is sorted for serialization.
        val order = modelOrder ?: hourly.keys.toList()
        check(order.size == hourly.size && order.toSet() == hourly.keys && hourly.keys == daily.keys) { "Inconsistent model inventory: $fixture" }
        return CityForecast(city, order.associateWith { model ->
            val h = hourly.getValue(model); val d = daily.getValue(model)
            fun List<Map<String, String>>.doubles(key: String) = map { it.getValue(key).toDoubleOrNull() }
            fun List<Map<String, String>>.ints(key: String) = map { it.getValue(key).toIntOrNull() }
            fun List<Map<String, String>>.instants(key: String) = map { it.getValue(key).takeUnless { value -> value == "NA" }?.let(Instant::parse) }
            ForecastSeries(model, HourlyForecast(
                timestamps = h.instants("timestamps").map { checkNotNull(it) { "Missing timestamp in $fixture/$model" } },
                temperature2m = h.doubles("temperature2m"), precipitation = h.doubles("precipitation"),
                windSpeed10m = h.doubles("windSpeed10m"), weatherCode = h.ints("weatherCode"),
                windDirection10m = h.ints("windDirection10m"), precipitationProbability = h.ints("precipitationProbability"),
                cloudCover = h.ints("cloudCover"), cloudCoverLow = h.ints("cloudCoverLow"),
                cloudCoverMid = h.ints("cloudCoverMid"), cloudCoverHigh = h.ints("cloudCoverHigh"),
                sunshineDuration = h.doubles("sunshineDuration"), directNormalIrradiance = h.doubles("directNormalIrradiance"),
                windGusts10m = h.doubles("windGusts10m"), apparentTemperature = h.doubles("apparentTemperature"),
                pressureMsl = h.doubles("pressureMsl"), relativeHumidity2m = h.ints("relativeHumidity2m"),
                dewPoint2m = h.doubles("dewPoint2m"), cape = h.doubles("cape")
            ), DailyForecast(
                dates = d.map { LocalDate.parse(it.getValue("dates")) }, tempMax = d.doubles("tempMax"),
                tempMin = d.doubles("tempMin"), precipitationSum = d.doubles("precipitationSum"),
                windSpeedMax = d.doubles("windSpeedMax"), weatherCode = d.ints("weatherCode"),
                windDirection10mDominant = d.ints("windDirection10mDominant"),
                precipitationProbabilityMax = d.ints("precipitationProbabilityMax"), windGustsMax = d.doubles("windGustsMax"),
                sunrise = d.instants("sunrise"), sunset = d.instants("sunset")
            ))
        }, fetchedAt = fetchedAt)
    }

    private fun values(p: SimplifiedTimelinePoint): Map<String, Number?> = mapOf(
        "temperatureC" to p.temperatureC, "apparentTemperatureC" to p.apparentTemperatureC,
        "apparentMinC" to p.apparentMinC, "apparentMaxC" to p.apparentMaxC,
        "pressureHpa" to p.pressureHpa, "humidityPercent" to p.humidityPercent, "dewPointC" to p.dewPointC,
        "tempMinC" to p.tempMinC, "tempMaxC" to p.tempMaxC, "precipitationPercent" to p.precipitationPercent,
        "precipitationMm" to p.precipitationMm, "precipitationConditionalMm" to p.precipitationConditionalMm,
        "precipitationExpectedMm" to p.precipitationExpectedMm, "cloudCoverPercent" to p.cloudCoverPercent,
        "windKmh" to p.windKmh, "windGustKmh" to p.windGustKmh, "windDirectionDeg" to p.windDirectionDeg)

    fun verifyNumericOutputs(fixture: String, f: CityForecast, now: Instant): Int {
        val reference = rows(fixture, "numeric")
        assertEquals("$fixture reference rows", 1000, reference.size)
        var comparisons = 0
        for (engine in ForecastEngine.entries) for (mode in DisplayMode.entries) {
            val modeKey = if (mode == DisplayMode.HOURLY) "hourlyTimeline" else "dailyTimeline"
            val expected = reference.filter { it["engine"] == engine.name && it["mode"] == modeKey }
            // All calibration maps in the actual export were empty, including adaptive.
            val actual = buildSimplifiedTimeline(f, mode, now, ForecastEngineContext(engine),
                hourlyHorizonHours = 240, dailyHorizonDays = 10)
            assertEquals(expected.size, actual.size)
            for ((row, point) in expected.zip(actual)) {
                assertEquals(row.getValue("key"), point.instant?.toString() ?: point.date.toString())
                for ((key, value) in values(point)) {
                    val original = row.getValue(key).toDoubleOrNull()
                    if (original == null) assertNull("$engine $mode ${row["key"]} $key", value)
                    else assertEquals("$engine $mode ${row["key"]} $key", original, checkNotNull(value).toDouble(), 1e-9)
                    comparisons++
                }
            }
        }
        assertEquals(17_000, comparisons)
        return comparisons
    }
}
