package com.meteocompare.app.ui.citydetail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.meteocompare.app.R
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.core.units.weatherStringResource as stringResource
import com.meteocompare.app.domain.util.DailyThermalAnomalies
import com.meteocompare.app.domain.util.ThermalAnomaly
import com.meteocompare.app.ui.theme.precipitationMetricAccent
import com.meteocompare.app.ui.theme.temperatureMetricAccent

// Same height for fixed labels, backdrop and cells, including missing ranges.
internal fun timelineThermalHeight(fontScale: Float = 1f, showRanges: Boolean = false) =
    (if (showRanges) 80.dp else 56.dp) * fontScale.coerceAtLeast(1f)

@Composable
internal fun TimelineThermalCell(anomalies: DailyThermalAnomalies?, units: WeatherUnits, tag: String,
    showRanges: Boolean = false, ranges: DailyThermalRanges? = null) {
    Column(
        Modifier.fillMaxWidth().height(timelineThermalHeight(LocalDensity.current.fontScale, showRanges))
            .padding(horizontal = 3.dp).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        TimelineThermalReading(anomalies?.max, units, true, "${tag}_max", Modifier.weight(1f),
            if (showRanges) ranges?.max else null)
        TimelineThermalReading(anomalies?.min, units, false, "${tag}_min", Modifier.weight(1f),
            if (showRanges) ranges?.min else null)
    }
}

@Composable
private fun TimelineThermalReading(
    anomaly: ThermalAnomaly?, units: WeatherUnits, maximum: Boolean, tag: String, modifier: Modifier,
    range: ThermalDeltaRange?
) {
    val locale = LocalLocale.current.platformLocale
    val value = remember(anomaly, units, locale) { timelineThermalDeltaLabel(anomaly, units, locale) }
    val rangeLabel = remember(anomaly, range, units, locale) {
        if (anomaly == null || value == "—" || anomaly.modelCount < 2) null
        else timelineThermalRangeLabel(range, units, locale)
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
    val compactValue = value.replace(" ${units.temperatureUnit}", units.temperatureUnit)
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        DailyRangeLabel(value = "Δ $shortLabel $compactValue", range = rangeLabel,
            rangeTag = "${tag}_range", valueTag = tag, modifier = Modifier.fillMaxWidth(),
            valueStyle = MaterialTheme.typography.labelSmall, valueColor = color,
            valueModifier = Modifier.semantics { contentDescription = description })
    }
}

@Composable
internal fun TimelineThermalExplanation(modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = modifier.testTag("timeline_thermal_explanation")) {
        Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.local_thermal_title), style = MaterialTheme.typography.labelMedium)
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        modifier = Modifier.testTag("timeline_thermal_explanation_dialog"),
        icon = { Icon(Icons.Outlined.Info, contentDescription = null) },
        title = { Text(stringResource(R.string.local_thermal_title)) },
        text = { Text(stringResource(R.string.local_thermal_explanation)) },
        confirmButton = {
            TextButton(onClick = { open = false }, modifier = Modifier.testTag("timeline_thermal_explanation_close")) {
                Text(stringResource(R.string.toast_dismiss))
            }
        }
    )
}
