package com.meteocompare.app.ui.citydetail

import com.meteocompare.app.core.util.windCardinal

import com.meteocompare.app.core.locale.LocalClockFormatPreference
import com.meteocompare.app.core.locale.WeatherTimeFormat

import com.meteocompare.app.ui.components.UvIndexCompact
import com.meteocompare.app.ui.components.formatSunshineDuration
import com.meteocompare.app.ui.components.localizedSunshineDurationFormats
import com.meteocompare.app.ui.components.HumidityMetricIcon
import com.meteocompare.app.ui.components.DewPointMetricIcon

import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.core.units.LocalWeatherUnits

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Switch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import com.meteocompare.app.core.units.weatherStringResource as stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.meteocompare.app.R
import com.meteocompare.app.ui.components.CollapsibleSectionHeader
import com.meteocompare.app.ui.components.WeatherIconDecorative
import com.meteocompare.app.domain.model.HistoricalDay
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.ui.components.ConditionStatusIcon
import com.meteocompare.app.ui.components.blendedHeatmapColor
import com.meteocompare.app.ui.components.semanticTint
import com.meteocompare.app.ui.components.temperatureHeatmapColor
import com.meteocompare.app.ui.theme.confidenceColor
import com.meteocompare.app.ui.theme.precipitationMetricAccent
import com.meteocompare.app.ui.theme.windMetricAccent
import com.meteocompare.app.domain.util.DailyThermalAnomalies
import com.meteocompare.app.domain.model.DayNormals
import java.time.LocalDate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

