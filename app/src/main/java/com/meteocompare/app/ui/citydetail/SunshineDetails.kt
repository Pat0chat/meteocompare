package com.meteocompare.app.ui.citydetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.meteocompare.app.R
import com.meteocompare.app.core.units.LocalWeatherUnits
import com.meteocompare.app.core.units.weatherStringResource as stringResource
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.usecase.SunshineEstimate
import com.meteocompare.app.domain.usecase.SunshineSource
import com.meteocompare.app.domain.usecase.hasCloudSunContrast
import com.meteocompare.app.domain.usecase.hasWideDispersion
import com.meteocompare.app.domain.usecase.isUncertain
import com.meteocompare.app.ui.components.formatSunshineDuration
import com.meteocompare.app.ui.components.sunshineInfoLabel
import com.meteocompare.app.ui.components.localizedSunshineDurationFormats
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** Same marker, accessible explanation and unchanged row height in both layouts.
 * Past observations are deliberately not labelled as forecast uncertainty. */
@Composable
internal fun SunshineDetailsTrigger(
    point: SimplifiedTimelinePoint,
    value: String,
    content: @Composable (Modifier, String, String) -> Unit
) {
    val estimate = point.sunshineEstimate
    val label = stringResource(R.string.compare_sunshine)
    if (estimate == null || estimate.sources.isEmpty()) {
        content(Modifier, value, label)
        return
    }
    val hourly = point.instant != null
    val sky = point.conditionDiagnostic?.skyCondition ?: point.condition
    val uncertain = estimate.isUncertain(hourly, point.cloudCoverPercent, sky)
    var expanded by remember(point.instant, point.date, estimate) { mutableStateOf(false) }
    content(
        Modifier.clickable { expanded = true }.testTag("timeline_sunshine_details"),
        sunshineInfoLabel(value, uncertain),
        if (uncertain) "$label, ${stringResource(R.string.sunshine_uncertain)}" else label
    )
    if (expanded) SunshineDetailsDialog(estimate, hourly, point.cloudCoverPercent, sky) { expanded = false }
}

@Composable
private fun SunshineDetailsDialog(
    estimate: SunshineEstimate,
    hourly: Boolean,
    cloudPercent: Int?,
    sky: WeatherCondition?,
    onDismiss: () -> Unit
) {
    val units = LocalWeatherUnits.current
    val locale = LocalConfiguration.current.locales[0]
    val formats = localizedSunshineDurationFormats()
    fun duration(hours: Double) = formatSunshineDuration(hours, hourly, units, locale, formats)
    val maximum = if (hourly) 1.0 else (estimate.familyMaxHours ?: estimate.hours).coerceAtLeast(1.0)
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("sunshine_details_dialog"),
        title = { Text(stringResource(R.string.compare_sunshine)) },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Text(duration(estimate.hours), style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold)
                if (estimate.isUncertain(hourly, cloudPercent, sky)) {
                    Text(stringResource(R.string.sunshine_uncertain), color = MaterialTheme.colorScheme.tertiary,
                        fontWeight = FontWeight.SemiBold)
                }
                if (estimate.hasCloudSunContrast(hourly, cloudPercent, sky)) {
                    Text(stringResource(R.string.sunshine_cloud_contrast))
                    if (cloudPercent != null) Text(stringResource(R.string.condition_calculation_cloud_value, "$cloudPercent%"))
                }
                if (estimate.hasWideDispersion(hourly)) Text(stringResource(R.string.sunshine_wide_dispersion))
                val min = estimate.familyMinHours
                val max = estimate.familyMaxHours
                if (min != null && max != null) Text(stringResource(R.string.sunshine_family_dispersion,
                    (min * 60).roundToInt(), (max * 60).roundToInt(), estimate.dispersionFamilyCount))
                for ((family, hours) in estimate.familyHours.entries.sortedBy { it.key.ordinal }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(family.name.replace('_', ' '), style = MaterialTheme.typography.labelMedium)
                        Text(duration(hours), style = MaterialTheme.typography.labelMedium)
                    }
                    Box(Modifier.fillMaxWidth().height(6.dp).background(
                        MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(3.dp))) {
                        Box(Modifier.fillMaxWidth((hours / maximum).toFloat().coerceIn(0f, 1f)).height(6.dp)
                            .background(MaterialTheme.colorScheme.tertiary, RoundedCornerShape(3.dp)))
                    }
                }
                if (estimate.modelCloudContext.isNotEmpty()) {
                    Text(stringResource(R.string.summary_cloud_layers_models), fontWeight = FontWeight.SemiBold)
                    val layerLabels = listOf(R.string.summary_cloud_layers_total, R.string.summary_cloud_layers_low,
                        R.string.summary_cloud_layers_mid, R.string.summary_cloud_layers_high)
                    Row(Modifier.fillMaxWidth()) {
                        Box(Modifier.weight(1.5f))
                        for (layer in layerLabels) Text(stringResource(layer), Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall)
                    }
                    for ((model, layers) in estimate.modelCloudContext.entries.sortedBy { it.key.ordinal }) {
                        Row(Modifier.fillMaxWidth()) {
                            Text(model.displayName, Modifier.weight(1.5f), style = MaterialTheme.typography.labelSmall)
                            for (cloud in listOf(layers.total, layers.low, layers.mid, layers.high)) {
                                Text(cloud?.takeIf { it in 0..100 }?.let { "$it%" } ?: "—", Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    Text(stringResource(R.string.summary_cloud_layers_not_sum), style = MaterialTheme.typography.bodySmall)
                }
                val sources = estimate.sources.sortedBy { it.ordinal }.map { source ->
                    stringResource(when (source) {
                        SunshineSource.MODEL_DURATION -> R.string.sunshine_source_model
                        SunshineSource.DIRECT_RADIATION -> R.string.sunshine_source_radiation
                        SunshineSource.CLOUD_LAYERS -> R.string.sunshine_source_layers
                        SunshineSource.TOTAL_CLOUD -> R.string.sunshine_source_total
                    })
                }.joinToString("\n• ", prefix = "• ")
                Text(stringResource(R.string.sunshine_actual_sources, sources), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.sunshine_evidence_range, floor(estimate.lowerHours * 60).toInt(),
                    ceil(estimate.upperHours * 60).toInt(), (estimate.familyCoverage * 100).roundToInt()),
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.condition_explanation_close)) } }
    )
}
