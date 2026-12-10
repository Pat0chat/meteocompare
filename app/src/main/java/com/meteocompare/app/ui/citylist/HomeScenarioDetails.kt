package com.meteocompare.app.ui.citylist

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.meteocompare.app.R
import com.meteocompare.app.core.locale.LocalClockFormatPreference
import com.meteocompare.app.core.units.LocalWeatherUnits
import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.core.units.weatherStringResource as stringResource
import com.meteocompare.app.domain.model.ScenarioWindow
import com.meteocompare.app.domain.model.WeatherScenario
import com.meteocompare.app.domain.model.WeatherScenarioKind
import com.meteocompare.app.ui.theme.precipitationMetricAccent
import com.meteocompare.app.ui.theme.temperatureMetricAccent
import com.meteocompare.app.ui.theme.windMetricAccent
import java.time.ZoneId
import java.util.Locale

@Composable
private fun scenarioClock(scenario: WeatherScenario, timezone: ZoneId): ScenarioClock? {
    val locale = LocalLocale.current.platformLocale
    val preference = LocalClockFormatPreference.current
    return scenario.startInstant?.let { ScenarioClock(it, timezone, locale, preference) }
}

@Composable
internal fun HomeScenarioHorizon(scenario: WeatherScenario, timezone: ZoneId) {
    val clock = scenarioClock(scenario, timezone) ?: return
    Text(clock.window(ScenarioWindow(0, SCENARIO_CHART_HOURS)),
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 7.dp),
        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun HomeScenarioTimingSummary(scenario: WeatherScenario, timezone: ZoneId, compact: Boolean = true) {
    val clock = scenarioClock(scenario, timezone) ?: return
    val events = scenario.eventWindows
    val traces = scenario.traceWindows
    val tracesOnly = events.isEmpty() && traces.isNotEmpty()
    val windows = if (tracesOnly) traces else events
    val style = MaterialTheme.typography.labelSmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    if (scenario.kind in setOf(WeatherScenarioKind.RAIN, WeatherScenarioKind.SHOWERS) && scenario.dominantSkyKind == WeatherScenarioKind.CLEAR &&
        scenario.measurableWindows.sumOf { it.endOffset - it.startOffset } in 1..5) {
        Text(stringResource(R.string.public_scenario_clear_between_rain), style = style, color = color)
    }
    if (windows.isNotEmpty()) {
        val visible = (if (compact) windows.take(2) else windows).joinToString(" · ", transform = clock::window)
        val label = if (compact && windows.size > 2) "$visible · +${windows.size - 2}" else visible
        Text(stringResource(if (tracesOnly) R.string.home_scenario_trace_windows else R.string.home_scenario_wet_windows, label),
            modifier = Modifier.testTag("home_scenario_windows"), style = style, color = color)
    }
    val fog = scenario.fogWindows
    if (fog.isNotEmpty()) {
        val visible = (if (compact) fog.take(2) else fog).joinToString(" · ", transform = clock::window)
        val label = if (compact && fog.size > 2) "$visible · +${fog.size - 2}" else visible
        Text(stringResource(R.string.home_scenario_fog_windows, label),
            modifier = Modifier.testTag("home_scenario_fog_windows"), style = style, color = color)
    }
    scenario.gustChange?.let { change ->
        val time = if (change.earliestOffset == change.latestOffset) clock.at(change.earliestOffset)
        else "${clock.at(change.earliestOffset)}–${clock.at(change.latestOffset)}"
        Text(stringResource(if (change.increasing) R.string.home_scenario_gust_rising
            else R.string.home_scenario_gust_easing, time), style = style, color = color)
    }
}

@Composable
internal fun HomeScenarioDetailDialog(scenario: WeatherScenario, timezone: ZoneId, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(weatherScenarioTitle(scenario), style = MaterialTheme.typography.titleMedium) },
        text = {
            HomeScenarioDetailContent(scenario, timezone)
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("home_scenario_close")) {
                Text(stringResource(R.string.toast_dismiss))
            }
        }
    )
}

