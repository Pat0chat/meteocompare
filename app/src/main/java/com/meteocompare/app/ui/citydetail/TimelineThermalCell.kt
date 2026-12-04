package com.meteocompare.app.ui.citydetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meteocompare.app.R
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.core.units.weatherStringResource as stringResource
import com.meteocompare.app.domain.util.DailyThermalAnomalies
import com.meteocompare.app.domain.util.ThermalAnomaly
import com.meteocompare.app.ui.theme.precipitationMetricAccent
import com.meteocompare.app.ui.theme.temperatureMetricAccent
import java.time.LocalDate
import java.util.Locale

// Two ordinary metric rows without ranges; reserve a secondary text line
// per extreme only when the user enables ranges. All days share the height.
internal fun timelineThermalHeight(fontScale: Float = 1f, showRanges: Boolean = false) =
    (if (showRanges) 64.dp else 40.dp) * fontScale.coerceAtLeast(1f)

// Chrono's fixed heading also contains a title, an icon and the unit. Keep
// the normal heading typography, even when the readings themselves are compact.
// Keep the 64 dp minimum in both range modes for a wrapped title and its
// support line, independently of the width used to lay out the title.
internal fun chronoThermalHeight(fontScale: Float = 1f, showRanges: Boolean = false) =
    maxOf(64.dp * fontScale.coerceAtLeast(1f), timelineThermalHeight(fontScale, showRanges))

private fun thermalReadingText(shortLabel: String, value: String, units: WeatherUnits): String =
    "Δ $shortLabel ${value.replace(" ${units.temperatureUnit}", units.temperatureUnit)}"

private fun thermalReadingRange(anomaly: ThermalAnomaly?, value: String, range: ThermalDeltaRange?,
    units: WeatherUnits, locale: Locale): String? =
    if (anomaly == null || value == "—" || anomaly.modelCount < 2) null
    else timelineThermalRangeLabel(range, units, locale)

/** Measure once for all displayed days, not during each scroll/cell composition.
 * A common width keeps the Chrono grid, focus navigation and Columns aligned.
 * Measure the widest individual line, not the sum of value and range widths. */
@Composable
internal fun rememberTimelineThermalReadingWidth(
    points: List<SimplifiedTimelinePoint>, anomalies: Map<LocalDate, DailyThermalAnomalies>,
    ranges: Map<LocalDate, DailyThermalRanges>, units: WeatherUnits, showRanges: Boolean,
    alignWithColumnMetrics: Boolean = false
): Dp {
    val locale = LocalLocale.current.platformLocale
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val maxLabel = stringResource(R.string.today_summary_temp_max_short)
    val minLabel = stringResource(R.string.today_summary_temp_min_short)
    val readingInset = if (showRanges && alignWithColumnMetrics)
        timelineMetricReadingStart + timelineMetricReadingEnd else 6.dp
    val valueStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
    val rangeStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 11.sp)
    return remember(points, anomalies, ranges, units, showRanges, locale, density, measurer,
        maxLabel, minLabel, valueStyle, rangeStyle, readingInset) {
        fun width(shortLabel: String, anomaly: ThermalAnomaly?, range: ThermalDeltaRange?): Int {
            val value = timelineThermalDeltaLabel(anomaly, units, locale)
            val text = thermalReadingText(shortLabel, value, units)
            val valueWidth = measurer.measure(AnnotatedString(text), valueStyle,
                softWrap = false, overflow = TextOverflow.Ellipsis, maxLines = 1).size.width
            val spread = if (showRanges) thermalReadingRange(anomaly, value, range, units, locale) else null
            return maxOf(valueWidth, spread?.let {
                measurer.measure(AnnotatedString(it), rangeStyle,
                    softWrap = false, overflow = TextOverflow.Ellipsis, maxLines = 1).size.width
            } ?: 0)
        }
        val widest = points.maxOfOrNull { point ->
            val reading = point.date?.let(anomalies::get)
            val spread = point.date?.let(ranges::get)
            maxOf(width(maxLabel, reading?.max, spread?.max), width(minLabel, reading?.min, spread?.min))
        } ?: 0
        // Include the actual cell inset plus a small allowance for pixel rounding.
        with(density) { widest.toDp() } + readingInset + 2.dp
    }
}

@Composable
internal fun TimelineThermalCell(anomalies: DailyThermalAnomalies?, units: WeatherUnits, tag: String,
    showRanges: Boolean = false, ranges: DailyThermalRanges? = null,
    alignWithColumnMetrics: Boolean = false) {
    val alignStart = showRanges && alignWithColumnMetrics
    val readingAlignment = if (alignStart) Alignment.Start else Alignment.CenterHorizontally
    Column(
        Modifier.fillMaxWidth().height(timelineThermalHeight(LocalDensity.current.fontScale, showRanges))
            .then(if (alignStart) Modifier.timelineMetricReadingInset() else Modifier.padding(horizontal = 3.dp))
            .testTag(tag),
        horizontalAlignment = readingAlignment,
        verticalArrangement = Arrangement.Center
    ) {
        TimelineThermalReading(anomalies?.max, units, true, "${tag}_max", Modifier.weight(1f),
            if (showRanges) ranges?.max else null, showRanges, readingAlignment)
        TimelineThermalReading(anomalies?.min, units, false, "${tag}_min", Modifier.weight(1f),
            if (showRanges) ranges?.min else null, showRanges, readingAlignment)
    }
}

@Composable
private fun TimelineThermalReading(
    anomaly: ThermalAnomaly?, units: WeatherUnits, maximum: Boolean, tag: String, modifier: Modifier,
    range: ThermalDeltaRange?, showRanges: Boolean, horizontalAlignment: Alignment.Horizontal
) {
    val locale = LocalLocale.current.platformLocale
    val value = remember(anomaly, units, locale) { timelineThermalDeltaLabel(anomaly, units, locale) }
    val rangeLabel = remember(anomaly, range, units, locale) {
        thermalReadingRange(anomaly, value, range, units, locale)
    }
    val title = stringResource(R.string.local_thermal_title)
    val extreme = stringResource(if (maximum) R.string.local_thermal_max else R.string.local_thermal_min)
    val shortLabel = stringResource(if (maximum) R.string.today_summary_temp_max_short else R.string.today_summary_temp_min_short)
    val band = if (anomaly == null || value == "—") stringResource(R.string.local_thermal_unavailable)
        else stringResource(thermalAnomalyBandLabel(anomaly.band))
    val description = "$title · $extreme · $value · $band"
    val color = when {
        anomaly == null || anomaly.deltaC == 0.0 || !anomaly.deltaC.isFinite() -> MaterialTheme.colorScheme.onSurfaceVariant
        anomaly.deltaC < 0.0 -> precipitationMetricAccent()
        else -> temperatureMetricAccent()
    }
    // Keep the delta label and its value together, exactly like the other extrema.
    Column(modifier.fillMaxWidth(), horizontalAlignment = horizontalAlignment,
        verticalArrangement = if (showRanges) Arrangement.Top else Arrangement.Center) {
        DailyRangeLabel(value = thermalReadingText(shortLabel, value, units), range = rangeLabel,
            stacked = true, horizontalAlignment = horizontalAlignment,
            rangeTag = "${tag}_range", valueTag = tag, modifier = Modifier.fillMaxWidth(),
            valueStyle = MaterialTheme.typography.labelSmall, valueColor = color,
            valueModifier = Modifier.semantics { contentDescription = description })
    }
}
