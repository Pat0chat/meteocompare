package com.meteocompare.app.ui.citydetail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.meteocompare.app.R
import com.meteocompare.app.core.locale.LocalClockFormatPreference
import com.meteocompare.app.core.locale.WeatherTimeFormat
import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.core.units.LocalWeatherUnits
import com.meteocompare.app.core.units.weatherStringResource as stringResource
import com.meteocompare.app.domain.util.*
import com.meteocompare.app.ui.theme.precipitationMetricAccent
import com.meteocompare.app.ui.theme.temperatureMetricAccent
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

@Composable
private fun AdaptationRail(
    value: Double?, min: Double?, max: Double?, low: Double, high: Double,
    accent: Color, modifier: Modifier = Modifier, showRange: Boolean = true,
    reference: Double? = null, railHeight: Dp = 14.dp
) {
    val track = MaterialTheme.colorScheme.outlineVariant
    val referenceColor = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(modifier.fillMaxWidth().height(railHeight)) {
        val inset = 4.dp.toPx()
        fun x(v: Double) = inset + adaptationFraction(v, low, high) * (size.width - 2 * inset).coerceAtLeast(0f)
        val mid = size.height / 2
        drawLine(track, Offset(inset, mid), Offset((size.width - inset).coerceAtLeast(inset), mid), 3.dp.toPx(), StrokeCap.Round)
        if (reference != null) {
            drawLine(referenceColor, Offset(x(reference), 1.dp.toPx()), Offset(x(reference), size.height - 1.dp.toPx()), 1.dp.toPx())
        }
        if (value != null && value.isFinite()) {
            if (showRange && min != null && max != null && min.isFinite() && max.isFinite()) {
                drawLine(accent.copy(alpha = 0.42f), Offset(x(min), mid), Offset(x(max), mid), 7.dp.toPx(), StrokeCap.Round)
                for (bound in listOf(min, max)) drawCircle(accent, 2.dp.toPx(), Offset(x(bound), mid))
            } else {
                drawLine(accent.copy(alpha = 0.50f), Offset(x(reference ?: low), mid), Offset(x(value), mid), 5.dp.toPx(), StrokeCap.Round)
            }
            drawCircle(accent, 3.5.dp.toPx(), Offset(x(value), mid))
        }
    }
}

@Composable
private fun AdaptationGraphicHeader(title: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 34.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold)
        Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun AdaptationDialog(title: String, tag: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).testTag(tag).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.toast_dismiss)) } })
}

@Composable
internal fun ThermalAnomalyGraphic(anomalies: DailyThermalAnomalies, units: WeatherUnits) {
    var open by remember(anomalies) { mutableStateOf(false) }
    val locale = LocalLocale.current.platformLocale
    val extent = maxOf(5.0, abs(anomalies.min?.deltaC ?: 0.0), abs(anomalies.max?.deltaC ?: 0.0))
    val axis = listOf(-extent, 0.0, extent)
    Column(Modifier.fillMaxWidth().testTag("local_thermal_anomaly").clickable(role = Role.Button) { open = true }) {
        AdaptationGraphicHeader(stringResource(R.string.local_thermal_title))
        Column(Modifier.fillMaxWidth().testTag("thermal_anomaly_graph"),
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            for ((label, anomaly) in listOf(R.string.local_thermal_min to anomalies.min, R.string.local_thermal_max to anomalies.max)) {
                val accent = if ((anomaly?.deltaC ?: 0.0) < 0) precipitationMetricAccent() else temperatureMetricAccent()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    Text(units.signedDelta(anomaly?.deltaC, WeatherUnit.TEMPERATURE, 1, locale),
                        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        color = if (anomaly == null || anomaly.deltaC == 0.0) MaterialTheme.colorScheme.onSurfaceVariant else accent)
                }
                AdaptationRail(anomaly?.deltaC, null, null, -extent, extent, accent, reference = 0.0)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                axis.forEach { AdaptationCaption(units.signedDelta(it, WeatherUnit.TEMPERATURE, 1, locale)) }
            }
            AdaptationCaption(stringResource(R.string.adaptation_reference_zero))
        }
    }
    if (open) AdaptationDialog(stringResource(R.string.local_thermal_title), "thermal_anomaly_dialog", { open = false }) {
        ThermalAnomalyDetailGraph(anomalies, units)
        AdaptationCaption(stringResource(R.string.local_thermal_explanation))
    }
}

