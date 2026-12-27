package com.meteocompare.app.ui.citydetail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.meteocompare.app.R
import com.meteocompare.app.core.locale.weatherConditionLabelRes
import com.meteocompare.app.core.units.LocalWeatherUnits
import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.core.units.weatherStringResource as stringResource
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.ui.components.WeatherIconDecorative
import com.meteocompare.app.ui.theme.precipitationMetricAccent
import com.meteocompare.app.ui.theme.temperatureMetricAccent
import com.meteocompare.app.ui.theme.windMetricAccent
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

internal data class TimelineHistory(
    val dates: List<LocalDate>,
    val days: List<HistoricalDay>,
    val count: Int,
    val onCount: (Int) -> Unit,
    val onVisible: () -> Unit,
    val onDay: (LocalDate) -> Unit,
    val onHidden: () -> Unit = {},
    val mode: HistoryMode = HistoryMode.HISTORICAL_WEATHER,
    val forecasts: List<PastForecastSnapshot> = emptyList(),
    val onMode: (HistoryMode) -> Unit = {},
    val loading: Boolean = false
)

/** The timeline labels the target date, never the archive's capture lead. */
@Composable
internal fun pastForecastDayLabel(date: LocalDate, today: LocalDate): String =
    pastTimelineDayAge(date, today)?.let { stringResource(R.string.history_day_offset_short, it) }
        ?: stringResource(R.string.history_past)

@Composable
private fun historySource(source: HistoricalSource?): String = stringResource(when (source) {
    HistoricalSource.ARCHIVE_REFERENCE -> R.string.history_reference
    HistoricalSource.RECENT_MODEL_ESTIMATE -> R.string.history_provisional
    HistoricalSource.CALIBRATION_REFERENCE -> R.string.history_calibration
    HistoricalSource.STATION_OBSERVATION -> R.string.history_station
    null -> R.string.history_missing
})

private val HistoryControlInset = 3.dp
private val HistoryControlMinHeight = 40.dp
private val HistoryControlSpacing = 6.dp

