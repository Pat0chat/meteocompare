package com.meteocompare.app.ui.citydetail

import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.DayNormals
import com.meteocompare.app.domain.util.DailyThermalAnomalies
import com.meteocompare.app.domain.util.ThermalAnomaly
import com.meteocompare.app.domain.util.dailyThermalAnomalies
import com.meteocompare.app.domain.util.forEachDailyThermalPair
import java.time.LocalDate
import java.util.Locale

/** Climate diagnostics are keyed by the actual local forecast date, not by the
 * displayed (possibly weighted) temperature or by the device's timezone.
 * Keep these readings outside timeline points, consensus and event detection. */
internal fun dailyTimelineThermalAnomalies(
    dates: List<LocalDate>, forecast: CityForecast, normals: Map<Int, DayNormals>?
): Map<LocalDate, DailyThermalAnomalies> {
    if (normals.isNullOrEmpty()) return emptyMap()
    return buildMap {
        for (date in dates.distinct()) {
            forecast.dailyThermalAnomalies(date, normals)?.let { put(date, it) }
        }
    }
}

/** Single-source historical extremes against the same local normals; no model spread. */
internal fun historicalTimelineThermalAnomalies(points: List<SimplifiedTimelinePoint>, normals: Map<Int, DayNormals>?): Map<LocalDate, DailyThermalAnomalies> =
    buildMap {
        for (point in points) {
            val date = point.date ?: continue
            val normal = com.meteocompare.app.domain.util.validDayNormal(date, normals) ?: continue
            val high = point.tempMaxC?.let { ThermalAnomaly(it, normal.tempMaxNormal, 1) }
            val low = point.tempMinC?.let { ThermalAnomaly(it, normal.tempMinNormal, 1) }
            if (high != null || low != null) put(date, DailyThermalAnomalies(high, low))
        }
    }

/** A temperature difference never receives the Fahrenheit +32 offset. */
internal fun timelineThermalDeltaLabel(anomaly: ThermalAnomaly?, units: WeatherUnits, locale: Locale): String =
    units.signedDelta(anomaly?.deltaC, WeatherUnit.TEMPERATURE, 1, locale)

/** Model spread of anomalies relative to the same fixed local reference. */
@kotlinx.serialization.Serializable
internal data class ThermalDeltaRange(val lowC: Double, val highC: Double)
@kotlinx.serialization.Serializable
internal data class DailyThermalRanges(val max: ThermalDeltaRange?, val min: ThermalDeltaRange?)

internal fun dailyTimelineThermalRanges(
    forecast: CityForecast, anomalies: Map<LocalDate, DailyThermalAnomalies>
): Map<LocalDate, DailyThermalRanges> = anomalies.mapValues { (date, readings) ->
    var highMin = Double.POSITIVE_INFINITY
    var highMax = Double.NEGATIVE_INFINITY
    var lowMin = Double.POSITIVE_INFINITY
    var lowMax = Double.NEGATIVE_INFINITY
    var highCount = 0
    var lowCount = 0
    forecast.forEachDailyThermalPair(date) { high, low ->
        if (high != null) {
            highMin = minOf(highMin, high)
            highMax = maxOf(highMax, high)
            highCount++
        }
        if (low != null) {
            lowMin = minOf(lowMin, low)
            lowMax = maxOf(lowMax, low)
            lowCount++
        }
    }
    fun spread(reading: ThermalAnomaly?, count: Int, low: Double, high: Double): ThermalDeltaRange? =
        reading?.takeIf { count >= 2 && it.modelCount == count && it.referenceC.isFinite() }
            ?.let { ThermalDeltaRange(low - it.referenceC, high - it.referenceC) }
    DailyThermalRanges(spread(readings.max, highCount, highMin, highMax),
        spread(readings.min, lowCount, lowMin, lowMax))
}

/** Like the other timeline ranges: secondary, parenthesized model endpoints.
 * Signs and conversion apply to differences, not absolute temperatures. */
internal fun timelineThermalRangeLabel(range: ThermalDeltaRange?, units: WeatherUnits, locale: Locale): String? {
    if (range == null || !range.lowC.isFinite() || !range.highC.isFinite() || range.lowC > range.highC) return null
    fun endpoint(value: Double) = units.signedDelta(value, WeatherUnit.TEMPERATURE, 1, locale)
        .removeSuffix(units.suffix(WeatherUnit.TEMPERATURE))
    return "(${endpoint(range.lowC)}–${endpoint(range.highC)})"
}