/**
 * Vue chronologique légère placée avant les tableaux détaillés.
 *
 * Les valeurs principales sont des médianes multi-modèles. Les plages et le
 * indicateur de convergence rendent la dispersion visible sans remplacer les tableaux.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SimplifiedTimelineCard(
    points: List<SimplifiedTimelinePoint>,
    mode: DisplayMode,
    timezone: String?,
    modifier: Modifier = Modifier,
    events: List<ForecastEvent> = emptyList(),
    focusPoint: SimplifiedTimelinePoint? = null,
    focusRequestId: Int = 0,
    range: TimelineRange = TimelineRange.defaultFor(mode),
    onRangeChange: ((TimelineRange) -> Unit)? = null,
    availableRanges: Set<TimelineRange> = setOf(range),
    layout: TimelineLayout = TimelineLayout.COLUMNS,
    onLayoutChange: ((TimelineLayout) -> Unit)? = null,
    showDailyRanges: Boolean = false,
    onShowDailyRangesChange: ((Boolean) -> Unit)? = null,
    now: Instant = Instant.now(),
    expanded: Boolean = true,
    thermalAnomalies: Map<LocalDate, DailyThermalAnomalies> = emptyMap(),
    thermalRanges: Map<LocalDate, DailyThermalRanges> = emptyMap(),
    onExpandedChange: (Boolean) -> Unit = {},
    history: TimelineHistory? = null,
    historyNormals: Map<Int, DayNormals>? = null
) {
    if (points.isEmpty()) return

    val locale = LocalConfiguration.current.locales[0]
    val zone = remember(timezone) { resolveCityZone(timezone) }
    val today = remember(timezone, now) { cityLocalDate(timezone, now) }
    val currentHour = remember(timezone, now) { computeHourlyHorizon(timezone, now).first }
    val clockPreference = LocalClockFormatPreference.current
    val hourFormatter = remember(locale, clockPreference) { WeatherTimeFormat.hourPadded(locale, clockPreference) }
    val dayFormatter = remember(locale) { DateTimeFormatter.ofPattern("EEE d", locale) }
    val precipitationAccent = precipitationMetricAccent()
    val windAccent = windMetricAccent()
    val eventSlots = remember(points, events, layout) {
        if (layout == TimelineLayout.COLUMNS) assignTimelineEvents(points, events) else emptyList()
    }
    val pastDates = if (mode == DisplayMode.DAILY) history?.dates.orEmpty() else emptyList()
    val historyByDate = remember(history?.days) { history?.days.orEmpty().associateBy { it.date } }
    val pastForecastMode = history?.mode == HistoryMode.PAST_FORECASTS
    val archiveByDate = remember(history?.forecasts) { history?.forecasts.orEmpty().associateBy { it.point.date } }
    val pastPoints = remember(pastDates, historyByDate, archiveByDate, pastForecastMode, zone) {
        pastDates.map { date ->
            if (pastForecastMode) archiveByDate[date]?.displayPoint(zone) ?: SimplifiedTimelinePoint(date = date)
            else historicalTimelinePoint(date, historyByDate[date.toString()])
        }
    }
    val displayPoints = remember(pastPoints, points) { pastPoints + points }
    val displayThermalAnomalies = remember(thermalAnomalies, pastPoints, historyNormals, archiveByDate, pastForecastMode) {
        val past = if (pastForecastMode) pastDates.mapNotNull { date -> archiveByDate[date]?.anomalies?.let { date to it } }.toMap()
            else historicalTimelineThermalAnomalies(pastPoints, historyNormals)
        past + thermalAnomalies
    }
    val displayThermalRanges = remember(thermalRanges, pastDates, archiveByDate, pastForecastMode) {
        val past = if (pastForecastMode) pastDates.mapNotNull { date -> archiveByDate[date]?.ranges?.let { date to it } }.toMap() else emptyMap()
        past + thermalRanges
    }
    val showRainPeak = remember(displayPoints) { displayPoints.any { it.precipitationPeak != null || it.historicalPrecipitationPeakMm != null } }
    val showCape = remember(displayPoints) { displayPoints.any { it.convectivePotential != null || it.historicalCapeMax != null } }
    val showThermal = remember(displayPoints, mode, displayThermalAnomalies) {
        mode == DisplayMode.DAILY && displayPoints.any { it.date?.let(displayThermalAnomalies::get) != null }
    }
    val listState = if (history == null) rememberLazyListState() else key(pastDates.size) { rememberLazyListState(initialFirstVisibleItemIndex = pastDates.size) }
    val historyScrollScope = rememberCoroutineScope()
    val reserveDailyUv = pastDates.isNotEmpty() && displayPoints.any { it.uvIndex != null }
    LaunchedEffect(listState, pastDates, expanded, layout) {
        if (!expanded || pastDates.isEmpty() || layout != TimelineLayout.COLUMNS) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.any { it.index < pastDates.size } }
            .distinctUntilChanged().collect { visible -> if (visible) history?.onVisible?.invoke() else history?.onHidden?.invoke() }
    }
    val snapFlingBehavior = rememberSnapFlingBehavior(listState)
    val density = LocalDensity.current
    val thermalWidth = if (showThermal) rememberTimelineThermalReadingWidth(
        displayPoints, displayThermalAnomalies, displayThermalRanges, LocalWeatherUnits.current, showDailyRanges,
        alignWithColumnMetrics = layout == TimelineLayout.COLUMNS
    ) else 0.dp
    val columnWidth = timelineColumnWidth(mode, showDailyRanges, showThermal, density.fontScale, thermalWidth)
    val chronoWidth = chronoPointWidth(mode, showDailyRanges, showThermal, density.fontScale, thermalWidth)
    val chronoPastOffset = with(density) { (chronoWidth * pastDates.size.toFloat()).roundToPx() }
    val chronoScrollState = if (pastDates.isEmpty()) rememberScrollState() else key(pastDates.size) {
        rememberScrollState(initial = chronoPastOffset)
    }
    // Width can change when archived ranges arrive. Preserve the logical day instead
    // of recreating the scroll state at Today and cancelling the history load.
    var previousChronoOffset by remember(chronoScrollState) { mutableStateOf(chronoPastOffset) }
    LaunchedEffect(chronoScrollState, chronoPastOffset, layout) {
        if (layout == TimelineLayout.CHRONO && previousChronoOffset > 0 && chronoPastOffset > 0 && previousChronoOffset != chronoPastOffset) {
            val target = (chronoScrollState.value.toDouble() * chronoPastOffset / previousChronoOffset).toInt()
            chronoScrollState.scrollTo(target.coerceAtLeast(0))
        }
        previousChronoOffset = chronoPastOffset
    }
    val chronoPoints = if (layout == TimelineLayout.CHRONO) displayPoints else points
    LaunchedEffect(chronoScrollState, chronoPastOffset, expanded, layout) {
        if (!expanded || chronoPastOffset == 0 || layout != TimelineLayout.CHRONO) return@LaunchedEffect
        snapshotFlow { chronoScrollState.maxValue != Int.MAX_VALUE && chronoScrollState.value < chronoPastOffset }
            .distinctUntilChanged().collect { visible -> if (visible) history?.onVisible?.invoke() else history?.onHidden?.invoke() }
    }
    var highlightedKey by remember { mutableStateOf<String?>(null) }
    var showConvergenceInfo by remember { mutableStateOf(false) }

    LaunchedEffect(focusRequestId, focusPoint, points, layout, mode, showDailyRanges, expanded, showThermal, density.fontScale, chronoWidth, pastDates.size) {
        if (!expanded || focusRequestId <= 0 || focusPoint == null) return@LaunchedEffect
        val index = nearestTimelineDisplayIndex(points, focusPoint)
        if (index < 0) return@LaunchedEffect
        val key = timelinePointKey(points[index])
        when (layout) {
            TimelineLayout.COLUMNS -> listState.animateScrollToItem(index + pastDates.size)
            TimelineLayout.CHRONO -> {
                val target = with(density) {
                    chronoFocusScrollOffset(
                        index = index + pastDates.size,
                        pointWidthPx = chronoWidth.roundToPx()
                    )
                }
                chronoScrollState.animateScrollTo(target)
            }
        }
        highlightedKey = key
        delay(FOCUS_HIGHLIGHT_MILLIS)
        if (highlightedKey == key) highlightedKey = null
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag(TAG_SIMPLIFIED_TIMELINE),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.55f),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(modifier = Modifier.padding(vertical = 14.dp)) {
            CollapsibleSectionHeader(
                text = stringResource(
                    if (mode == DisplayMode.HOURLY) {
                        R.string.timeline_title_hourly
                    } else {
                        R.string.timeline_title_daily
                    }
                ),
                subtitle = stringResource(
                    if (mode == DisplayMode.HOURLY) {
                        R.string.timeline_subtitle_hourly
                    } else {
                        R.string.timeline_subtitle_daily
                    }
                ),
                expanded = expanded,
                onToggle = { onExpandedChange(!expanded) }
            )

            if (expanded) {
                Spacer(Modifier.height(8.dp))

                if (
                    onLayoutChange != null ||
                    (onRangeChange != null && availableRanges.size > 1)
                ) {
                    val showModeSelector = onRangeChange != null && availableRanges.size > 1
                    val showLayoutSelector = onLayoutChange != null

                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .testTag("timeline_controls"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (showModeSelector) {
                            TimelineRangeSelector(
                                range = range,
                                availableRanges = availableRanges,
                                onRangeChange = requireNotNull(onRangeChange)
                            )
                        }

                        if (showLayoutSelector) {
                            TimelineLayoutSelector(
                                layout = layout,
                                onLayoutChange = requireNotNull(onLayoutChange)
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                }

                if (history != null && mode == DisplayMode.DAILY) {
                    HistoryDurationSelector(
                        count = history.count,
                        onCount = history.onCount,
                        onPast = if (pastDates.isEmpty()) null else {
                            {
                                if (layout == TimelineLayout.COLUMNS) {
                                    historyScrollScope.launch { listState.animateScrollToItem(0) }
                                } else {
                                    historyScrollScope.launch { chronoScrollState.animateScrollTo(0) }
                                }
                            }
                        },
                        onToday = if (pastDates.isEmpty()) null else {
                            {
                                if (layout == TimelineLayout.COLUMNS) {
                                    historyScrollScope.launch { listState.animateScrollToItem(pastDates.size) }
                                } else historyScrollScope.launch { chronoScrollState.animateScrollTo(chronoPastOffset) }
                            }
                        },
                        mode = history.mode,
                        onMode = history.onMode
                    )
                    // Match the existing 8 dp gap above the history toolbar.
                    Spacer(Modifier.height(8.dp))
                }
                when (layout) {
                    TimelineLayout.COLUMNS -> LazyRow(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().testTag("timeline_columns_view"),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(0.dp),
                        flingBehavior = snapFlingBehavior
                    ) {
                        if (history != null) itemsIndexed(pastDates, key = { _, date -> "history-$date" }) { index, date ->
                            HistoricalDayColumn(date, historyByDate[date.toString()], columnWidth,
                                ranges = showDailyRanges, showRainPeak = showRainPeak, showCape = showCape,
                                showThermal = showThermal, reserveUv = reserveDailyUv,
                                thermalAnomalies = displayThermalAnomalies[date], thermalRanges = displayThermalRanges[date],
                                forecastMode = pastForecastMode, snapshot = archiveByDate[date],
                                isFirst = index == 0, isLast = false, endsHistory = index == pastDates.lastIndex, zone = zone) { history.onDay(date) }
                        }
                        itemsIndexed(
                            items = points,
                            key = { _, point -> timelinePointKey(point) }
                        ) { index, point ->
                            val labels = timelineLabels(
                                point = point,
                                index = index,
                                points = points,
                                mode = mode,
                                zone = zone,
                                hourFormatter = hourFormatter,
                                dayFormatter = dayFormatter,
                                today = today,
                                currentHour = currentHour
                            )
                            val slotEvents = eventSlots[index]
                            val pointKey = timelinePointKey(point)
                            val focused by remember(pointKey) {
                                derivedStateOf { highlightedKey == pointKey }
                            }
                            TimelinePointColumn(
                                point = point,
                                mode = mode,
                                label = labels.timeLabel,
                                contextLabel = labels.contextLabel,
                                events = slotEvents,
                                precipitationAccent = precipitationAccent,
                                windAccent = windAccent,
                                isFirst = index == 0 && pastDates.isEmpty(),
                                isToday = if (mode == DisplayMode.DAILY) point.date == today else index == 0,
                                historyBoundary = index == 0 && pastDates.isNotEmpty(),
                                reserveUv = reserveDailyUv,
                                alignedRangeRows = pastDates.isNotEmpty() && showDailyRanges,
                                isLast = index == points.lastIndex,
                                isFocused = focused,
                                showDailyRanges = showDailyRanges,
                                zone = zone,
                                showRainPeak = showRainPeak,
                                showCape = showCape,
                                showThermal = showThermal,
                                columnWidth = columnWidth,
                                thermalAnomalies = point.date?.let(thermalAnomalies::get),
                                thermalRanges = point.date?.let(thermalRanges::get),
                                onConvergenceClick = { showConvergenceInfo = true }
                            )
                        }
                    }

                    TimelineLayout.CHRONO -> ChronoTimelineView(
                        points = chronoPoints,
                        pastCount = pastDates.size,
                        pastForecastMode = pastForecastMode,
                        onPastDayClick = history?.onDay,
                        mode = mode,
                        timezone = timezone,
                        now = now,
                        scrollState = chronoScrollState,
                        highlightedKey = highlightedKey,
                        showDailyRanges = showDailyRanges,
                        thermalAnomalies = displayThermalAnomalies,
                        thermalRanges = displayThermalRanges,
                        thermalReadingWidth = thermalWidth,
                        onConvergenceClick = { showConvergenceInfo = true }
                    )
                }

                // Keep this control immediately below either visualization and
                // never in the mode/layout selector row. Convergence information
                // is now available by tapping the score instead of taking screen space.
                if (onShowDailyRangesChange != null) {
                    TimelineDailyRangesToggle(
                        checked = showDailyRanges,
                        onCheckedChange = onShowDailyRangesChange
                    )
                }
            }
        }
    }
    if (expanded && showConvergenceInfo) {
        TimelineConvergenceInfoDialog(onDismiss = { showConvergenceInfo = false })
    }
}

/** Shared explanation for the convergence score in both chronological layouts. */
@Composable
private fun TimelineConvergenceInfoDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(TAG_TIMELINE_CONVERGENCE_INFO_DIALOG),
        icon = { Icon(Icons.Outlined.Info, contentDescription = null) },
        title = { Text(stringResource(R.string.timeline_convergence_info_title)) },
        text = { Text(stringResource(R.string.timeline_disagreement_hint)) },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag(TAG_TIMELINE_CONVERGENCE_INFO_CLOSE)
            ) { Text(stringResource(R.string.toast_dismiss)) }
        }
    )
}

