package com.meteocompare.app.core.locale

import com.meteocompare.app.R
import com.meteocompare.app.domain.model.WeatherCondition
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
        assertEquals(R.string.weather_liquid_uncertain, forecastConditionLabelRes(generic, null))
        assertEquals(R.string.weather_frozen_uncertain, forecastConditionLabelRes(WeatherCondition.FROZEN_PRECIPITATION_UNCERTAIN, null))
        assertEquals(R.string.weather_precip_type_uncertain, forecastConditionLabelRes(WeatherCondition.PRECIPITATION_TYPE_UNCERTAIN, null))
        val ambiguous = com.meteocompare.app.domain.util.ConditionDecision(null,
            com.meteocompare.app.domain.util.ConditionStatus.AMBIGUOUS,
            com.meteocompare.app.domain.util.ConditionOrigin.MODEL_CONSENSUS)
        assertEquals(R.string.condition_explanation_no_condition, forecastConditionLabelRes(null, ambiguous))
        assertEquals(R.string.condition_forecast_unavailable, forecastConditionLabelRes(null, null))
    }

}