/** One history toolbar; the full mode names are available in the compact menu. */
@Composable
internal fun HistoryDurationSelector(count: Int, onCount: (Int) -> Unit,
                                     onPast: (() -> Unit)? = null, onToday: (() -> Unit)? = null,
                                     mode: HistoryMode = HistoryMode.HISTORICAL_WEATHER,
                                     onMode: (HistoryMode) -> Unit = {}) {
    val scheme = MaterialTheme.colorScheme
    // Share the tallest control's height, including when a translated label wraps
    // or the system font size increases. Keep the compact controls on one line.
    // Center the full group, including any space left unused by the weighted
    // history label (fill = false), without changing the inter-control gaps.
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(IntrinsicSize.Min).testTag("history_toolbar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HistoryControlSpacing, Alignment.CenterHorizontally)) {
        Text(stringResource(R.string.history_title), style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(if (count > 0) 0.8f else 1f, fill = false).testTag("history_toolbar_title"))
        HistorySegments(listOf(0 to stringResource(R.string.history_off), 3 to stringResource(R.string.history_days, 3),
            5 to stringResource(R.string.history_days, 5)), count, onCount, "history_count_", compact = true,
            modifier = Modifier.testTag("history_duration_selector"))
        if (count > 0) {
            var menuOpen by remember { mutableStateOf(false) }
            val current = stringResource(if (mode == HistoryMode.HISTORICAL_WEATHER) R.string.history_mode_weather else R.string.history_mode_forecast)
            Box(Modifier.weight(1.7f).fillMaxHeight()
                .clip(RoundedCornerShape(14.dp)).background(scheme.surfaceContainerLow)
                .testTag("history_mode_selector").padding(HistoryControlInset)) {
                Row(Modifier.fillMaxWidth().heightIn(min = HistoryControlMinHeight).fillMaxHeight()
                    .clip(RoundedCornerShape(11.dp)).background(scheme.primaryContainer)
                    .clickable(role = Role.Button) { menuOpen = true }
                    .testTag("history_mode_menu").semantics { contentDescription = current }
                    .padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(current, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, color = scheme.onPrimaryContainer)
                    Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(16.dp), tint = scheme.onPrimaryContainer)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    HistoryMode.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(stringResource(if (option == HistoryMode.HISTORICAL_WEATHER)
                            R.string.history_mode_weather else R.string.history_mode_forecast)) },
                            modifier = Modifier.testTag("history_mode_${option.ordinal}"),
                            trailingIcon = { if (option == mode) Text("✓", color = scheme.primary) },
                            onClick = { menuOpen = false; if (mode != option) onMode(option) })
                    }
                }
            }
            if (onPast != null && onToday != null) {
                val pastLabel = stringResource(R.string.history_past)
                val todayLabel = stringResource(R.string.history_today)
                Row(Modifier.fillMaxHeight()
                    .clip(RoundedCornerShape(14.dp)).background(scheme.surfaceContainerLow)
                    .testTag("history_navigation").padding(vertical = HistoryControlInset),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(36.dp).heightIn(min = HistoryControlMinHeight).fillMaxHeight()
                        .clip(RoundedCornerShape(11.dp))
                        .clickable(role = Role.Button, onClick = onPast).testTag("history_show_past")
                        .semantics { contentDescription = pastLabel }, contentAlignment = Alignment.Center) {
                        Text("‹", style = MaterialTheme.typography.titleLarge, color = scheme.primary)
                    }
                    Box(Modifier.width(36.dp).heightIn(min = HistoryControlMinHeight).fillMaxHeight()
                        .clip(RoundedCornerShape(11.dp))
                        .clickable(role = Role.Button, onClick = onToday).testTag("history_show_today")
                        .semantics { contentDescription = todayLabel }, contentAlignment = Alignment.Center) {
                        Text("›", style = MaterialTheme.typography.titleLarge, color = scheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun HistorySegments(options: List<Pair<Int, String>>, selected: Int, onSelect: (Int) -> Unit,
                            tagPrefix: String, equalWidth: Boolean = false, compact: Boolean = false,
                            modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(modifier.then(if (equalWidth) Modifier.fillMaxWidth() else Modifier)
        .then(if (compact) Modifier.fillMaxHeight() else Modifier)
        .clip(RoundedCornerShape(14.dp)).background(scheme.surfaceContainerLow)
        .padding(HistoryControlInset).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        options.forEach { (key, label) ->
            val active = key == selected
            Box(Modifier.then(if (equalWidth) Modifier.weight(1f) else Modifier)
                .clip(RoundedCornerShape(11.dp))
                .background(if (active) scheme.primaryContainer else Color.Transparent)
                .selectable(selected = active, role = Role.RadioButton, onClick = { if (!active) onSelect(key) })
                .heightIn(min = HistoryControlMinHeight)
                .then(if (compact) Modifier.fillMaxHeight() else Modifier)
                .padding(horizontal = if (compact) 4.dp else 8.dp, vertical = 6.dp).testTag("$tagPrefix$key"),
                contentAlignment = Alignment.Center) {
                Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant)
            }
        }
    }
}

private enum class HistoryMetricSpec(val key: String, val label: Int, val unit: WeatherUnit) {
    TEMPERATURE("TEMPERATURE", R.string.history_tmax, WeatherUnit.TEMPERATURE),
    PRECIPITATION("PRECIPITATION", R.string.history_rain, WeatherUnit.PRECIPITATION),
    WIND("WIND_SPEED", R.string.history_wind, WeatherUnit.WIND_SPEED);

    fun matches(variable: String): Boolean = variable == key || (this == WIND && variable == "WIND")
}

@Composable
private fun HistoryMetricSpec.accent(): Color = when (this) {
    HistoryMetricSpec.TEMPERATURE -> temperatureMetricAccent()
    HistoryMetricSpec.PRECIPITATION -> precipitationMetricAccent()
    HistoryMetricSpec.WIND -> windMetricAccent()
}

/** A single context-specific menu replaces rows of nested selectors. */
@Composable
private fun <T> HistoryMenu(label: String, options: List<Pair<T, String>>, onSelect: (T) -> Unit, tag: String) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth().testTag(tag)) {
            Text(label, Modifier.weight(1f), textAlign = TextAlign.Start)
            Icon(Icons.Filled.KeyboardArrowDown, null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEachIndexed { index, (value, title) ->
                DropdownMenuItem(text = { Text(title) }, modifier = Modifier.testTag("${tag}_option_$index"),
                    onClick = { expanded = false; onSelect(value) })
            }
        }
    }
}