/** Both Tmin and Tmax share the same absolute temperature axis. The neutral
 * tick denotes the local reference, the coloured dot the forecast median. */
@Composable
internal fun ThermalAnomalyDetailGraph(anomalies: DailyThermalAnomalies, units: WeatherUnits) {
    val locale = LocalLocale.current.platformLocale
    val readings = listOf(R.string.local_thermal_min to anomalies.min, R.string.local_thermal_max to anomalies.max)
    val values = readings.mapNotNull { it.second }.flatMap { listOf(it.forecastC, it.referenceC) }
    if (values.isEmpty()) {
        AdaptationCaption(stringResource(R.string.local_thermal_unavailable))
        return
    }
    val low = kotlin.math.floor((values.min() - 1.0) / 5.0) * 5.0
    val high = kotlin.math.ceil((values.max() + 1.0) / 5.0) * 5.0
    val extent = maxOf(5.0, readings.mapNotNull { it.second?.deltaC?.let(::abs) }.maxOrNull() ?: 0.0)
    val referenceColor = MaterialTheme.colorScheme.onSurfaceVariant
    val forecastColor = temperatureMetricAccent()
    fun temp(v: Double) = units.format(v, WeatherUnit.TEMPERATURE, 1, locale)
    Column(Modifier.fillMaxWidth().testTag("thermal_detail_graph"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Canvas(Modifier.size(12.dp)) { drawLine(referenceColor, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 2.dp.toPx()) }
            Text(stringResource(R.string.local_thermal_reference_label), style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
            Canvas(Modifier.size(12.dp)) { drawCircle(forecastColor, 3.5.dp.toPx()) }
            Text(stringResource(R.string.local_thermal_forecast_label), style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
        }
        readings.forEach { (label, anomaly) ->
            Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
            if (anomaly == null) {
                AdaptationCaption(stringResource(R.string.local_thermal_unavailable))
            } else {
                val accent = if (anomaly.deltaC < 0) precipitationMetricAccent() else temperatureMetricAccent()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(temp(anomaly.referenceC), style = MaterialTheme.typography.labelMedium, color = referenceColor)
                    Text(temp(anomaly.forecastC), style = MaterialTheme.typography.labelMedium, color = forecastColor, fontWeight = FontWeight.SemiBold)
                }
                AdaptationRail(anomaly.forecastC, null, null, low, high, forecastColor,
                    Modifier.testTag("thermal_detail_absolute_$label"), reference = anomaly.referenceC, railHeight = 22.dp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    AdaptationCaption(temp(low)); AdaptationCaption(temp(high))
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(thermalAnomalyBandLabel(anomaly.band)), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                    Text(units.signedDelta(anomaly.deltaC, WeatherUnit.TEMPERATURE, 1, locale),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = accent)
                }
                AdaptationRail(anomaly.deltaC, null, null, -extent, extent, accent,
                    Modifier.testTag("thermal_detail_delta_$label"), reference = 0.0, railHeight = 18.dp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    listOf(-extent, 0.0, extent).forEach { AdaptationCaption(units.signedDelta(it, WeatherUnit.TEMPERATURE, 1, locale)) }
                }
                AdaptationCaption(stringResource(R.string.graphic_view_models_count, anomaly.modelCount))
            }
        }
        AdaptationCaption(stringResource(R.string.adaptation_reference_zero))
    }
}

@Composable
private fun RateReading(peak: DailyPrecipitationPeak, units: WeatherUnits) {
    val locale = LocalLocale.current.platformLocale
    val accent = precipitationMetricAccent()
    fun rate(v: Double?) = units.format(v, WeatherUnit.PRECIPITATION_RATE, 1, locale)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        AdaptationCaption(stringResource(R.string.adaptation_median))
        Text(rate(peak.medianMm), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = accent)
    }
    val scale = maxOf(1.0, peak.maxMm ?: 0.0)
    AdaptationRail(peak.medianMm, peak.minMm, peak.maxMm, 0.0, scale, accent,
        Modifier.testTag("precipitation_peak_graph"))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        AdaptationCaption(rate(0.0)); AdaptationCaption(rate(scale))
    }
    AdaptationCaption(stringResource(R.string.adaptation_range_count, rate(peak.minMm), rate(peak.maxMm), peak.byModel.size))
    if (peak.completeModels < peak.byModel.size) AdaptationCaption(stringResource(R.string.adaptation_partial_day))
}

