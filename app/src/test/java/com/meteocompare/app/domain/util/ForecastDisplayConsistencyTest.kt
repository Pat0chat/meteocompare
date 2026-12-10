package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.WeatherCondition
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class ForecastDisplayConsistencyTest {
    private val start = Instant.parse("2026-12-10T09:00:00Z")
    private val evidence = ConditionAgreementDetails(0.67, 1.0, 0.8, 0.5, 0.0, 0.0, 1.0 / 3, 1.0, 1.0 / 3, 2.0 / 3, 1.0)
    private val dry = ConditionDecision(WeatherCondition.OVERCAST, ConditionStatus.ESTIMATED, ConditionOrigin.MODEL_CONSENSUS,
        coverage = 1.0, alternatives = listOf(WeatherCondition.DRIZZLE),
        timeWindow = ConditionTimeWindow(start, start.plusSeconds(3600), kind = ConditionWindowKind.HOURLY),
        precipitationEvidence = PrecipitationEvidence.DRY, agreementDetails = evidence,
        centralPrecipitationMm = 0.18, precipitationProbabilityRaw = 0.52)

    private fun public(d: ConditionDecision) = publicForecastCondition(d.condition, d)

    @Test fun dryVoteWithMeasurableCentralAmountKeepsSkyAndQualifiesRain() {
        assertEquals(PublicForecastCondition(WeatherCondition.OVERCAST, PublicForecastQualifier.PRECIPITATION_POSSIBLE, WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN), public(dry))
        for (d in listOf(dry.copy(centralPrecipitationMm = null), dry.copy(centralPrecipitationMm = 0.1),
            dry.copy(precipitationProbabilityRaw = 0.49), dry.copy(coverage = 0.5),
            dry.copy(agreementDetails = evidence.copy(amountCoverage = 0.5)), dry.copy(agreementDetails = evidence.copy(measurableShare = 0.0)))) {
            assertEquals(PublicForecastQualifier.NORMAL, public(d).qualifier)
        }
    }

    @Test fun genericWetZeroKeepsHazardButMissingAmountDoesNotImplyZero() {
        val generic = dry.copy(condition = WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN, precipitationEvidence = PrecipitationEvidence.WET,
            alternatives = listOf(WeatherCondition.THUNDERSTORM, WeatherCondition.DRIZZLE), centralPrecipitationMm = 0.0)
        val p = public(generic)
        assertEquals(WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN, p.condition)
        assertEquals(WeatherCondition.THUNDERSTORM, p.secondaryCondition)
        assertEquals(PublicForecastQualifier.PRECIPITATION_POSSIBLE, p.qualifier)
        assertEquals(PublicForecastQualifier.NORMAL, public(generic.copy(centralPrecipitationMm = null)).qualifier)
    }

    @Test fun measurableRainWithSubtypeDisagreementUsesLiquidParentOnly() {
        val drizzle = dry.copy(condition = WeatherCondition.DRIZZLE, precipitationEvidence = PrecipitationEvidence.WET,
            centralPrecipitationMm = 1.65, alternatives = listOf(WeatherCondition.RAIN))
        assertEquals(WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN, public(drizzle).condition)
        assertEquals(WeatherCondition.DRIZZLE, public(drizzle.copy(centralPrecipitationMm = 0.5)).condition)
        assertEquals(WeatherCondition.DRIZZLE, public(drizzle.copy(alternatives = emptyList())).condition)
        assertEquals(WeatherCondition.DRIZZLE, public(drizzle.copy(agreementDetails = evidence.copy(measurableShare = 0.0))).condition)
    }

    @Test fun independentSkyAndSnowTraceAreNotNewTechnicalVotes() {
        val trace = dry.copy(condition = null, status = ConditionStatus.AMBIGUOUS, precipitationEvidence = PrecipitationEvidence.UNCERTAIN,
            skyCondition = WeatherCondition.OVERCAST, alternatives = listOf(WeatherCondition.SNOW), centralPrecipitationMm = 0.0,
            precipitationProbabilityRaw = 0.01, agreementDetails = evidence.copy(traceShare = 0.5, measurableShare = 0.0, snowWithAmountShare = 0.5))
        assertEquals(PublicForecastCondition(WeatherCondition.OVERCAST, PublicForecastQualifier.PRECIPITATION_POSSIBLE, WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN), public(trace))
        assertNull(public(trace.copy(agreementDetails = checkNotNull(trace.agreementDetails).copy(snowWithAmountShare = 0.25))).condition)
        val daily = dry.copy(condition = null, status = ConditionStatus.AMBIGUOUS, precipitationEvidence = PrecipitationEvidence.UNCERTAIN,
            skyCondition = null, timeWindow = ConditionTimeWindow(start, start.plusSeconds(86400)),
            skyVoteShares = mapOf(WeatherCondition.CLEAR to 1.0 / 3, WeatherCondition.PARTLY_CLOUDY to 1.0 / 3, WeatherCondition.OVERCAST to 1.0 / 3),
            centralPrecipitationMm = 0.0, precipitationProbabilityRaw = 0.32)
        assertEquals(WeatherCondition.PARTLY_CLOUDY, public(daily).condition)
        assertEquals(PublicForecastQualifier.PRECIPITATION_POSSIBLE, public(daily).qualifier)
        assertNull(public(daily.copy(agreementDetails = evidence.copy(skyCoverage = 0.5))).condition)
    }

    @Test fun roundingAndWindDisplayNeverAlterRawEvidence() {
        assertEquals("<50%", displayPrecipitationLabel(50, 0.495))
        assertEquals("<50%", displayPrecipitationLabel(50, 0.49625))
        assertEquals("50%", displayPrecipitationLabel(50, 0.5))
        assertNull(displayPrecipitationLabel(null, 0.49625))
        assertEquals(49, displayPrecipitationPercent(50, 0.495))
        assertEquals(49, displayPrecipitationPercent(50, 0.49625))
        assertEquals(50, displayPrecipitationPercent(50, 0.5))
        assertEquals(50, displayPrecipitationPercent(50, null))
        assertEquals(51, displayPrecipitationPercent(51, 0.505))
        assertNull(displayPrecipitationPercent(null, 0.49625))
        assertNull(displayWindGust(18.1, 17.9))
        assertEquals(18.1, displayWindGust(18.1, 18.1))
        assertEquals(17.9, displayWindGust(null, 17.9))
        assertNull(displayWindGust(18.1, null))
        assertEquals(listOf(88, 12), roundedScenarioShares(listOf(87.5, 12.5)))
        assertEquals(listOf(38, 37, 25), roundedScenarioShares(listOf(37.5, 37.5, 25.0)))
        assertEquals(listOf(34, 33, 33), roundedScenarioShares(List(3) { 100.0 / 3 }))
        assertEquals(listOf(100), roundedScenarioShares(listOf(100.0)))
        assertTrue(roundedScenarioShares(emptyList()).isEmpty())
    }
}
