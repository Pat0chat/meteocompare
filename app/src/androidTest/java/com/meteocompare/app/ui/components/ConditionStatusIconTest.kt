package com.meteocompare.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.meteocompare.app.R
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.util.ConditionDecision
import com.meteocompare.app.domain.util.ConditionOrigin
import com.meteocompare.app.domain.util.ConditionReason
import com.meteocompare.app.domain.util.ConditionStatus
import com.meteocompare.app.domain.util.ConditionTimeWindow
import com.meteocompare.app.domain.util.ConditionWindowKind
import java.time.Instant
import java.time.ZoneId
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import org.junit.Rule
import org.junit.Test

/** Instrumented UI contract: run with :app:connectedDebugAndroidTest on an emulator. */
class ConditionStatusIconTest {
    @get:Rule val composeRule = createComposeRule()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun every_status_is_accessible_and_opens_its_explanation() {
        val statuses = listOf(
            ConditionStatus.RELIABLE to R.string.condition_status_reliable,
            ConditionStatus.ESTIMATED to R.string.condition_status_estimated,
            ConditionStatus.AMBIGUOUS to R.string.condition_status_ambiguous,
            ConditionStatus.INCOMPLETE to R.string.condition_status_incomplete,
            ConditionStatus.UNAVAILABLE to R.string.condition_status_unavailable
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
    fun partial_period_exposes_coverage_and_source() {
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
        composeRule.onNodeWithText(context.getString(R.string.condition_explanation_time_coverage, 63))
            .assertIsDisplayed()
        composeRule.onNodeWithTag("condition_coverage").assertExists()
        composeRule.onNodeWithText(context.getString(R.string.condition_explanation_reasons_title))
            .assertExists()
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
            .assertIsDisplayed()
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
        composeRule.onNodeWithText(context.getString(R.string.condition_origin_none)).assertExists()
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
        composeRule.onNodeWithText(context.getString(R.string.condition_status_estimated)).assertExists()
        composeRule.onNodeWithTag("condition_parent_agreement").assertExists()
        composeRule.onNodeWithTag("condition_agreement").assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.condition_exact_not_applicable)).assertExists()
    }

}