@Composable
internal fun PrecipitationPeakGraphic(peak: DailyPrecipitationPeak, zone: ZoneId, units: WeatherUnits) {
    var open by remember(peak, zone) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("daily_precipitation_peak").clickable(role = Role.Button) { open = true }) {
        AdaptationGraphicHeader(stringResource(R.string.precipitation_peak_title))
        RateReading(peak, units)
    }
    if (open) PrecipitationPeakDialog(peak, zone, units, daily = true, onDismiss = { open = false })
}

@Composable
private fun PrecipitationPeakDialog(peak: DailyPrecipitationPeak, zone: ZoneId, units: WeatherUnits, daily: Boolean, onDismiss: () -> Unit) {
    val locale = LocalLocale.current.platformLocale
    val clock = WeatherTimeFormat.clock(locale, LocalClockFormatPreference.current)
    val accent = precipitationMetricAccent()
    fun rate(v: Double?) = units.format(v, WeatherUnit.PRECIPITATION_RATE, 1, locale)
    AdaptationDialog(stringResource(if (daily) R.string.precipitation_peak_title else R.string.adaptation_hourly_rain_max), "precipitation_peak_dialog", onDismiss) {
        if (daily) {
            DailyPeakSummary(peak, zone, units, showModels = false)
        } else {
            Text(rate(peak.maxMm), style = MaterialTheme.typography.titleLarge, color = accent)
            AdaptationCaption(stringResource(R.string.adaptation_range_count, rate(peak.minMm), rate(peak.maxMm), peak.byModel.size))
            peak.strongest?.let { AdaptationCaption("${it.start.atZone(zone).format(clock)} – ${it.end.atZone(zone).format(clock)}") }
        }
        for ((model, sample) in peak.byModel.entries.sortedByDescending { it.value.amountMm }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(model.displayName, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                Text(rate(sample.amountMm), style = MaterialTheme.typography.labelMedium)
            }
            AdaptationRail(sample.amountMm, null, null, 0.0, maxOf(1.0, peak.maxMm ?: 0.0), accent)
            if (daily) AdaptationCaption("${sample.start.atZone(zone).format(clock)} – ${sample.end.atZone(zone).format(clock)} · ${sample.validHours}/${sample.expectedHours} h")
        }
        AdaptationCaption(stringResource(if (daily) R.string.precipitation_peak_explanation else R.string.adaptation_hourly_rain_explanation))
    }
}

@Composable
private fun capeText(value: Double?, units: WeatherUnits): String =
    value?.takeIf(Double::isFinite)?.let { "${units.number(it, locale = LocalLocale.current.platformLocale)} J/kg" } ?: "—"

@Composable
private fun CapeRange(potential: DailyConvectivePotential, units: WeatherUnits) {
    val peak = potential.peakCape
    val accent = MaterialTheme.colorScheme.tertiary
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        AdaptationCaption(stringResource(R.string.adaptation_cape_peak_median))
        Text(capeText(peak?.capeMedian, units), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = accent)
    }
    val scale = maxOf(1000.0, peak?.capeMax ?: 0.0)
    AdaptationRail(peak?.capeMedian, peak?.capeMin, peak?.capeMax, 0.0, scale, accent,
        Modifier.testTag("cape_peak_graph"))
    if (peak != null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AdaptationCaption(capeText(0.0, units)); AdaptationCaption(capeText(scale, units))
        }
        AdaptationCaption(stringResource(R.string.adaptation_range_count, capeText(peak.capeMin, units),
            capeText(peak.capeMax, units), peak.capeModelCount))
    } else AdaptationCaption(stringResource(R.string.convective_cape_unavailable))
}

