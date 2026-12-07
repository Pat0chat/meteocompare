package com.meteocompare.app.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetTextSizingPolicyTest {
    @Test fun `auto enlarges only when widget has sufficient room`() {
        assertEquals(1f, widgetTextScale(160f, 70f, true, 140), 0.001f)
        assertEquals(1.12f, widgetTextScale(260f, 150f, true, 100), 0.001f)
        assertEquals(1.20f, widgetTextScale(390f, 220f, true, 85), 0.001f)
    }

    @Test fun `manual choice and caps protect narrow widgets`() {
        assertEquals(0.85f, widgetTextScale(400f, 200f, false, 85), 0.001f)
        assertEquals(1.40f, widgetTextScale(400f, 200f, false, 140), 0.001f)
        assertEquals(1.10f, widgetTextScale(100f, 120f, false, 140), 0.001f)
        assertEquals(1.18f, widgetTextScale(240f, 80f, false, 140), 0.001f)
        assertEquals(1.25f, widgetTextScale(260f, 140f, false, 140), 0.001f)
    }

    @Test fun `scale never decreases as available width and height increase`() {
        for (h in 50..260 step 5) for (w in 80..500 step 5) {
            val base = widgetTextScale(w.toFloat(), h.toFloat(), true, 100)
            assertTrue(widgetTextScale((w + 10).toFloat(), (h + 10).toFloat(), true, 100) >= base)
        }
    }
    @Test fun `compact manual scale uses the full requested range when it fits`() {
        val normal = compactWeatherSizing(80f, 80f, true, 1f, 1f, 3, true)
        val large = compactWeatherSizing(80f, 80f, true, 1.4f, 1f, 3, true)
        assertTrue(large.temperatureSp * 1.4f > normal.temperatureSp * 1.2f)
        assertEquals(normal.glyphDp, large.glyphDp)
        assertEquals(1.4f, compactWidgetTextScale(false, 140), 0.001f)
        assertEquals(0.85f, compactWidgetTextScale(false, 0), 0.001f)
        assertEquals(1f, compactWidgetTextScale(true, 140), 0.001f)
    }

    @Test fun `removing margins and footer frees room for weather glyph and text`() {
        val footer = compactLocationFooterHeightDp(1f, 1f)
        val padded = compactWeatherSizing(68f, 72f - footer, true, 1f, 1f, 3, true)
        val unpadded = compactWeatherSizing(80f, 80f, true, 1f, 1f, 3, true)
        assertTrue(unpadded.glyphDp > padded.glyphDp)
        assertTrue(unpadded.temperatureSp > padded.temperatureSp)
        assertTrue(unpadded.showConfidence)
        assertTrue(compactLocationFooterHeightDp(1.1f, 2f) > footer)
    }

    @Test fun `compact sizing fits estimated width and height at launcher and accessibility extremes`() {
        for (vertical in listOf(true, false))
            for (w in (if (vertical) 24..104 else 70..210) step 4)
                for (h in 12..120 step 4)
                    for (scale in listOf(0.85f, 1f, 1.4f))
                        for (font in listOf(1f, 1.3f, 2f))
                            for (chars in 3..6) {
                                val p = compactWeatherSizing(w.toFloat(), h.toFloat(), vertical,
                                    scale, font, chars, hasConfidence = true, allowCity = true)
                                val textSp = p.temperatureSp +
                                    (if (p.showConfidence) p.confidenceSp else 0f) +
                                    (if (p.showCity) p.citySp else 0f)
                                val usedH = textSp * scale * font * 1.4f +
                                    (if (vertical) p.glyphDp.toFloat() else 0f) +
                                    (if (p.showCity) 1f else 0f)
                                val usedW = p.temperatureSp * scale * font * chars * 0.75f +
                                    (if (vertical) 0f else p.glyphDp + 4f)
                                assertTrue("height $w x $h: $p", usedH <= h + 0.01f)
                                assertTrue("width $w x $h: $p", usedW <= w + 0.01f)
                                assertTrue(p.glyphDp in 1..50 && p.glyphDp <= h && p.glyphDp <= w)
                            }
    }
}