/** Verification remains exclusively in this dialog; the main diagnostic export is unchanged. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun HistoricalVerificationDialog(state: HistoryUiState, onDismiss: () -> Unit, onLoad: () -> Unit,
                                           onLead: (Int) -> Unit, onArchived: (Int) -> Unit, timezone: String?) {
    val date = state.selected ?: return
    val report = state.report?.takeIf { it.date == date.toString() && it.leadDay == state.lead }
    val day = state.days.firstOrNull { it.date == date.toString() } ?: report?.reference
    val locale = LocalConfiguration.current.locales[0]
    val units = LocalWeatherUnits.current
    var tab by remember(date) { mutableIntStateOf(0) }
    var window by remember(date) { mutableIntStateOf(7) }
    var snapshotName by remember(date) { mutableStateOf<String?>(null) }
    var expandedModel by remember(date, tab, state.lead, window) { mutableStateOf<String?>(null) }
    fun fmt(metric: HistoryMetricSpec, value: Double?, delta: Boolean = false) = units.format(value, metric.unit, 1, locale, delta)
    fun signed(metric: HistoryMetricSpec, value: Double?) = units.signedDelta(value, metric.unit, 1, locale)
    val zone = com.meteocompare.app.core.util.resolveZoneOrUtc(timezone)
    val dateFormatter = remember(locale, zone) { DateTimeFormatter.ofPattern("dd/MM HH:mm", locale).withZone(zone) }
    val pairsByModel = remember(report) { report?.pairs.orEmpty().groupBy { it.model }.toSortedMap() }
    val errorScales = remember(report) { HistoryMetricSpec.entries.associateWith { metric ->
        report?.pairs.orEmpty().filter { metric.matches(it.variable) }.mapNotNull { it.error?.takeIf(Double::isFinite) }
            .maxOfOrNull { abs(it) } ?: 0.0
    } }
    val loading = state.loading || state.reportLoading
    val leads = listOf(1, 3, 5, 7)
    AlertDialog(
        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(0.94f)
            .semantics { testTagsAsResourceId = true }.testTag("history_verification_dialog"),
        properties = DialogProperties(usePlatformDefaultWidth = false), onDismissRequest = onDismiss,
        title = { Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(R.string.history_verification), style = MaterialTheme.typography.titleLarge)
            Text(date.format(DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.FULL).withLocale(locale)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HistoryWeatherSummary(day)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.history_reference_explanation), style = MaterialTheme.typography.bodySmall)
                }
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.failed) Text(stringResource(R.string.history_missing), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = onLoad, enabled = !loading, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.history_load)) }
                HistorySegments(listOf(0 to stringResource(R.string.history_tab_models), 1 to stringResource(R.string.history_tab_evolution),
                    2 to stringResource(R.string.history_tab_statistics)), tab, { tab = it }, "history_tab_", equalWidth = true)
                when (tab) {
                    0 -> {
                        val leadLabel = stringResource(R.string.history_lead_title) + " · " + stringResource(R.string.history_lead, state.lead)
                        HistoryMenu(leadLabel, leads.map { it to stringResource(R.string.history_lead, it) }, onLead, "history_lead_menu")
                        Text(stringResource(R.string.history_fixed_lead), style = MaterialTheme.typography.bodySmall)
                        if (pairsByModel.isEmpty()) HistoryEmpty(R.string.history_no_pairs) else {
                            HistoryErrorLegend()
                            Text(stringResource(R.string.history_model_summary_hint), style = MaterialTheme.typography.bodySmall)
                            pairsByModel.forEach { (model, rows) ->
                                val expanded = expandedModel == model
                                HistoryPanel {
                                    HistoryModelHeading(model, expanded) { expandedModel = if (expanded) null else model }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        HistoryMetricSpec.entries.forEach { metric ->
                                            val pair = rows.firstOrNull { metric.matches(it.variable) }
                                            val error = pair?.error?.takeIf(Double::isFinite)
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text(stringResource(metric.label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                Text(signed(metric, error), style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.SemiBold, color = metric.accent())
                                                HistoryErrorRail(error, errorScales.getValue(metric), Modifier.testTag("history_model_error_${model}${metric.tagSuffix()}"))
                                            }
                                        }
                                    }
                                    if (expanded) {
                                        HorizontalDivider(Modifier.testTag("history_model_values_$model"))
                                        HistoryMetricSpec.entries.forEach { metric ->
                                            val pair = rows.firstOrNull { metric.matches(it.variable) }
                                            Text(stringResource(metric.label), fontWeight = FontWeight.Medium, style = MaterialTheme.typography.labelMedium)
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                HistoryValue(stringResource(R.string.history_predicted), fmt(metric, pair?.forecast), Modifier.weight(1f), metric.accent())
                                                HistoryValue(stringResource(R.string.history_reference_short), fmt(metric, pair?.takeIf { it.error != null }?.reference), Modifier.weight(1f))
                                            }
                                            pair?.referenceSource?.let { Text(historySource(it) + (report?.referenceStation
                                                ?.takeIf { _ -> it == HistoricalSource.STATION_OBSERVATION }?.let { id -> " · $id" } ?: ""), style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                        }
                                    }
                                }
                            }
                        }
                        OutlinedButton(onClick = { onArchived(7) }, enabled = !loading, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.history_fetch_archived)) }
                    }
                    1 -> {
                        Text(stringResource(R.string.history_local_evolution), style = MaterialTheme.typography.titleMedium)
                        val snapshots = remember(report) { report?.snapshots.orEmpty().filter { it.value.isFinite() } }
                        val names = remember(snapshots) { snapshots.map { it.name }.distinct().sorted() }
                        val selected = snapshotName?.takeIf { it in names } ?: names.firstOrNull()
                        fun reference(metric: HistoryMetricSpec): Double? = (day?.reference(metric.key) ?:
                            report?.pairs.orEmpty().filter { metric.matches(it.variable) && it.error != null }
                                .mapNotNull { it.reference }.distinct().singleOrNull())?.takeIf(Double::isFinite)
                        if (selected == null) HistoryEmpty(R.string.history_no_snapshots) else {
                            if (names.size > 1) HistoryMenu(historySeriesName(selected), names.map { it to historySeriesName(it) },
                                { snapshotName = it }, "history_series_menu")
                            else Text(historySeriesName(selected), fontWeight = FontWeight.Medium)
                            HistoryMetricSpec.entries.forEach { metric ->
                                val series = remember(snapshots, selected, metric) { snapshots.filter { it.name == selected && metric.matches(it.variable) }.sortedBy { it.capturedAtEpochMs } }
                                if (series.isNotEmpty()) {
                                    val ref = reference(metric)
                                    HistoryPanel {
                                        Text(stringResource(metric.label), style = MaterialTheme.typography.titleSmall)
                                        HistoryEvolutionPlot(series, ref, metric.accent(), { fmt(metric, it) },
                                            { dateFormatter.format(Instant.ofEpochMilli(it)) }, metric.tagSuffix())
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            HistoryValue(stringResource(R.string.history_predicted), fmt(metric, series.last().value), Modifier.weight(1f), metric.accent())
                                            HistoryValue(stringResource(R.string.history_reference_short), fmt(metric, ref), Modifier.weight(1f))
                                        }
                                        Text(stringResource(R.string.history_snapshot_count, series.size), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                        Text(stringResource(R.string.history_engine_snapshots), style = MaterialTheme.typography.titleMedium)
                        // Every displayed comparison uses four engines from one genuine capture for that metric.
                        val shared = remember(snapshots) { HistoryMetricSpec.entries.mapNotNull { metric ->
                            snapshots.filter { it.name.startsWith("ENGINE:") && metric.matches(it.variable) }
                                .groupBy { it.capturedAtEpochMs }.values.filter { it.map { row -> row.name }.distinct().size == 4 }
                                .maxByOrNull { it.first().capturedAtEpochMs }?.distinctBy { it.name }?.let { metric to it }
                        } }
                        if (shared.isEmpty()) HistoryEmpty(R.string.history_no_engines) else shared.forEach { (metric, rows) ->
                            val ref = reference(metric)
                            val scale = ref?.let { r -> rows.maxOf { abs(it.value - r) } } ?: 0.0
                            HistoryPanel {
                                Text(stringResource(metric.label), style = MaterialTheme.typography.titleSmall)
                                Text(dateFormatter.format(Instant.ofEpochMilli(rows.first().capturedAtEpochMs)), style = MaterialTheme.typography.labelSmall)
                                rows.forEach { row ->
                                    val error = ref?.let { row.value - it }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(historySeriesName(row.name), Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                                        Text(fmt(metric, row.value), color = metric.accent(), style = MaterialTheme.typography.labelMedium)
                                        Spacer(Modifier.width(8.dp)); Text(signed(metric, error), style = MaterialTheme.typography.labelMedium)
                                    }
                                    HistoryErrorRail(error, scale)
                                }
                            }
                        }
                    }
                    else -> {
                        Text(stringResource(R.string.history_statistics), style = MaterialTheme.typography.titleMedium)
                        // One combined choice, not a separate lead, variable and period selector.
                        val label = stringResource(R.string.history_days, window) + " · " + stringResource(R.string.history_lead, state.lead)
                        val options = listOf(7, 30).flatMap { days -> leads.map { lead ->
                            (days to lead) to (stringResource(R.string.history_days, days) + " · " + stringResource(R.string.history_lead, lead))
                        } }
                        HistoryMenu(label, options, { (days, lead) -> window = days; if (lead != state.lead) onLead(lead) }, "history_statistics_menu")
                        Text(stringResource(R.string.history_stats_explanation), style = MaterialTheme.typography.bodySmall)
                        val stats = remember(report, window) { (if (window == 7) report?.statistics7 else report?.statistics30).orEmpty() }
                        val byModel = remember(stats) { stats.groupBy { it.model }.toSortedMap() }
                        val scales = remember(stats) { HistoryMetricSpec.entries.associateWith { metric ->
                            stats.filter { metric.matches(it.variable) }.maxOfOrNull { it.meanAbsoluteError } ?: 0.0
                        } }
                        if (byModel.isEmpty()) HistoryEmpty(R.string.history_no_pairs) else {
                            Text(stringResource(R.string.history_mae), style = MaterialTheme.typography.labelMedium)
                            Text(stringResource(R.string.history_stats_summary_hint), style = MaterialTheme.typography.bodySmall)
                            byModel.forEach { (model, rows) ->
                                val expanded = expandedModel == model
                                HistoryPanel {
                                    HistoryModelHeading(model, expanded) { expandedModel = if (expanded) null else model }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        HistoryMetricSpec.entries.forEach { metric ->
                                            val stat = rows.firstOrNull { metric.matches(it.variable) }
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text(stringResource(metric.label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                Text(fmt(metric, stat?.meanAbsoluteError, true), style = MaterialTheme.typography.labelLarge, color = metric.accent(), fontWeight = FontWeight.SemiBold)
                                                if (stat != null) {
                                                    HistoryMagnitudeRail(stat.meanAbsoluteError, scales.getValue(metric), metric.accent(), Modifier.testTag("history_mae_${model}${metric.tagSuffix()}"))
                                                    val coverage = stringResource(R.string.history_coverage, stat.count, window)
                                                    Text("${stat.count}/$window", style = MaterialTheme.typography.labelSmall,
                                                        modifier = Modifier.clearAndSetSemantics { contentDescription = coverage })
                                                    HistoryMagnitudeRail(stat.count.toDouble(), window.toDouble(), MaterialTheme.colorScheme.secondary)
                                                }
                                            }
                                        }
                                    }
                                    if (expanded) {
                                        HorizontalDivider(Modifier.testTag("history_model_bias_$model"))
                                        // Coverage already appears under each MAE above. Keep one aligned,
                                        // signed value per metric, with a shared heading instead of three labels.
                                        Text(stringResource(R.string.history_bias),
                                            modifier = Modifier.testTag("history_bias_heading_$model"),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        HistoryMetricSpec.entries.forEach { metric ->
                                            val stat = rows.firstOrNull { metric.matches(it.variable) }
                                            Row(Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                Text(stringResource(metric.label),
                                                    Modifier.weight(1f).alignByBaseline()
                                                        .testTag("history_bias_label_${model}${metric.tagSuffix()}"),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                Text(signed(metric, stat?.bias),
                                                    Modifier.weight(1f).alignByBaseline()
                                                        .testTag("history_bias_value_${model}${metric.tagSuffix()}"),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    textAlign = TextAlign.End,
                                                    color = if (stat == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        OutlinedButton(onClick = { onArchived(window) }, enabled = !loading, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.history_fetch_window, window))
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.condition_explanation_close)) } }
    )
}

private fun HistoryMetricSpec.tagSuffix(): String = if (this == HistoryMetricSpec.TEMPERATURE) "" else "_$key"

@Composable
private fun HistoryModelHeading(model: String, expanded: Boolean, onClick: () -> Unit) {
    val expansionState = stringResource(if (expanded) R.string.section_state_expanded else R.string.section_state_collapsed)
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).testTag("history_model_details_$model")
        .semantics { stateDescription = expansionState }, verticalAlignment = Alignment.CenterVertically) {
        Text(historySeriesName(model), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
        Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun historySeriesName(name: String): String = when (name) {
    "ENGINE:MULTI_CONSENSUS" -> stringResource(R.string.forecast_engine_multi_consensus)
    "ENGINE:CALIBRATION" -> stringResource(R.string.forecast_engine_calibration)
    "ENGINE:SCENARIOS" -> stringResource(R.string.forecast_engine_scenarios)
    "ENGINE:ADAPTIVE" -> stringResource(R.string.forecast_engine_adaptive)
    else -> WeatherModel.entries.firstOrNull { it.name == name }?.displayName ?: name.removePrefix("ENGINE:")
}

@Composable
private fun HistoryPanel(content: @Composable ColumnScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp), content = content)
    }
}

@Composable
private fun HistoryValue(label: String, value: String, modifier: Modifier = Modifier,
                         color: Color = MaterialTheme.colorScheme.onSurface) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, color = color, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun HistoryWeatherSummary(day: HistoricalDay?) {
    val units = LocalWeatherUnits.current
    val locale = LocalConfiguration.current.locales[0]
    val condition = WeatherCondition.fromWmoCode(day?.weatherCode)
    HistoryPanel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (condition != null) WeatherIconDecorative(condition, size = 48.dp)
            else Icon(Icons.Outlined.Info, null, modifier = Modifier.size(36.dp))
            Column(Modifier.weight(1f)) {
                Text(historySource(day?.source), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(stringResource(weatherConditionLabelRes(condition)), style = MaterialTheme.typography.titleMedium)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(stringResource(R.string.today_summary_temp_max_short), style = MaterialTheme.typography.labelSmall)
                Text(units.format(day?.tempMax, WeatherUnit.TEMPERATURE_COMPACT, 1, locale), style = MaterialTheme.typography.headlineSmall, color = temperatureMetricAccent())
                Text(stringResource(R.string.today_summary_temp_min_short), style = MaterialTheme.typography.labelSmall)
                Text(units.format(day?.tempMin, WeatherUnit.TEMPERATURE_COMPACT, 1, locale), style = MaterialTheme.typography.titleMedium, color = precipitationMetricAccent())
            }
        }
        HorizontalDivider()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryMetric(Icons.Outlined.WaterDrop, stringResource(R.string.history_rain), units.format(day?.precipitation, WeatherUnit.PRECIPITATION, 1, locale), precipitationMetricAccent(), Modifier.weight(1f))
            HistoryMetric(Icons.Filled.WbSunny, stringResource(R.string.compare_sunshine), day?.sunshineSeconds?.let { units.number(it / 3600, 1, locale) + " h" } ?: "—", MaterialTheme.colorScheme.tertiary, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryMetric(Icons.Outlined.Air, stringResource(R.string.history_wind), units.format(day?.wind, WeatherUnit.WIND_SPEED, 1, locale), windMetricAccent(), Modifier.weight(1f))
            HistoryMetric(Icons.Outlined.Air, stringResource(R.string.history_gust_short), units.format(day?.gust, WeatherUnit.WIND_SPEED, 1, locale), windMetricAccent(), Modifier.weight(1f))
        }
        if (day?.hasData == true) {
            var details by remember(day.date) { mutableStateOf(false) }
            TextButton(onClick = { details = !details }, modifier = Modifier.fillMaxWidth().testTag("history_reference_details")) {
                Text(stringResource(R.string.history_weather_details))
                Icon(if (details) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
            }
            if (details) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HistoryValue(stringResource(R.string.today_apparent_max_short), units.format(day.apparentMax, WeatherUnit.TEMPERATURE, 1, locale), Modifier.weight(1f))
                    HistoryValue(stringResource(R.string.today_apparent_min_short), units.format(day.apparentMin, WeatherUnit.TEMPERATURE, 1, locale), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HistoryValue(stringResource(R.string.metric_humidity), units.format(day.humidityPercent?.toDouble(), WeatherUnit.PERCENT, 0, locale), Modifier.weight(1f))
                    HistoryValue(stringResource(R.string.metric_pressure_short), units.format(day.pressureHpa, WeatherUnit.PRESSURE, 1, locale), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HistoryValue(stringResource(R.string.compare_cloud_cover), units.format(day.cloudCoverPercent?.toDouble(), WeatherUnit.PERCENT, 0, locale), Modifier.weight(1f))
                    HistoryValue(stringResource(R.string.metric_dew_point_short), units.format(day.dewPointC, WeatherUnit.TEMPERATURE, 1, locale), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HistoryValue(stringResource(R.string.uv_index_title), day.uvIndex?.let { units.number(it, 1, locale) } ?: "—", Modifier.weight(1f))
                    HistoryValue(stringResource(R.string.adaptation_cape_daily), day.capeMax?.let { units.number(it, 0, locale) + " J/kg" } ?: "—", Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun HistoryMetric(icon: ImageVector, label: String, value: String, accent: Color, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
        HistoryValue(label, value, Modifier.weight(1f), accent)
    }
}

@Composable
private fun HistoryEmpty(message: Int) {
    HistoryPanel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(message), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun HistoryErrorLegend() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(R.string.history_under), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
        Text("0", style = MaterialTheme.typography.labelSmall)
        Text(stringResource(R.string.history_over), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
    }

}

/** Negative/positive direction is not a good/bad score. Null has no bar or zero dot. */
@Composable
private fun HistoryErrorRail(error: Double?, scale: Double, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val negative = precipitationMetricAccent()
    val positive = temperatureMetricAccent()
    Canvas(modifier.fillMaxWidth().height(14.dp)) {
        drawRect(scheme.surfaceContainerHighest)
        val middle = size.width / 2f
        drawLine(scheme.outline, Offset(middle, 0f), Offset(middle, size.height), strokeWidth = 1.dp.toPx())
        if (error != null && error.isFinite()) {
            val width = if (scale > 0.0) (abs(error) / scale).coerceIn(0.0, 1.0).toFloat() * middle else 0f
            if (error == 0.0) drawCircle(scheme.primary, 3.dp.toPx(), Offset(middle, size.height / 2))
            else drawRect(if (error < 0) negative else positive, Offset(if (error < 0) middle - width else middle, 0f), Size(width, size.height))
        }
    }
}

