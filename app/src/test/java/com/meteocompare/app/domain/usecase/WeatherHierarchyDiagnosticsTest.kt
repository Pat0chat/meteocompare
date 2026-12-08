package com.meteocompare.app.domain.usecase

import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.util.*
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class WeatherHierarchyDiagnosticsTest {
    private val models = listOf(WeatherModel.GFS, WeatherModel.ECMWF, WeatherModel.ICON_GLOBAL,
        WeatherModel.UKMO_GLOBAL)
    private fun decision(condition: WeatherCondition, coverage: Double = 1.0,
        amount: PrecipitationAmountEvidence = PrecipitationAmountEvidence.ZERO,
        origin: ConditionOrigin = ConditionOrigin.HOURLY_DOMINANT) = ConditionDecision(
        condition, if (coverage == 1.0) ConditionStatus.RELIABLE else ConditionStatus.INCOMPLETE,
        origin, coverage = coverage, amountEvidence = amount)

    @Test fun majorityCannotBeReplacedByUnsupportedCloudCategory() {
        val entries = models.zip(listOf(WeatherCondition.OVERCAST, WeatherCondition.OVERCAST,
            WeatherCondition.OVERCAST, WeatherCondition.MAINLY_CLEAR)) { m, c -> ForecastConsensus.Entry(m, c) }
        for (cloud in listOf(0.0, 20.0, 45.0, 88.0, 90.0, 100.0)) {
            assertEquals(WeatherCondition.OVERCAST, WeatherConditionConsensus.resolve(entries, cloud).value)
            val d = WeatherConditionConsensus.resolveDecision(entries, cloudCoverPercent = cloud, cloudCoverFamilyCount = 4)
            assertEquals(SkySelectionReason.MAJORITY, d.skySelectionReason)
            assertEquals(0.75, checkNotNull(d.skyVoteShares[WeatherCondition.OVERCAST]), 1e-12)
        }
    }

    @Test fun interpolationIsBracketedAndExplicitlyEstimated() {
        val entries = models.take(2).zip(listOf(WeatherCondition.CLEAR, WeatherCondition.OVERCAST)) { m,c -> ForecastConsensus.Entry(m,c) }
        val d = WeatherConditionConsensus.resolveDecision(entries, cloudCoverPercent = 65.0,
            cloudCoverFamilyCount = 2, supportModels = models.take(2))
        assertEquals(WeatherCondition.PARTLY_CLOUDY, d.condition)
        assertEquals(0.0, checkNotNull(d.agreement), 1e-12)
        assertEquals(ConditionStatus.ESTIMATED, d.status)
        assertTrue(ConditionReason.SKY_INTERPOLATION in d.reasons)
        assertEquals(SkySelectionReason.CLOUD_INTERPOLATION, d.skySelectionReason)
        assertEquals(mapOf(WeatherCondition.CLEAR to 0.5, WeatherCondition.OVERCAST to 0.5), d.skyVoteShares)
        assertTrue(checkNotNull(d.agreementDetails).occurrenceCorroborated)
        val adjacent = entries.mapIndexed { i, e -> if (i == 1) e.copy(value = WeatherCondition.MAINLY_CLEAR) else e }
        assertNull(WeatherConditionConsensus.resolve(adjacent, 100.0).value)
        val a = WeatherConditionConsensus.resolveDecision(adjacent, cloudCoverPercent = 10.0, cloudCoverFamilyCount = 2)
        assertEquals(0.5, checkNotNull(a.agreement), 1e-12)
        assertEquals(SkySelectionReason.CLOUD_DEPARTURE, a.skySelectionReason)
        assertEquals(1.0, checkNotNull(a.agreementDetails?.hierarchicalSkyAgreement), 1e-12)
        assertEquals(ConditionStatus.ESTIMATED, a.status)
    }

    @Test fun completeDailyFamiliesOutvotePartialFamiliesWithoutInflatingCoverage() {
        val byModel = listOf(models[0] to decision(WeatherCondition.OVERCAST),
            models[1] to decision(WeatherCondition.OVERCAST),
            models[2] to decision(WeatherCondition.CLEAR, 0.6),
            models[3] to decision(WeatherCondition.CLEAR, 0.6))
        val d = ForecastConditionResolver.consensusFromDecisions(byModel, ZoneOffset.UTC, captureVotes = true)
        assertEquals(WeatherCondition.OVERCAST, d.condition)
        assertEquals(0.8, d.coverage, 1e-12)
        assertEquals(0.625, checkNotNull(d.skyVoteShares[WeatherCondition.OVERCAST]), 1e-12)
        assertEquals(0.5, checkNotNull(d.agreement), 1e-12)
        val votes = checkNotNull(d.votes)
        assertEquals(3.2, votes.sumOf { it.occurrenceWeight }, 1e-12)
        assertEquals(0.6, checkNotNull(votes.single { it.model == models[2] }.temporalCoverage), 1e-12)
    }

    @Test fun dailyMaximumDoesNotOutvoteObservedPeriodButRemainsAlternative() {
        val max = decision(WeatherCondition.RAIN, 0.0, origin = ConditionOrigin.DAILY_WMO_MAXIMUM)
        val d = ForecastConditionResolver.consensusFromDecisions(listOf(models[0] to decision(WeatherCondition.CLEAR),
            models[1] to max, models[2] to max), ZoneOffset.UTC, captureVotes = true)
        assertEquals(WeatherCondition.CLEAR, d.condition)
        assertTrue(WeatherCondition.RAIN in d.alternatives)
        assertEquals(1.0, checkNotNull(d.votes).sumOf { it.occurrenceWeight }, 1e-12)
        assertEquals(1.0/3, d.coverage, 1e-12)
    }

    @Test fun mixedKnownAmountsAreNotUnknownAndWetZeroIsNotMissing() {
        val byModel = listOf(models[0] to decision(WeatherCondition.DRIZZLE, amount = PrecipitationAmountEvidence.TRACE),
            models[1] to decision(WeatherCondition.DRIZZLE, amount = PrecipitationAmountEvidence.MEASURABLE),
            models[2] to decision(WeatherCondition.OVERCAST))
        val entries = byModel.map { ForecastConsensus.Entry(it.first, checkNotNull(it.second.condition)) }
        val d = WeatherConditionConsensus.resolveDecision(entries, modelDecisions = byModel).copy(centralPrecipitationMm = 0.0)
        assertEquals(PrecipitationAmountEvidence.MIXED, d.amountEvidence)
        assertEquals(1.0, checkNotNull(d.agreementDetails?.amountCoverage), 1e-12)
        assertTrue(hasWetZeroCentralAmount(d))
        assertFalse(hasWetZeroCentralAmount(d.copy(centralPrecipitationMm = null)))
        assertFalse(hasWetZeroCentralAmount(d.copy(centralPrecipitationMm = 0.2)))
    }
    @Test fun genericParentAgreementIncludesMissingFamiliesAndNeverAssignsStormToLiquid() {
        val entries = models.take(3).zip(listOf(WeatherCondition.RAIN, WeatherCondition.DRIZZLE,
            WeatherCondition.THUNDERSTORM)) { m, c -> ForecastConsensus.Entry(m, c) }
        val d = WeatherConditionConsensus.resolveDecision(entries, supportModels = models)
        assertEquals(WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN, d.condition)
        assertNull(d.agreement)
        val detail = checkNotNull(d.agreementDetails)
        assertEquals(0.5, checkNotNull(detail.parentConditionAgreement), 1e-12)
        assertEquals(0.75, checkNotNull(detail.occurrenceAgreement), 1e-12)
        assertNull(detail.nativeSupport)
        assertTrue(hasCorroboratedOccurrence(d))
        assertEquals(ConditionVisualTreatment.NORMAL, conditionVisualTreatment(d.condition, d))
    }

    @Test fun mixedFrozenLiquidGenericDoesNotClaimEitherPhase() {
        val entries = models.zip(listOf(WeatherCondition.RAIN, WeatherCondition.DRIZZLE,
            WeatherCondition.SNOW, WeatherCondition.SNOW_SHOWERS)) { m, c -> ForecastConsensus.Entry(m, c) }
        val d = WeatherConditionConsensus.resolveDecision(entries, supportModels = models)
        assertEquals(WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN, d.condition)
        val detail = checkNotNull(d.agreementDetails)
        assertEquals(1.0, checkNotNull(detail.parentConditionAgreement), 1e-12)
        assertEquals(0.25, checkNotNull(detail.phaseAgreement), 1e-12)
        assertNull(d.agreement)
        assertEquals(ConditionVisualTreatment.ALTERNATIVES, conditionVisualTreatment(d.condition, d))
    }

}
