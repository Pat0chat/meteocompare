package com.meteocompare.app.ui.citylist

import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.meteocompare.app.R
import com.meteocompare.app.core.units.LocalWeatherUnits
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.domain.model.ConfidenceScore
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.ForecastEngineContext
import com.meteocompare.app.domain.model.DayConfidence
import com.meteocompare.app.domain.model.PrecipitationConfidence
import com.meteocompare.app.domain.model.UnitSystem
import com.meteocompare.app.testutil.TestFixtures
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CityCardTest {
    @get:Rule val composeRule = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun render(
        state: ForecastState,
        onRetry: () -> Unit = {},
        unitSystem: State<UnitSystem> = mutableStateOf(UnitSystem.METRIC)
    ) {
        composeRule.setContent {
            CompositionLocalProvider(LocalWeatherUnits provides WeatherUnits(unitSystem.value)) {
                MeteoCompareTheme {
                    Surface {
                        CityCard(
                            state = CityCardState(TestFixtures.paris, state),
                            onClick = {}, onRemove = {}, onRetry = onRetry
                        )
                    }
                }
            }
        }
    }

    @Test
    fun startup_city_menu_is_toggleable_even_during_forecast_loading() {
        val selected = mutableStateOf(false)
        composeRule.setContent {
            MeteoCompareTheme {
                Surface {
                    CityCard(
                        state = CityCardState(TestFixtures.paris, ForecastState.Loading),
                        onClick = {}, onRemove = {}, onRetry = {},
                        startupCitySelected = selected.value,
                        onStartupCityToggle = { selected.value = !selected.value }
                    )
                }
            }
        }
        val more = context.getString(R.string.action_more_options)
        val menuItem = composeRule.onNodeWithTag("city_startup_default_${TestFixtures.paris.id}")
        composeRule.onNodeWithContentDescription(more).performClick()
        menuItem.assertIsNotSelected().performClick()
        composeRule.runOnIdle { assertTrue(selected.value) }
        composeRule.onNodeWithContentDescription(more).performClick()
        menuItem.assertIsSelected().performClick()
        composeRule.runOnIdle { assertTrue(!selected.value) }
    }

    @Test
    fun persistent_notification_menu_dispatches_independently_of_forecast_loading() {
        var calls = 0
        val selected = mutableStateOf(false)
        composeRule.setContent {
            MeteoCompareTheme {
                Surface {
                    CityCard(state = CityCardState(TestFixtures.paris, ForecastState.Loading),
                        onClick = {}, onRemove = {}, onRetry = {}, persistentEnabled = selected.value,
                        onPersistentToggle = { calls++; selected.value = !selected.value })
                }
            }
        }
        val tag = "city_persistent_weather_${TestFixtures.paris.id}"
        composeRule.onNodeWithContentDescription(context.getString(R.string.action_more_options)).performClick()
        composeRule.onNodeWithTag(tag).assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1, calls); assertTrue(selected.value) }
        composeRule.onNodeWithContentDescription(context.getString(R.string.action_more_options)).performClick()
        composeRule.onNodeWithTag(tag).performClick()
        composeRule.runOnIdle { assertEquals(2, calls); assertTrue(!selected.value) }
    }

    @Test
    fun export_menu_is_disabled_without_data_and_dispatches_for_loaded_snapshot() {
        var calls = 0
        val forecast = mutableStateOf<ForecastState>(ForecastState.Loading)
        composeRule.setContent {
            MeteoCompareTheme {
                Surface {
                    CityCard(
                        state = CityCardState(TestFixtures.paris, forecast.value),
                        onClick = {}, onRemove = {}, onRetry = {}, onExport = { calls++ }
                    )
                }
            }
        }
        val more = context.getString(R.string.action_more_options)
        val tag = "$TAG_CITY_EXPORT_MENU${TestFixtures.paris.id}"
        composeRule.onNodeWithContentDescription(more).performClick()
        composeRule.onNodeWithTag(tag).assertIsDisplayed().assertIsNotEnabled()
        composeRule.runOnIdle {
            assertEquals(0, calls)
            forecast.value = ForecastState.Loaded(
                today = DayConfidence(TestFixtures.today, null, null, null, null),
                currentTemp = 10.0, calculatedAt = TestFixtures.now,
                exportSnapshot = HomeForecastExportSnapshot(CityForecast(TestFixtures.paris, emptyMap()),
                    ForecastEngineContext.DEFAULT)
            )
        }
        composeRule.onNodeWithTag(tag).performClick()
        composeRule.runOnIdle { assertEquals(1, calls) }
    }

    @Test
    fun loading_card_displays_city_identity() {
        render(ForecastState.Loading)
        composeRule.onNodeWithText(TestFixtures.paris.name, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(TestFixtures.paris.country, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun expanded_card_integrates_only_hourly_sunshine_into_24h_mini_timeline() {
        render(ForecastState.Loaded(
            today = DayConfidence(TestFixtures.today, null, null, null, null),
            currentTemp = 20.0,
            hourlyStartInstant = TestFixtures.now,
            next24hTemps = List(24) { 20.0 },
            next24hSunshineHours = listOf(0.3, 0.0, null) + List(21) { 0.5 }
        ))
        composeRule.onNodeWithTag(TAG_MINI_FORECAST_STRIP, useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("${TAG_MINI_FORECAST_SUNSHINE_PREFIX}0", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(
            context.getString(R.string.sunshine_duration_minutes, "18"),
            useUnmergedTree = true
        ).assertExists()
        composeRule.onNodeWithTag("${TAG_MINI_FORECAST_SUNSHINE_PREFIX}2", useUnmergedTree = true).assertDoesNotExist()
        // No redundant separate forecast or daily sunshine totals on Home.
        composeRule.onNodeWithTag("home_sunshine_forecast", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText(
            context.getString(R.string.sunshine_duration_hours_minutes, "1", "12"),
            useUnmergedTree = true
        ).assertDoesNotExist()
    }

    @Test
    fun loaded_card_formats_temperature_and_dry_precipitation() {
        render(
            ForecastState.Loaded(
                DayConfidence(
                    date = TestFixtures.today,
                    tempMax = ConfidenceScore(85, 21.0, 24.0, 22.5, 0.8, 5),
                    tempMin = ConfidenceScore(78, 14.0, 17.0, 15.5, 1.0, 5),
                    precipitation = PrecipitationConfidence.NoRain(100, 5, 0.0),
                    windMax = null
                ),
                currentTemp = null
            )
        )
        composeRule.onNodeWithText("21–24", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.precip_dry),
            useUnmergedTree = true
        ).assertIsDisplayed()
    }

    @Test
    fun expanded_home_uses_comprehensive_convergence_ring() {
        val day = DayConfidence(
            date = TestFixtures.today,
            tempMax = ConfidenceScore(96, 21.0, 24.0, 22.5, 0.8, 5),
            tempMin = null, precipitation = null, windMax = null,
            windGustMax = ConfidenceScore(50, 30.0, 38.0, 34.0, 2.8, 5)
        )
        render(ForecastState.Loaded(today = day, currentTemp = 22.0))
        val ring = composeRule.onNodeWithTag("convergence_ring", useUnmergedTree = true)
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        val icon = composeRule.onNodeWithTag("summary_condition_icon", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val label = composeRule.onNodeWithTag("convergence_label", useUnmergedTree = true)
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(icon.top, ring.top)
        assertEquals(icon.bottom, ring.bottom)
        assertTrue(label.top >= ring.bottom)
        composeRule.onNodeWithText("73%", useUnmergedTree = true).assertExists()
    }

    @Test
    fun expanded_home_shows_dew_point_directly_below_max_temperature() {
        render(
            ForecastState.Loaded(
                today = DayConfidence(
                    date = TestFixtures.today,
                    tempMax = ConfidenceScore(85, 21.0, 24.0, 22.5, 0.8, 5),
                    tempMin = null,
                    precipitation = null,
                    windMax = null
                ),
                currentTemp = 22.0,
                currentDewPointC = 12.0
            )
        )
        // The compact label is localized, and the dew-point value is a
        // supporting value INSIDE the maximum-temperature cell.
        composeRule.onNodeWithText(
            context.getString(R.string.metric_dew_point_short),
            substring = true, useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithText("21–24", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun loaded_card_displays_gusts_with_wind_information() {
        render(
            ForecastState.Loaded(
                DayConfidence(
                    date = TestFixtures.today,
                    tempMax = null,
                    tempMin = null,
                    precipitation = null,
                    windMax = ConfidenceScore(80, 14.0, 18.0, 16.0, 1.5, 5),
                    windGustMax = ConfidenceScore(75, 30.0, 38.0, 34.0, 2.8, 5)
                ),
                currentTemp = null
            )
        )

        composeRule.onNodeWithText("14–18", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.metric_gust_supporting, "38"),
            useUnmergedTree = true
        ).assertIsDisplayed()
    }

    @Test
    fun loaded_card_formats_divided_precipitation() {
        val selection = mutableStateOf(UnitSystem.METRIC)
        render(
            ForecastState.Loaded(
                DayConfidence(
                    date = TestFixtures.today,
                    tempMax = ConfidenceScore(60, 20.0, 25.0, 22.0, 1.5, 5),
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
                ),
                currentTemp = null
            ),
            unitSystem = selection
        )
        fun assertPrecipitation(range: String, unit: String) {
            composeRule.onNodeWithText(range, useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithText(unit, useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithText(
                context.getString(R.string.metric_precip_models_short, 3, 5),
                useUnmergedTree = true
            ).assertIsDisplayed()
        }
        // Expected numbers are independent of the production converter; only the
        // decimal separator follows the locale used by the card.
        val metricRange = String.format(Locale.getDefault(), "%.1f–%.1f", 1.5, 3.0)
        val imperialRange = String.format(Locale.getDefault(), "%.2f–%.2f", 0.06, 0.12)
        assertPrecipitation(metricRange, "mm")
        composeRule.runOnIdle { selection.value = UnitSystem.IMPERIAL }
        assertPrecipitation(imperialRange, "in")
        composeRule.runOnIdle { selection.value = UnitSystem.METRIC }
        assertPrecipitation(metricRange, "mm")
    }

    @Test
    fun tight_temperature_spread_uses_single_rounded_value() {
        render(
            ForecastState.Loaded(
                DayConfidence(
                    date = TestFixtures.today,
                    tempMax = ConfidenceScore(95, 21.5, 22.5, 22.0, 0.3, 5),
                    tempMin = null,
                    precipitation = null,
                    windMax = null
                ),
                currentTemp = null
            )
        )
        composeRule.onNodeWithText("22", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun accessibilityDescriptionRefreshesWithForecastAndUnits() {
        val loaded = ForecastState.Loaded(
            today = DayConfidence(TestFixtures.today, null, null, null, null), currentTemp = 20.0
        )
        val forecast = mutableStateOf<ForecastState>(loaded)
        val units = mutableStateOf(WeatherUnits(UnitSystem.METRIC))
        composeRule.setContent {
            CompositionLocalProvider(LocalWeatherUnits provides units.value) {
                MeteoCompareTheme {
                    Surface {
                        CityCard(state = CityCardState(TestFixtures.paris, forecast.value),
                            onClick = {}, onRemove = {}, onRetry = {})
                    }
                }
            }
        }
        fun description(state: ForecastState, weatherUnits: WeatherUnits): String =
            com.meteocompare.app.ui.accessibility.A11yFormatter.cityCardDescription(
                context.resources, CityCardState(TestFixtures.paris, state), weatherUnits)
        composeRule.onNodeWithContentDescription(description(loaded, units.value), substring = true).assertExists()
        val updated = loaded.copy(currentTemp = 35.0)
        composeRule.runOnIdle { forecast.value = updated; units.value = WeatherUnits(UnitSystem.IMPERIAL) }
        composeRule.onNodeWithContentDescription(description(updated, units.value), substring = true).assertExists()
        val error = ForecastState.Error("New offline error")
        composeRule.runOnIdle { forecast.value = error }
        composeRule.onNodeWithContentDescription(description(error, units.value), substring = true).assertExists()
    }

    @Test
    fun error_state_shows_message_and_retry_callback() {
        var retried = false
        render(ForecastState.Error("Délai dépassé"), onRetry = { retried = true })
        composeRule.onNodeWithText("Délai dépassé", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.action_retry), useUnmergedTree = true).performClick()
        assertTrue(retried)
    }
    @Test
    fun marine_action_is_available_only_from_the_explicit_menu() {
        var requested = false
        val city = TestFixtures.paris.copy(marineEnabled = false)
        composeRule.setContent {
            MeteoCompareTheme {
                Surface {
                    CityCard(
                        state = CityCardState(city = city, forecast = ForecastState.Loading),
                        onClick = {},
                        onMarineAction = { requested = true },
                        onRemove = {},
                        onRetry = {}
                    )
                }
            }
        }

        // L'action ne part jamais depuis la card elle-même : l'utilisateur doit
        // ouvrir explicitement le menu puis choisir Mer / côte.
        assertTrue(!requested)
        composeRule.onNodeWithContentDescription(
            context.getString(R.string.action_more_options)
        ).performClick()
        composeRule.onNodeWithTag(
            "$TAG_CITY_MARINE_MENU${city.id}",
            useUnmergedTree = true
        ).assertIsDisplayed().performClick()

        assertTrue(requested)
    }

    @Test
    fun marine_enabled_city_displays_wave_icon_next_to_name() {
        val marineCity = TestFixtures.paris.copy(marineEnabled = true)
        composeRule.setContent {
            MeteoCompareTheme {
                Surface {
                    CityCard(
                        state = CityCardState(marineCity, ForecastState.Loading),
                        onClick = {}, onRemove = {}, onRetry = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("$TAG_CITY_MARINE_ENABLED${marineCity.id}", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun menu_radar_entry_forwards_city_action() {
        var opened = false
        composeRule.setContent {
            MeteoCompareTheme {
                Surface {
                    CityCard(
                        state = CityCardState(TestFixtures.paris, ForecastState.Loading),
                        onClick = {},
                        onRadarClick = { opened = true },
                        onRemove = {},
                        onRetry = {}
                    )
                }
            }
        }

        composeRule.onNodeWithContentDescription(
            context.getString(R.string.action_more_options)
        ).performClick()
        composeRule.onNodeWithTag(
            "$TAG_CITY_RADAR_MENU${TestFixtures.paris.id}",
            useUnmergedTree = true
        ).assertIsDisplayed().performClick()

        assertTrue(opened)
    }

    @Test
    fun menu_graphic_view_entry_forwards_city_action() {
        var opened = false
        composeRule.setContent {
            MeteoCompareTheme {
                Surface {
                    CityCard(
                        state = CityCardState(TestFixtures.paris, ForecastState.Loading),
                        onClick = {},
                        onGraphicViewClick = { opened = true },
                        onRemove = {},
                        onRetry = {}
                    )
                }
            }
        }

        composeRule.onNodeWithContentDescription(
            context.getString(R.string.action_more_options)
        ).performClick()
        composeRule.onNodeWithTag(
            "$TAG_CITY_MARINE_MENU_ICON${TestFixtures.paris.id}",
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithTag(
            "$TAG_CITY_REMOVE_MENU_ICON${TestFixtures.paris.id}",
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithTag(
            "$TAG_CITY_GRAPHIC_VIEW_MENU${TestFixtures.paris.id}",
            useUnmergedTree = true
        ).assertIsDisplayed().performClick()

        assertTrue(opened)
    }

}
