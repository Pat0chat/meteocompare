package com.meteocompare.app.ui.citylist

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performScrollTo
import com.meteocompare.app.domain.model.*
import com.meteocompare.app.testutil.TestFixtures
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class HomeScenarioDetailTest {
    @get:Rule val composeRule = createComposeRule()
    private val start = Instant.parse("2026-07-15T10:00:00Z")
    private fun scenario(model: WeatherModel, kind: WeatherScenarioKind, wet: Set<Int>) = WeatherScenario(
        kind = kind, modelCount = 1, totalModelCount = 2, startInstant = start,
        members = listOf(ScenarioMember(model, List(12) { offset ->
            ScenarioHour(offset, temperatureC = 20.0, precipitationMm = if (offset in wet) 1.0 else 0.0,
                cloudPercent = 80, gustKmh = 20.0, wet = offset in wet)
        }))
    )
    private val scenarios = listOf(scenario(WeatherModel.GFS, WeatherScenarioKind.RAIN, setOf(0, 1, 4)),
        scenario(WeatherModel.ECMWF, WeatherScenarioKind.CLEAR, emptySet()))

    @Test fun each_row_opens_its_own_models_and_closes_without_navigation() {
        var opens = 0
        val forecast = ForecastState.Loaded(
            today = DayConfidence(date = TestFixtures.today,
                tempMax = ConfidenceScore(80, 20.0, 22.0, 21.0, 1.0, 2), tempMin = null,
                precipitation = PrecipitationConfidence.NoRain(100, 2, 0.0),
                windMax = ConfidenceScore(80, 8.0, 12.0, 10.0, 1.0, 2)),
            currentTemp = 20.0, fetchedAt = start, next12hScenarios = scenarios
        )
        composeRule.setContent {
            MeteoCompareTheme {
                CityCard(state = CityCardState(TestFixtures.paris, forecast), expanded = true,
                    onClick = { opens++ }, onRemove = {}, onRetry = {})
            }
        }
        composeRule.onNodeWithTag("home_scenarios_toggle", useUnmergedTree = true).performClick()
        composeRule.onNodeWithTag("home_scenario_row_0", useUnmergedTree = true).performClick()
        composeRule.onNodeWithTag("home_scenario_details", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(WeatherModel.GFS.displayName, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(WeatherModel.ECMWF.displayName, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("home_scenario_close", useUnmergedTree = true).performClick()
        composeRule.onNodeWithTag("home_scenario_row_1", useUnmergedTree = true).performClick()
        composeRule.onNodeWithText(WeatherModel.ECMWF.displayName, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(WeatherModel.GFS.displayName, useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("home_scenario_close", useUnmergedTree = true).performClick()
        composeRule.runOnIdle { assertEquals(0, opens) }
    }

    @Test fun all_precipitation_titles_preserve_timing_even_when_wet_windows_overlap() {
        val labels = mutableListOf<String>()
        val rain = scenarios.first()
        val timings = listOf(WeatherScenarioTiming.EARLY, WeatherScenarioTiming.MIDDLE,
            WeatherScenarioTiming.LATE, WeatherScenarioTiming.THROUGHOUT)
        composeRule.setContent {
            MeteoCompareTheme {
                val titles = listOf(WeatherScenarioKind.RAIN, WeatherScenarioKind.SHOWERS,
                    WeatherScenarioKind.SNOW, WeatherScenarioKind.FREEZING_RAIN,
                    WeatherScenarioKind.THUNDERSTORM, WeatherScenarioKind.PRECIPITATION_UNCERTAIN).flatMap { kind ->
                    timings.map { weatherScenarioTitle(rain.copy(kind = kind, timing = it)) }
                }
                androidx.compose.runtime.SideEffect {
                    labels.clear()
                    labels.addAll(titles)
                }
            }
        }
        composeRule.runOnIdle {
            assertEquals(6 * timings.size, labels.size)
            assertEquals(labels.size, labels.distinct().size)
        }
    }

    @Test fun selected_scenario_is_reset_when_the_forecast_changes() {
        val data = androidx.compose.runtime.mutableStateOf(scenarios)
        composeRule.setContent {
            MeteoCompareTheme {
                HomeWeatherFooter(data.value, fetchedAt = start, timezone = ZoneId.of("Europe/Paris"))
            }
        }
        composeRule.onNodeWithTag("home_scenarios_toggle", useUnmergedTree = true).performClick()
        composeRule.onNodeWithTag("home_scenario_row_0", useUnmergedTree = true).performClick()
        composeRule.onNodeWithTag("home_scenario_details", useUnmergedTree = true).assertExists()
        composeRule.runOnIdle { data.value = listOf(scenarios.last()) }
        composeRule.onNodeWithTag("home_scenario_details", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun charts_share_a_bounded_hour_selection() {
        composeRule.setContent {
            MeteoCompareTheme {
                HomeScenarioDetailDialog(scenarios.first(), ZoneId.of("Europe/Paris"), onDismiss = {})
            }
        }
        val previous = composeRule.onNodeWithTag("home_scenario_previous_hour", useUnmergedTree = true)
        val next = composeRule.onNodeWithTag("home_scenario_next_hour", useUnmergedTree = true)
        previous.performScrollTo().assertIsNotEnabled()
        for (metric in listOf("precipitation", "temperature", "cloud", "gust")) {
            composeRule.onNodeWithTag("home_scenario_chart_$metric", useUnmergedTree = true).assertExists()
        }
        repeat(2) { next.performScrollTo().performClick() }
        val rain = composeRule.onNodeWithTag("home_scenario_value_precipitation", useUnmergedTree = true)
        rain.performScrollTo().assertTextContains("0", substring = true)
        repeat(9) { next.performScrollTo().performClick() }
        next.assertIsNotEnabled()
    }

    @Test fun invalid_and_missing_precipitation_stays_distinct_from_dry_hour() {
        val original = scenarios.first()
        val member = original.members.single()
        val hours = member.hours.map { hour ->
            when (hour.offset) {
                0 -> hour.copy(precipitationMm = 5001.0, wet = null)
                1 -> hour.copy(precipitationMm = 0.0, wet = false)
                else -> hour
            }
        }
        composeRule.setContent {
            MeteoCompareTheme {
                HomeScenarioDetailDialog(original.copy(members = listOf(member.copy(hours = hours))),
                    ZoneId.of("Europe/Paris"), onDismiss = {})
            }
        }
        val rain = composeRule.onNodeWithTag("home_scenario_value_precipitation", useUnmergedTree = true)
        rain.performScrollTo().assertTextContains("—", substring = true)
        rain.assertTextContains("0/1", substring = true)
        composeRule.onNodeWithTag("home_scenario_next_hour", useUnmergedTree = true).performScrollTo().performClick()
        rain.performScrollTo().assertTextContains("0", substring = true)
    }
}
