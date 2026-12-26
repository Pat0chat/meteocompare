package com.meteocompare.app.ui.citydetail

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.R
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import java.time.LocalDate
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class HistoricalWeatherUiTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun accuracy_is_only_in_popup_after_click_on_past_day() {
        val date = LocalDate.of(2026, 12, 10)
        val day = HistoricalDay(date.toString(), HistoricalSource.ARCHIVE_REFERENCE, 12.0, 7.0, 2.0)
        composeRule.setContent {
            MeteoCompareTheme(dynamicColor = false) {
                var selected by remember { mutableStateOf<LocalDate?>(null) }
                Column {
                    HistoricalDayColumn(date, day, 100.dp, today = date.plusDays(1)) { selected = date }
                    selected?.let {
                        HistoricalVerificationDialog(HistoryUiState(days = listOf(day), selected = it),
                            { selected = null }, {}, {}, {}, "Europe/Paris")
                    }
                }
            }
        }
        composeRule.onNodeWithTag("history_verification_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("history_day_$date").performClick()
        composeRule.onNodeWithTag("history_verification_dialog").assertExists()
    }

    @Test fun modeSwitchShowsSavedConsensusAndUsesLocalProvenanceDialog() {
        val today = LocalDate.of(2026, 12, 18)
        val date = today.minusDays(1)
        val captured = Instant.parse("2026-12-16T12:00:00Z").toEpochMilli()
        val saved = PastForecastSnapshot(captured, captured - 60_000,
            SimplifiedTimelinePoint(date = date, tempMaxC = 15.0, precipitationPercent = 80,
                consensusPercent = 88, consensusLevel = ModelConsensusLevel.HIGH, hasMultiModelEvidence = true))
        val day = HistoricalDay(date.toString(), HistoricalSource.ARCHIVE_REFERENCE, tempMax = 12.0)
        composeRule.setContent { MeteoCompareTheme(dynamicColor = false) {
            var mode by remember { mutableStateOf(HistoryMode.HISTORICAL_WEATHER) }
            var selected by remember { mutableStateOf<LocalDate?>(null) }
            SimplifiedTimelineCard(points = listOf(SimplifiedTimelinePoint(date = today, tempMaxC = 13.0)),
                mode = DisplayMode.DAILY, timezone = "UTC", now = Instant.parse("2026-12-18T12:00:00Z"),
                history = TimelineHistory(listOf(date), listOf(day), 3, {}, {}, { selected = it },
                    mode = mode, forecasts = listOf(saved), onMode = { mode = it }))
            selected?.let { PastForecastDialog(HistoryUiState(mode = mode, forecasts = listOf(saved), selected = it),
                { selected = null }, "UTC") }
        } }
        composeRule.onNodeWithTag("history_mode_menu").performClick()
        composeRule.onNodeWithTag("history_mode_1").performClick()
        composeRule.onNodeWithTag("history_show_past").performClick()
        composeRule.waitForIdle()
        val past = hasAnyAncestor(hasTestTag("history_day_$date"))
        composeRule.onNode(hasTestTag(TAG_TIMELINE_CONSENSUS_BADGE) and past, useUnmergedTree = true).assertExists()
        composeRule.onNode(hasTestTag("history_review_pill") and past, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("history_day_$date").performClick()
        composeRule.onNodeWithTag("past_forecast_dialog").assertExists()
        composeRule.onNodeWithTag("history_saved_summary", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("history_verification_dialog").assertDoesNotExist()
    }

    @Test fun past_and_future_share_column_geometry_with_ranges() {
        val today = LocalDate.of(2026, 12, 11)
        val yesterday = today.minusDays(1)
        val day = HistoricalDay(yesterday.toString(), HistoricalSource.ARCHIVE_REFERENCE,
            12.0, 7.0, 2.0, 20.0, 30.0, 7200.0, 61)
        composeRule.setContent {
            MeteoCompareTheme(dynamicColor = false) {
                SimplifiedTimelineCard(points = listOf(SimplifiedTimelinePoint(date = today,
                    tempMaxC = 12.0, tempMinC = 7.0, precipitationMm = 2.0, windKmh = 20.0,
                    uvIndex = 2.0, estimatedSunHours = 2.0)),
                    mode = DisplayMode.DAILY, timezone = "UTC", now = Instant.parse("2026-12-11T12:00:00Z"),
                    showDailyRanges = true,
                    history = TimelineHistory(listOf(yesterday), listOf(day), 3, {}, {}, {}))
            }
        }
        composeRule.onNodeWithTag("history_show_past").performClick()
        composeRule.waitForIdle()
        val history = hasAnyAncestor(hasTestTag("history_day_$yesterday"))
        val future = hasAnyAncestor(hasTestTag("timeline_point_date:$today"))
        for (tag in listOf(TAG_TIMELINE_EVENT_RULER, TAG_TIMELINE_HEATMAP_BAND, "columns_daily_rain_probability_value", "columns_daily_cloud_value")) {
            val a = composeRule.onNode(hasTestTag(tag) and history, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val b = composeRule.onNode(hasTestTag(tag) and future, useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertEquals(a.top.value, b.top.value, 1f)
        }
        composeRule.onNode(hasTestTag("history_review_pill") and history, useUnmergedTree = true).assertExists()
        composeRule.onNode(hasTestTag("columns_today_label") and future, useUnmergedTree = true).assertExists()
        composeRule.onNode(hasTestTag("columns_forecast_label") and future, useUnmergedTree = true).assertExists()
        composeRule.onNode(hasTestTag("columns_forecast_label") and history, useUnmergedTree = true).assertDoesNotExist()
        val a = composeRule.onNodeWithTag("history_day_$yesterday", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val b = composeRule.onNodeWithTag("timeline_point_date:$today", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals((a.right-a.left).value, (b.right-b.left).value, 1f)
        val pastLabel = composeRule.onNode(hasTestTag("history_past_label") and history, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("Past label needs at least 4dp top inset", (pastLabel.top-a.top).value >= 3.5f)
    }

    @Test fun daily_axis_keeps_weather_events_when_history_is_off() {
        val today = LocalDate.of(2026, 12, 11)
        val point = SimplifiedTimelinePoint(date = today, tempMaxC = 12.0)
        composeRule.setContent { MeteoCompareTheme(dynamicColor = false) {
            SimplifiedTimelineCard(points = listOf(point, point.copy(date = today.plusDays(1))),
                mode = DisplayMode.DAILY, timezone = "UTC", now = Instant.parse("2026-12-11T12:00:00Z"),
                events = listOf(ForecastEvent(ForecastEventKind.WIND, ForecastInsightLevel.WATCH, 80, point)),
                history = TimelineHistory(emptyList(), emptyList(), 0, {}, {}, {}))
        } }
        composeRule.onNodeWithTag("columns_today_label", useUnmergedTree = true).assertExists()
        composeRule.onAllNodesWithTag(TAG_TIMELINE_EVENT_MARKER, useUnmergedTree = true).assertCountEquals(1)
        composeRule.onNodeWithTag("history_past_label", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("history_review_pill", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun historical_adapter_keeps_unknown_fields_unknown() {
        val date = LocalDate.of(2026, 12, 10)
        val day = HistoricalDay(date.toString(), HistoricalSource.RECENT_MODEL_ESTIMATE,
            tempMax = 12.0, precipitation = 0.0, sunshineSeconds = 7200.0, weatherCode = 61,
            apparentMax = 11.0, apparentMin = 5.0, cloudCoverPercent = 80, humidityPercent = 75,
            dewPointC = 6.0, pressureHpa = 1012.0, windDirectionDeg = 270, uvIndex = 3.0,
            capeMax = 400.0, precipitationPeakMm = 0.0)
        val point = historicalTimelinePoint(date, day)
        assertEquals(2.0, point.estimatedSunHours!!, 0.0)
        assertEquals(0.0, point.precipitationMm!!, 0.0)
        assertEquals(11.0, point.apparentMaxC!!, 0.0)
        assertEquals(5.0, point.apparentMinC!!, 0.0)
        assertEquals(80, point.cloudCoverPercent)
        assertEquals(75, point.humidityPercent)
        assertEquals(6.0, point.dewPointC!!, 0.0)
        assertEquals(1012.0, point.pressureHpa!!, 0.0)
        assertEquals(270, point.windDirectionDeg)
        assertEquals(3.0, point.uvIndex!!, 0.0)
        assertEquals(400.0, point.adaptationReading(DisplayMode.DAILY, AdaptationMetric.CAPE).value!!, 0.0)
        assertEquals(0.0, point.adaptationReading(DisplayMode.DAILY, AdaptationMetric.RAIN_PEAK).value!!, 0.0)
        assertNull(point.precipitationProbabilityRaw)
        assertNull(point.dayCondition)
        assertNull(point.nightCondition)
        assertNull(point.consensusPercent)
        assertNull(historicalTimelinePoint(date, null).precipitationMm)
    }

    @Test fun chrono_uses_the_same_graph_for_past_days_and_opens_verification() {
        val today = LocalDate.of(2026, 12, 11)
        val yesterday = today.minusDays(1)
        val day = HistoricalDay(yesterday.toString(), HistoricalSource.ARCHIVE_REFERENCE, tempMax = 12.0)
        composeRule.setContent {
            MeteoCompareTheme(dynamicColor = false) {
                var selected by remember { mutableStateOf<LocalDate?>(null) }
                SimplifiedTimelineCard(points = (0L..4L).map { SimplifiedTimelinePoint(date = today.plusDays(it), tempMaxC = 13.0) },
                    mode = DisplayMode.DAILY, timezone = "UTC", layout = TimelineLayout.CHRONO,
                    now = Instant.parse("2026-12-11T12:00:00Z"),
                    history = TimelineHistory(listOf(yesterday), listOf(day), 3, {}, {}, { selected = it }))
                selected?.let { HistoricalVerificationDialog(HistoryUiState(days = listOf(day), selected = it),
                    { selected = null }, {}, {}, {}, "UTC") }
            }
        }
        composeRule.onNodeWithTag("history_show_past").performClick()
        composeRule.waitForIdle() // Wait for the queued scroll animation with Compose v2.
        composeRule.onNodeWithTag("history_day_$yesterday").assertHasClickAction().performClick()
        composeRule.onNodeWithTag("history_verification_dialog").assertExists()
    }

    @Test fun popup_visual_tabs_show_real_data_and_no_export() {
        val date = LocalDate.of(2026, 12, 10)
        val day = HistoricalDay(date.toString(), HistoricalSource.ARCHIVE_REFERENCE, tempMax = 12.0)
        val report = HistoricalDayReport(date.toString(), day,
            listOf(HistoricalPair("GFS", "TEMPERATURE", date.toString(), 1, 14.0, 12.0, 0,
                referenceSource = HistoricalSource.ARCHIVE_REFERENCE),
                HistoricalPair("GFS", "PRECIPITATION", date.toString(), 1, 1.5, 2.0, 0,
                    referenceSource = HistoricalSource.CALIBRATION_REFERENCE),
                HistoricalPair("GFS", "WIND_SPEED", date.toString(), 1, 20.0, null, 0)),
            listOf(HistoricalSnapshot("GFS", "TEMPERATURE", date.toString(), 1, 14.0),
                HistoricalSnapshot("GFS", "PRECIPITATION", date.toString(), 1, 1.5)),
            listOf(HistoricalAccuracy("GFS", "TEMPERATURE", 5, 1.2, 0.3),
                HistoricalAccuracy("GFS", "PRECIPITATION", 4, 0.8, -0.3)),
            listOf(HistoricalAccuracy("GFS", "TEMPERATURE", 18, 1.5, 0.4)), 1)
        composeRule.setContent { MeteoCompareTheme(dynamicColor = false) {
            HistoricalVerificationDialog(HistoryUiState(days = listOf(day), selected = date, report = report), {}, {}, {}, {}, "UTC")
        } }
        composeRule.onNodeWithTag("history_model_error_GFS", useUnmergedTree = true).performScrollTo().assertExists()
        composeRule.onNodeWithTag("history_model_error_GFS_PRECIPITATION", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("history_model_error_GFS_WIND_SPEED", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("history_variable_0").assertDoesNotExist()
        composeRule.onNodeWithTag("history_model_values_GFS", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("history_model_details_GFS").performScrollTo().performClick()
        composeRule.onNodeWithTag("history_model_values_GFS", useUnmergedTree = true).performScrollTo().assertExists()
        composeRule.onNodeWithTag("history_model_details_GFS").performScrollTo().performClick()
        composeRule.onNodeWithTag("history_model_values_GFS", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("history_tab_1").performScrollTo().performClick()
        composeRule.onNodeWithTag("history_evolution_chart", useUnmergedTree = true).performScrollTo().assertExists()
        composeRule.onNodeWithTag("history_evolution_chart_PRECIPITATION", useUnmergedTree = true).performScrollTo().assertExists()
        composeRule.onNodeWithTag("history_series_menu").assertDoesNotExist() // only one series
        composeRule.onNodeWithTag("history_lead_menu").assertDoesNotExist()
        composeRule.onNodeWithTag("history_tab_2").performScrollTo().performClick()
        composeRule.onNodeWithTag("history_mae_GFS", useUnmergedTree = true).performScrollTo().assertExists()
        composeRule.onNodeWithTag("history_mae_GFS_PRECIPITATION", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("history_statistics_menu").performScrollTo().performClick()
        composeRule.onNodeWithTag("history_statistics_menu_option_4").performScrollTo().performClick() // 30 days, same lead
        composeRule.onNodeWithTag("history_mae_GFS", useUnmergedTree = true).performScrollTo().assertExists()
        composeRule.onNodeWithTag("history_mae_GFS_PRECIPITATION", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("history_model_details_GFS").performScrollTo().performClick()
        composeRule.onNodeWithTag("history_model_bias_GFS", useUnmergedTree = true).performScrollTo().assertExists()
        composeRule.onNodeWithTag("history_bias_value_GFS_PRECIPITATION", useUnmergedTree = true).performScrollTo().assertTextEquals("—")
        composeRule.onNodeWithTag("history_bias_value_GFS_WIND_SPEED", useUnmergedTree = true).performScrollTo().assertTextEquals("—")
        composeRule.onNodeWithTag("history_export").assertDoesNotExist()
    }

    @Test fun expanded_statistics_align_signed_bias_values_in_a_single_section() {
        val date = LocalDate.of(2026, 12, 10)
        val day = HistoricalDay(date.toString(), HistoricalSource.ARCHIVE_REFERENCE, tempMax = 12.0)
        val report = HistoricalDayReport(date.toString(), day, emptyList(), emptyList(),
            listOf(HistoricalAccuracy("GFS", "TEMPERATURE", 7, 1.4, 1.1),
                HistoricalAccuracy("GFS", "PRECIPITATION", 6, 0.6, -0.4),
                HistoricalAccuracy("GFS", "WIND_SPEED", 5, 1.4, 0.0)), emptyList(), 1)
        composeRule.setContent { MeteoCompareTheme(dynamicColor = false) {
            HistoricalVerificationDialog(HistoryUiState(days = listOf(day), selected = date, report = report), {}, {}, {}, {}, "UTC")
        } }
        composeRule.onNodeWithTag("history_tab_2").performScrollTo().performClick()
        composeRule.onNodeWithTag("history_model_details_GFS").performScrollTo().performClick()
        composeRule.onNodeWithTag("history_bias_heading_GFS", useUnmergedTree = true).performScrollTo().assertExists()
        val suffixes = listOf("", "_PRECIPITATION", "_WIND_SPEED")
        val values = suffixes.map { suffix ->
            composeRule.onNodeWithTag("history_bias_value_GFS$suffix", useUnmergedTree = true).performScrollTo()
        }
        values[0].assertTextContains("+", substring = true)
        values[1].assertTextContains("−", substring = true)
        values[2].assertTextContains("0", substring = true)
        values[2].assert(hasText("+", substring = true).not() and hasText("−", substring = true).not())
        val labels = suffixes.map { suffix ->
            composeRule.onNodeWithTag("history_bias_label_GFS$suffix", useUnmergedTree = true).getUnclippedBoundsInRoot()
        }
        val bounds = values.map { it.getUnclippedBoundsInRoot() }
        for (i in suffixes.indices) {
            assertEquals(labels[0].left.value, labels[i].left.value, 1f)
            assertEquals(bounds[0].right.value, bounds[i].right.value, 1f)
            assertEquals(labels[i].top.value, bounds[i].top.value, 1f)
            assertTrue(labels[i].right <= bounds[i].left)
            if (i > 0) assertTrue(bounds[i-1].bottom <= bounds[i].top)
        }
        composeRule.onNodeWithTag("history_model_details_GFS").performScrollTo().performClick()
        composeRule.onNodeWithTag("history_bias_heading_GFS", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun duration_selector_keeps_selection_and_hides_navigation_when_off() {
        var pastClicks = 0
        var todayClicks = 0
        composeRule.setContent { MeteoCompareTheme(dynamicColor = false) {
            var count by remember { mutableIntStateOf(5) }
            var mode by remember { mutableStateOf(HistoryMode.HISTORICAL_WEATHER) }
            HistoryDurationSelector(count, { count = it }, if (count > 0) ({ pastClicks++ }) else null,
                if (count > 0) ({ todayClicks++ }) else null, mode, { mode = it })
        } }
        composeRule.onNodeWithTag("history_count_5").assertIsSelected()
        assertHistoryToolbarGeometry()
        composeRule.onNodeWithTag("history_mode_menu").performClick()
        composeRule.onNodeWithTag("history_mode_1").performClick()
        assertHistoryToolbarGeometry()
        composeRule.onNodeWithTag("history_count_3").performClick().assertIsSelected()
        assertHistoryToolbarGeometry()
        composeRule.onNodeWithTag("history_count_0").performClick().assertIsSelected()
        composeRule.onNodeWithTag("history_show_past").assertDoesNotExist()
        composeRule.onNodeWithTag("history_show_today").assertDoesNotExist()
        composeRule.onNodeWithTag("history_navigation").assertDoesNotExist()
        composeRule.onNodeWithTag("history_mode_menu").assertDoesNotExist()
        assertHistoryToolbarCentered("history_duration_selector")
        composeRule.onNodeWithTag("history_count_5").performClick().assertIsSelected()
        composeRule.onNodeWithTag("history_show_today").assertExists()
        assertHistoryToolbarGeometry()
        composeRule.onNodeWithTag("history_show_past").performClick()
        composeRule.onNodeWithTag("history_show_today").performClick()
        composeRule.runOnIdle {
            assertEquals(1, pastClicks)
            assertEquals(1, todayClicks)
        }
        composeRule.onNodeWithTag("history_mode_menu").performClick()
        composeRule.onNodeWithTag("history_mode_1").assertExists()
    }

    private fun assertHistoryToolbarCentered(lastControlTag: String) {
        fun bounds(tag: String) = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val toolbar = bounds("history_toolbar")
        val title = bounds("history_toolbar_title")
        val last = bounds(lastControlTag)
        val leftMargin = minOf(title.left, last.left) - toolbar.left
        val rightMargin = toolbar.right - maxOf(title.right, last.right)
        assertTrue("Toolbar controls must fit inside the row", leftMargin.value >= -1f && rightMargin.value >= -1f)
        assertEquals("Toolbar controls must have equal left and right margins",
            leftMargin.value, rightMargin.value, 1f)
    }

    private fun assertHistoryToolbarGeometry() {
        assertHistoryToolbarCentered("history_navigation")
        fun bounds(tag: String) = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val duration = bounds("history_duration_selector")
        val mode = bounds("history_mode_selector")
        val arrows = bounds("history_navigation")
        for (control in listOf(mode, arrows)) {
            assertEquals(duration.top.value, control.top.value, 1f)
            assertEquals(duration.bottom.value, control.bottom.value, 1f)
        }
        assertEquals(6f, (mode.left - duration.right).value, 1f)
        assertEquals(6f, (arrows.left - mode.right).value, 1f)
        val menu = bounds("history_mode_menu")
        for (tag in listOf("history_count_0", "history_count_3", "history_count_5",
            "history_show_past", "history_show_today")) {
            val control = bounds(tag)
            assertEquals(menu.top.value, control.top.value, 1f)
            assertEquals(menu.bottom.value, control.bottom.value, 1f)
        }
    }

    @Test fun history_toolbar_centers_controls_when_navigation_is_unavailable() {
        composeRule.setContent { MeteoCompareTheme(dynamicColor = false) {
            HistoryDurationSelector(5, {}, mode = HistoryMode.PAST_FORECASTS)
        } }
        composeRule.onNodeWithTag("history_navigation").assertDoesNotExist()
        assertHistoryToolbarCentered("history_mode_selector")
    }

    @Test fun history_toolbar_preserves_geometry_with_larger_text() {
        composeRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.5f)) {
                MeteoCompareTheme(dynamicColor = false) {
                    Box(Modifier.width(360.dp)) {
                        HistoryDurationSelector(5, {}, {}, {}, HistoryMode.HISTORICAL_WEATHER)
                    }
                }
            }
        }
        assertHistoryToolbarGeometry()
    }

    @Test fun history_toolbar_has_symmetric_vertical_spacing_in_both_layouts() {
        val today = LocalDate.of(2026, 12, 18)
        var layout by mutableStateOf(TimelineLayout.COLUMNS)
        var count by mutableIntStateOf(5)
        composeRule.setContent {
            MeteoCompareTheme(dynamicColor = false) {
                SimplifiedTimelineCard(
                    points = listOf(SimplifiedTimelinePoint(date = today, tempMaxC = 13.0)),
                    mode = DisplayMode.DAILY, timezone = "UTC", now = Instant.parse("2026-12-18T12:00:00Z"),
                    layout = layout, onLayoutChange = { layout = it },
                    history = TimelineHistory(if (count > 0) listOf(today.minusDays(1)) else emptyList(),
                        emptyList(), count, { count = it }, {}, {})
                )
            }
        }
        fun checkSpacing(contentTag: String) {
            fun bounds(tag: String) = composeRule.onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val above = bounds("timeline_controls")
            val toolbar = bounds("history_toolbar")
            val below = bounds(contentTag)
            assertEquals(8f, (toolbar.top - above.bottom).value, 1f)
            assertEquals(8f, (below.top - toolbar.bottom).value, 1f)
        }
        checkSpacing("timeline_columns_view")
        composeRule.runOnIdle { layout = TimelineLayout.CHRONO }
        checkSpacing(TAG_TIMELINE_CHRONO_VIEW)
        composeRule.runOnIdle { count = 0 }
        checkSpacing(TAG_TIMELINE_CHRONO_VIEW)
    }

    @Test fun pastForecastDayLabelsUseTargetDateNotCaptureLeadInBothLayouts() {
        val today = LocalDate.of(2026, 12, 26)
        val dates = historicalDates(today, 5)
        // The displayed ages 3, 2, 1 must not become the stored leads 1, 2, 1.
        val forecasts = dates.takeLast(3).zip(listOf(1L, 2L, 1L)).map { (date, lead) ->
            val captured = date.minusDays(lead).atTime(12, 0).atZone(java.time.ZoneId.of("Europe/Paris")).toInstant().toEpochMilli()
            PastForecastSnapshot(captured, captured - 60_000, SimplifiedTimelinePoint(date = date, tempMaxC = 12.0))
        }
        var count by mutableIntStateOf(3)
        var layout by mutableStateOf(TimelineLayout.COLUMNS)
        lateinit var labels: Map<Int, String>
        lateinit var captureLabel: String
        lateinit var missingLabel: String
        composeRule.setContent {
            MeteoCompareTheme(dynamicColor = false) {
                val resources = LocalResources.current
                labels = (1..5).associateWith { resources.getString(R.string.history_day_offset_short, it) }
                captureLabel = resources.getString(R.string.history_snapshot_lead, 1)
                missingLabel = resources.getString(R.string.history_snapshot_missing_short)
                var selected by remember { mutableStateOf<LocalDate?>(null) }
                SimplifiedTimelineCard(
                    points = listOf(SimplifiedTimelinePoint(date = today, tempMaxC = 13.0)),
                    mode = DisplayMode.DAILY, timezone = "Europe/Paris", layout = layout,
                    now = Instant.parse("2026-12-25T23:30:00Z"), // Dec 26 in Paris, Dec 25 UTC
                    history = TimelineHistory(historicalDates(today, count), emptyList(), count, { count = it }, {},
                        { selected = it }, mode = HistoryMode.PAST_FORECASTS, forecasts = forecasts)
                )
                selected?.let {
                    PastForecastDialog(HistoryUiState(mode = HistoryMode.PAST_FORECASTS, forecasts = forecasts, selected = it),
                        { selected = null }, "Europe/Paris")
                }
            }
        }
        for (view in listOf(TimelineLayout.COLUMNS, TimelineLayout.CHRONO)) {
            for (days in listOf(3, 5)) {
                composeRule.runOnIdle { layout = view; count = days }
                composeRule.onNodeWithTag("history_show_past").performClick()
                composeRule.waitForIdle()
                historicalDates(today, days).forEachIndexed { index, date ->
                    if (view == TimelineLayout.COLUMNS) {
                        composeRule.onNodeWithTag("timeline_columns_view").performScrollToIndex(index)
                    } else {
                        composeRule.onNodeWithTag("history_day_$date", useUnmergedTree = true).performScrollTo()
                    }
                    val ancestor = hasAnyAncestor(hasTestTag("history_day_$date"))
                    composeRule.onNode(hasTestTag("history_past_label") and ancestor, useUnmergedTree = true)
                        .assertTextEquals(labels.getValue(days - index))
                    if (date in dates.take(2)) {
                        if (view == TimelineLayout.COLUMNS) {
                            composeRule.onNode(hasText(missingLabel) and ancestor, useUnmergedTree = true).assertExists()
                        } else {
                            composeRule.onNodeWithTag("history_snapshot_missing_$date", useUnmergedTree = true)
                                .assertTextEquals(missingLabel)
                        }
                    }
                }
            }
        }
        // Opening the Dec 23 column preserves its true one-day advance capture.
        val date = today.minusDays(3)
        composeRule.onNodeWithTag("history_day_$date", useUnmergedTree = true).performScrollTo().performClick()
        composeRule.onNodeWithTag("history_snapshot_lead", useUnmergedTree = true).performScrollTo()
            .assertTextEquals(captureLabel)
    }

    @Test fun pastForecastPopupOnlyComparesCachedReferenceForTheSelectedDate() {
        val date = LocalDate.of(2026, 12, 17)
        val captured = Instant.parse("2026-12-16T12:00:00Z").toEpochMilli()
        val saved = PastForecastSnapshot(captured, captured - 60_000,
            SimplifiedTimelinePoint(date = date, tempMaxC = 15.0, precipitationMm = 0.0, consensusPercent = 88))
        val wrongDay = HistoricalDay(date.minusDays(1).toString(), HistoricalSource.ARCHIVE_REFERENCE, tempMax = 99.0)
        val reference = HistoricalDay(date.toString(), HistoricalSource.ARCHIVE_REFERENCE, tempMax = 12.0, precipitation = 0.0)
        var requested = 0
        composeRule.setContent { MeteoCompareTheme(dynamicColor = false) {
            var days by remember { mutableStateOf(listOf(wrongDay)) }
            PastForecastDialog(HistoryUiState(mode = HistoryMode.PAST_FORECASTS, forecasts = listOf(saved), selected = date, days = days),
                {}, "UTC", onCompare = { requested++; days = listOf(wrongDay, reference) })
        } }
        composeRule.onNodeWithTag("history_cached_comparison", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("history_compare_cached").performScrollTo().performClick()
        composeRule.onNodeWithTag("history_cached_comparison", useUnmergedTree = true).performScrollTo().assertExists()
        composeRule.runOnIdle { assertEquals(1, requested) }
    }

    @Test fun pastForecastPopupDoesNotOfferComparisonWhenArchiveIsMissing() {
        val date = LocalDate.of(2026, 12, 17)
        composeRule.setContent { MeteoCompareTheme(dynamicColor = false) {
            PastForecastDialog(HistoryUiState(mode = HistoryMode.PAST_FORECASTS, selected = date), {}, "UTC", onCompare = {})
        } }
        composeRule.onNodeWithTag("history_saved_summary", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("history_compare_cached").assertDoesNotExist()
    }
}
