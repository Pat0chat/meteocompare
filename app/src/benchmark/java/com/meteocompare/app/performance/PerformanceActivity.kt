package com.meteocompare.app.performance

import android.os.Bundle
import android.os.Build
import android.os.Trace
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.ExperimentalComposeUiApi
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.usecase.ConfidenceCalculator
import com.meteocompare.app.domain.usecase.EqualWeighting
import com.meteocompare.app.ui.citydetail.*
import com.meteocompare.app.ui.citylist.*
import com.meteocompare.app.ui.components.HomeDiagnosticConvergence
import com.meteocompare.app.ui.components.LocalHomeDiagnosticConvergence
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** Offline UI fixture, packaged exclusively in the benchmark variant. */
class PerformanceActivity : ComponentActivity() {
    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Date relative to execution so the real detail's current-day logic stays valid.
        val now = Instant.now().truncatedTo(ChronoUnit.HOURS)
        val today = now.atZone(ZoneOffset.UTC).toLocalDate()
        val dates = List(10) { today.plusDays(it.toLong()) }
        val hours = List(264) { today.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(it * 3600L) }
        val city = City("perf0", "Benchmark City 0", country = "Test", latitude = 0.0, longitude = 0.0, timezone = "UTC")
        val models = listOf(WeatherModel.GFS, WeatherModel.ECMWF, WeatherModel.ICON_GLOBAL)
        val forecast = CityForecast(city, models.mapIndexed { m, model ->
            model to ForecastSeries(model, HourlyForecast(hours,
                hours.indices.map { 20.0 + m + it % 8 }, hours.indices.map { if (it % 9 == 0) 1.0 else 0.0 },
                hours.indices.map { 10.0 + m }, weatherCode = hours.indices.map { if (it % 9 == 0) 61 else 1 },
                cloudCover = hours.indices.map { 30 }, cape = hours.indices.map { 500.0 + it % 8 * 200 }),
                DailyForecast(dates, dates.indices.map { 28.0 + m }, dates.indices.map { 16.0 + m },
                    dates.indices.map { 2.0 }, dates.indices.map { 18.0 }, weatherCode = dates.indices.map { 1 }))
        }.toMap(), fetchedAt = now)
        val calc = ConfidenceCalculator(EqualWeighting())
        val weekly = calc.weeklyConfidence(forecast)
        val detail = CityDetailUiState.Loaded(forecast, weekly, calc.hourlyTemperatureConfidence(forecast),
            hourlyPrecipBands = calc.hourlyPrecipitationConfidence(forecast), hourlyWindBands = calc.hourlyWindConfidence(forecast),
            hourlyCloudBands = calc.hourlyCloudConfidence(forecast),
            currentTemp = calc.currentTemperature(forecast, now), dailyConditions = calc.dailyConditionsByModel(forecast),
            normals = dates.map { DayNormals(it.monthValue, it.dayOfMonth, 24.0, 14.0) }.associateBy { it.key },
            calculatedAt = now, fetchedAt = now)
        val home = CityListUiState(items = List(25) { i ->
            CityCardState(city.copy(id = "perf$i", name = "Benchmark City $i"), ForecastState.Loaded(
                today = weekly.first(), currentTemp = 21.0, fetchedAt = now, calculatedAt = now,
                sourceModels = models.toSet(), next24hTemps = List(24) { 20.0 + it % 8 },
                next24hPrecipMm = List(24) { if (it % 9 == 0) 1.0 else 0.0 }))
        }, isOnline = false)
        val daily = buildSimplifiedTimeline(forecast, DisplayMode.DAILY, now, dailyHorizonDays = 10).withAdaptationMetrics(forecast, DisplayMode.DAILY, now)
        val hourly = buildSimplifiedTimeline(forecast, DisplayMode.HOURLY, now).withAdaptationMetrics(forecast, DisplayMode.HOURLY, now)
        check(daily.size == 10 && hourly.size == 24 && weekly.size == 10)
        val initialScreen = intent.getStringExtra("screen") ?: "home"
        val homeDiagnostic = intent.getStringExtra("home_diagnostic")
        val diagnosticToken = intent.getStringExtra("home_diagnostic_token")
        require(homeDiagnostic == null || (initialScreen in setOf("home_mixed25", "home_mixed50") &&
            !diagnosticToken.isNullOrBlank()))
        val diagnosticConvergence = when (homeDiagnostic) {
            null, "reference", "compact" -> HomeDiagnosticConvergence.NORMAL
            "no_indicator" -> HomeDiagnosticConvergence.HIDDEN
            "no_arc" -> HomeDiagnosticConvergence.NO_ARC
            "legacy_arc" -> HomeDiagnosticConvergence.LEGACY_ARC
            "fixed_width" -> HomeDiagnosticConvergence.FIXED_WIDTH
            else -> error("Unknown Home diagnostic variant: $homeDiagnostic")
        }
        setContent {
            MeteoCompareTheme(dynamicColor = false) {
                var screen by remember { mutableStateOf(initialScreen) }
                val detailTrace = remember { DetailTransitionTrace() }
                var detailDrawn by remember { mutableStateOf(false) }
                val view = LocalView.current
                var mode by remember { mutableStateOf(DisplayMode.DAILY) }
                var focus by remember { mutableIntStateOf(0) }
                var collapsed by remember { mutableStateOf(emptySet<CityDetailSection>()) }
                var expandedCity by remember {
                    // The last card remains expanded, off the initial viewport, in the compact control.
                    mutableStateOf(if (homeDiagnostic == "compact") {
                        if (initialScreen == "home_mixed50") "perf49" else "perf24"
                    } else "perf0")
                }
                var layout by remember { mutableStateOf(TimelineLayout.COLUMNS) }
                var showRanges by remember { mutableStateOf(false) }
                val extendedHome = remember(initialScreen) {
                    if (initialScreen == "home_mixed25" || initialScreen == "home_mixed50")
                        mixedHome(home, if (initialScreen == "home_mixed50") 50 else 25, now)
                    else home
                }
                Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                    when (screen) {
                        "home", "home_mixed25", "home_mixed50" -> CompositionLocalProvider(
                            LocalHomeDiagnosticConvergence provides diagnosticConvergence
                        ) {
                            if (homeDiagnostic != null) {
                                LaunchedEffect(Unit) {
                                    // A marker from the applied composition prevents an old APK or wrong
                                    // fixture from being silently counted as a valid ablation run.
                                    Log.w("McHomeDiagnostic", "variant=$homeDiagnostic screen=$initialScreen token=$diagnosticToken")
                                }
                            }
                            CityListContent(extendedHome, onCityClick = {
                                detailDrawn = false
                                detailTrace.begin()
                                screen = "detail"
                            },
                                onAddClick = {}, onDonateClick = {}, onSettingsClick = {}, onRemoveCity = {}, onRetry = {}, onRefresh = {},
                                homeExpandedCityId = expandedCity, onHomeCityExpanded = { expandedCity = it })
                        }
                        "detail", "detail_extended" -> Box(Modifier.fillMaxSize()
                            .testTag(if (detailDrawn) "perf_detail_drawn" else "perf_detail_pending")
                            .drawWithContent {
                                drawContent()
                                // End at the first real draw, not at accessibility readiness
                                // or after an arbitrary delay. Publish readiness outside draw.
                                if (detailTrace.finish()) view.post { detailDrawn = true }
                            }) {
                            CityDetailContent(detail, isRefreshing = false, isOnline = false,
                                biasState = BiasScreenState.EMPTY, onBack = { screen = "home" }, onRefresh = {},
                                showDailyRanges = if (screen == "detail_extended") showRanges else false,
                                onShowDailyRangesChange = { showRanges = it },
                                collapsedSections = if (screen == "detail_extended") {
                                    CityDetailSection.entries.toSet() - CityDetailSection.TIMELINE
                                } else collapsed, onSectionExpandedChange = { section, expanded ->
                                    collapsed = if (expanded) collapsed - section else collapsed + section
                                })
                        }
                        "history" -> Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())) {
                            val past = remember(today) { historicalDates(today, 5).map { date ->
                                HistoricalDay(date.toString(), HistoricalSource.ARCHIVE_REFERENCE, 16.0, 7.0, 2.4, 17.0, 30.0, 10800.0, 61)
                            } }
                            var selected by remember { mutableStateOf<java.time.LocalDate?>(null) }
                            var count by remember { mutableIntStateOf(5) }
                            SimplifiedTimelineCard(daily, DisplayMode.DAILY, "UTC", now = now,
                                history = TimelineHistory(historicalDates(today, count), past, count,
                                    { count = it }, {}, { selected = it }))
                            selected?.let { date ->
                                val ref = past.first { it.date == date.toString() }
                                val pairs = models.map { model -> HistoricalPair(model.name, "TEMPERATURE", date.toString(), 1, 17.0, 16.0, 0, model.apiKey, HistoricalSource.ARCHIVE_REFERENCE) }
                                val rows = (1..5).map { i -> HistoricalSnapshot(models.first().name, "TEMPERATURE", date.toString(), now.minusSeconds(i * 86400L).toEpochMilli(), 15.0 + i) }
                                HistoricalVerificationDialog(HistoryUiState(count = count, days = past, selected = date,
                                    report = HistoricalDayReport(date.toString(), ref, pairs, rows, emptyList(), emptyList(), 1)),
                                    { selected = null }, {}, {}, {}, "UTC")
                            }
                        }
                        "timeline_events" -> Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                            Button(onClick = { focus++ }, modifier = Modifier.semantics {
                                contentDescription = "perf_day10:${dates.last()}"
                            }) { Text("Go to day 10: ${dates.last()}") }
                            val points = if (mode == DisplayMode.DAILY) daily else hourly
                            val events = remember(points) {
                                // Explicit deterministic event near each end: no reliance on a network or heuristic.
                                listOf(points.first(), points.last()).map { point ->
                                    ForecastEvent(ForecastEventKind.PRECIPITATION, ForecastInsightLevel.WATCH, 80, point)
                                }
                            }
                            // No key(mode): keep the real composition's state when switching range/layout.
                            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                                SimplifiedTimelineCard(points, mode, "UTC", now = now, events = events,
                                    focusPoint = points.last(), focusRequestId = focus,
                                    range = TimelineRange.defaultFor(mode), availableRanges = TimelineRange.entries.toSet(),
                                    onRangeChange = { mode = it.displayMode; focus = 0 }, layout = layout,
                                    onLayoutChange = { layout = it }, showDailyRanges = showRanges,
                                    onShowDailyRangesChange = { showRanges = it })
                            }
                        }
                        else -> Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                            // API 35 enforces edge-to-edge for targetSdk 36. Keep the
                            // fixture control out of the system bars, and expose its
                            // actual target date as a stable accessibility selector.
                            Button(
                                onClick = { focus++ },
                                modifier = Modifier.testTag("perf_last").semantics {
                                    contentDescription = "perf_day10:${dates.last()}"
                                }
                            ) { Text("Go to day 10: ${dates.last()}") }
                            val points = if (mode == DisplayMode.DAILY) daily else hourly
                            Box(Modifier.testTag(if (mode == DisplayMode.DAILY) "perf_daily_ready" else "perf_hourly_ready")) {
                                key(mode) {
                                    SimplifiedTimelineCard(points, mode, "UTC", now = now,
                                        focusPoint = points.last(), focusRequestId = focus,
                                        range = TimelineRange.defaultFor(mode), availableRanges = TimelineRange.entries.toSet(),
                                        onRangeChange = { mode = it.displayMode; focus = 0 })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Separate workload; leave the historical 25 homogeneous cards unchanged. */
private fun mixedHome(base: CityListUiState, count: Int, now: Instant): CityListUiState {
    val source = base.items.first()
    val loaded = source.forecast as ForecastState.Loaded
    val items = List(count) { index ->
        val city = source.city.copy(id = "perf$index",
            name = if (index % 5 == 0) "Benchmark Long City Name $index" else "City $index",
            country = if (index % 4 == 0) "France" else "Test",
            countryCode = if (index % 4 == 0) "FR" else null,
            admin1 = if (index % 3 == 0) "Example Region" else null,
            marineEnabled = index % 4 == 0)
        val day = loaded.today.copy(precipitation = when (index % 3) {
            0 -> PrecipitationConfidence.NoRain(90, 3, 0.0)
            1 -> PrecipitationConfidence.Rain(70, 3, 1.0, 9.0, 5.0)
            else -> PrecipitationConfidence.Divided(45, 3, 2, 1, 0.2, 4.0, 2.0)
        }, windMax = ConfidenceScore(70, 10.0, 40.0 + index, 25.0, 5.0, 3))
        val state = when (index % 8) {
            6 -> ForecastState.Loading
            7 -> ForecastState.Error(message = "Offline fixture")
            else -> loaded.copy(today = day, currentTemp = -5.0 + index,
                currentCondition = WeatherCondition.entries[index % (WeatherCondition.entries.size - 1)],
                currentCloudCover = index * 7 % 101, next24hTemps = List(24) { -5.0 + index + it % 8 })
        }
        val vigilance = if (city.isFrenchLocation) VigilanceForecast("fixture", "75", true,
            now, now, now, listOf(VigilancePeriod("J", now, now.plusSeconds(86400), VigilanceColor.ORANGE,
                VigilanceColor.ORANGE, null, listOf(VigilancePhenomenonAlert(VigilancePhenomenon.WIND,
                    VigilanceColor.ORANGE, listOf(VigilanceInterval(now, now.plusSeconds(86400),
                        VigilanceColor.ORANGE, VigilanceScope.DEPARTMENT)))))), now) else null
        CityCardState(city, state, vigilance = vigilance, uvForecast = UvForecast(mapOf(now to (index % 11).toDouble()), emptyMap()))
    }
    return base.copy(items = items)
}

/** Main-thread, one-shot marker for the benchmark-only home-to-detail transition. */
private class DetailTransitionTrace {
    private var pending = false

    fun begin() {
        check(!pending) { "Detail transition already in progress" }
        pending = true
        if (Build.VERSION.SDK_INT >= 29) Trace.beginAsyncSection(SECTION, 1)
    }

    fun finish(): Boolean {
        if (!pending) return false
        pending = false
        if (Build.VERSION.SDK_INT >= 29) Trace.endAsyncSection(SECTION, 1)
        return true
    }

    private companion object {
        const val SECTION = "mcDetailOpenToDraw"
    }
}
