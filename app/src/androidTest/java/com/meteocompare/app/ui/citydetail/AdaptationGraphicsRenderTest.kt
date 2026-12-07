package com.meteocompare.app.ui.citydetail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.meteocompare.app.core.units.LocalWeatherUnits
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.R
import androidx.test.platform.app.InstrumentationRegistry
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.domain.util.*
import com.meteocompare.app.testutil.TestFixtures
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import java.time.ZoneId
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AdaptationGraphicsRenderTest {
    @get:Rule val composeRule = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val zone = ZoneId.of("Europe/Paris")
    private val date = java.time.LocalDate.of(2026, 7, 15)
    private val start = date.atStartOfDay(zone).toInstant()
    private fun forecast(): CityForecast {
        val base = TestFixtures.forecast()
        return base.copy(seriesByModel = base.seriesByModel.mapValues { (_, series) ->
            series.copy(hourly = series.hourly.copy(
                timestamps = List(25) { start.plusSeconds(it * 3600L) },
                precipitation = List(25) { if (it == 2) 25.4 else 0.0 },
                cape = List(25) { if (it == 1) 2000.0 else 0.0 },
                cloudCover = List(25) { 50 }, cloudCoverLow = List(25) { 30 },
                weatherCode = List(25) { if (it == 1) 95 else 1 }),
                daily = series.daily.copy(dates = listOf(date), tempMax = listOf(35.0), tempMin = listOf(20.0)))
        })
    }

    @Test fun daily_detailed_forecasts_keep_tables_without_redundant_ten_day_graphics() {
        val f = forecast()
        val tab = mutableStateOf(CityDetailContentTab.CONDITIONS)
        val mode = mutableStateOf(DisplayMode.DAILY)
        val rows = com.meteocompare.app.domain.usecase.ConfidenceCalculator(
            com.meteocompare.app.domain.usecase.EqualWeighting()).dailyConditionsByModel(f)
        val normals = mapOf(DayNormals.key(date.monthValue, date.dayOfMonth) to
            DayNormals(date.monthValue, date.dayOfMonth, 30.0, 22.0))
        composeRule.setContent { MeteoCompareTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                DetailedComparisonContent(mode.value, tab.value, f, rows, normals, start, date)
            }
        } }
        listOf(CityDetailContentTab.CONDITIONS, CityDetailContentTab.TEMPERATURE,
            CityDetailContentTab.PRECIPITATION).forEach { selected ->
            composeRule.runOnIdle { tab.value = selected }
            composeRule.onAllNodesWithText(WeatherModel.GFS.displayName, useUnmergedTree = true)[0].assertExists()
            listOf(R.string.convective_title, R.string.local_thermal_title,
                R.string.precipitation_peak_title).forEach { title ->
                composeRule.onAllNodesWithText(context.getString(title), useUnmergedTree = true).assertCountEquals(0)
            }
        }
        composeRule.runOnIdle { mode.value = DisplayMode.HOURLY; tab.value = CityDetailContentTab.CONDITIONS }
        composeRule.onNodeWithText(context.getString(R.string.convective_title), useUnmergedTree = true).assertExists()
    }

    @Test fun summary_graphics_belong_to_correct_sections_and_open_real_dialogs() {
        val f = forecast()
        composeRule.setContent { MeteoCompareTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TodaySummaryCard(today = DayConfidence(date, null, null, null, null), modelCount = f.seriesByModel.size,
                    currentTemp = 20.0, forecast = f, now = start,
                    normals = mapOf(DayNormals.key(date.monthValue, date.dayOfMonth) to DayNormals(date.monthValue, date.dayOfMonth, 30.0, 22.0)))
            }
        } }
        val temp = composeRule.onNode(hasTestTag("local_thermal_anomaly") and hasAnyAncestor(hasTestTag(TAG_TODAY_SUMMARY_TEMP_PANEL)), useUnmergedTree = true)
        val rain = composeRule.onNode(hasTestTag("daily_precipitation_peak") and hasAnyAncestor(hasTestTag(TAG_TODAY_SUMMARY_PRECIP_PANEL)), useUnmergedTree = true)
        temp.assertExists().assertHasClickAction().performScrollTo().performClick()
        composeRule.onNodeWithTag("thermal_anomaly_dialog", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("thermal_detail_graph", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("thermal_detail_absolute_${com.meteocompare.app.R.string.local_thermal_min}", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("thermal_detail_delta_${com.meteocompare.app.R.string.local_thermal_max}", useUnmergedTree = true).assertExists()
        // Use the platform back button equivalent through the dialog's localized action.
        composeRule.onNodeWithText(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.getString(com.meteocompare.app.R.string.toast_dismiss)).performClick()
        rain.assertExists().assertHasClickAction().performScrollTo().performClick()
        composeRule.onNodeWithTag("precipitation_peak_dialog", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.getString(com.meteocompare.app.R.string.toast_dismiss)).performClick()
        val cloud = composeRule.onNodeWithTag(TAG_TODAY_CLOUD_LAYERS, useUnmergedTree = true)
        val cape = composeRule.onNodeWithTag("convective_potential", useUnmergedTree = true)
        cape.assertExists().performScrollTo()
        val divider = composeRule.onNodeWithTag("today_cape_section_divider", useUnmergedTree = true)
        divider.assertExists()
        val dividerBounds = divider.getUnclippedBoundsInRoot()
        assertTrue(dividerBounds.top >= cloud.getUnclippedBoundsInRoot().bottom)
        assertTrue(cape.getUnclippedBoundsInRoot().top >= dividerBounds.bottom)
        composeRule.onNodeWithTag("today_cape_icon", useUnmergedTree = true).assertExists()
        val toggle = composeRule.onNodeWithTag("cape_summary_toggle", useUnmergedTree = true)
        composeRule.onNodeWithTag("cape_hourly_graph", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("cape_current_value", useUnmergedTree = true).assertTextEquals("0 J/kg")
        toggle.assertHasClickAction().performClick()
        composeRule.onNodeWithTag("cape_hourly_graph", useUnmergedTree = true).assertExists()
        toggle.performClick()
        composeRule.onNodeWithTag("cape_hourly_graph", useUnmergedTree = true).assertDoesNotExist()
        toggle.performClick()
        composeRule.onNodeWithTag("cape_expanded_details", useUnmergedTree = true).performScrollTo().assertHasClickAction().performClick()
        composeRule.onNodeWithTag("convective_potential_dialog", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("cape_hour_selector", useUnmergedTree = true).assertExists()
    }

    @Test fun compact_cape_updates_without_expanding_and_never_uses_daily_peak_as_fallback() {
        val f = forecast()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant()
        val hours = f.convectiveHours(start, end).filter { it.instant != start.plusSeconds(7200) }
        val potential = f.dailyConvectivePotential(date, zone)
        val hour = mutableStateOf(start)
        val locality = mutableStateOf("paris")
        composeRule.setContent { MeteoCompareTheme {
            TodayConvectivePotentialGraphic(potential, zone, WeatherUnits(), hours, start, end,
                hour.value, locality.value)
        } }
        val reading = composeRule.onNodeWithTag("cape_current_value", useUnmergedTree = true)
        val details = composeRule.onNodeWithTag("cape_expanded_details", useUnmergedTree = true)
        reading.assertTextEquals("0 J/kg")
        details.assertDoesNotExist()
        composeRule.runOnIdle { hour.value = start.plusSeconds(3600) }
        reading.assertTextEquals("2000 J/kg")
        details.assertDoesNotExist()
        composeRule.runOnIdle { hour.value = start.plusSeconds(7200) }
        reading.assertTextEquals("—")
        composeRule.onNodeWithTag("cape_summary_toggle", useUnmergedTree = true).performClick()
        details.assertExists()
        composeRule.runOnIdle { locality.value = "el-nido" }
        details.assertDoesNotExist()
    }

    @Test fun both_metrics_render_in_all_four_modes_with_range_switch() {
        val f = forecast()
        // Include the existing precipitation values; a diagnostic-only grid would
        // not detect the ambiguity between the amount and the new peak rate.
        val daily = buildSimplifiedTimeline(f, DisplayMode.DAILY, start)
            .withAdaptationMetrics(f, DisplayMode.DAILY, start).take(1)
        val hourlyStart = start.plusSeconds(3600)
        val hourly = buildSimplifiedTimeline(f, DisplayMode.HOURLY, hourlyStart)
            .withAdaptationMetrics(f, DisplayMode.HOURLY, hourlyStart).take(1)
        val mode = mutableStateOf(DisplayMode.DAILY)
        val layout = mutableStateOf(TimelineLayout.COLUMNS)
        val ranges = mutableStateOf(false)
        composeRule.setContent { MeteoCompareTheme {
            CompositionLocalProvider(LocalWeatherUnits provides WeatherUnits(UnitSystem.IMPERIAL)) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SimplifiedTimelineCard(points = if (mode.value == DisplayMode.DAILY) daily else hourly,
                        mode = mode.value, timezone = zone.id, now = start,
                        layout = layout.value, showDailyRanges = ranges.value)
                }
            }
        } }
        for (m in DisplayMode.entries) for (l in TimelineLayout.entries) for (show in listOf(false, true)) {
            composeRule.runOnIdle { mode.value = m; layout.value = l; ranges.value = show }
            val rain = composeRule.onNodeWithTag("timeline_precipitation_peak", useUnmergedTree = true)
            val cape = composeRule.onNodeWithTag("timeline_cape", useUnmergedTree = true)
            rain.assertExists().assertHasClickAction()
            cape.assertExists().assertHasClickAction()
            assertTrue(cape.getUnclippedBoundsInRoot().top >= rain.getUnclippedBoundsInRoot().bottom)
            val rainBounds = rain.getUnclippedBoundsInRoot()
            val capeBounds = cape.getUnclippedBoundsInRoot()
            val rainHeight = rainBounds.bottom - rainBounds.top
            val capeHeight = capeBounds.bottom - capeBounds.top
            val fontScale = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .targetContext.resources.configuration.fontScale.coerceAtLeast(1f)
            if (l == TimelineLayout.CHRONO) {
                val rainLane = composeRule.onNodeWithTag("timeline_chrono_rain_peak_lane", useUnmergedTree = true)
                val capeLane = composeRule.onNodeWithTag("timeline_chrono_cape_lane", useUnmergedTree = true)
                rainLane.assertExists(); capeLane.assertExists()
                val rainLaneBounds = rainLane.getUnclippedBoundsInRoot()
                val capeLaneBounds = capeLane.getUnclippedBoundsInRoot()
                assertTrue(rainLaneBounds.bottom - rainLaneBounds.top <= adaptationLaneHeight(show, fontScale) + 1.dp)
                assertTrue(capeLaneBounds.bottom - capeLaneBounds.top <= adaptationLaneHeight(show, fontScale) + 1.dp)
                val title = context.getString(if (m == DisplayMode.DAILY) R.string.adaptation_rain_daily else R.string.adaptation_rain_hourly)
                composeRule.onNode(hasText(title) and hasAnyAncestor(hasTestTag("timeline_title_rain_peak")),
                    useUnmergedTree = true).assertExists()
                composeRule.onNodeWithTag("timeline_title_cape_icon", useUnmergedTree = true).assertExists()
            } else {
                assertTrue(rainHeight <= adaptationColumnHeight(show, fontScale) + 1.dp &&
                    capeHeight <= adaptationColumnHeight(show, fontScale) + 1.dp)
                composeRule.onNodeWithTag("timeline_precipitation_peak_icon", useUnmergedTree = true).assertExists()
                composeRule.onNodeWithTag("timeline_cape_icon", useUnmergedTree = true).assertExists()
            }
            composeRule.onNodeWithTag("timeline_cape_value", useUnmergedTree = true).assertExists()
            val rate = WeatherUnits(UnitSystem.IMPERIAL).format(25.4, WeatherUnit.PRECIPITATION_RATE, 1, context.resources.configuration.locales[0])
            val expected = if (l == TimelineLayout.COLUMNS) context.getString(R.string.adaptation_rain_peak_value, rate) else rate
            composeRule.onNodeWithTag("timeline_precipitation_peak_value", useUnmergedTree = true).assertTextEquals(expected)
            assertTrue(composeRule.onAllNodesWithText("in/h", substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            if (!show) {
                // Confirm actual user interactions, not just click semantics.
                rain.performScrollTo().performClick()
                composeRule.onNodeWithTag("precipitation_peak_dialog", useUnmergedTree = true).assertExists()
                composeRule.onNodeWithText(context.getString(R.string.toast_dismiss)).performClick()
                cape.performScrollTo().performClick()
                composeRule.onNodeWithTag("convective_potential_dialog", useUnmergedTree = true).assertExists()
                composeRule.onNodeWithText(context.getString(R.string.toast_dismiss)).performClick()
            }
        }
    }
}
