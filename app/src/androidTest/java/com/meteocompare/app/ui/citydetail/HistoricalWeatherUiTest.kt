package com.meteocompare.app.ui.citydetail

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.meteocompare.app.domain.model.*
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
                    HistoricalDayColumn(date, day, 100.dp) { selected = date }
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
            tempMax = 12.0, precipitation = 0.0, sunshineSeconds = 7200.0, weatherCode = 61)
        val point = historicalTimelinePoint(date, day)
        assertEquals(2.0, point.estimatedSunHours!!, 0.0)
        assertEquals(0.0, point.precipitationMm!!, 0.0)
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
        composeRule.setContent { MeteoCompareTheme(dynamicColor = false) {
            var count by remember { mutableIntStateOf(5) }
            HistoryDurationSelector(count, { count = it }, if (count > 0) ({}) else null,
                if (count > 0) ({}) else null)
        } }
        composeRule.onNodeWithTag("history_count_5").assertIsSelected()
        composeRule.onNodeWithTag("history_count_3").performClick().assertIsSelected()
        composeRule.onNodeWithTag("history_count_0").performClick().assertIsSelected()
        composeRule.onNodeWithTag("history_show_past").assertDoesNotExist()
        composeRule.onNodeWithTag("history_count_5").performClick().assertIsSelected()
        composeRule.onNodeWithTag("history_show_today").assertExists()
    }
}