@Composable
internal fun HomeScenarioDetailContent(scenario: WeatherScenario, timezone: ZoneId) {
    val clock = scenarioClock(scenario, timezone)
    val units = LocalWeatherUnits.current
    val locale = LocalLocale.current.platformLocale
    val caption = MaterialTheme.typography.labelSmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val scheme = MaterialTheme.colorScheme
    var selectedHour by remember(scenario, timezone) { mutableIntStateOf(0) }
    Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).testTag("home_scenario_details")
        .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (clock != null) {
            Text(clock.window(ScenarioWindow(0, SCENARIO_CHART_HOURS)) + " · " + timezone.id,
                style = caption, color = muted)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.forecast_insight_metric_model_ratio, scenario.modelCount, scenario.totalModelCount),
                style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            scenario.voteSharePercent?.let { support ->
                Text(stringResource(R.string.home_scenario_family_support, support), style = MaterialTheme.typography.titleLarge, color = scheme.primary)
            }
        }
        scenario.voteSharePercent?.let { support ->
            Box(Modifier.fillMaxWidth().height(5.dp).background(scheme.surfaceContainerHighest, RoundedCornerShape(3.dp))) {
                Box(Modifier.fillMaxWidth(support.coerceIn(0, 100) / 100f).height(5.dp)
                    .background(scheme.primary, RoundedCornerShape(3.dp)))
            }
            Text(stringResource(R.string.home_scenario_support_explain, scenario.familyCount, scenario.totalFamilyCount),
                style = caption, color = muted)
        }
        if (clock == null || scenario.members.isEmpty()) {
            Text(weatherScenarioMetrics(scenario, units).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        HomeScenarioTimingSummary(scenario, timezone, compact = false)
        HorizontalDivider()
        Text(stringResource(R.string.home_scenario_by_model), style = MaterialTheme.typography.titleSmall)
        ScenarioPrecipitationStrips(scenario, clock, units, locale)
        HorizontalDivider()
        Text(stringResource(R.string.home_scenario_hourly_ranges), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.home_scenario_hourly_guide), style = caption, color = muted)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { selectedHour-- }, enabled = selectedHour > 0,
                modifier = Modifier.testTag("home_scenario_previous_hour")) {
                Text("‹", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { contentDescription = "−1 h" })
            }
            Text(clock.window(ScenarioWindow(selectedHour, selectedHour + 1)),
                modifier = Modifier.weight(1f).testTag("home_scenario_selected_hour"),
                style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
            TextButton(onClick = { selectedHour++ }, enabled = selectedHour < SCENARIO_CHART_HOURS - 1,
                modifier = Modifier.testTag("home_scenario_next_hour")) {
                Text("›", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { contentDescription = "+1 h" })
            }
        }
        ScenarioChartAxis(clock, Modifier.padding(start = 42.dp))
        val metrics = listOf(
            ScenarioChartStyle(ScenarioChartMetric.PRECIPITATION, R.string.metric_precipitation, Icons.Outlined.WaterDrop,
                WeatherUnit.PRECIPITATION, precipitationMetricAccent()),
            ScenarioChartStyle(ScenarioChartMetric.TEMPERATURE, R.string.metric_temperature, Icons.Outlined.Thermostat,
                WeatherUnit.TEMPERATURE, temperatureMetricAccent()),
            ScenarioChartStyle(ScenarioChartMetric.CLOUD, R.string.meteogram_cloud_picker, Icons.Outlined.Cloud,
                WeatherUnit.PERCENT, muted),
            ScenarioChartStyle(ScenarioChartMetric.GUST, R.string.metric_home_gusts, Icons.Outlined.Air,
                WeatherUnit.WIND_SPEED, windMetricAccent())
        )
        metrics.forEach { metric ->
            val series = remember(scenario, metric.metric) { scenarioChartSeries(scenario, metric.metric) }
            ScenarioRangeChart(metric, series, selectedHour, scenario.members.size, units, locale, clock)
        }
    }
}

@Composable
private fun ScenarioChartAxis(clock: ScenarioClock, modifier: Modifier = Modifier) {
    val caption = MaterialTheme.typography.labelSmall
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf(0, SCENARIO_CHART_HOURS / 2, SCENARIO_CHART_HOURS).forEachIndexed { index, offset ->
            Text(clock.at(offset), modifier = Modifier.weight(1f), style = caption,
                textAlign = when (index) { 0 -> TextAlign.Start; 1 -> TextAlign.Center; else -> TextAlign.End })
        }
    }
}

@Composable
private fun ScenarioPrecipitationStrips(scenario: WeatherScenario, clock: ScenarioClock, units: WeatherUnits, locale: Locale) {
    val wetColor = precipitationMetricAccent()
    val dryColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val outline = MaterialTheme.colorScheme.outline
    val caption = MaterialTheme.typography.labelSmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val wet = stringResource(R.string.home_scenario_wet)
    val dry = stringResource(R.string.home_scenario_dry)
    val unknown = stringResource(R.string.home_scenario_unknown)
    ScenarioChartAxis(clock)
    scenario.members.forEach { member ->
        val hours = List(SCENARIO_CHART_HOURS) { offset -> member.hours.firstOrNull { it.offset == offset } }
        val amounts = hours.mapNotNull { it?.precipitationMm?.takeIf(ScenarioChartMetric.PRECIPITATION::accepts) }
        val total = amounts.sum().takeIf { amounts.size == SCENARIO_CHART_HOURS }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(member.model.displayName, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium)
                Text(units.format(total, WeatherUnit.PRECIPITATION, units.precipitationDigits, locale), style = caption, color = muted)
            }
            val descriptions = hours.mapIndexed { offset, hour ->
                clock.window(ScenarioWindow(offset, offset + 1)) + ": " +
                    when (hour?.wet) { true -> wet; false -> dry; null -> unknown }
            }
            Row(Modifier.fillMaxWidth().semantics { contentDescription = descriptions.joinToString("; ") },
                horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                hours.forEach { hour ->
                    ScenarioWetCell(hour?.wet, wetColor, dryColor, outline, Modifier.weight(1f).height(12.dp))
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(true to wet, false to dry, null to unknown).forEach { (state, label) ->
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                ScenarioWetCell(state, wetColor, dryColor, outline, Modifier.size(10.dp))
                Text(label, style = caption, color = muted)
            }
        }
    }
    Text(stringResource(R.string.home_scenario_window_guide), style = caption, color = muted)
}

