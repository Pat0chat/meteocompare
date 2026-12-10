package com.meteocompare.app.ui.graphicview

import com.meteocompare.app.ui.citydetail.displayWindGustKmh
import com.meteocompare.app.ui.citydetail.displayPrecipitationLabel
import com.meteocompare.app.core.util.windCardinal
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.OfficialVigilanceStatus
import com.meteocompare.app.domain.model.officialVigilanceStatus

import com.meteocompare.app.core.locale.LocalClockFormatPreference
import com.meteocompare.app.core.locale.WeatherTimeFormat

import com.meteocompare.app.ui.components.UvIndexCompact

import com.meteocompare.app.core.charts.metricPlotValue
import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.core.units.LocalWeatherUnits

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meteocompare.app.R
import com.meteocompare.app.core.locale.forecastConditionLabelRes
import com.meteocompare.app.domain.model.VigilanceColor
import com.meteocompare.app.domain.model.VigilanceForecast
import com.meteocompare.app.domain.model.VigilancePhenomenon
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.ui.citydetail.ForecastMetric
import com.meteocompare.app.ui.citydetail.SimplifiedTimelinePoint
import com.meteocompare.app.ui.citydetail.resolveCityZone
import com.meteocompare.app.ui.components.OpenMeteoAttribution
import com.meteocompare.app.ui.components.HumidityMetricIcon
import com.meteocompare.app.ui.components.DewPointMetricIcon
import com.meteocompare.app.ui.components.ConditionStatusIcon
import com.meteocompare.app.ui.components.windArrowRotation
import com.meteocompare.app.ui.theme.precipitationMetricAccent
import com.meteocompare.app.ui.theme.temperatureMetricAccent
import com.meteocompare.app.ui.components.temperatureHeatmapColor
import com.meteocompare.app.ui.theme.windMetricAccent
import com.meteocompare.app.ui.theme.WeatherAccentTheme
import com.meteocompare.app.ui.theme.confidenceColor

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow

private val GraphicHourWidth = 40.dp
private val GraphicAxisWidth = 76.dp
// Rain and relative humidity share the plot, not the units. The narrow left axis
// stacks its pictogram and unit to prevent clipping at 76 dp total width.
private val RainAxisWidth = 50.dp
private val WeatherConditionLaneHeight = 53.dp
internal val TemperaturePlotHeight = 192.dp
internal val RainPlotHeight = 160.dp
internal val WindPlotHeight = 128.dp
internal val PressurePlotHeight = 132.dp
private val TimeAxisHeight = 70.dp
private val VigilanceLaneHeight = 116.dp
private val PlotTopPadding = 36.dp
// The stacked rain icon and unit must not cover the top rain-intensity tick.
// Keep the rain/humidity plotting area unchanged by increasing its lane height.
internal val RainPlotTopPadding = 68.dp
private val PlotBottomPadding = 18.dp

internal const val TAG_GRAPHIC_HOUR_CELL = "graphic_hour_cell"
internal const val TAG_GRAPHIC_CONDITION_ICON = "graphic_condition_icon"
internal const val TAG_GRAPHIC_UV_LANE = "graphic_uv_lane"
internal const val TAG_GRAPHIC_TEMPERATURE_PLOT = "graphic_temperature_plot"
internal const val TAG_GRAPHIC_RAIN_PLOT = "graphic_rain_plot"
internal const val TAG_GRAPHIC_WIND_PLOT = "graphic_wind_plot"
internal const val TAG_GRAPHIC_PRESSURE_PLOT = "graphic_pressure_plot"
internal const val TAG_GRAPHIC_HUMIDITY_PLOT = "graphic_humidity_plot"
internal const val TAG_GRAPHIC_DEW_POINT_PLOT = "graphic_dew_point_plot"
internal const val TAG_GRAPHIC_RAIN_AXIS_HEADER = "graphic_rain_axis_header"
internal const val TAG_GRAPHIC_RAIN_AXIS_UNIT = "graphic_rain_axis_unit"
internal const val TAG_GRAPHIC_RAIN_AXIS_TOP_TICK = "graphic_rain_axis_top_tick"
internal const val TAG_GRAPHIC_PRESSURE_TOOLTIP = "graphic_pressure_tooltip"
internal const val TAG_GRAPHIC_TEMPERATURE_TOOLTIP = "graphic_temperature_tooltip"
internal const val TAG_GRAPHIC_TEMPERATURE_TOOLTIP_VALUE = "graphic_temperature_tooltip_value"
internal const val TAG_GRAPHIC_TEMPERATURE_TOOLTIP_RANGE = "graphic_temperature_tooltip_range"
internal const val TAG_GRAPHIC_RAIN_TOOLTIP = "graphic_rain_tooltip"
internal const val TAG_GRAPHIC_RAIN_TOOLTIP_AMOUNT = "graphic_rain_tooltip_amount"
internal const val TAG_GRAPHIC_RAIN_TOOLTIP_PROBABILITY = "graphic_rain_tooltip_probability"
internal const val TAG_GRAPHIC_WIND_TOOLTIP = "graphic_wind_tooltip"
internal const val TAG_GRAPHIC_WIND_TOOLTIP_MEAN = "graphic_wind_tooltip_mean"
internal const val TAG_GRAPHIC_WIND_TOOLTIP_GUST = "graphic_wind_tooltip_gust"
internal const val TAG_GRAPHIC_WIND_TOOLTIP_DIRECTION = "graphic_wind_tooltip_direction"
internal const val TAG_GRAPHIC_WIND_DIRECTION_ARROW = "graphic_wind_direction_arrow"
internal const val TAG_GRAPHIC_AXIS_ICON = "graphic_axis_icon"
internal const val TAG_GRAPHIC_CHART_PANEL = "graphic_chart_panel"
internal const val TAG_GRAPHIC_SELECTION_HEADER = "graphic_selection_header"
internal const val TAG_GRAPHIC_RAIN_SELECTION_CONVERGENCE = "graphic_rain_selection_convergence"
internal const val TAG_GRAPHIC_LEGEND_SYMBOL = "graphic_legend_symbol"
internal const val TAG_GRAPHIC_DAY_HEADER = "graphic_day_header"
internal const val TAG_GRAPHIC_TIME_AXIS_TOP = "graphic_time_axis_top"
internal const val TAG_GRAPHIC_TIME_AXIS_BOTTOM = "graphic_time_axis_bottom"
internal const val TAG_GRAPHIC_DAY_ROW = "graphic_day_row"
internal const val TAG_GRAPHIC_HOUR_ROW = "graphic_hour_row"

internal const val GRAPHIC_TEMPERATURE_HEAT_ALPHA = 0.20f
internal const val GRAPHIC_RAIN_HEAT_ALPHA = 0.22f
internal const val GRAPHIC_WIND_HEAT_ALPHA = 0.18f

internal data class GraphicViewportRange(val first: Int, val last: Int) {
    val indices: IntRange
        get() = if (last < first) IntRange.EMPTY else first..last
}

/**
 * Fenêtre réellement utile de la timeline. Deux créneaux de marge sont gardés
 * de chaque côté pour que les segments de courbe entrent/sortent du viewport
 * sans popping pendant le scroll.
 */
internal fun graphicViewportRange(
    scrollPx: Int,
    viewportWidthPx: Int,
    slotWidthPx: Float,
    pointCount: Int,
    overscan: Int = 2
): GraphicViewportRange {
    if (pointCount <= 0 || slotWidthPx <= 0f) return GraphicViewportRange(0, -1)
    if (viewportWidthPx <= 0) return GraphicViewportRange(0, minOf(pointCount - 1, overscan * 2 + 8))
    val firstVisible = floor(scrollPx.coerceAtLeast(0) / slotWidthPx).toInt()
    val lastVisible = ceil((scrollPx.coerceAtLeast(0) + viewportWidthPx) / slotWidthPx).toInt()
    return GraphicViewportRange(
        first = (firstVisible - overscan).coerceIn(0, pointCount - 1),
        last = (lastVisible + overscan).coerceIn(0, pointCount - 1)
    )
}

/**
 * Séries prêtes à dessiner pour la Chart View.
 *
 * Elles sont construites une seule fois lorsque les prévisions changent afin
 * d'éviter les `map { ... }`, conversions de fuseau et extractions de consensus
 * à chaque frame de dessin des trois graphes.
 */
internal data class GraphicRenderData(
    val daylight: List<Boolean>,
    val hours: List<Int?>,
    val temperatures: List<Double?>,
    val apparentTemperatures: List<Double?>,
    val temperatureMins: List<Double?>,
    val temperatureMaxs: List<Double?>,
    val rainAmounts: List<Double?>,
    val rainProbabilities: List<Int?>,
    val winds: List<Double?>,
    val gusts: List<Double?>,
    val pressures: List<Double?>,
    val humidities: List<Double?>,
    val dewPoints: List<Double?>,
    val directions: List<Int?>,
    val conditions: List<WeatherCondition>,
    val temperatureAgreement: List<Int?>,
    val precipitationAgreement: List<Int?>,
    val windAgreement: List<Int?>
)

