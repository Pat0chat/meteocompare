package com.meteocompare.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.meteocompare.app.R
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.util.ConditionAgreementDetails
import com.meteocompare.app.domain.util.PrecipitationEvidence
import com.meteocompare.app.domain.util.ConditionOrigin
import com.meteocompare.app.domain.util.ConditionReason
import com.meteocompare.app.domain.util.ConditionStatus
import com.meteocompare.app.domain.util.ConditionTimeWindow
import com.meteocompare.app.domain.util.ConditionWindowKind
import com.meteocompare.app.domain.util.SkySelectionReason
import java.time.Instant
import java.time.ZoneId
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Test

/** Instrumented UI contract: run with :app:connectedDebugAndroidTest on an emulator. */
class ConditionStatusIconTest {
    @get:Rule val composeRule = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun every_status_is_accessible_and_opens_its_explanation() {
        val statuses = listOf(
            ConditionStatus.RELIABLE to R.string.weather_clear,
            ConditionStatus.ESTIMATED to R.string.weather_clear,
            ConditionStatus.AMBIGUOUS to R.string.condition_explanation_no_condition,
            ConditionStatus.INCOMPLETE to R.string.weather_clear,
            ConditionStatus.UNAVAILABLE to R.string.condition_forecast_unavailable
        )
        composeRule.setContent {
            MeteoCompareTheme {
                Column {
                    statuses.forEach { (status, _) ->
                        val condition = if (status == ConditionStatus.UNAVAILABLE || status == ConditionStatus.AMBIGUOUS)
                            null else WeatherCondition.CLEAR
                        ConditionStatusIcon(
                            condition = condition,
                            decision = ConditionDecision(
                                condition = condition, status = status,
                                origin = if (status == ConditionStatus.UNAVAILABLE)
                                    ConditionOrigin.NONE else ConditionOrigin.HOURLY_WMO,
                                coverage = if (status == ConditionStatus.UNAVAILABLE) 0.0 else 0.75,
                                alternatives = if (status == ConditionStatus.AMBIGUOUS)
                                    listOf(WeatherCondition.CLEAR, WeatherCondition.RAIN) else emptyList(),
                                reasons = if (status == ConditionStatus.INCOMPLETE)
                                    setOf(ConditionReason.PARTIAL_PERIOD) else emptySet()
                            ),
                            modifier = Modifier.testTag("condition_icon_$status")
                        )
                    }
                }
            }
        }
        statuses.forEach { (status, title) ->
            composeRule.onNodeWithTag("condition_icon_$status")
                .assertIsDisplayed().performClick()
            composeRule.onNodeWithTag("condition_explanation_dialog").assertIsDisplayed()
            composeRule.onNodeWithText(context.getString(title), substring = true, useUnmergedTree = true)
                .assertIsDisplayed()
            composeRule.onNodeWithText(context.getString(R.string.condition_explanation_close))
                .performClick()
        }
    }

