package com.meteocompare.app.ui.citydetail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.meteocompare.app.R
import com.meteocompare.app.core.units.LocalWeatherUnits
import com.meteocompare.app.core.units.weatherStringResource as stringResource
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.usecase.SunshineEstimate
import com.meteocompare.app.domain.usecase.SunshineSource
import com.meteocompare.app.domain.usecase.hasCloudSunContrast
import com.meteocompare.app.domain.usecase.hasWideDispersion
import com.meteocompare.app.domain.usecase.SunshineCloudContext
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
internal fun SunshineDetailsDialog(
    estimate: SunshineEstimate,
    hourly: Boolean,
    cloudPercent: Int?,
    sky: WeatherCondition?,
    onDismiss: () -> Unit
) {
    val units = LocalWeatherUnits.current
    val configuration = LocalConfiguration.current
    val locale = configuration.locales[0]
    val formats = localizedSunshineDurationFormats()
    fun duration(hours: Double) = formatSunshineDuration(hours, hourly, units, locale, formats)
    // This is a chart scale, not a duration of daylight. Both ranges and all
    // family bars share it; daily values are never presented as a percentage of daylight.
    val maximum = if (hourly) 1.0 else ceil(maxOf(
        estimate.hours, estimate.upperHours, estimate.familyMaxHours ?: 0.0,
        estimate.familyHours.values.maxOrNull() ?: 0.0
    )).coerceIn(1.0, 24.0)
    val uncertain = estimate.isUncertain(hourly, cloudPercent, sky)
    val contrast = estimate.hasCloudSunContrast(hourly, cloudPercent, sky)
    val wideDispersion = estimate.hasWideDispersion(hourly)
    val colors = MaterialTheme.colorScheme
    val solar = if (colors.surface.luminance() < 0.5f) Color(0xFFFFCB73) else Color(0xFF946000)
    var showMethods by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(0.94f).testTag("sunshine_details_dialog"),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(stringResource(R.string.compare_sunshine)) },
        text = {
            Column(
                Modifier.heightIn(max = (configuration.screenHeightDp * 0.68f).dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(shape = RoundedCornerShape(18.dp), color = colors.surfaceContainerHigh) {
                    Column(Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Outlined.WbSunny, contentDescription = null, tint = solar,
                                modifier = Modifier.size(36.dp))
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.sunshine_visual_estimate), style = MaterialTheme.typography.labelMedium)
                                Text(duration(estimate.hours), style = MaterialTheme.typography.headlineMedium,
                                    color = solar, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (uncertain) Text(stringResource(R.string.sunshine_uncertain),
                            color = colors.tertiary, style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold)
                        SunshineMeter(estimate.hours / maximum, solar, Modifier.testTag("sunshine_estimate_meter"))
                        SunshineScale(duration(0.0), duration(maximum))
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SunshineSectionTitle(stringResource(R.string.sunshine_visual_evidence))
                    val low = floor(estimate.lowerHours * 60).toInt() / 60.0
                    val high = ceil(estimate.upperHours * 60).toInt() / 60.0
                    SunshineRange(duration(low), duration(high), low, high, estimate.hours, maximum,
                        solar, Modifier.testTag("sunshine_evidence_chart"))
                    SunshineScale(duration(0.0), duration(maximum))
                    Text(stringResource(R.string.sunshine_visual_range_note), style = MaterialTheme.typography.bodySmall)
                    if (estimate.extrapolated) Text(stringResource(R.string.sunshine_extrapolated),
                        style = MaterialTheme.typography.bodySmall)
                    val coverage = (estimate.familyCoverage * 100).roundToInt()
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.sunshine_visual_coverage), Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium)
                        Text("$coverage%", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    SunshineMeter(estimate.familyCoverage, colors.primary, Modifier.testTag("sunshine_coverage_meter"))
                }
                if (contrast) {
                    Surface(shape = RoundedCornerShape(14.dp), color = colors.surfaceContainerHigh) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Outlined.Cloud, null, tint = colors.onSurfaceVariant)
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.sunshine_visual_cloud_contrast), fontWeight = FontWeight.SemiBold)
                                    if (cloudPercent != null) Text(stringResource(R.string.condition_calculation_cloud_value, "$cloudPercent%"),
                                        style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            if (cloudPercent != null && cloudPercent in 0..100) SunshineMeter(cloudPercent / 100.0, colors.onSurfaceVariant)
                            Text(stringResource(R.string.sunshine_cloud_contrast), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                val min = estimate.familyMinHours
                val max = estimate.familyMaxHours
                if (estimate.familyHours.isNotEmpty() || (min != null && max != null)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SunshineSectionTitle(stringResource(R.string.sunshine_visual_families))
                        if (min != null && max != null) {
                            Text(stringResource(R.string.sunshine_visual_family_count, estimate.dispersionFamilyCount),
                                style = MaterialTheme.typography.labelMedium)
                            SunshineRange(duration(min), duration(max), min, max, null, maximum,
                                colors.primary, Modifier.testTag("sunshine_family_range"))
                        }
                        for ((family, hours) in estimate.familyHours.entries.sortedBy { it.key.ordinal }) {
                            Column(Modifier.testTag("sunshine_family_${family.name}"),
                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(family.name.replace('_', ' '), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                                    Text(duration(hours), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                }
                                SunshineMeter(hours / maximum, solar)
                            }
                        }
                        SunshineScale(duration(0.0), duration(maximum))
                        if (wideDispersion) Text(stringResource(R.string.sunshine_wide_dispersion),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (estimate.modelCloudContext.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SunshineSectionTitle(stringResource(R.string.summary_cloud_layers_models))
                        val layerLabels = listOf(R.string.summary_cloud_layers_total, R.string.summary_cloud_layers_high,
                            R.string.summary_cloud_layers_mid, R.string.summary_cloud_layers_low).map { stringResource(it) }
                        val dark = colors.surface.luminance() < 0.5f
                        val layerColors = listOf(colors.onSurfaceVariant,
                            if (dark) Color(0xFFE4B96D) else Color(0xFF956322),
                            if (dark) Color(0xFF71C9D4) else Color(0xFF187487),
                            if (dark) Color(0xFFA5B6E8) else Color(0xFF5167A9))
                        for ((model, layers) in estimate.modelCloudContext.entries.sortedBy { it.key.ordinal }) {
                            SunshineCloudCard(model.displayName, layers, layerLabels, layerColors,
                                Modifier.testTag("sunshine_cloud_${model.name}"))
                        }
                        Text(stringResource(R.string.summary_cloud_layers_not_sum), style = MaterialTheme.typography.bodySmall)
                    }
                }
                val methodsState = stringResource(if (showMethods) R.string.sunshine_visual_expanded else R.string.sunshine_visual_collapsed)
                TextButton(onClick = { showMethods = !showMethods }, modifier = Modifier.fillMaxWidth()
                    .testTag("sunshine_methods_toggle").semantics { stateDescription = methodsState }) {
                    Text(stringResource(R.string.sunshine_visual_methods), Modifier.weight(1f))
                    Icon(if (showMethods) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
                }
                if (showMethods) {
                    val sources = estimate.sources.sortedBy { it.ordinal }.map { source ->
                        stringResource(when (source) {
                            SunshineSource.MODEL_DURATION -> R.string.sunshine_source_model
                            SunshineSource.DIRECT_RADIATION -> R.string.sunshine_source_radiation
                            SunshineSource.CLOUD_LAYERS -> R.string.sunshine_source_layers
                            SunshineSource.TOTAL_CLOUD -> R.string.sunshine_source_total
                        })
                    }.joinToString("\n• ", prefix = "• ")
                    Text(stringResource(R.string.sunshine_actual_sources, sources),
                        modifier = Modifier.testTag("sunshine_methods_body"), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.compare_sunshine_disclaimer), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.condition_explanation_close)) } }
    )
}

