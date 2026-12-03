package com.meteocompare.app.ui.citydetail

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.meteocompare.app.R
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.domain.model.UnitSystem
import com.meteocompare.app.domain.util.*
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ClimateAdaptationRenderTest {
    @get:Rule val composeRule = createComposeRule()
    private fun text(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test fun thermal_delta_uses_fahrenheit_difference_not_absolute_conversion() {
        composeRule.setContent { MeteoCompareTheme {
            ThermalAnomalyGraphic(DailyThermalAnomalies(ThermalAnomaly(35.0, 30.0, 3), null), WeatherUnits(UnitSystem.IMPERIAL))
        } }
        composeRule.onNodeWithTag("local_thermal_anomaly").assertExists().performClick()
        composeRule.onNodeWithTag("thermal_detail_graph", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithText(text(R.string.local_thermal_much_warmer), substring = true).assertExists()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val expected = WeatherUnits(UnitSystem.IMPERIAL).signedDelta(5.0, WeatherUnit.TEMPERATURE, 1, context.resources.configuration.locales[0])
        assertTrue(composeRule.onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun missing_reference_and_cape_are_explicit_without_false_all_clear() {
        composeRule.setContent { MeteoCompareTheme {
            androidx.compose.foundation.layout.Column {
                AdaptationCaption(text(R.string.local_thermal_unavailable))
                ConvectivePotentialSummary(DailyConvectivePotential(null, null), ZoneId.of("Asia/Manila"), WeatherUnits())
            }
        } }
        composeRule.onNodeWithText(text(R.string.local_thermal_unavailable)).assertExists()
        composeRule.onNodeWithText(text(R.string.convective_cape_unavailable)).assertExists()
        composeRule.onNodeWithText(text(R.string.convective_signal_none)).assertDoesNotExist()
    }

    @Test fun thunderstorm_code_without_cape_is_rendered() {
        val signal = ConvectiveHour(Instant.parse("2026-07-23T06:00:00Z"), null, null, null, 0, 0, 0, 1, 2, 3)
        composeRule.setContent { MeteoCompareTheme {
            ConvectivePotentialSummary(DailyConvectivePotential(null, signal), ZoneId.of("Asia/Manila"), WeatherUnits())
        } }
        composeRule.onNodeWithTag("convective_potential").assertExists()
        composeRule.onNodeWithText(text(R.string.convective_cape_unavailable)).assertExists()
        composeRule.onNodeWithText(text(R.string.convective_signal_thunder), substring = true).assertExists()
    }
}