    @Test
    fun partial_period_explains_missing_data_without_technical_metrics() {
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionStatusIcon(
                    WeatherCondition.RAIN,
                    ConditionDecision(WeatherCondition.RAIN, ConditionStatus.INCOMPLETE,
                        ConditionOrigin.HOURLY_DOMINANT, coverage = .625,
                        reasons = setOf(ConditionReason.PARTIAL_PERIOD)),
                    modifier = Modifier.testTag("condition_icon_INCOMPLETE")
                )
            }
        }
        composeRule.onNodeWithTag("condition_icon_INCOMPLETE").performClick()
        composeRule.onNodeWithText(context.getString(R.string.public_partial_explanation)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("condition_coverage").assertDoesNotExist()
        composeRule.onNodeWithTag("condition_agreement").assertDoesNotExist()
    }

    @Test
    fun ambiguity_exposes_real_alternative_conditions() {
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionStatusIcon(null, ConditionDecision(null, ConditionStatus.AMBIGUOUS,
                    ConditionOrigin.MODEL_CONSENSUS, alternatives = listOf(
                        WeatherCondition.CLEAR, WeatherCondition.RAIN)),
                    modifier = Modifier.testTag("condition_icon_AMBIGUOUS")
                )
            }
        }
        composeRule.onNodeWithTag("condition_alternative_primary", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag("condition_alternative_secondary", useUnmergedTree = true)
            .assertExists()
        composeRule.onNodeWithTag("condition_icon_AMBIGUOUS").performClick()
        composeRule.onNodeWithText(context.getString(R.string.condition_explanation_alternatives_title))
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(
            com.meteocompare.app.core.locale.weatherConditionLabelRes(WeatherCondition.CLEAR)
        )).assertExists()
        composeRule.onNodeWithText(context.getString(
            com.meteocompare.app.core.locale.weatherConditionLabelRes(WeatherCondition.RAIN)
        )).assertExists()
    }

    @Test
    fun dialog_header_close_works_with_scrollable_diagnostics() {
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionStatusIcon(
                    WeatherCondition.RAIN,
                    ConditionDecision(
                        WeatherCondition.RAIN,
                        ConditionStatus.INCOMPLETE,
                        ConditionOrigin.HOURLY_DOMINANT,
                        coverage = 0.625,
                        agreement = 0.58,
                        reasons = ConditionReason.entries.toSet(),
                        notablePhenomenon = WeatherCondition.THUNDERSTORM
                    ),
                    modifier = Modifier.testTag("condition_icon_INCOMPLETE")
                )
            }
        }
        composeRule.onNodeWithTag("condition_icon_INCOMPLETE").performClick()
        composeRule.onNodeWithTag("condition_explanation_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("condition_dialog_close").performClick()
        composeRule.onNodeWithTag("condition_explanation_dialog").assertDoesNotExist()
    }

    @Test
    fun unavailable_explanation_does_not_show_fake_coverage() {
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionStatusIcon(
                    null,
                    ConditionDecision(null, ConditionStatus.UNAVAILABLE, ConditionOrigin.NONE),
                    modifier = Modifier.testTag("condition_icon_UNAVAILABLE")
                )
            }
        }
        composeRule.onNodeWithTag("condition_icon_UNAVAILABLE").performClick()
        composeRule.onNodeWithText(context.getString(R.string.condition_forecast_unavailable))
            .assertExists()
        composeRule.onNodeWithTag("condition_coverage").assertDoesNotExist()
    }


    @Test
    fun missing_condition_without_decision_is_explained_as_unavailable() {
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionStatusIcon(condition = null, decision = null,
                    modifier = Modifier.testTag("condition_icon_UNAVAILABLE"))
            }
        }
        composeRule.onNodeWithTag("condition_icon_UNAVAILABLE").assertIsDisplayed().performClick()
        composeRule.onNodeWithText(context.getString(R.string.condition_status_unavailable_desc))
            .assertIsDisplayed()
        composeRule.onNodeWithTag("condition_coverage").assertDoesNotExist()
    }

    @Test
    fun hourly_condition_dialog_shows_city_local_time_window() {
        val paris = ZoneId.of("Europe/Paris")
        val start = Instant.parse("2026-11-13T14:00:00Z")
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionStatusIcon(
                    WeatherCondition.CLEAR,
                    ConditionDecision(WeatherCondition.CLEAR, ConditionStatus.RELIABLE,
                        ConditionOrigin.HOURLY_WMO, coverage = 1.0,
                        timeWindow = ConditionTimeWindow(
                            start, start.plusSeconds(3600), paris, ConditionWindowKind.HOURLY
                        )),
                    modifier = Modifier.testTag("condition_icon_RELIABLE")
                )
            }
        }
        composeRule.onNodeWithTag("condition_icon_RELIABLE").performClick()
        composeRule.onNodeWithTag("condition_time_window").assertExists()
        composeRule.onNodeWithTag("condition_time_window_value", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun preceding_hour_precipitation_is_explained_in_the_dialog() {
        val h = Instant.parse("2026-11-13T14:00:00Z")
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionStatusIcon(
                    WeatherCondition.RAIN,
                    ConditionDecision(WeatherCondition.RAIN, ConditionStatus.ESTIMATED,
                        ConditionOrigin.SAME_MODEL_VARIABLES, coverage = 1.0,
                        reasons = setOf(ConditionReason.PRECEDING_HOUR_PRECIPITATION),
                        timeWindow = ConditionTimeWindow(
                            h.minusSeconds(3600), h, ZoneId.of("Europe/Paris"),
                            ConditionWindowKind.HOURLY_PRECEDING
                        )),
                    modifier = Modifier.testTag("condition_icon_ESTIMATED")
                )
            }
        }
        composeRule.onNodeWithTag("condition_icon_ESTIMATED").performClick()
        composeRule.onNodeWithTag("condition_time_window_value", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.condition_explanation_window_hourly_precip_note),
            useUnmergedTree = true
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("condition_time_window_precipitation").assertDoesNotExist()
    }

    @Test
    fun mixed_hourly_consensus_shows_precipitation_window_separately() {
        val h = Instant.parse("2026-11-13T14:00:00Z")
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionStatusIcon(
                    WeatherCondition.RAIN,
                    ConditionDecision(WeatherCondition.RAIN, ConditionStatus.ESTIMATED,
                        ConditionOrigin.MODEL_CONSENSUS, coverage = 1.0,
                        timeWindow = ConditionTimeWindow(
                            h, h.plusSeconds(3600), ZoneId.of("Europe/Paris"),
                            ConditionWindowKind.HOURLY_MIXED
                        )),
                    modifier = Modifier.testTag("condition_icon_ESTIMATED")
                )
            }
        }
        composeRule.onNodeWithTag("condition_icon_ESTIMATED").performClick()
        composeRule.onNodeWithTag("condition_time_window_value", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("condition_time_window_precipitation", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.condition_explanation_window_hourly_mixed_note),
            useUnmergedTree = true
        ).assertIsDisplayed()
    }

    @Test
    fun unknown_time_window_is_not_fabricated() {
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionStatusIcon(null, ConditionDecision(null, ConditionStatus.UNAVAILABLE, ConditionOrigin.NONE),
                    modifier = Modifier.testTag("condition_icon_UNAVAILABLE")
                )
            }
        }
        composeRule.onNodeWithTag("condition_icon_UNAVAILABLE").performClick()
        composeRule.onNodeWithTag("condition_time_window").assertDoesNotExist()
        composeRule.onNodeWithTag("condition_weather_values").assertDoesNotExist()
        composeRule.onNodeWithTag("condition_calculation_panel").assertDoesNotExist()
    }

    @Test
    fun generic_liquid_uses_public_label_and_broad_agreement_without_fake_exact_vote() {
        val d = ConditionDecision(WeatherCondition.LIQUID_PRECIPITATION_UNCERTAIN,
            ConditionStatus.ESTIMATED, ConditionOrigin.MODEL_CONSENSUS, coverage = 1.0,
            agreement = null, alternatives = listOf(WeatherCondition.RAIN_SHOWERS, WeatherCondition.DRIZZLE),
            reasons = setOf(ConditionReason.PRECIPITATION_TYPE_DISAGREEMENT),
            agreementDetails = com.meteocompare.app.domain.util.ConditionAgreementDetails(
                occurrenceAgreement = 1.0, skyAgreement = 1.0, phaseAgreement = 0.375,
                nativeSupport = null, uncertainShare = 0.0, traceShare = 0.0,
                measurableShare = 1.0, amountCoverage = 1.0, wetShare = 1.0, dryShare = 0.0,
                skyCoverage = 1.0, occurrenceCorroborated = true, parentConditionAgreement = 0.75))
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionStatusIcon(d.condition, d, modifier = Modifier.testTag("generic_liquid_icon"))
            }
        }
        composeRule.onNodeWithTag("generic_liquid_icon")
            .assertContentDescriptionContains(context.getString(R.string.weather_rain), substring = true)
            .assertContentDescriptionContains(context.getString(R.string.condition_wet_agreement_short), substring = true)
            .performClick()
        composeRule.onNodeWithTag("condition_explanation_dialog").assertExists()
        composeRule.onNodeWithText(context.getString(R.string.public_type_explanation)).assertExists()
        composeRule.onNodeWithTag("condition_parent_agreement").assertDoesNotExist()
        composeRule.onNodeWithTag("condition_agreement").assertDoesNotExist()
        composeRule.onNodeWithTag("condition_coverage").assertDoesNotExist()
    }


    private fun possibleRainDecision(): ConditionDecision {
        val start = Instant.parse("2026-12-08T14:00:00Z")
        return ConditionDecision(
            null, ConditionStatus.AMBIGUOUS, ConditionOrigin.MODEL_CONSENSUS, coverage = 1.0,
            alternatives = listOf(WeatherCondition.OVERCAST, WeatherCondition.RAIN),
            precipitationEvidence = PrecipitationEvidence.UNCERTAIN, skyCondition = WeatherCondition.OVERCAST,
            timeWindow = ConditionTimeWindow(start, start.plusSeconds(3600), ZoneId.of("Asia/Kuala_Lumpur"), ConditionWindowKind.HOURLY),
            precipitationProbabilityRaw = 0.46, centralPrecipitationMm = 0.0,
            agreementDetails = ConditionAgreementDetails(null, 1.0, 1.0, null, 0.0, 0.0, 0.5, 1.0, 0.5, 0.5, 1.0, zeroShare = 0.5)
        )
    }

    @Test
    fun secondary_weather_has_a_distinct_readable_badge_and_accessible_label() {
        val d = possibleRainDecision()
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionStatusIcon(null, d, size = 48.dp, modifier = Modifier.testTag("combined_condition"))
            }
        }
        val primary = composeRule.onNodeWithTag("condition_dominant_icon", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val secondary = composeRule.onNodeWithTag("condition_secondary_badge", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(primary.right - primary.left > secondary.right - secondary.left)
        assertTrue(secondary.right - secondary.left >= 28.dp)
        assertTrue(secondary.left > primary.left && secondary.top > primary.top)
        composeRule.onNodeWithTag("combined_condition")
            .assertContentDescriptionContains(context.getString(R.string.condition_secondary_possible,
                context.getString(R.string.weather_rain)), substring = true)
            .performClick()
        composeRule.onNodeWithTag("condition_headline_panel").assertExists()
        composeRule.onNodeWithTag("condition_public_explanation_panel").assertExists()
        composeRule.onNodeWithTag("condition_weather_values").assertExists()
        composeRule.onNodeWithTag("condition_precip_probability_value", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("condition_precip_amount_value", useUnmergedTree = true).assertExists()
    }

    @Test
    fun no_amount_tile_is_created_for_missing_quantity() {
        val d = possibleRainDecision().copy(centralPrecipitationMm = null)
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionExplanationDialog(null, d, isNight = false, onDismiss = {})
            }
        }
        composeRule.onNodeWithTag("condition_precip_probability_value", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("condition_precip_amount_value", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun explanation_shows_amount_categories_separately_from_probability() {
        val d = possibleRainDecision().copy(precipitationProbabilityRaw = 0.70, centralPrecipitationMm = 0.75)
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionExplanationDialog(null, d, isNight = true, onDismiss = {})
            }
        }
        composeRule.onNodeWithTag("condition_precip_probability_value", useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.condition_calculation_probable_reason))
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.condition_calculation_votes_title))
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.condition_calculation_zero)).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.condition_calculation_trace)).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.condition_calculation_measurable)).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.condition_calculation_amount_note))
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.condition_calculation_unresolved)).assertDoesNotExist()
    }

    @Test
    fun dry_sky_explains_the_selected_category_without_a_second_headline() {
        val d = possibleRainDecision().copy(condition = WeatherCondition.MAINLY_CLEAR,
            status = ConditionStatus.ESTIMATED, precipitationEvidence = PrecipitationEvidence.DRY,
            skyCondition = WeatherCondition.CLEAR, centralCloudPercent = 21.9,
            alternatives = listOf(WeatherCondition.CLEAR, WeatherCondition.OVERCAST),
            agreementDetails = ConditionAgreementDetails(1.0, 0.5, null, 0.375, 0.0, 0.0, 0.0, 1.0, 0.0, 1.0, 1.0, zeroShare = 1.0),
            precipitationProbabilityRaw = 0.0, centralPrecipitationMm = 0.0,
            skyVoteShares = mapOf(WeatherCondition.CLEAR to 0.5, WeatherCondition.MAINLY_CLEAR to 0.375, WeatherCondition.OVERCAST to 0.125),
            skySelectionReason = SkySelectionReason.CLOUD_DEPARTURE)
        composeRule.setContent { MeteoCompareTheme { ConditionExplanationDialog(d.condition, d, false, {}) } }
        composeRule.onNodeWithTag("condition_sky_illustration").assertExists()
        composeRule.onNodeWithText(context.getString(R.string.condition_calculation_sky_departure)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("condition_amount_illustration").assertDoesNotExist()
        composeRule.onNodeWithTag("condition_occurrence_illustration").assertDoesNotExist()
    }

    @Test
    fun single_model_source_is_explained_without_fabricated_vote_chart() {
        val d = ConditionDecision(WeatherCondition.CLEAR, ConditionStatus.RELIABLE,
            ConditionOrigin.HOURLY_WMO, coverage = 1.0)
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionExplanationDialog(d.condition, d, isNight = false, onDismiss = {})
            }
        }
        composeRule.onNodeWithText(context.getString(R.string.condition_calculation_native))
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("condition_occurrence_illustration").assertDoesNotExist()
    }

    @Test
    fun scrollable_dialog_keeps_last_content_clear_of_fixed_footer() {
        composeRule.setContent {
            MeteoCompareTheme {
                ConditionInfoDialog("Forecast", "long_condition_dialog", onDismiss = {}) {
                    repeat(30) { index ->
                        Text("Forecast explanation $index", modifier = Modifier.testTag("long_condition_row_$index"))
                    }
                }
            }
        }
        val viewport = composeRule.onNodeWithTag("condition_dialog_scroll_content", useUnmergedTree = true)
        val footer = composeRule.onNodeWithTag("condition_dialog_footer", useUnmergedTree = true)
        val close = composeRule.onNodeWithTag("condition_dialog_footer_close", useUnmergedTree = true)
        close.assertIsDisplayed()
        assertTrue(footer.getUnclippedBoundsInRoot().top - viewport.getUnclippedBoundsInRoot().bottom >= 12.dp)
        val last = composeRule.onNodeWithTag("long_condition_row_29", useUnmergedTree = true)
        last.performScrollTo().assertIsDisplayed()
        assertTrue(footer.getUnclippedBoundsInRoot().top - last.getUnclippedBoundsInRoot().bottom >= 12.dp)
        close.assertIsDisplayed()
    }

}