internal fun buildGraphicRenderData(
    points: List<SimplifiedTimelinePoint>,
    solarByDate: Map<LocalDate, GraphicSolarWindow>,
    zone: ZoneId
): GraphicRenderData = GraphicRenderData(
    daylight = daylightFlags(points, solarByDate, zone),
    hours = points.map { point -> point.instant?.atZone(zone)?.hour },
    temperatures = points.map { metricPlotValue(it.temperatureC) },
    apparentTemperatures = points.map { metricPlotValue(it.apparentTemperatureC) },
    temperatureMins = points.map { metricPlotValue(it.temperatureMinAcrossModels) },
    temperatureMaxs = points.map { metricPlotValue(it.temperatureMaxAcrossModels) },
    rainAmounts = points.map { metricPlotValue(rainAmount(it)) },
    rainProbabilities = points.map(SimplifiedTimelinePoint::precipitationPercent),
    winds = points.map { metricPlotValue(it.windKmh) },
    gusts = points.map { metricPlotValue(it.displayWindGustKmh) },
    pressures = points.map { metricPlotValue(it.pressureHpa) },
    humidities = points.map { it.humidityPercent?.toDouble() },
    dewPoints = points.map { metricPlotValue(it.dewPointC) },
    directions = points.map(SimplifiedTimelinePoint::windDirectionDeg),
    conditions = points.map { it.condition ?: WeatherCondition.UNKNOWN },
    temperatureAgreement = points.map { it.consensusFor(ForecastMetric.TEMPERATURE)?.percent },
    precipitationAgreement = points.map { it.consensusFor(ForecastMetric.PRECIPITATION)?.percent },
    windAgreement = points.map { it.consensusFor(ForecastMetric.WIND)?.percent }
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GraphicForecastScreen(
    onBack: () -> Unit,
    viewModel: GraphicForecastViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshIfStale()
    }

    WeatherAccentTheme(condition = (state as? GraphicForecastUiState.Loaded)?.points?.firstOrNull()?.condition) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.graphic_view_title)) },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
                    ),
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.nav_back)
                            )
                        }
                    }
                )
            }
        ) { padding ->
            when (val current = state) {
                GraphicForecastUiState.Loading -> Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }

                is GraphicForecastUiState.Error -> Box(
                    modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(current.message, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = viewModel::retry) {
                            Text(stringResource(R.string.action_retry))
                        }
                    }
                }

                is GraphicForecastUiState.Loaded -> GraphicForecastContent(
                    state = current,
                    modifier = Modifier.padding(padding)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GraphicForecastContent(
    state: GraphicForecastUiState.Loaded,
    modifier: Modifier = Modifier
) {
    if (state.points.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.graphic_view_no_data))
        }
        return
    }

    val locale = LocalConfiguration.current.locales[0]
    val zone = remember(state.city.timezone) { resolveCityZone(state.city.timezone) }
    // UV enrichment must not reset a user's selected hour.
    var selectedIndex by remember(state.city.id) { mutableIntStateOf(0) }
    var showAgreement by remember { mutableStateOf(false) }
    val selectedPoint = state.points[selectedIndex.coerceIn(state.points.indices)]
    val selectedModels = selectedPoint.instant?.let(state.modelValuesByInstant::get).orEmpty()
    val horizontalScroll = rememberScrollState()
    val renderData = remember(state.points, state.solarByDate, zone) {
        buildGraphicRenderData(state.points, state.solarByDate, zone)
    }

    val highAgreement = confidenceColor(90)
    val mediumAgreement = confidenceColor(65)
    val lowAgreement = confidenceColor(30)
    val agreementPalette = remember(highAgreement, mediumAgreement, lowAgreement) {
        AgreementPalette(highAgreement, mediumAgreement, lowAgreement)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp)
    ) {
        GraphicHeaderCard(
            cityName = state.city.name,
            points = state.points,
            zone = zone,
            locale = locale,
            showAgreement = showAgreement,
            onShowAgreementChange = { showAgreement = it }
        )

        if (state.vigilance?.isStale == true && state.vigilance.activeAlerts.isNotEmpty()) {
            Text(stringResource(R.string.vigilance_cached_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        GraphicChartPanel(
            point = selectedPoint,
            models = selectedModels,
            points = state.points,
            renderData = renderData,
            vigilance = state.vigilance,
            city = state.city,
            vigilanceLoading = state.vigilanceLoading,
            zone = zone,
            locale = locale,
            selectedIndex = selectedIndex,
            onSelectIndex = { selectedIndex = it },
            showAgreement = showAgreement,
            agreementPalette = agreementPalette,
            horizontalScroll = horizontalScroll
        )
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            OpenMeteoAttribution(home = false)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GraphicChartPanel(
    point: SimplifiedTimelinePoint,
    models: List<GraphicModelValue>,
    points: List<SimplifiedTimelinePoint>,
    renderData: GraphicRenderData,
    vigilance: VigilanceForecast?,
    city: City,
    vigilanceLoading: Boolean,
    zone: ZoneId,
    locale: Locale,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    showAgreement: Boolean,
    agreementPalette: AgreementPalette,
    horizontalScroll: androidx.compose.foundation.ScrollState
) {
    val density = LocalDensity.current
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    val slotWidthPx = with(density) { GraphicHourWidth.toPx() }
    val viewportRange by remember(horizontalScroll, points.size, viewportWidthPx, slotWidthPx) {
        derivedStateOf {
            graphicViewportRange(
                scrollPx = horizontalScroll.value,
                viewportWidthPx = viewportWidthPx,
                slotWidthPx = slotWidthPx,
                pointCount = points.size
            )
        }
    }

    // Scales follow only the visible hours (+ overscan). A pixel scroll that does
    // not change viewport indices reuses the existing domains; selecting an hour
    // also leaves them untouched. The domain functions make no temporary lists.
    val domains = remember(points, viewportRange.first, viewportRange.last) {
        graphicViewportDomains(points, viewportRange.indices)
    }
    // Share one set of localized hour/day labels between the two rulers.
    val clockPreference = LocalClockFormatPreference.current
    val axisLabels = remember(points, zone, locale, clockPreference) {
        buildGraphicTimeAxisLabels(points, zone, locale, clockPreference)
    }
    val compactClockLabels = WeatherTimeFormat.usesTwelveHourClock(locale, clockPreference)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag(TAG_GRAPHIC_CHART_PANEL),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp
    ) {
        Column {
            GraphicSelectionHeader(
                point = point,
                models = models,
                zone = zone,
                locale = locale,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                isNight = renderData.daylight.getOrNull(selectedIndex) == false
            )

            Spacer(Modifier.height(1.dp))

            GraphicLegend(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                showAgreement = showAgreement,
                agreementPalette = agreementPalette
            )

            Spacer(Modifier.height(2.dp))

            Row(modifier = Modifier.fillMaxWidth()) {
                GraphicAxisColumn(
                    tempDomain = domains.temperature,
                    rainDomain = domains.rain,
                    humidityDomain = domains.humidity,
                    windDomain = domains.wind,
                    pressureDomain = domains.pressure
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .onSizeChanged { viewportWidthPx = it.width }
                        .horizontalScroll(horizontalScroll)
                ) {
                    val chartWidth = GraphicHourWidth * points.size.toFloat()
                    // Both rulers share the same horizontal scroll as every plot.
                    GraphicTimeAxis(
                        labels = axisLabels,
                        selectedIndex = selectedIndex,
                        visibleRange = viewportRange.indices,
                        compactClockLabels = compactClockLabels,
                        dayFirst = true,
                        modifier = Modifier.width(chartWidth).height(TimeAxisHeight)
                            .testTag(TAG_GRAPHIC_TIME_AXIS_TOP)
                    )
                    // Dedicated weather-condition lane: UV is intentionally outside
                    // the temperature plot, so it never overlaps its curves or scale.
                    GraphicConditionLane(
                        points = points,
                        renderData = renderData,
                        visibleRange = viewportRange.indices,
                        modifier = Modifier.width(chartWidth).height(WeatherConditionLaneHeight)
                    )
                    TemperaturePlot(
                        points = points,
                        renderData = renderData,
                        visibleRange = viewportRange.indices,
                        domain = domains.temperature,
                        selectedIndex = selectedIndex,
                        showAgreement = showAgreement,
                        agreementPalette = agreementPalette,
                        onSelectIndex = onSelectIndex,
                        modifier = Modifier.width(chartWidth).height(TemperaturePlotHeight).testTag(TAG_GRAPHIC_TEMPERATURE_PLOT)
                    )
                    RainPlot(
                        points = points,
                        renderData = renderData,
                        visibleRange = viewportRange.indices,
                        domain = domains.rain,
                        humidityDomain = domains.humidity,
                        selectedIndex = selectedIndex,
                        showAgreement = showAgreement,
                        agreementPalette = agreementPalette,
                        onSelectIndex = onSelectIndex,
                        modifier = Modifier.width(chartWidth).height(RainPlotHeight).testTag(TAG_GRAPHIC_RAIN_PLOT)
                    )
                    WindPlot(
                        points = points,
                        renderData = renderData,
                        visibleRange = viewportRange.indices,
                        domain = domains.wind,
                        selectedIndex = selectedIndex,
                        showAgreement = showAgreement,
                        agreementPalette = agreementPalette,
                        onSelectIndex = onSelectIndex,
                        modifier = Modifier.width(chartWidth).height(WindPlotHeight).testTag(TAG_GRAPHIC_WIND_PLOT)
                    )
                    PressurePlot(
                        points = points,
                        renderData = renderData,
                        visibleRange = viewportRange.indices,
                        domain = domains.pressure,
                        selectedIndex = selectedIndex,
                        onSelectIndex = onSelectIndex,
                        modifier = Modifier.width(chartWidth).height(PressurePlotHeight)
                            .testTag(TAG_GRAPHIC_PRESSURE_PLOT)
                    )
                    GraphicTimeAxis(
                        labels = axisLabels,
                        selectedIndex = selectedIndex,
                        visibleRange = viewportRange.indices,
                        compactClockLabels = compactClockLabels,
                        dayFirst = false,
                        modifier = Modifier.width(chartWidth).height(TimeAxisHeight)
                            .testTag(TAG_GRAPHIC_TIME_AXIS_BOTTOM)
                    )
                    GraphicVigilanceLane(
                        vigilance = vigilance,
                        city = city,
                        loading = vigilanceLoading,
                        points = points,
                        modifier = Modifier.width(chartWidth).height(VigilanceLaneHeight)
                    )
                }
            }
        }
    }
}

@Composable
private fun GraphicHeaderCard(
    cityName: String,
    points: List<SimplifiedTimelinePoint>,
    zone: ZoneId,
    locale: Locale,
    showAgreement: Boolean,
    onShowAgreementChange: (Boolean) -> Unit
) {
    val firstDate = points.firstOrNull()?.instant?.atZone(zone)?.toLocalDate()
    val lastDate = points.lastOrNull()?.instant?.atZone(zone)?.toLocalDate()
    val rangeFormatter = remember(locale) { DateTimeFormatter.ofPattern("d MMM", locale) }
    val period = when {
        firstDate == null || lastDate == null -> ""
        firstDate == lastDate -> rangeFormatter.format(firstDate)
        else -> "${rangeFormatter.format(firstDate)} – ${rangeFormatter.format(lastDate)}"
    }

    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(cityName, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                if (period.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                        contentColor = MaterialTheme.colorScheme.primary
                    ) {
                        Text(
                            period,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Text(
                stringResource(R.string.graphic_view_intro),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                stringResource(R.string.graphic_view_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.graphic_view_show_convergence),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Switch(checked = showAgreement, onCheckedChange = onShowAgreementChange)
            }

            Text(
                stringResource(R.string.graphic_view_touch_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GraphicSelectionHeader(
    point: SimplifiedTimelinePoint,
    models: List<GraphicModelValue>,
    zone: ZoneId,
    locale: Locale,
    modifier: Modifier = Modifier,
    units: WeatherUnits = LocalWeatherUnits.current,
    isNight: Boolean = false
) {
    val instant = point.instant
    val clockPreference = LocalClockFormatPreference.current
    val dateTimeFormatter = remember(locale, clockPreference) { WeatherTimeFormat.dateClock(locale, clockPreference) }
    val dateLabel = instant?.atZone(zone)?.format(dateTimeFormatter).orEmpty()
    var showModels by remember(instant) { mutableStateOf(false) }
    val condition = point.condition
    val conditionLabel = if (condition == null && point.conditionDiagnostic == null) null
        else stringResource(forecastConditionLabelRes(condition, point.conditionDiagnostic))
    val gustShort = stringResource(R.string.graphic_view_gust_short)

    Column(modifier = modifier.fillMaxWidth().testTag(TAG_GRAPHIC_SELECTION_HEADER)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
            ) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    ConditionStatusIcon(
                        point.condition, point.conditionDiagnostic,
                        size = 32.dp, isNight = isNight
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    dateLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Text(
                    conditionLabel ?: stringResource(R.string.graphic_view_central_forecast),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                UvIndexCompact(point.uvIndex)
            }
            if (models.isNotEmpty()) {
                TextButton(onClick = { showModels = !showModels }) {
                    Text(
                        "${stringResource(R.string.graphic_view_models_count, point.modelCount)} ${if (showModels) "▴" else "▾"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            } else {
                Text(
                    stringResource(R.string.graphic_view_models_count, point.modelCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            GraphicMetricSummaryChip(
                label = stringResource(R.string.graphic_view_temperature),
                icon = Icons.Outlined.Thermostat,
                accent = temperatureMetricAccent(),
                value = point.temperatureC?.let { units.format(it, WeatherUnit.TEMPERATURE, 1) } ?: "—",
                detail = formatRange(point.temperatureMinAcrossModels, point.temperatureMaxAcrossModels, WeatherUnit.TEMPERATURE, 1, units = units),
                agreement = point.consensusFor(ForecastMetric.TEMPERATURE)?.percent
            )
            GraphicMetricSummaryChip(
                label = stringResource(R.string.graphic_view_rain),
                icon = Icons.Outlined.WaterDrop,
                accent = precipitationMetricAccent(),
                value = rainAmount(point)?.let { units.rain(it) } ?: "—",
                detail = buildString {
                    append(formatRange(point.precipitationMinAcrossModelsMm, point.precipitationMaxAcrossModelsMm, WeatherUnit.PRECIPITATION, 1, units = units))
                    point.displayPrecipitationLabel?.let { append(" · $it") }
                },
                agreement = point.precipitationAmountConvergencePercent,
                agreementTestTag = TAG_GRAPHIC_RAIN_SELECTION_CONVERGENCE
            )
            GraphicMetricSummaryChip(
                label = stringResource(R.string.graphic_view_wind),
                icon = Icons.Outlined.Air,
                accent = windMetricAccent(),
                value = point.windKmh?.let { units.speed(it) } ?: "—",
                detail = buildString {
                    append(formatRange(point.windMinAcrossModels, point.windMaxAcrossModels, WeatherUnit.WIND_SPEED, 0, units = units))
                    point.displayWindGustKmh?.let { append(" · $gustShort ${units.speed(it)}") }
                    point.windDirectionDeg?.let { deg ->
                        windCardinal(deg, locale)?.let { append(" · $it") }
                    }
                },
                agreement = point.consensusFor(ForecastMetric.WIND)?.percent
            )
            GraphicMetricSummaryChip(
                label = stringResource(R.string.metric_humidity),
                icon = HumidityMetricIcon,
                accent = MaterialTheme.colorScheme.secondary,
                value = point.humidityPercent?.let { "$it %" } ?: "—",
                detail = "",
                agreement = null
            )
            GraphicMetricSummaryChip(
                label = stringResource(R.string.metric_dew_point),
                icon = DewPointMetricIcon,
                accent = MaterialTheme.colorScheme.tertiary,
                value = units.temp(point.dewPointC),
                detail = "",
                agreement = null
            )
            GraphicMetricSummaryChip(
                label = stringResource(R.string.metric_atmospheric_pressure),
                icon = Icons.Outlined.Speed,
                accent = MaterialTheme.colorScheme.tertiary,
                value = units.format(point.pressureHpa, WeatherUnit.PRESSURE, if (units.pressureInInHg) 2 else 0),
                detail = "",
                agreement = null
            )
        }

        if (models.isNotEmpty()) {
            AnimatedVisibility(showModels) {
                Column(modifier = Modifier.padding(top = 5.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    Spacer(Modifier.height(3.dp))
                    models.forEach { row -> GraphicModelRow(row) }
                }
            }
        }
    }
}

@Composable
private fun GraphicMetricSummaryChip(
    label: String,
    icon: ImageVector,
    accent: Color,
    value: String,
    detail: String,
    agreement: Int?,
    agreementTestTag: String? = null
) {
    Row(
        modifier = Modifier.padding(end = 6.dp, top = 2.dp, bottom= 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .width(2.dp)
                .height(32.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(accent.copy(alpha = 0.78f))
        )
        Spacer(Modifier.width(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = accent)
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                agreement?.let {
                    Text(
                        "· $it%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = confidenceColor(it),
                        maxLines = 1
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    value,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
                if (detail.isNotBlank() && detail != "—") {
                    Text(
                        detail,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun GraphicModelRow(row: GraphicModelValue, units: WeatherUnits = LocalWeatherUnits.current) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                row.modelName,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                row.temperatureC?.let { units.temp(it, 1) } ?: "—",
                modifier = Modifier.width(54.dp),
                textAlign = TextAlign.End,
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                row.precipitationMm?.let { units.rain(it) } ?: "—",
                modifier = Modifier.width(70.dp),
                textAlign = TextAlign.End,
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                row.windKmh?.let { units.speed(it) } ?: "—",
                modifier = Modifier.width(78.dp),
                textAlign = TextAlign.End,
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (row.humidityPercent != null || row.dewPointC != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 10.dp, bottom = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(HumidityMetricIcon, contentDescription = null,
                        modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.secondary)
                    Spacer(Modifier.width(3.dp))
                    Text(
                        stringResource(R.string.metric_humidity) + ": " +
                            (row.humidityPercent?.let { "$it %" } ?: "—"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(DewPointMetricIcon, contentDescription = null,
                        modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.tertiary)
                    Spacer(Modifier.width(3.dp))
                    Text(
                        stringResource(R.string.metric_dew_point) + ": " + units.temp(row.dewPointC),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

private enum class LegendSymbol {
    SOLID_LINE_POINT,
    DASHED_LINE_POINT,
    BAND,
    BAR,
    FILL
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GraphicLegend(
    modifier: Modifier = Modifier,
    showAgreement: Boolean,
    agreementPalette: AgreementPalette
) {
    val rain = precipitationMetricAccent()
    val wind = windMetricAccent()
    val temperature = temperatureMetricAccent()
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        LegendItem(LegendSymbol.SOLID_LINE_POINT, temperature, stringResource(R.string.graphic_view_temperature))
        LegendItem(LegendSymbol.DASHED_LINE_POINT, temperature.copy(alpha = 0.60f), stringResource(R.string.apparent_temperature_title))
        LegendItem(LegendSymbol.BAND, temperature.copy(alpha = 0.28f), stringResource(R.string.graphic_view_dispersion))
        LegendItem(LegendSymbol.BAR, rain, stringResource(R.string.graphic_view_rain))
        LegendItem(LegendSymbol.SOLID_LINE_POINT, MaterialTheme.colorScheme.secondary,
            stringResource(R.string.metric_humidity) + " (0–100 %)", icon = HumidityMetricIcon)
        LegendItem(LegendSymbol.DASHED_LINE_POINT, MaterialTheme.colorScheme.tertiary,
            stringResource(R.string.metric_dew_point), icon = DewPointMetricIcon)
        LegendItem(LegendSymbol.SOLID_LINE_POINT, wind, stringResource(R.string.graphic_view_wind))
        LegendItem(LegendSymbol.DASHED_LINE_POINT, MaterialTheme.colorScheme.onSurfaceVariant, stringResource(R.string.graphic_view_gusts))
        LegendItem(LegendSymbol.FILL, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f), stringResource(R.string.graphic_view_night))
        if (showAgreement) {
            LegendItem(LegendSymbol.FILL, agreementPalette.low, stringResource(R.string.graphic_view_divergence))
            LegendItem(LegendSymbol.FILL, agreementPalette.high, stringResource(R.string.graphic_view_strong_agreement))
        }
    }
}

@Composable
private fun LegendItem(symbol: LegendSymbol, color: Color, label: String, icon: ImageVector? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Canvas(
            modifier = Modifier
                .width(26.dp)
                .height(12.dp)
                .testTag(TAG_GRAPHIC_LEGEND_SYMBOL)
        ) {
            val centerY = size.height / 2f
            when (symbol) {
                LegendSymbol.SOLID_LINE_POINT -> {
                    drawLine(
                        color = color,
                        start = Offset(1.dp.toPx(), centerY),
                        end = Offset(size.width - 1.dp.toPx(), centerY),
                        strokeWidth = 2.2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    drawCircle(color = color, radius = 2.6.dp.toPx(), center = Offset(size.width / 2f, centerY))
                }
                LegendSymbol.DASHED_LINE_POINT -> {
                    drawLine(
                        color = color,
                        start = Offset(1.dp.toPx(), centerY),
                        end = Offset(size.width - 1.dp.toPx(), centerY),
                        strokeWidth = 1.8.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx())),
                        cap = StrokeCap.Round
                    )
                    drawCircle(color = color, radius = 2.dp.toPx(), center = Offset(size.width / 2f, centerY))
                }
                LegendSymbol.BAND -> {
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(1.dp.toPx(), 2.dp.toPx()),
                        size = Size(size.width - 2.dp.toPx(), size.height - 4.dp.toPx()),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    )
                }
                LegendSymbol.BAR -> {
                    val barWidth = 5.dp.toPx()
                    drawRoundRect(
                        color = color.copy(alpha = 0.78f),
                        topLeft = Offset(size.width / 2f - barWidth / 2f, 1.dp.toPx()),
                        size = Size(barWidth, size.height - 2.dp.toPx()),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx(), 2.dp.toPx())
                    )
                }
                LegendSymbol.FILL -> {
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(1.dp.toPx(), 2.dp.toPx()),
                        size = Size(size.width - 2.dp.toPx(), size.height - 4.dp.toPx()),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    )
                }
            }
        }
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(13.dp))
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun GraphicAxisColumn(
    tempDomain: PlotDomain,
    rainDomain: PlotDomain,
    humidityDomain: PlotDomain,
    windDomain: PlotDomain,
    pressureDomain: PlotDomain
) {
    Column(
        modifier = Modifier
            .width(GraphicAxisWidth)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        AxisLabelSlot(
            title = stringResource(R.string.graphic_view_time),
            subtitle = stringResource(R.string.graphic_view_day_hour),
            height = TimeAxisHeight
        )
        // Same leading height as the independently scrolling condition/UV lane.
        Spacer(Modifier.height(WeatherConditionLaneHeight))
        PlotAxis(
            label = stringResource(R.string.graphic_view_temperature),
            icon = Icons.Outlined.Thermostat,
            iconTint = temperatureMetricAccent(),
            unit = WeatherUnit.TEMPERATURE,
            domain = tempDomain,
            height = TemperaturePlotHeight,
            decimals = 0
        )
        // Double graduation : pluie en mm/h (gauche), humidité en % (droite).
        // Les deux courbes partagent la surface mais PAS l'unité ni le domaine.
        Row(modifier = Modifier.fillMaxWidth().height(RainPlotHeight)) {
            Box(modifier = Modifier.width(RainAxisWidth)) {
                PlotAxis(
                    label = stringResource(R.string.graphic_view_rain),
                    icon = Icons.Outlined.WaterDrop,
                    iconTint = precipitationMetricAccent(),
                    unit = WeatherUnit.PRECIPITATION_RATE,
                    domain = rainDomain,
                    height = RainPlotHeight,
                    decimals = 1,
                    axisWidth = RainAxisWidth,
                    compactHeader = true,
                    topPadding = RainPlotTopPadding
                )
            }
            HumidityPercentAxis(humidityDomain)
        }
        PlotAxis(
            label = stringResource(R.string.graphic_view_wind),
            icon = Icons.Outlined.Air,
            iconTint = windMetricAccent(),
            unit = WeatherUnit.WIND_SPEED,
            domain = windDomain,
            height = WindPlotHeight,
            decimals = 0
        )
        PlotAxis(
            label = stringResource(R.string.metric_pressure_short),
            icon = Icons.Outlined.Speed,
            iconTint = MaterialTheme.colorScheme.tertiary,
            unit = WeatherUnit.PRESSURE,
            domain = pressureDomain,
            height = PressurePlotHeight,
            decimals = 0
        )
        AxisLabelSlot(
            title = stringResource(R.string.graphic_view_time),
            subtitle = stringResource(R.string.graphic_view_hour_day),
            height = TimeAxisHeight
        )
        AxisLabelSlot(
            title = stringResource(R.string.graphic_view_vigilance),
            subtitle = stringResource(R.string.graphic_view_official),
            height = VigilanceLaneHeight
        )
    }
}

@Composable
private fun PlotAxis(
    label: String,
    icon: ImageVector,
    iconTint: Color,
    unit: WeatherUnit,
    domain: PlotDomain,
    height: Dp,
    decimals: Int,
    axisWidth: Dp = GraphicAxisWidth,
    compactHeader: Boolean = false,
    topPadding: Dp = PlotTopPadding,
    units: WeatherUnits = LocalWeatherUnits.current
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .background(iconTint.copy(alpha = 0.035f))
            .padding(horizontal = 5.dp)
    ) {
        Surface(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(top = 6.dp)
                .then(if (compactHeader) Modifier.width(axisWidth - 10.dp)
                      .testTag(TAG_GRAPHIC_RAIN_AXIS_HEADER) else Modifier),
            shape = RoundedCornerShape(9.dp),
            color = iconTint.copy(alpha = 0.12f),
            contentColor = iconTint
        ) {
            if (compactHeader) {
                // A horizontal icon + unit cannot fit beside the humidity scale.
                // Both items are centered in the available width (mm/h and in/h).
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        modifier = Modifier.size(15.dp).testTag(TAG_GRAPHIC_AXIS_ICON),
                        tint = iconTint
                    )
                    Text(
                        text = units.label(unit),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = iconTint,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag(TAG_GRAPHIC_RAIN_AXIS_UNIT)
                    )
                }
            } else {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        modifier = Modifier.size(16.dp).testTag(TAG_GRAPHIC_AXIS_ICON),
                        tint = iconTint
                    )
                    Text(
                        text = units.label(unit),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = iconTint,
                        maxLines = 1
                    )
                }
            }
        }
        domain.ticks.forEach { tick ->
            val y = valueToYDp(tick, domain, height, topPadding)
            Text(
                text = units.axisValue(tick, unit, (domain.max - domain.min) / (domain.ticks.size - 1), decimals),
                style = MaterialTheme.typography.labelSmall,
                color = iconTint.copy(alpha = 0.92f),
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.End,
                modifier = Modifier
                    .offset(y = y - 8.dp)
                    .align(Alignment.TopEnd)
                    .width(axisWidth - 10.dp)
                    .then(if (compactHeader && tick == domain.max)
                        Modifier.testTag(TAG_GRAPHIC_RAIN_AXIS_TOP_TICK) else Modifier)
            )
        }
    }
}

/** Compact secondary scale for the humidity curve drawn over precipitation. */
@Composable
private fun HumidityPercentAxis(domain: PlotDomain) {
    val accent = MaterialTheme.colorScheme.secondary
    Box(
        modifier = Modifier.width(GraphicAxisWidth - RainAxisWidth).height(RainPlotHeight)
            .background(accent.copy(alpha = 0.045f))
    ) {
        Icon(
            imageVector = HumidityMetricIcon,
            contentDescription = stringResource(R.string.metric_humidity),
            tint = accent,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 7.dp).size(17.dp)
        )
        domain.ticks.forEach { tick ->
            Text(
                text = "${kotlin.math.round(tick).toInt()}",
                style = MaterialTheme.typography.labelSmall,
                color = accent,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.TopCenter)
                    .offset(y = valueToYDp(tick, domain, RainPlotHeight, RainPlotTopPadding) - 8.dp)
            )
        }
    }
}

@Composable
private fun AxisLabelSlot(title: String, subtitle: String, height: Dp) {
    Box(
        modifier = Modifier.fillMaxWidth().height(height).padding(horizontal = 6.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Column {
            Text(title, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Weather icons + hourly UV live in their own row, not on the temperature lines. */
@Composable
private fun GraphicConditionLane(
    points: List<SimplifiedTimelinePoint>,
    renderData: GraphicRenderData,
    visibleRange: IntRange,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .testTag(TAG_GRAPHIC_UV_LANE)
    ) {
        // Only the viewport is composed. Unlike the legacy canvas strip, the
        // icons preserve alternatives, unknowns and a tappable diagnosis.
        visibleRange.forEach { index ->
            points.getOrNull(index)?.let { point ->
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = GraphicHourWidth * index.toFloat())
                        .width(GraphicHourWidth)
                        .height(30.dp)
                        .testTag(TAG_GRAPHIC_CONDITION_ICON),
                    contentAlignment = Alignment.Center
                ) {
                    ConditionStatusIcon(
                        condition = point.condition,
                        decision = point.conditionDiagnostic,
                        size = 25.dp,
                        isNight = renderData.daylight.getOrNull(index) == false
                    )
                }
            }
        }
        // Only visible indices are composed, even for a 240-hour timeline.
        visibleRange.forEach { index ->
            points.getOrNull(index)?.uvIndex?.let { uv ->
                UvIndexCompact(
                    uv,
                    small = true,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(x = GraphicHourWidth * index.toFloat(), y = 30.dp)
                        .width(GraphicHourWidth)
                )
            }
        }
    }
}

@Composable
private fun TemperaturePlot(
    points: List<SimplifiedTimelinePoint>,
    renderData: GraphicRenderData,
    visibleRange: IntRange,
    domain: PlotDomain,
    selectedIndex: Int,
    showAgreement: Boolean,
    agreementPalette: AgreementPalette,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    units: WeatherUnits = LocalWeatherUnits.current
) {
    val temperature = temperatureMetricAccent()
    val dewPointAccent = MaterialTheme.colorScheme.tertiary
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val onSurface = MaterialTheme.colorScheme.onSurface
    val night = onSurface.copy(alpha = 0.055f)
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.52f)
    val band = temperature.copy(alpha = 0.14f)
    val heat = remember(renderData) {
        renderData.temperatures.map { it?.let(::temperatureHeatmapColor) }
    }
    val agreement = remember(renderData, agreementPalette) {
        renderData.temperatureAgreement.map(agreementPalette::colorFor)
    }

    Box(
        modifier = modifier.pointerInput(points.size) {
            // Le hit-test vit sur le conteneur complet plutôt que sur le Canvas :
            // les couches décoratives superposées (icônes météo et infobulle)
            // ne peuvent ainsi pas rendre une partie du graphe non cliquable.
            detectTapGestures { offset ->
                onSelectIndex(indexForX(offset.x, size.width.toFloat(), points.size))
            }
        }
    ) {
        Canvas(modifier = Modifier.fillMaxSize().testTag(TAG_GRAPHIC_DEW_POINT_PLOT)) {
            drawTimelineBackground(
                pointCount = points.size,
                daylight = renderData.daylight,
                heatColors = heat,
                agreementColors = agreement,
                showAgreement = showAgreement,
                surface = surface,
                night = night,
                heatAlpha = GRAPHIC_TEMPERATURE_HEAT_ALPHA,
                visibleRange = visibleRange
            )
            drawTimelineGrid(renderData.hours, domain, grid, visibleRange)

            val upperPath = Path()
            var bandStarted = false
            var hasLowerEdge = false
            for (index in visibleRange) {
                val min = renderData.temperatureMins.getOrNull(index)
                val max = renderData.temperatureMaxs[index]
                if (min != null && max != null) {
                    val x = pointCenterX(index, points.size)
                    val upperY = valueToYPx(max, domain, size.height)
                    if (!bandStarted) {
                        upperPath.moveTo(x, upperY)
                        bandStarted = true
                    } else {
                        upperPath.lineTo(x, upperY)
                    }
                    // Construit le bord inférieur dans l'ordre inverse sans
                    // allouer une liste d'Offset à chaque redraw.
                    hasLowerEdge = true
                }
            }
            if (bandStarted && hasLowerEdge) {
                // Le path inférieur est reconstruit à rebours directement à
                // partir des séries numériques, toujours sans liste temporaire.
                for (index in visibleRange.reversed()) {
                    val min = renderData.temperatureMins.getOrNull(index)
                    if (min != null && renderData.temperatureMaxs.getOrNull(index) != null) {
                        upperPath.lineTo(
                            pointCenterX(index, points.size),
                            valueToYPx(min, domain, size.height)
                        )
                    }
                }
                upperPath.close()
                drawPath(upperPath, color = band)
            }

            drawAgreementHalo(
                values = renderData.temperatures,
                domain = domain,
                colors = agreement,
                enabled = showAgreement,
                strokeWidth = 8.dp.toPx(),
                visibleRange = visibleRange
            )
            drawLineSeries(
                values = renderData.temperatures,
                domain = domain,
                color = temperature,
                strokeWidth = 2.4.dp.toPx(),
                pointRadius = 2.5.dp.toPx(),
                visibleRange = visibleRange
            )
            // Derived index: thin dashed line, always below the main temperature line.
            drawLineSeries(
                values = renderData.apparentTemperatures,
                domain = domain,
                color = temperature.copy(alpha = 0.55f),
                strokeWidth = 1.3.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
                pointRadius = 0f,
                visibleRange = visibleRange
            )
            // Dew point uses exactly the same temperature axis (including °F).
            drawLineSeries(
                values = renderData.dewPoints,
                domain = domain,
                color = dewPointAccent,
                strokeWidth = 2.2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx(), 4.dp.toPx())),
                pointRadius = 1.6.dp.toPx(),
                visibleRange = visibleRange
            )
            drawSelectedRuler(points.size, selectedIndex, onSurface)
            renderData.dewPoints.getOrNull(selectedIndex)?.let { dew ->
                drawCircle(
                    color = dewPointAccent,
                    radius = 4.dp.toPx(),
                    center = Offset(pointCenterX(selectedIndex, points.size), valueToYPx(dew, domain, size.height))
                )
            }
            renderData.temperatures.getOrNull(selectedIndex)?.let { value ->
                drawCircle(
                    color = temperature,
                    radius = 5.dp.toPx(),
                    center = Offset(pointCenterX(selectedIndex, points.size), valueToYPx(value, domain, size.height))
                )
            }
        }
        points.getOrNull(selectedIndex)?.let { selected ->
            val central = selected.temperatureC?.let { units.format(it, WeatherUnit.TEMPERATURE, 1) } ?: "—"
            val range = formatRange(
                selected.temperatureMinAcrossModels,
                selected.temperatureMaxAcrossModels,
                WeatherUnit.TEMPERATURE,
                1,
                units = units
            )
            TemperatureSelectionBadge(
                value = central,
                range = range.takeUnless { it == "—" },
                apparent = selected.apparentTemperatureC?.let { units.temp(it) },
                dewPoint = selected.dewPointC?.let { units.temp(it) },
                selectedIndex = selectedIndex,
                pointCount = points.size,
                yOffset = 40.dp
            )
        }
    }
}

@Composable
private fun RainPlot(
    points: List<SimplifiedTimelinePoint>,
    renderData: GraphicRenderData,
    visibleRange: IntRange,
    domain: PlotDomain,
    humidityDomain: PlotDomain,
    selectedIndex: Int,
    showAgreement: Boolean,
    agreementPalette: AgreementPalette,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    units: WeatherUnits = LocalWeatherUnits.current
) {
    val rain = precipitationMetricAccent()
    val humidityAccent = MaterialTheme.colorScheme.secondary
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val onSurface = MaterialTheme.colorScheme.onSurface
    val night = onSurface.copy(alpha = 0.055f)
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.52f)
    val heat = remember(renderData, rain) {
        renderData.rainProbabilities.map { probability ->
            rain.copy(alpha = ((probability ?: 0) / 100f).coerceIn(0f, 1f))
        }
    }
    val agreement = remember(renderData, agreementPalette) {
        renderData.precipitationAgreement.map(agreementPalette::colorFor)
    }

    Box(modifier) {
        Canvas(
            modifier = Modifier.fillMaxSize().testTag(TAG_GRAPHIC_HUMIDITY_PLOT).pointerInput(points.size) {
                detectTapGestures { offset ->
                    onSelectIndex(indexForX(offset.x, size.width.toFloat(), points.size))
                }
            }
        ) {
            drawTimelineBackground(
                pointCount = points.size,
                daylight = renderData.daylight,
                heatColors = heat,
                agreementColors = agreement,
                showAgreement = showAgreement,
                surface = surface,
                night = night,
                heatAlpha = GRAPHIC_RAIN_HEAT_ALPHA,
                visibleRange = visibleRange
            )
            drawTimelineGrid(renderData.hours, domain, grid, visibleRange, RainPlotTopPadding)
            val baseline = valueToYPx(0.0, domain, size.height, RainPlotTopPadding)
            val columnWidth = size.width / points.size.coerceAtLeast(1)
            for (index in visibleRange) {
                val amount = renderData.rainAmounts.getOrNull(index) ?: continue
                val x = index * columnWidth + columnWidth * 0.20f
                val y = valueToYPx(amount, domain, size.height, RainPlotTopPadding)
                val height = (baseline - y).coerceAtLeast(if (amount > 0.0) 2.dp.toPx() else 0f)
                val agreementColor = agreement[index]
                val color = if (showAgreement) {
                    agreementColor.copy(alpha = (agreementColor.alpha * 0.88f).coerceIn(0f, 1f))
                } else rain
                drawRoundRect(
                    color = rain.copy(alpha = 0.72f),
                    topLeft = Offset(x, baseline - height),
                    size = Size(columnWidth * 0.60f, height),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx(), 3.dp.toPx())
                )
                if (showAgreement && height > 1f) {
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x, baseline - height),
                        size = Size(columnWidth * 0.60f, height),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                        style = Stroke(width = 1.3.dp.toPx())
                    )
                }
            }
            // Superposition seulement : la pluie garde son axe mm/h, tandis que
            // l'humidité est positionnée sur son échelle indépendante de 0 à 100 %.
            drawLineSeries(
                values = renderData.humidities,
                domain = humidityDomain,
                color = humidityAccent,
                strokeWidth = 2.3.dp.toPx(),
                pointRadius = 1.6.dp.toPx(),
                visibleRange = visibleRange,
                topPadding = RainPlotTopPadding
            )
            drawSelectedRuler(points.size, selectedIndex, onSurface)
            renderData.humidities.getOrNull(selectedIndex)?.let { humidity ->
                drawCircle(
                    color = humidityAccent,
                    radius = 4.dp.toPx(),
                    center = Offset(pointCenterX(selectedIndex, points.size), valueToYPx(humidity, humidityDomain, size.height, RainPlotTopPadding))
                )
            }
        }
        points.getOrNull(selectedIndex)?.let { selected ->
            val amount = renderData.rainAmounts.getOrNull(selectedIndex)?.let { units.rain(it) } ?: "—"
            RainSelectionBadge(
                amount = amount,
                probability = selected.displayPrecipitationLabel,
                humidity = selected.humidityPercent?.let { "$it %" },
                selectedIndex = selectedIndex,
                pointCount = points.size
            )
        }
    }
}

@Composable
private fun WindPlot(
    points: List<SimplifiedTimelinePoint>,
    renderData: GraphicRenderData,
    visibleRange: IntRange,
    domain: PlotDomain,
    selectedIndex: Int,
    showAgreement: Boolean,
    agreementPalette: AgreementPalette,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    units: WeatherUnits = LocalWeatherUnits.current
) {
    val wind = windMetricAccent()
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val onSurface = MaterialTheme.colorScheme.onSurface
    val night = onSurface.copy(alpha = 0.055f)
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.52f)
    val directionColor = MaterialTheme.colorScheme.onSurfaceVariant
    val heat = remember(renderData, wind, domain.max) {
        renderData.winds.indices.map { index ->
            val strength = (
                max(
                    renderData.winds[index] ?: 0.0,
                    renderData.gusts[index] ?: 0.0
                ) / domain.max
            ).toFloat().coerceIn(0f, 1f)
            wind.copy(alpha = strength)
        }
    }
    val agreement = remember(renderData, agreementPalette) {
        renderData.windAgreement.map(agreementPalette::colorFor)
    }
    val gustShort = stringResource(R.string.graphic_view_gust_short)

    Box(modifier) {
        Canvas(
            modifier = Modifier.fillMaxSize().pointerInput(points.size) {
                detectTapGestures { offset ->
                    onSelectIndex(indexForX(offset.x, size.width.toFloat(), points.size))
                }
            }
        ) {
            drawTimelineBackground(
                pointCount = points.size,
                daylight = renderData.daylight,
                heatColors = heat,
                agreementColors = agreement,
                showAgreement = showAgreement,
                surface = surface,
                night = night,
                heatAlpha = GRAPHIC_WIND_HEAT_ALPHA,
                visibleRange = visibleRange
            )
            drawTimelineGrid(renderData.hours, domain, grid, visibleRange)
            drawAgreementHalo(
                values = renderData.winds,
                domain = domain,
                colors = agreement,
                enabled = showAgreement,
                strokeWidth = 7.dp.toPx(),
                visibleRange = visibleRange
            )
            drawLineSeries(
                values = renderData.gusts,
                domain = domain,
                color = onSurface.copy(alpha = 0.58f),
                strokeWidth = 1.6.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())),
                pointRadius = 1.8.dp.toPx(),
                visibleRange = visibleRange
            )
            drawLineSeries(
                values = renderData.winds,
                domain = domain,
                color = wind,
                strokeWidth = 2.4.dp.toPx(),
                pointRadius = 2.4.dp.toPx(),
                visibleRange = visibleRange
            )
            drawSelectedRuler(points.size, selectedIndex, onSurface)
            renderData.winds.getOrNull(selectedIndex)?.let { value ->
                drawCircle(
                    color = wind,
                    radius = 4.5.dp.toPx(),
                    center = Offset(pointCenterX(selectedIndex, points.size), valueToYPx(value, domain, size.height))
                )
            }
            drawWindDirectionArrows(
                directions = renderData.directions,
                color = directionColor,
                visibleRange = visibleRange
            )
        }
        // Un seul noeud de sémantique suffit pour les tests : les 240 flèches
        // sont désormais dessinées dans le Canvas principal au lieu d'être 240 Icons.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(PlotBottomPadding)
                .align(Alignment.BottomStart)
                .testTag(TAG_GRAPHIC_WIND_DIRECTION_ARROW)
        )
        points.getOrNull(selectedIndex)?.let { selected ->
            WindSelectionBadge(
                mean = selected.windKmh?.let { units.speed(it) } ?: "—",
                gust = selected.displayWindGustKmh?.let { "$gustShort ${units.speed(it)}" },
                direction = windCardinal(selected.windDirectionDeg, androidx.compose.ui.platform.LocalConfiguration.current.locales[0]),
                selectedIndex = selectedIndex,
                pointCount = points.size
            )
        }
    }
}

/** The same canonical (metric) domains feed the axis labels and Canvas curves. */
internal data class GraphicPlotDomains(
    val temperature: PlotDomain,
    val rain: PlotDomain,
    val humidity: PlotDomain,
    val wind: PlotDomain,
    val pressure: PlotDomain
)

/**
 * Viewport-only vertical auto-fit. The two overscan points are intentionally
 * included so that Bezier curves do not clip as they enter the visible area.
 * Domain extrema are scanned without temporary lists, reducing GC work during
 * horizontal scrolling. Nothing is stored in a forecast/cache.
 */
internal fun graphicViewportDomains(
    points: List<SimplifiedTimelinePoint>,
    viewport: IntRange
): GraphicPlotDomains {
    val first = viewport.first.coerceIn(0, points.size)
    val lastExclusive = (viewport.last.toLong() + 1L).coerceIn(first.toLong(), points.size.toLong()).toInt()
    val visible = points.subList(first, lastExclusive)
    return GraphicPlotDomains(
        temperature = temperatureDomain(visible),
        rain = rainDomain(visible, minimumMax = 0.1),
        humidity = humidityDomain(visible),
        wind = windDomain(visible),
        pressure = pressureDomain(visible)
    )
}

/** RH is always bounded to 0–100%, but the displayed range can zoom locally. */
internal fun humidityDomain(points: List<SimplifiedTimelinePoint>): PlotDomain {
    var lo = Double.POSITIVE_INFINITY
    var hi = Double.NEGATIVE_INFINITY
    for (point in points) {
        val humidity = point.humidityPercent ?: continue
        if (humidity !in 0..100) continue
        val value = humidity.toDouble()
        if (value < lo) lo = value
        if (value > hi) hi = value
    }
    if (lo == Double.POSITIVE_INFINITY) return PlotDomain(0.0, 100.0, listOf(0.0, 50.0, 100.0))
    val span = max(20.0, (hi - lo) * 1.4)
    val center = (lo + hi) / 2.0
    var min = floor((center - span / 2.0) / 5.0) * 5.0
    var max = ceil((center + span / 2.0) / 5.0) * 5.0
    if (min < 0.0) { max -= min; min = 0.0 }
    if (max > 100.0) { min -= max - 100.0; max = 100.0 }
    min = min.coerceAtLeast(0.0)
    max = max.coerceAtMost(100.0)
    return PlotDomain(min, max, listOf(min, (min + max) / 2.0, max))
}

/** Wind is not a bar plot: it need not start at zero when all speeds are high. */
internal fun windDomain(points: List<SimplifiedTimelinePoint>): PlotDomain {
    var lo = Double.POSITIVE_INFINITY
    var hi = Double.NEGATIVE_INFINITY
    fun include(candidate: Double?) {
        val value = metricPlotValue(candidate) ?: return
        if (value < 0.0) return
        if (value < lo) lo = value
        if (value > hi) hi = value
    }
    for (point in points) {
        include(point.windKmh)
        include(point.displayWindGustKmh)
    }
    if (lo == Double.POSITIVE_INFINITY) return PlotDomain(0.0, 20.0, listOf(0.0, 10.0, 20.0))
    val spread = hi - lo
    val padding = max(1.0, spread * 0.12)
    val span = max(4.0, spread + 2.0 * padding)
    val center = (lo + hi) / 2.0
    val min = floor((center - span / 2.0).coerceAtLeast(0.0))
    val max = ceil((center + span / 2.0).coerceAtLeast(min + 4.0))
    return PlotDomain(min, max, linearTicks(min, max, 4))
}

/** Independent pressure series: a zero baseline would hide realistic hPa variations. */
internal fun pressureDomain(points: List<SimplifiedTimelinePoint>): PlotDomain {
    var lo = Double.POSITIVE_INFINITY
    var hi = Double.NEGATIVE_INFINITY
    for (point in points) {
        val value = metricPlotValue(point.pressureHpa) ?: continue
        if (value < lo) lo = value
        if (value > hi) hi = value
    }
    if (lo == Double.POSITIVE_INFINITY) return PlotDomain(980.0, 1040.0, listOf(980.0, 1000.0, 1020.0, 1040.0))
    val pad = max(0.8, (hi - lo) * 0.12)
    val min = floor(lo - pad)
    val max = ceil(hi + pad).coerceAtLeast(min + 2.0)
    return PlotDomain(min, max, linearTicks(min, max, 5))
}

@Composable
private fun PressurePlot(
    points: List<SimplifiedTimelinePoint>,
    renderData: GraphicRenderData,
    visibleRange: IntRange,
    domain: PlotDomain,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    units: WeatherUnits = LocalWeatherUnits.current
) {
    val accent = MaterialTheme.colorScheme.tertiary
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    val onSurface = MaterialTheme.colorScheme.onSurface
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.52f)
    Box(modifier) {
        Canvas(
            modifier = Modifier.fillMaxSize().pointerInput(points.size) {
                detectTapGestures { offset ->
                    onSelectIndex(indexForX(offset.x, size.width.toFloat(), points.size))
                }
            }
        ) {
            drawTimelineBackground(
                pointCount = points.size,
                daylight = renderData.daylight,
                heatColors = emptyList(),
                agreementColors = emptyList(),
                showAgreement = false,
                surface = surface,
                night = onSurface.copy(alpha = 0.055f),
                heatAlpha = 0f,
                visibleRange = visibleRange
            )
            drawTimelineGrid(renderData.hours, domain, grid, visibleRange)
            drawLineSeries(
                values = renderData.pressures,
                domain = domain,
                color = accent,
                strokeWidth = 2.5.dp.toPx(),
                pointRadius = 2.dp.toPx(),
                visibleRange = visibleRange
            )
            drawSelectedRuler(points.size, selectedIndex, onSurface)
            renderData.pressures.getOrNull(selectedIndex)?.let { value ->
                drawCircle(
                    color = accent,
                    radius = 4.5.dp.toPx(),
                    center = Offset(pointCenterX(selectedIndex, points.size), valueToYPx(value, domain, size.height))
                )
            }
        }
        points.getOrNull(selectedIndex)?.let { selected ->
            StructuredSelectionBadge(
                icon = Icons.Outlined.Speed,
                accent = accent,
                primary = units.format(selected.pressureHpa, WeatherUnit.PRESSURE, if (units.pressureInInHg) 2 else 0),
                primaryTag = "graphic_pressure_tooltip_value",
                secondary = emptyList(),
                containerTag = TAG_GRAPHIC_PRESSURE_TOOLTIP,
                selectedIndex = selectedIndex,
                pointCount = points.size,
                yOffset = 45.dp
            )
        }
    }
}

@Composable
private fun TemperatureSelectionBadge(
    value: String,
    range: String?,
    apparent: String? = null,
    dewPoint: String? = null,
    selectedIndex: Int,
    pointCount: Int,
    yOffset: Dp = 6.dp
) {
    StructuredSelectionBadge(
        icon = Icons.Outlined.Thermostat,
        accent = temperatureMetricAccent(),
        primary = value,
        primaryTag = TAG_GRAPHIC_TEMPERATURE_TOOLTIP_VALUE,
        secondary = listOfNotNull(
            range?.let { SelectionBadgeSegment(it, TAG_GRAPHIC_TEMPERATURE_TOOLTIP_RANGE) },
            apparent?.let { SelectionBadgeSegment(
                stringResource(R.string.apparent_temperature_label, it), "graphic_apparent_tooltip"
            ) },
            dewPoint?.let { SelectionBadgeSegment(
                stringResource(R.string.metric_dew_point) + ": " + it, "graphic_dew_point_tooltip_value"
            ) }
        ),
        containerTag = TAG_GRAPHIC_TEMPERATURE_TOOLTIP,
        selectedIndex = selectedIndex,
        pointCount = pointCount,
        yOffset = yOffset
    )
}

@Composable
private fun RainSelectionBadge(
    amount: String,
    probability: String?,
    humidity: String? = null,
    selectedIndex: Int,
    pointCount: Int
) {
    StructuredSelectionBadge(
        icon = Icons.Outlined.WaterDrop,
        accent = precipitationMetricAccent(),
        primary = amount,
        primaryTag = TAG_GRAPHIC_RAIN_TOOLTIP_AMOUNT,
        secondary = listOfNotNull(
            probability?.let { SelectionBadgeSegment(it, TAG_GRAPHIC_RAIN_TOOLTIP_PROBABILITY) },
            humidity?.let { SelectionBadgeSegment(
                stringResource(R.string.metric_humidity) + ": " + it, "graphic_humidity_tooltip_value"
            ) }
        ),
        containerTag = TAG_GRAPHIC_RAIN_TOOLTIP,
        selectedIndex = selectedIndex,
        pointCount = pointCount
    )
}

@Composable
private fun WindSelectionBadge(
    mean: String,
    gust: String?,
    direction: String?,
    selectedIndex: Int,
    pointCount: Int
) {
    StructuredSelectionBadge(
        icon = Icons.Outlined.Air,
        accent = windMetricAccent(),
        primary = mean,
        primaryTag = TAG_GRAPHIC_WIND_TOOLTIP_MEAN,
        secondary = listOfNotNull(
            gust?.let { SelectionBadgeSegment(it, TAG_GRAPHIC_WIND_TOOLTIP_GUST) },
            direction?.let { SelectionBadgeSegment(it, TAG_GRAPHIC_WIND_TOOLTIP_DIRECTION) }
        ),
        containerTag = TAG_GRAPHIC_WIND_TOOLTIP,
        selectedIndex = selectedIndex,
        pointCount = pointCount
    )
}

private data class SelectionBadgeSegment(
    val text: String,
    val tag: String
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StructuredSelectionBadge(
    icon: ImageVector,
    accent: Color,
    primary: String,
    primaryTag: String,
    secondary: List<SelectionBadgeSegment>,
    containerTag: String,
    selectedIndex: Int,
    pointCount: Int,
    yOffset: Dp = 6.dp
) {
    val density = LocalDensity.current
    var badgeWidthPx by remember(containerTag) { mutableIntStateOf(0) }
    val hourWidthPx = with(density) { GraphicHourWidth.toPx() }
    val trackWidthPx = hourWidthPx * pointCount
    val centerPx = hourWidthPx * (selectedIndex + 0.5f)
    val xPx = selectionBadgeStartPx(
        centerPx = centerPx,
        trackWidthPx = trackWidthPx,
        badgeWidthPx = badgeWidthPx
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .offset(y = yOffset)
    ) {
        Surface(
            modifier = Modifier
                .offset { IntOffset(xPx, 0) }
                .onSizeChanged { badgeWidthPx = it.width }
                .testTag(containerTag),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.96f),
            tonalElevation = 2.dp
        ) {
            FlowRow(
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = accent
                    )
                    Text(
                        text = primary,
                        modifier = Modifier.testTag(primaryTag),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                secondary.forEach { segment ->
                    Text(
                        text = segment.text,
                        modifier = Modifier.testTag(segment.tag),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

internal fun selectionBadgeStartPx(
    centerPx: Float,
    trackWidthPx: Float,
    badgeWidthPx: Int
): Int {
    if (badgeWidthPx <= 0) return centerPx.toInt().coerceAtLeast(0)
    val maxStart = (trackWidthPx - badgeWidthPx).coerceAtLeast(0f)
    return (centerPx - badgeWidthPx / 2f)
        .coerceIn(0f, maxStart)
        .toInt()
}

/**
 * Preformatted labels for the virtualized chart axis. A scroll or selection
 * change must not repeatedly allocate ZonedDateTime objects and formatters.
 * All labels are recomputed only when the data, time zone or locale changes.
 */
internal data class GraphicTimeAxisLabels(
    val dates: List<LocalDate?>,
    val hours: List<Int?>,
    val hourLabels: List<String>,
    val daySpans: List<GraphicDaySpan>,
    val dayLabels: Map<LocalDate, String>
)

internal fun buildGraphicTimeAxisLabels(
    points: List<SimplifiedTimelinePoint>,
    zone: ZoneId,
    locale: Locale,
    clockPreference: com.meteocompare.app.domain.model.ClockFormatPreference =
        com.meteocompare.app.domain.model.ClockFormatPreference.AUTO
): GraphicTimeAxisLabels {
    val hourFormatter = WeatherTimeFormat.hourPadded(locale, clockPreference)
    val dayFormatter = DateTimeFormatter.ofPattern("EEE d MMM", locale)
    val zoned = points.map { it.instant?.atZone(zone) }
    val dates = zoned.map { it?.toLocalDate() }
    val spans = graphicDaySpans(dates)
    return GraphicTimeAxisLabels(
        dates = dates,
        hours = zoned.map { it?.hour },
        hourLabels = zoned.map { it?.format(hourFormatter).orEmpty() },
        daySpans = spans,
        dayLabels = spans.mapNotNull { it.date }.distinct().associateWith { it.format(dayFormatter) }
    )
}

/** Top: day / hour. Bottom: hour / day. Both use identical labels and x positions. */
@Composable
private fun GraphicTimeAxis(
    labels: GraphicTimeAxisLabels,
    selectedIndex: Int,
    visibleRange: IntRange,
    compactClockLabels: Boolean,
    dayFirst: Boolean,
    modifier: Modifier = Modifier
) {
    val selectedDate = labels.dates.getOrNull(selectedIndex)
    val primary = MaterialTheme.colorScheme.primary
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val separator = primary.copy(alpha = 0.30f)

    Column(modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
        if (dayFirst) {
            GraphicDayAxisRow(labels, selectedDate, primary, separator, visibleRange)
            GraphicHourAxisRow(labels, selectedIndex, primary, onSurfaceVariant, separator,
                compactClockLabels, visibleRange)
        } else {
            GraphicHourAxisRow(labels, selectedIndex, primary, onSurfaceVariant, separator,
                compactClockLabels, visibleRange)
            GraphicDayAxisRow(labels, selectedDate, primary, separator, visibleRange)
        }
    }
}

@Composable
private fun GraphicDayAxisRow(
    labels: GraphicTimeAxisLabels,
    selectedDate: LocalDate?,
    primary: Color,
    separator: Color,
    visibleRange: IntRange
) {
    Box(Modifier.fillMaxWidth().height(28.dp).testTag(TAG_GRAPHIC_DAY_ROW)) {
        labels.daySpans.forEach { span ->
            if (span.last < visibleRange.first || span.first > visibleRange.last) return@forEach
            val isSelectedDay = span.date != null && span.date == selectedDate
            val background = when {
                isSelectedDay -> primary.copy(alpha = 0.075f)
                span.dayIndex % 2 == 0 -> MaterialTheme.colorScheme.surfaceContainerLow
                else -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f)
            }
            Box(
                modifier = Modifier
                    .offset(x = GraphicHourWidth * span.first.toFloat())
                    .width(GraphicHourWidth * (span.last - span.first + 1).toFloat())
                    .height(28.dp)
                    .background(background)
                    .testTag(TAG_GRAPHIC_DAY_HEADER)
            ) {
                if (span.first > 0) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(separator)
                    )
                }
                Text(
                    text = span.date?.let(labels.dayLabels::get).orEmpty(),
                    modifier = Modifier.align(Alignment.CenterStart).padding(start = 9.dp, end = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isSelectedDay) primary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun GraphicHourAxisRow(
    labels: GraphicTimeAxisLabels,
    selectedIndex: Int,
    primary: Color,
    onSurfaceVariant: Color,
    separator: Color,
    useCompactClockLabels: Boolean,
    visibleRange: IntRange
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .testTag(TAG_GRAPHIC_HOUR_ROW)
    ) {
        visibleRange.forEach { index ->
            if (index !in labels.hourLabels.indices) return@forEach
            val hourLabel = labels.hourLabels[index]
            val isSelected = index == selectedIndex
            val isDayStart = index > 0 && labels.dates.getOrNull(index) != labels.dates.getOrNull(index - 1)
            val isMidnight = labels.hours[index] == 0
            Box(
                modifier = Modifier
                    .offset(x = GraphicHourWidth * index.toFloat())
                    .width(GraphicHourWidth)
                    .fillMaxHeight()
                    .testTag(TAG_GRAPHIC_HOUR_CELL),
                contentAlignment = Alignment.Center
            ) {
                if (isDayStart) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .width(2.dp)
                            .fillMaxHeight()
                            .background(separator)
                    )
                }
                if (isSelected) {
                    Surface(
                        shape = RoundedCornerShape(9.dp),
                        color = primary.copy(alpha = 0.13f),
                        contentColor = primary
                    ) {
                        Text(
                            text = hourLabel,
                            modifier = Modifier.padding(horizontal = if (useCompactClockLabels) 3.dp else 7.dp, vertical = 5.dp),
                            style = if (useCompactClockLabels) MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp)
                                else MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                } else {
                    Text(
                        text = hourLabel,
                        style = if (useCompactClockLabels) MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp)
                            else MaterialTheme.typography.labelSmall,
                        color = if (isMidnight) primary else onSurfaceVariant,
                        fontWeight = if (isMidnight) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 4.dp)
                        .width(if (isMidnight) 2.dp else 1.dp)
                        .height(if (isMidnight) 6.dp else 4.dp)
                        .background(
                            if (isMidnight) primary.copy(alpha = 0.55f)
                            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                        )
                )
            }
        }
    }
}

internal data class GraphicDaySpan(
    val first: Int,
    val last: Int,
    val date: LocalDate?,
    val dayIndex: Int
)

internal fun graphicDaySpans(dates: List<LocalDate?>): List<GraphicDaySpan> {
    if (dates.isEmpty()) return emptyList()
    val result = ArrayList<GraphicDaySpan>()
    var start = 0
    var dayIndex = 0
    while (start < dates.size) {
        val date = dates[start]
        var end = start
        while (end + 1 < dates.size && dates[end + 1] == date) end++
        result += GraphicDaySpan(start, end, date, dayIndex)
        start = end + 1
        dayIndex++
    }
    return result
}

@Composable
internal fun GraphicVigilanceLane(
    vigilance: VigilanceForecast?,
    city: City,
    points: List<SimplifiedTimelinePoint>,
    modifier: Modifier = Modifier,
    loading: Boolean = false
) {
    val start = points.firstOrNull()?.instant
    val end = points.lastOrNull()?.instant?.plusSeconds(3_600)
    val status = remember(city, vigilance, start, end, loading) {
        officialVigilanceStatus(city, vigilance, start, end, loading)
    }
    val alerts = remember(city, vigilance, start, end) {
        if (!city.isFrenchLocation || start == null || end == null) emptyList()
        else vigilance?.activeAlerts.orEmpty().mapNotNull { alert ->
            val intervals = alert.intervals.filter { interval ->
                val begin = interval.begin ?: return@filter false
                val finish = interval.end ?: return@filter false
                begin < finish && begin < end && finish > start
            }
            if (intervals.isEmpty()) null else alert to intervals
        }.take(3)
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(bottomEnd = 14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.75f))
            .padding(vertical = 8.dp)
    ) {
        if (alerts.isEmpty() || start == null || end == null) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val allClear = status == OfficialVigilanceStatus.NO_ALERT
                Text(if (allClear) "✓" else "ⓘ", color = if (allClear) Color(0xFF43A047)
                    else MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(when (status) {
                        OfficialVigilanceStatus.NO_ALERT -> R.string.graphic_view_no_vigilance
                        OfficialVigilanceStatus.UNSUPPORTED_LOCATION -> R.string.vigilance_unsupported_location
                        OfficialVigilanceStatus.LOADING -> R.string.vigilance_loading_lot1
                        OfficialVigilanceStatus.UNAVAILABLE -> R.string.vigilance_data_unavailable
                        OfficialVigilanceStatus.STALE -> R.string.vigilance_cached_warning
                        OfficialVigilanceStatus.INCOMPLETE_PERIOD -> R.string.vigilance_incomplete_period
                        OfficialVigilanceStatus.ALERT -> R.string.vigilance_timing_unavailable_lot1
                    }),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                alerts.forEach { (alert, intervals) ->
                    Box(Modifier.fillMaxWidth().height(28.dp)) {
                        intervals.forEach { interval ->
                            val begin = maxOf(start, requireNotNull(interval.begin))
                            val finish = minOf(end, requireNotNull(interval.end))
                            val totalSeconds = (end.epochSecond - start.epochSecond).coerceAtLeast(1)
                            val leftFraction = (begin.epochSecond - start.epochSecond).toFloat() / totalSeconds
                            val widthFraction = (finish.epochSecond - begin.epochSecond).toFloat() / totalSeconds
                            val left = GraphicHourWidth * points.size.toFloat() * leftFraction
                            val width = (GraphicHourWidth * points.size.toFloat() * widthFraction).coerceAtLeast(12.dp)
                            val color = vigilanceColor(interval.color)
                            Surface(
                                modifier = Modifier.offset(x = left).width(width).height(28.dp),
                                shape = RoundedCornerShape(7.dp),
                                color = color.copy(alpha = 0.20f),
                                contentColor = MaterialTheme.colorScheme.onSurface
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(vigilanceIcon(alert.phenomenon), style = MaterialTheme.typography.labelSmall)
                                    if (width > 72.dp) {
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            vigilancePhenomenonLabel(alert.phenomenon),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun vigilancePhenomenonLabel(phenomenon: VigilancePhenomenon): String = stringResource(
    when (phenomenon) {
        VigilancePhenomenon.WIND -> R.string.vigilance_phenomenon_wind
        VigilancePhenomenon.RAIN_FLOOD -> R.string.vigilance_phenomenon_rain_flood
        VigilancePhenomenon.THUNDERSTORMS -> R.string.vigilance_phenomenon_thunderstorms
        VigilancePhenomenon.FLOODS -> R.string.vigilance_phenomenon_floods
        VigilancePhenomenon.SNOW_ICE -> R.string.vigilance_phenomenon_snow_ice
        VigilancePhenomenon.HEATWAVE -> R.string.vigilance_phenomenon_heatwave
        VigilancePhenomenon.EXTREME_COLD -> R.string.vigilance_phenomenon_extreme_cold
        VigilancePhenomenon.AVALANCHES -> R.string.vigilance_phenomenon_avalanches
        VigilancePhenomenon.COASTAL_FLOODING -> R.string.vigilance_phenomenon_coastal_flooding
        VigilancePhenomenon.UNKNOWN -> R.string.vigilance_phenomenon_unknown
    }
)

private fun vigilanceIcon(phenomenon: VigilancePhenomenon): String = when (phenomenon) {
    VigilancePhenomenon.WIND -> "↝"
    VigilancePhenomenon.RAIN_FLOOD -> "☂"
    VigilancePhenomenon.THUNDERSTORMS -> "ϟ"
    VigilancePhenomenon.FLOODS -> "≋"
    VigilancePhenomenon.SNOW_ICE -> "❄"
    VigilancePhenomenon.HEATWAVE -> "☀"
    VigilancePhenomenon.EXTREME_COLD -> "✦"
    VigilancePhenomenon.AVALANCHES -> "▲"
    VigilancePhenomenon.COASTAL_FLOODING -> "≈"
    VigilancePhenomenon.UNKNOWN -> "!"
}

private fun vigilanceColor(color: VigilanceColor): Color = when (color) {
    VigilanceColor.GREEN -> Color(0xFF43A047)
    VigilanceColor.YELLOW -> Color(0xFFFFC928)
    VigilanceColor.ORANGE -> Color(0xFFF57C00)
    VigilanceColor.RED -> Color(0xFFD32F2F)
}

internal data class PlotDomain(
    val min: Double,
    val max: Double,
    val ticks: List<Double>
)

private data class AgreementPalette(
    val high: Color,
    val medium: Color,
    val low: Color
) {
    fun colorFor(percent: Int?): Color = when {
        percent == null -> medium.copy(alpha = 0f)
        percent >= 80 -> high
        percent >= 50 -> medium
        else -> low
    }
}

internal fun temperatureDomain(points: List<SimplifiedTimelinePoint>): PlotDomain {
    var rawMin = Double.POSITIVE_INFINITY
    var rawMax = Double.NEGATIVE_INFINITY
    fun include(candidate: Double?) {
        val value = metricPlotValue(candidate) ?: return
        if (value < rawMin) rawMin = value
        if (value > rawMax) rawMax = value
    }
    for (point in points) {
        include(point.temperatureMinAcrossModels)
        include(point.temperatureC)
        include(point.temperatureMaxAcrossModels)
        include(point.apparentTemperatureC)
        include(point.dewPointC)
    }
    if (rawMin == Double.POSITIVE_INFINITY) return PlotDomain(0.0, 30.0, listOf(0.0, 10.0, 20.0, 30.0))
    val padding = max(0.8, (rawMax - rawMin) * 0.10)
    val min = floor(rawMin - padding)
    val max = ceil(rawMax + padding).coerceAtLeast(min + 2.0)
    return PlotDomain(min, max, linearTicks(min, max, 5))
}

private fun rainDomain(points: List<SimplifiedTimelinePoint>, minimumMax: Double): PlotDomain {
    var rawMax = minimumMax
    for (point in points) {
        val value = metricPlotValue(rainAmount(point)) ?: continue
        if (value > rawMax) rawMax = value
    }
    // Precipitation bars must start at 0, but a drizzle must not be scaled
    // against distant heavy-rain hours or an arbitrary 1 mm/h minimum.
    val padded = rawMax * 1.12
    val roundStep = 10.0.pow(floor(kotlin.math.log10(padded)) - 1.0)
    val max = ceil(padded / roundStep) * roundStep
    return PlotDomain(0.0, max, linearTicks(0.0, max, 4))
}

private fun linearTicks(min: Double, max: Double, count: Int): List<Double> =
    (0 until count).map { index -> min + (max - min) * index / (count - 1).coerceAtLeast(1) }

private fun valueToYDp(value: Double, domain: PlotDomain, height: Dp, topPadding: Dp = PlotTopPadding): Dp {
    val usable = height - topPadding - PlotBottomPadding
    val fraction = ((domain.max - value) / (domain.max - domain.min)).coerceIn(0.0, 1.0).toFloat()
    return topPadding + usable * fraction
}

private fun DrawScope.valueToYPx(value: Double, domain: PlotDomain, heightPx: Float, topPadding: Dp = PlotTopPadding): Float {
    val top = topPadding.toPx()
    val bottom = PlotBottomPadding.toPx()
    val usable = (heightPx - top - bottom).coerceAtLeast(1f)
    val fraction = ((domain.max - value) / (domain.max - domain.min)).coerceIn(0.0, 1.0).toFloat()
    return top + usable * fraction
}

private fun DrawScope.drawTimelineBackground(
    pointCount: Int,
    daylight: List<Boolean>,
    heatColors: List<Color?>,
    agreementColors: List<Color>,
    showAgreement: Boolean,
    surface: Color,
    night: Color,
    heatAlpha: Float = 0.11f,
    visibleRange: IntRange = 0 until pointCount
) {
    if (pointCount <= 0) return
    val width = size.width / pointCount
    // Le fond uniforme n'a pas besoin d'être redessiné cellule par cellule.
    drawRect(surface, topLeft = Offset.Zero, size = size)
    visibleRange.forEach { index ->
        if (index !in 0 until pointCount) return@forEach
        val left = index * width
        if (!daylight.getOrElse(index) { true }) {
            drawRect(night, topLeft = Offset(left, 0f), size = Size(width, size.height))
        }
        heatColors.getOrNull(index)?.let { heat ->
            drawRect(
                heat.copy(alpha = (heat.alpha * heatAlpha).coerceIn(0f, 1f)),
                topLeft = Offset(left, 0f),
                size = Size(width, size.height)
            )
        }
        if (showAgreement) {
            val agreement = agreementColors.getOrElse(index) { Color.Transparent }
            drawRect(
                agreement.copy(alpha = (agreement.alpha * 0.075f).coerceIn(0f, 1f)),
                topLeft = Offset(left, 0f),
                size = Size(width, size.height)
            )
        }
    }
}

private fun DrawScope.drawTimelineGrid(
    hours: List<Int?>,
    domain: PlotDomain,
    color: Color,
    visibleRange: IntRange = hours.indices,
    topPadding: Dp = PlotTopPadding
) {
    if (hours.isEmpty()) return
    domain.ticks.forEach { tick ->
        val y = valueToYPx(tick, domain, size.height, topPadding)
        drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
    }
    val width = size.width / hours.size
    visibleRange.forEach { index ->
        val hour = hours.getOrNull(index) ?: return@forEach
        if (index > 0 && hour == 0) {
            val x = index * width
            drawLine(color.copy(alpha = 0.9f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5.dp.toPx())
        } else if (hour % 6 == 0) {
            val x = index * width
            drawLine(color.copy(alpha = 0.55f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 0.8.dp.toPx())
        }
    }
}

/**
 * Shape-preserving cubic controls for evenly spaced hourly samples.
 * The harmonic-mean tangents flatten at extrema and cannot create new peaks.
 * Unlike Catmull-Rom smoothing, this never overshoots the adjacent forecasts.
 */
internal data class GraphicSmoothControls(val first: Double, val second: Double)

internal fun graphicSmoothControls(
    previous: Double?, start: Double, end: Double, next: Double?
): GraphicSmoothControls {
    val change = end - start
    fun tangent(before: Double?, after: Double?): Double {
        val incoming = before ?: return change
        val outgoing = after ?: return change
        if (incoming == 0.0 || outgoing == 0.0 || (incoming > 0.0) != (outgoing > 0.0)) return 0.0
        return 2.0 * incoming * outgoing / (incoming + outgoing)
    }
    val left = tangent(previous?.let { start - it }, change)
    val right = tangent(change, next?.let { it - end })
    return GraphicSmoothControls(start + left / 3.0, end - right / 3.0)
}

private fun DrawScope.drawAgreementHalo(
    values: List<Double?>,
    domain: PlotDomain,
    colors: List<Color>,
    enabled: Boolean,
    strokeWidth: Float,
    visibleRange: IntRange = values.indices
) {
    if (!enabled || values.size < 2) return
    val start = visibleRange.first.coerceAtLeast(0)
    val endExclusive = minOf(visibleRange.last + 1, values.lastIndex)
    val segment = Path()
    val slotWidth = size.width / values.size
    for (index in start until endExclusive) {
        val a = values[index] ?: continue
        val b = values[index + 1] ?: continue
        val controls = graphicSmoothControls(values.getOrNull(index - 1), a, b, values.getOrNull(index + 2))
        val x = pointCenterX(index, values.size)
        val nextX = x + slotWidth
        segment.reset()
        segment.moveTo(x, valueToYPx(a, domain, size.height))
        segment.cubicTo(
            x + slotWidth / 3f, valueToYPx(controls.first, domain, size.height),
            nextX - slotWidth / 3f, valueToYPx(controls.second, domain, size.height),
            nextX, valueToYPx(b, domain, size.height)
        )
        val agreement = colors.getOrElse(index) { Color.Transparent }
        drawPath(
            path = segment,
            color = agreement.copy(alpha = (agreement.alpha * 0.34f).coerceIn(0f, 1f)),
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/** Renders one continuous anti-aliased curve per uninterrupted run of hourly values. */
private fun DrawScope.drawLineSeries(
    values: List<Double?>,
    domain: PlotDomain,
    color: Color,
    strokeWidth: Float,
    pathEffect: PathEffect? = null,
    pointRadius: Float = 0f,
    visibleRange: IntRange = values.indices,
    topPadding: Dp = PlotTopPadding
) {
    if (values.isEmpty()) return
    val start = visibleRange.first.coerceAtLeast(0)
    val endExclusive = minOf(visibleRange.last + 1, values.lastIndex)
    val path = Path()
    val slotWidth = size.width / values.size
    var segmentStarted = false
    var hasSegments = false
    for (index in start until endExclusive) {
        val a = values[index]
        val b = values[index + 1]
        if (a == null || b == null) {
            segmentStarted = false // Break across missing model values.
            continue
        }
        val x = pointCenterX(index, values.size)
        val nextX = x + slotWidth
        if (!segmentStarted) {
            path.moveTo(x, valueToYPx(a, domain, size.height, topPadding))
            segmentStarted = true
        }
        val controls = graphicSmoothControls(values.getOrNull(index - 1), a, b, values.getOrNull(index + 2))
        path.cubicTo(
            x + slotWidth / 3f, valueToYPx(controls.first, domain, size.height, topPadding),
            nextX - slotWidth / 3f, valueToYPx(controls.second, domain, size.height, topPadding),
            nextX, valueToYPx(b, domain, size.height, topPadding)
        )
        hasSegments = true
    }
    if (hasSegments) {
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round,
                join = StrokeJoin.Round, pathEffect = pathEffect)
        )
    }
    if (pointRadius > 0f) {
        for (index in visibleRange) {
            if (index !in values.indices) continue
            val value = values[index] ?: continue
            drawCircle(
                color = color,
                radius = pointRadius,
                center = Offset(pointCenterX(index, values.size),
                    valueToYPx(value, domain, size.height, topPadding))
            )
        }
    }
}

private fun DrawScope.drawWindDirectionArrows(
    directions: List<Int?>,
    color: Color,
    visibleRange: IntRange = directions.indices
) {
    if (directions.isEmpty()) return
    val slotWidth = size.width / directions.size
    val centerY = size.height - PlotBottomPadding.toPx() / 2f
    val halfLength = 5.2.dp.toPx()
    val head = 2.8.dp.toPx()
    val stroke = 1.25.dp.toPx()

    visibleRange.forEach { index ->
        val direction = directions.getOrNull(index) ?: return@forEach
        val center = Offset((index + 0.5f) * slotWidth, centerY)
        rotate(degrees = windArrowRotation(direction), pivot = center) {
            val tip = Offset(center.x, center.y - halfLength)
            val tail = Offset(center.x, center.y + halfLength)
            drawLine(color, tail, tip, strokeWidth = stroke, cap = StrokeCap.Round)
            drawLine(
                color,
                tip,
                Offset(center.x - head, center.y - halfLength + head),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
            drawLine(
                color,
                tip,
                Offset(center.x + head, center.y - halfLength + head),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }
}

private fun DrawScope.drawSelectedRuler(
    pointCount: Int,
    selectedIndex: Int,
    color: Color
) {
    if (selectedIndex !in 0 until pointCount) return
    val x = pointCenterX(selectedIndex, pointCount)
    drawLine(
        color = color.copy(alpha = 0.38f),
        start = Offset(x, 0f),
        end = Offset(x, size.height),
        strokeWidth = 1.2.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
    )
}

private fun DrawScope.pointCenterX(index: Int, count: Int): Float =
    (index + 0.5f) * (size.width / count.coerceAtLeast(1))

internal fun indexForX(x: Float, width: Float, count: Int): Int {
    if (count <= 1 || width <= 0f) return 0
    return floor((x / width) * count).toInt().coerceIn(0, count - 1)
}

internal fun daylightFlags(
    points: List<SimplifiedTimelinePoint>,
    solarByDate: Map<LocalDate, GraphicSolarWindow>,
    zone: ZoneId
): List<Boolean> = points.map { point ->
    val instant = point.instant ?: return@map true
    val date = instant.atZone(zone).toLocalDate()
    val window = solarByDate[date] ?: return@map true
    val sunrise = window.sunrise ?: return@map true
    val sunset = window.sunset ?: return@map true
    !instant.isBefore(sunrise) && instant.isBefore(sunset)
}

private fun rainAmount(point: SimplifiedTimelinePoint): Double? =
    point.precipitationMm ?: point.precipitationConditionalMm

private fun format(value: Double, decimals: Int): String =
    "%1$.${decimals}f".format(Locale.getDefault(), value)

private fun formatRange(min: Double?, max: Double?, unit: WeatherUnit, decimals: Int, units: WeatherUnits): String =
    if (min != null && max != null) "${units.value(min, unit, decimals)}–${units.format(max, unit, decimals)}" else "—"