/** Lightweight, card-free Material 3 toggle shared by Columns and Timeline. */
@Composable
private fun TimelineDailyRangesToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Keep the accessible Switch role and a single click target on the
        // complete label + thumb, but don't paint a background card.
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
                .testTag(TAG_TIMELINE_RANGES_TOGGLE)
                .padding(start = 2.dp, end = 2.dp, top = 1.dp, bottom = 1.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(R.string.timeline_show_ranges),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
                color = if (checked) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
            )
            // Visually ~36 x 23 dp. The parent Row owns the accessible hit area.
            Box(Modifier.width(40.dp).height(30.dp), contentAlignment = Alignment.Center) {
                Switch(
                    checked = checked,
                    onCheckedChange = null,
                    modifier = Modifier.scale(0.72f)
                )
            }
        }
    }
}

@Composable
private fun TimelineRangeSelector(
    range: TimelineRange,
    availableRanges: Set<TimelineRange>,
    onRangeChange: (TimelineRange) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val selectedShape = RoundedCornerShape(11.dp)

    Row(
        modifier = Modifier
            .clip(shape)
            .background(
                scheme.surfaceContainerLow.copy(alpha = 0.78f)
            )
            .padding(3.dp)
            .selectableGroup()
            .testTag(TAG_TIMELINE_MODE_SELECTOR),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TimelineRange.entries
            .filter { it in availableRanges }
            .forEach { option ->

                val selected = option == range

                val label = stringResource(
                    when (option) {
                        TimelineRange.HOURLY -> R.string.display_mode_hourly
                        TimelineRange.DAILY -> R.string.display_mode_daily
                    }
                )

                Box(
                    modifier = Modifier
                        .clip(selectedShape)
                        .background(
                            if (selected) {
                                scheme.primaryContainer.copy(alpha = 0.84f)
                            } else {
                                Color.Transparent
                            }
                        )
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = {
                                if (!selected) {
                                    onRangeChange(option)
                                }
                            }
                        )
                        .padding(
                            horizontal = 12.dp,
                            vertical = 6.dp
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) {
                            FontWeight.SemiBold
                        } else {
                            FontWeight.Medium
                        },
                        color = if (selected) {
                            scheme.onPrimaryContainer
                        } else {
                            scheme.onSurfaceVariant
                        },
                        maxLines = 1
                    )
                }
            }
    }
}

@Composable
private fun TimelineLayoutSelector(
    layout: TimelineLayout,
    onLayoutChange: (TimelineLayout) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val selectedShape = RoundedCornerShape(11.dp)
    val ariaLabel = stringResource(R.string.timeline_layout_aria)

    Row(
        modifier = Modifier
            .clip(shape)
            .background(scheme.surfaceContainerLow.copy(alpha = 0.78f))
            .padding(3.dp)
            .selectableGroup()
            .semantics { contentDescription = ariaLabel }
            .testTag(TAG_TIMELINE_LAYOUT_SELECTOR),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TimelineLayout.entries.forEach { option ->
            val selected = option == layout
            val label = stringResource(
                when (option) {
                    TimelineLayout.COLUMNS -> R.string.timeline_layout_columns
                    TimelineLayout.CHRONO -> R.string.timeline_layout_chrono
                }
            )
            Box(
                modifier = Modifier
                    .clip(selectedShape)
                    .background(
                        if (selected) scheme.primaryContainer.copy(alpha = 0.84f)
                        else Color.Transparent
                    )
                    .selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { if (!selected) onLayoutChange(option) }
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun TimelineEventRulerSegment(
    events: List<ForecastEvent>,
    showStartCap: Boolean,
    showEndCap: Boolean,
    dailyPhase: DailyColumnPhase? = null,
    historyBoundary: Boolean = false
) {
    val markerLabels = mutableListOf<String>()
    for (event in events.take(MAX_MARKERS_PER_SLOT)) {
        markerLabels += eventMarkerLabel(event)
    }
    val markerDescription = markerLabels.joinToString(", ")
    val colors = MaterialTheme.colorScheme
    val pastRail = colors.onSurfaceVariant.copy(alpha = 0.62f)
    val forecastRail = colors.primary.copy(alpha = 0.56f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(EVENT_RULER_HEIGHT)
            .then(if (dailyPhase == null) Modifier else Modifier.drawWithCache {
                // Draw from logical start/end so the axis also follows RTL layout.
                val center = size.width / 2f
                val y = size.height / 2f
                val start = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width
                val end = size.width - start
                val dash = if (dailyPhase == DailyColumnPhase.PAST || historyBoundary)
                    PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())) else null
                onDrawBehind {
                    fun half(edge: Float, past: Boolean) {
                        drawLine(
                            color = if (past) pastRail else forecastRail,
                            start = Offset(center, y), end = Offset(edge, y),
                            strokeWidth = 1.5.dp.toPx(), cap = StrokeCap.Round,
                            pathEffect = if (past) dash else null
                        )
                    }
                    if (!showStartCap) half(start, dailyPhase == DailyColumnPhase.PAST || historyBoundary)
                    if (!showEndCap) half(end, dailyPhase == DailyColumnPhase.PAST)
                    if (events.isEmpty()) {
                        val isToday = dailyPhase == DailyColumnPhase.TODAY
                        val isPast = dailyPhase == DailyColumnPhase.PAST
                        val radius = if (isToday) 5.dp.toPx() else 3.5.dp.toPx()
                        val position = Offset(center, y)
                        val ink = if (isPast) pastRail else colors.primary
                        // Cover the line inside the hollow marker; a surface-colored center is intentional.
                        drawCircle(colors.surface, radius, position)
                        if (!isPast) drawCircle(ink, if (isToday) 2.5.dp.toPx() else radius, position)
                        if (isPast || isToday) drawCircle(ink, radius, position, style = Stroke(1.5.dp.toPx()))
                    }
                }
            })
            .semantics {
                if (markerDescription.isNotBlank()) contentDescription = markerDescription
            }
            .testTag(TAG_TIMELINE_EVENT_RULER),
        contentAlignment = Alignment.Center
    ) {
        if (dailyPhase == null) HorizontalDivider(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (showStartCap) TIMELINE_RULER_EDGE_INSET else 0.dp,
                    end = if (showEndCap) TIMELINE_RULER_EDGE_INSET else 0.dp
                ),
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant
        )
        if (events.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.testTag(TAG_TIMELINE_EVENT_MARKER)
            ) {
                events.take(MAX_MARKERS_PER_SLOT).forEach { event ->
                    val color = eventMarkerColor(event)
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = color,
                        modifier = Modifier.size(18.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = eventMarkerIcon(event),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }
                }
            }
        } else if (dailyPhase == null) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .background(
                        MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(50)
                    )
            )
        }
    }
}

