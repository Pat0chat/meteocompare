package com.meteocompare.app.ui.citydetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.meteocompare.app.core.units.LocalWeatherUnits
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.domain.model.UnitSystem
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.util.ConvectiveHour
import com.meteocompare.app.domain.util.DailyConvectivePotential
import com.meteocompare.app.domain.util.DailyPrecipitationPeak
import com.meteocompare.app.domain.util.DailyThermalAnomalies
import com.meteocompare.app.domain.util.HourlyPrecipitationPeak
import com.meteocompare.app.domain.util.ThermalAnomaly
import com.meteocompare.app.ui.preview.MeteoComponentPreview
import com.meteocompare.app.ui.preview.MeteoPreviewSurface
import java.time.Instant
import java.time.ZoneId

private val zone = ZoneId.of("Asia/Manila")
private val start = Instant.parse("2026-07-14T16:00:00Z")
private val thermal = DailyThermalAnomalies(ThermalAnomaly(34.0, 29.5, 6), ThermalAnomaly(23.0, 25.0, 5))
private val rain = DailyPrecipitationPeak(mapOf(
    WeatherModel.GFS to HourlyPrecipitationPeak(25.4, start.plusSeconds(3600), start.plusSeconds(7200), 24, 24),
    WeatherModel.ECMWF to HourlyPrecipitationPeak(7.6, start.plusSeconds(7200), start.plusSeconds(10800), 18, 24)
))
private fun capeHour(index: Int, median: Double) = ConvectiveHour(
    instant = start.plusSeconds(index * 3600L), capeMedian = median, capeMin = median / 2,
    capeMax = median * 1.5, capeModelCount = 2, unstableModelCount = if (median >= 1000) 2 else 0,
    coLocatedWetModelCount = if (median >= 1000) 1 else 0, thunderstormModelCount = 0,
    weatherCodeModelCount = 2, modelCount = 2, unstablePrecipitationModelCount = if (median >= 1000) 2 else 0,
    capeByModel = mapOf(WeatherModel.GFS to median * 1.5, WeatherModel.ECMWF to median / 2)
)
private val hours = listOf(0.0, 500.0, 2200.0, 1700.0, 200.0).mapIndexed(::capeHour)
private val potential = DailyConvectivePotential(hours[2], hours[2], hours.size)

@MeteoComponentPreview
@Composable
private fun AdaptationSummaryPreview() {
    MeteoPreviewSurface {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ThermalAnomalyGraphic(thermal, WeatherUnits())
            SummarySectionDivider()
            PrecipitationPeakGraphic(rain, zone, WeatherUnits())
            SummarySectionDivider()
            TodayConvectivePotentialGraphic(potential, zone, WeatherUnits(), hours, start, start.plusSeconds(86400),
                currentHour = hours[1].instant, localityKey = "preview")
        }
    }
}

@MeteoComponentPreview
@Composable
private fun AdaptationThermalDetailPreview() {
    MeteoPreviewSurface {
        Column(Modifier.padding(12.dp)) {
            ThermalAnomalyDetailGraph(thermal, WeatherUnits(UnitSystem.IMPERIAL))
        }
    }
}

@MeteoComponentPreview
@Composable
private fun AdaptationCapeExpandedPreview() {
    MeteoPreviewSurface {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ConvectivePotentialGraphic(potential, zone, WeatherUnits(), hours, start, start.plusSeconds(86400))
            ConvectivePotentialSummary(potential, zone, WeatherUnits())
        }
    }
}

@Preview(name = "Compact peak and CAPE / German / large font", widthDp = 320, locale = "de", fontScale = 1.3f, showBackground = true)
@MeteoComponentPreview
@Composable
private fun AdaptationChronologyPreview() {
    val point = SimplifiedTimelinePoint(date = start.atZone(zone).toLocalDate(), precipitationPeak = rain, convectivePotential = potential)
    MeteoPreviewSurface {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (mode in DisplayMode.entries) {
                Text(mode.name, style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (ranges in listOf(false, true)) {
                        Column(Modifier.width(timelineColumnWidth(mode, ranges))) {
                            TimelineAdaptationCell(point, mode, AdaptationMetric.RAIN_PEAK, ranges, zone,
                                units = WeatherUnits(UnitSystem.IMPERIAL))
                            TimelineAdaptationCell(point, mode, AdaptationMetric.CAPE, ranges, zone)
                        }
                    }
                }
                CompositionLocalProvider(LocalWeatherUnits provides WeatherUnits()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TimelineAdaptationCell(point, mode, AdaptationMetric.RAIN_PEAK, true, zone,
                            modifier = Modifier.width(112.dp).height(52.dp), railScale = 30.0)
                        TimelineAdaptationCell(point, mode, AdaptationMetric.CAPE, true, zone,
                            modifier = Modifier.width(112.dp).height(52.dp), railScale = 4000.0)
                    }
                }
            }
        }
    }
}
