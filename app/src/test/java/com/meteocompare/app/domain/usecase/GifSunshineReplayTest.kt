package com.meteocompare.app.domain.usecase

import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.util.forecastSolarWindow
import com.meteocompare.app.ui.citydetail.DisplayMode
import com.meteocompare.app.ui.citydetail.buildSimplifiedTimeline
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class GifSunshineReplayTest {
    private val fixture = "gif_sur_yvette_2026_12_12_v7"
    private val corpus = "solar_real"
    private val zone = ZoneId.of("Europe/Paris")
    private val now = Instant.parse("2026-12-12T06:33:42.029593Z")
    private fun forecast() = RealForecastReplay.forecast(fixture,
        City("gif-replay", "Gif-sur-Yvette", country = "France", latitude = 48.68333,
            longitude = 2.13333, timezone = zone.id), Instant.parse("2026-12-12T06:27:19.100Z"), corpus = corpus)

    private fun assertNumber(expected: String, actual: Double?) {
        val number = expected.toDoubleOrNull()
        if (number == null) assertNull(actual) else assertEquals(number, requireNotNull(actual), 1e-9)
    }

    @Test fun exportedSolarEvidenceAndAllFourEngineDurationsArePreserved() {
        val f = forecast()
        val rows = RealForecastReplay.rows(fixture, "sunshine", corpus)
        assertEquals(250, rows.size)
        val windows = mutableMapOf<LocalDate, com.meteocompare.app.domain.util.ForecastSolarWindow>()
        for (row in rows) {
            val key = row.getValue("key")
            val estimate = if (row["mode"] == "daily") estimatedSunshineDetails(f, LocalDate.parse(key)) else {
                val instant = Instant.parse(key)
                val date = instant.atZone(zone).toLocalDate()
                estimatedHourlySunshineDetailsFromModels(f, instant, windows.getOrPut(date) { forecastSolarWindow(f, date) })
            }
            assertNumber(row.getValue("hours"), estimate?.hours)
            if (estimate == null) continue
            assertNumber(row.getValue("lowerHours"), estimate.lowerHours)
            assertNumber(row.getValue("upperHours"), estimate.upperHours)
            assertNumber(row.getValue("familyCoverage"), estimate.familyCoverage)
            assertNumber(row.getValue("familyMinHours"), estimate.familyMinHours)
            assertNumber(row.getValue("familyMaxHours"), estimate.familyMaxHours)
            assertEquals(row.getValue("dispersionFamilyCount").toInt(), estimate.dispersionFamilyCount)
            assertEquals(estimate.dispersionFamilyCount, estimate.familyHours.size)
        }
        val expected = RealForecastReplay.rows(fixture, "engine_sunshine", corpus)
        assertEquals(1000, expected.size)
        for (engine in ForecastEngine.entries) for (mode in DisplayMode.entries) {
            val points = buildSimplifiedTimeline(f, mode, now, ForecastEngineContext(engine),
                hourlyHorizonHours = 240, dailyHorizonDays = 10)
            val reference = expected.filter { it["engine"] == engine.name && it["mode"] == mode.name.lowercase(java.util.Locale.ROOT) }
            assertEquals(reference.size, points.size)
            for ((row, point) in reference.zip(points)) {
                assertEquals(row["key"], point.instant?.toString() ?: point.date.toString())
                assertNumber(row.getValue("hours"), point.estimatedSunHours)
                assertEquals(point.estimatedSunHours, point.sunshineEstimate?.hours)
            }
        }
    }

    @Test fun reportedOvercastSlotsKeep57MinutesAndExposeDisagreement() {
        val points = buildSimplifiedTimeline(forecast(), DisplayMode.HOURLY, now, includeSolarCloudContext = true)
        for (instant in listOf("2026-12-12T09:00:00Z", "2026-12-12T10:00:00Z")) {
            val p = points.single { it.instant == Instant.parse(instant) }
            val estimate = requireNotNull(p.sunshineEstimate)
            assertEquals(57, kotlin.math.round(estimate.hours * 60).toInt())
            assertEquals(WeatherCondition.OVERCAST, p.condition)
            assertEquals(6, estimate.familyHours.size)
            assertEquals(0.0, requireNotNull(estimate.familyMinHours), 1e-9)
            assertEquals(1.0, requireNotNull(estimate.familyMaxHours), 1e-9)
            assertTrue(estimate.isUncertain(true, p.cloudCoverPercent, p.condition))
            assertEquals(100, estimate.modelCloudContext[WeatherModel.UKMO_GLOBAL]?.low)
        }
    }

    @Test fun coherentVeilAndNightAreNotMarkedAsDisagreements() {
        val native = SunshineEstimate(0.9, setOf(SunshineSource.MODEL_DURATION),
            familyMinHours = 0.8, familyMaxHours = 1.0, dispersionFamilyCount = 2)
        assertFalse(native.isUncertain(true, 98, WeatherCondition.VEILED))
        assertTrue(native.isUncertain(true, 98, WeatherCondition.OVERCAST))
        assertFalse(SunshineEstimate(0.0, emptySet()).isUncertain(true, 100, WeatherCondition.OVERCAST))
        assertTrue(native.copy(lowerHours = 0.0, upperHours = 1.0).isUncertain(true, 20, WeatherCondition.CLEAR))
    }
}
