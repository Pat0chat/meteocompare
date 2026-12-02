package com.meteocompare.app.ui.citydetail

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.platform.app.InstrumentationRegistry
import com.meteocompare.app.R
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.CityForecast
import com.meteocompare.app.domain.model.UnitSystem
import com.meteocompare.app.domain.model.WeatherModel
import com.meteocompare.app.domain.util.DailyPrecipitationPeak
import com.meteocompare.app.domain.util.HourlyPrecipitationPeak
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import java.time.Instant
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test

class Issue60DetailRenderTest {
    @get:Rule val composeRule = createComposeRule()
    private val city = City("el", "El Nido", country = "Philippines", latitude = 11.2, longitude = 119.4, countryCode = "PH")
    private fun text(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)
    @Test fun coverage_is_separate_from_missing_global_data_and_discontinued_model() {
        val forecast = CityForecast(city, emptyMap(), mapOf(WeatherModel.AROME_FRANCE_HD to "missing", WeatherModel.GFS to "missing", WeatherModel.BOM_ACCESS to "missing"))
        composeRule.setContent { MeteoCompareTheme { PartialErrorsSection(forecast) } }
        composeRule.onNodeWithText(text(R.string.model_outside_estimated_coverage)).assertExists()
        composeRule.onNodeWithText("• AROME HD").assertExists()
        composeRule.onNodeWithText("• GFS : missing").assertExists()
        composeRule.onNodeWithText(text(R.string.model_discontinued_lot1), substring = true).assertExists()
    }
    @Test fun peak_summary_uses_rate_units_and_renders_partial_model_coverage() {
        val start = Instant.parse("2026-07-15T00:00:00Z")
        val peak = DailyPrecipitationPeak(mapOf(WeatherModel.GFS to HourlyPrecipitationPeak(25.4, start, start.plusSeconds(3600), 1, 24)))
        composeRule.setContent { MeteoCompareTheme {
            DailyPeakSummary(peak, ZoneId.of("Asia/Manila"), WeatherUnits(UnitSystem.IMPERIAL), showModels = true)
        } }
        composeRule.onNodeWithTag("daily_precipitation_peak").assertExists()
        composeRule.onNodeWithText("in/h", substring = true).assertExists()
        composeRule.onNodeWithText("(1/24 h)", substring = true).assertExists()
    }
}
