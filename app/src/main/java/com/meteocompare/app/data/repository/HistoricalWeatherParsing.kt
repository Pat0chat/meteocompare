package com.meteocompare.app.data.repository

import com.meteocompare.app.data.remote.dto.ArchiveResponseDto
import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import com.meteocompare.app.domain.model.HistoricalDay
import com.meteocompare.app.domain.model.HistoricalSource
import java.time.Duration
import java.time.LocalDate
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZoneId
import kotlin.math.roundToInt

internal fun parseHistory(response: ArchiveResponseDto, dates: List<LocalDate>, source: HistoricalSource): List<HistoricalDay> {
    val zone = runCatching { java.time.ZoneId.of(response.timezone) }.getOrNull() ?: return emptyList()
    val allowed = dates.associateBy(LocalDate::toString)
    val daily = response.daily
    // The API's ISO timestamps use its returned fixed UTC offset. Index by instant,
    // not by local clock text; precipitation is the preceding hour's accumulation.
    val hourly = response.hourly
    val offset = response.utcOffsetSeconds?.let { runCatching { ZoneOffset.ofTotalSeconds(it) }.getOrNull() }
    val hourlyAmounts = mutableMapOf<Instant, Double?>()
    if (hourly != null && offset != null) hourly.time.forEachIndexed { index, raw ->
        val instant = runCatching { LocalDateTime.parse(raw).toInstant(offset) }.getOrNull()
            ?: return@forEachIndexed
        // Duplicates are ambiguous, including duplicates of a missing reading.
        hourlyAmounts[instant] = if (hourlyAmounts.containsKey(instant)) null
            else ForecastPhysicalLimits.precipitation(hourly.precipitation?.getOrNull(index))
    }
    val unique = daily.time.groupingBy { it }.eachCount()
    return daily.time.mapIndexedNotNull { i, raw ->
        val date = allowed[raw] ?: return@mapIndexedNotNull null
        if (unique[raw] != 1) return@mapIndexedNotNull null
        val (max, min) = ForecastPhysicalLimits.dailyTemperaturePair(daily.tempMax.getOrNull(i), daily.tempMin?.getOrNull(i))
        val length = Duration.between(date.atStartOfDay(zone), date.plusDays(1).atStartOfDay(zone)).seconds
        val wind = ForecastPhysicalLimits.wind(daily.windSpeedMax?.getOrNull(i))
        val (apparentMax, apparentMin) = ForecastPhysicalLimits.dailyTemperaturePair(
            daily.apparentMax?.getOrNull(i), daily.apparentMin?.getOrNull(i))
        fun percent(value: Double?) = value?.takeIf { it.isFinite() && it in 0.0..100.0 }?.roundToInt()
        HistoricalDay(raw, source, max, min, ForecastPhysicalLimits.precipitation(daily.precipSum?.getOrNull(i)), wind,
            ForecastPhysicalLimits.gust(daily.gustMax?.getOrNull(i))?.takeIf { wind == null || it >= wind },
            daily.sunshineDuration?.getOrNull(i)?.takeIf { it.isFinite() && it in 0.0..length.toDouble() },
            ForecastPhysicalLimits.weatherCode(daily.weatherCode?.getOrNull(i)),
            apparentMax = apparentMax, apparentMin = apparentMin,
            cloudCoverPercent = percent(daily.cloudCoverMean?.getOrNull(i)),
            humidityPercent = percent(daily.humidityMean?.getOrNull(i)),
            dewPointC = ForecastPhysicalLimits.dewPoint(daily.dewPointMean?.getOrNull(i))?.takeIf { max == null || it <= max },
            pressureHpa = ForecastPhysicalLimits.pressure(daily.pressureMean?.getOrNull(i)),
            windDirectionDeg = daily.windDirection?.getOrNull(i)?.takeIf { it.isFinite() && it in 0.0..360.0 }?.roundToInt(),
            uvIndex = daily.uvIndexMax?.getOrNull(i)?.takeIf { source == HistoricalSource.RECENT_MODEL_ESTIMATE && it.isFinite() && it >= 0.0 },
            capeMax = ForecastPhysicalLimits.cape(daily.capeMax?.getOrNull(i))?.takeIf { source == HistoricalSource.RECENT_MODEL_ESTIMATE },
            precipitationPeakMm = historicalPrecipitationPeak(date, zone, hourlyAmounts)
        ).takeIf { it.hasData }
    }
}

/** Exact peak only when every one-hour accumulation of the civil day is available.
 * The last interval ends at the next midnight, not at 23:00. */
internal fun historicalPrecipitationPeak(date: LocalDate, zone: ZoneId, values: Map<Instant, Double?>): Double? {
    val start = date.atStartOfDay(zone).toInstant()
    val end = date.plusDays(1).atStartOfDay(zone).toInstant()
    val seconds = Duration.between(start, end).seconds
    if (seconds <= 0 || seconds % 3600L != 0L) return null
    var peak = 0.0
    var cursor = start.plusSeconds(3600)
    while (cursor <= end) {
        val amount = ForecastPhysicalLimits.precipitation(values[cursor]) ?: return null
        peak = maxOf(peak, amount)
        cursor = cursor.plusSeconds(3600)
    }
    return peak
}
