package com.meteocompare.app.ui.citydetail

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertTextEquals
import com.meteocompare.app.R
import androidx.test.platform.app.InstrumentationRegistry
import com.meteocompare.app.domain.model.WeatherCondition
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.usecase.SunshineCloudContext
import com.meteocompare.app.domain.usecase.ForecastConsensus
import com.meteocompare.app.domain.usecase.SunshineEstimate
import com.meteocompare.app.domain.usecase.SunshineSource
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import java.time.Instant
import org.junit.Rule
import org.junit.Test

class SunshineDetailsTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun flaggedReadingPreservesValueAndOpensFamilyDetails() {
        val estimate = SunshineEstimate(0.9567770833333333, setOf(SunshineSource.MODEL_DURATION),
            lowerHours = 0.0, upperHours = 1.0, familyMinHours = 0.0, familyMaxHours = 1.0,
            dispersionFamilyCount = 2, familyHours = mapOf(ForecastConsensus.Group.MF_ARPEGE to 0.0,
                ForecastConsensus.Group.UKMO_GLOBAL to 1.0),
            modelCloudContext = mapOf(WeatherModel.ARPEGE_WORLD to SunshineCloudContext(91, null, 0, 80)))
        val point = SimplifiedTimelinePoint(instant = Instant.parse("2026-12-12T09:00:00Z"),
            cloudCoverPercent = 91, condition = WeatherCondition.OVERCAST,
            estimatedSunHours = estimate.hours, sunshineEstimate = estimate)
        composeRule.setContent {
            MeteoCompareTheme {
                SunshineDetailsTrigger(point, "57 min") { modifier, text, _ -> Text(text, modifier) }
            }
        }
        composeRule.onNodeWithText("57 min ⓘ").assertExists()
        composeRule.onNodeWithTag("sunshine_details_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("timeline_sunshine_details").performClick()
        composeRule.onNodeWithTag("sunshine_details_dialog").assertExists()
        composeRule.onNodeWithTag("sunshine_estimate_meter").assertExists()
        composeRule.onNodeWithTag("sunshine_evidence_chart").assertExists()
        composeRule.onNodeWithTag("sunshine_coverage_meter").assertExists()
        composeRule.onNodeWithTag("sunshine_family_range").assertExists()
        composeRule.onNodeWithText("MF ARPEGE").assertExists()
        composeRule.onNodeWithText("UKMO GLOBAL").assertExists()
        composeRule.onNodeWithTag("sunshine_cloud_ARPEGE_WORLD").performScrollTo().assertExists()
        composeRule.onNodeWithTag("sunshine_cloud_value_2").assertTextEquals("0%")
        composeRule.onNodeWithTag("sunshine_cloud_value_3").assertTextEquals("—")
        composeRule.onNodeWithTag("sunshine_methods_body").assertDoesNotExist()
        composeRule.onNodeWithTag("sunshine_methods_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("sunshine_methods_body").performScrollTo().assertExists()
        composeRule.onNodeWithTag("sunshine_methods_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("sunshine_methods_body").assertDoesNotExist()
    }

    @Test fun standaloneDailyPillOpensSharedDialogWithoutSolarWindow() {
        val estimate = SunshineEstimate(0.0, setOf(SunshineSource.MODEL_DURATION))
        composeRule.setContent {
            MeteoCompareTheme {
                EstimatedSunshineSolarPill("0 h", MaterialTheme.colorScheme.primary, estimate)
            }
        }
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_SUNSHINE).performClick()
        composeRule.onNodeWithTag("sunshine_details_dialog").assertExists()
        composeRule.onNodeWithTag("sunshine_estimate_meter").assertExists()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.condition_explanation_close)).performClick()
        composeRule.onNodeWithTag("sunshine_details_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag(TAG_TODAY_SUMMARY_SUNSHINE).assertExists()
    }

}
