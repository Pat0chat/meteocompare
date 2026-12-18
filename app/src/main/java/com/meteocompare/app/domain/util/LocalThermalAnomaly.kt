package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.DayNormals
import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import java.time.LocalDate

/** Indicative deviation bands, not climatological percentiles or health warnings. */
internal enum class ThermalAnomalyBand { MUCH_COOLER, COOLER, NEAR_REFERENCE, WARMER, MUCH_WARMER }

@kotlinx.serialization.Serializable
internal data class ThermalAnomaly(val forecastC: Double, val referenceC: Double, val modelCount: Int) {
    val deltaC: Double get() = forecastC - referenceC
    val band: ThermalAnomalyBand get() = when {
        deltaC >= 5.0 -> ThermalAnomalyBand.MUCH_WARMER
        deltaC >= 3.0 -> ThermalAnomalyBand.WARMER
        deltaC <= -5.0 -> ThermalAnomalyBand.MUCH_COOLER
        deltaC <= -3.0 -> ThermalAnomalyBand.COOLER
        else -> ThermalAnomalyBand.NEAR_REFERENCE
    }
}

@kotlinx.serialization.Serializable
internal data class DailyThermalAnomalies(val max: ThermalAnomaly?, val min: ThermalAnomaly?)

internal fun validDayNormal(date: LocalDate, normals: Map<Int, DayNormals>?): DayNormals? =
    normals?.get(DayNormals.key(date.monthValue, date.dayOfMonth))?.takeIf {
        it.month == date.monthValue && it.day == date.dayOfMonth &&
            ForecastPhysicalLimits.temperature(it.tempMaxNormal) != null &&
            ForecastPhysicalLimits.temperature(it.tempMinNormal) != null && it.tempMaxNormal >= it.tempMinNormal
    }

internal fun finiteMedian(values: List<Double>): Double? {
    val sorted = values.filter(Double::isFinite).sorted()
    if (sorted.isEmpty()) return null
    val middle = sorted.size / 2
    return if (sorted.size % 2 == 0) sorted[middle - 1] / 2 + sorted[middle] / 2 else sorted[middle]
}

/** Compare equivalent daily extremes, never an hourly temperature to a daily mean.
 * Uses an unweighted model median independently of the selected consensus engine.
 * The reference is the existing ~10-year ERA5 same-calendar-day mean.
 */
internal fun CityForecast.dailyThermalAnomalies(date: LocalDate, normals: Map<Int, DayNormals>?): DailyThermalAnomalies? {
    val normal = validDayNormal(date, normals) ?: return null
    val max = ArrayList<Double>(seriesByModel.size)
    val min = ArrayList<Double>(seriesByModel.size)
    forEachDailyThermalPair(date) { high, low ->
        if (high != null) max.add(high)
        if (low != null) min.add(low)
    }
    return DailyThermalAnomalies(
        finiteMedian(max)?.let { ThermalAnomaly(it, normal.tempMaxNormal, max.size) },
        finiteMedian(min)?.let { ThermalAnomaly(it, normal.tempMinNormal, min.size) }
    ).takeIf { it.max != null || it.min != null }
}

/** Shared model selection for the historical median and its display-only spread. */
internal inline fun CityForecast.forEachDailyThermalPair(date: LocalDate, action: (Double?, Double?) -> Unit) {
    for (series in seriesByModel.values) {
        val i = series.daily.indexOfDate(date)
        if (i < 0) continue
        val (high, low) = ForecastPhysicalLimits.dailyTemperaturePair(
            series.daily.tempMax.getOrNull(i), series.daily.tempMin.getOrNull(i)
        )
        action(high, low)
    }
}

/** An instantaneous temperature exceeding the local typical daily maximum is
 * a lower bound on the warm anomaly of the eventual daily maximum. It is not
 * an hourly climatology. Missing reference never triggers an anomaly. */
internal fun warmAnomalyAboveDailyMax(date: LocalDate, temperature: Double?, normals: Map<Int, DayNormals>?): Double? {
    val normal = validDayNormal(date, normals) ?: return null
    return ForecastPhysicalLimits.temperature(temperature)?.minus(normal.tempMaxNormal)
}