@Composable
private fun eventMarkerLabel(event: ForecastEvent): String = stringResource(
    when (event.kind) {
        ForecastEventKind.PRECIPITATION -> R.string.timeline_event_marker_precipitation
        ForecastEventKind.WIND -> R.string.timeline_event_marker_wind
        ForecastEventKind.TEMPERATURE -> R.string.timeline_event_marker_temperature
        ForecastEventKind.WEATHER_TRANSITION -> R.string.timeline_event_marker_weather
        ForecastEventKind.UNCERTAINTY -> R.string.timeline_event_marker_uncertainty
        ForecastEventKind.STABLE -> R.string.forecast_insight_title_stable_compact
    }
)

@Composable
private fun eventMarkerColor(event: ForecastEvent): Color = when (event.impact) {
    ForecastInsightLevel.ALERT -> MaterialTheme.colorScheme.error
    ForecastInsightLevel.WATCH -> MaterialTheme.colorScheme.tertiary
    ForecastInsightLevel.INFO -> MaterialTheme.colorScheme.secondary
    ForecastInsightLevel.POSITIVE -> MaterialTheme.colorScheme.primary
}

private fun eventMarkerIcon(event: ForecastEvent) = when (event.kind) {
    ForecastEventKind.PRECIPITATION -> Icons.Outlined.WaterDrop
    ForecastEventKind.WIND -> Icons.Outlined.Air
    ForecastEventKind.TEMPERATURE -> Icons.Outlined.Thermostat
    ForecastEventKind.WEATHER_TRANSITION -> Icons.Outlined.Cloud
    ForecastEventKind.UNCERTAINTY -> Icons.Outlined.WarningAmber
    ForecastEventKind.STABLE -> Icons.Outlined.CheckCircle
}

internal fun nearestTimelineDisplayIndex(
    points: List<SimplifiedTimelinePoint>,
    target: SimplifiedTimelinePoint
): Int = points.indices.minByOrNull { index -> timelineDistance(points[index], target) } ?: -1

/** Conserve une échéance de contexte avant le point ciblé dans la vue frise. */
internal fun chronoFocusScrollOffset(index: Int, pointWidthPx: Int): Int =
    (index - 1).coerceAtLeast(0) * pointWidthPx.coerceAtLeast(0)

private data class TimelineLabels(
    val timeLabel: String,
    /** Jour affiché uniquement lors d’un changement de date. */
    val contextLabel: String?
)

@Composable
private fun timelineLabels(
    point: SimplifiedTimelinePoint,
    index: Int,
    points: List<SimplifiedTimelinePoint>,
    mode: DisplayMode,
    zone: ZoneId,
    hourFormatter: DateTimeFormatter,
    dayFormatter: DateTimeFormatter,
    today: java.time.LocalDate,
    currentHour: Instant
): TimelineLabels {
    val todayLabel = stringResource(R.string.timeline_today)
    val tomorrowLabel = stringResource(R.string.timeline_tomorrow)
    val nowLabel = stringResource(R.string.timeline_now)
    val previousInstant = points.getOrNull(index - 1)?.instant
    return remember(point.instant, point.date, previousInstant, mode, zone, hourFormatter, dayFormatter,
        today, currentHour, todayLabel, tomorrowLabel, nowLabel) {
        if (mode == DisplayMode.DAILY) {
            val date = point.date
            val label = when {
                date == null -> "—"
                date == today -> todayLabel
                date == today.plusDays(1) -> tomorrowLabel
                else -> date.format(dayFormatter).replaceFirstChar { it.uppercase() }
            }
            return@remember TimelineLabels(label, null)
        }

        val zoned = point.instant?.atZone(zone)
        val currentDate = zoned?.toLocalDate()
        val previousDate = previousInstant?.atZone(zone)?.toLocalDate()
        val dayLabel = when {
            currentDate == null || currentDate == previousDate || currentDate == today -> null
            currentDate == today.plusDays(1) -> tomorrowLabel
            else -> currentDate.format(dayFormatter).replaceFirstChar { it.uppercase() }
        }
        val contextLabel = dayLabel
        val timeLabel = when {
            point.instant == currentHour -> nowLabel
            zoned != null -> zoned.format(hourFormatter)
            else -> "—"
        }
        TimelineLabels(timeLabel, contextLabel)
    }
}

/** Display-only adapter: no fabricated probability, day/night split or model agreement. */
internal fun historicalTimelinePoint(date: LocalDate, day: HistoricalDay?): SimplifiedTimelinePoint =
    SimplifiedTimelinePoint(date = date, tempMinC = day?.tempMin, tempMaxC = day?.tempMax,
        precipitationMm = day?.precipitation, windKmh = day?.wind, windGustKmh = day?.gust,
        estimatedSunHours = day?.sunshineSeconds?.div(3600.0), condition = WeatherCondition.fromWmoCode(day?.weatherCode),
        apparentMinC = day?.apparentMin, apparentMaxC = day?.apparentMax, cloudCoverPercent = day?.cloudCoverPercent,
        humidityPercent = day?.humidityPercent, dewPointC = day?.dewPointC, pressureHpa = day?.pressureHpa,
        windDirectionDeg = day?.windDirectionDeg, uvIndex = day?.uvIndex, historicalCapeMax = day?.capeMax,
        historicalPrecipitationPeakMm = day?.precipitationPeakMm)

@Composable
internal fun HistoricalDayColumn(date: LocalDate, day: HistoricalDay?, width: Dp,
    ranges: Boolean = false, showRainPeak: Boolean = false, showCape: Boolean = false,
    showThermal: Boolean = false, reserveUv: Boolean = false, isFirst: Boolean = true,
    isLast: Boolean = true, endsHistory: Boolean = isLast, zone: ZoneId = ZoneId.of("UTC"),
    thermalAnomalies: DailyThermalAnomalies? = null, thermalRanges: DailyThermalRanges? = null,
    forecastMode: Boolean = false, snapshot: PastForecastSnapshot? = null, onClick: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val point = remember(date, day, forecastMode, snapshot, zone) {
        if (forecastMode) snapshot?.displayPoint(zone) ?: SimplifiedTimelinePoint(date = date)
        else historicalTimelinePoint(date, day)
    }
    val label = remember(date, locale) { date.format(DateTimeFormatter.ofPattern("EEE d", locale)).replaceFirstChar { it.uppercase() } }
    TimelinePointColumn(point = point, mode = DisplayMode.DAILY, label = label,
        contextLabel = if (!forecastMode) stringResource(R.string.history_past) else
            point.pastForecastLeadDays?.let { stringResource(R.string.history_snapshot_lead_short, it) }
                ?: stringResource(R.string.history_snapshot_missing_short), events = emptyList(),
        precipitationAccent = precipitationMetricAccent(), windAccent = windMetricAccent(),
        isFirst = isFirst, isLast = isLast, isFocused = false, isToday = false,
        showDailyRanges = ranges, zone = zone, showRainPeak = showRainPeak, showCape = showCape,
        showThermal = showThermal, columnWidth = width, thermalAnomalies = thermalAnomalies, thermalRanges = thermalRanges,
        reserveUv = reserveUv, alignedRangeRows = ranges, endsHistory = endsHistory, pastForecastMode = forecastMode, onHistoricalClick = onClick)
}

private enum class DailyColumnPhase { PAST, TODAY, FORECAST }

