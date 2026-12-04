package com.meteocompare.app.ui.citydetail

import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.meteocompare.app.core.locale.LocalClockFormatPreference
import com.meteocompare.app.domain.model.ClockFormatPreference
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.meteocompare.app.R
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SimplifiedTimelineCardTest {
    @get:Rule val composeRule = createComposeRule()

    private fun expectedHourlySunshine(minutes: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(
            R.string.sunshine_duration_minutes, minutes.toString()
        )

    private fun expectedDailySunshine(hours: Int, minutes: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(
            R.string.sunshine_duration_hours_minutes, hours.toString(), minutes.toString()
        )

    /** Legacy clock-label assertions intentionally exercise the explicit 24 h setting,
     * independently of the instrumentation device's language and saved preferences. */
    private fun setContentWith24HourClock(content: @Composable () -> Unit) {
        composeRule.setContent {
            CompositionLocalProvider(LocalClockFormatPreference provides ClockFormatPreference.HOUR_24) {
                content()
            }
        }
    }

    @Test
    fun sunshineColumnsShowMinutesHourlyAndHoursDaily() {
        val now = Instant.parse("2026-07-26T12:00:00Z")
        setContentWith24HourClock {
            MeteoCompareTheme {
                SimplifiedTimelineCard(
                    points = listOf(SimplifiedTimelinePoint(instant = now, estimatedSunHours = 0.3)),
                    mode = DisplayMode.HOURLY, timezone = "UTC", now = now
                )
            }
        }
        composeRule.onNodeWithText(expectedHourlySunshine(18), useUnmergedTree = true).assertExists()
    }

    @Test
    fun sunshineChronoShowsHourlyMinutes() {
        val now = Instant.parse("2026-07-26T12:00:00Z")
        setContentWith24HourClock {
            MeteoCompareTheme {
                ChronoTimelineView(
                    points = listOf(SimplifiedTimelinePoint(instant = now, estimatedSunHours = 0.3)),
                    mode = DisplayMode.HOURLY, timezone = "UTC", now = now
                )
            }
        }
        composeRule.onNodeWithText(expectedHourlySunshine(18), useUnmergedTree = true).assertExists()
    }

    @Test
    fun sunshineDailyColumnsKeepHours() {
        val now = Instant.parse("2026-07-26T12:00:00Z")
        setContentWith24HourClock {
            MeteoCompareTheme {
                SimplifiedTimelineCard(
                    points = listOf(SimplifiedTimelinePoint(date = java.time.LocalDate.of(2026, 7, 26), estimatedSunHours = 1.2)),
                    mode = DisplayMode.DAILY, timezone = "UTC", now = now
                )
            }
        }
        val expected = expectedDailySunshine(1, 12)
        composeRule.onNodeWithText(expected, useUnmergedTree = true).assertExists()
    }

    @Test
    fun sunshineDailyChronoKeepsHours() {
        val now = Instant.parse("2026-07-26T12:00:00Z")
        setContentWith24HourClock {
            MeteoCompareTheme {
                ChronoTimelineView(
                    points = listOf(SimplifiedTimelinePoint(date = java.time.LocalDate.of(2026, 7, 26), estimatedSunHours = 1.2)),
                    mode = DisplayMode.DAILY, timezone = "UTC", now = now
                )
            }
        }
        val expected = expectedDailySunshine(1, 12)
        composeRule.onNodeWithText(expected, useUnmergedTree = true).assertExists()
    }

    @Test
    fun columns_show_estimated_felt_temperature_only_for_hourly_available_values() {
        val point = SimplifiedTimelinePoint(
            instant = Instant.parse("2026-07-26T16:00:00Z"),
            temperatureC = 22.0, apparentTemperatureC = 17.0
        )
        setContentWith24HourClock {
            MeteoCompareTheme {
                SimplifiedTimelineCard(points = listOf(point), mode = DisplayMode.HOURLY,
                    timezone = "UTC", now = Instant.parse("2026-07-26T12:00:00Z"))
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithTag(TAG_TIMELINE_COLUMNS_APPARENT, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.apparent_temperature_short, "17°"), useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun columns_daily_do_not_reuse_an_hourly_felt_temperature() {
        val point = SimplifiedTimelinePoint(date = java.time.LocalDate.of(2026, 7, 26),
            tempMinC = 11.0, tempMaxC = 22.0, apparentTemperatureC = 17.0)
        setContentWith24HourClock {
            MeteoCompareTheme {
                SimplifiedTimelineCard(points = listOf(point), mode = DisplayMode.DAILY,
                    timezone = "UTC", now = Instant.parse("2026-07-26T12:00:00Z"))
            }
        }
        composeRule.onNodeWithTag(TAG_TIMELINE_COLUMNS_APPARENT, useUnmergedTree = true).assertExists()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.apparent_temperature_short, "—"),
            useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.apparent_temperature_short, "17°"),
            useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun chrono_view_shows_hourly_felt_value_above_heatmap_edge() {
        val hourly = SimplifiedTimelinePoint(instant = Instant.parse("2026-07-26T16:00:00Z"),
            temperatureC = 22.0, apparentTemperatureC = 15.0)
        setContentWith24HourClock {
            MeteoCompareTheme {
                ChronoTimelineView(points = listOf(hourly), mode = DisplayMode.HOURLY,
                    timezone = "UTC", now = Instant.parse("2026-07-26T12:00:00Z"))
            }
        }
        val feels = composeRule.onNodeWithTag(TAG_TIMELINE_CHRONO_APPARENT, useUnmergedTree = true)
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        val plot = composeRule.onNodeWithTag(TAG_TIMELINE_CHRONO_TEMPERATURE_PLOT, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("Feels-like label must have breathing room above the heatmap edge", feels.bottom <= plot.bottom - 4.dp)
    }

    @Test
    fun disagreement_badge_keeps_the_affected_metric_visible() {
        val point = SimplifiedTimelinePoint(
            instant = Instant.parse("2026-07-26T16:00:00Z"),
            temperatureC = 22.0,
            precipitationPercent = 50,
            precipitationModelCount = 3,
            windKmh = 18.0,
            modelCount = 3,
            temperatureModelCount = 3,
            windModelCount = 3,
            hasMultiModelEvidence = true,
            consensusPercent = 35,
            consensusLevel = ModelConsensusLevel.LOW,
            divergenceReasons = setOf(
                DivergenceReason.PRECIPITATION,
                DivergenceReason.WIND
            )
        )

        setContentWith24HourClock {
            MeteoCompareTheme {
                Surface {
                    // The divergence badge sits below the tall hourly column.
                    // Scroll to it rather than checking an off-viewport icon.
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        SimplifiedTimelineCard(
                            points = listOf(point),
                            mode = DisplayMode.HOURLY,
                            timezone = "Europe/Paris"
                        )
                    }
                }
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val rainLabel = context.getString(R.string.timeline_divergence_rain)
        val windLabel = context.getString(R.string.timeline_divergence_wind)
        val expected = context.getString(
            R.string.timeline_divergence_variables_accessibility,
            "$rainLabel, $windLabel"
        )
        composeRule.onNodeWithTag(TAG_TIMELINE_DIVERGENCE_REASON, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
            .assertContentDescriptionEquals(expected)
        // Icon content descriptions are intentionally merged into the parent
        // badge's accessible label; visual tags live in the unmerged tree.
        composeRule.onNodeWithTag(TAG_TIMELINE_DIVERGENCE_ICON_RAIN, useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TIMELINE_DIVERGENCE_ICON_WIND, useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun agreement_badge_uses_a_compact_percentage_instead_of_a_localized_label() {
        val point = SimplifiedTimelinePoint(
            instant = Instant.parse("2026-07-26T16:00:00Z"),
            temperatureC = 22.0,
            modelCount = 3,
            temperatureModelCount = 3,
            hasMultiModelEvidence = true,
            consensusPercent = 82,
            consensusLevel = ModelConsensusLevel.HIGH
        )

        setContentWith24HourClock {
            MeteoCompareTheme {
                Surface {
                    SimplifiedTimelineCard(
                        points = listOf(point),
                        mode = DisplayMode.HOURLY,
                        timezone = "Europe/Paris"
                    )
                }
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val agreementLabel = context.getString(R.string.timeline_consensus_high)
        val expected = context.getString(
            R.string.timeline_consensus_accessibility,
            agreementLabel,
            82
        )
        composeRule.onNodeWithTag(TAG_TIMELINE_CONSENSUS_BADGE)
            .assertIsDisplayed()
            .assertContentDescriptionEquals(expected)
        composeRule.onNodeWithText("82%").assertIsDisplayed()
        composeRule.onNodeWithText(agreementLabel).assertDoesNotExist()
    }

    @Test
    fun explicit_12h_clock_reformats_timeline_when_preference_changes() {
        val mode = androidx.compose.runtime.mutableStateOf(ClockFormatPreference.HOUR_24)
        val point = SimplifiedTimelinePoint(
            instant = Instant.parse("2026-07-26T16:00:00Z"),
            temperatureC = 22.0,
            modelCount = 2
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalClockFormatPreference provides mode.value) {
                MeteoCompareTheme {
                    SimplifiedTimelineCard(
                        points = listOf(point),
                        mode = DisplayMode.HOURLY,
                        timezone = "UTC",
                        now = Instant.parse("2026-07-26T12:20:00Z")
                    )
                }
            }
        }
        composeRule.onNodeWithText("16h").assertIsDisplayed()
        composeRule.runOnIdle { mode.value = ClockFormatPreference.HOUR_12 }
        composeRule.onNodeWithText("4 PM").assertIsDisplayed()
        composeRule.onNodeWithText("16h").assertDoesNotExist()
    }

    @Test
    fun first_future_point_keeps_its_real_hour_instead_of_now() {
        val point = SimplifiedTimelinePoint(
            instant = Instant.parse("2026-07-26T16:00:00Z"),
            temperatureC = 22.0,
            modelCount = 2,
            temperatureModelCount = 2,
            hasMultiModelEvidence = true
        )
        val now = Instant.parse("2026-07-26T12:20:00Z")

        setContentWith24HourClock {
            MeteoCompareTheme {
                Surface {
                    SimplifiedTimelineCard(
                        points = listOf(point),
                        mode = DisplayMode.HOURLY,
                        timezone = "UTC",
                        now = now
                    )
                }
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText("16h").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.timeline_now)).assertDoesNotExist()
    }

    @Test
    fun key_times_use_absolute_labels_without_relative_gap() {
        val points = listOf(
            SimplifiedTimelinePoint(
                instant = Instant.parse("2026-07-26T22:00:00Z"),
                temperatureC = 20.0,
                modelCount = 2,
                temperatureModelCount = 2,
                hasMultiModelEvidence = true
            ),
            SimplifiedTimelinePoint(
                instant = Instant.parse("2026-07-27T02:00:00Z"),
                temperatureC = 18.0,
                modelCount = 2,
                temperatureModelCount = 2,
                hasMultiModelEvidence = true
            )
        )

        setContentWith24HourClock {
            MeteoCompareTheme {
                Surface {
                    SimplifiedTimelineCard(
                        points = points,
                        mode = DisplayMode.HOURLY,
                        timezone = "UTC",
                        now = Instant.parse("2026-07-26T22:20:00Z")
                    )
                }
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText("+4 h").assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.timeline_tomorrow)).assertIsDisplayed()
        composeRule.onNodeWithText("02h").assertIsDisplayed()
    }

    @Test
    fun event_is_shown_on_the_ruler_without_changing_regular_points() {
        val start = Instant.parse("2026-07-26T12:00:00Z")
        val points = listOf(0L, 3L, 6L).map { offset ->
            SimplifiedTimelinePoint(
                instant = start.plusSeconds(offset * 3_600L),
                temperatureC = 20.0,
                modelCount = 3,
                temperatureModelCount = 3,
                hasMultiModelEvidence = true
            )
        }
        val eventPoint = SimplifiedTimelinePoint(
            instant = start.plusSeconds(4 * 3_600L),
            precipitationPercent = 80,
            precipitationModelCount = 3,
            modelCount = 3,
            hasMultiModelEvidence = true
        )
        val event = ForecastEvent(
            kind = ForecastEventKind.PRECIPITATION,
            impact = ForecastInsightLevel.WATCH,
            priority = 80,
            startPoint = eventPoint,
            peakPoint = eventPoint
        )

        setContentWith24HourClock {
            MeteoCompareTheme {
                Surface {
                    SimplifiedTimelineCard(
                        points = points,
                        events = listOf(event),
                        mode = DisplayMode.HOURLY,
                        timezone = "UTC",
                        now = start.minusSeconds(2 * 3_600L)
                    )
                }
            }
        }

        composeRule.onAllNodesWithTag(TAG_TIMELINE_EVENT_MARKER).assertCountEquals(1)
        composeRule.onNodeWithTag(TAG_TIMELINE_EVENT_MARKER).assertIsDisplayed()
        composeRule.onNodeWithText("12h").assertIsDisplayed()
        composeRule.onNodeWithText("15h").assertIsDisplayed()
        composeRule.onNodeWithText("18h").assertIsDisplayed()
    }

    @Test
    fun eventAssignmentsRefreshAfterDataAndLayoutChanges() {
        val start = Instant.parse("2026-07-26T12:00:00Z")
        val points = listOf(0L, 3L, 6L).map { offset ->
            SimplifiedTimelinePoint(instant = start.plusSeconds(offset * 3600), temperatureC = 20.0)
        }
        val events = androidx.compose.runtime.mutableStateOf(listOf(
            ForecastEvent(ForecastEventKind.PRECIPITATION, ForecastInsightLevel.WATCH, 80, points[1])
        ))
        val layout = androidx.compose.runtime.mutableStateOf(TimelineLayout.COLUMNS)
        setContentWith24HourClock {
            MeteoCompareTheme {
                Surface {
                    SimplifiedTimelineCard(points = points, events = events.value, mode = DisplayMode.HOURLY,
                        timezone = "UTC", now = start, layout = layout.value)
                }
            }
        }
        composeRule.onAllNodesWithTag(TAG_TIMELINE_EVENT_MARKER).assertCountEquals(1)
        composeRule.runOnIdle { events.value = emptyList() }
        composeRule.onAllNodesWithTag(TAG_TIMELINE_EVENT_MARKER).assertCountEquals(0)
        composeRule.runOnIdle { layout.value = TimelineLayout.CHRONO }
        composeRule.onNodeWithTag(TAG_TIMELINE_CHRONO_VIEW).assertExists()
        composeRule.runOnIdle {
            events.value = listOf(ForecastEvent(ForecastEventKind.WIND, ForecastInsightLevel.WATCH, 80, points[0]))
            layout.value = TimelineLayout.COLUMNS
        }
        composeRule.onAllNodesWithTag(TAG_TIMELINE_EVENT_MARKER).assertCountEquals(1)
    }

    @Test
    fun timeline_uses_temperature_heatmap_and_precipitation_intensity_marker() {
        val point = SimplifiedTimelinePoint(
            instant = Instant.parse("2026-07-26T16:00:00Z"),
            temperatureC = 28.0,
            temperatureMinAcrossModels = 26.0,
            temperatureMaxAcrossModels = 30.0,
            precipitationPercent = 80,
            precipitationSource = PrecipitationSignalSource.MODEL_AGREEMENT,
            precipitationModelCount = 5,
            wetModelCount = 4,
            modelCount = 5,
            temperatureModelCount = 5,
            hasMultiModelEvidence = true,
            consensusPercent = 76,
            consensusLevel = ModelConsensusLevel.MEDIUM
        )

        setContentWith24HourClock {
            MeteoCompareTheme {
                Surface {
                    SimplifiedTimelineCard(
                        points = listOf(point),
                        mode = DisplayMode.HOURLY,
                        timezone = "UTC",
                        showDailyRanges = true
                    )
                }
            }
        }

        composeRule.onNodeWithTag(TAG_TIMELINE_HEATMAP_BAND).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TIMELINE_PRECIP_HEAT_DOT).assertIsDisplayed()
        composeRule.onNodeWithText("28°").assertIsDisplayed()
        composeRule.onNodeWithText("(26–30)").assertIsDisplayed()
    }

    @Test
    fun timeline_range_selector_exposes_only_hourly_and_daily() {
        val point = SimplifiedTimelinePoint(
            instant = Instant.parse("2026-07-26T16:00:00Z"),
            temperatureC = 22.0,
            modelCount = 2,
            temperatureModelCount = 2,
            hasMultiModelEvidence = true
        )
        var requestedRange: TimelineRange? = null

        setContentWith24HourClock {
            MeteoCompareTheme {
                Surface {
                    SimplifiedTimelineCard(
                        points = listOf(point),
                        mode = DisplayMode.HOURLY,
                        timezone = "UTC",
                        range = TimelineRange.HOURLY,
                        onRangeChange = { requestedRange = it },
                        availableRanges = TimelineRange.entries.toSet(),
                        onLayoutChange = {}
                    )
                }
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithTag(TAG_TIMELINE_MODE_SELECTOR).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TIMELINE_LAYOUT_SELECTOR).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.display_mode_hourly))
            .assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.display_mode_daily))
            .assertIsDisplayed()
            .performClick()

        composeRule.runOnIdle {
            assertEquals(TimelineRange.DAILY, requestedRange)
        }
    }

    @Test
    fun timeline_layout_selector_switches_from_columns_to_chrono() {
        val point = SimplifiedTimelinePoint(
            instant = Instant.parse("2026-07-26T16:00:00Z"),
            temperatureC = 22.0,
            cloudCoverPercent = 45,
            windKmh = 18.0,
            modelCount = 3,
            temperatureModelCount = 3,
            windModelCount = 3,
            conditionModelCount = 3,
            hasMultiModelEvidence = true,
            consensusPercent = 82,
            consensusLevel = ModelConsensusLevel.HIGH
        )

        setContentWith24HourClock {
            val layout = androidx.compose.runtime.remember {
                androidx.compose.runtime.mutableStateOf(TimelineLayout.COLUMNS)
            }
            MeteoCompareTheme {
                Surface {
                    SimplifiedTimelineCard(
                        points = listOf(point),
                        mode = DisplayMode.HOURLY,
                        timezone = "UTC",
                        layout = layout.value,
                        onLayoutChange = { layout.value = it }
                    )
                }
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithTag(TAG_TIMELINE_LAYOUT_SELECTOR).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.timeline_layout_chrono))
            .assertIsDisplayed()
            .performClick()
        composeRule.onNodeWithTag(TAG_TIMELINE_CHRONO_VIEW).assertIsDisplayed()
    }

    @Test
    fun chrono_view_keeps_weather_metrics_on_a_shared_timeline() {
        val point = SimplifiedTimelinePoint(
            instant = Instant.parse("2026-07-26T16:00:00Z"),
            temperatureC = 24.0,
            precipitationPercent = 70,
            precipitationConditionalMm = 1.4,
            cloudCoverPercent = 62,
            windKmh = 21.0,
            windGustKmh = 34.0,
            condition = com.meteocompare.app.domain.model.WeatherCondition.RAIN,
            modelCount = 4,
            familyCount = 4,
            temperatureModelCount = 4,
            windModelCount = 4,
            conditionModelCount = 4,
            hasMultiModelEvidence = true,
            consensusPercent = 68,
            consensusLevel = ModelConsensusLevel.MEDIUM
        )

        setContentWith24HourClock {
            MeteoCompareTheme {
                Surface {
                    SimplifiedTimelineCard(
                        points = listOf(point),
                        mode = DisplayMode.HOURLY,
                        timezone = "UTC",
                        layout = TimelineLayout.CHRONO
                    )
                }
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithTag(TAG_TIMELINE_CHRONO_VIEW).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TIMELINE_CHRONO_DATE_LANE).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TIMELINE_CHRONO_CONDITIONS_LANE).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.timeline_date_label)).assertIsDisplayed()
        composeRule.onNodeWithText("16h").assertIsDisplayed()
        val dateLaneBounds = composeRule.onNodeWithTag(TAG_TIMELINE_CHRONO_DATE_LANE)
            .fetchSemanticsNode().boundsInRoot
        val conditionsLaneBounds = composeRule.onNodeWithTag(TAG_TIMELINE_CHRONO_CONDITIONS_LANE)
            .fetchSemanticsNode().boundsInRoot
        val timeBounds = composeRule.onNodeWithText("16h").fetchSemanticsNode().boundsInRoot
        assertTrue(dateLaneBounds.top < conditionsLaneBounds.top)
        assertTrue(timeBounds.bottom <= conditionsLaneBounds.top)
        composeRule.onNodeWithText(context.getString(R.string.metric_temperature)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.metric_precipitation)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.metric_wind)).assertIsDisplayed()
        composeRule.onNodeWithText("70%").assertIsDisplayed()
        composeRule.onNodeWithText("62%").assertIsDisplayed()
        composeRule.onNodeWithText("68%").assertIsDisplayed()
    }

    @Test
    fun chrono_view_exposes_the_point_highlight_used_by_insight_focus() {
        val point = SimplifiedTimelinePoint(
            instant = Instant.parse("2026-07-26T16:00:00Z"),
            temperatureC = 24.0,
            condition = com.meteocompare.app.domain.model.WeatherCondition.RAIN
        )

        setContentWith24HourClock {
            MeteoCompareTheme {
                Surface {
                    ChronoTimelineView(
                        points = listOf(point),
                        mode = DisplayMode.HOURLY,
                        timezone = "UTC",
                        now = Instant.parse("2026-07-26T12:00:00Z"),
                        highlightedKey = timelinePointKey(point)
                    )
                }
            }
        }

        composeRule.onNodeWithTag(TAG_TIMELINE_POINT_FOCUSED).assertIsDisplayed()
    }

    @Test
    fun chrono_wind_cells_show_units_for_speed_and_gusts() {
        val point = SimplifiedTimelinePoint(
            instant = Instant.parse("2026-07-26T16:00:00Z"),
            windKmh = 18.0,
            windGustKmh = 31.0
        )

        setContentWith24HourClock {
            MeteoCompareTheme {
                Surface {
                    ChronoTimelineView(
                        points = listOf(point),
                        mode = DisplayMode.HOURLY,
                        timezone = "UTC",
                        now = Instant.parse("2026-07-26T12:00:00Z")
                    )
                }
            }
        }

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(
            context.getString(R.string.forecast_insight_metric_wind, "18", "km/h"),
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.timeline_wind_gust, "31", "km/h"),
            useUnmergedTree = true
        ).assertIsDisplayed()
    }

}
