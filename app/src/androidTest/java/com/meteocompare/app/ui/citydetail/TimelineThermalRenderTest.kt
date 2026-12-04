package com.meteocompare.app.ui.citydetail

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.meteocompare.app.R
import com.meteocompare.app.core.units.LocalWeatherUnits
import com.meteocompare.app.core.units.WeatherUnit
import com.meteocompare.app.core.units.WeatherUnits
import com.meteocompare.app.domain.model.UnitSystem
import com.meteocompare.app.domain.model.ThemePreference
import com.meteocompare.app.domain.util.DailyThermalAnomalies
import com.meteocompare.app.domain.util.ThermalAnomaly
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import kotlin.math.abs
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TimelineThermalRenderTest {
    @get:Rule val composeRule = createComposeRule()
    private val date = LocalDate.of(2028, 2, 29)
    private val now = Instant.parse("2028-02-29T10:00:00Z")
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val locale get() = context.resources.configuration.locales[0]
    private val warm = ThermalAnomaly(25.0, 20.0, 2)
    private val cold = ThermalAnomaly(8.0, 10.0, 2)
    private fun reading(value: ThermalAnomaly?, units: WeatherUnits = WeatherUnits()) =
        units.signedDelta(value?.deltaC, WeatherUnit.TEMPERATURE, 1, locale)

    private fun displayed(value: ThermalAnomaly?, maximum: Boolean, units: WeatherUnits = WeatherUnits()): String {
        val label = context.getString(if (maximum) R.string.today_summary_temp_max_short else R.string.today_summary_temp_min_short)
        return "Δ $label ${reading(value, units).replace(" ${units.temperatureUnit}", units.temperatureUnit)}"
    }

    // Compose UI test bounds are DpRect: derive the height from its edges.
    private fun DpRect.heightDp(): Float = (bottom - top).value

    private fun assertStacked(value: DpRect, range: DpRect, alignStart: Boolean = false) {
        assertTrue("Range must be on the next line", range.top >= value.bottom)
        if (alignStart) {
            assertTrue("Range must start at the same x as its value", abs(value.left.value - range.left.value) <= 1f)
        } else {
            assertTrue("Range must be centered below the value",
                abs((value.left.value + value.right.value) / 2f - (range.left.value + range.right.value) / 2f) <= 1f)
        }
    }

    private fun textLayout(node: SemanticsNodeInteraction): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        assertTrue(action?.invoke(layouts) == true)
        return layouts.single()
    }

    @Test
    fun dailyAnomaliesRefreshInBothLayoutsWithUnitsAndRanges() {
        val layout = mutableStateOf(TimelineLayout.COLUMNS)
        val units = mutableStateOf(WeatherUnits())
        val ranges = mutableStateOf(false)
        val anomalies = mutableStateOf(mapOf(date to DailyThermalAnomalies(warm, cold)))
        val point = SimplifiedTimelinePoint(date = date, tempMaxC = 28.0, tempMinC = 9.0)
        composeRule.setContent {
            CompositionLocalProvider(LocalWeatherUnits provides units.value) {
                MeteoCompareTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        SimplifiedTimelineCard(points = listOf(point), mode = DisplayMode.DAILY,
                            timezone = "Pacific/Kiritimati", now = now, layout = layout.value,
                            showDailyRanges = ranges.value, thermalAnomalies = anomalies.value,
                            thermalRanges = mapOf(date to DailyThermalRanges(ThermalDeltaRange(4.0, 6.0), ThermalDeltaRange(-3.0, -1.0))))
                    }
                }
            }
        }
        fun assertValues(prefix: String, max: ThermalAnomaly?, min: ThermalAnomaly?) {
            composeRule.onNodeWithTag("${prefix}_max", useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed().assertTextEquals(displayed(max, true, units.value))
            composeRule.onNodeWithTag("${prefix}_min", useUnmergedTree = true)
                .performScrollTo().assertIsDisplayed().assertTextEquals(displayed(min, false, units.value))
            val cell = composeRule.onNodeWithTag(prefix, useUnmergedTree = true).getUnclippedBoundsInRoot()
            val expectedHeight = if (ranges.value) 64f else 40f
            assertTrue("Secondary lines must only reserve space when enabled", abs(cell.heightDp() - expectedHeight) <= 1f)
            val high = composeRule.onNodeWithTag("${prefix}_max", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val low = composeRule.onNodeWithTag("${prefix}_min", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue("No excess space between the extrema", abs(low.top.value - high.top.value - expectedHeight / 2f) <= 1f)
            if (!ranges.value) {
                for (bounds in listOf(high, low)) {
                    assertTrue("Without ranges the reading stays centered",
                        abs((bounds.left.value + bounds.right.value - cell.left.value - cell.right.value) / 2f) <= 1f)
                }
            }
            composeRule.onNodeWithTag("timeline_thermal_explanation").assertDoesNotExist()
            composeRule.onNodeWithTag("timeline_thermal_explanation_dialog").assertDoesNotExist()
        }
        fun assertRanges(prefix: String, visible: Boolean) {
            for ((key, spread) in listOf("max" to ThermalDeltaRange(4.0, 6.0), "min" to ThermalDeltaRange(-3.0, -1.0))) {
                val node = composeRule.onNodeWithTag("${prefix}_${key}_range", useUnmergedTree = true)
                if (visible) {
                    node.assertTextEquals(requireNotNull(timelineThermalRangeLabel(spread, units.value, locale)))
                    val value = composeRule.onNodeWithTag("${prefix}_$key", useUnmergedTree = true)
                    val alignStart = prefix == "columns_daily_thermal"
                    val bounds = value.getUnclippedBoundsInRoot()
                    assertStacked(bounds, node.getUnclippedBoundsInRoot(), alignStart)
                    if (alignStart) {
                        // Both extrema and their spreads share the ordinary metric reading rail.
                        val rain = composeRule.onNodeWithTag("columns_daily_rain_probability_value", useUnmergedTree = true)
                            .getUnclippedBoundsInRoot()
                        assertTrue("Thermal reading must align with other daily metrics",
                            abs(bounds.left.value - rain.left.value) <= 1f)
                    }
                } else node.assertDoesNotExist()
            }
        }
        assertValues("columns_daily_thermal", warm, cold)
        assertRanges("columns_daily_thermal", false)
        val description = "${context.getString(R.string.local_thermal_title)} · ${context.getString(R.string.local_thermal_max)} · ${reading(warm)} · ${context.getString(R.string.local_thermal_much_warmer)}"
        composeRule.onNodeWithTag("columns_daily_thermal_max", useUnmergedTree = true)
            .assertContentDescriptionEquals(description)
        composeRule.runOnIdle { units.value = WeatherUnits(UnitSystem.IMPERIAL); ranges.value = true }
        assertValues("columns_daily_thermal", warm, cold)
        assertRanges("columns_daily_thermal", true)
        composeRule.runOnIdle { layout.value = TimelineLayout.CHRONO }
        assertValues("timeline_daily_thermal", warm, cold)
        assertRanges("timeline_daily_thermal", true)
        val lane = composeRule.onNodeWithTag("timeline_chrono_thermal_lane", useUnmergedTree = true)
        val title = composeRule.onNodeWithTag("timeline_chrono_thermal_title", useUnmergedTree = true)
        assertEquals(title.getUnclippedBoundsInRoot().top, lane.getUnclippedBoundsInRoot().top)
        assertEquals(title.getUnclippedBoundsInRoot().bottom, lane.getUnclippedBoundsInRoot().bottom)
        val heading = composeRule.onNode(hasText(context.getString(R.string.timeline_thermal_short)) and
            hasAnyAncestor(hasTestTag("timeline_chrono_thermal_title")), useUnmergedTree = true)
        val standardHeading = composeRule.onNode(hasText(context.getString(R.string.metric_temperature)) and
            hasAnyAncestor(hasTestTag(TAG_TIMELINE_CHRONO_VIEW)), useUnmergedTree = true)
        fun assertHeadingReadable() {
            val result = textLayout(heading)
            val diagnostic = "ranges=${ranges.value}, text=${result.layoutInput.text}, " +
                "size=${result.size}, constraints=${result.layoutInput.constraints}, " +
                "widthOverflow=${result.didOverflowWidth}, heightOverflow=${result.didOverflowHeight}"
            assertEquals(diagnostic, textLayout(standardHeading).layoutInput.style.fontSize, result.layoutInput.style.fontSize)
            assertEquals("Thermal heading must use the available width: $diagnostic",
                result.layoutInput.constraints.maxWidth, result.size.width)
            assertTrue("Thermal heading must not be clipped: $diagnostic", !result.hasVisualOverflow)
            assertTrue("Thermal heading must contain at least one line: $diagnostic", result.lineCount > 0)
            for (line in 0 until result.lineCount) {
                assertTrue("Thermal heading must not be ellipsized: $diagnostic", !result.isLineEllipsized(line))
            }
            assertEquals(diagnostic, result.layoutInput.text.length, result.getLineEnd(result.lineCount - 1))
        }
        assertHeadingReadable()
        assertTrue(abs(lane.getUnclippedBoundsInRoot().heightDp() - 64f) <= 1f)
        composeRule.runOnIdle { ranges.value = false }
        assertValues("timeline_daily_thermal", warm, cold)
        assertRanges("timeline_daily_thermal", false)
        assertTrue("Chrono heading retains its 64 dp minimum without ranges", abs(lane.getUnclippedBoundsInRoot().heightDp() - 64f) <= 1f)
        assertEquals(title.getUnclippedBoundsInRoot().top, lane.getUnclippedBoundsInRoot().top)
        assertEquals(title.getUnclippedBoundsInRoot().bottom, lane.getUnclippedBoundsInRoot().bottom)
        assertHeadingReadable()
        val zero = ThermalAnomaly(10.0, 10.0, 1)
        composeRule.runOnIdle { anomalies.value = mapOf(date to DailyThermalAnomalies(null, zero)); ranges.value = false }
        assertValues("timeline_daily_thermal", null, zero)
        assertRanges("timeline_daily_thermal", false)
        // Missing and single-model readings must not acquire a stale spread,
        // even when ranges are switched on again.
        composeRule.runOnIdle { ranges.value = true }
        assertRanges("timeline_daily_thermal", false)
        composeRule.runOnIdle { layout.value = TimelineLayout.COLUMNS }
        assertValues("columns_daily_thermal", null, zero)
        assertRanges("columns_daily_thermal", false)
        composeRule.runOnIdle { ranges.value = false }
        assertValues("columns_daily_thermal", null, zero)
        assertRanges("columns_daily_thermal", false)
    }

    @Test
    fun absentReferencesAndHourlyModeNeverDisplayThermalAnomalies() {
        val layout = mutableStateOf(TimelineLayout.COLUMNS)
        val mode = mutableStateOf(DisplayMode.DAILY)
        val anomalies = mutableStateOf(emptyMap<LocalDate, DailyThermalAnomalies>())
        composeRule.setContent { MeteoCompareTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // The date on this synthetic hourly point is deliberate: the mode guard
                // must still prevent a daily anomaly from appearing in an hourly view.
                SimplifiedTimelineCard(points = listOf(SimplifiedTimelinePoint(date = date, instant = now)),
                    mode = mode.value, timezone = "UTC", now = now, layout = layout.value,
                    thermalAnomalies = anomalies.value)
            }
        } }
        fun noAnomalies() {
            composeRule.onNodeWithTag("columns_daily_thermal", useUnmergedTree = true).assertDoesNotExist()
            composeRule.onNodeWithTag("timeline_chrono_thermal_lane", useUnmergedTree = true).assertDoesNotExist()
            composeRule.onNodeWithTag("timeline_thermal_explanation").assertDoesNotExist()
        }
        noAnomalies()
        composeRule.runOnIdle { anomalies.value = mapOf(date to DailyThermalAnomalies(warm, cold)) }
        composeRule.onNodeWithTag("columns_daily_thermal_max", useUnmergedTree = true).assertTextEquals(displayed(warm, true))
        composeRule.runOnIdle { mode.value = DisplayMode.HOURLY }
        noAnomalies()
        composeRule.runOnIdle { layout.value = TimelineLayout.CHRONO }
        noAnomalies()
        composeRule.runOnIdle { mode.value = DisplayMode.DAILY }
        composeRule.onNodeWithTag("timeline_daily_thermal_max", useUnmergedTree = true).assertTextEquals(displayed(warm, true))
        composeRule.runOnIdle { anomalies.value = emptyMap() }
        noAnomalies()
    }

    private fun assertCompleteThermalLine(node: SemanticsNodeInteraction, label: String) {
        val result = textLayout(node)
        val diagnostic = "$label: text=${result.layoutInput.text}, " +
            "widthOverflow=${result.didOverflowWidth}, heightOverflow=${result.didOverflowHeight}, " +
            "size=${result.size}, constraints=${result.layoutInput.constraints}, " +
            "fontScale=${result.layoutInput.density.fontScale}"
        assertTrue("Thermal reading must not be clipped: $diagnostic", !result.hasVisualOverflow)
        assertEquals(diagnostic, 1, result.lineCount)
        assertTrue("Thermal reading must not be ellipsized: $diagnostic", !result.isLineEllipsized(0))
        assertEquals(diagnostic, result.layoutInput.text.length, result.getLineEnd(0))
    }

    @Test
    fun largeFontAndExtremeValuesKeepBothReadingsVisible() {
        val units = WeatherUnits(UnitSystem.IMPERIAL)
        val max = ThermalAnomaly(70.0, -100.0, 2)
        val min = ThermalAnomaly(-100.0, 70.0, 2)
        val showRanges = mutableStateOf(false)
        val columns = mutableStateOf(true)
        val ranges = DailyThermalRanges(ThermalDeltaRange(170.0, 170.0), ThermalDeltaRange(-170.0, -170.0))
        composeRule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, 2f)) {
                MeteoCompareTheme(themePreference = ThemePreference.DARK, dynamicColor = false) {
                    val readingWidth = rememberTimelineThermalReadingWidth(
                        listOf(SimplifiedTimelinePoint(date = date)), mapOf(date to DailyThermalAnomalies(max, min)),
                        mapOf(date to ranges), units, showRanges.value, alignWithColumnMetrics = columns.value
                    )
                    val width = if (columns.value) {
                        timelineColumnWidth(DisplayMode.DAILY, showRanges.value, true, 2f, readingWidth)
                    } else {
                        chronoPointWidth(DisplayMode.DAILY, showRanges.value, true, 2f, readingWidth)
                    }
                    // A large-font reading may be wider than the viewport. The real timelines
                    // scroll horizontally; reproduce that constraint instead of clipping the text.
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        Box(Modifier.width(width)) {
                            TimelineThermalCell(DailyThermalAnomalies(max, min), units, "large_thermal", showRanges.value, ranges,
                                alignWithColumnMetrics = columns.value)
                        }
                    }
                }
            }
        }
        for (isColumns in listOf(true, false)) for (enabled in listOf(false, true)) {
            composeRule.runOnIdle { columns.value = isColumns; showRanges.value = enabled }
            val cell = composeRule.onNodeWithTag("large_thermal", useUnmergedTree = true).getUnclippedBoundsInRoot()
            assertTrue(abs(cell.heightDp() - (if (enabled) 128f else 80f)) <= 1f)
            for ((key, anomaly) in listOf("max" to max, "min" to min)) {
                val label = "columns=$isColumns, ranges=$enabled, $key"
                val value = composeRule.onNodeWithTag("large_thermal_$key", useUnmergedTree = true)
                    .performScrollTo().assertIsDisplayed().assertTextEquals(displayed(anomaly, key == "max", units))
                val bounds = value.getUnclippedBoundsInRoot()
                assertTrue(bounds.top >= cell.top && bounds.bottom <= cell.bottom)
                assertCompleteThermalLine(value, label)
                val range = composeRule.onNodeWithTag("large_thermal_${key}_range", useUnmergedTree = true)
                if (enabled) {
                    range.performScrollTo().assertIsDisplayed()
                    assertStacked(value.getUnclippedBoundsInRoot(), range.getUnclippedBoundsInRoot(), alignStart = isColumns)
                    assertCompleteThermalLine(range, "$label spread")
                    assertTrue(range.getUnclippedBoundsInRoot().bottom <= cell.bottom)
                } else range.assertDoesNotExist()
            }
        }
    }

    @Test
    fun constrainedThermalReadingStillReportsRealTruncation() {
        composeRule.setContent {
            MeteoCompareTheme {
                Box(Modifier.width(24.dp)) {
                    DailyRangeLabel(value = "Δ Max +306.0°F", range = null,
                        rangeTag = "narrow_thermal_range", valueTag = "narrow_thermal_value", stacked = true)
                }
            }
        }
        val result = textLayout(composeRule.onNodeWithTag("narrow_thermal_value", useUnmergedTree = true))
        // Negative control: the full layout path must still expose a genuinely clipped line.
        assertTrue("The deliberately narrow reading must report truncation",
            result.hasVisualOverflow || result.isLineEllipsized(0))
    }

    @Test
    fun missingDayKeepsAlignedPlaceholdersInBothLayouts() {
        val layout = mutableStateOf(TimelineLayout.COLUMNS)
        val points = listOf(SimplifiedTimelinePoint(date = date), SimplifiedTimelinePoint(date = date.plusDays(1)))
        val ranges = mutableStateOf(false)
        composeRule.setContent { MeteoCompareTheme {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SimplifiedTimelineCard(points, DisplayMode.DAILY, "UTC", now = now, layout = layout.value,
                    showDailyRanges = ranges.value,
                    thermalAnomalies = mapOf(date to DailyThermalAnomalies(warm, cold)),
                    thermalRanges = mapOf(date to DailyThermalRanges(ThermalDeltaRange(4.0, 6.0), ThermalDeltaRange(-3.0, -1.0))))
            }
        } }
        fun assertMissing(prefix: String) {
            val min = composeRule.onNode(hasTestTag("${prefix}_min") and hasText(displayed(null, false)), useUnmergedTree = true)
            val max = composeRule.onNode(hasTestTag("${prefix}_max") and hasText(displayed(null, true)), useUnmergedTree = true)
            // Horizontal content may be clipped by the viewport, but all cells
            // must retain the same vertical geometry even without a reading.
            assertTrue(max.getUnclippedBoundsInRoot().top < min.getUnclippedBoundsInRoot().top)
            val valid = composeRule.onNode(hasTestTag("${prefix}_max") and hasText(displayed(warm, true)), useUnmergedTree = true)
            assertEquals(valid.getUnclippedBoundsInRoot().top, max.getUnclippedBoundsInRoot().top)
        }
        for (enabled in listOf(false, true)) {
            composeRule.runOnIdle { ranges.value = enabled; layout.value = TimelineLayout.COLUMNS }
            assertMissing("columns_daily_thermal")
            composeRule.runOnIdle { layout.value = TimelineLayout.CHRONO }
            assertMissing("timeline_daily_thermal")
        }
    }
}
