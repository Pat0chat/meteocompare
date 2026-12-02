package com.meteocompare.app.ui.citylist

import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import com.meteocompare.app.domain.model.SCENARIO_HOUR_COUNT
import com.meteocompare.app.domain.model.ScenarioHour
import com.meteocompare.app.domain.model.WeatherScenario

/** Twelve elapsed-hour slots. Missing observations never become zero or shift another hour. */
internal const val SCENARIO_CHART_HOURS = SCENARIO_HOUR_COUNT

internal enum class ScenarioChartMetric(val value: (ScenarioHour) -> Double?) {
    TEMPERATURE({ it.temperatureC }),
    PRECIPITATION({ it.precipitationMm }),
    CLOUD({ it.cloudPercent?.toDouble() }),
    GUST({ it.gustKmh });

    fun accepts(value: Double): Boolean = value.isFinite() && when (this) {
        TEMPERATURE -> ForecastPhysicalLimits.temperature(value) != null
        CLOUD -> value in 0.0..100.0
        PRECIPITATION -> ForecastPhysicalLimits.precipitation(value) != null
        GUST -> ForecastPhysicalLimits.gust(value) != null
    }
}

internal data class ScenarioChartRange(val min: Double, val median: Double, val max: Double, val count: Int)

internal data class ScenarioChartSeries(
    val slots: List<ScenarioChartRange?>,
    val lower: Double,
    val upper: Double
) {
    fun fraction(value: Double): Float = ((value - lower) / (upper - lower)).coerceIn(0.0, 1.0).toFloat()
}

internal fun scenarioChartSeries(scenario: WeatherScenario, metric: ScenarioChartMetric): ScenarioChartSeries {
    val members = scenario.members.map { member -> member.hours.distinctBy { it.offset }.associateBy { it.offset } }
    val slots = List(SCENARIO_CHART_HOURS) { offset ->
        val values = members.mapNotNull { it[offset]?.let(metric.value)?.takeIf(metric::accepts) }.sorted()
        if (values.isEmpty()) null else {
            val middle = values.size / 2
            val median = if (values.size % 2 == 0) values[middle - 1] / 2 + values[middle] / 2 else values[middle]
            ScenarioChartRange(values.first(), median, values.last(), values.size)
        }
    }
    val valid = slots.filterNotNull()
    val min = valid.minOfOrNull { it.min } ?: 0.0
    val max = valid.maxOfOrNull { it.max } ?: 0.0
    val (lower, upper) = when (metric) {
        ScenarioChartMetric.CLOUD -> 0.0 to 100.0
        ScenarioChartMetric.TEMPERATURE -> (min - 1.0) to (max + 1.0)
        ScenarioChartMetric.PRECIPITATION, ScenarioChartMetric.GUST -> 0.0 to maxOf(1.0, max)
    }
    return ScenarioChartSeries(slots, lower, upper)
}
