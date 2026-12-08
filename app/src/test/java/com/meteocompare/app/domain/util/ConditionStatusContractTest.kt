package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.DailyForecast
import com.meteocompare.app.domain.model.ForecastSeries
import com.meteocompare.app.domain.model.HourlyForecast
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class ConditionStatusContractTest {
    private val day = LocalDate.parse("2026-11-13")
    private val zone = ZoneId.of("Europe/Paris")
    private fun series(times: List<Instant>, codes: List<Int?>, clouds: List<Int?> = emptyList()) = ForecastSeries(
        WeatherModel.GFS,
        HourlyForecast(times, emptyList(), emptyList(), emptyList(), codes, cloudCover = clouds),
        DailyForecast(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
    )
    private fun times(day: LocalDate = this.day, zone: ZoneId = this.zone): List<Instant> {
        val start = day.atStartOfDay(zone).toInstant()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant()
        return generateSequence(start) { it.plusSeconds(3600) }.takeWhile { it < end }.toList()
    }

    @Test fun `ordinary estimated and reliable icons share the normal treatment`() {
        val cases = listOf(
            ConditionStatus.RELIABLE to ConditionVisualTreatment.NORMAL,
            ConditionStatus.ESTIMATED to ConditionVisualTreatment.NORMAL,
            ConditionStatus.AMBIGUOUS to ConditionVisualTreatment.ALTERNATIVES,
            ConditionStatus.INCOMPLETE to ConditionVisualTreatment.PARTIAL_MARKER,
            ConditionStatus.UNAVAILABLE to ConditionVisualTreatment.NO_DATA
        )
        for ((status, treatment) in cases) {
            val condition = if (status == ConditionStatus.UNAVAILABLE) null else WeatherCondition.CLEAR
            val d = ConditionDecision(condition, status, ConditionOrigin.NONE)
            assertEquals(status.toString(), treatment, conditionVisualTreatment(condition, d))
        }
        assertEquals(ConditionVisualTreatment.NO_DATA, conditionVisualTreatment(null, null))
        assertEquals(ConditionVisualTreatment.NORMAL, conditionVisualTreatment(WeatherCondition.RAIN, null))
    }

    @Test fun `alternatives never include unknown or duplicate conditions`() {
        val d = ConditionDecision(null, ConditionStatus.AMBIGUOUS, ConditionOrigin.MODEL_CONSENSUS,
            alternatives = listOf(WeatherCondition.RAIN, WeatherCondition.UNKNOWN, WeatherCondition.RAIN,
                WeatherCondition.CLEAR, WeatherCondition.FOG))
        assertEquals(listOf(WeatherCondition.RAIN, WeatherCondition.CLEAR), visibleConditionAlternatives(d))
        assertEquals(emptyList<WeatherCondition>(), visibleConditionAlternatives(null))
    }

    @Test fun `majority proof with a gap remains explicitly incomplete`() {
        val t = times()
        val result = ConditionDecisionEngine.periodBetween(series(t, List(t.size) { if (it < 14) 0 else null }),
            t.first(), t.last().plusSeconds(3600))
        assertEquals(WeatherCondition.CLEAR, result.condition)
        assertEquals(ConditionStatus.INCOMPLETE, result.status)
        assertEquals(true, ConditionReason.IRREVERSIBLE_MAJORITY in result.reasons)
        assertEquals(true, ConditionReason.PARTIAL_PERIOD in result.reasons)
        assertEquals(ConditionVisualTreatment.PARTIAL_MARKER,
            conditionVisualTreatment(result.condition, result))
    }

    @Test fun `complete but estimated and partly estimated are not labelled native`() {
        val t = times()
        val allEstimated = ConditionDecisionEngine.periodBetween(series(t, List(t.size) { null },
            clouds = List(t.size) { 0 }), t.first(), t.last().plusSeconds(3600))
        assertEquals(WeatherCondition.CLEAR, allEstimated.condition)
        assertEquals(ConditionStatus.ESTIMATED, allEstimated.status)
        val mixed = ConditionDecisionEngine.periodBetween(series(t, List(t.size) { if (it < 10) 0 else null },
            clouds = List(t.size) { 0 }), t.first(), t.last().plusSeconds(3600))
        assertEquals(WeatherCondition.CLEAR, mixed.condition)
        assertEquals(ConditionStatus.ESTIMATED, mixed.status)
    }

    @Test fun `unknown periods remain unavailable and explain why`() {
        val t = times()
        val result = ConditionDecisionEngine.periodBetween(series(t, List(t.size) { null }),
            t.first(), t.last().plusSeconds(3600))
        assertEquals(null, result.condition)
        assertEquals(ConditionStatus.UNAVAILABLE, result.status)
        assertEquals(ConditionVisualTreatment.NO_DATA, conditionVisualTreatment(result.condition, result))
        assertEquals(true, ConditionReason.MISSING_DATA in result.reasons)
    }

    @Test fun `period status and coverage never depend on the number of repeated timestamps`() {
        val t = times()
        val duplicated = t + List(50) { t[0] }
        val forecast = series(duplicated, List(t.size) { if (it < 14) 0 else null } + List(50) { 0 })
        val result = ConditionDecisionEngine.periodBetween(forecast, t.first(), t.last().plusSeconds(3600))
        assertEquals(ConditionStatus.INCOMPLETE, result.status)
        assertEquals(14.0 / 24.0, result.coverage, 1e-9)
    }

    @Test fun `native code has priority over incompatible inferred evidence`() {
        val t = times()
        val result = ConditionDecisionEngine.hourly(series(t.take(1), listOf(61), clouds = listOf(0)).hourly, 0)
        assertEquals(WeatherCondition.RAIN, result.condition)
        assertEquals(ConditionStatus.RELIABLE, result.status)
    }

    @Test fun `public precipitation decision respects quantitative evidence and missing data`() {
        val start = times().first()
        val tie = ConditionDecision(null, ConditionStatus.AMBIGUOUS, ConditionOrigin.MODEL_CONSENSUS,
            coverage = 1.0, alternatives = listOf(WeatherCondition.OVERCAST, WeatherCondition.DRIZZLE),
            timeWindow = ConditionTimeWindow(start, start.plusSeconds(3600), zone, ConditionWindowKind.HOURLY),
            precipitationEvidence = PrecipitationEvidence.UNCERTAIN, skyCondition = WeatherCondition.OVERCAST,
            centralPrecipitationMm = 0.75, precipitationProbabilityRaw = 0.60,
            agreementDetails = ConditionAgreementDetails(null, 1.0, 1.0, null, 0.0, 0.0, 0.5, 1.0, 0.5, 0.5, 1.0))
        fun public(d: ConditionDecision) = publicForecastCondition(d.condition, d)
        assertEquals(PublicForecastQualifier.PRECIPITATION_PROBABLE, public(tie).qualifier)
        assertEquals(PublicForecastQualifier.PRECIPITATION_POSSIBLE, public(tie.copy(precipitationProbabilityRaw = 0.599)).qualifier)
        assertEquals(WeatherCondition.OVERCAST, public(tie.copy(precipitationProbabilityRaw = 0.599)).condition)
        assertEquals(PublicForecastQualifier.NORMAL, public(tie.copy(coverage = 0.5)).qualifier)
        assertEquals(PublicForecastQualifier.NORMAL, public(tie.copy(precipitationProbabilityRaw = Double.NaN)).qualifier)
        val traces = tie.copy(precipitationProbabilityRaw = 0.10, centralPrecipitationMm = 0.0,
            agreementDetails = checkNotNull(tie.agreementDetails).copy(traceShare = 0.5, measurableShare = 0.0))
        assertEquals(PublicForecastQualifier.TRACE_POSSIBLE, public(traces).qualifier)
        for (risk in listOf(0.099, 0.10, 0.101, 0.15, 0.199)) {
            assertEquals(PublicForecastQualifier.TRACE_POSSIBLE, public(traces.copy(precipitationProbabilityRaw = risk)).qualifier)
            assertEquals(PublicForecastQualifier.PRECIPITATION_POSSIBLE, public(tie.copy(centralPrecipitationMm = 0.0, precipitationProbabilityRaw = risk)).qualifier)
        }
        assertEquals(PublicForecastQualifier.PRECIPITATION_POSSIBLE, public(traces.copy(precipitationProbabilityRaw = 0.20)).qualifier)
        val snow = tie.copy(condition = WeatherCondition.SNOW, status = ConditionStatus.ESTIMATED,
            precipitationEvidence = PrecipitationEvidence.WET, centralPrecipitationMm = 0.0, precipitationProbabilityRaw = 0.34)
        assertEquals(WeatherCondition.SNOW, public(snow).condition)
        assertEquals(PublicForecastQualifier.PRECIPITATION_POSSIBLE, public(snow).qualifier)
        assertEquals(PublicForecastQualifier.NORMAL, public(traces.copy(alternatives = listOf(WeatherCondition.OVERCAST, WeatherCondition.FREEZING_RAIN))).qualifier)
        assertEquals(PublicForecastQualifier.NORMAL, public(traces.copy(agreementDetails = checkNotNull(traces.agreementDetails).copy(amountCoverage = 0.5))).qualifier)
    }

}
