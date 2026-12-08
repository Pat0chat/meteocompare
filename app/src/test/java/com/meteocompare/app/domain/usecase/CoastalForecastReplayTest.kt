package com.meteocompare.app.domain.usecase

import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.util.*
import com.meteocompare.app.ui.citydetail.DisplayMode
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
    private fun forecast() = RealForecastReplay.forecast(fixture,
        City("replay-fixture", if (isMarseille) "Marseille" else "Paris", country = "France",
            latitude = if (isMarseille) 43.29695 else 48.85341,
            longitude = if (isMarseille) 5.38107 else 2.3488, timezone = zone.id),
        Instant.parse(if (isMarseille) "2026-12-08T08:12:59.835Z" else "2026-12-08T08:12:20.637Z"))

    private fun verifyNumericOutputs() = RealForecastReplay.verifyNumericOutputs(fixture, forecast(), now)

    @Test fun marseillePreservesAllNumericOutputs() {
        val count = verifyNumericOutputs()
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=real_marseille cases=$count")
    }
    @Test fun parisV2PreservesAllNumericOutputs() {
        fixture = "paris_2026_12_08_v2"
        val count = verifyNumericOutputs()
        println("METEOCOMPARE_CONSOLIDATION_V1 corpus=real_paris_v2 cases=$count")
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
