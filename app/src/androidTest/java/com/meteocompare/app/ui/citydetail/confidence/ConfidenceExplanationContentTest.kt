package com.meteocompare.app.ui.citydetail.confidence

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.meteocompare.app.domain.usecase.ConfidenceCalculator
import com.meteocompare.app.domain.usecase.EqualWeighting
import com.meteocompare.app.testutil.TestFixtures
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ConfidenceExplanationContentTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun loaded_explanation_displays_city_variables_and_back_action() {
        val forecast = TestFixtures.forecast()
        val calculator = ConfidenceCalculator(EqualWeighting())
        val day = calculator.dayConfidence(forecast, TestFixtures.today)
        val models = forecast.availableModels
        val breakdowns = listOf(
            VariableBreakdown(
                VariableKind.TEMP_MAX,
                models.mapIndexed { index, model -> ModelValue(model, 24.0 + index) }
            ),
            VariableBreakdown(
                VariableKind.PRECIPITATION,
                models.mapIndexed { index, model -> ModelValue(model, index.toDouble()) }
            )
        )
        var backed = false

        composeRule.setContent {
            MeteoCompareTheme {
                ConfidenceExplanationContent(
                    state = ConfidenceExplanationUiState.Loaded(
                        city = TestFixtures.paris,
                        date = TestFixtures.today,
                        dayConfidence = day,
                        variableBreakdowns = breakdowns,
                        contributingModels = models
                    ),
                    onBack = { backed = true }
                )
            }
        }

        composeRule.onNodeWithTag(TAG_CONFIDENCE_EXPLANATION_ROOT).assertIsDisplayed()
        // The header now renders the city name and each geographical detail
        // in separate Text nodes, rather than using City.shortLabel.
        composeRule.onNodeWithText(TestFixtures.paris.name).assertIsDisplayed()
        TestFixtures.paris.locationDetails.forEach { detail ->
            composeRule.onNodeWithText(detail).assertIsDisplayed()
        }
        composeRule.onNodeWithTag("convergence_scroll").performScrollToNode(hasTestTag("convergence_dimensions"))
        composeRule.onNodeWithTag("convergence_dimensions").assertIsDisplayed()
        composeRule.onNodeWithTag("convergence_scroll").performScrollToNode(hasTestTag("convergence_precipitation"))
        composeRule.onNodeWithTag("convergence_precipitation").assertIsDisplayed()
        val rain = "convergence_precipitation"
        val temp = "convergence_var_TEMP_MAX"
        composeRule.onNodeWithTag("${rain}_details").assertDoesNotExist()
        composeRule.onNodeWithTag("${rain}_toggle").performClick()
        composeRule.onNodeWithTag("${rain}_details").assertExists()
        composeRule.onNodeWithTag("convergence_scroll").performScrollToNode(hasTestTag("${temp}_toggle"))
        composeRule.onNodeWithTag("${temp}_details").assertDoesNotExist()
        composeRule.onNodeWithTag("${temp}_toggle").performClick()
        composeRule.onNodeWithTag("${temp}_details").assertExists()
        composeRule.onNodeWithTag("${temp}_toggle").performClick()
        composeRule.onNodeWithTag("${temp}_details").assertDoesNotExist()
        // Opening and closing temperature must not reset the precipitation card.
        composeRule.onNodeWithTag("convergence_scroll").performScrollToNode(hasTestTag("${rain}_toggle"))
        composeRule.onNodeWithTag("${rain}_details").assertExists()
        composeRule.onNodeWithTag("${rain}_toggle").performClick()
        composeRule.onNodeWithTag("${rain}_details").assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_CONFIDENCE_EXPLANATION_BACK).performClick()
        assertTrue(backed)
    }

    @Test
    fun error_state_stays_inside_the_screen_scaffold() {
        composeRule.setContent {
            MeteoCompareTheme {
                ConfidenceExplanationContent(
                    state = ConfidenceExplanationUiState.Error("Date invalide"),
                    onBack = {}
                )
            }
        }
        composeRule.onNodeWithTag(TAG_CONFIDENCE_EXPLANATION_ROOT).assertIsDisplayed()
        composeRule.onNodeWithText("Date invalide").assertIsDisplayed()
    }
}
