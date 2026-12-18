package com.meteocompare.app.ui.citydetail

import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.ForecastDisplayHorizon
import com.meteocompare.app.domain.util.ConvectiveSignal
import com.meteocompare.app.domain.util.DailyConvectivePotential
import com.meteocompare.app.domain.util.convectiveHours
import com.meteocompare.app.domain.util.dailyConvectivePotentials
import com.meteocompare.app.domain.util.dailyPrecipitationPeak
import com.meteocompare.app.domain.util.precipitationIntensityForHour
import java.time.Instant

/** Enrich ONLY the city-detail display grid, after the existing consensus and before UV.
 * This keeps widget, graphic view, confidence scores and event selection unchanged.
 * Diagnostic-only slots may exist in the display even when old variables are absent.
 */
internal fun List<SimplifiedTimelinePoint>.withAdaptationMetrics(
    forecast: CityForecast, mode: DisplayMode, now: Instant
): List<SimplifiedTimelinePoint> {
    val zone = resolveCityZone(forecast.city.timezone)
    return when (mode) {
        DisplayMode.HOURLY -> {
            val (start, end) = computeHourlyHorizon(forecast.city.timezone, now)
            val byInstant = associateBy { it.instant }
            val convection = forecast.convectiveHours(start, end).associateBy { it.instant }
            generateSequence(start) { it.plusSeconds(3600) }.takeWhile { it < end }.mapNotNull { instant ->
                val original = byInstant[instant]
                val rain = forecast.precipitationIntensityForHour(instant).takeIf { it.byModel.isNotEmpty() }
                val hour = convection[instant]
                val potential = hour?.let {
                    DailyConvectivePotential(it.takeIf { it.capeMedian != null },
                        it.takeIf { it.signal != ConvectiveSignal.NO_ELEVATED_SIGNAL },
                        if (it.capeMedian != null) 1 else 0)
                }
                if (original == null && rain == null && potential == null) null
                else (original ?: SimplifiedTimelinePoint(instant = instant)).copy(
                    precipitationPeak = rain, convectivePotential = potential)
            }.toList()
        }
        DisplayMode.DAILY -> {
            val today = now.atZone(zone).toLocalDate()
            val byDate = associateBy { it.date }
            forecast.dailyConvectivePotentials(today, ForecastDisplayHorizon.DAYS, zone).mapNotNull { (date, convection) ->
                val original = byDate[date]
                val rain = forecast.dailyPrecipitationPeak(date, zone).takeIf { it.byModel.isNotEmpty() }
                val potential = convection.takeIf {
                    it.peakCape != null || it.strongestSignal != null
                }
                if (original == null && rain == null && potential == null) null
                else (original ?: SimplifiedTimelinePoint(date = date)).copy(
                    precipitationPeak = rain, convectivePotential = potential)
            }
        }
    }
}

/** Shared geometry for compact rails: zero remains a real reading, null has no marker. */
internal fun adaptationFraction(value: Double, low: Double, high: Double): Float =
    if (!value.isFinite() || !low.isFinite() || !high.isFinite() || high <= low) 0f
    else ((value - low) / (high - low)).coerceIn(0.0, 1.0).toFloat()

internal enum class AdaptationMetric { RAIN_PEAK, CAPE }

internal fun adaptationScale(points: List<SimplifiedTimelinePoint>, metric: AdaptationMetric): Double = when (metric) {
    AdaptationMetric.RAIN_PEAK -> maxOf(1.0, points.mapNotNull { it.precipitationPeak?.maxMm ?: it.historicalPrecipitationPeakMm }.maxOrNull() ?: 0.0)
    AdaptationMetric.CAPE -> maxOf(1000.0, points.mapNotNull { it.convectivePotential?.peakCape?.capeMax ?: it.historicalCapeMax }.maxOrNull() ?: 0.0)
}

internal data class AdaptationReading(val value: Double?, val min: Double?, val max: Double?, val count: Int)

internal fun SimplifiedTimelinePoint.adaptationReading(mode: DisplayMode, metric: AdaptationMetric): AdaptationReading =
    when (metric) {
        AdaptationMetric.RAIN_PEAK -> AdaptationReading(
            if (mode == DisplayMode.DAILY) precipitationPeak?.medianMm ?: historicalPrecipitationPeakMm else precipitationPeak?.maxMm,
            precipitationPeak?.minMm, precipitationPeak?.maxMm, precipitationPeak?.byModel?.size ?: 0)
        AdaptationMetric.CAPE -> AdaptationReading(convectivePotential?.peakCape?.capeMedian ?: historicalCapeMax,
            convectivePotential?.peakCape?.capeMin, convectivePotential?.peakCape?.capeMax,
            convectivePotential?.peakCape?.capeModelCount ?: 0)
    }
