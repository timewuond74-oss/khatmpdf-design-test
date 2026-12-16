package com.example.khatmpdf

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PdfDeltaOverlayTest {
    @Test
    fun unchangedPixelsStayFullyTransparent() {
        val pixel = Color.rgb(120, 130, 140)
        assertEquals(Color.TRANSPARENT, PdfDeltaOverlay.encodePixel(pixel, pixel))
    }

    @Test
    fun transparentOverlayReconstructsMarkedRgbValues() {
        val samples = listOf(
            Color.rgb(120, 120, 120) to Color.rgb(125, 115, 125),
            Color.rgb(8, 40, 250) to Color.rgb(13, 35, 245),
            Color.rgb(250, 5, 128) to Color.rgb(255, 10, 123),
            Color.rgb(0, 255, 0) to Color.rgb(5, 250, 5),
            Color.rgb(90, 110, 130) to Color.rgb(85, 115, 125)
        )

        for ((original, marked) in samples) {
            val overlay = PdfDeltaOverlay.encodePixel(original, marked)
            assertTrue(Color.alpha(overlay) in 1..255)
            assertChannelNear(marked, composite(original, overlay), 1)
        }
    }

    @Test
    fun rowEncodingPreservesTransparentUnchangedPixels() {
        val original = intArrayOf(Color.WHITE, Color.BLACK, Color.rgb(100, 100, 100))
        val marked = intArrayOf(Color.WHITE, Color.rgb(5, 0, 0), Color.rgb(105, 95, 100))
        val output = IntArray(original.size)

        PdfDeltaOverlay.encodeRow(original, marked, output)

        assertEquals(Color.TRANSPARENT, output[0])
        assertChannelNear(marked[1], composite(original[1], output[1]), 1)
        assertChannelNear(marked[2], composite(original[2], output[2]), 1)
    }

    private fun composite(background: Int, overlay: Int): Int {
        val alpha = Color.alpha(overlay)
        fun channel(base: Int, foreground: Int): Int =
            (foreground * alpha + base * (255 - alpha) + 127) / 255
        return Color.rgb(
            channel(Color.red(background), Color.red(overlay)),
            channel(Color.green(background), Color.green(overlay)),
            channel(Color.blue(background), Color.blue(overlay))
        )
    }

    private fun assertChannelNear(expected: Int, actual: Int, tolerance: Int) {
        assertTrue(kotlin.math.abs(Color.red(expected) - Color.red(actual)) <= tolerance)
        assertTrue(kotlin.math.abs(Color.green(expected) - Color.green(actual)) <= tolerance)
        assertTrue(kotlin.math.abs(Color.blue(expected) - Color.blue(actual)) <= tolerance)
    }
}
