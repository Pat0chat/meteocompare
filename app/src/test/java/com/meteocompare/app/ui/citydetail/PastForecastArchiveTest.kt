package com.meteocompare.app.ui.citydetail

import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.util.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PastForecastArchiveTest {
    private val zone = ZoneId.of("Europe/Paris")
    private fun time(date: LocalDate, hour: Int = 12) = date.atTime(hour, 0).atZone(zone).toInstant()
    private fun row(issue: LocalDate, target: LocalDate, value: Double = 20.0, hour: Int = 12) =
        PastForecastSnapshot(time(issue, hour).toEpochMilli(), time(issue, hour).minusSeconds(60).toEpochMilli(),
            SimplifiedTimelinePoint(date = target, tempMaxC = value))

    @Test fun rollingWindowIsBoundedEvenAfterOneYear() {
        val first = LocalDate.of(2026, 1, 1)
        var rows = emptyList<PastForecastSnapshot>()
        repeat(365) { index ->
            val day = first.plusDays(index.toLong())
            rows = PastForecastPolicy.merge(rows, (1L..5L).map { row(day, day.plusDays(it)) }, time(day), zone)
            assertTrue(rows.size <= 11)
            assertEquals(rows.size, rows.map { it.point.date }.distinct().size)
            assertTrue(rows.all { it.point.date!! in day.minusDays(5)..day.plusDays(5) })
        }
        assertEquals(11, rows.size)
    }

    @Test fun newestPreTargetForecastWinsAndTargetDayIsFrozen() {
        val target = LocalDate.of(2026, 12, 17)
        val early = row(target.minusDays(4), target, 11.0)
        val late = row(target.minusDays(1), target, 15.0)
        val after = row(target, target, 99.0)
        val first = PastForecastPolicy.merge(listOf(early), listOf(late), time(target.minusDays(1)), zone)
        assertEquals(late, first.single())
        assertEquals(first, PastForecastPolicy.merge(first, listOf(after), time(target), zone))
        assertEquals(first, PastForecastPolicy.merge(first, listOf(early), time(target), zone))
        assertEquals(1, first.single().leadDays(zone))
    }

    @Test fun sameBatchDoesNotRewriteOrEraseAvailableEnrichment() {
        val issue = LocalDate.of(2026, 12, 16)
        val target = issue.plusDays(1)
        val base = row(issue, target)
        val enriched = base.copy(point = base.point.copy(uvIndex = 5.0))
        val duplicate = enriched.copy(capturedAtEpochMs = enriched.capturedAtEpochMs + 1000)
        val laterMissing = duplicate.copy(point = base.point)
        val now = time(issue).plusSeconds(10)
        assertEquals(listOf(enriched), PastForecastPolicy.merge(listOf(enriched), listOf(duplicate, laterMissing), now, zone))
        assertEquals(listOf(enriched), PastForecastPolicy.merge(listOf(base), listOf(enriched), now, zone))
    }

    @Test fun localCivilDatesHandleDstAndInternationalDateLine() {
        for (z in listOf(zone, ZoneId.of("Pacific/Kiritimati"), ZoneId.of("America/Los_Angeles"), ZoneId.of("Asia/Kathmandu"))) {
            for (day in listOf(LocalDate.of(2026, 3, 29), LocalDate.of(2026, 10, 25), LocalDate.of(2026, 12, 31))) {
                val beforeMidnight = day.atTime(23, 55).atZone(z).toInstant()
                val midnight = day.plusDays(1).atStartOfDay(z).toInstant()
                val snap = PastForecastSnapshot(beforeMidnight.toEpochMilli(), beforeMidnight.minusSeconds(60).toEpochMilli(),
                    SimplifiedTimelinePoint(date = day.plusDays(1), precipitationMm = 0.0))
                assertTrue(snap.valid(z))
                assertEquals(1, snap.leadDays(z))
                assertTrue(PastForecastPolicy.captureAllowed(beforeMidnight.minusSeconds(60), beforeMidnight, beforeMidnight, z))
                assertFalse(PastForecastPolicy.captureAllowed(beforeMidnight.minusSeconds(60), beforeMidnight, midnight, z))
                assertEquals(emptyList<PastForecastSnapshot>(), PastForecastPolicy.merge(emptyList(), listOf(snap), midnight, z))
                assertEquals(listOf(snap), PastForecastPolicy.merge(listOf(snap), emptyList(), midnight, z))
            }
        }
    }

    @Test fun roundTripPreservesRealConsensusAndMissingValues() {
        val issue = LocalDate.of(2026, 12, 16)
        val target = issue.plusDays(1)
        val start = target.atStartOfDay(zone).toInstant()
        val base = row(issue, target)
        val peak = DailyPrecipitationPeak(mapOf(WeatherModel.GFS to HourlyPrecipitationPeak(0.0, start, start.plusSeconds(3600), 24, 24)))
        val diagnostic = ConditionDecision(WeatherCondition.RAIN, ConditionStatus.ESTIMATED, ConditionOrigin.MODEL_CONSENSUS,
            coverage = 0.9, agreement = 0.8, timeWindow = ConditionTimeWindow(start, start.plusSeconds(86400), zone))
        val snapshot = base.copy(point = base.point.copy(dayCondition = WeatherCondition.RAIN, nightCondition = WeatherCondition.OVERCAST,
            dayConditionDiagnostic = diagnostic, precipitationPeak = peak, precipitationPercent = 90, precipitationMm = 0.0,
            precipitationProbabilityMin = 60, precipitationProbabilityMax = 100, consensusPercent = 86,
            metricConsensus = mapOf(ForecastMetric.PRECIPITATION to MetricConsensus(ForecastMetric.PRECIPITATION, 86, 2, ModelConsensusLevel.HIGH)),
            uvIndex = null), anomalies = DailyThermalAnomalies(ThermalAnomaly(20.0, 15.0, 2), null))
        val json = Json { encodeDefaults = false }
        val restored = json.decodeFromString(PastForecastSnapshot.serializer(), json.encodeToString(PastForecastSnapshot.serializer(), snapshot))
        assertEquals(snapshot, restored)
        assertEquals(0.0, restored.point.precipitationPeak!!.medianMm!!, 0.0)
        assertNull(restored.point.uvIndex)
        assertEquals(target, restored.displayPoint(zone).date)
        assertEquals(1, restored.displayPoint(zone).pastForecastLeadDays)
    }
}
