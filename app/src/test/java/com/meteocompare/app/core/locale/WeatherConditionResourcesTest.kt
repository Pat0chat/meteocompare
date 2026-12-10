package com.meteocompare.app.core.locale

import com.meteocompare.app.R
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.util.*
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class WeatherConditionResourcesTest {

    @Test
    fun `chaque condition connue possède un libellé dédié`() {
        WeatherCondition.entries
            .filterNot { it == WeatherCondition.UNKNOWN }
            .forEach { condition ->
                assertNotEquals(
                    "$condition ne doit pas utiliser le libellé inconnu",
                    R.string.weather_unknown,
                    weatherConditionLabelRes(condition)
                )
            }
    }

    @Test
    fun `une condition absente et UNKNOWN utilisent le même libellé`() {
        assertEquals(
            weatherConditionLabelRes(WeatherCondition.UNKNOWN),
            weatherConditionLabelRes(null)
        )
    }
    @Test
    fun genericConditionsKeepDistinctEnumAndUsePublicResources() {
        val generic = WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN
        assertNotEquals(WeatherCondition.RAIN, generic)
        assertEquals(R.string.weather_rain, forecastConditionLabelRes(generic, null))
        assertEquals(R.string.weather_snow, forecastConditionLabelRes(WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN, null))
        assertEquals(R.string.weather_precip_type_uncertain, forecastConditionLabelRes(WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN, null))
        val ambiguous = com.meteocompare.app.domain.util.ConditionDecision(null,
            com.meteocompare.app.domain.util.ConditionStatus.AMBIGUOUS,
            com.meteocompare.app.domain.util.ConditionOrigin.MODEL_CONSENSUS)
        assertEquals(R.string.condition_explanation_no_condition, forecastConditionLabelRes(null, ambiguous))
        assertEquals(R.string.condition_forecast_unavailable, forecastConditionLabelRes(null, null))
    }

    @Test
    fun qualifiedPublicLabelsKeepSkyAndPrecipitationPhase() {
        val start = Instant.parse("2026-12-10T09:00:00Z")
        val detail = ConditionAgreementDetails(0.67, 1.0, 0.8, 0.5, 0.0, 0.0, 1.0 / 3, 1.0, 1.0 / 3, 2.0 / 3, 1.0)
        val dry = ConditionDecision(WeatherCondition.OVERCAST, ConditionStatus.ESTIMATED, ConditionOrigin.MODEL_CONSENSUS,
            coverage = 1.0, alternatives = listOf(WeatherCondition.DRIZZLE),
            timeWindow = ConditionTimeWindow(start, start.plusSeconds(3600), kind = ConditionWindowKind.HOURLY),
            precipitationEvidence = PrecipitationEvidence.DRY, agreementDetails = detail,
            centralPrecipitationMm = 0.18, precipitationProbabilityRaw = 0.52)
        assertEquals(R.string.public_cloudy_precip_possible, forecastConditionLabelRes(dry.condition, dry))
        val snow = dry.copy(condition = null, status = ConditionStatus.AMBIGUOUS,
            precipitationEvidence = PrecipitationEvidence.UNCERTAIN, skyCondition = WeatherCondition.OVERCAST,
            alternatives = listOf(WeatherCondition.SNOW), centralPrecipitationMm = 0.0, precipitationProbabilityRaw = 0.01,
            agreementDetails = detail.copy(traceShare = 0.5, measurableShare = 0.0, snowWithAmountShare = 0.5))
        assertEquals(R.string.public_cloudy_snow_possible, forecastConditionLabelRes(snow.condition, snow))
        val generic = dry.copy(condition = WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN, precipitationEvidence = PrecipitationEvidence.WET,
            alternatives = listOf(WeatherCondition.THUNDERSTORM), centralPrecipitationMm = 0.0)
        assertEquals(R.string.public_rain_possible, forecastConditionLabelRes(generic.condition, generic))
        val variable = dry.copy(condition = null, status = ConditionStatus.AMBIGUOUS, skyCondition = null,
            timeWindow = ConditionTimeWindow(start, start.plusSeconds(86400)),
            skyVoteShares = mapOf(WeatherCondition.CLEAR to 0.5, WeatherCondition.PARTLY_CLOUDY to 0.5),
            precipitationEvidence = PrecipitationEvidence.UNCERTAIN, centralPrecipitationMm = 0.0, precipitationProbabilityRaw = 0.32)
        assertEquals(R.string.public_variable_rain_possible, forecastConditionLabelRes(variable.condition, variable))
    }

}
