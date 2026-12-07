package com.meteocompare.app.domain.usecase

import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.util.*
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

/** Physical counterexamples independent of the historical implementation. */
class WeatherReliabilityTest {
    private val h = Instant.parse("2026-12-01T08:00:00Z")
    @Test fun nativeDurationIsNotScaledTwiceAtBothSolarEdges() {
        val window = ForecastSolarWindow(h.plusSeconds(1800), h.plusSeconds(5400))
        for (start in listOf(h, h.plusSeconds(3600))) {
            assertEquals(1.0/3, estimateHourlySunshineHours(start, 100, window, sunshineSeconds=1200.0)!!, 1e-9)
            assertEquals(.5, estimateHourlySunshineHours(start, 0, window, sunshineSeconds=3600.0)!!, 1e-9)
        }
        assertEquals(2.0/3, estimateCloudAdjustedDaylight(window.sunrise!!,window.sunset!!,
            listOf(h,h.plusSeconds(3600),h.plusSeconds(7200)),listOf(100,100,100),
            sunshineDuration=listOf(null,1200.0,1200.0))!!,1e-9)
    }
    @Test fun proxyIsContinuousAtNinetyPercentAndBoundedByEnergy() {
        val window = ForecastSolarWindow(h,h.plusSeconds(3600))
        for (cloud in 0..100) for (dni in 0..1500 step 25) {
            val result = estimateHourlySunshineHours(h,cloud,window,directNormalWm2=dni.toDouble())!!
            assertTrue(result >= maxOf(0.0,(dni-120)/1380.0)-1e-9)
            assertTrue(result <= minOf(1.0,dni/120.0)+1e-9)
        }
        assertEquals(.01, estimateHourlySunshineHours(h,89,window)!!-estimateHourlySunshineHours(h,90,window)!!,1e-9)
    }
    @Test fun missingOrOverlappingIntervalsCannotMasqueradeAsCompleteDaylight() {
        val end=h.plusSeconds(10800)
        assertNull(estimateCloudAdjustedDaylight(h,end,listOf(h,h.plusSeconds(1800),h.plusSeconds(7200)),listOf(0,0,0)))
        assertNull(estimateCloudAdjustedDaylight(h,end,listOf(h,h.plusSeconds(3600)),listOf(0,0)))
    }
    @Test fun exactSecondsPreventRoundingFromReversingMajority() {
        val seconds=mapOf(WeatherCondition.CLEAR to 74*60L,WeatherCondition.OVERCAST to 60*60L,
            WeatherCondition.DRIZZLE to 60*60L,WeatherCondition.RAIN to 60*60L,WeatherCondition.RAIN_SHOWERS to 60L)
        assertEquals(WeatherCondition.CLEAR, WeatherConditionConsensus.resolveDurations(seconds))
        assertNull(WeatherConditionConsensus.resolveDurations(mapOf(WeatherCondition.CLEAR to 900L,WeatherCondition.RAIN to 900L)))
    }
    @Test fun rainCodeIsAlignedAndConflictingTraceIsNotSilentlyDeleted() {
        val rows=HourlyForecast(listOf(h,h.plusSeconds(3600),h.plusSeconds(7200)),listOf(10.0,10.0,10.0),
            listOf(0.0,0.0,0.0),emptyList(),weatherCode=listOf(3,51,3),cloudCover=listOf(98,98,98),
            precipitationProbability=listOf(5,5,5))
        val first=ConditionDecisionEngine.upcomingHour(rows,0)
        assertEquals(WeatherCondition.DRIZZLE,first.condition)
        assertEquals(ConditionStatus.ESTIMATED,first.status)
        assertTrue(ConditionReason.WMO_PRECIPITATION_DISAGREEMENT in first.reasons)
        assertTrue(WeatherCondition.OVERCAST in first.alternatives)
        assertEquals(WeatherCondition.OVERCAST,ConditionDecisionEngine.upcomingHour(rows,1).condition)
    }
    @Test fun wetAmountDoesNotInventPrecipitationSubtype() {
        for (mm in listOf(.11,.5,1.0,4.99,5.0,30.0)) {
            val rows=HourlyForecast(listOf(h,h.plusSeconds(3600)),listOf(10.0,10.0),listOf(0.0,mm),emptyList(),
                precipitationProbability=listOf(0,100))
            assertEquals(WeatherCondition.RAIN,ConditionDecisionEngine.upcomingHour(rows,0).condition)
        }
    }
    @Test fun occurrenceWeightsAreSeparateFromSkyWeights() {
        val entries=listOf(ForecastConsensus.Entry(WeatherModel.GFS,WeatherCondition.RAIN),
            ForecastConsensus.Entry(WeatherModel.ECMWF,WeatherCondition.CLEAR),
            ForecastConsensus.Entry(WeatherModel.ICON_GLOBAL,WeatherCondition.CLEAR))
        val baseline=WeatherConditionConsensus.resolve(entries,null)
        val alternate=WeatherConditionConsensus.resolve(entries,null,skyLocalWeights=mapOf(WeatherModel.GFS to 2.0,WeatherModel.ECMWF to .5))
        assertEquals(baseline.value,alternate.value)
        assertEquals(baseline.percent,alternate.percent)
    }
}
