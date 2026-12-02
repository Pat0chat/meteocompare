package com.meteocompare.app.ui.citylist

import com.meteocompare.app.domain.model.ScenarioHour
import com.meteocompare.app.domain.model.ScenarioMember
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.model.WeatherScenario
import com.meteocompare.app.domain.model.WeatherScenarioKind
import org.junit.Assert.*
import org.junit.Test

class ScenarioChartDataTest {
    private fun scenario(vararg members: ScenarioMember) = WeatherScenario(
        WeatherScenarioKind.RAIN, modelCount = members.size, totalModelCount = members.size + 1,
        members = members.toList()
    )

    @Test fun ranges_and_median_use_only_the_scenario_and_match_elapsed_offsets() {
        val data = scenario(
            ScenarioMember(WeatherModel.GFS, listOf(ScenarioHour(3, precipitationMm = 8.0), ScenarioHour(0, precipitationMm = 0.0))),
            ScenarioMember(WeatherModel.ECMWF, listOf(ScenarioHour(3, precipitationMm = 2.0)))
        )
        val series = scenarioChartSeries(data, ScenarioChartMetric.PRECIPITATION)
        assertEquals(12, series.slots.size)
        assertEquals(ScenarioChartRange(0.0, 0.0, 0.0, 1), series.slots[0])
        assertNull(series.slots[1])
        assertEquals(ScenarioChartRange(2.0, 5.0, 8.0, 2), series.slots[3])
        assertEquals(0.0, series.lower, 0.0)
        assertEquals(8.0, series.upper, 0.0)
    }

    @Test fun invalid_and_missing_values_are_not_replaced_by_zero() {
        val data = scenario(ScenarioMember(WeatherModel.GFS, listOf(
            ScenarioHour(0, temperatureC = Double.NaN, precipitationMm = -1.0, cloudPercent = 110, gustKmh = Double.POSITIVE_INFINITY),
            ScenarioHour(1, temperatureC = -15.0, precipitationMm = 0.0, cloudPercent = 0, gustKmh = 0.0)
        )))
        ScenarioChartMetric.entries.forEach { metric ->
            val series = scenarioChartSeries(data, metric)
            assertNull(series.slots[0])
            assertTrue(series.slots[1] != null)
            assertTrue(series.upper > series.lower)
            assertTrue(series.fraction(series.slots[1]!!.median) in 0f..1f)
        }
    }

    @Test fun empty_flat_and_negative_series_have_finite_scales() {
        ScenarioChartMetric.entries.forEach { metric ->
            val empty = scenarioChartSeries(scenario(), metric)
            assertTrue(empty.slots.all { it == null })
            assertTrue(empty.upper > empty.lower)
        }
        val data = scenario(ScenarioMember(WeatherModel.GFS, List(12) { ScenarioHour(it, temperatureC = -20.0) }))
        val series = scenarioChartSeries(data, ScenarioChartMetric.TEMPERATURE)
        assertEquals(0.5, series.fraction(-20.0).toDouble(), 0.0001)
    }
}
