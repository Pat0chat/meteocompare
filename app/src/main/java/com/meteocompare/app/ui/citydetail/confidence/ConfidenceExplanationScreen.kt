package com.meteocompare.app.ui.citydetail.confidence

import com.meteocompare.app.ui.components.CityLocationDetails

import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.core.units.LocalWeatherUnits

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import com.meteocompare.app.core.units.weatherStringResource as stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meteocompare.app.R
import com.meteocompare.app.domain.model.DayConfidence
import com.meteocompare.app.domain.model.ForecastEngine
import com.meteocompare.app.domain.usecase.ForecastConsensus
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.core.locale.forecastConditionLabelRes
import com.meteocompare.app.core.locale.weatherConditionLabelRes
import com.meteocompare.app.core.util.resolveZoneOrUtc
import com.meteocompare.app.core.util.windCardinal
import com.meteocompare.app.ui.citydetail.ForecastMetric
import com.meteocompare.app.ui.citydetail.SunshineDetailsDialog
import com.meteocompare.app.ui.components.CollapsibleSectionHeader
import com.meteocompare.app.ui.components.WeatherIconDecorative
import com.meteocompare.app.ui.components.formatSunshineDuration
import com.meteocompare.app.ui.components.localizedSunshineDurationFormats
import com.meteocompare.app.ui.components.statusLabelRes
import kotlin.math.roundToInt
import com.meteocompare.app.ui.theme.WeatherAccentTheme
import com.meteocompare.app.ui.theme.color
import com.meteocompare.app.ui.theme.confidenceColor
import java.time.format.DateTimeFormatter

// ============================================================================
//  Public screen entry
// ============================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfidenceExplanationScreen(
    onBack: () -> Unit,
    viewModel: ConfidenceExplanationViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshIfStale()
    }
    ConfidenceExplanationContent(state = state, onBack = onBack)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConfidenceExplanationContent(
    state: ConfidenceExplanationUiState,
    onBack: () -> Unit
) {
    WeatherAccentTheme(
        condition = (state as? ConfidenceExplanationUiState.Loaded)?.currentCondition
    ) {
        Scaffold(
            modifier = Modifier.testTag(TAG_CONFIDENCE_EXPLANATION_ROOT),
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.confidence_explanation_title)) },
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag(TAG_CONFIDENCE_EXPLANATION_BACK)
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.nav_back)
                            )
                        }
                    }
                )
            }
        ) { padding ->
            when (state) {
                ConfidenceExplanationUiState.Loading -> LoadingView(padding)
                is ConfidenceExplanationUiState.Error -> ErrorView(state.message, padding)
                is ConfidenceExplanationUiState.Loaded -> LoadedView(state, padding)
            }
        }
    }
}

@Composable
private fun LoadingView(padding: PaddingValues) {
    Box(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator()
    }
}

@Composable
private fun ErrorView(message: String, padding: PaddingValues) {
    Box(
        modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(message, color = MaterialTheme.colorScheme.error)
    }
}

// ============================================================================
//  Loaded state — l'écran principal
// ============================================================================

@Composable
private fun LoadedView(state: ConfidenceExplanationUiState.Loaded, padding: PaddingValues) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("convergence_scroll"),
        contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp,
            bottom = padding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item("header") { HeaderCard(state) }
        item("scores") { ScoreOverview(state.dayConfidence) }
        item("hours") { HourlyOverview(state) }
        item("rain") { RainSection(state) }
        state.variableBreakdowns.filter { it.kind != VariableKind.PRECIPITATION }.forEach { breakdown ->
            item("var_${breakdown.kind}") { VariableSection(breakdown, state.dayConfidence) }
        }
        item("conditions") { ConditionsSection(state) }
        otherMetricsItems(state)
        item("families") { FamiliesSection(state) }
    }
}

@Composable
private fun Panel(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() })
            content()
        }
    }
}