/** True time axis; do not connect across missing hours or collapse DST hours. */
@Composable
private fun CapeDayPlot(hours: List<ConvectiveHour>, start: Instant, end: Instant, zone: ZoneId, units: WeatherUnits) {
    val peak = hours.mapNotNull { it.capeMax }.maxOrNull() ?: return
    val top = maxOf(1000.0, kotlin.math.ceil(peak / 1000.0) * 1000.0)
    val accent = MaterialTheme.colorScheme.tertiary
    val track = MaterialTheme.colorScheme.outlineVariant
    val locale = LocalLocale.current.platformLocale
    val clock = WeatherTimeFormat.hourPadded(locale, LocalClockFormatPreference.current)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.height(62.dp), verticalArrangement = Arrangement.SpaceBetween) {
            AdaptationCaption(units.number(top, locale = locale)); AdaptationCaption("0")
        }
        Column(Modifier.weight(1f)) {
            Canvas(Modifier.fillMaxWidth().height(62.dp).testTag("cape_hourly_graph")) {
                val duration = (end.epochSecond - start.epochSecond).coerceAtLeast(1L).toDouble()
                fun x(time: Instant) = adaptationFraction((time.epochSecond - start.epochSecond).toDouble(), 0.0, duration) * size.width
                fun y(v: Double) = size.height - adaptationFraction(v, 0.0, top) * size.height
                for (tick in listOf(0.0, top / 2, top)) drawLine(track, Offset(0f, y(tick)), Offset(size.width, y(tick)), 1.dp.toPx())
                var previous: ConvectiveHour? = null
                hours.forEach { hour ->
                    val median = hour.capeMedian
                    if (median != null) {
                        val lo = hour.capeMin ?: median; val hi = hour.capeMax ?: median
                        drawLine(accent.copy(alpha = .38f), Offset(x(hour.instant), y(lo)), Offset(x(hour.instant), y(hi)), 4.dp.toPx(), StrokeCap.Round)
                        val before = previous
                        val lastMedian = before?.capeMedian
                        if (before != null && lastMedian != null && hour.instant == before.instant.plusSeconds(3600)) {
                            drawLine(accent, Offset(x(before.instant), y(lastMedian)), Offset(x(hour.instant), y(median)), 2.dp.toPx())
                        }
                        drawCircle(accent, 2.dp.toPx(), Offset(x(hour.instant), y(median)))
                    }
                    previous = hour
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf(start, start.plusSeconds((end.epochSecond - start.epochSecond) / 2), end).forEach {
                    AdaptationCaption(it.atZone(zone).format(clock))
                }
            }
        }
    }
    AdaptationCaption(stringResource(R.string.adaptation_cape_chart_legend))
}

@Composable
internal fun ConvectivePotentialGraphic(
    potential: DailyConvectivePotential, zone: ZoneId, units: WeatherUnits,
    hours: List<ConvectiveHour> = emptyList(), start: Instant? = null, end: Instant? = null,
    showHeader: Boolean = true
) {
    var open by remember(potential, zone) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag(if (showHeader) "convective_potential" else "cape_expanded_details")
        .clickable(role = Role.Button) { open = true }) {
        if (showHeader) AdaptationGraphicHeader(stringResource(R.string.convective_title))
        CapeRange(potential, units)
        if (start != null && end != null && hours.isNotEmpty()) CapeDayPlot(hours, start, end, zone, units)
        potential.strongestSignal?.let { AdaptationCaption(stringResource(signalLabel(it.signal))) }
        if (!showHeader) Text(stringResource(R.string.title_detail_fallback),
            modifier = Modifier.align(Alignment.End), style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary)
    }
    if (open) ConvectiveDialog(potential, zone, units, true, hours = hours, onDismiss = { open = false })
}

/** Today's compact reading is the forecast for the current local hour, not
 * the maximum of the day. A missing hour stays unavailable (no fallback). */
