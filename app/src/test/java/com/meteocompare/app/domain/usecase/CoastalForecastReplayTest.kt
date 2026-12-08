package com.meteocompare.app.domain.usecase

import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.util.*
import com.meteocompare.app.ui.citydetail.DisplayMode
import com.meteocompare.app.ui.citydetail.SimplifiedTimelinePoint
import com.meteocompare.app.ui.citydetail.buildSimplifiedTimeline
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

/** Actual forecast snapshot, not an observation or synthetic expected forecast.
 * Only non-target numeric outputs are frozen from the original export. */
class CoastalForecastReplayTest {
    private var fixture = "marseille_2026_12_08"
    private val isMarseille get() = fixture.startsWith("marseille")
    private val now get() = Instant.parse(if (isMarseille) "2026-12-08T08:13:01.220389Z" else "2026-12-08T08:12:24.133770Z")
    private val date = LocalDate.parse("2026-12-08")
    private val zone = ZoneId.of("Europe/Paris")
    private fun rows(file: String): List<Map<String, String>> {
        val lines = checkNotNull(javaClass.getResourceAsStream("/weather_regression/real/$fixture/$file.tsv"))
            .bufferedReader(Charsets.UTF_8).use { it.readLines() }
        val header = lines.first().split('\t')
        return lines.drop(1).map { line ->
            val values = line.split('\t')
            check(values.size == header.size) { "Malformed fixture: $file" }
            header.zip(values).toMap()
        }
    }

    private fun forecast(): CityForecast {
        val hourly = rows("hourly").groupBy { WeatherModel.valueOf(it.getValue("model")) }
        val daily = rows("daily").groupBy { WeatherModel.valueOf(it.getValue("model")) }
        // Original Home source order; export rawModels is sorted for serialization.
        val order = hourly.keys.toList()
        return CityForecast(City("replay-fixture", if (isMarseille) "Marseille" else "Paris", country = "France",
            latitude = if (isMarseille) 43.29695 else 48.85341, longitude = if (isMarseille) 5.38107 else 2.3488,
            timezone = zone.id), order.associateWith { model ->
            val h = hourly.getValue(model); val d = daily.getValue(model)
            fun List<Map<String, String>>.doubles(key: String) = map { it.getValue(key).toDoubleOrNull() }
            fun List<Map<String, String>>.ints(key: String) = map { it.getValue(key).toIntOrNull() }
            fun List<Map<String, String>>.instants(key: String) = map { it.getValue(key).takeUnless { value -> value == "NA" }?.let(Instant::parse) }
            ForecastSeries(model, HourlyForecast(
                timestamps = h.instants("timestamps").filterNotNull(),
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
        }, fetchedAt = Instant.parse(if (isMarseille) "2026-12-08T08:12:59.835Z" else "2026-12-08T08:12:20.637Z"))
    }

    private fun values(p: SimplifiedTimelinePoint): Map<String, Number?> = mapOf(
        "temperatureC" to p.temperatureC, "apparentTemperatureC" to p.apparentTemperatureC,
        "apparentMinC" to p.apparentMinC, "apparentMaxC" to p.apparentMaxC,
        "pressureHpa" to p.pressureHpa, "humidityPercent" to p.humidityPercent, "dewPointC" to p.dewPointC,
        "tempMinC" to p.tempMinC, "tempMaxC" to p.tempMaxC, "precipitationPercent" to p.precipitationPercent,
        "precipitationMm" to p.precipitationMm, "precipitationConditionalMm" to p.precipitationConditionalMm,
        "precipitationExpectedMm" to p.precipitationExpectedMm, "cloudCoverPercent" to p.cloudCoverPercent,
        "windKmh" to p.windKmh, "windGustKmh" to p.windGustKmh, "windDirectionDeg" to p.windDirectionDeg)

    private fun verifyNumericOutputs() {
        val f = forecast(); val reference = rows("numeric")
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
    }

    @Test fun marseillePreservesAllNumericOutputs() = verifyNumericOutputs()
    @Test fun parisV2PreservesAllNumericOutputs() {
        fixture = "paris_2026_12_08_v2"
        verifyNumericOutputs()
    }

    @Test fun realMarseilleMajorityNotOverwrittenByCloudThreshold() {
        val f = forecast()
        val h = Instant.parse("2026-12-08T19:00:00Z")
        val d = ForecastAggregates.currentConditionDecision(f, h)
        assertEquals(WeatherCondition.OVERCAST, d.condition)
        assertTrue(checkNotNull(d.agreement) > 0.5)
        assertTrue(checkNotNull(d.agreementDetails).occurrenceCorroborated)
    }

    @Test fun realSnapshotsKeepSolarAndExplainUnsupportedSkyAndWetZero() {
        for (name in listOf("marseille_2026_12_08", "paris_2026_12_08_v2")) {
            fixture = name
            val f = forecast()
            val points = buildSimplifiedTimeline(f, DisplayMode.HOURLY, now, ForecastEngineContext.DEFAULT,
                hourlyHorizonHours = 240, captureConditionVotes = true)
            for (p in points) {
                val d = checkNotNull(p.conditionDiagnostic)
                if (d.condition?.isSky == true && d.agreement == 0.0) assertTrue(ConditionReason.SKY_INTERPOLATION in d.reasons)
                if (d.precipitationEvidence == PrecipitationEvidence.WET && p.precipitationMm == 0.0) assertTrue(hasWetZeroCentralAmount(d))
                if (d.agreementDetails?.amountCoverage == 1.0) assertTrue(d.amountEvidence != PrecipitationAmountEvidence.UNKNOWN)
            }
            for (i in 0L..9) {
                val day = date.plusDays(i)
                val solar = checkNotNull(estimatedSunshineDetails(f, day))
                val start = day.atStartOfDay(zone).toInstant()
                val window = forecastSolarWindow(f, day)
                assertEquals(solar.hours, (0L..23).sumOf { checkNotNull(estimatedHourlySunshineDetailsFromModels(f,start.plusSeconds(it*3600),window)).hours },1e-10)
            }
            println("REPLAY $name " + points.groupingBy { it.conditionDiagnostic?.status }.eachCount() + " zeroExact=" + points.count { it.conditionDiagnostic?.agreement == 0.0 } + " wetZero=" + points.count { hasWetZeroCentralAmount(it.conditionDiagnostic) })
        }
    }
}