@Composable
private fun SunshineSectionTitle(label: String) {
    Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun SunshineMeter(fraction: Double, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(8.dp).background(
        MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(4.dp))) {
        if (fraction.isFinite() && fraction > 0.0) Box(Modifier.fillMaxWidth(fraction.toFloat().coerceIn(0f, 1f))
            .height(8.dp).background(color, RoundedCornerShape(4.dp)))
    }
}

@Composable
private fun SunshineScale(start: String, end: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(start, style = MaterialTheme.typography.labelSmall)
        Text(end, style = MaterialTheme.typography.labelSmall)
    }
}

/** A range with a separate median marker; the endpoints are also printed for accessibility. */
@Composable
private fun SunshineRange(
    start: String, end: String, low: Double, high: Double, central: Double?, maximum: Double,
    color: Color, modifier: Modifier = Modifier
) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val marker = MaterialTheme.colorScheme.onSurface
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("$start – $end", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Canvas(Modifier.fillMaxWidth().height(22.dp)) {
            val inset = 5.dp.toPx()
            val width = (size.width - 2 * inset).coerceAtLeast(0f)
            fun x(value: Double) = inset + width * (value / maximum).toFloat().coerceIn(0f, 1f)
            val y = size.height / 2f
            drawLine(track, Offset(inset, y), Offset(inset + width, y), 8.dp.toPx(), StrokeCap.Round)
            if (low.isFinite() && high.isFinite()) {
                drawLine(color, Offset(x(low), y), Offset(x(high), y), 8.dp.toPx(), StrokeCap.Round)
                drawCircle(color, 4.dp.toPx(), Offset(x(low), y))
                drawCircle(color, 4.dp.toPx(), Offset(x(high), y))
            }
            if (central != null && central.isFinite()) {
                drawLine(marker, Offset(x(central), 1.dp.toPx()), Offset(x(central), size.height - 1.dp.toPx()), 2.dp.toPx())
            }
        }
        if (central != null) Text(stringResource(R.string.sunshine_visual_marker), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun SunshineCloudCard(
    name: String, layers: SunshineCloudContext, labels: List<String>, colors: List<Color>, modifier: Modifier
) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            // Two columns keep full layer labels readable even on small screens.
            val values = listOf(layers.total, layers.high, layers.mid, layers.low)
            for (row in 0..1) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (index in row * 2..row * 2 + 1) {
                        val value = values[index]?.takeIf { it in 0..100 }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(labels[index], style = MaterialTheme.typography.labelSmall)
                            Text(value?.let { "$it%" } ?: "—", modifier = Modifier.testTag("sunshine_cloud_value_$index"), color = colors[index],
                                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            if (value != null) SunshineMeter(value / 100.0, colors[index])
                            else Box(Modifier.fillMaxWidth().height(8.dp))
                        }
                    }
                }
            }
        }
    }
}
