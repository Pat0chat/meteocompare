package com.meteocompare.app.ui.graphicview

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.meteocompare.app.R
import com.meteocompare.app.domain.model.City
import com.meteocompare.app.domain.model.VigilanceColor
import com.meteocompare.app.domain.model.VigilanceForecast
import com.meteocompare.app.domain.model.VigilancePeriod
import com.meteocompare.app.ui.citydetail.SimplifiedTimelinePoint
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import java.time.Instant
import org.junit.Rule
import org.junit.Test

class OfficialVigilanceLaneTest {
    @get:Rule val composeRule = createComposeRule()
    private val start = Instant.parse("2026-07-15T00:00:00Z")
    private val paris = City("paris", "Paris", country = "France", latitude = 48.8, longitude = 2.3, countryCode = "FR")
    private val elNido = City("el", "El Nido", country = "Philippines", latitude = 11.2, longitude = 119.4, countryCode = "PH")
    private val points = List(2) { SimplifiedTimelinePoint(instant = start.plusSeconds(it * 3600L)) }
    private val green = VigilanceForecast("test", "75", false, start, start, start,
        listOf(VigilancePeriod(null, start, start.plusSeconds(7200), VigilanceColor.GREEN, VigilanceColor.GREEN, null, emptyList())), start)
    private fun text(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test fun foreign_location_does_not_show_all_clear_even_with_old_french_data() {
        composeRule.setContent { MeteoCompareTheme {
            GraphicVigilanceLane(green, elNido, points, Modifier.fillMaxWidth().height(116.dp))
        } }
        composeRule.onNodeWithText(text(R.string.vigilance_unsupported_location)).assertExists()
        composeRule.onNodeWithText("✓").assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.graphic_view_no_vigilance)).assertDoesNotExist()
    }

    @Test fun only_valid_french_coverage_shows_all_clear_and_stale_data_removes_it() {
        val forecast = mutableStateOf<VigilanceForecast?>(null)
        val loading = mutableStateOf(true)
        composeRule.setContent { MeteoCompareTheme {
            GraphicVigilanceLane(forecast.value, paris, points, Modifier.fillMaxWidth().height(116.dp), loading.value)
        } }
        composeRule.onNodeWithText(text(R.string.vigilance_loading_lot1)).assertExists()
        composeRule.runOnIdle { loading.value = false }
        composeRule.onNodeWithText(text(R.string.vigilance_data_unavailable)).assertExists()
        composeRule.runOnIdle { forecast.value = green }
        composeRule.onNodeWithText("✓").assertExists()
        composeRule.runOnIdle { forecast.value = green.copy(isStale = true) }
        composeRule.onNodeWithText("✓").assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.vigilance_cached_warning)).assertExists()
        composeRule.runOnIdle { forecast.value = green.copy(periods = emptyList()) }
        composeRule.onNodeWithText(text(R.string.vigilance_incomplete_period)).assertExists()
    }
}
