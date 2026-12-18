@file:kotlinx.serialization.UseSerializers(com.meteocompare.app.core.util.ArchiveInstantSerializer::class, com.meteocompare.app.core.util.ArchiveDateSerializer::class, com.meteocompare.app.core.util.ArchiveZoneSerializer::class)

package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import com.meteocompare.app.domain.model.WeatherModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Descriptive evidence, never a calibrated probability, severity or official warning. */
internal enum class ConvectiveSignal { NO_ELEVATED_SIGNAL, INSTABILITY, INSTABILITY_AND_PRECIPITATION, THUNDERSTORM_CODE }

@kotlinx.serialization.Serializable
internal data class ConvectiveHour(
    val instant: Instant,
    val capeMedian: Double?,
    val capeMin: Double?,
    val capeMax: Double?,
    val capeModelCount: Int,
    val unstableModelCount: Int,
    val coLocatedWetModelCount: Int,
    val thunderstormModelCount: Int,
    val weatherCodeModelCount: Int,
    val modelCount: Int,
    /** Unstable models with a valid next-hour precipitation accumulation. */
    val unstablePrecipitationModelCount: Int = 0,
    val capeByModel: Map<WeatherModel, Double> = emptyMap()
) {
    val signal: ConvectiveSignal get() = when {
        thunderstormModelCount > 0 -> ConvectiveSignal.THUNDERSTORM_CODE
        coLocatedWetModelCount > 0 -> ConvectiveSignal.INSTABILITY_AND_PRECIPITATION
        unstableModelCount > 0 -> ConvectiveSignal.INSTABILITY
        else -> ConvectiveSignal.NO_ELEVATED_SIGNAL
    }
}

@kotlinx.serialization.Serializable
internal data class DailyConvectivePotential(
    val peakCape: ConvectiveHour?,
    val strongestSignal: ConvectiveHour?,
    val capeHours: Int = 0
)

/** CAPE is instantaneous. Rain supporting the signal is the accumulation ending
 * one hour later (the following hour), from the SAME model. WMO codes are
 * evaluated independently, including models without CAPE. No cross-model pairing.
 * Missing values never vote against storms. The 1000 J/kg threshold is indicative.
 */
internal fun CityForecast.convectiveHours(start: Instant, endExclusive: Instant): List<ConvectiveHour> {
    if (start >= endExclusive) return emptyList()
    val times = sortedSetOf<Instant>()
    for (series in seriesByModel.values) {
        series.hourly.forEachTimestampInRange(start, endExclusive) { _, time -> times.add(time) }
    }
    return times.mapNotNull { time ->
        val cape = linkedMapOf<WeatherModel, Double>()
        var unstable = 0
        var wet = 0
        var rainSamples = 0
        var thunder = 0
        var codes = 0
        for ((model, series) in seriesByModel) {
            val h = series.hourly
            val index = h.indexOfTimestamp(time)
            if (index < 0) continue
            val c = ForecastPhysicalLimits.cape(h.cape.getOrNull(index))
            val code = ForecastPhysicalLimits.weatherCode(h.weatherCode.getOrNull(index))
            if (code != null) codes++
            if (code == 95 || code == 96 || code == 99) thunder++
            if (c != null) {
                cape[model] = c
                if (c >= 1000.0) {
                    unstable++
                    val rain = ForecastPhysicalLimits.precipitation(
                        HourlySampling.precipitationForSlot(h, index).amountMm
                    )
                    if (rain != null) {
                        rainSamples++
                        if (rain >= 0.1) wet++
                    }
                }
            }
        }
        if (cape.isEmpty() && thunder == 0) null else ConvectiveHour(
            time, finiteMedian(cape.values.toList()), cape.values.minOrNull(), cape.values.maxOrNull(), cape.size,
            unstable, wet, thunder, codes, seriesByModel.size, rainSamples, cape.toMap()
        )
    }
}

internal fun CityForecast.dailyConvectivePotential(date: LocalDate, zone: ZoneId): DailyConvectivePotential {
    return convectiveHours(date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant())
        .summarizeConvectiveHours()
}

/** Compute consecutive civil-day summaries from one hourly traversal. Use the same
 * half-open instant intervals as dailyConvectivePotential, including skipped days. */
internal fun CityForecast.dailyConvectivePotentials(
    firstDate: LocalDate, dayCount: Int, zone: ZoneId
): List<Pair<LocalDate, DailyConvectivePotential>> {
    if (dayCount <= 0) return emptyList()
    val hours = convectiveHours(firstDate.atStartOfDay(zone).toInstant(),
        firstDate.plusDays(dayCount.toLong()).atStartOfDay(zone).toInstant())
    var cursor = 0
    return List(dayCount) { offset ->
        val date = firstDate.plusDays(offset.toLong())
        val start = date.atStartOfDay(zone).toInstant()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant()
        while (cursor < hours.size && hours[cursor].instant < start) cursor++
        val first = cursor
        while (cursor < hours.size && hours[cursor].instant < end) cursor++
        date to hours.subList(first, cursor).summarizeConvectiveHours()
    }
}

private val convectiveSignalOrder = compareBy<ConvectiveHour> { it.signal.ordinal }
    .thenBy { it.thunderstormModelCount }.thenBy { it.coLocatedWetModelCount }
    .thenBy { it.unstableModelCount }.thenBy { it.capeMedian ?: -1.0 }

/** First chronological winner on ties, as with maxByOrNull/maxWithOrNull. */
internal fun List<ConvectiveHour>.summarizeConvectiveHours(): DailyConvectivePotential {
    var peak: ConvectiveHour? = null
    var strongest: ConvectiveHour? = null
    var capeHours = 0
    for (hour in this) {
        val cape = hour.capeMedian
        if (cape != null) {
            capeHours++
            if (peak == null || cape.compareTo(peak.capeMedian!!) > 0) peak = hour
        }
        if (hour.signal != ConvectiveSignal.NO_ELEVATED_SIGNAL &&
            (strongest == null || convectiveSignalOrder.compare(hour, strongest) > 0)) strongest = hour
    }
    return DailyConvectivePotential(peak, strongest, capeHours)
}

/** Exact local-hour forecast only; preserve zero, gaps and repeated DST hours. */
internal fun List<ConvectiveHour>.capeReadingAt(hour: Instant): Double? =
    firstOrNull { it.instant == hour }?.capeMedian