/** Lazy item keys keep each card independent and rememberSaveable restores its state on scroll/rotation. */
@Composable
private fun ExpandablePanel(
    title: String,
    tag: String,
    summary: String? = null,
    score: Int? = null,
    showScore: Boolean = false,
    content: @Composable () -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag(tag),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        CollapsibleSectionHeader(
            text = title, expanded = expanded, onToggle = { expanded = !expanded },
            modifier = Modifier.testTag("${tag}_toggle"), subtitle = summary, titleMaxLines = 3,
            accentColor = score?.let { confidenceColor(it) },
            trailingContent = {
                if (showScore) {
                    Text(percentText(score), fontWeight = FontWeight.SemiBold,
                        color = score?.let { confidenceColor(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
        if (expanded) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                .testTag("${tag}_details"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun HeaderCard(state: ConfidenceExplanationUiState.Loaded) {
    val locale = LocalConfiguration.current.locales[0]
    val dateFmt = remember(locale) { DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", locale) }
    val overall = state.dayConfidence.comprehensiveConvergencePercent
    Panel(state.city.name, Modifier.testTag("convergence_overview")) {
        CityLocationDetails(city = state.city)
        Note(state.date.format(dateFmt))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val track = MaterialTheme.colorScheme.surfaceVariant
            val tone = overall?.let { confidenceColor(it) } ?: track
            Box(Modifier.size(92.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(7.dp)) {
                    drawArc(track, -90f, 360f, false, style = androidx.compose.ui.graphics.drawscope.Stroke(8.dp.toPx(), cap = StrokeCap.Round))
                    if (overall != null && overall > 0) drawArc(tone, -90f, overall.coerceIn(0,100) * 3.6f, false,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(8.dp.toPx(), cap = StrokeCap.Round))
                }
                Text(percentText(overall), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.confidence_overall_label), fontWeight = FontWeight.SemiBold)
                Note(if (overall == null) stringResource(R.string.bias_reliability_not_available) else overallVerdict(overall))
                Note(stringResource(R.string.explain_dimensions_available, dimensions(state.dayConfidence).count { it.second != null }, 7))
            }
        }
        Note(stringResource(R.string.metric_calc_engine_label, stringResource(when (state.engine) {
            ForecastEngine.MULTI_CONSENSUS -> R.string.metric_calc_engine_multi
            ForecastEngine.CALIBRATION -> R.string.metric_calc_engine_calibration
            ForecastEngine.SCENARIOS -> R.string.metric_calc_engine_scenarios
            ForecastEngine.ADAPTIVE -> R.string.metric_calc_engine_adaptive
        })))
        Note(stringResource(R.string.convergence_comprehensive_explanation))
        com.meteocompare.app.ui.components.ForecastDivergenceSummary(state.dayConfidence)
    }
}

@Composable
private fun overallVerdict(percent: Int): String = when {
    percent >= 80 -> stringResource(R.string.confidence_verdict_high)
    percent >= 50 -> stringResource(R.string.confidence_verdict_medium)
    else -> stringResource(R.string.confidence_verdict_low)
}

private fun dimensions(day: DayConfidence) = listOf(
    R.string.var_temp_max to day.tempMax?.convergencePercent,
    R.string.var_temp_min to day.tempMin?.convergencePercent,
    R.string.explain_occurrence to day.occurrenceConvergencePercent,
    R.string.explain_amount to day.precipitation?.amountConvergencePercent,
    R.string.var_wind_max to day.windMax?.convergencePercent,
    R.string.var_wind_gust_max to day.windGustMax?.convergencePercent,
    R.string.explain_wet_type to day.dailyWetTypeConvergencePercent
)

@Composable
private fun percentText(value: Int?): String = value?.let { LocalWeatherUnits.current.format(it.toDouble(), WeatherUnit.PERCENT) } ?: "—"

@Composable
private fun ScoreOverview(day: DayConfidence) {
    Panel(stringResource(R.string.explain_dimensions), Modifier.testTag("convergence_dimensions")) {
        dimensions(day).forEach { (label, score) -> ScoreRow(stringResource(label), score) }
        val intensity = day.intensityConvergencePercent
        if (intensity != null) {
            Note(stringResource(R.string.convergence_intensity_dimension, intensity))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(90 to R.string.a11y_confidence_high, 65 to R.string.a11y_confidence_medium, 25 to R.string.a11y_confidence_low).forEach { (score, label) ->
                Column(Modifier.weight(1f).padding(end = 4.dp)) {
                    Box(Modifier.fillMaxWidth().height(4.dp).background(confidenceColor(score), CircleShape))
                    Note(stringResource(label))
                    Note(when (score) { 90 -> "80–100%"; 65 -> "50–79%"; else -> "0–49%" })
                }
            }
        }
        Note(stringResource(R.string.explain_missing))
        Note(stringResource(R.string.convergence_expand_hint))
    }
}

@Composable
private fun ScoreRow(label: String, score: Int?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(percentText(score), fontWeight = FontWeight.SemiBold)
    }
    Meter(score?.div(100.0), score?.let { confidenceColor(it) } ?: MaterialTheme.colorScheme.surfaceVariant)
}

@Composable
private fun Meter(fraction: Double?, color: Color) {
    Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (fraction != null) Box(Modifier.fillMaxWidth(fraction.toFloat().coerceIn(0f,1f)).height(7.dp).background(color, CircleShape))
    }
}

@Composable
private fun HourlyOverview(state: ConfidenceExplanationUiState.Loaded) {
    val zone = resolveZoneOrUtc(state.city.timezone)
    val locale = LocalConfiguration.current.locales[0]
    val fmt = remember(locale) { DateTimeFormatter.ofPattern("HH:mm", locale) }
    val rows: List<Pair<Int, (ExplanationHour) -> Int?>> = listOf(
        R.string.metric_temperature to { h -> h.point?.consensusFor(ForecastMetric.TEMPERATURE)?.percent },
        R.string.explain_occurrence to { h -> h.point?.consensusFor(ForecastMetric.PRECIPITATION)?.percent },
        R.string.explain_amount to { h -> h.point?.precipitationAmountConvergencePercent },
        R.string.metric_wind to { h -> h.point?.consensusFor(ForecastMetric.WIND)?.percent },
        R.string.engine_metric_cloud to { h -> h.cloudAgreement },
        R.string.explain_condition to { h -> h.point?.consensusFor(ForecastMetric.CONDITION)?.percent },
        R.string.confidence_overall_label to { h -> h.point?.consensusPercent }
    )
    Panel(stringResource(R.string.explain_hourly), Modifier.testTag("convergence_hourly")) {
        Note(stringResource(R.string.explain_hourly_guide))
        if (state.hours.isEmpty()) Note(stringResource(R.string.bias_reliability_not_available))
        else {
            val scroll = rememberScrollState()
            var selectedIndex by rememberSaveable(state.date.toString(), state.city.id) {
                mutableStateOf(state.hours.indexOfFirst { it.point != null }.coerceAtLeast(0))
            }
            val active = selectedIndex.coerceIn(state.hours.indices)
            val times = state.hours.map { it.instant.atZone(zone) }
            val repeated = times.groupingBy { it.toLocalDateTime() }.eachCount()
            fun timeLabel(index: Int): String {
                val time = times[index]
                return time.format(fmt) + if ((repeated[time.toLocalDateTime()] ?: 0) > 1) " ${time.offset.id}" else ""
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Column(Modifier.width(108.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Spacer(Modifier.height(42.dp))
                    rows.forEach { (label, _) ->
                        Box(Modifier.height(40.dp), contentAlignment = Alignment.CenterStart) {
                            Text(stringResource(label), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            Column(Modifier.weight(1f).horizontalScroll(scroll), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    state.hours.forEachIndexed { index, _ ->
                        val time = timeLabel(index)
                        Box(Modifier.width(62.dp).height(42.dp).clip(MaterialTheme.shapes.small)
                            .background(if (index == active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { selectedIndex = index }.semantics { selected = index == active },
                            contentAlignment = Alignment.Center) {
                            Text(time, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                rows.forEach { (label, extractor) ->
                    val name = stringResource(label)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        state.hours.forEachIndexed { index, hour ->
                            val score = extractor(hour)
                            val tone = score?.let { confidenceColor(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant
                            Box(Modifier.width(62.dp).height(40.dp).clip(MaterialTheme.shapes.extraSmall)
                                .background(tone.copy(alpha = if (score == null) .07f else .20f))
                                .semantics { contentDescription = "$name · ${timeLabel(index)}" }, contentAlignment = Alignment.Center) {
                                Text(percentText(score), color = if (score == null) MaterialTheme.colorScheme.onSurfaceVariant else tone,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            }
            HorizontalDivider()
            Text(timeLabel(active), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            HourDetails(state.hours[active], state.cloudLayers.firstOrNull { it.hour == state.hours[active].instant })
        }
    }
}

@Composable
private fun HourDetails(hour: ExplanationHour, layers: com.meteocompare.app.ui.citydetail.CloudLayerHour?) {
    val point = hour.point
    val units = LocalWeatherUnits.current
    if (point == null) Note(stringResource(R.string.bias_reliability_not_available))
    else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WeatherIconDecorative(point.condition, size = 32.dp, isNight = point.isNight == true)
            Text(stringResource(forecastConditionLabelRes(point.condition, point.conditionDiagnostic)), Modifier.weight(1f))
        }
        Note(stringResource(R.string.explain_models_families, point.modelCount, point.familyCount))
        listOf(
            R.string.metric_temperature to units.temp(point.temperatureC),
            R.string.metric_apparent_temperature to units.temp(point.apparentTemperatureC),
            R.string.metric_calc_rain_probability to percentText(point.precipitationPercent),
            R.string.var_precipitation to units.rain(point.precipitationMm),
            R.string.metric_wind to units.speed(point.windKmh),
            R.string.var_wind_gust_max to units.speed(point.windGustKmh),
            R.string.meteogram_wind_direction_short to (windCardinal(point.windDirectionDeg, LocalConfiguration.current.locales[0]) ?: "—"),
            R.string.compare_sunshine to formatSunshineDuration(point.estimatedSunHours, true, units, LocalConfiguration.current.locales[0], localizedSunshineDurationFormats()),
            R.string.metric_humidity to percentText(point.humidityPercent),
            R.string.metric_dew_point to units.temp(point.dewPointC),
            R.string.metric_atmospheric_pressure to units.format(point.pressureHpa, WeatherUnit.PRESSURE, 1)
        ).forEach { (label, value) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            }
        }
    }
    if (layers != null) {
        HorizontalDivider()
        Text(stringResource(R.string.summary_cloud_layers_central), fontWeight = FontWeight.Medium)
        listOf(R.string.summary_cloud_layers_total to layers.total, R.string.summary_cloud_layers_low to layers.low,
            R.string.summary_cloud_layers_mid to layers.mid, R.string.summary_cloud_layers_high to layers.high).forEach { (label, value) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Note(stringResource(label)); Text(percentText(value)) }
            Meter(value?.div(100.0), MaterialTheme.colorScheme.primary)
        }
        Note(stringResource(R.string.summary_cloud_layers_not_sum))
    }
}

@Composable
private fun VariableSection(breakdown: VariableBreakdown, day: DayConfidence) {
    val score = when (breakdown.kind) {
        VariableKind.TEMP_MAX -> day.tempMax
        VariableKind.TEMP_MIN -> day.tempMin
        VariableKind.WIND_MAX -> day.windMax
        VariableKind.GUST_MAX -> day.windGustMax
        VariableKind.PRECIPITATION -> null
    }
    val label = when (breakdown.kind) {
        VariableKind.TEMP_MAX -> R.string.var_temp_max
        VariableKind.TEMP_MIN -> R.string.var_temp_min
        VariableKind.WIND_MAX -> R.string.var_wind_max
        VariableKind.GUST_MAX -> R.string.var_wind_gust_max
        VariableKind.PRECIPITATION -> R.string.var_precipitation
    }
    val unit = when (breakdown.kind) {
        VariableKind.TEMP_MIN, VariableKind.TEMP_MAX -> WeatherUnit.TEMPERATURE_COMPACT
        VariableKind.WIND_MAX, VariableKind.GUST_MAX -> WeatherUnit.WIND_SPEED
        VariableKind.PRECIPITATION -> WeatherUnit.PRECIPITATION
    }
    val units = LocalWeatherUnits.current
    ExpandablePanel(stringResource(label), "convergence_var_${breakdown.kind.name}",
        summary = units.format(score?.centralValue, unit, if (unit.isTemperature) 1 else 0),
        score = score?.convergencePercent, showScore = true) {
        ScoreRow(stringResource(R.string.confidence_overall_label), score?.convergencePercent)
        if (score != null) Note(stringResource(R.string.explain_models_families, score.modelCount, score.familyCount))
        ModelPlot(breakdown.perModel, score?.centralValue, unit)
        Note(stringResource(if (unit.isTemperature) R.string.metric_calc_temperature else R.string.metric_calc_wind))
    }
}

@Composable
private fun ModelPlot(values: List<ModelValue>, central: Double?, unit: WeatherUnit) {
    val units = LocalWeatherUnits.current
    val valid = values.filter { it.value.isFinite() }
    if (valid.isEmpty()) { Note(stringResource(R.string.bias_reliability_not_available)); return }
    val min = valid.minOf { it.value }; val max = valid.maxOf { it.value }
    val center = central?.takeIf(Double::isFinite)
    val low = minOf(min, center ?: min); val high = maxOf(max, center ?: max)
    fun fraction(v: Double) = if (high == low) .5f else ((v - low) / (high - low)).toFloat().coerceIn(0f,1f)
    val track = MaterialTheme.colorScheme.surfaceVariant
    val marker = MaterialTheme.colorScheme.onSurface
    val digits = if (unit.isPrecipitation || unit.isTemperature) 1 else 0
    fun format(v: Double?) = units.format(v, unit, digits)
    Text(format(center), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Note(format(low)); Note(format(high)) }
    if (low != min || high != max) Note("${format(min)} – ${format(max)} · ${stringResource(R.string.metric_calc_models_title)}")
    valid.forEach { entry ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(entry.model.displayName, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Text(format(entry.value), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
        }
        val color = entry.model.color()
        Canvas(Modifier.fillMaxWidth().height(14.dp).padding(horizontal = 6.dp)) {
            val y = size.height / 2
            drawLine(track, Offset(0f,y), Offset(size.width,y), 4.dp.toPx(), StrokeCap.Round)
            if (center != null) {
                val x = fraction(center) * size.width
                drawLine(marker, Offset(x,0f), Offset(x,size.height), 2.dp.toPx())
            }
            drawCircle(color, radius = 4.dp.toPx(), center = Offset(fraction(entry.value)*size.width,y))
        }
    }
    Note(stringResource(R.string.metric_calc_chart_legend))
}

@Composable
private fun RainSection(state: ConfidenceExplanationUiState.Loaded) {
    val rain = state.dayConfidence.precipitation
    val units = LocalWeatherUnits.current
    ExpandablePanel(stringResource(R.string.var_precipitation), "convergence_precipitation",
        summary = units.rain(rain?.meta?.centralAmountMm) + " · " +
            stringResource(R.string.metric_calc_rain_probability) + " " + percentText(rain?.meta?.probabilityPercent) + "\n" +
            stringResource(R.string.explain_occurrence) + " " + percentText(rain?.convergencePercent) + " · " +
            stringResource(R.string.explain_amount) + " " + percentText(rain?.amountConvergencePercent),
        score = rain?.convergencePercent) {
        ScoreRow(stringResource(R.string.explain_occurrence), rain?.convergencePercent)
        ScoreRow(stringResource(R.string.explain_amount), rain?.amountConvergencePercent)
        if (rain != null) {
            val meta = rain.meta
            Note(stringResource(R.string.explain_models_families, rain.modelCount, meta.familyCount))
            HorizontalDivider()
            Text(stringResource(R.string.metric_calc_rain_probability), style = MaterialTheme.typography.titleSmall)
            Text(percentText(meta.probabilityPercent), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Meter(meta.probabilityPercent?.div(100.0), MaterialTheme.colorScheme.primary)
            Note(stringResource(R.string.metric_calc_rain_agreement, percentText(rain.convergencePercent), percentText(rain.amountConvergencePercent)))
            Text(stringResource(R.string.metric_precip_central_scenario) + " · " + units.rain(meta.centralAmountMm), fontWeight = FontWeight.Medium)
            Note(stringResource(R.string.metric_calc_rain_conditional, units.rain(meta.conditionalAmountMm)))
            Note(stringResource(R.string.metric_calc_rain_expected, units.rain(meta.expectedAmountMm)))
            Note(stringResource(R.string.metric_calc_rain_method))
        }
        val values = state.variableBreakdowns.firstOrNull { it.kind == VariableKind.PRECIPITATION }?.perModel.orEmpty()
        if (values.isNotEmpty()) ModelPlot(values, rain?.meta?.centralAmountMm, WeatherUnit.PRECIPITATION)
        if (state.nativeRainProbabilities.isNotEmpty()) {
            HorizontalDivider()
            Text(stringResource(R.string.explain_native_pop), style = MaterialTheme.typography.titleSmall)
            state.nativeRainProbabilities.entries.sortedBy { it.key.displayName }.forEach { (model, probability) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(model.displayName); Text(percentText(probability)) }
                Meter(probability / 100.0, MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun ConditionsSection(state: ConfidenceExplanationUiState.Loaded) {
    ExpandablePanel(stringResource(R.string.explain_condition), "convergence_conditions",
        summary = stringResource(forecastConditionLabelRes(state.daily?.condition, state.daily?.conditionDiagnostic)) + "\n" +
            stringResource(R.string.explain_wet_type) + " " + percentText(state.dayConfidence.dailyWetTypeConvergencePercent),
        score = state.dayConfidence.dailyWetTypeConvergencePercent) {
        val daily = state.daily
        ScoreRow(stringResource(R.string.explain_wet_type), state.dayConfidence.dailyWetTypeConvergencePercent)
        state.wetTypes.entries.sortedBy { it.key.displayName }.forEach { (model, type) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(model.displayName, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                WeatherIconDecorative(type)
                Text(stringResource(weatherConditionLabelRes(type)), style = MaterialTheme.typography.bodySmall)
            }
        }
        Note(stringResource(R.string.explain_native_type_guide))
        HorizontalDivider()
        ConditionPeriod(stringResource(R.string.condition_period_full_day), daily?.conditionDiagnostic)
        ConditionPeriod(stringResource(R.string.condition_period_day), daily?.dayConditionDiagnostic)
        ConditionPeriod(stringResource(R.string.condition_period_night), daily?.nightConditionDiagnostic)
        Note(stringResource(R.string.help_section_3_body))
    }
}

@Composable
private fun ConditionPeriod(label: String, decision: ConditionDecision?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WeatherIconDecorative(decision?.condition, size = 34.dp)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(stringResource(forecastConditionLabelRes(decision?.condition, decision)), fontWeight = FontWeight.Medium)
            if (decision != null) Note(stringResource(statusLabelRes(decision.status)))
        }
    }
    if (decision != null) {
        Note(stringResource(R.string.explain_coverage, percentText((decision.coverage * 100).roundToInt())))
        Meter(decision.coverage, MaterialTheme.colorScheme.primary)
        val details = decision.agreementDetails
        if (details != null) {
            listOf(R.string.explain_occurrence to details.occurrenceAgreement, R.string.explain_sky to details.skyAgreement,
                R.string.explain_phase to details.phaseAgreement).forEach { (label, value) ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Text(percentText(value?.times(100)?.roundToInt()))
                }
                Meter(value, MaterialTheme.colorScheme.primary)
            }
            Note(stringResource(R.string.condition_legend_not_probability))
        }
        if (decision.alternatives.isNotEmpty()) Note(stringResource(R.string.condition_status_ambiguous))
        decision.votes?.filter { it.eligible }?.takeIf { it.isNotEmpty() }?.let { votes ->
            var showVotes by rememberSaveable { mutableStateOf(false) }
            TextButton(onClick = { showVotes = !showVotes }) { Text(stringResource(R.string.metric_calc_models_title) + if (showVotes) " −" else " +") }
            if (showVotes) votes.sortedBy { it.model.displayName }.forEach { vote ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(vote.model.displayName, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    WeatherIconDecorative(vote.condition)
                    Note(stringResource(weatherConditionLabelRes(vote.condition)))
                }
            }
        }
        decision.alternatives.forEach { alternative ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WeatherIconDecorative(alternative); Note(stringResource(weatherConditionLabelRes(alternative)))
            }
        }
    }
}

private fun LazyListScope.otherMetricsItems(state: ConfidenceExplanationUiState.Loaded) {
    val point = state.daily
    item("other") {
        Panel(stringResource(R.string.explain_other), Modifier.testTag("convergence_other_metrics")) {
            Note(stringResource(R.string.explain_ranges_only))
            if (point == null) Note(stringResource(R.string.bias_reliability_not_available))
            Note(stringResource(R.string.explain_uv_history))
        }
    }
    state.apparent.forEach { felt ->
        item("felt_${felt.minimum}") {
            val label = stringResource(if (felt.minimum) R.string.today_apparent_min_accessibility else R.string.today_apparent_max_accessibility)
            ExpandablePanel(label, "convergence_felt_${felt.minimum}",
                summary = LocalWeatherUnits.current.temp(felt.consensus.central),
                score = felt.consensus.convergencePercent, showScore = true) {
                ScoreRow(label, felt.consensus.convergencePercent)
                if (felt.models.isNotEmpty()) {
                    Note(stringResource(R.string.explain_models_families, felt.consensus.modelCount, felt.consensus.familyCount))
                    ModelPlot(felt.models, felt.consensus.central, WeatherUnit.TEMPERATURE_COMPACT)
                }
            }
        }
    }
    if (point == null) return
    item("cloud") { RangeMetric(stringResource(R.string.engine_metric_cloud), "convergence_cloud", point.cloudCoverPercent?.toDouble(), point.cloudCoverMinAcrossModels?.toDouble(), point.cloudCoverMaxAcrossModels?.toDouble(), point.cloudCoverModelCount, WeatherUnit.PERCENT) }
    item("pressure") { RangeMetric(stringResource(R.string.metric_atmospheric_pressure), "convergence_pressure", point.pressureHpa, point.pressureMinAcrossModels, point.pressureMaxAcrossModels, point.pressureModelCount, WeatherUnit.PRESSURE) }
    item("humidity") { RangeMetric(stringResource(R.string.metric_humidity), "convergence_humidity", point.humidityPercent?.toDouble(), point.humidityMinAcrossModels?.toDouble(), point.humidityMaxAcrossModels?.toDouble(), point.humidityModelCount, WeatherUnit.PERCENT) }
    item("dew") { RangeMetric(stringResource(R.string.metric_dew_point), "convergence_dew", point.dewPointC, point.dewPointMinAcrossModels, point.dewPointMaxAcrossModels, point.dewPointModelCount, WeatherUnit.TEMPERATURE_COMPACT) }
    item("cape") {
        val cape = point.convectivePotential?.peakCape
        val units = LocalWeatherUnits.current
        ExpandablePanel(stringResource(R.string.adaptation_cape_daily), "convergence_cape",
            summary = cape?.let { "${units.number(it.capeMedian)} J/kg" } ?: "—") {
            if (cape != null) {
                Note("${units.number(cape.capeMedian)} J/kg · ${units.number(cape.capeMin)}–${units.number(cape.capeMax)} J/kg")
                Note(stringResource(R.string.graphic_view_models_count, cape.capeModelCount))
            } else Note(stringResource(R.string.bias_reliability_not_available))
        }
    }
    item("sunshine") {
        val units = LocalWeatherUnits.current
        val sunshine = point.sunshineEstimate
        val duration = formatSunshineDuration(sunshine?.hours, false, units, LocalConfiguration.current.locales[0], localizedSunshineDurationFormats())
        ExpandablePanel(stringResource(R.string.compare_sunshine), "convergence_sunshine", summary = duration) {
            if (sunshine != null) {
                var show by rememberSaveable { mutableStateOf(false) }
                Text(duration, style = MaterialTheme.typography.headlineSmall)
                Meter(sunshine.familyCoverage, MaterialTheme.colorScheme.primary)
                Note(stringResource(R.string.sunshine_evidence_range, (sunshine.lowerHours * 60).roundToInt(),
                    (sunshine.upperHours * 60).roundToInt(), (sunshine.familyCoverage * 100).roundToInt()))
                TextButton(onClick = { show = true }) { Text(stringResource(R.string.metric_calc_models_title)) }
                if (show) SunshineDetailsDialog(sunshine, false, point.cloudCoverPercent, point.condition, onDismiss = { show = false })
            } else Note(stringResource(R.string.bias_reliability_not_available))
        }
    }
}

@Composable
private fun RangeMetric(label: String, tag: String, central: Double?, low: Double?, high: Double?, count: Int, unit: WeatherUnit) {
    val units = LocalWeatherUnits.current
    ExpandablePanel(label, tag, summary = units.format(central, unit, 1)) {
        Text(units.format(central, unit, 1), style = MaterialTheme.typography.titleMedium)
        if (low != null && high != null && count >= 2) {
            val color = MaterialTheme.colorScheme.primary
            val track = MaterialTheme.colorScheme.surfaceVariant
            Canvas(Modifier.fillMaxWidth().height(15.dp).padding(horizontal = 5.dp)) {
                val y = size.height / 2
                drawLine(track, Offset(0f,y), Offset(size.width,y), 5.dp.toPx(), StrokeCap.Round)
                val scaleLow = minOf(low, central ?: low)
                val scaleHigh = maxOf(high, central ?: high)
                fun x(v: Double) = if (scaleLow == scaleHigh) size.width / 2 else ((v-scaleLow)/(scaleHigh-scaleLow)).toFloat() * size.width
                drawLine(color, Offset(x(low),y), Offset(x(high),y), 3.dp.toPx(), StrokeCap.Round)
                if (central != null) drawCircle(color, 5.dp.toPx(), Offset(x(central),y))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Note(units.format(minOf(low, central ?: low), unit, 1)); Note(units.format(maxOf(high, central ?: high), unit, 1))
            }
        }
        Note(stringResource(R.string.graphic_view_models_count, count))
    }
}

@Composable
private fun FamiliesSection(state: ConfidenceExplanationUiState.Loaded) {
    val units = LocalWeatherUnits.current
    val groups = state.contributingModels.groupBy(ForecastConsensus::groupFor)
    ExpandablePanel(stringResource(R.string.confidence_section_why), "convergence_families",
        summary = stringResource(R.string.explain_models_families, state.contributingModels.size, groups.size)) {
        Text(stringResource(R.string.explain_models_families, state.contributingModels.size, groups.size), style = MaterialTheme.typography.titleSmall)
        Note(stringResource(R.string.help_section_1_body))
        groups.forEach { (family, models) ->
            Text(family.name.replace('_', ' '), fontWeight = FontWeight.SemiBold)
            models.forEach { model ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(9.dp).background(model.color(), CircleShape))
                    Text(model.displayName, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Note(units.format(model.resolutionKm, WeatherUnit.DISTANCE, 1))
                }
            }
        }
        if (state.failedModels.isNotEmpty()) {
            Note(stringResource(R.string.bias_reliability_not_available) + " · " + state.failedModels.joinToString(" · ") { it.displayName })
        }
        Note(stringResource(R.string.confidence_why_resolution_body))
        Note(stringResource(R.string.confidence_why_resolution_tip))
    }
}

internal const val TAG_CONFIDENCE_EXPLANATION_ROOT = "confidence_explanation_root"
internal const val TAG_CONFIDENCE_EXPLANATION_BACK = "confidence_explanation_back"