@Composable
internal fun TodayConvectivePotentialGraphic(
    potential: DailyConvectivePotential, zone: ZoneId, units: WeatherUnits,
    hours: List<ConvectiveHour>, start: Instant, end: Instant, currentHour: Instant,
    localityKey: String
) {
    var expanded by rememberSaveable(localityKey, start) { mutableStateOf(false) }
    val current = hours.capeReadingAt(currentHour)
    val state = stringResource(if (expanded) R.string.convective_summary_expanded else R.string.convective_summary_collapsed)
    Column(Modifier.fillMaxWidth().testTag("convective_potential")) {
        Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).testTag("cape_summary_toggle")
            .semantics { stateDescription = state }
            .clickable(role = Role.Button) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(adaptationMetricIcon(AdaptationMetric.CAPE), contentDescription = null,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(18.dp).testTag("today_cape_icon"))
            Text(stringResource(R.string.convective_current_cape), Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(capeText(current, units), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                color = if (current == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.testTag("cape_current_value"))
            Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
        if (expanded) ConvectivePotentialGraphic(potential, zone, units, hours, start, end, showHeader = false)
    }
}

internal fun signalLabel(signal: ConvectiveSignal): Int = when (signal) {
    ConvectiveSignal.THUNDERSTORM_CODE -> R.string.convective_signal_thunder
    ConvectiveSignal.INSTABILITY_AND_PRECIPITATION -> R.string.convective_signal_wet
    ConvectiveSignal.INSTABILITY -> R.string.convective_signal_unstable
    ConvectiveSignal.NO_ELEVATED_SIGNAL -> R.string.convective_signal_none
}

@Composable
private fun ConvectiveDialog(potential: DailyConvectivePotential, zone: ZoneId, units: WeatherUnits, daily: Boolean,
    hours: List<ConvectiveHour> = emptyList(), onDismiss: () -> Unit) {
    val locale = LocalLocale.current.platformLocale
    val accent = MaterialTheme.colorScheme.tertiary
    val peak = potential.peakCape
    val clock = WeatherTimeFormat.clock(locale, LocalClockFormatPreference.current)
    var selected by remember(potential, hours) { mutableStateOf(peak?.instant ?: potential.strongestSignal?.instant) }
    val selectedHour = hours.firstOrNull { it.instant == selected } ?: peak ?: potential.strongestSignal
    AdaptationDialog(stringResource(R.string.convective_title), "convective_potential_dialog", onDismiss) {
        if (daily) ConvectivePotentialSummary(potential, zone, units)
        else {
            Text(capeText(peak?.capeMedian, units), style = MaterialTheme.typography.titleLarge, color = accent)
            if (peak != null) AdaptationCaption(stringResource(R.string.adaptation_range_count,
                capeText(peak.capeMin, units), capeText(peak.capeMax, units), peak.capeModelCount))
            val signal = potential.strongestSignal ?: peak
            if (signal != null) AdaptationCaption(stringResource(signalLabel(signal.signal)))
        }
        if (hours.isNotEmpty()) {
            Text(stringResource(R.string.display_mode_hourly), style = MaterialTheme.typography.titleSmall)
            val duplicateLabels = hours.groupingBy { it.instant.atZone(zone).format(clock) }.eachCount()
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("cape_hour_selector"),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                hours.forEach { hour ->
                    val zoned = hour.instant.atZone(zone)
                    val label = zoned.format(clock)
                    FilterChip(selected = selected == hour.instant, onClick = { selected = hour.instant },
                        label = { Text(if ((duplicateLabels[label] ?: 0) > 1) "$label ${zoned.offset.id}" else label) })
                }
            }
            selectedHour?.let { hour ->
                Text(capeText(hour.capeMedian, units), style = MaterialTheme.typography.titleMedium, color = accent)
                AdaptationCaption(stringResource(signalLabel(hour.signal)))
                AdaptationCaption(stringResource(R.string.convective_signal_counts, hour.unstableModelCount,
                    hour.capeModelCount, hour.coLocatedWetModelCount, hour.thunderstormModelCount,
                    hour.weatherCodeModelCount, hour.unstablePrecipitationModelCount))
            }
        }
        if (selectedHour != null) selectedHour.capeByModel.entries.sortedByDescending { it.value }.forEach { (model, value) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(model.displayName, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                Text(capeText(value, units), style = MaterialTheme.typography.labelMedium)
            }
            AdaptationRail(value, null, null, 0.0, maxOf(1000.0, selectedHour.capeMax ?: 0.0), accent)
        }
        AdaptationCaption(stringResource(R.string.convective_explanation))
    }
}

/** The upward arrow denotes buoyant ascent, not an actual thunderstorm. */
internal fun adaptationMetricIcon(metric: AdaptationMetric) = when (metric) {
    AdaptationMetric.RAIN_PEAK -> Icons.Outlined.WaterDrop
    AdaptationMetric.CAPE -> Icons.Filled.ArrowUpward
}