@Composable
private fun TimelinePointColumn(
    point: SimplifiedTimelinePoint,
    mode: DisplayMode,
    label: String,
    contextLabel: String?,
    events: List<ForecastEvent>,
    precipitationAccent: Color,
    windAccent: Color,
    isFirst: Boolean,
    isLast: Boolean,
    isFocused: Boolean,
    showDailyRanges: Boolean = false,
    zone: ZoneId,
    showRainPeak: Boolean,
    showCape: Boolean,
    showThermal: Boolean,
    columnWidth: Dp,
    thermalAnomalies: DailyThermalAnomalies?,
    thermalRanges: DailyThermalRanges?,
    onConvergenceClick: (() -> Unit)? = null,
    units: WeatherUnits = LocalWeatherUnits.current,
    isToday: Boolean = isFirst,
    historyBoundary: Boolean = false,
    endsHistory: Boolean = false,
    reserveUv: Boolean = false,
    alignedRangeRows: Boolean = false,
    onHistoricalClick: (() -> Unit)? = null,
    pastForecastMode: Boolean = false
) {
    val historical = onHistoricalClick != null
    val dailyPhase = if (mode == DisplayMode.DAILY) when {
        historical -> DailyColumnPhase.PAST
        isToday -> DailyColumnPhase.TODAY
        else -> DailyColumnPhase.FORECAST
    } else null
    // Reserve the same breathing room in every daily column, including larger fonts.
    val contextTopInset = if (mode == DisplayMode.DAILY) 4.dp else 0.dp
    val contextHeight = if (dailyPhase != null) 21.dp * LocalDensity.current.fontScale.coerceAtLeast(1f) else 17.dp
    val rangeRowModifier = if (alignedRangeRows) Modifier.heightIn(min = 34.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) else Modifier
    val displayLocale = LocalConfiguration.current.locales[0]
    val rangePrefix = if (mode == DisplayMode.DAILY) "columns_daily" else "columns_hourly"
    val separatorColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    val focusColor = MaterialTheme.colorScheme.primary
    val focusShape = RoundedCornerShape(14.dp)
    val pointTag = if (historical) "history_day_${point.date}" else if (isFocused) {
        TAG_TIMELINE_POINT_FOCUSED
    } else {
        "${TAG_TIMELINE_POINT_PREFIX}${timelinePointKey(point)}"
    }
    val focusModifier = if (isFocused) {
        Modifier
            .background(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.24f),
                shape = focusShape
            )
            .border(
                width = 1.dp,
                color = focusColor.copy(alpha = 0.42f),
                shape = focusShape
            )
    } else {
        Modifier
    }

    val colors = MaterialTheme.colorScheme
    val periodModifier = when (dailyPhase) {
        DailyColumnPhase.PAST -> Modifier.background(
            colors.surfaceContainerHighest.copy(alpha = 0.66f),
            RoundedCornerShape(
                topStart = if (isFirst) 16.dp else 0.dp,
                bottomStart = if (isFirst) 16.dp else 0.dp,
                topEnd = if (endsHistory) 16.dp else 0.dp,
                bottomEnd = if (endsHistory) 16.dp else 0.dp
            )
        )
        DailyColumnPhase.TODAY -> Modifier.background(colors.primaryContainer.copy(alpha = 0.22f), RoundedCornerShape(16.dp))
        else -> Modifier
    }
    Column(
        modifier = Modifier
            .width(columnWidth)
            .then(periodModifier)
            .then(if (historical) Modifier.clickable(role = Role.Button,
                onClickLabel = stringResource(if (pastForecastMode) R.string.history_mode_forecast else R.string.history_verification), onClick = requireNotNull(onHistoricalClick)) else Modifier)
            .then(focusModifier)
            .drawBehind {
                // The daily axis and rounded period surfaces replace hard vertical rules.
                if (dailyPhase == null && !isLast) {
                    drawLine(
                        color = separatorColor,
                        start = Offset(size.width, EVENT_RULER_HEIGHT.toPx() + (36.dp + contextTopInset).toPx()),
                        end = Offset(size.width, size.height - 8.dp.toPx()),
                        strokeWidth = 1.dp.toPx()
                    )
                }
            }
            .testTag(pointTag),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.height(contextHeight + contextTopInset).padding(top = contextTopInset),
            contentAlignment = Alignment.Center
        ) {
            val periodLabel = if (dailyPhase == DailyColumnPhase.PAST || dailyPhase == null) contextLabel
                else stringResource(R.string.history_forecast)
            periodLabel?.let {
                Text(
                    text = it,
                    modifier = if (historical) Modifier
                        .background(colors.surface.copy(alpha = 0.8f), CircleShape)
                        .padding(horizontal = 8.dp)
                        .testTag("history_past_label")
                    else if (dailyPhase != null) Modifier.testTag("columns_forecast_label") else Modifier,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (dailyPhase == null) colors.tertiary else colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (dailyPhase == null) {
            // Preserve the hourly header and its existing layout exactly.
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (isToday || isFocused) FontWeight.SemiBold else FontWeight.Medium,
                color = if (isToday || isFocused) colors.primary else colors.onSurfaceVariant,
                maxLines = 1
            )
        } else Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 3.dp)
                .heightIn(min = 24.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                modifier = if (dailyPhase == DailyColumnPhase.TODAY) Modifier
                    .background(colors.primaryContainer, CircleShape)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
                    .testTag("columns_today_label") else Modifier,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (isToday || isFocused) FontWeight.SemiBold else FontWeight.Medium,
                color = if (dailyPhase == DailyColumnPhase.TODAY) colors.onPrimaryContainer
                    else if (isToday || isFocused) colors.primary else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        TimelineEventRulerSegment(
            events = events,
            showStartCap = isFirst,
            showEndCap = isLast,
            dailyPhase = dailyPhase,
            historyBoundary = historyBoundary
        )

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(modifier = Modifier.height(if (mode == DisplayMode.DAILY) 48.dp else 34.dp), contentAlignment = Alignment.Center) {
                if (historical && point.pastForecastLeadDays == null) {
                    // Historical API supplies one whole-day code, not separate day/night codes.
                    if (point.condition == null) Text("—", style = MaterialTheme.typography.labelMedium)
                    else WeatherIconDecorative(point.condition, size = 32.dp, tint = point.condition.semanticTint())
                } else if (mode == DisplayMode.DAILY) {
                    DayNightConditionIcons(
                        point.dayCondition, point.nightCondition,
                        dayDiagnostic = point.dayConditionDiagnostic,
                        nightDiagnostic = point.nightConditionDiagnostic,
                        fullDayDiagnostic = point.conditionDiagnostic
                    )
                } else {
                    ConditionStatusIcon(
                        condition = point.condition,
                        decision = point.conditionDiagnostic,
                        size = 32.dp,
                        tint = if (point.isNight == true && point.condition == com.meteocompare.app.domain.model.WeatherCondition.CLEAR)
                            Color.Unspecified else point.condition?.semanticTint() ?: Color.Unspecified,
                        isNight = point.isNight == true,
                                solarSlotPhase = point.solarSlotPhase
                    )
                }
            }
            if (reserveUv) Box(Modifier.height(18.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)), contentAlignment = Alignment.Center) {
                UvIndexCompact(point.uvIndex)
            } else UvIndexCompact(point.uvIndex)
        }

        TemperatureHeatmapBand(
            point = point,
            mode = mode,
            isFirst = isFirst || historyBoundary,
            isLast = isLast || endsHistory,
            showDailyRanges = showDailyRanges
        )
        if (mode == DisplayMode.HOURLY) {
            TimelineMetric(
                icon = Icons.Outlined.Thermostat,
                value = stringResource(R.string.apparent_temperature_short,
                    units.temp(point.apparentTemperatureC, locale = displayLocale)),
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.testTag(TAG_TIMELINE_COLUMNS_APPARENT),
                compact = showDailyRanges,
                range = if (showDailyRanges) timelineMetricRange(
                    point, TimelineRangeMetric.HOURLY_APPARENT_TEMPERATURE, units, displayLocale
                ) else null,
                rangeTag = "columns_hourly_apparent_range",
                iconTag = "columns_hourly_apparent_icon",
                valueTag = "columns_hourly_apparent_value"
            )
        } else {
            Box(
                modifier = Modifier.fillMaxWidth().height(
                    if (showDailyRanges) 64.dp * LocalDensity.current.fontScale.coerceAtLeast(1f) else 34.dp
                ).then(if (showDailyRanges) Modifier else Modifier.padding(horizontal = 4.dp))
                    .testTag(TAG_TIMELINE_COLUMNS_APPARENT),
                contentAlignment = Alignment.Center
            ) {
                if (showDailyRanges) {
                    // Use the same icon rail as TimelineMetric without moving the readings.
                    Icon(
                        Icons.Outlined.Thermostat, contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.align(Alignment.CenterStart).padding(start = 7.dp)
                            .size(12.dp).testTag("columns_daily_apparent_icon")
                    )
                    DailyApparentRangeLabels(
                        point, units, displayLocale, "columns_daily",
                        modifier = Modifier.fillMaxWidth().timelineMetricReadingInset(),
                        showTitle = true, horizontalAlignment = Alignment.Start
                    )
                } else {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Thermostat, contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(12.dp).testTag("columns_daily_apparent_icon")
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            stringResource(R.string.apparent_temperature_short, dailyApparentReading(point, units)),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                }
            }
        }

        if (showThermal) {
            TimelineThermalCell(thermalAnomalies, units, "columns_daily_thermal", showDailyRanges, thermalRanges,
                alignWithColumnMetrics = true)
        }

        PrecipitationHeatIndicator(
            probability = point.displayPrecipitationPercent,
            accent = precipitationAccent
        )

        // Readings are paired with their ranges rather than inserting ten
        // additional empty rows. Every range obeys the same visibility switch.
        TimelineMetric(
            icon = Icons.Outlined.WaterDrop,
            value = point.displayPrecipitationLabel ?: "—",
            tint = precipitationAccent,
            modifier = rangeRowModifier,
            compact = showDailyRanges,
            range = if (showDailyRanges)
                timelineMetricRange(point, TimelineRangeMetric.RAIN_PROBABILITY, units, displayLocale) else null,
            rangeTag = "${rangePrefix}_rain_probability_range",
            iconTag = "${rangePrefix}_rain_probability_icon",
            valueTag = "${rangePrefix}_rain_probability_value"
        )
        TimelineSupportingText(
            text = timelinePrecipitationAmountLabel(point),
            modifier = rangeRowModifier,
            compact = showDailyRanges,
            range = if (showDailyRanges)
                timelineMetricRange(point, TimelineRangeMetric.RAIN_AMOUNT, units, displayLocale) else null,
            rangeTag = "${rangePrefix}_rain_amount_range"
        )
        if (showRainPeak) TimelineAdaptationCell(point, mode, AdaptationMetric.RAIN_PEAK,
            showDailyRanges, zone,
            modifier = Modifier.height(adaptationColumnHeight(showDailyRanges, LocalDensity.current.fontScale)), units = units)
        TimelineMetric(
            icon = Icons.Outlined.Cloud,
            value = point.cloudCoverPercent?.let { "$it%" } ?: "—",
            tint = MaterialTheme.colorScheme.secondary,
            modifier = rangeRowModifier,
            compact = showDailyRanges,
            range = if (showDailyRanges)
                timelineMetricRange(point, TimelineRangeMetric.CLOUD_COVER, units, displayLocale) else null,
            rangeTag = "${rangePrefix}_cloud_range",
            iconTag = "${rangePrefix}_cloud_icon",
            valueTag = "${rangePrefix}_cloud_value"
        )
        if (showCape) TimelineAdaptationCell(point, mode, AdaptationMetric.CAPE,
            showDailyRanges, zone,
            modifier = Modifier.height(adaptationColumnHeight(showDailyRanges, LocalDensity.current.fontScale)), units = units)
        SunshineDetailsTrigger(point, formatSunshineDuration(
            point.estimatedSunHours, hourly = point.instant != null, units, LocalConfiguration.current.locales[0], localizedSunshineDurationFormats()
        )) { detailsModifier, value, label ->
            TimelineMetric(
                icon = Icons.Filled.WbSunny,
                value = value,
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = rangeRowModifier.then(detailsModifier),
                compact = showDailyRanges,
                semanticLabel = label
            )
        }
        TimelineMetric(
            icon = HumidityMetricIcon,
            value = point.humidityPercent?.let { "$it%" } ?: "—",
            tint = MaterialTheme.colorScheme.secondary,
            semanticLabel = stringResource(R.string.metric_humidity),
            modifier = rangeRowModifier,
            compact = showDailyRanges,
            range = if (showDailyRanges)
                timelineMetricRange(point, TimelineRangeMetric.HUMIDITY, units, displayLocale) else null,
            rangeTag = "${rangePrefix}_humidity_range"
        )
        TimelineMetric(
            icon = DewPointMetricIcon,
            value = point.dewPointC?.let { units.temp(it) } ?: "—",
            tint = MaterialTheme.colorScheme.tertiary,
            semanticLabel = stringResource(R.string.metric_dew_point),
            modifier = rangeRowModifier,
            compact = showDailyRanges,
            range = if (showDailyRanges)
                timelineMetricRange(point, TimelineRangeMetric.DEW_POINT, units, displayLocale) else null,
            rangeTag = "${rangePrefix}_dew_point_range"
        )
        TimelineMetric(
            icon = Icons.Outlined.Speed,
            value = point.pressureHpa?.let {
                units.format(it, WeatherUnit.PRESSURE, if (units.pressureInInHg) 2 else 0)
            } ?: "—",
            tint = MaterialTheme.colorScheme.tertiary,
            modifier = rangeRowModifier,
            compact = showDailyRanges,
            range = if (showDailyRanges)
                timelineMetricRange(point, TimelineRangeMetric.PRESSURE, units, displayLocale) else null,
            rangeTag = "${rangePrefix}_pressure_range"
        )
        TimelineMetric(
            icon = Icons.Outlined.Air,
            value = point.windKmh?.let { speed ->
                val formatted = units.speed(speed)
                windCardinal(point.windDirectionDeg, displayLocale)?.let { "$formatted · $it" } ?: formatted
            } ?: "—",
            tint = windAccent,
            modifier = rangeRowModifier,
            compact = showDailyRanges,
            range = if (showDailyRanges)
                timelineMetricRange(point, TimelineRangeMetric.WIND, units, displayLocale) else null,
            rangeTag = "${rangePrefix}_wind_range"
        )
        TimelineSupportingText(
            text = point.displayWindGustKmh?.let { stringResource(R.string.timeline_wind_gust, it) } ?: "—",
            modifier = rangeRowModifier,
            compact = showDailyRanges,
            range = if (showDailyRanges)
                timelineMetricRange(point, TimelineRangeMetric.WIND_GUST, units, displayLocale) else null,
            rangeTag = "${rangePrefix}_gust_range"
        )

        Spacer(Modifier.height(6.dp))
        if (historical && point.pastForecastLeadDays == null) {
            Box(Modifier.height(26.dp), contentAlignment = Alignment.Center) {
                Row(
                    modifier = Modifier.background(colors.surface.copy(alpha = 0.8f), CircleShape)
                        .padding(horizontal = 7.dp, vertical = 3.dp).testTag("history_review_pill"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Outlined.Info, contentDescription = null,
                        tint = colors.onSurfaceVariant, modifier = Modifier.size(13.dp))
                    Text(stringResource(if (pastForecastMode) R.string.history_snapshot_missing_short else R.string.history_review_short), style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else TimelineConsensus(point, onConvergenceClick)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun TemperatureHeatmapBand(
    point: SimplifiedTimelinePoint,
    mode: DisplayMode,
    isFirst: Boolean,
    isLast: Boolean,
    showDailyRanges: Boolean = false,
    units: WeatherUnits = LocalWeatherUnits.current
) {
    val displayLocale = LocalConfiguration.current.locales[0]
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val noData = MaterialTheme.colorScheme.surfaceVariant
    val heatStrength = 0.54f

    val rawTopColor: Color
    val rawBottomColor: Color
    val representative: Color
    when (mode) {
        DisplayMode.HOURLY -> {
            val temp = point.temperatureC
            val raw = temp?.let(::temperatureHeatmapColor) ?: noData
            rawTopColor = raw
            rawBottomColor = raw
            representative = blendedHeatmapColor(surface, raw, heatStrength)
        }
        DisplayMode.DAILY -> {
            val high = point.tempMaxC
            val low = point.tempMinC
            val top = high?.let(::temperatureHeatmapColor)
                ?: low?.let(::temperatureHeatmapColor)
                ?: noData
            val bottom = low?.let(::temperatureHeatmapColor)
                ?: high?.let(::temperatureHeatmapColor)
                ?: noData
            rawTopColor = top
            rawBottomColor = bottom
            val midpointTemp = when {
                high != null && low != null -> (high + low) / 2.0
                high != null -> high
                low != null -> low
                else -> null
            }
            representative = midpointTemp?.let {
                blendedHeatmapColor(surface, temperatureHeatmapColor(it), heatStrength)
            } ?: noData
        }
    }

    val topColor = blendedHeatmapColor(surface, rawTopColor, heatStrength)
    val bottomColor = blendedHeatmapColor(surface, rawBottomColor, heatStrength)
    val contentColor = if (representative.luminance() > 0.54f) {
        Color.Black.copy(alpha = 0.82f)
    } else {
        Color.White.copy(alpha = 0.94f)
    }
    val shape = RoundedCornerShape(
        topStart = if (isFirst) 12.dp else 0.dp,
        topEnd = if (isLast) 12.dp else 0.dp,
        bottomEnd = if (isLast) 12.dp else 0.dp,
        bottomStart = if (isFirst) 12.dp else 0.dp
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (mode == DisplayMode.DAILY) 58.dp else
                46.dp * if (showDailyRanges) LocalDensity.current.fontScale.coerceAtLeast(1f) else 1f)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(topColor, bottomColor)))
            .testTag(TAG_TIMELINE_HEATMAP_BAND),
        contentAlignment = Alignment.Center
    ) {
        when (mode) {
            DisplayMode.HOURLY -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = units.temp(point.temperatureC, locale = displayLocale),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentColor,
                        maxLines = 1
                    )
                    (if (showDailyRanges) timelineMetricRange(point, TimelineRangeMetric.HOURLY_TEMPERATURE, units, displayLocale)
                    else null)?.let { range ->
                        Text(
                            text = range,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentColor.copy(alpha = 0.82f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("columns_hourly_temperature_range")
                        )
                    }
                }
            }
            DisplayMode.DAILY -> {
                val high = units.temp(point.tempMaxC)
                val low = units.temp(point.tempMinC)
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    DailyRangeLabel(
                        value = high,
                        range = if (showDailyRanges)
                            timelineMetricRange(point, TimelineRangeMetric.HIGH_TEMPERATURE, units, displayLocale) else null,
                        rangeTag = "columns_daily_temp_max_range",
                        modifier = Modifier.fillMaxWidth(),
                        valueStyle = MaterialTheme.typography.labelLarge,
                        singleLine = showDailyRanges,
                        valueColor = contentColor,
                        rangeColor = contentColor.copy(alpha = 0.85f)
                    )
                    Spacer(Modifier.height(3.dp))
                    DailyRangeLabel(
                        value = low,
                        range = if (showDailyRanges)
                            timelineMetricRange(point, TimelineRangeMetric.LOW_TEMPERATURE, units, displayLocale) else null,
                        rangeTag = "columns_daily_temp_min_range",
                        modifier = Modifier.fillMaxWidth(),
                        valueStyle = MaterialTheme.typography.labelSmall,
                        singleLine = showDailyRanges,
                        valueColor = contentColor.copy(alpha = 0.90f),
                        rangeColor = contentColor.copy(alpha = 0.80f)
                    )
                }
            }
        }
    }
}

