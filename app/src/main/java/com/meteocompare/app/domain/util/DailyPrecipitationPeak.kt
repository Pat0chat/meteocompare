package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import com.meteocompare.app.domain.model.HourlyForecast
import com.meteocompare.app.domain.model.WeatherModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.Duration

/** Amount for the strongest available one-hour accumulation, not an instantaneous rate. */
internal data class HourlyPrecipitationPeak(
    val amountMm: Double,
    val start: Instant,
    val end: Instant,
    val validHours: Int,
    val expectedHours: Int
) {
    val complete: Boolean get() = validHours == expectedHours
}

internal data class DailyPrecipitationPeak(val byModel: Map<WeatherModel, HourlyPrecipitationPeak>) {
    private val amounts = byModel.values.map { it.amountMm }.sorted()
    val medianMm: Double? get() = amounts.takeIf { it.isNotEmpty() }?.let {
        if (it.size % 2 == 1) it[it.size / 2] else it[it.size / 2 - 1] / 2 + it[it.size / 2] / 2
    }
    val minMm: Double? get() = amounts.firstOrNull()
    val maxMm: Double? get() = amounts.lastOrNull()
    val completeModels: Int get() = byModel.values.count { it.complete }
    val strongest: HourlyPrecipitationPeak? get() = byModel.values
        .sortedWith(compareByDescending<HourlyPrecipitationPeak> { it.amountMm }.thenBy { it.start })
        .firstOrNull()
}

/** Open-Meteo timestamps each accumulation at H, representing [H-1h,H).
 * Midnight belongs to the preceding day; absolute instants preserve DST and
 * fractional UTC offsets. Missing/invalid values are never interpreted as zero.
 */
internal fun HourlyForecast.dailyPrecipitationPeak(date: LocalDate, zone: ZoneId): HourlyPrecipitationPeak? {
    val start = date.atStartOfDay(zone).toInstant()
    val end = date.plusDays(1).atStartOfDay(zone).toInstant()
    val expected = kotlin.math.ceil(Duration.between(start, end).seconds / 3600.0).toInt()
    if (expected <= 0) return null
    val values = sortedMapOf<Instant, Double>()
    val seen = hashSetOf<Instant>()
    timestamps.forEachIndexed { index, timestamp ->
        if (timestamp > start && timestamp <= end && timestamp.minusSeconds(3600) >= start &&
            Duration.between(start, timestamp).seconds % 3600L == 0L && seen.add(timestamp)) {
            // Same first-row policy as HourlyForecast.exactIndex, including invalid duplicates.
            ForecastPhysicalLimits.precipitation(precipitation.getOrNull(index))?.let {
                values[timestamp] = it
            }
        }
    }
    val peak = values.entries.maxByOrNull { it.value } ?: return null
    return HourlyPrecipitationPeak(peak.value, peak.key.minusSeconds(3600), peak.key, values.size, expected)
}

internal fun CityForecast.dailyPrecipitationPeak(date: LocalDate, zone: ZoneId): DailyPrecipitationPeak =
    DailyPrecipitationPeak(seriesByModel.mapNotNull { (model, series) ->
        series.hourly.dailyPrecipitationPeak(date, zone)?.let { model to it }
    }.toMap())

/** The displayed hour is [start,start+1h). Never substitute a preceding or
 * adjacent accumulation. Keep dry models and exclude invalid/missing values. */
internal fun CityForecast.precipitationIntensityForHour(start: Instant): DailyPrecipitationPeak {
    val end = start.plusSeconds(3600)
    return DailyPrecipitationPeak(seriesByModel.mapNotNull { (model, series) ->
        val index = series.hourly.indexOfTimestamp(start)
        val amount = if (index >= 0) ForecastPhysicalLimits.precipitation(
            HourlySampling.precipitationForSlot(series.hourly, index).amountMm
        ) else null
        amount?.let { model to HourlyPrecipitationPeak(it, start, end, 1, 1) }
    }.toMap())
}
