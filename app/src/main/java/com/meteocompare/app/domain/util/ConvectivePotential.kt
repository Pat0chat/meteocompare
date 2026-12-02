package com.meteocompare.app.domain.util

import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.ForecastPhysicalLimits
import com.meteocompare.app.domain.model.WeatherModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Descriptive evidence, never a calibrated probability, severity or official warning. */
internal enum class ConvectiveSignal { NO_ELEVATED_SIGNAL, INSTABILITY, INSTABILITY_AND_PRECIPITATION, THUNDERSTORM_CODE }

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
    val times = seriesByModel.values.flatMap { it.hourly.timestamps }
        .filter { it >= start && it < endExclusive }.distinct().sorted()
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
    val hours = convectiveHours(date.atStartOfDay(zone).toInstant(), date.plusDays(1).atStartOfDay(zone).toInstant())
    val peak = hours.filter { it.capeMedian != null }.maxByOrNull { it.capeMedian!! }
    val strongest = hours.filter { it.signal != ConvectiveSignal.NO_ELEVATED_SIGNAL }.maxWithOrNull(
        compareBy<ConvectiveHour> { it.signal.ordinal }
            .thenBy { it.thunderstormModelCount }.thenBy { it.coLocatedWetModelCount }
            .thenBy { it.unstableModelCount }.thenBy { it.capeMedian ?: -1.0 }
    )
    return DailyConvectivePotential(peak, strongest, hours.count { it.capeMedian != null })
}

/** Exact local-hour forecast only; preserve zero, gaps and repeated DST hours. */
internal fun List<ConvectiveHour>.capeReadingAt(hour: Instant): Double? =
    firstOrNull { it.instant == hour }?.capeMedian