@Composable
private fun PrecipitationHeatIndicator(
    probability: Int?,
    accent: Color
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(16.dp),
        contentAlignment = Alignment.Center
    ) {
        val value = probability?.coerceIn(0, 100)
        if (value != null && value >= 30) {
            val fraction = ((value - 30) / 70f).coerceIn(0f, 1f)
            val dotSize = (4f + 4f * fraction).dp
            Box(
                modifier = Modifier
                    .size(dotSize)
                    .background(
                        color = accent.copy(alpha = 0.55f + 0.40f * fraction),
                        shape = CircleShape
                    )
                    .testTag(TAG_TIMELINE_PRECIP_HEAT_DOT)
            )
        }
    }
}

@Composable
private fun timelinePrecipitationAmountLabel(point: SimplifiedTimelinePoint): String {
    val conditional = point.precipitationConditionalMm
        ?.takeIf { it.isFinite() && it >= 0.05 }
    if (conditional != null) {
        return stringResource(R.string.timeline_precip_amount_if_rain, conditional)
    }
    val central = point.precipitationMm?.takeIf { it.isFinite() && it >= 0.0 }
    return if (central != null) {
        stringResource(R.string.timeline_precip_amount, central)
    } else {
        "—"
    }
}

@Composable
private fun TimelineConsensus(
    point: SimplifiedTimelinePoint,
    onConvergenceClick: (() -> Unit)? = null
) {
    val reasons = orderedDivergenceReasons(point.divergenceReasons)
    val hasDisagreement = reasons.isNotEmpty()
    val displayLevel = timelineConsensusDisplayLevel(point)
    val colorAnchor = timelineConsensusColorAnchor(displayLevel)
    val color = if (colorAnchor != null) {
        confidenceColor(colorAnchor)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val agreementLabel = when (displayLevel) {
        ModelConsensusLevel.HIGH -> stringResource(R.string.timeline_consensus_high)
        ModelConsensusLevel.MEDIUM -> stringResource(R.string.timeline_consensus_medium)
        ModelConsensusLevel.LOW -> stringResource(R.string.timeline_consensus_low)
        null -> stringResource(R.string.timeline_consensus_limited)
    }
    val reasonItems = reasons.map { reason ->
        when (reason) {
            DivergenceReason.PRECIPITATION -> Triple(
                reason,
                Icons.Outlined.WaterDrop,
                stringResource(R.string.timeline_divergence_rain)
            )
            DivergenceReason.WIND -> Triple(
                reason,
                Icons.Outlined.Air,
                stringResource(R.string.timeline_divergence_wind)
            )
            DivergenceReason.TEMPERATURE -> Triple(
                reason,
                Icons.Outlined.Thermostat,
                stringResource(R.string.timeline_divergence_temperature)
            )
            DivergenceReason.CONDITION -> Triple(
                reason,
                Icons.Outlined.Cloud,
                stringResource(R.string.timeline_divergence_condition)
            )
        }
    }
    val agreementContentDescription = point.consensusPercent?.let { percent ->
        stringResource(
            R.string.timeline_consensus_accessibility,
            agreementLabel,
            percent
        )
    } ?: agreementLabel
    val openInfoLabel = stringResource(R.string.timeline_convergence_open_info)
    val clickModifier = if (onConvergenceClick != null) {
        Modifier.clickable(role = Role.Button, onClickLabel = openInfoLabel, onClick = onConvergenceClick)
    } else Modifier
    val reasonContentDescription = if (reasonItems.isNotEmpty()) {
        stringResource(
            R.string.timeline_divergence_variables_accessibility,
            reasonItems.joinToString(", ") { it.third }
        )
    } else {
        null
    }

    Row(
        modifier = Modifier.height(26.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Row(
            modifier = Modifier
                .testTag(TAG_TIMELINE_CONSENSUS_BADGE)
                .then(clickModifier)
                .semantics { contentDescription = agreementContentDescription },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(color, CircleShape)
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = point.consensusPercent?.let { "$it%" } ?: "—",
                style = MaterialTheme.typography.labelSmall,
                color = color,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }

        if (hasDisagreement && reasonContentDescription != null) {
            Spacer(Modifier.width(5.dp))
            Row(
                modifier = Modifier
                    .testTag(TAG_TIMELINE_DIVERGENCE_REASON)
                    .then(clickModifier)
                    .semantics { contentDescription = reasonContentDescription },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(12.dp)
                )
                reasonItems.forEach { (reason, icon, _) ->
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = color,
                        modifier = Modifier
                            .size(11.dp)
                            .testTag(divergenceIconTag(reason))
                    )
                }
            }
        }
    }
}