@Composable
private fun HistoryMagnitudeRail(value: Double, scale: Double, color: Color, modifier: Modifier = Modifier) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(modifier.fillMaxWidth().height(8.dp)) {
        drawRect(track)
        val fraction = if (scale > 0 && value.isFinite()) (value / scale).coerceIn(0.0, 1.0).toFloat() else 0f
        drawRect(color, size = Size(size.width * fraction, size.height))
    }
}

@Composable
private fun HistoryEvolutionPlot(samples: List<HistoricalSnapshot>, reference: Double?, color: Color,
                                 format: (Double) -> String, formatDate: (Long) -> String, tagSuffix: String) {
    if (samples.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val values = samples.map { it.value } + listOfNotNull(reference)
    val min = values.min(); val max = values.max()
    val low = if (min == max) min - 0.5 else min
    val high = if (min == max) max + 0.5 else max
    val start = samples.first().capturedAtEpochMs
    val span = (samples.last().capturedAtEpochMs - start).coerceAtLeast(1L)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.padding(end = 8.dp).height(126.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(format(high), style = MaterialTheme.typography.labelSmall)
            Text(format(low), style = MaterialTheme.typography.labelSmall)
        }
        Canvas(Modifier.weight(1f).height(126.dp).testTag("history_evolution_chart$tagSuffix")) {
            val inset = 5.dp.toPx()
            val plotWidth = (size.width - 2 * inset).coerceAtLeast(1f)
            fun y(value: Double) = size.height - inset - ((value - low) / (high - low)).toFloat() * (size.height - 2 * inset)
            fun point(row: HistoricalSnapshot) = Offset(if (samples.size == 1) size.width / 2f else inset + (row.capturedAtEpochMs - start).toFloat() / span.toFloat() * plotWidth, y(row.value))
            for (i in 0..4) {
                val yy = inset + i * (size.height - 2 * inset) / 4
                drawLine(scheme.outlineVariant, Offset(inset, yy), Offset(size.width - inset, yy), strokeWidth = 1.dp.toPx())
            }
            reference?.let { drawLine(scheme.tertiary, Offset(inset, y(it)), Offset(size.width - inset, y(it)),
                strokeWidth = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))) }
            samples.zipWithNext().forEach { (a,b) -> drawLine(color, point(a), point(b), strokeWidth = 2.dp.toPx()) }
            samples.forEach { drawCircle(color, radius = 3.dp.toPx(), center = point(it)) }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatDate(start), style = MaterialTheme.typography.labelSmall)
        if (samples.size > 1) Text(formatDate(samples.last().capturedAtEpochMs), style = MaterialTheme.typography.labelSmall)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("━ ${stringResource(R.string.history_predicted)}", color = color, style = MaterialTheme.typography.labelSmall)
        if (reference != null) Text("┄ ${stringResource(R.string.history_reference_short)}", color = scheme.tertiary, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
internal fun PastForecastDialog(state: HistoryUiState, onDismiss: () -> Unit, timezone: String?,
                                onCompare: (() -> Unit)? = null, onRetry: (() -> Unit)? = null) {
    val date = state.selected ?: return
    val zone = com.meteocompare.app.core.util.resolveZoneOrUtc(timezone)
    val locale = LocalConfiguration.current.locales[0]
    val snapshot = state.forecasts.firstOrNull { it.point.date == date }
    val reference = state.days.firstOrNull { it.date == date.toString() && it.hasData }
    val formatter = DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT)
        .withLocale(locale).withZone(zone)
    AlertDialog(onDismissRequest = onDismiss, modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(0.94f).testTag("past_forecast_dialog"),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(R.string.history_mode_forecast), style = MaterialTheme.typography.titleLarge)
            Text(date.format(DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.FULL).withLocale(locale)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (snapshot != null) {
                    PastForecastSummary(snapshot.point)
                    HistoryPanel {
                        Text(stringResource(R.string.history_snapshot_lead, snapshot.leadDays(zone)),
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("history_snapshot_lead"))
                        Text(stringResource(R.string.history_snapshot_captured, formatter.format(Instant.ofEpochMilli(snapshot.capturedAtEpochMs))))
                        Text(stringResource(R.string.history_snapshot_fetched, formatter.format(Instant.ofEpochMilli(snapshot.fetchedAtEpochMs))))
                        Text(zone.id, style = MaterialTheme.typography.bodySmall)
                    }
                    if (reference != null) {
                        PastForecastComparison(snapshot.point, reference)
                    } else if (onCompare != null) {
                        OutlinedButton(onClick = onCompare, enabled = !state.reportLoading && (!state.comparisonAttempted || state.comparisonFailed), modifier = Modifier.fillMaxWidth().testTag("history_compare_cached")) {
                            Text(stringResource(R.string.history_compare_cached))
                        }
                        if (state.reportLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else if (state.comparisonAttempted) Text(stringResource(if (state.comparisonFailed) R.string.history_compare_error else R.string.history_compare_missing),
                            style = MaterialTheme.typography.bodySmall)
                    }
                } else if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (state.failed) {
                    Text(stringResource(R.string.history_snapshot_read_error), color = MaterialTheme.colorScheme.error)
                    if (onRetry != null) TextButton(onClick = onRetry) { Text(stringResource(R.string.history_load)) }
                } else Text(stringResource(R.string.history_snapshot_missing))
                Text(stringResource(R.string.history_forecast_hint), style = MaterialTheme.typography.bodySmall)
            }
        }, confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.condition_explanation_close)) } })
}

