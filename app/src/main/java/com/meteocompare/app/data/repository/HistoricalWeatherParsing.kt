package com.meteocompare.app.data.repository

import com.meteocompare.app.data.remote.dto.ArchiveResponseDto
import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import com.meteocompare.app.domain.model.HistoricalDay
import com.meteocompare.app.domain.model.HistoricalSource
import java.time.Duration
import java.time.LocalDate

internal fun parseHistory(response: ArchiveResponseDto, dates: List<LocalDate>, source: HistoricalSource): List<HistoricalDay> {
    val zone = runCatching { java.time.ZoneId.of(response.timezone) }.getOrNull() ?: return emptyList()
    val allowed = dates.associateBy(LocalDate::toString)
    val daily = response.daily
    val unique = daily.time.groupingBy { it }.eachCount()
    return daily.time.mapIndexedNotNull { i, raw ->
        val date = allowed[raw] ?: return@mapIndexedNotNull null
        if (unique[raw] != 1) return@mapIndexedNotNull null
        val (max, min) = ForecastPhysicalLimits.dailyTemperaturePair(daily.tempMax.getOrNull(i), daily.tempMin?.getOrNull(i))
        val length = Duration.between(date.atStartOfDay(zone), date.plusDays(1).atStartOfDay(zone)).seconds
        val wind = ForecastPhysicalLimits.wind(daily.windSpeedMax?.getOrNull(i))
        HistoricalDay(raw, source, max, min, ForecastPhysicalLimits.precipitation(daily.precipSum?.getOrNull(i)), wind,
            ForecastPhysicalLimits.gust(daily.gustMax?.getOrNull(i))?.takeIf { wind == null || it >= wind },
            daily.sunshineDuration?.getOrNull(i)?.takeIf { it.isFinite() && it in 0.0..length.toDouble() },
            ForecastPhysicalLimits.weatherCode(daily.weatherCode?.getOrNull(i))).takeIf { it.hasData }
    }
}