/** Dégrade une convergence haute dès qu'une variable explicite diverge. */
internal fun timelineConsensusDisplayLevel(point: SimplifiedTimelinePoint): ModelConsensusLevel? =
    if (point.divergenceReasons.isNotEmpty() && point.consensusLevel == ModelConsensusLevel.HIGH) {
        ModelConsensusLevel.MEDIUM
    } else {
        point.consensusLevel
    }

/**
 * Valeur d'ancrage utilisée uniquement pour sélectionner la palette
 * vert / orange / rouge de [confidenceColor].
 */
internal fun timelineConsensusColorAnchor(level: ModelConsensusLevel?): Int? = when (level) {
    ModelConsensusLevel.HIGH -> 80
    ModelConsensusLevel.MEDIUM -> 50
    ModelConsensusLevel.LOW -> 0
    null -> null
}

private fun orderedDivergenceReasons(
    reasons: Set<DivergenceReason>
): List<DivergenceReason> = listOf(
    DivergenceReason.PRECIPITATION,
    DivergenceReason.WIND,
    DivergenceReason.TEMPERATURE,
    DivergenceReason.CONDITION
).filter { it in reasons }

/**
 * On the opt-in range layout every icon sits on the same left rail. The value
 * starts immediately after the icon; the range may use the remaining width or
 * wrap to a tiny second line. Rows with no range retain the same alignment.
 */
