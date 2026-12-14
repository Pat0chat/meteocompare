package com.meteocompare.app.ui.citydetail

import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.meteocompare.app.domain.model.ConfidenceScore
import com.meteocompare.app.domain.model.DayConfidence
import com.meteocompare.app.domain.model.PrecipitationConfidence
import com.meteocompare.app.testutil.TestFixtures
import com.meteocompare.app.ui.theme.MeteoCompareTheme
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ConfidenceBadgeClickTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun badge_is_clickable_and_invokes_callback() {
        val sampleDay = DayConfidence(
            date = TestFixtures.today,
            tempMax = ConfidenceScore(85, 21.0, 24.0, 22.5, 0.8, 5),
            tempMin = ConfidenceScore(78, 14.0, 17.0, 15.5, 1.0, 5),
            precipitation = PrecipitationConfidence.NoRain(100, 5, 0.0),
            windMax = ConfidenceScore(72, 12.0, 18.0, 15.0, 2.5, 5)
        )
        var clicked = false
        composeRule.setContent {
            MeteoCompareTheme {
                Surface {
                    TodaySummaryCard(
                        today = sampleDay,
                        modelCount = 5,
                        currentTemp = null,
                        onConfidenceClick = { clicked = true }
                    )
                }
            }
        }
        assertAlignedAndReadable()
        composeRule.onNodeWithText("${sampleDay.comprehensiveConvergencePercent}%", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag(TAG_CONFIDENCE_BADGE, useUnmergedTree = true)
            .assertHasClickAction()
            .performClick()
        composeRule.runOnIdle { assertTrue(clicked) }
    }

    @Test
    fun ring_stays_aligned_and_label_remains_readable_with_large_text() {
        val day = DayConfidence(
            date = TestFixtures.today,
            tempMax = ConfidenceScore(91, 21.0, 24.0, 22.5, 0.8, 5),
            tempMin = null, precipitation = null, windMax = null
        )
        composeRule.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale = 1.5f)) {
                MeteoCompareTheme {
                    Surface {
                        TodaySummaryCard(today = day, modelCount = 5, currentTemp = 22.0)
                    }
                }
            }
        }
        assertAlignedAndReadable()
    }

    private fun assertAlignedAndReadable() {
        val icon = composeRule.onNodeWithTag("summary_condition_icon", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val ring = composeRule.onNodeWithTag("convergence_ring", useUnmergedTree = true)
            .assertIsDisplayed().getUnclippedBoundsInRoot()
        val label = composeRule.onNodeWithTag("convergence_label", useUnmergedTree = true)
            .assertIsDisplayed()
        val labelBounds = label.getUnclippedBoundsInRoot()
        assertEquals("Visuals must start at the same height", icon.top, ring.top)
        assertEquals("Visuals must have equal height", icon.bottom, ring.bottom)
        assertTrue("Label must sit below the ring", labelBounds.top >= ring.bottom)
        val layouts = mutableListOf<TextLayoutResult>()
        val action = label.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        assertTrue(action?.invoke(layouts) == true)
        val layout = layouts.single()
        val diagnostic = "text=${layout.layoutInput.text}, size=${layout.size}, " +
            "constraints=${layout.layoutInput.constraints}, fontScale=${layout.layoutInput.density.fontScale}, " +
            "widthOverflow=${layout.didOverflowWidth}, heightOverflow=${layout.didOverflowHeight}"
        assertTrue("The full label must fit: $diagnostic", !layout.hasVisualOverflow)
        assertTrue(diagnostic, (0 until layout.lineCount).none { layout.isLineEllipsized(it) })
        assertEquals(diagnostic, layout.layoutInput.text.length, layout.getLineEnd(layout.lineCount - 1))
    }

}
