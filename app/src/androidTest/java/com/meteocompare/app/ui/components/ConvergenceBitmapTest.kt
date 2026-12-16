package com.meteocompare.app.ui.components

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

/** Check real Android software rasterization, independently of Compose and GPU rendering. */
class ConvergenceBitmapTest {
    private val track = Color.GRAY
    private val tone = Color.GREEN

    @Test fun missingAndZeroScoresDrawOnlyTheTrack() {
        for (score in listOf(null, 0, -1)) {
            val bitmap = renderConvergenceBitmap(100, 10f, 8f, track, tone, score)
            try {
                assertEquals(track, bitmap.getPixel(50, 10))
                assertEquals(track, bitmap.getPixel(90, 50))
                assertEquals(track, bitmap.getPixel(50, 90))
                assertEquals(track, bitmap.getPixel(10, 50))
                assertEquals(Color.TRANSPARENT, bitmap.getPixel(50, 50))
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test fun progressStartsAtTopAndGrowsClockwise() {
        for (score in listOf(25, 50, 75, 100, 101)) {
            val bitmap = renderConvergenceBitmap(100, 10f, 8f, track, tone, score)
            try {
                assertEquals(100, bitmap.width)
                assertEquals(100, bitmap.height)
                assertEquals(tone, bitmap.getPixel(50, 10))
                assertEquals(tone, bitmap.getPixel(90, 50))
                assertEquals(if (score >= 50) tone else track, bitmap.getPixel(50, 90))
                assertEquals(if (score >= 75) tone else track, bitmap.getPixel(10, 50))
                assertEquals(Color.TRANSPARENT, bitmap.getPixel(50, 50))
                assertEquals(Color.TRANSPARENT, bitmap.getPixel(0, 0))
            } finally {
                bitmap.recycle()
            }
        }
    }
}