/** The same title is used by the sticky timeline header and the cell semantics. */
internal fun adaptationMetricTitle(metric: AdaptationMetric, mode: DisplayMode): Int = when (metric) {
    AdaptationMetric.RAIN_PEAK -> if (mode == DisplayMode.DAILY) R.string.adaptation_rain_daily else R.string.adaptation_rain_hourly
    AdaptationMetric.CAPE -> if (mode == DisplayMode.DAILY) R.string.adaptation_cape_daily else R.string.adaptation_cape_hourly
}

internal fun adaptationLaneHeight(showRanges: Boolean, fontScale: Float): Dp =
    (if (showRanges) 52.dp else 48.dp) * fontScale.coerceAtLeast(1f)

internal fun adaptationColumnHeight(showRanges: Boolean, fontScale: Float): Dp =
    (if (showRanges) 32.dp else 20.dp) * fontScale.coerceAtLeast(1f)

/** Reuse the established column icon rail and measured range labels. The
 * timeline uses the same text treatment as pressure/moisture, with a slim rail.
 * Long signal explanations stay in the detail dialog, not in every cell. */
@Composable
internal fun TimelineAdaptationCell(
    point: SimplifiedTimelinePoint, mode: DisplayMode, metric: AdaptationMetric,
    showRanges: Boolean, zone: ZoneId,
    modifier: Modifier = Modifier, units: WeatherUnits = LocalWeatherUnits.current,
    railScale: Double? = null
) {
    // Columns do not render a rail; only Timeline provides a common scale.
    val columns = railScale == null
    val daily = mode == DisplayMode.DAILY
    val rain = metric == AdaptationMetric.RAIN_PEAK
    val peak = point.precipitationPeak
    val convection = point.convectivePotential
    val (value, min, max, count) = point.adaptationReading(mode, metric)
    val title = stringResource(adaptationMetricTitle(metric, mode))
    val accent = if (rain) precipitationMetricAccent() else MaterialTheme.colorScheme.tertiary
    val locale = LocalLocale.current.platformLocale
    val reading = if (rain) units.format(value, WeatherUnit.PRECIPITATION_RATE, 1, locale) else capeText(value, units)
    // Columns have no sticky row title; keep the localized peak qualifier visible
    // even for missing data, on the same line as the rate. Timeline has its own title.
    val columnReading = if (rain && columns) stringResource(R.string.adaptation_rain_peak_value, reading) else reading
    val available = if (rain) peak != null else convection != null
    var open by remember(point.instant, point.date, metric, mode) { mutableStateOf(false) }
    fun number(v: Double) = if (rain) units.value(v, WeatherUnit.PRECIPITATION_RATE, 1, locale) else units.number(v, locale = locale)
    val range = if (showRanges && count > 1 && min != null && max != null) "(${number(min)}–${number(max)})" else null
    val tag = if (rain) "timeline_precipitation_peak" else "timeline_cape"
    val interaction = modifier.fillMaxWidth().testTag(tag).clickable(enabled = available, role = Role.Button,
        onClickLabel = title) { open = true }
    if (railScale == null) {
        Box(interaction, contentAlignment = Alignment.Center) {
            TimelineMetric(icon = adaptationMetricIcon(metric), value = columnReading, tint = accent,
                compact = showRanges, semanticLabel = title, range = range, rangeTag = "${tag}_range",
                iconTag = "${tag}_icon", valueTag = "${tag}_value",
                singleLineHeight = adaptationColumnHeight(false, LocalDensity.current.fontScale))
        }
    } else {
        Column(interaction.padding(horizontal = 5.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            DailyRangeLabel(value = reading, range = range, rangeTag = "${tag}_range", valueTag = "${tag}_value",
                modifier = Modifier.fillMaxWidth(), valueStyle = MaterialTheme.typography.labelMedium)
            AdaptationRail(value, min, max, 0.0, railScale, accent, showRange = showRanges && count > 1, railHeight = 8.dp)
        }
    }
    if (open && rain && peak != null) PrecipitationPeakDialog(peak, zone, units, daily) { open = false }
    if (open && !rain && convection != null) ConvectiveDialog(convection, zone, units, daily) { open = false }
}
