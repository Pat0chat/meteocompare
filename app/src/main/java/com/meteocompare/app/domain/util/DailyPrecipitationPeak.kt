@file:kotlinx.serialization.UseSerializers(com.meteocompare.app.core.util.ArchiveInstantSerializer::class, com.meteocompare.app.core.util.ArchiveDateSerializer::class, com.meteocompare.app.core.util.ArchiveZoneSerializer::class)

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
@kotlinx.serialization.Serializable
internal data class HourlyPrecipitationPeak(
    val amountMm: Double,
    val start: Instant,
    val end: Instant,
    val validHours: Int,
    val expectedHours: Int
) {
    val complete: Boolean get() = validHours == expectedHours
}

@kotlinx.serialization.Serializable
internal data class DailyPrecipitationPeak(val byModel: Map<WeatherModel, HourlyPrecipitationPeak>) {
    @kotlinx.serialization.Transient
    private val amounts = byModel.values.map { it.amountMm }.sorted()
    val medianMm: Double? get() = amounts.takeIf { it.isNotEmpty() }?.let {
        if (it.size % 2 == 1) it[it.size / 2] else it[it.size / 2 - 1] / 2 + it[it.size / 2] / 2
    }
    val minMm: Double? get() = amounts.firstOrNull()
    val maxMm: Double? get() = amounts.lastOrNull()
    val completeModels: Int get() = byModel.values.count { it.complete }
    val strongest: HourlyPrecipitationPeak? get() = byModel.values
        .minWithOrNull(compareByDescending<HourlyPrecipitationPeak> { it.amountMm }.thenBy { it.start })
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
    val seen = hashSetOf<Instant>()
    var validHours = 0
    var peakAmount: Double? = null
    var peakEnd: Instant? = null
    forEachTimestampInRange(start, end, includeEnd = true) { index, timestamp ->
        if (timestamp > start && timestamp.minusSeconds(3600) >= start &&
            Duration.between(start, timestamp).seconds % 3600L == 0L && seen.add(timestamp)) {
            // Same first-row policy as HourlyForecast.exactIndex, including invalid duplicates.
            val amount = ForecastPhysicalLimits.precipitation(precipitation.getOrNull(index))
                ?: return@forEachTimestampInRange
            validHours++
            val previous = peakAmount
            // Match the sorted-map maximum, including signed zero and earliest ties.
            val comparison = previous?.let { amount.compareTo(it) } ?: 1
            if (comparison > 0 || (comparison == 0 && timestamp < requireNotNull(peakEnd))) {
                peakAmount = amount
                peakEnd = timestamp
            }
        }
    }
    val amount = peakAmount ?: return null
    val timestamp = requireNotNull(peakEnd)
    return HourlyPrecipitationPeak(amount, timestamp.minusSeconds(3600), timestamp, validHours, expected)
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