@Composable
internal fun TimelineMetric(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    value: String,
    tint: Color,
    semanticLabel: String? = null,
    range: String? = null,
    rangeTag: String = "",
    compact: Boolean = false,
    iconTag: String? = null,
    valueTag: String? = null,
    modifier: Modifier = Modifier,
    singleLineHeight: androidx.compose.ui.unit.Dp = 20.dp
) {
    val semanticModifier = if (semanticLabel != null) Modifier.semantics(mergeDescendants = true) {
        contentDescription = "$semanticLabel $value${range?.let { " $it" } ?: ""}"
    } else Modifier
    if (!compact && range == null) {
        // Preserve the established layout when ranges are off.
        Row(modifier = modifier.height(singleLineHeight).then(semanticModifier),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint,
                modifier = Modifier.size(12.dp).then(iconTag?.let { Modifier.testTag(it) } ?: Modifier))
            Spacer(Modifier.width(4.dp))
            Text(value, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.Medium, maxLines = 1,
                modifier = valueTag?.let(Modifier::testTag) ?: Modifier)
        }
        return
    }
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 19.dp)
            .padding(start = 7.dp, end = timelineMetricReadingEnd).then(semanticModifier),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Fixed narrow icon rail; labels (including wrapped spreads) start at
        // one common baseline, rather than drifting across the column.
        Box(Modifier.width(timelineMetricReadingStart - 7.dp), contentAlignment = Alignment.CenterStart) {
            Icon(icon, contentDescription = null, tint = tint,
                modifier = Modifier.size(12.dp)
                    .then(iconTag?.let { Modifier.testTag(it) } ?: Modifier))
        }
        DailyRangeLabel(
            value = value,
            valueTag = valueTag,
            range = range,
            rangeTag = rangeTag,
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.Start,
            valueStyle = MaterialTheme.typography.labelSmall,
            valueColor = MaterialTheme.colorScheme.onSurface,
            rangeColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            valueWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun TimelineSupportingText(
    text: String,
    modifier: Modifier = Modifier,
    range: String? = null,
    rangeTag: String = "",
    compact: Boolean = false
) {
    if (!compact && range == null) {
        Box(modifier = modifier.fillMaxWidth().height(18.dp).padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        return
    }
    // The inset equals the icon + the gap in TimelineMetric, so consecutive
    // figures have the same starting x position even without an icon.
    Box(
        modifier = modifier.fillMaxWidth().heightIn(min = 18.dp)
            .timelineMetricReadingInset(),
        contentAlignment = Alignment.CenterStart
    ) {
        DailyRangeLabel(
            value = text,
            range = range,
            rangeTag = rangeTag,
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.Start,
            valueStyle = MaterialTheme.typography.labelSmall,
            valueColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
            rangeColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            valueWeight = FontWeight.Normal
        )
    }
}

// Shared reading inset for iconless rows: 7 dp start padding + 15 dp icon rail.
internal val timelineMetricReadingStart = 22.dp
internal val timelineMetricReadingEnd = 5.dp
internal fun Modifier.timelineMetricReadingInset(): Modifier =
    padding(start = timelineMetricReadingStart, end = timelineMetricReadingEnd)

private fun divergenceIconTag(reason: DivergenceReason): String = when (reason) {
    DivergenceReason.PRECIPITATION -> TAG_TIMELINE_DIVERGENCE_ICON_RAIN
    DivergenceReason.WIND -> TAG_TIMELINE_DIVERGENCE_ICON_WIND
    DivergenceReason.TEMPERATURE -> "timeline_divergence_icon_temperature"
    DivergenceReason.CONDITION -> "timeline_divergence_icon_condition"
}

internal const val TAG_SIMPLIFIED_TIMELINE = "simplified_timeline"
internal const val TAG_TIMELINE_MODE_SELECTOR = "timeline_mode_selector"
internal const val TAG_TIMELINE_LAYOUT_SELECTOR = "timeline_layout_selector"
internal const val TAG_TIMELINE_RANGES_TOGGLE = "timeline_daily_ranges_toggle"
internal const val TAG_TIMELINE_EVENT_RULER = "timeline_event_ruler"
internal const val TAG_TIMELINE_EVENT_MARKER = "timeline_event_marker"
internal const val TAG_TIMELINE_POINT_FOCUSED = "timeline_point_focused"
internal const val TAG_TIMELINE_DIVERGENCE_REASON = "timeline_divergence_reason"
internal const val TAG_TIMELINE_CONSENSUS_BADGE = "timeline_consensus_badge"
internal const val TAG_TIMELINE_CONVERGENCE_INFO_DIALOG = "timeline_convergence_info_dialog"
internal const val TAG_TIMELINE_CONVERGENCE_INFO_CLOSE = "timeline_convergence_info_close"
internal const val TAG_TIMELINE_DIVERGENCE_ICON_RAIN = "timeline_divergence_icon_rain"
internal const val TAG_TIMELINE_DIVERGENCE_ICON_WIND = "timeline_divergence_icon_wind"
internal const val TAG_TIMELINE_COLUMNS_APPARENT = "timeline_columns_apparent"
internal const val TAG_TIMELINE_HEATMAP_BAND = "timeline_heatmap_band"
internal const val TAG_TIMELINE_PRECIP_HEAT_DOT = "timeline_precip_heat_dot"
private const val TAG_TIMELINE_POINT_PREFIX = "timeline_point_"
internal fun timelineColumnWidth(mode: DisplayMode, showDailyRanges: Boolean,
    showThermal: Boolean = false, fontScale: Float = 1f, thermalReadingWidth: Dp = 0.dp): Dp {
    val base = if (showDailyRanges) 136.dp else 112.dp
    return if (mode == DisplayMode.DAILY && showThermal)
        maxOf(base * fontScale.coerceAtLeast(1f), thermalReadingWidth) else base
}
private val EVENT_RULER_HEIGHT = 24.dp
private val TIMELINE_RULER_EDGE_INSET = 56.dp
private const val MAX_MARKERS_PER_SLOT = 4
private const val FOCUS_HIGHLIGHT_MILLIS = 1_800L