@Composable
private fun PastForecastSummary(point: SimplifiedTimelinePoint) {
    val units = LocalWeatherUnits.current
    val locale = LocalConfiguration.current.locales[0]
    fun fmt(value: Double?, unit: WeatherUnit, range: TimelineRangeMetric? = null): String {
        val main = units.format(value, unit, 1, locale)
        return if (value != null && range != null) timelineMetricRange(point, range, units, locale)?.let { "$main $it" } ?: main else main
    }
    HistoryPanel {
        Row(Modifier.fillMaxWidth().testTag("history_saved_summary"), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            point.condition?.let { WeatherIconDecorative(it, size = 40.dp) }
            Text(stringResource(weatherConditionLabelRes(point.condition)), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        }
        if (point.dayCondition != null || point.nightCondition != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HistoryValue(stringResource(R.string.condition_period_day), stringResource(weatherConditionLabelRes(point.dayCondition)), Modifier.weight(1f))
                HistoryValue(stringResource(R.string.condition_period_night), stringResource(weatherConditionLabelRes(point.nightCondition)), Modifier.weight(1f))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryValue(stringResource(R.string.today_summary_temp_max_short), fmt(point.tempMaxC, WeatherUnit.TEMPERATURE, TimelineRangeMetric.HIGH_TEMPERATURE), Modifier.weight(1f))
            HistoryValue(stringResource(R.string.today_summary_temp_min_short), fmt(point.tempMinC, WeatherUnit.TEMPERATURE, TimelineRangeMetric.LOW_TEMPERATURE), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryValue(stringResource(R.string.compare_rain_probability), point.displayPrecipitationLabel ?: "—", Modifier.weight(1f))
            HistoryValue(stringResource(R.string.history_rain), fmt(point.precipitationMm, WeatherUnit.PRECIPITATION, TimelineRangeMetric.RAIN_AMOUNT), Modifier.weight(1f))
        }
        point.precipitationConditionalMm?.takeIf { it.isFinite() && it != point.precipitationMm }?.let {
            Text(stringResource(R.string.timeline_precip_amount_if_rain, units.value(it, WeatherUnit.PRECIPITATION, 1, locale), units.precipitationUnit),
                style = MaterialTheme.typography.bodySmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryValue(stringResource(R.string.history_wind), fmt(point.windKmh, WeatherUnit.WIND_SPEED, TimelineRangeMetric.WIND), Modifier.weight(1f))
            HistoryValue(stringResource(R.string.history_gust_short), fmt(point.displayWindGustKmh, WeatherUnit.WIND_SPEED, TimelineRangeMetric.WIND_GUST), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryValue(stringResource(R.string.history_consensus_score), units.format(point.consensusPercent?.toDouble(), WeatherUnit.PERCENT, 0, locale), Modifier.weight(1f))
            HistoryValue(stringResource(R.string.compare_cloud_cover), units.format(point.cloudCoverPercent?.toDouble(), WeatherUnit.PERCENT, 0, locale), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryValue(stringResource(R.string.today_apparent_max_short), fmt(point.apparentMaxC, WeatherUnit.TEMPERATURE), Modifier.weight(1f))
            HistoryValue(stringResource(R.string.today_apparent_min_short), fmt(point.apparentMinC, WeatherUnit.TEMPERATURE), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryValue(stringResource(R.string.metric_humidity), units.format(point.humidityPercent?.toDouble(), WeatherUnit.PERCENT, 0, locale), Modifier.weight(1f))
            HistoryValue(stringResource(R.string.metric_pressure_short), fmt(point.pressureHpa, WeatherUnit.PRESSURE), Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoryValue(stringResource(R.string.metric_dew_point_short), fmt(point.dewPointC, WeatherUnit.TEMPERATURE), Modifier.weight(1f))
            HistoryValue(stringResource(R.string.uv_index_title), point.uvIndex?.let { units.number(it, 1, locale) } ?: "—", Modifier.weight(1f))
        }
    }
}

@Composable
private fun PastForecastComparison(point: SimplifiedTimelinePoint, reference: HistoricalDay) {
    val units = LocalWeatherUnits.current
    val locale = LocalConfiguration.current.locales[0]
    HistoryPanel {
        Text(stringResource(R.string.history_compare_cached), Modifier.testTag("history_cached_comparison"), fontWeight = FontWeight.SemiBold)
        Text(historySource(reference.source), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.history_reference_explanation), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.history_compare_delta), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Spacer(Modifier.weight(1.2f))
            Text(stringResource(R.string.history_predicted), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
            Text(stringResource(R.string.history_reference_short), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall)
            Text("Δ", Modifier.weight(0.8f), style = MaterialTheme.typography.labelSmall)
        }
        @Composable fun Metric(label: Int, predicted: Double?, observed: Double?, unit: WeatherUnit) {
            val delta = if (reference.source != HistoricalSource.RECENT_MODEL_ESTIMATE && predicted != null && observed != null) predicted - observed else null
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(label), Modifier.weight(1.2f), style = MaterialTheme.typography.labelSmall)
                Text(units.format(predicted, unit, 1, locale), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                Text(units.format(observed, unit, 1, locale), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                Text(units.signedDelta(delta, unit, 1, locale), Modifier.weight(0.8f), style = MaterialTheme.typography.bodySmall)
            }
        }
        Metric(R.string.today_summary_temp_max_short, point.tempMaxC, reference.tempMax, WeatherUnit.TEMPERATURE)
        Metric(R.string.today_summary_temp_min_short, point.tempMinC, reference.tempMin, WeatherUnit.TEMPERATURE)
        Metric(R.string.history_rain, point.precipitationMm, reference.precipitation, WeatherUnit.PRECIPITATION)
        Metric(R.string.history_wind, point.windKmh, reference.wind, WeatherUnit.WIND_SPEED)
        Metric(R.string.history_gust_short, point.displayWindGustKmh, reference.gust, WeatherUnit.WIND_SPEED)
    }
}
