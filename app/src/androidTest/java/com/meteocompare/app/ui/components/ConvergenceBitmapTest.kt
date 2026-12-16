package com.meteocompare.app.ui.components

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    @Test fun outputMatchesPhysicalSizeAndRetainsAntialiasedEdges() {
        // Include compact and large rings at fractional and high display densities.
        for (size in listOf(64, 73, 176, 253)) {
            val bitmap = renderConvergenceBitmap(size, size * 0.08f, size * 0.08f, track, tone, 69)
            try {
                assertEquals(size, bitmap.width)
                assertEquals(size, bitmap.height)
                assertEquals(Bitmap.Config.ARGB_8888, bitmap.config)
                assertEquals(Color.TRANSPARENT, bitmap.getPixel(size / 2, size / 2))
                assertEquals(Color.TRANSPARENT, bitmap.getPixel(0, 0))
                val pixels = IntArray(size * size)
                bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
                assertTrue("Expected partially covered edge pixels at size $size",
                    pixels.any { Color.alpha(it) in 1..254 })
                assertTrue("Expected fully opaque ring at size $size",
                    pixels.any { it == tone })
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