@Composable
private fun ScenarioWetCell(wet: Boolean?, wetColor: Color, dryColor: Color, outline: Color, modifier: Modifier) {
    val shape = RoundedCornerShape(2.dp)
    Canvas(modifier.background(if (wet == true) wetColor else dryColor, shape).border(1.dp, outline.copy(alpha = 0.4f), shape)) {
        if (wet == null) {
            drawLine(outline, Offset(0f, size.height), Offset(size.width, 0f), strokeWidth = 1.dp.toPx())
        }
    }
}

private data class ScenarioChartStyle(val metric: ScenarioChartMetric, val label: Int, val icon: ImageVector,
    val unit: WeatherUnit, val color: Color)

@Composable
private fun ScenarioRangeChart(style: ScenarioChartStyle, series: ScenarioChartSeries, selected: Int,
    memberCount: Int, units: WeatherUnits, locale: Locale, clock: ScenarioClock) {
    val caption = MaterialTheme.typography.labelSmall
    val scheme = MaterialTheme.colorScheme
    val digits = if (style.unit == WeatherUnit.PRECIPITATION) units.precipitationDigits else 0
    val label = stringResource(style.label)
    fun format(value: Double): String = units.format(value, style.unit, digits, locale)
    fun range(value: ScenarioChartRange?): String = if (value == null) "—" else {
        val low = units.value(value.min, style.unit, digits, locale)
        val high = units.value(value.max, style.unit, digits, locale)
        if (low == high) format(value.max) else "$low–${format(value.max)}"
    }
    val current = series.slots[selected]
    val selectedRange = range(current)
    val coverage = if ((current?.count ?: 0) < memberCount) " · ${current?.count ?: 0}/$memberCount" else ""
    Column(Modifier.fillMaxWidth().testTag("home_scenario_chart_${style.metric.name.lowercase(Locale.ROOT)}"),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(style.icon, contentDescription = null, modifier = Modifier.size(15.dp), tint = style.color)
            Text("$label (${units.label(style.unit)})", modifier = Modifier.weight(1f), style = caption, fontWeight = FontWeight.Medium)
            Text(selectedRange + coverage, style = MaterialTheme.typography.labelMedium, color = style.color,
                modifier = Modifier.testTag("home_scenario_value_${style.metric.name.lowercase(Locale.ROOT)}"))
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(42.dp).heightIn(min = 40.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text(units.axisValue(series.upper, style.unit, series.upper - series.lower, digits, locale), style = caption)
                Text(units.axisValue(series.lower, style.unit, series.upper - series.lower, digits, locale), style = caption)
            }
            Canvas(Modifier.weight(1f).height(40.dp).semantics {
                contentDescription = "$label: " + series.slots.mapIndexed { offset, value ->
                    clock.window(ScenarioWindow(offset, offset + 1)) + ": " + range(value)
                }.joinToString("; ")
            }) {
                val slotWidth = size.width / SCENARIO_CHART_HOURS
                val margin = 4.dp.toPx()
                fun y(value: Double): Float = margin + (size.height - 2 * margin) * (1f - series.fraction(value))
                drawRect(scheme.primary.copy(alpha = 0.12f), Offset(selected * slotWidth, 0f), Size(slotWidth, size.height))
                listOf(margin, size.height - margin).forEach { line ->
                    drawLine(scheme.outlineVariant, Offset(0f, line), Offset(size.width, line), strokeWidth = 1.dp.toPx())
                }
                series.slots.forEachIndexed { offset, value ->
                    val x = (offset + 0.5f) * slotWidth
                    if (value != null) {
                        drawLine(style.color.copy(alpha = 0.4f), Offset(x, y(value.min)), Offset(x, y(value.max)),
                            strokeWidth = minOf(6.dp.toPx(), slotWidth * 0.6f), cap = StrokeCap.Round)
                        drawCircle(style.color, radius = minOf(2.5.dp.toPx(), slotWidth * 0.24f), center = Offset(x, y(value.median)))
                    }
                }
            }
        }
    }
}
