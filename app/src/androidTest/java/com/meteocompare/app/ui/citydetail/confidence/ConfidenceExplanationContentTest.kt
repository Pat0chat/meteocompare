package com.meteocompare.app.ui.citydetail.confidence

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
        val rain = "convergence_precipitation"
        val temp = "convergence_var_TEMP_MAX"
        scrollToHeader(rain)
        composeRule.onNodeWithTag("${rain}_details").assertDoesNotExist()
        clickHeader(rain)
        composeRule.onNodeWithTag("${rain}_details").assertExists()
        scrollToHeader(temp)
        composeRule.onNodeWithTag("${temp}_details").assertDoesNotExist()
        clickHeader(temp)
        composeRule.onNodeWithTag("${temp}_details").assertExists()
        clickHeader(temp)
        composeRule.onNodeWithTag("${temp}_details").assertDoesNotExist()
        // Opening and closing temperature must not reset the precipitation card.
        scrollToHeader(rain)
        composeRule.onNodeWithTag("${rain}_details").assertExists()
        clickHeader(rain)
        composeRule.onNodeWithTag("${rain}_details").assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_CONFIDENCE_EXPLANATION_BACK).performClick()
        composeRule.runOnIdle { assertTrue(backed) }
    }

    private fun scrollToHeader(tag: String) {
        val toggle = "${tag}_toggle"
        // A lazy item can be taller than the viewport. Locate the header, then
        // scroll the header itself fully into view before injecting a touch.
        composeRule.onNodeWithTag("convergence_scroll").performScrollToNode(hasTestTag(toggle))
        val header = composeRule.onNodeWithTag(toggle)
            .performScrollTo().assertIsDisplayed().assertHasClickAction()
        val back = composeRule.onNodeWithTag(TAG_CONFIDENCE_EXPLANATION_BACK).getUnclippedBoundsInRoot()
        assertTrue("The header must not be hidden behind the top bar: $toggle",
            header.getUnclippedBoundsInRoot().top >= back.bottom)
    }

    private fun clickHeader(tag: String) {
        scrollToHeader(tag)
        composeRule.onNodeWithTag("${tag}_toggle").performClick()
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
