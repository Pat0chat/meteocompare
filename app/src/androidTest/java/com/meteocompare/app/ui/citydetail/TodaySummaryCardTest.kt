package com.meteocompare.app.ui.citydetail

import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import com.meteocompare.app.core.locale.LocalClockFormatPreference
import com.meteocompare.app.core.locale.WeatherTimeFormat
import com.meteocompare.app.domain.model.ClockFormatPreference
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.meteocompare.app.R
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.ConfidenceScore
import com.meteocompare.app.domain.model.DayConfidence
import com.meteocompare.app.domain.model.HourlyForecast
import com.meteocompare.app.domain.model.PrecipitationConfidence
import com.meteocompare.app.domain.model.PrecipitationConsensusMeta
import java.time.ZoneId
import com.meteocompare.app.testutil.TestFixtures
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TodaySummaryCardTest {
    @get:Rule val composeRule = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun render(
        today: DayConfidence,
        modelCount: Int = 5,
        forecast: CityForecast? = null,
        uvIndex: Double? = null,
        apparent: Double? = null,
        currentTemp: Double? = null
    ) {
        composeRule.setContent {
            CompositionLocalProvider(LocalClockFormatPreference provides ClockFormatPreference.HOUR_24) {
                MeteoCompareTheme {
                    Surface {
                        TodaySummaryCard(
                            today = today,
                            modelCount = modelCount,
                            currentTemp = currentTemp,
                            currentApparentTemp = apparent,
                            forecast = forecast,
                            uvIndex = uvIndex
                        )
                    }
                }
            }
        }
    }

    private fun forecastWithSunshine(): CityForecast {
        val zone = ZoneId.of("Europe/Paris")
        val date = TestFixtures.today
        val start = date.atStartOfDay(zone).toInstant()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant()
        val hourCount = java.time.Duration.between(start, end).toHours().toInt()
        val sunrise = date.atTime(6, 0).atZone(zone).toInstant()
        val sunset = date.atTime(18, 0).atZone(zone).toInstant()
        val original = TestFixtures.forecast()
        val forecast = original.copy(seriesByModel = original.seriesByModel.mapValues { (_, series) ->
            series.copy(
                hourly = series.hourly.copy(
                    timestamps = List(hourCount) { start.plusSeconds(it * 3600L) },
                    cloudCover = List(hourCount) { 50 },
                    cloudCoverLow = emptyList(), cloudCoverMid = emptyList(), cloudCoverHigh = emptyList(),
                    sunshineDuration = emptyList(), directNormalIrradiance = emptyList()
                ),
                daily = series.daily.copy(sunrise = listOf(sunrise), sunset = listOf(sunset))
            )
        })
        return forecast
    }

    @Test
    fun cloudLayersChartOpensDetailsWithIndependentLayersAndModelValues() {
        val existing = forecastWithSunshine()
        val forecast = existing.copy(seriesByModel = existing.seriesByModel.mapValues { (_, model) ->
            model.copy(hourly = model.hourly.copy(
                cloudCoverLow = List(model.hourly.timestamps.size) { 8 },
                cloudCoverMid = List(model.hourly.timestamps.size) { 18 },
                cloudCoverHigh = List(model.hourly.timestamps.size) { 95 }
            ))
        })
        // Use an hour present in the source, even when the test runs near midnight.
        val timestamp = forecast.seriesByModel.values.first().hourly.timestamps.first()
        composeRule.setContent {
            MeteoCompareTheme {
                TodaySummaryCard(
                    today = DayConfidence(TestFixtures.today, null, null, null, null),
                    modelCount = 3, currentTemp = 10.0,
                    forecast = forecast, now = timestamp
                )
            }
        }
        composeRule.onNodeWithTag(TAG_TODAY_CLOUD_CURRENT, useUnmergedTree = true)
            .assertExists()
        // Only the current forecast hour belongs to the collapsed summary.
        composeRule.onNodeWithTag(TAG_TODAY_CLOUD_TIMELINE, useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_TODAY_CLOUD_LAYERS, useUnmergedTree = true)
            .assertExists().assertHasClickAction().performClick()
        composeRule.onNodeWithTag(TAG_TODAY_CLOUD_TIMELINE, useUnmergedTree = true)
            .assertExists()
        // Time navigation belongs to the fixed dialog header rather than the
        // scrolling graph/model details, including on smaller screens.
        composeRule.onNodeWithTag("today_cloud_hour_selector", useUnmergedTree = true)
            .assertExists().assertIsDisplayed()
        // The last hour also exists even when the rail scrolls horizontally.
        composeRule.onNodeWithTag("today_cloud_hour_8", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag("today_cloud_selected_summary", useUnmergedTree = true)
            .assertExists()
        (0..3).forEach { band ->
            composeRule.onNodeWithTag("today_cloud_band_label_$band", useUnmergedTree = true)
                .assertExists()
            composeRule.onNodeWithTag("today_cloud_band_chart_$band", useUnmergedTree = true)
                .assertExists()
        }
        composeRule.onNodeWithTag(TAG_TODAY_CLOUD_DIALOG, useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.summary_cloud_layers_models),
            useUnmergedTree = true).assertExists()
        // Every model has its own card; a missing layer remains a dash, never 0%.
        val firstModel = forecast.seriesByModel.keys.first()
        composeRule.onNodeWithTag("today_cloud_model_${firstModel.name}", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.summary_cloud_layers_not_sum),
            useUnmergedTree = true).assertExists()
        // Select the next hour while the selector is in its initial viewport.
        // Once the explanations are expanded, the dialog deliberately scrolls
        // to the bottom; performScrollTo() on a chip inside the horizontally
        // scrolling Row only scrolls that Row, not the outer vertical dialog.
        composeRule.onNodeWithTag("today_cloud_hour_1", useUnmergedTree = true)
            .assertExists().assertIsDisplayed().performClick()
        composeRule.onNodeWithText(context.getString(R.string.summary_cloud_layers_models),
            useUnmergedTree = true).assertExists()

        // The explanation button follows the per-model rows at the bottom of
        // the vertical dialog. Bring it on-screen before tapping it, and keep
        // its content verification as the final step of this interaction test.
        composeRule.onNodeWithTag("today_cloud_veil_explanation", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("today_cloud_explanation_toggle", useUnmergedTree = true)
            .performScrollTo().assertExists().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("today_cloud_veil_explanation", useUnmergedTree = true)
            .performScrollTo().assertExists().assertIsDisplayed()
        // Changing hours must remain accessible even while the explanation is
        // expanded and the model details are scrolled to the bottom.
        composeRule.onNodeWithTag("today_cloud_hour_0", useUnmergedTree = true)
            .assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("today_cloud_selected_summary", useUnmergedTree = true)
            .assertExists()
    }


    @Test
    fun cloudCurrentSnapshotDoesNotShowFutureValuesUntilHourIsSelectedInDialog() {
        val start = java.time.Instant.parse("2026-11-12T13:00:00Z")
        val samples = listOf(
            CloudLayerHour(start, total = 22, low = 8, mid = 12, high = 17, readings = emptyList()),
            CloudLayerHour(start.plusSeconds(3600), total = 91, low = 85, mid = 80, high = 70,
                readings = emptyList())
        )
        composeRule.setContent {
            MeteoCompareTheme {
                TodayCloudLayersCard(samples, ZoneId.of("Europe/Paris"), java.util.Locale.FRANCE)
            }
        }
        composeRule.onNodeWithTag("today_cloud_current_value_0", useUnmergedTree = true)
            .assertTextEquals("22 %")
        composeRule.onNodeWithText("91 %", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_TODAY_CLOUD_LAYERS, useUnmergedTree = true)
            .performClick()
        composeRule.onNodeWithTag("today_cloud_hour_1", useUnmergedTree = true).performClick()
        // The selected total appears both in the chart and in the details;
        // verify the exact value, not a globally unique text node.
        composeRule.onNodeWithTag("today_cloud_selected_value_0", useUnmergedTree = true)
            .assertTextEquals("91 %")
    }

    @Test
    fun cloudCurrentSnapshotDoesNotBorrowTheNextHourWhenCurrentCloudsAreMissing() {
        val start = java.time.Instant.parse("2026-11-12T13:00:00Z")
        val samples = listOf(
            CloudLayerHour(start, total = null, low = null, mid = null, high = null,
                readings = emptyList()),
            CloudLayerHour(start.plusSeconds(3600), total = 98, low = 5, mid = 12, high = 95,
                readings = emptyList())
        )
        composeRule.setContent {
            MeteoCompareTheme {
                TodayCloudLayersCard(samples, ZoneId.of("Europe/Paris"), java.util.Locale.FRANCE)
            }
        }
        composeRule.onNodeWithTag("today_cloud_current_value_0", useUnmergedTree = true)
            .assertTextEquals("—")
        composeRule.onNodeWithText("98 %", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_TODAY_CLOUD_LAYERS, useUnmergedTree = true).performClick()
        composeRule.onNodeWithTag("today_cloud_hour_1", useUnmergedTree = true).performClick()
        // The hourly chart and selected summary can both show 98%.
        // This test must assert the selected hour, not assume text uniqueness.
        composeRule.onNodeWithTag("today_cloud_selected_value_0", useUnmergedTree = true)
            .assertTextEquals("98 %")
    }

    @Test
    fun cloudCurrentSummaryAppearsBelowWindSummary() {
        val original = forecastWithSunshine()
        val forecast = original.copy(seriesByModel = original.seriesByModel.mapValues { (_, model) ->
            model.copy(hourly = model.hourly.copy(
                cloudCoverHigh = List(model.hourly.timestamps.size) { 70 },
                cloudCoverLow = List(model.hourly.timestamps.size) { 10 },
                cloudCoverMid = List(model.hourly.timestamps.size) { 20 }
            ))
        })
        val start = forecast.seriesByModel.values.first().hourly.timestamps.first()
        composeRule.setContent {
            MeteoCompareTheme {
                TodaySummaryCard(
                    today = DayConfidence(
                        date = TestFixtures.today,
                        tempMax = null,
                        tempMin = null,
                        precipitation = null,
                        windMax = ConfidenceScore(85, 12.0, 20.0, 16.0, 2.0, 3)
                    ),
                    modelCount = 3,
                    currentTemp = 10.0,
                    forecast = forecast,
                    now = start
                )
            }
        }
        val wind = composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_WIND_PANEL, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val clouds = composeRule.onNodeWithTag(TAG_TODAY_CLOUD_LAYERS, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("Cloud cover must follow the wind section", clouds.top >= wind.bottom)
    }

    @Test
    fun todaySummaryShowsDailySunshineWhenFullDayCloudForecastExists() {
        val date = TestFixtures.today
        val forecast = forecastWithSunshine()
        render(DayConfidence(date, null, null, null, null), forecast = forecast)
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_SUNSHINE, useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(
            "${context.getString(R.string.compare_sunshine)} · " +
                context.getString(R.string.sunshine_duration_hours, "6") + " ⓘ",
            useUnmergedTree = true
        ).assertExists()
    }

    @Test
    fun sunshineSharesTheSunTitleRowAndDaylightIsCenteredBelowTheCurve() {
        render(
            DayConfidence(TestFixtures.today, null, null, null, null),
            forecast = forecastWithSunshine()
        )
        val sunshine = composeRule.onNodeWithTag(
            TAG_TODAY_SUMMARY_SUNSHINE, useUnmergedTree = true
        ).assertIsDisplayed().getUnclippedBoundsInRoot()
        val sunTitle = composeRule.onNodeWithText(
            context.getString(R.string.detail_solar_title), useUnmergedTree = true
        ).assertIsDisplayed().getUnclippedBoundsInRoot()
        val daylight = composeRule.onNodeWithTag(
            TAG_DETAIL_SOLAR_DAYLIGHT_VALUE, useUnmergedTree = true
        ).assertIsDisplayed().getUnclippedBoundsInRoot()
        val curve = composeRule.onNodeWithTag(
            TAG_DETAIL_SOLAR_CURVE, useUnmergedTree = true
        ).getUnclippedBoundsInRoot()
        val sunrise = composeRule.onNodeWithTag(
            TAG_DETAIL_SOLAR_SUNRISE_ICON, useUnmergedTree = true
        ).getUnclippedBoundsInRoot()
        val sunset = composeRule.onNodeWithTag(
            TAG_DETAIL_SOLAR_SUNSET_ICON, useUnmergedTree = true
        ).getUnclippedBoundsInRoot()
        val section = composeRule.onNodeWithTag(
            TAG_DETAIL_SOLAR_CARD, useUnmergedTree = true
        ).getUnclippedBoundsInRoot()
        val sunshineMidY = (sunshine.top.value + sunshine.bottom.value) / 2f
        val sunTitleMidY = (sunTitle.top.value + sunTitle.bottom.value) / 2f
        val daylightMidX = (daylight.left.value + daylight.right.value) / 2f
        val sectionMidX = (section.left.value + section.right.value) / 2f

        assertTrue("Sunshine must sit to the right of Sun", sunshine.left >= sunTitle.right)
        assertTrue("Sunshine and Sun must share a row", kotlin.math.abs(sunshineMidY - sunTitleMidY) < 14f)
        // Le composant possède un padding horizontal de 3 dp. La pastille
        // doit être alignée au bord droit utile, pas simplement après « Sun ».
        assertEquals("Sunshine must be right-aligned in the Sun section",
            section.right.value - 3f, sunshine.right.value, 3f)
        assertTrue("Daylight belongs below the curve", daylight.top >= curve.bottom)
        composeRule.onNodeWithText(
            context.getString(R.string.detail_solar_daylight, 12, 0), useUnmergedTree = true
        ).assertExists()
        assertTrue("Daylight must sit between sunrise and sunset", daylight.left >= sunrise.right && daylight.right <= sunset.left)
        assertEquals("Daylight is horizontally centered", sectionMidX, daylightMidX, 2f)
        assertTrue("Daylight must remain inside the solar section", daylight.bottom <= section.bottom)
        composeRule.onAllNodesWithTag(TAG_TODAY_SUMMARY_SUNSHINE, useUnmergedTree = true)
            .assertCountEquals(1)
    }

    @Test
    fun sunshineOpensAndClosesSharedDailyDetailsDialog() {
        render(
            DayConfidence(TestFixtures.today, null, null, null, null),
            forecast = forecastWithSunshine()
        )
        val sunshine = composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_SUNSHINE, useUnmergedTree = true)
        val dialog = composeRule.onNodeWithTag("sunshine_details_dialog", useUnmergedTree = true)
        sunshine.assertExists().assertHasClickAction()
        dialog.assertDoesNotExist()

        sunshine.performClick()
        dialog.assertIsDisplayed()
        composeRule.onNodeWithTag("sunshine_evidence_chart", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("sunshine_methods_toggle", useUnmergedTree = true).performScrollTo().performClick()
        composeRule.onNodeWithText(context.getString(R.string.sunshine_source_total),
            substring = true, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.sunshine_source_model),
            substring = true, useUnmergedTree = true).assertDoesNotExist()

        composeRule.onNodeWithText(context.getString(R.string.condition_explanation_close)).performClick()
        dialog.assertDoesNotExist()
        sunshine.assertExists()
        composeRule.onNodeWithText(
            "${context.getString(R.string.compare_sunshine)} · " +
                context.getString(R.string.sunshine_duration_hours, "6") + " ⓘ",
            useUnmergedTree = true
        ).assertExists()
        sunshine.performClick()
        dialog.assertIsDisplayed()
    }

    @Test
    fun todaySummaryDoesNotInventSunshineWithoutCloudCoverData() {
        val original = TestFixtures.forecast()
        val forecast = original.copy(seriesByModel = original.seriesByModel.mapValues { (_, series) ->
            series.copy(hourly = series.hourly.copy(cloudCover = emptyList()))
        })
        render(DayConfidence(TestFixtures.today, null, null, null, null), forecast = forecast)
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_SUNSHINE, useUnmergedTree = true)
            .assertDoesNotExist()
        // Daylight remains available even when the clouds are not known.
        composeRule.onNodeWithTag(TAG_DETAIL_SOLAR_DAYLIGHT_VALUE, useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun today_summary_shows_estimated_felt_temperature_when_available() {
        render(today = DayConfidence(TestFixtures.today, null, null, null, null), currentTemp = 20.0, apparent = 16.0)
        val feels = composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_APPARENT, useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals(context.getString(R.string.apparent_temperature_summary, "16°"))
            .getUnclippedBoundsInRoot()
        val temperature = composeRule.onNodeWithText("20°", useUnmergedTree = true)
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("Feels-like must be to the right of the air temperature", feels.left >= temperature.right)
        assertTrue("Both values must stay on the same row", kotlin.math.abs(
            (feels.top.value + feels.bottom.value) / 2f -
                (temperature.top.value + temperature.bottom.value) / 2f
        ) <= 12f)
    }

    @Test
    fun feels_like_daily_extremes_use_the_existing_min_and_max_rails() {
        val zone = ZoneId.of("Europe/Paris")
        val start = TestFixtures.today.atStartOfDay(zone).toInstant()
        val end = TestFixtures.today.plusDays(1).atStartOfDay(zone).toInstant()
        val hours = java.time.Duration.between(start, end).toHours().toInt()
        val forecast = TestFixtures.forecast().copy(
            seriesByModel = TestFixtures.forecast().seriesByModel.mapValues { (model, series) ->
                series.copy(hourly = series.hourly.copy(
                    timestamps = List(hours) { start.plusSeconds(it * 3600L) },
                    apparentTemperature = List(hours) { 8.0 + it * 0.3 + model.ordinal * 0.2 }
                ))
            }
        )
        render(
            today = DayConfidence(
                date = TestFixtures.today,
                tempMax = ConfidenceScore(90, 23.0, 27.0, 25.0, 1.0, 3),
                tempMin = ConfidenceScore(85, 11.0, 15.0, 13.0, 1.0, 3),
                precipitation = null,
                windMax = null
            ),
            forecast = forecast
        )

        // Each min/max has two aligned, independently readable rails, without
        // numeric labels floating over the chart. All values stay in the left column.
        for (extreme in listOf("min", "max")) {
            val air = composeRule.onNodeWithTag("today_summary_temp_${extreme}_rail", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val felt = composeRule.onNodeWithTag("today_apparent_${extreme}_inline_bar", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val airValue = composeRule.onNodeWithTag(
                if (extreme == "min") TAG_TODAY_SUMMARY_TEMP_MIN_CENTRAL
                else TAG_TODAY_SUMMARY_TEMP_MAX_CENTRAL, useUnmergedTree = true
            ).getUnclippedBoundsInRoot()
            val feltValue = composeRule.onNodeWithTag("today_apparent_${extreme}_central", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val airLabel = composeRule.onNodeWithTag(
                (if (extreme == "min") TAG_TODAY_SUMMARY_TEMP_MIN_CENTRAL
                 else TAG_TODAY_SUMMARY_TEMP_MAX_CENTRAL) + "_label", useUnmergedTree = true
            ).getUnclippedBoundsInRoot()
            val feelsLabel = composeRule.onNodeWithTag(
                "today_apparent_${extreme}_central_name", useUnmergedTree = true
            ).getUnclippedBoundsInRoot()
            val airConvergence = composeRule.onNodeWithTag(
                if (extreme == "min") TAG_TODAY_SUMMARY_TEMP_MIN_CONVERGENCE
                else TAG_TODAY_SUMMARY_TEMP_MAX_CONVERGENCE, useUnmergedTree = true
            ).getUnclippedBoundsInRoot()
            // The uploaded CityDetailScreen places Min/Max, convergence and
            // temperature on one line, in that order. The intervening percentage
            // must not cause overlap or push the central value onto the rail.
            assertTrue("Min/Max label must precede convergence", airLabel.right <= airConvergence.left)
            assertTrue("Convergence must precede the air value", airConvergence.right <= airValue.left)
            assertTrue("Min/Max, convergence and temperature stay on the same row",
                kotlin.math.abs((airLabel.top.value + airLabel.bottom.value) -
                    (airValue.top.value + airValue.bottom.value)) <= 16f &&
                    kotlin.math.abs((airConvergence.top.value + airConvergence.bottom.value) -
                    (airValue.top.value + airValue.bottom.value)) <= 16f)
            assertTrue("Feels label must precede its value without a legend dot", feelsLabel.right <= feltValue.left)
            assertTrue("Feels label must sit directly next to its value",
                (feltValue.left - feelsLabel.right).value <= 12f)
            assertTrue("Air label and value must be on one line", kotlin.math.abs(
                (airLabel.top.value + airLabel.bottom.value) - (airValue.top.value + airValue.bottom.value)
            ) <= 16f)
            assertTrue("Feels label and value must be on one line", kotlin.math.abs(
                (feelsLabel.top.value + feelsLabel.bottom.value) - (feltValue.top.value + feltValue.bottom.value)
            ) <= 16f)
            assertTrue("Air value stays to the left of the plot", airValue.right <= air.left)
            assertTrue("Felt value stays to the left of the plot", feltValue.right <= felt.left)
            assertTrue("Air and felt rails share a right-aligned domain", kotlin.math.abs(air.left.value - felt.left.value) < 1f)
            assertTrue("Felt rail remains below air rail", air.bottom <= felt.top)
            assertTrue("Values don't overlap", airValue.bottom <= feltValue.top)
            composeRule.onNodeWithTag("today_apparent_${extreme}_central", useUnmergedTree = true).assertIsDisplayed()
        }
        // The min and max rows should not be extra full-size charts.
        val minRail = composeRule.onNodeWithTag("today_summary_temp_min_rail", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val maxRail = composeRule.onNodeWithTag("today_summary_temp_max_rail", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("Min and max rails have compact height", (minRail.bottom - minRail.top).value <= 24f)
        assertTrue("Max remains below min", maxRail.top > minRail.bottom)

    }

    @Test
    fun today_summary_does_not_invent_missing_or_invalid_felt_temperature() {
        render(today = DayConfidence(TestFixtures.today, null, null, null, null), apparent = Double.NaN)
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_APPARENT, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun shows_solar_curve_with_api_sunrise_and_sunset() {
        val zone = ZoneId.of("Europe/Paris")
        val sunriseTime = TestFixtures.today.atTime(6, 42)
        val sunsetTime = TestFixtures.today.atTime(20, 18)
        val original = TestFixtures.forecast()
        val forecast = original.copy(
            seriesByModel = original.seriesByModel.mapValues { (_, series) ->
                series.copy(daily = series.daily.copy(
                    sunrise = listOf(sunriseTime.atZone(zone).toInstant()),
                    sunset = listOf(sunsetTime.atZone(zone).toInstant())
                ))
            }
        )
        render(
            today = DayConfidence(
                date = TestFixtures.today,
                tempMax = null,
                tempMin = null,
                precipitation = null,
                windMax = null
            ),
            forecast = forecast
        )
        val format = WeatherTimeFormat.clock(
            context.resources.configuration.locales[0], ClockFormatPreference.HOUR_24
        )
        composeRule.onNodeWithTag(TAG_DETAIL_SOLAR_CARD, useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText(sunriseTime.format(format), useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText(sunsetTime.format(format), useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun uv_graph_is_below_sun_times_within_the_solar_section() {
        render(
            today = DayConfidence(
                date = TestFixtures.today,
                tempMax = null,
                tempMin = null,
                precipitation = null,
                windMax = null
            ),
            forecast = TestFixtures.forecast(),
            uvIndex = 6.5
        )

        val solar = composeRule.onNodeWithTag(TAG_DETAIL_SOLAR_CARD, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val sunset = composeRule.onNodeWithTag(TAG_DETAIL_SOLAR_SUNSET_ICON, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val uv = composeRule.onNodeWithTag("uv_gauge", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue("Le graphique UV doit être sous les heures solaires", uv.top > sunset.bottom)
        assertTrue("Le graphique UV doit rester dans la section solaire", uv.bottom <= solar.bottom)
        composeRule.onAllNodesWithTag("uv_gauge", useUnmergedTree = true)
            .assertCountEquals(1)
        // Cloud layers introduce a divider before the solar section. None
        // must split the sunrise/sunset visual from the UV graph itself.
        val dividers = composeRule.onAllNodesWithTag(
            TAG_TODAY_SUMMARY_SECTION_DIVIDER, useUnmergedTree = true
        )
        dividers.fetchSemanticsNodes().indices.forEach { index ->
            val bounds = dividers[index].getUnclippedBoundsInRoot()
            assertTrue("A divider must not separate sunset from UV",
                bounds.bottom <= sunset.bottom || bounds.top >= uv.top)
        }
    }

    @Test
    fun solar_section_omits_uv_graph_when_uv_is_missing() {
        render(
            today = DayConfidence(
                date = TestFixtures.today,
                tempMax = null,
                tempMin = null,
                precipitation = null,
                windMax = null
            ),
            forecast = TestFixtures.forecast()
        )
        composeRule.onNodeWithTag(TAG_DETAIL_SOLAR_CARD, useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("uv_gauge", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun uv_graph_remains_visible_when_solar_forecast_is_missing() {
        render(
            today = DayConfidence(
                date = TestFixtures.today,
                tempMax = null,
                tempMin = null,
                precipitation = null,
                windMax = null
            ),
            uvIndex = 4.0
        )
        composeRule.onNodeWithTag(TAG_DETAIL_SOLAR_CARD, useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("uv_gauge", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun solar_sunrise_and_sunset_icons_align_with_curve_endpoints() {
        val zone = ZoneId.of("Europe/Paris")
        val original = TestFixtures.forecast()
        val forecast = original.copy(
            seriesByModel = original.seriesByModel.mapValues { (_, series) ->
                series.copy(daily = series.daily.copy(
                    sunrise = listOf(TestFixtures.today.atTime(6, 42).atZone(zone).toInstant()),
                    sunset = listOf(TestFixtures.today.atTime(20, 18).atZone(zone).toInstant())
                ))
            }
        )
        render(
            today = DayConfidence(
                date = TestFixtures.today,
                tempMax = null,
                tempMin = null,
                precipitation = null,
                windMax = null
            ),
            forecast = forecast
        )
        val curve = composeRule.onNodeWithTag(TAG_DETAIL_SOLAR_CURVE, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val sunrise = composeRule.onNodeWithTag(TAG_DETAIL_SOLAR_SUNRISE_ICON, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val sunset = composeRule.onNodeWithTag(TAG_DETAIL_SOLAR_SUNSET_ICON, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val sunriseCenter = (sunrise.left.value + sunrise.right.value) / 2f
        val sunsetCenter = (sunset.left.value + sunset.right.value) / 2f
        assertEquals(curve.left.value + 12f, sunriseCenter, 1.5f)
        assertEquals(curve.right.value - 12f, sunsetCenter, 1.5f)
    }

    @Test
    fun solar_uses_the_same_section_style_and_short_dividers_as_weather_metrics() {
        render(
            today = DayConfidence(
                date = TestFixtures.today,
                tempMax = ConfidenceScore(85, 21.0, 24.0, 22.5, 0.8, 5),
                tempMin = ConfidenceScore(78, 14.0, 17.0, 15.5, 1.0, 5),
                precipitation = PrecipitationConfidence.NoRain(100, 5, 0.0),
                windMax = ConfidenceScore(72, 12.0, 18.0, 15.0, 2.5, 5)
            ),
            forecast = TestFixtures.forecast()
        )

        composeRule.onNodeWithTag(TAG_DETAIL_SOLAR_CARD, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(
            context.getString(R.string.detail_solar_title), useUnmergedTree = true
        ).assertExists()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_TEMP_PANEL, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_PRECIP_PANEL, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_WIND_PANEL, useUnmergedTree = true).assertExists()
        // The added cloud section contributes a fourth divider before solar.
        composeRule.onAllNodesWithTag(
            TAG_TODAY_SUMMARY_SECTION_DIVIDER, useUnmergedTree = true
        ).assertCountEquals(4)
        val sectionBounds = composeRule.onNodeWithTag(
            TAG_DETAIL_SOLAR_CARD, useUnmergedTree = true
        ).getUnclippedBoundsInRoot()
        val dividerBounds = composeRule.onAllNodesWithTag(
            TAG_TODAY_SUMMARY_SECTION_DIVIDER, useUnmergedTree = true
        )[0].getUnclippedBoundsInRoot()
        // getUnclippedBoundsInRoot() renvoie un DpRect : calculer la largeur
        // avec right - left (la propriété width n'existe pas sur DpRect).
        val sectionWidth = (sectionBounds.right - sectionBounds.left).value
        val dividerWidth = (dividerBounds.right - dividerBounds.left).value
        assertTrue(dividerWidth < sectionWidth * 0.85f)
        assertTrue(dividerWidth > sectionWidth * 0.65f)
    }

    @Test
    fun displays_all_present_variables() {
        render(
            DayConfidence(
                date = TestFixtures.today,
                tempMax = ConfidenceScore(85, 21.0, 24.0, 22.5, 0.8, 5),
                tempMin = ConfidenceScore(78, 14.0, 17.0, 15.5, 1.0, 5),
                precipitation = PrecipitationConfidence.NoRain(100, 5, 0.0),
                windMax = ConfidenceScore(72, 12.0, 18.0, 15.0, 2.5, 5),
                windGustMax = ConfidenceScore(68, 28.0, 36.0, 32.0, 3.2, 5)
            )
        )

        // Les trois nouvelles tuiles restent présentes sans sacrifier les valeurs.
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_TEMP_PANEL, useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_PRECIP_PANEL, useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_WIND_PANEL, useUnmergedTree = true)
            .assertExists()

        composeRule.onNodeWithText(
            context.getString(R.string.models_analysed_many, 5),
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.metric_temperature),
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.today_summary_temp_min_short),
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.today_summary_temp_max_short),
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.metric_summary_range, "14.0° – 17.0°"),
            useUnmergedTree = true
        ).assertDoesNotExist()
        composeRule.onNodeWithText(
            context.getString(R.string.var_precipitation),
            useUnmergedTree = true
        ).assertExists()
        composeRule.onNodeWithText(
            context.getString(R.string.metric_detail_wind),
            useUnmergedTree = true
        ).assertExists()
        composeRule.onNodeWithText(
            context.getString(R.string.metric_detail_gusts),
            useUnmergedTree = true
        ).assertExists()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_GUST_CENTRAL, useUnmergedTree = true)
            .assertTextEquals("32 km/h")
            .assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_PRECIP_CENTRAL, useUnmergedTree = true)
            .assertTextEquals("0.0 mm")
            .assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_PRECIP_CONVERGENCE, useUnmergedTree = true)
            .assertDoesNotExist()
        // Chaque frise possède son propre libellé « Convergence ». On cible donc
        // le pourcentage de la métrique attendue plutôt qu'un texte global ambigu.
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_TEMP_MAX_CONVERGENCE, useUnmergedTree = true)
            .assertTextEquals("85%")
    }

    @Test
    fun dispersion_uses_raw_model_values_from_forecast() {
        val forecast = TestFixtures.forecast()
        render(
            today = DayConfidence(
                date = TestFixtures.today,
                tempMax = null,
                tempMin = ConfidenceScore(
                    percent = 90,
                    minValue = 10.0,
                    maxValue = 20.0,
                    meanValue = 15.8,
                    stdDev = 0.6,
                    modelCount = 3
                ),
                precipitation = null,
                windMax = null
            ),
            modelCount = 3,
            forecast = forecast
        )

        // Model extremes are hidden in the compact view and revealed on tapping
        // the rail, without changing the central score or adding a new network call.
        composeRule.onNodeWithText("15.0°", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("16.6°", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("today_summary_temp_min_rail", useUnmergedTree = true).performClick()
        composeRule.onNodeWithText(
            context.getString(R.string.metric_summary_range, "15.0° – 16.6°"),
            useUnmergedTree = true
        ).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.toast_dismiss), useUnmergedTree = true).performClick()
        composeRule.onNodeWithText(
            context.getString(R.string.metric_summary_range, "15.0° – 16.6°"),
            useUnmergedTree = true
        ).assertDoesNotExist()

    }

    @Test
    fun omits_absent_variables() {
        render(
            DayConfidence(
                date = TestFixtures.today,
                tempMax = ConfidenceScore(85, 21.0, 24.0, 22.5, 0.8, 3),
                tempMin = null,
                precipitation = null,
                windMax = null
            ),
            modelCount = 3
        )
        composeRule.onNodeWithText(
            context.getString(R.string.metric_temperature),
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.today_summary_temp_max_short),
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.today_summary_temp_min_short),
            useUnmergedTree = true
        ).assertDoesNotExist()
        composeRule.onNodeWithText(
            context.getString(R.string.var_precipitation),
            useUnmergedTree = true
        ).assertDoesNotExist()
        composeRule.onNodeWithText(
            context.getString(R.string.metric_detail_wind),
            useUnmergedTree = true
        ).assertDoesNotExist()
    }

    @Test
    fun rain_state_separates_probability_and_conditional_amount() {
        render(
            DayConfidence(
                date = TestFixtures.today,
                tempMax = null,
                tempMin = null,
                precipitation = PrecipitationConfidence.Rain(75, 5, 2.0, 6.0, 4.0),
                windMax = null
            )
        )
        composeRule.onNodeWithText(
            context.getString(R.string.metric_precip_probability_only, 100),
            substring = true,
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_PRECIP_CONVERGENCE, useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithText(
            context.getString(R.string.metric_precip_if_rain, "4.0 mm"),
            substring = true,
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.metric_summary_range, "2.0 mm – 6.0 mm"),
            useUnmergedTree = true
        ).assertDoesNotExist()
    }

    @Test
    fun divided_state_shows_model_split() {
        render(
            DayConfidence(
                date = TestFixtures.today,
                tempMax = null,
                tempMin = null,
                precipitation = PrecipitationConfidence.Divided(
                    percent = 20,
                    modelCount = 5,
                    modelsForRain = 3,
                    modelsAgainstRain = 2,
                    rainMinMm = 1.5,
                    rainMaxMm = 3.0,
                    rainMeanMm = 2.2
                ),
                windMax = null
            )
        )
        composeRule.onNodeWithText(
            context.getString(R.string.metric_precip_if_rain, "2.2 mm"),
            substring = true,
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.metric_precip_models_rain, 3, 5),
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.metric_precip_probability_only, 60),
            substring = true,
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_PRECIP_CONVERGENCE, useUnmergedTree = true)
            .assertDoesNotExist()
    }
    @Test
    fun dispersion_central_value_at_min_remains_prominent() {
        render(
            DayConfidence(
                date = TestFixtures.today,
                tempMax = null,
                tempMin = ConfidenceScore(
                    percent = 88,
                    minValue = 12.0,
                    maxValue = 18.0,
                    meanValue = 12.0,
                    stdDev = 1.2,
                    modelCount = 4
                ),
                precipitation = null,
                windMax = null
            ),
            modelCount = 4
        )

        // La valeur centrale est désormais portée par l'en-tête de la frise :
        // elle reste donc lisible même lorsqu'elle coïncide avec une borne.
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_TEMP_MIN_CENTRAL, useUnmergedTree = true)
            .assertTextEquals("12.0°")
            .assertIsDisplayed()
        composeRule.onNodeWithTag("today_summary_temp_min_rail", useUnmergedTree = true).performClick()
        // The bounds are presented together as a localized range in the details
        // dialog, not as individually tagged or standalone text nodes.
        composeRule.onNodeWithText("12.0° – 18.0°", substring = true, useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun dispersion_central_value_at_max_remains_prominent() {
        render(
            DayConfidence(
                date = TestFixtures.today,
                tempMax = ConfidenceScore(
                    percent = 88,
                    minValue = 20.0,
                    maxValue = 26.0,
                    meanValue = 26.0,
                    stdDev = 1.2,
                    modelCount = 4
                ),
                tempMin = null,
                precipitation = null,
                windMax = null
            ),
            modelCount = 4
        )

        // Même garantie lorsque le consensus coïncide avec la borne haute.
        composeRule.onNodeWithTag("today_summary_temp_max_rail", useUnmergedTree = true).performClick()
        composeRule.onNodeWithText("20.0° – 26.0°", substring = true, useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_TEMP_MAX_CENTRAL, useUnmergedTree = true)
            .assertTextEquals("26.0°")
            .assertIsDisplayed()
    }

    @Test
    fun compact_summary_keeps_separate_temperature_wind_and_gust_convergence() {
        render(DayConfidence(
            date = TestFixtures.today,
            tempMax = ConfidenceScore(91, 22.0, 25.0, 23.0, 1.1, 5),
            tempMin = ConfidenceScore(48, 9.0, 12.0, 10.0, 1.3, 5),
            precipitation = null,
            windMax = ConfidenceScore(63, 10.0, 18.0, 14.0, 2.1, 5),
            windGustMax = ConfidenceScore(75, 24.0, 30.0, 27.0, 2.2, 5)
        ))
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_TEMP_MAX_CONVERGENCE, useUnmergedTree = true)
            .assertTextEquals("91%").assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_TEMP_MIN_CONVERGENCE, useUnmergedTree = true)
            .assertTextEquals("48%").assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_WIND_CONVERGENCE, useUnmergedTree = true)
            .assertTextEquals("63%").assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_GUST_CONVERGENCE, useUnmergedTree = true)
            .assertTextEquals("75%").assertIsDisplayed()
    }

    @Test
    fun compact_temperature_keeps_a_readable_gap_before_convergence() {
        render(DayConfidence(
            date = TestFixtures.today,
            tempMax = ConfidenceScore(91, 22.0, 25.0, 23.0, 1.1, 5),
            tempMin = ConfidenceScore(48, 9.0, 12.0, 10.0, 1.3, 5),
            precipitation = null,
            windMax = null
        ))
        for ((valueTag, agreementTag) in listOf(
            TAG_TODAY_SUMMARY_TEMP_MIN_CENTRAL to TAG_TODAY_SUMMARY_TEMP_MIN_CONVERGENCE,
            TAG_TODAY_SUMMARY_TEMP_MAX_CENTRAL to TAG_TODAY_SUMMARY_TEMP_MAX_CONVERGENCE
        )) {
            val label = composeRule.onNodeWithTag(valueTag + "_label", useUnmergedTree = true)
                .assertIsDisplayed().getUnclippedBoundsInRoot()
            val value = composeRule.onNodeWithTag(valueTag, useUnmergedTree = true)
                .assertIsDisplayed().getUnclippedBoundsInRoot()
            val agreement = composeRule.onNodeWithTag(agreementTag, useUnmergedTree = true)
                .assertIsDisplayed().getUnclippedBoundsInRoot()
            // The user's updated layout intentionally places convergence between
            // the short label and the temperature (each separated by 12dp).
            assertTrue("Convergence must follow Min/Max without overlapping it",
                label.right <= agreement.left)
            assertTrue("Temperature must follow convergence without overlapping it",
                agreement.right <= value.left)
            val labelGap = (agreement.left - label.right).value
            val valueGap = (value.left - agreement.right).value
            assertTrue("Convergence should remain close to Min/Max", labelGap in 6f..20f)
            assertTrue("Convergence and temperature should have a readable gap", valueGap in 6f..20f)
            assertTrue("Min/Max, convergence and temperature must share a line",
                kotlin.math.abs((label.top.value + label.bottom.value) -
                    (value.top.value + value.bottom.value)) <= 16f &&
                    kotlin.math.abs((agreement.top.value + agreement.bottom.value) -
                    (value.top.value + value.bottom.value)) <= 16f)
        }
    }

    @Test
    fun temperature_rails_take_most_of_the_compact_row_width() {
        render(DayConfidence(
            date = TestFixtures.today,
            tempMax = ConfidenceScore(91, 20.0, 26.0, 23.0, 1.3, 5),
            tempMin = ConfidenceScore(84, 8.0, 13.0, 10.0, 1.1, 5),
            precipitation = null,
            windMax = null
        ))
        val panel = composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_TEMP_PANEL, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        for (extreme in listOf("min", "max")) {
            val rail = composeRule.onNodeWithTag("today_summary_temp_${extreme}_rail", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertTrue("Temperature rail should use more than half the panel width",
                (rail.right - rail.left).value >= (panel.right - panel.left).value * 0.55f)
        }
    }

    @Test
    fun wind_convergence_stays_near_its_label_and_rails_are_wide() {
        render(DayConfidence(
            date = TestFixtures.today,
            tempMax = null,
            tempMin = null,
            precipitation = null,
            windMax = ConfidenceScore(72, 12.0, 18.0, 15.0, 2.5, 5),
            windGustMax = ConfidenceScore(68, 28.0, 36.0, 32.0, 3.2, 5)
        ))
        val panel = composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_WIND_PANEL, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        for ((centralTag, convergenceTag, railTag) in listOf(
            Triple(TAG_TODAY_SUMMARY_WIND_CENTRAL, TAG_TODAY_SUMMARY_WIND_CONVERGENCE, "today_summary_wind_rail"),
            Triple(TAG_TODAY_SUMMARY_GUST_CENTRAL, TAG_TODAY_SUMMARY_GUST_CONVERGENCE, "today_summary_gust_rail")
        )) {
            val label = composeRule.onNodeWithTag(centralTag + "_label", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val convergence = composeRule.onNodeWithTag(convergenceTag, useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val rail = composeRule.onNodeWithTag(railTag, useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            if (kotlin.math.abs(label.top.value - convergence.top.value) <= 8f) {
                val gap = (convergence.left - label.right).value
                // FlowRow now has a 12dp gap; allow for rounding at device density.
                assertTrue("Wind convergence must be near its label", gap in 7f..20f)
            } else {
                assertTrue("Wrapped convergence must sit below wind/gust label", convergence.top >= label.bottom)
            }
            assertTrue("Wind and gust rails should have more width than the labels",
                (rail.right - rail.left).value >= (panel.right - panel.left).value * 0.58f)
        }
    }

    @Test
    fun temperature_detail_shows_a_visual_chart_and_its_colored_convergence() {
        render(DayConfidence(
            date = TestFixtures.today,
            tempMax = ConfidenceScore(91, 22.0, 25.0, 23.0, 1.1, 5),
            tempMin = null,
            precipitation = null,
            windMax = null
        ))
        composeRule.onNodeWithTag("today_summary_temp_max_rail", useUnmergedTree = true).performClick()
        composeRule.onNodeWithTag("summary_dispersion_dialog_preview", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("summary_dispersion_dialog_convergence", useUnmergedTree = true)
            .assertTextEquals("91%").assertIsDisplayed()
    }

    @Test
    fun rain_rail_opens_details_and_explains_dry_consensus_despite_wet_models() {
        render(DayConfidence(
            date = TestFixtures.today,
            tempMax = null,
            tempMin = null,
            precipitation = PrecipitationConfidence.Divided(
                percent = 70,
                modelCount = 8,
                modelsForRain = 5,
                modelsAgainstRain = 3,
                rainMinMm = 0.3,
                rainMaxMm = 0.5,
                rainMeanMm = 0.3,
                meta = PrecipitationConsensusMeta(
                    probabilityPercent = 45,
                    conditionalAmountMm = 0.3,
                    centralAmountMm = 0.0,
                    convergencePercent = 70,
                    amountConvergencePercent = 80,
                    familyCount = 6
                )
            ),
            windMax = null
        ))
        composeRule.onNodeWithTag("today_summary_precip_rail", useUnmergedTree = true)
            .assertHasClickAction().performClick()
        composeRule.onNodeWithTag("summary_dispersion_dialog_preview", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_how_title), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_rain_dry_with_rain), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_rain_rule), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_rain_step_risk), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_rain_step_scenario), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_rain_formula), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_chart_title), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag("summary_rain_consensus_probability", useUnmergedTree = true)
            .assertTextEquals("45%")
        composeRule.onNodeWithText("5 / 8", useUnmergedTree = true).assertExists()
    }

    @Test
    fun rain_details_preserve_probability_below_the_rounded_fifty_percent_threshold() {
        render(DayConfidence(date = TestFixtures.today, tempMax = null, tempMin = null,
            precipitation = PrecipitationConfidence.Divided(70, 8, 5, 3, 0.3, 0.5, 0.3,
                meta = PrecipitationConsensusMeta(probabilityPercent = 50, probabilityRaw = 0.49625,
                    conditionalAmountMm = 0.3, centralAmountMm = 0.0, convergencePercent = 70)),
            windMax = null))
        composeRule.onNodeWithTag("today_summary_precip_rail", useUnmergedTree = true).performClick()
        composeRule.onNodeWithTag("summary_rain_consensus_probability", useUnmergedTree = true)
            .assertTextEquals("<50%")
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_rain_dry_with_rain), useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun rain_details_show_each_native_model_probability_without_claiming_it_is_consensus() {
        render(
            today = DayConfidence(
                date = TestFixtures.today,
                tempMax = null,
                tempMin = null,
                precipitation = PrecipitationConfidence.NoRain(
                    percent = 70,
                    modelCount = 3,
                    maxAmountMm = 0.0,
                    meta = PrecipitationConsensusMeta(
                        probabilityPercent = 15,
                        centralAmountMm = 0.0,
                        familyCount = 3
                    )
                ),
                windMax = null
            ),
            forecast = TestFixtures.forecast()
        )
        composeRule.onNodeWithTag("today_summary_precip_rail", useUnmergedTree = true).performClick()
        // Fixture: three daily native probability estimates of 15%.
        composeRule.onAllNodesWithText(context.getString(R.string.metric_calc_model_probability, 15),
            useUnmergedTree = true).assertCountEquals(3)
    }

    @Test
    fun temperature_and_wind_dialogs_explain_how_consensus_is_built() {
        render(DayConfidence(
            date = TestFixtures.today,
            tempMax = ConfidenceScore(90, 20.0, 26.0, 23.0, 1.0, 5),
            tempMin = null,
            precipitation = null,
            windMax = ConfidenceScore(75, 10.0, 20.0, 15.0, 2.0, 5)
        ))
        composeRule.onNodeWithTag("today_summary_temp_max_rail", useUnmergedTree = true).performClick()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_temperature), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_temperature_formula), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_chart_title), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_models_title), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag("summary_dispersion_dialog_scroll", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_rain_method), useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_rain_rule), useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.toast_dismiss), useUnmergedTree = true)
            .performClick()
        composeRule.onNodeWithTag("today_summary_wind_rail", useUnmergedTree = true).performClick()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_wind), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_wind_formula), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_models_title), useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_rain_method), useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.metric_calc_rain_rule), useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun wind_and_gust_central_values_are_over_their_black_markers() {
        render(DayConfidence(
            date = TestFixtures.today,
            tempMax = null,
            tempMin = null,
            precipitation = null,
            windMax = ConfidenceScore(72, 12.0, 18.0, 15.0, 2.5, 5),
            windGustMax = ConfidenceScore(68, 28.0, 36.0, 32.0, 3.2, 5)
        ))
        val windCenter = composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_WIND_CENTRAL, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val gustCenter = composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_GUST_CENTRAL, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("Wind center is on the wind row", gustCenter.top > windCenter.bottom)
        val panel = composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_WIND_PANEL, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("Wind central value stays within the chart", windCenter.left >= panel.left)
        assertTrue("Gust central value stays within the chart", gustCenter.right <= panel.right)
    }

    @Test
    fun wind_and_gust_use_two_aligned_compact_rails_without_overlapping_values() {
        render(DayConfidence(
            date = TestFixtures.today,
            tempMax = null,
            tempMin = null,
            precipitation = null,
            windMax = ConfidenceScore(72, 12.0, 18.0, 15.0, 2.5, 5),
            windGustMax = ConfidenceScore(68, 28.0, 36.0, 32.0, 3.2, 5)
        ))
        val windRail = composeRule.onNodeWithTag("today_summary_wind_rail", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val gustRail = composeRule.onNodeWithTag("today_summary_gust_rail", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val windValue = composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_WIND_CENTRAL, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val gustValue = composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_GUST_CENTRAL, useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("Wind number is to the left of its band", windValue.right <= windRail.left)
        assertTrue("Gust number is to the left of its band", gustValue.right <= gustRail.left)
        assertTrue("Wind and gust bands align", kotlin.math.abs(windRail.left.value - gustRail.left.value) < 1f)
        assertTrue("Wind and gust numbers are on separate rows", windValue.bottom <= gustValue.top)
    }

    @Test
    fun gust_only_dispersion_uses_raw_gust_values_from_forecast() {
        val base = TestFixtures.forecast()
        val gustForecast = base.copy(
            seriesByModel = base.seriesByModel.entries.mapIndexed { modelIndex, (model, series) ->
                model to series.copy(
                    // A missing daily consensus is not a missing hourly peak.
                    // Remove both precipitation sources for this gust-only case.
                    hourly = series.hourly.copy(
                        precipitation = emptyList(),
                        precipitationProbability = emptyList()
                    ),
                    daily = series.daily.copy(
                        precipitationSum = emptyList(),
                        precipitationProbabilityMax = emptyList(),
                        windSpeedMax = emptyList(),
                        windGustsMax = series.daily.dates.indices.map { 30.0 + modelIndex * 2.0 }
                    )
                )
            }.toMap()
        )

        render(
            today = DayConfidence(
                date = TestFixtures.today,
                tempMax = null,
                tempMin = null,
                precipitation = null,
                windMax = null,
                windGustMax = ConfidenceScore(
                    percent = 82,
                    minValue = 30.0,
                    maxValue = 34.0,
                    meanValue = 32.0,
                    stdDev = 1.6,
                    modelCount = 3
                )
            ),
            modelCount = 3,
            forecast = gustForecast
        )

        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_WIND_PANEL, useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_TEMP_PANEL, useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_PRECIP_PANEL, useUnmergedTree = true)
            .assertDoesNotExist()

        composeRule.onNodeWithTag("today_summary_wind_rail", useUnmergedTree = true).performClick()
        composeRule.onNodeWithText(
            context.getString(R.string.metric_summary_range, "30 km/h – 34 km/h"),
            useUnmergedTree = true
        ).assertExists()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_WIND_CENTRAL, useUnmergedTree = true)
            .assertTextEquals("32 km/h")
            .assertIsDisplayed()
    }

    private fun renderPeakWithoutDailyPrecipitation(amountMm: Double?) {
        val date = TestFixtures.today
        val hourEnd = date.atStartOfDay(ZoneId.of("Europe/Paris")).toInstant().plusSeconds(3600)
        val base = TestFixtures.forecast()
        val forecast = base.copy(seriesByModel = base.seriesByModel.mapValues { (_, series) ->
            series.copy(
                hourly = HourlyForecast(
                    timestamps = listOf(hourEnd),
                    temperature2m = emptyList(),
                    precipitation = listOf(amountMm),
                    windSpeed10m = emptyList()
                ),
                daily = series.daily.copy(
                    precipitationSum = emptyList(),
                    precipitationProbabilityMax = emptyList()
                )
            )
        })
        render(
            today = DayConfidence(date = date, tempMax = null, tempMin = null,
                precipitation = null, windMax = null),
            modelCount = forecast.seriesByModel.size,
            forecast = forecast
        )
    }

    @Test
    fun hourly_peak_is_visible_without_daily_precipitation_consensus() {
        renderPeakWithoutDailyPrecipitation(12.5)
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_PRECIP_PANEL, useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag("daily_precipitation_peak", useUnmergedTree = true)
            .assertExists().assertHasClickAction()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_PRECIP_CENTRAL, useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun dry_hourly_peak_is_visible_without_daily_precipitation_consensus() {
        renderPeakWithoutDailyPrecipitation(0.0)
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_PRECIP_PANEL, useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag("daily_precipitation_peak", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_PRECIP_CENTRAL, useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun missing_hourly_precipitation_does_not_create_peak_panel() {
        renderPeakWithoutDailyPrecipitation(null)
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_PRECIP_PANEL, useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("daily_precipitation_peak", useUnmergedTree = true)
            .assertDoesNotExist()
    }

}
